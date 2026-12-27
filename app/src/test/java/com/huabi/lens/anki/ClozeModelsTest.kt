package com.huabi.lens.anki

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for [ClozeModels]: cloze note-type detection rules and the
 * Huabi Lens cloze model's fields, templates and CSS.
 */
class ClozeModelsTest {

    // ─── Model spec ──────────────────────────────────────────────────────

    @Test fun `cloze spec uses Text and Back Extra fields`() {
        assertEquals("Huabi Lens Cloze", ClozeModels.SPEC.name)
        assertEquals(listOf("Text", "Back Extra"), ClozeModels.SPEC.fields)
        assertEquals(ClozeModels.BUILTIN_FIELDS, ClozeModels.SPEC.fields)
    }

    @Test fun `front template renders the cloze filter on Text`() {
        assertTrue(ClozeModels.SPEC.qfmt.contains("{{cloze:Text}}"))
        assertTrue(ClozeModels.SPEC.qfmt.contains("pt-q"))
    }

    @Test fun `back template reveals the cloze answer and gates Back Extra`() {
        assertTrue(ClozeModels.SPEC.afmt.contains("{{cloze:Text}}"))
        assertTrue(ClozeModels.SPEC.afmt.contains("{{#Back Extra}}"))
        assertTrue(ClozeModels.SPEC.afmt.contains("{{Back Extra}}"))
        assertTrue(ClozeModels.SPEC.afmt.contains("{{/Back Extra}}"))
        assertTrue(ClozeModels.SPEC.afmt.contains("pt-a"))
    }

    @Test fun `css styles cloze answers for light and dark cards`() {
        assertTrue(ClozeModels.SPEC.css.contains(".cloze"))
        assertTrue(ClozeModels.SPEC.css.contains(".night_mode"))
        assertTrue(ClozeModels.SPEC.css.contains("prefers-color-scheme:dark"))
        assertTrue(ClozeModels.SPEC.css.contains(".pt-cloze-front"))
        assertTrue(ClozeModels.SPEC.css.contains(".pt-cloze-back"))
    }

    @Test fun `spec contains no em dash in any field`() {
        for (part in listOf(
            ClozeModels.SPEC.name,
            ClozeModels.SPEC.css,
            ClozeModels.SPEC.qfmt,
            ClozeModels.SPEC.afmt,
        )) {
            assertFalse("em dash found in: $part", part.contains('\u2014'))
        }
    }

    // ─── Detection: true cases ───────────────────────────────────────────

    @Test fun `model type one is always cloze regardless of name or fields`() {
        assertTrue(ClozeModels.isClozeModel("My Cards", listOf("Prompt", "Answer"), 1))
        assertTrue(ClozeModels.isClozeModel("", listOf("Text", "Back Extra"), 1))
        assertTrue(ClozeModels.isClozeModel("Cloze", listOf("Front", "Back"), 1))
        assertTrue(ClozeModels.isClozeModel("Cloze", emptyList(), 1))
    }

    @Test fun `built-in Cloze name with Text and Back Extra is detected without type`() {
        assertTrue(ClozeModels.isClozeModel("Cloze", listOf("Text", "Back Extra"), 0))
    }

    @Test fun `cloze name is detected case-insensitively for non-basic field lists`() {
        assertTrue(ClozeModels.isClozeModel("CLOZE", listOf("Text", "Back Extra"), 0))
        assertTrue(ClozeModels.isClozeModel("My Cloze Cards", listOf("Sentence", "Extra"), 0))
        assertTrue(ClozeModels.isClozeModel("Cloze (custom)", listOf("Text"), 0))
    }

    @Test fun `renamed model is detected by Text plus Back Extra schema`() {
        assertTrue(ClozeModels.isClozeModel("My Custom Cards", listOf("Text", "Back Extra"), 0))
        assertTrue(ClozeModels.isClozeModel("Mining", listOf("Text", "BackExtra"), 0))
        assertTrue(ClozeModels.isClozeModel("Mining", listOf("Sentence", "Back Extra"), 0))
    }

    @Test fun `renamed model whose first field is named Cloze or Cloze Text is detected`() {
        assertTrue(ClozeModels.isClozeModel("Something", listOf("Cloze", "Extra"), 0))
        assertTrue(ClozeModels.isClozeModel("Something", listOf("Cloze Text", "Notes"), 0))
        assertTrue(ClozeModels.isClozeModel("Something", listOf("cloze"), 0))
    }

    @Test fun `field names are trimmed before schema detection`() {
        assertTrue(ClozeModels.isClozeModel("Custom", listOf(" Text ", " Back Extra "), 0))
    }

    // ─── Detection: false cases ──────────────────────────────────────────

    @Test fun `standard Basic model is not cloze`() {
        assertFalse(ClozeModels.isClozeModel("Basic", listOf("Front", "Back"), 0))
        assertFalse(ClozeModels.isClozeModel("Basic (and reversed card)", listOf("Front", "Back"), 0))
        assertFalse(ClozeModels.isClozeModel("Basic (type in the answer)", listOf("Front", "Back"), 0))
    }

    @Test fun `standard model named Cloze with only Front and Back stays Basic`() {
        assertFalse(ClozeModels.isClozeModel("Cloze", listOf("Front", "Back"), 0))
        assertFalse(ClozeModels.isClozeModel("My Cloze Vocab", listOf("Front", "Back", "Picture"), 0))
    }

    @Test fun `mining templates are not cloze`() {
        assertFalse(ClozeModels.isClozeModel("Lapis", listOf("Expression", "MainDefinition", "Sentence"), 0))
        assertFalse(ClozeModels.isClozeModel("Japanese Mining Note", listOf("Key", "Word", "PrimaryDefinition"), 0))
        assertFalse(ClozeModels.isClozeModel("Migaku Japanese", listOf("Sentence", "Target Word", "Definitions"), 0))
    }

    @Test fun `unknown custom model and empty fields are not cloze`() {
        assertFalse(ClozeModels.isClozeModel("My Custom Type", listOf("Lemma", "Notes", "Image"), 0))
        assertFalse(ClozeModels.isClozeModel("Empty", emptyList(), 0))
        assertFalse(ClozeModels.isClozeModel("Blank", listOf("   ", ""), 0))
    }

    @Test fun `text field alone without cloze name or Back Extra is not cloze`() {
        assertFalse(ClozeModels.isClozeModel("Reading Cards", listOf("Text", "Translation"), 0))
    }

    @Test fun `model type constant matches AnkiDroid convention`() {
        assertEquals(0, ClozeModels.MODEL_TYPE_STANDARD)
        assertEquals(1, ClozeModels.MODEL_TYPE_CLOZE)
    }
}
