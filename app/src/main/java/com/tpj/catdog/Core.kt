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
import kotlin.concurrent.thread

/** Az alkalmazás indulásakor: értesítési csatornák és (ha már be van állítva) a Firebase. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Notif.channels(this)
        Fire.init(this)
        Morning.schedule(this)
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
    /** Hangulat: 12 óráig él. */
    fun mood(ctx: Context, id: String): String {
        val m = members(ctx).optJSONObject(id)?.optJSONObject("mood") ?: return ""
        return if (System.currentTimeMillis() - m.optLong("t") < 12 * 3600000L) m.optString("k") else ""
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

    /** Belépőjegy hozzáfűzése az adatbázis-címhez. Háttérszálon hívandó. */
    fun au(ctx: Context, url: String): String {
        val t = Auth.token(ctx)
        if (t.isEmpty()) return url
        return url + (if (url.contains("?")) "&" else "?") + "auth=" + java.net.URLEncoder.encode(t, "UTF-8")
    }

    fun saveToken(ctx: Context, token: String) {
        val b = Prefs.base(ctx) ?: return
        val me = Prefs.str(ctx, "me")
        if (me.isEmpty() || token.isEmpty()) return
        thread { http("PUT", Net.au(ctx, "$b/members/$me/fcm.json"), JSONObject.quote(token)) }
    }

    /** Chatüzenet írása az adatbázisba (a widget gombjaihoz, amikor az app nincs nyitva). */
    fun postChat(ctx: Context, type: String, text: String?, pattern: String? = null): Boolean {
        val b = Prefs.base(ctx) ?: return false
        val me = Prefs.str(ctx, "me")
        if (me.isEmpty()) return false
        val now = System.currentTimeMillis()
        val id = java.lang.Long.toString(now, 36) + Integer.toString((Math.random() * 1679616).toInt(), 36)
        val o = JSONObject().put("type", type).put("from", me).put("t", now)
        if (text != null) o.put("text", text)
        if (pattern != null) o.put("pattern", pattern)
        return http("PUT", Net.au(ctx, "$b/chat/$id.json"), o.toString()).first in 200..299
    }

    /** Tételek felírása a bevásárlólistára (az értesítésből írt válaszból). */
    fun addToList(ctx: Context, names: List<String>): Boolean {
        val b = Prefs.base(ctx) ?: return false
        val me = Prefs.str(ctx, "me")
        val now = System.currentTimeMillis()
        val o = JSONObject()
        names.forEachIndexed { i, n ->
            val id = java.lang.Long.toString(now, 36) + Integer.toString((Math.random() * 1679616).toInt() + i, 36)
            o.put(id, JSONObject().put("name", n).put("by", me).put("at", now + i))
        }
        return http("PATCH", Net.au(ctx, "$b/list.json"), o.toString()).first in 200..299
    }
}

/** Firebase-belépés: a webes rész adja át a frissítő jegyet, a natív rész szükség esetén magától megújítja. */
object Auth {
    @Synchronized
    fun token(ctx: Context): String {
        val p = Prefs.get(ctx)
        val id = p.getString("idt", "") ?: ""
        val exp = p.getLong("idtExp", 0L)
        if (id.isNotEmpty() && exp > System.currentTimeMillis() + 120000) return id
        val rt = p.getString("rt", "") ?: ""
        val key = p.getString("apiKey", "") ?: ""
        if (rt.isEmpty() || key.isEmpty()) return ""
        val (code, body) = Net.http(
            "POST", "https://securetoken.googleapis.com/v1/token?key=$key",
            "grant_type=refresh_token&refresh_token=" + java.net.URLEncoder.encode(rt, "UTF-8"),
            mapOf("Content-Type" to "application/x-www-form-urlencoded")
        )
        if (code != 200) return ""
        return try {
            val o = JSONObject(body)
            val t = o.getString("id_token")
            Prefs.put(ctx, "idt" to t, "rt" to o.optString("refresh_token", rt),
                "idtExp" to System.currentTimeMillis() + o.optString("expires_in", "3600").toLong() * 1000)
            t
        } catch (e: Exception) { "" }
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
            val js = DEFAULT_FB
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
    const val DEFAULT_FB = "{\"projectId\":\"catdog-f1522\",\"appId\":\"1:231089861760:android:f23a30dd43cae78a6c2265\",\"apiKey\":\"AIzaSyB7cxPYK5_yjwKPt3JIwgP_Z_p5jSP44Cg\",\"senderId\":\"231089861760\"}"

    fun fetchToken(ctx: Context) {
        try {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { t ->
                if (t != null && t != Prefs.str(ctx, "token2")) {
                    Prefs.put(ctx, "token2" to t)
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

/** Push küldése közvetlenül a telefonról (FCM HTTP v1), az appba épített szolgáltatásfiókkal (res/raw/sa.json). */
object Push {
    @Volatile private var accessToken: String? = null
    @Volatile private var expires = 0L
    @Volatile var lastErr = ""

    private fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    /** Az új kulcs a jelszóval védett közös adatbázisból jön (Beállítások > Haladó); amíg nincs ilyen, a régi, beépített él. */
    private fun sa(ctx: Context): JSONObject {
        val fromDb = Prefs.str(ctx, "saDb2")
        if (fromDb.contains("private_key")) return JSONObject(fromDb)
        return JSONObject(ctx.resources.openRawResource(R.raw.sa).bufferedReader().use { it.readText() })
    }
    fun forgetAccess() { accessToken = null }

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
                .replace(Regex("\\s"), "")
            val key = java.security.KeyFactory.getInstance("RSA").generatePrivate(java.security.spec.PKCS8EncodedKeySpec(Base64.decode(pem, Base64.DEFAULT)))
            val sig = java.security.Signature.getInstance("SHA256withRSA")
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

    private fun log(ctx: Context, s: String) {
        val t = SimpleDateFormat("MM.dd HH:mm:ss", Locale("hu")).format(Date())
        Prefs.put(ctx, "lastPush" to "$t  $s")
    }

    fun send(ctx: Context, tokens: JSONArray, data: JSONObject) {
        if (tokens.length() == 0) { log(ctx, "A másik telefon még nem regisztrált (nincs token)"); return }
        thread {
            try {
                val sa = sa(ctx)
                val project = sa.getString("project_id")
                val at = token(sa) ?: run { log(ctx, lastErr); return@thread }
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
                val results = StringBuilder()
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
    /** Rezgetés-minták: rövid, hosszú, cikk-cakk. */
    val PATTERNS = mapOf(
        "short" to longArrayOf(0, 260, 120, 260),
        "long" to longArrayOf(0, 1600),
        "zig" to longArrayOf(0, 110, 70, 110, 70, 110, 70, 420, 160, 110, 70, 110, 70, 110, 70, 420)
    )
    fun pattern(name: String?): LongArray = PATTERNS[name ?: ""] ?: PATTERNS.getValue("short")
    fun buzzChannel(name: String?): String = "buzz_" + (if (PATTERNS.containsKey(name ?: "")) name else "short")

    fun channels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        // IMPORTANCE_HIGH + hang + rezgés = felülről legördülő értesítés (mint a Messengernél)
        val msg = NotificationChannel("chat", "Üzenetek", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 180, 90, 180)
            setSound(
                android.provider.Settings.System.DEFAULT_NOTIFICATION_URI,
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT).build()
            )
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        nm.deleteNotificationChannel("buzz")
        val labels = mapOf("short" to "Rövid", "long" to "Hosszú", "zig" to "Cikk-cakk")
        val buzzes = PATTERNS.map { (k, pat) ->
            NotificationChannel("buzz_$k", "Megrezgetés – " + labels[k], NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = pat
                setSound(
                    android.provider.Settings.System.DEFAULT_NOTIFICATION_URI,
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT).build()
                )
                setBypassDnd(false)
            }
        }
        val house = NotificationChannel("house", "Feladatok, lista, események", NotificationManager.IMPORTANCE_DEFAULT)
        val rem = NotificationChannel("rem", "Emlékeztetők", NotificationManager.IMPORTANCE_HIGH)
        val love = NotificationChannel("love", "Simogatás és szív (csendes)", NotificationManager.IMPORTANCE_LOW)
        nm.createNotificationChannels(listOf(msg, house, rem, love) + buzzes)
    }

    fun tabFor(type: String): String = when (type) {
        "task", "event", "nudge", "rem" -> "cal"
        "list", "shop" -> "cart"
        "match", "menu" -> "menu"
        "spend" -> "coin"
        "morning" -> "chat"
        else -> "chat"
    }

    fun petRes(pet: String, mood: String): Int = when (pet) {
        "cat" -> when (mood) { "happy" -> R.drawable.pet_cat_happy; "love" -> R.drawable.pet_cat_love; "tired" -> R.drawable.pet_cat_tired; "hungry" -> R.drawable.pet_cat_hungry; "sad" -> R.drawable.pet_cat_sad; else -> R.drawable.pet_cat }
        "bunny" -> when (mood) { "happy" -> R.drawable.pet_bunny_happy; "love" -> R.drawable.pet_bunny_love; "tired" -> R.drawable.pet_bunny_tired; "hungry" -> R.drawable.pet_bunny_hungry; "sad" -> R.drawable.pet_bunny_sad; else -> R.drawable.pet_bunny }
        else -> when (mood) { "happy" -> R.drawable.pet_dog_happy; "love" -> R.drawable.pet_dog_love; "tired" -> R.drawable.pet_dog_tired; "hungry" -> R.drawable.pet_dog_hungry; "sad" -> R.drawable.pet_dog_sad; else -> R.drawable.pet_dog }
    }

    /** A küldő kedvence kerek képként (mint a profilkép a Messengerben). */
    fun avatar(ctx: Context, from: String): android.graphics.Bitmap? = try {
        val res = petRes(Prefs.pet(ctx, from), Prefs.mood(ctx, from))
        val src = android.graphics.BitmapFactory.decodeResource(ctx.resources, res)
        val size = 192
        val out = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(out)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.color = when (Prefs.pet(ctx, from)) { "cat" -> 0xFFFFE0C7.toInt(); "bunny" -> 0xFFDCE3F5.toInt(); else -> 0xFFCFE4D8.toInt() }
        cv.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        val clip = android.graphics.Path().apply { addCircle(size / 2f, size / 2f, size / 2f, android.graphics.Path.Direction.CW) }
        cv.clipPath(clip)
        cv.drawBitmap(src, null, android.graphics.RectF(0f, 0f, size.toFloat(), size.toFloat()), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        out
    } catch (e: Exception) { null }

    /** Messenger-szerű beszélgetés-értesítés: kerek kép, név, az utolsó néhány üzenet egymás alatt, válasz gomb. */
    fun showChat(ctx: Context, from: String, fromName: String, text: String, type: String, pattern: String? = null, picture: android.graphics.Bitmap? = null) {
        try {
            val me = Prefs.str(ctx, "me")
            val convId = "chat"
            val av = avatar(ctx, from)
            val sender = androidx.core.app.Person.Builder().setName(fromName.ifEmpty { "CatDog" }).setKey(from)
                .apply { if (av != null) setIcon(androidx.core.graphics.drawable.IconCompat.createWithAdaptiveBitmap(av)) }.build()
            val mePerson = androidx.core.app.Person.Builder().setName("Te").setKey(me.ifEmpty { "me" }).build()
            // beszélgetés-parancsikon: ettől kerül az értesítés a „Beszélgetések” közé, kerek profilképpel
            val open = Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("tab", "chat")
            val sc = androidx.core.content.pm.ShortcutInfoCompat.Builder(ctx, convId)
                .setShortLabel(fromName.ifEmpty { "CatDog" }).setLongLived(true).setPerson(sender).setIntent(open)
                .apply { if (av != null) setIcon(androidx.core.graphics.drawable.IconCompat.createWithAdaptiveBitmap(av)) }
                .build()
            try { androidx.core.content.pm.ShortcutManagerCompat.pushDynamicShortcut(ctx, sc) } catch (e: Exception) {}
            // az utolsó 6 üzenet (amíg meg nem nyitod az appot)
            val hist = try { JSONArray(Prefs.str(ctx, "nHist").ifEmpty { "[]" }) } catch (e: Exception) { JSONArray() }
            hist.put(JSONObject().put("k", from).put("n", fromName).put("t", text).put("w", System.currentTimeMillis()))
            while (hist.length() > 6) hist.remove(0)
            Prefs.put(ctx, "nHist" to hist.toString())
            val style = NotificationCompat.MessagingStyle(mePerson)
            for (i in 0 until hist.length()) {
                val o = hist.getJSONObject(i)
                val p = if (o.optString("k") == me) null else if (o.optString("k") == from) sender
                    else androidx.core.app.Person.Builder().setName(o.optString("n")).setKey(o.optString("k")).build()
                style.addMessage(o.optString("t"), o.optLong("w"), p)
            }
            if (picture != null) {
                val m = NotificationCompat.MessagingStyle.Message("✏️ Rajz", System.currentTimeMillis(), sender)
                try {
                    val f = java.io.File(ctx.cacheDir, "notif_draw.png")
                    f.outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    m.setData("image/png", androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f))
                } catch (e: Exception) {}
                style.addMessage(m)
            }
            val pi = PendingIntent.getActivity(ctx, 1, open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val remote = androidx.core.app.RemoteInput.Builder(ReplyReceiver.KEY).setLabel("Válasz…").build()
            val replyPi = PendingIntent.getBroadcast(ctx, 2, Intent(ctx, ReplyReceiver::class.java),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val reply = NotificationCompat.Action.Builder(R.drawable.ic_stat, "Válasz", replyPi)
                .addRemoteInput(remote).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .setShowsUserInterface(false).build()
            val b = NotificationCompat.Builder(ctx, if (type == "buzz") buzzChannel(pattern) else "chat")
                .setSmallIcon(R.drawable.ic_stat)
                .setColor(ACCENT)
                .setStyle(style)
                .setShortcutId(convId)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .addAction(reply)
            if (av != null) b.setLargeIcon(av)
            if (type == "buzz") b.setVibrate(pattern(pattern))
            NotificationManagerCompat.from(ctx).notify(CHAT_ID, b.build())
        } catch (e: SecurityException) {
        } catch (e: Exception) {
            show(ctx, type, fromName, text, from = from, pattern = pattern, picture = picture)
        }
    }
    const val CHAT_ID = 4242
    const val SHOP_ID = 4343

    /** "Éppen vásárol, kell valami?" – a beírt válasz rögtön a bevásárlólistára kerül. */
    @SuppressLint("MissingPermission")
    fun showShop(ctx: Context, from: String, title: String, body: String, done: String? = null) {
        val open = Intent(ctx, MainActivity::class.java).putExtra("tab", "cart").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(ctx, SHOP_ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val replyPi = PendingIntent.getBroadcast(ctx, 3, Intent(ctx, ReplyReceiver::class.java).setAction(ReplyReceiver.ACTION_LIST).putExtra("from", from).putExtra("title", title).putExtra("body", body),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val add = NotificationCompat.Action.Builder(R.drawable.ic_cart, "Ezt kérem", replyPi)
            .addRemoteInput(androidx.core.app.RemoteInput.Builder(ReplyReceiver.KEY).setLabel("Pl. tej, kenyér").build()).setShowsUserInterface(false).build()
        val b = NotificationCompat.Builder(ctx, "chat").setSmallIcon(R.drawable.ic_stat).setColor(ACCENT)
            .setContentTitle(title).setContentText(done ?: body).setStyle(NotificationCompat.BigTextStyle().bigText(done ?: body))
            .setAutoCancel(true).setContentIntent(pi).setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setOnlyAlertOnce(done != null).addAction(add)
        avatar(ctx, from)?.let { b.setLargeIcon(it) }
        try { NotificationManagerCompat.from(ctx).notify(SHOP_ID, b.build()) } catch (e: SecurityException) {}
    }
    val ACCENT = 0xFF1E5B47.toInt()

    @SuppressLint("MissingPermission")
    fun show(ctx: Context, type: String, title: String, body: String, id: Int = (System.currentTimeMillis() % 100000).toInt(), picture: android.graphics.Bitmap? = null, from: String = "", pattern: String? = null, topic: String = "", urgent: Boolean = false) {
        val channel = when (if (urgent) "rem" else type) {
            "buzz" -> buzzChannel(pattern)
            "msg" -> "chat"
            "rem" -> "rem"
            else -> "house"
        }
        val open = Intent(ctx, MainActivity::class.java)
            .putExtra("tab", tabFor(type))
            .putExtra("topic", topic)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(ctx, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat)
            .setColor(ACCENT)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(if (type == "msg" || type == "buzz") NotificationCompat.CATEGORY_MESSAGE else NotificationCompat.CATEGORY_REMINDER)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
        if (from.isNotEmpty()) avatar(ctx, from)?.let { b.setLargeIcon(it) }
        if (type == "buzz") b.setVibrate(pattern(pattern))
        if (picture != null) b.setLargeIcon(picture).setStyle(NotificationCompat.BigPictureStyle().bigPicture(picture))
        try {
            NotificationManagerCompat.from(ctx).notify(id, b.build())
        } catch (e: SecurityException) {
        }
    }

    /** Csendes, összevont értesítés: egyszerre csak egy van belőle. */
    @SuppressLint("MissingPermission")
    fun showLove(ctx: Context, from: String, text: String) {
        val pi = PendingIntent.getActivity(ctx, LOVE_ID, Intent(ctx, MainActivity::class.java).putExtra("tab", "chat").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(ctx, "love").setSmallIcon(R.drawable.ic_stat).setColor(ACCENT).setContentTitle(text)
            .setContentText("A widgeten te is megsimogathatod.").setAutoCancel(true).setSilent(true).setContentIntent(pi).setPriority(NotificationCompat.PRIORITY_LOW)
        avatar(ctx, from)?.let { b.setLargeIcon(it) }
        try { NotificationManagerCompat.from(ctx).notify(LOVE_ID, b.build()) } catch (e: SecurityException) {}
    }
    const val LOVE_ID = 4545

    /** Lágy rezgés (dorombolás, szív); érintés-visszajelzésként megy, így a néma módot is tiszteli. */
    fun vibrateSoft(ctx: Context, pattern: LongArray, amp: Int) = vibrate(ctx, pattern, amp)

    fun vibrate(ctx: Context, pattern: LongArray, amp: Int = 255) {
        try {
            val v: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (v == null) return
            // teljes erővel: a rezgő szakaszok 255-ös erősséggel
            val amps = IntArray(pattern.size) { i -> if (i % 2 == 1) amp else 0 }
            val effect = if (v.hasAmplitudeControl()) VibrationEffect.createWaveform(pattern, amps, -1) else VibrationEffect.createWaveform(pattern, -1)
            val attrs = AudioAttributes.Builder().setUsage(if (amp == 255) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            @Suppress("DEPRECATION")
            v.vibrate(effect, attrs)
        } catch (e: Exception) {
        }
    }
}
