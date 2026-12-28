package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Normalizer

/**
 * Pure-JVM pins for Thai text helpers shared by the engine and short-text
 * counter: lookup-worthiness, canonicalization / lookup fallback candidates,
 * and TCC handling of digits, repetition marks and non-BMP symbols.
 */
class ThaiTextNormalizationTest {

    // ── Lookup worthiness ────────────────────────────────────────────────

    @Test fun `thai words with combining marks and single syllables are lookup worthy`() {
        for (word in listOf("ไป", "มา", "น้ำ", "ก็", "เป๊ะ", "ผู้ใหญ่", "สวัสดีครับ", "เอาะ", "กำ")) {
            assertTrue("expected lookup-worthy: $word", isThaiLookupWorthy(word))
        }
    }

    @Test fun `thai digits punctuation and bare marks are not lookup worthy`() {
        for (token in listOf(
            "๐", "๑๒๓", "๕๐", "ๆ", "ฯ", "฿", "฿๕๐", "๏", "๚", "๛",
            "้", "์", "ํ", "ั", "ำ", "า", "เ", " ", "abc", "123", "!", "",
        )) {
            assertFalse("expected NOT lookup-worthy: '$token'", isThaiLookupWorthy(token))
        }
    }

    @Test fun `mixed tokens with a thai consonant remain lookup worthy`() {
        assertTrue(isThaiLookupWorthy("ก็ๆ"))
        assertTrue(isThaiLookupWorthy("ๆดี"))
        assertTrue(isThaiLookupWorthy("๕๐บาท"))
    }

    // ── Canonicalization / lookup candidates ─────────────────────────────

    @Test fun `canonical thai text is left unchanged`() {
        for (word in listOf("น้ำ", "กิน", "ก็", "สวัสดีครับ", "ผู้ใหญ่", "กิ่", "เอา")) {
            assertEquals(word, ThaiTextNormalization.canonicalize(word))
            assertEquals(listOf(word), ThaiTextNormalization.lookupCandidates(word))
        }
    }

    @Test fun `decomposed sara am is recomposed for lookup`() {
        // NFKC expands SARA AM (ำ) into NIKHAHIT + SARA AA, keeping the tone first.
        val decomposed = Normalizer.normalize("น้ำ", Normalizer.Form.NFKC)
        assertTrue("NFKC must change the spelling for this test", decomposed != "น้ำ")
        assertEquals("น้ำ", ThaiTextNormalization.canonicalize(decomposed))
        assertEquals(listOf(decomposed, "น้ำ"), ThaiTextNormalization.lookupCandidates(decomposed))

        // Tone typed between NIKHAHIT and SARA AA (a common OCR spelling).
        val toneMiddle = "น\u0E4D\u0E49\u0E32"
        assertEquals("น้ำ", ThaiTextNormalization.canonicalize(toneMiddle))
        assertEquals(listOf(toneMiddle, "น้ำ"), ThaiTextNormalization.lookupCandidates(toneMiddle))
    }

    @Test fun `tone mark written before the vowel is reordered after it`() {
        val swapped = "ก\u0E48\u0E34" // ก ่ ิ -> กิ่
        assertEquals("กิ่", ThaiTextNormalization.canonicalize(swapped))
        assertEquals(listOf(swapped, "กิ่"), ThaiTextNormalization.lookupCandidates(swapped))
        // Tone before SARA AM is standard (น้ำ), not reordered away.
        assertEquals("น้ำ", ThaiTextNormalization.canonicalize("น้ำ"))
    }

    @Test fun `invisible characters are stripped from lookup candidates only`() {
        val zwsp = "กิ\u200Bน"
        assertEquals(listOf(zwsp, "กิน"), ThaiTextNormalization.lookupCandidates(zwsp))
        assertEquals("กิน", ThaiTextNormalization.canonicalize(zwsp))
        // Soft hyphen / BOM / word joiner too.
        assertEquals("กิน", ThaiTextNormalization.canonicalize("\uFEFFก\u00ADิน\u2060"))
    }

    @Test fun `lookup candidates dedupe and drop empty strings`() {
        assertEquals(listOf("กิ\u200Bน", "กิน"), ThaiTextNormalization.lookupCandidates("กิ\u200Bน"))
        // Decomposed + ZWSP: stripped first, then recomposed.
        val messy = "น\u200B\u0E4D\u0E49\u0E32"
        assertEquals(
            listOf(messy, "น\u0E4D\u0E49\u0E32", "น้ำ"),
            ThaiTextNormalization.lookupCandidates(messy),
        )
        assertEquals(emptyList<String>(), ThaiTextNormalization.lookupCandidates(""))
        assertEquals(listOf("\u200B"), ThaiTextNormalization.lookupCandidates("\u200B"))
    }

    // ── TCC edge cases ───────────────────────────────────────────────────

    @Test fun `thai digits and repetition mark form individual clusters`() {
        assertEquals(listOf("๑", "๒", "๓"), ThaiCharacterCluster.clusters("๑๒๓"))
        assertEquals("๑๒๓", ThaiCharacterCluster.clusters("๑๒๓").joinToString(""))
        val boundaries = ThaiCharacterCluster.tccBoundaryArray("๑๒๓")
        assertTrue(boundaries[1] && boundaries[2] && boundaries[3])

        assertEquals(listOf("ดี", "ๆ"), ThaiCharacterCluster.clusters("ดีๆ"))
        assertEquals(listOf("ก", "รุ", "ง", "เท", "พ", "ฯ"), ThaiCharacterCluster.clusters("กรุงเทพฯ"))
    }

    @Test fun `non-BMP symbols stay one cluster and never get a mid-surrogate boundary`() {
        val text = "ก😀ข"
        val clusters = ThaiCharacterCluster.clusters(text)
        assertEquals(listOf("ก", "😀", "ข"), clusters)
        assertEquals(text, clusters.joinToString(""))
        val boundaries = ThaiCharacterCluster.tccBoundaryArray(text)
        assertEquals(text.length + 1, boundaries.size)
        assertTrue(boundaries[1]) // after ก
        assertFalse("no boundary inside the surrogate pair", boundaries[2])
        assertTrue(boundaries[3]) // after 😀
        assertTrue(boundaries[4]) // after ข
    }
}
