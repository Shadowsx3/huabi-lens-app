package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM checks for the English/Latin lookup-key normalization folded into
 * tokenization, lookup, phrase matching and the GBA fallback.
 */
class LatinLookupKeyTest {

    private fun key(s: String) = LatinEngine.normalizeLatinLookupKey(s)

    @Test fun `typographic apostrophes fold to ascii`() {
        assertEquals("don't", key("don\u2019t"))
        assertEquals("it's", key("it\u2018s"))
        assertEquals("hero's", key("hero\u02BCs"))
        assertEquals("O'Neil", key("O\u2019Neil"))
    }

    @Test fun `nfkc expands ligatures and full width letters`() {
        assertEquals("fire", key("\uFB01re"))
        assertEquals("flame", key("\uFB02ame"))
        assertEquals("NEW GAME", key("\uFF2E\uFF25\uFF37 \uFF27\uFF21\uFF2D\uFF25"))
    }

    @Test fun `soft hyphen zero width and non breaking spaces normalize`() {
        assertEquals("Swordreenter", key("Sword\u00ADreenter"))
        assertEquals("reorder", key("re\u200Border"))
        assertEquals("a b c", key("a\u00A0b\u202Fc"))
    }

    @Test fun `already normal text is unchanged`() {
        assertEquals("New Game", key("New Game"))
        assertEquals("running", key("running"))
        assertEquals("", key(""))
    }

    @Test fun `folded keys are identical for the variants users actually type`() {
        assertEquals(key("it\u2019s").lowercase(), key("it's").lowercase())
        assertEquals(key("\uFB01re").lowercase(), key("fire").lowercase())
        assertEquals(key("don\u2019t").lowercase(), key("don't").lowercase())
    }

    @Test fun `single letter tokens are lookup worthy for English boxes`() {
        // One-letter words (I, a, menu labels A/B) must survive tokenization.
        assertTrue(LatinEngine.isLookupWorthyToken("I"))
        assertTrue(LatinEngine.isLookupWorthyToken("a"))
        assertTrue(LatinEngine.isLookupWorthyToken("A"))
        assertTrue(LatinEngine.isLookupWorthyToken("don't"))
        assertFalse(LatinEngine.isLookupWorthyToken(" "))
        assertFalse(LatinEngine.isLookupWorthyToken("..."))
        assertFalse(LatinEngine.isLookupWorthyToken("123"))
    }
}
