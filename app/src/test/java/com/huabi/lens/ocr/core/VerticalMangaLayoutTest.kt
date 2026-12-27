package com.huabi.lens.ocr.core

import android.graphics.Rect
import com.huabi.lens.language.TextOrientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VerticalMangaLayoutTest {

    private fun vertical(
        text: String,
        l: Int, t: Int, r: Int, b: Int,
        confidence: Float = 0.9f,
    ): RecognizedRegion {
        val rect = Rect(l, t, r, b)
        val box = OcrBox.upright(rect)
        return RecognizedRegion(
            text = text,
            box = box,
            orientation = TextOrientation.VERTICAL,
            confidence = confidence,
            lines = listOf(RecognizedLine(text, box, TextOrientation.VERTICAL)),
            origin = RegionOrigin.LINE,
        )
    }

    private fun verticalWithChars(
        text: String,
        l: Int, t: Int, r: Int, b: Int,
        cell: Int,
    ): RecognizedRegion {
        val rect = Rect(l, t, r, b)
        val box = OcrBox.upright(rect)
        val chars = text.mapIndexed { i, c ->
            CharBox(c.toString(), OcrBox.upright(Rect(l, t + i * cell, r, t + i * cell + cell - 2)), i)
        }
        return RecognizedRegion(
            text = text,
            box = box,
            orientation = TextOrientation.VERTICAL,
            confidence = 0.9f,
            lines = listOf(RecognizedLine(text, box, TextOrientation.VERTICAL, chars = chars)),
            origin = RegionOrigin.LINE,
        )
    }

    @Test
    fun readingOrder_columnsRightToLeft_andFragmentsTopToBottom() {
        val boxes = listOf(
            Rect(40, 100, 70, 300),   // left column
            Rect(300, 80, 330, 280),  // right column
            Rect(300, 300, 330, 420), // continuation fragment of right column
            Rect(170, 120, 200, 260), // middle column
        )
        val order = VerticalMangaLayout.readingOrderIndices(boxes)
        assertEquals(listOf(1, 2, 3, 0), order)
    }

    @Test
    fun groupColumns_joinsAdjacentBubbleColumns_butNotDifferentBubbles() {
        val right = vertical("今日はね", 300, 100, 330, 320)
        val left = vertical("元気だよ", 270, 100, 300, 250)
        val otherBubble = vertical("またね", 80, 100, 110, 300)
        val groups = VerticalMangaLayout.groupColumns(listOf(otherBubble, left, right), "ja")
        assertEquals(2, groups.size)
        val bubble = groups.first { g -> g.regions.any { it.text == "今日はね" } }
        assertEquals(listOf("今日はね", "元気だよ"), bubble.regions.map { it.text })
        // Right column first (right-to-left), left bubble next.
        assertEquals("今日はね", groups[0].regions.first().text)
        assertEquals("またね", groups[1].regions.first().text)
    }

    @Test
    fun groupColumns_doesNotJoinVerticallyUnrelatedOrDistantColumns() {
        val top = vertical("上", 300, 100, 330, 260)
        val bottom = vertical("下", 300, 700, 330, 860)
        val far = vertical("遠", 40, 100, 70, 260)
        val groups = VerticalMangaLayout.groupColumns(listOf(top, bottom, far), "ja")
        assertEquals(3, groups.size)
        assertTrue(groups.all { it.regions.size == 1 })
    }

    @Test
    fun groupColumns_excludesSmallFuriganaColumnBesideKanji() {
        // いなか sits to the right of 田舎なのん?, half width, shorter.
        val base = vertical("田舎なのん?", 372, 731, 396, 874)
        val ruby = vertical("いなか", 396, 760, 408, 800)
        val groups = VerticalMangaLayout.groupColumns(listOf(base, ruby), "ja")
        assertEquals(1, groups.size)
        val texts = groups.flatMap { it.regions }.map { it.text }
        assertEquals(listOf("田舎なのん?"), texts)
        assertFalse(texts.any { it.contains("いなか") })
        assertTrue(VerticalMangaLayout.isFuriganaColumn(ruby, base))
    }

    @Test
    fun isFuriganaColumn_rejectsFullSizeKanaBodyColumn() {
        val base = verticalWithChars("仲良くなるさ", 616, 455, 642, 601, cell = 24)
        val body = verticalWithChars("すぐに", 651, 457, 667, 553, cell = 32)
        assertFalse(VerticalMangaLayout.isFuriganaColumn(body, base))
    }

    @Test
    fun filterVerticalRegions_rejectsHallucinatedGarbage_andKeepsValidKana() {
        val lowConf = vertical("あ", 100, 100, 120, 130, confidence = 0.32f)
        val nonSource = vertical("abc", 100, 100, 120, 180, confidence = 0.9f)
        val runaway = vertical("あいうえおかきくけこさしすせそ", 100, 100, 120, 140, confidence = 0.9f)
        val valid = vertical("ちょっとー？", 200, 100, 230, 330, confidence = 0.82f)
        val kept = VerticalMangaLayout.filterVerticalRegions(
            listOf(lowConf, nonSource, runaway, valid), "ja",
        )
        assertEquals(listOf("ちょっとー？"), kept.map { it.text })
    }

    @Test
    fun layoutAnalyze_filtersLowConfidenceVertical_andReadsRightToLeft() {
        val garbage = vertical("あ", 520, 200, 540, 230, confidence = 0.3f)
        val right = vertical("いち", 500, 220, 540, 520, confidence = 0.9f)
        val left = vertical("にい", 100, 100, 140, 400, confidence = 0.9f)
        val groups = LayoutAnalyzer.analyze(
            listOf(left, garbage, right),
            sourceLang = "ja",
            screenshotWidthInRegionSpace = 0f,
        )
        assertEquals(listOf("いち", "にい"), groups.map { it.text })
        assertTrue(groups.all { it.orientation == TextOrientation.VERTICAL })
    }

    @Test
    fun layoutAnalyze_joinsAdjacentVerticalBubbleColumns_rightToLeft() {
        val right = vertical("今日はね", 300, 100, 330, 320)
        val left = vertical("元気だよ", 270, 100, 300, 250)
        val groups = LayoutAnalyzer.analyze(
            listOf(left, right), sourceLang = "ja", screenshotWidthInRegionSpace = 0f,
        )
        assertEquals(1, groups.size)
        assertEquals(listOf("今日はね", "元気だよ"), groups[0].lines.map { it.text })
        assertEquals("今日はね元気だよ", groups[0].text)
    }
}
