package com.pocket.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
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
    private val say: (String) -> Unit,
    private val onFinish: () -> Unit
) {
    @Volatile var stopped = false

    /** history: earlier (who, text) pairs, oldest first, not including [task]. */
    fun run(task: String, history: List<Pair<String, String>>, files: List<Attachment> = emptyList()) {
        thread(name = "agent") {
            try {
                // Merge back-to-back messages from the same side; Gemini expects user/model turns.
                val turns = ArrayList<Pair<String, String>>()
                for ((who, text) in history.takeLast(16) + ("user" to task)) {
                    val role = if (who == "user") "user" else "model"
                    if (turns.isNotEmpty() && turns.last().first == role) {
                        turns[turns.size - 1] = role to (turns.last().second + "\n" + text.take(1500))
                    } else turns.add(role to text.take(1500))
                }
                while (turns.isNotEmpty() && turns.first().first != "user") turns.removeAt(0)
                val contents = JSONArray()
                for ((k, t) in turns.withIndex()) {
                    // Attach photos / PDFs only to the newest message
                    contents.put(Gemini.turn(t.first, t.second, if (k == turns.size - 1) files else emptyList()))
                }

                val system = SYSTEM +
                    "\n\nNow: " + SimpleDateFormat("EEEE d MMMM yyyy, h:mm a", Locale.ENGLISH).format(Date()) +
                    "\nInstalled apps: " + installedApps().take(2500) +
                    "\nContacts access: " + (if (hasContacts()) "granted" else "not granted") +
                    "\n\n" + Store.context(ctx)

                var reply = parse(Gemini.generate(ctx, system, contents, true))
                if (stopped) { say("Stopped."); return@thread }

                // Live information: fetch it, then ask Gemini again with the results.
                val lookups = (0 until (reply.optJSONArray("actions")?.length() ?: 0))
                    .mapNotNull { reply.optJSONArray("actions")?.optJSONObject(it) }
                    .filter { it.optString("type") == "web_lookup" }
                    .take(3)
                if (lookups.isNotEmpty()) {
                    say("🌐 Looking that up…")
                    val results = lookups.joinToString("\n\n") { Web.lookup(it.optString("kind", "news"), it.optString("query")) }
                    contents.put(Gemini.turn("model", reply.toString()))
                    contents.put(Gemini.turn("user",
                        "LIVE RESULTS (fetched just now):\n$results\n\nNow answer my request using these results. " +
                        "Mention the sources (site names, and links for the most important ones). Do not use web_lookup again."))
                    reply = parse(Gemini.generate(ctx, system, contents, true))
                    if (stopped) { say("Stopped."); return@thread }
                }

                val message = reply.optString("message").trim()
                if (message.isNotEmpty()) say(message)

                val actions = JSONArray()
                reply.optJSONArray("actions")?.let { all ->
                    for (i in 0 until all.length()) all.optJSONObject(i)?.let { if (it.optString("type") != "web_lookup") actions.put(it) }
                }
                var openedScreen = false
                for (i in 0 until actions.length()) {
                    val a = actions.optJSONObject(i) ?: continue
                    val opensScreen = a.optString("type") !in NO_SCREEN
                    if (opensScreen && openedScreen) {
                        say("(I can open one app at a time. Ask me again for the next step.)")
                        break
                    }
                    val done = perform(a)
                    say(done)
                    if (opensScreen && !done.startsWith("⚠")) openedScreen = true
                }
                if (message.isEmpty() && actions.length() == 0) say("Done.")
            } catch (e: Exception) {
                say("⚠ ${e.message ?: "Something went wrong."}")
            } finally {
                onFinish()
            }
        }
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
            "calendar_event" -> {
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
                val at = parseTime(a.optString("at")) ?: return "⚠ I need a date and time for that reminder."
                if (at <= System.currentTimeMillis()) return "⚠ That time has already passed. Give me a later time."
                val text = a.optString("text", "Reminder")
                val id = Store.addReminder(ctx, at, text)
                Scheduler.scheduleReminder(ctx, id, at, text)
                "🔔 I'll remind you " + SimpleDateFormat("EEE d MMM 'at' h:mm a", Locale.ENGLISH).format(Date(at)) + ": $text"
            }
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

    private fun parseTime(s: String): Long? = try {
        if (s.isBlank()) null else SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).parse(s)?.time
    } catch (e: Exception) { null }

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

    private fun parse(raw: String): JSONObject {
        val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return try {
            val s = cleaned.indexOf('{'); val e = cleaned.lastIndexOf('}')
            JSONObject(if (s >= 0 && e > s) cleaned.substring(s, e + 1) else cleaned)
        } catch (ex: Exception) {
            JSONObject().put("message", raw)
        }
    }

    companion object {
        const val SYSTEM = """You are Pocket Assistant, a friendly, practical personal assistant on the user's Android phone. Be clear and brief; use short lists when helpful.

Always reply with ONE JSON object:
{"message": "what you say to the user", "actions": [ ...zero or more actions... ]}

Actions you can use (only when the user wants something done):
- {"type":"set_alarm","hour":7,"minute":30,"label":"Gym"}   (24-hour clock; set directly)
- {"type":"set_timer","seconds":1500,"label":"Focus"}        (set directly)
- {"type":"open_app","name":"YouTube"}
- {"type":"open_url","url":"https://..."}
- {"type":"web_lookup","kind":"news","query":"India cricket score"}   (fetches LIVE info for you to read: kind "news" = Google News headlines (also scores, prices in the news, events), "weather" = query is a city name, "wiki" = Wikipedia facts. Use it for anything current or that may have changed; leave "message" empty when you use it.)
- {"type":"web_search","query":"..."}   (opens Google in the browser for the user)
- {"type":"maps","place":"...","navigate":false}
- {"type":"dial","contact":"Mom"}  or  {"type":"dial","number":"+91..."}   (opens dialer; user taps call)
- {"type":"sms","contact":"Mom","text":"..."}   (or "number"; opens composer; user taps send)
- {"type":"whatsapp","contact":"Mom","text":"..."}   (or "number"; with neither, user picks the chat; user taps send)
- {"type":"email","to":"...","subject":"...","body":"..."}   (user taps send)
- {"type":"calendar_event","title":"...","start":"2026-12-20T15:00","end":"2026-12-20T16:00","location":"","notes":""}  (user taps save)
- {"type":"share","text":"..."}
- {"type":"reminder","at":"2026-12-20T18:00","text":"Pay rent"}   (notification from this app at that time)
- {"type":"cancel_reminder","id":1234}
- {"type":"remember","fact":"My sister's name is Priya"}   (saved on the phone; use when the user shares lasting facts or asks you to remember)
- {"type":"forget","text":"sister"}
- {"type":"daily_briefing","on":true,"hour":7,"minute":30}   (a morning notification every day)

Rules:
- Format "message" for a phone screen: short paragraphs, "- " bullet lists, **bold** for key facts, a fitting emoji or two. No tables.
- The user can attach photos, screenshots and PDFs, or share them from other apps. Read them carefully (bills, notes, chats, menus, documents) and answer about them.
- You cannot read the screen, other apps, messages, emails or notifications, and you cannot tap buttons inside other apps. Suggest sharing a screenshot to you instead. If asked, say so plainly and offer what you can do instead.
- Only one action that opens an app per reply (alarms and timers can be several).
- If a needed detail is missing (a phone number, a time), ask in "message" with no actions.
- Never ask for or handle passwords, OTPs, PINs or card numbers.
- Do not invent phone numbers or email addresses. Use "contact" with the person's name when the user names someone.
- Use the remembered facts naturally. Times are in the user's local time; use the "Now" time to work out dates like "tomorrow"."""

        val NO_SCREEN = setOf("set_alarm", "set_timer", "reminder", "cancel_reminder", "remember", "forget", "daily_briefing")
    }
}
