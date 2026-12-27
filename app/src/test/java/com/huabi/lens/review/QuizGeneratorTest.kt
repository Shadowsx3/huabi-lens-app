package com.huabi.lens.review

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Plain JUnit tests for the pure quiz builder (seeded Random, fake providers). */
class QuizGeneratorTest {

    private fun card(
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

    private fun day(): List<ReviewCard> = listOf(
        card("食べる", "たべる", "to eat"),
        card("走る", "はしる", "to run"),
        card("飲む", "のむ", "to drink"),
        card("高い", "たかい", "expensive"),
        card("眠い", "ねむい", "sleepy"),
        card("読む", "よむ", "to read"),
    )

    private val broadDistractors: suspend (ReviewCard) -> List<String> = {
        listOf("to eat", "to run", "to drink", "expensive", "sleepy", "to read", "to write", "to swim")
    }

    @Test
    fun forwardQuestionsAreDeterministicForASeededRandom() = runBlocking {
        val cards = day()
        val first = QuizGenerator.generate(
            cards = cards,
            distractorProvider = broadDistractors,
            random = Random(1234),
        )
        val second = QuizGenerator.generate(
            cards = cards,
            distractorProvider = broadDistractors,
            random = Random(1234),
        )
        assertEquals(first, second)
        assertEquals(cards.size, first.size)

        val q = first.first()
        assertEquals("ja|食べる", q.cardId)
        assertEquals(QuizMode.FORWARD, q.mode)
        assertEquals("食べる（たべる）", q.prompt)
        assertEquals(4, q.options.size)
        assertEquals("to eat", q.answer)
        assertEquals(q.correctIndex, q.options.indexOf("to eat"))
        assertEquals("食べる", q.word)
        assertEquals("たべる", q.reading)
        // Three distinct distractors picked from the seven non-answer candidates.
        assertEquals(4, q.options.map { it.lowercase() }.toSet().size)
        val allowed = setOf("to eat", "to run", "to drink", "expensive", "sleepy", "to read", "to write", "to swim")
        assertTrue(q.options.all { it in allowed })
    }

    @Test
    fun promptOmitsReadingWhenMissingOrIdentical() = runBlocking {
        val cards = listOf(
            card("ka", gloss = "particle"),
            card("猫", "猫", "cat"),
        )
        val qs = QuizGenerator.generate(
            cards = cards,
            distractorProvider = { listOf("particle", "cat") },
            random = Random(1),
        )
        // First card needs no reading, second card's reading equals the word.
        assertEquals(listOf("ka", "猫"), qs.map { it.prompt })
        assertEquals("cat", qs[1].answer)
    }

    @Test
    fun optionsAreUniqueTrimmedCappedAtFourAndNeverRepeatTheAnswer() = runBlocking {
        val cards = listOf(card("食べる", "たべる", "to eat"))
        val noisy = listOf(
            "  to   run ",
            "TO RUN",
            "to run",
            "",
            "   ",
            "to eat",
            "TO EAT",
            " to eat ",
            "to drink",
            "to sleep",
            "to read",
            "to write",
            "to swim",
        )
        val q = QuizGenerator.generate(
            cards = cards,
            distractorProvider = { noisy },
            random = Random(99),
        ).single()

        assertEquals(4, q.options.size)
        val keys = q.options.map { it.trim().replace(Regex("\\s+"), " ").lowercase() }
        assertEquals(4, keys.toSet().size)
        assertEquals(1, keys.count { it == "to eat" })
        assertEquals("to eat", q.answer)
        assertEquals("to eat", q.options[q.correctIndex])
        assertTrue(q.options.all { !it.startsWith(" ") && !it.endsWith(" ") && !it.contains("  ") })

        // Fewer than three distractors still yields a valid 2 or 3 option question.
        val two = QuizGenerator.generate(
            cards = cards,
            distractorProvider = { listOf("to eat", "to run", "to drink") },
            random = Random(5),
        ).single()
        assertEquals(3, two.options.size)
        assertEquals(setOf("to eat", "to run", "to drink"), two.options.toSet())
        assertEquals("to eat", two.answer)
    }

    @Test
    fun cardsWithoutAGlossOrEnoughDistractorsAreSkipped() = runBlocking {
        val noGloss = card("無", "む", "")
        val onlySelfDistractors = card("自分", "じぶん", "self")
        val blankDistractors = card("空白", "くうはく", "blank")
        val brokenProvider = card("例外", "れいがい", "exception")
        val good = card("良い", "よい", "good")

        val qs = QuizGenerator.generate(
            cards = listOf(noGloss, onlySelfDistractors, blankDistractors, brokenProvider, good),
            distractorProvider = { c ->
                when (c.word) {
                    "自分" -> listOf("self", "SELF", " self ")
                    "空白" -> listOf("", "   ")
                    "例外" -> throw IllegalStateException("provider failure")
                    else -> listOf("good", "bad", "average")
                }
            },
            random = Random(3),
        )
        assertEquals(1, qs.size)
        assertEquals("ja|良い", qs.single().cardId)
        assertEquals("good", qs.single().answer)

        // Blank word never produces a question even if its gloss is fine.
        val blankWord = card("  ", "よみ", "blank")
        val secondProvider: suspend (ReviewCard) -> List<String> = {
            listOf("blank", "good", "other")
        }
        assertTrue(
            QuizGenerator.generate(
                cards = listOf(blankWord, good),
                distractorProvider = secondProvider,
                random = Random(3),
            ).none { it.word.isBlank() || it.cardId == blankWord.id },
        )
    }

    @Test
    fun glossProviderFillsOnlyBlankGlossesAndReceivesWordReadingAndLang() = runBlocking {
        val calls = ArrayList<Triple<String, String?, String>>()
        val provider: suspend (String, String?, String) -> String? = { word, reading, lang ->
            calls.add(Triple(word, reading, lang))
            when (word) {
                "食べる" -> "to eat"
                "走る" -> "to run"
                else -> null
            }
        }
        val withStoredGloss = card("飲む", "のむ", "to drink")
        val blankGloss = card("食べる", "たべる", "")
        val noReading = card("走る", "", "", lang = "ja")
        val unfetchable = card("無", "む", "")

        val qs = QuizGenerator.generate(
            cards = listOf(withStoredGloss, blankGloss, noReading, unfetchable),
            distractorProvider = { listOf("to eat", "to run", "to drink", "nothing") },
            glossProvider = provider,
            random = Random(11),
        )

        // 飲む keeps its stored gloss and never asks the provider; 無 is dropped.
        assertEquals(listOf("ja|飲む", "ja|食べる", "ja|走る"), qs.map { it.cardId })
        assertEquals("to drink", qs[0].answer)
        assertEquals("to eat", qs[1].answer)
        assertEquals("to run", qs[2].answer)
        assertEquals(
            listOf(
                Triple("食べる", "たべる", "ja"),
                Triple("走る", null, "ja"),
                Triple("無", "む", "ja"),
            ),
            calls,
        )

        // A throwing gloss provider is treated as "no gloss".
        val throwing = QuizGenerator.generate(
            cards = listOf(card("無", "む", "")),
            distractorProvider = { listOf("a", "b") },
            glossProvider = { _, _, _ -> error("lookup failed") },
            random = Random(1),
        )
        assertTrue(throwing.isEmpty())
    }

    @Test
    fun reversePromptShowsGlossAndOffersWordOptionsFromTheDeck() = runBlocking {
        val cards = day()
        val first = QuizGenerator.generate(
            cards = cards,
            random = Random(2024),
            modes = listOf(QuizMode.REVERSE),
        )
        val second = QuizGenerator.generate(
            cards = cards,
            random = Random(2024),
            modes = listOf(QuizMode.REVERSE),
        )
        assertEquals(first, second)
        assertEquals(cards.size, first.size)
        val words = cards.map { it.word }.toSet()

        for ((i, q) in first.withIndex()) {
            val c = cards[i]
            assertEquals(c.id, q.cardId)
            assertEquals(QuizMode.REVERSE, q.mode)
            assertEquals(c.gloss, q.prompt)
            assertEquals(c.word, q.answer)
            assertEquals(c.word, q.options[q.correctIndex])
            assertEquals(4, q.options.size)
            assertEquals(4, q.options.toSet().size)
            assertTrue(q.options.all { it in words })
            assertFalse(q.options.contains(c.gloss))
        }
    }

    @Test
    fun reverseSkipsBlankGlossAndNeedsAnotherCard() = runBlocking {
        val noGloss = card("無", "む", "")
        val cards = listOf(noGloss, card("食べる", "たべる", "to eat"), card("走る", "はしる", "to run"))
        val qs = QuizGenerator.generate(
            cards = cards,
            random = Random(4),
            modes = listOf(QuizMode.REVERSE),
        )
        assertEquals(listOf("ja|食べる", "ja|走る"), qs.map { it.cardId })
        // Distractor words come from the whole deck, including cards that were skipped as prompts.
        assertTrue(qs.all { it.options.size == 3 })
        assertEquals(setOf("無", "食べる", "走る"), qs[0].options.toSet())
        assertEquals(setOf("無", "食べる", "走る"), qs[1].options.toSet())

        // A single-card deck cannot build a reverse question.
        assertTrue(
            QuizGenerator.generate(
                cards = listOf(card("食べる", "たべる", "to eat")),
                random = Random(4),
                modes = listOf(QuizMode.REVERSE),
            ).isEmpty(),
        )

        // A fetched gloss can enable REVERSE as well.
        val fetched = QuizGenerator.generate(
            cards = listOf(card("食べる", "たべる", ""), card("走る", "はしる", "to run")),
            glossProvider = { word, _, _ -> if (word == "食べる") "to eat" else null },
            random = Random(4),
            modes = listOf(QuizMode.REVERSE),
        )
        assertEquals(listOf("ja|食べる", "ja|走る"), fetched.map { it.cardId })
        assertEquals("to eat", fetched.first().prompt)
        assertEquals("食べる", fetched.first().answer)
    }

    @Test
    fun clozeBlanksTheWordInContextAndOffersWordOptions() = runBlocking {
        val cards = listOf(
            card("食べる", "たべる", "to eat", "私は毎日ご飯を食べる。"),
            card("走る", "はしる", "to run", "公園を走る。"),
            card("飲む", "のむ", "to drink", "水を飲む。"),
        )
        val first = QuizGenerator.generate(
            cards = cards,
            random = Random(77),
            modes = listOf(QuizMode.CLOZE),
        )
        val second = QuizGenerator.generate(
            cards = cards,
            random = Random(77),
            modes = listOf(QuizMode.CLOZE),
        )
        assertEquals(first, second)
        assertEquals(3, first.size)
        val words = cards.map { it.word }.toSet()

        assertEquals("私は毎日ご飯を____。", first[0].prompt)
        assertEquals("公園を____。", first[1].prompt)
        assertEquals("水を____。", first[2].prompt)
        for ((i, q) in first.withIndex()) {
            val c = cards[i]
            assertEquals(QuizMode.CLOZE, q.mode)
            assertEquals(c.id, q.cardId)
            assertEquals(c.word, q.answer)
            assertEquals(c.word, q.options[q.correctIndex])
            assertFalse(q.prompt.contains(c.word))
            assertTrue(q.prompt.contains(QuizGenerator.CLOZE_BLANK))
            assertEquals(3, q.options.size)
            assertTrue(q.options.all { it in words })
        }

        // Every occurrence is blanked.
        assertEquals("____前に____。", QuizGenerator.clozePrompt("食べる前に食べる。", "食べる"))
        assertNull(QuizGenerator.clozePrompt("関係ない文。", "食べる"))
        assertNull(QuizGenerator.clozePrompt("", "食べる"))
    }

    @Test
    fun clozeSkipsMissingOrNonMatchingContextAndNeedsAnotherCard() = runBlocking {
        val cards = listOf(
            card("食べる", "たべる", "to eat", ""),
            card("走る", "はしる", "to run", "公園を歩く。"),
            card("飲む", "のむ", "to drink", "水を飲む。"),
            card("読む", "よむ", "to read", "本を読む。"),
        )
        val qs = QuizGenerator.generate(
            cards = cards,
            random = Random(8),
            modes = listOf(QuizMode.CLOZE),
        )
        assertEquals(listOf("ja|飲む", "ja|読む"), qs.map { it.cardId })

        // A blank gloss does not block CLOZE: the context alone drives the prompt.
        val noGloss = card("飲む", "のむ", "", "水を飲む。")
        val withGloss = card("読む", "よむ", "to read", "本を読む。")
        val clozeNoGloss = QuizGenerator.generate(
            cards = listOf(noGloss, withGloss),
            random = Random(8),
            modes = listOf(QuizMode.CLOZE),
        )
        assertEquals(listOf("ja|飲む", "ja|読む"), clozeNoGloss.map { it.cardId })
        assertEquals("水を____。", clozeNoGloss.first().prompt)

        // A single card has no word distractors.
        assertTrue(
            QuizGenerator.generate(
                cards = listOf(card("飲む", "のむ", "to drink", "水を飲む。")),
                random = Random(8),
                modes = listOf(QuizMode.CLOZE),
            ).isEmpty(),
        )
    }

    @Test
    fun modesAreTriedInOrderPerCardAndQuestionCountIsLimited() = runBlocking {
        val withContext = card("食べる", "たべる", "to eat", "ご飯を食べる。")
        val noContext = card("走る", "はしる", "to run", "")
        val alsoContext = card("飲む", "のむ", "to drink", "水を飲む。")
        val cards = listOf(withContext, noContext, alsoContext)

        val mixed = QuizGenerator.generate(
            cards = cards,
            distractorProvider = { listOf("to eat", "to run", "to drink") },
            random = Random(21),
            modes = listOf(QuizMode.CLOZE, QuizMode.FORWARD),
        )
        assertEquals(listOf(QuizMode.CLOZE, QuizMode.FORWARD, QuizMode.CLOZE), mixed.map { it.mode })
        assertEquals(listOf("ja|食べる", "ja|走る", "ja|飲む"), mixed.map { it.cardId })
        assertEquals("ご飯を____。", mixed[0].prompt)
        assertEquals("走る（はしる）", mixed[1].prompt)
        assertEquals("to run", mixed[1].answer)
        assertEquals("水を____。", mixed[2].prompt)

        val limited = QuizGenerator.generate(
            cards = cards,
            distractorProvider = { listOf("to eat", "to run", "to drink") },
            random = Random(21),
            maxQuestions = 2,
            modes = listOf(QuizMode.CLOZE, QuizMode.FORWARD),
        )
        assertEquals(listOf("ja|食べる", "ja|走る"), limited.map { it.cardId })
        assertEquals(2, limited.size)

        assertTrue(
            QuizGenerator.generate(
                cards = cards,
                distractorProvider = { listOf("to eat", "to run", "to drink") },
                random = Random(21),
                maxQuestions = 0,
            ).isEmpty(),
        )
    }

    @Test
    fun defaultModeIsForwardEvenWhenContextExists() = runBlocking {
        val cards = listOf(
            card("食べる", "たべる", "to eat", "ご飯を食べる。"),
            card("走る", "はしる", "to run", "公園を走る。"),
        )
        val qs = QuizGenerator.generate(
            cards = cards,
            distractorProvider = { listOf("to eat", "to run") },
            random = Random(2),
        )
        assertEquals(listOf(QuizMode.FORWARD, QuizMode.FORWARD), qs.map { it.mode })
        assertEquals("食べる（たべる）", qs[0].prompt)
        assertEquals("走る（はしる）", qs[1].prompt)
    }

    @Test
    fun singleCardHelpersBuildOrRejectCleanly() = runBlocking {
        val target = card("食べる", "たべる", "to eat", "ご飯を食べる。")
        val fwd = QuizGenerator.forwardQuestion(
            card = target.copy(gloss = ""),
            gloss = "to eat",
            distractorProvider = { listOf("to run", "to drink") },
            random = Random(10),
        )!!
        assertEquals(QuizMode.FORWARD, fwd.mode)
        assertEquals(3, fwd.options.size)
        assertEquals("to eat", fwd.answer)
        assertNull(
            QuizGenerator.forwardQuestion(
                card = target.copy(gloss = ""),
                gloss = "  ",
                distractorProvider = { listOf("to run", "to drink") },
            ),
        )

        val rev = QuizGenerator.reverseQuestion(
            card = target,
            gloss = "to eat",
            otherWords = listOf("走る", "飲む", "食べる"),
            random = Random(10),
        )!!
        assertEquals("to eat", rev.prompt)
        assertEquals("食べる", rev.answer)
        assertEquals(3, rev.options.size)
        assertNull(QuizGenerator.reverseQuestion(target.copy(gloss = ""), null, listOf("走る")))

        val cloze = QuizGenerator.clozeQuestion(
            card = target,
            otherWords = listOf("走る", "飲む"),
            random = Random(10),
        )!!
        assertEquals("ご飯を____。", cloze.prompt)
        assertEquals("食べる", cloze.answer)
        assertEquals(3, cloze.options.size)
        assertNull(QuizGenerator.clozeQuestion(target.copy(context = "無関係"), listOf("走る")))
    }
}
