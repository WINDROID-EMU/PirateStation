package com.duckstation.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.File

/**
 * Loads the PS1 box art of the covers folder (EmuFolders::Covers), the same directory DuckStation
 * looks up in GameList::GetCoverImagePath(). The native scan already resolves the file per game
 * (serial, file title, then game title, with jpg/jpeg/png/webp extensions), so here we only decode
 * the image in the background and keep the small versions in an in-memory cache.
 */
object XmbCovers {
    private const val MAX_CACHE_BYTES = 12 * 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val waiting = HashMap<String, MutableList<Ps1CoverView>>()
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

    /** Decodes [path] in the background and paints it into [view], when the game has a cover. */
    fun loadInto(view: Ps1CoverView, path: String?, sizePx: Int) {
        if (path.isNullOrEmpty())
            return

        val key = "$path@$sizePx"
        val cached = cache.get(key)
        if (cached != null) {
            view.setCoverBitmap(cached)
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

        Thread {
            val bitmap = decode(path, sizePx)
            val views = synchronized(waiting) { waiting.remove(key) }
            if (bitmap != null)
                cache.put(key, bitmap)
            mainHandler.post {
                if (bitmap != null)
                    views?.forEach { it.setCoverBitmap(bitmap) }
            }
        }.start()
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
