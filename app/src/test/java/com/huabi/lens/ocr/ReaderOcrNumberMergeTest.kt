package com.huabi.lens.ocr

import com.huabi.lens.language.TokenSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins numeric/counter box merging in [ReaderOcrPageBuilder]: when OCR or the
 * tokenizer splits a number from its counter (`8`+`月`, `3`+`日`, `9`+`時`,
 * `47`+`分`, `第`+`2`), the reader gets one tappable box carrying the counter
 * expression and its reading. Date/time strings are grouped per expression
 * (`8月`, `3日`, `9時`, `47分`) instead of one oversized box, and ordinary
 * kanji words are left alone.
 */
class ReaderOcrNumberMergeTest {

    private fun token(surface: String, reading: String? = null) =
        TokenSpan(surface = surface, lookupForm = surface, reading = reading)

    private fun horizontal(text: String, tokens: List<TokenSpan>) = ReaderOcrPageBuilder.buildPage(
        pageIndex = 0,
        imageWidth = 400,
        imageHeight = 120,
        rawLines = listOf(
            ReaderOcrLineInput(
                text = text,
                left = 10f,
                top = 20f,
                right = 360f,
                bottom = 50f,
            ),
        ),
        tokensByLine = listOf(tokens),
        engineLabel = "test",
    )

    private fun vertical(
        text: String,
        tokens: List<TokenSpan>,
        charBoxes: List<ReaderOcrCharInput>,
    ) = ReaderOcrPageBuilder.buildPage(
        pageIndex = 0,
        imageWidth = 200,
        imageHeight = 200,
        rawLines = listOf(
            ReaderOcrLineInput(
                text = text,
                left = 10f,
                top = 0f,
                right = 30f,
                bottom = (charBoxes.size * 20).toFloat(),
                vertical = true,
                chars = charBoxes,
            ),
        ),
        tokensByLine = listOf(tokens),
        engineLabel = "test",
    )

    @Test fun `horizontal date and time line merges each number with its counter`() {
        val text = "8月3日 午前9時47分"
        val tokens = listOf("8", "月", "3", "日", "午前", "9", "時", "47", "分").map { token(it) }
        val page = horizontal(text, tokens)
        val words = page.lines.single().words

        assertEquals(listOf("8月", "3日", "午前", "9時", "47分"), words.map { it.text })
        assertEquals(listOf("8月", "3日", "午前", "9時", "47分"), words.map { it.lookupForm })
        assertEquals(
            listOf("はちがつ", "みっか", "", "くじ", "よんじゅうななふん"),
            words.map { it.reading },
        )
        assertEquals(listOf("8月", "3日", "9時", "47分"), words.map { it.token.lookupForm }.filter { it != "午前" })
        // Boxes stay ordered and non-overlapping across the line.
        for (i in 1 until words.size) {
            assertTrue(words[i].rect.left >= words[i - 1].rect.right - 0.01f)
        }
    }

    @Test fun `vertical 3日 uses real character boxes for the merged box`() {
        val text = "3日"
        val chars = listOf(
            ReaderOcrCharInput("3", 10f, 0f, 28f, 18f, 0),
            ReaderOcrCharInput("日", 10f, 20f, 28f, 38f, 1),
        )
        val page = vertical(text, listOf(token("3"), token("日")), chars)
        val words = page.lines.single().words

        assertEquals(1, words.size)
        val word = words[0]
        assertEquals("3日", word.text)
        assertEquals("3日", word.lookupForm)
        assertEquals("みっか", word.reading)
        assertEquals(10f, word.rect.left, 0.01f)
        assertEquals(28f, word.rect.right, 0.01f)
        assertEquals(0f, word.rect.top, 0.01f)
        assertEquals(38f, word.rect.bottom, 0.01f)
    }

    @Test fun `vertical ordinal 第2 merges and annotates reading`() {
        val text = "第2"
        val chars = listOf(
            ReaderOcrCharInput("第", 10f, 0f, 28f, 18f, 0),
            ReaderOcrCharInput("2", 10f, 20f, 28f, 38f, 1),
        )
        val page = vertical(text, listOf(token("第"), token("2")), chars)
        val words = page.lines.single().words
        assertEquals(1, words.size)
        assertEquals("第2", words[0].text)
        assertEquals("第2", words[0].lookupForm)
        assertEquals("だいに", words[0].reading)
    }

    @Test fun `closing punctuation attached to a counter stays with the merged box`() {
        val text = "3日。"
        val chars = listOf(
            ReaderOcrCharInput("3", 10f, 0f, 28f, 18f, 0),
            ReaderOcrCharInput("日", 10f, 20f, 28f, 38f, 1),
            ReaderOcrCharInput("。", 10f, 40f, 28f, 58f, 2),
        )
        val page = vertical(text, listOf(token("3"), token("日"), token("。")), chars)
        val words = page.lines.single().words
        assertEquals(1, words.size)
        assertEquals("3日。", words[0].text)
        assertEquals("3日", words[0].lookupForm)
        assertEquals("みっか", words[0].reading)
    }

    @Test fun `single token counter expression is kept and its reading filled`() {
        val page = horizontal("3日", listOf(token("3日")))
        val words = page.lines.single().words
        assertEquals(1, words.size)
        assertEquals("3日", words[0].text)
        assertEquals("3日", words[0].lookupForm)
        assertEquals("みっか", words[0].reading)
    }

    @Test fun `full-width digits merge with their counter`() {
        val page = horizontal("３日", listOf(token("３"), token("日")))
        val words = page.lines.single().words
        assertEquals(1, words.size)
        assertEquals("３日", words[0].text)
        assertEquals("３日", words[0].lookupForm)
        assertEquals("みっか", words[0].reading)
    }

    @Test fun `ordinary kanji words are not over-merged`() {
        // A single token 一日中 is a word, not a numeric box; it stays untouched.
        val single = horizontal("一日中", listOf(token("一日中", "いちにちじゅう")))
        val singleWords = single.lines.single().words
        assertEquals(1, singleWords.size)
        assertEquals("一日中", singleWords[0].text)
        assertEquals("一日中", singleWords[0].lookupForm)
        assertEquals("いちにちじゅう", singleWords[0].reading)

        // A lone counter next to non-numeric text stays its own token.
        val lone = horizontal("日", listOf(token("日", "ひ")))
        val loneWords = lone.lines.single().words
        assertEquals(1, loneWords.size)
        assertEquals("日", loneWords[0].text)
        assertEquals("日", loneWords[0].lookupForm)
        assertEquals("ひ", loneWords[0].reading)
    }

    @Test fun `adjacent numeric expressions stay separate boxes`() {
        val page = horizontal("8月3日", listOf(token("8"), token("月"), token("3"), token("日")))
        val words = page.lines.single().words
        assertEquals(listOf("8月", "3日"), words.map { it.text })
        assertEquals(listOf("はちがつ", "みっか"), words.map { it.reading })
    }
}
