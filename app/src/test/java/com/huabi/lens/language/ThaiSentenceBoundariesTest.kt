package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Thai sentence boundaries in [SentenceBoundaries]: unspaced periods,
 * question/exclamation marks, quote/ellipsis/ฯ/ๆ behavior, combining marks,
 * numbers/abbreviations/URLs and exact offsets. Pure JVM.
 */
class ThaiSentenceBoundariesTest {

    private fun assertRanges(
        source: String,
        vararg expected: String,
        breakOnNewline: Boolean = false,
    ): List<IntRange> {
        val ranges = SentenceBoundaries.ranges(source, breakOnNewline = breakOnNewline)
        assertEquals(expected.toList(), ranges.map { source.substring(it) })
        var previousEnd = 0
        for (range in ranges) {
            assertTrue("non-empty range", range.last >= range.first)
            assertTrue("ordered non-overlapping ranges", range.first >= previousEnd)
            assertFalse("start is trimmed", source[range.first].isWhitespace())
            assertFalse("end is trimmed", source[range.last].isWhitespace())
            assertEquals("exact slice", source.substring(range.first, range.last + 1), source.substring(range))
            previousEnd = range.last + 1
        }
        return ranges
    }

    @Test
    fun `detection helpers recognize thai code and script`() {
        assertTrue(SentenceBoundaries.isThaiLangCode("th"))
        assertTrue(SentenceBoundaries.isThaiLangCode("th-TH"))
        assertTrue(SentenceBoundaries.isThaiLangCode("TH_th"))
        assertTrue(SentenceBoundaries.isThaiLangCode("  th  "))
        assertFalse(SentenceBoundaries.isThaiLangCode(""))
        assertFalse(SentenceBoundaries.isThaiLangCode("en"))
        assertFalse(SentenceBoundaries.isThaiLangCode("tha"))
        assertFalse(SentenceBoundaries.isThaiLangCode("ja"))

        assertTrue(SentenceBoundaries.isThaiChar('ก'))
        assertTrue(SentenceBoundaries.isThaiChar('ี'))
        assertTrue(SentenceBoundaries.isThaiChar('๑'))
        assertFalse(SentenceBoundaries.isThaiChar('a'))
        assertFalse(SentenceBoundaries.isThaiChar('。'))

        assertTrue(SentenceBoundaries.containsThai("สวัสดี"))
        assertTrue(SentenceBoundaries.containsThai("abc๑"))
        assertFalse(SentenceBoundaries.containsThai("hello"))
        assertFalse(SentenceBoundaries.containsThai("日本語"))
    }

    @Test
    fun `unspaced periods split thai sentences with exact offsets`() {
        val source = "สวัสดีครับ.ผมชื่อสมชาย.ยินดีที่ได้รู้จักครับ."
        val ranges = assertRanges(
            source,
            "สวัสดีครับ.",
            "ผมชื่อสมชาย.",
            "ยินดีที่ได้รู้จักครับ.",
        )
        assertEquals(0, ranges[0].first)
        assertEquals(source.indexOf("ผม"), ranges[1].first)
        assertEquals(source.indexOf("ยินดี"), ranges[2].first)
        val firstDot = source.indexOf('.')
        val secondDot = source.indexOf('.', firstDot + 1)
        val thirdDot = source.indexOf('.', secondDot + 1)
        assertEquals(listOf(firstDot + 1, secondDot + 1, thirdDot + 1), SentenceBoundaries.ends(source))

        // A final sentence without a period is still emitted as a trailing piece.
        assertRanges(
            "สวัสดีครับ.ผมชื่อสมชาย",
            "สวัสดีครับ.",
            "ผมชื่อสมชาย",
        )
    }

    @Test
    fun `unspaced question and exclamation marks split thai sentences`() {
        assertRanges(
            "สวัสดีครับ!สบายดีไหม?ผมสบายดี.",
            "สวัสดีครับ!",
            "สบายดีไหม?",
            "ผมสบายดี.",
        )
        assertRanges(
            "จริงหรือ?!ไม่จริง!!",
            "จริงหรือ?!",
            "ไม่จริง!!",
        )
        assertRanges(
            "เขาถามว่า “ไปไหน?”แล้วก็ยิ้ม.",
            "เขาถามว่า “ไปไหน?”",
            "แล้วก็ยิ้ม.",
        )
    }

    @Test
    fun `thai ellipsis stays inside a sentence while dot run on spacing ends it`() {
        assertRanges(
            "ผมคิดว่า...ไม่รู้สิ.จริงๆ",
            "ผมคิดว่า...ไม่รู้สิ.",
            "จริงๆ",
        )
        assertRanges(
            "ผมคิดว่า…ไม่รู้สิ.จริงๆ",
            "ผมคิดว่า…ไม่รู้สิ.",
            "จริงๆ",
        )
        assertRanges(
            "รอเดี๋ยว... แล้วไป.",
            "รอเดี๋ยว...",
            "แล้วไป.",
        )
        assertRanges(
            "เขาพูดว่า “รอ...นะ” แล้วก็ไป.",
            "เขาพูดว่า “รอ...นะ” แล้วก็ไป.",
        )
    }

    @Test
    fun `thai paiyannoi and mai yamok are not sentence endings`() {
        assertRanges(
            "กรุงเทพฯ เป็นเมืองหลวงของไทย.ผมชอบที่นี่",
            "กรุงเทพฯ เป็นเมืองหลวงของไทย.",
            "ผมชอบที่นี่",
        )
        assertRanges(
            "กรุงเทพฯ.เมืองหลวงของไทย",
            "กรุงเทพฯ.",
            "เมืองหลวงของไทย",
        )
        assertRanges(
            "เด็กๆ เล่นกันสนุกๆ.ผู้ใหญ่ๆ ดูอยู่",
            "เด็กๆ เล่นกันสนุกๆ.",
            "ผู้ใหญ่ๆ ดูอยู่",
        )
        assertRanges(
            "ผลไม้ เช่น มะม่วง กล้วย ฯลฯ.ผมชอบกิน",
            "ผลไม้ เช่น มะม่วง กล้วย ฯลฯ.",
            "ผมชอบกิน",
        )
    }

    @Test
    fun `thai combining marks stay with their base characters`() {
        assertRanges(
            "สบายดี.ขอบคุณครับ",
            "สบายดี.",
            "ขอบคุณครับ",
        )
        assertRanges(
            "น้ำดื่มสะอาด.ทุกคนควรดื่ม",
            "น้ำดื่มสะอาด.",
            "ทุกคนควรดื่ม",
        )
        assertRanges("น้ำใจดีมาก", "น้ำใจดีมาก")

        val source = "น้ำ.ใจ"
        val ranges = assertRanges(source, "น้ำ.", "ใจ")
        assertEquals(0, ranges[0].first)
        assertEquals(source.indexOf('.'), ranges[0].last)
        assertEquals(source.indexOf('ใ'), ranges[1].first)
    }

    @Test
    fun `thai quotes hold terminals until the closing quote and keep attributions`() {
        assertRanges(
            "เขาพูดว่า “สวัสดีครับ.”แล้วก็ไป.",
            "เขาพูดว่า “สวัสดีครับ.”",
            "แล้วก็ไป.",
        )
        assertRanges(
            "เขาพูดว่า “สวัสดีครับ.”ผมไปโรงเรียน.",
            "เขาพูดว่า “สวัสดีครับ.”",
            "ผมไปโรงเรียน.",
        )
        assertRanges(
            "เขาบอกว่า “ฉันรักคุณ” และยิ้ม.",
            "เขาบอกว่า “ฉันรักคุณ” และยิ้ม.",
        )
        assertRanges(
            "“สวัสดี!” “ลาก่อน!”",
            "“สวัสดี!”",
            "“ลาก่อน!”",
        )
        assertRanges(
            "“สวัสดี!” เขากล่าว. แล้วก็ไป.",
            "“สวัสดี!” เขากล่าว.",
            "แล้วก็ไป.",
        )
        assertRanges(
            "“สวัสดี!” เขาพูด. “ลาก่อน!” เธอตอบ.",
            "“สวัสดี!” เขาพูด.",
            "“ลาก่อน!” เธอตอบ.",
        )
        assertRanges(
            "“ไปไหน?” เขาถาม.",
            "“ไปไหน?” เขาถาม.",
        )
        assertRanges(
            "“สวัสดีครับ”.“ลาก่อน”.แล้วไป.",
            "“สวัสดีครับ”.",
            "“ลาก่อน”.",
            "แล้วไป.",
        )
        assertRanges(
            "«สวัสดี!» เขากล่าว.",
            "«สวัสดี!» เขากล่าว.",
        )
        assertRanges(
            "«สวัสดี!» แล้วไป.",
            "«สวัสดี!»",
            "แล้วไป.",
        )
        assertRanges(
            "\"สวัสดีครับ!\"แล้วก็ไป.",
            "\"สวัสดีครับ!\"",
            "แล้วก็ไป.",
        )

        val source = "“สวัสดีครับ.”ผมไป."
        assertEquals(
            listOf(source.indexOf('”') + 1, source.length),
            SentenceBoundaries.ends(source),
        )
    }

    @Test
    fun `thai numbers decimals and thai digits do not split`() {
        assertRanges(
            "ราคา 3.14 บาท.ถูกมาก",
            "ราคา 3.14 บาท.",
            "ถูกมาก",
        )
        assertRanges(
            "สัดส่วน ๑.๕ ต่อ ๒.๒๕.",
            "สัดส่วน ๑.๕ ต่อ ๒.๒๕.",
        )
        assertRanges(
            "ความเร็ว 120.5 กม./ชม.ไม่เร็วมาก",
            "ความเร็ว 120.5 กม./ชม.",
            "ไม่เร็วมาก",
        )
        assertRanges(
            "ปี ๑.๕.๒ ผ่านไป.ตอนนี้ปี ๒๕๖๗.",
            "ปี ๑.๕.๒ ผ่านไป.",
            "ตอนนี้ปี ๒๕๖๗.",
        )
    }

    @Test
    fun `thai and latin abbreviations do not split`() {
        assertRanges(
            "ดร.สมชายมาถึงแล้ว.เราไปกันเถอะ",
            "ดร.สมชายมาถึงแล้ว.",
            "เราไปกันเถอะ",
        )
        assertRanges(
            "พ.ศ. 2567 เป็นปีที่ดี.เราจะไปเที่ยว",
            "พ.ศ. 2567 เป็นปีที่ดี.",
            "เราจะไปเที่ยว",
        )
        assertRanges(
            "น.ส.สมหญิง และ ด.ช.สมชาย มาแล้ว.ทุกคนดีใจ",
            "น.ส.สมหญิง และ ด.ช.สมชาย มาแล้ว.",
            "ทุกคนดีใจ",
        )
        assertRanges(
            "เปิดเทอมวันที่ 1 ม.ค. 2568.นักเรียนดีใจมาก",
            "เปิดเทอมวันที่ 1 ม.ค. 2568.",
            "นักเรียนดีใจมาก",
        )
        assertRanges(
            "สอบวันที่ 5 มี.ค. 2568.ผมสอบผ่าน",
            "สอบวันที่ 5 มี.ค. 2568.",
            "ผมสอบผ่าน",
        )
        assertRanges(
            "Mr. Smith มาถึงแล้ว.เราไปกันเถอะ",
            "Mr. Smith มาถึงแล้ว.",
            "เราไปกันเถอะ",
        )
        assertRanges(
            "Dr.สมชายมาถึงแล้ว.เราไปกันเถอะ",
            "Dr.สมชายมาถึงแล้ว.",
            "เราไปกันเถอะ",
        )
        assertRanges(
            "ผมอยู่กทม.ครับ.แล้วเจอกัน",
            "ผมอยู่กทม.ครับ.",
            "แล้วเจอกัน",
        )
        assertRanges(
            "ไป จ.เชียงใหม่.แล้วกลับมา",
            "ไป จ.เชียงใหม่.",
            "แล้วกลับมา",
        )
        assertRanges(
            "ผมไปหาดร.สมชาย.แล้วกลับบ้าน",
            "ผมไปหาดร.สมชาย.",
            "แล้วกลับบ้าน",
        )
        assertRanges(
            "เรียนอยู่ชั้นม.3.แล้วจะสอบ",
            "เรียนอยู่ชั้นม.3.",
            "แล้วจะสอบ",
        )
        // Ordinary consonant-final Thai words are not abbreviations.
        assertRanges(
            "ต้นสน.สูงมาก.ผมชอบ",
            "ต้นสน.",
            "สูงมาก.",
            "ผมชอบ",
        )
    }

    @Test
    fun `thai mixed with latin splits but preserves urls emails and domains`() {
        assertRanges(
            "สวัสดีครับ.Hello world.ผมกลับมาแล้ว.",
            "สวัสดีครับ.",
            "Hello world.",
            "ผมกลับมาแล้ว.",
        )
        assertRanges(
            "ดูที่ https://example.com/lesson?id=2. แล้วกลับมา.",
            "ดูที่ https://example.com/lesson?id=2.",
            "แล้วกลับมา.",
        )
        assertRanges(
            "เว็บ www.example.com น่าสนใจ.ลองเปิดดู",
            "เว็บ www.example.com น่าสนใจ.",
            "ลองเปิดดู",
        )
        assertRanges(
            "ติดต่อ user@example.com.ขอบคุณ",
            "ติดต่อ user@example.com.",
            "ขอบคุณ",
        )
        assertRanges(
            "ดู https://example.com.ดีมาก",
            "ดู https://example.com.",
            "ดีมาก",
        )
        assertRanges(
            "ไปที่example.com.ดีมาก",
            "ไปที่example.com.",
            "ดีมาก",
        )
        assertRanges(
            "ดู https://example.com/a?b=1 นะ",
            "ดู https://example.com/a?b=1 นะ",
        )
    }

    @Test
    fun `newlines and CRLF produce exact thai sentence offsets`() {
        val source = "สวัสดีครับ.\r\nผมชื่อสมชาย!\nยินดีที่ได้รู้จัก"
        val ranges = assertRanges(
            source,
            "สวัสดีครับ.",
            "ผมชื่อสมชาย!",
            "ยินดีที่ได้รู้จัก",
            breakOnNewline = true,
        )
        assertEquals(source.indexOf("ผม"), ranges[1].first)
        assertEquals(source.indexOf("ยินดี"), ranges[2].first)

        assertRanges(
            "บรรทัดหนึ่ง\nบรรทัดสอง",
            "บรรทัดหนึ่ง",
            "บรรทัดสอง",
            breakOnNewline = true,
        )
        // Wrapped OCR lines keep newlines inside one sentence when requested.
        assertRanges(
            "บรรทัดหนึ่ง\nบรรทัดสอง",
            "บรรทัดหนึ่ง\nบรรทัดสอง",
            breakOnNewline = false,
        )
    }

    @Test
    fun `existing latin and cjk boundaries are unchanged`() {
        assertRanges("Hello world. Next sentence!", "Hello world.", "Next sentence!")
        assertRanges("Today is 3.14. Next.", "Today is 3.14.", "Next.")
        assertRanges("Visit example.com! Ready?", "Visit example.com!", "Ready?")
        assertRanges("今日は晴れです。明日は雨です。", "今日は晴れです。", "明日は雨です。")
        assertRanges("Привет! Как дела?", "Привет!", "Как дела?")
    }
}
