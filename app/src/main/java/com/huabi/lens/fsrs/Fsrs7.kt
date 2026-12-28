package com.huabi.lens.fsrs

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Pure Kotlin implementation of the **FSRS-7** memory model (finalized,
 * 34-parameter dual-stability Free Spaced Repetition Scheduler).
 *
 * Version and sources (retrieved 2026-12-28)
 * ------------------------------------------
 *  - Algorithm specification: FSRS-7 section of
 *    https://github.com/open-spaced-repetition/awesome-fsrs/wiki/The-Algorithm
 *    (wiki revision edited 2026-12-06; formulas match fsrs-rs `model_v7.rs`).
 *  - Reference implementation (Rust):
 *    https://github.com/open-spaced-repetition/fsrs-rs
 *    `src/model_v7.rs`, `src/inference_v7.rs`, `src/parameter_clipper_v7.rs`
 *    (reviewed at main commit `696e5d591aa001ef56926ee33ba28939fea9d0db`, 2026-12-28;
 *    ts-fsrs references the compatible `c9562d6`).
 *  - Reference implementation (TypeScript):
 *    https://github.com/open-spaced-repetition/ts-fsrs
 *    `packages/fsrs/src/models/fsrs-7/{algorithm,constants,parameters,model}.ts`
 *    (main commit `9f1fdf4675a2413c17c9a573d7d64ba6e08f2c21`, 2026-12-28).
 *  - Training / default weights:
 *    https://github.com/open-spaced-repetition/srs-benchmark/blob/main/models/fsrs_v7.py
 *    (`FSRS7.init_w`, default parameters `DEFAULT_WEIGHTS`).
 *  - Training harness port referenced by srs-benchmark:
 *    https://github.com/Expertium/fsrs-rs-speed-autoresearch.
 *
 * The math is evaluated in IEEE-754 `Double` precision. ts-fsrs/fsrs-rs use
 * `f32`/`Number` and round newly updated memory states to 8 decimal places;
 * this implementation rounds memory states to 8 decimals like ts-fsrs so the
 * published reference vectors agree to at least four decimal places.
 *
 * Model summary
 * -------------
 * Memory state = (slow stability `S`, fast/short-term stability `S_f`, difficulty `D`).
 *  - New memory: `S = w[G-1]`, `S_f = 0.8 * S`, `D = clamp(w4 - exp(w5*(G-1)) + 1, 1, 10)`.
 *  - Retrievability `R(t)` is a weighted average of a fast curve (driven by
 *    `S_f`, difficulty independent) and a slow curve (driven by `S`, difficulty
 *    scales time), rescaled by `1 - 2e-5` plus `1e-5`.
 *  - Successful review (Hard/Good/Easy): each stability trace is multiplied by
 *    `S_inc >= 1`, computed with the mixed `R` for the slow trace and the raw
 *    fast recall for the fast trace. `a = 7` (slow), `a = 15` (fast).
 *  - Lapse (Again): each trace becomes `min(S, S_fail)`; fast stability is then
 *    capped at `0.8 * S'`.
 *  - Difficulty: `delta = -w6 * (G - 3)`, scaled by `(R + 0.1)` on Again,
 *    damped by `(10 - D) / 9`, then mean-reverted 1% toward `D_init(4)`.
 *  - Interval: numerically solved for `t` where `R(t) = desiredRetention`
 *    (7 bounded Newton iterations in log-time, bisection fallback).
 *
 * This class is immutable and thread-safe. Scheduling policy (learning steps,
 * fuzz, due dates, card phases) lives in [FsrsScheduler].
 *
 * Scope: reference/oracle implementation only. Production scheduling is owned
 * by the native Rust `huabi-core` FSRS-7 engine; this pure-Kotlin package exists
 * to document the algorithm, pin reference vectors with plain JVM tests, and
 * serve as a parity oracle. It is not a runtime fallback or alternate engine.
 */
class Fsrs7(val parameters: Parameters = Parameters.DEFAULT) {

    /**
     * Full result of evaluating the dual-trace forgetting curve at [elapsedDays].
     *
     * [fastRecall] and [slowRecall] are the raw component probabilities;
     * [fastWeight] and [slowWeight] are the unnormalised, time-independent
     * mixture coefficients; [retrievability] is their weighted average after
     * the `(1 - 2e-5) * x + 1e-5` rescale; [derivative] is dR/dt of the
     * rescaled curve.
     */
    data class Curve(
        val fastRecall: Double,
        val slowRecall: Double,
        val fastWeight: Double,
        val slowWeight: Double,
        val retrievability: Double,
        val derivative: Double,
    )

    // Precomputed time-independent curve constants and weights for one state.
    private class PreparedCurve(
        val state: MemoryState,
        val fastDecay: Double,
        val fastScale: Double,
        val slowDecay: Double,
        val slowScale: Double,
        val fastWeight: Double,
        val slowWeight: Double,
    ) {
        val totalWeight: Double = fastWeight + slowWeight
    }

    /** Initial memory state after the very first rating of a new card. */
    fun initialMemory(rating: Rating): MemoryState {
        val w = parameters
        val rawStability = clamp(w[rating.value - 1], S_MIN, S_MAX)
        val rawFast = rawStability * INITIAL_FAST_RATIO
        val rawDifficulty = initialDifficulty(rating)
        return MemoryState(
            stability = clamp(roundTo8(rawStability), S_MIN, S_MAX),
            stabilityFast = clamp(roundTo8(rawFast), S_MIN, S_MAX),
            difficulty = clamp(roundTo8(rawDifficulty), D_MIN, D_MAX),
        )
    }

    /**
     * Raw initial difficulty `D_0(G) = w4 - exp(w5 * (G - 1)) + 1` before the
     * `[1, 10]` clamp. The unclamped value for Easy is also the mean-reversion
     * target used by the difficulty update.
     */
    fun initialDifficulty(rating: Rating): Double {
        val w = parameters
        return w[4] - exp(w[5] * (rating.value - 1)) + 1.0
    }

    /**
     * Evaluates the FSRS-7 dual-trace forgetting curve at [elapsedDays] since
     * the last review. Negative elapsed time is treated as zero, matching
     * fsrs-rs `model_v7.rs` and ts-fsrs.
     */
    fun curve(memory: MemoryState, elapsedDays: Double): Curve {
        require(elapsedDays.isFinite()) { "elapsedDays must be finite; got $elapsedDays" }
        return computeCurve(prepareCurve(memory), max(elapsedDays, 0.0))
    }

    /** Probability of recall after [elapsedDays] at the given memory state. */
    fun retrievability(memory: MemoryState, elapsedDays: Double): Double =
        curve(memory, elapsedDays).retrievability

    /**
     * Applies a review to the memory state.
     *
     * @param memory current memory state, or `null` for a card that has never
     *   been reviewed (which initializes the state from [rating]).
     * @param elapsedDays fractional days since the previous review; ignored for
     *   the first review and clamped to `>= 0`.
     * @param rating the self-grade, mapped to FSRS grade `1..4`.
     * @return the new memory state, rounded to 8 decimals and clamped to the
     *   FSRS-7 stability/difficulty bounds.
     */
    fun nextState(memory: MemoryState?, elapsedDays: Double, rating: Rating): MemoryState {
        require(elapsedDays.isFinite()) { "elapsedDays must be finite; got $elapsedDays" }
        if (memory == null) return initialMemory(rating)

        val days = max(elapsedDays, 0.0)
        val prepared = prepareCurve(memory)
        val mixed = computeCurve(prepared, days)
        val d = prepared.state.difficulty

        val slowStability = nextStabilityFor(
            stability = prepared.state.stability,
            difficulty = d,
            retrievability = mixed.retrievability,
            rating = rating,
            start = SLOW_STABILITY_START,
        )
        var fastStability = nextStabilityFor(
            stability = prepared.state.stabilityFast,
            difficulty = d,
            retrievability = mixed.fastRecall,
            rating = rating,
            start = FAST_STABILITY_START,
        )
        if (rating == Rating.AGAIN) {
            // Post-lapse fast reset: cap fast stability at 80% of post-lapse slow stability.
            fastStability = min(fastStability, slowStability * INITIAL_FAST_RATIO)
        }
        val difficulty = nextDifficulty(prepared.state.difficulty, mixed.retrievability, rating)

        return MemoryState(
            stability = clamp(roundTo8(slowStability), S_MIN, S_MAX),
            stabilityFast = clamp(roundTo8(fastStability), S_MIN, S_MAX),
            difficulty = clamp(roundTo8(difficulty), D_MIN, D_MAX),
        )
    }

    /**
     * Numerical interval in fractional days at which the mixed retrievability
     * of [memory] equals [desiredRetention].
     *
     * Port of `fsrs7_next_interval_scalar_for_state` (fsrs-rs) /
     * `FSRS7Algorithm.next_interval` (ts-fsrs): up to 7 Newton steps on
     * `log(t)` bounded to `[-4, 4]` per step, accepting the result when recall
     * is within `1e-3` of the target, otherwise a 50-step bisection on
     * `[0, max(S, S_f, 1) * 2^k]`. Returns `0.0` for a target at or above
     * `0.9999` (desired retention is clamped to `[0.0001, 0.9999]`).
     */
    fun nextInterval(memory: MemoryState, desiredRetention: DesiredRetention): Double =
        solveNextInterval(prepareCurve(memory), desiredRetention.value)

    /**
     * Convenience interval solve for a single stability value using the
     * symmetric state `(S = stability, S_f = stability, D = 5)`, matching
     * fsrs-rs `next_interval(stability, desired_retention)`.
     */
    fun nextIntervalForStability(
        stability: Double,
        desiredRetention: DesiredRetention = DesiredRetention.DEFAULT,
    ): Double {
        require(stability.isFinite()) { "stability must be finite; got $stability" }
        val s = clamp(stability, S_MIN, S_MAX)
        return nextInterval(MemoryState(s, s, 5.0), desiredRetention)
    }

    /**
     * Scales a memory-state "shape" until its mixed retrievability at
     * [intervalDays] equals [targetRetention], keeping [difficulty] and the
     * fast/slow stability ratio. Used to migrate SM-2-style intervals into
     * FSRS-7 memory states.
     *
     * Port of `scale_memory_state_to_interval_scalar` / `memory_state_from_sm2_scalar`
     * in fsrs-rs `src/model_v7.rs`: 50-iteration bisection over
     * `log(S) in [log(0.0001), log(36500)]`. [targetRetention] must be in `(0, 1)`.
     */
    fun scaleMemoryToInterval(
        intervalDays: Double,
        targetRetention: Double = 0.9,
        difficulty: Double = 5.0,
        shapeStability: Double = 1.0,
        shapeStabilityFast: Double = 0.8,
    ): MemoryState {
        require(intervalDays.isFinite()) { "intervalDays must be finite; got $intervalDays" }
        require(targetRetention.isFinite() && targetRetention > 0.0 && targetRetention < 1.0) {
            "targetRetention must be in (0, 1); got $targetRetention"
        }
        require(difficulty.isFinite()) { "difficulty must be finite; got $difficulty" }
        require(shapeStability.isFinite() && shapeStability > 0.0) {
            "shapeStability must be finite and > 0; got $shapeStability"
        }
        require(shapeStabilityFast.isFinite() && shapeStabilityFast > 0.0) {
            "shapeStabilityFast must be finite and > 0; got $shapeStabilityFast"
        }

        val d = clamp(difficulty, D_MIN, D_MAX)
        val ratio = shapeStabilityFast / shapeStability
        val interval = clamp(max(intervalDays, S_MIN), S_MIN, S_MAX)

        fun stateAt(logStability: Double): MemoryState {
            val stability = clamp(exp(logStability), S_MIN, S_MAX)
            return MemoryState(
                stability = stability,
                stabilityFast = clamp(stability * ratio, S_MIN, S_MAX),
                difficulty = d,
            )
        }

        fun retentionAt(state: MemoryState): Double = retrievability(state, interval)

        var low = ln(S_MIN)
        var high = ln(S_MAX)
        val lowRetention = retentionAt(stateAt(low))
        val highRetention = retentionAt(stateAt(high))
        if (targetRetention <= lowRetention) return stateAt(low)
        if (targetRetention >= highRetention) return stateAt(high)

        repeat(BISECTION_ITERATIONS) {
            val mid = (low + high) * 0.5
            val state = stateAt(mid)
            val retention = retentionAt(state)
            if (abs(retention - targetRetention) <= SCALE_RETENTION_TOLERANCE) return state
            if (retention < targetRetention) {
                low = mid
            } else {
                high = mid
            }
        }
        return stateAt((low + high) * 0.5)
    }

    // ---------------------------------------------------------------- internals

    private fun prepareCurve(memory: MemoryState): PreparedCurve {
        val w = parameters
        val s = clamp(memory.stability, S_MIN, S_MAX)
        val sFast = clamp(memory.stabilityFast, S_MIN, S_MAX)
        val d = clamp(memory.difficulty, D_MIN, D_MAX)
        val clamped = MemoryState(s, sFast, d)

        val fastDecayMagnitude = clamp(w[23] * sFast.pow(w[33] - 0.3), 0.01, 0.95)
        val fastDecay = -fastDecayMagnitude
        val fastFactor = exp(min(ln(w[25]) / fastDecay, 60.0)) - 1.0
        val fastScale = fastFactor / sFast

        val slowDecay = -clamp(w[24], 0.01, 0.95)
        val slowFactor = w[26].pow(1.0 / slowDecay) - 1.0
        val difficultyTimeScale = exp((d - 5.0) * (w[32] - 0.3))
        val slowScale = slowFactor * difficultyTimeScale / s

        val fastWeight = w[27] * sFast.pow(-w[29])
        val slowWeight = w[28] * s.pow(w[30]) * exp((d - 5.0) * (w[31] - 0.5))

        return PreparedCurve(
            state = clamped,
            fastDecay = fastDecay,
            fastScale = fastScale,
            slowDecay = slowDecay,
            slowScale = slowScale,
            fastWeight = fastWeight,
            slowWeight = slowWeight,
        )
    }

    private fun computeCurve(prepared: PreparedCurve, days: Double): Curve {
        val fastBase = 1.0 + prepared.fastScale * days
        val fastRecall = fastBase.pow(prepared.fastDecay)
        val fastDerivative = prepared.fastDecay * fastBase.pow(prepared.fastDecay - 1.0) * prepared.fastScale

        val slowBase = 1.0 + prepared.slowScale * days
        val slowRecall = slowBase.pow(prepared.slowDecay)
        val slowDerivative = prepared.slowDecay * slowBase.pow(prepared.slowDecay - 1.0) * prepared.slowScale

        val total = prepared.totalWeight
        val blend = (prepared.fastWeight * fastRecall + prepared.slowWeight * slowRecall) / total
        return Curve(
            fastRecall = fastRecall,
            slowRecall = slowRecall,
            fastWeight = prepared.fastWeight,
            slowWeight = prepared.slowWeight,
            retrievability = blend * (1.0 - 2e-5) + 1e-5,
            derivative = ((prepared.fastWeight * fastDerivative + prepared.slowWeight * slowDerivative) / total) *
                (1.0 - 2e-5),
        )
    }

    private fun nextStabilityFor(
        stability: Double,
        difficulty: Double,
        retrievability: Double,
        rating: Rating,
        start: Int,
    ): Double {
        val w = parameters
        val fail = w[start + 3] *
            ((stability + 1.0).pow(w[start + 4]) - 1.0) *
            exp((1.0 - retrievability) * w[start + 5])
        val postLapse = min(stability, fail)
        if (rating == Rating.AGAIN) return postLapse

        val hardPenalty = if (rating == Rating.HARD) w[start + 6] else 1.0
        val easyBonus = if (rating == Rating.EASY) w[start + 7] else 1.0
        val increase = exp(w[start] - 1.5) *
            (11.0 - difficulty) *
            stability.pow(-w[start + 1]) *
            (exp((1.0 - retrievability) * w[start + 2]) - 1.0) *
            hardPenalty * easyBonus + 1.0
        return max(postLapse, stability * increase)
    }

    private fun nextDifficulty(difficulty: Double, retrievability: Double, rating: Rating): Double {
        val w = parameters
        var delta = -w[6] * (rating.value - 3)
        if (rating == Rating.AGAIN) delta *= (retrievability + 0.1)
        val damped = difficulty + (10.0 - difficulty) * delta / 9.0
        val reverted = 0.01 * initialDifficulty(Rating.EASY) + 0.99 * damped
        return clamp(reverted, D_MIN, D_MAX)
    }

    private fun solveNextInterval(prepared: PreparedCurve, desiredRetention: Double): Double {
        require(desiredRetention.isFinite() && desiredRetention > 0.0 && desiredRetention < 1.0) {
            "Desired retention must be in (0, 1); got $desiredRetention"
        }
        val target = clamp(desiredRetention, DR_MIN, DR_MAX)
        if (target >= DR_MAX) return 0.0

        val state = prepared.state
        val maxStability = max(state.stability, state.stabilityFast)
        var logT = ln(maxStability)
        for (iteration in 0 until NEWTON_ITERATIONS) {
            logT = clamp(logT, LOG_MIN_T, LOG_S_MAX)
            val t = clamp(exp(logT), MIN_T, S_MAX)
            val c = computeCurve(prepared, t)
            val denominator = min(c.derivative * t, -1e-12)
            val step = clamp((c.retrievability - target) / denominator, -4.0, 4.0)
            logT -= step
            if (!logT.isFinite()) break
        }
        if (logT.isFinite()) {
            val interval = clamp(exp(logT), 0.0, S_MAX)
            val residual = computeCurve(prepared, interval).retrievability - target
            if (residual.isFinite() && abs(residual) <= RETENTION_TOLERANCE) return interval
        }

        // Bisection fallback for saturated or unconverged Newton steps.
        var low = 0.0
        var high = min(max(maxStability, 1.0), S_MAX)
        while (computeCurve(prepared, high).retrievability > target && high < S_MAX) {
            high = min(high * 2.0, S_MAX)
        }
        repeat(BISECTION_ITERATIONS) {
            val mid = (low + high) * 0.5
            if (computeCurve(prepared, mid).retrievability > target) {
                low = mid
            } else {
                high = mid
            }
        }
        return (low + high) * 0.5
    }

    companion object {
        /** Minimum stability in days (fsrs-rs `S_MIN`). */
        const val S_MIN: Double = 0.0001

        /** Maximum stability in days (fsrs-rs `S_MAX`). */
        const val S_MAX: Double = 36500.0

        /** Minimum difficulty (fsrs-rs `D_MIN`). */
        const val D_MIN: Double = 1.0

        /** Maximum difficulty (fsrs-rs `D_MAX`). */
        const val D_MAX: Double = 10.0

        /** Solver minimum desired retention (ts-fsrs `DR_MIN`). */
        const val DR_MIN: Double = 0.0001

        /** Solver maximum desired retention (ts-fsrs `DR_MAX`); targets at or above this return 0. */
        const val DR_MAX: Double = 0.9999

        /** One second in days: smallest time used by the interval solver (ts-fsrs `MIN_T`). */
        const val MIN_T: Double = 1.0 / 86_400.0

        /** Fast stability starts at 80% of slow stability, both on init and as a lapse cap. */
        const val INITIAL_FAST_RATIO: Double = 0.8

        private const val NEWTON_ITERATIONS = 7
        private const val BISECTION_ITERATIONS = 50
        private const val RETENTION_TOLERANCE = 1e-3
        private const val SCALE_RETENTION_TOLERANCE = 1e-6
        private const val SLOW_STABILITY_START = 7
        private const val FAST_STABILITY_START = 15

        private val LOG_MIN_T: Double = ln(MIN_T)
        private val LOG_S_MAX: Double = ln(S_MAX)

        private fun clamp(value: Double, low: Double, high: Double): Double =
            if (value < low) low else if (value > high) high else value

        /** JS `Math.round(x)` for non-negative values (half up). */
        private fun roundTo8(value: Double): Double {
            val scaled = value * 1e8
            return if (scaled.isFinite()) kotlin.math.floor(scaled + 0.5) / 1e8 else value
        }
    }
}
