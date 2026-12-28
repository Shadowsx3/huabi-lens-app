package com.huabi.lens.fsrs

import kotlin.math.floor

/**
 * Timekeeping helpers for FSRS-7.
 *
 * All scheduling uses fixed 86,400,000 ms days on the epoch timeline
 * ([System.currentTimeMillis] style values). No calendar, locale, timezone or
 * daylight-saving rules are consulted, so day math is identical in every
 * timezone and across DST boundaries. FSRS-7 works with fractional days; a
 * review two minutes after the previous one is `2 / 1440` days of elapsed time.
 */
object FsrsTime {
    const val MINUTE_MS: Long = 60_000L
    const val HOUR_MS: Long = 3_600_000L
    const val DAY_MS: Long = 86_400_000L

    /** Converts a millisecond span to fractional days. */
    fun msToDays(ms: Long): Double = ms.toDouble() / DAY_MS.toDouble()

    /**
     * Converts fractional days to a millisecond span, truncating toward zero
     * (`floor` for non-negative input), matching the reference scheduler's
     * `Math.trunc(interval * 86_400_000)` due-date calculation.
     */
    fun daysToMs(days: Double): Long {
        require(days.isFinite() && days >= 0.0) { "Interval days must be finite and >= 0; got $days" }
        return floor(days * DAY_MS.toDouble()).toLong()
    }

    /** Due timestamp for an interval scheduled from [nowMs]. */
    fun dueAtMs(nowMs: Long, intervalDays: Double): Long = nowMs + daysToMs(intervalDays)
}
