package com.duckstation.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream

class SettingsActivity : Activity() {

    companion object {
        private const val REQUEST_PICK_BIOS = 3001
        private const val REQUEST_ADD_GAME_DIR = 3002
    }

    private val tabNames = arrayOf(
        "General",
        "BIOS",
        "Console",
        "Game List",
        "Graphics",
        "Textures",
        "Audio",
        "Memory Cards",
        "Controllers"
    )

    private val tabTextViews = mutableListOf<TextView>()
    private val tabIndicators = mutableListOf<View>()
    private val tabPanels = mutableListOf<View>()
    private lateinit var biosSummaryView: TextView
    private lateinit var storageSummaryView: TextView
    private lateinit var dirsContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121418"))
        }

        // Top App Bar (#1E222A, 56dp)
        val appBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1E222A"))
            setPadding(dp(8), 0, dp(16), 0)
        }
        val backBtn = TextView(this).apply {
            text = "←"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(8), dp(16), dp(8))
            setOnClickListener {
                PrefsHelper.applyAllSettingsToNative(this@SettingsActivity)
                finish()
            }
        }
        val title = TextView(this).apply {
            text = "App Settings"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }
        appBar.addView(backBtn)
        appBar.addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        root.addView(appBar, LinearLayout.LayoutParams(MATCH_PARENT, dp(56)))

        // Material Tab Strip (#1E222A, horizontally scrollable)
        val tabScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#1E222A"))
            elevation = dp(4).toFloat()
        }
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        tabNames.forEachIndexed { index, name ->
            val tabItem = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setOnClickListener { selectTab(index) }
            }
            val tv = TextView(this).apply {
                text = name
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(16), dp(12), dp(16), dp(10))
                setTextColor(Color.parseColor("#9BA3B0"))
            }
            val indicator = View(this).apply {
                setBackgroundColor(Color.TRANSPARENT)
            }
            tabTextViews.add(tv)
            tabIndicators.add(indicator)
            tabItem.addView(tv)
            tabItem.addView(indicator, LinearLayout.LayoutParams(MATCH_PARENT, dp(3)))
            tabBar.addView(tabItem)
        }
        tabScroll.addView(tabBar)
        root.addView(tabScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Content container
        val contentScroll = ScrollView(this)
        val panelHost = FrameLayout(this)

        tabPanels.add(buildGeneralTab())
        tabPanels.add(buildBiosTab())
        tabPanels.add(buildConsoleTab())
        tabPanels.add(buildGameListTab())
        tabPanels.add(buildGraphicsTab())
        tabPanels.add(buildTexturesTab())
        tabPanels.add(buildAudioTab())
        tabPanels.add(buildMemoryCardsTab())
        tabPanels.add(buildControllersTab())

        for (panel in tabPanels) {
            panelHost.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        contentScroll.addView(panelHost, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(contentScroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        setContentView(root)
        selectTab(0)
    }

    override fun onResume() {
        super.onResume()
        if (::storageSummaryView.isInitialized) {
            storageSummaryView.text = if (Environment.isExternalStorageManager()) {
                "Granted — DuckStation can scan external game folders"
            } else {
                "Required — tap to grant All Files Access"
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        PrefsHelper.applyAllSettingsToNative(this)
        super.onBackPressed()
    }

    private fun selectTab(index: Int) {
        tabTextViews.forEachIndexed { i, tv ->
            val active = (i == index)
            tv.setTextColor(if (active) Color.parseColor("#58A6FF") else Color.parseColor("#9BA3B0"))
            tabIndicators[i].setBackgroundColor(if (active) Color.parseColor("#58A6FF") else Color.TRANSPARENT)
        }
        tabPanels.forEachIndexed { i, panel ->
            panel.visibility = if (i == index) View.VISIBLE else View.GONE
        }
    }

    private fun buildGeneralTab(): LinearLayout {
        val prefs = PrefsHelper.prefs(this)
        return panelColumn().apply {
            addCategoryHeader(this, "On-Screen Display")
            addSwitchPreference(
                this,
                "Show FPS & Emulation Speed",
                "Display frame rate and speed percentage in the corner",
                prefs.getBoolean(PrefsHelper.KEY_SHOW_FPS, false)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_SHOW_FPS, v).apply() }

            addCategoryHeader(this, "Interface & Storage")
            addSwitchPreference(
                this,
                "Show On-Screen Touch Controls",
                "Display virtual PlayStation gamepad overlay during play",
                prefs.getBoolean(PrefsHelper.KEY_SHOW_TOUCH_CONTROLS, true)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_SHOW_TOUCH_CONTROLS, v).apply() }

            val storageSummary = if (Environment.isExternalStorageManager()) {
                "Granted — DuckStation can scan external game folders"
            } else {
                "Required — tap to grant All Files Access"
            }
            storageSummaryView = addActionPreference(
                this,
                "Manage All Files Access",
                storageSummary
            ) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
        }
    }

    private fun buildBiosTab(): LinearLayout {
        val prefs = PrefsHelper.prefs(this)
        return panelColumn().apply {
            addCategoryHeader(this, "BIOS Image")
            val installedBios = prefs.getString(PrefsHelper.KEY_BIOS_NAME, null)
            biosSummaryView = addActionPreference(
                this,
                "Select BIOS File",
                installedBios?.let { "Installed: $it" } ?: "No BIOS selected (.bin)"
            ) {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(intent, REQUEST_PICK_BIOS)
            }

            addCategoryHeader(this, "Boot Options")
            addSwitchPreference(
                this,
                "Fast Boot (Skip BIOS Intro)",
                "Skip the PlayStation startup logo and boot games faster",
                prefs.getBoolean(PrefsHelper.KEY_FAST_BOOT, false)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_FAST_BOOT, v).apply() }
        }
    }

    private fun buildConsoleTab(): LinearLayout {
        val prefs = PrefsHelper.prefs(this)
        return panelColumn().apply {
            addCategoryHeader(this, "Console")
            addListPreference(
                this,
                "Console Region",
                PrefsHelper.CONSOLE_REGION_LABELS,
                prefs.getInt(PrefsHelper.KEY_CONSOLE_REGION, 0)
            ) { idx -> prefs.edit().putInt(PrefsHelper.KEY_CONSOLE_REGION, idx).apply() }

            addCategoryHeader(this, "CPU Emulation")
            addListPreference(
                this,
                "CPU Execution Mode",
                PrefsHelper.CPU_MODE_LABELS,
                prefs.getInt(PrefsHelper.KEY_CPU_MODE, 2)
            ) { idx -> prefs.edit().putInt(PrefsHelper.KEY_CPU_MODE, idx).apply() }
        }
    }

    private fun buildGameListTab(): LinearLayout {
        return panelColumn().apply {
            addCategoryHeader(this, "Library Actions")
            addActionPreference(
                this,
                "Add Game Directory",
                "Select a folder containing PS1 disc images (ISO, CUE, CHD, PBP)"
            ) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQUEST_ADD_GAME_DIR)
            }
            addActionPreference(
                this,
                "Rescan All Games",
                "Refresh the game library from all configured directories"
            ) {
                val dirs = PrefsHelper.getGameDirs(this@SettingsActivity).toTypedArray()
                Thread {
                    val entries = NativeLib.nativeScanGames(dirs, true)
                    runOnUiThread {
                        Toast.makeText(
                            this@SettingsActivity,
                            "Scanned ${entries.size} game(s)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }.start()
            }

            addCategoryHeader(this, "Search Directories")
            dirsContainer = LinearLayout(this@SettingsActivity).apply {
                orientation = LinearLayout.VERTICAL
            }
            addView(dirsContainer)
            refreshGameDirsList()
        }
    }

    private fun refreshGameDirsList() {
        dirsContainer.removeAllViews()
        val dirs = PrefsHelper.getGameDirs(this)
        if (dirs.isEmpty()) {
            dirsContainer.addView(TextView(this).apply {
                text = "No directories added yet."
                textSize = 13f
                setTextColor(Color.parseColor("#9BA3B0"))
                setPadding(dp(16), dp(12), dp(16), dp(12))
            })
            return
        }

        for (dir in dirs) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(12))
            }
            val pathTv = TextView(this).apply {
                text = dir
                setTextColor(Color.WHITE)
                textSize = 14f
            }
            val removeBtn = Button(this).apply {
                text = "Remove"
                textSize = 12f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#8B2635"))
                setOnClickListener {
                    val updated = PrefsHelper.getGameDirs(this@SettingsActivity)
                    updated.remove(dir)
                    PrefsHelper.setGameDirs(this@SettingsActivity, updated)
                    refreshGameDirsList()
                }
            }
            row.addView(pathTv, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(removeBtn)
            dirsContainer.addView(row)
            dirsContainer.addView(dividerView())
        }
    }

    private fun buildGraphicsTab(): LinearLayout {
        val prefs = PrefsHelper.prefs(this)
        return panelColumn().apply {
            addCategoryHeader(this, "Rendering")
            addListPreference(
                this,
                "Renderer",
                PrefsHelper.RENDERER_LABELS,
                prefs.getInt(PrefsHelper.KEY_RENDERER, 0)
            ) { idx -> prefs.edit().putInt(PrefsHelper.KEY_RENDERER, idx).apply() }

            val resScale = prefs.getInt(PrefsHelper.KEY_RES_SCALE, 1)
            val resIdx = PrefsHelper.RESOLUTION_SCALES.indexOf(resScale).coerceAtLeast(0)
            addListPreference(
                this,
                "Internal Resolution Scale",
                PrefsHelper.RESOLUTION_LABELS,
                resIdx
            ) { idx -> prefs.edit().putInt(PrefsHelper.KEY_RES_SCALE, PrefsHelper.RESOLUTION_SCALES[idx]).apply() }

            addListPreference(
                this,
                "Texture Filtering",
                PrefsHelper.TEXTURE_FILTER_LABELS,
                prefs.getInt(PrefsHelper.KEY_TEX_FILTER, 0)
            ) { idx -> prefs.edit().putInt(PrefsHelper.KEY_TEX_FILTER, idx).apply() }

            addListPreference(
                this,
                "Aspect Ratio",
                PrefsHelper.ASPECT_RATIO_LABELS,
                prefs.getInt(PrefsHelper.KEY_ASPECT_RATIO, 0)
            ) { idx -> prefs.edit().putInt(PrefsHelper.KEY_ASPECT_RATIO, idx).apply() }

            addCategoryHeader(this, "Enhancements")
            addSwitchPreference(
                this,
                "PGXP Geometry Correction",
                "Reduces polygon jitter and texture warping",
                prefs.getBoolean(PrefsHelper.KEY_PGXP, false)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_PGXP, v).apply() }

            addSwitchPreference(
                this,
                "Widescreen Hack",
                "Renders 3D geometry in 16:9 instead of cropping",
                prefs.getBoolean(PrefsHelper.KEY_WIDESCREEN, false)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_WIDESCREEN, v).apply() }

            addSwitchPreference(
                this,
                "True Color Rendering (24-bit)",
                "Disables 15-bit dithering for smoother color gradients",
                prefs.getBoolean(PrefsHelper.KEY_TRUE_COLOR, true)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_TRUE_COLOR, v).apply() }
        }
    }

    private fun buildTexturesTab(): LinearLayout {
        val prefs = PrefsHelper.prefs(this)
        return panelColumn().apply {
            addCategoryHeader(this, "Texture Replacement (Load)")
            addSwitchPreference(
                this,
                "Enable Texture Replacement",
                "Load custom PNG replacement textures from the textures folder",
                prefs.getBoolean(PrefsHelper.KEY_TEX_REPLACE_ENABLE, false)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_TEX_REPLACE_ENABLE, v).apply() }

            addSwitchPreference(
                this,
                "Enable VRAM Write Replacements",
                "Replace textures uploaded via CPU-to-VRAM transfers",
                prefs.getBoolean(PrefsHelper.KEY_TEX_REPLACE_VRAM, false)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_TEX_REPLACE_VRAM, v).apply() }

            addSwitchPreference(
                this,
                "Preload Textures",
                "Load all replacement textures into memory on game startup",
                prefs.getBoolean(PrefsHelper.KEY_TEX_PRELOAD, false)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_TEX_PRELOAD, v).apply() }

            addCategoryHeader(this, "Texture Dumping")
            addSwitchPreference(
                this,
                "Dump Textures",
                "Save game textures as PNG files for editing/replacement",
                prefs.getBoolean(PrefsHelper.KEY_TEX_DUMP, false)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_TEX_DUMP, v).apply() }

            addSwitchPreference(
                this,
                "Dump VRAM Writes",
                "Dump direct VRAM write textures as PNG files",
                prefs.getBoolean(PrefsHelper.KEY_TEX_DUMP_VRAM, false)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_TEX_DUMP_VRAM, v).apply() }

            addCategoryHeader(this, "Textures Folder")
            val texPath = PrefsHelper.getTexturesDir(this@SettingsActivity)
            addActionPreference(
                this,
                "Textures Directory",
                "$texPath\nDumps: <textures>/<SERIAL>/dumps\nReplacements: <textures>/<SERIAL>/replacements"
            ) {
                Toast.makeText(this@SettingsActivity, texPath, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun buildAudioTab(): LinearLayout {
        val prefs = PrefsHelper.prefs(this)
        return panelColumn().apply {
            addCategoryHeader(this, "Audio Output")
            addListPreference(
                this,
                "Audio Backend",
                PrefsHelper.AUDIO_BACKEND_LABELS,
                prefs.getInt(PrefsHelper.KEY_AUDIO_BACKEND, 0)
            ) { idx -> prefs.edit().putInt(PrefsHelper.KEY_AUDIO_BACKEND, idx).apply() }

            addSeekBarPreference(
                this,
                "Output Volume",
                "Master audio output gain",
                0,
                100,
                prefs.getInt(PrefsHelper.KEY_AUDIO_VOLUME, 100),
                "%"
            ) { v -> prefs.edit().putInt(PrefsHelper.KEY_AUDIO_VOLUME, v).apply() }

            addSwitchPreference(
                this,
                "Mute Audio",
                "Silence all emulated sound output",
                prefs.getBoolean(PrefsHelper.KEY_AUDIO_MUTED, false)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_AUDIO_MUTED, v).apply() }
        }
    }

    private fun buildMemoryCardsTab(): LinearLayout {
        val prefs = PrefsHelper.prefs(this)
        return panelColumn().apply {
            addCategoryHeader(this, "Memory Card Slots")
            addListPreference(
                this,
                "Memory Card 1 Type",
                PrefsHelper.MEMCARD_TYPE_LABELS,
                prefs.getInt(PrefsHelper.KEY_MEMCARD1, 2)
            ) { idx -> prefs.edit().putInt(PrefsHelper.KEY_MEMCARD1, idx).apply() }

            addListPreference(
                this,
                "Memory Card 2 Type",
                PrefsHelper.MEMCARD_TYPE_LABELS,
                prefs.getInt(PrefsHelper.KEY_MEMCARD2, 0)
            ) { idx -> prefs.edit().putInt(PrefsHelper.KEY_MEMCARD2, idx).apply() }
        }
    }

    private fun buildControllersTab(): LinearLayout {
        val prefs = PrefsHelper.prefs(this)
        return panelColumn().apply {
            addCategoryHeader(this, "Controller Port 1")
            addSwitchPreference(
                this,
                "DualShock Analog Controller",
                "Use Analog Controller (DualShock) instead of Digital Pad",
                prefs.getBoolean(PrefsHelper.KEY_ANALOG_CONTROLLER, true)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_ANALOG_CONTROLLER, v).apply() }

            addCategoryHeader(this, "Touchscreen Overlay")
            addSwitchPreference(
                this,
                "Show On-Screen Touch Controls",
                "Display virtual controller buttons during emulation",
                prefs.getBoolean(PrefsHelper.KEY_SHOW_TOUCH_CONTROLS, true)
            ) { v -> prefs.edit().putBoolean(PrefsHelper.KEY_SHOW_TOUCH_CONTROLS, v).apply() }
        }
    }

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
                    biosSummaryView.text = "Installed: $fileName"
                    Toast.makeText(this, "BIOS installed: $fileName", Toast.LENGTH_SHORT).show()
                }
            }

            REQUEST_ADD_GAME_DIR -> {
                val resolved = resolveTreeUriToPath(uri)
                if (resolved != null) {
                    val dirs = PrefsHelper.getGameDirs(this)
                    dirs.add(resolved)
                    PrefsHelper.setGameDirs(this, dirs)
                    refreshGameDirsList()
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

    private fun panelColumn(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(4), 0, dp(24))
    }

    private fun addCategoryHeader(parent: LinearLayout, title: String) {
        parent.addView(TextView(this).apply {
            text = title
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#58A6FF"))
            setPadding(dp(16), dp(18), dp(16), dp(6))
        })
    }

    private fun addSwitchPreference(
        parent: LinearLayout,
        title: String,
        summary: String,
        initialChecked: Boolean,
        onChanged: (Boolean) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, dp(12), 0)
        }
        textCol.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(Color.WHITE)
        })
        textCol.addView(TextView(this).apply {
            text = summary
            textSize = 13f
            setTextColor(Color.parseColor("#9BA3B0"))
            setPadding(0, dp(2), 0, 0)
        })
        val toggle = Switch(this).apply {
            isChecked = initialChecked
            setOnCheckedChangeListener { _, isChecked -> onChanged(isChecked) }
        }
        row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        row.addView(textCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(toggle)
        parent.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        parent.addView(dividerView())
    }

    private fun addListPreference(
        parent: LinearLayout,
        title: String,
        options: Array<String>,
        currentIndex: Int,
        onSelected: (Int) -> Unit
    ) {
        var selectedIdx = currentIndex.coerceIn(0, options.lastIndex)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val titleTv = TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(Color.WHITE)
        }
        val valueTv = TextView(this).apply {
            text = options[selectedIdx]
            textSize = 13f
            setTextColor(Color.parseColor("#58A6FF"))
            setPadding(0, dp(2), 0, 0)
        }
        row.addView(titleTv)
        row.addView(valueTv)
        row.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(options, selectedIdx) { dialog, which ->
                    selectedIdx = which
                    valueTv.text = options[which]
                    onSelected(which)
                    dialog.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        parent.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        parent.addView(dividerView())
    }

    private fun addSeekBarPreference(
        parent: LinearLayout,
        title: String,
        summary: String,
        min: Int,
        max: Int,
        current: Int,
        unit: String,
        onChanged: (Int) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(Color.WHITE)
        }
        val badgeTv = TextView(this).apply {
            text = "${current.coerceIn(min, max)}$unit"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#58A6FF"))
        }
        topRow.addView(titleTv, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        topRow.addView(badgeTv)

        val seekBar = SeekBar(this).apply {
            this.max = (max - min).coerceAtLeast(1)
            progress = (current - min).coerceIn(0, this.max)
            setPadding(0, dp(10), 0, dp(6))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = min + progress
                    badgeTv.text = "$value$unit"
                    onChanged(value)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        val summaryTv = TextView(this).apply {
            text = summary
            textSize = 13f
            setTextColor(Color.parseColor("#9BA3B0"))
        }

        row.addView(topRow)
        row.addView(seekBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        row.addView(summaryTv)
        parent.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        parent.addView(dividerView())
    }

    private fun addActionPreference(
        parent: LinearLayout,
        title: String,
        summary: String,
        onClick: () -> Unit
    ): TextView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { onClick() }
        }
        val titleTv = TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(Color.WHITE)
        }
        val summaryTv = TextView(this).apply {
            text = summary
            textSize = 13f
            setTextColor(Color.parseColor("#9BA3B0"))
            setPadding(0, dp(2), 0, 0)
        }
        row.addView(titleTv)
        row.addView(summaryTv)
        parent.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        parent.addView(dividerView())
        return summaryTv
    }

    private fun dividerView(): View = View(this).apply {
        setBackgroundColor(Color.parseColor("#262B35"))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
