package com.pocket.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The assistant's "hands": reads what is on screen and taps, types, scrolls and opens apps.
 * Only works after the user turns it on in Settings > Accessibility.
 */
class AssistantService : AccessibilityService() {

    companion object {
        @Volatile var instance: AssistantService? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private var nodes: List<AccessibilityNodeInfo> = emptyList()
    private var stopView: View? = null

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }

    // ---------- Reading the screen ----------

    /** A numbered text list of what is on screen, for the AI to read. */
    fun screenDump(): String {
        val root = rootInActiveWindow ?: return "(Screen can't be read right now.)"
        val found = ArrayList<AccessibilityNodeInfo>()
        val lines = StringBuilder("App: ${root.packageName}\n")
        walk(root, found, lines, 0)
        nodes = found
        if (found.isEmpty()) lines.append("(Nothing readable on screen.)\n")
        return lines.toString()
    }

    private fun walk(n: AccessibilityNodeInfo, found: MutableList<AccessibilityNodeInfo>, out: StringBuilder, depth: Int) {
        if (found.size >= 160 || depth > 40) return
        if (!n.isVisibleToUser) return
        val text = n.text?.toString()?.trim().orEmpty()
        val desc = n.contentDescription?.toString()?.trim().orEmpty()
        val useful = text.isNotEmpty() || desc.isNotEmpty() || n.isClickable || n.isEditable || n.isScrollable || n.isCheckable
        if (useful) {
            val i = found.size
            found.add(n)
            val kind = (n.className?.toString() ?: "").substringAfterLast('.')
            val flags = buildList {
                if (n.isClickable) add("tap")
                if (n.isEditable) add("type")
                if (n.isScrollable) add("scroll")
                if (n.isCheckable) add(if (n.isChecked) "checked" else "unchecked")
                if (n.isPassword) add("PASSWORD")
            }.joinToString(",")
            val label = listOf(text, desc).filter { it.isNotEmpty() }.distinct().joinToString(" | ").take(90)
            out.append("[$i] $kind \"$label\" ($flags)\n")
        }
        for (c in 0 until n.childCount) {
            val child = n.getChild(c) ?: continue
            walk(child, found, out, depth + 1)
        }
    }

    fun labelOf(i: Int): String {
        val n = nodes.getOrNull(i) ?: return ""
        return listOf(n.text?.toString(), n.contentDescription?.toString())
            .filter { !it.isNullOrBlank() }.joinToString(" ")
    }

    fun isPassword(i: Int): Boolean = nodes.getOrNull(i)?.isPassword == true

    // ---------- Acting ----------

    fun tap(i: Int): Boolean {
        val n = nodes.getOrNull(i) ?: return false
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isClickable) c = c.parent
        if (c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        return tapAt(n)
    }

    private fun tapAt(n: AccessibilityNodeInfo): Boolean {
        val r = Rect()
        n.getBoundsInScreen(r)
        if (r.isEmpty) return false
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build()
        return dispatchGesture(g, null, null)
    }

    fun type(i: Int, text: String): Boolean {
        val n = nodes.getOrNull(i) ?: return false
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun scroll(i: Int, down: Boolean): Boolean {
        var target: AccessibilityNodeInfo? = nodes.getOrNull(i)
        while (target != null && !target.isScrollable) target = target.parent
        if (target == null) target = nodes.firstOrNull { it.isScrollable }
        if (target != null) {
            val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (target.performAction(action)) return true
        }
        return swipe(down)
    }

    private fun swipe(down: Boolean): Boolean {
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        val (y1, y2) = if (down) m.heightPixels * 0.75f to m.heightPixels * 0.3f else m.heightPixels * 0.3f to m.heightPixels * 0.75f
        val path = Path().apply { moveTo(x, y1); lineTo(x, y2) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 350)).build()
        return dispatchGesture(g, null, null)
    }

    fun back() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home() = performGlobalAction(GLOBAL_ACTION_HOME)

    /** Opens an installed app by its name. Returns the app's name, or null if not found. */
    fun openApp(name: String): String? {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
        val wanted = name.trim().lowercase()
        fun label(r: android.content.pm.ResolveInfo) = r.loadLabel(pm).toString()
        val best = apps.firstOrNull { label(it).lowercase() == wanted }
            ?: apps.firstOrNull { label(it).lowercase().startsWith(wanted) }
            ?: apps.firstOrNull { label(it).lowercase().contains(wanted) }
            ?: apps.firstOrNull { wanted.contains(label(it).lowercase()) && label(it).length > 2 }
            ?: return null
        val intent = pm.getLaunchIntentForPackage(best.activityInfo.packageName) ?: return null
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        return label(best)
    }

    fun installedApps(): String {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, 0).map { it.loadLabel(pm).toString() }
            .distinct().sorted().joinToString(", ")
    }

    // ---------- On-screen controls (shown over other apps) ----------

    private fun overlayParams(gravity: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).also { it.gravity = gravity; it.y = 120 }

    /** A small red Stop button that floats over other apps while the agent works. */
    fun showStop(onStop: () -> Unit) = main.post {
        if (stopView != null) return@post
        val b = Button(this).apply {
            text = "■ Stop assistant"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(200, 40, 40))
            setOnClickListener { onStop() }
        }
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).addView(b, overlayParams(Gravity.TOP or Gravity.END))
            stopView = b
        } catch (e: Exception) { }
    }

    fun hideStop() = main.post {
        stopView?.let { try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } catch (e: Exception) { } }
        stopView = null
    }

    /** Shows "Allow?" with Yes / No over the current app and waits up to 2 minutes for the user. */
    fun askConfirm(question: String): Boolean {
        val latch = CountDownLatch(1)
        var answer = false
        var view: View? = null
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        main.post {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(40, 32, 40, 32)
                setBackgroundColor(Color.rgb(30, 30, 30))
            }
            box.addView(TextView(this).apply {
                text = "Pocket Assistant wants to:\n$question"
                setTextColor(Color.WHITE)
                textSize = 16f
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(Button(this).apply {
                text = "No, stop"
                setOnClickListener { answer = false; latch.countDown() }
            })
            row.addView(Button(this).apply {
                text = "Yes, do it"
                setOnClickListener { answer = true; latch.countDown() }
            })
            box.addView(row)
            try {
                val lp = overlayParams(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                lp.width = WindowManager.LayoutParams.MATCH_PARENT
                wm.addView(box, lp)
                view = box
            } catch (e: Exception) { latch.countDown() }
        }
        latch.await(2, TimeUnit.MINUTES)
        main.post { view?.let { try { wm.removeView(it) } catch (e: Exception) { } } }
        return answer
    }
}
