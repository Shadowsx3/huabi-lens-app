package com.huabi.lens.review

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Language-generic quiz behaviour: prompts for cards without readings, ASCII
 * parentheses outside CJK, word-boundary cloze for spaced Latin text and plain
 * substring cloze for unspaced scripts such as Thai.
 */
class QuizLanguageGenericTest {

    private fun card(
        word: String,
        reading: String = "",
        gloss: String = "",
        context: String = "",
        lang: String,
    ) = ReviewCard(
        id = "$lang|$word",
        lang = lang,
        word = word,
        reading = reading,
        gloss = gloss,
        context = context,
    )

    @Test
    fun forwardPromptUsesAsciiParenthesesOutsideCjkAndOmitsMissingReading() {
        assertEquals("กิน (kin)", QuizGenerator.forwardPrompt(card("กิน", "kin", "to eat", lang = "th")))
        assertEquals("كتاب (kitaab)", QuizGenerator.forwardPrompt(card("كتاب", "kitaab", "book", lang = "ar")))
        assertEquals("먹다 (meokda)", QuizGenerator.forwardPrompt(card("먹다", "meokda", "to eat", lang = "ko")))
        assertEquals("eat (iːt)", QuizGenerator.forwardPrompt(card("eat", "iːt", "to eat", lang = "en")))
        assertEquals("食べる（たべる）", QuizGenerator.forwardPrompt(card("食べる", "たべる", "to eat", lang = "ja")))
        assertEquals("吃（chī）", QuizGenerator.forwardPrompt(card("吃", "chī", "to eat", lang = "zh-Hans")))
        // No reading at all (common for Thai/Arabic/manual cards) shows just the word.
        assertEquals("กิน", QuizGenerator.forwardPrompt(card("กิน", "", "to eat", lang = "th")))
        assertEquals("كتاب", QuizGenerator.forwardPrompt(card("كتاب", "كتاب", "book", lang = "ar")))
        assertEquals("ca", QuizGenerator.forwardPrompt(card("ca", "ca", "because", lang = "es")))
    }

    @Test
    fun forwardQuestionsBuildForCardsWithoutReadingsInEveryLanguage() = runBlocking {
        val cards = listOf(
            card("กิน", gloss = "to eat", lang = "th"),
            card("ดื่ม", gloss = "to drink", lang = "th"),
            card("كتاب", gloss = "book", lang = "ar"),
            card("قلم", gloss = "pen", lang = "ar"),
        )
        val questions = QuizGenerator.generate(
            cards = cards,
            distractorProvider = { listOf("to eat", "to drink", "book", "pen") },
            random = Random(7),
        )
        assertEquals(4, questions.size)
        assertEquals(listOf("กิน", "ดื่ม", "كتاب", "قلم"), questions.map { it.prompt })
        assertEquals("", questions.first().reading)
        assertTrue(questions.all { it.options.size >= 2 && it.answer.isNotBlank() })
    }

    @Test
    fun clozeOnLatinTextOnlyMatchesWholeWords() {
        assertEquals("The ____ sat on the mat.", QuizGenerator.clozePrompt("The cat sat on the mat.", "cat"))
        // "cat" inside "catch" is not a standalone word, so no blank is made.
        assertNull(QuizGenerator.clozePrompt("Try to catch the ball.", "cat"))
        assertEquals(
            "A ____ and a ____ pie.",
            QuizGenerator.clozePrompt("A cat and a cat pie.", "cat"),
        )
        assertEquals("I said '____' twice.", QuizGenerator.clozePrompt("I said 'cat' twice.", "cat"))
        assertEquals("____ are small.", QuizGenerator.clozePrompt("Cats are small.", "Cats"))
        // Case sensitive exact match: "Cat" is a different token.
        assertNull(QuizGenerator.clozePrompt("Cat", "cat"))
    }

    @Test
    fun clozeOnUnspacedScriptsStillBlanksSubstrings() {
        assertEquals("ฉัน____ข้าว", QuizGenerator.clozePrompt("ฉันกินข้าว", "กิน"))
        assertEquals("水を____。", QuizGenerator.clozePrompt("水を飲む。", "飲む"))
        assertNull(QuizGenerator.clozePrompt("ฉันดื่มน้ำ", "กิน"))
    }

    @Test
    fun clozeQuestionsForThaiAndArabicCardsUseDeckWordsAsOptions() = runBlocking {
        val cards = listOf(
            card("กิน", gloss = "to eat", context = "ฉันกินข้าว", lang = "th"),
            card("ดื่ม", gloss = "to drink", context = "ฉันดื่มน้ำ", lang = "th"),
            card("นอน", gloss = "to sleep", context = "ฉันนอน", lang = "th"),
        )
        val questions = QuizGenerator.generate(
            cards = cards,
            random = Random(3),
            modes = listOf(QuizMode.CLOZE),
        )
        assertEquals(3, questions.size)
        assertEquals("ฉัน____ข้าว", questions[0].prompt)
        assertEquals("กิน", questions[0].answer)
        assertFalse(questions[0].prompt.contains("กิน"))
        for (q in questions) {
            assertEquals(3, q.options.size)
            assertTrue(q.options.all { opt -> cards.any { it.word == opt } })
        }

        val arabic = listOf(
            card("كتاب", gloss = "book", context = "هذا كتاب جديد", lang = "ar"),
            card("قلم", gloss = "pen", context = "هذا قلم", lang = "ar"),
        )
        val arabicQuestions = QuizGenerator.generate(
            cards = arabic,
            random = Random(5),
            modes = listOf(QuizMode.CLOZE),
        )
        assertEquals(2, arabicQuestions.size)
        assertEquals("هذا ____ جديد", arabicQuestions[0].prompt)
    }
}
