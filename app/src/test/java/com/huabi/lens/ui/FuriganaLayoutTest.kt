package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure metrics of inline furigana ([FuriganaLayout]): the reading size, the
 *  reserved ascent that keeps it unclipped, the rounded-up advance that keeps
 *  neighbors apart, and the baseline position shared by getSize and draw. */
class FuriganaLayoutTest {

    @Test
    fun `reading size is the ruby ratio of the base and never collapses`() {
        assertEquals(11.2f, FuriganaLayout.rubyTextSize(20f), 0.0001f)
        assertEquals(22.4f, FuriganaLayout.rubyTextSize(40f), 0.0001f)
        assertEquals(1f, FuriganaLayout.rubyTextSize(0f), 0f)
        assertTrue("ratio stays in the legible ruby band", FuriganaLayout.SCALE in 0.5f..0.6f)
    }

    @Test
    fun `ascent allowance covers gap plus the readings full font metrics`() {
        val rubySize = 11.2f
        val ascent = 10.4f
        val descent = 2.7f
        val allowance = FuriganaLayout.ascentAllowancePx(ascent, descent, rubySize, withPitch = false)
        val expected = FuriganaLayout.gapPx(rubySize) + ascent + descent +
            rubySize * FuriganaLayout.INK_SAFETY_RATIO
        assertEquals(expected, allowance, 0.0001f)
        assertTrue("reads above the base ascent", allowance > ascent)
    }

    @Test
    fun `pitch contour reserves extra headroom above the reading`() {
        val rubySize = 11.2f
        val plain = FuriganaLayout.ascentAllowancePx(10.4f, 2.7f, rubySize, withPitch = false)
        val pitched = FuriganaLayout.ascentAllowancePx(10.4f, 2.7f, rubySize, withPitch = true)
        val headroom = pitched - plain
        val minForContour = rubySize * FuriganaLayout.PITCH_OVERLINE_RATIO +
            FuriganaLayout.pitchStrokePx(rubySize) / 2f
        assertTrue("contour overline + half stroke fit", headroom >= minForContour)
        assertTrue("positive headroom", headroom > 0f)
    }

    @Test
    fun `integer allowance rounds up so no subpixel is clipped`() {
        // gap + ascent + descent + ink safety = 1.568 + 10.41 + 2.71 + 0.448 = 15.136
        assertEquals(16, FuriganaLayout.ascentAllowanceInt(10.41f, 2.71f, 11.2f, withPitch = false))
        assertEquals(0, FuriganaLayout.ascentAllowanceInt(0f, 0f, 0f, withPitch = false))
    }

    @Test
    fun `advance fits the wider of base and reading and rounds up`() {
        assertEquals(31, FuriganaLayout.advanceWidthPx(30.2f, 30.8f))
        assertEquals(31, FuriganaLayout.advanceWidthPx(30.8f, 30.2f))
        assertEquals(30, FuriganaLayout.advanceWidthPx(30f, 30f))
        assertEquals(30, FuriganaLayout.advanceWidthPx(10f, 29.1f))
        assertEquals(0, FuriganaLayout.advanceWidthPx(0f, 0f))
    }

    @Test
    fun `centered x places wider and narrower runs inside the span`() {
        assertEquals(0f, FuriganaLayout.centeredX(0f, 10f, 10f), 0f)
        assertEquals(10f, FuriganaLayout.centeredX(0f, 30f, 10f), 0f)
        assertEquals(-5f, FuriganaLayout.centeredX(0f, 10f, 20f), 0f)
    }

    @Test
    fun `reading baseline sits a gap and its descent above the base ascent`() {
        val rubySize = 11.2f
        // base ascent -32, descent 2.7, baseline y=100, gap 1.568
        val y = FuriganaLayout.readingBaselineY(
            baseBaselineY = 100f,
            baseAscentPx = -32f,
            rubyDescentPx = 2.7f,
            rubyTextSizePx = rubySize,
        )
        assertEquals(100f - 32f - 1.568f - 2.7f, y, 0.001f)
        // The reserved top sits the ink safety above the reading's top:
        // baseBaseline + baseAscent - allowance == readingTop - safety.
        val readingTop = y - 10.4f
        val safety = rubySize * FuriganaLayout.INK_SAFETY_RATIO
        val reservedTop = 100f - 32f - FuriganaLayout.ascentAllowancePx(
            10.4f, 2.7f, rubySize, withPitch = false,
        )
        assertEquals(reservedTop, readingTop - safety, 0.001f)
    }
}
