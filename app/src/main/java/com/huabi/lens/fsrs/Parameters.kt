package com.huabi.lens.fsrs

/**
 * FSRS-7 parameter vector: exactly [SIZE] = 34 weights (`w[0]`..`w[33]`).
 *
 * Layout (zero-based indices, matching fsrs-rs `model_v7.rs` and
 * srs-benchmark `models/fsrs_v7.py`):
 *
 *  - `0..3`   initial slow stability for Again / Hard / Good / Easy
 *  - `4..6`   initial difficulty (`w4 - exp(w5*(G-1)) + 1`) and difficulty step `w6`
 *  - `7..14`  slow-trace stability update: base, S exponent, R multiplier,
 *             lapse multiplier, lapse S exponent, lapse R multiplier,
 *             Hard penalty, Easy bonus
 *  - `15..22` fast-trace stability update (same eight roles)
 *  - `23..33` dual-trace forgetting curve: fast decay base, slow decay, fast
 *             base, slow base, fast weight, slow weight, fast weight S power,
 *             slow weight S power, slow weight D modulation, slow time-scale D
 *             modulation, fast decay S exponent
 *
 * Weights 31, 32 and 33 are stored in the "all-positive" convention used by
 * fsrs-rs/ts-fsrs: the formulas subtract 0.5, 0.3 and 0.3 respectively.
 *
 * Validation and clipping match `clip_fsrs7_parameters` in fsrs-rs
 * (src/parameter_clipper_v7.rs) and ts-fsrs
 * (packages/fsrs/src/models/fsrs-7/parameters.ts):
 *
 *  - every weight is clamped to a per-index box bound;
 *  - `w0 <= w1 <= w2 <= w3` (initial stability non-decreasing in rating);
 *  - `w26 >= max(w25, 0.5)` (slow curve base >= fast curve base, floor 0.5).
 *
 * Use [Parameters.of] with `clip = true` to adapt a custom or trained vector,
 * or `clip = false` (default) to require the vector to already be in bounds.
 *
 * Sources:
 *  - https://github.com/open-spaced-repetition/fsrs-rs (src/parameter_clipper_v7.rs)
 *  - https://github.com/open-spaced-repetition/ts-fsrs (packages/fsrs/src/models/fsrs-7/constants.ts)
 *  - https://github.com/open-spaced-repetition/srs-benchmark/blob/main/models/fsrs_v7.py
 */
@ConsistentCopyVisibility
data class Parameters private constructor(val weights: List<Double>) {

    val size: Int get() = weights.size

    operator fun get(index: Int): Double = weights[index]

    fun toDoubleArray(): DoubleArray = weights.toDoubleArray()

    companion object {
        const val SIZE: Int = 34

        /** Default FSRS-7 weights (`init_w` in srs-benchmark `models/fsrs_v7.py`, fsrs-rs `DEFAULT_PARAMETERS`). */
        val DEFAULT_WEIGHTS: List<Double> = listOf(
            0.1104, 2.2395, 3.9221, 11.7841,
            6.1686, 0.6457, 3.6807,
            1.9795, 0.0, 1.3826, 0.7024, 0.5999, 0.8146, 0.6398, 1.0,
            1.3207, 0.6707, 3.8668, 0.4416, 0.0934, 1.8631, 0.6162, 1.0869,
            0.1567, 0.0801, 0.2421, 0.9464, 0.1433, 0.7145,
            0.0, 0.5667, 0.3734, 0.5333, 0.3048,
        )

        /** Shared immutable default FSRS-7 parameters. */
        val DEFAULT: Parameters = Parameters(DEFAULT_WEIGHTS)

        // fsrs-rs parameter_clipper_v7.rs box bounds. Index 0 upper is INIT_S_MAX / 2 = 50.
        private val LOWER_BOUNDS: DoubleArray = doubleArrayOf(
            // 0..3 initial stability
            0.0001, 0.0001, 0.0001, 0.0001,
            // 4..6 difficulty
            1.0, 0.001, 0.1,
            // 7..14 slow stability update
            0.0, 0.0, 0.3, 0.01, 0.1, 0.0, 0.0, 1.0,
            // 15..22 fast stability update
            0.0, 0.0, 0.5, 0.001, 0.001, 0.0, 0.0, 1.0,
            // 23..33 forgetting curve
            0.01, 0.01, 0.2, 0.5, 0.01, 0.1, 0.0, 0.1, 0.0, 0.0, 0.0,
        )

        private val UPPER_BOUNDS: DoubleArray = doubleArrayOf(
            // 0..3 initial stability
            50.0, 100.0, 100.0, 100.0,
            // 4..6 difficulty
            10.0, 4.0, 4.0,
            // 7..14 slow stability update
            4.0, 1.2, 3.0, 1.5, 1.0, 3.5, 1.0, 7.0,
            // 15..22 fast stability update
            4.0, 2.0, 6.0, 1.5, 1.0, 5.0, 1.0, 7.0,
            // 23..33 forgetting curve
            0.25, 0.95, 0.85, 0.99, 1.0, 1.0, 0.9, 1.1, 1.0, 0.6, 0.6,
        )

        init {
            require(LOWER_BOUNDS.size == SIZE && UPPER_BOUNDS.size == SIZE) {
                "FSRS-7 parameter bound tables must have $SIZE entries"
            }
        }

        /**
         * Parses a parameters vector.
         *
         * @param clip when `true`, box-clamps each weight and enforces the
         *   cross-parameter monotonicity rules (fsrs-rs/ts-fsrs behavior).
         *   When `false`, every weight must already satisfy the bounds.
         * @throws IllegalArgumentException if the size is not [SIZE], a value is
         *   non-finite, or (with `clip = false`) a value is out of bounds.
         */
        fun of(weights: List<Double>, clip: Boolean = false): Parameters {
            require(weights.size == SIZE) {
                "FSRS-7 requires exactly $SIZE weights; got ${weights.size}"
            }
            require(weights.all { it.isFinite() }) { "FSRS-7 weights must all be finite" }
            val prepared = if (clip) clip(weights) else weights.also { validate(it) }
            return Parameters(prepared.toList())
        }

        /** Convenience overload for callers holding a `DoubleArray`. */
        fun of(weights: DoubleArray, clip: Boolean = false): Parameters = of(weights.toList(), clip)

        /**
         * Returns a copy of [weights] clamped to FSRS-7 bounds, including the
         * cross-parameter rules `w0 <= w1 <= w2 <= w3` and `w26 >= max(w25, 0.5)`.
         * Matches fsrs-rs `clip_fsrs7_parameters` / ts-fsrs `clipFSRS7Parameters`.
         */
        fun clip(weights: List<Double>): List<Double> {
            require(weights.size == SIZE) {
                "FSRS-7 requires exactly $SIZE weights; got ${weights.size}"
            }
            require(weights.all { it.isFinite() }) { "FSRS-7 weights must all be finite" }
            val out = DoubleArray(SIZE)
            for (index in 0 until SIZE) {
                val low = when (index) {
                    1, 2, 3 -> maxOf(LOWER_BOUNDS[index], out[index - 1])
                    26 -> maxOf(LOWER_BOUNDS[index], out[25])
                    else -> LOWER_BOUNDS[index]
                }
                out[index] = weights[index].coerceIn(low, UPPER_BOUNDS[index])
            }
            return out.toList()
        }

        /**
         * Throws [IllegalArgumentException] with the offending index when
         * [weights] is not a valid in-bounds FSRS-7 parameter vector.
         */
        fun validate(weights: List<Double>) {
            require(weights.size == SIZE) {
                "FSRS-7 requires exactly $SIZE weights; got ${weights.size}"
            }
            for (index in 0 until SIZE) {
                val value = weights[index]
                require(value.isFinite()) { "FSRS-7 weight w[$index] must be finite; got $value" }
                val low = when (index) {
                    1, 2, 3 -> maxOf(LOWER_BOUNDS[index], weights[index - 1])
                    26 -> maxOf(LOWER_BOUNDS[index], weights[25])
                    else -> LOWER_BOUNDS[index]
                }
                val high = UPPER_BOUNDS[index]
                require(value >= low && value <= high) {
                    "FSRS-7 weight w[$index]=$value is outside the allowed range [$low, $high]"
                }
            }
        }

        /** True when [weights] has [SIZE] finite weights that satisfy [validate]. */
        fun isValid(weights: List<Double>): Boolean =
            weights.size == SIZE && runCatching { validate(weights) }.isSuccess
    }
}
