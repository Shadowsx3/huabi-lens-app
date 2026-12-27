package com.huabi.lens.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.IconGestureBindings
import com.huabi.lens.R
import com.huabi.lens.language.HintTextKind
import com.huabi.lens.ui.retro.IconGestureSectionKind
import com.huabi.lens.ui.retro.iconGesturePickerUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Home's floating-icon legend uses plain words for the actual default bindings. */
@RunWith(RobolectricTestRunner::class)
class HomeGestureLegendTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun defaultTapAndDragUsePlainHomeDescriptions() {
        val tapAction = ctx.getString(R.string.icon_action_tap_to_lookup)
        val tapLegend = homeGestureActionText(ctx, R.string.icon_gesture_tap, tapAction)
        assertEquals(ctx.getString(R.string.home_gesture_action_tap), tapLegend)
        assertFalse(tapLegend.contains("Enable"))

        val dragAction = ctx.getString(R.string.icon_action_lookup_words)
        val dragLegend = homeGestureActionText(ctx, R.string.icon_gesture_drag, dragAction)
        assertEquals(ctx.getString(R.string.home_gesture_action_drag), dragLegend)
        assertFalse(dragLegend.contains("Hover"))
    }


    @Test fun pickerListsTapHoldDragWithPlainTitlesAndDescriptions() {
        val bindings = IconGestureBindings.resolve(
            com.huabi.lens.DragAction.DEFAULT,
            com.huabi.lens.HoldAction.DEFAULT,
            com.huabi.lens.TapAction.DEFAULT,
            HintTextKind.FURIGANA,
        )
        val ui = iconGesturePickerUi(ctx, bindings)
        assertEquals(
            listOf(IconGestureSectionKind.TAP, IconGestureSectionKind.HOLD, IconGestureSectionKind.DRAG),
            ui.sections.map { it.kind },
        )
        val tap = ui.sections.first { it.kind == IconGestureSectionKind.TAP }.choices
        val tapDefault = tap.single { it.selected }
        assertEquals(ctx.getString(R.string.icon_action_tap_to_lookup), tapDefault.title)
        assertFalse(tapDefault.title.startsWith("Enable"))
        assertTrue(tapDefault.description.isNotBlank())
        assertTrue("every offered action explains itself", ui.sections.flatMap { it.choices }.all { it.description.isNotBlank() })
        assertEquals(ctx.getString(R.string.icon_gestures_how_tap), ui.sections.first().how)
        assertEquals(null, ui.readingNote)
        assertFalse(ui.quickMenuWarning)
    }

    @Test fun pickerExplainsReadingActionsWithoutAHintAndWarnsWithoutQuickMenu() {
        val bindings = IconGestureBindings.resolve(
            com.huabi.lens.DragAction.DEFAULT,
            com.huabi.lens.HoldAction.TOGGLE_AUTO_TRANSLATE,
            com.huabi.lens.TapAction.CAPTURE_SCREEN,
            HintTextKind.NONE,
        )
        val ui = iconGesturePickerUi(ctx, bindings)
        assertEquals(ctx.getString(R.string.icon_gestures_no_reading_note), ui.readingNote)
        assertTrue(ui.quickMenuWarning)
        assertTrue(ui.sections.flatMap { it.choices }.none { it.title.contains("furigana", ignoreCase = true) })
    }

    @Test fun holdDefaultAndCustomBindingsKeepTheirLocalizedTitles() {
        val holdAction = ctx.getString(R.string.icon_action_open_quick_menu)
        assertEquals(
            holdAction,
            homeGestureActionText(ctx, R.string.icon_gesture_hold, holdAction),
        )
        // A customised tap binding keeps the picker's title.
        val custom = ctx.getString(R.string.icon_action_toggle_auto_translate)
        assertEquals(
            custom,
            homeGestureActionText(ctx, R.string.icon_gesture_tap, custom),
        )
        // A desktop-only title is never used for the drag default now.
        val pullOut = ctx.getString(R.string.icon_action_pull_out_window)
        assertEquals(
            pullOut,
            homeGestureActionText(ctx, R.string.icon_gesture_drag, pullOut),
        )
    }
}
