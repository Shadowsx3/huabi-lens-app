package com.huabi.lens.ui

import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.viewModels
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.huabi.lens.HuabiAccessibilityService
import com.huabi.lens.OverlayMode
import com.huabi.lens.R
import kotlinx.coroutines.launch

/**
 * Hotkeys sub-page: the relocated "Add Quick Settings tile" cell + the
 * translation / furigana-pinyin hotkey rows, drawn as a retro Compose screen
 * ([HotkeysScreen]).
 *
 * Renders from [HotkeysSettingsViewModel.state] (prefs are the source of
 * truth). The interactive bits stay Activity-side: the a11y gate
 * ([showAccessibilityRequiredAlert]), the key-capture [HotkeySetupDialog]
 * (shown on this Activity's fragment manager), and the StatusBarManager tile
 * request. A hotkey set/cleared, or the tile being added, writes prefs via the
 * VM and the rows re-render through the observed flow.
 */
class HotkeysSettingsActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    private val vm: HotkeysSettingsViewModel by viewModels()

    private var ui by mutableStateOf(HotkeysScreenState())

    /** Test hook: the screen state currently rendered (same state Compose draws). */
    @VisibleForTesting
    internal val screenState: HotkeysScreenState get() = ui

    override fun onContentCreated(savedInstanceState: Bundle?) {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.state.collect { render(it) }
            }
        }
    }

    @Composable
    override fun ComposeContent() {
        HotkeysScreen(
            state = ui,
            onBack = { finish() },
            onAddQuickTile = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) requestAddTile()
            },
        )
    }

    private fun render(state: HotkeysUiState) {
        val sections = buildList {
            // Translations section: hold-to-show, tap-to-toggle-auto,
            // capture, the game-language change and tap-to-lookup.
            add(
                HotkeySectionUi(
                    title = getString(R.string.hotkey_section_translations),
                    rows = listOf(
                        hotkeyRow(
                            key = "translation",
                            title = getString(R.string.hotkey_show_translations_title),
                            hotkey = state.translationHotkey,
                            dialogTitle = getString(R.string.hotkey_show_translations_dialog_title),
                            onSet = vm::setTranslationHotkey,
                            onClear = vm::clearTranslationHotkey,
                        ),
                        hotkeyRow(
                            key = "translation_tap",
                            title = getString(R.string.hotkey_auto_translation_title),
                            hotkey = state.translationTapHotkey,
                            dialogTitle = getString(R.string.hotkey_auto_translation_dialog_title),
                            onSet = vm::setTranslationTapHotkey,
                            onClear = vm::clearTranslationTapHotkey,
                        ),
                        hotkeyRow(
                            key = "capture_tap",
                            title = getString(R.string.hotkey_capture_screen_title),
                            hotkey = state.captureTapHotkey,
                            dialogTitle = getString(R.string.hotkey_capture_screen_dialog_title),
                            onSet = vm::setCaptureTapHotkey,
                            onClear = vm::clearCaptureTapHotkey,
                        ),
                        hotkeyRow(
                            key = "change_game_language",
                            title = getString(R.string.icon_action_change_game_language),
                            hotkey = state.changeGameLanguageTapHotkey,
                            dialogTitle = getString(R.string.icon_action_change_game_language),
                            onSet = vm::setChangeGameLanguageTapHotkey,
                            onClear = vm::clearChangeGameLanguageTapHotkey,
                        ),
                        hotkeyRow(
                            key = "tap_to_lookup",
                            title = getString(R.string.icon_action_tap_to_lookup),
                            hotkey = state.tapToLookupTapHotkey,
                            dialogTitle = getString(R.string.icon_action_tap_to_lookup),
                            onSet = vm::setTapToLookupTapHotkey,
                            onClear = vm::clearTapToLookupTapHotkey,
                        ),
                    ),
                )
            )
            // Reading-hint section (Furigana / Pinyin / ...): whole section is
            // hidden for source languages without a reading hint; the group
            // header is the resolved hint name.
            if (state.showFuriganaSection) {
                val hintLabel = getString(OverlayMode.FURIGANA.labelRes(state.hintKind))
                add(
                    HotkeySectionUi(
                        title = hintLabel,
                        rows = listOf(
                            hotkeyRow(
                                key = "hint",
                                title = getString(R.string.hotkey_show_hint_title, hintLabel),
                                hotkey = state.furiganaHotkey,
                                dialogTitle = getString(R.string.hotkey_show_hint_dialog_title, hintLabel),
                                onSet = vm::setFuriganaHotkey,
                                onClear = vm::clearFuriganaHotkey,
                            ),
                            hotkeyRow(
                                key = "hint_tap",
                                title = getString(R.string.hotkey_auto_hint_title, hintLabel),
                                hotkey = state.furiganaTapHotkey,
                                dialogTitle = getString(R.string.hotkey_auto_hint_dialog_title, hintLabel),
                                onSet = vm::setFuriganaTapHotkey,
                                onClear = vm::clearFuriganaTapHotkey,
                            ),
                        ),
                    )
                )
            }
        }
        ui = HotkeysScreenState(
            showQuickTile = state.addTileVisible,
            quickTileAdded = state.tileAdded,
            sections = sections,
        )
    }

    /**
     * One row from its stored combo. The switch reflects "configured";
     * turning it on gates on the a11y service then opens the key-capture
     * dialog, turning it off clears the combo.
     */
    private fun hotkeyRow(
        key: String,
        title: String,
        hotkey: String,
        dialogTitle: String,
        onSet: (String) -> Unit,
        onClear: () -> Unit,
    ): HotkeyRowUi {
        val subtitle = if (hotkey.isNotEmpty()) {
            SupportText.formatHotkey(hotkey) {
                KeyEvent.keyCodeToString(it).removePrefix("KEYCODE_")
            }
        } else {
            getString(R.string.hotkey_not_set_subtitle)
        }
        return HotkeyRowUi(
            key = key,
            title = title,
            subtitle = subtitle,
            configured = hotkey.isNotEmpty(),
            onToggle = {
                if (hotkey.isNotEmpty()) {
                    onClear()
                } else {
                    requestHotkey(dialogTitle, onSet)
                }
            },
        )
    }

    private fun requestHotkey(dialogTitle: String, onSet: (String) -> Unit) {
        // Hotkeys are detected via AccessibilityService.onKeyEvent — the
        // capture dialog can't read keystrokes without the service.
        if (!HuabiAccessibilityService.isEnabled(this)) {
            showAccessibilityRequiredAlert(AccessibilityRequirement.HOTKEY)
            return
        }
        HotkeySetupDialog.newInstance(dialogTitle).apply {
            onHotkeySet = { keyCodes -> onSet(keyCodes.joinToString("+")) }
        }.show(supportFragmentManager, "hotkey_setup")
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun requestAddTile() {
        // Error / not-added: the cell stays visible so the user can retry.
        QuickTile.requestAdd(this) { vm.markQuickTileAdded() }
    }
}
