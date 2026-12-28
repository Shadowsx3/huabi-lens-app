package com.huabi.lens.fsrs

import java.util.Locale
import kotlin.math.max

/**
 * Migration and adaptation helpers from legacy SM-2-style card fields into
 * FSRS-7 [CardState] values.
 *
 * Why a bridge instead of a formula? FSRS-7's memory state is not expressible
 * in SM-2 terms: it has two stabilities (slow + fast) and a difficulty that
 * interacts nonlinearly with the dual-trace forgetting curve. fsrs-rs
 * (`memory_state_from_sm2` / `scale_memory_state_to_interval` in
 * `src/model_v7.rs`) therefore anchors a neutral shape (S = 1, S_fast = 0.8,
 * D = 5) and scales both stabilities together until the model's recall at the
 * legacy interval equals the SM-2 assumed retention (`0.9`, i.e. an interval
 * equal to stability). The SM-2 ease factor does not enter the FSRS-7 state;
 * it is accepted here only for API compatibility with legacy records.
 *
 * This bridge is a one-time starting approximation for cards without review
 * history. Replaying real review timestamps through [FsrsScheduler] is always
 * more accurate than converting aggregate SM-2 fields.
 *
 * Sources:
 *  - https://github.com/open-spaced-repetition/fsrs-rs (`src/model_v7.rs`,
 *    `memory_state_from_sm2_scalar`, `scale_memory_state_to_interval_scalar`)
 *  - https://github.com/open-spaced-repetition/ts-fsrs (migration guide:
 *    "FSRS-3-6 weights and memory states cannot be directly converted to
 *    FSRS-7; replay history to rebuild memory states")
 */
object FsrsMigration {

    /** Default retention assumed for a legacy SM-2 interval (interval == stability at 90% recall). */
    const val SM2_RETENTION: Double = 0.9

    /** SM-2 default ease factor; accepted by [cardFromSm2] for compatibility only. */
    const val SM2_DEFAULT_EASE: Double = 2.5

    /**
     * Builds a FSRS-7 memory state whose recall at [intervalDays] equals
     * [sm2Retention] (default 0.9), using the neutral SM-2 shape
     * (slow stability 1, fast stability 0.8, difficulty 5; ratio 0.8 kept).
     * [difficulty] may be supplied as an initial guess (clamped to `[1, 10]`).
     *
     * Equivalent to fsrs-rs `memory_state_from_sm2(ease, interval, retention)`.
     */
    fun memoryFromSm2(
        intervalDays: Double,
        parameters: Parameters = Parameters.DEFAULT,
        sm2Retention: Double = SM2_RETENTION,
        difficulty: Double = 5.0,
    ): MemoryState = Fsrs7(parameters).scaleMemoryToInterval(
        intervalDays = intervalDays,
        targetRetention = sm2Retention,
        difficulty = difficulty,
        shapeStability = 1.0,
        shapeStabilityFast = 0.8,
    )

    /**
     * Adapts legacy SM-2 card fields to a [CardState].
     *
     *  - When [repetitions] > 0 and [intervalDays] > 0, the card carries FSRS-7
     *    memory anchored to [intervalDays] at 90% recall ([memoryFromSm2]); the
     *    phase is [stateHint] or REVIEW for intervals >= 1 day, otherwise
     *    LEARNING. `scheduledDays = intervalDays`.
     *  - When there is no interval/repetition but a review happened
     *    ([lastReviewedAtMs] != null) or [lapses] > 0, the card has no memory
     *    state yet and starts in [stateHint], else RELEARNING when
     *    `lapses > 0`, else LEARNING.
     *  - Otherwise the card is NEW.
     *  - [ease] is accepted for source compatibility and intentionally unused.
     *  - [dueAtMs] defaults to `lastReviewedAtMs + interval` when both are
     *    known, else to [nowMs]. Missing last-review time is stored as `null`.
     *  - [repetitions] is stored as [CardState.reps], [lapses] as
     *    [CardState.lapses].
     *
     * @throws IllegalArgumentException for blank id, negative counters, or a
     *   non-finite/negative interval.
     */
    fun cardFromSm2(
        cardId: String,
        ease: Double = SM2_DEFAULT_EASE,
        intervalDays: Double = 0.0,
        repetitions: Int = 0,
        lapses: Int = 0,
        lastReviewedAtMs: Long? = null,
        dueAtMs: Long? = null,
        nowMs: Long = 0L,
        stateHint: FsrsState? = null,
        lastRating: Rating? = null,
        parameters: Parameters = Parameters.DEFAULT,
        createdAtMs: Long = nowMs,
    ): CardState {
        require(cardId.isNotBlank()) { "cardId must not be blank" }
        require(repetitions >= 0) { "repetitions must be >= 0; got $repetitions" }
        require(lapses >= 0) { "lapses must be >= 0; got $lapses" }
        require(intervalDays.isFinite() && intervalDays >= 0.0) {
            "intervalDays must be finite and >= 0; got $intervalDays"
        }
        // `ease` is intentionally unused; see class KDoc.
        @Suppress("UNUSED_VARIABLE")
        val ignoredEase = ease

        val hasGraduatedMemory = repetitions > 0 && intervalDays > 0.0
        if (hasGraduatedMemory) {
            val memory = memoryFromSm2(intervalDays, parameters, SM2_RETENTION, 5.0)
            val state = stateHint ?: if (intervalDays >= 1.0) FsrsState.REVIEW else FsrsState.LEARNING
            val due = dueAtMs ?: lastReviewedAtMs?.let { FsrsTime.dueAtMs(it, intervalDays) } ?: nowMs
            return CardState(
                cardId = cardId,
                state = state,
                stability = memory.stability,
                stabilityFast = memory.stabilityFast,
                difficulty = memory.difficulty,
                dueAtMs = due,
                lastReviewedAtMs = lastReviewedAtMs,
                lastRating = lastRating,
                reps = max(1, repetitions),
                lapses = lapses,
                learningStep = 0,
                scheduledDays = intervalDays,
                createdAtMs = createdAtMs,
            )
        }

        val state = stateHint ?: when {
            lapses > 0 -> FsrsState.RELEARNING
            lastReviewedAtMs != null || repetitions > 0 -> FsrsState.LEARNING
            else -> FsrsState.NEW
        }
        val due = dueAtMs ?: nowMs
        return CardState(
            cardId = cardId,
            state = state,
            dueAtMs = due,
            lastReviewedAtMs = lastReviewedAtMs,
            lastRating = lastRating,
            reps = repetitions,
            lapses = lapses,
            learningStep = 0,
            scheduledDays = if (state == FsrsState.NEW) 0.0 else intervalDays,
            createdAtMs = createdAtMs,
        )
    }

    /**
     * Builds a [CardState] from a generic legacy map (for example a JSON object
     * decoded from an old card store or an SM-2-style record).
     *
     * Key matching is forgiving: keys are compared case-insensitively with
     * `_` and `-` removed. Recognized fields:
     *
     *  - id: `cardId`/`card_id`/`id`/`word`
     *  - FSRS-7 memory: `stability` (or `stabilityLong`), `stabilityFast` /
     *    `stability_fast` / `shortTermStability`, `difficulty`
     *  - SM-2 fallback: `ease`/`easeFactor`/`ef`, `intervalDays`/`interval_days`/
     *    `interval`, `repetitions`/`reps`, `lapses`
     *  - phase: `state`/`phase`, `learningStep`/`learning_step`/`step`
     *  - times (epoch milliseconds): `dueAtMs`/`dueAt`/`due`,
     *    `lastReviewedAtMs`/`lastReviewedAt`/`lastReviewed`/`lastReview`,
     *    `createdAtMs`/`createdAt`/`created`
     *  - last grade: `lastRating`/`lastGrade`
     *
     * Behavior:
     *  - If a positive `stability` is present, the card is treated as already
     *    on FSRS-7. A missing/zero `stabilityFast` falls back to
     *    `0.8 * stability`, and a missing/zero `difficulty` falls back to `5.0`
     *    (a pragmatic bridge for FSRS-6-style states that only stored `S` and
     *    `D`; replay history for exact FSRS-7 states).
     *  - Otherwise the SM-2 fields are adapted through [cardFromSm2].
     *  - Legacy `"SUSPENDED"`/`4` states are not memory phases; the phase is
     *    inferred from the memory/interval fields and suspension remains the
     *    caller's separate flag.
     *  - Unknown keys are ignored; present keys with unparseable values are
     *    treated as absent.
     *
     * @throws IllegalArgumentException when no id/word key is present.
     */
    fun cardFromLegacyMap(
        fields: Map<String, Any?>,
        nowMs: Long = 0L,
        parameters: Parameters = Parameters.DEFAULT,
    ): CardState {
        val normalized = HashMap<String, Any?>(fields.size * 2)
        for ((key, value) in fields) {
            normalized[normalizeKey(key)] = value
        }

        val cardId = normalized.text("cardid", "id", "word")
            ?: throw IllegalArgumentException("Legacy card map needs an id field (cardId, id, or word)")
        val stability = normalized.double("stability", "stabilitylong")
        val stabilityFast = normalized.double("stabilityfast", "shorttermstability", "stabilityshort")
        val difficulty = normalized.double("difficulty")
        val stateRaw = normalized.text("state", "phase")
        val explicitState = parseStateOrNull(stateRaw)
        val learningStep = (normalized.int("learningstep", "step") ?: 0).coerceAtLeast(0)
        val reps = (normalized.int("repetitions", "reps") ?: 0).coerceAtLeast(0)
        val lapses = (normalized.int("lapses") ?: 0).coerceAtLeast(0)
        val lastRating = Rating.parseOrNull(normalized.text("lastrating", "lastgrade"))
        val lastReviewedAtMs = normalized.long(
            "lastreviewedatms", "lastreviewedat", "lastreviewed", "lastreview",
        )
        val createdAtMs = normalized.long("createdatms", "createdat", "created") ?: nowMs
        val scheduledDays = (normalized.double("scheduleddays", "intervaldays", "interval") ?: 0.0)
            .coerceAtLeast(0.0)
        val dueRaw = normalized.long("dueatms", "dueat", "due")

        if (stability != null && stability > 0.0) {
            val s = stability.coerceIn(Fsrs7.S_MIN, Fsrs7.S_MAX)
            val sf = (stabilityFast?.takeIf { it > 0.0 } ?: (s * Fsrs7.INITIAL_FAST_RATIO))
                .coerceIn(Fsrs7.S_MIN, Fsrs7.S_MAX)
            val d = (difficulty?.takeIf { it > 0.0 } ?: 5.0).coerceIn(Fsrs7.D_MIN, Fsrs7.D_MAX)
            val due = dueRaw ?: lastReviewedAtMs?.let { FsrsTime.dueAtMs(it, scheduledDays) } ?: nowMs
            val inferredState = when {
                scheduledDays > 0.0 && scheduledDays < 1.0 -> FsrsState.LEARNING
                else -> FsrsState.REVIEW
            }
            return CardState(
                cardId = cardId,
                state = explicitState ?: inferredState,
                stability = s,
                stabilityFast = sf,
                difficulty = d,
                dueAtMs = due,
                lastReviewedAtMs = lastReviewedAtMs,
                lastRating = lastRating,
                reps = max(1, reps),
                lapses = lapses,
                learningStep = learningStep,
                scheduledDays = scheduledDays,
                createdAtMs = createdAtMs,
            )
        }

        val ease = normalized.double("ease", "easefactor", "ef") ?: SM2_DEFAULT_EASE
        return cardFromSm2(
            cardId = cardId,
            ease = ease,
            intervalDays = scheduledDays,
            repetitions = reps,
            lapses = lapses,
            lastReviewedAtMs = lastReviewedAtMs,
            dueAtMs = dueRaw,
            nowMs = nowMs,
            stateHint = explicitState,
            lastRating = lastRating,
            parameters = parameters,
            createdAtMs = createdAtMs,
        )
    }

    private fun normalizeKey(key: String): String =
        key.lowercase(Locale.ROOT).filter { it != '_' && it != '-' && !it.isWhitespace() }

    private fun parseStateOrNull(raw: String?): FsrsState? {
        val text = raw?.trim() ?: return null
        if (text.equals("suspended", ignoreCase = true) || text == "4") return null
        return FsrsState.parseOrNull(text)
    }

    private fun Map<String, Any?>.firstPresent(vararg keys: String): Any? {
        for (key in keys) {
            if (containsKey(key)) {
                val value = this[key]
                if (value != null) return value
            }
        }
        return null
    }

    private fun Map<String, Any?>.text(vararg keys: String): String? =
        firstPresent(*keys)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    private fun Map<String, Any?>.double(vararg keys: String): Double? {
        val value = firstPresent(*keys) ?: return null
        val parsed = when (value) {
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull()
            else -> null
        }
        return parsed?.takeIf { it.isFinite() }
    }

    private fun Map<String, Any?>.long(vararg keys: String): Long? {
        val value = firstPresent(*keys) ?: return null
        val parsed = when (value) {
            is Long -> value
            is Int -> value.toLong()
            is Number -> value.toDouble().takeIf { it.isFinite() }?.toLong()
            is String -> value.trim().toLongOrNull() ?: value.trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
            else -> null
        }
        return parsed
    }

    private fun Map<String, Any?>.int(vararg keys: String): Int? {
        val value = firstPresent(*keys) ?: return null
        val parsed = when (value) {
            is Number -> value.toDouble().takeIf { it.isFinite() }?.toInt()
            is String -> value.trim().toIntOrNull() ?: value.trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.toInt()
            else -> null
        }
        return parsed
    }
}
