package com.pocket.assistant

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** On/off switches for the smart features (all on by default). */
object Smart {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pocket_smart", Context.MODE_PRIVATE)
    fun on(ctx: Context, key: String) = p(ctx).getBoolean(key, true)
    fun set(ctx: Context, key: String, v: Boolean) { p(ctx).edit().putBoolean(key, v).apply() }
    const val EVENT_ALERTS = "event_alerts"
    const val BIRTHDAYS = "birthdays"
    const val AUTO_MEMORY = "auto_memory"
    const val UPDATES = "updates"

    internal fun prefs(ctx: Context) = p(ctx)
}

// ---------------------------------------------------------------- Usage meter

/** Counts Gemini requests on this phone, so you can see how much of the free tier you use. */
object Usage {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pocket_usage", Context.MODE_PRIVATE)
    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun record(ctx: Context, model: String) {
        val d = today()
        val pr = p(ctx)
        val day = if (pr.getString("day", "") == d) pr.getInt("count", 0) else 0
        val models = try { if (pr.getString("day", "") == d) JSONObject(pr.getString("models", "{}") ?: "{}") else JSONObject() } catch (e: Exception) { JSONObject() }
        models.put(model, models.optInt(model) + 1)
        pr.edit().putString("day", d).putInt("count", day + 1).putString("models", models.toString())
            .putInt("total", pr.getInt("total", 0) + 1).apply()
    }

    fun limitHit(ctx: Context) { p(ctx).edit().putLong("limit_at", System.currentTimeMillis()).apply() }

    fun todayCount(ctx: Context): Int = if (p(ctx).getString("day", "") == today()) p(ctx).getInt("count", 0) else 0
    fun todayByModel(ctx: Context): List<Pair<String, Int>> = try {
        if (p(ctx).getString("day", "") != today()) emptyList() else {
            val o = JSONObject(p(ctx).getString("models", "{}") ?: "{}")
            o.keys().asSequence().map { it to o.optInt(it) }.sortedByDescending { it.second }.toList()
        }
    } catch (e: Exception) { emptyList() }
    fun total(ctx: Context): Int = p(ctx).getInt("total", 0)
    /** When the free limit was last reached today, or null. */
    fun limitToday(ctx: Context): Long? {
        val t = p(ctx).getLong("limit_at", 0L)
        return if (t > 0 && SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(t)) == today()) t else null
    }
}

// ---------------------------------------------------------------- Birthdays and anniversaries

object Birthdays {
    class Person(val name: String, val kind: String, val month: Int, val day: Int, val year: Int?, val daysAway: Int, val nextYear: Int)

    fun canRead(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Birthdays and anniversaries saved in contacts, coming up within [days] days (0 = today). */
    fun upcoming(ctx: Context, days: Int = 30): List<Person> {
        if (!canRead(ctx)) return emptyList()
        val out = ArrayList<Person>()
        try {
            val cols = arrayOf(
                ContactsContract.Data.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Event.START_DATE,
                ContactsContract.CommonDataKinds.Event.TYPE
            )
            val where = "${ContactsContract.Data.MIMETYPE} = ?"
            ctx.contentResolver.query(ContactsContract.Data.CONTENT_URI, cols, where,
                arrayOf(ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE), null)?.use { c ->
                val today = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
                while (c.moveToNext()) {
                    val name = c.getString(0) ?: continue
                    val date = c.getString(1) ?: continue
                    val type = c.getInt(2)
                    val kind = when (type) {
                        ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY -> "birthday"
                        ContactsContract.CommonDataKinds.Event.TYPE_ANNIVERSARY -> "anniversary"
                        else -> continue
                    }
                    val m = Regex("^(\\d{4}|-)-?(\\d{2})-(\\d{2})").find(date) ?: continue
                    val year = m.groupValues[1].toIntOrNull()
                    val month = m.groupValues[2].toInt(); val day = m.groupValues[3].toInt()
                    val next = (today.clone() as Calendar).apply { set(Calendar.MONTH, month - 1); set(Calendar.DAY_OF_MONTH, day) }
                    if (next.before(today)) next.add(Calendar.YEAR, 1)
                    val away = ((next.timeInMillis - today.timeInMillis) / 86_400_000L).toInt()
                    if (away <= days) out.add(Person(name, kind, month, day, year, away, next.get(Calendar.YEAR)))
                }
            }
        } catch (e: Exception) { }
        return out.distinctBy { it.name + it.kind }.sortedBy { it.daysAway }
    }

    fun describe(list: List<Person>): String = if (list.isEmpty()) "(none)" else list.joinToString("\n") { p ->
        val whenText = when (p.daysAway) { 0 -> "today"; 1 -> "tomorrow"; else -> "in ${p.daysAway} days" }
        val age = p.year?.takeIf { it in 1900..p.nextYear }?.let { y -> " (turns ${p.nextYear - y})" }.orEmpty()
        "- ${p.name}: ${p.kind} $whenText" + if (p.kind == "birthday") age else ""
    }
}

// ---------------------------------------------------------------- Background checks: event alerts and birthdays

/** Runs every 30 minutes: schedules "in 15 minutes" alerts for events and sends birthday reminders once a day. */
class AlertJob : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        val app = applicationContext
        thread {
            try { Alerts.check(app) } catch (e: Exception) { }
            jobFinished(params, false)
        }
        return true
    }
    override fun onStopJob(params: JobParameters?) = true
}

object Alerts {
    private const val JOB_ID = 4343

    fun schedule(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java)
        if (js.getPendingJob(JOB_ID) != null) return
        js.schedule(JobInfo.Builder(JOB_ID, ComponentName(ctx, AlertJob::class.java))
            .setPeriodic(30 * 60_000L)
            .setPersisted(true)
            .build())
    }

    fun check(ctx: Context) {
        val sp = Smart.prefs(ctx)
        if (Smart.on(ctx, Smart.EVENT_ALERTS) && Cal.canRead(ctx)) {
            val now = System.currentTimeMillis()
            val done = (sp.getString("alerted", "") ?: "").split(",").filter { it.isNotBlank() }.toMutableList()
            for (e in Cal.events(ctx, now, now + 75 * 60_000L)) {
                if (e.allDay) continue
                val key = "${e.id}@${e.start}"
                if (key in done) continue
                val at = e.start - 15 * 60_000L
                if (at < now - 60_000L) continue
                scheduleEventAlert(ctx, e, maxOf(at, now + 5_000L))
                done.add(key)
            }
            sp.edit().putString("alerted", done.takeLast(120).joinToString(",")).apply()
        }
        moneyAlerts(ctx)
        try { Widgets.refresh(ctx) } catch (e: Exception) { }
        if (Smart.on(ctx, Smart.BIRTHDAYS)) {
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            if (sp.getString("bday_day", "") != today && hour >= 9) {
                sp.edit().putString("bday_day", today).apply()
                Birthdays.upcoming(ctx, 1).forEachIndexed { i, p ->
                    val whenText = if (p.daysAway == 0) "today" else "tomorrow"
                    val title = if (p.kind == "birthday") "🎂 ${p.name}'s birthday is $whenText" else "💍 ${p.name}'s anniversary is $whenText"
                    val prompt = "Write a warm, short ${p.kind} wish for ${p.name} that I can send on WhatsApp."
                    val open = Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_ASK).putExtra("prompt", prompt)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val pi = PendingIntent.getActivity(ctx, 6000 + i, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    val action = Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(ctx, android.R.drawable.ic_menu_edit), "Write a wish", pi).build()
                    Notify.show(ctx, 6000 + i, title, "Tap “Write a wish” and I'll draft a message for you.", listOf(action))
                }
            }
        }
    }

    /** Once a day after 9 am: bills coming due and medicines running low. */
    private fun moneyAlerts(ctx: Context) {
        val sp = Smart.prefs(ctx)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        if (sp.getString("money_day", "") == today || Calendar.getInstance().get(Calendar.HOUR_OF_DAY) < 9) return
        sp.edit().putString("money_day", today).apply()
        val dayFmt = SimpleDateFormat("EEE d MMM", Locale.ENGLISH)
        Money.bills(ctx).forEachIndexed { i, b ->
            val daysAway = ((b.optLong("next") - System.currentTimeMillis()) / 86_400_000L).toInt()
            if (daysAway <= b.optInt("remind", 2)) {
                val whenText = when { daysAway < 0 -> "overdue"; daysAway == 0 -> "due today"; daysAway == 1 -> "due tomorrow"; else -> "due ${dayFmt.format(Date(b.optLong("next")))}" }
                val paid = PendingIntent.getBroadcast(ctx, 7000 + i, Intent(ctx, MoneyActionReceiver::class.java).setAction("paid").putExtra("id", b.optLong("id")).putExtra("n", 7000 + i),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                Notify.show(ctx, 7000 + i, "💳 ${b.optString("name")} ${Data.money(b.optDouble("amount"))} is $whenText", "Tap “Mark paid” once it's done and I'll log it.",
                    listOf(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(ctx, android.R.drawable.checkbox_on_background), "Mark paid", paid).build()))
            }
        }
        Money.medicines(ctx).forEachIndexed { i, m ->
            val left = Money.daysLeft(m)
            if (left <= m.optInt("refillDays", 5)) Notify.show(ctx, 7500 + i, "💊 ${m.optString("name")}: about $left day(s) left", "Time to reorder or refill. Tell me when you've refilled.")
        }
    }

    private fun scheduleEventAlert(ctx: Context, e: Cal.Ev, at: Long) {
        val i = Intent(ctx, EventAlertReceiver::class.java)
            .putExtra("id", (e.id % 100_000).toInt() + 20_000)
            .putExtra("title", e.title)
            .putExtra("start", e.start)
            .putExtra("location", e.location)
        val pi = PendingIntent.getBroadcast(ctx, (e.id % 100_000).toInt() + 20_000, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }
}

class EventAlertReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getIntExtra("id", 20_000)
        val title = intent.getStringExtra("title") ?: "Event"
        val start = intent.getLongExtra("start", 0L)
        val loc = intent.getStringExtra("location").orEmpty()
        val mins = ((start - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0)
        val time = SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date(start))
        val actions = ArrayList<Notification.Action>()
        if (loc.isNotBlank()) {
            val maps = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(loc))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = PendingIntent.getActivity(ctx, id, maps, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            actions.add(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(ctx, android.R.drawable.ic_dialog_map), "Directions", pi).build())
        }
        Notify.show(ctx, id, "📅 In $mins min: $title", "Starts at $time" + if (loc.isNotBlank()) " · $loc" else "", actions)
    }
}

// ---------------------------------------------------------------- Update alerts

/** Checks GitHub for a newer build of the app. */
object Updates {
    class Info(val build: Int, val url: String, val page: String)
    private const val API = "https://api.github.com/repos/spnk89z-cyber/pocket-assistant/releases/latest"

    fun check(ctx: Context, force: Boolean = false): Info? {
        val sp = Smart.prefs(ctx)
        if (!force && System.currentTimeMillis() - sp.getLong("upd_at", 0L) < 6 * 3_600_000L) return cached(ctx)
        val c = URL(API).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 10_000; c.readTimeout = 10_000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            if (c.responseCode != 200) return null
            val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val n = Regex("(\\d+)").find(o.optString("tag_name"))?.value?.toIntOrNull() ?: return null
            val assets = o.optJSONArray("assets") ?: JSONArray()
            val url = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith(".apk") }?.optString("browser_download_url") ?: o.optString("html_url")
            sp.edit().putLong("upd_at", System.currentTimeMillis()).putInt("upd_build", n).putString("upd_url", url)
                .putString("upd_page", o.optString("html_url")).apply()
            if (n > BuildConfig.VERSION_CODE) Info(n, url, o.optString("html_url")) else null
        } catch (e: Exception) { null } finally { c.disconnect() }
    }

    private fun cached(ctx: Context): Info? {
        val sp = Smart.prefs(ctx)
        val n = sp.getInt("upd_build", 0)
        return if (n > BuildConfig.VERSION_CODE) Info(n, sp.getString("upd_url", "") ?: "", sp.getString("upd_page", "") ?: "") else null
    }
}

/** "Mark paid" on a bill notification. */
class MoneyActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == "paid") {
            Money.payBill(ctx, intent.getLongExtra("id", 0L).toString())
            ctx.getSystemService(android.app.NotificationManager::class.java).cancel(intent.getIntExtra("n", 0))
        }
    }
}
