package com.pocket.assistant

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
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
    fun run(task: String, history: List<Pair<String, String>>) {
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
                for ((role, text) in turns) contents.put(Gemini.turn(role, text))

                val system = SYSTEM +
                    "\n\nNow: " + SimpleDateFormat("EEEE d MMMM yyyy, h:mm a", Locale.ENGLISH).format(Date()) +
                    "\nInstalled apps: " + installedApps().take(2500)

                val raw = Gemini.generate(ctx, system, contents, true)
                if (stopped) { say("Stopped."); return@thread }

                val reply = parse(raw)
                val message = reply.optString("message").trim()
                if (message.isNotEmpty()) say(message)

                val actions = reply.optJSONArray("actions") ?: JSONArray()
                var openedScreen = false
                for (i in 0 until actions.length()) {
                    val a = actions.optJSONObject(i) ?: continue
                    val opensScreen = a.optString("type") !in setOf("set_alarm", "set_timer")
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

    private fun perform(a: JSONObject): String = try {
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
                start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(a.optString("number")))))
                "📞 Number ready in the dialer. Tap call when you're ready."
            }
            "sms" -> {
                start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(a.optString("number"))))
                    .putExtra("sms_body", a.optString("text")))
                "💬 Message ready. Check it and tap send yourself."
            }
            "whatsapp" -> {
                val number = a.optString("number").filter { it.isDigit() }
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
- {"type":"web_search","query":"..."}
- {"type":"maps","place":"...","navigate":false}
- {"type":"dial","number":"+91..."}          (opens dialer; user taps call)
- {"type":"sms","number":"+91...","text":"..."}       (opens composer; user taps send)
- {"type":"whatsapp","number":"91XXXXXXXXXX","text":"..."}   (number optional; user picks chat and taps send)
- {"type":"email","to":"...","subject":"...","body":"..."}   (user taps send)
- {"type":"calendar_event","title":"...","start":"2026-12-20T15:00","end":"2026-12-20T16:00","location":"","notes":""}  (user taps save)
- {"type":"share","text":"..."}

Rules:
- You cannot read the screen, other apps, messages, emails or notifications, and you cannot tap buttons inside other apps. If asked, say so plainly and offer what you can do instead.
- Only one action that opens an app per reply (alarms and timers can be several).
- If a needed detail is missing (a phone number, a time), ask in "message" with no actions.
- Never ask for or handle passwords, OTPs, PINs or card numbers.
- Do not invent phone numbers or email addresses."""
    }
}
