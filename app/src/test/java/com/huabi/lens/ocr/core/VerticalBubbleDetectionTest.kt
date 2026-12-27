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
 * Synthetic multi-column vertical manga bubbles. Each case mirrors one way the
 * report screenshot's columns can vanish or reorder:
 *  - right-to-left column order must survive top-edge jitter and stacked bubbles;
 *  - a 3-6 column bubble must keep every column and join them in RTL order;
 *  - full-size kana-heavy dialogue columns must not be demoted as furigana just
 *    because a neighboring kanji column has a wider box;
 *  - a genuinely small kana ruby column beside its base is still removed.
 */
@RunWith(RobolectricTestRunner::class)
class VerticalBubbleDetectionTest {

    private fun vertical(
        text: String,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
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

    /**
     * Vertical region with a Paddle-shaped char tier: each character box spans
     * the full line width and tiles contiguously along Y (so GlyphScale rejects
     * the tier as synthesized). [pitch] is the Y start-to-start advance.
     */
    private fun verticalWithEvenChars(
        text: String,
        l: Int,
        t: Int,
        r: Int,
        pitch: Int,
        confidence: Float = 0.9f,
    ): RecognizedRegion {
        val n = text.filter { !it.isWhitespace() }.length
        val b = t + pitch * n
        val rect = Rect(l, t, r, b)
        val box = OcrBox.upright(rect)
        val chars = text.filter { !it.isWhitespace() }.mapIndexed { i, c ->
            CharBox(c.toString(), OcrBox.upright(Rect(l, t + i * pitch, r, t + (i + 1) * pitch)), i)
        }
        return RecognizedRegion(
            text = text,
            box = box,
            orientation = TextOrientation.VERTICAL,
            confidence = confidence,
            lines = listOf(RecognizedLine(text, box, TextOrientation.VERTICAL, chars = chars)),
            origin = RegionOrigin.LINE,
        )
    }

    private fun paddleVertical(text: String, l: Int, t: Int, r: Int, pitch: Int): RecognizedRegion =
        verticalWithEvenChars(text, l, t, r, pitch)

    @Test
    fun multiColumnBubble_readsRightToLeftEvenWithTopJitter() {
        // Three columns of one bubble: the right column starts 30 px lower
        // than the middle one. Reading order is RTL by column, not by top.
        val right = vertical("おおよそ女性に", 300, 130, 330, 420)
        val middle = vertical("モテる要素が", 252, 100, 282, 360)
        val left = vertical("無いから", 204, 115, 234, 330)
        val groups = VerticalMangaLayout.groupColumns(listOf(left, right, middle), "ja")
        assertEquals(1, groups.size)
        assertEquals(
            listOf("おおよそ女性に", "モテる要素が", "無いから"),
            groups.single().regions.map { it.text },
        )
    }

    @Test
    fun sideBySideBubblesWithTopJitter_readRightBubbleFirst() {
        // Two separate bubbles on the same row: the left bubble's top edge is
        // higher, but vertical Japanese still reads the right bubble first.
        val right = vertical("右の台詞", 300, 140, 330, 320)
        val left = vertical("左の台詞", 100, 100, 130, 280)
        val groups = VerticalMangaLayout.groupColumns(listOf(left, right), "ja")
        assertEquals(2, groups.size)
        assertEquals(listOf("右の台詞", "左の台詞"), groups.map { it.regions.single().text })
    }

    @Test
    fun stackedBubblesInOneColumn_readTopToBottomBeforeNextLeftColumn() {
        // Two bubbles stacked in the same column band (x=300..330, gap 270 px)
        // plus an unrelated left bubble starting slightly lower than the top
        // right bubble. Right column reads top-to-bottom, then the left one.
        val topRight = vertical("上だよ", 300, 100, 330, 250)
        val bottomRight = vertical("下だよ", 300, 520, 330, 700)
        val left = vertical("左だよ", 40, 110, 70, 300)
        val groups = VerticalMangaLayout.groupColumns(listOf(bottomRight, left, topRight), "ja")
        assertEquals(3, groups.size)
        assertEquals(
            listOf("上だよ", "下だよ", "左だよ"),
            groups.map { it.regions.single().text },
        )
    }

    @Test
    fun sameSizeKanaColumnBesideWiderKanjiColumn_isNotDemotedAsRuby() {
        // Full-size dialogue columns on a padded (non-glyph-tight) tier:
        // チビ男's detector box is wider (46 px, e.g. it includes furigana
        // padding) while the neighboring kana-only column うるさい is 26 px.
        // Both have the same 30 px vertical character pitch, so うるさい is a
        // body column, not furigana.
        val base = paddleVertical("チビ男", 300, 100, 346, pitch = 30)
        val candidate = paddleVertical("うるさい", 352, 100, 378, pitch = 30)
        val result = RubyFilter.apply(listOf(base, candidate))
        assertTrue("full-size kana dialogue column demoted: ${result.demoted.map { it.region.text }}", result.demoted.isEmpty())
        assertTrue(result.kept.any { it === candidate })
        assertEquals(listOf("pitch"), result.refused.map { it.reason })
    }

    @Test
    fun trueSmallKanaRubyColumnBesideSameBase_isStillDemoted() {
        // Same base and geometry, but the reading is actually half-pitch
        // (10 px per character) and narrower: the furigana filter still wins.
        val base = paddleVertical("チビ男", 300, 100, 346, pitch = 30)
        val ruby = paddleVertical("ちびお", 352, 104, 374, pitch = 10)
        val result = RubyFilter.apply(listOf(base, ruby))
        assertEquals(listOf("ちびお"), result.demoted.map { it.region.text })
        assertEquals(listOf(base), result.kept)
    }

    @Test
    fun sixColumnBubble_keepsEveryColumnInRightToLeftOrder() {
        val columns = listOf(
            // Listed left-to-right in input order to prove order is geometric.
            vertical("こんな", 420, 125, 450, 265),
            vertical("シマを", 460, 115, 490, 220),
            vertical("何で", 500, 110, 530, 180),
            vertical("オマエまで", 540, 130, 570, 305),
            vertical("チビ男", 580, 100, 610, 205),
            vertical("うるさい", 620, 120, 650, 260),
        )
        val groups = LayoutAnalyzer.analyze(
            columns,
            sourceLang = "ja",
            screenshotWidthInRegionSpace = 0f,
        )
        assertEquals("all six dialogue columns form one bubble", 1, groups.size)
        val group = groups.single()
        assertEquals(TextOrientation.VERTICAL, group.orientation)
        assertEquals(
            listOf("うるさい", "チビ男", "オマエまで", "何で", "シマを", "こんな"),
            group.lines.map { it.text },
        )
        assertEquals("うるさいチビ男オマエまで何でシマをこんな", group.text)
    }

    @Test
    fun threeColumnBubble_withFurigana_keepsBodyColumnsAndDropsRubyOnly() {
        val right = vertical("おおよそ女性に", 276, 100, 306, 350)
        val middle = vertical("モテる要素が", 228, 100, 258, 290)
        val left = vertical("無いから", 180, 115, 210, 260)
        // Small reading beside 無いから (to its right, between it and middle).
        val ruby = vertical("ないから", 213, 130, 224, 190)
        val groups = VerticalMangaLayout.groupColumns(listOf(left, ruby, right, middle), "ja")
        assertEquals(1, groups.size)
        assertEquals(
            listOf("おおよそ女性に", "モテる要素が", "無いから"),
            groups.single().regions.map { it.text },
        )
        assertFalse(groups.single().regions.any { it.text == "ないから" })
    }

    @Test
    fun shortAndSingleCharacterVerticalColumns_areKeptByFilters() {
        // The boundary cases that break naive aspect/height filters: a 2-char
        // column (何で) and a single kana column (が) inside a bubble.
        val columns = listOf(
            vertical("何で", 500, 100, 530, 178),
            vertical("が", 542, 100, 572, 132),
            vertical("うるさい", 590, 100, 620, 250),
        )
        val kept = VerticalMangaLayout.filterVerticalRegions(columns, "ja")
        assertEquals(columns, kept)
        val groups = LayoutAnalyzer.analyze(
            columns,
            sourceLang = "ja",
            screenshotWidthInRegionSpace = 0f,
        )
        assertEquals(1, groups.size)
        assertEquals(listOf("うるさい", "が", "何で"), groups.single().lines.map { it.text })
    }

    @Test
    fun moderateConfidenceMultiColumnDialogue_isNotDroppedAsGarbage() {
        // ML Kit/Meiki confidence on dense stylized dialogue can sit below the
        // short-fragment floor (0.45). A 3+ glyph column with real source text
        // must survive to grouping rather than disappearing silently.
        val column = vertical("おおよそ女性に", 100, 100, 130, 360, confidence = 0.38f)
        val short = vertical("あ", 100, 100, 120, 130, confidence = 0.32f)
        val hopeless = vertical("おおよそ女性に", 200, 100, 230, 360, confidence = 0.15f)
        assertEquals(listOf(column), VerticalMangaLayout.filterVerticalRegions(listOf(column, short, hopeless), "ja"))
    }

    @Test
    fun mixedHorizontalCaptionAndVerticalBubble_ordersTopToBottomAndKeepsOrientations() {
        val verticalRight = vertical("今日はね", 300, 80, 330, 320)
        val caption = RecognizedRegion(
            text = "場面1",
            box = OcrBox.upright(Rect(100, 500, 360, 540)),
            orientation = TextOrientation.HORIZONTAL,
            confidence = 0.9f,
            lines = listOf(RecognizedLine("場面1", OcrBox.upright(Rect(100, 500, 360, 540)), TextOrientation.HORIZONTAL)),
            origin = RegionOrigin.LINE,
        )
        val groups = LayoutAnalyzer.analyze(
            listOf(caption, verticalRight),
            sourceLang = "ja",
            screenshotWidthInRegionSpace = 0f,
        )
        assertEquals(listOf("今日はね", "場面1"), groups.map { it.text })
        assertEquals(TextOrientation.VERTICAL, groups[0].orientation)
        assertEquals(TextOrientation.HORIZONTAL, groups[1].orientation)
    }
}
