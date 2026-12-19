package com.pocket.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.InputType
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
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

    private lateinit var pal: Palette
    private lateinit var messages: LinearLayout
    private lateinit var scroller: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: TextView
    private lateinit var agentRow: LinearLayout
    private lateinit var speakBtn: TextView
    private lateinit var voiceBtn: TextView
    private lateinit var statusText: TextView
    private lateinit var attachBar: LinearLayout
    private lateinit var quickRow: LinearLayout
    private lateinit var quickScroll: HorizontalScrollView

    private val chat = ArrayList<Pair<String, String>>()     // what Gemini sees: (who, text)
    private val shownLog = ArrayList<Pair<String, String>>() // what the screen shows: (who, text)
    private var running: Agent? = null

    private val pending = ArrayList<Attachment>()
    private var sharedText: String? = null

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    @Volatile private var speaking = 0
    private var voiceChat = false

    private val ui = Handler(Looper.getMainLooper())
    private var typingView: TextView? = null
    private var typingStep = 0

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Int) = v * resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pal = Palette(Palette.isDark(this))
        window.statusBarColor = pal.accent
        window.navigationBarColor = if (Palette.isDark(this)) pal.surface else Color.BLACK

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
        }
        root.addView(buildHeader())

        // Saved agents as chips
        agentRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(8), dp(10), dp(6))
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(agentRow)
        })

        // Messages
        messages = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(12))
        }
        scroller = ScrollView(this).apply { addView(messages); isVerticalScrollBarEnabled = false }
        root.addView(scroller, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // Attachments waiting to be sent + one-tap prompts
        attachBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(2))
            visibility = View.GONE
        }
        root.addView(attachBar)
        quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(2), dp(10), dp(4))
        }
        quickScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(quickRow)
        }
        root.addView(quickScroll)
        for ((label, instruction) in QUICK) quickRow.addView(chip(label) { quick(instruction, label) })

        root.addView(buildInputBar())
        setContentView(root)

        refreshAgents()
        restoreChat()
        if (shownLog.isEmpty()) showWelcome()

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
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---------- Building the screen ----------

    private fun buildHeader(): View {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pal.gradient()
            setPadding(dp(14), dp(10), dp(6), dp(12))
            elevation = dpf(4)
        }
        val avatar = TextView(this).apply {
            text = "✦"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = pal.rounded(Color.argb(55, 255, 255, 255), dpf(20))
        }
        header.addView(avatar, LinearLayout.LayoutParams(dp(40), dp(40)))
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, 0, 0)
        }
        titles.addView(TextView(this).apply {
            text = "Pocket Assistant"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        statusText = TextView(this).apply {
            text = "Ready"
            textSize = 12f
            setTextColor(Color.argb(210, 255, 255, 255))
        }
        titles.addView(statusText)
        header.addView(titles, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        voiceBtn = headerIcon("🗣") { if (voiceChat) stopVoiceChat("Voice chat ended.") else startVoiceChat() }
        speakBtn = headerIcon(if (Store.speak(this)) "🔊" else "🔇") {
            val on = !Store.speak(this)
            Store.setSpeak(this, on)
            speakBtn.text = if (on) "🔊" else "🔇"
            if (!on && !voiceChat) tts?.stop()
            note(if (on) "I'll read my replies aloud." else "Voice replies off.")
        }
        header.addView(voiceBtn)
        header.addView(speakBtn)
        header.addView(headerIcon("🧠") { showMemory() })
        header.addView(headerIcon("⋮") { showMenu() })
        return header
    }

    private fun buildInputBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(10))
            setBackgroundColor(pal.surface)
            elevation = dpf(8)
        }
        bar.addView(roundIcon("📎", pal.surface2) { chooseAttachment() })
        input = EditText(this).apply {
            hint = "Message Pocket Assistant…"
            setHintTextColor(pal.subtext)
            setTextColor(pal.text)
            textSize = 15f
            maxLines = 5
            background = pal.rounded(pal.surface2, dpf(22))
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        bar.addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(6); marginEnd = dp(6) })
        bar.addView(roundIcon("🎤", pal.surface2) { listen() })
        sendBtn = roundIcon("➤", 0) { onSend() }.apply {
            background = pal.gradient(dpf(22))
            setTextColor(Color.WHITE)
        }
        bar.addView(sendBtn, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(6) })
        return bar
    }

    private fun ripple(): android.graphics.drawable.Drawable? {
        val tv = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        return if (tv.resourceId != 0) getDrawable(tv.resourceId) else null
    }

    private fun headerIcon(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 18f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = ripple()
        layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
        setOnClickListener { onClick() }
    }

    private fun roundIcon(label: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 17f
        gravity = Gravity.CENTER
        setTextColor(pal.text)
        if (color != 0) background = pal.rounded(color, dpf(22))
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        foreground = ripple()
        setOnClickListener { onClick() }
    }

    private fun chip(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 13f
        setTextColor(pal.chipText)
        setTypeface(typeface, Typeface.BOLD)
        background = pal.rounded(pal.chip, dpf(18))
        setPadding(dp(14), dp(8), dp(14), dp(8))
        foreground = ripple()
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun dialog() = AlertDialog.Builder(this,
        if (Palette.isDark(this)) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)

    private fun setStatus(s: String) { statusText.text = s }

    // ---------- Welcome ----------

    private fun showWelcome() {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.rounded(pal.surface, dpf(22))
            setPadding(dp(18), dp(18), dp(18), dp(14))
            elevation = dpf(2)
            tag = "welcome"
        }
        card.addView(TextView(this).apply {
            text = "✦  Hi! How can I help today?"
            textSize = 19f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(pal.text)
        })
        card.addView(TextView(this).apply {
            text = "Chat, photos & PDFs, live news and weather, reminders, voice, and messages ready to send. Tap an idea to try it:"
            textSize = 14f
            setTextColor(pal.subtext)
            setPadding(0, dp(6), 0, dp(10))
        })
        for (idea in IDEAS) {
            card.addView(TextView(this).apply {
                text = idea
                textSize = 14f
                setTextColor(pal.text)
                background = pal.rounded(pal.surface2, dpf(14))
                setPadding(dp(14), dp(10), dp(14), dp(10))
                foreground = ripple()
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) }
                setOnClickListener { val q = idea.substringAfter("  "); startTask(q, q) }
            })
        }
        card.addView(TextView(this).apply {
            text = "Tip: Share → Ask Pocket Assistant works from any app. Add the widget to your home screen, or the \"Pocket voice\" tile to quick settings."
            textSize = 12f
            setTextColor(pal.subtext)
            setPadding(0, dp(12), 0, 0)
        })
        messages.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        animateIn(card)
    }

    private fun removeWelcome() {
        for (i in messages.childCount - 1 downTo 0) if (messages.getChildAt(i).tag == "welcome") messages.removeViewAt(i)
    }

    // ---------- Menu ----------

    private fun showMenu() {
        val items = arrayOf("⚙  Settings", "🔔  Allow permissions", "🗑  Clear chat", "ℹ  What can you do?")
        dialog().setItems(items) { _, which ->
            when (which) {
                0 -> showSettings()
                1 -> askPermissions()
                2 -> clearChat()
                3 -> startTask("What can you do?", "Briefly list everything you can do for me in this app, grouped with emojis.")
            }
        }.show()
    }

    private fun clearChat() {
        chat.clear(); shownLog.clear(); saveChat()
        messages.removeAllViews(); tts?.stop()
        showWelcome()
    }

    // ---------- Shared from other apps, widget and tile ----------

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        when (i.action) {
            ACTION_VOICE -> { i.action = null; startVoiceChat() }
            ACTION_ASK -> {
                i.action = null
                input.requestFocus()
                input.postDelayed({
                    (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
                }, 250)
            }
            Intent.ACTION_SEND -> {
                i.getStringExtra(Intent.EXTRA_TEXT)?.let { setShared(it) }
                @Suppress("DEPRECATION")
                val uri = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (uri != null) loadFiles(listOf(uri))
                i.action = null
                note("Got it 👍 Tap an option below, or type what you'd like me to do with it.")
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val uris = i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                if (!uris.isNullOrEmpty()) loadFiles(uris.take(5))
                i.getStringExtra(Intent.EXTRA_TEXT)?.let { setShared(it) }
                i.action = null
                note("Got it 👍 Tap an option below, or type what you'd like me to do with it.")
            }
        }
    }

    private fun setShared(text: String) {
        sharedText = text.take(20_000)
        refreshAttachBar()
    }

    // ---------- Attachments ----------

    private fun chooseAttachment() {
        dialog().setTitle("Attach")
            .setItems(arrayOf("📷  Take a photo", "🖼  Choose photos or a PDF")) { _, which ->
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
            note("⚠ No camera app found. Choose a photo instead.")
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
            note("⚠ No file picker found on this phone.")
        }
    }

    private fun loadFiles(uris: List<Uri>) {
        thread {
            for (u in uris) {
                try {
                    val a = Files.load(applicationContext, u)
                    runOnUiThread { if (pending.size < 5) pending.add(a); refreshAttachBar() }
                } catch (e: Exception) {
                    runOnUiThread { note("⚠ ${e.message ?: "Couldn't open that file."}") }
                }
            }
        }
    }

    private fun refreshAttachBar() {
        attachBar.removeAllViews()
        val labels = pending.map { it.label } + listOfNotNull(sharedText?.let { "📝 \"" + it.take(28).replace('\n', ' ') + "…\"" })
        val inner = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (l in labels) inner.addView(TextView(this).apply {
            text = l
            textSize = 12f
            setTextColor(pal.text)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = pal.rounded(pal.surface, dpf(12), dp(1), pal.chip)
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        attachBar.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(inner) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (labels.isNotEmpty()) {
            val x = roundIcon("✕", pal.surface2) { pending.clear(); sharedText = null; refreshAttachBar() }
            attachBar.addView(x, LinearLayout.LayoutParams(dp(34), dp(34)))
        }
        val show = labels.isNotEmpty()
        attachBar.visibility = if (show) View.VISIBLE else View.GONE
        quickScroll.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun quick(instruction: String, label: String) {
        if (pending.isEmpty() && sharedText == null) return
        sendWithAttachments(label, instruction)
    }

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
        running?.let { it.stopped = true; note("Stopping…"); return }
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
        removeWelcome()
        val history = chat.toList()
        bubble("user", shown)
        chat.add("user" to (task.take(3000) + if (files.isEmpty()) "" else "\n[attached: " + files.joinToString { it.label } + "]"))
        saveChat()
        val agent = Agent(
            applicationContext,
            say = { msg -> runOnUiThread { assistantSays(msg) } },
            onFinish = { runOnUiThread { running = null; sendBtn.text = "➤"; hideTyping(); setStatus(if (voiceChat) "Voice chat on" else "Ready"); afterReply() } }
        )
        running = agent
        sendBtn.text = "■"
        setStatus(if (files.isEmpty()) "Thinking…" else "Reading your file…")
        showTyping()
        agent.run(task, history, files)
    }

    private fun assistantSays(msg: String) {
        hideTyping()
        if (msg.startsWith("🌐")) { setStatus("Looking it up live…"); showTyping(); return }
        chat.add("assistant" to msg)
        bubble("assistant", msg)
        saveChat()
        speakOut(msg)
    }

    /** A short note from the assistant that isn't part of the conversation. */
    private fun note(msg: String) {
        removeWelcome()
        bubble("assistant", msg, save = false)
    }

    private fun bubble(who: String, text: String, save: Boolean = true, animate: Boolean = true) {
        if (save) shownLog.add(who to text)
        val isUser = who == "user"
        val r = dpf(20); val small = dpf(6)
        val tv = TextView(this).apply {
            textSize = 15f
            setLineSpacing(0f, 1.15f)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            if (isUser) {
                this.text = text
                setTextColor(Color.WHITE)
                background = pal.gradient().apply { cornerRadii = floatArrayOf(r, r, small, small, r, r, r, r) }
            } else {
                this.text = Markdown.render(text, pal.codeBg)
                setTextColor(pal.text)
                setLinkTextColor(pal.chipText)
                background = pal.rounded(pal.surface, 0f).apply { cornerRadii = floatArrayOf(small, small, r, r, r, r, r, r) }
                elevation = dpf(1)
                Linkify.addLinks(this, Linkify.WEB_URLS or Linkify.PHONE_NUMBERS or Linkify.EMAIL_ADDRESSES)
                movementMethod = LinkMovementMethod.getInstance()
            }
            maxWidth = (resources.displayMetrics.widthPixels * 0.84).toInt()
            setOnLongClickListener { bubbleMenu(text); true }
        }
        val lp = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = if (isUser) Gravity.END else Gravity.START
            topMargin = dp(8)
        }
        messages.addView(tv, lp)
        if (animate) animateIn(tv)
        scroller.post { scroller.fullScroll(View.FOCUS_DOWN) }
    }

    private fun animateIn(v: View) {
        v.alpha = 0f; v.translationY = dpf(10)
        v.animate().alpha(1f).translationY(0f).setDuration(220).start()
    }

    private fun bubbleMenu(text: String) {
        dialog().setItems(arrayOf("📋  Copy", "📤  Share", "🔊  Read aloud")) { _, which ->
            when (which) {
                0 -> {
                    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Pocket Assistant", text))
                    if (Build.VERSION.SDK_INT < 33) note("Copied ✅")
                }
                1 -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share"))
                2 -> if (ttsReady) { speaking++; tts?.speak(cleanForSpeech(text), TextToSpeech.QUEUE_FLUSH, null, "one" + System.nanoTime()) }
            }
        }.show()
    }

    // Animated "typing" dots while waiting
    private val typingTick = object : Runnable {
        override fun run() {
            val tv = typingView ?: return
            typingStep = (typingStep + 1) % 3
            tv.text = listOf("●  ○  ○", "○  ●  ○", "○  ○  ●")[typingStep]
            ui.postDelayed(this, 350)
        }
    }

    private fun showTyping() {
        if (typingView != null) return
        val tv = TextView(this).apply {
            text = "●  ○  ○"
            textSize = 13f
            setTextColor(pal.accent2)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = pal.rounded(pal.surface, dpf(18))
        }
        messages.addView(tv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        typingView = tv
        ui.postDelayed(typingTick, 350)
        scroller.post { scroller.fullScroll(View.FOCUS_DOWN) }
    }

    private fun hideTyping() {
        typingView?.let { messages.removeView(it) }
        typingView = null
        ui.removeCallbacks(typingTick)
    }

    // ---------- Saving the chat ----------

    private fun saveChat() {
        val prefs = getSharedPreferences("pocket", MODE_PRIVATE)
        fun enc(list: List<Pair<String, String>>) = JSONArray().also { a ->
            for ((w, t) in list.takeLast(80)) a.put(JSONObject().put("w", w).put("t", t.take(4000)))
        }.toString()
        prefs.edit().putString("chat_hist", enc(chat)).putString("chat_view", enc(shownLog)).apply()
    }

    private fun restoreChat() {
        val prefs = getSharedPreferences("pocket", MODE_PRIVATE)
        fun dec(s: String?): List<Pair<String, String>> = try {
            val a = JSONArray(s ?: "[]")
            (0 until a.length()).map { k -> a.getJSONObject(k).let { o -> o.optString("w") to o.optString("t") } }
        } catch (e: Exception) { emptyList() }
        chat.addAll(dec(prefs.getString("chat_hist", null)))
        for ((w, t) in dec(prefs.getString("chat_view", null))) {
            shownLog.add(w to t)
            bubble(w, t, save = false, animate = false)
        }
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
        if (speaking == 0) ui.postDelayed({ if (voiceChat && running == null && speaking == 0) listen() }, 400)
    }

    private fun cleanForSpeech(text: String) = text.replace(Regex("https?://\\S+"), "link")
        .replace(Regex("[*_`#]"), "")
        .replace(Regex("[^\\p{L}\\p{N}\\p{P}\\s]"), "").trim()

    private fun speakOut(text: String) {
        if (!(Store.speak(this) || voiceChat) || !ttsReady) return
        val clean = cleanForSpeech(text)
        if (clean.isEmpty()) return
        speaking++
        tts?.speak(clean, TextToSpeech.QUEUE_ADD, null, "msg" + System.nanoTime())
    }

    private fun afterReply() {
        if (voiceChat && speaking == 0) ui.postDelayed({ if (voiceChat && running == null && speaking == 0) listen() }, 600)
    }

    private fun startVoiceChat() {
        if (voiceChat) return
        voiceChat = true
        voiceBtn.text = "⏹"
        setStatus("Voice chat on")
        note("🗣 Voice chat on. Talk to me, and say \"stop\" or tap ⏹ to end.")
        listen()
    }

    private fun stopVoiceChat(msg: String) {
        if (!voiceChat) return
        voiceChat = false
        voiceBtn.text = "🗣"
        tts?.stop(); speaking = 0
        setStatus("Ready")
        note(msg)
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
            note("⚠ Voice typing isn't available on this phone. Install or update the Google app to use 🎤.")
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
        if (missing.isEmpty()) { note("✅ Contacts and notifications are already allowed."); return }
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
        if (denied.isNotEmpty()) note("Some permissions weren't allowed. Without contacts I need phone numbers; without notifications, reminders and briefings can't show. You can allow them any time from ⋮ → Allow permissions.")
    }

    // ---------- Memory ----------

    private fun showMemory() {
        val mem = Store.memory(this)
        val text = if (mem.length() == 0) "Nothing saved yet.\n\nTell me things like \"Remember my sister's name is Priya\" or \"Remember I live in Pune\"."
        else (0 until mem.length()).joinToString("\n") { "• " + mem.optString(it) }
        dialog()
            .setTitle("🧠  What I remember")
            .setMessage(text + "\n\nThis stays on your phone and is sent to Gemini with each message so I can use it.")
            .setPositiveButton("Close", null)
            .setNegativeButton("Forget all") { _, _ -> Store.clearMemory(this); note("🧹 I've forgotten everything you told me.") }
            .show()
    }

    // ---------- Agents ----------

    private fun refreshAgents() {
        agentRow.removeAllViews()
        val list = Prefs.agents(this)
        for (i in 0 until list.length()) {
            val a = list.getJSONObject(i)
            val c = chip("▶  " + a.optString("name")) { startTask("Run agent: ${a.optString("name")}", a.optString("task")) }
            c.setOnLongClickListener { editAgent(i); true }
            agentRow.addView(c)
        }
        agentRow.addView(chip("＋  Agent") { editAgent(-1) })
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
        val d = dialog()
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
            text = "Model (\"gemini-flash-latest\" always follows Google's newest Flash; if a model is out of free requests I switch automatically):"
            setPadding(0, dp(10), 0, 0)
        })
        box.addView(model)
        box.addView(TextView(this).apply {
            text = "🔎  Find newest free models"
            setTextColor(pal.accent)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(12), 0, dp(4))
            setOnClickListener { findModels(key.text.toString().trim(), model) }
        })
        dialog()
            .setTitle("⚙  Settings")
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
                dialog().setTitle("Pick a model (newest first)")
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
        const val ACTION_ASK = "com.pocket.assistant.ASK"

        val STOP_WORDS = listOf("stop", "bye", "goodbye", "exit", "end", "quit", "band karo", "bas")

        val IDEAS = listOf(
            "🌦  What's the weather in Mumbai today?",
            "📰  Give me today's top 5 news headlines",
            "🔔  Remind me at 6 pm to call Mom",
            "🗓  Help me plan my day"
        )

        val QUICK = listOf(
            "Summarise" to "Summarise this in a few short bullet points.",
            "Explain simply" to "Explain this to me simply, like I'm new to the topic.",
            "Draft a reply" to "Draft a short, polite reply I can send to this. Give just the reply text.",
            "Translate to Hindi" to "Translate this into simple Hindi.",
            "Key details" to "Pull out the key details: names, amounts, dates, deadlines and anything I must do.",
            "Is this a scam?" to "Is this a scam, fraud or phishing attempt? Explain the warning signs and what I should do."
        )
    }
}
