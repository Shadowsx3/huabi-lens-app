package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Normalizer

/**
 * Pure-JVM tests for the Thai short-text counting path. Pins that
 * [ShortTextTokenCounters.thai] counts Thai *letters* (not Thai digits, ๆ, ฯ
 * or tone marks), handles NFKC-folded SARA AM and zero-width noise, and
 * returns null when the segmenter throws.
 */
class ThaiShortTextCounterTest {

    private val seg = MaximalMatchThaiSegmenter(
        ThaiWordTrie.of(
            listOf(
                "บันทึก", "เกม", "ใหม่", "ดี", "มาก", "น้ำ",
                "ตั้งค่า", "เริ่ม", "เมนู", "หลัก",
            ),
        ),
    )
    private val counter = ShortTextTokenCounters.thai(seg)
    private val th = SourceLanguageProfiles[SourceLangId.TH]

    @Test fun `counts dictionary segments`() {
        assertEquals(1, counter.count("บันทึก"))
        assertEquals(2, counter.count("บันทึกเกม"))
        assertEquals(3, counter.count("บันทึกเกมใหม่"))
        assertEquals(2, counter.count("ดีมาก"))
        assertEquals(1, counter.count("น้ำ"))
    }

    @Test fun `thai digits repetition mark and punctuation do not count as words`() {
        assertEquals(0, counter.count("๑๒๓"))
        assertEquals(0, counter.count("ๆ"))
        assertEquals(0, counter.count("ฯ"))
        assertEquals(0, counter.count("฿๕๐"))
        // ดี + ๆ: the repetition mark is not a second content word.
        assertEquals(1, counter.count("ดีๆ"))
        assertEquals(1, counter.count("ดีๆๆ"))
        // Leading digits before a word: one content word.
        assertEquals(1, counter.count("๑๒๓เกม"))
    }

    @Test fun `blank and punctuation-only text counts zero`() {
        assertEquals(0, counter.count(""))
        assertEquals(0, counter.count("   "))
        assertEquals(0, counter.count("!?"))
    }

    @Test fun `NFKC-decomposed sara am is recomposed before segmenting`() {
        val folded = Normalizer.normalize("น้ำ", Normalizer.Form.NFKC)
        assertTrue("NFKC must decompose SARA AM for this test", folded != "น้ำ")
        assertEquals(1, counter.count(folded))
        assertEquals(1, counter.count("น้ำ"))
        // Full classifier path: NFKC'd text is handed to the counter and must
        // still classify as one short word rather than a degraded run.
        assertTrue(isShortText("น้ำ", th, counter))
    }

    @Test fun `zero width characters inside words are stripped for counting`() {
        assertEquals(1, counter.count("บัน\u200Bทึก"))
        assertEquals(2, counter.count("บัน\u200Bทึก\u200Bเกม"))
    }

    @Test fun `classifier routes at most two thai words offline`() {
        assertTrue(isShortText("บันทึก", th, counter))
        assertTrue(isShortText("บันทึกเกม", th, counter))
        assertFalse(isShortText("บันทึกเกมใหม่", th, counter))
        // Digits/ๆ alone are not content, so zero content words is not short.
        assertFalse(isShortText("๑๒๓", th, counter))
        assertFalse(isShortText("ๆๆๆ", th, counter))
    }

    @Test fun `segmenter failure degrades to null signal`() {
        val broken = object : ThaiSegmenter {
            override fun segment(text: String): List<String> = throw IllegalStateException("boom")
        }
        val brokenCounter = ShortTextTokenCounters.thai(broken)
        assertNull(brokenCounter.count("บันทึก"))
        assertFalse("null signal must not route offline", isShortText("บันทึก", th, brokenCounter))
        // Empty input short-circuits without invoking the segmenter.
        assertEquals(0, brokenCounter.count(""))
    }
}
