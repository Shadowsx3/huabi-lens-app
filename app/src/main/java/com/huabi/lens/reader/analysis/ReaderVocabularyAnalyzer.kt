package com.huabi.lens.reader.analysis

import android.content.Context
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageEngines
import com.huabi.lens.reader.BookDocument
import com.huabi.lens.reader.BookMeta
import com.huabi.lens.reader.BookPage
import com.huabi.lens.reader.Chapter
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.WordKnowledgeStore
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Coverage thresholds used throughout reader insights. */
object CoverageThresholds {
    /** 95% familiar-word coverage: supported reading with occasional lookups. */
    const val SUPPORTED = 95.0

    /** 98% familiar-word coverage: comfortable independent reading. */
    const val COMFORTABLE = 98.0
}

/**
 * Options for [ReaderVocabularyAnalyzer]. All fields have deterministic,
 * documented defaults; ranking and coverage math never depend on time or
 * locale.
 *
 * @param lang source language code ("ja", "zh", "zh-Hant", "en", ...). Used
 *   only for the reading-time rate and the clearly-labeled Japanese level
 *   heuristic.
 * @param topWords maximum size of [BookVocabularyReport.frequentWords].
 * @param unknownLimit maximum size of [BookVocabularyReport.unknownWords].
 * @param minCount words seen fewer times than this are omitted from both
 *   ranked lists (they still count toward tokens, unique words and coverage).
 * @param threshold familiar-word coverage percent required by
 *   [BookVocabularyReport.passesThreshold] (default 95.0).
 * @param priorityWords optional list of words to boost in ranking (for
 *   example a JLPT core list supplied by the caller). Matching is on the
 *   normalized base word. The engine ships no frequency list of its own:
 *   ranking is always count within the analyzed text plus this optional boost.
 * @param priorityBoost multiplier added to the count of a priority word
 *   (0.5 means score = count * 1.5). Negative values are treated as 0.
 * @param maxSampleChars maximum characters kept in a sample sentence.
 * @param ignoredIsKnown when true (default) [KnowledgeStatus.IGNORED] words
 *   are treated as familiar for coverage and are never recommended for
 *   pre-teaching. When false they count as unknown.
 * @param trackChapters when true, pages linked to a [Chapter] feed the
 *   per-chapter breakdown.
 */
data class ReaderVocabularyConfig(
    val lang: String = "ja",
    val topWords: Int = 20,
    val unknownLimit: Int = 20,
    val minCount: Int = 1,
    val threshold: Double = CoverageThresholds.SUPPORTED,
    val priorityWords: Set<String> = emptySet(),
    val priorityBoost: Double = 0.5,
    val maxSampleChars: Int = 140,
    val ignoredIsKnown: Boolean = true,
    val trackChapters: Boolean = true,
)

/**
 * One aggregated vocabulary entry. [count] is total occurrences, [sharePercent]
 * is the word's share of all content tokens (0..100), [status] is the
 * effective status (status map first, then external statuses, else NEW),
 * [isNew] is true for [KnowledgeStatus.NEW], [isUnknown] is true for words that
 * are not known for comprehension (NEW, LEARNING, REVIEWING, and IGNORED when
 * the config does not treat ignored words as known). [score] is the ranking
 * score: count, multiplied by 1 + priorityBoost when the word is in
 * `priorityWords`. [firstPage] is the zero-based page index of first
 * occurrence, or -1 when no page index was supplied.
 */
data class WordStat(
    val word: String,
    val reading: String = "",
    val count: Int,
    val firstPage: Int = -1,
    val status: KnowledgeStatus = KnowledgeStatus.NEW,
    val isNew: Boolean = status == KnowledgeStatus.NEW,
    val isUnknown: Boolean = status != KnowledgeStatus.KNOWN && status != KnowledgeStatus.IGNORED,
    val sharePercent: Double = 0.0,
    val sampleSentence: String = "",
    val score: Double = 0.0,
)

/** Vocabulary breakdown for one [Chapter]. Coverage is familiar tokens / content tokens. */
data class ChapterVocabulary(
    val index: Int,
    val title: String,
    val startPage: Int,
    val endPage: Int,
    val contentTokens: Int,
    val uniqueWords: Int,
    val unknownUniqueWords: Int,
    val knownTokens: Int,
    val coveragePercent: Double,
)

/**
 * Complete vocabulary report for a book or list of texts.
 *
 * Counts:
 *  - [totalTokens]: every token delivered by the tokenizer, before filtering.
 *  - [contentTokens]: tokens that survived the content filter (content kind,
 *    has a letter; punctuation, numbers, symbols, particles and auxiliaries
 *    excluded).
 *  - [uniqueWords]: distinct normalized base words among content tokens.
 *  - [knownCount], [learningCount], [reviewingCount], [ignoredCount],
 *    [newCount]: unique-word counts by effective status. [familiarCount] is
 *    knownCount plus ignoredCount when ignored words count as known.
 *  - [knownTokens], [learningTokens], [ignoredTokens], [newTokens]: token
 *    counts by effective status. learningTokens includes both LEARNING and
 *    REVIEWING tokens.
 *
 * Coverage:
 *  - [coveragePercent]: familiar tokens / content tokens * 100. This is the
 *    "readable percent" used by the 95% / 98% thresholds.
 *  - [assistedCoveragePercent]: familiar plus learning/reviewing tokens /
 *    content tokens * 100.
 *  - [passesThreshold]: true when contentTokens > 0 and coveragePercent is at
 *    least [threshold]. [comfortable] is coveragePercent >= 98.
 *
 * [estimatedJlptLevel] is a rough heuristic for Japanese only, derived from
 * kanji density in the analyzed tokens. It is not a JLPT placement and must
 * be shown with [levelEstimateLabel].
 */
data class BookVocabularyReport(
    val bookId: String = "",
    val title: String = "",
    val lang: String = "ja",
    val pagesScanned: Int = 0,
    val pagesAnalyzed: Int = 0,
    val totalTokens: Int = 0,
    val contentTokens: Int = 0,
    val totalCharacters: Int = 0,
    val uniqueWords: Int = 0,
    val knownCount: Int = 0,
    val learningCount: Int = 0,
    val reviewingCount: Int = 0,
    val ignoredCount: Int = 0,
    val newCount: Int = 0,
    val familiarCount: Int = 0,
    val knownTokens: Int = 0,
    val learningTokens: Int = 0,
    val ignoredTokens: Int = 0,
    val newTokens: Int = 0,
    val coveragePercent: Double = 0.0,
    val assistedCoveragePercent: Double = 0.0,
    val threshold: Double = CoverageThresholds.SUPPORTED,
    val passesThreshold: Boolean = false,
    val comfortable: Boolean = false,
    val estimatedJlptLevel: String? = null,
    val levelEstimateLabel: String = "",
    val estimatedReadingMinutes: Int = 0,
    val frequentWords: List<WordStat> = emptyList(),
    val unknownWords: List<WordStat> = emptyList(),
    val chapters: List<ChapterVocabulary> = emptyList(),
) {
    /** True when no content tokens were found (empty, whitespace, images or punctuation only). */
    val empty: Boolean get() = contentTokens == 0

    /** Alias for [coveragePercent], the percent of tokens the learner already knows. */
    val readablePercent: Double get() = coveragePercent
}

/** One token's aggregated stats inside a single page (used by [VocabularyPageCache]). */
data class TokenSummary(
    val word: String,
    val reading: String = "",
    val count: Int,
    val firstOffset: Int = -1,
    val surface: String = "",
    val sampleSentence: String = "",
)

/** Aggregated per-page token counts; safe to cache without holding every token. */
data class PageTokenSummary(
    val pageIndex: Int,
    val totalTokens: Int,
    val contentTokens: Int,
    val characterCount: Int,
    val kanjiChars: Int,
    val kanaChars: Int,
    val latinChars: Int,
    val entries: List<TokenSummary>,
)

/**
 * Bounded, thread-safe page cache for [ReaderVocabularyAnalyzer]. Stores one
 * deduplicated [PageTokenSummary] per page keyed by page index and validated
 * by text length and hash, so a second analysis pass (for example after the
 * learner grades a word) skips tokenization for unchanged pages. Disabled by
 * default; pass the same instance to consecutive analyzer calls to opt in.
 */
class VocabularyPageCache(private val maxPages: Int = 2048) {

    private data class Entry(val signature: Long, val length: Int, val summary: PageTokenSummary)

    private val entries = LinkedHashMap<Int, Entry>(64, 0.75f, true)

    @Synchronized
    fun get(pageIndex: Int, text: String): PageTokenSummary? {
        val entry = entries[pageIndex] ?: return null
        if (entry.length != text.length || entry.signature != signature(text)) {
            entries.remove(pageIndex)
            return null
        }
        return entry.summary.copy(pageIndex = pageIndex)
    }

    @Synchronized
    fun put(pageIndex: Int, text: String, summary: PageTokenSummary) {
        entries[pageIndex] = Entry(signature(text), text.length, summary.copy(pageIndex = pageIndex))
        val cap = maxPages.coerceAtLeast(1)
        while (entries.size > cap) {
            val oldest = entries.keys.firstOrNull() ?: break
            entries.remove(oldest)
        }
    }

    @Synchronized
    fun clear() = entries.clear()

    @Synchronized
    fun size(): Int = entries.size

    private fun signature(text: String): Long {
        var h = 1125899906842597L
        for (ch in text) h = 31L * h + ch.code
        return h
    }
}

/**
 * Aggregates token stats page by page. Holds only per-word and per-chapter
 * counts, never every token, so large books stream in O(unique words) memory.
 * Feed it with [addPage] when tokens are already available or [addSummary]
 * for cached pages, then call [toReport].
 */
class VocabularyAccumulator(private val config: ReaderVocabularyConfig = ReaderVocabularyConfig()) {

    private class WordAcc(
        val word: String,
        val firstPage: Int,
        val firstOrder: Int,
        var reading: String,
        var count: Int,
        var sample: String,
    )

    private class ChapterAcc(
        val index: Int,
        val title: String,
        val startPage: Int,
        val endPage: Int,
    ) {
        var contentTokens: Int = 0
        val wordCounts: LinkedHashMap<String, Int> = LinkedHashMap()
    }

    private val words = LinkedHashMap<String, WordAcc>()
    private val chapterAccs = LinkedHashMap<Int, ChapterAcc>()
    private var orderCounter = 0
    private var pagesScanned = 0
    private var pagesAnalyzed = 0
    private var totalTokens = 0
    private var contentTokens = 0
    private var totalCharacters = 0
    private var kanjiChars = 0
    private var kanaChars = 0
    private var latinChars = 0

    /** Number of pages passed to the accumulator (including image or blank pages). */
    val scannedPages: Int get() = pagesScanned

    /** Number of pages that contained at least one content token. */
    val analyzedPages: Int get() = pagesAnalyzed

    /** Running content-token count, useful for progress callbacks. */
    val contentTokenCount: Int get() = contentTokens

    /** Running unique-word count, useful for progress callbacks. */
    val uniqueWordCount: Int get() = words.size

    /** Counts a page with no tokens (image page or blank page) for progress totals. */
    fun notePageScanned() {
        pagesScanned++
    }

    /**
     * Tokenizes nothing itself: [tokens] must already be tokenized for [text].
     * Filters content tokens, updates counts and attributes the page to
     * [chapter] when supplied and chapter tracking is enabled.
     */
    fun addPage(pageIndex: Int, text: String, tokens: List<AnalysisToken>, chapter: Chapter? = null) {
        addSummary(summarizePage(pageIndex, text, tokens, config), chapter)
    }

    /** Merges a previously built [PageTokenSummary] (for example from [VocabularyPageCache]). */
    fun addSummary(summary: PageTokenSummary, chapter: Chapter? = null) {
        pagesScanned++
        totalTokens += summary.totalTokens
        contentTokens += summary.contentTokens
        if (summary.contentTokens > 0) pagesAnalyzed++
        totalCharacters += summary.characterCount
        kanjiChars += summary.kanjiChars
        kanaChars += summary.kanaChars
        latinChars += summary.latinChars

        for (entry in summary.entries) {
            val existing = words[entry.word]
            if (existing == null) {
                words[entry.word] = WordAcc(
                    word = entry.word,
                    firstPage = summary.pageIndex,
                    firstOrder = orderCounter++,
                    reading = entry.reading,
                    count = entry.count,
                    sample = entry.sampleSentence,
                )
            } else {
                existing.count += entry.count
                if (existing.reading.isEmpty() && entry.reading.isNotEmpty()) existing.reading = entry.reading
                if (existing.sample.isEmpty() && entry.sampleSentence.isNotEmpty()) existing.sample = entry.sampleSentence
            }
        }

        if (config.trackChapters && chapter != null && summary.contentTokens > 0) {
            val acc = chapterAccs.getOrPut(chapter.index) {
                ChapterAcc(chapter.index, chapter.title, chapter.startPage, chapter.endPage)
            }
            acc.contentTokens += summary.contentTokens
            for (entry in summary.entries) {
                acc.wordCounts[entry.word] = (acc.wordCounts[entry.word] ?: 0) + entry.count
            }
        }
    }

    /** Builds the immutable report. [statuses] wins over [externalStatuses]; both are normalized. */
    fun toReport(
        statuses: Map<String, KnowledgeStatus> = emptyMap(),
        externalStatuses: Map<String, KnowledgeStatus> = emptyMap(),
        bookId: String = "",
        title: String = "",
    ): BookVocabularyReport {
        val statusMap = normalizeStatusMap(statuses)
        val externalMap = normalizeStatusMap(externalStatuses)
        val priority = config.priorityWords.map { AnalysisText.normalizeWord(it) }.filter { it.isNotEmpty() }.toSet()
        val boost = if (priority.isEmpty()) 0.0 else config.priorityBoost.coerceAtLeast(0.0)

        var knownCount = 0
        var learningCount = 0
        var reviewingCount = 0
        var ignoredCount = 0
        var newCount = 0
        var knownTokens = 0
        var learningTokens = 0
        var ignoredTokens = 0
        var newTokens = 0

        class Ranked(val stat: WordStat, val rankScore: Double, val firstOrder: Int)

        val ranked = ArrayList<Ranked>(words.size)
        for (acc in words.values) {
            val status = effectiveStatus(acc.word, statusMap, externalMap)
            when (status) {
                KnowledgeStatus.KNOWN -> {
                    knownCount++
                    knownTokens += acc.count
                }
                KnowledgeStatus.IGNORED -> {
                    ignoredCount++
                    ignoredTokens += acc.count
                }
                KnowledgeStatus.LEARNING -> {
                    learningCount++
                    learningTokens += acc.count
                }
                KnowledgeStatus.REVIEWING -> {
                    reviewingCount++
                    learningTokens += acc.count
                }
                KnowledgeStatus.NEW -> {
                    newCount++
                    newTokens += acc.count
                }
            }
            val known = isKnownForComprehension(status, config.ignoredIsKnown)
            val rankScore = if (acc.word in priority) acc.count * (1.0 + boost) else acc.count.toDouble()
            val sharePercent = if (contentTokens > 0) acc.count * 100.0 / contentTokens else 0.0
            val stat = WordStat(
                word = acc.word,
                reading = acc.reading,
                count = acc.count,
                firstPage = acc.firstPage,
                status = status,
                isNew = status == KnowledgeStatus.NEW,
                isUnknown = !known,
                sharePercent = sharePercent,
                sampleSentence = acc.sample,
                score = AnalysisText.round2(rankScore),
            )
            ranked.add(Ranked(stat, rankScore, acc.firstOrder))
        }

        ranked.sortWith(
            compareByDescending<Ranked> { it.rankScore }
                .thenByDescending { it.stat.count }
                .thenBy { it.stat.firstPage }
                .thenBy { it.firstOrder }
                .thenBy { it.stat.word }
        )

        val frequent = ranked.asSequence()
            .map { it.stat }
            .filter { it.count >= config.minCount }
            .take(config.topWords.coerceAtLeast(0))
            .toList()
        val unknown = ranked.asSequence()
            .map { it.stat }
            .filter { it.isUnknown && it.count >= config.minCount }
            .take(config.unknownLimit.coerceAtLeast(0))
            .toList()

        val familiarTokens = knownTokens + (if (config.ignoredIsKnown) ignoredTokens else 0)
        val coveragePercent = if (contentTokens > 0) familiarTokens * 100.0 / contentTokens else 0.0
        val assistedCoveragePercent = if (contentTokens > 0) {
            (familiarTokens + learningTokens) * 100.0 / contentTokens
        } else {
            0.0
        }
        val passes = contentTokens > 0 && coveragePercent >= config.threshold - EPSILON
        val comfortable = contentTokens > 0 && coveragePercent >= CoverageThresholds.COMFORTABLE - EPSILON

        val level = estimateJlptLevel(config.lang, kanjiChars, kanaChars, latinChars, contentTokens)
        val levelLabel = when {
            contentTokens == 0 -> "No readable text to estimate"
            !AnalysisLang.isJapanese(config.lang) -> "JLPT estimate applies to Japanese text only"
            else -> "Rough JLPT estimate: ${level ?: "unknown"} (heuristic from kanji density, not a placement test)"
        }

        val chapterReports = chapterAccs.values
            .sortedBy { it.index }
            .map { ch ->
                var chKnownTokens = 0
                var chUnknownUnique = 0
                for ((word, count) in ch.wordCounts) {
                    val status = effectiveStatus(word, statusMap, externalMap)
                    if (isKnownForComprehension(status, config.ignoredIsKnown)) {
                        chKnownTokens += count
                    } else {
                        chUnknownUnique++
                    }
                }
                val chCoverage = if (ch.contentTokens > 0) chKnownTokens * 100.0 / ch.contentTokens else 0.0
                ChapterVocabulary(
                    index = ch.index,
                    title = ch.title,
                    startPage = ch.startPage,
                    endPage = ch.endPage,
                    contentTokens = ch.contentTokens,
                    uniqueWords = ch.wordCounts.size,
                    unknownUniqueWords = chUnknownUnique,
                    knownTokens = chKnownTokens,
                    coveragePercent = chCoverage,
                )
            }

        return BookVocabularyReport(
            bookId = bookId,
            title = title,
            lang = config.lang,
            pagesScanned = pagesScanned,
            pagesAnalyzed = pagesAnalyzed,
            totalTokens = totalTokens,
            contentTokens = contentTokens,
            totalCharacters = totalCharacters,
            uniqueWords = words.size,
            knownCount = knownCount,
            learningCount = learningCount,
            reviewingCount = reviewingCount,
            ignoredCount = ignoredCount,
            newCount = newCount,
            familiarCount = knownCount + (if (config.ignoredIsKnown) ignoredCount else 0),
            knownTokens = knownTokens,
            learningTokens = learningTokens,
            ignoredTokens = ignoredTokens,
            newTokens = newTokens,
            coveragePercent = coveragePercent,
            assistedCoveragePercent = assistedCoveragePercent,
            threshold = config.threshold,
            passesThreshold = passes,
            comfortable = comfortable,
            estimatedJlptLevel = level,
            levelEstimateLabel = levelLabel,
            estimatedReadingMinutes = if (contentTokens == 0) 0 else readingMinutesFor(totalCharacters, config.lang),
            frequentWords = frequent,
            unknownWords = unknown,
            chapters = chapterReports,
        )
    }

    private companion object {
        const val EPSILON = 1e-9
    }
}

/**
 * Pure pre-reading vocabulary engine. Android-free except for the optional
 * [analyzeWithStore] convenience that reads [WordKnowledgeStore] statuses and
 * adapts the app's [SourceLanguageEngines] tokenizer.
 *
 * Rules:
 *  - Content tokens are tokens with [TokenKind.CONTENT] whose normalized base
 *    contains at least one letter. Conjugated forms collapse to their base
 *    form ([AnalysisToken.base]).
 *  - Effective status resolves the supplied status map first, then external
 *    statuses, else [KnowledgeStatus.NEW].
 *  - Deterministic ranking: score descending, count descending, first page
 *    ascending, first-seen order ascending, word ascending (code point order).
 *  - Cancellation is cooperative: [isCancelled] is checked before every page
 *    and after tokenization, and the coroutine context is checked for
 *    cancellation. Cancellation throws [AnalysisCancelledException].
 */
object ReaderVocabularyAnalyzer {

    /**
     * Streams [doc] page by page. Image pages and blank text pages advance
     * progress and page counters but contribute no tokens. The caller owns
     * the document and is responsible for closing it.
     */
    suspend fun analyze(
        doc: BookDocument,
        tokenizer: AnalysisTokenizer,
        statuses: Map<String, KnowledgeStatus> = emptyMap(),
        externalStatuses: Map<String, KnowledgeStatus> = emptyMap(),
        config: ReaderVocabularyConfig = ReaderVocabularyConfig(lang = languageFor(doc.meta)),
        onProgress: ((AnalysisProgress) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
        pageCache: VocabularyPageCache? = null,
    ): BookVocabularyReport {
        val accumulator = VocabularyAccumulator(config)
        val total = doc.pageCount.coerceAtLeast(0)
        onProgress?.invoke(AnalysisProgress(AnalysisPhase.STARTING, 0, total))
        for (index in 0 until total) {
            checkCancelled(isCancelled)
            val page = doc.page(index)
            if (page is BookPage.Text && page.text.isNotEmpty()) {
                val text = page.text
                if (text.isNotBlank()) {
                    val chapter = chapterFor(doc.chapters, index)
                    val summary = pageCache?.get(index, text)
                        ?: summarizePage(index, text, tokenizer.tokenize(text), config).also { built ->
                            pageCache?.put(index, text, built)
                        }
                    checkCancelled(isCancelled)
                    accumulator.addSummary(summary, chapter)
                } else {
                    accumulator.notePageScanned()
                }
            } else {
                accumulator.notePageScanned()
            }
            onProgress?.invoke(
                AnalysisProgress(
                    phase = AnalysisPhase.PAGE,
                    pagesDone = index + 1,
                    pagesTotal = total,
                    contentTokens = accumulator.contentTokenCount,
                    uniqueWords = accumulator.uniqueWordCount,
                    currentPageIndex = index,
                )
            )
        }
        checkCancelled(isCancelled)
        val report = accumulator.toReport(
            statuses = statuses,
            externalStatuses = externalStatuses,
            bookId = doc.meta.id,
            title = doc.meta.title,
        )
        onProgress?.invoke(
            AnalysisProgress(
                phase = AnalysisPhase.COMPLETE,
                pagesDone = total,
                pagesTotal = total,
                contentTokens = report.contentTokens,
                uniqueWords = report.uniqueWords,
            )
        )
        return report
    }

    /**
     * Analyzes a list of page texts in order. Each list index is the
     * zero-based page index used for `firstPage`. [chapters] are matched by
     * page index exactly as in [analyze].
     */
    suspend fun analyzeTexts(
        texts: List<String>,
        tokenizer: AnalysisTokenizer,
        statuses: Map<String, KnowledgeStatus> = emptyMap(),
        externalStatuses: Map<String, KnowledgeStatus> = emptyMap(),
        config: ReaderVocabularyConfig = ReaderVocabularyConfig(),
        chapters: List<Chapter> = emptyList(),
        bookId: String = "",
        title: String = "",
        onProgress: ((AnalysisProgress) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
        pageCache: VocabularyPageCache? = null,
    ): BookVocabularyReport {
        val accumulator = VocabularyAccumulator(config)
        val total = texts.size
        onProgress?.invoke(AnalysisProgress(AnalysisPhase.STARTING, 0, total))
        for (index in texts.indices) {
            checkCancelled(isCancelled)
            val text = texts[index]
            if (text.isNotBlank()) {
                val chapter = chapterFor(chapters, index)
                val summary = pageCache?.get(index, text)
                    ?: summarizePage(index, text, tokenizer.tokenize(text), config).also { built ->
                        pageCache?.put(index, text, built)
                    }
                checkCancelled(isCancelled)
                accumulator.addSummary(summary, chapter)
            } else {
                accumulator.notePageScanned()
            }
            onProgress?.invoke(
                AnalysisProgress(
                    phase = AnalysisPhase.PAGE,
                    pagesDone = index + 1,
                    pagesTotal = total,
                    contentTokens = accumulator.contentTokenCount,
                    uniqueWords = accumulator.uniqueWordCount,
                    currentPageIndex = index,
                )
            )
        }
        checkCancelled(isCancelled)
        val report = accumulator.toReport(
            statuses = statuses,
            externalStatuses = externalStatuses,
            bookId = bookId,
            title = title,
        )
        onProgress?.invoke(
            AnalysisProgress(
                phase = AnalysisPhase.COMPLETE,
                pagesDone = total,
                pagesTotal = total,
                contentTokens = report.contentTokens,
                uniqueWords = report.uniqueWords,
            )
        )
        return report
    }

    /** Convenience wrapper for one page / one snippet; page index is 0. */
    suspend fun analyzeText(
        text: String,
        tokenizer: AnalysisTokenizer,
        statuses: Map<String, KnowledgeStatus> = emptyMap(),
        externalStatuses: Map<String, KnowledgeStatus> = emptyMap(),
        config: ReaderVocabularyConfig = ReaderVocabularyConfig(),
        onProgress: ((AnalysisProgress) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
        pageCache: VocabularyPageCache? = null,
    ): BookVocabularyReport = analyzeTexts(
        texts = listOf(text),
        tokenizer = tokenizer,
        statuses = statuses,
        externalStatuses = externalStatuses,
        config = config,
        onProgress = onProgress,
        isCancelled = isCancelled,
        pageCache = pageCache,
    )

    /**
     * Real-app convenience: reads local word states for [langId] and uses the
     * app's tokenizer for that language. Call from a background dispatcher
     * after the language pack is installed and warmed; otherwise the engine
     * returns no tokens and the report comes back empty.
     */
    suspend fun analyzeWithStore(
        ctx: Context,
        doc: BookDocument,
        langId: SourceLangId = SourceLangId.JA,
        config: ReaderVocabularyConfig = ReaderVocabularyConfig(lang = langId.code),
        onProgress: ((AnalysisProgress) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
        pageCache: VocabularyPageCache? = null,
    ): BookVocabularyReport {
        val statuses = WordKnowledgeStore.statusMap(ctx, langId.code)
        val tokenizer = AnalysisTokenizer.fromEngine(SourceLanguageEngines.get(ctx, langId))
        return analyze(
            doc = doc,
            tokenizer = tokenizer,
            statuses = statuses,
            config = config,
            onProgress = onProgress,
            isCancelled = isCancelled,
            pageCache = pageCache,
        )
    }

    /** Default language for a book: its metadata language, else "ja". */
    fun languageFor(meta: BookMeta): String {
        val raw = meta.language?.trim().orEmpty()
        return if (raw.isEmpty()) "ja" else AnalysisLang.base(raw)
    }
}

private suspend fun checkCancelled(isCancelled: () -> Boolean) {
    if (isCancelled()) throw AnalysisCancelledException()
    currentCoroutineContext().ensureActive()
}

private fun chapterFor(chapters: List<Chapter>, pageIndex: Int): Chapter? =
    chapters.firstOrNull { pageIndex >= it.startPage && pageIndex <= it.endPage }

/**
 * Heuristic Japanese level estimate from the share of kanji among letters in
 * content tokens. Approximate, monotonic and intentionally simple:
 * under 15% kanji -> N5, under 24% -> N4, under 33% -> N3, under 42% -> N2,
 * otherwise N1. Returns null for empty text or non-Japanese languages.
 */
internal fun estimateJlptLevel(
    lang: String,
    kanjiChars: Int,
    kanaChars: Int,
    latinChars: Int,
    contentTokens: Int,
): String? {
    if (contentTokens <= 0 || !AnalysisLang.isJapanese(lang)) return null
    val total = kanjiChars + kanaChars + latinChars
    if (total <= 0) return null
    val ratio = kanjiChars.toDouble() / total.toDouble()
    return when {
        ratio < 0.15 -> "N5"
        ratio < 0.24 -> "N4"
        ratio < 0.33 -> "N3"
        ratio < 0.42 -> "N2"
        else -> "N1"
    }
}

/**
 * Filters and aggregates one page of tokens into a [PageTokenSummary].
 * Punctuation, numbers, symbols, particles and auxiliaries are excluded.
 * Each surviving word keeps its reading, occurrence count, first offset and
 * the first sentence containing it (capped at [ReaderVocabularyConfig.maxSampleChars]).
 */
internal fun summarizePage(
    pageIndex: Int,
    text: String,
    tokens: List<AnalysisToken>,
    config: ReaderVocabularyConfig,
): PageTokenSummary {
    class Temp(
        val word: String,
        var reading: String,
        var count: Int,
        var firstOffset: Int,
        var surface: String,
    )

    val temp = LinkedHashMap<String, Temp>()
    var kanjiChars = 0
    var kanaChars = 0
    var latinChars = 0
    var kept = 0

    for (token in tokens) {
        val word = contentTokenBase(token) ?: continue
        kept++
        val reading = AnalysisText.normalizeReading(token.reading)
        val surface = token.surface.ifBlank { word }
        val offset = if (token.start >= 0 && token.start < text.length) token.start else text.indexOf(surface)
        val existing = temp[word]
        if (existing == null) {
            temp[word] = Temp(word, reading, 1, offset, surface)
        } else {
            existing.count++
            if (existing.reading.isEmpty() && reading.isNotEmpty()) existing.reading = reading
        }
        var i = 0
        while (i < surface.length) {
            val cp = surface.codePointAt(i)
            when {
                AnalysisText.isKanji(cp) -> kanjiChars++
                AnalysisText.isKana(cp) -> kanaChars++
                cp in 'A'.code..'Z'.code || cp in 'a'.code..'z'.code -> latinChars++
            }
            i += Character.charCount(cp)
        }
    }

    val pieces = if (text.isBlank()) emptyList() else SentenceSplitter.split(text)
    val entries = ArrayList<TokenSummary>(temp.size)
    for (t in temp.values) {
        entries.add(
            TokenSummary(
                word = t.word,
                reading = t.reading,
                count = t.count,
                firstOffset = t.firstOffset,
                surface = t.surface,
                sampleSentence = sampleSentenceFor(text, pieces, t.firstOffset, t.surface, t.word, config.maxSampleChars),
            )
        )
    }
    return PageTokenSummary(
        pageIndex = pageIndex,
        totalTokens = tokens.size,
        contentTokens = kept,
        characterCount = text.codePointCount(0, text.length),
        kanjiChars = kanjiChars,
        kanaChars = kanaChars,
        latinChars = latinChars,
        entries = entries,
    )
}

private fun sampleSentenceFor(
    text: String,
    pieces: List<SentenceSplitter.Piece>,
    offset: Int,
    surface: String,
    word: String,
    maxChars: Int,
): String {
    if (pieces.isEmpty() || maxChars <= 0) return ""
    var chosen: SentenceSplitter.Piece? = null
    if (offset >= 0) {
        chosen = pieces.firstOrNull { offset >= it.start && offset < it.end }
    }
    if (chosen == null) {
        for (needle in listOf(surface, word)) {
            if (needle.isEmpty()) continue
            val found = text.indexOf(needle)
            if (found >= 0) {
                chosen = pieces.firstOrNull { found >= it.start && found < it.end }
                if (chosen != null) break
            }
        }
    }
    if (chosen == null) {
        chosen = pieces.firstOrNull { piece -> piece.text.contains(word) || (surface.isNotEmpty() && piece.text.contains(surface)) }
            ?: pieces.first()
    }
    val raw = (chosen ?: pieces.first()).text
    if (raw.length <= maxChars) return raw
    var cut = maxChars.coerceAtLeast(0)
    if (cut > 0 && Character.isHighSurrogate(raw[cut - 1])) cut--
    return raw.substring(0, cut).trimEnd()
}
