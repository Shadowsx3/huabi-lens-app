package com.huabi.lens.processtext

import android.content.Intent
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import com.huabi.lens.OverlayMode
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.applyEdgeToEdge
import com.huabi.lens.TranslationCache
import com.huabi.lens.translation.GroupTranslator
import com.huabi.lens.isEffectivelyDark
import com.huabi.lens.model.TranslationLangContext
import com.huabi.lens.overlay.OverlayHost
import com.huabi.lens.ui.ActivitySheetHost
import com.huabi.lens.ui.CaptureResultGeometry
import com.huabi.lens.ui.CaptureResultOverlay
import com.huabi.lens.ui.LanguageSetupActivity
import com.huabi.lens.ui.TtsAlertTarget
import com.huabi.lens.overlay.OwnWindows

/**
 * ACTION_PROCESS_TEXT entry point: the system text-selection toolbar hands us
 * the selected string and we present the capture panel over the calling app.
 * The window is transparent — the caller stays visible where the frozen
 * screenshot would normally sit — so the panel runs with firmer fills
 * ([CaptureResultOverlay.opaqueBackgroundBoost]). No OCR, no screenshot:
 * [ProcessTextSession] drives the panel straight from the string, which also
 * keeps the "Show on screen" toggle hidden and Anki cards image-less.
 *
 * Runs in the CALLER's task (PROCESS_TEXT launches via startActivityForResult),
 * so every dismissal path lands the user back in the app they selected from.
 * We never return replacement text — EXTRA_PROCESS_TEXT_READONLY is ignored.
 */
class ProcessTextActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var text: String
    /** This surface's translate handshake over the process's one cache: a
     *  select-to-translate is a deliberate single text, translated as the
     *  service's deliberate paths are ([GroupTranslator.translateOnce]). */
    private val translator by lazy { GroupTranslator(this, TranslationCache.shared) }
    private var overlay: CaptureResultOverlay? = null

    /** The language triple the current session translated under — onResume
     *  re-runs the SAME text when the picker round trip changed it. Null
     *  until the panel is up (the first onResume precedes doOnLayout). */
    private var sessionLangContext: TranslationLangContext? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // Transparent variant of the app theme + the user's accent, BEFORE
        // super.onCreate. Not applyTheme(): its opaque windowBackground
        // would hide the calling app.
        setTheme(
            if (isEffectivelyDark(this)) R.style.Theme_Huabi_Transparent
            else R.style.Theme_Huabi_White_Transparent,
        )
        theme.applyStyle(Prefs(this).accent.overlay, true)
        applyEdgeToEdge(this)
        super.onCreate(savedInstanceState)
        // PROCESS_TEXT sends EXTRA_PROCESS_TEXT; a share from another app
        // (ACTION_SEND text/plain) sends EXTRA_TEXT. Both open the same
        // no-screenshot panel over the calling app.
        val selected = (intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT))?.toString()
        if (selected.isNullOrBlank()) {
            finish()
            return
        }
        text = selected
        prefs = Prefs(this)
        // The IME overlays the window; the sheet lifts its edit field itself
        // via its ime-inset bottom margin (mirrors ImageImportActivity).
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        val host = FrameLayout(this)
        setContentView(host)
        host.doOnLayout { buildPanel(host, it.width, it.height) }
    }

    /** Build the panel with every over-game behavior overridden (mirrors
     *  FrozenReviewPanel.startReview minus the image machinery). */
    private fun buildPanel(host: FrameLayout, w: Int, h: Int) {
        if (isFinishing || overlay != null) return
        val o = CaptureResultOverlay(
            this,
            OwnWindows.managerOf(this),
            Display.DEFAULT_DISPLAY,
            // Dead parameter in this configuration: every path that would
            // spawn an overlay window is overridden below. Constructed only
            // to satisfy the shared signature.
            OverlayHost(this, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY),
            sheetHost = ActivitySheetHost(host),
        )
        o.opaqueBackgroundBoost = true
        // Select-to-translate reads like a translation card: Original first,
        // translation under it, on-device Words before Ask, Anki in the
        // header instead of a pill over the content.
        o.selectionPanel = true
        // No frame to park over: never sliver-start, never offer boxes. The
        // tall initial ceiling lets the full translation + word card show
        // without clipping instead of stopping at the capture sheet's 50%.
        o.presentationPrefs = object : CaptureResultOverlay.PresentationPrefs {
            override var overlayMode: OverlayMode
                get() = OverlayMode.NONE
                set(_) {}
            override val offeredOverlayModes: List<OverlayMode>
                get() = emptyList()
            override var startPosture: Float
                get() = SELECTION_AUTO_POSTURE
                set(_) {}
        }
        // The text is the user's own selection, not a capture: Auto Copy to
        // Clipboard leaves the clipboard alone.
        o.copiesCaptureOriginal = false
        o.ttsAlertTarget = TtsAlertTarget.InActivity(this)
        // Tap-a-word lens hosted as an activity window (the panel's wm IS
        // the activity's WindowManager) — no overlay permission involved.
        o.wordLensInActivity = true
        // Anki review launches on top of this activity; the panel stays
        // behind it and restores when the user backs out.
        o.dismissOnActivityLaunch = false
        // Unlike the camera/import reviews there is nothing to preserve
        // outside the sheet — outside taps and swipe-downs exit to the
        // calling app.
        o.dismissOnGesture = true
        o.retranslate = { t ->
            translator.translateOnce(t)
                .takeIf { it.text.isNotEmpty() }
                ?.let { CaptureResultOverlay.PanelTranslation(it.text, it.note, it.backendDisplayName) }
        }
        // Deferred-translation completion stays on this surface's own
        // translator (no CaptureService, no History — mirrors the
        // retranslate seam above). The panel's funnel invokes it on reveal.
        o.completeDeferred = { pending ->
            translator.translateGroupsSeparately(pending.groupTexts)
                .map { CaptureResultOverlay.PanelTranslation(it.text, it.note, it.backendDisplayName) }
        }
        // Keep the panel up across the picker round trip — the selected text
        // is this flow's whole input, and the default (dismiss + relaunch)
        // would lose it. onResume re-runs it under the new prefs.
        o.chooseLanguage = { isSource ->
            LanguageSetupActivity.selectionDelegate = null
            LanguageSetupActivity.launch(
                this,
                if (isSource) LanguageSetupActivity.MODE_SOURCE
                else LanguageSetupActivity.MODE_TARGET,
            )
        }
        o.onDismiss = { _ -> finish() }
        overlay = o
        o.show(w, h)
        observeFreshSession()
    }

    /** Run [text] through a fresh session under the CURRENT prefs; observe()
     *  cancels the previous session and re-drives the attached panel. */
    private fun observeFreshSession() {
        val langContext = prefs.langContext()
        // Hidden translation section ⇒ skip the backend call and let the
        // panel's reveal funnel run it on demand. The free source==target
        // bypass never defers.
        val deferTranslation = prefs.hideTranslationSection &&
            com.huabi.lens.language.SourceLanguageProfiles[langContext.sourceLangId]
                .translationCode != langContext.targetLang
        val session = ProcessTextSession.build(
            text, langContext, lifecycleScope,
            getString(R.string.process_text_translation_failed),
            deferTranslation = deferTranslation,
        ) { translator.translateOnce(it) }
        sessionLangContext = langContext
        overlay?.observe(session)
    }

    override fun onResume() {
        super.onResume()
        val prev = sessionLangContext ?: return
        if (prev != prefs.langContext()) observeFreshSession()
    }

    override fun onDestroy() {
        overlay?.let {
            // A system-driven destroy (rotation, back-stack teardown) must
            // not re-enter finish(); dismiss() is idempotent, so the normal
            // gesture path (already dismissed) makes this a no-op.
            it.onDismiss = null
            it.dismiss()
        }
        overlay = null
        super.onDestroy()
    }
}

/** Select-to-translate opens wanting the whole result on show: a sentence,
 *  its translation and the word list, with no game frame to leave room for. */
private const val SELECTION_AUTO_POSTURE = 0.84f
