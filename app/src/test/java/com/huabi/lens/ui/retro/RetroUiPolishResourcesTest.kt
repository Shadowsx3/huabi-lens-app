package com.huabi.lens.ui.retro

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

/**
 * The polish strings live in their own resource files so they never collide
 * with the main string files. Each of the five shipped UI locales must carry
 * every key, with the speed placeholder intact and no em dash.
 */
@RunWith(RobolectricTestRunner::class)
class RetroUiPolishResourcesTest {

    private val app: Context = ApplicationProvider.getApplicationContext()

    private fun inLocale(tag: String): Context = app.createConfigurationContext(
        Configuration(app.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(tag))
        },
    )

    private val keys = listOf(
        R.string.ui_polish_thai_font_hint,
        R.string.ui_polish_tts_page_hint,
        R.string.ui_polish_tts_speed_state,
        R.string.ui_polish_tts_speed_slow,
        R.string.ui_polish_tts_retry_action,
        R.string.ui_polish_dictionary_searching,
    )

    @Test fun `every polish string is present and clean in all five locales`() {
        for (tag in listOf("en", "es", "zh-CN", "zh-HK", "th")) {
            val ctx = inLocale(tag)
            for (id in keys) {
                val text = ctx.getString(id)
                assertTrue("$tag missing ${ctx.resources.getResourceEntryName(id)}", text.isNotBlank())
                assertFalse("$tag has em dash in ${ctx.resources.getResourceEntryName(id)}", text.contains('\u2014'))
            }
        }
    }

    @Test fun `speed state formats the rate label in every locale`() {
        for (tag in listOf("en", "es", "zh-CN", "zh-HK", "th")) {
            val ctx = inLocale(tag)
            val text = ctx.getString(R.string.ui_polish_tts_speed_state, "1.5x")
            assertTrue("$tag did not interpolate rate: $text", text.contains("1.5x"))
        }
    }

    @Test fun `the wording is actually translated for the Thai and Spanish locales`() {
        assertEquals(
            "0.5x",
            inLocale("th").getString(R.string.ui_polish_tts_speed_slow),
        )
        assertTrue(inLocale("es").getString(R.string.ui_polish_tts_retry_action) != app.getString(R.string.ui_polish_tts_retry_action))
        assertTrue(inLocale("th").getString(R.string.ui_polish_tts_retry_action) != app.getString(R.string.ui_polish_tts_retry_action))
        assertTrue(inLocale("zh-CN").getString(R.string.ui_polish_dictionary_searching) != app.getString(R.string.ui_polish_dictionary_searching))
        assertTrue(inLocale("zh-HK").getString(R.string.ui_polish_thai_font_hint) != inLocale("zh-CN").getString(R.string.ui_polish_thai_font_hint))
    }
}
