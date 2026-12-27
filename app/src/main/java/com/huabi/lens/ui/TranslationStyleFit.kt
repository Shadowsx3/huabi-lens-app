package com.huabi.lens.ui

/**
 * Pure fitting decisions for the in-place [TranslationOverlayStyleMode.EMBEDDED]
 * renderer. Split out from the views so the sizing rules (largest readable
 * size that stays inside the box, no mid-word breaks, uniform shrink fallback,
 * preserved line breaks) are unit-testable without Android text metrics.
 *
 * The views supply a measurement callback at a candidate text size; this
 * object only decides which size wins and whether a uniform scale fallback is
 * needed. That keeps the binary search and the overflow math identical for
 * horizontal and vertical text and cheap to verify.
 */
internal object TranslationStyleFit {

    /** Sub-pixel overshoot tolerated when comparing a measured extent to the
     *  box (font metrics and line widths round to fractional pixels). */
    const val FIT_SLACK_PX = 0.5f

    /**
     * Measured footprint of [text] at one candidate size:
     * [widthPx] is the widest line (trailing whitespace excluded, so a
     * centered line is not pushed by spaces it does not paint),
     * [heightPx] the full laid-out block height, [lineCount] the number of
     * laid-out lines.
     */
    data class Extent(val widthPx: Float, val heightPx: Float, val lineCount: Int)

    /**
     * Result of [plan]: [textPx] is the chosen layout size, [scale] a uniform
     * shrink applied at draw time (1.0 for the normal fitting case), and
     * [fitsAtChosenSize] is false only when even the floor size overflowed the
     * box and the fallback scale is doing the work.
     */
    data class Plan(
        val textPx: Int,
        val scale: Float,
        val measured: Extent,
        val fitsAtChosenSize: Boolean,
    )

    /**
     * Normalize a translation for display without touching its layout:
     * CRLF / lone CR become LF, and trailing blank lines (which only add an
     * invisible empty line at the bottom of the patch) are dropped. Spaces,
     * tabs and internal line breaks are preserved exactly, so a translation
     * that carries the source's line structure keeps it.
     */
    fun displayText(raw: String): String {
        if (raw.isEmpty()) return raw
        var s = raw
        if (s.indexOf('\r') >= 0) s = s.replace("\r\n", "\n").replace('\r', '\n')
        var end = s.length
        while (end > 0 && s[end - 1] == '\n') end--
        return if (end == s.length) s else s.substring(0, end)
    }

    /**
     * Pick the largest text size in `[minPx, maxPx]` whose [Extent] fits in
     * `[maxWidthPx, maxHeightPx]`, preferring the top of the range. When no
     * size fits (the box is smaller than the floor text), lay out at [minPx]
     * and return the uniform [Plan.scale] that brings the measured extent back
     * inside the box, so glyph runs are never clipped or spilled outside the
     * overlay footprint.
     *
     * [minPx] is coerced to at least 1 and [maxPx] to at least [minPx].
     * [measure] returns null when a size cannot be measured (the plan then
     * treats it as not fitting). Assumes fit is monotone in text size, which
     * holds for StaticLayout wrapping: smaller text never needs more lines
     * or more width for the same string.
     */
    fun plan(
        minPx: Int,
        maxPx: Int,
        maxWidthPx: Int,
        maxHeightPx: Int,
        measure: (Int) -> Extent?,
    ): Plan {
        val lo = minPx.coerceAtLeast(1)
        val hi = maxPx.coerceAtLeast(lo)
        val maxW = maxWidthPx.coerceAtLeast(1).toFloat()
        val maxH = maxHeightPx.coerceAtLeast(1).toFloat()

        fun fits(e: Extent?): Boolean =
            e != null && e.widthPx <= maxW + FIT_SLACK_PX && e.heightPx <= maxH + FIT_SLACK_PX

        val memo = HashMap<Int, Extent?>(8)
        fun measureOnce(px: Int): Extent? {
            if (memo.containsKey(px)) return memo[px]
            val e = measure(px)
            memo[px] = e
            return e
        }

        val top = measureOnce(hi)
        if (fits(top)) return Plan(hi, 1f, top!!, true)

        var bestPx = -1
        var best: Extent? = null
        var low = lo
        var high = hi - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val e = measureOnce(mid)
            if (fits(e)) {
                bestPx = mid
                best = e
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        if (bestPx > 0 && best != null) return Plan(bestPx, 1f, best, true)

        // Overflow fallback: keep the floor size for layout and shrink the
        // drawn block uniformly until both axes fit inside the box.
        val floorExtent = measureOnce(lo) ?: Extent(0f, 0f, 0)
        val sx = if (floorExtent.widthPx > maxW) maxW / floorExtent.widthPx else 1f
        val sy = if (floorExtent.heightPx > maxH) maxH / floorExtent.heightPx else 1f
        var scale = minOf(sx, sy, 1f)
        if (!scale.isFinite() || scale <= 0f) scale = 1f
        return Plan(lo, scale, floorExtent, false)
    }

    /**
     * Upright vertical packing that never drops trailing glyphs: starts from
     * [VerticalTextLayout.compute] at `[minPx, maxPx]` and, only when even the
     * floor overflows the column width (compute caps `cols` and would silently
     * drop the tail), retries with a halved floor until every grapheme is
     * covered or the floor reaches half a pixel. The common case is a single
     * call with unchanged behaviour.
     */
    fun fitVertical(
        graphemeCount: Int,
        width: Float,
        height: Float,
        pad: Float,
        minPx: Float,
        maxPx: Float,
    ): VerticalTextLayout.Layout {
        val g = graphemeCount.coerceAtLeast(1)
        val floor = minPx.coerceAtLeast(0.5f)
        val ceiling = maxPx.coerceAtLeast(floor)
        var layout = VerticalTextLayout.compute(g, width, height, pad, floor, ceiling)
        if (covers(layout, g)) return layout
        var min = floor
        repeat(8) {
            min *= 0.5f
            if (min < 0.5f) return layout
            val next = VerticalTextLayout.compute(g, width, height, pad, min, ceiling)
            if (next.rows * next.cols > layout.rows * layout.cols) {
                layout = next
            }
            if (covers(layout, g)) return layout
        }
        return layout
    }

    /** True when [layout] has room to draw all [graphemes] cells. */
    fun covers(layout: VerticalTextLayout.Layout, graphemes: Int): Boolean =
        layout.rows > 0 && layout.cols > 0 && layout.rows * layout.cols >= graphemes
}
