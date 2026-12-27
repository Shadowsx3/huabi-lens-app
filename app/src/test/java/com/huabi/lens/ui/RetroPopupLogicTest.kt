package com.huabi.lens.ui

import com.huabi.lens.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure state and presentation logic of the retro word popup: grammar
 * plausibility (no speculative candidate dumps for split or misread text),
 * sentence/selection labels, sentence translation states and the sel
 * fallback matching. No Android framework needed.
 */
class RetroPopupLogicTest {

    private fun data(
        translation: String? = null,
        loading: Boolean = false,
        unavailable: Boolean = false,
    ) = WordDefinitionData(
        word = "大きい", reading = "おおきい", senses = emptyList(), freqScore = 0, isCommon = false,
        sentenceTranslation = translation,
        sentenceTranslationLoading = loading,
        sentenceTranslationUnavailable = unavailable,
    )

    @Test
    fun `adjective split token is not a plausible inflection`() {
        val kinds = setOf(WordPopupLogic.classifyPos("i-adjective")!!)
        assertEquals(setOf(PopupWordKind.I_ADJECTIVE), kinds)
        assertTrue(WordPopupLogic.isPlausibleForm("大きかった", "大きい", kinds, true))
        assertFalse(WordPopupLogic.isPlausibleForm("大きいせ", "大きい", kinds, false))
    }

    @Test
    fun `contradictory parser candidates are filtered out`() {
        val kinds = setOf(PopupWordKind.I_ADJECTIVE)
        val raw = listOf(
            "大きいせ → 大きい · imperative",
            "大きいせ → 大きい · causative",
            "大きいせ → 大きい · godan verb",
            "大きいせ → 大きい · i-adjective",
        )
        val kept = WordPopupLogic.filterJitenCandidates(raw, "大きい", kinds)
        assertTrue(kept.none { it.contains("imperative") || it.contains("causative") || it.contains("godan") })
        assertTrue(kept.any { it.contains("i-adjective") })
    }

    @Test
    fun `dictionary form and verb forms stay credible`() {
        val verb = setOf(PopupWordKind.VERB)
        assertTrue(WordPopupLogic.isPlausibleForm("して", "する", verb, true))
        assertTrue(WordPopupLogic.isPlausibleForm("食べて", "食べる", verb, true))
        assertFalse(WordPopupLogic.isPlausibleForm("飲むせ", "食べる", verb, false))
    }

    @Test
    fun `multi-sentence text is labelled as a selection, single sentence as a sentence`() {
        assertEquals(R.string.word_popup_grammar_selection, WordPopupLogic.grammarLabelRes("今日は雨です。明日は晴れです。"))
        assertEquals(R.string.word_popup_grammar_sentence, WordPopupLogic.grammarLabelRes("今日は雨です。"))
        assertEquals(R.string.word_popup_grammar_sentence, WordPopupLogic.grammarLabelRes("初めての逆転?"))
        assertEquals(2, WordPopupLogic.splitSentences("今日は雨です。明日は晴れです。").size)
    }

    @Test
    fun `sentence translation state resolves done over loading and loading over unavailable`() {
        assertEquals(SentenceTranslationStatus.DONE, WordPopupContent.sentenceStatus(data(translation = "It is big.", loading = true)))
        assertEquals(SentenceTranslationStatus.LOADING, WordPopupContent.sentenceStatus(data(loading = true, unavailable = true)))
        assertEquals(SentenceTranslationStatus.UNAVAILABLE, WordPopupContent.sentenceStatus(data(unavailable = true)))
        assertEquals(SentenceTranslationStatus.NONE, WordPopupContent.sentenceStatus(data()))
    }

    @Test
    fun `composition model splits clauses and keeps punctuation out of chips`() {
        assertEquals(
            listOf("今日は雨です", "明日は晴れです"),
            WordPopupLogic.compositionSegments("今日は雨です。明日は晴れです。"),
        )
        assertEquals(listOf("A", "B"), WordPopupLogic.compositionSegments("A, B"))
        assertEquals(listOf("one", "two"), WordPopupLogic.compositionSegments("one two"))
    }

    @Test
    fun `numeric context around a token reads the adjacent counter`() {
        val (before, after) = WordPopupLogic.contextAround("3日後に会う", "3")
        assertEquals("", before)
        assertTrue(after.startsWith("日"))
        val match = com.huabi.lens.language.NumericCounterLookup.lookup("3", before, after)
        assertEquals("3日", match?.surface)
        assertEquals("みっか", match?.reading)
    }

    @Test
    fun `grammar points are ordered left to right by their pattern`() {
        val a = com.huabi.lens.grammar.GrammarPoint(
            "a", "〜ている", "", "", "N5", "doing", "", "", emptyList(), emptyList(),
        )
        val b = com.huabi.lens.grammar.GrammarPoint(
            "b", "〜た", "", "", "N5", "past", "", "", emptyList(), emptyList(),
        )
        val ordered = WordPopupLogic.orderGrammarPoints("食べたあとで走っている", listOf(a, b))
        assertEquals(listOf("b", "a"), ordered.map { it.id })
    }

    @Test
    fun `composition pieces carry exact offsets and ambiguous matches are not guessed`() {
        val pieces = WordPopupLogic.compositionPieces("今日は雨です。明日は晴れです。")
        assertEquals(listOf("今日は雨です", "明日は晴れです"), pieces.map { it.text })
        assertEquals("今日は雨です", "今日は雨です。明日は晴れです。".substring(pieces[0].start, pieces[0].end))
        assertEquals(0 until 3, WordPopupLogic.singleRange("食べたあと", "食べた"))
        assertEquals(null, WordPopupLogic.singleRange("は今日は", "は"))
        assertEquals(null, WordPopupLogic.singleRange("今日は", "ない"))
    }

    @Test
    fun `Latin periods split sentences and clauses without splitting decimals`() {
        assertEquals(listOf("Hello", "World"), WordPopupLogic.compositionSegments("Hello. World."))
        assertEquals(listOf("3.14", "is", "pi"), WordPopupLogic.compositionSegments("3.14 is pi."))
        assertTrue(WordPopupLogic.isMultiSentence("Hello. World."))
        assertFalse(WordPopupLogic.isMultiSentence("Version 3.14 is out."))
        assertEquals(listOf("Hello.", "World."), WordPopupLogic.splitSentences("Hello. World."))
        val pieces = WordPopupLogic.compositionPieces("Hello. World.")
        assertEquals(listOf("Hello", "World"), pieces.map { it.text })
        assertEquals("World", "Hello. World.".substring(pieces[1].start, pieces[1].end))
    }
}
