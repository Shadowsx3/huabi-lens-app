package com.huabi.lens.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.huabi.lens.applyEdgeToEdge
import com.huabi.lens.applyTheme
import com.huabi.lens.isEffectivelyDark
import com.huabi.lens.language.SourceLangId

/**
 * Retro Compose language picker Activity. The screen is styled like the
 * Compose home/onboarding ([LanguagePickerScreen], [HuabiHomeTheme]), while
 * all page data and the select → download → preload → persist / delete state
 * machine stay in [LanguagePickerBinder] (shared with the floating
 * [OverlayWorkspace]'s over-game presentation) and [TargetPackInstaller].
 *
 * Modes:
 *  - [MODE_SOURCE] (default): game/source language list; commits
 *    [com.huabi.lens.Prefs.sourceLang], notifies [selectionDelegate], finishes.
 *  - [MODE_TARGET]: translation-target list (including the four Chinese
 *    script variants); commits `Prefs.setTarget`, notifies
 *    [selectionDelegate], finishes.
 *  - [MODE_PICK_SOURCE]: standalone result-returning picker; sets
 *    [EXTRA_PICKED_CODE] ("" = Any) with RESULT_OK, no Prefs write, no
 *    download. Cancel/back leaves RESULT_CANCELED.
 *  - [EXTRA_ONBOARDING]: MainActivity's onboarding launch flag; back simply
 *    finishes so MainActivity's onResume re-check re-launches on the next
 *    unfinished step.
 */
class LanguageSetupActivity : ComponentActivity() {

    private val uiState by lazy { LanguagePickerUiState() }

    // Compose-hosted installer: same download/preload/single-flight/cancel
    // state machine as the legacy Activity/workspace hosts, but progress and
    // errors are rendered by LanguagePickerUiState as retro Compose overlays.
    private val targetInstaller by lazy {
        TargetPackInstaller(
            this,
            lifecycleScope,
            onProgress = { title, onDismiss -> uiState.beginProgress(title, onDismiss) },
            onError = { reason -> uiState.showError(reason) },
            onToast = { text ->
                Toast.makeText(this@LanguageSetupActivity, text, Toast.LENGTH_LONG).show()
            },
        )
    }

    private val activityUi by lazy { ActivityUi() }

    private val binder by lazy {
        LanguagePickerBinder(
            ctx = this,
            scope = lifecycleScope,
            installer = targetInstaller,
            ui = activityUi,
            composeHost = activityUi,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must run before super.onCreate so the first composition resolves
        // ?attr/pt* against the user's selected palette + accent instead of
        // the manifest's Theme.Huabi default.
        applyTheme(this)
        applyEdgeToEdge(this)
        super.onCreate(savedInstanceState)
        // Same wallpaper gradient as Compose onboarding behind the transparent
        // edge-to-edge system bars, so there is no flash/seam while the
        // Compose wallpaper draws over it.
        window.setBackgroundDrawable(onboardingWindowBackground(isEffectivelyDark(this)))

        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_SOURCE
        // Read so the onboarding contract stays explicit: back from an
        // onboarding launch finishes the picker and lets MainActivity re-check
        // readiness on resume (same as normal mode, which also has one page).
        val pickCurrentCode = intent.getStringExtra(EXTRA_PICK_CURRENT)
        val pickTitle = intent.getStringExtra(EXTRA_PICK_TITLE)

        setContent {
            HuabiHomeTheme {
                LanguagePickerScreen(
                    mode = mode,
                    pickCurrentCode = pickCurrentCode,
                    pickTitle = pickTitle,
                    binder = binder,
                    state = uiState,
                    onPickSource = { code ->
                        setResult(RESULT_OK, Intent().putExtra(EXTRA_PICKED_CODE, code.orEmpty()))
                        finish()
                    },
                    onBack = { handleBack() },
                )
            }
        }
    }

    override fun onDestroy() {
        binder.cancel()
        super.onDestroy()
    }

    /** Back from the chrome or system back (when no overlay is open). There
     *  is one page per launch, so normal and onboarding modes both finish;
     *  onboarding returns to the welcome page via MainActivity.onResume. */
    private fun handleBack() {
        finish()
    }

    /** The Activity host's side of the binder seams. */
    private inner class ActivityUi : LanguagePickerBinder.Ui, LanguagePickerBinder.ComposeHost {
        override fun setTitle(title: String) {
            uiState.title = title
        }

        override fun openProgress(
            title: String,
            onDismiss: (DismissReason) -> Unit,
        ): PickerProgressHandle = uiState.beginProgress(title, onDismiss)

        override fun confirmDelete(
            title: String,
            message: String,
            confirmLabel: String,
            onConfirm: () -> Unit,
        ) {
            uiState.showConfirm(title, message, confirmLabel, onConfirm)
        }

        override fun progress(title: String, onDismiss: (DismissReason) -> Unit): OverlayProgress {
            // Unreachable while composeHost is supplied (all binder progress
            // goes through ComposeHost.openProgress). Fail loudly if a future
            // View-only path bypasses the Compose host seam. Use `throw`
            // explicitly: the member `error(String)` below would otherwise
            // shadow kotlin.error here.
            throw IllegalStateException("Compose language picker must open progress through ComposeHost")
        }

        override fun error(reason: String) {
            uiState.showError(reason)
        }

        override fun toast(text: String) {
            Toast.makeText(this@LanguageSetupActivity, text, Toast.LENGTH_LONG).show()
        }

        override fun present(builder: OverlayAlert.Builder) {
            // Delete confirmations arrive through ComposeHost.confirmDelete;
            // no stock OverlayAlert is shown in the Compose picker.
        }

        override fun refresh() {
            uiState.refresh()
        }

        override fun onSourceDone(id: SourceLangId) {
            selectionDelegate?.onSourceSelectionDone(id)
            finish()
        }

        override fun onTargetDone(code: String) {
            selectionDelegate?.onTargetSelectionDone(code)
            finish()
        }
    }

    interface Delegate {
        fun onSourceSelectionDone(sourceId: SourceLangId)
        fun onTargetSelectionDone(targetCode: String)
    }

    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_ONBOARDING = "onboarding"
        const val MODE_SOURCE = "source"
        const val MODE_TARGET = "target"

        /** Standalone result-returning picker. Stays Activity-only: its sole
         *  caller (YomitanDictionaryDetailActivity) is an in-app screen using
         *  the activity-result contract. */
        const val MODE_PICK_SOURCE = "pick_source"
        private const val EXTRA_PICK_CURRENT = "pick_current"
        private const val EXTRA_PICK_TITLE = "pick_title"

        /** Result extra of [MODE_PICK_SOURCE]: the picked [SourceLangId.code],
         *  or "" when the user chose Any. Absent on cancel (back). */
        const val EXTRA_PICKED_CODE = "picked_code"

        var selectionDelegate: Delegate? = null

        fun launch(context: Context, mode: String) {
            context.startActivity(
                Intent(context, LanguageSetupActivity::class.java)
                    .putExtra(EXTRA_MODE, mode)
            )
        }

        /** Intent for [MODE_PICK_SOURCE]: a pure pick-a-source-language page
         *  that returns [EXTRA_PICKED_CODE] instead of committing anything
         *  globally. [currentCode] draws the checkmark (null/blank = the Any
         *  row); [title] is the toolbar title. */
        fun pickSourceIntent(context: Context, currentCode: String?, title: String): Intent =
            Intent(context, LanguageSetupActivity::class.java)
                .putExtra(EXTRA_MODE, MODE_PICK_SOURCE)
                .putExtra(EXTRA_PICK_CURRENT, currentCode)
                .putExtra(EXTRA_PICK_TITLE, title)
    }
}
