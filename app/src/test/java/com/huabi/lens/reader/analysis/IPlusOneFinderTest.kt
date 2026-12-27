package com.huabi.lens.reader.analysis

import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.LookupEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IPlusOneFinderTest {

    private val knownBase = mapOf(
        "猫" to KnowledgeStatus.KNOWN,
        "好き" to KnowledgeStatus.KNOWN,
        "魚" to KnowledgeStatus.KNOWN,
        "鳥" to KnowledgeStatus.KNOWN,
        "我" to KnowledgeStatus.KNOWN,
        "喜歡" to KnowledgeStatus.KNOWN,
        "貓" to KnowledgeStatus.KNOWN,
        "和" to KnowledgeStatus.KNOWN,
    )

    private fun sentenceTokensUnknownDog(): List<AnalysisToken> = listOf(
        token("猫"),
        token("は", kind = TokenKind.PARTICLE),
        token("犬"),
        token("が", kind = TokenKind.PARTICLE),
        token("好き"),
        token("です", kind = TokenKind.AUXILIARY),
        token("。", kind = TokenKind.PUNCTUATION),
    )

    private fun sentenceTokensUnknownFish(): List<AnalysisToken> = listOf(
        token("猫"),
        token("は", kind = TokenKind.PARTICLE),
        token("魚"),
        token("が", kind = TokenKind.PARTICLE),
        token("好き"),
        token("です", kind = TokenKind.AUXILIARY),
        token("。", kind = TokenKind.PUNCTUATION),
    )

    private fun sentenceTokensUnknownDogAndBird(): List<AnalysisToken> = listOf(
        token("猫"),
        token("は", kind = TokenKind.PARTICLE),
        token("犬"),
        token("と", kind = TokenKind.PARTICLE),
        token("鳥"),
        token("が", kind = TokenKind.PARTICLE),
        token("好き"),
        token("です", kind = TokenKind.AUXILIARY),
        token("。", kind = TokenKind.PUNCTUATION),
    )

    private fun focusedTokens(vararg content: String): List<AnalysisToken> =
        content.map { word ->
            when (word) {
                "は", "が", "を", "と", "に", "で" -> token(word, kind = TokenKind.PARTICLE)
                "です", "だ", "ます" -> token(word, kind = TokenKind.AUXILIARY)
                "。", "！", "？", "「", "」" -> token(word, base = word, kind = TokenKind.PUNCTUATION)
                else -> token(word)
            }
        }

    // ---- exact unknown target ----------------------------------------------

    @Test
    fun exactlyOneUnknownWordIsIPlusOne() {
        val candidate = IPlusOneFinder.evaluateSentence(
            sentence = "猫は犬が好きです。",
            tokens = sentenceTokensUnknownDog(),
            statuses = mapOf("猫" to KnowledgeStatus.KNOWN, "好き" to KnowledgeStatus.KNOWN),
            sourceId = "src-1",
            page = 2,
        )
        assertNotNull(candidate)
        candidate!!
        assertEquals("猫は犬が好きです。", candidate.sentence)
        assertEquals("src-1", candidate.sourceId)
        assertEquals(2, candidate.page)
        assertEquals(listOf("犬"), candidate.unknownWords)
        assertEquals(1, candidate.unknownCount)
        assertEquals(2, candidate.knownWordsCount)
        assertEquals(2, candidate.knownUniqueWords)
        assertEquals(3, candidate.contentWordsCount)
        assertEquals(81.0, candidate.score, 1e-9)
        assertNull(candidate.translation)
        assertTrue(candidate.isExactIPlusOne)
    }

    @Test
    fun zeroUnknownWordsFailsForDefaultAndPassesForTargetZero() {
        val tokens = sentenceTokensUnknownFish()
        val stated = mapOf("猫" to KnowledgeStatus.KNOWN, "好き" to KnowledgeStatus.KNOWN, "魚" to KnowledgeStatus.KNOWN)
        assertNull(IPlusOneFinder.evaluateSentence("猫は魚が好きです。", tokens, stated))

        val zero = IPlusOneFinder.evaluateSentence(
            sentence = "猫は魚が好きです。",
            tokens = tokens,
            statuses = stated,
            config = IPlusOneConfig(targetUnknown = 0),
        )
        assertNotNull(zero)
        zero!!
        assertTrue(zero.unknownWords.isEmpty())
        assertEquals(0, zero.unknownCount)
        assertFalse(zero.isExactIPlusOne)
        assertEquals(3, zero.knownWordsCount)
        assertEquals(3, zero.knownUniqueWords)
        assertEquals(3, zero.contentWordsCount)
        assertEquals(83.0, zero.score, 1e-9)

        val oneMoreUnknown = listOf(
            token("猫"), token("は", kind = TokenKind.PARTICLE), token("魚"),
            token("が", kind = TokenKind.PARTICLE), token("好き"),
            token("と", kind = TokenKind.PARTICLE), token("犬"),
            token("。", kind = TokenKind.PUNCTUATION),
        )
        assertNull(
            IPlusOneFinder.evaluateSentence(
                "猫は魚が好きと犬。", oneMoreUnknown, stated, config = IPlusOneConfig(targetUnknown = 0),
            )
        )
    }

    @Test
    fun twoUnknownWordsMatchOnlyTargetTwo() {
        val tokens = sentenceTokensUnknownDogAndBird()
        val statuses = mapOf("猫" to KnowledgeStatus.KNOWN, "好き" to KnowledgeStatus.KNOWN)
        assertNull(IPlusOneFinder.evaluateSentence("猫は犬と鳥が好きです。", tokens, statuses))
        assertNull(
            IPlusOneFinder.evaluateSentence(
                "猫は犬と鳥が好きです。", tokens, statuses, config = IPlusOneConfig(targetUnknown = 0),
            )
        )
        val two = IPlusOneFinder.evaluateSentence(
            "猫は犬と鳥が好きです。",
            tokens,
            statuses,
            config = IPlusOneConfig(targetUnknown = 2),
        )
        assertNotNull(two)
        two!!
        assertEquals(listOf("犬", "鳥"), two.unknownWords)
        assertEquals(2, two.unknownCount)
        assertEquals(2, two.knownWordsCount)
        assertEquals(4, two.contentWordsCount)
        assertFalse(two.isExactIPlusOne)
        assertEquals(81.0, two.score, 1e-9)
    }

    // ---- thresholds and empty knowledge -----------------------------------

    @Test
    fun minimumContentAndKnownThresholdsApply() {
        val shortTokens = listOf(
            token("猫"), token("が", kind = TokenKind.PARTICLE), token("好き"),
            token("です", kind = TokenKind.AUXILIARY), token("。", kind = TokenKind.PUNCTUATION),
        )
        val statuses = mapOf("猫" to KnowledgeStatus.KNOWN, "好き" to KnowledgeStatus.KNOWN)
        assertNull(
            IPlusOneFinder.evaluateSentence(
                "猫が好きです。", shortTokens, statuses, config = IPlusOneConfig(targetUnknown = 0),
            )
        )
        val lowered = IPlusOneFinder.evaluateSentence(
            "猫が好きです。",
            shortTokens,
            statuses,
            config = IPlusOneConfig(targetUnknown = 0, minContentWords = 2),
        )
        assertNotNull(lowered)
        assertEquals(2, lowered!!.contentWordsCount)

        val repeated = listOf(token("猫"), token("猫"), token("猫"))
        assertNull(
            IPlusOneFinder.evaluateSentence(
                "猫猫猫。", repeated, emptyMap(),
            )
        )
        assertNull(
            IPlusOneFinder.evaluateSentence(
                "猫猫猫。", repeated, emptyMap(), config = IPlusOneConfig(minContentWords = 2),
            )
        )
        val noAnchor = IPlusOneFinder.evaluateSentence(
            "猫猫猫。",
            repeated,
            emptyMap(),
            config = IPlusOneConfig(minContentWords = 2, minKnownWords = 0),
        )
        assertNotNull(noAnchor)
        noAnchor!!
        assertEquals(listOf("猫"), noAnchor.unknownWords)
        assertEquals(3, noAnchor.contentWordsCount)
        assertEquals(0, noAnchor.knownWordsCount)
        assertEquals(0, noAnchor.knownUniqueWords)

        val emptyKnowledge = IPlusOneFinder.evaluateSentence(
            "猫は犬が好きです。",
            sentenceTokensUnknownDog(),
            emptyMap(),
        )
        assertNull(emptyKnowledge)
    }

    @Test
    fun learningReviewingAndIgnoredStatusesFollowRules() {
        val tokens = focusedTokens("猫", "は", "犬", "と", "鳥", "と", "魚", "です", "。")
        val base = mapOf(
            "猫" to KnowledgeStatus.KNOWN,
            "鳥" to KnowledgeStatus.KNOWN,
            "魚" to KnowledgeStatus.KNOWN,
        )

        val learning = IPlusOneFinder.evaluateSentence(
            "猫は犬と鳥と魚です。", tokens, base + ("犬" to KnowledgeStatus.LEARNING),
        )
        assertNotNull(learning)
        assertEquals(listOf("犬"), learning!!.unknownWords)
        assertEquals(3, learning.knownWordsCount)
        assertEquals(4, learning.contentWordsCount)

        val reviewing = IPlusOneFinder.evaluateSentence(
            "猫は犬と鳥と魚です。", tokens, base + ("犬" to KnowledgeStatus.REVIEWING),
        )
        assertNotNull(reviewing)
        assertEquals(listOf("犬"), reviewing!!.unknownWords)

        val ignoredStatuses = base + ("犬" to KnowledgeStatus.IGNORED)
        val ignoredAsKnown = IPlusOneFinder.evaluateSentence("猫は犬と鳥と魚です。", tokens, ignoredStatuses)
        assertNull(ignoredAsKnown)
        val zero = IPlusOneFinder.evaluateSentence(
            "猫は犬と鳥と魚です。",
            tokens,
            ignoredStatuses,
            config = IPlusOneConfig(targetUnknown = 0),
        )
        assertNotNull(zero)
        assertTrue(zero!!.unknownWords.isEmpty())

        val ignoredAsUnknown = IPlusOneFinder.evaluateSentence(
            "猫は犬と鳥と魚です。",
            tokens,
            ignoredStatuses,
            config = IPlusOneConfig(targetUnknown = 1, includeIgnoredAsKnown = false),
        )
        assertNotNull(ignoredAsUnknown)
        assertEquals(listOf("犬"), ignoredAsUnknown!!.unknownWords)

        assertNotNull(
            IPlusOneFinder.evaluateSentence(
                "猫は犬と鳥と魚です。", tokens, emptyMap(), externalStatuses = base + ("犬" to KnowledgeStatus.KNOWN),
                config = IPlusOneConfig(targetUnknown = 0),
            )
        )
    }

    // ---- length, punctuation, quotes, importance, languages ----------------

    @Test
    fun lengthBoundsAndShortOrEmptyInputsAreRejected() {
        val tokens = focusedTokens("猫", "は", "犬", "が", "好き", "。")
        val statuses = mapOf("猫" to KnowledgeStatus.KNOWN, "好き" to KnowledgeStatus.KNOWN)
        assertNotNull(IPlusOneFinder.evaluateSentence("猫は犬が好きです。", sentenceTokensUnknownDog(), statuses))
        assertNull(
            IPlusOneFinder.evaluateSentence(
                "猫は犬が好きです。", sentenceTokensUnknownDog(), statuses, config = IPlusOneConfig(maxChars = 8),
            )
        )
        assertNotNull(
            IPlusOneFinder.evaluateSentence(
                "猫は犬が好きです。", sentenceTokensUnknownDog(), statuses, config = IPlusOneConfig(maxChars = 9),
            )
        )
        assertNull(
            IPlusOneFinder.evaluateSentence(
                "猫は犬が好き", sentenceTokensUnknownDog().dropLast(1), statuses, config = IPlusOneConfig(minChars = 7),
            )
        )
        assertNotNull(
            IPlusOneFinder.evaluateSentence(
                "猫は犬が好き", sentenceTokensUnknownDog().dropLast(1), statuses, config = IPlusOneConfig(minChars = 6),
            )
        )
        assertNull(
            IPlusOneFinder.evaluateSentence(
                "", sentenceTokensUnknownDog().dropLast(1), statuses,
            )
        )
        assertNull(IPlusOneFinder.evaluateSentence("   ", sentenceTokensUnknownDog(), statuses))
        assertNull(IPlusOneFinder.evaluateSentence("猫は犬が好きです。", emptyList(), statuses))
        assertNull(
            IPlusOneFinder.evaluateSentence(
                "猫は犬が好きです。", listOf(token("。", base = "。", kind = TokenKind.PUNCTUATION)), statuses,
            )
        )
        assertNotNull(IPlusOneFinder.evaluateSentence("猫は犬が好き", tokens.dropLast(1), statuses))
    }

    @Test
    fun sentencePunctuationAndBalancedDelimitersChangeScore() {
        val statuses = mapOf("猫" to KnowledgeStatus.KNOWN, "好き" to KnowledgeStatus.KNOWN)
        val noStop = sentenceTokensUnknownDog().dropLast(1)
        val noStopCandidate = IPlusOneFinder.evaluateSentence("猫は犬が好き", noStop, statuses)!!
        val stopCandidate = IPlusOneFinder.evaluateSentence("猫は犬が好き。", sentenceTokensUnknownDog(), statuses)!!
        assertEquals(64.0, noStopCandidate.score, 1e-9)
        assertEquals(74.0, stopCandidate.score, 1e-9)
        assertEquals(10.0, stopCandidate.score - noStopCandidate.score, 1e-9)

        val content = focusedTokens("猫", "は", "犬", "が", "好き", "です")
        val balanced = IPlusOneFinder.evaluateSentence("「猫は犬が好きです。」", content, statuses)!!
        val unbalanced = IPlusOneFinder.evaluateSentence("「猫は犬が好きです。", content, statuses)!!
        assertEquals(81.0, balanced.score, 1e-9)
        assertEquals(75.0, unbalanced.score, 1e-9)
        assertEquals(6.0, balanced.score - unbalanced.score, 1e-9)
        assertTrue(endsWithSentenceTerminator("「猫は犬が好きです。」"))
        assertFalse(endsWithSentenceTerminator("猫は犬が好き"))
        assertTrue(endsWithSentenceTerminator("Hello."))
        assertFalse(endsWithSentenceTerminator("3.14"))
        assertTrue(delimitersBalanced("「猫」と（犬）"))
        assertFalse(delimitersBalanced("「猫と犬"))
        assertTrue(delimitersBalanced("\"quoted\" text"))
        assertFalse(delimitersBalanced("\"quoted text"))
        assertFalse(delimitersBalanced(")("))
    }

    @Test
    fun whitespaceIsNormalizedAndImportanceBoostsScore() {
        val statuses = mapOf("猫" to KnowledgeStatus.KNOWN, "好き" to KnowledgeStatus.KNOWN)
        val deferential = IPlusOneFinder.evaluateSentence(
            "  猫は犬が好きです。  ", sentenceTokensUnknownDog(), statuses,
        )!!
        assertEquals("猫は犬が好きです。", deferential.sentence)
        assertEquals(81.0, deferential.score, 1e-9)

        val boosted = IPlusOneFinder.evaluateSentence(
            "猫は犬が好きです。",
            sentenceTokensUnknownDog(),
            statuses,
            config = IPlusOneConfig(unknownImportance = mapOf(" 犬 " to 3)),
        )!!
        assertEquals(93.0, boosted.score, 1e-9)

        val capped = IPlusOneFinder.evaluateSentence(
            "猫は犬が好きです。",
            sentenceTokensUnknownDog(),
            statuses,
            config = IPlusOneConfig(unknownImportance = mapOf("犬" to 10)),
        )!!
        assertEquals(101.0, capped.score, 1e-9)

        val otherWordImportance = IPlusOneFinder.evaluateSentence(
            "猫は犬が好きです。",
            sentenceTokensUnknownDog(),
            statuses,
            config = IPlusOneConfig(unknownImportance = mapOf("魚" to 10)),
        )!!
        assertEquals(81.0, otherWordImportance.score, 1e-9)
    }

    @Test
    fun chineseAndSpaceFreeSentencesWorkWithoutRomajiOrSpaces() {
        val tokens = focusedTokens("我", "喜歡", "貓", "和", "狗", "。")
        val candidate = IPlusOneFinder.evaluateSentence(
            sentence = "我喜歡貓和狗。",
            tokens = tokens,
            statuses = knownBase,
        )
        assertNotNull(candidate)
        candidate!!
        assertEquals("我喜歡貓和狗。", candidate.sentence)
        assertEquals(listOf("狗"), candidate.unknownWords)
        assertEquals(5, candidate.contentWordsCount)
        assertEquals(4, candidate.knownWordsCount)
        assertEquals(4, candidate.knownUniqueWords)
        assertEquals(78.0, candidate.score, 1e-9)
    }

    // ---- sorting, dedupe, limit, seen content, forBook ---------------------

    private fun finderResponses(): Map<String, List<AnalysisToken>> = mapOf(
        "猫は犬が好きです。" to sentenceTokensUnknownDog(),
        "猫は魚が好きです。" to sentenceTokensUnknownFish(),
        "鳥は犬が好きです。" to listOf(
            token("鳥"), token("は", kind = TokenKind.PARTICLE), token("犬"),
            token("が", kind = TokenKind.PARTICLE), token("好き"),
            token("です", kind = TokenKind.AUXILIARY), token("。", kind = TokenKind.PUNCTUATION),
        ),
    )

    @Test
    fun sortingDedupeAndLimitAreDeterministic() = runBlocking {
        val text = "猫は犬が好きです。 猫は犬が好きです。 猫は魚が好きです。 鳥は犬が好きです。"
        val statuses = mapOf("猫" to KnowledgeStatus.KNOWN, "鳥" to KnowledgeStatus.KNOWN, "好き" to KnowledgeStatus.KNOWN)
        val importance = mapOf("犬" to 5)

        val tokenizer = ScriptedTokenizer(finderResponses())
        val deduped = IPlusOneFinder.forText(
            text = text,
            tokenizer = tokenizer,
            sourceId = "seen",
            page = 4,
            statuses = statuses,
            config = IPlusOneConfig(limit = 10, unknownImportance = importance),
        )
        assertEquals(3, deduped.size)
        assertEquals(
            listOf("猫は犬が好きです。", "鳥は犬が好きです。", "猫は魚が好きです。"),
            deduped.map { it.sentence },
        )
        assertEquals(listOf(101.0, 101.0, 81.0), deduped.map { it.score })
        assertTrue(deduped.all { it.sourceId == "seen" && it.page == 4 })
        assertEquals(listOf("犬"), deduped[0].unknownWords)
        assertEquals(listOf("犬"), deduped[1].unknownWords)
        assertEquals(listOf("魚"), deduped[2].unknownWords)
        assertEquals(4, tokenizer.calls)

        val notDeduped = IPlusOneFinder.forText(
            text = text,
            tokenizer = ScriptedTokenizer(finderResponses()),
            sourceId = "seen",
            page = 4,
            statuses = statuses,
            config = IPlusOneConfig(limit = 10, unknownImportance = importance, dedupe = false),
        )
        assertEquals(4, notDeduped.size)
        assertEquals(2, notDeduped.count { it.sentence == "猫は犬が好きです。" })
        assertEquals("猫は魚が好きです。", notDeduped[3].sentence)

        val limited = IPlusOneFinder.forText(
            text = text,
            tokenizer = ScriptedTokenizer(finderResponses()),
            sourceId = "seen",
            page = 4,
            statuses = statuses,
            config = IPlusOneConfig(limit = 2, unknownImportance = importance),
        )
        assertEquals(2, limited.size)
        assertEquals(listOf("猫は犬が好きです。", "鳥は犬が好きです。"), limited.map { it.sentence })

        val zeroLimit = IPlusOneFinder.forText(
            text = text,
            tokenizer = ScriptedTokenizer(finderResponses()),
            statuses = statuses,
            config = IPlusOneConfig(limit = 0, unknownImportance = importance),
        )
        assertTrue(zeroLimit.isEmpty())
    }

    @Test
    fun seenContentKeepsSourcePageAndDeduplicatesAcrossSources() = runBlocking {
        val responses = mapOf("猫は犬が好きです。" to sentenceTokensUnknownDog())
        val statuses = mapOf("猫" to KnowledgeStatus.KNOWN, "好き" to KnowledgeStatus.KNOWN)
        val seen = listOf(
            SeenSentence("猫は犬が好きです。", sourceId = "bookA", page = 1, timestamp = 10L),
            SeenSentence("  猫は犬が好きです。  ", sourceId = "bookB", page = 5, timestamp = 20L),
            SeenSentence("   ", sourceId = "bookC", page = 0, timestamp = 30L),
        )
        val tokenizer = ScriptedTokenizer(responses)
        val events = ArrayList<IPlusOneProgress>()
        val deduped = IPlusOneFinder.forSeenContent(
            seen = seen,
            tokenizer = tokenizer,
            statuses = statuses,
            config = IPlusOneConfig(limit = 10),
            onProgress = { events.add(it) },
        )
        assertEquals(1, deduped.size)
        assertEquals("bookA", deduped[0].sourceId)
        assertEquals(1, deduped[0].page)
        assertEquals(2, tokenizer.calls)

        assertEquals(4, events.size)
        assertEquals(0, events[0].itemsDone)
        assertEquals(0, events[0].itemsTotal)
        assertEquals(3, events.last().itemsDone)
        assertEquals(3, events.last().itemsTotal)
        assertEquals(1, events.last().candidatesFound)

        val all = IPlusOneFinder.forSeenContent(
            seen = seen,
            tokenizer = ScriptedTokenizer(responses),
            statuses = statuses,
            config = IPlusOneConfig(limit = 10, dedupe = false),
        )
        assertEquals(2, all.size)
        assertEquals(listOf("bookA", "bookB"), all.map { it.sourceId })
        assertEquals(listOf(1, 5), all.map { it.page })

        val single = IPlusOneFinder.forText(
            text = "猫は犬が好きです。",
            tokenizer = ScriptedTokenizer(responses),
            sourceId = "manual",
            page = 9,
            statuses = statuses,
        )
        assertEquals(1, single.size)
        assertEquals("manual", single[0].sourceId)
        assertEquals(9, single[0].page)
    }

    @Test
    fun forBookScansPagesSkipsImagesAndReportsProgress() = runBlocking {
        val doc = FakeBookDocument(
            meta = testMeta(id = "book-1", title = "Test Book"),
            pages = listOf(
                textPage(0, "猫は犬が好きです。"),
                imagePage(1),
                textPage(2, "鳥は魚が好きです。"),
            ),
        )
        val responses = mapOf(
            "猫は犬が好きです。" to sentenceTokensUnknownDog(),
            "鳥は魚が好きです。" to listOf(
                token("鳥"), token("は", kind = TokenKind.PARTICLE), token("魚"),
                token("が", kind = TokenKind.PARTICLE), token("好き"),
                token("です", kind = TokenKind.AUXILIARY), token("。", kind = TokenKind.PUNCTUATION),
            ),
        )
        val tokenizer = ScriptedTokenizer(responses)
        val events = ArrayList<IPlusOneProgress>()
        val statuses = mapOf("猫" to KnowledgeStatus.KNOWN, "鳥" to KnowledgeStatus.KNOWN, "好き" to KnowledgeStatus.KNOWN)
        val candidates = IPlusOneFinder.forBook(
            doc = doc,
            tokenizer = tokenizer,
            statuses = statuses,
            onProgress = { events.add(it) },
        )
        assertEquals(2, tokenizer.calls)
        assertEquals(2, candidates.size)
        assertEquals(listOf(0, 2), candidates.map { it.page })
        assertTrue(candidates.all { it.sourceId == "book-1" })
        assertEquals(listOf("犬"), candidates[0].unknownWords)
        assertEquals(listOf("魚"), candidates[1].unknownWords)
        assertEquals(81.0, candidates[0].score, 1e-9)
        assertEquals(81.0, candidates[1].score, 1e-9)
        assertFalse(doc.closed)

        assertEquals(4, events.size)
        assertEquals(0, events[0].itemsDone)
        assertEquals(3, events[0].itemsTotal)
        assertEquals(0, events[0].candidatesFound)
        assertEquals(1, events[1].itemsDone)
        assertEquals(1, events[1].candidatesFound)
        assertEquals(2, events[2].itemsDone)
        assertEquals(1, events[2].candidatesFound)
        assertEquals(3, events[3].itemsDone)
        assertEquals(2, events[3].candidatesFound)

        var checks = 0
        val cancelTokenizer = ScriptedTokenizer(responses)
        var thrown = false
        try {
            IPlusOneFinder.forBook(
                doc = doc,
                tokenizer = cancelTokenizer,
                statuses = statuses,
                isCancelled = {
                    checks++
                    checks >= 2
                },
            )
        } catch (e: AnalysisCancelledException) {
            thrown = true
        }
        assertTrue(thrown)
        assertEquals(1, cancelTokenizer.calls)
    }

    @Test
    fun lookupLogEntriesBecomeSeenSentences() {
        val entries = listOf(
            LookupEntry(word = "犬", context = "猫は犬が好きです。", bookId = "b1", page = 3, timestamp = 100L),
            LookupEntry(word = "猫", context = "   ", bookId = "b2", page = 0, timestamp = 50L),
            LookupEntry(word = "鳥", context = "鳥が飛ぶ。", bookId = "", page = 7, timestamp = 75L),
        )
        val seen = IPlusOneFinder.seenFromLookupLog(entries, fallbackSourceId = "fallback")
        assertEquals(2, seen.size)
        assertEquals("猫は犬が好きです。", seen[0].text)
        assertEquals("b1", seen[0].sourceId)
        assertEquals(3, seen[0].page)
        assertEquals(100L, seen[0].timestamp)
        assertEquals("鳥が飛ぶ。", seen[1].text)
        assertEquals("fallback", seen[1].sourceId)
        assertEquals(7, seen[1].page)
        assertEquals(75L, seen[1].timestamp)
        assertTrue(IPlusOneFinder.seenFromLookupLog(emptyList()).isEmpty())
    }

    @Test
    fun sentenceSplitterHandlesJapaneseChineseQuotesDecimalsAndNewlines() {
        assertEquals(
            listOf("猫が好きです。", "犬も好きです！", "「鳥？」", "はい。"),
            IPlusOneFinder.splitSentences("猫が好きです。犬も好きです！「鳥？」はい。"),
        )
        assertEquals(
            listOf("えっ！？", "本当？"),
            IPlusOneFinder.splitSentences("えっ！？本当？"),
        )
        assertEquals(
            listOf("「行く。」", "次。"),
            IPlusOneFinder.splitSentences("「行く。」次。"),
        )
        assertEquals(
            listOf("3.14 is pi.", "Hello!"),
            IPlusOneFinder.splitSentences("3.14 is pi. Hello!"),
        )
        assertEquals(
            listOf("一行目", "二行目"),
            IPlusOneFinder.splitSentences("一行目\n二行目"),
        )
        assertEquals(listOf("这是中文。", "你好！"), IPlusOneFinder.splitSentences("这是中文。你好！"))
        assertTrue(IPlusOneFinder.splitSentences("").isEmpty())
        assertTrue(IPlusOneFinder.splitSentences("   \n  ").isEmpty())
    }
}
