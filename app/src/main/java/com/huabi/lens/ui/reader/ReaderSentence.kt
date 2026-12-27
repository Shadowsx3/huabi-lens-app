package com.huabi.lens.ui.reader

import com.huabi.lens.language.SentenceBoundaries

/** Pure sentence boundary extraction used by long-press sentence translation. */
object ReaderSentence {
    private const val TERMINATORS = "。．！？!?\n"
    private const val PERIOD = '.'
    private const val CLOSERS = "」』）)】〕〉》］]｝}”’\"'\u00BB"

    /**
     * The sentence around char [offset] in [text]: scans back to the previous
     * terminator and forward through the next one (inclusive). Returns trimmed
     * text, or empty when [text] is blank.
     */
    fun sentenceAt(text: String, offset: Int): String {
        if (text.isBlank()) return ""
        val clamped = offset.coerceIn(0, text.length - 1)
        // Quote/bracket-aware CJK sentences come from the shared splitter so
        // dialogue 「…」 stays intact for translation, TTS and grammar. Plain
        // Latin text keeps the local scanner so ASCII quotes/parentheses and
        // periods after a closing quote behave like English sentences.
        if (usesCjkSplitter(text)) {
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
        val ranges = SentenceBoundaries.ranges(text, breakOnNewline = true)
        val hit = ranges.firstOrNull { clamped in it } ?: ranges.minByOrNull { slice ->
            when {
                clamped < slice.first -> slice.first - clamped
                else -> clamped - slice.last
            }
        } ?: return ""
        return text.substring(hit.first, hit.last + 1)
    }

    private fun usesCjkSplitter(text: String): Boolean = text.any { ch ->
        ch in "。．！？｡「」『』（）【】" ||
            ch in '\u3040'..'\u30ff' || ch in '\u4e00'..'\u9fff' ||
            ch in '\u3400'..'\u4dbf' || ch in '\uf900'..'\ufaff'
    }

    /** A '.' ends a sentence when followed by whitespace, end of text or a
     *  closing quote/bracket that is itself followed by whitespace/end. */
    private fun isPeriodBoundary(text: String, index: Int): Boolean {
        if (text[index] != PERIOD) return false
        var next = index + 1
        if (next >= text.length) return true
        if (text[next].isWhitespace()) return true
        if (text[next] !in CLOSERS) return false
        while (next < text.length && text[next] in CLOSERS) next++
        return next >= text.length || text[next].isWhitespace()
    }
}
