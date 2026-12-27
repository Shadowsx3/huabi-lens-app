package com.huabi.lens.ui.news

import android.content.Context

/**
 * Small SharedPreferences store for the News study reader's display toggles.
 *
 * Kept separate from the app-wide `Prefs` (and from the book reader's
 * defaults) because these choices belong to the News reader only:
 *  - [showReadings]: furigana/pinyin above word boxes. News starts with
 *    readings on, and the learner's choice is remembered across articles and
 *    app restarts (books keep their own default of readings off).
 *  - [wordSpacing]: optional gap between word boxes. Japanese reads naturally
 *    without gaps, so this defaults to off and is only enabled on request.
 *  - [fontSizeStep]: article text size. Persisted like the two toggles so a
 *    learner who enlarged the text for pinyin or small screens keeps it.
 */
class NewsReaderSettings(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var showReadings: Boolean
        get() = prefs.getBoolean(KEY_SHOW_READINGS, DEFAULT_SHOW_READINGS)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_READINGS, value).apply()
        }

    var wordSpacing: Boolean
        get() = prefs.getBoolean(KEY_WORD_SPACING, DEFAULT_WORD_SPACING)
        set(value) {
            prefs.edit().putBoolean(KEY_WORD_SPACING, value).apply()
        }

    /** Text size step (0..4) for article body and translations; persists across articles and restarts. */
    var fontSizeStep: Int
        get() = prefs.getInt(KEY_FONT_SIZE_STEP, DEFAULT_FONT_SIZE_STEP).coerceIn(0, 4)
        set(value) {
            prefs.edit().putInt(KEY_FONT_SIZE_STEP, value.coerceIn(0, 4)).apply()
        }

    companion object {
        const val PREFS_NAME = "news_reader_settings"
        const val KEY_SHOW_READINGS = "show_readings"
        const val KEY_WORD_SPACING = "word_spacing"
        const val KEY_FONT_SIZE_STEP = "font_size_step"

        /** News defaults to readings on; toggling persists for every later article. */
        const val DEFAULT_SHOW_READINGS = true

        /** Continuous Japanese text by default: no extra gap between word boxes. */
        const val DEFAULT_WORD_SPACING = false

        /** Middle size step on first run. */
        const val DEFAULT_FONT_SIZE_STEP = 1
    }
}
