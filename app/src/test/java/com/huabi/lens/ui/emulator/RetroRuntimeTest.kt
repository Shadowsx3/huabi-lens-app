package com.huabi.lens.ui.emulator

import android.view.KeyEvent
import com.swordfish.libretrodroid.GLRetroView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Plain JVM tests for the pure emulator runtime mappings: frame-to-view
 * pointer coordinates, analog clamping/dead zone and pad-to-keycode mapping.
 */
class RetroRuntimeTest {

    // -----------------------------------------------------------------------
    // Pointer mapping
    // -----------------------------------------------------------------------

    @Test
    fun `pointer maps normalized frame to view pixels`() {
        val origin = RetroRuntime.pointerToView(0f, 0f, 200, 100)
        assertNotNull(origin)
        assertEquals(0f, origin!!.x, 0.0001f)
        assertEquals(0f, origin.y, 0.0001f)

        val centre = RetroRuntime.pointerToView(0.5f, 0.25f, 200, 100)
        assertEquals(100f, centre!!.x, 0.0001f)
        assertEquals(25f, centre.y, 0.0001f)

        val bottomRight = RetroRuntime.pointerToView(1f, 1f, 200, 100)
        assertEquals(200f, bottomRight!!.x, 0.0001f)
        assertEquals(100f, bottomRight.y, 0.0001f)
    }

    @Test
    fun `pointer matches libretrodroid touch normalization`() {
        // GLRetroView.normalizeTouchCoordinates: x' = clamp(2 * px / width - 1, -1, 1).
        // Mapping px = nx * width must round-trip nx in 0..1 exactly.
        val width = 480
        val height = 272
        for (step in 0..10) {
            val nx = step / 10f
            val ny = 1f - nx
            val point = RetroRuntime.pointerToView(nx, ny, width, height)!!
            val libretroX = (2f * point.x / width - 1f).coerceIn(-1f, 1f)
            val libretroY = (2f * point.y / height - 1f).coerceIn(-1f, 1f)
            assertEquals(2f * nx - 1f, libretroX, 0.0001f)
            assertEquals(2f * ny - 1f, libretroY, 0.0001f)
        }
    }

    @Test
    fun `pointer clamps outside frame and rejects unusable input`() {
        val clampedLow = RetroRuntime.pointerToView(-3f, -0.5f, 100, 50)!!
        assertEquals(0f, clampedLow.x, 0.0001f)
        assertEquals(0f, clampedLow.y, 0.0001f)
        val clampedHigh = RetroRuntime.pointerToView(2f, 1.5f, 100, 50)!!
        assertEquals(100f, clampedHigh.x, 0.0001f)
        assertEquals(50f, clampedHigh.y, 0.0001f)
        assertEquals(100f, RetroRuntime.pointerToView(Float.POSITIVE_INFINITY, 0f, 100, 50)!!.x, 0.0001f)

        assertNull(RetroRuntime.pointerToView(Float.NaN, 0.5f, 100, 50))
        assertNull(RetroRuntime.pointerToView(0.5f, Float.NaN, 100, 50))
        assertNull(RetroRuntime.pointerToView(0.5f, 0.5f, 0, 50))
        assertNull(RetroRuntime.pointerToView(0.5f, 0.5f, 100, 0))
        assertNull(RetroRuntime.pointerToView(0.5f, 0.5f, -1, -1))
    }

    // -----------------------------------------------------------------------
    // Analog mapping
    // -----------------------------------------------------------------------

    @Test
    fun `analog neutral and tiny noise map to zero`() {
        assertEquals(RetroRuntime.StickVector(0f, 0f), RetroRuntime.analogVector(0f, 0f))
        assertEquals(RetroRuntime.StickVector(0f, 0f), RetroRuntime.analogVector(Float.NaN, Float.NaN))
        // Only the broken axis is neutralised; the healthy axis still passes.
        assertEquals(RetroRuntime.StickVector(0f, 0.5f), RetroRuntime.analogVector(Float.NaN, 0.5f))
        assertEquals(RetroRuntime.StickVector(0.5f, 0f), RetroRuntime.analogVector(0.5f, Float.NaN))
        // Single-axis jitter inside the dead zone.
        assertEquals(RetroRuntime.StickVector(0f, 0f), RetroRuntime.analogVector(0.05f, 0f))
        assertEquals(RetroRuntime.StickVector(0f, 0f), RetroRuntime.analogVector(0f, -0.05f))
        // Radial dead zone: 0.05,0.05 has magnitude ~0.0707 <= 0.08.
        assertEquals(RetroRuntime.StickVector(0f, 0f), RetroRuntime.analogVector(0.05f, 0.05f))
    }

    @Test
    fun `analog clamps to unit range and passes responsive values through`() {
        val full = RetroRuntime.analogVector(1f, -1f)
        assertEquals(1f, full.x, 0.0001f)
        assertEquals(-1f, full.y, 0.0001f)

        val over = RetroRuntime.analogVector(3.5f, -7f)
        assertEquals(1f, over.x, 0.0001f)
        assertEquals(-1f, over.y, 0.0001f)

        val inf = RetroRuntime.analogVector(Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY)
        assertEquals(-1f, inf.x, 0.0001f)
        assertEquals(1f, inf.y, 0.0001f)

        // Just past the radial dead zone (magnitude ~0.099) is left untouched.
        val small = RetroRuntime.analogVector(0.07f, 0.07f)
        assertEquals(0.07f, small.x, 0.0001f)
        assertEquals(0.07f, small.y, 0.0001f)

        val tilt = RetroRuntime.analogVector(0.9f, -0.5f)
        assertEquals(0.9f, tilt.x, 0.0001f)
        assertEquals(-0.5f, tilt.y, 0.0001f)
    }

    // -----------------------------------------------------------------------
    // Pad buttons and libretrodroid constants
    // -----------------------------------------------------------------------

    @Test
    fun `pad buttons map to the expected android key codes`() {
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, RetroRuntime.keyCodeFor(GbaPadButton.UP))
        assertEquals(KeyEvent.KEYCODE_DPAD_DOWN, RetroRuntime.keyCodeFor(GbaPadButton.DOWN))
        assertEquals(KeyEvent.KEYCODE_DPAD_LEFT, RetroRuntime.keyCodeFor(GbaPadButton.LEFT))
        assertEquals(KeyEvent.KEYCODE_DPAD_RIGHT, RetroRuntime.keyCodeFor(GbaPadButton.RIGHT))
        assertEquals(KeyEvent.KEYCODE_BUTTON_A, RetroRuntime.keyCodeFor(GbaPadButton.A))
        assertEquals(KeyEvent.KEYCODE_BUTTON_B, RetroRuntime.keyCodeFor(GbaPadButton.B))
        assertEquals(KeyEvent.KEYCODE_BUTTON_X, RetroRuntime.keyCodeFor(GbaPadButton.X))
        assertEquals(KeyEvent.KEYCODE_BUTTON_Y, RetroRuntime.keyCodeFor(GbaPadButton.Y))
        assertEquals(KeyEvent.KEYCODE_BUTTON_L1, RetroRuntime.keyCodeFor(GbaPadButton.L))
        assertEquals(KeyEvent.KEYCODE_BUTTON_R1, RetroRuntime.keyCodeFor(GbaPadButton.R))
        assertEquals(KeyEvent.KEYCODE_BUTTON_L2, RetroRuntime.keyCodeFor(GbaPadButton.L2))
        assertEquals(KeyEvent.KEYCODE_BUTTON_R2, RetroRuntime.keyCodeFor(GbaPadButton.R2))
        assertEquals(KeyEvent.KEYCODE_BUTTON_THUMBL, RetroRuntime.keyCodeFor(GbaPadButton.L3))
        assertEquals(KeyEvent.KEYCODE_BUTTON_THUMBR, RetroRuntime.keyCodeFor(GbaPadButton.R3))
        assertEquals(KeyEvent.KEYCODE_BUTTON_START, RetroRuntime.keyCodeFor(GbaPadButton.START))
        assertEquals(KeyEvent.KEYCODE_BUTTON_SELECT, RetroRuntime.keyCodeFor(GbaPadButton.SELECT))
        assertEquals(KeyEvent.KEYCODE_BUTTON_MODE, RetroRuntime.keyCodeFor(GbaPadButton.HOME))
    }

    @Test
    fun `every pad button has a mapping and the original buttons keep theirs`() {
        GbaPadButton.entries.forEach { button ->
            assertNotNull("Missing key code for $button", RetroRuntime.keyCodeFor(button))
        }
        // Existing GBA deck layout must stay identical.
        assertEquals(96, RetroRuntime.keyCodeFor(GbaPadButton.A))
        assertEquals(97, RetroRuntime.keyCodeFor(GbaPadButton.B))
        assertEquals(102, RetroRuntime.keyCodeFor(GbaPadButton.L))
        assertEquals(103, RetroRuntime.keyCodeFor(GbaPadButton.R))
    }

    @Test
    fun `motion source constants match libretrodroid`() {
        assertEquals(GLRetroView.MOTION_SOURCE_DPAD, RetroRuntime.MOTION_SOURCE_DPAD)
        assertEquals(GLRetroView.MOTION_SOURCE_ANALOG_LEFT, RetroRuntime.MOTION_SOURCE_ANALOG_LEFT)
        assertEquals(GLRetroView.MOTION_SOURCE_ANALOG_RIGHT, RetroRuntime.MOTION_SOURCE_ANALOG_RIGHT)
    }
}
