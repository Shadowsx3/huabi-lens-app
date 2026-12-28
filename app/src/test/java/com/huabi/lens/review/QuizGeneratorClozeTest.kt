package com.huabi.lens.review

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Plain JUnit tests for native cloze cards in quiz generation. */
class QuizGeneratorClozeTest {

    private fun basic(
        word: String,
        reading: String = "",
        gloss: String = "",
        context: String = "",
        lang: String = "ja",
    ) = ReviewCard(
        id = "$lang|$word",
        lang = lang,
        word = word,
        reading = reading,
        gloss = gloss,
        context = context,
    )

    private fun cloze(
        word: String,
        clozeText: String,
        reading: String = "",
        gloss: String = "",
        context: String = "",
        lang: String = "ja",
    ) = ReviewCard(
        id = "$lang|$word",
        lang = lang,
        word = word,
        reading = reading,
        gloss = gloss,
        context = context,
        cardKind = ReviewCardKind.CLOZE,
        clozeText = clozeText,
    )

    @Test
    fun nativeClozePromptAndAnswerUseTheDeletion() {
        val card = cloze("猫", "私は{{c1::猫::animal}}が好きです", reading = "ねこ")
        assertEquals("私は____ (animal)が好きです", QuizGenerator.nativeClozePrompt(card))
        assertEquals("猫", QuizGenerator.nativeClozeAnswer(card))
        assertNull(QuizGenerator.nativeClozePrompt(basic("猫", gloss = "cat")))
        val broken = cloze("猫", "no markup")
        assertNull(QuizGenerator.nativeClozePrompt(broken))
        assertEquals("猫", QuizGenerator.nativeClozeAnswer(broken))
        assertEquals("猫", QuizGenerator.nativeClozeAnswer(cloze(" ", "{{c1::猫}}").copy(word = " ")))
    }

    @Test
    fun clozeModeBuildsFillInTheBlankQuestionsForClozeCards() = runBlocking {
        val cards = listOf(
            cloze("猫", "私は{{c1::猫}}が好きです"),
            cloze("犬", "{{c1::犬}}が走る"),
            cloze("鳥", "{{c1::鳥}}が飛ぶ"),
        )
        val questions = QuizGenerator.generate(
            cards = cards,
            random = Random(11),
            modes = listOf(QuizMode.CLOZE),
        )
        assertEquals(3, questions.size)
        assertEquals(listOf("私は____が好きです", "____が走る", "____が飛ぶ"), questions.map { it.prompt })
        assertEquals(listOf("猫", "犬", "鳥"), questions.map { it.answer })
        assertTrue(questions.all { it.mode == QuizMode.CLOZE })
        assertTrue(questions.all { it.options.size == 3 && it.options.contains(it.answer) })
        for (q in questions) assertFalse(q.prompt.contains(q.answer))

        val again = QuizGenerator.generate(
            cards = cards,
            random = Random(11),
            modes = listOf(QuizMode.CLOZE),
        )
        assertEquals(questions, again)
    }

    @Test
    fun forwardModeUsesTheClozeSentenceForClozeCards() = runBlocking {
        val cards = listOf(
            cloze("猫", "私は{{c1::猫}}が好きです", gloss = "cat"),
            cloze("犬", "{{c1::犬}}が走る", gloss = "dog"),
        )
        val questions = QuizGenerator.generate(
            cards = cards,
            distractorProvider = { listOf("unused") },
            random = Random(4),
            modes = listOf(QuizMode.FORWARD),
        )
        assertEquals(2, questions.size)
        assertTrue(questions.all { it.mode == QuizMode.CLOZE })
        assertEquals("私は____が好きです", questions[0].prompt)
        assertEquals("猫", questions[0].answer)
        assertEquals(setOf("猫", "犬"), questions[0].options.toSet())
    }

    @Test
    fun mixedDeckKeepsBasicForwardQuestionsAndAddsNativeCloze() = runBlocking {
        val cards = listOf(
            basic("食べる", "たべる", "to eat"),
            cloze("猫", "私は{{c1::猫}}が好きです"),
        )
        val questions = QuizGenerator.generate(
            cards = cards,
            distractorProvider = { listOf("to eat", "to run", "to drink") },
            random = Random(2),
            maxQuestions = 10,
            modes = listOf(QuizMode.FORWARD, QuizMode.REVERSE, QuizMode.CLOZE),
        )
        assertEquals(2, questions.size)
        val first = questions[0]
        assertEquals(QuizMode.FORWARD, first.mode)
        assertEquals("食べる（たべる）", first.prompt)
        assertEquals("to eat", first.answer)
        val second = questions[1]
        assertEquals(QuizMode.CLOZE, second.mode)
        assertEquals("私は____が好きです", second.prompt)
        assertEquals("猫", second.answer)
        assertEquals(setOf("食べる", "猫"), second.options.toSet())
    }

    @Test
    fun reverseModeStillUsesTheGlossForClozeCards() = runBlocking {
        val cards = listOf(
            cloze("猫", "私は{{c1::猫}}が好きです", gloss = "cat"),
            cloze("犬", "{{c1::犬}}が走る", gloss = "dog"),
        )
        val questions = QuizGenerator.generate(
            cards = cards,
            random = Random(5),
            modes = listOf(QuizMode.REVERSE),
        )
        assertEquals(2, questions.size)
        assertTrue(questions.all { it.mode == QuizMode.REVERSE })
        assertEquals(listOf("cat", "dog"), questions.map { it.prompt })
        assertEquals(listOf("猫", "犬"), questions.map { it.answer })
        // A cloze card without a gloss cannot produce a reverse question.
        val noGloss = QuizGenerator.generate(
            cards = listOf(cloze("猫", "{{c1::猫}}"), cloze("犬", "{{c1::犬}}")),
            random = Random(5),
            modes = listOf(QuizMode.REVERSE),
        )
        assertTrue(noGloss.isEmpty())
    }

    @Test
    fun multipleBlankNumbersAndMismatchedWordUseTheFirstDeletionAnswer() = runBlocking {
        val multi = cloze("猫", "{{c1::猫}}と{{c2::犬}}がいる")
        val other = cloze("鳥", "{{c1::鳥}}が飛ぶ")
        val q = QuizGenerator.clozeQuestion(multi, listOf("猫", "犬", "鳥"), Random(7))
        assertNotNull(q)
        assertEquals("____と犬がいる", q!!.prompt)
        assertEquals("猫", q.answer)
        assertTrue(q.options.contains("猫"))
        assertTrue(q.options.contains("鳥"))
        assertEquals(3, q.options.size)

        val mismatched = cloze("ねこ", "{{c1::猫}}が好き", reading = "neko")
        val q2 = QuizGenerator.clozeQuestion(mismatched, listOf("ねこ", "猫", "犬"), Random(8))
        assertNotNull(q2)
        assertEquals("猫", q2!!.answer)
        assertEquals("ねこ", q2.word)
        assertEquals("猫", q2.options[q2.correctIndex])
        assertTrue(q2.options.contains("犬"))
        assertTrue(q2.options.contains("ねこ"))
        assertEquals(3, q2.options.size)
    }

    @Test
    fun nativeClozeWorksForThaiAndChinese() = runBlocking {
        val thai = listOf(
            cloze("กิน", "ฉัน{{c1::กิน::kin}}ข้าวทุกเช้า", gloss = "to eat", lang = "th"),
            cloze("ดื่ม", "ฉัน{{c1::ดื่ม}}น้ำ", gloss = "to drink", lang = "th"),
            cloze("นอน", "ฉัน{{c1::นอน}}ตอนกลางคืน", gloss = "to sleep", lang = "th"),
        )
        val thaiQuestions = QuizGenerator.generate(
            cards = thai,
            random = Random(3),
            modes = listOf(QuizMode.CLOZE),
        )
        assertEquals(3, thaiQuestions.size)
        assertEquals("ฉัน____ (kin)ข้าวทุกเช้า", thaiQuestions[0].prompt)
        assertEquals("กิน", thaiQuestions[0].answer)
        assertEquals(3, thaiQuestions[0].options.size)

        val chinese = listOf(
            cloze("学习", "我每天{{c1::学习}}汉语", gloss = "to study", lang = "zh"),
            cloze("工作", "他在{{c1::工作}}", gloss = "to work", lang = "zh"),
        )
        val zhQuestions = QuizGenerator.generate(
            cards = chinese,
            random = Random(9),
            modes = listOf(QuizMode.CLOZE, QuizMode.REVERSE),
        )
        assertEquals(2, zhQuestions.size)
        assertEquals(QuizMode.CLOZE, zhQuestions[0].mode)
        assertEquals("我每天____汉语", zhQuestions[0].prompt)
        assertEquals("学习", zhQuestions[0].answer)
    }

    @Test
    fun brokenClozeMarkupFallsBackToContextClozeOrIsSkippedSafely() = runBlocking {
        val fallback = ReviewCard(
            id = "th|กิน",
            lang = "th",
            word = "กิน",
            gloss = "to eat",
            context = "ฉันกินข้าว",
            cardKind = ReviewCardKind.CLOZE,
            clozeText = "broken markup {{c0::x}}",
        )
        val other = ReviewCard(id = "th|ดื่ม", lang = "th", word = "ดื่ม", gloss = "to drink")
        val q = QuizGenerator.clozeQuestion(fallback, listOf("กิน", "ดื่ม"), Random(1))
        assertNotNull(q)
        assertEquals("ฉัน____ข้าว", q!!.prompt)
        assertEquals("กิน", q.answer)

        val noContext = fallback.copy(context = "", clozeText = "still broken")
        val questions = QuizGenerator.generate(
            cards = listOf(noContext, other),
            random = Random(1),
            modes = listOf(QuizMode.CLOZE),
        )
        // The broken cloze card is skipped; the basic card has no context match either.
        assertTrue(questions.isEmpty())
        // Single-card native cloze cannot build options and is skipped without throwing.
        val single = QuizGenerator.generate(
            cards = listOf(cloze("猫", "{{c1::猫}}が好き")),
            random = Random(1),
            modes = listOf(QuizMode.FORWARD, QuizMode.CLOZE, QuizMode.REVERSE),
        )
        assertTrue(single.isEmpty())
    }

    @Test
    fun explicitQuestionBuildersHandleClozeCards() = runBlocking {
        val card = cloze("猫", "私は{{c1::猫}}が好きです", gloss = "cat")
        val forward = QuizGenerator.forwardQuestion(card, "cat", { listOf("cat", "dog") }, Random(1))
        assertEquals(QuizMode.FORWARD, forward!!.mode)
        assertEquals("猫", forward.prompt)
        assertEquals("cat", forward.answer)

        val reverse = QuizGenerator.reverseQuestion(card, "cat", listOf("猫", "犬"), Random(1))
        assertEquals(QuizMode.REVERSE, reverse!!.mode)
        assertEquals("cat", reverse.prompt)
        assertEquals("猫", reverse.answer)

        val clozeQ = QuizGenerator.clozeQuestion(card, listOf("猫", "犬"), Random(1))
        assertEquals(QuizMode.CLOZE, clozeQ!!.mode)
        assertEquals("私は____が好きです", clozeQ.prompt)
        assertEquals("猫", clozeQ.answer)
    }
}
