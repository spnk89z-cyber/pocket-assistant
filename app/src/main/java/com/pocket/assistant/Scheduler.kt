package com.pocket.assistant

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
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
    fun addReminder(ctx: Context, at: Long, text: String, repeat: String = ""): Int {
        val id = (System.currentTimeMillis() % 900_000).toInt() + 1000 + (0..99).random()
        val a = reminders(ctx)
        a.put(JSONObject().put("id", id).put("at", at).put("text", text).put("repeat", repeat))
        put(ctx, "reminders", a)
        return id
    }
    fun reminder(ctx: Context, id: Int): JSONObject? {
        val a = reminders(ctx)
        for (i in 0 until a.length()) if (a.getJSONObject(i).optInt("id") == id) return a.getJSONObject(i)
        return null
    }
    fun updateReminderTime(ctx: Context, id: Int, at: Long) {
        val a = reminders(ctx)
        for (i in 0 until a.length()) if (a.getJSONObject(i).optInt("id") == id) a.getJSONObject(i).put("at", at)
        put(ctx, "reminders", a)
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
            r.optString("repeat").takeIf { it.isNotBlank() }?.let { sb.append(" (repeats $it)") }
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

    fun show(ctx: Context, id: Int, title: String, text: String, actions: List<Notification.Action> = emptyList()) {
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
            .apply { actions.forEach { addAction(it) } }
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

    /** Next time a repeating reminder should ring, or null if it doesn't repeat. */
    fun nextTime(at: Long, repeat: String): Long? {
        val c = Calendar.getInstance().apply { timeInMillis = at }
        val now = System.currentTimeMillis()
        when (repeat) {
            "daily" -> do c.add(Calendar.DAY_OF_YEAR, 1) while (c.timeInMillis <= now)
            "weekly" -> do c.add(Calendar.DAY_OF_YEAR, 7) while (c.timeInMillis <= now)
            "monthly" -> do c.add(Calendar.MONTH, 1) while (c.timeInMillis <= now)
            "weekdays" -> do {
                c.add(Calendar.DAY_OF_YEAR, 1)
            } while (c.timeInMillis <= now || c.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY)
            else -> return null
        }
        return c.timeInMillis
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getIntExtra("id", 0)
        val text = intent.getStringExtra("text") ?: "Reminder"
        val r = Store.reminder(ctx, id)
        val repeat = r?.optString("repeat") ?: ""
        Notify.show(ctx, id, "⏰ Reminder", text, listOf(
            action(ctx, id, text, "snooze", "Snooze 10 min"),
            action(ctx, id, text, "done", "Done ✓")
        ))
        val next = Scheduler.nextTime(r?.optLong("at") ?: System.currentTimeMillis(), repeat)
        if (next != null) {
            Store.updateReminderTime(ctx, id, next)
            Scheduler.scheduleReminder(ctx, id, next, text)
        } else Store.removeReminder(ctx, id)
    }

    private fun action(ctx: Context, id: Int, text: String, what: String, label: String): Notification.Action {
        val i = Intent(ctx, ReminderActionReceiver::class.java).setAction(what).putExtra("id", id).putExtra("text", text)
        val pi = PendingIntent.getBroadcast(ctx, id * 10 + (if (what == "snooze") 1 else 2), i,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(ctx, android.R.drawable.ic_popup_reminder), label, pi).build()
    }
}

/** Snooze or Done, tapped on a reminder notification. */
class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getIntExtra("id", 0)
        val text = intent.getStringExtra("text") ?: "Reminder"
        ctx.getSystemService(NotificationManager::class.java).cancel(id)
        if (intent.action == "snooze") {
            val newId = Store.addReminder(ctx, System.currentTimeMillis() + 10 * 60_000, text)
            Scheduler.scheduleReminder(ctx, newId, System.currentTimeMillis() + 10 * 60_000, text)
        }
    }
}

class BriefingReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val js = ctx.getSystemService(JobScheduler::class.java)
        js.schedule(
            JobInfo.Builder(4242, ComponentName(ctx, BriefingJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setOverrideDeadline(15 * 60_000L)
                .build()
        )
        Scheduler.scheduleBriefing(ctx)
    }
}

/** Builds the morning briefing: weather, calendar, lists, reminders, spending and news. */
class BriefingJob : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        val app = applicationContext
        thread {
            val today = SimpleDateFormat("EEEE d MMMM", Locale.ENGLISH).format(Date())
            val text = try { build(app, today) } catch (e: Exception) {
                "Good morning! Open Pocket Assistant to plan your day."
            }
            Notify.show(app, Scheduler.ID_BRIEFING, "☀ Your briefing for $today", text)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters?) = false

    private fun build(ctx: Context, today: String): String {
        val city = Loc.refreshCity(ctx)
        val loc = Loc.last(ctx)
        val weather = try {
            if (loc != null) Web.weatherAt(loc.latitude, loc.longitude, city.ifBlank { "your location" })
            else if (city.isNotBlank()) Web.lookup("weather", city) else ""
        } catch (e: Exception) { "" }
        val (s, e) = Cal.dayRange(0)
        val events = if (Cal.canRead(ctx)) Cal.describe(Cal.events(ctx, s, e)) else "(calendar not connected)"
        val news = try { Web.lookup("news", "India top news today").lines().take(6).joinToString("\n") } catch (ex: Exception) { "" }
        val prompt = "Today is $today.\n\nWEATHER:\n$weather\n\nTODAY'S CALENDAR:\n$events\n\n" +
            "${Store.context(ctx)}\n\n${Data.context(ctx)}\n\nNEWS:\n$news\n\nWrite my morning briefing."
        return try {
            Gemini.generate(ctx, BRIEF_SYSTEM, JSONArray().put(Gemini.turn("user", prompt)), false, timeoutMs = 40_000)
        } catch (ex: Exception) {
            "Good morning! Today: ${events.lines().size} calendar item(s). Open Pocket Assistant for details."
        }
    }

    companion object {
        const val BRIEF_SYSTEM = "You are Pocket Assistant. Write a warm, scannable morning briefing as plain text (no markdown symbols), under 120 words: greeting; weather in one line (temperature, rain chance, umbrella advice); today's calendar events with times; reminders and top pending to-dos; spending vs budget if set; 2-3 headline news items in a few words each; one encouraging line. Skip any section with no data. Never invent events."
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) { Scheduler.restoreAll(ctx); Habits.scheduleAll(ctx) }
    }
}
