package com.huabi.lens.reader

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipFile

internal data class EpubManifestItem(
    val id: String,
    val href: String,
    val mediaType: String,
    val properties: String,
)

internal data class EpubSpineItem(val href: String, val mediaType: String)

internal data class EpubPackage(
    val title: String?,
    val author: String?,
    val language: String?,
    val rtl: Boolean,
    val spine: List<EpubSpineItem>,
    val coverHref: String?,
    val navHref: String?,
    val ncxHref: String?,
)

internal data class ParsedEpub(
    val title: String?,
    val author: String?,
    val language: String?,
    val rtl: Boolean,
    val spine: List<EpubSpineItem>,
    val coverHref: String?,
    val chapters: List<Chapter>,
)

/** Zip-path helpers for EPUB hrefs. Never resolves outside the archive root. */
internal object EpubPaths {

    fun dirOf(path: String): String {
        val idx = path.lastIndexOf('/')
        return if (idx <= 0) "" else path.substring(0, idx)
    }

    /**
     * Resolves an href found in a document at [baseDir] to a root-relative
     * zip entry path. Strips fragments/queries, percent-decodes, treats
     * backslashes as slashes and returns null for schemes (http:, data:, ...)
     * and paths that climb above the archive root.
     */
    fun resolve(baseDir: String, href: String): String? {
        val raw = href.trim().substringBefore('#').substringBefore('?').trim()
        if (raw.isEmpty()) return null
        val colon = raw.indexOf(':')
        val slash = raw.indexOf('/')
        if (colon >= 0 && (slash < 0 || colon < slash)) return null
        val decoded = percentDecode(raw).replace('\\', '/')
        val combined = when {
            decoded.startsWith("/") -> decoded.substring(1)
            baseDir.isEmpty() -> decoded
            else -> "$baseDir/$decoded"
        }
        return normalize(combined)
    }

    /** Collapses "." and ".." segments; null if the path climbs above the root. */
    fun normalize(path: String): String? {
        val parts = path.split('/')
        val out = ArrayList<String>(parts.size)
        for (part in parts) {
            if (part.isEmpty() || part == ".") continue
            if (part == "..") {
                if (out.isEmpty()) return null
                out.removeAt(out.size - 1)
                continue
            }
            out.add(part)
        }
        if (out.isEmpty()) return null
        return out.joinToString("/")
    }

    private fun hexVal(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    /** Decodes %XX runs as UTF-8 bytes; literal characters pass through. */
    fun percentDecode(s: String): String {
        if (s.indexOf('%') < 0) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '%' && i + 2 < s.length) {
                val hi = hexVal(s[i + 1])
                val lo = hexVal(s[i + 2])
                if (hi >= 0 && lo >= 0) {
                    val bytes = java.io.ByteArrayOutputStream()
                    var j = i
                    while (j + 2 < s.length && s[j] == '%') {
                        val h = hexVal(s[j + 1])
                        val l = hexVal(s[j + 2])
                        if (h < 0 || l < 0) break
                        bytes.write((h shl 4) or l)
                        j += 3
                    }
                    sb.append(String(bytes.toByteArray(), Charsets.UTF_8))
                    i = j
                    continue
                }
            }
            sb.append(s[i])
            i++
        }
        return sb.toString()
    }
}

/**
 * EPUB package parser: META-INF/container.xml -> OPF (metadata, manifest,
 * spine) -> nav document or NCX table of contents -> chapters.
 *
 * XML is read with android.util.Xml's pull parser (KXmlParser), which does
 * not resolve external entities or fetch DTDs, so untrusted packages cannot
 * trigger XXE. Element and attribute names are matched by local name so the
 * code works whether or not namespace processing is active.
 */
internal object EpubParser {

    private fun localName(name: String?): String {
        if (name == null) return ""
        val idx = name.lastIndexOf(':')
        val bare = if (idx >= 0) name.substring(idx + 1) else name
        return bare.lowercase(Locale.ROOT)
    }

    private fun attr(parser: XmlPullParser, wantedLocal: String): String? {
        val target = wantedLocal.lowercase(Locale.ROOT)
        for (i in 0 until parser.attributeCount) {
            val name = parser.getAttributeName(i) ?: continue
            val local = name.substringAfterLast(':').lowercase(Locale.ROOT)
            if (local == target) return parser.getAttributeValue(i)
        }
        return null
    }

    private fun newParser(bytes: ByteArray): XmlPullParser {
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(bytes), null)
        return parser
    }

    /** Reads a zip entry fully inside [maxBytes]; null when the entry is absent. */
    fun readZipBytes(zip: ZipFile, path: String, maxBytes: Long): ByteArray? {
        val entry = zip.getEntry(path) ?: return null
        if (entry.isDirectory) return null
        if (entry.size > maxBytes) throw IOException("Entry is too large")
        return zip.getInputStream(entry).use { input ->
            ReaderFormats.readBytesBounded(input, maxBytes)
        }
    }

    fun parse(zip: ZipFile, fallbackTitle: String): ParsedEpub {
        ReaderFormats.validateZip(zip, ReaderFormats.MAX_ZIP_ENTRIES, ReaderFormats.MAX_EPUB_TOTAL_BYTES)

        val encEntry = zip.getEntry("META-INF/encryption.xml")
        if (encEntry != null) {
            val encBytes = try {
                readZipBytes(zip, "META-INF/encryption.xml", 1024L * 1024L)
            } catch (e: IOException) {
                null
            }
            if (encBytes != null && String(encBytes, Charsets.UTF_8).contains("http://www.w3.org/2001/04/xmlenc#")) {
                throw IOException("This EPUB is encrypted and cannot be opened")
            }
        }

        val containerBytes = readZipBytes(zip, "META-INF/container.xml", ReaderFormats.MAX_OPF_BYTES)
            ?: throw IOException("Not a valid EPUB: missing META-INF/container.xml")
        val opfPath = try {
            parseContainer(containerBytes)
                ?: throw IOException("Not a valid EPUB: missing package document")
        } catch (e: XmlPullParserException) {
            throw IOException("This EPUB is corrupt or unreadable", e)
        }
        val opfBytes = readZipBytes(zip, opfPath, ReaderFormats.MAX_OPF_BYTES)
            ?: throw IOException("Not a valid EPUB: missing package document")
        val pkg = try {
            parseOpf(opfBytes, opfPath)
                ?: throw IOException("Not a valid EPUB: unreadable package document")
        } catch (e: XmlPullParserException) {
            throw IOException("This EPUB is corrupt or unreadable", e)
        }
        if (pkg.spine.isEmpty()) throw IOException("This EPUB has no readable pages")

        val toc = ArrayList<Pair<String, String>>()
        if (pkg.navHref != null) {
            val navBytes = optionalEntry(zip, pkg.navHref, ReaderFormats.MAX_OPF_BYTES)
            if (navBytes != null) {
                val navDoc = ReaderFormats.decodeUtf8(navBytes)
                val navDir = EpubPaths.dirOf(pkg.navHref)
                for (entry in parseNavDocument(navDoc)) {
                    val resolved = EpubPaths.resolve(navDir, entry.first) ?: continue
                    toc.add(resolved to entry.second)
                }
            }
        }
        if (toc.isEmpty() && pkg.ncxHref != null) {
            val ncxBytes = optionalEntry(zip, pkg.ncxHref, ReaderFormats.MAX_OPF_BYTES)
            if (ncxBytes != null) {
                val ncxDir = EpubPaths.dirOf(pkg.ncxHref)
                val entries = try {
                    parseNcx(ncxBytes)
                } catch (e: XmlPullParserException) {
                    emptyList()
                }
                for (entry in entries) {
                    val resolved = EpubPaths.resolve(ncxDir, entry.first) ?: continue
                    toc.add(resolved to entry.second)
                }
            }
        }
        val chapters = buildChapters(pkg.spine, toc, fallbackTitle)
        return ParsedEpub(
            title = pkg.title,
            author = pkg.author,
            language = pkg.language,
            rtl = pkg.rtl,
            spine = pkg.spine,
            coverHref = pkg.coverHref,
            chapters = chapters,
        )
    }

    private fun optionalEntry(zip: ZipFile, path: String, maxBytes: Long): ByteArray? {
        return try {
            readZipBytes(zip, path, maxBytes)
        } catch (e: IOException) {
            null
        }
    }

    // ------------------------------------------------------------ container

    fun parseContainer(bytes: ByteArray): String? {
        val parser = newParser(bytes)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && localName(parser.name) == "rootfile") {
                val raw = attr(parser, "full-path")?.trim()
                if (!raw.isNullOrEmpty()) {
                    val norm = EpubPaths.normalize(raw.replace('\\', '/'))
                    if (norm != null) return norm
                }
            }
            event = parser.next()
        }
        return null
    }

    // ------------------------------------------------------------------ OPF

    private fun hasToken(properties: String, token: String): Boolean {
        for (part in properties.split(' ', '\t', '\n', '\r')) {
            if (part.equals(token, ignoreCase = true)) return true
        }
        return false
    }

    private fun isImageHref(href: String): Boolean = ReaderFormats.imageExtension(href) != null

    fun parseOpf(bytes: ByteArray, opfPath: String): EpubPackage? {
        val parser = newParser(bytes)
        val items = LinkedHashMap<String, EpubManifestItem>()
        val spineIds = ArrayList<String>()
        var tocId: String? = null
        var title: String? = null
        var author: String? = null
        var language: String? = null
        var rtl = false
        var coverMetaId: String? = null
        var coverGuideHref: String? = null
        var section = ""
        var capture: String? = null
        val captureBuf = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = localName(parser.name)
                    when (tag) {
                        "metadata" -> section = "metadata"
                        "manifest" -> section = "manifest"
                        "spine" -> {
                            section = "spine"
                            if (attr(parser, "page-progression-direction")?.trim()?.lowercase(Locale.ROOT) == "rtl") rtl = true
                            val toc = attr(parser, "toc")?.trim()
                            if (!toc.isNullOrEmpty()) tocId = toc
                        }
                        "guide" -> section = "guide"
                        "item" -> if (section == "manifest") {
                            val id = attr(parser, "id")?.trim().orEmpty()
                            val href = attr(parser, "href")?.trim().orEmpty()
                            if (id.isNotEmpty() && href.isNotEmpty()) {
                                items[id] = EpubManifestItem(
                                    id = id,
                                    href = href,
                                    mediaType = attr(parser, "media-type")?.trim().orEmpty(),
                                    properties = attr(parser, "properties")?.trim().orEmpty(),
                                )
                            }
                        }
                        "itemref" -> if (section == "spine") {
                            val idref = attr(parser, "idref")?.trim()
                            if (!idref.isNullOrEmpty()) spineIds.add(idref)
                        }
                        "meta" -> if (section == "metadata") {
                            val name = attr(parser, "name")?.trim()
                            val content = attr(parser, "content")?.trim()
                            if (name != null && name.equals("cover", ignoreCase = true) && !content.isNullOrEmpty()) {
                                coverMetaId = content
                            }
                        }
                        "reference" -> if (section == "guide") {
                            val type = attr(parser, "type")?.trim()
                            val href = attr(parser, "href")?.trim()
                            if (!type.isNullOrEmpty() && type.equals("cover", ignoreCase = true) && !href.isNullOrEmpty() && coverGuideHref == null) {
                                coverGuideHref = href
                            }
                        }
                        "title" -> if (section == "metadata" && title == null && capture == null) {
                            capture = "title"
                            captureBuf.setLength(0)
                        }
                        "creator" -> if (section == "metadata" && author == null && capture == null) {
                            capture = "creator"
                            captureBuf.setLength(0)
                        }
                        "language" -> if (section == "metadata" && language == null && capture == null) {
                            capture = "language"
                            captureBuf.setLength(0)
                        }
                        else -> {}
                    }
                }
                XmlPullParser.TEXT -> if (capture != null) captureBuf.append(parser.text ?: "")
                XmlPullParser.END_TAG -> {
                    val tag = localName(parser.name)
                    when (tag) {
                        "metadata", "manifest", "spine", "guide" -> section = ""
                        "title", "creator", "language" -> if (capture == tag) {
                            val value = captureBuf.toString().trim()
                            if (value.isNotEmpty()) {
                                when (tag) {
                                    "title" -> title = value
                                    "creator" -> author = value
                                    "language" -> language = value
                                }
                            }
                            capture = null
                            captureBuf.setLength(0)
                        }
                        else -> {}
                    }
                }
                else -> {}
            }
            event = parser.next()
        }

        val opfDir = EpubPaths.dirOf(opfPath)
        val spine = ArrayList<EpubSpineItem>()
        for (idref in spineIds) {
            val item = items[idref] ?: continue
            val href = EpubPaths.resolve(opfDir, item.href) ?: continue
            spine.add(EpubSpineItem(href, item.mediaType))
        }

        val navItem = items.values.firstOrNull { hasToken(it.properties, "nav") }
        val navHref = navItem?.let { EpubPaths.resolve(opfDir, it.href) }
        val ncxItem = tocId?.let { items[it] }
            ?: items.values.firstOrNull { it.mediaType.equals("application/x-dtbncx+xml", ignoreCase = true) }
        val ncxHref = ncxItem?.let { EpubPaths.resolve(opfDir, it.href) }

        var coverHref: String? = null
        val coverImageItem = items.values.firstOrNull { hasToken(it.properties, "cover-image") }
        if (coverImageItem != null) coverHref = EpubPaths.resolve(opfDir, coverImageItem.href)
        if (coverHref == null && coverMetaId != null) {
            val metaItem = items[coverMetaId.trim()]
            if (metaItem != null) {
                coverHref = EpubPaths.resolve(opfDir, metaItem.href)
            } else {
                val direct = EpubPaths.resolve(opfDir, coverMetaId.trim())
                if (direct != null && isImageHref(direct)) coverHref = direct
            }
        }
        if (coverHref == null && coverGuideHref != null) {
            val resolved = EpubPaths.resolve(opfDir, coverGuideHref)
            if (resolved != null) {
                val declaredImage = items.values.any { item ->
                    item.mediaType.startsWith("image/", ignoreCase = true) &&
                        EpubPaths.resolve(opfDir, item.href) == resolved
                }
                if (declaredImage || isImageHref(resolved)) coverHref = resolved
            }
        }
        if (coverHref == null) {
            val named = items.values.firstOrNull { item ->
                (item.mediaType.startsWith("image/", ignoreCase = true) || isImageHref(item.href)) &&
                    (item.id.contains("cover", ignoreCase = true) || item.href.contains("cover", ignoreCase = true))
            }
            if (named != null) coverHref = EpubPaths.resolve(opfDir, named.href)
        }
        if (coverHref != null && ReaderFormats.extensionOf(coverHref) == "svg") coverHref = null

        return EpubPackage(
            title = title,
            author = author,
            language = language,
            rtl = rtl,
            spine = spine,
            coverHref = coverHref,
            navHref = navHref,
            ncxHref = ncxHref,
        )
    }

    // ------------------------------------------------------------------ TOC

    /** EPUB3 nav document: anchors inside the toc nav, in document order. */
    private fun parseNavDocument(html: String): List<Pair<String, String>> {
        val navs = ArrayList<Pair<Map<String, String>, String>>()
        var pos = 0
        while (true) {
            val start = EpubHtml.indexOfIgnoreCase(html, "<nav", pos)
            if (start < 0) break
            val after = start + 4
            if (after >= html.length) break
            val c = html[after]
            if (!(c.isWhitespace() || c == '>' || c == '/')) {
                pos = after
                continue
            }
            val gt = html.indexOf('>', after)
            if (gt < 0) break
            val attrs = parseHtmlAttributes(html.substring(after, gt))
            val close = EpubHtml.indexOfIgnoreCase(html, "</nav>", gt + 1)
            val innerEnd = if (close < 0) html.length else close
            navs.add(attrs to html.substring(gt + 1, innerEnd))
            pos = if (close < 0) html.length else close + 6
        }
        if (navs.isEmpty()) return emptyList()
        var chosen: String? = null
        for (entry in navs) {
            val attrs = entry.first
            val marker = ((attrs["epub:type"] ?: "") + " " + (attrs["type"] ?: "") + " " + (attrs["role"] ?: "")).lowercase(Locale.ROOT)
            if (marker.contains("toc")) {
                chosen = entry.second
                break
            }
        }
        val block = chosen ?: navs[0].second
        return extractAnchors(block)
    }

    private fun extractAnchors(html: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        var pos = 0
        while (true) {
            val start = EpubHtml.indexOfIgnoreCase(html, "<a", pos)
            if (start < 0) break
            val after = start + 2
            if (after >= html.length) break
            val c = html[after]
            if (!(c.isWhitespace() || c == '>' || c == '/')) {
                pos = after
                continue
            }
            val gt = html.indexOf('>', after)
            if (gt < 0) break
            val attrs = parseHtmlAttributes(html.substring(after, gt))
            val close = EpubHtml.indexOfIgnoreCase(html, "</a>", gt + 1)
            val innerEnd = if (close < 0) html.length else close
            val inner = html.substring(gt + 1, innerEnd)
            val href = attrs["href"]?.trim()
            if (!href.isNullOrEmpty()) out.add(href to stripMarkup(inner))
            pos = if (close < 0) html.length else close + 4
        }
        return out
    }

    private val TAG_RE = Regex("<[^>]*>")
    private val BR_RE = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val WS_RE = Regex("\\s+")
    private val RUBY_READING_RE = Regex(
        "<(rt|rp)\\b[^>]*>.*?</\\1\\s*>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    /**
     * Plain label from a nav/NCX anchor's inner HTML. Reading annotations
     * (`<rt>`/`<rp>`) are dropped so pinyin/furigana ruby never leaks into
     * chapter titles, and tags themselves contribute no spaces, so a
     * `<ruby>`/`<span>`-wrapped Chinese or Japanese title stays one string
     * while literal whitespace written in the source is preserved.
     */
    internal fun stripMarkup(fragment: String): String {
        val noRuby = RUBY_READING_RE.replace(fragment, "")
        // Strip tags without inserting spaces: markup does not create word
        // breaks, and `<ruby>`/`<span>` tags around CJK characters would
        // otherwise split a Chinese/Japanese title into fake words. Literal
        // whitespace in the source and explicit <br> breaks are kept.
        val noBreaks = BR_RE.replace(noRuby, " ")
        val noTags = TAG_RE.replace(noBreaks, "")
        val decoded = decodeHtmlEntities(noTags).replace('\u00A0', ' ')
        return WS_RE.replace(decoded, " ").trim()
    }

    /** EPUB2 NCX: navPoint labels and content sources in document order. */
    fun parseNcx(bytes: ByteArray): List<Pair<String, String>> {
        val parser = newParser(bytes)
        val out = ArrayList<Pair<String, String>>()
        val srcStack = ArrayList<String?>()
        val labelStack = ArrayList<StringBuilder>()
        var inText = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (localName(parser.name)) {
                    "navpoint" -> {
                        srcStack.add(null)
                        labelStack.add(StringBuilder())
                    }
                    "text" -> inText = true
                    "content" -> {
                        if (srcStack.isNotEmpty()) {
                            val top = srcStack.size - 1
                            if (srcStack[top] == null) {
                                val src = attr(parser, "src")?.trim()
                                if (!src.isNullOrEmpty()) srcStack[top] = src
                            }
                        }
                    }
                    else -> {}
                }
                XmlPullParser.TEXT -> if (inText && labelStack.isNotEmpty()) {
                    labelStack[labelStack.size - 1].append(parser.text ?: "")
                }
                XmlPullParser.END_TAG -> when (localName(parser.name)) {
                    "text" -> inText = false
                    "navpoint" -> {
                        if (srcStack.isNotEmpty() && labelStack.isNotEmpty()) {
                            val src = srcStack.removeAt(srcStack.size - 1)
                            val label = labelStack.removeAt(labelStack.size - 1).toString().trim()
                            if (src != null && src.isNotEmpty()) out.add(src to label)
                        }
                    }
                    else -> {}
                }
                else -> {}
            }
            event = parser.next()
        }
        return out
    }

    /**
     * Builds contiguous chapters (starting at page 0, ending at the last
     * spine item) from TOC entries already resolved to zip paths.
     */
    fun buildChapters(spine: List<EpubSpineItem>, toc: List<Pair<String, String>>, fallbackTitle: String): List<Chapter> {
        val count = spine.size
        if (count == 0) return emptyList()
        val fallback = fallbackTitle.trim().ifEmpty { "Untitled" }
        val indexByHref = HashMap<String, Int>()
        for (i in spine.indices) {
            val href = spine[i].href
            if (!indexByHref.containsKey(href)) indexByHref[href] = i
        }
        val starts = ArrayList<Pair<Int, String>>()
        val seen = HashSet<Int>()
        for (entry in toc) {
            val idx = indexByHref[entry.first] ?: continue
            if (seen.add(idx)) {
                val title = entry.second.trim().ifEmpty { "Section ${idx + 1}" }
                starts.add(idx to title)
            }
        }
        starts.sortBy { it.first }
        val chapters = ArrayList<Chapter>()
        if (starts.isEmpty()) {
            chapters.add(Chapter(0, fallback, 0, count - 1))
            return chapters
        }
        var chapterIndex = 0
        val firstStart = starts[0].first
        if (firstStart > 0) chapters.add(Chapter(chapterIndex++, fallback, 0, firstStart - 1))
        for (k in starts.indices) {
            val start = starts[k].first
            val end = if (k + 1 < starts.size) starts[k + 1].first - 1 else count - 1
            chapters.add(Chapter(chapterIndex++, starts[k].second, start, end))
        }
        return chapters
    }
}
