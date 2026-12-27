package com.huabi.lens.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import com.huabi.lens.HuabiAccessibilityService
import com.huabi.lens.CaptureService
import com.huabi.lens.IconAction
import com.huabi.lens.OcrManager
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.camera.CameraActivity
import com.huabi.lens.camera.CameraAvailability
import com.huabi.lens.capture.CaptureBackendResolver
import com.huabi.lens.capture.CaptureLifecycle
import com.huabi.lens.capture.GameAudioGate
import com.huabi.lens.companion.CompanionHub
import com.huabi.lens.imageimport.ImageImportActivity
import com.huabi.lens.language.ChineseScriptVariant
import com.huabi.lens.language.LanguagePackStore
import com.huabi.lens.language.PackUpgradeOrchestrator
import com.huabi.lens.language.SourceLanguageProfiles
import com.huabi.lens.review.ReviewDeckStore
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.StalePack
import com.huabi.lens.ocr.core.OcrBox
import com.huabi.lens.sluka.SlukaStore
import com.huabi.lens.translation.GroupTranslator
import com.huabi.lens.translation.OfflineModelReclaimer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * State and actions behind the Compose home screen (the root Settings page on
 * single-screen phones and the Settings tab on two-screen setups).
 *
 * The RootSettingsViewModel owns the reactive language/digest state; this
 * controller owns the live system-state parts that the old XML renderer
 * mutated directly: capture lifecycle, audio recording row, floating-icon
 * gesture summary, language-pack warnings, tool summaries and debug toggles.
 * All view logic lives in [HuabiHomeScreen].
 */
class HomeController(
    private val ctx: Context,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val callbacks: SettingsRenderer.Callbacks,
) {

    enum class AudioRowState { DARK, RECORDING, FAILED }

    data class GestureUi(
        @DrawableRes val iconRes: Int,
        @StringRes val gestureRes: Int,
        val action: String,
    )

    data class CaptureUi(
        val showPower: Boolean = true,
        val active: Boolean = false,
        val consentHeld: Boolean = false,
        val needsA11y: Boolean = false,
        val showOverlayIcon: Boolean = false,
        val iconLit: Boolean = false,
        val audioVisible: Boolean = false,
        val audioState: AudioRowState = AudioRowState.DARK,
        val gestures: List<GestureUi> = emptyList(),
    )

    data class LanguageUi(
        val stalePacks: List<StalePack> = emptyList(),
        val updatePacksSubtitle: String = "",
        val offlineNeeded: Boolean = false,
        val offlineSubtitle: String = "",
        val dictionaryNeeded: Boolean = false,
        val dictionarySubtitle: String = "",
    )

    data class ReviewUi(
        val due: Int = 0,
        val total: Int = 0,
    )

    data class ToolsUi(
        val companionSummary: String = "",
        val slukaSummary: String = "",
        val historyOn: Boolean = true,
        val cameraAvailable: Boolean = true,
    )

    data class DebugUi(
        val forceSingleScreen: Boolean = false,
        val showOcrBoxes: Boolean = false,
        val detectionLog: Boolean = false,
        val liveModeDebug: Boolean = false,
        val saveOcrSeed: Boolean = false,
        val shortTextRouting: Boolean = false,
        val forceMmapWeights: Boolean = false,
        val logGrouping: Boolean = false,
        val angleGate: Boolean = false,
        val logTrace: Boolean = false,
    )

    data class HomeUi(
        val capture: CaptureUi = CaptureUi(),
        val language: LanguageUi = LanguageUi(),
        val tools: ToolsUi = ToolsUi(),
        val review: ReviewUi = ReviewUi(),
        val debug: DebugUi = DebugUi(),
        val revision: Int = 0,
    )

    private val _state = MutableStateFlow(HomeUi())
    val state: StateFlow<HomeUi> = _state.asStateFlow()

    private var languageJob: Job? = null
    private var reviewJob: Job? = null

    init {
        refreshAll()
    }

    /** Re-read every live system-state part; called on resume and after any
     *  action whose outcome the OS reports asynchronously. */
    fun refreshAll() {
        refreshCapture()
        refreshLanguageWarnings()
        refreshTools()
        refreshDebug()
        refreshReview()
        _state.update { it.copy(revision = it.revision + 1) }
    }

    /** Keeps the Home Review row's due/total counts current without blocking
     *  composition; cards are synced from word knowledge first so grading a
     *  word anywhere in the app is reflected here. */
    fun refreshReview() {
        reviewJob?.cancel()
        reviewJob = scope.launch {
            val (due, total) = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                var due = 0
                var total = 0
                val codes = SourceLangId.entries.map { it.code }.distinct()
                for (code in codes) {
                    runCatching { ReviewDeckStore.syncFromWordKnowledge(ctx.applicationContext, code, now) }
                    val counts = runCatching {
                        ReviewDeckStore.counts(ctx.applicationContext, code, now)
                    }.getOrNull() ?: continue
                    due += counts.due
                    total += counts.total
                }
                due to total
            }
            _state.update { it.copy(review = ReviewUi(due = due, total = total)) }
        }
    }

    fun refreshCapture() {
        val backend = CaptureBackendResolver.active()
        val needsA11y = backend.requiresAccessibilityService
        val showPower = CaptureLifecycle.hasActivateControl(ctx)
        val active = CaptureLifecycle.isActive(ctx)
        val consentHeld = if (needsA11y) {
            HuabiAccessibilityService.isEnabled(ctx)
        } else {
            CaptureService.instance?.mediaProjectionControllerIfInitialized?.hasConsent == true
        }
        val audioVisible = prefs.recordGameAudio && active
        val audioState = if (audioVisible) audioRowState() else AudioRowState.DARK
        val iconLit = if (showPower) active else prefs.showOverlayIcon
        val bindings = prefs.iconGestureBindings()
        val hint = bindings.hint
        val gestures = listOf(
            GestureUi(R.drawable.ic_touch_triple, R.string.icon_gesture_drag, ctx.getString(bindings.drag.titleRes(hint))),
            GestureUi(R.drawable.ic_touch_long, R.string.icon_gesture_hold, ctx.getString(bindings.hold.titleRes(hint))),
            GestureUi(R.drawable.ic_touch_app, R.string.icon_gesture_tap, ctx.getString(bindings.tap.titleRes(hint))),
        )
        _state.update {
            it.copy(
                capture = CaptureUi(
                    showPower = showPower,
                    active = active,
                    consentHeld = consentHeld,
                    needsA11y = needsA11y,
                    showOverlayIcon = prefs.showOverlayIcon,
                    iconLit = iconLit,
                    audioVisible = audioVisible,
                    audioState = audioState,
                    gestures = gestures,
                ),
            )
        }
    }

    fun refreshLanguageWarnings() {
        val stale = LanguagePackStore.staleInstalledPacks(ctx)
        val activity = ctx as? Activity
        val updateSubtitle = if (stale.isNotEmpty() && activity != null) {
            PackUpgradeOrchestrator.describeForAlert(activity, stale)
        } else ""
        _state.update {
            it.copy(
                language = it.language.copy(
                    stalePacks = stale,
                    updatePacksSubtitle = updateSubtitle,
                ),
            )
        }
        // A missing dictionary pack is the most common "lookup did nothing"
        // surprise on a fresh install, so surface it right beside the
        // offline-model warning with a direct path to Language setup.
        val dictionaryInstalled = runCatching {
            LanguagePackStore.isInstalled(ctx, prefs.sourceLangId)
        }.getOrDefault(true)
        val dictionarySubtitle = if (dictionaryInstalled) {
            ""
        } else {
            ctx.getString(
                R.string.lang_section_dictionary_missing_subtitle,
                prefs.sourceLangId.displayName(),
            )
        }
        _state.update {
            it.copy(
                language = it.language.copy(
                    dictionaryNeeded = !dictionaryInstalled,
                    dictionarySubtitle = dictionarySubtitle,
                ),
            )
        }
        languageJob?.cancel()
        languageJob = scope.launch {
            val ready = withContext(Dispatchers.IO) {
                OfflineModelReclaimer.isOfflineTranslationReady(prefs.sourceLangId, prefs.targetLang)
            }
            if (ready) {
                _state.update { it.copy(language = it.language.copy(offlineNeeded = false, offlineSubtitle = "")) }
                return@launch
            }
            val targetName = ChineseScriptVariant.targetDisplayName(prefs.targetLang, prefs.targetChineseVariant)
            val subtitle = ctx.getString(
                R.string.lang_section_offline_models_subtitle,
                prefs.sourceLangId.displayName(),
                targetName,
            )
            _state.update {
                it.copy(language = it.language.copy(offlineNeeded = true, offlineSubtitle = subtitle))
            }
        }
    }

    fun refreshTools() {
        _state.update {
            it.copy(
                tools = ToolsUi(
                    companionSummary = CompanionHub.serverSummary(ctx),
                    slukaSummary = SlukaStore.settingsSummary(ctx, SlukaStore.langFor(prefs.sourceLangId)),
                    historyOn = prefs.translationHistoryEnabled,
                    cameraAvailable = CameraAvailability.hasBackCamera(ctx),
                ),
            )
        }
    }

    fun refreshDebug() {
        _state.update {
            it.copy(
                debug = DebugUi(
                    forceSingleScreen = prefs.debugForceSingleScreen,
                    showOcrBoxes = prefs.debugShowOcrBoxes,
                    detectionLog = prefs.debugShowDetectionLog,
                    liveModeDebug = prefs.debugLiveMode,
                    saveOcrSeed = prefs.debugSaveOcrSeed,
                    shortTextRouting = prefs.debugShortTextRouting,
                    forceMmapWeights = prefs.debugForceMmapWeights,
                    logGrouping = prefs.debugLogGrouping,
                    angleGate = prefs.debugAngleGateAtTarget,
                    logTrace = prefs.debugLogTrace,
                ),
            )
        }
    }

    // ── Capture lifecycle actions ───────────────────────────────────────

    fun onCaptureToggle() {
        val backend = CaptureBackendResolver.active()
        when {
            backend.requiresAccessibilityService && a11yServiceStuck() -> showA11yStuckAlert()
            CaptureLifecycle.isActive(ctx) -> {
                CaptureLifecycle.deactivate(ctx)
                refreshAll()
            }
            !backend.requiresAccessibilityService -> {
                callbacks.requestMediaProjectionControls()
                refreshAll()
            }
            CaptureLifecycle.activateAccessibility(ctx) -> refreshAll()
            else -> showA11yActivationBlockedAlert()
        }
    }

    fun onGameControlsToggle() {
        if (a11yServiceStuck()) {
            showA11yStuckAlert()
        } else if (prefs.showOverlayIcon) {
            HuabiAccessibilityService.disable(ctx, "settings_game_screen_controls_off")
        } else if (!CaptureLifecycle.activateAccessibility(ctx)) {
            showA11yActivationBlockedAlert()
        }
        refreshCapture()
    }

    fun onAudioRowClick() {
        when (audioRowState()) {
            AudioRowState.DARK -> callbacks.requestAudioCaptureConsent()
            AudioRowState.RECORDING -> callbacks.openAnkiSettings()
            AudioRowState.FAILED -> callbacks.retryGameAudioRecording()
        }
        refreshCapture()
    }

    private fun audioRowState(): AudioRowState {
        val svc = CaptureService.instance
        val controller = svc?.mediaProjectionControllerIfInitialized
        return when {
            !GameAudioGate.armed(ctx, controller) -> AudioRowState.DARK
            GameAudioGate.recording(ctx, controller, svc?.gameAudioRecorderIfInitialized) -> AudioRowState.RECORDING
            else -> AudioRowState.FAILED
        }
    }

    private fun a11yServiceStuck(): Boolean =
        HuabiAccessibilityService.isEnabled(ctx) && !HuabiAccessibilityService.isConnected

    private fun showOverlayIconA11yAlert() {
        AlertDialog.Builder(ctx)
            .setTitle(R.string.overlay_icon_a11y_required_title)
            .setMessage(
                AccessibilityHelp.withRestrictedSettingsStep(
                    ctx, ctx.getString(R.string.overlay_icon_a11y_required_message),
                ),
            )
            .setPositiveButton(R.string.btn_open_a11y_settings) { _, _ ->
                ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showA11yActivationBlockedAlert() {
        if (HuabiAccessibilityService.isEnabled(ctx)) showA11yStuckAlert()
        else showOverlayIconA11yAlert()
    }

    private fun showA11yStuckAlert() {
        var message = ctx.getString(R.string.a11y_stuck_message)
        if (Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) {
            message += "\n\n" + ctx.getString(R.string.a11y_stuck_message_xiaomi)
        }
        AlertDialog.Builder(ctx)
            .setTitle(R.string.a11y_stuck_title)
            .setMessage(message)
            .setPositiveButton(R.string.btn_open_a11y_settings) { _, _ ->
                ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ── Navigation ──────────────────────────────────────────────────────

    fun openLanguageSource() = callbacks.openLanguageSetup(LanguageSetupActivity.MODE_SOURCE)
    fun openLanguageTarget() = callbacks.openLanguageSetup(LanguageSetupActivity.MODE_TARGET)
    fun openCaptureOverlay() = callbacks.openCaptureOverlaySettings()
    fun openTranslationServices() = callbacks.openTranslationServicesSettings()
    fun openHotkeys() = callbacks.openHotkeysSettings()
    fun openAppearance() = callbacks.openAppearanceSettings()
    fun openIconGestures() = callbacks.openIconGesturesSettings()
    fun openAsk() = callbacks.openAskSettings()
    fun openAnki() = callbacks.openAnkiSettings()
    fun openYomitan() = callbacks.openYomitanSettings()
    fun openSluka() = callbacks.openSlukaSettings()
    fun openTts() = callbacks.openTtsVoicePicker()
    fun openCompanionWeb() = callbacks.openCompanionWeb()
    fun openGrammarGuide() = ctx.startActivity(Intent(ctx, GrammarGuideActivity::class.java))
    fun openEmulator() = ctx.startActivity(Intent(ctx, com.huabi.lens.ui.emulator.GbaLibraryActivity::class.java))
    fun openOcrModels() = ctx.startActivity(Intent(ctx, OcrModelsActivity::class.java))
    fun openCamera() = ctx.startActivity(Intent(ctx, CameraActivity::class.java))
    fun openImport() = ctx.startActivity(Intent(ctx, ImageImportActivity::class.java))
    fun openDictionary() = ctx.startActivity(Intent(ctx, DictionaryLookupActivity::class.java))
    fun openHistory() = ctx.startActivity(Intent(ctx, TranslationHistoryActivity::class.java))
    fun openWordLog() = ctx.startActivity(Intent(ctx, WordLogActivity::class.java))
    fun openKeepRunning() = ctx.startActivity(Intent(ctx, KeepRunningActivity::class.java))
    fun openThanksCredits() = ctx.startActivity(Intent(ctx, ThanksCreditsActivity::class.java))
    fun openUpdatePacks() = callbacks.onUpdateLanguagePacksTapped(_state.value.language.stalePacks)
    fun openDownloadOffline() = callbacks.onDownloadOfflineModelsTapped()

    // ── Debug toggles (debug builds only) ───────────────────────────────

    enum class DebugToggle {
        FORCE_SINGLE_SCREEN, SHOW_OCR_BOXES, DETECTION_LOG, LIVE_MODE_DEBUG, SAVE_OCR_SEED,
        SHORT_TEXT_ROUTING, FORCE_MMAP_WEIGHTS, LOG_GROUPING, ANGLE_GATE, LOG_TRACE,
    }

    fun setDebug(toggle: DebugToggle, checked: Boolean) {
        when (toggle) {
            DebugToggle.FORCE_SINGLE_SCREEN -> {
                prefs.debugForceSingleScreen = checked
                callbacks.onScreenModeChanged()
            }
            DebugToggle.SHOW_OCR_BOXES -> {
                prefs.debugShowOcrBoxes = checked
                val a11y = HuabiAccessibilityService.instance
                if (checked) a11y?.startDebugOcrLoop() else a11y?.stopDebugOcrLoop()
            }
            DebugToggle.DETECTION_LOG -> prefs.debugShowDetectionLog = checked
            DebugToggle.LIVE_MODE_DEBUG -> prefs.debugLiveMode = checked
            DebugToggle.SAVE_OCR_SEED -> prefs.debugSaveOcrSeed = checked
            DebugToggle.SHORT_TEXT_ROUTING -> {
                prefs.debugShortTextRouting = checked
                GroupTranslator.reconcileShared(ctx)
            }
            DebugToggle.FORCE_MMAP_WEIGHTS -> prefs.debugForceMmapWeights = checked
            DebugToggle.LOG_GROUPING -> {
                prefs.debugLogGrouping = checked
                OcrManager.instance.debugLogGroupingEnabled = checked
                OcrManager.instance.debugAngleProbeEnabled = checked
            }
            DebugToggle.ANGLE_GATE -> {
                prefs.debugAngleGateAtTarget = checked
                OcrManager.instance.debugAngleGateDeg =
                    if (checked) OcrBox.ANGLE_LEGACY_GATE_DEG else null
            }
            DebugToggle.LOG_TRACE -> prefs.debugLogTrace = checked
        }
        refreshDebug()
    }

    fun forceCrash() {
        throw RuntimeException("Forced crash from Settings -> Debug -> Force crash")
    }
}
