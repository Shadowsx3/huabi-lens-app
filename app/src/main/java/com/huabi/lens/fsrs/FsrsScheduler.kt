package com.huabi.lens.fsrs

import kotlin.math.max
import kotlin.math.min

/**
 * Scheduler policy configuration for FSRS-7.
 *
 * FSRS-7 itself models memory in fractional days; this configuration adds the
 * surrounding policies used by the reference `DefaultScheduler` for FSRS-7 in
 * ts-fsrs (`packages/fsrs/src/scheduler/default-scheduler.ts` and the
 * middlewares under `packages/fsrs/src/middlewares/`):
 *
 *  - [desiredRetention]: target recall probability for the interval solver
 *    (default `0.90`).
 *  - [learningSteps]: steps for NEW/LEARNING cards. Default `[1m, 10m]`.
 *  - [relearningSteps]: steps for REVIEW/RELEARNING cards after a lapse.
 *    Default `[10m]`.
 *  - [graduatingIntervalDays]: minimum interval to graduate to REVIEW
 *    (default `1.0` day; FSRS-7 fractional scheduling allows other positives).
 *  - [allowModelOverride]: when `true` (the FSRS-7 default), a longer model
 *    interval overrides a shorter step, and Again follows the model interval up
 *    to the graduating interval. When `false`, explicit steps always win.
 *  - [enableFuzz]: deterministic fuzzing for intervals >= 2.5 days; default off.
 *  - [maximumIntervalDays]: hard cap on scheduled intervals; default 36,500.
 *  - [fuzzRanges]: fuzz bands; defaults to [FsrsFuzz.DEFAULT_RANGES].
 *  - [parameters]: FSRS-7 weights; defaults to [Parameters.DEFAULT].
 *
 * Setting both step lists to empty yields pure model scheduling (the "no
 * short-term steps" mode; FSRS-7's fast trace is intrinsic and is never turned
 * off by step configuration).
 */
data class FsrsSchedulerConfig(
    val desiredRetention: DesiredRetention = DesiredRetention.DEFAULT,
    val learningSteps: List<LearningStep> = LearningStep.DEFAULT_LEARNING_STEPS,
    val relearningSteps: List<LearningStep> = LearningStep.DEFAULT_RELEARNING_STEPS,
    val graduatingIntervalDays: Double = 1.0,
    val allowModelOverride: Boolean = true,
    val enableFuzz: Boolean = false,
    val maximumIntervalDays: Double = 36_500.0,
    val fuzzRanges: List<FuzzRange> = FsrsFuzz.DEFAULT_RANGES,
    val parameters: Parameters = Parameters.DEFAULT,
) {
    init {
        require(graduatingIntervalDays.isFinite() && graduatingIntervalDays > 0.0) {
            "graduatingIntervalDays must be finite and > 0; got $graduatingIntervalDays"
        }
        require(maximumIntervalDays.isFinite() && maximumIntervalDays > 0.0) {
            "maximumIntervalDays must be finite and > 0; got $maximumIntervalDays"
        }
        require(fuzzRanges.all { it.end >= it.start }) { "fuzzRanges must have end >= start" }
    }
}

/**
 * Pure-Kotlin FSRS-7 scheduler: turns a [CardState] and a [Rating] into the next
 * [CardState] plus a [ReviewLog], using an explicit clock or `nowMs`.
 *
 * FSRS-7 + DefaultScheduler policy (faithful port, 2026-12-28)
 * -------------------------------------------------------------
 * Sources:
 *  - fsrs-rs `src/model_v7.rs` / `src/inference_v7.rs` (memory math, interval solver)
 *  - ts-fsrs `packages/fsrs/src/models/fsrs-7/algorithm.ts` (state updates)
 *  - ts-fsrs `packages/fsrs/src/scheduler/default-scheduler.ts`,
 *    `middlewares/learning-steps/{core,middleware}.ts`,
 *    `middlewares/fuzzing/{core,middleware}.ts`,
 *    `middlewares/monotonic-interval/core.ts`,
 *    `middlewares/maximum-interval/middleware.ts`,
 *    `srs-kit` stats middleware (reps/lapses)
 *
 * Per review at `nowMs`:
 *  1. `elapsedDays = max(0, nowMs - lastReviewedAtMs) / 86,400,000` for a card
 *     with memory (fractional; `0` for a new card). `R_before` is evaluated on
 *     that state. Same-day reviews are therefore first-class FSRS-7 updates.
 *  2. New memory state for the selected rating (see [Fsrs7.nextState]).
 *  3. The FSRS-7 model interval is solved from the post-rating memory state at
 *     the desired retention.
 *  4. Learning/relearning steps and graduation are applied with the
 *     [FsrsSchedulerConfig.allowModelOverride] rules (docs on [Fsrs7]).
 *  5. Fuzzing (if enabled) is applied with one deterministic factor shared by
 *     all four grades of the review (seed `cardId + (reps + 1)`).
 *  6. Intervals are capped at [FsrsSchedulerConfig.maximumIntervalDays] and
 *     made monotonic across grades (Again <= Hard <= Good <= Easy; day
 *     intervals advance by at least one day, sub-day intervals by at least one
 *     second when they would tie, zero may stay zero).
 *  7. Lifecycle: a card enters/remains LEARNING or RELEARNING when its
 *     interval is below the graduating interval, or when Again followed the
 *     model override (the reference rule that an overridden lapse always
 *     relearns). Otherwise it becomes REVIEW. A lapsed REVIEW card's `lapses`
 *     counter increments; every review increments `reps` and resets
 *     `learningStep` to the next step (or `0`).
 *  8. `dueAtMs = nowMs + floor(scheduledDays * 86,400,000)` (pure epoch math,
 *     no timezone). `scheduledDays` stays fractional.
 *
 * `preview(card, nowMs)` returns the same four outcomes the review will produce
 * (without a [ReviewLog]) and never mutates the card.
 *
 * Scope: reference/oracle implementation only. Production scheduling is owned
 * by the native Rust `huabi-core` FSRS-7 engine; do not wire this class into
 * Review as a fallback or alternate runtime path.
 */
class FsrsScheduler(
    val config: FsrsSchedulerConfig = FsrsSchedulerConfig(),
    val clock: FsrsClock = FsrsClock.System,
) {
    /** Stateless FSRS-7 math engine configured with [FsrsSchedulerConfig.parameters]. */
    val engine: Fsrs7 = Fsrs7(config.parameters)

    /** Current clock reading (inject [FsrsClock.fixed] or [MutableFsrsClock] for determinism). */
    fun nowMs(): Long = clock.nowMs()

    /** Creates a fresh [FsrsState.NEW] card due immediately at [nowMs]. */
    fun newCard(cardId: String, nowMs: Long = clock.nowMs(), dueAtMs: Long = nowMs): CardState =
        CardState.new(cardId, nowMs).copy(dueAtMs = dueAtMs)

    /** True when the card is due at [nowMs] (`dueAtMs <= nowMs`). */
    fun isDue(card: CardState, nowMs: Long = clock.nowMs()): Boolean = card.isDueAt(nowMs)

    /** Predicted recall of [card] at [nowMs], or `null` for a never-reviewed card. */
    fun retrievability(card: CardState, nowMs: Long = clock.nowMs()): Double? =
        card.memoryStateOrNull?.let { engine.retrievability(it, card.elapsedDaysAt(nowMs)) }

    /** Fractional days until due at [nowMs]; zero when due now, negative when overdue. */
    fun daysUntilDue(card: CardState, nowMs: Long = clock.nowMs()): Double = card.daysUntilDue(nowMs)

    /**
     * Previews all four grades in order Again, Hard, Good, Easy without
     * mutating [card] or producing a [ReviewLog]. With fuzzing enabled every
     * grade shares one deterministic fuzz factor, and each preview equals the
     * corresponding [review] outcome.
     */
    fun preview(card: CardState, nowMs: Long = clock.nowMs()): Map<Rating, SchedulingInfo> {
        val preparation = Preparation(card, nowMs)
        val result = LinkedHashMap<Rating, SchedulingInfo>(Rating.entries.size)
        for (rating in Rating.entries) {
            val outcome = preparation.outcome(rating)
            result[rating] = SchedulingInfo(card = outcome.card, reviewLog = null, fuzzed = outcome.fuzzed)
        }
        return result
    }

    /**
     * Grades [card] with [rating] at [nowMs] and returns the new card state and
     * review log. The input [card] is never mutated.
     */
    fun review(card: CardState, rating: Rating, nowMs: Long = clock.nowMs()): SchedulingInfo {
        val preparation = Preparation(card, nowMs)
        val outcome = preparation.outcome(rating)
        val log = ReviewLog(
            cardId = card.cardId,
            rating = rating,
            reviewedAtMs = nowMs,
            elapsedDays = preparation.elapsedDays,
            scheduledDays = outcome.card.scheduledDays,
            stateBefore = card.state,
            stateAfter = outcome.card.state,
            learningStepBefore = card.learningStep,
            learningStepAfter = outcome.card.learningStep,
            stabilityBefore = card.stability,
            stabilityFastBefore = card.stabilityFast,
            difficultyBefore = card.difficulty,
            stabilityAfter = outcome.card.stability,
            stabilityFastAfter = outcome.card.stabilityFast,
            difficultyAfter = outcome.card.difficulty,
            retrievabilityBefore = preparation.retrievabilityBefore,
            fuzzed = outcome.fuzzed,
        )
        return SchedulingInfo(card = outcome.card, reviewLog = log, fuzzed = outcome.fuzzed)
    }

    /**
     * Grades [card] with every rating at the same instant and returns the four
     * completed outcomes in Again, Hard, Good, Easy order. Equivalent to
     * calling [review] four times at [nowMs] (each call is deterministic and
     * independent of the others).
     */
    fun reviewAll(card: CardState, nowMs: Long = clock.nowMs()): Map<Rating, SchedulingInfo> =
        Rating.entries.associateWith { rating -> review(card, rating, nowMs) }

    private data class Outcome(val card: CardState, val fuzzed: Boolean)

    /** Shared per-review computation; evaluates all grades once so fuzz/monotonic rules agree. */
    private inner class Preparation(val card: CardState, val nowMs: Long) {
        val elapsedDays: Double = card.elapsedDaysAt(nowMs)
        val retrievabilityBefore: Double? =
            card.memoryStateOrNull?.let { engine.retrievability(it, elapsedDays) }

        private val stepList: List<LearningStep> =
            if (card.state == FsrsState.REVIEW || card.state == FsrsState.RELEARNING) {
                config.relearningSteps
            } else {
                config.learningSteps
            }
        private val hasSteps: Boolean = stepList.isNotEmpty()
        private val stepSchedules: Map<Rating, StepSchedule> =
            calculateLearningSteps(card.state, card.learningStep, stepList)
        private val stepIntervalDays: Map<Rating, Double> = stepSchedules.mapNotNull { (rating, schedule) ->
            schedule.intervalDays()?.let { rating to it }
        }.toMap()

        private val memories: Map<Rating, MemoryState> = Rating.entries.associateWith { rating ->
            engine.nextState(card.memoryStateOrNull, elapsedDays, rating)
        }
        private val modelIntervals: Map<Rating, Double> = memories.mapValues { (_, memory) ->
            engine.nextInterval(memory, config.desiredRetention)
        }
        private val policies: Map<Rating, Double> = Rating.entries.associateWith { rating ->
            policyInterval(rating)
        }
        private val overridesStep: Map<Rating, Boolean> = Rating.entries.associateWith { rating ->
            val step = stepIntervalDays[rating]
            step != null && policies.getValue(rating) != step
        }

        private val fuzzConfig = FuzzConfig(
            enabled = config.enableFuzz,
            ranges = config.fuzzRanges,
            maximumIntervalDays = config.maximumIntervalDays,
        )
        private val fuzzSeed: String = card.cardId + (card.reps + 1)
        private val candidates: Map<Rating, Double> = Rating.entries.associateWith { rating ->
            val policy = policies.getValue(rating)
            if (config.enableFuzz) {
                FsrsFuzz.apply(policy, elapsedDays, fuzzConfig, fuzzSeed)
            } else {
                policy
            }
        }

        private fun policyInterval(rating: Rating): Double {
            val step = stepIntervalDays[rating]
            val modelInterval = modelIntervals.getValue(rating)
            val isLapse = rating == Rating.AGAIN
            return when {
                isLapse && step == null -> modelInterval
                isLapse && config.allowModelOverride ->
                    max(step!!, min(modelInterval, config.graduatingIntervalDays))
                isLapse -> step!!
                step == null ->
                    if (hasSteps) max(modelInterval, config.graduatingIntervalDays) else modelInterval
                config.allowModelOverride -> max(step, modelInterval)
                else -> step
            }
        }

        fun outcome(rating: Rating): Outcome {
            val step = stepIntervalDays[rating]
            val overridden = overridesStep.getValue(rating)
            val preMonotonic = min(
                if (step != null && !overridden) step else candidates.getValue(rating),
                config.maximumIntervalDays,
            )
            // Lower grades' policy intervals (fuzz included) followed by this grade's
            // pre-monotonic interval; lapseCount = 1 because Again is the only lapse grade.
            val intervalCandidates = ArrayList<Double>(rating.value)
            for (lower in Rating.entries) {
                if (lower.value >= rating.value) break
                intervalCandidates.add(candidates.getValue(lower))
            }
            intervalCandidates.add(preMonotonic)
            val scheduledDays = calculateScheduleDay(
                candidates = intervalCandidates,
                maximumInterval = config.maximumIntervalDays,
                lapseCount = 1,
            )

            val isLapse = rating == Rating.AGAIN
            val entersLearning = (overridden && isLapse) || scheduledDays < config.graduatingIntervalDays
            val stateAfter = if (entersLearning) {
                when (card.state) {
                    FsrsState.NEW -> FsrsState.LEARNING
                    FsrsState.REVIEW -> FsrsState.RELEARNING
                    FsrsState.LEARNING -> FsrsState.LEARNING
                    FsrsState.RELEARNING -> FsrsState.RELEARNING
                }
            } else {
                FsrsState.REVIEW
            }
            val scheduleForRating = stepSchedules[rating]
            val learningStepAfter = if (entersLearning && step != null && scheduleForRating != null) {
                max(0, scheduleForRating.nextStep)
            } else {
                0
            }

            val memoryAfter = memories.getValue(rating)
            val lapseIncrements = card.state == FsrsState.REVIEW && isLapse
            val nextCard = card.copy(
                state = stateAfter,
                stability = memoryAfter.stability,
                stabilityFast = memoryAfter.stabilityFast,
                difficulty = memoryAfter.difficulty,
                dueAtMs = FsrsTime.dueAtMs(nowMs, scheduledDays),
                lastReviewedAtMs = nowMs,
                lastRating = rating,
                reps = card.reps + 1,
                lapses = card.lapses + if (lapseIncrements) 1 else 0,
                learningStep = learningStepAfter,
                scheduledDays = scheduledDays,
            )
            val fuzzed = config.enableFuzz && policies.getValue(rating) >= FsrsFuzz.MIN_FUZZ_INTERVAL_DAYS
            return Outcome(nextCard, fuzzed)
        }
    }
}

/** One learning-step schedule outcome: the delay in minutes and the next step index. */
internal data class StepSchedule(val scheduledMinutes: Double, val nextStep: Int) {
    /** Second-rounded interval in days, or `null` when the step rounds to zero. */
    fun intervalDays(): Double? {
        val roundedMinutes = jsRound(max(0.0, scheduledMinutes) * 60.0) / 60.0
        return if (roundedMinutes > 0.0) roundedMinutes / LearningStep.MINUTES_PER_DAY else null
    }
}

/**
 * Port of ts-fsrs `calculateLearningSteps`
 * (`packages/fsrs/src/middlewares/learning-steps/core.ts`).
 *
 * [steps] must already be selected for [state] (learning steps for NEW/LEARNING,
 * relearning steps for REVIEW/RELEARNING).
 *  - REVIEW: only Again gets a step (the first relearning step), next step 0.
 *  - Otherwise: Again -> step 0; Hard -> 1.5x the first step when only one step
 *    exists, else the midpoint of the first two, staying on the current step;
 *    Good -> the next step (special-cased to the second step when leaving step
 *    0), only when one exists and its minutes are > 0. Easy has no step and
 *    graduates/uses the model interval.
 */
internal fun calculateLearningSteps(
    state: FsrsState,
    learningStep: Int,
    steps: List<LearningStep>,
): Map<Rating, StepSchedule> {
    if (steps.isEmpty() || learningStep >= steps.size) return emptyMap()
    val stepIndex = max(0, learningStep)
    val unitMinutes = steps[stepIndex].minutes

    if (state == FsrsState.REVIEW) {
        return mapOf(Rating.AGAIN to StepSchedule(unitMinutes, 0))
    }

    val result = LinkedHashMap<Rating, StepSchedule>()
    val firstMinutes = steps[0].minutes
    val secondMinutes = if (steps.size > 1) steps[1].minutes else null
    val hardMinutes = if (secondMinutes == null) firstMinutes * 1.5 else (firstMinutes + secondMinutes) / 2.0
    result[Rating.AGAIN] = StepSchedule(firstMinutes, 0)
    result[Rating.HARD] = StepSchedule(hardMinutes, learningStep)

    val nextStepIndex = learningStep + 1
    if (nextStepIndex < steps.size) {
        val nextMinutes = if (learningStep == 0 && secondMinutes != null) secondMinutes else steps[nextStepIndex].minutes
        if (nextMinutes > 0.0) {
            result[Rating.GOOD] = StepSchedule(nextMinutes, nextStepIndex)
        }
    }
    return result
}

/**
 * Port of ts-fsrs `calculateScheduleDay`
 * (`packages/fsrs/src/middlewares/monotonic-interval/core.ts`), which keeps
 * intervals monotonic across grades after fuzzing/capping.
 *
 *  - The first candidate is capped at [maximumInterval].
 *  - Once a candidate is >= 1 day, the scheduled result is a day interval;
 *    each later non-lapse candidate must exceed the previous result by at
 *    least one day (lapse candidates, indices below [lapseCount], may share it).
 *  - While all candidates are sub-day, a non-lapse candidate that is not lower
 *    than the previous candidate and lands on the same whole second is nudged
 *    one second later; a lower candidate may share an interval.
 *  - Zero-day intervals may remain equal.
 */
fun calculateScheduleDay(
    candidates: List<Double>,
    maximumInterval: Double,
    lapseCount: Int = 0,
): Double {
    require(candidates.isNotEmpty()) { "At least one interval candidate is required" }
    var scheduledDay: Double? = null
    var subDay = candidates[0]
    for (index in candidates.indices) {
        val interval = candidates[index]
        val mustAdvance = index >= lapseCount
        if (interval >= 1.0) {
            val existing = scheduledDay
            scheduledDay = min(
                if (existing == null) interval else max(interval, if (mustAdvance) existing + 1.0 else existing),
                maximumInterval,
            )
        } else if (scheduledDay == null && index > 0) {
            val raised = max(interval, subDay)
            val previous = candidates[index - 1]
            subDay = if (
                mustAdvance &&
                subDay > 0.0 &&
                toSeconds(interval) >= toSeconds(previous) &&
                toSeconds(raised) == toSeconds(subDay)
            ) {
                subDay + 1.0 / 86_400.0
            } else {
                raised
            }
        }
    }
    return scheduledDay ?: subDay
}

private fun toSeconds(days: Double): Long = jsRound(days * 86_400.0).toLong()

/** JS `Math.round(x)` for non-negative values (half up). */
internal fun jsRound(value: Double): Double = kotlin.math.floor(value + 0.5)
