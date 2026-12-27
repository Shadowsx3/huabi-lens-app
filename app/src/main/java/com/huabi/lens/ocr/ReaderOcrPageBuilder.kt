package com.huabi.lens.ocr

import com.huabi.lens.language.NumericCounterLookup
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.ui.reader.ReaderOcrLineBox
import com.huabi.lens.ui.reader.ReaderOcrPage
import com.huabi.lens.ui.reader.ReaderOcrRect
import com.huabi.lens.ui.reader.ReaderOcrWordBox
import com.huabi.lens.ui.reader.ReaderTokenizer
import com.huabi.lens.ui.reader.ReaderWordSpan

/** One character box from OCR, in the OCR bitmap's pixel coordinates. */
data class ReaderOcrCharInput(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val charOffset: Int,
)

/** One recognized OCR line (with optional per-character boxes) before reader word splitting. */
data class ReaderOcrLineInput(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val vertical: Boolean = false,
    val chars: List<ReaderOcrCharInput> = emptyList(),
    /** LayoutAnalyzer OCR group this line came from (-1 for legacy callers). */
    val groupIndex: Int = -1,
)

/**
 * Manga/reader OCR word-box builder. It mirrors the reader's [ReaderOcrPage]
 * shape but improves vertical Japanese text:
 *
 *  - word boxes are the Japanese tokenizer's token spans, mapped onto the
 *    engine's REAL per-character boxes ([ReaderOcrCharInput]) so each word box
 *    hugs its vertical characters top-to-bottom instead of taking a
 *    proportional slice of the whole detected line;
 *  - because boxes are unions of glyph boxes, a small furigana column beside a
 *    base column is not swallowed into the word box;
 *  - punctuation-only, small-kana-only (`っゃゅょ` etc.) and long-vowel-mark
 *    (`ー`) tokens attach to their neighboring word instead of becoming bogus
 *    one-character tappable boxes;
 *  - if the tokenizer returns nothing for vertical CJK text, each
 *    non-whitespace character becomes a fallback token (dependent characters
 *    attach to their neighbor) so a whole sentence/line is never one box.
 */
object ReaderOcrPageBuilder {

    private val OPENING = setOf(
        '「', '『', '（', '(', '【', '〔', '〈', '《', '﹁', '﹃', '“', '‘',
    )
    private val SMALL_KANA = setOf(
        'っ', 'ゃ', 'ゅ', 'ょ', 'ぁ', 'ぃ', 'ぅ', 'ぇ', 'ぉ', 'ゎ', 'ゕ', 'ゖ',
        'ッ', 'ャ', 'ュ', 'ョ', 'ァ', 'ィ', 'ゥ', 'ェ', 'ォ', 'ヮ', 'ヵ', 'ヶ',
    )
    private val PROLONG = setOf('ー', 'ｰ', '〜', '～', '…', '‥', '—', '―', '－', '⋯')
    private val CLOSING_PUNCT = setOf(
        '。', '、', '，', '．', '！', '？', '!', '?', '.', ',', '）', ')', '」', '』',
        '】', '〕', '〉', '》', '”', '’', '・', '：', ':', '；', ';',
    )

    internal data class MergedToken(
        val start: Int,
        val endExclusive: Int,
        val lookupForm: String,
        val reading: String,
        val token: TokenSpan,
    )

    fun buildPage(
        pageIndex: Int,
        imageWidth: Int,
        imageHeight: Int,
        rawLines: List<ReaderOcrLineInput>,
        tokensByLine: List<List<TokenSpan>> = emptyList(),
        engineLabel: String = "",
        /** Resolved book/source language (e.g. "zh-Hant", "ja"). Chinese
         *  OCR pages must not receive Japanese counter readings or merges. */
        sourceLang: String = "",
    ): ReaderOcrPage {
        if (imageWidth <= 0 || imageHeight <= 0 || rawLines.isEmpty()) {
            return ReaderOcrPage(
                pageIndex = pageIndex,
                imageWidth = imageWidth.coerceAtLeast(0),
                imageHeight = imageHeight.coerceAtLeast(0),
                lines = emptyList(),
                engineLabel = engineLabel,
            )
        }
        val width = imageWidth.toFloat()
        val height = imageHeight.toFloat()
        val lines = ArrayList<ReaderOcrLineBox>(rawLines.size)
        rawLines.forEachIndexed { lineIndex, raw ->
            val text = raw.text.trim()
            if (text.isEmpty()) return@forEachIndexed
            val x1 = raw.left.coerceIn(0f, width)
            val x2 = raw.right.coerceIn(0f, width)
            val y1 = raw.top.coerceIn(0f, height)
            val y2 = raw.bottom.coerceIn(0f, height)
            val left = minOf(x1, x2)
            val right = maxOf(x1, x2)
            val top = minOf(y1, y2)
            val bottom = maxOf(y1, y2)
            if (right - left <= 0f || bottom - top <= 0f) return@forEachIndexed
            val lineRect = ReaderOcrRect(left, top, right, bottom)
            val trimLead = raw.text.length - raw.text.trimStart().length
            val chars = raw.chars.mapNotNull { c ->
                val l = minOf(c.left, c.right).coerceIn(0f, width)
                val r = maxOf(c.left, c.right).coerceIn(0f, width)
                val t = minOf(c.top, c.bottom).coerceIn(0f, height)
                val b = maxOf(c.top, c.bottom).coerceIn(0f, height)
                if (r - l <= 0f || b - t <= 0f) null
                else c.copy(left = l, top = t, right = r, bottom = b, charOffset = c.charOffset - trimLead)
            }
            val tokenSpans = tokensByLine.getOrNull(lineIndex).orEmpty()
            val merged = buildTokens(text, tokenSpans, raw.vertical, japaneseCounters = usesJapaneseCounters(sourceLang))
            val words = if (merged.isNotEmpty()) {
                merged.map { token ->
                    val surface = safeSubstring(text, token.start, token.endExclusive).ifEmpty { token.lookupForm }
                    ReaderOcrWordBox(
                        text = surface,
                        lookupForm = token.lookupForm.ifBlank { surface },
                        reading = token.reading,
                        token = token.token,
                        rect = rectForToken(
                            lineRect, chars, text, token.start, token.endExclusive, raw.vertical,
                        ),
                    )
                }
            } else {
                // Horizontal lines keep the legacy whole-line fallback. This
                // branch is only reached for vertical non-CJK or an empty
                // result; vertical CJK always gets per-character fallback tokens.
                val fallback = TokenSpan(surface = text, lookupForm = text, reading = null)
                listOf(
                    ReaderOcrWordBox(
                        text = text,
                        lookupForm = text,
                        reading = "",
                        token = fallback,
                        rect = lineRect,
                    ),
                )
            }
            lines.add(
                ReaderOcrLineBox(
                    text = text,
                    rect = lineRect,
                    vertical = raw.vertical,
                    words = words,
                    groupIndex = raw.groupIndex,
                ),
            )
        }
        return ReaderOcrPage(
            pageIndex = pageIndex,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            lines = lines,
            engineLabel = engineLabel,
        )
    }

    /** Japanese counter readings and number+counter merges apply to Japanese
     *  pages and to callers that do not declare a language (legacy/tests),
     *  but never to Chinese, Korean or other languages. */
    private fun usesJapaneseCounters(sourceLang: String): Boolean {
        val base = sourceLang.trim().lowercase(java.util.Locale.ROOT)
            .substringBefore('-').substringBefore('_')
        return base.isEmpty() || base == "ja"
    }

    private fun buildTokens(
        text: String,
        tokenSpans: List<TokenSpan>,
        vertical: Boolean,
        japaneseCounters: Boolean = true,
    ): List<MergedToken> {
        val spans = ReaderTokenizer.spansFor(text, tokenSpans)
        val tokens = if (!vertical) {
            // Partial tokenizer output must not leave the rest of the line
            // unboxed: fill uncovered non-whitespace runs with per-character
            // fallback spans. Empty tokenizer output keeps the legacy
            // whole-line fallback (handled by the caller).
            val effective = if (spans.isNotEmpty()) fillUncoveredSpans(text, spans) else emptyList()
            effective.map { span ->
                MergedToken(
                    start = span.start,
                    endExclusive = span.endExclusive,
                    lookupForm = span.lookupForm.ifBlank { span.surface },
                    reading = span.reading,
                    token = span.token,
                )
            }
        } else {
            val effective = when {
                spans.isNotEmpty() -> fillUncoveredSpans(text, spans)
                hasVerticalCjk(text) && text.count { !it.isWhitespace() } > 1 ->
                    fillUncoveredSpans(text, emptyList())
                else -> emptyList()
            }
            mergeVerticalSpans(effective, text)
        }
        return mergeNumericTokens(tokens, text, japaneseCounters)
    }

    /**
     * Keeps a number and its counter in one tappable box when the tokenizer
     * split them: `8`+`月` → `8月` (はちがつ), `3`+`日` → `3日` (みっか),
     * `47`+`分` → `47分`, `第`+`2` → `第2` (だいに), `2`+`日間` →
     * `2日間`. Each expression is merged on its own, so a date/time line like
     * `8月3日 午前9時47分` yields the boxes `8月`, `3日`, `午前`, `9時`, `47分`
     * rather than one oversized date box. Tokens are only merged when the
     * expression starts in the first token, ends at a token boundary (a
     * closing punctuation mark attached to the last token is allowed) and the
     * tokens are contiguous, so ordinary kanji words are never split or
     * over-merged. A token that is already a whole numeric expression gets
     * its reading filled (or corrected for digit expressions).
     */
    internal fun mergeNumericTokens(
        tokens: List<MergedToken>,
        text: String,
        japanese: Boolean = true,
    ): List<MergedToken> {
        // NumericCounterLookup is built-in Japanese number/counter reading
        // knowledge. Merging a Chinese OCR line's "8"+"月" here would stamp
        // the Japanese reading はちがつ onto a Chinese word box, so Chinese
        // pages keep the tokenizer's boxes untouched.
        if (tokens.isEmpty() || !japanese) return tokens
        val out = ArrayList<MergedToken>(tokens.size)
        var i = 0
        while (i < tokens.size) {
            val first = tokens[i]
            val firstStart = first.start.coerceIn(0, text.length)
            val firstEnd = first.endExclusive.coerceIn(firstStart, text.length)
            var exprStart = firstStart
            while (exprStart < firstEnd && text[exprStart] in OPENING) exprStart++
            val match = if (exprStart < firstEnd) {
                NumericCounterLookup.matchAt(text, exprStart)
            } else {
                null
            }
            if (match == null) {
                out.add(first)
                i++
                continue
            }
            // Find the token in which the expression ends.
            var j = i
            while (j < tokens.size && tokens[j].endExclusive < match.endExclusive) {
                if (j > i && tokens[j].start > tokens[j - 1].endExclusive) break
                j++
            }
            val last = tokens.getOrNull(j)
            if (last == null || last.endExclusive < match.endExclusive ||
                (j > i && last.start > tokens[j - 1].endExclusive)
            ) {
                out.add(first)
                i++
                continue
            }
            // Any remainder of the ending token must be closing punctuation
            // attached to it, never the start of another word.
            val leftoverStart = maxOf(match.endExclusive, last.start)
            val leftoverOk = leftoverStart >= last.endExclusive ||
                text.substring(leftoverStart, last.endExclusive).all { it in NUMERIC_TRAILING }
            if (!leftoverOk) {
                out.add(first)
                i++
                continue
            }
            if (j == i) {
                val hasDigits = match.surface.any { NumericCounterLookup.isDigitChar(it) }
                val enrich = first.reading.isBlank() || hasDigits
                out.add(
                    if (enrich) {
                        first.copy(
                            lookupForm = match.surface,
                            reading = match.reading,
                            token = TokenSpan(
                                surface = match.surface,
                                lookupForm = match.surface,
                                reading = match.reading,
                            ),
                        )
                    } else {
                        first
                    },
                )
            } else {
                out.add(
                    MergedToken(
                        start = first.start,
                        endExclusive = last.endExclusive,
                        lookupForm = match.surface,
                        reading = match.reading,
                        token = TokenSpan(
                            surface = match.surface,
                            lookupForm = match.surface,
                            reading = match.reading,
                        ),
                    ),
                )
            }
            i = j + 1
        }
        return out
    }

    /** Closing punctuation / marks that may stay attached to a numeric box. */
    private val NUMERIC_TRAILING = setOf(
        '。', '、', '，', '．', '！', '？', '!', '?', '.', ',', '）', ')', '」', '』',
        '】', '〕', '〉', '》', '”', '’', '・', '：', ':', '；', ';', '…', '‥', 'ー', 'ｰ',
    )

    /**
     * Complete [spans] to cover every non-whitespace character of [text]:
     * characters the tokenizer omitted (or only partly returned) get
     * per-character fallback spans at their real offsets. Existing spans keep
     * their instances and order; gaps before, between and after them are
     * filled. Whitespace stays a gap so punctuation/small-kana attachment
     * across a space is not manufactured.
     */
    private fun fillUncoveredSpans(text: String, spans: List<ReaderWordSpan>): List<ReaderWordSpan> {
        val out = ArrayList<ReaderWordSpan>(spans.size + text.length)
        var cursor = 0
        fun fillGap(from: Int, to: Int) {
            var i = from.coerceIn(0, text.length)
            val end = to.coerceIn(i, text.length)
            while (i < end) {
                val cp = text.codePointAt(i)
                val len = Character.charCount(cp)
                if (i + len <= end) {
                    val surface = text.substring(i, i + len)
                    if (!surface.all { it.isWhitespace() }) {
                        out.add(
                            ReaderWordSpan(
                                start = i,
                                endExclusive = i + len,
                                surface = surface,
                                lookupForm = surface,
                                reading = "",
                                token = TokenSpan(surface = surface, lookupForm = surface, reading = null),
                            ),
                        )
                    }
                }
                i += len
            }
        }
        for (span in spans.sortedBy { it.start }) {
            val s = span.start.coerceIn(0, text.length)
            val e = span.endExclusive.coerceIn(s, text.length)
            if (e <= s) continue
            if (s < cursor) continue
            if (s > cursor) fillGap(cursor, s)
            out.add(span)
            cursor = e
        }
        if (cursor < text.length) fillGap(cursor, text.length)
        return out
    }

    internal fun mergeVerticalSpans(
        spans: List<ReaderWordSpan>,
        text: String,
    ): List<MergedToken> {
        if (spans.isEmpty()) return emptyList()
        val out = ArrayList<MergedToken>(spans.size)
        var pendingStart: Int? = null
        var pendingEnd = 0
        var pendingSpan: ReaderWordSpan? = null
        for (span in spans) {
            val surface = span.surface
            if (surface.isEmpty()) continue
            if (isOpeningOnly(surface)) {
                if (pendingStart == null) {
                    pendingStart = span.start
                    pendingEnd = span.endExclusive
                    pendingSpan = span
                } else {
                    pendingEnd = maxOf(pendingEnd, span.endExclusive)
                }
                continue
            }
            val start = pendingStart ?: span.start
            val end = maxOf(span.endExclusive, start + 1)
            val attachPrevious = attachesToPrevious(surface)
            if (attachPrevious && pendingStart == null && out.isNotEmpty() &&
                out.last().endExclusive == span.start
            ) {
                val prev = out.removeAt(out.lastIndex)
                out.add(prev.copy(endExclusive = end))
                continue
            }
            if (attachPrevious && pendingStart == null) {
                // No previous token to attach to: defer to the next token.
                pendingStart = span.start
                pendingEnd = end
                pendingSpan = span
                continue
            }
            out.add(
                MergedToken(
                    start = start,
                    endExclusive = end,
                    lookupForm = span.lookupForm.ifBlank { surface },
                    reading = span.reading,
                    token = span.token,
                ),
            )
            pendingStart = null
            pendingEnd = 0
            pendingSpan = null
        }
        if (pendingStart != null) {
            val s = pendingStart
            val e = maxOf(pendingEnd, s + 1)
            if (out.isNotEmpty() && out.last().endExclusive == s) {
                val prev = out.removeAt(out.lastIndex)
                out.add(prev.copy(endExclusive = e))
            } else {
                val surface = safeSubstring(text, s, e).ifEmpty {
                    pendingSpan?.surface.orEmpty()
                }
                val p = pendingSpan
                out.add(
                    MergedToken(
                        start = s,
                        endExclusive = e,
                        lookupForm = p?.lookupForm?.ifBlank { surface } ?: surface,
                        reading = p?.reading.orEmpty(),
                        token = p?.token ?: TokenSpan(surface = surface, lookupForm = surface),
                    ),
                )
            }
        }
        return out
    }

    private fun isOpeningOnly(s: String): Boolean = s.all { it in OPENING }

    private fun attachesToPrevious(s: String): Boolean =
        s.all { it in SMALL_KANA || it in PROLONG || it in CLOSING_PUNCT }

    private fun hasVerticalCjk(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (cp in 0x3040..0x30FF || cp in 0x4E00..0x9FFF ||
                cp in 0x3400..0x4DBF || cp in 0xAC00..0xD7AF ||
                cp in 0xF900..0xFAFF || cp in 0x20000..0x2FA1F
            ) {
                return true
            }
        }
        return false
    }

    private fun safeSubstring(text: String, start: Int, endExclusive: Int): String {
        val s = start.coerceIn(0, text.length)
        val e = endExclusive.coerceIn(s, text.length)
        return text.substring(s, e)
    }

    private fun proportionalRect(
        lineRect: ReaderOcrRect,
        textLength: Int,
        start: Int,
        endExclusive: Int,
        vertical: Boolean,
    ): ReaderOcrRect {
        if (textLength <= 0) return lineRect
        val startFraction = start.coerceIn(0, textLength).toFloat() / textLength.toFloat()
        val endFraction = endExclusive.coerceIn(0, textLength).toFloat() / textLength.toFloat()
        return if (vertical) {
            val y1 = lineRect.top + lineRect.height * startFraction
            val y2 = lineRect.top + lineRect.height * endFraction
            ReaderOcrRect(lineRect.left, minOf(y1, y2), lineRect.right, maxOf(y1, y2))
        } else {
            val x1 = lineRect.left + lineRect.width * startFraction
            val x2 = lineRect.left + lineRect.width * endFraction
            ReaderOcrRect(minOf(x1, x2), lineRect.top, maxOf(x1, x2), lineRect.bottom)
        }
    }

    private fun rectForToken(
        lineRect: ReaderOcrRect,
        chars: List<ReaderOcrCharInput>,
        text: String,
        start: Int,
        endExclusive: Int,
        vertical: Boolean,
    ): ReaderOcrRect {
        val textLength = text.length
        var prop = proportionalRect(lineRect, textLength, start, endExclusive, vertical)
        // When a character tier exists, keep proportional fallback boxes on
        // the glyph column/row rather than the full detector line box: a
        // vertical line box may include the right-hand furigana band.
        if (chars.isNotEmpty()) {
            val baseLeft = maxOf(lineRect.left, chars.minOf { it.left })
            val baseRight = minOf(lineRect.right, chars.maxOf { it.right })
            val baseTop = maxOf(lineRect.top, chars.minOf { it.top })
            val baseBottom = minOf(lineRect.bottom, chars.maxOf { it.bottom })
            if (vertical && baseRight - baseLeft > 0f) {
                prop = ReaderOcrRect(baseLeft, prop.top, baseRight, prop.bottom)
            } else if (!vertical && baseBottom - baseTop > 0f) {
                prop = ReaderOcrRect(prop.left, baseTop, prop.right, baseBottom)
            }
        }
        if (chars.isNotEmpty()) {
            val hits = chars.filter { c ->
                val cEnd = c.charOffset + maxOf(1, c.text.length)
                c.charOffset < endExclusive && cEnd > start
            }
            if (hits.isNotEmpty()) {
                val l = hits.minOf { it.left }
                val t = hits.minOf { it.top }
                val r = hits.maxOf { it.right }
                val b = hits.maxOf { it.bottom }
                if (r - l > 0f && b - t > 0f) {
                    val tokenText = safeSubstring(text, start, endExclusive)
                    val expected = tokenText.count { !it.isWhitespace() }.coerceAtLeast(1)
                    val covered = hits.map { it.charOffset }.distinct().size
                    if (covered >= expected) return ReaderOcrRect(l, t, r, b)
                    // Partial character tier (some glyph boxes missing): the
                    // reading axis still needs the full token extent, while
                    // the cross axis stays tight to the real glyph boxes so
                    // the box never swallows furigana beside a column.
                    return if (vertical) {
                        ReaderOcrRect(l, minOf(t, prop.top), r, maxOf(b, prop.bottom))
                    } else {
                        ReaderOcrRect(minOf(l, prop.left), t, maxOf(r, prop.right), b)
                    }
                }
            }
        }
        return prop
    }
}
