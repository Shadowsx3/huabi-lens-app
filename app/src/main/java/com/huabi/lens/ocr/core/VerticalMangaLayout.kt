package com.huabi.lens.ocr.core

import android.graphics.Rect
import com.huabi.lens.language.TextOrientation

/**
 * Pure layout helpers for vertical Japanese manga text (tategaki).
 *
 * The generic FlowGraph grouper was tuned mostly on horizontal UI/game text
 * and abstains from several vertical-specific guards. Manga speech bubbles
 * need a tighter contract:
 *
 *  - columns read RIGHT-TO-LEFT, characters TOP-TO-BOTTOM;
 *  - adjacent columns of one bubble may merge when they are close, overlap
 *    vertically (or share a top edge) and are the same glyph scale, but two
 *    unrelated bubbles separated by a gutter or a panel boundary stay apart;
 *  - small furigana columns beside a kanji column are readings, not words:
 *    they are demoted before grouping so they never become bogus groups or
 *    merge into their base column;
 *  - low-confidence / non-source / implausibly long vertical reads are
 *    rejected so hallucinated garbage lines don't become tappable text.
 *
 * Everything here is geometry + [RecognizedRegion] only, so the rules are
 * JVM-testable without native engines.
 */
object VerticalMangaLayout {

    /** Minimum recognizer confidence for a vertical region (when reported).
     *  Meiki's garbage reads cluster at 0.32-0.45; confident vertical manga
     *  reads sit well above this. -1 (unknown confidence) always passes. */
    const val MIN_VERTICAL_CONFIDENCE = 0.45f

    /** Lower hard floor for long (3+ glyph) vertical columns. Engines differ in
     *  confidence calibration: ML Kit/Meiki can report 0.3-0.44 on a dense
     *  multi-column bubble while still reading every glyph correctly, so low
     *  confidence alone drops only short fragments unless it is near zero. */
    const val MIN_VERTICAL_CONFIDENCE_LONG = 0.25f

    /** Characters below which low confidence rejects a vertical region outright. */
    const val LOW_CONFIDENCE_SHORT_CHARS = 2

    /** Fraction of non-space characters that must belong to the source script. */
    const val MIN_SOURCE_CHAR_RATIO = 0.34f

    /** Maximum horizontal gap between adjacent columns of one bubble, as a
     *  factor of the wider column. Manga column leading is usually 0.2-0.8
     *  widths; a gutter between balloons/panels is larger. */
    const val MAX_COLUMN_GAP_FACTOR = 1.45f

    /** Minimum vertical overlap (fraction of the shorter column) for two
     *  columns to be considered part of the same bubble even when their top
     *  edges differ. */
    const val MIN_COLUMN_OVERLAP_FRACTION = 0.28f

    /** Maximum width ratio between columns grouped into one bubble. */
    const val MAX_COLUMN_WIDTH_RATIO = 1.65f

    /** Vertical gap allowed between two fragments of the same column (as a
     *  factor of the wider fragment) before they are merged into one column. */
    const val SAME_COLUMN_GAP_FACTOR = 0.75f

    /** Maximum plausible characters per pixel of column height relative to
     *  column width; catches recognizer runaway loops on tiny boxes. */
    const val MAX_CHARS_PER_WIDTH_SLACK = 2.4f
    const val MAX_CHARS_WIDTH_ADD = 4f

    /** Furigana geometry: base/candidate width, base/candidate char pitch, and
     *  the maximum candidate height relative to its base column. */
    const val MIN_FURIGANA_WIDTH_RATIO = 1.5f
    const val MIN_FURIGANA_PITCH_RATIO = 1.4f
    const val MAX_FURIGANA_HEIGHT_RATIO = 1.0f
    const val MAX_FURIGANA_GAP_EM = 1.0f

    private val JAPANESE_PUNCTUATION = setOf(
        '。', '、', '，', '．', '！', '？', '…', '‥', '・', '「', '」', '『', '』',
        '（', '）', '(', ')', '！', '？', '!', '?', '.', ',', '-', 'ー', '〜', '～',
        // Chinese/Traditional punctuation that can make up a short vertical
        // column on its own (ellipsis, dash, brackets, quotes, colon/semicolon).
        '：', '；', '《', '》', '〈', '〉', '【', '】', '〔', '〕', '“', '”', '‘', '’',
        '—', '―', '－', '⋯',
    )

    /**
     * Reject vertical OCR lines that are below the confidence floor, contain
     * no source-script characters, are mostly non-source characters, or claim
     * implausibly many characters for their box. Horizontal regions are
     * returned untouched so existing horizontal behavior is unchanged.
     */
    fun filterVerticalRegions(
        regions: List<RecognizedRegion>,
        sourceLang: String,
    ): List<RecognizedRegion> = regions.filter { r ->
        r.orientation != TextOrientation.VERTICAL || !isGarbageVertical(r, sourceLang)
    }

    fun isGarbageVertical(region: RecognizedRegion, sourceLang: String): Boolean {
        if (region.orientation != TextOrientation.VERTICAL) return false
        if (region.origin != RegionOrigin.LINE) return false
        val text = region.text.trim()
        if (text.isEmpty()) return true
        val nonSpace = text.filter { !it.isWhitespace() }
        if (nonSpace.isEmpty()) return true
        if (region.confidence >= 0f && region.confidence < MIN_VERTICAL_CONFIDENCE) {
            val short = nonSpace.length <= LOW_CONFIDENCE_SHORT_CHARS
            if (short || region.confidence < MIN_VERTICAL_CONFIDENCE_LONG) return true
        }
        val sourceCount = nonSpace.count { LayoutAnalyzer.isSourceLangChar(it, sourceLang) }
        val punctuationOnly = nonSpace.length <= 2 && nonSpace.all { it in JAPANESE_PUNCTUATION }
        if (sourceCount == 0 && !punctuationOnly) return true
        if (!punctuationOnly && nonSpace.length >= 2 && sourceCount.toFloat() / nonSpace.length < MIN_SOURCE_CHAR_RATIO) {
            return true
        }
        val box = region.box.bounds
        if (box.width() > 0 && box.height() > 0) {
            val maxPlausible =
                box.height().toFloat() / box.width().toFloat() * MAX_CHARS_PER_WIDTH_SLACK +
                    MAX_CHARS_WIDTH_ADD
            if (nonSpace.length > maxPlausible) return true
        }
        return false
    }

    /**
     * Reading order for vertical columns: right-to-left by column center,
     * top-to-bottom for fragments sharing a column band. Returns indices into
     * [boxes]. [boxes] are expected to be upright column rectangles; boxes
     * whose X ranges overlap by at least half the narrower box are treated as
     * one horizontal band and ordered top-to-bottom inside it.
     */
    fun readingOrderIndices(boxes: List<Rect>): List<Int> {
        if (boxes.isEmpty()) return emptyList()
        // Rightmost first; ties (same column) top-to-bottom.
        val order = boxes.indices.sortedWith(
            compareByDescending<Int> { boxes[it].centerX() }
                .thenBy { boxes[it].top },
        )
        val bands = ArrayList<MutableList<Int>>()
        val bandLo = ArrayList<Int>()
        val bandHi = ArrayList<Int>()
        for (i in order) {
            val b = boxes[i]
            val last = bands.lastOrNull()
            if (last != null) {
                val lo = bandLo.last()
                val hi = bandHi.last()
                val overlap = minOf(hi, b.right) - maxOf(lo, b.left)
                val minExtent = minOf(hi - lo, b.width())
                if (minExtent > 0 && overlap >= 0.5f * minExtent) {
                    last += i
                    bandLo[bandLo.lastIndex] = minOf(lo, b.left)
                    bandHi[bandHi.lastIndex] = maxOf(hi, b.right)
                    continue
                }
            }
            bands += mutableListOf(i)
            bandLo += b.left
            bandHi += b.right
        }
        // Bands were formed right-to-left; inside a band top-to-bottom.
        // Sorting each band by top preserves the right-to-left flow across bands.
        return bands.flatMap { band -> band.sortedBy { boxes[it].top } }
    }

    /**
     * Group vertical columns into bubble/paragraph groups. Furigana columns
     * are demoted first (via [RubyFilter]); remaining columns merge only when
     * adjacent, vertically related and of similar scale. Emits proposed groups
     * in reading order with each group's members ordered right-to-left,
     * top-to-bottom.
     */
    fun groupColumns(
        regions: List<RecognizedRegion>,
        sourceLang: String = "ja",
    ): List<ProposedGroup> {
        val vertical = regions.filter { it.orientation == TextOrientation.VERTICAL }
        if (vertical.isEmpty()) return emptyList()
        val kept = if (vertical.size >= 2) RubyFilter.apply(vertical).kept else vertical
        if (kept.isEmpty()) return emptyList()

        val columns = buildColumns(kept)
        if (columns.isEmpty()) return emptyList()

        val n = columns.size
        val parent = IntArray(n) { it }
        fun find(x: Int): Int {
            var i = x
            while (parent[i] != i) {
                parent[i] = parent[parent[i]]
                i = parent[i]
            }
            return i
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        for (i in 0 until n) {
            for (j in i + 1 until n) {
                if (shouldJoinColumns(columns[i].rect, columns[j].rect)) union(i, j)
            }
        }
        val components = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until n) components.getOrPut(find(i)) { ArrayList() } += i

        data class Emitted(val group: ProposedGroup, val bounds: Rect)
        val emitted = ArrayList<Emitted>()
        for (comp in components.values) {
            // Right-to-left across columns; top-to-bottom inside each column.
            val ordered = comp.sortedWith(
                compareByDescending<Int> { columns[it].rect.centerX() }
                    .thenBy { columns[it].rect.top },
            )
            val members = ArrayList<RecognizedRegion>()
            for (ci in ordered) members += columns[ci].members
            if (members.isEmpty()) continue
            if (!members.any { r -> r.text.any { LayoutAnalyzer.isSourceLangChar(it, sourceLang) } }) {
                continue
            }
            val bounds = Rect(members[0].box.bounds)
            for (m in members.drop(1)) bounds.union(m.box.bounds)
            emitted += Emitted(ProposedGroup(members), bounds)
        }
        // Reading order: vertical columns read right-to-left, and fragments
        // sharing a column band read top-to-bottom. Reuse the same banded
        // order as [readingOrderIndices] so side-by-side columns keep their
        // RTL order even when one top edge is a little lower than the other,
        // and a bubble stacked below another in the same column is emitted
        // before the next column to its left.
        if (emitted.size <= 1) return emitted.map { it.group }
        return readingOrderIndices(emitted.map { it.bounds }).map { emitted[it].group }
    }

    private class Column(
        val members: MutableList<RecognizedRegion>,
        val rect: Rect,
    )

    /** Merge stacked fragments that share the same column band, top-to-bottom. */
    private fun buildColumns(regions: List<RecognizedRegion>): List<Column> {
        val n = regions.size
        val parent = IntArray(n) { it }
        fun find(x: Int): Int {
            var i = x
            while (parent[i] != i) {
                parent[i] = parent[parent[i]]
                i = parent[i]
            }
            return i
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                if (sameColumnFragment(regions[i].box.bounds, regions[j].box.bounds)) {
                    union(i, j)
                }
            }
        }
        val groups = LinkedHashMap<Int, MutableList<RecognizedRegion>>()
        for (i in 0 until n) groups.getOrPut(find(i)) { ArrayList() } += regions[i]
        return groups.values.map { list ->
            val sorted = list.sortedWith(compareBy({ it.box.bounds.top }, { it.box.bounds.left }))
            val rect = Rect(sorted[0].box.bounds)
            for (r in sorted.drop(1)) rect.union(r.box.bounds)
            Column(sorted.toMutableList(), rect)
        }
    }

    private fun sameColumnFragment(a: Rect, b: Rect): Boolean {
        if (a.width() <= 0 || b.width() <= 0 || a.height() <= 0 || b.height() <= 0) return false
        val overlap = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val minW = minOf(a.width(), b.width())
        val maxW = maxOf(a.width(), b.width())
        if (overlap < 0.5f * minW) return false
        if (maxW.toFloat() / minW > 2.0f) return false
        val gap = when {
            a.bottom <= b.top -> b.top - a.bottom
            b.bottom <= a.top -> a.top - b.bottom
            else -> 0
        }
        return gap <= SAME_COLUMN_GAP_FACTOR * maxW
    }

    /**
     * Two column rects belong to the same bubble when:
     *  - horizontally close (gap <= 1.45 x wider column),
     *  - aligned as neighboring columns: significant Y overlap OR close top
     *    edges (short final column of a bubble),
     *  - similar glyph scale (width ratio <= 1.65).
     * Column fragments already carry their own single-column extent.
     */
    fun shouldJoinColumns(a: Rect, b: Rect): Boolean {
        if (a.width() <= 0 || b.width() <= 0 || a.height() <= 0 || b.height() <= 0) return false
        // Ensure `right` is the image-right column and `left` the image-left.
        val right = if (a.centerX() >= b.centerX()) a else b
        val left = if (right === a) b else a
        // They must be distinct columns, not overlapping fragments.
        val xOverlap = minOf(right.right, left.right) - maxOf(right.left, left.left)
        if (xOverlap > 0.5f * minOf(right.width(), left.width())) return false
        val gap = (right.left - left.right).coerceAtLeast(0)
        val maxW = maxOf(right.width(), left.width()).toFloat()
        val minW = minOf(right.width(), left.width()).toFloat()
        if (gap > MAX_COLUMN_GAP_FACTOR * maxW) return false
        if (maxW / minW > MAX_COLUMN_WIDTH_RATIO) return false
        val yOverlap = minOf(right.bottom, left.bottom) - maxOf(right.top, left.top)
        val minH = minOf(right.height(), left.height()).toFloat()
        val overlapOk = yOverlap >= MIN_COLUMN_OVERLAP_FRACTION * minH
        val topDiff = kotlin.math.abs(right.top - left.top)
        val topAligned = topDiff <= 0.85f * maxW
        if (!overlapOk && !topAligned) return false
        return true
    }

    /**
     * True when [candidate] looks like the furigana reading of [base]: a
     * kana-heavy vertical column, narrower than [base] by at least
     * [MIN_FURIGANA_WIDTH_RATIO], with smaller character pitch (or clearly
     * smaller when the char tier is unavailable), sitting to the right of
     * [base] within [MAX_FURIGANA_GAP_EM] base widths and overlapping it.
     */
    fun isFuriganaColumn(candidate: RecognizedRegion, base: RecognizedRegion): Boolean {
        if (candidate === base) return false
        if (candidate.orientation != TextOrientation.VERTICAL ||
            base.orientation != TextOrientation.VERTICAL
        ) return false
        if (!RubyFilter.hasHan(base.text) || !RubyFilter.isRubyText(candidate.text)) return false
        val cb = candidate.box.bounds
        val bb = base.box.bounds
        if (cb.width() <= 0 || bb.width() <= 0 || cb.height() <= 0 || bb.height() <= 0) return false
        if (bb.width().toFloat() / cb.width() < MIN_FURIGANA_WIDTH_RATIO) return false
        if (cb.height() > bb.height() * MAX_FURIGANA_HEIGHT_RATIO) return false
        val gap = cb.left - bb.right
        if (gap < -0.5f * bb.width() || gap > MAX_FURIGANA_GAP_EM * bb.width()) return false
        val overlap = minOf(cb.bottom, bb.bottom) - maxOf(cb.top, bb.top)
        if (overlap < 0.5f * cb.height()) return false
        val candidatePitch = RubyFilter.charPitch(candidate, vertical = true)
        val basePitch = RubyFilter.charPitch(base, vertical = true)
        if (candidatePitch != null && basePitch != null && basePitch > 0f && candidatePitch > 0f) {
            if (basePitch / candidatePitch < MIN_FURIGANA_PITCH_RATIO) return false
        }
        return true
    }
}
