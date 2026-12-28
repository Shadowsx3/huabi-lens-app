package com.huabi.lens.fsrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

/**
 * Migration helper tests: fsrs-rs `memory_state_from_sm2` /
 * `scale_memory_state_to_interval` bridge, SM-2 card adaptation, and the
 * generic legacy-map constructor.
 */
class FsrsMigrationTest {

    private val t0 = 1_700_000_000_000L
    private val day = FsrsTime.DAY_MS

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message?.isNotBlank() == true)
        }
    }

    @Test
    fun memoryFromSm2HitsTargetRetentionAtLegacyInterval() {
        val parametersList = listOf(
            Parameters.DEFAULT,
            Parameters.of(
                Parameters.DEFAULT_WEIGHTS.toMutableList().also {
                    it[23] = 0.2
                    it[27] = 0.7
                    it[29] = 0.2
                    it[30] = 0.8
                },
            ),
        )
        for (parameters in parametersList) {
            val engine = Fsrs7(parameters)
            for (retention in listOf(0.8, 0.9, 0.95)) {
                for (interval in listOf(1.0, 30.0, 100.0)) {
                    val state = FsrsMigration.memoryFromSm2(interval, parameters, retention)
                    assertEquals(5.0, state.difficulty, 1e-12)
                    assertEquals(0.8, state.stabilityFast / state.stability, 1e-9)
                    assertTrue(state.stability.isFinite() && state.stability > 0.0)
                    // Recall at the legacy interval equals the assumed SM-2 retention.
                    assertEquals(retention, engine.retrievability(state, interval), 1e-6)
                    // The solved 90%-style interval for that retention returns the legacy interval.
                    val solved = engine.nextInterval(state, DesiredRetention(retention))
                    assertTrue(
                        "retention=$retention interval=$interval solved=$solved",
                        abs(solved - interval) < max(0.02, interval * 1e-3),
                    )
                }
            }
        }
        // Default retention is 90%; the shape is anchored to (S=1, Sf=0.8, D=5) scaled together.
        val defaultState = FsrsMigration.memoryFromSm2(30.0)
        assertTrue(defaultState.stability > 1.0)
        assertEquals(defaultState.stability * 0.8, defaultState.stabilityFast, 1e-9)
        assertEquals(5.0, defaultState.difficulty, 0.0)
        // Custom difficulty is honoured and clamped.
        assertEquals(7.25, FsrsMigration.memoryFromSm2(30.0, difficulty = 7.25).difficulty, 0.0)
        assertEquals(10.0, FsrsMigration.memoryFromSm2(30.0, difficulty = 99.0).difficulty, 0.0)
        assertEquals(1.0, FsrsMigration.memoryFromSm2(30.0, difficulty = 0.1).difficulty, 0.0)
    }

    @Test
    fun cardFromSm2GraduatedCardStartsInReviewAndIgnoresEase() {
        val card = FsrsMigration.cardFromSm2(
            cardId = "ja|猫",
            ease = 2.5,
            intervalDays = 30.0,
            repetitions = 5,
            lapses = 1,
            lastReviewedAtMs = t0 - 30 * day,
            dueAtMs = t0,
            nowMs = t0,
            lastRating = Rating.HARD,
        )
        assertEquals("ja|猫", card.cardId)
        assertEquals(FsrsState.REVIEW, card.state)
        assertEquals(30.0, card.scheduledDays, 0.0)
        assertEquals(t0, card.dueAtMs)
        assertEquals(t0 - 30 * day, card.lastReviewedAtMs)
        assertEquals(Rating.HARD, card.lastRating)
        assertEquals(5, card.reps)
        assertEquals(1, card.lapses)
        assertEquals(0, card.learningStep)
        assertEquals(t0, card.createdAtMs)
        val expectedMemory = FsrsMigration.memoryFromSm2(30.0)
        assertEquals(expectedMemory.stability, card.stability, 1e-12)
        assertEquals(expectedMemory.stabilityFast, card.stabilityFast, 1e-12)
        assertEquals(expectedMemory.difficulty, card.difficulty, 1e-12)
        // Recall at the legacy 30-day interval is 90%.
        assertEquals(0.9, Fsrs7().retrievability(card.memoryState, 30.0), 1e-6)
        // A migrated due card continues smoothly: Good at due grows the interval beyond 30 days.
        val next = FsrsScheduler(clock = FsrsClock.fixed(t0)).review(card, Rating.GOOD, t0)
        assertEquals(FsrsState.REVIEW, next.state)
        assertTrue("expected interval > 30d, was ${next.intervalDays}", next.intervalDays > 30.0)
        assertTrue(next.reviewLog!!.retrievabilityBefore!! in 0.89..0.91)

        // The ease factor is intentionally not used by FSRS-7's SM-2 bridge.
        val lowEase = FsrsMigration.cardFromSm2("ja|猫", ease = 1.3, intervalDays = 30.0, repetitions = 5, lapses = 1, lastReviewedAtMs = t0 - 30 * day, dueAtMs = t0, nowMs = t0)
        val highEase = FsrsMigration.cardFromSm2("ja|猫", ease = 3.0, intervalDays = 30.0, repetitions = 5, lapses = 1, lastReviewedAtMs = t0 - 30 * day, dueAtMs = t0, nowMs = t0)
        assertEquals(card.copy(lastRating = null), lowEase)
        assertEquals(lowEase, highEase)
    }

    @Test
    fun cardFromSm2HandlesNewLearningRelearningAndDerivedDueDates() {
        // Brand new SM-2 card: no memory, due at nowMs.
        val newCard = FsrsMigration.cardFromSm2("new", nowMs = t0)
        assertEquals(FsrsState.NEW, newCard.state)
        assertTrue(newCard.isNew)
        assertFalse(newCard.hasMemory)
        assertEquals(t0, newCard.dueAtMs)
        assertNull(newCard.lastReviewedAtMs)
        assertEquals(0, newCard.reps)
        assertEquals(0.0, newCard.scheduledDays, 0.0)

        // Learning card: reviewed, zero repetitions/interval, remembers last review time and due.
        val learning = FsrsMigration.cardFromSm2(
            "learning",
            intervalDays = 0.0,
            repetitions = 0,
            lastReviewedAtMs = t0 - 10 * 60_000L,
            dueAtMs = t0,
            nowMs = t0 - day,
        )
        assertEquals(FsrsState.LEARNING, learning.state)
        assertFalse(learning.hasMemory)
        assertEquals(t0, learning.dueAtMs)
        assertEquals(t0 - 10 * 60_000L, learning.lastReviewedAtMs)
        assertEquals(t0 - day, learning.createdAtMs)

        // Lapses without a memory state hint at RELEARNING; explicit stateHint wins.
        val relearning = FsrsMigration.cardFromSm2("rel", lapses = 2, lastReviewedAtMs = t0 - 60_000L, nowMs = t0)
        assertEquals(FsrsState.RELEARNING, relearning.state)
        assertEquals(2, relearning.lapses)
        assertEquals(t0, relearning.dueAtMs)
        val hinted = FsrsMigration.cardFromSm2("hinted", repetitions = 1, intervalDays = 0.5, lastReviewedAtMs = t0 - day, nowMs = t0, stateHint = FsrsState.RELEARNING)
        assertEquals(FsrsState.RELEARNING, hinted.state)
        assertTrue(hinted.hasMemory)
        assertEquals(1, hinted.reps)
        assertEquals(0.5, hinted.scheduledDays, 0.0)
        // Due date derived from lastReviewedAtMs + interval when dueAtMs is absent.
        assertEquals(t0 - day + day / 2, hinted.dueAtMs)
        assertTrue(hinted.lastRating == null)

        // Sub-day interval with repetitions is LEARNING unless hinted otherwise.
        val shortInterval = FsrsMigration.cardFromSm2("short", intervalDays = 0.25, repetitions = 2, lastReviewedAtMs = t0, nowMs = t0, dueAtMs = t0 + 6 * 3_600_000L)
        assertEquals(FsrsState.LEARNING, shortInterval.state)
        assertTrue(shortInterval.hasMemory)
        assertEquals(0.25, shortInterval.scheduledDays, 0.0)
        assertEquals(t0 + 6 * 3_600_000L, shortInterval.dueAtMs)
        assertEquals(2, shortInterval.reps)

        // Invalid inputs.
        assertThrowsIllegalArgument { FsrsMigration.cardFromSm2("") }
        assertThrowsIllegalArgument { FsrsMigration.cardFromSm2("x", repetitions = -1) }
        assertThrowsIllegalArgument { FsrsMigration.cardFromSm2("x", lapses = -1) }
        assertThrowsIllegalArgument { FsrsMigration.cardFromSm2("x", intervalDays = -1.0) }
        assertThrowsIllegalArgument { FsrsMigration.cardFromSm2("x", intervalDays = Double.NaN) }
    }

    @Test
    fun cardFromLegacyMapParsesSm2StyleFields() {
        val legacy = mapOf(
            "card_id" to "ja|猫",
            "ease" to 2.36,
            "interval_days" to 12,
            "repetitions" to 4,
            "lapses" to 1,
            "last_reviewed_at_ms" to (t0 - 12 * day),
            "dueAtMs" to t0,
            "state" to "REVIEW",
            "lastGrade" to "good",
            "created_at" to (t0 - 90 * day),
            "unknownField" to "ignored",
        )
        val card = FsrsMigration.cardFromLegacyMap(legacy, nowMs = t0)
        assertEquals("ja|猫", card.cardId)
        assertEquals(FsrsState.REVIEW, card.state)
        assertEquals(12.0, card.scheduledDays, 0.0)
        assertEquals(t0, card.dueAtMs)
        assertEquals(t0 - 12 * day, card.lastReviewedAtMs)
        assertEquals(t0 - 90 * day, card.createdAtMs)
        assertEquals(Rating.GOOD, card.lastRating)
        assertEquals(4, card.reps)
        assertEquals(1, card.lapses)
        assertEquals(FsrsMigration.memoryFromSm2(12.0), card.memoryState)

        // String numbers, "word" as identifier, and missing due date derived from last review + interval.
        val wordMap = mapOf(
            "word" to "猫",
            "interval" to "7",
            "reps" to "2",
            "lastReviewedAt" to (t0 - 7 * day).toString(),
        )
        val wordCard = FsrsMigration.cardFromLegacyMap(wordMap, nowMs = t0)
        assertEquals("猫", wordCard.cardId)
        assertEquals(FsrsState.REVIEW, wordCard.state)
        assertEquals(7.0, wordCard.scheduledDays, 0.0)
        assertEquals(t0, wordCard.dueAtMs)
        assertEquals(2, wordCard.reps)
        assertEquals(0, wordCard.lapses)
        assertEquals(FsrsMigration.memoryFromSm2(7.0).stability, wordCard.stability, 1e-12)

        // Minimal legacy export without interval/reps but with lastReviewedAt behaves like LEARNING.
        val onlyReviewed = mapOf("id" to "x", "lastReviewedAtMs" to t0 - 60_000L)
        val onlyReviewedCard = FsrsMigration.cardFromLegacyMap(onlyReviewed, nowMs = t0)
        assertEquals(FsrsState.LEARNING, onlyReviewedCard.state)
        assertEquals(t0, onlyReviewedCard.dueAtMs)
        assertFalse(onlyReviewedCard.hasMemory)

        // Missing id is an error.
        assertThrowsIllegalArgument { FsrsMigration.cardFromLegacyMap(mapOf("interval" to 5), nowMs = t0) }
    }

    @Test
    fun cardFromLegacyMapAcceptsFsrs7StateDirectly() {
        val fields = mapOf(
            "cardId" to "ja|犬",
            "state" to "REVIEW",
            "stability" to 10.0,
            "stability_fast" to 8.0,
            "difficulty" to 5.0,
            "due_at_ms" to t0 + day,
            "last_reviewed_at_ms" to t0,
            "last_rating" to "HARD",
            "reps" to 7,
            "lapses" to 2,
            "learning_step" to 0,
            "scheduled_days" to 12.5,
            "created_at_ms" to t0 - 100 * day,
        )
        val card = FsrsMigration.cardFromLegacyMap(fields, nowMs = t0)
        assertEquals("ja|犬", card.cardId)
        assertEquals(FsrsState.REVIEW, card.state)
        assertEquals(10.0, card.stability, 0.0)
        assertEquals(8.0, card.stabilityFast, 0.0)
        assertEquals(5.0, card.difficulty, 0.0)
        assertEquals(t0 + day, card.dueAtMs)
        assertEquals(t0, card.lastReviewedAtMs)
        assertEquals(Rating.HARD, card.lastRating)
        assertEquals(7, card.reps)
        assertEquals(2, card.lapses)
        assertEquals(0, card.learningStep)
        assertEquals(12.5, card.scheduledDays, 0.0)
        assertEquals(t0 - 100 * day, card.createdAtMs)

        // A scheduled day interval below one day without explicit state infers LEARNING.
        val learning = FsrsMigration.cardFromLegacyMap(
            mapOf(
                "cardId" to "l",
                "stability" to 1.0,
                "stabilityFast" to 0.8,
                "difficulty" to 6.0,
                "scheduledDays" to 10.0 / 1440.0,
                "lastReviewedAtMs" to t0,
                "dueAtMs" to t0 + 600_000L,
            ),
            nowMs = t0,
        )
        assertEquals(FsrsState.LEARNING, learning.state)
        assertEquals(1, learning.reps) // memory present -> at least one review
        assertEquals("l", learning.cardId)
    }

    @Test
    fun cardFromLegacyMapBridgesFsrs6StyleStatesAndSuspendedHint() {
        // FSRS-6 stored only stability + difficulty: fast stability falls back to 0.8 * S.
        val fsrs6Style = mapOf(
            "cardId" to "ja|鳥",
            "stability" to 25.0,
            "difficulty" to 6.5,
            "dueAt" to t0,
            "lastReview" to t0 - 20 * day,
            "reps" to 9,
            "scheduledDays" to 20.0,
            "state" to "REVIEW",
        )
        val bridged = FsrsMigration.cardFromLegacyMap(fsrs6Style, nowMs = t0)
        assertEquals(25.0, bridged.stability, 0.0)
        assertEquals(20.0, bridged.stabilityFast, 1e-12)
        assertEquals(6.5, bridged.difficulty, 0.0)
        assertEquals(FsrsState.REVIEW, bridged.state)
        assertEquals(9, bridged.reps)
        assertEquals(t0, bridged.dueAtMs)

        // Difficulty missing -> 5.0; state "SUSPENDED"/4 is ignored for phase inference.
        val suspendedReview = mapOf(
            "cardId" to "s1",
            "stability" to 10.0,
            "stabilityFast" to 8.0,
            "scheduledDays" to 30.0,
            "state" to "SUSPENDED",
            "lastReviewedAtMs" to t0,
        )
        val inferredReview = FsrsMigration.cardFromLegacyMap(suspendedReview, nowMs = t0)
        assertEquals(5.0, inferredReview.difficulty, 0.0)
        assertEquals(FsrsState.REVIEW, inferredReview.state)

        val suspendedLearning = mapOf(
            "cardId" to "s2",
            "stability" to 10.0,
            "stabilityFast" to 8.0,
            "scheduledDays" to 0.01,
            "state" to 4,
            "lastReviewedAtMs" to t0,
        )
        val inferredLearning = FsrsMigration.cardFromLegacyMap(suspendedLearning, nowMs = t0)
        assertEquals(FsrsState.LEARNING, inferredLearning.state)

        // Values outside bounds are clamped into valid FSRS-7 ranges.
        val clamped = FsrsMigration.cardFromLegacyMap(
            mapOf("cardId" to "clamp", "stability" to 1e9, "stabilityFast" to -5.0, "difficulty" to 0.2, "scheduledDays" to 1.0, "lastReviewedAtMs" to t0),
            nowMs = t0,
        )
        assertEquals(Fsrs7.S_MAX, clamped.stability, 0.0)
        assertTrue(clamped.stabilityFast >= Fsrs7.S_MIN)
        assertEquals(1.0, clamped.difficulty, 0.0)
        // Legacy numeric state codes 0..3 map to FsrsState.
        assertEquals(FsrsState.NEW, FsrsState.parseOrNull("0"))
        assertEquals(FsrsState.LEARNING, FsrsState.parseOrNull("1"))
        assertEquals(FsrsState.REVIEW, FsrsState.parseOrNull("2"))
        assertEquals(FsrsState.RELEARNING, FsrsState.parseOrNull("3"))
        assertNull(FsrsState.parseOrNull("4"))
        assertEquals(FsrsState.REVIEW, FsrsState.parseOrNull("review"))
        assertEquals(Rating.EASY, Rating.parseOrNull("4"))
        assertEquals(Rating.AGAIN, Rating.parseOrNull("again"))
        assertNotNull(Rating.parseOrNull("HARD"))
        assertNull(Rating.parseOrNull("5"))
    }
}
