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

    const val KO_NOCUT_ID = "ko_nocut"
    const val KO_BBC_ID = "ko_bbc"
    const val KO_NOCUT_RSS_URL = "https://rss.nocutnews.co.kr/nocutnews.xml"
    const val KO_NOCUT_HOME_URL = "https://www.nocutnews.co.kr"
    const val KO_BBC_RSS_URL = "https://feeds.bbci.co.uk/korean/rss.xml"
    const val KO_BBC_HOME_URL = "https://www.bbc.com/korean"

    // Korean feeds are rated on the CEFR band (A1-C2), not JLPT: the Korean
    // source-language engine has no JLPT grammar matching and Hangul carries
    // none of the kanji-density signal the Japanese estimate relies on.
    // Nocut News carries the full article text in its RSS description; BBC
    // News Korea is summary-only, so both sit in the intermediate band.
    val KO_NOCUT = NewsSource(
        id = KO_NOCUT_ID,
        name = "노컷뉴스",
        url = KO_NOCUT_RSS_URL,
        language = "ko",
        level = "B1",
        levelNote = "B1-B2 intermediate",
        kind = NewsSourceKind.RSS,
        homepageUrl = KO_NOCUT_HOME_URL,
        attribution = "노컷뉴스",
        builtIn = true,
    )

    val KO_BBC = NewsSource(
        id = KO_BBC_ID,
        name = "BBC News 코리아",
        url = KO_BBC_RSS_URL,
        language = "ko",
        level = "B1",
        levelNote = "B1-B2 intermediate",
        kind = NewsSourceKind.RSS,
        homepageUrl = KO_BBC_HOME_URL,
        attribution = "BBC News 코리아",
        builtIn = true,
    )

    const val TH_BBC_ID = "th_bbc"
    const val TH_BBC_RSS_URL = "https://feeds.bbci.co.uk/thai/rss.xml"
    const val TH_BBC_HOME_URL = "https://www.bbc.com/thai"

    // Thai learners get a Thai-language feed, never the Japanese NHK pair.
    // Thai uses the CEFR band (A1-C2), not JLPT: there is no Thai JLPT and
    // Thai script carries none of the kanji-density signal. BBC News ไทย is
    // the same BBC RSS family as the Korean and Chinese feeds and is
    // summary-only, so it sits in the intermediate band.
    val TH_BBC = NewsSource(
        id = TH_BBC_ID,
        name = "BBC News ไทย",
        url = TH_BBC_RSS_URL,
        language = "th",
        level = "B1",
        levelNote = "B1-B2 intermediate",
        kind = NewsSourceKind.RSS,
        homepageUrl = TH_BBC_HOME_URL,
        attribution = "BBC News ไทย",
        builtIn = true,
    )

    const val ZH_NYT_ID = "zh_nyt"
    const val ZH_BBC_ID = "zh_bbc"
    const val ZH_NYT_RSS_URL = "https://cn.nytimes.com/rss/"
    const val ZH_NYT_HOME_URL = "https://cn.nytimes.com/"
    const val ZH_BBC_RSS_URL = "https://feeds.bbci.co.uk/zhongwen/trad/rss.xml"
    const val ZH_BBC_HOME_URL = "https://www.bbc.com/zhongwen/trad"

    // Chinese learners get Chinese-language feeds, never the Japanese NHK
    // pair. The simplified and traditional streams stay separate too:
    // NYT Chinese publishes in Simplified Chinese and BBC Chinese in
    // Traditional Chinese, matching the two Chinese source languages.
    val ZH_NYT = NewsSource(
        id = ZH_NYT_ID,
        name = "纽约时报中文网",
        url = ZH_NYT_RSS_URL,
        language = "zh",
        level = "HSK 4",
        levelNote = "HSK 4-6",
        kind = NewsSourceKind.RSS,
        homepageUrl = ZH_NYT_HOME_URL,
        attribution = "纽约时报中文网",
        builtIn = true,
    )

    val ZH_BBC = NewsSource(
        id = ZH_BBC_ID,
        name = "BBC News 中文",
        url = ZH_BBC_RSS_URL,
        language = "zh-Hant",
        level = "HSK 4",
        levelNote = "HSK 4-6",
        kind = NewsSourceKind.RSS,
        homepageUrl = ZH_BBC_HOME_URL,
        attribution = "BBC News 中文",
        builtIn = true,
    )

    /** Default feeds shown on a fresh install, in display order. */
    val defaults: List<NewsSource> = listOf(NHK_EASY, NHK_NEWS)

    /** Built-in feeds for Korean learners, in display order. */
    val koreanDefaults: List<NewsSource> = listOf(KO_NOCUT, KO_BBC)

    /** Built-in feed for Thai learners. */
    val thaiDefaults: List<NewsSource> = listOf(TH_BBC)

    /** Built-in feeds for Simplified and Traditional Chinese learners. */
    val chineseSimplifiedDefaults: List<NewsSource> = listOf(ZH_NYT)
    val chineseTraditionalDefaults: List<NewsSource> = listOf(ZH_BBC)
    val chineseDefaults: List<NewsSource> = listOf(ZH_NYT, ZH_BBC)

    /**
     * Built-in feeds for the learner's current source language. Korean
     * learners get the Korean feeds, Thai learners get the Thai feed, Chinese
     * learners get the Chinese feed for their script (never Japanese NHK
     * feeds), and every other language keeps [defaults].
     */
    fun defaultsFor(sourceLang: SourceLangId?): List<NewsSource> = when (sourceLang) {
        SourceLangId.KO -> koreanDefaults
        SourceLangId.TH -> thaiDefaults
        SourceLangId.ZH -> chineseSimplifiedDefaults
        SourceLangId.ZH_HANT -> chineseTraditionalDefaults
        else -> defaults
    }

    /** String-tag overload ("ko", "ko-KR", "ja", "zh-Hant", ...) of [defaultsFor]. */
    fun defaultsFor(sourceLang: String): List<NewsSource> =
        defaultsFor(NewsLanguages.sourceLangId(sourceLang))

    /**
     * Short, language-neutral level note shown under the source chips.
     * Built-in CEFR feeds (Korean, Thai) store a note like
     * "B1-B2 intermediate": the English word "intermediate" is dropped so a
     * Thai UI shows the localized "feed TH, level B1-B2" label instead of
     * mixing English copy. Custom feeds show their level band only.
     */
    fun displayLevelNote(source: NewsSource): String {
        if (!source.builtIn) return source.level.ifBlank { source.levelNote }
        val note = source.levelNote.trim()
        return when {
            NewsLanguages.isThai(source.language) || NewsLanguages.isKorean(source.language) ->
                note.substringBefore(' ').ifBlank { source.level }
            note.isNotBlank() -> note
            else -> source.level
        }
    }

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
    ): NewsSource {
        // Korean and Thai use CEFR and Chinese uses HSK: the JLPT default
        // ("N3") must never show a Japanese test label on a Korean, Thai or
        // Chinese card.
        val resolvedLevel = when {
            NewsLanguages.isChinese(language) && !level.trim().uppercase().startsWith("HSK") -> "HSK 4"
            // Any legacy JLPT band (not only the old default "N3") saved on a
            // Korean/Thai/English feed becomes the CEFR default instead of
            // leaking an N-label onto a feed that has no JLPT level.
            (NewsLanguages.isKorean(language) || NewsLanguages.isThai(language) || NewsLanguages.isEnglish(language)) &&
                !NewsLanguages.isCefrLevel(level) -> NewsTextAnalyzer.defaultLevelFor(language)
            else -> level
        }
        return NewsSource(
            id = id,
            name = name.trim().ifBlank { "RSS feed" },
            url = url.trim(),
            language = language,
            level = resolvedLevel,
            levelNote = "Custom feed",
            kind = NewsSourceKind.RSS,
            homepageUrl = url.trim(),
            attribution = name.trim(),
            builtIn = false,
        )
    }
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
 * "zh_HK", "ko", "ko-KR", "en", "th", "th-TH", ...). Resolution goes through [SourceLangId.fromCode] after
 * normalising underscores, so Traditional Chinese regions (TW/HK/MO) and the
 * Hant script both select [SourceLangId.ZH_HANT] while Simplified Chinese
 * variants select [SourceLangId.ZH].
 */
object NewsLanguages {
    /** Canonical language choices offered when adding a custom feed. */
    val customFeedChoices: List<String> = listOf("ja", "zh", "zh-Hant", "ko", "en", "th")

    fun sourceLangId(language: String?): SourceLangId? {
        val raw = language?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return SourceLangId.fromCode(raw.replace('_', '-'))
    }

    fun isChinese(language: String?): Boolean {
        val id = sourceLangId(language) ?: return false
        return id == SourceLangId.ZH || id == SourceLangId.ZH_HANT
    }

    fun isKorean(language: String?): Boolean = sourceLangId(language) == SourceLangId.KO

    fun isThai(language: String?): Boolean = sourceLangId(language) == SourceLangId.TH

    fun isEnglish(language: String?): Boolean = sourceLangId(language) == SourceLangId.EN

    /** True for CEFR bands A1-C2 (Korean/Thai feeds, estimates and cached articles). */
    fun isCefrLevel(level: String?): Boolean =
        level?.trim()?.uppercase() in CEFR_LEVELS

    private val CEFR_LEVELS = setOf("A1", "A2", "B1", "B2", "C1", "C2")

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
