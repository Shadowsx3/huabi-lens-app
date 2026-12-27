package com.huabi.lens.reader.study

/**
 * One token of a reader page. [start] and [end] are character offsets into
 * the page text, end exclusive. [reading] is optional (kana or pinyin).
 * Tokens with [isWord] false (punctuation, whitespace) are ignored by
 * highlighting and the vocabulary list.
 */
data class ReaderToken(
    val text: String,
    val reading: String = "",
    val start: Int = 0,
    val end: Int = 0,
    val isWord: Boolean = true,
)

/**
 * Pure, Android-free helpers that turn reader tokens plus local word states
 * (from [WordKnowledgeStore.statusMap] or any word -> [KnowledgeStatus] map)
 * into decoration ranges and a per-page vocabulary list.
 *
 * Highlight grouping:
 *  - [KnowledgeStatus.KNOWN] -> [HighlightKind.KNOWN]
 *  - [KnowledgeStatus.LEARNING] and [KnowledgeStatus.REVIEWING] -> [HighlightKind.LEARNING]
 *    (use [StudySpan.status] when a finer colour is wanted)
 *  - [KnowledgeStatus.IGNORED] -> [HighlightKind.IGNORED]
 *  - [KnowledgeStatus.NEW] -> no span (plain text)
 *
 * The sentence splitter is deliberately self-contained (Japanese punctuation
 * plus newlines; Latin periods are not treated as terminators) so this file
 * never depends on UI or tokenizer code.
 */
object ReaderStudyText {

    enum class HighlightKind { KNOWN, LEARNING, IGNORED }

    data class StudySpan(
        val start: Int,
        val end: Int,
        val kind: HighlightKind,
        val status: KnowledgeStatus,
        val word: String,
    )

    data class PageVocab(
        val word: String,
        val reading: String,
        val status: KnowledgeStatus,
        val count: Int,
        val firstStart: Int,
    )

    data class SentenceSpan(
        val text: String,
        val start: Int,
        val end: Int,
    )

    private const val TERMINATORS = "。．！？!?\n"
    private const val CLOSERS = "」』）)】〕〉》\"'”’"

    private val TOKEN_ORDER: Comparator<ReaderToken> = compareBy<ReaderToken> { it.start }
        .thenByDescending { it.end - it.start }

    /** The highlight group for [status], or null when the token stays plain ([KnowledgeStatus.NEW]). */
    fun highlightKind(status: KnowledgeStatus): HighlightKind? = when (status) {
        KnowledgeStatus.KNOWN -> HighlightKind.KNOWN
        KnowledgeStatus.LEARNING, KnowledgeStatus.REVIEWING -> HighlightKind.LEARNING
        KnowledgeStatus.IGNORED -> HighlightKind.IGNORED
        KnowledgeStatus.NEW -> null
    }

    /**
     * Keeps only real word tokens that fit inside [text], normalizes word and
     * reading text, sorts by start offset and drops tokens that overlap an
     * earlier token (the longer token wins when two start at the same offset).
     */
    fun sanitizeTokens(text: String, tokens: List<ReaderToken>): List<ReaderToken> {
        val length = text.length
        if (length == 0) return emptyList()
        val candidates = ArrayList<ReaderToken>(tokens.size)
        for (t in tokens) {
            if (!t.isWord || t.text.isBlank()) continue
            if (t.start < 0 || t.start >= length) continue
            val end = minOf(t.end, length)
            if (end <= t.start) continue
            val word = StudyIo.normalizeWord(t.text)
            if (word.isEmpty()) continue
            candidates.add(
                ReaderToken(
                    text = word,
                    reading = StudyIo.normalizeReading(t.reading),
                    start = t.start,
                    end = end,
                    isWord = true,
                )
            )
        }
        return deoverlap(candidates)
    }

    /**
     * Highlight spans for [tokens] against [states]. Token offsets are used
     * as given (after validating they are non-negative, ordered and within
     * [maxEnd]); overlapping tokens are dropped. Status lookup tries the raw
     * token text first and then its normalized form.
     */
    fun highlightSpans(
        tokens: List<ReaderToken>,
        states: Map<String, KnowledgeStatus>,
        maxEnd: Int = Int.MAX_VALUE,
    ): List<StudySpan> {
        val out = ArrayList<StudySpan>()
        for (t in prepareForOffsets(tokens, maxEnd)) {
            val normalized = StudyIo.normalizeWord(t.text)
            val status = states[t.text] ?: states[normalized] ?: KnowledgeStatus.NEW
            val kind = highlightKind(status) ?: continue
            out.add(StudySpan(t.start, t.end, kind, status, normalized))
        }
        return out
    }

    /** [highlightSpans] with tokens clamped to [text] and sanitized by [sanitizeTokens] first. */
    fun highlightSpans(
        text: String,
        tokens: List<ReaderToken>,
        states: Map<String, KnowledgeStatus>,
    ): List<StudySpan> {
        val clean = sanitizeTokens(text, tokens)
        val out = ArrayList<StudySpan>(clean.size)
        for (t in clean) {
            val status = states[t.text] ?: KnowledgeStatus.NEW
            val kind = highlightKind(status) ?: continue
            out.add(StudySpan(t.start, t.end, kind, status, t.text))
        }
        return out
    }

    /**
     * Per-page vocabulary list in order of first appearance: unique word,
     * first non-blank reading, current state (untracked words are
     * [KnowledgeStatus.NEW]), occurrence count and the first start offset.
     * Capped at [limit] entries.
     */
    fun pageVocabulary(
        tokens: List<ReaderToken>,
        states: Map<String, KnowledgeStatus>,
        limit: Int = 200,
    ): List<PageVocab> {
        val cap = limit.coerceAtLeast(0)
        if (cap == 0) return emptyList()
        val clean = prepareForOffsets(tokens, Int.MAX_VALUE)
        val order = LinkedHashMap<String, Accumulator>()
        for (t in clean) {
            val key = StudyIo.normalizeWord(t.text)
            if (key.isEmpty()) continue
            val reading = StudyIo.normalizeReading(t.reading)
            val acc = order[key]
            if (acc == null) {
                order[key] = Accumulator(key, reading, t.start)
            } else {
                if (acc.reading.isEmpty() && reading.isNotEmpty()) acc.reading = reading
                acc.count++
            }
        }
        val out = ArrayList<PageVocab>(minOf(cap, order.size))
        for (acc in order.values) {
            if (out.size >= cap) break
            out.add(
                PageVocab(
                    word = acc.word,
                    reading = acc.reading,
                    status = states[acc.word] ?: KnowledgeStatus.NEW,
                    count = acc.count,
                    firstStart = acc.firstStart,
                )
            )
        }
        return out
    }

    /** [pageVocabulary] with tokens clamped to and sanitized against [text] first. */
    fun pageVocabulary(
        text: String,
        tokens: List<ReaderToken>,
        states: Map<String, KnowledgeStatus>,
        limit: Int = 200,
    ): List<PageVocab> {
        val clean = sanitizeTokens(text, tokens)
        val cap = limit.coerceAtLeast(0)
        if (cap == 0) return emptyList()
        val order = LinkedHashMap<String, Accumulator>()
        for (t in clean) {
            val acc = order[t.text]
            if (acc == null) {
                order[t.text] = Accumulator(t.text, t.reading, t.start)
            } else {
                if (acc.reading.isEmpty() && t.reading.isNotEmpty()) acc.reading = t.reading
                acc.count++
            }
        }
        val out = ArrayList<PageVocab>(minOf(cap, order.size))
        for (acc in order.values) {
            if (out.size >= cap) break
            out.add(
                PageVocab(
                    word = acc.word,
                    reading = acc.reading,
                    status = states[acc.word] ?: KnowledgeStatus.NEW,
                    count = acc.count,
                    firstStart = acc.firstStart,
                )
            )
        }
        return out
    }

    /**
     * Splits [text] into sentences. Terminators are 。 ． ！ ？ ! ? and
     * newline; trailing closing quotes/brackets (」』）)】〕〉》 and ASCII or
     * curly quotes) and repeated terminators stay with the sentence.
     * Whitespace between sentences is skipped; offsets point into [text].
     */
    fun splitSentences(text: String): List<SentenceSpan> {
        if (text.isEmpty()) return emptyList()
        return com.huabi.lens.language.JapaneseSentenceSplitter.split(text)
            .map { SentenceSpan(it.text, it.start, it.end) }
    }

    private fun prepareForOffsets(tokens: List<ReaderToken>, maxEnd: Int): List<ReaderToken> {
        val candidates = ArrayList<ReaderToken>(tokens.size)
        for (t in tokens) {
            if (!t.isWord || t.text.isBlank()) continue
            if (t.start < 0 || t.end <= t.start) continue
            if (maxEnd != Int.MAX_VALUE && t.end > maxEnd) continue
            candidates.add(t)
        }
        return deoverlap(candidates)
    }

    private fun deoverlap(candidates: List<ReaderToken>): List<ReaderToken> {
        val sorted = candidates.sortedWith(TOKEN_ORDER)
        val kept = ArrayList<ReaderToken>(sorted.size)
        var lastEnd = -1
        for (t in sorted) {
            if (t.start >= lastEnd) {
                kept.add(t)
                lastEnd = t.end
            }
        }
        return kept
    }

    private class Accumulator(
        val word: String,
        var reading: String,
        val firstStart: Int,
        var count: Int = 1,
    )
}
