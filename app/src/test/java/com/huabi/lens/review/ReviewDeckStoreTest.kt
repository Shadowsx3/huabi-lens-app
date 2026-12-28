package com.huabi.lens.review

import com.huabi.lens.Prefs
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.WordKnowledge
import com.huabi.lens.reader.study.WordKnowledgeStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReviewDeckStoreTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val t0 = 1_700_000_000_000L
    private val day = ReviewScheduler.DAY_MS

    @Before
    fun setUp() {
        ReviewDeckStore.resetForTest(ctx)
        WordKnowledgeStore.resetForTest(ctx)
        Prefs(ctx).reviewFsrsEnabled = false
    }

    @After
    fun tearDown() {
        ReviewDeckStore.resetForTest(ctx)
        WordKnowledgeStore.resetForTest(ctx)
        Prefs(ctx).reviewFsrsEnabled = true
    }

    private fun writeDeckFile(text: String) {
        val file = ReviewDeckStore.fileFor(ctx)
        file.parentFile?.mkdirs()
        file.writeText(text, Charsets.UTF_8)
        ReviewDeckStore.clearMemoryForTest()
    }

    // ---------------------------------------------------------------- addCard

    @Test
    fun addCardStoresDefaultsAndPersistsAcrossCacheDrop() {
        assertNull(ReviewDeckStore.addCard(ctx, "ja", "   ", nowMs = t0))

        val card = ReviewDeckStore.addCard(
            ctx,
            lang = "JA-jp",
            word = "  食べる ",
            reading = " たべる ",
            gloss = " to   eat ",
            context = " ご飯を  食べる。 ",
            source = "emulator",
            nowMs = t0,
        )
        assertNotNull(card)
        card!!
        assertEquals("ja|食べる", card.id)
        assertEquals("ja", card.lang)
        assertEquals("食べる", card.word)
        assertEquals("たべる", card.reading)
        assertEquals("to eat", card.gloss)
        assertEquals("ご飯を 食べる。", card.context)
        assertEquals("emulator", card.source)
        assertEquals(t0, card.createdAt)
        assertEquals(t0, card.updatedAt)
        assertEquals(t0, card.dueAt)
        assertEquals(0f, card.intervalDays, 0f)
        assertEquals(2.5f, card.ease, 0f)
        assertEquals(0, card.repetitions)
        assertEquals(0, card.lapses)
        assertEquals(ReviewState.NEW, card.state)
        assertEquals(0L, card.lastReviewedAt)
        assertNull(card.lastGrade)
        assertFalse(card.suspended)
        assertNull(card.suspendedFrom)
        assertTrue(card.isDueAt(t0))
        assertTrue(ReviewDeckStore.fileFor(ctx).isFile)

        // Defaults: manual source, blank content, immediately due.
        val plain = ReviewDeckStore.addCard(ctx, "ja", "走る", nowMs = t0)!!
        assertEquals("manual", plain.source)
        assertEquals("", plain.gloss)
        assertEquals("", plain.reading)
        assertEquals("", plain.context)
        assertEquals(t0, plain.dueAt)
        val blankSource = ReviewDeckStore.addCard(ctx, "ja", "飲む", source = "   ", nowMs = t0)!!
        assertEquals("manual", blankSource.source)

        assertEquals(card, ReviewDeckStore.card(ctx, "ja", "食べる"))
        assertEquals(card, ReviewDeckStore.cardById(ctx, "ja|食べる"))
        assertNull(ReviewDeckStore.cardById(ctx, "ja"))
        assertNull(ReviewDeckStore.cardById(ctx, "|食べる"))
        assertNull(ReviewDeckStore.card(ctx, "ko", "食べる"))

        ReviewDeckStore.clearMemoryForTest()
        assertEquals(card, ReviewDeckStore.card(ctx, "ja", "食べる"))
        assertEquals(plain, ReviewDeckStore.card(ctx, "ja", "走る"))
        assertEquals(3, ReviewDeckStore.totalCount(ctx, "ja"))
        assertEquals(0, ReviewDeckStore.totalCount(ctx, "ko"))

        assertTrue(ReviewDeckStore.cardId("ja-JP", "  食べる ") == "ja|食べる")
        assertTrue(ReviewDeckStore.cardId("??", "word") == "und|word")
    }

    // -------------------------------------------------------------- JSON round trip

    @Test
    fun jsonRoundTripRestoresEveryFieldAndLanguage() {
        ReviewDeckStore.addCard(
            ctx, "ja", "食べる", reading = "たべる", gloss = "to eat",
            context = "ご飯を食べる。", source = "emulator", nowMs = t0,
        )
        ReviewDeckStore.grade(ctx, "ja", "食べる", ReviewGrade.GOOD, t0)

        ReviewDeckStore.addCard(ctx, "ja", "走る", reading = "はしる", gloss = "to run", nowMs = t0)
        ReviewDeckStore.grade(ctx, "ja", "走る", ReviewGrade.HARD, t0)

        ReviewDeckStore.addCard(ctx, "ja", "飲む", reading = "のむ", gloss = "to drink", nowMs = t0)
        ReviewDeckStore.grade(ctx, "ja", "飲む", ReviewGrade.GOOD, t0)
        ReviewDeckStore.grade(ctx, "ja", "飲む", ReviewGrade.GOOD, t0 + day)
        ReviewDeckStore.suspend(ctx, "ja", "飲む", t0 + 2 * day)

        ReviewDeckStore.addCard(ctx, "ja", "高い", reading = "たかい", gloss = "expensive", nowMs = t0)
        ReviewDeckStore.grade(ctx, "ja", "高い", ReviewGrade.AGAIN, t0)

        ReviewDeckStore.addCard(ctx, "zh", "学习", reading = "xuéxí", gloss = "to study", nowMs = t0)

        val beforeJa = ReviewDeckStore.list(ctx, "ja")
        val beforeZh = ReviewDeckStore.list(ctx, "zh")
        assertEquals(4, beforeJa.size)
        assertEquals(ReviewState.REVIEW, beforeJa.first { it.word == "食べる" }.state)
        assertEquals(ReviewState.LEARNING, beforeJa.first { it.word == "高い" }.state)
        assertEquals(1, beforeJa.first { it.word == "高い" }.lapses)
        assertTrue(beforeJa.first { it.word == "飲む" }.suspended)
        assertEquals(ReviewState.REVIEW, beforeJa.first { it.word == "飲む" }.suspendedFrom)

        val jaJson = ReviewDeckStore.exportJson(ctx, "ja", exportedAt = 123L)
        val allJson = ReviewDeckStore.exportJson(ctx, exportedAt = 123L)
        assertTrue(jaJson.contains(ReviewDeckStore.FORMAT))
        assertTrue(jaJson.contains("\"ja\""))
        assertFalse(jaJson.contains("\"zh\""))
        assertFalse(jaJson.contains("学习"))
        assertTrue(allJson.contains("学习"))

        ReviewDeckStore.resetForTest(ctx)
        assertTrue(ReviewDeckStore.list(ctx, "ja").isEmpty())
        assertFalse(ReviewDeckStore.fileFor(ctx).isFile)

        assertEquals(4, ReviewDeckStore.importJson(ctx, jaJson))
        assertEquals(beforeJa, ReviewDeckStore.list(ctx, "ja"))
        assertTrue(ReviewDeckStore.list(ctx, "zh").isEmpty())

        // Full import: ja cards are identical (tie keeps local), only zh is new.
        assertEquals(1, ReviewDeckStore.importJson(ctx, allJson))
        assertEquals(beforeJa, ReviewDeckStore.list(ctx, "ja"))
        assertEquals(beforeZh, ReviewDeckStore.list(ctx, "zh"))

        // Scheduled fields survive a disk reload too.
        val eat = ReviewDeckStore.card(ctx, "ja", "食べる")!!
        assertEquals(ReviewState.REVIEW, eat.state)
        assertEquals(t0 + day, eat.dueAt)
        assertEquals(1f, eat.intervalDays, 0f)
        assertEquals(1, eat.repetitions)
        assertEquals(ReviewGrade.GOOD, eat.lastGrade)
        assertEquals(t0, eat.lastReviewedAt)
        assertEquals("emulator", eat.source)
        assertEquals("ご飯を食べる。", eat.context)
        val drink = ReviewDeckStore.card(ctx, "ja", "飲む")!!
        assertEquals(2.5f, drink.intervalDays, 0f)
        assertEquals(2, drink.repetitions)
        assertEquals(2.5f, drink.ease, 0f)
        assertTrue(drink.suspended)
        assertEquals(ReviewState.SUSPENDED, drink.state)
        assertEquals(ReviewState.REVIEW, drink.suspendedFrom)

        ReviewDeckStore.clearMemoryForTest()
        assertEquals(beforeJa, ReviewDeckStore.list(ctx, "ja"))
        assertEquals(beforeZh, ReviewDeckStore.list(ctx, "zh"))
    }

    @Test
    fun importMergesNewerWinsAndTiesKeepLocal() {
        ReviewDeckStore.addCard(ctx, "ja", "食べる", gloss = "to eat", nowMs = t0)
        val oldExport = ReviewDeckStore.exportJson(ctx, "ja", exportedAt = 1L)

        // Local moves ahead in time.
        ReviewDeckStore.addCard(ctx, "ja", "食べる", gloss = "eat (local)", nowMs = t0 + 100)
        assertEquals(0, ReviewDeckStore.importJson(ctx, oldExport))
        assertEquals("eat (local)", ReviewDeckStore.card(ctx, "ja", "食べる")!!.gloss)
        assertEquals(t0 + 100, ReviewDeckStore.card(ctx, "ja", "食べる")!!.updatedAt)

        val newExport = ReviewDeckStore.exportJson(ctx, "ja", exportedAt = 2L)
        ReviewDeckStore.resetForTest(ctx)
        assertEquals(1, ReviewDeckStore.importJson(ctx, oldExport))
        assertEquals("to eat", ReviewDeckStore.card(ctx, "ja", "食べる")!!.gloss)
        assertEquals(1, ReviewDeckStore.importJson(ctx, newExport))
        assertEquals("eat (local)", ReviewDeckStore.card(ctx, "ja", "食べる")!!.gloss)
        assertEquals(t0 + 100, ReviewDeckStore.card(ctx, "ja", "食べる")!!.updatedAt)

        // Identical copy again: same timestamp, nothing applied.
        assertEquals(0, ReviewDeckStore.importJson(ctx, newExport))

        // A schedule change in the import wins only when newer.
        ReviewDeckStore.grade(ctx, "ja", "食べる", ReviewGrade.GOOD, t0 + 200)
        val gradedExport = ReviewDeckStore.exportJson(ctx, "ja", exportedAt = 3L)
        assertEquals(0, ReviewDeckStore.importJson(ctx, newExport))
        assertEquals(ReviewState.REVIEW, ReviewDeckStore.card(ctx, "ja", "食べる")!!.state)
        assertEquals(t0 + 200 + day, ReviewDeckStore.card(ctx, "ja", "食べる")!!.dueAt)
        ReviewDeckStore.resetForTest(ctx)
        assertEquals(1, ReviewDeckStore.importJson(ctx, gradedExport))
        assertEquals(ReviewState.REVIEW, ReviewDeckStore.card(ctx, "ja", "食べる")!!.state)
        assertEquals(t0 + 200 + day, ReviewDeckStore.card(ctx, "ja", "食べる")!!.dueAt)
    }

    @Test
    fun importSkipsMalformedCardsAndClampsValues() {
        assertEquals(0, ReviewDeckStore.importJson(ctx, "not json at all"))
        assertEquals(0, ReviewDeckStore.importJson(ctx, ""))
        assertEquals(0, ReviewDeckStore.importJson(ctx, "{}"))
        assertEquals(0, ReviewDeckStore.importJson(ctx, """{"langs":[]}"""))
        assertEquals(0, ReviewDeckStore.importJson(ctx, """{"langs":{"ja":{"cards":[]}}}"""))
        assertEquals(0, ReviewDeckStore.importJson(ctx, """{"langs":{"ja":{"cards":{}}}}"""))
        assertEquals(0, ReviewDeckStore.totalCount(ctx, "ja"))

        val partial = """
            {"langs":{"ja":{"cards":{
              "x":"oops",
              "ja|無":{"word":""},
              "ja|空":{"word":"空"}
            }}}}
        """.trimIndent()
        assertEquals(1, ReviewDeckStore.importJson(ctx, partial))
        val empty = ReviewDeckStore.card(ctx, "ja", "空")!!
        assertEquals("空", empty.word)
        assertEquals("ja|空", empty.id)
        assertEquals("", empty.gloss)
        assertEquals("", empty.reading)
        assertEquals(ReviewDeckStore.SOURCE_IMPORT, empty.source)
        assertEquals(ReviewState.NEW, empty.state)
        assertEquals(2.5f, empty.ease, 0f)
        assertEquals(0f, empty.intervalDays, 0f)
        assertNull(empty.lastGrade)

        val clamped = """
            {"langs":{"ja":{"cards":{
              "k1":{"word":"極","ease":99,"intervalDays":-5,"repetitions":-3,"lapses":-1,
                    "state":"BOGUS","dueAt":-9,"lastGrade":"MEH","createdAt":-1,"updatedAt":-2,
                    "suspended":"yes","source":"   "},
              "k2":{"word":"沈","ease":-4,"intervalDays":9999,"repetitions":2,"lapses":1,
                    "state":"SUSPENDED","suspendedFrom":"learning","dueAt":500,"updatedAt":10},
              "k3":{"word":"数","state":2,"lastGrade":"easy","dueAt":50,"updatedAt":11},
              "k4":{"word":"罠","ease":"abc","intervalDays":"xyz","state":null,"lastGrade":3}
            }}}}
        """.trimIndent()
        assertEquals(4, ReviewDeckStore.importJson(ctx, clamped))

        val extreme = ReviewDeckStore.card(ctx, "ja", "極")!!
        assertEquals(3.0f, extreme.ease, 0f)
        assertEquals(0f, extreme.intervalDays, 0f)
        assertEquals(0, extreme.repetitions)
        assertEquals(0, extreme.lapses)
        assertEquals(ReviewState.NEW, extreme.state)
        assertFalse(extreme.suspended)
        assertEquals(0L, extreme.dueAt)
        assertEquals(0L, extreme.createdAt)
        assertEquals(0L, extreme.updatedAt)
        assertNull(extreme.lastGrade)
        assertEquals(ReviewDeckStore.SOURCE_IMPORT, extreme.source)

        val parked = ReviewDeckStore.card(ctx, "ja", "沈")!!
        assertEquals(1.3f, parked.ease, 0f)
        assertEquals(365f, parked.intervalDays, 0f)
        assertTrue(parked.suspended)
        assertEquals(ReviewState.SUSPENDED, parked.state)
        assertEquals(ReviewState.LEARNING, parked.suspendedFrom)
        assertEquals(500L, parked.dueAt)
        assertEquals(10L, parked.updatedAt)

        val numeric = ReviewDeckStore.card(ctx, "ja", "数")!!
        assertEquals(ReviewState.REVIEW, numeric.state)
        assertEquals(ReviewGrade.EASY, numeric.lastGrade)
        assertEquals(50L, numeric.dueAt)

        val junkNumbers = ReviewDeckStore.card(ctx, "ja", "罠")!!
        assertEquals(ReviewScheduler.INITIAL_EASE, junkNumbers.ease, 0f)
        assertEquals(0f, junkNumbers.intervalDays, 0f)
        assertEquals(ReviewState.NEW, junkNumbers.state)
        assertNull(junkNumbers.lastGrade)

        // A plain "SUSPENDED" state without the suspended flag is normalized (fresh language, so nothing else is due).
        assertEquals(
            1,
            ReviewDeckStore.importJson(
                ctx,
                """{"langs":{"ko":{"cards":{"ko|停":{"word":"停","state":"SUSPENDED","updatedAt":20}}}}}""",
            ),
        )
        val stopped = ReviewDeckStore.card(ctx, "ko", "停")!!
        assertTrue(stopped.suspended)
        assertEquals(ReviewState.SUSPENDED, stopped.state)
        assertNull(stopped.suspendedFrom)
        assertEquals(0, ReviewDeckStore.dueCount(ctx, "ko", stopped.dueAt + day))
    }

    // -------------------------------------------------------------- corrupt file

    @Test
    fun corruptOrMissingDeckFileDegradesToEmptyAndRecovers() {
        assertNull(ReviewDeckStore.card(ctx, "ja", "食べる"))
        assertEquals(0, ReviewDeckStore.totalCount(ctx, "ja"))
        assertEquals(0, ReviewDeckStore.dueCount(ctx, "ja", t0))
        assertTrue(ReviewDeckStore.dueCards(ctx, "ja", nowMs = t0).isEmpty())

        writeDeckFile("{ this is not valid json")
        assertNull(ReviewDeckStore.card(ctx, "ja", "食べる"))
        assertEquals(0, ReviewDeckStore.totalCount(ctx, "ja"))
        assertTrue(ReviewDeckStore.list(ctx, "ja").isEmpty())
        assertTrue(ReviewDeckStore.exportJson(ctx, "ja").contains(ReviewDeckStore.FORMAT))

        // The store recovers: a new card persists over the broken file.
        val added = ReviewDeckStore.addCard(ctx, "ja", "食べる", gloss = "to eat", nowMs = t0)!!
        ReviewDeckStore.clearMemoryForTest()
        assertEquals(added, ReviewDeckStore.card(ctx, "ja", "食べる"))

        // A truncated copy of a valid export also degrades to empty instead of crashing.
        val valid = ReviewDeckStore.exportJson(ctx, "ja", exportedAt = 1L)
        writeDeckFile(valid.substring(0, valid.length / 2))
        assertNull(ReviewDeckStore.card(ctx, "ja", "食べる"))
        assertEquals(0, ReviewDeckStore.totalCount(ctx, "ja"))

        // Wrong top-level types are tolerated card by card.
        writeDeckFile("""{"langs":{"ja":"nope","zh":{"cards":{"a":{"word":"学"}}}}}""")
        assertNull(ReviewDeckStore.card(ctx, "ja", "食べる"))
        assertEquals(1, ReviewDeckStore.totalCount(ctx, "zh"))
    }

    // ------------------------------------------------------------- syncFromWordKnowledge

    @Test
    fun syncSeedsOnlyLearningReviewingKnownAndIsIdempotent() {
        WordKnowledgeStore.setStatus(ctx, "ja", "新語", KnowledgeStatus.NEW, atMs = 1L)
        WordKnowledgeStore.markSeen(ctx, "ja", "未見", atMs = 2L)
        WordKnowledgeStore.markSeen(ctx, "ja", "未見", atMs = 3L)
        WordKnowledgeStore.setStatus(ctx, "ja", "無視", KnowledgeStatus.IGNORED, atMs = 4L)
        WordKnowledgeStore.setStatus(ctx, "ja", "学ぶ", KnowledgeStatus.LEARNING, reading = "まなぶ", atMs = 100L)
        WordKnowledgeStore.setStatus(ctx, "ja", "復習", KnowledgeStatus.REVIEWING, reading = "ふくしゅう", atMs = 200L)
        WordKnowledgeStore.setStatus(ctx, "ja", "知る", KnowledgeStatus.KNOWN, reading = "しる", atMs = 300L)
        WordKnowledgeStore.setStatus(ctx, "zh", "学习", KnowledgeStatus.KNOWN, reading = "xuéxí", atMs = 400L)

        assertEquals(3, ReviewDeckStore.syncFromWordKnowledge(ctx, "ja", nowMs = t0))
        val cards = ReviewDeckStore.list(ctx, "ja")
        assertEquals(setOf("学ぶ", "復習", "知る"), cards.map { it.word }.toSet())
        for (c in cards) {
            assertEquals("ja", c.lang)
            assertEquals("ja|${c.word}", c.id)
            assertEquals(ReviewDeckStore.SOURCE_WORD_KNOWLEDGE, c.source)
            assertEquals(ReviewState.NEW, c.state)
            assertEquals(t0, c.createdAt)
            assertEquals(t0, c.updatedAt)
            assertEquals(t0, c.dueAt)
            assertEquals(2.5f, c.ease, 0f)
            assertEquals(0f, c.intervalDays, 0f)
            assertEquals(0, c.repetitions)
            assertEquals(0, c.lapses)
            assertEquals("", c.gloss)
            assertEquals("", c.context)
            assertFalse(c.suspended)
            assertNull(c.lastGrade)
            assertNull(ReviewDeckStore.card(ctx, "ja", "新語"))
            assertNull(ReviewDeckStore.card(ctx, "ja", "未見"))
            assertNull(ReviewDeckStore.card(ctx, "ja", "無視"))
        }
        assertEquals("まなぶ", ReviewDeckStore.card(ctx, "ja", "学ぶ")!!.reading)
        assertEquals("ふくしゅう", ReviewDeckStore.card(ctx, "ja", "復習")!!.reading)
        assertEquals("しる", ReviewDeckStore.card(ctx, "ja", "知る")!!.reading)
        assertEquals(0, ReviewDeckStore.totalCount(ctx, "zh"))

        // Idempotent: nothing to add or fill, timestamps untouched.
        assertEquals(0, ReviewDeckStore.syncFromWordKnowledge(ctx, "ja", nowMs = t0 + 5_000L))
        assertEquals(cards, ReviewDeckStore.list(ctx, "ja"))
        assertEquals(0, ReviewDeckStore.syncFromWordKnowledge(ctx, "ko", nowMs = t0))

        // Languages are separate.
        assertEquals(1, ReviewDeckStore.syncFromWordKnowledge(ctx, "zh", nowMs = t0))
        assertEquals("xuéxí", ReviewDeckStore.card(ctx, "zh", "学习")!!.reading)
        assertEquals(3, ReviewDeckStore.totalCount(ctx, "ja"))

        // Persisted through the cache drop.
        ReviewDeckStore.clearMemoryForTest()
        assertEquals(cards, ReviewDeckStore.list(ctx, "ja"))
        assertEquals(1, ReviewDeckStore.totalCount(ctx, "zh"))
    }

    @Test
    fun syncNeverOverwritesScheduleGlossContextOrSource() {
        ReviewDeckStore.addCard(
            ctx, "ja", "学ぶ", gloss = "to learn", context = "毎日学ぶ。",
            source = "emulator", nowMs = t0,
        )
        ReviewDeckStore.grade(ctx, "ja", "学ぶ", ReviewGrade.GOOD, t0)
        ReviewDeckStore.addCard(ctx, "ja", "復習", nowMs = t0)

        WordKnowledgeStore.setStatus(ctx, "ja", "学ぶ", KnowledgeStatus.KNOWN, reading = "まなぶ", atMs = t0 + 1_000L)
        WordKnowledgeStore.setStatus(ctx, "ja", "復習", KnowledgeStatus.KNOWN, reading = "ふくしゅう", atMs = t0 + 1_000L)
        WordKnowledgeStore.setStatus(ctx, "ja", "無視", KnowledgeStatus.IGNORED, atMs = t0 + 1_000L)

        // Both existing cards get their blank reading filled; the schedule, gloss, context and source stay.
        assertEquals(2, ReviewDeckStore.syncFromWordKnowledge(ctx, "ja", nowMs = t0 + 5_000L))
        val learn = ReviewDeckStore.card(ctx, "ja", "学ぶ")!!
        assertEquals("まなぶ", learn.reading)
        assertEquals("to learn", learn.gloss)
        assertEquals("毎日学ぶ。", learn.context)
        assertEquals("emulator", learn.source)
        assertEquals(ReviewState.REVIEW, learn.state)
        assertEquals(t0 + day, learn.dueAt)
        assertEquals(1f, learn.intervalDays, 0f)
        assertEquals(2.5f, learn.ease, 0f)
        assertEquals(1, learn.repetitions)
        assertEquals(0, learn.lapses)
        assertEquals(ReviewGrade.GOOD, learn.lastGrade)
        assertEquals(t0, learn.lastReviewedAt)
        assertEquals(t0, learn.createdAt)
        assertEquals(t0 + 5_000L, learn.updatedAt)

        val review = ReviewDeckStore.card(ctx, "ja", "復習")!!
        assertEquals("ふくしゅう", review.reading)

        // Second run changes nothing; an ignored knowledge entry never adds or removes cards.
        assertEquals(0, ReviewDeckStore.syncFromWordKnowledge(ctx, "ja", nowMs = t0 + 6_000L))
        assertEquals(learn.copy(), ReviewDeckStore.card(ctx, "ja", "学ぶ"))
        assertEquals(t0 + 5_000L, ReviewDeckStore.card(ctx, "ja", "学ぶ")!!.updatedAt)
        WordKnowledgeStore.setStatus(ctx, "ja", "学ぶ", KnowledgeStatus.IGNORED, atMs = t0 + 7_000L)
        assertEquals(0, ReviewDeckStore.syncFromWordKnowledge(ctx, "ja", nowMs = t0 + 8_000L))
        assertNotNull(ReviewDeckStore.card(ctx, "ja", "学ぶ"))
        assertNull(ReviewDeckStore.card(ctx, "ja", "無視"))
        assertEquals(2, ReviewDeckStore.totalCount(ctx, "ja"))
    }

    // -------------------------------------------------- addCard on existing card

    @Test
    fun addCardOnExistingCardPreservesScheduleAndUnspecifiedContent() {
        ReviewDeckStore.addCard(
            ctx, "ja", "食べる", reading = "たべる", gloss = "to eat",
            source = "emulator", nowMs = t0,
        )
        ReviewDeckStore.grade(ctx, "ja", "食べる", ReviewGrade.GOOD, t0)

        val updated = ReviewDeckStore.addCard(
            ctx, "ja", "食べる",
            reading = null,
            gloss = "to eat (v1)",
            context = "ご飯を食べる。",
            source = null,
            nowMs = t0 + 5_000L,
        )!!
        assertEquals("ja|食べる", updated.id)
        // Content merged.
        assertEquals("たべる", updated.reading)
        assertEquals("to eat (v1)", updated.gloss)
        assertEquals("ご飯を食べる。", updated.context)
        assertEquals("emulator", updated.source)
        assertEquals(t0 + 5_000L, updated.updatedAt)
        // Schedule untouched.
        assertEquals(t0, updated.createdAt)
        assertEquals(t0 + day, updated.dueAt)
        assertEquals(1f, updated.intervalDays, 0f)
        assertEquals(2.5f, updated.ease, 0f)
        assertEquals(1, updated.repetitions)
        assertEquals(0, updated.lapses)
        assertEquals(ReviewState.REVIEW, updated.state)
        assertEquals(t0, updated.lastReviewedAt)
        assertEquals(ReviewGrade.GOOD, updated.lastGrade)
        assertFalse(updated.suspended)

        // Nothing new: the exact same card comes back, updatedAt not bumped.
        val noop = ReviewDeckStore.addCard(ctx, "ja", "食べる", nowMs = t0 + 9_000L)!!
        assertEquals(updated, noop)
        val blanks = ReviewDeckStore.addCard(
            ctx, "ja", "食べる", reading = "   ", gloss = "  ", context = "", source = "   ",
            nowMs = t0 + 9_500L,
        )!!
        assertEquals(updated, blanks)

        // An explicit new source is applied; still no schedule change.
        val resourced = ReviewDeckStore.addCard(
            ctx, "ja", "食べる", gloss = "to eat (v1)", source = "reader", nowMs = t0 + 9_000L,
        )!!
        assertEquals("reader", resourced.source)
        assertEquals(t0 + 9_000L, resourced.updatedAt)
        assertEquals(t0 + day, resourced.dueAt)
        assertEquals(ReviewState.REVIEW, resourced.state)
        assertEquals(1, resourced.repetitions)

        // Reading is only replaced by a non-blank reading.
        val newReading = ReviewDeckStore.addCard(
            ctx, "ja", "食べる", reading = "たべる2", nowMs = t0 + 10_000L,
        )!!
        assertEquals("たべる2", newReading.reading)
        assertEquals(t0 + 10_000L, newReading.updatedAt)
        assertEquals(1f, newReading.intervalDays, 0f)

        ReviewDeckStore.clearMemoryForTest()
        assertEquals(newReading, ReviewDeckStore.card(ctx, "ja", "食べる"))
        assertEquals(1, ReviewDeckStore.totalCount(ctx, "ja"))
    }

    // ------------------------------------------------------------ grading and due

    @Test
    fun gradeUpdatesSchedulePersistsAndIgnoresMissingOrSuspendedCards() {
        assertNull(ReviewDeckStore.grade(ctx, "ja", "無い", ReviewGrade.GOOD, t0))
        assertNull(ReviewDeckStore.gradeById(ctx, "ja|無い", ReviewGrade.GOOD, t0))
        assertNull(ReviewDeckStore.cardById(ctx, "ja|無い"))

        ReviewDeckStore.addCard(ctx, "ja", "食べる", reading = "たべる", gloss = "to eat", nowMs = t0)
        val first = ReviewDeckStore.grade(ctx, "ja", "食べる", ReviewGrade.GOOD, t0)!!
        assertEquals(ReviewState.REVIEW, first.state)
        assertEquals(t0 + day, first.dueAt)
        assertEquals(1, first.repetitions)
        assertEquals(0, first.lapses)
        assertEquals(ReviewGrade.GOOD, first.lastGrade)

        ReviewDeckStore.clearMemoryForTest()
        assertEquals(first, ReviewDeckStore.card(ctx, "ja", "食べる"))

        val second = ReviewDeckStore.gradeById(ctx, "ja|食べる", ReviewGrade.GOOD, t0 + day)!!
        assertEquals(2.5f, second.intervalDays, 0f)
        assertEquals(t0 + day + 216_000_000L, second.dueAt)
        assertEquals(2, second.repetitions)
        assertEquals(1, ReviewDeckStore.totalCount(ctx, "ja"))

        val parked = ReviewDeckStore.suspend(ctx, "ja", "食べる", t0 + 2 * day)!!
        assertTrue(parked.suspended)
        assertEquals(ReviewState.SUSPENDED, parked.state)
        assertEquals(ReviewState.REVIEW, parked.suspendedFrom)
        assertEquals(second.dueAt, parked.dueAt)
        val ignored = ReviewDeckStore.grade(ctx, "ja", "食べる", ReviewGrade.EASY, t0 + 3 * day)!!
        assertEquals(parked, ignored)
        assertEquals(second.dueAt, ignored.dueAt)
        assertEquals(2.5f, ignored.ease, 0f)
        assertNull(ReviewDeckStore.suspend(ctx, "ja", "無い", t0))
        assertNull(ReviewDeckStore.unsuspend(ctx, "ja", "無い", t0))
    }

    @Test
    fun dueCardsAndCountsRespectClockLimitOrderAndSuspension() {
        ReviewDeckStore.addCard(ctx, "ja", "b", gloss = "b", nowMs = t0)
        ReviewDeckStore.addCard(ctx, "ja", "a", gloss = "a", nowMs = t0)
        ReviewDeckStore.addCard(ctx, "ja", "c", gloss = "c", nowMs = t0)
        ReviewDeckStore.grade(ctx, "ja", "c", ReviewGrade.GOOD, t0) // due t0 + day
        ReviewDeckStore.suspend(ctx, "ja", "b", t0)
        ReviewDeckStore.addCard(ctx, "ko", "가다", gloss = "to go", nowMs = t0)

        // At t0 only "a" is due: "b" is suspended and "c" is scheduled for tomorrow.
        assertEquals(listOf("a"), ReviewDeckStore.dueCards(ctx, "ja", nowMs = t0).map { it.word })
        assertEquals(1, ReviewDeckStore.dueCount(ctx, "ja", t0))
        assertEquals(3, ReviewDeckStore.totalCount(ctx, "ja"))
        assertEquals(1, ReviewDeckStore.totalCount(ctx, "ko"))
        assertEquals(ReviewCounts(total = 3, due = 1, suspended = 1, new = 1, learning = 0, review = 1), ReviewDeckStore.counts(ctx, "ja", t0))

        // Just before c's due time.
        assertEquals(listOf("a"), ReviewDeckStore.dueCards(ctx, "ja", nowMs = t0 + day - 1).map { it.word })
        assertEquals(1, ReviewDeckStore.dueCount(ctx, "ja", t0 + day - 1))

        // At t0 + day: "a" (overdue) then "c" (due exactly now).
        assertEquals(listOf("a", "c"), ReviewDeckStore.dueCards(ctx, "ja", nowMs = t0 + day).map { it.word })
        assertEquals(2, ReviewDeckStore.dueCount(ctx, "ja", t0 + day))
        assertEquals(ReviewCounts(total = 3, due = 2, suspended = 1, new = 1, learning = 0, review = 1), ReviewDeckStore.counts(ctx, "ja", t0 + day))

        // Limit caps the list and keeps earliest-due first.
        assertEquals(listOf("a"), ReviewDeckStore.dueCards(ctx, "ja", 1, t0 + day).map { it.word })
        assertTrue(ReviewDeckStore.dueCards(ctx, "ja", 0, t0 + day).isEmpty())
        assertEquals(2, ReviewDeckStore.dueCount(ctx, "ja", t0 + day))

        // Suspended card was not graded (grade is a no-op) and unsuspending restores NEW immediately due.
        val parked = ReviewDeckStore.card(ctx, "ja", "b")!!
        assertTrue(parked.suspended)
        val restored = ReviewDeckStore.unsuspend(ctx, "ja", "b", t0 + day)!!
        assertFalse(restored.suspended)
        assertEquals(ReviewState.NEW, restored.state)
        assertNull(restored.suspendedFrom)
        assertEquals(t0, restored.dueAt)
        assertEquals(listOf("a", "b", "c"), ReviewDeckStore.dueCards(ctx, "ja", nowMs = t0 + day).map { it.word })
        assertEquals(3, ReviewDeckStore.dueCount(ctx, "ja", t0 + day))
        assertEquals(ReviewCounts(total = 3, due = 3, suspended = 0, new = 2, learning = 0, review = 1), ReviewDeckStore.counts(ctx, "ja", t0 + day))

        // Persisted: a cache drop keeps the same picture.
        ReviewDeckStore.clearMemoryForTest()
        assertEquals(listOf("a", "b", "c"), ReviewDeckStore.dueCards(ctx, "ja", nowMs = t0 + day).map { it.word })

        // Ordering ties on dueAt break alphabetically, independent of insertion order.
        ReviewDeckStore.addCard(ctx, "zh", "乙", nowMs = t0)
        ReviewDeckStore.addCard(ctx, "zh", "甲", nowMs = t0)
        assertEquals(listOf("乙", "甲"), ReviewDeckStore.dueCards(ctx, "zh", nowMs = t0).map { it.word }.sorted())
        assertEquals(2, ReviewDeckStore.dueCards(ctx, "zh", nowMs = t0).size)
    }

    @Test
    fun suspendAndUnsuspendPersistAcrossCacheDrop() {
        ReviewDeckStore.addCard(ctx, "ja", "食べる", gloss = "to eat", nowMs = t0)
        ReviewDeckStore.grade(ctx, "ja", "食べる", ReviewGrade.GOOD, t0)
        val parked = ReviewDeckStore.suspend(ctx, "ja", "食べる", t0 + 100)!!

        ReviewDeckStore.clearMemoryForTest()
        val loaded = ReviewDeckStore.card(ctx, "ja", "食べる")!!
        assertEquals(parked, loaded)
        assertEquals(ReviewState.SUSPENDED, loaded.state)
        assertEquals(ReviewState.REVIEW, loaded.suspendedFrom)
        assertEquals(0, ReviewDeckStore.dueCount(ctx, "ja", t0 + 100 * day))
        assertEquals(1, ReviewDeckStore.totalCount(ctx, "ja"))
        assertEquals(ReviewCounts(total = 1, due = 0, suspended = 1, new = 0, learning = 0, review = 0), ReviewDeckStore.counts(ctx, "ja", t0 + 100 * day))

        val restored = ReviewDeckStore.unsuspend(ctx, "ja", "食べる", t0 + 200)!!
        ReviewDeckStore.clearMemoryForTest()
        assertEquals(restored, ReviewDeckStore.card(ctx, "ja", "食べる"))
        assertEquals(ReviewState.REVIEW, restored.state)
        assertEquals(t0 + day, restored.dueAt)
        assertEquals(1, ReviewDeckStore.dueCount(ctx, "ja", t0 + 100 * day))
    }

    @Test
    fun removeDeletesCardsAndResetDeletesTheFile() {
        ReviewDeckStore.addCard(ctx, "ja", "消す", nowMs = t0)
        ReviewDeckStore.addCard(ctx, "ja", "残す", nowMs = t0)
        assertTrue(ReviewDeckStore.remove(ctx, "ja", "消す"))
        assertFalse(ReviewDeckStore.remove(ctx, "ja", "消す"))
        assertNull(ReviewDeckStore.card(ctx, "ja", "消す"))

        ReviewDeckStore.clearMemoryForTest()
        assertNull(ReviewDeckStore.card(ctx, "ja", "消す"))
        assertEquals(1, ReviewDeckStore.totalCount(ctx, "ja"))

        ReviewDeckStore.resetForTest(ctx)
        assertFalse(ReviewDeckStore.fileFor(ctx).isFile)
        assertEquals(0, ReviewDeckStore.totalCount(ctx, "ja"))
    }

    // --------------------------------------------------------------------- caps

    @Test
    fun valuesAreSanitizedAndLengthCapped() {
        val longWord = "あ".repeat(100)
        val longReading = "い".repeat(100)
        val card = ReviewDeckStore.addCard(
            ctx,
            "ja",
            longWord,
            reading = longReading,
            gloss = "g".repeat(500),
            context = "c".repeat(900),
            source = "s".repeat(100),
            nowMs = t0,
        )!!
        assertEquals(ReviewDeckStore.MAX_WORD_LENGTH, card.word.length)
        assertEquals(ReviewDeckStore.MAX_READING_LENGTH, card.reading.length)
        assertEquals(ReviewDeckStore.MAX_GLOSS_LENGTH, card.gloss.length)
        assertEquals(ReviewDeckStore.MAX_CONTEXT_LENGTH, card.context.length)
        assertEquals(ReviewDeckStore.MAX_SOURCE_LENGTH, card.source.length)
        assertEquals("ja|${card.word}", card.id)
        assertEquals(card, ReviewDeckStore.card(ctx, "ja", longWord))
        assertEquals(card, ReviewDeckStore.cardById(ctx, card.id))

        val spaced = ReviewDeckStore.addCard(
            ctx, "ja", "words", gloss = "  to   eat\n\nquickly\tnow  ", context = " a\n b ", nowMs = t0,
        )!!
        assertEquals("to eat quickly now", spaced.gloss)
        assertEquals("a b", spaced.context)
    }

    @Test
    fun bookCapsPerLanguageAndEvictsLowestValueOldestFirst() {
        // Rank beats recency: a NEW card is evicted before an older REVIEW card.
        val book = ReviewDeckBook(maxCardsPerLang = 3)
        book.add("ja", "A", gloss = "a", nowMs = 10L)!!
        book.add("ja", "B", gloss = "b", nowMs = 20L)!!
        book.add("ja", "C", gloss = "c", nowMs = 30L)!!
        val gradedA = book.grade("ja", "A", ReviewGrade.GOOD, 15L)!!
        assertEquals(ReviewState.REVIEW, gradedA.state)
        book.add("ja", "D", gloss = "d", nowMs = 40L)!!
        assertEquals(3, book.counts("ja", 0L).total)
        assertNull(book.card("ja", "B"))
        assertNotNull(book.card("ja", "A"))
        assertNotNull(book.card("ja", "C"))
        assertNotNull(book.card("ja", "D"))

        // Among equal ranks the oldest update goes first and the newest addition is protected.
        val tie = ReviewDeckBook(maxCardsPerLang = 2)
        tie.add("ja", "old", nowMs = 10L)!!
        tie.add("ja", "new", nowMs = 20L)!!
        tie.add("ja", "newest", nowMs = 30L)!!
        assertNull(tie.card("ja", "old"))
        assertNotNull(tie.card("ja", "new"))
        assertNotNull(tie.card("ja", "newest"))
        assertEquals(2, tie.counts("ja", 0L).total)

        // Suspended cards are evicted last, even when they are the oldest.
        val parkedBook = ReviewDeckBook(maxCardsPerLang = 2)
        parkedBook.add("ja", "S", nowMs = 1L)!!
        parkedBook.setSuspended("ja", "S", true, 2L)!!
        val lesson = parkedBook.add("ja", "X", nowMs = 3L)!!
        // Grading a suspended card does nothing, so X is still lowest NEW when Y arrives.
        parkedBook.setSuspended("ja", "S", false, 4L)!!
        parkedBook.setSuspended("ja", "S", true, 5L)!!
        parkedBook.add("ja", "Y", nowMs = 6L)!!
        assertEquals(2, parkedBook.counts("ja", 0L).total)
        assertNull(parkedBook.card("ja", "X"))
        assertNotNull(parkedBook.card("ja", "S"))
        assertNotNull(parkedBook.card("ja", "Y"))
        assertTrue(lesson.card.word == "X")

        // Cap of 1 always keeps the card just added.
        val single = ReviewDeckBook(maxCardsPerLang = 1)
        single.add("ja", "first", nowMs = 1L)!!
        single.add("ja", "second", nowMs = 2L)!!
        assertNull(single.card("ja", "first"))
        assertNotNull(single.card("ja", "second"))

        // Languages are bounded independently.
        val langs = ReviewDeckBook(maxCardsPerLang = 2)
        langs.add("ja", "A", nowMs = 1L)!!
        langs.add("ja", "B", nowMs = 2L)!!
        langs.add("zh", "旧", nowMs = 10L)!!
        langs.add("zh", "新", nowMs = 20L)!!
        langs.add("zh", "最新", nowMs = 30L)!!
        assertEquals(2, langs.counts("ja", 0L).total)
        assertEquals(2, langs.counts("zh", 0L).total)
        assertNotNull(langs.card("ja", "A"))
        assertNull(langs.card("zh", "旧"))

        // Sync respects the cap and never evicts the card it is currently adding.
        val synced = ReviewDeckBook(maxCardsPerLang = 2)
        synced.add("ja", "old", nowMs = 1L)!!
        val seeds = listOf(
            WordKnowledge("ja", "W1", status = KnowledgeStatus.KNOWN),
            WordKnowledge("ja", "W2", status = KnowledgeStatus.LEARNING),
            WordKnowledge("ja", "W3", status = KnowledgeStatus.REVIEWING),
        )
        assertEquals(3, synced.sync("ja", seeds, nowMs = 50L))
        assertEquals(2, synced.counts("ja", 0L).total)
        assertNull(synced.card("ja", "old"))
        assertNull(synced.card("ja", "W1"))
        assertNotNull(synced.card("ja", "W2"))
        assertNotNull(synced.card("ja", "W3"))
    }

    @Test
    fun importRespectsDeckCap() {
        val book = ReviewDeckBook(maxCardsPerLang = 2)
        fun json(word: String, updatedAt: Long, state: String = "NEW") =
            """{"langs":{"ja":{"cards":{"ja|$word":{"word":"$word","updatedAt":$updatedAt,"state":"$state"}}}}}"""
        assertEquals(1, book.importJson(json("A", 1L)))
        assertEquals(1, book.importJson(json("B", 2L)))
        assertEquals(1, book.importJson(json("C", 3L, state = "REVIEW")))
        assertEquals(2, book.counts("ja", 0L).total)
        // Newest import is protected, the older NEW card goes first even though C is newer anyway.
        assertNotNull(book.card("ja", "C"))
        assertNull(book.card("ja", "A"))
        assertNotNull(book.card("ja", "B"))

        // Replace mode loads exactly the file contents.
        val replaced = ReviewDeckBook(maxCardsPerLang = 10)
        replaced.add("ja", "stale", nowMs = 1L)!!
        assertEquals(2, replaced.importJson("""{"langs":{"ja":{"cards":{"ja|A":{"word":"A","updatedAt":1},"ja|B":{"word":"B","updatedAt":2}}}}}""", replace = true))
        assertNull(replaced.card("ja", "stale"))
        assertNotNull(replaced.card("ja", "A"))
        assertNotNull(replaced.card("ja", "B"))
    }
}
