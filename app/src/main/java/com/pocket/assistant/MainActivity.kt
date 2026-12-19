package com.pocket.assistant

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.concurrent.thread

/** One chat message. Its text and chips update live while the reply streams in. */
class Msg(val id: Long, val role: String, initial: String, val files: List<Attachment> = emptyList(), val task: String = initial) {
    var text by mutableStateOf(initial)
    var streaming by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    val chips = mutableStateListOf<String>()
}

class AgentDef(val name: String, val task: String)

enum class VoiceState { Off, Listening, Thinking, Speaking }

class MainActivity : ComponentActivity() {

    // ---------- Screen state (Compose redraws automatically when these change) ----------
    val messages = mutableStateListOf<Msg>()
    var input by mutableStateOf("")
    var busy by mutableStateOf(false)
    var status by mutableStateOf("Ready")
    val pending = mutableStateListOf<Attachment>()
    var shared by mutableStateOf<String?>(null)
    var fast by mutableStateOf(true)
    var speakReplies by mutableStateOf(false)
    var voice by mutableStateOf(VoiceState.Off)
    var dictating by mutableStateOf(false)
    var transcript by mutableStateOf("")
    var level by mutableFloatStateOf(0f)
    var focusTick by mutableIntStateOf(0)
    val agents = mutableStateListOf<AgentDef>()
    val memory = mutableStateListOf<String>()

    var showSettings by mutableStateOf(false)
    var showMemory by mutableStateOf(false)
    var showAttach by mutableStateOf(false)
    var sheetFor by mutableStateOf<Msg?>(null)
    var editAgent by mutableStateOf<Int?>(null)   // -1 = new agent

    private val ui = Handler(Looper.getMainLooper())
    private var agent: Agent? = null
    private var nextId = System.currentTimeMillis()
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speaking = 0
    private var voiceRetries = 0
    private lateinit var engine: VoiceEngine
    private var afterPermission: (() -> Unit)? = null

    // ---------- System pickers and permission prompts ----------
    private val pickDocs = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> loadFiles(uris) }
    private val takePic = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) loadFiles(listOf(captureUri)) }
    private val askPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { !it }) toast("Some permissions weren't allowed. You can change this in ⋮ → Settings.")
        afterPermission?.let { cb -> afterPermission = null; if (result[Manifest.permission.RECORD_AUDIO] != false) cb() }
    }
    private val speechFallback = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val heard = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (res.resultCode == RESULT_OK && !heard.isNullOrBlank()) onHeard(heard) else { dictating = false; if (voice != VoiceState.Off) endVoice() }
    }
    private val captureUri: Uri get() = Uri.parse("content://${CaptureProvider.AUTHORITY}/capture.jpg")

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        fast = Prefs.fast(this)
        speakReplies = Store.speak(this)
        loadAgents(); loadMemory(); restoreChat()

        engine = VoiceEngine(this,
            onPartial = { t -> transcript = t; if (dictating) input = t },
            onFinal = { t -> onHeard(t) },
            onLevel = { l -> level = l },
            onError = { code -> onVoiceError(code) })
        setupTts()
        Notify.ensureChannel(this)
        Scheduler.restoreAll(this)

        setContent { PocketApp(this) }

        if (Prefs.apiKey(this).isBlank()) showSettings = true
        if (!Store.askedPermissions(this)) { Store.setAskedPermissions(this); requestBasicPermissions() }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        tts?.shutdown()
        engine.destroy()
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---------- Intents from Share, the widget and the quick-settings tile ----------

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        when (i.action) {
            ACTION_VOICE -> { i.action = null; ui.postDelayed({ startVoice() }, 300) }
            ACTION_ASK -> { i.action = null; focusTick++ }
            Intent.ACTION_SEND -> {
                i.getStringExtra(Intent.EXTRA_TEXT)?.let { shared = it.take(20_000) }
                @Suppress("DEPRECATION")
                val stream: Uri? = i.getParcelableExtra(Intent.EXTRA_STREAM)
                stream?.let { loadFiles(listOf(it)) }
                i.action = null
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val streams: ArrayList<Uri>? = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                streams?.let { loadFiles(it.take(5)) }
                i.getStringExtra(Intent.EXTRA_TEXT)?.let { shared = it.take(20_000) }
                i.action = null
            }
        }
    }

    // ---------- Sending ----------

    fun sendInput() {
        if (busy) { stop(); return }
        val text = input.trim()
        if (pending.isNotEmpty() || shared != null) {
            input = ""
            sendWithAttachments(text.ifEmpty { "Look at this" }, text.ifEmpty { "Look at this and tell me what's important or useful about it." })
            return
        }
        if (text.isEmpty()) return
        input = ""
        send(text, text)
    }

    fun quick(label: String, instruction: String) = sendWithAttachments(label, instruction)

    private fun sendWithAttachments(display: String, instruction: String) {
        val files = pending.toList()
        val s = shared
        val task = if (s != null) "$instruction\n\n--- Shared text ---\n$s" else instruction
        val shown = if (s != null) "$display\n📝 \"${s.take(60).replace('\n', ' ')}…\"" else display
        pending.clear(); shared = null
        send(shown, task, files)
    }

    fun send(display: String, task: String, files: List<Attachment> = emptyList()) {
        if (busy) return
        val history = messages.filter { !it.streaming && it.error == null && it.text.isNotBlank() }.map {
            val who = if (it.role == "user") "user" else "assistant"
            val extra = if (it.files.isEmpty()) "" else "\n[attached: " + it.files.joinToString { f -> f.label } + "]"
            val chips = if (it.chips.isEmpty()) "" else "\n" + it.chips.joinToString("\n")
            who to ((if (it.role == "user") it.task else it.text) + extra + chips)
        }
        messages.add(Msg(nextId++, "user", display, files, task))
        val reply = Msg(nextId++, "assistant", "").apply { streaming = true }
        messages.add(reply)
        busy = true
        status = "Thinking…"
        if (voice != VoiceState.Off) voice = VoiceState.Thinking

        val a = Agent(applicationContext,
            onText = { t -> ui.post { reply.text = t } },
            onAction = { r -> ui.post { reply.chips.add(r) } },
            onStatus = { s -> ui.post { status = s } },
            onDone = { err -> ui.post { finish(reply, err) } })
        agent = a
        a.run(task, history, files)
    }

    private fun finish(reply: Msg, err: String?) {
        reply.streaming = false
        if (err != null) reply.error = err
        if (reply.text.isBlank() && err == null && agent?.stopped == true) reply.text = "Stopped."
        busy = false
        status = "Ready"
        agent = null
        saveChat()
        val speakable = listOfNotNull(reply.text.takeIf { it.isNotBlank() }, err).joinToString(". ") +
            if (reply.chips.isEmpty()) "" else ". " + reply.chips.joinToString(". ")
        if (voice != VoiceState.Off) {
            if (speakable.isNotBlank()) { voice = VoiceState.Speaking; speak(speakable) } else listenAgain()
        } else if (speakReplies && speakable.isNotBlank()) speak(speakable)
    }

    fun stop() { agent?.stopped = true }

    fun retry(m: Msg) {
        if (busy) return
        val idx = messages.indexOf(m)
        if (idx <= 0) return
        val user = messages[idx - 1]
        if (user.role != "user") return
        messages.removeAt(idx); messages.removeAt(idx - 1)
        send(user.text, user.task, user.files)
    }

    fun clearChat() {
        stop()
        messages.clear()
        saveChat()
        tts?.stop()
    }

    // ---------- Attachments ----------

    fun pickFiles() { showAttach = false; pickDocs.launch(arrayOf("image/*", "application/pdf", "text/plain")) }
    fun takePhoto() {
        showAttach = false
        try { takePic.launch(captureUri) } catch (e: Exception) { toast("No camera app found. Choose a photo instead.") }
    }

    private fun loadFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        thread {
            for (u in uris) {
                try {
                    val a = Files.load(applicationContext, u)
                    ui.post { if (pending.size < 5) pending.add(a) }
                } catch (e: Exception) {
                    ui.post { toast(e.message ?: "Couldn't open that file.") }
                }
            }
        }
    }

    fun clearAttachments() { pending.clear(); shared = null }

    // ---------- Voice ----------

    private fun withMic(then: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) then()
        else { afterPermission = then; askPerms.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }
    }

    /** The mic in the message bar: speak once, see the words appear, then it sends. */
    fun dictate() {
        if (dictating) { engine.stop(); return }
        withMic {
            dictating = true
            transcript = ""
            if (engine.available) engine.start() else fallbackListen()
        }
    }

    fun startVoice() {
        if (voice != VoiceState.Off) return
        withMic {
            voiceRetries = 0
            voice = VoiceState.Listening
            transcript = ""
            tts?.stop(); speaking = 0
            if (engine.available) engine.start() else fallbackListen()
        }
    }

    fun endVoice() {
        voice = VoiceState.Off
        engine.cancel()
        tts?.stop(); speaking = 0
        level = 0f
    }

    /** Tap the orb: interrupt speaking and listen. */
    fun tapOrb() {
        when (voice) {
            VoiceState.Speaking -> { tts?.stop(); speaking = 0; listenAgain() }
            VoiceState.Listening -> engine.stop()
            else -> {}
        }
    }

    private fun listenAgain() {
        if (voice == VoiceState.Off) return
        voice = VoiceState.Listening
        transcript = ""
        ui.postDelayed({ if (voice == VoiceState.Listening) { if (engine.available) engine.start() else fallbackListen() } }, 250)
    }

    private fun fallbackListen() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
        try { speechFallback.launch(i) } catch (e: Exception) {
            dictating = false; voice = VoiceState.Off
            toast("Voice typing isn't available. Install or update the Google app.")
        }
    }

    private fun onHeard(text: String) {
        level = 0f
        if (dictating) {
            dictating = false
            input = text
            sendInput()
            return
        }
        if (voice == VoiceState.Off) return
        transcript = text
        if (STOP_WORDS.any { text.lowercase().trim().trimEnd('.', '!') == it }) { endVoice(); return }
        voiceRetries = 0
        if (pending.isNotEmpty() || shared != null) sendWithAttachments(text, text) else send(text, text)
    }

    private fun onVoiceError(code: Int) {
        if (dictating) {
            dictating = false
            if (code != SpeechRecognizer.ERROR_NO_MATCH && code != SpeechRecognizer.ERROR_SPEECH_TIMEOUT && code != SpeechRecognizer.ERROR_CLIENT)
                toast("Couldn't hear that. Try again.")
            return
        }
        if (voice != VoiceState.Listening) return
        if ((code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) && voiceRetries < 2) {
            voiceRetries++
            listenAgain()
        } else if (code == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
            endVoice(); toast("Microphone permission is needed for voice chat.")
        } else if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
            endVoice()
        }
    }

    private fun setupTts() {
        tts = TextToSpeech(this) { st ->
            if (st == TextToSpeech.SUCCESS) {
                tts?.setLanguage(Locale("en", "IN"))
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { ui.post { spoke() } }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { ui.post { spoke() } }
                })
                ttsReady = true
            }
        }
    }

    private fun spoke() {
        speaking = maxOf(0, speaking - 1)
        if (speaking == 0 && voice == VoiceState.Speaking) listenAgain()
    }

    fun speak(text: String) {
        val clean = text.replace(Regex("https?://\\S+"), "link")
            .replace(Regex("[*_`#>]"), "")
            .replace(Regex("[^\\p{L}\\p{N}\\p{P}\\s]"), "").trim()
        if (!ttsReady || clean.isEmpty()) { if (voice == VoiceState.Speaking) listenAgain(); return }
        speaking++
        tts?.speak(clean, TextToSpeech.QUEUE_ADD, null, "u" + System.nanoTime())
    }

    fun toggleSpeakReplies() {
        speakReplies = !speakReplies
        Store.setSpeak(this, speakReplies)
        if (!speakReplies) tts?.stop()
        toast(if (speakReplies) "I'll read replies aloud" else "Voice replies off")
    }

    fun toggleFast() {
        fast = !fast
        Prefs.setFast(this, fast)
    }

    // ---------- Message actions ----------

    fun copy(text: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Pocket Assistant", text))
        if (Build.VERSION.SDK_INT < 33) toast("Copied")
    }

    fun share(text: String) {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share"))
    }

    fun readAloud(text: String) { tts?.stop(); speaking = 0; speak(text) }

    // ---------- Agents and memory ----------

    private fun loadAgents() {
        agents.clear()
        val a = Prefs.agents(this)
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { agents.add(AgentDef(it.optString("name"), it.optString("task"))) }
    }

    fun saveAgent(index: Int, name: String, task: String) {
        if (name.isBlank() || task.isBlank()) return
        val d = AgentDef(name.trim(), task.trim())
        if (index in agents.indices) agents[index] = d else agents.add(d)
        persistAgents()
    }

    fun deleteAgent(index: Int) { if (index in agents.indices) { agents.removeAt(index); persistAgents() } }

    private fun persistAgents() {
        val arr = JSONArray()
        for (a in agents) arr.put(JSONObject().put("name", a.name).put("task", a.task))
        Prefs.saveAgents(this, arr)
    }

    fun runAgent(a: AgentDef) = send("▶ ${a.name}", a.task)

    fun loadMemory() {
        memory.clear()
        val m = Store.memory(this)
        for (i in 0 until m.length()) memory.add(m.optString(i))
    }

    fun forgetAt(i: Int) { Store.removeMemoryAt(this, i); loadMemory() }
    fun forgetAll() { Store.clearMemory(this); loadMemory() }

    // ---------- Settings ----------

    fun saveSettings(key: String, model: String) { Prefs.save(this, key, model) }

    fun findModels(key: String, done: (List<String>) -> Unit) {
        thread {
            val list = try { Models.discover(key.trim()) } catch (e: Exception) { emptyList() }
            if (list.isNotEmpty()) Prefs.setModelCache(this, list)
            ui.post { done(list) }
        }
    }

    fun requestBasicPermissions() {
        val wanted = mutableListOf(Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) { toast("Contacts and notifications are already allowed ✅"); return }
        askPerms.launch(missing.toTypedArray())
    }

    fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { }
    }

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    // ---------- Saving the chat between sessions ----------

    private fun saveChat() {
        val arr = JSONArray()
        for (m in messages.takeLast(60)) {
            if (m.streaming) continue
            val labels = m.files.joinToString("  ") { it.label }
            arr.put(JSONObject()
                .put("r", m.role)
                .put("t", (m.text + if (labels.isEmpty()) "" else "\n$labels").take(5000))
                .put("k", m.task.take(3000))
                .put("e", m.error ?: "")
                .put("c", JSONArray(m.chips.toList())))
        }
        getSharedPreferences("pocket", MODE_PRIVATE).edit().putString("chat_v2", arr.toString()).apply()
    }

    private fun restoreChat() {
        try {
            val arr = JSONArray(getSharedPreferences("pocket", MODE_PRIVATE).getString("chat_v2", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val m = Msg(nextId++, o.optString("r"), o.optString("t"), task = o.optString("k").ifBlank { o.optString("t") })
                o.optString("e").takeIf { it.isNotBlank() }?.let { m.error = it }
                o.optJSONArray("c")?.let { c -> for (k in 0 until c.length()) m.chips.add(c.optString(k)) }
                messages.add(m)
            }
        } catch (e: Exception) { }
    }

    companion object {
        const val ACTION_VOICE = "com.pocket.assistant.VOICE"
        const val ACTION_ASK = "com.pocket.assistant.ASK"
        val STOP_WORDS = listOf("stop", "bye", "goodbye", "exit", "end", "quit", "band karo", "bas", "that's all")
    }
}
