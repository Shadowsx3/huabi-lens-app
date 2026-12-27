package com.huabi.lens.ui

import android.graphics.Rect
import android.graphics.RectF
import com.huabi.lens.language.TextAlignment
import com.huabi.lens.language.TextOrientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Occlusion/coverage matrix for [OverlayLayout.resolveScreenRects]: the
 * resolved box rect (what the overlay fills opaquely) must always contain the
 * mapped source rect so original Japanese can never peek out from under a
 * translated box, across orientations, multi-line draw extents, crop offsets,
 * non-identity screenshot/display scales, densities, display edges and the
 * minimum-text growth pass. When two sources genuinely overlap, coverage
 * outranks disjointness; when they are disjoint, boxes stay disjoint.
 */
@RunWith(RobolectricTestRunner::class)
class OverlayLayoutCoverageTest {

    private fun box(
        bounds: Rect,
        draw: Rect = bounds,
        text: String = "Hello",
        orientation: TextOrientation = TextOrientation.HORIZONTAL,
        alignment: TextAlignment = TextAlignment.LEFT,
        angle: Float = 0f,
        orientedW: Float = 0f,
        orientedH: Float = 0f,
        minWidthPx: Int = 0,
    ) = TextBox(
        translatedText = text,
        bounds = bounds,
        sourceText = "原文",
        orientation = orientation,
        alignment = alignment,
        angleDeg = angle,
        orientedWidth = orientedW,
        orientedHeight = orientedH,
        drawBounds = draw,
        minWidthPx = minWidthPx,
    )

    private fun resolve(
        boxes: List<TextBox>,
        cropLeft: Int = 0, cropTop: Int = 0,
        screenshotW: Int = 1000, screenshotH: Int = 1000,
        displayW: Int = 1000, displayH: Int = 1000,
        density: Float = 1f,
        verticalScript: Boolean = false,
        grow: Boolean = false,
        minText: MinTextGrowth? = null,
    ) = OverlayLayout.resolveScreenRects(
        boxes, cropLeft, cropTop, screenshotW, screenshotH, displayW, displayH, density,
        targetIsVerticalScript = verticalScript,
        targetStackable = true,
        growEnabled = grow,
        minText = minText,
    )

    private fun mappedSource(box: TextBox, cropLeft: Int = 0, cropTop: Int = 0, sw: Int = 1000, sh: Int = 1000, dw: Int = 1000, dh: Int = 1000): RectF =
        OverlayLayout.mapRect(box.drawBounds, cropLeft, cropTop, dw.toFloat() / sw, dh.toFloat() / sh)

    private fun assertCovers(boxes: List<TextBox>, rects: List<ResolvedBox>, label: String) {
        for (i in boxes.indices) {
            val r = rects[i].rect
            val src = mappedSource(boxes[i])
            assertTrue("$label box[$i] rect=$r must cover source=$src", r.left <= src.left + 0.01f)
            assertTrue("$label box[$i] rect=$r must cover source=$src", r.top <= src.top + 0.01f)
            assertTrue("$label box[$i] rect=$r must cover source=$src", r.right >= src.right - 0.01f)
            assertTrue("$label box[$i] rect=$r must cover source=$src", r.bottom >= src.bottom - 0.01f)
        }
    }

    // ── Overlap resolution ────────────────────────────────────────────────

    @Test
    fun horizontalOverlappingSources_bothKeepFullCoverage() {
        val boxes = listOf(
            box(Rect(100, 100, 300, 200)),
            box(Rect(100, 180, 300, 280)),
        )
        val rects = resolve(boxes, density = 1f)
        assertCovers(boxes, rects, "stacked overlap")
    }

    @Test
    fun verticalOverlappingSources_bothKeepFullCoverage() {
        val boxes = listOf(
            box(Rect(100, 100, 200, 400), orientation = TextOrientation.VERTICAL),
            box(Rect(180, 100, 280, 400), orientation = TextOrientation.VERTICAL),
        )
        val rects = resolve(boxes, density = 1f, verticalScript = true)
        assertCovers(boxes, rects, "vertical overlap")
    }

    @Test
    fun verticalJitteredColumns_neverCarveIntoSourceText() {
        // Three columns whose OCR bounds overlap by a few px each: carving at
        // midpoints used to shave the inner edges of every column.
        val boxes = listOf(
            box(Rect(300, 80, 380, 520), orientation = TextOrientation.VERTICAL),
            box(Rect(370, 80, 450, 520), orientation = TextOrientation.VERTICAL),
            box(Rect(440, 80, 520, 520), orientation = TextOrientation.VERTICAL),
        )
        val rects = resolve(boxes, density = 2f, verticalScript = true)
        assertCovers(boxes, rects, "jittered columns")
    }

    @Test
    fun disjointVerticalColumns_stayDisjointAndCoverSources() {
        val boxes = listOf(
            box(Rect(100, 100, 180, 500), orientation = TextOrientation.VERTICAL),
            box(Rect(184, 100, 260, 500), orientation = TextOrientation.VERTICAL),
        )
        val rects = resolve(boxes, density = 1f, verticalScript = true)
        assertCovers(boxes, rects, "disjoint vertical")
        val a = rects[0].rect
        val b = rects[1].rect
        assertTrue("disjoint columns must not overlap: $a / $b", a.right <= b.left || b.right <= a.left)
    }

    @Test
    fun disjointHorizontalRows_stayDisjointAndCoverSources() {
        val boxes = listOf(
            box(Rect(100, 100, 500, 160)),
            box(Rect(100, 164, 500, 220)),
            box(Rect(510, 110, 700, 170)),
        )
        val rects = resolve(boxes, density = 1f)
        assertCovers(boxes, rects, "disjoint horizontal")
        for (i in rects.indices) for (j in i + 1 until rects.size) {
            assertFalse(
                "disjoint boxes $i/$j must not overlap: ${rects[i].rect} / ${rects[j].rect}",
                RectF.intersects(rects[i].rect, rects[j].rect),
            )
        }
    }

    // ── Multi-line, crop, scale, density ─────────────────────────────────

    @Test
    fun multiLineDrawExtent_withFoldedFuriganaBand_isCovered() {
        val bounds = Rect(120, 220, 900, 340)
        val drawn = Rect(120, 190, 900, 340)
        val boxes = listOf(box(bounds, draw = drawn))
        val rects = resolve(boxes, density = 1.5f)
        assertCovers(boxes, rects, "multi-line draw extent")
    }

    @Test
    fun cropOffsetAndDownscaledScreenshot_coverMappedSource() {
        val boxes = listOf(
            box(Rect(40, 30, 600, 90)),
            box(Rect(40, 96, 450, 150)),
        )
        val rects = resolve(
            boxes, cropLeft = 120, cropTop = 60,
            screenshotW = 1920, screenshotH = 1080,
            displayW = 960, displayH = 540,
            density = 2f,
        )
        for (i in boxes.indices) {
            val r = rects[i].rect
            val src = mappedSource(boxes[i], 120, 60, 1920, 1080, 960, 540)
            assertTrue("scaled crop box[$i] $r must cover $src", r.contains(src))
        }
    }

    @Test
    fun narrowTallAndWideShortBoxes_acrossDensitiesAndScreens_coverSource() {
        val cases = listOf(
            // density, sw, sh, dw, dh, box rect, vertical
            listOf(1f, 1000, 1000, 1000, 1000, Rect(80, 100, 140, 700), 1),
            listOf(2.75f, 2560, 1440, 2560, 1440, Rect(300, 900, 2200, 1060), 0),
            listOf(3f, 1080, 2400, 720, 1600, Rect(40, 400, 320, 1800), 1),
            listOf(1.5f, 1600, 900, 800, 450, Rect(700, 40, 780, 400), 0),
            listOf(2f, 1280, 720, 2560, 1440, Rect(100, 300, 600, 380), 0),
        )
        for (c in cases) {
            val d = c[0] as Float
            val sw = c[1] as Int; val sh = c[2] as Int
            val dw = c[3] as Int; val dh = c[4] as Int
            val rect = c[5] as Rect
            val vertical = (c[6] as Int) == 1
            val b = box(rect, orientation = if (vertical) TextOrientation.VERTICAL else TextOrientation.HORIZONTAL)
            val rects = resolve(listOf(b), screenshotW = sw, screenshotH = sh, displayW = dw, displayH = dh, density = d)
            val r = rects[0].rect
            val src = mappedSource(b, sw = sw, sh = sh, dw = dw, dh = dh)
            assertTrue("case $c: $r must contain $src", r.contains(src))
            assertTrue("case $c: $r inside display", r.left >= 0f && r.top >= 0f && r.right <= dw + 0.01f && r.bottom <= dh + 0.01f)
        }
    }

    @Test
    fun boxesAtDisplayEdges_stayInsideDisplayBounds() {
        val boxes = listOf(
            box(Rect(0, 0, 120, 60)),
            box(Rect(880, 940, 1000, 1000)),
            box(Rect(0, 200, 80, 260)),
            box(Rect(480, 0, 620, 40)),
        )
        val rects = resolve(boxes, displayW = 1000, displayH = 1000, density = 2f)
        for ((i, r) in rects.withIndex()) {
            val rect = r.rect
            assertTrue("box[$i] inside display: $rect", rect.left >= 0f && rect.top >= 0f && rect.right <= 1000f && rect.bottom <= 1000f)
        }
        assertCovers(boxes, rects, "edge boxes")
    }

    @Test
    fun rtlAndCenteredBoxes_coverSourceRegions() {
        val boxes = listOf(
            box(Rect(500, 120, 900, 180), alignment = TextAlignment.LEFT),
            box(Rect(300, 200, 700, 260), alignment = TextAlignment.CENTER),
        )
        val rects = resolve(boxes, density = 1.25f)
        assertCovers(boxes, rects, "alignment")
    }

    // ── Slanted / source angle ────────────────────────────────────────────

    @Test
    fun slantedBoxes_resolveToChipAabbCoveringTheirOrientedFootprint() {
        // 200x40 oriented at 30 degrees: AABB is 200*cos30 + 40*sin30 ≈ 193.2 x
        // 200*sin30 + 40*cos30 ≈ 134.6, matching the sample bounds below.
        val b = box(
            Rect(300, 300, 493, 435),
            angle = 30f, orientedW = 200f, orientedH = 40f,
        )
        val rects = resolve(listOf(b), density = 1f)
        assertEquals(RenderMode.SOURCE_ANGLE, rects[0].mode)
        val rect = rects[0].rect
        assertTrue("chip AABB $rect covers source ${b.bounds}", rect.left <= 300f && rect.top <= 300f && rect.right >= 493f && rect.bottom >= 435f)
    }

    // ── Minimum-text growth pass ──────────────────────────────────────────

    @Test
    fun minTextGrowth_neverShrinksBelowSourceCoverage() {
        val boxes = listOf(
            box(Rect(100, 100, 400, 160), text = "Hello there"),
            box(Rect(100, 170, 400, 230), text = "Second line"),
        )
        // A measurer that claims the text needs more height than the box has;
        // pass 4 may grow into free space, but the source stays covered.
        val measurer = MinTextMeasurer { _, _, px, _ -> FitSize(120, px * 2) }
        val growth = MinTextGrowth(
            targetPx = 24, floorPx = 12, measurer = measurer,
            limits = GrowthLimits(bounds = Rect(0, 0, 1000, 1000), avoid = emptyList()),
        )
        val rects = resolve(boxes, density = 1f, minText = growth)
        for (i in boxes.indices) {
            val src = RectF(boxes[i].drawBounds)
            assertTrue("grown box[$i] ${rects[i].rect} covers source $src", rects[i].rect.left <= src.left && rects[i].rect.top <= src.top && rects[i].rect.right >= src.right && rects[i].rect.bottom >= src.bottom)
            val r = rects[i].rect
            assertTrue("grown box[$i] in display", r.left >= 0f && r.top >= 0f && r.right <= 1000f && r.bottom <= 1000f)
        }
    }
}
