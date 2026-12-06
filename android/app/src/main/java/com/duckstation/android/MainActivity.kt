package com.duckstation.android

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * PS3 XMB frontend: horizontal categories, vertical item column, animated waves, PS1 black-label covers,
 * translucent game backdrop and the selected title card.
 */
class MainActivity : Activity() {

    companion object {
        private const val REQUEST_PICK_FOLDER = 2001
        private const val REQUEST_OPEN_FILE = 2002
        private const val CATEGORY_GAMES = 0
        private const val CATEGORY_SYSTEM = 1
        private const val CATEGORY_ACHIEVEMENTS = 2
        private const val CATEGORY_SETTINGS = 3

        /** Default cover source: the psx-covers collection, one PNG per game serial. */
        private const val DEFAULT_COVER_URLS =
            "https://raw.githubusercontent.com/xlenore/psx-covers/main/covers/3d/\${serial}.png"
    }

    data class GameEntry(
        val title: String,
        val serial: String,
        val region: String,
        val path: String,
        val fileSizeBytes: Long,
        val coverPath: String? = null,
        val achievementsGameId: Int = 0,
        val numAchievements: Int = 0,
        val unlockedAchievements: Int = 0,
        val unlockedAchievementsHc: Int = 0,
        val achievementsHash: String = ""
    )

    private lateinit var categoryBar: XmbCategoryBar
    private lateinit var itemList: XmbItemList
    private lateinit var statusLine: TextView
    private lateinit var gamepadNav: XmbGamepadNavigator

    private val allGames = mutableListOf<GameEntry>()
    private var autoCoverFetchStarted = false
    private var currentCategory: Int = CATEGORY_GAMES
    private val categorySelection = IntArray(4)
    private val categoryItems = mutableListOf<MutableList<XmbItem>>()

    private val categoryLabels = listOf("Jogos", "Sistema", "Conquistas", "Ajustes")
    // XMB menu icons from the reference theme (free floating white line art).
    private val categoryIcons = listOf(Xmb.ICON_GAMES, Xmb.ICON_SYSTEM, Xmb.ICON_ACHIEVEMENTS, Xmb.ICON_UI)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        PrefsHelper.ensureResourcesExtracted(this)
        NativeLib.nativeInitialize(filesDir.absolutePath)
        PrefsHelper.applyAllSettingsToNative(this)

        repeat(categoryLabels.size) { categoryItems.add(mutableListOf()) }

        val root = FrameLayout(this)
        root.addView(XmbWaveBackground(this), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        content.addView(buildStatusBar(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(View(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, 0.055f))

        categoryBar = XmbCategoryBar(this).apply {
            setCategories(categoryLabels, categoryIcons)
            onCategorySelected = { index ->
                XmbSound.systemBrowse(this@MainActivity)
                selectCategory(index)
            }
        }
        content.addView(categoryBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        content.addView(View(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, 0.02f))

        itemList = XmbItemList(this).apply {
            setPadding(dp(18), 0, dp(10), 0)
            onItemActivated = { index ->
                XmbSound.select(this@MainActivity)
                categoryItems.getOrNull(currentCategory)?.getOrNull(index)?.action?.invoke()
            }
            onItemLongClick = { index ->
                if (currentCategory == CATEGORY_GAMES) {
                    allGames.getOrNull(index)?.let { game ->
                        XmbSound.select(this@MainActivity)
                        showGameOptionsDialog(game)
                    }
                }
            }
            onSelectionChanged = { index ->
                XmbSound.scroll(this@MainActivity)
                categorySelection[currentCategory] = index
            }
        }
        content.addView(itemList, LinearLayout.LayoutParams(MATCH_PARENT, 0, 0.78f))

        content.addView(buildLegend(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        root.addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        gamepadNav = XmbGamepadNavigator(this, categoryBar, itemList) {
            if (currentCategory != CATEGORY_GAMES) {
                categoryBar.select(CATEGORY_GAMES, notify = false)
                selectCategory(CATEGORY_GAMES)
            }
        }

        setContentView(root)

        refreshStatusLine()
        checkStoragePermission()
        scanGames(invalidateCache = false)
        UpdateChecker.checkForUpdates(this, manual = false)
    }

    override fun onResume() {
        super.onResume()
        // The window is ready here, so the system bars can be hidden safely.
        hideXmbSystemUi()
        // The native host is shut down when a game is closed, and the game list scan needs it.
        PrefsHelper.ensureResourcesExtracted(this)
        NativeLib.nativeInitialize(filesDir.absolutePath)
        PrefsHelper.applyAllSettingsToNative(this)
        refreshStatusLine()
        scanGames(invalidateCache = false)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::gamepadNav.isInitialized) {
            if (event.action == KeyEvent.ACTION_DOWN && gamepadNav.onKeyDown(event.keyCode, event))
                return true
            if (event.action == KeyEvent.ACTION_UP && gamepadNav.isNavKey(event.keyCode))
                return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (::gamepadNav.isInitialized && gamepadNav.onGenericMotionEvent(event))
            return true
        return super.dispatchGenericMotionEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (currentCategory != CATEGORY_GAMES) {
            XmbSound.back(this)
            categoryBar.select(CATEGORY_GAMES, notify = false)
            selectCategory(CATEGORY_GAMES)
        } else {
            super.onBackPressed()
        }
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

    private fun buildStatusBar(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(16), dp(16), 0)
        }

        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        // Clock, date and status line removed: the XMB is cleaner and the screen stays full.
        statusLine = TextView(this)

        return row
    }

    private fun buildLegend(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(14))
        }
        row.addView(Xmb.legendItem(this, Xmb.BUTTON_B, null, "Confirmar"))
        row.addView(Xmb.legendItem(this, null, "◀▶", "Categoria"))
        row.addView(Xmb.legendItem(this, null, "▲▼", "Itens"))
        return row
    }

    // ---------------------------------------------------------------------------------------------
    // Content
    // ---------------------------------------------------------------------------------------------

    private fun selectCategory(index: Int) {
        currentCategory = index.coerceIn(0, categoryLabels.size - 1)
        rebuildItems()
    }

    private fun rebuildItems() {
        categoryItems[currentCategory] = buildCategoryItems(currentCategory)
        val items = categoryItems[currentCategory]
        itemList.setItems(items, categorySelection[currentCategory])
        categorySelection[currentCategory] = itemList.selectedIndex
    }

    private fun buildCategoryItems(category: Int): MutableList<XmbItem> {
        val items = mutableListOf<XmbItem>()
        when (category) {
            CATEGORY_GAMES -> {
                for (game in allGames) {
                    val sizeMb = game.fileSizeBytes / (1024.0 * 1024.0)
                    val (color1, color2) = Xmb.coverColorsFor(game.title)
                    items.add(
                        XmbItem(
                            title = game.title,
                            subtitle = String.format(Locale.US, "%s • %s • %.1f MB", game.serial, game.region, sizeMb),
                            badge = "PS1",
                            cover = Ps1CoverData(game.title, game.serial, game.region, color1, color2),
                            coverPath = game.coverPath
                        ) { launchGame(game.path) }
                    )
                }

                if (items.isEmpty()) {
                    items.add(
                        XmbItem(
                            title = "Nenhum jogo encontrado",
                            subtitle = "Adicione uma pasta em Sistema > Adicionar Pasta de Jogos",
                            badge = "EMPTY",
                            badgeColor = Color.WHITE,
                            iconAsset = Xmb.ICON_GAME
                        ) {
                            Toast.makeText(this, "Use Sistema > Adicionar Pasta de Jogos", Toast.LENGTH_LONG).show()
                        }
                    )
                }
            }

            CATEGORY_SYSTEM -> {
                items.add(XmbItem("Iniciar BIOS PlayStation", "Inicia sem disco (gerenciador de memory card e CD)",
                    "BIOS", Xmb.PS1_CROSS, iconAsset = Xmb.ICON_SYSTEM) { bootBios() })
                items.add(XmbItem("Abrir Arquivo de Jogo...", "Abrir uma imagem .bin/.cue/.chd/.iso/.pbp avulsa",
                    "OPEN", Xmb.PS1_TRIANGLE, iconAsset = Xmb.ICON_GAME) { openSingleFile() })
                items.add(XmbItem("Adicionar Pasta de Jogos", "Escolher um diretório com imagens de PS1",
                    "DIR", Color.WHITE, iconAsset = Xmb.ICON_FOLDER) { pickGameFolder() })
                items.add(XmbItem("Reescanear Biblioteca", "Atualizar a lista dos diretórios configurados",
                    "SCAN", Xmb.PS1_SQUARE, iconAsset = Xmb.ICON_UPDATES) { scanGames(invalidateCache = true) })
                items.add(XmbItem("Baixar Capas dos Jogos",
                    "Baixa as capas para a pasta covers usando modelos de URL",
                    "ART", Xmb.ACCENT, iconAsset = Xmb.ICON_SCRAPER) { showCoverDownloadDialog() })
                items.add(XmbItem(
                    "Gerenciar Acesso a Arquivos",
                    if (Environment.isExternalStorageManager()) "Concedido — pastas externas podem ser lidas" else
                        "Necessário — conceder acesso a todos os arquivos",
                    "PERM", Xmb.PS1_CIRCLE, iconAsset = Xmb.ICON_ADVANCED
                ) { openStoragePermissionSettings() })
            }

            CATEGORY_ACHIEVEMENTS -> {
                items.add(XmbItem("Conta RetroAchievements", achievementsStatusText(), "RA", Xmb.PS1_YELLOW,
                    iconAsset = Xmb.ICON_ACHIEVEMENTS) {
                    showAchievementsStatusDialog()
                })
                items.add(XmbItem(
                    "Conquistas da Biblioteca",
                    libraryAchievementsSummaryText(),
                    "LIB", Xmb.PS1_YELLOW,
                    iconAsset = Xmb.ICON_ACHIEVEMENTS
                ) {
                    showLibraryAchievementsDialog(forceRefresh = false)
                })
                items.add(XmbItem("Abrir Ajustes de Conquistas", "Login, hardcore e notificações",
                    "SET", Color.WHITE, iconAsset = Xmb.ICON_UI) { openSettings(6) })
                items.add(XmbItem("Atualizar Status da Conta", "Recarregar dados do RetroAchievements",
                    "↻", Xmb.ACCENT, iconAsset = Xmb.ICON_UPDATES) {
                    refreshStatusLine()
                    rebuildItems()
                    Toast.makeText(this, achievementsStatusText(), Toast.LENGTH_SHORT).show()
                })
            }

            else -> {
                items.add(XmbItem("Geral", "Idioma, Fast Forward e comportamento geral",
                    "GEN", Xmb.PS1_CROSS, iconAsset = Xmb.ICON_ADVANCED) { openSettings(0) })
                items.add(XmbItem("BIOS", "Seleção e status da BIOS do PS1",
                    "BIOS", Color.WHITE, iconAsset = Xmb.ICON_SYSTEM) { openSettings(1) })
                items.add(XmbItem("Console", "Região, CPU e hardware do console",
                    "PS1", Color.WHITE, iconAsset = Xmb.ICON_CONSOLE) { openSettings(2) })
                items.add(XmbItem("Biblioteca", "Pastas de jogos e capas",
                    "DIR", Color.WHITE, iconAsset = Xmb.ICON_SCRAPER) { openSettings(3) })
                items.add(XmbItem("Gráficos", "Renderizador, resolução, PGXP e tela",
                    "GPU", Xmb.PS1_SQUARE, iconAsset = Xmb.ICON_UI) { openSettings(4) })
                items.add(XmbItem("Texturas", "Dump e substituição de texturas",
                    "TEX", Xmb.PS1_SQUARE, iconAsset = Xmb.ICON_UI) { openSettings(5) })
                items.add(XmbItem("Áudio", "Backend de som e volume",
                    "SFX", Color.WHITE, iconAsset = Xmb.ICON_SOUND) { openSettings(7) })
                items.add(XmbItem("Mem. Cards", "Slots e gerenciamento de Memory Cards",
                    "MEM", Color.WHITE, iconAsset = Xmb.ICON_FOLDER) { openSettings(8) })
                items.add(XmbItem("Controles", "Editor de botões virtuais e gamepad",
                    "PAD", Xmb.PS1_CIRCLE, iconAsset = Xmb.ICON_CONTROLLERS) { openSettings(9) })
                items.add(XmbItem("Verificar Atualizações", "Versão atual: ${UpdateChecker.currentVersionLabel()}",
                    "UPD", Xmb.ACCENT, iconAsset = Xmb.ICON_UPDATE_CHECK) {
                    UpdateChecker.checkForUpdates(this, manual = true)
                })
                items.add(XmbItem("Sobre", "PirateStation • Créditos e links",
                    "INFO", Color.WHITE, iconAsset = Xmb.ICON_ABOUT) {
                    XmbDialog.show(
                        activity = this,
                        title = "Sobre o PirateStation",
                        iconAsset = Xmb.ICON_ABOUT,
                        message =
                            "Emulador de PlayStation 1 baseado no DuckStation.\n\n" +
                            "Créditos:\n" +
                            "• DuckStation (Connor McLaughlin / stenzek):\n" +
                            "  https://github.com/stenzek/duckstation\n\n" +
                            "• Tema XMB (jovemlcxx / es-theme-xmb-fcamod):\n" +
                            "  https://github.com/jovemlcxx/es-theme-xmb-fcamod\n\n" +
                            "• PirateStation (WINDROID-EMU):\n" +
                            "  https://github.com/WINDROID-EMU/PirateStation\n\n" +
                            "• Canal no YouTube:\n" +
                            "  https://www.youtube.com/@ACASADOEMULADOR",
                        linkify = true,
                        primaryLabel = "OK"
                    )
                })
            }
        }
        return items
    }

    /** Downloads covers for games which have none yet, then rescans so the rows show them. */
    private fun fetchMissingCovers(games: List<GameEntry>) {
        if (autoCoverFetchStarted || games.isEmpty() || games.none { it.coverPath == null })
            return
        autoCoverFetchStarted = true

        val prefs = PrefsHelper.prefs(this)
        val stored = prefs.getString(PrefsHelper.KEY_COVER_URLS, "") ?: ""
        val templates = stored.lines().map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf(DEFAULT_COVER_URLS) }
        val useSerial = prefs.getBoolean(PrefsHelper.KEY_COVER_URLS_SERIAL, true)

        Thread {
            val result = try {
                NativeLib.nativeDownloadCovers(templates.toTypedArray(), useSerial)
            } catch (e: Throwable) {
                "err\t${'$'}{e.javaClass.simpleName}: ${'$'}{e.message}"
            }
            if (!result.startsWith("ok") || result.substringAfter('\t', "0") == "0")
                return@Thread
            runOnUiThread {
                if (!isFinishing)
                    scanGames(invalidateCache = false)
            }
        }.start()
    }

    private fun showCoverDownloadDialog() {
        val prefs = PrefsHelper.prefs(this)
        val coversDir = XmbCovers.directory(this)
        val urlsInput = XmbDialog.styleInput(this, EditText(this).apply {
            val saved = prefs.getString(PrefsHelper.KEY_COVER_URLS, "") ?: ""
            setText(saved.ifBlank { DEFAULT_COVER_URLS })
            hint = "https://exemplo.com/capas/\${serial}.png"
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
        })
        val serialNames = XmbDialog.styleCheckBox(this, CheckBox(this).apply {
            text = "Salvar com o serial no nome do arquivo"
            isChecked = prefs.getBoolean(PrefsHelper.KEY_COVER_URLS_SERIAL, true)
        })
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "Um modelo de URL por linha. Variáveis: \${title}, \${filetitle}, \${serial}."
                textSize = 12f
                typeface = Xmb.regular(this@MainActivity)
                setTextColor(0xCCFFFFFF.toInt())
                setPadding(0, 0, 0, dp(6))
            })
            addView(urlsInput)
            addView(serialNames, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(8)
            })
            addView(TextView(this@MainActivity).apply {
                text = "Pasta de capas: ${coversDir.absolutePath}"
                textSize = 11f
                typeface = Xmb.regular(this@MainActivity)
                setTextColor(0x99FFFFFF.toInt())
                setPadding(0, dp(6), 0, 0)
            })
        }

        XmbDialog.show(
            activity = this,
            title = "Baixar Capas",
            iconAsset = Xmb.ICON_SCRAPER,
            customContent = container,
            primaryLabel = "Baixar",
            onPrimary = {
                val text = urlsInput.text.toString()
                val urls = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                prefs.edit()
                    .putString(PrefsHelper.KEY_COVER_URLS, text)
                    .putBoolean(PrefsHelper.KEY_COVER_URLS_SERIAL, serialNames.isChecked)
                    .apply()
                if (urls.isEmpty()) {
                    Toast.makeText(this, "Informe ao menos uma URL", Toast.LENGTH_LONG).show()
                } else {
                    downloadCovers(urls.toTypedArray(), serialNames.isChecked)
                }
            },
            secondaryLabel = "Cancelar"
        )
    }

    private fun downloadCovers(urls: Array<String>, useSerial: Boolean) {
        Toast.makeText(this, "Baixando capas...", Toast.LENGTH_SHORT).show()
        Thread {
            val result = NativeLib.nativeDownloadCovers(urls, useSerial)
            val ok = result.startsWith("ok")
            val detail = result.substringAfter('\t', "")
            runOnUiThread {
                Toast.makeText(
                    this@MainActivity,
                    if (ok) "Capas salvas: $detail" else "Falha ao baixar: $detail",
                    Toast.LENGTH_LONG
                ).show()
                if (ok && detail != "0")
                    scanGames(invalidateCache = false)
            }
        }.start()
    }

    private fun refreshStatusLine() {
        val prefs = PrefsHelper.prefs(this)
        val pgxp = if (prefs.getBoolean(PrefsHelper.KEY_PGXP, false)) "ON" else "OFF"
        val resolution = "${prefs.getInt(PrefsHelper.KEY_RES_SCALE, 1)}x"
        val audio = if (prefs.getBoolean(PrefsHelper.KEY_AUDIO_MUTED, false)) "MUTE" else "OK"
        statusLine.text = "PGXP: $pgxp • RES: $resolution • RA: ${achievementsShortStatus()} • AUDIO: $audio"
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

    private fun achievementsStatusText(): String {
        val prefs = PrefsHelper.prefs(this)
        if (!prefs.getBoolean(PrefsHelper.KEY_ACHIEVEMENTS_ENABLED, false))
            return "RetroAchievements desativado"
        return try {
            val state = NativeLib.nativeGetAchievementsState()
            when {
                state.size < 15 -> "Indisponível"
                state[2] == "1" -> "Conectado como ${state[3]} — ${state[4]} pontos"
                state[12] == "1" -> "Entrando no RetroAchievements..."
                state[14] == "1" -> "Credenciais salvas — abra os Ajustes para entrar"
                else -> "Não conectado"
            }
        } catch (e: Throwable) {
            "Indisponível"
        }
    }

    private fun showAchievementsStatusDialog() {
        XmbDialog.show(
            activity = this,
            title = "RetroAchievements",
            iconAsset = Xmb.ICON_ACHIEVEMENTS,
            message = achievementsStatusText(),
            primaryLabel = "Abrir Ajustes",
            onPrimary = { openSettings(6) },
            secondaryLabel = "Fechar"
        )
    }

    private fun libraryAchievementsSummaryText(): String {
        if (allGames.isEmpty())
            return "Nenhum jogo na biblioteca"
        val withAch = allGames.filter { it.achievementsGameId > 0 || it.numAchievements > 0 }
        if (withAch.isEmpty())
            return "Toque para carregar as conquistas dos ${allGames.size} jogos"
        val total = withAch.sumOf { it.numAchievements }
        val unlocked = withAch.sumOf { it.unlockedAchievements }
        return "${withAch.size} jogos com conquistas • $unlocked/$total desbloqueadas"
    }

    private fun showLibraryAchievementsDialog(forceRefresh: Boolean) {
        val state = try {
            NativeLib.nativeGetAchievementsState()
        } catch (_: Throwable) {
            emptyArray()
        }
        val loggedIn = state.size >= 3 && state[2] == "1"
        if (!loggedIn) {
            XmbDialog.show(
                activity = this,
                title = "Conquistas da Biblioteca",
                iconAsset = Xmb.ICON_ACHIEVEMENTS,
                message = "Entre na sua conta do RetroAchievements nos Ajustes para ver as conquistas e o progresso dos jogos da sua biblioteca.",
                primaryLabel = "Abrir Ajustes",
                onPrimary = { openSettings(6) },
                secondaryLabel = "Fechar"
            )
            return
        }

        val hasData = allGames.any { it.achievementsGameId > 0 || it.numAchievements > 0 }
        if (forceRefresh || (!hasData && allGames.isNotEmpty())) {
            val loadingDialog = XmbDialog.show(
                activity = this,
                title = "Conquistas da Biblioteca",
                iconAsset = Xmb.ICON_ACHIEVEMENTS,
                message = "Sincronizando conquistas dos jogos da biblioteca com o RetroAchievements...",
                cancelable = false
            )
            val dirs = PrefsHelper.getGameDirs(this).toTypedArray()
            Thread {
                NativeLib.nativeRefreshAchievementsProgress()
                val rawEntries = if (dirs.isNotEmpty()) NativeLib.nativeScanGames(dirs, false) else emptyArray()
                val parsed = parseGameEntries(rawEntries)
                runOnUiThread {
                    if (isFinishing || isDestroyed)
                        return@runOnUiThread
                    if (loadingDialog.isShowing)
                        loadingDialog.dismiss()
                    if (parsed.isNotEmpty()) {
                        allGames.clear()
                        allGames.addAll(parsed)
                        rebuildItems()
                    }
                    presentLibraryAchievementsList()
                }
            }.start()
        } else {
            presentLibraryAchievementsList()
        }
    }

    private fun presentLibraryAchievementsList() {
        val gamesList = allGames
            .filter { it.achievementsGameId > 0 || it.numAchievements > 0 || it.achievementsHash.isNotEmpty() }
            .ifEmpty { allGames }
            .sortedWith(
                compareByDescending<GameEntry> { it.unlockedAchievements }
                    .thenByDescending { it.numAchievements }
                    .thenBy { it.title.lowercase(Locale.ROOT) }
            )

        if (gamesList.isEmpty()) {
            XmbDialog.show(
                activity = this,
                title = "Conquistas da Biblioteca",
                iconAsset = Xmb.ICON_ACHIEVEMENTS,
                message = "Nenhum jogo encontrado na sua biblioteca. Adicione uma pasta de jogos na aba Sistema.",
                primaryLabel = "Atualizar",
                onPrimary = { showLibraryAchievementsDialog(forceRefresh = true) },
                secondaryLabel = "Fechar"
            )
            return
        }

        val listLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        gamesList.forEachIndexed { idx, game ->
            val pct = if (game.numAchievements > 0) (game.unlockedAchievements * 100) / game.numAchievements else 0
            val rowBg = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(0x18FFFFFF)
                setStroke(dp(1).coerceAtLeast(1), 0x38FFFFFF)
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rowBg
                setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    XmbSound.select(this@MainActivity)
                    showGameAchievementsDialog(game)
                }
            }

            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            textCol.addView(TextView(this).apply {
                text = game.title
                textSize = 14f
                typeface = Xmb.bold(this@MainActivity)
                setTextColor(Color.WHITE)
                Xmb.shadow(this)
            })
            val hcSuffix = if (game.unlockedAchievementsHc > 0) " • ${game.unlockedAchievementsHc} HC" else ""
            val subText = if (game.numAchievements > 0) {
                "${game.serial} • ${game.unlockedAchievements}/${game.numAchievements} conquistas ($pct%)$hcSuffix"
            } else {
                "${game.serial} • Toque para carregar conquistas"
            }
            textCol.addView(TextView(this).apply {
                text = subText
                textSize = 12f
                typeface = Xmb.regular(this@MainActivity)
                setTextColor(if (game.unlockedAchievements > 0) Xmb.PS1_YELLOW else 0xBBFFFFFF.toInt())
                Xmb.shadow(this)
            })
            row.addView(textCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

            row.addView(TextView(this).apply {
                text = "›"
                textSize = 18f
                typeface = Xmb.bold(this@MainActivity)
                setTextColor(0xAAFFFFFF.toInt())
                setPadding(dp(8), 0, 0, 0)
            })

            listLayout.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                if (idx > 0) topMargin = dp(6)
            })
        }

        val scroll = ScrollView(this).apply {
            addView(listLayout, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        val total = gamesList.sumOf { it.numAchievements }
        val unlocked = gamesList.sumOf { it.unlockedAchievements }
        val headerTitle = if (total > 0) {
            "Conquistas da Biblioteca ($unlocked/$total)"
        } else {
            "Conquistas da Biblioteca (${gamesList.size} jogos)"
        }
        XmbDialog.show(
            activity = this,
            title = headerTitle,
            iconAsset = Xmb.ICON_ACHIEVEMENTS,
            customContent = scroll,
            neutralLabel = "Atualizar",
            onNeutral = { showLibraryAchievementsDialog(forceRefresh = true) },
            primaryLabel = "Fechar"
        )
    }

    private fun showGameAchievementsDialog(game: GameEntry) {
        val loadingDialog = XmbDialog.show(
            activity = this,
            title = game.title,
            iconAsset = Xmb.ICON_ACHIEVEMENTS,
            message = "Carregando conquistas...",
            cancelable = true
        )

        Thread {
            val rawList = try {
                NativeLib.nativeGetGameAchievements(game.achievementsGameId, game.achievementsHash)
            } catch (_: Throwable) {
                emptyArray()
            }

            runOnUiThread {
                if (isFinishing || isDestroyed)
                    return@runOnUiThread
                if (loadingDialog.isShowing)
                    loadingDialog.dismiss()

                if (rawList.isEmpty()) {
                    XmbDialog.show(
                        activity = this,
                        title = game.title,
                        iconAsset = Xmb.ICON_ACHIEVEMENTS,
                        message = "Não foi possível carregar as conquistas deste jogo. Verifique sua conexão.",
                        primaryLabel = "OK"
                    )
                    return@runOnUiThread
                }

                val parsed = rawList.mapNotNull { json ->
                    try {
                        JSONObject(json)
                    } catch (_: Throwable) {
                        null
                    }
                }.sortedByDescending { it.optBoolean("unlocked", false) }

                val layout = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                }

                var unlockedCount = 0
                var pointsUnlocked = 0
                var pointsTotal = 0
                for (ach in parsed) {
                    val unlocked = ach.optBoolean("unlocked", false)
                    val pts = ach.optInt("points", 0)
                    pointsTotal += pts
                    if (unlocked) {
                        unlockedCount++
                        pointsUnlocked += pts
                    }
                }

                layout.addView(TextView(this).apply {
                    text = "$unlockedCount/${parsed.size} conquistas • $pointsUnlocked/$pointsTotal pontos"
                    textSize = 13f
                    typeface = Xmb.bold(this@MainActivity)
                    setTextColor(Xmb.PS1_YELLOW)
                    Xmb.shadow(this)
                    setPadding(0, 0, 0, dp(8))
                })

                parsed.forEachIndexed { idx, ach ->
                    val unlocked = ach.optBoolean("unlocked", false)
                    val title = ach.optString("title", "")
                    val desc = ach.optString("description", "")
                    val pts = ach.optInt("points", 0)
                    val badgeUrl = ach.optString("badge_url", "")

                    val rowBg = GradientDrawable().apply {
                        cornerRadius = dp(6).toFloat()
                        setColor(if (unlocked) 0x28FFFFFF else 0x10FFFFFF)
                        setStroke(dp(1).coerceAtLeast(1), if (unlocked) Xmb.PS1_YELLOW else 0x28FFFFFF)
                    }
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = rowBg
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                    }
                    val badge = ImageView(this).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                            rightMargin = dp(10)
                        }
                    }
                    AchievementBadges.load(badgeUrl, badge)
                    row.addView(badge)

                    val col = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    col.addView(TextView(this).apply {
                        text = "$title ($pts pts)"
                        textSize = 13.5f
                        typeface = Xmb.bold(this@MainActivity)
                        setTextColor(if (unlocked) Color.WHITE else 0xAAFFFFFF.toInt())
                        Xmb.shadow(this)
                    })
                    if (desc.isNotEmpty()) {
                        col.addView(TextView(this).apply {
                            text = desc
                            textSize = 12f
                            typeface = Xmb.regular(this@MainActivity)
                            setTextColor(if (unlocked) 0xDDFFFFFF.toInt() else 0x88FFFFFF.toInt())
                            Xmb.shadow(this)
                        })
                    }
                    row.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

                    layout.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        if (idx > 0) topMargin = dp(6)
                    })
                }

                val scroll = ScrollView(this).apply {
                    addView(layout, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                }

                XmbDialog.show(
                    activity = this,
                    title = game.title,
                    iconAsset = Xmb.ICON_ACHIEVEMENTS,
                    customContent = scroll,
                    primaryLabel = "Fechar"
                )
            }
        }.start()
    }

    private fun openSettings(category: Int = 0) {
        startActivity(
            Intent(this, SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_CATEGORY, category)
        )
    }

    // ---------------------------------------------------------------------------------------------
    // System actions
    // ---------------------------------------------------------------------------------------------

    private fun openStoragePermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun checkStoragePermission() {
        if (!Environment.isExternalStorageManager()) {
            XmbDialog.show(
                activity = this,
                title = "Acesso ao Armazenamento",
                iconAsset = Xmb.ICON_ADVANCED,
                message = "Conceda acesso a todos os arquivos para o DuckStation ler suas pastas de jogos de PS1.",
                primaryLabel = "Conceder",
                onPrimary = { openStoragePermissionSettings() },
                secondaryLabel = "Depois"
            )
        }
    }

    private fun pickGameFolder() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQUEST_PICK_FOLDER)
    }

    private fun openSingleFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQUEST_OPEN_FILE)
    }

    private fun bootBios() {
        val intent = Intent(this, EmulationActivity::class.java).apply {
            putExtra(EmulationActivity.EXTRA_BOOT_BIOS, true)
        }
        startActivity(intent)
    }

    private fun showGameOptionsDialog(game: GameEntry) {
        val options = mutableListOf("Iniciar Jogo", "Configurações do Jogo")
        if (game.numAchievements > 0)
            options.add("Conquistas (${game.unlockedAchievements}/${game.numAchievements})")
        XmbDialog.showItems(
            activity = this,
            title = game.title,
            iconAsset = Xmb.ICON_GAME,
            items = options.toTypedArray(),
            cancelLabel = "Fechar"
        ) { which ->
            when (which) {
                0 -> launchGame(game.path)
                1 -> startActivity(Intent(this, SettingsActivity::class.java).apply {
                    putExtra(SettingsActivity.EXTRA_GAME_SERIAL, game.serial)
                    putExtra(SettingsActivity.EXTRA_GAME_TITLE, game.title)
                })
                2 -> showGameAchievementsDialog(game)
            }
        }
    }

    private fun launchGame(path: String) {
        XmbSound.launch(this)
        val intent = Intent(this, EmulationActivity::class.java).apply {
            putExtra(EmulationActivity.EXTRA_GAME_PATH, path)
            putExtra(EmulationActivity.EXTRA_BOOT_BIOS, false)
        }
        startActivity(intent)
    }

    @Deprecated("Using Activity.onActivityResult to keep zero AndroidX dependencies")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK)
            return

        val uri = data?.data ?: return
        when (requestCode) {
            REQUEST_PICK_FOLDER -> {
                val resolved = resolveTreeUriToPath(uri)
                if (resolved != null) {
                    val dirs = PrefsHelper.getGameDirs(this)
                    dirs.add(resolved)
                    PrefsHelper.setGameDirs(this, dirs)
                    Toast.makeText(this, "Pasta adicionada: $resolved", Toast.LENGTH_SHORT).show()
                    scanGames(invalidateCache = true)
                } else {
                    Toast.makeText(this, "Não foi possível resolver o caminho da pasta", Toast.LENGTH_LONG).show()
                }
            }

            REQUEST_OPEN_FILE -> {
                val fileName = queryDisplayName(uri) ?: "game.bin"
                val gamesDir = File(filesDir, "games").apply { mkdirs() }
                val dest = File(gamesDir, fileName)
                Toast.makeText(this, "Abrindo $fileName...", Toast.LENGTH_SHORT).show()
                Thread {
                    val ok = copyUriToFile(uri, dest)
                    runOnUiThread {
                        if (ok) {
                            launchGame(dest.absolutePath)
                        } else {
                            Toast.makeText(this, "Falha ao abrir o arquivo", Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
        }
    }

    private fun scanGames(invalidateCache: Boolean) {
        val dirs = PrefsHelper.getGameDirs(this)
        if (dirs.isEmpty()) {
            allGames.clear()
            rebuildItems()
            return
        }

        val dirArray = dirs.toTypedArray()
        Thread {
            val rawEntries = NativeLib.nativeScanGames(dirArray, invalidateCache)
            val parsed = parseGameEntries(rawEntries)

            runOnUiThread {
                allGames.clear()
                allGames.addAll(parsed)
                rebuildItems()
                fetchMissingCovers(parsed)
            }
        }.start()
    }

    private fun parseGameEntries(rawEntries: Array<String>): List<GameEntry> {
        return rawEntries.mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size >= 5) {
                GameEntry(
                    title = parts[0].ifEmpty { File(parts[3]).nameWithoutExtension },
                    serial = parts[1].ifEmpty { "UNKNOWN" },
                    region = parts[2].ifEmpty { "Other" },
                    path = parts[3],
                    fileSizeBytes = parts[4].toLongOrNull() ?: 0L,
                    coverPath = parts.getOrNull(5)?.takeIf { it.isNotEmpty() },
                    achievementsGameId = parts.getOrNull(6)?.toIntOrNull() ?: 0,
                    numAchievements = parts.getOrNull(7)?.toIntOrNull() ?: 0,
                    unlockedAchievements = parts.getOrNull(8)?.toIntOrNull() ?: 0,
                    unlockedAchievementsHc = parts.getOrNull(9)?.toIntOrNull() ?: 0,
                    achievementsHash = parts.getOrNull(10).orEmpty()
                )
            } else {
                null
            }
        }.sortedBy { it.title.lowercase(Locale.ROOT) }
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

    private fun dp(value: Int): Int = Xmb.dp(this, value.toFloat())
}
