package com.huabi.lens.ui.reader

import com.huabi.lens.language.TokenSpan

/**
 * One tappable word range inside a paragraph. [start] is inclusive and
 * [endExclusive] exclusive in the paragraph's UTF-16 char offsets, matching the
 * offsets Compose's TextLayoutResult reports.
 */
data class ReaderWordSpan(
    val start: Int,
    val endExclusive: Int,
    val surface: String,
    val lookupForm: String,
    val reading: String,
    val token: TokenSpan,
)

/**
 * Maps language engine tokens onto character ranges of a paragraph. Tokens are
 * located left to right, so repeated words bind to successive occurrences. Any
 * token that cannot be located verbatim is skipped rather than mis-bound.
 */
object ReaderTokenizer {

    fun spansFor(paragraph: String, tokens: List<TokenSpan>): List<ReaderWordSpan> {
        if (paragraph.isEmpty() || tokens.isEmpty()) return emptyList()
        val spans = ArrayList<ReaderWordSpan>(tokens.size)
        var cursor = 0
        for (token in tokens) {
            val surface = token.surface
            if (surface.isEmpty() || surface.isBlank()) continue
            val start = paragraph.indexOf(surface, cursor)
            if (start < 0) continue
            val end = start + surface.length
            spans.add(
                ReaderWordSpan(
                    start = start,
                    endExclusive = end,
                    surface = surface,
                    lookupForm = token.lookupForm.ifBlank { surface },
                    reading = token.reading.orEmpty(),
                    token = token,
                ),
            )
            cursor = end
        }
        return spans
    }

    /** The span containing char [offset], or null for gaps and out-of-range offsets. */
    fun spanAt(spans: List<ReaderWordSpan>, offset: Int): ReaderWordSpan? {
        if (spans.isEmpty() || offset < 0) return null
        var lo = 0
        var hi = spans.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val span = spans[mid]
            when {
                offset < span.start -> hi = mid - 1
                offset >= span.endExclusive -> lo = mid + 1
                else -> return span
            }
        }
        return null
    }
}
