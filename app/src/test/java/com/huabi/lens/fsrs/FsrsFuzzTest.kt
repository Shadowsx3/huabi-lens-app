package com.huabi.lens.fsrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.floor

/**
 * Fuzz tests against the ts-fsrs implementation
 * (`packages/fsrs/src/middlewares/fuzzing/core.ts` and `middleware.ts`).
 * The seeded factors and range bounds were computed with Node.js using the
 * exact FNV-1a32 + mulberry32 code from ts-fsrs.
 */
class FsrsFuzzTest {

    @Test
    fun seededFactorsMatchJsFnv1aMulberry32Reference() {
        val expected = mapOf(
            "ja|猫1" to 0.9831684620585293,
            "ja|猫2" to 0.9118748062755913,
            "cardA1" to 0.9442872118670493,
            "abc1" to 0.7676944474224001,
            "zzz2" to 0.3344190721400082,
            "" to 0.6112444521859288,
        )
        for ((seed, factor) in expected) {
            assertEquals("factor for '$seed'", factor, FsrsFuzz.seededFactor(seed), 1e-15)
            assertTrue(factor >= 0.0 && factor < 1.0)
        }
        assertEquals(0x8FD78F51.toInt(), FsrsFuzz.fnv1a32("cardA1")) // unsigned 2413268817, checked against JS
        // Deterministic: repeated calls are identical.
        assertEquals(FsrsFuzz.seededFactor("ja|猫1"), FsrsFuzz.seededFactor("ja|猫1"), 0.0)
        assertNotEquals(FsrsFuzz.seededFactor("ja|猫1"), FsrsFuzz.seededFactor("ja|猫2"))
        // FNV-1a offset basis for the empty string.
        assertEquals(0x811c9dc5.toInt(), FsrsFuzz.fnv1a32(""))
    }

    @Test
    fun fuzzRangeMatchesReferenceTable() {
        val cases = listOf(
            2.5 to FuzzBounds(2.0, 4.0),
            3.0 to FuzzBounds(2.0, 4.0),
            5.0 to FuzzBounds(4.0, 6.0),
            7.0 to FuzzBounds(5.0, 9.0),
            10.0 to FuzzBounds(8.0, 12.0),
            20.0 to FuzzBounds(17.0, 23.0),
            50.0 to FuzzBounds(46.0, 54.0),
            100.0 to FuzzBounds(93.0, 107.0),
        )
        for ((interval, bounds) in cases) {
            val actual = FsrsFuzz.fuzzRange(interval, elapsedDays = 0.0)
            assertEquals("min for $interval", bounds.minInterval, actual.minInterval, 0.0)
            assertEquals("max for $interval", bounds.maxInterval, actual.maxInterval, 0.0)
        }
    }

    @Test
    fun fuzzRangeCapsIntervalAndNeverSchedulesBeforeElapsedPlusOneDay() {
        // The fuzz radius follows the capped interval, not the uncapped one.
        val capped = FsrsFuzz.fuzzRange(intervalDays = 1000.0, elapsedDays = 0.0, maximumIntervalDays = 100.0)
        assertEquals(93.0, capped.minInterval, 0.0)
        assertEquals(100.0, capped.maxInterval, 0.0)
        // When capped interval > elapsed, minInterval >= elapsed + 1.
        val elapsed20 = FsrsFuzz.fuzzRange(intervalDays = 20.0, elapsedDays = 19.5)
        assertTrue(elapsed20.minInterval >= 20.5)
        assertTrue(elapsed20.minInterval <= elapsed20.maxInterval)
        // When overdue far beyond the interval, the elapsed floor does not apply.
        val overdue = FsrsFuzz.fuzzRange(intervalDays = 20.0, elapsedDays = 100.0)
        assertEquals(17.0, overdue.minInterval, 0.0)
        assertEquals(23.0, overdue.maxInterval, 0.0)
        // Tiny maximum intervals collapse to a single bound.
        val tinyMax = FsrsFuzz.fuzzRange(intervalDays = 10.0, elapsedDays = 0.0, maximumIntervalDays = 1.5)
        assertEquals(1.5, tinyMax.minInterval, 0.0)
        assertEquals(1.5, tinyMax.maxInterval, 0.0)
    }

    @Test
    fun applyDoesNotFuzzShortIntervalsOrWhenDisabled() {
        val disabled = FuzzConfig(enabled = false)
        assertEquals(10.0, FsrsFuzz.apply(10.0, 0.0, disabled, "seed"), 0.0)
        assertEquals(4.7777218, FsrsFuzz.apply(4.7777218, 0.0, disabled, "seed"), 0.0)
        // Disabled still caps at maximum interval (ts-fsrs withFuzzing behavior).
        assertEquals(3.0, FsrsFuzz.apply(10.0, 0.0, FuzzConfig(enabled = false, maximumIntervalDays = 3.0), "seed"), 0.0)

        val enabled = FuzzConfig(enabled = true)
        // Intervals below 2.5 days stay fractional and unfuzzed.
        assertEquals(0.0006944444444444445, FsrsFuzz.apply(1.0 / 1440.0, 0.0, enabled, "ja|猫1"), 0.0)
        assertEquals(2.499999, FsrsFuzz.apply(2.499999, 0.0, enabled, "ja|猫1"), 0.0)
        // At exactly 2.5 days fuzzing applies.
        val atThreshold = FsrsFuzz.apply(2.5, 0.0, enabled, "ja|猫1")
        assertEquals(floor(atThreshold), atThreshold, 0.0)
        assertTrue(atThreshold in 2.0..4.0)
    }

    @Test
    fun applyIsDeterministicAndWithinBoundsForManySeeds() {
        val config = FuzzConfig(enabled = true)
        val seeds = listOf("a1", "card-1", "ja|猫1", "ja|猫7", "zzz2", "", "long-card-identifier-1234567890")
        val intervals = listOf(2.5, 3.0, 4.9, 7.0, 10.0, 19.99, 20.0, 53.87, 100.0, 365.0, 1000.0)
        for (interval in intervals) {
            for (elapsed in listOf(0.0, 1.0, 5.5, 19.5, 25.0)) {
                val bounds = FsrsFuzz.fuzzRange(interval, elapsed)
                for (seed in seeds) {
                    val first = FsrsFuzz.apply(interval, elapsed, config, seed)
                    val second = FsrsFuzz.apply(interval, elapsed, config, seed)
                    assertEquals("deterministic $interval/$seed", first, second, 0.0)
                    assertEquals("integer result $interval/$seed", floor(first), first, 0.0)
                    assertTrue("$first below floor(min) ${bounds.minInterval} for $interval elapsed=$elapsed seed=$seed", first >= floor(bounds.minInterval))
                    assertTrue("$first above max ${bounds.maxInterval} for $interval elapsed=$elapsed seed=$seed", first <= bounds.maxInterval)
                }
            }
        }
        // Maximum interval caps even fuzzed results.
        val cappedConfig = FuzzConfig(enabled = true, maximumIntervalDays = 5.0)
        for (seed in seeds) {
            val value = FsrsFuzz.apply(100.0, 0.0, cappedConfig, seed)
            assertTrue(value in 2.0..5.0)
        }
    }

    @Test
    fun customFuzzRangesAndInvalidConfiguration() {
        // A zero-factor single range yields radius 1 day around the capped interval.
        val customRanges = listOf(FuzzRange(0.0, Double.POSITIVE_INFINITY, 0.0))
        val bounds = FsrsFuzz.fuzzRange(10.0, 0.0, 36500.0, customRanges)
        assertEquals(9.0, bounds.minInterval, 0.0)
        assertEquals(11.0, bounds.maxInterval, 0.0)
        // Wider factor produces wider bounds.
        val wide = listOf(FuzzRange(2.5, Double.POSITIVE_INFINITY, 0.5))
        val wideBounds = FsrsFuzz.fuzzRange(10.0, 0.0, 36500.0, wide)
        // radius = 1 + 0.5 * (10 - 2.5) = 4.75 -> [round(5.25), round(14.75)] = [5, 15]
        assertEquals(5.0, wideBounds.minInterval, 0.0)
        assertEquals(15.0, wideBounds.maxInterval, 0.0)

        val invalid = listOf<() -> Unit>(
            { FuzzRange(-1.0, 5.0, 0.1) },
            { FuzzRange(10.0, 5.0, 0.1) },
            { FuzzRange(2.5, 7.0, -0.1) },
            { FuzzRange(Double.NaN, 7.0, 0.1) },
            { FuzzConfig(maximumIntervalDays = 0.0) },
            { FuzzConfig(maximumIntervalDays = Double.NaN) },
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
