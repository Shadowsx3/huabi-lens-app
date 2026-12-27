package com.huabi.lens.ocr

import com.huabi.lens.language.TokenSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderOcrPageBuilderTest {

    private fun charBox(text: String, l: Float, t: Float, r: Float, b: Float, offset: Int) =
        ReaderOcrCharInput(text, l, t, r, b, offset)

    private fun verticalLineWithCharBoxes(
        text: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        chars: List<ReaderOcrCharInput>,
    ) = ReaderOcrLineInput(
        text = text, left = left, top = top, right = right, bottom = bottom,
        vertical = true, chars = chars,
    )

    @Test
    fun verticalWords_alignToRealCharacterBoxes_andExcludeFuriganaWidth() {
        // Line box includes furigana on the right (right=132), but glyph boxes
        // of the base column are only x=100..120. Characters step 20px down.
        val text = "私は日本人"
        val chars = text.mapIndexed { i, c ->
            val y = 10f + i * 20f
            charBox(c.toString(), 100f, y, 120f, y + 18f, i)
        }
        val line = verticalLineWithCharBoxes(
            text, 100f, 10f, 132f, 110f, chars,
        )
        val tokens = listOf(
            TokenSpan("私", "私", "わたし"),
            TokenSpan("は", "は", "は"),
            TokenSpan("日本人", "日本人", "にほんじん"),
        )
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0, imageWidth = 200, imageHeight = 200,
            rawLines = listOf(line), tokensByLine = listOf(tokens),
        )
        val words = page.lines.single().words
        assertEquals(3, words.size)
        assertEquals("私", words[0].text)
        assertEquals(100f, words[0].rect.left, 0.01f)
        assertEquals(120f, words[0].rect.right, 0.01f)
        assertEquals(10f, words[0].rect.top, 0.01f)
        assertEquals(28f, words[0].rect.bottom, 0.01f)
        assertEquals("は", words[1].text)
        assertEquals(30f, words[1].rect.top, 0.01f)
        assertEquals(48f, words[1].rect.bottom, 0.01f)
        assertEquals("日本人", words[2].text)
        assertEquals(50f, words[2].rect.top, 0.01f)
        assertEquals(108f, words[2].rect.bottom, 0.01f)
        // None of the word boxes stretch over the furigana band on the right.
        assertTrue(words.all { it.rect.right <= 120f + 0.01f })
        assertEquals("日本人", words[2].lookupForm)
        assertEquals("にほんじん", words[2].reading)
    }

    @Test
    fun verticalPunctuation_closingBracketAndSmallKana_mergeWithNeighborWord() {
        val text = "本当？ちょっとー"
        val chars = text.mapIndexed { i, c ->
            val y = i * 20f
            charBox(c.toString(), 10f, y, 30f, y + 18f, i)
        }
        val line = verticalLineWithCharBoxes(text, 10f, 0f, 30f, 160f, chars)
        // Punctuation and the long vowel mark come back as their own tokens;
        // the small kana inside ちょっと must stay with its word, never as a
        // bogus standalone box.
        val tokens = listOf(
            TokenSpan("本当", "本当", "ほんとう"),
            TokenSpan("？", "？", null),
            TokenSpan("ちょっと", "ちょっと", "ちょっと"),
            TokenSpan("ー", "ー", null),
        )
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0, imageWidth = 100, imageHeight = 200,
            rawLines = listOf(line), tokensByLine = listOf(tokens),
        )
        val words = page.lines.single().words
        assertEquals(listOf("本当？", "ちょっとー"), words.map { it.text })
        assertEquals("本当", words[0].lookupForm)
        assertEquals("ちょっと", words[1].lookupForm)
        // Merged punctuation extends the word box over its glyph.
        assertEquals(0f, words[0].rect.top, 0.01f)
        assertEquals(58f, words[0].rect.bottom, 0.01f)
        assertEquals(60f, words[1].rect.top, 0.01f)
        assertEquals(158f, words[1].rect.bottom, 0.01f)
        assertTrue(words.none { it.text in setOf("？", "ー") })
    }

    @Test
    fun verticalFragmentTokenizer_smallKanaToken_neverBecomesStandaloneWord() {
        val text = "きゃく"
        val chars = text.mapIndexed { i, c ->
            val y = i * 20f
            charBox(c.toString(), 0f, y, 20f, y + 18f, i)
        }
        val line = verticalLineWithCharBoxes(text, 0f, 0f, 20f, 60f, chars)
        val tokens = listOf(
            TokenSpan("き", "き", "き"),
            TokenSpan("ゃ", "ゃ", "ゃ"),
            TokenSpan("く", "く", "く"),
        )
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0, imageWidth = 50, imageHeight = 100,
            rawLines = listOf(line), tokensByLine = listOf(tokens),
        )
        val words = page.lines.single().words
        assertEquals(listOf("きゃ", "く"), words.map { it.text })
        assertTrue(words.none { it.text == "ゃ" })
    }

    @Test
    fun verticalOpeningBracket_attachesToFollowingWord() {
        val text = "「行く」"
        val chars = text.mapIndexed { i, c ->
            val y = i * 20f
            charBox(c.toString(), 0f, y, 20f, y + 18f, i)
        }
        val line = verticalLineWithCharBoxes(text, 0f, 0f, 20f, 80f, chars)
        val tokens = listOf(
            TokenSpan("「", "「", null),
            TokenSpan("行く", "行く", "いく"),
            TokenSpan("」", "」", null),
        )
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0, imageWidth = 50, imageHeight = 100,
            rawLines = listOf(line), tokensByLine = listOf(tokens),
        )
        val words = page.lines.single().words
        assertEquals(listOf("「行く」"), words.map { it.text })
        assertEquals("行く", words.single().lookupForm)
        assertEquals(0f, words.single().rect.top, 0.01f)
        assertEquals(78f, words.single().rect.bottom, 0.01f)
    }

    @Test
    fun verticalCjkWithoutTokens_fallsBackToPerCharacterBoxes_notWholeLine() {
        val text = "日本語"
        val chars = text.mapIndexed { i, c ->
            val y = i * 20f
            charBox(c.toString(), 5f, y, 25f, y + 18f, i)
        }
        val line = verticalLineWithCharBoxes(text, 5f, 0f, 25f, 60f, chars)
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0, imageWidth = 50, imageHeight = 100,
            rawLines = listOf(line), tokensByLine = listOf(emptyList()),
        )
        val words = page.lines.single().words
        assertEquals(listOf("日", "本", "語"), words.map { it.text })
        assertEquals(3, words.size)
        assertEquals(0f, words[0].rect.top, 0.01f)
        assertEquals(18f, words[0].rect.bottom, 0.01f)
        assertEquals(40f, words[2].rect.top, 0.01f)
        assertEquals(58f, words[2].rect.bottom, 0.01f)
    }

    @Test
    fun horizontalLine_keepsTokenSplittingAndProportionalFallback() {
        val raw = ReaderOcrLineInput(
            text = "私は食べる", left = 10f, top = 20f, right = 110f, bottom = 40f,
            vertical = false,
        )
        val tokens = listOf(
            TokenSpan("私", "私", "わたし"),
            TokenSpan("は", "は", "は"),
            TokenSpan("食べる", "食べる", "たべる"),
        )
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 3, imageWidth = 200, imageHeight = 100,
            rawLines = listOf(raw), tokensByLine = listOf(tokens),
        )
        val line = page.lines.single()
        assertFalse(line.vertical)
        assertEquals(3, line.words.size)
        assertEquals(30f, line.words[0].rect.right, 0.01f)
        assertEquals(30f, line.words[1].rect.left, 0.01f)
        assertEquals(50f, line.words[1].rect.right, 0.01f)
        assertEquals(50f, line.words[2].rect.left, 0.01f)
        assertEquals(110f, line.words[2].rect.right, 0.01f)

        val noTokens = ReaderOcrPageBuilder.buildPage(
            pageIndex = 3, imageWidth = 200, imageHeight = 100,
            rawLines = listOf(raw), tokensByLine = listOf(emptyList()),
        )
        val fallback = noTokens.lines.single().words.single()
        assertEquals("私は食べる", fallback.text)
        assertEquals(10f, fallback.rect.left, 0.01f)
        assertEquals(110f, fallback.rect.right, 0.01f)
    }
}
