package com.huabi.lens.ui

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.huabi.lens.Prefs
import kotlinx.coroutines.launch

/**
 * Appearance sub-page: theme-mode (System/Dark/Light) + accent-color pickers,
 * plus the "Readings in hover magnifier" switch, drawn as a retro Compose
 * screen ([AppearanceScreen]).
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

    override fun onContentCreated(savedInstanceState: Bundle?) {
        uiState = vm.state.value
        hoverReadings = Prefs(this).hoverMagnifierReadings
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
        )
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
