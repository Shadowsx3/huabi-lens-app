package com.huabi.lens.ui.emulator

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM coverage of the emulator screen logic: D-pad direction geometry,
 * press/tap routing tables, the derived controlsEnabled flag, panel phase and
 * palette contrast. No Android classes or Compose runtime are needed.
 */
class GbaEmulatorUiLogicTest {

    private val readyState = GbaEmulatorUiState(title = "Test", ready = true)

    // -----------------------------------------------------------------------
    // D-pad geometry
    // -----------------------------------------------------------------------

    @Test
    fun `dpad centre and dead zone are neutral`() {
        assertEquals(emptySet<GbaPadButton>(), GbaEmulatorUiLogic.dpadButtonsFor(0f, 0f, 50f))
        // Inside the 0.18 centre dead zone (radius 50 -> 9px is 0.18).
        assertEquals(emptySet<GbaPadButton>(), GbaEmulatorUiLogic.dpadButtonsFor(4f, 4f, 50f))
        // Above the dead zone but below the 0.35 axis threshold: still neutral.
        assertEquals(emptySet<GbaPadButton>(), GbaEmulatorUiLogic.dpadButtonsFor(12f, 0f, 50f))
    }

    @Test
    fun `cardinal directions map to one button each`() {
        assertEquals(setOf(GbaPadButton.LEFT), GbaEmulatorUiLogic.dpadButtonsFor(-40f, 0f, 50f))
        assertEquals(setOf(GbaPadButton.RIGHT), GbaEmulatorUiLogic.dpadButtonsFor(40f, 0f, 50f))
        assertEquals(setOf(GbaPadButton.UP), GbaEmulatorUiLogic.dpadButtonsFor(0f, -40f, 50f))
        assertEquals(setOf(GbaPadButton.DOWN), GbaEmulatorUiLogic.dpadButtonsFor(0f, 40f, 50f))
    }

    @Test
    fun `slightly tilted cardinal press stays single direction`() {
        // Right with a small downward drift (y 0.2 is below the axis threshold).
        assertEquals(setOf(GbaPadButton.RIGHT), GbaEmulatorUiLogic.dpadButtonsFor(40f, 10f, 50f))
    }

    @Test
    fun `diagonals combine two buttons`() {
        assertEquals(
            setOf(GbaPadButton.LEFT, GbaPadButton.UP),
            GbaEmulatorUiLogic.dpadButtonsFor(-35f, -35f, 50f),
        )
        assertEquals(
            setOf(GbaPadButton.RIGHT, GbaPadButton.UP),
            GbaEmulatorUiLogic.dpadButtonsFor(35f, -35f, 50f),
        )
        assertEquals(
            setOf(GbaPadButton.LEFT, GbaPadButton.DOWN),
            GbaEmulatorUiLogic.dpadButtonsFor(-35f, 35f, 50f),
        )
        assertEquals(
            setOf(GbaPadButton.RIGHT, GbaPadButton.DOWN),
            GbaEmulatorUiLogic.dpadButtonsFor(35f, 35f, 50f),
        )
    }

    @Test
    fun `axis threshold boundary is inclusive`() {
        // 0.35 * 100 = 35px.
        assertTrue(GbaPadButton.RIGHT in GbaEmulatorUiLogic.dpadButtonsFor(35f, 0f, 100f))
        assertTrue(GbaPadButton.LEFT in GbaEmulatorUiLogic.dpadButtonsFor(-35f, 0f, 100f))
        assertTrue(GbaPadButton.DOWN in GbaEmulatorUiLogic.dpadButtonsFor(0f, 35f, 100f))
        assertTrue(GbaPadButton.UP in GbaEmulatorUiLogic.dpadButtonsFor(0f, -35f, 100f))
        // One pixel short of the threshold: neutral.
        assertEquals(emptySet<GbaPadButton>(), GbaEmulatorUiLogic.dpadButtonsFor(34.9f, 0f, 100f))
        assertEquals(emptySet<GbaPadButton>(), GbaEmulatorUiLogic.dpadButtonsFor(0f, -34.9f, 100f))
    }

    @Test
    fun `offsets beyond the pad edge clamp instead of flipping`() {
        assertEquals(setOf(GbaPadButton.RIGHT, GbaPadButton.DOWN), GbaEmulatorUiLogic.dpadButtonsFor(500f, 500f, 50f))
        assertEquals(setOf(GbaPadButton.LEFT, GbaPadButton.UP), GbaEmulatorUiLogic.dpadButtonsFor(-500f, -500f, 50f))
        assertEquals(setOf(GbaPadButton.DOWN), GbaEmulatorUiLogic.dpadButtonsFor(0f, 999f, 50f))
    }

    @Test
    fun `invalid geometry yields no direction`() {
        assertEquals(emptySet<GbaPadButton>(), GbaEmulatorUiLogic.dpadButtonsFor(10f, 10f, 0f))
        assertEquals(emptySet<GbaPadButton>(), GbaEmulatorUiLogic.dpadButtonsFor(10f, 10f, -5f))
        assertEquals(emptySet<GbaPadButton>(), GbaEmulatorUiLogic.dpadButtonsFor(Float.NaN, 10f, 50f))
        assertEquals(emptySet<GbaPadButton>(), GbaEmulatorUiLogic.dpadButtonsFor(10f, Float.POSITIVE_INFINITY, 50f))
    }

    @Test
    fun `dpad direction predicate matches the four direction buttons only`() {
        val directions = setOf(
            GbaPadButton.UP,
            GbaPadButton.DOWN,
            GbaPadButton.LEFT,
            GbaPadButton.RIGHT,
        )
        GbaPadButton.entries.forEach { button ->
            assertEquals(button.name, button in directions, GbaEmulatorUiLogic.isDpadDirection(button))
        }
        // The console-specific additions are never D-pad directions.
        listOf(GbaPadButton.X, GbaPadButton.Y, GbaPadButton.L2, GbaPadButton.R2).forEach { button ->
            assertFalse(button.name, GbaEmulatorUiLogic.isDpadDirection(button))
        }
    }

    @Test
    fun `pad button and analog enums keep the GBA baseline and add console controls`() {
        // Original GBA buttons keep their order and names; new keys are appended.
        assertEquals(
            listOf(
                "UP", "DOWN", "LEFT", "RIGHT", "A", "B", "X", "Y", "L", "R",
                "L2", "R2", "L3", "R3", "START", "SELECT", "HOME",
            ),
            GbaPadButton.entries.map { it.name },
        )
        // The GBA deck only ever uses the original ten face/shoulder/system keys.
        val gbaDeck = setOf(
            GbaPadButton.UP, GbaPadButton.DOWN, GbaPadButton.LEFT, GbaPadButton.RIGHT,
            GbaPadButton.A, GbaPadButton.B, GbaPadButton.L, GbaPadButton.R,
            GbaPadButton.START, GbaPadButton.SELECT,
        )
        gbaDeck.forEach { button ->
            assertEquals(button.name, GbaPadPressOutcome.DISPATCH, GbaEmulatorUiLogic.padPressOutcome(readyState, button))
        }
        assertEquals(listOf(GbaAnalogStick.LEFT, GbaAnalogStick.RIGHT), GbaAnalogStick.entries.toList())
    }

    // -----------------------------------------------------------------------
    // controlsEnabled and press routing
    // -----------------------------------------------------------------------

    @Test
    fun `controlsEnabled is derived from panel visibility and lock flag`() {
        val idle = GbaEmulatorUiState()
        assertTrue(idle.controlsEnabled)

        val panel = GbaLookupPanelState(visible = true, loading = true)
        assertFalse(GbaEmulatorUiState(panel = panel).controlsEnabled)
        // copy() must never leave the flag stale: it is computed, not stored.
        assertFalse(idle.copy(panel = panel).controlsEnabled)
        assertTrue(idle.copy(panel = panel).copy(panel = GbaLookupPanelState()).controlsEnabled)

        // Host lock disables the deck even with the panel hidden.
        val locked = readyState.copy(controlsLocked = true)
        assertFalse(locked.controlsEnabled)
        assertEquals(GbaPadPressOutcome.IGNORE, GbaEmulatorUiLogic.padPressOutcome(locked, GbaPadButton.A))
        // Panel open plus host lock: neither dispatch nor resume-on-press.
        assertEquals(
            GbaPadPressOutcome.IGNORE,
            GbaEmulatorUiLogic.padPressOutcome(locked.copy(panel = GbaLookupPanelState(visible = true)), GbaPadButton.A),
        )
    }

    @Test
    fun `controlsLookEnabled requires ready no error and unlocked controls`() {
        assertFalse(GbaEmulatorUiLogic.controlsLookEnabled(GbaEmulatorUiState()))
        assertTrue(GbaEmulatorUiLogic.controlsLookEnabled(readyState))
        assertFalse(GbaEmulatorUiLogic.controlsLookEnabled(readyState.copy(ready = false)))
        assertFalse(GbaEmulatorUiLogic.controlsLookEnabled(readyState.copy(controlsLocked = true)))
        assertFalse(GbaEmulatorUiLogic.controlsLookEnabled(readyState.copy(errorMessage = "boom")))
        assertFalse(GbaEmulatorUiLogic.controlsLookEnabled(readyState.copy(panel = GbaLookupPanelState(visible = true))))
    }

    @Test
    fun `ready idle state dispatches every pad button`() {
        GbaPadButton.entries.forEach { button ->
            assertEquals(
                button.name,
                GbaPadPressOutcome.DISPATCH,
                GbaEmulatorUiLogic.padPressOutcome(readyState, button),
            )
        }
    }

    @Test
    fun `not ready state ignores pad presses`() {
        val starting = GbaEmulatorUiState(ready = false)
        GbaPadButton.entries.forEach { button ->
            assertEquals(GbaPadPressOutcome.IGNORE, GbaEmulatorUiLogic.padPressOutcome(starting, button))
        }
    }

    @Test
    fun `emulator error ignores pad presses even while ready`() {
        val failed = readyState.copy(errorMessage = "core failed")
        GbaPadButton.entries.forEach { button ->
            assertEquals(GbaPadPressOutcome.IGNORE, GbaEmulatorUiLogic.padPressOutcome(failed, button))
        }
        // Even with the panel open the failed emulator must not receive a resume press.
        val failedPanel = failed.copy(panel = GbaLookupPanelState(visible = true))
        assertEquals(GbaPadPressOutcome.IGNORE, GbaEmulatorUiLogic.padPressOutcome(failedPanel, GbaPadButton.A))
    }

    @Test
    fun `open panel makes every pad press inert and resume explicit`() {
        val paused = readyState.copy(panel = GbaLookupPanelState(visible = true))
        GbaPadButton.entries.forEach { button ->
            assertEquals(
                button.name,
                GbaPadPressOutcome.IGNORE,
                GbaEmulatorUiLogic.padPressOutcome(paused, button),
            )
        }
    }

    @Test
    fun `open panel with not ready emulator also ignores pad presses`() {
        // Resume is the explicit header action / Back; a pad press must never
        // silently unpause the game or dispatch input behind the reader.
        val startingPaused = GbaEmulatorUiState(
            ready = false,
            panel = GbaLookupPanelState(visible = true),
        )
        assertEquals(GbaPadPressOutcome.IGNORE, GbaEmulatorUiLogic.padPressOutcome(startingPaused, GbaPadButton.START))
    }

    // -----------------------------------------------------------------------
    // Game screen taps and panel phase
    // -----------------------------------------------------------------------

    @Test
    fun `game tap scans while idle and rescans while the lookup panel is open`() {
        assertEquals(GbaGameTapOutcome.LOOKUP, GbaEmulatorUiLogic.gameTapOutcome(readyState))
        // The panel never turns a screen tap into an accidental resume: the
        // reader can tap the game again to re-read the next frozen screen.
        assertEquals(
            GbaGameTapOutcome.LOOKUP,
            GbaEmulatorUiLogic.gameTapOutcome(readyState.copy(panel = GbaLookupPanelState(visible = true))),
        )
        assertEquals(
            GbaGameTapOutcome.LOOKUP,
            GbaEmulatorUiLogic.gameTapOutcome(
                readyState.copy(panel = GbaLookupPanelState(visible = true), controlsLocked = true),
            ),
        )
    }

    @Test
    fun `game tap does nothing before ready or after an error`() {
        assertEquals(GbaGameTapOutcome.NONE, GbaEmulatorUiLogic.gameTapOutcome(GbaEmulatorUiState()))
        assertEquals(
            GbaGameTapOutcome.NONE,
            GbaEmulatorUiLogic.gameTapOutcome(readyState.copy(errorMessage = "boom")),
        )
        assertEquals(
            GbaGameTapOutcome.NONE,
            GbaEmulatorUiLogic.gameTapOutcome(
                readyState.copy(errorMessage = "boom", panel = GbaLookupPanelState(visible = true)),
            ),
        )
    }

    @Test
    fun `panel phase follows visibility then loading`() {
        assertEquals(GbaPanelPhase.IDLE, GbaEmulatorUiLogic.panelPhase(GbaLookupPanelState()))
        // A hidden panel ignores a stale loading flag.
        assertEquals(
            GbaPanelPhase.IDLE,
            GbaEmulatorUiLogic.panelPhase(GbaLookupPanelState(visible = false, loading = true)),
        )
        assertEquals(
            GbaPanelPhase.LOADING,
            GbaEmulatorUiLogic.panelPhase(GbaLookupPanelState(visible = true, loading = true)),
        )
        assertEquals(
            GbaPanelPhase.RESULT,
            GbaEmulatorUiLogic.panelPhase(GbaLookupPanelState(visible = true, sourceText = "こんにちは")),
        )
        assertEquals(
            GbaPanelPhase.RESULT,
            GbaEmulatorUiLogic.panelPhase(GbaLookupPanelState(visible = true, error = "ocr failed")),
        )
    }

    @Test
    fun `selectedWord finds the chip by id and tolerates blanks`() {
        val words = listOf(
            GbaWordChip(id = 1, surface = "今日", reading = "きょう"),
            GbaWordChip(id = 2, surface = "は", definition = "topic particle"),
        )
        assertEquals("今日", GbaEmulatorUiLogic.selectedWord(words, 1)?.surface)
        assertEquals("topic particle", GbaEmulatorUiLogic.selectedWord(words, 2)?.definition)
        assertNull(GbaEmulatorUiLogic.selectedWord(words, 99))
        assertNull(GbaEmulatorUiLogic.selectedWord(words, null))
        assertNull(GbaEmulatorUiLogic.selectedWord(emptyList(), 1))
    }

    @Test
    fun `word chip defaults match the panel contract`() {
        val chip = GbaWordChip(id = 7, surface = "食べる")
        assertEquals("", chip.reading)
        assertNull(chip.definition)
        assertFalse(chip.loading)

        val defaults = GbaEmulatorUiState()
        assertEquals("", defaults.title)
        assertTrue(defaults.soundOn)
        assertFalse(defaults.fastForward)
        assertFalse(defaults.ready)
        assertNull(defaults.errorMessage)
        assertFalse(defaults.controlsLocked)
        assertTrue(defaults.controlsEnabled)
        assertFalse(defaults.panel.visible)
        assertTrue(defaults.panel.autoLanguage)
    }

    // -----------------------------------------------------------------------
    // Palettes
    // -----------------------------------------------------------------------

    @Test
    fun `each control theme has its own distinct palette`() {
        val palettes = GbaControlThemeUi.entries.map { GbaEmulatorUiLogic.deckPalette(it) }
        assertEquals(GbaControlThemeUi.entries.size, palettes.size)
        GbaControlThemeUi.entries.forEach { theme ->
            assertEquals(theme, GbaEmulatorUiLogic.deckPalette(theme).theme)
        }
        // Every theme differs from every other theme in its shell colour and accent.
        val shells = palettes.map { it.shell }.toSet()
        val leds = palettes.map { it.led }.toSet()
        val faces = palettes.map { it.faceA }.toSet()
        assertEquals(palettes.size, shells.size)
        assertEquals(palettes.size, leds.size)
        assertEquals(palettes.size, faces.size)
    }

    @Test
    fun `palette labels stay legible on their key faces`() {
        GbaControlThemeUi.entries.forEach { theme ->
            val p = GbaEmulatorUiLogic.deckPalette(theme)
            val name = theme.name
            // Shell text and the status strip on the shell body.
            assertTrue("$name shellText on shell", contrast(p.shellText, p.shell) >= 4.5f)
            assertTrue("$name shellTextMuted on shell", contrast(p.shellTextMuted, p.shell) >= 3.0f)
            // Quick row: normal and lit (fast-forward / sound on) states.
            assertTrue("$name quickInk on quick", contrast(p.quickInk, p.quick) >= 4.5f)
            assertTrue("$name quickActiveInk on quickActive", contrast(p.quickActiveInk, p.quickActive) >= 4.5f)
            // Face buttons: A/B (GBA, GB, NES) and the X/Y diamond keys (SNES, PS1, PSP, NDS, 3DS).
            assertTrue("$name faceAInk on faceA", contrast(p.faceAInk, p.faceA) >= 4.5f)
            assertTrue("$name faceBInk on faceB", contrast(p.faceBInk, p.faceB) >= 4.5f)
            assertTrue("$name faceXInk on faceX", contrast(p.faceXInk, p.faceX) >= 4.5f)
            assertTrue("$name faceYInk on faceY", contrast(p.faceYInk, p.faceY) >= 4.5f)
            assertTrue("$name faceXInk on faceXPressed", contrast(p.faceXInk, p.faceXPressed) >= 4.5f)
            assertTrue("$name faceYInk on faceYPressed", contrast(p.faceYInk, p.faceYPressed) >= 4.5f)
            // The four face keys stay visually distinct on every theme.
            assertTrue(p.faceX != p.faceA && p.faceX != p.faceB && p.faceY != p.faceA && p.faceY != p.faceB)
            // Shoulder and Start/Select pills.
            assertTrue("$name shoulderInk on shoulder", contrast(p.shoulderInk, p.shoulder) >= 4.5f)
            assertTrue("$name pillInk on pill", contrast(p.pillInk, p.pill) >= 4.5f)
            // LCD paused badge and D-pad arrows.
            assertTrue("$name lcdInk on bezel", contrast(p.lcdInk, p.bezel) >= 4.5f)
            assertTrue("$name dpadMark on dpad", contrast(p.dpadMark, p.dpad) >= 3.0f)
            assertTrue("$name screenAccent on bezel", contrast(p.screenAccent, p.bezel) >= 3.0f)
        }
    }

    @Test
    fun `dpad pressed arms darken the base pad on every theme`() {
        GbaControlThemeUi.entries.forEach { theme ->
            val p = GbaEmulatorUiLogic.deckPalette(theme)
            val base = p.dpad.luminance()
            val pressed = p.dpadPressed.luminance()
            assertNotNull("$theme palette", p)
            assertTrue("$theme pressed pad darker", pressed < base)
        }
    }

    @Test
    fun `on-screen word hit testing picks the box under the tap and the smallest overlap`() {
        val big = GbaWordChip(
            id = 1, surface = "日本語", lookupForm = "日本語", reading = "にほんご",
            box = GbaTextAnalyzer.NormBox(0.10f, 0.20f, 0.60f, 0.30f),
            lineBox = GbaTextAnalyzer.NormBox(0.08f, 0.18f, 0.80f, 0.32f),
        )
        val small = GbaWordChip(
            id = 2, surface = "語", lookupForm = "語", reading = "ご",
            box = GbaTextAnalyzer.NormBox(0.45f, 0.20f, 0.60f, 0.30f),
            lineBox = big.lineBox,
        )
        val noBox = GbaWordChip(id = 3, surface = "x", lookupForm = "x", reading = "")
        val words = listOf(big, small, noBox)
        // Small particle box nested in a longer token wins.
        assertEquals(2, GbaEmulatorUiLogic.hitTestWord(words, 0.50f, 0.25f))
        // Elsewhere in the long box still selects the long word.
        assertEquals(1, GbaEmulatorUiLogic.hitTestWord(words, 0.20f, 0.25f))
        // A fingertip just outside the box still counts (pad).
        assertEquals(1, GbaEmulatorUiLogic.hitTestWord(words, 0.095f, 0.25f))
        // Empty screen is no hit, so the caller falls back to rescan.
        assertEquals(null, GbaEmulatorUiLogic.hitTestWord(words, 0.85f, 0.80f))
    }

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
    }
}
