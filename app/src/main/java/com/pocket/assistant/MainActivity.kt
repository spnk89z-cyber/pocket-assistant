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
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var messages: LinearLayout
    private lateinit var scroller: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: Button
    private lateinit var agentRow: LinearLayout
    private lateinit var speakBtn: Button
    private lateinit var voiceBtn: Button
    private lateinit var attachBar: LinearLayout
    private lateinit var quickRow: LinearLayout
    private lateinit var quickScroll: HorizontalScrollView

    private val chat = ArrayList<Pair<String, String>>()   // (who, text)
    private var running: Agent? = null

    // Attachments and shared text waiting to be sent with the next message
    private val pending = ArrayList<Attachment>()
    private var sharedText: String? = null

    // Voice
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    @Volatile private var speaking = 0
    private var voiceChat = false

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
            setPadding(dp(8), dp(6), dp(4), dp(6))
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(this).apply {
            text = "Pocket Assistant"
            setTextColor(Color.WHITE)
            textSize = 17f
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        voiceBtn = smallButton("🗣") { if (voiceChat) stopVoiceChat("Voice chat ended.") else startVoiceChat() }
        top.addView(voiceBtn)
        speakBtn = smallButton(if (Store.speak(this)) "🔊" else "🔇") {
            val on = !Store.speak(this)
            Store.setSpeak(this, on)
            speakBtn.text = if (on) "🔊" else "🔇"
            if (!on && !voiceChat) tts?.stop()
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

        // Attachments waiting to be sent
        attachBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(4), dp(10), 0)
            visibility = View.GONE
        }
        root.addView(attachBar)

        // One-tap prompts for attachments and shared text
        quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        quickScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(quickRow)
        }
        root.addView(quickScroll)
        for ((label, instruction) in QUICK) quickRow.addView(smallButton(label) { quick(label, instruction) })

        // Input
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(6), dp(4), dp(8))
            setBackgroundColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL
        }
        bottom.addView(smallButton("📎") { chooseAttachment() })
        input = EditText(this).apply {
            hint = "Ask, or attach a photo/PDF…"
            maxLines = 4
        }
        bottom.addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        bottom.addView(smallButton("🎤") { listen() })
        sendBtn = Button(this).apply {
            text = "Send"
            isAllCaps = false
            setOnClickListener { onSend() }
        }
        bottom.addView(sendBtn)
        root.addView(bottom)

        setContentView(root)
        refreshAgents()
        addBubble("assistant", remember = false, text = "Hi! I'm your Pocket Assistant.\n\n" +
            "• 📎 Attach a photo or PDF (bills, notes, homework, menus), or share a screenshot to me from any app.\n" +
            "• 🌐 Ask about news, weather, scores or facts, and I'll look them up live.\n" +
            "• 🎤 to speak once, 🗣 for a hands-free voice chat. You can also add the \"Pocket voice\" tile to your quick settings.\n" +
            "• \"Remind me at 6 pm to pay rent\", \"WhatsApp Mom I'm running late\", \"Wake me at 6:30\".\n" +
            "• Tell me things to remember (🧠), and say \"Send me a daily briefing at 7:30\".\n\n" +
            "For messages, calls and events, I fill everything in and you tap the final send, call or save button.")

        Notify.ensureChannel(this)
        Scheduler.restoreAll(this)
        setupTts()
        if (Prefs.apiKey(this).isBlank()) showSettings()
        if (!Store.askedPermissions(this)) { Store.setAskedPermissions(this); askPermissions() }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }

    private fun smallButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 12f
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(9), 0, dp(9), 0)
        setOnClickListener { onClick() }
    }

    // ---------- Things shared from other apps, and the voice tile ----------

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        when (i.action) {
            ACTION_VOICE -> { i.action = null; startVoiceChat() }
            Intent.ACTION_SEND -> {
                i.getStringExtra(Intent.EXTRA_TEXT)?.let { setShared(it) }
                @Suppress("DEPRECATION")
                val uri = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (uri != null) loadFiles(listOf(uri))
                i.action = null
                addBubble("assistant", "Got it 👍 Pick an option below, or type what you want me to do with it.", remember = false)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val uris = i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                if (!uris.isNullOrEmpty()) loadFiles(uris.take(5))
                i.getStringExtra(Intent.EXTRA_TEXT)?.let { setShared(it) }
                i.action = null
                addBubble("assistant", "Got it 👍 Pick an option below, or type what you want me to do with it.", remember = false)
            }
        }
    }

    private fun setShared(text: String) {
        sharedText = text.take(20_000)
        refreshAttachBar()
    }

    // ---------- Attachments ----------

    private fun chooseAttachment() {
        AlertDialog.Builder(this)
            .setTitle("Attach")
            .setItems(arrayOf("📷 Take a photo", "🖼 Choose photos or a PDF")) { _, which ->
                if (which == 0) takePhoto() else pickFiles()
            }
            .show()
    }

    private fun takePhoto() {
        val out = Uri.parse("content://${CaptureProvider.AUTHORITY}/capture.jpg")
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, out)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_CAMERA)
        } catch (e: ActivityNotFoundException) {
            addBubble("assistant", "⚠ No camera app found. Choose a photo instead.", remember = false)
        }
    }

    private fun pickFiles() {
        val i = Intent(Intent.ACTION_GET_CONTENT)
            .setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf", "text/plain"))
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_PICK)
        } catch (e: ActivityNotFoundException) {
            addBubble("assistant", "⚠ No file picker found on this phone.", remember = false)
        }
    }

    private fun loadFiles(uris: List<Uri>) {
        thread {
            for (u in uris) {
                try {
                    val a = Files.load(applicationContext, u)
                    runOnUiThread { if (pending.size < 5) pending.add(a); refreshAttachBar() }
                } catch (e: Exception) {
                    runOnUiThread { addBubble("assistant", "⚠ ${e.message ?: "Couldn't open that file."}", remember = false) }
                }
            }
        }
    }

    private fun refreshAttachBar() {
        attachBar.removeAllViews()
        val labels = pending.map { it.label } + listOfNotNull(sharedText?.let { "📝 \"" + it.take(30).replace('\n', ' ') + "…\"" })
        for (l in labels) attachBar.addView(TextView(this).apply {
            text = l
            textSize = 12f
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(Color.rgb(220, 228, 245)) }
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(6) })
        if (labels.isNotEmpty()) attachBar.addView(smallButton("✕") { pending.clear(); sharedText = null; refreshAttachBar() })
        val show = labels.isNotEmpty()
        attachBar.visibility = if (show) View.VISIBLE else View.GONE
        quickScroll.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun quick(label: String, instruction: String) {
        if (pending.isEmpty() && sharedText == null) return
        sendWithAttachments(label, instruction)
    }

    /** Sends a message together with any waiting attachments / shared text. */
    private fun sendWithAttachments(shown: String, instruction: String) {
        val files = ArrayList(pending)
        val shared = sharedText
        val task = buildString {
            append(instruction)
            if (shared != null) append("\n\n--- Shared text ---\n").append(shared)
        }
        val labels = files.map { it.label } + listOfNotNull(shared?.let { "📝 shared text" })
        val shownFull = if (labels.isEmpty()) shown else shown + "\n" + labels.joinToString("  ")
        pending.clear(); sharedText = null; refreshAttachBar()
        startTask(shownFull, task, files)
    }

    // ---------- Chat ----------

    private fun onSend() {
        running?.let { it.stopped = true; addBubble("assistant", "Stopping…", remember = false); return }
        val text = input.text.toString().trim()
        if (pending.isNotEmpty() || sharedText != null) {
            input.setText("")
            sendWithAttachments(text.ifEmpty { "Look at this" }, text.ifEmpty { "Look at this and tell me what's important or useful about it." })
            return
        }
        if (text.isEmpty()) return
        input.setText("")
        startTask(text, text)
    }

    private fun startTask(shown: String, task: String, files: List<Attachment> = emptyList()) {
        if (running != null) return
        val history = chat.toList()
        addBubble("user", shown, remember = false)
        chat.add("user" to (task.take(3000) + if (files.isEmpty()) "" else "\n[attached: " + files.joinToString { it.label } + "]"))
        val agent = Agent(
            applicationContext,
            say = { msg -> runOnUiThread { addBubble("assistant", msg) } },
            onFinish = { runOnUiThread { running = null; sendBtn.text = "Send"; afterReply() } }
        )
        running = agent
        sendBtn.text = "Stop"
        addBubble("assistant", "…thinking")
        agent.run(task, history, files)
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
        if (!isUser && remember && text != "…thinking" && !text.startsWith("🌐")) speakOut(text)
        messages.addView(tv, lp)
        scroller.post { scroller.fullScroll(View.FOCUS_DOWN) }
    }

    // ---------- Voice ----------

    private fun setupTts() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.setLanguage(Locale("en", "IN"))
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { finishedSpeaking() }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { finishedSpeaking() }
                })
                ttsReady = true
            }
        }
    }

    private fun finishedSpeaking() {
        speaking = maxOf(0, speaking - 1)
        if (speaking == 0) runOnUiThread { if (voiceChat && running == null) scroller.postDelayed({ if (voiceChat && running == null) listen() }, 400) }
    }

    private fun speakOut(text: String) {
        if (!(Store.speak(this) || voiceChat) || !ttsReady) return
        val clean = text.replace(Regex("https?://\\S+"), "link")
            .replace(Regex("[^\\p{L}\\p{N}\\p{P}\\s]"), "").trim()
        if (clean.isEmpty()) return
        speaking++
        tts?.speak(clean, TextToSpeech.QUEUE_ADD, null, "msg" + System.nanoTime())
    }

    /** In voice chat, listen again once the reply has finished being spoken. */
    private fun afterReply() {
        if (voiceChat && speaking == 0) scroller.postDelayed({ if (voiceChat && running == null && speaking == 0) listen() }, 600)
    }

    private fun startVoiceChat() {
        if (voiceChat) return
        voiceChat = true
        voiceBtn.text = "⏹"
        addBubble("assistant", "🗣 Voice chat on. Talk to me, and say \"stop\" or tap ⏹ to end.", remember = false)
        listen()
    }

    private fun stopVoiceChat(note: String) {
        if (!voiceChat) return
        voiceChat = false
        voiceBtn.text = "🗣"
        tts?.stop(); speaking = 0
        addBubble("assistant", note, remember = false)
    }

    private fun listen() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, if (voiceChat) "Voice chat: speak (say \"stop\" to end)" else "Speak to Pocket Assistant")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_VOICE)
        } catch (e: ActivityNotFoundException) {
            voiceChat = false; voiceBtn.text = "🗣"
            addBubble("assistant", "⚠ Voice typing isn't available on this phone. Install or update the Google app to use 🎤.", remember = false)
        }
    }

    @Deprecated("Uses the classic activity result API to stay dependency-free")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_VOICE -> {
                val heard = if (resultCode == RESULT_OK)
                    data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim() else null
                if (heard.isNullOrEmpty()) { stopVoiceChat("Voice chat ended."); return }
                if (voiceChat && STOP_WORDS.any { heard.lowercase().trim().trimEnd('.', '!') == it }) { stopVoiceChat("Voice chat ended. 👋"); return }
                if (pending.isNotEmpty() || sharedText != null) sendWithAttachments(heard, heard) else startTask(heard, heard)
            }
            REQ_PICK -> if (resultCode == RESULT_OK && data != null) {
                val uris = ArrayList<Uri>()
                val clip = data.clipData
                if (clip != null) {
                    for (k in 0 until clip.itemCount) clip.getItemAt(k).uri?.let { uris.add(it) }
                } else {
                    data.data?.let { uris.add(it) }
                }
                loadFiles(uris.take(5))
            }
            REQ_CAMERA -> if (resultCode == RESULT_OK) {
                loadFiles(listOf(Uri.parse("content://${CaptureProvider.AUTHORITY}/capture.jpg")))
            }
        }
    }

    // ---------- Permissions ----------

    private var wantsSettingsFallback = false

    private fun askPermissions() {
        val wanted = mutableListOf(Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            addBubble("assistant", "✅ Contacts and notifications are already allowed.", remember = false)
            return
        }
        if (wantsSettingsFallback && missing.any { !shouldShowRequestPermissionRationale(it) }) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            return
        }
        wantsSettingsFallback = true
        requestPermissions(missing.toTypedArray(), REQ_PERMS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMS) return
        val denied = permissions.filterIndexed { i, _ -> grantResults.getOrNull(i) != PackageManager.PERMISSION_GRANTED }
        if (denied.isNotEmpty()) addBubble("assistant",
            "Some permissions weren't allowed. Without contacts I need phone numbers; without notifications, reminders and briefings can't show. You can allow them any time in ⚙ Settings.",
            remember = false)
    }

    // ---------- Memory ----------

    private fun showMemory() {
        val mem = Store.memory(this)
        val text = if (mem.length() == 0) "Nothing saved yet.\n\nTell me things like \"Remember my sister's name is Priya\" or \"Remember I live in Pune\"."
        else (0 until mem.length()).joinToString("\n") { "• " + mem.optString(it) }
        AlertDialog.Builder(this)
            .setTitle("What I remember")
            .setMessage(text + "\n\nThis stays on your phone and is sent to Gemini with each message so I can use it.")
            .setPositiveButton("Close", null)
            .setNegativeButton("Forget all") { _, _ -> Store.clearMemory(this); addBubble("assistant", "🧹 I've forgotten everything you told me.", remember = false) }
            .show()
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
        val name = EditText(this).apply { hint = "Agent name, e.g. Cricket score"; setText(existing?.optString("name") ?: "") }
        val task = EditText(this).apply {
            hint = "What it should do, e.g. Look up the latest India cricket score"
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
        box.addView(TextView(this).apply {
            text = "Model (\"gemini-flash-latest\" always follows Google's newest Flash; if a model is out of free requests I switch to another automatically):"
            setPadding(0, dp(10), 0, 0)
        })
        box.addView(model)
        box.addView(Button(this).apply {
            text = "Find newest free models"
            isAllCaps = false
            setOnClickListener { findModels(key.text.toString().trim(), model) }
        })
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

    private fun findModels(key: String, field: EditText) {
        if (key.isBlank()) { field.error = "Add your key first"; return }
        thread {
            val result = try { Models.discover(key) } catch (e: Exception) { emptyList() }
            runOnUiThread {
                if (result.isEmpty()) { field.error = "Couldn't get the list. Check the key and internet."; return@runOnUiThread }
                Prefs.setModelCache(this, result)
                val options = (listOf(Prefs.DEFAULT_MODEL) + result).toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("Pick a model (newest first)")
                    .setItems(options) { _, which -> field.setText(options[which]) }
                    .show()
            }
        }
    }

    companion object {
        const val REQ_VOICE = 1
        const val REQ_PERMS = 2
        const val REQ_PICK = 3
        const val REQ_CAMERA = 4
        const val ACTION_VOICE = "com.pocket.assistant.VOICE"

        val STOP_WORDS = listOf("stop", "bye", "goodbye", "exit", "end", "quit", "band karo", "bas")

        val QUICK = listOf(
            "Summarise" to "Summarise this in a few short bullet points.",
            "Explain simply" to "Explain this to me simply, like I'm new to the topic.",
            "Draft a reply" to "Draft a short, polite reply I can send to this. Give just the reply text.",
            "Translate to Hindi" to "Translate this into simple Hindi.",
            "Key details" to "Pull out the key details: names, amounts, dates, deadlines and anything I must do.",
            "What should I do?" to "What should I do about this? Give clear next steps. If it looks like a scam or fraud, warn me."
        )
    }
}
