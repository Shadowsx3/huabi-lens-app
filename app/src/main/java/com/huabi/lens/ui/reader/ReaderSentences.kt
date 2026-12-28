package com.huabi.lens.ui.reader

import com.huabi.lens.language.JapaneseSentenceSplitter
import com.huabi.lens.language.SentenceBoundaries
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.ReaderToken
import com.huabi.lens.reader.study.ReaderStudyText
import java.util.Locale

/** A sentence found inside a plain text block, with offsets into that text. */
data class ReaderTextSentence(
    val text: String,
    val start: Int,
    val end: Int,
)

/** A sentence of a reader page, with offsets relative to its paragraph. */
data class ReaderPageSentence(
    val index: Int,
    val paragraphIndex: Int,
    val start: Int,
    val end: Int,
    val text: String,
)

/** Visual flags for one sentence block in sentence/audio mode. */
data class ReaderSentenceVisual(
    val index: Int,
    val active: Boolean,
    val spoken: Boolean,
    val dimmed: Boolean,
)

/**
 * Sentence segmentation for the study reader. CJK text (JA, ZH, or a source
 * that contains kana) goes through the shared [JapaneseSentenceSplitter] so
 * quotes/brackets, book-title brackets and Japanese/Chinese punctuation stay
 * balanced; Thai (explicit `th` code or Thai script) uses the shared
 * [SentenceBoundaries] scanner for unspaced periods and Thai abbreviations;
 * other languages use the same multilingual boundaries that keep decimals,
 * ellipses, URLs and common abbreviations together. Pure Kotlin, unit tested
 * on the JVM.
 */
object ReaderSentences {
    private const val CLOSERS = "」』）)】〕〉》］]｝}\"'\u201D\u2019\u00BB"
    private const val LATIN_TERMINATORS = ".!?。！？．"
    private const val REPEATED_TERMINATORS = "!?！？"

    private val ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "sr", "sra", "jr", "st", "vs",
        "etc", "vol", "fig", "e.g", "i.e", "a.m", "p.m", "u.s", "u.k",
        "ph.d", "inc", "ltd", "jan", "feb", "mar", "apr", "jun", "jul",
        "aug", "sep", "sept", "oct", "nov", "dec",
    )

    fun containsKana(text: String): Boolean = text.any { ch -> ch in '\u3040'..'\u30FF' }

    /** True when [text] contains Thai script (U+0E00..U+0E7F). */
    fun containsThai(text: String): Boolean = SentenceBoundaries.containsThai(text)

    /** True when [text] should be segmented with the Thai-aware shared
     *  boundaries ([SentenceBoundaries]): explicit `th` language code, or a
     *  script sniff for callers without a code. Explicit ja/zh/ko codes keep
     *  their own splitter route. */
    fun prefersThaiSplitter(sourceLangCode: String, text: String): Boolean {
        val code = sourceLangCode.trim().lowercase(Locale.ROOT)
        val base = code.substringBefore('-').substringBefore('_')
        if (base == "ja" || base == "zh" || base == "cmn" || base == "yue" || base == "ko") {
            return false
        }
        if (base == "th") return true
        return SentenceBoundaries.containsThai(text)
    }

    /** Han/kana/Hangul/full-width punctuation: no space is needed after a
     *  terminator before the next such character in Chinese/Japanese. */
    private fun isCjkTextChar(ch: Char): Boolean =
        ch in '\u2E80'..'\u9FFF' || ch in '\uF900'..'\uFAFF' ||
            ch in '\uAC00'..'\uD7AF' || ch in '\uFF00'..'\uFFEF'

    /**
     * True when [text] should use the shared CJK splitter
     * ([JapaneseSentenceSplitter]), which keeps quotes, book-title brackets and
     * ellipses balanced for Japanese AND Chinese. Explicit Chinese codes route
     * there even when the text contains kana (quoted Japanese words), and the
     * kana sniff remains the fallback for callers with no language code.
     * Thai text never routes here: Thai uses unspaced ASCII periods that the
     * Japanese splitter deliberately ignores.
     */
    fun prefersCjkSplitter(sourceLangCode: String, text: String): Boolean {
        val code = sourceLangCode.trim().lowercase(Locale.ROOT)
        val base = code.substringBefore('-').substringBefore('_')
        if (base == "ko" || base == "th") return false
        if (base == "ja" || base == "zh" || base == "cmn" || base == "yue") return true
        if (SentenceBoundaries.containsThai(text)) return false
        return containsKana(text)
    }

    /** Historical name kept for callers; delegates to [prefersCjkSplitter]. */
    fun prefersJapanese(sourceLangCode: String, text: String): Boolean =
        prefersCjkSplitter(sourceLangCode, text)

    /** Split [text] into sentences with offsets into [text]. */
    fun split(text: String, sourceLangCode: String = ""): List<ReaderTextSentence> {
        if (text.isEmpty()) return emptyList()
        // Thai (explicit code or script sniff) uses the shared quote/URL-aware
        // boundaries: unspaced ASCII periods, ! and ? terminate Thai sentences.
        if (prefersThaiSplitter(sourceLangCode, text)) {
            return splitMultilingual(text)
        }
        if (prefersCjkSplitter(sourceLangCode, text)) {
            val slices = runCatching { JapaneseSentenceSplitter.split(text) }.getOrDefault(emptyList())
            return slices.mapNotNull { slice ->
                if (slice.text.isBlank()) null else ReaderTextSentence(slice.text, slice.start, slice.end)
            }
        }
        return splitMultilingual(text)
    }

    /** Split every paragraph of a page into ordered [ReaderPageSentence]s. */
    fun splitPage(paragraphs: List<String>, sourceLangCode: String = ""): List<ReaderPageSentence> {
        val out = ArrayList<ReaderPageSentence>()
        paragraphs.forEachIndexed { paragraphIndex, paragraph ->
            for (sentence in split(paragraph, sourceLangCode)) {
                if (sentence.text.isBlank()) continue
                out.add(
                    ReaderPageSentence(
                        index = out.size,
                        paragraphIndex = paragraphIndex,
                        start = sentence.start,
                        end = sentence.end,
                        text = sentence.text,
                    ),
                )
            }
        }
        return out
    }

    /**
     * Multilingual fallback splitter. Splits after `.`, `!`, `?` and CJK
     * terminators when followed by whitespace, a closing quote/bracket or the
     * end of text. Newlines always break. Ellipses (`...`, `…`) and decimals
     * stay together; common abbreviations and single-letter initials do not
     * end a sentence. Offsets map exactly into [text].
     */
    fun splitMultilingual(text: String): List<ReaderTextSentence> {
        if (text.isEmpty()) return emptyList()
        return SentenceBoundaries.ranges(text, breakOnNewline = true).map { range ->
            ReaderTextSentence(
                text = text.substring(range.first, range.last + 1),
                start = range.first,
                end = range.last + 1,
            )
        }
    }

    private fun isSentenceBoundary(text: String, index: Int, nextIndex: Int): Boolean {
        val ch = text[index]
        if (ch != '.') {
            // CJK terminators stop immediately; Latin !/? need spacing/closers/end,
            // except before a CJK character where no inter-word space is written.
            if (ch == '。' || ch == '！' || ch == '？' || ch == '．') return true
            if (nextIndex >= text.length) return true
            val next = text[nextIndex]
            return next.isWhitespace() || next in CLOSERS || next in REPEATED_TERMINATORS || isCjkTextChar(next)
        }
        // Period rules: runs of 2 dots stay, 3+ dots (ellipsis) end on spacing,
        // decimals stay, common abbreviations and single-letter initials stay.
        var run = 0
        var scan = index
        while (scan >= 0 && text[scan] == '.') {
            run++
            scan--
        }
        if (run == 2) return false
        if (nextIndex < text.length && text[nextIndex] == '.') return false
        if (nextIndex < text.length) {
            val next = text[nextIndex]
            if (!next.isWhitespace() && next !in CLOSERS && next != '\n' && next != '\r') return false
        }
        if (run >= 3) return true
        var wordStart = index - 1
        while (wordStart >= 0 && (text[wordStart].isLetter() || text[wordStart] == '.')) wordStart--
        val rawWord = text.substring(wordStart + 1, index)
        val word = rawWord.lowercase(Locale.ROOT)
        if (word.isNotEmpty() && word in ABBREVIATIONS) return false
        // Single capital initials (J. K. Rowling): the original case matters,
        // so test rawWord before lowercasing.
        if (rawWord.length == 1 && rawWord[0].isUpperCase()) return false
        return true
    }

    /**
     * Slice paragraph-level token spans down to one sentence and rebase their
     * offsets to the sentence text. Tokens crossing a sentence boundary are
     * dropped rather than clipped.
     */
    fun tokensForSentence(
        sentence: ReaderPageSentence,
        paragraphSpans: List<ReaderWordSpan>,
    ): List<ReaderWordSpan> {
        if (paragraphSpans.isEmpty()) return emptyList()
        val out = ArrayList<ReaderWordSpan>(paragraphSpans.size)
        for (span in paragraphSpans) {
            if (span.endExclusive <= span.start) continue
            if (span.start >= sentence.start && span.endExclusive <= sentence.end) {
                out.add(
                    span.copy(
                        start = span.start - sentence.start,
                        endExclusive = span.endExclusive - sentence.start,
                    ),
                )
            }
        }
        return out
    }

    fun sentencesForParagraph(units: List<ReaderPageSentence>, paragraphIndex: Int): List<ReaderPageSentence> =
        units.filter { it.paragraphIndex == paragraphIndex }

    /** Active sentence index: spoken sentence wins while speaking, else selection. */
    fun activeSentenceIndex(total: Int, selected: Int, spoken: Int?, speaking: Boolean): Int {
        if (total <= 0) return 0
        if (speaking && spoken != null) return spoken.coerceIn(0, total - 1)
        return selected.coerceIn(0, total - 1)
    }

    /**
     * Per-sentence visual flags. When sentence mode is on the active sentence
     * is highlighted and the others are dimmed; while audio is speaking the
     * spoken sentence is active even outside sentence mode (no dimming).
     */
    fun visuals(
        total: Int,
        selected: Int,
        spoken: Int?,
        speaking: Boolean,
        sentenceMode: Boolean,
    ): List<ReaderSentenceVisual> {
        if (total <= 0) return emptyList()
        val active: Int? = when {
            speaking && spoken != null -> spoken.coerceIn(0, total - 1)
            sentenceMode -> selected.coerceIn(0, total - 1)
            else -> null
        }
        return (0 until total).map { i ->
            ReaderSentenceVisual(
                index = i,
                active = active == i,
                spoken = speaking && spoken == i,
                dimmed = sentenceMode && active != null && active != i,
            )
        }
    }
}

/** Pure sentence navigation for buttons and auto-advance helpers. */
object ReaderSentenceNav {
    fun clamp(index: Int, total: Int): Int = if (total <= 0) 0 else index.coerceIn(0, total - 1)

    fun step(index: Int, delta: Int, total: Int): Int = clamp(index + delta, total)

    fun next(index: Int, total: Int): Int = step(index, 1, total)

    fun prev(index: Int, total: Int): Int = step(index, -1, total)

    fun atStart(index: Int, total: Int): Boolean = total <= 0 || index <= 0

    fun atEnd(index: Int, total: Int): Boolean = total <= 0 || index >= total - 1
}

/** Key of one cached sentence translation. */
data class ReaderTranslationKey(
    val bookId: String,
    val sourceLang: String,
    val targetLang: String,
    val sentence: String,
)

/**
 * Bounded in-memory cache of sentence translations keyed by book, language
 * pair and normalized sentence text. Pure, so keying and eviction are tested.
 */
class ReaderTranslationCache(capacity: Int = 64) {
    private val lru = ReaderLruCache<ReaderTranslationKey, String>(capacity)

    fun key(bookId: String, sourceLang: String, targetLang: String, sentence: String): ReaderTranslationKey =
        ReaderTranslationKey(
            bookId = bookId.trim(),
            sourceLang = sourceLang.trim().lowercase(Locale.ROOT),
            targetLang = targetLang.trim().lowercase(Locale.ROOT),
            sentence = normalizeSentence(sentence),
        )

    fun get(bookId: String, sourceLang: String, targetLang: String, sentence: String): String? =
        lru.get(key(bookId, sourceLang, targetLang, sentence))

    fun put(bookId: String, sourceLang: String, targetLang: String, sentence: String, translation: String) {
        if (translation.isBlank()) return
        lru.put(key(bookId, sourceLang, targetLang, sentence), translation)
    }

    fun size(): Int = lru.size()

    fun clear() = lru.clear()

    companion object {
        private val SPACE = Regex("\\s+")

        fun normalizeSentence(sentence: String): String = SPACE.replace(sentence.trim(), " ")
    }
}

/** Audio playback mode offered by the compact reader audio controls. */
enum class ReaderAudioMode { SENTENCE, FULL }

/** Playback speed cycle and formatting for the header audio control. */
object ReaderAudioSpeeds {
    val OPTIONS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    const val MIN = 0.5f
    const val MAX = 2.0f

    fun clamp(speed: Float): Float {
        if (!speed.isFinite()) return 1.0f
        return speed.coerceIn(MIN, MAX)
    }

    fun next(current: Float): Float {
        val clamped = clamp(current)
        val next = OPTIONS.firstOrNull { it > clamped + 0.001f }
        return next ?: OPTIONS.first()
    }

    fun label(speed: Float): String {
        val clamped = clamp(speed)
        val text = String.format(Locale.US, "%.2f", clamped)
            .trimEnd('0')
            .trimEnd('.')
        return "${text}x"
    }
}

/**
 * Pure helpers composing reader tokens and word knowledge states for
 * highlighting, page vocabulary, and lookup status display.
 */
object ReaderStudySpans {
    private val SPACE = Regex("\\s+")

    fun normalizedKey(word: String): String = SPACE.replace(word.trim(), " ")

    fun tokensFromParagraphs(
        paragraphs: List<String>,
        spansByParagraph: List<List<ReaderWordSpan>>,
    ): List<ReaderToken> {
        val out = ArrayList<ReaderToken>()
        var pageOffset = 0
        paragraphs.forEachIndexed { index, paragraph ->
            val spans = spansByParagraph.getOrNull(index).orEmpty()
            for (span in spans) {
                if (span.endExclusive <= span.start) continue
                if (span.start < 0 || span.endExclusive > paragraph.length) continue
                out.add(
                    ReaderToken(
                        text = span.lookupForm.ifBlank { span.surface },
                        reading = span.reading,
                        start = pageOffset + span.start,
                        end = pageOffset + span.endExclusive,
                        isWord = true,
                    ),
                )
            }
            pageOffset += paragraph.length + 1
        }
        return out
    }

    fun pageText(paragraphs: List<String>): String = paragraphs.joinToString("\n")

    fun pageVocabulary(
        paragraphs: List<String>,
        spansByParagraph: List<List<ReaderWordSpan>>,
        states: Map<String, KnowledgeStatus>,
        limit: Int = 200,
    ): List<ReaderStudyText.PageVocab> {
        val text = pageText(paragraphs)
        if (text.isEmpty()) return emptyList()
        val tokens = tokensFromParagraphs(paragraphs, spansByParagraph)
        if (tokens.isEmpty()) return emptyList()
        return ReaderStudyText.pageVocabulary(text, tokens, states, limit)
    }

    /**
     * Highlight spans for already-rendered paragraph text (for example after
     * furigana insertion, so offsets line up with the rendered AnnotatedString).
     */
    fun highlightSpans(
        renderedText: String,
        renderedSpans: List<ReaderWordSpan>,
        states: Map<String, KnowledgeStatus>,
    ): List<ReaderStudyText.StudySpan> {
        if (renderedText.isEmpty() || renderedSpans.isEmpty() || states.isEmpty()) return emptyList()
        val tokens = renderedSpans.mapNotNull { span ->
            if (span.start < 0 || span.endExclusive <= span.start || span.endExclusive > renderedText.length) {
                null
            } else {
                ReaderToken(
                    text = span.lookupForm.ifBlank { span.surface },
                    reading = span.reading,
                    start = span.start,
                    end = span.endExclusive,
                    isWord = true,
                )
            }
        }
        if (tokens.isEmpty()) return emptyList()
        return ReaderStudyText.highlightSpans(renderedText, tokens, states)
    }

    fun statusFor(states: Map<String, KnowledgeStatus>, word: String): KnowledgeStatus =
        states[normalizedKey(word)] ?: KnowledgeStatus.NEW
}
