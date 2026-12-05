package com.duckstation.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream

/**
 * XMB settings frontend. The horizontal axis carries every emulator configuration group and the
 * vertical axis carries the options themselves (tap to change, badge shows the current value).
 */
class SettingsActivity : Activity() {

    companion object {
        const val EXTRA_CATEGORY = "extra_category"
        private const val REQUEST_PICK_BIOS = 3001
        private const val REQUEST_ADD_GAME_DIR = 3002
    }

    private lateinit var categoryBar: XmbCategoryBar
    private lateinit var itemList: XmbItemList
    private lateinit var statusLine: TextView

    private var currentCategory = 0
    private var singleCategoryMode = false
    private lateinit var titleView: TextView
    private val categorySelection = IntArray(10)
    private val categoryItems = mutableListOf<MutableList<XmbItem>>()

    private val categoryLabels = listOf(
        "Geral", "BIOS", "Console", "Biblioteca", "Gráficos",
        "Texturas", "Conquistas", "Áudio", "Mem. Cards", "Controles"
    )
    // XMB menu icons from the reference theme (free floating white line art).
    private val categoryIcons = listOf(
        Xmb.ICON_ADVANCED, Xmb.ICON_SYSTEM, Xmb.ICON_GAMES, Xmb.ICON_SCRAPER, Xmb.ICON_UI,
        Xmb.ICON_UI, Xmb.ICON_ACHIEVEMENTS, Xmb.ICON_SOUND, Xmb.ICON_FOLDER, Xmb.ICON_CONTROLLERS
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        ensureNativeInitialized()

        repeat(categoryLabels.size) { categoryItems.add(mutableListOf()) }

        val hasCategoryExtra = intent.hasExtra(EXTRA_CATEGORY)
        val initialCategory = intent.getIntExtra(EXTRA_CATEGORY, 0).coerceIn(0, categoryLabels.lastIndex)
        singleCategoryMode = hasCategoryExtra
        currentCategory = initialCategory

        val root = FrameLayout(this)
        root.addView(XmbWaveBackground(this), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        content.addView(buildTopBar(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(View(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, if (singleCategoryMode) 0.03f else 0.055f))

        categoryBar = XmbCategoryBar(this).apply {
            setCategories(categoryLabels, categoryIcons)
            visibility = if (singleCategoryMode) View.GONE else View.VISIBLE
            onCategorySelected = { index ->
                XmbSound.systemBrowse(this@SettingsActivity)
                selectCategory(index)
            }
        }
        content.addView(categoryBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        content.addView(View(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, if (singleCategoryMode) 0f else 0.02f))

        itemList = XmbItemList(this).apply {
            setPadding(Xmb.dp(this@SettingsActivity, 18f), 0, Xmb.dp(this@SettingsActivity, 10f), 0)
            onItemActivated = { index ->
                XmbSound.select(this@SettingsActivity)
                categoryItems.getOrNull(currentCategory)?.getOrNull(index)?.action?.invoke()
            }
            onSelectionChanged = { index ->
                XmbSound.scroll(this@SettingsActivity)
                categorySelection[currentCategory] = index
            }
        }
        content.addView(itemList, LinearLayout.LayoutParams(MATCH_PARENT, 0, if (singleCategoryMode) 0.85f else 0.78f))

        content.addView(buildLegend(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        root.addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(root)

        categoryBar.select(initialCategory, notify = false)
        rebuildItems()
    }

    override fun onResume() {
        super.onResume()
        // The window is ready here, so the system bars can be hidden safely.
        hideXmbSystemUi()
        ensureNativeInitialized()
        refreshStatusLine()
        rebuildItems()
    }

    /** PS3-style full screen: lays the XMB out behind the bars and hides them (no black strip). */
    @Suppress("DEPRECATION")
    private fun hideXmbSystemUi() {
        window.setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

        // Draw into the camera cutout too, otherwise MIUI keeps a black strip there.
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        window.insetsController?.let { controller ->
            controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus)
            hideXmbSystemUi()
    }

    // ---------------------------------------------------------------------------------------------
    // XMB shell
    // ---------------------------------------------------------------------------------------------

    private fun buildTopBar(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Xmb.dp(this@SettingsActivity, 12f), Xmb.dp(this@SettingsActivity, 14f), Xmb.dp(this@SettingsActivity, 16f), 0)
        }

        val back = Xmb.squareIcon(this, "←", 36, false, Color.WHITE, 16f).apply {
            setOnClickListener { finish() }
        }
        row.addView(back, LinearLayout.LayoutParams(Xmb.dp(this, 36f), Xmb.dp(this, 36f)))

        titleView = TextView(this).apply {
            text = if (singleCategoryMode) categoryLabels[currentCategory] else ""
            textSize = 18f
            typeface = Xmb.bold(this@SettingsActivity)
            setTextColor(Color.WHITE)
            Xmb.shadow(this)
            visibility = if (singleCategoryMode) View.VISIBLE else View.GONE
        }
        row.addView(titleView, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            leftMargin = Xmb.dp(this@SettingsActivity, 14f)
        })

        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        // Clock, date and status line removed: the XMB is cleaner and the screen stays full.
        statusLine = TextView(this)
        return row
    }

    private fun buildLegend(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Xmb.dp(this@SettingsActivity, 20f), Xmb.dp(this@SettingsActivity, 8f), Xmb.dp(this@SettingsActivity, 20f), Xmb.dp(this@SettingsActivity, 14f))
        }
        row.addView(Xmb.legendItem(this, Xmb.BUTTON_B, null, "Alterar"))
        if (!singleCategoryMode)
            row.addView(Xmb.legendItem(this, null, "◀▶", "Categoria"))
        row.addView(Xmb.legendItem(this, null, "▲▼", "Rolar"))
        return row
    }

    private fun refreshStatusLine() {
        statusLine.text = "${categoryLabels.size} grupos • RA: ${achievementsShortStatus()}"
    }

    private fun achievementsShortStatus(): String {
        return try {
            val state = NativeLib.nativeGetAchievementsState()
            when {
                state.size < 15 -> "OFF"
                state[2] == "1" -> "ON (${state[3]})"
                state[12] == "1" -> "LOGIN..."
                else -> "OFF"
            }
        } catch (e: Throwable) {
            "OFF"
        }
    }

    private fun selectCategory(index: Int) {
        currentCategory = index.coerceIn(0, categoryLabels.size - 1)
        rebuildItems()
    }

    private fun rebuildItems() {
        categoryItems[currentCategory] = buildCategoryItems(currentCategory)
        itemList.setItems(categoryItems[currentCategory], categorySelection[currentCategory])
        categorySelection[currentCategory] = itemList.selectedIndex
        refreshStatusLine()
    }

    private fun applyAndRefresh() {
        PrefsHelper.applyAllSettingsToNative(this)
        rebuildItems()
    }

    private fun dp(value: Int): Int = Xmb.dp(this, value.toFloat())

    // ---------------------------------------------------------------------------------------------
    // Item builders
    // ---------------------------------------------------------------------------------------------

    private fun buildCategoryItems(category: Int): MutableList<XmbItem> {
        val items = mutableListOf<XmbItem>()
        when (category) {
            0 -> buildGeneralItems(items)
            1 -> buildBiosItems(items)
            2 -> buildConsoleItems(items)
            3 -> buildLibraryItems(items)
            4 -> buildGraphicsItems(items)
            5 -> buildTextureItems(items)
            6 -> buildAchievementItems(items)
            7 -> buildAudioItems(items)
            8 -> buildMemoryCardItems(items)
            else -> buildControllerItems(items)
        }
        return items
    }

    private fun switchItem(
        title: String,
        subtitle: String,
        key: String,
        defaultValue: Boolean,
        onChanged: ((Boolean) -> Unit)? = null
    ): XmbItem {
        val prefs = PrefsHelper.prefs(this)
        val value = prefs.getBoolean(key, defaultValue)
        return XmbItem(
            title, subtitle, if (value) "ON" else "OFF",
            if (value) Xmb.PS1_TRIANGLE else 0x99FFFFFF.toInt()
        ) {
            val next = !PrefsHelper.prefs(this).getBoolean(key, defaultValue)
            PrefsHelper.prefs(this).edit().putBoolean(key, next).apply()
            onChanged?.invoke(next)
            applyAndRefresh()
        }
    }

    private fun listItem(
        title: String,
        options: Array<String>,
        currentIndex: Int,
        onSelected: (Int) -> Unit
    ): XmbItem {
        val index = currentIndex.coerceIn(0, options.lastIndex)
        return XmbItem(
            title, "Atual: ${options[index]}", "${index + 1}/${options.size}", Xmb.ACCENT
        ) {
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(options, index) { dialog, which ->
                    onSelected(which)
                    dialog.dismiss()
                    applyAndRefresh()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun actionItem(
        title: String,
        subtitle: String,
        badge: String,
        badgeColor: Int = Color.WHITE,
        action: () -> Unit
    ): XmbItem {
        return XmbItem(title, subtitle, badge, badgeColor) { action() }
    }

    private fun buildGeneralItems(items: MutableList<XmbItem>) {
        val prefs = PrefsHelper.prefs(this)
        items.add(switchItem(
            "Mostrar FPS e Velocidade",
            "Exibe a taxa de quadros e a porcentagem de velocidade no canto",
            PrefsHelper.KEY_SHOW_FPS, false
        ))

        items.add(actionItem(
            "Gerenciar Acesso a Arquivos",
            if (Environment.isExternalStorageManager()) "Concedido — pastas externas podem ser lidas" else
                "Necessário — conceder acesso a todos os arquivos",
            "PERM", Xmb.PS1_CIRCLE
        ) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        })

        items.add(actionItem(
            "Atualizar Estado",
            "Reaplicar todas as configurações no núcleo de emulação",
            "↻", Xmb.PS1_YELLOW
        ) {
            PrefsHelper.applyAllSettingsToNative(this)
            Toast.makeText(this, "Configurações aplicadas", Toast.LENGTH_SHORT).show()
        })

        items.add(XmbItem(
            "Versão",
            "DuckStation Android • arm64-v8a • XMB",
            "INFO", 0x99FFFFFF.toInt()
        ) {
            Toast.makeText(this, "DuckStation XMB para Android (arm64-v8a)", Toast.LENGTH_SHORT).show()
        })
    }

    private fun buildBiosItems(items: MutableList<XmbItem>) {
        val prefs = PrefsHelper.prefs(this)
        val installed = prefs.getString(PrefsHelper.KEY_BIOS_NAME, null)
        items.add(actionItem(
            "Selecionar Arquivo BIOS",
            installed?.let { "Instalado: $it" } ?: "Nenhum BIOS selecionado (.bin)",
            "BIOS", Xmb.PS1_CROSS
        ) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            startActivityForResult(intent, REQUEST_PICK_BIOS)
        })

        items.add(switchItem(
            "Fast Boot (pular abertura)",
            "Ignora o logo de inicialização do PlayStation e inicia o jogo direto",
            PrefsHelper.KEY_FAST_BOOT, false
        ))
    }

    private fun buildConsoleItems(items: MutableList<XmbItem>) {
        val prefs = PrefsHelper.prefs(this)
        items.add(listItem(
            "Região do Console",
            PrefsHelper.CONSOLE_REGION_LABELS,
            prefs.getInt(PrefsHelper.KEY_CONSOLE_REGION, 0)
        ) { prefs.edit().putInt(PrefsHelper.KEY_CONSOLE_REGION, it).apply() })

        items.add(listItem(
            "Modo de Execução da CPU",
            PrefsHelper.CPU_MODE_LABELS,
            prefs.getInt(PrefsHelper.KEY_CPU_MODE, 2)
        ) { prefs.edit().putInt(PrefsHelper.KEY_CPU_MODE, it).apply() })
    }

    private fun buildLibraryItems(items: MutableList<XmbItem>) {
        items.add(actionItem(
            "Adicionar Pasta de Jogos",
            "Escolher um diretório com imagens de PS1 (ISO, CUE, CHD, PBP)",
            "DIR", Xmb.PS1_CROSS
        ) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQUEST_ADD_GAME_DIR)
        })

        items.add(actionItem(
            "Reescanear Todos os Jogos",
            "Atualiza o catálogo a partir dos diretórios configurados",
            "SCAN", Xmb.PS1_SQUARE
        ) {
            val dirs = PrefsHelper.getGameDirs(this).toTypedArray()
            Thread {
                val entries = NativeLib.nativeScanGames(dirs, true)
                runOnUiThread {
                    Toast.makeText(this, "${entries.size} jogo(s) encontrados", Toast.LENGTH_SHORT).show()
                }
            }.start()
        })

        val dirs = PrefsHelper.getGameDirs(this)
        if (dirs.isEmpty()) {
            items.add(actionItem(
                "Nenhuma Pasta Configurada",
                "Toque para adicionar o diretório das suas imagens de PS1",
                "—", 0x99FFFFFF.toInt()
            ) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQUEST_ADD_GAME_DIR)
            })
        } else {
            for (dir in dirs) {
                items.add(actionItem(
                    "Pasta de Jogos",
                    dir,
                    "DIR", Color.WHITE
                ) {
                    AlertDialog.Builder(this)
                        .setTitle("Remover Pasta")
                        .setMessage(dir)
                        .setPositiveButton("Remover") { _, _ ->
                            val updated = PrefsHelper.getGameDirs(this)
                            updated.remove(dir)
                            PrefsHelper.setGameDirs(this, updated)
                            applyAndRefresh()
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                })
            }
        }
    }

    private fun buildGraphicsItems(items: MutableList<XmbItem>) {
        val prefs = PrefsHelper.prefs(this)
        items.add(listItem(
            "Renderer", PrefsHelper.RENDERER_LABELS,
            prefs.getInt(PrefsHelper.KEY_RENDERER, NativeLib.RENDERER_OPENGL_ES)
        ) { prefs.edit().putInt(PrefsHelper.KEY_RENDERER, it).apply() })

        val resScale = prefs.getInt(PrefsHelper.KEY_RES_SCALE, 1)
        items.add(listItem(
            "Escala de Resolução Interna", PrefsHelper.RESOLUTION_LABELS,
            PrefsHelper.RESOLUTION_SCALES.indexOf(resScale).coerceAtLeast(0)
        ) { prefs.edit().putInt(PrefsHelper.KEY_RES_SCALE, PrefsHelper.RESOLUTION_SCALES[it]).apply() })

        items.add(listItem(
            "Filtro de Texturas", PrefsHelper.TEXTURE_FILTER_LABELS,
            prefs.getInt(PrefsHelper.KEY_TEX_FILTER, 0)
        ) { prefs.edit().putInt(PrefsHelper.KEY_TEX_FILTER, it).apply() })

        items.add(listItem(
            "Proporção de Tela", PrefsHelper.ASPECT_RATIO_LABELS,
            prefs.getInt(PrefsHelper.KEY_ASPECT_RATIO, 0)
        ) { prefs.edit().putInt(PrefsHelper.KEY_ASPECT_RATIO, it).apply() })

        items.add(switchItem(
            "Correção de Geometria (PGXP)",
            "Reduz o tremor de polígonos e o warping de texturas do PS1",
            PrefsHelper.KEY_PGXP, false
        ))

        items.add(switchItem(
            "Widescreen Hack",
            "Renderiza a geometria 3D em 16:9 em vez de cortar a imagem",
            PrefsHelper.KEY_WIDESCREEN, false
        ))

        items.add(switchItem(
            "True Color (24-bit)",
            "Desativa o dithering de 15 bits para gradientes mais suaves",
            PrefsHelper.KEY_TRUE_COLOR, true
        ))
    }

    private fun buildTextureItems(items: MutableList<XmbItem>) {
        val prefs = PrefsHelper.prefs(this)
        items.add(switchItem(
            "Ativar Cache de Texturas",
            "Necessário para dump e substituição de texturas",
            PrefsHelper.KEY_TEX_CACHE, true
        ))

        items.add(switchItem(
            "Ativar Substituição de Texturas",
            "Carrega texturas PNG personalizadas da pasta de texturas",
            PrefsHelper.KEY_TEX_REPLACE_ENABLE, false
        ))

        items.add(switchItem(
            "Substituição de Escritas VRAM",
            "Substitui texturas enviadas por transferências CPU→VRAM",
            PrefsHelper.KEY_TEX_REPLACE_VRAM, false
        ))

        items.add(switchItem(
            "Pré-carregar Texturas",
            "Carrega todas as texturas de substituição na inicialização do jogo",
            PrefsHelper.KEY_TEX_PRELOAD, false
        ))

        items.add(switchItem(
            "Dump de Texturas",
            "Salva as texturas do jogo como PNG para edição",
            PrefsHelper.KEY_TEX_DUMP, false
        ))

        items.add(switchItem(
            "Dump de Escritas VRAM",
            "Salva texturas de escrita direta na VRAM como PNG",
            PrefsHelper.KEY_TEX_DUMP_VRAM, false
        ))

        items.add(actionItem(
            "Diretório de Texturas",
            PrefsHelper.getTexturesDir(this),
            "DIR", 0x99FFFFFF.toInt()
        ) {
            Toast.makeText(this, PrefsHelper.getTexturesDir(this), Toast.LENGTH_LONG).show()
        })
    }

    private fun buildAchievementItems(items: MutableList<XmbItem>) {
        val prefs = PrefsHelper.prefs(this)
        items.add(switchItem(
            "Ativar RetroAchievements",
            "Rastreia conquistas, leaderboards e rich presence durante o jogo",
            PrefsHelper.KEY_ACHIEVEMENTS_ENABLED, false
        ) { applyAchievementPrefs() })

        items.add(switchItem(
            "Modo Hardcore",
            "Desativa save states, rewind e cheats. Vale a partir do próximo jogo",
            PrefsHelper.KEY_ACHIEVEMENTS_HARDCORE, false
        ) { applyAchievementPrefs() })

        items.add(switchItem(
            "Notificações de Conquistas",
            "Mostra o popup com o ícone ao desbloquear conquistas",
            PrefsHelper.KEY_ACHIEVEMENTS_NOTIFICATIONS, true
        ) { applyAchievementPrefs() })

        items.add(actionItem(
            "Conta RetroAchievements",
            achievementsStatusText(),
            "RA", Xmb.PS1_YELLOW
        ) { showAchievementsAccountDialog() })

        items.add(actionItem(
            "Criar Conta",
            "Abre retroachievements.org no navegador",
            "WEB", Xmb.ACCENT
        ) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://retroachievements.org/register")))
        })
    }

    private fun buildAudioItems(items: MutableList<XmbItem>) {
        val prefs = PrefsHelper.prefs(this)
        items.add(listItem(
            "Backend de Áudio", PrefsHelper.AUDIO_BACKEND_LABELS,
            prefs.getInt(PrefsHelper.KEY_AUDIO_BACKEND, NativeLib.AUDIO_AAUDIO)
        ) { prefs.edit().putInt(PrefsHelper.KEY_AUDIO_BACKEND, it).apply() })

        val volume = prefs.getInt(PrefsHelper.KEY_AUDIO_VOLUME, 100)
        items.add(XmbItem(
            "Volume de Saída", "Ganho da saída de áudio", "$volume%", Xmb.ACCENT
        ) { showVolumeDialog() })

        items.add(switchItem(
            "Silenciar Áudio",
            "Silencia toda a saída de som emulada",
            PrefsHelper.KEY_AUDIO_MUTED, false
        ))
    }

    private fun buildMemoryCardItems(items: MutableList<XmbItem>) {
        val prefs = PrefsHelper.prefs(this)
        items.add(listItem(
            "Tipo do Slot 1", PrefsHelper.MEMCARD_TYPE_LABELS,
            prefs.getInt(PrefsHelper.KEY_MEMCARD1, 2)
        ) { prefs.edit().putInt(PrefsHelper.KEY_MEMCARD1, it).apply() })

        items.add(listItem(
            "Tipo do Slot 2", PrefsHelper.MEMCARD_TYPE_LABELS,
            prefs.getInt(PrefsHelper.KEY_MEMCARD2, 0)
        ) { prefs.edit().putInt(PrefsHelper.KEY_MEMCARD2, it).apply() })
    }

    private fun buildControllerItems(items: MutableList<XmbItem>) {
        items.add(switchItem(
            "DualShock (Controle Analógico)",
            "Usa o controle analógico (DualShock) no lugar do controle digital",
            PrefsHelper.KEY_ANALOG_CONTROLLER, true
        ))

        items.add(switchItem(
            "Mostrar Controles na Tela",
            "Exibe o overlay de controle virtual quadrado durante o jogo",
            PrefsHelper.KEY_SHOW_TOUCH_CONTROLS, true
        ))

        items.add(XmbItem(
            "Editor do Controle Virtual",
            "Grade para mover os botões, com opacidade e tamanho por botão",
            "EDIT", Xmb.ACCENT, iconAsset = Xmb.ICON_CONTROLLERS
        ) {
            startActivity(Intent(this, ControllerEditorActivity::class.java))
        })
    }

    private fun showVolumeDialog() {
        val prefs = PrefsHelper.prefs(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Xmb.dp(this@SettingsActivity, 20f), Xmb.dp(this@SettingsActivity, 12f),
                Xmb.dp(this@SettingsActivity, 20f), 0)
        }
        val valueLabel = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
        }
        val seekBar = SeekBar(this).apply {
            max = 100
            progress = PrefsHelper.prefs(this@SettingsActivity).getInt(PrefsHelper.KEY_AUDIO_VOLUME, 100)
            setPadding(0, Xmb.dp(this@SettingsActivity, 10f), 0, Xmb.dp(this@SettingsActivity, 6f))
        }
        valueLabel.text = "${seekBar.progress}%"
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                valueLabel.text = "$progress%"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        container.addView(valueLabel)
        container.addView(seekBar)

        AlertDialog.Builder(this)
            .setTitle("Volume de Saída")
            .setView(container)
            .setPositiveButton("Salvar") { _, _ ->
                PrefsHelper.prefs(this).edit()
                    .putInt(PrefsHelper.KEY_AUDIO_VOLUME, seekBar.progress).apply()
                applyAndRefresh()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------------------------------------------------------------------------------------------
    // RetroAchievements account
    // ---------------------------------------------------------------------------------------------

    private fun ensureNativeInitialized() {
        PrefsHelper.ensureResourcesExtracted(this)
        NativeLib.nativeInitialize(filesDir.absolutePath)
    }

    private fun applyAchievementPrefs() {
        ensureNativeInitialized()
        PrefsHelper.applyAllSettingsToNative(this)
    }

    private fun achievementsStatusText(): String {
        ensureNativeInitialized()
        return try {
            val state = NativeLib.nativeGetAchievementsState()
            when {
                state.size < 15 -> "Indisponível"
                state[2] == "1" -> "Conectado como ${state[3]} — ${state[4]} pontos"
                state[12] == "1" -> "Entrando no RetroAchievements..."
                state[14] == "1" -> "Credenciais salvas — toque para entrar"
                else -> "Não conectado"
            }
        } catch (e: Throwable) {
            "Indisponível"
        }
    }

    private fun showAchievementsAccountDialog() {
        ensureNativeInitialized()
        val state = try {
            NativeLib.nativeGetAchievementsState()
        } catch (e: Throwable) {
            Toast.makeText(this, "Conquistas indisponíveis.", Toast.LENGTH_SHORT).show()
            return
        }

        if (state.size >= 15 && state[2] == "1") {
            val gameLine = if (state[6].isNotEmpty()) "\n\nJogo atual: ${state[6]}" else ""
            AlertDialog.Builder(this)
                .setTitle("RetroAchievements")
                .setMessage(
                    "Conectado como ${state[3]}\n" +
                        "${state[4]} pontos (${state[5]} casual)" + gameLine
                )
                .setPositiveButton("Sair") { _, _ ->
                    NativeLib.nativeAchievementsLogout()
                    Toast.makeText(this, "Desconectado do RetroAchievements", Toast.LENGTH_SHORT).show()
                    rebuildItems()
                }
                .setNegativeButton("Fechar", null)
                .show()
        } else {
            showAchievementsLoginDialog()
        }
    }

    private fun showAchievementsLoginDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Xmb.dp(this@SettingsActivity, 20f), Xmb.dp(this@SettingsActivity, 8f),
                Xmb.dp(this@SettingsActivity, 20f), 0)
        }
        val usernameInput = EditText(this).apply {
            hint = "Usuário"
            isSingleLine = true
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#7D8590"))
        }
        val passwordInput = EditText(this).apply {
            hint = "Senha"
            isSingleLine = true
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#7D8590"))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        layout.addView(usernameInput)
        layout.addView(passwordInput)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Entrar no RetroAchievements")
            .setMessage("A senha é usada uma única vez para obter um token de acesso; ela não é armazenada.")
            .setView(layout)
            .setPositiveButton("Entrar", null)
            .setNegativeButton("Cancelar", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val username = usernameInput.text.toString().trim()
                val password = passwordInput.text.toString()
                if (username.isEmpty() || password.isEmpty()) {
                    Toast.makeText(this, "Informe usuário e senha.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                startAchievementsLogin(username, password)
            }
        }
        dialog.show()
    }

    private fun startAchievementsLogin(username: String, password: String) {
        ensureNativeInitialized()
        NativeLib.nativeAchievementsLogin(username, password)
        Toast.makeText(this, "Entrando...", Toast.LENGTH_SHORT).show()

        val handler = Handler(Looper.getMainLooper())
        val startTime = System.currentTimeMillis()
        val poll = object : Runnable {
            override fun run() {
                val state = try {
                    NativeLib.nativeGetAchievementsState()
                } catch (e: Throwable) {
                    null
                }
                if (state == null) {
                    Toast.makeText(this@SettingsActivity, "Conquistas indisponíveis.", Toast.LENGTH_SHORT).show()
                    return
                }

                val inProgress = state.size >= 13 && state[12] == "1"
                // Give the request (30 second HTTP timeout) room to report its own error instead of racing it.
                if (inProgress && System.currentTimeMillis() - startTime < 60000) {
                    handler.postDelayed(this, 500)
                    return
                }

                refreshStatusLine()
                rebuildItems()
                if (state.size >= 3 && state[2] == "1") {
                    Toast.makeText(
                        this@SettingsActivity,
                        "Conectado como ${state[3]} (${state[4]} pontos)",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    val error = state.getOrNull(13).orEmpty().ifEmpty { "Falha no login ou tempo esgotado." }
                    AlertDialog.Builder(this@SettingsActivity)
                        .setTitle("Falha no Login do RetroAchievements")
                        .setMessage(error)
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }
        handler.postDelayed(poll, 500)
    }

    // ---------------------------------------------------------------------------------------------
    // Activity results
    // ---------------------------------------------------------------------------------------------

    @Deprecated("Using Activity.onActivityResult to keep zero AndroidX dependencies")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK)
            return
        val uri = data?.data ?: return

        when (requestCode) {
            REQUEST_PICK_BIOS -> {
                val fileName = queryDisplayName(uri) ?: "scph1001.bin"
                val dest = File(File(filesDir, "bios").apply { mkdirs() }, fileName)
                if (copyUriToFile(uri, dest)) {
                    PrefsHelper.prefs(this).edit().putString(PrefsHelper.KEY_BIOS_NAME, fileName).apply()
                    Toast.makeText(this, "BIOS instalado: $fileName", Toast.LENGTH_SHORT).show()
                    rebuildItems()
                } else {
                    Toast.makeText(this, "Falha ao copiar o BIOS", Toast.LENGTH_LONG).show()
                }
            }

            REQUEST_ADD_GAME_DIR -> {
                val resolved = resolveTreeUriToPath(uri)
                if (resolved != null) {
                    val dirs = PrefsHelper.getGameDirs(this)
                    dirs.add(resolved)
                    PrefsHelper.setGameDirs(this, dirs)
                    rebuildItems()
                } else {
                    Toast.makeText(this, "Não foi possível resolver o caminho", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun resolveTreeUriToPath(treeUri: Uri): String? {
        val docId = DocumentsContract.getTreeDocumentId(treeUri) ?: return null
        val split = docId.split(':')
        val type = split.getOrNull(0) ?: return null
        val rel = split.getOrNull(1).orEmpty()
        return if (type.equals("primary", ignoreCase = true)) {
            if (rel.isEmpty()) "/storage/emulated/0" else "/storage/emulated/0/$rel"
        } else {
            if (rel.isEmpty()) "/storage/$type" else "/storage/$type/$rel"
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0)
                    return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun copyUriToFile(uri: Uri, dest: File): Boolean {
        return try {
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output, 64 * 1024) }
            }
            true
        } catch (e: Exception) {
            false
        }
    }
}
