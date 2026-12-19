package com.pocket.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.pow

/** Bills and subscriptions, income, money lent/borrowed, split bills, savings goals and medicines. */
object Money {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pocket_money", Context.MODE_PRIVATE)
    private fun list(ctx: Context, key: String): MutableList<JSONObject> = try {
        val a = JSONArray(p(ctx).getString(key, "[]")); (0 until a.length()).mapNotNull { a.optJSONObject(it) }.toMutableList()
    } catch (e: Exception) { mutableListOf() }
    private fun save(ctx: Context, key: String, l: List<JSONObject>) =
        p(ctx).edit().putString(key, JSONArray().also { a -> l.forEach { a.put(it) } }.toString()).apply()
    private val day = SimpleDateFormat("EEE d MMM", Locale.ENGLISH)
    private fun match(o: JSONObject, field: String, q: String) =
        o.optString(field).equals(q.trim(), true) || o.optString(field).lowercase().contains(q.trim().lowercase())

    // ---------------- Bills and subscriptions: {id, name, amount, cycle, next, category, remind}
    val CYCLES = listOf("weekly", "fortnightly", "monthly", "quarterly", "yearly")
    fun bills(ctx: Context) = list(ctx, "bills").sortedBy { it.optLong("next") }
    fun addBill(ctx: Context, name: String, amount: Double, cycle: String, next: Long, category: String, remind: Int = 2) {
        val l = list(ctx, "bills").filter { !it.optString("name").equals(name, true) }.toMutableList()
        l.add(JSONObject().put("id", Data.newId()).put("name", name.trim()).put("amount", amount)
            .put("cycle", if (cycle in CYCLES) cycle else "monthly").put("next", next).put("category", category).put("remind", remind))
        save(ctx, "bills", l)
    }
    fun removeBill(ctx: Context, id: Long) = save(ctx, "bills", list(ctx, "bills").filter { it.optLong("id") != id })
    fun advance(next: Long, cycle: String): Long {
        val c = Calendar.getInstance().apply { timeInMillis = next }
        when (cycle) {
            "weekly" -> c.add(Calendar.DAY_OF_YEAR, 7)
            "fortnightly" -> c.add(Calendar.DAY_OF_YEAR, 14)
            "quarterly" -> c.add(Calendar.MONTH, 3)
            "yearly" -> c.add(Calendar.YEAR, 1)
            else -> c.add(Calendar.MONTH, 1)
        }
        return c.timeInMillis
    }
    /** Marks a bill paid: logs it as an expense and moves it to its next due date. */
    fun payBill(ctx: Context, nameOrId: String): JSONObject? {
        val l = list(ctx, "bills")
        val b = l.find { it.optLong("id").toString() == nameOrId } ?: l.find { match(it, "name", nameOrId) } ?: return null
        Data.addExpense(ctx, b.optDouble("amount"), b.optString("name"), b.optString("category", "Bills"), System.currentTimeMillis(), "Recurring bill")
        b.put("next", advance(b.optLong("next"), b.optString("cycle")))
        save(ctx, "bills", l)
        return b
    }
    fun monthlyCost(b: JSONObject): Double = b.optDouble("amount") * when (b.optString("cycle")) {
        "weekly" -> 52.0 / 12; "fortnightly" -> 26.0 / 12; "quarterly" -> 1.0 / 3; "yearly" -> 1.0 / 12; else -> 1.0
    }

    // ---------------- Income: {id, amount, source, date}
    fun income(ctx: Context) = list(ctx, "income").sortedByDescending { it.optLong("date") }
    fun addIncome(ctx: Context, amount: Double, source: String, date: Long) {
        val l = list(ctx, "income"); l.add(JSONObject().put("id", Data.newId()).put("amount", amount).put("source", source.ifBlank { "Income" }).put("date", date)); save(ctx, "income", l)
    }
    fun removeIncome(ctx: Context, id: Long) = save(ctx, "income", list(ctx, "income").filter { it.optLong("id") != id })
    fun monthIncome(ctx: Context, year: Int, month0: Int): Double {
        val (s, e) = Data.monthRange(year, month0)
        return income(ctx).filter { it.optLong("date") in s until e }.sumOf { it.optDouble("amount") }
    }

    // ---------------- Lent and borrowed: {id, person, amount, direction (lent|borrowed), note, date, settled}
    fun ious(ctx: Context) = list(ctx, "ious").sortedWith(compareBy<JSONObject> { it.optBoolean("settled") }.thenByDescending { it.optLong("date") })
    fun addIou(ctx: Context, person: String, amount: Double, direction: String, note: String) {
        val l = list(ctx, "ious")
        l.add(JSONObject().put("id", Data.newId()).put("person", person.trim().replaceFirstChar { it.uppercase() }).put("amount", amount)
            .put("direction", if (direction == "borrowed") "borrowed" else "lent").put("note", note).put("date", System.currentTimeMillis()).put("settled", false))
        save(ctx, "ious", l)
    }
    fun settle(ctx: Context, person: String): Int {
        val l = list(ctx, "ious"); var n = 0
        l.filter { !it.optBoolean("settled") && match(it, "person", person) }.forEach { it.put("settled", true); n++ }
        save(ctx, "ious", l); return n
    }
    fun settleId(ctx: Context, id: Long) { val l = list(ctx, "ious"); l.find { it.optLong("id") == id }?.put("settled", true); save(ctx, "ious", l) }
    fun removeIou(ctx: Context, id: Long) = save(ctx, "ious", list(ctx, "ious").filter { it.optLong("id") != id })
    /** Net per person: positive = they owe you, negative = you owe them. */
    fun balances(ctx: Context): List<Pair<String, Double>> = ious(ctx).filter { !it.optBoolean("settled") }
        .groupBy { it.optString("person") }
        .map { (k, v) -> k to v.sumOf { if (it.optString("direction") == "lent") it.optDouble("amount") else -it.optDouble("amount") } }
        .filter { kotlin.math.abs(it.second) >= 0.5 }.sortedByDescending { kotlin.math.abs(it.second) }

    /** Splits a bill: logs your share as an expense and records what each friend owes you. */
    fun split(ctx: Context, title: String, total: Double, people: List<String>, includeMe: Boolean, shares: Map<String, Double>, category: String): String {
        val friends = people.map { it.trim() }.filter { it.isNotBlank() && !it.equals("me", true) }.distinct()
        if (friends.isEmpty() || total <= 0) return "⚠ I need the total and who to split with."
        val owed = LinkedHashMap<String, Double>()
        val fixed = shares.filterKeys { k -> friends.any { it.equals(k, true) } }
        val rest = total - fixed.values.sum()
        val equalCount = friends.count { f -> fixed.keys.none { it.equals(f, true) } } + if (includeMe) 1 else 0
        val each = if (equalCount > 0) rest / equalCount else 0.0
        friends.forEach { f -> owed[f] = fixed.entries.find { it.key.equals(f, true) }?.value ?: each }
        val mine = total - owed.values.sum()
        if (mine > 0.5) Data.addExpense(ctx, mine, title, category, System.currentTimeMillis(), "My share of a split")
        owed.forEach { (f, amt) -> if (amt > 0.5) addIou(ctx, f, amt, "lent", title) }
        return "🤝 Split ${Data.money(total)} · your share ${Data.money(mine)} · " + owed.entries.joinToString { "${it.key} owes ${Data.money(it.value)}" }
    }

    // ---------------- Savings goals: {id, name, target, saved, deadline}
    fun goals(ctx: Context) = list(ctx, "goals")
    fun addGoal(ctx: Context, name: String, target: Double, deadline: Long) {
        val l = list(ctx, "goals").filter { !it.optString("name").equals(name, true) }.toMutableList()
        l.add(JSONObject().put("id", Data.newId()).put("name", name.trim()).put("target", target).put("saved", 0.0).put("deadline", deadline)); save(ctx, "goals", l)
    }
    fun addToGoal(ctx: Context, name: String, amount: Double): JSONObject? {
        val l = list(ctx, "goals"); val g = l.find { match(it, "name", name) } ?: return null
        g.put("saved", (g.optDouble("saved") + amount).coerceAtLeast(0.0)); save(ctx, "goals", l); return g
    }
    fun addToGoalId(ctx: Context, id: Long, amount: Double) {
        val l = list(ctx, "goals"); l.find { it.optLong("id") == id }?.let { it.put("saved", (it.optDouble("saved") + amount).coerceAtLeast(0.0)) }; save(ctx, "goals", l)
    }
    fun removeGoal(ctx: Context, id: Long) = save(ctx, "goals", list(ctx, "goals").filter { it.optLong("id") != id })

    // ---------------- Medicines: {id, name, pills, perDay, start, refillDays}
    fun medicines(ctx: Context) = list(ctx, "meds")
    fun addMedicine(ctx: Context, name: String, pills: Int, perDay: Double, refillDays: Int) {
        val l = list(ctx, "meds").filter { !it.optString("name").equals(name, true) }.toMutableList()
        l.add(JSONObject().put("id", Data.newId()).put("name", name.trim()).put("pills", pills).put("perDay", perDay)
            .put("start", System.currentTimeMillis()).put("refillDays", refillDays)); save(ctx, "meds", l)
    }
    fun refill(ctx: Context, name: String, pills: Int): JSONObject? {
        val l = list(ctx, "meds"); val m = l.find { match(it, "name", name) } ?: return null
        m.put("pills", pillsLeft(m) + pills).put("start", System.currentTimeMillis()); save(ctx, "meds", l); return m
    }
    fun removeMedicine(ctx: Context, id: Long) = save(ctx, "meds", list(ctx, "meds").filter { it.optLong("id") != id })
    fun pillsLeft(m: JSONObject): Int {
        val days = ((System.currentTimeMillis() - m.optLong("start")) / 86_400_000L).toInt()
        return (m.optInt("pills") - m.optDouble("perDay", 1.0) * days).toInt().coerceAtLeast(0)
    }
    fun daysLeft(m: JSONObject): Int = (pillsLeft(m) / m.optDouble("perDay", 1.0).coerceAtLeast(0.1)).toInt()

    // ---------------- Summaries for the assistant
    fun context(ctx: Context): String {
        val sb = StringBuilder()
        val week = System.currentTimeMillis() + 7 * 86_400_000L
        val due = bills(ctx).filter { it.optLong("next") <= week }
        if (due.isNotEmpty()) sb.append("Bills due within 7 days: ").append(due.joinToString { "${it.optString("name")} ${Data.money(it.optDouble("amount"))} on ${day.format(Date(it.optLong("next")))}" }).append("\n")
        val bal = balances(ctx)
        if (bal.isNotEmpty()) sb.append("Money owed: ").append(bal.joinToString { if (it.second > 0) "${it.first} owes you ${Data.money(it.second)}" else "you owe ${it.first} ${Data.money(-it.second)}" }).append("\n")
        val low = medicines(ctx).filter { daysLeft(it) <= it.optInt("refillDays", 5) }
        if (low.isNotEmpty()) sb.append("Medicines running low: ").append(low.joinToString { "${it.optString("name")} (${daysLeft(it)} days left)" }).append("\n")
        return sb.toString().trim()
    }

    fun details(ctx: Context): String {
        val now = Calendar.getInstance()
        val sb = StringBuilder()
        sb.append("BILLS & SUBSCRIPTIONS (monthly total ${Data.money(bills(ctx).sumOf { monthlyCost(it) })}):\n")
        bills(ctx).forEach { sb.append("- ${it.optString("name")}: ${Data.money(it.optDouble("amount"))} ${it.optString("cycle")}, next ${day.format(Date(it.optLong("next")))}\n") }
        sb.append("\nINCOME this month: ${Data.money(monthIncome(ctx, now.get(Calendar.YEAR), now.get(Calendar.MONTH)))}\n")
        income(ctx).take(10).forEach { sb.append("- ${day.format(Date(it.optLong("date")))}: ${Data.money(it.optDouble("amount"))} ${it.optString("source")}\n") }
        sb.append("\nLENT / BORROWED (open):\n")
        ious(ctx).filter { !it.optBoolean("settled") }.forEach { sb.append("- ${it.optString("person")}: ${it.optString("direction")} ${Data.money(it.optDouble("amount"))} ${it.optString("note")}\n") }
        sb.append("\nSAVINGS GOALS:\n")
        goals(ctx).forEach { sb.append("- ${it.optString("name")}: ${Data.money(it.optDouble("saved"))} of ${Data.money(it.optDouble("target"))}" + (if (it.optLong("deadline") > 0) " by ${day.format(Date(it.optLong("deadline")))}" else "") + "\n") }
        sb.append("\nMEDICINES:\n")
        medicines(ctx).forEach { sb.append("- ${it.optString("name")}: ${pillsLeft(it)} left, ${daysLeft(it)} days\n") }
        return sb.toString()
    }

    // ---------------- Exact calculators (so numbers are never guessed)
    fun calc(a: JSONObject): String = try {
        when (a.optString("kind")) {
            "emi" -> {
                val p = a.optDouble("principal"); val r = a.optDouble("rate") / 12 / 100; val n = a.optInt("months")
                val emi = if (r == 0.0) p / n else p * r * (1 + r).pow(n) / ((1 + r).pow(n) - 1)
                "EMI for ${Data.money(p)} at ${a.optDouble("rate")}% for $n months: ${Data.money(emi)} per month; total interest ${Data.money(emi * n - p)}; total paid ${Data.money(emi * n)}."
            }
            "sip" -> {
                val m = a.optDouble("monthly"); val r = a.optDouble("rate") / 12 / 100; val n = a.optInt("months")
                val fv = if (r == 0.0) m * n else m * (((1 + r).pow(n) - 1) / r) * (1 + r)
                "SIP of ${Data.money(m)}/month for $n months at ${a.optDouble("rate")}% a year: about ${Data.money(fv)} (invested ${Data.money(m * n)}, gain ${Data.money(fv - m * n)}). Returns are not guaranteed."
            }
            "gst" -> {
                val amt = a.optDouble("amount"); val rate = a.optDouble("rate", 18.0)
                if (a.optBoolean("inclusive")) { val base = amt / (1 + rate / 100); "Price ${Data.money(amt)} includes ${rate}% GST: base ${Data.money(base)}, GST ${Data.money(amt - base)}." }
                else "${Data.money(amt)} + ${rate}% GST (${Data.money(amt * rate / 100)}) = ${Data.money(amt * (1 + rate / 100))}."
            }
            "split" -> {
                val total = a.optDouble("amount"); val people = a.optInt("people", 2).coerceAtLeast(1); val tip = a.optDouble("tip", 0.0)
                val withTip = total * (1 + tip / 100)
                "Total ${Data.money(withTip)}" + (if (tip > 0) " incl. ${tip}% tip" else "") + " ÷ $people = ${Data.money(withTip / people)} each."
            }
            "currency" -> {
                val from = a.optString("from", "USD").uppercase(); val to = a.optString("to", "INR").uppercase(); val amt = a.optDouble("amount", 1.0)
                val c = URL("https://open.er-api.com/v6/latest/$from").openConnection() as HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 10_000
                val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() }); c.disconnect()
                val rate = o.optJSONObject("rates")?.optDouble(to) ?: Double.NaN
                if (rate.isNaN()) "Couldn't get the $from→$to rate." else
                    String.format(Locale.ENGLISH, "%,.2f %s = %,.2f %s (rate %.4f, from open.er-api.com, updated %s)", amt, from, amt * rate, to, rate, o.optString("time_last_update_utc").take(16))
            }
            else -> "Unknown calculation."
        }
    } catch (e: Exception) { "Calculation failed: ${e.javaClass.simpleName}" }
}
