package com.huabi.lens.ui.news

import android.content.Context
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.news.NewsArticle
import com.huabi.lens.news.NewsLanguages
import com.huabi.lens.ui.reader.MediaSaveOutcome
import com.huabi.lens.ui.reader.MediaSaveSupport

/**
 * Media-saving helpers for the daily news reader: device-speech audio for a
 * sentence or the whole article, and the article's image. Kept free of Compose
 * state so the language mapping and text selection can be unit tested.
 */
object NewsMedia {
    /** Same language mapping the News read-aloud player uses (falls back to Japanese). */
    fun speechLang(language: String?): SourceLangId =
        NewsLanguages.sourceLangId(language) ?: SourceLangId.JA

    /** Plain article text for audio export: analyzed sentences, else body paragraphs. */
    fun speechTextForArticle(reader: ReaderUiState): String {
        val sentences = reader.document?.sentences.orEmpty()
            .map { it.text.trim() }
            .filter { it.isNotEmpty() }
        if (sentences.isNotEmpty()) return sentences.joinToString("\n")
        return reader.article.bodyText.trim()
    }

    suspend fun saveArticleAudio(
        context: Context,
        article: NewsArticle,
        text: String,
    ): MediaSaveOutcome = MediaSaveSupport.saveSpeechAudio(
        context = context,
        text = text,
        lang = speechLang(article.language),
        fileNamePrefix = "huabi-news-article",
        displayPrefix = "huabi-${article.title}",
    )

    suspend fun saveSentenceAudio(
        context: Context,
        article: NewsArticle,
        sentenceText: String,
    ): MediaSaveOutcome = MediaSaveSupport.saveSpeechAudio(
        context = context,
        text = sentenceText,
        lang = speechLang(article.language),
        fileNamePrefix = "huabi-news-sentence",
        displayPrefix = "huabi-sentence",
    )

    suspend fun saveArticleImage(
        context: Context,
        article: NewsArticle,
        imageUrl: String,
    ): MediaSaveOutcome {
        val bitmap = NewsThumbnailLoader.load(imageUrl) ?: return MediaSaveOutcome.FAILED
        return MediaSaveSupport.saveBitmapImage(
            context = context,
            bitmap = bitmap,
            displayPrefix = "huabi-${article.title}",
        )
    }

    fun audioMessageRes(outcome: MediaSaveOutcome): Int =
        MediaSaveSupport.audioOutcomeMessage(outcome)

    fun imageMessageRes(outcome: MediaSaveOutcome): Int =
        MediaSaveSupport.imageOutcomeMessage(outcome)
}
