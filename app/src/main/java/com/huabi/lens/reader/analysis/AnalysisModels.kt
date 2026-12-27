package com.huabi.lens.reader.analysis

import com.huabi.lens.language.SourceLanguageEngine
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.reader.study.KnowledgeStatus
import java.util.concurrent.CancellationException

/**
 * Shared, Android-free model for reader analytics.
 *
 * Everything in this package is a pure function of text, pre-tokenized tokens
 * and word knowledge status maps, except for the small convenience methods
 * that read or write [com.huabi.lens.reader.study.WordKnowledgeStore]. The UI
 * layer owns coroutine scopes, tokenizer warming and persistence.
 */

/** Semantic class of one token produced by an analyzer tokenizer. */
enum class TokenKind {
    /** Lexical word that can be counted, coloured and recommended. */
    CONTENT,
    /** Japanese particle (は, が, を, に, の, ...). Never counted as a content word. */
    PARTICLE,
    /** Copula / auxiliary / inflection glue (だ, です, ます, た, ない, ...). */
    AUXILIARY,
    /** Sentence punctuation and brackets. */
    PUNCTUATION,
    /** Symbol or emoji. */
    SYMBOL,
    /** Anything else that should not count as vocabulary. */
    OTHER,
}

/**
 * One analyzer token. [surface] is the text as it appeared, [base] is the
 * dictionary / lemma form used for grouping (conjugated forms of the same
 * verb collapse to one vocabulary entry). [reading] is optional kana or
 * pinyin. [start] and [end] are optional character offsets into the page or
 * sentence text; use -1 when unknown.
 */
data class AnalysisToken(
    val surface: String,
    val base: String = surface,
    val reading: String? = null,
    val kind: TokenKind = TokenKind.CONTENT,
    val start: Int = -1,
    val end: Int = -1,
)

/**
 * Deterministic tokenization seam for the analysis engine. Production code
 * adapts a [SourceLanguageEngine] with [fromEngine]; tests inject fakes.
 *
 * [SourceLanguageEngine.tokenize] already returns content words only for
 * Japanese and Chinese, so [fromEngine] maps every span to [TokenKind.CONTENT]
 * and the analyzer still filters punctuation, numbers and symbols. Use
 * [fromEngineBoxes] when feeding `tokenizeForBoxes` output, which also
 * contains particles and auxiliaries.
 */
fun interface AnalysisTokenizer {

    suspend fun tokenize(text: String): List<AnalysisToken>

    companion object {

        /** Adapts `engine.tokenize` (content-word list) to the analysis token model. */
        fun fromEngine(engine: SourceLanguageEngine): AnalysisTokenizer = AnalysisTokenizer { text ->
            engineSpansToTokens(engine.tokenize(text))
        }

        /**
         * Adapts `engine.tokenizeForBoxes` (content words plus particles and
         * inflection glue). Japanese function words are classified with
         * [JapaneseFunctionWords] so only content words are counted.
         */
        fun fromEngineBoxes(engine: SourceLanguageEngine, lang: String = "ja"): AnalysisTokenizer =
            AnalysisTokenizer { text ->
                engine.tokenizeForBoxes(text).map { span ->
                    val base = span.lookupForm.ifBlank { span.surface }
                    val kind = if (lang.startsWith("ja", ignoreCase = true)) {
                        JapaneseFunctionWords.kindOf(base, span.surface)
                    } else {
                        TokenKind.CONTENT
                    }
                    AnalysisToken(
                        surface = span.surface,
                        base = base,
                        reading = span.reading,
                        kind = kind,
                    )
                }
            }
    }
}

/** Converts `SourceLanguageEngine.tokenize` spans into analyzer tokens. */
fun engineSpansToTokens(spans: List<TokenSpan>): List<AnalysisToken> = spans.map { span ->
    AnalysisToken(
        surface = span.surface,
        base = span.lookupForm.ifBlank { span.surface },
        reading = span.reading,
        kind = TokenKind.CONTENT,
    )
}

/**
 * Curated closed-class Japanese words used when a tokenizer emits particles
 * and auxiliaries alongside content words (`tokenizeForBoxes`). Matching is
 * exact on the dictionary base first and then on the surface, so inflected
 * auxiliaries such as でした or じゃない are filtered through the surface set.
 */
object JapaneseFunctionWords {

    val PARTICLES: Set<String> = setOf(
        "は", "が", "を", "に", "で", "と", "も", "の", "へ", "や", "か", "ね", "よ", "な", "ぞ",
        "さ", "わ", "ば", "なら", "でも", "しか", "だけ", "まで", "より", "から", "って", "て",
        "じゃ", "とも", "とか", "なんて", "など", "きり", "やら", "こそ", "すら", "さえ", "のみ",
        "ばかり", "ほど", "くらい", "ぐらい", "ながら", "のに", "ので", "けれど", "けど", "がてら",
    )

    val AUXILIARIES: Set<String> = setOf(
        "だ", "です", "ます", "た", "だっ", "でし", "まし", "ない", "なかっ", "ませ", "ん", "ぬ",
        "う", "よう", "そう", "らしい", "らしく", "たい", "たがる", "れる", "られる", "せる",
        "させる", "やすい", "にくい", "すぎる", "ください", "下さい", "ます", "ました", "ません",
        "でした", "だった", "じゃない", "ではない", "であり", "ある", "いる", "おく", "しまう",
        "みる", "いく", "くる", "もらう", "あげる", "くれる",
    )

    /** Returns the token kind for [base] / [surface], defaulting to content. */
    fun kindOf(base: String, surface: String = base): TokenKind {
        val b = base.trim()
        val s = surface.trim()
        if (b in PARTICLES || s in PARTICLES) return TokenKind.PARTICLE
        if (b in AUXILIARIES || s in AUXILIARIES) return TokenKind.AUXILIARY
        return TokenKind.CONTENT
    }
}

/** Phases reported to [onProgress] during vocabulary analysis. */
enum class AnalysisPhase { STARTING, PAGE, COMPLETE }

/** One progress tick from [ReaderVocabularyAnalyzer]. Percent is 0..100. */
data class AnalysisProgress(
    val phase: AnalysisPhase,
    val pagesDone: Int,
    val pagesTotal: Int,
    val contentTokens: Int = 0,
    val uniqueWords: Int = 0,
    val currentPageIndex: Int = -1,
) {
    val percent: Double
        get() = if (pagesTotal <= 0) {
            if (phase == AnalysisPhase.COMPLETE) 100.0 else 0.0
        } else {
            (pagesDone.toDouble() / pagesTotal.toDouble() * 100.0).coerceIn(0.0, 100.0)
        }
}

/** One progress tick from [IPlusOneFinder] scanning seen content. */
data class IPlusOneProgress(
    val itemsDone: Int,
    val itemsTotal: Int,
    val candidatesFound: Int = 0,
) {
    val percent: Double
        get() = if (itemsTotal <= 0) 0.0 else {
            (itemsDone.toDouble() / itemsTotal.toDouble() * 100.0).coerceIn(0.0, 100.0)
        }
}

/**
 * Thrown when cooperative cancellation stops an analysis run. It extends
 * [CancellationException], so coroutine callers can treat it like any other
 * cancellation without unwrapping.
 */
class AnalysisCancelledException(message: String = "Analysis cancelled") : CancellationException(message)

/** Text helpers shared by the analyzer and the i+1 finder. */
internal object AnalysisText {

    const val MAX_WORD_LENGTH = 64
    const val MAX_READING_LENGTH = 64
    const val DEFAULT_MAX_SAMPLE_CHARS = 140

    private val WHITESPACE = Regex("\\s+")

    /** Trims, collapses whitespace runs, drops control characters and caps length on code points. */
    fun normalizeWord(raw: String, maxLen: Int = MAX_WORD_LENGTH): String {
        if (raw.isEmpty() || maxLen <= 0) return ""
        val collapsed = WHITESPACE.replace(raw.trim(), " ")
        val out = StringBuilder(collapsed.length.coerceAtMost(maxLen))
        var i = 0
        while (i < collapsed.length) {
            val cp = collapsed.codePointAt(i)
            val count = Character.charCount(cp)
            if (cp != 0xFFFD && !Character.isISOControl(cp)) {
                if (out.length + count > maxLen) break
                out.appendCodePoint(cp)
            }
            i += count
        }
        return out.toString().trim()
    }

    fun normalizeReading(raw: String?): String =
        if (raw == null) "" else normalizeWord(raw, MAX_READING_LENGTH)

    fun normalizeSentence(raw: String): String = WHITESPACE.replace(raw.trim(), " ")

    fun containsLetter(text: String): Boolean = text.any { it.isLetter() }

    fun codePointLength(text: String): Int = text.codePointCount(0, text.length)

    fun isKanji(cp: Int): Boolean = cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF

    fun isKana(cp: Int): Boolean =
        cp in 0x3040..0x30FF || cp in 0x31F0..0x31FF || cp in 0xFF66..0xFF9D

    fun round2(value: Double): Double = kotlin.math.round(value * 100.0) / 100.0

    fun format2(value: Double): String = String.format(java.util.Locale.ROOT, "%.2f", value)

    fun format1(value: Double): String = String.format(java.util.Locale.ROOT, "%.1f", value)
}

/**
 * Content token filter shared by all analyzers. Returns the normalized base
 * word, or null when the token must not count as vocabulary.
 */
internal fun contentTokenBase(token: AnalysisToken): String? {
    if (token.kind != TokenKind.CONTENT) return null
    val rawBase = token.base.ifBlank { token.surface }
    val base = AnalysisText.normalizeWord(rawBase)
    if (base.isEmpty()) return null
    if (!AnalysisText.containsLetter(base) && !AnalysisText.containsLetter(token.surface)) return null
    return base
}

/** Language code helpers. */
internal object AnalysisLang {
    fun base(raw: String): String = raw.trim().lowercase(java.util.Locale.ROOT).substringBefore('-').substringBefore('_')
    fun isJapanese(raw: String): Boolean = base(raw) == "ja"
    fun isChinese(raw: String): Boolean = base(raw) == "zh"
}

/** Resolves the effective status for a normalized word. */
internal fun effectiveStatus(
    word: String,
    statuses: Map<String, KnowledgeStatus>,
    externalStatuses: Map<String, KnowledgeStatus>,
): KnowledgeStatus = statuses[word] ?: externalStatuses[word] ?: KnowledgeStatus.NEW

/**
 * "Known for comprehension": KNOWN, plus IGNORED when the caller treats an
 * ignored word as opted-out vocabulary. LEARNING and REVIEWING are never
 * known for comprehension.
 */
internal fun isKnownForComprehension(status: KnowledgeStatus, ignoredIsKnown: Boolean): Boolean =
    status == KnowledgeStatus.KNOWN || (ignoredIsKnown && status == KnowledgeStatus.IGNORED)

/** Normalizes status maps once at the start of a report or scan. */
internal fun normalizeStatusMap(raw: Map<String, KnowledgeStatus>): Map<String, KnowledgeStatus> {
    if (raw.isEmpty()) return emptyMap()
    val out = LinkedHashMap<String, KnowledgeStatus>(raw.size)
    for ((key, status) in raw) {
        val word = AnalysisText.normalizeWord(key)
        if (word.isNotEmpty()) out[word] = status
    }
    return out
}

/** Reading speed assumptions, in characters per minute for a learner. */
internal fun readingRatePerMinute(lang: String): Double = when {
    AnalysisLang.isJapanese(lang) -> 300.0
    AnalysisLang.isChinese(lang) -> 240.0
    AnalysisLang.base(lang) == "ko" -> 300.0
    else -> 200.0
}

/** Rounded-up reading minutes for [characters] at the language's assumed pace. */
internal fun readingMinutesFor(characters: Int, lang: String): Int {
    if (characters <= 0) return 0
    val rate = readingRatePerMinute(lang)
    return kotlin.math.ceil(characters.toDouble() / rate).toInt().coerceAtLeast(0)
}

/**
 * Self-contained sentence splitter for Japanese, Chinese and space-delimited
 * text. Terminators are 。 ． ！ ？ ! ? … and newlines; a Latin period ends a
 * sentence only when it is not between two digits and is followed by
 * whitespace, a closer or the end of text. Trailing closing quotes and
 * repeated terminators stay with the sentence. Offsets point into the input.
 */
internal object SentenceSplitter {

    data class Piece(val text: String, val start: Int, val end: Int)

    private const val HARD_TERMINATORS = "。！？!?…．"
    private const val CLOSERS = "」』）)】〕〉》】\"'”’"

    fun split(text: String): List<Piece> {
        val length = text.length
        if (length == 0) return emptyList()
        val out = ArrayList<Piece>()
        var i = 0
        while (i < length) {
            while (i < length && text[i].isWhitespace()) i++
            if (i >= length) break
            val start = i
            var lastIncluded = i
            while (i < length) {
                val c = text[i]
                if (c == '\n' || c == '\r') {
                    i++
                    break
                }
                i++
                if (!c.isWhitespace()) lastIncluded = i
                if (isTerminatorAt(text, i - 1)) {
                    while (i < length) {
                        val d = text[i]
                        if (d == '\n' || d == '\r' || d.isWhitespace()) break
                        if (isTerminatorAt(text, i) || CLOSERS.indexOf(d) >= 0) {
                            i++
                            lastIncluded = i
                        } else {
                            break
                        }
                    }
                    break
                }
            }
            if (lastIncluded > start) {
                val piece = text.substring(start, lastIncluded).trimEnd()
                if (piece.isNotEmpty()) out.add(Piece(piece, start, start + piece.length))
            }
        }
        return out
    }

    private fun isTerminatorAt(text: String, index: Int): Boolean {
        if (index < 0 || index >= text.length) return false
        val c = text[index]
        if (HARD_TERMINATORS.indexOf(c) >= 0) return true
        if (c != '.') return false
        val prev = if (index > 0) text[index - 1] else ' '
        val nextIndex = index + 1
        if (prev.isDigit() && nextIndex < text.length && text[nextIndex].isDigit()) return false
        if (nextIndex >= text.length) return true
        val next = text[nextIndex]
        return next.isWhitespace() || CLOSERS.indexOf(next) >= 0
    }
}
