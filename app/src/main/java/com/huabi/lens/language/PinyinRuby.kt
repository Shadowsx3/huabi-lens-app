package com.huabi.lens.language

import java.util.Locale

/** One piece of Chinese ruby text: a hanzi with its pinyin reading, or a
 *  run of non-hanzi characters with no reading ([pinyin] null). */
data class PinyinRubyPiece(val text: String, val pinyin: String?)

/**
 * Per-character pinyin ruby for Chinese words and sentences, and the single
 * place that turns a word-level reading into one syllable per hanzi.
 *
 * Why this exists: a Chinese dictionary reading is a word-level, space
 * separated string ("yín háng", "dōng xi", "hǎo wánr"), with neutral tones
 * unmarked and erhua sometimes attached to the last syllable. A word card,
 * an inline ruby span, an Anki field or the overlay needs one syllable over
 * each hanzi. Every caller that zipped `reading.split(" ")` against the
 * characters got a different bug class: numbered readings left unmarked,
 * erhua words (花儿 huār, 好玩儿 hǎo wánr) off by one, neutral-tone "r" or
 * "5" syllables counted as separate syllables, or a contextual heteronym
 * reading ignored in favour of whatever per-character table the tokenizer
 * had. This object owns the alignment once.
 *
 * Pure Kotlin, no Android or dictionary dependency, so it is unit-testable
 * and safe to call from renderers, the engine and Anki card builders.
 */
object PinyinRuby {

    /** CJK Unified Ideographs, Extension A, CJK Compatibility Ideographs and
     *  the ideographic zero 〇 (二〇二六), the same set the Chinese engine
     *  treats as a character ([ChineseWordMatch.isHanzi]). */
    fun isHanzi(c: Char): Boolean =
        c.code in 0x4e00..0x9fff || c.code in 0x3400..0x4dbf ||
            c.code in 0xf900..0xfaff || c == '\u3007'

    /** 儿/兒: the only characters that carry attached erhua (花儿 huār). */
    private fun isErhuaChar(c: Char): Boolean = c == '儿' || c == '兒'

    /** Tone-marked syllables of [reading], one token per syllable. Zhuyin,
     *  numbered ("yin2 hang2") and tone-marked forms all normalize to the
     *  same tokens; see [PinyinFormatter.syllablesOf]. */
    fun syllables(reading: String?): List<String> = PinyinFormatter.syllablesOf(reading)

    /** [reading] as normalized tone-marked pinyin, one space between
     *  syllables ("yín háng"); empty when there is no reading. */
    fun toneMarked(reading: String?): String = syllables(reading).joinToString(" ")

    /**
     * One tone-marked syllable per character of [text], aligned to its hanzi;
     * non-hanzi characters get null. Null when there is no usable reading, the
     * text has no hanzi, or the syllable count cannot be aligned (for example
     * a partial reading or a reading that is not pinyin at all).
     *
     * Erhua written on the last syllable (花儿 huār, 玩儿 wánr) splits into
     * the syllable plus a trailing "r" for the final 儿/兒, so the word still
     * lines up character by character. Spaced erhua ("huā r") already has two
     * syllables and needs no special case.
     */
    fun align(text: String, reading: String?): List<String?>? {
        if (text.isEmpty()) return null
        val syllables = syllables(reading)
        if (syllables.isEmpty()) return null
        // A reading that is merely the same LENGTH as the hanzi (an English
        // gloss, kana, garbage) must never become per-character ruby.
        if (!looksLikePinyin(syllables.joinToString(" "))) return null
        var hanziCount = 0
        var lastHanzi: Char? = null
        for (c in text) {
            if (isHanzi(c)) {
                hanziCount++
                lastHanzi = c
            }
        }
        if (hanziCount == 0) return null
        val aligned = alignSyllables(syllables, hanziCount, lastHanzi!!) ?: return null
        val out = ArrayList<String?>(text.length)
        var h = 0
        for (c in text) {
            if (isHanzi(c)) out.add(aligned[h++]) else out.add(null)
        }
        return out
    }

    private fun alignSyllables(
        syllables: List<String>,
        hanziCount: Int,
        lastHanzi: Char,
    ): List<String>? {
        if (syllables.size == hanziCount) return syllables
        // Attached erhua: one syllable fewer than hanzi, the last hanzi is
        // 儿/兒, and the last syllable ends in a non-syllabic "r".
        if (syllables.size == hanziCount - 1 && isErhuaChar(lastHanzi)) {
            val last = syllables.last()
            if (last.length > 2 && last.endsWith("r") && !last.endsWith("er") && hasVowel(last.dropLast(1))) {
                return syllables.dropLast(1) + last.dropLast(1) + "r"
            }
        }
        return null
    }

    /**
     * One reading per character of [surface], overriding [fallback] (the
     * tokenizer's per-character reading, if any) wherever [reading] aligns.
     * This is the heteronym path: a word-level contextual or dictionary
     * reading (银行 yín háng, 长大 zhǎng dà, 东西 dōng xi) always beats the
     * standalone per-character default (行 xíng, 长 cháng, 东 dōng 西 xī).
     *
     * When [reading] does not align, [fallback] is returned padded or
     * truncated to the text's length: an existing per-character reading is
     * never made worse by a reading that cannot be placed. The result always
     * has one entry per character of [surface].
     */
    fun perCharacterReading(
        surface: String,
        reading: String?,
        fallback: List<String?> = emptyList(),
    ): List<String?> {
        val out = MutableList<String?>(surface.length) { i -> fallback.getOrNull(i) }
        val aligned = align(surface, reading) ?: return out
        for (i in surface.indices) {
            val syllable = aligned[i]
            if (syllable != null) out[i] = syllable
        }
        return out
    }

    /**
     * [text] split into ruby pieces: every hanzi is its own piece carrying
     * its syllable, consecutive non-hanzi characters are grouped into one
     * reading-less piece. Null when the reading cannot be aligned (the caller
     * should fall back to a whole-word ruby or plain text).
     */
    fun parts(text: String, reading: String?): List<PinyinRubyPiece>? {
        val aligned = align(text, reading) ?: return null
        val out = ArrayList<PinyinRubyPiece>(text.length)
        var plainStart = -1
        for (i in text.indices) {
            if (aligned[i] != null) {
                if (plainStart >= 0) {
                    out.add(PinyinRubyPiece(text.substring(plainStart, i), null))
                    plainStart = -1
                }
                out.add(PinyinRubyPiece(text[i].toString(), aligned[i]))
            } else if (plainStart < 0) {
                plainStart = i
            }
        }
        if (plainStart >= 0) out.add(PinyinRubyPiece(text.substring(plainStart), null))
        return out
    }

    /**
     * [ReadingPart]s for a ruby renderer ([SentenceAnnotation.hintAnnotations]):
     * one part per hanzi with its syllable, plain runs for everything else.
     * Returns [fallback] unchanged when [reading] does not align, and an
     * empty list when there is neither an aligned reading nor a fallback.
     * For a Chinese engine span whose per-character parts came from a
     * tokenizer but whose word reading was corrected for a heteronym, this
     * replaces the tokenizer's guesses with the chosen reading:
     *
     *     val parts = PinyinRuby.toReadingParts(surface, chosenReading, fallbackParts)
     */
    fun toReadingParts(
        text: String,
        reading: String?,
        fallback: List<ReadingPart> = emptyList(),
    ): List<ReadingPart> {
        val aligned = align(text, reading) ?: return fallback
        val out = ArrayList<ReadingPart>()
        var plainStart = -1
        for (i in text.indices) {
            if (aligned[i] != null) {
                if (plainStart >= 0) {
                    out.add(ReadingPart(text.substring(plainStart, i), null))
                    plainStart = -1
                }
                out.add(ReadingPart(text[i].toString(), aligned[i]))
            } else if (plainStart < 0) {
                plainStart = i
            }
        }
        if (plainStart >= 0) out.add(ReadingPart(text.substring(plainStart), null))
        return out
    }

    /**
     * Native ruby HTML: `<ruby>银<rt>yín</rt></ruby><ruby>行<rt>háng</rt></ruby>`.
     * Non-hanzi characters pass through HTML-escaped with no ruby. When the
     * reading cannot be aligned per character but is still pinyin and the
     * text holds hanzi, the whole text becomes one ruby with the full reading
     * (never misaligned per-character ruby). Blank/non-pinyin readings and
     * hanzi-free text render as escaped plain text.
     *
     * [rubyClass]/[rtClass] are optional CSS classes for styling and are
     * omitted when null or empty. Native `<ruby>` markup is what EPUB readers,
     * Sluka and WebView definition pages expect, not stacked spans.
     */
    fun rubyHtml(
        text: String,
        reading: String?,
        rubyClass: String? = null,
        rtClass: String? = null,
    ): String {
        if (text.isEmpty()) return ""
        val aligned = align(text, reading)
        if (aligned != null) {
            val out = StringBuilder(text.length * 4)
            var plainStart = -1
            for (i in text.indices) {
                if (aligned[i] != null) {
                    if (plainStart >= 0) {
                        out.append(escapeHtml(text.substring(plainStart, i)))
                        plainStart = -1
                    }
                    out.append(rubyTag(text[i].toString(), aligned[i]!!, rubyClass, rtClass))
                } else if (plainStart < 0) {
                    plainStart = i
                }
            }
            if (plainStart >= 0) out.append(escapeHtml(text.substring(plainStart)))
            return out.toString()
        }
        val marked = toneMarked(reading)
        if (marked.isEmpty() || !looksLikePinyin(marked) || text.none(::isHanzi)) return escapeHtml(text)
        return rubyTag(text, marked, rubyClass, rtClass)
    }

    /**
     * Anki furigana-filter bracket form for Chinese: `银[yín]<wbr>行[háng]`.
     * Each hanzi becomes `base[reading]`; non-hanzi characters stay plain
     * (HTML-escaped). [wbr] is inserted between adjacent brackets and around
     * them when non-empty (pass the card builder's `<wbr>`), so Anki's
     * `{{furigana:}}` filter centers each syllable over its own character
     * instead of one ruby over the whole word. A reading that cannot be
     * aligned per character returns null, and the caller falls back to its
     * whole-word bracket, never to misaligned ruby.
     */
    fun ankiFurigana(text: String, reading: String?, wbr: String = ""): String? {
        if (text.isEmpty()) return null
        val aligned = align(text, reading) ?: return null
        val sb = StringBuilder(text.length * 6)
        var prevBracket = false
        for (i in text.indices) {
            val syllable = aligned[i]
            if (syllable != null) {
                if (wbr.isNotEmpty() && !prevBracket) sb.append(wbr)
                sb.append(escapeHtml(text[i].toString())).append('[').append(escapeHtml(syllable)).append(']')
                if (wbr.isNotEmpty()) sb.append(wbr)
                prevBracket = true
            } else {
                sb.append(escapeHtml(text[i].toString()))
                prevBracket = false
            }
        }
        return sb.toString()
    }

    /** HTML-escape text for safe insertion into definition and card markup. */
    fun escapeHtml(text: String): String {
        if (text.none { it == '&' || it == '<' || it == '>' || it == '"' || it == '\'' }) return text
        val out = StringBuilder(text.length + 16)
        for (c in text) {
            when (c) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                '\'' -> out.append("&#39;")
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    private fun rubyTag(base: String, rt: String, rubyClass: String?, rtClass: String?): String {
        val sb = StringBuilder(base.length + rt.length + 24)
        sb.append("<ruby")
        if (!rubyClass.isNullOrEmpty()) {
            sb.append(" class=\"").append(escapeHtml(rubyClass)).append('"')
        }
        sb.append('>').append(escapeHtml(base)).append("<rt")
        if (!rtClass.isNullOrEmpty()) {
            sb.append(" class=\"").append(escapeHtml(rtClass)).append('"')
        }
        sb.append('>').append(escapeHtml(rt)).append("</rt></ruby>")
        return sb.toString()
    }

    /** True when [toneless] (lowercase, no tone marks, ü spelled ü) is one of
     *  the standard Hanyu Pinyin syllables. Shared with [PinyinFormatter] so
     *  numbered-reading conversion rejects labels and English words. */
    internal fun isPinyinSyllable(toneless: String): Boolean =
        plainPinyin(toneless.lowercase(Locale.ROOT)) in PINYIN_SYLLABLES

    /** Pinyin letters: Latin a-z plus ü, ê and the tone-marked vowels. */
    private const val PINYIN_LETTERS = "abcdefghijklmnopqrstuvwxyzüāáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜêếề"

    private fun hasVowel(s: String): Boolean =
        s.any { it.lowercaseChar() in "aeiouüāáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜêếề" }

    /** True when [reading] is pinyin: only pinyin letters and syllable
     *  separators, and every token is one or more real pinyin syllables. A
     *  kana, mixed-language or English reading ("not pinyin at all") must
     *  never be shown as Chinese ruby. */
    private fun looksLikePinyin(reading: String): Boolean {
        var hasLetter = false
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotEmpty()) {
                tokens += current.toString()
                current.setLength(0)
            }
        }
        for (c in reading.lowercase(Locale.ROOT)) {
            when {
                c.isWhitespace() || c == '\'' || c == '’' || c == '-' || c == '·' -> flush()
                c in PINYIN_LETTERS -> {
                    hasLetter = true
                    current.append(c)
                }
                else -> return false
            }
        }
        flush()
        return hasLetter && tokens.isNotEmpty() && tokens.all(::isPinyinToken)
    }

    /**
     * True when [token] (lowercased, tone marks kept) spells pinyin: one
     * syllable, or several written together ("dōngxī", "huār", "pīnyīn").
     * Checked by segmenting the toneless letters into known syllables, so a
     * mere run of Latin letters is not mistaken for pinyin.
     */
    private fun isPinyinToken(token: String): Boolean {
        val plain = plainPinyin(token)
        if (plain.isEmpty()) return false
        val reachable = BooleanArray(plain.length + 1)
        reachable[0] = true
        for (i in plain.indices) {
            if (!reachable[i]) continue
            val maxLen = minOf(MAX_PINYIN_SYLLABLE_LENGTH, plain.length - i)
            for (len in 1..maxLen) {
                if (plain.substring(i, i + len) in PINYIN_SYLLABLES) reachable[i + len] = true
            }
            if (reachable[plain.length]) return true
        }
        return reachable[plain.length]
    }

    /** Tone marks folded to their plain vowel, "v" to ü, for syllable lookup. */
    private fun plainPinyin(token: String): String {
        val out = StringBuilder(token.length)
        for (c in token) {
            out.append(
                when (c) {
                    'ā', 'á', 'ǎ', 'à' -> 'a'
                    'ē', 'é', 'ě', 'è' -> 'e'
                    'ī', 'í', 'ǐ', 'ì' -> 'i'
                    'ō', 'ó', 'ǒ', 'ò' -> 'o'
                    'ū', 'ú', 'ǔ', 'ù' -> 'u'
                    'ǖ', 'ǘ', 'ǚ', 'ǜ' -> 'ü'
                    'v' -> 'ü'
                    'ê', 'ế', 'ề' -> 'e'
                    else -> c
                },
            )
        }
        return out.toString()
    }

    private const val MAX_PINYIN_SYLLABLE_LENGTH = 6

    /**
     * Every standard Hanyu Pinyin syllable in toneless spelling, with ü kept
     * for n/l (nü, lüe) and u for the j/q/x/y spelling (ju, jue, yuan),
     * plus the syllabic interjections (m, n, ng, hm, hng) and erhua's "r".
     */
    private val PINYIN_SYLLABLES: Set<String> = buildSet {
        fun addFinals(initial: String, finals: String) {
            for (final in finals.split(' ')) {
                if (final.isNotEmpty()) add(initial + final)
            }
        }
        addFinals("", "a ai an ang ao e ei en eng er o ou m n ng hm hng r")
        addFinals("y", "i a e ao ou an in ang ing ong u ue uan un o")
        addFinals("w", "u a o ai ei an en ang eng")
        addFinals("b", "a o ai ei ao an en ang eng i ian iao ie in ing u")
        addFinals("p", "a o ai ei ao an en ang eng i ian iao ie in ing ou u")
        addFinals("m", "a o e ai ei ao ou an en ang eng i ian iao ie in ing iu u")
        addFinals("f", "a o ei ou an en ang eng u")
        addFinals("d", "a e ai ei ao ou an en ang eng i ia ian iao ie ing iu ong u uan ui un uo")
        addFinals("t", "a e ai ao ou an ang eng i ian iao ie ing ong u uan ui un uo")
        addFinals("n", "a e ai ei ao ou an en ang eng i ia ian iao ie iu in ing ong u uan un uo ü üe")
        addFinals("l", "a e ai ei ao ou an ang eng i ia ian iao ie iu in ing ong u uan un uo ü üe")
        addFinals("g", "a e ai ei ao ou an en ang eng ong u ua uai uan uang ui un uo")
        addFinals("k", "a e ai ei ao ou an en ang eng ong u ua uai uan uang ui un uo")
        addFinals("h", "a e ai ei ao ou an en ang eng ong u ua uai uan uang ui un uo")
        addFinals("j", "i ia ian iang iao ie in ing iong iu u uan ue un")
        addFinals("q", "i ia ian iang iao ie in ing iong iu u uan ue un")
        addFinals("x", "i ia ian iang iao ie in ing iong iu u uan ue un")
        addFinals("zh", "a e ai ei ao ou an en ang eng i ong u ua uai uan uang ui un uo")
        addFinals("ch", "a e ai ao ou an en ang eng i ong u ua uai uan uang ui un uo")
        addFinals("sh", "a e ai ei ao ou an en ang eng i ong u ua uai uan uang ui un uo")
        addFinals("r", "e ai ao ou an en ang eng i ong u ua uan ui un uo")
        addFinals("z", "a e ai ei ao ou an en ang eng i ong u uan ui un uo")
        addFinals("c", "a e ai ao ou an en ang eng i ong u uan ui un uo")
        addFinals("s", "a e ai ao ou an en ang eng i ong u uan ui un uo")
    }
}
