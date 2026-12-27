package com.huabi.lens.ui

import android.graphics.Rect
import com.huabi.lens.OcrManager
import com.huabi.lens.language.TextOrientation
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Cuts the sentence around a looked-up word out of its OCR group.
 *
 * OCR groups hold several visual lines. Japanese and Chinese groups join
 * those lines without spaces, so [OcrManager.OcrGroup.text] alone cannot
 * show where one menu row ends and the next begins: a game menu like
 * "はじめから" over "ホームページ ごっこ" read as one run-on sentence.
 *
 * The cutter understands two layouts:
 *  - a wrapped paragraph (left-aligned, close leading): its lines stay one
 *    sentence and only sentence-ending punctuation splits it;
 *  - a menu, table or stack of standalone items: a row of side-by-side OCR
 *    lines, centered rows, or rows separated by a wide vertical gap. Each
 *    visual row is then its own sentence, and punctuation still cuts inside
 *    a row.
 *
 * Closing quotes and brackets stay with the sentence they close, and a
 * Latin period only ends a sentence where it is followed by whitespace,
 * a closing quote/bracket or the end, so decimals and domains stay whole.
 */
internal object OcrSentenceCutter {

    private val END_PUNCTUATION = setOf(
        '.', '!', '?', '\u2026',
        '\u3002', '\uFF01', '\uFF1F', '\uFF0E',
    )
    private val CLOSERS = setOf(
        '」', '』', '）', ')', '】', '〕', '〉', '》', '”', '’', '"', '\'',
    )

    private data class Span(
        val text: String,
        val start: Int,
        val end: Int,
        val bounds: Rect,
        val horizontal: Boolean,
        val row: Int,
        val hit: Boolean,
    )

    /**
     * @param groupText the group's combined OCR text.
     * @param hitLine the OCR line the looked-up word is on.
     * @param wordIdxInLine the word's character offset inside [hitLine]'s text.
     * @param groupLines every OCR line of the same group, in reading order
     *   (including [hitLine]).
     */
    fun cut(
        groupText: String,
        hitLine: OcrManager.OcrLine,
        wordIdxInLine: Int,
        groupLines: List<OcrManager.OcrLine>,
    ): String {
        if (groupText.isEmpty()) return hitLine.text.trim()
        val siblings = groupLines.filter { it.groupIndex == hitLine.groupIndex }.ifEmpty {
            if (groupLines.any { it === hitLine || it == hitLine }) groupLines else groupLines + hitLine
        }
        val spans = locateSpans(groupText, hitLine, siblings)
        val hit = spans.firstOrNull { it.hit } ?: return cutFallback(
            groupText = groupText,
            lineText = hitLine.text,
            wordIdxInLine = wordIdxInLine,
        )
        val wordPos = (hit.start + wordIdxInLine.coerceIn(0, hit.text.length))
            .coerceIn(0, groupText.length)
        val splitRows = shouldSplitByRows(spans)
        val rangeStart: Int
        val rangeEnd: Int
        if (splitRows) {
            val rowSpans = spans.filter { it.row == hit.row }
            rangeStart = rowSpans.minOf { it.start }
            rangeEnd = rowSpans.maxOf { it.end }
        } else {
            rangeStart = 0
            rangeEnd = groupText.length
        }
        return cutAt(groupText, rangeStart, rangeEnd, wordPos)
    }

    private fun locateSpans(
        groupText: String,
        hitLine: OcrManager.OcrLine,
        lines: List<OcrManager.OcrLine>,
    ): List<Span> {
        var hitIndex = lines.indexOfFirst { it === hitLine }
        if (hitIndex < 0) {
            hitIndex = lines.indexOfFirst { it.text == hitLine.text && it.bounds == hitLine.bounds }
        }
        val built = ArrayList<Span>(lines.size)
        var cursor = 0
        for ((index, line) in lines.withIndex()) {
            val text = line.text
            if (text.isEmpty()) continue
            var at = groupText.indexOf(text, cursor)
            if (at < 0) at = groupText.indexOf(text)
            if (at < 0) continue
            built += Span(
                text = text,
                start = at,
                end = at + text.length,
                bounds = line.bounds,
                horizontal = line.orientation != TextOrientation.VERTICAL,
                row = 0,
                hit = index == hitIndex,
            )
            cursor = at + text.length
        }
        return assignRows(built)
    }

    private fun assignRows(spans: List<Span>): List<Span> {
        if (spans.size < 2 || spans.any { !it.horizontal }) {
            return spans.mapIndexed { index, span -> span.copy(row = index) }
        }
        val order = spans.indices.sortedWith(
            compareBy<Int>({ spans[it].bounds.centerY() }, { spans[it].bounds.left }),
        )
        val rows = IntArray(spans.size)
        var rowId = -1
        var rowTop = 0
        var rowBottom = 0
        var rowHeight = 0
        for (index in order) {
            val b = spans[index].bounds
            val h = max(1, b.height())
            val center = (rowTop + rowBottom) / 2
            val overlap = min(b.bottom, rowBottom) - max(b.top, rowTop)
            val sameRow = rowId >= 0 && (
                abs(b.centerY() - center) <= max(rowHeight, h) * 0.55f ||
                    overlap >= min(h, rowHeight) * 0.5f
                )
            if (sameRow) {
                rowTop = min(rowTop, b.top)
                rowBottom = max(rowBottom, b.bottom)
                rowHeight = max(rowHeight, h)
            } else {
                rowId++
                rowTop = b.top
                rowBottom = b.bottom
                rowHeight = h
            }
            rows[index] = rowId
        }
        return spans.mapIndexed { index, span -> span.copy(row = rows[index]) }
    }

    private fun shouldSplitByRows(spans: List<Span>): Boolean {
        if (spans.size < 2 || spans.any { !it.horizontal }) return false
        val rows = spans.groupBy { it.row }.toSortedMap().values.toList()
        if (rows.size < 2) return false
        val multiItemRow = rows.any { it.size > 1 }
        val rects = rows.map { row ->
            val r = Rect(row.first().bounds)
            for (span in row.drop(1)) r.union(span.bounds)
            r
        }
        // A row ending in a particle, comma or opening bracket is mid-sentence:
        // the next line continues it even when leading/width look menu-like
        // ("ページ4の" / "テストです。").
        val continues = rows.dropLast(1).any { row ->
            endsMidSentence(row.joinToString("") { it.text.trim() })
        }
        if (continues) return multiItemRow
        val refH = rects.maxOf { max(1, it.height()) }
        val tol = refH * 0.5f
        val leftSpread = rects.maxOf { it.left } - rects.minOf { it.left }
        val centerSpread = rects.maxOf { it.centerX() } - rects.minOf { it.centerX() }
        val centered = leftSpread > tol && centerSpread <= tol
        val wideGap = rects.zipWithNext().any { (a, b) -> b.top - a.bottom > refH * 0.55f }
        // Wrapped paragraph lines fill the column first and leave a shorter
        // last line. A short stack whose later row is clearly wider is a set
        // of independent labels/menu items instead (e.g. a short heading
        // label over a longer option).
        val shortRows = rows.all { row -> row.sumOf { it.text.trim().length } <= 14 }
        val laterRowWider = rects.zipWithNext().any { (a, b) -> b.width() > a.width() * 1.15f }
        return multiItemRow || centered || wideGap || (shortRows && laterRowWider)
    }

    private fun endsMidSentence(text: String): Boolean {
        val t = text.trimEnd()
        if (t.isEmpty()) return false
        val last = t.last()
        if (last in "、，,：:;；") return true
        if (last in "「『（(【[〈《“") return true
        return last in "のをにはがでとおへやてばしも"
    }

    private fun cutFallback(
        groupText: String,
        lineText: String,
        wordIdxInLine: Int,
    ): String {
        val lineStart = groupText.indexOf(lineText)
        if (lineStart < 0) return groupText.trim()
        val wordPos = (lineStart + wordIdxInLine.coerceIn(0, lineText.length))
            .coerceIn(0, groupText.length)
        return cutAt(groupText, 0, groupText.length, wordPos)
    }

    private fun cutAt(groupText: String, rangeStart: Int, rangeEnd: Int, wordPos: Int): String {
        val starts = max(0, min(rangeStart, groupText.length))
        val ends = max(starts, min(rangeEnd, groupText.length))
        val word = wordPos.coerceIn(starts, ends)
        val boundaries = sentenceEnds(groupText, starts, ends)
        var sentenceStart = starts
        for (b in boundaries) {
            if (b <= word) sentenceStart = b else break
        }
        var sentenceEnd = ends
        for (b in boundaries) {
            if (b > word) {
                sentenceEnd = b
                break
            }
        }
        val out = groupText.substring(sentenceStart, sentenceEnd).trim()
        return out.ifEmpty { groupText.substring(starts, ends).trim() }
    }

    /** End offsets (exclusive, including trailing closing quotes) of sentences. */
    internal fun sentenceEnds(text: String, start: Int = 0, end: Int = text.length): List<Int> {
        val out = ArrayList<Int>()
        var i = start.coerceIn(0, text.length)
        val limit = end.coerceIn(i, text.length)
        while (i < limit) {
            val c = text[i]
            val isEnd = when (c) {
                '。', '！', '？', '!', '?', '\u2026', '\uFF01', '\uFF1F', '\uFF0E' -> true
                '.' -> isLatinPeriodBoundary(text, i)
                else -> false
            }
            if (!isEnd) {
                i++
                continue
            }
            var e = i + 1
            while (e < limit && (text[e] in END_PUNCTUATION || text[e] == '\u2025')) e++
            while (e < limit && text[e] in CLOSERS) e++
            if (out.isEmpty() || out.last() != e) out.add(e)
            i = e
        }
        return out
    }

    private fun isLatinPeriodBoundary(text: String, index: Int): Boolean {
        val next = index + 1
        if (next >= text.length) return true
        val prev = if (index > 0) text[index - 1] else ' '
        val following = text[next]
        if (prev.isDigit() && following.isDigit()) return false
        return following.isWhitespace() || following in CLOSERS
    }
}
