package com.huabi.lens.ui

/**
 * Converts furigana dataset markup (`{base|reading}`) to native inline
 * `<ruby>base<rt>reading</rt></ruby>` HTML for WebView-rendered examples.
 *
 * Pure and self-contained (no Android imports) so the sanitizer is pinned by
 * JVM tests. Valid pairs keep their exact existing markup; malformed or
 * partial braces never leak into the page as raw `{...|...}` text: leftovers
 * are stripped from the surrounding plain runs.
 */
internal object FuriganaHtml {

    private val BRACE = Regex("""\{([^|{}]+)\|([^{}]+)\}""")

    /** An unclosed `{base|kana` pair: keep the base surface and drop the
     *  dangling markup rather than showing braces or swallowing the line. */
    private val BROKEN_OPEN = Regex("""\{([^|{}]+)\|([\u3040-\u30FFー]+)""")

    /** True when [source] holds at least one complete `{base|reading}` pair. */
    fun containsRuby(source: String): Boolean = BRACE.containsMatchIn(source)

    /**
     * Render [source] to escaped HTML with each valid `{base|reading}` pair
     * as `<ruby>base<rt>reading</rt></ruby>`. Any other braces (or a stray
     * pipe from a broken pair) in the surrounding text are dropped instead
     * of being shown to the learner.
     */
    fun rubyHtml(source: String): String {
        if (source.isEmpty()) return ""
        if (!BRACE.containsMatchIn(source)) {
            // No complete ruby pair: still remove broken markup artifacts.
            return escape(cleanBroken(source))
        }
        val out = StringBuilder(source.length + 16)
        var cursor = 0
        for (match in BRACE.findAll(source)) {
            if (match.range.first > cursor) {
                out.append(escape(cleanBroken(source.substring(cursor, match.range.first))))
            }
            out.append("<ruby>")
                .append(escape(match.groupValues[1]))
                .append("<rt>")
                .append(escape(match.groupValues[2]))
                .append("</rt></ruby>")
            cursor = match.range.last + 1
        }
        if (cursor < source.length) {
            out.append(escape(cleanBroken(source.substring(cursor))))
        }
        return out.toString()
    }

    /** Removes leftover markers from a run that held no complete pair. */
    private fun cleanBroken(text: String): String {
        if (text.indexOf('{') < 0 && text.indexOf('}') < 0) return text
        val repaired = BROKEN_OPEN.replace(text) { it.groupValues[1] }
        // A broken `{base|reading` pair leaves its separator behind; drop
        // braces and separators only in a run that actually carried braces.
        return repaired.replace("{", "").replace("}", "").replace("|", "")
    }

    private fun escape(s: String): String {
        if (s.isEmpty()) return s
        val sb = StringBuilder(s.length)
        for (c in s) when (c) {
            '&' -> sb.append("&amp;")
            '<' -> sb.append("&lt;")
            '>' -> sb.append("&gt;")
            '"' -> sb.append("&quot;")
            '\'' -> sb.append("&#39;")
            else -> sb.append(c)
        }
        return sb.toString()
    }
}
