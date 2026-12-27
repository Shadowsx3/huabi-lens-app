package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

/**
 * Pure JVM tests for [TranslationStyleFit]: display-text normalization that
 * keeps spaces and internal line breaks, largest-fit autosize selection,
 * uniform shrink fallback when even the floor size overflows, and upright
 * vertical packing that never drops trailing glyphs.
 */
class AutoTranslateStyleFitTest {

    private val f = TranslationStyleFit

    // ── Display text preservation ────────────────────────────────────────

    @Test
    fun displayText_keepsSpacesAndInternalBreaks_onlyNormalizesLineEndings() {
        assertEquals("  a  b\nc\td", f.displayText("  a  b\r\nc\td\r\n\r\n"))
        assertEquals("a\n\nb", f.displayText("a\n\nb\n"))
        assertEquals(" leading and trailing ", f.displayText(" leading and trailing "))
        assertEquals("a  b", f.displayText("a  b"))
        assertEquals("", f.displayText(""))
        assertEquals("", f.displayText("\n\n"))
        assertEquals("x\ny", f.displayText("x\ry"))
    }

    // ── Horizontal fitting ───────────────────────────────────────────────

    @Test
    fun plan_choosesLargestFittingSize() {
        val plan = f.plan(minPx = 10, maxPx = 100, maxWidthPx = 100, maxHeightPx = 200) { px ->
            TranslationStyleFit.Extent(px * 2f, px * 1f, 1)
        }
        assertEquals(50, plan.textPx)
        assertEquals(1f, plan.scale, 0f)
        assertTrue(plan.fitsAtChosenSize)
        assertEquals(1, plan.measured.lineCount)
    }

    @Test
    fun plan_prefersTopOfRange_whenEverythingFits() {
        val plan = f.plan(10, 40, 500, 500) { px -> TranslationStyleFit.Extent(px.toFloat(), px.toFloat(), 1) }
        assertEquals(40, plan.textPx)
        assertEquals(1f, plan.scale, 0f)
        assertTrue(plan.fitsAtChosenSize)
    }

    @Test
    fun plan_wrappedText_shrinksUntilLinesAndWidthBothFit() {
        // 10 glyphs of width 0.1*px each, wrapped at 100px, line height 1.2*px.
        fun measure(px: Int): TranslationStyleFit.Extent {
            val total = px * 10f
            val lines = ceil(total / 100f).toInt().coerceAtLeast(1)
            return TranslationStyleFit.Extent(minOf(total, 100f), lines * px * 1.2f, lines)
        }
        val plan = f.plan(8, 60, 100, 60) { measure(it) }
        assertTrue(plan.fitsAtChosenSize)
        val chosen = measure(plan.textPx)
        assertTrue(chosen.widthPx <= 100.5f && chosen.heightPx <= 60.5f)
        assertTrue(
            "a larger size must not fit",
            plan.textPx == 60 ||
                measure(plan.textPx + 1).let { it.widthPx > 100.5f || it.heightPx > 60.5f },
        )
        // Wrapped rather than overflowing: at 20px two lines fit exactly.
        assertEquals(20, plan.textPx)
        assertEquals(2, chosen.lineCount)
    }

    @Test
    fun plan_widthOrHeightCap_isRespected() {
        // Fixed-width glyph run: only height limits the size.
        val byHeight = f.plan(10, 100, 200, 40) { px -> TranslationStyleFit.Extent(80f, px.toFloat(), 1) }
        assertEquals(40, byHeight.textPx)
        assertTrue(byHeight.fitsAtChosenSize)
        // Wrapping text in a short box: only height limits after wrapping.
        val shortBox = f.plan(6, 30, 120, 24) { px -> TranslationStyleFit.Extent(120f, px * 1.2f, 1) }
        assertEquals(20, shortBox.textPx)
    }

    @Test
    fun plan_overflowAtFloor_appliesUniformScaleToFitBox() {
        val extent = TranslationStyleFit.Extent(100f, 12f, 1)
        val plan = f.plan(minPx = 10, maxPx = 100, maxWidthPx = 60, maxHeightPx = 30) { extent }
        assertEquals(10, plan.textPx)
        assertFalse(plan.fitsAtChosenSize)
        assertEquals(0.6f, plan.scale, 0.0001f)
        assertTrue(plan.measured.widthPx * plan.scale <= 60.5f)
        assertTrue(plan.measured.heightPx * plan.scale <= 30.5f)
    }

    @Test
    fun plan_overflowByHeightAtFloor_scalesDown() {
        val plan = f.plan(12, 40, 100, 30) { px -> TranslationStyleFit.Extent(20f, px * 5f, 1) }
        assertEquals(12, plan.textPx)
        assertFalse(plan.fitsAtChosenSize)
        assertEquals(0.5f, plan.scale, 0.0001f)
    }

    @Test
    fun plan_overflowInBothAxes_usesSmallerAxisScale() {
        val plan = f.plan(10, 20, 50, 100) { _ -> TranslationStyleFit.Extent(200f, 50f, 2) }
        assertEquals(10, plan.textPx)
        assertFalse(plan.fitsAtChosenSize)
        // width needs 0.25, height allows 2.0 -> 0.25 wins
        assertEquals(0.25f, plan.scale, 0.0001f)
    }

    @Test
    fun plan_invalidBounds_areCoerced() {
        val plan = f.plan(minPx = 0, maxPx = 0, maxWidthPx = 0, maxHeightPx = 0) { px ->
            TranslationStyleFit.Extent(px.toFloat(), px.toFloat(), 1)
        }
        assertEquals(1, plan.textPx)
        assertTrue(plan.scale > 0f)
        // max below min is lifted to min.
        val lifted = f.plan(minPx = 12, maxPx = 4, maxWidthPx = 500, maxHeightPx = 500) { px ->
            TranslationStyleFit.Extent(px.toFloat(), px.toFloat(), 1)
        }
        assertEquals(12, lifted.textPx)
    }

    @Test
    fun plan_nullMeasurements_fallBackWithoutCrashing() {
        val plan = f.plan(8, 20, 50, 50) { null }
        assertEquals(8, plan.textPx)
        assertEquals(1f, plan.scale, 0f)
        assertFalse(plan.fitsAtChosenSize)
    }

    // ── Upright vertical packing ─────────────────────────────────────────

    @Test
    fun fitVertical_normalBox_usesRangeAndCoversEveryCell() {
        val layout = f.fitVertical(graphemeCount = 6, width = 120f, height = 240f, pad = 6f, minPx = 12f, maxPx = 40f)
        assertTrue(f.covers(layout, 6))
        assertTrue("cell ${layout.cellSize} stays in range", layout.cellSize >= 12f && layout.cellSize <= 40f)
    }

    @Test
    fun fitVertical_narrowBox_lowersFloorInsteadOfDroppingGlyphs() {
        val count = 50
        val width = 30f
        val pad = 3f
        val layout = f.fitVertical(
            graphemeCount = count,
            width = width,
            height = 400f,
            pad = pad,
            minPx = 20f,
            maxPx = 60f,
        )
        assertTrue(
            "all $count cells must fit: rows=${layout.rows} cols=${layout.cols} cell=${layout.cellSize}",
            f.covers(layout, count),
        )
        assertTrue(layout.rows >= 1 && layout.cols >= 1)
        assertTrue(
            "columns stay inside the patch: ${layout.cols * layout.colStep} <= ${width - 2 * pad}",
            layout.cols * layout.colStep <= width - 2 * pad + 0.01f,
        )
    }

    @Test
    fun covers_requiresPositiveRowsAndCols() {
        val none = VerticalTextLayout.Layout(10f, rows = 5, cols = 0, rowStep = 10f, colStep = 10f)
        assertFalse(f.covers(none, 3))
        assertTrue(f.covers(none.copy(cols = 1), 5))
        assertFalse(f.covers(none.copy(cols = 1), 6))
    }
}
