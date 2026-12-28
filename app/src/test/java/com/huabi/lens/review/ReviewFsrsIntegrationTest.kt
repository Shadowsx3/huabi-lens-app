package com.huabi.lens.review

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.Prefs
import com.huabi.lens.fsrs.Parameters
import com.huabi.lens.fsrs.Rating
import com.huabi.lens.nativebridge.FsrsNative
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** End-to-end tests for native FSRS-7 integration in the local Review deck. */
@RunWith(RobolectricTestRunner::class)
class ReviewFsrsIntegrationTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val t0 = 1_700_000_000_000L
    private val day = ReviewScheduler.DAY_MS
    private val minute = 60_000L

    @Before
    fun setUp() {
        ReviewDeckStore.resetForTest(ctx)
        ReviewLogStore.resetForTest(ctx)
        ReviewHistoryStore.resetForTest(ctx)
        Prefs(ctx).reviewFsrsEnabled = true
        Prefs(ctx).reviewFsrsRetention = 0.90f
        Prefs(ctx).reviewFsrsFuzz = false
        Prefs(ctx).reviewFsrsWeights = null
        Prefs(ctx).reviewShowIntervals = true
    }

    @After
    fun tearDown() {
        ReviewDeckStore.resetForTest(ctx)
        ReviewLogStore.resetForTest(ctx)
        ReviewHistoryStore.resetForTest(ctx)
        Prefs(ctx).reviewFsrsEnabled = true
        Prefs(ctx).reviewFsrsRetention = 0.90f
        Prefs(ctx).reviewFsrsFuzz = false
        Prefs(ctx).reviewFsrsWeights = null
    }

    private fun addWord(word: String = "猫", reading: String = "ねこ", gloss: String = "cat"): ReviewCard =
        ReviewDeckStore.addCard(ctx, "ja", word, reading, gloss, nowMs = t0)!!

    @Test
    fun defaultSettingsUseFsrsAndOfficialWeights() {
        val settings = ReviewFsrs.loadSettings(ctx)
        assertTrue(settings.fsrsEnabled)
        assertEquals(0.90, settings.desiredRetention, 1e-9)
        assertFalse(settings.enableFuzz)
        assertTrue(settings.showIntervals)
        assertEquals(Parameters.DEFAULT.weights, settings.parameters.weights)
        assertTrue(FsrsNative.isValidWeights(settings.parameters.toDoubleArray()))
    }

    @Test
    fun firstGoodGradeMatchesPublishedFsrs7Intervals() {
        val card = addWord()
        val graded = ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.GOOD, t0)!!
        assertEquals(ReviewState.REVIEW, graded.state)
        assertTrue(graded.hasFsrsMemory)
        // Published FSRS-7 defaults: initial Good stability 3.9221, interval 4.7777 days.
        assertEquals(3.9221, graded.fsrsStability, 1e-6)
        assertEquals(4.7777, graded.fsrsScheduledDays, 1e-3)
        assertEquals(1, graded.fsrsReps)
        assertEquals(Rating.GOOD.value, graded.fsrsLastRating)
        assertEquals(ReviewGrade.GOOD, graded.lastGrade)
        assertEquals(t0, graded.lastReviewedAt)
        val expectedDue = t0 + kotlin.math.floor(graded.fsrsScheduledDays * day.toDouble()).toLong()
        assertEquals(expectedDue, graded.dueAt)
        assertTrue(graded.dueAt > t0 + 4 * day)
    }

    @Test
    fun firstAgainEntersLearningAtOneMinute() {
        val card = addWord()
        val graded = ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.AGAIN, t0)!!
        assertEquals(ReviewState.LEARNING, graded.state)
        assertEquals(1.0 / 1440.0, graded.fsrsScheduledDays, 1e-9)
        assertEquals(t0 + minute, graded.dueAt)
        assertEquals(0, graded.lapses)
    }

    @Test
    fun firstEasySchedulesLongerThanGoodAndHardShorter() {
        val easyCard = addWord("犬", "いぬ", "dog")
        val goodCard = addWord("鳥", "とり", "bird")
        val hardCard = addWord("魚", "さかな", "fish")
        val easy = ReviewDeckStore.gradeById(ctx, easyCard.id, ReviewGrade.EASY, t0)!!
        val good = ReviewDeckStore.gradeById(ctx, goodCard.id, ReviewGrade.GOOD, t0)!!
        val hard = ReviewDeckStore.gradeById(ctx, hardCard.id, ReviewGrade.HARD, t0)!!
        assertTrue(easy.fsrsScheduledDays > good.fsrsScheduledDays)
        assertTrue(hard.fsrsScheduledDays < good.fsrsScheduledDays)
        assertEquals(ReviewState.REVIEW, easy.state)
    }

    @Test
    fun successGrowsIntervalAndFailureResetsIntoRelearning() {
        val card = addWord()
        val good = ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.GOOD, t0)!!
        val next = ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.GOOD, good.dueAt)!!
        assertTrue(next.fsrsScheduledDays > good.fsrsScheduledDays)
        assertEquals(2, next.fsrsReps)

        val lapsed = ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.AGAIN, next.dueAt + day)!!
        assertEquals(ReviewState.RELEARNING, lapsed.state)
        assertTrue(lapsed.lapses >= 1)
        assertTrue(lapsed.dueAt > next.dueAt + day)
        assertTrue(lapsed.fsrsScheduledDays < next.fsrsScheduledDays)
    }

    @Test
    fun suspendedCardIsNotGraded() {
        val card = addWord()
        val parked = ReviewDeckStore.setSuspendedById(ctx, card.id, true, t0)!!
        val blocked = ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.GOOD, t0 + day)
        assertEquals(parked, blocked)
        val stored = ReviewDeckStore.cardById(ctx, card.id)!!
        assertFalse(stored.hasFsrsMemory)
        assertEquals(0, stored.fsrsReps)
    }

    @Test
    fun legacySm2CardMigratesOnFirstFsrsGrade() {
        val card = addWord()
        // Simulate a pre-FSRS reviewed card: 10-day interval, no FSRS memory.
        val legacy = card.copy(
            state = ReviewState.REVIEW,
            intervalDays = 10f,
            ease = 2.5f,
            repetitions = 3,
            dueAt = t0 + 10 * day,
            lastReviewedAt = t0,
            lastGrade = ReviewGrade.GOOD,
        )
        val settings = ReviewFsrs.loadSettings(ctx)
        val state = ReviewFsrs.toFsrsCard(legacy, t0 + 10 * day, settings)
        assertTrue(state.hasMemory)
        assertEquals(FsrsStateForTest.REVIEW, state.state.name)
        assertTrue(state.elapsedDaysAt(t0 + 10 * day) > 9.99)

        val graded = ReviewFsrs.grade(legacy, ReviewGrade.GOOD, t0 + 10 * day, settings)
        assertTrue(graded.hasFsrsMemory)
        assertTrue(graded.fsrsScheduledDays > 10.0)
        assertEquals(ReviewState.REVIEW, graded.state)
        assertEquals(4, graded.fsrsReps)
    }

    @Test
    fun previewIntervalsAreOrderedAndMatchActualGrading() {
        val card = addWord()
        val settings = ReviewFsrs.loadSettings(ctx)
        val preview = ReviewFsrs.preview(card, t0, settings)
        assertEquals(4, preview.size)
        val again = preview.getValue(ReviewGrade.AGAIN)
        val hard = preview.getValue(ReviewGrade.HARD)
        val good = preview.getValue(ReviewGrade.GOOD)
        val easy = preview.getValue(ReviewGrade.EASY)
        assertTrue(again.fsrsScheduledDays <= hard.fsrsScheduledDays)
        assertTrue(hard.fsrsScheduledDays <= good.fsrsScheduledDays)
        assertTrue(good.fsrsScheduledDays <= easy.fsrsScheduledDays)
        val actual = ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.GOOD, t0)!!
        assertEquals(good.dueAt, actual.dueAt)
        assertEquals(good.fsrsStability, actual.fsrsStability, 1e-9)
        assertEquals(good.fsrsScheduledDays, actual.fsrsScheduledDays, 1e-9)
    }

    @Test
    fun retrievabilityDropsOverTimeAndIsNullBeforeFirstReview() {
        val card = addWord()
        val settings = ReviewFsrs.loadSettings(ctx)
        assertNull(ReviewFsrs.retrievability(card, t0, settings))
        val graded = ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.GOOD, t0)!!
        val atReview = ReviewFsrs.retrievability(graded, t0, settings)!!
        val half = ReviewFsrs.retrievability(graded, t0 + graded.dueAt.minus(t0) / 2, settings)!!
        val atDue = ReviewFsrs.retrievability(graded, graded.dueAt, settings)!!
        assertTrue(atReview > 0.999)
        assertTrue(atDue < atReview)
        assertTrue(half < atReview)
        assertTrue(atDue in 0.75..1.0)
    }

    @Test
    fun fsrsFieldsSurviveExportImportRoundTrip() {
        val card = addWord()
        val graded = ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.GOOD, t0)!!
        val json = ReviewDeckStore.exportJson(ctx, "ja", exportedAt = t0)
        ReviewDeckStore.resetForTest(ctx)
        assertEquals(1, ReviewDeckStore.importJson(ctx, json))
        val restored = ReviewDeckStore.cardById(ctx, card.id)!!
        assertEquals(graded.fsrsStability, restored.fsrsStability, 0.0)
        assertEquals(graded.fsrsStabilityFast, restored.fsrsStabilityFast, 0.0)
        assertEquals(graded.fsrsDifficulty, restored.fsrsDifficulty, 0.0)
        assertEquals(graded.fsrsScheduledDays, restored.fsrsScheduledDays, 0.0)
        assertEquals(graded.fsrsLearningStep, restored.fsrsLearningStep)
        assertEquals(graded.fsrsReps, restored.fsrsReps)
        assertEquals(graded.fsrsLastRating, restored.fsrsLastRating)
    }

    @Test
    fun malformedFsrsFieldsDegradeToZeroMemoryWithoutLosingCard() {
        val json = """
            {"format":"huabi-review-deck","version":2,"langs":{"ja":{"decks":[],"cards":{
              "ja|猫":{"id":"ja|猫","lang":"ja","word":"猫","reading":"ねこ","gloss":"cat",
                "fsrsStability":"oops","fsrsStabilityFast":99,"fsrsDifficulty":-3,
                "fsrsScheduledDays":-5,"fsrsReps":-2,"fsrsLearningStep":-1,"fsrsLastRating":9}
            }}}}
        """.trimIndent()
        assertEquals(1, ReviewDeckStore.importJson(ctx, json))
        val card = ReviewDeckStore.cardById(ctx, "ja|猫")!!
        assertFalse(card.hasFsrsMemory)
        assertEquals(0.0, card.fsrsStability, 0.0)
        assertEquals(0.0, card.fsrsStabilityFast, 0.0)
        assertEquals(0.0, card.fsrsDifficulty, 0.0)
        assertEquals(0.0, card.fsrsScheduledDays, 0.0)
        assertEquals(0, card.fsrsReps)
        assertEquals(0, card.fsrsLearningStep)
        assertEquals(0, card.fsrsLastRating)
    }

    @Test
    fun explicitClassicChoiceStillUsesSm2Scheduler() {
        Prefs(ctx).reviewFsrsEnabled = false
        val card = addWord()
        val graded = ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.GOOD, t0)!!
        assertEquals(1f, graded.intervalDays, 0f)
        assertEquals(t0 + day, graded.dueAt)
        assertFalse(graded.hasFsrsMemory)
        assertTrue(ReviewFsrs.loadSettings(ctx).fsrsEnabled.not())
    }

    @Test
    fun reviewLogRecordsEventsAndGroupsSequencesChronologically() {
        val a = addWord("猫", "ねこ", "cat")
        val b = addWord("犬", "いぬ", "dog")
        ReviewDeckStore.gradeById(ctx, a.id, ReviewGrade.GOOD, t0)
        ReviewDeckStore.gradeById(ctx, b.id, ReviewGrade.AGAIN, t0 + 10)
        val a2 = ReviewDeckStore.cardById(ctx, a.id)!!
        ReviewDeckStore.gradeById(ctx, a.id, ReviewGrade.GOOD, a2.dueAt)
        val (reviews, cards) = ReviewLogStore.counts(ctx)
        assertEquals(3, reviews)
        assertEquals(2, cards)
        val sequences = ReviewLogStore.sequences(ctx)
        assertEquals(2, sequences.size)
        val seqA = sequences.first { it.size == 2 }
        assertEquals(2, seqA.size)
        assertTrue(seqA[1].first > 4.0) // elapsed days between the two Good reviews
        assertEquals(Rating.GOOD, seqA[0].second)
        assertEquals(Rating.GOOD, seqA[1].second)
    }

    @Test
    fun optimizerReportsInsufficientHistoryExplicitly() {
        val card = addWord()
        ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.GOOD, t0)
        val outcome = ReviewLogStore.optimize(ctx)
        assertTrue(outcome is OptimizeOutcome.NotEnoughHistory)
        val notEnough = outcome as OptimizeOutcome.NotEnoughHistory
        assertEquals(1, notEnough.reviews)
        assertNull(Prefs(ctx).reviewFsrsWeights)
    }

    @Test
    fun optimizerFitsWeightsFromSyntheticHistory() {
        var now = t0
        val cards = (0 until 12).map { i ->
            addWord("語$i", "ご$i", "word $i")
        }
        val grades = listOf(
            ReviewGrade.GOOD, ReviewGrade.GOOD, ReviewGrade.EASY, ReviewGrade.GOOD,
            ReviewGrade.AGAIN, ReviewGrade.HARD, ReviewGrade.GOOD, ReviewGrade.GOOD,
            ReviewGrade.AGAIN, ReviewGrade.GOOD, ReviewGrade.EASY, ReviewGrade.GOOD,
            ReviewGrade.HARD, ReviewGrade.GOOD, ReviewGrade.GOOD, ReviewGrade.AGAIN,
            ReviewGrade.GOOD, ReviewGrade.GOOD,
        )
        var cursor = 0
        for (step in 0 until 6) {
            for (card in cards) {
                val grade = grades[cursor % grades.size]
                val current = ReviewDeckStore.cardById(ctx, card.id) ?: continue
                now = maxOf(now + day / 2, current.dueAt + 1000L)
                ReviewDeckStore.gradeById(ctx, card.id, grade, now)
                cursor++
            }
        }
        val (reviews, cardCount) = ReviewLogStore.counts(ctx)
        assertEquals(72, reviews)
        assertEquals(12, cardCount)
        val outcome = ReviewLogStore.optimize(ctx)
        assertTrue("Expected optimizer result, got $outcome", outcome is OptimizeOutcome.Optimized)
        val optimized = outcome as OptimizeOutcome.Optimized
        assertEquals(34, optimized.weights.size)
        assertTrue(FsrsNative.isValidWeights(optimized.weights))
        assertTrue(optimized.reviews >= 30)
    }

    @Test
    fun weightsEncodingAndParsingRoundTrip() {
        val custom = Parameters.DEFAULT.weights.toMutableList()
        custom[0] = 0.12
        custom[1] = 2.3
        custom[2] = 4.0
        custom[3] = 12.0
        val parameters = Parameters.of(custom)
        val encoded = ReviewFsrs.encodeParameters(parameters)
        val decoded = ReviewFsrs.parseStoredParameters(encoded)
        assertEquals(parameters.weights, decoded.weights)
        assertEquals(Parameters.DEFAULT.weights, ReviewFsrs.parseStoredParameters("garbage").weights)
        assertEquals(Parameters.DEFAULT.weights, ReviewFsrs.parseStoredParameters(null).weights)
        assertEquals(Parameters.DEFAULT.weights, ReviewFsrs.parseStoredParameters("1,2,3").weights)
    }

    @Test
    fun storedWeightsAndRetentionAreUsedByScheduling() {
        val custom = Parameters.DEFAULT.weights.toMutableList()
        custom[2] = 8.0 // larger initial Good stability
        Prefs(ctx).reviewFsrsWeights = ReviewFsrs.encodeParameters(Parameters.of(custom))
        Prefs(ctx).reviewFsrsRetention = 0.95f
        val settings = ReviewFsrs.loadSettings(ctx)
        assertEquals(8.0, settings.parameters[2], 0.0)
        assertEquals(0.95, settings.desiredRetention, 1e-9)
        val card = addWord()
        val graded = ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.GOOD, t0)!!
        assertTrue(graded.fsrsStability > 7.0)
        // 95% retention schedules shorter than the 90% default would.
        assertTrue(graded.fsrsScheduledDays < 4.77)
        assertNotNull(ReviewDeckStore.card(ctx, "ja", "猫"))
    }

    @Test
    fun intervalAmountFormatsMinutesAndDays() {
        assertEquals(false to 1, ReviewFsrs.intervalAmount(1.0 / 1440.0))
        assertEquals(false to 10, ReviewFsrs.intervalAmount(10.0 / 1440.0))
        assertEquals(true to 1, ReviewFsrs.intervalAmount(1.0))
        assertEquals(true to 5, ReviewFsrs.intervalAmount(4.78))
        assertEquals(true to 54, ReviewFsrs.intervalAmount(53.87))
    }
}

/** Names the FSRS lifecycle state expected by migration tests without importing the enum. */
private object FsrsStateForTest {
    const val REVIEW = "REVIEW"
}
