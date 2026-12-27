package com.huabi.lens.chinese

import android.graphics.Rect
import com.huabi.lens.OcrManager
import com.huabi.lens.language.TextOrientation
import com.huabi.lens.ocr.core.CharClassCoverage
import com.huabi.lens.ocr.core.LayoutAnalyzer
import com.huabi.lens.ocr.core.OcrBox
import com.huabi.lens.ocr.core.RecognizedLine
import com.huabi.lens.ocr.core.RecognizedRegion
import com.huabi.lens.ocr.core.RecognizedTextNormalizer
import com.huabi.lens.ocr.core.RegionOrigin
import com.huabi.lens.ocr.core.VerticalMangaLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Chinese OCR layout and detection: script coverage for all zh tags, vertical
 * RTL manga columns for Simplified/Traditional text, horizontal line grouping
 * without spaces, ML Kit vertical/horizontal orientation detection and
 * punctuation-aware coverage/normalization.
 */
@RunWith(RobolectricTestRunner::class)
class ChineseOcrLayoutTest {

    private fun region(
        text: String,
        rect: Rect,
        orientation: TextOrientation = TextOrientation.HORIZONTAL,
        confidence: Float = 0.9f,
    ): RecognizedRegion {
        val box = OcrBox.upright(rect)
        return RecognizedRegion(
            text = text,
            box = box,
            orientation = orientation,
            confidence = confidence,
            lines = listOf(RecognizedLine(text, box, orientation)),
            origin = RegionOrigin.LINE,
        )
    }

    private fun vertical(text: String, l: Int, t: Int, r: Int, b: Int, confidence: Float = 0.9f) =
        region(text, Rect(l, t, r, b), TextOrientation.VERTICAL, confidence)

    private fun horizontal(text: String, l: Int, t: Int, r: Int, b: Int) =
        region(text, Rect(l, t, r, b), TextOrientation.HORIZONTAL)

    @Test
    fun sourceScriptAcceptsEveryChineseTagAndHanVariant() {
        val tags = listOf(
            "zh", "zh-CN", "zh-Hans", "zh-Hant", "zh-TW", "zh-HK",
            "zh-Hant-TW", "zh_Hans_CN", "zh-CHT", "ZH", "cmn-Hant-TW", "yue-HK",
        )
        for (tag in tags) {
            assertTrue("Traditional 學 for $tag", LayoutAnalyzer.isSourceLangChar('學', tag))
            assertTrue("Simplified 学 for $tag", LayoutAnalyzer.isSourceLangChar('学', tag))
            assertTrue("Ext A 㐀 for $tag", LayoutAnalyzer.isSourceLangChar('㐀', tag))
            assertTrue("Compat 豈 for $tag", LayoutAnalyzer.isSourceLangChar('\uF900', tag))
            assertTrue("Ideographic zero 〇 for $tag", LayoutAnalyzer.isSourceLangChar('〇', tag))
            assertTrue("Iteration mark 々 for $tag", LayoutAnalyzer.isSourceLangChar('々', tag))
            assertFalse("Latin A is not Chinese for $tag", LayoutAnalyzer.isSourceLangChar('A', tag))
            assertFalse("Kana あ is not Chinese for $tag", LayoutAnalyzer.isSourceLangChar('あ', tag))
        }
        assertTrue(OcrManager.isSourceLangChar('圖', "zh-Hant"))
        assertTrue(OcrManager.isSourceLangChar('〇', "zh-CN"))
        assertTrue(LayoutAnalyzer.isSourceLangChar('あ', "ja"))
        assertTrue(LayoutAnalyzer.isSourceLangChar('〇', "ja"))
        assertFalse(LayoutAnalyzer.isSourceLangChar('A', "ja"))
    }

    @Test
    fun verticalChineseColumnsReadRightToLeftAndGroupByBubble() {
        val right = vertical("今天天氣很好", 300, 60, 330, 260)
        val middle = vertical("我們去公園", 268, 60, 298, 220)
        val left = vertical("好不好？", 236, 60, 266, 180)
        val other = vertical("再見", 40, 60, 70, 200)
        val groups = VerticalMangaLayout.groupColumns(listOf(other, left, middle, right), "zh-Hant")
        assertEquals(2, groups.size)
        assertEquals(
            listOf("今天天氣很好", "我們去公園", "好不好？"),
            groups[0].regions.map { it.text },
        )
        assertEquals("再見", groups[1].regions.first().text)

        assertEquals(
            listOf(1, 2, 0),
            VerticalMangaLayout.readingOrderIndices(
                listOf(
                    Rect(236, 60, 266, 180),
                    Rect(300, 60, 330, 260),
                    Rect(268, 60, 298, 220),
                ),
            ),
        )
    }

    @Test
    fun verticalChinesePunctuationAndMixedKanaColumnsSurviveFiltering() {
        val ellipsis = vertical("……", 100, 100, 124, 140)
        val dashes = vertical("\u2014\u2014", 140, 100, 164, 140)
        val mixed = vertical("我們去カラオケ", 200, 100, 228, 260)
        val latin = vertical("abc", 300, 100, 324, 180)
        assertFalse(VerticalMangaLayout.isGarbageVertical(ellipsis, "zh-Hant"))
        assertFalse(VerticalMangaLayout.isGarbageVertical(dashes, "zh-TW"))
        assertFalse(VerticalMangaLayout.isGarbageVertical(mixed, "zh-Hant"))
        assertTrue(VerticalMangaLayout.isGarbageVertical(latin, "zh-Hant"))
        assertEquals(
            listOf(ellipsis, dashes, mixed),
            VerticalMangaLayout.filterVerticalRegions(listOf(ellipsis, dashes, mixed, latin), "zh-Hant"),
        )
    }

    @Test
    fun orientationDetectsVerticalMangaAnglesAndTallChineseColumns() {
        // Right-to-left manga columns can report 90, -90 or unsigned 270.
        assertEquals(TextOrientation.VERTICAL, OcrManager.orientationFor(90f, 20, 200, "今天天氣"))
        assertEquals(TextOrientation.VERTICAL, OcrManager.orientationFor(-90f, 20, 200, "今天天氣"))
        assertEquals(TextOrientation.VERTICAL, OcrManager.orientationFor(270f, 20, 40, "中"))
        // Horizontal Chinese lines, including mixed kana/hanzi.
        assertEquals(TextOrientation.HORIZONTAL, OcrManager.orientationFor(0f, 200, 40, "今天天氣很好"))
        assertEquals(TextOrientation.HORIZONTAL, OcrManager.orientationFor(0f, 200, 50, "日本語とカタカナ"))
        // Tall multi-glyph column vs single glyph thresholds.
        assertEquals(TextOrientation.VERTICAL, OcrManager.orientationFor(0f, 30, 150, "今天天氣很好"))
        assertEquals(TextOrientation.VERTICAL, OcrManager.orientationFor(0f, 24, 160, "日本語とカタカナ"))
        assertEquals(TextOrientation.HORIZONTAL, OcrManager.orientationFor(0f, 40, 44, "中"))
        assertEquals(TextOrientation.VERTICAL, OcrManager.orientationFor(0f, 30, 42, "中"))
        // A single Extension B ideograph counts as one CJK glyph.
        assertEquals(TextOrientation.VERTICAL, OcrManager.orientationFor(0f, 24, 120, "\uD842\uDFB7"))
        assertEquals(TextOrientation.HORIZONTAL, OcrManager.orientationFor(null, 0, 0, "中文"))
        assertEquals(TextOrientation.HORIZONTAL, OcrManager.orientationFor(90f, 0, 0, "   "))
    }

    @Test
    fun analyzeJoinsTraditionalHorizontalParagraphWithoutSpaces() {
        val groups = LayoutAnalyzer.analyze(
            listOf(
                horizontal("今天天氣很好我們去", 100, 100, 400, 140),
                horizontal("公園散步吧。", 100, 150, 280, 190),
            ),
            sourceLang = "zh-Hant",
            screenshotWidthInRegionSpace = 0f,
        )
        val group = groups.single()
        assertEquals("今天天氣很好我們去公園散步吧。", group.text)
        assertEquals(listOf(0, 9), group.lines.map { it.textStart })

        val simplified = LayoutAnalyzer.analyze(
            listOf(
                horizontal("今天天气很好我们去", 100, 100, 400, 140),
                horizontal("公园散步吧。", 100, 150, 280, 190),
            ),
            sourceLang = "zh-CN",
            screenshotWidthInRegionSpace = 0f,
        ).single()
        assertEquals("今天天气很好我们去公园散步吧。", simplified.text)
    }

    @Test
    fun analyzeOrdersVerticalChineseColumnsRightToLeftBeforeHorizontalCaption() {
        val colRight = region("今天天氣", Rect(300, 100, 340, 400), TextOrientation.VERTICAL)
        val colLeft = region("我們去公園", Rect(40, 100, 80, 400), TextOrientation.VERTICAL)
        val caption = horizontal("夜裡的街道", 100, 500, 400, 540)
        val groups = LayoutAnalyzer.analyze(
            listOf(caption, colLeft, colRight),
            sourceLang = "zh-Hant",
            screenshotWidthInRegionSpace = 0f,
        )
        assertEquals(listOf("今天天氣", "我們去公園", "夜裡的街道"), groups.map { it.text })
    }

    @Test
    fun coveragePredictsChinesePunctuationIdeographicZeroAndIterationMark() {
        assertNotNull(CharClassCoverage.lineCoverage("《紅樓夢》"))
        assertNotNull(CharClassCoverage.lineCoverage("〈春江花月夜〉"))
        assertNotNull(CharClassCoverage.lineCoverage("二〇二四年"))
        assertNotNull(CharClassCoverage.lineCoverage("人々の生活"))
        assertNotNull(CharClassCoverage.columnCoverage("《紅樓夢》"))
        assertNotNull(CharClassCoverage.columnCoverage("人々"))
    }

    @Test
    fun normalizerKeepsChineseBookTitleMarksAndDropsLoneBracketRegion() {
        val kept = region("《紅樓夢》很好看。 ", Rect(0, 0, 300, 40))
        val lone = region("《", Rect(0, 60, 20, 100))
        val bare = region("   ", Rect(0, 120, 20, 160))
        val normalized = RecognizedTextNormalizer.normalize(listOf(kept, lone, bare), "zh-Hant")
        assertEquals(listOf("《紅樓夢》很好看。"), normalized.map { it.text })
    }
}
