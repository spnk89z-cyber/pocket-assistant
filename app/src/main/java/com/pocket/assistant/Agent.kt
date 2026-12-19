package com.pocket.assistant

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * Runs one task: looks at the screen, asks Gemini for the next step, does it, and repeats.
 * Risky taps (send, pay, delete, post...) always need the user's "Yes" on screen.
 */
class Agent(
    private val ctx: Context,
    private val say: (String) -> Unit,
    private val onFinish: () -> Unit
) {
    @Volatile var stopped = false

    fun run(task: String, recentChat: String) {
        thread(name = "agent") {
            val svc = AssistantService.instance
            var actedOnPhone = false
            try {
                if (svc == null) {
                    chatOnly(task, recentChat)
                } else {
                    actedOnPhone = loop(svc, task, recentChat)
                }
            } catch (e: Exception) {
                say("⚠ ${e.message ?: "Something went wrong."}")
            } finally {
                svc?.hideStop()
                if (actedOnPhone) bringAppBack()
                onFinish()
            }
        }
    }

    private fun chatOnly(task: String, recentChat: String) {
        val prompt = if (recentChat.isBlank()) task else "Recent conversation:\n$recentChat\n\nUser: $task"
        say(Gemini.generate(ctx, CHAT_SYSTEM, JSONArray().put(Gemini.turn("user", prompt)), false))
    }

    private fun loop(svc: AssistantService, task: String, recentChat: String): Boolean {
        svc.showStop { stopped = true }
        val history = StringBuilder()
        val apps = svc.installedApps().take(3000)
        var acted = false

        for (step in 1..MAX_STEPS) {
            if (stopped) { say("Stopped."); return acted }
            Thread.sleep(if (step == 1) 300L else 1500L)

            val screen = svc.screenDump()
            val prompt = buildString {
                if (recentChat.isNotBlank()) append("RECENT CHAT:\n$recentChat\n\n")
                append("TASK: $task\n\n")
                append("INSTALLED APPS: $apps\n\n")
                append("STEPS SO FAR:\n").append(if (history.isEmpty()) "(none)\n" else history).append("\n")
                append("CURRENT SCREEN:\n$screen\n")
                append("Reply with the single next action as JSON.")
            }
            val raw = Gemini.generate(ctx, AGENT_SYSTEM, JSONArray().put(Gemini.turn("user", prompt)), true)
            if (stopped) { say("Stopped."); return acted }

            val a = parse(raw)
            val action = a.optString("action")
            val id = a.optInt("id", -1)
            var result: String

            when (action) {
                "reply", "done" -> { say(a.optString("message", "Done.")); return acted }
                "ask_user" -> { say("❓ " + a.optString("question", "What should I do next?")); return acted }

                "open_app" -> {
                    val name = a.optString("name")
                    val opened = svc.openApp(name)
                    result = if (opened != null) "opened $opened" else "no app called \"$name\""
                    if (opened != null) say("▶ Opening $opened")
                    acted = true
                }
                "tap" -> {
                    val label = svc.labelOf(id)
                    if (RISKY.containsMatchIn(label) || a.optBoolean("needs_confirmation")) {
                        say("⏸ Waiting for your OK: tap \"$label\"")
                        if (!svc.askConfirm(a.optString("confirm_text").ifBlank { "Tap \"$label\"" })) {
                            say("You said no, so I stopped there."); return acted
                        }
                    }
                    result = if (svc.tap(id)) "tapped [$id] \"$label\"" else "could not tap [$id]"
                    acted = true
                }
                "type" -> {
                    val text = a.optString("text")
                    result = if (svc.isPassword(id) || looksSecret(text)) {
                        say("🔒 I don't type passwords, OTPs or card numbers. Please enter that yourself, then ask me to continue.")
                        return acted
                    } else if (svc.type(id, text)) "typed \"$text\" into [$id]" else "could not type into [$id]"
                    acted = true
                }
                "scroll" -> {
                    val down = a.optString("direction", "down") != "up"
                    result = if (svc.scroll(id, down)) "scrolled ${if (down) "down" else "up"}" else "could not scroll"
                    acted = true
                }
                "back" -> { svc.back(); result = "pressed back"; acted = true }
                "home" -> { svc.home(); result = "went to home screen"; acted = true }
                "wait" -> { Thread.sleep(2500); result = "waited" }
                else -> result = "unknown action \"$action\" (use one from the list)"
            }
            history.append("$step. ${a.optString("thought").take(120)} -> $result\n")
        }
        say("I've used $MAX_STEPS steps without finishing, so I stopped. Try splitting the task into smaller ones.")
        return acted
    }

    private fun parse(raw: String): JSONObject {
        val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return try {
            val start = cleaned.indexOf('{'); val end = cleaned.lastIndexOf('}')
            JSONObject(if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned)
        } catch (e: Exception) {
            JSONObject().put("action", "reply").put("message", raw)
        }
    }

    private fun looksSecret(text: String): Boolean {
        val digits = text.filter { it.isDigit() }
        return Regex("^\\d{4,8}$").matches(text.trim()) || digits.length in 13..19 && digits.length >= text.trim().length - 4
    }

    private fun bringAppBack() {
        val i = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        ctx.startActivity(i)
    }

    companion object {
        const val MAX_STEPS = 30

        val RISKY = Regex(
            "\\b(send|pay|payment|buy|purchase|order|checkout|confirm|delete|remove|transfer|post|publish|submit|book|subscribe|install|uninstall|allow|call|share|block|report|unfollow|sign out|log out)\\b",
            RegexOption.IGNORE_CASE
        )

        const val CHAT_SYSTEM = """You are Pocket Assistant, a friendly, practical personal assistant on the user's Android phone. Answer clearly and briefly. Phone control is currently OFF, so you cannot tap or open apps. If the user asks you to do something on the phone, tell them to tap the "Phone control" button at the top and switch on Pocket Assistant in Accessibility settings."""

        const val AGENT_SYSTEM = """You are Pocket Assistant, an agent that operates the user's Android phone to finish their TASK.
Each turn you get the TASK, the steps so far and the CURRENT SCREEN as a numbered list like [7] Button "Send" (tap).
Reply with ONLY one JSON object for the single next action:
{"thought": "short reason", "action": "...", ...fields}

Actions:
- {"action":"reply","message":"..."}  answer without touching the phone (questions, chat, advice). Use this if the task needs no phone action.
- {"action":"open_app","name":"WhatsApp"}  open an installed app by name. Prefer this over hunting on the home screen.
- {"action":"tap","id":7,"needs_confirmation":false,"confirm_text":""}
- {"action":"type","id":3,"text":"hello"}  types into an editable field (replaces its text).
- {"action":"scroll","id":5,"direction":"down"}  id may be -1 to scroll the main list.
- {"action":"back"} / {"action":"home"} / {"action":"wait"}
- {"action":"ask_user","question":"..."}  when you need information or a choice from the user.
- {"action":"done","message":"..."}  task finished; summarise what you did or found.

Rules:
- Before any tap that sends a message, pays, buys, books, deletes, posts, calls, shares or changes an account setting, set "needs_confirmation": true and put a clear one-line description in "confirm_text" (e.g. "Send 'Running late' to Mom on WhatsApp").
- Never type passwords, OTP codes, PINs, card or bank numbers. Use ask_user to have the user enter them.
- Never install apps, grant permissions or change security settings.
- Only do what the task asks. Do not reply to or forward messages unless asked.
- If the screen does not change after the same action twice, try another way; if still stuck, use ask_user.
- When reading information for the user, include the actual details in the done message."""
    }
}
