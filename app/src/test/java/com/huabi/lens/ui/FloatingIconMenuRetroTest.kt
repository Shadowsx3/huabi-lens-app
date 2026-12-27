package com.huabi.lens.ui

import android.content.Context
import android.graphics.PixelFormat
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.allViews
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.R
import com.huabi.lens.RegionEntry
import com.huabi.lens.overlay.OwnWindows
import com.huabi.lens.overlay.Sides
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The quick menu's retro console chrome: the title strip names the app, the
 * current auto mode and the capture region; the Auto toggle carries its mode
 * name and ON/OFF badge; the secondary actions are labelled; and the drag
 * hint follows the live state. Also the region name pill's clearance from the
 * card.
 */
@RunWith(RobolectricTestRunner::class)
class FloatingIconMenuRetroTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun menu() = FloatingIconMenu(ctx)

    private fun texts(menu: FloatingIconMenu): List<String> =
        menu.allViews.toList().filterIsInstance<TextView>().mapNotNull { it.text?.toString() }

    private fun field(menu: FloatingIconMenu, name: String): Any? =
        FloatingIconMenu::class.java.getDeclaredField(name).apply { isAccessible = true }.get(menu)

    private fun autoWithHint(hintRes: Int): String =
        ctx.getString(R.string.live_mode_auto_with_hint, ctx.getString(hintRes))

    @Test fun `header names the app, auto mode and region, and follows state changes`() {
        val menu = menu()
        val strings = texts(menu)
        assertTrue(strings.contains(ctx.getString(R.string.app_name)))
        assertTrue(
            "default mode is Auto Translate",
            strings.contains(ctx.getString(R.string.live_mode_auto_translate_label)),
        )
        assertTrue(
            "default region is Full screen",
            strings.contains(ctx.getString(R.string.region_default_full_screen)),
        )

        menu.hintModeLabel = ctx.getString(R.string.overlay_mode_option_definitions)
        assertTrue(texts(menu).contains(autoWithHint(R.string.overlay_mode_option_definitions)))

        menu.hintModeLabel = ctx.getString(R.string.overlay_mode_option_furigana)
        assertTrue(texts(menu).contains(autoWithHint(R.string.overlay_mode_option_furigana)))

        menu.activeRegion = RegionEntry("Dialogue box", 0.1f, 0.4f, 0.1f, 0.9f)
        assertTrue(texts(menu).contains("Dialogue box"))

        menu.activeRegion = null
        assertTrue(texts(menu).contains(ctx.getString(R.string.region_default_full_screen)))
    }

    @Test fun `auto button shows its mode and OFF when idle, and pause with ON when live`() {
        val menu = menu()
        val idle = texts(menu)
        assertTrue(idle.contains(ctx.getString(R.string.live_mode_auto_translate_label)))
        assertTrue(idle.contains(ctx.getString(R.string.floating_menu_state_off)))
        assertFalse(idle.contains(ctx.getString(R.string.floating_menu_state_on)))
        assertFalse(idle.contains(ctx.getString(R.string.live_mode_pause_auto_label)))

        menu.isLiveMode = true
        val live = texts(menu)
        assertTrue(live.contains(ctx.getString(R.string.live_mode_pause_auto_label)))
        assertTrue(live.contains(ctx.getString(R.string.floating_menu_state_on)))
        assertFalse(live.contains(ctx.getString(R.string.floating_menu_state_off)))
    }

    @Test fun `capture button label follows the active region`() {
        val menu = menu()
        fun capture(): String? = texts(menu).map { it.replace('\n', ' ') }.firstOrNull {
            it == ctx.getString(R.string.cd_detached_capture_screen) ||
                it == ctx.getString(R.string.floating_menu_capture_screen).replace('\n', ' ') ||
                it == ctx.getString(R.string.floating_menu_btn_capture_region).replace('\n', ' ')
        }
        assertEquals(
            ctx.getString(R.string.floating_menu_capture_screen).replace('\n', ' '),
            capture(),
        )
        menu.activeRegion = RegionEntry("", 0.1f, 0.5f, 0.1f, 0.9f)
        assertEquals(
            ctx.getString(R.string.floating_menu_btn_capture_region).replace('\n', ' '),
            capture(),
        )
    }

    @Test fun `secondary actions carry visible labels and exit flow swaps Hide to Turn Off`() {
        val menu = menu()
        val strings = texts(menu)
        assertTrue(strings.contains(ctx.getString(R.string.floating_menu_edit_region)))
        assertTrue(strings.contains(ctx.getString(R.string.nav_settings)))
        assertTrue(strings.contains(ctx.getString(R.string.floating_icon_close_label_hide)))
        assertFalse(strings.contains(ctx.getString(R.string.floating_icon_close_label_turn_off)))

        menu.exitFlow = true
        val after = texts(menu)
        assertTrue(after.contains(ctx.getString(R.string.floating_icon_close_label_turn_off)))
        assertFalse(after.contains(ctx.getString(R.string.floating_icon_close_label_hide)))
    }

    @Test fun `drag hint wording follows live mode`() {
        val menu = menu()
        assertTrue(texts(menu).contains(ctx.getString(R.string.floating_menu_hint_drag_capture)))
        assertFalse(texts(menu).contains(ctx.getString(R.string.floating_menu_hint_drag_live)))

        menu.isLiveMode = true
        assertTrue(texts(menu).contains(ctx.getString(R.string.floating_menu_hint_drag_live)))
        assertFalse(texts(menu).contains(ctx.getString(R.string.floating_menu_hint_drag_capture)))
    }

    @Test fun `degraded warning pill shows the low memory wording`() {
        val menu = menu()
        menu.setDegradedWarning(DegradedWarningKind.LowMemory)
        assertTrue(texts(menu).contains(ctx.getString(R.string.degraded_warning_low_memory)))
        assertEquals(View.VISIBLE, (field(menu, "degradedWarningView") as View).visibility)
    }

    @Test fun `region name pill stays clear of the menu card`() {
        val menu = menu()
        OwnWindows.manager(ctx)!!.addView(
            menu,
            WindowManager.LayoutParams(
                SCREEN_W, SCREEN_H,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT,
            ),
        )
        // A region whose top edge and centre sit under the card at the right
        // edge: the pill's default spot would draw over the menu.
        menu.activeRegion = RegionEntry("Dialogue", 0.45f, 0.90f, 0.70f, 1.0f)
        menu.positionNearIcon(
            SCREEN_W, SCREEN_H / 2, FloatingOverlayIcon.Edge.RIGHT,
            SCREEN_W, SCREEN_H, Sides.NONE, animateEntrance = false,
        )
        shadowOf(Looper.getMainLooper()).idle()

        val card = field(menu, "menuCard") as View
        val pill = field(menu, "regionNamePill") as? View
        assertNotNull("the region chrome shows a name pill", pill)
        val cardLp = card.layoutParams as FrameLayout.LayoutParams
        val pillLp = pill!!.layoutParams as FrameLayout.LayoutParams
        val intersects = pillLp.leftMargin < cardLp.leftMargin + card.measuredWidth &&
            pillLp.leftMargin + pill.measuredWidth > cardLp.leftMargin &&
            pillLp.topMargin < cardLp.topMargin + card.measuredHeight &&
            pillLp.topMargin + pill.measuredHeight > cardLp.topMargin
        assertFalse("region pill must not cover the menu card", intersects)
    }

    private companion object {
        const val SCREEN_W = 1604
        const val SCREEN_H = 720
    }
}
