package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression pins from the open-corpus Thai audit for [MaximalMatchThaiSegmenter]
 * and [ThaiWordTrie]: Thai-digit number runs with separators (Python/Unicode
 * `\d` parity) and the web/OCR decomposed ordering นํ้า (tone after NIKHAHIT).
 */
class ThaiSegmenterCorpusRegressionTest {

    @Test
    fun `thai digits with separators stay a single non-thai number token`() {
        val seg = MaximalMatchThaiSegmenter(ThaiWordTrie.of(listOf("ดู", "ราคา", "บาท")))
        // Mirrors PyThaiNLP newmm (Unicode \d) instead of splitting at commas.
        assertEquals(listOf("๔๑,๔๒"), seg.segment("๔๑,๔๒"))
        assertEquals(listOf("๑,๒๕๐"), seg.segment("๑,๒๕๐"))
        assertEquals(listOf("๑,๒๕๐.๕๐"), seg.segment("๑,๒๕๐.๕๐"))
        assertEquals(listOf("ดู", " ", "๔๑,๔๒"), seg.segment("ดู ๔๑,๔๒"))
        assertEquals(listOf("๑๒๓"), seg.segment("๑๒๓"))

        val sentence = "ราคา๑,๒๕๐บาท"
        val tokens = seg.segment(sentence)
        assertEquals(listOf("ราคา", "๑,๒๕๐", "บาท"), tokens)
        assertEquals(sentence, tokens.joinToString(""))
        assertTrue(tokens.filter(::isThaiLookupWorthy).none { it.contains('๑') })
    }

    @Test
    fun `decomposed tone-after-nikhanit spelling matches the composed word`() {
        // น้ำ composed = น ้ ำ; web/OCR decomposed form = น ํ ้ า (tone after ํ).
        val altNam = "น\u0E4D\u0E49\u0E32"
        assertEquals("น\u0E4D\u0E49\u0E32", altNam)
        val altMaenam = "แม่" + altNam

        val seg = MaximalMatchThaiSegmenter(
            ThaiWordTrie.of(listOf("น้ำ", "แม่น้ำ", "น้ำแข็ง", "แข็ง")),
        )
        assertEquals(listOf(altNam), seg.segment(altNam))
        assertEquals(listOf(altMaenam), seg.segment(altMaenam))

        // Compound with the alternate spelling stays whole too, and the token
        // is the verbatim input (never rewritten to the composed spelling).
        val altIce = altNam + "แข็ง"
        val out = seg.segment(altIce)
        assertEquals(listOf(altIce), out)
        assertEquals(altIce, out.single())

        // Standard composed spelling and NFKC-decomposed (tone before ํ) still work.
        assertEquals(listOf("น้ำ"), seg.segment("น้ำ"))
        assertEquals(listOf("แม่น้ำ"), seg.segment("แม่น้ำ"))
        val nfkc = java.text.Normalizer.normalize("น้ำ", java.text.Normalizer.Form.NFKC)
        assertEquals(listOf(nfkc), seg.segment(nfkc))
    }
}
