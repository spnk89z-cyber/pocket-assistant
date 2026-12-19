package com.pocket.assistant

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Things the assistant keeps on this phone: memory facts, reminders, briefing time, voice setting. */
object Store {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pocket", Context.MODE_PRIVATE)
    private fun arr(ctx: Context, key: String): JSONArray =
        try { JSONArray(p(ctx).getString(key, "[]")) } catch (e: Exception) { JSONArray() }
    private fun put(ctx: Context, key: String, a: JSONArray) { p(ctx).edit().putString(key, a.toString()).apply() }

    // Memory
    fun memory(ctx: Context): JSONArray = arr(ctx, "memory")
    fun addMemory(ctx: Context, fact: String) {
        val f = fact.trim().take(300)
        if (f.isEmpty()) return
        val a = memory(ctx)
        for (i in 0 until a.length()) if (a.optString(i).equals(f, ignoreCase = true)) return
        a.put(f)
        while (a.length() > 60) a.remove(0)
        put(ctx, "memory", a)
    }
    fun forget(ctx: Context, text: String): Int {
        val a = memory(ctx); val out = JSONArray(); var removed = 0
        for (i in 0 until a.length()) {
            val s = a.optString(i)
            if (text.isNotBlank() && s.contains(text.trim(), ignoreCase = true)) removed++ else out.put(s)
        }
        put(ctx, "memory", out)
        return removed
    }
    fun clearMemory(ctx: Context) = put(ctx, "memory", JSONArray())
    fun removeMemoryAt(ctx: Context, index: Int) {
        val a = memory(ctx); val out = JSONArray()
        for (i in 0 until a.length()) if (i != index) out.put(a.optString(i))
        put(ctx, "memory", out)
    }

    // Reminders: {id, at (millis), text}
    fun reminders(ctx: Context): JSONArray = arr(ctx, "reminders")
    fun addReminder(ctx: Context, at: Long, text: String): Int {
        val id = (System.currentTimeMillis() % 900_000).toInt() + 1000
        val a = reminders(ctx)
        a.put(JSONObject().put("id", id).put("at", at).put("text", text))
        put(ctx, "reminders", a)
        return id
    }
    fun removeReminder(ctx: Context, id: Int): Boolean {
        val a = reminders(ctx); val out = JSONArray(); var found = false
        for (i in 0 until a.length()) {
            val r = a.getJSONObject(i)
            if (r.optInt("id") == id) found = true else out.put(r)
        }
        put(ctx, "reminders", out)
        return found
    }

    // Daily briefing
    fun briefingOn(ctx: Context) = p(ctx).getBoolean("brief_on", false)
    fun briefingHour(ctx: Context) = p(ctx).getInt("brief_h", 7)
    fun briefingMinute(ctx: Context) = p(ctx).getInt("brief_m", 30)
    fun setBriefing(ctx: Context, on: Boolean, h: Int, m: Int) {
        p(ctx).edit().putBoolean("brief_on", on).putInt("brief_h", h.coerceIn(0, 23)).putInt("brief_m", m.coerceIn(0, 59)).apply()
    }

    // Read replies aloud
    fun speak(ctx: Context) = p(ctx).getBoolean("speak", false)
    fun setSpeak(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("speak", on).apply() }

    // First-launch permission request
    fun askedPermissions(ctx: Context) = p(ctx).getBoolean("asked_perms", false)
    fun setAskedPermissions(ctx: Context) { p(ctx).edit().putBoolean("asked_perms", true).apply() }

    /** Short text about memory and reminders, added to every request so the AI knows them. */
    fun context(ctx: Context): String {
        val fmt = SimpleDateFormat("EEE d MMM, h:mm a", Locale.ENGLISH)
        val sb = StringBuilder()
        val mem = memory(ctx)
        sb.append("Things the user asked you to remember:")
        if (mem.length() == 0) sb.append(" (none)")
        for (i in 0 until mem.length()) sb.append("\n- ").append(mem.optString(i))
        val rem = reminders(ctx)
        sb.append("\n\nPending reminders:")
        if (rem.length() == 0) sb.append(" (none)")
        for (i in 0 until rem.length()) {
            val r = rem.getJSONObject(i)
            sb.append("\n- id ${r.optInt("id")}: ${fmt.format(Date(r.optLong("at")))} - ${r.optString("text")}")
        }
        sb.append("\n\nDaily briefing: ")
        sb.append(if (briefingOn(ctx)) "ON at %d:%02d".format(briefingHour(ctx), briefingMinute(ctx)) else "OFF")
        return sb.toString()
    }
}

object Notify {
    private const val CHANNEL = "pocket"

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders and briefings", NotificationManager.IMPORTANCE_HIGH))
        }
    }

    fun show(ctx: Context, id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(id, n)
    }
}

object Scheduler {
    private const val BRIEFING_ID = 999_999

    private fun setAlarm(ctx: Context, at: Long, pi: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun reminderIntent(ctx: Context, id: Int, text: String, flags: Int): PendingIntent? {
        val i = Intent(ctx, ReminderReceiver::class.java).putExtra("id", id).putExtra("text", text)
        return PendingIntent.getBroadcast(ctx, id, i, PendingIntent.FLAG_IMMUTABLE or flags)
    }

    fun scheduleReminder(ctx: Context, id: Int, at: Long, text: String) {
        reminderIntent(ctx, id, text, PendingIntent.FLAG_UPDATE_CURRENT)?.let { setAlarm(ctx, at, it) }
    }

    fun cancelReminder(ctx: Context, id: Int) {
        reminderIntent(ctx, id, "", PendingIntent.FLAG_NO_CREATE)?.let {
            ctx.getSystemService(AlarmManager::class.java).cancel(it); it.cancel()
        }
    }

    fun scheduleBriefing(ctx: Context) {
        val i = Intent(ctx, BriefingReceiver::class.java)
        val pi = PendingIntent.getBroadcast(ctx, BRIEFING_ID, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.cancel(pi)
        if (!Store.briefingOn(ctx)) return
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, Store.briefingHour(ctx))
            set(Calendar.MINUTE, Store.briefingMinute(ctx))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 5_000) add(Calendar.DAY_OF_YEAR, 1)
        }
        setAlarm(ctx, c.timeInMillis, pi)
    }

    /** After a restart (or app launch), put every alarm back. */
    fun restoreAll(ctx: Context) {
        val now = System.currentTimeMillis()
        val rem = Store.reminders(ctx)
        for (k in 0 until rem.length()) {
            val r = rem.getJSONObject(k)
            val at = r.optLong("at"); val id = r.optInt("id"); val text = r.optString("text")
            if (at > now) scheduleReminder(ctx, id, at, text)
            else { Notify.show(ctx, id, "⏰ Missed reminder", text); Store.removeReminder(ctx, id) }
        }
        scheduleBriefing(ctx)
    }

    const val ID_BRIEFING = BRIEFING_ID
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getIntExtra("id", 0)
        val text = intent.getStringExtra("text") ?: "Reminder"
        Notify.show(ctx, id, "⏰ Reminder", text)
        Store.removeReminder(ctx, id)
    }
}

class BriefingReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pending = goAsync()
        val app = ctx.applicationContext
        thread {
            val today = SimpleDateFormat("EEEE d MMMM", Locale.ENGLISH).format(Date())
            val text = try {
                val prompt = "Today is $today.\n\n${Store.context(app)}\n\nWrite my morning briefing."
                Gemini.generate(app, BRIEF_SYSTEM, JSONArray().put(Gemini.turn("user", prompt)), false, timeoutMs = 8_000)
            } catch (e: Exception) {
                val rem = Store.reminders(app)
                if (rem.length() == 0) "Good morning! No reminders today. Open Pocket Assistant to plan your day."
                else "Good morning! You have ${rem.length()} reminder(s) coming up. Open Pocket Assistant to see them."
            }
            Notify.show(app, Scheduler.ID_BRIEFING, "☀ Your briefing for $today", text)
            Scheduler.scheduleBriefing(app)
            pending.finish()
        }
    }

    companion object {
        const val BRIEF_SYSTEM = "You are Pocket Assistant. Write a warm, short morning briefing (under 90 words) as plain text with no markdown: a greeting, today's reminders with times, anything relevant from what the user asked you to remember, and one practical tip or encouraging line. Do not invent events."
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) Scheduler.restoreAll(ctx)
    }
}
