package com.pocket.assistant

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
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

class MainActivity : Activity() {

    private lateinit var messages: LinearLayout
    private lateinit var scroller: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: Button
    private lateinit var controlBtn: Button
    private lateinit var agentRow: LinearLayout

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
        controlBtn = smallButton("Phone control") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        top.addView(controlBtn)
        top.addView(smallButton("Settings") { showSettings() })
        top.addView(smallButton("Clear") { chat.clear(); messages.removeAllViews() })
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
        sendBtn = Button(this).apply {
            text = "Send"
            setOnClickListener { onSend() }
        }
        bottom.addView(sendBtn)
        root.addView(bottom)

        setContentView(root)
        refreshAgents()
        addBubble("assistant", "Hi! I'm your Pocket Assistant.\n\n• Chat with me any time.\n• Tap \"Phone control\" and switch me on in Accessibility so I can open apps, tap and type for you.\n• Tap a saved agent above to run it, or \"+ Agent\" to make your own.\n\nI always ask before sending, paying, deleting or posting, and I never type passwords or OTPs.")
        if (Prefs.apiKey(this).isBlank()) showSettings()
    }

    override fun onResume() {
        super.onResume()
        val on = AssistantService.instance != null
        controlBtn.text = if (on) "Control: ON" else "Control: OFF"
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
        addBubble("user", shown)
        val recent = chat.dropLast(1).takeLast(10).joinToString("\n") { "${it.first}: ${it.second.take(400)}" }
        val agent = Agent(
            applicationContext,
            say = { msg -> runOnUiThread { addBubble("assistant", msg) } },
            onFinish = { runOnUiThread { running = null; sendBtn.text = "Send" } }
        )
        running = agent
        sendBtn.text = "Stop"
        addBubble("assistant", "…thinking")
        agent.run(task, recent)
    }

    private fun addBubble(who: String, text: String) {
        // Replace the "…thinking" placeholder with the first real reply
        if (messages.childCount > 0) {
            val last = messages.getChildAt(messages.childCount - 1)
            if (last.tag == "thinking") messages.removeView(last)
        }
        if (text != "…thinking") chat.add(who to text)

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
}
