package com.huabi.lens.ui

import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.huabi.lens.Prefs
import com.huabi.lens.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Appearance sub-page: theme-mode (System/Dark/Light) + accent-color pickers,
 * the "Readings in hover magnifier" switch and per-language font import, drawn
 * as a retro Compose screen ([AppearanceScreen]).
 *
 * Renders from [AppearanceViewModel.state] (Prefs is the source of truth). A
 * selection writes the pref via the VM and `recreate()`s this Activity so
 * `applyTheme` re-resolves the palette + accent for a live preview, the same
 * recreate-per-change behavior the old XML page drove. MainActivity, sitting
 * behind this page, re-applies on its next onResume by diffing the
 * theme/accent prefs.
 */
class AppearanceSettingsActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    private val vm: AppearanceViewModel by viewModels()

    private var uiState by mutableStateOf(AppearanceUiState(ThemeMode.SYSTEM, AccentColor.Default))
    private var hoverReadings by mutableStateOf(false)
    private var fontSlots by mutableStateOf<List<AppearanceFontSlot>>(emptyList())
    private var fontMessage by mutableStateOf<String?>(null)
    private var pendingFontSlot by mutableStateOf<String?>(null)

    private val fontPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val slot = pendingFontSlot
        pendingFontSlot = null
        if (uri != null && slot != null) importFontFromPicker(slot, uri)
    }

    override fun onContentCreated(savedInstanceState: Bundle?) {
        uiState = vm.state.value
        hoverReadings = Prefs(this).hoverMagnifierReadings
        refreshFontSlots()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.state.collect { state ->
                    uiState = state
                }
            }
        }
    }

    @Composable
    override fun ComposeContent() {
        AppearanceScreen(
            state = uiState,
            hoverReadings = hoverReadings,
            onBack = { finish() },
            onThemeModeSelected = ::onThemeModeSelected,
            onAccentSelected = ::onAccentSelected,
            onHoverReadingsChange = { checked ->
                hoverReadings = checked
                Prefs(this).hoverMagnifierReadings = checked
            },
            fontSlots = fontSlots,
            fontMessage = fontMessage,
            onImportFont = ::openFontPicker,
            onRemoveFont = ::removeFont,
        )
    }

    private fun refreshFontSlots() {
        fontSlots = HuabiFonts.slots.map { slot ->
            AppearanceFontSlot(
                key = slot.key,
                label = getString(slot.labelRes),
                customName = HuabiFonts.customFontName(this, slot.key),
            )
        }
    }

    private fun openFontPicker(slot: String) {
        fontMessage = null
        pendingFontSlot = slot
        // "*/*" keeps ttf/otf/ttc selectable on every document provider; the
        // import validates the font signature before accepting the file.
        fontPicker.launch(arrayOf("*/*"))
    }

    private fun importFontFromPicker(slot: String, uri: Uri) {
        fontMessage = null
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                HuabiFonts.importFont(applicationContext, slot, uri)
            }
            fontMessage = when (result) {
                is HuabiFonts.ImportResult.Success ->
                    getString(R.string.settings_fonts_ready, result.displayName)
                is HuabiFonts.ImportResult.Failure -> getString(
                    when (result.error) {
                        HuabiFonts.ImportError.UNREADABLE -> R.string.settings_fonts_error_unreadable
                        HuabiFonts.ImportError.TOO_LARGE -> R.string.settings_fonts_error_too_large
                        HuabiFonts.ImportError.NOT_A_FONT -> R.string.settings_fonts_error_not_font
                        HuabiFonts.ImportError.INVALID_FONT -> R.string.settings_fonts_error_invalid
                    },
                )
            }
            refreshFontSlots()
        }
    }

    private fun removeFont(slot: String) {
        HuabiFonts.removeFont(applicationContext, slot)
        fontMessage = getString(R.string.settings_fonts_removed)
        refreshFontSlots()
    }

    private fun onThemeModeSelected(mode: ThemeMode) {
        if (vm.state.value.themeMode == mode) return
        vm.setThemeMode(mode)
        recreate()
    }

    private fun onAccentSelected(accent: AccentColor) {
        if (vm.state.value.accent == accent) return
        vm.setAccent(accent)
        recreate()
    }
}
