package com.huabi.lens.ui

import com.huabi.lens.AnkiManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for cloze note-type detection, starter mappings and field
 * assembly in [AnkiCardTypeMapper], plus the cloze [ContentSource] wiring.
 */
class AnkiClozeCardTypeTest {

    private fun model(
        name: String,
        fields: List<String>,
        type: Int = 0,
        id: Long = 100L,
    ) = AnkiManager.ModelInfo(id = id, name = name, fieldNames = fields, type = type)

    private val BUILTIN_CLOZE = model("Cloze", listOf("Text", "Back Extra"), type = 1)

    private fun sampleOutputs() = CardOutputs(
        expression = "expr",
        expressionFurigana = "expr[fur]",
        reading = "kana",
        sentence = "sent",
        sentenceFurigana = "sent[fur]",
        sentenceTranslation = "trans",
        picture = "pic.jpg",
        wordAudio = "[sound:word.wav]",
        sentenceAudio = "[sound:sentence.wav]",
        definition = "<div>def</div>",
        examples = "<div>ex</div>",
        frequency = "★★★",
        partOfSpeech = "noun",
        wordsTable = "<table>words</table>",
        notes = "my note",
        glossary = "<div class=\"yomitan-glossary\">all</div>",
        glossaryPrimary = "<div class=\"yomitan-glossary\">first</div>",
        pitchPosition = "0,2",
        frequencyValues = "<ul><li>★★★</li></ul>",
        frequencyStylized = "<div class=\"frequencies__group\"></div>",
        frequencyHarmonic = "1234",
        vocabularyCardFlag = "x",
        sentenceCardFlag = "",
        targetedSentenceCardFlag = "",
        alwaysOnMarker = "x",
        cloze = "友達に{{c1::聞いた}}",
        clozeBackExtra = "I heard it<br><br><div>def</div>",
        cardAudio = "[sound:sentence.wav]",
    )

    // ─── Detection through the mapper ────────────────────────────────────

    @Test fun `built-in cloze model is recognised`() {
        assertTrue(AnkiCardTypeMapper.isClozeModel(BUILTIN_CLOZE))
    }

    @Test fun `cloze model is detected by type even with renamed fields`() {
        assertTrue(AnkiCardTypeMapper.isClozeModel(model("Kana Gaps", listOf("Prompt", "Answer"), type = 1)))
    }

    @Test fun `cloze model is detected by name when type was dropped`() {
        assertTrue(AnkiCardTypeMapper.isClozeModel(model("Cloze", listOf("Text", "Back Extra"))))
        assertTrue(AnkiCardTypeMapper.isClozeModel(model("Cloze (custom)", listOf("Text", "Extra"))))
    }

    @Test fun `basic and mining models are not cloze`() {
        assertFalse(AnkiCardTypeMapper.isClozeModel(model("Basic", listOf("Front", "Back"))))
        assertFalse(AnkiCardTypeMapper.isClozeModel(model("Lapis", listOf("Expression", "MainDefinition"))))
        assertFalse(AnkiCardTypeMapper.isClozeModel(model("Migaku Japanese", listOf("Sentence", "Target Word"))))
        assertFalse(AnkiCardTypeMapper.isClozeModel(model("JPMN", listOf("Word", "PrimaryDefinition"))))
    }

    // ─── Starter defaults ────────────────────────────────────────────────

    @Test fun `built-in cloze model maps Text to CLOZE and Back Extra to CLOZE_BACK_EXTRA`() {
        val mapping = AnkiCardTypeMapper.defaultsForModel(BUILTIN_CLOZE, CardMode.SENTENCE)
        assertEquals(ContentSource.CLOZE, mapping["Text"])
        assertEquals(ContentSource.CLOZE_BACK_EXTRA, mapping["Back Extra"])
        assertEquals(setOf("Text", "Back Extra"), mapping.keys)
    }

    @Test fun `same defaults apply in word mode`() {
        val word = AnkiCardTypeMapper.defaultsForModel(BUILTIN_CLOZE, CardMode.WORD)
        val sentence = AnkiCardTypeMapper.defaultsForModel(BUILTIN_CLOZE, CardMode.SENTENCE)
        assertEquals(sentence, word)
    }

    @Test fun `cloze name alone with Text and Back Extra gets cloze defaults`() {
        val mapping = AnkiCardTypeMapper.defaultsForModel(
            model("Cloze", listOf("Text", "Back Extra"), type = 0),
            CardMode.SENTENCE,
        )
        assertEquals(ContentSource.CLOZE, mapping["Text"])
        assertEquals(ContentSource.CLOZE_BACK_EXTRA, mapping["Back Extra"])
    }

    @Test fun `renamed custom cloze fields fall back to first cloze and second back extra`() {
        val mapping = AnkiCardTypeMapper.defaultsForModel(
            model("Kana Gaps", listOf("Prompt", "Answer"), type = 1),
            CardMode.SENTENCE,
        )
        assertEquals(ContentSource.CLOZE, mapping["Prompt"])
        assertEquals(ContentSource.CLOZE_BACK_EXTRA, mapping["Answer"])
    }

    @Test fun `custom cloze model maps extra content fields by name`() {
        val m = model(
            "My Cloze Deck",
            listOf("Text", "Extra", "Translation", "Reading", "Definition", "Notes", "Picture"),
            type = 1,
        )
        val mapping = AnkiCardTypeMapper.defaultsForModel(m, CardMode.SENTENCE)
        assertEquals(ContentSource.CLOZE, mapping["Text"])
        assertEquals(ContentSource.CLOZE_BACK_EXTRA, mapping["Extra"])
        assertEquals(ContentSource.SENTENCE_TRANSLATION, mapping["Translation"])
        assertEquals(ContentSource.READING, mapping["Reading"])
        assertEquals(ContentSource.DEFINITION, mapping["Definition"])
        assertEquals(ContentSource.NOTES, mapping["Notes"])
        assertEquals(ContentSource.PICTURE, mapping["Picture"])
    }

    @Test fun `custom cloze model maps audio slots including single Audio field`() {
        val m = model(
            "Cloze Audio",
            listOf("Text", "Back Extra", "Audio"),
            type = 1,
        )
        val mapping = AnkiCardTypeMapper.defaultsForModel(m, CardMode.SENTENCE)
        assertEquals(ContentSource.CARD_AUDIO, mapping["Audio"])
        assertEquals(ContentSource.CLOZE_BACK_EXTRA, mapping["Back Extra"])

        val split = model(
            "Cloze Split Audio",
            listOf("Text", "Back Extra", "Sentence Audio", "Word Audio", "ExpressionAudio"),
            type = 1,
        )
        val splitMapping = AnkiCardTypeMapper.defaultsForModel(split, CardMode.WORD)
        assertEquals(ContentSource.SENTENCE_AUDIO, splitMapping["Sentence Audio"])
        assertEquals(ContentSource.WORD_AUDIO, splitMapping["Word Audio"])
        assertEquals(ContentSource.WORD_AUDIO, splitMapping["ExpressionAudio"])
    }

    @Test fun `cloze model defaults do not invent fields the model lacks`() {
        val mapping = AnkiCardTypeMapper.clozeDefaultsForModel(
            model("Cloze", listOf("Text", "Back Extra", "Back"), type = 1),
        )
        assertEquals(ContentSource.CLOZE, mapping["Text"])
        assertEquals(ContentSource.CLOZE_BACK_EXTRA, mapping["Back Extra"])
        assertEquals(ContentSource.CLOZE_BACK_EXTRA, mapping["Back"])
        assertFalse(mapping.containsKey("Notes"))
        assertFalse(mapping.containsKey("Picture"))
        assertFalse(mapping.containsKey("Translation"))
    }

    @Test fun `single field cloze model maps its only field to CLOZE`() {
        val mapping = AnkiCardTypeMapper.defaultsForModel(
            model("Cloze One Field", listOf("Cloze"), type = 1),
            CardMode.WORD,
        )
        assertEquals(mapOf("Cloze" to ContentSource.CLOZE), mapping)
    }

    @Test fun `cloze detection wins over Migaku name when the model is a cloze type`() {
        val migakuFields = listOf(
            "Sentence", "Translation", "Target Word", "Definitions", "Screenshot",
            "Sentence Audio", "Word Audio", "Example Sentences",
            "Is Vocabulary Card", "Is Audio Card",
        )
        val hybrid = model("Migaku Cloze", migakuFields, type = 1)
        val mapping = AnkiCardTypeMapper.defaultsForModel(hybrid, CardMode.SENTENCE)
        assertEquals(ContentSource.CLOZE, mapping["Sentence"])
        assertEquals(ContentSource.SENTENCE_TRANSLATION, mapping["Translation"])
        assertEquals(ContentSource.DEFINITION, mapping["Definitions"])
        assertEquals(ContentSource.SENTENCE_AUDIO, mapping["Sentence Audio"])
        assertEquals(ContentSource.WORD_AUDIO, mapping["Word Audio"])
        assertEquals(ContentSource.PICTURE, mapping["Screenshot"])
        assertFalse(mapping.containsKey("Is Vocabulary Card"))
    }

    @Test fun `standard Migaku model is unaffected by cloze support`() {
        val migakuFields = listOf(
            "Sentence", "Translation", "Target Word", "Definitions", "Screenshot",
            "Sentence Audio", "Word Audio", "Example Sentences",
            "Is Vocabulary Card", "Is Audio Card",
        )
        val mapping = AnkiCardTypeMapper.defaultsForModel(
            model("Migaku Japanese", migakuFields, type = 0),
            CardMode.SENTENCE,
        )
        assertEquals(ContentSource.SENTENCE_FURIGANA, mapping["Sentence"])
        assertEquals(ContentSource.EXPRESSION_FURIGANA, mapping["Target Word"])
        assertEquals(ContentSource.VOCABULARY_CARD_FLAG, mapping["Is Vocabulary Card"])
    }

    @Test fun `standard model named Cloze with Basic fields keeps Basic behavior`() {
        val m = model("Cloze", listOf("Front", "Back"), type = 0)
        assertTrue(AnkiCardTypeMapper.isBasicShape(m.fieldNames))
        assertFalse(AnkiCardTypeMapper.isClozeModel(m))
        assertTrue(AnkiCardTypeMapper.defaultsForModel(m, CardMode.WORD).isEmpty())
    }

    @Test fun `cloze defaults skip blank field names`() {
        val mapping = AnkiCardTypeMapper.clozeDefaultsForModel(
            model("Odd", listOf("Text", " ", "Back Extra"), type = 1),
        )
        assertEquals(mapOf("Text" to ContentSource.CLOZE, "Back Extra" to ContentSource.CLOZE_BACK_EXTRA), mapping)
    }

    // ─── Assembly ────────────────────────────────────────────────────────

    @Test fun `assembleNote routes cloze outputs into a built-in Cloze note`() {
        val mapping = AnkiCardTypeMapper.defaultsForModel(BUILTIN_CLOZE, CardMode.SENTENCE)
        val fields = AnkiCardTypeMapper.assembleNote(
            modelFieldNames = BUILTIN_CLOZE.fieldNames,
            mapping = mapping,
            outputs = sampleOutputs(),
        )
        assertEquals(
            listOf("友達に{{c1::聞いた}}", "I heard it<br><br><div>def</div>"),
            fields,
        )
    }

    @Test fun `assembleNote keeps field order for a reordered cloze model`() {
        val mapping = mapOf(
            "Back Extra" to ContentSource.CLOZE_BACK_EXTRA,
            "Text" to ContentSource.CLOZE,
        )
        val fields = AnkiCardTypeMapper.assembleNote(
            modelFieldNames = listOf("Back Extra", "Text"),
            mapping = mapping,
            outputs = sampleOutputs(),
        )
        assertEquals(listOf("I heard it<br><br><div>def</div>", "友達に{{c1::聞いた}}"), fields)
    }

    @Test fun `assembleNote leaves an empty cloze output empty without first-field fallback`() {
        val outputs = sampleOutputs().copy(cloze = "", clozeBackExtra = "")
        val fields = AnkiCardTypeMapper.assembleNote(
            modelFieldNames = listOf("Text", "Back Extra"),
            mapping = mapOf("Text" to ContentSource.CLOZE, "Back Extra" to ContentSource.CLOZE_BACK_EXTRA),
            outputs = outputs,
        )
        assertEquals(listOf("", ""), fields)
    }

    @Test fun `assembleNote uses cloze value for extra Text fields when mapped`() {
        val fields = AnkiCardTypeMapper.assembleNote(
            modelFieldNames = listOf("Text", "Full Sentence", "Back Extra"),
            mapping = mapOf(
                "Text" to ContentSource.CLOZE,
                "Full Sentence" to ContentSource.SENTENCE,
                "Back Extra" to ContentSource.CLOZE_BACK_EXTRA,
            ),
            outputs = sampleOutputs(),
        )
        assertEquals(listOf("友達に{{c1::聞いた}}", "sent", "I heard it<br><br><div>def</div>"), fields)
    }

    // ─── ContentSource and CardOutputs wiring ────────────────────────────

    @Test fun `new cloze sources are content sources with literal labels and no em dash`() {
        for (source in listOf(ContentSource.CLOZE, ContentSource.CLOZE_BACK_EXTRA, ContentSource.CARD_AUDIO)) {
            assertEquals(ContentSource.Kind.CONTENT, source.kind)
            assertEquals(0, source.labelRes)
            assertEquals(0, source.descriptionRes)
            assertTrue(source.literalLabel.orEmpty().isNotBlank())
            assertTrue(source.literalDescription.orEmpty().isNotBlank())
            assertFalse(source.literalLabel.orEmpty().contains('\u2014'))
            assertFalse(source.literalDescription.orEmpty().contains('\u2014'))
        }
    }

    @Test fun `valueFor routes cloze back extra and card audio`() {
        val outputs = sampleOutputs()
        assertEquals("友達に{{c1::聞いた}}", outputs.valueFor(ContentSource.CLOZE))
        assertEquals("I heard it<br><br><div>def</div>", outputs.valueFor(ContentSource.CLOZE_BACK_EXTRA))
        assertEquals("[sound:sentence.wav]", outputs.valueFor(ContentSource.CARD_AUDIO))
    }

    @Test fun `existing audio field defaults table is unchanged by cloze sources`() {
        assertEquals(
            mapOf(
                "ExpressionAudio" to ContentSource.WORD_AUDIO,
                "SentenceAudio" to ContentSource.SENTENCE_AUDIO,
                "WordAudio" to ContentSource.WORD_AUDIO,
                "Word Audio" to ContentSource.WORD_AUDIO,
                "Sentence Audio" to ContentSource.SENTENCE_AUDIO,
            ),
            AnkiCardTypeMapper.AUDIO_FIELD_DEFAULTS,
        )
    }

    @Test fun `notes destination accepts CLOZE_BACK_EXTRA as a place for typed notes`() {
        assertTrue(
            NotesDestination.mapped(
                fieldNames = listOf("Text", "Back Extra"),
                mapping = mapOf("Text" to ContentSource.CLOZE, "Back Extra" to ContentSource.CLOZE_BACK_EXTRA),
            ),
        )
        assertFalse(
            NotesDestination.mapped(
                fieldNames = listOf("Text", "Back Extra"),
                mapping = mapOf("Text" to ContentSource.CLOZE, "Back Extra" to ContentSource.DEFINITION),
            ),
        )
        assertFalse(NotesDestination.mapped(listOf("Back Extra"), mapOf("Renamed" to ContentSource.CLOZE_BACK_EXTRA)))
    }
}
