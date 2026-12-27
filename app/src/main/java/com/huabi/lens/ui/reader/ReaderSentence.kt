package com.huabi.lens.ui.reader

/** Pure sentence boundary extraction used by long-press sentence translation. */
object ReaderSentence {
    private const val TERMINATORS = "。．！？!?\n"
    private const val PERIOD = '.'
    private const val CLOSERS = "」』）)】〕〉》”’"

    /**
     * The sentence around char [offset] in [text]: scans back to the previous
     * terminator and forward through the next one (inclusive). Returns trimmed
     * text, or empty when [text] is blank.
     */
    fun sentenceAt(text: String, offset: Int): String {
        if (text.isBlank()) return ""
        val clamped = offset.coerceIn(0, text.length - 1)
        // Quote/bracket-aware Japanese sentences come from the shared splitter
        // so dialogue 「…」 stays intact for translation, TTS and grammar.
        if (text.any { it in "。．！？!?｡「」『』（）()【】" }) {
            val slices = com.huabi.lens.language.JapaneseSentenceSplitter.split(text)
            val hit = slices.firstOrNull { clamped in it.start until it.end }
                ?: slices.minByOrNull { slice ->
                    when {
                        clamped < slice.start -> slice.start - clamped
                        else -> clamped - (slice.end - 1).coerceAtLeast(slice.start)
                    }
                }
            if (hit != null) return hit.text
        }
        var start = clamped
        while (start > 0) {
            val prev = text[start - 1]
            if (prev in TERMINATORS || isPeriodBoundary(text, start - 1)) break
            start--
        }
        // A boundary right before the target can leave the previous sentence's
        // closing quote/bracket at [start] ("「行く。」次" -> "」次"); it belongs
        // to the sentence that just ended, not the next one.
        while (start < clamped && text[start] in CLOSERS) start++
        while (start < text.length && (text[start].isWhitespace() || text[start] == '\n')) start++
        var end = clamped
        while (end < text.length) {
            val ch = text[end]
            end++
            if (ch in TERMINATORS || isPeriodBoundary(text, end - 1)) break
        }
        while (end < text.length && text[end] in CLOSERS) end++
        if (start > end) return ""
        return text.substring(start, end).trim()
    }

    /** A '.' ends a sentence only when followed by whitespace or end of text. */
    private fun isPeriodBoundary(text: String, index: Int): Boolean {
        if (text[index] != PERIOD) return false
        val next = index + 1
        return next >= text.length || text[next].isWhitespace()
    }
}
