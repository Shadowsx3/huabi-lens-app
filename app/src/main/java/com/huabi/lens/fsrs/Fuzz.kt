package com.huabi.lens.fsrs

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** One fuzz band: additive fuzz radius grows by [factor] per day between [start] and [end]. */
data class FuzzRange(val start: Double, val end: Double, val factor: Double) {
    init {
        require(start.isFinite() && start >= 0.0) { "FuzzRange start must be finite and >= 0; got $start" }
        require(end.isFinite() || end == Double.POSITIVE_INFINITY) {
            "FuzzRange end must be finite or +Infinity; got $end"
        }
        require(end >= start) { "FuzzRange end ($end) must be >= start ($start)" }
        require(factor.isFinite() && factor >= 0.0) { "FuzzRange factor must be finite and >= 0; got $factor" }
    }
}

/** Inclusive integer-day bounds produced by [FsrsFuzz.fuzzRange] for a candidate interval. */
data class FuzzBounds(val minInterval: Double, val maxInterval: Double)

/**
 * Optional interval fuzzing configuration.
 *
 * Fuzzing spreads reviews around the deterministic model interval so cards
 * learned on the same day do not pile up on the same future day. It is
 * deterministic per card and review count (seed = `cardId + repsAfter`), never
 * random: previewing or retrying the same review yields the same interval.
 * Disabled by default, matching ts-fsrs `DefaultScheduler({ enableFuzz })`.
 */
data class FuzzConfig(
    val enabled: Boolean = false,
    val ranges: List<FuzzRange> = FsrsFuzz.DEFAULT_RANGES,
    val maximumIntervalDays: Double = FsrsFuzz.DEFAULT_MAXIMUM_INTERVAL_DAYS,
) {
    init {
        require(maximumIntervalDays.isFinite() && maximumIntervalDays > 0.0) {
            "maximumIntervalDays must be finite and > 0; got $maximumIntervalDays"
        }
    }
}

/**
 * FSRS-7 interval fuzzing, ported from ts-fsrs
 * `packages/fsrs/src/middlewares/fuzzing/core.ts` and `middleware.ts`.
 *
 * Rules:
 *  - intervals shorter than [MIN_FUZZ_INTERVAL_DAYS] (2.5 days) are never fuzzed;
 *  - otherwise the interval is capped to the maximum, a fuzz radius `delta` is
 *    summed over the bands ([DEFAULT_RANGES]: 2.5..7 days +/-15%, 7..20 days
 *    +/-10%, >=20 days +/-5%, plus a base radius of 1 day), and the result is a
 *    uniformly chosen integer day in `[round(capped - delta), round(capped + delta)]`
 *    clamped to at least 2 and at most the maximum interval;
 *  - if the capped interval is longer than the elapsed days, the minimum result
 *    is also at least `elapsedDays + 1`, so fuzzing never schedules a review
 *    before the card's elapsed time plus one day;
 *  - the random draw is a deterministic FNV-1a 32-bit hash of the seed fed to
 *    mulberry32, so it can be reproduced and unit-tested.
 *
 * When fuzzing is disabled (or the interval is < 2.5 days) the fractional
 * interval is returned unchanged, capped at the maximum interval.
 */
object FsrsFuzz {
    const val MIN_FUZZ_INTERVAL_DAYS: Double = 2.5
    const val DEFAULT_MAXIMUM_INTERVAL_DAYS: Double = 36_500.0

    val DEFAULT_RANGES: List<FuzzRange> = listOf(
        FuzzRange(2.5, 7.0, 0.15),
        FuzzRange(7.0, 20.0, 0.10),
        FuzzRange(20.0, Double.POSITIVE_INFINITY, 0.05),
    )

    /**
     * Computes the inclusive fuzz bounds for [intervalDays] at [elapsedDays]
     * (fractional days since the previous review) given [maximumIntervalDays].
     */
    fun fuzzRange(
        intervalDays: Double,
        elapsedDays: Double,
        maximumIntervalDays: Double = DEFAULT_MAXIMUM_INTERVAL_DAYS,
        ranges: List<FuzzRange> = DEFAULT_RANGES,
    ): FuzzBounds {
        require(intervalDays.isFinite() && intervalDays >= 0.0) { "intervalDays must be finite and >= 0" }
        require(elapsedDays.isFinite()) { "elapsedDays must be finite" }
        require(maximumIntervalDays.isFinite() && maximumIntervalDays > 0.0) {
            "maximumIntervalDays must be finite and > 0"
        }
        // Cap first, so the fuzz size follows the interval actually being scheduled.
        val capped = min(intervalDays, maximumIntervalDays)
        var delta = 1.0
        for (range in ranges) {
            delta += range.factor * max(min(capped, range.end) - range.start, 0.0)
        }
        var minInterval = max(2.0, jsRound(capped - delta))
        val maxInterval = min(jsRound(capped + delta), maximumIntervalDays)
        if (capped > elapsedDays) {
            minInterval = max(minInterval, elapsedDays + 1.0)
        }
        minInterval = min(minInterval, maxInterval)
        return FuzzBounds(minInterval, maxInterval)
    }

    /**
     * Applies deterministic fuzzing.
     *
     * @param seed stable seed string; the scheduler uses `cardId + repsAfter`.
     * @return the fuzzed integer-day interval, or the capped fractional
     *   interval when fuzzing is disabled or the interval is below 2.5 days.
     */
    fun apply(
        intervalDays: Double,
        elapsedDays: Double,
        config: FuzzConfig = FuzzConfig(),
        seed: String = "",
    ): Double {
        if (!config.enabled || intervalDays < MIN_FUZZ_INTERVAL_DAYS) {
            val capped = min(intervalDays, config.maximumIntervalDays)
            return if (capped < 0.0) 0.0 else capped
        }
        val bounds = fuzzRange(intervalDays, elapsedDays, config.maximumIntervalDays, config.ranges)
        val factor = seededFactor(seed)
        return floor(factor * (bounds.maxInterval - bounds.minInterval + 1.0) + bounds.minInterval)
    }

    /** First uniform draw in `[0, 1)` from FNV-1a32([seed]) fed into mulberry32. */
    fun seededFactor(seed: String): Double = mulberry32(fnv1a32(seed))

    /** FNV-1a 32-bit hash over UTF-16 code units, matching the ts-fsrs fuzz seed hash. */
    fun fnv1a32(text: String): Int {
        var hash = 0x811c9dc5.toInt()
        for (char in text) {
            hash = hash xor char.code
            hash *= 0x01000193
        }
        return hash
    }

    internal fun mulberry32(seed: Int): Double {
        // 0x6d2b79f5 fits in a positive Int; Int arithmetic wraps like JS Math.imul.
        val state = seed + 0x6d2b79f5
        var t = (state xor (state ushr 15)) * (state or 1)
        t = t xor (t + (t xor (t ushr 7)) * (t or 61))
        val unsigned = (t xor (t ushr 14)).toLong() and 0xFFFF_FFFFL
        return unsigned.toDouble() / 4_294_967_296.0
    }

    private fun jsRound(value: Double): Double = floor(value + 0.5)
}
