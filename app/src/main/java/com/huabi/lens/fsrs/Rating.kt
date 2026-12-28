package com.huabi.lens.fsrs

import java.util.Locale

/**
 * Self-grade for a review, mapped to the FSRS grade `G`.
 *
 * The numeric value is the grade used by every FSRS-7 formula:
 * `Again = 1`, `Hard = 2`, `Good = 3`, `Easy = 4`.
 *
 * Source: FSRS-7 specification, "The Algorithm" wiki
 * (https://github.com/open-spaced-repetition/awesome-fsrs/wiki/The-Algorithm).
 */
enum class Rating(val value: Int) {
    AGAIN(1),
    HARD(2),
    GOOD(3),
    EASY(4);

    companion object {
        /** Returns the rating for an FSRS grade in `1..4`, or `null` when out of range. */
        fun fromValue(value: Int): Rating? = entries.firstOrNull { it.value == value }

        /** Returns the rating for an FSRS grade in `1..4`; throws [IllegalArgumentException] otherwise. */
        fun requireFromValue(value: Int): Rating =
            fromValue(value)
                ?: throw IllegalArgumentException("Unknown FSRS rating value $value (expected 1..4)")

        /** Accepts an enum name ("GOOD", "good"), a legacy grade name, or the numeric grade "1".."4". */
        fun parseOrNull(raw: String?): Rating? {
            val text = raw?.trim() ?: return null
            if (text.isEmpty()) return null
            text.toIntOrNull()?.let { return fromValue(it) }
            val upper = text.uppercase(Locale.ROOT)
            return entries.firstOrNull { it.name == upper }
        }
    }
}
