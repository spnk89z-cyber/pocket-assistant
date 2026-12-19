package com.pocket.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/** Lists, expenses, notes, chat history and your profile, all stored only on this phone. */
object Data {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pocket_data", Context.MODE_PRIVATE)
    private fun arr(ctx: Context, key: String): JSONArray =
        try { JSONArray(p(ctx).getString(key, "[]")) } catch (e: Exception) { JSONArray() }
    private fun put(ctx: Context, key: String, a: JSONArray) { p(ctx).edit().putString(key, a.toString()).apply() }
    private fun list(a: JSONArray): MutableList<JSONObject> = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.toMutableList()
    private fun save(ctx: Context, key: String, l: List<JSONObject>) = put(ctx, key, JSONArray().also { a -> l.forEach { a.put(it) } })
    fun newId(): Long = System.currentTimeMillis() * 100 + Random.nextInt(100)

    // ---------------- To-do and shopping lists: {id, list, text, done, due}
    fun todos(ctx: Context): List<JSONObject> = list(arr(ctx, "todos"))
    fun listNames(ctx: Context): List<String> =
        (listOf("To-do", "Shopping") + todos(ctx).map { it.optString("list") }).filter { it.isNotBlank() }.distinct()

    fun addTodo(ctx: Context, listName: String, text: String, due: Long = 0L) {
        val l = list(arr(ctx, "todos"))
        val name = normaliseList(listName)
        if (l.any { it.optString("list") == name && it.optString("text").equals(text.trim(), true) && !it.optBoolean("done") }) return
        l.add(JSONObject().put("id", newId()).put("list", name).put("text", text.trim()).put("done", false).put("due", due))
        save(ctx, "todos", l)
    }
    fun setDone(ctx: Context, id: Long, done: Boolean) {
        val l = list(arr(ctx, "todos")); l.find { it.optLong("id") == id }?.put("done", done); save(ctx, "todos", l)
    }
    fun removeTodo(ctx: Context, id: Long) = save(ctx, "todos", list(arr(ctx, "todos")).filter { it.optLong("id") != id })
    fun clearDone(ctx: Context, listName: String) =
        save(ctx, "todos", list(arr(ctx, "todos")).filter { !(it.optString("list") == listName && it.optBoolean("done")) })
    fun findTodo(ctx: Context, text: String): JSONObject? {
        val t = text.trim().lowercase()
        val l = todos(ctx).sortedBy { it.optBoolean("done") }
        return l.find { it.optString("text").lowercase() == t } ?: l.find { it.optString("text").lowercase().contains(t) || t.contains(it.optString("text").lowercase()) }
    }
    fun normaliseList(name: String): String {
        val n = name.trim().ifBlank { "To-do" }
        return when (n.lowercase()) {
            "todo", "to-do", "to do", "tasks", "task" -> "To-do"
            "shopping", "grocery", "groceries", "shopping list" -> "Shopping"
            else -> n.replaceFirstChar { it.uppercase() }
        }
    }

    // ---------------- Expenses: {id, amount, merchant, category, date, note}
    val CATEGORIES = listOf("Food", "Groceries", "Transport", "Shopping", "Bills", "Health", "Entertainment", "Education", "Travel", "Other")

    fun expenses(ctx: Context): List<JSONObject> = list(arr(ctx, "expenses")).sortedByDescending { it.optLong("date") }
    fun addExpense(ctx: Context, amount: Double, merchant: String, category: String, date: Long, note: String = "") {
        val l = list(arr(ctx, "expenses"))
        val cat = CATEGORIES.find { it.equals(category.trim(), true) } ?: "Other"
        l.add(JSONObject().put("id", newId()).put("amount", amount).put("merchant", merchant.trim().ifBlank { "Expense" })
            .put("category", cat).put("date", date).put("note", note))
        save(ctx, "expenses", l)
    }
    fun removeExpense(ctx: Context, id: Long) = save(ctx, "expenses", list(arr(ctx, "expenses")).filter { it.optLong("id") != id })

    fun monthRange(year: Int, month0: Int): Pair<Long, Long> {
        val c = Calendar.getInstance().apply { clear(); set(year, month0, 1) }
        val start = c.timeInMillis; c.add(Calendar.MONTH, 1)
        return start to c.timeInMillis
    }
    fun monthExpenses(ctx: Context, year: Int, month0: Int): List<JSONObject> {
        val (s, e) = monthRange(year, month0)
        return expenses(ctx).filter { it.optLong("date") in s until e }
    }
    fun byCategory(items: List<JSONObject>): List<Pair<String, Double>> =
        items.groupBy { it.optString("category") }.map { (k, v) -> k to v.sumOf { it.optDouble("amount") } }.sortedByDescending { it.second }

    fun budget(ctx: Context): Double = p(ctx).getFloat("budget", 0f).toDouble()
    fun setBudget(ctx: Context, amount: Double) { p(ctx).edit().putFloat("budget", amount.toFloat()).apply() }

    fun money(v: Double): String = "₹" + String.format(Locale("en", "IN"), "%,.0f", v)

    fun expensesSummary(ctx: Context, year: Int, month0: Int): String {
        val items = monthExpenses(ctx, year, month0)
        val label = SimpleDateFormat("MMMM yyyy", Locale.ENGLISH).format(Date(monthRange(year, month0).first))
        if (items.isEmpty()) return "No expenses logged for $label."
        val fmt = SimpleDateFormat("d MMM", Locale.ENGLISH)
        val sb = StringBuilder("Expenses for $label: total ${money(items.sumOf { it.optDouble("amount") })}")
        if (budget(ctx) > 0) sb.append(" (budget ${money(budget(ctx))})")
        sb.append("\nBy category: ").append(byCategory(items).joinToString { "${it.first} ${money(it.second)}" })
        sb.append("\nItems:\n")
        items.take(60).forEach { sb.append("- ${fmt.format(Date(it.optLong("date")))}: ${money(it.optDouble("amount"))} ${it.optString("merchant")} (${it.optString("category")})\n") }
        return sb.toString()
    }

    // ---------------- Notes: {id, text, created}
    fun notes(ctx: Context): List<JSONObject> = list(arr(ctx, "notes")).sortedByDescending { it.optLong("created") }
    fun addNote(ctx: Context, text: String) {
        val l = list(arr(ctx, "notes"))
        l.add(JSONObject().put("id", newId()).put("text", text.trim()).put("created", System.currentTimeMillis()))
        save(ctx, "notes", l)
    }
    fun removeNote(ctx: Context, id: Long) = save(ctx, "notes", list(arr(ctx, "notes")).filter { it.optLong("id") != id })
    fun deleteNoteMatching(ctx: Context, text: String): Boolean {
        val n = searchNotes(ctx, text).firstOrNull() ?: return false
        removeNote(ctx, n.optLong("id")); return true
    }
    fun searchNotes(ctx: Context, query: String): List<JSONObject> {
        val words = query.lowercase().split(Regex("\\W+")).filter { it.length > 2 }
        val all = notes(ctx)
        if (words.isEmpty()) return all.take(15)
        return all.map { n -> n to words.count { n.optString("text").lowercase().contains(it) } }
            .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }.take(15)
    }

    // ---------------- Chat history: [{id, title, updated, msgs}]
    fun chats(ctx: Context): List<JSONObject> = list(arr(ctx, "chats"))
        .sortedWith(compareByDescending<JSONObject> { it.optBoolean("pinned") }.thenByDescending { it.optLong("updated") })
    fun togglePin(ctx: Context, id: Long) {
        val l = list(arr(ctx, "chats")); l.find { it.optLong("id") == id }?.let { it.put("pinned", !it.optBoolean("pinned")) }; save(ctx, "chats", l)
    }
    fun archiveChat(ctx: Context, title: String, msgs: JSONArray) {
        if (msgs.length() == 0) return
        val l = list(arr(ctx, "chats"))
        l.add(JSONObject().put("id", newId()).put("title", title).put("updated", System.currentTimeMillis()).put("msgs", msgs))
        save(ctx, "chats", l.sortedWith(compareByDescending<JSONObject> { it.optBoolean("pinned") }.thenByDescending { it.optLong("updated") }).take(60))
    }
    fun removeChat(ctx: Context, id: Long) = save(ctx, "chats", list(arr(ctx, "chats")).filter { it.optLong("id") != id })

    // ---------------- Profile and preferences
    fun about(ctx: Context): String = p(ctx).getString("about", "") ?: ""
    fun setAbout(ctx: Context, s: String) { p(ctx).edit().putString("about", s.trim()).apply() }
    /** auto, en, hi, hinglish */
    fun language(ctx: Context): String = p(ctx).getString("lang", "auto") ?: "auto"
    fun setLanguage(ctx: Context, s: String) { p(ctx).edit().putString("lang", s).apply() }
    /** system, light, dark */
    fun theme(ctx: Context): String = p(ctx).getString("theme", "system") ?: "system"
    fun setTheme(ctx: Context, s: String) { p(ctx).edit().putString("theme", s).apply() }
    fun lockOn(ctx: Context): Boolean = p(ctx).getBoolean("lock", false)
    fun setLock(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("lock", on).apply() }
    fun city(ctx: Context): String = p(ctx).getString("city", "") ?: ""
    fun setCity(ctx: Context, s: String) { p(ctx).edit().putString("city", s).apply() }

    fun speechLocale(ctx: Context): String = Languages.speechTag(language(ctx))

    // ---------------- Personality
    fun assistantName(ctx: Context): String = (p(ctx).getString("aname", "Pocket") ?: "Pocket").ifBlank { "Pocket" }
    fun setAssistantName(ctx: Context, s: String) { p(ctx).edit().putString("aname", s.trim().take(24)).apply() }
    /** friendly, butler, concise, fun */
    fun personality(ctx: Context): String = p(ctx).getString("persona", "friendly") ?: "friendly"
    fun setPersonality(ctx: Context, s: String) { p(ctx).edit().putString("persona", s).apply() }
    fun addressAs(ctx: Context): String = p(ctx).getString("address", "") ?: ""
    fun setAddressAs(ctx: Context, s: String) { p(ctx).edit().putString("address", s.trim().take(30)).apply() }
    /** "match" (speak in the app language), en-IN, en-GB, en-US, hi-IN */
    fun voice(ctx: Context): String = p(ctx).getString("voice", "match") ?: "match"
    /** The voice actually used: "match" follows the app language. */
    fun voiceTag(ctx: Context): String {
        val v = voice(ctx)
        if (v != "match") return v
        val lang = language(ctx)
        return if (lang in listOf("auto", "en", "hinglish")) "en-IN" else Languages.speechTag(lang)
    }
    fun setVoice(ctx: Context, s: String) { p(ctx).edit().putString("voice", s).apply() }
    fun speechRate(ctx: Context): Float = p(ctx).getFloat("rate", 1.0f)
    fun setSpeechRate(ctx: Context, r: Float) { p(ctx).edit().putFloat("rate", r).apply() }

    fun personaRule(ctx: Context): String {
        val name = assistantName(ctx)
        val addr = addressAs(ctx)
        val style = when (personality(ctx)) {
            "butler" -> "Personality: a highly capable, calm and loyal personal butler-assistant with dry British wit. Polished, confident, a little playful, never rude. Anticipate needs: point out clashes, low battery, weather risks or forgotten to-dos when relevant. Keep it brief and elegant."
            "concise" -> "Personality: ultra-concise. Answer in as few words as possible, no small talk."
            "fun" -> "Personality: cheerful, playful and encouraging, with light jokes and emojis, while still being genuinely helpful."
            else -> "Personality: warm, friendly and practical."
        }
        return "Your name is $name. $style" + if (addr.isNotBlank()) " Address the user as \"$addr\" now and then." else ""
    }

    /** Battery, charging and network, for a more aware assistant. */
    fun deviceStatus(ctx: Context): String = try {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        val level = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val net = when {
            caps == null -> "offline"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
            else -> "online"
        }
        "Phone status: battery $level%" + (if (charging) " (charging)" else "") + ", $net"
    } catch (e: Exception) { "" }

    /** Small always-included summary (the rest is looked up only when needed). */
    fun context(ctx: Context): String {
        val sb = StringBuilder()
        about(ctx).takeIf { it.isNotBlank() }?.let { sb.append("About the user / how to reply: $it\n") }
        city(ctx).takeIf { it.isNotBlank() }?.let { sb.append("User's approximate location: $it\n") }
        val pending = todos(ctx).filter { !it.optBoolean("done") }
        sb.append("Pending list items (${pending.size}):")
        if (pending.isEmpty()) sb.append(" none")
        val dfmt = SimpleDateFormat("EEE d MMM h:mm a", Locale.ENGLISH)
        pending.take(25).forEach {
            sb.append("\n- [${it.optString("list")}] ${it.optString("text")}")
            if (it.optLong("due") > 0) sb.append(" (due ${dfmt.format(Date(it.optLong("due")))})")
        }
        val now = Calendar.getInstance()
        val month = monthExpenses(ctx, now.get(Calendar.YEAR), now.get(Calendar.MONTH))
        sb.append("\nSpent this month: ${money(month.sumOf { it.optDouble("amount") })}")
        if (budget(ctx) > 0) sb.append(" of ${money(budget(ctx))} budget")
        sb.append("\nSaved notes: ${notes(ctx).size} (use notes_search to read them)")
        return sb.toString()
    }
}
