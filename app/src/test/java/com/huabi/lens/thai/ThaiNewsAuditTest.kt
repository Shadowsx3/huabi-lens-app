package com.huabi.lens.thai

import com.huabi.lens.news.NewsArticle
import com.huabi.lens.news.NewsCodec
import com.huabi.lens.news.NewsFetchException
import com.huabi.lens.news.NewsFetchResponse
import com.huabi.lens.news.NewsFetcher
import com.huabi.lens.news.NewsJson
import com.huabi.lens.news.NewsRepository
import com.huabi.lens.news.NewsSources
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Repository-level regressions found in the News UI audit:
 *  - opening/saving an RSS article from History (metadata only) recovers the
 *    feed description body from the feed cache;
 *  - legacy JLPT labels on English custom feeds normalize to CEFR like Thai
 *    and Korean ones.
 */
class ThaiNewsAuditTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val now: Long = 1_800_000_000_000L

    private class FakeFetcher : NewsFetcher {
        val routes = HashMap<String, NewsFetchResponse>()
        val calls = ArrayList<String>()

        override suspend fun fetch(url: String): NewsFetchResponse {
            calls.add(url)
            return routes[url] ?: throw NewsFetchException("offline")
        }

        fun respond(url: String, body: String, contentType: String = "application/rss+xml; charset=utf-8") {
            routes[url] = NewsFetchResponse(body.toByteArray(Charsets.UTF_8), contentType, url, url)
        }
    }

    private val thaiRss = """
        <rss version="2.0"><channel>
          <title><![CDATA[BBC News ไทย]]></title>
          <link>https://www.bbc.com/thai</link>
          <language>th</language>
          <item>
            <title>วันนี้ฝนตกหนักในกรุงเทพฯ</title>
            <link>https://www.bbc.com/thai/articles/th-history-1</link>
            <guid>th-history-1</guid>
            <pubDate>Mon, 28 Dec 2026 09:00:00 +0700</pubDate>
            <description><![CDATA[<p>วันนี้ฝนตกหนัก เราไม่ได้ออกไปไหน</p><p>ประชาชนเตรียมร่ม</p>]]></description>
          </item>
        </channel></rss>
    """.trimIndent()

    @Test
    fun rssHistoryArticleRecoversBodyAndSavingFromHistoryKeepsIt() = runBlocking {
        val fetcher = FakeFetcher().apply { respond(NewsSources.TH_BBC_RSS_URL, thaiRss) }
        val repo = NewsRepository(
            fetcher = fetcher,
            cacheDir = File(tempFolder.root, "th_history"),
            builtInSources = NewsSources.thaiDefaults,
            clock = { now },
        )
        val listed = repo.refreshFeed(NewsSources.TH_BBC, force = true).articles.single()
        assertEquals(listOf("วันนี้ฝนตกหนัก เราไม่ได้ออกไปไหน", "ประชาชนเตรียมร่ม"), listed.paragraphs)

        // Reading records metadata-only history (no body paragraphs).
        repo.markRead(listed)
        val historyArticle = repo.snapshot().history.single()
        assertTrue(historyArticle.paragraphs.isEmpty())

        // Opening from History recovers the feed description body.
        val loaded = repo.loadArticle(historyArticle)
        assertNull(loaded.error)
        assertEquals(listed.paragraphs, loaded.article.paragraphs)
        assertTrue(loaded.article.read)

        // Saving a headline-only history card also keeps the body, so the
        // bookmark is offline-ready and needs no dead Download action.
        val saved = repo.setSaved(historyArticle, true)
        assertTrue(saved.saved)
        assertTrue(saved.hasBody)
        assertEquals(listed.paragraphs, saved.paragraphs)
        val bookmark = repo.snapshot().saved.single()
        assertTrue(bookmark.hasBody)
        val info = repo.offlineInfo()
        assertEquals(1, info.savedArticles)
        assertEquals(1, info.savedArticlesWithBody)
        assertEquals(0, info.savedArticlesMissingBody)
        // No network needed for either step.
        assertEquals(listOf(NewsSources.TH_BBC_RSS_URL), fetcher.calls)
    }

    @Test
    fun rssHistoryWithoutFeedCacheStillReturnsSummaryForReading() = runBlocking {
        val fetcher = FakeFetcher().apply { respond(NewsSources.TH_BBC_RSS_URL, thaiRss) }
        val dir = File(tempFolder.root, "th_history_cleared")
        val repo = NewsRepository(
            fetcher = fetcher,
            cacheDir = dir,
            builtInSources = NewsSources.thaiDefaults,
            clock = { now },
        )
        val listed = repo.refreshFeed(NewsSources.TH_BBC, force = true).articles.single()
        repo.markRead(listed)
        repo.clearFeedCache()
        val historyArticle = repo.snapshot().history.single()
        val loaded = repo.loadArticle(historyArticle)
        assertNull(loaded.error)
        // Summary remains readable even when the feed cache was cleared.
        assertTrue(loaded.article.summary.isNotBlank())
        assertEquals(listed.summary, loaded.article.summary)
    }

    @Test
    fun legacyJlptLabelsOnEnglishCacheAndCustomSourceNormalizeToCefr() = runBlocking {
        val dir = File(tempFolder.root, "en_legacy")
        File(dir, "lists").mkdirs()
        val legacyArticle = NewsArticle(
            id = "f_en_legacy",
            title = "Old headline",
            sourceId = "c_en_old",
            sourceName = "English feed",
            url = "https://example.test/en/legacy",
            paragraphs = listOf("Old body."),
            level = "N3",
            levelIsEstimate = false,
            language = "en",
        )
        File(dir, "lists/c_en_old.json").writeText(
            NewsJson.stringify(
                linkedMapOf(
                    "version" to 1,
                    "sourceId" to "c_en_old",
                    "fetchedAt" to now,
                    "articles" to listOf(NewsCodec.articleToMap(legacyArticle)),
                ),
            ),
            Charsets.UTF_8,
        )
        val legacyCustom = NewsSources.customSource(
            "c_en_old",
            "English feed",
            "https://example.test/en.xml",
            language = "en",
        ).copy(level = "N3")
        File(dir, "state.json").writeText(
            NewsJson.stringify(
                linkedMapOf(
                    "version" to 1,
                    "bookmarks" to listOf(NewsCodec.articleToMap(legacyArticle.copy(saved = true, savedAt = now))),
                    "history" to emptyList<Any>(),
                    "words" to emptyList<Any>(),
                    "progress" to emptyMap<String, Any>(),
                    "customSources" to listOf(NewsCodec.sourceToMap(legacyCustom)),
                    "noticeAcknowledged" to true,
                ),
            ),
            Charsets.UTF_8,
        )
        val repo = NewsRepository(
            fetcher = FakeFetcher(),
            cacheDir = dir,
            builtInSources = NewsSources.defaults,
            clock = { now },
        )
        val cached = repo.loadCachedFeed(legacyCustom)
        assertEquals("B1", cached.articles.single().level)
        assertFalse(cached.articles.single().levelIsEstimate)
        assertEquals("B1", repo.snapshot().saved.single().level)
        val custom = repo.sources().single { !it.builtIn }
        assertEquals("B1", custom.level)
        assertEquals("en", custom.language)
    }
}
