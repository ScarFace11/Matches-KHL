package com.example.hokkeynapominanie

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Team logos: bundled drawables first, then API/CDN with memory and disk cache. */
object TeamLogos {
    private const val TV_LOGO_BASE = "https://khl.api.webcaster.pro/images/khl_tv/teams/"

    private val memory = LruCache<String, Bitmap>(64)
    private val executor = Executors.newFixedThreadPool(3)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun load(context: Context, team: Team, target: ImageView, onLoaded: () -> Unit) {
        val local = localBitmap(context, team.id)
        if (local != null) {
            target.tag = "local:${team.id}"
            target.setImageBitmap(local)
            onLoaded()
            return
        }
        val key = remoteUrls(team).firstOrNull() ?: return
        val cached = memory.get(key)
        if (cached != null) {
            target.tag = key
            target.setImageBitmap(cached)
            onLoaded()
            return
        }
        target.tag = key
        val appContext = context.applicationContext
        executor.execute {
            val bitmap = loadSync(appContext, team, allowNetwork = true)
            if (bitmap != null) {
                mainHandler.post {
                    if (target.tag == key) {
                        target.setImageBitmap(bitmap)
                        onLoaded()
                    }
                }
            }
        }
    }

    fun loadSync(context: Context, team: Team, allowNetwork: Boolean = true): Bitmap? {
        localBitmap(context, team.id)?.let { return it }
        val urls = remoteUrls(team)
        val key = urls.firstOrNull() ?: return null
        memory.get(key)?.let { return it }

        val file = File(context.cacheDir, "logo_" + key.hashCode() + ".png")
        if (file.exists()) {
            val cached = runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
            if (cached != null) {
                memory.put(key, cached)
                return cached
            }
        }
        if (!allowNetwork) return null

        for (url in urls) {
            val bytes = fetchBytes(url) ?: continue
            val bitmap = runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull() ?: continue
            runCatching { file.writeBytes(bytes) }
            memory.put(key, bitmap)
            return bitmap
        }
        return null
    }

    private fun localResId(teamId: Int): Int = when (teamId) {
        8 -> R.drawable.team_logo_8
        10 -> R.drawable.team_logo_10
        12 -> R.drawable.team_logo_12
        16 -> R.drawable.team_logo_16
        18 -> R.drawable.team_logo_18
        22 -> R.drawable.team_logo_22
        24 -> R.drawable.team_logo_24
        26 -> R.drawable.team_logo_26
        28 -> R.drawable.team_logo_28
        30 -> R.drawable.team_logo_30
        32 -> R.drawable.team_logo_32
        36 -> R.drawable.team_logo_36
        38 -> R.drawable.team_logo_38
        40 -> R.drawable.team_logo_40
        42 -> R.drawable.team_logo_42
        44 -> R.drawable.team_logo_44
        46 -> R.drawable.team_logo_46
        56 -> R.drawable.team_logo_56
        61 -> R.drawable.team_logo_61
        105 -> R.drawable.team_logo_105
        113 -> R.drawable.team_logo_113
        315 -> R.drawable.team_logo_315
        else -> 0
    }

    private fun localBitmap(context: Context, teamId: Int): Bitmap? {
        val resId = localResId(teamId)
        if (resId == 0) return null
        val key = "local:$teamId"
        memory.get(key)?.let { return it }
        val bitmap = runCatching {
            BitmapFactory.decodeResource(context.resources, resId)
        }.getOrNull() ?: return null
        memory.put(key, bitmap)
        return bitmap
    }

    private fun remoteUrls(team: Team): List<String> {
        val urls = mutableListOf<String>()
        val image = team.image.trim()
        if (image.isNotEmpty()) urls.add(image)
        if (team.id > 0) {
            val tv = TV_LOGO_BASE + team.id + ".png"
            if (tv != image) urls.add(tv)
        }
        return urls
    }

    private fun fetchBytes(url: String): ByteArray? {
        repeat(3) { attempt ->
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 10000
                    setRequestProperty("User-Agent", "HokkeyNapominanie/1.0 (Android)")
                }
                val code = conn.responseCode
                if (code in 200..299) {
                    return conn.inputStream.use { it.readBytes() }
                }
                if (code in 400..499) return null
            } catch (_: Exception) {
                // Transient TLS/connection failures are common on VPN; retry below.
            } finally {
                conn?.disconnect()
            }
            if (attempt < 2) runCatching { Thread.sleep(500L * (attempt + 1)) }
        }
        return null
    }
}
