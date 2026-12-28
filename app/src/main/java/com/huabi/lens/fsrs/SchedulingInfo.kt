package com.huabi.lens.fsrs

/**
 * Result of grading a card ([FsrsScheduler.review]) or previewing a grade
 * ([FsrsScheduler.preview]).
 *
 *  - [card]: the resulting card state (never mutates the input card).
 *  - [reviewLog]: record of the completed review; `null` for previews.
 *  - [fuzzed]: whether the assigned interval was eligible for fuzzing.
 *
 * Previews have [reviewLog] `== null` and can be identified with [isPreview].
 */
data class SchedulingInfo(
    val card: CardState,
    val reviewLog: ReviewLog? = null,
    val fuzzed: Boolean = false,
) {
    val isPreview: Boolean get() = reviewLog == null

    /** Grade applied, or `null` for a preview. */
    val rating: Rating? get() = reviewLog?.rating

    /** Scheduled interval in fractional days (same as [CardState.scheduledDays]). */
    val intervalDays: Double get() = card.scheduledDays

    /** Next due instant in epoch milliseconds (same as [CardState.dueAtMs]). */
    val dueAtMs: Long get() = card.dueAtMs

    /** Lifecycle state after this scheduling decision. */
    val state: FsrsState get() = card.state

    /** Predicted recall at review time before grading; `null` on a card's first review/preview. */
    val retrievabilityBefore: Double? get() = reviewLog?.retrievabilityBefore
}
