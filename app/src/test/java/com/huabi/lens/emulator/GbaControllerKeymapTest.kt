package com.huabi.lens.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM tests for controller shortcut remapping and persistence rules. */
class GbaControllerKeymapTest {

    @Test
    fun `defaults keep L3 scan and R3 read line with other inputs off`() {
        val stored = emptyMap<String, String>()
        assertEquals(GbaControllerAction.SCAN_SCREEN, GbaControllerKeymap.actionFor(GbaControllerInput.L3, stored))
        assertEquals(GbaControllerAction.READ_LINE, GbaControllerKeymap.actionFor(GbaControllerInput.R3, stored))
        assertEquals(GbaControllerAction.NONE, GbaControllerKeymap.actionFor(GbaControllerInput.L2, stored))
        assertEquals(GbaControllerAction.NONE, GbaControllerKeymap.actionFor(GbaControllerInput.R2, stored))
        assertEquals(GbaControllerAction.NONE, GbaControllerKeymap.actionFor(GbaControllerInput.GUIDE, stored))

        // Android KeyEvent key codes: L2=104, R2=105, THUMBL=106, THUMBR=107, MODE=110.
        assertEquals(GbaControllerAction.SCAN_SCREEN, GbaControllerKeymap.actionForKeyCode(106, stored))
        assertEquals(GbaControllerAction.READ_LINE, GbaControllerKeymap.actionForKeyCode(107, stored))
        assertEquals(GbaControllerAction.NONE, GbaControllerKeymap.actionForKeyCode(104, stored))
        assertEquals(GbaControllerAction.NONE, GbaControllerKeymap.actionForKeyCode(110, stored))
        assertNull(GbaControllerKeymap.actionForKeyCode(96, stored))
        assertNull(GbaControllerKeymap.actionForKeyCode(-1, stored))

        assertTrue(GbaControllerKeymap.isCapturedKey(106, stored))
        assertTrue(GbaControllerKeymap.isCapturedKey(107, stored))
        // Unbound inputs fall through to the game core as before.
        assertFalse(GbaControllerKeymap.isCapturedKey(104, stored))
        assertFalse(GbaControllerKeymap.isCapturedKey(105, stored))
        assertFalse(GbaControllerKeymap.isCapturedKey(110, stored))
        assertFalse(GbaControllerKeymap.isCapturedKey(96, stored))
    }

    @Test
    fun `explicit none disables a default shortcut and falls back for unknown values`() {
        val stored = mapOf("L3" to "NONE", "R3" to "BOGUS_ACTION")
        assertEquals(GbaControllerAction.NONE, GbaControllerKeymap.actionFor(GbaControllerInput.L3, stored))
        assertFalse(GbaControllerKeymap.isCapturedKey(106, stored))
        // Invalid value never disables the shipped default.
        assertEquals(GbaControllerAction.READ_LINE, GbaControllerKeymap.actionFor(GbaControllerInput.R3, stored))
        assertTrue(GbaControllerKeymap.isCapturedKey(107, stored))
    }

    @Test
    fun `with binding stores only overrides in canonical order`() {
        // Binding L3 away from default stores it as an override and keeps R3's
        // default implicit (not stored).
        var bindings = GbaControllerKeymap.withBinding(
            emptyMap(),
            GbaControllerInput.L3,
            GbaControllerAction.OPEN_LOG,
        )
        assertEquals(mapOf("L3" to "OPEN_LOG"), bindings)

        bindings = GbaControllerKeymap.withBinding(bindings, GbaControllerInput.R3, GbaControllerAction.NONE)
        bindings = GbaControllerKeymap.withBinding(bindings, GbaControllerInput.R2, GbaControllerAction.OPEN_MENU)
        assertEquals(
            linkedMapOf("L3" to "OPEN_LOG", "R3" to "NONE", "R2" to "OPEN_MENU"),
            bindings,
        )
        assertEquals(listOf("L3", "R3", "R2"), bindings.keys.toList())

        // Setting an input back to its default removes the override.
        bindings = GbaControllerKeymap.withBinding(bindings, GbaControllerInput.L3, GbaControllerAction.SCAN_SCREEN)
        assertFalse(bindings.containsKey("L3"))
        assertEquals(mapOf("R3" to "NONE", "R2" to "OPEN_MENU"), bindings)
    }

    @Test
    fun `sanitize drops invalid inputs and actions and normalizes case`() {
        val cleaned = GbaControllerKeymap.sanitize(
            mapOf(
                "l3" to "open_log",
                "R3" to "none",
                "l2" to "TOGGLE_FAST_FORWARD",
                "R2" to "not_real",
                "UNKNOWN" to "SCAN_SCREEN",
                "GUIDE" to "",
            ),
        )
        assertEquals(
            linkedMapOf("L3" to "OPEN_LOG", "R3" to "NONE", "L2" to "TOGGLE_FAST_FORWARD"),
            cleaned,
        )
        assertTrue(GbaControllerKeymap.sanitize(null).isEmpty())
        assertTrue(GbaControllerKeymap.sanitize(emptyMap()).isEmpty())
        // Explicit defaults are not stored as overrides.
        assertTrue(GbaControllerKeymap.sanitize(mapOf("L3" to "SCAN_SCREEN", "R3" to "READ_LINE")).isEmpty())
    }

    @Test
    fun `next action cycles through every action including off`() {
        var action = GbaControllerAction.NONE
        val seen = LinkedHashSet<GbaControllerAction>()
        repeat(GbaControllerAction.entries.size) {
            seen.add(action)
            action = GbaControllerKeymap.nextAction(action)
        }
        assertEquals(GbaControllerAction.entries.toSet(), seen)
        assertEquals(GbaControllerAction.NONE, action)
    }
}
