//! **FSRS-7** memory model, scheduler and weight optimizer (pure Rust, `std` only).
//!
//! This module is the single authoritative FSRS implementation used by Huabi
//! Lens at runtime. It is compiled into `libhuabi_core` and called through
//! `com.huabi.lens.nativebridge.FsrsNative`; there is no Kotlin/JVM scheduling
//! engine. The Kotlin classes under `com.huabi.lens.fsrs` are plain data
//! models (plus unit-test oracles) that `FsrsNative` maps onto this engine.
//!
//! # Version and sources (retrieved 2026-12-28)
//!
//! Finalized **FSRS-7**, the 34-parameter dual-stability model (slow
//! stability `S`, fast/short-term stability `S_f`, difficulty `D`, fractional
//! days):
//!
//! * Algorithm specification: FSRS-7 section of
//!   <https://github.com/open-spaced-repetition/awesome-fsrs/wiki/The-Algorithm>.
//! * Rust reference (`fsrs-rs` @ `696e5d591aa001ef56926ee33ba28939fea9d0db`):
//!   `src/model_v7.rs`, `src/inference_v7.rs`, `src/parameter_clipper_v7.rs`.
//! * TypeScript reference (`ts-fsrs` @ `9f1fdf4675a2413c17c9a573d7d64ba6e08f2c21`):
//!   `packages/fsrs/src/models/fsrs-7/{algorithm,constants,parameters,model}.ts`
//!   and `packages/fsrs/src/scheduler/default-scheduler.ts` plus its
//!   `learning-steps`, `fuzzing`, `monotonic-interval` and `maximum-interval`
//!   middleware.
//! * Official default weights and training objective (`srs-benchmark` @
//!   `57c0b0700c8a63cc7b68ffb9c8270271db8fd021`): `models/fsrs_v7.py`
//!   (`FSRS7.init_w`, `FSRS7ParameterClipper`, L2 prior sigmas), ported from
//!   <https://github.com/Expertium/fsrs-rs-speed-autoresearch>.
//!
//! The formulas are evaluated in IEEE-754 `f64` (the reference uses `f32` in
//! `fsrs-rs`; `ts-fsrs` uses JS numbers). Updated memory states are rounded to
//! 8 decimals (half up) exactly like `ts-fsrs` `roundTo(…, 8)` so the
//! published reference vectors agree.
//!
//! # Model summary
//!
//! * Memory state: `(stability, stability_fast, difficulty)`, all zero on a
//!   never-reviewed card.
//! * First rating `G in 1..=4`: `S = clamp(w[G-1], S_MIN, S_MAX)`,
//!   `S_f = 0.8 * S`, `D = clamp(w[4] - exp(w[5]*(G-1)) + 1, 1, 10)`.
//! * Retrievability `R(t)` is a weighted mixture of a fast curve driven by
//!   `S_f` (difficulty independent) and a slow curve driven by `S`
//!   (difficulty scales time), rescaled by `(1 - 2e-5) * x + 1e-5`.
//! * Successful review (Hard/Good/Easy): each stability trace becomes
//!   `max(post_lapse, S * S_inc)` with `S_inc >= 1`; the slow trace uses the
//!   mixed `R`, the fast trace uses the raw fast-component recall `r1`.
//! * Lapse (Again): each trace becomes `min(S, S_fail)`; the fast trace is
//!   then capped at `0.8 * S'_slow`.
//! * Difficulty: `delta = -w[6] * (G - 3)`, scaled by `(R + 0.1)` on Again,
//!   damped by `(10 - D) / 9`, then mean-reverted 1% toward raw `D0(4)`.
//! * Interval: numerical root of `R(t) = desiredRetention` (7 bounded Newton
//!   steps on `log t`, 50-step bisection fallback).
//!
//! # Scheduler policy
//!
//! Mirrors `ts-fsrs` `DefaultScheduler` for FSRS-7: learning steps `[1m, 10m]`,
//! relearning steps `[10m]`, graduating interval `1.0` day, model override on,
//! fuzzing off by default, maximum interval `36_500` days. Time is fixed
//! 86,400,000 ms epoch days; no calendar or timezone is consulted.
//!
//! # Errors, never fallbacks
//!
//! Invalid parameters, invalid card data and invalid desired retention return
//! explicit `Err` values (which the JNI layer turns into Java exceptions).
//! The weight optimizer explicitly reports `InsufficientData` when there is
//! not enough review history; it never invents a weight set. Its initial
//! parameter set is the official default vector [`DEFAULT_WEIGHTS`].

use std::fmt;

/// Number of FSRS-7 weights.
pub const PARAM_LEN: usize = 34;

/// Minimum stability in days (`fsrs-rs` `S_MIN`).
pub const S_MIN: f64 = 0.0001;
/// Maximum stability in days (`fsrs-rs` `S_MAX`).
pub const S_MAX: f64 = 36500.0;
/// Minimum difficulty.
pub const D_MIN: f64 = 1.0;
/// Maximum difficulty.
pub const D_MAX: f64 = 10.0;
/// Minimum desired retention accepted by the interval solver.
pub const DR_MIN: f64 = 0.0001;
/// Maximum desired retention accepted by the interval solver; at or above this
/// value the solved interval is `0.0` (matching `fsrs-rs` / `ts-fsrs`).
pub const DR_MAX: f64 = 0.9999;
/// Smallest time used by the Newton solver: one second in days.
pub const MIN_T: f64 = 1.0 / 86400.0;
/// Fast stability starts at 80% of slow stability, on init and after a lapse.
pub const INITIAL_FAST_RATIO: f64 = 0.8;
/// Fixed-length day in milliseconds; timezone-free epoch arithmetic.
pub const DAY_MS: i64 = 86_400_000;
/// One minute in milliseconds.
pub const MINUTE_MS: i64 = 60_000;
/// Fuzzing is never applied below 2.5 days.
pub const FUZZ_MIN_INTERVAL_DAYS: f64 = 2.5;
/// `ts-fsrs` default fuzz bands `(start, end, factor)` in days.
pub const FUZZ_RANGES: [(f64, f64, f64); 3] = [
    (2.5, 7.0, 0.15),
    (7.0, 20.0, 0.10),
    (20.0, f64::INFINITY, 0.05),
];

/// Official optimized default FSRS-7 weights (34 values).
///
/// Source: `srs-benchmark/models/fsrs_v7.py` `FSRS7.init_w` (identical to
/// `fsrs-rs` `inference_v7.rs` `DEFAULT_PARAMETERS` and `ts-fsrs`
/// `FSRS7_DEFAULT_WEIGHTS`). This is the initial parameter set for scheduling
/// and for the optimizer, not a fallback.
///
/// Layout: `0..3` initial slow stability per grade; `4..6` initial difficulty
/// and difficulty step; `7..14` slow-trace update (base, S exponent, R
/// multiplier, lapse multiplier, lapse S exponent, lapse R multiplier, Hard
/// penalty, Easy bonus); `15..22` fast-trace update (same roles); `23..33`
/// dual-trace forgetting curve (fast decay base, slow decay, fast base, slow
/// base, fast weight, slow weight, fast weight S power, slow weight S power,
/// slow weight D modulation, slow timescale D modulation, fast decay S
/// exponent).
pub const DEFAULT_WEIGHTS: [f64; PARAM_LEN] = [
    0.1104, 2.2395, 3.9221, 11.7841, // 0..3 initial slow stability
    6.1686, 0.6457, 3.6807, // 4..6 difficulty
    1.9795, 0.0, 1.3826, 0.7024, 0.5999, 0.8146, 0.6398, 1.0, // 7..14 slow trace
    1.3207, 0.6707, 3.8668, 0.4416, 0.0934, 1.8631, 0.6162, 1.0869, // 15..22 fast trace
    0.1567, 0.0801, 0.2421, 0.9464, 0.1433, 0.7145, // 23..28 curve
    0.0, 0.5667, 0.3734, 0.5333, 0.3048, // 29..33 curve
];

/// Per-index lower box bounds (`fsrs-rs` `parameter_clipper_v7.rs` /
/// `srs-benchmark` `FSRS7ParameterClipper._CLIP_LO`).
pub const LOWER_BOUNDS: [f64; PARAM_LEN] = [
    0.0001, 0.0001, 0.0001, 0.0001, // 0..3
    1.0, 0.001, 0.1, // 4..6
    0.0, 0.0, 0.3, 0.01, 0.1, 0.0, 0.0, 1.0, // 7..14
    0.0, 0.0, 0.5, 0.001, 0.001, 0.0, 0.0, 1.0, // 15..22
    0.01, 0.01, 0.2, 0.5, 0.01, 0.1, 0.0, 0.1, 0.0, 0.0, 0.0, // 23..33
];

/// Per-index upper box bounds (`FSRS7ParameterClipper._CLIP_HI`).
///
/// Index 0 upper is `INIT_S_MAX / 2 = 50.0` (`INIT_S_MAX` is `100.0`).
/// Cross-parameter constraints applied after the box clamp: `w0 <= w1 <= w2
/// <= w3` and `w26 >= max(w25, 0.5)`.
pub const UPPER_BOUNDS: [f64; PARAM_LEN] = [
    50.0, 100.0, 100.0, 100.0, // 0..3
    10.0, 4.0, 4.0, // 4..6
    4.0, 1.2, 3.0, 1.5, 1.0, 3.5, 1.0, 7.0, // 7..14
    4.0, 2.0, 6.0, 1.5, 1.0, 5.0, 1.0, 7.0, // 15..22
    0.25, 0.95, 0.85, 0.99, 1.0, 1.0, 0.9, 1.1, 1.0, 0.6, 0.6, // 23..33
];

/// L2 prior sigmas from `srs-benchmark/models/fsrs_v7.py`
/// (`FSRS7._l2_sigma`; `9999.0` for `0..3` means effectively no prior on the
/// initial stabilities). Used by the optimizer's regularizer.
pub const L2_SIGMAS: [f64; PARAM_LEN] = [
    9999.0, 9999.0, 9999.0, 9999.0, // 0..3
    0.523, 0.2528, 0.4329, // 4..6
    0.2966, 0.2139, 0.2889, 0.1862, 0.175, 0.3812, 0.3013, 0.9104, // 7..14
    0.3234, 0.2448, 0.3273, 0.1842, 0.1735, 0.4608, 0.311, 0.864, // 15..22
    0.0418, 0.2596, 0.0798, 0.0682, 0.1282, 0.1397, 0.1407, 0.1489, 0.2, 0.15, 0.15, // 23..33
];

/// Result type for FSRS operations. Errors are human-readable messages that
/// the JNI layer surfaces as `IllegalArgumentException`.
pub type FsrsResult<T> = Result<T, String>;

/// Self-grade for a review; numeric value is the FSRS grade `G` (`1..=4`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
#[repr(i32)]
pub enum Rating {
    Again = 1,
    Hard = 2,
    Good = 3,
    Easy = 4,
}

impl Rating {
    /// All grades in scheduling order.
    pub const ALL: [Rating; 4] = [Rating::Again, Rating::Hard, Rating::Good, Rating::Easy];

    /// Parses an FSRS grade in `1..=4`; `None` otherwise.
    pub fn from_value(value: i32) -> Option<Rating> {
        match value {
            1 => Some(Rating::Again),
            2 => Some(Rating::Hard),
            3 => Some(Rating::Good),
            4 => Some(Rating::Easy),
            _ => None,
        }
    }

    /// FSRS grade `1..=4`.
    pub fn value(self) -> i32 {
        self as i32
    }

    /// Zero-based index `0..=3` (grade - 1).
    pub fn index(self) -> usize {
        self as usize - 1
    }
}

/// Lifecycle phase of a card. Numeric codes match the stored protocol
/// (`0 = New`, `1 = Learning`, `2 = Review`, `3 = Relearning`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(i32)]
pub enum FsrsState {
    New = 0,
    Learning = 1,
    Review = 2,
    Relearning = 3,
}

impl FsrsState {
    /// Parses a protocol state code `0..=3`.
    pub fn from_code(code: i32) -> Option<FsrsState> {
        match code {
            0 => Some(FsrsState::New),
            1 => Some(FsrsState::Learning),
            2 => Some(FsrsState::Review),
            3 => Some(FsrsState::Relearning),
            _ => None,
        }
    }

    /// Protocol state code `0..=3`.
    pub fn code(self) -> i32 {
        self as i32
    }
}

// ---------------------------------------------------------------------------
// Parameters
// ---------------------------------------------------------------------------

/// Validated FSRS-7 parameter vector (34 finite, in-bounds weights).
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Parameters {
    weights: [f64; PARAM_LEN],
}

impl Default for Parameters {
    /// The official optimized default parameter set [`DEFAULT_WEIGHTS`].
    fn default() -> Self {
        Parameters {
            weights: DEFAULT_WEIGHTS,
        }
    }
}

impl Parameters {
    /// Official default parameter set.
    pub fn official() -> Self {
        Parameters::default()
    }

    /// Builds parameters from a slice.
    ///
    /// * `clip == false`: every weight must already be finite and in bounds,
    ///   including `w0 <= w1 <= w2 <= w3` and `w26 >= max(w25, 0.5)`.
    /// * `clip == true`: weights are clamped to the bounds and cross-parameter
    ///   rules (the vector must still contain exactly 34 finite values).
    pub fn from_weights(weights: &[f64], clip: bool) -> FsrsResult<Parameters> {
        if weights.len() != PARAM_LEN {
            return Err(format!(
                "FSRS-7 requires exactly {PARAM_LEN} weights; got {}",
                weights.len()
            ));
        }
        if weights.iter().any(|v| !v.is_finite()) {
            return Err("FSRS-7 weights must all be finite".to_string());
        }
        let mut arr = [0.0f64; PARAM_LEN];
        arr.copy_from_slice(weights);
        let prepared = if clip {
            clip_array(&arr)
        } else {
            validate_array(&arr)?;
            arr
        };
        Ok(Parameters { weights: prepared })
    }

    /// The 34 weights in layout order.
    pub fn weights(&self) -> &[f64; PARAM_LEN] {
        &self.weights
    }

    /// Copies the weights into a `Vec<f64>`.
    pub fn to_vec(&self) -> Vec<f64> {
        self.weights.to_vec()
    }
}

/// Clips an already-finite weight array to the FSRS-7 bounds, enforcing
/// `w0 <= w1 <= w2 <= w3` and `w26 >= max(w25, 0.5)` (matches
/// `clip_fsrs7_parameters` in `fsrs-rs` and `FSRS7ParameterClipper`).
pub fn clip_array(weights: &[f64; PARAM_LEN]) -> [f64; PARAM_LEN] {
    let mut out = [0.0f64; PARAM_LEN];
    for i in 0..PARAM_LEN {
        let low = match i {
            1 | 2 | 3 => LOWER_BOUNDS[i].max(out[i - 1]),
            26 => LOWER_BOUNDS[i].max(out[25]),
            _ => LOWER_BOUNDS[i],
        };
        let high = UPPER_BOUNDS[i];
        let v = weights[i];
        out[i] = if v.is_nan() {
            low
        } else if v < low {
            low
        } else if v > high {
            high
        } else {
            v
        };
    }
    out
}

fn validate_array(weights: &[f64; PARAM_LEN]) -> FsrsResult<()> {
    for i in 0..PARAM_LEN {
        let v = weights[i];
        if !v.is_finite() {
            return Err(format!("FSRS-7 weight w[{i}] must be finite; got {v}"));
        }
        let low = match i {
            1 | 2 | 3 => LOWER_BOUNDS[i].max(weights[i - 1]),
            26 => LOWER_BOUNDS[i].max(weights[25]),
            _ => LOWER_BOUNDS[i],
        };
        let high = UPPER_BOUNDS[i];
        if v < low || v > high {
            return Err(format!(
                "FSRS-7 weight w[{i}]={v} is outside the allowed range [{low}, {high}]"
            ));
        }
    }
    Ok(())
}

/// Validates a parameter slice (34 finite in-bounds weights with the
/// cross-parameter monotonicity rules).
pub fn validate_weights(weights: &[f64]) -> FsrsResult<()> {
    if weights.len() != PARAM_LEN {
        return Err(format!(
            "FSRS-7 requires exactly {PARAM_LEN} weights; got {}",
            weights.len()
        ));
    }
    let mut arr = [0.0f64; PARAM_LEN];
    arr.copy_from_slice(weights);
    validate_array(&arr)
}

/// Validates a slice and returns the clipped array (the slice must still
/// contain exactly 34 finite numbers).
pub fn clip_weights(weights: &[f64]) -> FsrsResult<[f64; PARAM_LEN]> {
    if weights.len() != PARAM_LEN {
        return Err(format!(
            "FSRS-7 requires exactly {PARAM_LEN} weights; got {}",
            weights.len()
        ));
    }
    if weights.iter().any(|v| !v.is_finite()) {
        return Err("FSRS-7 weights must all be finite".to_string());
    }
    let mut arr = [0.0f64; PARAM_LEN];
    arr.copy_from_slice(weights);
    Ok(clip_array(&arr))
}

// ---------------------------------------------------------------------------
// Small numeric helpers
// ---------------------------------------------------------------------------

#[inline]
fn clamp(value: f64, low: f64, high: f64) -> f64 {
    if value < low {
        low
    } else if value > high {
        high
    } else {
        value
    }
}

/// JavaScript `Math.round` for non-negative values (half up).
#[inline]
fn js_round(value: f64) -> f64 {
    (value + 0.5).floor()
}

/// Rounds positive memory-state values to 8 decimals (half up), matching
/// `ts-fsrs` `roundTo(…, 8)`.
#[inline]
fn round_to_8(value: f64) -> f64 {
    let scaled = value * 1e8;
    if scaled.is_finite() {
        (scaled + 0.5).floor() / 1e8
    } else {
        value
    }
}

/// Sanitizes a stability input: NaN becomes `S_MIN`, infinities clamp.
#[inline]
fn sanitize_stability(value: f64) -> f64 {
    if value.is_nan() {
        S_MIN
    } else {
        clamp(value, S_MIN, S_MAX)
    }
}

/// Sanitizes a difficulty input: NaN becomes 5.0, other values clamp.
#[inline]
fn sanitize_difficulty(value: f64) -> f64 {
    if value.is_nan() {
        5.0
    } else {
        clamp(value, D_MIN, D_MAX)
    }
}

/// Sanitizes elapsed days: non-finite or negative values become `0.0`.
#[inline]
fn sanitize_days(value: f64) -> f64 {
    if value.is_finite() && value > 0.0 {
        value
    } else {
        0.0
    }
}

// ---------------------------------------------------------------------------
// Memory state and dual-trace forgetting curve
// ---------------------------------------------------------------------------

/// FSRS-7 memory state: slow stability, fast stability and difficulty.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct MemoryState {
    /// Slow / long-term stability in days (`S_MIN..=S_MAX`).
    pub stability: f64,
    /// Fast / short-term stability in days (`S_MIN..=S_MAX`).
    pub stability_fast: f64,
    /// Difficulty (`D_MIN..=D_MAX`).
    pub difficulty: f64,
}

impl MemoryState {
    /// Constructs a memory state and validates it against the FSRS-7 bounds.
    pub fn new(stability: f64, stability_fast: f64, difficulty: f64) -> FsrsResult<MemoryState> {
        let state = MemoryState {
            stability,
            stability_fast,
            difficulty,
        };
        state.validate()?;
        Ok(state)
    }

    /// Validates finiteness and bounds (`stability`/`stability_fast` in
    /// `[S_MIN, S_MAX]`, `difficulty` in `[D_MIN, D_MAX]`).
    pub fn validate(&self) -> FsrsResult<()> {
        if !self.stability.is_finite()
            || !self.stability_fast.is_finite()
            || !self.difficulty.is_finite()
        {
            return Err(format!(
                "memory state values must be finite (stability={}, stabilityFast={}, difficulty={})",
                self.stability, self.stability_fast, self.difficulty
            ));
        }
        if !(S_MIN..=S_MAX).contains(&self.stability) {
            return Err(format!(
                "stability must be in [{S_MIN}, {S_MAX}]; got {}",
                self.stability
            ));
        }
        if !(S_MIN..=S_MAX).contains(&self.stability_fast) {
            return Err(format!(
                "stabilityFast must be in [{S_MIN}, {S_MAX}]; got {}",
                self.stability_fast
            ));
        }
        if !(D_MIN..=D_MAX).contains(&self.difficulty) {
            return Err(format!(
                "difficulty must be in [{D_MIN}, {D_MAX}]; got {}",
                self.difficulty
            ));
        }
        Ok(())
    }
}

/// Full evaluation of the dual-trace forgetting curve at one elapsed time.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Curve {
    /// Raw fast-component recall `r1` (driven by `S_f`, difficulty free).
    pub fast_recall: f64,
    /// Raw slow-component recall `r2` (driven by `S`, difficulty-scaled).
    pub slow_recall: f64,
    /// Unnormalised fast mixture weight.
    pub fast_weight: f64,
    /// Unnormalised slow mixture weight.
    pub slow_weight: f64,
    /// Weighted, rescaled retrievability `(1 - 2e-5) * blend + 1e-5`.
    pub retrievability: f64,
    /// Time derivative `dR/dt` of the rescaled curve (per day).
    pub derivative: f64,
}

struct PreparedCurve {
    fast_decay: f64,
    fast_scale: f64,
    slow_decay: f64,
    slow_scale: f64,
    fast_weight: f64,
    slow_weight: f64,
    total_weight: f64,
}

fn prepare_curve(weights: &[f64; PARAM_LEN], memory: &MemoryState) -> PreparedCurve {
    let s = sanitize_stability(memory.stability);
    let s_fast = sanitize_stability(memory.stability_fast);
    let d = sanitize_difficulty(memory.difficulty);

    let fast_decay_magnitude = clamp(
        weights[23] * s_fast.powf(weights[33] - 0.3),
        0.01,
        0.95,
    );
    let fast_decay = -fast_decay_magnitude;
    let fast_factor = ((weights[25].ln() / fast_decay).min(60.0)).exp() - 1.0;
    let fast_scale = fast_factor / s_fast;

    let slow_decay = -clamp(weights[24], 0.01, 0.95);
    let slow_factor = weights[26].powf(1.0 / slow_decay) - 1.0;
    let difficulty_time_scale = ((d - 5.0) * (weights[32] - 0.3)).exp();
    let slow_scale = slow_factor * difficulty_time_scale / s;

    let fast_weight = weights[27] * s_fast.powf(-weights[29]);
    let slow_weight =
        weights[28] * s.powf(weights[30]) * ((d - 5.0) * (weights[31] - 0.5)).exp();
    let total_weight = fast_weight + slow_weight;

    PreparedCurve {
        fast_decay,
        fast_scale,
        slow_decay,
        slow_scale,
        fast_weight,
        slow_weight,
        total_weight,
    }
}

fn compute_curve(prepared: &PreparedCurve, days: f64) -> Curve {
    let t = sanitize_days(days);

    let fast_base = 1.0 + prepared.fast_scale * t;
    let fast_recall = fast_base.powf(prepared.fast_decay);
    let fast_derivative =
        prepared.fast_decay * fast_base.powf(prepared.fast_decay - 1.0) * prepared.fast_scale;

    let slow_base = 1.0 + prepared.slow_scale * t;
    let slow_recall = slow_base.powf(prepared.slow_decay);
    let slow_derivative =
        prepared.slow_decay * slow_base.powf(prepared.slow_decay - 1.0) * prepared.slow_scale;

    let total = if prepared.total_weight > 0.0 && prepared.total_weight.is_finite() {
        prepared.total_weight
    } else {
        // Unreachable for validated weights (w27 >= 0.01, w28 >= 0.1); guards
        // against division by zero if the helper is called with invalid data.
        1.0
    };
    let blend =
        (prepared.fast_weight * fast_recall + prepared.slow_weight * slow_recall) / total;
    Curve {
        fast_recall,
        slow_recall,
        fast_weight: prepared.fast_weight,
        slow_weight: prepared.slow_weight,
        retrievability: blend * (1.0 - 2e-5) + 1e-5,
        derivative: ((prepared.fast_weight * fast_derivative
            + prepared.slow_weight * slow_derivative)
            / total)
            * (1.0 - 2e-5),
    }
}

/// Evaluates the FSRS-7 dual-trace curve at `elapsed_days`.
///
/// Non-finite or negative elapsed time is treated as `0`; NaN memory fields
/// fall back to safe bounds (`S_MIN` / `5.0`). Weights must be valid (use
/// [`Parameters`] or [`validate_weights`] at API boundaries).
pub fn curve(weights: &[f64; PARAM_LEN], memory: &MemoryState, elapsed_days: f64) -> Curve {
    let prepared = prepare_curve(weights, memory);
    compute_curve(&prepared, elapsed_days)
}

/// Predicted probability of recall after `elapsed_days`.
pub fn retrievability(weights: &[f64; PARAM_LEN], memory: &MemoryState, elapsed_days: f64) -> f64 {
    curve(weights, memory, elapsed_days).retrievability
}

/// Raw initial difficulty `D0(G) = w4 - exp(w5 * (G - 1)) + 1` before the
/// `[1, 10]` clamp. Easy's unclamped value is the mean-reversion target.
pub fn initial_difficulty(weights: &[f64; PARAM_LEN], rating: Rating) -> f64 {
    weights[4] - (weights[5] * (rating.value() as f64 - 1.0)).exp() + 1.0
}

/// Memory state after the very first rating of a new card.
pub fn initial_memory(weights: &[f64; PARAM_LEN], rating: Rating) -> MemoryState {
    let raw_stability = clamp(weights[rating.index()], S_MIN, S_MAX);
    MemoryState {
        stability: clamp(round_to_8(raw_stability), S_MIN, S_MAX),
        stability_fast: clamp(round_to_8(raw_stability * INITIAL_FAST_RATIO), S_MIN, S_MAX),
        difficulty: clamp(round_to_8(initial_difficulty(weights, rating)), D_MIN, D_MAX),
    }
}

fn next_stability_for(
    weights: &[f64; PARAM_LEN],
    stability: f64,
    difficulty: f64,
    retrievability: f64,
    rating: Rating,
    start: usize,
) -> f64 {
    let fail = weights[start + 3]
        * ((stability + 1.0).powf(weights[start + 4]) - 1.0)
        * ((1.0 - retrievability) * weights[start + 5]).exp();
    let post_lapse = stability.min(fail);
    if rating == Rating::Again {
        return post_lapse;
    }
    let hard_penalty = if rating == Rating::Hard {
        weights[start + 6]
    } else {
        1.0
    };
    let easy_bonus = if rating == Rating::Easy {
        weights[start + 7]
    } else {
        1.0
    };
    let increase = (weights[start] - 1.5).exp()
        * (11.0 - difficulty)
        * stability.powf(-weights[start + 1])
        * (((1.0 - retrievability) * weights[start + 2]).exp() - 1.0)
        * hard_penalty
        * easy_bonus
        + 1.0;
    post_lapse.max(stability * increase)
}

fn next_difficulty(
    weights: &[f64; PARAM_LEN],
    difficulty: f64,
    retrievability: f64,
    rating: Rating,
) -> f64 {
    let mut delta = -weights[6] * (rating.value() as f64 - 3.0);
    if rating == Rating::Again {
        delta *= retrievability + 0.1;
    }
    let damped = difficulty + (10.0 - difficulty) * delta / 9.0;
    let reverted = 0.01 * initial_difficulty(weights, Rating::Easy) + 0.99 * damped;
    clamp(reverted, D_MIN, D_MAX)
}

/// Applies one review to the memory state.
///
/// * `memory == None` initializes the state from `rating` (elapsed ignored).
/// * `memory == Some(state)` updates both stability traces and difficulty;
///   negative/NaN elapsed time counts as `0`.
pub fn next_memory_state(
    weights: &[f64; PARAM_LEN],
    memory: Option<MemoryState>,
    elapsed_days: f64,
    rating: Rating,
) -> MemoryState {
    let Some(memory) = memory else {
        return initial_memory(weights, rating);
    };
    let days = sanitize_days(elapsed_days);
    let s = sanitize_stability(memory.stability);
    let s_fast = sanitize_stability(memory.stability_fast);
    let d = sanitize_difficulty(memory.difficulty);
    let clamped = MemoryState {
        stability: s,
        stability_fast: s_fast,
        difficulty: d,
    };

    let prepared = prepare_curve(weights, &clamped);
    let mixed = compute_curve(&prepared, days);
    let fast_component = mixed.fast_recall;

    let slow_next = next_stability_for(weights, s, d, mixed.retrievability, rating, 7);
    let mut fast_next = next_stability_for(weights, s_fast, d, fast_component, rating, 15);
    if rating == Rating::Again {
        fast_next = fast_next.min(slow_next * INITIAL_FAST_RATIO);
    }
    let difficulty_next = next_difficulty(weights, d, mixed.retrievability, rating);

    MemoryState {
        stability: clamp(round_to_8(slow_next), S_MIN, S_MAX),
        stability_fast: clamp(round_to_8(fast_next), S_MIN, S_MAX),
        difficulty: clamp(round_to_8(difficulty_next), D_MIN, D_MAX),
    }
}

fn bisect_interval(prepared: &PreparedCurve, state: &MemoryState, target: f64) -> f64 {
    let max_stability = state.stability.max(state.stability_fast);
    let mut low = 0.0f64;
    let mut high = max_stability.max(1.0).min(S_MAX);
    while compute_curve(prepared, high).retrievability > target && high < S_MAX {
        high = (high * 2.0).min(S_MAX);
    }
    for _ in 0..50 {
        let mid = (low + high) * 0.5;
        if compute_curve(prepared, mid).retrievability > target {
            low = mid;
        } else {
            high = mid;
        }
    }
    clamp((low + high) * 0.5, 0.0, S_MAX)
}

/// Solves the fractional interval (days) at which the mixed retrievability of
/// `memory` equals `desired_retention`.
///
/// `desired_retention` must be finite and in `(0, 1)`; targets at or above
/// `DR_MAX` (0.9999) yield `0.0`, matching `fsrs-rs` / `ts-fsrs`.
pub fn next_interval_for_state(
    weights: &[f64; PARAM_LEN],
    memory: &MemoryState,
    desired_retention: f64,
) -> FsrsResult<f64> {
    validate_retention(desired_retention)?;
    let target = clamp(desired_retention, DR_MIN, DR_MAX);
    if target >= DR_MAX {
        return Ok(0.0);
    }
    let state = MemoryState {
        stability: sanitize_stability(memory.stability),
        stability_fast: sanitize_stability(memory.stability_fast),
        difficulty: sanitize_difficulty(memory.difficulty),
    };
    let prepared = prepare_curve(weights, &state);

    // 7 bounded Newton iterations on log(t); falls back to bisection when the
    // Newton result does not land within 1e-3 of the target.
    let log_min_t = MIN_T.ln();
    let log_s_max = S_MAX.ln();
    let max_stability = state.stability.max(state.stability_fast);
    let mut log_t = max_stability.max(MIN_T).ln();
    for _ in 0..7 {
        log_t = clamp(log_t, log_min_t, log_s_max);
        let t = clamp(log_t.exp(), MIN_T, S_MAX);
        let c = compute_curve(&prepared, t);
        let df_du = (c.derivative * t).min(-1e-12);
        let step = clamp((c.retrievability - target) / df_du, -4.0, 4.0);
        log_t -= step;
        if !log_t.is_finite() {
            return Ok(bisect_interval(&prepared, &state, target));
        }
    }
    let interval = clamp(log_t.exp(), 0.0, S_MAX);
    let residual = compute_curve(&prepared, interval).retrievability - target;
    if residual.is_finite() && residual.abs() <= 1e-3 {
        Ok(interval)
    } else {
        Ok(bisect_interval(&prepared, &state, target))
    }
}

fn validate_retention(desired_retention: f64) -> FsrsResult<()> {
    if !desired_retention.is_finite() || desired_retention <= 0.0 || desired_retention >= 1.0 {
        return Err(format!(
            "desiredRetention must be a finite number in (0, 1); got {desired_retention}"
        ));
    }
    Ok(())
}

/// Convenience interval solve for one stability using the symmetric state
/// `(S = stability, S_f = stability, D = 5)`, matching `fsrs-rs`
/// `next_interval(stability, desired_retention)`.
pub fn next_interval_for_stability(
    weights: &[f64; PARAM_LEN],
    stability: f64,
    desired_retention: f64,
) -> FsrsResult<f64> {
    if !stability.is_finite() {
        return Err(format!("stability must be finite; got {stability}"));
    }
    let s = clamp(stability, S_MIN, S_MAX);
    next_interval_for_state(
        weights,
        &MemoryState {
            stability: s,
            stability_fast: s,
            difficulty: 5.0,
        },
        desired_retention,
    )
}

/// Scales both stability traces of a neutral shape so the curve reaches
/// `target_retention` at `interval_days`, keeping `difficulty` and the
/// fast/slow ratio. Port of `scale_memory_state_to_interval_scalar` in
/// `fsrs-rs` `model_v7.rs` (used for SM-2 migration).
pub fn scale_memory_to_interval(
    weights: &[f64; PARAM_LEN],
    interval_days: f64,
    target_retention: f64,
    difficulty: f64,
    shape_stability: f64,
    shape_stability_fast: f64,
) -> FsrsResult<MemoryState> {
    if !interval_days.is_finite() {
        return Err(format!("intervalDays must be finite; got {interval_days}"));
    }
    if !target_retention.is_finite() || target_retention <= 0.0 || target_retention >= 1.0 {
        return Err(format!(
            "targetRetention must be in (0, 1); got {target_retention}"
        ));
    }
    if !difficulty.is_finite() {
        return Err(format!("difficulty must be finite; got {difficulty}"));
    }
    if !shape_stability.is_finite() || shape_stability <= 0.0 {
        return Err(format!(
            "shapeStability must be finite and > 0; got {shape_stability}"
        ));
    }
    if !shape_stability_fast.is_finite() || shape_stability_fast <= 0.0 {
        return Err(format!(
            "shapeStabilityFast must be finite and > 0; got {shape_stability_fast}"
        ));
    }

    let d = clamp(difficulty, D_MIN, D_MAX);
    let ratio = shape_stability_fast / shape_stability;
    let interval = clamp(interval_days.max(S_MIN), S_MIN, S_MAX);

    let state_at = |log_stability: f64| {
        let stability = clamp(log_stability.exp(), S_MIN, S_MAX);
        MemoryState {
            stability,
            stability_fast: clamp(stability * ratio, S_MIN, S_MAX),
            difficulty: d,
        }
    };
    let retention_at = |state: &MemoryState| retrievability(weights, state, interval);

    let mut low = S_MIN.ln();
    let mut high = S_MAX.ln();
    let low_state = state_at(low);
    let high_state = state_at(high);
    let low_retention = retention_at(&low_state);
    let high_retention = retention_at(&high_state);
    if target_retention <= low_retention {
        return Ok(low_state);
    }
    if target_retention >= high_retention {
        return Ok(high_state);
    }
    for _ in 0..50 {
        let mid = (low + high) * 0.5;
        let state = state_at(mid);
        let retention = retention_at(&state);
        if (retention - target_retention).abs() <= 1e-6 {
            return Ok(state);
        }
        if retention < target_retention {
            low = mid;
        } else {
            high = mid;
        }
    }
    Ok(state_at((low + high) * 0.5))
}

// ---------------------------------------------------------------------------
// Fuzzing (ts-fsrs fuzzing middleware)
// ---------------------------------------------------------------------------

/// Deterministic initial draw in `[0, 1)` for `seed`: FNV-1a 32-bit over the
/// UTF-16 code units of the seed (matching Kotlin `Char` / JS `charCodeAt`)
/// fed into mulberry32.
pub fn seeded_factor(seed: &str) -> f64 {
    mulberry32(fnv1a32(seed))
}

/// FNV-1a 32-bit hash over UTF-16 code units.
pub fn fnv1a32(text: &str) -> u32 {
    let mut hash: u32 = 0x811c_9dc5;
    for unit in text.encode_utf16() {
        hash ^= unit as u32;
        hash = hash.wrapping_mul(0x0100_0193);
    }
    hash
}

/// mulberry32 first draw from a 32-bit seed (bit-exact with the JS/Kotlin
/// `Int` arithmetic in `ts-fsrs`).
pub fn mulberry32(seed: u32) -> f64 {
    let state = (seed as i32).wrapping_add(0x6d2b_79f5);
    let t = (state ^ ((state as u32) >> 15) as i32).wrapping_mul(state | 1);
    let inner = t ^ ((t as u32) >> 7) as i32;
    let t = t ^ t.wrapping_add(inner.wrapping_mul(t | 61));
    let unsigned = (t ^ ((t as u32) >> 14) as i32) as u32;
    unsigned as f64 / 4_294_967_296.0
}

fn validate_fuzz_ranges(ranges: &[(f64, f64, f64)]) -> FsrsResult<()> {
    for &(start, end, factor) in ranges {
        if !start.is_finite() || start < 0.0 {
            return Err(format!("fuzz range start must be finite and >= 0; got {start}"));
        }
        if end.is_nan() || end < start {
            return Err(format!("fuzz range end ({end}) must be >= start ({start})"));
        }
        if !factor.is_finite() || factor < 0.0 {
            return Err(format!("fuzz range factor must be finite and >= 0; got {factor}"));
        }
    }
    Ok(())
}

/// Inclusive fuzz bounds `(min, max)` (integer days as floats) for
/// `interval_days` at `elapsed_days`, given the maximum interval and custom
/// ranges.
pub fn fuzz_range_with(
    interval_days: f64,
    elapsed_days: f64,
    maximum_interval_days: f64,
    ranges: &[(f64, f64, f64)],
) -> FsrsResult<(f64, f64)> {
    if !interval_days.is_finite() || interval_days < 0.0 {
        return Err(format!(
            "intervalDays must be finite and >= 0; got {interval_days}"
        ));
    }
    if !elapsed_days.is_finite() {
        return Err(format!("elapsedDays must be finite; got {elapsed_days}"));
    }
    if !maximum_interval_days.is_finite() || maximum_interval_days <= 0.0 {
        return Err(format!(
            "maximumIntervalDays must be finite and > 0; got {maximum_interval_days}"
        ));
    }
    validate_fuzz_ranges(ranges)?;

    let capped = interval_days.min(maximum_interval_days);
    let mut delta = 1.0;
    for &(start, end, factor) in ranges {
        delta += factor * (capped.min(end) - start).max(0.0);
    }
    let mut min_interval = js_round(capped - delta).max(2.0);
    let max_interval = js_round(capped + delta).min(maximum_interval_days);
    if capped > elapsed_days {
        min_interval = min_interval.max(elapsed_days + 1.0);
    }
    min_interval = min_interval.min(max_interval);
    Ok((min_interval, max_interval))
}

/// Inclusive fuzz bounds with the default `ts-fsrs` ranges.
pub fn fuzz_range(
    interval_days: f64,
    elapsed_days: f64,
    maximum_interval_days: f64,
) -> FsrsResult<(f64, f64)> {
    fuzz_range_with(
        interval_days,
        elapsed_days,
        maximum_interval_days,
        &FUZZ_RANGES,
    )
}

/// Applies deterministic fuzzing. When disabled or below 2.5 days the capped
/// fractional interval is returned unchanged; otherwise a deterministic
/// integer day in the fuzz bounds is returned.
pub fn apply_fuzz(
    interval_days: f64,
    elapsed_days: f64,
    enabled: bool,
    maximum_interval_days: f64,
    seed: &str,
) -> FsrsResult<f64> {
    if !maximum_interval_days.is_finite() || maximum_interval_days <= 0.0 {
        return Err(format!(
            "maximumIntervalDays must be finite and > 0; got {maximum_interval_days}"
        ));
    }
    if !interval_days.is_finite() || interval_days < 0.0 {
        return Err(format!(
            "intervalDays must be finite and >= 0; got {interval_days}"
        ));
    }
    if !enabled || interval_days < FUZZ_MIN_INTERVAL_DAYS {
        let capped = interval_days.min(maximum_interval_days);
        return Ok(if capped < 0.0 { 0.0 } else { capped });
    }
    let (min_interval, max_interval) =
        fuzz_range(interval_days, elapsed_days, maximum_interval_days)?;
    let factor = seeded_factor(seed);
    Ok((factor * (max_interval - min_interval + 1.0) + min_interval).floor())
}

// ---------------------------------------------------------------------------
// Learning steps and monotonic interval selection
// ---------------------------------------------------------------------------

/// One learning-step schedule outcome: delay in minutes and next step index.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct StepSchedule {
    pub minutes: f64,
    pub next_step: i32,
}

impl StepSchedule {
    /// Second-rounded interval in days, or `None` when the step rounds to zero.
    pub fn interval_days(&self) -> Option<f64> {
        let rounded_minutes = js_round(self.minutes.max(0.0) * 60.0) / 60.0;
        if rounded_minutes > 0.0 {
            Some(rounded_minutes / 1440.0)
        } else {
            None
        }
    }
}

/// Port of ts-fsrs `calculateLearningSteps`.
///
/// `steps` must already be the active list (learning steps for NEW/LEARNING,
/// relearning steps for REVIEW/RELEARNING). Index `0..=3` corresponds to
/// Again, Hard, Good, Easy.
///
/// * REVIEW: only Again gets the first relearning step (next step 0).
/// * Otherwise: Again -> step 0; Hard -> 1.5x the first step when only one
///   step exists, else midpoint of the first two, staying on the current step;
///   Good -> the next step when one exists with positive minutes; Easy has no
///   step and graduates / uses the model interval.
pub fn calculate_learning_steps(
    state: FsrsState,
    learning_step: i32,
    steps: &[f64],
) -> [Option<StepSchedule>; 4] {
    let mut out = [None; 4];
    if steps.is_empty() || learning_step < 0 || learning_step as usize >= steps.len() {
        return out;
    }
    let index = learning_step as usize;
    let unit_minutes = steps[index];
    if state == FsrsState::Review {
        out[Rating::Again.index()] = Some(StepSchedule {
            minutes: unit_minutes,
            next_step: 0,
        });
        return out;
    }

    let first_minutes = steps[0];
    let second_minutes = steps.get(1).copied();
    let hard_minutes = match second_minutes {
        Some(second) => (first_minutes + second) / 2.0,
        None => first_minutes * 1.5,
    };
    out[Rating::Again.index()] = Some(StepSchedule {
        minutes: first_minutes,
        next_step: 0,
    });
    out[Rating::Hard.index()] = Some(StepSchedule {
        minutes: hard_minutes,
        next_step: learning_step,
    });

    let next_step_index = learning_step + 1;
    if (next_step_index as usize) < steps.len() {
        let next_minutes = if learning_step == 0 && second_minutes.is_some() {
            second_minutes.unwrap_or(0.0)
        } else {
            steps[next_step_index as usize]
        };
        if next_minutes > 0.0 {
            out[Rating::Good.index()] = Some(StepSchedule {
                minutes: next_minutes,
                next_step: next_step_index,
            });
        }
    }
    out
}

#[inline]
fn to_seconds(days: f64) -> i64 {
    js_round(days * 86_400.0) as i64
}

/// Port of ts-fsrs `calculateScheduleDay`: keeps intervals monotonic across
/// grades after fuzzing/capping.
///
/// * The first candidate is capped at `maximum_interval`.
/// * Once a candidate is `>= 1` day, each later non-lapse candidate
///   (`index >= lapse_count`) must exceed the previous result by at least one
///   day; lapse candidates may share it.
/// * While all candidates are sub-day, a non-lapse candidate that is not
///   lower than the previous candidate and lands on the same whole second is
///   nudged one second later.
/// * Zero-day intervals may remain equal.
pub fn calculate_schedule_day(
    candidates: &[f64],
    maximum_interval: f64,
    lapse_count: usize,
) -> FsrsResult<f64> {
    if candidates.is_empty() {
        return Err("At least one interval candidate is required".to_string());
    }
    if !maximum_interval.is_finite() || maximum_interval <= 0.0 {
        return Err(format!(
            "maximumInterval must be finite and > 0; got {maximum_interval}"
        ));
    }
    let mut scheduled_day: Option<f64> = None;
    let mut sub_day = candidates[0];
    for index in 0..candidates.len() {
        let interval = candidates[index];
        if !interval.is_finite() {
            return Err(format!("interval candidate must be finite; got {interval}"));
        }
        let must_advance = index >= lapse_count;
        if interval >= 1.0 {
            let next = match scheduled_day {
                None => interval,
                Some(existing) => {
                    let floor = if must_advance {
                        existing + 1.0
                    } else {
                        existing
                    };
                    interval.max(floor)
                }
            };
            scheduled_day = Some(next.min(maximum_interval));
        } else if scheduled_day.is_none() && index > 0 {
            let raised = interval.max(sub_day);
            let previous = candidates[index - 1];
            sub_day = if must_advance
                && sub_day > 0.0
                && to_seconds(interval) >= to_seconds(previous)
                && to_seconds(raised) == to_seconds(sub_day)
            {
                sub_day + 1.0 / 86_400.0
            } else {
                raised
            };
        }
    }
    Ok(scheduled_day.unwrap_or(sub_day))
}

// ---------------------------------------------------------------------------
// Card state, scheduler configuration and step outcomes
// ---------------------------------------------------------------------------

/// Complete FSRS-7 scheduling state for one card.
#[derive(Debug, Clone, PartialEq)]
pub struct CardState {
    /// Stable deck identifier (also seeds deterministic fuzzing).
    pub card_id: String,
    /// Lifecycle phase.
    pub state: FsrsState,
    /// Slow stability in days; `0.0` (with the other memory fields) when new.
    pub stability: f64,
    /// Fast stability in days.
    pub stability_fast: f64,
    /// Difficulty in `[1, 10]`.
    pub difficulty: f64,
    /// Next due instant in epoch milliseconds.
    pub due_at_ms: i64,
    /// Previous review instant in epoch milliseconds, `None` before the first.
    pub last_reviewed_at_ms: Option<i64>,
    /// Previous grade, `None` before the first review.
    pub last_rating: Option<Rating>,
    /// Total number of reviews.
    pub reps: i32,
    /// Number of lapses (`REVIEW -> Again`).
    pub lapses: i32,
    /// Zero-based index into the active learning/relearning steps.
    pub learning_step: i32,
    /// Interval assigned by the last review, in fractional days.
    pub scheduled_days: f64,
    /// Creation timestamp in epoch milliseconds.
    pub created_at_ms: i64,
}

impl CardState {
    /// Fresh, immediately due `NEW` card.
    pub fn new(card_id: &str, now_ms: i64) -> FsrsResult<CardState> {
        if card_id.trim().is_empty() {
            return Err("cardId must not be blank".to_string());
        }
        Ok(CardState {
            card_id: card_id.to_string(),
            state: FsrsState::New,
            stability: 0.0,
            stability_fast: 0.0,
            difficulty: 0.0,
            due_at_ms: now_ms,
            last_reviewed_at_ms: None,
            last_rating: None,
            reps: 0,
            lapses: 0,
            learning_step: 0,
            scheduled_days: 0.0,
            created_at_ms: now_ms,
        })
    }

    /// True when the card carries a memory state (stability != 0).
    pub fn has_memory(&self) -> bool {
        self.stability != 0.0
    }

    /// Memory state, or `None` for a never-reviewed card.
    pub fn memory_state(&self) -> Option<MemoryState> {
        if self.has_memory() {
            Some(MemoryState {
                stability: self.stability,
                stability_fast: self.stability_fast,
                difficulty: self.difficulty,
            })
        } else {
            None
        }
    }

    /// True when `due_at_ms <= now_ms`.
    pub fn is_due_at(&self, now_ms: i64) -> bool {
        self.due_at_ms <= now_ms
    }

    /// Fractional days since the last review at `now_ms` (0 if never reviewed
    /// or if `now_ms <= last_reviewed_at_ms`), using fixed 86,400,000 ms days.
    pub fn elapsed_days_at(&self, now_ms: i64) -> f64 {
        elapsed_days_between(self.last_reviewed_at_ms, now_ms)
    }

    /// Fractional days until due at `now_ms` (negative when overdue).
    pub fn days_until_due(&self, now_ms: i64) -> f64 {
        (self.due_at_ms as f64 - now_ms as f64) / DAY_MS as f64
    }

    /// Validates the card against the FSRS-7 invariants.
    pub fn validate(&self) -> FsrsResult<()> {
        if !self.stability.is_finite()
            || !self.stability_fast.is_finite()
            || !self.difficulty.is_finite()
        {
            return Err(format!(
                "memory state fields must be finite (stability={}, stabilityFast={}, difficulty={})",
                self.stability, self.stability_fast, self.difficulty
            ));
        }
        let zero_memory =
            self.stability == 0.0 && self.stability_fast == 0.0 && self.difficulty == 0.0;
        if !zero_memory {
            if !(S_MIN..=S_MAX).contains(&self.stability) {
                return Err(format!(
                    "stability must be in [{S_MIN}, {S_MAX}]; got {}",
                    self.stability
                ));
            }
            if !(S_MIN..=S_MAX).contains(&self.stability_fast) {
                return Err(format!(
                    "stabilityFast must be in [{S_MIN}, {S_MAX}]; got {}",
                    self.stability_fast
                ));
            }
            if !(D_MIN..=D_MAX).contains(&self.difficulty) {
                return Err(format!(
                    "difficulty must be in [{D_MIN}, {D_MAX}]; got {}",
                    self.difficulty
                ));
            }
        }
        if !self.scheduled_days.is_finite() || self.scheduled_days < 0.0 {
            return Err(format!(
                "scheduledDays must be finite and >= 0; got {}",
                self.scheduled_days
            ));
        }
        if self.reps < 0 {
            return Err(format!("reps must be >= 0; got {}", self.reps));
        }
        if self.lapses < 0 {
            return Err(format!("lapses must be >= 0; got {}", self.lapses));
        }
        if self.learning_step < 0 {
            return Err(format!(
                "learningStep must be >= 0; got {}",
                self.learning_step
            ));
        }
        Ok(())
    }
}

/// Fractional days between a previous review instant and `now_ms`.
/// `None` or non-positive deltas yield `0.0`.
pub fn elapsed_days_between(last_reviewed_at_ms: Option<i64>, now_ms: i64) -> f64 {
    match last_reviewed_at_ms {
        None => 0.0,
        Some(last) => {
            let delta = now_ms.saturating_sub(last);
            if delta <= 0 {
                0.0
            } else {
                delta as f64 / DAY_MS as f64
            }
        }
    }
}

/// Due instant for an interval scheduled from `now_ms`:
/// `now_ms + floor(interval_days * 86,400,000)` (epoch arithmetic only).
pub fn due_at_ms(now_ms: i64, interval_days: f64) -> i64 {
    if !interval_days.is_finite() || interval_days <= 0.0 {
        return now_ms;
    }
    let ms = (interval_days * DAY_MS as f64).floor();
    if ms >= i64::MAX as f64 {
        i64::MAX
    } else {
        now_ms.saturating_add(ms as i64)
    }
}

/// Scheduler policy configuration. Defaults match the FSRS-7
/// `ts-fsrs` `DefaultScheduler`: 90% desired retention, learning steps
/// `[1m, 10m]`, relearning steps `[10m]`, 1-day graduation, model override on,
/// fuzzing off, maximum interval 36,500 days, official default weights.
#[derive(Debug, Clone)]
pub struct SchedulerConfig {
    pub desired_retention: f64,
    /// Learning steps in minutes for NEW / LEARNING cards.
    pub learning_steps: Vec<f64>,
    /// Relearning steps in minutes for REVIEW / RELEARNING cards.
    pub relearning_steps: Vec<f64>,
    pub graduating_interval_days: f64,
    pub allow_model_override: bool,
    pub enable_fuzz: bool,
    pub maximum_interval_days: f64,
    pub parameters: Parameters,
}

impl Default for SchedulerConfig {
    fn default() -> Self {
        SchedulerConfig {
            desired_retention: 0.90,
            learning_steps: vec![1.0, 10.0],
            relearning_steps: vec![10.0],
            graduating_interval_days: 1.0,
            allow_model_override: true,
            enable_fuzz: false,
            maximum_interval_days: 36_500.0,
            parameters: Parameters::default(),
        }
    }
}

impl SchedulerConfig {
    /// Validates retention, step lists, intervals and parameters.
    pub fn validate(&self) -> FsrsResult<()> {
        validate_retention(self.desired_retention)?;
        for (name, steps) in [
            ("learningSteps", &self.learning_steps),
            ("relearningSteps", &self.relearning_steps),
        ] {
            for &minutes in steps {
                if !minutes.is_finite() || minutes < 0.0 {
                    return Err(format!(
                        "{name} entries must be finite and >= 0 minutes; got {minutes}"
                    ));
                }
            }
        }
        if !self.graduating_interval_days.is_finite() || self.graduating_interval_days <= 0.0 {
            return Err(format!(
                "graduatingIntervalDays must be finite and > 0; got {}",
                self.graduating_interval_days
            ));
        }
        if !self.maximum_interval_days.is_finite() || self.maximum_interval_days <= 0.0 {
            return Err(format!(
                "maximumIntervalDays must be finite and > 0; got {}",
                self.maximum_interval_days
            ));
        }
        validate_array(self.parameters.weights())
    }
}

/// Result of grading a card: the next card plus the memory-state snapshots
/// needed to build a review log.
#[derive(Debug, Clone, PartialEq)]
pub struct StepOutcome {
    /// Resulting card state (the input was not mutated).
    pub card: CardState,
    /// Whether the assigned interval's group was eligible for fuzzing.
    pub fuzzed: bool,
    /// Grade that was applied.
    pub rating: Rating,
    /// Review instant (epoch ms).
    pub reviewed_at_ms: i64,
    /// Fractional days since the previous review (0 on a first review).
    pub elapsed_days: f64,
    /// Lifecycle state before grading.
    pub state_before: FsrsState,
    /// Learning step index before grading.
    pub learning_step_before: i32,
    /// Stability before grading (0 on a first review).
    pub stability_before: f64,
    /// Fast stability before grading (0 on a first review).
    pub stability_fast_before: f64,
    /// Difficulty before grading (0 on a first review).
    pub difficulty_before: f64,
    /// Predicted recall at review time, `None` on a first review.
    pub retrievability_before: Option<f64>,
}

/// Number of `f64` slots in the JNI step result array.
///
/// Layout (shared by [`encode_step_outcome`], `jni_api.rs` and
/// `FsrsNative.kt`):
///
/// | slot | field |
/// |------|-------|
/// | 0  | `stateAfter` code (0..3) |
/// | 1  | `stabilityAfter` |
/// | 2  | `stabilityFastAfter` |
/// | 3  | `difficultyAfter` |
/// | 4  | `dueAtMs` (integer-valued double) |
/// | 5  | `lastReviewedAtMs` (NaN when absent; always present after a step) |
/// | 6  | `lastRating` (0 when absent, else 1..4) |
/// | 7  | `reps` |
/// | 8  | `lapses` |
/// | 9  | `learningStepAfter` |
/// | 10 | `scheduledDays` (fractional) |
/// | 11 | `createdAtMs` |
/// | 12 | `fuzzed` (1.0 / 0.0) |
/// | 13 | `elapsedDays` |
/// | 14 | `retrievabilityBefore` (NaN when absent) |
/// | 15 | `stateBefore` code (0..3) |
/// | 16 | `learningStepBefore` |
/// | 17 | `stabilityBefore` |
/// | 18 | `stabilityFastBefore` |
/// | 19 | `difficultyBefore` |
/// | 20 | `rating` (1..4) |
/// | 21 | `reviewedAtMs` |
pub const STEP_RESULT_LEN: usize = 22;

/// Encodes a scheduling outcome into the fixed JNI result layout.
pub fn encode_step_outcome(outcome: &StepOutcome) -> [f64; STEP_RESULT_LEN] {
    let card = &outcome.card;
    [
        card.state.code() as f64,
        card.stability,
        card.stability_fast,
        card.difficulty,
        card.due_at_ms as f64,
        card.last_reviewed_at_ms
            .map(|v| v as f64)
            .unwrap_or(f64::NAN),
        card.last_rating.map(|r| r.value() as f64).unwrap_or(0.0),
        card.reps as f64,
        card.lapses as f64,
        card.learning_step as f64,
        card.scheduled_days,
        card.created_at_ms as f64,
        if outcome.fuzzed { 1.0 } else { 0.0 },
        outcome.elapsed_days,
        outcome.retrievability_before.unwrap_or(f64::NAN),
        outcome.state_before.code() as f64,
        outcome.learning_step_before as f64,
        outcome.stability_before,
        outcome.stability_fast_before,
        outcome.difficulty_before,
        outcome.rating.value() as f64,
        outcome.reviewed_at_ms as f64,
    ]
}

struct PreparedReview<'a> {
    config: &'a SchedulerConfig,
    card: &'a CardState,
    now_ms: i64,
    elapsed_days: f64,
    retrievability_before: Option<f64>,
    step_interval_days: [Option<f64>; 4],
    step_next: [Option<i32>; 4],
    memories: [MemoryState; 4],
    policies: [f64; 4],
    overrides_step: [bool; 4],
    candidates: [f64; 4],
}

impl<'a> PreparedReview<'a> {
    fn new(card: &'a CardState, now_ms: i64, config: &'a SchedulerConfig) -> FsrsResult<Self> {
        let weights = config.parameters.weights();
        let elapsed_days = card.elapsed_days_at(now_ms);
        let memory = card.memory_state();
        let retrievability_before = memory
            .as_ref()
            .map(|m| retrievability(weights, m, elapsed_days));

        let step_list: &[f64] = match card.state {
            FsrsState::Review | FsrsState::Relearning => &config.relearning_steps,
            FsrsState::New | FsrsState::Learning => &config.learning_steps,
        };
        let has_steps = !step_list.is_empty();
        let schedules = calculate_learning_steps(card.state, card.learning_step, step_list);
        let mut step_interval_days = [None; 4];
        let mut step_next = [None; 4];
        for g in 0..4 {
            if let Some(schedule) = schedules[g] {
                step_next[g] = Some(schedule.next_step);
                step_interval_days[g] = schedule.interval_days();
            }
        }

        let mut memories = [MemoryState {
            stability: S_MIN,
            stability_fast: S_MIN,
            difficulty: 5.0,
        }; 4];
        let mut policies = [0.0f64; 4];
        let mut overrides_step = [false; 4];
        let mut candidates = [0.0f64; 4];
        let seed = format!("{}{}", card.card_id, card.reps.saturating_add(1));

        for rating in Rating::ALL {
            let g = rating.index();
            let memory_after = next_memory_state(weights, memory, elapsed_days, rating);
            memories[g] = memory_after;
            let model_interval =
                next_interval_for_state(weights, &memory_after, config.desired_retention)?;
            let step = step_interval_days[g];
            let policy = policy_interval(config, rating, step, model_interval, has_steps);
            policies[g] = policy;
            overrides_step[g] = matches!(step, Some(s) if policy != s);
            candidates[g] = if config.enable_fuzz {
                apply_fuzz(
                    policy,
                    elapsed_days,
                    true,
                    config.maximum_interval_days,
                    &seed,
                )?
            } else {
                policy
            };
        }

        Ok(PreparedReview {
            config,
            card,
            now_ms,
            elapsed_days,
            retrievability_before,
            step_interval_days,
            step_next,
            memories,
            policies,
            overrides_step,
            candidates,
        })
    }

    fn outcome(&self, rating: Rating) -> FsrsResult<StepOutcome> {
        let g = rating.index();
        let step = self.step_interval_days[g];
        let overridden = self.overrides_step[g];
        let raw_interval = if step.is_some() && !overridden {
            step.unwrap_or(0.0)
        } else {
            self.candidates[g]
        };
        let pre_monotonic = raw_interval.min(self.config.maximum_interval_days);

        let mut interval_candidates = Vec::with_capacity(g + 1);
        for lower in 0..g {
            interval_candidates.push(self.candidates[lower]);
        }
        interval_candidates.push(pre_monotonic);
        let scheduled_days = calculate_schedule_day(
            &interval_candidates,
            self.config.maximum_interval_days,
            1,
        )?;

        let is_lapse = rating == Rating::Again;
        let enters_learning = (overridden && is_lapse)
            || scheduled_days < self.config.graduating_interval_days;
        let state_after = if enters_learning {
            match self.card.state {
                FsrsState::New | FsrsState::Learning => FsrsState::Learning,
                FsrsState::Review => FsrsState::Relearning,
                FsrsState::Relearning => FsrsState::Relearning,
            }
        } else {
            FsrsState::Review
        };
        let learning_step_after = if enters_learning && step.is_some() {
            self.step_next[g].unwrap_or(0).max(0)
        } else {
            0
        };

        let memory_after = self.memories[g];
        let lapse_increments = self.card.state == FsrsState::Review && is_lapse;
        let next_card = CardState {
            card_id: self.card.card_id.clone(),
            state: state_after,
            stability: memory_after.stability,
            stability_fast: memory_after.stability_fast,
            difficulty: memory_after.difficulty,
            due_at_ms: due_at_ms(self.now_ms, scheduled_days),
            last_reviewed_at_ms: Some(self.now_ms),
            last_rating: Some(rating),
            reps: self.card.reps.saturating_add(1),
            lapses: self
                .card
                .lapses
                .saturating_add(if lapse_increments { 1 } else { 0 }),
            learning_step: learning_step_after,
            scheduled_days,
            created_at_ms: self.card.created_at_ms,
        };
        let fuzzed =
            self.config.enable_fuzz && self.policies[g] >= FUZZ_MIN_INTERVAL_DAYS;

        Ok(StepOutcome {
            card: next_card,
            fuzzed,
            rating,
            reviewed_at_ms: self.now_ms,
            elapsed_days: self.elapsed_days,
            state_before: self.card.state,
            learning_step_before: self.card.learning_step,
            stability_before: self.card.stability,
            stability_fast_before: self.card.stability_fast,
            difficulty_before: self.card.difficulty,
            retrievability_before: self.retrievability_before,
        })
    }
}

fn policy_interval(
    config: &SchedulerConfig,
    rating: Rating,
    step: Option<f64>,
    model_interval: f64,
    has_steps: bool,
) -> f64 {
    let is_lapse = rating == Rating::Again;
    let graduating = config.graduating_interval_days;
    if is_lapse && step.is_none() {
        model_interval
    } else if is_lapse && config.allow_model_override {
        step.unwrap_or(0.0).max(model_interval.min(graduating))
    } else if is_lapse {
        step.unwrap_or(0.0)
    } else if step.is_none() {
        if has_steps {
            model_interval.max(graduating)
        } else {
            model_interval
        }
    } else if config.allow_model_override {
        step.unwrap_or(0.0).max(model_interval)
    } else {
        step.unwrap_or(0.0)
    }
}

/// Grades `card` with `rating` at `now_ms` and returns the next card and
/// review-log snapshots. The input card is never mutated. Invalid cards,
/// invalid configs and out-of-range ratings return `Err`.
pub fn schedule_step(
    card: &CardState,
    rating: Rating,
    now_ms: i64,
    config: &SchedulerConfig,
) -> FsrsResult<StepOutcome> {
    card.validate()?;
    config.validate()?;
    let prepared = PreparedReview::new(card, now_ms, config)?;
    prepared.outcome(rating)
}

/// Computes the outcomes for all four grades at `now_ms`, in Again, Hard,
/// Good, Easy order, sharing one preparation pass. Each element equals the
/// corresponding [`schedule_step`] result.
pub fn schedule_all(
    card: &CardState,
    now_ms: i64,
    config: &SchedulerConfig,
) -> FsrsResult<[StepOutcome; 4]> {
    card.validate()?;
    config.validate()?;
    let prepared = PreparedReview::new(card, now_ms, config)?;
    let mut out = Vec::with_capacity(4);
    for rating in Rating::ALL {
        out.push(prepared.outcome(rating)?);
    }
    out.try_into()
        .map_err(|_| "internal error: expected four outcomes".to_string())
}

// ---------------------------------------------------------------------------
// Weight optimizer
// ---------------------------------------------------------------------------

/// One review event for optimizer training: elapsed fractional days since
/// the previous review and the FSRS grade `1..=4`. The first event of each
/// card initializes memory and elapsed days is ignored.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ReviewEvent {
    pub elapsed_days: f64,
    pub rating: u8,
}

/// Optimizer configuration. `prior` is the starting/official parameter set;
/// `Prior` is regularized toward it. Defaults use [`DEFAULT_WEIGHTS`].
#[derive(Debug, Clone)]
pub struct OptimizeOptions {
    /// Starting parameter set (must be valid). Defaults to official weights.
    pub prior: [f64; PARAM_LEN],
    /// Strength of the L2 prior term (0 disables regularization).
    pub l2_weight: f64,
    /// Hard cap on objective evaluations (deterministic stopping point).
    pub max_evaluations: usize,
    /// Minimum number of trainable (non-first) review events.
    pub min_events: usize,
    /// Minimum number of successful (Hard/Good/Easy) trainable events.
    pub min_successes: usize,
    /// Minimum number of failed (Again) trainable events.
    pub min_failures: usize,
    /// Deterministic cap on the number of card sequences used.
    pub max_sequences: usize,
    /// Deterministic cap on total events used (includes initial events).
    pub max_events: usize,
    /// Initial coordinate step as a fraction of |w_j| (or 5% of the box
    /// range for zero-valued weights).
    pub initial_step_fraction: f64,
    /// Maximum coordinate-descent sweeps over the 34 weights.
    pub max_sweeps: usize,
}

impl Default for OptimizeOptions {
    fn default() -> Self {
        OptimizeOptions {
            prior: DEFAULT_WEIGHTS,
            l2_weight: 0.01,
            max_evaluations: 3000,
            min_events: 30,
            min_successes: 15,
            min_failures: 5,
            max_sequences: 4000,
            max_events: 20_000,
            initial_step_fraction: 0.08,
            max_sweeps: 6,
        }
    }
}

/// Explicit optimizer outcome status. `InsufficientData` is never disguised
/// as a fitted weight set.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OptimizeStatus {
    /// Coordinate descent found a strictly better regularized objective.
    Optimized,
    /// The initial parameter set was already best on the regularized
    /// objective; `weights` equals the prior.
    KeptInitialNoImprovement,
    /// Not enough history (events, successes or failures) to fit weights; no
    /// optimized weights exist.
    InsufficientData,
}

/// Result of [`optimize_weights`].
#[derive(Debug, Clone)]
pub struct OptimizeOutcome {
    /// Fitted weights when `status` is `Optimized` or
    /// `KeptInitialNoImprovement`; equal to the prior otherwise (not a fitted
    /// result when `status == InsufficientData`).
    pub weights: [f64; PARAM_LEN],
    pub status: OptimizeStatus,
    /// Regularized objective at the initial weights, `None` if insufficient.
    pub initial_loss: Option<f64>,
    /// Regularized objective at the returned weights, `None` if insufficient.
    pub final_loss: Option<f64>,
    /// Total events used (including card-initial events).
    pub events_used: usize,
    /// Trainable events (events after the first review of each card).
    pub training_samples: usize,
    /// Objective evaluations performed (including the initial evaluation).
    pub evaluations: usize,
    /// Coordinate-descent sweeps performed.
    pub sweeps: usize,
}

impl OptimizeOutcome {
    /// True when optimized weights strictly improved the objective.
    pub fn improved(&self) -> bool {
        self.status == OptimizeStatus::Optimized
    }
}

/// Deterministic synthetic-free objective: mean binary log-loss of predicted
/// recall over trainable events, plus an L2 prior penalty
/// `l2_weight * mean_j(((w_j - prior_j) / sigma_j)^2)`.
fn mean_logloss(weights: &[f64; PARAM_LEN], sequences: &[Vec<ReviewEvent>]) -> (f64, usize) {
    const P_MIN: f64 = 1e-6;
    let mut sum = 0.0f64;
    let mut count = 0usize;
    for seq in sequences {
        let mut memory: Option<MemoryState> = None;
        for (index, event) in seq.iter().enumerate() {
            let Some(rating) = Rating::from_value(event.rating as i32) else {
                continue;
            };
            if index == 0 || memory.is_none() {
                memory = Some(initial_memory(weights, rating));
                continue;
            }
            let state = memory.unwrap_or_else(|| initial_memory(weights, rating));
            let predicted = retrievability(weights, &state, event.elapsed_days);
            if !predicted.is_finite() {
                return (f64::INFINITY, count);
            }
            let p = clamp(predicted, P_MIN, 1.0 - P_MIN);
            let y = if rating == Rating::Again { 0.0 } else { 1.0 };
            sum += -(y * p.ln() + (1.0 - y) * (1.0 - p).ln());
            count += 1;
            memory = Some(next_memory_state(
                weights,
                Some(state),
                event.elapsed_days,
                rating,
            ));
        }
    }
    let mean = if count > 0 {
        sum / count as f64
    } else {
        f64::INFINITY
    };
    (mean, count)
}

fn prior_penalty(weights: &[f64; PARAM_LEN], prior: &[f64; PARAM_LEN]) -> f64 {
    let mut total = 0.0f64;
    for j in 0..PARAM_LEN {
        let delta = weights[j] - prior[j];
        total += (delta / L2_SIGMAS[j]).powi(2);
    }
    total / PARAM_LEN as f64
}

fn objective(
    weights: &[f64; PARAM_LEN],
    sequences: &[Vec<ReviewEvent>],
    prior: &[f64; PARAM_LEN],
    l2_weight: f64,
) -> f64 {
    let (loss, count) = mean_logloss(weights, sequences);
    if count == 0 || !loss.is_finite() {
        return f64::INFINITY;
    }
    loss + l2_weight * prior_penalty(weights, prior)
}

/// Allowed `[low, high]` range for coordinate `j`, respecting both box bounds
/// and the cross-parameter constraints (`w0<=w1<=w2<=w3`, `w26>=max(w25,0.5)`).
fn coordinate_limits(weights: &[f64; PARAM_LEN], j: usize) -> (f64, f64) {
    let mut low = LOWER_BOUNDS[j];
    let mut high = UPPER_BOUNDS[j];
    match j {
        0 => high = high.min(weights[1]),
        1 => {
            low = low.max(weights[0]);
            high = high.min(weights[2]);
        }
        2 => {
            low = low.max(weights[1]);
            high = high.min(weights[3]);
        }
        3 => low = low.max(weights[2]),
        25 => high = high.min(weights[26]),
        26 => low = low.max(weights[25].max(0.5)),
        _ => {}
    }
    if low > high {
        // Unreachable for a valid weight vector; keep the current value range
        // empty rather than proposing an invalid candidate.
        let current = weights[j];
        (current, current)
    } else {
        (low, high)
    }
}

fn preprocess_sequences(
    sequences: &[Vec<ReviewEvent>],
    max_sequences: usize,
    max_events: usize,
) -> Vec<Vec<ReviewEvent>> {
    let mut out = Vec::new();
    let mut total = 0usize;
    for seq in sequences {
        if out.len() >= max_sequences || total >= max_events {
            break;
        }
        let mut clean = Vec::new();
        for event in seq {
            if Rating::from_value(event.rating as i32).is_none() || !event.elapsed_days.is_finite()
            {
                // Invalid event: truncate this card's history here.
                break;
            }
            clean.push(ReviewEvent {
                elapsed_days: event.elapsed_days.max(0.0),
                rating: event.rating,
            });
        }
        if clean.is_empty() {
            continue;
        }
        let remaining = max_events - total;
        if clean.len() > remaining {
            clean.truncate(remaining);
        }
        if clean.is_empty() {
            break;
        }
        total += clean.len();
        out.push(clean);
    }
    out
}

/// Fits FSRS-7 weights to review history using deterministic coordinate
/// descent (pattern search) on the regularized log-loss objective.
///
/// # Method
///
/// For every card sequence, the FSRS-7 recurrence replays `(elapsed_days,
/// rating)` events from the initial rating; at each trainable event the
/// predicted recall of the pre-review memory state is scored against the
/// outcome (`Again` = 0, `Hard/Good/Easy` = 1) with binary cross-entropy. The
/// objective is mean log-loss plus
/// `l2_weight * mean_j(((w_j - prior_j) / L2_SIGMAS[j])^2)` (the L2 prior
/// sigmas and default prior are from `srs-benchmark` `fsrs_v7.py`).
///
/// Optimization is a deterministic coordinate pattern search that starts at
/// `options.prior` (by default the official optimized [`DEFAULT_WEIGHTS`]),
/// tries `+step` and `-step` along each coordinate within the FSRS-7 box and
/// cross-parameter bounds (`w0<=w1<=w2<=w3`, `w26>=max(w25,0.5)`), accepts
/// strict improvements, expands along accepted directions, halves rejected
/// steps and repeats up to `max_sweeps` sweeps or `max_evaluations`
/// evaluations. There is no randomness and no network access.
///
/// Insufficient or invalid history is reported explicitly. When there are
/// fewer than `min_events` trainable events, fewer than `min_successes`
/// successes, or fewer than `min_failures` lapses, the result has
/// `status == InsufficientData`, `initial_loss == None`, `final_loss == None`,
/// and `weights == options.prior` (the prior is not a fitted result). Callers
/// must check the status; the JNI bridge returns `null` for this case.
///
/// Returns `Err` when the options themselves are invalid (bad prior weights,
/// non-finite/non-positive options).
pub fn optimize_weights(
    sequences: &[Vec<ReviewEvent>],
    options: &OptimizeOptions,
) -> FsrsResult<OptimizeOutcome> {
    validate_array(&options.prior)?;
    if !options.l2_weight.is_finite() || options.l2_weight < 0.0 {
        return Err(format!(
            "l2_weight must be finite and >= 0; got {}",
            options.l2_weight
        ));
    }
    if options.max_evaluations == 0 {
        return Err("max_evaluations must be >= 1".to_string());
    }
    if options.max_sweeps == 0 {
        return Err("max_sweeps must be >= 1".to_string());
    }
    if !options.initial_step_fraction.is_finite() || options.initial_step_fraction <= 0.0 {
        return Err(format!(
            "initial_step_fraction must be finite and > 0; got {}",
            options.initial_step_fraction
        ));
    }
    if options.max_sequences == 0 || options.max_events < 2 {
        return Err("max_sequences must be >= 1 and max_events >= 2".to_string());
    }

    let prior = options.prior;
    let clean = preprocess_sequences(sequences, options.max_sequences, options.max_events);
    let mut events_used = 0usize;
    let mut training_samples = 0usize;
    let mut successes = 0usize;
    let mut failures = 0usize;
    for seq in &clean {
        events_used += seq.len();
        for event in seq.iter().skip(1) {
            training_samples += 1;
            if event.rating == Rating::Again.value() as u8 {
                failures += 1;
            } else {
                successes += 1;
            }
        }
    }

    let insufficient = OptimizeOutcome {
        weights: prior,
        status: OptimizeStatus::InsufficientData,
        initial_loss: None,
        final_loss: None,
        events_used,
        training_samples,
        evaluations: 0,
        sweeps: 0,
    };
    if training_samples < options.min_events
        || successes < options.min_successes
        || failures < options.min_failures
    {
        return Ok(insufficient);
    }

    let initial_objective = objective(&prior, &clean, &prior, options.l2_weight);
    if !initial_objective.is_finite() {
        return Ok(insufficient);
    }

    let mut weights = prior;
    let mut current_objective = initial_objective;
    let mut evaluations = 1usize; // initial objective
    let mut sweeps = 0usize;

    let mut steps = [0.0f64; PARAM_LEN];
    for j in 0..PARAM_LEN {
        let range = UPPER_BOUNDS[j] - LOWER_BOUNDS[j];
        let magnitude = weights[j].abs();
        steps[j] = if magnitude > 1e-9 {
            (options.initial_step_fraction * magnitude).clamp(1e-5 * range, 0.25 * range)
        } else {
            0.05 * range
        };
    }

    'sweeps: for _ in 0..options.max_sweeps {
        sweeps += 1;
        let mut improved_any = false;
        for j in 0..PARAM_LEN {
            if evaluations >= options.max_evaluations {
                break 'sweeps;
            }
            let mut accepted = false;
            for direction in [1.0f64, -1.0f64] {
                if evaluations >= options.max_evaluations {
                    break;
                }
                let (low, high) = coordinate_limits(&weights, j);
                let proposed = (weights[j] + direction * steps[j]).clamp(low, high);
                if (proposed - weights[j]).abs() < 1e-12 {
                    continue;
                }
                let mut candidate = weights;
                candidate[j] = proposed;
                let loss = objective(&candidate, &clean, &prior, options.l2_weight);
                evaluations += 1;
                if loss.is_finite() && loss + 1e-10 < current_objective {
                    weights = candidate;
                    current_objective = loss;
                    accepted = true;
                    improved_any = true;

                    // Expand along the accepted direction while it keeps helping.
                    for _ in 0..6 {
                        if evaluations >= options.max_evaluations {
                            break;
                        }
                        let (low2, high2) = coordinate_limits(&weights, j);
                        let next = (weights[j] + direction * steps[j]).clamp(low2, high2);
                        if (next - weights[j]).abs() < 1e-12 {
                            break;
                        }
                        let mut further = weights;
                        further[j] = next;
                        let next_loss =
                            objective(&further, &clean, &prior, options.l2_weight);
                        evaluations += 1;
                        if next_loss.is_finite() && next_loss + 1e-10 < current_objective {
                            weights = further;
                            current_objective = next_loss;
                        } else {
                            break;
                        }
                    }
                    break;
                }
            }
            if !accepted {
                steps[j] *= 0.5;
                let range = UPPER_BOUNDS[j] - LOWER_BOUNDS[j];
                if steps[j] < 1e-7 * range.max(1e-9) {
                    steps[j] = 0.0;
                }
            }
        }
        if !improved_any || evaluations >= options.max_evaluations {
            break;
        }
    }

    // The coordinate limits guarantee bounds and cross-parameter monotonicity;
    // assert that invariant explicitly rather than trusting it.
    validate_array(&weights)?;

    let gain = initial_objective - current_objective;
    if gain > 1e-7 && weights != prior {
        Ok(OptimizeOutcome {
            weights,
            status: OptimizeStatus::Optimized,
            initial_loss: Some(initial_objective),
            final_loss: Some(current_objective),
            events_used,
            training_samples,
            evaluations,
            sweeps,
        })
    } else {
        Ok(OptimizeOutcome {
            weights: prior,
            status: OptimizeStatus::KeptInitialNoImprovement,
            initial_loss: Some(initial_objective),
            final_loss: Some(initial_objective),
            events_used,
            training_samples,
            evaluations,
            sweeps,
        })
    }
}

/// Convenience wrapper around [`optimize_weights`] with default options.
pub fn optimize_weights_default(sequences: &[Vec<ReviewEvent>]) -> FsrsResult<OptimizeOutcome> {
    optimize_weights(sequences, &OptimizeOptions::default())
}

impl fmt::Display for Rating {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Rating::Again => f.write_str("Again"),
            Rating::Hard => f.write_str("Hard"),
            Rating::Good => f.write_str("Good"),
            Rating::Easy => f.write_str("Easy"),
        }
    }
}

// ---------------------------------------------------------------------------
// Tests
// ---------------------------------------------------------------------------

#[cfg(test)]
mod tests {
    use super::*;

    fn w_default() -> [f64; PARAM_LEN] {
        DEFAULT_WEIGHTS
    }

    fn assert_close(expected: f64, actual: f64, tol: f64, context: &str) {
        assert!(
            (expected - actual).abs() <= tol,
            "{context}: expected {expected}, got {actual} (tolerance {tol})"
        );
    }

    fn assert_relative(expected: f64, actual: f64, rel: f64, context: &str) {
        let allowed = (expected.abs() * rel).max(1e-9);
        assert!(
            (expected - actual).abs() <= allowed,
            "{context}: expected {expected}, got {actual} (allowed {allowed})"
        );
    }

    // ------------------------------------------------------------ parameters

    #[test]
    fn default_weights_match_official_fsrs7_vector_and_validate() {
        let expected = [
            0.1104, 2.2395, 3.9221, 11.7841, 6.1686, 0.6457, 3.6807, 1.9795, 0.0, 1.3826, 0.7024,
            0.5999, 0.8146, 0.6398, 1.0, 1.3207, 0.6707, 3.8668, 0.4416, 0.0934, 1.8631, 0.6162,
            1.0869, 0.1567, 0.0801, 0.2421, 0.9464, 0.1433, 0.7145, 0.0, 0.5667, 0.3734, 0.5333,
            0.3048,
        ];
        assert_eq!(DEFAULT_WEIGHTS.len(), 34);
        assert_eq!(DEFAULT_WEIGHTS, expected);
        assert!(validate_weights(&DEFAULT_WEIGHTS).is_ok());
        assert_eq!(Parameters::default().weights(), &expected);
        assert_eq!(Parameters::from_weights(&expected, false).unwrap().weights(), &expected);
        // Clipping the default is a no-op.
        assert_eq!(clip_weights(&DEFAULT_WEIGHTS).unwrap(), expected);
        assert_eq!(L2_SIGMAS.len(), PARAM_LEN);
        assert!(L2_SIGMAS.iter().all(|v| v.is_finite() && *v > 0.0));
    }

    #[test]
    fn parameter_validation_and_clipping_follow_reference_bounds() {
        assert!(Parameters::from_weights(&[0.5; 33], false).is_err());
        let mut nan_w = DEFAULT_WEIGHTS;
        nan_w[7] = f64::NAN;
        assert!(Parameters::from_weights(&nan_w, false).is_err());
        assert!(Parameters::from_weights(&nan_w, true).is_err());
        assert!(clip_weights(&nan_w).is_err());
        assert!(validate_weights(&nan_w).is_err());

        let mut high = DEFAULT_WEIGHTS;
        high[2] = 101.0;
        assert!(validate_weights(&high).is_err());
        let clipped = clip_weights(&high).unwrap();
        assert_eq!(clipped[2], 100.0);
        assert!(clipped[3] >= clipped[2], "w3 must follow clipped w2 upward");

        // Monotonic w0 <= w1 <= w2 <= w3 enforced by clip.
        let mut non_mono = DEFAULT_WEIGHTS;
        non_mono[0] = 5.0;
        non_mono[1] = 1.0;
        non_mono[2] = 2.0;
        non_mono[3] = 3.0;
        assert!(validate_weights(&non_mono).is_err());
        let clipped = clip_weights(&non_mono).unwrap();
        assert_eq!(&clipped[0..4], &[5.0, 5.0, 5.0, 5.0]);
        assert!(validate_weights(&clipped).is_ok());

        // w26 >= max(w25, 0.5).
        let mut base = DEFAULT_WEIGHTS;
        base[25] = 0.8;
        base[26] = 0.5;
        assert!(validate_weights(&base).is_err());
        let clipped = clip_weights(&base).unwrap();
        assert_eq!(clipped[26], 0.8);
        assert!(validate_weights(&clipped).is_ok());

        let mut low_base = DEFAULT_WEIGHTS;
        low_base[25] = 0.2;
        low_base[26] = 0.3;
        let clipped = clip_weights(&low_base).unwrap();
        assert_eq!(clipped[26], 0.5, "base2 floor is 0.5");

        // Box upper/lower extremes.
        let lows = LOWER_BOUNDS;
        assert!(validate_weights(&lows).is_ok(), "clipped lower bounds must be valid");
        let clipped_low = clip_weights(&lows).unwrap();
        assert!(validate_weights(&clipped_low).is_ok());
        let highs = UPPER_BOUNDS;
        assert!(validate_weights(&highs).is_ok(), "clipped upper bounds must be valid");
        // Index 0 upper is 50, index 1..3 upper is 100.
        assert_eq!(UPPER_BOUNDS[0], 50.0);
        let mut over = DEFAULT_WEIGHTS;
        over[0] = 60.0;
        assert!(validate_weights(&over).is_err());
        assert_eq!(clip_weights(&over).unwrap()[0], 50.0);
    }

    // --------------------------------------------------------------- initial

    #[test]
    fn initial_memory_matches_published_defaults_for_each_rating() {
        let w = w_default();
        let again = initial_memory(&w, Rating::Again);
        assert_close(0.1104, again.stability, 1e-12, "Again S");
        assert_close(0.08832, again.stability_fast, 1e-12, "Again Sf");
        assert_close(6.1686, again.difficulty, 1e-9, "Again D");

        let hard = initial_memory(&w, Rating::Hard);
        assert_close(2.2395, hard.stability, 1e-12, "Hard S");
        assert_close(1.7916, hard.stability_fast, 1e-12, "Hard Sf");
        assert_close(5.2612783127317855, hard.difficulty, 1e-8, "Hard D");

        let good = initial_memory(&w, Rating::Good);
        assert_close(3.9221, good.stability, 1e-12, "Good S");
        assert_close(3.13768, good.stability_fast, 1e-12, "Good Sf");
        assert_close(3.5307239812763354, good.difficulty, 1e-8, "Good D");

        let easy = initial_memory(&w, Rating::Easy);
        assert_close(11.7841, easy.stability, 1e-12, "Easy S");
        assert_close(9.42728, easy.stability_fast, 1e-12, "Easy Sf");
        assert_close(1.0, easy.difficulty, 1e-12, "Easy D clamped");
        assert_close(
            0.2300001738954114,
            initial_difficulty(&w, Rating::Easy),
            1e-9,
            "raw Easy D0",
        );

        let memories = Rating::ALL.map(|r| initial_memory(&w, r));
        for i in 1..4 {
            assert!(memories[i].stability > memories[i - 1].stability);
            assert!(memories[i].stability_fast > memories[i - 1].stability_fast);
        }
    }

    // ------------------------------------------------------- reference vectors

    #[test]
    fn reference_memory_progression_rounded_to_four_decimals() {
        // ts-fsrs algorithm.spec.ts: Again, Good x5 with gaps 0,0,1,3,8,21.
        let w = w_default();
        let ratings = [
            Rating::Again,
            Rating::Good,
            Rating::Good,
            Rating::Good,
            Rating::Good,
            Rating::Good,
        ];
        let gaps = [0.0, 0.0, 1.0, 3.0, 8.0, 21.0];
        // (difficulty, stability, stabilityFast)
        let expected = [
            (6.1686, 0.1104, 0.0883),
            (6.1092, 0.1104, 0.0883),
            (6.0504, 0.9169, 44.4442),
            (5.9922, 3.5338, 193.5973),
            (5.9346, 10.1860, 407.6265),
            (5.8775, 25.9857, 700.5589),
        ];
        let mut memory: Option<MemoryState> = None;
        for i in 0..ratings.len() {
            memory = Some(next_memory_state(&w, memory, gaps[i], ratings[i]));
            let state = memory.unwrap();
            assert_close(expected[i].0, state.difficulty, 6e-4, "difficulty");
            assert_close(expected[i].1, state.stability, 6e-4, "stability");
            assert_close(expected[i].2, state.stability_fast, 6e-4, "stabilityFast");
        }
        // Exact ending vector from the oracle agent's parity notes.
        let last = memory.unwrap();
        assert_close(25.985713, last.stability, 1e-6, "final S");
        assert_close(700.558856, last.stability_fast, 1e-6, "final Sf");
        assert_close(5.87755, last.difficulty, 1e-6, "final D");
    }

    #[test]
    fn reference_histories_match_ts_fsrs_float32_vectors() {
        // (elapsed, rating) -> (S, Sf, D) from ts-fsrs
        // default-scheduler.fsrs7.spec.ts referenceHistories.
        let w = w_default();
        let histories: [(&[(f64, i32)], &[(f64, f64, f64)]); 3] = [
            (
                &[(0.0, 1), (0.0, 3), (1.0, 3), (3.0, 3), (8.0, 3), (21.0, 3)],
                &[
                    (0.1104, 0.08832, 6.1686),
                    (0.11041191, 0.08832, 6.109214),
                    (0.91686124, 44.444206, 6.0504217),
                    (3.5337858, 193.5973, 5.9922175),
                    (10.186002, 407.62646, 5.934595),
                    (25.985723, 700.5589, 5.877549),
                ],
            ),
            (
                &[
                    (0.0, 1),
                    (0.99791664, 1),
                    (0.82361114, 1),
                    (1.0388889, 1),
                    (0.0013888889, 3),
                    (0.0020833334, 3),
                    (0.0020833334, 3),
                    (0.0027777778, 3),
                ],
                &[
                    (0.1104, 0.08832, 6.1686),
                    (0.06706447, 0.016565936, 8.047908),
                    (0.04536918, 0.0034119464, 8.764432),
                    (0.0329967, 0.00074974925, 9.098293),
                    (0.14780034, 2.8802187, 9.009611),
                    (0.24254547, 7.019944, 8.921815),
                    (0.3307042, 10.166433, 8.834897),
                    (0.4365655, 13.619719, 8.748848),
                ],
            ),
            (
                &[
                    (0.0, 4),
                    (0.001, 2),
                    (0.25, 1),
                    (0.0, 3),
                    (1.5, 4),
                    (2.75, 2),
                    (100.5, 1),
                ],
                &[
                    (11.7841, 9.427279, 1.0),
                    (12.22947, 13.9512825, 4.636193),
                    (2.6588404, 0.3485167, 9.259369),
                    (2.6589437, 0.3485167, 9.169076),
                    (5.028668, 25.826185, 8.743264),
                    (7.37282, 65.00047, 9.166955),
                    (2.3163264, 0.89478546, 9.615685),
                ],
            ),
        ];
        for (hi, (history, expected)) in histories.iter().enumerate() {
            let mut memory: Option<MemoryState> = None;
            for (si, &(delta, grade)) in history.iter().enumerate() {
                let rating = Rating::from_value(grade).unwrap();
                memory = Some(next_memory_state(&w, memory, delta, rating));
                let state = memory.unwrap();
                let (es, ef, ed) = expected[si];
                let ctx = format!("history {hi} step {si}");
                assert_relative(es, state.stability, 2e-4, &format!("{ctx} stability"));
                assert_relative(ef, state.stability_fast, 2e-4, &format!("{ctx} Sf"));
                assert_relative(ed, state.difficulty, 2e-4, &format!("{ctx} difficulty"));
            }
        }
    }

    // ------------------------------------------------------- forgetting curve

    #[test]
    fn retrievability_matches_reference_values_and_decays_monotonically() {
        let w = w_default();
        let memory = MemoryState {
            stability: 10.0,
            stability_fast: 8.0,
            difficulty: 5.0,
        };
        assert_close(
            0.99999,
            retrievability(&w, &memory, 0.0),
            1e-12,
            "R(0) rescaled to 0.99999",
        );
        assert_close(
            0.9586187160005835,
            retrievability(&w, &memory, 1.0),
            1e-12,
            "R(1)",
        );
        assert_close(
            0.9096256493177797,
            retrievability(&w, &memory, 10.0),
            1e-12,
            "R(10)",
        );
        let mut previous = 1.0;
        for t in [0.0, 0.001, 0.01, 0.1, 0.5, 1.0, 2.0, 5.0, 10.0, 50.0, 365.0] {
            let r = retrievability(&w, &memory, t);
            assert!(r > 0.0 && r < 1.0, "R({t}) out of range: {r}");
            assert!(r <= previous + 1e-12, "R({t}) must not increase");
            previous = r;
        }
    }

    #[test]
    fn curve_components_derivative_and_difficulty_modulation() {
        let w = w_default();
        let memory = MemoryState {
            stability: 10.0,
            stability_fast: 8.0,
            difficulty: 5.0,
        };
        let c0 = curve(&w, &memory, 0.0);
        assert_close(1.0, c0.fast_recall, 1e-12, "fast recall at 0");
        assert_close(1.0, c0.slow_recall, 1e-12, "slow recall at 0");
        assert!(c0.derivative < 0.0);
        for t in [0.01, 1.0, 10.0] {
            let c = curve(&w, &memory, t);
            assert!(c.fast_recall < c.slow_recall, "fast < slow at {t}");
            assert!(c.retrievability > c.fast_recall && c.retrievability < c.slow_recall);
            assert!(c.fast_weight > 0.0 && c.slow_weight > 0.0);
            let blended =
                (c.fast_weight * c.fast_recall + c.slow_weight * c.slow_recall) / (c.fast_weight + c.slow_weight);
            assert_close(blended * (1.0 - 2e-5) + 1e-5, c.retrievability, 1e-12, "mixture");
        }
        let dt = 1e-5;
        let derivative_at_one = curve(&w, &memory, 1.0).derivative;
        let numerical = (retrievability(&w, &memory, 1.0 + dt)
            - retrievability(&w, &memory, 1.0 - dt))
            / (2.0 * dt);
        assert_close(numerical, derivative_at_one, 1e-6, "derivative");
        assert!(derivative_at_one < 0.0);

        // Difficulty lowers long-term recall; fast component is difficulty-free.
        let easy = MemoryState {
            difficulty: 2.0,
            ..memory
        };
        let hard = MemoryState {
            difficulty: 8.0,
            ..memory
        };
        assert!(retrievability(&w, &hard, 5.0) < retrievability(&w, &easy, 5.0));
        assert_close(0.9566601469182082, retrievability(&w, &easy, 5.0), 1e-9, "easy R(5)");
        assert_close(0.8956511037055311, retrievability(&w, &hard, 5.0), 1e-9, "hard R(5)");
        let easy_curve = curve(&w, &easy, 3.0);
        let hard_curve = curve(&w, &hard, 3.0);
        assert_close(easy_curve.fast_recall, hard_curve.fast_recall, 1e-12, "fast independent of D");
        assert!(easy_curve.slow_recall > hard_curve.slow_recall);
        assert!(easy_curve.slow_weight > hard_curve.slow_weight);
    }

    #[test]
    fn invalid_and_nan_inputs_are_handled_without_panics_or_non_finite_outputs() {
        let w = w_default();
        let memory = MemoryState {
            stability: 10.0,
            stability_fast: 8.0,
            difficulty: 5.0,
        };
        let zero = curve(&w, &memory, 0.0);
        for bad in [-1e-9, -0.001, -1.0, -36500.0, f64::NAN, f64::NEG_INFINITY, f64::INFINITY] {
            let c = curve(&w, &memory, bad);
            assert_eq!(c.retrievability, zero.retrievability, "elapsed {bad}");
            assert_eq!(c.derivative, zero.derivative, "elapsed {bad}");
        }
        let nan_memory = MemoryState {
            stability: f64::NAN,
            stability_fast: f64::NAN,
            difficulty: f64::NAN,
        };
        let r = retrievability(&w, &nan_memory, 3.0);
        assert!(r.is_finite() && r > 0.0 && r < 1.0, "NaN memory gives finite R: {r}");
        let inf_memory = MemoryState {
            stability: f64::INFINITY,
            stability_fast: f64::NEG_INFINITY,
            difficulty: f64::INFINITY,
        };
        let r = retrievability(&w, &inf_memory, 3.0);
        assert!(r.is_finite());
        let next = next_memory_state(&w, Some(nan_memory), f64::NAN, Rating::Good);
        assert!(next.stability.is_finite() && next.stability_fast.is_finite() && next.difficulty.is_finite());
        assert!((S_MIN..=S_MAX).contains(&next.stability));
        assert!((D_MIN..=D_MAX).contains(&next.difficulty));

        // Explicit errors for invalid retention / stability / interval inputs.
        assert!(next_interval_for_state(&w, &memory, 0.0).is_err());
        assert!(next_interval_for_state(&w, &memory, 1.0).is_err());
        assert!(next_interval_for_state(&w, &memory, f64::NAN).is_err());
        assert!(next_interval_for_state(&w, &memory, f64::INFINITY).is_err());
        assert!(next_interval_for_stability(&w, f64::NAN, 0.9).is_err());
        assert!(next_interval_for_stability(&w, 10.0, -0.1).is_err());
        assert!(fuzz_range(10.0, f64::NAN, 36500.0).is_err());
        assert!(fuzz_range(-1.0, 0.0, 36500.0).is_err());
        assert!(fuzz_range(10.0, 0.0, 0.0).is_err());
        assert!(apply_fuzz(-1.0, 0.0, false, 36500.0, "s").is_err());
        assert!(calculate_schedule_day(&[], 36500.0, 0).is_err());
        assert!(calculate_schedule_day(&[f64::NAN], 36500.0, 0).is_err());
        assert!(MemoryState::new(0.0, 1.0, 5.0).is_err());
        assert!(MemoryState::new(1.0, 40_000.0, 5.0).is_err());
        assert!(MemoryState::new(f64::NAN, 1.0, 5.0).is_err());
    }

    // ---------------------------------------------------------- next state

    #[test]
    fn reference_next_states_from_ten_eight_five() {
        let w = w_default();
        let memory = MemoryState {
            stability: 10.0,
            stability_fast: 8.0,
            difficulty: 5.0,
        };
        let lapse = next_memory_state(&w, Some(memory), 10.0, Rating::Again);
        assert_close(2.43025089, lapse.stability, 1e-6, "Again S");
        assert_close(0.41938694, lapse.stability_fast, 1e-6, "Again Sf");
        assert_close(9.04004204, lapse.difficulty, 1e-6, "Again D");

        let immediate = next_memory_state(&w, Some(memory), 0.0, Rating::Again);
        assert_close(2.25778377, immediate.stability, 1e-6, "immediate Again S");
        assert_close(0.10059476, immediate.stability_fast, 1e-6, "immediate Again Sf");

        let hard = next_memory_state(&w, Some(memory), 10.0, Rating::Hard);
        assert_close(6.976685, hard.difficulty, 1e-6, "Hard D");
        assert_close(18.25271431, hard.stability, 1e-6, "Hard S");
        assert_close(120.51947198, hard.stability_fast, 1e-6, "Hard Sf");

        let good = next_memory_state(&w, Some(memory), 10.0, Rating::Good);
        assert_close(4.9523, good.difficulty, 1e-6, "Good D");
        assert_close(22.89889701, good.stability, 1e-6, "Good S");
        assert_close(190.60219406, good.stability_fast, 1e-6, "Good Sf");

        let easy = next_memory_state(&w, Some(memory), 10.0, Rating::Easy);
        assert_close(2.927915, easy.difficulty, 1e-6, "Easy D");
        assert_close(22.89889701, easy.stability, 1e-6, "Easy S");
        assert_close(206.47032472, easy.stability_fast, 1e-6, "Easy Sf");
        assert!(earlier_order(&[again_d(&lapse), hard.difficulty, good.difficulty, easy.difficulty]));
        assert!(hard.stability_fast < good.stability_fast);
        assert!(good.stability_fast < easy.stability_fast);
    }

    // Helpers for readable ordering assertions.
    fn again_d(state: &MemoryState) -> f64 {
        state.difficulty
    }
    fn earlier_order(values: &[f64]) -> bool {
        values.windows(2).all(|pair| pair[0] > pair[1])
    }

    #[test]
    fn difficulty_update_matches_damping_and_mean_reversion() {
        let w = w_default();
        let d = 5.0;
        let d0_easy_raw = initial_difficulty(&w, Rating::Easy);
        let memory = MemoryState {
            stability: 10.0,
            stability_fast: 8.0,
            difficulty: d,
        };
        let r = retrievability(&w, &memory, 10.0);
        let good = next_memory_state(&w, Some(memory), 10.0, Rating::Good);
        let hard = next_memory_state(&w, Some(memory), 10.0, Rating::Hard);
        let easy = next_memory_state(&w, Some(memory), 10.0, Rating::Easy);
        let again = next_memory_state(&w, Some(memory), 10.0, Rating::Again);
        // R cancels for non-lapse ratings.
        assert_close(0.01 * d0_easy_raw + 0.99 * d, good.difficulty, 1e-7, "Good D exact");
        assert_close(
            0.01 * d0_easy_raw + 0.99 * (d + w[6] * (10.0 - d) / 9.0),
            hard.difficulty,
            1e-7,
            "Hard D exact",
        );
        assert_close(
            0.01 * d0_easy_raw + 0.99 * (d - w[6] * (10.0 - d) / 9.0),
            easy.difficulty,
            1e-7,
            "Easy D exact",
        );
        assert_close(
            0.01 * d0_easy_raw + 0.99 * (d + (2.0 * w[6] * (r + 0.1)) * (10.0 - d) / 9.0),
            again.difficulty,
            1e-7,
            "Again D uses (R+0.1)",
        );
    }

    #[test]
    fn successful_reviews_never_decrease_stability_and_lapse_caps_fast_trace() {
        let w = w_default();
        let memories = [
            MemoryState { stability: 10.0, stability_fast: 8.0, difficulty: 5.0 },
            MemoryState { stability: 0.5, stability_fast: 0.4, difficulty: 7.0 },
            MemoryState { stability: 500.0, stability_fast: 400.0, difficulty: 2.0 },
        ];
        for memory in memories {
            for elapsed in [0.0, 0.01, 1.0, 5.0, 10.0, 30.0, 300.0] {
                for rating in [Rating::Hard, Rating::Good, Rating::Easy] {
                    let next = next_memory_state(&w, Some(memory), elapsed, rating);
                    assert!(next.stability + 1e-9 >= memory.stability);
                    assert!(next.stability_fast + 1e-9 >= memory.stability_fast);
                    assert!((S_MIN..=S_MAX).contains(&next.stability));
                    assert!((S_MIN..=S_MAX).contains(&next.stability_fast));
                    assert!((D_MIN..=D_MAX).contains(&next.difficulty));
                }
                let again = next_memory_state(&w, Some(memory), elapsed, Rating::Again);
                assert!(again.stability <= memory.stability + 1e-9, "Again never grows S");
                assert!(again.stability_fast <= memory.stability_fast + 1e-9, "Again never grows Sf");
                assert!(
                    again.stability_fast <= again.stability * 0.8 + 1e-9,
                    "post-lapse fast cap"
                );
                assert!(again.difficulty >= memory.difficulty - 1e-9);
            }
        }
    }

    #[test]
    fn same_day_reviews_use_fractional_elapsed_days() {
        let w = w_default();
        let after_first = initial_memory(&w, Rating::Good);
        let at_zero = next_memory_state(&w, Some(after_first), 0.0, Rating::Good);
        let after_two_minutes =
            next_memory_state(&w, Some(after_first), 2.0 / 1440.0, Rating::Good);
        let after_one_day = next_memory_state(&w, Some(after_first), 1.0, Rating::Good);
        assert_ne!(at_zero, after_two_minutes);
        assert_ne!(at_zero, after_one_day);
        assert_ne!(after_two_minutes, after_one_day);

        assert_close(3.92275425, at_zero.stability, 1e-7, "at zero S");
        assert_close(3.13768, at_zero.stability_fast, 1e-7, "at zero Sf");
        assert_close(3.49771674, at_zero.difficulty, 1e-7, "at zero D");
        assert_close(4.93056754, after_two_minutes.stability, 1e-7, "2min S");
        assert_close(14.81730996, after_two_minutes.stability_fast, 1e-7, "2min Sf");
        assert_close(3.49771674, after_two_minutes.difficulty, 1e-7, "2min D");
        assert!(at_zero.stability < after_two_minutes.stability);
        assert!(after_two_minutes.stability < after_one_day.stability);
        // First review ignores elapsed time and initializes from rating.
        assert_eq!(
            initial_memory(&w, Rating::Hard),
            next_memory_state(&w, None, 123.0, Rating::Hard)
        );
    }

    #[test]
    fn repeated_lapses_and_easy_reviews_stay_bounded() {
        let w = w_default();
        let mut memory = initial_memory(&w, Rating::Again);
        for _ in 0..60 {
            memory = next_memory_state(&w, Some(memory), 0.0, Rating::Again);
            assert!((S_MIN..=S_MAX).contains(&memory.stability));
            assert!((S_MIN..=S_MAX).contains(&memory.stability_fast));
            assert!((D_MIN..=D_MAX).contains(&memory.difficulty));
            assert!(
                memory.stability_fast <= (memory.stability * 0.8).max(S_MIN) + 1e-9,
                "fast cap after repeated lapses"
            );
        }
        assert!(memory.difficulty > 9.8, "difficulty converged to {}", memory.difficulty);
        let mut easy = initial_memory(&w, Rating::Easy);
        for _ in 0..30 {
            easy = next_memory_state(&w, Some(easy), 1.0, Rating::Easy);
            assert!((S_MIN..=S_MAX).contains(&easy.stability));
            assert!((D_MIN..=D_MAX).contains(&easy.difficulty));
        }
        assert!(easy.difficulty <= 1.0 + 1e-9);
        assert!(easy.stability > 100.0);
    }

    #[test]
    fn custom_parameters_change_math() {
        let mut weights = DEFAULT_WEIGHTS;
        weights[2] = 5.0;
        let custom = Parameters::from_weights(&weights, false).unwrap().weights().to_owned();
        let memory = initial_memory(&custom, Rating::Good);
        assert_eq!(memory.stability, 5.0);
        assert_eq!(memory.stability_fast, 4.0);
        assert_ne!(memory, initial_memory(&DEFAULT_WEIGHTS, Rating::Good));
    }

    // ----------------------------------------------------------- next interval

    #[test]
    fn interval_solver_matches_reference_values_and_hits_retention() {
        let w = w_default();
        let memory = MemoryState {
            stability: 10.0,
            stability_fast: 8.0,
            difficulty: 5.0,
        };
        let expectations = [
            (0.7, 493.3443907406999),
            (0.8, 86.65346663960428),
            (0.9, 12.750801944882769),
            (0.95, 2.0461024623163544),
            (0.99, 0.0029574449844001075),
        ];
        let mut previous = f64::INFINITY;
        for (retention, expected) in expectations {
            let interval = next_interval_for_state(&w, &memory, retention).unwrap();
            assert_relative(expected, interval, 1e-6, &format!("interval at {retention}"));
            let recall = retrievability(&w, &memory, interval);
            assert_close(retention, recall, 1e-3, "solved interval must hit retention");
            assert!(interval < previous, "higher retention shortens interval");
            previous = interval;
        }
        let by_rating = [
            (Rating::Again, 3.827564746804539e-5),
            (Rating::Hard, 0.5974611740746611),
            (Rating::Good, 4.777721809269843),
            (Rating::Easy, 53.86951316227517),
        ];
        for (rating, expected) in by_rating {
            let interval = next_interval_for_state(&w, &initial_memory(&w, rating), 0.90).unwrap();
            assert_relative(expected, interval, 1e-6, &format!("initial interval {rating}"));
        }
    }

    #[test]
    fn interval_solver_handles_boundaries_and_symmetric_convenience() {
        let w = w_default();
        let memory = MemoryState {
            stability: 10.0,
            stability_fast: 8.0,
            difficulty: 5.0,
        };
        assert_eq!(next_interval_for_state(&w, &memory, 0.9999).unwrap(), 0.0);
        let tiny = next_interval_for_state(&w, &memory, 0.9998).unwrap();
        assert!(tiny > 0.0 && tiny < 0.01);
        assert_close(0.9998, retrievability(&w, &memory, tiny), 1e-3, "tiny interval");

        let symmetric = MemoryState {
            stability: 10.0,
            stability_fast: 10.0,
            difficulty: 5.0,
        };
        assert_close(
            next_interval_for_state(&w, &symmetric, 0.90).unwrap(),
            next_interval_for_stability(&w, 10.0, 0.90).unwrap(),
            1e-12,
            "symmetric convenience",
        );

        let saturated = MemoryState {
            stability: S_MAX,
            stability_fast: S_MAX,
            difficulty: D_MAX,
        };
        for retention in [0.5, 0.01, 0.95] {
            let interval = next_interval_for_state(&w, &saturated, retention).unwrap();
            assert!(interval.is_finite() && interval > 0.0 && interval <= S_MAX);
        }
        let minimum = MemoryState {
            stability: S_MIN,
            stability_fast: S_MIN,
            difficulty: D_MIN,
        };
        let tiny_interval = next_interval_for_state(&w, &minimum, 0.9).unwrap();
        assert!(tiny_interval.is_finite() && tiny_interval > 0.0);

        // Interval at exactly DR_MAX or beyond returns 0 even though retention
        // values >= 1 are rejected.
        let almost = next_interval_for_state(&w, &memory, 0.9998999).unwrap();
        assert!(almost > 0.0);
    }

    #[test]
    fn scale_memory_to_interval_matches_fsrs_rs_tests() {
        let mut alternate = DEFAULT_WEIGHTS;
        alternate[23] = 0.2;
        alternate[27] = 0.7;
        alternate[29] = 0.2;
        alternate[30] = 0.8;
        for weights in [DEFAULT_WEIGHTS, alternate] {
            for difficulty in [1.0, 5.0, 9.5] {
                for ratio in [0.3, 0.8, 1.5] {
                    for retention in [0.8, 0.9, 0.95] {
                        for target in [1.0, 30.0, 100.0] {
                            let state = scale_memory_to_interval(
                                &weights,
                                target,
                                retention,
                                difficulty,
                                7.0,
                                7.0 * ratio,
                            )
                            .unwrap();
                            assert_eq!(state.difficulty, difficulty);
                            assert_relative(ratio, state.stability_fast / state.stability, 1e-6, "ratio");
                            let solved = next_interval_for_state(&weights, &state, retention).unwrap();
                            let tolerance = (target * 1e-3f64).max(0.02);
                            assert!(
                                (solved - target).abs() < tolerance,
                                "d={difficulty} ratio={ratio} ret={retention} target={target} solved={solved}"
                            );
                        }
                    }
                }
            }
        }
        // Out-of-range intervals clamp to stability bounds.
        let huge = scale_memory_to_interval(&DEFAULT_WEIGHTS, 1e9, 0.95, 5.0, 1.0, 0.8).unwrap();
        assert_close(S_MAX, huge.stability, 1e-9, "huge interval clamps to S_MAX");
        let tiny = scale_memory_to_interval(&DEFAULT_WEIGHTS, 1e-6, 0.9, 5.0, 1.0, 0.8).unwrap();
        assert!(tiny.stability >= S_MIN);
        // Invalid inputs error.
        assert!(scale_memory_to_interval(&DEFAULT_WEIGHTS, f64::NAN, 0.9, 5.0, 1.0, 0.8).is_err());
        assert!(scale_memory_to_interval(&DEFAULT_WEIGHTS, 10.0, 0.0, 5.0, 1.0, 0.8).is_err());
        assert!(scale_memory_to_interval(&DEFAULT_WEIGHTS, 10.0, 1.0, 5.0, 1.0, 0.8).is_err());
        assert!(scale_memory_to_interval(&DEFAULT_WEIGHTS, 10.0, 0.9, f64::NAN, 1.0, 0.8).is_err());
        assert!(scale_memory_to_interval(&DEFAULT_WEIGHTS, 10.0, 0.9, 5.0, 0.0, 0.8).is_err());
        assert!(scale_memory_to_interval(&DEFAULT_WEIGHTS, 10.0, 0.9, 5.0, 1.0, -1.0).is_err());
    }

    // ------------------------------------------------------------------- fuzz

    #[test]
    fn fuzz_helpers_match_ts_fsrs_reference_vectors() {
        let vectors = [
            ("ja|猫1", 0.9831684620585293),
            ("ja|猫2", 0.9118748062755913),
            ("cardA1", 0.9442872118670493),
            ("abc1", 0.7676944474224001),
            ("zzz2", 0.3344190721400082),
            ("", 0.6112444521859288),
        ];
        for (seed, factor) in vectors {
            assert_close(factor, seeded_factor(seed), 1e-15, &format!("seed {seed:?}"));
            let f = seeded_factor(seed);
            assert!((0.0..1.0).contains(&f));
        }
        assert_eq!(fnv1a32("cardA1"), 0x8FD7_8F51);
        assert_eq!(fnv1a32(""), 0x811c_9dc5);
        assert_eq!(seeded_factor("ja|猫1"), seeded_factor("ja|猫1"), "deterministic");
        assert_ne!(seeded_factor("ja|猫1"), seeded_factor("ja|猫2"));
    }

    #[test]
    fn fuzz_range_and_apply_match_reference_table_and_caps() {
        let cases = [
            (2.5, 2.0, 4.0),
            (3.0, 2.0, 4.0),
            (5.0, 4.0, 6.0),
            (7.0, 5.0, 9.0),
            (10.0, 8.0, 12.0),
            (20.0, 17.0, 23.0),
            (50.0, 46.0, 54.0),
            (100.0, 93.0, 107.0),
        ];
        for (interval, min, max) in cases {
            let (lo, hi) = fuzz_range(interval, 0.0, 36_500.0).unwrap();
            assert_eq!(lo, min, "min for {interval}");
            assert_eq!(hi, max, "max for {interval}");
        }
        // Cap follows the capped interval.
        let capped = fuzz_range(1000.0, 0.0, 100.0).unwrap();
        assert_eq!(capped, (93.0, 100.0));
        // Never before elapsed + 1 day when capped > elapsed.
        let elapsed20 = fuzz_range(20.0, 19.5, 36_500.0).unwrap();
        assert!(elapsed20.0 >= 20.5 && elapsed20.0 <= elapsed20.1);
        let overdue = fuzz_range(20.0, 100.0, 36_500.0).unwrap();
        assert_eq!(overdue, (17.0, 23.0));
        let tiny_max = fuzz_range(10.0, 0.0, 1.5).unwrap();
        assert_eq!(tiny_max, (1.5, 1.5));

        // Custom ranges.
        let custom = [(0.0, f64::INFINITY, 0.0)];
        assert_eq!(fuzz_range_with(10.0, 0.0, 36_500.0, &custom).unwrap(), (9.0, 11.0));
        let wide = [(2.5, f64::INFINITY, 0.5)];
        assert_eq!(fuzz_range_with(10.0, 0.0, 36_500.0, &wide).unwrap(), (5.0, 15.0));
        assert!(fuzz_range_with(10.0, 0.0, 36_500.0, &[(-1.0, 5.0, 0.1)]).is_err());
        assert!(fuzz_range_with(10.0, 0.0, 36_500.0, &[(10.0, 5.0, 0.1)]).is_err());
        assert!(fuzz_range_with(10.0, 0.0, 36_500.0, &[(2.5, 7.0, -0.1)]).is_err());

        // Disabled / short intervals pass through capped.
        assert_eq!(apply_fuzz(10.0, 0.0, false, 36_500.0, "seed").unwrap(), 10.0);
        assert_eq!(apply_fuzz(10.0, 0.0, false, 3.0, "seed").unwrap(), 3.0);
        assert_eq!(
            apply_fuzz(1.0 / 1440.0, 0.0, true, 36_500.0, "ja|猫1").unwrap(),
            1.0 / 1440.0
        );
        assert_eq!(apply_fuzz(2.499999, 0.0, true, 36_500.0, "ja|猫1").unwrap(), 2.499999);
        let at_threshold = apply_fuzz(2.5, 0.0, true, 36_500.0, "ja|猫1").unwrap();
        assert_eq!(at_threshold, at_threshold.floor());
        assert!((2.0..=4.0).contains(&at_threshold));

        // Deterministic integer results within bounds for many seeds.
        let seeds = ["a1", "card-1", "ja|猫1", "ja|猫7", "zzz2", "", "long-card-identifier-1234567890"];
        let intervals = [2.5, 3.0, 4.9, 7.0, 10.0, 19.99, 20.0, 53.87, 100.0, 365.0, 1000.0];
        for interval in intervals {
            for elapsed in [0.0, 1.0, 5.5, 19.5, 25.0] {
                let (lo, hi) = fuzz_range(interval, elapsed, 36_500.0).unwrap();
                for seed in seeds {
                    let a = apply_fuzz(interval, elapsed, true, 36_500.0, seed).unwrap();
                    let b = apply_fuzz(interval, elapsed, true, 36_500.0, seed).unwrap();
                    assert_eq!(a, b, "deterministic");
                    assert_eq!(a, a.floor(), "integer result");
                    assert!(a >= lo.floor() && a <= hi, "{a} outside [{lo}, {hi}]");
                }
            }
        }
        for seed in seeds {
            let v = apply_fuzz(100.0, 0.0, true, 5.0, seed).unwrap();
            assert!((2.0..=5.0).contains(&v));
        }
    }

    // -------------------------------------------------- learning steps / days

    #[test]
    fn learning_steps_and_schedule_day_match_reference_behaviour() {
        let steps = [1.0, 10.0];
        let new = calculate_learning_steps(FsrsState::New, 0, &steps);
        assert_eq!(new[0], Some(StepSchedule { minutes: 1.0, next_step: 0 }));
        assert_eq!(new[1], Some(StepSchedule { minutes: 5.5, next_step: 0 }));
        assert_eq!(new[2], Some(StepSchedule { minutes: 10.0, next_step: 1 }));
        assert_eq!(new[3], None);
        assert_eq!(new[0].unwrap().interval_days(), Some(1.0 / 1440.0));
        assert_eq!(new[1].unwrap().interval_days(), Some(5.5 / 1440.0));
        assert_eq!(new[2].unwrap().interval_days(), Some(10.0 / 1440.0));

        let step1 = calculate_learning_steps(FsrsState::Learning, 1, &steps);
        assert_eq!(step1[0], Some(StepSchedule { minutes: 1.0, next_step: 0 }));
        assert_eq!(step1[1], Some(StepSchedule { minutes: 5.5, next_step: 1 }));
        assert_eq!(step1[2], None, "no Good step after the last step");

        let review = calculate_learning_steps(FsrsState::Review, 0, &[10.0]);
        assert_eq!(review[0], Some(StepSchedule { minutes: 10.0, next_step: 0 }));
        assert_eq!(review[1], None);
        assert_eq!(review[2], None);
        assert_eq!(review[3], None);

        // RELEARNING uses the non-REVIEW branch.
        let relearn = calculate_learning_steps(FsrsState::Relearning, 0, &[10.0]);
        assert_eq!(relearn[0], Some(StepSchedule { minutes: 10.0, next_step: 0 }));
        assert_eq!(relearn[1], Some(StepSchedule { minutes: 15.0, next_step: 0 }));
        assert_eq!(relearn[2], None);

        // Single custom step: Hard = 1.5x, Good has no step.
        let single = calculate_learning_steps(FsrsState::New, 0, &[2.0]);
        assert_eq!(single[1], Some(StepSchedule { minutes: 3.0, next_step: 0 }));
        assert_eq!(single[2], None);

        // Empty / out-of-range step index produce no steps.
        assert!(calculate_learning_steps(FsrsState::New, 0, &[]).iter().all(Option::is_none));
        assert!(calculate_learning_steps(FsrsState::New, 2, &steps).iter().all(Option::is_none));

        // Tiny steps round to zero seconds and carry no interval.
        assert_eq!(StepSchedule { minutes: 0.001, next_step: 0 }.interval_days(), None);
        assert_eq!(StepSchedule { minutes: 0.0, next_step: 0 }.interval_days(), None);
        assert_eq!(
            StepSchedule { minutes: 0.01, next_step: 0 }.interval_days(),
            Some(1.0 / 86400.0)
        );

        // calculate_schedule_day reference cases.
        let ten_minutes = 10.0 / 1440.0;
        let tie = calculate_schedule_day(&[ten_minutes; 4], 36_500.0, 1).unwrap();
        assert_close(ten_minutes + 3.0 / 86400.0, tie, 1e-15, "sub-day tie");
        assert_eq!(
            calculate_schedule_day(&[ten_minutes], 36_500.0, 1).unwrap(),
            ten_minutes
        );
        assert_close(
            ten_minutes + 1.0 / 86400.0,
            calculate_schedule_day(&[ten_minutes, ten_minutes, ten_minutes], 36_500.0, 2).unwrap(),
            1e-15,
            "double lapse",
        );
        assert_close(
            15.0 / 1440.0,
            calculate_schedule_day(&[ten_minutes, 5.5 / 1440.0, 15.0 / 1440.0], 36_500.0, 1).unwrap(),
            1e-15,
            "mixed sub-day",
        );
        assert_close(
            ten_minutes + 1.0 / 86400.0,
            calculate_schedule_day(&[ten_minutes, 5.5 / 1440.0, ten_minutes], 36_500.0, 1).unwrap(),
            1e-15,
            "nudged tie",
        );
        assert_close(
            6.0,
            calculate_schedule_day(&[ten_minutes, 0.6, 5.0, 5.2], 36_500.0, 1).unwrap(),
            1e-15,
            "day jump",
        );
        assert_close(
            6.2,
            calculate_schedule_day(&[2.5, 5.2, 5.2], 36_500.0, 1).unwrap(),
            1e-15,
            "Good advances by a day",
        );
        assert_close(
            5.0,
            calculate_schedule_day(&[2.0, 1.5, 5.0], 36_500.0, 1).unwrap(),
            1e-15,
            "5.0 survives",
        );
        let shared = [5.0, 5.0, 5.0, 5.0];
        let results: Vec<f64> = (0..4)
            .map(|i| calculate_schedule_day(&shared[..=i], 36_500.0, 2).unwrap())
            .collect();
        assert_eq!(results, vec![5.0, 5.0, 6.0, 7.0]);
        assert_eq!(calculate_schedule_day(&[10.0], 2.0, 1).unwrap(), 2.0);
        assert_eq!(calculate_schedule_day(&[1.0, 5.0, 9.0], 2.0, 1).unwrap(), 2.0);
        assert_eq!(calculate_schedule_day(&[0.0; 4], 36_500.0, 1).unwrap(), 0.0);
    }

    // -------------------------------------------------------------- scheduler

    const T0: i64 = 1_700_000_000_000;

    fn default_config() -> SchedulerConfig {
        SchedulerConfig::default()
    }

    #[test]
    fn new_card_is_new_due_immediately_and_has_no_memory() {
        let card = CardState::new("ja|猫", T0).unwrap();
        assert_eq!(card.state, FsrsState::New);
        assert!(!card.has_memory());
        assert!(card.memory_state().is_none());
        assert_eq!(card.stability, 0.0);
        assert_eq!(card.stability_fast, 0.0);
        assert_eq!(card.difficulty, 0.0);
        assert_eq!(card.due_at_ms, T0);
        assert_eq!(card.created_at_ms, T0);
        assert!(card.last_reviewed_at_ms.is_none());
        assert!(card.is_due_at(T0));
        assert!(!card.is_due_at(T0 - 1));
        assert_eq!(card.elapsed_days_at(T0 + 12345), 0.0);
        assert_eq!(card.days_until_due(T0), 0.0);
        assert!(CardState::new("", T0).is_err());
        assert!(CardState::new("   ", T0).is_err());
    }

    #[test]
    fn new_card_default_policy_for_all_four_ratings() {
        let config = default_config();
        let card = CardState::new("ja|猫", T0).unwrap();
        let expected = [
            (Rating::Again, FsrsState::Learning, 1.0 / 1440.0, 60_000i64),
            (Rating::Hard, FsrsState::Learning, 0.5974611740746611, 51_620_645),
            (Rating::Good, FsrsState::Review, 4.777721809269843, 412_795_164),
            (Rating::Easy, FsrsState::Review, 53.86951316227517, 4_654_325_937),
        ];
        let preview = schedule_all(&card, T0, &config).unwrap();
        for (index, (rating, state, interval, due_offset)) in expected.iter().enumerate() {
            let p = &preview[index];
            assert_eq!(p.rating, *rating);
            assert_eq!(p.card.state, *state, "state for {rating}");
            assert_relative(*interval, p.card.scheduled_days, 1e-9, "interval");
            assert_eq!(p.card.due_at_ms, T0 + *due_offset, "due offset");
            assert_eq!(p.card.due_at_ms, due_at_ms(T0, p.card.scheduled_days));
            assert_eq!(p.card.last_reviewed_at_ms, Some(T0));
            assert_eq!(p.card.last_rating, Some(*rating));
            assert_eq!(p.card.reps, 1);
            assert_eq!(p.card.lapses, 0);
            assert_eq!(p.card.learning_step, 0);
            assert_eq!(p.card.created_at_ms, T0);
            assert_eq!(p.elapsed_days, 0.0);
            assert!(p.retrievability_before.is_none());
            assert_eq!(p.state_before, FsrsState::New);
            assert_eq!(p.learning_step_before, 0);
            assert_eq!(p.stability_before, 0.0);
            assert_eq!(p.stability_fast_before, 0.0);
            assert_eq!(p.difficulty_before, 0.0);
            assert!(!p.fuzzed);
            let initial = initial_memory(&DEFAULT_WEIGHTS, *rating);
            assert_eq!(p.card.stability, initial.stability);
            assert_eq!(p.card.stability_fast, initial.stability_fast);
            assert_eq!(p.card.difficulty, initial.difficulty);

            // schedule_step must equal the matching schedule_all entry.
            let single = schedule_step(&card, *rating, T0, &config).unwrap();
            assert_eq!(&single, p);
        }
        // Preview does not mutate or depend on the input card.
        assert_eq!(card, CardState::new("ja|猫", T0).unwrap());
        assert_eq!(preview[0].card.due_at_ms - T0, 60_000);
        assert_eq!(preview[1].card.state, FsrsState::Learning);
        assert_eq!(preview[2].card.state, FsrsState::Review);
        let initial_easy = initial_memory(&DEFAULT_WEIGHTS, Rating::Easy);
        assert_eq!(initial_easy.difficulty, 1.0);
    }

    #[test]
    fn again_then_good_follows_learning_steps_and_graduates() {
        let config = default_config();
        let base = CardState::new("ja|猫", T0).unwrap();
        let first = schedule_step(&base, Rating::Again, T0, &config).unwrap();
        assert_eq!(first.card.state, FsrsState::Learning);
        assert_eq!(first.card.learning_step, 0);
        assert_eq!(first.card.due_at_ms, T0 + 60_000);
        assert_eq!(first.card.lapses, 0);

        let at_due = first.card.due_at_ms;
        let second = schedule_step(&first.card, Rating::Good, at_due, &config).unwrap();
        assert_eq!(second.card.state, FsrsState::Learning);
        assert_eq!(second.card.learning_step, 1);
        assert_relative(1.0 / 1440.0, second.elapsed_days, 1e-9, "elapsed");
        assert_relative(0.019074306727580908, second.card.scheduled_days, 1e-6, "interval");
        assert_eq!(second.card.due_at_ms, at_due + 1_648_020);
        assert_eq!(second.card.reps, 2);
        assert_eq!(second.card.lapses, 0);
        assert_close(0.41502251, second.card.stability, 1e-7, "S");
        assert_close(10.26968277, second.card.stability_fast, 1e-7, "Sf");
        assert_close(6.109214, second.card.difficulty, 1e-7, "D");
        assert_eq!(
            second.card.memory_state().unwrap(),
            next_memory_state(
                &DEFAULT_WEIGHTS,
                first.card.memory_state(),
                second.elapsed_days,
                Rating::Good
            )
        );

        let third = schedule_step(&second.card, Rating::Good, second.card.due_at_ms, &config).unwrap();
        assert_eq!(third.card.state, FsrsState::Review);
        assert_eq!(third.card.learning_step, 0);
        assert_eq!(third.card.scheduled_days, 1.0);
        assert_eq!(third.card.due_at_ms, second.card.due_at_ms + DAY_MS);
        assert!(third.retrievability_before.unwrap() > 0.9);
        let inner_interval =
            next_interval_for_state(&DEFAULT_WEIGHTS, &third.card.memory_state().unwrap(), 0.9)
                .unwrap();
        assert_close(0.17784328318679832, inner_interval, 1e-6, "post-review model interval");
        assert_eq!(third.card.lapses, 0);
        assert_eq!(third.card.reps, 3);

        let fourth = schedule_step(&third.card, Rating::Good, third.card.due_at_ms, &config).unwrap();
        assert_eq!(fourth.card.state, FsrsState::Review);
        assert_eq!(fourth.card.scheduled_days, 2.0);
        assert_eq!(fourth.card.due_at_ms, third.card.due_at_ms + 2 * DAY_MS);
        assert_close(0.8335665579016899, fourth.retrievability_before.unwrap(), 1e-6, "R before");
        let model_good = next_interval_for_state(
            &DEFAULT_WEIGHTS,
            &fourth.card.memory_state().unwrap(),
            0.9,
        )
        .unwrap();
        assert_close(1.8394341540959183, model_good, 1e-4, "Good model interval");
        assert_eq!(fourth.stability_before, third.card.stability);
        assert_eq!(fourth.difficulty_before, third.card.difficulty);
    }

    #[test]
    fn repeated_good_reviews_grow_intervals_monotonically() {
        let config = default_config();
        let mut card = CardState::new("ja|猫", T0).unwrap();
        let expected_intervals = [
            4.777721809269843,
            26.167346521364625,
            92.43714562449328,
            292.9969551354635,
            885.2541227117944,
        ];
        let expected_stability = [3.9221, 10.93837435, 30.59258613, 85.80116383, 241.30608693];
        let expected_difficulty = [3.53072398, 3.49771674, 3.46503957, 3.43268918, 3.40066229];
        let mut previous = 0.0;
        let mut now = T0;
        for i in 0..expected_intervals.len() {
            if i > 0 {
                now = card.due_at_ms;
            }
            let info = schedule_step(&card, Rating::Good, now, &config).unwrap();
            assert_eq!(info.card.state, FsrsState::Review);
            assert_eq!(info.card.reps, (i + 1) as i32);
            assert_eq!(info.card.lapses, 0);
            assert_eq!(info.card.learning_step, 0);
            assert_relative(expected_intervals[i], info.card.scheduled_days, 1e-6, "interval");
            assert_relative(expected_stability[i], info.card.stability, 1e-5, "stability");
            assert_relative(expected_difficulty[i], info.card.difficulty, 1e-5, "difficulty");
            assert!(info.card.scheduled_days > previous, "interval must grow");
            if i > 0 {
                assert!(info.card.scheduled_days > previous * 2.0);
                assert_close(0.9, info.retrievability_before.unwrap(), 1e-4, "R at due");
            }
            assert_eq!(info.card.due_at_ms, now + due_at_ms(0, info.card.scheduled_days));
            previous = info.card.scheduled_days;
            card = info.card;
        }
    }

    #[test]
    fn preview_intervals_are_ordered_after_easy_and_good() {
        let config = default_config();
        let base = CardState::new("ja|猫", T0).unwrap();
        let new_preview = schedule_all(&base, T0, &config).unwrap();
        for i in 0..3 {
            assert!(new_preview[i].card.scheduled_days < new_preview[i + 1].card.scheduled_days);
        }

        let easy = schedule_step(&base, Rating::Easy, T0, &config).unwrap().card;
        let at_due = schedule_all(&easy, easy.due_at_ms, &config).unwrap();
        assert_eq!(at_due[0].card.state, FsrsState::Relearning);
        assert_eq!(at_due[1].card.state, FsrsState::Review);
        assert_eq!(at_due[2].card.state, FsrsState::Review);
        assert_eq!(at_due[3].card.state, FsrsState::Review);
        assert_relative(0.05963359691329396, at_due[0].card.scheduled_days, 1e-6, "Again after Easy");
        assert_relative(64.37175998617958, at_due[1].card.scheduled_days, 1e-6, "Hard");
        assert_relative(233.22422107467153, at_due[2].card.scheduled_days, 1e-6, "Good");
        assert_relative(234.22422107467153, at_due[3].card.scheduled_days, 1e-6, "Easy bumped");
        for i in 0..3 {
            assert!(at_due[i].card.scheduled_days < at_due[i + 1].card.scheduled_days);
        }

        let good = schedule_step(&base, Rating::Good, T0, &config).unwrap().card;
        let good_preview = schedule_all(&good, good.due_at_ms, &config).unwrap();
        assert_relative(10.0 / 1440.0, good_preview[0].card.scheduled_days, 1e-9, "relearning step");
        assert_relative(8.231375844208939, good_preview[1].card.scheduled_days, 1e-6, "Hard");
        assert_relative(26.167346521364625, good_preview[2].card.scheduled_days, 1e-6, "Good");
        assert_relative(52.82974980324238, good_preview[3].card.scheduled_days, 1e-6, "Easy");
        assert_eq!(good_preview[0].card.state, FsrsState::Relearning);
        let again_model = next_interval_for_state(
            &DEFAULT_WEIGHTS,
            &good_preview[0].card.memory_state().unwrap(),
            0.9,
        )
        .unwrap();
        assert_relative(0.001286391265164402, again_model, 1e-9, "Again model interval");
    }

    #[test]
    fn failing_review_resets_to_relearning_and_counts_lapse() {
        let config = default_config();
        let base = CardState::new("ja|猫", T0).unwrap();
        let easy = schedule_step(&base, Rating::Easy, T0, &config).unwrap();
        assert_eq!(easy.card.state, FsrsState::Review);
        let review_due = easy.card.due_at_ms;

        let again = schedule_step(&easy.card, Rating::Again, review_due, &config).unwrap();
        assert_eq!(again.card.state, FsrsState::Relearning);
        assert_eq!(again.state_before, FsrsState::Review);
        assert_eq!(again.card.lapses, 1);
        assert_eq!(again.card.reps, 2);
        assert_eq!(again.card.learning_step, 0);
        assert_relative(0.05963359691329396, again.card.scheduled_days, 1e-6, "lapse interval");
        assert_eq!(again.card.due_at_ms, review_due + due_at_ms(0, again.card.scheduled_days));
        assert_close(2.75240661, again.card.stability, 1e-6, "S");
        assert_close(0.49468254, again.card.stability_fast, 1e-6, "Sf");
        assert_close(8.280086, again.card.difficulty, 1e-6, "D");
        assert!(again.card.stability < easy.card.stability);
        assert!(again.card.stability_fast < easy.card.stability_fast);
        assert!(again.card.difficulty > easy.card.difficulty);
        assert!(again.card.stability_fast <= again.card.stability * 0.8 + 1e-9);
        assert_relative(0.9, again.retrievability_before.unwrap(), 1e-4, "R before lapse");
        assert_relative(53.86951316227517, again.elapsed_days, 1e-9, "elapsed");

        let relearn_good =
            schedule_step(&again.card, Rating::Good, again.card.due_at_ms, &config).unwrap();
        assert_eq!(relearn_good.card.state, FsrsState::Review);
        assert_eq!(relearn_good.card.lapses, 1);
        assert_eq!(relearn_good.card.reps, 3);
        assert_eq!(relearn_good.card.learning_step, 0);
        assert_relative(1.1913663925686655, relearn_good.card.scheduled_days, 1e-6, "relearn interval");
        assert_eq!(
            relearn_good.card.due_at_ms,
            again.card.due_at_ms + due_at_ms(0, relearn_good.card.scheduled_days)
        );
        assert_close(4.54539364, relearn_good.card.stability, 1e-6, "S");
        assert_close(22.11647333, relearn_good.card.stability_fast, 1e-6, "Sf");
        assert_close(8.19958514, relearn_good.card.difficulty, 1e-6, "D");
        assert_relative(0.9, relearn_good.retrievability_before.unwrap(), 1e-4, "R");
    }

    #[test]
    fn overridden_lapse_always_relearns_and_lapse_on_learning_is_not_counted() {
        let config = default_config();
        let huge = CardState {
            card_id: "big".to_string(),
            state: FsrsState::Review,
            stability: 500.0,
            stability_fast: 400.0,
            difficulty: 5.0,
            due_at_ms: T0,
            last_reviewed_at_ms: Some(T0 - DAY_MS),
            last_rating: Some(Rating::Good),
            reps: 20,
            lapses: 0,
            learning_step: 0,
            scheduled_days: 1.0,
            created_at_ms: T0 - 100 * DAY_MS,
        };
        let info = schedule_step(&huge, Rating::Again, T0, &config).unwrap();
        let model_again = next_interval_for_state(
            &DEFAULT_WEIGHTS,
            &info.card.memory_state().unwrap(),
            0.9,
        )
        .unwrap();
        assert_close(12.357873608165784, model_again, 1e-6, "Again model interval");
        assert_eq!(info.card.scheduled_days, 1.0);
        assert_eq!(info.card.state, FsrsState::Relearning);
        assert_eq!(info.card.due_at_ms, T0 + DAY_MS);
        assert_eq!(info.card.lapses, 1);
        assert_eq!(info.card.reps, 21);
        assert_eq!(info.card.learning_step, 0);
        assert_close(28.608353, info.card.stability, 1e-6, "S");
        assert_close(0.659899, info.card.stability_fast, 1e-6, "Sf");
        assert_close(9.396451, info.card.difficulty, 1e-6, "D");
        assert!(info.card.stability_fast <= info.card.stability * 0.8 + 1e-9);

        let mut no_override = default_config();
        no_override.allow_model_override = false;
        let plain = schedule_step(&huge, Rating::Again, T0, &no_override).unwrap();
        assert_eq!(plain.card.scheduled_days, 10.0 / 1440.0);
        assert_eq!(plain.card.state, FsrsState::Relearning);
        assert_eq!(plain.card.due_at_ms, T0 + 10 * MINUTE_MS);
        assert_eq!(plain.card.lapses, 1);

        // Again on LEARNING stays LEARNING and does not increment lapses.
        let base = CardState::new("ja|猫", T0).unwrap();
        let learning = schedule_step(&base, Rating::Again, T0, &config).unwrap().card;
        assert_eq!(learning.lapses, 0);
        let again = schedule_step(&learning, Rating::Again, learning.due_at_ms, &config).unwrap();
        assert_eq!(again.card.state, FsrsState::Learning);
        assert_eq!(again.card.lapses, 0);
        assert_eq!(again.card.scheduled_days, 1.0 / 1440.0);
        assert_eq!(again.card.due_at_ms, learning.due_at_ms + MINUTE_MS);
        assert_eq!(again.card.reps, 2);
        assert_eq!(again.card.learning_step, 0);
        assert_eq!(again.state_before, FsrsState::Learning);
    }

    #[test]
    fn allow_model_override_false_and_empty_steps_policies() {
        let base = CardState::new("ja|猫", T0).unwrap();
        let mut strict = default_config();
        strict.allow_model_override = false;
        let p = schedule_all(&base, T0, &strict).unwrap();
        assert_eq!(p[0].card.state, FsrsState::Learning);
        assert_eq!(p[0].card.scheduled_days, 1.0 / 1440.0);
        assert_eq!(p[0].card.due_at_ms - T0, 60_000);
        assert_eq!(p[1].card.state, FsrsState::Learning);
        assert_eq!(p[1].card.scheduled_days, 5.5 / 1440.0);
        assert_eq!(p[1].card.due_at_ms - T0, 330_000);
        assert_eq!(p[1].card.learning_step, 0);
        assert_eq!(p[2].card.state, FsrsState::Learning);
        assert_eq!(p[2].card.scheduled_days, 10.0 / 1440.0);
        assert_eq!(p[2].card.due_at_ms - T0, 600_000);
        assert_eq!(p[2].card.learning_step, 1);
        assert_eq!(p[3].card.state, FsrsState::Review);
        assert_relative(53.86951316227517, p[3].card.scheduled_days, 1e-9, "Easy");
        assert_eq!(p[3].card.due_at_ms - T0, 4_654_325_937);

        let after_again = schedule_step(&base, Rating::Again, T0, &strict).unwrap().card;
        let after_good = schedule_step(&after_again, Rating::Good, after_again.due_at_ms, &strict).unwrap();
        assert_eq!(after_good.card.state, FsrsState::Learning);
        let graduated = schedule_step(&after_good.card, Rating::Good, after_good.card.due_at_ms, &strict).unwrap();
        assert_eq!(graduated.card.state, FsrsState::Review);
        assert_eq!(graduated.card.scheduled_days, 1.0);

        let mut custom = strict.clone();
        custom.learning_steps = vec![2.0];
        let cp = schedule_all(&base, T0, &custom).unwrap();
        assert_eq!(cp[0].card.scheduled_days, 2.0 / 1440.0);
        assert_eq!(cp[1].card.scheduled_days, 3.0 / 1440.0);
        assert_eq!(cp[1].card.state, FsrsState::Learning);
        assert_relative(4.777721809269843, cp[2].card.scheduled_days, 1e-9, "Good model");
        assert_eq!(cp[2].card.state, FsrsState::Review);
        assert_eq!(cp[2].card.learning_step, 0);

        // Pure model scheduling with empty step lists.
        let mut pure = default_config();
        pure.learning_steps = vec![];
        pure.relearning_steps = vec![];
        let pp = schedule_all(&base, T0, &pure).unwrap();
        assert_eq!(pp[0].card.state, FsrsState::Learning);
        assert_relative(3.827564746804539e-5, pp[0].card.scheduled_days, 1e-6, "model Again");
        assert_eq!(pp[0].card.due_at_ms - T0, 3307);
        assert_eq!(pp[1].card.state, FsrsState::Learning);
        assert_eq!(pp[2].card.state, FsrsState::Review);
        assert_eq!(pp[3].card.state, FsrsState::Review);

        let good_card = schedule_step(&base, Rating::Good, T0, &pure).unwrap().card;
        let again_preview = schedule_all(&good_card, good_card.due_at_ms, &pure).unwrap();
        assert_relative(0.001286391265164402, again_preview[0].card.scheduled_days, 1e-6, "model lapse");
        assert_eq!(again_preview[0].card.state, FsrsState::Relearning);
        assert_eq!(again_preview[0].card.learning_step, 0);
        assert_eq!(again_preview[1].card.state, FsrsState::Review);
    }

    #[test]
    fn high_retention_shortens_intervals_and_stays_in_learning_when_under_a_day() {
        let base = CardState::new("ja|猫", T0).unwrap();
        let normal = default_config();
        let mut strict = default_config();
        strict.desired_retention = 0.97;
        let normal_preview = schedule_all(&base, T0, &normal).unwrap();
        let strict_preview = schedule_all(&base, T0, &strict).unwrap();
        for i in 0..4 {
            assert!(strict_preview[i].card.scheduled_days <= normal_preview[i].card.scheduled_days + 1e-12);
        }
        let good = &strict_preview[2];
        assert_eq!(good.card.state, FsrsState::Learning);
        assert_eq!(good.card.learning_step, 1);
        assert_relative(0.011679746926441971, good.card.scheduled_days, 1e-6, "Good at 97%");
        let easy = &strict_preview[3];
        assert_eq!(easy.card.state, FsrsState::Review);
        assert_relative(3.779605568605003, easy.card.scheduled_days, 1e-6, "Easy at 97%");
        assert_eq!(strict_preview[0].card.scheduled_days, 1.0 / 1440.0);
        assert_eq!(strict_preview[1].card.scheduled_days, 5.5 / 1440.0);
        assert_eq!(strict_preview[1].card.state, FsrsState::Learning);
    }

    #[test]
    fn overdue_and_early_reviews_use_actual_fractional_elapsed_time() {
        let config = default_config();
        let base = CardState::new("ja|猫", T0).unwrap();
        let first = schedule_step(&base, Rating::Good, T0, &config).unwrap();
        let card = first.card.clone();
        let due = card.due_at_ms;

        assert!(!card.is_due_at(due - 1));
        assert!(card.is_due_at(due));
        assert!(card.is_due_at(due + 1));
        assert_close(1.0 / DAY_MS as f64, card.days_until_due(due - 1), 1e-15, "days until due");
        assert_eq!(card.days_until_due(due), 0.0);
        assert_close(-1.0, card.days_until_due(due + DAY_MS), 1e-15, "overdue days");

        let at_due = schedule_step(&card, Rating::Good, due, &config).unwrap();
        assert_relative(0.9, at_due.retrievability_before.unwrap(), 1e-5, "R at due");
        assert_relative(4.777721805555555, at_due.elapsed_days, 1e-12, "elapsed at due");
        assert_relative(26.167346521364625, at_due.card.scheduled_days, 1e-6, "interval at due");

        let one_day_late = schedule_step(&card, Rating::Good, due + DAY_MS, &config).unwrap();
        assert_relative(5.777721805555555, one_day_late.elapsed_days, 1e-12, "elapsed +1d");
        assert_close(0.8930260675280691, one_day_late.retrievability_before.unwrap(), 1e-6, "R +1d");
        assert_relative(27.766712232539202, one_day_late.card.scheduled_days, 1e-6, "interval +1d");

        let ten_days_late = schedule_step(&card, Rating::Good, due + 10 * DAY_MS, &config).unwrap();
        assert_relative(14.777721805555556, ten_days_late.elapsed_days, 1e-12, "elapsed +10d");
        assert_close(0.8508188037449351, ten_days_late.retrievability_before.unwrap(), 1e-6, "R +10d");
        assert_relative(37.97183227825469, ten_days_late.card.scheduled_days, 1e-6, "interval +10d");
        assert!(ten_days_late.retrievability_before.unwrap() < one_day_late.retrievability_before.unwrap());
        assert!(one_day_late.retrievability_before.unwrap() < at_due.retrievability_before.unwrap());

        let slightly_early = schedule_step(&card, Rating::Good, due - 1, &config).unwrap();
        assert_relative(
            (due - 1 - card.last_reviewed_at_ms.unwrap()) as f64 / DAY_MS as f64,
            slightly_early.elapsed_days,
            1e-15,
            "early elapsed",
        );
        assert_relative(0.9, slightly_early.retrievability_before.unwrap(), 1e-5, "R early");
    }

    #[test]
    fn same_day_scheduler_reviews_use_fractional_elapsed_days() {
        let config = default_config();
        let base = CardState::new("ja|猫", T0).unwrap();
        let first = schedule_step(&base, Rating::Good, T0, &config).unwrap();
        let card = first.card.clone();

        let immediate = schedule_step(&card, Rating::Good, T0, &config).unwrap();
        assert_eq!(immediate.elapsed_days, 0.0);
        assert_eq!(immediate.card.state, FsrsState::Review);
        assert_relative(4.840794430319076, immediate.card.scheduled_days, 1e-6, "immediate interval");
        assert_close(3.92275425, immediate.card.stability, 1e-7, "S");
        assert_close(3.13768, immediate.card.stability_fast, 1e-7, "Sf");
        assert_close(3.49771674, immediate.card.difficulty, 1e-7, "D");
        assert_eq!(immediate.card.due_at_ms, T0 + due_at_ms(0, immediate.card.scheduled_days));
        assert!(immediate.card.scheduled_days > first.card.scheduled_days);

        let two_minutes_later = T0 + 2 * MINUTE_MS;
        let second = schedule_step(&card, Rating::Good, two_minutes_later, &config).unwrap();
        assert_relative(2.0 / 1440.0, second.elapsed_days, 1e-15, "2min elapsed");
        assert_relative(7.760085947600137, second.card.scheduled_days, 1e-6, "2min interval");
        assert_close(4.93056754, second.card.stability, 1e-7, "S");
        assert_close(14.81730996, second.card.stability_fast, 1e-7, "Sf");
        assert_close(3.49771674, second.card.difficulty, 1e-7, "D");
        assert_eq!(second.card.due_at_ms, two_minutes_later + due_at_ms(0, second.card.scheduled_days));

        let one_hour_later = schedule_step(&card, Rating::Good, T0 + 60 * MINUTE_MS, &config).unwrap();
        assert_relative(60.0 / 1440.0, one_hour_later.elapsed_days, 1e-15, "1h elapsed");
        assert_relative(12.527369708384155, one_hour_later.card.scheduled_days, 1e-6, "1h interval");
        assert_close(6.46084171, one_hour_later.card.stability, 1e-7, "S");
        assert_close(62.61717813, one_hour_later.card.stability_fast, 1e-7, "Sf");
        assert_ne!(second.card.memory_state(), immediate.card.memory_state());
        assert_ne!(second.card.memory_state(), one_hour_later.card.memory_state());
        let after_one_day = schedule_step(&card, Rating::Good, T0 + DAY_MS, &config).unwrap();
        assert_ne!(second.card.scheduled_days, after_one_day.card.scheduled_days);
    }

    #[test]
    fn day_math_is_fixed_milliseconds_and_timezone_free() {
        assert_eq!(DAY_MS, 86_400_000);
        assert_eq!(elapsed_days_between(Some(0), DAY_MS), 1.0);
        assert_eq!(due_at_ms(0, 0.5), 43_200_000);
        assert_eq!(due_at_ms(0, 10.0 / 1440.0), 600_000);
        assert_eq!(due_at_ms(T0, 2.5), T0 + 216_000_000);
        // DST-like 23-hour gap is 23/24 of a fixed day (no calendar involved).
        let before = 1_804_000_000_000i64;
        let after = before + 23 * 3_600_000;
        assert_close(23.0 / 24.0, elapsed_days_between(Some(before), after), 1e-15, "23h");
        assert!(elapsed_days_between(Some(before), after) < 1.0);
        // Non-positive elapsed time clamps to zero; negative timestamps are not used.
        assert_eq!(elapsed_days_between(Some(T0 + 100), T0), 0.0);
        assert_eq!(elapsed_days_between(Some(T0), T0), 0.0);
        assert_eq!(elapsed_days_between(None, T0), 0.0);
        // Extreme values saturate instead of panicking.
        assert_eq!(due_at_ms(i64::MAX, 10.0), i64::MAX);
        assert_eq!(due_at_ms(T0, f64::NAN), T0);
        assert_eq!(due_at_ms(T0, -2.0), T0);
    }

    #[test]
    fn preview_equals_review_for_all_states_ratings_and_fuzz_modes() {
        for fuzz in [false, true] {
            let mut config = default_config();
            config.enable_fuzz = fuzz;
            let base = CardState::new("ja|猫", T0).unwrap();
            let learning = schedule_step(&base, Rating::Again, T0, &config).unwrap().card;
            let review = schedule_step(&base, Rating::Good, T0, &config).unwrap().card;
            let relearning = schedule_step(&review, Rating::Again, review.due_at_ms, &config)
                .unwrap()
                .card;
            let cards = [
                (base.clone(), T0),
                (learning.clone(), learning.due_at_ms),
                (review.clone(), review.due_at_ms),
                (relearning.clone(), relearning.due_at_ms),
            ];
            for (card, now) in cards {
                let original = card.clone();
                let preview = schedule_all(&card, now, &config).unwrap();
                for (i, rating) in Rating::ALL.into_iter().enumerate() {
                    let actual = schedule_step(&card, rating, now, &config).unwrap();
                    assert_eq!(actual, preview[i], "state={:?} rating={rating} fuzz={fuzz}", card.state);
                }
                assert_eq!(card, original, "input mutated");
            }
        }
    }

    #[test]
    fn fuzzing_is_deterministic_ordered_and_bounded_in_scheduler() {
        let plain = default_config();
        let mut fuzzed_cfg = default_config();
        fuzzed_cfg.enable_fuzz = true;
        let base = CardState::new("ja|猫", T0).unwrap();
        let preview = schedule_all(&base, T0, &fuzzed_cfg).unwrap();
        assert_eq!(preview[0].card.scheduled_days, 1.0 / 1440.0);
        assert!(!preview[0].fuzzed);
        assert_relative(0.5974611740746611, preview[1].card.scheduled_days, 1e-9, "Hard");
        assert!(!preview[1].fuzzed);
        assert_eq!(preview[2].card.scheduled_days, 6.0);
        assert!(preview[2].fuzzed);
        assert_eq!(preview[3].card.scheduled_days, 59.0);
        assert!(preview[3].fuzzed);
        let easy_info = schedule_step(&base, Rating::Easy, T0, &fuzzed_cfg).unwrap();
        assert_eq!(easy_info.card.scheduled_days, 59.0);
        assert_eq!(easy_info.card.due_at_ms, T0 + 59 * DAY_MS);

        let easy = easy_info.card;
        let next_preview = schedule_all(&easy, easy.due_at_ms, &fuzzed_cfg).unwrap();
        for (i, rating) in Rating::ALL.into_iter().enumerate() {
            let again = schedule_step(&easy, rating, easy.due_at_ms, &fuzzed_cfg).unwrap();
            assert_eq!(again, next_preview[i], "deterministic across calls {rating}");
        }
        for i in 0..2 {
            assert!(next_preview[i].card.scheduled_days < next_preview[i + 1].card.scheduled_days);
        }
        assert!(next_preview[2].card.scheduled_days <= next_preview[3].card.scheduled_days);

        let good_after_easy = schedule_step(&easy, Rating::Good, easy.due_at_ms, &fuzzed_cfg).unwrap();
        assert_eq!(good_after_easy.card.scheduled_days, 254.0);
        assert!(good_after_easy.fuzzed);
        assert_eq!(good_after_easy.card.due_at_ms, easy.due_at_ms + 254 * DAY_MS);
        let plain_good = schedule_step(&easy, Rating::Good, easy.due_at_ms, &plain).unwrap();
        assert_ne!(plain_good.card.scheduled_days, good_after_easy.card.scheduled_days);
        let bounds = fuzz_range(241.5769357904212, 59.0, 36_500.0).unwrap();
        assert!(
            good_after_easy.card.scheduled_days >= bounds.0
                && good_after_easy.card.scheduled_days <= bounds.1
        );

        let mut other = easy.clone();
        other.card_id = "ja|犬".to_string();
        let other_info = schedule_step(&other, Rating::Good, easy.due_at_ms, &fuzzed_cfg).unwrap();
        assert_ne!(other_info.card.scheduled_days, good_after_easy.card.scheduled_days);
        let repeat = schedule_step(&other, Rating::Good, easy.due_at_ms, &fuzzed_cfg).unwrap();
        assert_eq!(repeat.card.scheduled_days, other_info.card.scheduled_days);

        // Seed is cardId + (reps + 1): fuzz seed for a new card is "ja|猫1".
        assert_eq!(format!("{}{}", "ja|猫", 1), "ja|猫1");
    }

    #[test]
    fn maximum_interval_caps_and_custom_parameters_apply() {
        let base = CardState::new("ja|猫", T0).unwrap();
        let mut capped_cfg = default_config();
        capped_cfg.maximum_interval_days = 2.0;
        let preview = schedule_all(&base, T0, &capped_cfg).unwrap();
        for p in &preview {
            assert!(p.card.scheduled_days <= 2.0 + 1e-12);
        }
        assert_eq!(preview[0].card.scheduled_days, 1.0 / 1440.0);
        assert_relative(0.5974611740746611, preview[1].card.scheduled_days, 1e-9, "Hard");
        assert_eq!(preview[1].card.state, FsrsState::Learning);
        assert_eq!(preview[2].card.scheduled_days, 2.0);
        assert_eq!(preview[3].card.scheduled_days, 2.0);
        assert_eq!(preview[2].card.state, FsrsState::Review);
        let easy = schedule_step(&base, Rating::Easy, T0, &capped_cfg).unwrap();
        assert_eq!(easy.card.scheduled_days, 2.0);
        assert_eq!(easy.card.due_at_ms, T0 + 2 * DAY_MS);
        let inner = next_interval_for_state(&DEFAULT_WEIGHTS, &easy.card.memory_state().unwrap(), 0.9).unwrap();
        assert_relative(53.86951316227517, inner, 1e-6, "model interval uncapped");

        // Custom weights: raise Good initial stability to 5.0.
        let mut custom_weights = DEFAULT_WEIGHTS;
        custom_weights[2] = 5.0;
        let mut custom_cfg = default_config();
        custom_cfg.parameters = Parameters::from_weights(&custom_weights, false).unwrap();
        let info = schedule_step(&base, Rating::Good, T0, &custom_cfg).unwrap();
        assert_eq!(info.card.stability, 5.0);
        assert_eq!(info.card.stability_fast, 4.0);
        assert_relative(7.221945250648232, info.card.scheduled_days, 1e-6, "custom interval");
        assert_eq!(info.card.state, FsrsState::Review);
        assert!(info.card.scheduled_days > schedule_step(&base, Rating::Good, T0, &default_config()).unwrap().card.scheduled_days);
        let preview = schedule_all(&base, T0, &custom_cfg).unwrap();
        assert_eq!(preview[2].card, info.card);
    }

    #[test]
    fn stats_counters_track_reps_and_lapses_across_states() {
        let config = default_config();
        let mut card = CardState::new("ja|猫", T0).unwrap();
        card = schedule_step(&card, Rating::Again, T0, &config).unwrap().card;
        assert_eq!((card.reps, card.lapses, card.state), (1, 0, FsrsState::Learning));
        card = schedule_step(&card, Rating::Again, card.due_at_ms, &config).unwrap().card;
        assert_eq!((card.reps, card.lapses), (2, 0));
        card = schedule_step(&card, Rating::Good, card.due_at_ms, &config).unwrap().card;
        assert_eq!((card.reps, card.lapses, card.state), (3, 0, FsrsState::Learning));
        card = schedule_step(&card, Rating::Good, card.due_at_ms, &config).unwrap().card;
        assert_eq!((card.reps, card.lapses, card.state), (4, 0, FsrsState::Review));
        card = schedule_step(&card, Rating::Again, card.due_at_ms, &config).unwrap().card;
        assert_eq!((card.reps, card.lapses, card.state), (5, 1, FsrsState::Relearning));
        card = schedule_step(&card, Rating::Again, card.due_at_ms, &config).unwrap().card;
        assert_eq!((card.reps, card.lapses, card.state), (6, 1, FsrsState::Relearning));
        card = schedule_step(&card, Rating::Good, card.due_at_ms, &config).unwrap().card;
        assert_eq!((card.reps, card.lapses, card.state), (7, 1, FsrsState::Review));
        card = schedule_step(&card, Rating::Easy, card.due_at_ms, &config).unwrap().card;
        assert_eq!(card.reps, 8);
    }

    #[test]
    fn invalid_config_and_cards_are_rejected_with_explicit_errors() {
        let base = CardState::new("ja|猫", T0).unwrap();
        let bad_configs: Vec<SchedulerConfig> = {
            let mut v = Vec::new();
            let mut c = default_config();
            c.graduating_interval_days = 0.0;
            v.push(c);
            let mut c = default_config();
            c.graduating_interval_days = -1.0;
            v.push(c);
            let mut c = default_config();
            c.graduating_interval_days = f64::NAN;
            v.push(c);
            let mut c = default_config();
            c.maximum_interval_days = 0.0;
            v.push(c);
            let mut c = default_config();
            c.maximum_interval_days = f64::INFINITY;
            v.push(c);
            let mut c = default_config();
            c.desired_retention = 1.5;
            v.push(c);
            let mut c = default_config();
            c.learning_steps = vec![1.0, f64::NAN];
            v.push(c);
            let mut c = default_config();
            c.relearning_steps = vec![-5.0];
            v.push(c);
            v
        };
        for (i, cfg) in bad_configs.iter().enumerate() {
            assert!(schedule_step(&base, Rating::Good, T0, cfg).is_err(), "bad config #{i}");
            assert!(schedule_all(&base, T0, cfg).is_err(), "bad config #{i}");
        }
        let invalid_cards = [
            CardState { stability: 5.0, stability_fast: 0.0, difficulty: 5.0, ..base.clone() },
            CardState { stability: 5.0, stability_fast: 4.0, difficulty: 0.0, ..base.clone() },
            CardState { stability: f64::NAN, ..base.clone() },
            CardState { stability: 1e-9, stability_fast: 1e-9, difficulty: 5.0, ..base.clone() },
            CardState { reps: -1, ..base.clone() },
            CardState { lapses: -1, ..base.clone() },
            CardState { learning_step: -1, ..base.clone() },
            CardState { scheduled_days: -0.5, ..base.clone() },
            CardState { scheduled_days: f64::NAN, ..base.clone() },
            CardState { due_at_ms: T0, last_reviewed_at_ms: Some(T0 - DAY_MS), ..base.clone() },
        ];
        for (i, card) in invalid_cards.iter().enumerate() {
            let is_valid_memory = *card == CardState { due_at_ms: T0, last_reviewed_at_ms: Some(T0 - DAY_MS), ..base.clone() };
            if is_valid_memory {
                // The last entry is actually valid: a REVIEW card with last review 1 day ago.
                assert!(card.validate().is_ok(), "valid card #{i} rejected");
                continue;
            }
            assert!(card.validate().is_err(), "invalid card #{i} accepted");
            assert!(schedule_step(card, Rating::Good, T0, &default_config()).is_err(), "invalid card #{i} scheduled");
        }
    }

    #[test]
    fn encoding_matches_documented_abi_layout() {
        let base = CardState::new("ja|猫", T0).unwrap();
        let outcome = schedule_step(&base, Rating::Good, T0, &default_config()).unwrap();
        let raw = encode_step_outcome(&outcome);
        assert_eq!(raw.len(), STEP_RESULT_LEN);
        assert_eq!(raw[0], FsrsState::Review.code() as f64);
        assert_eq!(raw[1], outcome.card.stability);
        assert_eq!(raw[2], outcome.card.stability_fast);
        assert_eq!(raw[3], outcome.card.difficulty);
        assert_eq!(raw[4] as i64, outcome.card.due_at_ms);
        assert_eq!(raw[5] as i64, T0);
        assert_eq!(raw[6], 3.0);
        assert_eq!(raw[7], 1.0);
        assert_eq!(raw[8], 0.0);
        assert_eq!(raw[9], 0.0);
        assert_eq!(raw[10], outcome.card.scheduled_days);
        assert_eq!(raw[11] as i64, T0);
        assert_eq!(raw[12], 0.0);
        assert_eq!(raw[13], 0.0);
        assert!(raw[14].is_nan());
        assert_eq!(raw[15], FsrsState::New.code() as f64);
        assert_eq!(raw[16], 0.0);
        assert_eq!(raw[17], 0.0);
        assert_eq!(raw[18], 0.0);
        assert_eq!(raw[19], 0.0);
        assert_eq!(raw[20], 3.0);
        assert_eq!(raw[21] as i64, T0);

        // After a second review, retrievabilityBefore is present and stateBefore is Review.
        let second = schedule_step(&outcome.card, Rating::Again, outcome.card.due_at_ms, &default_config()).unwrap();
        let raw2 = encode_step_outcome(&second);
        assert_eq!(raw2[15], FsrsState::Review.code() as f64);
        assert!(raw2[14].is_finite() && raw2[14] > 0.8 && raw2[14] < 1.0);
        assert_eq!(raw2[17], outcome.card.stability);
        assert_eq!(raw2[6], 1.0);
    }

    // --------------------------------------------------------------- optimizer

    struct Lcg(u64);

    impl Lcg {
        fn next_u32(&mut self) -> u32 {
            self.0 = self
                .0
                .wrapping_mul(6364136223846793005)
                .wrapping_add(1442695040888963407);
            (self.0 >> 32) as u32
        }
        fn unit(&mut self) -> f64 {
            self.next_u32() as f64 / 4_294_967_296.0
        }
    }

    fn synthetic_sequences(
        seed: u64,
        truth: &[f64; PARAM_LEN],
        cards: usize,
        max_reviews: usize,
    ) -> Vec<Vec<ReviewEvent>> {
        let mut rng = Lcg(seed);
        let mut sequences = Vec::with_capacity(cards);
        for _ in 0..cards {
            let first_u = rng.unit();
            let first_rating = if first_u < 0.12 {
                Rating::Again
            } else if first_u < 0.30 {
                Rating::Hard
            } else if first_u < 0.82 {
                Rating::Good
            } else {
                Rating::Easy
            };
            let mut memory = initial_memory(truth, first_rating);
            let mut seq = vec![ReviewEvent {
                elapsed_days: 0.0,
                rating: first_rating.value() as u8,
            }];
            let reviews = 2 + (rng.next_u32() as usize % (max_reviews.saturating_sub(1)).max(1));
            for _ in 1..reviews {
                // Study at a random target recall between 0.72 and 0.95, then
                // add jitter: some reviews are early, most near due, some late.
                let target = 0.72 + 0.23 * rng.unit();
                let interval = next_interval_for_state(truth, &memory, target).unwrap();
                let jitter = 0.5 + 1.0 * rng.unit();
                let elapsed = (interval * jitter).max(1.0 / 1440.0);
                let recall = retrievability(truth, &memory, elapsed);
                let u = rng.unit();
                let rating = if u > recall {
                    Rating::Again
                } else {
                    let v = rng.unit();
                    if v < 0.16 {
                        Rating::Hard
                    } else if v < 0.90 {
                        Rating::Good
                    } else {
                        Rating::Easy
                    }
                };
                seq.push(ReviewEvent {
                    elapsed_days: elapsed,
                    rating: rating.value() as u8,
                });
                memory = next_memory_state(truth, Some(memory), elapsed, rating);
            }
            sequences.push(seq);
        }
        sequences
    }

    fn perturbed_truth() -> [f64; PARAM_LEN] {
        let mut truth = DEFAULT_WEIGHTS;
        truth[0] = 0.25;
        truth[1] = 1.6;
        truth[2] = 5.4;
        truth[3] = 14.0;
        truth[8] = 0.18;
        truth[9] = 2.1;
        truth[16] = 0.9;
        truth[17] = 4.8;
        truth[23] = 0.20;
        truth[25] = 0.32;
        truth[27] = 0.48;
        truth[28] = 0.92;
        truth
    }

    #[test]
    fn optimizer_improves_objective_on_synthetic_history_and_stays_in_bounds() {
        let truth = perturbed_truth();
        assert!(validate_weights(&truth).is_ok(), "test truth must be valid");
        let sequences = synthetic_sequences(0xC0FFEE, &truth, 600, 10);
        let options = OptimizeOptions {
            l2_weight: 0.0005,
            max_evaluations: 4000,
            max_sweeps: 8,
            ..OptimizeOptions::default()
        };
        let outcome = optimize_weights(&sequences, &options).unwrap();
        assert_eq!(
            outcome.status,
            OptimizeStatus::Optimized,
            "expected optimizer to fit synthetic data (events={}, samples={})",
            outcome.events_used,
            outcome.training_samples
        );
        assert!(outcome.improved());
        assert!(outcome.training_samples >= options.min_events);
        let initial = outcome.initial_loss.unwrap();
        let fin = outcome.final_loss.unwrap();
        assert!(fin + 1e-6 < initial, "loss must improve: {initial} -> {fin}");
        assert!(outcome.evaluations >= 2 && outcome.sweeps >= 1);
        assert!(validate_weights(&outcome.weights).is_ok(), "optimized weights must validate");
        assert_ne!(outcome.weights, DEFAULT_WEIGHTS, "optimizer should move away from defaults");
        // Clipped values must also be a fixed point.
        assert_eq!(clip_weights(&outcome.weights).unwrap(), outcome.weights);

        // Independent recomputation of the objective confirms improvement.
        let clean = preprocess_sequences(
            &sequences,
            options.max_sequences,
            options.max_events,
        );
        let recomputed_default =
            objective(&DEFAULT_WEIGHTS, &clean, &DEFAULT_WEIGHTS, options.l2_weight);
        let recomputed_fit =
            objective(&outcome.weights, &clean, &DEFAULT_WEIGHTS, options.l2_weight);
        assert_close(initial, recomputed_default, 1e-12, "initial objective");
        assert_close(fin, recomputed_fit, 1e-12, "final objective");
        assert!(recomputed_fit < recomputed_default);

        // Signal moved toward the synthetic truth for the strongly identified
        // initial-stability and curve parameters.
        assert!(
            outcome.weights[2] > DEFAULT_WEIGHTS[2],
            "Good initial stability should move up: {}",
            outcome.weights[2]
        );
        assert!(
            outcome.weights[23] > DEFAULT_WEIGHTS[23],
            "fast decay base should move up: {}",
            outcome.weights[23]
        );
        assert!(outcome.weights[27] > DEFAULT_WEIGHTS[27]);
    }

    #[test]
    fn optimizer_is_deterministic() {
        let truth = perturbed_truth();
        let sequences = synthetic_sequences(42, &truth, 60, 8);
        let options = OptimizeOptions {
            max_evaluations: 800,
            ..OptimizeOptions::default()
        };
        let a = optimize_weights(&sequences, &options).unwrap();
        let b = optimize_weights(&sequences, &options).unwrap();
        assert_eq!(a.status, b.status);
        assert_eq!(a.weights, b.weights);
        assert_eq!(a.evaluations, b.evaluations);
        assert_eq!(a.sweeps, b.sweeps);
        assert_eq!(a.initial_loss, b.initial_loss);
        assert_eq!(a.final_loss, b.final_loss);
    }

    #[test]
    fn optimizer_reports_insufficient_data_explicitly() {
        let options = OptimizeOptions::default();
        // Empty history.
        let empty = optimize_weights(&[], &options).unwrap();
        assert_eq!(empty.status, OptimizeStatus::InsufficientData);
        assert!(empty.initial_loss.is_none());
        assert!(empty.final_loss.is_none());
        assert_eq!(empty.evaluations, 0);
        assert_eq!(empty.weights, DEFAULT_WEIGHTS);

        // One review per card: no trainable events.
        let single_reviews: Vec<Vec<ReviewEvent>> = (0..50)
            .map(|i| {
                vec![ReviewEvent {
                    elapsed_days: 0.0,
                    rating: if i % 2 == 0 { 3 } else { 1 },
                }]
            })
            .collect();
        let outcome = optimize_weights(&single_reviews, &options).unwrap();
        assert_eq!(outcome.status, OptimizeStatus::InsufficientData);
        assert_eq!(outcome.training_samples, 0);
        assert!(outcome.final_loss.is_none());

        // Only successes: no lapses, so fitting is refused explicitly.
        let all_good: Vec<Vec<ReviewEvent>> = (0..40)
            .map(|_| {
                (0..6)
                    .map(|_| ReviewEvent {
                        elapsed_days: 2.0,
                        rating: 3,
                    })
                    .collect()
            })
            .collect();
        let outcome = optimize_weights(&all_good, &options).unwrap();
        assert_eq!(outcome.status, OptimizeStatus::InsufficientData);
        assert!(outcome.initial_loss.is_none());
        assert!(outcome.training_samples > 0);

        // Too few trainable events.
        let tiny = vec![
            vec![
                ReviewEvent { elapsed_days: 0.0, rating: 3 },
                ReviewEvent { elapsed_days: 1.0, rating: 1 },
            ],
            vec![
                ReviewEvent { elapsed_days: 0.0, rating: 2 },
                ReviewEvent { elapsed_days: 2.0, rating: 3 },
                ReviewEvent { elapsed_days: 3.0, rating: 1 },
            ],
        ];
        let outcome = optimize_weights(&tiny, &options).unwrap();
        assert_eq!(outcome.status, OptimizeStatus::InsufficientData);
        assert!(outcome.training_samples < options.min_events);

        // Invalid events are truncated, not used silently.
        let invalid = vec![vec![
            ReviewEvent { elapsed_days: 0.0, rating: 3 },
            ReviewEvent { elapsed_days: f64::NAN, rating: 1 },
        ]];
        let outcome = optimize_weights(&invalid, &options).unwrap();
        assert_eq!(outcome.status, OptimizeStatus::InsufficientData);
        assert_eq!(outcome.training_samples, 0);
    }

    #[test]
    fn optimizer_can_report_no_improvement_and_rejects_bad_options() {
        // Data generated by the default weights with a strong prior: the fit
        // stays at or very near the optimum. If the optimizer finds no
        // improvement, the status is explicit and weights equal the prior.
        let sequences = synthetic_sequences(7, &DEFAULT_WEIGHTS, 40, 8);
        let options = OptimizeOptions {
            max_evaluations: 25,
            ..OptimizeOptions::default()
        };
        let outcome = optimize_weights(&sequences, &options).unwrap();
        match outcome.status {
            OptimizeStatus::Optimized => {
                assert!(outcome.weights != DEFAULT_WEIGHTS);
                assert!(outcome.final_loss.unwrap() < outcome.initial_loss.unwrap());
            }
            OptimizeStatus::KeptInitialNoImprovement => {
                assert_eq!(outcome.weights, DEFAULT_WEIGHTS);
                assert_eq!(outcome.final_loss, outcome.initial_loss);
            }
            OptimizeStatus::InsufficientData => panic!("synthetic history should be sufficient"),
        }
        assert!(validate_weights(&outcome.weights).is_ok());

        let mut bad_prior = OptimizeOptions::default();
        bad_prior.prior[2] = 1e9;
        assert!(optimize_weights(&sequences, &bad_prior).is_err());
        let mut bad_l2 = OptimizeOptions::default();
        bad_l2.l2_weight = -1.0;
        assert!(optimize_weights(&sequences, &bad_l2).is_err());
        let mut bad_evals = OptimizeOptions::default();
        bad_evals.max_evaluations = 0;
        assert!(optimize_weights(&sequences, &bad_evals).is_err());
        let mut bad_steps = OptimizeOptions::default();
        bad_steps.initial_step_fraction = f64::NAN;
        assert!(optimize_weights(&sequences, &bad_steps).is_err());
    }

    #[test]
    fn optimizer_respects_evaluation_budget_and_initial_stability_ordering() {
        let truth = perturbed_truth();
        let sequences = synthetic_sequences(0xBEEF, &truth, 120, 10);
        let options = OptimizeOptions {
            max_evaluations: 60,
            ..OptimizeOptions::default()
        };
        let outcome = optimize_weights(&sequences, &options).unwrap();
        assert!(outcome.evaluations <= 60, "evaluations = {}", outcome.evaluations);
        assert!(validate_weights(&outcome.weights).is_ok());
        let w = &outcome.weights;
        assert!(w[0] <= w[1] && w[1] <= w[2] && w[2] <= w[3]);
        assert!(w[26] >= w[25].max(0.5));
    }

    #[test]
    fn optimizer_handles_caps_and_weird_sequences_without_panicking() {
        let truth = perturbed_truth();
        let mut sequences = synthetic_sequences(99, &truth, 20, 6);
        // Append malformed events and an empty sequence.
        sequences.push(vec![]);
        sequences.push(vec![
            ReviewEvent { elapsed_days: 0.0, rating: 0 },
            ReviewEvent { elapsed_days: 1.0, rating: 9 },
        ]);
        sequences.push(vec![
            ReviewEvent { elapsed_days: 0.0, rating: 3 },
            ReviewEvent { elapsed_days: -5.0, rating: 1 },
            ReviewEvent { elapsed_days: 2.0, rating: 3 },
            ReviewEvent { elapsed_days: 1.0, rating: 7 },
        ]);
        let options = OptimizeOptions {
            max_sequences: 5,
            max_events: 12,
            max_evaluations: 200,
            ..OptimizeOptions::default()
        };
        let outcome = optimize_weights(&sequences, &options).unwrap();
        assert!(outcome.events_used <= 12);
        assert!(outcome.training_samples <= outcome.events_used);
        if outcome.status != OptimizeStatus::InsufficientData {
            assert!(validate_weights(&outcome.weights).is_ok());
        }
        // Enough valid data under generous caps still fits or reports insufficient.
        let options = OptimizeOptions {
            max_evaluations: 300,
            ..OptimizeOptions::default()
        };
        let outcome = optimize_weights(&sequences, &options).unwrap();
        assert_ne!(outcome.status, OptimizeStatus::InsufficientData);
        assert!(validate_weights(&outcome.weights).is_ok());
    }
}
