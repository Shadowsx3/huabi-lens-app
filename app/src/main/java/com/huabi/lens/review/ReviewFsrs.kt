package com.huabi.lens.review

import android.content.Context
import com.huabi.lens.Prefs
import com.huabi.lens.fsrs.CardState
import com.huabi.lens.fsrs.DesiredRetention
import com.huabi.lens.fsrs.FsrsSchedulerConfig
import com.huabi.lens.fsrs.FsrsState
import com.huabi.lens.fsrs.FsrsTime
import com.huabi.lens.fsrs.MemoryState
import com.huabi.lens.fsrs.Parameters
import com.huabi.lens.fsrs.Rating
import com.huabi.lens.fsrs.SchedulingInfo
import com.huabi.lens.nativebridge.FsrsNative

/**
 * Review-deck scheduling settings for the native FSRS-7 engine.
 *
 * [parameters] is either the official optimized default set or weights the
 * learner fitted on this device with [ReviewLogStore]. There is no fallback
 * scheduler here: when [fsrsEnabled] is false the caller explicitly uses the
 * classic [ReviewScheduler] because the learner chose it.
 */
data class ReviewSchedulingSettings(
    val fsrsEnabled: Boolean = true,
    val desiredRetention: Double = 0.90,
    val enableFuzz: Boolean = false,
    val parameters: Parameters = Parameters.DEFAULT,
    val showIntervals: Boolean = true,
) {
    fun config(): FsrsSchedulerConfig = FsrsSchedulerConfig(
        desiredRetention = DesiredRetention(desiredRetention),
        enableFuzz = enableFuzz,
        parameters = parameters,
    )
}

/**
 * Native FSRS-7 adapter for the local Review deck.
 *
 * All scheduling math runs in the Rust `huabi-core` engine through
 * [FsrsNative]. This file only maps [ReviewCard] <-> [CardState] and reads
 * preferences; it deliberately contains no JVM implementation of FSRS-7. If
 * the native library cannot load, [FsrsNative] throws a loud
 * [IllegalStateException] naming the missing library.
 *
 * Legacy cards (SM-2 fields, no FSRS memory) are migrated on their first FSRS
 * grading through `FsrsNative.scaleMemoryToInterval`, preserving the card's
 * current interval as its review point at the desired retention. Fresh cards
 * start with zero memory and FSRS initializes them from the first grade.
 */
object ReviewFsrs {

    /** Loads the learner's scheduling settings from [Prefs]. */
    fun loadSettings(ctx: Context): ReviewSchedulingSettings {
        val prefs = Prefs(ctx)
        // Stored as Float in SharedPreferences; snap to exact percentage steps
        // so 0.90f does not become 0.899999976... in scheduling math.
        val retentionPercent = kotlin.math.round(prefs.reviewFsrsRetention.toDouble() * 100.0)
            .toInt().coerceIn(70, 97)
        return ReviewSchedulingSettings(
            fsrsEnabled = prefs.reviewFsrsEnabled,
            desiredRetention = retentionPercent / 100.0,
            enableFuzz = prefs.reviewFsrsFuzz,
            parameters = parseStoredParameters(prefs.reviewFsrsWeights),
            showIntervals = prefs.reviewShowIntervals,
        )
    }

    /**
     * Parses a comma-separated weight vector stored in preferences. Returns
     * the official [Parameters.DEFAULT] set when nothing is stored or the
     * stored text is not a valid 34-weight FSRS-7 vector.
     */
    fun parseStoredParameters(raw: String?): Parameters {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return Parameters.DEFAULT
        val values = text.split(',').mapNotNull { it.trim().toDoubleOrNull() }
        if (values.size != Parameters.SIZE) return Parameters.DEFAULT
        return runCatching { Parameters.of(values) }.getOrDefault(Parameters.DEFAULT)
    }

    /** Serializes a weight vector for storage in preferences. */
    fun encodeParameters(parameters: Parameters): String =
        parameters.weights.joinToString(",") { formatWeight(it) }

    private fun formatWeight(value: Double): String =
        if (value == Math.rint(value) && kotlin.math.abs(value) < 1e15) {
            value.toLong().toString()
        } else {
            value.toString()
        }

    /** Maps a deck grade to its FSRS rating (Again=1, Hard=2, Good=3, Easy=4). */
    fun ratingOf(grade: ReviewGrade): Rating = when (grade) {
        ReviewGrade.AGAIN -> Rating.AGAIN
        ReviewGrade.HARD -> Rating.HARD
        ReviewGrade.GOOD -> Rating.GOOD
        ReviewGrade.EASY -> Rating.EASY
    }

    /** Maps an FSRS lifecycle state to the deck's display state. */
    fun reviewStateOf(state: FsrsState): ReviewState = when (state) {
        FsrsState.NEW -> ReviewState.NEW
        FsrsState.LEARNING -> ReviewState.LEARNING
        FsrsState.REVIEW -> ReviewState.REVIEW
        FsrsState.RELEARNING -> ReviewState.RELEARNING
    }

    /** Maps a deck display state to the FSRS lifecycle state. */
    fun fsrsStateOf(state: ReviewState): FsrsState = when (state) {
        ReviewState.NEW, ReviewState.SUSPENDED -> FsrsState.NEW
        ReviewState.LEARNING -> FsrsState.LEARNING
        ReviewState.REVIEW -> FsrsState.REVIEW
        ReviewState.RELEARNING -> FsrsState.RELEARNING
    }

    /** True when the card has legacy SM-2 review state but no FSRS memory yet. */
    fun needsLegacyMigration(card: ReviewCard): Boolean =
        !card.hasFsrsMemory && (
            card.state == ReviewState.REVIEW ||
                card.state == ReviewState.RELEARNING ||
                card.repetitions > 0 ||
                card.intervalDays > 0f
            )

    /**
     * Converts a deck card to an FSRS [CardState]. A card without stored FSRS
     * memory but with a legacy SM-2 interval gets a memory state scaled to
     * its current interval at the desired retention (via the native
     * `scaleMemoryToInterval` helper). Never-reviewed cards keep zero memory
     * so FSRS initializes them from the first grade.
     */
    fun toFsrsCard(
        card: ReviewCard,
        nowMs: Long,
        settings: ReviewSchedulingSettings,
    ): CardState {
        val state = fsrsStateOf(card.state)
        val lastReviewedAt = card.lastReviewedAt.takeIf { it > 0L }
        val lastRating = Rating.fromValue(card.fsrsLastRating)
            ?: card.lastGrade?.let { ratingOf(it) }
        val createdAt = card.createdAt.takeIf { it > 0L } ?: nowMs.coerceAtLeast(0L)
        val due = card.dueAt.takeIf { it > 0L } ?: nowMs
        val reps = if (card.fsrsReps > 0 || card.fsrsLastRating > 0) {
            card.fsrsReps
        } else {
            card.repetitions.coerceAtLeast(0)
        }
        if (card.hasFsrsMemory) {
            return CardState(
                cardId = card.id,
                state = state,
                stability = card.fsrsStability,
                stabilityFast = card.fsrsStabilityFast,
                difficulty = card.fsrsDifficulty,
                dueAtMs = due,
                lastReviewedAtMs = lastReviewedAt,
                lastRating = lastRating,
                reps = reps,
                lapses = card.lapses.coerceAtLeast(0),
                learningStep = card.fsrsLearningStep.coerceAtLeast(0),
                scheduledDays = card.fsrsScheduledDays.coerceAtLeast(0.0),
                createdAtMs = createdAt,
            )
        }
        if (needsLegacyMigration(card)) {
            val config = settings.config()
            val interval = card.intervalDays.toDouble().takeIf { it.isFinite() && it > 0.0 } ?: 1.0
            val memory = FsrsNative.scaleMemoryToInterval(
                intervalDays = interval,
                targetRetention = config.desiredRetention.value,
                difficulty = 5.0,
                shapeStability = 1.0,
                shapeStabilityFast = 0.8,
                parameters = config.parameters,
            )
            return CardState(
                cardId = card.id,
                state = if (state == FsrsState.NEW) FsrsState.REVIEW else state,
                stability = memory.stability,
                stabilityFast = memory.stabilityFast,
                difficulty = memory.difficulty,
                dueAtMs = due,
                lastReviewedAtMs = lastReviewedAt,
                lastRating = lastRating,
                reps = reps,
                lapses = card.lapses.coerceAtLeast(0),
                learningStep = card.fsrsLearningStep.coerceAtLeast(0),
                scheduledDays = interval,
                createdAtMs = createdAt,
            )
        }
        return CardState(
            cardId = card.id,
            state = state,
            stability = 0.0,
            stabilityFast = 0.0,
            difficulty = 0.0,
            dueAtMs = due,
            lastReviewedAtMs = lastReviewedAt,
            lastRating = lastRating,
            reps = reps,
            lapses = card.lapses.coerceAtLeast(0),
            learningStep = card.fsrsLearningStep.coerceAtLeast(0),
            scheduledDays = card.fsrsScheduledDays.coerceAtLeast(0.0),
            createdAtMs = createdAt,
        )
    }

    /** Writes a native scheduling outcome back onto the deck card. */
    fun applyOutcome(
        card: ReviewCard,
        grade: ReviewGrade,
        info: SchedulingInfo,
        nowMs: Long,
    ): ReviewCard {
        val next = info.card
        return card.copy(
            dueAt = next.dueAtMs,
            intervalDays = next.scheduledDays.toFloat(),
            repetitions = next.reps,
            lapses = next.lapses,
            state = reviewStateOf(next.state),
            lastReviewedAt = next.lastReviewedAtMs ?: nowMs,
            lastGrade = grade,
            updatedAt = nowMs,
            fsrsStability = next.stability,
            fsrsStabilityFast = next.stabilityFast,
            fsrsDifficulty = next.difficulty,
            fsrsLearningStep = next.learningStep,
            fsrsScheduledDays = next.scheduledDays,
            fsrsReps = next.reps,
            fsrsLastRating = (next.lastRating ?: ratingOf(grade)).value,
        )
    }

    /**
     * Grades [card] with the native FSRS-7 engine. Suspended cards are
     * returned unchanged, matching [ReviewScheduler.grade].
     */
    fun grade(
        card: ReviewCard,
        grade: ReviewGrade,
        nowMs: Long,
        settings: ReviewSchedulingSettings,
    ): ReviewCard {
        if (card.suspended || card.state == ReviewState.SUSPENDED) return card
        val now = nowMs.coerceAtLeast(0L)
        val state = toFsrsCard(card, now, settings)
        val info = FsrsNative.step(state, ratingOf(grade), now, settings.config())
        return applyOutcome(card, grade, info, now)
    }

    /**
     * Previews all four grades through the native engine in one call. Keys
     * cover every [ReviewGrade]; suspended cards return an empty map.
     */
    fun preview(
        card: ReviewCard,
        nowMs: Long,
        settings: ReviewSchedulingSettings,
    ): Map<ReviewGrade, ReviewCard> {
        if (card.suspended || card.state == ReviewState.SUSPENDED) return emptyMap()
        val now = nowMs.coerceAtLeast(0L)
        val state = toFsrsCard(card, now, settings)
        val outcomes = FsrsNative.preview(state, now, settings.config())
        val result = LinkedHashMap<ReviewGrade, ReviewCard>(4)
        for (grade in ReviewGrade.entries) {
            val info = outcomes[ratingOf(grade)] ?: continue
            result[grade] = applyOutcome(card, grade, info, now)
        }
        return result
    }

    /**
     * Predicted recall probability at [nowMs] for a card carrying FSRS memory,
     * or `null` for an unreviewed card. Uses the native full dual-trace curve.
     */
    fun retrievability(
        card: ReviewCard,
        nowMs: Long,
        settings: ReviewSchedulingSettings,
    ): Double? {
        val state = toFsrsCard(card, nowMs, settings)
        val memory = state.memoryStateOrNull ?: return null
        val elapsed = state.elapsedDaysAt(nowMs.coerceAtLeast(0L))
        return FsrsNative.predictRetrievability(memory, elapsed, settings.parameters)
    }

    /** Fractional days since the card's last FSRS review at [nowMs], clamped at 0. */
    fun elapsedDays(card: ReviewCard, nowMs: Long): Double {
        val last = card.lastReviewedAt
        if (last <= 0L) return 0.0
        val delta = nowMs - last
        return if (delta <= 0L) 0.0 else FsrsTime.msToDays(delta)
    }

    /** Human-friendly hint for a scheduled interval: minutes under a day, otherwise days. */
    fun intervalAmount(intervalDays: Double): Pair<Boolean, Int> {
        if (intervalDays >= 1.0) {
            return true to kotlin.math.round(intervalDays).toInt().coerceAtLeast(1)
        }
        val minutes = kotlin.math.round(intervalDays * 24.0 * 60.0).toInt().coerceAtLeast(1)
        return false to minutes
    }

    /** Snapshot helper used by tests and previews. */
    fun memoryOf(card: ReviewCard): MemoryState? =
        if (card.hasFsrsMemory) {
            MemoryState(card.fsrsStability, card.fsrsStabilityFast, card.fsrsDifficulty)
        } else {
            null
        }
}
