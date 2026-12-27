package com.huabi.lens.ui

import kotlin.math.ceil
import kotlin.math.max

/**
 * Pure geometry for inline furigana ([FuriganaSpan]): how a reading is sized,
 * where its baseline sits above the base glyphs, and how much extra ascent a
 * line must reserve so the reading (and its optional pitch contour) is never
 * clipped at the top of a line, a panel or a scroll edge.
 *
 * No Android imports: every number is pinned by JVM unit tests, and the span
 * derives both its line metrics and its drawing position from these helpers
 * so the reservation and the paint can never disagree.
 */
object FuriganaLayout {

    /** Ruby text size as a fraction of the base text size. 0.56 keeps the
     *  reading comfortably legible (plain 0.5 is tiny on dense kanji) while
     *  still reading unmistakably as annotation, not body text. */
    const val SCALE = 0.56f

    /** Gap between the base glyphs' ascent and the reading's descent, as a
     *  fraction of the ruby text size. */
    const val GAP_RATIO = 0.14f

    /** Pitch contour overline offset above the reading's ascent, as a
     *  fraction of the ruby text size. Shared with [drawPitchContour]. */
    const val PITCH_OVERLINE_RATIO = 0.10f

    /** Pitch contour stroke width as a fraction of the ruby text size. */
    const val PITCH_STROKE_RATIO = 0.06f

    /** Minimum contour stroke width in px, so thin ruby sizes stay visible. */
    const val PITCH_MIN_STROKE_PX = 1.5f

    /** Extra ink safety above the contour overline, fraction of ruby size. */
    const val PITCH_SAFETY_RATIO = 0.04f

    /** Small ink safety above every reading's ascent, fraction of ruby size,
     *  so antialiased glyph tops are never shaved by a clip edge. */
    const val INK_SAFETY_RATIO = 0.04f

    /** Height of the contour's drop tick, fraction of the ruby text size.
     * Shared with [drawPitchContour]. */
    const val PITCH_DROP_RATIO = 0.18f

    /** Ruby font size for a base text size. */
    fun rubyTextSize(baseTextSizePx: Float): Float =
        (baseTextSizePx * SCALE).coerceAtLeast(1f)

    /** Vertical gap between the reading's descent and the base ascent. */
    fun gapPx(rubyTextSizePx: Float): Float = rubyTextSizePx * GAP_RATIO

    /** Contour stroke width for a ruby text size. */
    fun pitchStrokePx(rubyTextSizePx: Float): Float =
        max(rubyTextSizePx * PITCH_STROKE_RATIO, PITCH_MIN_STROKE_PX)

    /** Room the contour needs above the reading's ascent: the overline
     *  offset, half the stroke width, and a small ink safety margin. */
    fun pitchHeadroomPx(rubyTextSizePx: Float): Float =
        rubyTextSizePx * (PITCH_OVERLINE_RATIO + PITCH_SAFETY_RATIO) +
            pitchStrokePx(rubyTextSizePx) / 2f

    /**
     * Extra ascent above the base paint's own ascent that a line must
     * reserve for a reading with the given font metrics. [rubyAscentPx] and
     * [rubyDescentPx] are positive distances from the reading's baseline
     * (pass `-fontMetrics.ascent` and `fontMetrics.descent`).
     *
     * The reading baseline sits `gap + rubyDescent` above the base ascent,
     * so the reading's top is `gap + rubyDescent + rubyAscent` above it;
     * with a pitch contour, its overline and half stroke sit higher still.
     * Every reading also gets a small ink safety margin above its ascent so
     * antialiased glyph tops are not shaved at a clip edge.
     */
    fun ascentAllowancePx(
        rubyAscentPx: Float,
        rubyDescentPx: Float,
        rubyTextSizePx: Float,
        withPitch: Boolean,
    ): Float {
        val base = gapPx(rubyTextSizePx) +
            max(0f, rubyAscentPx) +
            max(0f, rubyDescentPx) +
            rubyTextSizePx.coerceAtLeast(0f) * INK_SAFETY_RATIO
        return if (withPitch) base + pitchHeadroomPx(rubyTextSizePx) else base
    }

    /** Integer ascent allowance, rounded up so no subpixel is shaved. */
    fun ascentAllowanceInt(
        rubyAscentPx: Float,
        rubyDescentPx: Float,
        rubyTextSizePx: Float,
        withPitch: Boolean,
    ): Int = ceil(ascentAllowancePx(rubyAscentPx, rubyDescentPx, rubyTextSizePx, withPitch))
        .toInt().coerceAtLeast(0)

    /**
     * Advance width for a ruby span: wide enough for the base glyphs AND the
     * reading, rounded up so adjacent spans and tokens never overlap by the
     * truncation of a fractional pixel. Base and reading are both centered
     * within this width.
     */
    fun advanceWidthPx(baseWidthPx: Float, readingWidthPx: Float): Int =
        ceil(max(baseWidthPx, readingWidthPx)).toInt().coerceAtLeast(0)

    /** Baseline of the reading in the same coordinates as the base baseline
     *  [baseBaselineY]. [baseAscentPx] is negative, as Android's font
     *  metrics report it; [rubyDescentPx] is positive. */
    fun readingBaselineY(
        baseBaselineY: Float,
        baseAscentPx: Float,
        rubyDescentPx: Float,
        rubyTextSizePx: Float,
    ): Float = baseBaselineY + baseAscentPx -
        gapPx(rubyTextSizePx) - max(0f, rubyDescentPx)

    /** Left coordinate that centers a [childWidthPx] run (base or reading)
     *  inside a span starting at [spanStartX] with [spanWidthPx]. */
    fun centeredX(spanStartX: Float, spanWidthPx: Float, childWidthPx: Float): Float =
        spanStartX + (spanWidthPx - childWidthPx) / 2f
}
