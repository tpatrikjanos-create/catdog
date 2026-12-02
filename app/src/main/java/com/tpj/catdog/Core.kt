package com.tpj.catdog

import android.annotation.SuppressLint
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import kotlin.concurrent.thread

/** Az alkalmazás indulásakor: értesítési csatornák és (ha már be van állítva) a Firebase. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Notif.channels(this)
        Fire.init(this)
        if (Push.saJson(this).isEmpty()) thread { Push.loadSaFromDb(this) }
    }
}

/** Helyi beállítások: háztartás címe, saját azonosító, tagok, kulcsok, a widget utolsó állapota. */
object Prefs {
    fun get(ctx: Context): SharedPreferences = ctx.getSharedPreferences("catdog", Context.MODE_PRIVATE)
    fun str(ctx: Context, k: String): String = get(ctx).getString(k, "") ?: ""
    fun put(ctx: Context, vararg kv: Pair<String, Any?>) {
        val e = get(ctx).edit()
        for ((k, v) in kv) {
            when (v) {
                null -> e.remove(k)
                is Int -> e.putInt(k, v)
                is Long -> e.putLong(k, v)
                else -> e.putString(k, v.toString())
            }
        }
        e.apply()
    }
    fun base(ctx: Context): String? {
        val db = str(ctx, "db").trimEnd('/')
        val sp = str(ctx, "sp")
        return if (db.isEmpty() || sp.isEmpty()) null else "$db/h/$sp"
    }
    fun members(ctx: Context): JSONObject = try { JSONObject(str(ctx, "members").ifEmpty { "{}" }) } catch (e: Exception) { JSONObject() }
    /** A többiek FCM tokenjei (értesítéshez). */
    fun otherTokens(ctx: Context): JSONArray {
        val me = str(ctx, "me")
        val m = members(ctx)
        val out = JSONArray()
        val keys = m.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            if (id == me) continue
            val t = m.optJSONObject(id)?.optString("fcm", "") ?: ""
            if (t.isNotEmpty()) out.put(t)
        }
        return out
    }
    fun name(ctx: Context, id: String): String = members(ctx).optJSONObject(id)?.optString("name", "") ?: ""
    fun pet(ctx: Context, id: String): String = members(ctx).optJSONObject(id)?.optString("pet", "dog") ?: "dog"
    /** Az első másik tag (párnál a társ). */
    fun partner(ctx: Context): String {
        val me = str(ctx, "me")
        val m = members(ctx)
        var best = ""
        var bestJoined = Long.MAX_VALUE
        val keys = m.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            if (id == me) continue
            val j = m.optJSONObject(id)?.optLong("joined", 0L) ?: 0L
            if (j < bestJoined) { bestJoined = j; best = id }
        }
        return best
    }
}

/** Egyszerű HTTP kliens (Firebase REST és FCM). */
object Net {
    fun http(method: String, url: String, body: String? = null, headers: Map<String, String> = emptyMap()): Pair<Int, String> {
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 20000
            if (method == "PATCH") {
                c.requestMethod = "POST"
                c.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            } else {
                c.requestMethod = method
            }
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (body != null) {
                c.doOutput = true
                if (!headers.containsKey("Content-Type")) c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.use { s ->
                val bo = ByteArrayOutputStream()
                s.copyTo(bo)
                bo.toString("UTF-8")
            } ?: ""
            c.disconnect()
            Pair(code, text)
        } catch (e: Exception) {
            Pair(-1, e.message ?: "hiba")
        }
    }

    fun saveToken(ctx: Context, token: String) {
        val b = Prefs.base(ctx) ?: return
        val me = Prefs.str(ctx, "me")
        if (me.isEmpty() || token.isEmpty()) return
        thread { http("PUT", "$b/members/$me/fcm.json", JSONObject.quote(token)) }
    }

    /** Chatüzenet írása az adatbázisba (a widget gombjaihoz, amikor az app nincs nyitva). */
    fun postChat(ctx: Context, type: String, text: String?): Boolean {
        val b = Prefs.base(ctx) ?: return false
        val me = Prefs.str(ctx, "me")
        if (me.isEmpty()) return false
        val now = System.currentTimeMillis()
        val id = java.lang.Long.toString(now, 36) + Integer.toString((Math.random() * 1679616).toInt(), 36)
        val o = JSONObject().put("type", type).put("from", me).put("t", now)
        if (text != null) o.put("text", text)
        return http("PUT", "$b/chat/$id.json", o.toString()).first in 200..299
    }
}

/** Firebase indítása a háztartásban megadott beállításokkal (google-services.json nélkül). */
object Fire {
    fun init(ctx: Context): Boolean {
        try {
            if (FirebaseApp.getApps(ctx).isNotEmpty()) {
                fetchToken(ctx)
                return true
            }
            val js = Prefs.str(ctx, "fb").ifEmpty { DEFAULT_FB }
            val o = JSONObject(js)
            val opts = FirebaseOptions.Builder()
                .setProjectId(o.getString("projectId"))
                .setApplicationId(o.getString("appId"))
                .setApiKey(o.getString("apiKey"))
                .setGcmSenderId(o.getString("senderId"))
                .build()
            FirebaseApp.initializeApp(ctx, opts)
            Prefs.put(ctx, "fireErr" to null)
            fetchToken(ctx)
            return true
        } catch (e: Exception) {
            Prefs.put(ctx, "fireErr" to (e.javaClass.simpleName + ": " + e.message))
            return false
        }
    }

    /** A Firebase nyilvános azonosítói (nem titkos adatok) – így az értesítés akkor is indul, ha az adatbázis még nem töltött be. */
    const val DEFAULT_FB = "{\"projectId\":\"haztartas-tpj\",\"appId\":\"1:391295851251:android:33078b272fd45b1126f586\",\"apiKey\":\"AIzaSyAwREU5AzaDuJYXhdept1SFyxhMv2EQKEw\",\"senderId\":\"391295851251\"}"

    fun fetchToken(ctx: Context) {
        try {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { t ->
                if (t != null && t != Prefs.str(ctx, "token")) {
                    Prefs.put(ctx, "token" to t)
                }
                if (t != null) Net.saveToken(ctx, t)
                Prefs.put(ctx, "tokenErr" to null)
            }.addOnFailureListener { e ->
                Prefs.put(ctx, "tokenErr" to (e.javaClass.simpleName + ": " + e.message))
            }
        } catch (e: Exception) {
            Prefs.put(ctx, "tokenErr" to (e.javaClass.simpleName + ": " + e.message))
        }
    }
}

/** Push küldése a többieknek FCM HTTP v1-gyel, a háztartásban megadott szolgáltatásfiókkal. */
object Push {
    @Volatile private var accessToken: String? = null
    @Volatile private var expires = 0L

    private fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    @Volatile var lastErr = ""

    private fun token(sa: JSONObject): String? {
        val cached = accessToken
        if (cached != null && System.currentTimeMillis() < expires) return cached
        return try {
            val now = System.currentTimeMillis() / 1000
            val header = b64("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".toByteArray())
            val claim = JSONObject()
                .put("iss", sa.getString("client_email"))
                .put("scope", "https://www.googleapis.com/auth/firebase.messaging")
                .put("aud", "https://oauth2.googleapis.com/token")
                .put("iat", now)
                .put("exp", now + 3600)
            val unsigned = header + "." + b64(claim.toString().toByteArray())
            val pem = sa.getString("private_key")
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replace("\\n", "")
                .replace(Regex("\\s"), "")
            val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.decode(pem, Base64.DEFAULT)))
            val sig = Signature.getInstance("SHA256withRSA")
            sig.initSign(key)
            sig.update(unsigned.toByteArray())
            val jwt = unsigned + "." + b64(sig.sign())
            val (code, body) = Net.http(
                "POST", "https://oauth2.googleapis.com/token",
                "grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=$jwt",
                mapOf("Content-Type" to "application/x-www-form-urlencoded")
            )
            if (code != 200) { lastErr = "Google bejelentkezés hiba ($code): " + body.take(300); return null }
            val o = JSONObject(body)
            val t = o.getString("access_token")
            accessToken = t
            expires = System.currentTimeMillis() + (o.optLong("expires_in", 3600) - 120) * 1000
            t
        } catch (e: Exception) {
            lastErr = "Kulcs hiba: " + e.javaClass.simpleName + " " + e.message
            null
        }
    }

    /** A háztartás kulcsa, vagy ha az nincs, az appba épített. */
    fun saJson(ctx: Context): String {
        val p = Prefs.str(ctx, "sa")
        if (p.isNotEmpty()) return p
        val built = try { String(Base64.decode(BuildConfig.SA_B64, Base64.DEFAULT), Charsets.UTF_8) } catch (e: Exception) { "" }
        return if (built.contains("private_key")) built else ""
    }

    /** Ha a telefonon nincs meg a kulcs, magától lekéri a közös adatbázisból (cfg/sa). Háttérszálon hívandó. */
    fun loadSaFromDb(ctx: Context): String {
        val b = Prefs.base(ctx) ?: return ""
        val (code, body) = Net.http("GET", "$b/cfg/sa.json")
        if (code != 200 || body == "null") { Prefs.put(ctx, "saDb" to "nincs ($code)"); return "" }
        return try {
            val v = org.json.JSONTokener(body).nextValue()
            val s = if (v is String) v else v.toString()
            if (s.contains("private_key")) { Prefs.put(ctx, "sa" to s, "saDb" to "ok"); s } else ""
        } catch (e: Exception) { "" }
    }

    private fun log(ctx: Context, s: String) {
        val t = SimpleDateFormat("MM.dd HH:mm:ss", Locale("hu")).format(Date())
        Prefs.put(ctx, "lastPush" to "$t  $s")
    }

    fun send(ctx: Context, tokens: JSONArray, data: JSONObject) {
        if (tokens.length() == 0) { log(ctx, "A másik telefon még nem regisztrált (nincs token)"); return }
        thread {
            try {
                val saStr = saJson(ctx).ifEmpty { loadSaFromDb(ctx) }
                if (saStr.isEmpty()) { log(ctx, "Nincs küldőkulcs: az adatbázisban sincs (" + Prefs.str(ctx, "saDb") + ")"); return@thread }
                val sa = JSONObject(saStr)
                var project = sa.optString("project_id", "")
                if (project.isEmpty()) project = try { JSONObject(Prefs.str(ctx, "fb")).optString("projectId", "") } catch (e: Exception) { "" }
                val at = token(sa) ?: run { log(ctx, lastErr); return@thread }
                val results = StringBuilder()
                val d = JSONObject()
                val keys = data.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    // a "from" és a google./gcm. kezdetű kulcsok foglaltak az FCM-ben
                    val key = when {
                        k == "from" -> "sender"
                        k == "notification" || k == "message_type" || k.startsWith("google.") || k.startsWith("gcm.") -> "x_$k"
                        else -> k
                    }
                    d.put(key, data.opt(k)?.toString() ?: "")
                }
                for (i in 0 until tokens.length()) {
                    val msg = JSONObject().put(
                        "message", JSONObject()
                            .put("token", tokens.getString(i))
                            .put("data", d)
                            .put("android", JSONObject().put("priority", "high"))
                    )
                    val (code, body) = Net.http(
                        "POST", "https://fcm.googleapis.com/v1/projects/$project/messages:send", msg.toString(),
                        mapOf("Authorization" to "Bearer $at", "Content-Type" to "application/json; charset=utf-8")
                    )
                    results.append(if (code == 200) "OK ✓ " else "HIBA $code: " + body.take(300) + " ")
                }
                log(ctx, results.toString().trim())
            } catch (e: Exception) {
                log(ctx, "Küldési hiba: " + e.message)
            }
        }
    }
}

/** Értesítések és rezgés. */
object Notif {
    val BUZZ = longArrayOf(0, 450, 160, 450, 160, 800)

    fun channels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val msg = NotificationChannel("msg", "Üzenetek", NotificationManager.IMPORTANCE_HIGH)
        val buzz = NotificationChannel("buzz", "Megrezgetés", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true)
            vibrationPattern = BUZZ
            setSound(
                android.provider.Settings.System.DEFAULT_NOTIFICATION_URI,
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build()
            )
        }
        val house = NotificationChannel("house", "Feladatok, lista, események", NotificationManager.IMPORTANCE_DEFAULT)
        val rem = NotificationChannel("rem", "Emlékeztetők", NotificationManager.IMPORTANCE_HIGH)
        nm.createNotificationChannels(listOf(msg, buzz, house, rem))
    }

    fun tabFor(type: String): String = when (type) {
        "task", "event", "nudge", "rem" -> "cal"
        "list" -> "cart"
        "match", "menu" -> "menu"
        else -> "chat"
    }

    @SuppressLint("MissingPermission")
    fun show(ctx: Context, type: String, title: String, body: String, id: Int = (System.currentTimeMillis() % 100000).toInt(), picture: android.graphics.Bitmap? = null) {
        val channel = when (type) {
            "buzz" -> "buzz"
            "msg" -> "msg"
            "rem" -> "rem"
            else -> "house"
        }
        val open = Intent(ctx, MainActivity::class.java)
            .putExtra("tab", tabFor(type))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(ctx, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat)
            .setColor(0xFFF29B4B.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
        if (type == "buzz") b.setVibrate(BUZZ)
        if (picture != null) b.setLargeIcon(picture).setStyle(NotificationCompat.BigPictureStyle().bigPicture(picture))
        try {
            NotificationManagerCompat.from(ctx).notify(id, b.build())
        } catch (e: SecurityException) {
        }
    }

    fun vibrate(ctx: Context, pattern: LongArray) {
        try {
            val v: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (v == null) return
            if (pattern.size == 1) v.vibrate(VibrationEffect.createOneShot(pattern[0], VibrationEffect.DEFAULT_AMPLITUDE))
            else v.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (e: Exception) {
        }
    }
}
