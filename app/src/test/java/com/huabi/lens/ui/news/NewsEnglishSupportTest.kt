package com.huabi.lens.ui.news

import com.huabi.lens.news.NewsArticle
import com.huabi.lens.news.NewsLanguages
import com.huabi.lens.news.NewsSources
import com.huabi.lens.news.NewsTextAnalyzer
import com.huabi.lens.news.NewsTextEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * English custom feeds: ASCII sentence splitting, CEFR level bands (never
 * JLPT N-bands) and a word-box/vocabulary fallback without an on-device
 * English news engine.
 */
class NewsEnglishSupportTest {

    private val cefr = listOf("A1", "A2", "B1", "B2", "C1", "C2")

    @Test
    fun englishSplitsSentencesOnFullStopsButKeepsJapaneseDefaultUnchanged() {
        assertEquals(
            listOf("The market opened higher.", "Investors watched the bank."),
            NewsTextAnalyzer.splitSentences("The market opened higher. Investors watched the bank.", "en"),
        )
        assertEquals(
            listOf("Prices rose 2.5 percent.", "Trading was quiet."),
            NewsTextAnalyzer.splitSentences("Prices rose 2.5 percent. Trading was quiet.", "en-US"),
        )
        // No language tag keeps the Japanese splitter behavior (ASCII stops
        // do not break Japanese sentences).
        assertEquals(
            listOf("バージョン 2.5 が公開されました。", "Version 3.0 is out."),
            NewsTextAnalyzer.splitSentences("バージョン 2.5 が公開されました。Version 3.0 is out."),
        )
    }

    @Test
    fun englishCustomFeedsUseCefrLevelsNotJlpt() {
        assertTrue(NewsLanguages.isEnglish("en"))
        assertTrue(NewsLanguages.isEnglish("en-US"))
        assertFalse(NewsLanguages.isEnglish("ja"))
        assertEquals("B1", NewsTextAnalyzer.defaultLevelFor("en"))
        assertEquals("B1", NewsTextAnalyzer.defaultLevelFor("en-GB"))
        val source = NewsSources.customSource("c_en", "News", "https://example.test/en.xml", language = "en")
        assertEquals("en", source.language)
        assertEquals("B1", source.level)
        assertTrue(NewsLanguages.isCefrLevel(source.level))
        // A legacy JLPT band on an English feed becomes the CEFR default.
        assertEquals(
            "B1",
            NewsSources.customSource("c_en2", "News", "https://example.test/en2.xml", language = "en", level = "N2").level,
        )
        assertEquals("B2", NewsSources.customSource("c_en3", "News", "https://example.test/en3.xml", language = "en", level = "B2").level)
    }

    @Test
    fun englishEstimateUsesCefrScaleAndIgnoresLegacyJlptSourceLevels() {
        val easy = NewsTextAnalyzer.estimateLevel(
            "Today we went to school with our friends and the teacher said hello.",
            language = "en",
            sourceLevel = "B1",
        )
        assertTrue("expected CEFR, got ${easy.level}", easy.level in cefr)
        assertTrue(easy.isEstimate)
        assertTrue(easy.reasons.contains("english=true"))
        assertFalse(easy.level.startsWith("N"))

        val formal = "The government announced a new policy after officials confirmed the economic review. " +
            "The company reported a statement on the international market and the security situation. "
        val hardText = formal.repeat(8)
        val hard = NewsTextAnalyzer.estimateLevel(hardText, language = "en", sourceLevel = "N2")
        assertTrue("expected CEFR, got ${hard.level}", hard.level in cefr)
        assertTrue(hard.reasons.any { it.startsWith("english_formal=") })
        assertFalse(hard.level.startsWith("N"))

        val clamped = NewsTextAnalyzer.estimateLevel(hardText, language = "en", sourceLevel = "B1", clampToSource = true)
        assertEquals("B1", clamped.level)
        assertTrue(clamped.reasons.contains("source_ceiling=B1"))

        val fromSource = NewsTextAnalyzer.estimateLevel("   ", language = "en", sourceLevel = "B2")
        assertFalse(fromSource.isEstimate)
        assertEquals("B2", fromSource.level)
        assertEquals(listOf("source_level"), fromSource.reasons)

        val emptyLegacy = NewsTextAnalyzer.estimateLevel("", language = "en", sourceLevel = "N3")
        assertEquals("B1", emptyLegacy.level)
        assertEquals(listOf("empty"), emptyLegacy.reasons)
    }

    @Test
    fun englishReaderDocumentMakesTappableWordsAndVocabularyWithoutJapaneseGrammar() = runBlocking {
        val article = NewsArticle(
            id = "f_en_1",
            title = "Market update",
            sourceId = "custom_en",
            sourceName = "English News",
            url = "https://example.test/en/1",
            paragraphs = listOf("The government announced a new policy today. Markets reacted quickly."),
            language = "en",
            level = "B1",
        )
        var grammarCalls = 0
        val doc = NewsTextAnalyzer.buildReaderDocument(
            article = article,
            engine = null,
            grammarMatcher = { _, _ ->
                grammarCalls++
                emptyList()
            },
            sourceLevel = "B1",
        )
        assertEquals(0, grammarCalls)
        assertEquals(2, doc.sentences.size)
        for (sentence in doc.sentences) {
            assertEquals(sentence.text, sentence.tokens.joinToString("") { it.surface })
            assertTrue(sentence.tokens.any { it.isWord && !it.isFallback })
            assertFalse(sentence.tokens.any { it.isFallback })
        }
        val firstWords = doc.sentences.first().tokens.filter { it.isWord }
        assertEquals(listOf("The", "government", "announced", "a", "new", "policy", "today"), firstWords.map { it.surface })
        assertTrue(firstWords.all { it.reading.isEmpty() })

        val vocab = doc.analysis.vocabulary.map { it.lemma.lowercase() }
        assertTrue(vocab.contains("government"))
        assertTrue(vocab.contains("announced"))
        assertFalse(vocab.contains("the"))
        assertTrue(doc.analysis.vocabulary.none { it.hasKanji })
        assertTrue(doc.analysis.level.level in cefr)
        assertTrue(doc.analysis.level.reasons.contains("english=true"))
        assertTrue(doc.analysis.grammarPoints.isEmpty())
    }

    @Test
    fun englishTokensFromAnInjectedEngineStillWork() = runBlocking {
        val engine = object : NewsTextEngine {
            override suspend fun tokenizeForBoxes(text: String) = emptyList<com.huabi.lens.language.TokenSpan>()
            override suspend fun annotateForHintText(text: String) = emptyList<com.huabi.lens.language.HintTextAnnotation>()
        }
        val article = NewsArticle(
            id = "f_en_2",
            title = "Empty engine",
            sourceId = "custom_en",
            sourceName = "English News",
            url = "https://example.test/en/2",
            paragraphs = listOf("Hello world."),
            language = "en",
            level = "B1",
        )
        val doc = NewsTextAnalyzer.buildReaderDocument(article, engine = engine, sourceLevel = "B1")
        val sentence = doc.sentences.single()
        assertEquals("Hello world.", sentence.tokens.joinToString("") { it.surface })
        assertEquals("", sentence.tokens.first { it.surface == "Hello" }.reading)
        assertTrue(sentence.tokens.first { it.surface == "Hello" }.isWord)
    }
}
