package com.duckstation.android

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Checks GitHub Releases for a newer PirateStation APK and downloads/installs it in-place
 * so existing saves, BIOS, covers and settings are preserved.
 */
object UpdateChecker {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val PREF_LAST_NOTIFIED_BUILD = "last_notified_update_build"

    private data class ReleaseInfo(
        val buildNumber: Int,
        val tagName: String,
        val releaseName: String,
        val releaseNotes: String,
        val htmlUrl: String,
        val apkName: String,
        val apkUrl: String,
        val apkSizeBytes: Long
    )

    fun currentVersionLabel(): String {
        return if (BuildConfig.BUILD_NUMBER > 0) {
            "${BuildConfig.VERSION_NAME} (Build #${BuildConfig.BUILD_NUMBER})"
        } else {
            "${BuildConfig.VERSION_NAME} (build local)"
        }
    }

    fun checkForUpdates(activity: Activity, manual: Boolean) {
        if (manual)
            Toast.makeText(activity, "Verificando atualizações no GitHub...", Toast.LENGTH_SHORT).show()

        Thread {
            try {
                val release = fetchLatestRelease()
                val localBuild = BuildConfig.BUILD_NUMBER
                val hasUpdate = release != null && release.buildNumber > localBuild

                if (!hasUpdate) {
                    if (manual) {
                        activity.runOnUiThread {
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                val msg = if (release == null) {
                                    "Nenhuma release com APK encontrada no GitHub."
                                } else {
                                    "Você já está na versão mais recente.\n\n" +
                                        "Versão atual: ${currentVersionLabel()}\n" +
                                        "Última no GitHub: ${release.tagName}"
                                }
                                showMessage(activity, "Sem atualizações", msg)
                            }
                        }
                    }
                    return@Thread
                }

                val latestRelease = release!!
                if (!manual) {
                    val prefs = PrefsHelper.prefs(activity)
                    val lastNotified = prefs.getInt(PREF_LAST_NOTIFIED_BUILD, 0)
                    if (latestRelease.buildNumber <= lastNotified)
                        return@Thread
                    prefs.edit().putInt(PREF_LAST_NOTIFIED_BUILD, latestRelease.buildNumber).apply()
                }

                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed)
                        showUpdateAvailableDialog(activity, latestRelease)
                }
            } catch (e: Exception) {
                if (manual) {
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            showMessage(
                                activity,
                                "Erro ao verificar atualizações",
                                "Não foi possível consultar o GitHub.\n\nDetalhe: ${e.message ?: e.javaClass.simpleName}"
                            )
                        }
                    }
                }
            }
        }.start()
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        val apiUrl = "https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest"
        val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "PirateStation-Android/${BuildConfig.VERSION_NAME}")
        }
        try {
            val code = conn.responseCode
            if (code in 200..299) {
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                return parseRelease(JSONObject(body))
            }
            if (code != 403 && code != 429)
                throw IllegalStateException("HTTP $code")
        } finally {
            conn.disconnect()
        }
        return fetchLatestReleaseFromWeb()
    }

    private fun fetchLatestReleaseFromWeb(): ReleaseInfo? {
        val latestUrl = "https://github.com/${BuildConfig.GITHUB_REPO}/releases/latest"
        val conn = (URL(latestUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "PirateStation-Android/${BuildConfig.VERSION_NAME}")
        }
        val tagUrl = try {
            val code = conn.responseCode
            when (code) {
                in 301..308 -> conn.getHeaderField("Location")
                    ?: throw IllegalStateException("Redirect sem Location (HTTP $code)")
                in 200..299 -> conn.url.toString()
                else -> throw IllegalStateException("HTTP $code")
            }
        } finally {
            conn.disconnect()
        }

        val tagName = tagUrl.substringAfterLast('/').substringBefore('?').trim()
        if (tagName.isEmpty() || tagName == "latest")
            return null

        val buildNumber = Regex("(\\d+)").find(tagName)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val assetsUrl = "https://github.com/${BuildConfig.GITHUB_REPO}/releases/expanded_assets/$tagName"
        val assetsConn = (URL(assetsUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "PirateStation-Android/${BuildConfig.VERSION_NAME}")
        }
        val html = try {
            val code = assetsConn.responseCode
            if (code !in 200..299)
                throw IllegalStateException("HTTP $code")
            assetsConn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            assetsConn.disconnect()
        }

        val apkRegex = Regex("href=\"([^\"]*/releases/download/[^\"]+\\.apk)\"", RegexOption.IGNORE_CASE)
        var bestName = ""
        var bestUrl = ""
        for (match in apkRegex.findAll(html)) {
            val href = match.groupValues[1]
            val name = href.substringAfterLast('/')
            val fullUrl = if (href.startsWith("http")) href else "https://github.com$href"
            val isUnsigned = name.contains("unsigned", ignoreCase = true)
            if (!isUnsigned) {
                bestName = name
                bestUrl = fullUrl
                break
            } else if (bestUrl.isEmpty()) {
                bestName = name
                bestUrl = fullUrl
            }
        }

        if (bestUrl.isEmpty())
            return null

        return ReleaseInfo(
            buildNumber = buildNumber,
            tagName = tagName,
            releaseName = "PirateStation ($tagName)",
            releaseNotes = "",
            htmlUrl = "https://github.com/${BuildConfig.GITHUB_REPO}/releases/tag/$tagName",
            apkName = bestName,
            apkUrl = bestUrl,
            apkSizeBytes = 0L
        )
    }

    private fun parseRelease(json: JSONObject): ReleaseInfo? {
        val tagName = json.optString("tag_name", "")
        val buildNumber = Regex("(\\d+)").find(tagName)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val releaseName = json.optString("name", tagName).ifBlank { tagName }
        val releaseNotes = json.optString("body", "").trim()
        val htmlUrl = json.optString("html_url", "https://github.com/${BuildConfig.GITHUB_REPO}/releases")
        val assets = json.optJSONArray("assets") ?: return null

        var bestName = ""
        var bestUrl = ""
        var bestSize = 0L

        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "")
            val url = asset.optString("browser_download_url", "")
            if (!name.endsWith(".apk", ignoreCase = true) || url.isBlank())
                continue
            val isUnsigned = name.contains("unsigned", ignoreCase = true)
            if (!isUnsigned) {
                bestName = name
                bestUrl = url
                bestSize = asset.optLong("size", 0L)
                break
            } else if (bestUrl.isEmpty()) {
                bestName = name
                bestUrl = url
                bestSize = asset.optLong("size", 0L)
            }
        }

        if (bestUrl.isEmpty())
            return null

        return ReleaseInfo(
            buildNumber = buildNumber,
            tagName = tagName,
            releaseName = releaseName,
            releaseNotes = releaseNotes,
            htmlUrl = htmlUrl,
            apkName = bestName,
            apkUrl = bestUrl,
            apkSizeBytes = bestSize
        )
    }

    private fun showUpdateAvailableDialog(activity: Activity, release: ReleaseInfo) {
        val sizeMb = if (release.apkSizeBytes > 0) {
            String.format(Locale.US, " (%.1f MB)", release.apkSizeBytes / (1024.0 * 1024.0))
        } else {
            ""
        }
        val notes = if (release.releaseNotes.isNotEmpty()) {
            val clipped = if (release.releaseNotes.length > 400) {
                release.releaseNotes.take(400) + "..."
            } else {
                release.releaseNotes
            }
            "\n\nNovidades:\n$clipped"
        } else {
            ""
        }

        val message =
            "Versão atual: ${currentVersionLabel()}\n" +
            "Nova versão: ${release.releaseName}\n" +
            "Arquivo: ${release.apkName}$sizeMb\n\n" +
            "A atualização instala por cima da versão atual, mantendo seus jogos, saves, memory cards e ajustes." +
            notes

        showXmbDialog(
            activity = activity,
            title = "Atualização Disponível",
            message = message,
            primaryLabel = "Baixar e Atualizar",
            onPrimary = {
                if (!activity.packageManager.canRequestPackageInstalls()) {
                    showInstallPermissionDialog(activity)
                } else {
                    downloadAndInstall(activity, release)
                }
            },
            neutralLabel = "Abrir no GitHub",
            onNeutral = {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl))
                activity.startActivity(intent)
            },
            secondaryLabel = "Depois"
        )
    }

    private fun showInstallPermissionDialog(activity: Activity) {
        showXmbDialog(
            activity = activity,
            title = "Permissão Necessária",
            message = "Para atualizar o PirateStation sem apagar o app atual, habilite \"Permitir desta fonte\" nas configurações do Android e tente novamente.",
            primaryLabel = "Abrir Configurações",
            onPrimary = {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
                activity.startActivity(intent)
            },
            secondaryLabel = "Cancelar"
        )
    }

    private fun downloadAndInstall(activity: Activity, release: ReleaseInfo) {
        val density = activity.resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = release.apkSizeBytes <= 0L
            max = 100
            progress = 0
            val track = GradientDrawable().apply {
                cornerRadius = 4 * density
                setColor(0x28FFFFFF)
            }
            val fill = ClipDrawable(
                GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0xFF74B9FF.toInt(), Color.WHITE)
                ).apply { cornerRadius = 4 * density },
                Gravity.START,
                ClipDrawable.HORIZONTAL
            )
            progressDrawable = LayerDrawable(arrayOf(track, fill)).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
        }
        val statusText = TextView(activity).apply {
            text = "Conectando ao GitHub..."
            textSize = 13f
            typeface = Xmb.regular(activity)
            setTextColor(0xE6FFFFFF.toInt())
            Xmb.shadow(this)
            gravity = Gravity.START
            setPadding(0, 0, 0, (10 * density).toInt())
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (4 * density).toInt(), 0, (4 * density).toInt())
            addView(statusText)
            addView(progressBar, LinearLayout.LayoutParams(MATCH_PARENT, (8 * density).toInt()))
        }

        val cancelled = AtomicBoolean(false)
        val dialog = showXmbDialog(
            activity = activity,
            title = "Baixando Atualização",
            customContent = container,
            cancelable = false,
            secondaryLabel = "Cancelar",
            onSecondary = { cancelled.set(true) }
        )

        Thread {
            try {
                val updatesDir = ApkFileProvider.updatesDir(activity)
                updatesDir.listFiles()?.forEach { it.delete() }
                val targetFile = File(updatesDir, release.apkName)
                val tempFile = File(updatesDir, "${release.apkName}.part")

                downloadWithRedirects(release.apkUrl, tempFile, release.apkSizeBytes, cancelled) { downloaded, total ->
                    activity.runOnUiThread {
                        if (activity.isFinishing || activity.isDestroyed)
                            return@runOnUiThread
                        if (total > 0L) {
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            progressBar.isIndeterminate = false
                            progressBar.progress = pct
                            statusText.text = String.format(
                                Locale.US,
                                "%.1f MB / %.1f MB (%d%%)",
                                downloaded / (1024.0 * 1024.0),
                                total / (1024.0 * 1024.0),
                                pct
                            )
                        } else {
                            progressBar.isIndeterminate = true
                            statusText.text = String.format(
                                Locale.US,
                                "Baixado: %.1f MB",
                                downloaded / (1024.0 * 1024.0)
                            )
                        }
                    }
                }

                if (cancelled.get()) {
                    tempFile.delete()
                    return@Thread
                }

                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }

                activity.runOnUiThread {
                    if (dialog.isShowing)
                        dialog.dismiss()
                    if (!activity.isFinishing && !activity.isDestroyed)
                        launchApkInstaller(activity, targetFile)
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (dialog.isShowing)
                        dialog.dismiss()
                    if (!cancelled.get() && !activity.isFinishing && !activity.isDestroyed) {
                        showMessage(
                            activity,
                            "Falha no Download",
                            "Não foi possível baixar a atualização.\n\nDetalhe: ${e.message ?: e.javaClass.simpleName}"
                        )
                    }
                }
            }
        }.start()
    }

    private fun downloadWithRedirects(
        startUrl: String,
        outputFile: File,
        fallbackSize: Long,
        cancelled: AtomicBoolean,
        onProgress: (Long, Long) -> Unit
    ) {
        var currentUrl = startUrl
        var conn: HttpURLConnection? = null
        try {
            for (redirect in 0..5) {
                conn?.disconnect()
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "PirateStation-Android/${BuildConfig.VERSION_NAME}")
                }
                val code = conn.responseCode
                if (code in 301..308 && code != 304) {
                    val location = conn.getHeaderField("Location")
                        ?: throw IllegalStateException("Redirect sem Location (HTTP $code)")
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }
                if (code !in 200..299)
                    throw IllegalStateException("HTTP $code")

                val contentLength = conn.contentLengthLong.let { if (it > 0L) it else fallbackSize }
                var downloaded = 0L
                var lastUiUpdate = 0L

                conn.inputStream.use { input ->
                    FileOutputStream(outputFile).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (!cancelled.get()) {
                            val read = input.read(buffer)
                            if (read < 0)
                                break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdate >= 120L) {
                                lastUiUpdate = now
                                onProgress(downloaded, contentLength)
                            }
                        }
                    }
                }
                if (!cancelled.get())
                    onProgress(downloaded, contentLength)
                return
            }
            throw IllegalStateException("Muitos redirecionamentos")
        } finally {
            conn?.disconnect()
        }
    }

    private fun launchApkInstaller(activity: Activity, apkFile: File) {
        val uri = ApkFileProvider.uriFor(activity, apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }

    private fun showMessage(activity: Activity, title: String, message: String) {
        showXmbDialog(
            activity = activity,
            title = title,
            message = message,
            primaryLabel = "OK"
        )
    }

    private fun showXmbDialog(
        activity: Activity,
        title: String,
        message: String? = null,
        customContent: View? = null,
        cancelable: Boolean = true,
        primaryLabel: String? = null,
        onPrimary: (() -> Unit)? = null,
        neutralLabel: String? = null,
        onNeutral: (() -> Unit)? = null,
        secondaryLabel: String? = null,
        onSecondary: (() -> Unit)? = null
    ): Dialog {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(cancelable)
        dialog.setCanceledOnTouchOutside(cancelable)

        val d = activity.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * d).toInt()

        val cardBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xEB0E2244.toInt(), 0xEB060F22.toInt())
        ).apply {
            cornerRadius = dp(10f).toFloat()
            setStroke(dp(1f).coerceAtLeast(1), 0x80FFFFFF.toInt())
        }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(dp(20f), dp(16f), dp(20f), dp(16f))
            elevation = dp(16f).toFloat()
        }

        // Header: XMB update icon + title
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        XmbGlyphs.bitmap(activity, Xmb.ICON_UPDATE_CHECK)?.let { bmp ->
            header.addView(ImageView(activity).apply {
                setImageBitmap(bmp)
                layoutParams = LinearLayout.LayoutParams(dp(28f), dp(28f)).apply {
                    rightMargin = dp(10f)
                }
            })
        }
        header.addView(TextView(activity).apply {
            text = title
            textSize = 17f
            typeface = Xmb.bold(activity)
            setTextColor(Color.WHITE)
            Xmb.shadow(this)
        })
        card.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Thin XMB glowing divider
        card.addView(View(activity).apply {
            setBackgroundColor(0x38FFFFFF)
        }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1f).coerceAtLeast(1)).apply {
            topMargin = dp(10f)
            bottomMargin = dp(12f)
        })

        // Body
        if (message != null) {
            val scroll = ScrollView(activity)
            val msgView = TextView(activity).apply {
                text = message
                textSize = 13.5f
                lineHeight = dp(19f)
                typeface = Xmb.regular(activity)
                setTextColor(0xE6FFFFFF.toInt())
                Xmb.shadow(this)
            }
            scroll.addView(msgView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            val maxBodyH = (activity.resources.displayMetrics.heightPixels * 0.45f).toInt()
            card.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                if (message.length > 260) height = maxBodyH
            })
        }
        if (customContent != null) {
            card.addView(customContent, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        // Action buttons
        val buttonsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, dp(16f), 0, 0)
        }

        fun addButton(label: String, primary: Boolean, action: (() -> Unit)?) {
            val btnBg = GradientDrawable().apply {
                cornerRadius = dp(6f).toFloat()
                setColor(if (primary) 0x38FFFFFF else 0x16FFFFFF)
                setStroke(dp(1f).coerceAtLeast(1), if (primary) Color.WHITE else 0x55FFFFFF)
            }
            val btn = TextView(activity).apply {
                text = label
                textSize = 13f
                typeface = if (primary) Xmb.bold(activity) else Xmb.regular(activity)
                setTextColor(if (primary) Color.WHITE else 0xDDFFFFFF.toInt())
                Xmb.shadow(this)
                background = btnBg
                gravity = Gravity.CENTER
                setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    XmbSound.select(activity)
                    dialog.dismiss()
                    action?.invoke()
                }
            }
            buttonsRow.addView(btn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                leftMargin = dp(10f)
            })
        }

        if (neutralLabel != null)
            addButton(neutralLabel, primary = false, action = onNeutral)
        if (secondaryLabel != null)
            addButton(secondaryLabel, primary = false, action = onSecondary)
        if (primaryLabel != null)
            addButton(primaryLabel, primary = true, action = onPrimary)

        card.addView(buttonsRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val width = (activity.resources.displayMetrics.widthPixels * 0.62f).toInt()
            .coerceIn(dp(320f), dp(540f))
        dialog.setContentView(card, LinearLayout.LayoutParams(width, WRAP_CONTENT))
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.62f)
            setLayout(width, WRAP_CONTENT)
        }
        dialog.show()
        return dialog
    }
}
