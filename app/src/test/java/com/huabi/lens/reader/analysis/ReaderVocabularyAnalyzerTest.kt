package com.huabi.lens.reader.analysis

import com.huabi.lens.language.TokenSpan
import com.huabi.lens.reader.Chapter
import com.huabi.lens.reader.study.KnowledgeStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CancellationException

class ReaderVocabularyAnalyzerTest {

    // ---- helpers -----------------------------------------------------------

    private fun accumulator(config: ReaderVocabularyConfig = ReaderVocabularyConfig(lang = "ja")) =
        VocabularyAccumulator(config)

    private fun emptyReport(): BookVocabularyReport = accumulator().toReport()

    // ---- token filtering and basic counts ---------------------------------

    @Test
    fun basicCountsSkipPunctuationParticlesAndNonLetters() {
        val text = "私は猫を食べた。猫！123"
        val tokens = listOf(
            token("私", start = 0),
            token("は", kind = TokenKind.PARTICLE, start = 1),
            token("猫", start = 2),
            token("を", kind = TokenKind.PARTICLE, start = 3),
            token("食べ", base = "食べる", reading = "たべる", start = 4),
            token("た", kind = TokenKind.AUXILIARY, start = 6),
            token("。", kind = TokenKind.PUNCTUATION, start = 7),
            token("猫", start = 8),
            token("！", kind = TokenKind.PUNCTUATION, start = 9),
            token("123", base = "123", start = 10),
            token("😺", base = "😺", kind = TokenKind.SYMBOL, start = 13),
        )
        val acc = accumulator()
        acc.addPage(0, text, tokens, Chapter(0, "Chapter 1", 0, 0))
        val report = acc.toReport()

        assertEquals(11, report.totalTokens)
        assertEquals(4, report.contentTokens)
        assertEquals(3, report.uniqueWords)
        assertEquals(1, report.pagesScanned)
        assertEquals(1, report.pagesAnalyzed)
        assertFalse(report.empty)
        assertEquals(0, report.knownCount)
        assertEquals(0, report.learningCount)
        assertEquals(0, report.reviewingCount)
        assertEquals(0, report.ignoredCount)
        assertEquals(3, report.newCount)
        assertEquals(0, report.knownTokens)
        assertEquals(4, report.newTokens)
        assertEquals(0.0, report.coveragePercent, 1e-9)
        assertEquals(0.0, report.assistedCoveragePercent, 1e-9)
        assertFalse(report.passesThreshold)
        assertFalse(report.comfortable)

        assertEquals(listOf("猫", "私", "食べる"), report.frequentWords.map { it.word })
        val cat = report.frequentWords[0]
        assertEquals(2, cat.count)
        assertEquals(50.0, cat.sharePercent, 1e-9)
        assertEquals(0, cat.firstPage)
        assertEquals("私は猫を食べた。", cat.sampleSentence)
        assertEquals(KnowledgeStatus.NEW, cat.status)
        assertTrue(cat.isNew)
        assertTrue(cat.isUnknown)
        assertEquals(2.0, cat.score, 1e-9)

        val eat = report.frequentWords[2]
        assertEquals("食べる", eat.word)
        assertEquals("たべる", eat.reading)
        assertEquals(1, eat.count)
        assertEquals("私は猫を食べた。", eat.sampleSentence)
        assertEquals(25.0, eat.sharePercent, 1e-9)
        assertTrue(report.unknownWords.any { it.word == "123" }.not())
        assertTrue(report.unknownWords.any { it.word == "は" }.not())
        assertTrue(report.unknownWords.any { it.word == "。" }.not())
    }

    @Test
    fun inflectedFormsCollapseToBaseAndKeepFirstReading() {
        val text = "食べた。食べます。"
        val tokens = listOf(
            token("食べた", base = "食べる", reading = "たべる", start = 0),
            token("。", base = "。", kind = TokenKind.PUNCTUATION, start = 3),
            token("食べ", base = "食べる", start = 4),
            token("。", base = "。", kind = TokenKind.PUNCTUATION, start = 8),
        )
        val acc = accumulator()
        acc.addPage(0, text, tokens)
        val report = acc.toReport()

        assertEquals(4, report.totalTokens)
        assertEquals(2, report.contentTokens)
        assertEquals(1, report.uniqueWords)
        assertEquals(1, report.frequentWords.size)
        val eat = report.frequentWords[0]
        assertEquals("食べる", eat.word)
        assertEquals("たべる", eat.reading)
        assertEquals(2, eat.count)
        assertEquals(100.0, eat.sharePercent, 1e-9)
        assertEquals("食べた。", eat.sampleSentence)
    }

    @Test
    fun blankTokensReadingsAndUnicodeOffsetsAreHandled() {
        val text = "猫が鳴く。"
        val tokens = listOf(
            token("猫", reading = "  ねこ  ", start = 0),
            token("   ", kind = TokenKind.CONTENT, start = 1),
            token("が", kind = TokenKind.PARTICLE, start = 1),
            token("鳴く", reading = null, start = 2),
            token("。", base = "。", kind = TokenKind.PUNCTUATION, start = 4),
        )
        val acc = accumulator()
        acc.addPage(0, text, tokens)
        val report = acc.toReport()
        assertEquals(5, report.totalTokens)
        assertEquals(2, report.contentTokens)
        assertEquals("ねこ", report.frequentWords[0].reading)
        assertEquals("猫が鳴く。", report.frequentWords[0].sampleSentence)
        assertEquals("猫が鳴く。", report.frequentWords[1].sampleSentence)
    }

    // ---- knowledge states and coverage ------------------------------------

    @Test
    fun knownLearningReviewingIgnoredAndNewCounts() {
        val text = "猫猫犬鳥魚月"
        val tokens = listOf(
            token("猫"), token("猫"), token("犬"), token("鳥"), token("魚"), token("月"),
        )
        val statuses = mapOf(
            "猫" to KnowledgeStatus.KNOWN,
            "犬" to KnowledgeStatus.LEARNING,
            "鳥" to KnowledgeStatus.REVIEWING,
            "魚" to KnowledgeStatus.IGNORED,
            "月" to KnowledgeStatus.NEW,
        )
        val acc = accumulator()
        acc.addPage(0, text, tokens)
        val report = acc.toReport(statuses = statuses)

        assertEquals(6, report.contentTokens)
        assertEquals(5, report.uniqueWords)
        assertEquals(1, report.knownCount)
        assertEquals(1, report.learningCount)
        assertEquals(1, report.reviewingCount)
        assertEquals(1, report.ignoredCount)
        assertEquals(1, report.newCount)
        assertEquals(2, report.familiarCount)
        assertEquals(2, report.knownTokens)
        assertEquals(2, report.learningTokens)
        assertEquals(1, report.ignoredTokens)
        assertEquals(1, report.newTokens)
        assertEquals(50.0, report.coveragePercent, 1e-9)
        assertEquals(5.0 / 6.0 * 100.0, report.assistedCoveragePercent, 1e-6)
        assertFalse(report.passesThreshold)
        assertFalse(report.comfortable)

        val byWord = report.frequentWords.associateBy { it.word }
        assertEquals(listOf("犬", "鳥", "月"), report.unknownWords.map { it.word })
        assertTrue(byWord.getValue("魚").isUnknown.not())
        assertTrue(byWord.getValue("魚").isNew.not())
        assertTrue(byWord.getValue("犬").isUnknown)
        assertTrue(byWord.getValue("犬").isNew.not())
        assertTrue(byWord.getValue("鳥").isUnknown)
        assertTrue(byWord.getValue("月").isNew)
        assertTrue(byWord.getValue("猫").isUnknown.not())
        assertEquals(KnowledgeStatus.REVIEWING, byWord.getValue("鳥").status)
        assertEquals(KnowledgeStatus.IGNORED, byWord.getValue("魚").status)

        val strictConfig = ReaderVocabularyConfig(lang = "ja", ignoredIsKnown = false, threshold = 30.0)
        val strictAcc = VocabularyAccumulator(strictConfig)
        strictAcc.addPage(0, text, tokens)
        val strict = strictAcc.toReport(statuses = statuses)
        assertEquals(1, strict.familiarCount)
        assertEquals(2.0 / 6.0 * 100.0, strict.coveragePercent, 1e-6)
        assertEquals(1, strict.ignoredCount)
        assertEquals(1, strict.knownCount)
        assertEquals(listOf("犬", "鳥", "魚", "月"), strict.unknownWords.map { it.word })
        assertTrue(strict.unknownWords.first { it.word == "魚" }.isUnknown)
        assertTrue(strict.passesThreshold)
        assertFalse(strict.comfortable)
    }

    @Test
    fun thresholdsUse95And98PercentBoundaries() {
        fun reportWith(catCount: Int, dogCount: Int): BookVocabularyReport {
            val tokens = List(catCount) { token("猫") } + List(dogCount) { token("犬") }
            val acc = accumulator(ReaderVocabularyConfig(lang = "ja", threshold = 95.0))
            acc.addPage(0, "猫".repeat(catCount) + "犬".repeat(dogCount), tokens)
            return acc.toReport(statuses = mapOf("猫" to KnowledgeStatus.KNOWN))
        }

        val exactly95 = reportWith(19, 1)
        assertEquals(95.0, exactly95.coveragePercent, 1e-9)
        assertTrue(exactly95.passesThreshold)
        assertFalse(exactly95.comfortable)

        val below95 = reportWith(94, 6)
        assertEquals(94.0, below95.coveragePercent, 1e-9)
        assertFalse(below95.passesThreshold)
        assertFalse(below95.comfortable)

        val exactly98 = reportWith(49, 1)
        assertEquals(98.0, exactly98.coveragePercent, 1e-9)
        assertTrue(exactly98.passesThreshold)
        assertTrue(exactly98.comfortable)

        val below98 = reportWith(97, 3)
        assertEquals(97.0, below98.coveragePercent, 1e-9)
        assertTrue(below98.passesThreshold)
        assertFalse(below98.comfortable)

        val allKnown = reportWith(10, 0)
        assertEquals(100.0, allKnown.coveragePercent, 1e-9)
        assertEquals(0, allKnown.unknownWords.size)
        assertTrue(allKnown.passesThreshold)
        assertTrue(allKnown.comfortable)
        assertEquals(100.0, allKnown.readablePercent, 1e-9)
        assertEquals(100.0, allKnown.assistedCoveragePercent, 1e-9)
    }

    @Test
    fun externalStatusesApplyAndLocalMapWins() {
        val text = "猫犬鳥"
        val tokens = listOf(token("猫"), token("犬"), token("鳥"))
        val acc = accumulator()
        acc.addPage(0, text, tokens)
        val report = acc.toReport(
            statuses = mapOf(" 猫 " to KnowledgeStatus.NEW),
            externalStatuses = mapOf(" 猫 " to KnowledgeStatus.KNOWN, "犬" to KnowledgeStatus.KNOWN, "鳥" to KnowledgeStatus.LEARNING),
        )
        assertEquals(1, report.knownCount)
        assertEquals(1, report.learningCount)
        assertEquals(1, report.newCount)
        assertEquals(1, report.knownTokens)
        assertEquals(100.0 / 3.0, report.coveragePercent, 1e-6)
        val byWord = report.frequentWords.associateBy { it.word }
        assertEquals(KnowledgeStatus.NEW, byWord.getValue("猫").status)
        assertEquals(KnowledgeStatus.KNOWN, byWord.getValue("犬").status)
        assertEquals(KnowledgeStatus.LEARNING, byWord.getValue("鳥").status)
        assertEquals(listOf("猫", "鳥"), report.unknownWords.map { it.word })

        val imported = accumulator()
        imported.addPage(0, text, tokens)
        val full = imported.toReport(
            externalStatuses = mapOf("猫" to KnowledgeStatus.KNOWN, "犬" to KnowledgeStatus.KNOWN, "鳥" to KnowledgeStatus.IGNORED),
        )
        assertEquals(100.0, full.coveragePercent, 1e-9)
        assertEquals(2, full.knownCount)
        assertEquals(1, full.ignoredCount)
        assertEquals(3, full.familiarCount)
        assertTrue(full.passesThreshold)
        assertTrue(full.comfortable)
        assertTrue(full.unknownWords.isEmpty())
    }

    // ---- ranking -----------------------------------------------------------

    @Test
    fun rankingTiesFilteringLimitsAndPriorityBoostAreDeterministic() {
        val text = "b a b a c d d d"
        val tokens = listOf("b", "a", "b", "a", "c", "d", "d", "d").map { token(it) }
        val acc = accumulator()
        acc.addPage(0, text, tokens)
        val report = acc.toReport()

        assertEquals(8, report.contentTokens)
        assertEquals(4, report.uniqueWords)
        assertEquals(listOf("d", "b", "a", "c"), report.frequentWords.map { it.word })
        assertEquals(listOf("d", "b", "a", "c"), report.unknownWords.map { it.word })
        assertEquals(37.5, report.frequentWords[0].sharePercent, 1e-9)
        assertEquals(25.0, report.frequentWords[1].sharePercent, 1e-9)

        val filtered = accumulator(ReaderVocabularyConfig(lang = "ja", minCount = 2))
        filtered.addPage(0, text, tokens)
        val filteredReport = filtered.toReport()
        assertEquals(listOf("d", "b", "a"), filteredReport.frequentWords.map { it.word })
        assertEquals(listOf("d", "b", "a"), filteredReport.unknownWords.map { it.word })
        assertEquals(8, filteredReport.contentTokens)
        assertEquals(4, filteredReport.uniqueWords)

        val limited = accumulator(ReaderVocabularyConfig(lang = "ja", topWords = 1, unknownLimit = 2))
        limited.addPage(0, text, tokens)
        val limitedReport = limited.toReport()
        assertEquals(listOf("d"), limitedReport.frequentWords.map { it.word })
        assertEquals(listOf("d", "b"), limitedReport.unknownWords.map { it.word })

        val boosted = accumulator(
            ReaderVocabularyConfig(lang = "ja", priorityWords = setOf("  c "), priorityBoost = 1.5)
        )
        boosted.addPage(0, text, tokens)
        val boostedReport = boosted.toReport()
        assertEquals(listOf("d", "c", "b", "a"), boostedReport.frequentWords.map { it.word })
        assertEquals(2.5, boostedReport.frequentWords[1].score, 1e-9)
        assertEquals(1, boostedReport.frequentWords[1].count)
        assertEquals(3.0, boostedReport.frequentWords[0].score, 1e-9)

        val statuses = mapOf("d" to KnowledgeStatus.KNOWN, "b" to KnowledgeStatus.LEARNING)
        val withStates = accumulator()
        withStates.addPage(0, text, tokens)
        val stateReport = withStates.toReport(statuses = statuses)
        assertEquals(listOf("d", "b", "a", "c"), stateReport.frequentWords.map { it.word })
        assertEquals(listOf("b", "a", "c"), stateReport.unknownWords.map { it.word })
        val b = stateReport.frequentWords.first { it.word == "b" }
        assertEquals(KnowledgeStatus.LEARNING, b.status)
        assertFalse(b.isNew)
        assertTrue(b.isUnknown)
    }

    @Test
    fun negativeOrZeroLimitsClampToEmptyLists() {
        val acc = accumulator(ReaderVocabularyConfig(lang = "ja", topWords = -1, unknownLimit = 0, minCount = 0))
        acc.addPage(0, "猫 犬", listOf(token("猫"), token("犬")))
        val report = acc.toReport()
        assertEquals(2, report.contentTokens)
        assertTrue(report.frequentWords.isEmpty())
        assertTrue(report.unknownWords.isEmpty())
    }

    // ---- empty input, estimates, reading time -----------------------------

    @Test
    fun emptyWhitespaceAndPunctuationOnlyReportsAreClean() {
        val empty = emptyReport()
        assertTrue(empty.empty)
        assertEquals(0, empty.contentTokens)
        assertEquals(0, empty.uniqueWords)
        assertEquals(0.0, empty.coveragePercent, 1e-9)
        assertFalse(empty.passesThreshold)
        assertFalse(empty.comfortable)
        assertNull(empty.estimatedJlptLevel)
        assertEquals("No readable text to estimate", empty.levelEstimateLabel)
        assertEquals(0, empty.estimatedReadingMinutes)
        assertTrue(empty.frequentWords.isEmpty())
        assertTrue(empty.unknownWords.isEmpty())
        assertTrue(empty.chapters.isEmpty())

        val acc = accumulator()
        acc.addPage(0, "   ", emptyList())
        acc.addPage(1, "。！？", listOf(
            token("。", base = "。", kind = TokenKind.PUNCTUATION),
            token("！", base = "！", kind = TokenKind.PUNCTUATION),
            token("？", base = "？", kind = TokenKind.PUNCTUATION),
        ))
        val report = acc.toReport()
        assertTrue(report.empty)
        assertEquals(2, report.pagesScanned)
        assertEquals(0, report.pagesAnalyzed)
        assertEquals(3, report.totalTokens)
        assertEquals(0, report.contentTokens)
        assertEquals(0, report.uniqueWords)
        assertEquals(0, report.chapters.size)
        assertFalse(report.passesThreshold)
        assertEquals(0, report.estimatedReadingMinutes)
    }

    @Test
    fun jlptHeuristicAndReadingTimeEstimates() {
        val kanaAcc = accumulator()
        kanaAcc.addPage(0, "ねこ いぬ さかな", listOf(token("ねこ"), token("いぬ"), token("さかな")))
        val kana = kanaAcc.toReport()
        assertEquals("N5", kana.estimatedJlptLevel)
        assertTrue(kana.levelEstimateLabel.contains("N5"))
        assertTrue(kana.levelEstimateLabel.contains("heuristic"))
        assertTrue(kana.levelEstimateLabel.contains("not a placement"))
        assertEquals(1, kana.estimatedReadingMinutes)
        assertEquals("About 1 min (9 characters at 300 characters/min)", BookPrepPlan.estimateReadingTime(9, "ja").label)

        val kanjiAcc = accumulator()
        kanjiAcc.addPage(0, "鬱蒼 薔薇 顕微鏡", listOf(token("鬱蒼"), token("薔薇"), token("顕微鏡")))
        val kanji = kanjiAcc.toReport()
        assertEquals("N1", kanji.estimatedJlptLevel)
        assertTrue(kanji.levelEstimateLabel.contains("N1"))
        assertTrue(kanji.levelEstimateLabel.contains("not a placement"))

        val enAcc = accumulator(ReaderVocabularyConfig(lang = "en"))
        enAcc.addPage(0, "cat dog", listOf(token("cat"), token("dog")))
        val en = enAcc.toReport()
        assertNull(en.estimatedJlptLevel)
        assertTrue(en.levelEstimateLabel.contains("Japanese text only"))
        assertEquals(1, en.estimatedReadingMinutes)

        assertEquals("N5", estimateJlptLevel("ja", 14, 86, 0, 3))
        assertEquals("N4", estimateJlptLevel("ja", 15, 85, 0, 3))
        assertEquals("N4", estimateJlptLevel("ja", 23, 77, 0, 3))
        assertEquals("N3", estimateJlptLevel("ja", 24, 76, 0, 3))
        assertEquals("N3", estimateJlptLevel("ja", 32, 68, 0, 3))
        assertEquals("N2", estimateJlptLevel("ja", 33, 67, 0, 3))
        assertEquals("N2", estimateJlptLevel("ja", 41, 59, 0, 3))
        assertEquals("N1", estimateJlptLevel("ja", 42, 58, 0, 3))
        assertNull(estimateJlptLevel("en", 42, 58, 0, 3))
        assertNull(estimateJlptLevel("ja", 42, 58, 0, 0))
    }

    // ---- chapters ----------------------------------------------------------

    @Test
    fun chaptersAreSortedByIndexAndCarryCoverage() {
        val acc = accumulator()
        acc.addPage(2, "鳥 魚", listOf(token("鳥"), token("魚")), Chapter(1, "Ch2", 2, 3))
        acc.addPage(0, "猫 犬", listOf(token("猫"), token("犬")), Chapter(0, "Ch1", 0, 1))
        acc.addPage(1, "猫", listOf(token("猫")), Chapter(0, "Ch1", 0, 1))
        acc.addPage(3, "", emptyList(), Chapter(1, "Ch2", 2, 3))
        val report = acc.toReport(
            statuses = mapOf("猫" to KnowledgeStatus.KNOWN, "鳥" to KnowledgeStatus.KNOWN),
        )
        assertEquals(4, report.pagesScanned)
        assertEquals(3, report.pagesAnalyzed)
        assertEquals(listOf(0, 1), report.chapters.map { it.index })
        assertEquals(listOf("Ch1", "Ch2"), report.chapters.map { it.title })
        val ch1 = report.chapters[0]
        assertEquals(0, ch1.startPage)
        assertEquals(1, ch1.endPage)
        assertEquals(3, ch1.contentTokens)
        assertEquals(2, ch1.uniqueWords)
        assertEquals(1, ch1.unknownUniqueWords)
        assertEquals(2, ch1.knownTokens)
        assertEquals(200.0 / 3.0, ch1.coveragePercent, 1e-6)
        val ch2 = report.chapters[1]
        assertEquals(2, ch2.contentTokens)
        assertEquals(2, ch2.uniqueWords)
        assertEquals(1, ch2.unknownUniqueWords)
        assertEquals(1, ch2.knownTokens)
        assertEquals(50.0, ch2.coveragePercent, 1e-9)
    }

    // ---- document streaming, progress, cancellation, caching ---------------

    @Test
    fun analyzeStreamsDocumentSkipsImagePagesAndReportsProgress() = runBlocking {
        val tokenizer = ScriptedTokenizer(
            mapOf(
                "猫 犬。" to listOf(
                    token("猫"), token("犬"), token("。", base = "。", kind = TokenKind.PUNCTUATION),
                ),
                "鳥。" to listOf(
                    token("鳥"), token("。", base = "。", kind = TokenKind.PUNCTUATION),
                ),
            )
        )
        val doc = FakeBookDocument(
            meta = testMeta(id = "book-1", title = "Test Book"),
            pages = listOf(textPage(0, "猫 犬。"), imagePage(1), textPage(2, "鳥。")),
            chapters = listOf(Chapter(0, "Start", 0, 2)),
        )
        val events = ArrayList<AnalysisProgress>()
        val report = ReaderVocabularyAnalyzer.analyze(
            doc = doc,
            tokenizer = tokenizer,
            statuses = mapOf("猫" to KnowledgeStatus.KNOWN),
            onProgress = { events.add(it) },
        )

        assertFalse(doc.closed)
        assertEquals("book-1", report.bookId)
        assertEquals("Test Book", report.title)
        assertEquals("ja", report.lang)
        assertEquals(2, tokenizer.calls)
        assertEquals(listOf("猫 犬。", "鳥。"), tokenizer.requested)
        assertEquals(3, report.pagesScanned)
        assertEquals(2, report.pagesAnalyzed)
        assertEquals(5, report.totalTokens)
        assertEquals(3, report.contentTokens)
        assertEquals(3, report.uniqueWords)
        assertEquals(1, report.knownCount)
        assertEquals(2, report.newCount)
        assertEquals(1, report.knownTokens)
        assertEquals(2, report.newTokens)
        assertEquals(100.0 / 3.0, report.coveragePercent, 1e-6)
        assertFalse(report.passesThreshold)
        assertEquals(listOf("犬", "鳥"), report.unknownWords.map { it.word })
        assertEquals(1, report.chapters.size)
        assertEquals("Start", report.chapters[0].title)
        assertEquals(3, report.chapters[0].contentTokens)
        assertEquals(2, report.chapters[0].unknownUniqueWords)

        assertEquals(
            listOf(
                AnalysisPhase.STARTING,
                AnalysisPhase.PAGE,
                AnalysisPhase.PAGE,
                AnalysisPhase.PAGE,
                AnalysisPhase.COMPLETE,
            ),
            events.map { it.phase },
        )
        assertEquals(0, events[0].pagesDone)
        assertEquals(0.0, events[0].percent, 1e-9)
        assertEquals(1, events[1].pagesDone)
        assertEquals(0, events[1].currentPageIndex)
        assertEquals(2, events[1].contentTokens)
        assertEquals(2, events[1].uniqueWords)
        assertEquals(2, events[2].pagesDone)
        assertEquals(1, events[2].currentPageIndex)
        assertEquals(2, events[2].contentTokens)
        assertEquals(2, events[2].uniqueWords)
        assertEquals(3, events[3].pagesDone)
        assertEquals(2, events[3].currentPageIndex)
        assertEquals(3, events[3].contentTokens)
        assertEquals(3, events[3].uniqueWords)
        assertEquals(AnalysisPhase.COMPLETE, events[4].phase)
        assertEquals(3, events[4].pagesDone)
        assertEquals(3, events[4].pagesTotal)
        assertEquals(3, events[4].contentTokens)
        assertEquals(3, events[4].uniqueWords)
        assertEquals(100.0, events[4].percent, 1e-9)
    }

    @Test
    fun analyzeTextsHandlesEmptyListAndChapterMapping() = runBlocking {
        val emptyEvents = ArrayList<AnalysisProgress>()
        val empty = ReaderVocabularyAnalyzer.analyzeTexts(
            texts = emptyList(),
            tokenizer = ScriptedTokenizer(),
            onProgress = { emptyEvents.add(it) },
        )
        assertTrue(empty.empty)
        assertEquals(0, empty.pagesScanned)
        assertEquals(listOf(AnalysisPhase.STARTING, AnalysisPhase.COMPLETE), emptyEvents.map { it.phase })
        assertEquals(100.0, emptyEvents.last().percent, 1e-9)

        val tokenizer = ScriptedTokenizer(
            mapOf(
                "猫 犬。" to listOf(token("猫"), token("犬")),
                "鳥。" to listOf(token("鳥")),
            )
        )
        val report = ReaderVocabularyAnalyzer.analyzeTexts(
            texts = listOf("猫 犬。", "鳥。"),
            tokenizer = tokenizer,
            chapters = listOf(Chapter(0, "A", 0, 0), Chapter(1, "B", 1, 1)),
            bookId = "texts-1",
            title = "Texts",
        )
        assertEquals("texts-1", report.bookId)
        assertEquals("Texts", report.title)
        assertEquals(2, report.pagesScanned)
        assertEquals(listOf("A", "B"), report.chapters.map { it.title })
        assertEquals(2, tokenizer.calls)
    }

    @Test
    fun pageCacheSkipsTokenizationAndInvalidatesChangedPages() = runBlocking {
        val responses = mutableMapOf(
            "猫 犬。" to listOf(token("猫"), token("犬"), token("。", base = "。", kind = TokenKind.PUNCTUATION)),
            "鳥。" to listOf(token("鳥"), token("。", base = "。", kind = TokenKind.PUNCTUATION)),
        )
        val tokenizer = ScriptedTokenizer(responses)
        val cache = VocabularyPageCache(maxPages = 4)
        val texts = listOf("猫 犬。", "鳥。")
        val first = ReaderVocabularyAnalyzer.analyzeTexts(texts, tokenizer, pageCache = cache)
        assertEquals(2, tokenizer.calls)
        assertEquals(2, cache.size())

        val second = ReaderVocabularyAnalyzer.analyzeTexts(texts, tokenizer, pageCache = cache)
        assertEquals(2, tokenizer.calls)
        assertEquals(first, second)
        assertNotNull(cache.get(0, "猫 犬。"))
        assertNull(cache.get(99, "違う。"))

        responses["魚。"] = listOf(token("魚"), token("。", base = "。", kind = TokenKind.PUNCTUATION))
        val changed = listOf("猫 犬。", "魚。")
        val third = ReaderVocabularyAnalyzer.analyzeTexts(changed, tokenizer, pageCache = cache)
        assertEquals(3, tokenizer.calls)
        assertEquals(3, third.contentTokens)
        assertEquals(listOf("猫", "犬", "魚"), third.frequentWords.map { it.word })
        assertTrue(third.frequentWords.none { it.word == "鳥" })
        assertEquals(2, cache.size())

        val tiny = VocabularyPageCache(maxPages = 1)
        val config = ReaderVocabularyConfig(lang = "ja")
        tiny.put(0, "猫。", summarizePage(0, "猫。", listOf(token("猫")), config))
        tiny.put(1, "犬。", summarizePage(1, "犬。", listOf(token("犬")), config))
        assertEquals(1, tiny.size())
        assertNull(tiny.get(0, "猫。"))
        assertNotNull(tiny.get(1, "犬。"))
        tiny.clear()
        assertEquals(0, tiny.size())
    }

    @Test
    fun cancellationBeforeStartAndMidwayThrowsAndStopsTokenizing() = runBlocking {
        val responses = mapOf(
            "猫 犬。" to listOf(token("猫"), token("犬"), token("。", base = "。", kind = TokenKind.PUNCTUATION)),
            "鳥。" to listOf(token("鳥"), token("。", base = "。", kind = TokenKind.PUNCTUATION)),
        )

        val before = ScriptedTokenizer(responses)
        var thrownBefore = false
        try {
            ReaderVocabularyAnalyzer.analyzeTexts(
                texts = listOf("猫 犬。", "鳥。"),
                tokenizer = before,
                isCancelled = { true },
            )
        } catch (e: AnalysisCancelledException) {
            thrownBefore = true
            assertTrue(e is CancellationException)
            assertEquals("Analysis cancelled", e.message)
        }
        assertTrue(thrownBefore)
        assertEquals(0, before.calls)

        var checks = 0
        val middle = ScriptedTokenizer(responses)
        val events = ArrayList<AnalysisProgress>()
        var thrownMiddle = false
        try {
            ReaderVocabularyAnalyzer.analyzeTexts(
                texts = listOf("猫 犬。", "鳥。"),
                tokenizer = middle,
                onProgress = { events.add(it) },
                isCancelled = {
                    checks++
                    checks >= 3
                },
            )
        } catch (e: AnalysisCancelledException) {
            thrownMiddle = true
        }
        assertTrue(thrownMiddle)
        assertEquals(1, middle.calls)
        assertEquals(listOf(AnalysisPhase.STARTING, AnalysisPhase.PAGE), events.map { it.phase })

        var cancelCalls = 0
        val finderTokenizer = ScriptedTokenizer(
            mapOf(
                "猫は犬が好きです。" to listOf(
                    token("猫"), token("は", kind = TokenKind.PARTICLE), token("犬"),
                    token("が", kind = TokenKind.PARTICLE), token("好き"),
                ),
            )
        )
        var finderThrown = false
        try {
            IPlusOneFinder.forText(
                text = "猫は犬が好きです。",
                tokenizer = finderTokenizer,
                statuses = mapOf("猫" to KnowledgeStatus.KNOWN, "好き" to KnowledgeStatus.KNOWN),
                isCancelled = {
                    cancelCalls++
                    cancelCalls >= 2
                },
            )
        } catch (e: AnalysisCancelledException) {
            finderThrown = true
        }
        assertTrue(finderThrown)
        assertEquals(1, finderTokenizer.calls)
    }

    // ---- token adapter seams ----------------------------------------------

    @Test
    fun engineSpansAndFunctionWordsMapToAnalysisTokens() {
        val spans = listOf(
            TokenSpan(surface = "食べた", lookupForm = "食べる", reading = "たべる"),
            TokenSpan(surface = "猫", lookupForm = "猫", reading = "ねこ"),
        )
        val mapped = engineSpansToTokens(spans)
        assertEquals(2, mapped.size)
        assertEquals("食べた", mapped[0].surface)
        assertEquals("食べる", mapped[0].base)
        assertEquals("たべる", mapped[0].reading)
        assertEquals(TokenKind.CONTENT, mapped[0].kind)
        assertEquals("猫", mapped[1].base)
        assertEquals("ねこ", mapped[1].reading)

        assertEquals(TokenKind.PARTICLE, JapaneseFunctionWords.kindOf("は"))
        assertEquals(TokenKind.PARTICLE, JapaneseFunctionWords.kindOf("だけ"))
        assertEquals(TokenKind.AUXILIARY, JapaneseFunctionWords.kindOf("です"))
        assertEquals(TokenKind.AUXILIARY, JapaneseFunctionWords.kindOf("でした"))
        assertEquals(TokenKind.CONTENT, JapaneseFunctionWords.kindOf("食べる"))
        assertEquals(TokenKind.CONTENT, JapaneseFunctionWords.kindOf("東京"))
    }

    @Test
    fun deterministicRepeatedRunsProduceEqualReports() = runBlocking {
        val responses = mapOf(
            "猫 犬。" to listOf(token("猫"), token("犬"), token("。", base = "。", kind = TokenKind.PUNCTUATION)),
            "鳥 犬。" to listOf(token("鳥"), token("犬"), token("。", base = "。", kind = TokenKind.PUNCTUATION)),
        )
        val config = ReaderVocabularyConfig(lang = "ja", priorityWords = setOf("犬"), priorityBoost = 1.0)
        val statuses = mapOf("猫" to KnowledgeStatus.KNOWN)
        val first = ReaderVocabularyAnalyzer.analyzeTexts(
            listOf("猫 犬。", "鳥 犬。"), ScriptedTokenizer(responses), statuses = statuses, config = config,
        )
        val second = ReaderVocabularyAnalyzer.analyzeTexts(
            listOf("猫 犬。", "鳥 犬。"), ScriptedTokenizer(responses), statuses = statuses, config = config,
        )
        assertEquals(first, second)
        assertEquals("N1", first.estimatedJlptLevel)
    }
}
