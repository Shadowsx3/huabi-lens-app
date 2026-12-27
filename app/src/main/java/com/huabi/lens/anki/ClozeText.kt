package com.huabi.lens.anki

/**
 * Pure tools for Anki cloze-deletion text.
 *
 * Anki recognises a deletion as `{{cN::answer}}` or `{{cN::answer::hint}}`,
 * where N is a positive integer. Every DISTINCT number in a note's cloze
 * field becomes one card (c1, c2, c3 ...), while using the same number more
 * than once hides all of those spans at once on one card.
 *
 * Everything here works on PLAIN text and produces the HTML-safe field
 * value Anki expects:
 *  - `<`, `>`, `&`, quotes and line breaks in literal text are escaped
 *    (line breaks become `<br>`);
 *  - literal `{{` / `}}` in the source are neutralised as HTML character
 *    references so user text can never be misread as cloze or mustache
 *    markup, and pre-existing `{{...}}` spans in the sentence are protected
 *    from being wrapped a second time;
 *  - overlapping and nested targets resolve to the longest match, and
 *    targets are numbered by where they appear in the sentence (left to
 *    right), not by the order the caller listed them.
 *
 * No Android imports: unit-testable on the JVM.
 */
object ClozeText {

    /** One word (or phrase) to hide. [hint] is Anki's optional grey hint
     *  shown on the front; blank or null means no hint. */
    data class Target(val surface: String, val hint: String? = null)

    /** How several targets map onto card numbers.
     *  - [SEPARATE]: target 1 -> c1, target 2 -> c2 ... (one card per target);
     *  - [SAME]: every target uses [Options.startIndex] (one card hiding all).
     */
    enum class Numbering { SEPARATE, SAME }

    data class Options(
        val numbering: Numbering = Numbering.SEPARATE,
        /** First cloze number to assign. Clamped to at least 1. */
        val startIndex: Int = 1,
    )

    data class Result(
        /** The cloze-ready field value. */
        val text: String,
        /** Number of distinct c-numbers in [text] (cards Anki will make). */
        val cardCount: Int,
        /** Number of wrapped spans (a repeated word counts once per span). */
        val deletions: Int,
        /** Distinct target surfaces that matched, in sentence order. */
        val matched: List<String> = emptyList(),
    )

    private val CLOZE_NUMBER = Regex("""\{\{c(\d+)::""")
    private val CLOZE_SPAN = Regex(
        """\{\{c(\d+)::(.*?)(?:::(.*?))?\}\}""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val MUSTACHE_SPAN = Regex("""\{\{.*?\}\}""", RegexOption.DOT_MATCHES_ALL)

    private data class Hit(val start: Int, val end: Int, val surface: String)

    /**
     * Wraps every non-overlapping occurrence of the given [targets] in
     * [sentence] as cloze deletions. Matching is exact, case-sensitive and
     * literal (no regex metacharacters). A shorter target nested inside a
     * longer one (or overlapping it) is dropped; at the same start position
     * the longer target wins. Repeats of the same surface share one cloze
     * number, so "猫と猫" with target 猫 becomes `{{c1::猫}}と{{c1::猫}}` on one
     * card. Spans inside an existing `{{...}}` in [sentence] are left alone
     * and rendered literally.
     *
     * Returns [Result.text] with zero deletions when nothing matches (the
     * sentence is then only escaped). Callers that need a guaranteed
     * deletion fall back to [wrapWord] with the whole sentence.
     */
    fun build(
        sentence: String,
        targets: List<Target>,
        options: Options = Options(),
    ): Result {
        if (sentence.isEmpty()) return Result("", 0, 0)
        val unique = linkedMapOf<String, Target>()
        for (t in targets) {
            val surface = t.surface.trim()
            if (surface.isEmpty()) continue
            unique.getOrPut(surface) { Target(surface, t.hint?.trim()?.takeIf { it.isNotEmpty() }) }
        }
        if (unique.isEmpty()) return Result(escapeLiteral(sentence), 0, 0)

        val protectedRanges = MUSTACHE_SPAN.findAll(sentence).map { it.range }.toList()
        fun isProtected(start: Int, end: Int): Boolean =
            protectedRanges.any { start <= it.last && it.first <= end - 1 }

        val hits = ArrayList<Hit>()
        for (surface in unique.keys) {
            var from = 0
            while (from <= sentence.length - surface.length) {
                val at = sentence.indexOf(surface, from)
                if (at < 0) break
                val end = at + surface.length
                if (!isProtected(at, end)) hits += Hit(at, end, surface)
                from = at + 1
            }
        }
        val ordered = hits.sortedWith(
            compareBy<Hit> { it.start }.thenByDescending { it.end - it.start },
        )
        val accepted = ArrayList<Hit>()
        var cursor = 0
        for (h in ordered) {
            if (h.start < cursor) continue
            accepted += h
            cursor = h.end
        }
        if (accepted.isEmpty()) return Result(escapeLiteral(sentence), 0, 0)

        val start = options.startIndex.coerceAtLeast(1)
        val indexBySurface = LinkedHashMap<String, Int>()
        val matched = ArrayList<String>()
        var next = start
        val sb = StringBuilder(sentence.length + 16)
        var pos = 0
        for (h in accepted) {
            if (h.start > pos) sb.append(escapeLiteral(sentence.substring(pos, h.start)))
            val index = indexBySurface.getOrPut(h.surface) {
                if (options.numbering == Numbering.SAME) start else next.also { next++ }
            }
            if (h.surface !in matched) matched += h.surface
            sb.append("{{c").append(index).append("::")
                .append(escapeClozeBody(h.surface))
            unique[h.surface]?.hint?.let { hint ->
                val clean = sanitizeHint(hint)
                if (clean.isNotEmpty()) sb.append("::").append(clean)
            }
            sb.append("}}")
            pos = h.end
        }
        if (pos < sentence.length) sb.append(escapeLiteral(sentence.substring(pos)))
        val cardCount = accepted.map { indexBySurface.getValue(it.surface) }.distinct().size
        return Result(sb.toString(), cardCount, accepted.size, matched)
    }

    /**
     * Wraps a single word/phrase as one cloze deletion with number [index]
     * (clamped to at least 1). Used for word-mode cloze cards and as the
     * whole-sentence fallback when no target matches. Returns "" for a
     * blank word.
     */
    fun wrapWord(
        word: String,
        hint: String? = null,
        index: Int = 1,
    ): String {
        val trimmed = word.trim()
        if (trimmed.isEmpty()) return ""
        val n = index.coerceAtLeast(1)
        val cleanHint = hint?.let(::sanitizeHint).orEmpty()
        return buildString {
            append("{{c").append(n).append("::").append(escapeClozeBody(trimmed))
            if (cleanHint.isNotEmpty()) append("::").append(cleanHint)
            append("}}")
        }
    }

    /**
     * Escapes a literal chunk of plain text for a cloze field: HTML
     * metacharacters escaped, line breaks as `<br>`, and literal `{{` / `}}`
     * neutralised as character references so they render as typed instead of
     * opening cloze or mustache markup.
     */
    fun escapeLiteral(text: String): String {
        if (text.isEmpty()) return text
        val escaped = buildString(text.length + 16) {
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c == '\r' || c == '\n') {
                    append("<br>")
                    i++
                    while (i < text.length && (text[i] == '\r' || text[i] == '\n')) i++
                    continue
                }
                appendHtmlChar(c)
                i++
            }
        }
        return neutraliseBraces(escaped)
    }

    /**
     * Escapes text that sits INSIDE a `{{cN::answer}}` body: like
     * [escapeLiteral], plus `::` becomes `&#58;&#58;` because Anki treats the
     * first `::` inside a cloze as the hint separator. Renders identically.
     */
    fun escapeClozeBody(text: String): String =
        neutraliseBraces(escapeHtmlKeepNewlines(text))
            .replace("::", "&#58;&#58;")

    /**
     * Cleans a cloze hint: single line, trimmed, HTML escaped, and stripped
     * of `{{`, `}}` and `::` so it cannot terminate or re-split the cloze.
     */
    fun sanitizeHint(hint: String): String {
        val oneLine = hint.replace(Regex("[\\r\\n]+"), " ").trim()
        if (oneLine.isEmpty()) return ""
        val escaped = buildString(oneLine.length + 8) {
            for (c in oneLine) appendHtmlChar(c)
        }
        return neutraliseBraces(escaped).replace("::", "&#58;&#58;")
    }

    /** Distinct cloze numbers present in [text], ascending. */
    fun parseNumbers(text: String): List<Int> =
        CLOZE_NUMBER.findAll(text)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it > 0 }
            .distinct()
            .sorted()
            .toList()

    /** How many cards Anki will generate from [text] (distinct c-numbers). */
    fun cardCount(text: String): Int = parseNumbers(text).size

    /** Largest cloze number in [text], or 0 when there is none. */
    fun maxIndex(text: String): Int = parseNumbers(text).lastOrNull() ?: 0

    /** First unused cloze number after the ones already in [text]. */
    fun nextIndex(text: String): Int = maxIndex(text) + 1

    /** True when [text] carries at least one `{{cN::...}}` deletion. */
    fun hasCloze(text: String): Boolean = CLOZE_NUMBER.containsMatchIn(text)

    /**
     * Removes cloze markup, keeping the answer text: `友達に{{c1::聞いた::きく}}`
     * becomes `友達に聞いた`. Used for previews, tests and "show answer" tools.
     */
    fun stripCloze(text: String): String =
        CLOZE_SPAN.replace(text) { it.groupValues[2] }

    private fun neutraliseBraces(s: String): String =
        s.replace("{{", "&#123;{").replace("}}", "}&#125;")

    private fun escapeHtmlKeepNewlines(text: String): String = buildString(text.length + 8) {
        for (c in text) appendHtmlChar(c)
    }

    private fun StringBuilder.appendHtmlChar(c: Char) {
        when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(c)
        }
    }
}
