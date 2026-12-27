package com.huabi.lens.ui.reader

import com.huabi.lens.reader.decodeHtmlEntities

/**
 * Converts EPUB/HTML chapter fragments and plain text page bodies into clean
 * display paragraphs without a WebView. Pure Kotlin, no Android dependencies.
 */
object ReaderTextFormatting {
    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val SCRIPT_STYLE_HEAD = Regex(
        "<(script|style|head)\\b[^>]*>.*?</\\1\\s*>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val BREAK_TAG = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val HORIZONTAL_RULE = Regex("<hr\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val RUBY_ANNOTATION = Regex(
        "<(rt|rp)\\b[^>]*>.*?</\\1\\s*>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val LIST_ITEM_OPEN = Regex("<li\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val BLOCK_CLOSE = Regex(
        "</(p|div|h[1-6]|li|blockquote|tr|section|article|ul|ol|table|pre)\\s*>",
        RegexOption.IGNORE_CASE,
    )
    private val ANY_TAG = Regex("<[^>]+>")
    private val INLINE_SPACE = Regex("[\t\u00A0\u3000 ]+")

    /**
     * Prefer the plain [text] extract; fall back to stripping [html] when the
     * plain body is blank. Returns display-ready paragraphs.
     */
    fun paragraphsForText(text: String, html: String?): List<String> {
        val plain = splitParagraphs(text)
        if (plain.isNotEmpty()) return plain
        if (!html.isNullOrBlank()) return splitParagraphs(stripHtml(html))
        return emptyList()
    }

    /**
     * Drops a leading paragraph that merely repeats the page's chapter title
     * (EPUB spine items usually open with an `<h1>` that the reader already
     * shows as its heading), so the heading is not printed twice. Comparison
     * ignores whitespace differences only.
     */
    fun withoutRepeatedTitle(paragraphs: List<String>, title: String?): List<String> {
        val wanted = title?.let { normalizeHeading(it) }.orEmpty()
        if (wanted.isEmpty() || paragraphs.isEmpty()) return paragraphs
        if (normalizeHeading(paragraphs.first()) == wanted) return paragraphs.drop(1)
        return paragraphs
    }

    private fun normalizeHeading(text: String): String =
        text.trim().replace(Regex("\\s+"), "")

    /** Strip tags, scripts and styles from an HTML fragment and decode entities. */
    fun stripHtml(html: String): String {
        if (html.isEmpty()) return ""
        var s = html.replace('\u0000', ' ')
        s = COMMENT.replace(s, " ")
        s = SCRIPT_STYLE_HEAD.replace(s, " ")
        s = RUBY_ANNOTATION.replace(s, "")
        s = BREAK_TAG.replace(s, "\n")
        s = LIST_ITEM_OPEN.replace(s, "\n- ")
        s = HORIZONTAL_RULE.replace(s, "\n\n")
        s = BLOCK_CLOSE.replace(s, "\n\n")
        s = ANY_TAG.replace(s, "")
        return decodeEntities(s)
    }

    /**
     * Decode HTML named and numeric character references (the shared map
     * covers typographic quotes/dashes/ellipses as well as CJK numeric
     * references such as `&#x4E2D;`). Non-breaking spaces become plain spaces.
     */
    fun decodeEntities(text: String): String =
        decodeHtmlEntities(text).replace('\u00A0', ' ')

    /**
     * Split text into paragraphs on blank lines. Single newlines inside a
     * paragraph are preserved (hard line breaks in text files, or <br> lines).
     * Inline horizontal whitespace runs collapse to one space.
     */
    fun splitParagraphs(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').replace('\u0000', ' ')
        val blocks = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            val trimmed = current.toString().trim()
            if (trimmed.isNotEmpty()) blocks.add(trimmed)
            current.setLength(0)
        }
        for (rawLine in normalized.split('\n')) {
            val line = INLINE_SPACE.replace(rawLine, " ").trim()
            if (line.isEmpty()) {
                flush()
            } else {
                if (current.isNotEmpty()) current.append('\n')
                current.append(line)
            }
        }
        flush()
        return blocks
    }
}
