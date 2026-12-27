package com.huabi.lens.language

import java.util.Locale

/**
 * One quote-aware sentence-boundary scanner shared by every surface that
 * cuts sentences out of OCR, book, capture or dictionary text.
 *
 * Rules:
 *  - Terminal punctuation inside 「」『』（）() 【】 “” "" and similar pairs
 *    never splits the pair; it is held until the closing quote/bracket.
 *  - When a quoted sentence closes, it stays attached to what follows when
 *    that is a binder/attribution: Japanese particles and と/って (「…！」と
 *    いって…), Chinese speech attribution (「…！」他说), or a lowercase
 *    English reporting clause ("Wait!" she said). Adjacent quoted utterances
 *    ("Hi!" "Bye!") and ordinary next sentences still split.
 *  - Ellipses (…, ‥) never end a sentence on their own; dot runs ("...")
 *    end only when followed by whitespace/a closer/end.
 *  - Decimals (3.14), domains (example.com), abbreviations (Mr., e.g.,
 *    Ver.) and single-letter initials (J. K.) survive a Latin period.
 *  - [breakOnNewline] additionally treats hard line breaks as boundaries
 *    (plain-text reader/news paragraphs); wrapped OCR lines pass false.
 */
object SentenceBoundaries {
    private const val TERMINALS = "。！？!?．｡‼⁉"
    private const val FULL_TERMINALS = "。！？．｡‼⁉"
    private const val CLOSERS = "」』）)】〕〉》］]｝}”’\"'\u00BB"
    private const val OPENERS = "「『（(【[〈《〔｛{“‘\""

    private val PAIRS: Map<Char, Char> = mapOf(
        '「' to '」', '『' to '』', '（' to '）', '(' to ')', '【' to '】',
        '[' to ']', '〈' to '〉', '《' to '》', '〔' to '〕', '［' to '］',
        '｛' to '｝', '{' to '}', '“' to '”', '‘' to '’', '"' to '"',
    )

    private const val QUOTE_CONTINUATION =
        "とってはがをにでものへもやからまでよりなど、，,;；:：…‥"

    private val ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "sr", "sra", "jr", "st", "rev",
        "gen", "capt", "lt", "col", "vs", "etc", "vol", "fig", "e.g",
        "i.e", "a.m", "p.m", "u.s", "u.k", "ph.d", "inc", "ltd",
        "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept",
        "oct", "nov", "dec",
    )

    /** Chinese speech-attribution markers that keep a closed quote with its
     *  following reporting clause. */
    private val CJK_ATTRIBUTIONS = listOf(
        "说", "說", "问", "問", "道", "答", "告诉", "告訴", "回答", "喊", "叫",
        "表示", "强调", "強調", "解释", "解釋", "写", "寫", "言", "聞", "聞い",
    )

    /** End offsets (exclusive, trailing closers included) of sentences that
     *  ended at terminal punctuation. A trailing unterminated piece is not
     *  returned here; [ranges] adds it. */
    fun ends(
        text: String,
        start: Int = 0,
        end: Int = text.length,
        breakOnNewline: Boolean = false,
        ellipsisAsBoundary: Boolean = false,
    ): List<Int> {
        val out = ArrayList<Int>()
        val s = start.coerceIn(0, text.length)
        val limit = end.coerceIn(s, text.length)
        if (s >= limit) return out
        val stack = ArrayList<Char>(4)
        var segmentStart = s
        var i = s
        fun addEnd(at: Int) {
            if (at > s && (out.isEmpty() || out.last() != at)) out.add(at)
        }
        while (i < limit) {
            val c = text[i]
            if (breakOnNewline && (c == '\n' || c == '\r')) {
                if (hasNonWhitespace(text, segmentStart, i)) addEnd(i)
                if (c == '\r' && i + 1 < limit && text[i + 1] == '\n') i++
                i++
                segmentStart = i
                stack.clear()
                continue
            }
            if (stack.isNotEmpty() && c == stack.last()) {
                stack.removeAt(stack.lastIndex)
                i++
                if (stack.isEmpty() && containsTerminal(text, segmentStart, i, limit, ellipsisAsBoundary)) {
                    val next = nextNonSpace(text, i, limit)
                    val splitHere = next == null ||
                        text[next] in OPENERS ||
                        !continuesAfterEmbeddedQuote(text, next, segmentStart, i, limit)
                    if (splitHere) {
                        addEnd(i)
                        segmentStart = i
                    }
                }
                continue
            }
            val closer = PAIRS[c]
            if (closer != null && hasCloserAhead(text, i, closer, limit)) {
                stack.add(closer)
                i++
                continue
            }
            if (!isTerminalAt(text, i, limit, ellipsisAsBoundary)) {
                i++
                continue
            }
            if (stack.isNotEmpty()) {
                i++
                continue
            }
            var e = i + 1
            while (e < limit && (text[e] in TERMINALS || text[e] == '.' || text[e] == '‥' ||
                    (ellipsisAsBoundary && text[e] == '…'))) e++
            while (e < limit && text[e] in CLOSERS) e++
            addEnd(e)
            segmentStart = e
            i = e
        }
        return out
    }

    /** Trimmed sentence ranges over [text], including a trailing unterminated
     *  piece when it has non-whitespace content. */
    fun ranges(
        text: String,
        start: Int = 0,
        end: Int = text.length,
        breakOnNewline: Boolean = false,
        ellipsisAsBoundary: Boolean = false,
    ): List<IntRange> {
        if (text.isBlank()) return emptyList()
        val s = start.coerceIn(0, text.length)
        val limit = end.coerceIn(s, text.length)
        if (s >= limit) return emptyList()
        val boundaries = ends(text, s, limit, breakOnNewline, ellipsisAsBoundary)
        val out = ArrayList<IntRange>()
        var cursor = s
        fun emit(from: Int, to: Int) {
            var a = from.coerceIn(0, text.length)
            var b = to.coerceIn(a, text.length)
            while (a < b && text[a].isWhitespace()) a++
            while (b > a && text[b - 1].isWhitespace()) b--
            if (b > a) out.add(a until b)
        }
        for (b in boundaries) {
            if (b <= cursor) continue
            emit(cursor, b)
            cursor = b
        }
        emit(cursor, limit)
        return out
    }

    private fun isTerminalAt(
        text: String,
        index: Int,
        limit: Int,
        ellipsisAsBoundary: Boolean,
    ): Boolean {
        val c = text[index]
        if (c in TERMINALS) return true
        if (ellipsisAsBoundary && c == '…') return true
        if (c == '.') return isLatinPeriodBoundary(text, index, limit)
        return false
    }

    private fun isLatinPeriodBoundary(text: String, index: Int, limit: Int): Boolean {
        val nextIndex = index + 1
        if (nextIndex >= limit) return true
        val next = text[nextIndex]
        // Only the final dot of a run may end a sentence, and only on spacing.
        if (next == '.') return false
        val prev = if (index > 0) text[index - 1] else ' '
        if (prev.isDigit() && next.isDigit()) return false
        if (prev == '.') {
            return next.isWhitespace() || next in CLOSERS || next in TERMINALS
        }
        if (prev.isLetterOrDigit()) {
            if (next.isLetterOrDigit()) return false
        }
        // A period only ends a sentence followed by spacing, a closer, a
        // terminal or the end of the range — never a domain/version dot.
        if (!(next.isWhitespace() || next in CLOSERS || next in TERMINALS)) return false
        // Abbreviations and single-letter initials stay whole.
        var wordStart = index - 1
        while (wordStart >= 0 && (text[wordStart].isLetter() || text[wordStart] == '.')) wordStart--
        val rawWord = text.substring(wordStart + 1, index)
        if (rawWord.length == 1 && rawWord[0].isUpperCase()) return false
        val word = rawWord.lowercase(Locale.ROOT)
        if (word.isNotEmpty() && word in ABBREVIATIONS) return false
        return true
    }

    private fun continuesAfterEmbeddedQuote(
        text: String,
        nextIndex: Int,
        segmentStart: Int,
        closeEnd: Int,
        limit: Int,
    ): Boolean {
        val c = text[nextIndex]
        if (c in TERMINALS || c == '.' || c in CLOSERS) return true
        if (c in QUOTE_CONTINUATION) return true
        if (c in 'a'..'z') return true
        // Chinese: 「真的吗？」他问。 keeps the attribution with the quote.
        val quoteStart = findQuoteStart(text, segmentStart, closeEnd, limit)
        if (quoteStart >= 0) {
            val quoteOpener = text[quoteStart]
            if (quoteOpener == '“' || quoteOpener == '‘' || quoteOpener == '「' || quoteOpener == '『') {
                var clauseEnd = nextIndex
                while (clauseEnd < limit && text[clauseEnd] != '\n' && text[clauseEnd] != '\r' &&
                    text[clauseEnd] !in TERMINALS
                ) clauseEnd++
                val after = text.substring(nextIndex, clauseEnd)
                if (CJK_ATTRIBUTIONS.any { after.contains(it) }) return true
            }
        }
        return false
    }

    private fun findQuoteStart(text: String, from: Int, before: Int, limit: Int): Int {
        var i = before - 2
        while (i >= from && i >= 0) {
            val closer = text[i]
            val opener = when (closer) {
                '」' -> '「'
                '』' -> '『'
                '）' -> '（'
                ')' -> '('
                '】' -> '【'
                ']' -> '['
                '〉' -> '〈'
                '》' -> '《'
                '〕' -> '〔'
                '］' -> '［'
                '｝' -> '｛'
                '}' -> '{'
                '”' -> '“'
                '’' -> '‘'
                '"' -> '"'
                else -> null
            }
            if (opener != null) return i
            i--
        }
        return -1
    }

    private fun containsTerminal(
        text: String,
        from: Int,
        to: Int,
        limit: Int,
        ellipsisAsBoundary: Boolean,
    ): Boolean {
        var i = from.coerceAtLeast(0)
        val end = to.coerceAtMost(limit)
        while (i < end) {
            val c = text[i]
            if (c in TERMINALS) return true
            if (ellipsisAsBoundary && c == '…') return true
            if (c == '.' && isLatinPeriodBoundary(text, i, limit)) return true
            i++
        }
        return false
    }

    private fun hasNonWhitespace(text: String, from: Int, to: Int): Boolean {
        var i = from.coerceAtLeast(0)
        val end = to.coerceAtMost(text.length)
        while (i < end) {
            if (!text[i].isWhitespace()) return true
            i++
        }
        return false
    }

    private fun nextNonSpace(text: String, from: Int, limit: Int): Int? {
        var i = from
        while (i < limit && text[i].isWhitespace()) i++
        return if (i < limit) i else null
    }

    private fun hasCloserAhead(text: String, from: Int, closer: Char, limit: Int): Boolean {
        var i = from + 1
        while (i < limit) {
            if (text[i] == closer) return true
            i++
        }
        return false
    }
}
