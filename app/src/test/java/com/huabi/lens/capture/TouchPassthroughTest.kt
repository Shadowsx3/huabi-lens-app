package com.huabi.lens.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure hit-region and preset rules for Auto mode's touch passthrough. */
class TouchPassthroughTest {

    private val w = 1000
    private val h = 2000

    @Test fun `top half preset keeps bottom half controls passed through`() {
        val region = TouchRegion.TOP_HALF
        // Inside top half -> app receives the touch.
        assertTrue(region.contains(500f, 100f, w, h))
        assertFalse(region.passesThrough(enabled = true, x = 500f, y = 100f, width = w, height = h))
        // Bottom half (emulator D-pad / buttons) -> pass through to game.
        assertTrue(region.passesThrough(enabled = true, x = 500f, y = 1500f, width = w, height = h))
        assertFalse(region.contains(500f, 1500f, w, h))
    }

    @Test fun `bottom half preset keeps top half passed through`() {
        val region = TouchRegion.BOTTOM_HALF
        assertTrue(region.passesThrough(enabled = true, x = 100f, y = 200f, width = w, height = h))
        assertFalse(region.passesThrough(enabled = true, x = 100f, y = 1200f, width = w, height = h))
    }

    @Test fun `disabled passthrough lets every touch through including the region`() {
        val region = TouchRegion.TOP_HALF
        assertTrue(region.passesThrough(enabled = false, x = 10f, y = 10f, width = w, height = h))
        assertTrue(region.passesThrough(enabled = false, x = 900f, y = 1900f, width = w, height = h))
    }

    @Test fun `region edges are half-open so right and bottom edges pass through`() {
        val region = TouchRegion(0.25f, 0.25f, 0.75f, 0.75f)
        assertTrue(region.contains(250f, 500f, w, h))
        assertTrue(region.contains(749f, 1499f, w, h))
        assertFalse(region.contains(750f, 1000f, w, h))
        assertFalse(region.contains(500f, 1500f, w, h))
        assertFalse(region.contains(249f, 500f, w, h))
        assertTrue(region.passesThrough(enabled = true, x = 750f, y = 1000f, width = w, height = h))
        assertTrue(region.passesThrough(enabled = true, x = 500f, y = 1500f, width = w, height = h))
    }

    @Test fun `empty or zero display size never claims the touch`() {
        assertFalse(TouchRegion.TOP_HALF.contains(0f, 0f, 0, 0))
        assertTrue(TouchRegion.TOP_HALF.passesThrough(true, 0f, 0f, 0, 0))
    }

    @Test fun `left and right presets split landscape controls`() {
        assertFalse(TouchRegion.LEFT_HALF.passesThrough(true, 100f, 500f, w, h))
        assertTrue(TouchRegion.LEFT_HALF.passesThrough(true, 600f, 500f, w, h))
        assertTrue(TouchRegion.RIGHT_HALF.passesThrough(true, 400f, 500f, w, h))
        assertFalse(TouchRegion.RIGHT_HALF.passesThrough(true, 500f, 500f, w, h))
    }

    @Test fun `match log area copies and clamps the log rectangle`() {
        val log = TranslationLogArea(0.05f, 0.56f, 0.95f, 0.93f)
        val r = TouchRegion.fromLogArea(log)
        assertEquals(log.left, r.left, 0.0001f)
        assertEquals(log.top, r.top, 0.0001f)
        assertEquals(log.right, r.right, 0.0001f)
        assertEquals(log.bottom, r.bottom, 0.0001f)
        assertTrue(r.contains(500f, 1600f, w, h))
        assertTrue(r.passesThrough(true, 500f, 300f, w, h))
    }

    @Test fun `codec round-trips and rejects malformed input`() {
        assertNull(TouchRegion.decode(null))
        assertNull(TouchRegion.decode("0,0.5,1"))
        assertNull(TouchRegion.decode("a,b,c,d"))
        val r = TouchRegion(0.1f, 0.2f, 0.6f, 0.8f)
        assertEquals(r, TouchRegion.decode(r.encode()))
        assertEquals(TouchRegion.DEFAULT, TouchRegion.decode("") ?: TouchRegion.DEFAULT)
        assertNotNull(TouchRegion.decode(TouchRegion.TOP_HALF.encode()))
    }

    @Test fun `region is clamped with minimum span and inverted corners fixed`() {
        val inverted = TouchRegion(0.9f, 0.8f, 0.1f, 0.2f).clamped()
        assertTrue(inverted.left <= inverted.right)
        assertTrue(inverted.top <= inverted.bottom)
        assertTrue(inverted.right - inverted.left >= TouchRegion.MIN_SPAN - 1e-4f)
        assertTrue(inverted.bottom - inverted.top >= TouchRegion.MIN_SPAN - 1e-4f)

        val tiny = TouchRegion(0.5f, 0.5f, 0.5f, 0.5f).clamped()
        assertTrue(tiny.right - tiny.left >= TouchRegion.MIN_SPAN - 1e-4f)
        assertTrue(tiny.bottom - tiny.top >= TouchRegion.MIN_SPAN - 1e-4f)
        assertTrue(tiny.right <= 1f && tiny.bottom <= 1f)
    }

    @Test fun `to pixels enforces a tappable minimum and stays on-screen`() {
        val tiny = TouchRegion(0.99f, 0.99f, 1f, 1f)
        val px = tiny.toPixels(w, h, minWidthPx = 140, minHeightPx = 140)
        assertEquals(140, px[2])
        assertEquals(200, px[3])
        assertEquals(w, px[0] + px[2])
        assertEquals(h, px[1] + px[3])

        val top = TouchRegion.TOP_HALF.toPixels(w, h, 140, 140)
        assertEquals(0, top[0])
        assertEquals(0, top[1])
        assertEquals(w, top[2])
        assertEquals(h / 2, top[3])
    }
}
