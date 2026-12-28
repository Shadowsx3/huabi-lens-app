package com.huabi.lens.language

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric pins for the Thai engine's pack-gated wiring:
 *  - without an installed TH pack the short-text counter returns "no signal"
 *    (null) so the classifier stays on the online path;
 *  - a [ThaiEngine] with an injected [ThaiSegmenter] (fixture override) still
 *    tokenizes and feeds the short-text counter without any pack, and drops
 *    non-word segments (ๆ, Thai digits) from lookup spans.
 */
@RunWith(RobolectricTestRunner::class)
class ThaiEngineOverrideTest {

    private lateinit var ctx: Context

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        SourceLanguageEngines.releaseForPack(SourceLangId.TH.packId)
    }

    @After fun tearDown() {
        SourceLanguageEngines.releaseForPack(SourceLangId.TH.packId)
    }

    @Test fun `short-text counter is no signal when the thai pack is absent`() {
        val counter = ShortTextTokenCounters.forLanguage(ctx, SourceLangId.TH)
        assertNull(counter.count("บันทึก"))
        assertFalse(isShortText("บันทึก", SourceLanguageProfiles[SourceLangId.TH], counter))
    }

    @Test fun `fixture engine override tokenizes and counts without a pack`() = runBlocking {
        val fixture = MaximalMatchThaiSegmenter(
            ThaiWordTrie.of(listOf("บันทึก", "เกม", "ราคา", "บาท")),
        )
        val engine = ThaiEngine(ctx, fixture)
        try {
            assertTrue(engine.hasSegmenterOverride)

            val spans = engine.tokenize("บันทึกเกมๆ๑๒")
            assertEquals(listOf("บันทึก", "เกม"), spans.map { it.surface })
            assertEquals(spans.map { it.surface }, spans.map { it.lookupForm })
            assertTrue(spans.all { it.reading == null })

            // Thai digits and ASCII digits never become lookup spans, and
            // words on either side are still emitted verbatim.
            assertEquals(
                listOf("ราคา", "บาท"),
                engine.tokenize("ราคา๒๕๐บาท").map { it.surface },
            )
            assertEquals(
                listOf("ราคา", "บาท"),
                engine.tokenize("ราคา 250 บาท!").map { it.surface },
            )

            assertEquals(emptyList<TokenSpan>(), engine.tokenize(""))
            assertEquals(emptyList<TokenSpan>(), engine.tokenize("   "))
            assertEquals(emptyList<TokenSpan>(), engine.tokenize("abc 123 !"))
            assertEquals(emptyList<TokenSpan>(), engine.tokenize("ๆ๑๒"))

            val counter = ShortTextTokenCounters.thai(engine.shortTextSegmenter)
            assertEquals(2, counter.count("บันทึกเกม"))
            assertTrue(isShortText("บันทึกเกม", SourceLanguageProfiles[SourceLangId.TH], counter))
        } finally {
            engine.close()
        }
    }
}
