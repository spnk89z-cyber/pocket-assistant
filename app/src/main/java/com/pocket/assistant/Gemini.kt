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
    fun setModel(ctx: Context, model: String) { p(ctx).edit().putString("model", model).apply() }

    fun modelCache(ctx: Context): Pair<Long, String> =
        p(ctx).getLong("models_at", 0L) to (p(ctx).getString("models", "") ?: "")
    fun setModelCache(ctx: Context, list: List<String>) {
        p(ctx).edit().putLong("models_at", System.currentTimeMillis()).putString("models", list.joinToString(",")).apply()
    }

    /** Agents are stored as a JSON array of {name, task}. */
    fun agents(ctx: Context): JSONArray {
        val raw = p(ctx).getString("agents", null)
        return if (raw == null) defaultAgents() else try { JSONArray(raw) } catch (e: Exception) { defaultAgents() }
    }
    fun saveAgents(ctx: Context, a: JSONArray) { p(ctx).edit().putString("agents", a.toString()).apply() }

    private fun defaultAgents() = JSONArray()
        .put(JSONObject().put("name", "Morning alarm").put("task", "Set an alarm for 7:00 AM labelled Wake up."))
        .put(JSONObject().put("name", "Today's news").put("task", "Look up today's top news in India and give me the 5 most important headlines in one line each, with sources."))
        .put(JSONObject().put("name", "Weather").put("task", "Look up today's weather for my city (use what you remember about where I live, or ask me) and tell me whether I need an umbrella."))
        .put(JSONObject().put("name", "Focus 25 min").put("task", "Start a 25 minute timer labelled Focus, and give me one short tip for staying focused."))
        .put(JSONObject().put("name", "Plan my day").put("task", "Help me plan today. Ask me what I need to get done, then turn it into a simple time-blocked schedule. Offer to set alarms for the key times."))

    /** "latest" alias: Google moves it to each new Flash release. */
    const val DEFAULT_MODEL = "gemini-flash-latest"
}

/** A photo, screenshot or PDF sent along with a message. */
class Attachment(val mime: String, val base64: String, val label: String)

private class GeminiHttpError(val code: Int, message: String) : IOException(message)

/** Talks to Google's Gemini API (free tier) over Wi-Fi or mobile data. */
object Gemini {

    fun turn(role: String, text: String, files: List<Attachment> = emptyList()): JSONObject {
        val parts = JSONArray()
        for (f in files) {
            parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", f.mime).put("data", f.base64)))
        }
        parts.put(JSONObject().put("text", text))
        return JSONObject().put("role", role).put("parts", parts)
    }

    /**
     * Sends the request. If the chosen model is retired (404), busy (503) or out of free
     * requests (429), it automatically tries the next-newest free Flash model.
     */
    fun generate(ctx: Context, system: String, contents: JSONArray, wantJson: Boolean, timeoutMs: Int = 120_000): String {
        val key = Prefs.apiKey(ctx)
        if (key.isBlank()) throw IOException("Add your free Gemini key first: tap ⚙.")
        val chosen = Prefs.model(ctx)
        val candidates = (listOf(chosen) + Models.fallbacks(ctx, key)).distinct().take(6)

        var last: GeminiHttpError? = null
        for (model in candidates) {
            try {
                val out = call(key, model, system, contents, wantJson, timeoutMs)
                if (model != chosen && last?.code == 404) Prefs.setModel(ctx, model)   // old one was retired
                return out
            } catch (e: GeminiHttpError) {
                last = e
                if (e.code != 404 && e.code != 429 && e.code != 503) throw IOException(e.message)
            }
        }
        throw IOException(last?.message ?: "Gemini isn't answering right now.")
    }

    private fun call(key: String, model: String, system: String, contents: JSONArray, wantJson: Boolean, timeoutMs: Int): String {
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
            if (code !in 200..299) throw GeminiHttpError(code, friendlyError(code, text))

            val candidates = JSONObject(text).optJSONArray("candidates")
            if (candidates == null || candidates.length() == 0) throw IOException("Gemini gave no answer. Try rewording.")
            val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts")
                ?: throw IOException("Gemini gave an empty answer. Try rewording.")
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                if (!part.optBoolean("thought")) sb.append(part.optString("text"))
            }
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
            429 -> "Free limit reached for now on every model I tried. Wait a minute (or until tomorrow) and try again."
            400, 401, 403 -> "Gemini refused the request. Check your key in ⚙ Settings. ($msg)"
            404 -> "Model not found. ($msg)"
            413 -> "That file is too big. Try a smaller photo or a shorter PDF."
            503 -> "Gemini is busy right now. Try again in a moment."
            else -> "Gemini error $code. $msg"
        }
    }
}

/** Finds the newest free Flash models from Google, so the app stays up to date by itself. */
object Models {
    private val SKIP = listOf("image", "tts", "live", "audio", "transcribe", "translate", "embedding",
        "omni", "computer", "robotics", "exp", "research", "veo", "lyria", "imagen", "gemma", "learnlm")

    fun fallbacks(ctx: Context, key: String): List<String> {
        val (at, cached) = Prefs.modelCache(ctx)
        val fresh = System.currentTimeMillis() - at < 3L * 24 * 3600 * 1000
        val list = if (fresh && cached.isNotBlank()) cached.split(",")
                   else try { discover(key).also { Prefs.setModelCache(ctx, it) } }
                        catch (e: Exception) { if (cached.isNotBlank()) cached.split(",") else emptyList() }
        return list + listOf("gemini-flash-latest", "gemini-flash-lite-latest")
    }

    /** Asks Google which models this key can use; newest stable Flash first, then Flash-Lite. */
    fun discover(key: String): List<String> {
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("x-goog-api-key", key)
            if (conn.responseCode != 200) throw IOException("models ${conn.responseCode}")
            val arr = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONArray("models") ?: JSONArray()
            val found = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                val name = m.optString("name").removePrefix("models/")
                val methods = m.optJSONArray("supportedGenerationMethods")?.toString() ?: ""
                if (!name.startsWith("gemini-") || !name.contains("flash") || !methods.contains("generateContent")) continue
                if (name.endsWith("-latest") || SKIP.any { name.contains(it) }) continue
                found.add(name)
            }
            fun version(n: String) = Regex("gemini-(\\d+(?:\\.\\d+)?)").find(n)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
            return found.sortedWith(
                compareByDescending<String> { version(it) }
                    .thenBy { if (it.contains("lite")) 1 else 0 }
                    .thenBy { if (it.contains("preview")) 1 else 0 }
                    .thenBy { it.length }
            ).take(8)
        } finally {
            conn.disconnect()
        }
    }
}
