package com.huabi.lens.capture

/**
 * Pure model for Auto mode's interactive touch region.
 *
 * The region is configured as display fractions. Touches INSIDE it belong to
 * the app's analysis overlay (tap-to-lookup boxes, cards, log controls);
 * touches OUTSIDE pass through to the underlying game/emulator window.
 * No Android types here so the rules stay JVM unit-testable.
 */
data class TouchRegion(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun clamped(): TouchRegion {
        var l = left.coerceIn(0f, 1f)
        var t = top.coerceIn(0f, 1f)
        var r = right.coerceIn(0f, 1f)
        var b = bottom.coerceIn(0f, 1f)
        if (r < l) { val x = l; l = r; r = x }
        if (b < t) { val y = t; t = b; b = y }
        if (r - l < MIN_SPAN) {
            r = (l + MIN_SPAN).coerceAtMost(1f)
            l = (r - MIN_SPAN).coerceAtLeast(0f)
        }
        if (b - t < MIN_SPAN) {
            b = (t + MIN_SPAN).coerceAtMost(1f)
            t = (b - MIN_SPAN).coerceAtLeast(0f)
        }
        return TouchRegion(l, t, r, b)
    }

    /** True when the display-space point ([x], [y]) in a [width] x [height]
     *  display lies inside this region. Edges are half-open: right/bottom
     *  belong to the pass-through side. */
    fun contains(x: Float, y: Float, width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val c = clamped()
        return x >= c.left * width && x < c.right * width &&
            y >= c.top * height && y < c.bottom * height
    }

    /**
     * True when a touch at display pixel ([x], [y]) should pass through to
     * the game/emulator rather than being delivered to the app's analysis
     * overlay. Disabled passthrough configuration means never interactive:
     * every touch goes to the game (Auto mode's default display-only boxes).
     */
    fun passesThrough(enabled: Boolean, x: Float, y: Float, width: Int, height: Int): Boolean =
        !enabled || !contains(x, y, width, height)

    /** Pixel rectangle (x, y, w, h) inside a [width] x [height] display,
     *  scaled to at least [minWidthPx] x [minHeightPx] and kept on-screen. */
    fun toPixels(width: Int, height: Int, minWidthPx: Int, minHeightPx: Int): IntArray {
        val c = clamped()
        var w = ((c.right - c.left) * width).toInt()
        var h = ((c.bottom - c.top) * height).toInt()
        var x = (c.left * width).toInt()
        var y = (c.top * height).toInt()
        if (w < minWidthPx) {
            w = minWidthPx.coerceAtMost(width.coerceAtLeast(1))
            x = x.coerceAtMost((width - w).coerceAtLeast(0))
        }
        if (h < minHeightPx) {
            h = minHeightPx.coerceAtMost(height.coerceAtLeast(1))
            y = y.coerceAtMost((height - h).coerceAtLeast(0))
        }
        x = x.coerceIn(0, (width - w).coerceAtLeast(0))
        y = y.coerceIn(0, (height - h).coerceAtLeast(0))
        return intArrayOf(x, y, w, h)
    }

    fun encode(): String = "$left,$top,$right,$bottom"

    companion object {
        const val MIN_SPAN = 0.10f

        /** Top half analysis, bottom half emulator controls (the GBA preset). */
        val TOP_HALF = TouchRegion(0f, 0f, 1f, 0.5f)

        /** Bottom half analysis, top half emulator controls. */
        val BOTTOM_HALF = TouchRegion(0f, 0.5f, 1f, 1f)

        /** Left/right split presets for landscape or side-button layouts. */
        val LEFT_HALF = TouchRegion(0f, 0f, 0.5f, 1f)
        val RIGHT_HALF = TouchRegion(0.5f, 0f, 1f, 1f)

        val DEFAULT = TOP_HALF

        /** Match the Translation Log's own configured rectangle. */
        fun fromLogArea(area: TranslationLogArea): TouchRegion =
            TouchRegion(area.left, area.top, area.right, area.bottom).clamped()

        fun decode(raw: String?): TouchRegion? {
            val parts = raw?.split(',') ?: return null
            if (parts.size != 4) return null
            val v = parts.map { it.trim().toFloatOrNull() ?: return null }
            if (v.any { it.isNaN() }) return null
            return TouchRegion(v[0], v[1], v[2], v[3]).clamped()
        }
    }
}
