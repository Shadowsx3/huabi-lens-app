package com.huabi.lens.ui

import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for the cloze outputs produced by [AnkiCardOutputBuilder]:
 * sentence cloze generation from selected words, word cloze generation,
 * the back-extra block, the mode-aware card audio slot, and media fields.
 */
class AnkiClozeOutputBuilderTest {

    private fun word(
        word: String,
        reading: String = "",
        meaning: String = "",
        surfaceForm: String = "",
    ) = SentenceAnkiHtmlBuilder.WordEntry(
        word = word,
        reading = reading,
        meaning = meaning,
        surfaceForm = surfaceForm,
    )

    private fun sentence(
        source: String,
        target: String = "translation",
        words: List<SentenceAnkiHtmlBuilder.WordEntry> = emptyList(),
        selected: Set<String> = emptySet(),
        notes: String = "",
    ) = SentenceAnkiContentView.CardData(
        source = source,
        target = target,
        words = words,
        selectedWords = selected,
        screenshot = null,
        sourceLangId = SourceLangId.JA,
        notes = notes,
    )

    // ─── Sentence cloze ──────────────────────────────────────────────────

    @Test fun `sentence cloze wraps each highlighted word as c1 c2 in source order`() {
        val data = sentence(
            source = "私は猫と犬が好き",
            words = listOf(word("私", "わたし"), word("猫", "ねこ"), word("犬", "いぬ"), word("好き", "すき")),
            selected = setOf("好き", "猫", "犬"),
        )
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertEquals("私は{{c1::猫}}と{{c2::犬}}が{{c3::好き}}", outputs.cloze)
        assertEquals(3, com.huabi.lens.anki.ClozeText.cardCount(outputs.cloze))
    }

    @Test fun `sentence cloze uses the recorded surface form for a conjugated word`() {
        val data = sentence(
            source = "友達に聞いた",
            words = listOf(word("友達", "ともだち"), word("聞く", "きく", surfaceForm = "聞いた")),
            selected = setOf("聞く"),
        )
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertEquals("友達に{{c1::聞いた}}", outputs.cloze)
    }

    @Test fun `sentence cloze with nothing highlighted deletes the first analysed word`() {
        val data = sentence(
            source = "猫が好き",
            words = listOf(word("猫", "ねこ"), word("好き", "すき")),
            selected = emptySet(),
        )
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertEquals("{{c1::猫}}が好き", outputs.cloze)
    }

    @Test fun `sentence cloze repeats one number for repeated occurrences of the same word`() {
        val data = sentence(
            source = "猫と猫が遊ぶ",
            words = listOf(word("猫", "ねこ"), word("遊ぶ", "あそぶ")),
            selected = setOf("猫"),
        )
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertEquals("{{c1::猫}}と{{c1::猫}}が遊ぶ", outputs.cloze)
        assertEquals(1, com.huabi.lens.anki.ClozeText.cardCount(outputs.cloze))
    }

    @Test fun `sentence cloze with no analysed words hides the whole sentence`() {
        val data = sentence(source = "今日はいい天気だ", words = emptyList(), selected = emptySet())
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertEquals("{{c1::今日はいい天気だ}}", outputs.cloze)
    }

    @Test fun `sentence cloze falls back to other analysed words when the highlight does not occur`() {
        val data = sentence(
            source = "犬が走る",
            words = listOf(word("猫", "ねこ")),
            selected = setOf("猫"),
        )
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertEquals("{{c1::犬が走る}}", outputs.cloze)
    }

    @Test fun `sentence cloze uses all analysed words when the highlighted surface is missing`() {
        val data = sentence(
            source = "犬が走る",
            words = listOf(word("猫", "ねこ"), word("走る", "はしる")),
            selected = setOf("猫"),
        )
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertEquals("犬が{{c1::走る}}", outputs.cloze)
    }

    @Test fun `sentence cloze escapes HTML in the source`() {
        val data = sentence(
            source = "猫 < 犬 & \"鳥\"",
            words = listOf(word("猫", "ねこ")),
            selected = setOf("猫"),
        )
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertEquals("{{c1::猫}} &lt; 犬 &amp; &quot;鳥&quot;", outputs.cloze)
    }

    @Test fun `sentence cloze converts newlines to br`() {
        val data = sentence(
            source = "一行目\n二行目",
            words = listOf(word("二行目")),
            selected = setOf("二行目"),
        )
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertEquals("一行目<br>{{c1::二行目}}", outputs.cloze)
    }

    @Test fun `sentence cloze with a blank source is empty`() {
        val outputs = AnkiCardOutputBuilder.forSentence(
            sentence(source = "   ", target = "translation"),
            imageFilename = null,
        )
        assertEquals("", outputs.cloze)
    }

    @Test fun `sentence cloze works for Chinese text`() {
        val data = sentence(
            source = "今天天气很好",
            words = listOf(word("今天", "jīntiān"), word("天气", "tiānqì")),
            selected = setOf("天气"),
        )
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertEquals("今天{{c1::天气}}很好", outputs.cloze)
    }

    // ─── Word cloze ──────────────────────────────────────────────────────

    @Test fun `word cloze wraps the headword and puts reading plus definition on the back`() {
        val outputs = AnkiCardOutputBuilder.forWord(
            word = "猫",
            reading = "ねこ",
            pos = "noun",
            definitionHtml = "<div class=\"gl-panel\">cat</div>",
            freqScore = 0,
            pitch = emptyList(),
            frequencies = emptyList(),
            imageFilename = null,
        )
        assertEquals("{{c1::猫}}", outputs.cloze)
        assertEquals(
            "<div style=\"font-size:0.9em;opacity:0.75;\">ねこ</div><br><br><div class=\"gl-panel\">cat</div>",
            outputs.clozeBackExtra,
        )
    }

    @Test fun `word cloze escapes markup in the headword`() {
        val outputs = AnkiCardOutputBuilder.forWord(
            word = "<猫>", reading = "", pos = "", definitionHtml = "",
            freqScore = 0, pitch = emptyList(), frequencies = emptyList(), imageFilename = null,
        )
        assertEquals("{{c1::&lt;猫&gt;}}", outputs.cloze)
        assertEquals("", outputs.clozeBackExtra)
    }

    @Test fun `word cloze puts the typed note on the back after reading and definition`() {
        val outputs = AnkiCardOutputBuilder.forWord(
            word = "猫", reading = "ねこ", pos = "noun", definitionHtml = "<div>cat</div>",
            freqScore = 0, pitch = emptyList(), frequencies = emptyList(),
            imageFilename = null, notes = "my note",
        )
        assertTrue(outputs.clozeBackExtra.endsWith("<br><br>my note"))
        assertTrue(outputs.clozeBackExtra.contains("<div>cat</div>"))
        assertTrue(outputs.clozeBackExtra.startsWith("<div style=\"font-size:0.9em;opacity:0.75;\">ねこ</div>"))
    }

    @Test fun `word cloze with no definition keeps only the reading block`() {
        val outputs = AnkiCardOutputBuilder.forWord(
            word = "猫", reading = "ねこ", pos = "", definitionHtml = "",
            freqScore = 0, pitch = emptyList(), frequencies = emptyList(), imageFilename = null,
        )
        assertEquals("<div style=\"font-size:0.9em;opacity:0.75;\">ねこ</div>", outputs.clozeBackExtra)
    }

    @Test fun `word cloze with blank reading and definition has an empty back extra`() {
        val outputs = AnkiCardOutputBuilder.forWord(
            word = "猫", reading = "   ", pos = "", definitionHtml = "",
            freqScore = 0, pitch = emptyList(), frequencies = emptyList(), imageFilename = null,
        )
        assertEquals("", outputs.clozeBackExtra)
    }

    // ─── Back extra for sentences, audio, images ─────────────────────────

    @Test fun `sentence cloze back extra joins translation definition and note`() {
        val data = sentence(
            source = "猫が好き",
            target = "I like cats",
            words = listOf(word("猫", "ねこ", meaning = "cat")),
            selected = setOf("猫"),
            notes = "remember が",
        )
        val outputs = AnkiCardOutputBuilder.forSentence(
            data,
            imageFilename = null,
            definitionsHeader = "Definitions",
        )
        assertTrue(outputs.clozeBackExtra.startsWith("I like cats<br><br>"))
        assertTrue(outputs.clozeBackExtra.contains("cat"))
        assertTrue(outputs.clozeBackExtra.endsWith("<br><br>remember が"))
    }

    @Test fun `sentence cloze back extra with no highlighted word is just the translation`() {
        val data = sentence(
            source = "猫が好き",
            target = "I like cats",
            words = emptyList(),
            selected = emptySet(),
        )
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertEquals("I like cats", outputs.clozeBackExtra)
    }

    @Test fun `blank translation is left out of the cloze back extra`() {
        val data = sentence(
            source = "猫が好き",
            target = "   ",
            words = emptyList(),
            selected = emptySet(),
            notes = "note",
        )
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertEquals("note", outputs.clozeBackExtra)
    }

    @Test fun `card audio follows the send mode`() {
        val wordOutputs = AnkiCardOutputBuilder.forWord(
            word = "猫", reading = "ねこ", pos = "noun", definitionHtml = "",
            freqScore = 0, pitch = emptyList(), frequencies = emptyList(),
            imageFilename = null, audioFilename = "word.mp3",
        )
        assertEquals("[sound:word.mp3]", wordOutputs.wordAudio)
        assertEquals("[sound:word.mp3]", wordOutputs.cardAudio)
        assertEquals("", wordOutputs.sentenceAudio)

        val sentenceOutputs = AnkiCardOutputBuilder.forSentence(
            sentence(source = "猫が好き", target = "I like cats"),
            imageFilename = null,
            audioFilename = "sentence.mp3",
        )
        assertEquals("[sound:sentence.mp3]", sentenceOutputs.sentenceAudio)
        assertEquals("[sound:sentence.mp3]", sentenceOutputs.cardAudio)
        assertEquals("", sentenceOutputs.wordAudio)
    }

    @Test fun `audio credit rides the card audio in both modes`() {
        val wordOutputs = AnkiCardOutputBuilder.forWord(
            word = "猫", reading = "ねこ", pos = "noun", definitionHtml = "",
            freqScore = 0, pitch = emptyList(), frequencies = emptyList(),
            imageFilename = null, audioFilename = "word.mp3", audioCredit = "CC BY",
        )
        assertTrue(wordOutputs.cardAudio.startsWith("[sound:word.mp3]"))
        assertTrue(wordOutputs.cardAudio.contains("CC BY"))

        val sentenceOutputs = AnkiCardOutputBuilder.forSentence(
            sentence(source = "猫が好き", target = "I like cats"),
            imageFilename = null,
            audioFilename = "sentence.mp3",
            sentenceAudioCredit = "CC BY-SA",
        )
        assertTrue(sentenceOutputs.cardAudio.startsWith("[sound:sentence.mp3]"))
        assertTrue(sentenceOutputs.cardAudio.contains("CC BY-SA"))
    }

    @Test fun `cloze output is unaffected by picture and audio fields`() {
        val data = sentence(
            source = "猫が好き",
            words = listOf(word("猫", "ねこ")),
            selected = setOf("猫"),
        )
        val outputs = AnkiCardOutputBuilder.forSentence(
            data,
            imageFilename = "shot.jpg",
            audioFilename = "cat.mp3",
        )
        assertEquals("{{c1::猫}}が好き", outputs.cloze)
        assertEquals("<img src=\"shot.jpg\" style=\"max-width:100%;\">", outputs.picture)
        assertFalse(outputs.cloze.contains("img"))
        assertFalse(outputs.cloze.contains("sound"))
    }

    @Test fun `legacy sentence and furigana outputs stay available beside cloze`() {
        val data = sentence(
            source = "猫が好き",
            target = "I like cats",
            words = listOf(word("猫", "ねこ")),
            selected = setOf("猫"),
        )
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertTrue(outputs.sentence.contains("<b>猫</b>"))
        assertTrue(outputs.sentenceFurigana.contains("猫"))
        assertEquals("I like cats", outputs.sentenceTranslation)
        assertEquals("x", outputs.sentenceCardFlag)
        assertEquals("x", outputs.targetedSentenceCardFlag)
    }

    @Test fun `valueFor returns the cloze values from a built CardOutputs`() {
        val data = sentence(
            source = "猫が好き",
            target = "I like cats",
            words = listOf(word("猫", "ねこ")),
            selected = setOf("猫"),
        )
        val outputs = AnkiCardOutputBuilder.forSentence(data, imageFilename = null)
        assertEquals(outputs.cloze, outputs.valueFor(ContentSource.CLOZE))
        assertEquals(outputs.clozeBackExtra, outputs.valueFor(ContentSource.CLOZE_BACK_EXTRA))
        assertEquals(outputs.cardAudio, outputs.valueFor(ContentSource.CARD_AUDIO))
    }
}
