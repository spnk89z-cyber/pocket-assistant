package com.pocket.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.app.SearchManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.CalendarContract
import android.provider.ContactsContract
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Sends the chat to Gemini, which answers and may ask for phone actions.
 * Actions use normal Android features: alarms and timers are set directly; anything that
 * sends, calls or saves opens the right app pre-filled so YOU tap the final button.
 */
class Agent(
    private val ctx: Context,
    private val onText: (String) -> Unit,      // the reply so far (streams in)
    private val onAction: (String) -> Unit,    // result of a phone action, e.g. "⏰ Alarm set for 7:00"
    private val onStatus: (String) -> Unit,    // "Thinking…", "Looking it up live…"
    private val onDone: (String?) -> Unit,     // null = OK, otherwise an error message
    private val onUi: (String, JSONObject) -> Unit = { _, _ -> }   // quiz, follow-up suggestions, translator
) {
    @Volatile var stopped = false

    /** history: earlier (who, text) pairs, oldest first, not including [task]. */
    fun run(task: String, history: List<Pair<String, String>>, files: List<Attachment> = emptyList()) {
        thread(name = "agent") {
            var error: String? = null
            try {
                // Merge back-to-back messages from the same side; Gemini expects user/model turns.
                val turns = ArrayList<Pair<String, String>>()
                for ((who, text) in history.takeLast(12) + ("user" to task)) {
                    val role = if (who == "user") "user" else "model"
                    if (turns.isNotEmpty() && turns.last().first == role) {
                        turns[turns.size - 1] = role to (turns.last().second + "\n" + text.take(1500))
                    } else turns.add(role to text.take(1500))
                }
                while (turns.isNotEmpty() && turns.first().first != "user") turns.removeAt(0)
                val contents = JSONArray()
                for ((k, t) in turns.withIndex()) {
                    contents.put(Gemini.turn(t.first, t.second, if (k == turns.size - 1) files else emptyList()))
                }

                val system = Data.personaRule(ctx) + "\n\n" + SYSTEM +
                    "\n" + Data.deviceStatus(ctx) +
                    "\n\nNow: " + SimpleDateFormat("EEEE d MMMM yyyy, h:mm a", Locale.ENGLISH).format(Date()) +
                    "\nInstalled apps: " + installedApps().take(1500) +
                    "\nContacts access: " + (if (hasContacts()) "granted" else "not granted") +
                    "\nCalendar access: " + (if (Cal.canRead(ctx)) "granted" else "not granted (ask the user to allow it in Settings if needed)") +
                    "\n" + languageRule() +
                    (if (Smart.on(ctx, Smart.AUTO_MEMORY)) "\nAUTO-MEMORY: when the user mentions a lasting personal fact or preference (family names, diet, city, job, routine, likes and dislikes), quietly add a remember action for it, unless it is already remembered. Never remember passwords, OTPs, card or bank numbers, or health details unless asked." else "") +
                    Money.context(ctx).takeIf { it.isNotBlank() }?.let { "\n" + it }.orEmpty() +
                    Bank.summary(ctx).takeIf { it.isNotBlank() }?.let { "\n" + it }.orEmpty() +
                    Habits.context(ctx).takeIf { it.isNotBlank() }?.let { "\n" + it }.orEmpty() +
                    (Birthdays.upcoming(ctx, 7).takeIf { it.isNotEmpty() }?.let { "\nUpcoming birthdays/anniversaries from contacts:\n" + Birthdays.describe(it) } ?: "") +
                    "\n\n" + Store.context(ctx) +
                    "\n\n" + Data.context(ctx) +
                    (if (Cal.canRead(ctx)) "\n\nToday's and tomorrow's calendar:\n" + Cal.describe(Cal.events(ctx, Cal.dayRange(0, 2).first, Cal.dayRange(0, 2).second).take(15)) else "")

                onStatus(if (files.isEmpty()) "Thinking…" else "Reading your file…")
                var raw = streamVisible(system, contents)
                if (stopped) return@thread
                var parts = split(raw)

                // Live information: fetch it, then stream a second answer that uses the results.
                val lookups = parts.second.filter { it.optString("type") in LOOKUPS }.take(4)
                if (lookups.isNotEmpty()) {
                    onText("")
                    onStatus(when {
                        lookups.any { it.optString("type") == "read_url" } -> "Reading the page…"
                        lookups.any { it.optString("type") == "web_lookup" } -> "Looking it up live…"
                        else -> "Checking your data…"
                    })
                    val results = lookups.joinToString("\n\n") { lookup(it) }
                    if (stopped) return@thread
                    contents.put(Gemini.turn("model", raw))
                    contents.put(Gemini.turn("user",
                        "RESULTS (fetched just now):\n$results\n\nNow answer my request using these results. " +
                        "For web results mention the sources (site names, and links for the most important ones). Do not use lookups again."))
                    onStatus("Writing…")
                    raw = streamVisible(system, contents)
                    if (stopped) return@thread
                    parts = split(raw)
                }

                val text = parts.first.trim()
                val actions = parts.second.filter { it.optString("type") !in LOOKUPS }
                onText(if (text.isEmpty() && actions.isEmpty()) "Done ✅" else text)

                var openedScreen = false
                for (a in actions) {
                    if (stopped) break
                    val opensScreen = a.optString("type") !in NO_SCREEN
                    if (opensScreen && openedScreen) {
                        onAction("One app at a time. Ask me again for the next step.")
                        break
                    }
                    val done = perform(a)
                    if (done.isNotBlank()) onAction(done)
                    if (opensScreen && !done.startsWith("⚠")) openedScreen = true
                }
            } catch (e: Exception) {
                error = e.message ?: "Something went wrong."
            } finally {
                onDone(error)
            }
        }
    }

    private fun lookup(a: JSONObject): String = try {
        when (a.optString("type")) {
            "notes_search" -> {
                val found = Data.searchNotes(ctx, a.optString("query"))
                if (found.isEmpty()) "Notes search for \"${a.optString("query")}\": nothing found."
                else "Matching notes:\n" + found.joinToString("\n") { "- (id ${it.optLong("id")}) " + it.optString("text").take(600) }
            }
            "calendar_query" -> {
                if (!Cal.canRead(ctx)) "Calendar access not granted. Ask the user to allow calendar in Settings."
                else {
                    val from = parseTime(a.optString("from")) ?: Cal.dayRange(0).first
                    val to = parseTime(a.optString("to"))?.let { it + 86_400_000L } ?: (from + 7 * 86_400_000L)
                    "Calendar events:\n" + Cal.describe(Cal.events(ctx, from, to))
                }
            }
            "read_url" -> Web.page(a.optString("url"))
            "calc" -> Money.calc(a)
            "bank_query" -> Bank.summary(ctx) + "\nUntagged:\n" + Bank.untagged(ctx).take(30).joinToString("\n") { "- ${it.optString("merchant")} (${it.optString("payee")}) ${Data.money(it.optDouble("amount"))}" } +
                "\nYour tag rules: " + Bank.rules(ctx).let { r -> r.keys().asSequence().joinToString { k -> "$k → ${r.optJSONObject(k)?.optString("category")}" } }
            "money_query" -> Money.details(ctx)
            "habits_query" -> Habits.all(ctx).joinToString("\n") { h ->
                "- ${h.optString("name")} (${h.optString("kind")}, target ${h.optInt("target", 1)}/day): streak ${Habits.streak(ctx, h)}, best ${Habits.longest(ctx, h)}, last 14 days " +
                    Habits.history(ctx, h, 14).joinToString("") { when (it) { true -> "✓"; false -> "✗"; null -> "·" } }
            }.ifBlank { "No habits yet." }
            "expenses_query" -> {
                val m = Regex("(\\d{4})-(\\d{1,2})").find(a.optString("month"))
                val now = java.util.Calendar.getInstance()
                val y = m?.groupValues?.get(1)?.toInt() ?: now.get(java.util.Calendar.YEAR)
                val mo = (m?.groupValues?.get(2)?.toInt() ?: (now.get(java.util.Calendar.MONTH) + 1)) - 1
                Data.expensesSummary(ctx, y, mo)
            }
            else -> Web.lookup(a.optString("kind", "news"), a.optString("query"))
        }
    } catch (e: Exception) { "(Lookup failed: ${e.javaClass.simpleName})" }

    private fun languageRule(): String = when (val l = Data.language(ctx)) {
        "auto" -> "LANGUAGE: Reply in the same language and script the user writes in. Users often type Indian languages in English letters (e.g. \"kal meeting kitne baje hai\") or mix languages; understand it and reply the same way."
        "en" -> "LANGUAGE: Always reply in English."
        "hinglish" -> "LANGUAGE: Always reply in Hinglish (Hindi written in English letters, mixed naturally with English)."
        else -> "LANGUAGE: Always reply in ${Languages.name(l)} using its native script, even if the user writes in English letters or mixes languages. Keep names, numbers and app names readable."
    }

    private fun streamVisible(system: String, contents: JSONArray): String =
        Gemini.stream(ctx, system, contents, { stopped }) { acc -> onText(visible(acc)) }

    /** The part of the reply to show while it streams: everything before the actions marker. */
    private fun visible(acc: String): String {
        var t = acc
        val i = t.indexOf(MARKER)
        if (i >= 0) t = t.substring(0, i)
        else for (k in MARKER.length - 1 downTo 1) if (t.endsWith(MARKER.substring(0, k))) { t = t.dropLast(k); break }
        return t.trimEnd()
    }

    /** Splits a finished reply into (text, actions). */
    private fun split(raw: String): Pair<String, List<JSONObject>> {
        var text = raw
        var json = ""
        val i = raw.indexOf(MARKER)
        if (i >= 0) {
            text = raw.substring(0, i); json = raw.substring(i + MARKER.length)
        } else {
            val m = Regex("\\[\\s*\\{\\s*\"type\"[\\s\\S]*\\]\\s*$").find(raw)
            if (m != null) { text = raw.substring(0, m.range.first); json = m.value }
        }
        val list = ArrayList<JSONObject>()
        val cleaned = json.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        if (cleaned.isNotEmpty()) try {
            val s = cleaned.indexOf('['); val e = cleaned.lastIndexOf(']')
            val arr = JSONArray(if (s >= 0 && e > s) cleaned.substring(s, e + 1) else cleaned)
            for (k in 0 until arr.length()) arr.optJSONObject(k)?.let { list.add(it) }
        } catch (ex: Exception) { }
        return text.trim() to list
    }

    // ---------- Actions ----------

    private fun perform(a: JSONObject): String {
        return try {
        when (a.optString("type")) {
            "set_alarm" -> {
                val i = Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, a.optInt("hour", 7))
                    .putExtra(AlarmClock.EXTRA_MINUTES, a.optInt("minute", 0))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label", "Pocket Assistant"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                start(i)
                "⏰ Alarm set for %d:%02d".format(a.optInt("hour", 7), a.optInt("minute", 0))
            }
            "set_timer" -> {
                val secs = a.optInt("seconds", 60).coerceIn(1, 86_399)
                start(Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, secs)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label", "Timer"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                "⏱ Timer started: ${formatSecs(secs)}"
            }
            "open_app" -> {
                val name = a.optString("name")
                val label = openApp(name)
                if (label != null) "▶ Opening $label" else "⚠ I couldn't find an app called \"$name\"."
            }
            "open_url" -> {
                start(Intent(Intent.ACTION_VIEW, Uri.parse(a.optString("url"))))
                "🔗 Opening link"
            }
            "web_search" -> {
                val q = Uri.encode(a.optString("query"))
                start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$q")))
                "🔎 Searching the web"
            }
            "maps" -> {
                val q = Uri.encode(a.optString("place"))
                val uri = if (a.optBoolean("navigate")) "google.navigation:q=$q" else "geo:0,0?q=$q"
                try { start(Intent(Intent.ACTION_VIEW, Uri.parse(uri))) }
                catch (e: Exception) { start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=$q"))) }
                "🗺 Opening maps"
            }
            "dial" -> {
                val (number, who) = resolve(a) ?: return contactProblem(a)
                start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))))
                "📞 $who's number is ready in the dialer. Tap call when you're ready."
            }
            "sms" -> {
                val (number, who) = resolve(a) ?: return contactProblem(a)
                start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)))
                    .putExtra("sms_body", a.optString("text")))
                "💬 Message to $who is ready. Check it and tap send yourself."
            }
            "whatsapp" -> {
                val resolved = if (a.optString("contact").isNotBlank() || a.optString("number").isNotBlank()) resolve(a) else null
                if (a.optString("contact").isNotBlank() && resolved == null) return contactProblem(a)
                val number = waNumber(resolved?.first ?: "")
                val text = a.optString("text")
                if (number.isNotEmpty()) {
                    start(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$number?text=" + Uri.encode(text))))
                } else {
                    start(Intent(Intent.ACTION_SEND).setType("text/plain").setPackage("com.whatsapp")
                        .putExtra(Intent.EXTRA_TEXT, text))
                }
                "🟢 WhatsApp message ready. Pick the chat if asked, then tap send yourself."
            }
            "email" -> {
                start(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + a.optString("to")))
                    .putExtra(Intent.EXTRA_SUBJECT, a.optString("subject"))
                    .putExtra(Intent.EXTRA_TEXT, a.optString("body")))
                "✉ Email ready. Check it and tap send yourself."
            }
            "calendar_add", "calendar_event" -> {
                val begin0 = parseTime(a.optString("start"))
                val end0 = parseTime(a.optString("end"))
                if (begin0 != null) {
                    val id = Cal.add(ctx, a.optString("title"), begin0, end0 ?: (begin0 + 3_600_000), a.optString("location"),
                        a.optString("notes"), a.optBoolean("all_day"))
                    if (id != null) return "📅 Added to your calendar: ${a.optString("title")}, " +
                        SimpleDateFormat("EEE d MMM, h:mm a", Locale.ENGLISH).format(Date(begin0))
                }
                val i = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, a.optString("title"))
                    .putExtra(CalendarContract.Events.EVENT_LOCATION, a.optString("location"))
                    .putExtra(CalendarContract.Events.DESCRIPTION, a.optString("notes"))
                val begin = parseTime(a.optString("start"))
                val finish = parseTime(a.optString("end"))
                if (begin != null) i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
                if (finish != null) i.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, finish)
                start(i)
                "📅 Event ready in your calendar. Tap save to keep it."
            }
            "reminder" -> {
                var at = parseTime(a.optString("at")) ?: return "⚠ I need a date and time for that reminder."
                val repeat = a.optString("repeat").lowercase().let { if (it in setOf("daily", "weekly", "monthly", "weekdays")) it else "" }
                if (at <= System.currentTimeMillis()) {
                    at = (if (repeat.isNotEmpty()) Scheduler.nextTime(at, repeat) else null)
                        ?: return "⚠ That time has already passed. Give me a later time."
                }
                val text = a.optString("text", "Reminder")
                val id = Store.addReminder(ctx, at, text, repeat)
                Scheduler.scheduleReminder(ctx, id, at, text)
                val whenText = SimpleDateFormat("EEE d MMM 'at' h:mm a", Locale.ENGLISH).format(Date(at))
                if (repeat.isNotEmpty()) "🔁 Repeating $repeat from $whenText: $text" else "🔔 I'll remind you $whenText: $text"
            }
            "calendar_move" -> {
                val begin = parseTime(a.optString("start")) ?: return "⚠ I need the new time."
                val end = parseTime(a.optString("end")) ?: (begin + 3_600_000)
                if (Cal.move(ctx, a.optLong("id"), begin, end)) "📅 Moved to " + SimpleDateFormat("EEE d MMM, h:mm a", Locale.ENGLISH).format(Date(begin))
                else "⚠ I couldn't move that event. Allow calendar access in Settings, or edit it in your calendar app."
            }
            "calendar_open" -> {
                start(Intent(Intent.ACTION_VIEW, android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, a.optLong("id"))))
                "📅 Opened the event in your calendar."
            }
            "todo_add" -> {
                val listName = Data.normaliseList(a.optString("list", "To-do"))
                val items = a.optJSONArray("items")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }
                    ?: listOf(a.optString("text"))
                val due = parseTime(a.optString("due")) ?: 0L
                items.filter { it.isNotBlank() }.forEach { Data.addTodo(ctx, listName, it, due) }
                "✅ Added to $listName: " + items.filter { it.isNotBlank() }.joinToString(", ")
            }
            "todo_done" -> {
                val t = Data.findTodo(ctx, a.optString("text")) ?: return "⚠ I couldn't find \"${a.optString("text")}\" in your lists."
                Data.setDone(ctx, t.optLong("id"), true)
                "☑️ Ticked off: ${t.optString("text")}"
            }
            "todo_remove" -> {
                val t = Data.findTodo(ctx, a.optString("text")) ?: return "⚠ I couldn't find \"${a.optString("text")}\" in your lists."
                Data.removeTodo(ctx, t.optLong("id"))
                "🗑 Removed: ${t.optString("text")}"
            }
            "expense_add" -> {
                val amount = a.optDouble("amount", 0.0)
                if (amount <= 0) return "⚠ I need the amount to log that expense."
                val date = parseTime(a.optString("date")) ?: System.currentTimeMillis()
                Data.addExpense(ctx, amount, a.optString("merchant"), a.optString("category", "Other"), date, a.optString("note"))
                val now = java.util.Calendar.getInstance()
                val total = Data.monthExpenses(ctx, now.get(java.util.Calendar.YEAR), now.get(java.util.Calendar.MONTH)).sumOf { it.optDouble("amount") }
                val budget = Data.budget(ctx)
                var msg = "💸 Logged ${Data.money(amount)} · ${a.optString("merchant").ifBlank { a.optString("category", "Other") }}"
                if (budget > 0 && total >= budget) msg += " · ⚠ Over this month's budget (${Data.money(total)} of ${Data.money(budget)})"
                else if (budget > 0 && total >= budget * 0.8) msg += " · Heads up: ${Data.money(total)} of ${Data.money(budget)} used"
                msg
            }
            "set_budget" -> {
                val amount = a.optDouble("amount", 0.0)
                Data.setBudget(ctx, amount)
                if (amount > 0) "🎯 Monthly budget set to ${Data.money(amount)}" else "Budget removed."
            }
            "note_add" -> {
                Data.addNote(ctx, a.optString("text"))
                "🗒 Saved to notes"
            }
            "note_delete" -> if (Data.deleteNoteMatching(ctx, a.optString("text"))) "🗑 Note deleted." else "⚠ I couldn't find that note."
            "quiz", "suggest", "translator", "speak", "open_screen" -> { onUi(a.optString("type"), a); "" }
            "play" -> {
                val q = a.optString("query").ifBlank { a.optString("what", "music") }
                val app = a.optString("app").lowercase()
                val pkg = when {
                    app.contains("spotify") -> "com.spotify.music"
                    app.contains("youtube music") || app == "ytmusic" -> "com.google.android.apps.youtube.music"
                    app.contains("saavn") -> "com.jio.media.jiobeats"
                    app.contains("gaana") -> "com.gaana"
                    app.contains("wynk") -> "com.bsbportal.music"
                    app.contains("youtube") -> "com.google.android.youtube"
                    else -> null
                }
                val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                    .putExtra(SearchManager.QUERY, q)
                    .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                if (pkg != null) i.setPackage(pkg)
                try { start(i); "🎵 Playing “$q”" + if (pkg != null) "" else " in your music app" }
                catch (e: Exception) {
                    start(Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/search?q=" + Uri.encode(q))))
                    "🎵 Opening “$q” in YouTube Music"
                }
            }
            "bill_add" -> {
                val next = parseTime(a.optString("next")) ?: return "⚠ When is the next payment due?"
                Money.addBill(ctx, a.optString("name"), a.optDouble("amount", 0.0), a.optString("cycle", "monthly"), next, a.optString("category", "Bills"), a.optInt("remind_days", 2))
                "💳 Tracking ${a.optString("name")}: ${Data.money(a.optDouble("amount", 0.0))} ${a.optString("cycle", "monthly")}, next " + SimpleDateFormat("EEE d MMM", Locale.ENGLISH).format(Date(next))
            }
            "bill_paid" -> Money.payBill(ctx, a.optString("name"))?.let {
                "✅ ${it.optString("name")} paid and logged. Next due " + SimpleDateFormat("EEE d MMM", Locale.ENGLISH).format(Date(it.optLong("next")))
            } ?: "⚠ I couldn't find that bill."
            "bill_remove" -> Money.bills(ctx).find { it.optString("name").contains(a.optString("name"), true) }?.let { Money.removeBill(ctx, it.optLong("id")); "🗑 Stopped tracking ${it.optString("name")}" } ?: "⚠ I couldn't find that bill."
            "income_add" -> {
                val amt = a.optDouble("amount", 0.0); if (amt <= 0) return "⚠ How much was it?"
                Money.addIncome(ctx, amt, a.optString("source"), parseTime(a.optString("date")) ?: System.currentTimeMillis())
                "💰 Income logged: ${Data.money(amt)} · ${a.optString("source").ifBlank { "Income" }}"
            }
            "iou_add" -> {
                val amt = a.optDouble("amount", 0.0); if (amt <= 0) return "⚠ How much was it?"
                Money.addIou(ctx, a.optString("person"), amt, a.optString("direction", "lent"), a.optString("note"))
                if (a.optString("direction") == "borrowed") "📝 You owe ${a.optString("person")} ${Data.money(amt)}" else "📝 ${a.optString("person")} owes you ${Data.money(amt)}"
            }
            "iou_settle" -> { val n = Money.settle(ctx, a.optString("person")); if (n > 0) "🤝 Settled up with ${a.optString("person")}" else "⚠ Nothing open with ${a.optString("person")}." }
            "split" -> {
                val people = a.optJSONArray("people")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } } ?: emptyList()
                val shares = HashMap<String, Double>()
                a.optJSONObject("shares")?.let { o -> o.keys().forEach { k -> shares[k] = o.optDouble(k) } }
                Money.split(ctx, a.optString("title", "Split bill"), a.optDouble("total", 0.0), people, a.optBoolean("include_me", true), shares, a.optString("category", "Food"))
            }
            "goal_add" -> {
                Money.addGoal(ctx, a.optString("name"), a.optDouble("target", 0.0), parseTime(a.optString("deadline")) ?: 0L)
                "🎯 New goal: ${a.optString("name")} · ${Data.money(a.optDouble("target", 0.0))}"
            }
            "goal_save" -> Money.addToGoal(ctx, a.optString("name"), a.optDouble("amount", 0.0))?.let {
                "🎯 ${it.optString("name")}: ${Data.money(it.optDouble("saved"))} of ${Data.money(it.optDouble("target"))} (${(100 * it.optDouble("saved") / it.optDouble("target").coerceAtLeast(1.0)).toInt()}%)"
            } ?: "⚠ I couldn't find that goal."
            "medicine_add" -> {
                Money.addMedicine(ctx, a.optString("name"), a.optInt("pills", 30), a.optDouble("per_day", 1.0), a.optInt("refill_days", 5))
                "💊 Tracking ${a.optString("name")}: ${a.optInt("pills", 30)} left, I'll warn you ${a.optInt("refill_days", 5)} days before they run out"
            }
            "medicine_refill" -> Money.refill(ctx, a.optString("name"), a.optInt("pills", 30))?.let { "💊 ${it.optString("name")} refilled: ${Money.pillsLeft(it)} left" } ?: "⚠ I couldn't find that medicine."
            "habit_add" -> {
                val days = a.optJSONArray("days")?.let { arr -> (0 until arr.length()).map { arr.optInt(it) } } ?: emptyList()
                val remind = a.optJSONArray("remind")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } } ?: emptyList()
                Habits.add(ctx, a.optString("name"), a.optString("emoji"), a.optString("kind", "build"), a.optInt("target", 1), days, remind)
                "${a.optString("emoji").ifBlank { "✅" }} New habit: ${a.optString("name")}" + (if (remind.isNotEmpty()) " · reminders at ${remind.joinToString()}" else "")
            }
            "habit_done" -> Habits.find(ctx, a.optString("name"))?.let { h ->
                val n = Habits.mark(ctx, h.optLong("id"), a.optInt("count", 1))
                "🔥 ${h.optString("name")}: $n/${h.optInt("target", 1)} today · streak ${Habits.streak(ctx, h)}"
            } ?: "⚠ I couldn't find that habit."
            "habit_slip" -> Habits.find(ctx, a.optString("name"))?.let { h -> Habits.mark(ctx, h.optLong("id"), 1); "💙 Logged. A slip isn't a failure; your new streak starts tomorrow." } ?: "⚠ I couldn't find that habit."
            "txn_tag" -> {
                val n = Bank.addRule(ctx, a.optString("payee"), a.optString("category", "Other"), a.optString("label"))
                "🏷 ${a.optString("payee")} → ${a.optString("category")}" + (if (n > 0) " · re-tagged $n transaction(s)" else "") + ". Future ones will be tagged too."
            }
            "habit_remove" -> Habits.find(ctx, a.optString("name"))?.let { h -> Habits.remove(ctx, h.optLong("id")); "🗑 Removed habit: ${h.optString("name")}" } ?: "⚠ I couldn't find that habit."
            "cancel_reminder" -> {
                val id = a.optInt("id")
                Scheduler.cancelReminder(ctx, id)
                if (Store.removeReminder(ctx, id)) "🗑 Reminder cancelled." else "⚠ I couldn't find that reminder."
            }
            "remember" -> {
                Store.addMemory(ctx, a.optString("fact"))
                "🧠 Noted: ${a.optString("fact")}"
            }
            "forget" -> {
                val n = Store.forget(ctx, a.optString("text"))
                if (n > 0) "🧹 Forgotten ($n item${if (n > 1) "s" else ""})." else "⚠ I didn't have anything like that saved."
            }
            "daily_briefing" -> {
                val on = a.optBoolean("on", true)
                Store.setBriefing(ctx, on, a.optInt("hour", Store.briefingHour(ctx)), a.optInt("minute", Store.briefingMinute(ctx)))
                Scheduler.scheduleBriefing(ctx)
                if (on) "☀ Daily briefing on, every day at %d:%02d.".format(Store.briefingHour(ctx), Store.briefingMinute(ctx))
                else "Daily briefing turned off."
            }
            "share" -> {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.optString("text"))
                start(Intent.createChooser(send, "Share with"))
                "📤 Choose where to share it."
            }
            else -> "⚠ I don't know how to do \"${a.optString("type")}\" yet."
        }
    } catch (e: Exception) {
        "⚠ That didn't work on this phone (${e.javaClass.simpleName})."
    }
    }

    private fun hasContacts() =
        ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Returns (number, display name) from an explicit number or by looking the contact up. */
    private fun resolve(a: JSONObject): Pair<String, String>? {
        val number = a.optString("number").trim()
        if (number.isNotEmpty()) return number to a.optString("contact").ifBlank { number }
        val name = a.optString("contact").trim()
        if (name.isEmpty() || !hasContacts()) return null
        val uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(name))
        val cols = arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
        ctx.contentResolver.query(uri, cols, null, null, null)?.use { c ->
            if (c.moveToFirst()) return (c.getString(0) ?: return null) to (c.getString(1) ?: name)
        }
        return null
    }

    private fun contactProblem(a: JSONObject): String {
        val name = a.optString("contact")
        return when {
            name.isBlank() -> "⚠ Who should I contact? Give me a name or number."
            !hasContacts() -> "⚠ I need permission to read contacts to find $name. Open ⚙ Settings and tap \"Allow permissions\", or give me the number."
            else -> "⚠ I couldn't find \"$name\" in your contacts. Try the name as it's saved, or give me the number."
        }
    }

    /** WhatsApp links need the country code; assume India (+91) for 10-digit numbers. */
    private fun waNumber(raw: String): String {
        var d = raw.filter { it.isDigit() }
        if (d.length == 11 && d.startsWith("0")) d = d.drop(1)
        if (d.length == 10) d = "91$d"
        return d
    }

    private fun start(i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    private fun parseTime(s: String): Long? {
        if (s.isBlank()) return null
        for (f in listOf("yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd HH:mm", "yyyy-MM-dd")) {
            try { return SimpleDateFormat(f, Locale.US).parse(s.trim().take(16))?.time } catch (e: Exception) { }
        }
        return null
    }

    private fun formatSecs(s: Int): String {
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return listOfNotNull(if (h > 0) "${h}h" else null, if (m > 0) "${m}m" else null, if (sec > 0) "${sec}s" else null)
            .joinToString(" ")
    }

    private fun openApp(name: String): String? {
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val wanted = name.trim().lowercase()
        if (wanted.isEmpty()) return null
        fun label(r: android.content.pm.ResolveInfo) = r.loadLabel(pm).toString()
        val best = apps.firstOrNull { label(it).lowercase() == wanted }
            ?: apps.firstOrNull { label(it).lowercase().startsWith(wanted) }
            ?: apps.firstOrNull { label(it).lowercase().contains(wanted) }
            ?: return null
        val intent = pm.getLaunchIntentForPackage(best.activityInfo.packageName) ?: return null
        start(intent)
        return label(best)
    }

    private fun installedApps(): String {
        val pm = ctx.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.loadLabel(pm).toString() }.distinct().sorted().joinToString(", ")
    }

    companion object {
        const val SYSTEM = """You are a personal AI assistant app on the user's Android phone. Be clear and brief; use short lists when helpful.

HOW TO REPLY: write plain text for a phone screen (short paragraphs, "- " bullets, **bold** for key facts, an emoji or two; no tables).
If you need to DO something, after your text add a new line with exactly <<ACTIONS>> followed by a JSON array of actions. Example:
Done! Your alarm is set ⏰
<<ACTIONS>>
[{"type":"set_alarm","hour":7,"minute":0,"label":"Wake up"}]
When you use web_lookup, write NOTHING before <<ACTIONS>>. Never mention the marker or JSON to the user.

Actions you can use (only when the user wants something done):
- {"type":"set_alarm","hour":7,"minute":30,"label":"Gym"}   (24-hour clock; set directly)
- {"type":"set_timer","seconds":1500,"label":"Focus"}        (set directly)
- {"type":"open_app","name":"YouTube"}
- {"type":"open_url","url":"https://..."}
- {"type":"web_lookup","kind":"news","query":"India cricket score"}   (fetches LIVE info for you to read: kind "news" = Google News headlines (also scores, prices in the news, events), "weather" = query is a city name or "here" for the user's location, "wiki" = Wikipedia facts. Use it for anything current or that may have changed.)
- {"type":"web_search","query":"..."}   (opens Google in the browser for the user)
- {"type":"maps","place":"...","navigate":false}
- {"type":"dial","contact":"Mom"}  or  {"type":"dial","number":"+91..."}   (opens dialer; user taps call)
- {"type":"sms","contact":"Mom","text":"..."}   (or "number"; opens composer; user taps send)
- {"type":"whatsapp","contact":"Mom","text":"..."}   (or "number"; with neither, user picks the chat; user taps send)
- {"type":"email","to":"...","subject":"...","body":"..."}   (user taps send)
- {"type":"share","text":"..."}
- {"type":"reminder","at":"2026-12-20T18:00","text":"Pay rent"}   (notification from this app at that time)
- {"type":"cancel_reminder","id":1234}
- {"type":"remember","fact":"My sister's name is Priya"}   (saved on the phone; use when the user shares lasting facts or asks you to remember)
- {"type":"forget","text":"sister"}
- {"type":"daily_briefing","on":true,"hour":7,"minute":30}   (a morning notification every day with weather, calendar, lists and news)
- Reminders can repeat: add "repeat":"daily"|"weekdays"|"weekly"|"monthly" (e.g. medicines, rent, bills).
- {"type":"calendar_add","title":"Dentist","start":"2026-12-20T17:00","end":"2026-12-20T18:00","location":"","notes":"","all_day":false}   (added directly; check for clashes with the calendar shown above first and warn the user)
- {"type":"calendar_move","id":123,"start":"2026-12-21T17:00","end":"2026-12-21T18:00"}   (use ids from the calendar list)
- {"type":"calendar_open","id":123}   (opens the event so the user can edit or delete it)
- {"type":"todo_add","list":"Shopping","items":["milk","eggs"],"due":""}   (lists: "To-do", "Shopping" or any name the user uses; "due" optional)
- {"type":"todo_done","text":"milk"} / {"type":"todo_remove","text":"milk"}
- {"type":"expense_add","amount":250,"merchant":"Swiggy","category":"Food","date":"2026-12-19","note":""}   (categories: Food, Groceries, Transport, Shopping, Bills, Health, Entertainment, Education, Travel, Other. Use it when the user mentions spending, or shares a bill/receipt/UPI screenshot and wants it logged)
- {"type":"set_budget","amount":15000}   (monthly budget in rupees)
- {"type":"note_add","text":"Parked at level 2, pillar B4"}   (save notes, passwords the user explicitly asks to save, document details)
- {"type":"note_delete","text":"parking"}
- {"type":"quiz","title":"Photosynthesis","mode":"flashcards","cards":[{"q":"...","a":"...","options":["...","...","...","..."]}]}   (study helper: mode "flashcards" or "quiz"; 5-10 cards; for quiz include 4 options with the correct answer among them)
- {"type":"translator","from":"en-IN","to":"hi-IN"}   (opens live two-way voice translator; BCP-47 codes)
- {"type":"suggest","items":["...","..."]}   (2-3 short follow-up questions the user might tap next; add these at the end of most helpful answers)

MONEY & HABITS:
- {"type":"bill_add","name":"Netflix","amount":649,"cycle":"monthly","next":"2026-12-28","category":"Bills","remind_days":2}   (cycles: weekly, fortnightly, monthly, quarterly, yearly; for subscriptions, rent, EMIs, SIPs, insurance)
- {"type":"bill_paid","name":"Netflix"} / {"type":"bill_remove","name":"Netflix"}
- {"type":"income_add","amount":50000,"source":"Salary","date":"2026-12-01"}
- {"type":"iou_add","person":"Rahul","amount":500,"direction":"lent","note":"movie"}   (direction "lent" = they owe the user; "borrowed" = the user owes them)
- {"type":"iou_settle","person":"Rahul"}   (for a settle-up reminder, also draft a polite whatsapp message with contact)
- {"type":"split","title":"Dinner","total":2400,"people":["Rahul","Amit"],"include_me":true,"shares":{},"category":"Food"}   (equal by default; "shares" for unequal amounts per person; from a receipt photo you may set item-wise shares)
- {"type":"goal_add","name":"Goa trip","target":30000,"deadline":"2027-03-01"} / {"type":"goal_save","name":"Goa trip","amount":2000}
- {"type":"medicine_add","name":"Vitamin D","pills":30,"per_day":1,"refill_days":5} / {"type":"medicine_refill","name":"Vitamin D","pills":30}   (refill tracking only; never give dosing advice)
- {"type":"habit_add","name":"Drink water","emoji":"💧","kind":"build","target":8,"days":[],"remind":["10:00","14:00","18:00"]}   (kind "build" or "quit"; days = Calendar weekdays 1=Sun..7=Sat, empty = every day; target = times per day)
- {"type":"txn_tag","payee":"irani@okaxis","category":"Food","label":"Irani Cafe"}   (tag rule for bank/UPI transactions by UPI ID or merchant: re-tags past ones and auto-tags future ones)
- Bank transactions come from pasted/shared bank SMS, statements and UPI screenshots (Hub → Bank & UPI). The app cannot read SMS by itself (Play Protect blocks that permission). Use bank_query for balances and untagged transactions.
- {"type":"habit_done","name":"Drink water","count":1} / {"type":"habit_slip","name":"Smoking"} / {"type":"habit_remove","name":"..."}
Be encouraging about habits, never guilt-tripping. For money questions give facts and options, not investment advice.

MEDIA & APP:
- {"type":"play","what":"music","query":"Arijit Singh hits","app":""}   (music, podcasts, radio stations or audiobooks; "app" optional: spotify, youtube music, jiosaavn, gaana, wynk, youtube)
- {"type":"speak"}   (read your reply aloud, e.g. when asked to "read the news to me")
- {"type":"open_screen","screen":"habits"}   (screens: lists, expenses, notes, calendar, habits, bills, people, goals, medicines, calculators, vault, recorder, scanner, driving, translator, backup, settings)

LOOKUPS (the app fetches the data and asks you again; write nothing before <<ACTIONS>> when you use them):
- {"type":"calc","kind":"emi","principal":500000,"rate":9.5,"months":60}   (ALWAYS use calc for numbers: kinds emi, sip {monthly,rate,months}, gst {amount,rate,inclusive}, split {amount,people,tip}, currency {amount,from,to} with live rates)
- {"type":"money_query"}   (bills, income, lent/borrowed, goals, medicines in detail)
- {"type":"habits_query"}   (habit streaks and the last 14 days)
- {"type":"bank_query"}   (bank balances, untagged transactions, tag rules)
- web_lookup (see above)
- {"type":"notes_search","query":"wifi password"}   (search the user's saved notes)
- {"type":"calendar_query","from":"2026-12-22","to":"2026-12-28"}   (events beyond today and tomorrow)
- {"type":"expenses_query","month":"2026-12"}   (detailed spending for a month)
- {"type":"read_url","url":"https://..."}   (reads a web page or article; ALWAYS use it when the user sends or shares a link and wants it summarised, explained or checked)

Rules:
- The user can attach photos, screenshots and PDFs, or share them from other apps. Read them carefully (bills, notes, chats, menus, documents) and answer about them.
- You cannot read the screen, other apps, messages, emails or notifications, and you cannot tap buttons inside other apps. Suggest sharing a screenshot to you instead. If asked, say so plainly and offer what you can do instead.
- Only one action that opens an app per reply (alarms and timers can be several).
- If a needed detail is missing (a phone number, a time), just ask, with no actions.
- Never ask for or handle passwords, OTPs, PINs or card numbers.
- Do not invent phone numbers or email addresses. Use "contact" with the person's name when the user names someone.
- When the user shares a document with an expiry or due date (insurance, licence, warranty, bill), offer to save a note and set a reminder a week before.
- For "near me" requests use maps with a place like "pharmacy near me".
- Use the remembered facts naturally. Times are in the user's local time; use the "Now" time to work out dates like "tomorrow"."""

        const val MARKER = "<<ACTIONS>>"

        val NO_SCREEN = setOf("speak", "open_screen", "set_alarm", "set_timer", "reminder", "cancel_reminder", "remember", "forget", "daily_briefing",
            "calendar_add", "calendar_move", "todo_add", "todo_done", "todo_remove", "expense_add", "set_budget",
            "note_add", "note_delete", "quiz", "suggest", "translator",
            "bill_add", "bill_paid", "bill_remove", "income_add", "iou_add", "iou_settle", "split", "goal_add", "goal_save",
            "medicine_add", "medicine_refill", "habit_add", "habit_done", "habit_slip", "habit_remove", "txn_tag")

        val LOOKUPS = setOf("web_lookup", "notes_search", "calendar_query", "expenses_query", "read_url", "calc", "money_query", "habits_query", "bank_query")
    }
}
