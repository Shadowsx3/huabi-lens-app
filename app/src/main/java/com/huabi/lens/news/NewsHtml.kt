package com.huabi.lens.news

import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Byte-to-text decoding with the fallbacks Japanese news sites need:
 * charset from the HTTP header, then a `<meta charset>` sniff, then UTF-8, then
 * Shift_JIS (pages that mislabel or omit their encoding). Missing glyphs never
 * crash a load; the strict pass is only used to choose the most plausible
 * candidate.
 */
object NewsCharset {

    private val SHIFT_JIS: Charset = runCatching { Charset.forName("Shift_JIS") }.getOrElse { Charsets.UTF_8 }

    fun decode(bytes: ByteArray, contentType: String? = null): String {
        if (bytes.isEmpty()) return ""
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        val declared = declaredCharset(bytes, contentType)
        if (declared != null) {
            strictDecode(bytes, declared)?.let { return it }
            // A page claiming UTF-8 that is really Shift_JIS shows up as broken
            // replacement characters in a lenient UTF-8 decode.
            if (declared == Charsets.UTF_8) {
                strictDecode(bytes, SHIFT_JIS)?.let { return it }
            }
            return lenientDecode(bytes, declared)
        }
        strictDecode(bytes, Charsets.UTF_8)?.let { return it }
        strictDecode(bytes, SHIFT_JIS)?.let { return it }
        return lenientDecode(bytes, Charsets.UTF_8)
    }

    fun declaredCharset(bytes: ByteArray, contentType: String?): Charset? {
        charsetFromContentType(contentType)?.let { return it }
        val probe = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1).lowercase()
        val meta = Regex("<meta[^>]+charset\\s*=\\s*[\"']?\\s*([a-z0-9._\\-]+)").find(probe)
            ?: Regex("<meta[^>]+content\\s*=\\s*[\"'][^\"']*charset\\s*=\\s*([a-z0-9._\\-]+)").find(probe)
        return charsetForName(meta?.groupValues?.getOrNull(1))
    }

    fun charsetFromContentType(contentType: String?): Charset? {
        if (contentType.isNullOrBlank()) return null
        val m = Regex("charset\\s*=\\s*[\"']?\\s*([A-Za-z0-9._\\-]+)", RegexOption.IGNORE_CASE).find(contentType) ?: return null
        return charsetForName(m.groupValues.getOrNull(1))
    }

    fun charsetForName(name: String?): Charset? {
        if (name.isNullOrBlank()) return null
        val n = name.trim().lowercase().trim('"', '\'')
        val mapped = when (n) {
            "shift_jis", "shift-jis", "sjis", "x-sjis", "ms932", "ms_kanji", "windows-31j", "cp932", "csshiftjis" -> "Shift_JIS"
            "utf8", "utf-8" -> "UTF-8"
            "euc-jp", "eucjp", "x-euc-jp" -> "EUC-JP"
            // Chinese legacy encodings: GB2312/GBK pages routinely carry
            // GBK/GB18030 characters beyond the declared subset, so decode
            // through the GB18030 superset (which covers all three).
            "gb2312", "gb_2312-80", "gbk", "x-gbk", "gb18030", "cp936", "ms936", "windows-936", "euc-cn", "x-euc-cn" -> "GB18030"
            // Big5-HKSCS is a superset of Big5 (Hong Kong feed characters);
            // fall back to plain Big5 where the platform lacks HKSCS.
            "big5", "big5-hkscs", "x-x-big5", "cp950", "ms950" -> "Big5-HKSCS"
            "latin1", "iso-8859-1", "iso8859-1" -> "ISO-8859-1"
            "windows-1252", "cp1252" -> "windows-1252"
            else -> n
        }
        return runCatching { Charset.forName(mapped) }.getOrNull()
            ?: runCatching { Charset.forName(n) }.getOrNull()
            ?: runCatching { Charset.forName("Big5") }.getOrNull().takeIf { mapped == "Big5-HKSCS" }
    }

    private fun strictDecode(bytes: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (e: CharacterCodingException) {
        null
    } catch (e: Exception) {
        null
    }

    private fun lenientDecode(bytes: ByteArray, charset: Charset): String =
        runCatching { String(bytes, charset) }.getOrDefault(String(bytes, Charsets.UTF_8))
}

/**
 * Tolerant HTML helpers shared by the NHK Easy page extractor and the feed
 * parsers. Regex/tag-scan based on purpose: news pages are messy, and the
 * reader only needs clean paragraphs, a title, a date and image URLs.
 */
object NewsHtml {

    private val TAG_OPEN = Regex("<([A-Za-z][A-Za-z0-9]*)\\b([^>]*)>")
    private val VOID_TAGS = setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr",
    )

    private val NAMED_ENTITIES = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "ndash" to "-", "mdash" to "-", "hellip" to "...", "laquo" to "«", "raquo" to "»",
        "ldquo" to "\"", "rdquo" to "\"", "lsquo" to "'", "rsquo" to "'", "middot" to "·",
        "times" to "×", "divide" to "÷", "copy" to "(c)", "reg" to "(R)", "trade" to "(TM)",
        "yen" to "¥", "deg" to "°", "plusmn" to "±", "frac12" to "1/2", "frac14" to "1/4",
        "sup2" to "²", "sup3" to "³", "bull" to "•", "prime" to "'", "Prime" to "\"",
        "larr" to "<-", "rarr" to "->", "uarr" to "^", "darr" to "v", "harr" to "<->",
        "ensp" to " ", "emsp" to " ", "thinsp" to " ", "zwnj" to "", "zwj" to "",
    )

    /** Decode named and numeric HTML entities. Dashed entities become hyphens. */
    fun decodeEntities(text: String): String {
        if (text.indexOf('&') < 0) return text
        val regex = Regex("&(#x?[0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]{1,12});")
        return regex.replace(text) { m ->
            val body = m.groupValues[1]
            if (body.startsWith("#")) {
                val code = if (body.startsWith("#x") || body.startsWith("#X")) {
                    body.substring(2).toIntOrNull(16)
                } else {
                    body.substring(1).toIntOrNull()
                }
                if (code == null || code <= 0 || code > 0x10FFFF || code in 0xD800..0xDFFF) {
                    m.value
                } else {
                    when (code) {
                        0x2014, 0x2013 -> "-"
                        0x00A0 -> " "
                        else -> String(Character.toChars(code))
                    }
                }
            } else {
                NAMED_ENTITIES[body] ?: NAMED_ENTITIES[body.lowercase()] ?: m.value
            }
        }
    }

    /** Remove complete blocks of [tags] plus HTML comments. */
    fun removeBlocks(html: String, vararg tags: String): String {
        var out = html
        for (tag in tags) {
            out = Regex("<$tag\\b[^>]*>.*?</$tag\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .replace(out, " ")
            out = Regex("<$tag\\b[^>]*/>", RegexOption.IGNORE_CASE).replace(out, " ")
        }
        out = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL).replace(out, " ")
        return out
    }

    /** Drop `<rt>` readings and `<rp>` fallback parentheses so base text stays. */
    fun stripRuby(html: String): String {
        var out = Regex("<rt\\b[^>]*>.*?</rt\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).replace(html, "")
        out = Regex("<rp\\b[^>]*>.*?</rp\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).replace(out, "")
        return out
    }

    /** Plain single-line text from an HTML fragment. */
    fun stripTags(html: String): String {
        var s = stripRuby(html)
        s = Regex("<[^>]+>", RegexOption.DOT_MATCHES_ALL).replace(s, "")
        s = decodeEntities(s)
        return s.replace('\u00A0', ' ').replace(Regex("\\s+"), " ").trim()
    }

    /** Attributes of one opening tag (`<a class="x" href='y'>`). Keys are lowercase. */
    fun parseAttributes(tag: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val regex = Regex("([A-Za-z_:][-A-Za-z0-9_:.]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))")
        for (m in regex.findAll(tag)) {
            val key = m.groupValues[1].lowercase()
            val raw = m.groupValues[2].ifEmpty { m.groupValues[3].ifEmpty { m.groupValues[4] } }
            out[key] = decodeEntities(raw)
        }
        return out
    }

    /** Content of a `<meta property=...>` or `<meta name=...>` tag. */
    fun metaContent(html: String, vararg names: String): String? {
        for (m in Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(html)) {
            val attrs = parseAttributes(m.value)
            val key = attrs["property"] ?: attrs["name"] ?: attrs["itemprop"] ?: continue
            if (names.any { it.equals(key, ignoreCase = true) }) {
                val content = attrs["content"]
                if (!content.isNullOrBlank()) return decodeEntities(content).trim()
            }
        }
        return null
    }

    /** Text content of the first [tag] element. */
    fun firstTagText(html: String, tag: String): String? {
        val m = Regex("<$tag\\b[^>]*>(.*?)</$tag\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html) ?: return null
        return stripTags(m.groupValues[1]).ifBlank { null }
    }

    /** Text content of the first element whose class or id contains [hint]. */
    fun firstElementTextByHint(html: String, hint: String): String? {
        val lowerHint = hint.lowercase()
        for (m in TAG_OPEN.findAll(html)) {
            val tagName = m.groupValues[1].lowercase()
            if (tagName in VOID_TAGS) continue
            val attrs = parseAttributes(m.groupValues[2])
            val marker = ((attrs["class"] ?: "") + " " + (attrs["id"] ?: "")).lowercase()
            if (!marker.contains(lowerHint)) continue
            val block = balancedBlock(html, m.range.first, m.range.last + 1, tagName) ?: continue
            val text = stripTags(block.replace(Regex("^<[^>]+>|</[^>]+>$"), ""))
            if (text.isNotBlank()) return text
        }
        return null
    }

    /** Resolve a relative URL against [baseUrl]; only http(s) results survive. */
    fun resolveUrl(baseUrl: String, raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val href = decodeEntities(raw).trim()
        if (href.isEmpty() || href.startsWith("#")) return null
        val lower = href.lowercase()
        if (lower.startsWith("javascript:") || lower.startsWith("data:") || lower.startsWith("mailto:") || lower.startsWith("tel:")) {
            return null
        }
        if (lower.startsWith("http://") || lower.startsWith("https://")) return href
        return try {
            val resolved = URI(baseUrl).resolve(href.replace(" ", "%20")).toString()
            if (resolved.startsWith("http://") || resolved.startsWith("https://")) resolved else null
        } catch (e: Exception) {
            if (href.startsWith("//")) {
                val scheme = if (baseUrl.startsWith("https://")) "https:" else "http:"
                scheme + href
            } else {
                null
            }
        }
    }

    fun isHttpUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
    }

    /**
     * Find the page's main content container by class/id hints, balancing
     * nested tags so a `<div class="article-body">` inside other divs is
     * extracted whole. Returns null when no hinted container has real text.
     */
    fun extractContentHtml(html: String, hints: List<String>): String? {
        val cleaned = removeBlocks(html, "script", "style", "noscript", "iframe", "template", "svg")
        for (hint in hints) {
            val lowerHint = hint.lowercase()
            var from = 0
            while (from < cleaned.length) {
                val m = TAG_OPEN.find(cleaned, from) ?: break
                val tagName = m.groupValues[1].lowercase()
                val attrText = m.groupValues[2]
                val attrs = parseAttributes(attrText)
                val marker = ((attrs["class"] ?: "") + " " + (attrs["id"] ?: "")).lowercase()
                val selfClosing = attrText.trimEnd().endsWith("/") || tagName in VOID_TAGS
                if (!selfClosing && marker.contains(lowerHint)) {
                    val openEnd = m.range.last + 1
                    val block = balancedBlock(cleaned, m.range.first, openEnd, tagName)
                    if (block != null && hasSubstantialText(block)) return block
                }
                from = m.range.last + 1
            }
        }
        return null
    }

    /** All `<p>` elements joined by newlines; used when no container hint matches. */
    fun extractParagraphHtmlFallback(html: String): String {
        val cleaned = removeBlocks(html, "script", "style", "noscript", "iframe", "template", "svg", "nav", "header", "footer", "aside", "form")
        val matches = Regex("<p\\b[^>]*>.*?</p\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(cleaned)
        return matches.joinToString("\n") { it.value }
    }

    private val NOISE_MARKERS = listOf(
        "advert", "ad-banner", "ad-container", "ad-wrapper", "adsbygoogle", "banner", "promo",
        "related", "recommend", "share", "sns", "popup", "modal", "newsletter", "subscribe",
    )
    /**
     * Remove elements whose class/id looks like advertising, sharing or
     * related-link chrome. Keeps the extraction honest without a full DOM:
     * each candidate opening tag is balanced to its matching close tag.
     */
    fun removeNoiseBlocks(fragment: String): String {
        var html = fragment
        var searchFrom = 0
        while (searchFrom < html.length) {
            val m = TAG_OPEN.find(html, searchFrom) ?: break
            val tagName = m.groupValues[1].lowercase()
            val attrText = m.groupValues[2]
            val attrs = parseAttributes(attrText)
            val marker = ((attrs["class"] ?: "") + " " + (attrs["id"] ?: "")).lowercase()
            val selfClosing = attrText.trimEnd().endsWith("/") || tagName in VOID_TAGS
            if (!selfClosing && NOISE_MARKERS.any { marker.contains(it) }) {
                val block = balancedBlock(html, m.range.first, m.range.last + 1, tagName)
                if (block != null) {
                    val cut = html.removeRange(m.range.first, m.range.first + block.length)
                    html = cut
                    searchFrom = m.range.first
                    continue
                }
            }
            searchFrom = m.range.last + 1
        }
        return html
    }

    /**
     * Convert an HTML fragment to clean paragraph strings. Block ends and
     * `<br>` become line breaks; inline tags vanish without adding spaces
     * (Japanese has no inter-word spaces); ruby readings are dropped (the
     * reader adds its own via the language engine); boilerplate navigation
     * and ad/share blocks go away.
     */
    fun htmlToParagraphs(fragment: String, titleToDrop: String? = null): List<String> {
        var s = removeBlocks(fragment, "script", "style", "noscript", "iframe", "template", "svg", "nav", "footer", "form", "aside")
        s = removeNoiseBlocks(s)
        s = stripRuby(s)
        s = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE).replace(s, "\n")
        s = Regex("</(p|div|section|article|h[1-6]|li|blockquote|tr|td|dd|dt|figcaption)\\s*>", RegexOption.IGNORE_CASE).replace(s, "\n")
        s = Regex("<hr\\b[^>]*>", RegexOption.IGNORE_CASE).replace(s, "\n")
        s = Regex("<[^>]+>", RegexOption.DOT_MATCHES_ALL).replace(s, "")
        s = decodeEntities(s)
        val titleKey = titleToDrop?.let { normalizeKey(it) }
        val out = ArrayList<String>()
        for (rawLine in s.split('\n')) {
            val line = rawLine
                .replace('\u00A0', ' ')
                .replace('\u3000', ' ')
                .replace(Regex("[\\t\\r\\u000B\\u000C]+"), " ")
                .replace(Regex(" {2,}"), " ")
                .trim()
            if (line.isEmpty()) continue
            if (line.none { it.isLetterOrDigit() }) continue
            if (isBoilerplateLine(line)) continue
            if (titleKey != null && normalizeKey(line) == titleKey) continue
            out.add(line)
        }
        return out
    }

    /** Image URLs inside a fragment, resolved against [baseUrl], order kept. */
    fun extractImageUrls(fragmentHtml: String, baseUrl: String): List<String> {
        val cleaned = removeBlocks(fragmentHtml, "script", "style")
        val out = LinkedHashSet<String>()
        for (m in Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(cleaned)) {
            val attrs = parseAttributes(m.value)
            val raw = attrs["src"] ?: attrs["data-src"] ?: attrs["data-original"] ?: firstSrcsetUrl(attrs["srcset"])
            val resolved = resolveUrl(baseUrl, raw) ?: continue
            if (isLikelyImageUrl(resolved)) out.add(resolved)
        }
        return out.toList()
    }

    fun isLikelyImageUrl(url: String): Boolean {
        val lower = url.lowercase().substringBefore('?').substringBefore('#')
        if (lower.endsWith(".svg")) return false
        if (lower.contains("logo") || lower.contains("spacer") || lower.contains("blank.gif") || lower.contains("pixel.") || lower.contains("1x1")) return false
        if (lower.contains("banner") && lower.contains("ad")) return false
        return true
    }

    private fun firstSrcsetUrl(srcset: String?): String? {
        if (srcset.isNullOrBlank()) return null
        return srcset.split(',').firstOrNull()?.trim()?.split(Regex("\\s+"))?.firstOrNull()
    }

    private fun normalizeKey(line: String): String =
        line.lowercase().replace(Regex("\\s+"), "").trim('|', '｜', '>', '»', '-', ' ')

    private fun hasSubstantialText(block: String): Boolean {
        val text = stripTags(stripRuby(block))
        val letters = text.count { it.isLetterOrDigit() }
        return letters >= 20
    }

    private fun balancedBlock(html: String, start: Int, openEnd: Int, tagName: String): String? {
        val pattern = Regex("<(/?)" + Regex.escape(tagName) + "\\b[^>]*>", RegexOption.IGNORE_CASE)
        var depth = 1
        var search = openEnd
        while (search < html.length) {
            val m = pattern.find(html, search) ?: return null
            val closing = m.groupValues[1] == "/"
            val selfClosing = m.value.trimEnd().endsWith("/>")
            if (closing) depth-- else if (!selfClosing) depth++
            if (depth == 0) return html.substring(start, m.range.last + 1)
            search = m.range.last + 1
        }
        return null
    }

    private val BOILERPLATE_EXACT = setOf(
        "nhk news web easy", "nhk news", "nhkニュース", "このページの先頭へ", "ページの先頭へ", "ページの先頭へ戻る",
        "ニュースを聞く", "記事の一覧へ", "一覧へ戻る", "ニュース一覧", "やさしい日本語", "english", "中文", "한국어",
        "無断転載を禁じます", "著作権はnhkに帰属します", "すべての写真・映像・記事の無断転載を禁じます",
        "news web easy", "news", "top", "home",
    )

    /** Navigation/footer lines that should never become article paragraphs. */
    fun isBoilerplateLine(line: String): Boolean {
        val key = line.lowercase().trim().trim('|', '｜', '>', '»', '-', ' ').trim()
        if (key in BOILERPLATE_EXACT) return true
        if (key.startsWith("copyright") && (key.contains("nhk") || key.length < 90)) return true
        if (key.startsWith("all rights reserved")) return true
        if (key.length <= 24 && (key.contains("無断転載") || key.contains("無断複製") || key.contains("転載を禁"))) return true
        if (key.startsWith("このページの先頭")) return true
        return false
    }
}
