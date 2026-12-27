package com.huabi.lens.ui.news

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric check that the News reader's readings/word-spacing toggles
 * default as intended (readings on, word spacing off) and persist across
 * store instances (i.e. across articles and app restarts).
 */
@RunWith(RobolectricTestRunner::class)
class NewsReaderSettingsTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearStore() {
        ctx.getSharedPreferences(NewsReaderSettings.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun defaultsMatchNewsReaderExpectations() {
        val settings = NewsReaderSettings(ctx)
        assertTrue("News starts with readings on", settings.showReadings)
        assertFalse("Japanese reads continuously by default", settings.wordSpacing)
    }

    @Test
    fun togglesPersistAcrossInstances() {
        val first = NewsReaderSettings(ctx)
        first.showReadings = false
        first.wordSpacing = true

        // A fresh instance reads the same SharedPreferences file.
        val second = NewsReaderSettings(ctx)
        assertFalse(second.showReadings)
        assertTrue(second.wordSpacing)

        second.showReadings = true
        second.wordSpacing = false
        val third = NewsReaderSettings(ctx)
        assertTrue(third.showReadings)
        assertFalse(third.wordSpacing)
    }

    @Test
    fun defaultsAreKeptWhenOnlyOneToggleChanges() {
        val settings = NewsReaderSettings(ctx)
        settings.showReadings = false
        val reopened = NewsReaderSettings(ctx)
        assertFalse(reopened.showReadings)
        assertFalse("word spacing stays at its off default", reopened.wordSpacing)
    }
}
