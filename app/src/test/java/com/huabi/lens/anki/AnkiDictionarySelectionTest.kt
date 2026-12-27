package com.huabi.lens.anki

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests for dictionary inclusion/exclusion encoding and matching. */
class AnkiDictionarySelectionTest {

    @Test fun `keyFor names the built-in dictionary and imported dict ids`() {
        assertEquals(AnkiDictionarySelection.BUILT_IN_KEY, AnkiDictionarySelection.keyFor(false, null))
        assertEquals(AnkiDictionarySelection.BUILT_IN_KEY, AnkiDictionarySelection.keyFor(false, "x"))
        assertEquals("dict:d1", AnkiDictionarySelection.keyFor(true, "d1"))
        assertEquals("dict:", AnkiDictionarySelection.keyFor(true, null))
    }

    @Test fun `empty excluded set allows every dictionary`() {
        assertTrue(AnkiDictionarySelection.allows(emptySet(), AnkiDictionarySelection.BUILT_IN_KEY))
        assertTrue(AnkiDictionarySelection.allows(emptySet(), true, "d1"))
        assertTrue(AnkiDictionarySelection.allows(emptySet(), false, null))
    }

    @Test fun `excluded keys are the only ones blocked`() {
        val excluded = setOf(AnkiDictionarySelection.BUILT_IN_KEY, "dict:d2")
        assertFalse(AnkiDictionarySelection.allows(excluded, false, null))
        assertFalse(AnkiDictionarySelection.allows(excluded, true, "d2"))
        assertTrue(AnkiDictionarySelection.allows(excluded, true, "d1"))
        assertTrue(AnkiDictionarySelection.allows(excluded, true, "d3"))
    }

    @Test fun `toggle adds and removes a key`() {
        var excluded = emptySet<String>()
        excluded = AnkiDictionarySelection.toggle(excluded, "dict:d1")
        assertEquals(setOf("dict:d1"), excluded)
        excluded = AnkiDictionarySelection.toggle(excluded, AnkiDictionarySelection.BUILT_IN_KEY)
        assertEquals(setOf("dict:d1", AnkiDictionarySelection.BUILT_IN_KEY), excluded)
        excluded = AnkiDictionarySelection.toggle(excluded, "dict:d1")
        assertEquals(setOf(AnkiDictionarySelection.BUILT_IN_KEY), excluded)
        excluded = AnkiDictionarySelection.toggle(excluded, AnkiDictionarySelection.BUILT_IN_KEY)
        assertTrue(excluded.isEmpty())
    }

    @Test fun `empty or blank preference means nothing excluded`() {
        assertTrue(AnkiDictionarySelection.parse(null).isEmpty())
        assertTrue(AnkiDictionarySelection.parse("").isEmpty())
        assertTrue(AnkiDictionarySelection.parse("   ").isEmpty())
        assertEquals("", AnkiDictionarySelection.encode(emptySet()))
        assertEquals("", AnkiDictionarySelection.encode(setOf("  ", "")))
    }

    @Test fun `encode and parse round-trip every key`() {
        val excluded = setOf(
            AnkiDictionarySelection.BUILT_IN_KEY,
            "dict:d1",
            "dict:JMdict [2024-01-01]",
            "dict:明鏡",
        )
        val encoded = AnkiDictionarySelection.encode(excluded)
        assertTrue(encoded.isNotBlank())
        assertFalse(encoded.contains("\n"))
        assertFalse(encoded.contains(" "))
        assertEquals(excluded, AnkiDictionarySelection.parse(encoded))
    }

    @Test fun `encoding is order independent and ignores malformed or unknown text safely`() {
        val a = setOf("dict:b", "dict:a")
        val b = setOf("dict:a", "dict:b")
        assertEquals(AnkiDictionarySelection.encode(a), AnkiDictionarySelection.encode(b))
        assertEquals(emptySet<String>(), AnkiDictionarySelection.parse("not base64 !!!"))
        // Unknown keys round-trip but do not block known dictionaries.
        val parsed = AnkiDictionarySelection.parse(AnkiDictionarySelection.encode(setOf("dict:gone")))
        assertEquals(setOf("dict:gone"), parsed)
        assertTrue(AnkiDictionarySelection.allows(parsed, true, "d1"))
    }
}
