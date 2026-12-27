package com.huabi.lens.reader

import java.util.Locale

/**
 * Tolerant XHTML-to-readable-HTML cleaner for EPUB spine documents.
 *
 * The input is real-world EPUB content (usually well-formed XHTML, sometimes
 * sloppy HTML). Instead of a strict XML parse that breaks on unknown entities
 * or stray markup, a small scanner tokenises tags and text:
 *
 * - Only whitelisted formatting/structural tags survive. Scripts, styles,
 *   forms, frames, media and head content are dropped together with their
 *   contents; every other tag is unwrapped (children kept).
 * - All attributes are dropped except lang/xml:lang, dir, colspan/rowspan and
 *   img alt. No event handlers, styles, classes or URLs survive.
 * - `<img>` (and SVG `<image>`) references are resolved through [clean]'s
 *   callback, which returns a data URI or null (dropped). Only data:image
 *   URIs are accepted into the output.
 * - The same pass produces plain text: block elements become paragraph
 *   breaks, whitespace collapses, and ruby annotations (`<rt>`/`<rp>`) are
 *   left out of the text while staying in the HTML.
 *
 * The output HTML is balanced (open tags are closed at the end) and escaped.
 */
internal object EpubHtml {

    data class Cleaned(val text: String, val html: String)

    /** Elements whose entire subtree is dropped. */
    private val SKIP_CONTENT = setOf(
        "script", "style", "head", "title", "iframe", "object", "embed", "noscript",
        "template", "video", "audio", "canvas", "form", "select", "option", "textarea",
        "button", "map",
    )

    private val ALLOWED = setOf(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "pre",
        "ul", "ol", "li", "dl", "dt", "dd",
        "table", "thead", "tbody", "tfoot", "tr", "td", "th", "caption",
        "figure", "figcaption", "hr", "br",
        "em", "strong", "b", "i", "u", "s", "small", "sub", "sup", "mark", "code", "span",
        "ruby", "rt", "rp",
        "section", "article", "aside", "header", "footer", "main", "nav", "details", "summary",
    )

    private val BLOCK_TAGS = setOf(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "pre",
        "ul", "ol", "li", "dl", "dt", "dd",
        "table", "thead", "tbody", "tfoot", "tr", "td", "th", "caption",
        "figure", "figcaption", "hr",
        "section", "article", "aside", "header", "footer", "main", "nav", "details", "summary",
    )

    /**
     * Cleans [rawXhtml] and resolves images with [resolveImage], which maps
     * an `src`/`href` reference to a data URI (or null to drop the image).
     */
    fun clean(rawXhtml: String, resolveImage: (String) -> String?): Cleaned {
        return Sanitizer(resolveImage).run(extractBody(rawXhtml))
    }

    /** Case-insensitive search for an already lower-case ASCII [needle]. */
    fun indexOfIgnoreCase(text: String, needle: String, from: Int): Int {
        if (needle.isEmpty()) return from.coerceIn(0, text.length)
        val max = text.length - needle.length
        var i = from.coerceAtLeast(0)
        while (i <= max) {
            var k = 0
            while (k < needle.length && text[i + k].lowercaseChar() == needle[k]) k++
            if (k == needle.length) return i
            i++
        }
        return -1
    }

    /** Case-insensitive last index of an already lower-case ASCII [needle]. */
    fun lastIndexOfIgnoreCase(text: String, needle: String): Int {
        if (needle.isEmpty()) return text.length
        var i = text.length - needle.length
        while (i >= 0) {
            var k = 0
            while (k < needle.length && text[i + k].lowercaseChar() == needle[k]) k++
            if (k == needle.length) return i
            i--
        }
        return -1
    }

    private fun extractBody(raw: String): String {
        val open = indexOfIgnoreCase(raw, "<body", 0)
        if (open >= 0) {
            val after = open + 5
            if (after < raw.length) {
                val c = raw[after]
                if (c.isWhitespace() || c == '>' || c == '/') {
                    val gt = raw.indexOf('>', after)
                    if (gt >= 0) {
                        val close = lastIndexOfIgnoreCase(raw, "</body")
                        if (close > gt) return raw.substring(gt + 1, close)
                        return raw.substring(gt + 1)
                    }
                }
            }
        }
        return raw
    }

    private class Sanitizer(private val resolveImage: (String) -> String?) {
        private val out = StringBuilder()
        private val text = StringBuilder()
        private val stack = ArrayList<String>()
        private var skipTag: String? = null
        private var pendingBreaks = 0
        private var pendingSpace = false
        private var pendingLiteralSpace = false

        /** Last code point appended to the plain text, or -1 at start/newline. */
        private var lastPlainCodePoint = -1

        fun run(body: String): Cleaned {
            var i = 0
            val n = body.length
            while (i < n) {
                val lt = body.indexOf('<', i)
                if (lt < 0) {
                    handleText(body.substring(i))
                    break
                }
                if (lt > i) handleText(body.substring(i, lt))
                if (body.startsWith("<!--", lt)) {
                    val end = body.indexOf("-->", lt + 4)
                    i = if (end < 0) n else end + 3
                    continue
                }
                if (body.startsWith("<![CDATA[", lt)) {
                    val end = body.indexOf("]]>", lt + 9)
                    val content = if (end < 0) body.substring(lt + 9) else body.substring(lt + 9, end)
                    handleCdata(content)
                    i = if (end < 0) n else end + 3
                    continue
                }
                if (lt + 1 < n && body[lt + 1] == '!') {
                    if (indexOfIgnoreCase(body, "<!doctype", lt) == lt) {
                        val gt = body.indexOf('>', lt + 2)
                        val bracket = body.indexOf('[', lt + 2)
                        if (bracket >= 0 && (gt < 0 || bracket < gt)) {
                            val closeBracket = body.indexOf(']', bracket + 1)
                            val closeGt = if (closeBracket >= 0) body.indexOf('>', closeBracket + 1) else -1
                            i = if (closeGt < 0) n else closeGt + 1
                            continue
                        }
                        i = if (gt < 0) n else gt + 1
                        continue
                    }
                    val gt = body.indexOf('>', lt + 2)
                    i = if (gt < 0) n else gt + 1
                    continue
                }
                if (lt + 1 < n && body[lt + 1] == '?') {
                    val gt = body.indexOf('>', lt + 2)
                    i = if (gt < 0) n else gt + 1
                    continue
                }
                // Scan to the closing '>' of the tag, honouring quoted attribute values.
                var j = lt + 1
                var quote = '\u0000'
                while (j < n) {
                    val c = body[j]
                    if (quote != '\u0000') {
                        if (c == quote) quote = '\u0000'
                    } else if (c == '"' || c == '\'') {
                        quote = c
                    } else if (c == '>') {
                        break
                    }
                    j++
                }
                if (j >= n) break
                handleTag(body.substring(lt + 1, j))
                val skip = skipTag
                if (skip != null) {
                    // Dropped subtrees (script/style/head/...) are skipped as raw text up to
                    // their closing tag so stray '<' or '>' inside them cannot confuse the scanner.
                    val closeStart = indexOfIgnoreCase(body, "</$skip", j + 1)
                    if (closeStart < 0) {
                        i = n
                    } else {
                        val closeGt = body.indexOf('>', closeStart)
                        i = if (closeGt < 0) n else closeGt + 1
                        skipTag = null
                    }
                } else {
                    i = j + 1
                }
            }
            while (stack.isNotEmpty()) closeTop()
            flushBreaks()
            return Cleaned(normalizeText(text.toString()), out.toString())
        }

        private fun handleCdata(content: String) {
            if (skipTag != null) return
            out.append(escapeHtml(content))
            plainTextOf(content)?.let { appendPlain(it) }
        }

        private fun inRubyAnnotation(): Boolean = stack.contains("rt") || stack.contains("rp")

        /**
         * Plain text extraction gate. Reading annotations (`<rt>`/`<rp>`) never
         * enter the readable text, and whitespace inside `<ruby>` (pretty-printed
         * XHTML between the base and `<rt>`) is not a word separator: leaving it
         * as pending space would insert spurious spaces around ruby bases in
         * Japanese sentences. Ruby base text keeps its own characters with only
         * the markup whitespace around it trimmed.
         */
        private fun plainTextOf(decoded: String): String? {
            if (inRubyAnnotation()) return null
            if (!stack.contains("ruby")) return decoded
            val trimmed = decoded.trim { it.isWhitespace() || it == '\u00A0' }
            return if (trimmed.isEmpty()) null else trimmed
        }

        private fun flushBreaks() {
            if (pendingBreaks <= 0) return
            if (text.isNotEmpty()) {
                var existing = 0
                var k = text.length - 1
                while (k >= 0 && text[k] == '\n') {
                    existing++
                    k--
                }
                var need = pendingBreaks - existing
                while (need > 0) {
                    text.append('\n')
                    need--
                }
            }
            pendingBreaks = 0
            pendingSpace = false
            pendingLiteralSpace = false
            lastPlainCodePoint = -1
        }

        private fun requestBreak(count: Int) {
            if (count > pendingBreaks) pendingBreaks = count
        }

        private fun appendPlain(decoded: String) {
            var i = 0
            while (i < decoded.length) {
                val cp = decoded.codePointAt(i)
                i += Character.charCount(cp)
                if (Character.isWhitespace(cp) || cp == 0xA0 || cp == 0x3000) {
                    pendingSpace = true
                    // A real space/U+3000 in the source is content, not
                    // pretty-print markup; keep it even between CJK chars.
                    if (cp == ' '.code || cp == 0xA0 || cp == 0x3000) pendingLiteralSpace = true
                    continue
                }
                flushBreaks()
                if (pendingSpace && text.isNotEmpty()) {
                    val last = text[text.length - 1]
                    // Pretty-printed CJK XHTML puts newlines between inline
                    // elements; turning those into ASCII spaces would inject
                    // word breaks inside Chinese/Japanese sentences.
                    fun noSpaceScript(c: Int): Boolean =
                        ReaderFormats.isCjkLikeCodePoint(c) && c !in 0xAC00..0xD7AF && c !in 0x3130..0x318F
                    val cjkJoin = noSpaceScript(lastPlainCodePoint) && noSpaceScript(cp)
                    if (last != '\n' && last != ' ' && (!cjkJoin || pendingLiteralSpace)) text.append(' ')
                }
                pendingSpace = false
                pendingLiteralSpace = false
                text.appendCodePoint(cp)
                lastPlainCodePoint = cp
            }
        }

        private fun handleText(raw: String) {
            if (skipTag != null || raw.isEmpty()) return
            val decoded = decodeHtmlEntities(raw)
            out.append(escapeHtml(decoded))
            plainTextOf(decoded)?.let { appendPlain(it) }
        }

        private fun handleTag(raw: String) {
            var s = raw.trim()
            if (s.isEmpty()) return
            var closing = false
            if (s[0] == '/') {
                closing = true
                s = s.substring(1).trimStart()
            }
            var selfClosing = false
            if (s.endsWith("/")) {
                selfClosing = true
                s = s.substring(0, s.length - 1).trimEnd()
            }
            var k = 0
            while (k < s.length && !s[k].isWhitespace()) k++
            val name = s.substring(0, k).lowercase(Locale.ROOT).substringAfterLast(':')
            if (name.isEmpty()) return
            val attrPart = s.substring(k)

            val skipping = skipTag
            if (skipping != null) {
                if (closing && name == skipping) skipTag = null
                return
            }

            if (name == "img" || name == "image") {
                if (!closing) handleImage(parseHtmlAttributes(attrPart))
                return
            }
            if (name in SKIP_CONTENT) {
                if (!closing && !selfClosing) skipTag = name
                return
            }
            if (!closing) {
                when (name) {
                    "br" -> {
                        out.append("<br/>")
                        requestBreak(1)
                        return
                    }
                    "hr" -> {
                        out.append("<hr/>")
                        requestBreak(2)
                        return
                    }
                }
                if (name !in ALLOWED) return
                openTag(name, parseHtmlAttributes(attrPart), selfClosing)
            } else {
                if (name in ALLOWED) closeTag(name)
            }
        }

        private fun handleImage(attrs: Map<String, String>) {
            val src = (attrs["src"] ?: attrs["href"] ?: attrs["xlink:href"])?.trim()
            if (src.isNullOrEmpty()) return
            val resolved = resolveImage(src) ?: return
            if (!isSafeDataImage(resolved)) return
            out.append("<img src=\"").append(resolved).append('"')
            val alt = attrs["alt"]?.trim()
            if (!alt.isNullOrEmpty()) {
                out.append(" alt=\"").append(escapeHtml(alt.take(200))).append('"')
            }
            out.append("/>")
            requestBreak(1)
        }

        private fun isSafeDataImage(value: String): Boolean {
            if (!value.startsWith("data:image/")) return false
            for (c in value) {
                val ok = c.isLetterOrDigit() || c == '+' || c == '/' || c == '=' || c == ';' ||
                    c == ',' || c == ':' || c == '.' || c == '-' || c == '_'
                if (!ok) return false
            }
            return true
        }

        private fun openTag(name: String, attrs: Map<String, String>, selfClosing: Boolean) {
            // HTML forbids nesting these in themselves; close the previous one first.
            when (name) {
                "p" -> if (stack.contains("p")) closeTag("p")
                "li" -> {
                    val li = stack.lastIndexOf("li")
                    val list = maxOf(stack.lastIndexOf("ul"), stack.lastIndexOf("ol"))
                    if (li > list) closeTag("li")
                }
                "dt", "dd" -> {
                    val dt = stack.lastIndexOf("dt")
                    val dd = stack.lastIndexOf("dd")
                    val dl = stack.lastIndexOf("dl")
                    if (dt > dl && dt >= dd) closeTag("dt")
                    if (dd > dl) closeTag("dd")
                }
                "tr" -> {
                    val tr = stack.lastIndexOf("tr")
                    val table = stack.lastIndexOf("table")
                    if (tr > table) closeTag("tr")
                }
                "td", "th" -> {
                    val cell = maxOf(stack.lastIndexOf("td"), stack.lastIndexOf("th"))
                    val row = stack.lastIndexOf("tr")
                    if (cell > row) closeTag(stack[cell])
                }
                "rt", "rp" -> {
                    val note = maxOf(stack.lastIndexOf("rt"), stack.lastIndexOf("rp"))
                    val ruby = stack.lastIndexOf("ruby")
                    if (note > ruby) closeTag(stack[note])
                }
                else -> {}
            }
            if (name in BLOCK_TAGS && name != "p" && stack.contains("p")) closeTag("p")

            out.append('<').append(name)
            val lang = (attrs["lang"] ?: attrs["xml:lang"])?.trim()
            if (!lang.isNullOrEmpty() && lang.length <= 35 && lang.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
                out.append(" lang=\"").append(lang).append('"')
            }
            val dir = attrs["dir"]?.trim()?.lowercase(Locale.ROOT)
            if (dir == "ltr" || dir == "rtl" || dir == "auto") {
                out.append(" dir=\"").append(dir).append('"')
            }
            if (name == "td" || name == "th") {
                for (key in arrayOf("colspan", "rowspan")) {
                    val v = attrs[key]?.trim()
                    if (!v.isNullOrEmpty() && v.length <= 3 && v.all { it in '0'..'9' }) {
                        out.append(' ').append(key).append("=\"").append(v).append('"')
                    }
                }
            }
            out.append('>')

            if (name in BLOCK_TAGS) requestBreak(if (name == "td" || name == "th") 1 else 2)
            if (selfClosing) {
                out.append("</").append(name).append('>')
                return
            }
            stack.add(name)
        }

        private fun closeTag(name: String) {
            val idx = stack.lastIndexOf(name)
            if (idx < 0) return
            while (stack.size > idx) closeTop()
        }

        private fun closeTop() {
            val top = stack.removeAt(stack.size - 1)
            out.append("</").append(top).append('>')
            if (top in BLOCK_TAGS) requestBreak(if (top == "td" || top == "th") 1 else 2)
        }

        private fun normalizeText(raw: String): String {
            val lines = raw.split('\n')
            val sb = StringBuilder(raw.length)
            var sawBlank = false
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) {
                    if (sb.isNotEmpty()) sawBlank = true
                    continue
                }
                if (sb.isNotEmpty()) {
                    sb.append('\n')
                    if (sawBlank) sb.append('\n')
                }
                sb.append(trimmed)
                sawBlank = false
            }
            return sb.toString()
        }
    }
}
