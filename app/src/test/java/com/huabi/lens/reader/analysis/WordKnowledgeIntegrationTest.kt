package com.huabi.lens.reader.analysis

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.WordKnowledgeStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WordKnowledgeIntegrationTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        WordKnowledgeStore.resetForTest(ctx)
    }

    @After
    fun tearDown() {
        WordKnowledgeStore.resetForTest(ctx)
    }

    private val tokens = listOf(
        AnalysisToken(surface = "猫", base = "猫"),
        AnalysisToken(surface = "犬", base = "犬", reading = "いぬ"),
        AnalysisToken(surface = "魚", base = "魚", reading = "さかな"),
        AnalysisToken(surface = "鳥", base = "鳥", reading = "とり"),
    )

    private fun report(): BookVocabularyReport {
        val acc = VocabularyAccumulator(ReaderVocabularyConfig(lang = "ja"))
        acc.addPage(0, "猫犬魚鳥", tokens)
        return acc.toReport()
    }

    private fun manualPlan(items: List<PreTeachItem>): BookPrepPlan {
        val report = report()
        return BookPrepPlan(
            report = report,
            preTeach = items,
            comprehension = BookPrepPlan.comprehensionFor(report.coveragePercent, report.contentTokens),
            readiness = BookPrepPlan.readinessFor(report.coveragePercent, report.contentTokens),
            readinessLabel = BookPrepPlan.readinessLabelFor(report.coveragePercent, report.contentTokens),
            readingTime = BookPrepPlan.estimateReadingTime(report.totalCharacters, report.lang),
            threshold = report.threshold,
        )
    }

    @Test
    fun reportShapeBeforeAnyLearning() {
        val report = report()
        assertEquals(4, report.contentTokens)
        assertEquals(4, report.uniqueWords)
        assertEquals(4, report.newCount)
        assertEquals(0, report.learningCount)
        assertEquals(0.0, report.coveragePercent, 1e-9)
        assertEquals(listOf("猫", "犬", "魚", "鳥"), report.unknownWords.map { it.word })
        assertEquals("いぬ", report.unknownWords[1].reading)
        assertTrue(report.chapters.isEmpty())
    }

    @Test
    fun markLearningMarksOnlyNewWordsAndSkipsKnownIgnoredAndBlank() {
        WordKnowledgeStore.setStatus(ctx, "ja", "犬", KnowledgeStatus.KNOWN, reading = "いぬ", atMs = 100L)
        WordKnowledgeStore.setStatus(ctx, "ja", "猫", KnowledgeStatus.IGNORED, atMs = 101L)
        val plan = manualPlan(
            listOf(
                PreTeachItem(word = "犬", reading = "いぬ"),
                PreTeachItem(word = "魚", reading = "さかな"),
                PreTeachItem(word = "猫", reading = "ねこ"),
                PreTeachItem(word = "   ", reading = "x"),
            )
        )
        val marked = plan.markLearning(ctx, atMs = 1234L)
        assertEquals(1, marked)

        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "犬"))
        assertEquals(KnowledgeStatus.IGNORED, WordKnowledgeStore.status(ctx, "ja", "猫"))
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "魚"))
        val fish = WordKnowledgeStore.entry(ctx, "ja", "魚")
        assertNotNull(fish)
        fish!!
        assertEquals("さかな", fish.reading)
        assertEquals(KnowledgeStatus.LEARNING, fish.status)
        assertEquals(1234L, fish.updatedAt)
        assertEquals(0, fish.encounters)
        assertEquals(WordKnowledgeStore.SOURCE_LOCAL, fish.source)

        val dog = WordKnowledgeStore.entry(ctx, "ja", "犬")
        assertNotNull(dog)
        dog!!
        assertEquals(100L, dog.updatedAt)
        assertEquals("いぬ", dog.reading)
        assertEquals(KnowledgeStatus.KNOWN, dog.status)

        val summary = WordKnowledgeStore.summary(ctx, "ja")
        assertEquals(1, summary.known)
        assertEquals(1, summary.ignored)
        assertEquals(1, summary.learning)
        assertEquals(0, summary.reviewing)
        assertEquals(0, summary.new)
        assertEquals(3, summary.total)
        assertEquals(3, WordKnowledgeStore.list(ctx, "ja").size)
        assertNull(WordKnowledgeStore.entry(ctx, "ja", "   "))

        assertEquals(0, plan.markLearning(ctx, atMs = 5678L))
        assertEquals(1234L, WordKnowledgeStore.entry(ctx, "ja", "魚")!!.updatedAt)
    }

    @Test
    fun markLearningOnBuiltPlanIsIdempotentAndMatchesSlukaExport() {
        val report = report()
        val plan = BookPrepPlan.build(report)
        assertEquals(listOf("猫", "犬", "魚", "鳥"), plan.preTeach.map { it.word })

        val marked = plan.markLearning(ctx, atMs = 500L)
        assertEquals(4, marked)
        val summary = WordKnowledgeStore.summary(ctx, "ja")
        assertEquals(4, summary.learning)
        assertEquals(4, summary.total)
        assertEquals(0, summary.known)

        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "猫"))
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "犬"))
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "魚"))
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "鳥"))
        assertEquals("いぬ", WordKnowledgeStore.entry(ctx, "ja", "犬")!!.reading)
        assertEquals("さかな", WordKnowledgeStore.entry(ctx, "ja", "魚")!!.reading)
        assertEquals("とり", WordKnowledgeStore.entry(ctx, "ja", "鳥")!!.reading)
        assertEquals("", WordKnowledgeStore.entry(ctx, "ja", "猫")!!.reading)

        val expectedSluka = mapOf("猫" to 1, "犬" to 1, "魚" to 1, "鳥" to 1)
        assertEquals(expectedSluka, plan.toSlukaWordMap())
        assertEquals(expectedSluka, WordKnowledgeStore.toSlukaWordMap(ctx, "ja"))

        assertEquals(0, plan.markLearning(ctx, atMs = 900L))
        assertEquals(4, WordKnowledgeStore.summary(ctx, "ja").learning)
        assertEquals(500L, WordKnowledgeStore.entry(ctx, "ja", "犬")!!.updatedAt)
    }

    @Test
    fun statusMapAfterLearningFeedsBackIntoReportAndNextPlan() {
        val firstReport = report()
        val firstPlan = BookPrepPlan.build(firstReport)
        assertEquals(4, firstPlan.markLearning(ctx, atMs = 500L))

        val statesAfterLearning = WordKnowledgeStore.statusMap(ctx, "ja")
        assertEquals(4, statesAfterLearning.size)
        val afterLearning = VocabularyAccumulator(ReaderVocabularyConfig(lang = "ja"))
        afterLearning.addPage(0, "猫犬魚鳥", tokens)
        val learningReport = afterLearning.toReport(statuses = statesAfterLearning)
        assertEquals(0, learningReport.knownCount)
        assertEquals(4, learningReport.learningCount)
        assertEquals(4, learningReport.learningTokens)
        assertEquals(0.0, learningReport.coveragePercent, 1e-9)
        assertEquals(100.0, learningReport.assistedCoveragePercent, 1e-9)
        assertEquals(4, learningReport.unknownWords.size)
        assertTrue(learningReport.unknownWords.all { it.status == KnowledgeStatus.LEARNING })
        assertEquals(ReadingReadiness.CHALLENGING, BookPrepPlan.build(learningReport).readiness)

        WordKnowledgeStore.setStatus(ctx, "ja", "猫", KnowledgeStatus.KNOWN, atMs = 2000L)
        WordKnowledgeStore.setStatus(ctx, "ja", "犬", KnowledgeStatus.REVIEWING, atMs = 2001L)

        val mixedStates = WordKnowledgeStore.statusMap(ctx, "ja")
        val mixedAcc = VocabularyAccumulator(ReaderVocabularyConfig(lang = "ja"))
        mixedAcc.addPage(0, "猫犬魚鳥", tokens)
        val mixed = mixedAcc.toReport(statuses = mixedStates)
        assertEquals(1, mixed.knownCount)
        assertEquals(1, mixed.reviewingCount)
        assertEquals(2, mixed.learningCount)
        assertEquals(1, mixed.knownTokens)
        assertEquals(3, mixed.learningTokens)
        assertEquals(25.0, mixed.coveragePercent, 1e-9)
        assertEquals(100.0, mixed.assistedCoveragePercent, 1e-9)
        assertEquals(listOf("犬", "魚", "鳥"), mixed.unknownWords.map { it.word })

        val secondPlan = BookPrepPlan.build(mixed)
        assertEquals(listOf("犬", "魚", "鳥"), secondPlan.preTeach.map { it.word })
        assertEquals(0, secondPlan.markLearning(ctx, atMs = 3000L))
        assertEquals(KnowledgeStatus.REVIEWING, WordKnowledgeStore.status(ctx, "ja", "犬"))
        assertEquals(2001L, WordKnowledgeStore.entry(ctx, "ja", "犬")!!.updatedAt)
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "魚"))
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "鳥"))
        assertEquals(1, WordKnowledgeStore.summary(ctx, "ja").known)
        assertEquals(1, WordKnowledgeStore.summary(ctx, "ja").reviewing)
        assertEquals(2, WordKnowledgeStore.summary(ctx, "ja").learning)
    }

    @Test
    fun emptyPreTeachPlanDoesNotTouchStore() {
        val report = report()
        val plan = BookPrepPlan.build(report, topN = 0)
        assertTrue(plan.preTeach.isEmpty())
        assertEquals(0, plan.markLearning(ctx, atMs = 42L))
        assertEquals(0, WordKnowledgeStore.summary(ctx, "ja").total)
        assertTrue(plan.toSlukaWordMap().isEmpty())
    }
}
