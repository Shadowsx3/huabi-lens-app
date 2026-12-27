package com.huabi.lens.chinese

import com.huabi.lens.language.TokenSpan
import com.huabi.lens.ocr.ReaderOcrCharInput
import com.huabi.lens.ocr.ReaderOcrLineInput
import com.huabi.lens.ocr.ReaderOcrPageBuilder
import com.huabi.lens.ocr.engines.mlkit.mlKitNeedsElementSpace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Chinese OCR text assembly: reader word boxes for horizontal and vertical
 * Simplified/Traditional lines, no Japanese counter readings on Chinese pages,
 * punctuation attachment and ML Kit mixed-script element spacing.
 */
class ChineseOcrAssemblyTest {

    private fun token(surface: String, reading: String? = null) =
        TokenSpan(surface = surface, lookupForm = surface, reading = reading)

    private fun charBox(text: String, l: Float, t: Float, r: Float, b: Float, offset: Int) =
        ReaderOcrCharInput(text, l, t, r, b, offset)

    @Test
    fun chineseHorizontalLineKeepsTokenizerBoxesWithoutJapaneseCounterReadings() {
        val text = "我們8月3日去圖書館。"
        val tokens = listOf("我們", "8", "月", "3", "日", "去", "圖書館", "。").map { token(it) }
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0,
            imageWidth = 400,
            imageHeight = 120,
            rawLines = listOf(ReaderOcrLineInput(text, 10f, 20f, 360f, 50f)),
            tokensByLine = listOf(tokens),
            engineLabel = "test",
            sourceLang = "zh-Hant",
        )
        val words = page.lines.single().words
        assertEquals(
            listOf("我們", "8", "月", "3", "日", "去", "圖書館", "。"),
            words.map { it.text },
        )
        assertTrue(words.all { it.reading.isEmpty() })

        val simplifiedText = "我们8月3日去图书馆。"
        val simplified = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0,
            imageWidth = 400,
            imageHeight = 120,
            rawLines = listOf(ReaderOcrLineInput(simplifiedText, 10f, 20f, 360f, 50f)),
            tokensByLine = listOf(listOf("我们", "8", "月", "3", "日", "去", "图书馆", "。").map { token(it) }),
            engineLabel = "test",
            sourceLang = "zh-CN",
        )
        val simplifiedWords = simplified.lines.single().words
        assertEquals(
            listOf("我们", "8", "月", "3", "日", "去", "图书馆", "。"),
            simplifiedWords.map { it.text },
        )
        assertTrue(simplifiedWords.all { it.reading.isEmpty() })
    }

    @Test
    fun japaneseNumericMergeStillRunsWhenNoChineseLanguageIsGiven() {
        val text = "8月3日"
        val tokens = listOf("8", "月", "3", "日").map { token(it) }
        val japanese = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0,
            imageWidth = 300,
            imageHeight = 80,
            rawLines = listOf(ReaderOcrLineInput(text, 10f, 20f, 200f, 50f)),
            tokensByLine = listOf(tokens),
            engineLabel = "test",
            sourceLang = "ja",
        )
        val words = japanese.lines.single().words
        assertEquals(listOf("8月", "3日"), words.map { it.text })
        assertEquals(listOf("はちがつ", "みっか"), words.map { it.reading })
    }

    @Test
    fun chineseVerticalLineAlignsWordBoxesToGlyphsAndAttachesPunctuation() {
        val text = "我們去圖書館。"
        val chars = text.mapIndexed { i, c ->
            charBox(c.toString(), 100f, 10f + i * 20f, 120f, 28f + i * 20f, i)
        }
        val line = ReaderOcrLineInput(
            text = text,
            left = 100f,
            top = 10f,
            right = 132f,
            bottom = 150f,
            vertical = true,
            chars = chars,
        )
        val tokens = listOf(
            token("我們"),
            token("去"),
            token("圖書館"),
            token("。"),
        )
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0,
            imageWidth = 200,
            imageHeight = 200,
            rawLines = listOf(line),
            tokensByLine = listOf(tokens),
            engineLabel = "test",
            sourceLang = "zh-Hant",
        )
        val words = page.lines.single().words
        assertEquals(listOf("我們", "去", "圖書館。"), words.map { it.text })
        assertEquals("圖書館", words[2].lookupForm)
        assertTrue(words.all { it.reading.isEmpty() })

        // Glyph-tight boxes exclude the furigana/ruby band on the right (x=132).
        assertEquals(100f, words[0].rect.left, 0.01f)
        assertEquals(120f, words[0].rect.right, 0.01f)
        assertEquals(10f, words[0].rect.top, 0.01f)
        assertEquals(48f, words[0].rect.bottom, 0.01f)
        assertEquals(50f, words[1].rect.top, 0.01f)
        assertEquals(68f, words[1].rect.bottom, 0.01f)
        assertEquals(70f, words[2].rect.top, 0.01f)
        assertEquals(148f, words[2].rect.bottom, 0.01f)
    }

    @Test
    fun simplifiedVerticalChineseWithoutTokensFallsBackToPerCharacterBoxes() {
        val text = "图书馆"
        val chars = text.mapIndexed { i, c ->
            charBox(c.toString(), 5f, i * 20f, 25f, i * 20f + 18f, i)
        }
        val line = ReaderOcrLineInput(
            text = text,
            left = 5f,
            top = 0f,
            right = 25f,
            bottom = 60f,
            vertical = true,
            chars = chars,
        )
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0,
            imageWidth = 60,
            imageHeight = 100,
            rawLines = listOf(line),
            tokensByLine = listOf(emptyList()),
            engineLabel = "test",
            sourceLang = "zh-CN",
        )
        val words = page.lines.single().words
        assertEquals(listOf("图", "书", "馆"), words.map { it.text })
        assertEquals(0f, words[0].rect.top, 0.01f)
        assertEquals(18f, words[0].rect.bottom, 0.01f)
        assertEquals(40f, words[2].rect.top, 0.01f)
        assertEquals(58f, words[2].rect.bottom, 0.01f)
        assertTrue(words.all { it.lookupForm == it.text })
    }

    @Test
    fun chineseVerticalClosingBracketAndQuotesAttachToNeighbor() {
        val text = "「你好！」"
        val chars = text.mapIndexed { i, c ->
            charBox(c.toString(), 0f, i * 20f, 20f, i * 20f + 18f, i)
        }
        val line = ReaderOcrLineInput(
            text = text,
            left = 0f,
            top = 0f,
            right = 20f,
            bottom = 100f,
            vertical = true,
            chars = chars,
        )
        val tokens = listOf(
            token("「"),
            token("你好"),
            token("！"),
            token("」"),
        )
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0,
            imageWidth = 60,
            imageHeight = 120,
            rawLines = listOf(line),
            tokensByLine = listOf(tokens),
            engineLabel = "test",
            sourceLang = "zh-CN",
        )
        val words = page.lines.single().words
        assertEquals(listOf("「你好！」"), words.map { it.text })
        assertEquals("你好", words.single().lookupForm)
        assertEquals(0f, words.single().rect.top, 0.01f)
        assertEquals(98f, words.single().rect.bottom, 0.01f)
        assertFalse(words.any { it.text == "！" || it.text == "」" })
    }

    @Test
    fun mlkitElementSpacingKeepsLatinWordsSeparateInsideChineseLines() {
        // Chinese source (addWordSpaces = false): CJK and number+unit stay tight.
        assertFalse(mlKitNeedsElementSpace('中', "文", addWordSpaces = false))
        assertFalse(mlKitNeedsElementSpace('4', "年", addWordSpaces = false))
        assertFalse(mlKitNeedsElementSpace('中', "abc", addWordSpaces = false))
        // Latin words inside a Chinese/Japanese line still get their word break.
        assertTrue(mlKitNeedsElementSpace('o', "world", addWordSpaces = false))
        assertTrue(mlKitNeedsElementSpace(',', "world", addWordSpaces = false))
        assertTrue(mlKitNeedsElementSpace('4', "kg", addWordSpaces = false))
        // Word-spaced scripts keep the existing every-element space behavior.
        assertFalse(mlKitNeedsElementSpace(null, "Hello", addWordSpaces = true))
        assertTrue(mlKitNeedsElementSpace('o', "world", addWordSpaces = true))
    }
}
