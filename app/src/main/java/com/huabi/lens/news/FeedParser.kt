package com.huabi.lens.news

/**
 * RSS 2.0 / Atom 1.0 feed parser for general news sources and custom user
 * feeds. Works on the raw XML string with tolerant tag scanning, so it
 * accepts namespaced tags (`dc:date`, `media:thumbnail`, `content:encoded`),
 * CDATA, self-closing Atom links and minor malformed markup.
 *
 * RSS/Atom items carry a headline, link, date, summary/description and
 * sometimes a thumbnail. The description HTML becomes the article's readable
 * paragraphs; full-text extraction is reserved for sources the app knows how
 * to parse (NHK Easy) or the user's browser through the attribution link.
 */
object FeedParser {

    enum class FeedFormat { RSS, ATOM }

    data class ParsedFeed(
        val title: String = "",
        val articles: List<NewsArticle> = emptyList(),
        val format: FeedFormat = FeedFormat.RSS,
    )

    private const val MAX_ARTICLES = 80
    private const val MAX_BODY_HTML = 60_000
    private const val SUMMARY_MAX = 180

    fun parse(
        xmlText: String,
        source: NewsSource,
        now: Long = System.currentTimeMillis(),
        baseUrl: String = source.url,
    ): ParsedFeed {
        val xml = xmlText.removePrefix("\uFEFF")
        val isAtom = Regex("<feed\\b", RegexOption.IGNORE_CASE).containsMatchIn(xml) &&
            !Regex("<rss\\b|<rdf:RDF", RegexOption.IGNORE_CASE).containsMatchIn(xml)
        val format = if (isAtom) FeedFormat.ATOM else FeedFormat.RSS
        val head = feedHead(xml, format)
        val feedTitle = rawTag(head, "title")?.let { cleanText(it) }.orEmpty()
        // Relative item links resolve against the channel's site link when one
        // exists (common in hand-written feeds), then the feed URL itself.
        val siteLink = if (format == FeedFormat.ATOM) atomFeedLink(head) else rssFeedLink(head)
        val linkBase = siteLink?.let { NewsHtml.resolveUrl(baseUrl, it) } ?: baseUrl
        val blockRegex = if (isAtom) {
            Regex("<entry\\b[^>]*>(.*?)</entry\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        } else {
            Regex("<item\\b[^>]*>(.*?)</item\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        }
        val out = ArrayList<NewsArticle>()
        val seen = HashSet<String>()
        for (match in blockRegex.findAll(xml)) {
            val article = parseEntry(match.groupValues[1], isAtom, source, now, linkBase) ?: continue
            if (seen.add(article.id)) out.add(article)
            if (out.size >= MAX_ARTICLES) break
        }
        val sorted = out.sortedWith(compareByDescending<NewsArticle> { it.publishedAt ?: Long.MIN_VALUE })
        return ParsedFeed(title = feedTitle, articles = sorted, format = format)
    }

    private fun feedHead(xml: String, format: FeedFormat): String {
        if (format != FeedFormat.RSS) return xml
        val cut = Regex("<item\\b", RegexOption.IGNORE_CASE).find(xml)?.range?.first ?: xml.length
        return xml.substring(0, cut)
    }

    private fun rssFeedLink(head: String): String? =
        rawTag(head, "link")?.let { cleanText(it) }?.takeIf { it.isNotBlank() }

    private fun atomFeedLink(head: String): String? {
        var fallback: String? = null
        for (m in Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(head)) {
            val attrs = NewsHtml.parseAttributes(m.value)
            val href = attrs["href"]?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val rel = attrs["rel"]?.trim()?.lowercase().orEmpty()
            if (rel.isEmpty() || rel == "alternate") return href
            if (fallback == null && rel != "self" && rel != "replies") fallback = href
        }
        return fallback
    }

    private fun parseEntry(
        block: String,
        atom: Boolean,
        source: NewsSource,
        now: Long,
        baseUrl: String,
    ): NewsArticle? {
        val rawTitle = rawTag(block, "title") ?: return null
        val title = cleanText(rawTitle)
        if (title.isBlank()) return null

        val linkRaw = if (atom) atomLink(block) else rssLink(block)
        val url = NewsHtml.resolveUrl(baseUrl, linkRaw?.let { cleanText(it) }) ?: return null

        val guidRaw = rawTag(block, "id") ?: rawTag(block, "guid")
        val guid = guidRaw?.let { cleanText(it) }?.takeIf { it.isNotBlank() }
        val id = NewsIds.feedArticleId(source.id, guid ?: url)

        val publishedRaw = listOf("pubDate", "dc:date", "published", "updated", "issued", "modified", "date", "created")
            .firstNotNullOfOrNull { tag -> rawTag(block, tag)?.let { cleanText(it) }?.takeIf { it.isNotBlank() } }
        val publishedAt = NewsDates.parseFlexible(publishedRaw)

        val descriptionHtml = if (atom) {
            rawTag(block, "content") ?: rawTag(block, "summary") ?: rawTag(block, "description")
        } else {
            rawTag(block, "content:encoded") ?: rawTag(block, "description") ?: rawTag(block, "summary")
        }?.let { NewsHtml.decodeEntities(it) }.orEmpty()

        val paragraphs = NewsHtml.htmlToParagraphs(descriptionHtml, titleToDrop = title)
        val bodyHtml = if (descriptionHtml.isNotBlank()) {
            NewsHtml.removeBlocks(descriptionHtml, "script", "style", "noscript", "iframe", "form").trim().take(MAX_BODY_HTML)
        } else {
            ""
        }
        val summary = paragraphs.firstOrNull()?.take(SUMMARY_MAX).orEmpty()

        val images = LinkedHashSet<String>()
        // Description images resolve against the item's own page, not the feed URL.
        extractFeedImages(block, descriptionHtml, url, images)
        val imageList = images.toList()
        val thumbnail = imageList.firstOrNull()

        return NewsArticle(
            id = id,
            title = title,
            sourceId = source.id,
            sourceName = source.name,
            url = url,
            publishedAt = publishedAt,
            summary = summary,
            bodyHtml = bodyHtml,
            paragraphs = paragraphs,
            imageUrls = imageList,
            thumbnailUrl = thumbnail,
            level = source.level,
            levelIsEstimate = false,
            language = source.language,
            fetchedAt = now,
            cachedAt = now,
        )
    }

    private fun rssLink(block: String): String? {
        val textLink = rawTag(block, "link")?.let { cleanText(it) }
        if (!textLink.isNullOrBlank() && NewsHtml.isHttpUrl(textLink)) return textLink
        if (!textLink.isNullOrBlank() && textLink.startsWith("/")) return textLink
        // Some feeds use Atom-style self-closing links inside RSS items.
        for (m in Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(block)) {
            val attrs = NewsHtml.parseAttributes(m.value)
            val href = attrs["href"]?.trim()
            if (!href.isNullOrBlank()) return href
        }
        val guidTag = Regex("<guid\\b[^>]*>", RegexOption.IGNORE_CASE).find(block)?.value
        val attrs = guidTag?.let { NewsHtml.parseAttributes(it) }
        if (attrs?.get("ispermalink")?.equals("false", ignoreCase = true) == true) return null
        val guid = rawTag(block, "guid")?.let { cleanText(it) }
        return guid?.takeIf { NewsHtml.isHttpUrl(it) }
    }

    private fun atomLink(block: String): String? {
        var fallback: String? = null
        for (m in Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(block)) {
            val attrs = NewsHtml.parseAttributes(m.value)
            val href = attrs["href"]?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val rel = attrs["rel"]?.trim()?.lowercase().orEmpty()
            if (rel.isEmpty() || rel == "alternate") return href
            if (fallback == null && rel != "self" && rel != "enclosure" && rel != "replies") fallback = href
        }
        if (fallback != null) return fallback
        val id = rawTag(block, "id")?.let { cleanText(it) }
        return id?.takeIf { NewsHtml.isHttpUrl(it) }
    }

    private fun extractFeedImages(block: String, descriptionHtml: String, baseUrl: String, out: MutableSet<String>) {
        // Enclosures and Media RSS elements describe the item's image directly.
        val tagRegex = Regex("<(enclosure|media:thumbnail|media:content|itunes:image)\\b[^>]*>", RegexOption.IGNORE_CASE)
        for (m in tagRegex.findAll(block)) {
            val tag = m.groupValues[1].lowercase()
            val attrs = NewsHtml.parseAttributes(m.value)
            val raw = attrs["url"] ?: attrs["href"] ?: continue
            val type = attrs["type"]?.lowercase().orEmpty()
            val medium = attrs["medium"]?.lowercase().orEmpty()
            if (medium == "video" || medium == "audio" || type.startsWith("video/") || type.startsWith("audio/")) continue
            val isImage = when (tag) {
                "enclosure" -> type.startsWith("image/") || (type.isEmpty() && hasImageExtension(raw))
                "media:content" -> medium == "image" || type.startsWith("image/") ||
                    (medium.isEmpty() && type.isEmpty() && hasImageExtension(raw))
                // media:thumbnail and itunes:image are images by definition.
                else -> true
            }
            if (!isImage) continue
            val resolved = NewsHtml.resolveUrl(baseUrl, raw) ?: continue
            if (NewsHtml.isLikelyImageUrl(resolved)) out.add(resolved)
            if (out.size >= 3) return
        }
        // Then images embedded in the description/summary HTML.
        for (url in NewsHtml.extractImageUrls(descriptionHtml, baseUrl)) {
            out.add(url)
            if (out.size >= 3) return
        }
    }

    private fun hasImageExtension(raw: String): Boolean {
        val clean = raw.substringBefore('?').substringBefore('#').lowercase()
        return clean.endsWith(".jpg") || clean.endsWith(".jpeg") || clean.endsWith(".png") ||
            clean.endsWith(".webp") || clean.endsWith(".gif") || clean.endsWith(".bmp") || clean.endsWith(".avif")
    }

    /**
     * Inner text of the first `<tag ...>...</tag>` in [block], with CDATA
     * wrappers removed. Entities stay encoded for the caller to decode.
     */
    private fun rawTag(block: String, tag: String): String? {
        val regex = Regex("<" + Regex.escape(tag) + "\\b[^>]*>(.*?)</" + Regex.escape(tag) + "\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val raw = regex.find(block)?.groupValues?.getOrNull(1) ?: return null
        return unwrapCdata(raw).trim().takeIf { it.isNotEmpty() }
    }

    private fun unwrapCdata(raw: String): String {
        val open = "<![CDATA["
        val close = "]]>"
        var s = raw.trim()
        if (s.startsWith(open)) {
            val end = s.lastIndexOf(close)
            if (end > open.length) s = s.substring(open.length, end)
        }
        return s.replace(open, "").replace(close, "")
    }

    /** Decode entities, drop tags and collapse whitespace. */
    fun cleanText(raw: String): String = NewsHtml.stripTags(unwrapCdata(raw))
}
