package com.duckstation.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads RetroAchievements badge images (PNG) in the background and caches them in memory, so the
 * achievements list and unlock notifications can show the achievement icons.
 */
object AchievementBadges {
    private const val MAX_CACHE_BYTES = 8 * 1024 * 1024
    private const val TIMEOUT_MS = 10000

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val pending = HashSet<String>()
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Loads [url] into [imageView], asynchronously when it is not cached yet. */
    fun load(url: String?, imageView: ImageView) {
        imageView.tag = url
        if (url.isNullOrEmpty()) {
            imageView.setImageBitmap(null)
            return
        }

        val cached = cache.get(url)
        if (cached != null) {
            imageView.setImageBitmap(cached)
            return
        }

        imageView.setImageBitmap(null)
        synchronized(pending) {
            if (!pending.add(url))
                return
        }

        Thread {
            val bitmap = try {
                download(url)
            } catch (e: Throwable) {
                null
            }
            synchronized(pending) { pending.remove(url) }
            if (bitmap != null)
                cache.put(url, bitmap)
            mainHandler.post {
                // The view may have been reused for another achievement in the meantime.
                if (imageView.tag == url)
                    imageView.setImageBitmap(bitmap)
            }
        }.start()
    }

    private fun download(url: String): Bitmap? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.useCaches = true
        connection.setRequestProperty("Accept-Encoding", "identity")
        return try {
            if (connection.responseCode !in 200..299)
                return null
            val bytes = connection.inputStream.use { it.readBytes() }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } finally {
            connection.disconnect()
        }
    }
}
