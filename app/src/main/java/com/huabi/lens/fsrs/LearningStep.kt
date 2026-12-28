package com.huabi.lens.fsrs

import java.util.Locale

/**
 * One learning or relearning step, expressed as a duration in minutes.
 *
 * FSRS-7 itself is purely a memory model and works in fractional days; learning
 * steps are scheduler policy. Defaults mirror ts-fsrs `DefaultScheduler` for
 * FSRS-7:
 *  - learning steps: `1m`, `10m`
 *  - relearning steps: `10m`
 *
 * Step durations are converted to days with the reference rule: minutes are
 * rounded to the nearest second (`round(minutes * 60) / 60`), then divided by
 * 1440. A step of zero minutes (or one rounding to zero seconds) carries no
 * scheduled interval and falls back to the model interval.
 *
 * Hard at step 0 lasts the midpoint of the first two steps (or 1.5x the single
 * step); Good advances to the next step or graduates when none remains.
 */
data class LearningStep(val minutes: Double) {
    init {
        require(minutes.isFinite() && minutes >= 0.0) {
            "Learning step minutes must be finite and >= 0; got $minutes"
        }
    }

    /** Duration in fractional days, before per-review second rounding. */
    val days: Double get() = minutes / MINUTES_PER_DAY

    /**
     * Second-rounded interval in days, or `null` when the step rounds to zero
     * (no scheduled duration, so the model interval is used instead).
     */
    fun roundedIntervalDays(): Double? {
        val roundedMinutes = jsRound(maxOf(0.0, minutes) * 60.0) / 60.0
        return if (roundedMinutes > 0.0) roundedMinutes / MINUTES_PER_DAY else null
    }

    /** Compact reference form such as `1m`, `10m`, `2h`, `0.5d`. */
    override fun toString(): String {
        val unit: String
        val value: Double
        when {
            minutes >= 1440.0 && minutes % 1440.0 == 0.0 -> {
                unit = "d"; value = minutes / 1440.0
            }
            minutes >= 60.0 && minutes % 60.0 == 0.0 -> {
                unit = "h"; value = minutes / 60.0
            }
            else -> {
                unit = "m"; value = minutes
            }
        }
        val text = if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
        return text + unit
    }

    companion object {
        const val MINUTES_PER_DAY: Double = 1440.0

        val ONE_MINUTE: LearningStep = LearningStep(1.0)
        val TEN_MINUTES: LearningStep = LearningStep(10.0)

        /** Default learning steps `[1m, 10m]`. */
        val DEFAULT_LEARNING_STEPS: List<LearningStep> = listOf(ONE_MINUTE, TEN_MINUTES)

        /** Default relearning steps `[10m]`. */
        val DEFAULT_RELEARNING_STEPS: List<LearningStep> = listOf(TEN_MINUTES)

        private val STEP_PATTERN = Regex("^([0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)([mhd])$")

        /** Builds a step from a minute count. */
        fun ofMinutes(minutes: Double): LearningStep = LearningStep(minutes)

        /**
         * Parses a step string such as `1m`, `10m`, `0.5m`, `2h`, `1.5d`.
         * Units: `m` = minutes, `h` = hours, `d` = days.
         *
         * @throws IllegalArgumentException for malformed text or unknown units.
         */
        fun parse(text: String): LearningStep {
            val raw = text.trim().lowercase(Locale.ROOT)
            val match = STEP_PATTERN.matchEntire(raw)
                ?: throw IllegalArgumentException("Invalid learning step \"$text\" (expected e.g. 1m, 10m, 2h, 1d)")
            val value = match.groupValues[1].toDouble()
            val minutes = when (match.groupValues[2]) {
                "m" -> value
                "h" -> value * 60.0
                "d" -> value * 1440.0
                else -> throw IllegalArgumentException("Invalid learning step unit in \"$text\"")
            }
            require(minutes.isFinite() && minutes * 60.0 >= 0.0) { "Learning step out of range: \"$text\"" }
            return LearningStep(minutes)
        }

        internal fun jsRound(value: Double): Double = kotlin.math.floor(value + 0.5)
    }
}
