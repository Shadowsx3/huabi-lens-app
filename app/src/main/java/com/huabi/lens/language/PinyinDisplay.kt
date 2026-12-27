package com.huabi.lens.language

/**
 * Toggle-aware display helpers for Chinese pinyin.
 *
 * Pinyin is always optional: every helper takes an explicit `enabled` flag and
 * returns plain text when it is false, so a renderer can call one function
 * with the user's preference instead of branching around markup. The default
 * is OFF ([DEFAULT_SHOW_PINYIN]); callers wire a dedicated "Show pinyin"
 * preference (default false) and never force pinyin onto a learner who did
 * not ask for it.
 *
 * The helpers do not read Android preferences themselves, so they stay pure,
 * unit-testable and safe to call from any renderer: word rows, definition
 * documents, the word detail sheet, Anki cards or a Compose preview.
 */
object PinyinDisplay {

    /** Pinyin shown in definitions, word cards and sentences is opt-in. */
    const val DEFAULT_SHOW_PINYIN: Boolean = false

    /** True for a source language whose reading hint is pinyin (ZH, ZH_HANT). */
    fun isPinyinLanguage(sourceLangId: SourceLangId): Boolean =
        SourceLanguageProfiles[sourceLangId].hintTextKind == HintTextKind.PINYIN

    /** True when a pinyin reading should be drawn at all: the toggle is on,
     *  the language is Chinese, and there is a reading to show. */
    fun shouldShow(
        enabled: Boolean,
        sourceLangId: SourceLangId,
        reading: String?,
    ): Boolean = enabled && isPinyinLanguage(sourceLangId) && !reading.isNullOrBlank()

    /** Tone-marked display form of [reading] ("yin2 hang2" to "yín háng"),
     *  or "" when there is no reading. */
    fun toneMarked(reading: String?): String = PinyinRuby.toneMarked(reading)

    /**
     * Ruby HTML when pinyin is on and alignable, plain escaped text when the
     * toggle is off or there is no reading. Safe to drop into an HTML
     * definition row or card template.
     */
    fun rubyHtml(
        text: String,
        reading: String?,
        enabled: Boolean,
        rubyClass: String? = null,
        rtClass: String? = null,
    ): String {
        if (!enabled || reading.isNullOrBlank()) return PinyinRuby.escapeHtml(text)
        return PinyinRuby.rubyHtml(text, reading, rubyClass, rtClass)
    }

    /** A word with its reading in parentheses ("银行 (yín háng)") when pinyin
     *  is on, the bare word when off. */
    fun wordWithReading(
        text: String,
        reading: String?,
        enabled: Boolean,
        open: String = " (",
        close: String = ")",
    ): String {
        if (!enabled || reading.isNullOrBlank()) return text
        val shown = toneMarked(reading)
        if (shown.isEmpty()) return text
        return text + open + shown + close
    }

    /** The reading label for a card or row, or null when pinyin is off or
     *  there is nothing to show. */
    fun readingLabel(reading: String?, enabled: Boolean): String? {
        if (!enabled || reading.isNullOrBlank()) return null
        return toneMarked(reading).takeIf { it.isNotEmpty() }
    }

    /** Ruby parts for a Chinese span, overriding [fallback] per character
     *  with [reading]. Pass an empty list (or the toggle-off path) to get the
     *  fallback unchanged. */
    fun readingParts(
        text: String,
        reading: String?,
        fallback: List<ReadingPart> = emptyList(),
    ): List<ReadingPart> = PinyinRuby.toReadingParts(text, reading, fallback)
}
