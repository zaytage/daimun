package app.daimun.android

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import org.json.JSONObject

/** Reminders (dhikr, duas, sunnah, info) as notifications with their buttons. */
object Notifier {
    fun idFor(e: JSONObject) = ((e.str("group") ?: e.str("id") ?: "x").hashCode() and 0x3fffffff) + 100

    fun openIntent(ctx: Context, req: Int = 0): PendingIntent =
        PendingIntent.getActivity(ctx, req, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun actionIntent(ctx: Context, action: String, e: JSONObject, notifId: Int): PendingIntent {
        val i = Intent(ctx, ActionReceiver::class.java)
            .setAction("app.daimun.android.ACTION.$action.${e.str("id")}")
            .putExtra("action", action).putExtra("event", e.toString()).putExtra("notif", notifId)
        return PendingIntent.getBroadcast(ctx, (action + e.str("id")).hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun text(e: JSONObject) = listOfNotNull(e.str("subtitle"), e.str("arabic"), e.str("tr"), e.str("body")).joinToString("\n\n")

    fun reminder(ctx: Context, e: JSONObject, sound: Boolean) {
        val id = idFor(e)
        val kind = e.str("kind")
        val quiet = kind == "info" || kind == "after"
        val channel = if (quiet) Channels.INFO else Channels.reminder(e.str("sound") ?: "soft", sound)
        val b = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_moon)
            .setColor(0xFF0F6B5F.toInt())
            .setContentTitle(e.str("title") ?: "Da’imun")
            .setContentText(e.str("tr") ?: e.str("body") ?: e.str("arabic") ?: "")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text(e)))
            .setPriority(if (quiet) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openIntent(ctx, id))
            .setAutoCancel(true)
        val actions = e.optJSONArray("actions")?.objects() ?: emptyList()
        actions.take(3).forEach { a ->
            val aid = a.str("id") ?: return@forEach
            // Android doesn't let a background receiver open the app, so "open" goes straight to it.
            b.addAction(0, a.str("label") ?: aid, if (aid == "open") openIntent(ctx, id) else actionIntent(ctx, aid, e, id))
        }
        val secs = e.num("autoClose")
        if (secs > 0 && !e.flag("sticky")) b.setTimeoutAfter((secs * 1000).toLong().coerceAtLeast(30_000))
        ctx.getSystemService(NotificationManager::class.java).notify(id, b.build())
    }
}

/** Taps on notification buttons and on the alarm screen. */
object Actions {
    fun handle(ctx: Context, action: String, e: JSONObject) {
        val prayerish = Scheduler.isPrayer(e) || e.flag("fullscreen")
        when (action) {
            "dismiss" -> return
            "stop" -> { AdhanService.stopSound(ctx); return }
            "snooze" -> { AdhanService.stop(ctx); AlertActivity.closeAll(); return }
            "open" -> {
                if (prayerish) { AdhanService.stop(ctx); AlertActivity.closeAll() }
                ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("show-today", true))
                return
            }
        }
        if (prayerish) { AdhanService.stop(ctx); AlertActivity.closeAll() }
        if (e.str("id")?.startsWith("test:") == true || e.flag("test")) return
        Scheduler.removeGroup(ctx, e)
        // Deliver to the page now if it's open; otherwise it applies the tap the next time it opens.
        if (!MainActivity.deliver(action, e)) Store(ctx).queueAction(action, e)
    }
}

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val action = intent.getStringExtra("action") ?: return
        val e = try { JSONObject(intent.getStringExtra("event") ?: "{}") } catch (x: Exception) { JSONObject() }
        val id = intent.getIntExtra("notif", 0)
        if (action != "stop") ctx.getSystemService(NotificationManager::class.java).cancel(id)
        Actions.handle(ctx, action, e)
    }
}
