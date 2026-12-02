package com.tpj.catdog

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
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
        Prefs.put(this, "token" to token)
        Net.saveToken(this, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val d = message.data
        val sp = d["sp"] ?: ""
        if (sp.isNotEmpty() && sp != Prefs.str(this, "sp")) return
        val type = d["type"] ?: "msg"
        val title = d["title"] ?: "CatDog"
        val body = d["body"] ?: ""
        val from = d["from"] ?: ""
        if (type == "msg" || type == "buzz") {
            Prefs.put(
                this,
                "lastFrom" to from,
                "lastText" to (if (type == "buzz") "Megrezgetett! 📳" else body),
                "lastTime" to System.currentTimeMillis(),
                "lastType" to type,
                "unread" to (Prefs.get(this).getInt("unread", 0) + 1)
            )
        }
        Notif.show(this, type, title, body)
        if (type == "buzz") Notif.vibrate(this, Notif.BUZZ)
        CatWidget.refresh(this)
    }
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
        }

        fun cancel(ctx: Context, id: String) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val p = pi(ctx, id, null, null, PendingIntent.FLAG_NO_CREATE) ?: return
            am.cancel(p)
            p.cancel()
        }
    }
}

/** A widget gombjai (megrezgetés az app megnyitása nélkül). */
class WidgetAction : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != ACTION_BUZZ) return
        val pending = goAsync()
        Prefs.put(ctx, "wNote" to "Rezgetés küldése…")
        CatWidget.render(ctx)
        thread {
            try {
                val ok = Net.postChat(ctx, "buzz", null)
                val me = Prefs.str(ctx, "me")
                val myName = Prefs.name(ctx, me).ifEmpty { "Valaki" }
                Push.send(
                    ctx, Prefs.otherTokens(ctx),
                    JSONObject().put("type", "buzz").put("title", "$myName megrezgetett!").put("body", "Koppints a válaszhoz")
                        .put("from", me).put("fromName", myName).put("sp", Prefs.str(ctx, "sp"))
                )
                Notif.vibrate(ctx, longArrayOf(0, 60, 80, 60))
                Prefs.put(ctx, "wNote" to if (ok) "Megrezgetted! ✓" else "Nem sikerült – nincs net?")
                CatWidget.render(ctx)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_BUZZ = "com.tpj.catdog.BUZZ"
    }
}

/** Kezdőképernyő-widget: a társ kedvence, utolsó üzenete, gombok, mai teendők, lista. */
class CatWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        render(ctx)
        refresh(ctx)
    }

    companion object {
        private fun petRes(p: String) = when (p) {
            "cat" -> R.drawable.pet_cat
            "bunny" -> R.drawable.pet_bunny
            else -> R.drawable.pet_dog
        }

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

        /** Friss adatok letöltése az adatbázisból, majd újrarajzolás. */
        fun refresh(ctx: Context) {
            val b = Prefs.base(ctx) ?: run { render(ctx); return }
            thread {
                try {
                    val me = Prefs.str(ctx, "me")
                    val (mc, mb) = Net.http("GET", "$b/members.json")
                    if (mc == 200 && mb != "null") Prefs.put(ctx, "members" to mb)
                    // utolsó üzenet a többiektől
                    val (cc, cb) = Net.http("GET", "$b/chat.json?orderBy=%22%24key%22&limitToLast=40")
                    if (cc == 200 && cb != "null") {
                        val o = JSONObject(cb)
                        var best: JSONObject? = null
                        val keys = o.keys()
                        while (keys.hasNext()) {
                            val m = o.optJSONObject(keys.next()) ?: continue
                            if (m.optString("from") == me) continue
                            val ty = m.optString("type")
                            if (ty != "msg" && ty != "buzz" && ty != "task") continue
                            if (best == null || m.optLong("t") > best.optLong("t")) best = m
                        }
                        if (best != null) {
                            val ty = best.optString("type")
                            val txt = when (ty) {
                                "buzz" -> "Megrezgetett! 📳"
                                "task" -> "Feladatot kért: " + best.optString("text")
                                else -> if (best.has("img") && best.optString("text").isEmpty()) "📷 Fotót küldött" else best.optString("text")
                            }
                            Prefs.put(ctx, "lastFrom" to best.optString("from"), "lastText" to txt, "lastTime" to best.optLong("t"), "lastType" to ty)
                            val seen = Prefs.members(ctx).optJSONObject(me)?.optLong("seen", 0L) ?: 0L
                            var unread = 0
                            val k2 = o.keys()
                            while (k2.hasNext()) {
                                val m = o.optJSONObject(k2.next()) ?: continue
                                if (m.optString("from") != me && m.optLong("t") > seen) unread++
                            }
                            Prefs.put(ctx, "unread" to unread)
                        }
                    }
                    // bevásárlólista
                    val (lc, lb) = Net.http("GET", "$b/list.json?shallow=true")
                    if (lc == 200) Prefs.put(ctx, "wList" to if (lb == "null") 0 else JSONObject(lb).length())
                    // mai teendők és események
                    val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().time)
                    val items = ArrayList<Pair<String, String>>()
                    val (tc, tb) = Net.http("GET", "$b/tasks.json")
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
                    val (ec, eb) = Net.http("GET", "$b/events.json")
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

        fun render(ctx: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, CatWidget::class.java))
                if (ids.isEmpty()) return
                val v = RemoteViews(ctx.packageName, R.layout.catdog_widget)
                val p = Prefs.get(ctx)
                val joined = Prefs.base(ctx) != null
                val from = p.getString("lastFrom", "") ?: ""
                val who = from.ifEmpty { Prefs.partner(ctx) }
                val whoName = Prefs.name(ctx, who)
                val text = p.getString("lastText", "") ?: ""
                val lastType = p.getString("lastType", "") ?: ""
                val time = p.getLong("lastTime", 0L)
                val unread = p.getInt("unread", 0)
                val note = p.getString("wNote", "") ?: ""
                v.setImageViewResource(R.id.w_pet, petRes(if (who.isEmpty()) "cat" else Prefs.pet(ctx, who)))
                v.setTextViewText(R.id.w_meta, listOf(whoName, ago(time)).filter { it.isNotEmpty() }.joinToString(" · "))
                v.setTextViewText(
                    R.id.w_msg,
                    when {
                        !joined -> "Nyisd meg az appot a beállításhoz"
                        text.isNotEmpty() -> text
                        whoName.isNotEmpty() -> "Még nincs üzenet. Írj neki!"
                        else -> "Hívd meg a másikat az appban"
                    }
                )
                val mood = when {
                    note.isNotEmpty() -> note
                    lastType == "buzz" && System.currentTimeMillis() - time < 3600000 -> "Izgatottan ugrál!"
                    unread > 0 -> "$unread új üzenet"
                    time > 0 && System.currentTimeMillis() - time > 12 * 3600000 -> "Szundikál… írj neki!"
                    else -> ""
                }
                v.setTextViewText(R.id.w_mood, mood)
                val tasks = p.getString("wTasks", "") ?: ""
                v.setTextViewText(R.id.w_tasks, if (tasks.isEmpty()) "📅 Ma nincs teendőd" else "📅 Ma: $tasks")
                val n = p.getInt("wList", 0)
                v.setTextViewText(R.id.w_listn, if (n > 0) "$n tétel" else "üres")

                fun open(tab: String, code: Int): PendingIntent = PendingIntent.getActivity(
                    ctx, code,
                    Intent(ctx, MainActivity::class.java).putExtra("tab", tab).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                val buzzPi = PendingIntent.getBroadcast(
                    ctx, 7, Intent(ctx, WidgetAction::class.java).setAction(WidgetAction.ACTION_BUZZ),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                v.setOnClickPendingIntent(R.id.w_buzz, buzzPi)
                v.setOnClickPendingIntent(R.id.w_reply, open("chat", 11))
                v.setOnClickPendingIntent(R.id.w_main, open("chat", 12))
                v.setOnClickPendingIntent(R.id.w_tasks, open("cal", 13))
                v.setOnClickPendingIntent(R.id.w_list, open("cart", 14))
                mgr.updateAppWidget(ids, v)
                if (note.isNotEmpty()) {
                    // a visszajelzés pár másodperc múlva eltűnik
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        Prefs.put(ctx, "wNote" to null)
                        render(ctx)
                    }, 4000)
                }
            } catch (e: Exception) {
            }
        }
    }
}
