package app.daimun.android

import android.annotation.SuppressLint
import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.net.URLEncoder

/** The full-screen alarm over the lock screen: the shared alert.html page, like the Windows and Linux apps. */
class AlertActivity : Activity() {
    private lateinit var web: WebView
    private var event = JSONObject()

    companion object {
        private var current: WeakReference<AlertActivity>? = null
        fun closeAll() { current?.get()?.let { a -> a.runOnUiThread { a.finish() } } }

        /** alert.html reads its alarm from the address: base64 JSON. The service plays the sound, so the page stays silent. */
        fun payload(e: JSONObject, mode: String, stale: Boolean): String {
            val p = JSONObject().put("event", e).put("mode", mode).put("stale", stale).put("alarmSound", "silent").put("reminderSound", false)
            return URLEncoder.encode(Base64.encodeToString(p.toString().toByteArray(), Base64.NO_WRAP), "UTF-8")
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = WeakReference(this)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true); setTurnScreenOn(true)
            getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        event = try { JSONObject(intent.getStringExtra("event") ?: "{}") } catch (x: Exception) { JSONObject() }
        val loader = WebViewAssetLoader.AssetsPathHandler(this).let { assets ->
            // https://appassets.androidplatform.net/web/x is the bundled file assets/web/x
            WebViewAssetLoader.Builder().addPathHandler("/web/") { path -> assets.handle("web/$path") }.build()
        }
        web = WebView(this).apply {
            setBackgroundColor(0xFF082824.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = loader.shouldInterceptRequest(request.url)
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            }
            addJavascriptInterface(Bridge(), "DaimunAndroid")
        }
        setContentView(web)
        web.loadUrl("https://appassets.androidplatform.net/web/alert.html#" + (intent.getStringExtra("payload") ?: ""))
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        event = try { JSONObject(intent.getStringExtra("event") ?: "{}") } catch (x: Exception) { JSONObject() }
        web.loadUrl("https://appassets.androidplatform.net/web/alert.html#" + (intent.getStringExtra("payload") ?: ""))
    }

    override fun onDestroy() { if (current?.get() === this) current = null; web.destroy(); super.onDestroy() }

    inner class Bridge {
        @JavascriptInterface
        fun postMessage(s: String) {
            val m = try { JSONObject(s) } catch (x: Exception) { return }
            runOnUiThread {
                when (m.str("type")) {
                    "action" -> {
                        val a = m.str("action") ?: return@runOnUiThread
                        if (a == "stop") { AdhanService.stopSound(this@AlertActivity); return@runOnUiThread }
                        Actions.handle(this@AlertActivity, a, event)
                        finish()
                    }
                    "close" -> finish()
                }
            }
        }
    }
}
