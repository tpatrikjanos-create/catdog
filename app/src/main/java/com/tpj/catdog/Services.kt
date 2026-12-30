package com.tpj.catdog

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.widget.RemoteViews
import java.io.File
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Beérkező push: értesítés, rezgés, widget frissítése. */
class FcmService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        Prefs.put(this, "token2" to token)
        Net.saveToken(this, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val d = message.data
        Prefs.put(this, "lastRecv" to SimpleDateFormat("MM.dd HH:mm:ss", Locale("hu")).format(Date()) + "  " + (d["type"] ?: "?"))
        val sp = d["sp"] ?: ""
        if (sp.isNotEmpty() && sp != Prefs.str(this, "sp")) return
        val type = d["type"] ?: "msg"
        val title = d["title"] ?: "CatDog"
        val body = d["body"] ?: ""
        val from = d["sender"] ?: ""
        if (type == "msg" || type == "buzz") {
            Prefs.put(
                this,
                "lastFrom" to from,
                "lastText" to (if (type == "buzz") "Megrezgetett" else body),
                "lastTime" to System.currentTimeMillis(),
                "lastType" to type,
                "unread" to (Prefs.get(this).getInt("unread", 0) + 1)
            )
        }
        val fromName = d["fromName"] ?: Prefs.name(this, from)
        if (type == "pet" || type == "heart") {
            Love.received(this, from, fromName, type, d["n"]?.toIntOrNull() ?: 1)
            CatWidget.animate(this, null)
            Thread.sleep(5000)
            CatWidget.stopAnim(this)
            return
        }
        if (type == "draw") {
            val img = d["img"] ?: ""
            val bmp = Drawing.fetch(this, img)
            Prefs.put(this, "lastFrom" to from, "lastText" to "Rajzolt neked", "lastTime" to System.currentTimeMillis(), "lastType" to "draw", "wDraw" to if (bmp != null) "1" else null)
            Notif.showChat(this, from, fromName, "Rajzolt neked", "msg", picture = bmp)
        } else if (type == "msg" && d["topic"].isNullOrEmpty()) {
            Notif.showChat(this, from, fromName, body, "msg")
        } else if (type == "buzz") {
            Notif.showChat(this, from, fromName, "Megrezgetett", "buzz", pattern = d["pattern"])
        } else if (type == "shop") {
            Notif.showShop(this, from, title, body)
        } else {
            Notif.show(this, type, title, body, from = from, pattern = d["pattern"], topic = d["topic"] ?: "", urgent = d["urgent"] == "1")
        }
        if (type == "buzz") Notif.vibrate(this, Notif.pattern(d["pattern"]))
        CatWidget.refresh(this)
    }
}

/** Rajz letöltése az adatbázisból, és mentése a widgethez. */
object Drawing {
    fun file(ctx: Context) = File(ctx.filesDir, "last_drawing.jpg")

    fun fetch(ctx: Context, imgId: String): Bitmap? {
        val b = Prefs.base(ctx) ?: return null
        if (imgId.isEmpty()) return null
        return try {
            val (code, body) = Net.http("GET", Net.au(ctx, "${b}_img/$imgId.json"))
            if (code != 200 || body == "null") return null
            val dataUrl = org.json.JSONTokener(body).nextValue() as? String ?: return null
            val bytes = Base64.decode(dataUrl.substringAfter(","), Base64.DEFAULT)
            val full = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val k = minOf(1f, 480f / maxOf(full.width, full.height))
            val bmp = if (k < 1f) Bitmap.createScaledBitmap(full, (full.width * k).toInt(), (full.height * k).toInt(), true) else full
            file(ctx).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            bmp
        } catch (e: Exception) {
            null
        }
    }

    fun load(ctx: Context): Bitmap? = try { BitmapFactory.decodeFile(file(ctx).absolutePath) } catch (e: Exception) { null }
}

/** Emlékeztető értesítés (az app ütemezi az AlarmManagerrel). */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Notif.show(ctx, "rem", intent.getStringExtra("title") ?: "Emlékeztető", intent.getStringExtra("body") ?: "", (intent.getStringExtra("id") ?: "").hashCode())
    }

    companion object {
        private fun pi(ctx: Context, id: String, title: String?, body: String?, flags: Int): PendingIntent? {
            val i = Intent(ctx, ReminderReceiver::class.java).putExtra("id", id)
            if (title != null) i.putExtra("title", title)
            if (body != null) i.putExtra("body", body)
            return PendingIntent.getBroadcast(ctx, id.hashCode(), i, flags or PendingIntent.FLAG_IMMUTABLE)
        }

        fun schedule(ctx: Context, id: String, at: Long, title: String, body: String) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val p = pi(ctx, id, title, body, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
            save(ctx, id, JSONObject().put("at", at).put("t", title).put("b", body))
        }

        /** Az ütemezés másolata: újraindítás után a rendszer mindent elfelejt, ebből áll vissza. */
        private fun save(ctx: Context, id: String, o: JSONObject?) {
            val all = try { JSONObject(Prefs.str(ctx, "alarms").ifEmpty { "{}" }) } catch (e: Exception) { JSONObject() }
            if (o == null) all.remove(id) else all.put(id, o)
            Prefs.put(ctx, "alarms" to all.toString())
        }

        fun restore(ctx: Context) {
            val all = try { JSONObject(Prefs.str(ctx, "alarms").ifEmpty { "{}" }) } catch (e: Exception) { return }
            for (id in all.keys().asSequence().toList()) {
                val o = all.optJSONObject(id) ?: continue
                if (o.optLong("at") > System.currentTimeMillis()) schedule(ctx, id, o.optLong("at"), o.optString("t"), o.optString("b")) else save(ctx, id, null)
            }
        }

        fun cancel(ctx: Context, id: String) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val p = pi(ctx, id, null, null, PendingIntent.FLAG_NO_CREATE) ?: return
            am.cancel(p)
            p.cancel()
            save(ctx, id, null)
        }
    }
}

/** Reggeli összefoglaló: mai programok, saját feladatok, vacsora, közös nap, egy évvel ezelőtti fotó. */
class Morning : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != ACTION) { // telefon újraindítása vagy appfrissítés után
            schedule(ctx)
            ReminderReceiver.restore(ctx)
            CatWidget.refresh(ctx)
            return
        }
        schedule(ctx)
        val pending = goAsync()
        thread { try { build(ctx) } catch (e: Exception) {} finally { pending.finish() } }
    }

    private fun obj(ctx: Context, path: String): JSONObject {
        val b = Prefs.base(ctx) ?: return JSONObject()
        val (c, t) = Net.http("GET", Net.au(ctx, "$b/$path"))
        return if (c == 200 && t.startsWith("{")) JSONObject(t) else JSONObject()
    }

    /** A közös reggeli kártya a chatbe (naponta egy, kötött azonosítóval) és az értesítés, ami megnyitja. */
    private fun build(ctx: Context) {
        val me = Prefs.str(ctx, "me")
        val b = Prefs.base(ctx) ?: return
        if (me.isEmpty()) return
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val lines = ArrayList<String>()
        val items = org.json.JSONArray()
        fun nm(id: String) = if (id == me) "Te" else Prefs.name(ctx, id)
        val days = obj(ctx, "days.json")
        for (k in days.keys()) {
            val d = days.optJSONObject(k) ?: continue
            val date = d.optString("date")
            if (date == today || (d.optBoolean("yearly") && date.length == 10 && date.substring(5) == today.substring(5) && today >= date)) {
                lines.add("Ma van: " + d.optString("title"))
                items.put(JSONObject().put("k", "day").put("id", k).put("title", d.optString("title")))
            }
        }
        val ev = ArrayList<JSONObject>()
        val events = obj(ctx, "events.json")
        for (k in events.keys()) {
            val e = events.optJSONObject(k) ?: continue
            if (e.optString("date") == today) ev.add(JSONObject().put("k", "ev").put("id", k).put("title", e.optString("title")).put("time", e.optString("time")).put("who", e.optString("who").ifEmpty { "all" }))
        }
        for (e in ev.sortedBy { it.optString("time") }) {
            val who = e.optString("who")
            lines.add((if (e.optString("time").isNotEmpty()) e.optString("time") + " " else "") + e.optString("title") + (if (who != "all" && who != me) " (" + nm(who) + ")" else ""))
            items.put(e)
        }
        val tasks = obj(ctx, "tasks.json")
        val byWho = LinkedHashMap<String, ArrayList<String>>()
        val ts = ArrayList<JSONObject>()
        for (k in tasks.keys()) {
            val t = tasks.optJSONObject(k) ?: continue
            if (t.optString("status") == "done" || t.optString("status") == "declined") continue
            val due = t.optString("due")
            if (due.isEmpty() || due > today) continue
            ts.add(JSONObject().put("k", "task").put("id", k).put("title", t.optString("title")).put("time", t.optString("time")).put("to", t.optString("to")).put("late", due < today))
        }
        for (t in ts.sortedBy { it.optString("time").ifEmpty { "99" } }) {
            items.put(t)
            byWho.getOrPut(t.optString("to")) { ArrayList() }.add(t.optString("title"))
        }
        for ((w, l) in byWho) lines.add((if (w == "all") "Közös" else nm(w)) + ": " + l.joinToString(", "))
        val menu = obj(ctx, "menu/$today.json")
        val meal = menu.optString("name")
        if (meal.isNotEmpty()) {
            lines.add("Vacsora: $meal")
            items.put(JSONObject().put("k", "meal").put("id", menu.optString("mealId")).put("title", meal))
        }
        val yr = yearAgo(ctx)
        if (yr) lines.add("Egy éve ezen a napon fotót küldtetek. Nézzétek meg az Emlékek között.")
        if (lines.isEmpty()) return // üres napon nem zavar
        val url = Net.au(ctx, "$b/chat/day_$today.json")
        val (gc, gb) = Net.http("GET", url)
        if (gc == 200 && gb == "null") Net.http("PUT", url, JSONObject().put("type", "day").put("d", today).put("t", System.currentTimeMillis()).put("items", items).put("yr", yr).toString())
        Notif.show(ctx, "morning", "Jó reggelt!", lines.joinToString("\n"), 4444, from = Prefs.partner(ctx))
    }

    /** Volt-e fotó vagy rajz a chatben pontosan egy éve? (az üzenetek azonosítója az időponttal kezdődik) */
    private fun yearAgo(ctx: Context): Boolean {
        val c = Calendar.getInstance().apply { add(Calendar.YEAR, -1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }
        val a = java.lang.Long.toString(c.timeInMillis, 36)
        val z = java.lang.Long.toString(c.timeInMillis + 86400000L, 36)
        val o = obj(ctx, "chat.json?orderBy=%22%24key%22&startAt=%22$a%22&endAt=%22$z%22")
        return o.keys().asSequence().any { (o.optJSONObject(it)?.optString("img") ?: "").isNotEmpty() }
    }

    companion object {
        const val ACTION = "com.tpj.catdog.MORNING"
        fun schedule(ctx: Context) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val p = PendingIntent.getBroadcast(ctx, 9, Intent(ctx, Morning::class.java).setAction(ACTION), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            if (Prefs.str(ctx, "mornOff") == "1" || Prefs.str(ctx, "me").isEmpty()) { am.cancel(p); return }
            val hm = Prefs.str(ctx, "mornT").ifEmpty { "07:30" }.split(":")
            val c = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hm.getOrNull(0)?.toIntOrNull() ?: 7); set(Calendar.MINUTE, hm.getOrNull(1)?.toIntOrNull() ?: 30); set(Calendar.SECOND, 0)
                if (timeInMillis <= System.currentTimeMillis() + 30000) add(Calendar.DAY_OF_YEAR, 1)
            }
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.timeInMillis, p)
        }
    }
}

/** Válasz közvetlenül az értesítésből (mint a Messengerben). */
class ReplyReceiver : BroadcastReceiver() {
    companion object { const val KEY = "reply"; const val ACTION_LIST = "com.tpj.catdog.LISTADD" }
    override fun onReceive(ctx: Context, intent: Intent) {
        val text = androidx.core.app.RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY)?.toString()?.trim() ?: return
        if (text.isEmpty()) return
        val pending = goAsync()
        thread {
            try {
                val me = Prefs.str(ctx, "me")
                val myName = Prefs.name(ctx, me).ifEmpty { "Valaki" }
                if (intent.action == ACTION_LIST) {
                    val names = text.split(",", "\n").map { it.trim() }.filter { it.isNotEmpty() }
                    val ok = Net.addToList(ctx, names)
                    if (ok) Push.send(ctx, Prefs.otherTokens(ctx), JSONObject().put("type", "list").put("urgent", "1").put("title", "$myName ezt kéri még").put("body", names.joinToString(", "))
                        .put("from", me).put("fromName", myName).put("sp", Prefs.str(ctx, "sp")))
                    Notif.showShop(ctx, intent.getStringExtra("from") ?: "", intent.getStringExtra("title") ?: "", intent.getStringExtra("body") ?: "",
                        if (ok) "Felkerült a listára: " + names.joinToString(", ") else "Nem sikerült, nincs internet? Próbáld újra.")
                    CatWidget.refresh(ctx)
                    return@thread
                }
                Net.postChat(ctx, "msg", text)
                Push.send(ctx, Prefs.otherTokens(ctx), JSONObject().put("type", "msg").put("title", myName).put("body", text)
                    .put("from", me).put("fromName", myName).put("sp", Prefs.str(ctx, "sp")))
                Notif.showChat(ctx, me, myName, text, "msg")
                CatWidget.refresh(ctx)
            } finally { pending.finish() }
        }
    }
}

/** A widget gombjai az app megnyitása nélkül: megrezgetés, simogatás, szív. */
class WidgetAction : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            ACTION_BUZZ -> buzz(ctx)
            ACTION_PET -> love(ctx, "pet")
            ACTION_HEART -> love(ctx, "heart")
        }
    }

    private fun buzz(ctx: Context) {
        val pending = goAsync()
        CatWidget.note(ctx, "Rezgetés küldése…")
        thread {
            try {
                val pat = Prefs.str(ctx, "buzzPattern").ifEmpty { "short" }
                val ok = Net.postChat(ctx, "buzz", null, pat)
                val me = Prefs.str(ctx, "me")
                val myName = Prefs.name(ctx, me).ifEmpty { "Valaki" }
                Push.send(
                    ctx, Prefs.otherTokens(ctx),
                    JSONObject().put("type", "buzz").put("pattern", pat).put("title", "$myName megrezgetett").put("body", "Koppints a válaszhoz")
                        .put("from", me).put("fromName", myName).put("sp", Prefs.str(ctx, "sp"))
                )
                Notif.vibrate(ctx, longArrayOf(0, 60, 80, 60))
                CatWidget.note(ctx, if (ok) "Megrezgetted" else "Nem sikerült, nincs internet?")
                Thread.sleep(3500)
                CatWidget.clearNote(ctx)
            } finally {
                pending.finish()
            }
        }
    }

    /** Simogatás / szív: az állat azonnal reagál; a gyors egymás utáni koppintások egy értesítésben mennek el. */
    private fun love(ctx: Context, kind: String) {
        val pending = goAsync()
        val pet = Prefs.pet(ctx, Prefs.partner(ctx))
        val mySeq = synchronized(LOCK) { seq++; count[kind] = (count[kind] ?: 0) + 1; seq }
        CatWidget.animate(ctx, if (kind == "heart") "Szív elküldve" else "Megsimogattad")
        if (kind == "heart") Notif.vibrateSoft(ctx, longArrayOf(0, 40, 90, 70), 160)
        else Notif.vibrateSoft(ctx, when (pet) {
            "cat" -> LongArray(41) { if (it == 0) 0L else if (it % 2 == 1) 55L else 28L } // dorombolás
            "dog" -> LongArray(13) { if (it == 0) 0L else if (it % 2 == 1) 45L else 190L } // farokcsóválás
            else -> longArrayOf(0, 35, 160, 35, 160, 35)
        }, if (pet == "cat") 70 else 110)
        thread {
            try {
                Thread.sleep(1500)
                var todo: Map<String, Int> = emptyMap()
                synchronized(LOCK) { if (seq == mySeq) { todo = HashMap(count); count.clear() } }
                val me = Prefs.str(ctx, "me")
                val myName = Prefs.name(ctx, me).ifEmpty { "Valaki" }
                for ((k, n) in todo) Push.send(ctx, Prefs.otherTokens(ctx), JSONObject().put("type", k).put("n", n)
                    .put("title", myName).put("body", Love.text(myName, k, n)).put("from", me).put("fromName", myName).put("sp", Prefs.str(ctx, "sp")))
                if (todo.isNotEmpty()) { Thread.sleep(2800); if (synchronized(LOCK) { seq == mySeq }) CatWidget.stopAnim(ctx) }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_BUZZ = "com.tpj.catdog.BUZZ"
        const val ACTION_PET = "com.tpj.catdog.PET"
        const val ACTION_HEART = "com.tpj.catdog.HEART"
        private val LOCK = Any()
        private var seq = 0
        private val count = HashMap<String, Int>()
    }
}

/** Beérkező simogatás és szív: csendes értesítés, és 3 óráig (vagy a következő üzenetig) látszik a widgeten. */
object Love {
    fun text(name: String, kind: String, n: Int) = when {
        kind == "heart" && n > 1 -> "$name $n szívet küldött"
        kind == "heart" -> "$name szívet küldött"
        n > 2 -> "$name sokat simogatott"
        else -> "$name megsimogatott"
    }

    fun received(ctx: Context, from: String, name: String, kind: String, n: Int) {
        val now = System.currentTimeMillis()
        val p = Prefs.get(ctx)
        val same = p.getString("loveKind", "") == kind && p.getString("loveFrom", "") == from && now - p.getLong("loveT", 0L) < 3600000L
        val sum = (if (same) p.getInt("loveN", 0) else 0) + n.coerceIn(1, 99)
        Prefs.put(ctx, "loveKind" to kind, "loveFrom" to from, "loveT" to now, "loveN" to sum)
        Notif.showLove(ctx, from, text(name, kind, sum))
    }

    fun active(ctx: Context): Boolean {
        val p = Prefs.get(ctx)
        val t = p.getLong("loveT", 0L)
        return t > p.getLong("lastTime", 0L) && System.currentTimeMillis() - t < 3 * 3600000L
    }
}

/** Kezdőképernyő-widget: a társ kedvence, utolsó üzenete, gombok, mai teendők, lista. */
class CatWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        render(ctx)
        refresh(ctx)
    }

    companion object {
        private fun ago(t: Long): String {
            if (t <= 0) return ""
            val m = (System.currentTimeMillis() - t) / 60000
            return when {
                m < 1 -> "most"
                m < 60 -> "$m perce"
                m < 24 * 60 -> "${m / 60} órája"
                else -> SimpleDateFormat("MMM d.", Locale("hu")).format(Date(t))
            }
        }

        private fun nextDay(json: String): String? {
            if (json.isEmpty()) return null
            val o = try { JSONObject(json) } catch (e: Exception) { return null }
            val today = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
            var best: Pair<Int, String>? = null
            for (k in o.keys()) {
                val d = o.optJSONObject(k) ?: continue
                val x = d.optString("date").split("-").mapNotNull { it.toIntOrNull() }
                if (x.size != 3) continue
                val c = (today.clone() as Calendar).apply { set(x[0], x[1] - 1, x[2]) }
                if (d.optBoolean("yearly")) { c.set(Calendar.YEAR, today.get(Calendar.YEAR)); if (c.before(today)) c.add(Calendar.YEAR, 1) }
                val left = Math.round((c.timeInMillis - today.timeInMillis) / 86400000.0).toInt()
                if (left in 0..60 && (best == null || left < best.first)) best = Pair(left, d.optString("title"))
            }
            val b = best ?: return null
            return b.second + when (b.first) { 0 -> ": ma van"; 1 -> ": holnap"; else -> ": ${b.first} nap" }
        }

        /** Friss adatok letöltése az adatbázisból, majd újrarajzolás. */
        fun refresh(ctx: Context) {
            val b = Prefs.base(ctx) ?: run { render(ctx); return }
            thread {
                try {
                    val me = Prefs.str(ctx, "me")
                    val (mc, mb) = Net.http("GET", Net.au(ctx, "$b/members.json"))
                    if (mc == 200 && mb != "null") Prefs.put(ctx, "members" to mb)
                    // utolsó üzenet a többiektől
                    val (cc, cb) = Net.http("GET", Net.au(ctx, "$b/chat.json?orderBy=%22%24key%22&limitToLast=40"))
                    if (cc == 200 && cb != "null") {
                        val o = JSONObject(cb)
                        var best: JSONObject? = null
                        val keys = o.keys()
                        while (keys.hasNext()) {
                            val m = o.optJSONObject(keys.next()) ?: continue
                            if (m.optString("from") == me) continue
                            val ty = m.optString("type")
                            if (ty != "msg" && ty != "buzz" && ty != "task" && ty != "draw") continue
                            if (best == null || m.optLong("t") > best.optLong("t")) best = m
                        }
                        if (best != null) {
                            val ty = best.optString("type")
                            val txt = when (ty) {
                                "buzz" -> "Megrezgetett"
                                "task" -> "Feladatot kért: " + best.optString("text")
                                "draw" -> "Rajzolt neked"
                                else -> when {
                                    best.optString("text").isNotEmpty() -> best.optString("text")
                                    best.has("audio") -> "Hangüzenetet küldött"
                                    best.has("gif") -> "GIF-et küldött"
                                    else -> "Fotót küldött"
                                }
                            }
                            Prefs.put(ctx, "lastFrom" to best.optString("from"), "lastText" to txt, "lastTime" to best.optLong("t"), "lastType" to ty)
                            val seen = Prefs.members(ctx).optJSONObject(me)?.optLong("seen", 0L) ?: 0L
                            var unread = 0
                            val k2 = o.keys()
                            while (k2.hasNext()) {
                                val m = o.optJSONObject(k2.next()) ?: continue
                                if (m.optString("from") != me && m.optString("type") != "day" && m.optLong("t") > seen) unread++
                            }
                            Prefs.put(ctx, "unread" to unread)
                        }
                    }
                    // bevásárlólista
                    val (lc, lb) = Net.http("GET", Net.au(ctx, "$b/list.json?shallow=true"))
                    if (lc == 200) Prefs.put(ctx, "wList" to if (lb == "null") 0 else JSONObject(lb).length())
                    // éppen vásárol valaki?
                    val (sc, sb) = Net.http("GET", Net.au(ctx, "$b/shop.json"))
                    if (sc == 200) {
                        val so = if (sb.startsWith("{")) JSONObject(sb) else JSONObject()
                        Prefs.put(ctx, "wShopBy" to so.optString("by"), "wShopUntil" to so.optLong("until", 0L))
                    }
                    // legközelebbi közös nap (60 napon belül)
                    val (dc, db) = Net.http("GET", Net.au(ctx, "$b/days.json"))
                    if (dc == 200) Prefs.put(ctx, "wDays" to if (db.startsWith("{")) db else "")
                    // mai teendők és események
                    val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().time)
                    val items = ArrayList<Pair<String, String>>()
                    val (tc, tb) = Net.http("GET", Net.au(ctx, "$b/tasks.json"))
                    if (tc == 200 && tb != "null") {
                        val o = JSONObject(tb)
                        val keys = o.keys()
                        while (keys.hasNext()) {
                            val t = o.optJSONObject(keys.next()) ?: continue
                            val st = t.optString("status")
                            if (st == "done" || st == "declined") continue
                            val to = t.optString("to")
                            if (to != me && to != "all") continue
                            val due = t.optString("due")
                            if (due.isNotEmpty() && due > today) continue
                            items.add(Pair(t.optString("time").ifEmpty { "99" }, t.optString("title")))
                        }
                    }
                    val (ec, eb) = Net.http("GET", Net.au(ctx, "$b/events.json"))
                    if (ec == 200 && eb != "null") {
                        val o = JSONObject(eb)
                        val keys = o.keys()
                        while (keys.hasNext()) {
                            val e = o.optJSONObject(keys.next()) ?: continue
                            if (e.optString("date") != today) continue
                            val who = e.optString("who")
                            if (who.isNotEmpty() && who != "all" && who != me) continue
                            val tm = e.optString("time")
                            items.add(Pair(tm.ifEmpty { "98" }, (if (tm.isNotEmpty()) "$tm " else "") + e.optString("title")))
                        }
                    }
                    items.sortBy { it.first }
                    Prefs.put(ctx, "wTasks" to if (items.isEmpty()) "" else items.joinToString(" · ") { it.second })
                } catch (e: Exception) {
                }
                render(ctx)
            }
        }

        fun note(ctx: Context, t: String) { Prefs.put(ctx, "wNote" to t, "wNoteT" to System.currentTimeMillis()); render(ctx) }
        fun clearNote(ctx: Context) { Prefs.put(ctx, "wNote" to null); render(ctx) }

        /** Az állat megmozdul (4 képkocka körbe), közben rövid visszajelzés a szöveg helyén. */
        fun animate(ctx: Context, note: String?) {
            Prefs.put(ctx, "wAnimT" to System.currentTimeMillis(), "wNote" to note, "wNoteT" to System.currentTimeMillis())
            render(ctx)
        }
        fun stopAnim(ctx: Context) { Prefs.put(ctx, "wAnimT" to 0L, "wNote" to null); render(ctx) }

        private fun frames(pet: String) = when (pet) {
            "cat" -> intArrayOf(R.drawable.anim_cat0, R.drawable.anim_cat1, R.drawable.anim_cat2, R.drawable.anim_cat3)
            "bunny" -> intArrayOf(R.drawable.anim_bunny0, R.drawable.anim_bunny1, R.drawable.anim_bunny2, R.drawable.anim_bunny3)
            else -> intArrayOf(R.drawable.anim_dog0, R.drawable.anim_dog1, R.drawable.anim_dog2, R.drawable.anim_dog3)
        }

        fun render(ctx: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, CatWidget::class.java))
                if (ids.isNotEmpty()) mgr.updateAppWidget(ids, build(ctx))
            } catch (e: Exception) {
            }
        }

        fun build(ctx: Context): RemoteViews {
                val v = RemoteViews(ctx.packageName, R.layout.catdog_widget)
                val p = Prefs.get(ctx)
                val joined = Prefs.base(ctx) != null
                val from = p.getString("lastFrom", "") ?: ""
                val who = from.ifEmpty { Prefs.partner(ctx) }
                val whoName = Prefs.name(ctx, who)
                val text = p.getString("lastText", "") ?: ""
                val time = p.getLong("lastTime", 0L)
                val unread = p.getInt("unread", 0)
                val now = System.currentTimeMillis()
                val note = if (now - p.getLong("wNoteT", 0L) < 15000) p.getString("wNote", "") ?: "" else ""
                val anim = now - p.getLong("wAnimT", 0L) < 8000
                val love = Love.active(ctx)
                val drawing = if ((p.getString("wDraw", "") ?: "").isNotEmpty()) Drawing.load(ctx) else null
                val pet = if (who.isEmpty()) "cat" else Prefs.pet(ctx, who)
                val moodKey = if (who.isEmpty()) "" else Prefs.mood(ctx, who)
                if (drawing != null) v.setImageViewBitmap(R.id.w_pet, drawing)
                else v.setImageViewResource(R.id.w_pet, Notif.petRes(pet, if (love) "love" else moodKey))
                v.setViewVisibility(R.id.w_pet, if (anim) android.view.View.GONE else android.view.View.VISIBLE)
                v.setViewVisibility(R.id.w_anim, if (anim) android.view.View.VISIBLE else android.view.View.GONE)
                v.removeAllViews(R.id.w_anim)
                if (anim) {
                    val f = frames(pet)
                    val av = RemoteViews(ctx.packageName, R.layout.widget_anim)
                    intArrayOf(R.id.w_a0, R.id.w_a1, R.id.w_a2, R.id.w_a3).forEachIndexed { i, id -> av.setImageViewResource(id, f[i]) }
                    v.addView(R.id.w_anim, av)
                }
                // háttér: az állat színe / áttetsző / átlátszó
                val clear = p.getString("wStyle", "cream") == "clear"
                v.setInt(R.id.w_root, "setBackgroundResource", when (p.getString("wStyle", "cream")) {
                    "semi" -> R.drawable.w_bg_semi
                    "clear" -> R.drawable.w_bg_clear
                    else -> when (pet) { "cat" -> R.drawable.w_bg_cat; "bunny" -> R.drawable.w_bg_bunny; else -> R.drawable.w_bg_dog }
                })
                val ink = if (clear) 0xFFFFFFFF.toInt() else 0xFF16201B.toInt()
                val soft = if (clear) 0xFFFFFFFF.toInt() else when (pet) { "cat" -> 0xFF6B4524.toInt(); "bunny" -> 0xFF3C4A70.toInt(); else -> 0xFF2C5545.toInt() }
                v.setTextColor(R.id.w_msg, ink)
                v.setTextColor(R.id.w_meta, soft)
                v.setTextColor(R.id.w_line, soft)
                val moodName = when (moodKey) { "happy" -> "boldog"; "love" -> "szerelmes"; "tired" -> "fáradt"; "hungry" -> "éhes"; "sad" -> "szomorú"; else -> "" }
                v.setTextViewText(R.id.w_meta, listOf(whoName + (if (moodName.isNotEmpty()) " ($moodName)" else ""), ago(if (love) p.getLong("loveT", 0L) else time)).filter { it.isNotBlank() }.joinToString(", "))
                v.setTextViewText(
                    R.id.w_msg,
                    when {
                        note.isNotEmpty() -> note
                        !joined -> "Nyisd meg az appot, és lépj be"
                        love -> Love.text(Prefs.name(ctx, p.getString("loveFrom", "") ?: ""), p.getString("loveKind", "") ?: "", p.getInt("loveN", 1))
                        text.isNotEmpty() -> text
                        whoName.isNotEmpty() -> "Még nincs üzenet"
                        else -> "Várjuk a párod"
                    }
                )
                // egy sor: vásárlás, mai teendők, közös nap
                val shopBy = p.getString("wShopBy", "") ?: ""
                val shopOn = shopBy.isNotEmpty() && p.getLong("wShopUntil", 0L) > System.currentTimeMillis()
                val tasks = p.getString("wTasks", "") ?: ""
                val lines = ArrayList<String>()
                if (shopOn) lines.add(if (shopBy == Prefs.str(ctx, "me")) "Éppen vásárolsz" else Prefs.name(ctx, shopBy) + " éppen vásárol")
                if (tasks.isNotEmpty()) lines.add("Ma: $tasks")
                nextDay(p.getString("wDays", "") ?: "")?.let { lines.add(it) }
                v.setTextViewText(R.id.w_line, lines.joinToString("\n"))
                v.setViewVisibility(R.id.w_line, if (lines.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE)
                val n = p.getInt("wList", 0)
                v.setTextViewText(R.id.w_listn, n.toString())
                v.setViewVisibility(R.id.w_listn, if (n > 0) android.view.View.VISIBLE else android.view.View.GONE)
                v.setTextViewText(R.id.w_unread, if (unread > 9) "9+" else unread.toString())
                v.setViewVisibility(R.id.w_unread, if (unread > 0) android.view.View.VISIBLE else android.view.View.GONE)

                fun open(tab: String, code: Int): PendingIntent = PendingIntent.getActivity(
                    ctx, code,
                    Intent(ctx, MainActivity::class.java).putExtra("tab", tab).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                fun act(a: String, code: Int): PendingIntent = PendingIntent.getBroadcast(
                    ctx, code, Intent(ctx, WidgetAction::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                v.setOnClickPendingIntent(R.id.w_buzz, act(WidgetAction.ACTION_BUZZ, 7))
                v.setOnClickPendingIntent(R.id.w_heart, act(WidgetAction.ACTION_HEART, 8))
                // rajznál a képre koppintva a chat nyílik, egyébként simogatás
                v.setOnClickPendingIntent(R.id.w_petbox, if (drawing != null) open("chat", 12) else act(WidgetAction.ACTION_PET, 10))
                v.setOnClickPendingIntent(R.id.w_root, open("chat", 12))
                v.setOnClickPendingIntent(R.id.w_line, open("cal", 13))
                v.setOnClickPendingIntent(R.id.w_list, open("cart", 14))
                return v
        }
    }
}
