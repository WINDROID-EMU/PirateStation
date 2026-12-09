# AGENTS.md — Contrato de Segurança do Projeto para Agentes

Este repositório contém um fork ativo do **DuckStation / PirateStation** com frontend Android (Kotlin + JNI + C++), núcleo compartilhado (`common`, `util`, `core`), dependências integradas (`dep/psxhlebios`, `dep/recomp-net`, `dep/android-compat`) e frontend Desktop (`duckstation-qt`).

> **Regra Zero:** Leia os arquivos-alvo e o mapa de fronteiras antes de editar qualquer linha. Nunca implemente uma correção no módulo errado, nunca faça refatorações fora de escopo e nunca confie em memória/suposições para assinaturas, threads ou caminhos.

---

## 1. Mapa Rápido: Onde Implementar Cada Coisa

Antes de abrir um editor, localize o módulo exato na tabela abaixo. Consulte [ARCHITECTURE_BOUNDARIES.md](docs/agent-safety/ARCHITECTURE_BOUNDARIES.md) para detalhes.

| Tipo de tarefa | Local CORRETO para editar | NÃO edite aqui por engano | Também verifique / pareie |
| :--- | :--- | :--- | :--- |
| UI XMB, menus Android, permissões, Store, Covers, Logs Kotlin | `android/app/src/main/java/com/duckstation/android/` | `src/duckstation-qt/`, `src/core/fullscreenui*.cpp` | `AndroidManifest.xml`, `PrefsHelper.kt` |
| Ponte JNI (métodos `external fun` <-> C++) | `android/app/.../NativeLib.kt` **+** `src/duckstation-android/jni_bridge.cpp` | `android/app/build.gradle.kts` (`applicationId`) | Pacote JNI deve ser `Java_com_duckstation_android_NativeLib_*` |
| Host Android, ciclo de vida da `Surface`, boot/shutdown, settings INI Android | `src/duckstation-android/android_host.cpp` / `.h` | `src/duckstation-qt/` | `EmulationActivity.kt`, `PrefsHelper.kt`, `Core` settings |
| Netplay LAN Android (`recomp-net`, sync de estado, P2) | `src/duckstation-android/netplay_session.cpp` / `.h` e `EmulationActivity.kt` | `dep/recomp-net/` (só mexer se for bug na lib) | `dep/recomp-net/include/recomp_net/config.h` |
| Emulação PS1 (CPU, GPU, SPU, CDROM, Memory Card, Save State, Cheats, BIOS) | `src/core/` | `src/duckstation-android/` (não duplique lógica de emulação lá) | Impacto no build Desktop (`duckstation-qt`) e `save_state_version.h` |
| BIOS HLE integrada | `src/core/bios_hle.cpp` / `.h`, `src/core/bios.cpp`, `dep/psxhlebios/` | `android/app/...` | `src/core/CMakeLists.txt` (`PSXHLEBIOS_SRCS`, `duckstation_shim/`) |
| Utilitários multiplataforma (HTTP, INI, GPU device, CD image, áudio) | `src/common/` e `src/util/` | Código específico de Android/Qt dentro de `common`/`util` | Compatibilidade Android + Linux/Desktop (`-fno-exceptions -fno-rtti`) |
| Build Android (SDK, NDK, ABI, dependências Gradle/CMake Android) | `android/app/build.gradle.kts`, `src/duckstation-android/CMakeLists.txt` | `backups/` | `.github/workflows/android-arm64.yml` |
| Referência histórica / legado | **SOMENTE LEITURA** em `backups/` | **NUNCA** implementar ou editar nada em `backups/` | `.gitignore` ignora `/backups/` |

---

## 2. Regras Invioláveis (Bloqueios Obrigatórios)

### 2.1 Pacote JNI vs `applicationId` no Android
- Em `android/app/build.gradle.kts`, `applicationId` é `"com.piratestation.android"`, **mas** `namespace` é `"com.duckstation.android"`.
- Todo código Kotlin do app fica em `package com.duckstation.android` e toda função JNI em `src/duckstation-android/jni_bridge.cpp` usa o prefixo `Java_com_duckstation_android_NativeLib_*`.
- **Proibido** renomear pacote Kotlin ou `namespace` sem atualizar simultaneamente `NativeLib.kt`, `jni_bridge.cpp`, `AndroidManifest.xml` e referências em XML/activities.
- Toda mudança em `NativeLib.kt` (`external fun`) **exige** atualização pareada da assinatura exata em `src/duckstation-android/jni_bridge.cpp` e em `src/duckstation-android/android_host.h`/`.cpp`.

### 2.2 Threading e Ciclo de Vida Android (`EmulationActivity` <-> `AndroidHost` <-> `Core`)
- **Nunca** manipule estado interno de `System`, `Core`, `CPU`, `GPU` ou `VideoThread` diretamente na UI Thread / chamada JNI síncrona. Use `Host::RunOnCoreThread(...)`.
- **`StopEmulation()`** deve permanecer **não-bloqueante** (enfileira `System::ShutdownSystem(false)` na core thread) para evitar deadlock/ANR em `EmulationActivity.onDestroy`.
- **`SetSurface(nullptr, ...)`** deve destruir a swapchain/render window antes de `surfaceDestroyed()` retornar (espera sincronizada na core/GPU thread, atualmente limitada por timeout em `android_host.cpp`) para evitar que a GPU apresente em um `ANativeWindow` destruído.
- **`EmulationActivity`** usa `activeInstanceId` para ignorar callbacks atrasados de instâncias antigas da Activity. Nunca remova essa guarda ao mexer em `onCreate`/`onPause`/`onDestroy`.

### 2.3 Restrições de Compilação C++ (`CMakeLists.txt`)
- O projeto compila globalmente com **`-fno-exceptions -fno-rtti`** (`CMakeLists.txt`), e `fmt` usa `FMT_EXCEPTIONS=0`, `FMT_USE_RTTI=0`, `FMT_CPP_LIB_FILESYSTEM=0`.
- **Proibido** usar `try`, `catch`, `throw`, `dynamic_cast`, `typeid` ou bibliotecas que exijam RTTI/exceções em `src/`.
- **Proibido** build CMake *in-tree* (`${CMAKE_SOURCE_DIR} == ${CMAKE_BINARY_DIR}` falha intencionalmente).
- Ao adicionar arquivos em `src/core/`, mantenha `pch.h` compatível e liste novos fontes em `src/core/CMakeLists.txt` (lembrando que `PSXHLEBIOS_SRCS` usa `SKIP_PRECOMPILE_HEADERS TRUE` e `dep/psxhlebios/duckstation_shim`).
- Não quebre `src/duckstation-qt/` ao alterar interfaces públicas de `src/common/`, `src/util/` ou `src/core/`.

### 2.4 Settings, Save States, Shaders e Netplay
- **Persistência dupla no Android:** Preferências de UI ficam em `SharedPreferences` (`PrefsHelper.kt`), enquanto o emulador lê `INISettingsInterface` (`android_host.cpp` + `src/core/settings.cpp`). Alterar uma opção só em Kotlin ou só em C++ gera dessincronia silenciosa.
- **Lock de Settings no Core:** Sempre adquira `Core::GetSettingsLock()` antes de chamar `Core::GetSettingsInterface()`, `Core::GetBaseSettingsLayer()` ou `Core::GetGameSettingsLayer()`.
- **Save States & Shaders:** Qualquer mudança no layout serializado de `DoState` (em `src/core/` ou `BIOS::HLE::DoState`) exige atenção imediata a `SAVE_STATE_VERSION` em `src/core/save_state_version.h` e ao sync de estado do Netplay. Mudanças na geração de shaders em `src/core/` exigem verificação de `SHADER_CACHE_VERSION` em `src/core/shader_cache_version.h`.

### 2.5 Higiene de Repositório e Arquivos Protegidos
- **Nunca** edite `backups/`, `android/.gradle/`, `android/app/.cxx/`, `android/app/build/`, `android/build/` ou `android/local.properties`.
- No `.gitignore`, `config.h` é ignorado globalmente **com exceção explícita** de `!dep/recomp-net/include/recomp_net/config.h`. Nunca remova essa exceção nem deixe de versionar mudanças necessárias nesse arquivo.
- Preserve cabeçalhos `SPDX-License-Identifier` existentes.
- Não execute `git push`, `git reset --hard`, limpeza destrutiva ou edição em massa sem solicitação explícita.

---

## 3. Protocolo Obrigatório de Trabalho

1. **Antes de editar:**
   - Identifique o módulo exato e verifique se a mudança envolve fronteiras (Kotlin <-> JNI <-> AndroidHost <-> Core <-> CMake).
   - Leia o arquivo completo ou o bloco relevante + chamadores (`grep -rn`) antes de propor alteração.
2. **Durante a edição:**
   - Faça alterações mínimas e localizadas; não reescreva arquivos inteiros nem altere formatação não relacionada.
   - Se a mudança cruzar camadas (ex.: nova configuração no Android), implemente a cadeia completa: UI (`SettingsActivity.kt` / `XmbUi.kt`) -> `PrefsHelper.kt` -> `NativeLib.kt` -> `jni_bridge.cpp` -> `android_host.h/.cpp` -> `Core`/`Settings`.
3. **Depois de editar:**
   - Rode a verificação aplicável ao escopo alterado (ver [PRE_EDIT_AND_VERIFICATION_CHECKLIST.md](docs/agent-safety/PRE_EDIT_AND_VERIFICATION_CHECKLIST.md)).
   - Confira `git status` e `git diff --stat` para garantir que nenhum arquivo não relacionado ou artefato de build foi modificado.
   - Nunca declare build ou teste como "passou" sem tê-lo executado após a última edição.

---

## 4. Documentação Detalhada de Segurança

Leia o guia correspondente antes de atuar em áreas sensíveis:

- [docs/agent-safety/ARCHITECTURE_BOUNDARIES.md](docs/agent-safety/ARCHITECTURE_BOUNDARIES.md) — Mapa completo de diretórios, responsabilidades e matriz "onde implementar".
- [docs/agent-safety/ANDROID_JNI_AND_LIFECYCLE.md](docs/agent-safety/ANDROID_JNI_AND_LIFECYCLE.md) — Contratos JNI, threads, `Surface`, `EmulationActivity`, `PrefsHelper` e Netplay Android.
- [docs/agent-safety/CORE_CPP_AND_BUILD_RULES.md](docs/agent-safety/CORE_CPP_AND_BUILD_RULES.md) — Regras C++ (`-fno-exceptions -fno-rtti`), CMake, `Core`, HLE BIOS, Save States, Shaders e `dep/`.
- [docs/agent-safety/PRE_EDIT_AND_VERIFICATION_CHECKLIST.md](docs/agent-safety/PRE_EDIT_AND_VERIFICATION_CHECKLIST.md) — Checklist pré-edição, comandos de build/validação e critérios de parada.
