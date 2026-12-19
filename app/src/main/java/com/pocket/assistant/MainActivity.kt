package com.pocket.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var messages: LinearLayout
    private lateinit var scroller: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: Button
    private lateinit var agentRow: LinearLayout
    private lateinit var speakBtn: Button
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val chat = ArrayList<Pair<String, String>>()   // (who, text)
    private var running: Agent? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(25, 60, 120)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(242, 244, 248))
        }

        // Top bar
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.rgb(25, 60, 120))
            setPadding(dp(8), dp(6), dp(8), dp(6))
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(this).apply {
            text = "Pocket Assistant"
            setTextColor(Color.WHITE)
            textSize = 18f
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        speakBtn = smallButton(if (Store.speak(this)) "🔊" else "🔇") {
            val on = !Store.speak(this)
            Store.setSpeak(this, on)
            speakBtn.text = if (on) "🔊" else "🔇"
            if (!on) tts?.stop()
            addBubble("assistant", if (on) "I'll read my replies aloud." else "Voice replies off.", remember = false)
        }
        top.addView(speakBtn)
        top.addView(smallButton("🧠") { showMemory() })
        top.addView(smallButton("⚙") { showSettings() })
        top.addView(smallButton("🗑") { chat.clear(); messages.removeAllViews(); tts?.stop() })
        root.addView(top)

        // Agents row
        agentRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(agentRow)
        })

        // Messages
        messages = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        scroller = ScrollView(this).apply { addView(messages) }
        root.addView(scroller, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // Input
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(6), dp(8), dp(8))
            setBackgroundColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL
        }
        input = EditText(this).apply {
            hint = "Ask anything, or give me a task…"
            maxLines = 4
        }
        bottom.addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        bottom.addView(Button(this).apply {
            text = "🎤"
            setOnClickListener { listen() }
        })
        sendBtn = Button(this).apply {
            text = "Send"
            setOnClickListener { onSend() }
        }
        bottom.addView(sendBtn)
        root.addView(bottom)

        setContentView(root)
        refreshAgents()
        addBubble("assistant", remember = false, text = "Hi! I'm your Pocket Assistant.\n\n• Type or tap 🎤 to talk. Tap 🔇 to hear my replies.\n• \"Remind me at 6 pm to pay rent\", \"WhatsApp Mom I'm running late\", \"Wake me at 6:30\".\n• Tell me things to remember (🧠 shows them), and say \"Send me a daily briefing at 7:30\".\n• Tap a saved agent above, or \"+ Agent\" to make your own (long-press to edit).\n\nFor messages, calls and events, I fill everything in and you tap the final send, call or save button.")

        Notify.ensureChannel(this)
        Scheduler.restoreAll(this)
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.setLanguage(Locale("en", "IN"))
                ttsReady = true
            }
        }
        if (Prefs.apiKey(this).isBlank()) showSettings()
        if (!Store.askedPermissions(this)) { Store.setAskedPermissions(this); askPermissions() }
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }

    // ---------- Permissions ----------

    private fun askPermissions() {
        val wanted = mutableListOf(Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            addBubble("assistant", "✅ Contacts and notifications are already allowed.", remember = false)
            return
        }
        if (missing.any { !shouldShowRequestPermissionRationale(it) } && Store.askedPermissions(this) && wantsSettingsFallback) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            return
        }
        wantsSettingsFallback = true
        requestPermissions(missing.toTypedArray(), REQ_PERMS)
    }
    private var wantsSettingsFallback = false

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMS) return
        val denied = permissions.filterIndexed { i, _ -> grantResults.getOrNull(i) != PackageManager.PERMISSION_GRANTED }
        if (denied.isNotEmpty()) addBubble("assistant",
            "Some permissions weren't allowed. Without contacts I need phone numbers; without notifications, reminders and briefings can't show. You can allow them any time in ⚙ Settings.",
            remember = false)
    }

    // ---------- Voice ----------

    private fun listen() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Pocket Assistant")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_VOICE)
        } catch (e: ActivityNotFoundException) {
            addBubble("assistant", "⚠ Voice typing isn't available on this phone. Install or update the Google app to use 🎤.", remember = false)
        }
    }

    @Deprecated("Uses the classic activity result API to stay dependency-free")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VOICE && resultCode == RESULT_OK) {
            val heard = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (!heard.isNullOrEmpty()) startTask(heard, heard)
        }
    }

    private fun speakOut(text: String) {
        if (!Store.speak(this) || !ttsReady) return
        val clean = text.replace(Regex("[^\\p{L}\\p{N}\\p{P}\\s]"), "").trim()
        if (clean.isNotEmpty()) tts?.speak(clean, TextToSpeech.QUEUE_ADD, null, "msg" + System.nanoTime())
    }

    // ---------- Memory ----------

    private fun showMemory() {
        val mem = Store.memory(this)
        val text = if (mem.length() == 0) "Nothing saved yet.\n\nTell me things like \"Remember my sister's name is Priya\" or \"Remember I work 10 to 7\"."
        else (0 until mem.length()).joinToString("\n") { "• " + mem.optString(it) }
        AlertDialog.Builder(this)
            .setTitle("What I remember")
            .setMessage(text + "\n\nThis stays on your phone and is sent to Gemini with each message so I can use it.")
            .setPositiveButton("Close", null)
            .setNegativeButton("Forget all") { _, _ -> Store.clearMemory(this); addBubble("assistant", "🧹 I've forgotten everything you told me.", remember = false) }
            .show()
    }

    private fun smallButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 12f
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(10), 0, dp(10), 0)
        setOnClickListener { onClick() }
    }

    // ---------- Chat ----------

    private fun onSend() {
        running?.let { it.stopped = true; addBubble("assistant", "Stopping…"); return }
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.setText("")
        startTask(text, text)
    }

    private fun startTask(shown: String, task: String) {
        if (running != null) return
        val history = chat.toList()
        addBubble("user", shown, remember = false)
        chat.add("user" to task)
        val agent = Agent(
            applicationContext,
            say = { msg -> runOnUiThread { addBubble("assistant", msg) } },
            onFinish = { runOnUiThread { running = null; sendBtn.text = "Send" } }
        )
        running = agent
        sendBtn.text = "Stop"
        addBubble("assistant", "…thinking")
        agent.run(task, history)
    }

    private fun addBubble(who: String, text: String, remember: Boolean = true) {
        // Replace the "…thinking" placeholder with the first real reply
        if (messages.childCount > 0) {
            val last = messages.getChildAt(messages.childCount - 1)
            if (last.tag == "thinking") messages.removeView(last)
        }
        if (remember && text != "…thinking") chat.add(who to text)

        val isUser = who == "user"
        val tv = TextView(this).apply {
            this.text = text
            textSize = 15f
            setTextIsSelectable(true)
            setTextColor(if (isUser) Color.WHITE else Color.rgb(30, 30, 30))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (isUser) Color.rgb(40, 90, 170) else Color.WHITE)
            }
            if (text == "…thinking") tag = "thinking"
        }
        val lp = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = if (isUser) Gravity.END else Gravity.START
            topMargin = dp(6)
        }
        tv.maxWidth = (resources.displayMetrics.widthPixels * 0.82).toInt()
        if (!isUser && remember && text != "…thinking" && text != "Stopping…") speakOut(text)
        messages.addView(tv, lp)
        scroller.post { scroller.fullScroll(View.FOCUS_DOWN) }
    }

    // ---------- Agents ----------

    private fun refreshAgents() {
        agentRow.removeAllViews()
        val list = Prefs.agents(this)
        for (i in 0 until list.length()) {
            val a = list.getJSONObject(i)
            val b = smallButton("▶ " + a.optString("name")) {
                startTask("Run agent: ${a.optString("name")}", a.optString("task"))
            }
            b.setOnLongClickListener { editAgent(i); true }
            agentRow.addView(b)
        }
        agentRow.addView(smallButton("+ Agent") { editAgent(-1) })
    }

    private fun editAgent(index: Int) {
        val list = Prefs.agents(this)
        val existing = if (index >= 0) list.getJSONObject(index) else null
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val name = EditText(this).apply { hint = "Agent name, e.g. Reply to Mom"; setText(existing?.optString("name") ?: "") }
        val task = EditText(this).apply {
            hint = "What it should do, step by step"
            minLines = 3
            setText(existing?.optString("task") ?: "")
        }
        box.addView(name); box.addView(task)
        val d = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "New agent" else "Edit agent")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                if (name.text.isNotBlank() && task.text.isNotBlank()) {
                    val obj = JSONObject().put("name", name.text.toString().trim()).put("task", task.text.toString().trim())
                    if (index >= 0) list.put(index, obj) else list.put(obj)
                    Prefs.saveAgents(this, list); refreshAgents()
                }
            }
            .setNegativeButton("Cancel", null)
        if (index >= 0) d.setNeutralButton("Delete") { _, _ ->
            val out = JSONArray()
            for (i in 0 until list.length()) if (i != index) out.put(list.get(i))
            Prefs.saveAgents(this, out); refreshAgents()
        }
        d.show()
    }

    // ---------- Settings ----------

    private fun showSettings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        box.addView(TextView(this).apply {
            text = "Paste your free Gemini API key from Google AI Studio. It stays on this phone."
        })
        val key = EditText(this).apply {
            hint = "Gemini API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(Prefs.apiKey(this@MainActivity))
        }
        val model = EditText(this).apply {
            hint = "Model name"
            setText(Prefs.model(this@MainActivity))
        }
        box.addView(key)
        box.addView(TextView(this).apply { text = "Model (change only if you get a 'model not found' error):"; setPadding(0, dp(10), 0, 0) })
        box.addView(model)
        box.addView(Button(this).apply {
            text = "Allow permissions (contacts, notifications)"
            isAllCaps = false
            setOnClickListener { askPermissions() }
        })
        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(box)
            .setPositiveButton("Save") { _, _ -> Prefs.save(this, key.text.toString(), model.text.toString()) }
            .setNeutralButton("Get free key") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object {
        const val REQ_VOICE = 1
        const val REQ_PERMS = 2
    }
}
