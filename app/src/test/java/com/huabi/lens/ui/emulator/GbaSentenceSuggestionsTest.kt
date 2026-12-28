package com.huabi.lens.ui.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GbaSentenceSuggestionsTest {

    private fun units(vararg texts: String) = texts.mapIndexed { i, t -> GbaSentenceUnit(i, t) }

    @Test
    fun `suggests next and previous detected sentences first`() {
        val list = units("はじめまして！", "あなたは…？", "おとこのこ！", "おんなのこ！")
        val s = GbaSentenceSuggestions.suggest(list, activeId = 1, draft = "あなたは…？", languageCode = "ja")
        assertEquals(listOf("おとこのこ！", "はじめまして！", "おんなのこ！"), s.map { it.text })
        assertEquals(GbaSentenceSuggestions.Placement.AFTER, s[0].placement)
        assertEquals(GbaSentenceSuggestions.Placement.BEFORE, s[1].placement)
    }

    @Test
    fun `adding the next suggestion advances to the following line`() {
        val list = units("一行目", "二行目", "三行目")
        val first = GbaSentenceSuggestions.suggest(list, activeId = 0, draft = "一行目", languageCode = "ja")
            .first { it.text == "二行目" }
        val draft = GbaSentenceSuggestions.applyDraft("一行目", first, "ja")
        assertEquals("一行目二行目", draft)
        val next = GbaSentenceSuggestions.suggest(list, activeId = 0, draft = draft, languageCode = "ja")
        assertFalse(next.any { it.text == "二行目" })
        assertTrue(next.any { it.text == "三行目" })
    }

    @Test
    fun `likely continuation flags split Japanese dialogue and wrapped clauses`() {
        val list = units("ひおとこのこ！", "おんなのこ！")
        val s = GbaSentenceSuggestions.suggest(list, activeId = 0, draft = "ひおとこのこ！", languageCode = "ja")
        // A line ending in a full stop is not flagged as mid-sentence prose.
        assertFalse(s.first { it.text == "おんなのこ！" }.likelyContinuation)
        val split = units("誰か……誰かが", "やったことにするんだ")
        val s2 = GbaSentenceSuggestions.suggest(split, activeId = 0, draft = "誰か……誰かが", languageCode = "ja")
        assertTrue(s2.first { it.text == "やったことにするんだ" }.likelyContinuation)
        val sentencePunct = units("終わりました。", "次の文です。")
        val s3 = GbaSentenceSuggestions.suggest(sentencePunct, activeId = 0, draft = "終わりました。", languageCode = "ja")
        assertFalse(s3.first { it.text == "次の文です。" }.likelyContinuation)
    }

    @Test
    fun `join spacing follows the language and handles empty drafts`() {
        assertEquals("一行目二行目", GbaSentenceSuggestions.join("一行目", "二行目", "ja"))
        assertEquals("一行目二行目", GbaSentenceSuggestions.join("一行目", "二行目", "zh"))
        assertEquals("첫 줄 둘째 줄", GbaSentenceSuggestions.join("첫 줄", "둘째 줄", "ko"))
        assertEquals("Hello world", GbaSentenceSuggestions.join("Hello", "world", "en"))
        assertEquals("Hola mundo", GbaSentenceSuggestions.join("Hola", "mundo", "es"))
        // Thai is written without spaces too.
        assertEquals("สวัสดีครับ", GbaSentenceSuggestions.join("สวัสดี", "ครับ", "th"))
        assertEquals("สวัสดีครับ", GbaSentenceSuggestions.join("สวัสดี", "ครับ", "th-TH"))
        val s = GbaSentenceSuggestions.Suggestion(1, "world", GbaSentenceSuggestions.Placement.AFTER, false)
        assertEquals("world", GbaSentenceSuggestions.applyDraft("", s, "en"))
        val before = s.copy(placement = GbaSentenceSuggestions.Placement.BEFORE, text = "Hello")
        assertEquals("Hello world", GbaSentenceSuggestions.applyDraft("world", before, "en"))
    }

    @Test
    fun `blank and already included lines are skipped and max is respected`() {
        val list = units("A", "", "B", "C", "D", "E")
        val s = GbaSentenceSuggestions.suggest(list, activeId = 0, draft = "A", languageCode = "en", max = 2)
        assertEquals(2, s.size)
        assertFalse(s.any { it.text.isBlank() })
        // Adding all but one leaves only the missing candidate.
        val draft = "AB C"
        val rest = GbaSentenceSuggestions.suggest(list, activeId = 0, draft = draft, languageCode = "en")
        assertEquals(listOf("D", "E"), rest.map { it.text }.sorted())
        assertEquals(emptyList<GbaSentenceSuggestions.Suggestion>(), GbaSentenceSuggestions.suggest(units("Only"), 0, "Only", "en"))
    }
}
