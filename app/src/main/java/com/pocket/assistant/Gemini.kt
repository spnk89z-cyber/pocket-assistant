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

    /** ⚡ Fast mode (default): the quick Flash-Lite model with minimal thinking. Smart: full Flash. */
    fun fast(ctx: Context) = p(ctx).getBoolean("fast", true)
    fun setFast(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("fast", on).apply() }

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

private class GeminiHttpError(val code: Int, message: String, val raw: String) : IOException(message)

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

    /** Models that reject the thinking setting (older ones); we stop sending it to them. */
    private val noThinking = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun thinkLevel(ctx: Context, model: String): String? =
        if (model.contains("2.5") || model in noThinking) null else if (Prefs.fast(ctx)) "minimal" else "low"

    /**
     * Runs [block] with the best model. If a model is retired (404), busy (503) or out of free
     * requests (429), it moves to the next-newest free model automatically.
     */
    private fun <T> withModels(ctx: Context, block: (key: String, model: String, think: String?) -> T): T {
        val key = Prefs.apiKey(ctx)
        if (key.isBlank()) throw IOException("Add your free Gemini key first: open ⚙ Settings.")
        val user = Prefs.model(ctx)
        val chosen = if (Prefs.fast(ctx) && user == Prefs.DEFAULT_MODEL) "gemini-flash-lite-latest" else user
        val candidates = (listOf(chosen, user) + Models.fallbacks(ctx, key)).distinct().take(6)

        var last: GeminiHttpError? = null
        for (model in candidates) {
            for (attempt in 0..1) {
                val think = if (attempt == 0) thinkLevel(ctx, model) else null
                try {
                    val out = block(key, model, think)
                    Usage.record(ctx, model)
                    return out
                } catch (e: GeminiHttpError) {
                    last = e
                    if (e.code == 429) Usage.limitHit(ctx)
                    if (e.code == 400 && think != null && e.raw.contains("think", ignoreCase = true)) {
                        noThinking.add(model)      // retry this model without the thinking setting
                        continue
                    }
                    if (e.code == 404 || e.code == 429 || e.code == 503) break   // try the next model
                    throw IOException(e.message)
                }
            }
        }
        throw IOException(last?.message ?: "Gemini isn't answering right now.")
    }

    private fun open(key: String, model: String, system: String, contents: JSONArray, stream: Boolean,
                     wantJson: Boolean, think: String?, timeoutMs: Int): HttpURLConnection {
        val path = if (stream) "streamGenerateContent?alt=sse" else "generateContent"
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:$path").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = minOf(20_000, timeoutMs)
        conn.readTimeout = timeoutMs
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", key)
        val body = JSONObject()
        body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        body.put("contents", contents)
        val gen = JSONObject()
        if (wantJson) gen.put("responseMimeType", "application/json")
        if (think != null) gen.put("thinkingConfig", JSONObject().put("thinkingLevel", think))
        if (gen.length() > 0) body.put("generationConfig", gen)
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                conn.disconnect()
                throw GeminiHttpError(code, friendlyError(code, err), err)
            }
        } catch (e: java.net.UnknownHostException) {
            throw IOException("No internet. Check Wi-Fi or mobile data.")
        } catch (e: java.net.SocketTimeoutException) {
            throw IOException("Gemini took too long to answer. Check your connection and try again.")
        }
        return conn
    }

    private fun textOf(o: JSONObject): String {
        val parts = o.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.getJSONObject(i)
            if (!part.optBoolean("thought")) sb.append(part.optString("text"))
        }
        return sb.toString()
    }

    /** One complete answer (used by the morning briefing). */
    fun generate(ctx: Context, system: String, contents: JSONArray, wantJson: Boolean, timeoutMs: Int = 120_000): String =
        withModels(ctx) { key, model, think ->
            val conn = open(key, model, system, contents, false, wantJson, think, timeoutMs)
            try {
                val text = textOf(JSONObject(conn.inputStream.bufferedReader().use { it.readText() })).trim()
                if (text.isEmpty()) throw IOException("Gemini gave an empty answer. Try rewording.")
                text
            } finally { conn.disconnect() }
        }

    /** Streams the answer: [onDelta] gets the full text so far, many times a second. */
    fun stream(ctx: Context, system: String, contents: JSONArray, cancelled: () -> Boolean, onDelta: (String) -> Unit): String =
        withModels(ctx) { key, model, think ->
            val conn = open(key, model, system, contents, true, false, think, 90_000)
            val acc = StringBuilder()
            try {
                conn.inputStream.bufferedReader().use { r ->
                    while (true) {
                        if (cancelled()) break
                        val line = r.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val json = line.removePrefix("data:").trim()
                        if (json.isEmpty()) continue
                        val o = try { JSONObject(json) } catch (e: Exception) { continue }
                        val piece = textOf(o)
                        if (piece.isNotEmpty()) { acc.append(piece); onDelta(acc.toString()) }
                    }
                }
            } catch (e: java.net.SocketTimeoutException) {
                if (acc.isEmpty()) throw IOException("Gemini took too long to answer. Try again.")
            } finally { conn.disconnect() }
            if (acc.isEmpty() && !cancelled()) throw IOException("Gemini gave an empty answer. Try rewording.")
            acc.toString()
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
