package com.huabi.lens.news

/**
 * Character-range karaoke model for one read-aloud sentence.
 *
 * Android TextToSpeech reports the spoken character range of the current
 * utterance through UtteranceProgressListener.onRangeStart (API 26+). The
 * offsets are into the exact sentence text handed to the engine, so a
 * [KaraokeTextMap] places each reader token in that text once, maps a spoken
 * range to the token being said, and produces the sentence/word highlight
 * spans the Compose reader paints with AnnotatedString spans.
 *
 * Everything here is pure Kotlin and unit-tested without Android.
 */

/** What a highlight span does: soft sentence emphasis or solid word fill. */
enum class KaraokeSpanKind { SENTENCE_SOFT, WORD_SOLID }

/** Highlight span over the sentence text (not yet clipped to a token). */
data class KaraokeSpan(val start: Int, val end: Int, val kind: KaraokeSpanKind)

/**
 * What the reader should highlight right now: the active sentence and,
 * optionally, the token index being spoken inside that sentence. A null
 * [wordTokenIndex] means sentence-level highlight only (range data has not
 * arrived yet, the engine does not report ranges, or the highlight is paused
 * before a word was reached).
 */
data class KaraokePresentation(
    val sentenceIndex: Int? = null,
    val wordTokenIndex: Int? = null,
)

/**
 * Character range of one token in the sentence text. [tokenIndex] indexes
 * [ReaderSentence.tokens]; [isWord] mirrors [ReaderToken.isWord] so
 * punctuation stays non-tappable and never becomes a solid word highlight.
 */
data class KaraokeTokenRange(
    val tokenIndex: Int,
    val start: Int,
    val end: Int,
    val isWord: Boolean,
)

/**
 * Token-to-character map for one sentence.
 */
class KaraokeTextMap(
    val text: String,
    val tokenRanges: List<KaraokeTokenRange>,
) {

    fun rangeForToken(tokenIndex: Int): KaraokeTokenRange? =
        tokenRanges.firstOrNull { it.tokenIndex == tokenIndex }

    /**
     * Token index of the word being spoken for the `[offset, endExclusive)`
     * character range reported by onRangeStart. A range that starts on
     * punctuation/whitespace after a word keeps that word lit (the way a
     * reader's eye stays on the word just spoken); leading punctuation lights
     * the first word; a range inside or overlapping a word returns that word.
     * Returns null when the sentence has no word tokens.
     */
    fun wordTokenAt(offset: Int, endExclusive: Int = offset + 1): Int? {
        val words = tokenRanges.filter { it.isWord }
        if (words.isEmpty()) return null
        val start = offset.coerceAtLeast(0)
        val last = maxOf(start, endExclusive - 1)
        // 1. The spoken range starts inside a word.
        words.firstOrNull { start >= it.start && start < it.end }?.let { return it.tokenIndex }
        // 2. The spoke range overlaps a word (multi-character range edge case).
        words.firstOrNull { start < it.end && last >= it.start }?.let { return it.tokenIndex }
        // 3. Trailing punctuation/space: keep the word just spoken lit.
        words.lastOrNull { it.end <= start }?.let { return it.tokenIndex }
        // 4. Leading punctuation/space: light the first word.
        return words.firstOrNull { it.start >= start }?.tokenIndex ?: words.first().tokenIndex
    }

    /**
     * Spans over [text] for [presentation] when [sentenceIndex] is the active
     * sentence. Order is layering order: sentence soft span first, solid word
     * span second so it paints over the sentence layer. Empty when this
     * sentence is not active.
     */
    fun spansFor(presentation: KaraokePresentation, sentenceIndex: Int): List<KaraokeSpan> {
        if (presentation.sentenceIndex != sentenceIndex || text.isEmpty()) return emptyList()
        val out = ArrayList<KaraokeSpan>(2)
        out.add(KaraokeSpan(0, text.length, KaraokeSpanKind.SENTENCE_SOFT))
        val tokenIndex = presentation.wordTokenIndex
        if (tokenIndex != null) {
            val range = tokenRanges.firstOrNull { it.tokenIndex == tokenIndex && it.isWord }
            if (range != null && range.end > range.start) {
                out.add(KaraokeSpan(range.start, range.end, KaraokeSpanKind.WORD_SOLID))
            }
        }
        return out
    }

    companion object {
        fun of(sentence: ReaderSentence): KaraokeTextMap = of(sentence.text, sentence.tokens)

        /**
         * Place each token's surface in [text] by a forward cursor search, so
         * skipped whitespace or punctuation between tokens does not shift
         * later ranges. Tokens whose surface cannot be located are left
         * unmapped (their boxes render plain and unpainted but stay tappable).
         */
        fun of(text: String, tokens: List<ReaderToken>): KaraokeTextMap {
            val ranges = ArrayList<KaraokeTokenRange>(tokens.size)
            var cursor = 0
            tokens.forEachIndexed { index, token ->
                val surface = token.surface
                if (surface.isEmpty()) return@forEachIndexed
                var at = text.indexOf(surface, cursor)
                if (at < 0) at = text.indexOf(surface)
                if (at < 0) return@forEachIndexed
                val end = at + surface.length
                ranges.add(KaraokeTokenRange(index, at, end, token.isWord))
                if (end > cursor) cursor = end
            }
            return KaraokeTextMap(text, ranges)
        }
    }
}

/** Layers the reader composes over one sentence, bottom to top. */
enum class KaraokeLayerKind { LOOKUP, READING, SENTENCE_HIGHLIGHT, WORD_HIGHLIGHT }

/**
 * One layer span over the sentence text: tap/lookup targets for word tokens,
 * stacked reading annotations (furigana/pinyin), and sentence/word highlights.
 */
data class KaraokeLayerSpan(
    val start: Int,
    val end: Int,
    val kind: KaraokeLayerKind,
    val tokenIndex: Int? = null,
    val reading: String? = null,
)

object KaraokeSpans {

    /**
     * Clip sentence-level spans to one token and shift them to local 0-based
     * offsets for that token's own AnnotatedString. Order is preserved so a
     * solid word span still paints after a soft sentence span.
     */
    fun localSpans(spans: List<KaraokeSpan>, tokenStart: Int, tokenEnd: Int): List<KaraokeSpan> {
        if (tokenEnd <= tokenStart) return emptyList()
        val out = ArrayList<KaraokeSpan>(spans.size)
        for (span in spans) {
            val start = maxOf(span.start, tokenStart)
            val end = minOf(span.end, tokenEnd)
            if (end > start) out.add(KaraokeSpan(start - tokenStart, end - tokenStart, span.kind))
        }
        return out
    }

    /**
     * Layered view of one sentence: tap/lookup spans for every word token,
     * stacked reading spans when [showReadings] is on, then the active
     * sentence and word highlight spans on top. Highlighting only appends
     * layers; lookup/tap spans are never removed or rewritten, so
     * tap-to-lookup keeps working while karaoke runs.
     */
    fun layers(
        sentence: ReaderSentence,
        presentation: KaraokePresentation,
        showReadings: Boolean,
    ): List<KaraokeLayerSpan> {
        val map = KaraokeTextMap.of(sentence)
        val out = ArrayList<KaraokeLayerSpan>()
        for (range in map.tokenRanges) {
            if (range.isWord) {
                out.add(KaraokeLayerSpan(range.start, range.end, KaraokeLayerKind.LOOKUP, range.tokenIndex))
            }
        }
        if (showReadings) {
            for (range in map.tokenRanges) {
                val token = sentence.tokens.getOrNull(range.tokenIndex) ?: continue
                if (token.isWord && token.reading.isNotEmpty()) {
                    out.add(
                        KaraokeLayerSpan(
                            start = range.start,
                            end = range.end,
                            kind = KaraokeLayerKind.READING,
                            tokenIndex = range.tokenIndex,
                            reading = token.reading,
                        ),
                    )
                }
            }
        }
        for (span in map.spansFor(presentation, sentence.index)) {
            out.add(
                KaraokeLayerSpan(
                    start = span.start,
                    end = span.end,
                    kind = if (span.kind == KaraokeSpanKind.WORD_SOLID) {
                        KaraokeLayerKind.WORD_HIGHLIGHT
                    } else {
                        KaraokeLayerKind.SENTENCE_HIGHLIGHT
                    },
                ),
            )
        }
        return out
    }
}
