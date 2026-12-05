package com.duckstation.android

import android.app.Activity
import android.app.AlertDialog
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
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class MainActivity : Activity() {

    companion object {
        private const val REQUEST_PICK_FOLDER = 2001
        private const val REQUEST_OPEN_FILE = 2002
        private const val KEY_GRID_MODE = "grid_mode"
    }

    data class GameEntry(
        val title: String,
        val serial: String,
        val region: String,
        val path: String,
        val fileSizeBytes: Long
    )

    private lateinit var searchInput: EditText
    private lateinit var statusLabel: TextView
    private lateinit var gameGridView: GridView
    private lateinit var viewToggleBtn: TextView
    private lateinit var drawerOverlay: FrameLayout
    private lateinit var drawerScrim: View
    private lateinit var drawerPanel: LinearLayout
    private lateinit var storageStatusMenuLabel: TextView

    private val allGames = mutableListOf<GameEntry>()
    private val filteredGames = mutableListOf<GameEntry>()
    private lateinit var adapter: GameLibraryAdapter
    private var isGridMode: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        NativeLib.nativeInitialize(filesDir.absolutePath)
        PrefsHelper.applyAllSettingsToNative(this)
        isGridMode = PrefsHelper.prefs(this).getBoolean(KEY_GRID_MODE, true)

        val rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#121418"))
        }

        val mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Top App Bar (#1E222A, 56dp)
        val appBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1E222A"))
            setPadding(dp(12), 0, dp(12), 0)
            elevation = dp(4).toFloat()
        }

        val hamburgerBtn = appBarIconButton("☰") { openDrawer() }
        val appTitle = TextView(this).apply {
            text = "DuckStation"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), 0, 0, 0)
        }
        viewToggleBtn = appBarIconButton(if (isGridMode) "▤" else "⊞") { toggleViewMode() }
        val rescanBtn = appBarIconButton("↻") { scanGames(invalidateCache = true) }
        val settingsBtn = appBarIconButton("⚙") {
            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
        }

        appBar.addView(hamburgerBtn)
        appBar.addView(appTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        appBar.addView(viewToggleBtn)
        appBar.addView(rescanBtn)
        appBar.addView(settingsBtn)

        mainColumn.addView(appBar, LinearLayout.LayoutParams(MATCH_PARENT, dp(56)))

        // Content body
        val contentArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        // Rounded Search Bar (#1E222A)
        searchInput = EditText(this).apply {
            hint = "Search games by title or serial..."
            setHintTextColor(Color.parseColor("#7D8590"))
            setTextColor(Color.WHITE)
            textSize = 14f
            background = roundedRect("#1E222A", 10f)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    applyFilter(s?.toString().orEmpty())
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        contentArea.addView(searchInput, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        statusLabel = TextView(this).apply {
            text = "Add a game folder or tap Open File"
            textSize = 12f
            setTextColor(Color.parseColor("#8B949E"))
            setPadding(dp(4), 0, dp(4), dp(10))
        }
        contentArea.addView(statusLabel)

        adapter = GameLibraryAdapter()
        gameGridView = GridView(this).apply {
            this.adapter = this@MainActivity.adapter
            numColumns = if (isGridMode) 2 else 1
            horizontalSpacing = dp(10)
            verticalSpacing = dp(10)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setOnItemClickListener { _, _, position, _ ->
                val game = filteredGames.getOrNull(position) ?: return@setOnItemClickListener
                launchGame(game.path)
            }
        }
        contentArea.addView(gameGridView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        mainColumn.addView(contentArea, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        rootFrame.addView(mainColumn, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        rootFrame.addView(buildNavigationDrawer(), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        setContentView(rootFrame)

        checkStoragePermission()
        scanGames(invalidateCache = false)
    }

    override fun onResume() {
        super.onResume()
        PrefsHelper.applyAllSettingsToNative(this)
        updateStorageStatusLabel()
        scanGames(invalidateCache = false)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (drawerOverlay.visibility == View.VISIBLE) {
            closeDrawer()
        } else {
            super.onBackPressed()
        }
    }

    private fun buildNavigationDrawer(): FrameLayout {
        drawerOverlay = FrameLayout(this).apply {
            visibility = View.GONE
        }

        drawerScrim = View(this).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            setOnClickListener { closeDrawer() }
        }
        drawerOverlay.addView(drawerScrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        drawerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#181B22"))
            elevation = dp(12).toFloat()
            isClickable = true
        }

        // Drawer Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1E222A"))
            setPadding(dp(20), dp(28), dp(20), dp(20))
        }
        val iconView = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
        }
        val headerTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        headerTextCol.addView(TextView(this).apply {
            text = "DuckStation"
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        })
        headerTextCol.addView(TextView(this).apply {
            text = "PlayStation Emulator (arm64-v8a)"
            textSize = 12f
            setTextColor(Color.parseColor("#8B949E"))
        })
        header.addView(iconView, LinearLayout.LayoutParams(dp(44), dp(44)))
        header.addView(headerTextCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        drawerPanel.addView(header)

        // Drawer Items
        val itemsScroll = ScrollView(this)
        val itemsCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(16))
        }

        itemsCol.addView(drawerMenuItem("📁  Add Game Folder") {
            closeDrawer()
            pickGameFolder()
        })
        itemsCol.addView(drawerMenuItem("💿  Open File...") {
            closeDrawer()
            openSingleFile()
        })
        itemsCol.addView(drawerMenuItem("▶  Start BIOS") {
            closeDrawer()
            bootBios()
        })
        itemsCol.addView(drawerMenuItem("↻  Rescan All Games") {
            closeDrawer()
            scanGames(invalidateCache = true)
        })
        itemsCol.addView(drawerMenuItem("⚙  Settings") {
            closeDrawer()
            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
        })

        storageStatusMenuLabel = drawerMenuItem("🔐  Manage All Files") {
            closeDrawer()
            openStoragePermissionSettings()
        }
        updateStorageStatusLabel()
        itemsCol.addView(storageStatusMenuLabel)

        itemsScroll.addView(itemsCol)
        drawerPanel.addView(itemsScroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        drawerOverlay.addView(
            drawerPanel,
            FrameLayout.LayoutParams(dp(290), MATCH_PARENT, Gravity.START)
        )
        return drawerOverlay
    }

    private fun drawerMenuItem(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(dp(20), dp(16), dp(20), dp(16))
            setOnClickListener { onClick() }
        }
    }

    private fun openDrawer() {
        updateStorageStatusLabel()
        drawerOverlay.visibility = View.VISIBLE
    }

    private fun closeDrawer() {
        drawerOverlay.visibility = View.GONE
    }

    private fun toggleViewMode() {
        isGridMode = !isGridMode
        PrefsHelper.prefs(this).edit().putBoolean(KEY_GRID_MODE, isGridMode).apply()
        gameGridView.numColumns = if (isGridMode) 2 else 1
        viewToggleBtn.text = if (isGridMode) "▤" else "⊞"
        adapter.notifyDataSetChanged()
    }

    private fun updateStorageStatusLabel() {
        if (!::storageStatusMenuLabel.isInitialized)
            return
        val status = if (Environment.isExternalStorageManager()) "Granted" else "Required"
        storageStatusMenuLabel.text = "🔐  Manage All Files ($status)"
    }

    private fun openStoragePermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun checkStoragePermission() {
        if (!Environment.isExternalStorageManager()) {
            AlertDialog.Builder(this)
                .setTitle("Storage Access Required")
                .setMessage("Grant All Files Access so DuckStation can scan your PS1 game folders directly.")
                .setPositiveButton("Grant") { _, _ -> openStoragePermissionSettings() }
                .setNegativeButton("Later", null)
                .show()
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

    private fun launchGame(path: String) {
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
                    Toast.makeText(this, "Added folder: $resolved", Toast.LENGTH_SHORT).show()
                    scanGames(invalidateCache = true)
                } else {
                    Toast.makeText(this, "Could not resolve folder path", Toast.LENGTH_LONG).show()
                }
            }

            REQUEST_OPEN_FILE -> {
                val fileName = queryDisplayName(uri) ?: "game.bin"
                val gamesDir = File(filesDir, "games").apply { mkdirs() }
                val dest = File(gamesDir, fileName)
                Toast.makeText(this, "Opening $fileName...", Toast.LENGTH_SHORT).show()
                Thread {
                    val ok = copyUriToFile(uri, dest)
                    runOnUiThread {
                        if (ok) {
                            launchGame(dest.absolutePath)
                        } else {
                            Toast.makeText(this, "Failed to open file", Toast.LENGTH_LONG).show()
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
            applyFilter(searchInput.text?.toString().orEmpty())
            statusLabel.text = "No game folders configured. Open drawer (☰) to add a folder."
            return
        }

        statusLabel.text = "Scanning ${dirs.size} folder(s)..."
        val dirArray = dirs.toTypedArray()
        Thread {
            val rawEntries = NativeLib.nativeScanGames(dirArray, invalidateCache)
            val parsed = rawEntries.mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size >= 5) {
                    GameEntry(
                        title = parts[0].ifEmpty { File(parts[3]).nameWithoutExtension },
                        serial = parts[1].ifEmpty { "UNKNOWN" },
                        region = parts[2].ifEmpty { "Other" },
                        path = parts[3],
                        fileSizeBytes = parts[4].toLongOrNull() ?: 0L
                    )
                } else {
                    null
                }
            }.sortedBy { it.title.lowercase(Locale.ROOT) }

            runOnUiThread {
                allGames.clear()
                allGames.addAll(parsed)
                applyFilter(searchInput.text?.toString().orEmpty())
                statusLabel.text = "${allGames.size} game(s) found"
            }
        }.start()
    }

    private fun applyFilter(query: String) {
        val q = query.trim().lowercase(Locale.ROOT)
        filteredGames.clear()
        if (q.isEmpty()) {
            filteredGames.addAll(allGames)
        } else {
            for (g in allGames) {
                if (g.title.lowercase(Locale.ROOT).contains(q) || g.serial.lowercase(Locale.ROOT).contains(q)) {
                    filteredGames.add(g)
                }
            }
        }
        adapter.notifyDataSetChanged()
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

    private fun appBarIconButton(symbol: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = symbol
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener { onClick() }
        }
    }

    private fun roundedRect(colorHex: String, radiusDp: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            setColor(Color.parseColor(colorHex))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private inner class GameLibraryAdapter : BaseAdapter() {
        override fun getCount(): Int = filteredGames.size
        override fun getItem(position: Int): GameEntry = filteredGames[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val card = (convertView as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedRect("#1E222A", 12f)
                setPadding(dp(14), dp(14), dp(14), dp(14))

                val badgeRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, dp(8))
                }
                val regionBadge = TextView(this@MainActivity).apply {
                    id = 1001
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    setPadding(dp(8), dp(3), dp(8), dp(3))
                }
                val serialTv = TextView(this@MainActivity).apply {
                    id = 1002
                    textSize = 11f
                    setTextColor(Color.parseColor("#8B949E"))
                    setPadding(dp(8), 0, 0, 0)
                }
                badgeRow.addView(regionBadge)
                badgeRow.addView(serialTv)

                val titleTv = TextView(this@MainActivity).apply {
                    id = 1003
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
                val sizeTv = TextView(this@MainActivity).apply {
                    id = 1004
                    textSize = 12f
                    setTextColor(Color.parseColor("#9AA4B2"))
                    setPadding(0, dp(6), 0, 0)
                }

                addView(badgeRow)
                addView(titleTv)
                addView(sizeTv)
            }

            val entry = filteredGames[position]
            val sizeMb = entry.fileSizeBytes / (1024.0 * 1024.0)
            val (badgeLabel, badgeColor) = regionBadgeInfo(entry.region)

            val badgeView = card.findViewById<TextView>(1001)
            badgeView.text = badgeLabel
            badgeView.background = roundedRect(badgeColor, 6f)

            card.findViewById<TextView>(1002).text = entry.serial
            card.findViewById<TextView>(1003).text = entry.title
            card.findViewById<TextView>(1004).text = String.format(Locale.US, "%.1f MB", sizeMb)
            return card
        }

        private fun regionBadgeInfo(region: String): Pair<String, String> {
            val upper = region.uppercase(Locale.ROOT)
            return when {
                upper.contains("NTSC-U") || upper.contains("USA") || upper.contains("NTSC_U") -> "NTSC-U" to "#1F6FEB"
                upper.contains("PAL") || upper.contains("EUROPE") -> "PAL" to "#238636"
                upper.contains("NTSC-J") || upper.contains("JAPAN") || upper.contains("NTSC_J") -> "NTSC-J" to "#DA3633"
                else -> "UNK" to "#484F58"
            }
        }
    }
}
