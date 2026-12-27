package com.huabi.lens.ui.emulator

import androidx.compose.ui.unit.dp
import com.huabi.lens.emulator.ConsoleSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM coverage of the console UI profile model: LCD aspect ratios, which
 * face buttons / shoulders / analog stick / touch toggle each console shows,
 * the GBA baseline, LCD fitting and controller-wing metrics. No Android
 * classes or Compose runtime are needed.
 */
class ConsoleUiProfileTest {

    private fun profile(system: ConsoleSystem): ConsoleUiProfile = consoleUiProfile(system)

    // -----------------------------------------------------------------------
    // LCD shapes
    // -----------------------------------------------------------------------

    @Test
    fun `each console reports its native frame aspect`() {
        assertEquals(3f / 2f, profile(ConsoleSystem.GBA).lcdAspect, 1e-4f)
        assertEquals(10f / 9f, profile(ConsoleSystem.GB).lcdAspect, 1e-4f)
        assertEquals(256f / 384f, profile(ConsoleSystem.NDS).lcdAspect, 1e-4f)
        assertEquals(4f / 3f, profile(ConsoleSystem.NES).lcdAspect, 1e-4f)
        assertEquals(4f / 3f, profile(ConsoleSystem.SNES).lcdAspect, 1e-4f)
        assertEquals(4f / 3f, profile(ConsoleSystem.PS1).lcdAspect, 1e-4f)
        assertEquals(480f / 272f, profile(ConsoleSystem.PSP).lcdAspect, 1e-4f)
        assertEquals(400f / 480f, profile(ConsoleSystem.N3DS).lcdAspect, 1e-4f)
        // Reference frames and stable identity for every system.
        ConsoleSystem.entries.forEach { system ->
            val p = profile(system)
            assertEquals(system, p.system)
            assertTrue(p.frameWidthPx > 0 && p.frameHeightPx > 0)
            assertTrue(p.bezelCornerDp > 0f && p.lcdCornerDp >= 0f && p.bezelLipDp > 0f)
        }
        assertEquals(240, profile(ConsoleSystem.GBA).frameWidthPx)
        assertEquals(160, profile(ConsoleSystem.GBA).frameHeightPx)
        assertEquals(256, profile(ConsoleSystem.NDS).frameWidthPx)
        assertEquals(384, profile(ConsoleSystem.NDS).frameHeightPx)
        assertEquals(400, profile(ConsoleSystem.N3DS).frameWidthPx)
        assertEquals(480, profile(ConsoleSystem.N3DS).frameHeightPx)
        assertEquals(480, profile(ConsoleSystem.PSP).frameWidthPx)
        assertEquals(272, profile(ConsoleSystem.PSP).frameHeightPx)
    }

    @Test
    fun `profile lookup returns the same immutable instance every time`() {
        ConsoleSystem.entries.forEach { system ->
            assertTrue(profile(system) === consoleUiProfile(system))
        }
    }

    // -----------------------------------------------------------------------
    // GBA baseline: must stay the original handheld deck
    // -----------------------------------------------------------------------

    @Test
    fun `GBA keeps A B L R START SELECT without X Y analog or touch`() {
        val gba = profile(ConsoleSystem.GBA)
        assertEquals(ConsoleFaceLayout.AB, gba.faceLayout)
        assertEquals(listOf(GbaPadButton.A, GbaPadButton.B), gba.visibleFaceButtons)
        assertEquals(2, gba.faceButtonCount)
        assertFalse(gba.hasX)
        assertFalse(gba.hasY)
        assertFalse(GbaPadButton.X in gba.visibleFaceButtons)
        assertFalse(GbaPadButton.Y in gba.visibleFaceButtons)
        assertTrue(gba.hasDpad)
        assertTrue(gba.hasStartSelect)
        assertTrue(gba.hasL)
        assertTrue(gba.hasR)
        assertFalse(gba.hasL2)
        assertFalse(gba.hasR2)
        assertEquals(2, gba.shoulderCount)
        assertEquals(
            listOf(
                ConsoleShoulderKey(GbaPadButton.L, ConsoleShoulderLabel.L, left = true),
                ConsoleShoulderKey(GbaPadButton.R, ConsoleShoulderLabel.R, left = false),
            ),
            gba.shoulders,
        )
        assertFalse(gba.hasAnalog)
        assertEquals(ConsoleAnalogStyle.NONE, gba.analog)
        assertFalse(gba.touchOnBottomScreen)
        assertFalse(gba.dualScreen)
        assertEquals(1f, gba.topScreenFraction, 0f)
        assertEquals(ConsoleBezelStyle.HANDHELD, gba.bezelStyle)
    }

    // -----------------------------------------------------------------------
    // Per-console controls
    // -----------------------------------------------------------------------

    @Test
    fun `Game Boy drops the shoulders and keeps the handheld shell`() {
        val gb = profile(ConsoleSystem.GB)
        assertEquals(ConsoleFaceLayout.AB, gb.faceLayout)
        assertEquals(listOf(GbaPadButton.A, GbaPadButton.B), gb.visibleFaceButtons)
        assertEquals(0, gb.shoulderCount)
        assertFalse(gb.hasL)
        assertFalse(gb.hasR)
        assertFalse(gb.hasX)
        assertFalse(gb.hasAnalog)
        assertFalse(gb.touchOnBottomScreen)
        assertFalse(gb.dualScreen)
        assertEquals(ConsoleBezelStyle.HANDHELD, gb.bezelStyle)
        assertTrue(gb.hasDpad)
        assertTrue(gb.hasStartSelect)
    }

    @Test
    fun `NES uses a two-button pad without shoulders analog or touch`() {
        val nes = profile(ConsoleSystem.NES)
        assertEquals(ConsoleFaceLayout.AB, nes.faceLayout)
        assertEquals(listOf(GbaPadButton.A, GbaPadButton.B), nes.visibleFaceButtons)
        assertEquals(0, nes.shoulderCount)
        assertFalse(nes.hasL)
        assertFalse(nes.hasR)
        assertFalse(nes.hasX)
        assertFalse(nes.hasY)
        assertFalse(nes.hasAnalog)
        assertFalse(nes.touchOnBottomScreen)
        assertFalse(nes.dualScreen)
        assertEquals(ConsoleBezelStyle.CLASSIC, nes.bezelStyle)
    }

    @Test
    fun `SNES adds the XY diamond and L R shoulders`() {
        val snes = profile(ConsoleSystem.SNES)
        assertEquals(ConsoleFaceLayout.DIAMOND, snes.faceLayout)
        assertEquals(4, snes.faceButtonCount)
        assertEquals(
            setOf(GbaPadButton.A, GbaPadButton.B, GbaPadButton.X, GbaPadButton.Y),
            snes.visibleFaceButtons.toSet(),
        )
        assertTrue(snes.hasX)
        assertTrue(snes.hasY)
        assertTrue(snes.hasL)
        assertTrue(snes.hasR)
        assertFalse(snes.hasL2)
        assertFalse(snes.hasR2)
        assertFalse(snes.hasAnalog)
        assertFalse(snes.touchOnBottomScreen)
        assertFalse(snes.dualScreen)
        assertEquals(ConsoleBezelStyle.CLASSIC, snes.bezelStyle)
    }

    @Test
    fun `NDS stacks two screens with a touch bottom half and a four-button diamond`() {
        val nds = profile(ConsoleSystem.NDS)
        // NDS has four face buttons (A/B/X/Y) as a lettered diamond.
        assertEquals(ConsoleFaceLayout.DIAMOND, nds.faceLayout)
        assertEquals(4, nds.faceButtonCount)
        assertTrue(nds.hasX)
        assertTrue(nds.hasY)
        assertTrue(nds.hasL)
        assertTrue(nds.hasR)
        assertFalse(nds.hasL2)
        assertFalse(nds.hasR2)
        assertFalse(nds.hasAnalog)
        assertTrue(nds.dualScreen)
        assertTrue(nds.touchOnBottomScreen)
        assertEquals(0.5f, nds.topScreenFraction, 0f)
        assertEquals(ConsoleBezelStyle.DUAL, nds.bezelStyle)
        assertEquals(
            listOf(GbaPadButton.L, GbaPadButton.R),
            nds.shoulders.map { it.button },
        )
        assertTrue(nds.hasDpad)
        assertTrue(nds.hasStartSelect)
    }

    @Test
    fun `PS1 uses PlayStation symbols four shoulders and a left stick`() {
        val ps1 = profile(ConsoleSystem.PS1)
        assertEquals(ConsoleFaceLayout.PLAYSTATION, ps1.faceLayout)
        assertEquals(
            setOf(GbaPadButton.A, GbaPadButton.B, GbaPadButton.X, GbaPadButton.Y),
            ps1.visibleFaceButtons.toSet(),
        )
        assertEquals(4, ps1.faceButtonCount)
        assertTrue(ps1.hasL)
        assertTrue(ps1.hasR)
        assertTrue(ps1.hasL2)
        assertTrue(ps1.hasR2)
        assertEquals(4, ps1.shoulderCount)
        // RetroPad mapping: L1 = L pad, L2 = L2 pad; R1 = R pad, R2 = R2 pad.
        assertEquals(
            listOf(
                ConsoleShoulderKey(GbaPadButton.L2, ConsoleShoulderLabel.L2, left = true),
                ConsoleShoulderKey(GbaPadButton.L, ConsoleShoulderLabel.L1, left = true),
                ConsoleShoulderKey(GbaPadButton.R, ConsoleShoulderLabel.R1, left = false),
                ConsoleShoulderKey(GbaPadButton.R2, ConsoleShoulderLabel.R2, left = false),
            ),
            ps1.shoulders,
        )
        assertEquals(
            listOf(ConsoleShoulderLabel.L2, ConsoleShoulderLabel.L1),
            ps1.leftShoulders.map { it.label },
        )
        assertEquals(
            listOf(ConsoleShoulderLabel.R1, ConsoleShoulderLabel.R2),
            ps1.rightShoulders.map { it.label },
        )
        assertTrue(ps1.hasAnalog)
        assertEquals(ConsoleAnalogStyle.STICK, ps1.analog)
        assertFalse(ps1.dualScreen)
        assertFalse(ps1.touchOnBottomScreen)
        assertTrue(ps1.hasDpad)
        assertTrue(ps1.hasStartSelect)
    }

    @Test
    fun `PSP is wide with a left analog and L R shoulders`() {
        val psp = profile(ConsoleSystem.PSP)
        assertEquals(ConsoleFaceLayout.PLAYSTATION, psp.faceLayout)
        assertEquals(4, psp.faceButtonCount)
        assertEquals(
            listOf(GbaPadButton.L, GbaPadButton.R),
            psp.shoulders.map { it.button },
        )
        assertEquals(
            listOf(ConsoleShoulderLabel.L, ConsoleShoulderLabel.R),
            psp.shoulders.map { it.label },
        )
        assertFalse(psp.hasL2)
        assertFalse(psp.hasR2)
        assertTrue(psp.hasAnalog)
        assertEquals(ConsoleAnalogStyle.NUB, psp.analog)
        assertFalse(psp.dualScreen)
        assertFalse(psp.touchOnBottomScreen)
        assertEquals(ConsoleBezelStyle.WIDE, psp.bezelStyle)
        // Wide screen: wider than tall even when the budget is square.
        val frame = fitConsoleLcd(psp, 1000.dp, 1000.dp)
        assertTrue(frame.width > frame.height)
    }

    @Test
    fun `N3DS adds a circle pad ZL ZR and touch bottom half`() {
        val n3ds = profile(ConsoleSystem.N3DS)
        assertEquals(ConsoleFaceLayout.DIAMOND, n3ds.faceLayout)
        assertEquals(4, n3ds.faceButtonCount)
        assertTrue(n3ds.hasX)
        assertTrue(n3ds.hasY)
        assertEquals(
            listOf(
                ConsoleShoulderKey(GbaPadButton.L2, ConsoleShoulderLabel.ZL, left = true),
                ConsoleShoulderKey(GbaPadButton.L, ConsoleShoulderLabel.L, left = true),
                ConsoleShoulderKey(GbaPadButton.R, ConsoleShoulderLabel.R, left = false),
                ConsoleShoulderKey(GbaPadButton.R2, ConsoleShoulderLabel.ZR, left = false),
            ),
            n3ds.shoulders,
        )
        // ZL / ZR map onto the L2 / R2 pad buttons.
        assertTrue(n3ds.hasL)
        assertTrue(n3ds.hasR)
        assertTrue(n3ds.hasL2)
        assertTrue(n3ds.hasR2)
        assertTrue(n3ds.hasAnalog)
        assertEquals(ConsoleAnalogStyle.CIRCLE_PAD, n3ds.analog)
        assertTrue(n3ds.dualScreen)
        assertTrue(n3ds.touchOnBottomScreen)
        assertEquals(0.5f, n3ds.topScreenFraction, 0f)
        assertEquals(ConsoleBezelStyle.DUAL, n3ds.bezelStyle)
    }

    @Test
    fun `only dual-screen profiles expose the touch toggle`() {
        val touchSystems = ConsoleSystem.entries.filter { profile(it).touchOnBottomScreen }
        assertEquals(listOf(ConsoleSystem.NDS, ConsoleSystem.N3DS), touchSystems)
        val dualSystems = ConsoleSystem.entries.filter { profile(it).dualScreen }
        assertEquals(listOf(ConsoleSystem.NDS, ConsoleSystem.N3DS), dualSystems)
    }

    @Test
    fun `only PS1 PSP and N3DS profiles render the analog stick`() {
        val analogSystems = ConsoleSystem.entries.filter { profile(it).hasAnalog }
        assertEquals(listOf(ConsoleSystem.PS1, ConsoleSystem.PSP, ConsoleSystem.N3DS), analogSystems)
        // Every non-GBA profile still has the D-pad, Start and Select.
        ConsoleSystem.entries.forEach { system ->
            val p = profile(system)
            assertTrue(p.hasDpad)
            assertTrue(p.hasStartSelect)
            assertTrue(GbaPadButton.A in p.visibleFaceButtons)
            assertTrue(GbaPadButton.B in p.visibleFaceButtons)
        }
    }

    @Test
    fun `X and Y only appear on four-button face layouts`() {
        ConsoleSystem.entries.forEach { system ->
            val p = profile(system)
            val fourButton = p.faceLayout != ConsoleFaceLayout.AB
            assertEquals(system.name, fourButton, p.hasX)
            assertEquals(system.name, fourButton, p.hasY)
            assertEquals(system.name, fourButton, GbaPadButton.X in p.visibleFaceButtons)
            assertEquals(system.name, fourButton, GbaPadButton.Y in p.visibleFaceButtons)
        }
    }

    // -----------------------------------------------------------------------
    // LCD fit
    // -----------------------------------------------------------------------

    @Test
    fun `fitConsoleLcd keeps the aspect inside the width and height budget`() {
        val budgets = listOf(
            280.dp to 240.dp,
            220.dp to 320.dp,
            160.dp to 96.dp,
            600.dp to 420.dp,
            700.dp to 700.dp,
        )
        ConsoleSystem.entries.forEach { system ->
            val p = profile(system)
            budgets.forEach { (maxWidth, maxHeight) ->
                val frame = fitConsoleLcd(p, maxWidth, maxHeight)
                val label = "$system ${maxWidth}x$maxHeight"
                assertTrue(label, frame.width > 0.dp)
                assertTrue(label, frame.height > 0.dp)
                assertTrue(label, frame.width <= maxWidth + 0.01.dp)
                assertTrue(label, frame.height <= maxHeight + 0.01.dp)
                assertEquals(label, p.lcdAspect, frame.width.value / frame.height.value, 1e-3f)
            }
        }
        // Degenerate budgets never produce a negative size.
        ConsoleSystem.entries.forEach { system ->
            val empty = fitConsoleLcd(profile(system), 0.dp, 100.dp)
            assertEquals(0.dp, empty.width)
            assertEquals(0.dp, empty.height)
            val noHeight = fitConsoleLcd(profile(system), 200.dp, 0.dp)
            assertEquals(0.dp, noHeight.width)
            assertEquals(0.dp, noHeight.height)
        }
    }

    @Test
    fun `tall dual-screen frames are limited by height while wide PSP fills width`() {
        val nds = fitConsoleLcd(profile(ConsoleSystem.NDS), 300.dp, 300.dp)
        // 2:3 frame hits the 300dp height budget: width is 200dp.
        assertEquals(200f, nds.width.value, 0.01f)
        assertEquals(300f, nds.height.value, 0.01f)
        val n3ds = fitConsoleLcd(profile(ConsoleSystem.N3DS), 300.dp, 300.dp)
        // 5:6 frame hits the height budget: width is 250dp.
        assertEquals(250f, n3ds.width.value, 0.01f)
        assertEquals(300f, n3ds.height.value, 0.01f)
        val psp = fitConsoleLcd(profile(ConsoleSystem.PSP), 300.dp, 400.dp)
        // 480:272 frame hits the width limit: height is 170dp.
        assertEquals(300f, psp.width.value, 0.01f)
        assertEquals(170f, psp.height.value, 0.2f)
        // GB is nearly square: width-limited on phones.
        val gb = fitConsoleLcd(profile(ConsoleSystem.GB), 240.dp, 400.dp)
        assertEquals(240f, gb.width.value, 0.01f)
        assertEquals(216f, gb.height.value, 0.05f)
    }

    // -----------------------------------------------------------------------
    // Deck reserve and wing metrics
    // -----------------------------------------------------------------------

    @Test
    fun `deck height reserve matches the GBA reference and grows for bigger decks`() {
        val gba = profile(ConsoleSystem.GBA)
        assertEquals(300.dp, consoleDeckHeight(gba, compact = true))
        assertEquals(352.dp, consoleDeckHeight(gba, compact = false))
        val gb = profile(ConsoleSystem.GB)
        val nes = profile(ConsoleSystem.NES)
        // No shoulder row: deck is shorter than GBA.
        assertTrue(consoleDeckHeight(gb, true) < consoleDeckHeight(gba, true))
        assertEquals(consoleDeckHeight(gb, true), consoleDeckHeight(nes, true))
        val ps1 = profile(ConsoleSystem.PS1)
        val n3ds = profile(ConsoleSystem.N3DS)
        // Analog stick row is taller than the plain Start/Select pill row.
        assertTrue(consoleDeckHeight(ps1, true) > consoleDeckHeight(gba, true))
        assertEquals(consoleDeckHeight(ps1, true), consoleDeckHeight(n3ds, true))
        assertEquals(consoleDeckHeight(ps1, false), consoleDeckHeight(n3ds, false))
        // NDS folds Start/Select into its shoulder row, so its deck is shorter.
        val nds = profile(ConsoleSystem.NDS)
        assertEquals(254.dp, consoleDeckHeight(nds, compact = true))
        assertEquals(300.dp, consoleDeckHeight(nds, compact = false))
        assertTrue(consoleDeckHeight(nds, true) < consoleDeckHeight(gba, true))
        // Every profile needs a sensible amount of deck space in both sizes.
        ConsoleSystem.entries.forEach { system ->
            val compact = consoleDeckHeight(profile(system), compact = true)
            val roomy = consoleDeckHeight(profile(system), compact = false)
            assertTrue(system.name, compact > 200.dp && compact < 360.dp)
            assertTrue(system.name, roomy > compact && roomy < 420.dp)
        }
    }

    @Test
    fun `wing metrics keep every key inside the wing for short and tall tablets`() {
        val manySystems = ConsoleSystem.entries
        listOf(122.dp, 150.dp, 200.dp).forEach { keyWidth ->
            listOf(340.dp, 360.dp, 420.dp, 520.dp, 640.dp, 820.dp).forEach { available ->
                manySystems.forEach { system ->
                    val p = profile(system)
                    val label = "$system $keyWidth $available"
                    val left = consoleLeftWingMetrics(p, keyWidth, available)
                    val leftTotal = left.frameVerticalPadding + left.frameVerticalPadding +
                        (if (p.leftShoulders.isNotEmpty()) left.shoulderHeight + left.spacer else 0.dp) +
                        left.padSize + left.spacer +
                        (if (p.hasAnalog) left.analogSize + left.spacer else 0.dp) +
                        left.pillHeight + left.smallSpacer + left.quickHeight
                    assertTrue("left $label total=$leftTotal", leftTotal <= available + 0.01.dp)
                    assertTrue("left $label pad", left.padSize >= 80.dp)
                    if (p.hasAnalog) {
                        assertTrue("left $label analog", left.analogSize >= 52.dp)
                        assertTrue("left $label analog max", left.analogSize <= left.padSize * 1.2f)
                    } else {
                        assertEquals(0.dp, left.analogSize)
                    }
                    val right = consoleRightWingMetrics(p, keyWidth, available)
                    val rightTotal = right.frameVerticalPadding + right.frameVerticalPadding +
                        (if (p.rightShoulders.isNotEmpty()) right.shoulderHeight + right.spacer else 0.dp) +
                        right.clusterSize + right.spacer + right.lookUpHeight + right.smallSpacer + right.quickHeight
                    assertTrue("right $label total=$rightTotal", rightTotal <= available + 0.01.dp)
                    assertTrue("right $label cluster", right.clusterSize >= 80.dp)
                }
            }
        }
    }

    @Test
    fun `GBA wing keeps the comfortable metrics when there is room`() {
        val gba = profile(ConsoleSystem.GBA)
        val left = consoleLeftWingMetrics(gba, 122.dp, 400.dp)
        assertFalse(left.dense)
        assertEquals(122.dp, left.padSize)
        assertEquals(52.dp, left.shoulderHeight)
        assertEquals(48.dp, left.pillHeight)
        assertEquals(50.dp, left.quickHeight)
        assertEquals(14.dp, left.frameVerticalPadding)
        assertEquals(0.dp, left.analogSize)
        val right = consoleRightWingMetrics(gba, 122.dp, 400.dp)
        assertFalse(right.dense)
        assertEquals(122.dp, right.clusterSize)
        assertEquals(48.dp, right.lookUpHeight)
        // A short wing switches to dense spacing instead of clipping keys.
        val tight = consoleLeftWingMetrics(gba, 122.dp, 280.dp)
        assertTrue(tight.dense)
        assertTrue(tight.padSize < 122.dp)
        assertTrue(tight.padSize >= 80.dp)
    }
}
