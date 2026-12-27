package com.huabi.lens.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.viewModels
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.huabi.lens.DragAction
import com.huabi.lens.HoldAction
import com.huabi.lens.IconGestureBindings
import com.huabi.lens.R
import com.huabi.lens.TapAction
import com.huabi.lens.ui.retro.IconGestureSection
import com.huabi.lens.ui.retro.IconGesturesScreen
import com.huabi.lens.ui.retro.iconGesturePickerUi
import kotlinx.coroutines.launch

/**
 * Floating-icon gesture picker, drawn by the retro Compose [IconGesturesScreen].
 *
 * Tap, Hold and Drag each get their own panel with a plain how-to line and one
 * selectable row per offered action, each with a one-line description of what
 * happens. A pick writes through to [Prefs] at once, so there is no Save step.
 * Leaving with no gesture bound to the quick menu asks for confirmation in
 * the same retro dialog; Reset restores the shipped Tap/Hold/Drag defaults.
 */
class IconGesturesSettingsActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    private val vm: IconGesturesSettingsViewModel by viewModels()

    /** The current bindings, mirrored into Compose state by the collector. */
    private var bindings by mutableStateOf<IconGestureBindings?>(null)
    private var showMenuWarning by mutableStateOf(false)

    /** The page model, for Robolectric row tests. */
    @VisibleForTesting
    internal val sections: List<IconGestureSection>
        get() = iconGesturePickerUi(this, bindings ?: vm.state.value).sections

    override fun onContentCreated(savedInstanceState: Bundle?) {
        bindings = vm.state.value
        showMenuWarning = false
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.state.collect { bindings = it }
            }
        }
        onBackPressedDispatcher.addCallback(this) { confirmLeaveOrFinish() }
    }

    @Composable
    override fun ComposeContent() {
        val current = bindings ?: vm.state.value
        IconGesturesScreen(
            bindings = current,
            warningVisible = showMenuWarning,
            onBack = ::confirmLeaveOrFinish,
            onPickDrag = vm::setDragAction,
            onPickHold = vm::setHoldAction,
            onPickTap = vm::setTapAction,
            onResetDefaults = ::resetDefaults,
            onDismissWarning = { showMenuWarning = false },
            onLeaveAnyway = {
                showMenuWarning = false
                finish()
            },
        )
    }

    private fun resetDefaults() {
        vm.setDragAction(DragAction.DEFAULT)
        vm.setHoldAction(HoldAction.DEFAULT)
        vm.setTapAction(TapAction.DEFAULT)
        Toast.makeText(this, R.string.icon_gestures_reset_done, Toast.LENGTH_SHORT).show()
    }

    private fun confirmLeaveOrFinish() {
        if (vm.state.value.quickMenuReachable) {
            finish()
        } else {
            showMenuWarning = true
        }
    }
}
