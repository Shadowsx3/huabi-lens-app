package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure checks for the shared TTS speed slider math and detent snapping. */
class TtsSpeedSectionTest {

    @Test fun `rate and slider position round trip on the log scale`() {
        assertEquals(1f, TtsSpeedSection.positionToRate(0f), 0.0001f)
        assertEquals(2f, TtsSpeedSection.positionToRate(1f), 0.0001f)
        assertEquals(0.5f, TtsSpeedSection.positionToRate(-1f), 0.0001f)
        assertEquals(0f, TtsSpeedSection.rateToPosition(1f), 0.0001f)
        assertEquals(1f, TtsSpeedSection.rateToPosition(2f), 0.0001f)
        assertEquals(-1f, TtsSpeedSection.rateToPosition(0.5f), 0.0001f)
    }

    @Test fun `positions inside the magnetic catch snap to a detent and others stay`() {
        assertEquals(0f, TtsSpeedSection.snapPosition(0.02f), 0.0001f)
        assertEquals(0f, TtsSpeedSection.snapPosition(-0.04f), 0.0001f)
        assertEquals(0.2f, TtsSpeedSection.snapPosition(0.2f), 0.0001f)
        val fast = TtsSpeedSection.rateToPosition(1.5f)
        assertEquals(fast, TtsSpeedSection.snapPosition(fast + 0.02f), 0.0001f)
        val slow = TtsSpeedSection.rateToPosition(1f / 1.5f)
        assertEquals(slow, TtsSpeedSection.snapPosition(slow - 0.02f), 0.0001f)
    }
}
