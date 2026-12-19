package com.pocket.assistant

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.widget.RemoteViews

/** Colours for light and dark mode. */
class Palette(dark: Boolean) {
    val accent = Color.parseColor("#4F46E5")
    val accent2 = Color.parseColor("#9333EA")
    val bg = if (dark) Color.parseColor("#0E1020") else Color.parseColor("#F4F5FB")
    val surface = if (dark) Color.parseColor("#1A1D33") else Color.WHITE
    val surface2 = if (dark) Color.parseColor("#252946") else Color.parseColor("#ECEEF8")
    val text = if (dark) Color.parseColor("#ECEDF7") else Color.parseColor("#1B1D2E")
    val subtext = if (dark) Color.parseColor("#9DA2C2") else Color.parseColor("#6B7090")
    val chip = if (dark) Color.parseColor("#262A4A") else Color.parseColor("#E8E7FD")
    val chipText = if (dark) Color.parseColor("#C9C6FF") else Color.parseColor("#3F37C9")
    val codeBg = if (dark) Color.parseColor("#2E3356") else Color.parseColor("#E9EAF4")

    fun gradient(radius: Float = 0f) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(accent, accent2)
    ).apply { cornerRadius = radius }

    fun rounded(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius
        if (stroke > 0) setStroke(stroke, strokeColor)
    }

    companion object {
        fun isDark(ctx: Context) =
            (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
}

/** A small Markdown renderer: headings, bullets, numbered lists, **bold**, *italic* and `code`. */
object Markdown {
    private val INLINE = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__|`([^`]+)`|(?<![\\w*])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![\\w*])")

    fun render(src: String, codeBg: Int): CharSequence {
        val out = SpannableStringBuilder()
        val lines = src.trimEnd().lines()
        for ((n, raw) in lines.withIndex()) {
            var line = raw
            var heading = 0
            when {
                line.startsWith("### ") -> { heading = 1; line = line.removePrefix("### ") }
                line.startsWith("## ") -> { heading = 2; line = line.removePrefix("## ") }
                line.startsWith("# ") -> { heading = 3; line = line.removePrefix("# ") }
                Regex("^\\s*[-*•] ").containsMatchIn(line) -> line = "  •  " + line.replaceFirst(Regex("^\\s*[-*•] "), "")
            }
            val start = out.length
            inline(out, line, codeBg)
            if (heading > 0) {
                out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(RelativeSizeSpan(1f + heading * 0.07f), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (n < lines.size - 1) out.append('\n')
        }
        return out
    }

    private fun inline(out: SpannableStringBuilder, line: String, codeBg: Int) {
        var last = 0
        for (m in INLINE.findAll(line)) {
            out.append(line, last, m.range.first)
            val s = out.length
            val g = m.groups
            when {
                g[1] != null || g[2] != null -> {
                    out.append(g[1]?.value ?: g[2]!!.value)
                    out.setSpan(StyleSpan(Typeface.BOLD), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                g[3] != null -> {
                    out.append(" ").append(g[3]!!.value).append(" ")
                    out.setSpan(TypefaceSpan("monospace"), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(BackgroundColorSpan(codeBg), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                g[4] != null -> {
                    out.append(g[4]!!.value)
                    out.setSpan(StyleSpan(Typeface.ITALIC), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            last = m.range.last + 1
        }
        out.append(line, last, line.length)
    }
}

/** Home-screen widget: tap the bar to ask, or 🗣 for a voice chat. */
class PocketWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(ctx, 11,
            Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_ASK).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
        val voice = PendingIntent.getActivity(ctx, 12,
            Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_VOICE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
        for (id in ids) {
            val v = RemoteViews(ctx.packageName, R.layout.widget)
            v.setOnClickPendingIntent(R.id.widget_root, open)
            v.setOnClickPendingIntent(R.id.widget_ask, open)
            v.setOnClickPendingIntent(R.id.widget_voice, voice)
            manager.updateAppWidget(id, v)
        }
    }
}
