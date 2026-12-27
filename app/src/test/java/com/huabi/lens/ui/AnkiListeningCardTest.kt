package com.huabi.lens.ui

import com.huabi.lens.AnkiManager
import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for the Listening preset and audio-front card tools:
 * Huabi Lens Listening spec, listening starter mappings, audio-only
 * front output, all-reveal back (including grammar), Basic listening
 * assembly and backward compatibility with the standard Basic flow.
 */
class AnkiListeningCardTest {

    private fun wordOutputs(
        audio: String? = "word.mp3",
        grammar: String = "<div class=\"pt-grammar\">GRAMMAR</div>",
        notes: String = "my note",
    ) = AnkiCardOutputBuilder.forWord(
        word = "猫",
        reading = "ねこ",
        pos = "noun",
        definitionHtml = "<div class=\"gl-panel\">cat</div>",
        freqScore = 2,
        pitch = emptyList(),
        frequencies = emptyList(),
        imageFilename = "pic.jpg",
        examplesHtml = "<div class=\"gl-rows\">例文</div>",
        audioFilename = audio,
        audioCredit = "CC BY",
        notes = notes,
        grammarHtml = grammar,
    )

    private fun sentenceOutputs(
        audio: String? = "sent.mp3",
        grammar: String = "<div class=\"pt-grammar\">GRAMMAR</div>",
        notes: String = "my note",
        selected: Set<String> = setOf("猫"),
    ) = AnkiCardOutputBuilder.forSentence(
        cardData = SentenceAnkiContentView.CardData(
            source = "猫が好き",
            target = "I like cats",
            words = listOf(SentenceAnkiHtmlBuilder.WordEntry("猫", "ねこ", "cat")),
            selectedWords = selected,
            screenshot = null,
            sourceLangId = SourceLangId.JA,
            notes = notes,
        ),
        imageFilename = "shot.jpg",
        audioFilename = audio,
        sentenceAudioCredit = "CC BY-SA",
        grammarHtml = grammar,
    )

    // ─── Preset model ────────────────────────────────────────────────────

    @Test fun `listening preset uses a sentinel id distinct from Default`() {
        assertEquals(-2L, AnkiListeningCard.MODEL_ID)
        assertTrue(AnkiListeningCard.MODEL_ID != -1L)
    }

    @Test fun `listening spec has audio front, replay audio and back fields`() {
        val spec = AnkiListeningCard.spec()
        assertEquals("Huabi Lens Listening", spec.name)
        assertEquals(listOf("AudioFront", "Audio", "Back"), spec.fields)
        assertTrue(spec.qfmt.contains("{{AudioFront}}"))
        assertTrue(spec.qfmt.contains("pt-q"))
        assertFalse("front must not reveal the back", spec.qfmt.contains("{{Back}}"))
        assertFalse("front must not contain text placeholders", spec.qfmt.contains("{{Sentence}}"))
        assertTrue(spec.afmt.contains("{{Back}}"))
        assertTrue(spec.afmt.contains("{{Audio}}"))
        assertTrue(spec.afmt.contains("pt-a"))
        assertTrue(spec.afmt.contains("{{#Audio}}"))
    }

    @Test fun `listening spec is recognised as ours by template classification`() {
        val spec = AnkiListeningCard.spec()
        assertEquals(PtModels.TemplateState.OURS, PtModels.classifyStoredTemplate(spec.qfmt, spec.afmt, spec))
        assertEquals(
            PtModels.TemplateState.AUTO_GENERATED,
            PtModels.classifyStoredTemplate("{{AudioFront}}", "{{FrontSide}}\n\n<hr id=answer>\n\n{{Audio}}", spec),
        )
    }

    @Test fun `listening css has light dark and no em dash`() {
        assertTrue(AnkiListeningCard.CSS.contains(".pt-listening-front"))
        assertTrue(AnkiListeningCard.CSS.contains(".pt-listening-back"))
        assertTrue(AnkiListeningCard.CSS.contains("prefers-color-scheme:dark"))
        assertTrue(AnkiListeningCard.CSS.contains(".night_mode"))
        assertFalse(AnkiListeningCard.CSS.contains('\u2014'))
        assertFalse(AnkiListeningCard.QFMT.contains('\u2014'))
        assertFalse(AnkiListeningCard.AFMT.contains('\u2014'))
    }

    @Test fun `listening preset mapping wires audio front audio and reveal back`() {
        assertEquals(ContentSource.AUDIO_FRONT, AnkiListeningCard.MAPPING["AudioFront"])
        assertEquals(ContentSource.CARD_AUDIO, AnkiListeningCard.MAPPING["Audio"])
        assertEquals(ContentSource.LISTENING_BACK, AnkiListeningCard.MAPPING["Back"])
        assertEquals(setOf("AudioFront", "Audio", "Back"), AnkiListeningCard.MAPPING.keys)
    }

    @Test fun `synthetic name hides only the Huabi Lens Listening model`() {
        assertTrue(AnkiListeningCard.isSyntheticName("Huabi Lens Listening"))
        assertFalse(AnkiListeningCard.isSyntheticName("Huabi Lens Listening Custom"))
        assertFalse(AnkiListeningCard.isSyntheticName("My Listening Deck"))
    }

    @Test fun `listening name detection covers custom names and ignores others`() {
        assertTrue(AnkiListeningCard.isListeningName("Listening"))
        assertTrue(AnkiListeningCard.isListeningName("My Listening Practice"))
        assertTrue(AnkiListeningCard.isListeningName("LISTENING (custom)"))
        assertTrue(AnkiListeningCard.isListeningName("Audio Front"))
        assertTrue(AnkiListeningCard.isListeningName("audio-front cards"))
        assertFalse(AnkiListeningCard.isListeningName("Basic"))
        assertFalse(AnkiListeningCard.isListeningName("Lapis"))
        assertFalse(AnkiListeningCard.isListeningName("Cloze"))
    }

    // ─── Audio-only front output ─────────────────────────────────────────

    @Test fun `sentence audio front is the bare sound tag for the sentence audio`() {
        val outputs = sentenceOutputs()
        assertEquals("[sound:sent.mp3]", outputs.audioFront)
        assertEquals("[sound:sent.mp3]", outputs.sentenceAudio.substringBefore("<"))
        assertTrue(outputs.cardAudio.startsWith("[sound:sent.mp3]"))
        assertTrue(outputs.cardAudio.contains("CC BY-SA"))
        assertFalse("front audio must not carry credit markup", outputs.audioFront.contains("<"))
    }

    @Test fun `word audio front is the bare sound tag for the word audio`() {
        val outputs = wordOutputs()
        assertEquals("[sound:word.mp3]", outputs.audioFront)
        assertEquals("[sound:word.mp3]", outputs.wordAudio.substringBefore("<"))
        assertEquals("[sound:word.mp3]", outputs.cardAudio.substringBefore("<"))
    }

    @Test fun `audio front is empty when no audio was attached`() {
        assertEquals("", wordOutputs(audio = null).audioFront)
        assertEquals("", sentenceOutputs(audio = null).audioFront)
    }

    // ─── All-reveal back ─────────────────────────────────────────────────

    @Test fun `sentence listening back contains word reading sentence translation definition grammar words table picture and note`() {
        val outputs = sentenceOutputs()
        val back = outputs.listeningBack
        assertTrue(back, back.contains("<img src=\"shot.jpg\""))
        assertTrue(back, back.contains("猫"))
        assertTrue(back, back.contains("ねこ"))
        assertTrue(back, back.contains("<b>猫</b>"))
        assertTrue(back, back.contains("が好き"))
        assertTrue(back, back.contains("I like cats"))
        assertTrue(back, back.contains("cat"))
        assertTrue(back, back.contains("GRAMMAR"))
        assertTrue(back, back.contains("my note"))
        assertTrue(back, !outputs.wordsTable.isBlank() && back.contains(outputs.wordsTable))
        assertFalse("back must not duplicate the front [sound:] tag", back.contains("[sound:"))
    }

    @Test fun `word listening back contains word reading definition examples grammar picture and note`() {
        val back = wordOutputs().listeningBack
        assertTrue(back, back.contains("猫"))
        assertTrue(back, back.contains("ねこ"))
        assertTrue(back, back.contains("cat"))
        assertTrue(back, back.contains("例文"))
        assertTrue(back, back.contains("GRAMMAR"))
        assertTrue(back, back.contains("my note"))
        assertTrue(back, back.contains("<img src=\"pic.jpg\""))
        assertFalse(back, back.contains("[sound:"))
    }

    @Test fun `listening back includes grammar only when present`() {
        val withGrammar = wordOutputs(grammar = "<div>GRAMMAR</div>").listeningBack
        assertTrue(withGrammar.contains("GRAMMAR"))
        val withoutGrammar = wordOutputs(grammar = "").listeningBack
        assertFalse(withoutGrammar.contains("pt-grammar"))
        assertEquals("", wordOutputs(grammar = "").grammar)
    }

    @Test fun `sentence listening back without a highlighted target skips the headword block`() {
        val back = sentenceOutputs(selected = emptySet()).listeningBack
        assertFalse(back, back.contains("pt-listening-word"))
        assertTrue(back, back.contains("猫が好き"))
    }

    @Test fun `assembleBack can leave the picture out for a separate Picture field`() {
        val outputs = sentenceOutputs()
        val noPic = AnkiListeningCard.assembleBack(CardMode.SENTENCE, outputs, includePicture = false)
        assertFalse(noPic, noPic.contains("shot.jpg"))
        assertTrue(noPic, noPic.contains("猫") && noPic.contains("が好き"))
        assertEquals(outputs.listeningBack, AnkiListeningCard.assembleBack(CardMode.SENTENCE, outputs))
    }

    // ─── Basic listening shape ───────────────────────────────────────────

    @Test fun `basic listening puts audio on Front and the reveal block on Back`() {
        val outputs = sentenceOutputs()
        val fields = AnkiCardTypeMapper.assembleBasicListeningNote(
            listOf("Front", "Back"), CardMode.SENTENCE, outputs,
        )
        assertEquals("[sound:sent.mp3]", fields[0])
        assertEquals(outputs.listeningBack, fields[1])
        assertTrue(fields[1].contains("GRAMMAR"))
    }

    @Test fun `basic listening keeps Picture in its own field and out of the back`() {
        val outputs = wordOutputs()
        val fields = AnkiCardTypeMapper.assembleBasicListeningNote(
            listOf("Front", "Back", "Picture"), CardMode.WORD, outputs,
        )
        assertEquals("[sound:word.mp3]", fields[0])
        assertEquals(outputs.picture, fields[2])
        assertFalse(fields[1].contains("<img"))
        assertTrue(fields[1].contains("GRAMMAR"))
    }

    @Test fun `basic listening falls back to the word or sentence when audio is missing`() {
        val word = AnkiCardTypeMapper.assembleBasicListeningNote(
            listOf("Front", "Back"), CardMode.WORD, wordOutputs(audio = null),
        )
        assertEquals("猫", word[0])
        val sentence = AnkiCardTypeMapper.assembleBasicListeningNote(
            listOf("Front", "Back"), CardMode.SENTENCE, sentenceOutputs(audio = null),
        )
        assertTrue(sentence[0], sentence[0].contains("猫"))
        assertTrue(sentence[0], sentence[0].contains("が好き"))
    }

    @Test fun `basic non-listening flow is unchanged`() {
        val outputs = wordOutputs()
        val fields = AnkiCardTypeMapper.assembleBasicNote(listOf("Front", "Back"), CardMode.WORD, outputs)
        assertEquals("猫", fields[0])
        assertTrue(fields[1].startsWith("<div class=\"gl-panel\">cat</div>"))
        assertEquals(outputs.listeningBack, AnkiListeningCard.assembleBack(CardMode.WORD, outputs))
    }

    // ─── Listening defaults for custom note types ────────────────────────

    private fun model(name: String, fields: List<String>, type: Int = 0) =
        AnkiManager.ModelInfo(id = 700L, name = name, fieldNames = fields, type = type)

    @Test fun `custom listening model gets audio front and named reveal fields`() {
        val m = model(
            "Listening Practice",
            listOf("Audio", "Word", "Reading", "Sentence", "Translation", "Definition", "Grammar", "Notes", "Picture"),
        )
        assertTrue(AnkiCardTypeMapper.isListeningModel(m))
        assertFalse(AnkiCardTypeMapper.isBasicListening(m))
        val mapping = AnkiCardTypeMapper.defaultsForModel(m, CardMode.SENTENCE)
        assertEquals(ContentSource.AUDIO_FRONT, mapping["Audio"])
        assertEquals(ContentSource.EXPRESSION, mapping["Word"])
        assertEquals(ContentSource.READING, mapping["Reading"])
        assertEquals(ContentSource.SENTENCE, mapping["Sentence"])
        assertEquals(ContentSource.SENTENCE_TRANSLATION, mapping["Translation"])
        assertEquals(ContentSource.DEFINITION, mapping["Definition"])
        assertEquals(ContentSource.GRAMMAR, mapping["Grammar"])
        assertEquals(ContentSource.NOTES, mapping["Notes"])
        assertEquals(ContentSource.PICTURE, mapping["Picture"])
    }

    @Test fun `custom listening model with unknown field names maps first to audio front and second to all back`() {
        val m = model("My Listening Cards", listOf("Prompt", "Reveal"))
        val mapping = AnkiCardTypeMapper.defaultsForModel(m, CardMode.WORD)
        assertEquals(ContentSource.AUDIO_FRONT, mapping["Prompt"])
        assertEquals(ContentSource.LISTENING_BACK, mapping["Reveal"])
        assertEquals(2, mapping.size)
    }

    @Test fun `custom listening model maps audio replay grammar and words table by name`() {
        val m = model(
            "Listening Extra",
            listOf("AudioFront", "Audio", "Grammar Notes", "Words Table", "Sentence Furigana", "Examples", "Target Word"),
        )
        val mapping = AnkiCardTypeMapper.listeningDefaultsForModel(m)
        assertEquals(ContentSource.AUDIO_FRONT, mapping["AudioFront"])
        assertEquals(ContentSource.CARD_AUDIO, mapping["Audio"])
        assertEquals(ContentSource.GRAMMAR, mapping["Grammar Notes"])
        assertEquals(ContentSource.WORDS_TABLE, mapping["Words Table"])
        assertEquals(ContentSource.SENTENCE_FURIGANA, mapping["Sentence Furigana"])
        assertEquals(ContentSource.EXAMPLE_SENTENCES, mapping["Examples"])
        assertEquals(ContentSource.EXPRESSION, mapping["Target Word"])
    }

    @Test fun `basic-shaped listening names route to the basic listening path, not mapping defaults`() {
        val basic = model("Basic (Listening)", listOf("Front", "Back"))
        assertTrue(AnkiCardTypeMapper.isBasicShape(basic.fieldNames))
        assertTrue(AnkiCardTypeMapper.isBasicListening(basic))
        assertFalse(AnkiCardTypeMapper.isListeningModel(basic))
        assertTrue(AnkiCardTypeMapper.defaultsForModel(basic, CardMode.SENTENCE).isEmpty())

        val plainBasic = model("Basic", listOf("Front", "Back"))
        assertFalse(AnkiCardTypeMapper.isBasicListening(plainBasic))
    }

    @Test fun `cloze model named listening keeps cloze defaults`() {
        val cloze = model("Listening Cloze", listOf("Text", "Back Extra"), type = 1)
        assertTrue(AnkiCardTypeMapper.isClozeModel(cloze))
        val mapping = AnkiCardTypeMapper.defaultsForModel(cloze, CardMode.SENTENCE)
        assertEquals(ContentSource.CLOZE, mapping["Text"])
        assertEquals(ContentSource.CLOZE_BACK_EXTRA, mapping["Back Extra"])
    }

    @Test fun `normal mining templates are not treated as listening`() {
        val lapis = model("Lapis", listOf("Expression", "MainDefinition", "Sentence"))
        val jpmn = model("JPMN", listOf("Word", "PrimaryDefinition", "Sentence"))
        assertFalse(AnkiCardTypeMapper.isListeningModel(lapis))
        assertFalse(AnkiCardTypeMapper.isListeningModel(jpmn))
    }

    // ─── Listening assembly through the preset mapping ───────────────────

    @Test fun `preset mapping assembles sound tag on AudioFront, replay on Audio and reveal on Back`() {
        val outputs = sentenceOutputs()
        val fields = AnkiCardTypeMapper.assembleNote(
            AnkiListeningCard.FIELDS, AnkiListeningCard.MAPPING, outputs,
        )
        assertEquals(listOf("[sound:sent.mp3]", outputs.cardAudio, outputs.listeningBack), fields)
    }

    @Test fun `preset mapping first-field fallback keeps AudioFront non-empty when audio is missing`() {
        val outputs = wordOutputs(audio = null).copy(cardAudio = "")
        val fields = AnkiCardTypeMapper.assembleNote(
            AnkiListeningCard.FIELDS, AnkiListeningCard.MAPPING, outputs,
        )
        assertEquals("猫", fields[0])
        assertEquals("", fields[1])
        assertTrue(fields[2].contains("GRAMMAR"))
    }

    // ─── New content sources ─────────────────────────────────────────────

    @Test fun `new listening and grammar content sources have literal labels and no em dash`() {
        for (source in listOf(
            ContentSource.AUDIO_FRONT,
            ContentSource.LISTENING_BACK,
            ContentSource.GRAMMAR,
        )) {
            assertEquals(ContentSource.Kind.CONTENT, source.kind)
            assertTrue(source.literalLabel.orEmpty().isNotBlank())
            assertTrue(source.literalDescription.orEmpty().isNotBlank())
            assertFalse(source.literalLabel.orEmpty().contains('\u2014'))
            assertFalse(source.literalDescription.orEmpty().contains('\u2014'))
        }
    }

    @Test fun `valueFor routes audio front listening back and grammar`() {
        val outputs = sentenceOutputs()
        assertEquals(outputs.audioFront, outputs.valueFor(ContentSource.AUDIO_FRONT))
        assertEquals(outputs.listeningBack, outputs.valueFor(ContentSource.LISTENING_BACK))
        assertEquals(outputs.grammar, outputs.valueFor(ContentSource.GRAMMAR))
        assertEquals("[sound:sent.mp3]", outputs.valueFor(ContentSource.AUDIO_FRONT))
    }

    @Test fun `notes destination accepts listening back as a destination`() {
        assertTrue(
            NotesDestination.mapped(
                listOf("AudioFront", "Back"),
                mapOf("AudioFront" to ContentSource.AUDIO_FRONT, "Back" to ContentSource.LISTENING_BACK),
            ),
        )
        assertFalse(
            NotesDestination.mapped(
                listOf("AudioFront", "Back"),
                mapOf("AudioFront" to ContentSource.AUDIO_FRONT, "Back" to ContentSource.EXPRESSION),
            ),
        )
    }
}
