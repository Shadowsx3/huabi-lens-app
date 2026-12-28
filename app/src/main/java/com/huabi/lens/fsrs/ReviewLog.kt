package com.huabi.lens.fsrs

/**
 * Immutable record of one completed review, suitable for persistence, export,
 * undo/rollback diagnostics, and later parameter optimization.
 *
 * [elapsedDays] and [scheduledDays] are fractional FSRS-7 days. The `*Before`
 * fields snapshot the card before grading (all zero / `null` for the first
 * review); `retrievabilityBefore` is `null` on that first review because no
 * memory state existed yet. [fuzzed] is true when fuzzing was enabled and the
 * assigned interval's group was eligible for fuzz (pre-fuzz policy interval
 * `>= 2.5` days).
 */
data class ReviewLog(
    val cardId: String,
    val rating: Rating,
    val reviewedAtMs: Long,
    val elapsedDays: Double,
    val scheduledDays: Double,
    val stateBefore: FsrsState,
    val stateAfter: FsrsState,
    val learningStepBefore: Int,
    val learningStepAfter: Int,
    val stabilityBefore: Double,
    val stabilityFastBefore: Double,
    val difficultyBefore: Double,
    val stabilityAfter: Double,
    val stabilityFastAfter: Double,
    val difficultyAfter: Double,
    val retrievabilityBefore: Double? = null,
    val fuzzed: Boolean = false,
) {
    init {
        require(elapsedDays.isFinite() && elapsedDays >= 0.0) {
            "elapsedDays must be finite and >= 0; got $elapsedDays"
        }
        require(scheduledDays.isFinite() && scheduledDays >= 0.0) {
            "scheduledDays must be finite and >= 0; got $scheduledDays"
        }
        require(learningStepBefore >= 0 && learningStepAfter >= 0) {
            "learning steps must be >= 0"
        }
        require(
            stabilityBefore.isFinite() && stabilityFastBefore.isFinite() && difficultyBefore.isFinite() &&
                stabilityAfter.isFinite() && stabilityFastAfter.isFinite() && difficultyAfter.isFinite(),
        ) { "Memory state fields must be finite" }
        if (retrievabilityBefore != null) {
            require(retrievabilityBefore.isFinite()) { "retrievabilityBefore must be finite when present" }
        }
    }

    /** Due instant assigned by this review: `reviewedAtMs + trunc(scheduledDays * 86,400,000)`. */
    val dueAtMs: Long get() = FsrsTime.dueAtMs(reviewedAtMs, scheduledDays)

    /** True when this review was a lapse: grading a REVIEW card Again. */
    val isLapse: Boolean get() = stateBefore == FsrsState.REVIEW && rating == Rating.AGAIN
}
