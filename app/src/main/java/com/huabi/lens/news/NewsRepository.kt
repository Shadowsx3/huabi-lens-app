package com.huabi.lens.news

import android.content.Context
import com.huabi.lens.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Local-first store and loader for the daily news section.
 *
 * Cache layout under `filesDir/news_cache`:
 *  - `lists/<sourceId>.json`   feed lists with their fetch time (TTL [listTtlMs], default 30 min)
 *  - `articles/<articleId>.json` full article bodies (TTL [articleTtlMs], default 7 days,
 *    permanent while bookmarked)
 *  - `state.json`              bookmarks, read history, saved words, progress, custom feeds,
 *    first-use notice flag
 *
 * Network use is explicit: [refreshFeed]/[refreshFeeds] on opening News,
 * pressing Refresh, pull-to-refresh style triggers or the app-start hook;
 * [loadArticle] when the reader opens/retries an article. Offline loads fall
 * back to cache and report [NewsFeedResult.error]/[NewsArticleResult.error]
 * alongside the cached content. [loadCachedFeed] never touches the network.
 *
 * The repository has no Android dependencies beyond [open]'s Context lookup,
 * so JVM tests drive it with a fake [NewsFetcher] and a temporary directory.
 */
class NewsRepository(
    private val fetcher: NewsFetcher,
    cacheDir: File,
    private val builtInSources: List<NewsSource> = NewsSources.defaults,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val listTtlMs: Long = DEFAULT_LIST_TTL_MS,
    private val articleTtlMs: Long = DEFAULT_ARTICLE_TTL_MS,
    private val maxArticlesPerFeed: Int = MAX_ARTICLES_PER_FEED,
) {
    private val rootDir: File = cacheDir
    private val listsDir = File(rootDir, "lists")
    private val articlesDir = File(rootDir, "articles")
    private val stateFile = File(rootDir, "state.json")
    private val stateMutex = Mutex()

    private data class CachedFeed(
        val sourceId: String,
        val fetchedAt: Long,
        val articles: List<NewsArticle>,
    )

    private data class RepoState(
        val bookmarks: LinkedHashMap<String, NewsArticle> = LinkedHashMap(),
        val history: LinkedHashMap<String, NewsArticle> = LinkedHashMap(),
        val words: LinkedHashMap<String, SavedWord> = LinkedHashMap(),
        val progress: LinkedHashMap<String, ArticleProgress> = LinkedHashMap(),
        val customSources: List<NewsSource> = emptyList(),
        val noticeAcknowledged: Boolean = false,
    )

    // ---------------------------------------------------------------- sources

    /** Built-in feeds followed by user-added feeds, in display order. */
    suspend fun sources(): List<NewsSource> = withContext(Dispatchers.IO) {
        builtInSources + readState().customSources
    }

    /**
     * Add a custom RSS/Atom feed. The URL must be http(s); adding the same URL
     * twice returns the existing source. [language] is the feed's content
     * language ("ja", "zh", "zh-Hant", "en", ...); it drives the reader's
     * tokenizer/pinyin hints, dictionary lookup and TTS. The returned source's
     * feed is not fetched here: the caller refreshes it explicitly.
     */
    suspend fun addCustomSource(
        name: String,
        url: String,
        language: String = "ja",
    ): NewsSource {
        val trimmedUrl = url.trim()
        when (NewsFeedUrlRules.urlProblem(trimmedUrl)) {
            NewsFeedUrlRules.UrlProblem.INVALID ->
                throw IllegalArgumentException("Feed URL must start with http:// or https://")
            NewsFeedUrlRules.UrlProblem.INSECURE_PUBLIC ->
                throw IllegalArgumentException("Public feed URLs must use https://; http:// is only for a local or LAN address")
            null -> Unit
        }
        val id = NewsIds.customSourceId(trimmedUrl)
        val cleanName = name.trim().ifBlank {
            trimmedUrl.removePrefix("https://").removePrefix("http://").substringBefore('/').take(40)
        }
        return mutateState { state ->
            val existing = state.customSources.firstOrNull { it.url == trimmedUrl || it.id == id }
            if (existing != null) {
                state to existing
            } else {
                val canonicalLanguage = NewsLanguages.canonical(language)
                val source = NewsSources.customSource(
                    id = id,
                    name = cleanName,
                    url = trimmedUrl,
                    language = canonicalLanguage,
                    level = NewsTextAnalyzer.defaultLevelFor(canonicalLanguage),
                )
                state.copy(customSources = state.customSources + source) to source
            }
        }
    }

    /** Remove a custom feed and its cached list. Bookmarks/history are kept. */
    suspend fun removeCustomSource(id: String) {
        mutateState { state ->
            if (state.customSources.none { it.id == id }) {
                state to Unit
            } else {
                state.copy(customSources = state.customSources.filterNot { it.id == id }) to Unit
            }
        }
        runCatching { listFile(id).delete() }
    }

    // ------------------------------------------------------------------ feeds

    /**
     * Read the cached feed list for [source] without any network call. Used
     * for instant offline paint (stale-while-revalidate) before [refreshFeed].
     */
    suspend fun loadCachedFeed(source: NewsSource): NewsFeedResult = withContext(Dispatchers.IO) {
        val cached = readFeedCache(source.id) ?: return@withContext NewsFeedResult(sourceId = source.id)
        val snapshot = readStateSnapshot()
        val now = clock()
        NewsFeedResult(
            sourceId = source.id,
            articles = cached.articles.map { snapshot.applyTo(normalizeArticleLevel(it, source.language)) },
            fromCache = true,
            stale = now < cached.fetchedAt || now - cached.fetchedAt > listTtlMs,
            fetchedAt = cached.fetchedAt,
        )
    }

    /**
     * Refresh one feed. With [force] false and a cache younger than
     * [listTtlMs], the cache is returned without touching the network. On a
     * network/parse failure the cached list is returned with [NewsFeedResult.stale]
     * true and [NewsFeedResult.error] set; with no cache the result is empty
     * and carries the error.
     */
    suspend fun refreshFeed(source: NewsSource, force: Boolean = true): NewsFeedResult = withContext(Dispatchers.IO) {
        val now = clock()
        val cached = readFeedCache(source.id)
        if (!force && cached != null && now >= cached.fetchedAt && now - cached.fetchedAt <= listTtlMs) {
            val snapshot = readStateSnapshot()
            return@withContext NewsFeedResult(
                sourceId = source.id,
                articles = cached.articles.map { snapshot.applyTo(normalizeArticleLevel(it, source.language)) },
                fromCache = true,
                stale = false,
                fetchedAt = cached.fetchedAt,
            )
        }
        try {
            val response = fetcher.fetch(source.url)
            val text = NewsCharset.decode(response.bytes, response.contentType)
            val parsed = when (source.kind) {
                NewsSourceKind.NHK_EASY -> {
                    if (NhkEasySession.looksLikeGateHtml(text)) throw NewsFetchException("NHK Easy session was rejected")
                    NhkEasyParser.parseList(text, source, now)
                        .take(maxOf(maxArticlesPerFeed, NhkEasyParser.MAX_ARTICLES))
                }
                NewsSourceKind.RSS -> FeedParser.parse(
                    xmlText = text,
                    source = source,
                    now = now,
                    baseUrl = response.finalUrl.ifBlank { source.url },
                ).articles.take(maxArticlesPerFeed)
            }
            if (parsed.isEmpty()) throw NewsFetchException("No articles found in feed")
            writeFeedCache(source.id, now, parsed)
            pruneArticlesLocked(now)
            val snapshot = readStateSnapshot()
            NewsFeedResult(
                sourceId = source.id,
                articles = parsed.map { snapshot.applyTo(normalizeArticleLevel(it, source.language)) },
                fromCache = false,
                stale = false,
                fetchedAt = now,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = e.message?.takeIf { it.isNotBlank() } ?: "Load failed"
            if (cached != null) {
                val snapshot = readStateSnapshot()
                NewsFeedResult(
                    sourceId = source.id,
                    articles = cached.articles.map { snapshot.applyTo(normalizeArticleLevel(it, source.language)) },
                    fromCache = true,
                    stale = true,
                    fetchedAt = cached.fetchedAt,
                    error = message,
                )
            } else {
                NewsFeedResult(sourceId = source.id, error = message)
            }
        }
    }

    /** Refresh several feeds concurrently; each result is independent. */
    suspend fun refreshFeeds(
        sources: List<NewsSource>? = null,
        force: Boolean = false,
    ): List<NewsFeedResult> = coroutineScope {
        val targets = sources ?: sources()
        targets.map { source -> async { refreshFeed(source, force) } }.awaitAll()
    }

    /**
     * Optional explicit prefetch of full article bodies (for example the first
     * few easy articles while the user is online). Never called from a
     * background scheduler; the home screen does not need it to list feeds.
     */
    suspend fun prefetch(articles: List<NewsArticle>, limit: Int = 2): List<NewsArticleResult> {
        val easy = articles.filter { it.isEasySource() }.take(limit.coerceAtLeast(0))
        return easy.map { loadArticle(it, forceRefresh = false) }
    }

    private fun NewsArticle.isEasySource(): Boolean {
        val source = builtInSources.firstOrNull { it.id == sourceId }
            ?: NewsSources.defaults.firstOrNull { it.id == sourceId }
        return source?.kind == NewsSourceKind.NHK_EASY || id.matches(EASY_ARTICLE_ID)
    }

    private val EASY_ARTICLE_ID = Regex("^(k[0-9A-Za-z]+|[0-9]{8}[0-9A-Za-z]+|ne[0-9A-Za-z]+)$")

    // --------------------------------------------------------------- articles

    /**
     * Load a full article body. NHK Easy pages are fetched and parsed; RSS/Atom
     * items already carry their description paragraphs and are returned
     * without a page fetch. Cached bodies are reused while younger than
     * [articleTtlMs] or while the article is bookmarked. Failures fall back to
     * any cached copy and set [NewsArticleResult.error].
     */
    suspend fun loadArticle(article: NewsArticle, forceRefresh: Boolean = false): NewsArticleResult = withContext(Dispatchers.IO) {
        val now = clock()
        val state = readState()
        val snapshot = snapshotOf(state)
        val cached = readArticleCache(article.id)
        val saved = state.bookmarks.containsKey(article.id)

        if (!isEasyArticle(article)) {
            // RSS/Atom articles carry their body in the feed description.
            // History entries store metadata only, so opening one from
            // History/Continue must recover the paragraphs from the feed list
            // cache instead of showing just the one-line summary.
            val feedCopy = if (article.paragraphs.isEmpty()) {
                readFeedCache(article.sourceId)?.articles?.firstOrNull { it.id == article.id && it.hasBody }
            } else {
                null
            }
            val base = if (feedCopy != null) mergeArticle(feedCopy, article) else article
            val chosen = cached?.let { mergeArticle(it, base) } ?: base
            val stale = cached != null && (now < cached.cachedAt || now - cached.cachedAt > articleTtlMs)
            return@withContext NewsArticleResult(snapshot.applyTo(chosen), fromCache = cached != null, stale = stale)
        }

        val cacheFresh = cached != null && now >= cached.cachedAt && now - cached.cachedAt <= articleTtlMs
        if (cached != null && !forceRefresh && (saved || cacheFresh)) {
            return@withContext NewsArticleResult(
                article = snapshot.applyTo(mergeArticle(cached, article)),
                fromCache = true,
                stale = !cacheFresh,
            )
        }

        try {
            val response = fetcher.fetch(article.url)
            val html = NewsCharset.decode(response.bytes, response.contentType)
            if (NhkEasySession.looksLikeGateHtml(html)) throw NewsFetchException("NHK Easy session was rejected")
            val parsed = NhkEasyParser.parseArticleHtml(
                html = html,
                baseArticle = article,
                fetchedAt = now,
                baseUrl = response.finalUrl.ifBlank { article.url },
            )
            writeArticleCache(parsed)
            if (saved) {
                mutateState { st ->
                    val existing = st.bookmarks[article.id]
                    if (existing == null) {
                        st to Unit
                    } else {
                        val bookmarks = LinkedHashMap(st.bookmarks)
                        bookmarks[article.id] = parsed.copy(
                            saved = true,
                            savedAt = existing.savedAt,
                            read = existing.read,
                            readAt = existing.readAt,
                        )
                        st.copy(bookmarks = bookmarks) to Unit
                    }
                }
            }
            val latest = readStateSnapshot()
            NewsArticleResult(article = latest.applyTo(parsed), fromCache = false, stale = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = e.message?.takeIf { it.isNotBlank() } ?: "Load failed"
            if (cached != null) {
                val stale = !(now >= cached.cachedAt && now - cached.cachedAt <= articleTtlMs)
                NewsArticleResult(
                    article = snapshot.applyTo(mergeArticle(cached, article)),
                    fromCache = true,
                    stale = stale,
                    error = message,
                )
            } else {
                NewsArticleResult(article = snapshot.applyTo(article), fromCache = false, stale = false, error = message)
            }
        }
    }

    private fun isEasyArticle(article: NewsArticle): Boolean {
        val source = builtInSources.firstOrNull { it.id == article.sourceId }
            ?: NewsSources.defaults.firstOrNull { it.id == article.sourceId }
        if (source != null) return source.kind == NewsSourceKind.NHK_EASY
        return article.id.matches(EASY_ARTICLE_ID)
    }

    /**
     * Keep Chinese articles on the HSK scale. Older caches and saved items
     * stored JLPT N-bands; those are mapped to the Chinese default instead of
     * being shown beside HSK grammar labels.
     */
    private fun normalizeArticleLevel(article: NewsArticle, sourceLanguage: String? = null): NewsArticle {
        val language = article.language.ifBlank { sourceLanguage.orEmpty() }
        if (NewsLanguages.isChinese(language)) {
            if (article.level.trim().uppercase().startsWith("HSK")) return article
            return article.copy(
                level = NewsTextAnalyzer.defaultLevelFor(language),
                levelIsEstimate = false,
            )
        }
        // Korean and Thai are graded on CEFR (A1-C2). Legacy caches/bookmarks
        // saved with a JLPT label ("N3", "N4", ...) are remapped to the CEFR
        // default so a cached card never shows an N-band on a Korean/Thai feed.
        if (NewsLanguages.isKorean(language) || NewsLanguages.isThai(language) || NewsLanguages.isEnglish(language)) {
            if (NewsLanguages.isCefrLevel(article.level)) return article
            return article.copy(
                level = NewsTextAnalyzer.defaultLevelFor(language),
                levelIsEstimate = false,
            )
        }
        return article
    }

    private fun normalizeSourceLevel(source: NewsSource): NewsSource {
        if (NewsLanguages.isChinese(source.language)) {
            if (source.level.trim().uppercase().startsWith("HSK")) return source
            return source.copy(level = NewsTextAnalyzer.defaultLevelFor(source.language))
        }
        if (NewsLanguages.isKorean(source.language) || NewsLanguages.isThai(source.language) || NewsLanguages.isEnglish(source.language)) {
            if (NewsLanguages.isCefrLevel(source.level)) return source
            return source.copy(level = NewsTextAnalyzer.defaultLevelFor(source.language))
        }
        return source
    }

    private fun mergeArticle(cached: NewsArticle, base: NewsArticle): NewsArticle = cached.copy(
        title = cached.title.ifBlank { base.title },
        sourceId = cached.sourceId.ifBlank { base.sourceId },
        sourceName = cached.sourceName.ifBlank { base.sourceName },
        url = cached.url.ifBlank { base.url },
        publishedAt = cached.publishedAt ?: base.publishedAt,
        summary = cached.summary.ifBlank { base.summary },
        bodyHtml = cached.bodyHtml.ifBlank { base.bodyHtml },
        paragraphs = cached.paragraphs.ifEmpty { base.paragraphs },
        imageUrls = cached.imageUrls.ifEmpty { base.imageUrls },
        thumbnailUrl = cached.thumbnailUrl ?: base.thumbnailUrl,
        level = cached.level.ifBlank { base.level },
        levelIsEstimate = cached.levelIsEstimate || base.levelIsEstimate,
        language = cached.language.ifBlank { base.language },
    )

    // ------------------------------------------------------------ user state

    /** Read the full local snapshot (bookmarks, history, words, progress, sources, notice). */
    suspend fun snapshot(): NewsSnapshot = withContext(Dispatchers.IO) { readStateSnapshot() }

    /**
     * Bookmark or unbookmark [article]. Saving stores the article as passed
     * (with its body if loaded) so it stays readable offline even after the
     * feed list expires; the saved time of an existing bookmark is kept.
     */
    suspend fun setSaved(article: NewsArticle, saved: Boolean, now: Long = clock()): NewsArticle {
        val updated = mutateState { st ->
            // Bookmarking an RSS article from History (or a card that only has
            // the headline) should keep its description body when the feed list
            // cache or article cache still has it. Runs inside the IO context
            // of mutateState so disk reads stay off the main thread.
            val enriched = if (saved && !article.hasBody && !isEasyArticle(article)) {
                val fromArticleCache = readArticleCache(article.id)?.takeIf { it.hasBody }
                val fromFeedCache = readFeedCache(article.sourceId)?.articles?.firstOrNull { it.id == article.id && it.hasBody }
                when {
                    fromArticleCache != null -> mergeArticle(fromArticleCache, article)
                    fromFeedCache != null -> mergeArticle(fromFeedCache, article)
                    else -> article
                }
            } else {
                article
            }
            val bookmarks = LinkedHashMap(st.bookmarks)
            val result: NewsArticle
            if (saved) {
                val savedAt = bookmarks[enriched.id]?.savedAt ?: now
                val historyEntry = st.history[enriched.id]
                result = enriched.copy(
                    saved = true,
                    savedAt = savedAt,
                    read = enriched.read || historyEntry != null,
                    readAt = enriched.readAt ?: historyEntry?.readAt,
                )
                bookmarks[enriched.id] = result
            } else {
                bookmarks.remove(enriched.id)
                result = enriched.copy(saved = false, savedAt = null)
            }
            st.copy(bookmarks = bookmarks) to result
        }
        // Removing a bookmark also drops its offline body copy so the user's
        // "remove download" action actually frees space.
        if (!saved) runCatching { articleFile(article.id).delete() }
        return snapshot().applyTo(updated)
    }

    suspend fun toggleSaved(article: NewsArticle, now: Long = clock()): NewsArticle {
        val isSaved = withContext(Dispatchers.IO) { readState().bookmarks.containsKey(article.id) }
        return setSaved(article, saved = !isSaved, now = now)
    }

    /**
     * Record that [article] was opened. The first read time is kept; history
     * stores article metadata (never the full body) so the Read tab works
     * offline without growing state.json.
     */
    suspend fun markRead(article: NewsArticle, now: Long = clock()) {
        mutateState { st ->
            val existing = st.history[article.id]
            val readAt = existing?.readAt ?: now
            val entry = article.copy(
                saved = st.bookmarks.containsKey(article.id),
                savedAt = st.bookmarks[article.id]?.savedAt,
                read = true,
                readAt = readAt,
                bodyHtml = "",
                paragraphs = emptyList(),
            )
            val history = LinkedHashMap(st.history)
            history[article.id] = entry
            val trimmed = if (history.size > MAX_HISTORY) {
                history.entries.sortedByDescending { it.value.readAt ?: 0L }.take(MAX_HISTORY)
                    .associateTo(LinkedHashMap()) { it.key to it.value }
            } else {
                history
            }
            st.copy(history = trimmed) to Unit
        }
    }

    /**
     * Save reading progress for [article]. Progress never moves backwards for
     * the same sentence count; returns true when a write happened.
     */
    suspend fun updateProgress(
        article: NewsArticle,
        sentenceIndex: Int,
        totalSentences: Int,
        now: Long = clock(),
    ): Boolean {
        if (totalSentences <= 0) return false
        val target = sentenceIndex.coerceIn(0, totalSentences - 1)
        return mutateState { st ->
            val existing = st.progress[article.id]
            if (existing != null && existing.totalSentences == totalSentences && existing.sentenceIndex >= target) {
                st to false
            } else {
                val mergedIndex = if (existing != null && existing.totalSentences == totalSentences) {
                    maxOf(existing.sentenceIndex, target)
                } else {
                    target
                }
                val progress = LinkedHashMap(st.progress)
                progress[article.id] = ArticleProgress(mergedIndex, totalSentences, now)
                st.copy(progress = progress) to true
            }
        }
    }

    /** Save (or enrich) a word from the reader. Returns true when newly added. */
    suspend fun saveWord(word: SavedWord): Boolean = mutateState { st ->
        val words = LinkedHashMap(st.words)
        val existing = words[word.id]
        val isNew = existing == null
        val stored = if (existing == null) {
            word
        } else {
            existing.copy(
                reading = word.reading.ifBlank { existing.reading },
                meaning = word.meaning.ifBlank { existing.meaning },
                sentence = word.sentence.ifBlank { existing.sentence },
                articleId = word.articleId.ifBlank { existing.articleId },
                articleTitle = word.articleTitle.ifBlank { existing.articleTitle },
                articleUrl = word.articleUrl.ifBlank { existing.articleUrl },
                savedAt = existing.savedAt,
            )
        }
        words[word.id] = stored
        st.copy(words = words) to isNew
    }

    suspend fun removeWord(wordId: String) {
        mutateState { st ->
            if (!st.words.containsKey(wordId)) {
                st to Unit
            } else {
                val words = LinkedHashMap(st.words)
                words.remove(wordId)
                st.copy(words = words) to Unit
            }
        }
    }

    /** Persist that the learner saw the first-use network notice. */
    suspend fun setNoticeAcknowledged(acknowledged: Boolean = true) {
        mutateState { st ->
            if (st.noticeAcknowledged == acknowledged) st to Unit else st.copy(noticeAcknowledged = acknowledged) to Unit
        }
    }

    // -------------------------------------------------------- offline library

    /**
     * Explicit "save and download for offline": fetch/cache the full article
     * body (when the source has one), bookmark it so it never expires, and
     * return the stored article. When the download fails and there is no
     * cached body, the article is not bookmarked and the error is returned.
     */
    suspend fun downloadArticleForOffline(article: NewsArticle): NewsArticleResult {
        val result = loadArticle(article, forceRefresh = false)
        if (result.error != null && !result.article.hasBody) return result
        val saved = setSaved(result.article, true)
        return result.copy(article = saved)
    }

    /**
     * Download full bodies for saved easy articles that were bookmarked from a
     * headline card and do not have their body cached yet. Runs sequentially
     * so it is friendly to the network and can be called from the Offline
     * manager without blocking the UI thread.
     */
    suspend fun downloadSavedForOffline(): OfflineDownloadReport {
        val snapshot = snapshot()
        var attempted = 0
        var downloaded = 0
        var failed = 0
        for (article in snapshot.saved) {
            if (article.hasBody || !isEasyArticle(article)) continue
            attempted++
            val result = loadArticle(article, forceRefresh = false)
            if (result.error == null && result.article.hasBody) {
                setSaved(result.article, true)
                downloaded++
            } else {
                failed++
            }
        }
        return OfflineDownloadReport(attempted = attempted, downloaded = downloaded, failed = failed)
    }

    /** Storage and offline-readiness summary for the Offline manager. */
    suspend fun offlineInfo(): OfflineInfo = withContext(Dispatchers.IO) {
        val state = readState()
        val feeds = listsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }.orEmpty()
        val articles = articlesDir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }.orEmpty()
        val articleNames = articles.mapTo(HashSet()) { it.name }
        // A saved article is offline-ready when its body cache file exists, or
        // (for RSS/Atom feeds) when its bookmark already carries the description
        // paragraphs and no page fetch is needed.
        val savedOfflineReady = state.bookmarks.values.count { article ->
            val fileReady = (NewsIds.safeFileName(article.id) + ".json") in articleNames
            fileReady || (article.hasBody && !isEasyArticle(article))
        }
        OfflineInfo(
            cachedFeeds = feeds.size,
            feedCacheBytes = feeds.sumOf { it.length() },
            cachedArticles = articles.size,
            articleCacheBytes = articles.sumOf { it.length() },
            savedArticles = state.bookmarks.size,
            savedArticlesWithBody = savedOfflineReady,
            savedWords = state.words.size,
        )
    }

    /**
     * Delete cached feed lists so every source is fetched again on the next
     * refresh. Bookmarks, history, words and downloaded bodies are kept.
     * Returns the number of feed cache files removed.
     */
    suspend fun clearFeedCache(): Int = withContext(Dispatchers.IO) {
        val files = listsDir.listFiles()?.filter { it.isFile && (it.name.endsWith(".json") || it.name.endsWith(".tmp")) }.orEmpty()
        var removed = 0
        for (file in files) if (file.delete()) removed++
        removed
    }

    /**
     * Delete cached article bodies. With [keepSaved] true (default) bodies of
     * bookmarked articles are kept; with false every cached body is removed
     * (bookmark metadata and saved words stay). Returns the files removed.
     */
    suspend fun clearArticleCache(keepSaved: Boolean = true): Int = withContext(Dispatchers.IO) {
        val keep = if (keepSaved) {
            readState().bookmarks.keys.mapTo(HashSet()) { NewsIds.safeFileName(it) + ".json" }
        } else {
            emptySet()
        }
        val files = articlesDir.listFiles()?.filter { it.isFile && (it.name.endsWith(".json") || it.name.endsWith(".tmp")) }.orEmpty()
        var removed = 0
        for (file in files) {
            if (file.name in keep) continue
            if (file.delete()) removed++
        }
        if (!keepSaved) {
            // The user asked to remove all downloaded reading content: strip
            // the body copy stored inside bookmark metadata as well. The
            // bookmarks themselves (title, source, url) stay in the Saved tab
            // and can be downloaded again.
            mutateState { st ->
                if (st.bookmarks.isEmpty()) {
                    st to Unit
                } else {
                    val bookmarks = LinkedHashMap<String, NewsArticle>()
                    for ((id, article) in st.bookmarks) {
                        bookmarks[id] = article.copy(bodyHtml = "", paragraphs = emptyList())
                    }
                    st.copy(bookmarks = bookmarks) to Unit
                }
            }
        }
        removed
    }

    /** Delete cached article bodies past [articleTtlMs] that are not bookmarked. */
    suspend fun pruneCache() {
        withContext(Dispatchers.IO) {
            stateMutex.withLock { pruneArticlesLocked(clock()) }
        }
    }

    // ------------------------------------------------------------ persistence

    private fun readFeedCache(sourceId: String): CachedFeed? {
        val file = listFile(sourceId)
        if (!file.isFile) return null
        return try {
            val map = NewsJson.parse(file.readText(Charsets.UTF_8)).jsonMap() ?: return null
            val fetchedAt = map.firstLong("fetchedAt") ?: 0L
            val articles = map["articles"]?.jsonList().orEmpty().mapNotNull { NewsCodec.articleFromMap(it.jsonMap()) }
            if (articles.isEmpty()) null else CachedFeed(map.firstString("sourceId") ?: sourceId, fetchedAt, articles)
        } catch (e: Exception) {
            null
        }
    }

    private fun writeFeedCache(sourceId: String, fetchedAt: Long, articles: List<NewsArticle>) {
        val payload = linkedMapOf<String, Any?>(
            "version" to 1,
            "sourceId" to sourceId,
            "fetchedAt" to fetchedAt,
            "articles" to articles.map { NewsCodec.articleToMap(it.clearedUserState()) },
        )
        atomicWrite(listFile(sourceId), NewsJson.stringify(payload))
    }

    private fun readArticleCache(articleId: String): NewsArticle? {
        val file = articleFile(articleId)
        if (!file.isFile) return null
        return try {
            val map = NewsJson.parse(file.readText(Charsets.UTF_8)).jsonMap() ?: return null
            NewsCodec.articleFromMap(map["article"]?.jsonMap())
        } catch (e: Exception) {
            null
        }
    }

    private fun writeArticleCache(article: NewsArticle) {
        val payload = linkedMapOf<String, Any?>(
            "version" to 1,
            "article" to NewsCodec.articleToMap(article.clearedUserState()),
        )
        atomicWrite(articleFile(article.id), NewsJson.stringify(payload))
    }

    private fun NewsArticle.clearedUserState(): NewsArticle = copy(saved = false, read = false, savedAt = null, readAt = null)

    private fun listFile(sourceId: String): File = File(listsDir, NewsIds.safeFileName(sourceId) + ".json")

    private fun articleFile(articleId: String): File = File(articlesDir, NewsIds.safeFileName(articleId) + ".json")

    private fun pruneArticlesLocked(now: Long) {
        try {
            val state = readState()
            val keep = state.bookmarks.keys.mapTo(HashSet()) { NewsIds.safeFileName(it) + ".json" }
            val files = articlesDir.listFiles() ?: return
            for (file in files) {
                if (!file.isFile) continue
                if (file.name in keep) continue
                val age = now - file.lastModified()
                if (file.name.endsWith(".tmp") && age > DAY_MS) {
                    file.delete()
                } else if (file.name.endsWith(".json") && age > articleTtlMs) {
                    file.delete()
                }
            }
        } catch (e: Exception) {
            // Cache pruning is best effort and must never fail a refresh.
        }
    }

    private fun readState(): RepoState {
        if (!stateFile.isFile) return RepoState()
        return try {
            val map = NewsJson.parse(stateFile.readText(Charsets.UTF_8)).jsonMap() ?: return RepoState()
            decodeState(map)
        } catch (e: Exception) {
            RepoState()
        }
    }

    private fun writeState(state: RepoState) {
        val payload = linkedMapOf<String, Any?>(
            "version" to 1,
            "bookmarks" to state.bookmarks.values.map { NewsCodec.articleToMap(it) },
            "history" to state.history.values.map { NewsCodec.articleToMap(it) },
            "words" to state.words.values.map { NewsCodec.wordToMap(it) },
            "progress" to state.progress.mapValues { NewsCodec.progressToMap(it.value) },
            "customSources" to state.customSources.map { NewsCodec.sourceToMap(it) },
            "noticeAcknowledged" to state.noticeAcknowledged,
        )
        atomicWrite(stateFile, NewsJson.stringify(payload))
    }

    private fun decodeState(map: Map<String, Any?>): RepoState {
        val bookmarks = LinkedHashMap<String, NewsArticle>()
        for (item in map["bookmarks"]?.jsonList().orEmpty()) {
            val article = NewsCodec.articleFromMap(item.jsonMap()) ?: continue
            val normalized = normalizeArticleLevel(article)
            bookmarks[normalized.id] = normalized.copy(saved = true, savedAt = normalized.savedAt ?: 0L)
        }
        val history = LinkedHashMap<String, NewsArticle>()
        for (item in map["history"]?.jsonList().orEmpty()) {
            val article = NewsCodec.articleFromMap(item.jsonMap()) ?: continue
            val normalized = normalizeArticleLevel(article)
            history[normalized.id] = normalized.copy(read = true, readAt = normalized.readAt ?: 0L)
        }
        val words = LinkedHashMap<String, SavedWord>()
        for (item in map["words"]?.jsonList().orEmpty()) {
            val word = NewsCodec.wordFromMap(item.jsonMap()) ?: continue
            words[word.id] = word
        }
        val progress = LinkedHashMap<String, ArticleProgress>()
        val progressMap = map["progress"]?.jsonMap().orEmpty()
        for ((id, value) in progressMap) {
            NewsCodec.progressFromMap(value.jsonMap())?.let { progress[id] = it }
        }
        val customSources = map["customSources"]?.jsonList().orEmpty()
            .mapNotNull { NewsCodec.sourceFromMap(it.jsonMap())?.copy(builtIn = false) }
            .map { normalizeSourceLevel(it) }
        return RepoState(
            bookmarks = bookmarks,
            history = history,
            words = words,
            progress = progress,
            customSources = customSources,
            noticeAcknowledged = map.boolOr("noticeAcknowledged", false),
        )
    }

    private fun snapshotOf(state: RepoState): NewsSnapshot = NewsSnapshot(
        saved = state.bookmarks.values.sortedByDescending { it.savedAt ?: 0L }.map { it.copy(saved = true) },
        history = state.history.values.sortedByDescending { it.readAt ?: 0L }.map { it.copy(read = true) },
        words = state.words.values.sortedByDescending { it.savedAt },
        progress = state.progress.toMap(),
        customSources = state.customSources,
        noticeAcknowledged = state.noticeAcknowledged,
    )

    private fun readStateSnapshot(): NewsSnapshot = snapshotOf(readState())

    private suspend fun <T> mutateState(block: (RepoState) -> Pair<RepoState, T>): T = stateMutex.withLock {
        withContext(Dispatchers.IO) {
            val current = readState()
            val (next, result) = block(current)
            if (next != current) writeState(next)
            result
        }
    }

    private fun atomicWrite(file: File, text: String) {
        val dir = file.parentFile ?: return file.writeText(text, Charsets.UTF_8)
        dir.mkdirs()
        // Unique temp name per write: the app-start refresh and a foreground
        // News open can refresh the same cache entry at once. A shared
        // "<name>.tmp" let one writer rename the other's half-written file
        // or fail its rename silently.
        val tmp = try {
            File.createTempFile(file.name + ".", ".tmp", dir)
        } catch (_: Exception) {
            File(dir, file.name + "." + System.nanoTime() + ".tmp")
        }
        try {
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                // On some file systems rename does not replace an existing
                // target; delete then rename, and fall back to a direct write.
                file.delete()
                if (!tmp.renameTo(file)) {
                    file.writeText(text, Charsets.UTF_8)
                    tmp.delete()
                }
            }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    companion object {
        const val DEFAULT_LIST_TTL_MS: Long = 30L * 60L * 1000L
        const val DEFAULT_ARTICLE_TTL_MS: Long = 7L * 24L * 60L * 60L * 1000L
        const val MAX_ARTICLES_PER_FEED: Int = 80
        private const val MAX_HISTORY: Int = 300
        private const val DAY_MS: Long = 24L * 60L * 60L * 1000L

        /**
         * Production repository rooted at `filesDir/news_cache`. Built-in
         * feeds follow the learner's source language (Korean feeds for a
         * Korean learner, Thai for a Thai learner, Chinese for a Chinese
         * learner, the Japanese pair otherwise) unless the caller passes an
         * explicit [builtInSources] list.
         */
        fun open(
            context: Context,
            fetcher: NewsFetcher = HttpNewsFetcher(),
            builtInSources: List<NewsSource>? = null,
        ): NewsRepository {
            val appContext = context.applicationContext
            val sources = builtInSources ?: NewsSources.defaultsFor(Prefs(appContext).sourceLangId)
            return NewsRepository(
                fetcher = fetcher,
                cacheDir = File(appContext.filesDir, "news_cache"),
                builtInSources = sources,
            )
        }
    }
}
