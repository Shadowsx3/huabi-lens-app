package com.huabi.lens.ui.reader

import com.huabi.lens.language.SentenceBoundaries

/** Pure sentence boundary extraction used by long-press sentence translation. */
object ReaderSentence {
    /**
     * The sentence around char [offset] in [text]: scans back to the previous
     * terminator and forward through the next one (inclusive). Returns trimmed
     * text, or empty when [text] is blank. [sourceLangCode] is optional for
     * callers that know the book language (e.g. `th`), while script sniffing
     * still detects Thai and CJK in plain paragraph text.
     */
    fun sentenceAt(text: String, offset: Int): String = sentenceAt(text, offset, "")

    fun sentenceAt(text: String, offset: Int, sourceLangCode: String): String {
        if (text.isBlank()) return ""
        val clamped = offset.coerceIn(0, text.length - 1)
        val thai = ReaderSentences.prefersThaiSplitter(sourceLangCode, text)
        // Quote/bracket-aware CJK sentences come from the shared splitter so
        // dialogue 「…」 stays intact for translation, TTS and grammar. The
        // routing is the same one ReaderSentences.splitPage uses: explicit
        // Korean/Thai codes stay on the shared boundaries, explicit JA/ZH
        // codes use the CJK splitter, and no-code text is sniffed for kana.
        // Plain Latin and Thai text use the shared boundaries: Thai needs
        // unspaced periods/question/exclamation and combining-mark-safe cuts,
        // which the Japanese splitter does not provide.
        if (!thai && ReaderSentences.prefersCjkSplitter(sourceLangCode, text)) {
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
}
