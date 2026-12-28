package com.huabi.lens.ui.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM tests for dialogue log share/TSV export. */
class GbaDialogueLogExportTest {

    private fun entry(
        id: Int = 1,
        source: String,
        translation: String? = null,
        languageLabel: String = "Thai",
        languageCode: String = "th",
        words: List<GbaWordChip> = emptyList(),
        grammar: List<GbaGrammarNote> = emptyList(),
    ) = GbaDialogLogEntry(
        id = id,
        sourceText = source,
        studyText = source,
        translation = translation,
        languageLabel = languageLabel,
        languageCode = languageCode,
        words = words,
        grammarNotes = grammar,
    )

    @Test
    fun `plain text keeps thai and japanese lines with translations words and grammar`() {
        val thai = entry(
            id = 1,
            source = "สวัสดีครับ",
            translation = "Hello",
            words = listOf(
                GbaWordChip(
                    id = 1,
                    surface = "สวัสดี",
                    lookupForm = "สวัสดี",
                    reading = "",
                    definition = "hello\nworld",
                ),
            ),
            grammar = listOf(
                GbaGrammarNote(
                    id = "th-khrap",
                    pattern = "ครับ",
                    reading = "khrap",
                    meaning = "polite particle",
                ),
            ),
        )
        val japanese = entry(
            id = 2,
            source = "こんにちは",
            languageLabel = "Japanese",
            languageCode = "ja",
        )
        val text = GbaDialogueLogExport.toPlainText(listOf(thai, japanese), "Test Game")
        assertTrue(text.startsWith("Test Game - Dialogue log"))
        assertTrue(text.contains("1. [Thai] \nสวัสดีครับ\nTranslation: Hello"))
        assertTrue(text.contains("Words: สวัสดี = hello world"))
        assertTrue(text.contains("Grammar: ครับ (khrap) = polite particle"))
        assertTrue(text.contains("2. [Japanese] \nこんにちは"))
        // Missing translation omits the line instead of printing "null".
        assertFalse(text.contains("null"))
        assertFalse(text.contains('\u2014'))
    }

    @Test
    fun `empty log exports nothing and headerless title is optional`() {
        assertEquals("", GbaDialogueLogExport.toPlainText(emptyList(), "Game"))
        assertEquals("", GbaDialogueLogExport.toTsv(emptyList()))
        val single = entry(source = "สวัสดี", translation = "Hi")
        val text = GbaDialogueLogExport.toPlainText(listOf(single), "")
        assertTrue(text.startsWith("Dialogue log\n\n"))
        assertFalse(text.contains("Game"))
    }

    @Test
    fun `tsv escapes tabs newlines and backslashes and keeps one row per entry`() {
        val raw = "a\tb\nc\\d"
        val text = GbaDialogueLogExport.toTsv(
            listOf(
                entry(source = raw, translation = "line1\r\nline2\tend", languageLabel = "", languageCode = "th"),
            ),
        )
        val lines = text.trimEnd('\n').split('\n')
        assertEquals(2, lines.size)
        assertEquals("#\tLanguage\tSource\tTranslation\tWords\tGrammar", lines[0])
        val cells = lines[1].split('\t')
        assertEquals(6, cells.size)
        assertEquals("th", cells[1])
        assertEquals("a\\tb\\nc\\\\d", cells[2])
        assertEquals("line1\\nline2\\tend", cells[3])
    }

    @Test
    fun `plain text falls back to language code and study text when labels are blank`() {
        val text = GbaDialogueLogExport.toPlainText(
            listOf(
                GbaDialogLogEntry(
                    id = 1,
                    sourceText = "",
                    studyText = "努力学习",
                    languageLabel = "",
                    languageCode = "zh",
                ),
            ),
        )
        assertTrue(text.contains("[ZH] \n努力学习"))
    }
}
