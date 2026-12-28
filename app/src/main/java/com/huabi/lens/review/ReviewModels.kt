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
 * What kind of flashcard a [ReviewCard] is.
 *
 * - [BASIC]: a word/phrase card (front: word, back: gloss). Existing cards
 *   are all basic, which is why it is the default for every new field.
 * - [CLOZE]: a sentence with one or more `{{cN::answer}}` /
 *   `{{cN::answer::hint}}` deletions stored in [ReviewCard.clozeText]. The
 *   markup matches Anki cloze syntax so the same text can be exported later.
 */
enum class ReviewCardKind {
    BASIC,
    CLOZE;

    companion object {
        fun parseOrNull(raw: String?): ReviewCardKind? {
            val text = raw?.trim() ?: return null
            if (text.isEmpty()) return null
            val upper = text.uppercase(Locale.ROOT)
            return values().firstOrNull { it.name == upper }
        }
    }
}

/**
 * One flashcard in the local review deck.
 *
 * [id] is built by `ReviewDeckStore.cardId`: "lang|word" for cards in the
 * default deck (unchanged from single-deck versions) and "lang|deck|word" for
 * cards in a custom deck, so the same word can live in several decks without
 * colliding. [gloss] and [context] may be blank (a card can be scheduled
 * before a gloss is available); quiz generation fills a blank gloss through
 * its injected provider and skips cards that still have none.
 *
 * The deck, kind, cloze text and tags fields all have backward-compatible
 * defaults: decks, JSON written before they existed and every existing
 * constructor call keep working unchanged.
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
    val deckId: String = ReviewDeckStore.DEFAULT_DECK_ID,
    val cardKind: ReviewCardKind = ReviewCardKind.BASIC,
    val clozeText: String = "",
    val tags: List<String> = emptyList(),
    // FSRS-7 memory + schedule state (produced only by the native Rust engine).
    // All default to zero/null-like values so legacy cards and JSON load
    // unchanged; they are populated lazily on the first FSRS review (or
    // migrated from the legacy SM-2 interval).
    val fsrsStability: Double = 0.0,
    val fsrsStabilityFast: Double = 0.0,
    val fsrsDifficulty: Double = 0.0,
    val fsrsLearningStep: Int = 0,
    val fsrsScheduledDays: Double = 0.0,
    val fsrsReps: Int = 0,
    val fsrsLastRating: Int = 0,
) {
    fun isDueAt(nowMs: Long): Boolean =
        !suspended && state != ReviewState.SUSPENDED && dueAt <= nowMs

    /** True when this is a cloze card with at least one usable deletion. */
    val isCloze: Boolean
        get() = cardKind == ReviewCardKind.CLOZE && ClozeSupport.hasCloze(clozeText)

    /** True when the card carries FSRS-7 memory state (stability/slow trace). */
    val hasFsrsMemory: Boolean
        get() = fsrsStability > 0.0
}

/** Deck totals for one language (or one deck) at a given clock. [due] only counts unsuspended cards that are due. */
data class ReviewCounts(
    val total: Int = 0,
    val due: Int = 0,
    val suspended: Int = 0,
    val new: Int = 0,
    val learning: Int = 0,
    val review: Int = 0,
)

/**
 * A named deck inside one language. The default deck always uses id
 * [ReviewDeckStore.DEFAULT_DECK_ID]; custom decks get generated ids and
 * user-chosen names. Decks group cards; scheduling stays per card.
 */
data class ReviewDeck(
    val id: String,
    val lang: String,
    val name: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val isDefault: Boolean get() = id == ReviewDeckStore.DEFAULT_DECK_ID
}

/** A deck together with its card totals at a clock. */
data class ReviewDeckSummary(
    val deck: ReviewDeck,
    val counts: ReviewCounts = ReviewCounts(),
)

/**
 * Result of deleting a deck: the removed deck metadata and every card that
 * was removed with it, so the UI can offer an undo that restores both.
 * [deleted] is false when the deck id was unknown.
 */
data class DeckDeleteResult(
    val deck: ReviewDeck? = null,
    val removedCards: List<ReviewCard> = emptyList(),
) {
    val deleted: Boolean get() = deck != null
}

/** Result of moving cards to another deck: how many moved and how many were skipped (same deck or word already there). */
data class CardMoveResult(
    val moved: Int = 0,
    val skipped: Int = 0,
)
