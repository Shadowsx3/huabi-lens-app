@file:Suppress("UNNECESSARY_NOT_NULL_ASSERTION")

package com.huabi.lens.fsrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

/**
 * FSRS-7 core math tests.
 *
 * Reference vectors come from:
 *  - ts-fsrs `packages/fsrs/src/models/fsrs-7/algorithm.spec.ts`
 *    ("matches FSRS-7 memory-state progression from fsrs-rs and benchmark",
 *    states rounded to 4 decimals; commented as fsrs-rs c9562d6 / srs-benchmark b4b0254)
 *  - ts-fsrs `packages/fsrs/src/scheduler/default-scheduler.fsrs7.spec.ts`
 *    (`referenceHistories`, float32 full-precision states, agreement tolerance
 *     `max(1e-7, expected * 1e-4)`)
 *  - fsrs-rs `src/model_v7.rs`, `src/inference_v7.rs` (mentions in tests)
 */
class Fsrs7Test {

    private val fsrs = Fsrs7()
    private val w = Parameters.DEFAULT_WEIGHTS

    private fun assertClose(expected: Double, actual: Double, tolerance: Double = 1e-9, message: String = "") {
        assertTrue(
            "$message expected $expected but was $actual (tolerance $tolerance)",
            abs(expected - actual) <= tolerance,
        )
    }

    private fun assertRelative(expected: Double, actual: Double, tolerance: Double = 0.0002, message: String = "") {
        val allowed = max(1e-5, abs(expected) * tolerance)
        assertTrue(
            "$message expected $expected but was $actual (allowed $allowed)",
            abs(expected - actual) <= allowed,
        )
    }

    private data class HistoryEntry(val deltaT: Double, val rating: Int)

    private data class ReferenceHistory(
        val history: List<HistoryEntry>,
        val states: List<Triple<Double, Double, Double>>, // stability, stabilityFast, difficulty
    )

    // ts-fsrs default-scheduler.fsrs7.spec.ts referenceHistories (float32 values).
    private val referenceHistories = listOf(
        ReferenceHistory(
            history = listOf(
                HistoryEntry(0.0, 1), HistoryEntry(0.0, 3), HistoryEntry(1.0, 3),
                HistoryEntry(3.0, 3), HistoryEntry(8.0, 3), HistoryEntry(21.0, 3),
            ),
            states = listOf(
                Triple(0.1104, 0.08832, 6.1686),
                Triple(0.11041191, 0.08832, 6.109214),
                Triple(0.91686124, 44.444206, 6.0504217),
                Triple(3.5337858, 193.5973, 5.9922175),
                Triple(10.186002, 407.62646, 5.934595),
                Triple(25.985723, 700.5589, 5.877549),
            ),
        ),
        ReferenceHistory(
            history = listOf(
                HistoryEntry(0.0, 1), HistoryEntry(0.99791664, 1), HistoryEntry(0.82361114, 1),
                HistoryEntry(1.0388889, 1), HistoryEntry(0.0013888889, 3), HistoryEntry(0.0020833334, 3),
                HistoryEntry(0.0020833334, 3), HistoryEntry(0.0027777778, 3),
            ),
            states = listOf(
                Triple(0.1104, 0.08832, 6.1686),
                Triple(0.06706447, 0.016565936, 8.047908),
                Triple(0.04536918, 0.0034119464, 8.764432),
                Triple(0.0329967, 0.00074974925, 9.098293),
                Triple(0.14780034, 2.8802187, 9.009611),
                Triple(0.24254547, 7.019944, 8.921815),
                Triple(0.3307042, 10.166433, 8.834897),
                Triple(0.4365655, 13.619719, 8.748848),
            ),
        ),
        ReferenceHistory(
            history = listOf(
                HistoryEntry(0.0, 4), HistoryEntry(0.001, 2), HistoryEntry(0.25, 1),
                HistoryEntry(0.0, 3), HistoryEntry(1.5, 4), HistoryEntry(2.75, 2),
                HistoryEntry(100.5, 1),
            ),
            states = listOf(
                Triple(11.7841, 9.427279, 1.0),
                Triple(12.22947, 13.9512825, 4.636193),
                Triple(2.6588404, 0.3485167, 9.259369),
                Triple(2.6589437, 0.3485167, 9.169076),
                Triple(5.028668, 25.826185, 8.743264),
                Triple(7.37282, 65.00047, 9.166955),
                Triple(2.3163264, 0.89478546, 9.615685),
            ),
        ),
    )

    @Test
    fun initialMemoryMatchesPublishedDefaultsForEachRating() {
        val expectedSlow = mapOf(Rating.AGAIN to 0.1104, Rating.HARD to 2.2395, Rating.GOOD to 3.9221, Rating.EASY to 11.7841)
        for (rating in Rating.entries) {
            val memory = fsrs.initialMemory(rating)
            val slow = expectedSlow.getValue(rating)
            assertClose(slow, memory.stability, 1e-12, "slow stability $rating")
            assertClose(slow * 0.8, memory.stabilityFast, 1e-12, "fast stability $rating")
        }
        // D0(G) = w4 - exp(w5 * (G - 1)) + 1; Easy's raw value 0.23 is clamped to 1.
        assertClose(6.1686, fsrs.initialMemory(Rating.AGAIN).difficulty, 1e-9)
        assertClose(5.2612783127317855, fsrs.initialMemory(Rating.HARD).difficulty, 1e-8)
        assertClose(3.5307239812763354, fsrs.initialMemory(Rating.GOOD).difficulty, 1e-8)
        assertClose(1.0, fsrs.initialMemory(Rating.EASY).difficulty, 1e-12)
        assertClose(0.2300001738954114, fsrs.initialDifficulty(Rating.EASY), 1e-9)
        assertClose(6.1686, fsrs.initialDifficulty(Rating.AGAIN), 1e-9)
        // Initial stability ordering is strict for the default weights.
        val memories = Rating.entries.map { fsrs.initialMemory(it) }
        for (i in 1 until memories.size) {
            assertTrue(memories[i].stability > memories[i - 1].stability)
            assertTrue(memories[i].stabilityFast > memories[i - 1].stabilityFast)
        }
    }

    @Test
    fun referenceMemoryProgressionRoundedToFourDecimals() {
        // ts-fsrs algorithm.spec.ts: Again, Good, Good, Good, Good, Good with gaps 0, 0, 1, 3, 8, 21.
        val ratings = listOf(Rating.AGAIN, Rating.GOOD, Rating.GOOD, Rating.GOOD, Rating.GOOD, Rating.GOOD)
        val gaps = listOf(0.0, 0.0, 1.0, 3.0, 8.0, 21.0)
        val expected = listOf(
            Triple(6.1686, 0.1104, 0.0883),
            Triple(6.1092, 0.1104, 0.0883),
            Triple(6.0504, 0.9169, 44.4442),
            Triple(5.9922, 3.5338, 193.5973),
            Triple(5.9346, 10.1860, 407.6265),
            Triple(5.8775, 25.9857, 700.5589),
        )
        var memory: MemoryState? = null
        for (index in ratings.indices) {
            memory = fsrs.nextState(memory, gaps[index], ratings[index])
            val state = memory!!
            assertEquals("difficulty #$index", expected[index].first, state.difficulty, 6e-4)
            assertEquals("stability #$index", expected[index].second, state.stability, 6e-4)
            assertEquals("stabilityFast #$index", expected[index].third, state.stabilityFast, 6e-4)
        }
    }

    @Test
    fun referenceHistoriesMatchTsFsrsFloat32Vectors() {
        // ts-fsrs default-scheduler.fsrs7.spec.ts asserts |actual - expected| <= max(1e-7, expected * 1e-4).
        // This Double implementation agrees with the float32 reference within 2e-4 relative.
        for ((historyIndex, reference) in referenceHistories.withIndex()) {
            var memory: MemoryState? = null
            for ((stepIndex, entry) in reference.history.withIndex()) {
                val rating = Rating.requireFromValue(entry.rating)
                memory = fsrs.nextState(memory, entry.deltaT, rating)
                val expected = reference.states[stepIndex]
                val context = "history=$historyIndex step=$stepIndex"
                assertRelative(expected.first, memory.stability, 2e-4, "$context stability")
                assertRelative(expected.second, memory.stabilityFast, 2e-4, "$context stabilityFast")
                assertRelative(expected.third, memory.difficulty, 2e-4, "$context difficulty")
            }
        }
    }

    @Test
    fun referenceSameDayHistoryUsesFractionalElapsedDays() {
        // The second reference history is same-day heavy: its fractional deltas must not be floored.
        val history = referenceHistories[1].history
        var memory: MemoryState? = null
        for (entry in history) {
            memory = fsrs.nextState(memory, entry.deltaT, Rating.requireFromValue(entry.rating))
        }
        val final = memory!!
        assertRelative(0.4365655, final.stability, 2e-4)
        assertRelative(13.619719, final.stabilityFast, 2e-4)
        assertRelative(8.748848, final.difficulty, 2e-4)
        // Using integer-floored elapsed days would give a completely different result.
        var floored: MemoryState? = null
        for (entry in history) {
            floored = fsrs.nextState(floored, kotlin.math.floor(entry.deltaT), Rating.requireFromValue(entry.rating))
        }
        assertNotEquals(final, floored)
    }

    @Test
    fun retrievabilityAtZeroIsRescaledOne() {
        for (memory in listOf(MemoryState(10.0, 8.0, 5.0), MemoryState(0.5, 0.1, 9.0), MemoryState(1000.0, 800.0, 2.0))) {
            val curve = fsrs.curve(memory, 0.0)
            assertClose(1.0, curve.fastRecall, 1e-12)
            assertClose(1.0, curve.slowRecall, 1e-12)
            assertClose(0.99999, curve.retrievability, 1e-12)
            assertTrue(curve.derivative < 0.0)
        }
    }

    @Test
    fun retrievabilityMatchesReferenceValuesAndDecaysMonotonically() {
        val memory = MemoryState(10.0, 8.0, 5.0)
        // Derived from fsrs-rs model_v7.rs formulas with default weights (double precision).
        assertClose(0.9586187160005835, fsrs.retrievability(memory, 1.0), 1e-12)
        assertClose(0.9096256493177797, fsrs.retrievability(memory, 10.0), 1e-12)
        var previous = 1.0
        for (t in listOf(0.0, 0.001, 0.01, 0.1, 0.5, 1.0, 2.0, 5.0, 10.0, 50.0, 365.0)) {
            val r = fsrs.retrievability(memory, t)
            assertTrue("R($t) must be in (0, 1), was $r", r > 0.0 && r < 1.0)
            assertTrue("R($t)=$r should be <= previous $previous", r <= previous + 1e-12)
            previous = r
        }
    }

    @Test
    fun curveMixtureAndDerivativeAreConsistent() {
        val memory = MemoryState(10.0, 8.0, 5.0)
        for (t in listOf(0.01, 1.0, 10.0)) {
            val curve = fsrs.curve(memory, t)
            // Fast trace decays first; the mixture sits between the two components.
            assertTrue("fast < slow at t=$t", curve.fastRecall < curve.slowRecall)
            assertTrue(curve.retrievability > curve.fastRecall && curve.retrievability < curve.slowRecall)
            assertTrue(curve.fastWeight > 0.0 && curve.slowWeight > 0.0)
            val blended = (curve.fastWeight * curve.fastRecall + curve.slowWeight * curve.slowRecall) /
                (curve.fastWeight + curve.slowWeight)
            assertClose(blended * (1.0 - 2e-5) + 1e-5, curve.retrievability, 1e-12)
        }
        val dt = 1e-5
        val derivativeAtOne = fsrs.curve(memory, 1.0).derivative
        val numerical = (fsrs.retrievability(memory, 1.0 + dt) - fsrs.retrievability(memory, 1.0 - dt)) / (2 * dt)
        assertClose(numerical, derivativeAtOne, 1e-6)
        assertTrue(derivativeAtOne < 0.0)
    }

    @Test
    fun difficultyModulatesSlowTraceAndWeights() {
        val easy = MemoryState(10.0, 8.0, 2.0)
        val hard = MemoryState(10.0, 8.0, 8.0)
        // Higher difficulty lowers long-term recall (faster effective time-scale and higher fast weight).
        assertTrue(fsrs.retrievability(hard, 5.0) < fsrs.retrievability(easy, 5.0))
        assertClose(0.9566601469182082, fsrs.retrievability(easy, 5.0), 1e-9)
        assertClose(0.8956511037055311, fsrs.retrievability(hard, 5.0), 1e-9)
        // Fast trace itself is difficulty-independent.
        val easyCurve = fsrs.curve(easy, 3.0)
        val hardCurve = fsrs.curve(hard, 3.0)
        assertClose(easyCurve.fastRecall, hardCurve.fastRecall, 1e-12)
        assertTrue(easyCurve.slowRecall > hardCurve.slowRecall)
        assertTrue(easyCurve.slowWeight > hardCurve.slowWeight)
    }

    @Test
    fun negativeElapsedTimeIsTreatedAsZero() {
        val memory = MemoryState(10.0, 8.0, 5.0)
        for (negative in listOf(-1e-9, -0.001, -1.0, -36500.0)) {
            val zero = fsrs.curve(memory, 0.0)
            val clamped = fsrs.curve(memory, negative)
            assertClose(zero.retrievability, clamped.retrievability, 0.0)
            assertClose(zero.derivative, clamped.derivative, 0.0)
            assertEquals(fsrs.nextState(memory, 0.0, Rating.GOOD), fsrs.nextState(memory, negative, Rating.GOOD))
        }
    }

    @Test
    fun difficultyUpdateFollowsLapseWeightingDampingAndMeanReversion() {
        val memory = MemoryState(10.0, 8.0, 5.0)
        val again = fsrs.nextState(memory, 10.0, Rating.AGAIN)
        val hard = fsrs.nextState(memory, 10.0, Rating.HARD)
        val good = fsrs.nextState(memory, 10.0, Rating.GOOD)
        val easy = fsrs.nextState(memory, 10.0, Rating.EASY)

        // Reference values from the fsrs-rs/ts-fsrs update formulas in double precision.
        assertClose(9.04004204, again.difficulty, 1e-6)
        assertClose(6.976685, hard.difficulty, 1e-6)
        assertClose(4.9523, good.difficulty, 1e-6)
        assertClose(2.927915, easy.difficulty, 1e-6)
        assertTrue(again.difficulty > hard.difficulty)
        assertTrue(hard.difficulty > good.difficulty)
        assertTrue(good.difficulty > easy.difficulty)

        // Exact arithmetic for Good at elapsed 10 (R cancels for non-lapse ratings):
        // D' = 0.01 * D0(4) + 0.99 * (D + deltaD * (10 - D) / 9)
        val d0EasyRaw = fsrs.initialDifficulty(Rating.EASY)
        assertClose(0.01 * d0EasyRaw + 0.99 * 5.0, good.difficulty, 1e-7)
        val expectedHard = 0.01 * d0EasyRaw + 0.99 * (5.0 + w[6] * 1.0 * (10.0 - 5.0) / 9.0)
        assertClose(expectedHard, hard.difficulty, 1e-7)
        val expectedEasy = 0.01 * d0EasyRaw + 0.99 * (5.0 + (-w[6]) * (10.0 - 5.0) / 9.0)
        assertClose(expectedEasy, easy.difficulty, 1e-7)
        // Again scales deltaD by (R + 0.1) where R is the mixed recall before grading.
        val r = fsrs.retrievability(memory, 10.0)
        val expectedAgain = 0.01 * d0EasyRaw + 0.99 * (5.0 + (2.0 * w[6] * (r + 0.1)) * (10.0 - 5.0) / 9.0)
        assertClose(expectedAgain, again.difficulty, 1e-7)
    }

    @Test
    fun successfulReviewsNeverDecreaseStability() {
        val memories = listOf(
            MemoryState(10.0, 8.0, 5.0),
            MemoryState(0.5, 0.4, 7.0),
            MemoryState(500.0, 400.0, 2.0),
        )
        for (memory in memories) {
            for (elapsed in listOf(0.0, 0.01, 1.0, 5.0, 10.0, 30.0, 300.0)) {
                for (rating in listOf(Rating.HARD, Rating.GOOD, Rating.EASY)) {
                    val next = fsrs.nextState(memory, elapsed, rating)
                    assertTrue(
                        "stability decreased for $memory t=$elapsed $rating: ${next.stability}",
                        next.stability + 1e-9 >= memory.stability,
                    )
                    assertTrue(
                        "fast stability decreased for $memory t=$elapsed $rating: ${next.stabilityFast}",
                        next.stabilityFast + 1e-9 >= memory.stabilityFast,
                    )
                    assertTrue(next.stability in Fsrs7.S_MIN..Fsrs7.S_MAX)
                    assertTrue(next.stabilityFast in Fsrs7.S_MIN..Fsrs7.S_MAX)
                    assertTrue(next.difficulty in Fsrs7.D_MIN..Fsrs7.D_MAX)
                }
                // At R = 0.9, Good must strictly increase both traces for these states.
                if (elapsed == 10.0) {
                    val good = fsrs.nextState(memory, 10.0, Rating.GOOD)
                    assertTrue(good.stability > memory.stability)
                    assertTrue(good.stabilityFast > memory.stabilityFast)
                }
            }
        }
        // Reference successful-review states from MemoryState(10, 8, 5) at elapsed 10.
        val hard = fsrs.nextState(MemoryState(10.0, 8.0, 5.0), 10.0, Rating.HARD)
        assertClose(18.25271431, hard.stability, 1e-6)
        assertClose(120.51947198, hard.stabilityFast, 1e-6)
        val good = fsrs.nextState(MemoryState(10.0, 8.0, 5.0), 10.0, Rating.GOOD)
        assertClose(22.89889701, good.stability, 1e-6)
        assertClose(190.60219406, good.stabilityFast, 1e-6)
        val easy = fsrs.nextState(MemoryState(10.0, 8.0, 5.0), 10.0, Rating.EASY)
        assertClose(22.89889701, easy.stability, 1e-6)
        assertClose(206.47032472, easy.stabilityFast, 1e-6)
        assertTrue(easy.stabilityFast > good.stabilityFast)
        assertTrue(good.stabilityFast > hard.stabilityFast)
        assertTrue(good.stability > hard.stability)
    }

    @Test
    fun againIsALapseThatCapsFastStabilityAndNeverIncreasesSlowStability() {
        val memory = MemoryState(10.0, 8.0, 5.0)
        for (elapsed in listOf(0.0, 0.001, 1.0, 10.0, 100.0, 1000.0)) {
            val next = fsrs.nextState(memory, elapsed, Rating.AGAIN)
            assertTrue("slow stability must not grow on Again", next.stability <= memory.stability + 1e-9)
            assertTrue("fast stability must not grow on Again", next.stabilityFast <= memory.stabilityFast + 1e-9)
            assertTrue(
                "post-lapse fast stability must be <= 80% of post-lapse slow stability",
                next.stabilityFast <= next.stability * 0.8 + 1e-9,
            )
            assertTrue(next.difficulty >= memory.difficulty - 1e-9)
        }
        val lapse = fsrs.nextState(memory, 10.0, Rating.AGAIN)
        assertClose(2.43025089, lapse.stability, 1e-6)
        assertClose(0.41938694, lapse.stabilityFast, 1e-6)
        assertClose(9.04004204, lapse.difficulty, 1e-6)
        // At t = 0 the post-lapse value is still min(S, S_fail); the fast trace is capped at 80% of it.
        val immediate = fsrs.nextState(memory, 0.0, Rating.AGAIN)
        assertClose(2.25778377, immediate.stability, 1e-6)
        assertClose(0.10059476, immediate.stabilityFast, 1e-6)
        assertTrue(immediate.stabilityFast <= immediate.stability * 0.8 + 1e-9)
    }

    @Test
    fun repeatedAgainKeepsStateWithinBounds() {
        var memory = fsrs.initialMemory(Rating.AGAIN)
        repeat(60) {
            memory = fsrs.nextState(memory, 0.0, Rating.AGAIN)
            assertTrue(memory.stability >= Fsrs7.S_MIN && memory.stability <= Fsrs7.S_MAX)
            assertTrue(memory.stabilityFast >= Fsrs7.S_MIN && memory.stabilityFast <= Fsrs7.S_MAX)
            assertTrue(memory.difficulty in Fsrs7.D_MIN..Fsrs7.D_MAX)
            // The 80% fast cap holds up to the S_MIN floor (both traces clamp at 0.0001).
            assertTrue(memory.stabilityFast <= maxOf(memory.stability * 0.8, Fsrs7.S_MIN) + 1e-9)
        }
        // Difficulty converges to the damped fixed point of repeated same-instant lapses (~9.89).
        assertTrue("difficulty was ${memory.difficulty}", memory.difficulty > 9.8)
        var easyMemory = fsrs.initialMemory(Rating.EASY)
        repeat(30) {
            easyMemory = fsrs.nextState(easyMemory, 1.0, Rating.EASY)
            assertTrue(easyMemory.difficulty in Fsrs7.D_MIN..Fsrs7.D_MAX)
            assertTrue(easyMemory.stability in Fsrs7.S_MIN..Fsrs7.S_MAX)
        }
        assertTrue(easyMemory.difficulty <= 1.0 + 1e-9)
        assertTrue(easyMemory.stability > 100.0)
    }

    @Test
    fun sameDayReviewsUseFractionalElapsedDays() {
        val afterFirst = fsrs.initialMemory(Rating.GOOD)
        val atZero = fsrs.nextState(afterFirst, 0.0, Rating.GOOD)
        val afterTwoMinutes = fsrs.nextState(afterFirst, 2.0 / 1440.0, Rating.GOOD)
        val afterOneDay = fsrs.nextState(afterFirst, 1.0, Rating.GOOD)
        assertEquals(setOf(atZero, afterTwoMinutes, afterOneDay).size, 3)
        assertClose(3.92275425, atZero.stability, 1e-7)
        assertClose(3.13768, atZero.stabilityFast, 1e-7)
        assertClose(3.49771674, atZero.difficulty, 1e-7)
        assertClose(4.93056754, afterTwoMinutes.stability, 1e-7)
        assertClose(14.81730996, afterTwoMinutes.stabilityFast, 1e-7)
        assertClose(3.49771674, afterTwoMinutes.difficulty, 1e-7)
        // A later same-day review yields more stability than an immediate one, but less than a full day.
        assertTrue(atZero.stability < afterTwoMinutes.stability)
        assertTrue(afterTwoMinutes.stability < afterOneDay.stability)
        // First review ignores elapsed time and initializes from the rating.
        assertEquals(fsrs.initialMemory(Rating.HARD), fsrs.nextState(null, 123.0, Rating.HARD))
    }

    @Test
    fun intervalSolverHitsDesiredRetentionAndMatchesReference() {
        val memory = MemoryState(10.0, 8.0, 5.0)
        val expectations = listOf(
            0.7 to 493.3443907406999,
            0.8 to 86.65346663960428,
            0.9 to 12.750801944882769,
            0.95 to 2.0461024623163544,
            0.99 to 0.0029574449844001075,
        )
        var previousInterval = Double.POSITIVE_INFINITY
        for ((retention, expectedInterval) in expectations) {
            val interval = fsrs.nextInterval(memory, DesiredRetention(retention))
            assertRelative(expectedInterval, interval, 1e-6, "interval at $retention")
            val recall = fsrs.retrievability(memory, interval)
            assertClose(retention, recall, 1e-3, "solved interval must hit retention $retention")
            assertTrue("higher retention must shorten the interval", interval < previousInterval)
            previousInterval = interval
        }
        // New-card intervals from each initial rating at 90% desired retention.
        val expectedByRating = mapOf(
            Rating.AGAIN to 3.827564746804539e-5,
            Rating.HARD to 0.5974611740746611,
            Rating.GOOD to 4.777721809269843,
            Rating.EASY to 53.86951316227517,
        )
        for (rating in Rating.entries) {
            val interval = fsrs.nextInterval(fsrs.initialMemory(rating), DesiredRetention.DEFAULT)
            assertRelative(expectedByRating.getValue(rating), interval, 1e-6, "initial interval $rating")
        }
    }

    @Test
    fun intervalSolverEdgeCasesAndRetentionBoundaries() {
        val memory = MemoryState(10.0, 8.0, 5.0)
        // A target at or above 0.9999 yields a zero interval per fsrs-rs/ts-fsrs.
        assertEquals(0.0, fsrs.nextInterval(memory, DesiredRetention(0.9999)), 0.0)
        // Very high but below the clamp still solves to a tiny positive interval.
        val tiny = fsrs.nextInterval(memory, DesiredRetention(0.9998))
        assertTrue(tiny > 0.0 && tiny < 0.01)
        assertClose(0.9998, fsrs.retrievability(memory, tiny), 1e-3)
        // Symmetric convenience API matches the explicit symmetric MemoryState.
        val symmetric = MemoryState(10.0, 10.0, 5.0)
        assertClose(
            fsrs.nextInterval(symmetric, DesiredRetention.DEFAULT),
            fsrs.nextIntervalForStability(10.0),
            1e-12,
        )
        // Saturated state and unreachable target stay finite and bounded, exercising the bisection fallback.
        val saturated = MemoryState(Fsrs7.S_MAX, Fsrs7.S_MAX, Fsrs7.D_MAX)
        val huge = fsrs.nextInterval(saturated, DesiredRetention(0.5))
        assertTrue(huge.isFinite())
        assertTrue(huge > 0.0 && huge <= Fsrs7.S_MAX)
        val unreachable = fsrs.nextInterval(saturated, DesiredRetention(0.01))
        assertTrue(unreachable.isFinite())
        assertTrue(unreachable <= Fsrs7.S_MAX)
        val minimum = MemoryState(Fsrs7.S_MIN, Fsrs7.S_MIN, Fsrs7.D_MIN)
        val tinyInterval = fsrs.nextInterval(minimum, DesiredRetention(0.9))
        assertTrue(tinyInterval.isFinite() && tinyInterval > 0.0)
    }

    @Test
    fun scaleMemoryToIntervalHitsTargetRetentionAtInterval() {
        // Mirrors fsrs-rs test_scale_memory_state_fsrs7_reaches_retention_at_interval.
        val parameters = listOf(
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
        for (params in parameters) {
            val customEngine = Fsrs7(params)
            for (difficulty in listOf(1.0, 5.0, 9.5)) {
                for (ratio in listOf(0.3, 0.8, 1.5)) {
                    for (retention in listOf(0.8, 0.9, 0.95)) {
                        for (target in listOf(1.0, 30.0, 100.0)) {
                            val state = customEngine.scaleMemoryToInterval(
                                intervalDays = target,
                                targetRetention = retention,
                                difficulty = difficulty,
                                shapeStability = 7.0,
                                shapeStabilityFast = 7.0 * ratio,
                            )
                            assertEquals(difficulty, state.difficulty, 1e-12)
                            assertClose(ratio, state.stabilityFast / state.stability, 1e-6)
                            val solved = customEngine.nextInterval(state, DesiredRetention(retention))
                            val tolerance = max(0.02, target * 1e-3)
                            assertTrue(
                                "d=$difficulty ratio=$ratio ret=$retention target=$target solved=$solved",
                                abs(solved - target) < tolerance,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun scaleMemoryToIntervalBoundsAreSafe() {
        // Neutral SM-2 shape matches fsrs-rs memory_state_from_sm2 (S=1, Sf=0.8, D=5 at interval 0.9 retention).
        val neutral = fsrs.scaleMemoryToInterval(intervalDays = 1.0, targetRetention = 0.9, difficulty = 5.0, shapeStability = 1.0, shapeStabilityFast = 0.8)
        assertClose(0.8, neutral.stabilityFast / neutral.stability, 1e-6)
        assertEquals(5.0, neutral.difficulty, 0.0)
        // Out-of-range intervals clamp to state bounds instead of throwing.
        val huge = fsrs.scaleMemoryToInterval(1e9, 0.95)
        assertEquals(Fsrs7.S_MAX, huge.stability, 1e-9)
        val tiny = fsrs.scaleMemoryToInterval(1e-6, 0.9)
        assertTrue(tiny.stability >= Fsrs7.S_MIN)
        // Invalid inputs are rejected.
        for (block in listOf<() -> Unit>(
            { fsrs.scaleMemoryToInterval(Double.NaN, 0.9) },
            { fsrs.scaleMemoryToInterval(10.0, 0.0) },
            { fsrs.scaleMemoryToInterval(10.0, 1.0) },
            { fsrs.scaleMemoryToInterval(10.0, 0.9, difficulty = Double.NaN) },
            { fsrs.scaleMemoryToInterval(10.0, 0.9, shapeStability = 0.0) },
            { fsrs.scaleMemoryToInterval(10.0, 0.9, shapeStabilityFast = -1.0) },
        )) {
            try {
                block()
                fail("Expected IllegalArgumentException")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun customParametersChangeMathAndRespectBounds() {
        val customWeights = Parameters.DEFAULT_WEIGHTS.toMutableList()
        customWeights[2] = 5.0 // Good initial stability
        val custom = Fsrs7(Parameters.of(customWeights))
        assertEquals(5.0, custom.initialMemory(Rating.GOOD).stability, 0.0)
        assertEquals(4.0, custom.initialMemory(Rating.GOOD).stabilityFast, 0.0)
        assertNotEquals(fsrs.initialMemory(Rating.GOOD), custom.initialMemory(Rating.GOOD))
        val customInterval = custom.nextInterval(custom.initialMemory(Rating.GOOD), DesiredRetention.DEFAULT)
        val defaultInterval = fsrs.nextInterval(fsrs.initialMemory(Rating.GOOD), DesiredRetention.DEFAULT)
        assertTrue(customInterval > defaultInterval)
        // Changing an unrelated curve weight changes recall.
        val alteredWeights = Parameters.DEFAULT_WEIGHTS.toMutableList()
        alteredWeights[27] = 0.2
        val altered = Fsrs7(Parameters.of(alteredWeights))
        val memory = MemoryState(10.0, 8.0, 5.0)
        assertFalse(altered.retrievability(memory, 3.0) == fsrs.retrievability(memory, 3.0))
    }

    @Test
    fun memoryStateAndCardStateValidationRejectInconsistentData() {
        val invalid = listOf<() -> Unit>(
            { MemoryState(0.0, 1.0, 5.0) },
            { MemoryState(1.0, 0.0, 5.0) },
            { MemoryState(1.0, 1.0, 0.5) },
            { MemoryState(1.0, 1.0, 10.5) },
            { MemoryState(Double.NaN, 1.0, 5.0) },
            { MemoryState(40000.0, 1.0, 5.0) },
            { CardState("x", stability = 5.0, stabilityFast = 0.0, difficulty = 5.0) },
            { CardState("x", stability = 5.0, stabilityFast = 4.0, difficulty = 0.0) },
            { CardState("x", reps = -1) },
            { CardState("x", lapses = -1) },
            { CardState("x", learningStep = -1) },
            { CardState("x", scheduledDays = -0.5) },
        )
        for (block in invalid) {
            try {
                block()
                fail("Expected IllegalArgumentException")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
    }
}
