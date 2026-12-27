package com.huabi.lens.news

import com.huabi.lens.grammar.GrammarPoint
import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.TokenSpan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM analyzer tests: sentence splitting, level estimate, vocabulary,
 * reader token building and the analysis pipeline with a fake engine and a
 * fake grammar matcher. The real GrammarDatabase wiring lives in
 * NewsAnalyzerRobolectricTest.
 */
class NewsTextAnalyzerTest {

    private fun point(id: String, pattern: String, level: String, meaning: String = "meaning of $pattern"): GrammarPoint =
        GrammarPoint(
            id = id,
            pattern = pattern,
            reading = pattern,
            romaji = id,
            level = level,
            meaning = meaning,
            formation = "",
            notes = "",
            examples = emptyList(),
            tags = emptyList(),
        )

    private class FakeEngine(
        private val tokenize: suspend (String) -> List<TokenSpan> = { emptyList() },
        private val hints: suspend (String) -> List<HintTextAnnotation> = { emptyList() },
    ) : NewsTextEngine {
        override suspend fun tokenizeForBoxes(text: String): List<TokenSpan> = tokenize(text)
        override suspend fun annotateForHintText(text: String): List<HintTextAnnotation> = hints(text)
    }

    private fun article(paragraphs: List<String>, language: String = "ja", level: String = "N4") = NewsArticle(
        id = "k70000000000001",
        title = "テスト記事",
        sourceId = NewsSources.NHK_EASY_ID,
        sourceName = NewsSources.NHK_EASY.name,
        url = NewsSources.easyArticleUrl("k70000000000001"),
        publishedAt = 1_800_000_000_000L,
        summary = "要約",
        paragraphs = paragraphs,
        level = level,
        language = language,
    )

    // ------------------------------------------------------------- sentences

    @Test
    fun splitSentencesHandlesJapanesePunctuationQuotesAndLineBreaks() {
        val text = "今日は晴れです。明日は雨でしょう！「本当ですか？」と聞きました。\n次の段落です。"
        assertEquals(
            listOf("今日は晴れです。", "明日は雨でしょう！", "「本当ですか？」と聞きました。", "次の段落です。"),
            NewsTextAnalyzer.splitSentences(text),
        )
        assertEquals(listOf("本当に？！", "すごい。"), NewsTextAnalyzer.splitSentences("本当に？！すごい。"))
        // ASCII periods are not break points, so decimals and abbreviations survive.
        assertEquals(
            listOf("バージョン 2.5 が公開されました。", "Version 3.0 is out."),
            NewsTextAnalyzer.splitSentences("バージョン 2.5 が公開されました。Version 3.0 is out."),
        )
        // Chinese punctuation uses the same terminators.
        assertEquals(listOf("今天天气很好。", "我们去公园吧！"), NewsTextAnalyzer.splitSentences("今天天气很好。我们去公园吧！"))
        assertTrue(NewsTextAnalyzer.splitSentences("   \n  ").isEmpty())
        assertTrue(NewsTextAnalyzer.splitSentences("。。。").isEmpty())
    }

    // --------------------------------------------------------- level estimate

    @Test
    fun levelEstimateSeparatesEasyFromAdvancedText() {
        val easy = "今日は学校で日本語を勉強しました。先生はとても親切でした。みんなで楽しく話しました。"
        val easyEstimate = NewsTextAnalyzer.estimateLevel(easy, grammarLevels = listOf("N5", "N4"))
        assertTrue(easyEstimate.level, easyEstimate.level == "N5" || easyEstimate.level == "N4")
        assertTrue(easyEstimate.isEstimate)
        assertEquals(easyEstimate.level, easyEstimate.label)
        assertTrue(easyEstimate.confidence in 0.5f..0.9f)
        assertTrue(easyEstimate.reasons.any { it.startsWith("score=") })

        val hard = "政府は新たな経済対策の実施を検討していると発表しましたが、専門家の間では、" +
            "物価の動向や企業の投資行動を踏まえた上で、地方自治体との連携を強化しながら、" +
            "給付の対象となる世帯の把握を急ぐ必要があるとの懸念も出ており、今後の見通しについては不透明な状況が続いています。"
        val hardEstimate = NewsTextAnalyzer.estimateLevel(hard, grammarLevels = listOf("N2", "N1"))
        assertTrue(hardEstimate.level, hardEstimate.level == "N2" || hardEstimate.level == "N1")

        val ranks = listOf("N5", "N4", "N3", "N2", "N1")
        assertTrue(
            "advanced text should rank above easy text (${hardEstimate.level} vs ${easyEstimate.level})",
            ranks.indexOf(hardEstimate.level) > ranks.indexOf(easyEstimate.level),
        )
    }

    @Test
    fun levelEstimateReactsToGrammarLevelsAndEmptyInput() {
        val text = "新しい電車が駅に着きました。多くの人が利用しています。"
        val withEasyGrammar = NewsTextAnalyzer.estimateLevel(text, grammarLevels = listOf("N5", "N4"))
        val withHardGrammar = NewsTextAnalyzer.estimateLevel(text, grammarLevels = listOf("N1", "N2"))
        val easyScore = withEasyGrammar.reasons.first { it.startsWith("score=") }.removePrefix("score=").toFloat()
        val hardScore = withHardGrammar.reasons.first { it.startsWith("score=") }.removePrefix("score=").toFloat()
        assertTrue(hardScore > easyScore)
        assertTrue(hardScore - easyScore >= 2.9f)

        val fromSource = NewsTextAnalyzer.estimateLevel("   ", sourceLevel = "N4")
        assertFalse(fromSource.isEstimate)
        assertEquals("N4", fromSource.level)
        assertEquals(listOf("source_level"), fromSource.reasons)

        val empty = NewsTextAnalyzer.estimateLevel("", sourceLevel = null)
        assertFalse(empty.isEstimate)
        assertEquals("N3", empty.level)
        assertEquals(0f, empty.confidence, 0.0001f)
    }

    @Test
    fun levelEstimateCountsArticleLengthSoLongArticlesRankHarderThanShortBriefs() {
        // The same sentence repeated: sentence style, kanji density, vocabulary
        // and grammar mix are identical, so only the article length differs.
        val sentence = "会議は駅の前の会場でありましたので、資料を配りました。"
        val shortText = sentence.repeat(2)
        val mediumText = sentence.repeat(10)
        val longText = sentence.repeat(24)
        val veryLongText = sentence.repeat(45)

        val short = NewsTextAnalyzer.estimateLevel(shortText)
        val medium = NewsTextAnalyzer.estimateLevel(mediumText)
        val long = NewsTextAnalyzer.estimateLevel(longText)
        val veryLong = NewsTextAnalyzer.estimateLevel(veryLongText)

        fun score(e: LevelEstimate) = e.reasons.first { it.startsWith("score=") }.removePrefix("score=").toFloat()
        fun length(e: LevelEstimate) = e.reasons.first { it.startsWith("length=") }.removePrefix("length=").toFloat()

        assertTrue(short.isEstimate)
        assertTrue(veryLong.isEstimate)
        assertTrue(score(medium) > score(short))
        assertTrue(score(long) > score(medium))
        assertTrue(score(veryLong) > score(long))
        assertTrue(length(short) < 0f)
        assertTrue(length(veryLong) > length(short))
        assertTrue(short.reasons.any { it == "chars=${shortText.length}" })
        assertTrue(short.reasons.any { it == "sentences=2" })
        assertTrue(veryLong.reasons.any { it == "chars=${veryLongText.length}" })
        assertTrue(veryLong.reasons.any { it == "sentences=45" })
        val ranks = listOf("N5", "N4", "N3", "N2", "N1")
        assertTrue(
            "long article should rank harder than the short brief (${veryLong.level} vs ${short.level})",
            ranks.indexOf(veryLong.level) > ranks.indexOf(short.level),
        )
    }


    @Test
    fun gradedEasySourceIsClampedToItsEditorialBandEvenWhenLong() {
        // A long NHK Easy story with denser kanji would otherwise score N3/N2
        // from the length heuristic, while the feed card still says N4.
        val longEasy = "政府は新しい制度を発表しました。関係者は調整を続けています。".repeat(40)
        val clamped = NewsTextAnalyzer.estimateLevel(
            longEasy,
            grammarLevels = listOf("N5", "N4"),
            sourceLevel = "N4",
            clampToSource = true,
        )
        assertEquals("N4", clamped.level)
        assertTrue("reasons keep the heuristic score", clamped.reasons.any { it.startsWith("score=") })
        assertTrue("clamp is explained", clamped.reasons.any { it == "source_ceiling=N4" })

        // The same heuristic may rise for an unclamped feed (NHK News N3).
        val unclamped = NewsTextAnalyzer.estimateLevel(
            longEasy,
            grammarLevels = listOf("N2", "N1"),
            sourceLevel = "N3",
            clampToSource = false,
        )
        assertTrue(
            "ungraded feed can still estimate above its source level (${unclamped.level})",
            unclamped.level == "N2" || unclamped.level == "N1",
        )

        // The article analysis path passes the graded flag for NHK Easy.
        val article = article(listOf(longEasy)).copy(level = "N4")
        runBlocking {
            val analysis = NewsTextAnalyzer.analyze(article, engine = null, grammarMatcher = null)
            assertEquals("N4", analysis.level.level)
        }
    }

    @Test
    fun readingMinutesScaleWithLength() {
        assertEquals(0, NewsTextAnalyzer.estimateReadingMinutes(""))
        assertEquals(1, NewsTextAnalyzer.estimateReadingMinutes("短いテキスト。"))
        assertEquals(1, NewsTextAnalyzer.estimateReadingMinutes("あ".repeat(350)))
        assertEquals(2, NewsTextAnalyzer.estimateReadingMinutes("あ".repeat(351)))
        assertEquals(3, NewsTextAnalyzer.estimateReadingMinutes("あ".repeat(800)))
    }

    // ------------------------------------------------------------- vocabulary

    @Test
    fun vocabularyFromTokensFiltersFunctionWordsAndCountsLemmas() {
        val tokens = listOf(
            TokenSpan("新しい", "新しい", "あたらしい"),
            TokenSpan("電車", "電車", "でんしゃ"),
            TokenSpan("が", "が", "が"),
            TokenSpan("新しい", "新しい", "あたらしい"),
            TokenSpan("来ました", "来る", "きました"),
            TokenSpan("。", "。"),
            TokenSpan("コンピューター", "コンピューター", "コンピューター"),
            TokenSpan("する", "する", "する"),
            TokenSpan("彼", "彼", "かれ"),
            TokenSpan("123", "123", null),
        )
        val vocab = NewsTextAnalyzer.vocabularyFromTokens(tokens)
        assertEquals(listOf("新しい", "電車", "来る", "コンピューター", "彼"), vocab.map { it.lemma })
        assertEquals(2, vocab[0].count)
        assertEquals("あたらしい", vocab[0].reading)
        assertTrue(vocab[0].hasKanji)
        assertEquals("電車", vocab[1].surface)
        assertEquals("来ました", vocab[2].surface)
        // An inflected surface never lends its conjugated reading to the lemma.
        assertEquals("", vocab[2].reading)
        assertFalse(vocab[3].hasKanji)
        assertTrue(vocab.none { it.lemma == "が" || it.lemma == "する" || it.lemma == "。" || it.lemma == "123" })
    }

    @Test
    fun regexVocabularyFallbackFindsKanjiAndKatakanaRuns() {
        val text = "電車が走りました。電車は新幹線より遅いです。コンピューターとコンピューター。"
        val vocab = NewsTextAnalyzer.extractVocabulary(text)
        val byWord = vocab.associateBy { it.lemma }
        assertEquals(2, byWord["電車"]!!.count)
        assertEquals(1, byWord["新幹線"]!!.count)
        assertEquals(2, byWord["コンピューター"]!!.count)
        assertTrue(byWord["電車"]!!.hasKanji)
        assertFalse(byWord["コンピューター"]!!.hasKanji)
        // Single-kanji runs (走, 遅) and okurigana-split words are below the fallback's 2+ run threshold.
        assertTrue(vocab.none { it.lemma == "走" || it.lemma == "遅" || it.lemma == "新しい" })
        // Highest count first, then first appearance.
        assertEquals(listOf("電車", "コンピューター", "新幹線"), vocab.map { it.lemma })
        assertTrue(NewsTextAnalyzer.extractVocabulary("").isEmpty())
    }

    // --------------------------------------------------------------- analysis

    @Test
    fun analyzeBuildsParagraphsSentencesGrammarHintsAndVocabulary() = runBlocking {
        val paragraphs = listOf("新しい電車が来ました。", "今日は晴れです。明日は雨でしょう。")
        val tokens = listOf(
            TokenSpan("新しい", "新しい", "あたらしい"), TokenSpan("電車", "電車", "でんしゃ"),
            TokenSpan("が", "が", "が"), TokenSpan("来ました", "来る", "きました"), TokenSpan("。", "。"),
            TokenSpan("今日", "今日", "きょう"), TokenSpan("は", "は", "は"), TokenSpan("晴れ", "晴れ", "はれ"),
            TokenSpan("です", "です", "です"), TokenSpan("。", "。"), TokenSpan("明日", "明日", "あした"),
            TokenSpan("は", "は", "は"), TokenSpan("雨", "雨", "あめ"), TokenSpan("でしょう", "でしょう", "でしょう"),
            TokenSpan("。", "。"),
        )
        val hintsSeen = ArrayList<String>()
        val fakeEngine = FakeEngine(
            tokenize = { tokens },
            hints = { text ->
                hintsSeen.add(text)
                if (text.contains("電車")) listOf(HintTextAnnotation(0, 2, "あたら")) else emptyList()
            },
        )
        val maxSeen = ArrayList<Int>()
        val matcher: (String, Int) -> List<GrammarPoint> = { text, max ->
            maxSeen.add(max)
            when {
                text.contains("来ました") -> listOf(point("ta", "〜ました", "N5"), point("ga", "〜が", "N5"))
                text.contains("でしょう") -> listOf(point("deshou", "〜でしょう", "N4"))
                text.contains("です") -> listOf(point("desu", "〜です", "N5"))
                else -> emptyList()
            }
        }
        val analysis = NewsTextAnalyzer.analyze(article(paragraphs), fakeEngine, matcher, sourceLevel = "N4")

        assertEquals(2, analysis.paragraphs.size)
        assertEquals(3, analysis.sentences.size)
        assertEquals(listOf(0, 1, 2), analysis.sentences.map { it.index })
        assertEquals(listOf("新しい電車が来ました。", "今日は晴れです。", "明日は雨でしょう。"), analysis.sentences.map { it.text })
        assertEquals(0, analysis.sentences[0].paragraphIndex)
        assertEquals(1, analysis.sentences[2].paragraphIndex)
        assertEquals(1, analysis.sentences[2].sentenceIndexInParagraph)

        // Grammar points are attached per sentence/paragraph and deduplicated across the article.
        assertEquals(listOf("ta", "ga"), analysis.paragraphs[0].grammarPoints.map { it.id })
        assertEquals(setOf("desu", "deshou"), analysis.paragraphs[1].grammarPoints.map { it.id }.toSet())
        assertEquals(setOf("ta", "ga", "desu", "deshou"), analysis.grammarPoints.map { it.id }.toSet())
        assertTrue(maxSeen.all { it == 4 })
        assertEquals(3, maxSeen.size)

        // Hints are recorded per sentence index.
        assertEquals(1, analysis.hints.size)
        assertNotNull(analysis.hints[0])
        assertEquals("あたら", analysis.hints[0]!![0].hintText)
        assertEquals(3, hintsSeen.size)

        // Vocabulary comes from the engine tokens (lemma based, particles dropped).
        val vocabByLemma = analysis.vocabulary.associateBy { it.lemma }
        assertTrue(vocabByLemma.containsKey("新しい"))
        assertTrue(vocabByLemma.containsKey("来る"))
        assertTrue(vocabByLemma.containsKey("電車"))
        assertTrue(vocabByLemma.containsKey("晴れ"))
        assertTrue(vocabByLemma.containsKey("明日"))
        assertFalse("auxiliary でしょう is filtered", vocabByLemma.containsKey("でしょう"))
        assertFalse(vocabByLemma.containsKey("が"))
        assertFalse(vocabByLemma.containsKey("は"))
        assertFalse(vocabByLemma.containsKey("です"))
        assertEquals("来ました", vocabByLemma["来る"]!!.surface)

        assertEquals(12, analysis.wordCount)
        assertTrue(analysis.charCount > 20)
        assertEquals(1, analysis.readingMinutes)
        assertTrue(analysis.level.isEstimate)
        assertTrue(analysis.level.reasons.any { it.startsWith("grammar=") })
    }

    @Test
    fun analyzeWithoutEngineUsesFallbacksAndSurvivesEngineFailure() = runBlocking {
        val paragraphs = listOf("新しい電車が来ました。", "明日は雨でしょう。")
        val matcher: (String, Int) -> List<GrammarPoint> = { text, _ ->
            if (text.contains("でしょう")) listOf(point("deshou", "〜でしょう", "N4")) else emptyList()
        }
        val plain = NewsTextAnalyzer.analyze(article(paragraphs), engine = null, grammarMatcher = matcher)
        assertEquals(2, plain.sentences.size)
        assertEquals(listOf("電車", "明日"), plain.vocabulary.map { it.lemma })
        assertTrue(plain.hints.isEmpty())
        assertEquals(1, plain.grammarPoints.size)
        assertTrue(plain.wordCount > 0)

        // No grammar matcher at all: sentences and vocabulary still work, no grammar points.
        val noGrammar = NewsTextAnalyzer.analyze(article(paragraphs), engine = null, grammarMatcher = null)
        assertTrue(noGrammar.grammarPoints.isEmpty())
        assertEquals(2, noGrammar.sentences.size)

        // A broken engine never breaks reading: tokenizer and hints fall back.
        val broken = object : NewsTextEngine {
            override suspend fun tokenizeForBoxes(text: String): List<TokenSpan> = throw IllegalStateException("no pack")
            override suspend fun annotateForHintText(text: String): List<HintTextAnnotation> = throw IllegalStateException("no pack")
        }
        val result = NewsTextAnalyzer.analyze(article(paragraphs), broken, matcher)
        assertEquals(2, result.sentences.size)
        assertTrue(result.vocabulary.isNotEmpty())
        assertTrue(result.hints.isEmpty())
        assertTrue(result.grammarPoints.isNotEmpty())
    }

    @Test
    fun analyzeUsesArticleParagraphsOrSummaryFallback() = runBlocking {
        val fromParagraphs = NewsTextAnalyzer.analyze(article(listOf("一つ目です。", "二つ目です。")), null, null)
        assertEquals(2, fromParagraphs.paragraphs.size)

        val summaryOnly = NewsArticle(
            id = "s1", title = "見出し", sourceId = "nhk_easy", sourceName = "NHK", url = "https://example.test/s1",
            summary = "要約だけの記事です。", paragraphs = emptyList(), level = "N3",
        )
        val fromSummary = NewsTextAnalyzer.analyze(summaryOnly, null, null)
        assertEquals(1, fromSummary.paragraphs.size)
        assertEquals("要約だけの記事です。", fromSummary.sentences[0].text)
        assertEquals("N3", NewsTextAnalyzer.estimateLevel("", sourceLevel = "N3").level)
    }

    // ---------------------------------------------------------- reader tokens

    @Test
    fun buildReaderDocumentProducesFuriganaTokensAndFallsBackWithoutEngine() = runBlocking {
        val sentence = "新しい電車が来ました。"
        val fakeEngine = FakeEngine(
            tokenize = { text ->
                if (text == sentence) {
                    listOf(
                        TokenSpan("新しい", "新しい", "あたらしい"),
                        TokenSpan("電車", "電車", "でんしゃ"),
                        TokenSpan("が", "が", "が"),
                        TokenSpan("来ました", "来る", "きました"),
                        TokenSpan("。", "。"),
                    )
                } else {
                    emptyList()
                }
            },
        )
        val doc = NewsTextAnalyzer.buildReaderDocument(article(listOf(sentence)), fakeEngine, null)
        assertEquals(1, doc.totalSentences)
        assertEquals(1, doc.paragraphs.size)
        val tokens = doc.sentences[0].tokens
        assertEquals(listOf("新しい", "電車", "が", "来ました", "。"), tokens.map { it.surface })
        assertEquals(listOf("あたらしい", "でんしゃ", "", "きました", ""), tokens.map { it.reading })
        assertEquals("来る", tokens[3].lookupForm)
        assertFalse(tokens[4].isWord)
        assertTrue(tokens[0].isWord)
        assertEquals(sentence, tokens.joinToString("") { it.surface })

        // Without an engine each sentence is one plain token; the surface text is intact.
        val plain = NewsTextAnalyzer.buildReaderDocument(article(listOf(sentence, "明日は雨でしょう。")), null, null)
        assertEquals(2, plain.totalSentences)
        assertEquals(1, plain.sentences[0].tokens.size)
        assertEquals(sentence, plain.sentences[0].tokens[0].surface)
        assertEquals("", plain.sentences[0].tokens[0].reading)
        assertEquals(2, plain.paragraphs.size)
        assertEquals(1, plain.paragraphs[0].sentences.size)
    }

    @Test
    fun readerUsesPinyinHintsWhenTokenizerHasNoReadings() = runBlocking {
        val sentence = "今天天气很好。"
        val fakeEngine = FakeEngine(
            tokenize = {
                listOf(TokenSpan("今天", "今天"), TokenSpan("天气", "天气"), TokenSpan("很好", "很好"), TokenSpan("。", "。"))
            },
            hints = { text ->
                if (text == sentence) {
                    listOf(
                        HintTextAnnotation(0, 1, "jīn"), HintTextAnnotation(1, 2, "tiān"),
                        HintTextAnnotation(2, 3, "tiān"), HintTextAnnotation(3, 4, "qì"),
                        HintTextAnnotation(4, 5, "hěn"), HintTextAnnotation(5, 6, "hǎo"),
                    )
                } else {
                    emptyList()
                }
            },
        )
        val doc = NewsTextAnalyzer.buildReaderDocument(article(listOf(sentence), language = "zh", level = "N4"), fakeEngine, null)
        val tokens = doc.sentences[0].tokens
        assertEquals(sentence, tokens.joinToString("") { it.surface })
        assertEquals(listOf("jīn", "tiān", "tiān", "qì", "hěn", "hǎo", ""), tokens.map { it.reading })
        assertEquals("jīn", doc.analysis.hints[0]!![0].hintText)

        val rebuilt = NewsTextAnalyzer.tokensFromHints(
            "コーヒーを飲む",
            listOf(HintTextAnnotation(0, 4, "こーひー"), HintTextAnnotation(5, 6, "の")),
        )
        assertEquals("コーヒーを飲む", rebuilt.joinToString("") { it.surface })
        assertEquals(listOf("コーヒー", "を", "飲", "む"), rebuilt.map { it.surface })
        assertEquals(listOf("", "", "の", ""), rebuilt.map { it.reading })
    }

    @Test
    fun visibleReadingHidesRedundantAndKanaReadings() {
        assertEquals("あたらしい", NewsTextAnalyzer.visibleReading("新しい", "あたらしい"))
        assertEquals("きょう", NewsTextAnalyzer.visibleReading("今日", "きょう"))
        assertEquals("", NewsTextAnalyzer.visibleReading("コーヒー", "こーひー"))
        assertEquals("", NewsTextAnalyzer.visibleReading("コーヒー", "コーヒー"))
        assertEquals("", NewsTextAnalyzer.visibleReading("が", "が"))
        assertEquals("", NewsTextAnalyzer.visibleReading("する", "する"))
        assertEquals("", NewsTextAnalyzer.visibleReading("新しい", ""))
        assertEquals("", NewsTextAnalyzer.visibleReading("新しい", null))
        assertEquals("jīn", NewsTextAnalyzer.visibleReading("今", "jīn"))
    }

    @Test
    fun chineseLevelEstimateUsesHskBandsNeverJlptBands() {
        val easy = NewsTextAnalyzer.estimateLevel(
            "今天天气很好。我们一起去公园。",
            language = "zh",
        )
        assertTrue("Chinese estimate must use HSK: ${easy.level}", easy.level.startsWith("HSK "))
        assertFalse(easy.level.startsWith("N"))
        assertTrue(easy.reasons.any { it == "chinese=true" })

        val newsText = "政府今天发布经济政策，企业和社会各界表示支持。".repeat(30)
        val hard = NewsTextAnalyzer.estimateLevel(newsText, language = "zh-Hant")
        assertTrue("Traditional Chinese estimate must use HSK: ${hard.level}", hard.level.startsWith("HSK "))
        val hskRanks = listOf("HSK 1", "HSK 2", "HSK 3", "HSK 4", "HSK 5", "HSK 6")
        assertTrue(
            "long formal news should rank above an easy text (${hard.level} vs ${easy.level})",
            hskRanks.indexOf(hard.level) > hskRanks.indexOf(easy.level),
        )

        // An explicit HSK source level is preserved; a legacy N-band is ignored.
        val fromSource = NewsTextAnalyzer.estimateLevel("   ", sourceLevel = "HSK 5", language = "zh")
        assertEquals("HSK 5", fromSource.level)
        assertFalse(fromSource.isEstimate)
        val legacy = NewsTextAnalyzer.estimateLevel("   ", sourceLevel = "N3", language = "zh")
        assertEquals("HSK 4", legacy.level)

        // Clamp follows the HSK scale when requested.
        val clamped = NewsTextAnalyzer.estimateLevel(
            newsText,
            sourceLevel = "HSK 3",
            clampToSource = true,
            language = "zh",
        )
        assertEquals("HSK 3", clamped.level)
        assertEquals("HSK 4", NewsTextAnalyzer.defaultLevelFor("zh"))
        assertEquals("HSK 4", NewsTextAnalyzer.defaultLevelFor("zh-Hant"))
        assertEquals("N3", NewsTextAnalyzer.defaultLevelFor("ja"))
        assertEquals("B1", NewsTextAnalyzer.defaultLevelFor("ko"))
    }
}
