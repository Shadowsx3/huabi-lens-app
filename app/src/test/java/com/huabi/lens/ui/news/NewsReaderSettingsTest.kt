package com.huabi.lens.ui.news

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric check that the News reader's readings/word-spacing toggles
 * default per language and persist across store instances (i.e. across
 * articles and app restarts).
 */
@RunWith(RobolectricTestRunner::class)
class NewsReaderSettingsTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearStore() {
        ctx.getSharedPreferences(NewsReaderSettings.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun readingsDefaultOnOnlyForJapaneseAndChinese() {
        val settings = NewsReaderSettings(ctx)
        assertTrue("Japanese starts with furigana on", settings.showReadingsFor("ja"))
        assertTrue("Simplified Chinese starts with pinyin on", settings.showReadingsFor("zh"))
        assertTrue("Simplified Chinese region starts with pinyin on", settings.showReadingsFor("zh-CN"))
        assertTrue("Traditional Chinese starts with pinyin on", settings.showReadingsFor("zh-Hant"))
        assertTrue("Traditional Chinese region starts with pinyin on", settings.showReadingsFor("zh-HK"))
        assertFalse("Korean starts with readings off", settings.showReadingsFor("ko"))
        assertFalse("Korean region starts with readings off", settings.showReadingsFor("ko-KR"))
        assertFalse("English starts with readings off", settings.showReadingsFor("en"))
        assertFalse("Thai starts with readings off", settings.showReadingsFor("th"))
        assertFalse("Thai region starts with readings off", settings.showReadingsFor("th-TH"))
        assertFalse("Unknown language starts with readings off", settings.showReadingsFor("xx"))
        assertFalse("Missing language starts with readings off", settings.showReadingsFor(null))
    }

    @Test
    fun wordSpacingDefaultsToNormalForEachLanguage() {
        val settings = NewsReaderSettings(ctx)
        assertFalse("Japanese reads continuously by default", settings.wordSpacingFor("ja"))
        assertFalse("Simplified Chinese reads continuously by default", settings.wordSpacingFor("zh"))
        assertFalse("Traditional Chinese reads continuously by default", settings.wordSpacingFor("zh-Hant"))
        assertTrue("Korean uses normal word spaces by default", settings.wordSpacingFor("ko"))
        assertTrue("Korean region uses normal word spaces by default", settings.wordSpacingFor("ko-KR"))
        assertTrue("English uses normal word spaces by default", settings.wordSpacingFor("en"))
        assertFalse("Thai starts with extra word gaps off", settings.wordSpacingFor("th"))
        assertFalse("Thai region starts with extra word gaps off", settings.wordSpacingFor("th-TH"))
        assertFalse("Missing language has no extra word gaps", settings.wordSpacingFor(null))
    }

    @Test
    fun readingsToggleOnlyOfferedForJapaneseAndChinese() {
        // The reader hides the Readings switch for scripts that never show readings.
        assertTrue(NewsReaderSettings.supportsReadings("ja"))
        assertTrue(NewsReaderSettings.supportsReadings("ja-JP"))
        assertTrue(NewsReaderSettings.supportsReadings("zh"))
        assertTrue(NewsReaderSettings.supportsReadings("zh-CN"))
        assertTrue(NewsReaderSettings.supportsReadings("zh-Hant"))
        assertTrue(NewsReaderSettings.supportsReadings("zh-HK"))
        assertFalse(NewsReaderSettings.supportsReadings("th"))
        assertFalse(NewsReaderSettings.supportsReadings("th-TH"))
        assertFalse(NewsReaderSettings.supportsReadings("ko"))
        assertFalse(NewsReaderSettings.supportsReadings("ko-KR"))
        assertFalse(NewsReaderSettings.supportsReadings("en"))
        assertFalse(NewsReaderSettings.supportsReadings("xx"))
        assertFalse(NewsReaderSettings.supportsReadings(null))

        // A stale saved override (from before the toggle was hidden) is ignored
        // by the reader for a script that has no readings, so Thai/Korean can
        // never open with blank furigana rows.
        val settings = NewsReaderSettings(ctx)
        settings.setShowReadings("th", true)
        assertTrue(settings.showReadingsFor("th"))
        assertFalse(settings.showReadingsInReaderFor("th"))
        assertTrue(settings.showReadingsInReaderFor("ja"))
        assertTrue(settings.showReadingsInReaderFor("zh-Hant"))
        assertFalse(settings.showReadingsInReaderFor("en"))
    }

    @Test
    fun overridesPersistPerLanguageAcrossInstances() {
        val first = NewsReaderSettings(ctx)
        first.setShowReadings("ko", true)
        first.setShowReadings("ja", false)
        first.setWordSpacing("ja", true)
        first.setWordSpacing("ko", false)

        // A fresh instance reads the same SharedPreferences file.
        val second = NewsReaderSettings(ctx)
        assertTrue("Korean readings override persists", second.showReadingsFor("ko"))
        assertFalse("Japanese readings override persists", second.showReadingsFor("ja"))
        assertTrue("Chinese keeps its own readings default", second.showReadingsFor("zh-Hant"))
        assertTrue("Japanese spacing override persists", second.wordSpacingFor("ja"))
        assertFalse("Korean spacing override persists", second.wordSpacingFor("ko"))
        assertTrue("Other languages keep their own spacing default", second.wordSpacingFor("en"))

        // Chinese variants share their override bucket.
        second.setShowReadings("zh-Hant", false)
        val third = NewsReaderSettings(ctx)
        assertFalse(third.showReadingsFor("zh"))
        assertFalse(third.showReadingsFor("zh-Hant"))

        second.setShowReadings("ko", false)
        val fourth = NewsReaderSettings(ctx)
        assertFalse(fourth.showReadingsFor("ko"))
    }

    @Test
    fun fontSizeStepDefaultsPersistsAndClamps() {
        val first = NewsReaderSettings(ctx)
        assertEquals(NewsReaderSettings.DEFAULT_FONT_SIZE_STEP, first.fontSizeStep)
        first.fontSizeStep = 3
        val reopened = NewsReaderSettings(ctx)
        assertEquals(3, reopened.fontSizeStep)
        reopened.fontSizeStep = 9
        assertEquals("clamped to the largest step", 4, NewsReaderSettings(ctx).fontSizeStep)
        reopened.fontSizeStep = -2
        assertEquals("clamped to the smallest step", 0, NewsReaderSettings(ctx).fontSizeStep)
        // Toggles keep their language defaults when only text size changed.
        assertTrue(reopened.showReadingsFor("ja"))
        assertFalse(reopened.showReadingsFor("ko"))
        assertFalse(reopened.wordSpacingFor("ja"))
        assertTrue(reopened.wordSpacingFor("ko"))
    }
}
