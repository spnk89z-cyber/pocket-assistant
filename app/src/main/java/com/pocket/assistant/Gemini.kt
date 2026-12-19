package com.pocket.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Saved settings: the free Gemini key, the model name and the user's saved agents. */
object Prefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pocket", Context.MODE_PRIVATE)

    fun apiKey(ctx: Context): String = p(ctx).getString("key", "") ?: ""
    fun model(ctx: Context): String = p(ctx).getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
    fun save(ctx: Context, key: String, model: String) {
        p(ctx).edit().putString("key", key.trim())
            .putString("model", model.trim().ifEmpty { DEFAULT_MODEL }).apply()
    }

    /** Agents are stored as a JSON array of {name, task}. */
    fun agents(ctx: Context): JSONArray {
        val raw = p(ctx).getString("agents", null)
        return if (raw == null) defaultAgents() else try { JSONArray(raw) } catch (e: Exception) { defaultAgents() }
    }
    fun saveAgents(ctx: Context, a: JSONArray) { p(ctx).edit().putString("agents", a.toString()).apply() }

    private fun defaultAgents() = JSONArray()
        .put(JSONObject().put("name", "Morning alarm").put("task", "Set an alarm for 7:00 AM labelled Wake up."))
        .put(JSONObject().put("name", "Focus 25 min").put("task", "Start a 25 minute timer labelled Focus, and give me one short tip for staying focused."))
        .put(JSONObject().put("name", "Plan my day").put("task", "Help me plan today. Ask me what I need to get done, then turn it into a simple time-blocked schedule. Offer to set alarms for the key times."))

    const val DEFAULT_MODEL = "gemini-flash-latest"
}

/** Talks to Google's Gemini API (free tier) over Wi-Fi or mobile data. */
object Gemini {

    fun turn(role: String, text: String): JSONObject =
        JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text)))

    fun generate(ctx: Context, system: String, contents: JSONArray, wantJson: Boolean, timeoutMs: Int = 120_000): String {
        val key = Prefs.apiKey(ctx)
        if (key.isBlank()) throw IOException("Add your free Gemini key first: tap Settings.")
        val model = Prefs.model(ctx)

        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = minOf(30_000, timeoutMs)
            conn.readTimeout = timeoutMs
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", key)

            val body = JSONObject()
            body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            body.put("contents", contents)
            if (wantJson) body.put("generationConfig", JSONObject().put("responseMimeType", "application/json"))

            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IOException(friendlyError(code, text))

            val candidates = JSONObject(text).optJSONArray("candidates")
            if (candidates == null || candidates.length() == 0) throw IOException("Gemini gave no answer. Try rewording.")
            val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts")
                ?: throw IOException("Gemini gave an empty answer. Try rewording.")
            val sb = StringBuilder()
            for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
            return sb.toString().trim()
        } catch (e: java.net.UnknownHostException) {
            throw IOException("No internet. Check Wi-Fi or mobile data.")
        } finally {
            conn.disconnect()
        }
    }

    private fun friendlyError(code: Int, body: String): String {
        val msg = try { JSONObject(body).optJSONObject("error")?.optString("message") ?: "" } catch (e: Exception) { "" }
        return when (code) {
            429 -> "Free limit reached for now. Wait a minute (or until tomorrow) and try again."
            400, 401, 403 -> "Gemini refused the request. Check your key in Settings. ($msg)"
            404 -> "Model not found. Open Settings and try another model name, e.g. gemini-flash-lite-latest. ($msg)"
            else -> "Gemini error $code. $msg"
        }
    }
}
