package com.huabi.lens.news

import com.huabi.lens.language.SourceLangId
import java.security.MessageDigest

/**
 * Where a news source comes from.
 *
 * [NHK_EASY] is NHK's graded beginner news: the public list JSON at
 * `news.web.nhk/news/easy/news-list.json` plus the easy article pages under
 * `news.web.nhk/news/easy/<id>/<id>.html`. [RSS] is any RSS 2.0 or Atom feed,
 * which also covers NHK's general news feeds and custom user feeds.
 */
enum class NewsSourceKind { NHK_EASY, RSS }

/**
 * One feed the News reader can pull from.
 *
 * [level] is the source's editorial difficulty label (single JLPT band used
 * for the card pill before an article is analyzed); [levelNote] is the longer
 * human label shown in source details. [isEasy] marks graded readers that
 * should show thumbnails and the easy-reading treatment.
 */
data class NewsSource(
    val id: String,
    val name: String,
    val url: String,
    val language: String = "ja",
    val level: String = "N3",
    val levelNote: String = "",
    val kind: NewsSourceKind = NewsSourceKind.RSS,
    val homepageUrl: String = "",
    val attribution: String = "",
    val builtIn: Boolean = true,
) {
    val isEasy: Boolean get() = kind == NewsSourceKind.NHK_EASY

    /** True when the app knows how to fetch a full article body for this source. */
    val supportsArticleFetch: Boolean get() = kind == NewsSourceKind.NHK_EASY
}

/** Built-in sources and helpers for constructing custom feeds. */
object NewsSources {
    const val NHK_EASY_ID = "nhk_easy"
    const val NHK_NEWS_ID = "nhk_news"

    // NHK moved News Web Easy from www3.nhk.or.jp to news.web.nhk (Next.js).
    // The old list URL 301-redirects to the new host, which answers with a
    // guest gate unless a short-lived public guest session cookie is present;
    // HttpNewsFetcher performs that authless handshake (see NhkEasySession).
    const val NHK_EASY_LIST_URL = NhkEasySession.LIST_URL
    const val NHK_EASY_HOME_URL = NhkEasySession.EASY_HOME_URL
    const val NHK_NEWS_RSS_URL = "https://news.web.nhk/n-data/conf/na/rss/cat0.xml"
    const val NHK_NEWS_HOME_URL = "https://news.web.nhk/newsweb/"

    val NHK_EASY = NewsSource(
        id = NHK_EASY_ID,
        name = "NHK News Web Easy",
        url = NHK_EASY_LIST_URL,
        language = "ja",
        level = "N4",
        levelNote = "N5-N4 easy",
        kind = NewsSourceKind.NHK_EASY,
        homepageUrl = NHK_EASY_HOME_URL,
        attribution = "NHK News Web Easy",
        builtIn = true,
    )

    val NHK_NEWS = NewsSource(
        id = NHK_NEWS_ID,
        name = "NHK News",
        url = NHK_NEWS_RSS_URL,
        language = "ja",
        level = "N3",
        levelNote = "N3+ normal",
        kind = NewsSourceKind.RSS,
        homepageUrl = NHK_NEWS_HOME_URL,
        attribution = "NHK News",
        builtIn = true,
    )

    /** Default feeds shown on a fresh install, in display order. */
    val defaults: List<NewsSource> = listOf(NHK_EASY, NHK_NEWS)

    /**
     * URL of an NHK News Web Easy article page from its news id
     * (for example `20261225de97456` or the older `k10014370031000` form).
     */
    fun easyArticleUrl(newsId: String): String {
        val id = newsId.trim()
        return "$NHK_EASY_HOME_URL$id/$id.html"
    }

    /** A user-added RSS or Atom feed. The feed type is detected when parsed. */
    fun customSource(
        id: String,
        name: String,
        url: String,
        language: String = "ja",
        level: String = "N3",
    ): NewsSource = NewsSource(
        id = id,
        name = name.trim().ifBlank { "RSS feed" },
        url = url.trim(),
        language = language,
        level = level,
        levelNote = "Custom feed",
        kind = NewsSourceKind.RSS,
        homepageUrl = url.trim(),
        attribution = name.trim(),
        builtIn = false,
    )
}

/**
 * One article. Feed-level fields (title, url, publishedAt, summary, images,
 * thumbnail) are filled from the list/feed parse; [bodyHtml] and [paragraphs]
 * are filled when the full article page is fetched (NHK Easy) or from the
 * feed description (RSS/Atom).
 *
 * [saved], [savedAt], [read] and [readAt] are user state merged in by
 * [NewsRepository]; they are persisted with the article in bookmarks/history.
 */
data class NewsArticle(
    val id: String,
    val title: String,
    val sourceId: String,
    val sourceName: String,
    val url: String,
    val publishedAt: Long? = null,
    val summary: String = "",
    val bodyHtml: String = "",
    val paragraphs: List<String> = emptyList(),
    val imageUrls: List<String> = emptyList(),
    val thumbnailUrl: String? = null,
    val level: String = "N3",
    val levelIsEstimate: Boolean = false,
    val language: String = "ja",
    val saved: Boolean = false,
    val read: Boolean = false,
    val fetchedAt: Long = 0L,
    val cachedAt: Long = 0L,
    val savedAt: Long? = null,
    val readAt: Long? = null,
) {
    val bodyText: String
        get() = paragraphs.joinToString("\n")

    val hasBody: Boolean
        get() = paragraphs.isNotEmpty()
}

/** A word the learner saved while reading news. Local only, exportable later. */
data class SavedWord(
    val id: String,
    val word: String,
    val reading: String = "",
    val meaning: String = "",
    val sentence: String = "",
    val articleId: String = "",
    val articleTitle: String = "",
    val articleUrl: String = "",
    val language: String = "ja",
    val savedAt: Long = 0L,
)

/**
 * How far a learner has scrolled through an analyzed article.
 * [sentenceIndex] is the highest global sentence index seen so far, and
 * [totalSentences] is the sentence count of the analyzed document.
 */
data class ArticleProgress(
    val sentenceIndex: Int = 0,
    val totalSentences: Int = 0,
    val updatedAt: Long = 0L,
) {
    val fraction: Float
        get() = if (totalSentences <= 0) 0f else ((sentenceIndex + 1).toFloat() / totalSentences).coerceIn(0f, 1f)

    val percent: Int
        get() = (fraction * 100f).toInt().coerceIn(0, 100)

    val finished: Boolean
        get() = totalSentences > 0 && sentenceIndex >= totalSentences - 1

    val started: Boolean
        get() = totalSentences > 0 && (sentenceIndex > 0 || updatedAt > 0L)
}

/**
 * Outcome of loading a feed or an article. [error] is non-null when a network
 * or parse failure happened; cached content may still be present alongside it
 * (offline fallback), in which case [fromCache] is true.
 */
data class NewsFeedResult(
    val sourceId: String,
    val articles: List<NewsArticle> = emptyList(),
    val fromCache: Boolean = false,
    val stale: Boolean = false,
    val fetchedAt: Long? = null,
    val error: String? = null,
)

data class NewsArticleResult(
    val article: NewsArticle,
    val fromCache: Boolean = false,
    val stale: Boolean = false,
    val error: String? = null,
)

/**
 * Everything the learner has accumulated locally: bookmarks, read history,
 * saved words, reading progress, custom feeds and the first-use notice flag.
 */
data class NewsSnapshot(
    val saved: List<NewsArticle> = emptyList(),
    val history: List<NewsArticle> = emptyList(),
    val words: List<SavedWord> = emptyList(),
    val progress: Map<String, ArticleProgress> = emptyMap(),
    val customSources: List<NewsSource> = emptyList(),
    val noticeAcknowledged: Boolean = false,
) {
    private val savedById: Map<String, NewsArticle> by lazy { saved.associateBy { it.id } }
    private val readById: Map<String, NewsArticle> by lazy { history.associateBy { it.id } }

    val savedIds: Set<String> get() = savedById.keys
    val readIds: Set<String> get() = readById.keys

    /** Merge saved/read state onto a freshly parsed or cached article. */
    fun applyTo(article: NewsArticle): NewsArticle {
        val bookmark = savedById[article.id]
        val readEntry = readById[article.id]
        return article.copy(
            saved = bookmark != null,
            savedAt = bookmark?.savedAt ?: article.savedAt,
            read = readEntry != null || article.read,
            readAt = readEntry?.readAt ?: article.readAt,
        )
    }

    fun isWordSaved(wordId: String): Boolean = words.any { it.id == wordId }
}

/** What is currently stored on disk for offline reading. */
data class OfflineInfo(
    val cachedFeeds: Int = 0,
    val feedCacheBytes: Long = 0L,
    val cachedArticles: Int = 0,
    val articleCacheBytes: Long = 0L,
    val savedArticles: Int = 0,
    val savedArticlesWithBody: Int = 0,
    val savedWords: Int = 0,
) {
    val totalBytes: Long get() = feedCacheBytes + articleCacheBytes
    val savedArticlesMissingBody: Int get() = (savedArticles - savedArticlesWithBody).coerceAtLeast(0)
}

/** Outcome of [NewsRepository.downloadSavedForOffline]. */
data class OfflineDownloadReport(
    val attempted: Int = 0,
    val downloaded: Int = 0,
    val failed: Int = 0,
)

/**
 * Language-code handling shared by the news feed, reader, lookup and TTS.
 *
 * Sources store free-form language tags ("ja", "zh", "zh-Hant", "zh-TW",
 * "zh_HK", "en", ...). Resolution goes through [SourceLangId.fromCode] after
 * normalising underscores, so Traditional Chinese regions (TW/HK/MO) and the
 * Hant script both select [SourceLangId.ZH_HANT] while Simplified Chinese
 * variants select [SourceLangId.ZH].
 */
object NewsLanguages {
    /** Canonical language choices offered when adding a custom feed. */
    val customFeedChoices: List<String> = listOf("ja", "zh", "zh-Hant", "en")

    fun sourceLangId(language: String?): SourceLangId? {
        val raw = language?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return SourceLangId.fromCode(raw.replace('_', '-'))
    }

    fun isChinese(language: String?): Boolean {
        val id = sourceLangId(language) ?: return false
        return id == SourceLangId.ZH || id == SourceLangId.ZH_HANT
    }

    fun isTraditionalChinese(language: String?): Boolean =
        sourceLangId(language) == SourceLangId.ZH_HANT

    /**
     * Canonical stored form of [language] (for example "zh-TW" -> "zh-Hant",
     * "ja_JP" -> "ja"). Unknown tags are kept (trimmed, underscore -> hyphen)
     * and blank input falls back to [fallback].
     */
    fun canonical(language: String?, fallback: String = "ja"): String {
        val raw = language?.trim().orEmpty()
        if (raw.isEmpty()) return fallback
        return sourceLangId(raw)?.code ?: raw.replace('_', '-')
    }
}

/** Stable id helpers. Feed URLs are hashed so ids survive app restarts. */
object NewsIds {
    fun sha1Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun feedArticleId(sourceId: String, key: String): String =
        "f_" + sha1Hex("$sourceId|$key").take(16)

    fun customSourceId(url: String): String = "custom_" + sha1Hex(url.trim()).take(8)

    fun savedWordId(articleId: String, word: String): String =
        "w_" + sha1Hex("$articleId|$word").take(16)

    /** Keep ids safe for cache file names. */
    fun safeFileName(id: String): String {
        val cleaned = id.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(80)
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "item_" + sha1Hex(id).take(12) else cleaned
    }
}
