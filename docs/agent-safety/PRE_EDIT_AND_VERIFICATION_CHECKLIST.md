# Checklist Pré-Edição, Verificação e Critérios de Parada

Use este protocolo operacional em **toda** tarefa para evitar edições fora de lugar, regressões silenciosas ou declarações sem evidência.

---

## 1. Checklist Pré-Edição (Obrigatório Antes de Alterar Qualquer Arquivo)

1. **Confirmar o alvo real:**
   - A tarefa é **Android UI (Kotlin)**, **JNI/AndroidHost (`src/duckstation-android`)**, **Núcleo (`src/core`, `src/util`, `src/common`)**, **Desktop (`src/duckstation-qt`)** ou **Build/CI**?
   - Confirme no [ARCHITECTURE_BOUNDARIES.md](ARCHITECTURE_BOUNDARIES.md) que você não está editando o frontend errado nem `backups/`.
2. **Mapear todas as pontas afetadas:**
   - Use busca (`grep -rn`) para localizar **todos** os chamadores e declarações pareadas antes de editar.
   - Se tocar em `NativeLib.kt`, localizou a função correspondente em `jni_bridge.cpp` e `android_host.h/.cpp`?
   - Se tocar em `PrefsHelper.kt`, verificou onde a preferência é lida/aplicada no Kotlin **e** no C++?
   - Se tocar em `src/core/`, `src/util/` ou `src/common/`, verificou impacto em `src/duckstation-qt/` e `src/duckstation-android/`?
3. **Ler o contexto completo do bloco:**
   - Leia as funções afetadas inteiras antes de editar. Nunca faça patch cego baseado só em linha de `grep`.
4. **Checar invariantes de segurança:**
   - Android UI thread não bloqueia nem muta `Core`/`System` fora de `Host::RunOnCoreThread`.
   - C++ sem `try`/`catch`/`throw`, `dynamic_cast` ou `typeid`.
   - `Core::GetSettingsLock()` obtido antes de usar `SettingsInterface`.

---

## 2. Checklist Durante a Edição

- [ ] Alteração estritamente limitada ao escopo pedido pelo usuário.
- [ ] Nenhum arquivo em `backups/` modificado.
- [ ] Nenhuma string/assinatura JNI dessincronizada entre `NativeLib.kt` e `jni_bridge.cpp`.
- [ ] Novos arquivos `.cpp`/`.h` adicionados ao respectivo `CMakeLists.txt`.
- [ ] Cabeçalhos `SPDX` preservados e comentários úteis mantidos.
- [ ] Nenhum código morto, log temporário de debug ou workaround silencioso deixado para trás.

---

## 3. Verificação Pós-Edição (Comandos Reais)

Escolha a verificação compatível com o que foi alterado (e só reporte como aprovado o que foi realmente executado após a **última** edição):

### Alterações em Android (Kotlin, JNI, `src/duckstation-android/`, `src/core/`, `dep/`)
- Build local Debug/Release via Gradle (equivalente ao `.github/workflows/android-arm64.yml`):
  ```bash
  gradle -p android assembleDebug --no-daemon
  ```
  (Ou `assembleDebug assembleRelease --no-daemon` quando validar release completo.)
- Observação: exige `android/local.properties` apontando para o Android SDK com `compileSdk 34`, `ndk 28.2.13676358`, `cmake 3.31.6` e `android/app/src/main/jniLibs/arm64-v8a/libshaderc_shared.so` presente.

### Alterações em `src/core/`, `src/util/`, `src/common/` ou `src/duckstation-qt/`
- Configure fora da árvore (`-B build-check`) com `CMAKE_BUILD_TYPE` válido e compile os alvos afetados (se as dependências pré-compiladas da plataforma estiverem presentes em `dep/prebuilt/`):
  ```bash
  cmake -B build-check -DCMAKE_BUILD_TYPE=RelWithDebInfo -DBUILD_TESTS=ON
  cmake --build build-check -j
  ```
- Não comite o diretório `build-check/` (mantenha-o sob `/build-*/` que já está no `.gitignore` ou remova se temporário, conforme o pedido).

### Verificação de Higiene Git (Sempre Obrigatória)
```bash
git status --short
git diff --stat
```
Confirme que:
- Não apareceram arquivos gerados (`build/`, `.gradle/`, `.cxx/`, `local.properties`, `config.h` fora da exceção `dep/recomp-net/include/recomp_net/config.h`).
- Apenas os arquivos esperados foram tocados.

---

## 4. Quando PARAR e Perguntar ao Usuário

Pare imediatamente e peça confirmação antes de continuar se:
1. A correção exigir alterar **assinaturas públicas do Core** compartilhadas com `duckstation-qt` e não estiver claro se o escopo cobre Desktop.
2. A mudança exigir alterar **`SAVE_STATE_VERSION`**, formato de **Memory Card**, ou protocolo de **Netplay** (pode quebrar compatibilidade com saves/clientes existentes).
3. Faltar ferramenta/SDK local para validar um build nativo crítico (reporte exatamente o que não pôde ser compilado/testado em vez de assumir que funciona).
4. Houver conflito entre comportamento documentado/existente (ex.: `applicationId` vs `namespace`, modo HLE vs BIOS externa) e o pedido não especificar qual prevalece.
