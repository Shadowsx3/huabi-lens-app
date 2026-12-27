package com.huabi.lens.reader.analysis

import com.huabi.lens.reader.study.KnowledgeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookPrepPlanTest {

    private val sampleText = "猫は犬が好きです。犬と猫が走る。魚が泳ぐ。"

    private fun sampleReport(
        statuses: Map<String, KnowledgeStatus> = emptyMap(),
        config: ReaderVocabularyConfig = ReaderVocabularyConfig(lang = "ja", topWords = 20, unknownLimit = 20),
        title: String = "Test Book",
    ): BookVocabularyReport {
        val tokens = listOf(
            token("猫", start = 0),
            token("は", kind = TokenKind.PARTICLE, start = 1),
            token("犬", reading = "いぬ", start = 2),
            token("が", kind = TokenKind.PARTICLE, start = 3),
            token("好き", reading = "すき", start = 4),
            token("です", kind = TokenKind.AUXILIARY, start = 6),
            token("。", base = "。", kind = TokenKind.PUNCTUATION, start = 8),
            token("犬", reading = "いぬ", start = 9),
            token("と", kind = TokenKind.PARTICLE, start = 10),
            token("猫", start = 11),
            token("が", kind = TokenKind.PARTICLE, start = 12),
            token("走る", reading = "はしる", start = 13),
            token("。", base = "。", kind = TokenKind.PUNCTUATION, start = 15),
            token("魚", reading = "さかな", start = 16),
            token("が", kind = TokenKind.PARTICLE, start = 17),
            token("泳ぐ", reading = "およぐ", start = 18),
            token("。", base = "。", kind = TokenKind.PUNCTUATION, start = 20),
        )
        val acc = VocabularyAccumulator(config)
        acc.addPage(0, sampleText, tokens)
        return acc.toReport(statuses = statuses, title = title)
    }

    private val partialKnown = mapOf(
        "猫" to KnowledgeStatus.KNOWN,
        "好き" to KnowledgeStatus.KNOWN,
        "走る" to KnowledgeStatus.KNOWN,
        "泳ぐ" to KnowledgeStatus.KNOWN,
    )

    private val allKnown = mapOf(
        "猫" to KnowledgeStatus.KNOWN,
        "犬" to KnowledgeStatus.KNOWN,
        "好き" to KnowledgeStatus.KNOWN,
        "走る" to KnowledgeStatus.KNOWN,
        "魚" to KnowledgeStatus.KNOWN,
        "泳ぐ" to KnowledgeStatus.KNOWN,
    )

    private fun candidate(
        sentence: String,
        vararg unknown: String,
        sourceId: String = "book-1",
        page: Int = 0,
        score: Double,
    ): IPlusOneCandidate = IPlusOneCandidate(
        sentence = sentence,
        sourceId = sourceId,
        page = page,
        unknownWords = unknown.toList(),
        knownWordsCount = 2,
        knownUniqueWords = 2,
        contentWordsCount = 3,
        score = score,
    )

    private fun planCandidates(): List<IPlusOneCandidate> = listOf(
        candidate("犬と猫が走る。", "犬", score = 90.0),
        candidate("猫は犬が好きです。", "犬", score = 85.0),
        candidate("大きな犬が走る。", "犬", score = 70.0),
        candidate("四つ目の犬の文。", "犬", score = 60.0),
        candidate("魚が泳ぐ。", "魚", score = 75.0),
    )

    private fun manualPlan(
        report: BookVocabularyReport,
        items: List<PreTeachItem>,
    ): BookPrepPlan = BookPrepPlan(
        report = report,
        preTeach = items,
        comprehension = BookPrepPlan.comprehensionFor(report.coveragePercent, report.contentTokens),
        readiness = BookPrepPlan.readinessFor(report.coveragePercent, report.contentTokens),
        readinessLabel = BookPrepPlan.readinessLabelFor(report.coveragePercent, report.contentTokens),
        readingTime = BookPrepPlan.estimateReadingTime(report.totalCharacters, report.lang),
        threshold = report.threshold,
    )

    // ---- report sanity used by plan tests ----------------------------------

    @Test
    fun sampleReportHasExpectedShape() {
        val report = sampleReport(statuses = partialKnown)
        assertEquals(1, report.pagesScanned)
        assertEquals(1, report.pagesAnalyzed)
        assertEquals(8, report.contentTokens)
        assertEquals(6, report.uniqueWords)
        assertEquals(4, report.knownCount)
        assertEquals(2, report.newCount)
        assertEquals(5, report.knownTokens)
        assertEquals(3, report.newTokens)
        assertEquals(62.5, report.coveragePercent, 1e-9)
        assertEquals(62.5, report.assistedCoveragePercent, 1e-9)
        assertFalse(report.passesThreshold)
        assertFalse(report.comfortable)
        assertEquals(listOf("猫", "犬", "好き", "走る", "魚", "泳ぐ"), report.frequentWords.map { it.word })
        assertEquals(listOf("犬", "魚"), report.unknownWords.map { it.word })
        assertEquals("いぬ", report.frequentWords[1].reading)
        assertEquals("猫は犬が好きです。", report.frequentWords[1].sampleSentence)
        assertEquals("魚が泳ぐ。", report.unknownWords[1].sampleSentence)
        assertEquals(2, report.unknownWords[0].count)
        assertEquals(25.0, report.unknownWords[0].sharePercent, 1e-9)
        assertEquals(sampleText.codePointCount(0, sampleText.length), report.totalCharacters)
    }

    // ---- pre-teach plan ----------------------------------------------------

    @Test
    fun buildPreTeachListWithIPlusOneSamplesAndFallback() {
        val report = sampleReport(statuses = partialKnown)
        val plan = BookPrepPlan.build(report, planCandidates(), topN = 2)
        assertEquals(2, plan.preTeach.size)
        assertEquals(listOf("犬", "魚"), plan.preTeach.map { it.word })
        assertEquals(report, plan.report)
        assertEquals(95.0, plan.threshold, 1e-9)
        assertEquals(ComprehensionBand.CHALLENGING, plan.comprehension.band)
        assertEquals(plan.comprehension, plan.comprehensionEstimate)
        assertEquals(plan.readinessLabel, plan.readingReadinessLabel)
        assertEquals(ReadingReadiness.CHALLENGING, plan.readiness)
        assertEquals(report.estimatedReadingMinutes, plan.readingTime.minutes)
        assertEquals(report.totalCharacters, plan.readingTime.totalCharacters)

        val dog = plan.preTeach[0]
        assertEquals("いぬ", dog.reading)
        assertEquals(2, dog.count)
        assertEquals(25.0, dog.sharePercent, 1e-9)
        assertEquals(0, dog.firstPage)
        assertEquals(KnowledgeStatus.NEW, dog.status)
        assertEquals(2.0, dog.score, 1e-9)
        assertTrue(dog.isNew)
        assertEquals("猫は犬が好きです。", dog.sampleSentence)
        assertEquals(
            listOf("犬と猫が走る。", "猫は犬が好きです。", "大きな犬が走る。"),
            dog.iPlusOneSentences,
        )
        assertEquals(
            listOf("犬と猫が走る。", "猫は犬が好きです。", "大きな犬が走る。"),
            dog.sampleSentences(),
        )

        val fish = plan.preTeach[1]
        assertEquals("さかな", fish.reading)
        assertEquals(1, fish.count)
        assertEquals(12.5, fish.sharePercent, 1e-9)
        assertEquals("魚が泳ぐ。", fish.sampleSentence)
        assertEquals(listOf("魚が泳ぐ。"), fish.iPlusOneSentences)
        assertEquals(listOf("魚が泳ぐ。"), fish.sampleSentences())
    }

    @Test
    fun buildRespectsTopNLimitsAndFallsBackWhenUnknownListIsEmpty() {
        val allUnknown = sampleReport()
        assertEquals(6, allUnknown.unknownWords.size)

        val topOne = BookPrepPlan.build(allUnknown, planCandidates(), topN = 1)
        assertEquals(listOf("猫"), topOne.preTeach.map { it.word })

        val topThree = BookPrepPlan.build(allUnknown, emptyList(), topN = 3)
        assertEquals(listOf("猫", "犬", "好き"), topThree.preTeach.map { it.word })
        assertTrue(topThree.preTeach.all { it.iPlusOneSentences.isEmpty() })
        assertTrue(topThree.preTeach.all { it.sampleSentence.isNotEmpty() })

        val none = BookPrepPlan.build(allUnknown, planCandidates(), topN = 0)
        assertTrue(none.preTeach.isEmpty())
        assertTrue(BookPrepPlan.build(allUnknown, emptyList(), topN = -3).preTeach.isEmpty())

        val limitedConfigReport = sampleReport(
            statuses = partialKnown,
            config = ReaderVocabularyConfig(lang = "ja", topWords = 20, unknownLimit = 0),
        )
        assertTrue(limitedConfigReport.unknownWords.isEmpty())
        assertEquals(6, limitedConfigReport.frequentWords.size)
        val fallback = BookPrepPlan.build(limitedConfigReport, emptyList(), topN = 10)
        assertEquals(listOf("犬", "魚"), fallback.preTeach.map { it.word })
        assertEquals(2, fallback.preTeach[0].count)
    }

    @Test
    fun fullyKnownReportIsIndependentWithNoPreTeach() {
        val report = sampleReport(statuses = allKnown)
        assertEquals(100.0, report.coveragePercent, 1e-9)
        assertTrue(report.unknownWords.isEmpty())
        val plan = BookPrepPlan.build(report, planCandidates(), topN = 10)
        assertTrue(plan.preTeach.isEmpty())
        assertEquals(ComprehensionBand.INDEPENDENT, plan.comprehension.band)
        assertEquals(ReadingReadiness.READY, plan.readiness)
        assertEquals("Ready to read: 98%+ of words are familiar", plan.readinessLabel)
        assertTrue(plan.comprehension.passes95)
        assertTrue(plan.comprehension.passes98)
        assertTrue(plan.comprehension.label.contains("98%+"))
        assertTrue(plan.comprehension.detail.contains("100.0%"))
    }

    @Test
    fun emptyReportProducesEmptyPlan() {
        val report = VocabularyAccumulator().toReport(title = "Empty")
        val plan = BookPrepPlan.build(report)
        assertTrue(plan.preTeach.isEmpty())
        assertEquals(0.0, plan.comprehension.coveragePercent, 1e-9)
        assertEquals("No readable text", plan.comprehension.label)
        assertEquals(ReadingReadiness.EMPTY, plan.readiness)
        assertTrue(plan.readinessLabel.contains("No readable text"))
        assertEquals(0, plan.readingTime.minutes)
        assertEquals(0, plan.readingTime.totalCharacters)
        assertEquals("0 min", plan.readingTime.label)
        assertTrue(plan.toTsv().isNotEmpty())
        assertEquals(1, plan.toTsv().trimEnd('\n').split('\n').size)
    }

    // ---- comprehension and readiness bands ---------------------------------

    @Test
    fun comprehensionBandsUse95And98Thresholds() {
        val independent = BookPrepPlan.comprehensionFor(100.0, 10)
        assertEquals(ComprehensionBand.INDEPENDENT, independent.band)
        assertTrue(independent.passes95)
        assertTrue(independent.passes98)
        assertEquals("Independent (98%+ coverage)", independent.label)
        assertTrue(independent.detail.contains("100.0%"))
        assertTrue(independent.detail.contains("independent reading"))
        assertEquals(100.0, independent.coveragePercent, 1e-9)

        val boundary98 = BookPrepPlan.comprehensionFor(98.0, 10)
        assertEquals(ComprehensionBand.INDEPENDENT, boundary98.band)
        assertTrue(boundary98.passes95)
        assertTrue(boundary98.passes98)

        val justBelow98 = BookPrepPlan.comprehensionFor(97.99, 10)
        assertEquals(ComprehensionBand.SUPPORTED, justBelow98.band)
        assertTrue(justBelow98.passes95)
        assertFalse(justBelow98.passes98)
        assertEquals("Supported (95% to 98% coverage)", justBelow98.label)
        assertTrue(justBelow98.detail.contains("familiar words"))
        assertTrue(justBelow98.detail.contains("lookups"))

        val boundary95 = BookPrepPlan.comprehensionFor(95.0, 10)
        assertEquals(ComprehensionBand.SUPPORTED, boundary95.band)
        assertTrue(boundary95.passes95)
        assertFalse(boundary95.passes98)

        val justBelow95 = BookPrepPlan.comprehensionFor(94.99, 10)
        assertEquals(ComprehensionBand.CHALLENGING, justBelow95.band)
        assertFalse(justBelow95.passes95)
        assertFalse(justBelow95.passes98)
        assertEquals("Challenging (under 95% coverage)", justBelow95.label)
        assertTrue(justBelow95.detail.contains("familiar words"))
        assertTrue(justBelow95.detail.contains("pre-teach"))

        val noTokens = BookPrepPlan.comprehensionFor(80.0, 0)
        assertEquals(ComprehensionBand.CHALLENGING, noTokens.band)
        assertEquals(0.0, noTokens.coveragePercent, 1e-9)
        assertEquals("No readable text", noTokens.label)
        assertFalse(noTokens.passes95)
        assertFalse(noTokens.passes98)
        assertTrue(noTokens.detail.contains("no content words"))
    }

    @Test
    fun readinessBandsAndLabelsCoverAllStates() {
        assertEquals(ReadingReadiness.READY, BookPrepPlan.readinessFor(99.0, 5))
        assertEquals(ReadingReadiness.READY, BookPrepPlan.readinessFor(98.0, 5))
        assertEquals(ReadingReadiness.SUPPORTED, BookPrepPlan.readinessFor(97.999, 5))
        assertEquals(ReadingReadiness.SUPPORTED, BookPrepPlan.readinessFor(95.0, 5))
        assertEquals(ReadingReadiness.CHALLENGING, BookPrepPlan.readinessFor(94.999, 5))
        assertEquals(ReadingReadiness.EMPTY, BookPrepPlan.readinessFor(0.0, 0))
        assertEquals(ReadingReadiness.EMPTY, BookPrepPlan.readinessFor(100.0, 0))

        assertTrue(BookPrepPlan.readinessLabelFor(99.0, 5).contains("Ready to read"))
        assertTrue(BookPrepPlan.readinessLabelFor(97.0, 5).contains("Readable with support"))
        assertTrue(BookPrepPlan.readinessLabelFor(50.0, 5).contains("Challenging"))
        assertTrue(BookPrepPlan.readinessLabelFor(0.0, 0).contains("No readable text"))
        assertEquals("Ready", ReadingReadiness.READY.label)
        assertEquals("Supported", ReadingReadiness.SUPPORTED.label)
        assertEquals("Challenging", ReadingReadiness.CHALLENGING.label)
        assertEquals("No readable text", ReadingReadiness.EMPTY.label)
    }

    @Test
    fun readingTimeEstimatesUseLanguagePaceAndRoundUp() {
        val zero = BookPrepPlan.estimateReadingTime(0, "ja")
        assertEquals(0, zero.minutes)
        assertEquals(0, zero.totalCharacters)
        assertEquals("0 min", zero.label)
        val negative = BookPrepPlan.estimateReadingTime(-50, "ja")
        assertEquals(0, negative.minutes)
        assertEquals(0, negative.totalCharacters)

        assertEquals(1, BookPrepPlan.estimateReadingTime(1, "ja").minutes)
        assertEquals(1, BookPrepPlan.estimateReadingTime(300, "ja").minutes)
        assertEquals(2, BookPrepPlan.estimateReadingTime(301, "ja").minutes)
        assertEquals(1, BookPrepPlan.estimateReadingTime(300, "ko").minutes)
        assertEquals(2, BookPrepPlan.estimateReadingTime(301, "ko").minutes)
        assertEquals(1, BookPrepPlan.estimateReadingTime(240, "zh").minutes)
        assertEquals(2, BookPrepPlan.estimateReadingTime(241, "zh").minutes)
        assertEquals(1, BookPrepPlan.estimateReadingTime(240, "zh-Hant").minutes)
        assertEquals(2, BookPrepPlan.estimateReadingTime(241, "zh-Hant").minutes)
        assertEquals(1, BookPrepPlan.estimateReadingTime(200, "en").minutes)
        assertEquals(2, BookPrepPlan.estimateReadingTime(201, "en").minutes)

        val ja = BookPrepPlan.estimateReadingTime(300, "ja")
        assertEquals(300, ja.totalCharacters)
        assertEquals("About 1 min (300 characters at 300 characters/min)", ja.label)
        val zh = BookPrepPlan.estimateReadingTime(240, "zh-Hant")
        assertEquals("About 1 min (240 characters at 240 characters/min)", zh.label)
        assertTrue(BookPrepPlan.estimateReadingTime(450, "en").label.contains("200 characters/min"))
        assertFalse(BookPrepPlan.estimateReadingTime(450, "ja").label.contains("en"))
    }

    // ---- exports -----------------------------------------------------------

    @Test
    fun tsvAndSlukaWordMapExportsAreStable() {
        val report = sampleReport(statuses = partialKnown)
        val plan = BookPrepPlan.build(report, planCandidates(), topN = 2)
        val tsv = plan.toTsv()
        assertTrue(tsv.endsWith("\n"))
        val lines = tsv.trimEnd('\n').split('\n')
        assertEquals(3, lines.size)
        assertEquals(
            "word\treading\tcount\tshare_percent\tfirst_page\tstatus\tsample_sentence",
            lines[0],
        )
        assertEquals("犬\tいぬ\t2\t25.00\t1\tNEW\t犬と猫が走る。", lines[1])
        assertEquals("魚\tさかな\t1\t12.50\t1\tNEW\t魚が泳ぐ。", lines[2])

        val bodyOnly = plan.toTsv(includeHeader = false)
        val bodyLines = bodyOnly.trimEnd('\n').split('\n')
        assertEquals(2, bodyLines.size)
        assertTrue(bodyLines[0].startsWith("犬\tいぬ\t2\t"))
        assertEquals(tsv, BookPrepPlan.build(report, planCandidates(), topN = 2).toTsv())

        assertEquals(mapOf("犬" to 1, "魚" to 1), plan.toSlukaWordMap())
        assertEquals(mapOf("犬" to 5, "魚" to 5), plan.toSlukaWordMap(status = 5))

        val escaping = manualPlan(
            report,
            listOf(
                PreTeachItem(
                    word = " a\tb ",
                    reading = "c\nd",
                    count = 1,
                    sharePercent = 1.234,
                    firstPage = -1,
                    status = KnowledgeStatus.LEARNING,
                    score = 1.0,
                    sampleSentence = "line1\tline2\nline3",
                ),
                PreTeachItem(word = "   ", reading = "x"),
            ),
        )
        val escapeLines = escaping.toTsv().trimEnd('\n').split('\n')
        assertEquals(3, escapeLines.size)
        assertEquals("a b\tc d\t1\t1.23\t\tLEARNING\tline1 line2 line3", escapeLines[1])
        assertEquals("\tx\t0\t0.00\t\tNEW\t", escapeLines[2])
        assertEquals(mapOf("a b" to 1), escaping.toSlukaWordMap())
        assertEquals(mapOf("a b" to 6), escaping.toSlukaWordMap(status = 6))
    }

    @Test
    fun preTeachSampleSentencesDedupeAndDropBlanks() {
        val item = PreTeachItem(
            word = "犬",
            iPlusOneSentences = listOf("B。", " A。 ", "B。", "  "),
            sampleSentence = "A。",
        )
        assertEquals(listOf("B。", "A。"), item.sampleSentences())
        val fallbackOnly = PreTeachItem(word = "犬", sampleSentence = " sample ")
        assertEquals(listOf("sample"), fallbackOnly.sampleSentences())
        val noSamples = PreTeachItem(word = "犬", sampleSentence = "   ")
        assertTrue(noSamples.sampleSentences().isEmpty())
        assertTrue(PreTeachItem(word = "犬", status = KnowledgeStatus.NEW).isNew)
        assertFalse(PreTeachItem(word = "犬", status = KnowledgeStatus.LEARNING).isNew)
    }

    // ---- formatter ---------------------------------------------------------

    @Test
    fun markdownSummaryContainsAllSectionsAndTableRows() {
        val report = sampleReport(statuses = partialKnown)
        val plan = BookPrepPlan.build(report, planCandidates(), topN = 2)
        val candidates = listOf(
            candidate("犬と猫が走る。", "犬", sourceId = "book-1", page = 0, score = 90.0),
            candidate("魚が泳ぐ。", "魚", sourceId = "book-1", page = 0, score = 75.5),
        )
        val md = ReadingInsightsFormatter.markdown(report, plan, candidates, maxWords = 3)
        assertTrue(md.startsWith("## Reading insights: Test Book"))
        assertTrue(md.contains("- Pages scanned: 1 (pages with words: 1)"))
        assertTrue(md.contains("- Content words: 8 tokens, 6 unique"))
        assertTrue(md.contains("- Vocabulary states: 4 known, 0 learning, 0 reviewing, 2 new, 0 ignored"))
        assertTrue(md.contains("- Familiar-word coverage: 62.5% (threshold 95.0%: not yet)"))
        assertTrue(md.contains("- Assisted coverage (familiar plus learning/reviewing): 62.5%"))
        assertTrue(md.contains("- Level estimate: Rough JLPT estimate:"))
        assertTrue(md.contains("- Estimated reading time: 1 min"))
        assertTrue(md.contains("- Readiness: Challenging: under 95% of words are familiar; consider pre-teaching"))
        assertTrue(md.contains("- Comprehension: Challenging (under 95% coverage)."))
        assertTrue(md.contains("### Top frequent words"))
        assertTrue(md.contains("| 猫 |  | 2 | 25.0% | KNOWN | 1 |"))
        assertTrue(md.contains("| 犬 | いぬ | 2 | 25.0% | NEW | 1 |"))
        assertTrue(md.contains("| 好き | すき | 1 | 12.5% | KNOWN | 1 |"))
        assertFalse(md.contains("| 走る |"))
        assertTrue(md.contains("### Pre-teach list"))
        assertTrue(md.contains("1. **犬** (いぬ) - 2x, 25.0%, NEW, first page 1"))
        assertTrue(md.contains("   - 犬と猫が走る。"))
        assertTrue(md.contains("   - 猫は犬が好きです。"))
        assertTrue(md.contains("2. **魚** (さかな) - 1x, 12.5%, NEW, first page 1"))
        assertTrue(md.contains("### i+1 sentence picks"))
        assertTrue(md.contains("- 犬と猫が走る。 (book-1, page 1) - target: 犬 - score 90.0"))
        assertTrue(md.contains("- 魚が泳ぐ。 (book-1, page 1) - target: 魚 - score 75.5"))

        val withoutExtras = ReadingInsightsFormatter.markdown(report, plan = null, candidates = emptyList(), maxWords = 3)
        assertTrue(withoutExtras.contains("### Top frequent words"))
        assertFalse(withoutExtras.contains("### Pre-teach list"))
        assertFalse(withoutExtras.contains("### i+1 sentence picks"))

        val noCandidates = ReadingInsightsFormatter.markdown(report, plan, candidates = emptyList(), maxWords = 3)
        assertTrue(noCandidates.contains("### Pre-teach list"))
        assertFalse(noCandidates.contains("### i+1 sentence picks"))
    }

    @Test
    fun markdownAndTextHandleEmptyAndFullyKnownInputs() {
        val empty = VocabularyAccumulator().toReport(title = "Empty")
        val emptyPlan = BookPrepPlan.build(empty)
        val emptyMd = ReadingInsightsFormatter.markdown(empty, emptyPlan, maxWords = 5)
        assertTrue(emptyMd.startsWith("## Reading insights: Empty"))
        assertTrue(emptyMd.contains("- Content words: 0 tokens, 0 unique"))
        assertTrue(emptyMd.contains("No content words found."))
        assertTrue(emptyMd.contains("No readable text to estimate"))
        assertTrue(emptyMd.contains("No readable text found"))
        assertTrue(emptyMd.contains("No unknown words to pre-teach."))

        val known = sampleReport(statuses = allKnown, title = "")
        val knownPlan = BookPrepPlan.build(known)
        val knownMd = ReadingInsightsFormatter.markdown(known, knownPlan, maxWords = 10)
        assertTrue(knownMd.startsWith("## Reading insights\n"))
        assertTrue(knownMd.contains("Ready to read: 98%+ of words are familiar"))
        assertTrue(knownMd.contains("Independent (98%+ coverage)"))
        assertTrue(knownMd.contains("No unknown words to pre-teach."))
        assertTrue(knownMd.contains("| 猫 |  | 2 | 25.0% | KNOWN | 1 |"))
        assertFalse(knownMd.contains("### i+1 sentence picks"))

        val zeroLimitMd = ReadingInsightsFormatter.markdown(known, knownPlan, candidates = emptyList(), maxWords = 0)
        assertTrue(zeroLimitMd.contains("| Word | Reading | Count | Share | Status | First page |"))
        assertFalse(zeroLimitMd.contains("| 猫 |"))
        assertFalse(zeroLimitMd.contains("No content words found."))
    }

    @Test
    fun plainTextSummaryContainsAllSections() {
        val report = sampleReport(statuses = partialKnown)
        val plan = BookPrepPlan.build(report, planCandidates(), topN = 2)
        val candidates = listOf(
            candidate("犬と猫が走る。", "犬", sourceId = "book-1", page = 0, score = 90.0),
            candidate("魚が泳ぐ。", "魚", sourceId = "book-1", page = 0, score = 75.5),
        )
        val text = ReadingInsightsFormatter.text(report, plan, candidates, maxWords = 3)
        assertTrue(text.startsWith("Reading insights: Test Book"))
        assertTrue(text.contains("Pages: 1 (with words: 1)"))
        assertTrue(text.contains("Words: 8 tokens, 6 unique"))
        assertTrue(text.contains("States: 4 known, 0 learning, 0 reviewing, 2 new, 0 ignored"))
        assertTrue(text.contains("Coverage: 62.5% (threshold 95.0%, not yet)"))
        assertTrue(text.contains("Level estimate: Rough JLPT estimate:"))
        assertTrue(text.contains("Reading time: 1 min"))
        assertTrue(text.contains("Readiness: Challenging: under 95% of words are familiar; consider pre-teaching"))
        assertTrue(text.contains("Top words:"))
        assertTrue(text.contains("  1. 猫 x2, 25.0%, KNOWN"))
        assertTrue(text.contains("  2. 犬 (いぬ) x2, 25.0%, NEW"))
        assertFalse(text.contains("  4. "))
        assertTrue(text.contains("Pre-teach:"))
        assertTrue(text.contains("  1. 犬 (いぬ) x2, 25.0%, NEW"))
        assertTrue(text.contains("     犬と猫が走る。"))
        assertTrue(text.contains("i+1 picks:"))
        assertTrue(text.contains("  - 犬と猫が走る。 (book-1, page 1) [犬]"))
        assertTrue(text.contains("  - 魚が泳ぐ。 (book-1, page 1) [魚]"))

        val plainNoPlan = ReadingInsightsFormatter.text(report, plan = null, candidates = emptyList(), maxWords = 5)
        assertTrue(plainNoPlan.contains("Top words:"))
        assertFalse(plainNoPlan.contains("Pre-teach:"))
        assertFalse(plainNoPlan.contains("i+1 picks:"))
        assertFalse(plainNoPlan.contains("Readiness:"))

        val emptyText = ReadingInsightsFormatter.text(VocabularyAccumulator().toReport(title = "Empty"))
        assertTrue(emptyText.startsWith("Reading insights: Empty"))
        assertTrue(emptyText.contains("Coverage: 0.0% (threshold 95.0%, not yet)"))
        assertFalse(emptyText.contains("Top words:"))

        assertTrue(plan.toText().startsWith("Reading insights: Test Book"))
        assertTrue(plan.toMarkdown().contains("### Pre-teach list"))
    }

    @Test
    fun progressFormattersProduceCompactStatusLines() {
        assertEquals(
            "Analyzing 10 pages...",
            ReadingInsightsFormatter.progress(AnalysisProgress(AnalysisPhase.STARTING, 0, 10)),
        )
        assertEquals(
            "Analyzing page 3 of 10: 120 words, 45 unique",
            ReadingInsightsFormatter.progress(
                AnalysisProgress(AnalysisPhase.PAGE, 3, 10, contentTokens = 120, uniqueWords = 45, currentPageIndex = 2)
            ),
        )
        assertEquals(
            "Analysis complete: 500 words, 120 unique across 10 pages",
            ReadingInsightsFormatter.progress(
                AnalysisProgress(AnalysisPhase.COMPLETE, 10, 10, contentTokens = 500, uniqueWords = 120)
            ),
        )
        assertEquals(
            "Scanned 3 of 5: 2 i+1 candidates",
            ReadingInsightsFormatter.iPlusOneProgress(IPlusOneProgress(3, 5, 2)),
        )
        assertEquals(
            "Analyzing 0 pages...",
            ReadingInsightsFormatter.progress(AnalysisProgress(AnalysisPhase.STARTING, 0, 0)),
        )

        val progress = AnalysisProgress(AnalysisPhase.PAGE, 1, 4, 10, 5, 0)
        assertEquals(25.0, progress.percent, 1e-9)
        val completed = AnalysisProgress(AnalysisPhase.COMPLETE, 0, 0)
        assertEquals(100.0, completed.percent, 1e-9)
        assertEquals(0.0, IPlusOneProgress(0, 0, 0).percent, 1e-9)
        assertEquals(50.0, IPlusOneProgress(1, 2, 0).percent, 1e-9)
    }

    @Test
    fun sampleSentencesAndCandidatesRemainDeterministicUnderReordering() {
        val report = sampleReport(statuses = partialKnown)
        val plan = BookPrepPlan.build(report, planCandidates(), topN = 2)
        val shuffledPlan = BookPrepPlan.build(report, planCandidates().reversed(), topN = 2)
        assertEquals(
            plan.preTeach[0].iPlusOneSentences,
            shuffledPlan.preTeach[0].iPlusOneSentences,
        )
        assertEquals(plan.toTsv(), shuffledPlan.toTsv())
        assertNotNull(plan.preTeach[0].iPlusOneSentences.firstOrNull())
        assertNull(plan.preTeach.firstOrNull { it.word == "存在しない" })
    }
}
