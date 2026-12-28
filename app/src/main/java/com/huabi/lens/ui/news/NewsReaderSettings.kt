package com.huabi.lens.ui.news

import android.content.Context
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.news.NewsLanguages

/**
 * Small SharedPreferences store for the News study reader's display toggles.
 *
 * Kept separate from the app-wide `Prefs` (and from the book reader's
 * defaults) because these choices belong to the News reader only. Readings
 * and word spacing default per language so each script looks natural on
 * first open:
 *  - [showReadingsFor]: furigana for Japanese and pinyin for Chinese are on
 *    by default; Korean and every other language start with readings off.
 *    Each language remembers its own override across articles and restarts.
 *  - [wordSpacingFor]: Japanese and Chinese read continuously; Korean and
 *    other space-delimited languages show normal word spacing by default.
 *    Each language remembers its own override.
 *  - [fontSizeStep]: article text size, shared across languages and persisted
 *    like the toggles.
 */
class NewsReaderSettings(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun showReadingsFor(language: String?): Boolean {
        val key = keyFor(KEY_SHOW_READINGS_PREFIX, language)
        return if (prefs.contains(key)) prefs.getBoolean(key, false) else defaultShowReadings(language)
    }

    fun setShowReadings(language: String?, value: Boolean) {
        prefs.edit().putBoolean(keyFor(KEY_SHOW_READINGS_PREFIX, language), value).apply()
    }

    /**
     * Reading row actually shown in the reader: the stored choice, but never
     * on for a language without readings (Thai/Korean/English), even if an
     * older build saved an override before the toggle was hidden there.
     */
    fun showReadingsInReaderFor(language: String?): Boolean =
        supportsReadings(language) && showReadingsFor(language)

    fun wordSpacingFor(language: String?): Boolean {
        val key = keyFor(KEY_WORD_SPACING_PREFIX, language)
        return if (prefs.contains(key)) prefs.getBoolean(key, false) else defaultWordSpacing(language)
    }

    fun setWordSpacing(language: String?, value: Boolean) {
        prefs.edit().putBoolean(keyFor(KEY_WORD_SPACING_PREFIX, language), value).apply()
    }

    /** Text size step (0..4) for article body and translations; persists across articles and restarts. */
    var fontSizeStep: Int
        get() = prefs.getInt(KEY_FONT_SIZE_STEP, DEFAULT_FONT_SIZE_STEP).coerceIn(0, 4)
        set(value) {
            prefs.edit().putInt(KEY_FONT_SIZE_STEP, value.coerceIn(0, 4)).apply()
        }

    companion object {
        const val PREFS_NAME = "news_reader_settings"
        private const val KEY_SHOW_READINGS_PREFIX = "show_readings_"
        private const val KEY_WORD_SPACING_PREFIX = "word_spacing_"
        const val KEY_FONT_SIZE_STEP = "font_size_step"

        /** Middle size step on first run. */
        const val DEFAULT_FONT_SIZE_STEP = 1

        /**
         * Japanese and Chinese default to readings (furigana / pinyin) on;
         * Korean and other languages default to readings off.
         */
        fun defaultShowReadings(language: String?): Boolean =
            when (NewsLanguages.sourceLangId(language)) {
                SourceLangId.JA, SourceLangId.ZH, SourceLangId.ZH_HANT -> true
                else -> false
            }

        /**
         * Only Japanese (furigana) and Chinese (pinyin) have readings to show.
         * Korean, Thai and other languages render no reading row, so the
         * reader hides the Readings toggle for them instead of offering a
         * switch that changes nothing.
         */
        fun supportsReadings(language: String?): Boolean =
            when (NewsLanguages.sourceLangId(language)) {
                SourceLangId.JA, SourceLangId.ZH, SourceLangId.ZH_HANT -> true
                else -> false
            }

        /**
         * Word spacing follows the language: Japanese and Chinese run
         * continuously without extra gaps; Korean and other spaced languages
         * start with normal word spacing on.
         */
        fun defaultWordSpacing(language: String?): Boolean =
            when (NewsLanguages.sourceLangId(language)) {
                SourceLangId.JA, SourceLangId.ZH, SourceLangId.ZH_HANT, SourceLangId.TH, null -> false
                else -> true
            }

        /** Storage bucket per language group: Chinese variants share one. */
        private fun bucket(language: String?): String =
            when (NewsLanguages.sourceLangId(language)) {
                SourceLangId.JA -> "ja"
                SourceLangId.ZH, SourceLangId.ZH_HANT -> "zh"
                SourceLangId.KO -> "ko"
                else -> NewsLanguages.sourceLangId(language)?.code?.lowercase() ?: "other"
            }

        private fun keyFor(prefix: String, language: String?): String = "$prefix${bucket(language)}"
    }
}
