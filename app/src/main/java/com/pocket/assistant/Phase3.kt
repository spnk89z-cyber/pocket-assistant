package com.pocket.assistant

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaRecorder
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.widget.RemoteViews
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// ---------------------------------------------------------------- Encrypted vault

/**
 * Private items (IDs, policies, account numbers you choose to keep) encrypted with a key that never
 * leaves this phone's secure hardware. Never sent to the AI unless you tap "Ask about this".
 * Not included in backups (the key can't move to another phone).
 */
object Vault {
    private const val ALIAS = "pocket_vault_key"
    private fun p(ctx: Context) = ctx.getSharedPreferences("pocket_vault", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(blob: String): String {
        val (iv, data) = blob.split(":").let { it[0] to it[1] }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        return String(c.doFinal(Base64.decode(data, Base64.NO_WRAP)), Charsets.UTF_8)
    }

    fun items(ctx: Context): List<JSONObject> {
        val blob = p(ctx).getString("blob", null) ?: return emptyList()
        return try {
            val a = JSONArray(decrypt(blob)); (0 until a.length()).mapNotNull { a.optJSONObject(it) }.sortedByDescending { it.optLong("created") }
        } catch (e: Exception) { emptyList() }
    }

    private fun saveAll(ctx: Context, l: List<JSONObject>) {
        p(ctx).edit().putString("blob", encrypt(JSONArray().also { a -> l.forEach { a.put(it) } }.toString())).apply()
    }

    fun add(ctx: Context, title: String, body: String, expiry: Long, imageB64: String = "") {
        val l = items(ctx).toMutableList()
        l.add(JSONObject().put("id", Data.newId()).put("title", title.trim().ifBlank { "Item" }).put("body", body)
            .put("expiry", expiry).put("image", imageB64).put("created", System.currentTimeMillis()))
        saveAll(ctx, l)
        if (expiry > System.currentTimeMillis() + 8 * 86_400_000L) {
            val at = expiry - 7 * 86_400_000L
            val text = "🔐 ${title.trim()} expires in a week (" + SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(Date(expiry)) + ")"
            val id = Store.addReminder(ctx, at, text)
            Scheduler.scheduleReminder(ctx, id, at, text)
        }
    }

    fun remove(ctx: Context, id: Long) = saveAll(ctx, items(ctx).filter { it.optLong("id") != id })
}

// ---------------------------------------------------------------- Meeting & lecture recorder

/** Records audio as small AAC files (about 3 KB a second) that Gemini can transcribe and summarise. */
object Recorder {
    private var rec: MediaRecorder? = null
    var file: File? = null; private set
    var startedAt = 0L; private set
    val isRecording get() = rec != null
    const val MAX_MINUTES = 60

    fun start(ctx: Context): Boolean {
        stop()
        val f = File(ctx.cacheDir, "recording.aac")
        return try {
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(24_000)
            r.setMaxDuration(MAX_MINUTES * 60_000)
            r.setOutputFile(f.absolutePath)
            r.prepare(); r.start()
            rec = r; file = f; startedAt = System.currentTimeMillis()
            true
        } catch (e: Exception) { rec = null; false }
    }

    fun stop(): File? {
        val r = rec ?: return null
        try { r.stop() } catch (e: Exception) { }
        r.release(); rec = null
        return file
    }

    fun attachment(): Attachment? {
        val f = file ?: return null
        if (!f.exists() || f.length() < 2000) return null
        if (f.length() > 14_000_000) return null
        val mins = (f.length() / 3000 / 60).coerceAtLeast(1)
        return Attachment("audio/aac", Base64.encodeToString(f.readBytes(), Base64.NO_WRAP), "🎙 Recording (~$mins min)")
    }
}

// ---------------------------------------------------------------- Home-screen widgets: agenda, to-do, spending

object Widgets {
    fun refresh(ctx: Context) {
        val m = AppWidgetManager.getInstance(ctx)
        update(ctx, m, m.getAppWidgetIds(ComponentName(ctx, AgendaWidget::class.java)), "agenda")
        update(ctx, m, m.getAppWidgetIds(ComponentName(ctx, TodoWidget::class.java)), "todo")
        update(ctx, m, m.getAppWidgetIds(ComponentName(ctx, MoneyWidget::class.java)), "money")
    }

    fun update(ctx: Context, m: AppWidgetManager, ids: IntArray, kind: String) {
        if (ids.isEmpty()) return
        val (title, body) = when (kind) {
            "agenda" -> agenda(ctx)
            "todo" -> todo(ctx)
            else -> money(ctx)
        }
        val open = PendingIntent.getActivity(ctx, kind.hashCode(),
            Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN).putExtra("screen", kind).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        for (id in ids) {
            val v = RemoteViews(ctx.packageName, R.layout.widget_info_card)
            v.setTextViewText(R.id.wi_title, title)
            v.setTextViewText(R.id.wi_body, body)
            v.setOnClickPendingIntent(R.id.wi_root, open)
            m.updateAppWidget(id, v)
        }
    }

    private fun agenda(ctx: Context): Pair<String, String> {
        val t = SimpleDateFormat("h:mm a", Locale.ENGLISH)
        val lines = ArrayList<String>()
        val (s, e) = Cal.dayRange(0)
        val now = System.currentTimeMillis()
        Cal.events(ctx, s, e).filter { it.end > now }.take(4).forEach { lines.add((if (it.allDay) "All day" else t.format(Date(it.start))) + " · " + it.title) }
        val rem = Store.reminders(ctx)
        for (i in 0 until rem.length()) {
            val r = rem.getJSONObject(i)
            if (r.optLong("at") in now..e && lines.size < 6) lines.add("🔔 " + t.format(Date(r.optLong("at"))) + " · " + r.optString("text"))
        }
        val day = SimpleDateFormat("EEEE d MMM", Locale.ENGLISH).format(Date())
        return "📅 $day" to (if (lines.isEmpty()) (if (Cal.canRead(ctx)) "Nothing else today ✨" else "Allow calendar in Settings") else lines.joinToString("\n"))
    }

    private fun todo(ctx: Context): Pair<String, String> {
        val pending = Data.todos(ctx).filter { !it.optBoolean("done") }
        val habits = Habits.all(ctx).filter { it.optString("kind") == "build" && Habits.scheduled(it, Calendar.getInstance()) && !Habits.doneOn(ctx, it, Calendar.getInstance()) }
        val lines = pending.take(5).map { "☐ " + it.optString("text") } + habits.take(2).map { it.optString("emoji") + " " + it.optString("name") }
        return "✅ To do (${pending.size})" to (if (lines.isEmpty()) "All clear 🎉" else lines.joinToString("\n"))
    }

    private fun money(ctx: Context): Pair<String, String> {
        val c = Calendar.getInstance()
        val spent = Data.monthExpenses(ctx, c.get(Calendar.YEAR), c.get(Calendar.MONTH)).sumOf { it.optDouble("amount") }
        val budget = Data.budget(ctx)
        val nextBill = Money.bills(ctx).firstOrNull()
        val lines = ArrayList<String>()
        lines.add("Spent ${Data.money(spent)}" + if (budget > 0) " of ${Data.money(budget)}" else "")
        if (budget > 0) lines.add(if (spent > budget) "⚠ Over budget" else "${Data.money(budget - spent)} left")
        nextBill?.let { lines.add("Next: ${it.optString("name")} " + SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(it.optLong("next")))) }
        return "💸 " + SimpleDateFormat("MMMM", Locale.ENGLISH).format(Date()) to lines.joinToString("\n")
    }
}

class AgendaWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, m: AppWidgetManager, ids: IntArray) = Widgets.update(ctx, m, ids, "agenda")
}
class TodoWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, m: AppWidgetManager, ids: IntArray) = Widgets.update(ctx, m, ids, "todo")
}
class MoneyWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, m: AppWidgetManager, ids: IntArray) = Widgets.update(ctx, m, ids, "money")
}
