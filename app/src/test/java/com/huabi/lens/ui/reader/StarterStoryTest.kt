package com.huabi.lens.ui.reader

import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bundled starter stories are original, complete short texts in each
 *  supported study language, used by "Try a sample story" in the library. */
class StarterStoryTest {

    @Test fun `each supported study language gets its own sample`() {
        val ja = StarterStory.sampleFor(SourceLangId.JA)
        val ko = StarterStory.sampleFor(SourceLangId.KO)
        val zh = StarterStory.sampleFor(SourceLangId.ZH)
        val hant = StarterStory.sampleFor(SourceLangId.ZH_HANT)
        val es = StarterStory.sampleFor(SourceLangId.ES)
        val en = StarterStory.sampleFor(SourceLangId.EN)
        val th = StarterStory.sampleFor(SourceLangId.TH)
        assertEquals("ja", ja.language)
        assertEquals("ko", ko.language)
        assertEquals("zh", zh.language)
        assertEquals("zh-Hant", hant.language)
        assertEquals("es", es.language)
        assertEquals("en", en.language)
        assertEquals("th", th.language)
        assertEquals(7, setOf(ja, ko, zh, hant, es, en, th).size)
        for (lang in listOf(SourceLangId.JA, SourceLangId.KO, SourceLangId.ZH, SourceLangId.ZH_HANT, SourceLangId.ES, SourceLangId.EN, SourceLangId.TH)) {
            assertTrue("$lang should offer a sample", StarterStory.hasSample(lang))
        }
        // Study languages without a bundled story do not offer the sample
        // action, so the library never offers an unrelated English text.
        for (lang in listOf(SourceLangId.FR, SourceLangId.DE, SourceLangId.PT, SourceLangId.RU, SourceLangId.TR)) {
            assertFalse("$lang should not offer a sample", StarterStory.hasSample(lang))
        }
        assertFalse(StarterStory.hasSample(null))
    }

    @Test fun `samples are substantial complete stories without forbidden characters`() {
        val all = listOf(SourceLangId.JA, SourceLangId.KO, SourceLangId.ZH, SourceLangId.ZH_HANT, SourceLangId.ES, SourceLangId.EN, SourceLangId.TH)
            .map { StarterStory.sampleFor(it) }
        for (sample in all) {
            assertTrue(sample.title.isNotBlank())
            assertTrue("${sample.language} title missing from text", sample.text.contains(sample.title))
            assertTrue("${sample.language} too short", sample.text.length > 250)
            assertFalse("${sample.language} has an em dash", sample.text.contains('\u2014'))
            assertFalse("${sample.language} has markdown bold", sample.text.contains("**"))
            assertTrue("${sample.language} should have several paragraphs", sample.text.count { it == '\n' } >= 12)
        }
    }

    @Test fun `each sample is written in its own script`() {
        val ja = StarterStory.sampleFor(SourceLangId.JA).text
        assertTrue(ja.any { it in '\u3040'..'\u30ff' })
        assertTrue(ja.any { it in '\u4e00'..'\u9fff' })
        val ko = StarterStory.sampleFor(SourceLangId.KO).text
        assertTrue(ko.any { it in '\uac00'..'\ud7a3' })
        val zh = StarterStory.sampleFor(SourceLangId.ZH).text
        assertTrue(zh.any { it in '\u4e00'..'\u9fff' })
        assertFalse(zh.any { it in '\u3040'..'\u30ff' })
        val hant = StarterStory.sampleFor(SourceLangId.ZH_HANT).text
        assertTrue(hant.contains('館'))
        val es = StarterStory.sampleFor(SourceLangId.ES).text
        assertTrue(es.contains("cafetería"))
        val en = StarterStory.sampleFor(SourceLangId.EN).text
        assertTrue(en.contains("cafe"))
        val th = StarterStory.sampleFor(SourceLangId.TH).text
        assertTrue(th.any { it in '\u0E00'..'\u0E7F' })
        assertTrue(th.contains("ร้านกาแฟ"))
    }
}
