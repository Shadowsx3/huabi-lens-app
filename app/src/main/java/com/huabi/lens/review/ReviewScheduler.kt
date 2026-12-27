package com.huabi.lens.review

/**
 * Pure, deterministic SM-2-style scheduler for review cards. No Android or
 * clock dependency: every rule takes [nowMs] explicitly and returns a new
 * [ReviewCard] (the input is never mutated).
 *
 * Exact rules
 * -----------
 * Constants: DAY_MS = 86,400,000 ms, MINUTE_MS = 60,000 ms, ease starts at
 * 2.5 and is always clamped to 1.3..3.0, intervalDays is always clamped to
 * 0..365. A card is in its "first review" (learning phase) while
 * repetitions == 0.
 *
 * AGAIN
 *  - ease - 0.20 (floor 1.3)
 *  - repetitions = 0, lapses + 1
 *  - intervalDays = 0, dueAt = now + 10 minutes
 *  - state = RELEARNING when the card was REVIEW or RELEARNING, otherwise LEARNING
 *
 * HARD
 *  - ease - 0.15 (floor 1.3)
 *  - first review (repetitions == 0): intervalDays = 0, dueAt = now + 10 minutes,
 *    repetitions stays 0, state = RELEARNING if it was RELEARNING else LEARNING
 *  - later: intervalDays = max(1.0, intervalDays * 1.2), repetitions + 1,
 *    state = REVIEW, dueAt = now + intervalDays * DAY_MS
 *
 * GOOD
 *  - ease unchanged
 *  - first review: intervalDays = 1, repetitions + 1, state = REVIEW,
 *    dueAt = now + 1 day
 *  - later: intervalDays = max(1.0, intervalDays * ease), repetitions + 1,
 *    state = REVIEW, dueAt = now + intervalDays * DAY_MS
 *
 * EASY
 *  - ease + 0.15 (ceiling 3.0)
 *  - first review: intervalDays = 1 (same as GOOD, the ease bump pays off on
 *    later reviews), repetitions + 1, state = REVIEW, dueAt = now + 1 day
 *  - later: intervalDays = max(1.0, intervalDays * ease * 1.3), repetitions + 1,
 *    state = REVIEW, dueAt = now + intervalDays * DAY_MS
 *
 * Every grade sets lastReviewedAt = now, lastGrade = grade and updatedAt = now.
 * dueAt for day intervals is now + round(intervalDays * DAY_MS), where the
 * interval is computed in floating point and stored rounded to Float.
 *
 * Suspension
 * ----------
 * [suspend] sets suspended = true, state = SUSPENDED and remembers the previous
 * state in suspendedFrom; the due date and all scheduling fields are kept.
 * [unsuspend] restores suspendedFrom and clears suspended. Grading a suspended
 * card is a no-op that returns the card unchanged.
 */
object ReviewScheduler {

    const val MINUTE_MS = 60_000L
    const val DAY_MS = 24L * 60L * 60L * 1000L

    const val INITIAL_EASE = 2.5f
    const val MIN_EASE = 1.3f
    const val MAX_EASE = 3.0f

    const val EASE_AGAIN_DELTA = -0.20f
    const val EASE_HARD_DELTA = -0.15f
    const val EASE_EASY_DELTA = 0.15f

    /** Learning step for AGAIN and for HARD while the card is still in its first review. */
    const val LEARNING_STEP_MS = 10L * MINUTE_MS

    const val GRADUATING_INTERVAL_DAYS = 1.0f
    const val EASY_FIRST_INTERVAL_DAYS = 1.0f
    const val HARD_MULTIPLIER = 1.2f
    const val EASY_BONUS = 1.3f
    const val MAX_INTERVAL_DAYS = 365.0f

    const val MAX_REPETITIONS = 1_000_000
    const val MAX_LAPSES = 1_000_000

    /** True when [card] is unsuspended and its due time has arrived. */
    fun isDue(card: ReviewCard, nowMs: Long): Boolean = card.isDueAt(nowMs)

    fun clampEase(raw: Float): Float =
        if (!raw.isFinite()) INITIAL_EASE else raw.coerceIn(MIN_EASE, MAX_EASE)

    fun clampInterval(raw: Float): Float =
        if (!raw.isFinite()) 0f else raw.coerceIn(0f, MAX_INTERVAL_DAYS)

    /** Applies [grade] to [card] at [nowMs] and returns the rescheduled copy. */
    fun grade(card: ReviewCard, grade: ReviewGrade, nowMs: Long): ReviewCard {
        if (card.suspended || card.state == ReviewState.SUSPENDED) return card
        val now = nowMs.coerceAtLeast(0L)
        val ease = clampEase(card.ease)
        val repetitions = card.repetitions.coerceIn(0, MAX_REPETITIONS)
        val lapses = card.lapses.coerceIn(0, MAX_LAPSES)
        val interval = clampInterval(card.intervalDays)
        val wasReviewing = card.state == ReviewState.REVIEW || card.state == ReviewState.RELEARNING
        val base = card.copy(ease = ease, repetitions = repetitions, lapses = lapses, intervalDays = interval)
        return when (grade) {
            ReviewGrade.AGAIN -> {
                val nextLapses = (lapses + 1).coerceAtMost(MAX_LAPSES)
                val nextState = if (wasReviewing) ReviewState.RELEARNING else ReviewState.LEARNING
                base.copy(
                    ease = clampEase(ease + EASE_AGAIN_DELTA),
                    repetitions = 0,
                    lapses = nextLapses,
                    intervalDays = 0f,
                    state = nextState,
                    dueAt = now + LEARNING_STEP_MS,
                ).reviewed(grade, now)
            }

            ReviewGrade.HARD -> {
                val nextEase = clampEase(ease + EASE_HARD_DELTA)
                if (repetitions == 0) {
                    val nextState =
                        if (card.state == ReviewState.RELEARNING) ReviewState.RELEARNING else ReviewState.LEARNING
                    base.copy(
                        ease = nextEase,
                        repetitions = 0,
                        intervalDays = 0f,
                        state = nextState,
                        dueAt = now + LEARNING_STEP_MS,
                    ).reviewed(grade, now)
                } else {
                    val days = clampInterval(maxOf(1.0f, interval * HARD_MULTIPLIER))
                    base.copy(
                        ease = nextEase,
                        repetitions = (repetitions + 1).coerceAtMost(MAX_REPETITIONS),
                        intervalDays = days,
                        state = ReviewState.REVIEW,
                        dueAt = dueFrom(now, days),
                    ).reviewed(grade, now)
                }
            }

            ReviewGrade.GOOD -> {
                val days = if (repetitions == 0) {
                    clampInterval(GRADUATING_INTERVAL_DAYS)
                } else {
                    clampInterval(maxOf(1.0f, interval * ease))
                }
                base.copy(
                    repetitions = (repetitions + 1).coerceAtMost(MAX_REPETITIONS),
                    intervalDays = days,
                    state = ReviewState.REVIEW,
                    dueAt = dueFrom(now, days),
                ).reviewed(grade, now)
            }

            ReviewGrade.EASY -> {
                val nextEase = clampEase(ease + EASE_EASY_DELTA)
                val days = if (repetitions == 0) {
                    clampInterval(EASY_FIRST_INTERVAL_DAYS)
                } else {
                    clampInterval(maxOf(1.0f, interval * ease * EASY_BONUS))
                }
                base.copy(
                    ease = nextEase,
                    repetitions = (repetitions + 1).coerceAtMost(MAX_REPETITIONS),
                    intervalDays = days,
                    state = ReviewState.REVIEW,
                    dueAt = dueFrom(now, days),
                ).reviewed(grade, now)
            }
        }
    }

    /** Due time for a whole-day interval anchored at [now]. */
    fun dueFrom(now: Long, intervalDays: Float): Long =
        now + Math.round(clampInterval(intervalDays).toDouble() * DAY_MS.toDouble())

    /** Parks [card] without losing its schedule; grading is disabled until [unsuspend]. */
    fun suspend(card: ReviewCard, nowMs: Long): ReviewCard {
        if (card.suspended) return card
        val previous = if (card.state == ReviewState.SUSPENDED) ReviewState.NEW else card.state
        return card.copy(
            suspended = true,
            state = ReviewState.SUSPENDED,
            suspendedFrom = previous,
            updatedAt = maxOf(card.updatedAt, nowMs.coerceAtLeast(0L)),
        )
    }

    /** Restores a suspended [card]; the due date is left untouched so an overdue card stays due. */
    fun unsuspend(card: ReviewCard, nowMs: Long): ReviewCard {
        if (!card.suspended && card.state != ReviewState.SUSPENDED) return card
        val restored = card.suspendedFrom
            ?: if (card.repetitions > 0) ReviewState.REVIEW else ReviewState.NEW
        return card.copy(
            suspended = false,
            state = if (restored == ReviewState.SUSPENDED) ReviewState.NEW else restored,
            suspendedFrom = null,
            updatedAt = maxOf(card.updatedAt, nowMs.coerceAtLeast(0L)),
        )
    }

    private fun ReviewCard.reviewed(grade: ReviewGrade, now: Long): ReviewCard = copy(
        lastReviewedAt = now,
        lastGrade = grade,
        updatedAt = now,
        suspendedFrom = null,
    )
}
