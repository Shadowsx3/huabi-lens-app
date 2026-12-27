package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Pure JVM tests for [TranslationStyleResolver] and [TranslationStyleFit]:
 * colour/contrast/style decisions and the text-fitting / line-break /
 * overflow-fallback math behind [TranslationOverlayStyleMode.EMBEDDED].
 * Deliberately runs without Robolectric: neither helper touches Android
 * framework types, so the decisions are pinned directly.
 */
class AutoTranslateStyleTest {

    private val r = TranslationStyleResolver

    private fun rgb(red: Int, green: Int, blue: Int) = r.rgb(red, green, blue)

    private fun minChannel(color: Int) = minOf(r.red(color), r.green(color), r.blue(color))

    private fun maxChannel(color: Int) = maxOf(r.red(color), r.green(color), r.blue(color))

    // ── Contrast math ─────────────────────────────────────────────────────

    @Test
    fun contrastRatio_extremesAndKnownAnchors() {
        assertEquals(21f, r.contrastRatio(r.BLACK, r.WHITE), 0.01f)
        assertEquals(1f, r.contrastRatio(rgb(42, 99, 170), rgb(42, 99, 170)), 0.0001f)
        // WCAG reference: #767676 on white is 4.54:1.
        assertEquals(4.54f, r.contrastRatio(rgb(118, 118, 118), r.WHITE), 0.02f)
        // Symmetric.
        assertEquals(
            r.contrastRatio(r.BLACK, r.WHITE),
            r.contrastRatio(r.WHITE, r.BLACK),
            0.0001f,
        )
    }

    @Test
    fun mix_endpointsClamp_andMidpointIsBalanced() {
        assertEquals(r.BLACK, r.mix(r.BLACK, r.WHITE, 0f))
        assertEquals(r.WHITE, r.mix(r.BLACK, r.WHITE, 1f))
        assertEquals(r.BLACK, r.mix(r.BLACK, r.WHITE, -3f))
        assertEquals(r.WHITE, r.mix(r.BLACK, r.WHITE, 4f))
        val mid = r.mix(r.BLACK, r.WHITE, 0.5f)
        assertTrue(abs(r.red(mid) - 128) <= 1)
        assertEquals(r.red(mid), r.green(mid))
        assertEquals(r.green(mid), r.blue(mid))
    }

    @Test
    fun channels_roundTrip() {
        val c = rgb(12, 250, 77)
        assertEquals(12, r.red(c))
        assertEquals(250, r.green(c))
        assertEquals(77, r.blue(c))
        assertEquals(255, r.alpha(c))
        // Out-of-range channels are clamped rather than wrapping into a neon value.
        assertEquals(rgb(0, 255, 0), rgb(-20, 999, 0))
    }

    // ── Readable sampled ink is preserved ─────────────────────────────────

    @Test
    fun readableInk_isKeptUnchanged() {
        val bg = rgb(18, 22, 34)
        val ink = rgb(238, 236, 228)
        val style = r.resolve(bg, ink)
        assertEquals(bg, style.background)
        assertEquals(ink, style.ink)
        assertTrue(style.sampledInkKept)
        assertFalse(style.backgroundAdjusted)
        assertTrue(style.contrastRatio >= r.TARGET_CONTRAST)
    }

    @Test
    fun readableColouredInk_isKept() {
        val bg = rgb(8, 10, 16)
        val ink = rgb(255, 196, 46)
        val style = r.resolve(bg, ink)
        assertEquals(ink, style.ink)
        assertEquals(bg, style.background)
        assertTrue(style.sampledInkKept)
        assertTrue(style.contrastRatio >= r.TARGET_CONTRAST)
    }

    @Test
    fun translucentInputsResolveToOpaqueStyle() {
        val style = r.resolve(0x64102030, 0x33FFFFFF)
        assertEquals(255, r.alpha(style.background))
        assertEquals(255, r.alpha(style.ink))
        assertEquals(255, r.alpha(style.outline))
        assertTrue(style.contrastRatio >= r.TARGET_CONTRAST)
    }

    // ── Low-contrast ink is repaired without abandoning the palette ───────

    @Test
    fun lowContrastLighterInk_isPushedLighter_keepingBackground() {
        val bg = rgb(30, 30, 30)
        val ink = rgb(100, 100, 100)
        val style = r.resolve(bg, ink)
        assertEquals("background stays the sampled plate", bg, style.background)
        assertFalse(style.backgroundAdjusted)
        assertFalse(style.sampledInkKept)
        assertTrue(style.contrastRatio >= r.TARGET_CONTRAST)
        assertTrue(r.relativeLuminance(style.ink) > r.relativeLuminance(ink))
        // Still neutral: the sampled hue is kept while contrast is gained.
        assertEquals(r.red(style.ink), r.green(style.ink))
        assertEquals(r.green(style.ink), r.blue(style.ink))
        assertTrue("kept a hint of the sampled ink instead of jumping to pure white", r.red(style.ink) < 255)
    }

    @Test
    fun lowContrastDarkerInk_isPushedDarker_keepingBackground() {
        val bg = rgb(235, 235, 235)
        val ink = rgb(170, 170, 170)
        val style = r.resolve(bg, ink)
        assertEquals(bg, style.background)
        assertFalse(style.backgroundAdjusted)
        assertTrue(style.contrastRatio >= r.TARGET_CONTRAST)
        assertTrue(r.relativeLuminance(style.ink) < r.relativeLuminance(ink))
        assertEquals(r.red(style.ink), r.blue(style.ink))
        assertTrue("kept a hint of the sampled ink instead of jumping to pure black", r.red(style.ink) > 0)
    }

    @Test
    fun whiteInkOnMidBackground_keepsLightPolarity_andDarkensBackground() {
        val bg = rgb(120, 120, 120)
        val ink = rgb(250, 250, 250)
        val style = r.resolve(bg, ink)
        assertTrue("ink stays light", r.relativeLuminance(style.ink) >= 0.5)
        assertNotEquals(bg, style.background)
        assertTrue(
            "background moves away from the light ink",
            r.relativeLuminance(style.background) < r.relativeLuminance(bg),
        )
        assertTrue(style.backgroundAdjusted)
        assertTrue(style.contrastRatio >= r.TARGET_CONTRAST)
        // Hue is neutral on both sides of the move.
        assertEquals(r.red(style.background), r.green(style.background))
        assertEquals(r.green(style.background), r.blue(style.background))
    }

    @Test
    fun darkInkOnMidBackground_keepsDarkPolarity_andLightensBackground() {
        val bg = rgb(100, 100, 100)
        val ink = r.BLACK
        val style = r.resolve(bg, ink)
        assertEquals("ink stays at its dark pole", ink, style.ink)
        assertTrue("ink stays dark", r.relativeLuminance(style.ink) < 0.5)
        assertTrue(
            "background moves away from the dark ink",
            r.relativeLuminance(style.background) > r.relativeLuminance(bg),
        )
        assertTrue(style.backgroundAdjusted)
        assertTrue(style.contrastRatio >= r.TARGET_CONTRAST)
        // Hue is neutral on both sides of the move.
        assertEquals(r.red(style.background), r.green(style.background))
        assertEquals(r.green(style.background), r.blue(style.background))
    }

    // ── No-signal fallback: soft neutral, never neon ───────────────────────

    @Test
    fun noSignalInk_onDarkBackground_getsSoftNeutralLightInk() {
        val bg = rgb(24, 42, 68)
        val style = r.resolve(bg, bg)
        assertEquals(bg, style.background)
        assertFalse(style.sampledInkKept)
        assertTrue(style.contrastRatio >= r.TARGET_CONTRAST)
        assertTrue(r.relativeLuminance(style.ink) > 0.5)
        assertTrue("near white, not grey mid-tone: ${minChannel(style.ink)}", minChannel(style.ink) >= 210)
        assertTrue("low chroma", maxChannel(style.ink) - minChannel(style.ink) <= 40)
        assertTrue("tinted by the background, not pure white", minChannel(style.ink) < 255)
    }

    @Test
    fun noSignalInk_onLightBackground_getsSoftNeutralDarkInk() {
        val bg = rgb(246, 240, 224)
        val style = r.resolve(bg, bg)
        assertEquals(bg, style.background)
        assertFalse(style.sampledInkKept)
        assertTrue(style.contrastRatio >= r.TARGET_CONTRAST)
        assertTrue(r.relativeLuminance(style.ink) < 0.1)
        assertTrue("near black: ${maxChannel(style.ink)}", maxChannel(style.ink) <= 45)
        assertTrue("tinted by the background, not pure black", maxChannel(style.ink) > 0)
    }

    @Test
    fun noSignalInk_onSaturatedBackground_avoidsNeonFallback() {
        val bg = rgb(40, 200, 60)
        val style = r.resolve(bg, bg)
        assertEquals(bg, style.background)
        assertTrue(style.contrastRatio >= r.TARGET_CONTRAST)
        // The readable neutral of a bright saturated plate is a near-black
        // tinted by the plate, not a saturated colour.
        assertTrue("dark neutral wins on a bright plate: ${maxChannel(style.ink)}", maxChannel(style.ink) <= 40)
    }

    @Test
    fun outlineFollowsBackgroundPolarity_notInvertedInk() {
        val dark = r.resolve(rgb(20, 24, 30), r.WHITE)
        assertTrue(r.relativeLuminance(dark.outline) < r.relativeLuminance(dark.background))
        val light = r.resolve(rgb(240, 236, 226), rgb(30, 30, 30))
        assertTrue(r.relativeLuminance(light.outline) > r.relativeLuminance(light.background))
        assertEquals(255, r.alpha(dark.outline))
        assertEquals(255, r.alpha(light.outline))
    }

    // ── Window-alpha compensation ─────────────────────────────────────────

    @Test
    fun boostContrast_pushesBackgroundAwayFromInk_keepingHueAndCap() {
        val bg = rgb(100, 100, 100)
        val ink = r.WHITE
        val plain = r.resolve(bg, ink)
        assertEquals("plain resolve leaves a readable plate alone", bg, plain.background)
        assertEquals(ink, plain.ink)
        assertFalse(plain.backgroundAdjusted)

        val boosted = r.resolve(bg, ink, boostContrast = true)
        assertEquals(ink, boosted.ink)
        assertTrue(boosted.backgroundAdjusted)
        assertTrue(boosted.contrastRatio >= r.BOOST_TARGET_CONTRAST - 0.01f)
        assertTrue(r.relativeLuminance(boosted.background) < r.relativeLuminance(bg))
        // Capped shift: never darker than (1 - MAX_BOOST_MIX) of the sampled channel.
        val floor = (100 * (1f - r.MAX_BOOST_MIX)).toInt()
        assertTrue("shift capped: ${r.red(boosted.background)} >= $floor", r.red(boosted.background) >= floor)
        assertEquals(r.red(boosted.background), r.green(boosted.background))
        assertEquals(r.green(boosted.background), r.blue(boosted.background))
    }

    @Test
    fun boostContrast_leavesAlreadyHighContrastBoxUnchanged() {
        val bg = rgb(10, 10, 10)
        val style = r.resolve(bg, r.WHITE, boostContrast = true)
        assertEquals(bg, style.background)
        assertFalse(style.backgroundAdjusted)
        assertTrue(style.contrastRatio >= r.BOOST_TARGET_CONTRAST)
    }

    @Test
    fun everySampledPair_resolvesToReadableOpaqueStyle() {
        val backgrounds = listOf(
            r.BLACK, r.WHITE,
            rgb(128, 128, 128), rgb(118, 118, 118),
            rgb(255, 0, 0), rgb(0, 255, 0), rgb(0, 0, 255),
            rgb(255, 255, 0), rgb(0, 255, 255), rgb(255, 0, 255),
            rgb(64, 128, 192), rgb(192, 128, 64),
            rgb(240, 240, 240), rgb(20, 20, 20),
            rgb(140, 90, 40), rgb(90, 140, 40),
        )
        val inks = listOf(
            r.BLACK, r.WHITE, rgb(128, 128, 128), rgb(200, 200, 200), rgb(60, 60, 60),
            rgb(255, 255, 0), rgb(0, 255, 0), rgb(0, 200, 255), rgb(255, 120, 0), rgb(120, 0, 255),
        )
        for (bg in backgrounds) {
            for (ink in inks) {
                for (boost in booleanArrayOf(false, true)) {
                    val style = r.resolve(bg, ink, boostContrast = boost)
                    val label = "bg=${Integer.toHexString(bg)} ink=${Integer.toHexString(ink)} boost=$boost"
                    assertTrue(
                        "$label contrast=${style.contrastRatio}",
                        style.contrastRatio >= r.TARGET_CONTRAST - 0.01f,
                    )
                    assertEquals("$label bg opaque", 255, r.alpha(style.background))
                    assertEquals("$label ink opaque", 255, r.alpha(style.ink))
                    assertEquals("$label outline opaque", 255, r.alpha(style.outline))
                }
            }
        }
    }
}
