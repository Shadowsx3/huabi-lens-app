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

    companion object {
        const val PREFS_NAME = "news_reader_settings"
        const val KEY_SHOW_READINGS = "show_readings"
        const val KEY_WORD_SPACING = "word_spacing"

        /** News defaults to readings on; toggling persists for every later article. */
        const val DEFAULT_SHOW_READINGS = true

        /** Continuous Japanese text by default: no extra gap between word boxes. */
        const val DEFAULT_WORD_SPACING = false
    }
}
