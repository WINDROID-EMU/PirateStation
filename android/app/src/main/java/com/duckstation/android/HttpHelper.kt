package com.duckstation.android

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Minimal HTTP client used by the native HTTPDownloader on Android, since the Android build has no libcurl.
 * Called from a native worker thread through JNI, so it must be self-contained and thread-safe.
 */
object HttpHelper {
    @JvmStatic
    fun request(url: String, postData: String?, headers: Array<String>, timeoutSeconds: Int): Array<Any> {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(url).openConnection() as HttpURLConnection
            val timeoutMs = timeoutSeconds.coerceAtLeast(1) * 1000
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.instanceFollowRedirects = true
            connection.useCaches = false
            // Avoid transparent compression; the native side wants the raw bytes.
            connection.setRequestProperty("Accept-Encoding", "identity")

            for (header in headers) {
                val separator = header.indexOf(':')
                if (separator > 0)
                    connection.setRequestProperty(header.substring(0, separator).trim(), header.substring(separator + 1).trim())
            }

            if (postData != null) {
                val body = postData.toByteArray(Charsets.UTF_8)
                connection.requestMethod = "POST"
                connection.doOutput = true
                if (connection.getRequestProperty("Content-Type") == null)
                    connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            } else {
                connection.requestMethod = "GET"
            }

            val statusCode = connection.responseCode
            val contentType = connection.contentType ?: ""
            val input = if (statusCode in 200..299) connection.inputStream else connection.errorStream
            val body = input?.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0)
                        break
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            } ?: ByteArray(0)

            arrayOf(statusCode.toString(), "", contentType, body)
        } catch (e: Exception) {
            // Negative status codes are HTTPDownloader's synthetic error values (HTTP_STATUS_ERROR).
            arrayOf("-1", e.message ?: e.javaClass.simpleName, "", ByteArray(0))
        } finally {
            connection?.disconnect()
        }
    }
}
