package com.huabi.lens.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plain JUnit tests for the pure scheduler (no Android, injected clock). */
class ReviewSchedulerTest {

    private val t0 = 1_700_000_000_000L
    private val day = ReviewScheduler.DAY_MS

    private fun card(
        word: String = "食べる",
        reading: String = "たべる",
        gloss: String = "to eat",
        ease: Float = ReviewScheduler.INITIAL_EASE,
        intervalDays: Float = 0f,
        repetitions: Int = 0,
        lapses: Int = 0,
        state: ReviewState = ReviewState.NEW,
        dueAt: Long = 0L,
        suspended: Boolean = false,
        suspendedFrom: ReviewState? = null,
    ) = ReviewCard(
        id = "ja|$word",
        lang = "ja",
        word = word,
        reading = reading,
        gloss = gloss,
        source = "manual",
        createdAt = t0,
        updatedAt = t0,
        dueAt = dueAt,
        intervalDays = intervalDays,
        ease = ease,
        repetitions = repetitions,
        lapses = lapses,
        state = state,
        lastReviewedAt = 0L,
        lastGrade = null,
        suspended = suspended,
        suspendedFrom = suspendedFrom,
    )

    @Test
    fun newCardGoodGraduatesToOneDay() {
        val start = card()
        val result = ReviewScheduler.grade(start, ReviewGrade.GOOD, t0)

        assertEquals(1f, result.intervalDays, 0f)
        assertEquals(1, result.repetitions)
        assertEquals(0, result.lapses)
        assertEquals(ReviewState.REVIEW, result.state)
        assertEquals(ReviewScheduler.INITIAL_EASE, result.ease, 0f)
        assertEquals(t0 + day, result.dueAt)
        assertEquals(ReviewGrade.GOOD, result.lastGrade)
        assertEquals(t0, result.lastReviewedAt)
        assertEquals(t0, result.updatedAt)
        assertFalse(result.suspended)
        assertNull(result.suspendedFrom)

        // Input is never mutated.
        assertEquals(ReviewState.NEW, start.state)
        assertEquals(0f, start.intervalDays, 0f)
        assertEquals(0L, start.dueAt)
        assertNull(start.lastGrade)
    }

    @Test
    fun newCardEasyAlsoGraduatesToOneDayWithEaseBump() {
        val result = ReviewScheduler.grade(card(), ReviewGrade.EASY, t0)

        assertEquals(1f, result.intervalDays, 0f)
        assertEquals(t0 + day, result.dueAt)
        assertEquals(2.65f, result.ease, 1e-4f)
        assertEquals(1, result.repetitions)
        assertEquals(ReviewState.REVIEW, result.state)
        assertEquals(ReviewGrade.EASY, result.lastGrade)
    }

    @Test
    fun newCardHardStaysInTenMinuteLearningStep() {
        val result = ReviewScheduler.grade(card(), ReviewGrade.HARD, t0)

        assertEquals(0f, result.intervalDays, 0f)
        assertEquals(t0 + 10L * 60_000L, result.dueAt)
        assertEquals(2.35f, result.ease, 1e-4f)
        assertEquals(0, result.repetitions)
        assertEquals(0, result.lapses)
        assertEquals(ReviewState.LEARNING, result.state)
        assertEquals(ReviewGrade.HARD, result.lastGrade)

        // Good after that learning step graduates to one day.
        val graduated = ReviewScheduler.grade(result, ReviewGrade.GOOD, result.dueAt)
        assertEquals(1f, graduated.intervalDays, 0f)
        assertEquals(ReviewState.REVIEW, graduated.state)
        assertEquals(1, graduated.repetitions)
    }

    @Test
    fun newCardAgainResetsToTenMinutesAndCountsLapse() {
        val result = ReviewScheduler.grade(card(), ReviewGrade.AGAIN, t0)

        assertEquals(0f, result.intervalDays, 0f)
        assertEquals(t0 + ReviewScheduler.LEARNING_STEP_MS, result.dueAt)
        assertEquals(2.3f, result.ease, 1e-4f)
        assertEquals(0, result.repetitions)
        assertEquals(1, result.lapses)
        assertEquals(ReviewState.LEARNING, result.state)
        assertEquals(ReviewGrade.AGAIN, result.lastGrade)
    }

    @Test
    fun goodGrowsIntervalByEaseWithFixedClock() {
        var now = t0
        var c = card()

        c = ReviewScheduler.grade(c, ReviewGrade.GOOD, now)
        assertEquals(1f, c.intervalDays, 0f)
        assertEquals(now + day, c.dueAt)
        assertEquals(1, c.repetitions)

        now = c.dueAt
        c = ReviewScheduler.grade(c, ReviewGrade.GOOD, now)
        assertEquals(2.5f, c.intervalDays, 0f)
        assertEquals(now + 216_000_000L, c.dueAt)
        assertEquals(2, c.repetitions)
        assertEquals(2.5f, c.ease, 0f)

        now = c.dueAt
        c = ReviewScheduler.grade(c, ReviewGrade.GOOD, now)
        assertEquals(6.25f, c.intervalDays, 0f)
        assertEquals(now + 540_000_000L, c.dueAt)
        assertEquals(3, c.repetitions)

        // GOOD never changes ease, even after many reviews.
        repeat(5) { c = ReviewScheduler.grade(c, ReviewGrade.GOOD, c.dueAt) }
        assertEquals(2.5f, c.ease, 0f)
        assertEquals(8, c.repetitions)
        assertEquals(ReviewState.REVIEW, c.state)
    }

    @Test
    fun easyGrowsFasterThanGoodAndRaisesEase() {
        var c = card()
        c = ReviewScheduler.grade(c, ReviewGrade.GOOD, t0) // interval 1, ease 2.5, reps 1
        val now = c.dueAt
        val easy = ReviewScheduler.grade(c, ReviewGrade.EASY, now)
        assertEquals(3.25f, easy.intervalDays, 0f) // 1 * 2.5 * 1.3
        assertEquals(now + 280_800_000L, easy.dueAt)
        assertEquals(2.65f, easy.ease, 1e-4f)
        assertEquals(2, easy.repetitions)
        assertEquals(ReviewState.REVIEW, easy.state)

        val good = ReviewScheduler.grade(c, ReviewGrade.GOOD, now)
        assertEquals(2.5f, good.intervalDays, 0f)
        assertTrue(easy.intervalDays > good.intervalDays)
    }

    @Test
    fun hardGrowsSlowlyAndLowersEase() {
        var c = card()
        c = ReviewScheduler.grade(c, ReviewGrade.GOOD, t0) // interval 1, ease 2.5, reps 1
        val now = c.dueAt
        val hard = ReviewScheduler.grade(c, ReviewGrade.HARD, now)
        assertEquals(1.2f, hard.intervalDays, 1e-5f) // 1 * 1.2
        assertEquals(ReviewScheduler.dueFrom(now, hard.intervalDays), hard.dueAt)
        assertEquals(now + Math.round(1.2f.toDouble() * day.toDouble()), hard.dueAt)
        assertEquals(2.35f, hard.ease, 1e-4f)
        assertEquals(2, hard.repetitions)
        assertEquals(ReviewState.REVIEW, hard.state)
        assertEquals(0, hard.lapses)

        // HARD on an interval shorter than 1 day still schedules at least one day.
        val tiny = card(intervalDays = 0.2f, repetitions = 2, ease = 2.0f, state = ReviewState.REVIEW)
        val minHard = ReviewScheduler.grade(tiny, ReviewGrade.HARD, now)
        assertEquals(1f, minHard.intervalDays, 0f)
        assertEquals(now + day, minHard.dueAt)
    }

    @Test
    fun againOnReviewCardResetsIntervalAndEntersRelearning() {
        var c = card()
        c = ReviewScheduler.grade(c, ReviewGrade.GOOD, t0)
        c = ReviewScheduler.grade(c, ReviewGrade.GOOD, c.dueAt) // interval 2.5, reps 2
        val now = c.dueAt
        val again = ReviewScheduler.grade(c, ReviewGrade.AGAIN, now)

        assertEquals(0f, again.intervalDays, 0f)
        assertEquals(now + ReviewScheduler.LEARNING_STEP_MS, again.dueAt)
        assertEquals(0, again.repetitions)
        assertEquals(1, again.lapses)
        assertEquals(2.3f, again.ease, 1e-4f)
        assertEquals(ReviewState.RELEARNING, again.state)
        assertEquals(ReviewGrade.AGAIN, again.lastGrade)
        assertEquals(now, again.lastReviewedAt)

        // Hard during relearning stays in RELEARNING; Good graduates back to REVIEW.
        val hard = ReviewScheduler.grade(again, ReviewGrade.HARD, again.dueAt)
        assertEquals(ReviewState.RELEARNING, hard.state)
        assertEquals(0, hard.repetitions)
        assertEquals(2.15f, hard.ease, 1e-4f)

        val good = ReviewScheduler.grade(hard, ReviewGrade.GOOD, hard.dueAt)
        assertEquals(ReviewState.REVIEW, good.state)
        assertEquals(1, good.repetitions)
        assertEquals(1f, good.intervalDays, 0f)
    }

    @Test
    fun easeIsClampedBetweenOnePointThreeAndThree() {
        var c = card()
        repeat(20) { i ->
            c = ReviewScheduler.grade(c, ReviewGrade.AGAIN, t0 + i * 1000L)
            assertTrue("ease floor at step $i", c.ease >= 1.3f)
        }
        assertEquals(1.3f, c.ease, 0f)
        val floored = ReviewScheduler.grade(c, ReviewGrade.AGAIN, t0)
        assertEquals(1.3f, floored.ease, 0f)

        var e = card()
        repeat(20) { i ->
            e = ReviewScheduler.grade(e, ReviewGrade.EASY, t0 + i * day)
            assertTrue("ease ceiling at step $i", e.ease <= 3.0f)
        }
        assertEquals(3.0f, e.ease, 0f)
        val capped = ReviewScheduler.grade(e, ReviewGrade.EASY, t0)
        assertEquals(3.0f, capped.ease, 0f)
    }

    @Test
    fun intervalsAreCappedAt365DaysAndInvalidNumbersAreRepaired() {
        val long = card(intervalDays = 300f, ease = 3.0f, repetitions = 5, state = ReviewState.REVIEW)
        val capped = ReviewScheduler.grade(long, ReviewGrade.GOOD, t0)
        assertEquals(365f, capped.intervalDays, 0f)
        assertEquals(t0 + 365L * day, capped.dueAt)

        val silly = card(
            intervalDays = 9999f,
            ease = 99f,
            repetitions = 3,
            state = ReviewState.REVIEW,
        )
        val repaired = ReviewScheduler.grade(silly, ReviewGrade.GOOD, t0)
        assertEquals(3.0f, repaired.ease, 0f)
        assertEquals(365f, repaired.intervalDays, 0f)

        val nan = card(intervalDays = Float.NaN, ease = Float.NaN, repetitions = 1, state = ReviewState.REVIEW)
        val fixed = ReviewScheduler.grade(nan, ReviewGrade.GOOD, t0)
        assertEquals(ReviewScheduler.INITIAL_EASE, fixed.ease, 0f)
        assertEquals(1f, fixed.intervalDays, 0f)
        assertEquals(t0 + day, fixed.dueAt)
    }

    @Test
    fun isDueUsesDueAtAndIgnoresSuspendedCards() {
        val c = card(dueAt = 1_000L)
        assertFalse(ReviewScheduler.isDue(c, 999L))
        assertTrue(ReviewScheduler.isDue(c, 1_000L))
        assertTrue(ReviewScheduler.isDue(c, 5_000L))
        assertFalse(c.copy(suspended = true, state = ReviewState.SUSPENDED).isDueAt(5_000L))
    }

    @Test
    fun suspendAndUnsuspendKeepTheSchedule() {
        var c = card()
        c = ReviewScheduler.grade(c, ReviewGrade.GOOD, t0)
        c = ReviewScheduler.grade(c, ReviewGrade.GOOD, c.dueAt) // REVIEW, interval 2.5
        val before = c

        val laterMs = t0 + 10L * day
        val suspended = ReviewScheduler.suspend(c, laterMs)
        assertTrue(suspended.suspended)
        assertEquals(ReviewState.SUSPENDED, suspended.state)
        assertEquals(ReviewState.REVIEW, suspended.suspendedFrom)
        assertEquals(before.dueAt, suspended.dueAt)
        assertEquals(before.intervalDays, suspended.intervalDays, 0f)
        assertEquals(before.ease, suspended.ease, 0f)
        assertEquals(before.repetitions, suspended.repetitions)
        assertEquals(laterMs, suspended.updatedAt)
        assertFalse(suspended.isDueAt(laterMs + 100 * day))
        assertSame(suspended, ReviewScheduler.suspend(suspended, laterMs + 1L))

        // Grading is a no-op while suspended.
        val graded = ReviewScheduler.grade(suspended, ReviewGrade.EASY, laterMs + 1L)
        assertEquals(suspended, graded)

        val restored = ReviewScheduler.unsuspend(suspended, laterMs + 2L)
        assertFalse(restored.suspended)
        assertEquals(ReviewState.REVIEW, restored.state)
        assertNull(restored.suspendedFrom)
        assertEquals(before.dueAt, restored.dueAt)
        assertEquals(before.ease, restored.ease, 0f)
        assertEquals(before.repetitions, restored.repetitions)
        assertEquals(before.lastReviewedAt, restored.lastReviewedAt)
        assertTrue(restored.isDueAt(laterMs + 2L))
        assertSame(restored, ReviewScheduler.unsuspend(restored, laterMs + 3L))

        // A never-graded NEW card returns to NEW.
        val parkedNew = ReviewScheduler.suspend(card(dueAt = t0), t0)
        assertEquals(ReviewState.NEW, parkedNew.suspendedFrom)
        assertEquals(ReviewState.NEW, ReviewScheduler.unsuspend(parkedNew, t0 + 1L).state)
    }

    @Test
    fun dayUsesExactly24Hours() {
        assertEquals(86_400_000L, ReviewScheduler.DAY_MS)
        assertEquals(60_000L, ReviewScheduler.MINUTE_MS)
        assertEquals(10L * 60_000L, ReviewScheduler.LEARNING_STEP_MS)
    }
}
