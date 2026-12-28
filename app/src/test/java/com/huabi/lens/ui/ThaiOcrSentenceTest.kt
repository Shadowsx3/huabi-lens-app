package com.huabi.lens.ui

import android.graphics.Rect
import com.huabi.lens.OcrManager
import com.huabi.lens.language.TextOrientation
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.ui.reader.ReaderOcrLineBox
import com.huabi.lens.ui.reader.ReaderOcrPage
import com.huabi.lens.ui.reader.ReaderOcrRect
import com.huabi.lens.ui.reader.ReaderOcrSentence
import com.huabi.lens.ui.reader.ReaderOcrWordBox
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Thai sentence cutting for OCR groups and Reader OCR pages: Thai terminal
 * punctuation (including a Latin period directly followed by Thai text),
 * Thai section marks, dotted Thai abbreviations, decimals, unspaced multi-line
 * joining and menu-row splitting.
 */
@RunWith(RobolectricTestRunner::class)
class ThaiOcrSentenceTest {

    private fun line(
        text: String,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        groupText: String,
        groupIndex: Int = 0,
        orientation: TextOrientation = TextOrientation.HORIZONTAL,
    ) = OcrManager.OcrLine(
        text = text,
        bounds = Rect(left, top, right, bottom),
        groupIndex = groupIndex,
        groupText = groupText,
        orientation = orientation,
    )

    private fun cut(text: String, wordIdx: Int): String {
        val l = line(text, 10, 10, 600, 40, text)
        return OcrSentenceCutter.cut(text, l, wordIdx, listOf(l))
    }

    private fun rect(l: Float, t: Float, r: Float, b: Float) = ReaderOcrRect(l, t, r, b)

    private fun word(text: String, rect: ReaderOcrRect): ReaderOcrWordBox = ReaderOcrWordBox(
        text = text,
        lookupForm = text,
        reading = "",
        token = TokenSpan(surface = text, lookupForm = text, reading = null),
        rect = rect,
    )

    private fun readerLine(
        text: String,
        rect: ReaderOcrRect,
        words: List<ReaderOcrWordBox>,
        groupIndex: Int = 0,
        vertical: Boolean = false,
    ) = ReaderOcrLineBox(
        text = text, rect = rect, vertical = vertical, words = words, groupIndex = groupIndex,
    )

    private fun page(vararg lines: ReaderOcrLineBox) = ReaderOcrPage(
        pageIndex = 0, imageWidth = 1000, imageHeight = 1500, lines = lines.toList(),
    )

    @Test
    fun `thai period without following space splits sentences`() {
        val text = "สวัสดีครับ.ผมชื่อสมชาย"
        assertEquals("สวัสดีครับ.", cut(text, 0))
        assertEquals("ผมชื่อสมชาย", cut(text, 12))
    }

    @Test
    fun `thai question and exclamation split with or without spaces`() {
        val text = "ไปไหน?จะไปตลาด!ดีไหม"
        assertEquals("ไปไหน?", cut(text, 0))
        assertEquals("จะไปตลาด!", cut(text, 8))
        assertEquals("ดีไหม", cut(text, 17))
    }

    @Test
    fun `thai section terminators ๚ and ๛ split sentences`() {
        val text = "บทหนึ่ง๚บทสอง๛บทสาม"
        assertEquals("บทหนึ่ง๚", cut(text, 0))
        assertEquals("บทสอง๛", cut(text, 8))
        assertEquals("บทสาม", cut(text, 15))
    }

    @Test
    fun `dotted thai abbreviations and dates do not split`() {
        val date = "วันที่ ๑ ม.ค. ๒๕๖๗ เขาไปตลาด"
        assertEquals(date, cut(date, 3))
        val era = "พ.ศ. 2567 เป็นปีที่ดี"
        assertEquals(era, cut(era, 10))
        val district = "จ.เชียงใหม่"
        assertEquals(district, cut(district, 3))
        val months = "มี.ค. เม.ย. พ.ค."
        assertEquals(months, cut(months, 0))
    }

    @Test
    fun `thai abbreviations do not stop real sentence periods from splitting`() {
        val text = "เขาไปตลาด.ฉันไปโรงเรียน.พ่ออยู่บ้าน"
        assertEquals("เขาไปตลาด.", cut(text, 0))
        assertEquals("ฉันไปโรงเรียน.", cut(text, 11))
        assertEquals("พ่ออยู่บ้าน", cut(text, 24))
    }

    @Test
    fun `thai and arabic decimals do not split sentences`() {
        val text = "ราคา 3.14 บาท และ ๓.๑๔ บาท"
        assertEquals(text, cut(text, 8))
        val two = "ราคา 3.14 บาท.ส่งฟรี"
        assertEquals("ราคา 3.14 บาท.", cut(two, 8))
        assertEquals("ส่งฟรี", cut(two, 18))
    }

    @Test
    fun `wrapped thai paragraph lines without spaces stay one sentence`() {
        val text = "ภาษาไทยเป็นภาษาที่สวยงามมาก"
        val l1 = line("ภาษาไทยเป็นภาษา", 20, 100, 300, 124, text)
        val l2 = line("ที่สวยงามมาก", 20, 128, 220, 152, text)
        assertEquals(text, OcrSentenceCutter.cut(text, l2, 0, listOf(l1, l2)))
    }

    @Test
    fun `thai menu rows split into separate sentences`() {
        val text = "เริ่มเกมตั้งค่าตัวละคร"
        val row1 = line("เริ่มเกม", 100, 100, 220, 124, text)
        val row2 = line("ตั้งค่าตัวละคร", 80, 128, 300, 152, text)
        val lines = listOf(row1, row2)
        assertEquals("เริ่มเกม", OcrSentenceCutter.cut(text, row1, 0, lines))
        assertEquals("ตั้งค่าตัวละคร", OcrSentenceCutter.cut(text, row2, 0, lines))
    }

    @Test
    fun `thai row ending in connective keeps the next row attached`() {
        val text = "เขากินข้าวและดื่มน้ำ"
        val l1 = line("เขากินข้าวและ", 20, 100, 260, 124, text)
        val l2 = line("ดื่มน้ำ", 200, 128, 300, 152, text)
        assertEquals(text, OcrSentenceCutter.cut(text, l2, 0, listOf(l1, l2)))
    }

    @Test
    fun `reader joins thai lines without spaces and cuts thai sentence punctuation`() {
        val l1Rect = rect(40f, 100f, 460f, 150f)
        val l2Rect = rect(40f, 160f, 250f, 210f)
        val l1 = readerLine(
            "สวัสดีครับ.ผมชื่อ",
            l1Rect,
            listOf(word("สวัสดี", rect(40f, 100f, 140f, 150f))),
        )
        val l2 = readerLine(
            "สมชาย",
            l2Rect,
            listOf(word("สมชาย", rect(40f, 160f, 150f, 210f))),
        )
        val p = page(l1, l2)
        assertEquals(
            "Thai wrapped lines must join directly, not with a Latin space",
            "สวัสดีครับ.ผมชื่อสมชาย",
            ReaderOcrSentence.groupText(listOf(l1, l2)),
        )
        assertEquals("สวัสดีครับ.", ReaderOcrSentence.sentenceFor(p, l1.words.first()))
        assertEquals("ผมชื่อสมชาย", ReaderOcrSentence.sentenceFor(p, l2.words.first()))
    }

    @Test
    fun `reader thai section mark ends a sentence and Thai menu rows stay apart`() {
        val l1 = readerLine(
            "สวัสดีครับ",
            rect(120f, 200f, 300f, 240f),
            listOf(word("สวัสดี", rect(120f, 200f, 220f, 240f))),
        )
        val l2 = readerLine(
            "ขอบคุณครับ",
            rect(100f, 270f, 340f, 310f),
            listOf(word("ขอบคุณ", rect(100f, 270f, 230f, 310f))),
        )
        val p = page(l1, l2)
        assertEquals("สวัสดีครับ", ReaderOcrSentence.sentenceFor(p, l1.words.first()))
        assertEquals("ขอบคุณครับ", ReaderOcrSentence.sentenceFor(p, l2.words.first()))
    }

    @Test
    fun `mixed thai latin digits sentence cuts correctly`() {
        val text = "ราคา 100 บาท (USD 3.50).สนใจโทร 08-1234-5678"
        assertEquals("ราคา 100 บาท (USD 3.50).", cut(text, 0))
        assertEquals("สนใจโทร 08-1234-5678", cut(text, 36))
    }
}
