package com.huabi.lens.fsrs

/**
 * Complete FSRS-7 scheduling state for one card. Immutable plain data.
 *
 * Fields
 * ------
 *  - [cardId]: stable deck identifier (for example `"ja|word"`).
 *  - [state]: lifecycle phase; see [FsrsState].
 *  - [stability], [stabilityFast], [difficulty]: FSRS-7 memory state. All three
 *    are `0.0` for a card that has never been reviewed; after the first review
 *    both stabilities are in `[0.0001, 36500]` days and difficulty is in `[1, 10]`.
 *  - [dueAtMs]: next due instant in epoch milliseconds; a card is due when
 *    `dueAtMs <= nowMs`.
 *  - [lastReviewedAtMs]: epoch ms of the previous review, `null` before the first.
 *  - [lastRating]: grade of the previous review, `null` before the first.
 *  - [reps]: total number of reviews (incremented on every grade).
 *  - [lapses]: number of times a [FsrsState.REVIEW] card was graded Again.
 *  - [learningStep]: zero-based index into the active learning/relearning steps.
 *  - [scheduledDays]: interval in fractional days assigned by the last review
 *    (FSRS-7 schedules fractional days, e.g. `10 / 1440` for a 10-minute step).
 *  - [createdAtMs]: creation timestamp, preserved by reviews.
 *
 * Memory state is immutable value data; due dates use epoch milliseconds and
 * fixed 86,400,000 ms days only, so nothing here depends on timezone or locale.
 */
data class CardState(
    val cardId: String = "",
    val state: FsrsState = FsrsState.NEW,
    val stability: Double = 0.0,
    val stabilityFast: Double = 0.0,
    val difficulty: Double = 0.0,
    val dueAtMs: Long = 0L,
    val lastReviewedAtMs: Long? = null,
    val lastRating: Rating? = null,
    val reps: Int = 0,
    val lapses: Int = 0,
    val learningStep: Int = 0,
    val scheduledDays: Double = 0.0,
    val createdAtMs: Long = 0L,
) {
    init {
        require(stability.isFinite() && stabilityFast.isFinite() && difficulty.isFinite()) {
            "Memory state fields must be finite (stability=$stability, stabilityFast=$stabilityFast, difficulty=$difficulty)"
        }
        val zeroMemory = stability == 0.0 && stabilityFast == 0.0 && difficulty == 0.0
        if (!zeroMemory) {
            require(stability >= Fsrs7.S_MIN && stability <= Fsrs7.S_MAX) {
                "stability must be in [${Fsrs7.S_MIN}, ${Fsrs7.S_MAX}]; got $stability"
            }
            require(stabilityFast >= Fsrs7.S_MIN && stabilityFast <= Fsrs7.S_MAX) {
                "stabilityFast must be in [${Fsrs7.S_MIN}, ${Fsrs7.S_MAX}]; got $stabilityFast"
            }
            require(difficulty >= Fsrs7.D_MIN && difficulty <= Fsrs7.D_MAX) {
                "difficulty must be in [${Fsrs7.D_MIN}, ${Fsrs7.D_MAX}]; got $difficulty"
            }
        }
        require(scheduledDays.isFinite() && scheduledDays >= 0.0) {
            "scheduledDays must be finite and >= 0; got $scheduledDays"
        }
        require(reps >= 0) { "reps must be >= 0; got $reps" }
        require(lapses >= 0) { "lapses must be >= 0; got $lapses" }
        require(learningStep >= 0) { "learningStep must be >= 0; got $learningStep" }
    }

    /** True when the card carries a memory state (i.e. has been reviewed at least once). */
    val hasMemory: Boolean get() = stability != 0.0

    /** Memory state, or `null` for a never-reviewed card. */
    val memoryStateOrNull: MemoryState?
        get() = if (hasMemory) MemoryState(stability, stabilityFast, difficulty) else null

    /** Memory state; only valid after at least one review. */
    val memoryState: MemoryState
        get() = memoryStateOrNull ?: error("Card $cardId has no memory state yet (never reviewed)")

    /** True when the card has never been reviewed in FSRS-7 terms. */
    val isNew: Boolean get() = state == FsrsState.NEW && !hasMemory

    /** True when `dueAtMs <= nowMs` (a card due exactly now is due). */
    fun isDueAt(nowMs: Long): Boolean = dueAtMs <= nowMs

    /**
     * Fractional days elapsed since [lastReviewedAtMs] at [nowMs], clamped to
     * `>= 0`; returns `0.0` before the first review. Uses fixed 86,400,000 ms
     * days on the epoch timeline (timezone-free).
     */
    fun elapsedDaysAt(nowMs: Long): Double {
        val last = lastReviewedAtMs ?: return 0.0
        val deltaMs = nowMs - last
        return if (deltaMs <= 0L) 0.0 else FsrsTime.msToDays(deltaMs)
    }

    /** Fractional days until [dueAtMs] at [nowMs]; negative when overdue. */
    fun daysUntilDue(nowMs: Long): Double =
        (dueAtMs - nowMs).toDouble() / FsrsTime.DAY_MS.toDouble()

    /**
     * Predicted probability of recall at [nowMs] using [parameters], or `0.0`
     * for a never-reviewed card.
     */
    fun retrievabilityAt(nowMs: Long, parameters: Parameters = Parameters.DEFAULT): Double =
        memoryStateOrNull?.let { Fsrs7(parameters).retrievability(it, elapsedDaysAt(nowMs)) } ?: 0.0

    companion object {
        /** Creates a fresh, immediately due [FsrsState.NEW] card. */
        fun new(cardId: String, nowMs: Long): CardState {
            require(cardId.isNotBlank()) { "cardId must not be blank" }
            return CardState(
                cardId = cardId,
                state = FsrsState.NEW,
                dueAtMs = nowMs,
                createdAtMs = nowMs,
            )
        }

        /** Due timestamp for an interval of [intervalDays] from [nowMs], truncating fractional milliseconds. */
        fun dueAt(nowMs: Long, intervalDays: Double): Long = FsrsTime.dueAtMs(nowMs, intervalDays)
    }
}
