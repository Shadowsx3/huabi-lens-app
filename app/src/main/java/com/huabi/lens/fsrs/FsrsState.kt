package com.huabi.lens.fsrs

import java.util.Locale

/**
 * Lifecycle state of an FSRS-7 card.
 *
 *  - [NEW]: never reviewed; due immediately.
 *  - [LEARNING]: in a learning step (short sub-day or sub-graduation interval).
 *  - [REVIEW]: graduated; scheduled by the FSRS-7 memory model.
 *  - [RELEARNING]: a [REVIEW] card that was answered Again and is being relearned.
 *
 * Suspension is a deck-level policy, not a memory state; the integration layer
 * decides whether a suspended card can be graded and keeps its stored FSRS state
 * untouched while suspended.
 */
enum class FsrsState {
    NEW,
    LEARNING,
    REVIEW,
    RELEARNING;

    /** True when the card is in a learning or relearning step (not [REVIEW]). */
    val isLearningOrRelearning: Boolean
        get() = this == LEARNING || this == RELEARNING

    companion object {
        /**
         * Accepts the enum name in any case, or legacy stored codes `0` = NEW,
         * `1` = LEARNING, `2` = REVIEW, `3` = RELEARNING. Legacy `4` (SUSPENDED)
         * has no FSRS equivalent here and returns `null`; callers infer the state
         * from memory/interval fields instead.
         */
        fun parseOrNull(raw: String?): FsrsState? {
            val text = raw?.trim() ?: return null
            if (text.isEmpty()) return null
            text.toIntOrNull()?.let { code ->
                return when (code) {
                    0 -> NEW
                    1 -> LEARNING
                    2 -> REVIEW
                    3 -> RELEARNING
                    else -> null
                }
            }
            val upper = text.uppercase(Locale.ROOT)
            return entries.firstOrNull { it.name == upper }
        }
    }
}
