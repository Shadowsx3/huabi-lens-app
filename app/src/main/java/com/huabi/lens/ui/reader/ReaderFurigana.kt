package com.huabi.lens.ui.reader

/** Result of rendering inline readings into a paragraph for the furigana toggle. */
data class ReaderRenderedText(
    val text: String,
    /** Spans re-based to [text] offsets (readings inserted after their token). */
    val spans: List<ReaderWordSpan>,
    /** Character ranges of inserted reading text inside [text]. */
    val readingRanges: List<IntRange>,
)

/**
 * Lightweight, layout-safe furigana for the text reader: when enabled, tokens
 * containing kanji/hanzi get their reading inserted in parentheses right after
 * the word and rendered smaller/muted. No ruby layout APIs are required, and
 * tap spans are shifted so word lookup keeps working while furigana is on.
 */
object ReaderFurigana {

    /** Han ideographs including Extension A/B+ and compatibility forms, plus
     *  the iteration mark 々. Code-point aware so rare-name characters such as
     *  𠮷 still receive pinyin/reading hints. */
    private fun isHanCodePoint(cp: Int): Boolean =
        cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF ||
            cp in 0xF900..0xFAFF || cp in 0x20000..0x2FA1F || cp == 0x3005

    fun isKanjiSurface(surface: String): Boolean {
        var i = 0
        while (i < surface.length) {
            val cp = surface.codePointAt(i)
            if (isHanCodePoint(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    /** Reading annotations stay inside Han + kana surfaces only: digits,
     *  Latin and decorative marks never take furigana/pinyin. */
    private fun isPlainReadingSurface(surface: String): Boolean {
        if (surface.isEmpty()) return false
        var i = 0
        while (i < surface.length) {
            val cp = surface.codePointAt(i)
            // Hiragana only: a mixed kanji+katakana token (生ビール) must
            // not get a whole-token reading over its katakana part.
            val allowed = isHanCodePoint(cp) || cp in 0x3040..0x309F
            if (!allowed) return false
            i += Character.charCount(cp)
        }
        return true
    }

    fun render(
        paragraph: String,
        spans: List<ReaderWordSpan>,
        showReadings: Boolean,
    ): ReaderRenderedText {
        if (!showReadings || spans.isEmpty()) {
            return ReaderRenderedText(paragraph, spans, emptyList())
        }
        val out = StringBuilder(paragraph.length + spans.size * 4)
        val renderedSpans = ArrayList<ReaderWordSpan>(spans.size)
        val readingRanges = ArrayList<IntRange>()
        var cursor = 0
        for (span in spans.sortedBy { it.start }) {
            if (span.start < cursor || span.endExclusive > paragraph.length || span.start >= span.endExclusive) {
                continue
            }
            out.append(paragraph, cursor, span.start)
            val outStart = out.length
            out.append(paragraph, span.start, span.endExclusive)
            val outEnd = out.length
            renderedSpans.add(span.copy(start = outStart, endExclusive = outEnd))
            val reading = span.reading.trim()
            if (reading.isNotEmpty() && reading != span.surface && isKanjiSurface(span.surface) &&
                isPlainReadingSurface(span.surface)
            ) {
                out.append('(')
                val rangeStart = out.length
                out.append(reading)
                readingRanges.add(rangeStart until out.length)
                out.append(')')
            }
            cursor = span.endExclusive
        }
        if (cursor < paragraph.length) out.append(paragraph, cursor, paragraph.length)
        return ReaderRenderedText(out.toString(), renderedSpans, readingRanges)
    }

    /**
     * The style range for one inserted reading: the reading itself plus the
     * parentheses [render] wrapped it in, so the smaller muted reading style
     * also shrinks the brackets instead of leaving full-size parentheses
     * beside tiny kana. Returns null for an empty or out-of-range span.
     */
    fun readingStyleRange(rendered: ReaderRenderedText, range: IntRange): IntRange? {
        if (range.isEmpty()) return null
        val text = rendered.text
        if (text.isEmpty()) return null
        val first = range.first
        val last = range.last
        if (first < 0 || last < first || last >= text.length) return null
        val start = if (first > 0 && text[first - 1] == '(') first - 1 else first
        val end = if (last + 1 < text.length && text[last + 1] == ')') last + 1 else last
        return start..end
    }

    /**
     * Map an offset in the rendered text (which may contain inserted
     * `(reading)` runs) back to the original paragraph offset, so sentence
     * extraction and translation never see the inserted readings.
     */
    fun originalOffsetFor(rendered: ReaderRenderedText, renderedOffset: Int): Int {
        val limit = renderedOffset.coerceIn(0, rendered.text.length)
        if (rendered.readingRanges.isEmpty()) return limit
        val blocks = rendered.readingRanges.map { range ->
            val start = (range.first - 1).coerceAtLeast(0)
            val end = (range.last + 1).coerceAtMost(rendered.text.length - 1)
            start..end
        }
        var original = 0
        for (index in 0 until limit) {
            if (blocks.none { index in it }) original++
        }
        return original
    }

    /** Map an original-paragraph range to the rendered text, skipping readings. */
    fun renderedRangeFor(rendered: ReaderRenderedText, originalStart: Int, originalEndExclusive: Int): IntRange? {
        val length = rendered.text.length
        if (length == 0 || originalEndExclusive <= originalStart || originalStart < 0) return null
        if (rendered.readingRanges.isEmpty()) {
            val s = originalStart.coerceIn(0, length)
            val e = originalEndExclusive.coerceIn(s, length)
            return if (e > s) s until e else null
        }
        val blocks = rendered.readingRanges.map { range ->
            val start = (range.first - 1).coerceAtLeast(0)
            val end = (range.last + 1).coerceAtMost(length - 1)
            start..end
        }
        var renderedIndex = 0
        var originalIndex = 0
        var startOut = -1
        var endOut = -1
        while (renderedIndex < length) {
            if (blocks.any { renderedIndex in it }) {
                renderedIndex++
                continue
            }
            if (originalIndex == originalStart) startOut = renderedIndex
            if (originalIndex == originalEndExclusive) {
                endOut = renderedIndex
                break
            }
            originalIndex++
            if (originalIndex == originalEndExclusive) {
                endOut = renderedIndex + 1
                break
            }
            renderedIndex++
        }
        if (endOut < 0 && originalIndex == originalEndExclusive) endOut = length
        if (startOut < 0 || endOut <= startOut) return null
        return startOut until endOut
    }
}
