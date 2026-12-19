package com.pocket.assistant

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Habits to build or to quit, with flexible days, daily targets (e.g. 8 glasses of water),
 * several reminders each, streaks and a history that survives reinstalls via Backup.
 */
object Habits {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pocket_habits", Context.MODE_PRIVATE)
    private val key = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    fun dayKey(c: Calendar = Calendar.getInstance()): String = key.format(c.time)

    // habit: {id, name, emoji, kind (build|quit), target, days:[1..7] (Calendar.DAY_OF_WEEK; empty = every day), remind:["08:00"], created}
    fun all(ctx: Context): List<JSONObject> = try {
        val a = JSONArray(p(ctx).getString("habits", "[]")); (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    } catch (e: Exception) { emptyList() }
    private fun saveAll(ctx: Context, l: List<JSONObject>) = p(ctx).edit().putString("habits", JSONArray().also { a -> l.forEach { a.put(it) } }.toString()).apply()

    fun find(ctx: Context, name: String): JSONObject? {
        val q = name.trim().lowercase()
        return all(ctx).find { it.optString("name").lowercase() == q } ?: all(ctx).find { it.optString("name").lowercase().contains(q) || q.contains(it.optString("name").lowercase()) }
    }

    fun add(ctx: Context, name: String, emoji: String, kind: String, target: Int, days: List<Int>, remind: List<String>) {
        val l = all(ctx).filter { !it.optString("name").equals(name.trim(), true) }.toMutableList()
        val h = JSONObject().put("id", Data.newId()).put("name", name.trim()).put("emoji", emoji.ifBlank { if (kind == "quit") "🚫" else "✅" })
            .put("kind", if (kind == "quit") "quit" else "build").put("target", target.coerceAtLeast(1))
            .put("days", JSONArray(days.filter { it in 1..7 })).put("remind", JSONArray(remind.filter { Regex("^\\d{1,2}:\\d{2}$").matches(it) }))
            .put("created", System.currentTimeMillis())
        l.add(h); saveAll(ctx, l)
        scheduleAll(ctx)
    }

    fun remove(ctx: Context, id: Long) {
        cancelReminders(ctx, all(ctx).find { it.optLong("id") == id })
        saveAll(ctx, all(ctx).filter { it.optLong("id") != id })
        p(ctx).edit().remove("log_$id").apply()
    }

    private fun log(ctx: Context, id: Long): JSONObject = try { JSONObject(p(ctx).getString("log_$id", "{}")) } catch (e: Exception) { JSONObject() }
    fun count(ctx: Context, id: Long, day: String = dayKey()): Int = log(ctx, id).optInt(day)

    /** Adds to today's count (or a slip, for quit habits). Returns the new count. */
    fun mark(ctx: Context, id: Long, delta: Int = 1, day: String = dayKey()): Int {
        val l = log(ctx, id)
        val v = (l.optInt(day) + delta).coerceAtLeast(0)
        if (v == 0) l.remove(day) else l.put(day, v)
        p(ctx).edit().putString("log_$id", l.toString()).apply()
        return v
    }

    fun scheduled(h: JSONObject, c: Calendar): Boolean {
        val d = h.optJSONArray("days") ?: return true
        if (d.length() == 0) return true
        val dow = c.get(Calendar.DAY_OF_WEEK)
        return (0 until d.length()).any { d.optInt(it) == dow }
    }

    fun doneOn(ctx: Context, h: JSONObject, c: Calendar): Boolean = count(ctx, h.optLong("id"), dayKey(c)) >= h.optInt("target", 1)

    /** Current streak: scheduled days in a row met (build) or days since the last slip (quit). */
    fun streak(ctx: Context, h: JSONObject): Int {
        val c = Calendar.getInstance()
        val created = h.optLong("created")
        if (h.optString("kind") == "quit") {
            var n = 0
            while (n < 3650) {
                if (count(ctx, h.optLong("id"), dayKey(c)) > 0) break
                if (c.timeInMillis < created - 86_400_000L) break
                n++; c.add(Calendar.DAY_OF_YEAR, -1)
            }
            return (n - 1).coerceAtLeast(0)
        }
        var n = 0
        if (!doneOn(ctx, h, c)) c.add(Calendar.DAY_OF_YEAR, -1)   // today isn't over yet
        var guard = 0
        while (guard++ < 3650 && c.timeInMillis >= created - 86_400_000L) {
            if (scheduled(h, c)) { if (doneOn(ctx, h, c)) n++ else break }
            c.add(Calendar.DAY_OF_YEAR, -1)
        }
        return n
    }

    fun longest(ctx: Context, h: JSONObject): Int {
        if (h.optString("kind") == "quit") return streak(ctx, h).coerceAtLeast(p(ctx).getInt("best_${h.optLong("id")}", 0))
        val c = Calendar.getInstance().apply { timeInMillis = h.optLong("created") }
        val end = Calendar.getInstance()
        var best = 0; var run = 0
        while (!c.after(end)) {
            if (scheduled(h, c)) { if (doneOn(ctx, h, c)) { run++; best = maxOf(best, run) } else if (dayKey(c) != dayKey(end)) run = 0 }
            c.add(Calendar.DAY_OF_YEAR, 1)
        }
        return best
    }

    /** Last [days] days as booleans (true = met / no slip), oldest first, for the heat map. */
    fun history(ctx: Context, h: JSONObject, days: Int = 35): List<Boolean?> {
        val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -(days - 1)) }
        val out = ArrayList<Boolean?>()
        repeat(days) {
            out.add(when {
                c.timeInMillis < h.optLong("created") - 86_400_000L -> null
                !scheduled(h, c) -> null
                h.optString("kind") == "quit" -> count(ctx, h.optLong("id"), dayKey(c)) == 0
                else -> doneOn(ctx, h, c)
            })
            c.add(Calendar.DAY_OF_YEAR, 1)
        }
        return out
    }

    fun context(ctx: Context): String {
        val hs = all(ctx)
        if (hs.isEmpty()) return ""
        val today = Calendar.getInstance()
        return "Habits today: " + hs.joinToString { h ->
            val id = h.optLong("id")
            if (h.optString("kind") == "quit") "${h.optString("name")} (quit, ${streak(ctx, h)} days clean)"
            else "${h.optString("name")} ${count(ctx, id)}/${h.optInt("target", 1)}" + (if (!scheduled(h, today)) " (rest day)" else "") + ", streak ${streak(ctx, h)}"
        }
    }

    // ---------------- Reminders with a "Done" button

    private fun reqCode(id: Long, i: Int) = ((id % 50_000).toInt() * 8 + i) + 100_000

    fun scheduleAll(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        for (h in all(ctx)) {
            val r = h.optJSONArray("remind") ?: continue
            for (i in 0 until minOf(r.length(), 6)) {
                val (hh, mm) = r.optString(i).split(":").map { it.toIntOrNull() ?: 0 }.let { (it.getOrElse(0) { 8 }) to (it.getOrElse(1) { 0 }) }
                val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, hh); set(Calendar.MINUTE, mm); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
                if (c.timeInMillis <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_YEAR, 1)
                val intent = Intent(ctx, HabitReceiver::class.java).setAction("remind").putExtra("id", h.optLong("id")).putExtra("slot", i)
                val pi = PendingIntent.getBroadcast(ctx, reqCode(h.optLong("id"), i), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.timeInMillis, pi)
                else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.timeInMillis, pi)
            }
        }
    }

    private fun cancelReminders(ctx: Context, h: JSONObject?) {
        h ?: return
        val am = ctx.getSystemService(AlarmManager::class.java)
        for (i in 0 until 6) {
            val intent = Intent(ctx, HabitReceiver::class.java).setAction("remind")
            PendingIntent.getBroadcast(ctx, reqCode(h.optLong("id"), i), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)?.let { am.cancel(it) }
        }
    }

    fun notifId(id: Long) = (id % 50_000).toInt() + 300_000
}

class HabitReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getLongExtra("id", 0L)
        val h = Habits.all(ctx).find { it.optLong("id") == id } ?: return
        when (intent.action) {
            "done" -> {
                val n = Habits.mark(ctx, id, 1)
                ctx.getSystemService(NotificationManager::class.java).cancel(Habits.notifId(id))
                if (n >= h.optInt("target", 1)) Notify.show(ctx, Habits.notifId(id), "🔥 ${h.optString("name")} done", "Streak: ${Habits.streak(ctx, h)} day(s). Nice!")
            }
            else -> {
                Habits.scheduleAll(ctx)   // book tomorrow's reminder
                val today = Calendar.getInstance()
                if (!Habits.scheduled(h, today)) return
                if (h.optString("kind") == "build" && Habits.doneOn(ctx, h, today)) return
                val done = PendingIntent.getBroadcast(ctx, Habits.notifId(id),
                    Intent(ctx, HabitReceiver::class.java).setAction("done").putExtra("id", id),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val target = h.optInt("target", 1)
                val progress = if (target > 1) " (${Habits.count(ctx, id)}/$target today)" else ""
                val title = if (h.optString("kind") == "quit") "${h.optString("emoji")} Stay strong: ${h.optString("name")}" else "${h.optString("emoji")} Time for: ${h.optString("name")}$progress"
                val body = "Current streak: ${Habits.streak(ctx, h)} day(s)"
                val actions = if (h.optString("kind") == "quit") emptyList() else listOf(
                    Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(ctx, android.R.drawable.checkbox_on_background),
                        if (target > 1) "+1 done" else "Done ✓", done).build())
                Notify.show(ctx, Habits.notifId(id), title, body, actions)
            }
        }
    }
}

/** Backup and restore of everything the app stores (except your API key). */
object Backup {
    private val FILES = listOf("pocket", "pocket_data", "pocket_money", "pocket_habits", "pocket_smart")

    fun export(ctx: Context): String {
        val root = JSONObject().put("app", "Pocket Assistant").put("version", BuildConfig.VERSION_CODE)
            .put("created", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()))
        val files = JSONObject()
        for (f in FILES) {
            val o = JSONObject()
            for ((k, v) in ctx.getSharedPreferences(f, Context.MODE_PRIVATE).all) {
                if (f == "pocket" && k == "key") continue
                val typed = JSONObject()
                when (v) {
                    is String -> typed.put("s", v)
                    is Boolean -> typed.put("b", v)
                    is Int -> typed.put("i", v)
                    is Long -> typed.put("l", v)
                    is Float -> typed.put("f", v.toDouble())
                    else -> continue
                }
                o.put(k, typed)
            }
            files.put(f, o)
        }
        return root.put("files", files).toString()
    }

    /** Restores a backup. Returns how many settings were restored. */
    fun restore(ctx: Context, json: String): Int {
        val files = JSONObject(json).getJSONObject("files")
        var n = 0
        for (f in FILES) {
            val o = files.optJSONObject(f) ?: continue
            val e = ctx.getSharedPreferences(f, Context.MODE_PRIVATE).edit()
            for (k in o.keys()) {
                val t = o.getJSONObject(k)
                when {
                    t.has("s") -> e.putString(k, t.getString("s"))
                    t.has("b") -> e.putBoolean(k, t.getBoolean("b"))
                    t.has("i") -> e.putInt(k, t.getInt("i"))
                    t.has("l") -> e.putLong(k, t.getLong("l"))
                    t.has("f") -> e.putFloat(k, t.getDouble("f").toFloat())
                }
                n++
            }
            e.commit()
        }
        return n
    }

    fun expensesCsv(ctx: Context): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val sb = StringBuilder("date,amount,merchant,category,note\n")
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        Data.expenses(ctx).forEach { sb.append("${fmt.format(Date(it.optLong("date")))},${it.optDouble("amount")},${q(it.optString("merchant"))},${q(it.optString("category"))},${q(it.optString("note"))}\n") }
        return sb.toString()
    }
}
