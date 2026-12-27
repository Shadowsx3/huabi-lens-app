package com.huabi.lens.ui

import com.huabi.lens.anki.AnkiDictionarySelection
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.model.DictionaryEntry
import com.huabi.lens.model.Headword
import com.huabi.lens.model.ImportedSense
import com.huabi.lens.model.ImportedSenseGroup
import com.huabi.lens.model.Sense
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for dictionary selection in card definition fields, the
 * grammar source output, and their inclusion in the listening reveal back.
 */
class AnkiDictionaryFilterTest {

    private val rawPos: (List<String>) -> String = { it.joinToString(" · ") }
    private val noMisc: (List<String>) -> String? = { null }
    private val builtInKey = AnkiDictionarySelection.BUILT_IN_KEY
    private val d1Key = AnkiDictionarySelection.keyFor(true, "d1")
    private val d2Key = AnkiDictionarySelection.keyFor(true, "d2")

    private val jitendex = ImportedSenseGroup(
        source = "Jitendex",
        senses = listOf(ImportedSense("cat (imported d1)", pos = "n")),
        dictId = "d1",
    )
    private val meikyo = ImportedSenseGroup(
        source = "明鏡",
        senses = listOf(ImportedSense("家畜。 (imported d2)")),
        dictId = "d2",
    )
    private val catSense = Sense(
        targetDefinitions = listOf("cat (builtin)"),
        partsOfSpeech = listOf("noun"),
        tags = emptyList(), restrictions = emptyList(), info = emptyList(), misc = emptyList(),
    )
    private val entry = DictionaryEntry(
        slug = "猫", isCommon = true, tags = emptyList(), jlpt = emptyList(),
        headwords = listOf(Headword(written = "猫", reading = "ねこ")),
        senses = listOf(catSense),
        importedSenses = listOf(jitendex, meikyo),
    )
    private val titles = mapOf("d1" to "Jitendex.org [2025]", "d2" to "明鏡国語辞典")
    private val definition = WordCardDefinition("flat fallback", entry)

    private fun panel(excluded: Set<String>): String =
        definition.glossary(
            styled = null, titles = titles, localizePos = rawPos, renderMisc = noMisc,
            excludedDictionaries = excluded,
        ).panelHtml(classStyler, "Definitions")

    private fun yomitan(excluded: Set<String>, primaryOnly: Boolean = false): String =
        definition.glossary(
            styled = null, titles = titles, localizePos = rawPos, renderMisc = noMisc,
            excludedDictionaries = excluded,
        ).yomitanHtml(primaryOnly)

    // ─── Word definitions ────────────────────────────────────────────────

    @Test fun `default empty exclusion shows every dictionary`() {
        val html = panel(emptySet())
        assertTrue(html, html.contains("cat (imported d1)"))
        assertTrue(html, html.contains("家畜。 (imported d2)"))
        assertTrue(html, html.contains("cat (builtin)"))
        assertTrue(html, html.contains("Jitendex"))
        assertTrue(html, html.contains("明鏡"))
    }

    @Test fun `built-in only excludes imported dictionaries`() {
        val html = panel(setOf(d1Key, d2Key))
        assertTrue(html, html.contains("cat (builtin)"))
        assertFalse(html, html.contains("cat (imported d1)"))
        assertFalse(html, html.contains("家畜。 (imported d2)"))
        assertFalse(html, html.contains("Jitendex"))
        assertFalse(html, html.contains("明鏡"))
    }

    @Test fun `imported only excludes the built-in dictionary`() {
        val html = panel(setOf(builtInKey))
        assertTrue(html, html.contains("cat (imported d1)"))
        assertTrue(html, html.contains("家畜。 (imported d2)"))
        assertFalse(html, html.contains("cat (builtin)"))
        assertFalse(html, html.contains("noun"))
    }

    @Test fun `single imported dictionary keeps only that dictionary`() {
        val html = panel(setOf(builtInKey, d2Key))
        assertTrue(html, html.contains("cat (imported d1)"))
        assertFalse(html, html.contains("家畜。 (imported d2)"))
        assertFalse(html, html.contains("cat (builtin)"))
        assertFalse(html, html.contains("明鏡"))
    }

    @Test fun `unknown excluded key changes nothing`() {
        val html = panel(setOf("dict:not-installed"))
        assertTrue(html, html.contains("cat (imported d1)"))
        assertTrue(html, html.contains("cat (builtin)"))
    }

    @Test fun `excluding every dictionary falls back gracefully to flat text`() {
        val html = panel(setOf(builtInKey, d1Key, d2Key))
        assertTrue(html, html.contains("gl-panel"))
        assertTrue(html, html.contains("flat fallback"))
        assertFalse(html, html.contains("cat (imported d1)"))
        assertFalse(html, html.contains("cat (builtin)"))
        val y = yomitan(setOf(builtInKey, d1Key, d2Key))
        assertTrue(y, y.contains("flat fallback"))
        assertTrue(y, y.contains("Huabi Lens"))
    }

    @Test fun `yomitan glossary respects the same selection`() {
        val importedOnly = yomitan(setOf(builtInKey))
        assertTrue(importedOnly, importedOnly.contains("cat (imported d1)"))
        assertFalse(importedOnly, importedOnly.contains("cat (builtin)"))
        val builtInOnly = yomitan(setOf(d1Key, d2Key))
        assertTrue(builtInOnly, builtInOnly.contains("cat (builtin)"))
        assertFalse(builtInOnly, builtInOnly.contains("cat (imported d1)"))
        // Primary dictionary respects selection: excluding d1 makes d2 the primary.
        val primary = yomitan(setOf(d1Key, builtInKey), primaryOnly = true)
        assertTrue(primary, primary.contains("家畜。 (imported d2)"))
        assertFalse(primary, primary.contains("cat (imported d1)"))
        assertFalse(primary, primary.contains("cat (builtin)"))
    }

    @Test fun `word with no imported dictionaries and built-in excluded falls back is not shown when only selection leaves no rows`() {
        val importedOnly = WordCardDefinition(
            "flat fallback",
            DictionaryEntry(
                slug = "猫", isCommon = null, tags = emptyList(), jlpt = emptyList(),
                headwords = emptyList(), senses = listOf(catSense), importedSenses = emptyList(),
            ),
        )
        val html = importedOnly.glossary(
            null, emptyMap(), rawPos, noMisc, excludedDictionaries = setOf(builtInKey),
        ).panelHtml(classStyler, "Definitions")
        assertTrue("graceful fallback when selection leaves no rows", html.contains("flat fallback"))
    }

    // ─── Sentence cards ──────────────────────────────────────────────────

    private fun importedSense(dict: String, def: String) = SenseDisplay(
        pos = listOf("n"), definition = def, misc = emptyList(), imported = true, dictId = dict,
    )

    private fun builtInSense(def: String) = SenseDisplay(
        pos = listOf("noun"), definition = def, misc = emptyList(),
    )

    private fun sentence(
        grammar: String = "",
        target: String = "I like cats",
    ) = SentenceAnkiContentView.CardData(
        source = "猫が好き",
        target = target,
        words = listOf(
            SentenceAnkiHtmlBuilder.WordEntry(
                word = "猫", reading = "ねこ", meaning = "flat meaning",
                senses = listOf(importedSense("d1", "imported d1 def"), builtInSense("builtin def")),
            ),
        ),
        selectedWords = setOf("猫"),
        screenshot = null,
        sourceLangId = SourceLangId.JA,
    )

    private fun sentenceOutputs(
        excluded: Set<String> = emptySet(),
        grammar: String = "",
    ) = AnkiCardOutputBuilder.forSentence(
        cardData = sentence(grammar = grammar),
        imageFilename = null,
        dictTitles = mapOf("d1" to "Jitendex.org [2025]"),
        grammarHtml = grammar,
        excludedDictionaries = excluded,
    )

    @Test fun `sentence definition glossary and words table show both dictionaries by default`() {
        val outputs = sentenceOutputs()
        for (field in listOf(outputs.definition, outputs.glossary, outputs.wordsTable)) {
            assertTrue(field, field.contains("imported d1 def"))
            assertTrue(field, field.contains("builtin def"))
        }
        // Primary glossary is the first dictionary alone (imported d1 here).
        assertTrue(outputs.glossaryPrimary, outputs.glossaryPrimary.contains("imported d1 def"))
        assertFalse(outputs.glossaryPrimary, outputs.glossaryPrimary.contains("builtin def"))
        assertFalse(outputs.definition, outputs.definition.contains("flat meaning"))
    }

    @Test fun `sentence fields respect built-in only selection`() {
        val outputs = sentenceOutputs(excluded = setOf(d1Key))
        for (field in listOf(outputs.definition, outputs.glossary, outputs.glossaryPrimary, outputs.wordsTable)) {
            assertTrue(field, field.contains("builtin def"))
            assertFalse(field, field.contains("imported d1 def"))
        }
    }

    @Test fun `sentence fields respect imported only selection`() {
        val outputs = sentenceOutputs(excluded = setOf(builtInKey))
        for (field in listOf(outputs.definition, outputs.glossary, outputs.glossaryPrimary, outputs.wordsTable)) {
            assertTrue(field, field.contains("imported d1 def"))
            assertFalse(field, field.contains("builtin def"))
        }
    }

    @Test fun `sentence fields fall back gracefully when selection excludes every dictionary`() {
        val outputs = sentenceOutputs(excluded = setOf(builtInKey, d1Key))
        assertTrue(outputs.definition, outputs.definition.contains("flat meaning"))
        assertTrue(outputs.wordsTable, outputs.wordsTable.contains("flat meaning"))
        assertFalse(outputs.definition, outputs.definition.contains("imported d1 def"))
        assertFalse(outputs.definition, outputs.definition.contains("builtin def"))
    }

    // ─── Grammar source and all-reveal listening back ────────────────────

    @Test fun `grammar source carries the grammar HTML on sentence cards`() {
        val grammar = "<div class=\"pt-grammar\">GRAMMAR: 〜が好き</div>"
        val outputs = sentenceOutputs(grammar = grammar)
        assertEquals(grammar, outputs.grammar)
        assertEquals(grammar, outputs.valueFor(ContentSource.GRAMMAR))
        assertTrue(outputs.definition, !outputs.definition.contains("GRAMMAR"))
        assertTrue(outputs.listeningBack, outputs.listeningBack.contains(grammar))
    }

    @Test fun `grammar source is empty without grammar and listening back omits it`() {
        val outputs = sentenceOutputs(grammar = "")
        assertEquals("", outputs.grammar)
        assertFalse(outputs.listeningBack, outputs.listeningBack.contains("pt-grammar"))
    }

    @Test fun `word grammar source is carried and included in listening back`() {
        val grammar = "<div class=\"pt-grammar\">WORD GRAMMAR</div>"
        val outputs = AnkiCardOutputBuilder.forWord(
            word = "猫", reading = "ねこ", pos = "noun",
            definitionHtml = "<div>cat</div>", freqScore = 0,
            pitch = emptyList(), frequencies = emptyList(), imageFilename = null,
            grammarHtml = grammar,
        )
        assertEquals(grammar, outputs.grammar)
        assertTrue(outputs.listeningBack.contains(grammar))
        assertTrue(outputs.listeningBack.contains("猫"))
        assertTrue(outputs.listeningBack.contains("cat"))
    }

    @Test fun `word grammar source defaults to empty`() {
        val outputs = AnkiCardOutputBuilder.forWord(
            word = "猫", reading = "ねこ", pos = "noun",
            definitionHtml = "", freqScore = 0,
            pitch = emptyList(), frequencies = emptyList(), imageFilename = null,
        )
        assertEquals("", outputs.grammar)
        assertFalse(outputs.listeningBack.contains("pt-grammar"))
    }

    @Test fun `excluded dictionaries also apply to cloze back extra definition`() {
        val outputs = sentenceOutputs(
            excluded = setOf(d1Key),
            grammar = "<div>G</div>",
        )
        assertTrue(outputs.clozeBackExtra, outputs.clozeBackExtra.contains("builtin def"))
        assertFalse(outputs.clozeBackExtra, outputs.clozeBackExtra.contains("imported d1 def"))
        assertTrue(outputs.cloze, outputs.cloze.contains("{{c1::猫}}"))
    }
}
