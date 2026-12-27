package com.huabi.lens.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionScreenDigestTest {

    private fun entry(id: String, text: String, tr: String, at: Long = 1L) =
        CompanionScreenDigest.Entry(id = id, at = at, text = text, translation = tr)

    @Test fun `coalesce joins wrapped Japanese lines without spaces`() {
        val raw = "今日はいい\n天気ですね。\n"
        assertEquals("今日はいい天気ですね。", CompanionScreenDigest.coalesce(raw))
    }

    @Test fun `coalesce drops punctuation and number-only noise`() {
        val raw = "……\n12\n| --- |\n本当の台詞です\n\n!!!\n"
        assertEquals("本当の台詞です", CompanionScreenDigest.coalesce(raw))
    }

    @Test fun `coalesce collapses repeated identical lines`() {
        val raw = "こんにちは\nこんにちは\n元気ですか"
        val merged = CompanionScreenDigest.coalesce(raw)
        assertEquals("こんにちは元気ですか", merged)
    }

    @Test fun `normalized key folds width case and punctuation`() {
        assertEquals("helloworld", CompanionScreenDigest.normalizedKey("ＨＥＬＬＯ,  World!"))
        assertEquals("こんにちは世界", CompanionScreenDigest.normalizedKey("こんにちは、世界！"))
    }

    @Test fun `similarity is high for near identical OCR`() {
        val a = CompanionScreenDigest.normalizedKey("今日はいい天気ですね")
        val b = CompanionScreenDigest.normalizedKey("今日はいい天気でずね")
        assertTrue(CompanionScreenDigest.similarity(a, b) >= 0.82)
    }

    @Test fun `first translated scan becomes current and history entry`() {
        val update = CompanionScreenDigest.merge(
            emptyList(),
            "こんにちは世界",
            "Hello world",
            now = 1000L,
            newId = "id-1",
        )
        assertEquals("こんにちは世界", update.currentText)
        assertEquals("Hello world", update.currentTranslation)
        assertEquals("id-1", update.currentId)
        assertFalse(update.currentMatchedExisting)
        assertTrue(update.newEntryAdded)
        assertTrue(update.historyChanged)
        assertEquals(1, update.entries.size)
    }

    @Test fun `identical repeat scan does not duplicate history`() {
        val first = CompanionScreenDigest.merge(emptyList(), "Hello world", "Hola mundo", 1000L, "id-1")
        val second = CompanionScreenDigest.merge(first.entries, "Hello, world!", "Hola mundo", 2000L, "id-2")
        assertEquals(1, second.entries.size)
        assertFalse(second.newEntryAdded)
        assertEquals("id-1", second.currentId)
        assertEquals("Hello world", second.currentText)
    }

    @Test fun `longer overlapping scan completes previous entry in place`() {
        val first = CompanionScreenDigest.merge(emptyList(), "今日はいい", "Hoy hace buen", 1000L, "id-1")
        val second = CompanionScreenDigest.merge(
            first.entries,
            "今日はいい天気ですね",
            "Hoy hace buen tiempo",
            2000L,
            "id-2",
        )
        assertEquals(1, second.entries.size)
        assertFalse(second.newEntryAdded)
        assertTrue(second.historyChanged)
        assertEquals("今日はいい天気ですね", second.entries[0].text)
        assertEquals("Hoy hace buen tiempo", second.entries[0].translation)
        assertEquals("id-1", second.currentId)
    }

    @Test fun `shorter fragment keeps the complete line in current and history`() {
        val first = CompanionScreenDigest.merge(
            emptyList(),
            "今日はいい天気ですね",
            "Hoy hace buen tiempo",
            1000L,
            "id-1",
        )
        val second = CompanionScreenDigest.merge(first.entries, "いい天気", "Buen tiempo", 2000L, "id-2")
        assertEquals(1, second.entries.size)
        assertEquals("今日はいい天気ですね", second.currentText)
        assertEquals("Hoy hace buen tiempo", second.currentTranslation)
        assertFalse(second.newEntryAdded)
    }

    @Test fun `near identical OCR read refreshes instead of duplicating`() {
        val first = CompanionScreenDigest.merge(
            emptyList(),
            "今日はいい天気ですね",
            "Hoy hace buen tiempo",
            1000L,
            "id-1",
        )
        val second = CompanionScreenDigest.merge(
            first.entries,
            "今日はいい天気でずね",
            "Hoy hace buen tiempo",
            2000L,
            "id-2",
        )
        assertEquals(1, second.entries.size)
        assertFalse(second.newEntryAdded)
        assertFalse(second.currentText.contains("でずね"))
    }

    @Test fun `untranslated compact scan updates current without polluting history`() {
        val first = CompanionScreenDigest.merge(emptyList(), "Hello world", "Hola mundo", 1000L, "id-1")
        val second = CompanionScreenDigest.merge(first.entries, "Good morning", "", 2000L, "id-2")
        assertEquals("Good morning", second.currentText)
        assertEquals("", second.currentTranslation)
        assertFalse(second.newEntryAdded)
        assertFalse(second.historyChanged)
        assertEquals(1, second.entries.size)
    }

    @Test fun `untranslated exact repeat reuses the known translation`() {
        val first = CompanionScreenDigest.merge(emptyList(), "Hello world", "Hola mundo", 1000L, "id-1")
        val second = CompanionScreenDigest.merge(first.entries, "Hello world", "", 2000L, "id-2")
        assertEquals("Hola mundo", second.currentTranslation)
        assertEquals(1, second.entries.size)
    }

    @Test fun `new translated screen goes to the top of history`() {
        val first = CompanionScreenDigest.merge(emptyList(), "Line one", "Línea uno", 1000L, "id-1")
        val second = CompanionScreenDigest.merge(first.entries, "Line two", "Línea dos", 2000L, "id-2")
        assertEquals(2, second.entries.size)
        assertEquals("id-2", second.entries[0].id)
        assertEquals("id-1", second.entries[1].id)
        assertEquals("Line two", second.currentText)
    }

    @Test fun `re-scanning an old line moves it back to the top without duplicating`() {
        val first = CompanionScreenDigest.merge(emptyList(), "Line one", "Línea uno", 1000L, "id-1")
        val second = CompanionScreenDigest.merge(first.entries, "Line two", "Línea dos", 2000L, "id-2")
        val third = CompanionScreenDigest.merge(second.entries, "Line one", "Línea uno", 3000L, "id-3")
        assertEquals(2, third.entries.size)
        assertEquals("id-1", third.entries[0].id)
        assertFalse(third.newEntryAdded)
        assertTrue(third.historyChanged)
    }

    @Test fun `empty or noise-only scan leaves history untouched`() {
        val first = CompanionScreenDigest.merge(emptyList(), "Line one", "Línea uno", 1000L, "id-1")
        val noise = CompanionScreenDigest.merge(first.entries, "……\n12", "___", 2000L, "id-2")
        assertEquals("", noise.currentText)
        assertFalse(noise.historyChanged)
        assertEquals(1, noise.entries.size)
    }
}
