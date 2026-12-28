package com.huabi.lens.nativebridge

import com.huabi.lens.fsrs.CardState
import com.huabi.lens.fsrs.DesiredRetention
import com.huabi.lens.fsrs.FsrsSchedulerConfig
import com.huabi.lens.fsrs.FsrsState
import com.huabi.lens.fsrs.FsrsTime
import com.huabi.lens.fsrs.FuzzRange
import com.huabi.lens.fsrs.LearningStep
import com.huabi.lens.fsrs.MemoryState
import com.huabi.lens.fsrs.Rating
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JNI parity tests for [FsrsNative]: the Rust FSRS-7 engine in
 * `libhuabi_core` is the only scheduler. These tests load the host dylib built
 * by `:app:cargoBuildHuabiHost` (Gradle passes `-Dhuabi.core.lib=...`).
 *
 * Reference vectors are the finalized FSRS-7 (34 weights, dual stability)
 * values shared with `com.huabi.lens.fsrs.Fsrs7Test` / `FsrsSchedulerTest`.
 *
 * Plain JUnit is fine here: [FsrsNative] loads the host library through a
 * per-classloader copy, so it does not collide with Robolectric sandboxes.
 */
class FsrsNativeTest {

    private val t0 = 1_700_000_000_000L
    private val day = FsrsTime.DAY_MS

    @Test
    fun versionAndDefaultWeightsComeFromNativeEngine() {
        val version = FsrsNative.version()
        assertTrue("version was '$version'", version.contains("FSRS-7"))
        assertTrue(version.contains("huabi-core"))
        val weights = FsrsNative.defaultWeights()
        assertEquals(34, weights.size)
        assertEquals(0.1104, weights[0], 0.0)
        assertEquals(3.9221, weights[2], 0.0)
        assertEquals(0.3048, weights[33], 0.0)
        assertTrue(FsrsNative.isValidWeights(weights))
    }

    @Test
    fun scalarHelpersMatchFsrs7CurveAndIntervalMath() {
        // Full-state dual-trace curve: R(10 | S=10, Sf=8, D=5) with default weights.
        assertEquals(
            0.9096256493177797,
            FsrsNative.predictRetrievability(10.0, 8.0, 5.0, 10.0),
            1e-12,
        )
        // Symmetric scalar prediction (S, Sf=S, D=5).
        val scalar = FsrsNative.predictRetrievability(10.0, 10.0)
        assertTrue(scalar > 0.0 && scalar < 1.0)
        assertEquals(0.99999, FsrsNative.predictRetrievability(10.0, 8.0, 5.0, 0.0), 1e-12)
        // Negative elapsed counts as zero.
        assertEquals(
            FsrsNative.predictRetrievability(10.0, 0.0),
            FsrsNative.predictRetrievability(10.0, -5.0),
            0.0,
        )

        // Interval solve: state (10, 8, 5) at 70% / 90% / 95% retention.
        val memory = MemoryState(10.0, 8.0, 5.0)
        assertEquals(493.3443907406999, FsrsNative.nextInterval(memory, DesiredRetention(0.7)), 1e-6)
        assertEquals(12.750801944882769, FsrsNative.nextInterval(memory, DesiredRetention(0.9)), 1e-6)
        assertEquals(2.0461024623163544, FsrsNative.nextInterval(memory, DesiredRetention(0.95)), 1e-6)

        // Symmetric integer helper truncates the fractional solve.
        val fractional = FsrsNative.nextIntervalDays(10.0, 0.9)
        assertTrue(fractional > 1.0)
        assertEquals(Math.floor(fractional).toInt(), FsrsNative.nextInterval(10.0, 0.9))

        // Initial memory for Good.
        val good = FsrsNative.initialMemory(Rating.GOOD)
        assertEquals(3.9221, good.stability, 0.0)
        assertEquals(3.13768, good.stabilityFast, 0.0)
        assertEquals(3.5307239812763354, good.difficulty, 1e-8)
    }

    @Test
    fun typedStepAndPreviewMatchPublishedFsrs7ReferenceVectors() {
        val base = CardState.new("ja|猫", t0)
        val expectedIntervals = mapOf(
            Rating.AGAIN to 1.0 / 1440.0,
            Rating.HARD to 0.5974611740746611,
            Rating.GOOD to 4.777721809269843,
            Rating.EASY to 53.86951316227517,
        )
        val expectedStates = mapOf(
            Rating.AGAIN to FsrsState.LEARNING,
            Rating.HARD to FsrsState.LEARNING,
            Rating.GOOD to FsrsState.REVIEW,
            Rating.EASY to FsrsState.REVIEW,
        )
        val expectedDueOffsets = mapOf(
            Rating.AGAIN to 60_000L,
            Rating.HARD to 51_620_645L,
            Rating.GOOD to 412_795_164L,
            Rating.EASY to 4_654_325_937L,
        )
        val expectedInitialStability = mapOf(
            Rating.AGAIN to 0.1104,
            Rating.HARD to 2.2395,
            Rating.GOOD to 3.9221,
            Rating.EASY to 11.7841,
        )
        val preview = FsrsNative.preview(base, t0)
        assertEquals(listOf(Rating.AGAIN, Rating.HARD, Rating.GOOD, Rating.EASY), preview.keys.toList())

        for (rating in Rating.entries) {
            val info = FsrsNative.step(base, rating, t0)
            val previewInfo = preview.getValue(rating)
            assertEquals("preview card mismatch for $rating", info.card, previewInfo.card)
            assertEquals(info.fuzzed, previewInfo.fuzzed)
            assertNull(previewInfo.reviewLog)
            assertEquals(expectedStates.getValue(rating), info.state)
            assertEquals(expectedIntervals.getValue(rating), info.intervalDays, 1e-9)
            assertEquals(t0 + expectedDueOffsets.getValue(rating), info.dueAtMs)
            assertEquals(info.dueAtMs, info.card.dueAtMs)
            assertEquals(t0, info.card.lastReviewedAtMs)
            assertEquals(rating, info.card.lastRating)
            assertEquals(1, info.card.reps)
            assertEquals(0, info.card.lapses)
            assertEquals(0, info.card.learningStep)
            assertEquals(t0, info.card.createdAtMs)
            // Review log mirrors the card transition.
            val log = info.reviewLog ?: error("reviewLog missing")
            assertEquals(rating, log.rating)
            assertEquals(t0, log.reviewedAtMs)
            assertEquals(0.0, log.elapsedDays, 0.0)
            assertEquals(FsrsState.NEW, log.stateBefore)
            assertEquals(info.state, log.stateAfter)
            assertEquals(0.0, log.stabilityBefore, 0.0)
            assertEquals(0.0, log.stabilityFastBefore, 0.0)
            assertEquals(0.0, log.difficultyBefore, 0.0)
            assertNull(log.retrievabilityBefore)
            assertEquals(info.card.stability, log.stabilityAfter, 0.0)
            assertEquals(info.card.stabilityFast, log.stabilityFastAfter, 0.0)
            assertEquals(info.card.difficulty, log.difficultyAfter, 0.0)
            assertFalse(log.isLapse)
            // Reference initial slow stability.
            assertEquals(expectedInitialStability.getValue(rating), info.card.stability, 0.0)
        }
        // Input card is untouched.
        assertEquals(CardState.new("ja|猫", t0), base)
    }

    @Test
    fun repeatedGoodReviewsFollowReferenceProgression() {
        val expectedIntervals = listOf(
            4.777721809269843,
            26.167346521364625,
            92.43714562449328,
            292.9969551354635,
            885.2541227117944,
        )
        val expectedStability = listOf(3.9221, 10.93837435, 30.59258613, 85.80116383, 241.30608693)
        val expectedDifficulty = listOf(3.53072398, 3.49771674, 3.46503957, 3.43268918, 3.40066229)
        var card = CardState.new("ja|猫", t0)
        var now = t0
        var previous = 0.0
        for (index in expectedIntervals.indices) {
            if (index > 0) now = card.dueAtMs
            val info = FsrsNative.step(card, Rating.GOOD, now)
            assertEquals(FsrsState.REVIEW, info.state)
            assertEquals(index + 1, info.card.reps)
            assertEquals(0, info.card.lapses)
            assertEquals(expectedIntervals[index], info.intervalDays, expectedIntervals[index] * 1e-6)
            assertEquals(expectedStability[index], info.card.stability, expectedStability[index] * 1e-5)
            assertEquals(expectedDifficulty[index], info.card.difficulty, expectedDifficulty[index] * 1e-5)
            assertTrue("interval must grow", info.intervalDays > previous)
            assertEquals(now + FsrsTime.daysToMs(info.intervalDays), info.dueAtMs)
            val log = info.reviewLog!!
            if (index > 0) {
                assertNotNull(log.retrievabilityBefore)
                assertEquals(0.9, log.retrievabilityBefore!!, 1e-4)
            }
            previous = info.intervalDays
            card = info.card
        }
    }

    @Test
    fun lapseResetsToRelearningAndCountsLapse() {
        val base = CardState.new("ja|猫", t0)
        val easy = FsrsNative.step(base, Rating.EASY, t0).card
        val again = FsrsNative.step(easy, Rating.AGAIN, easy.dueAtMs)
        assertEquals(FsrsState.RELEARNING, again.state)
        assertEquals(1, again.card.lapses)
        assertEquals(2, again.card.reps)
        assertEquals(2.75240661, again.card.stability, 1e-6)
        assertEquals(0.49468254, again.card.stabilityFast, 1e-6)
        assertEquals(8.280086, again.card.difficulty, 1e-6)
        assertEquals(0.05963359691329396, again.intervalDays, 1e-6)
        assertTrue(again.reviewLog!!.isLapse)
        assertEquals(easy.dueAtMs, again.card.lastReviewedAtMs)
    }

    @Test
    fun fuzzAndConfigAreForwardedToNativeEngine() {
        val base = CardState.new("ja|猫", t0)
        val fuzzed = FsrsNative.preview(base, t0, FsrsSchedulerConfig(enableFuzz = true))
        assertEquals(1.0 / 1440.0, fuzzed.getValue(Rating.AGAIN).intervalDays, 1e-15)
        assertEquals(0.5974611740746611, fuzzed.getValue(Rating.HARD).intervalDays, 1e-9)
        assertEquals(6.0, fuzzed.getValue(Rating.GOOD).intervalDays, 0.0)
        assertEquals(59.0, fuzzed.getValue(Rating.EASY).intervalDays, 0.0)
        assertTrue(fuzzed.getValue(Rating.GOOD).fuzzed)
        assertTrue(fuzzed.getValue(Rating.EASY).fuzzed)
        assertFalse(fuzzed.getValue(Rating.AGAIN).fuzzed)
        assertEquals(t0 + 59 * day, fuzzed.getValue(Rating.EASY).dueAtMs)

        val strict = FsrsNative.preview(base, t0, FsrsSchedulerConfig(allowModelOverride = false))
        assertEquals(5.5 / 1440.0, strict.getValue(Rating.HARD).intervalDays, 1e-15)
        assertEquals(10.0 / 1440.0, strict.getValue(Rating.GOOD).intervalDays, 1e-15)
        assertEquals(1, strict.getValue(Rating.GOOD).card.learningStep)
        assertEquals(FsrsState.LEARNING, strict.getValue(Rating.GOOD).state)

        val highRetention = FsrsNative.preview(
            base,
            t0,
            FsrsSchedulerConfig(desiredRetention = DesiredRetention(0.97)),
        )
        assertEquals(0.011679746926441971, highRetention.getValue(Rating.GOOD).intervalDays, 1e-6)
        assertEquals(FsrsState.LEARNING, highRetention.getValue(Rating.GOOD).state)
        assertEquals(3.779605568605003, highRetention.getValue(Rating.EASY).intervalDays, 1e-6)

        // Custom fuzz ranges are rejected explicitly instead of silently ignored.
        val customRangeConfig = FsrsSchedulerConfig(
            fuzzRanges = listOf(FuzzRange(2.5, 7.0, 0.15)),
            enableFuzz = true,
        )
        val error = assertThrows(IllegalArgumentException::class.java) {
            FsrsNative.step(base, Rating.GOOD, t0, customRangeConfig)
        }
        assertTrue(error.message!!.contains("fuzzRanges"))
    }

    @Test
    fun validationClipAndInvalidInputsUseExplicitErrors() {
        val weights = FsrsNative.defaultWeights()
        val outOfRange = weights.copyOf().also { it[2] = 500.0 }
        assertFalse(FsrsNative.isValidWeights(outOfRange))
        val clipped = FsrsNative.clipWeights(outOfRange)
        assertTrue(FsrsNative.isValidWeights(clipped))
        assertEquals(100.0, clipped[2], 0.0)
        assertTrue(clipped[3] >= clipped[2])
        assertThrows(IllegalArgumentException::class.java) { FsrsNative.clipWeights(doubleArrayOf(1.0, 2.0)) }

        val base = CardState.new("ja|猫", t0)
        assertThrows(IllegalArgumentException::class.java) {
            FsrsNative.step(base.copy(stability = Double.NaN), Rating.GOOD, t0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FsrsNative.predictRetrievability(Double.NaN, 1.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FsrsNative.predictRetrievability(10.0, Double.POSITIVE_INFINITY)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FsrsNative.nextInterval(10.0, 1.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FsrsNative.step(base, Rating.GOOD, t0, FsrsSchedulerConfig(learningSteps = listOf(LearningStep(-1.0))))
        }
    }

    @Test
    fun optimizerReturnsNullForInsufficientHistoryAndRejectsMalformedInput() {
        // One trainable event: not enough history -> explicit null.
        assertNull(FsrsNative.optimizeWeights(doubleArrayOf(0.0, 1.0), intArrayOf(3, 1), intArrayOf(2), 100))
        // Empty history -> explicit null.
        assertNull(FsrsNative.optimizeWeights(doubleArrayOf(), intArrayOf(), intArrayOf(), 100))
        // Typed overload with too little data -> null.
        assertNull(
            FsrsNative.optimizeWeights(
                listOf(listOf(0.0 to Rating.GOOD, 1.0 to Rating.AGAIN)),
                100,
            ),
        )
        // Malformed arrays throw.
        assertThrows(IllegalArgumentException::class.java) {
            FsrsNative.optimizeWeights(doubleArrayOf(0.0, 1.0), intArrayOf(3, 1), intArrayOf(3), 100)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FsrsNative.optimizeWeights(doubleArrayOf(0.0, 1.0), intArrayOf(3, 1), intArrayOf(2), 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FsrsNative.optimizeWeights(doubleArrayOf(0.0, Double.NaN), intArrayOf(3, 1), intArrayOf(2), 100)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FsrsNative.optimizeWeights(doubleArrayOf(0.0, 1.0), intArrayOf(3, 9), intArrayOf(2), 100)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FsrsNative.optimizeWeights(listOf(emptyList()), 100)
        }
    }
}
