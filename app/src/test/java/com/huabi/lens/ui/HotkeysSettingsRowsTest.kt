package com.huabi.lens.ui

import android.content.Context
import android.os.Looper
import android.view.KeyEvent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.Prefs
import com.huabi.lens.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The Hotkeys page's "Change game language" and "Enable tap-to-lookup" rows:
 * the last two rows of the Translations card, titled as the floating icon's
 * gestures they run, showing and clearing their own binding and no other
 * row's. The page is rendered by Compose from [HotkeysSettingsActivity.screenState],
 * so the assertions read that state and invoke the row's toggle action.
 */
@RunWith(RobolectricTestRunner::class)
class HotkeysSettingsRowsTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = Prefs(ctx)

    @Before fun setUp() {
        // The page's view model comes from androidx's process-wide factory,
        // which keeps the first test's Application; see
        // IconGesturesSettingsRowsTest.
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance")
            .apply { isAccessible = true }.set(null, null)
        clearPrefs()
    }

    @After fun tearDown() = clearPrefs()

    private fun clearPrefs() {
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    /** [keyCode] as the page names it. Robolectric has no key-name table, so
     *  there the name is the code's digits. */
    private fun label(keyCode: Int) = KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")

    private fun open(): HotkeysSettingsActivity {
        val page = Robolectric.buildActivity(HotkeysSettingsActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        return page
    }

    private fun HotkeysSettingsActivity.rows() = screenState.sections.flatMap { it.rows }

    private fun HotkeysSettingsActivity.row(key: String) = rows().first { it.key == key }

    private fun HotkeysSettingsActivity.section(title: String) =
        screenState.sections.first { it.title == title }

    private fun translations(page: HotkeysSettingsActivity) =
        page.section(ctx.getString(R.string.hotkey_section_translations))

    @Test fun `Change game language sits in the Translations card and shows and clears its own binding`() {
        prefs.hotkeyCaptureTap = KeyEvent.KEYCODE_BUTTON_X.toString()
        prefs.hotkeyChangeGameLanguageTap = KeyEvent.KEYCODE_BUTTON_Y.toString()
        val page = open()

        val section = translations(page)
        assertEquals(
            listOf("translation", "translation_tap", "capture_tap", "change_game_language", "tap_to_lookup"),
            section.rows.map { it.key },
        )
        val row = page.row("change_game_language")
        assertEquals("Change the game language", row.title)
        assertEquals(label(KeyEvent.KEYCODE_BUTTON_Y), row.subtitle)
        assertTrue(row.configured)
        assertTrue("the capture row's binding stands", page.row("capture_tap").configured)

        // A tap on the row flips its switch; off clears the binding.
        row.onToggle()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("", prefs.hotkeyChangeGameLanguageTap)
        assertEquals("the capture row's binding stands", KeyEvent.KEYCODE_BUTTON_X.toString(), prefs.hotkeyCaptureTap)
        val updated = page.row("change_game_language")
        assertEquals("Not set", updated.subtitle)
        assertFalse(updated.configured)
        assertTrue(page.row("capture_tap").configured)
    }

    @Test fun `Enable tap-to-lookup is the Translations card's last row and shows and clears its own binding`() {
        prefs.hotkeyChangeGameLanguageTap = KeyEvent.KEYCODE_BUTTON_Y.toString()
        prefs.hotkeyTapToLookupTap = KeyEvent.KEYCODE_BUTTON_L1.toString()
        val page = open()

        val section = translations(page)
        assertEquals("tap_to_lookup", section.rows.last().key)
        val row = page.row("tap_to_lookup")
        assertEquals("Look up words by tapping", row.title)
        assertEquals(label(KeyEvent.KEYCODE_BUTTON_L1), row.subtitle)
        assertTrue(row.configured)
        assertTrue("the game-language row's binding stands", page.row("change_game_language").configured)

        // A tap on the row flips its switch; off clears the binding.
        row.onToggle()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("", prefs.hotkeyTapToLookupTap)
        assertEquals(
            "the game-language row's binding stands",
            KeyEvent.KEYCODE_BUTTON_Y.toString(), prefs.hotkeyChangeGameLanguageTap,
        )
        val updated = page.row("tap_to_lookup")
        assertEquals("Not set", updated.subtitle)
        assertFalse(updated.configured)
        assertTrue(page.row("change_game_language").configured)
    }
}
