package com.huabi.lens.fsrs

/**
 * Desired probability of recall at the next scheduled review, in `(0, 1)`.
 *
 * FSRS-7 solves its dual-trace forgetting curve numerically for the interval at
 * which recall equals this target. The conventional default is `0.90`; higher
 * values schedule shorter intervals and more reviews. Values are clamped to
 * `[0.0001, 0.9999]` by the solver; a target of `0.9999` or above yields a zero
 * interval.
 */
@JvmInline
value class DesiredRetention(val value: Double) {
    init {
        require(value.isFinite() && value > 0.0 && value < 1.0) {
            "Desired retention must be a finite number in (0, 1); got $value"
        }
    }

    companion object {
        /** Conventional 90% desired retention. */
        val DEFAULT: DesiredRetention = DesiredRetention(0.90)

        /** Builds a retention from a percentage, e.g. `ofPercent(90.0)` = `0.90`. */
        fun ofPercent(percent: Double): DesiredRetention {
            require(percent.isFinite() && percent > 0.0 && percent < 100.0) {
                "Desired retention percent must be in (0, 100); got $percent"
            }
            return DesiredRetention(percent / 100.0)
        }
    }
}
