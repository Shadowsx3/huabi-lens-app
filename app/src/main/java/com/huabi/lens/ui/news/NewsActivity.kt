package com.huabi.lens.ui.news

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.huabi.lens.applyEdgeToEdge
import com.huabi.lens.applyTheme
import com.huabi.lens.news.NewsArticle
import com.huabi.lens.ui.HuabiHomeTheme

/**
 * Compose host for the daily news reader. Wiring required by the main agent:
 * register this activity in AndroidManifest.xml (for example
 * `com.huabi.lens.ui.news.NewsActivity`) and add an entry point from Home or
 * the Reader section:
 *
 * ```
 * startActivity(Intent(context, NewsActivity::class.java))
 * ```
 *
 * Optional: call `NewsAutoRefresh.onAppStart(applicationContext)` from
 * `HuabiApplication.onCreate()` to refresh stale feeds once at app start
 * after the learner has accepted the first-use notice.
 *
 * Single-screen navigation: when [NewsViewModel.reader] is null the daily feed
 * shows; opening an article swaps in the study reader; system back closes the
 * open bottom card, then the vocabulary sheet, then the article (returning to
 * the feed with bookmarks/read state refreshed). Source links open the
 * system browser only on an explicit tap.
 */
class NewsActivity : ComponentActivity() {

    private val vm: NewsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        applyTheme(this)
        applyEdgeToEdge(this)
        super.onCreate(savedInstanceState)
        setContent {
            HuabiHomeTheme {
                val state by vm.state.collectAsState()
                val reader by vm.reader.collectAsState()
                var resumeSentence by rememberSaveable { mutableStateOf(0) }
                val openArticle: (NewsArticle) -> Unit = { article ->
                    // A finished article reopens from the top instead of
                    // jumping back to its last sentence; unfinished reading
                    // still resumes where the learner left off.
                    val progress = state.progress[article.id]
                    resumeSentence = if (progress == null || progress.finished) 0 else progress.sentenceIndex
                    vm.openArticle(article)
                }
                BackHandler(enabled = reader != null) {
                    val current = reader
                    when {
                        current?.vocabOpen == true -> vm.closeVocabSheet()
                        current?.wordCard != null -> vm.dismissWordCard()
                        else -> vm.closeReader()
                    }
                }
                val active = reader
                if (active == null) {
                    NewsHomeScreen(
                        state = state,
                        onSection = vm::selectSection,
                        onSource = vm::selectSource,
                        onSearch = vm::setSearchQuery,
                        onDate = vm::selectDate,
                        onLoadMore = vm::loadMore,
                        onPrevPage = vm::previousFeedPage,
                        onNextPage = vm::nextFeedPage,
                        onRefresh = vm::refresh,
                        onOpenArticle = openArticle,
                        onToggleSaved = vm::toggleSaved,
                        onDownloadSaved = vm::downloadSavedArticle,
                        onAcknowledgeNotice = vm::acknowledgeNotice,
                        onAddSource = vm::addCustomSource,
                        onRemoveSource = vm::removeCustomSource,
                        onDownloadAllSaved = vm::downloadSavedForOffline,
                        onClearFeedCache = vm::clearFeedCache,
                        onClearArticleCache = vm::clearArticleCache,
                        onRefreshOfflineInfo = vm::refreshOfflineInfo,
                        onRemoveWord = vm::removeSavedWord,
                    )
                } else {
                    NewsArticleScreen(
                        reader = active,
                        savedWords = state.savedWords,
                        resumeSentence = resumeSentence,
                        onBack = vm::closeReader,
                        onToggleBookmark = vm::toggleReaderBookmark,
                        onDownloadOffline = vm::downloadCurrentArticle,
                        onFontDelta = vm::changeFontSize,
                        onToggleReadings = vm::toggleReadings,
                        onToggleWordSpacing = vm::toggleWordSpacing,
                        onToggleAllTranslations = vm::toggleAllTranslations,
                        onToggleSpeech = vm::toggleSpeech,
                        onStopSpeech = vm::stopSpeech,
                        onCycleRate = vm::cycleSpeechRate,
                        onDismissSpeechMessage = vm::dismissSpeechMessage,
                        onSentenceTap = vm::toggleSentenceTranslation,
                        onPlaySentence = vm::playFromSentence,
                        onWordTap = vm::onWordTap,
                        onDismissWordCard = vm::dismissWordCard,
                        onSaveWord = vm::saveWordFromCard,
                        onToggleVocab = vm::toggleVocabSheet,
                        onCloseVocab = vm::closeVocabSheet,
                        onSaveCandidate = vm::saveVocabularyCandidate,
                        onRemoveSavedWord = vm::removeSavedWord,
                        onParagraphVisible = vm::onParagraphVisible,
                        onRetry = vm::retryArticle,
                        onOpenSource = { url -> openInBrowser(url) },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.refreshIfStale()
    }

    /** Attribution links open the system browser only when tapped. */
    private fun openInBrowser(url: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            // No browser installed: the reader stays usable offline.
        } catch (_: Exception) {
            // Malformed or blocked URL: ignore the tap.
        }
    }
}
