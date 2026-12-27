package com.huabi.lens.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Pins the hover-magnifier readings opt-out in [Prefs]: ON by default (the
 * magnifier prints furigana/pinyin like it was always there), and turning it
 * off persists so the lens shows plain magnified pixels.
 */
@RunWith(RobolectricTestRunner::class)
class HoverFuriganaPrefsTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Before
    @After
    fun clearPrefs() {
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun hoverMagnifierReadings_defaultsOn_andPersistsOptOut() {
        assertEquals(true, Prefs(ctx).hoverMagnifierReadings)

        Prefs(ctx).hoverMagnifierReadings = false
        assertEquals(false, Prefs(ctx).hoverMagnifierReadings)
        // A fresh Prefs instance reads the persisted value.
        assertEquals(false, Prefs(ctx).hoverMagnifierReadings)

        Prefs(ctx).hoverMagnifierReadings = true
        assertEquals(true, Prefs(ctx).hoverMagnifierReadings)
    }
}
