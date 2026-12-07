package com.duckstation.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Loads PS1 box art from the local covers folder (EmuFolders::Covers) or from remote HTTPS URLs
 * (for Store catalog items), caching decoded bitmaps in memory and downloaded images on disk.
 */
object XmbCovers {
    private const val MAX_CACHE_BYTES = 12 * 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val waiting = HashMap<String, MutableList<Ps1CoverView>>()
    private val failedRemoteUrls = ConcurrentHashMap<String, Boolean>()
    private val remoteExecutor = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())

    /** The covers directory, created on demand. */
    fun directory(context: Context): File {
        val path = try {
            NativeLib.nativeGetCoversDir()
        } catch (e: Throwable) {
            ""
        }
        val dir = if (path.isNotEmpty()) File(path) else File(context.filesDir, "covers")
        if (!dir.isDirectory)
            dir.mkdirs()
        return dir
    }

    private fun storeCoversDir(context: Context): File =
        File(context.filesDir, "store_covers").apply { if (!exists()) mkdirs() }

    /** Decodes [path] (local file or https:// URL) in the background and paints it into [view]. */
    fun loadInto(view: Ps1CoverView, path: String?, sizePx: Int) {
        if (path.isNullOrEmpty())
            return

        val key = "$path@$sizePx"
        view.tag = key

        val cached = cache.get(key)
        if (cached != null) {
            view.setCoverBitmap(cached)
            return
        }

        val isRemote = path.startsWith("http://", ignoreCase = true) ||
            path.startsWith("https://", ignoreCase = true)
        if (isRemote && failedRemoteUrls.containsKey(path)) {
            return
        }

        synchronized(waiting) {
            val list = waiting[key]
            if (list != null) {
                list.add(view)
                return
            }
            waiting[key] = mutableListOf(view)
        }

        val appContext = view.context.applicationContext
        val task = Runnable {
            val bitmap = if (isRemote) {
                decodeRemote(appContext, path, sizePx)
            } else {
                decode(path, sizePx)
            }
            val views = synchronized(waiting) { waiting.remove(key) }
            if (bitmap != null) {
                cache.put(key, bitmap)
            } else if (isRemote) {
                failedRemoteUrls[path] = true
            }
            mainHandler.post {
                if (bitmap != null) {
                    views?.forEach { targetView ->
                        if (targetView.tag == key) {
                            targetView.setCoverBitmap(bitmap)
                        }
                    }
                }
            }
        }

        if (isRemote) {
            remoteExecutor.execute(task)
        } else {
            Thread(task).start()
        }
    }

    private fun decodeRemote(context: Context, url: String, sizePx: Int): Bitmap? {
        val cacheName = "${url.hashCode().toUInt().toString(16)}.png"
        val cacheFile = File(storeCoversDir(context), cacheName)
        if (cacheFile.isFile && cacheFile.length() > 0L) {
            return decode(cacheFile.absolutePath, sizePx)
        }

        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "PirateStation/1.0")
            }
            if (connection.responseCode !in 200..299) {
                return null
            }
            val tmpFile = File(cacheFile.parentFile, "$cacheName.tmp")
            connection.inputStream.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    input.copyTo(output, 16 * 1024)
                }
            }
            if (tmpFile.length() > 0L) {
                tmpFile.renameTo(cacheFile)
                decode(cacheFile.absolutePath, sizePx)
            } else {
                tmpFile.delete()
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun decode(path: String, sizePx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0)
                return null

            val target = sizePx.coerceAtLeast(1)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= target && bounds.outHeight / (sample * 2) >= target)
                sample *= 2

            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(path, options)
        } catch (e: Throwable) {
            null
        }
    }
}
