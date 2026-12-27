package com.huabi.lens.reader.analysis

import com.huabi.lens.reader.BookDocument
import com.huabi.lens.reader.BookPage
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.LookupEntry
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * One piece of content the learner has already seen or looked up, used as
 * input for i+1 recommendations. [text] may contain one sentence or several;
 * it is split with the same splitter used by the analyzer. [sourceId] is a
 * book id or any caller-chosen source key; [page] is a zero-based page index
 * (-1 when unknown). [timestamp] is optional and only used by callers for
 * ordering their own history.
 */
data class SeenSentence(
    val text: String,
    val sourceId: String = "",
    val page: Int = -1,
    val timestamp: Long = 0L,
)

/**
 * Configuration for [IPlusOneFinder].
 *
 * @param targetUnknown exact number of distinct unknown content words the
 *   sentence must contain. Default 1 (i+1); allowed 0..2. 0 finds already
 *   comprehensible i+0 sentences.
 * @param minContentWords minimum number of content-word tokens in the
 *   sentence. Default 3, so tiny fragments are never recommended.
 * @param minKnownWords minimum number of known content-word tokens in the
 *   sentence. Default 1, so with no knowledge map at all no sentence is
 *   returned (there is no anchor to measure against). Set 0 only if
 *   all-unknown sentences are acceptable.
 * @param minChars / @param maxChars sentence length bounds in Unicode code
 *   points, applied to the trimmed sentence.
 * @param limit maximum returned candidates after sorting.
 * @param includeIgnoredAsKnown when true (default) [KnowledgeStatus.IGNORED]
 *   words count as known and are never reported as the unknown target. When
 *   false, ignored words count as unknown.
 * @param unknownImportance optional word -> frequency/count map used to
 *   boost candidates whose unknown word matters more (for example counts from
 *   [BookVocabularyReport.frequentWords]). Keys are normalized on use. Each
 *   point contributes 4 to the score, capped at 20.
 * @param dedupe when true (default) sentences identical after whitespace
 *   normalization are collapsed, keeping the highest-scoring occurrence.
 */
data class IPlusOneConfig(
    val targetUnknown: Int = 1,
    val minContentWords: Int = 3,
    val minKnownWords: Int = 1,
    val minChars: Int = 4,
    val maxChars: Int = 160,
    val limit: Int = 20,
    val includeIgnoredAsKnown: Boolean = true,
    val unknownImportance: Map<String, Int> = emptyMap(),
    val dedupe: Boolean = true,
) {
    init {
        require(targetUnknown in 0..2) { "targetUnknown must be 0, 1 or 2" }
        require(minChars >= 0) { "minChars must be non-negative" }
        require(maxChars >= 0) { "maxChars must be non-negative" }
    }
}

/**
 * One comprehensible-input recommendation.
 *
 * [unknownWords] are distinct normalized base words the learner does not know
 * yet, in order of first appearance; its size always equals the configured
 * target. [knownWordsCount] is the number of known content-word tokens,
 * [knownUniqueWords] the number of distinct known base words and
 * [contentWordsCount] the number of content-word tokens in the sentence.
 * [score] is deterministic and higher is better. [page] and [sourceId] point
 * back to where the sentence came from. [translation] is always null unless a
 * caller attaches one.
 */
data class IPlusOneCandidate(
    val sentence: String,
    val sourceId: String = "",
    val page: Int = -1,
    val unknownWords: List<String> = emptyList(),
    val knownWordsCount: Int = 0,
    val knownUniqueWords: Int = 0,
    val contentWordsCount: Int = 0,
    val score: Double = 0.0,
    val translation: String? = null,
) {
    val unknownCount: Int get() = unknownWords.size
    val isExactIPlusOne: Boolean get() = unknownWords.size == 1
}

/**
 * Pure comprehensible-input (i+1) recommender.
 *
 * Knowledge rules (identical to the vocabulary analyzer):
 *  - Known for comprehension: [KnowledgeStatus.KNOWN], plus
 *    [KnowledgeStatus.IGNORED] while [IPlusOneConfig.includeIgnoredAsKnown] is
 *    true. External statuses are resolved after the local status map.
 *  - NEW, LEARNING and REVIEWING words are unknown. A word is counted once as
 *    unknown no matter how often it repeats, so 同じ word twice is still i+1.
 *
 * Empty knowledge map rule: every content word is unknown, so no sentence can
 * satisfy the default one-known-anchor requirement ([IPlusOneConfig.minKnownWords]
 * = 1); the finder returns an empty list rather than guessing.
 *
 * Scoring (deterministic):
 *  - base 50 for matching the unknown target
 *  - up to +20 from [IPlusOneConfig.unknownImportance] (4 per point)
 *  - +15 when 8..45 characters, +8 for 4..7 or 46..90, +2 otherwise
 *  - +10 when the sentence ends with sentence punctuation
 *  - +2 balanced quotes/brackets, -4 when unbalanced
 *  - up to +10 for distinct known words (2 each)
 *  - rounded to 2 decimals. Ties sort by sourceId, page, sentence.
 */
object IPlusOneFinder {

    /**
     * Evaluates one sentence with tokens that were already produced for it.
     * Returns null when any threshold fails.
     */
    fun evaluateSentence(
        sentence: String,
        tokens: List<AnalysisToken>,
        statuses: Map<String, KnowledgeStatus> = emptyMap(),
        externalStatuses: Map<String, KnowledgeStatus> = emptyMap(),
        config: IPlusOneConfig = IPlusOneConfig(),
        sourceId: String = "",
        page: Int = -1,
        translation: String? = null,
    ): IPlusOneCandidate? = evaluateNormalized(
        sentence = sentence,
        tokens = tokens,
        statusMap = normalizeStatusMap(statuses),
        externalMap = normalizeStatusMap(externalStatuses),
        importance = normalizeImportance(config.unknownImportance),
        config = config,
        sourceId = sourceId,
        page = page,
        translation = translation,
    )

    /**
     * Scans a whole book page by page, tokenizing each sentence separately.
     * Image pages are skipped (progress still advances). Does not close [doc].
     */
    suspend fun forBook(
        doc: BookDocument,
        tokenizer: AnalysisTokenizer,
        statuses: Map<String, KnowledgeStatus> = emptyMap(),
        externalStatuses: Map<String, KnowledgeStatus> = emptyMap(),
        config: IPlusOneConfig = IPlusOneConfig(),
        onProgress: ((IPlusOneProgress) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): List<IPlusOneCandidate> {
        val statusMap = normalizeStatusMap(statuses)
        val externalMap = normalizeStatusMap(externalStatuses)
        val importance = normalizeImportance(config.unknownImportance)
        val collector = CandidateCollector(config.dedupe)
        val totalPages = doc.pageCount.coerceAtLeast(0)
        onProgress?.invoke(IPlusOneProgress(0, totalPages, 0))
        for (index in 0 until totalPages) {
            if (isCancelled()) throw AnalysisCancelledException()
            currentCoroutineContext().ensureActive()
            val page = doc.page(index)
            if (page is BookPage.Text && page.text.isNotBlank()) {
                val pieces = SentenceSplitter.split(page.text)
                for (piece in pieces) {
                    if (piece.text.isBlank()) continue
                    val tokens = tokenizer.tokenize(piece.text)
                    if (isCancelled()) throw AnalysisCancelledException()
                    val candidate = evaluateNormalized(
                        sentence = piece.text,
                        tokens = tokens,
                        statusMap = statusMap,
                        externalMap = externalMap,
                        importance = importance,
                        config = config,
                        sourceId = doc.meta.id,
                        page = index,
                        translation = null,
                    )
                    if (candidate != null) collector.add(candidate)
                }
            }
            onProgress?.invoke(IPlusOneProgress(index + 1, totalPages, collector.count))
        }
        return collector.finish(config.limit)
    }

    /**
     * Finds i+1 candidates in previously seen content: lookup-log contexts,
     * highlighted passages, recent reading snippets. Every [SeenSentence] is
     * split into sentences if needed; [SeenSentence.sourceId] and
     * [SeenSentence.page] are copied onto candidates.
     */
    suspend fun forSeenContent(
        seen: List<SeenSentence>,
        tokenizer: AnalysisTokenizer,
        statuses: Map<String, KnowledgeStatus> = emptyMap(),
        externalStatuses: Map<String, KnowledgeStatus> = emptyMap(),
        config: IPlusOneConfig = IPlusOneConfig(),
        onProgress: ((IPlusOneProgress) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): List<IPlusOneCandidate> {
        val statusMap = normalizeStatusMap(statuses)
        val externalMap = normalizeStatusMap(externalStatuses)
        val importance = normalizeImportance(config.unknownImportance)
        val collector = CandidateCollector(config.dedupe)
        val total = seen.size
        onProgress?.invoke(IPlusOneProgress(0, 0, 0))
        for (index in seen.indices) {
            if (isCancelled()) throw AnalysisCancelledException()
            currentCoroutineContext().ensureActive()
            val item = seen[index]
            if (item.text.isNotBlank()) {
                val pieces = SentenceSplitter.split(item.text)
                for (piece in pieces) {
                    if (piece.text.isBlank()) continue
                    val tokens = tokenizer.tokenize(piece.text)
                    if (isCancelled()) throw AnalysisCancelledException()
                    val candidate = evaluateNormalized(
                        sentence = piece.text,
                        tokens = tokens,
                        statusMap = statusMap,
                        externalMap = externalMap,
                        importance = importance,
                        config = config,
                        sourceId = item.sourceId,
                        page = item.page,
                        translation = null,
                    )
                    if (candidate != null) collector.add(candidate)
                }
            }
            onProgress?.invoke(IPlusOneProgress(index + 1, total, collector.count))
        }
        return collector.finish(config.limit)
    }

    /** Scans one block of text, splitting it into sentences first. */
    suspend fun forText(
        text: String,
        tokenizer: AnalysisTokenizer,
        sourceId: String = "",
        page: Int = -1,
        statuses: Map<String, KnowledgeStatus> = emptyMap(),
        externalStatuses: Map<String, KnowledgeStatus> = emptyMap(),
        config: IPlusOneConfig = IPlusOneConfig(),
        isCancelled: () -> Boolean = { false },
    ): List<IPlusOneCandidate> = forSeenContent(
        seen = listOf(SeenSentence(text = text, sourceId = sourceId, page = page)),
        tokenizer = tokenizer,
        statuses = statuses,
        externalStatuses = externalStatuses,
        config = config,
        isCancelled = isCancelled,
    )

    /**
     * Converts lookup-log entries into seen sentences for [forSeenContent].
     * Entries with a blank context are skipped because they carry no sentence
     * to recommend. [fallbackSourceId] fills in a blank `bookId`.
     */
    fun seenFromLookupLog(entries: List<LookupEntry>, fallbackSourceId: String = ""): List<SeenSentence> =
        entries.mapNotNull { entry ->
            val context = entry.context.trim()
            if (context.isEmpty()) {
                null
            } else {
                SeenSentence(
                    text = context,
                    sourceId = entry.bookId.ifBlank { fallbackSourceId },
                    page = entry.page,
                    timestamp = entry.timestamp,
                )
            }
        }

    /** Splits text into sentences using the analyzer's punctuation rules. */
    fun splitSentences(text: String): List<String> = SentenceSplitter.split(text).map { it.text }

    private fun evaluateNormalized(
        sentence: String,
        tokens: List<AnalysisToken>,
        statusMap: Map<String, KnowledgeStatus>,
        externalMap: Map<String, KnowledgeStatus>,
        importance: Map<String, Int>,
        config: IPlusOneConfig,
        sourceId: String,
        page: Int,
        translation: String?,
    ): IPlusOneCandidate? {
        val clean = AnalysisText.normalizeSentence(sentence)
        if (clean.isEmpty()) return null
        val length = AnalysisText.codePointLength(clean)
        if (length < config.minChars || length > config.maxChars) return null
        if (tokens.isEmpty()) return null

        var contentTokens = 0
        var knownTokens = 0
        val distinctKnown = LinkedHashSet<String>()
        val distinctUnknown = LinkedHashSet<String>()

        for (token in tokens) {
            val word = contentTokenBase(token) ?: continue
            contentTokens++
            val status = effectiveStatus(word, statusMap, externalMap)
            if (isKnownForComprehension(status, config.includeIgnoredAsKnown)) {
                knownTokens++
                distinctKnown.add(word)
            } else {
                distinctUnknown.add(word)
            }
        }
        if (contentTokens < config.minContentWords) return null
        if (knownTokens < config.minKnownWords) return null
        if (distinctUnknown.size != config.targetUnknown) return null

        var score = BASE_SCORE
        if (distinctUnknown.isNotEmpty()) {
            var maxImportance = 0
            for (word in distinctUnknown) {
                val value = importance[word] ?: 0
                if (value > maxImportance) maxImportance = value
            }
            score += minOf(20.0, 4.0 * maxImportance.coerceAtLeast(0))
        }
        score += when {
            length in 8..45 -> 15.0
            length in 4..7 || length in 46..90 -> 8.0
            else -> 2.0
        }
        if (endsWithSentenceTerminator(clean)) score += 10.0
        score += if (delimitersBalanced(clean)) 2.0 else -4.0
        score += minOf(10.0, distinctKnown.size * 2.0)

        return IPlusOneCandidate(
            sentence = clean,
            sourceId = sourceId,
            page = page,
            unknownWords = distinctUnknown.toList(),
            knownWordsCount = knownTokens,
            knownUniqueWords = distinctKnown.size,
            contentWordsCount = contentTokens,
            score = AnalysisText.round2(score),
            translation = translation,
        )
    }

    private const val BASE_SCORE = 50.0

    private fun normalizeImportance(raw: Map<String, Int>): Map<String, Int> {
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Int>(raw.size)
        for ((key, value) in raw) {
            val word = AnalysisText.normalizeWord(key)
            if (word.isNotEmpty()) {
                val existing = out[word]
                out[word] = if (existing == null) value else maxOf(existing, value)
            }
        }
        return out
    }

    private class CandidateCollector(private val dedupe: Boolean) {
        private val bySentence = LinkedHashMap<String, IPlusOneCandidate>()
        private val all = ArrayList<IPlusOneCandidate>()

        val count: Int get() = if (dedupe) bySentence.size else all.size

        fun add(candidate: IPlusOneCandidate) {
            if (!dedupe) {
                all.add(candidate)
                return
            }
            val key = AnalysisText.normalizeSentence(candidate.sentence)
            val existing = bySentence[key]
            if (existing == null || candidate.score > existing.score) bySentence[key] = candidate
        }

        fun finish(limit: Int): List<IPlusOneCandidate> {
            if (limit <= 0) return emptyList()
            val source: Collection<IPlusOneCandidate> = if (dedupe) bySentence.values else all
            return source.sortedWith(
                compareByDescending<IPlusOneCandidate> { it.score }
                    .thenBy { it.sourceId }
                    .thenBy { it.page }
                    .thenBy { it.sentence }
            ).take(limit)
        }
    }
}

/**
 * True when [sentence] ends with Japanese/Chinese/Latin sentence punctuation
 * after optional closing quotes or brackets.
 */
internal fun endsWithSentenceTerminator(sentence: String): Boolean {
    var end = sentence.length
    while (end > 0) {
        val c = sentence[end - 1]
        if (c.isWhitespace() || "」』）)】〕〉》】\"'”’".indexOf(c) >= 0) {
            end--
        } else {
            break
        }
    }
    if (end <= 0) return false
    val last = sentence[end - 1]
    return "。！？!?…．.".indexOf(last) >= 0
}

/**
 * True when Japanese/Chinese brackets, parentheses, square brackets and
 * straight double quotes are balanced. ASCII apostrophes are ignored.
 */
internal fun delimitersBalanced(text: String): Boolean {
    val pairs = listOf(
        '(' to ')', '（' to '）', '「' to '」', '『' to '』', '【' to '】',
        '[' to ']', '〈' to '〉', '《' to '》', '“' to '”',
    )
    for ((open, close) in pairs) {
        var balance = 0
        for (c in text) {
            if (c == open) balance++
            if (c == close) balance--
            if (balance < 0) return false
        }
        if (balance != 0) return false
    }
    var straightQuotes = 0
    for (c in text) if (c == '"') straightQuotes++
    return straightQuotes % 2 == 0
}
