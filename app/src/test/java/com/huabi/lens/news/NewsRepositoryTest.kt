package com.huabi.lens.news

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.Charset

/**
 * Repository tests: fake fetcher, temporary cache directory, controlled clock.
 * No real network, no Android runtime.
 */
class NewsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private var now: Long = System.currentTimeMillis()
    private val cacheDir: File get() = File(tempFolder.root, "news_cache")

    private class FakeFetcher : NewsFetcher {
        val routes = HashMap<String, () -> NewsFetchResponse>()
        val calls = ArrayList<String>()

        override suspend fun fetch(url: String): NewsFetchResponse {
            calls.add(url)
            val route = routes[url] ?: throw NewsFetchException("offline")
            return route()
        }

        fun respond(url: String, body: String, contentType: String = "application/json; charset=utf-8") {
            routes[url] = { NewsFetchResponse(body.toByteArray(Charsets.UTF_8), contentType, url, url) }
        }

        fun respondBytes(url: String, bytes: ByteArray, contentType: String?) {
            routes[url] = { NewsFetchResponse(bytes, contentType, url, url) }
        }

        fun fail(url: String, message: String = "offline") {
            routes[url] = { throw NewsFetchException(message) }
        }
    }

    private val easyListJson = """
        [
          {"newsDate":"2026-12-26","news":[
            {"news_id":"k90000000000001","title":"電車が新しくなりました","news_prearranged_time":"2026-12-26 09:00:00",
             "news_easy_image_uri":"k90000000000001/k90000000000001_01.jpg"},
            {"news_id":"k90000000000002","title":"天気のニュース","news_prearranged_time":"2026-12-25 18:00:00"}
          ]}
        ]
    """.trimIndent()

    private fun easyHtml(id: String, title: String, first: String, second: String): String = """
        <html><head><meta charset="utf-8">
        <meta property="og:title" content="$title | NHK NEWS WEB EASY">
        <meta property="article:published_time" content="2026-12-26T09:00:00+09:00">
        </head><body>
        <h1 class="news-title">$title</h1>
        <div class="news-main-body"><p>$first</p><p>$second</p></div>
        </body></html>
    """.trimIndent()

    private val rssXml = """
        <rss version="2.0"><channel>
          <title>NHK News</title>
          <link>https://www3.nhk.or.jp/news/</link>
          <item>
            <title>通常のニュース</title>
            <link>https://www3.nhk.or.jp/news/html/20261226/k1000000001.html</link>
            <guid>general-1</guid>
            <pubDate>Sat, 26 Dec 2026 08:00:00 +0900</pubDate>
            <description>&lt;p&gt;概要の段落です。&lt;/p&gt;</description>
          </item>
        </channel></rss>
    """.trimIndent()

    private fun newRepo(fetcher: FakeFetcher, dir: File = cacheDir): NewsRepository = NewsRepository(
        fetcher = fetcher,
        cacheDir = dir,
        clock = { now },
        listTtlMs = 30L * 60L * 1000L,
        articleTtlMs = 7L * 24L * 60L * 60L * 1000L,
    )

    private fun easyArticleHtmlFor(id: String): String = easyHtml(
        id = id,
        title = if (id.endsWith("1")) "電車が新しくなりました" else "天気のニュース",
        first = if (id.endsWith("1")) "新しい電車が駅に着きました。" else "明日は晴れるでしょう。",
        second = if (id.endsWith("1")) "たくさんの人が写真を撮っていました。" else "週末は少し寒くなります。",
    )

    @Test
    fun refreshFeedFetchesCachesAndRespectsTtl() = runBlocking {
        val fetcher = FakeFetcher()
        fetcher.respond(NewsSources.NHK_EASY_LIST_URL, easyListJson)
        val repo = newRepo(fetcher)

        val first = repo.refreshFeed(NewsSources.NHK_EASY, force = false)
        assertEquals(2, first.articles.size)
        assertFalse(first.fromCache)
        assertFalse(first.stale)
        assertNull(first.error)
        assertEquals(now, first.fetchedAt)
        assertEquals(listOf(NewsSources.NHK_EASY_LIST_URL), fetcher.calls)
        assertEquals("k90000000000001", first.articles[0].id)
        assertEquals("https://news.web.nhk/news/easy/k90000000000001/k90000000000001_01.jpg", first.articles[0].thumbnailUrl)

        // Fresh cache: refreshFeed(force=false) returns it without another request.
        now += 10 * 60 * 1000L
        val second = repo.refreshFeed(NewsSources.NHK_EASY, force = false)
        assertTrue(second.fromCache)
        assertFalse(second.stale)
        assertNull(second.error)
        assertEquals(1, fetcher.calls.size)

        // Offline read of the cache never touches the network and reports staleness correctly.
        val cachedFresh = repo.loadCachedFeed(NewsSources.NHK_EASY)
        assertTrue(cachedFresh.fromCache)
        assertFalse(cachedFresh.stale)
        assertEquals(2, cachedFresh.articles.size)
        assertEquals(1, fetcher.calls.size)

        // Past the 30 minute TTL a non-forced refresh fetches again.
        now += 30 * 60 * 1000L + 1L
        val staleCached = repo.loadCachedFeed(NewsSources.NHK_EASY)
        assertTrue(staleCached.stale)
        val third = repo.refreshFeed(NewsSources.NHK_EASY, force = false)
        assertFalse(third.fromCache)
        assertEquals(2, fetcher.calls.size)

        // Explicit force always fetches.
        val fourth = repo.refreshFeed(NewsSources.NHK_EASY, force = true)
        assertFalse(fourth.fromCache)
        assertEquals(3, fetcher.calls.size)
    }

    @Test
    fun refreshFeedFallsBackToCacheWhenOffline() = runBlocking {
        val fetcher = FakeFetcher()
        fetcher.respond(NewsSources.NHK_EASY_LIST_URL, easyListJson)
        val repo = newRepo(fetcher)
        repo.refreshFeed(NewsSources.NHK_EASY, force = true)

        // Cache expires, then the network fails.
        now += NewsRepository.DEFAULT_LIST_TTL_MS + 1L
        fetcher.fail(NewsSources.NHK_EASY_LIST_URL, "offline")
        val offline = repo.refreshFeed(NewsSources.NHK_EASY, force = true)
        assertTrue(offline.fromCache)
        assertTrue(offline.stale)
        assertEquals("offline", offline.error)
        assertEquals(2, offline.articles.size)
        assertEquals(2, fetcher.calls.size)

        // A source with no cache returns an empty, errored result.
        val rssFetcher = FakeFetcher()
        val otherRepo = newRepo(rssFetcher, File(tempFolder.root, "other_cache"))
        val empty = otherRepo.refreshFeed(NewsSources.NHK_NEWS, force = true)
        assertTrue(empty.articles.isEmpty())
        assertFalse(empty.fromCache)
        assertNotNull(empty.error)
        assertNull(empty.fetchedAt)

        // A malformed payload is treated as an error, not a crash.
        val badFetcher = FakeFetcher()
        badFetcher.respond(NewsSources.NHK_EASY_LIST_URL, "{broken json")
        val bad = newRepo(badFetcher, File(tempFolder.root, "bad_cache")).refreshFeed(NewsSources.NHK_EASY, force = true)
        assertTrue(bad.articles.isEmpty())
        assertNotNull(bad.error)
    }

    @Test
    fun loadArticleParsesCachesServesOfflineAndHandlesShiftJis() = runBlocking {
        val fetcher = FakeFetcher()
        fetcher.respond(NewsSources.NHK_EASY_LIST_URL, easyListJson)
        val articleUrl = NewsSources.easyArticleUrl("k90000000000001")
        fetcher.respond(articleUrl, easyArticleHtmlFor("k90000000000001"), "text/html; charset=utf-8")
        val repo = newRepo(fetcher)
        val feed = repo.refreshFeed(NewsSources.NHK_EASY, force = true)
        val listed = feed.articles.first { it.id == "k90000000000001" }

        val loaded = repo.loadArticle(listed)
        assertNull(loaded.error)
        assertFalse(loaded.fromCache)
        assertEquals("電車が新しくなりました", loaded.article.title)
        assertEquals(listOf("新しい電車が駅に着きました。", "たくさんの人が写真を撮っていました。"), loaded.article.paragraphs)
        assertEquals(2, fetcher.calls.size)
        assertEquals(articleUrl, fetcher.calls[1])

        // Fresh cache: no second article request.
        val again = repo.loadArticle(listed)
        assertTrue(again.fromCache)
        assertNull(again.error)
        assertFalse(again.stale)
        assertEquals(2, fetcher.calls.size)
        assertEquals(loaded.article.paragraphs, again.article.paragraphs)

        // Expired cache + offline: the cached body is served with an error notice.
        now += NewsRepository.DEFAULT_ARTICLE_TTL_MS + 1L
        fetcher.fail(articleUrl)
        val offline = repo.loadArticle(listed, forceRefresh = true)
        assertTrue(offline.fromCache)
        assertTrue(offline.stale)
        assertNotNull(offline.error)
        assertEquals(loaded.article.paragraphs, offline.article.paragraphs)

        // Shift_JIS article page bytes decode through the repository path too.
        val sjisFetcher = FakeFetcher()
        val sjisHtml = easyArticleHtmlFor("k90000000000001")
        sjisFetcher.respondBytes(articleUrl, sjisHtml.toByteArray(Charset.forName("Shift_JIS")), "text/html; charset=Shift_JIS")
        val sjisRepo = newRepo(sjisFetcher, File(tempFolder.root, "sjis_cache"))
        val sjisLoaded = sjisRepo.loadArticle(listed.copy(id = "k90000000000001"))
        assertNull(sjisLoaded.error)
        assertEquals(listOf("新しい電車が駅に着きました。", "たくさんの人が写真を撮っていました。"), sjisLoaded.article.paragraphs)
    }

    @Test
    fun savedArticleStaysCachedButUnsavedArticleRefreshesAfterTtl() = runBlocking {
        val fetcher = FakeFetcher()
        fetcher.respond(NewsSources.NHK_EASY_LIST_URL, easyListJson)
        fetcher.respond(NewsSources.easyArticleUrl("k90000000000001"), easyArticleHtmlFor("k90000000000001"), "text/html; charset=utf-8")
        fetcher.respond(NewsSources.easyArticleUrl("k90000000000002"), easyArticleHtmlFor("k90000000000002"), "text/html; charset=utf-8")
        val repo = newRepo(fetcher)
        val feed = repo.refreshFeed(NewsSources.NHK_EASY, force = true)
        val listed1 = feed.articles.first { it.id == "k90000000000001" }
        val listed2 = feed.articles.first { it.id == "k90000000000002" }
        val loaded1 = repo.loadArticle(listed1).article
        val saved = repo.setSaved(loaded1, saved = true)
        assertTrue(saved.saved)
        assertEquals(now, saved.savedAt)
        val callsBefore = fetcher.calls.size

        now += NewsRepository.DEFAULT_ARTICLE_TTL_MS + 1L
        // Bookmarked: permanent, even after the normal TTL.
        val fromBookmark = repo.loadArticle(saved)
        assertTrue(fromBookmark.fromCache)
        assertNull(fromBookmark.error)
        assertEquals(loaded1.paragraphs, fromBookmark.article.paragraphs)
        assertEquals(callsBefore, fetcher.calls.size)

        // Unsaving lets the body refresh again when stale.
        val unsaved = repo.setSaved(saved, saved = false)
        assertFalse(unsaved.saved)
        val refreshed = repo.loadArticle(unsaved)
        assertFalse(refreshed.fromCache)
        assertEquals(callsBefore + 1, fetcher.calls.size)

        // A second (unsaved) article body stays cached until it expires.
        val loaded2 = repo.loadArticle(listed2).article
        assertEquals(2, loaded2.paragraphs.size)
        val callsAfterLoad2 = fetcher.calls.size
        val cached2 = repo.loadArticle(listed2)
        assertTrue(cached2.fromCache)
        assertEquals(callsAfterLoad2, fetcher.calls.size)
    }

    @Test
    fun rssArticleCarriesItsOwnBodyWithoutPageFetch() = runBlocking {
        val fetcher = FakeFetcher()
        fetcher.respond(NewsSources.NHK_NEWS_RSS_URL, rssXml, "application/rss+xml; charset=utf-8")
        val repo = newRepo(fetcher)
        val feed = repo.refreshFeed(NewsSources.NHK_NEWS, force = false)
        assertEquals(1, feed.articles.size)
        val article = feed.articles[0]
        assertEquals("通常のニュース", article.title)
        assertEquals(listOf("概要の段落です。"), article.paragraphs)
        assertTrue(article.hasBody)
        assertEquals("N3", article.level)
        assertEquals(1, fetcher.calls.size)

        val loaded = repo.loadArticle(article)
        assertNull(loaded.error)
        assertEquals(article.paragraphs, loaded.article.paragraphs)
        // No article-page request for RSS items.
        assertEquals(1, fetcher.calls.size)

        // RSS bookmarks already carry their description body, so they count as offline-ready.
        val saved = repo.setSaved(article, true)
        assertTrue(saved.saved)
        assertTrue(saved.hasBody)
        val info = repo.offlineInfo()
        assertEquals(1, info.savedArticles)
        assertEquals(1, info.savedArticlesWithBody)
        assertEquals(0, info.savedArticlesMissingBody)
        val report = repo.downloadSavedForOffline()
        assertEquals(0, report.attempted)
        assertEquals(0, report.downloaded)
        assertEquals(1, fetcher.calls.size)

        // Clearing downloaded content strips the embedded body and marks it as needing download.
        assertEquals(0, repo.clearArticleCache(keepSaved = false))
        val afterClear = repo.offlineInfo()
        assertEquals(1, afterClear.savedArticles)
        assertEquals(0, afterClear.savedArticlesWithBody)
        assertEquals(1, afterClear.savedArticlesMissingBody)
        assertFalse(repo.snapshot().saved[0].hasBody)
    }

    @Test
    fun bookmarksReadWordsProgressAndSourcesPersistAcrossInstances() = runBlocking {
        val fetcher = FakeFetcher()
        fetcher.respond(NewsSources.NHK_EASY_LIST_URL, easyListJson)
        fetcher.respond(NewsSources.easyArticleUrl("k90000000000001"), easyArticleHtmlFor("k90000000000001"), "text/html; charset=utf-8")
        val repo = newRepo(fetcher)
        val listed = repo.refreshFeed(NewsSources.NHK_EASY, force = true).articles.first { it.id == "k90000000000001" }
        val loaded = repo.loadArticle(listed).article

        repo.markRead(listed)
        val firstReadSnapshot = repo.snapshot()
        assertEquals(1, firstReadSnapshot.history.size)
        assertTrue(firstReadSnapshot.history[0].read)
        assertEquals(now, firstReadSnapshot.history[0].readAt)
        assertTrue(firstReadSnapshot.history[0].paragraphs.isEmpty())

        val saved = repo.setSaved(loaded, saved = true)
        assertTrue(saved.saved)
        assertTrue(saved.read)
        val savedAt = saved.savedAt
        assertNotNull(savedAt)

        // Reading again keeps the first read time.
        now += 5_000L
        repo.markRead(listed)
        assertEquals(now - 5_000L, repo.snapshot().history[0].readAt)

        // Feed cache entries carry the saved/read state after reload.
        val decorated = repo.loadCachedFeed(NewsSources.NHK_EASY).articles.first { it.id == listed.id }
        assertTrue(decorated.saved)
        assertTrue(decorated.read)

        // Saved words: add, enrich, do not duplicate.
        val wordId = NewsIds.savedWordId(listed.id, "電車")
        assertTrue(
            repo.saveWord(
                SavedWord(
                    id = wordId, word = "電車", reading = "でんしゃ", meaning = "train", sentence = "新しい電車が駅に着きました。",
                    articleId = listed.id, articleTitle = loaded.title, articleUrl = loaded.url, savedAt = now,
                ),
            ),
        )
        assertFalse(repo.saveWord(SavedWord(id = wordId, word = "電車", reading = "", meaning = "", savedAt = now + 1)))
        val words = repo.snapshot().words
        assertEquals(1, words.size)
        assertEquals("train", words[0].meaning)
        assertEquals("でんしゃ", words[0].reading)

        // Progress is monotonic per sentence count and resets when the count changes.
        assertTrue(repo.updateProgress(listed, 2, 10))
        assertFalse(repo.updateProgress(listed, 1, 10))
        assertEquals(2, repo.snapshot().progress[listed.id]!!.sentenceIndex)
        assertTrue(repo.updateProgress(listed, 0, 12))
        val reset = repo.snapshot().progress[listed.id]!!
        assertEquals(0, reset.sentenceIndex)
        assertEquals(12, reset.totalSentences)
        assertFalse(repo.updateProgress(listed, 3, 0))

        // Notice and custom RSS sources.
        repo.setNoticeAcknowledged(true)
        val custom = repo.addCustomSource("My Feed", "https://example.test/feed.xml")
        assertTrue(custom.id.startsWith("custom_"))
        assertEquals("My Feed", custom.name)
        assertEquals(custom, repo.addCustomSource("My Feed again", "https://example.test/feed.xml"))
        assertEquals(1, repo.snapshot().customSources.size)
        assertEquals(3, repo.sources().size)
        var invalidRejected = false
        try {
            repo.addCustomSource("Bad", "ftp://example.test/feed.xml")
        } catch (e: IllegalArgumentException) {
            invalidRejected = true
        }
        assertTrue(invalidRejected)

        // New repository instance on the same directory sees everything.
        val repo2 = newRepo(FakeFetcher())
        val persisted = repo2.snapshot()
        assertEquals(1, persisted.saved.size)
        assertTrue(persisted.saved[0].saved)
        assertEquals(2, persisted.saved[0].paragraphs.size)
        assertEquals(savedAt, persisted.saved[0].savedAt)
        assertEquals(1, persisted.history.size)
        assertTrue(persisted.history[0].read)
        assertEquals(1, persisted.words.size)
        assertEquals("train", persisted.words[0].meaning)
        assertEquals(12, persisted.progress[listed.id]!!.totalSentences)
        assertEquals(1, persisted.customSources.size)
        assertTrue(persisted.noticeAcknowledged)
        assertEquals(3, repo2.sources().size)
        assertTrue(persisted.applyTo(listed).saved)
        assertTrue(persisted.applyTo(listed).read)

        // Removing things persists too.
        repo2.setSaved(saved, saved = false)
        repo2.removeWord(wordId)
        repo2.removeCustomSource(custom.id)
        val afterRemove = newRepo(FakeFetcher()).snapshot()
        assertTrue(afterRemove.saved.isEmpty())
        assertTrue(afterRemove.words.isEmpty())
        assertTrue(afterRemove.customSources.isEmpty())
        assertTrue(afterRemove.noticeAcknowledged)
    }

    @Test
    fun bookmarkSurvivesFeedExpiryAndPruneKeepsOnlyBookmarkedBodies() = runBlocking {
        val fetcher = FakeFetcher()
        fetcher.respond(NewsSources.NHK_EASY_LIST_URL, easyListJson)
        fetcher.respond(NewsSources.easyArticleUrl("k90000000000001"), easyArticleHtmlFor("k90000000000001"), "text/html; charset=utf-8")
        fetcher.respond(NewsSources.easyArticleUrl("k90000000000002"), easyArticleHtmlFor("k90000000000002"), "text/html; charset=utf-8")
        val repo = newRepo(fetcher)
        val feed = repo.refreshFeed(NewsSources.NHK_EASY, force = true)
        val listed1 = feed.articles.first { it.id == "k90000000000002" }
        val listed2 = feed.articles.first { it.id == "k90000000000001" }

        // Article 2 (newest) is bookmarked; article 1 is only cached.
        val savedBody = repo.loadArticle(listed1).article
        repo.setSaved(savedBody, saved = true)
        val unsavedBody = repo.loadArticle(listed2).article
        assertTrue(unsavedBody.hasBody)
        val savedFile = File(File(cacheDir, "articles"), NewsIds.safeFileName(listed1.id) + ".json")
        val unsavedFile = File(File(cacheDir, "articles"), NewsIds.safeFileName(listed2.id) + ".json")
        assertTrue(savedFile.isFile)
        assertTrue(unsavedFile.isFile)

        now += NewsRepository.DEFAULT_ARTICLE_TTL_MS + 24L * 60L * 60L * 1000L
        repo.pruneCache()
        assertTrue(savedFile.isFile)
        assertFalse(unsavedFile.isFile)

        // Feed list expired: offline refresh reports an error but still returns the cached list.
        fetcher.fail(NewsSources.NHK_EASY_LIST_URL)
        val offlineFeed = repo.refreshFeed(NewsSources.NHK_EASY, force = true)
        assertEquals(2, offlineFeed.articles.size)
        assertTrue(offlineFeed.fromCache)
        assertTrue(offlineFeed.stale)
        assertNotNull(offlineFeed.error)
        // The saved article still opens offline without an error.
        fetcher.fail(listed1.url)
        val savedOffline = repo.loadArticle(savedBody)
        assertNull(savedOffline.error)
        assertTrue(savedOffline.fromCache)
        assertEquals(savedBody.paragraphs, savedOffline.article.paragraphs)
        assertTrue(savedOffline.article.saved)

        // Snapshot keeps the saved article available for the Saved tab offline.
        val snapshot = repo.snapshot()
        assertEquals(1, snapshot.saved.size)
        assertEquals(listed1.id, snapshot.saved[0].id)
        assertNotEquals(listed1.id, listed2.id)
    }

    @Test
    fun downloadForOfflineAndManageOfflineContent() = runBlocking {
        val fetcher = FakeFetcher()
        val listUrl = NewsSources.NHK_EASY_LIST_URL
        val articleUrl = NewsSources.easyArticleUrl("k90000000000001")
        fetcher.respond(listUrl, easyListJson)
        val repo = newRepo(fetcher)
        val listed = repo.refreshFeed(NewsSources.NHK_EASY, force = true).articles.first { it.id == "k90000000000001" }

        // Bookmark straight from the headline card: no body downloaded yet.
        val headlineBookmark = repo.setSaved(listed, true)
        assertTrue(headlineBookmark.saved)
        assertFalse(headlineBookmark.hasBody)
        val info0 = repo.offlineInfo()
        assertEquals(1, info0.cachedFeeds)
        assertEquals(1, info0.savedArticles)
        assertEquals(0, info0.savedArticlesWithBody)
        assertEquals(1, info0.savedArticlesMissingBody)
        assertEquals(0, info0.cachedArticles)
        assertTrue(info0.feedCacheBytes > 0L)
        assertEquals(0L, info0.articleCacheBytes)
        assertEquals(info0.feedCacheBytes, info0.totalBytes)

        // "Download saved" fetches the bodies that are still missing.
        fetcher.respond(articleUrl, easyArticleHtmlFor("k90000000000001"), "text/html; charset=utf-8")
        val report = repo.downloadSavedForOffline()
        assertEquals(1, report.attempted)
        assertEquals(1, report.downloaded)
        assertEquals(0, report.failed)
        val info1 = repo.offlineInfo()
        assertEquals(1, info1.savedArticlesWithBody)
        assertEquals(0, info1.savedArticlesMissingBody)
        assertEquals(1, info1.cachedArticles)
        assertTrue(info1.articleCacheBytes > 0L)
        assertEquals(info1.feedCacheBytes + info1.articleCacheBytes, info1.totalBytes)
        val savedNow = repo.snapshot().saved[0]
        assertTrue(savedNow.saved)
        assertEquals(
            listOf("新しい電車が駅に着きました。", "たくさんの人が写真を撮っていました。"),
            savedNow.paragraphs,
        )

        // Offline: both the feed and the article page fail, yet the downloaded article opens cleanly.
        fetcher.fail(listUrl)
        fetcher.fail(articleUrl)
        val offlineArticle = repo.loadArticle(savedNow)
        assertNull(offlineArticle.error)
        assertTrue(offlineArticle.fromCache)
        assertEquals(savedNow.paragraphs, offlineArticle.article.paragraphs)

        // Nothing left to download on a second run.
        val second = repo.downloadSavedForOffline()
        assertEquals(0, second.attempted)
        assertEquals(0, second.downloaded)
        assertEquals(0, second.failed)

        // Clearing temporary article cache keeps downloaded bodies.
        assertEquals(0, repo.clearArticleCache(keepSaved = true))
        assertEquals(1, repo.offlineInfo().cachedArticles)

        // Clearing feed lists only: feeds refetch next time, articles stay.
        assertEquals(1, repo.clearFeedCache())
        assertEquals(0, repo.offlineInfo().cachedFeeds)
        assertEquals(1, repo.offlineInfo().cachedArticles)
        assertEquals(1, repo.offlineInfo().savedArticles)
        fetcher.respond(listUrl, easyListJson)
        val refreshed = repo.refreshFeed(NewsSources.NHK_EASY, force = false)
        assertFalse(refreshed.fromCache)
        assertEquals(2, refreshed.articles.size)
        assertEquals(1, repo.offlineInfo().cachedFeeds)

        // Clearing all downloaded reading content frees bodies but keeps bookmarks.
        val removedBodies = repo.clearArticleCache(keepSaved = false)
        assertEquals(1, removedBodies)
        val info2 = repo.offlineInfo()
        assertEquals(0, info2.cachedArticles)
        assertEquals(0, info2.savedArticlesWithBody)
        assertEquals(1, info2.savedArticles)
        val strippedBookmark = repo.snapshot().saved[0]
        assertTrue(strippedBookmark.saved)
        assertFalse(strippedBookmark.hasBody)
        assertTrue(strippedBookmark.paragraphs.isEmpty())

        // Re-downloading one article explicitly restores its offline body.
        fetcher.respond(articleUrl, easyArticleHtmlFor("k90000000000001"), "text/html; charset=utf-8")
        val redownloaded = repo.downloadArticleForOffline(listed)
        assertNull(redownloaded.error)
        assertTrue(redownloaded.article.saved)
        assertTrue(redownloaded.article.hasBody)
        assertEquals(2, redownloaded.article.paragraphs.size)
        assertEquals(1, repo.offlineInfo().savedArticlesWithBody)
        assertEquals(0, repo.offlineInfo().savedArticlesMissingBody)

        // Unsaving removes the offline copy and the bookmark.
        repo.setSaved(redownloaded.article, saved = false)
        assertEquals(0, repo.offlineInfo().cachedArticles)
        assertTrue(repo.snapshot().saved.isEmpty())
    }

    @Test
    fun downloadArticleForOfflineDoesNotBookmarkWhenOfflineWithNoCache() = runBlocking {
        val fetcher = FakeFetcher()
        val listed = NewsArticle(
            id = "k90000000000009",
            title = "未取得の記事",
            sourceId = NewsSources.NHK_EASY_ID,
            sourceName = NewsSources.NHK_EASY.name,
            url = NewsSources.easyArticleUrl("k90000000000009"),
            level = "N4",
        )
        fetcher.fail(listed.url, "offline")
        val repo = newRepo(fetcher, File(tempFolder.root, "offline_cache"))
        val result = repo.downloadArticleForOffline(listed)
        assertEquals("offline", result.error)
        assertFalse(result.article.saved)
        assertTrue(repo.snapshot().saved.isEmpty())
        assertEquals(0, repo.offlineInfo().savedArticlesWithBody)
    }

    @Test
    fun prefetchLoadsEasyArticlesOnly() = runBlocking {
        val fetcher = FakeFetcher()
        fetcher.respond(NewsSources.NHK_EASY_LIST_URL, easyListJson)
        fetcher.respond(NewsSources.NHK_NEWS_RSS_URL, rssXml, "application/rss+xml; charset=utf-8")
        fetcher.respond(NewsSources.easyArticleUrl("k90000000000001"), easyArticleHtmlFor("k90000000000001"), "text/html; charset=utf-8")
        fetcher.respond(NewsSources.easyArticleUrl("k90000000000002"), easyArticleHtmlFor("k90000000000002"), "text/html; charset=utf-8")
        val repo = newRepo(fetcher)
        val easy = repo.refreshFeed(NewsSources.NHK_EASY, force = true).articles
        val normal = repo.refreshFeed(NewsSources.NHK_NEWS, force = true).articles
        val callsBefore = fetcher.calls.size

        val prefetched = repo.prefetch(easy + normal, limit = 1)
        assertEquals(1, prefetched.size)
        assertTrue(prefetched[0].article.hasBody)
        assertNull(prefetched[0].error)
        assertEquals(callsBefore + 1, fetcher.calls.size)
        // The prefetched body is now served from cache.
        val cached = repo.loadArticle(easy.first { it.id == "k90000000000001" })
        assertTrue(cached.fromCache)
        assertEquals(callsBefore + 1, fetcher.calls.size)
    }

    @Test
    fun nhkEasyListKeepsTheFullYearWindowAndRejectsTheConsentGate() = runBlocking {
        // The live NHK Easy list spans ~230 days (600+ stories) in one JSON
        // document; the repository keeps that window (unlike RSS, capped at 80)
        // so the date filter and paging have older days to show.
        val fetcher = FakeFetcher()
        val groups = (0 until 120).joinToString(",") { i ->
            val month = 1 + (i / 28)
            val day = 1 + (i % 28)
            val id = "k9100000000%04d".format(i)
            """{"2026-%02d-%02d":[{"news_id":"$id","title":"記事$i","news_prearranged_time":"2026-%02d-%02d 09:00:00"}]}"""
                .format(month, day, month, day)
        }
        fetcher.respond(NewsSources.NHK_EASY_LIST_URL, "[$groups]")
        val repo = newRepo(fetcher)
        val feed = repo.refreshFeed(NewsSources.NHK_EASY, force = true)
        assertEquals(120, feed.articles.size)
        assertNull(feed.error)

        // If the guest cookie is missing or rejected the server answers the
        // NHK ONE consent page; that must be an error, never parsed as news.
        val gateFetcher = FakeFetcher()
        gateFetcher.respond(
            NewsSources.NHK_EASY_LIST_URL,
            "<!DOCTYPE html><html><body>NHK ONEのご利用にあたって 確認してください</body></html>",
            "text/html; charset=utf-8",
        )
        val gate = newRepo(gateFetcher, File(tempFolder.root, "gate_cache")).refreshFeed(NewsSources.NHK_EASY, force = true)
        assertTrue(gate.articles.isEmpty())
        assertNotNull(gate.error)
    }
    @Test
    fun customFeedsRequireHttpsForPublicHostsAndAllowLocalHttp() = runBlocking {
        val repo = newRepo(FakeFetcher(), File(tempFolder.root, "custom_feed_rules"))
        var insecure = false
        try {
            repo.addCustomSource("Public plain", "http://example.test/feed.xml")
        } catch (e: IllegalArgumentException) {
            insecure = true
        }
        assertTrue(insecure)
        val local = repo.addCustomSource("Local feed", "http://192.168.1.5:8080/feed.xml")
        assertEquals("Local feed", local.name)
        val publicHttps = repo.addCustomSource("Public", "https://example.test/feed.xml")
        assertEquals("https://example.test/feed.xml", publicHttps.url)
        assertEquals(2, repo.snapshot().customSources.size)
    }

}
