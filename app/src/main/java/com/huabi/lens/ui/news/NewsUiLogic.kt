package com.huabi.lens.ui.news

import com.huabi.lens.news.NewsArticle
import com.huabi.lens.news.NewsSources
import java.util.Locale

/** Visual difficulty band shared by the home level pill and the reader header. */
enum class NewsLevelBand { FOUNDATION, INTERMEDIATE, ADVANCED }

/**
 * Maps a JLPT, CEFR, HSK or any other level label to the three colour bands
 * the News surfaces use. Kept free of Compose/Android types so the mapping
 * can be unit-tested on the plain JVM.
 */
fun newsLevelBand(level: String): NewsLevelBand = when (level.trim().uppercase(Locale.ROOT)) {
    "N5", "N4", "A1", "A2", "HSK 1", "HSK 2" -> NewsLevelBand.FOUNDATION
    "N3", "B1", "B2", "HSK 3", "HSK 4" -> NewsLevelBand.INTERMEDIATE
    else -> NewsLevelBand.ADVANCED
}

/** What the per-sentence translate chip should show. */
enum class SentenceTranslateChip { IDLE, LOADING, SHOWN, FAILED }

/**
 * Resolved state of the two per-sentence controls. [sentenceNumber] is
 * 1-based so accessibility labels ("Translate sentence 2") match what a
 * learner counts on screen instead of the internal 0-based sentence index.
 */
data class SentenceActionUiState(
    val sentenceNumber: Int,
    val playing: Boolean,
    val translate: SentenceTranslateChip,
)

/**
 * Pure state resolution for the reader's sentence chips. The composable only
 * renders this state; tests can pin every translation/playback combination
 * without a Compose harness.
 */
object NewsSentenceUi {
    fun actionState(reader: ReaderUiState, sentenceIndex: Int): SentenceActionUiState {
        val translate = when (reader.translations[sentenceIndex]) {
            SentenceTranslationUi.Loading -> SentenceTranslateChip.LOADING
            is SentenceTranslationUi.Done -> SentenceTranslateChip.SHOWN
            SentenceTranslationUi.Failed -> SentenceTranslateChip.FAILED
            null -> SentenceTranslateChip.IDLE
        }
        return SentenceActionUiState(
            sentenceNumber = sentenceIndex + 1,
            playing = reader.activeSentence == sentenceIndex,
            translate = translate,
        )
    }

    /** Visible play chip label: a play triangle + the localized short verb. */
    fun playChipLabel(localizedVerb: String): String = "▶ $localizedVerb"
}

/**
 * True when [article] belongs to a graded/easy source whose body the app knows
 * how to fetch (NHK News Web Easy). Only those saved articles can be downloaded
 * for offline reading; RSS/custom-feed bookmarks already carry their body (or
 * have no fetchable body at all) and must not show a dead Download action.
 */
fun NewsUiState.isOfflineDownloadable(article: NewsArticle): Boolean =
    sources.firstOrNull { it.id == article.sourceId }?.isEasy
        ?: (article.sourceId == NewsSources.NHK_EASY_ID)

/** Saved easy articles still missing their downloaded body. Matches [com.huabi.lens.news.NewsRepository.downloadSavedForOffline]'s work set. */
fun NewsUiState.offlineDownloadableCount(): Int =
    saved.count { article -> !article.hasBody && isOfflineDownloadable(article) }

/** True when the Saved tab should explain the Download action for easy articles. */
fun NewsUiState.hasSavedNeedingDownload(): Boolean =
    saved.any { article -> !article.hasBody && isOfflineDownloadable(article) }
