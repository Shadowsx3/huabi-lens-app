package com.huabi.lens.ui.reading

import android.graphics.Rect
import com.huabi.lens.OneShotOverlayData
import com.huabi.lens.OcrManager
import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.HintTextKind
import com.huabi.lens.language.SourceLanguageEngine
import com.huabi.lens.language.TextOrientation
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.ui.AutoFurigana
import kotlinx.coroutines.CancellationException

/**
 * One tokenized word inside an OCR line, ready for tap-to-lookup and for an
 * optional furigana / pinyin hint drawn beside the surface text.
 *
 * [start] and [endExclusive] are character offsets into the owning
 * [OcrReadingLine.text]; the substring at that range is always [surface].
 */
data class OcrReadingWord(
    val start: Int,
    val endExclusive: Int,
    val surface: String,
    val lookupForm: String,
    val reading: String? = null,
    val token: TokenSpan? = null,
) {
    val hasReading: Boolean get() = !reading.isNullOrBlank()
}

/** One source OCR line as shown in the reading mode. */
data class OcrReadingLine(
    /** Stable identity inside one document, e.g. `g0-l1`. */
    val id: String,
    val text: String,
    val words: List<OcrReadingWord> = emptyList(),
    val orientation: TextOrientation = TextOrientation.HORIZONTAL,
    /** Position in the source OCR groups / lines (before blank filtering). */
    val groupIndex: Int = 0,
    val lineIndex: Int = 0,
    val bounds: Rect? = null,
) {
    val hasReading: Boolean get() = words.any { it.hasReading }
}

/** One OCR group (paragraph) as shown in the reading mode. */
data class OcrReadingGroup(
    /** Stable identity inside one document, e.g. `g0`. */
    val id: String,
    val groupIndex: Int,
    val lines: List<OcrReadingLine>,
    val translation: String? = null,
    val orientation: TextOrientation = TextOrientation.HORIZONTAL,
    val bounds: Rect? = null,
    /** The OCR group's original combined text, when it came from a capture. */
    val sourceText: String = "",
) {
    val hasTranslation: Boolean get() = !translation.isNullOrBlank()
}

/** The whole capture as ordered OCR groups of reading lines. */
data class OcrReadingDocument(
    val groups: List<OcrReadingGroup>,
) {
    val lines: List<OcrReadingLine> get() = groups.flatMap { it.lines }

    val isEmpty: Boolean get() = groups.isEmpty()

    val hasTranslations: Boolean get() = groups.any { it.hasTranslation }

    val hasReadings: Boolean get() = lines.any { it.hasReading }
}

/**
 * A tap on a word inside the reading mode. Carries everything a host needs to
 * open its existing lookup path (surface, dictionary form, reading and the
 * original [TokenSpan]) plus the place in the document it came from.
 */
data class OcrReadingWordTap(
    val word: OcrReadingWord,
    val wordIndex: Int,
    val line: OcrReadingLine,
    val group: OcrReadingGroup,
) {
    val key: String get() = "${line.id}:w$wordIndex"
    val groupIndex: Int get() = group.groupIndex
    val lineIndex: Int get() = line.lineIndex
    val surface: String get() = word.surface
    val lookupForm: String get() = word.lookupForm
    val reading: String? get() = word.reading
}

/** Builds the tap payload for word [wordIndex] of [line] in this group. */
fun OcrReadingGroup.tapFor(line: OcrReadingLine, wordIndex: Int): OcrReadingWordTap? {
    val word = line.words.getOrNull(wordIndex) ?: return null
    return OcrReadingWordTap(word = word, wordIndex = wordIndex, line = line, group = this)
}

/** One piece of a line's inline layout: an untokenized gap or a tappable word. */
sealed interface OcrReadingItem {
    data class Gap(val text: String) : OcrReadingItem
    data class Word(val word: OcrReadingWord, val wordIndex: Int) : OcrReadingItem
}

/**
 * Splits [OcrReadingLine.text] into gap runs and word tokens so a composable
 * can draw every character of the original line in place with only the words
 * tappable. The pieces always cover the whole text in order, with no overlaps.
 */
fun OcrReadingLine.displayItems(): List<OcrReadingItem> {
    if (text.isEmpty()) return emptyList()
    val sorted = words.withIndex()
        .filter { (_, w) -> w.start >= 0 && w.endExclusive <= text.length && w.start < w.endExclusive }
        .sortedBy { it.value.start }
    if (sorted.isEmpty()) return listOf(OcrReadingItem.Gap(text))
    val items = ArrayList<OcrReadingItem>(sorted.size * 2 + 1)
    var cursor = 0
    for ((index, word) in sorted) {
        if (word.start < cursor) continue
        if (word.start > cursor) items.add(OcrReadingItem.Gap(text.substring(cursor, word.start)))
        items.add(OcrReadingItem.Word(word, index))
        cursor = word.endExclusive
    }
    if (cursor < text.length) items.add(OcrReadingItem.Gap(text.substring(cursor)))
    return items
}

/** Produces the word tokens of one OCR line, including reading hints. */
fun interface OcrLineAnalyzer {
    suspend fun analyze(text: String): List<OcrReadingWord>
}

/** Analyzer backed by the app's existing per-language source engines. */
object OcrLineReadingAnalyzer {
    /** No tokenization: lines render as plain text with no tappable words. */
    val NONE: OcrLineAnalyzer = OcrLineAnalyzer { emptyList() }

    fun analyzerFor(engine: SourceLanguageEngine): OcrLineAnalyzer =
        OcrLineAnalyzer { text -> analyzeWith(engine, text) }

    /**
     * Tokenizes [text] with the engine's tap-to-lookup tokenizer and folds
     * engine reading hints into each token (hiragana furigana for Japanese,
     * per-character pinyin annotations for Chinese). Fail-soft: a missing or
     * broken pack yields no words rather than hiding the OCR line.
     */
    suspend fun analyzeWith(engine: SourceLanguageEngine, text: String): List<OcrReadingWord> {
        if (text.isBlank()) return emptyList()
        val kind = engine.profile.hintTextKind
        val tokens = try {
            engine.tokenizeForBoxes(text)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
        if (tokens.isEmpty()) return emptyList()
        val hints = if (kind == HintTextKind.FURIGANA || kind == HintTextKind.PINYIN) {
            try {
                engine.annotateForHintText(text)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
        } else {
            emptyList()
        }
        return OcrLineReadingTextMapper.mapWords(text, tokens, hints, kind)
    }
}

/**
 * Pure token-to-range mapping and reading-hint attachment for one OCR line.
 * No Android or engine dependencies, so every rule here is unit-testable.
 */
object OcrLineReadingTextMapper {

    fun mapWords(
        text: String,
        tokens: List<TokenSpan>,
        hints: List<HintTextAnnotation> = emptyList(),
        hintKind: HintTextKind = HintTextKind.NONE,
    ): List<OcrReadingWord> {
        if (text.isEmpty() || tokens.isEmpty()) return emptyList()
        val out = ArrayList<OcrReadingWord>(tokens.size)
        var cursor = 0
        for (token in tokens) {
            val surface = token.surface
            if (surface.isBlank()) continue
            val start = text.indexOf(surface, cursor)
            if (start < 0) continue
            val end = start + surface.length
            val reading = readingFor(surface, token.reading, hints, start, end, hintKind)
            out.add(
                OcrReadingWord(
                    start = start,
                    endExclusive = end,
                    surface = surface,
                    lookupForm = token.lookupForm.ifBlank { surface },
                    reading = reading,
                    token = token,
                ),
            )
            cursor = end
        }
        return out
    }

    /** The engine's hint annotations that cover the range, joined in order. */
    fun hintsReading(hints: List<HintTextAnnotation>, start: Int, end: Int): String? {
        if (hints.isEmpty() || end <= start) return null
        val parts = hints.asSequence()
            .filter { it.hintText.isNotBlank() && it.baseStart < end && it.baseEnd > start }
            .sortedBy { it.baseStart }
            .map { it.hintText.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        return if (parts.isEmpty()) null else parts.joinToString(" ")
    }

    private fun readingFor(
        surface: String,
        tokenReading: String?,
        hints: List<HintTextAnnotation>,
        start: Int,
        end: Int,
        hintKind: HintTextKind,
    ): String? {
        val raw = when (hintKind) {
            HintTextKind.FURIGANA -> {
                val fromToken = AutoFurigana.readingFor(surface, tokenReading)
                fromToken ?: hintsReading(hints, start, end)?.let { AutoFurigana.readingFor(surface, it) }
            }
            HintTextKind.PINYIN -> {
                if (!surface.any { AutoFurigana.isHanzi(it) }) {
                    null
                } else {
                    hintsReading(hints, start, end)
                        ?: tokenReading?.trim()?.takeIf { it.isNotEmpty() && it != surface }
                }
            }
            HintTextKind.HARAKAT, HintTextKind.NONE -> null
        }
        return raw?.trim()?.takeIf { it.isNotEmpty() && it != surface }
    }
}

/** Text and reading-order helpers for OCR lines. */
object OcrLineReadingText {
    private val lineBreakRegex = Regex("\\r\\n|\\n|\\r|\\u2028|\\u2029")

    fun isCjkBoundary(c: Char): Boolean =
        c in '\u3000'..'\u30FF' || c in '\u3400'..'\u4DBF' || c in '\u4E00'..'\u9FFF' ||
            c in '\uF900'..'\uFAFF' || c in '\uFF00'..'\uFFEF'

    /**
     * Joins fragments of one visual line in reading order. CJK fragments are
     * joined directly (Japanese/Chinese OCR has no word spaces); other
     * fragments get a single space.
     */
    fun joinFragments(parts: List<String>): String {
        val kept = parts.map { it.trim() }.filter { it.isNotEmpty() }
        if (kept.isEmpty()) return ""
        val out = StringBuilder(kept.first())
        for (i in 1 until kept.size) {
            val prev = out.last()
            val next = kept[i].first()
            if (!isCjkBoundary(prev) && !isCjkBoundary(next)) out.append(' ')
            out.append(kept[i])
        }
        return out.toString()
    }

    /** Splits embedded line breaks, trims each piece, and drops blanks. */
    fun splitLines(text: String): List<String> =
        text.split(lineBreakRegex).map { it.trim() }.filter { it.isNotEmpty() }
}
