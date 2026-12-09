# Regras de C++, CMake, Core, Save States e Dependências

Este guia protege o núcleo compartilhado (`src/common/`, `src/util/`, `src/core/`) e o sistema de build CMake contra erros de compilação, regressões no Desktop (`duckstation-qt`), corrupção de save states/shaders e quebras em `dep/`.

---

## 1. Restrições Globais de C++ e CMake

1. **Sem exceções e sem RTTI (`-fno-exceptions -fno-rtti`):**
   - Definido globalmente em `CMakeLists.txt` (`set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -fno-exceptions -fno-rtti")`) e também em `src/duckstation-android/CMakeLists.txt`.
   - `dep/CMakeLists.txt` configura `fmt` com `FMT_EXCEPTIONS=0`, `FMT_USE_RTTI=0`, `FMT_CPP_LIB_FILESYSTEM=0`.
   - **Proibido** usar `try`, `catch`, `throw`, `dynamic_cast`, `typeid`, `std::any` dependente de RTTI/exceções ou APIs que dependam de exceções C++. Para propagação de erro, use o padrão do repositório (`Error*`, `OptionalWithStatus`, retornos `bool` e logs `LOG_*`).

2. **Proibido build CMake *in-tree*:**
   - `CMakeLists.txt` aborta explicitamente se `${CMAKE_SOURCE_DIR} STREQUAL ${CMAKE_BINARY_DIR}`. Sempre use um diretório de build separado (`cmake -B build ...`) fora da árvore de código ou respeitando `.gitignore` (`/build/`, `/build-*/`).

3. **`CMAKE_BUILD_TYPE` obrigatório em CMake direto:**
   - `CMakeLists.txt` exige `CMAKE_BUILD_TYPE` entre `Debug|Devel|MinSizeRel|RelWithDebInfo|Release`.

4. **Precompiled Headers (`pch.h`) e `PSXHLEBIOS_SRCS`:**
   - `src/core/CMakeLists.txt` usa `target_precompile_headers(core PRIVATE "pch.h")`.
   - Já os fontes de `dep/psxhlebios/src/` (`PSXHLEBIOS_SRCS`) têm `SKIP_PRECOMPILE_HEADERS TRUE` e recebem `-include fi-platform-defines.h` e `-include fi-printf-redirect.h` a partir de `dep/psxhlebios/duckstation_shim/`.
   - **Não** remova esses shims nem misture includes incompatíveis entre `src/core` e `dep/psxhlebios`.

5. **Portabilidade obrigatória em `src/common`, `src/util` e `src/core`:**
   - Esses três módulos servem tanto ao build **Android** (`if(ANDROID)`) quanto ao build **Desktop Qt** (`else() add_subdirectory(duckstation-qt)`).
   - Ao alterar qualquer assinatura pública em `common/`, `util/` ou `core/`, verifique todos os call sites em **ambos** `src/duckstation-android/` e `src/duckstation-qt/` (além de `src/duckstation-regtest/`, `src/common-tests/`, `src/core-tests/`, `src/util-tests/`).

---

## 2. Regras Críticas do Núcleo (`src/core/`)

### 2.1 Acesso Thread-Safe às Settings (`src/core/core.h` e `src/core/settings.h`)
- Ao chamar `Core::GetSettingsInterface()`, `Core::GetBaseSettingsLayer()`, `Core::GetGameSettingsLayer()` ou `Core::GetInputSettingsLayer()`, **adquira antes** `auto lock = Core::GetSettingsLock();`.
- Ao escrever diretamente na camada base via `GetBaseSettingsLayer()`, lembre-se de chamar `Host::CommitBaseSettingChanges()` para persistência em disco.
- Novas configurações no `Settings::Serialize()` devem respeitar `SettingFlags` (`NoCopy`, `ControllerLayer`, `UserPreference`, `PostProcessing`, `MediaCapture`) para não contaminar overrides por jogo ou restaurar padrões incorretamente.

### 2.2 Save States e Netplay (`src/core/save_state_version.h`)
- `SAVE_STATE_VERSION` (atualmente `108`, mínimo `42`) protege a compatibilidade binária de save states e também impacta diretamente a transferência de estado do **Netplay** (`SaveStateDataToBuffer` / `LoadStateDataFromBuffer`).
- **Nunca** altere a ordem, o tipo ou a semântica de campos serializados em qualquer `DoState(StateWrapper& sw)` (incluindo `BIOS::HLE::DoState`) sem avaliar o impacto em `SAVE_STATE_VERSION` e sem garantir simetria exata entre salvar e carregar.
- Em lógica executada por frame (`System`, `CPU`, `GPU`, `SPU`, `Pad`, `BIOS::HLE`), preserve determinismo para não dessincronizar sessões de Netplay (`NetplaySession`).

### 2.3 Cache de Shaders (`src/core/shader_cache_version.h`)
- `SHADER_CACHE_VERSION` (atualmente `47`) controla a invalidação do cache de shaders compilados em disco.
- Se alterar a geração de shaders em `gpu_hw_shadergen.cpp` ou `video_shadergen.cpp`, avalie atualizar `SHADER_CACHE_VERSION` para impedir que usuários carreguem shaders incompatíveis em cache.

### 2.4 BIOS Externa e HLE BIOS (`src/core/bios.cpp`, `src/core/bios_hle.cpp/.h`)
- `BIOS::HLE` cria uma imagem stub de 512KB (`CreateStubImage`) e intercepta instruções `break` via `BIOS::HLE::HandleBreak(...)` em `cpu_core.cpp`.
- Mudanças no boot ou na detecção de BIOS em `src/core/bios.cpp` devem respeitar os 3 modos selecionáveis no Android (`Automático`, `BIOS Externa (.bin)`, `HLE Integrado`) e manter `BIOS::HLE::Reset()` / `BIOS::HLE::DoState()` consistentes.

---

## 3. Regras para `dep/` e `.gitignore`

- **`dep/recomp-net/include/recomp_net/config.h`:**
  - O `.gitignore` da raiz ignora `config.h` globalmente, mas contém a exceção `!dep/recomp-net/include/recomp_net/config.h`. Nunca apague essa exceção nem exclua esse arquivo sem substituir por geração determinística no build.
- **`dep/CMakeLists.txt`:**
  - Já força `RNET_ENABLE_ICE OFF`, `RNET_BUILD_EXAMPLES OFF`, `RNET_BUILD_TESTS OFF` para `recomp-net`. Não habilite módulos extras de `recomp-net` que exijam dependências não presentes no build Android (`libjuice` etc.) sem validar no CI Android.
- **`dep/prebuilt/`:**
  - Validado por `CMakeModules/DuckStationDependencies.cmake` e `dep/PREBUILT-SHA256SUMS`. Não altere paths ou versões no CMake sem atualizar os artefatos correspondentes.
- **Cabeçalhos de licença (`SPDX`):**
  - Preserve os avisos `SPDX-FileCopyrightText` e `SPDX-License-Identifier` (incluindo a restrição de empacotamento onde presente nos `CMakeLists.txt`).
