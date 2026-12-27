package com.huabi.lens.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ReplacementSpan

/**
 * Inline furigana (ruby text) span. Draws the original kanji at the baseline
 * and a semibold, smaller reading centered above it. Reserves the exact
 * ascent the reading's own font metrics need (plus a little more when a
 * pitch contour rides above it) so the line never clips the reading at the
 * top of a TextView, panel or scroll edge, and returns a rounded-up advance
 * so neighboring tokens never overlap the reading.
 *
 * Geometry lives in [FuriganaLayout] (pure, unit-tested); this span is the
 * draw adapter.
 *
 * When [pitchDownstep] is set (whole-word, uninflected tokens only - see
 * [com.huabi.lens.language.HintTextAnnotation.pitchDownstep]), the word's
 * pitch contour is drawn above the ruby and the line reserves headroom for
 * the contour's overline and stroke.
 */
class FuriganaSpan(
    private val reading: String,
    private val pitchDownstep: Int? = null,
) : ReplacementSpan() {

    /** Reused fill for the word-lookup highlight; see [draw]. Color is set
     *  per-draw from the underlying [BackgroundColorSpan]. */
    private val highlightPaint = Paint()

    /** Paint for the reading (size, semibold face), copying the host paint
     *  so color, antialiasing and subpixel flags match the base text. */
    private fun readingPaint(base: Paint): Paint = Paint(base).apply {
        textSize = FuriganaLayout.rubyTextSize(base.textSize)
        typeface = FuriganaMetrics.rubyTypeface(base.typeface)
        isSubpixelText = true
    }

    override fun getSize(
        paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?
    ): Int {
        val baseWidth = paint.measureText(text, start, end)
        val rubyPaint = readingPaint(paint)
        val readingWidth = rubyPaint.measureText(reading)

        if (fm != null) {
            paint.getFontMetricsInt(fm)
            val rubyMetrics = rubyPaint.fontMetrics
            val extra = FuriganaLayout.ascentAllowanceInt(
                rubyAscentPx = -rubyMetrics.ascent,
                rubyDescentPx = rubyMetrics.descent,
                rubyTextSizePx = rubyPaint.textSize,
                withPitch = pitchDownstep != null,
            )
            if (extra > 0) {
                fm.ascent -= extra
                fm.top -= extra
                // `top` must never sit below `ascent`, or the framework would
                // use the shorter extent for first-line/clip calculations.
                if (fm.top > fm.ascent) fm.top = fm.ascent
            }
        }

        return FuriganaLayout.advanceWidthPx(baseWidth, readingWidth)
    }

    override fun draw(
        canvas: Canvas, text: CharSequence, start: Int, end: Int,
        x: Float, top: Int, y: Int, bottom: Int, paint: Paint
    ) {
        val rubyPaint = readingPaint(paint)
        val baseMetrics = paint.fontMetrics
        val rubyMetrics = rubyPaint.fontMetrics
        val furiganaSize = rubyPaint.textSize

        val baseWidth = paint.measureText(text, start, end)
        val readingWidth = rubyPaint.measureText(reading)
        val spanWidth = maxOf(baseWidth, readingWidth)

        // A ReplacementSpan owns every pixel of its run, so the framework never
        // paints a BackgroundColorSpan that sits beneath us - the word-lookup
        // highlight would vanish behind furigana-bearing kanji. Read that span
        // off the text and fill it ourselves, matching the plain-run path's
        // top..bottom extent so the band stays continuous with the kana tails.
        (text as? Spanned)
            ?.getSpans(start, end, BackgroundColorSpan::class.java)
            ?.firstOrNull()
            ?.let { hl ->
                highlightPaint.color = hl.backgroundColor
                canvas.drawRect(x, top.toFloat(), x + spanWidth, bottom.toFloat(), highlightPaint)
            }

        // Center base text within span.
        val baseX = FuriganaLayout.centeredX(x, spanWidth, baseWidth)
        canvas.drawText(text, start, end, baseX, y.toFloat(), paint)

        // Center the reading above the base text. Its baseline sits a gap and
        // its descent above the base ascent; getSize reserved exactly the
        // room from the same helpers.
        val readingX = FuriganaLayout.centeredX(x, spanWidth, readingWidth)
        val furiganaY = FuriganaLayout.readingBaselineY(
            baseBaselineY = y.toFloat(),
            baseAscentPx = baseMetrics.ascent,
            rubyDescentPx = rubyMetrics.descent,
            rubyTextSizePx = furiganaSize,
        )
        canvas.drawText(reading, readingX, furiganaY, rubyPaint)

        if (pitchDownstep != null) {
            drawPitchContour(canvas, reading, readingX, furiganaY, rubyPaint, pitchDownstep)
        }
    }
}
