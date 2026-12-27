package com.huabi.lens.ocr

import com.huabi.lens.language.TokenSpan
import com.huabi.lens.ui.reader.ReaderOcrGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reader OCR word-box regressions seen in multi-column vertical manga and
 * horizontal Japanese OCR lines:
 *  - a tokenizer that returns only part of a line must not leave the rest of
 *    the line unboxed;
 *  - a partial per-character tier must not shrink a multi-character word to a
 *    tiny box around one surviving glyph;
 *  - proportional fallback boxes must stay on the glyph column and not stretch
 *    over a right-hand furigana band;
 *  - vertical punctuation/ellipsis/small kana attachment and numeric counters
 *    keep lookup surfaces correct;
 *  - multi-column pages keep boxes in their own column and hit-test normally.
 */
class ReaderOcrVerticalBubbleBoxesTest {

    private fun charBoxes(
        text: String,
        left: Float,
        top: Float,
        width: Float,
        stepY: Float,
        cellHeight: Float,
        xRightInset: Float = 0f,
        onlyOffsets: Set<Int>? = null,
    ): List<ReaderOcrCharInput> {
        val out = ArrayList<ReaderOcrCharInput>()
        text.forEachIndexed { i, c ->
            if (onlyOffsets == null || i in onlyOffsets) {
                val y = top + i * stepY
                out.add(
                    ReaderOcrCharInput(
                        text = c.toString(),
                        left = left,
                        top = y,
                        right = left + width - xRightInset,
                        bottom = y + cellHeight,
                        charOffset = i,
                    ),
                )
            }
        }
        return out
    }

    private fun verticalLine(
        text: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        chars: List<ReaderOcrCharInput> = emptyList(),
    ) = ReaderOcrLineInput(
        text = text, left = left, top = top, right = right, bottom = bottom,
        vertical = true, chars = chars,
    )

    @Test
    fun partialTokenizerTokens_stillBoxEveryVerticalCharacter() {
        val text = "モテる要素が"
        val chars = charBoxes(text, left = 204f, top = 100f, width = 30f, stepY = 30f, cellHeight = 28f)
        val line = verticalLine(text, 204f, 100f, 234f, 280f, chars)
        // The tokenizer returned only the final particle.
        val tokens = listOf(TokenSpan("が", "が", "が"))
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0, imageWidth = 400, imageHeight = 400,
            rawLines = listOf(line), tokensByLine = listOf(tokens),
        )
        val words = page.lines.single().words
        assertEquals(listOf("モ", "テ", "る", "要", "素", "が"), words.map { it.text })
        assertEquals(text, words.joinToString("") { it.text })
        assertEquals("が", words.last().lookupForm)
        assertEquals("が", words.last().reading)
        for (i in words.indices) {
            val w = words[i].rect
            assertEquals(204f, w.left, 0.01f)
            assertEquals(234f, w.right, 0.01f)
            assertEquals(100f + i * 30f, w.top, 0.01f)
            assertEquals(100f + i * 30f + 28f, w.bottom, 0.01f)
            if (i > 0) assertTrue(words[i].rect.top >= words[i - 1].rect.bottom - 0.01f)
        }
    }

    @Test
    fun partialCharTier_doesNotShrinkMultiCharacterWordToTinyGlyphBox() {
        val text = "モテる要素が"
        val chars = charBoxes(
            text, left = 204f, top = 100f, width = 30f, stepY = 30f, cellHeight = 28f,
            onlyOffsets = setOf(0, 5),
        )
        val line = verticalLine(text, 204f, 100f, 234f, 280f, chars)
        val tokens = listOf(
            TokenSpan("モテる", "モテる", "もてる"),
            TokenSpan("要素", "要素", "ようそ"),
            TokenSpan("が", "が", "が"),
        )
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0, imageWidth = 400, imageHeight = 400,
            rawLines = listOf(line), tokensByLine = listOf(tokens),
        )
        val words = page.lines.single().words
        assertEquals(listOf("モテる", "要素", "が"), words.map { it.text })
        // モテる spans chars 0..3 (y 100..190) despite only char 0 having a box.
        assertEquals(100f, words[0].rect.top, 0.01f)
        assertEquals(190f, words[0].rect.bottom, 0.01f)
        // 要素 has no surviving char boxes and falls back proportionally.
        assertEquals(190f, words[1].rect.top, 0.01f)
        assertEquals(250f, words[1].rect.bottom, 0.01f)
        // が keeps its tight glyph box.
        assertEquals(250f, words[2].rect.top, 0.01f)
        assertEquals(278f, words[2].rect.bottom, 0.01f)
        assertTrue(words.all { kotlin.math.abs(it.rect.width - 30f) < 0.01f })
    }

    @Test
    fun verticalFallbackBoxes_stayOnGlyphColumn_andExcludeFuriganaWidth() {
        val text = "おおよそ女性に"
        // Line box includes a furigana band on the right (right = 140), while
        // the surviving base glyph box is x 100..120.
        val chars = charBoxes(
            text, left = 100f, top = 0f, width = 20f, stepY = 28f, cellHeight = 28f,
            onlyOffsets = setOf(6),
        )
        val line = verticalLine(text, 100f, 0f, 140f, 196f, chars)
        val tokens = listOf(TokenSpan("に", "に", "に"))
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0, imageWidth = 400, imageHeight = 400,
            rawLines = listOf(line), tokensByLine = listOf(tokens),
        )
        val words = page.lines.single().words
        assertEquals(listOf("お", "お", "よ", "そ", "女", "性", "に"), words.map { it.text })
        assertTrue(words.all { it.rect.right <= 120.01f })
        assertTrue(words.all { it.rect.left >= 100f - 0.01f })
        assertEquals("に", words.last().lookupForm)
        for (i in 1 until words.size) {
            assertTrue(words[i].rect.top >= words[i - 1].rect.bottom - 0.01f)
        }
    }

    @Test
    fun horizontalPartialTokens_fillRemainderWithoutOverlap() {
        val text = "今日は晴れです"
        val raw = ReaderOcrLineInput(
            text = text, left = 10f, top = 20f, right = 150f, bottom = 50f, vertical = false,
        )
        val tokens = listOf(TokenSpan("晴れ", "晴れ", "はれ"))
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0, imageWidth = 400, imageHeight = 100,
            rawLines = listOf(raw), tokensByLine = listOf(tokens),
        )
        val words = page.lines.single().words
        assertEquals(listOf("今", "日", "は", "晴れ", "で", "す"), words.map { it.text })
        assertEquals(text, words.joinToString("") { it.text })
        for (i in 1 until words.size) {
            assertTrue(words[i].rect.left >= words[i - 1].rect.right - 0.01f)
        }
        val h = words.first { it.text == "晴れ" }
        assertEquals("晴れ", h.lookupForm)
        assertEquals("はれ", h.reading)
        assertEquals(10f + 140f * 3f / 7f, h.rect.left, 0.01f)
        assertEquals(10f + 140f * 5f / 7f, h.rect.right, 0.01f)
    }

    @Test
    fun fullWidthQuotesEllipsisAndSmallKana_stayWithNeighborWords() {
        val quoteText = "「そんな…！」"
        val quoteChars = charBoxes(quoteText, 0f, 0f, 24f, 24f, 24f)
        val quoteLine = verticalLine(quoteText, 0f, 0f, 24f, 168f, quoteChars)
        val quoteTokens = listOf(
            TokenSpan("「", "「", null),
            TokenSpan("そんな", "そんな", "そんな"),
            TokenSpan("…", "…", null),
            TokenSpan("！", "！", null),
            TokenSpan("」", "」", null),
        )
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0, imageWidth = 200, imageHeight = 300,
            rawLines = listOf(quoteLine), tokensByLine = listOf(quoteTokens),
        )
        val quoteWord = page.lines.single().words.single()
        assertEquals("「そんな…！」", quoteWord.text)
        assertEquals("そんな", quoteWord.lookupForm)
        assertEquals("そんな", quoteWord.reading)
        assertEquals(0f, quoteWord.rect.top, 0.01f)
        assertEquals(168f, quoteWord.rect.bottom, 0.01f)

        val kataText = "キャットー"
        val kataChars = charBoxes(kataText, 100f, 0f, 24f, 24f, 24f)
        val kataLine = verticalLine(kataText, 100f, 0f, 124f, 120f, kataChars)
        val kataTokens = listOf(
            TokenSpan("キャット", "キャット", "きゃっと"),
            TokenSpan("ー", "ー", null),
        )
        val kataPage = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0, imageWidth = 200, imageHeight = 300,
            rawLines = listOf(kataLine), tokensByLine = listOf(kataTokens),
        )
        val kataWord = kataPage.lines.single().words.single()
        assertEquals("キャットー", kataWord.text)
        assertEquals("キャット", kataWord.lookupForm)
        assertEquals("きゃっと", kataWord.reading)
        assertTrue(kataPage.lines.single().words.none { it.text == "ー" })
    }

    @Test
    fun verticalMultiColumnPage_boxesStayInOwnColumns_andHitTestFindsWords() {
        val rightText = "おおよそ女性に"
        val middleText = "モテる要素が"
        val leftText = "無いから"
        val rightChars = charBoxes(rightText, 300f, 20f, 30f, 28f, 28f)
        val middleChars = charBoxes(middleText, 252f, 30f, 30f, 28f, 28f)
        val leftChars = charBoxes(leftText, 204f, 10f, 30f, 28f, 28f)
        val rightLine = verticalLine(rightText, 300f, 20f, 330f, 20f + 7 * 28f, rightChars)
        val middleLine = verticalLine(middleText, 252f, 30f, 282f, 30f + 6 * 28f, middleChars)
        val leftLine = verticalLine(leftText, 204f, 10f, 234f, 10f + 4 * 28f, leftChars)
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 2, imageWidth = 400, imageHeight = 400,
            rawLines = listOf(rightLine, middleLine, leftLine),
            tokensByLine = listOf(
                listOf(
                    TokenSpan("おおよそ", "おおよそ", "おおよそ"),
                    TokenSpan("女性", "女性", "じょせい"),
                    TokenSpan("に", "に", "に"),
                ),
                listOf(TokenSpan("が", "が", "が")),
                listOf(
                    TokenSpan("無い", "無い", "ない"),
                    TokenSpan("から", "から", "から"),
                ),
            ),
        )
        assertEquals(3, page.lines.size)
        assertTrue(page.lines.all { it.vertical })
        val rightWords = page.lines[0].words
        val middleWords = page.lines[1].words
        val leftWords = page.lines[2].words
        assertEquals(listOf("おおよそ", "女性", "に"), rightWords.map { it.text })
        assertEquals(middleText, middleWords.joinToString("") { it.text })
        assertEquals(listOf("無い", "から"), leftWords.map { it.text })
        assertTrue(rightWords.all { it.rect.left >= 300f - 0.01f && it.rect.right <= 330f + 0.01f })
        assertTrue(middleWords.all { it.rect.left >= 252f - 0.01f && it.rect.right <= 282f + 0.01f })
        assertTrue(leftWords.all { it.rect.left >= 204f - 0.01f && it.rect.right <= 234f + 0.01f })
        // Columns are disjoint boxes and hit-testing picks each word's own box.
        val josei = rightWords[1]
        assertEquals(
            "女性",
            ReaderOcrGeometry.hitTestWord(
                page,
                (josei.rect.left + josei.rect.right) / 2f,
                (josei.rect.top + josei.rect.bottom) / 2f,
            )?.text,
        )
        val ga = middleWords.last()
        assertEquals(
            "が",
            ReaderOcrGeometry.hitTestWord(
                page,
                (ga.rect.left + ga.rect.right) / 2f,
                (ga.rect.top + ga.rect.bottom) / 2f,
            )?.text,
        )
        assertNull(ReaderOcrGeometry.hitTestWord(page, 295f, 200f))
    }

    @Test
    fun verticalDateWithCounters_mergesEachCounterExpression() {
        val text = "8月3日"
        val chars = charBoxes(text, 50f, 0f, 24f, 26f, 24f)
        val line = verticalLine(text, 50f, 0f, 74f, 4 * 26f, chars)
        val tokens = listOf(
            TokenSpan("8", "8", null),
            TokenSpan("月", "月", null),
            TokenSpan("3", "3", null),
            TokenSpan("日", "日", null),
        )
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0, imageWidth = 200, imageHeight = 200,
            rawLines = listOf(line), tokensByLine = listOf(tokens),
        )
        val words = page.lines.single().words
        assertEquals(listOf("8月", "3日"), words.map { it.text })
        assertEquals(listOf("はちがつ", "みっか"), words.map { it.reading })
        assertEquals(listOf("8月", "3日"), words.map { it.lookupForm })
        assertTrue(words[1].rect.top >= words[0].rect.bottom - 0.01f)
        assertEquals(0f, words[0].rect.top, 0.01f)
        assertEquals(26f * 4f - 2f, words[1].rect.bottom, 0.01f)
    }
}
