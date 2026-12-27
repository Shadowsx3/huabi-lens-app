package com.huabi.lens.reader.analysis

import android.content.Context
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.WordKnowledgeStore

/** Three comprehension bands derived from familiar-word coverage. */
enum class ComprehensionBand(val label: String) {
    /** 98% or more familiar words: independent reading. */
    INDEPENDENT("Independent"),
    /** 95% up to 98%: supported reading with occasional lookups. */
    SUPPORTED("Supported"),
    /** Under 95%: challenging, pre-teach or choose easier material. */
    CHALLENGING("Challenging"),
}

/** Comprehension estimate for a book. Thresholds are 95% and 98% familiar words. */
data class ComprehensionEstimate(
    val band: ComprehensionBand,
    val coveragePercent: Double,
    val label: String,
    val detail: String,
    val passes95: Boolean,
    val passes98: Boolean,
)

/** High-level reading readiness shown on the book card / insights sheet. */
enum class ReadingReadiness(val label: String) {
    READY("Ready"),
    SUPPORTED("Supported"),
    CHALLENGING("Challenging"),
    EMPTY("No readable text"),
}

/** Estimated reading time from character count and a per-language learner pace. */
data class ReadingTimeEstimate(
    val totalCharacters: Int,
    val lang: String,
    val minutes: Int,
    val label: String,
)

/**
 * One word in the pre-teaching list. [sampleSentence] is the first sentence
 * containing the word in the book; [iPlusOneSentences] are i+1 candidate
 * sentences whose unknown word is this word (highest score first, at most
 * [BookPrepPlan.MAX_SAMPLES_PER_WORD]). [firstPage] is zero-based, or -1.
 */
data class PreTeachItem(
    val word: String,
    val reading: String = "",
    val count: Int = 0,
    val sharePercent: Double = 0.0,
    val firstPage: Int = -1,
    val status: KnowledgeStatus = KnowledgeStatus.NEW,
    val score: Double = 0.0,
    val sampleSentence: String = "",
    val iPlusOneSentences: List<String> = emptyList(),
) {
    val isNew: Boolean get() = status == KnowledgeStatus.NEW

    /** i+1 sentences first, then the book sample, without duplicates or blank lines. */
    fun sampleSentences(): List<String> {
        val out = ArrayList<String>()
        for (sentence in iPlusOneSentences) {
            val clean = sentence.trim()
            if (clean.isNotEmpty() && clean !in out) out.add(clean)
        }
        val fallback = sampleSentence.trim()
        if (fallback.isNotEmpty() && fallback !in out) out.add(fallback)
        return out
    }
}

/**
 * Pre-reading plan: top unknown words to pre-teach, their sample i+1
 * sentences, readiness/comprehension estimates and reading time.
 *
 * Side effects are limited to [markLearning], which writes LEARNING status
 * through [WordKnowledgeStore]. Everything else is immutable data.
 */
data class BookPrepPlan(
    val report: BookVocabularyReport,
    val comprehension: ComprehensionEstimate,
    val readiness: ReadingReadiness,
    val readinessLabel: String,
    val readingTime: ReadingTimeEstimate,
    val preTeach: List<PreTeachItem> = emptyList(),
    val threshold: Double = CoverageThresholds.SUPPORTED,
) {

    /** Alias for [comprehension], for callers that name the concept explicitly. */
    val comprehensionEstimate: ComprehensionEstimate get() = comprehension

    /** Alias for [readinessLabel]. */
    val readingReadinessLabel: String get() = readinessLabel

    /**
     * Marks every pre-teach word that is still [KnowledgeStatus.NEW] as
     * [KnowledgeStatus.LEARNING] in the local [WordKnowledgeStore] for [lang],
     * storing the reading when known. Words that already have progress
     * ([KnowledgeStatus.LEARNING], [KnowledgeStatus.REVIEWING],
     * [KnowledgeStatus.KNOWN] or [KnowledgeStatus.IGNORED]) are left untouched,
     * so calling this again is idempotent. Returns how many words changed from
     * NEW to LEARNING.
     */
    fun markLearning(
        ctx: Context,
        lang: String = report.lang,
        atMs: Long = System.currentTimeMillis(),
    ): Int {
        var marked = 0
        for (item in preTeach) {
            val word = AnalysisText.normalizeWord(item.word)
            if (word.isEmpty()) continue
            val current = WordKnowledgeStore.status(ctx, lang, word)
            if (current != KnowledgeStatus.NEW) continue
            val result = WordKnowledgeStore.setStatus(
                ctx = ctx,
                lang = lang,
                word = word,
                status = KnowledgeStatus.LEARNING,
                reading = if (item.reading.isEmpty()) null else item.reading,
                atMs = atMs,
            )
            if (result == KnowledgeStatus.LEARNING) marked++
        }
        return marked
    }

    /**
     * Sluka-compatible word map for the pre-teach words: word -> Sluka status.
     * Defaults to 1 (LEARNING), the same code as
     * `KnowledgeStatus.LEARNING.slukaStatus`. The caller hands each pair to
     * `SlukaStore.markStatus` only when Sluka is connected.
     */
    fun toSlukaWordMap(status: Int = KnowledgeStatus.LEARNING.slukaStatus): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        for (item in preTeach) {
            val word = AnalysisText.normalizeWord(item.word)
            if (word.isNotEmpty()) out[word] = status
        }
        return out
    }

    /**
     * Tab-separated export with columns
     * `word, reading, count, share_percent, first_page, status, sample_sentence`.
     * `first_page` is 1-based for humans (blank when unknown). Tabs and line
     * breaks inside fields become spaces. Rows are in plan order; output ends
     * with a newline when non-empty.
     */
    fun toTsv(includeHeader: Boolean = true): String {
        val sb = StringBuilder()
        if (includeHeader) {
            sb.append("word\treading\tcount\tshare_percent\tfirst_page\tstatus\tsample_sentence\n")
        }
        for (item in preTeach) {
            val firstPage = if (item.firstPage >= 0) (item.firstPage + 1).toString() else ""
            val sample = item.sampleSentences().firstOrNull().orEmpty()
            sb.append(tsvField(item.word)).append('\t')
            sb.append(tsvField(item.reading)).append('\t')
            sb.append(item.count).append('\t')
            sb.append(AnalysisText.format2(item.sharePercent)).append('\t')
            sb.append(firstPage).append('\t')
            sb.append(item.status.name).append('\t')
            sb.append(tsvField(sample)).append('\n')
        }
        return sb.toString()
    }

    /** Plain-text summary via [ReadingInsightsFormatter]. */
    fun toText(maxWords: Int = Int.MAX_VALUE): String =
        ReadingInsightsFormatter.text(report = report, plan = this, candidates = emptyList(), maxWords = maxWords)

    /** Markdown summary via [ReadingInsightsFormatter]. */
    fun toMarkdown(maxWords: Int = Int.MAX_VALUE): String =
        ReadingInsightsFormatter.markdown(report = report, plan = this, candidates = emptyList(), maxWords = maxWords)

    private fun tsvField(raw: String): String =
        raw.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()

    companion object {

        const val DEFAULT_PRE_TEACH = 10
        const val MAX_SAMPLES_PER_WORD = 3
        private const val EPSILON = 1e-9

        /**
         * Estimated reading time for [totalCharacters] at a learner pace of
         * 300 characters/min (Japanese, Korean), 240 (Chinese) or 200 (other).
         * Rounded up to whole minutes; 0 characters gives 0 minutes.
         */
        fun estimateReadingTime(totalCharacters: Int, lang: String = "ja"): ReadingTimeEstimate {
            val chars = totalCharacters.coerceAtLeast(0)
            val minutes = readingMinutesFor(chars, lang)
            val rate = readingRatePerMinute(lang)
            val rateText = if (rate == rate.toInt().toDouble()) rate.toInt().toString() else AnalysisText.format1(rate)
            val label = if (minutes <= 0) {
                "0 min"
            } else {
                "About $minutes min ($chars characters at $rateText characters/min)"
            }
            return ReadingTimeEstimate(totalCharacters = chars, lang = lang, minutes = minutes, label = label)
        }

        /** Comprehension band and wording for a coverage percent and token count. */
        fun comprehensionFor(coveragePercent: Double, contentTokens: Int = 1): ComprehensionEstimate {
            if (contentTokens <= 0) {
                return ComprehensionEstimate(
                    band = ComprehensionBand.CHALLENGING,
                    coveragePercent = 0.0,
                    label = "No readable text",
                    detail = "There are no content words to estimate comprehension from.",
                    passes95 = false,
                    passes98 = false,
                )
            }
            val passes95 = coveragePercent >= CoverageThresholds.SUPPORTED - EPSILON
            val passes98 = coveragePercent >= CoverageThresholds.COMFORTABLE - EPSILON
            val pct = AnalysisText.format1(coveragePercent)
            return when {
                passes98 -> ComprehensionEstimate(
                    band = ComprehensionBand.INDEPENDENT,
                    coveragePercent = coveragePercent,
                    label = "Independent (98%+ coverage)",
                    detail = "About $pct% familiar words: comfortable independent reading; lookups are rarely needed.",
                    passes95 = true,
                    passes98 = true,
                )
                passes95 -> ComprehensionEstimate(
                    band = ComprehensionBand.SUPPORTED,
                    coveragePercent = coveragePercent,
                    label = "Supported (95% to 98% coverage)",
                    detail = "About $pct% familiar words: readable with occasional lookups; pre-teach top unknown words.",
                    passes95 = true,
                    passes98 = false,
                )
                else -> ComprehensionEstimate(
                    band = ComprehensionBand.CHALLENGING,
                    coveragePercent = coveragePercent,
                    label = "Challenging (under 95% coverage)",
                    detail = "About $pct% familiar words: frequent lookups likely; pre-teach key words or pick an easier text.",
                    passes95 = false,
                    passes98 = false,
                )
            }
        }

        /** Readiness band for a coverage percent and content-token count. */
        fun readinessFor(coveragePercent: Double, contentTokens: Int): ReadingReadiness = when {
            contentTokens <= 0 -> ReadingReadiness.EMPTY
            coveragePercent >= CoverageThresholds.COMFORTABLE - EPSILON -> ReadingReadiness.READY
            coveragePercent >= CoverageThresholds.SUPPORTED - EPSILON -> ReadingReadiness.SUPPORTED
            else -> ReadingReadiness.CHALLENGING
        }

        /** Human-readable readiness label for a coverage percent and content-token count. */
        fun readinessLabelFor(coveragePercent: Double, contentTokens: Int): String =
            when (readinessFor(coveragePercent, contentTokens)) {
                ReadingReadiness.READY -> "Ready to read: 98%+ of words are familiar"
                ReadingReadiness.SUPPORTED -> "Readable with support: 95%+ of words are familiar"
                ReadingReadiness.CHALLENGING -> "Challenging: under 95% of words are familiar; consider pre-teaching"
                ReadingReadiness.EMPTY -> "No readable text found"
            }

        /**
         * Builds a plan from a [BookVocabularyReport] and optional i+1
         * candidates (for example from [IPlusOneFinder.forBook]). Takes the
         * top [topN] unknown words from the report; each gets up to
         * [MAX_SAMPLES_PER_WORD] candidate sentences that contain it as the
         * unknown target, plus the report's sample sentence.
         */
        fun build(
            report: BookVocabularyReport,
            candidates: List<IPlusOneCandidate> = emptyList(),
            topN: Int = DEFAULT_PRE_TEACH,
        ): BookPrepPlan {
            val pool = if (report.unknownWords.isNotEmpty()) {
                report.unknownWords
            } else {
                report.frequentWords.filter { it.isUnknown }
            }
            val words = pool.filterNot { isFunctionWord(it.word) }.take(topN.coerceAtLeast(0))
            val items = words.map { stat ->
                val sentences = candidates.asSequence()
                    .filter { stat.word in it.unknownWords }
                    .sortedWith(
                        compareByDescending<IPlusOneCandidate> { it.score }.thenBy { it.sentence }
                    )
                    .map { it.sentence }
                    .distinct()
                    .take(MAX_SAMPLES_PER_WORD)
                    .toList()
                PreTeachItem(
                    word = stat.word,
                    reading = stat.reading,
                    count = stat.count,
                    sharePercent = stat.sharePercent,
                    firstPage = stat.firstPage,
                    status = stat.status,
                    score = stat.score,
                    sampleSentence = stat.sampleSentence,
                    iPlusOneSentences = sentences,
                )
            }
            return BookPrepPlan(
                report = report,
                preTeach = items,
                comprehension = comprehensionFor(report.coveragePercent, report.contentTokens),
                readiness = readinessFor(report.coveragePercent, report.contentTokens),
                readinessLabel = readinessLabelFor(report.coveragePercent, report.contentTokens),
                readingTime = estimateReadingTime(report.totalCharacters, report.lang),
                threshold = report.threshold,
            )
        }
    }
}


/**
 * Japanese function words / grammaticalized phrases that a tokenizer can
 * surface as content tokens but are not vocabulary worth pre-teaching.
 */
private val JAPANESE_FUNCTION_WORDS: Set<String> = setOf(
    "には", "では", "とは", "へは", "からは", "までは", "よりも", "でも", "から", "まで", "より",
    "など", "くらい", "ぐらい", "ほど", "だけ", "しか", "ばかり", "とか", "なんか", "なんて",
    "ので", "のに", "けど", "けれど", "けれども", "ながら", "として", "について", "によって",
    "による", "に対して", "において", "における", "にとって", "ため", "よう", "わけ", "はず",
    "つもり", "こと", "もの", "ところ", "まま", "うち", "あいだ", "それ", "これ", "あれ",
    "この", "その", "あの", "ここ", "そこ", "あそこ", "こちら", "そちら", "あちら", "どれ",
    "どの", "どこ", "いつ", "だれ", "なに", "まだ", "もう", "すぐ", "とても", "ちょっと",
    "いつも", "きっと", "たぶん", "やはり", "ただし", "つまり", "たとえば", "および", "または",
    "する", "ある", "いる", "なる", "できる", "いう", "言う", "くださる", "いただく", "しまう",
    "みる", "おく", "いく", "くる", "しかし", "そして", "ところが", "だから", "です", "ます",
)

private fun isFunctionWord(word: String): Boolean {
    val clean = word.trim()
    return clean in JAPANESE_FUNCTION_WORDS
}
