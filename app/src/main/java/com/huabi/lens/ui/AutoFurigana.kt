package com.huabi.lens.ui

import com.huabi.lens.OverlayMode
import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.HintTextKind
import com.huabi.lens.language.PinyinFormatter
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageProfiles

/**
 * Pure decision helpers for automatic reading hints: Japanese furigana and
 * Chinese pinyin, on the live overlay or inline in a result.
 *
 * The renderers already annotate text through the language engine; what they
 * repeatedly re-decide ad hoc is *whether* a reading belongs on a given
 * piece of text and *which* runs still need one. Those decisions live here:
 *
 *  - overlay hint mode ("Auto Furigana" / "Auto Pinyin") is active for the
 *    hint overlay mode only on a language that has a reading hint, and only
 *    for text that actually holds kanji (JA) or hanzi (ZH): a pure kana line
 *    or a Latin-only line should not enter the hint pipeline at all;
 *  - kana and katakana never take a reading; katakana readings normalize to
 *    hiragana; a reading equal to its surface is not shown;
 *  - inline furigana and inline pinyin are separate opt-ins: the single
 *    legacy `showFuriganaInline` preference must not make pinyin appear for
 *    a Chinese learner who only enabled furigana for Japanese;
 *  - [uncoveredKanjiRuns] reports kanji runs an annotation left without a
 *    reading (out-of-vocabulary names, numbers written in kanji), the gap a
 *    fallback reader or a QA check needs to see.
 *
 * No Android imports: unit-testable on the JVM and reusable from Compose,
 * Views, the overlay rasterizer and Anki card builders.
 */
object AutoFurigana {

    /** One contiguous run of text inside its source string. */
    data class TextRun(val start: Int, val end: Int, val text: String)

    private const val ITERATION_MARK = '\u3005'   // 々, repeats the previous kanji's reading
    private const val SHIME_MARK = '\u3006'       // 〆
    private const val IDEOGRAPHIC_ZERO = '\u3007' // 〇

    /** Japanese kanji, including the iteration and ideographic-number marks
     *  that take a reading like a kanji. Kana and the katakana long-vowel
     *  mark (ー) are deliberately excluded. */
    fun isKanji(c: Char): Boolean =
        c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF' || c in '\uF900'..'\uFAFF' ||
            c == ITERATION_MARK || c == SHIME_MARK || c == IDEOGRAPHIC_ZERO

    fun isKana(c: Char): Boolean =
        c in '\u3040'..'\u309F' || c in '\u30A0'..'\u30FF' || c in '\uFF65'..'\uFF9F'

    /** Hanzi as the Chinese engine defines them (no Japanese-only marks). */
    fun isHanzi(c: Char): Boolean =
        c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF'

    fun containsKanji(text: String): Boolean = text.any(::isKanji)

    /** True for text that is only kana (plus Japanese punctuation): there is
     *  nothing to add furigana to, so auto furigana should skip it. */
    fun isPureKana(text: String): Boolean {
        if (text.isBlank()) return false
        return text.all { isKana(it) || it.isWhitespace() || it in "、。，．！？「」『』（）()・ー〜～…" }
    }

    /** Every maximal run of kanji in [text], in order. Kana, katakana (and
     *  the long-vowel mark), Latin letters, digits and punctuation separate
     *  runs and are never included. */
    fun kanjiRuns(text: String): List<TextRun> {
        val runs = ArrayList<TextRun>()
        var start = -1
        for (i in text.indices) {
            if (isKanji(text[i])) {
                if (start < 0) start = i
            } else if (start >= 0) {
                runs.add(TextRun(start, i, text.substring(start, i)))
                start = -1
            }
        }
        if (start >= 0) runs.add(TextRun(start, text.length, text.substring(start)))
        return runs
    }

    /** Katakana to hiragana for a reading; the long-vowel mark and everything
     *  else pass through. Mirrors the engine's reading normalization. */
    fun toHiragana(reading: String): String = buildString(reading.length) {
        for (c in reading) append(if (c in '\u30A1'..'\u30F6') c - 0x60 else c)
    }

    /**
     * The reading to float over [surface], or null when none should be drawn:
     * blank reading, surface with no kanji (kana, katakana, Latin, digits and
     * punctuation never take ruby), or a reading identical to the surface.
     * Katakana readings are normalized to hiragana.
     */
    fun readingFor(surface: String, reading: String?): String? {
        if (surface.isEmpty() || reading.isNullOrBlank()) return null
        if (!containsKanji(surface)) return null
        val hira = toHiragana(reading.trim())
        if (hira.isEmpty() || hira == surface || toHiragana(surface) == hira) return null
        return hira
    }

    fun needsReading(surface: String, reading: String?): Boolean = readingFor(surface, reading) != null

    fun hintKind(sourceLangId: SourceLangId): HintTextKind =
        SourceLanguageProfiles[sourceLangId].hintTextKind

    fun hasReadableHint(sourceLangId: SourceLangId): Boolean =
        hintKind(sourceLangId) != HintTextKind.NONE

    /** The overlay paints readings only in the hint overlay mode (labelled
     *  "Furigana" on Japanese, "Pinyin" on Chinese) and only on a language
     *  that has a reading hint. */
    fun wantsOverlayReadings(sourceLangId: SourceLangId, overlayMode: OverlayMode): Boolean =
        overlayMode == OverlayMode.FURIGANA && hasReadableHint(sourceLangId)

    /** True when [text] has something a reading can attach to in this source
     *  language: kanji for Japanese furigana, hanzi for Chinese pinyin, never
     *  for a language without a hint. */
    fun isAnnotatableText(sourceLangId: SourceLangId, text: String): Boolean {
        if (text.isBlank()) return false
        return when (hintKind(sourceLangId)) {
            HintTextKind.FURIGANA -> containsKanji(text)
            HintTextKind.PINYIN -> text.any(::isHanzi)
            else -> false
        }
    }

    /** Full gate for an automatic overlay reading pass over [text]: hint mode
     *  on, language has a hint, and the text holds a kanji/hanzi to read. */
    fun shouldAnnotateOverlay(sourceLangId: SourceLangId, overlayMode: OverlayMode, text: String): Boolean =
        wantsOverlayReadings(sourceLangId, overlayMode) && isAnnotatableText(sourceLangId, text)

    /**
     * Whether inline readings should be drawn for [sourceLangId].
     *
     * Japanese and Chinese keep separate opt-ins. [showPinyinInline] defaults
     * to [showFuriganaInline] only so existing callers that know just the one
     * legacy preference keep compiling; wire a dedicated pinyin preference
     * (default [com.huabi.lens.language.PinyinDisplay.DEFAULT_SHOW_PINYIN],
     * false) and pass it explicitly. Both default to false: readings are
     * always the learner's choice.
     */
    fun inlineReadingsVisible(
        sourceLangId: SourceLangId,
        showFuriganaInline: Boolean,
        showPinyinInline: Boolean = showFuriganaInline,
    ): Boolean = when (hintKind(sourceLangId)) {
        HintTextKind.FURIGANA -> showFuriganaInline
        HintTextKind.PINYIN -> showPinyinInline
        else -> false
    }

    /**
     * Kanji runs of [text] that no [annotations] entry covers with a reading.
     * An annotation covers `[baseStart, baseEnd)`; any kanji inside such a
     * range has a reading. Remaining kanji are out-of-vocabulary or
     * non-tokenized text the engine could not read, and are returned as runs
     * so a caller can log them, look them up another way, or leave them bare
     * instead of pretending the line is fully annotated.
     */
    fun uncoveredKanjiRuns(text: String, annotations: List<HintTextAnnotation>): List<TextRun> {
        if (text.isEmpty()) return emptyList()
        val covered = BooleanArray(text.length)
        for (ann in annotations) {
            val from = ann.baseStart.coerceIn(0, text.length)
            val to = ann.baseEnd.coerceIn(0, text.length)
            for (i in from until to) covered[i] = true
        }
        val out = ArrayList<TextRun>()
        var start = -1
        for (i in text.indices) {
            if (isKanji(text[i]) && !covered[i]) {
                if (start < 0) start = i
            } else if (start >= 0) {
                out.add(TextRun(start, i, text.substring(start, i)))
                start = -1
            }
        }
        if (start >= 0) out.add(TextRun(start, text.length, text.substring(start)))
        return out
    }

    /** Normalized reading label for a card or chip, or null when the language
     *  has no reading hint or there is no reading: hiragana on Japanese,
     *  tone-marked pinyin on Chinese (numbered and Zhuyin readings
     *  normalize). */
    fun readingLabel(sourceLangId: SourceLangId, reading: String?): String? {
        if (reading.isNullOrBlank()) return null
        return when (hintKind(sourceLangId)) {
            HintTextKind.FURIGANA -> toHiragana(reading.trim())
            HintTextKind.PINYIN -> PinyinFormatter.syllablesOf(reading).joinToString(" ").takeIf { it.isNotEmpty() }
            else -> null
        }
    }
}
