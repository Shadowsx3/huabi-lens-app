package com.huabi.lens.ui.retro

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.DragAction
import com.huabi.lens.HoldAction
import com.huabi.lens.IconAction
import com.huabi.lens.IconGestureBindings
import com.huabi.lens.R
import com.huabi.lens.TapAction
import com.huabi.lens.language.HintTextKind

/** One gesture panel on the floating-icon picker: Tap, Hold or Drag. */
enum class IconGestureSectionKind(
    @DrawableRes val iconRes: Int,
    @StringRes val titleRes: Int,
    @StringRes val howRes: Int,
) {
    TAP(R.drawable.ic_touch_app, R.string.icon_gesture_tap, R.string.icon_gestures_how_tap),
    HOLD(R.drawable.ic_touch_long, R.string.icon_gesture_hold, R.string.icon_gestures_how_hold),
    DRAG(R.drawable.ic_touch_triple, R.string.icon_gesture_drag, R.string.icon_gestures_how_drag),
}

/** One selectable action row: its plain title and a one-line explanation. */
data class IconGestureChoice(
    val action: IconAction,
    val title: String,
    val description: String,
    val selected: Boolean,
)

/** A gesture panel with its how-to line and offered choices. */
data class IconGestureSection(
    val kind: IconGestureSectionKind,
    val title: String,
    val how: String,
    val choices: List<IconGestureChoice>,
)

/** Pure page model for the floating-icon gesture picker, testable off-device. */
data class IconGesturePickerUi(
    val title: String,
    val intro: String,
    val sections: List<IconGestureSection>,
    val readingNote: String?,
    val quickMenuWarning: Boolean,
    val warningTitle: String,
    val warningBody: String,
    val resetLabel: String,
    val leaveAnyway: String,
    val keepEditing: String,
)

/** Plain-language explanation for one action, named after the reading hint
 *  when the action is the furigana/pinyin swap. */
@StringRes
private fun descriptionRes(action: IconAction, hint: HintTextKind): Int = when (action) {
    DragAction.LOOKUP_WORDS -> R.string.icon_action_lookup_words_desc
    DragAction.PULL_OUT_WINDOW -> R.string.icon_action_pull_out_window_desc
    HoldAction.CAPTURE_SCREEN, TapAction.CAPTURE_SCREEN -> R.string.icon_action_capture_screen_desc
    HoldAction.SHOW_TRANSLATIONS -> R.string.icon_action_show_translations_desc
    HoldAction.OPEN_QUICK_MENU, TapAction.OPEN_QUICK_MENU -> R.string.icon_action_open_quick_menu_desc
    HoldAction.TOGGLE_AUTO_TRANSLATE, TapAction.TOGGLE_AUTO_TRANSLATE ->
        R.string.icon_action_toggle_auto_translate_desc
    HoldAction.SWAP_OVERLAY_MODE, TapAction.SWAP_OVERLAY_MODE ->
        if (hint == HintTextKind.PINYIN) R.string.icon_action_swap_pinyin_desc
        else R.string.icon_action_swap_furigana_desc
    HoldAction.CHANGE_GAME_LANGUAGE, TapAction.CHANGE_GAME_LANGUAGE ->
        R.string.icon_action_change_game_language_desc
    HoldAction.TAP_TO_LOOKUP, TapAction.TAP_TO_LOOKUP -> R.string.icon_action_tap_to_lookup_desc
}

private fun <A : IconAction> choicesFor(
    ctx: Context,
    candidates: List<A>,
    bound: A,
    hint: HintTextKind,
): List<IconGestureChoice> = candidates
    .filter { it.isOfferedOn(hint) }
    .map { action ->
        IconGestureChoice(
            action = action,
            title = ctx.getString(action.titleRes(hint)),
            description = ctx.getString(descriptionRes(action, hint)),
            selected = action == bound,
        )
    }

/**
 * Builds the complete gesture picker page model: Tap first (the main touch),
 * then Hold, then Drag. Every offered action carries its clear title and a
 * one-line explanation of what actually happens, so changing Tap or Hold
 * never asks the reader to decode a toggle name.
 */
fun iconGesturePickerUi(ctx: Context, bindings: IconGestureBindings): IconGesturePickerUi {
    val hint = bindings.hint
    val sections = listOf(
        IconGestureSection(
            kind = IconGestureSectionKind.TAP,
            title = ctx.getString(R.string.icon_gesture_tap),
            how = ctx.getString(R.string.icon_gestures_how_tap),
            choices = choicesFor(ctx, TapAction.entries, bindings.tap, hint),
        ),
        IconGestureSection(
            kind = IconGestureSectionKind.HOLD,
            title = ctx.getString(R.string.icon_gesture_hold),
            how = ctx.getString(R.string.icon_gestures_how_hold),
            choices = choicesFor(ctx, HoldAction.entries, bindings.hold, hint),
        ),
        IconGestureSection(
            kind = IconGestureSectionKind.DRAG,
            title = ctx.getString(R.string.icon_gesture_drag),
            how = ctx.getString(R.string.icon_gestures_how_drag),
            choices = choicesFor(ctx, DragAction.entries, bindings.drag, hint),
        ),
    )
    return IconGesturePickerUi(
        title = ctx.getString(R.string.icon_gestures_title),
        intro = ctx.getString(R.string.icon_gestures_intro),
        sections = sections,
        readingNote = if (hint == HintTextKind.NONE) {
            ctx.getString(R.string.icon_gestures_no_reading_note)
        } else {
            null
        },
        quickMenuWarning = !bindings.quickMenuReachable,
        warningTitle = ctx.getString(R.string.icon_gestures_quick_menu_missing),
        warningBody = ctx.getString(R.string.icon_gestures_quick_menu_missing_body),
        resetLabel = ctx.getString(R.string.icon_gestures_reset),
        leaveAnyway = ctx.getString(R.string.icon_gestures_leave_anyway),
        keepEditing = ctx.getString(R.string.icon_gestures_keep_editing),
    )
}

/**
 * The retro floating-icon gesture picker. Changes write through as soon as a
 * row is picked; Reset restores the Tap/Hold/Drag defaults. Leaving without
 * any gesture bound to the quick menu asks for confirmation in the same retro
 * dialog style.
 */
@Composable
fun IconGesturesScreen(
    bindings: IconGestureBindings,
    warningVisible: Boolean,
    onBack: () -> Unit,
    onPickDrag: (DragAction) -> Unit,
    onPickHold: (HoldAction) -> Unit,
    onPickTap: (TapAction) -> Unit,
    onResetDefaults: () -> Unit,
    onDismissWarning: () -> Unit,
    onLeaveAnyway: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val ctx = LocalContext.current
    val ui = remember(ctx, bindings) { iconGesturePickerUi(ctx, bindings) }
    RetroSupportScaffold(
        title = ui.title,
        titleBarColor = retro.titleTeal,
        iconRes = R.drawable.ic_gesture_select,
        onBack = onBack,
        bottomBar = {
            RetroSupportButton(
                text = ui.resetLabel,
                onClick = onResetDefaults,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            )
        },
    ) {
        RetroSupportNote(text = ui.intro)

        if (ui.quickMenuWarning) {
            RetroSupportCard {
                Column(
                    Modifier.padding(horizontal = 13.dp, vertical = 11.dp),
                ) {
                    Text(
                        text = ui.warningTitle,
                        color = retro.warningInk,
                        fontSize = 14.sp,
                        fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                        lineHeight = RetroTypography.lineHeightSp(14f, 19f, thai).sp,
                    )
                    Text(
                        text = ui.warningBody,
                        color = retro.text,
                        fontSize = 12.sp,
                        lineHeight = RetroTypography.lineHeightSp(12f, 18f, thai).sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }

        ui.sections.forEachIndexed { index, section ->
            val barColor = when (section.kind) {
                IconGestureSectionKind.TAP -> retro.titleYellow
                IconGestureSectionKind.HOLD -> retro.titlePink
                IconGestureSectionKind.DRAG -> retro.titleOrange
            }
            RetroSupportWindow(
                title = section.title,
                titleBarColor = barColor,
                iconRes = section.kind.iconRes,
            ) {
                Text(
                    text = section.how,
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = RetroTypography.lineHeightSp(12f, 17f, thai).sp,
                    modifier = Modifier.padding(start = 13.dp, end = 13.dp, top = 10.dp, bottom = 3.dp),
                )
                Column(Modifier.fillMaxWidth().selectableGroup()) {
                    section.choices.forEachIndexed { choiceIndex, choice ->
                        if (choiceIndex > 0) {
                            PixelRule(
                                color = retro.divider,
                                modifier = Modifier.padding(horizontal = 13.dp),
                            )
                        }
                        RetroSupportRow(
                            title = choice.title,
                            subtitle = choice.description,
                            selected = choice.selected,
                            role = Role.RadioButton,
                            onClick = {
                                when (val action = choice.action) {
                                    is DragAction -> onPickDrag(action)
                                    is HoldAction -> onPickHold(action)
                                    is TapAction -> onPickTap(action)
                                }
                            },
                        )
                    }
                }
            }
            if (index == ui.sections.lastIndex && ui.readingNote != null) {
                Text(
                    text = ui.readingNote,
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = RetroTypography.lineHeightSp(12f, 17f, thai).sp,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }

    if (warningVisible) {
        RetroAlertDialog(
            title = ui.warningTitle,
            message = ui.warningBody,
            confirmLabel = ui.leaveAnyway,
            onConfirm = onLeaveAnyway,
            dismissLabel = ui.keepEditing,
            onDismiss = onDismissWarning,
            iconRes = R.drawable.ic_warning_triangle,
            titleBarColor = retro.titleYellow,
            confirmFill = retro.danger,
            confirmTextColor = onFillInk(retro.danger),
        )
    }
}
