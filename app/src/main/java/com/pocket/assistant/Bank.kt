package com.pocket.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Bank & UPI transactions from pasted or shared SMS, statements (PDF/CSV) and payment screenshots.
 * Debits become expenses and credits become income. Tag a payee once and every past and future
 * transaction to the same UPI ID or merchant is tagged the same way.
 */
object Bank {
    class Txn(
        val date: Long, val amount: Double, val debit: Boolean, val payee: String, val vpa: String,
        val ref: String, val account: String, val bank: String, val balance: Double?
    ) {
        /** The key a tag rule matches on: the UPI ID if known, else the cleaned-up payee name. */
        val key: String get() = keyOf(vpa.ifBlank { payee })
    }

    private fun p(ctx: Context) = ctx.getSharedPreferences("pocket_data", Context.MODE_PRIVATE)

    fun keyOf(s: String): String {
        val t = s.trim().lowercase()
        if (t.contains("@")) return t.substringBefore(" ")
        return t.replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\b(upi|pvt|ltd|private|limited|india|payment|payments|imps|neft|rtgs|ref|txn|to|from|by|at|the)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim().take(40)
    }

    // ---------------------------------------------------------------- Tag rules

    fun rules(ctx: Context): JSONObject = try { JSONObject(p(ctx).getString("tag_rules", "{}")) } catch (e: Exception) { JSONObject() }

    /** Saves "this payee → category (+ label)" and re-tags every matching transaction. Returns how many changed. */
    fun addRule(ctx: Context, key: String, category: String, label: String): Int {
        val k = keyOf(key)
        if (k.isBlank()) return 0
        val r = rules(ctx)
        r.put(k, JSONObject().put("category", category).put("label", label.trim()))
        p(ctx).edit().putString("tag_rules", r.toString()).apply()
        return applyRules(ctx)
    }

    fun removeRule(ctx: Context, key: String) {
        val r = rules(ctx); r.remove(key); p(ctx).edit().putString("tag_rules", r.toString()).apply()
    }

    /** Applies your rules to every bank transaction (rules win over guesses, never over a tag you set by hand). */
    fun applyRules(ctx: Context): Int {
        val r = rules(ctx)
        val a = try { JSONArray(p(ctx).getString("expenses", "[]")) } catch (e: Exception) { JSONArray() }
        var changed = 0
        for (i in 0 until a.length()) {
            val e = a.optJSONObject(i) ?: continue
            val k = e.optString("key")
            if (k.isBlank() || e.optBoolean("manual")) continue
            val rule = r.optJSONObject(k) ?: continue
            if (e.optString("category") != rule.optString("category") || (rule.optString("label").isNotBlank() && e.optString("merchant") != rule.optString("label"))) {
                e.put("category", rule.optString("category"))
                if (rule.optString("label").isNotBlank()) e.put("merchant", rule.optString("label"))
                e.put("tagged", true); changed++
            }
        }
        p(ctx).edit().putString("expenses", a.toString()).apply()
        return changed
    }

    /** Tag one transaction by hand; optionally remember it for the same payee. */
    fun tag(ctx: Context, expenseId: Long, category: String, label: String, remember: Boolean): Int {
        val a = try { JSONArray(p(ctx).getString("expenses", "[]")) } catch (e: Exception) { JSONArray() }
        var key = ""
        for (i in 0 until a.length()) {
            val e = a.optJSONObject(i) ?: continue
            if (e.optLong("id") == expenseId) {
                e.put("category", category).put("tagged", true)
                if (label.isNotBlank()) e.put("merchant", label.trim())
                if (!remember) e.put("manual", true)
                key = e.optString("key")
            }
        }
        p(ctx).edit().putString("expenses", a.toString()).apply()
        return if (remember && key.isNotBlank()) addRule(ctx, key, category, label) else 1
    }

    // Built-in guesses for well-known Indian merchants (your own rules always win)
    private val KNOWN = listOf(
        "Food" to listOf("swiggy", "zomato", "dominos", "domino", "mcdonald", "kfc", "pizza", "cafe", "restaurant", "starbucks", "chai", "irani", "haldiram", "eatsure", "burger"),
        "Groceries" to listOf("bigbasket", "blinkit", "zepto", "dmart", "instamart", "jiomart", "grofers", "reliance fresh", "more retail", "kirana", "supermarket", "milk"),
        "Transport" to listOf("uber", "ola", "rapido", "irctc", "metro", "fastag", "petrol", "fuel", "hpcl", "bpcl", "indian oil", "iocl", "redbus", "namma yatri", "parking"),
        "Shopping" to listOf("amazon", "flipkart", "myntra", "ajio", "meesho", "nykaa", "tata cliq", "decathlon", "croma", "reliance digital", "lenskart"),
        "Bills" to listOf("netflix", "hotstar", "spotify", "prime", "jio", "airtel", "vodafone", " vi ", "bsnl", "electricity", "bescom", "msedcl", "tata power", "adani", "gas", "broadband", "act fibernet", "insurance", "lic", "emi", "rent"),
        "Health" to listOf("apollo", "pharmeasy", "1mg", "netmeds", "medplus", "hospital", "clinic", "pharmacy", "diagnostic", "practo"),
        "Entertainment" to listOf("bookmyshow", "pvr", "inox", "steam", "playstation", "gaming", "youtube premium"),
        "Education" to listOf("byju", "unacademy", "coursera", "udemy", "school", "college", "tuition", "fees", "vedantu"),
        "Travel" to listOf("makemytrip", "goibibo", "cleartrip", "indigo", "air india", "vistara", "akasa", "oyo", "airbnb", "booking.com", "yatra")
    )

    fun guess(payee: String): String? {
        val t = " " + payee.lowercase() + " "
        return KNOWN.firstOrNull { (_, words) -> words.any { t.contains(it) } }?.first
    }

    // ---------------------------------------------------------------- Bank SMS parser (works offline)

    private val AMT = Regex("(?:rs\\.?|inr|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
    private val DEBIT = Regex("\\b(debited|debit|spent|paid|sent|withdrawn|withdrawal|purchase|deducted|dr)\\b", RegexOption.IGNORE_CASE)
    private val CREDIT = Regex("\\b(credited|credit|received|deposited|refund|refunded|cr|added)\\b", RegexOption.IGNORE_CASE)
    private val ACCT = Regex("(?:a/c|ac|acct|account|card|a/c no\\.?)\\s*(?:no\\.?|number)?\\s*(?:ending|ending with)?\\s*[x*\\.]*\\s*([0-9]{3,4})\\b", RegexOption.IGNORE_CASE)
    private val VPA = Regex("\\b([a-z0-9][a-z0-9.\\-_]{1,}@[a-z][a-z0-9]{1,})\\b", RegexOption.IGNORE_CASE)
    private val REF = Regex("(?:upi ref(?:\\.| no\\.?)?|ref\\s?no\\.?|ref(?:\\.| number)?|rrn|txn(?: id| no\\.?)?|utr|upi)\\s*[:#\\-]?\\s*([0-9]{9,})", RegexOption.IGNORE_CASE)
    private val BAL = Regex("(?:avl\\.? bal|avail(?:able)?\\.? bal(?:ance)?|a/c bal|bal)\\s*(?:is|:)?\\s*(?:rs\\.?|inr|₹)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
    private val BANKS = listOf("HDFC", "SBI", "ICICI", "Axis", "Kotak", "PNB", "Bank of Baroda", "BOB", "Canara", "Union Bank", "IDFC", "Yes Bank", "IndusInd",
        "Federal", "AU Bank", "Paytm Payments Bank", "Airtel Payments Bank", "Bank of India", "Indian Bank", "Central Bank", "IOB", "UCO", "RBL", "Standard Chartered", "HSBC", "Citi", "DBS", "Jupiter", "Fi")
    private val DATE_PATTERNS = listOf(
        Regex("\\b(\\d{1,2})[-/](\\d{1,2})[-/](\\d{2,4})\\b") to "dmy",
        Regex("\\b(\\d{1,2})[- ]?(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[- ,]?(\\d{2,4})\\b", RegexOption.IGNORE_CASE) to "dMy",
        Regex("\\b(\\d{4})-(\\d{1,2})-(\\d{1,2})\\b") to "ymd"
    )

    fun looksLikeBankSms(text: String): Boolean = AMT.containsMatchIn(text) && (DEBIT.containsMatchIn(text) || CREDIT.containsMatchIn(text)) &&
        !Regex("\\botp\\b|one time password", RegexOption.IGNORE_CASE).containsMatchIn(text)

    fun parseSms(text: String): Txn? {
        if (!looksLikeBankSms(text)) return null
        if (Regex("\\b(offer|cashback upto|win|eligible|pre-approved|apply now|loan of)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) &&
            !Regex("debited|credited", RegexOption.IGNORE_CASE).containsMatchIn(text)) return null
        val amount = AMT.find(text)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull() ?: return null
        val d = DEBIT.find(text)?.range?.first ?: Int.MAX_VALUE
        val c = CREDIT.find(text)?.range?.first ?: Int.MAX_VALUE
        val debit = d <= c
        val vpa = VPA.findAll(text).map { it.value.lowercase() }.firstOrNull { !it.endsWith("@sms") } ?: ""
        val payee = payeeName(text, debit, vpa)
        val acct = ACCT.find(text)?.groupValues?.get(1) ?: ""
        val ref = REF.find(text)?.groupValues?.get(1) ?: ""
        val bal = BAL.findAll(text).lastOrNull()?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()?.takeIf { it != amount || text.lowercase().indexOf("bal") > 0 }
        val bank = BANKS.firstOrNull { Regex("\\b" + Regex.escape(it) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) } ?: ""
        return Txn(dateIn(text) ?: System.currentTimeMillis(), amount, debit, payee, vpa, ref, acct, bank, bal)
    }

    private const val END = "(?=\\s+on\\b|\\s+ref|\\s*\\(|\\.|,|;|\\s+upi|\\s+avl|\\s+from|\\s+-|$)"
    private val PAYEE_DEBIT = listOf(
        Regex(";\\s*([A-Za-z0-9 .&'_\\-]{3,40}?)\\s+credited", RegexOption.IGNORE_CASE),
        Regex("(?:paid to|trf to|transfer to|towards|to|at)\\s+(?:vpa\\s+)?([A-Za-z0-9 .&'@_\\-]{3,40}?)$END", RegexOption.IGNORE_CASE),
        Regex("info[:\\s]*(?:upi/)?(?:[a-z]+/)*([A-Za-z0-9 .&'_\\-]{3,40})", RegexOption.IGNORE_CASE)
    )
    private val PAYEE_CREDIT = listOf(
        Regex("(?:received from|from)\\s+(?:vpa\\s+)?([A-Za-z0-9 .&'@_\\-]{3,40}?)$END", RegexOption.IGNORE_CASE),
        Regex("\\bby\\s+(?:vpa\\s+)?([A-Za-z0-9 .&'@_\\-]{3,40}?)$END", RegexOption.IGNORE_CASE)
    )

    private fun payeeName(text: String, debit: Boolean, vpa: String): String {
        for (r in if (debit) PAYEE_DEBIT else PAYEE_CREDIT) {
            val m = r.find(text) ?: continue
            val name = m.groupValues[1].trim().trim('.', '-', ',').replace(Regex("^(neft|imps|upi|rtgs)\\s+", RegexOption.IGNORE_CASE), "")
            if (name.isNotBlank() && !Regex("^(your|a/c|ac|account|card|xx|rs|inr)\\b", RegexOption.IGNORE_CASE).containsMatchIn(name)) return name
        }
        return vpa.ifBlank { if (debit) "Debit" else "Credit" }
    }

    private fun dateIn(text: String): Long? {
        val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        for ((r, kind) in DATE_PATTERNS) {
            val m = r.find(text) ?: continue
            val g = m.groupValues
            try {
                val (day, mon, yr) = when (kind) {
                    "dmy" -> Triple(g[1].toInt(), g[2].toInt(), g[3].toInt())
                    "dMy" -> Triple(g[1].toInt(), months.indexOf(g[2].lowercase().take(3)) + 1, g[3].toInt())
                    else -> Triple(g[3].toInt(), g[2].toInt(), g[1].toInt())
                }
                val y = if (yr < 100) 2000 + yr else yr
                if (mon !in 1..12 || day !in 1..31 || y !in 2015..2100) continue
                val c = Calendar.getInstance().apply { set(y, mon - 1, day, 12, 0, 0); set(Calendar.MILLISECOND, 0) }
                if (c.timeInMillis > System.currentTimeMillis() + 86_400_000L) continue
                return c.timeInMillis
            } catch (e: Exception) { }
        }
        return null
    }

    /** Splits pasted text into individual messages. */
    fun splitMessages(text: String): List<String> {
        val blocks = text.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotBlank() }
        val out = ArrayList<String>()
        for (b in blocks) {
            val lines = b.lines().filter { it.isNotBlank() }
            if (lines.size > 1 && lines.count { AMT.containsMatchIn(it) && (DEBIT.containsMatchIn(it) || CREDIT.containsMatchIn(it)) } > 1) out.addAll(lines) else out.add(b)
        }
        return out
    }

    // ---------------------------------------------------------------- CSV statements

    fun parseCsv(csv: String): List<Txn> {
        val rows = csv.lines().map { splitCsv(it) }.filter { it.size >= 3 }
        val hi = rows.indexOfFirst { r -> r.any { it.contains("date", true) } && r.any { Regex("narration|description|particulars|remarks|details", RegexOption.IGNORE_CASE).containsMatchIn(it) } }
        if (hi < 0) return emptyList()
        val h = rows[hi].map { it.lowercase() }
        fun col(vararg names: String) = h.indexOfFirst { c -> names.any { c.contains(it) } }
        val cDate = col("txn date", "transaction date", "value date", "date")
        val cDesc = col("narration", "description", "particulars", "remarks", "details")
        val cDr = col("withdrawal", "debit", "dr amount", "paid out")
        val cCr = col("deposit", "credit", "cr amount", "paid in")
        val cAmt = col("amount")
        val cType = col("dr/cr", "type", "cr/dr")
        val cBal = col("balance")
        val out = ArrayList<Txn>()
        for (r in rows.drop(hi + 1)) {
            fun v(i: Int) = if (i in r.indices) r[i].trim() else ""
            fun n(i: Int) = v(i).replace(Regex("[^0-9.]"), "").toDoubleOrNull() ?: 0.0
            val desc = v(cDesc)
            var dr = if (cDr >= 0) n(cDr) else 0.0
            var cr = if (cCr >= 0) n(cCr) else 0.0
            if (dr == 0.0 && cr == 0.0 && cAmt >= 0) {
                val a = n(cAmt)
                if (v(cType).contains("cr", true) || v(cAmt).contains("cr", true)) cr = a else dr = a
            }
            if (dr == 0.0 && cr == 0.0) continue
            val date = dateIn(v(cDate)) ?: continue
            val vpa = VPA.find(desc)?.value?.lowercase() ?: ""
            val ref = Regex("([0-9]{10,})").find(desc)?.value ?: ""
            val name = desc.split("/").map { it.trim() }.firstOrNull { it.length > 2 && !it.matches(Regex("[0-9 ]+")) && it.uppercase() !in setOf("UPI", "IMPS", "NEFT", "RTGS", "POS", "ACH", "NACH", "ATW", "TRF") } ?: desc
            out.add(Txn(date, if (dr > 0) dr else cr, dr > 0, name.take(40), vpa, ref, "", "", if (cBal >= 0) n(cBal) else null))
        }
        return out
    }

    private fun splitCsv(line: String): List<String> {
        val out = ArrayList<String>(); val sb = StringBuilder(); var q = false
        for (ch in line) {
            when {
                ch == '"' -> q = !q
                (ch == ',' || ch == '\t' || ch == ';') && !q -> { out.add(sb.toString()); sb.clear() }
                else -> sb.append(ch)
            }
        }
        out.add(sb.toString()); return out
    }

    // ---------------------------------------------------------------- PDF statements and UPI screenshots (read by Gemini)

    fun extractWithAI(ctx: Context, file: Attachment): List<Txn> {
        val system = "You extract bank and UPI transactions from statements, receipts and payment screenshots. " +
            "Reply ONLY with JSON: {\"transactions\":[{\"date\":\"YYYY-MM-DD\",\"amount\":123.45,\"type\":\"debit\" or \"credit\",\"payee\":\"merchant or person\",\"upi_id\":\"name@bank or empty\",\"ref\":\"UPI ref / UTR or empty\",\"account_last4\":\"1234 or empty\",\"bank\":\"bank name or empty\",\"balance\":number or null}]}. " +
            "Include every transaction you can see. Use the payer for credits and the payee for debits. Never invent values; leave unknown fields empty."
        val raw = Gemini.generate(ctx, system, JSONArray().put(Gemini.turn("user", "Extract all transactions.", listOf(file))), true, 150_000)
        val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```")
        val o = JSONObject(cleaned.substring(cleaned.indexOf('{').coerceAtLeast(0)))
        val arr = o.optJSONArray("transactions") ?: return emptyList()
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { t ->
            val amt = t.optDouble("amount", 0.0); if (amt <= 0) return@mapNotNull null
            val date = try { fmt.parse(t.optString("date"))?.time } catch (e: Exception) { null } ?: System.currentTimeMillis()
            Txn(date, amt, !t.optString("type").contains("credit", true), t.optString("payee").take(40), t.optString("upi_id").lowercase(),
                t.optString("ref"), t.optString("account_last4"), t.optString("bank"), if (t.isNull("balance")) null else t.optDouble("balance"))
        }
    }

    // ---------------------------------------------------------------- Import with de-duplication and auto-tagging

    class Result(val added: Int, val duplicates: Int, val autoTagged: Int, val needTag: Int)

    fun import(ctx: Context, txns: List<Txn>, source: String): Result {
        val sp = p(ctx)
        val exp = try { JSONArray(sp.getString("expenses", "[]")) } catch (e: Exception) { JSONArray() }
        val inc = ctx.getSharedPreferences("pocket_money", Context.MODE_PRIVATE)
        val incArr = try { JSONArray(inc.getString("income", "[]")) } catch (e: Exception) { JSONArray() }
        val rules = rules(ctx)
        val seen = HashSet<String>()
        fun dayOf(t: Long) = SimpleDateFormat("yyyyMMdd", Locale.US).format(t)
        fun sig(o: JSONObject) = if (o.optString("ref").isNotBlank()) "ref:" + o.optString("ref") else "x:" + dayOf(o.optLong("date")) + ":" + o.optDouble("amount") + ":" + o.optString("key")
        for (i in 0 until exp.length()) exp.optJSONObject(i)?.let { seen.add(sig(it)) }
        for (i in 0 until incArr.length()) incArr.optJSONObject(i)?.let { seen.add(sig(it)) }
        var added = 0; var dup = 0; var auto = 0; var need = 0
        for (t in txns) {
            val o = JSONObject().put("id", Data.newId()).put("amount", t.amount).put("date", t.date).put("ref", t.ref).put("key", t.key)
                .put("payee", t.vpa.ifBlank { t.payee }).put("acct", t.account).put("bank", t.bank).put("src", source)
            if (!seen.add(sig(o))) { dup++; continue }
            if (t.debit) {
                val rule = rules.optJSONObject(t.key)
                val cat = rule?.optString("category") ?: guess(t.payee + " " + t.vpa)
                o.put("merchant", rule?.optString("label")?.takeIf { it.isNotBlank() } ?: prettyName(t.payee))
                    .put("category", cat ?: "Other").put("note", "Bank · " + listOf(t.bank, t.account.takeIf { it.isNotBlank() }?.let { "xx$it" }).filterNotNull().filter { it.isNotBlank() }.joinToString(" "))
                    .put("tagged", cat != null)
                if (cat != null) auto++ else need++
                exp.put(o)
            } else {
                o.put("source", prettyName(t.payee))
                incArr.put(o)
            }
            added++
            if (t.balance != null && t.account.isNotBlank()) setBalance(ctx, t.account, t.bank, t.balance, t.date)
        }
        sp.edit().putString("expenses", exp.toString()).apply()
        inc.edit().putString("income", incArr.toString()).apply()
        return Result(added, dup, auto, need)
    }

    private fun prettyName(s: String): String {
        val t = s.trim()
        if (t.contains("@")) return t.substringBefore("@").replace(Regex("[._\\-0-9]+"), " ").trim().split(" ").joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }.ifBlank { t }
        return t.lowercase().split(" ").joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
    }

    // ---------------------------------------------------------------- Accounts and balances

    fun accounts(ctx: Context): List<JSONObject> = try {
        val o = JSONObject(p(ctx).getString("accounts", "{}")); o.keys().asSequence().map { o.getJSONObject(it).put("acct", it) }.sortedByDescending { it.optLong("at") }.toList()
    } catch (e: Exception) { emptyList() }

    private fun setBalance(ctx: Context, acct: String, bank: String, bal: Double, at: Long) {
        val o = try { JSONObject(p(ctx).getString("accounts", "{}")) } catch (e: Exception) { JSONObject() }
        val cur = o.optJSONObject(acct)
        if (cur != null && cur.optLong("at") > at) return
        o.put(acct, JSONObject().put("bank", bank.ifBlank { cur?.optString("bank") ?: "" }).put("balance", bal).put("at", at))
        p(ctx).edit().putString("accounts", o.toString()).apply()
    }

    fun untagged(ctx: Context): List<JSONObject> = Data.expenses(ctx).filter { it.optString("key").isNotBlank() && !it.optBoolean("tagged") }

    fun summary(ctx: Context): String {
        val acc = accounts(ctx)
        val sb = StringBuilder()
        if (acc.isNotEmpty()) sb.append("Bank balances (from the latest messages): ").append(acc.joinToString { "${it.optString("bank")} xx${it.optString("acct")} ${Data.money(it.optDouble("balance"))}" }).append("\n")
        val u = untagged(ctx).size
        if (u > 0) sb.append("$u bank transaction(s) need a category.\n")
        return sb.toString().trim()
    }
}

// ---------------------------------------------------------------- Automatic SMS via MacroDroid

/** Pairing code and stats for the MacroDroid bridge. */
object SmsBridge {
    const val ACTION = "com.pocket.assistant.BANK_SMS"
    const val RECEIVER = "com.pocket.assistant.SmsBridgeReceiver"
    private fun p(ctx: Context) = ctx.getSharedPreferences("pocket_data", Context.MODE_PRIVATE)

    fun code(ctx: Context): String {
        p(ctx).getString("bridge_code", null)?.let { return it }
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val c = (1..8).map { chars[java.security.SecureRandom().nextInt(chars.length)] }.joinToString("")
        p(ctx).edit().putString("bridge_code", c).apply()
        return c
    }
    fun newCode(ctx: Context): String { p(ctx).edit().remove("bridge_code").apply(); return code(ctx) }
    fun notifyOn(ctx: Context) = p(ctx).getBoolean("bridge_notify", true)
    fun setNotify(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("bridge_notify", on).apply() }
    fun lastAt(ctx: Context) = p(ctx).getLong("bridge_last", 0L)
    fun count(ctx: Context) = p(ctx).getInt("bridge_count", 0)
    fun rejected(ctx: Context) = p(ctx).getInt("bridge_rejected", 0)
    internal fun mark(ctx: Context, ok: Boolean) {
        val e = p(ctx).edit()
        if (ok) e.putLong("bridge_last", System.currentTimeMillis()).putInt("bridge_count", count(ctx) + 1)
        else e.putInt("bridge_rejected", rejected(ctx) + 1)
        e.apply()
    }
}

/**
 * Receives incoming SMS text from MacroDroid. Only messages carrying your private pairing code are
 * accepted; anything that isn't a bank transaction is ignored. Everything is parsed on the phone and
 * nothing is sent to the AI or anywhere else.
 */
class SmsBridgeReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: android.content.Intent) {
        val token = intent.getStringExtra("token")?.trim().orEmpty()
        if (token.isEmpty() || !token.equals(SmsBridge.code(ctx), ignoreCase = true)) { SmsBridge.mark(ctx, false); return }
        val text = (intent.getStringExtra("text") ?: intent.getStringExtra("sms") ?: intent.getStringExtra("message")).orEmpty()
        val t = Bank.parseSms(text) ?: return
        val r = Bank.import(ctx, listOf(t), "auto-sms")
        SmsBridge.mark(ctx, true)
        try { Widgets.refresh(ctx) } catch (e: Exception) { }
        if (r.added == 0 || !SmsBridge.notifyOn(ctx)) return
        val e = Data.expenses(ctx).firstOrNull { it.optString("ref") == t.ref && t.ref.isNotBlank() || (it.optDouble("amount") == t.amount && it.optString("key") == t.key) }
        val title = if (t.debit) "💸 ${Data.money(t.amount)} · ${e?.optString("merchant") ?: t.payee}" else "💰 Received ${Data.money(t.amount)} · ${t.payee}"
        val body = when {
            !t.debit -> "Added to income"
            e?.optBoolean("tagged") == true -> "Tagged ${e.optString("category")} automatically"
            else -> "Tap to tag it once; future payments to this UPI ID will be tagged automatically"
        }
        val open = android.app.PendingIntent.getActivity(ctx, 8100,
            android.content.Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN).putExtra("screen", "bank").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val action = android.app.Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(ctx, android.R.drawable.ic_menu_edit),
            if (e?.optBoolean("tagged") == true) "Change tag" else "Tag it", open).build()
        Notify.show(ctx, 8100 + (System.currentTimeMillis() % 400).toInt(), title, body, listOf(action))
    }
}
