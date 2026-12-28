package com.huabi.lens.ui.news

import com.huabi.lens.language.SourceLangId
import com.huabi.lens.news.LevelEstimate
import com.huabi.lens.news.NewsAnalysis
import com.huabi.lens.news.NewsArticle
import com.huabi.lens.news.ReaderDocument
import com.huabi.lens.news.ReaderSentence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM checks for News audio text selection and language mapping. */
class NewsMediaTest {

    private fun article(language: String = "ja", paragraphs: List<String> = emptyList()) = NewsArticle(
        id = "a1",
        title = "Test article",
        sourceId = "s1",
        sourceName = "Source",
        url = "https://example.com/a1",
        language = language,
        paragraphs = paragraphs,
    )

    @Test
    fun speechLanguageUsesNewsLanguageMappingWithJapaneseFallback() {
        assertEquals(SourceLangId.JA, NewsMedia.speechLang("ja"))
        assertEquals(SourceLangId.ZH, NewsMedia.speechLang("zh"))
        assertEquals(SourceLangId.ZH_HANT, NewsMedia.speechLang("zh-TW"))
        assertEquals(SourceLangId.ZH_HANT, NewsMedia.speechLang("zh-Hant"))
        assertEquals(SourceLangId.KO, NewsMedia.speechLang("ko"))
        assertEquals(SourceLangId.TH, NewsMedia.speechLang("th"))
        assertEquals(SourceLangId.EN, NewsMedia.speechLang("en"))
        assertEquals(SourceLangId.JA, NewsMedia.speechLang(null))
        assertEquals(SourceLangId.JA, NewsMedia.speechLang(""))
    }

    @Test
    fun articleSpeechTextFallsBackToBodyParagraphs() {
        val reader = ReaderUiState(
            article = article(paragraphs = listOf("First paragraph.", "Second paragraph.")),
            document = null,
        )
        assertEquals("First paragraph.\nSecond paragraph.", NewsMedia.speechTextForArticle(reader))
    }

    @Test
    fun articleSpeechTextPrefersAnalyzedSentencesInOrder() {
        val sentences = listOf(
            ReaderSentence(index = 0, text = " 第一文。 ", tokens = emptyList()),
            ReaderSentence(index = 1, text = "", tokens = emptyList()),
            ReaderSentence(index = 2, text = "第二文。", tokens = emptyList()),
        )
        val doc = ReaderDocument(
            paragraphs = emptyList(),
            sentences = sentences,
            analysis = NewsAnalysis(
                paragraphs = emptyList(),
                sentences = emptyList(),
                vocabulary = emptyList(),
                grammarPoints = emptyList(),
                hints = emptyMap(),
                level = LevelEstimate("N5", "Beginner", true, 0.5f, emptyList()),
                wordCount = 0,
                charCount = 0,
                readingMinutes = 0,
            ),
        )
        val reader = ReaderUiState(
            article = article(paragraphs = listOf("Ignored body")),
            document = doc,
        )
        assertEquals("第一文。\n第二文。", NewsMedia.speechTextForArticle(reader))
    }

    @Test
    fun blankArticleYieldsEmptySpeechText() {
        val reader = ReaderUiState(article = article(), document = null)
        assertTrue(NewsMedia.speechTextForArticle(reader).isEmpty())
    }
}
