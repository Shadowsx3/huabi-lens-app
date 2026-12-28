package com.huabi.lens.fsrs

/**
 * FSRS-7 memory state for a card that has been reviewed at least once.
 *
 * FSRS-7 (the finalized 34-parameter dual-stability model) stores three
 * numbers instead of the older single-stability DSR state:
 *
 *  - [stability]: slow / long-term stability in days (the `stability` field of
 *    fsrs-rs `MemoryState` and ts-fsrs `stability`);
 *  - [stabilityFast]: fast / short-term stability in days (`stability_fast` /
 *    `stabilityFast`), which drives same-day and sub-day recall;
 *  - [difficulty]: difficulty `D` in `[1, 10]`.
 *
 * A never-reviewed card has no memory state; [CardState] represents that with
 * zero values and [CardState.memoryStateOrNull] returns `null`.
 *
 * Valid bounds: stability values in `[0.0001, 36500]`, difficulty in `[1, 10]`
 * (fsrs-rs `S_MIN`/`S_MAX`/`D_MIN`/`D_MAX`).
 */
data class MemoryState(
    val stability: Double,
    val stabilityFast: Double,
    val difficulty: Double,
) {
    init {
        require(stability.isFinite() && stabilityFast.isFinite() && difficulty.isFinite()) {
            "Memory state values must be finite (stability=$stability, stabilityFast=$stabilityFast, difficulty=$difficulty)"
        }
        require(stability >= Fsrs7.S_MIN && stability <= Fsrs7.S_MAX) {
            "Stability must be in [${Fsrs7.S_MIN}, ${Fsrs7.S_MAX}]; got $stability"
        }
        require(stabilityFast >= Fsrs7.S_MIN && stabilityFast <= Fsrs7.S_MAX) {
            "Fast stability must be in [${Fsrs7.S_MIN}, ${Fsrs7.S_MAX}]; got $stabilityFast"
        }
        require(difficulty >= Fsrs7.D_MIN && difficulty <= Fsrs7.D_MAX) {
            "Difficulty must be in [${Fsrs7.D_MIN}, ${Fsrs7.D_MAX}]; got $difficulty"
        }
    }
}
