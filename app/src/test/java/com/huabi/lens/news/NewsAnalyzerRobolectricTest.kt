package com.huabi.lens.news

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Integration check of [NewsTextAnalyzer] with the real bundled
 * [com.huabi.lens.grammar.GrammarDatabase] (Robolectric supplies the assets).
 * The pure pipeline tests live in NewsTextAnalyzerTest.
 */
@RunWith(RobolectricTestRunner::class)
class NewsAnalyzerRobolectricTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun realGrammarDatabaseMatchesNewsSentences() = runBlocking {
        val article = NewsArticle(
            id = "k80000000000001",
            title = "テスト記事",
            sourceId = NewsSources.NHK_EASY_ID,
            sourceName = NewsSources.NHK_EASY.name,
            url = NewsSources.easyArticleUrl("k80000000000001"),
            paragraphs = listOf("日本語を勉強することができます。", "行ったことがあります。"),
            level = "N4",
        )
        val matcher = NewsTextAnalyzer.grammarMatcher(ctx)
        val analysis = NewsTextAnalyzer.analyze(article, engine = null, grammarMatcher = matcher)

        assertEquals(2, analysis.sentences.size)
        val firstPatterns = analysis.paragraphs[0].grammarPoints.map { it.pattern }
        assertTrue("expected ことができる in $firstPatterns", firstPatterns.any { it.contains("ことができる") })
        val secondPatterns = analysis.paragraphs[1].grammarPoints.map { it.pattern }
        assertTrue("expected たことがある in $secondPatterns", secondPatterns.any { it.contains("たことがある") })
        // Bare topic particle は never fires from sentence matching.
        assertFalse(analysis.grammarPoints.any { it.pattern == "〜は" })
        assertTrue(analysis.level.isEstimate)
        assertTrue(analysis.grammarPoints.all { it.meaning.isNotBlank() && it.level in listOf("N5", "N4", "N3", "N2", "N1") })

        // The reader document carries the paragraph grammar through.
        val doc = NewsTextAnalyzer.buildReaderDocument(article, engine = null, grammarMatcher = matcher)
        assertEquals(2, doc.paragraphs.size)
        assertTrue(doc.paragraphs[0].grammarPoints.any { it.pattern.contains("ことができる") })
        assertEquals("日本語を勉強することができます。", doc.sentences[0].text)
    }
}
