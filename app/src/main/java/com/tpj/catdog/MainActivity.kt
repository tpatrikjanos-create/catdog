package com.tpj.catdog

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import java.io.File
import java.io.FileInputStream
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject

/** Az app: a CatDog webes felülete egy WebView-ban, natív hídval (értesítés, rezgés, widget, emlékeztető). */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var pendingTab: String? = null
    private var loaded = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        web = WebView(this)
        web.setBackgroundColor(0xFFFFF8EF.toInt())
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.addJavascriptInterface(Bridge(), "CatDog")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url
                if (u.host == "cdn.mindmegette.hu") return cachedImage(u.toString())
                return loader.shouldInterceptRequest(u)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.host == "appassets.androidplatform.net") return false
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) {}
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                loaded = true
                applyTab()
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(params.createIntent(), REQ_FILE)
                    true
                } catch (e: Exception) {
                    fileCb = null
                    false
                }
            }
        }
        setContentView(web)
        pendingTab = intent?.getStringExtra("tab")
        web.loadUrl("https://appassets.androidplatform.net/assets/web/index.html")
        askNotificationPermission()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingTab = intent.getStringExtra("tab")
        applyTab()
    }

    /** Ételfotók: az app maga tölti le és a telefonon tárolja, így offline is megjelennek. */
    private fun cachedImage(url: String): WebResourceResponse? {
        return try {
            val dir = File(cacheDir, "food").apply { mkdirs() }
            val f = File(dir, Integer.toHexString(url.hashCode()) + ".img")
            if (!f.exists() || f.length() == 0L) {
                val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 20000
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) CatDog")
                if (c.responseCode != 200) return null
                val tmp = File(dir, f.name + ".tmp")
                c.inputStream.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
                tmp.renameTo(f)
            }
            WebResourceResponse("image/webp", null, FileInputStream(f))
        } catch (e: Exception) {
            null
        }
    }

    override fun onResume() {
        super.onResume()
        Prefs.put(this, "unread" to 0, "wDraw" to null, "nHist" to null)
        NotificationManagerCompat.from(this).cancel(Notif.CHAT_ID)
        CatWidget.refresh(this)
    }

    private fun applyTab() {
        val t = pendingTab ?: return
        if (!loaded) return
        pendingTab = null
        web.evaluateJavascript("window.cdGo&&cdGo(${JSONObject.quote(t)})", null)
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 5)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_FILE) {
            fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCb = null
            return
        }
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("window.cdBack?cdBack():false") { r ->
            if (r != "true") moveTaskToBack(true)
        }
    }

    /** A webes felület innen éri el a telefon funkcióit. */
    inner class Bridge {
        private val ctx get() = this@MainActivity.applicationContext

        @JavascriptInterface
        fun version(): String = BuildConfig.VERSION_NAME

        @JavascriptInterface
        fun token(): String = Prefs.str(ctx, "token2")

        @JavascriptInterface
        fun initFirebase(json: String) {
            if (json != Prefs.str(ctx, "fb")) Prefs.get(ctx).edit().putString("fb", json).commit()
            Fire.init(ctx)
        }

        @JavascriptInterface
        fun setSa(json: String) {
            // a kulcs már csak a szerveren van; a régi helyi másolatot töröljük
            Prefs.put(ctx, "sa" to null)
        }

        @JavascriptInterface
        fun push(tokens: String, data: String) {
            try { Push.send(ctx, JSONArray(tokens), JSONObject(data)) } catch (e: Exception) {}
        }

        @JavascriptInterface
        fun syncState(json: String) {
            try {
                val o = JSONObject(json)
                if (o.optString("me").isEmpty()) {
                    // kijelentkezés
                    Prefs.put(ctx, "db" to null, "sp" to null, "me" to null, "members" to null, "rt" to null, "idt" to null, "idtExp" to null)
                    CatWidget.render(ctx)
                    return
                }
                Prefs.put(
                    ctx,
                    "db" to o.optString("db"),
                    "sp" to o.optString("sp"),
                    "me" to o.optString("me"),
                    "members" to (o.optJSONObject("members") ?: JSONObject()).toString(),
                    "rt" to o.optString("rt"),
                    "idt" to o.optString("id"),
                    "idtExp" to o.optLong("exp", 0L),
                    "apiKey" to o.optString("apiKey")
                )
                val t = Prefs.str(ctx, "token2")
                if (t.isNotEmpty()) Net.saveToken(ctx, t)
            } catch (e: Exception) {}
        }

        /** Értesítések állapota a hibakereséshez. */
        @JavascriptInterface
        fun diag(): String {
            val nm = androidx.core.app.NotificationManagerCompat.from(ctx)
            return JSONObject()
                .put("firebase", com.google.firebase.FirebaseApp.getApps(ctx).isNotEmpty())
                .put("fireErr", Prefs.str(ctx, "fireErr"))
                .put("token", Prefs.str(ctx, "token2"))
                .put("tokenErr", Prefs.str(ctx, "tokenErr"))
                .put("sa", true)
                .put("notifOn", nm.areNotificationsEnabled())
                .put("lastPush", Prefs.str(ctx, "lastPush"))
                .put("lastRecv", Prefs.str(ctx, "lastRecv"))
                .put("version", version())
                .toString()
        }

        @JavascriptInterface
        fun retryFirebase() {
            Fire.init(ctx)
            Fire.fetchToken(ctx)
        }

        @JavascriptInterface
        fun openNotifSettings() {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
            } catch (e: Exception) {}
        }

        @JavascriptInterface
        fun forgetSa() { Prefs.put(ctx, "sa" to null) }

        @JavascriptInterface
        fun setWidgetStyle(style: String) {
            Prefs.put(ctx, "wStyle" to style)
            CatWidget.render(ctx)
        }

        @JavascriptInterface
        fun refreshWidget() {
            CatWidget.refresh(ctx)
        }

        @JavascriptInterface
        fun setBuzzPattern(name: String) { Prefs.put(ctx, "buzzPattern" to name) }

        @JavascriptInterface
        fun previewBuzz(name: String) { Notif.vibrate(ctx, Notif.pattern(name)) }

        @JavascriptInterface
        fun vibrate(pattern: String) {
            val p = pattern.split(",").mapNotNull { it.trim().toLongOrNull() }.toLongArray()
            if (p.isNotEmpty()) Notif.vibrate(ctx, p)
        }

        @JavascriptInterface
        fun schedule(id: String, at: String, title: String, body: String) {
            val t = at.toLongOrNull() ?: return
            try { ReminderReceiver.schedule(ctx, id, t, title, body) } catch (e: Exception) {}
        }

        @JavascriptInterface
        fun cancel(id: String) {
            try { ReminderReceiver.cancel(ctx, id) } catch (e: Exception) {}
        }

        @JavascriptInterface
        fun share(text: String) {
            runOnUiThread {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                startActivity(Intent.createChooser(i, "Meghívó küldése"))
            }
        }
    }

    companion object {
        private const val REQ_FILE = 42
    }
}
