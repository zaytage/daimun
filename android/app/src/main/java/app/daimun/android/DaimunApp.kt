package app.daimun.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.Context
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class DaimunApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Channels.create(this)
    }
}

/** Notification channels: the adhan (sound comes from AdhanService), one per reminder tone, and quiet info. */
object Channels {
    const val ADHAN = "adhan"
    const val INFO = "info"
    val TONES = listOf("soft", "chime", "ishraq", "duha", "night", "dua")
    fun reminder(tone: String, sound: Boolean) = if (!sound) "rem_silent" else "rem_" + (if (tone in TONES) tone else "soft")

    fun create(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val adhan = NotificationChannel(ADHAN, "Solah alarms", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "The adhan at each prayer time, and Ishraq and Duha."
            setSound(null, null)
            enableVibration(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(adhan)
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        for (t in TONES) {
            val uri = Uri.parse(ContentResolver.SCHEME_ANDROID_RESOURCE + "://" + ctx.packageName + "/raw/" + t)
            nm.createNotificationChannel(NotificationChannel("rem_$t", "Reminders: $t tone", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Dhikr, duas and sunnah reminders."
                setSound(uri, attrs)
            })
        }
        nm.createNotificationChannel(NotificationChannel("rem_silent", "Reminders: silent", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) })
        nm.createNotificationChannel(NotificationChannel(INFO, "Updates and messages", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) })
    }
}

/** Everything kept on the phone, in the app's private folder. */
class Store(ctx: Context) {
    private val dir = ctx.filesDir
    private fun f(name: String) = File(dir, name)
    private fun read(name: String): String? = try { f(name).takeIf { it.exists() }?.readText() } catch (e: Exception) { null }
    private fun write(name: String, s: String) { try { val t = f("$name.tmp"); t.writeText(s); t.renameTo(f(name)) } catch (e: Exception) { } }

    var dataJson: String?
        get() = read("data.json")?.takeIf { s -> try { JSONObject(s); true } catch (e: Exception) { false } }
        set(v) { if (v != null) write("data.json", v) }

    var schedule: JSONArray
        get() = try { JSONArray(read("schedule.json") ?: "[]") } catch (e: Exception) { JSONArray() }
        set(v) = write("schedule.json", v.toString())

    var fired: JSONObject
        get() = try { JSONObject(read("fired.json") ?: "{}") } catch (e: Exception) { JSONObject() }
        set(v) = write("fired.json", v.toString())

    /** Settings the page sends with its schedule: alarm style and sounds. */
    var prefs: JSONObject
        get() = try { JSONObject(read("prefs.json") ?: "{}") } catch (e: Exception) { JSONObject() }
        set(v) = write("prefs.json", v.toString())

    /** Taps on notifications while the page wasn't running; the page applies them when it next opens. */
    var pendingActions: JSONArray
        get() = try { JSONArray(read("actions.json") ?: "[]") } catch (e: Exception) { JSONArray() }
        set(v) = write("actions.json", v.toString())

    fun queueAction(action: String, event: JSONObject) {
        val a = pendingActions
        a.put(JSONObject().put("action", action).put("event", event))
        pendingActions = a
    }
}

fun JSONObject.str(k: String): String? = if (has(k) && !isNull(k)) optString(k) else null
fun JSONObject.num(k: String): Double = optDouble(k, 0.0).let { if (it.isNaN()) 0.0 else it }
fun JSONObject.flag(k: String): Boolean = optBoolean(k, false)
fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
