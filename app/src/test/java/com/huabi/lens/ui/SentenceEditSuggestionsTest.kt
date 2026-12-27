package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SentenceEditSuggestionsTest {

    @Test
    fun `splits wider context and suggests adjacent lines`() {
        val context = "はじめまして！\nあなたは…？\nおとこのこ！"
        val s = SentenceEditSuggestions.fromContext("あなたは…？", context, "ja")
        assertEquals(listOf("おとこのこ！", "はじめまして！"), s.map { it.text })
        assertEquals(SentenceSuggestionPlacement.AFTER, s[0].placement)
        assertEquals(SentenceSuggestionPlacement.BEFORE, s[1].placement)
    }

    @Test
    fun `suggestions advance as the draft includes next lines and skip duplicates`() {
        val context = "一行目。二行目。三行目。"
        val first = SentenceEditSuggestions.fromContext("二行目。", context, "ja", draft = "二行目。")
            .first { it.text == "三行目。" }
        val draft = SentenceEditSuggestions.applyDraft("二行目。", first, "ja")
        assertEquals("二行目。三行目。", draft)
        val next = SentenceEditSuggestions.fromContext("二行目。", context, "ja", draft = draft)
        assertFalse(next.any { it.text == "三行目。" })
        assertTrue(next.any { it.text == "一行目。" })
    }

    @Test
    fun `joins with language spacing and handles empty drafts`() {
        assertEquals("一行目二行目", SentenceEditSuggestions.join("一行目", "二行目", "ja"))
        assertEquals("Hello world", SentenceEditSuggestions.join("Hello", "world", "en"))
        assertEquals("Hola mundo", SentenceEditSuggestions.join("Hola", "mundo", ""))
        assertEquals("一行目二行目", SentenceEditSuggestions.join("一行目", "二行目", ""))
        val after = SentenceEditSuggestion("world", SentenceSuggestionPlacement.AFTER)
        assertEquals("Hello world", SentenceEditSuggestions.applyDraft("Hello", after, "en"))
        assertEquals("world", SentenceEditSuggestions.applyDraft("", after, "en"))
    }

    @Test
    fun `context identical to sentence or blank yields no suggestions`() {
        assertTrue(SentenceEditSuggestions.fromContext("同じ文。", "同じ文。", "ja").isEmpty())
        assertTrue(SentenceEditSuggestions.fromContext("同じ文。", "  同じ文。  ", "ja").isEmpty())
        assertTrue(SentenceEditSuggestions.fromContext("同じ文。", "", "ja").isEmpty())
        assertTrue(SentenceEditSuggestions.fromContext("同じ文。", null, "ja").isEmpty())
    }

    @Test
    fun `likely continuation flags wrapped clauses in cjk`() {
        val s = SentenceEditSuggestions.fromContext(
            "誰か……誰かが",
            "誰か……誰かが\nやったことにするんだ",
            "ja",
        )
        assertTrue(s.first().likelyContinuation)
        val s2 = SentenceEditSuggestions.fromContext(
            "終わりました。",
            "終わりました。\n次の文です。",
            "ja",
        )
        assertFalse(s2.first().likelyContinuation)
    }

    @Test
    fun `chinese suggests nearby sentences and joins without spaces`() {
        val context = "今天我们去了公园。明天会下雨吗？后天应该会晴。"
        val s = SentenceEditSuggestions.fromContext("明天会下雨吗？", context, "zh")
        assertEquals(listOf("后天应该会晴。", "今天我们去了公园。"), s.map { it.text })
        assertEquals(
            listOf(SentenceSuggestionPlacement.AFTER, SentenceSuggestionPlacement.BEFORE),
            s.map { it.placement },
        )
        assertFalse(s.any { it.likelyContinuation })
        assertEquals(
            "明天会下雨吗？后天应该会晴。",
            SentenceEditSuggestions.applyDraft("明天会下雨吗？", s.first(), "zh"),
        )
        assertEquals(
            "如果明天不下雨，我们就去爬山。",
            SentenceEditSuggestions.join("如果明天不下雨，", "我们就去爬山。", "zh"),
        )
        assertEquals(
            "今天天气很好我们去公园吧",
            SentenceEditSuggestions.join("今天天气很好", "我们去公园吧", ""),
        )
    }

    @Test
    fun `chinese wrapped clause after comma is a likely continuation`() {
        val s = SentenceEditSuggestions.fromContext(
            "如果明天不下雨，",
            "如果明天不下雨，\n我们就去爬山。",
            "zh",
        )
        assertEquals("我们就去爬山。", s.single().text)
        assertEquals(SentenceSuggestionPlacement.AFTER, s.single().placement)
        assertTrue(s.single().likelyContinuation)
        assertEquals(
            "如果明天不下雨，我们就去爬山。",
            SentenceEditSuggestions.applyDraft("如果明天不下雨，", s.single(), "zh"),
        )
    }

    @Test
    fun `korean uses spaced joining and flags comma continuations`() {
        val context = "안녕하세요. 오늘 날씨가 좋아요. 산책할까요?"
        val s = SentenceEditSuggestions.fromContext("오늘 날씨가 좋아요.", context, "ko")
        assertEquals(listOf("산책할까요?", "안녕하세요."), s.map { it.text })
        assertEquals(
            listOf(SentenceSuggestionPlacement.AFTER, SentenceSuggestionPlacement.BEFORE),
            s.map { it.placement },
        )
        assertFalse(s.any { it.likelyContinuation })
        assertEquals(
            "오늘 날씨가 좋아요. 산책할까요?",
            SentenceEditSuggestions.applyDraft("오늘 날씨가 좋아요.", s.first(), "ko"),
        )
        assertEquals(
            "안녕하세요 반갑습니다",
            SentenceEditSuggestions.join("안녕하세요", "반갑습니다", "ko"),
        )
        assertEquals(
            "안녕하세요 반갑습니다",
            SentenceEditSuggestions.join("안녕하세요", "반갑습니다", ""),
        )
        val wrapped = SentenceEditSuggestions.fromContext(
            "오늘 날씨가 좋아요,",
            "오늘 날씨가 좋아요,\n산책할까요?",
            "ko",
        )
        assertEquals("산책할까요?", wrapped.single().text)
        assertTrue(wrapped.single().likelyContinuation)
    }

    @Test
    fun `english splits punctuation and keeps titles and ellipses intact`() {
        val context = "First sentence. Second sentence. Third sentence."
        val s = SentenceEditSuggestions.fromContext("Second sentence.", context, "en")
        assertEquals(listOf("Third sentence.", "First sentence."), s.map { it.text })
        assertEquals(
            "Second sentence. Third sentence.",
            SentenceEditSuggestions.applyDraft("Second sentence.", s.first(), "en"),
        )
        assertFalse(s.any { it.likelyContinuation })

        val ellipsis = SentenceEditSuggestions.fromContext("Next one.", "Wait... Next one. Last.", "en")
        assertEquals(listOf("Wait...", "Last."), ellipsis.map { it.text })
        assertEquals(SentenceSuggestionPlacement.BEFORE, ellipsis.first().placement)
        assertTrue(ellipsis.first().likelyContinuation)
        assertFalse(ellipsis.last().likelyContinuation)
        assertEquals(
            "Wait... Next one.",
            SentenceEditSuggestions.applyDraft("Next one.", ellipsis.first(), "en"),
        )

        val title = SentenceEditSuggestions.fromContext(
            "Dr. Smith left.",
            "Dr. Smith left. He waved.",
            "en",
        )
        assertEquals(listOf("He waved."), title.map { it.text })
    }

    @Test
    fun `join does not add a space before closing punctuation`() {
        assertEquals("Hello?", SentenceEditSuggestions.join("Hello", "?", "en"))
        assertEquals("Hello, world", SentenceEditSuggestions.join("Hello", ", world", "en"))
        assertEquals("Hola mundo.", SentenceEditSuggestions.join("Hola", "mundo.", "es"))
    }

    @Test
    fun `duplicate sentence lines are suggested once and current duplicates are skipped`() {
        val context = "同じ文。\n次の文。\n次の文。\n別の文。\n同じ文。"
        val s = SentenceEditSuggestions.fromContext("同じ文。", context, "ja")
        assertEquals(listOf("次の文。", "別の文。"), s.map { it.text })
        assertTrue(s.all { it.placement == SentenceSuggestionPlacement.AFTER })

        val bothSides = SentenceEditSuggestions.fromContext(
            "真ん中。",
            "隣。\n真ん中。\n隣。\n最後。",
            "ja",
        )
        assertEquals(listOf("隣。", "最後。"), bothSides.map { it.text })
        assertTrue(bothSides.all { it.placement == SentenceSuggestionPlacement.AFTER })
    }

    @Test
    fun `sentence-less blank and unrelated contexts are handled safely`() {
        assertTrue(SentenceEditSuggestions.fromContext("hello world", "hello world", "en").isEmpty())
        assertTrue(SentenceEditSuggestions.fromContext("hello", "\n \n", "en").isEmpty())

        val s = SentenceEditSuggestions.fromContext(
            "Line two",
            "Line one\n\nLine two\n\nLine three",
            "en",
        )
        assertEquals(listOf("Line three", "Line one"), s.map { it.text })
        assertEquals(
            listOf(SentenceSuggestionPlacement.AFTER, SentenceSuggestionPlacement.BEFORE),
            s.map { it.placement },
        )
        assertFalse(s.any { it.likelyContinuation })

        val fallback = SentenceEditSuggestions.fromContext("Missing.", "Alpha.\nBeta.\nGamma.", "en")
        assertEquals(listOf("Alpha.", "Beta.", "Gamma."), fallback.map { it.text })
        assertTrue(fallback.all { it.placement == SentenceSuggestionPlacement.AFTER })
    }

    @Test
    fun `likely continuations sort ahead of plain adjacent suggestions`() {
        val context = "これはペンで、\nとても便利です。\n次の文です。\n最後の文です。"
        val s = SentenceEditSuggestions.fromContext("とても便利です。", context, "ja")
        assertEquals(
            listOf("これはペンで、", "次の文です。", "最後の文です。"),
            s.map { it.text },
        )
        assertEquals(SentenceSuggestionPlacement.BEFORE, s.first().placement)
        assertTrue(s.first().likelyContinuation)
        assertTrue(s.drop(1).none { it.likelyContinuation })
        assertEquals(
            "これはペンで、とても便利です。",
            SentenceEditSuggestions.applyDraft("とても便利です。", s.first(), "ja"),
        )
        // With room for only one suggestion, the likely continuation still wins.
        val limited = SentenceEditSuggestions.fromContext("とても便利です。", context, "ja", max = 1)
        assertEquals("これはペンで、", limited.single().text)
    }

    @Test
    fun `closing quote after sentence punctuation is not a likely continuation`() {
        val s = SentenceEditSuggestions.fromContext(
            "「終わりました。」",
            "「終わりました。」\n次の文です。",
            "ja",
        )
        assertFalse(s.single().likelyContinuation)
    }

    @Test
    fun `long candidates are skipped without dropping nearby short ones`() {
        val long = "あ".repeat(181)
        val context = "今の文。\n$long\n近い文。\n別の文。"
        val s = SentenceEditSuggestions.fromContext("今の文。", context, "ja")
        assertEquals(listOf("近い文。", "別の文。"), s.map { it.text })

        val capped = SentenceEditSuggestions.fromContext(
            "今の文。",
            "今の文。\n一。\n二。\n三。",
            "ja",
            max = 2,
        )
        assertEquals(2, capped.size)
    }

    @Test
    fun `suggestions already in the draft are skipped without false substring matches`() {
        val context = "Start here.\nart\nOther line."
        val first = SentenceEditSuggestions.fromContext(
            "Start here.",
            context,
            "en",
            draft = "Start here.",
        )
        assertEquals(listOf("art", "Other line."), first.map { it.text })

        val applied = SentenceEditSuggestions.fromContext(
            "Start here.",
            context,
            "en",
            draft = "Start here. art",
        )
        assertEquals(listOf("Other line."), applied.map { it.text })
    }
}
