package com.huabi.lens.ui.retro

import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log2

/**
 * Pure checks for the shared retro UI polish helpers: Thai stacked-mark
 * typography, font-scale layout decisions and the voice page speed label.
 */
class RetroUiPolishTest {

    // ── RetroTypography ──────────────────────────────────────────────────

    @Test fun `line height is unchanged for scripts with flat marks`() {
        assertEquals(19f, RetroTypography.lineHeightSp(13f, 19f, thai = false), 0.001f)
        assertEquals(15f, RetroTypography.lineHeightSp(12f, 15f, thai = false), 0.001f)
    }

    @Test fun `Thai line height leaves room for vowels and tone marks above and below`() {
        // 13sp at the design's 19sp line height is too tight for stacked
        // Thai marks: 13 * 1.55 = 20.15sp.
        assertEquals(20.15f, RetroTypography.lineHeightSp(13f, 19f, thai = true), 0.001f)
        assertEquals(18.6f, RetroTypography.lineHeightSp(12f, 15f, thai = true), 0.001f)
        // A design line height already roomier than the floor is kept.
        assertEquals(30f, RetroTypography.lineHeightSp(13f, 30f, thai = true), 0.001f)
    }

    @Test fun `Thai text steps heavy weights down to SemiBold`() {
        assertEquals(FontWeight.SemiBold, RetroTypography.weight(FontWeight.ExtraBold, thai = true))
        assertEquals(FontWeight.SemiBold, RetroTypography.weight(FontWeight.Bold, thai = true))
        assertEquals(FontWeight.SemiBold, RetroTypography.weight(FontWeight.Black, thai = true))
        assertEquals(FontWeight.Medium, RetroTypography.weight(FontWeight.Medium, thai = true))
        assertEquals(FontWeight.ExtraBold, RetroTypography.weight(FontWeight.ExtraBold, thai = false))
        assertEquals(FontWeight.Bold, RetroTypography.weight(FontWeight.Bold, thai = false))
    }

    @Test fun `Thai title tracking is tightened, other scripts keep design tracking`() {
        assertEquals(0.2f, RetroTypography.titleLetterSpacingSp(1.0f, thai = true), 0.001f)
        assertEquals(0.1f, RetroTypography.titleLetterSpacingSp(0.1f, thai = true), 0.001f)
        assertEquals(1.0f, RetroTypography.titleLetterSpacingSp(1.0f, thai = false), 0.001f)
    }

    @Test fun `paired action buttons stay side by side until the font scale is large`() {
        assertFalse(RetroTypography.stackPairedButtons(1.0f))
        assertFalse(RetroTypography.stackPairedButtons(1.29f))
        assertTrue(RetroTypography.stackPairedButtons(1.3f))
        assertTrue(RetroTypography.stackPairedButtons(2.0f))
    }

    // ── TtsVoiceUiLogic ──────────────────────────────────────────────────

    @Test fun `speed label covers the slider endpoints and 1x centre`() {
        assertEquals("0.5x", TtsVoiceUiLogic.speedRateLabel(-1f))
        assertEquals("1x", TtsVoiceUiLogic.speedRateLabel(0f))
        assertEquals("2x", TtsVoiceUiLogic.speedRateLabel(1f))
    }

    @Test fun `speed label names the 1_5x detents`() {
        assertEquals("1.5x", TtsVoiceUiLogic.speedRateLabel(log2(1.5f)))
        // Half of 1.5x is 0.667x, rounded to one decimal for the short label.
        assertEquals("0.7x", TtsVoiceUiLogic.speedRateLabel(log2(1f / 1.5f)))
    }

    @Test fun `speed label clamps out-of-range positions and survives bad input`() {
        assertEquals("0.5x", TtsVoiceUiLogic.speedRateLabel(-5f))
        assertEquals("2x", TtsVoiceUiLogic.speedRateLabel(5f))
        assertEquals("1x", TtsVoiceUiLogic.speedRateLabel(Float.NaN))
        assertEquals("1x", TtsVoiceUiLogic.speedRateLabel(Float.POSITIVE_INFINITY))
    }
}
