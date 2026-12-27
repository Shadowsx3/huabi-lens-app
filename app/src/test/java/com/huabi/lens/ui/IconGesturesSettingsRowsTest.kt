package com.huabi.lens.ui

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.view.View
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.HoldAction
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.TapAction
import com.huabi.lens.ui.retro.IconGestureSectionKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The gesture picker page's Hold and Tap rows on each kind of source
 * language: the auto-translate toggle, the game-language change and
 * tap-to-lookup are on every one; the swap row is there, named after the language's reading
 * hint, only on a language that has one; elsewhere a stored swap shows as
 * its gesture's default, checked.
 * A language changed while the page is open (dual-screen: from the floating
 * menu on the other display) re-renders it.
 */
@RunWith(RobolectricTestRunner::class)
class IconGesturesSettingsRowsTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = Prefs(ctx)

    private val showTranslations get() = ctx.getString(R.string.icon_action_show_translations)
    private val quickMenu get() = ctx.getString(R.string.icon_action_open_quick_menu)
    private val capture get() = ctx.getString(R.string.icon_action_capture_screen)
    private val toggle get() = ctx.getString(R.string.icon_action_toggle_auto_translate)
    private val swapFurigana get() = ctx.getString(R.string.icon_action_swap_furigana)
    private val swapPinyin get() = ctx.getString(R.string.icon_action_swap_pinyin)
    private val changeLanguage get() = ctx.getString(R.string.icon_action_change_game_language)
    private val tapToLookup get() = ctx.getString(R.string.icon_action_tap_to_lookup)

    @Before fun setUp() {
        // androidx keeps one AndroidViewModelFactory per process, holding the
        // Application it was first asked for; Robolectric makes a new
        // Application per test, so without this the page's view model reads
        // an earlier test's preferences.
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance")
            .apply { isAccessible = true }.set(null, null)
        clearPrefs()
        prefs.iconHoldAction = HoldAction.SWAP_OVERLAY_MODE
        prefs.iconTapAction = TapAction.SWAP_OVERLAY_MODE
    }

    @After fun tearDown() = clearPrefs()

    private fun clearPrefs() {
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun `a Japanese source offers the furigana swap, checked where bound`() {
        prefs.sourceLang = "ja"
        val page = open()
        assertEquals(
            listOf(
                capture to false, showTranslations to false, quickMenu to false, toggle to false,
                swapFurigana to true, changeLanguage to false, tapToLookup to false,
            ),
            rows(page, IconGestureSectionKind.HOLD),
        )
        assertEquals(
            listOf(
                quickMenu to false, capture to false, toggle to false,
                swapFurigana to true, changeLanguage to false, tapToLookup to false,
            ),
            rows(page, IconGestureSectionKind.TAP),
        )
    }

    @Test fun `a Chinese source names the swap after pinyin`() {
        prefs.sourceLang = "zh"
        val page = open()
        assertEquals(
            listOf(
                capture to false, showTranslations to false, quickMenu to false, toggle to false,
                swapPinyin to true, changeLanguage to false, tapToLookup to false,
            ),
            rows(page, IconGestureSectionKind.HOLD),
        )
        assertEquals(
            listOf(
                quickMenu to false, capture to false, toggle to false,
                swapPinyin to true, changeLanguage to false, tapToLookup to false,
            ),
            rows(page, IconGestureSectionKind.TAP),
        )
    }

    @Test fun `a source without a reading hint has no swap row and checks the default`() {
        prefs.sourceLang = "en"
        val page = open()
        assertEquals(
            listOf(
                capture to false, showTranslations to false, quickMenu to true, toggle to false,
                changeLanguage to false, tapToLookup to false,
            ),
            rows(page, IconGestureSectionKind.HOLD),
        )
        assertEquals(
            listOf(quickMenu to false, capture to false, toggle to false, changeLanguage to false, tapToLookup to true),
            rows(page, IconGestureSectionKind.TAP),
        )
    }

    @Test fun `the game-language change is checked where bound, on a language without a reading hint too`() {
        prefs.sourceLang = "en"
        prefs.iconHoldAction = HoldAction.CHANGE_GAME_LANGUAGE
        prefs.iconTapAction = TapAction.CHANGE_GAME_LANGUAGE
        val page = open()
        assertEquals(
            listOf(
                capture to false, showTranslations to false, quickMenu to false, toggle to false,
                changeLanguage to true, tapToLookup to false,
            ),
            rows(page, IconGestureSectionKind.HOLD),
        )
        assertEquals(
            listOf(quickMenu to false, capture to false, toggle to false, changeLanguage to true, tapToLookup to false),
            rows(page, IconGestureSectionKind.TAP),
        )
    }

    @Test fun `tap-to-lookup is checked where bound, on a language without a reading hint too`() {
        prefs.sourceLang = "en"
        prefs.iconHoldAction = HoldAction.TAP_TO_LOOKUP
        prefs.iconTapAction = TapAction.TAP_TO_LOOKUP
        val page = open()
        assertEquals(
            listOf(
                capture to false, showTranslations to false, quickMenu to false, toggle to false,
                changeLanguage to false, tapToLookup to true,
            ),
            rows(page, IconGestureSectionKind.HOLD),
        )
        assertEquals(
            listOf(quickMenu to false, capture to false, toggle to false, changeLanguage to false, tapToLookup to true),
            rows(page, IconGestureSectionKind.TAP),
        )
    }

    @Test fun `a language changed while the page is open re-renders it`() {
        prefs.sourceLang = "ja"
        val page = open()
        prefs.sourceLang = "en"
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(
            listOf(
                capture to false, showTranslations to false, quickMenu to true, toggle to false,
                changeLanguage to false, tapToLookup to false,
            ),
            rows(page, IconGestureSectionKind.HOLD),
        )
        assertEquals(
            listOf(quickMenu to false, capture to false, toggle to false, changeLanguage to false, tapToLookup to true),
            rows(page, IconGestureSectionKind.TAP),
        )
    }

    private fun open(): Activity {
        val page = Robolectric.buildActivity(IconGesturesSettingsActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        return page
    }

    /** A gesture panel's choice rows in order: title, and whether it's selected. */
    private fun rows(page: Activity, kind: IconGestureSectionKind): List<Pair<String, Boolean>> =
        (page as IconGesturesSettingsActivity).sections
            .first { it.kind == kind }
            .choices
            .map { it.title to it.selected }
}
