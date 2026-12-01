package app.daimun.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference

/** Hosts the shared Da’imun page and fires its alarms natively. The page talks to it like the Windows app. */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var store: Store
    private var pageReady = false
    private val pending = mutableListOf<String>()
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var geoCallback: Pair<String, GeolocationPermissions.Callback>? = null

    companion object {
        const val ORIGIN = "https://appassets.androidplatform.net"
        private const val REQ_FILE = 11
        private const val REQ_NOTIF = 12
        private const val REQ_GEO = 13
        private var current: WeakReference<MainActivity>? = null

        /** Send a tap to the page if it's running; false means it should be queued. */
        fun deliver(action: String, e: JSONObject): Boolean {
            val a = current?.get() ?: return false
            if (!a.pageReady) return false
            a.runOnUiThread { a.sendToPage(action, e) }
            return true
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = WeakReference(this)
        store = Store(this)
        val loader = WebViewAssetLoader.AssetsPathHandler(this).let { assets ->
            // https://appassets.androidplatform.net/web/x is the bundled file assets/web/x
            WebViewAssetLoader.Builder().addPathHandler("/web/") { path -> assets.handle("web/$path") }.build()
        }
        web = WebView(this).apply {
            setBackgroundColor(0xFFF4F0E6.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.setGeolocationEnabled(true)
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = loader.shouldInterceptRequest(request.url)
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val u = request.url
                    if (u.host == "appassets.androidplatform.net") return false
                    openUrl(u.toString()); return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                    fileCallback?.onReceiveValue(null)
                    fileCallback = cb
                    val accept = params.acceptTypes.firstOrNull { it.isNotBlank() } ?: "*/*"
                    val type = when { accept.contains("audio") -> "audio/*"; accept.contains("json") -> "*/*"; else -> "*/*" }
                    return try { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type), REQ_FILE); true }
                    catch (x: Exception) { fileCallback = null; false }
                }
                override fun onGeolocationPermissionsShowPrompt(origin: String, cb: GeolocationPermissions.Callback) {
                    if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) cb.invoke(origin, true, false)
                    else { geoCallback = origin to cb; requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), REQ_GEO) }
                }
            }
            addJavascriptInterface(Bridge(), "DaimunAndroid")
        }
        setContentView(web)
        web.loadUrl("$ORIGIN/web/index.html")
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handleIntent(intent) }

    private fun handleIntent(i: Intent?) {
        if (i?.getBooleanExtra("show-today", false) == true) runJs("window.Istiqamah && window.Istiqamah.showToday()")
        if (i?.getBooleanExtra("test-alarm", false) == true) runJs("window.Istiqamah && window.Istiqamah.testAlarm()")
    }

    override fun onResume() {
        super.onResume()
        runJs("window.Istiqamah && window.Istiqamah.pushSchedule()")
        sendNativeInfo()
        Updater.check(this, false)
    }

    override fun onDestroy() { if (current?.get() === this) current = null; web.destroy(); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FILE) {
            val uri = data?.data
            fileCallback?.onReceiveValue(if (resultCode == RESULT_OK && uri != null) arrayOf(uri) else null)
            fileCallback = null
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_GEO) {
            val ok = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            geoCallback?.let { (o, cb) -> cb.invoke(o, ok, false) }
            geoCallback = null
        }
        sendNativeInfo()
    }

    // ------------------------------------------------------------ talking to the page
    fun runJs(js: String) { if (pageReady) web.evaluateJavascript(js, null) else pending.add(js) }
    fun sendToPage(action: String, e: JSONObject) =
        runJs("window.Istiqamah && window.Istiqamah.nativeAction(${JSONObject.quote(action)}, $e)")

    private fun setupState(): JSONObject {
        val nm = getSystemService(NotificationManager::class.java)
        val am = getSystemService(AlarmManager::class.java)
        val pm = getSystemService(PowerManager::class.java)
        return JSONObject()
            .put("notifications", NotificationManagerCompat.from(this).areNotificationsEnabled())
            .put("exactAlarms", Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms())
            .put("fullScreen", Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent())
            .put("battery", pm.isIgnoringBatteryOptimizations(packageName))
            .put("maker", Build.MANUFACTURER ?: "")
    }

    private fun sendNativeInfo() {
        val info = JSONObject().put("version", BuildConfig.VERSION_NAME).put("android", setupState())
        runJs("window.Istiqamah && window.Istiqamah.setNativeInfo($info)")
    }

    inner class Bridge {
        @JavascriptInterface fun postMessage(s: String) { runOnUiThread { onMessage(s) } }
        /** The saved chart, read by the page before it draws anything. */
        @JavascriptInterface fun initialData(): String = store.dataJson ?: "null"
        @JavascriptInterface fun daysAhead(): Int = 6
    }

    private fun onMessage(s: String) {
        val m = try { JSONObject(s) } catch (x: Exception) { return }
        when (m.str("type")) {
            "ready" -> {
                pageReady = true
                pending.toList().forEach { web.evaluateJavascript(it, null) }
                pending.clear()
                // Taps made on notifications while the page wasn't running.
                val queued = store.pendingActions.objects()
                store.pendingActions = org.json.JSONArray()
                queued.forEach { q -> sendToPage(q.str("action") ?: "", q.optJSONObject("event") ?: JSONObject()) }
                sendNativeInfo()
            }
            "schedule" -> {
                m.optJSONArray("events")?.let { arr ->
                    val keep = org.json.JSONArray()
                    arr.objects().filter { it.num("at") > 0 && it.num("until") > 0 }.forEach { keep.put(it) }
                    store.schedule = keep
                }
                val p = store.prefs
                m.str("style")?.let { p.put("style", it) }
                m.str("alarmSound")?.let { p.put("alarmSound", it) }
                if (m.has("reminderSound")) p.put("reminderSound", m.flag("reminderSound"))
                store.prefs = p
                Scheduler.tick(this)
            }
            "save" -> m.str("data")?.let { store.dataJson = it }
            "fire" -> m.optJSONObject("event")?.let { Scheduler.present(this, it, false) }
            "show" -> m.optJSONObject("event")?.let { Notifier.reminder(this, it, store.prefs.optBoolean("reminderSound", true)) }
            "openURL" -> m.str("url")?.let { openUrl(it) }
            "copy" -> getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Da’imun", m.str("text") ?: ""))
            "export" -> shareFile(m.str("filename") ?: "daimun-backup.json", (m.str("data") ?: "{}").toByteArray(), "application/json", null)
            "saveImage" -> {
                val bytes = try { Base64.decode(m.str("data") ?: "", Base64.DEFAULT) } catch (x: Exception) { return }
                shareFile(m.str("filename") ?: "daimun-status.png", bytes, "image/png", m.str("text"))
            }
            "androidFix" -> fix(m.str("what") ?: "")
        }
    }

    private fun openUrl(url: String) {
        if (!(url.startsWith("https://") || url.startsWith("http://") || url.startsWith("mailto:"))) return
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (x: Exception) { }
    }

    /** Backups and the status card go to the share sheet: WhatsApp, Drive, Files… */
    private fun shareFile(name: String, bytes: ByteArray, mime: String, text: String?) {
        try {
            val dir = File(cacheDir, "shared").apply { mkdirs() }
            val f = File(dir, name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
            f.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(this, "app.daimun.android.files", f)
            val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (text != null) send.putExtra(Intent.EXTRA_TEXT, text)
            startActivity(Intent.createChooser(send, "Share"))
        } catch (x: Exception) { }
    }

    /** Open the right system screen for each phone-setup check. */
    private fun fix(what: String) {
        val pkg = Uri.parse("package:$packageName")
        val i = when (what) {
            "notifications" -> if (Build.VERSION.SDK_INT >= 33 && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !store.prefs.optBoolean("askedNotif", false)) {
                store.prefs = store.prefs.put("askedNotif", true)
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF); null
            } else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            "exactAlarms" -> if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg) else null
            "fullScreen" -> if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg) else null
            "battery" -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
            "app" -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
            else -> null
        } ?: return
        try { startActivity(i) } catch (x: Exception) { try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) } catch (y: Exception) { } }
    }
}
