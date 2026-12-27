package com.example.hokkeynapominanie

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL

/** Streams the release APK into a PackageInstaller session and opens the system update dialog. */
object UpdateInstaller {
    private const val MAX_APK_BYTES = 200L * 1024 * 1024
    private const val ACTION_INSTALL_RESULT = "com.example.hokkeynapominanie.INSTALL_RESULT"

    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun requestInstallPermission(context: Context): Boolean {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:" + context.packageName)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    /** Blocking; call from a background thread. Returns null when the system installer was launched. */
    fun downloadAndInstall(context: Context, apkUrl: String, onProgress: (Int) -> Unit): String? {
        val app = context.applicationContext
        val installer = app.packageManager.packageInstaller
        var conn: HttpURLConnection? = null
        var sessionId = -1
        var committed = false
        try {
            conn = openFollowingRedirects(app, apkUrl)
            if (conn.responseCode !in 200..299) return "HTTP ${conn.responseCode}"
            val total = conn.contentLengthLong
            if (total > MAX_APK_BYTES) return "APK слишком большой"
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            if (total > 0) params.setSize(total)
            sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)
            try {
                val out = session.openWrite("base.apk", 0L, total)
                try {
                    conn.inputStream.use { input ->
                        val buf = ByteArray(64 * 1024)
                        var copied = 0L
                        var lastPct = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            copied += n
                            if (copied > MAX_APK_BYTES) throw IllegalStateException("APK слишком большой")
                            if (total > 0) {
                                val pct = ((copied * 100) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                    }
                    out.flush()
                    session.fsync(out)
                } finally {
                    out.close()
                }
            } catch (e: Exception) {
                runCatching { installer.abandonSession(sessionId) }
                sessionId = -1
                throw e
            }
            val resultIntent = Intent(app, InstallResultReceiver::class.java)
                .setAction(ACTION_INSTALL_RESULT)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pending = PendingIntent.getBroadcast(app, sessionId, resultIntent, flags)
            session.commit(pending.intentSender)
            committed = true
            runCatching { session.close() }
            return null
        } catch (e: Exception) {
            return e.message ?: "Ошибка установки"
        } finally {
            conn?.disconnect()
            if (!committed && sessionId != -1) {
                runCatching { installer.abandonSession(sessionId) }
            }
        }
    }

    private fun openFollowingRedirects(context: Context, url: String): HttpURLConnection {
        var current = URL(url)
        repeat(6) {
            val conn = (current.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "HokkeyNapominanie/" + UpdateChecker.currentVersion(context))
                setRequestProperty("Accept", "application/octet-stream")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IllegalStateException("HTTP $code")
                current = URL(current, location)
            } else {
                return conn
            }
        }
        throw IllegalStateException("Слишком много перенаправлений")
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirm) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.update_install_success),
                    Toast.LENGTH_LONG
                ).show()
            }
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                val text = context.getString(R.string.update_install_failed) +
                    if (message.isNullOrBlank()) "" else " ($message)"
                Toast.makeText(context, text, Toast.LENGTH_LONG).show()
            }
        }
    }
}
