package com.example.hokkeynapominanie

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Small async loader for news thumbnails (no third-party image libraries). */
object RemoteImages {
    private val memory = LruCache<String, Bitmap>(32)
    private val executor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Folder for saved images, so they still show when there is no internet. */
    @Volatile
    var cacheDir: File? = null

    fun load(url: String, target: ImageView, onMissing: (() -> Unit)? = null) {
        val u = url.trim()
        if (u.isEmpty()) {
            onMissing?.invoke()
            return
        }
        val cached = memory.get(u)
        if (cached != null) {
            target.tag = u
            target.setImageBitmap(cached)
            return
        }
        target.tag = u
        executor.execute {
            val bitmap = fetch(u)
            mainHandler.post {
                if (target.tag != u) return@post
                if (bitmap != null) target.setImageBitmap(bitmap) else onMissing?.invoke()
            }
        }
    }

    private fun cacheFile(url: String): File? {
        val dir = cacheDir ?: return null
        val key = MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(dir, key)
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun fetch(url: String): Bitmap? {
        // Saved copy from an earlier online load.
        runCatching {
            val file = cacheFile(url)
            if (file != null && file.exists()) {
                val bytes = file.readBytes()
                decode(bytes)?.let { return it }
            }
        }
        repeat(3) { attempt ->
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 10000
                    // KHL image hosts return 403 for app and full browser user agents; this short one works.
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                val code = conn.responseCode
                if (code in 200..299) {
                    val bytes = conn.inputStream.use { it.readBytes() }
                    val bitmap = decode(bytes)
                    if (bitmap != null) {
                        runCatching {
                            val file = cacheFile(url) ?: return@runCatching
                            if (!file.parentFile.exists()) file.parentFile.mkdirs()
                            file.writeBytes(bytes)
                        }
                    }
                    return bitmap
                }
                if (code in 400..499) return null
            } catch (_: Exception) {
                // VPN tunnels can drop a handshake/connection; retry below.
            } finally {
                conn?.disconnect()
            }
            if (attempt < 2) runCatching { Thread.sleep(400L * (attempt + 1)) }
        }
        return null
    }
}
