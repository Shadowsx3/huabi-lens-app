@file:Suppress("UNNECESSARY_NOT_NULL_ASSERTION")

package com.huabi.lens.fsrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Fixed-day time helpers, clock injection, and small model-helper tests. */
class FsrsTimeAndClockTest {

    private val t0 = 1_700_000_000_000L
    private val day = FsrsTime.DAY_MS

    @Test
    fun fixedDayConversionsAreExactAndTimezoneFree() {
        assertEquals(60_000L, FsrsTime.MINUTE_MS)
        assertEquals(3_600_000L, FsrsTime.HOUR_MS)
        assertEquals(86_400_000L, FsrsTime.DAY_MS)
        assertEquals(1.0, FsrsTime.msToDays(day), 0.0)
        assertEquals(0.5, FsrsTime.msToDays(day / 2), 0.0)
        assertEquals(1.0 / 1440.0, FsrsTime.msToDays(FsrsTime.MINUTE_MS), 0.0)
        assertEquals(0.0, FsrsTime.msToDays(0L), 0.0)
        // Fractional milliseconds truncate toward zero (matching Math.trunc(interval * DAY_MS)).
        assertEquals(412_795_164L, FsrsTime.daysToMs(4.777721809269843))
        assertEquals(4_654_325_937L, FsrsTime.daysToMs(53.86951316227517))
        assertEquals(60_000L, FsrsTime.daysToMs(1.0 / 1440.0))
        assertEquals(3_307L, FsrsTime.daysToMs(3.827564746804539e-5))
        assertEquals(0L, FsrsTime.daysToMs(0.0))
        assertEquals(t0 + 86_400_000L, FsrsTime.dueAtMs(t0, 1.0))
        assertEquals(-1.0, FsrsTime.msToDays(-day), 0.0)

        for (bad in listOf(-0.001, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            try {
                FsrsTime.daysToMs(bad)
                fail("Expected invalid interval $bad to be rejected")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun mutableClockAdvancesAndValidatesInputs() {
        val clock = MutableFsrsClock(t0)
        assertEquals(t0, clock.nowMs())
        assertEquals(t0, clock.currentMs)
        clock.advanceBy(60_000L)
        assertEquals(t0 + 60_000L, clock.nowMs())
        clock.advanceByDays(1.5)
        assertEquals(t0 + 60_000L + (1.5 * day).toLong(), clock.nowMs())
        clock.setTo(t0 - 1)
        assertEquals(t0 - 1, clock.nowMs())
        for (bad in listOf(-1L, -day)) {
            try {
                clock.advanceBy(bad)
                fail("Expected negative advanceBy($bad) to fail")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
        for (bad in listOf(-0.5, Double.NaN, Double.POSITIVE_INFINITY)) {
            try {
                clock.advanceByDays(bad)
                fail("Expected negative advanceByDays($bad) to fail")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
        assertEquals(t0 - 1, clock.nowMs())
    }

    @Test
    fun cardHelpersExposeDueElapsedRetrievabilityAndDueMath() {
        val scheduler = FsrsScheduler(FsrsSchedulerConfig(), FsrsClock.fixed(t0))
        val base = scheduler.newCard("ja|猫")
        val first = scheduler.review(base, Rating.GOOD, t0).card
        assertEquals(t0, first.lastReviewedAtMs)
        assertEquals(0.0, first.elapsedDaysAt(t0), 0.0)
        // Negative elapsed time clamps to zero (clock skew or reviews out of order).
        assertEquals(0.0, first.elapsedDaysAt(t0 - 5 * day), 0.0)
        assertEquals(2.5, first.elapsedDaysAt(t0 + (2.5 * day).toLong()), 1e-15)
        assertFalse(first.isDueAt(first.dueAtMs - 1))
        assertTrue(first.isDueAt(first.dueAtMs))
        assertTrue(first.isDueAt(first.dueAtMs + 1))
        assertEquals(0.0, first.daysUntilDue(first.dueAtMs), 0.0)
        assertEquals(-1.0, first.daysUntilDue(first.dueAtMs + day), 1e-15)
        assertTrue(first.hasMemory)
        assertEquals(first.stability, first.memoryState.stability, 0.0)
        assertEquals(first.stabilityFast, first.memoryState.stabilityFast, 0.0)
        assertEquals(first.difficulty, first.memoryState.difficulty, 0.0)
        // Predictability helpers agree with the engine.
        val engine = Fsrs7()
        val atDue = first.dueAtMs
        val expectedR = engine.retrievability(first.memoryState, first.elapsedDaysAt(atDue))
        assertEquals(expectedR, first.retrievabilityAt(atDue), 0.0)
        assertEquals(expectedR, scheduler.retrievability(first, atDue)!!, 0.0)
        assertEquals(expectedR, first.retrievabilityAt(atDue, Parameters.DEFAULT), 0.0)
        // CardState.new rejects blank ids; dueAt helper matches the scheduler.
        assertEquals(first.dueAtMs, CardState.dueAt(t0, first.scheduledDays))
        try {
            CardState.new("  ", t0)
            fail("Expected blank id to fail")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun reviewLogDerivedProperties() {
        val scheduler = FsrsScheduler()
        val base = scheduler.newCard("ja|鳥")
        val good = scheduler.review(base, Rating.GOOD, t0)
        assertFalse(good.reviewLog!!.isLapse)
        assertEquals(FsrsTime.dueAtMs(t0, good.reviewLog!!.scheduledDays), good.reviewLog!!.dueAtMs)
        assertEquals(good.card.dueAtMs, good.reviewLog!!.dueAtMs)
        val again = scheduler.review(good.card, Rating.AGAIN, good.card.dueAtMs)
        assertTrue(again.reviewLog!!.isLapse)
        assertEquals(FsrsState.REVIEW, again.reviewLog!!.stateBefore)
        assertEquals(FsrsState.RELEARNING, again.reviewLog!!.stateAfter)
        assertEquals(good.card.dueAtMs, again.reviewLog!!.reviewedAtMs)
        assertEquals(again.card.dueAtMs, again.reviewLog!!.dueAtMs)
        // ReviewLog rejects negative elapsed/scheduled days and non-finite memory fields.
        for (block in listOf<() -> ReviewLog>(
            { again.reviewLog!!.copy(elapsedDays = -1.0) },
            { again.reviewLog!!.copy(scheduledDays = -0.1) },
            { again.reviewLog!!.copy(stabilityAfter = Double.NaN) },
            { again.reviewLog!!.copy(retrievabilityBefore = Double.POSITIVE_INFINITY) },
            { again.reviewLog!!.copy(learningStepBefore = -1) },
        )) {
            try {
                block()
                fail("Expected ReviewLog validation to reject")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
    }
}
