package com.huabi.lens.ui

import com.huabi.lens.model.CharacterDetail
import com.huabi.lens.model.FrequencyTag
import com.huabi.lens.model.KanjiDetail
import java.util.Locale

/**
 * Pure helpers for the compact game lookup card's "meaning in this line"
 * gloss and its level / frequency chips.
 *
 * No Android types, no resources and no I/O live here: the card decides
 * which strings to show, and these rules stay JVM-testable. The gloss is
 * always the first usable definition (preferring a sense whose part of
 * speech matches a known hint), cleaned of markup/ruby, bounded to one
 * short line and never carrying a romaji annotation over Japanese text.
 */
object ContextGloss {

    /** Soft cap on a compact-card gloss, in Unicode code points. */
    const val MAX_GLOSS_CODE_POINTS = 40

    /** The single-character ellipsis a truncated gloss ends with. */
    const val ELLIPSIS = "…"

    /** At most this many level chips fit a compact card row. */
    const val MAX_LEVEL_CHIPS = 2

    /** Default number of frequency chips on a compact card row. */
    const val MAX_FREQUENCY_CHIPS = 2

    /** Which visual family a compact chip belongs to. */
    enum class ChipKind { LEVEL, COMMON, STARS, FREQUENCY }

    /** One compact chip: its [kind] picks the card's colour, [text] is
     *  already display-ready (dictionary data or a localized label). */
    data class Chip(val kind: ChipKind, val text: String)

    /** One candidate sense: its raw POS tags and its gloss text (which may
     *  still carry dictionary markup or ruby). */
    data class Sense(
        val pos: List<String> = emptyList(),
        val text: String,
    )

    /**
     * Pick the one-line gloss for a compact card.
     *
     * If any of [posHints] / [inflectionHints] names a part of speech, the
     * first usable sense whose POS matches wins; otherwise (or when none
     * matches) the first usable sense in order wins. A sense is usable only
     * when its text still has content after cleaning. Returns null when no
     * sense yields a usable gloss.
     */
    @JvmOverloads
    fun pickGloss(
        senses: List<Sense>,
        posHints: List<String> = emptyList(),
        inflectionHints: List<String> = emptyList(),
        maxCodePoints: Int = MAX_GLOSS_CODE_POINTS,
    ): String? {
        if (senses.isEmpty()) return null
        val hints = (posHints + inflectionHints)
            .map(::normalizePos)
            .filter { it.isNotEmpty() }
            .distinct()
        var fallback: String? = null
        for (sense in senses) {
            val cleaned = cleanMarkup(sense.text)
            if (cleaned.isEmpty()) continue
            if (fallback == null) fallback = cleaned
            if (hints.isNotEmpty() && matchesPos(sense.pos, hints)) {
                return truncateCodePoints(cleaned, maxCodePoints)
            }
        }
        return fallback?.let { truncateCodePoints(it, maxCodePoints) }
    }

    /** [pickGloss] over the word rows' own [SenseDisplay] payload. */
    @JvmOverloads
    fun pickGlossFromDisplays(
        senses: List<SenseDisplay>,
        maxCodePoints: Int = MAX_GLOSS_CODE_POINTS,
    ): String? = pickGloss(
        senses = senses.map { Sense(pos = it.pos, text = it.definition) },
        maxCodePoints = maxCodePoints,
    )

    /**
     * Strip markup, ruby readings and romaji annotations from a dictionary
     * gloss, decode common entities and collapse it to one space-separated
     * line. Returns "" when nothing readable remains.
     */
    fun cleanMarkup(raw: String): String {
        if (raw.isEmpty()) return ""
        var s = raw
        // Ruby readings first: their text is an annotation, never the gloss.
        s = RT_BLOCK.replace(s, "")
        // `{漢字|かんじ}` ruby keeps the base text only.
        s = BRACE_RUBY.replace(s) { it.groupValues[1] }
        s = BR_TAG.replace(s, " ")
        s = BLOCK_TAG.replace(s, " ")
        s = ANY_TAG.replace(s, "")
        s = decodeEntities(s)
        // An entity may have encoded a tag (`&lt;b&gt;`): strip what it hid.
        s = ANY_TAG.replace(s, "")
        // Romaji in brackets right after Japanese (`会う (au)`) is an
        // annotation over the Japanese, not part of the gloss.
        s = PAREN_ROMAJI.replace(s, "")
        s = s.replace('\u00AD', ' ').replace("\u200B", "")
        s = WHITESPACE.replace(s, " ").trim()
        return s
    }

    /**
     * Bound [text] to [maxCodePoints] Unicode code points, appending
     * [ellipsis] when it had to be cut. Iterates by code point so a
     * surrogate pair (emoji, rare kanji) is never split. A short text is
     * returned unchanged.
     */
    @JvmOverloads
    fun truncateCodePoints(
        text: String,
        maxCodePoints: Int = MAX_GLOSS_CODE_POINTS,
        ellipsis: String = ELLIPSIS,
    ): String {
        if (maxCodePoints <= 0) return ""
        if (text.codePointCount(0, text.length) <= maxCodePoints) return text
        val ellipsisCount = ellipsis.codePointCount(0, ellipsis.length)
        if (ellipsisCount >= maxCodePoints) {
            val end = ellipsis.offsetByCodePoints(0, maxCodePoints)
            return ellipsis.substring(0, end)
        }
        val keep = maxCodePoints - ellipsisCount
        val end = text.offsetByCodePoints(0, keep)
        val head = text.substring(0, end).trimEnd()
        return head + ellipsis
    }

    /**
     * Normalize stored JLPT labels (`"N3"`, `"3"`, `"jlpt n4"`) to their
     * numeric levels (1 = N1 … 5 = N5). Unknown and blank labels are
     * dropped, distinct levels keep first-seen order and at most
     * [MAX_LEVEL_CHIPS] are returned. Never invents a level.
     */
    fun jlptLevels(raw: List<String>): List<Int> = raw.asSequence()
        .mapNotNull(::parseJlptLevel)
        .distinct()
        .take(MAX_LEVEL_CHIPS)
        .toList()

    /** Parse one stored JLPT label into 1..5, or null when it names none. */
    fun parseJlptLevel(raw: String): Int? {
        val match = JLPT_LEVEL.matchEntire(raw.trim()) ?: return null
        val level = match.groupValues[1].toIntOrNull() ?: return null
        return level.takeIf { it in 1..5 }
    }

    /**
     * The hardest JLPT level (smallest number, 1 = N1 … 5 = N5) among the
     * word's kanji characters that carry one; null when no character does.
     * A compact hint derived strictly from existing kanji metadata, never a
     * word-level classification.
     */
    fun kanjiLevel(characters: List<CharacterDetail>): Int? = characters.asSequence()
        .mapNotNull { (it as? KanjiDetail)?.jlpt?.takeIf { level -> level in 1..5 } }
        .minOrNull()

    /**
     * The compact card's chip row, in reading order: level chips, Common,
     * the frequency stars, then up to [maxFrequencyChips] per-dictionary
     * frequency chips (`"Source: display"`). Blank labels/tags are dropped
     * and nothing is synthesized when the data is absent.
     */
    @JvmOverloads
    fun chips(
        levelLabels: List<String> = emptyList(),
        commonLabel: String? = null,
        freqScore: Int = 0,
        frequencies: List<FrequencyTag> = emptyList(),
        maxFrequencyChips: Int = MAX_FREQUENCY_CHIPS,
    ): List<Chip> = buildList {
        levelLabels.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_LEVEL_CHIPS)
            .forEach { add(Chip(ChipKind.LEVEL, it)) }
        commonLabel?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(Chip(ChipKind.COMMON, it))
        }
        if (freqScore > 0) {
            add(Chip(ChipKind.STARS, "★".repeat(freqScore.coerceAtMost(5))))
        }
        val limit = maxFrequencyChips.coerceAtLeast(0)
        if (limit > 0) {
            frequencies.asSequence()
                .mapNotNull(::frequencyChipText)
                .distinct()
                .take(limit)
                .forEach { add(Chip(ChipKind.FREQUENCY, it)) }
        }
    }

    /** One imported frequency dictionary's chip text (`"JPDB: 1234"`), or
     *  null when the tag has neither a source nor a display value. */
    fun frequencyChipText(tag: FrequencyTag): String? {
        val source = tag.source.trim()
        val display = tag.display.trim()
        return when {
            source.isEmpty() -> display.takeIf { it.isNotEmpty() }
            display.isEmpty() -> source
            else -> "$source: $display"
        }
    }

    // ── Markup cleaning internals ────────────────────────────────────────

    private val RT_BLOCK = Regex("(?is)<(rt|rp)\\b[^>]*>.*?</\\1\\s*>")
    private val BRACE_RUBY = Regex("\\{([^{}|]+)\\|[^{}]*\\}")
    private val BR_TAG = Regex("(?i)<br\\s*/?>")
    private val BLOCK_TAG = Regex(
        "(?i)</?(p|div|li|ul|ol|tr|td|th|table|section|article|h[1-6]|blockquote|pre|hr)\\b[^>]*>",
    )
    private val ANY_TAG = Regex("(?s)<[^>]*>")
    private val PAREN_ROMAJI = Regex(
        "(?<=[\\u3040-\\u30FF\\u3400-\\u4DBF\\u4E00-\\u9FFF])[ \\t]*[\\(\\[\\{][A-Za-z\\u00C0-\\u024F' .\\-]{1,48}[\\)\\]\\}]",
    )
    private val WHITESPACE = Regex("[\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]+")
    private val ENTITY = Regex("&(#x[0-9A-Fa-f]+|#[0-9]+|[A-Za-z][A-Za-z0-9]+);")
    private val JLPT_LEVEL = Regex("(?i)^(?:JLPT[\\s_-]*)?N?\\s*([1-5])\$")

    private val NAMED_ENTITIES = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to " ",
        "hellip" to ELLIPSIS,
        "ndash" to "-",
        "mdash" to "-",
        "lsquo" to "'",
        "rsquo" to "'",
        "ldquo" to "\"",
        "rdquo" to "\"",
    )

    private fun decodeEntities(raw: String): String = ENTITY.replace(raw) { match ->
        val body = match.groupValues[1]
        when {
            body.startsWith("#x", ignoreCase = true) ->
                body.drop(2).toIntOrNull(16)?.let(::codePointString) ?: match.value
            body.startsWith("#") ->
                body.drop(1).toIntOrNull()?.let(::codePointString) ?: match.value
            else -> NAMED_ENTITIES[body.lowercase(Locale.ROOT)] ?: match.value
        }
    }

    private fun codePointString(codePoint: Int): String =
        if (codePoint in 0..0x10FFFF && codePoint !in 0xD800..0xDFFF) {
            String(Character.toChars(codePoint))
        } else {
            ""
        }

    // ── POS matching internals ───────────────────────────────────────────

    private enum class PosFamily {
        VERB, I_ADJECTIVE, NA_ADJECTIVE, NOUN, PRONOUN, COUNTER, ADVERB,
        PARTICLE, EXPRESSION, AUXILIARY, CONJUNCTION, INTERJECTION, PREFIX, SUFFIX,
    }

    private val BROAD_POS_HINTS = setOf(
        "v", "verb", "verbs", "godan verb", "ichidan verb", "transitive verb",
        "intransitive verb", "auxiliary verb", "aux verb", "動詞",
        "n", "noun", "nouns", "名詞",
        "adj", "adjective", "adjectives", "i-adjective", "na-adjective",
        "形容詞", "形容動詞",
        "adv", "adverb", "adverbs", "副詞",
        "prt", "particle", "particles", "助詞",
        "exp", "expression", "expressions",
        "aux", "auxiliary", "auxiliaries", "cop", "copula",
        "pn", "pronoun", "pronouns", "代名詞",
        "ctr", "counter", "counters", "助数詞",
        "conj", "conjunction", "conjunctions", "接続詞",
        "int", "interjection", "interjections", "感動詞",
        "pref", "prefix", "prefixes", "接頭",
        "suf", "suffix", "suffixes", "接尾",
    )

    private fun normalizePos(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

    private fun matchesPos(sensePos: List<String>, hints: List<String>): Boolean {
        val tokens = sensePos.map(::normalizePos).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        for (hint in hints) {
            for (token in tokens) {
                if (hint == token) return true
                if (hint in BROAD_POS_HINTS) {
                    val hintFamily = posFamily(hint) ?: continue
                    if (hintFamily == posFamily(token)) return true
                }
            }
        }
        return false
    }

    private fun posFamily(raw: String): PosFamily? {
        val p = normalizePos(raw)
        if (p.isEmpty()) return null
        return when {
            p == "adj-i" || p == "adj-ix" || p == "adj" ||
                p.contains("i-adjective") || p.contains("形容詞") ||
                p.startsWith("形-い") || p.startsWith("形.i") ||
                (p.contains("adjective") && !p.contains("na-adjective") &&
                    !p.contains("adjectival noun")) -> PosFamily.I_ADJECTIVE
            p == "adj-na" || p.contains("na-adjective") ||
                p.contains("adjectival noun") || p.contains("形容動詞") ||
                p.contains("形状詞") || p.startsWith("形-な") -> PosFamily.NA_ADJECTIVE
            p == "v" || p.startsWith("v1") || p.startsWith("v5") || p.startsWith("vs") ||
                p == "vi" || p == "vt" || p == "vk" || p == "vz" || p == "vn" || p == "vr" ||
                p == "aux-v" || p.startsWith("v-") || p.contains("verb") ||
                p.contains("godan") || p.contains("ichidan") || p.contains("動詞") ->
                PosFamily.VERB
            p == "adv" || p == "n-adv" || p.contains("adverb") || p.contains("副詞") ->
                PosFamily.ADVERB
            p == "prt" || p.contains("particle") || p.contains("助詞") -> PosFamily.PARTICLE
            p == "exp" || p.contains("expression") -> PosFamily.EXPRESSION
            p == "aux" || p == "aux-adj" || p == "cop" || p.contains("auxiliary") || p.contains("copula") ->
                PosFamily.AUXILIARY
            p == "conj" || p.contains("conjunction") || p.contains("接続詞") -> PosFamily.CONJUNCTION
            p == "int" || p.contains("interjection") || p.contains("感動詞") -> PosFamily.INTERJECTION
            p == "pref" || p.contains("prefix") || p.contains("接頭") -> PosFamily.PREFIX
            p == "suf" || p.contains("suffix") || p.contains("接尾") -> PosFamily.SUFFIX
            p == "pn" || p.contains("pronoun") || p.contains("代名詞") -> PosFamily.PRONOUN
            p == "ctr" || p.contains("counter") || p.contains("助数詞") -> PosFamily.COUNTER
            p == "n" || p.startsWith("n-") || p.contains("noun") || p.contains("名詞") -> PosFamily.NOUN
            else -> null
        }
    }
}
