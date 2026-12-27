package com.huabi.lens.dictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [sanitizeTokens], [chunkTextForAnalysis] and the Provider seams that use
 * them: malformed analyzer output (surface drift, bad offsets, overlap,
 * "*" readings) is repaired or dropped; very long text is chunked at safe
 * boundaries with original-text offsets preserved; ordinary input stays a
 * single chunk and a sanitized token list tiles cleanly.
 */
class JapaneseTokenizerSanitizeTest {

    private fun tok(
        surface: String,
        begin: Int,
        end: Int,
        cat: JaCategory = JaCategory.NOUN,
        dict: String = surface,
        norm: String = dict,
        reading: String? = null,
        oov: Boolean = false,
        form: String? = null,
        conj: Boolean = false,
    ) = JaToken(
        surface = surface, begin = begin, end = end, category = cat,
        dictionaryForm = dict, normalizedForm = norm, reading = reading, isOov = oov,
        inflectionForm = form, isConjunctiveParticle = conj,
    )

    @Test
    fun `surface drift and star fields are repaired`() {
        val text = "ｺﾝﾆﾁﾊ"
        val widened = tok("コンニチハ", 0, 5, dict = "*", norm = "*", reading = "*")
        val out = sanitizeTokens(text, listOf(widened))
        assertEquals(1, out.size)
        assertEquals("ｺﾝﾆﾁﾊ", out[0].surface)
        assertEquals("ｺﾝﾆﾁﾊ", out[0].dictionaryForm)
        assertEquals("ｺﾝﾆﾁﾊ", out[0].normalizedForm)
        assertNull(out[0].reading)
        assertEquals(0, out[0].begin)
        assertEquals(5, out[0].end)
    }

    @Test
    fun `valid tokens are returned unchanged`() {
        val text = "今日は"
        val t1 = tok("今日", 0, 2, reading = "キョウ")
        val t2 = tok("は", 2, 3, cat = JaCategory.PARTICLE, reading = "ワ")
        val out = sanitizeTokens(text, listOf(t1, t2))
        assertEquals(listOf(t1, t2), out)
        assertSame(t1, out[0])
        assertSame(t2, out[1])
    }

    @Test
    fun `out of bounds overlapping and empty tokens are dropped`() {
        val text = "今日は"
        val tokens = listOf(
            tok("今日", 0, 2),
            tok("日", 1, 2), // overlaps the previous token
            tok("は", 2, 9), // end beyond text
            tok("は", 2, 3, cat = JaCategory.PARTICLE),
            tok("", 3, 3), // zero width
            tok("x", 4, 5), // starts beyond text
        )
        val out = sanitizeTokens(text, tokens)
        assertEquals(listOf(0 to 2, 2 to 3), out.map { it.begin to it.end })
        assertEquals(listOf("今日", "は"), out.map { it.surface })
    }

    @Test
    fun `unsorted token is dropped rather than producing overlapping spans`() {
        val text = "あいう"
        val out = sanitizeTokens(text, listOf(tok("い", 1, 2), tok("あ", 0, 1)))
        assertEquals(listOf("い"), out.map { it.surface })
    }

    @Test
    fun `short text is one chunk and long text splits at sentence boundaries`() {
        assertEquals(emptyList<TextChunk>(), chunkTextForAnalysis(""))
        assertEquals(listOf(TextChunk(0, 6)), chunkTextForAnalysis("今日は晴れ。"))
        assertEquals(listOf(TextChunk(0, 6)), chunkTextForAnalysis("今日は晴れ。", maxChars = 100))

        val sentence = "これはテストです。"
        val long = sentence.repeat(10) // 90 chars
        val chunks = chunkTextForAnalysis(long, maxChars = 16)
        assertTrue(chunks.size > 1)
        assertEquals(long, chunks.joinToString("") { long.substring(it.start, it.end) })
        var expectedStart = 0
        for (c in chunks) {
            assertEquals(expectedStart, c.start)
            assertTrue("non-empty chunk", c.end > c.start)
            assertTrue("chunk within limit", c.end - c.start <= 16)
            assertEquals('。', long[c.end - 1])
            expectedStart = c.end
        }
        assertEquals(long.length, expectedStart)
    }

    @Test
    fun `hard split never cuts a surrogate pair`() {
        val kanji = "\uD842\uDF9F" // 𠮟, a supplementary-plane kanji
        val text = "a".repeat(9) + kanji + "b".repeat(12)
        val chunks = chunkTextForAnalysis(text, maxChars = 10)
        assertEquals(text, chunks.joinToString("") { text.substring(it.start, it.end) })
        for (c in chunks) {
            val piece = text.substring(c.start, c.end)
            assertTrue("no dangling high surrogate", piece.lastOrNull()?.isHighSurrogate() != true)
            assertTrue("no dangling low surrogate", piece.firstOrNull()?.isLowSurrogate() != true)
        }
        // The surrogate pair stayed in the first chunk (9 + 2 = 11 chars).
        assertEquals(11, chunks[0].end - chunks[0].start)
    }

    @Test
    fun `newline boundary is preferred inside the window`() {
        val text = "a".repeat(30) + "\n" + "b".repeat(30)
        val chunks = chunkTextForAnalysis(text, maxChars = 40)
        assertEquals(listOf(TextChunk(0, 31), TextChunk(31, 61)), chunks)
    }

    @Test
    fun `Provider sanitizes even a test tokenizer override`() {
        val fake = object : JapaneseTokenizer {
            override fun analyze(text: String): List<JaToken> =
                listOf(tok("WRONG", 0, text.length, dict = "*", norm = "*", reading = "*"))
        }
        SudachiJapaneseTokenizer.Provider.tokenizerOverrideForTest = fake
        try {
            val out = SudachiJapaneseTokenizer.Provider.analyze("今日")
            assertEquals(1, out.size)
            assertEquals("今日", out[0].surface)
            assertEquals("今日", out[0].dictionaryForm)
            assertNull(out[0].reading)
        } finally {
            SudachiJapaneseTokenizer.Provider.tokenizerOverrideForTest = null
        }
    }
}
