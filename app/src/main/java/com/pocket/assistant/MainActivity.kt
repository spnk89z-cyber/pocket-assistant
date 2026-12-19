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
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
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
    val suggestions = mutableStateListOf<String>()
}

/** One line in the live translator: who spoke, what they said, and the translation. */
class TrLine(val side: Int, val original: String, val translated: String)

class AgentDef(val name: String, val task: String)

enum class VoiceState { Off, Listening, Thinking, Speaking }

class MainActivity : FragmentActivity() {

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

    // Hub screens
    var showHub by mutableStateOf(false)
    var showLists by mutableStateOf(false)
    var showExpenses by mutableStateOf(false)
    var showNotes by mutableStateOf(false)
    var showToday by mutableStateOf(false)
    var showChats by mutableStateOf(false)
    var showBills by mutableStateOf(false)
    var showPeople by mutableStateOf(false)
    var showGoals by mutableStateOf(false)
    var showHabits by mutableStateOf(false)
    var showMeds by mutableStateOf(false)
    var showCalc by mutableStateOf(false)
    var showBackup by mutableStateOf(false)

    // Phase 3
    var showVault by mutableStateOf(false)
    var showBank by mutableStateOf(false)
    var bankStatus by mutableStateOf("")
    var tagFor by mutableStateOf<JSONObject?>(null)
    var showRecorder by mutableStateOf(false)
    var recording by mutableStateOf(false)
    var driving by mutableStateOf(false)
    var wakeOn by mutableStateOf(false)
    var wakeListening by mutableStateOf(false)
    var scanPdf by mutableStateOf<Uri?>(null)
    var scanPages by mutableStateOf<List<Uri>>(emptyList())
    var needsSetup by mutableStateOf(false)
    var setupStatus by mutableStateOf("")
    private var resumed = false
    private var speakNext = false
    var dataTick by mutableIntStateOf(0)          // bump to refresh lists, expenses, notes
    var theme by mutableStateOf("system")
    var assistantName by mutableStateOf("Pocket")
    var locked by mutableStateOf(false)
    var quiz by mutableStateOf<JSONObject?>(null)

    // Live translator
    var translatorOpen by mutableStateOf(false)
    var trFrom by mutableStateOf("en-IN")
    var trTo by mutableStateOf("hi-IN")
    var trListening by mutableStateOf<Int?>(null)
    var trBusy by mutableStateOf(false)
    val trLines = mutableStateListOf<TrLine>()

    // Phase 1
    var update by mutableStateOf<Updates.Info?>(null)
    var updateDismissed by mutableStateOf(false)
    private var backgroundAt = 0L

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
        if (result.values.any { !it }) toast("Some permissions weren't allowed. You can change this in Settings.")
        refreshLocation(); dataTick++
        afterPermission?.let { cb -> afterPermission = null; if (result[Manifest.permission.RECORD_AUDIO] != false) cb() }
    }
    private val speechFallback = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val heard = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (res.resultCode == RESULT_OK && !heard.isNullOrBlank()) onHeard(heard) else { dictating = false; if (voice != VoiceState.Off) endVoice() }
    }
    private val exportDoc = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { writeTo(it, Backup.export(this), "Backup saved ✅") }
    }
    private val exportCsv = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let { writeTo(it, Backup.expensesCsv(this), "Expenses exported ✅") }
    }
    private val importDoc = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { restoreFrom(it) } }
    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == RESULT_OK) {
            val r = GmsDocumentScanningResult.fromActivityResultIntent(res.data)
            scanPages = r?.pages?.map { it.imageUri } ?: emptyList()
            scanPdf = r?.pdf?.uri
        }
    }
    private val savePdf = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val src = scanPdf
        if (uri != null && src != null) try {
            contentResolver.openInputStream(src)?.use { inp -> contentResolver.openOutputStream(uri)?.use { inp.copyTo(it) } }
            toast("PDF saved ✅")
        } catch (e: Exception) { toast("Couldn't save the PDF.") }
    }
    private val pickStatement = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { importStatement(it) } }
    private val captureUri: Uri get() = Uri.parse("content://${CaptureProvider.AUTHORITY}/capture.jpg")

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        fast = Prefs.fast(this)
        speakReplies = Store.speak(this)
        theme = Data.theme(this)
        assistantName = Data.assistantName(this)
        locked = Data.lockOn(this)
        loadAgents(); loadMemory(); restoreChat()

        engine = VoiceEngine(this,
            onPartial = { t -> if (wakeListening) checkWake(t, false) else { transcript = t; if (dictating) input = t } },
            onFinal = { t -> if (wakeListening) checkWake(t, true) else if (trListening != null) translateHeard(t) else onHeard(t) },
            onLevel = { l -> level = l },
            onError = { code -> if (wakeListening) { wakeListening = false; ui.postDelayed({ startWake() }, 800) } else if (trListening != null) { trListening = null } else onVoiceError(code) })
        setupTts()
        Notify.ensureChannel(this)
        Scheduler.restoreAll(this)

        setContent { PocketApp(this) }
        refreshLocation()
        Alerts.schedule(this)
        Habits.scheduleAll(this)
        checkUpdates(false)

        needsSetup = Prefs.apiKey(this).isBlank()
        wakeOn = Smart.on(this, "wake_word") && Smart.prefs(this).contains("wake_word")
        if (!Store.askedPermissions(this)) { Store.setAskedPermissions(this); requestBasicPermissions() }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        if (Data.lockOn(this) && backgroundAt > 0 && System.currentTimeMillis() - backgroundAt > 60_000) locked = true
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (locked) ui.postDelayed({ unlock() }, 250)
        ui.postDelayed({ startWake() }, 600)
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        stopWake()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && (needsSetup || showSettings)) checkClipboardForKey()
    }

    override fun onStop() {
        super.onStop()
        backgroundAt = System.currentTimeMillis()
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
            ACTION_OPEN -> { val sc = i.getStringExtra("screen").orEmpty(); i.action = null; openScreen(when (sc) { "agenda" -> "calendar"; "todo" -> "lists"; "money" -> "expenses"; else -> sc }) }
            ACTION_ASK -> {
                val prompt = i.getStringExtra("prompt")
                i.action = null; i.removeExtra("prompt")
                if (!prompt.isNullOrBlank()) ui.postDelayed({ send(prompt, prompt) }, 400) else focusTick++
            }
            Intent.ACTION_PROCESS_TEXT -> {
                val txt = i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
                if (Bank.looksLikeBankSms(txt)) { i.action = null; importSmsText(txt); return }
                txt.takeIf { it.isNotBlank() }?.let { shared = it.take(20_000) }
                i.action = null
            }
            Intent.ACTION_SEND -> {
                val txt = i.getStringExtra(Intent.EXTRA_TEXT)
                if (txt != null && Bank.looksLikeBankSms(txt) && i.getStringExtra(Intent.EXTRA_STREAM) == null) {
                    i.action = null; importSmsText(txt); return
                }
                txt?.let { shared = it.take(20_000) }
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

    fun quick(label: String, instruction: String) {
        if (label.startsWith("🏦")) importPendingAsTransactions() else sendWithAttachments(label, instruction)
    }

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
            onDone = { err -> ui.post { finish(reply, err) } },
            onUi = { type, data -> ui.post { handleUi(type, data, reply) } })
        agent = a
        a.run(task, history, files)
    }

    private fun handleUi(type: String, data: JSONObject, reply: Msg) {
        when (type) {
            "quiz" -> if ((data.optJSONArray("cards")?.length() ?: 0) > 0) quiz = data
            "suggest" -> data.optJSONArray("items")?.let { a ->
                reply.suggestions.clear()
                for (i in 0 until minOf(3, a.length())) a.optString(i).takeIf { it.isNotBlank() }?.let { reply.suggestions.add(it) }
            }
            "speak" -> speakNext = true
            "open_screen" -> ui.postDelayed({ openScreen(data.optString("screen")) }, 300)
            "translator" -> {
                data.optString("from").takeIf { it.isNotBlank() }?.let { trFrom = it }
                data.optString("to").takeIf { it.isNotBlank() }?.let { trTo = it }
                translatorOpen = true
            }
        }
    }

    private fun finish(reply: Msg, err: String?) {
        reply.streaming = false
        if (err != null) reply.error = err
        if (reply.text.isBlank() && err == null && agent?.stopped == true) reply.text = "Stopped."
        busy = false
        status = "Ready"
        agent = null
        dataTick++
        saveChat()
        val speakable = listOfNotNull(reply.text.takeIf { it.isNotBlank() }, err).joinToString(". ") +
            if (reply.chips.isEmpty()) "" else ". " + reply.chips.joinToString(". ")
        if (voice != VoiceState.Off) {
            if (speakable.isNotBlank()) { voice = VoiceState.Speaking; speak(speakable) } else listenAgain()
        } else if ((speakReplies || speakNext || driving) && speakable.isNotBlank()) speak(speakable)
        speakNext = false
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

    /** Starts a new chat; the current one is kept in Chat history. */
    fun clearChat() {
        stop()
        archiveCurrent()
        messages.clear()
        saveChat()
        tts?.stop()
    }

    private fun archiveCurrent() {
        if (messages.none { it.role == "user" }) return
        val title = messages.first { it.role == "user" }.text.lineSequence().first().take(48)
        Data.archiveChat(this, title, chatJson())
    }

    fun openChat(c: JSONObject) {
        stop()
        archiveCurrent()
        messages.clear()
        loadChatJson(c.optJSONArray("msgs") ?: JSONArray())
        Data.removeChat(this, c.optLong("id"))
        saveChat()
        showChats = false
        dataTick++
    }

    fun deleteChat(id: Long) { Data.removeChat(this, id); dataTick++ }

    /** Edit a message you sent: it and everything after it are removed, and the text goes back in the box. */
    fun editMessage(m: Msg) {
        if (busy) return
        val idx = messages.indexOf(m)
        if (idx < 0) return
        while (messages.size > idx) messages.removeAt(messages.size - 1)
        input = m.task
        pending.clear(); pending.addAll(m.files)
        saveChat()
        focusTick++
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
                    ui.post {
                        if (pending.size < 5) pending.add(a)
                        pendingPrompt?.let { pr -> pendingPrompt = null; sendWithAttachments(if (pr.startsWith("Log")) "🧾 Log this bill" else "📚 Make flashcards", pr) }
                    }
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
        stopWake()
        withMic {
            dictating = true
            transcript = ""
            if (engine.available) engine.start(Data.speechLocale(this)) else fallbackListen()
        }
    }

    fun startVoice() {
        if (voice != VoiceState.Off) return
        stopWake()
        withMic {
            voiceRetries = 0
            voice = VoiceState.Listening
            transcript = ""
            tts?.stop(); speaking = 0
            if (engine.available) engine.start(Data.speechLocale(this)) else fallbackListen()
        }
    }

    fun endVoice() {
        voice = VoiceState.Off
        engine.cancel()
        tts?.stop(); speaking = 0
        level = 0f
        ui.postDelayed({ startWake() }, 1200)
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
        ui.postDelayed({ if (voice == VoiceState.Listening) { if (engine.available) engine.start(Data.speechLocale(this)) else fallbackListen() } }, 250)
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
                applyVoice()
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

    fun applyVoice() {
        val v = Data.voiceTag(this).split("-")
        tts?.setLanguage(Locale(v[0], v.getOrElse(1) { "IN" }))
        tts?.setSpeechRate(Data.speechRate(this))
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
        val wanted = mutableListOf(
            Manifest.permission.READ_CONTACTS, Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) { toast("All permissions are already allowed ✅"); return }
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
        getSharedPreferences("pocket", MODE_PRIVATE).edit().putString("chat_v2", chatJson().toString()).apply()
    }

    private fun chatJson(): JSONArray {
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
        return arr
    }

    private fun restoreChat() {
        try { loadChatJson(JSONArray(getSharedPreferences("pocket", MODE_PRIVATE).getString("chat_v2", "[]"))) } catch (e: Exception) { }
    }

    private fun loadChatJson(arr: JSONArray) {
        try {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val m = Msg(nextId++, o.optString("r"), o.optString("t"), task = o.optString("k").ifBlank { o.optString("t") })
                o.optString("e").takeIf { it.isNotBlank() }?.let { m.error = it }
                o.optJSONArray("c")?.let { c -> for (k in 0 until c.length()) m.chips.add(c.optString(k)) }
                messages.add(m)
            }
        } catch (e: Exception) { }
    }

    // ---------- Phase 1: updates and smart switches ----------

    fun checkUpdates(force: Boolean) {
        if (!force && !Smart.on(this, Smart.UPDATES)) return
        thread {
            val info = Updates.check(applicationContext, force)
            ui.post {
                update = info
                if (force) toast(if (info == null) "You're on the latest version ✅" else "Build ${info.build} is available")
            }
        }
    }

    fun installUpdate() {
        update?.let { openUrl(it.url) }
        toast("Downloading… open the file when it finishes to update")
    }

    fun setSmart(key: String, on: Boolean) {
        Smart.set(this, key, on); dataTick++
        if (key == Smart.UPDATES && on) checkUpdates(true)
    }

    // ---------- Phase 3: wake word ----------

    private fun wakeEligible() = wakeOn && resumed && !locked && voice == VoiceState.Off && !dictating && trListening == null &&
        !busy && !recording && !translatorOpen && engine.available &&
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun startWake() {
        if (!wakeEligible() || wakeListening) return
        wakeListening = true
        val charging = try { (getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager).isCharging } catch (e: Exception) { false }
        if (charging) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        engine.start(Data.speechLocale(this))
    }

    fun stopWake() {
        if (wakeListening) { wakeListening = false; engine.cancel() }
        if (!driving) window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun checkWake(text: String, final: Boolean) {
        val t = text.lowercase()
        val name = assistantName.lowercase()
        if (t.contains("hey $name") || t.contains("hi $name") || t.contains("ok $name") || t.trim() == name || t.contains("hey pocket")) {
            wakeListening = false
            engine.cancel()
            ui.postDelayed({ startVoice() }, 200)
        } else if (final) {
            wakeListening = false
            ui.postDelayed({ startWake() }, 400)
        }
    }

    fun setWake(on: Boolean) {
        Smart.set(this, "wake_word", on)
        wakeOn = on
        if (on) withMic { startWake(); toast("Say “Hey $assistantName” while the app is open") } else stopWake()
        dataTick++
    }

    // ---------- Phase 3: driving mode ----------

    fun startDriving() {
        driving = true
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        refreshLocation()
    }

    fun stopDriving() {
        driving = false
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun navigate(place: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(place)))) }
        catch (e: Exception) { openUrl("https://www.google.com/maps/dir/?api=1&destination=" + Uri.encode(place)) }
    }

    fun shareLocation() {
        val l = Loc.last(this)
        if (l == null) { toast("Location not available. Allow location in Settings."); return }
        val text = "📍 I'm here: https://maps.google.com/?q=${l.latitude},${l.longitude}"
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(i, "Share my location"))
    }

    fun playMusic() {
        try {
            startActivity(Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .putExtra(android.app.SearchManager.QUERY, "").putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*"))
        } catch (e: Exception) { openUrl("https://music.youtube.com") }
    }

    // ---------- Phase 3: scanner, vault, recorder ----------

    fun startScan() {
        val opts = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(20)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG, GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(opts).getStartScanIntent(this)
            .addOnSuccessListener { scanLauncher.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { toast("The scanner needs Google Play services. Use 📎 → Camera instead.") }
    }

    fun saveScanPdf() { savePdf.launch("scan-" + java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(java.util.Date()) + ".pdf") }

    fun askAboutScan(prompt: String) {
        val src = scanPdf ?: scanPages.firstOrNull() ?: return
        scanPdf = null; scanPages = emptyList()
        thread {
            try {
                val a = Files.load(applicationContext, src)
                ui.post { send(if (prompt.startsWith("Extract")) "📄 Extract text from my scan" else "📄 About my scan", prompt, listOf(a)) }
            } catch (e: Exception) { ui.post { toast(e.message ?: "Couldn't read the scan.") } }
        }
    }

    fun scanToVault(title: String) {
        val page = scanPages.firstOrNull() ?: return
        scanPdf = null; scanPages = emptyList()
        thread {
            try {
                val a = Files.load(applicationContext, page)
                Vault.add(applicationContext, title, "Scanned document", 0L, a.base64)
                ui.post { dataTick++; toast("Saved to your vault 🔐") }
            } catch (e: Exception) { ui.post { toast("Couldn't save it.") } }
        }
    }

    fun openVault() {
        showHub = false
        if (!lockAvailable()) { showVault = true; toast("Tip: set a screen lock on your phone to protect the vault."); return }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { showVault = true }
        })
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Open your vault")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL).build())
    }

    fun askAboutVaultItem(item: JSONObject) {
        showVault = false
        val files = item.optString("image").takeIf { it.isNotBlank() }?.let { listOf(Attachment("image/jpeg", it, "🔐 ${item.optString("title")}")) } ?: emptyList()
        val q = "Here is \"${item.optString("title")}\" from my vault: ${item.optString("body")}. Tell me the key details and any expiry or renewal dates."
        send("🔐 Ask about ${item.optString("title")}", q, files)
    }

    fun startRecording() {
        stopWake()
        withMic {
            if (Recorder.start(this)) { recording = true; window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            else toast("Couldn't start recording.")
        }
    }

    fun stopRecording() {
        Recorder.stop(); recording = false
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun summariseRecording(kind: String) {
        val a = Recorder.attachment()
        if (a == null) { toast("The recording is too short or longer than about an hour."); return }
        showRecorder = false
        val prompt = "This is an audio recording of a $kind. Give me: 1) a short summary, 2) the key points, 3) action items with owners and dates if mentioned, 4) a clean transcript. " +
            "Then save the summary and key points with note_add, and add the action items with todo_add (list \"To-do\")."
        send("🎙 Summarise my $kind recording", prompt, listOf(a))
    }

    // ---------- Bank & UPI transactions ----------

    private fun showResult(r: Bank.Result) {
        bankStatus = if (r.added == 0 && r.duplicates > 0) "Already had all ${r.duplicates} of these ✅"
        else "Added ${r.added} transaction(s)" + (if (r.duplicates > 0) " · skipped ${r.duplicates} duplicate(s)" else "") +
            (if (r.autoTagged > 0) " · ${r.autoTagged} tagged automatically" else "") + (if (r.needTag > 0) " · ${r.needTag} need a tag" else "")
        toast(bankStatus)
        dataTick++
        showBank = true
    }

    /** Pasted or shared bank SMS: parsed on the phone first, with Gemini as a fallback for unusual formats. */
    fun importSmsText(text: String) {
        val parsed = Bank.splitMessages(text).mapNotNull { Bank.parseSms(it) }
        if (parsed.isNotEmpty()) { showResult(Bank.import(this, parsed, "sms")); return }
        if (text.isBlank()) return
        bankStatus = "Reading the messages…"; showBank = true
        thread {
            val r = try {
                Bank.import(applicationContext, Bank.extractWithAI(applicationContext,
                    Attachment("text/plain", android.util.Base64.encodeToString(text.toByteArray(), android.util.Base64.NO_WRAP), "SMS")), "sms")
            } catch (e: Exception) { null }
            ui.post { if (r != null) showResult(r) else { bankStatus = "I couldn't find any transactions in that text."; toast(bankStatus) } }
        }
    }

    fun pickStatementFile() { pickStatement.launch(arrayOf("application/pdf", "text/csv", "text/comma-separated-values", "text/plain", "image/*", "*/*")) }

    private fun importStatement(uri: Uri) {
        bankStatus = "Reading your statement… this can take a minute"; showBank = true
        thread {
            val r = try {
                val type = contentResolver.getType(uri) ?: ""
                val name = uri.lastPathSegment.orEmpty().lowercase()
                if (type.contains("csv") || type.startsWith("text/") || name.endsWith(".csv") || name.endsWith(".txt")) {
                    val text = contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                    val rows = Bank.parseCsv(text)
                    when {
                        rows.isNotEmpty() -> Bank.import(applicationContext, rows, "statement")
                        Bank.looksLikeBankSms(text) -> Bank.import(applicationContext, Bank.splitMessages(text).mapNotNull { Bank.parseSms(it) }, "sms")
                        else -> Bank.import(applicationContext, Bank.extractWithAI(applicationContext, Files.load(applicationContext, uri)), "statement")
                    }
                } else Bank.import(applicationContext, Bank.extractWithAI(applicationContext, Files.load(applicationContext, uri)), "statement")
            } catch (e: Exception) { null }
            ui.post {
                if (r != null) showResult(r) else {
                    bankStatus = "I couldn't read that file. If it's a password-protected PDF, download the statement as CSV or an unprotected PDF from net banking."
                    toast("Couldn't read the statement")
                }
            }
        }
    }

    /** Shared or attached UPI screenshots / receipts → transactions. */
    fun importPendingAsTransactions() {
        val files = pending.toList(); val text = shared
        pending.clear(); shared = null
        if (text != null) { importSmsText(text); if (files.isEmpty()) return }
        if (files.isEmpty()) return
        bankStatus = "Reading ${files.size} screenshot(s)…"; showBank = true
        thread {
            var total = Bank.Result(0, 0, 0, 0)
            for (f in files) {
                try {
                    val r = Bank.import(applicationContext, Bank.extractWithAI(applicationContext, f), "screenshot")
                    total = Bank.Result(total.added + r.added, total.duplicates + r.duplicates, total.autoTagged + r.autoTagged, total.needTag + r.needTag)
                } catch (e: Exception) { }
            }
            ui.post { showResult(total) }
        }
    }

    fun tagTransaction(e: JSONObject, category: String, label: String, remember: Boolean) {
        val n = Bank.tag(this, e.optLong("id"), category, label, remember)
        tagFor = null; dataTick++
        if (remember && n > 1) toast("Tagged ${n} transactions to ${label.ifBlank { e.optString("merchant") }} ✅ Future ones will be tagged too")
    }

    // ---------- Phase 3: screens and setup ----------

    fun openScreen(name: String) {
        showHub = false
        when (name) {
            "lists" -> showLists = true; "expenses" -> showExpenses = true; "notes" -> showNotes = true
            "calendar", "today" -> showToday = true; "habits" -> showHabits = true; "bills" -> showBills = true
            "people" -> showPeople = true; "goals" -> showGoals = true; "medicines" -> showMeds = true
            "calculators" -> showCalc = true; "vault" -> openVault(); "recorder" -> showRecorder = true
            "scanner" -> startScan(); "driving" -> startDriving(); "translator" -> translatorOpen = true
            "backup" -> showBackup = true; "settings" -> showSettings = true; "chats" -> showChats = true
            "bank" -> showBank = true
        }
    }

    fun openKeyPage() {
        setupStatus = "Create a key, tap Copy, then come back here."
        openUrl("https://aistudio.google.com/apikey")
    }

    private fun checkClipboardForKey() {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            val key = Regex("AIza[0-9A-Za-z_\\-]{35}").find(text)?.value ?: return
            if (key == Prefs.apiKey(this)) return
            tryKey(key)
        } catch (e: Exception) { }
    }

    fun tryKey(key: String) {
        val k = key.trim()
        if (!Regex("^AIza[0-9A-Za-z_\\-]{35}$").matches(k)) { setupStatus = "That doesn't look like a Gemini key. It starts with AIza."; return }
        setupStatus = "Checking your key…"
        thread {
            val ok = try { Models.discover(k).isNotEmpty() } catch (e: Exception) { false }
            ui.post {
                if (ok) {
                    Prefs.save(this, k, Prefs.model(this))
                    needsSetup = false; setupStatus = ""
                    toast("Key added ✅ You're all set!")
                    dataTick++
                } else setupStatus = "Google didn't accept that key. Check you copied the whole key and you're online."
            }
        }
    }

    // ---------- Backup ----------

    fun backupNow() { showBackup = false; exportDoc.launch("pocket-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date()) + ".json") }
    fun exportCsvNow() { showBackup = false; exportCsv.launch("pocket-expenses.csv") }
    fun restoreNow() { showBackup = false; importDoc.launch(arrayOf("application/json", "text/plain", "*/*")) }

    private fun writeTo(uri: Uri, text: String, done: String) {
        try { contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }; toast(done) } catch (e: Exception) { toast("Couldn't save the file.") }
    }

    private fun restoreFrom(uri: Uri) {
        try {
            val text = contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return
            val n = Backup.restore(this, text)
            messages.clear(); restoreChat()
            loadAgents(); loadMemory()
            theme = Data.theme(this); assistantName = Data.assistantName(this)
            fast = Prefs.fast(this); speakReplies = Store.speak(this)
            Scheduler.restoreAll(this); Habits.scheduleAll(this)
            dataTick++
            toast("Restored $n items ✅")
        } catch (e: Exception) { toast("That doesn't look like a Pocket Assistant backup.") }
    }

    // ---------- Lock ----------

    fun lockAvailable(): Boolean = BiometricManager.from(this)
        .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS

    fun unlock() {
        if (!locked) return
        if (!lockAvailable()) { locked = false; return }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { locked = false }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock $assistantName")
            .setSubtitle("Your chats, notes and expenses are protected")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        try { prompt.authenticate(info) } catch (e: Exception) { locked = false }
    }

    fun setLock(on: Boolean) {
        if (on && !lockAvailable()) { toast("Set up a fingerprint or screen lock on your phone first."); return }
        Data.setLock(this, on); dataTick++
        toast(if (on) "App lock on 🔒" else "App lock off")
    }

    // ---------- Location ----------

    fun refreshLocation() {
        thread {
            val city = Loc.refreshCity(applicationContext)
            Loc.last(applicationContext)?.let { Web.here = Triple(it.latitude, it.longitude, city) }
        }
    }

    // ---------- Lists, expenses, notes ----------

    fun addTodo(list: String, text: String) { if (text.isNotBlank()) { Data.addTodo(this, list, text); dataTick++ } }
    fun toggleTodo(id: Long, done: Boolean) { Data.setDone(this, id, done); dataTick++ }
    fun removeTodo(id: Long) { Data.removeTodo(this, id); dataTick++ }
    fun clearDone(list: String) { Data.clearDone(this, list); dataTick++ }

    fun addExpense(amount: Double, merchant: String, category: String) {
        if (amount <= 0) return
        Data.addExpense(this, amount, merchant, category, System.currentTimeMillis()); dataTick++
    }
    fun removeExpense(id: Long) { Data.removeExpense(this, id); dataTick++ }
    fun setBudget(amount: Double) { Data.setBudget(this, amount); dataTick++ }

    /** Snap a bill: opens the camera, then asks the assistant to log it. */
    fun scanBill() {
        showExpenses = false
        pendingPrompt = "Log this bill/receipt as an expense (amount, merchant, category, date)."
        takePhoto()
    }
    private var pendingPrompt: String? = null

    fun addNote(text: String) { if (text.isNotBlank()) { Data.addNote(this, text); dataTick++ } }
    fun removeNote(id: Long) { Data.removeNote(this, id); dataTick++ }

    fun studyFromPhoto() {
        showHub = false
        pendingPrompt = "Make 8 flashcards (quiz mode with 4 options each) from these notes to help me study."
        showAttach = true
    }

    // ---------- Live translator ----------

    fun trSpeak(side: Int) {
        if (trListening != null) { engine.stop(); return }
        stopWake()
        withMic {
            trListening = side
            if (engine.available) engine.start(if (side == 0) trFrom else trTo)
            else { trListening = null; toast("Speech recognition isn't available on this phone.") }
        }
    }

    private fun translateHeard(text: String) {
        val side = trListening ?: return
        trListening = null
        val from = if (side == 0) trFrom else trTo
        val to = if (side == 0) trTo else trFrom
        trBusy = true
        thread {
            val out = try {
                Gemini.generate(applicationContext,
                    "You are a live interpreter. Translate the user's words from ${langName(from)} to ${langName(to)}. Reply with ONLY the translation, natural and spoken-style, in the native script.",
                    JSONArray().put(Gemini.turn("user", text)), false, timeoutMs = 30_000)
            } catch (e: Exception) { "⚠ " + (e.message ?: "Translation failed") }
            ui.post {
                trBusy = false
                trLines.add(TrLine(side, text, out))
                if (!out.startsWith("⚠") && ttsReady) {
                    val p = to.split("-")
                    tts?.setLanguage(Locale(p[0], p.getOrElse(1) { "" }))
                    tts?.speak(out, TextToSpeech.QUEUE_FLUSH, null, "tr" + System.nanoTime())
                }
            }
        }
    }

    fun closeTranslator() {
        translatorOpen = false
        trListening = null
        engine.cancel()
        applyVoice()
    }

    fun swapLanguages() { val f = trFrom; trFrom = trTo; trTo = f }

    // ---------- Personalisation ----------

    fun savePersonal(about: String, name: String, persona: String, address: String, voiceCode: String, rate: Float, lang: String, themeChoice: String) {
        Data.setAbout(this, about); Data.setAssistantName(this, name); Data.setPersonality(this, persona)
        Data.setAddressAs(this, address); Data.setVoice(this, voiceCode); Data.setSpeechRate(this, rate)
        Data.setLanguage(this, lang); Data.setTheme(this, themeChoice)
        theme = themeChoice; assistantName = Data.assistantName(this)
        applyVoice()
    }

    companion object {
        val LANGUAGES = Languages.TRANSLATOR
        fun langName(code: String) = LANGUAGES.find { it.first == code }?.second ?: code
        const val ACTION_VOICE = "com.pocket.assistant.VOICE"
        const val ACTION_ASK = "com.pocket.assistant.ASK"
        const val ACTION_OPEN = "com.pocket.assistant.OPEN"
        val STOP_WORDS = listOf("stop", "bye", "goodbye", "exit", "end", "quit", "band karo", "bas", "that's all")
    }
}
