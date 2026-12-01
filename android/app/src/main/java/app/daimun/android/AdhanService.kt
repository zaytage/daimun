package app.daimun.android

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject

/**
 * Plays the adhan (or the Ishraq/Duha tone) as an alarm, so it sounds even when the phone is locked or on silent,
 * and shows the full-screen alarm over the lock screen. The notification stays with its buttons after the sound ends.
 */
class AdhanService : Service() {
    private var player: MediaPlayer? = null
    private var notifId = 0

    companion object {
        private val TONES = setOf("chime", "ishraq", "duha", "night", "dua")
        private const val DEFAULT_ADHAN = "sounds/adhan-makkah.mp4"

        fun start(ctx: Context, e: JSONObject, stale: Boolean) {
            val i = Intent(ctx, AdhanService::class.java).putExtra("event", e.toString()).putExtra("stale", stale)
            try { ContextCompat.startForegroundService(ctx, i) } catch (x: Exception) {
                // Some phones refuse background starts; still show the alarm as a notification.
                Notifier.reminder(ctx, e, true)
            }
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, AdhanService::class.java)) }
        fun stopSound(ctx: Context) {
            ctx.startService(Intent(ctx, AdhanService::class.java).putExtra("stopSound", true))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getBooleanExtra("stopSound", false) == true) { release(); detach(); return START_NOT_STICKY }
        val e = try { JSONObject(intent?.getStringExtra("event") ?: "{}") } catch (x: Exception) { JSONObject() }
        val stale = intent?.getBooleanExtra("stale", false) ?: false
        val prefs = Store(this).prefs
        val style = prefs.optString("style", "fullscreen")
        notifId = Notifier.idFor(e)

        val payload = AlertActivity.payload(e, if (style == "popup") "popup" else "overlay", stale)
        val full = PendingIntent.getActivity(this, notifId, Intent(this, AlertActivity::class.java).putExtra("payload", payload).putExtra("event", e.toString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val prayer = Scheduler.isPrayer(e)
        val b = NotificationCompat.Builder(this, Channels.ADHAN)
            .setSmallIcon(R.drawable.ic_stat_moon)
            .setColor(0xFF0F6B5F.toInt())
            .setContentTitle(e.str("title") ?: "Da’imun")
            .setContentText(e.str("subtitle") ?: e.str("body") ?: "")
            .setStyle(NotificationCompat.BigTextStyle().bigText(Notifier.text(e)))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(full)
            .setOngoing(false)
            .setAutoCancel(true)
        if (style != "notification") b.setFullScreenIntent(full, true)
        if (prayer) {
            b.addAction(0, "I've prayed", Notifier.actionIntent(this, "prayed", e, notifId))
            b.addAction(0, "In ${e.optInt("snooze", 10)} min", Notifier.actionIntent(this, "snooze", e, notifId))
        } else {
            (e.optJSONArray("actions")?.objects() ?: emptyList()).filter { it.str("id") != "dismiss" }.take(2).forEach {
                b.addAction(0, it.str("label") ?: "", Notifier.actionIntent(this, it.str("id")!!, e, notifId))
            }
        }
        b.addAction(0, "Stop sound", Notifier.actionIntent(this, "stop", e, notifId))
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        ServiceCompat.startForeground(this, notifId, b.build(), type)
        play(e, stale, prefs)
        if (style != "notification" && !canFullScreen()) {
            // Without the full-screen permission, open the alarm screen directly while the app may still do so.
            try { startActivity(Intent(this, AlertActivity::class.java).putExtra("payload", payload).putExtra("event", e.toString()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (x: Exception) { }
        }
        return START_NOT_STICKY
    }

    private fun canFullScreen() = Build.VERSION.SDK_INT < 34 || getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    private fun play(e: JSONObject, stale: Boolean, prefs: JSONObject) {
        release()
        val mode = prefs.optString("alarmSound", "adhan")
        var snd = e.str("sound") ?: "chime"
        if (stale && snd == "adhan") snd = "chime"
        if (mode == "silent" || snd == "none") { detachSoon(); return }
        val path = if (snd == "adhan" && mode == "adhan") {
            val f = e.str("adhan") ?: DEFAULT_ADHAN
            "web/" + (if (f == "custom" || !f.startsWith("sounds/")) DEFAULT_ADHAN else f)
        } else "web/sounds/" + (if (snd in TONES) snd else "chime") + ".wav"
        try {
            val afd = assets.openFd(path)
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                setWakeMode(this@AdhanService, PowerManager.PARTIAL_WAKE_LOCK)
                setOnCompletionListener { release(); detach() }
                prepare()
                start()
            }
        } catch (x: Exception) { detachSoon() }
    }

    private fun detachSoon() { android.os.Handler(mainLooper).postDelayed({ detach() }, 4000) }

    /** Keep the notification (and its buttons) but end the service. */
    private fun detach() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        stopSelf()
    }

    private fun release() { try { player?.stop() } catch (x: Exception) { }; player?.release(); player = null }

    override fun onDestroy() { release(); super.onDestroy() }
}
