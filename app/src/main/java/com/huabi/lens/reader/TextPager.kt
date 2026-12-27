package com.huabi.lens.reader

/**
 * Pure plain-text paging: splits paragraphs into pages of roughly
 * 4000-6000 characters without cutting a paragraph (unless a single
 * paragraph is longer than a page, in which case it is split at line,
 * sentence or whitespace boundaries), and turns heading-like paragraphs into
 * chapters. No Android types so it is directly JVM-testable.
 */
internal object TextPager {

    /** Hard upper bound for one page, in characters. */
    const val PAGE_MAX_CHARS = 6000

    data class Paged(
        val pages: List<String>,
        val titles: List<String?>,
        val chapters: List<Chapter>,
    )

    private val MARKDOWN_HEADING = Regex("^#{1,3}\\s+(.+?)\\s*#*$")
    private val LATIN_HEADING = Regex(
        "^(chapter|part|book|volume|act|scene)\\s+([0-9]+|[ivxlcdm]+|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)\\b.*$",
        RegexOption.IGNORE_CASE,
    )
    private val CJK_HEADING = Regex("^第[0-9０-９一二三四五六七八九十百千零〇两]+[章話话回節节部篇卷集冊册幕折].*$")
    private val NAMED_HEADING = Regex(
        "^(prologue|epilogue|introduction|conclusion|foreword|preface|afterword)$",
        RegexOption.IGNORE_CASE,
    )

    private class Block(val text: String, val heading: String?)

    /** A single-line, heading-looking paragraph, or null. */
    fun headingTitle(block: String): String? {
        if (block.indexOf('\n') >= 0) return null
        val line = block.trim()
        if (line.isEmpty() || line.length > 80) return null
        val md = MARKDOWN_HEADING.matchEntire(line)
        if (md != null) {
            val title = md.groupValues[1].trim()
            return if (title.isNotEmpty()) title else null
        }
        if (CJK_HEADING.matches(line)) return line
        if (NAMED_HEADING.matches(line)) return line
        if (LATIN_HEADING.matches(line)) return line
        return null
    }

    fun paginate(raw: String, fallbackTitle: String): Paged {
        val text = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val blocks = splitBlocks(text)
        val fallback = fallbackTitle.trim().ifEmpty { "Untitled" }

        val units = ArrayList<Block>()
        for (block in blocks) {
            if (block.length > PAGE_MAX_CHARS) {
                for (piece in splitOversized(block, PAGE_MAX_CHARS)) {
                    units.add(Block(piece, null))
                }
            } else {
                units.add(Block(block, headingTitle(block)))
            }
        }

        val pages = ArrayList<String>()
        val headings = ArrayList<String?>()
        val current = StringBuilder()
        var currentHeading: String? = null
        for (unit in units) {
            val projected = if (current.isEmpty()) unit.text.length else current.length + 2 + unit.text.length
            val startsWithHeading = unit.heading != null
            if (current.isNotEmpty() && (startsWithHeading || projected > PAGE_MAX_CHARS)) {
                pages.add(current.toString())
                headings.add(currentHeading)
                current.setLength(0)
                currentHeading = null
            }
            if (current.isEmpty() && startsWithHeading) currentHeading = unit.heading
            if (current.isNotEmpty()) current.append("\n\n")
            current.append(unit.text)
        }
        if (current.isNotEmpty()) {
            pages.add(current.toString())
            headings.add(currentHeading)
        }
        if (pages.isEmpty()) {
            pages.add("")
            headings.add(null)
        }

        // Chapters start where a heading page begins.
        val starts = ArrayList<Pair<Int, String>>()
        for (i in headings.indices) {
            val h = headings[i]
            if (h != null) starts.add(i to h)
        }
        val chapters = ArrayList<Chapter>()
        val titles = arrayOfNulls<String>(pages.size)
        if (starts.isEmpty()) {
            val ch = Chapter(0, fallback, 0, pages.size - 1)
            chapters.add(ch)
            for (i in titles.indices) titles[i] = fallback
        } else {
            var chapterIndex = 0
            val firstStart = starts[0].first
            if (firstStart > 0) {
                val end = firstStart - 1
                chapters.add(Chapter(chapterIndex++, fallback, 0, end))
                for (i in 0..end) titles[i] = fallback
            }
            for (k in starts.indices) {
                val start = starts[k].first
                val title = starts[k].second
                val end = if (k + 1 < starts.size) starts[k + 1].first - 1 else pages.size - 1
                chapters.add(Chapter(chapterIndex++, title, start, end))
                for (i in start..end) titles[i] = title
            }
        }
        return Paged(pages, titles.toList(), chapters)
    }

    /** Splits text into paragraphs at blank lines, trimming and dropping empties. */
    private fun splitBlocks(text: String): List<String> {
        val lines = text.split('\n')
        val blocks = ArrayList<String>()
        val current = StringBuilder()
        for (line in lines) {
            val trimmed = line.trimEnd()
            if (trimmed.isBlank()) {
                if (current.isNotEmpty()) {
                    val block = current.toString().trim()
                    if (block.isNotEmpty()) blocks.add(block)
                    current.setLength(0)
                }
            } else {
                if (current.isNotEmpty()) current.append('\n')
                current.append(trimmed)
            }
        }
        if (current.isNotEmpty()) {
            val block = current.toString().trim()
            if (block.isNotEmpty()) blocks.add(block)
        }
        return blocks
    }

    /** Splits a paragraph longer than [max] at line boundaries, then inside long lines. */
    private fun splitOversized(block: String, max: Int): List<String> {
        if (block.length <= max) return listOf(block)
        val pieces = ArrayList<String>()
        val current = StringBuilder()
        val lines = block.split('\n')
        for (line in lines) {
            val linePieces = if (line.length > max) splitLongLine(line, max) else listOf(line)
            for (part in linePieces) {
                val projected = if (current.isEmpty()) part.length else current.length + 1 + part.length
                if (current.isNotEmpty() && projected > max) {
                    pieces.add(current.toString())
                    current.setLength(0)
                }
                if (current.isNotEmpty()) current.append('\n')
                current.append(part)
            }
        }
        if (current.isNotEmpty()) pieces.add(current.toString())
        return pieces
    }

    /** Closing quotes/brackets that stay on the sentence a split honoured. */
    private const val CLOSERS = "」』）)】〕〉》”’\"'"

    /** Splits one very long line at sentence punctuation or whitespace, never past [max]. */
    private fun splitLongLine(line: String, max: Int): List<String> {
        val out = ArrayList<String>()
        var start = 0
        val n = line.length
        while (start < n) {
            var end = minOf(start + max, n)
            if (end < n) {
                // Never cut through a surrogate pair (CJK Extension B names,
                // emoji): step back one unit if the boundary splits one.
                if (end > start + 1 && line[end - 1].isHighSurrogate() && line[end].isLowSurrogate()) {
                    end--
                }
                val floor = start + max / 2
                var cut = -1
                // Prefer a sentence boundary anywhere in the window; fall
                // back to whitespace only when no sentence end exists there.
                // Stopping at the first whitespace split sentences in half.
                for (i in end - 1 downTo floor) {
                    val c = line[i]
                    if (c == '。' || c == '．' || c == '！' || c == '？' || c == '.' || c == '!' || c == '?' ||
                        c == ';' || c == '；'
                    ) {
                        cut = i + 1
                        // Keep a trailing closing quote/bracket with its
                        // sentence: "……。」" must not start the next page
                        // with a stranded 」.
                        while (cut < n && cut - start < max && line[cut] in CLOSERS) cut++
                        break
                    }
                }
                if (cut < 0) {
                    for (i in end - 1 downTo floor) {
                        if (line[i].isWhitespace()) {
                            cut = i + 1
                            break
                        }
                    }
                }
                if (cut > start) end = cut
                if (end > start + 1 && end < n && line[end - 1].isHighSurrogate() && line[end].isLowSurrogate()) {
                    end--
                }
            }
            var s = start
            var e = end
            while (s < e && line[s].isWhitespace()) s++
            while (e > s && line[e - 1].isWhitespace()) e--
            if (e > s) out.add(line.substring(s, e))
            start = end
        }
        return out
    }
}
