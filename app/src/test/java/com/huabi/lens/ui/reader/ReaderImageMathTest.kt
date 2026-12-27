package com.huabi.lens.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderImageMathTest {

    @Test
    fun fitWidthFactorScalesTallPagesOnly() {
        // Tall page: aspect 0.6 in a 1000x800 container needs 2.083x to fill width.
        assertEquals(2.0833f, ReaderZoomMath.fitWidthFactor(1000f, 800f, 0.6f, 1), 0.001f)
        // Wide page already fills width at fit scale.
        assertEquals(1f, ReaderZoomMath.fitWidthFactor(1000f, 800f, 2.0f, 1), 0.0001f)
        // Degenerate geometry never divides by zero.
        assertEquals(1f, ReaderZoomMath.fitWidthFactor(0f, 800f, 0.6f, 1), 0.0001f)
        assertEquals(1f, ReaderZoomMath.fitWidthFactor(1000f, 0f, 0.6f, 1), 0.0001f)
        assertEquals(1f, ReaderZoomMath.fitWidthFactor(1000f, 800f, 0f, 1), 0.0001f)
        // Spread slots halve the available width per page.
        assertEquals(
            1.3333f,
            ReaderZoomMath.fitWidthFactor(1600f, 1000f, 0.6f, 2),
            0.001f,
        )
    }

    @Test
    fun baseScaleFollowsFitMode() {
        assertEquals(1f, ReaderZoomMath.baseScale(ReaderImageFit.FIT_PAGE, 1000f, 800f, 0.6f, 1), 0.0001f)
        assertEquals(
            ReaderZoomMath.fitWidthFactor(1000f, 800f, 0.6f, 1),
            ReaderZoomMath.baseScale(ReaderImageFit.FIT_WIDTH, 1000f, 800f, 0.6f, 1),
            0.0001f,
        )
    }

    @Test
    fun panBoundsMatchFitAndZoomGeometry() {
        val boundsFit = ReaderZoomMath.panBounds(1000f, 800f, 0.6f, 1, 1f)
        assertEquals(0f, boundsFit.maxX, 0.001f)
        assertEquals(0f, boundsFit.maxY, 0.001f)

        // Fit page at 2x zoom: fit content 480x800 scaled to 960x1600.
        val boundsZoom = ReaderZoomMath.panBounds(1000f, 800f, 0.6f, 1, 2f)
        assertEquals(0f, boundsZoom.maxX, 0.01f)
        assertEquals(400f, boundsZoom.maxY, 0.01f)

        // Fit width on a tall page: width exactly fills (maxX 0), height overflows.
        val fitWidth = ReaderZoomMath.fitWidthFactor(1000f, 800f, 0.6f, 1)
        val boundsWidth = ReaderZoomMath.panBounds(1000f, 800f, 0.6f, 1, fitWidth)
        assertEquals(0f, boundsWidth.maxX, 0.05f)
        assertEquals((800f * fitWidth - 800f) / 2f, boundsWidth.maxY, 0.1f)

        // Spread with tall pages: combined width fills container, height overflows.
        val spreadWidth = ReaderZoomMath.fitWidthFactor(1600f, 1000f, 0.6f, 2)
        val boundsSpread = ReaderZoomMath.panBounds(1600f, 1000f, 0.6f, 2, spreadWidth)
        assertEquals(0f, boundsSpread.maxX, 0.5f)
        assertEquals(166.67f, boundsSpread.maxY, 1f)
    }

    @Test
    fun initialOffsetStartsAtTopForFitWidthOnly() {
        val fitWidth = ReaderZoomMath.fitWidthFactor(1000f, 800f, 0.6f, 1)
        val bounds = ReaderZoomMath.panBounds(1000f, 800f, 0.6f, 1, fitWidth)
        assertEquals(0f, ReaderZoomMath.initialOffsetY(ReaderImageFit.FIT_PAGE, 1000f, 800f, 0.6f, 1), 0.001f)
        assertEquals(bounds.maxY, ReaderZoomMath.initialOffsetY(ReaderImageFit.FIT_WIDTH, 1000f, 800f, 0.6f, 1), 0.001f)
        assertEquals(0f, ReaderZoomMath.initialOffsetY(ReaderImageFit.FIT_WIDTH, 0f, 0f, 0.6f, 1), 0.001f)
    }

    @Test
    fun clampOffsetStaysInsideBounds() {
        val bounds = ReaderPanBounds(maxX = 40f, maxY = 120f)
        assertEquals(-40f to 120f, ReaderZoomMath.clampOffset(-200f, 200f, bounds))
        assertEquals(25f to -30f, ReaderZoomMath.clampOffset(25f, -30f, bounds))
    }

    @Test
    fun focalZoomKeepsFocusPointStationary() {
        val (x1, y1) = ReaderZoomMath.focalZoomOffset(
            oldTotalScale = 1f,
            newTotalScale = 2f,
            focusX = 100f,
            focusY = 0f,
            currentOffsetX = 0f,
            currentOffsetY = 0f,
            panX = 0f,
            panY = 0f,
        )
        assertEquals(-100f, x1, 0.001f)
        assertEquals(0f, y1, 0.001f)

        // Pure pan at unchanged scale adds pan to offset.
        val (x2, y2) = ReaderZoomMath.focalZoomOffset(1f, 1f, 100f, 50f, 10f, 20f, 5f, -3f)
        assertEquals(15f, x2, 0.001f)
        assertEquals(17f, y2, 0.001f)
    }

    @Test
    fun zoomClampAndDoubleTapTargets() {
        assertEquals(1f, ReaderZoomMath.totalScale(1f, 1f), 0.0001f)
        assertEquals(3.2f, ReaderZoomMath.totalScale(2f, 1.6f), 0.0001f)
        assertEquals(1f, ReaderZoomMath.clampZoom(0.5f, 1f), 0.0001f)
        assertEquals(4f, ReaderZoomMath.clampZoom(9f, 1f), 0.0001f)
        assertEquals(2f, ReaderZoomMath.maxZoom(2f), 0.0001f)
        assertEquals(2f, ReaderZoomMath.clampZoom(5f, 2f), 0.0001f)
        assertEquals(4f / 3f, ReaderZoomMath.maxZoom(3f), 0.001f)

        assertEquals(1.8f, ReaderZoomMath.doubleTapZoom(1f, 1f), 0.0001f)
        assertEquals(1f, ReaderZoomMath.doubleTapZoom(1.8f, 1f), 0.0001f)
        assertEquals(1.8f, ReaderZoomMath.doubleTapZoom(1f, 2f), 0.0001f)
        assertEquals(4f / 3f, ReaderZoomMath.doubleTapZoom(1f, 3f), 0.001f)
    }

    @Test
    fun lruCacheEvictsLeastRecentlyUsedAndRefreshesOnGet() {
        val cache = ReaderLruCache<Int, String>(3)
        cache.put(1, "a")
        cache.put(2, "b")
        cache.put(3, "c")
        assertEquals(listOf(1, 2, 3), cache.keysLruOrder())

        assertEquals("a", cache.get(1))
        assertEquals(listOf(2, 3, 1), cache.keysLruOrder())

        cache.put(4, "d")
        assertEquals(3, cache.size())
        assertFalse(cache.contains(2))
        assertTrue(cache.contains(1))
        assertNull(cache.get(2))
        assertEquals(listOf(3, 1, 4), cache.keysLruOrder())

        cache.put(3, "cc")
        assertEquals("cc", cache.get(3))
        assertEquals(listOf(1, 4, 3), cache.keysLruOrder())

        cache.remove(1)
        assertEquals(2, cache.size())
        cache.remove(999)
        cache.clear()
        assertEquals(0, cache.size())
        assertTrue(cache.keysLruOrder().isEmpty())
    }

    @Test
    fun lruCacheCapacityIsAtLeastOne() {
        val cache = ReaderLruCache<Int, Int>(0)
        assertEquals(1, cache.capacity)
        cache.put(1, 1)
        cache.put(2, 2)
        assertEquals(1, cache.size())
        assertNull(cache.get(1))
        assertEquals(2, cache.get(2))
    }

    @Test
    fun prefetchTargetsAreNearestForwardThenBackward() {
        assertEquals(listOf(5, 6, 3, 2), ReaderPagePrefetch.targets(4, 10, spreadActive = false, limit = 4))
        assertEquals(listOf(5, 6, 7, 3), ReaderPagePrefetch.targets(4, 10, spreadActive = true, limit = 4))
        assertEquals(listOf(8, 7), ReaderPagePrefetch.targets(9, 10, spreadActive = false, limit = 4))
        assertEquals(listOf(9, 7, 6), ReaderPagePrefetch.targets(8, 10, spreadActive = true, limit = 4))
        assertEquals(listOf(1, 2), ReaderPagePrefetch.targets(0, 10, spreadActive = false, limit = 4))
        assertEquals(listOf(1), ReaderPagePrefetch.targets(0, 5, spreadActive = false, limit = 1))
        assertTrue(ReaderPagePrefetch.targets(0, 0, spreadActive = false).isEmpty())
        assertTrue(ReaderPagePrefetch.targets(0, 10, spreadActive = false, limit = 0).isEmpty())
    }
}
