package com.huabi.lens.ui.news

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

/**
 * The News audit labels live in dedicated `strings_news_audit*.xml` files.
 * Every shipped UI locale (EN, ES, zh-CN, zh-HK, TH) must carry them, clean,
 * and the Thai labels must describe reading annotations rather than audio.
 */
@RunWith(RobolectricTestRunner::class)
class NewsAuditStringsTest {

    private val app: Context = ApplicationProvider.getApplicationContext()

    private fun inLocale(tag: String): Context = app.createConfigurationContext(
        Configuration(app.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(tag))
        },
    )

    private val keys = listOf(
        R.string.news_audit_readings_on,
        R.string.news_audit_readings_off,
    )

    @Test
    fun readingsLabelsExistInAllFiveLocales() {
        for (tag in listOf("en", "es", "zh-CN", "zh-HK", "th")) {
            val ctx = inLocale(tag)
            for (id in keys) {
                val text = ctx.getString(id)
                val name = ctx.resources.getResourceEntryName(id)
                assertTrue("$tag missing $name", text.isNotBlank())
                assertFalse("$tag has em dash in $name", text.contains('\u2014'))
            }
        }
    }

    @Test
    fun thaiReadingsLabelsAreTranslatedAndDoNotMeanAudio() {
        val thOn = inLocale("th").getString(R.string.news_audit_readings_on)
        val thOff = inLocale("th").getString(R.string.news_audit_readings_off)
        assertNotEquals(app.getString(R.string.news_audit_readings_on), thOn)
        assertNotEquals(app.getString(R.string.news_audit_readings_off), thOff)
        assertNotEquals(thOn, inLocale("es").getString(R.string.news_audit_readings_on))
        // "เสียง" means sound/voice; these toggles only show furigana/pinyin.
        assertFalse(thOn.contains("เสียง"))
        assertFalse(thOff.contains("เสียง"))
    }
}
