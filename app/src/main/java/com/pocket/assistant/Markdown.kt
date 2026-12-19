package com.pocket.assistant

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em

/** Turns the assistant's Markdown into styled text: headings, bullets, **bold**, *italic*, `code` and tappable links. */
object Markdown {
    private val INLINE = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__|`([^`]+)`|(?<![\\w*])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![\\w*])")
    private val URL = Regex("https?://[^\\s)\\]>\"]+")
    private val BULLET = Regex("^\\s*[-*•]\\s+")

    fun render(src: String, link: Color, codeBg: Color): AnnotatedString = buildAnnotatedString {
        val lines = src.trimEnd().lines()
        lines.forEachIndexed { n, raw ->
            var line = raw
            var heading = 0
            when {
                line.startsWith("### ") -> { heading = 1; line = line.removePrefix("### ") }
                line.startsWith("## ") -> { heading = 2; line = line.removePrefix("## ") }
                line.startsWith("# ") -> { heading = 3; line = line.removePrefix("# ") }
                BULLET.containsMatchIn(line) -> line = "•  " + line.replaceFirst(BULLET, "")
            }
            val start = length
            inline(this, line, link, codeBg)
            if (heading > 0) {
                addStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = (1f + heading * 0.08f).em), start, length)
            }
            if (n < lines.size - 1) append('\n')
        }
    }

    private fun inline(b: AnnotatedString.Builder, line: String, link: Color, codeBg: Color) {
        var last = 0
        for (m in INLINE.findAll(line)) {
            plain(b, line.substring(last, m.range.first), link)
            val g = m.groups
            when {
                g[1] != null || g[2] != null -> b.withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                    plain(this, g[1]?.value ?: g[2]!!.value, link)
                }
                g[3] != null -> b.withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) {
                    append(" " + g[3]!!.value + " ")
                }
                g[4] != null -> b.withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    plain(this, g[4]!!.value, link)
                }
            }
            last = m.range.last + 1
        }
        plain(b, line.substring(last), link)
    }

    private fun plain(b: AnnotatedString.Builder, s: String, link: Color) {
        var last = 0
        for (m in URL.findAll(s)) {
            b.append(s.substring(last, m.range.first))
            val url = m.value.trimEnd('.', ',', ';', ':', '!', '?')
            b.withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline)))) {
                append(url)
            }
            b.append(m.value.substring(url.length))
            last = m.range.last + 1
        }
        b.append(s.substring(last))
    }
}
