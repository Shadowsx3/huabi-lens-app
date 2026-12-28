@file:Suppress("UNNECESSARY_NOT_NULL_ASSERTION")

package com.huabi.lens.fsrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max

/**
 * Scheduler tests for the FSRS-7 port of ts-fsrs `DefaultScheduler` and its
 * middlewares (learning steps, fuzzing, maximum interval, monotonic intervals,
 * stats). Expected intervals/states were cross-checked with an independent
 * double-precision port of the reference formulas and the published ts-fsrs /
 * fsrs-rs vectors.
 */
class FsrsSchedulerTest {

    private val t0 = 1_700_000_000_000L
    private val day = FsrsTime.DAY_MS
    private val minute = FsrsTime.MINUTE_MS

    private fun scheduler(
        config: FsrsSchedulerConfig = FsrsSchedulerConfig(),
        clock: FsrsClock = FsrsClock.fixed(t0),
    ): FsrsScheduler = FsrsScheduler(config, clock)

    private fun assertClose(expected: Double, actual: Double, tolerance: Double = 1e-9, message: String = "") {
        assertTrue(
            "$message expected $expected but was $actual (tolerance $tolerance)",
            abs(expected - actual) <= tolerance,
        )
    }

    private fun assertRelative(expected: Double, actual: Double, relative: Double = 1e-6, message: String = "") {
        val tolerance = max(1e-9, abs(expected) * relative)
        assertTrue(
            "$message expected $expected but was $actual (tolerance $tolerance)",
            abs(expected - actual) <= tolerance,
        )
    }

    private val newCardId = "ja|猫"

    @Test
    fun newCardIsNewDueImmediatelyAndCarriesNoMemory() {
        val s = scheduler()
        val card = s.newCard(newCardId)
        assertEquals(newCardId, card.cardId)
        assertEquals(FsrsState.NEW, card.state)
        assertTrue(card.isNew)
        assertFalse(card.hasMemory)
        assertNull(card.memoryStateOrNull)
        assertNull(card.lastReviewedAtMs)
        assertNull(card.lastRating)
        assertEquals(0.0, card.stability, 0.0)
        assertEquals(0.0, card.stabilityFast, 0.0)
        assertEquals(0.0, card.difficulty, 0.0)
        assertEquals(t0, card.dueAtMs)
        assertEquals(t0, card.createdAtMs)
        assertEquals(0, card.reps)
        assertEquals(0, card.lapses)
        assertEquals(0, card.learningStep)
        assertEquals(0.0, card.scheduledDays, 0.0)
        assertTrue(s.isDue(card))
        assertTrue(s.isDue(card, t0))
        assertFalse(s.isDue(card, t0 - 1))
        assertNull(s.retrievability(card))
        assertEquals(0.0, card.retrievabilityAt(t0), 0.0)
        // Explicit due date override is preserved.
        val scheduledLater = s.newCard("other", nowMs = t0, dueAtMs = t0 + day)
        assertEquals(t0 + day, scheduledLater.dueAtMs)
        assertEquals(t0, scheduledLater.createdAtMs)
        assertFalse(s.isDue(scheduledLater, t0))
    }

    @Test
    fun newCardDefaultFsrs7PolicyForAllFourRatings() {
        val s = scheduler()
        val base = s.newCard(newCardId)
        data class Expected(val rating: Rating, val state: FsrsState, val interval: Double, val dueOffsetMs: Long)

        val expected = listOf(
            Expected(Rating.AGAIN, FsrsState.LEARNING, 1.0 / 1440.0, 60_000L),
            Expected(Rating.HARD, FsrsState.LEARNING, 0.5974611740746611, 51_620_645L),
            Expected(Rating.GOOD, FsrsState.REVIEW, 4.777721809269843, 412_795_164L),
            Expected(Rating.EASY, FsrsState.REVIEW, 53.86951316227517, 4_654_325_937L),
        )
        val preview = s.preview(base, t0)
        assertEquals(listOf(Rating.AGAIN, Rating.HARD, Rating.GOOD, Rating.EASY), preview.keys.toList())

        for (e in expected) {
            val p = preview.getValue(e.rating)
            assertTrue(p.isPreview)
            assertNull(p.reviewLog)
            assertNull(p.rating)
            assertNull(p.retrievabilityBefore)
            assertEquals(e.state, p.state)
            assertRelative(e.interval, p.intervalDays, 1e-9, "preview interval ${e.rating}")
            assertEquals(t0 + e.dueOffsetMs, p.dueAtMs)

            val result = s.review(base, e.rating, t0)
            assertEquals(p.card, result.card)
            assertEquals(p.dueAtMs, result.dueAtMs)
            val log = result.reviewLog!!
            assertEquals(e.rating, log.rating)
            assertEquals(e.rating, result.rating)
            assertEquals(t0, log.reviewedAtMs)
            assertEquals(0.0, log.elapsedDays, 0.0)
            assertNull(log.retrievabilityBefore)
            assertEquals(FsrsState.NEW, log.stateBefore)
            assertEquals(e.state, log.stateAfter)
            assertEquals(0, log.learningStepBefore)
            assertEquals(0, log.learningStepAfter)
            assertEquals(0.0, log.stabilityBefore, 0.0)
            assertEquals(0.0, log.stabilityFastBefore, 0.0)
            assertEquals(0.0, log.difficultyBefore, 0.0)
            assertFalse(log.isLapse)

            val card = result.card
            assertEquals(e.state, card.state)
            assertEquals(t0 + e.dueOffsetMs, card.dueAtMs)
            assertEquals(t0, card.lastReviewedAtMs)
            assertEquals(e.rating, card.lastRating)
            assertEquals(1, card.reps)
            assertEquals(0, card.lapses)
            assertEquals(0, card.learningStep)
            assertEquals(t0, card.createdAtMs)
            assertRelative(e.interval, card.scheduledDays, 1e-9)
            assertEquals(card.scheduledDays, result.intervalDays, 0.0)
            // New-card memory is exactly the initial memory for the rating.
            val initial = s.engine.initialMemory(e.rating)
            assertEquals(initial, card.memoryState)
            assertEquals(initial.stability, log.stabilityAfter, 0.0)
            assertEquals(initial.stabilityFast, log.stabilityFastAfter, 0.0)
            assertEquals(initial.difficulty, log.difficultyAfter, 0.0)
            // dueAt is derived from trunc(scheduledDays * DAY_MS).
            assertEquals(t0 + FsrsTime.daysToMs(card.scheduledDays), card.dueAtMs)
        }
        // Specific published values: Again starts with the 1-minute step (model interval is only ~3.3 s),
        // Hard is overridden by the 14.3 h model interval, Good graduates to ~4.78 days, Easy to ~53.87 days.
        assertRelative(3.827564746804539e-5, s.engine.nextInterval(s.engine.initialMemory(Rating.AGAIN), DesiredRetention.DEFAULT), 1e-6)
        assertEquals(FsrsState.LEARNING, preview.getValue(Rating.AGAIN).state)
        assertEquals(60_000L, preview.getValue(Rating.AGAIN).dueAtMs - t0)
        assertEquals(FsrsState.REVIEW, preview.getValue(Rating.GOOD).state)
        assertEquals(1.0, s.engine.initialMemory(Rating.EASY).difficulty, 0.0)
    }

    @Test
    fun learningStepsParseValidateAndRoundToSeconds() {
        assertEquals(1.0, LearningStep.parse("1m").minutes, 0.0)
        assertEquals(10.0, LearningStep.parse("10m").minutes, 0.0)
        assertEquals(1.5, LearningStep.parse(" 1.5m ").minutes, 0.0)
        assertEquals(120.0, LearningStep.parse("2h").minutes, 0.0)
        assertEquals(720.0, LearningStep.parse("0.5d").minutes, 0.0)
        assertEquals(0.5, LearningStep.parse(".5m").minutes, 0.0)
        assertEquals(0.0, LearningStep.parse("0m").minutes, 0.0)
        assertEquals(1.0, LearningStep.parse("1M").minutes, 0.0) // units are matched case-insensitively
        assertEquals("1m", LearningStep.ONE_MINUTE.toString())
        assertEquals("10m", LearningStep.TEN_MINUTES.toString())
        assertEquals("2h", LearningStep.parse("2h").toString())
        assertEquals("1d", LearningStep.parse("1d").toString())
        assertEquals("1.5m", LearningStep.parse("1.5m").toString())
        assertEquals(listOf(LearningStep(1.0), LearningStep(10.0)), LearningStep.DEFAULT_LEARNING_STEPS)
        assertEquals(listOf(LearningStep(10.0)), LearningStep.DEFAULT_RELEARNING_STEPS)
        assertEquals(10.0 / 1440.0, LearningStep(10.0).roundedIntervalDays()!!, 0.0)
        assertEquals(1.0 / 1440.0, LearningStep(1.0).roundedIntervalDays()!!, 0.0)
        // 0.001 minutes = 0.06 seconds -> rounds to 0 seconds -> no scheduled interval.
        assertNull(LearningStep(0.001).roundedIntervalDays())
        assertNull(LearningStep(0.0).roundedIntervalDays())
        // 0.01 minutes = 0.6 seconds -> rounds to 1 second.
        assertEquals(1.0 / 86400.0, LearningStep(0.01).roundedIntervalDays()!!, 1e-15)

        for (bad in listOf("", "10", "10s", "abc", "-1m", "1.2.3m", "m", "1 m")) {
            try {
                LearningStep.parse(bad)
                fail("Expected parse failure for '$bad'")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
        for (badMinutes in listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            try {
                LearningStep(badMinutes)
                fail("Expected step validation failure for $badMinutes")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun againThenGoodFollowsLearningStepsAndGraduates() {
        val s = scheduler()
        val base = s.newCard(newCardId)

        // Again on a new card: 1-minute learning step, still step 0.
        val first = s.review(base, Rating.AGAIN, t0)
        assertEquals(FsrsState.LEARNING, first.state)
        assertEquals(0, first.card.learningStep)
        assertEquals(t0 + 60_000L, first.dueAtMs)
        assertEquals(0, first.card.lapses)

        // Good at due: model interval (~27.5 min) overrides the 10-minute step, moves to step 1.
        val second = s.review(first.card, Rating.GOOD, first.card.dueAtMs)
        assertEquals(FsrsState.LEARNING, second.state)
        assertEquals(1, second.card.learningStep)
        assertRelative(1.0 / 1440.0, second.reviewLog!!.elapsedDays, 1e-9)
        assertRelative(0.019074306727580908, second.intervalDays, 1e-6)
        assertEquals(first.card.dueAtMs + 1_648_020L, second.dueAtMs)
        assertEquals(2, second.card.reps)
        assertEquals(0, second.card.lapses)
        assertEquals(0.41502251, second.card.stability, 1e-7)
        assertEquals(10.26968277, second.card.stabilityFast, 1e-7)
        assertEquals(6.109214, second.card.difficulty, 1e-7)
        assertEquals(
            s.engine.nextState(first.card.memoryState, second.reviewLog!!.elapsedDays, Rating.GOOD),
            second.card.memoryState,
        )

        // Good on the last step: graduates with the 1-day graduating minimum.
        val third = s.review(second.card, Rating.GOOD, second.card.dueAtMs)
        assertEquals(FsrsState.REVIEW, third.state)
        assertEquals(0, third.card.learningStep)
        assertEquals(1.0, third.intervalDays, 1e-12)
        assertEquals(second.card.dueAtMs + day, third.dueAtMs)
        assertTrue(third.retrievabilityBefore!! > 0.9)
        // The post-review model interval is still below one day (0.1778 d); graduation used the 1-day floor.
        assertClose(0.17784328318679832, s.engine.nextInterval(third.card.memoryState, DesiredRetention.DEFAULT), 1e-6)
        assertTrue(s.engine.nextInterval(third.card.memoryState, DesiredRetention.DEFAULT) < 1.0)
        assertEquals(0, third.card.lapses)
        assertEquals(3, third.card.reps)

        // Next Good at due: Hard's model interval is 0.643 d -> graduated to 1.0 d by the floor,
        // Good's model interval is 1.839 d, and monotonic day intervals push Good to Hard + 1 = 2.0 d.
        val fourth = s.review(third.card, Rating.GOOD, third.card.dueAtMs)
        assertEquals(FsrsState.REVIEW, fourth.state)
        assertEquals(2.0, fourth.intervalDays, 1e-12)
        assertEquals(third.card.dueAtMs + 2 * day, fourth.dueAtMs)
        assertClose(1.8394341540959183, s.engine.nextInterval(fourth.card.memoryState, DesiredRetention.DEFAULT), 1e-4)
        // Review log captures the full pre/post state.
        val log = fourth.reviewLog!!
        assertEquals(FsrsState.REVIEW, log.stateBefore)
        assertEquals(FsrsState.REVIEW, log.stateAfter)
        assertEquals(third.card.stability, log.stabilityBefore, 0.0)
        assertEquals(fourth.card.stability, log.stabilityAfter, 0.0)
        assertEquals(third.card.difficulty, log.difficultyBefore, 0.0)
        assertEquals(fourth.card.difficulty, log.difficultyAfter, 0.0)
        assertClose(0.8335665579016899, log.retrievabilityBefore!!, 1e-6)
        assertEquals(fourth.card.dueAtMs, log.dueAtMs)
    }

    @Test
    fun againOnLearningDoesNotIncrementLapses() {
        val s = scheduler()
        var card = s.newCard(newCardId)
        card = s.review(card, Rating.AGAIN, t0).card
        assertEquals(FsrsState.LEARNING, card.state)
        assertEquals(0, card.lapses)
        val again = s.review(card, Rating.AGAIN, card.dueAtMs)
        assertEquals(FsrsState.LEARNING, again.state)
        assertEquals(Rating.AGAIN, again.card.lastRating)
        assertEquals(1.0 / 1440.0, again.intervalDays, 1e-15)
        assertEquals(card.dueAtMs + 60_000L, again.dueAtMs)
        assertEquals(0, again.card.lapses)
        assertEquals(2, again.card.reps)
        assertEquals(0, again.card.learningStep)
        assertFalse(again.reviewLog!!.isLapse) // only REVIEW -> AGAIN counts as a lapse
    }

    @Test
    fun allowModelOverrideFalseUsesExplicitStepsOnly() {
        val s = scheduler(FsrsSchedulerConfig(allowModelOverride = false))
        val base = s.newCard(newCardId)
        val preview = s.preview(base, t0)

        val again = preview.getValue(Rating.AGAIN)
        assertEquals(FsrsState.LEARNING, again.state)
        assertEquals(1.0 / 1440.0, again.intervalDays, 1e-15)
        assertEquals(60_000L, again.dueAtMs - t0)

        val hard = preview.getValue(Rating.HARD)
        assertEquals(FsrsState.LEARNING, hard.state)
        assertEquals(5.5 / 1440.0, hard.intervalDays, 1e-15) // midpoint of 1m and 10m
        assertEquals(330_000L, hard.dueAtMs - t0)
        assertEquals(0, hard.card.learningStep)

        val good = preview.getValue(Rating.GOOD)
        assertEquals(FsrsState.LEARNING, good.state)
        assertEquals(10.0 / 1440.0, good.intervalDays, 1e-15)
        assertEquals(600_000L, good.dueAtMs - t0)
        assertEquals(1, good.card.learningStep)

        // Easy has no learning step, so it still graduates with the model interval.
        val easy = preview.getValue(Rating.EASY)
        assertEquals(FsrsState.REVIEW, easy.state)
        assertRelative(53.86951316227517, easy.intervalDays, 1e-9)
        assertEquals(4_654_325_937L, easy.dueAtMs - t0)
        // Good at the last step graduates with max(model, graduatingInterval) even when override is off.
        val afterAgain = s.review(base, Rating.AGAIN, t0).card
        val afterGood = s.review(afterAgain, Rating.GOOD, afterAgain.dueAtMs)
        assertEquals(FsrsState.LEARNING, afterGood.state)
        val afterGoodAgain = s.review(afterGood.card, Rating.GOOD, afterGood.dueAtMs)
        assertEquals(FsrsState.REVIEW, afterGoodAgain.state)
        assertEquals(1.0, afterGoodAgain.intervalDays, 1e-12)

        // Custom steps: single 2m step -> Hard is 1.5 * 2m = 3m; Good has no step so uses max(model, 1d).
        val custom = scheduler(
            FsrsSchedulerConfig(
                learningSteps = listOf(LearningStep.parse("2m")),
                allowModelOverride = false,
            ),
        )
        val customPreview = custom.preview(base, t0)
        assertEquals(2.0 / 1440.0, customPreview.getValue(Rating.AGAIN).intervalDays, 1e-15)
        assertEquals(3.0 / 1440.0, customPreview.getValue(Rating.HARD).intervalDays, 1e-15)
        assertEquals(FsrsState.LEARNING, customPreview.getValue(Rating.HARD).state)
        assertRelative(4.777721809269843, customPreview.getValue(Rating.GOOD).intervalDays, 1e-9)
        assertEquals(FsrsState.REVIEW, customPreview.getValue(Rating.GOOD).state)
        assertEquals(0, customPreview.getValue(Rating.GOOD).card.learningStep)
    }

    @Test
    fun repeatedGoodReviewsProduceStrictlyIncreasingIntervals() {
        val s = scheduler()
        var card = s.newCard(newCardId)
        val expectedIntervals = listOf(
            4.777721809269843,
            26.167346521364625,
            92.43714562449328,
            292.9969551354635,
            885.2541227117944,
        )
        val expectedStability = listOf(3.9221, 10.93837435, 30.59258613, 85.80116383, 241.30608693)
        val expectedDifficulty = listOf(3.53072398, 3.49771674, 3.46503957, 3.43268918, 3.40066229)
        var previous = 0.0
        var now = t0
        for (index in expectedIntervals.indices) {
            if (index > 0) now = card.dueAtMs
            val info = s.review(card, Rating.GOOD, now)
            assertEquals(FsrsState.REVIEW, info.state)
            assertEquals(index + 1, info.card.reps)
            assertEquals(0, info.card.lapses)
            assertEquals(0, info.card.learningStep)
            assertRelative(expectedIntervals[index], info.intervalDays, 1e-6, "interval #$index")
            assertRelative(expectedStability[index], info.card.stability, 1e-5, "stability #$index")
            assertRelative(expectedDifficulty[index], info.card.difficulty, 1e-5, "difficulty #$index")
            assertTrue("interval #$index must grow", info.intervalDays > previous)
            if (index > 0) {
                assertTrue("Good intervals should at least double early on", info.intervalDays > previous * 2.0)
                assertClose(0.9, info.retrievabilityBefore!!, 1e-4, "R at due #$index")
            }
            assertEquals(now + FsrsTime.daysToMs(info.intervalDays), info.dueAtMs)
            previous = info.intervalDays
            card = info.card
        }
    }

    @Test
    fun previewIntervalsAreOrderedForNewReviewAndRelearningCards() {
        val s = scheduler()
        val newPreview = s.preview(s.newCard(newCardId), t0)
        assertTrue(newPreview.getValue(Rating.AGAIN).intervalDays < newPreview.getValue(Rating.HARD).intervalDays)
        assertTrue(newPreview.getValue(Rating.HARD).intervalDays < newPreview.getValue(Rating.GOOD).intervalDays)
        assertTrue(newPreview.getValue(Rating.GOOD).intervalDays < newPreview.getValue(Rating.EASY).intervalDays)

        // After Easy (~53.9 d), preview at due: Again relearning step (~85.9 min model),
        // Hard 64.37 d, Good 233.22 d, Easy is bumped from its model 233.46 d to Good + 1 = 234.22 d.
        val easyCard = s.review(s.newCard(newCardId), Rating.EASY, t0).card
        val atDue = s.preview(easyCard, easyCard.dueAtMs)
        assertEquals(FsrsState.RELEARNING, atDue.getValue(Rating.AGAIN).state)
        assertEquals(FsrsState.REVIEW, atDue.getValue(Rating.HARD).state)
        assertEquals(FsrsState.REVIEW, atDue.getValue(Rating.GOOD).state)
        assertEquals(FsrsState.REVIEW, atDue.getValue(Rating.EASY).state)
        assertRelative(0.05963359691329396, atDue.getValue(Rating.AGAIN).intervalDays, 1e-6)
        assertRelative(64.37175998617958, atDue.getValue(Rating.HARD).intervalDays, 1e-6)
        assertRelative(233.22422107467153, atDue.getValue(Rating.GOOD).intervalDays, 1e-6)
        assertRelative(234.22422107467153, atDue.getValue(Rating.EASY).intervalDays, 1e-6)
        assertTrue(atDue.getValue(Rating.AGAIN).intervalDays < atDue.getValue(Rating.HARD).intervalDays)
        assertTrue(atDue.getValue(Rating.HARD).intervalDays < atDue.getValue(Rating.GOOD).intervalDays)
        assertTrue(atDue.getValue(Rating.GOOD).intervalDays < atDue.getValue(Rating.EASY).intervalDays)

        // After Good (~4.78 d), preview at due.
        val goodCard = s.review(s.newCard(newCardId), Rating.GOOD, t0).card
        val goodPreview = s.preview(goodCard, goodCard.dueAtMs)
        // A lapse uses the 10-minute relearning step because the model's Again interval (~1.85 min) is shorter.
        assertRelative(10.0 / 1440.0, goodPreview.getValue(Rating.AGAIN).intervalDays, 1e-9)
        assertRelative(8.231375844208939, goodPreview.getValue(Rating.HARD).intervalDays, 1e-6)
        assertRelative(26.167346521364625, goodPreview.getValue(Rating.GOOD).intervalDays, 1e-6)
        assertRelative(52.82974980324238, goodPreview.getValue(Rating.EASY).intervalDays, 1e-6)
        assertEquals(FsrsState.RELEARNING, goodPreview.getValue(Rating.AGAIN).state)
        assertEquals(0.001286391265164402, s.engine.nextInterval(goodPreview.getValue(Rating.AGAIN).card.memoryState, DesiredRetention.DEFAULT), 1e-9)
    }

    @Test
    fun failingReviewCardResetsToRelearningAndCountsLapse() {
        val s = scheduler()
        val easy = s.review(s.newCard(newCardId), Rating.EASY, t0)
        assertEquals(FsrsState.REVIEW, easy.state)
        val reviewDue = easy.card.dueAtMs

        val again = s.review(easy.card, Rating.AGAIN, reviewDue)
        val log = again.reviewLog!!
        assertEquals(FsrsState.RELEARNING, again.state)
        assertEquals(FsrsState.REVIEW, log.stateBefore)
        assertTrue(log.isLapse)
        assertEquals(1, again.card.lapses)
        assertEquals(2, again.card.reps)
        assertEquals(0, again.card.learningStep)
        // The lapse model interval (~85.9 min) beats the 10-minute relearning step, so override applies.
        assertRelative(0.05963359691329396, again.intervalDays, 1e-6)
        assertEquals(reviewDue + FsrsTime.daysToMs(again.intervalDays), again.dueAtMs)
        assertEquals(2.75240661, again.card.stability, 1e-6)
        assertEquals(0.49468254, again.card.stabilityFast, 1e-6)
        assertEquals(8.280086, again.card.difficulty, 1e-6)
        assertTrue(again.card.stability < easy.card.stability)
        assertTrue(again.card.stabilityFast < easy.card.stabilityFast)
        assertTrue(again.card.difficulty > easy.card.difficulty)
        assertTrue(again.card.stabilityFast <= again.card.stability * 0.8 + 1e-9)
        assertRelative(0.9, log.retrievabilityBefore!!, 1e-4)
        assertEquals((reviewDue - easy.card.lastReviewedAtMs!!).toDouble() / day.toDouble(), log.elapsedDays, 1e-15)
        assertRelative(53.86951316227517, log.elapsedDays, 1e-9)

        // Good from relearning graduates with the model interval (> 1 day), lapses stays 1.
        val relearnGood = s.review(again.card, Rating.GOOD, again.card.dueAtMs)
        assertEquals(FsrsState.REVIEW, relearnGood.state)
        assertEquals(1, relearnGood.card.lapses)
        assertEquals(3, relearnGood.card.reps)
        assertEquals(0, relearnGood.card.learningStep)
        assertFalse(relearnGood.reviewLog!!.isLapse)
        assertRelative(1.1913663925686655, relearnGood.intervalDays, 1e-6)
        assertEquals(again.card.dueAtMs + FsrsTime.daysToMs(relearnGood.intervalDays), relearnGood.dueAtMs)
        assertEquals(4.54539364, relearnGood.card.stability, 1e-6)
        assertEquals(22.11647333, relearnGood.card.stabilityFast, 1e-6)
        assertEquals(8.19958514, relearnGood.card.difficulty, 1e-6)
        assertRelative(0.9, relearnGood.retrievabilityBefore!!, 1e-4)
    }

    @Test
    fun overriddenLapseAlwaysRelearnsEvenWhenCappedAtGraduatingInterval() {
        // A very stable review card: Again's model interval (12.36 d) exceeds the 1-day graduating cap.
        val huge = CardState(
            cardId = "big",
            state = FsrsState.REVIEW,
            stability = 500.0,
            stabilityFast = 400.0,
            difficulty = 5.0,
            dueAtMs = t0,
            lastReviewedAtMs = t0 - day,
            reps = 20,
            lapses = 0,
            scheduledDays = 1.0,
            createdAtMs = t0 - 100 * day,
        )
        val s = scheduler()
        val info = s.review(huge, Rating.AGAIN, t0)
        assertClose(12.357873608165784, s.engine.nextInterval(info.card.memoryState, DesiredRetention.DEFAULT), 1e-6)
        // max(10m step, min(12.36 d, 1 d graduating cap)) = 1 day; override is true, so it must still relearn.
        assertEquals(1.0, info.intervalDays, 1e-12)
        assertEquals(FsrsState.RELEARNING, info.state)
        assertEquals(t0 + day, info.dueAtMs)
        assertEquals(1, info.card.lapses)
        assertEquals(21, info.card.reps)
        assertEquals(0, info.card.learningStep)
        assertClose(28.608353, info.card.stability, 1e-6)
        assertClose(0.659899, info.card.stabilityFast, 1e-6)
        assertClose(9.396451, info.card.difficulty, 1e-6)
        assertTrue(info.card.stabilityFast <= info.card.stability * 0.8 + 1e-9)

        // With override disabled, the explicit 10-minute relearning step wins.
        val noOverride = scheduler(FsrsSchedulerConfig(allowModelOverride = false))
        val plain = noOverride.review(huge, Rating.AGAIN, t0)
        assertEquals(10.0 / 1440.0, plain.intervalDays, 1e-15)
        assertEquals(FsrsState.RELEARNING, plain.state)
        assertEquals(t0 + 10 * minute, plain.dueAtMs)
        assertEquals(1, plain.card.lapses)
    }

    @Test
    fun exactlyDueAndOverdueReviewsUseActualElapsedTime() {
        val s = scheduler()
        val first = s.review(s.newCard(newCardId), Rating.GOOD, t0)
        val card = first.card
        val due = card.dueAtMs

        // Boundary: due exactly at dueAtMs; not due 1 ms earlier; overdue afterwards.
        assertFalse(s.isDue(card, due - 1))
        assertTrue(s.isDue(card, due))
        assertTrue(s.isDue(card, due + 1))
        assertTrue(s.isDue(card, due + 10 * day))
        assertClose(1.0 / day, s.daysUntilDue(card, due - 1), 1e-15)
        assertEquals(0.0, s.daysUntilDue(card, due), 0.0)
        assertClose(-1.0, s.daysUntilDue(card, due + day), 1e-15)

        // Exactly due: R_before ~ 0.9, elapsedDays ~ 4.77772.
        val atDue = s.review(card, Rating.GOOD, due)
        assertRelative(0.9, atDue.reviewLog!!.retrievabilityBefore!!, 1e-5)
        assertRelative(4.777721805555555, atDue.reviewLog!!.elapsedDays, 1e-12)
        assertRelative(26.167346521364625, atDue.intervalDays, 1e-6)
        assertRelative(10.93837435, atDue.card.stability, 1e-5)
        assertEquals(due + FsrsTime.daysToMs(atDue.intervalDays), atDue.dueAtMs)

        // One day late: elapsed 5.7777 d, R drops to ~0.893, next interval grows to ~27.77 d.
        val oneDayLate = s.review(card, Rating.GOOD, due + day)
        assertRelative(5.777721805555555, oneDayLate.reviewLog!!.elapsedDays, 1e-12)
        assertClose(0.8930260675280691, oneDayLate.reviewLog!!.retrievabilityBefore!!, 1e-6)
        assertRelative(27.766712232539202, oneDayLate.intervalDays, 1e-6)
        assertRelative(11.4648238, oneDayLate.card.stability, 1e-5)
        assertTrue(oneDayLate.intervalDays > atDue.intervalDays)
        assertEquals(due + day + FsrsTime.daysToMs(oneDayLate.intervalDays), oneDayLate.dueAtMs)

        // Ten days late: elapsed 14.7777 d, R drops to ~0.851, next interval ~37.97 d.
        val tenDaysLate = s.review(card, Rating.GOOD, due + 10 * day)
        assertRelative(14.777721805555556, tenDaysLate.reviewLog!!.elapsedDays, 1e-12)
        assertClose(0.8508188037449351, tenDaysLate.reviewLog!!.retrievabilityBefore!!, 1e-6)
        assertRelative(37.97183227825469, tenDaysLate.intervalDays, 1e-6)
        assertRelative(14.76161644, tenDaysLate.card.stability, 1e-5)
        assertTrue(tenDaysLate.intervalDays > oneDayLate.intervalDays)
        assertEquals(due + 10 * day + FsrsTime.daysToMs(tenDaysLate.intervalDays), tenDaysLate.dueAtMs)

        // Overdue reviews have lower recall at review time and larger elapsed days.
        assertTrue(
            tenDaysLate.reviewLog!!.retrievabilityBefore!! <
                oneDayLate.reviewLog!!.retrievabilityBefore!!,
        )
        assertTrue(
            oneDayLate.reviewLog!!.retrievabilityBefore!! <
                atDue.reviewLog!!.retrievabilityBefore!!,
        )

        // Reviewing 1 ms early is allowed (early review) and uses the fractional elapsed time.
        val slightlyEarly = s.review(card, Rating.GOOD, due - 1)
        assertRelative((due - 1 - card.lastReviewedAtMs!!).toDouble() / day, slightlyEarly.reviewLog!!.elapsedDays, 1e-15)
        assertRelative(0.9, slightlyEarly.reviewLog!!.retrievabilityBefore!!, 1e-5)
    }

    @Test
    fun sameDayReviewsUseFractionalElapsedDaysInsteadOfFlooredDays() {
        val s = scheduler()
        val first = s.review(s.newCard(newCardId), Rating.GOOD, t0)
        val card = first.card

        // Immediate same-day review at the same millisecond: elapsed 0, still updates memory.
        val immediate = s.review(card, Rating.GOOD, t0)
        assertEquals(0.0, immediate.reviewLog!!.elapsedDays, 0.0)
        assertEquals(FsrsState.REVIEW, immediate.state)
        assertRelative(4.840794430319076, immediate.intervalDays, 1e-6)
        assertEquals(3.92275425, immediate.card.stability, 1e-7)
        assertEquals(3.13768, immediate.card.stabilityFast, 1e-7)
        assertEquals(3.49771674, immediate.card.difficulty, 1e-7)
        assertEquals(t0 + FsrsTime.daysToMs(immediate.intervalDays), immediate.dueAtMs)
        assertTrue(immediate.intervalDays > first.intervalDays)

        // Same-day review two minutes later: elapsed = 2/1440 days, not 0 or 1 day.
        val twoMinutesLater = t0 + 2 * minute
        val second = s.review(card, Rating.GOOD, twoMinutesLater)
        val log = second.reviewLog!!
        assertRelative(2.0 / 1440.0, log.elapsedDays, 1e-15)
        assertRelative(7.760085947600137, second.intervalDays, 1e-6)
        assertEquals(4.93056754, second.card.stability, 1e-7)
        assertEquals(14.81730996, second.card.stabilityFast, 1e-7)
        assertEquals(3.49771674, second.card.difficulty, 1e-7)
        assertEquals(twoMinutesLater + FsrsTime.daysToMs(second.intervalDays), second.dueAtMs)
        assertTrue(second.dueAtMs > twoMinutesLater)
        assertEquals(
            s.engine.nextState(card.memoryState, 2.0 / 1440.0, Rating.GOOD),
            second.card.memoryState,
        )
        // Same elapsed days fed directly into the engine produce the same memory state.
        val oneHourLater = s.review(card, Rating.GOOD, t0 + 60 * minute)
        assertRelative(60.0 / 1440.0, oneHourLater.reviewLog!!.elapsedDays, 1e-15)
        assertRelative(12.527369708384155, oneHourLater.intervalDays, 1e-6)
        assertEquals(6.46084171, oneHourLater.card.stability, 1e-7)
        assertEquals(62.61717813, oneHourLater.card.stabilityFast, 1e-7)

        // Distinct elapsed times yield distinct results; flooring to whole days would collapse them.
        assertNotEquals(second.card.memoryState, immediate.card.memoryState)
        assertNotEquals(second.card.memoryState, oneHourLater.card.memoryState)
        val afterOneDay = s.review(card, Rating.GOOD, t0 + day)
        assertNotEquals(second.intervalDays, afterOneDay.intervalDays)
    }

    @Test
    fun dayMathIsTimezoneFreeAndUsesFixedMillisecondDays() {
        assertEquals(86_400_000L, day)
        assertEquals(1.0, FsrsTime.msToDays(day), 0.0)
        assertEquals(43_200_000L, FsrsTime.daysToMs(0.5))
        assertEquals(600_000L, FsrsTime.daysToMs(10.0 / 1440.0))
        assertEquals(t0 + 216_000_000L, FsrsTime.dueAtMs(t0, 2.5))
        assertEquals(-900_000.0 / 86_400_000.0, FsrsTime.msToDays(-900_000L), 0.0)

        // The same epoch instants produce identical schedules under different default timezones.
        val original = TimeZone.getDefault()
        val card = scheduler().review(scheduler().newCard(newCardId), Rating.GOOD, t0).card
        val results = ArrayList<SchedulingInfo>()
        try {
            for (zoneId in listOf("America/New_York", "Asia/Tokyo", "UTC", "Australia/Lord_Howe")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zoneId))
                results.add(scheduler().review(card, Rating.GOOD, card.dueAtMs + 3 * 3_600_000L + 17))
            }
        } finally {
            TimeZone.setDefault(original)
        }
        assertTrue(results.all { it == results[0] })
        // Elapsed days equal raw millisecond difference divided by 86,400,000.
        val reviewAt = card.dueAtMs + 3 * 3_600_000L + 17
        assertEquals((reviewAt - card.lastReviewedAtMs!!).toDouble() / day.toDouble(), results[0].reviewLog!!.elapsedDays, 0.0)

        // Across a US daylight-saving jump, a 23-hour wall-clock gap is 23/24 of a fixed day, not 1.0.
        val beforeDst = Instant.parse("2026-03-08T07:00:00Z").toEpochMilli() // 02:00 EST
        val afterDst = Instant.parse("2026-03-09T06:00:00Z").toEpochMilli() // 02:00 EDT
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            val dstCard = card.copy(
                dueAtMs = beforeDst,
                lastReviewedAtMs = beforeDst,
                scheduledDays = 23.0 / 24.0,
            )
            val info = scheduler().review(dstCard, Rating.GOOD, afterDst)
            assertRelative(23.0 / 24.0, info.reviewLog!!.elapsedDays, 1e-15)
            assertTrue(info.reviewLog!!.elapsedDays < 1.0)
            assertEquals(afterDst + FsrsTime.daysToMs(info.intervalDays), info.dueAtMs)
            // One fixed day later is exactly 86,400,000 ms, independent of local wall-clock time.
            assertEquals(24L * 3_600_000L, day)
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun clockInjectionAndExplicitNowOverride() {
        val clock = MutableFsrsClock(t0)
        val s = scheduler(clock = clock)
        val created = s.newCard(newCardId)
        assertEquals(t0, created.createdAtMs)
        assertEquals(t0, created.dueAtMs)

        val first = s.review(created, Rating.GOOD) // uses injected clock
        assertEquals(t0, first.reviewLog!!.reviewedAtMs)
        assertEquals(t0, first.card.lastReviewedAtMs)

        clock.advanceByDays(7.5)
        assertEquals(t0 + (7.5 * day).toLong(), clock.nowMs())
        val second = s.review(first.card, Rating.GOOD) // default nowMs = clock
        assertEquals(clock.nowMs(), second.reviewLog!!.reviewedAtMs)
        assertRelative(7.5, second.reviewLog!!.elapsedDays, 1e-12)

        // Explicit nowMs overrides the clock and equals a dedicated fixed-clock scheduler.
        val explicitTime = t0 + 12 * day
        val viaExplicit = s.review(first.card, Rating.GOOD, explicitTime)
        val viaFixed = scheduler(clock = FsrsClock.fixed(explicitTime)).review(first.card, Rating.GOOD)
        assertEquals(viaFixed, viaExplicit)
        assertEquals(explicitTime, viaExplicit.reviewLog!!.reviewedAtMs)

        clock.setTo(explicitTime + 1)
        assertEquals(explicitTime + 1, s.nowMs())
        assertEquals(explicitTime + 1, s.newCard("clocked").createdAtMs)
        assertTrue(FsrsClock.System.nowMs() > 1_600_000_000_000L)
        assertTrue(FsrsClock.fixed(123L).nowMs() == 123L)
    }

    @Test
    fun maximumIntervalClampsScheduledDaysAndPreviews() {
        val s = scheduler(FsrsSchedulerConfig(maximumIntervalDays = 2.0))
        val base = s.newCard(newCardId)
        val preview = s.preview(base, t0)
        for (rating in Rating.entries) {
            assertTrue("${rating} preview must be capped", preview.getValue(rating).intervalDays <= 2.0 + 1e-12)
        }
        assertEquals(1.0 / 1440.0, preview.getValue(Rating.AGAIN).intervalDays, 1e-15)
        // Hard's model interval (0.597 d) is already below the 2-day cap and stays below graduation.
        assertRelative(0.5974611740746611, preview.getValue(Rating.HARD).intervalDays, 1e-9)
        assertEquals(FsrsState.LEARNING, preview.getValue(Rating.HARD).state)
        // Good (4.78 d) and Easy (53.87 d) are capped to 2 days and graduate to REVIEW.
        assertEquals(2.0, preview.getValue(Rating.GOOD).intervalDays, 1e-12)
        assertEquals(2.0, preview.getValue(Rating.EASY).intervalDays, 1e-12)
        assertEquals(FsrsState.REVIEW, preview.getValue(Rating.GOOD).state)
        val easy = s.review(base, Rating.EASY, t0)
        assertEquals(2.0, easy.intervalDays, 1e-12)
        assertEquals(t0 + 2 * day, easy.dueAtMs)
        assertRelative(53.86951316227517, s.engine.nextInterval(easy.card.memoryState, DesiredRetention.DEFAULT), 1e-6)
    }

    @Test
    fun highDesiredRetentionShortensIntervals() {
        val normal = scheduler()
        val strict = scheduler(FsrsSchedulerConfig(desiredRetention = DesiredRetention(0.97)))
        val base = normal.newCard(newCardId)
        val normalPreview = normal.preview(base, t0)
        val strictPreview = strict.preview(base, t0)
        for (rating in Rating.entries) {
            assertTrue(
                "97% target must schedule no later than 90% for $rating",
                strictPreview.getValue(rating).intervalDays <= normalPreview.getValue(rating).intervalDays + 1e-12,
            )
        }
        // At 97%, Good on a new card is only ~16.8 minutes, below the 1-day graduation threshold,
        // so it stays in LEARNING with step 1 even though the model interval overrode the 10m step.
        val good = strictPreview.getValue(Rating.GOOD)
        assertEquals(FsrsState.LEARNING, good.state)
        assertEquals(1, good.card.learningStep)
        assertRelative(0.011679746926441971, good.intervalDays, 1e-6)
        assertTrue(good.intervalDays < normalPreview.getValue(Rating.GOOD).intervalDays)
        // Easy at 97%: 3.78 d vs 53.87 d, still graduates to REVIEW.
        val easy = strictPreview.getValue(Rating.EASY)
        assertEquals(FsrsState.REVIEW, easy.state)
        assertRelative(3.779605568605003, easy.intervalDays, 1e-6)
        assertTrue(easy.intervalDays < normalPreview.getValue(Rating.EASY).intervalDays)
        // Again/Hard keep their explicit steps when the model interval is shorter than the step.
        assertEquals(1.0 / 1440.0, strictPreview.getValue(Rating.AGAIN).intervalDays, 1e-15)
        assertEquals(5.5 / 1440.0, strictPreview.getValue(Rating.HARD).intervalDays, 1e-15)
        assertEquals(FsrsState.LEARNING, strictPreview.getValue(Rating.HARD).state)

        // DesiredRetention validation.
        for (bad in listOf(0.0, 1.0, -0.5, 1.5, Double.NaN, Double.POSITIVE_INFINITY)) {
            try {
                DesiredRetention(bad)
                fail("Expected DesiredRetention($bad) to fail")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
        for (badPercent in listOf(0.0, 100.0, -1.0, 101.0, Double.NaN)) {
            try {
                DesiredRetention.ofPercent(badPercent)
                fail("Expected ofPercent($badPercent) to fail")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
        assertEquals(0.95, DesiredRetention.ofPercent(95.0).value, 1e-15)
    }

    @Test
    fun customParametersInSchedulerConfigAffectScheduling() {
        val customWeights = Parameters.DEFAULT_WEIGHTS.toMutableList()
        customWeights[2] = 5.0 // Good initial stability raised from 3.9221 to 5.0
        val customConfig = FsrsSchedulerConfig(parameters = Parameters.of(customWeights))
        val custom = scheduler(customConfig)
        val base = custom.newCard(newCardId)
        val info = custom.review(base, Rating.GOOD, t0)
        assertEquals(5.0, info.card.stability, 0.0)
        assertEquals(4.0, info.card.stabilityFast, 0.0)
        assertRelative(7.221945250648232, info.intervalDays, 1e-6)
        assertEquals(FsrsState.REVIEW, info.state)
        assertTrue(info.intervalDays > scheduler().review(base, Rating.GOOD, t0).intervalDays)
        // Preview uses the same custom parameters.
        assertEquals(info.card, custom.preview(base, t0).getValue(Rating.GOOD).card)
    }

    @Test
    fun previewEqualsReviewForAllStatesRatingsAndFuzzModes() {
        for (fuzz in listOf(false, true)) {
            val s = scheduler(FsrsSchedulerConfig(enableFuzz = fuzz))
            val base = s.newCard(newCardId)
            val newCard = base
            val learning = s.review(base, Rating.AGAIN, t0).card
            val review = s.review(base, Rating.GOOD, t0).card
            val relearning = s.review(review, Rating.AGAIN, review.dueAtMs).card
            val cards = listOf(newCard to t0, learning to learning.dueAtMs, review to review.dueAtMs, relearning to relearning.dueAtMs)
            for ((card, now) in cards) {
                val original = card.copy()
                val preview = s.preview(card, now)
                assertEquals(4, preview.size)
                assertEquals(listOf(Rating.AGAIN, Rating.HARD, Rating.GOOD, Rating.EASY), preview.keys.toList())
                for (rating in Rating.entries) {
                    val p = preview.getValue(rating)
                    assertTrue(p.isPreview)
                    assertNull(p.reviewLog)
                    val actual = s.review(card, rating, now)
                    assertEquals("card mismatch state=${card.state} rating=$rating fuzz=$fuzz", p.card, actual.card)
                    assertEquals(p.dueAtMs, actual.dueAtMs)
                    assertEquals(p.fuzzed, actual.fuzzed)
                    assertEquals(actual.card, s.reviewAll(card, now).getValue(rating).card)
                }
                assertEquals("preview/review must not mutate input", original, card)
            }
        }
    }

    @Test
    fun fuzzIsDeterministicOrderedAndBoundedInScheduling() {
        val plain = scheduler()
        val fuzzed = scheduler(FsrsSchedulerConfig(enableFuzz = true))
        val base = fuzzed.newCard(newCardId)

        // New card: Again/Hard below 2.5 days stay fractional; Good fuzzes 4.78 d -> 6 d; Easy 53.87 d -> 59 d.
        val preview = fuzzed.preview(base, t0)
        assertEquals(1.0 / 1440.0, preview.getValue(Rating.AGAIN).intervalDays, 1e-15)
        assertFalse(preview.getValue(Rating.AGAIN).fuzzed)
        assertRelative(0.5974611740746611, preview.getValue(Rating.HARD).intervalDays, 1e-9)
        assertFalse(preview.getValue(Rating.HARD).fuzzed)
        assertEquals(6.0, preview.getValue(Rating.GOOD).intervalDays, 0.0)
        assertTrue(preview.getValue(Rating.GOOD).fuzzed)
        assertEquals(59.0, preview.getValue(Rating.EASY).intervalDays, 0.0)
        assertTrue(preview.getValue(Rating.EASY).fuzzed)
        assertEquals(59.0, fuzzed.review(base, Rating.EASY, t0).intervalDays, 0.0)
        assertEquals(t0 + 59 * day, fuzzed.review(base, Rating.EASY, t0).dueAtMs)

        // Fuzz applies the same seed to preview and review, and the result is repeatable across scheduler instances.
        val easy = fuzzed.review(base, Rating.EASY, t0).card
        val nextPreview = fuzzed.preview(easy, easy.dueAtMs)
        for (rating in Rating.entries) {
            val again = scheduler(FsrsSchedulerConfig(enableFuzz = true)).review(easy, rating, easy.dueAtMs)
            assertEquals(nextPreview.getValue(rating).card, again.card)
            assertEquals(nextPreview.getValue(rating).dueAtMs, again.dueAtMs)
        }
        // After Easy (59 d fuzzed), preview at due remains monotonic and integer-day where fuzzed.
        assertTrue(nextPreview.getValue(Rating.AGAIN).intervalDays < nextPreview.getValue(Rating.HARD).intervalDays)
        assertTrue(nextPreview.getValue(Rating.HARD).intervalDays < nextPreview.getValue(Rating.GOOD).intervalDays)
        assertTrue(nextPreview.getValue(Rating.GOOD).intervalDays <= nextPreview.getValue(Rating.EASY).intervalDays)
        val goodAfterEasy = fuzzed.review(easy, Rating.GOOD, easy.dueAtMs)
        assertEquals(254.0, goodAfterEasy.intervalDays, 0.0) // policy 241.58 d fuzzed for seed "ja|猫2"
        assertTrue(goodAfterEasy.fuzzed)
        assertEquals(easy.dueAtMs + 254 * day, goodAfterEasy.dueAtMs)
        // Fuzzed review differs from the unfuzzed result, but is within the model's fuzz bounds.
        val plainGood = plain.review(easy.copy(cardId = newCardId), Rating.GOOD, easy.dueAtMs)
        assertNotEquals(plainGood.intervalDays, goodAfterEasy.intervalDays)
        val bounds = FsrsFuzz.fuzzRange(241.5769357904212, 59.0)
        assertTrue(goodAfterEasy.intervalDays >= bounds.minInterval && goodAfterEasy.intervalDays <= bounds.maxInterval)

        // A different card id gets a different deterministic draw.
        val otherCard = easy.copy(cardId = "ja|犬")
        val other = fuzzed.review(otherCard, Rating.GOOD, easy.dueAtMs)
        assertNotEquals(goodAfterEasy.intervalDays, other.intervalDays)
        assertEquals(other.intervalDays, fuzzed.review(otherCard, Rating.GOOD, easy.dueAtMs).intervalDays, 0.0)
    }

    @Test
    fun emptyLearningStepsUsePureModelScheduling() {
        val s = scheduler(
            FsrsSchedulerConfig(learningSteps = emptyList(), relearningSteps = emptyList()),
        )
        val base = s.newCard(newCardId)
        val preview = s.preview(base, t0)
        // Again: pure model interval ~3.31 s, still LEARNING because it is below 1 day.
        assertEquals(FsrsState.LEARNING, preview.getValue(Rating.AGAIN).state)
        assertRelative(3.827564746804539e-5, preview.getValue(Rating.AGAIN).intervalDays, 1e-6)
        assertEquals(t0 + 3307L, preview.getValue(Rating.AGAIN).dueAtMs)
        // Hard: 0.597 d, below graduation -> LEARNING.
        assertEquals(FsrsState.LEARNING, preview.getValue(Rating.HARD).state)
        assertRelative(0.5974611740746611, preview.getValue(Rating.HARD).intervalDays, 1e-9)
        // Good and Easy graduate straight to REVIEW.
        assertEquals(FsrsState.REVIEW, preview.getValue(Rating.GOOD).state)
        assertRelative(4.777721809269843, preview.getValue(Rating.GOOD).intervalDays, 1e-9)
        assertEquals(FsrsState.REVIEW, preview.getValue(Rating.EASY).state)

        // In REVIEW with empty steps, Again applies the model interval (no 10-minute step).
        val goodCard = s.review(base, Rating.GOOD, t0).card
        val againPreview = s.preview(goodCard, goodCard.dueAtMs)
        assertRelative(0.001286391265164402, againPreview.getValue(Rating.AGAIN).intervalDays, 1e-6)
        assertEquals(FsrsState.RELEARNING, againPreview.getValue(Rating.AGAIN).state)
        assertEquals(0, againPreview.getValue(Rating.AGAIN).card.learningStep)
        // Hard directly after graduation with a <1 day model interval would stay RELEARNING;
        // with this card Hard is 8.23 d so it remains REVIEW.
        assertEquals(FsrsState.REVIEW, againPreview.getValue(Rating.HARD).state)
    }

    @Test
    fun statsCountersTrackRepsAndLapsesAcrossStates() {
        val s = scheduler()
        var card = s.newCard(newCardId)
        card = s.review(card, Rating.AGAIN, t0).card // NEW -> LEARNING
        assertEquals(1, card.reps)
        assertEquals(0, card.lapses)
        card = s.review(card, Rating.AGAIN, card.dueAtMs).card // LEARNING -> LEARNING
        assertEquals(2, card.reps)
        assertEquals(0, card.lapses)
        card = s.review(card, Rating.GOOD, card.dueAtMs).card // LEARNING -> LEARNING/L1
        assertEquals(3, card.reps)
        assertEquals(0, card.lapses)
        card = s.review(card, Rating.GOOD, card.dueAtMs).card // graduates
        assertEquals(FsrsState.REVIEW, card.state)
        assertEquals(4, card.reps)
        assertEquals(0, card.lapses)
        card = s.review(card, Rating.AGAIN, card.dueAtMs).card // REVIEW -> RELEARNING: lapse
        assertEquals(FsrsState.RELEARNING, card.state)
        assertEquals(5, card.reps)
        assertEquals(1, card.lapses)
        card = s.review(card, Rating.AGAIN, card.dueAtMs).card // RELEARNING -> RELEARNING: not a new lapse
        assertEquals(6, card.reps)
        assertEquals(1, card.lapses)
        card = s.review(card, Rating.GOOD, card.dueAtMs).card // relearn -> REVIEW
        assertEquals(7, card.reps)
        assertEquals(1, card.lapses)
        assertEquals(8, s.review(card, Rating.EASY, card.dueAtMs).card.reps)
    }

    @Test
    fun reviewAllReturnsFourCompletedOutcomesEquivalentToReview() {
        val s = scheduler(FsrsSchedulerConfig(enableFuzz = true))
        val base = s.newCard(newCardId)
        val now = t0
        val all = s.reviewAll(base, now)
        assertEquals(listOf(Rating.AGAIN, Rating.HARD, Rating.GOOD, Rating.EASY), all.keys.toList())
        for (rating in Rating.entries) {
            val info = all.getValue(rating)
            assertFalse(info.isPreview)
            assertEquals(rating, info.rating)
            assertEquals(now, info.reviewLog!!.reviewedAtMs)
            assertEquals(s.review(base, rating, now), info)
            assertTrue(info.dueAtMs > now)
            assertEquals(1, info.card.reps)
            assertEquals(0, info.card.lapses)
        }
        // Same-day reviewAll on a review card is also consistent.
        val reviewCard = all.getValue(Rating.GOOD).card
        val later = reviewCard.dueAtMs + 2 * minute
        val allLater = s.reviewAll(reviewCard, later)
        for (rating in Rating.entries) {
            assertEquals(s.review(reviewCard, rating, later), allLater.getValue(rating))
        }
    }

    @Test
    fun monotonicScheduleDayHandlesSubDayTiesDayJumpsZeroAndLapses() {
        // Sub-day tie: non-lapse grades advance by one second when they land on the same second.
        val tenMinutes = 10.0 / 1440.0
        val tie = calculateScheduleDay(listOf(tenMinutes, tenMinutes, tenMinutes, tenMinutes), 36500.0, lapseCount = 1)
        assertEquals(tenMinutes + 3.0 / 86400.0, tie, 1e-15)
        assertEquals(tenMinutes, calculateScheduleDay(listOf(tenMinutes), 36500.0, lapseCount = 1), 1e-15)
        // Lapse candidates (indices < lapseCount) may share an interval.
        val doubleLapse = calculateScheduleDay(listOf(tenMinutes, tenMinutes, tenMinutes), 36500.0, lapseCount = 2)
        assertEquals(tenMinutes + 1.0 / 86400.0, doubleLapse, 1e-15)
        // A sub-day lower candidate is raised to the lapse interval, after which a later
        // candidate above it stays at its own value; a candidate equal to it is nudged one second.
        val mixed = calculateScheduleDay(listOf(tenMinutes, 5.5 / 1440.0, 15.0 / 1440.0), 36500.0, lapseCount = 1)
        assertEquals(15.0 / 1440.0, mixed, 1e-15)
        val nudged = calculateScheduleDay(listOf(tenMinutes, 5.5 / 1440.0, tenMinutes), 36500.0, lapseCount = 1)
        assertEquals(tenMinutes + 1.0 / 86400.0, nudged, 1e-15)
        // Once a day interval appears, later ratings advance by a full day.
        assertEquals(6.0, calculateScheduleDay(listOf(tenMinutes, 0.6, 5.0, 5.2), 36500.0, lapseCount = 1), 1e-15)
        // [2.5, 5.2, 5.2]: Again 2.5 d, Hard 5.2 d, Good must advance to 6.2 d; a sub-day
        // candidate after a day interval is ignored and cannot lower the result.
        assertEquals(6.2, calculateScheduleDay(listOf(2.5, 5.2, 5.2), 36500.0, lapseCount = 1), 1e-15)
        assertEquals(5.0, calculateScheduleDay(listOf(2.0, 1.5, 5.0), 36500.0, lapseCount = 1), 1e-15)
        // Day candidates share intervals only for lapse grades.
        assertEquals(
            listOf(5.0, 5.0, 6.0, 7.0),
            (0..3).map { index ->
                calculateScheduleDay(listOf(5.0, 5.0, 5.0, 5.0).subList(0, index + 1), 36500.0, lapseCount = 2)
            },
        )
        // The maximum caps every result.
        assertEquals(2.0, calculateScheduleDay(listOf(10.0), 2.0, lapseCount = 1), 0.0)
        assertEquals(2.0, calculateScheduleDay(listOf(1.0, 5.0, 9.0), 2.0, lapseCount = 1), 0.0)
        // Zero-day intervals may remain equal.
        assertEquals(0.0, calculateScheduleDay(listOf(0.0, 0.0, 0.0, 0.0), 36500.0, lapseCount = 1), 0.0)
        try {
            calculateScheduleDay(emptyList(), 36500.0)
            fail("Expected empty candidate list to be rejected")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun invalidSchedulerConfigurationAndCardsAreRejected() {
        val invalidConfigs = listOf<() -> FsrsSchedulerConfig>(
            { FsrsSchedulerConfig(graduatingIntervalDays = 0.0) },
            { FsrsSchedulerConfig(graduatingIntervalDays = -1.0) },
            { FsrsSchedulerConfig(graduatingIntervalDays = Double.NaN) },
            { FsrsSchedulerConfig(maximumIntervalDays = 0.0) },
            { FsrsSchedulerConfig(maximumIntervalDays = Double.POSITIVE_INFINITY) },
        )
        for (block in invalidConfigs) {
            try {
                block()
                fail("Expected invalid scheduler config to be rejected")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
        val s = scheduler()
        for (badId in listOf("", "   ")) {
            try {
                s.newCard(badId)
                fail("Expected blank card id to be rejected")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
        // A card whose memory state is below the solver bounds cannot be constructed.
        try {
            CardState("bad", stability = 1e-9, stabilityFast = 1e-9, difficulty = 5.0)
            fail("Expected out-of-range memory state to be rejected")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
    }
}
