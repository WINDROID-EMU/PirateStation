# Guia de Segurança Android, JNI, Threads e Ciclo de Vida

Este guia cobre os pontos mais sensíveis da camada Android (`android/app/` + `src/duckstation-android/`), onde pequenas mudanças costumam causar crashes nativos (`SIGSEGV`, `UnsatisfiedLinkError`), travamentos (`ANR`) ou regressões de ciclo de vida.

---

## 1. Contrato de Pacote vs `applicationId`

No arquivo `android/app/build.gradle.kts`:
- `namespace = "com.duckstation.android"`
- `applicationId = "com.piratestation.android"`

No arquivo `android/app/src/main/AndroidManifest.xml`:
- `<provider android:name=".ApkFileProvider" android:authorities="${applicationId}.apkprovider" ... />`
- As Activities (`.MainActivity`, `.SettingsActivity`, `.ControllerEditorActivity`, `.EmulationActivity`) resolvem relativas ao `namespace` (`com.duckstation.android`).

### Regra Obrigatória
- **NUNCA** confunda `applicationId` (`com.piratestation.android`) com o pacote JNI/Kotlin (`com.duckstation.android`).
- Toda declaração `external fun` em `android/app/src/main/java/com/duckstation/android/NativeLib.kt` **DEVE** corresponder exatamente a uma função exportada em `src/duckstation-android/jni_bridge.cpp` com prefixo:
  `Java_com_duckstation_android_NativeLib_<nomeDoMetodo>`
- Ao alterar tipos ou ordem de parâmetros em `NativeLib.kt`, atualize **no mesmo commit/edição**:
  1. `android/app/src/main/java/com/duckstation/android/NativeLib.kt`
  2. `src/duckstation-android/jni_bridge.cpp`
  3. `src/duckstation-android/android_host.h` e `android_host.cpp` (ou `netplay_session.h/.cpp`)
  4. Todos os call sites em Kotlin (`MainActivity.kt`, `EmulationActivity.kt`, `SettingsActivity.kt`, `XmbUi.kt`, etc.).

---

## 2. Regras de Threading e Sincronização

Existem pelo menos 4 domínios de thread ativos durante uma sessão no Android:
1. **Android UI Thread** (Main Looper — callbacks de `Activity`, `SurfaceHolder.Callback`, `Handler`, toques e botões).
2. **Core Thread** (thread nativa gerenciada por `AndroidHost` onde `System`, `CPU`, `SPU`, `CDROM` e `Core` executam).
3. **GPU / Video Thread** (`VideoThread` + backend OpenGL ES / Vulkan apresentando no `ANativeWindow`).
4. **Threads auxiliares** (`HTTPDownloader` / `AndroidHTTPRequest`, Netplay state sync thread em `NetplaySession`, `libtorrent4j` em `TorrentStoreManager.kt`).

### Regras Invioláveis de Threading
1. **Mutação do Core só na Core Thread:**
   - Funções JNI chamadas pela UI Thread devem delegar alterações de estado do emulador via `Host::RunOnCoreThread(...)` (ver `android_host.cpp`).
2. **`StopEmulation()` é não-bloqueante:**
   - `AndroidHost::StopEmulation()` enfileira `System::ShutdownSystem(false)` em `Host::RunOnCoreThread(...)` sem bloquear a UI Thread. **Nunca** transforme `StopEmulation()` em espera síncrona bloqueante na Main Thread (risco direto de ANR em `EmulationActivity.onDestroy`).
3. **`SetSurface(nullptr, ...)` deve sincronizar antes de `surfaceDestroyed()` retornar:**
   - Quando `window == nullptr`, `AndroidHost::SetSurface` executa `VideoThread::RecreateRenderWindow()` + `VideoThread::RunOnThreadAndSync(...)` na core thread com espera limitada (`wait_for(..., 300ms)`) para garantir que a GPU não continue apresentando em um `ANativeWindow` já destruído pelo sistema Android.
   - Ao passar uma `Surface` válida ou redimensionada, respeite o gerenciamento de referência `ANativeWindow_release` em `s_state.surface_mutex` para não vazar nem liberar duas vezes o `ANativeWindow`.
4. **Guarda de instância em `EmulationActivity`:**
   - `EmulationActivity` mantém `companion object { private var activeInstanceId: Int = 0 }` e `private var instanceId: Int = 0`.
   - Callbacks de ciclo de vida (`onPause` / `onDestroy` / teardown) devem continuar respeitando essa guarda para que uma instância antiga sendo destruída não pare a emulação recém-iniciada por uma nova instância.
5. **Callbacks JNI de threads nativas (`AndroidHTTPRequest`):**
   - Threads C++ que chamam a JVM (como `AndroidHTTPRequest` em `jni_bridge.cpp`) devem verificar `GetEnv`, fazer `AttachCurrentThread` apenas quando `JNI_EDETACHED`, usar `PushLocalFrame`/`PopLocalFrame` e fazer `DetachCurrentThread` somente se anexaram naquela chamada.

---

## 3. Persistência de Configurações (Kotlin <-> C++)

No Android, as configurações possuem duas camadas que precisam permanecer coerentes:
- **Camada Kotlin:** `SharedPreferences` (`"duckstation_prefs"`) centralizada em `PrefsHelper.kt`.
- **Camada C++:** `INISettingsInterface` (`settings.ini` global e arquivos `.ini` por jogo via `Core::GetGameSettingsLayer()`), aplicados e salvos em `android_host.cpp`.

### Regra para Novas Configurações
Nunca grave apenas em `PrefsHelper.kt` esperando que o emulador leia sozinho, nem grave só no INI esperando que a UI reflita. Sempre verifique:
1. Valor padrão idêntico em `PrefsHelper.kt` e na inicialização em `android_host.cpp`.
2. Aplicação na inicialização (`nativeInitialize` / carregamento de `EmulationActivity`) **e** aplicação em tempo real quando alterada durante o jogo.
3. Interação com **Per-Game Settings** (`nativeGetGameSettings`, `nativeSetGameSetting`, `nativeClearGameSettings`): configurações por jogo têm prioridade sobre a camada base; respeite `SettingFlags` em `src/core/settings.h`.

---

## 4. Build Nativo Android e Dependências

Conforme `android/app/build.gradle.kts` e `.github/workflows/android-arm64.yml`:
- ABI alvo única configurada: `arm64-v8a`.
- `minSdk = 30`, `compileSdk = 34`, `targetSdk = 34`.
- `ndkVersion = "28.2.13676358"`, CMake `"3.31.6"`, `ANDROID_STL = c++_shared`, `ENABLE_OPENGL = ON`, `ENABLE_VULKAN = ON`.
- `libshaderc_shared.so` é esperada em `android/app/src/main/jniLibs/arm64-v8a/libshaderc_shared.so` (construída a partir do NDK no CI caso ausente).
- O CMake raiz é acionado pelo Gradle (`externalNativeBuild.cmake.path = file("../../CMakeLists.txt")`) compilando o target `duckstation-android`.
- **Atenção:** `src/duckstation-android/CMakeLists.txt` também possui um bloco `if(CMAKE_SOURCE_DIR STREQUAL CMAKE_CURRENT_SOURCE_DIR)` para uso standalone com `ANDROID_DEPS_DIR`, mas o build oficial do APK entra pelo `CMakeLists.txt` da raiz! Se adicionar um `.cpp`/`.h` em `src/duckstation-android/`, adicione em `ANDROID_HOST_SRCS`.
