package com.huabi.lens.ui.emulator

import android.view.KeyEvent

/**
 * Pure mapping helpers shared by the multi-system emulator activity and its
 * JVM tests. Nothing here touches the GL surface, LibretroDroid, resources or
 * disk, so the coordinate, axis and key rules stay testable without an Android
 * runtime.
 */
object RetroRuntime {
    /**
     * Small radial dead zone applied to analog sticks before they reach the
     * core. Screen sticks and physical gamepads both jitter around neutral.
     */
    const val ANALOG_DEADZONE = 0.08f

    /** Mirror of GLRetroView.MOTION_SOURCE_* (compile-time constants there). */
    const val MOTION_SOURCE_DPAD = 0
    const val MOTION_SOURCE_ANALOG_LEFT = 1
    const val MOTION_SOURCE_ANALOG_RIGHT = 2

    /** A point in GLRetroView pixel coordinates. */
    data class ViewPoint(val x: Float, val y: Float)

    /** A clamped analog stick reading in -1..1. */
    data class StickVector(val x: Float, val y: Float)

    /**
     * Maps a normalized frame coordinate (0..1, origin at the top-left of the
     * emulated picture) onto the view-pixel coordinate that
     * `GLRetroView.onTouchEvent` expects.
     *
     * libretrodroid converts view pixels into libretro's -1..1 touch space with
     * `2 * px / width - 1` (and the same for y) and clamps the result, so
     * `x = width` lands exactly on the right edge and `y = height` on the
     * bottom edge. Returns null when the view has no size yet or the input is
     * NaN, so callers can simply skip the event instead of sending garbage.
     */
    fun pointerToView(nx: Float, ny: Float, viewWidth: Int, viewHeight: Int): ViewPoint? {
        if (viewWidth <= 0 || viewHeight <= 0) return null
        if (nx.isNaN() || ny.isNaN()) return null
        val clampedX = nx.coerceIn(0f, 1f)
        val clampedY = ny.coerceIn(0f, 1f)
        return ViewPoint(clampedX * viewWidth, clampedY * viewHeight)
    }

    /**
     * Clamps raw analog axes to -1..1, turns NaN into neutral and zeroes stick
     * noise inside [ANALOG_DEADZONE]. Values outside the dead zone are passed
     * through unchanged (no rescaling) so full deflection still reaches 1.0
     * and small deliberate tilts stay responsive.
     */
    fun analogVector(x: Float, y: Float): StickVector {
        val cx = if (x.isNaN()) 0f else x.coerceIn(-1f, 1f)
        val cy = if (y.isNaN()) 0f else y.coerceIn(-1f, 1f)
        if (cx == 0f && cy == 0f) return StickVector(0f, 0f)
        val magnitude = kotlin.math.sqrt(cx * cx + cy * cy)
        if (magnitude <= ANALOG_DEADZONE) return StickVector(0f, 0f)
        return StickVector(cx, cy)
    }

    /**
     * Android key code sent to `GLRetroView.sendKeyEvent` for each pad button.
     * Returns null for an unknown future button instead of guessing.
     */
    fun keyCodeFor(button: GbaPadButton): Int? = when (button) {
        GbaPadButton.UP -> KeyEvent.KEYCODE_DPAD_UP
        GbaPadButton.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
        GbaPadButton.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
        GbaPadButton.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
        GbaPadButton.A -> KeyEvent.KEYCODE_BUTTON_A
        GbaPadButton.B -> KeyEvent.KEYCODE_BUTTON_B
        GbaPadButton.X -> KeyEvent.KEYCODE_BUTTON_X
        GbaPadButton.Y -> KeyEvent.KEYCODE_BUTTON_Y
        GbaPadButton.L -> KeyEvent.KEYCODE_BUTTON_L1
        GbaPadButton.R -> KeyEvent.KEYCODE_BUTTON_R1
        GbaPadButton.L2 -> KeyEvent.KEYCODE_BUTTON_L2
        GbaPadButton.R2 -> KeyEvent.KEYCODE_BUTTON_R2
        GbaPadButton.L3 -> KeyEvent.KEYCODE_BUTTON_THUMBL
        GbaPadButton.R3 -> KeyEvent.KEYCODE_BUTTON_THUMBR
        GbaPadButton.START -> KeyEvent.KEYCODE_BUTTON_START
        GbaPadButton.SELECT -> KeyEvent.KEYCODE_BUTTON_SELECT
        GbaPadButton.HOME -> KeyEvent.KEYCODE_BUTTON_MODE
        else -> null
    }
}
