package com.huabi.lens.ui

import com.huabi.lens.ankiexport.AnkiExportClozeFields
import com.huabi.lens.ankiexport.AnkiExportFields
import com.huabi.lens.ankiexport.AnkiExportNote
import com.huabi.lens.ankiexport.AnkiExportNoteKind
import com.huabi.lens.ankiexport.AnkiExportPreview
import com.huabi.lens.ankiexport.AnkiExportSelection
import com.huabi.lens.ankiexport.AnkiExportWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure checks for the export screen's view state and sample-card inputs. */
class AnkiDeckExportLogicTest {

    private fun preview(notes: Int, cards: Int = notes) = AnkiExportPreview(noteCount = notes, cardCount = cards)

    @Test
    fun `export is enabled only when loaded idle and at least one note exists`() {
        val ready = AnkiDeckExportUiState(loaded = true, preview = preview(3))
        assertTrue(ready.canExport)

        assertFalse("not loaded yet", AnkiDeckExportUiState(loading = true, preview = preview(3)).canExport)
        assertFalse("nothing selected", AnkiDeckExportUiState(loaded = true, preview = AnkiExportPreview()).canExport)
        assertFalse("already busy", ready.copy(busy = true).canExport)
        assertFalse("load error", ready.copy(loadError = "boom").copy(loaded = false).canExport)
    }

    @Test
    fun `default state starts with the default deck name and both sources on`() {
        val state = AnkiDeckExportUiState()
        assertEquals(AnkiExportWriter.DEFAULT_DECK_NAME, state.deckName)
        assertEquals(AnkiExportWriter.DEFAULT_DECK_NAME, state.deckPreviewName)
        assertEquals(AnkiExportSelection(), state.selection)
        assertTrue(state.selection.includeReview)
        assertTrue(state.selection.includeWordLog)
        assertTrue(state.selection.includeSuspended)
        assertTrue(state.selection.preserveScheduling)
        assertFalse(state.selection.reverseCards)
        assertTrue("keep decks is on by default", state.selection.keepDecks)
        assertEquals(AnkiExportPreview(), state.preview)
        assertEquals(null, state.result)
        assertEquals(null, state.error)
    }

    @Test
    fun `preview carries deck and cloze counts with safe defaults`() {
        val empty = AnkiExportPreview()
        assertEquals(0, empty.deckCount)
        assertEquals(0, empty.clozeNoteCount)
        val preview = AnkiExportPreview(
            noteCount = 3,
            cardCount = 4,
            deckCount = 2,
            clozeNoteCount = 1,
        )
        assertEquals(2, preview.deckCount)
        assertEquals(1, preview.clozeNoteCount)
        assertFalse(preview.isEmpty)
    }

    @Test
    fun `new note fields default to a basic note in the requested deck`() {
        val note = AnkiExportNote(fields = listOf("食べる"))
        assertEquals(AnkiExportNoteKind.BASIC, note.kind)
        assertEquals("", note.clozeText)
        assertEquals(null, note.deckName)
        val cloze = note.copy(kind = AnkiExportNoteKind.CLOZE, clozeText = "{{c1::食べる}}")
        assertEquals(AnkiExportNoteKind.CLOZE, cloze.kind)
        assertEquals("{{c1::食べる}}", cloze.clozeText)
        assertEquals(listOf("Text", "Back Extra"), AnkiExportClozeFields.NAMES)
        assertEquals(2, AnkiExportClozeFields.COUNT)
        assertEquals("Back Extra", AnkiExportClozeFields.field(listOf("Text", "Back Extra"), 1))
        assertEquals("", AnkiExportClozeFields.field(listOf("only"), 1))
    }

    @Test
    fun `result keeps its saved-copy labels independent from the cache file`() {
        val result = AnkiDeckExportResultUi(
            fileName = "Huabi-Lens-Huabi-Lens-2026-12-28.apkg",
            deckName = "Huabi Lens",
            noteCount = 12,
            cardCount = 15,
            mediaCount = 2,
            sizeBytes = 4096L,
        )
        assertEquals(null, result.savedAs)
        val saved = result.copy(savedAs = "Study/Huabi-Lens.apkg", savedUri = "content://downloads/42")
        assertEquals("Study/Huabi-Lens.apkg", saved.savedAs)
        assertEquals(result.fileName, saved.fileName)
        assertEquals(15, saved.cardCount)
    }

    @Test
    fun `sample note exposes the six fields the preview reads`() {
        val note = AnkiExportNote(
            fields = listOf("食べる", "たべる", "to eat", "ご飯を食べる。", "Japanese", "reader"),
            tags = listOf("huabi-lens", "lang::ja"),
        )
        assertEquals("食べる", AnkiExportFields.field(note.fields, AnkiExportFields.WORD))
        assertEquals("たべる", AnkiExportFields.field(note.fields, AnkiExportFields.READING))
        assertEquals("to eat", AnkiExportFields.field(note.fields, AnkiExportFields.MEANING))
        assertEquals("ご飯を食べる。", AnkiExportFields.field(note.fields, AnkiExportFields.SENTENCE))
        assertEquals("Japanese", AnkiExportFields.field(note.fields, AnkiExportFields.LANGUAGE))
        assertEquals("reader", AnkiExportFields.field(note.fields, AnkiExportFields.SOURCE))
        // Short notes never crash the preview.
        assertEquals("", AnkiExportFields.field(listOf("only"), AnkiExportFields.MEANING))
        assertEquals("", AnkiExportFields.field(emptyList(), AnkiExportFields.WORD))
    }
}
