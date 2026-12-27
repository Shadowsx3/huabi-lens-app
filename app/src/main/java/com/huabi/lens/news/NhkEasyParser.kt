package com.huabi.lens.news

/**
 * Parsers for NHK Easy (now "NHKやさしいことばニュース" at news.web.nhk): the
 * public JSON list (`/news/easy/news-list.json`) and the easy article pages
 * (`/news/easy/<news_id>/<news_id>.html`).
 *
 * The JSON list now ships as one list holding a single map keyed by date
 * (`{"2026-12-25": [ {news_id, title, news_prearranged_time, ...}, ... ]}`),
 * and older shapes (a list of date groups, a single object, or a flat article
 * list) may still show up, so [parseList] walks the document and accepts any
 * object carrying a news id and a title, carrying the date group down as the
 * published-date fallback. The article extractor prefers the usual content
 * containers (`article-body` on the current easy pages, `news-main-body` on
 * older ones) and falls back to all `<p>` elements, always dropping scripts,
 * ads/navigation boilerplate, ruby `<rt>` readings (the reader adds its own)
 * and resolving relative URLs.
 */
object NhkEasyParser {

    private const val ORIGIN = "https://news.web.nhk"
    private const val NEWS_BASE = "$ORIGIN/news/"
    private const val EASY_BASE = "$ORIGIN/news/easy/"

    private val ID_PATTERN = Regex("^[A-Za-z0-9_-]{2,80}$")
    private val DATE_ONLY_LINE = Regex("^\\d{4}年\\d{1,2}月\\d{1,2}日(\\s*\\d{1,2}時\\d{1,2}分)?$")
    private val DATE_KEY = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    private val CONTENT_HINTS = listOf(
        "news-main-body", "article-body", "news-body", "news-content", "article-content",
        "main-body", "news-detail", "news-article", "content-body", "article", "main",
    )

    /**
     * Parse the NHK Easy JSON list into articles sorted newest first.
     * Tolerant to key-name and shape variations; never throws on a single
     * malformed entry (it is skipped), but throws [NewsJsonException] when
     * the document itself is not JSON.
     */
    fun parseList(
        jsonText: String,
        source: NewsSource = NewsSources.NHK_EASY,
        now: Long = System.currentTimeMillis(),
    ): List<NewsArticle> {
        val root = NewsJson.parse(jsonText)
        val found = ArrayList<Pair<Map<String, Any?>, String?>>()
        collectArticles(root, null, found)
        val out = ArrayList<NewsArticle>(found.size)
        val seen = HashSet<String>()
        for ((map, dateHint) in found) {
            val article = toArticle(map, dateHint, source, now) ?: continue
            if (seen.add(article.id)) out.add(article)
        }
        return out.sortedWith(compareByDescending<NewsArticle> { it.publishedAt ?: Long.MIN_VALUE }).take(MAX_ARTICLES)
    }

    private fun collectArticles(node: Any?, dateHint: String?, out: MutableList<Pair<Map<String, Any?>, String?>>) {
        when (node) {
            is List<*> -> for (item in node) collectArticles(item, dateHint, out)
            is Map<*, *> -> {
                val map = LinkedHashMap<String, Any?>(node.size)
                for ((k, v) in node) if (k != null) map[k.toString()] = v
                if (looksLikeArticle(map)) {
                    out.add(map to dateHint)
                    return
                }
                val groupDate = firstValue(map, "newsDate", "news_date", "date")?.jsonString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: dateHint
                for ((key, value) in map) {
                    if (value !is List<*> && value !is Map<*, *>) continue
                    // Current list shape: each key of the outer map is an
                    // ISO date ("2026-12-25") whose value is that day's list.
                    val childDate = if (DATE_KEY.matches(key)) key else groupDate
                    collectArticles(value, childDate, out)
                }
            }
            else -> Unit
        }
    }

    private fun looksLikeArticle(map: Map<String, Any?>): Boolean {
        val hasId = firstValue(map, "news_id", "newsId", "news_id_with_news_web_easy", "id") != null
        val hasTitle = firstValue(map, "title", "news_title", "headline", "title_with_ruby") != null
        if (!hasId || !hasTitle) return false
        // Require at least one news-specific marker so arbitrary id/title objects
        // nested inside metadata are not mistaken for articles.
        return firstValue(
            map, "news_id", "newsId", "news_id_with_news_web_easy", "id", "headline",
            "news_prearranged_time", "news_publication_time", "published_at", "news_web_image_uri",
            "news_easy_image_uri", "news_url",
        ) != null
    }

    private fun toArticle(map: Map<String, Any?>, dateHint: String?, source: NewsSource, now: Long): NewsArticle? {
        val rawTitle = firstValue(map, "title", "news_title", "headline", "title_with_ruby")?.jsonString() ?: return null
        val title = cleanTitle(rawTitle)
        if (title.isBlank()) return null

        val hintId = firstValue(map, "news_id_with_news_web_easy", "news_id", "newsId")?.jsonString()?.trim()
        val fallbackId = firstValue(map, "id")?.jsonString()?.trim()
        val newsId = listOfNotNull(hintId, fallbackId).firstOrNull { ID_PATTERN.matches(it) }

        val explicitUrl = firstValue(map, "url", "link", "news_url", "article_url")?.jsonString()?.let {
            NewsHtml.resolveUrl(EASY_BASE, it)
        }
        val url = explicitUrl ?: newsId?.let { NewsSources.easyArticleUrl(it) }
        if (url.isNullOrBlank()) return null
        val id = newsId ?: NewsIds.feedArticleId(source.id, url)

        val publishedRaw = firstValue(
            map, "news_prearranged_time", "news_publication_time", "published_at", "publishedAt",
            "pubDate", "published", "date", "news_date",
        )?.jsonString() ?: dateHint
        val publishedAt = NewsDates.parseFlexible(publishedRaw)

        val imageRaw = firstValue(
            map, "news_web_image_uri", "news_easy_image_uri", "image", "image_url", "imageUrl",
            "thumbnail", "thumbnailUrl", "thumbnail_url", "news_web_image", "img",
        )?.jsonString()
        val thumbnail = resolveNhkImage(imageRaw, newsId)

        val summary = firstValue(map, "summary", "description", "digest", "news_summary", "lead", "news_lead")
            ?.jsonString()?.let { NewsHtml.stripTags(it) }.orEmpty()

        return NewsArticle(
            id = id,
            title = title,
            sourceId = source.id,
            sourceName = source.name,
            url = url,
            publishedAt = publishedAt,
            summary = summary,
            imageUrls = listOfNotNull(thumbnail),
            thumbnailUrl = thumbnail,
            level = source.level,
            levelIsEstimate = false,
            language = source.language,
            fetchedAt = now,
            cachedAt = now,
        )
    }

    private fun resolveNhkImage(raw: String?, newsId: String?): String? {
        if (raw.isNullOrBlank()) return null
        val value = NewsHtml.decodeEntities(raw).trim()
        if (value.isEmpty()) return null
        val resolved = when {
            value.startsWith("http://", true) || value.startsWith("https://", true) -> value
            value.startsWith("//") -> "https:$value"
            value.startsWith("/") -> ORIGIN + value
            value.startsWith("news/") -> NEWS_BASE + value.removePrefix("news/")
            newsId != null && value.contains('/') -> NewsHtml.resolveUrl(EASY_BASE, value)
            newsId != null -> NewsHtml.resolveUrl("$EASY_BASE$newsId/", value)
            else -> NewsHtml.resolveUrl(EASY_BASE, value)
        }
        return resolved?.takeIf { NewsHtml.isLikelyImageUrl(it) }
    }

    /**
     * Extract a full article from a NHK Easy HTML page. [baseUrl] is the final
     * URL after redirects and anchors relative links/images. Fields missing
     * from the page fall back to [baseArticle].
     */
    fun parseArticleHtml(
        html: String,
        baseArticle: NewsArticle,
        fetchedAt: Long = System.currentTimeMillis(),
        baseUrl: String = baseArticle.url,
    ): NewsArticle {
        val title = cleanTitle(
            NewsHtml.metaContent(html, "og:title", "twitter:title")
                ?: NewsHtml.firstTagText(html, "h1")
                ?: NewsHtml.firstTagText(html, "title")
                ?: "",
        ).ifBlank { baseArticle.title }

        val publishedAt = extractPublishedAt(html) ?: baseArticle.publishedAt

        val container = NewsHtml.extractContentHtml(html, CONTENT_HINTS)
        val contentHtml = container ?: ""
        var paragraphs = if (contentHtml.isNotBlank()) {
            NewsHtml.htmlToParagraphs(contentHtml, titleToDrop = title)
                .filterNot { DATE_ONLY_LINE.matches(it) }
                .filterNot { it == baseArticle.title }
        } else {
            emptyList()
        }
        if (paragraphs.isEmpty()) {
            paragraphs = NewsHtml.htmlToParagraphs(NewsHtml.extractParagraphHtmlFallback(html), titleToDrop = title)
                .filterNot { DATE_ONLY_LINE.matches(it) }
                .filterNot { it == baseArticle.title }
        }
        if (paragraphs.isEmpty()) paragraphs = baseArticle.paragraphs

        val bodyHtml = if (contentHtml.isNotBlank()) {
            val cleaned = NewsHtml.removeNoiseBlocks(
                NewsHtml.removeBlocks(contentHtml, "script", "style", "noscript", "iframe", "form", "nav", "footer", "aside"),
            )
            NewsHtml.stripRuby(cleaned).trim().take(MAX_BODY_HTML)
        } else {
            baseArticle.bodyHtml
        }

        val images = LinkedHashSet<String>()
        if (contentHtml.isNotBlank()) images.addAll(NewsHtml.extractImageUrls(contentHtml, baseUrl))
        NewsHtml.metaContent(html, "og:image", "twitter:image")?.let { og ->
            NewsHtml.resolveUrl(baseUrl, og)?.takeIf { NewsHtml.isLikelyImageUrl(it) }?.let { images.add(it) }
        }
        val imageList = if (images.isNotEmpty()) images.toList() else baseArticle.imageUrls
        val thumbnail = imageList.firstOrNull() ?: baseArticle.thumbnailUrl

        val summary = baseArticle.summary.ifBlank { paragraphs.firstOrNull()?.take(SUMMARY_MAX).orEmpty() }

        return baseArticle.copy(
            title = title,
            publishedAt = publishedAt,
            summary = summary,
            bodyHtml = bodyHtml,
            paragraphs = paragraphs,
            imageUrls = imageList,
            thumbnailUrl = thumbnail,
            fetchedAt = fetchedAt,
            cachedAt = fetchedAt,
        )
    }

    /** Decode raw page bytes (header/meta/Shift_JIS fallback) then parse. */
    fun parseArticleBytes(
        bytes: ByteArray,
        contentType: String?,
        baseArticle: NewsArticle,
        fetchedAt: Long = System.currentTimeMillis(),
        finalUrl: String = baseArticle.url,
    ): NewsArticle = parseArticleHtml(NewsCharset.decode(bytes, contentType), baseArticle, fetchedAt, finalUrl)

    /** Strip site suffixes and whitespace from a page/list title. */
    fun cleanTitle(raw: String): String {
        var title = NewsHtml.stripTags(raw).removePrefix("\uFEFF")
        title = Regex("\\s*[|｜]\\s*NHK.*$", RegexOption.IGNORE_CASE).replace(title, "")
        title = Regex("\\s+-\\s+NHK.*$", RegexOption.IGNORE_CASE).replace(title, "")
        title = Regex("\\s*[|｜]\\s*NEWS WEB EASY.*$", RegexOption.IGNORE_CASE).replace(title, "")
        return title.replace(Regex("\\s+"), " ").trim()
    }

    private fun extractPublishedAt(html: String): Long? {
        NewsHtml.metaContent(html, "article:published_time", "datePublished", "pubdate", "publishdate", "date")
            ?.let { NewsDates.parseFlexible(it) }?.let { return it }
        for (m in Regex("<time\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(html)) {
            val attrs = NewsHtml.parseAttributes(m.value)
            NewsDates.parseFlexible(attrs["datetime"])?.let { return it }
        }
        for (hint in listOf("news-date", "article-date", "publish-date", "published", "date")) {
            NewsHtml.firstElementTextByHint(html, hint)?.let { text ->
                NewsDates.parseFlexible(text)?.let { return it }
            }
        }
        return null
    }

    private fun firstValue(map: Map<String, Any?>, vararg keys: String): Any? {
        for (key in keys) {
            val direct = map[key]
            if (direct != null && direct !is Map<*, *> && direct !is List<*>) return direct
        }
        for (key in keys) {
            val lower = key.lowercase()
            for ((k, v) in map) {
                if (k.lowercase() == lower && v != null && v !is Map<*, *> && v !is List<*>) return v
            }
        }
        return null
    }

    /** The full public list currently spans about a year (600+ stories); keep the whole window for date filtering and paging. */
    const val MAX_ARTICLES = 1000
    private const val SUMMARY_MAX = 180
    private const val MAX_BODY_HTML = 150_000
}
