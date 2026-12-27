package com.huabi.lens.ui

import com.huabi.lens.R
import com.huabi.lens.ui.retro.RetroTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-logic tests for the retro Support / settings screens: copy mappings,
 * URL and hotkey formatting, and the Companion web status-tone precedence.
 * No Android runtime needed.
 */
class SupportScreensTest {

    @Test
    fun `keep running copy resolves every id`() {
        val ids = KeepRunningItems.Id.values().toList()
        val titles = ids.map { KeepRunningCopy.titleRes(it, accessibilityStuck = false) }
        val lines = ids.map { KeepRunningCopy.lineRes(it, accessibilityStuck = false) }
        assertEquals(ids.size, titles.toSet().size)
        assertEquals(ids.size, lines.toSet().size)
        for (id in ids) {
            assertNotEquals("title for $id", 0, KeepRunningCopy.titleRes(id, false))
            assertNotEquals("line for $id", 0, KeepRunningCopy.lineRes(id, false))
            assertNotEquals("icon for $id", 0, KeepRunningCopy.iconRes(id))
        }
    }

    @Test
    fun `stuck accessibility switches title and restart line`() {
        val id = KeepRunningItems.Id.ACCESSIBILITY
        assertEquals(
            R.string.keep_running_accessibility_title,
            KeepRunningCopy.titleRes(id, accessibilityStuck = false),
        )
        assertEquals(
            R.string.a11y_stuck_title,
            KeepRunningCopy.titleRes(id, accessibilityStuck = true),
        )
        assertEquals(
            R.string.keep_running_accessibility_line,
            KeepRunningCopy.lineRes(id, accessibilityStuck = false),
        )
        assertEquals(
            R.string.keep_running_accessibility_restart_line,
            KeepRunningCopy.lineRes(id, accessibilityStuck = true),
        )
        // Other rows do not change wording when the service is stuck.
        assertEquals(
            KeepRunningCopy.lineRes(KeepRunningItems.Id.BATTERY, false),
            KeepRunningCopy.lineRes(KeepRunningItems.Id.BATTERY, true),
        )
    }

    @Test
    fun `only lock recents is instruction-only`() {
        for (id in KeepRunningItems.Id.values()) {
            assertEquals(
                "hasAction for $id",
                id != KeepRunningItems.Id.XIAOMI_LOCK_RECENTS,
                KeepRunningCopy.hasAction(id),
            )
        }
        assertFalse(KeepRunningCopy.hasAction(KeepRunningItems.Id.XIAOMI_LOCK_RECENTS))
        assertTrue(KeepRunningCopy.hasAction(KeepRunningItems.Id.XIAOMI_BATTERY))
    }

    @Test
    fun `thanks credits groups keep all four sections in order`() {
        val groups = ThanksCreditsCopy.groups
        assertEquals(4, groups.size)
        assertEquals(R.string.thanks_group_core_title to R.string.thanks_group_core_body, groups[0])
        assertEquals(R.string.thanks_group_language_title to R.string.thanks_group_language_body, groups[1])
        assertEquals(R.string.thanks_group_data_title to R.string.thanks_group_data_body, groups[2])
        assertEquals(
            R.string.thanks_group_integrations_title to R.string.thanks_group_integrations_body,
            groups[3],
        )
        assertTrue(groups.all { (title, body) -> title != 0 && body != 0 })
    }

    @Test
    fun `first url trims surrounding prose and punctuation`() {
        val text = "Huabi Lens is a fork of Huabi Lens " +
            "(https://github.com/huabi-lens/huabi-lens), released under the GNU GPL v3."
        assertEquals(
            "https://github.com/huabi-lens/huabi-lens",
            SupportText.firstUrl(text),
        )
        assertNull(SupportText.firstUrl("No links in this sentence."))
        assertEquals(
            listOf("https://a.example/x", "http://b.example/y?z=1"),
            SupportText.urls("See https://a.example/x, then http://b.example/y?z=1."),
        )
    }

    @Test
    fun `hotkey combo formatting skips malformed parts`() {
        assertEquals(listOf(45, 46), SupportText.hotkeyParts("45+46"))
        assertEquals(listOf(45, 46), SupportText.hotkeyParts("45 + x + 46"))
        assertTrue(SupportText.hotkeyParts("").isEmpty())
        assertEquals(
            "K45 + K46",
            SupportText.formatHotkey("45+46") { "K$it" },
        )
        assertEquals("", SupportText.formatHotkey("") { "K$it" })
    }

    @Test
    fun `server tone follows starting then running then error then idle`() {
        assertEquals(RetroTone.MUTED, CompanionUiLogic.serverTone(starting = true, running = true, hasError = true))
        assertEquals(RetroTone.ACTIVE, CompanionUiLogic.serverTone(starting = false, running = true, hasError = true))
        assertEquals(RetroTone.ERROR, CompanionUiLogic.serverTone(starting = false, running = false, hasError = true))
        assertEquals(RetroTone.IDLE, CompanionUiLogic.serverTone(starting = false, running = false, hasError = false))
    }

    @Test
    fun `send tone follows preparing then error then running then status`() {
        assertEquals(RetroTone.MUTED, CompanionUiLogic.sendTone(preparing = true, error = true, running = true, hasStatus = false))
        assertEquals(RetroTone.ERROR, CompanionUiLogic.sendTone(preparing = false, error = true, running = true, hasStatus = true))
        assertEquals(RetroTone.ACTIVE, CompanionUiLogic.sendTone(preparing = false, error = false, running = true, hasStatus = true))
        assertEquals(RetroTone.IDLE, CompanionUiLogic.sendTone(preparing = false, error = false, running = false, hasStatus = false))
        assertEquals(RetroTone.MUTED, CompanionUiLogic.sendTone(preparing = false, error = false, running = false, hasStatus = true))
    }

    @Test
    fun `stream tone reflects enabled and attached states`() {
        assertEquals(RetroTone.ACTIVE, CompanionUiLogic.streamTone(enabled = true, attached = true))
        assertEquals(RetroTone.MUTED, CompanionUiLogic.streamTone(enabled = true, attached = false))
        assertEquals(RetroTone.IDLE, CompanionUiLogic.streamTone(enabled = false, attached = false))
        assertEquals(RetroTone.IDLE, CompanionUiLogic.streamTone(enabled = false, attached = true))
    }

    @Test
    fun `companion default state has no addresses or devices shown`() {
        val state = CompanionWebUiState()
        assertNotNull(state)
        assertTrue(state.foundDevices.isEmpty())
        assertFalse(state.showUrlNote)
        assertFalse(state.showUrls)
        assertFalse(state.showAddressActions)
        assertFalse(state.showFindProgress)
        assertTrue(state.serverButtonEnabled)
        assertTrue(state.sendButtonEnabled)
        assertTrue(state.sendAddressEnabled)
    }
}
