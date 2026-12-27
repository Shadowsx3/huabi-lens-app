package com.huabi.lens.review

import java.util.Locale

/**
 * Scheduling state of a review card.
 *
 * - [NEW]: never graded yet, due immediately.
 * - [LEARNING]: in a short learning step (10 minutes) after a first "Again" or "Hard".
 * - [REVIEW]: graduated, scheduled day intervals.
 * - [RELEARNING]: a graduated card that was reset by "Again".
 * - [SUSPENDED]: parked by the learner. Only used while [ReviewCard.suspended]
 *   is true; the state to restore lives in [ReviewCard.suspendedFrom].
 */
enum class ReviewState(val code: Int) {
    NEW(0),
    LEARNING(1),
    REVIEW(2),
    RELEARNING(3),
    SUSPENDED(4);

    companion object {
        fun fromCode(code: Int): ReviewState = values().firstOrNull { it.code == code } ?: NEW

        /** Accepts a state name ("REVIEW", "learning") or a stored code ("0".."4"); null when unrecognized. */
        fun parseOrNull(raw: String?): ReviewState? {
            val text = raw?.trim() ?: return null
            if (text.isEmpty()) return null
            text.toIntOrNull()?.let { code -> return values().firstOrNull { it.code == code } }
            val upper = text.uppercase(Locale.ROOT)
            return values().firstOrNull { it.name == upper }
        }
    }
}

/** Self-grade options shown after a review prompt. */
enum class ReviewGrade {
    AGAIN,
    HARD,
    GOOD,
    EASY;

    companion object {
        fun parseOrNull(raw: String?): ReviewGrade? {
            val text = raw?.trim()?.uppercase(Locale.ROOT) ?: return null
            if (text.isEmpty()) return null
            return values().firstOrNull { it.name == text }
        }
    }
}

/**
 * One flashcard in the local review deck.
 *
 * [id] is "lang|word" built from the sanitized [lang] and [word] by
 * `ReviewDeckStore.cardId`, so the same word in two languages never collides.
 * [gloss] and [context] may be blank (a card can be scheduled before a gloss
 * is available); quiz generation fills a blank gloss through its injected
 * provider and skips cards that still have none.
 *
 * A card is due when [isDueAt] is true: it is not suspended and its [dueAt] is
 * at or before the supplied clock.
 */
data class ReviewCard(
    val id: String,
    val lang: String,
    val word: String,
    val reading: String = "",
    val gloss: String = "",
    val context: String = "",
    val source: String = "manual",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val dueAt: Long = 0L,
    val intervalDays: Float = 0f,
    val ease: Float = 2.5f,
    val repetitions: Int = 0,
    val lapses: Int = 0,
    val state: ReviewState = ReviewState.NEW,
    val lastReviewedAt: Long = 0L,
    val lastGrade: ReviewGrade? = null,
    val suspended: Boolean = false,
    val suspendedFrom: ReviewState? = null,
) {
    fun isDueAt(nowMs: Long): Boolean =
        !suspended && state != ReviewState.SUSPENDED && dueAt <= nowMs
}

/** Deck totals for one language at a given clock. [due] only counts unsuspended cards that are due. */
data class ReviewCounts(
    val total: Int = 0,
    val due: Int = 0,
    val suspended: Int = 0,
    val new: Int = 0,
    val learning: Int = 0,
    val review: Int = 0,
)
