# Changelog

## Mudanças após o último commit (`7bdb54c`)

### Menu In-Game e Tela Cheia (Android)
- **Tela cheia sem faixa preta**: atualizado `EmulationActivity.hideSystemUI()` com `FLAG_FULLSCREEN`, flags de modo imersivo e `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` (além de `onWindowFocusChanged`), estendendo a imagem do jogo até a área do recorte da câmera (notch/cutout).
- **Editar Controles no menu in-game**: adicionado o atalho **Editar Controles** no menu XMB de pausa (`EmulationActivity`), abrindo o `ControllerEditorActivity` e recarregando automaticamente posição, tamanho e opacidade dos botões virtuais ao voltar para o jogo.
- **Ícone de Conquistas no menu in-game**: adicionado o ícone de troféu (`xmb/menu/achievements_ingame.png` / `Xmb.ICON_ACHIEVEMENTS_INGAME`) ao item **Conquistas** do menu XMB in-game.

### Editor de Controles
- **Layout 1:1 em tela cheia**: alterado o `ControllerEditorActivity` para usar `FrameLayout` em tela inteira com painel de controles flutuante e recolhível (`Ocultar` / `Painel`), grade cobrindo toda a área visível e limites de movimentação ajustados à proporção real da tela.

### Big Picture UI
- **Atalho de controles no menu de pausa**: adicionada a opção **Controller Settings** em `FullscreenUI::DrawPauseMenu` (`src/core/fullscreenui.cpp`).

## Mudanças após a última release (`6f0003f`)

### Controles Virtuais
- **Novos ícones vetoriais**: substituídos os ícones dos botões (`L1`, `L2`, `R1`, `R2`, `△`, `□`, `○`, `✕`, `SELECT`, `START`), D-Pad e analógicos pelos novos drawables XML com feedback visual ao pressionar.
- **D-Pad unificado**: os 4 botões direcionais foram combinados em um único controle alinhado em cruz (`VirtualDpadView` / `ControlShape.DPAD`), com suporte a deslizamento do polegar e diagonais.
- **Analógicos virtuais**: corrigido o dimensionamento proporcional do knob em `onMeasure`, desativado o recorte nas bordas e ajustado o raio de movimento.
- **Editor de controles**: atualizado `ControllerEditorActivity` para exibir e mover o D-Pad como um bloco único e renderizar os novos vetores dos botões e analógicos.

### Cheats (`chtdb`)
- **Base de dados integrada**: adicionados `cheats.zip` e `patches.zip` do repositório oficial `duckstation/chtdb` aos assets do app, com extração automática para `resources/` na inicialização.
- **Suporte nativo no Android**: implementado leitor de arquivos `.cht` via `minizip` em `CheatArchive` (`src/core/cheats.cpp`) e corrigida a inicialização de `EmuFolders::Resources` em `AndroidHost::Initialize`.
- **Menu de Cheats in-game**: adicionada integração JNI (`IsCheatsEnabled`, `SetCheatsEnabled`, `GetCheatList`, `SetCheatEnabled`) e diálogo nativo com interruptor principal, categorias, descrições e opções por cheat, salvando no `.ini` individual de cada jogo e aplicando ao vivo.

### Menu In-Game e Vídeo
- **Ações do menu de pausa**: corrigido `onItemActivated` no menu XMB in-game para executar a ação do item selecionado.
- **Opacidade e contraste**: aumentada a opacidade dos itens não selecionados no menu XMB, escurecido o overlay de pausa (`#EB0B0F17`) e aplicado tema escuro (`Theme_DeviceDefault_Dialog_Alert`) aos diálogos in-game.
- **Tela cheia (Fullscreen)**: corrigida a opção de preenchimento total da tela enviando `"Stretch To Fill"` ao core (`Fullscreen (Stretch To Fill)`).

### Estabilidade e Texturas
- **Prevenção de OOM em texturas HD**: limitado o tamanho máximo de páginas de textura compostas em `GPUTextureCache::ComposeTextureReplacements` para `2048×2048` no Android, evitando consumo excessivo de memória GPU (`GfxDev`) e encerramento do app pelo LMK.
