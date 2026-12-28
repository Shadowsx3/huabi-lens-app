package com.huabi.lens.ui.news

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.huabi.lens.Prefs
import com.huabi.lens.grammar.GrammarPoint
import com.huabi.lens.language.LanguagePackStore
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageEngine
import com.huabi.lens.language.SourceLanguageEngines
import com.huabi.lens.news.ArticleProgress
import com.huabi.lens.news.KaraokePresentation
import com.huabi.lens.news.KaraokeTextMap
import com.huabi.lens.news.asNewsTextEngine
import com.huabi.lens.news.NewsArticle
import com.huabi.lens.news.NewsFeedDates
import com.huabi.lens.news.NewsFeedPaging
import com.huabi.lens.news.NewsIds
import com.huabi.lens.news.NewsLanguages
import com.huabi.lens.news.NewsRepository
import com.huabi.lens.news.NewsSearch
import com.huabi.lens.news.NewsSnapshot
import com.huabi.lens.news.NewsSource
import com.huabi.lens.news.NewsSources
import com.huabi.lens.news.NewsTextAnalyzer
import com.huabi.lens.news.NewsTranslator
import com.huabi.lens.news.NewsTtsOutcome
import com.huabi.lens.news.NewsTtsPlayer
import com.huabi.lens.news.OfflineDownloadReport
import com.huabi.lens.news.OfflineInfo
import com.huabi.lens.news.OfflineNewsTranslator
import com.huabi.lens.news.ReaderDocument
import com.huabi.lens.news.ReaderSentence
import com.huabi.lens.news.ReaderToken
import com.huabi.lens.news.SavedWord
import com.huabi.lens.news.VocabCandidate
import com.huabi.lens.ui.SourceWordLookup
import com.huabi.lens.ui.WordPopupLogic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/** Home sections of the daily news reader. */
enum class NewsSection { TODAY, SAVED, HISTORY, WORDS, OFFLINE }

/** Per-source sync status shown by the subtle sync indicator. */
data class SourceSyncState(
    val loading: Boolean = false,
    val error: String? = null,
    val fromCache: Boolean = false,
    val stale: Boolean = false,
    val lastUpdated: Long? = null,
    val restored: Boolean = false,
)

/** Home screen state. Feed lists never wait for the network: cache first, then refresh. */
data class NewsUiState(
    val sources: List<NewsSource> = NewsSources.defaults,
    val selectedSourceId: String? = null,
    val section: NewsSection = NewsSection.TODAY,
    val searchQuery: String = "",
    /** Timezone-local epoch day chosen in the Today date filter; null means every date. */
    val selectedDateEpochDay: Long? = null,
    /** Current (last revealed) Today page, 0-based; pages 0..feedPage are visible. */
    val feedPage: Int = 0,
    val articlesBySource: Map<String, List<NewsArticle>> = emptyMap(),
    val syncBySource: Map<String, SourceSyncState> = emptyMap(),
    val saved: List<NewsArticle> = emptyList(),
    val history: List<NewsArticle> = emptyList(),
    val savedWords: List<SavedWord> = emptyList(),
    val progress: Map<String, ArticleProgress> = emptyMap(),
    val noticeAcknowledged: Boolean = false,
    val customSources: List<NewsSource> = emptyList(),
    val refreshing: Boolean = false,
    val loadedFromCache: Boolean = false,
    val offlineInfo: OfflineInfo = OfflineInfo(),
    val downloadingSaved: Boolean = false,
    val offlineReport: OfflineDownloadReport? = null,
)

/** Read-aloud status for the open article. */
enum class SpeechStatus { IDLE, PLAYING, PAUSED, UNAVAILABLE, ERROR }

data class SpeechUiState(
    val status: SpeechStatus = SpeechStatus.IDLE,
    val rate: Float = 1.0f,
) {
    val playing: Boolean get() = status == SpeechStatus.PLAYING
    val paused: Boolean get() = status == SpeechStatus.PAUSED
    val active: Boolean get() = playing || paused
}

/** Per-sentence translation state, keyed by global sentence index. */
sealed interface SentenceTranslationUi {
    data object Loading : SentenceTranslationUi
    data class Done(val text: String) : SentenceTranslationUi
    data object Failed : SentenceTranslationUi
}

/** Bottom word card shown after tapping a word box. */
data class WordCardUi(
    val token: ReaderToken,
    val sentence: String,
    val loading: Boolean = true,
    val lookupFailed: Boolean = false,
    val word: String = "",
    val reading: String = "",
    val senses: List<String> = emptyList(),
    val inflectedFrom: String? = null,
    val sentenceGrammar: List<String> = emptyList(),
    val saved: Boolean = false,
    val meaningForSave: String = "",
) {
    val missingEntry: Boolean get() = !loading && !lookupFailed && senses.isEmpty()
}

/** Immersive study-reader state. */
data class ReaderUiState(
    val article: NewsArticle,
    val loadingArticle: Boolean = true,
    val articleError: String? = null,
    val fromCache: Boolean = false,
    val stale: Boolean = false,
    val analysisLoading: Boolean = true,
    val document: ReaderDocument? = null,
    val fontSizeStep: Int = 1,
    /** Set per article language when the reader opens: on for Japanese and Chinese, off otherwise. */
    val showReadings: Boolean = false,
    /** Word spacing follows the language: on for Korean and spaced scripts, off for Japanese and Chinese. */
    val wordSpacing: Boolean = false,
    val showAllTranslations: Boolean = false,
    val translations: Map<Int, SentenceTranslationUi> = emptyMap(),
    val activeSentence: Int? = null,
    /**
     * Token index (inside the active sentence) of the word being spoken,
     * updated from TextToSpeech onRangeStart character ranges. Null means
     * sentence-level highlight only (before the first range arrives, while a
     * new sentence starts, or when the engine reports no ranges).
     */
    val activeWordToken: Int? = null,
    val speech: SpeechUiState = SpeechUiState(),
    val wordCard: WordCardUi? = null,
    val vocabOpen: Boolean = false,
    val downloadingOffline: Boolean = false,
    val offlineReady: Boolean = false,
) {
    val translatingAll: Boolean get() = showAllTranslations

    /** Sentence + word highlight handed to the karaoke span builders. */
    val karaoke: KaraokePresentation get() = KaraokePresentation(sentenceIndex = activeSentence, wordTokenIndex = activeWordToken)
}

/**
 * State and actions for the daily news section: automatic stale-while-revalidate
 * feed sync, offline library management, the study reader (word lookup,
 * sentence translation, grammar chips, vocabulary sheet, read-aloud with
 * sentence highlighting), bookmarks, words and reading progress.
 */
class NewsViewModel(app: Application) : AndroidViewModel(app) {

    private val appContext: Context = app.applicationContext
    private val prefs = Prefs(app)
    /** Korean, Thai and Chinese learners start with their own feeds; others keep Japanese. */
    private val builtInSources: List<NewsSource> = NewsSources.defaultsFor(prefs.sourceLangId)
    private val repo: NewsRepository = NewsRepository.open(app, builtInSources = builtInSources)
    private val readerSettings = NewsReaderSettings(app)
    private val translator: NewsTranslator = OfflineNewsTranslator(chineseVariant = { prefs.targetChineseVariant })
    private val tts = NewsTtsPlayer(app)
    private val grammarMatcher: (String, Int) -> List<GrammarPoint> = NewsTextAnalyzer.grammarMatcher(appContext)

    // Seed the first frame with the language-aware built-ins so a Korean,
    // Thai or Chinese learner never sees the Japanese feeds flash before
    // restore completes.
    private val _state = MutableStateFlow(NewsUiState(sources = builtInSources))
    val state: StateFlow<NewsUiState> = _state.asStateFlow()

    private val _reader = MutableStateFlow<ReaderUiState?>(null)
    val reader: StateFlow<ReaderUiState?> = _reader.asStateFlow()

    private var refreshJob: Job? = null
    private var readerJob: Job? = null
    private var translationJob: Job? = null
    /** In-flight single-sentence translations, keyed by article + sentence. */
    private val sentenceJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private var lookupJob: Job? = null
    private var speechJob: Job? = null
    private var speechGeneration = 0
    private var lastLookupId = 0
    private var lastProgressParagraph = -1

    init {
        restoreThenRefresh()
    }

    // -------------------------------------------------------------- home flow

    /**
     * Cached stale-while-revalidate startup:
     * 1. read local state and cached feed lists (instant, no network),
     * 2. paint them immediately so the section is usable offline,
     * 3. refresh every feed in the background (network skipped for fresh lists).
     */
    private fun restoreThenRefresh() {
        viewModelScope.launch {
            val snapshot = repo.snapshot()
            val sources = repo.sources()
            applySnapshot(snapshot, sources)
            val cached = sources.map { source -> async(Dispatchers.IO) { repo.loadCachedFeed(source) } }.awaitAll()
            for (result in cached) {
                _state.update { s ->
                    s.copy(
                        articlesBySource = s.articlesBySource + (result.sourceId to result.articles),
                        syncBySource = s.syncBySource + (
                            result.sourceId to SourceSyncState(
                                loading = false,
                                fromCache = true,
                                stale = result.stale,
                                lastUpdated = result.fetchedAt,
                                restored = true,
                            )
                            ),
                    )
                }
            }
            _state.update { it.copy(loadedFromCache = true) }
            refreshOfflineInfo()
            refreshAll(force = false)
        }
    }

    private fun refreshAll(force: Boolean) {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            _state.update { it.copy(refreshing = true) }
            val sources = _state.value.sources
            try {
                coroutineScope {
                    sources.map { source ->
                        async {
                            _state.update { s ->
                                if (s.sources.none { it.id == source.id }) return@update s
                                val current = s.syncBySource[source.id] ?: SourceSyncState()
                                s.copy(syncBySource = s.syncBySource + (source.id to current.copy(loading = true, error = null)))
                            }
                            val result = repo.refreshFeed(source, force = force)
                            _state.update { s ->
                                // A custom feed removed while its refresh was in
                                // flight must not reappear in the state maps.
                                if (s.sources.none { it.id == source.id }) return@update s
                                val previous = s.syncBySource[source.id]
                                val sync = SourceSyncState(
                                    loading = false,
                                    error = result.error,
                                    fromCache = result.fromCache,
                                    stale = result.stale,
                                    lastUpdated = result.fetchedAt ?: previous?.lastUpdated,
                                    restored = true,
                                )
                                val feed = if (result.articles.isNotEmpty() || result.error == null) {
                                    s.articlesBySource + (source.id to result.articles)
                                } else {
                                    s.articlesBySource
                                }
                                s.copy(articlesBySource = feed, syncBySource = s.syncBySource + (source.id to sync))
                            }
                        }
                    }.awaitAll()
                }
                applySnapshot(repo.snapshot(), _state.value.sources)
                refreshOfflineInfo()
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    private fun refreshSingle(source: NewsSource, force: Boolean) {
        viewModelScope.launch {
            _state.update { s ->
                if (s.sources.none { it.id == source.id }) return@update s
                val current = s.syncBySource[source.id] ?: SourceSyncState()
                s.copy(syncBySource = s.syncBySource + (source.id to current.copy(loading = true, error = null)))
            }
            val result = repo.refreshFeed(source, force = force)
            _state.update { s ->
                if (s.sources.none { it.id == source.id }) return@update s
                val previous = s.syncBySource[source.id]
                val sync = SourceSyncState(
                    loading = false,
                    error = result.error,
                    fromCache = result.fromCache,
                    stale = result.stale,
                    lastUpdated = result.fetchedAt ?: previous?.lastUpdated,
                    restored = true,
                )
                val feed = if (result.articles.isNotEmpty() || result.error == null) {
                    s.articlesBySource + (source.id to result.articles)
                } else {
                    s.articlesBySource
                }
                s.copy(articlesBySource = feed, syncBySource = s.syncBySource + (source.id to sync))
            }
            applySnapshot(repo.snapshot(), _state.value.sources)
            refreshOfflineInfo()
        }
    }

    /** Explicit refresh (button): ignores TTL and refetches every source. */
    fun refresh() {
        if (_state.value.syncLoading()) return
        refreshAll(force = true)
    }

    /**
     * Called when the screen resumes: refetches only when a source is stale,
     * missing, or previously failed. Fresh lists are served from cache without
     * a network request.
     */
    fun refreshIfStale() {
        val current = _state.value
        if (!current.loadedFromCache) return
        if (refreshJob?.isActive == true) return
        val needsRefresh = current.staleSources().isNotEmpty() ||
            current.sources.any { current.syncBySource[it.id]?.lastUpdated == null }
        if (needsRefresh) refreshAll(force = false)
    }

    fun selectSection(section: NewsSection) {
        _state.update { it.copy(section = section) }
        if (section == NewsSection.OFFLINE) refreshOfflineInfo()
    }

    fun selectSource(sourceId: String?) {
        _state.update { s ->
            s.copy(
                selectedSourceId = sourceId?.takeIf { id -> s.sources.any { it.id == id } },
                selectedDateEpochDay = null,
                feedPage = 0,
            )
        }
    }

    fun setSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query, feedPage = 0) }
    }

    /** Pick a timezone-local day from the Today date filter (null = all dates). Resets paging. */
    fun selectDate(epochDay: Long?) {
        _state.update { it.copy(selectedDateEpochDay = epochDay, feedPage = 0) }
    }

    /** Reveal the next page of Today articles (kept for callers/hotkeys). */
    fun loadMore() {
        _state.update { s ->
            val window = NewsFeedPaging.window(s.todayList(), s.feedPage, NewsFeedPaging.PAGE_SIZE)
            s.copy(feedPage = if (window.hasNext) window.page + 1 else window.page)
        }
    }

    /** Pager "Next": show only the next page (the UI scrolls to top). */
    fun nextFeedPage() {
        loadMore()
    }

    /** Pager "Previous": step back one page. */
    fun previousFeedPage() {
        _state.update { s ->
            val window = NewsFeedPaging.window(s.todayList(), s.feedPage, NewsFeedPaging.PAGE_SIZE)
            s.copy(feedPage = if (window.hasPrevious) window.page - 1 else 0)
        }
    }

    fun acknowledgeNotice() {
        viewModelScope.launch {
            repo.setNoticeAcknowledged(true)
            applySnapshot(repo.snapshot(), _state.value.sources)
        }
    }

    fun addCustomSource(name: String, url: String, language: String = "ja") {
        viewModelScope.launch {
            try {
                val source = repo.addCustomSource(name, url, language)
                applySnapshot(repo.snapshot(), repo.sources())
                _state.update { it.selectNewCustomSource(source.id) }
                refreshSingle(source, force = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Invalid URLs are rejected before calling; storage errors are silent here.
            }
        }
    }

    fun removeCustomSource(sourceId: String) {
        viewModelScope.launch {
            repo.removeCustomSource(sourceId)
            val sources = repo.sources()
            // Remember whether this feed was selected before applySnapshot
            // drops the removed id from the sources list; otherwise leftover
            // date/page filters would survive when falling back to all feeds.
            val removedSelected = _state.value.selectedSourceId == sourceId
            applySnapshot(repo.snapshot(), sources)
            _state.update { s ->
                s.afterCustomSourceRemoved(sourceId, wasSelected = removedSelected)
            }
            refreshOfflineInfo()
        }
    }

    // ---------------------------------------------------------- bookmarks etc.

    /** Save or unsave an article card. Unsaving also removes its offline copy. */
    fun toggleSaved(article: NewsArticle) {
        viewModelScope.launch {
            val updated = repo.toggleSaved(article)
            applySnapshot(repo.snapshot(), _state.value.sources)
            refreshOfflineInfo()
            _reader.value?.let { r ->
                if (r.article.id == updated.id) {
                    _reader.value = r.copy(
                        article = r.article.copy(
                            saved = updated.saved,
                            savedAt = updated.savedAt,
                            paragraphs = if (r.article.paragraphs.isEmpty()) updated.paragraphs else r.article.paragraphs,
                            bodyHtml = if (r.article.bodyHtml.isBlank()) updated.bodyHtml else r.article.bodyHtml,
                        ),
                        offlineReady = updated.saved && (r.article.hasBody || updated.hasBody),
                    )
                }
            }
        }
    }

    /**
     * Explicit "download for offline" from a Saved card: fetches the missing
     * body, keeps the bookmark, and refreshes offline storage stats.
     */
    fun downloadSavedArticle(article: NewsArticle) {
        viewModelScope.launch {
            val result = repo.downloadArticleForOffline(article)
            applySnapshot(repo.snapshot(), _state.value.sources)
            refreshOfflineInfo()
            if (result.error != null && !result.article.hasBody) {
                _state.update { it.copy(offlineReport = OfflineDownloadReport(attempted = 1, downloaded = 0, failed = 1)) }
            } else {
                _state.update { it.copy(offlineReport = null) }
            }
            _reader.value?.let { r ->
                if (r.article.id == result.article.id && r.article.paragraphs.isEmpty()) {
                    _reader.value = r.copy(
                        article = r.article.copy(saved = result.article.saved, savedAt = result.article.savedAt),
                        offlineReady = result.article.saved && result.article.hasBody,
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------ offline tab

    fun refreshOfflineInfo() {
        viewModelScope.launch {
            val info = repo.offlineInfo()
            _state.update { it.copy(offlineInfo = info) }
        }
    }

    fun downloadSavedForOffline() {
        if (_state.value.downloadingSaved) return
        _state.update { it.copy(downloadingSaved = true, offlineReport = null) }
        viewModelScope.launch {
            try {
                val report = repo.downloadSavedForOffline()
                applySnapshot(repo.snapshot(), _state.value.sources)
                refreshOfflineInfo()
                _state.update { it.copy(offlineReport = report) }
            } finally {
                _state.update { it.copy(downloadingSaved = false) }
            }
        }
    }

    fun clearFeedCache() {
        viewModelScope.launch {
            repo.clearFeedCache()
            _state.update { it.copy(offlineReport = null) }
            refreshOfflineInfo()
            applySnapshot(repo.snapshot(), _state.value.sources)
        }
    }

    fun clearArticleCache(keepSaved: Boolean) {
        viewModelScope.launch {
            repo.clearArticleCache(keepSaved = keepSaved)
            applySnapshot(repo.snapshot(), _state.value.sources)
            _state.update { it.copy(offlineReport = null) }
            refreshOfflineInfo()
        }
    }

    fun removeSavedWord(wordId: String) {
        viewModelScope.launch {
            repo.removeWord(wordId)
            applySnapshot(repo.snapshot(), _state.value.sources)
            refreshOfflineInfo()
            _reader.update { r ->
                r?.let { cur ->
                    val card = cur.wordCard
                    if (card != null) {
                        val id = NewsIds.savedWordId(cur.article.id, card.word.ifBlank { card.token.surface })
                        if (id == wordId) cur.copy(wordCard = card.copy(saved = false)) else cur
                    } else {
                        cur
                    }
                }
            }
        }
    }

    // ----------------------------------------------------------------- reader

    /** Open the study reader. Marks the article read immediately. */
    fun openArticle(article: NewsArticle) {
        speechGeneration++
        speechJob?.cancel()
        speechJob = null
        tts.stop()
        readerJob?.cancel()
        translationJob?.cancel()
        cancelSentenceJobs()
        lookupJob?.cancel()
        lastProgressParagraph = -1
        _reader.value = ReaderUiState(
            article = article.copy(read = true),
            loadingArticle = !article.hasBody,
            analysisLoading = true,
            fontSizeStep = readerSettings.fontSizeStep,
            // Read-aloud reading rows only exist for Japanese/Chinese. A stale
            // saved "on" choice for Thai/Korean must not open blank ruby rows
            // now that the Readings switch is hidden for those scripts.
            showReadings = readerSettings.showReadingsInReaderFor(article.language),
            wordSpacing = readerSettings.wordSpacingFor(article.language),
            offlineReady = article.saved && article.hasBody,
        )
        viewModelScope.launch {
            repo.markRead(article)
            applySnapshot(repo.snapshot(), _state.value.sources)
            _reader.update { r ->
                if (r == null || r.article.id != article.id) return@update r
                val savedCopy = _state.value.saved.firstOrNull { it.id == article.id }
                r.copy(article = r.article.copy(saved = savedCopy != null, savedAt = savedCopy?.savedAt, read = true))
            }
        }
        loadReaderArticle(article, forceRefresh = false)
    }

    private fun loadReaderArticle(baseArticle: NewsArticle, forceRefresh: Boolean) {
        readerJob?.cancel()
        readerJob = viewModelScope.launch {
            // A saved copy with a body is the best offline starting point.
            val base = _state.value.saved.firstOrNull { it.id == baseArticle.id && it.hasBody } ?: baseArticle
            val result = repo.loadArticle(base, forceRefresh = forceRefresh)
            val loaded = result.article
            val current = _reader.value
            if (current == null || current.article.id != baseArticle.id) return@launch
            _reader.value = current.copy(
                article = loaded,
                loadingArticle = false,
                articleError = result.error,
                fromCache = result.fromCache,
                stale = result.stale,
                offlineReady = loaded.saved && loaded.hasBody,
            )
            if (!loaded.hasBody && result.error != null) {
                // Nothing readable yet (page fetch failed and there is no cached
                // body). Keep the document empty so the error notice and Retry
                // are the focus instead of treating a summary as the article.
                _reader.update { r -> if (r != null && r.article.id == baseArticle.id) r.copy(analysisLoading = false) else r }
                return@launch
            }
            val doc = withContext(Dispatchers.Default) {
                NewsTextAnalyzer.buildReaderDocument(
                    article = loaded,
                    engine = engineForLanguage(loaded.language)?.let { it.asNewsTextEngine() },
                    grammarMatcher = grammarMatcher,
                    sourceLevel = loaded.level,
                )
            }
            val after = _reader.value
            if (after != null && after.article.id == baseArticle.id) {
                _reader.value = after.copy(document = doc, analysisLoading = false)
            }
        }
    }

    /** Retry the article page fetch (keeps any cached body visible). */
    fun retryArticle() {
        val cur = _reader.value ?: return
        val articleId = cur.article.id
        _reader.value = cur.copy(articleError = null, loadingArticle = !cur.article.hasBody)
        if (cur.document == null) loadReaderArticle(cur.article, forceRefresh = true)
        else viewModelScope.launch {
            readerJob?.cancel()
            val result = repo.loadArticle(cur.article, forceRefresh = true)
            applySnapshot(repo.snapshot(), _state.value.sources)
            val latest = _reader.value
            if (latest != null && latest.article.id == articleId) {
                _reader.value = latest.copy(
                    article = if (result.article.hasBody) result.article else latest.article,
                    loadingArticle = false,
                    articleError = result.error,
                    fromCache = result.fromCache,
                    stale = result.stale,
                    offlineReady = result.article.saved && result.article.hasBody,
                )
            }
        }
    }

    fun closeReader() {
        speechGeneration++
        speechJob?.cancel()
        speechJob = null
        tts.stop()
        readerJob?.cancel()
        translationJob?.cancel()
        cancelSentenceJobs()
        lookupJob?.cancel()
        _reader.value = null
        viewModelScope.launch {
            applySnapshot(repo.snapshot(), _state.value.sources)
            refreshOfflineInfo()
        }
    }

    // -------------------------------------------------------- reader controls

    fun changeFontSize(delta: Int) {
        val current = _reader.value ?: return
        val next = (current.fontSizeStep + delta).coerceIn(0, 4)
        readerSettings.fontSizeStep = next
        _reader.update { it?.copy(fontSizeStep = next) }
    }

    /** Toggle furigana/pinyin; the choice is remembered per language across articles and restarts. */
    fun toggleReadings() {
        val current = _reader.value ?: return
        if (!NewsReaderSettings.supportsReadings(current.article.language)) return
        val next = !current.showReadings
        readerSettings.setShowReadings(current.article.language, next)
        _reader.update { it?.copy(showReadings = next) }
    }

    /** Toggle spacing between word boxes; remembered per language like [toggleReadings]. */
    fun toggleWordSpacing() {
        val current = _reader.value ?: return
        val next = !current.wordSpacing
        readerSettings.setWordSpacing(current.article.language, next)
        _reader.update { it?.copy(wordSpacing = next) }
    }

    /** Save/bookmark toggle inside the reader. */
    fun toggleReaderBookmark() {
        val cur = _reader.value ?: return
        val articleId = cur.article.id
        viewModelScope.launch {
            val updated = repo.toggleSaved(cur.article)
            applySnapshot(repo.snapshot(), _state.value.sources)
            refreshOfflineInfo()
            _reader.update { r ->
                if (r == null || r.article.id != articleId) return@update r
                r.copy(
                    article = r.article.copy(
                        saved = updated.saved,
                        savedAt = updated.savedAt,
                        paragraphs = if (r.article.paragraphs.isEmpty()) updated.paragraphs else r.article.paragraphs,
                        bodyHtml = if (r.article.bodyHtml.isBlank()) updated.bodyHtml else r.article.bodyHtml,
                    ),
                    offlineReady = updated.saved && (r.article.hasBody || updated.hasBody),
                )
            }
        }
    }

    /** Explicit save + download for offline from the reader toolbar. */
    fun downloadCurrentArticle() {
        val cur = _reader.value ?: return
        if (cur.downloadingOffline) return
        val articleId = cur.article.id
        _reader.value = cur.copy(downloadingOffline = true)
        viewModelScope.launch {
            val result = repo.downloadArticleForOffline(cur.article)
            applySnapshot(repo.snapshot(), _state.value.sources)
            refreshOfflineInfo()
            val downloaded = result.article
            val stored = _state.value.saved.firstOrNull { it.id == articleId }
            val hasBody = downloaded.hasBody || stored?.hasBody == true
            val saved = stored?.saved ?: downloaded.saved
            val ready = saved && hasBody
            val needsDocument = _reader.value?.let { r ->
                r.article.id == articleId && r.document == null && downloaded.hasBody
            } == true
            _reader.update { r ->
                if (r == null || r.article.id != articleId) return@update r
                // Use the freshly downloaded article (paragraphs/bodyHtml) so
                // the reader shows the body immediately instead of keeping the
                // old headline-only copy. A stale error banner is cleared once
                // a readable body exists.
                val merged = (if (downloaded.hasBody) downloaded else r.article).copy(
                    saved = saved,
                    savedAt = stored?.savedAt ?: downloaded.savedAt,
                    read = true,
                )
                r.copy(
                    downloadingOffline = false,
                    loadingArticle = if (downloaded.hasBody) false else r.loadingArticle,
                    analysisLoading = if (needsDocument) true else r.analysisLoading,
                    articleError = if (result.error != null && !hasBody) result.error else null,
                    article = merged,
                    offlineReady = ready,
                )
            }
            if (needsDocument) loadReaderArticle(downloaded, forceRefresh = false)
        }
    }

    // ------------------------------------------------------------ translation

    /**
     * Tap the 訳 chip: translate a sentence, or hide it if it is already
     * shown or loading. A failed or hidden translation retries on the next
     * tap, and hiding a loading one cancels its job so it cannot reappear
     * when the answer arrives later.
     */
    fun toggleSentenceTranslation(sentence: ReaderSentence) {
        val cur = _reader.value ?: return
        val key = sentenceKey(cur.article.id, sentence.index)
        when (cur.translations[sentence.index]) {
            is SentenceTranslationUi.Done -> {
                sentenceJobs.remove(key)?.cancel()
                _reader.update { it?.copy(translations = it.translations - sentence.index) }
            }
            is SentenceTranslationUi.Loading -> {
                sentenceJobs.remove(key)?.cancel()
                _reader.update { it?.copy(translations = it.translations - sentence.index) }
            }
            is SentenceTranslationUi.Failed, null -> translateOne(sentence)
        }
    }

    private fun sentenceKey(articleId: String, index: Int) = "$articleId:$index"

    private fun cancelSentenceJobs() {
        sentenceJobs.values.forEach { it.cancel() }
        sentenceJobs.clear()
    }

    private fun translateOne(sentence: ReaderSentence) {
        val cur = _reader.value ?: return
        val articleId = cur.article.id
        val key = sentenceKey(articleId, sentence.index)
        sentenceJobs.remove(key)?.cancel()
        val source = articleLang(cur.article.language)
        val target = prefs.targetLang
        _reader.update { it?.copy(translations = it.translations + (sentence.index to SentenceTranslationUi.Loading)) }
        val job = viewModelScope.launch {
            val state = try {
                val translated = translator.translate(sentence.text, source, target).trim()
                if (translated.isBlank()) SentenceTranslationUi.Failed else SentenceTranslationUi.Done(translated)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                SentenceTranslationUi.Failed
            }
            // A translator may ignore cancellation and still return after the
            // learner hid this sentence (or started a new attempt). Never let
            // that stale result overwrite the current state.
            if (!isActive) return@launch
            _reader.update { r ->
                if (r == null || r.article.id != articleId) return@update r
                if (r.translations[sentence.index] !is SentenceTranslationUi.Loading) return@update r
                r.copy(translations = r.translations + (sentence.index to state))
            }
        }
        sentenceJobs[key] = job
        job.invokeOnCompletion {
            if (sentenceJobs[key] === job) sentenceJobs.remove(key)
        }
    }

    /**
     * Toolbar "Translate" toggle: on translates every sentence in order
     * (offline/on-device through [translator]); off hides and clears them.
     */
    fun toggleAllTranslations() {
        val cur = _reader.value ?: return
        val doc = cur.document ?: return
        if (cur.showAllTranslations) {
            translationJob?.cancel()
            cancelSentenceJobs()
            _reader.update { it?.copy(showAllTranslations = false, translations = emptyMap()) }
            return
        }
        _reader.update { it?.copy(showAllTranslations = true) }
        val articleId = cur.article.id
        val source = articleLang(cur.article.language)
        val target = prefs.targetLang
        translationJob?.cancel()
        translationJob = viewModelScope.launch {
            for (sentence in doc.sentences) {
                val live = _reader.value ?: break
                if (live.article.id != articleId || !live.showAllTranslations) break
                val existing = live.translations[sentence.index]
                if (existing is SentenceTranslationUi.Done || existing is SentenceTranslationUi.Loading) continue
                _reader.update { it?.copy(translations = it.translations + (sentence.index to SentenceTranslationUi.Loading)) }
                val state = try {
                    val translated = translator.translate(sentence.text, source, target).trim()
                    if (translated.isBlank()) SentenceTranslationUi.Failed else SentenceTranslationUi.Done(translated)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    SentenceTranslationUi.Failed
                }
                if (!isActive) break
                val after = _reader.value
                if (after == null || after.article.id != articleId || !after.showAllTranslations) break
                if (after.translations[sentence.index] !is SentenceTranslationUi.Loading) continue
                _reader.value = after.copy(translations = after.translations + (sentence.index to state))
            }
        }
    }

    // ------------------------------------------------------------- word tools

    /** Tap a word box: dictionary lookup through the app's shared word pipeline. */
    fun onWordTap(token: ReaderToken, sentence: String) {
        if (!token.isWord) return
        val cur = _reader.value ?: return
        if (prefs.readSentenceOnTap) speakSentenceOnTap(sentence)
        lookupJob?.cancel()
        val lookupId = ++lastLookupId
        val articleId = cur.article.id
        val form = token.lookupForm.ifBlank { token.surface }
        // Re-read the state after speakSentenceOnTap: the single-sentence
        // read sets activeSentence/activeWordToken/speech synchronously, and
        // copying the pre-speech snapshot here would wipe that highlight out.
        val latest = _reader.value?.takeIf { it.article.id == articleId } ?: cur
        _reader.value = latest.copy(
            wordCard = WordCardUi(token = token, sentence = sentence, loading = true, word = token.surface.ifBlank { form }),
            vocabOpen = false,
        )
        lookupJob = viewModelScope.launch {
            val card = try {
                // Surrounding sentence text lets a numeric token split from
                // its counter ("3" in 3日, "47" in 47分) merge with it before
                // the built-in number/counter definitions are synthesized.
                val (contextBefore, contextAfter) =
                    WordPopupLogic.contextAround(sentence, token.surface)
                val resolved = SourceWordLookup.resolve(
                    appCtx = appContext,
                    lookupForm = form,
                    reading = token.reading,
                    surface = token.surface,
                    tokenTags = token.inflections,
                    contextBefore = contextBefore,
                    contextAfter = contextAfter,
                    // Use the ARTICLE's language, not the app's current source
                    // pref: a Chinese news article must look up through the
                    // Chinese engine/dictionary even when the game language is JA.
                    sourceLangId = articleLang(cur.article.language),
                )
                val data = resolved.data
                val senses = data.senses.take(5).map { sense ->
                    val pos = sense.pos.joinToString(", ")
                    if (pos.isBlank()) sense.definition else "$pos: ${sense.definition}"
                }
                val word = data.word.ifBlank { resolved.word.ifBlank { form } }
                val sentenceGrammar = data.sentenceGrammar.map { "${it.pattern} (${it.level}) · ${it.meaning}" }
                val wordId = NewsIds.savedWordId(articleId, word)
                // A numeric synthesis (entry-less senses, e.g. tapping 3 in
                // 3日 → 3日) is a merged count expression, not a conjugated
                // form of the tapped digit; don't label the digit as one.
                val synthesizedNumeric = resolved.entry == null && data.senses.isNotEmpty()
                WordCardUi(
                    token = token,
                    sentence = sentence,
                    loading = false,
                    word = word,
                    reading = data.reading ?: resolved.reading.orEmpty(),
                    senses = senses,
                    inflectedFrom = token.surface.takeIf {
                        it.isNotBlank() && it != word && !synthesizedNumeric
                    },
                    sentenceGrammar = sentenceGrammar,
                    saved = _state.value.savedWords.any { it.id == wordId },
                    meaningForSave = senses.firstOrNull().orEmpty(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                WordCardUi(token = token, sentence = sentence, loading = false, lookupFailed = true, word = form)
            }
            val latest = _reader.value
            if (latest != null && latest.article.id == articleId && lookupId == lastLookupId) {
                _reader.value = latest.copy(wordCard = card)
            }
        }
    }

    fun dismissWordCard() {
        lookupJob?.cancel()
        _reader.update { it?.copy(wordCard = null) }
    }

    /** Save the word currently shown in the bottom card. */
    fun saveWordFromCard() {
        val cur = _reader.value ?: return
        val card = cur.wordCard ?: return
        if (card.loading || card.saved) return
        val article = cur.article
        val word = card.word.ifBlank { card.token.surface.ifBlank { card.token.lookupForm } }
        val saved = SavedWord(
            id = NewsIds.savedWordId(article.id, word),
            word = word,
            reading = card.reading,
            meaning = card.meaningForSave,
            sentence = card.sentence,
            articleId = article.id,
            articleTitle = article.title,
            articleUrl = article.url,
            language = article.language,
            savedAt = System.currentTimeMillis(),
        )
        viewModelScope.launch {
            repo.saveWord(saved)
            applySnapshot(repo.snapshot(), _state.value.sources)
            refreshOfflineInfo()
            _reader.update { r ->
                val wc = r?.wordCard
                if (r == null || wc == null) return@update r
                if (wc.token == card.token && wc.sentence == card.sentence) r.copy(wordCard = wc.copy(saved = true)) else r
            }
        }
    }

    /** Save a vocabulary-sheet candidate (best-effort definition lookup first). */
    fun saveVocabularyCandidate(candidate: VocabCandidate) {
        val cur = _reader.value ?: return
        val article = cur.article
        val word = candidate.lemma.ifBlank { candidate.surface }
        val wordId = NewsIds.savedWordId(article.id, word)
        if (_state.value.savedWords.any { it.id == wordId }) return
        // Keep the sentence where the learner met the word, so the Words
        // tab and exported Anki cards carry real context instead of blank.
        val exampleSentence = cur.document?.sentences?.firstOrNull { sentence ->
            sentence.text.contains(candidate.surface) || sentence.text.contains(word)
        }?.text.orEmpty()
        viewModelScope.launch {
            var meaning = ""
            var reading = candidate.reading
            try {
                val resolved = SourceWordLookup.resolve(
                    appCtx = appContext,
                    lookupForm = word,
                    reading = candidate.reading,
                    surface = candidate.surface,
                    sourceLangId = articleLang(article.language),
                )
                meaning = resolved.data.senses.take(2).joinToString("; ") { it.definition }
                if (reading.isBlank()) reading = resolved.data.reading ?: resolved.reading.orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Saved without a definition; the learner can look it up later.
            }
            repo.saveWord(
                SavedWord(
                    id = wordId,
                    word = word,
                    reading = reading,
                    meaning = meaning,
                    sentence = exampleSentence,
                    articleId = article.id,
                    articleTitle = article.title,
                    articleUrl = article.url,
                    language = article.language,
                    savedAt = System.currentTimeMillis(),
                ),
            )
            applySnapshot(repo.snapshot(), _state.value.sources)
            refreshOfflineInfo()
        }
    }

    fun toggleVocabSheet() {
        _reader.update { r ->
            r?.copy(vocabOpen = !r.vocabOpen, wordCard = if (!r.vocabOpen) null else r.wordCard)
        }
    }

    fun closeVocabSheet() {
        _reader.update { it?.copy(vocabOpen = false) }
    }

    // --------------------------------------------------------------- read-aloud

    /**
     * Read-aloud toggle: starts from the highlighted sentence (or the first),
     * pauses while playing, resumes while paused. One utterance per sentence
     * gives the follow-along highlight.
     */
    fun toggleSpeech() {
        val cur = _reader.value ?: return
        when (cur.speech.status) {
            SpeechStatus.PLAYING -> pauseSpeech()
            SpeechStatus.PAUSED -> startSpeechFrom(cur.activeSentence ?: 0)
            else -> startSpeechFrom(cur.activeSentence ?: 0)
        }
    }

    /**
     * Tap-sentence-to-play: start (or seek) read-aloud from [sentenceIndex].
     * Cancels any current utterance and restarts the follow highlight at that
     * sentence; TTS range data rebuilds the word highlight as it speaks.
     */
    fun playFromSentence(sentenceIndex: Int) {
        startSpeechFrom(sentenceIndex)
    }

    /**
     * Read just the tapped sentence aloud once (the "Read sentence on tap"
     * default-on behavior). It keeps the same karaoke highlight as full
     * playback but stops after this one sentence instead of continuing the
     * whole article while the learner is reading the lookup card.
     */
    fun speakSentenceOnTap(sentenceText: String) {
        val cur = _reader.value ?: return
        val text = sentenceText.trim()
        if (text.isEmpty()) return
        val sentences = cur.document?.sentences.orEmpty()
        val index = sentences.indexOfFirst { it.text.trim() == text }
        val sentence = sentences.getOrNull(index)
        val articleId = cur.article.id
        val lang = articleLang(cur.article.language)
        val rate = cur.speech.rate
        val gen = ++speechGeneration
        speechJob?.cancel()
        speechJob = null
        tts.stop()
        _reader.value = cur.copy(
            activeSentence = sentence?.index,
            activeWordToken = null,
            speech = cur.speech.copy(status = SpeechStatus.PLAYING),
        )
        speechJob = viewModelScope.launch {
            val textMap = sentence?.let { KaraokeTextMap.of(it) }
            val onRange: (Int, Int) -> Unit = { rangeStart, rangeEnd ->
                if (gen == speechGeneration && sentence != null && textMap != null) {
                    val spokenWord = textMap.wordTokenAt(rangeStart, rangeEnd)
                    if (spokenWord != null) {
                        _reader.update { r ->
                            if (r != null && r.article.id == articleId && r.activeSentence == sentence.index) {
                                r.copy(activeWordToken = spokenWord)
                            } else {
                                r
                            }
                        }
                    }
                }
            }
            val outcome = tts.speak(sentence?.text ?: text, lang, rate, onRange)
            if (gen != speechGeneration) return@launch
            val live = _reader.value
            if (live != null && live.article.id == articleId) {
                val status = when (outcome) {
                    NewsTtsOutcome.Spoken -> SpeechStatus.IDLE
                    NewsTtsOutcome.Unavailable, NewsTtsOutcome.LanguageUnsupported -> SpeechStatus.UNAVAILABLE
                    NewsTtsOutcome.Error -> SpeechStatus.ERROR
                }
                _reader.value = live.copy(
                    activeSentence = null,
                    activeWordToken = null,
                    speech = live.speech.copy(status = status),
                )
            }
        }
    }

    fun stopSpeech() {
        val cur = _reader.value ?: return
        speechGeneration++
        speechJob?.cancel()
        speechJob = null
        tts.stop()
        _reader.value = cur.copy(
            activeSentence = null,
            activeWordToken = null,
            speech = cur.speech.copy(status = SpeechStatus.IDLE),
        )
    }

    /** Cycle playback speed: 1.0x -> 0.85x -> 0.7x -> 1.25x. Restarts the current sentence. */
    fun cycleSpeechRate() {
        val cur = _reader.value ?: return
        val rates = listOf(1.0f, 0.85f, 0.7f, 1.25f)
        val index = rates.indexOfFirst { kotlin.math.abs(it - cur.speech.rate) < 0.001f }.let { if (it < 0) 0 else it }
        val next = rates[(index + 1) % rates.size]
        if (cur.speech.status == SpeechStatus.PLAYING) {
            // Restart the active sentence immediately at the new speed.
            val resumeAt = cur.activeSentence
            speechGeneration++
            speechJob?.cancel()
            speechJob = null
            tts.stop()
            _reader.update { it?.copy(speech = it.speech.copy(rate = next)) }
            if (resumeAt != null) startSpeechFrom(resumeAt)
        } else {
            // Paused/idle: just remember the new speed. Never start speaking
            // from a paused state when the learner only changed speed.
            _reader.update { it?.copy(speech = it.speech.copy(rate = next)) }
        }
    }

    fun dismissSpeechMessage() {
        _reader.update { r ->
            r?.let {
                if (it.speech.status == SpeechStatus.UNAVAILABLE || it.speech.status == SpeechStatus.ERROR) {
                    it.copy(speech = it.speech.copy(status = SpeechStatus.IDLE))
                } else {
                    it
                }
            }
        }
    }

    private fun pauseSpeech() {
        val cur = _reader.value ?: return
        if (cur.speech.status != SpeechStatus.PLAYING) return
        speechGeneration++
        speechJob?.cancel()
        speechJob = null
        tts.stop()
        _reader.update { it?.copy(speech = it.speech.copy(status = SpeechStatus.PAUSED)) }
    }

    private fun startSpeechFrom(index: Int) {
        val cur = _reader.value ?: return
        val sentences = cur.document?.sentences ?: return
        if (sentences.isEmpty()) return
        val start = index.coerceIn(0, sentences.size - 1)
        val gen = ++speechGeneration
        speechJob?.cancel()
        tts.stop()
        val articleId = cur.article.id
        val lang = articleLang(cur.article.language)
        val rate = cur.speech.rate
        _reader.value = cur.copy(
            activeSentence = start,
            activeWordToken = null,
            speech = cur.speech.copy(status = SpeechStatus.PLAYING),
        )
        speechJob = viewModelScope.launch {
            for (i in start until sentences.size) {
                if (gen != speechGeneration) return@launch
                val live = _reader.value
                if (live == null || live.article.id != articleId) return@launch
                _reader.value = live.copy(
                    activeSentence = i,
                    activeWordToken = null,
                    speech = live.speech.copy(status = SpeechStatus.PLAYING),
                )
                val sentence = sentences[i]
                val textMap = KaraokeTextMap.of(sentence)
                // Word-level karaoke: onRangeStart character ranges are mapped
                // onto the sentence's word tokens. A null mapping (punctuation
                // or no word tokens) leaves the sentence-level highlight only.
                val onRange: (Int, Int) -> Unit = { rangeStart, rangeEnd ->
                    if (gen == speechGeneration) {
                        val spokenWord = textMap.wordTokenAt(rangeStart, rangeEnd)
                        if (spokenWord != null) {
                            _reader.update { r ->
                                if (r != null && r.article.id == articleId && r.activeSentence == i) {
                                    r.copy(activeWordToken = spokenWord)
                                } else {
                                    r
                                }
                            }
                        }
                    }
                }
                val outcome = tts.speak(sentence.text, lang, rate, onRange)
                if (gen != speechGeneration) return@launch
                when (outcome) {
                    NewsTtsOutcome.Spoken -> Unit
                    NewsTtsOutcome.Unavailable, NewsTtsOutcome.LanguageUnsupported -> {
                        _reader.update { r ->
                            if (r != null && r.article.id == articleId) r.copy(speech = r.speech.copy(status = SpeechStatus.UNAVAILABLE)) else r
                        }
                        return@launch
                    }
                    NewsTtsOutcome.Error -> {
                        _reader.update { r ->
                            if (r != null && r.article.id == articleId) r.copy(speech = r.speech.copy(status = SpeechStatus.ERROR)) else r
                        }
                        return@launch
                    }
                }
            }
            if (gen == speechGeneration) {
                _reader.update { r ->
                    if (r != null && r.article.id == articleId) {
                        r.copy(
                            activeSentence = null,
                            activeWordToken = null,
                            speech = r.speech.copy(status = SpeechStatus.IDLE),
                        )
                    } else {
                        r
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- progress

    /**
     * Called by the reader list when a paragraph becomes visible: stores how
     * far the learner has read so cards can show "Continue reading".
     */
    fun onParagraphVisible(paragraphIndex: Int) {
        val cur = _reader.value ?: return
        val doc = cur.document ?: return
        if (paragraphIndex == lastProgressParagraph) return
        val paragraph = doc.paragraphs.getOrNull(paragraphIndex) ?: return
        val lastSentence = paragraph.sentences.lastOrNull()?.index ?: return
        lastProgressParagraph = paragraphIndex
        val article = cur.article
        viewModelScope.launch {
            val changed = repo.updateProgress(article, lastSentence, doc.totalSentences)
            if (changed) {
                val progress = repo.snapshot().progress
                _state.update { it.copy(progress = progress) }
            }
        }
    }

    override fun onCleared() {
        speechGeneration++
        speechJob?.cancel()
        tts.stop()
        tts.release()
        super.onCleared()
    }

    // ------------------------------------------------------------------ helpers

    private fun applySnapshot(snapshot: NewsSnapshot, sources: List<NewsSource>) {
        _state.update { s ->
            val ids = sources.mapTo(HashSet()) { it.id }
            s.copy(
                sources = sources,
                customSources = snapshot.customSources,
                saved = snapshot.saved,
                history = snapshot.history,
                savedWords = snapshot.words,
                progress = snapshot.progress,
                noticeAcknowledged = snapshot.noticeAcknowledged,
                selectedSourceId = s.selectedSourceId?.takeIf { it in ids },
                articlesBySource = s.articlesBySource.mapValues { (_, list) -> list.map { snapshot.applyTo(it) } },
            )
        }
    }

    /**
     * Engine for the article's language, when the app has a language engine
     * for it and its pack is installed. Chinese still needs its shared ZH
     * pack for either variant; Thai uses the TH pack's dictionary segmenter;
     * other languages without an engine fall back to the plain/regex reader.
     * Both Chinese variants (including zh-TW/zh-HK/zh-MO) resolve to the right
     * tokenizer/hint variant.
     */
    private fun engineForLanguage(language: String): SourceLanguageEngine? {
        val id = when (NewsLanguages.sourceLangId(language)) {
            SourceLangId.JA -> SourceLangId.JA
            SourceLangId.ZH -> SourceLangId.ZH
            SourceLangId.ZH_HANT -> SourceLangId.ZH_HANT
            SourceLangId.KO -> SourceLangId.KO
            SourceLangId.TH -> SourceLangId.TH
            else -> return null
        }
        return try {
            if (!LanguagePackStore.isInstalled(appContext, id.packId)) null else SourceLanguageEngines.get(appContext, id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Article source-language id for translation, lookup and speech. */
    private fun articleLang(language: String): SourceLangId =
        NewsLanguages.sourceLangId(language) ?: SourceLangId.JA
}

// ------------------------------------------------------------ derived lists

/**
 * State after adding a custom feed: select it on Today, and clear every
 * leftover filter (date, page, search) that would hide the new feed's
 * articles and look like an empty feed.
 */
fun NewsUiState.selectNewCustomSource(sourceId: String): NewsUiState = copy(
    selectedSourceId = sourceId,
    section = NewsSection.TODAY,
    searchQuery = "",
    selectedDateEpochDay = null,
    feedPage = 0,
)

/** State after removing a custom feed and its cached articles. */
fun NewsUiState.afterCustomSourceRemoved(
    sourceId: String,
    wasSelected: Boolean = selectedSourceId == sourceId,
): NewsUiState = copy(
    selectedSourceId = if (wasSelected) null else selectedSourceId,
    searchQuery = if (wasSelected) "" else searchQuery,
    selectedDateEpochDay = if (wasSelected) null else selectedDateEpochDay,
    feedPage = if (wasSelected) 0 else feedPage,
    articlesBySource = articlesBySource - sourceId,
    syncBySource = syncBySource - sourceId,
)

private fun NewsUiState.matchesSearch(article: NewsArticle): Boolean =
    NewsSearch.matchesArticle(article, searchQuery)

/** Articles of the selected source(s) (or all sources), newest first, before search/date filters. */
fun NewsUiState.feedArticles(): List<NewsArticle> {
    val seen = HashSet<String>()
    val out = ArrayList<NewsArticle>()
    for (source in sources) {
        if (selectedSourceId != null && source.id != selectedSourceId) continue
        for (article in articlesBySource[source.id].orEmpty()) {
            if (seen.add(article.id)) out.add(article)
        }
    }
    return out.sortedWith(compareByDescending<NewsArticle> { it.publishedAt ?: Long.MIN_VALUE })
}

/**
 * Local dates that currently have articles in the selected source(s) after
 * the active search query, newest first. The date picker therefore never
 * offers a day that would show an empty list under the current search.
 */
fun NewsUiState.todayDateEpochDays(zone: ZoneId = ZoneId.systemDefault()): List<Long> =
    NewsFeedDates.availableEpochDays(feedArticles().filter { matchesSearch(it) }, zone)

/**
 * Today's feed for the selected source (or all sources), filtered by search
 * and the timezone-local date filter, newest first.
 */
fun NewsUiState.todayList(zone: ZoneId = ZoneId.systemDefault()): List<NewsArticle> =
    NewsFeedDates.filterByEpochDay(feedArticles().filter { matchesSearch(it) }, selectedDateEpochDay, zone)

fun NewsUiState.savedList(): List<NewsArticle> =
    saved.filter { (selectedSourceId == null || it.sourceId == selectedSourceId) && matchesSearch(it) }

fun NewsUiState.historyList(): List<NewsArticle> =
    history.filter { (selectedSourceId == null || it.sourceId == selectedSourceId) && matchesSearch(it) }

fun NewsUiState.wordList(): List<SavedWord> {
    if (searchQuery.isBlank()) return savedWords
    return savedWords.filter { NewsSearch.matchesWord(it, searchQuery) }
}

/** The most recently touched unfinished article, for the "Continue reading" card. */
fun NewsUiState.continueReading(): Pair<NewsArticle, ArticleProgress>? {
    if (progress.isEmpty()) return null
    val candidates = (saved + feedArticles() + history).distinctBy { it.id }.associateBy { it.id }
    return progress.entries
        .filter { it.value.started && !it.value.finished && candidates.containsKey(it.key) }
        .maxByOrNull { it.value.updatedAt }
        ?.let { entry -> candidates[entry.key]?.let { it to entry.value } }
}

fun NewsUiState.latestUpdated(): Long? = syncBySource.values.mapNotNull { it.lastUpdated }.maxOrNull()

/**
 * Sync error that warrants the global offline notice. The selected source's
 * own error always shows; on "All sources" only show when every feed failed
 * (truly offline), so one broken custom feed does not claim the whole reader
 * is offline while other feeds are fresh.
 */
fun NewsUiState.syncError(): String? {
    selectedSourceId?.let { id ->
        val s = syncBySource[id]
        if (s != null) return s.error?.takeIf { !s.loading }
    }
    val failed = sources.mapNotNull { source ->
        syncBySource[source.id]?.takeIf { !it.loading && it.error != null }
    }
    if (failed.isEmpty()) return null
    val anyOk = sources.any { source ->
        syncBySource[source.id]?.let { !it.loading && it.error == null } == true
    }
    return if (anyOk) null else failed.first().error
}

fun NewsUiState.syncLoading(): Boolean = refreshing || syncBySource.values.any { it.loading }

fun NewsUiState.staleSources(): List<NewsSource> =
    sources.filter { source -> syncBySource[source.id]?.let { it.stale || it.error != null } == true }

/**
 * Feeds with a usable synced list: a feed that just failed (even when an
 * older cached `lastUpdated` exists) is not counted as ready, so the header
 * and the offline notice never contradict each other.
 */
fun NewsUiState.syncedSourceCount(): Int = sources.count { source ->
    val sync = syncBySource[source.id] ?: return@count false
    sync.lastUpdated != null && sync.error == null
}

/** Articles read since local midnight, from read history. */
fun countReadToday(history: List<NewsArticle>, now: Long = System.currentTimeMillis()): Int {
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return history.count { article ->
        val readAt = article.readAt ?: return@count false
        Instant.ofEpochMilli(readAt).atZone(zone).toLocalDate() == today
    }
}
