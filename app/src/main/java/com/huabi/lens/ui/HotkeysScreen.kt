package com.huabi.lens.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.huabi.lens.R
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroSupportCard
import com.huabi.lens.ui.retro.RetroSupportRow
import com.huabi.lens.ui.retro.RetroSupportScaffold
import com.huabi.lens.ui.retro.RetroSupportWindow
import com.huabi.lens.ui.retro.RetroToggle

/** One hotkey row (title, "set" combo or "Not set", switch state). */
data class HotkeyRowUi(
    val key: String,
    val title: String,
    val subtitle: String,
    val configured: Boolean,
    val onToggle: () -> Unit,
)

/** A titled group of hotkey rows (Translations, or the reading-hint group). */
data class HotkeySectionUi(
    val title: String,
    val rows: List<HotkeyRowUi>,
)

/** State of the retro Hotkeys page, built from [HotkeysUiState]. */
data class HotkeysScreenState(
    val showQuickTile: Boolean = false,
    val quickTileAdded: Boolean = false,
    val sections: List<HotkeySectionUi> = emptyList(),
)

/**
 * Retro Hotkeys settings page: the relocated "Add Quick Settings tile" cell
 * (shown on API 33+), the Translations hotkey group and, when the source
 * language has a reading hint, the hint group (Furigana / Pinyin / ...).
 * Each row's switch mirrors "configured"; tapping toggles through the same
 * a11y gate + key-capture dialog as before.
 */
@Composable
fun HotkeysScreen(
    state: HotkeysScreenState,
    onBack: () -> Unit,
    onAddQuickTile: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroSupportScaffold(
        title = stringResource(R.string.settings_cell_hotkeys),
        titleBarColor = retro.titlePink,
        iconRes = R.drawable.ic_game_controller,
        onBack = onBack,
    ) {
        if (state.showQuickTile) {
            val addTile: (() -> Unit)? = if (state.quickTileAdded) null else onAddQuickTile
            RetroSupportCard {
                RetroSupportRow(
                    title = stringResource(R.string.quick_tile_add_row_title),
                    subtitle = stringResource(
                        if (state.quickTileAdded) R.string.quick_tile_added_row_subtitle
                        else R.string.quick_tile_add_row_subtitle,
                    ),
                    iconRes = if (state.quickTileAdded) R.drawable.ic_check else R.drawable.ic_add,
                    badgeFill = if (state.quickTileAdded) retro.accent else retro.panelSoft,
                    iconTint = if (state.quickTileAdded) retro.titleInk else retro.textMuted,
                    onClick = addTile,
                )
            }
        }

        state.sections.forEachIndexed { sectionIndex, section ->
            RetroSupportWindow(
                title = section.title,
                titleBarColor = if (sectionIndex == 0) retro.titleTeal else retro.titleOrange,
                iconRes = if (sectionIndex == 0) R.drawable.ic_translate else R.drawable.ic_dictionary,
            ) {
                Column(Modifier.padding(vertical = 2.dp)) {
                    section.rows.forEachIndexed { rowIndex, row ->
                        if (rowIndex > 0) {
                            PixelRule(
                                color = retro.divider,
                                modifier = Modifier.padding(horizontal = 13.dp),
                            )
                        }
                        RetroSupportRow(
                            title = row.title,
                            subtitle = row.subtitle,
                            role = Role.Switch,
                            onClick = row.onToggle,
                            trailing = { RetroToggle(checked = row.configured) },
                        )
                    }
                }
            }
        }
    }
}
