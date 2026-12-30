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
    private var pendingTopic = ""
    private var loaded = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        web = WebView(this)
        val dark = Prefs.str(this, "dark") == "1"
        web.setBackgroundColor(if (dark) DARK_BG else 0xFFFFFFFF.toInt())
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
            override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
                runOnUiThread {
                    val mic = request.resources.filter { it == android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE }
                    if (mic.isNotEmpty() && request.origin.host == "appassets.androidplatform.net" && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) request.grant(mic.toTypedArray())
                    else request.deny()
                }
            }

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
        bars(dark)
        pendingTab = intent?.getStringExtra("tab")
        pendingTopic = intent?.getStringExtra("topic") ?: ""
        web.loadUrl("https://appassets.androidplatform.net/assets/web/index.html")
        askNotificationPermission()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingTab = intent.getStringExtra("tab")
        pendingTopic = intent.getStringExtra("topic") ?: ""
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
        NotificationManagerCompat.from(this).cancel(Notif.LOVE_ID)
        CatWidget.refresh(this)
        web.evaluateJavascript("window.applyTheme&&applyTheme()", null)
    }

    private fun applyTab() {
        val t = pendingTab ?: return
        if (!loaded) return
        pendingTab = null
        val topic = pendingTopic
        pendingTopic = ""
        if (topic.isNotEmpty()) web.evaluateJavascript("window.cdOpenTopic&&cdOpenTopic(${JSONObject.quote(topic)})", null)
        else web.evaluateJavascript("window.cdGo&&cdGo(${JSONObject.quote(t)})", null)
    }

    /** A rendszersávok színe a világos/sötét módhoz. */
    private fun bars(dark: Boolean) {
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(if (dark) DARK_BG else 0xFFFFFFFF.toInt()))
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 35) { window.statusBarColor = if (dark) DARK_BG else 0xFFFFFFFF.toInt(); window.navigationBarColor = window.statusBarColor }
        val c = androidx.core.view.WindowCompat.getInsetsController(window, web)
        c.isAppearanceLightStatusBars = !dark
        c.isAppearanceLightNavigationBars = !dark
    }

    private fun js(code: String) = runOnUiThread { web.evaluateJavascript(code, null) }

    /** Új verzió keresése a GitHub-kiadások között. */
    private fun findUpdate() = kotlin.concurrent.thread {
        val (code, body) = Net.http("GET", "https://api.github.com/repos/tpatrikjanos-create/CatDog/releases/latest", null, mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "CatDog"))
        if (code != 200) return@thread
        try {
            val o = JSONObject(body)
            val build = o.getString("tag_name").removePrefix("build-").toInt()
            val assets = o.getJSONArray("assets")
            var url = ""
            for (i in 0 until assets.length()) if (assets.getJSONObject(i).getString("name") == "CatDog.apk") url = assets.getJSONObject(i).getString("browser_download_url")
            if (url.startsWith("https://github.com/tpatrikjanos-create/CatDog/")) js("window.cdUpdate&&cdUpdate(" + (if (build > BuildConfig.VERSION_CODE) JSONObject().put("build", build).put("url", url).toString() else "null") + ")")
        } catch (e: Exception) {}
    }

    private fun state(s: String) = js("window.cdUpdState&&cdUpdState(${JSONObject.quote(s)})")

    /** Letöltés és telepítés; a rendszer csak azonos aláírású CatDogot enged a régire. */
    private fun downloadUpdate(url: String) {
        if (!url.startsWith("https://github.com/tpatrikjanos-create/CatDog/")) return
        if (!packageManager.canRequestPackageInstalls()) {
            state("Engedélyezd a telepítést, aztán nyomd meg újra")
            try { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) } catch (e: Exception) {}
            return
        }
        kotlin.concurrent.thread {
            try {
                val f = File(cacheDir, "CatDog.apk")
                val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 30000
                if (c.responseCode != 200) throw Exception("HTTP ${c.responseCode}")
                val total = c.contentLength
                var done = 0L
                var last = -1
                c.inputStream.use { inp -> f.outputStream().use { out ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        if (pct / 10 != last) { last = pct / 10; state("Letöltés: $pct%") }
                    }
                } }
                if (total > 0 && done != total.toLong()) throw Exception("megszakadt")
                state("Letöltve, telepítsd a felugró ablakban")
                val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", f)
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                state("Nem sikerült, próbáld újra")
            }
        }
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
        fun isNight(): Boolean = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES

        @JavascriptInterface
        fun setDark(dark: Boolean) {
            Prefs.put(ctx, "dark" to if (dark) "1" else "0")
            runOnUiThread { bars(dark) }
        }

        /** Van-e mikrofonengedély; ha nincs, megkéri. */
        @JavascriptInterface
        fun micReady(): Boolean {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
            runOnUiThread { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 6) }
            return false
        }

        @JavascriptInterface
        fun setMorning(on: Boolean, time: String) {
            Prefs.put(ctx, "mornOff" to if (on) "0" else "1", "mornT" to time)
            Morning.schedule(ctx)
        }

        @JavascriptInterface
        fun checkUpdate() { findUpdate() }

        @JavascriptInterface
        fun installUpdate(url: String) { runOnUiThread { downloadUpdate(url) } }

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
                    Prefs.put(ctx, "db" to null, "sp" to null, "me" to null, "members" to null, "rt" to null, "idt" to null, "idtExp" to null, "saDb2" to null)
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
                val sa = o.optString("sa")
                if (sa != Prefs.str(ctx, "saDb2")) { Prefs.put(ctx, "saDb2" to sa.ifEmpty { null }); Push.forgetAccess() }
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
        private val DARK_BG = 0xFF111613.toInt()
    }
}
