package app.daimun.android

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fires the page's schedule natively, like the Mac and Windows apps: only one exact alarm is set at a time
 * (for the next event); when it rings, whatever is due is shown and the next alarm is set.
 */
object Scheduler {
    private const val REQ = 1
    private const val LOW_ID = 9001

    fun isPrayer(e: JSONObject) = e.str("kind").let { it == "prayer" || it == "nag" }
    private fun key(e: JSONObject) = e.str("group") ?: e.str("id") ?: ""

    @Synchronized
    fun tick(ctx: Context) {
        val store = Store(ctx)
        val now = System.currentTimeMillis().toDouble()
        val events = store.schedule.objects()
        val fired = store.fired
        val due = events.filter { it.num("at") <= now && now <= it.num("until") && it.str("id") != null && !fired.has(it.str("id")!!) }
        if (due.isNotEmpty()) {
            val latest = LinkedHashMap<String, JSONObject>()
            for (e in due) {
                fired.put(e.str("id")!!, now)
                val g = key(e)
                val c = latest[g]
                if (c == null || c.num("at") < e.num("at")) latest[g] = e
            }
            val cutoff = now - 3 * 86_400_000.0
            fired.keys().asSequence().toList().forEach { if (fired.optDouble(it, 0.0) < cutoff) fired.remove(it) }
            store.fired = fired
            latest.values.sortedBy { it.num("at") }.forEach { present(ctx, it, now - it.num("at") > 180_000) }
        }
        scheduleNext(ctx)
    }

    fun present(ctx: Context, e: JSONObject, stale: Boolean) {
        val prefs = Store(ctx).prefs
        if (isPrayer(e) || e.flag("fullscreen")) AdhanService.start(ctx, e, stale)
        else Notifier.reminder(ctx, e, prefs.optBoolean("reminderSound", true))
    }

    /** Set one alarm for the next event that hasn't fired. */
    fun scheduleNext(ctx: Context) {
        val store = Store(ctx)
        val now = System.currentTimeMillis().toDouble()
        val fired = store.fired
        val events = store.schedule.objects()
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(ctx, REQ, Intent(ctx, AlarmReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val next = events.filter { it.num("at") > now && !fired.has(it.str("id") ?: "") }.minByOrNull { it.num("at") }
        if (next == null) { am.cancel(pi); return }
        val at = next.num("at").toLong()
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        try {
            when {
                exact && (isPrayer(next) || next.flag("fullscreen")) -> {
                    val show = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pi)
                }
                exact -> am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                else -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
        warnIfRunningLow(ctx, events, now)
    }

    /** The page plans a week ahead; if it hasn't been opened for that long, ask to open it once. */
    private fun warnIfRunningLow(ctx: Context, events: List<JSONObject>, now: Double) {
        if (events.isEmpty()) return
        val last = events.maxOf { it.num("at") }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (last > now + 36 * 3_600_000.0) { nm.cancel(LOW_ID); return }
        val open = PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(LOW_ID, NotificationCompat.Builder(ctx, Channels.INFO)
            .setSmallIcon(R.drawable.ic_stat_moon)
            .setContentTitle("Open Da’imun to keep your prayer times coming")
            .setContentText("It plans a week ahead. Opening it once plans the next week.")
            .setContentIntent(open).setAutoCancel(true).build())
    }

    /** Once a reminder or prayer is answered, drop the rest of its group so it doesn't come back. */
    fun removeGroup(ctx: Context, e: JSONObject) {
        val g = key(e)
        if (g.isEmpty()) return
        val store = Store(ctx)
        val keep = JSONArray()
        store.schedule.objects().filter { key(it) != g }.forEach { keep.put(it) }
        store.schedule = keep
        scheduleNext(ctx)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) { Scheduler.tick(ctx) }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) { Scheduler.tick(ctx) }
}
