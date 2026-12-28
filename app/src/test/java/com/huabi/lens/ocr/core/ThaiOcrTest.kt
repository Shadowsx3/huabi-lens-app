package com.huabi.lens.ocr.core

import android.graphics.Rect
import com.huabi.lens.language.TextOrientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Thai OCR pipeline guards: source-script classification (including combining
 * marks and Thai digits), normalizer/noise handling for short Thai words and
 * marks, unspaced horizontal grouping, and vertical-tag exclusion.
 */
@RunWith(RobolectricTestRunner::class)
class ThaiOcrTest {

    private fun region(
        text: String,
        left: Int = 0,
        top: Int = 0,
        right: Int = left + 20 * text.length.coerceAtLeast(1),
        bottom: Int = top + 40,
        orientation: TextOrientation = TextOrientation.HORIZONTAL,
        confidence: Float = 0.9f,
        withChars: Boolean = false,
    ): RecognizedRegion {
        val box = OcrBox.upright(Rect(left, top, right, bottom))
        val chars = if (!withChars) emptyList() else text.mapIndexed { i, c ->
            CharBox(
                c.toString(),
                OcrBox.upright(Rect(left + i * 20, top, left + (i + 1) * 20, bottom)),
                i,
            )
        }
        val line = RecognizedLine(
            text = text,
            box = box,
            orientation = orientation,
            chars = chars,
            confidence = confidence,
        )
        return RecognizedRegion(
            text = text,
            box = box,
            orientation = orientation,
            confidence = confidence,
            lines = listOf(line),
            origin = RegionOrigin.LINE,
        )
    }

    private val thaiTags = listOf("th", "th-TH", "TH", "th_TH")

    @Test
    fun sourceScript_acceptsThaiLettersMarksDigitsAndPunctuationForAllTags() {
        val chars = listOf(
            'ก', 'ข', 'ค', 'ง', 'จ', 'ต', 'น', 'บ', 'ป', 'ผ', 'พ', 'ม', 'ย', 'ร', 'ล', 'ว', 'ส', 'ห', 'อ',
            'เ', 'แ', 'โ', 'ใ', 'ไ', 'ะ', 'า', 'ำ',
            // combining vowels / tone marks named in the pipeline audit
            'ั', 'ิ', 'ี', 'ึ', 'ื', 'ุ', 'ู', 'ฺ', '็', '่', '้', '๊', '๋', '์', 'ํ', '๎',
            'ฯ', 'ๆ', '๏', '๐', '๑', '๒', '๓', '๔', '๕', '๖', '๗', '๘', '๙', '฿', '๚', '๛',
        )
        for (tag in thaiTags) {
            for (c in chars) {
                assertTrue("$tag should treat U+${c.code.toString(16)} as source script", LayoutAnalyzer.isSourceLangChar(c, tag))
            }
            assertFalse("$tag rejects Latin", LayoutAnalyzer.isSourceLangChar('A', tag))
            assertFalse("$tag rejects kana", LayoutAnalyzer.isSourceLangChar('あ', tag))
        }
    }

    @Test
    fun meaningfulContent_keepsThaiWordsDigitsAndLatinButDropsMarkOnlyFragments() {
        for (tag in thaiTags) {
            assertTrue(LayoutAnalyzer.hasMeaningfulContent("กิ่งไม้", tag))
            assertTrue("Thai digits", LayoutAnalyzer.hasMeaningfulContent("๑๒๓", tag))
            assertTrue("single Thai base", LayoutAnalyzer.hasMeaningfulContent("ก", tag))
            assertTrue("Latin UI alongside Thai", LayoutAnalyzer.hasMeaningfulContent("HP 250", tag))
            assertTrue("Latin word", LayoutAnalyzer.hasMeaningfulContent("ABC", tag))
            assertFalse("pure punctuation icon", LayoutAnalyzer.hasMeaningfulContent("###", tag))
            assertFalse("lone Thai combining mark", LayoutAnalyzer.hasMeaningfulContent("่", tag))
            assertFalse("stack of Thai marks only", LayoutAnalyzer.hasMeaningfulContent("ั้", tag))
        }
    }

    @Test
    fun normalizer_preservesThaiMarksDigitsAndMixedText() {
        val text = "ปีใหม่ ๒๕๖๗ ราคา 100 บาท"
        for (tag in thaiTags) {
            val out = RecognizedTextNormalizer.normalize(listOf(region(text, withChars = true)), tag)
            assertEquals(1, out.size)
            assertEquals(text, out[0].text)
            assertEquals(text, out[0].lines[0].text)
            assertEquals(text.length, out[0].lines[0].chars.size)
            // Marks and Thai digits are untouched in the char tier too.
            assertEquals('ี', out[0].lines[0].chars[text.indexOf('ี')].text[0])
            assertEquals('๒', out[0].lines[0].chars[text.indexOf('๒')].text[0])
        }
    }

    @Test
    fun normalizer_keepsShortThaiWordEvenAtLowConfidence_butDropsLoneMark() {
        for (tag in thaiTags) {
            val shortWord = RecognizedTextNormalizer.normalize(
                listOf(region("ที่", confidence = 0.2f)), tag,
            )
            assertEquals("short Thai word survives the low-confidence filter", 1, shortWord.size)
            assertEquals("ที่", shortWord[0].text)

            val singleBase = RecognizedTextNormalizer.normalize(
                listOf(region("ก", confidence = 0.2f)), tag,
            )
            assertEquals("single Thai base letter survives", 1, singleBase.size)

            val loneMark = RecognizedTextNormalizer.normalize(
                listOf(region("่", confidence = 0.2f)), tag,
            )
            assertTrue("lone Thai tone mark is noise", loneMark.isEmpty())
        }
    }

    @Test
    fun repair_leavesThaiTextUnchanged() {
        assertEquals("กิ่งไม้", OcrTextRepair.repairKnownJapanese("กิ่งไม้"))
        assertEquals("ราคา 100 บาท", OcrTextRepair.repairKnownJapanese("ราคา 100 บาท"))
        assertEquals(0, OcrTextRepair.leadingCursorDropCount("กิ่งไม้"))
        // A Thai line starting with a Thai consonant is never a Japanese cursor.
        assertEquals(0, OcrTextRepair.leadingCursorDropCount("ดอย"))
    }

    @Test
    fun analyze_joinsWrappedThaiLinesWithoutSpaces() {
        val l1 = region("ภาษาไทยเป็นภาษา", left = 100, top = 100, right = 500, bottom = 140)
        val l2 = region("ที่สวยงามมาก", left = 100, top = 146, right = 420, bottom = 186)
        for (tag in listOf("th", "th-TH")) {
            val groups = LayoutAnalyzer.analyze(listOf(l1, l2), tag, screenshotWidthInRegionSpace = 1000f)
            assertEquals("Thai wrapped lines form one paragraph", 1, groups.size)
            assertEquals("ภาษาไทยเป็นภาษาที่สวยงามมาก", groups[0].text)
            assertEquals(TextOrientation.HORIZONTAL, groups[0].orientation)
            assertEquals(listOf("ภาษาไทยเป็นภาษา", "ที่สวยงามมาก"), groups[0].lines.map { it.text })
        }
    }

    @Test
    fun analyze_treatsVerticalTaggedThaiAsHorizontal() {
        val v = region(
            "สวัสดี",
            left = 200, top = 100, right = 260, bottom = 420,
            orientation = TextOrientation.VERTICAL,
        )
        for (tag in thaiTags) {
            val groups = LayoutAnalyzer.analyze(listOf(v), tag, screenshotWidthInRegionSpace = 0f)
            assertEquals("vertical-tagged Thai is kept", 1, groups.size)
            assertEquals(TextOrientation.HORIZONTAL, groups[0].orientation)
            assertEquals(TextOrientation.HORIZONTAL, groups[0].lines[0].orientation)
            assertEquals("สวัสดี", groups[0].text)
        }
    }

    @Test
    fun flowGraph_linksThaiLinesWithDifferentMarkStacks() {
        // Same font size, but the second line's stacked tone/vowel marks make
        // its glyph-tight box 1.875× taller than the first. Raw box ratio alone
        // exceeds linkScaleCap (1.65); the Thai coverage estimate (40/0.94 vs
        // 75/1.24 ≈ 1.42) keeps the two lines in one paragraph.
        val l1 = region("สวัสดีครับ", left = 100, top = 100, right = 500, bottom = 140)
        val l2 = region("ที่นี่มีแต่ความสุข", left = 100, top = 145, right = 460, bottom = 220)
        val ctx = GroupingContext(
            sourceLang = "th-TH",
            screenshotWidthInRegionSpace = 1000f,
            rtl = false,
            spacedScript = false,
            logDecisions = false,
        )
        val groups = FlowGraphStrategy().group(listOf(l1, l2), ctx)
        assertEquals("Thai lines with different mark stacks stay one block", 1, groups.size)
        assertEquals(2, groups[0].regions.size)
    }

    @Test
    fun flowGraph_directCallWithThaiVerticalTagUsesHorizontalPath() {
        val v = region(
            "ภาษาไทย",
            left = 200, top = 100, right = 260, bottom = 420,
            orientation = TextOrientation.VERTICAL,
        )
        val ctx = GroupingContext(
            sourceLang = "th",
            screenshotWidthInRegionSpace = 0f,
            rtl = false,
            spacedScript = false,
            logDecisions = false,
        )
        val groups = FlowGraphStrategy().group(listOf(v), ctx)
        assertEquals(1, groups.size)
        assertEquals(TextOrientation.HORIZONTAL, groups[0].regions[0].orientation)
        assertEquals(TextOrientation.HORIZONTAL, groups[0].regions[0].lines[0].orientation)
    }

    @Test
    fun textFlowCue_thaiTerminatorsAndCaselessScript() {
        assertTrue(LayoutAnalyzer.textFlowCue("บทที่ ๑๚").endsTerminal)
        assertTrue(LayoutAnalyzer.textFlowCue("จบบท๛").endsTerminal)
        assertFalse(
            "Thai letters are caseless, so a Latin acronym does not make an all-caps heading",
            LayoutAnalyzer.textFlowCue("สวัสดี ABC").isAllCaps,
        )
        assertFalse(LayoutAnalyzer.textFlowCue("สวัสดีครับ").isAllCaps)
        assertTrue(LayoutAnalyzer.textFlowCue("ABC DEF").isAllCaps)
    }
}
