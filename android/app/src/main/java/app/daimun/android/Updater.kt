package app.daimun.android

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Keeps the app up to date from the same feed the other apps use ("android" section). A downloaded update is
 * checked against its published fingerprint, then offered with one tap (Android always asks before installing).
 */
object Updater {
    // Some internet providers block github.io, so the same file is also read from raw.githubusercontent.com.
    private val FEEDS = listOf("https://zaytage.github.io/daimun/update.json", "https://raw.githubusercontent.com/zaytage/daimun/main/docs/update.json")
    private const val NOTIF = 9002
    @Volatile private var running = false

    fun check(ctx: Context, userInitiated: Boolean) {
        val app = ctx.applicationContext
        val prefs = Store(app).prefs
        val last = prefs.optLong("lastUpdateCheck", 0)
        if (!userInitiated && System.currentTimeMillis() - last < 6 * 3_600_000L) return
        if (running) return
        running = true
        Thread {
            try {
                Store(app).prefs = Store(app).prefs.put("lastUpdateCheck", System.currentTimeMillis())
                val feed = FEEDS.firstNotNullOfOrNull { url ->
                    try { JSONObject(get("$url?t=${System.currentTimeMillis()}").toString(Charsets.UTF_8)) } catch (x: Exception) { null }
                } ?: return@Thread
                val info = feed.optJSONObject("android") ?: return@Thread
                if (info.optInt("build", 0) <= BuildConfig.DAIMUN_BUILD) return@Thread
                val dir = File(app.cacheDir, "updates").apply { mkdirs() }
                val apk = File(dir, "Daimun-${info.optString("version")}.apk")
                val sha = info.optString("sha256").lowercase()
                if (!(apk.exists() && hash(apk.readBytes()) == sha)) {
                    val bytes = get(info.optString("url"))
                    if (hash(bytes) != sha) return@Thread // not what was published: don't offer it
                    dir.listFiles()?.forEach { it.delete() }
                    apk.writeBytes(bytes)
                }
                offer(app, apk, info)
            } catch (x: Exception) {
            } finally { running = false }
        }.start()
    }

    private fun get(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000; c.readTimeout = 120_000
        c.setRequestProperty("User-Agent", "Daimun-Android/${BuildConfig.VERSION_NAME}")
        c.instanceFollowRedirects = true
        try {
            if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    private fun hash(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun offer(ctx: Context, apk: File, info: JSONObject) {
        val uri = FileProvider.getUriForFile(ctx, "app.daimun.android.files", apk)
        val install = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(ctx, 7, install, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notes = info.optString("notes")
        ctx.getSystemService(NotificationManager::class.java).notify(NOTIF, NotificationCompat.Builder(ctx, Channels.INFO)
            .setSmallIcon(R.drawable.ic_stat_moon)
            .setContentTitle("Da’imun ${info.optString("version")} is ready")
            .setContentText("Tap to install the update.")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Tap to install the update. Your chart and settings stay the same.\n\n$notes"))
            .setContentIntent(pi).setAutoCancel(true).build())
    }
}
