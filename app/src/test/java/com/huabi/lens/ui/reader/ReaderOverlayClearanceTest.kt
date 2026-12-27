package com.huabi.lens.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderOverlayClearanceTest {

    @Test
    fun portraitKeepsFullChromeClearance() {
        val c = ReaderLayout.overlayClearance(
            preferredTopDp = 202,
            preferredBottomDp = 156,
            availableHeightDp = 820,
        )
        assertEquals(202, c.topDp)
        assertEquals(156, c.bottomDp)
    }

    @Test
    fun shortLandscapeTrimsTopFirstThenBottomButKeepsEightDp() {
        val c = ReaderLayout.overlayClearance(
            preferredTopDp = 202,
            preferredBottomDp = 156,
            availableHeightDp = 400,
        )
        // maxClearance = 200; total = 358; excess 158 -> top trimmed by 158 = 44.
        assertEquals(44, c.topDp)
        assertEquals(156, c.bottomDp)

        val tight = ReaderLayout.overlayClearance(
            preferredTopDp = 202,
            preferredBottomDp = 156,
            availableHeightDp = 260,
        )
        // maxClearance = 60; excess 298 -> top down to 8 (194 cut), bottom cut by 104 = 52.
        assertEquals(8, tight.topDp)
        assertEquals(52, tight.bottomDp)

        val tiny = ReaderLayout.overlayClearance(202, 156, 100)
        assertEquals(8, tiny.topDp)
        assertEquals(8, tiny.bottomDp)
    }

    @Test
    fun hiddenChromeSmallInsetsPassThrough() {
        val c = ReaderLayout.overlayClearance(8, 8, 800)
        assertEquals(8, c.topDp)
        assertEquals(8, c.bottomDp)
    }
}
