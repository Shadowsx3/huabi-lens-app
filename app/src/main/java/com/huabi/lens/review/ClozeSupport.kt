package com.huabi.lens.review

/**
 * Pure plain-text cloze tools for local Review cards.
 *
 * Deletions use the same syntax Anki recognises:
 * `{{cN::answer}}` or `{{cN::answer::hint}}` with N a positive integer.
 * Spans with the same number are hidden together; distinct numbers are
 * previewed one at a time (the lowest number is the active question).
 *
 * Unlike `anki.ClozeText` (which produces HTML-escaped Anki field values),
 * this helper works on the plain text stored in [ReviewCard.clozeText] and
 * never adds HTML entities: the stored value stays readable and editable, and
 * the layout renders it with native styled text. Malformed or non-numeric
 * `{{...}}` spans are treated as literal text, so arbitrary sentences from
 * Thai, CJK or any other script can never crash parsing.
 *
 * No Android imports: unit-testable on the JVM.
 */
object ClozeSupport {

    /** Placeholder shown in place of a hidden deletion. */
    const val BLANK = "____"

    /** One parsed piece of a cloze sentence. */
    data class Part(
        val text: String,
        val deletion: Boolean = false,
        val index: Int = 0,
        val hint: String = "",
    )

    private val SPAN = Regex(
        """\{\{c(\d+)::(.*?)(?:::(.*?))?\}\}""",
        RegexOption.DOT_MATCHES_ALL,
    )

    private val WHITESPACE = Regex("\\s+")

    /** Splits [text] into literal text parts and valid cloze deletions. */
    fun parse(text: String): List<Part> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<Part>()
        var last = 0
        for (match in SPAN.findAll(text)) {
            if (match.range.first > last) {
                out += Part(text.substring(last, match.range.first))
            }
            val index = match.groupValues[1].toIntOrNull() ?: 0
            if (index > 0) {
                out += Part(
                    text = match.groupValues[2],
                    deletion = true,
                    index = index,
                    hint = match.groupValues[3],
                )
            } else {
                out += Part(match.value)
            }
            last = match.range.last + 1
        }
        if (last < text.length) out += Part(text.substring(last))
        return out
    }

    /** Distinct cloze numbers present in [text], ascending. */
    fun numbers(text: String): List<Int> =
        parse(text).filter { it.deletion }.map { it.index }.distinct().sorted()

    /** How many distinct cloze numbers the text has. */
    fun cardCount(text: String): Int = numbers(text).size

    /** Largest cloze number in [text], or 0 when there is none. */
    fun maxIndex(text: String): Int = numbers(text).lastOrNull() ?: 0

    /** First unused cloze number after the ones already in [text]. */
    fun nextIndex(text: String): Int = maxIndex(text) + 1

    /** True when [text] carries at least one valid `{{cN::...}}` deletion. */
    fun hasCloze(text: String): Boolean = parse(text).any { it.deletion }

    /**
     * The cloze number shown for the question: [index] when given and present
     * in the text, otherwise the lowest number; null when there are none.
     */
    fun activeIndex(text: String, index: Int? = null): Int? {
        val present = numbers(text)
        if (present.isEmpty()) return null
        return if (index != null && index in present) index else present.first()
    }

    /** Revealed sentence with every deletion replaced by its answer text. */
    fun strip(text: String): String = parse(text).joinToString("") { it.text }

    /** Alias of [strip] used when showing the answered side of a cloze card. */
    fun back(text: String, index: Int? = null): String = strip(text)

    /**
     * Question side: deletions with the active number become [blank] (plus
     * `(hint)` when the deletion has a hint); other numbers show their answer,
     * matching Anki where one card hides one cloze number at a time.
     */
    fun front(text: String, index: Int? = null, blank: String = BLANK): String {
        val active = activeIndex(text, index) ?: 0
        val out = StringBuilder(text.length)
        for (part in parse(text)) {
            if (!part.deletion) {
                out.append(part.text)
            } else if (part.index == active) {
                out.append(blank)
                if (part.hint.isNotBlank()) out.append(" (").append(part.hint).append(")")
            } else {
                out.append(part.text)
            }
        }
        return out.toString()
    }

    /** Answer text of the first deletion with the active number, or "" when none matches. */
    fun answer(text: String, index: Int? = null): String {
        val active = activeIndex(text, index) ?: return ""
        return parse(text).firstOrNull { it.deletion && it.index == active }?.text.orEmpty()
    }

    /** All distinct deletion answers in sentence order. */
    fun answers(text: String): List<String> =
        parse(text).filter { it.deletion }.map { it.text }.distinct()

    /**
     * Wraps every non-overlapping occurrence of [target] in [sentence] as
     * `{{cN::target}}` (or `{{cN::target::hint}}`). Matching is exact and
     * case-sensitive. [index] defaults to [nextIndex] of the current sentence;
     * repeated occurrences share that one number. Existing `{{...}}` spans are
     * never wrapped again, and a shorter match overlapping an existing span is
     * skipped. Returns null when [target] is blank or does not occur in a
     * non-empty [sentence]. For a blank sentence the wrapped target alone is
     * returned so a card can be started from just a word.
     */
    fun wrapTarget(
        sentence: String,
        target: String,
        hint: String? = null,
        index: Int? = null,
    ): String? {
        val wanted = cleanTarget(target)
        if (wanted.isEmpty()) return null
        val text = sentence.trim()
        val cleanHint = cleanHint(hint)
        val number = (index ?: nextIndex(text)).coerceAtLeast(1)
        if (text.isEmpty()) return buildToken(number, wanted, cleanHint)
        val protectedRanges = SPAN.findAll(text).map { it.range }.toList()
        val out = StringBuilder(text.length + 16)
        var pos = 0
        var wrapped = 0
        while (pos <= text.length - wanted.length) {
            val found = text.indexOf(wanted, pos)
            if (found < 0) break
            val end = found + wanted.length
            val overlaps = protectedRanges.any { found <= it.last && it.first <= end - 1 }
            if (overlaps) {
                out.append(text, pos, found + 1)
                pos = found + 1
                continue
            }
            out.append(text, pos, found)
            out.append(buildToken(number, wanted, cleanHint))
            pos = end
            wrapped++
        }
        if (wrapped == 0) return null
        if (pos < text.length) out.append(text, pos, text.length)
        return out.toString()
    }

    /** Wraps [word] alone as one deletion with number [index] (clamped to at least 1); "" for a blank word. */
    fun wrapWord(word: String, hint: String? = null, index: Int = 1): String {
        val clean = cleanTarget(word)
        if (clean.isEmpty()) return ""
        return buildToken(index.coerceAtLeast(1), clean, cleanHint(hint))
    }

    private fun buildToken(number: Int, body: String, hint: String): String = buildString {
        append("{{c").append(number).append("::").append(body)
        if (hint.isNotEmpty()) append("::").append(hint)
        append("}}")
    }

    private fun cleanTarget(raw: String): String =
        raw.replace(WHITESPACE, " ")
            .trim()
            .replace("::", ":")
            .replace("{", "")
            .replace("}", "")

    private fun cleanHint(raw: String?): String {
        if (raw == null) return ""
        return raw.replace(WHITESPACE, " ")
            .trim()
            .replace("::", ":")
            .replace("{", "")
            .replace("}", "")
    }
}
