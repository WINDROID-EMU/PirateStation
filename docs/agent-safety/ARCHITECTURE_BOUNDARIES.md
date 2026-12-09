# Fronteiras de Arquitetura e Mapa de Implementação

Este documento evita o erro clássico de **implementar uma funcionalidade no lugar errado** (ex.: alterar `duckstation-qt` para um bug Android, colocar lógica de emulação na camada Kotlin, ou editar `backups/`).

---

## 1. Estrutura Real do Repositório

| Caminho | Papel no projeto | Compilado em Android? | Compilado em Desktop? | Pode receber código específico de plataforma? |
| :--- | :--- | :--- | :--- | :--- |
| `src/common/` | Tipos base, `FileSystem`, `Log`, `Error`, `LayeredSettingsInterface`, `Path`, SIMD/GSVector | Sim | Sim | Somente abstrações portáveis (`#ifdef __ANDROID__` apenas quando estritamente necessário) |
| `src/util/` | `AudioStream`, `HTTPDownloader`, `INISettingsInterface`, `InputManager`, `CDImage`, `GPUDevice`, `ImGuiManager` | Sim | Sim | Somente abstrações portáveis; no Android, HTTP usa callback registrado via JNI (`HttpHelper.kt`) |
| `src/core/` | Núcleo do emulador PS1: `CPU`, `GPU`, `SPU`, `CDROM`, `BIOS`, `BIOS::HLE`, `System`, `Settings`, `Cheats`, `Achievements`, `FullscreenUI`, `VideoThread` | Sim | Sim | **Não** coloque código Android/Kotlin/JNI/Qt aqui |
| `src/duckstation-android/` | Host nativo Android (`android_host.cpp/.h`), ponte JNI (`jni_bridge.cpp`), sessão Netplay Android (`netplay_session.cpp/.h`) | Sim (`libduckstation-android.so`) | Não | Sim (Nativo Android/JNI/AAudio/EGL/Vulkan/Netplay) |
| `src/duckstation-qt/` | Frontend Desktop Qt6 | Não | Sim | Sim (apenas Desktop Qt) |
| `android/app/src/main/java/com/duckstation/android/` | App Android em Kotlin: UI XMB (`MainActivity.kt`, `XmbUi.kt`), emulação (`EmulationActivity.kt`), settings (`SettingsActivity.kt`, `PrefsHelper.kt`), JNI (`NativeLib.kt`), Store/Torrent, Covers, UpdateChecker, DebugLogger | Sim (APK) | Não | Sim (camada Android UI/Framework) |
| `android/app/src/main/assets/` | Assets empacotados no APK (`xmb/`, `resources/cheats.zip`, `resources/patches.zip`) | Sim | Não | Assets Android |
| `android/app/src/main/jniLibs/arm64-v8a/` | `libshaderc_shared.so` pré-compilada/cacheadas pelo CI para `arm64-v8a` | Sim | Não | Binário nativo (não editar manualmente sem atualizar workflow) |
| `dep/psxhlebios/` | BIOS PS1 HLE integrada + shims em `dep/psxhlebios/duckstation_shim/` | Sim (linkada em `core`) | Sim (linkada em `core`) | Cuidado: usa flags próprias em `src/core/CMakeLists.txt` |
| `dep/recomp-net/` | Biblioteca `recomp_net` usada pelo Netplay LAN | Sim | Incluída via `dep/CMakeLists.txt` | Evite editar a menos que a correção seja na própria lib |
| `dep/android-compat/` | Camada de compatibilidade para build Android CMake | Sim | Não | Apenas compatibilidade de build Android |
| `dep/prebuilt/` | Dependências pré-compiladas Desktop (`linux-x64`, `macos-universal`, etc.) | Não | Sim | Não editar manualmente |
| `CMakeLists.txt` e `CMakeModules/` | Configuração raiz CMake, opções de build, detecção de dependências | Sim | Sim | Alto impacto global: toda mudança afeta ambos os targets |
| `.github/workflows/android-arm64.yml` | Pipeline oficial CI do APK Android ARM64-v8a (Debug & Release) | N/A | N/A | Alinhar versões de NDK/SDK/CMake/Gradle com `android/app/build.gradle.kts` |
| `backups/` | Cópia/referência antiga (`backups/duckstation-playstore`), ignorada no `.gitignore` | Não | Não | **PROIBIDO editar** |

---

## 2. Diagrama de Fronteiras (Fluxo de Chamadas)

```text
Kotlin UI (MainActivity / SettingsActivity / EmulationActivity / XmbUi)
   │  (SharedPreferences via PrefsHelper.kt)
   ▼
NativeLib.kt  (external fun ... em package com.duckstation.android)
   │  (JNI: Java_com_duckstation_android_NativeLib_*)
   ▼
src/duckstation-android/jni_bridge.cpp
   │
   ├──► AndroidHost (android_host.cpp/.h) ──► Host::RunOnCoreThread(...) ──► src/core/* (System, Settings, GPU, SPU, BIOS, Cheats, Achievements)
   │
   └──► AndroidNetplay::NetplaySession (netplay_session.cpp/.h) ──► dep/recomp-net
```

### Regra de Ouro das Fronteiras
1. **Nunca pule camadas:** A UI Kotlin não acessa arquivos internos de `System` nem assume estado do emulador sem passar por `NativeLib` -> `jni_bridge.cpp` -> `AndroidHost`.
2. **Nunca inverta dependências:** `src/core/`, `src/util/` e `src/common/` **não podem** incluir headers de `src/duckstation-android/` nem de `src/duckstation-qt/`. A comunicação do núcleo para o frontend acontece via interfaces em `src/core/host.h` (`Host::*`) e callbacks de utilitários (`HTTPDownloader`, etc.).
3. **Nunca duplique UI ou configurações:**
   - Desktop usa `src/duckstation-qt/` + `src/core/settings.cpp`.
   - Android usa `android/app/src/main/java/com/duckstation/android/` (`PrefsHelper.kt`, `SettingsActivity.kt`, `XmbUi.kt`, `EmulationActivity.kt`) + `AndroidHost` (`android_host.cpp`) sincronizando com `Core` (`INISettingsInterface` + `Settings`).

---

## 3. Matriz de Decisão: "Quero implementar X — Onde mexo?"

1. **Nova opção de configuração no Android (ex.: vídeo, áudio, sistema, BIOS, texturas, conquistas, debug log):**
   - `PrefsHelper.kt` (chave + getters/setters em `SharedPreferences`)
   - UI Kotlin (`SettingsActivity.kt` e/ou menu rápido em `EmulationActivity.kt`)
   - `NativeLib.kt` (se precisar aplicar ao vivo no C++)
   - `src/duckstation-android/jni_bridge.cpp` + `android_host.h` + `android_host.cpp` (aplicar na `INISettingsInterface`/layer do `Core` e recarregar se o sistema estiver rodando)
   - Se for configuração nova do emulador em si: também `src/core/settings.h` e `src/core/settings.cpp` (preservando compatibilidade com `duckstation-qt`).

2. **Correção de renderização / Vulkan / OpenGL ES / Swapchain no Android:**
   - Se for ciclo de vida da `SurfaceView` / pausa / rotação / retorno de segundo plano: `EmulationActivity.kt` + `AndroidHost::SetSurface` em `src/duckstation-android/android_host.cpp`.
   - Se for bug interno de shader/rasterizer/GPU PS1: `src/core/gpu*.cpp` ou `src/util/gpu_device*.cpp`.

3. **Correção de controles físicos, touch overlay ou hotkeys Android:**
   - Layout/editor touch: `ControllerLayout.kt`, `ControllerEditorActivity.kt`, `EmulationActivity.kt`.
   - Mapeamento físico/XMB: `InputMapping.kt`, `XmbUi.kt`, `EmulationActivity.kt`.
   - Botões/eixos nativos PS1: `NativeLib.kt` (`BTN_*`, `AXIS_*`) <-> `android_host.cpp` <-> `src/core/analog_controller.cpp` / `pad.cpp`.

4. **Correção de HLE BIOS:**
   - Integração no DuckStation (`BIOS::HLE`, `CreateStubImage`, `HandleBreak`, `DoState`): `src/core/bios.cpp`, `src/core/bios_hle.cpp/.h`, `src/core/cpu_core.cpp`.
   - Implementação de syscalls/kernel PS1 HLE: `dep/psxhlebios/src/`.
   - Seletor de modo BIOS na UI Android: `PrefsHelper.kt`, `SettingsActivity.kt`, `NativeLib.kt`, `android_host.cpp`.

5. **Correção de Netplay LAN Android:**
   - Fluxo de sala/UI/Wi-Fi lock/permissões: `EmulationActivity.kt`, `AndroidManifest.xml`.
   - Sessão, admissão, pacing de frames, sync de estado TCP e beacon LAN: `src/duckstation-android/netplay_session.cpp/.h`, `src/duckstation-android/android_host.cpp`, `jni_bridge.cpp`.
   - Ganchos no loop de frame do Core: `src/core/system.cpp` (com extremo cuidado para não quebrar Desktop/single-player).

6. **Correção de Loja XMB / Downloads HTTP ou Torrent / Capas:**
   - UI e fluxo Android: `StoreCatalog.kt`, `TorrentStoreManager.kt`, `XmbUi.kt`, `XmbCovers.kt`, `MainActivity.kt`.
   - Backend HTTP usado pelo C++ no Android (ex.: RetroAchievements, covers nativos): `HttpHelper.kt` <-> `AndroidHTTPRequest` em `src/duckstation-android/jni_bridge.cpp`.
