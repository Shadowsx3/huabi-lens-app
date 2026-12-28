package com.huabi.lens.ui.emulator

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.companion.CompanionLive
import com.huabi.lens.applyEdgeToEdge
import com.huabi.lens.applyTheme
import com.huabi.lens.emulator.ConsoleSystem
import com.huabi.lens.emulator.CiaExtractResult
import com.huabi.lens.emulator.GbaCheat
import com.huabi.lens.emulator.GbaCheatCodes
import com.huabi.lens.emulator.GbaControlTheme
import com.huabi.lens.emulator.GbaControllerAction
import com.huabi.lens.emulator.GbaControllerInput
import com.huabi.lens.emulator.GbaControllerKeymap
import com.huabi.lens.emulator.GbaLibraryStore
import com.huabi.lens.emulator.GbaRom
import com.huabi.lens.emulator.GbaRomInspector
import com.huabi.lens.emulator.GbaSaveSlotInfo
import com.huabi.lens.emulator.GbaSettings
import com.huabi.lens.emulator.GbaVideoFilter
import com.huabi.lens.emulator.RetroCiaConverter
import com.huabi.lens.emulator.RetroCoreCatalog
import com.huabi.lens.language.LanguagePackStore
import com.huabi.lens.language.ScriptFamily
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageProfiles
import com.huabi.lens.reader.study.ReaderLookupLog
import com.huabi.lens.session.GameSessionStore
import com.huabi.lens.ui.DictionaryLookupActivity
import com.huabi.lens.ui.recap.SessionRecapActivity
import com.huabi.lens.vocab.states.WordStateActions
import com.huabi.lens.ui.WordDetailBottomSheet
import com.huabi.lens.ui.HuabiHomeTheme
import com.huabi.lens.ui.reader.MediaSaveOutcome
import com.huabi.lens.ui.reader.MediaSaveSupport
import com.huabi.lens.ui.SentenceEditSuggestion
import com.huabi.lens.ui.SentenceSuggestionPlacement
import com.huabi.lens.ui.SharedSentenceEditDialog
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroAlertDialog
import com.huabi.lens.ui.retro.RetroDialogWindow
import com.huabi.lens.ui.retro.RetroFilterChip
import com.huabi.lens.ui.retro.RetroInputField
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroSupportLabel
import com.huabi.lens.ui.retro.RetroSupportRow
import com.huabi.lens.ui.retro.RetroSupportSwitchRow
import com.huabi.lens.ui.retro.RetroSupportWindow
import com.swordfish.libretrodroid.GLRetroView
import com.swordfish.libretrodroid.GLRetroViewData
import com.swordfish.libretrodroid.LibretroDroid
import com.swordfish.libretrodroid.ShaderConfig
import com.swordfish.libretrodroid.ViewportAlignment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Built-in multi-system retro player (GBA, GB/GBC, NDS, NES, SNES, PS1, PSP
 * and 3DS via libretrodroid GLRetroView and the RetroCoreCatalog cores): the
 * game renders in the upper handheld stage, a friendly study panel handles
 * OCR/translation/words/grammar and automatically pauses the game before
 * scanning, and a tactile retro control deck sends buttons, analog sticks and
 * touch-screen pointer events. Saves, auto-resume, save states with
 * screenshots, cheats, themes and language auto-detection are managed here
 * without any network or account. Only user-imported files are played, and no
 * games, BIOS or firmware are bundled.
 */
class GbaEmulatorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ROM_ID = "rom_id"
        private const val TAG = "GbaEmulatorActivity"
        private val GAMEPAD_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP_LEFT, KeyEvent.KEYCODE_DPAD_UP_RIGHT,
            KeyEvent.KEYCODE_DPAD_DOWN_LEFT, KeyEvent.KEYCODE_DPAD_DOWN_RIGHT,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
            KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
            KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR,
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_BUTTON_MODE,
        )
        private val SUPPORTED_OCR_LANGS = setOf(
            SourceLangId.JA, SourceLangId.ZH, SourceLangId.ZH_HANT, SourceLangId.KO,
            SourceLangId.TH, SourceLangId.EN,
        )
        private const val FAST_FORWARD_SPEED = 3

        fun intent(context: Context, romId: String): Intent =
            Intent(context, GbaEmulatorActivity::class.java).putExtra(EXTRA_ROM_ID, romId)
    }

    private lateinit var prefs: Prefs
    private lateinit var rom: GbaRom
    private var system: ConsoleSystem = ConsoleSystem.GBA
    private var retroView: GLRetroView? = null
    private var data: GLRetroViewData? = null
    // Active touch-screen pointer for NDS/3DS-style cores (single pointer).
    private var pointerActive = false
    private var pointerDownTime = 0L
    private var pointerLastX = 0f
    private var pointerLastY = 0f
    // Buttons whose DOWN was forwarded, so their UP is always delivered even
    // if a panel or sheet opened in between (prevents stuck inputs in the core).
    private val heldPadButtons = HashSet<GbaPadButton>()
    private val heldGamepadKeys = HashSet<Int>()
    private var settings by mutableStateOf(GbaSettings())
    private var headerHint: SourceLangId? = null
    private var detectedLanguage: SourceLangId? = null
    private var selectedLanguage: SourceLangId = SourceLangId.JA
    private var autoLanguage: Boolean = true
    private var resolvedLanguage: SourceLangId = SourceLangId.JA
    private var surfaceReady = false
    private var corePaused = false
    private var lookupPaused = false
    private var sheetOpen = false
    private var startedOnce = false
    private var playStartMs = 0L
    private var pendingAutoState: ByteArray? = null
    private var autoResumeApplied = false

    private var lookupJob: Job? = null
    private var wordJob: Job? = null
    private var autoDetectJob: Job? = null
    private var audioSaveJob: Job? = null
    private var screenshotJob: Job? = null
    private var lookupGeneration = 0
    private val companionFrameToken = Any()
    @Volatile
    private var lastCompanionJpeg: ByteArray? = null
    private var companionFrameRegistered = false
    private var currentLogEntryId: Int? = null
    private var nextLogEntryId = 1
    /** Serializes dialogue-log writes so quick updates never race on disk. */
    private val dialogueLogIo = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val translationCache = HashMap<Pair<String, SourceLangId>, GbaTextAnalyzer.Translation>()
    private val wordCache = HashMap<Triple<SourceLangId, String, String>, GbaTextAnalyzer.WordInfo>()

    private var ui by mutableStateOf(GbaEmulatorUiState())
    private var gbaTourStep by mutableStateOf(-1)
    private var fatalTitle by mutableStateOf<String?>(null)
    private var fatalMessage by mutableStateOf<String?>(null)

    // Dialogs (all Compose retro windows, hosted from this activity).
    private var menuOpen by mutableStateOf(false)
    private var languageOpen by mutableStateOf(false)
    private var settingsOpen by mutableStateOf(false)
    private var savesOpen by mutableStateOf(false)
    private var cheatsOpen by mutableStateOf(false)
    private var cheatEditor by mutableStateOf<GbaCheatEditorState?>(null)
    private var sentenceEditor by mutableStateOf<GbaSentenceEditorState?>(null)
    private var nextEditedWordId = 1_000_000
    private var confirmRestart by mutableStateOf(false)
    private var confirmSlotDelete by mutableStateOf<String?>(null)
    private var confirmCheatDelete by mutableStateOf<String?>(null)
    private var confirmClearLog by mutableStateOf(false)
    private var saveSlots by mutableStateOf<List<GbaSaveSlotInfo>>(emptyList())
    private var slotThumbs by mutableStateOf<Map<String, Bitmap?>>(emptyMap())
    private var cheats by mutableStateOf<List<GbaCheat>>(emptyList())
    private var slotBusy by mutableStateOf<String?>(null)
    private var clearThumbsOnClose = true

    data class GbaCheatEditorState(
        val id: String? = null,
        val name: String = "",
        val code: String = "",
        val error: String? = null,
    )

    data class GbaSentenceEditorState(
        val sentenceId: Int,
        val original: String,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        applyTheme(this)
        applyEdgeToEdge(this)
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val romId = intent.getStringExtra(EXTRA_ROM_ID).orEmpty()
        val stored = GbaLibraryStore.rom(this, romId)
        val romFile = stored?.let { GbaLibraryStore.romFile(this, it.id) }
        if (stored == null || romFile == null || !romFile.isFile) {
            showFatal(getString(R.string.emulator_rom_missing_title), getString(R.string.emulator_rom_missing_message))
            return
        }
        rom = stored
        system = stored.system
        settings = GbaLibraryStore.settings(this)
        // Validate against the stored console's format (GBA header, GB title,
        // iNES magic, NDS UTF-16 title, size bounds for the disc/handheld
        // images). A file that no longer passes is reported before any core
        // starts so a bad ROM can never hang the emulator setup.
        val info = GbaRomInspector.inspect(romFile, system)
        if (info == null) {
            showFatal(getString(R.string.emulator_core_missing_title), getString(R.string.emulator_game_load_failed))
            return
        }
        headerHint = info.suggestedLanguage?.let { SourceLangId.fromCode(it) }
            ?.takeIf { it in SUPPORTED_OCR_LANGS }
        detectedLanguage = rom.detectedLanguage?.let { SourceLangId.fromCode(it) }
            ?.takeIf { it in SUPPORTED_OCR_LANGS }
        val override = rom.languageOverride?.let { SourceLangId.fromCode(it) }
            ?.takeIf { it in SUPPORTED_OCR_LANGS }
        autoLanguage = override == null
        selectedLanguage = override ?: detectedLanguage ?: headerHint ?: defaultAppLanguage()
        resolvedLanguage = selectedLanguage
        // Zero-step setup: pick the core for this console immediately. The
        // catalog caches its ABI/device checks and never downloads firmware;
        // cores look for user-supplied BIOS files in systemDirectory.
        val coreSupported = runCatching { RetroCoreCatalog.isSupportedOnDevice(this, system) }
            .getOrDefault(false)
        val core = if (coreSupported) {
            runCatching { RetroCoreCatalog.coreFileFor(this, system) }.getOrNull()
        } else {
            null
        }
        if (core == null) {
            showFatal(
                getString(R.string.emulator_core_unavailable_title),
                getString(R.string.emulator_core_unavailable_message),
            )
            return
        }
        cheats = GbaLibraryStore.cheats(this, rom.id)
        if (system == ConsoleSystem.N3DS && romFile.extension.equals("cia", ignoreCase = true)) {
            prepareCiaAndStart(core, romFile)
            return
        }
        startWithGame(core, romFile)
    }

    /** A .cia is an install archive; Azahar loads its plain NCCH payload. Extract once to the cache off the main thread. */
    private fun prepareCiaAndStart(core: File, ciaFile: File) {
        setContent {
            HuabiHomeTheme {
                val retro = LocalRetroStyle.current
                Box(
                    Modifier.fillMaxSize().background(retro.wallpaperBottom),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CircularProgressIndicator(
                            color = retro.accent,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(36.dp),
                        )
                        Text(
                            text = stringResource(R.string.emulator_cia_preparing),
                            color = retro.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
        lifecycleScope.launch {
            val outDir = File(cacheDir, "emulator_derived").apply { mkdirs() }
            val outFile = File(outDir, "${rom.id}.cxi")
            val result = withContext(Dispatchers.IO) {
                when (val inspected = RetroCiaConverter.inspect(ciaFile)) {
                    is CiaExtractResult.Ready -> RetroCiaConverter.extractToCxi(ciaFile, outFile, inspected.contentSize)
                    else -> inspected
                }
            }
            if (isFinishing || isDestroyed) return@launch
            when (result) {
                is CiaExtractResult.Ready -> if (outFile.isFile && outFile.length() > 0L) {
                    startWithGame(core, outFile)
                } else {
                    showFatal(
                        getString(R.string.emulator_core_missing_title),
                        getString(R.string.emulator_cia_invalid_message),
                    )
                }
                is CiaExtractResult.NeedsDecryption -> showFatal(
                    getString(R.string.emulator_cia_encrypted_title),
                    getString(R.string.emulator_cia_encrypted_message),
                )
                is CiaExtractResult.Invalid -> showFatal(
                    getString(R.string.emulator_core_missing_title),
                    getString(R.string.emulator_cia_invalid_message),
                )
            }
        }
    }

    /** Builds the core view and Compose surface for [gameFile] (the stored ROM, or an extracted CXI for a CIA). */
    private fun startWithGame(core: File, gameFile: File) {
        pendingAutoState = GbaLibraryStore.readState(this, rom.id, GbaLibraryStore.SLOT_AUTO)
            ?.takeIf { it.isNotEmpty() }
        val viewData = try {
            buildViewData(gameFile, core, system)
        } catch (e: Exception) {
            Log.w(TAG, "Could not prepare core paths", e)
            showFatal(
                getString(R.string.emulator_core_unavailable_title),
                getString(R.string.emulator_core_unavailable_message),
            )
            return
        }
        data = viewData
        val view = try {
            GLRetroView(this, viewData).apply {
                keepScreenOn = true
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not create GLRetroView", e)
            showFatal(getString(R.string.emulator_core_missing_title), getString(R.string.emulator_gl_failed))
            return
        }
        retroView = view
        lifecycle.addObserver(view)
        registerCompanionGameFrame()
        val restoredLog = GbaDialogueLogStore.load(this, rom.id)
        if (restoredLog.isNotEmpty()) {
            nextLogEntryId = maxOf(nextLogEntryId, restoredLog.maxOf { it.id } + 1)
        }
        ui = GbaEmulatorUiState(
            title = rom.title,
            soundOn = settings.sound,
            hapticsEnabled = settings.haptics,
            fastForward = false,
            ready = false,
            dialogLog = restoredLog,
            panel = GbaLookupPanelState(
                visible = false,
                languageLabel = GbaTextAnalyzer.languageLabel(selectedLanguage),
                autoLanguage = autoLanguage,
            ),
        )
        addCallback()
        // Start collecting before composing / creating the surface: the events
        // are replay-0 shared flows.
        lifecycleScope.launch {
            view.getGLRetroEvents().collect { event ->
                when (event) {
                    is GLRetroView.GLRetroEvents.SurfaceCreated -> onSurfaceReady()
                    else -> Unit
                }
            }
        }
        lifecycleScope.launch {
            view.getGLRetroErrors().collect { code -> onEmulatorError(code) }
        }
        setContent {
            HuabiHomeTheme {
                GbaEmulatorActivityContent()
            }
        }
    }

    private fun defaultAppLanguage(): SourceLangId {
        val id = prefs.sourceLangId
        if (id in SUPPORTED_OCR_LANGS) return id
        // Latin-script app languages (Spanish, French, ...) should have English
        // GBA screens tried with the English reader first, not Japanese.
        return if (SourceLanguageProfiles[id].scriptFamily == ScriptFamily.LATIN) {
            SourceLangId.EN
        } else {
            SourceLangId.JA
        }
    }

    private fun buildViewData(romFile: File, core: File, system: ConsoleSystem): GLRetroViewData {
        // Per-console system directory: cores find user-supplied BIOS/firmware
        // there (nothing is bundled or downloaded).
        val systemDir = RetroCoreCatalog.systemDirectory(this, system).apply { mkdirs() }
        val savesDir = File(filesDir, "emulator/core_saves").apply { mkdirs() }
        return GLRetroViewData(this).apply {
            coreFilePath = core.absolutePath
            gameFilePath = romFile.absolutePath
            systemDirectory = systemDir.absolutePath
            savesDirectory = savesDir.absolutePath
            saveRAMState = GbaLibraryStore.readSram(this@GbaEmulatorActivity, rom.id)
            // Per-console core options (e.g. NDS/3DS screen layout, 3DS CPU
            // clock, PS1 region); GBA gets the same empty set as before.
            variables = RetroCoreCatalog.coreVariables(system)
            shader = shaderFor(settings.videoFilter)
            viewportAlignment = ViewportAlignment.CENTER
            rumbleEventsEnabled = false
            preferLowLatencyAudio = true
            skipDuplicateFrames = false
            enableMicrophone = false
        }
    }

    private fun shaderFor(filter: GbaVideoFilter): ShaderConfig = when (filter) {
        GbaVideoFilter.SHARP -> ShaderConfig.Sharp
        GbaVideoFilter.LCD -> ShaderConfig.LCD
        GbaVideoFilter.CRT -> ShaderConfig.CRT
        GbaVideoFilter.SMOOTH -> ShaderConfig.Default
    }

    private fun shaderForResource(id: Int): ShaderConfig = when (id) {
        R.string.emulator_filter_sharp -> ShaderConfig.Sharp
        R.string.emulator_filter_lcd -> ShaderConfig.LCD
        R.string.emulator_filter_crt -> ShaderConfig.CRT
        else -> ShaderConfig.Default
    }

    private fun showFatal(title: String, message: String) {
        fatalTitle = title
        fatalMessage = message
        setContent {
            HuabiHomeTheme {
                val retro = LocalRetroStyle.current
                Box(
                    Modifier.fillMaxSize().background(retro.wallpaperBottom),
                    contentAlignment = Alignment.Center,
                ) {
                    RetroAlertDialog(
                        title = title,
                        message = message,
                        confirmLabel = stringResource(R.string.btn_ok),
                        onConfirm = { finish() },
                        onDismiss = { finish() },
                        titleBarColor = retro.titleBerry,
                        iconRes = R.drawable.ic_warning_triangle,
                    )
                }
            }
        }
    }

    @Composable
    private fun GbaEmulatorActivityContent() {
        val state = ui
        val themeUi = when (settings.controlTheme) {
            GbaControlTheme.ARCADE -> GbaControlThemeUi.ARCADE
            GbaControlTheme.DMG -> GbaControlThemeUi.DMG
            GbaControlTheme.FAMICOM -> GbaControlThemeUi.FAMICOM
            GbaControlTheme.NEON -> GbaControlThemeUi.NEON
        }
        Box(Modifier.fillMaxSize()) {
        GbaEmulatorScreen(
            gameView = {
                AndroidView(
                    factory = { retroView ?: android.view.View(it) },
                    modifier = Modifier.fillMaxSize(),
                )
            },
            state = state,
            system = system,
            controlTheme = themeUi,
            onBack = { handleBack() },
            onOpenMenu = { openSheet { menuOpen = true } },
            onTapGame = { onGameTapped() },
            onResumeGame = { closeLookupAndResume() },
            onRetryLookup = { retryLookup() },
            onCopyTranslation = { copyPanelText() },
            onCopySource = { copySourceText() },
            onSelectWord = { id -> selectWord(id) },
            onTapScreenWord = { id -> focusScreenWord(id) },
            onClearScreenWord = { clearScreenWordSelection() },
            onSelectSentence = { id -> selectSentence(id) },
            onEditSentence = { id -> openSentenceEditor(id) },
            onSpeakLine = { speakCapturedLine() },
            onOpenWordEntry = { id -> openFullEntry(id) },
            onOpenSaves = { openSavesSheet() },
            onOpenCheats = { openCheatsSheet() },
            onToggleSound = ::toggleSound,
            onToggleFastForward = ::toggleFastForward,
            onOpenLog = { openLog() },
            onCloseLog = { closeLogAndResume() },
            onSelectLogEntry = { id -> openLogEntry(id) },
            onClearLog = { if (ui.dialogLog.isNotEmpty()) confirmClearLog = true },
            onShareLog = ::shareDialogueLog,
            onSaveAudio = { saveCapturedAudio() },
            onExpandLookup = { expandLookup() },
            onCollapseLookup = { collapseLookup() },
            onPadDown = { button -> onPad(button, down = true) },
            onPadUp = { button -> onPad(button, down = false) },
            onAnalog = { stick, x, y -> handleAnalog(stick, x, y) },
            onPointer = { x, y, pressed -> handlePointer(x, y, pressed) },
        )
        GbaDialogs()
        if (gbaTourStep >= 0 && ui.ready && ui.errorMessage == null) {
            GbaEmuCoachOverlay(
                step = gbaTourStep,
                onNext = {
                    if (gbaTourStep >= 3) {
                        prefs.gbaTourDone = true
                        gbaTourStep = -1
                    } else {
                        gbaTourStep++
                    }
                },
                onSkip = {
                    prefs.gbaTourDone = true
                    gbaTourStep = -1
                },
            )
        }
        }
    }

    @Composable
    private fun GbaDialogs() {
        if (menuOpen) MenuDialog()
        if (settingsOpen) SettingsDialog()
        if (languageOpen) LanguageDialog()
        if (savesOpen) SavesDialog()
        if (cheatsOpen) CheatsDialog()
        cheatEditor?.let { CheatEditorDialog(it) }
        sentenceEditor?.let { editor ->
            SharedSentenceEditDialog(
                sentence = editor.original,
                languageCode = ui.panel.languageCode,
                context = ui.panel.studyText.ifBlank { ui.panel.sourceText }
                    .takeIf { it.trim() != editor.original.trim() },
                suggestForDraft = { draft ->
                    val panel = ui.panel
                    GbaSentenceSuggestions.suggest(
                        sentences = panel.sentences,
                        activeId = editor.sentenceId,
                        draft = draft,
                        languageCode = panel.languageCode,
                    ).map { suggestion ->
                        SentenceEditSuggestion(
                            text = suggestion.text,
                            placement = if (suggestion.placement == GbaSentenceSuggestions.Placement.BEFORE) {
                                SentenceSuggestionPlacement.BEFORE
                            } else {
                                SentenceSuggestionPlacement.AFTER
                            },
                            likelyContinuation = suggestion.likelyContinuation,
                        )
                    }
                },
                onDismiss = { sentenceEditor = null },
                onApply = { text ->
                    val current = sentenceEditor ?: editor
                    sentenceEditor = null
                    if (text.trim() != current.original.trim()) {
                        editSentence(current.sentenceId, text.trim())
                    }
                },
            )
        }
        if (confirmClearLog) {
            val retro = LocalRetroStyle.current
            RetroAlertDialog(
                title = stringResource(R.string.gba_clear_log_title),
                message = stringResource(R.string.gba_clear_log_message),
                confirmLabel = stringResource(R.string.gba_clear_log_confirm),
                onConfirm = {
                    confirmClearLog = false
                    clearLog()
                },
                onDismiss = { confirmClearLog = false },
                dismissLabel = stringResource(R.string.btn_cancel),
                iconRes = R.drawable.ic_delete,
                titleBarColor = retro.titleBerry,
                confirmFill = retro.danger,
                confirmTextColor = com.huabi.lens.ui.retro.onFillInk(retro.danger),
            )
        }
        if (confirmRestart) {
            val retro = LocalRetroStyle.current
            RetroAlertDialog(
                title = stringResource(R.string.emulator_restart_title),
                message = stringResource(R.string.emulator_restart_message),
                confirmLabel = stringResource(R.string.emulator_restart_confirm),
                onConfirm = {
                    confirmRestart = false
                    restartGame()
                },
                onDismiss = { confirmRestart = false },
                dismissLabel = stringResource(R.string.btn_cancel),
                iconRes = R.drawable.ic_sync,
                titleBarColor = retro.titleBerry,
            )
        }
        confirmSlotDelete?.let { slot ->
            val retro = LocalRetroStyle.current
            RetroAlertDialog(
                title = stringResource(R.string.emulator_slot_delete_title, slotTitle(slot)),
                message = stringResource(R.string.emulator_slot_delete_message),
                confirmLabel = stringResource(R.string.emulator_slot_delete),
                onConfirm = {
                    confirmSlotDelete = null
                    deleteSaveSlot(slot)
                },
                onDismiss = { confirmSlotDelete = null },
                dismissLabel = stringResource(R.string.btn_cancel),
                iconRes = R.drawable.ic_delete,
                titleBarColor = retro.titleBerry,
                confirmFill = retro.danger,
                confirmTextColor = com.huabi.lens.ui.retro.onFillInk(retro.danger),
            )
        }
        confirmCheatDelete?.let { id ->
            val retro = LocalRetroStyle.current
            RetroAlertDialog(
                title = stringResource(R.string.emulator_cheat_delete_title),
                message = stringResource(R.string.emulator_cheat_delete_message),
                confirmLabel = stringResource(R.string.emulator_cheat_delete),
                onConfirm = {
                    confirmCheatDelete = null
                    deleteCheat(id)
                },
                onDismiss = { confirmCheatDelete = null },
                dismissLabel = stringResource(R.string.btn_cancel),
                iconRes = R.drawable.ic_delete,
                titleBarColor = retro.titleBerry,
                confirmFill = retro.danger,
                confirmTextColor = com.huabi.lens.ui.retro.onFillInk(retro.danger),
            )
        }
    }

    // ── Lifecycle, core and pause state ─────────────────────────────────

    private fun addCallback() {
        onBackPressedDispatcher.addCallback(this) { handleBack() }
    }

    private fun anySheetOpen(): Boolean =
        menuOpen || settingsOpen || languageOpen || savesOpen || cheatsOpen || cheatEditor != null

    private fun anyConfirmOpen(): Boolean =
        confirmRestart || confirmSlotDelete != null || confirmCheatDelete != null || confirmClearLog

    private fun openSheet(show: () -> Unit) {
        // Menus/settings stay reachable while the game core is in its error
        // state: the error card tells the user to open the menu, and Exit to
        // library lives there. Scanning itself stays blocked on error.
        sheetOpen = true
        show()
        syncLogicalPause()
    }

    private fun closeAllSheets() {
        menuOpen = false
        settingsOpen = false
        languageOpen = false
        savesOpen = false
        cheatsOpen = false
        cheatEditor = null
        sentenceEditor = null
        clearThumbnails()
        sheetOpen = false
        syncLogicalPause()
    }

    private fun closeSheetsKeepingLookup() {
        menuOpen = false
        settingsOpen = false
        languageOpen = false
        savesOpen = false
        cheatsOpen = false
        cheatEditor = null
        sentenceEditor = null
        clearThumbnails()
        sheetOpen = false
        syncLogicalPause()
    }

    private fun clearThumbnails() {
        if (!clearThumbsOnClose) return
        slotThumbs.values.forEach { it?.recycle() }
        slotThumbs = emptyMap()
    }

    /**
     * Frame speed for the current logical state. 0 freezes emulation: the
     * GL renderer keeps calling LibretroDroid.step() while the view is
     * attached, and LibretroDroid.pause() on its own only stops audio and
     * drops input, so the core would keep advancing behind the lookup panel
     * unless step() itself runs zero frames.
     */
    private fun desiredFrameSpeed(): Int = when {
        corePaused -> 0
        ui.fastForward -> FAST_FORWARD_SPEED
        else -> 1
    }

    private fun applyFrameSpeed() {
        val view = retroView ?: return
        if (!surfaceReady) return
        val speed = desiredFrameSpeed()
        if (view.frameSpeed != speed) view.frameSpeed = speed
    }

    private fun syncLogicalPause() {
        val shouldPause = lookupPaused || sheetOpen || ui.logVisible
        // Never leave a synthetic touch-screen press or a held stick behind
        // when the reading panel, log or a sheet takes over the stage.
        if (shouldPause) {
            releaseHeldButtons()
            releasePointer()
            centerMotionAxes()
        }
        if (!surfaceReady) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val view = retroView ?: return
        if (shouldPause == corePaused) {
            applyFrameSpeed()
            return
        }
        corePaused = shouldPause
        // Freeze (or release) frames immediately, then let LibretroDroid
        // handle audio/input on the emulation thread.
        applyFrameSpeed()
        view.queueEvent {
            runCatching {
                if (shouldPause) LibretroDroid.pause() else LibretroDroid.resume()
            }
        }
    }

    private suspend fun pauseCoreForLookupAndWait() {
        val view = retroView ?: return
        if (!surfaceReady) return
        corePaused = true
        applyFrameSpeed()
        withContext(Dispatchers.IO) {
            // Always queue a pause behind anything already sent to the GL
            // thread and wait for it to run. syncLogicalPause() may have
            // already marked corePaused, but returning early here let the
            // core advance between the tap and PixelCopy, so OCR read the old
            // frame while the LCD showed a newer one. This latch guarantees
            // the frame is frozen before it is copied.
            val latch = CountDownLatch(1)
            try {
                view.queueEvent {
                    try {
                        runCatching { LibretroDroid.pause() }
                    } finally {
                        latch.countDown()
                    }
                }
                latch.await(500, TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {
                latch.countDown()
            }
        }
    }

    private suspend fun ensureCoreResumedAndWait() {
        val view = retroView ?: return
        if (!corePaused) return
        corePaused = false
        withContext(Dispatchers.IO) {
            val latch = CountDownLatch(1)
            view.queueEvent {
                runCatching { LibretroDroid.resume() }
                latch.countDown()
            }
            latch.await(300, TimeUnit.MILLISECONDS)
        }
    }

    private fun onSurfaceReady() {
        surfaceReady = true
        val view = retroView ?: return
        ui = ui.copy(ready = true)
        view.audioEnabled = settings.sound
        if (!prefs.gbaTourDone && gbaTourStep < 0) gbaTourStep = 0
        lifecycleScope.launch {
            if (pendingAutoState != null) {
                val state = pendingAutoState
                pendingAutoState = null
                val ok = withContext(Dispatchers.IO) {
                    runCatching { view.unserializeState(state!!) }.getOrDefault(false)
                }
                autoResumeApplied = ok
                if (!ok) Toast.makeText(this@GbaEmulatorActivity, R.string.emulator_resume_failed, Toast.LENGTH_LONG).show()
            }
            applyCheatsToCore()
            // Apply any pending lookup/sheet pause that happened before the
            // surface finished initializing.
            corePaused = false
            syncLogicalPause()
            scheduleAutoDetect()
        }
    }

    private fun onEmulatorError(code: Int) {
        Log.w(TAG, "Emulator error $code")
        val message = when (code) {
            GLRetroView.ERROR_LOAD_LIBRARY -> getString(R.string.emulator_core_unavailable_message)
            GLRetroView.ERROR_LOAD_GAME -> getString(R.string.emulator_game_load_failed)
            GLRetroView.ERROR_GL_NOT_COMPATIBLE -> getString(R.string.emulator_gl_failed)
            else -> getString(R.string.emulator_game_load_failed)
        }
        ui = ui.copy(errorMessage = message, controlsLocked = true)
    }

    override fun onResume() {
        super.onResume()
        if (!startedOnce) {
            startedOnce = true
            playStartMs = SystemClock.elapsedRealtime()
        }
        val view = retroView
        if (surfaceReady && view != null) {
            runCatching { view.audioEnabled = settings.sound }
            // Activity resume let the lifecycle observer resume the core;
            // reapply a logical pause held by the reading panel, log or a sheet.
            if (corePaused || lookupPaused || sheetOpen || ui.logVisible) {
                corePaused = false
                syncLogicalPause()
            } else {
                applyFrameSpeed()
            }
        }
        if (autoLanguage && detectedLanguage == null && surfaceReady) scheduleAutoDetect()
    }

    override fun onPause() {
        com.huabi.lens.tts.TtsEngine.stop()
        // Lift any held buttons or touch-screen pointer before the surface
        // goes away so the core never wakes up with a stuck press on resume.
        releaseHeldButtons()
        releasePointer()
        if (::rom.isInitialized && surfaceReady && ui.errorMessage == null) {
            // Keep a recent game frame cached for the Companion stream while
            // this activity is in the background (the live surface is gone
            // until we come back to the game).
            lifecycleScope.launch { runCatching { refreshCompanionJpeg() } }
            saveSessionBeforePause()
        }
        if (startedOnce) {
            val added = (SystemClock.elapsedRealtime() - playStartMs).coerceAtLeast(0L)
            if (::rom.isInitialized) GbaLibraryStore.touchPlayed(this, rom.id, added)
            startedOnce = false
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (companionFrameRegistered) {
            CompanionLive.setLocalJpegOverride(companionFrameToken, null)
            companionFrameRegistered = false
        }
        lookupJob?.cancel()
        wordJob?.cancel()
        autoDetectJob?.cancel()
        clearThumbnails()
        dialogueLogIo.shutdown()
        retroView?.let { view -> runCatching { lifecycle.removeObserver(view) } }
        super.onDestroy()
    }

    // ── Companion stream source ─────────────────────────────────────────

    /**
     * While this emulator is alive, the Companion sender streams the game
     * frame instead of a phone screenshot: no console chrome, controls or
     * status bar, and taps on the companion page resolve against the same
     * frame. Falls back to the last captured game frame if the surface is
     * between frames.
     */
    private fun registerCompanionGameFrame() {
        companionFrameRegistered = true
        CompanionLive.setLocalJpegOverride(companionFrameToken) { companionGameJpeg() }
    }

    private fun companionGameJpeg(): ByteArray? {
        val view = retroView ?: return lastCompanionJpeg
        if (view.width <= 0 || view.height <= 0) return lastCompanionJpeg
        // Called by RemoteFrameSender on its own IO thread. Waiting on the
        // main thread there is fine: the copy and the JPEG encode never
        // run on it (see [captureGameFrame] / [refreshCompanionJpeg]).
        return try {
            runBlocking {
                withTimeoutOrNull(1500) { refreshCompanionJpeg() }
            } ?: lastCompanionJpeg
        } catch (_: Throwable) {
            lastCompanionJpeg
        }
    }

    private suspend fun refreshCompanionJpeg(): ByteArray? {
        val frame = try {
            withTimeoutOrNull(1500) { captureGameFrame() }
        } catch (_: Throwable) {
            null
        } ?: return lastCompanionJpeg
        return try {
            // Scale + JPEG-encode off the main thread: this is up to a
            // couple of megapixel passes that used to block a frame.
            val jpeg = withContext(Dispatchers.Default) {
                val maxWidth = 1280
                val scaled = if (frame.width > maxWidth) {
                    val h = (frame.height.toLong() * maxWidth / frame.width).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(frame, maxWidth, h, true)
                } else {
                    frame
                }
                val out = ByteArrayOutputStream()
                val ok = scaled.compress(Bitmap.CompressFormat.JPEG, 74, out)
                if (scaled !== frame) scaled.recycle()
                if (ok) out.toByteArray() else null
            }
            if (jpeg != null) lastCompanionJpeg = jpeg
            jpeg ?: lastCompanionJpeg
        } catch (_: Throwable) {
            lastCompanionJpeg
        } finally {
            frame.recycle()
        }
    }

    private fun saveSessionBeforePause() {
        val view = retroView ?: return
        if (!::rom.isInitialized) return
        try {
            val sram = runCatching { view.serializeSRAM() }.getOrNull()
            if (sram != null && sram.isNotEmpty()) GbaLibraryStore.writeSram(this, rom.id, sram)
        } catch (e: Exception) {
            Log.w(TAG, "SRAM save failed", e)
        }
        try {
            val state = runCatching { view.serializeState() }.getOrNull()
            if (state != null && state.isNotEmpty()) {
                GbaLibraryStore.writeState(this, rom.id, GbaLibraryStore.SLOT_AUTO, state)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Auto state save failed", e)
        }
    }

    // ── Game screen tapping & OCR lookup ────────────────────────────────

    private fun onGameTapped() {
        if (ui.errorMessage != null || !ui.ready) return
        // A tap always reads the screen. While the lookup panel is already up
        // the game is still paused, so a second tap re-scans the same frozen
        // frame without leaving the reading view.
        if (ui.panel.visible && ui.panel.loading) return
        startLookup()
    }

    private fun retryLookup() {
        if (!ui.ready || ui.errorMessage != null) return
        val panel = ui.panel
        if (!panel.visible) {
            startLookup()
            return
        }
        // Retry translates ONLY the active sentence of the frozen frame:
        // re-running OCR would discard the words/notes being read, and
        // re-translating every row of the screen diluted the result.
        if (panel.error == null && panel.sourceText.isNotBlank() && !panel.sameLanguage) {
            val active = GbaSentenceSplitter.activeSentence(panel)
            if (active != null) {
                if (active.translationLoading) return
                if (active.translationFailed || active.translation.isNullOrBlank()) {
                    ensureSentenceTranslation(active.id, force = true)
                    return
                }
            }
        }
        startLookup()
    }

    /**
     * Translates one sentence and caches only successful results so a failed
     * service call is never replayed forever on Retry. Sentences are requested
     * lazily: the first row on scan, then whichever sentence the reader picks
     * or focuses a word in, instead of translating the whole screen upfront.
     */
    private fun ensureSentenceTranslation(id: Int, force: Boolean = false) {
        val panel = ui.panel
        val sentence = panel.sentences.firstOrNull { it.id == id } ?: return
        if (panel.sameLanguage || sentence.text.isBlank()) return
        if (!force && (sentence.translationLoading || sentence.translationFailed ||
                !sentence.translation.isNullOrBlank())
        ) return
        val language = resolvedLanguage
        val request = GbaSentenceSplitter.translationRequest(sentence.text, language)
        if (request.isBlank()) return
        val key = request to language
        val cached = synchronized(translationCache) { translationCache[key] }
        if (cached != null) {
            applySentenceTranslation(id, sentence.text, cached)
            return
        }
        setSentenceTranslationState(id) { it.copy(translationLoading = true, translationFailed = false) }
        val gen = lookupGeneration
        val entryId = currentLogEntryId
        lifecycleScope.launch {
            val result = translateText(request, language)
            if (!result.failed && !result.text.isNullOrBlank()) {
                synchronized(translationCache) { translationCache[key] = result }
            }
            if (gen != lookupGeneration) return@launch
            if (currentLogEntryId != entryId) return@launch
            applySentenceTranslation(id, sentence.text, result)
        }
    }

    /** Focus the sentence that owns [wordId] and fetch its translation. */
    private fun ensureSentenceForWord(wordId: Int) {
        val unit = GbaSentenceSplitter.sentenceForToken(ui.panel, wordId) ?: return
        ensureSentenceTranslation(unit.id)
        ensureSentenceGrammar(unit.id)
        if (prefs.readSentenceOnTap) speakCapturedLine(showAlerts = false)
    }

    /** Matches grammar points only against this sentence, never the whole frame. */
    private fun ensureSentenceGrammar(id: Int) {
        val panel = ui.panel
        val unit = panel.sentences.firstOrNull { it.id == id } ?: return
        if (unit.grammarChecked || unit.text.isBlank()) return
        val text = unit.text
        setSentenceGrammarChecked(id)
        val gen = lookupGeneration
        val entryId = currentLogEntryId
        val lang = resolvedLanguage
        lifecycleScope.launch {
            val notes = runCatching {
                GbaTextAnalyzer.grammarNotes(this@GbaEmulatorActivity, text, lang)
            }.getOrDefault(emptyList())
            if (gen != lookupGeneration || currentLogEntryId != entryId) return@launch
            val latest = ui.panel
            if (latest.sentences.none { it.text == text }) return@launch
            val updated = latest.sentences.map { sentenceUnit ->
                if (sentenceUnit.text == text) {
                    sentenceUnit.copy(grammarNotes = notes, grammarChecked = true)
                } else sentenceUnit
            }
            ui = ui.copy(panel = latest.copy(sentences = updated))
            entryId?.let { updateLogEntry(it) { entry -> entry.copy(sentences = updated) } }
        }
    }

    private fun setSentenceGrammarChecked(id: Int) {
        val panel = ui.panel
        if (panel.sentences.none { it.id == id }) return
        val updated = panel.sentences.map { unit ->
            if (unit.id == id) unit.copy(grammarChecked = true) else unit
        }
        ui = ui.copy(panel = panel.copy(sentences = updated))
    }

    private fun setSentenceTranslationState(id: Int, transform: (GbaSentenceUnit) -> GbaSentenceUnit) {
        val panel = ui.panel
        if (panel.sentences.none { it.id == id }) return
        val updated = panel.sentences.map { if (it.id == id) transform(it) else it }
        ui = ui.copy(
            panel = panel.copy(
                sentences = updated,
                translation = GbaSentenceSplitter.aggregateTranslation(updated),
                translationLoading = updated.any { it.translationLoading },
                translationFailed = updated.any { it.translationFailed } &&
                    updated.none { !it.translation.isNullOrBlank() },
            ),
        )
        currentLogEntryId?.let { updateLogEntrySentences(it, updated) }
    }

    private fun applySentenceTranslation(id: Int, text: String, result: GbaTextAnalyzer.Translation) {
        val panel = ui.panel
        if (!panel.visible) return
        // Match by edited text, never by id alone: an in-flight translation
        // for the pre-edit text must not overwrite the user's edited sentence.
        if (panel.sentences.none { it.text == text }) return
        val updated = panel.sentences.map { unit ->
            if (unit.text == text) {
                unit.copy(
                    translation = result.text?.takeIf { it.isNotBlank() },
                    translationLoading = false,
                    translationFailed = result.failed,
                )
            } else unit
        }
        ui = ui.copy(
            panel = panel.copy(
                sentences = updated,
                translation = GbaSentenceSplitter.aggregateTranslation(updated),
                translationLoading = updated.any { it.translationLoading },
                translationFailed = updated.any { it.translationFailed } &&
                    updated.none { !it.translation.isNullOrBlank() },
            ),
        )
        currentLogEntryId?.let { updateLogEntrySentences(it, updated) }
    }

    private fun updateLogEntrySentences(entryId: Int, sentences: List<GbaSentenceUnit>) {
        updateLogEntry(entryId) { entry ->
            entry.copy(
                sentences = sentences,
                translation = GbaSentenceSplitter.aggregateTranslation(sentences),
                translationFailed = sentences.any { it.translationFailed } &&
                    sentences.none { !it.translation.isNullOrBlank() },
            )
        }
    }

    private fun selectSentence(id: Int) {
        val panel = ui.panel
        if (panel.sentences.none { it.id == id }) return
        val selectedId = panel.selectedWordId
        val settledWords = if (selectedId == null) {
            panel.words
        } else {
            panel.words.map { w ->
                if (w.id == selectedId && w.loading && w.definition == null) w.copy(loading = false) else w
            }
        }
        if (panel.focusedSentenceId != id || panel.selectedWordId != null) {
            ui = ui.copy(
                panel = panel.copy(
                    selectedWordId = null,
                    focusedSentenceId = id,
                    words = settledWords,
                ),
            )
        }
        ensureSentenceTranslation(id)
        ensureSentenceGrammar(id)
        if (prefs.readSentenceOnTap) speakCapturedLine(showAlerts = false)
    }

    private fun openSentenceEditor(id: Int) {
        val unit = ui.panel.sentences.firstOrNull { it.id == id } ?: return
        sentenceEditor = GbaSentenceEditorState(
            sentenceId = id,
            original = unit.text,
        )
    }

    /**
     * Replaces a detected sentence with the user's corrected text and
     * retranslates it. The old sentence's word chips are removed, the edited
     * sentence is tokenized/annotated again off the main thread, and the new
     * chips/annotated runs replace only that sentence.
     */
    private fun editSentence(sentenceId: Int, text: String) {
        val panel = ui.panel
        val old = panel.sentences.firstOrNull { it.id == sentenceId } ?: return
        val lang = resolvedLanguage
        val entryId = currentLogEntryId
        val gen = lookupGeneration
        val baseId = maxOf(nextEditedWordId, (panel.words.maxOfOrNull { it.id } ?: 0) + 1)
        nextEditedWordId = baseId + 1024
        val retainedWords = panel.words.filterNot { it.id in old.tokenIds }
        val edited = old.copy(
            text = text,
            pieces = listOf(GbaTextAnalyzer.SourcePiece(text)),
            tokenIds = emptySet(),
            translation = null,
            translationLoading = true,
            translationFailed = false,
            grammarNotes = emptyList(),
            grammarChecked = false,
        )
        val updatedSentences = panel.sentences.map { if (it.id == sentenceId) edited else it }
        ui = ui.copy(
            panel = panel.copy(
                sentences = updatedSentences,
                selectedWordId = null,
                focusedSentenceId = sentenceId,
                words = retainedWords,
            ),
        )
        if (entryId != null) {
            updateLogEntry(entryId) { entry ->
                entry.copy(
                    sentences = updatedSentences,
                    words = retainedWords,
                    translation = GbaSentenceSplitter.aggregateTranslation(updatedSentences),
                    translationFailed = false,
                )
            }
        }
        ensureSentenceTranslation(sentenceId, force = true)
        ensureSentenceGrammar(sentenceId)
        lifecycleScope.launch {
            val tokens = GbaTextAnalyzer.tokenize(
                this@GbaEmulatorActivity, text, lang, items = listOf(text),
            ).mapIndexed { index, tok -> tok.copy(id = baseId + index, itemIndex = 0) }
            val pieces = GbaTextAnalyzer.annotateSource(
                this@GbaEmulatorActivity, text, lang, tokens, listOf(text),
            )
            if (gen != lookupGeneration || currentLogEntryId != entryId) return@launch
            val latest = ui.panel
            val current = latest.sentences.firstOrNull { it.id == sentenceId } ?: return@launch
            if (current.text != text) return@launch
            val annotated = if (pieces.joinToString("") { it.text } == text) pieces else listOf(
                GbaTextAnalyzer.SourcePiece(text),
            )
            val tokenIds = tokens.map { it.id }.toSet()
            val finalSentences = latest.sentences.map { unit ->
                if (unit.id == sentenceId) unit.copy(pieces = annotated, tokenIds = tokenIds) else unit
            }
            val newChips = tokens.map { tok ->
                GbaWordChip(
                    id = tok.id,
                    surface = tok.surface,
                    lookupForm = tok.lookupForm,
                    reading = tok.reading,
                )
            }
            val finalWords = latest.words.filterNot { it.id in current.tokenIds } + newChips
            ui = ui.copy(
                panel = latest.copy(sentences = finalSentences, words = finalWords),
            )
            if (entryId != null) {
                updateLogEntry(entryId) { entry ->
                    entry.copy(sentences = finalSentences, words = finalWords)
                }
            }
        }
    }

    private fun startLookup() {
        sentenceEditor = null
        if (surfaceReady.not()) {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                // Wait briefly for the first surface, then try once.
                lifecycleScope.launch {
                    delay(250)
                    if (surfaceReady && ui.errorMessage == null) startLookup()
                }
            }
            return
        }
        if (ui.errorMessage != null) return
        autoDetectJob?.cancel()
        lookupJob?.cancel()
        wordJob?.cancel()
        val gen = ++lookupGeneration
        lookupPaused = true
        // Pause the game immediately on the tap; the coroutine below then
        // awaits the paused core before copying the frame for OCR.
        syncLogicalPause()
        currentLogEntryId = null
        val keepExpanded = ui.panel.visible && ui.panel.expanded
        val label = GbaTextAnalyzer.languageLabel(selectedLanguage)
        ui = ui.copy(
            panel = GbaLookupPanelState(
                visible = true,
                expanded = keepExpanded,
                loading = true,
                languageLabel = label,
                autoLanguage = autoLanguage,
            ),
            logVisible = false,
            controlsLocked = sheetOpen,
        )
        syncLogicalPause()
        lookupJob = lifecycleScope.launch {
            // Pause BEFORE capturing so the frame cannot advance while OCR
            // and translation run.
            pauseCoreForLookupAndWait()
            val frame = captureGameFrame()
            if (frame == null) {
                if (gen == lookupGeneration) {
                    ui = ui.copy(
                        panel = ui.panel.copy(
                            loading = false,
                            error = getString(R.string.gba_lookup_error_fallback),
                        ),
                    )
                }
                return@launch
            }
            val ocr = withContext(Dispatchers.Default) {
                GbaTextAnalyzer.recognizeScreen(
                    ctx = this@GbaEmulatorActivity,
                    bitmap = frame,
                    forcedLanguage = if (autoLanguage) null else selectedLanguage,
                    cachedDetected = if (autoLanguage) detectedLanguage else null,
                    headerHint = headerHint,
                    appLanguage = defaultAppLanguage(),
                )
            }
            frame.recycle()
            if (gen != lookupGeneration) return@launch
            if (ocr == null) {
                ui = ui.copy(
                    panel = ui.panel.copy(
                        loading = false,
                        error = getString(R.string.emulator_no_text_found_message),
                        languageLabel = label,
                        autoLanguage = autoLanguage,
                    ),
                )
                return@launch
            }
            resolvedLanguage = ocr.language
            if (autoLanguage && ocr.autoDetected) {
                detectedLanguage = ocr.language
                GbaLibraryStore.markDetectedLanguage(this@GbaEmulatorActivity, rom.id, ocr.language.code)
            }
            if (gen != lookupGeneration) return@launch
            val newLabel = GbaTextAnalyzer.languageLabel(ocr.language)
            val langCode = ocr.language.code
            val targetLang = prefs.targetLang.ifBlank { "en" }
            val sameLanguage = SourceLanguageProfiles[ocr.language].translationCode
                .equals(targetLang, ignoreCase = true)
            // On a CJK game screen an English copyright/logo footer is OCR
            // furniture, not study content: it stays in the visible source
            // line but is not translated, turned into word chips, or handed
            // to the word-detail dialog's sentence/grammar panel.
            val furnitureItems = if (ocr.language == SourceLangId.EN) {
                emptySet()
            } else {
                ocr.items.indices.filterTo(HashSet()) { i ->
                    GbaTextAnalyzer.isLatinFurnitureLine(ocr.items[i])
                }
            }
            val translatable = ocr.items.filterIndexed { i, _ -> i !in furnitureItems }
            val studyText = translatable.joinToString("\n").ifBlank { ocr.text }
            // Split the screen into independently translatable sentences/rows
            // immediately, before tokenization annotates them, so the first
            // row starts translating right away instead of waiting for the
            // whole screen.
            val baseSentences = GbaSentenceSplitter.build(
                items = ocr.items,
                fullText = ocr.text,
                furnitureItems = furnitureItems,
            )
            // Reuse the existing log row when the same line and language are
            // scanned again, otherwise add the new line at the top.
            val entryId = ui.dialogLog.firstOrNull {
                it.sourceText == ocr.text && it.languageCode == langCode
            }?.id ?: nextLogEntryId++
            currentLogEntryId = entryId
            val freshEntry = GbaDialogLogEntry(
                id = entryId,
                sourceText = ocr.text,
                studyText = studyText,
                sentences = baseSentences,
                languageLabel = newLabel,
                languageCode = langCode,
                sameLanguage = sameLanguage,
            )
            ui = ui.copy(
                panel = GbaLookupPanelState(
                    visible = true,
                    expanded = keepExpanded,
                    loading = false,
                    sourceText = ocr.text,
                    studyText = studyText,
                    sentences = baseSentences,
                    sameLanguage = sameLanguage,
                    languageLabel = newLabel,
                    languageCode = langCode,
                    autoLanguage = autoLanguage,
                ),
                dialogLog = listOf(freshEntry) + ui.dialogLog.filter { it.id != entryId },
            )
            persistDialogueLog()
            // Feed the shared game-session store so the emulator sitting shows
            // up in the global recap / word log like every other lookup loop.
            runCatching {
                GameSessionStore.recordCapture(
                    context = this@GbaEmulatorActivity,
                    sourceLang = langCode,
                    targetLang = targetLang,
                )
            }
            baseSentences.firstOrNull()?.let {
                ensureSentenceTranslation(it.id)
                ensureSentenceGrammar(it.id)
            }
            if (prefs.readSentenceOnTap) speakCapturedLine(showAlerts = false)
            coroutineScope {
                val tokensDef = async {
                    GbaTextAnalyzer.tokenize(
                        this@GbaEmulatorActivity, ocr.text, ocr.language, items = ocr.items,
                    ).filter { it.itemIndex !in furnitureItems }
                }
                val tokens = tokensDef.await()
                if (gen != lookupGeneration) return@coroutineScope
                val boxesAligned = ocr.itemBoxes.size == ocr.items.size
                val chips = tokens.map { tok ->
                    val itemText = ocr.items.getOrNull(tok.itemIndex).orEmpty()
                    val itemLines = itemText.split('\n')
                    val lineStarts = IntArray(itemLines.size)
                    for (i in 1 until itemLines.size) {
                        lineStarts[i] = lineStarts[i - 1] + itemLines[i - 1].length + 1
                    }
                    fun lineIndexAt(pos: Int): Int {
                        if (lineStarts.isEmpty()) return 0
                        var idx = 0
                        for (i in lineStarts.indices) {
                            if (lineStarts[i] <= pos) idx = i else break
                        }
                        return idx
                    }
                    val startLine = lineIndexAt(tok.startInItem)
                    val endLine = lineIndexAt((tok.endInItem - 1).coerceAtLeast(tok.startInItem))
                    val lineText = itemLines.getOrNull(startLine).orEmpty()
                    val perItemLines = ocr.itemLineBoxes.getOrNull(tok.itemIndex)
                    val row = (perItemLines?.getOrNull(startLine)
                        ?: ocr.itemBoxes.getOrNull(tok.itemIndex)?.takeIf { boxesAligned })
                    val lineCols = ocr.itemLineCharBoxes.getOrNull(tok.itemIndex)?.getOrNull(startLine)
                    val colStart = (tok.startInItem - lineStarts.getOrElse(startLine) { 0 })
                        .coerceIn(0, lineText.length)
                    val colEnd = if (endLine == startLine) {
                        (tok.endInItem - lineStarts.getOrElse(startLine) { 0 })
                            .coerceIn(colStart, lineText.length)
                    } else {
                        lineText.length
                    }
                    var wordBox: GbaTextAnalyzer.NormBox? = null
                    if (lineCols != null && lineCols.isNotEmpty() && colEnd > colStart) {
                        // Prefer OCR's exact per-character glyph boxes: the
                        // local parser's token range maps to the real strokes
                        // instead of assuming a uniform character width.
                        var l = Float.POSITIVE_INFINITY
                        var t = Float.POSITIVE_INFINITY
                        var r = Float.NEGATIVE_INFINITY
                        var b = Float.NEGATIVE_INFINITY
                        for (i in colStart until colEnd.coerceAtMost(lineCols.size)) {
                            val cb = lineCols.getOrNull(i) ?: continue
                            if (cb.left < l) l = cb.left
                            if (cb.top < t) t = cb.top
                            if (cb.right > r) r = cb.right
                            if (cb.bottom > b) b = cb.bottom
                        }
                        if (r > l && b > t) {
                            wordBox = GbaTextAnalyzer.NormBox(l, t, r, b)
                        }
                    }
                    val lineLen = lineText.length
                    if (wordBox == null && row != null && lineLen > 0) {
                        val f0 = (colStart.toFloat() / lineLen).coerceIn(0f, 1f)
                        val f1 = (colEnd.toFloat() / lineLen).coerceIn(f0, 1f)
                        val width = row.right - row.left
                        val w0 = row.left + width * f0
                        val w1 = (w0 + (width * (f1 - f0)).coerceAtLeast(width * 0.04f))
                            .coerceAtMost(row.right)
                        wordBox = GbaTextAnalyzer.NormBox(w0, row.top, w1, row.bottom)
                    }
                    GbaWordChip(
                        id = tok.id,
                        surface = tok.surface,
                        lookupForm = tok.lookupForm,
                        reading = tok.reading,
                        box = wordBox,
                        lineBox = row ?: wordBox,
                    )
                }
                val pieces = GbaTextAnalyzer.annotateSource(
                    this@GbaEmulatorActivity, ocr.text, ocr.language, tokens, ocr.items,
                )
                val builtSentences = GbaSentenceSplitter.build(
                    items = ocr.items,
                    fullText = ocr.text,
                    tokens = tokens,
                    pieces = pieces,
                    furnitureItems = furnitureItems,
                )
                if (currentLogEntryId == entryId) {
                    val mergedSentences = GbaSentenceSplitter.withStateFrom(
                        builtSentences, ui.panel.sentences,
                    )
                    ui = ui.copy(
                        panel = ui.panel.copy(
                            words = chips,
                            sourcePieces = pieces,
                            sentences = mergedSentences,
                        ),
                    )
                    updateLogEntry(entryId) {
                        it.copy(
                            words = chips,
                            sourcePieces = pieces,
                            sentences = mergedSentences,
                        )
                    }
                } else {
                    updateLogEntry(entryId) { it.copy(words = chips, sourcePieces = pieces) }
                }
            }
        }
    }

    private suspend fun translateText(text: String, language: SourceLangId): GbaTextAnalyzer.Translation =
        GbaTextAnalyzer.translate(this, text, language)

    /** Update one dialogue-log row without disturbing the open reading panel. */
    private fun updateLogEntry(entryId: Int, transform: (GbaDialogLogEntry) -> GbaDialogLogEntry) {
        ui = ui.copy(
            dialogLog = ui.dialogLog.map { if (it.id == entryId) transform(it) else it },
        )
        persistDialogueLog()
    }

    /** Tap on the peek card: grow it into the full reading panel. */
    private fun expandLookup() {
        if (!ui.panel.visible || ui.panel.expanded) return
        ui = ui.copy(panel = ui.panel.copy(expanded = true))
    }

    /** Fold the full reader back into the compact peek while staying paused. */
    private fun collapseLookup() {
        if (!ui.panel.visible || !ui.panel.expanded) return
        ui = ui.copy(panel = ui.panel.copy(expanded = false))
    }

    private fun openLog() {
        sentenceEditor = null
        if (ui.errorMessage != null) return
        lookupGeneration++
        lookupJob?.cancel()
        wordJob?.cancel()
        lookupJob = null
        wordJob = null
        lookupPaused = false
        currentLogEntryId = null
        ui = ui.copy(
            panel = GbaLookupPanelState(
                visible = false,
                languageLabel = GbaTextAnalyzer.languageLabel(resolvedLanguage),
                autoLanguage = autoLanguage,
            ),
            logVisible = true,
            controlsLocked = sheetOpen,
        )
        syncLogicalPause()
    }

    private fun closeLogAndResume() {
        ui = ui.copy(logVisible = false, controlsLocked = sheetOpen)
        syncLogicalPause()
    }

    private fun clearLog() {
        currentLogEntryId = null
        ui = ui.copy(dialogLog = emptyList())
        val romId = if (::rom.isInitialized) rom.id else null
        if (romId != null && !dialogueLogIo.isShutdown) {
            val ctx = applicationContext
            dialogueLogIo.execute { GbaDialogueLogStore.delete(ctx, romId) }
        }
    }

    /** Share the current per-game dialogue log as plain text (or copy it). */
    private fun shareDialogueLog() {
        val entries = ui.dialogLog
        if (entries.isEmpty()) return
        val gameTitle = if (::rom.isInitialized) rom.title else ""
        val text = GbaDialogueLogExport.toPlainText(entries, gameTitle)
        if (text.isBlank()) return
        val chooserTitle = getString(R.string.emulator_polish_share_log_chooser)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, chooserTitle)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        runCatching { startActivity(Intent.createChooser(send, chooserTitle)) }
            .onFailure {
                runCatching {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText(chooserTitle, text))
                    Toast.makeText(
                        this@GbaEmulatorActivity,
                        R.string.emulator_polish_share_log_copied,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
    }

    /** End the active game session (if any) and open the shared recap. */
    private fun openSessionRecap() {
        val ended = runCatching { GameSessionStore.endSession(this) }.getOrNull()
        val targetId = ended?.id
            ?: runCatching { GameSessionStore.activeOrLastSession(this)?.id }.getOrNull()
        runCatching { startActivity(SessionRecapActivity.intent(this, targetId)) }
            .onFailure {
                Toast.makeText(
                    this@GbaEmulatorActivity,
                    R.string.emulator_polish_recap_unavailable,
                    Toast.LENGTH_SHORT,
                ).show()
            }
    }

    /** Persist the per-game dialogue log off the main thread. */
    private fun persistDialogueLog() {
        if (!::rom.isInitialized || dialogueLogIo.isShutdown) return
        val romId = rom.id
        val entries = ui.dialogLog
        val ctx = applicationContext
        dialogueLogIo.execute { GbaDialogueLogStore.save(ctx, romId, entries) }
    }

    private fun openLogEntry(entryId: Int) {
        val entry = ui.dialogLog.firstOrNull { it.id == entryId } ?: return
        ++lookupGeneration
        lookupJob?.cancel()
        wordJob?.cancel()
        lookupJob = null
        wordJob = null
        resolvedLanguage = SourceLangId.fromCode(entry.languageCode)
            ?.takeIf { it in SUPPORTED_OCR_LANGS } ?: resolvedLanguage
        currentLogEntryId = entry.id
        val restoredSentences = entry.sentences.ifEmpty {
            GbaSentenceSplitter.restoreLegacy(entry)
        }
        val studyText = entry.studyText.ifBlank {
            entry.sourceText.lines()
                .filterNot { GbaTextAnalyzer.isLatinFurnitureLine(it) }
                .joinToString("\n")
                .ifBlank { entry.sourceText }
        }
        lookupPaused = true
        ui = ui.copy(
            panel = GbaLookupPanelState(
                visible = true,
                expanded = true,
                loading = false,
                sourceText = entry.sourceText,
                studyText = studyText,
                translation = entry.translation,
                translationFailed = entry.translationFailed,
                sameLanguage = entry.sameLanguage,
                words = entry.words,
                selectedWordId = null,
                focusedSentenceId = restoredSentences.firstOrNull()?.id,
                sentences = restoredSentences,
                grammarNotes = entry.grammarNotes,
                sourcePieces = entry.sourcePieces,
                languageLabel = entry.languageLabel.ifBlank {
                    GbaTextAnalyzer.languageLabel(resolvedLanguage)
                },
                languageCode = entry.languageCode,
                autoLanguage = autoLanguage,
            ),
            logVisible = false,
            controlsLocked = sheetOpen,
        )
        syncLogicalPause()
        // A log row saved before sentences were stored (or whose active
        // sentence never got translated) picks only that sentence back up.
        val active = GbaSentenceSplitter.activeSentence(ui.panel)
        if (active != null) {
            if (!entry.sameLanguage && active.translation.isNullOrBlank() &&
                !active.translationFailed
            ) {
                ensureSentenceTranslation(active.id)
            }
            ensureSentenceGrammar(active.id)
        }
    }

    /** Reads the captured line aloud with the device voice, offline.
     *  [showAlerts] is false for the automatic read-sentence-on-tap path so
     *  a missing voice never interrupts reading with a dialog. */
    private fun speakCapturedLine(showAlerts: Boolean = true) {
        val panel = ui.panel
        val active = GbaSentenceSplitter.activeSentence(panel)
        val text = (active?.text ?: panel.studyText.ifBlank { panel.sourceText }).trim()
        if (text.isEmpty()) return
        val lang = resolvedLanguage
        lifecycleScope.launch {
            val result = com.huabi.lens.tts.TtsEngine.speak(
                applicationContext, text, lang,
            )
            if (!showAlerts) return@launch
            when (result) {
                is com.huabi.lens.tts.TtsEngine.SpeakResult.Spoken -> Unit
                com.huabi.lens.tts.TtsEngine.SpeakResult.NoEngine -> {
                    com.huabi.lens.ui.showTtsNoEngineDialog(
                        com.huabi.lens.ui.TtsAlertTarget.InActivity(this@GbaEmulatorActivity),
                    ) { }
                }
                is com.huabi.lens.tts.TtsEngine.SpeakResult.LanguageUnsupported -> {
                    com.huabi.lens.ui.showTtsLanguageUnsupportedDialog(
                        com.huabi.lens.ui.TtsAlertTarget.InActivity(this@GbaEmulatorActivity),
                        lang,
                        result.engineLabel,
                    )
                }
            }
        }
    }

    private fun closeLookupAndResume() {
        sentenceEditor = null
        com.huabi.lens.tts.TtsEngine.stop()
        lookupGeneration++
        lookupJob?.cancel()
        wordJob?.cancel()
        lookupJob = null
        wordJob = null
        lookupPaused = false
        currentLogEntryId = null
        ui = ui.copy(
            panel = GbaLookupPanelState(
                visible = false,
                languageLabel = GbaTextAnalyzer.languageLabel(resolvedLanguage),
                autoLanguage = autoLanguage,
            ),
            logVisible = false,
            controlsLocked = sheetOpen,
        )
        syncLogicalPause()
    }

    /**
     * A word box tapped directly on the paused LCD: focus it and put its
     * info in the readout/anchored card while the line glows, without
     * covering the game with the full-screen dialog. Tapping the anchored
     * card (or the chip) opens that dialog.
     */
    private fun focusScreenWord(id: Int) {
        selectWord(id, showDialog = false)
    }

    /** Dismiss the on-screen word focus (outside tap on the LCD). */
    private fun clearScreenWordSelection() {
        val panel = ui.panel
        val selectedId = panel.selectedWordId ?: return
        wordJob?.cancel()
        // Drop the cancelled lookup's spinner so a deselected word never
        // looks stuck loading in the readout chips/tabs.
        val words = panel.words.map { w ->
            if (w.id == selectedId && w.loading && w.definition == null) w.copy(loading = false) else w
        }
        // Keep the sentence that owned the word in view after deselecting.
        val sentence = GbaSentenceSplitter.sentenceForToken(panel, selectedId)
        ui = ui.copy(
            panel = panel.copy(
                selectedWordId = null,
                focusedSentenceId = sentence?.id ?: panel.focusedSentenceId,
                words = words,
            ),
        )
    }

    private fun selectWord(id: Int, showDialog: Boolean = true) {
        val panel = ui.panel
        val word = panel.words.firstOrNull { it.id == id } ?: return
        // Default popup behaviour mirrors the manga reader's word dialog:
        // tapping a chip opens the rich WordDetailBottomSheet over the paused
        // game. On-screen box taps focus the word in place instead.
        // Switching focus away from a word still looking up must clear its
        // spinner; its job may still finish into the log/cache, but this
        // panel's chip is no longer the selected one and would stay loading.
        val settledWords = panel.words.map { w ->
            if (w.id != id && w.loading && w.definition == null) w.copy(loading = false) else w
        }
        // Never open the full dictionary page while the word has no info yet
        // (or is still loading): first focus it, load its details in place,
        // and let a later tap/open-entry press show the rich page.
        val readyForDialog = word.definition != null && !word.loading
        val popupShown = if (showDialog && readyForDialog) showWordDialog(word) else false
        if (showDialog && readyForDialog && !popupShown) {
            // The sheet cannot represent a game read in another language;
            // open the dedicated dictionary page instead of a dead tap.
            openFullEntry(id)
        }
        if (readyForDialog) {
            // Preserve the reader mode the user is in: a chip tapped from the
            // compact peek stays in peek (now focused on this word), while one
            // tapped in the expanded reader returns to that reader after the
            // popup closes instead of collapsing unexpectedly.
            ui = ui.copy(panel = panel.copy(selectedWordId = id, words = settledWords))
            ensureSentenceForWord(id)
            return
        }
        if (panel.selectedWordId == id && word.loading) return
        val token = GbaTextAnalyzer.Token(
            id = word.id,
            surface = word.surface,
            lookupForm = word.lookupForm.ifBlank { word.surface },
            reading = word.reading,
        )
        val lang = resolvedLanguage
        val entryId = currentLogEntryId
        wordJob?.cancel()
        ui = ui.copy(
            panel = panel.copy(
                selectedWordId = id,
                words = settledWords.map { if (it.id == id) it.copy(loading = true) else it },
            ),
        )
        ensureSentenceForWord(id)
        wordJob = lifecycleScope.launch {
            val key = Triple(lang, token.lookupForm, token.surface)
            val info = synchronized(wordCache) { wordCache[key] }
                ?: GbaTextAnalyzer.lookupWord(this@GbaEmulatorActivity, token, lang).also { found ->
                    synchronized(wordCache) { wordCache[key] = found }
                }
            val packMissing = info.definitions.isEmpty() && runCatching {
                com.huabi.lens.language.LanguagePackStore.isInstalled(
                    applicationContext, lang.packId,
                )
            }.getOrDefault(true).not()
            val defText = if (info.definitions.isEmpty()) {
                if (packMissing) {
                    getString(R.string.emulator_dictionary_missing, GbaTextAnalyzer.languageLabel(lang))
                } else {
                    getString(R.string.emulator_no_definition, token.surface)
                }
            } else {
                info.definitions.joinToString("\n")
            }
            val latest = ui.panel
            val updatedWords = latest.words.map {
                if (it.id == id) it.copy(
                    definition = defText,
                    forms = info.forms,
                    kanji = info.kanji,
                    loading = false,
                    dictionaryMissing = packMissing,
                ) else it
            }
            if (latest.selectedWordId == id) {
                ui = ui.copy(
                    panel = latest.copy(
                        selectedWordId = id,
                        words = updatedWords,
                    ),
                )
            }
            if (entryId != null) {
                updateLogEntry(entryId) { entry ->
                    entry.copy(
                        words = entry.words.map {
                            if (it.id == id) it.copy(
                                definition = defText,
                                forms = info.forms,
                                kanji = info.kanji,
                                loading = false,
                            ) else it
                        },
                    )
                }
            }
            if (info.definitions.isNotEmpty()) {
                val line = latest.sourceText
                withContext(Dispatchers.IO) {
                    runCatching {
                        ReaderLookupLog.record(
                            ctx = this@GbaEmulatorActivity,
                            word = token.surface,
                            reading = token.reading,
                            bookId = "emulator:${rom.id}",
                            page = 0,
                            context = line.take(200),
                            lang = lang.code,
                        )
                    }
                    runCatching {
                        val sessionWord = token.lookupForm.ifBlank { token.surface }
                        val status = WordStateActions.statusOf(
                            this@GbaEmulatorActivity,
                            lang.code,
                            sessionWord,
                            token.surface,
                        ).name
                        GameSessionStore.recordLookup(
                            context = this@GbaEmulatorActivity,
                            word = sessionWord,
                            reading = token.reading.ifBlank { null },
                            status = status,
                            sourceLang = lang.code,
                            targetLang = prefs.targetLang.ifBlank { "en" },
                        )
                    }
                }
            }
        }
    }

    private fun openFullEntry(id: Int) {
        val word = ui.panel.words.firstOrNull { it.id == id } ?: return
        // The explicit "Open full entry" action always opens the rich word
        // detail sheet (the same page used by the Reader): forms, source
        // grammar, definitions and Anki. Tapping a word in the On Screen line
        // or a chip only focuses it on the peek card. Fall back to the
        // dictionary search screen only when the sheet cannot open.
        if (showWordDialog(word)) return
        if ((resolvedLanguage == SourceLangId.ZH || resolvedLanguage == SourceLangId.ZH_HANT) &&
            !LanguagePackStore.isInstalled(this, SourceLangId.ZH)
        ) {
            Toast.makeText(this, R.string.news_word_lookup_failed, Toast.LENGTH_LONG).show()
            return
        }
        val query = word.lookupForm.ifBlank { word.surface }
        val intent = Intent(this, DictionaryLookupActivity::class.java)
            .putExtra(DictionaryLookupActivity.EXTRA_QUERY, query)
        if (resolvedLanguage != prefs.sourceLangId) {
            intent.putExtra(DictionaryLookupActivity.EXTRA_SOURCE_LANG, resolvedLanguage.code)
        }
        startActivity(intent)
    }

    /**
     * Shows the reader-style word detail dialog over the paused emulator.
     * Returns false when the dialog cannot represent the game's detected
     * language (the caller then falls back to the dictionary screen).
     */
    private fun showWordDialog(word: GbaWordChip): Boolean {
        // The sheet takes the game's resolved language explicitly
        // (sourceLangId below), so it works even when the game differs from
        // the app's source language.
        if (supportFragmentManager.findFragmentByTag(WordDetailBottomSheet.TAG) != null) return true
        val panel = ui.panel
        val results = panel.words.associate { w ->
            w.surface to Triple(w.reading, w.definition.orEmpty(), 0)
        }.takeIf { it.isNotEmpty() }
        // The word dialog reads the word's own sentence, not every unrelated
        // menu row OCR picked up on the same frame.
        val activeSentence = GbaSentenceSplitter.sentenceForToken(panel, word.id)
            ?: GbaSentenceSplitter.activeSentence(panel)
        WordDetailBottomSheet.newInstance(
            word = word.lookupForm.ifBlank { word.surface },
            reading = word.reading.ifBlank { null },
            surface = word.surface,
            screenshotPath = null,
            // The dialog's sentence/grammar panel should see the study line
            // (without OCR copyright/logo furniture), not the raw scan.
            sentenceOriginal = (activeSentence?.text ?: panel.studyText.ifBlank { panel.sourceText })
                .takeIf { it.isNotBlank() },
            sentenceTranslation = activeSentence?.translation?.takeIf { it.isNotBlank() }
                ?: panel.translation,
            sentenceWordResults = results,
            lookupForm = word.lookupForm.ifBlank { word.surface },
            lookupReading = word.reading.ifBlank { null },
            ownSentence = true,
            sourceLangId = resolvedLanguage,
        ).show(supportFragmentManager, WordDetailBottomSheet.TAG)
        return true
    }

    private fun copyPanelText() {
        // Only the translation itself: the copy pill appears beside the
        // translation card, and the "Copied" state on the pill is the
        // feedback (a second Toast here just double-confirms).
        val panel = ui.panel
        val text = (GbaSentenceSplitter.activeSentence(panel)?.translation
            ?: panel.translation).orEmpty()
        if (text.isBlank()) return
        copyTextToClipboard(text, toast = false)
    }

    private fun copySourceText() {
        val panel = ui.panel
        val text = GbaSentenceSplitter.activeSentence(panel)?.text?.takeIf { it.isNotBlank() }
            ?: panel.sourceText
        copyTextToClipboard(text, toast = false)
    }

    private fun copyTextToClipboard(text: String, toast: Boolean = true) {
        if (text.isBlank()) return
        val cm = getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("Huabi Lens", text))
        if (toast) Toast.makeText(this, R.string.gba_copied, Toast.LENGTH_SHORT).show()
    }

    // ── Frame capture / screenshots ─────────────────────────────────────

    private suspend fun captureGameFrame(): Bitmap? {
        val view = retroView ?: return null
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return null
        // The ARGB_8888 buffer is up to ~8 MB at 1080p: allocate it off the
        // main thread so a lookup or a companion tick never janks a frame.
        val frame = withContext(Dispatchers.Default) {
            runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
        } ?: return null
        val handler = Handler(Looper.getMainLooper())
        // Copy the GL surface itself, never the composited window: the
        // Compose chrome, glass sheen and reading overlays sit above the
        // game and would otherwise be baked into the OCR frame and into
        // saved screenshots. PixelCopy's view overload is called on main.
        return withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { cont ->
                val recycleFrame = { runCatching { if (!frame.isRecycled) frame.recycle() } }
                val onCopy = { status: Int ->
                    if (status == PixelCopy.SUCCESS) {
                        if (cont.isActive) cont.resume(frame) else recycleFrame()
                    } else {
                        recycleFrame()
                        if (cont.isActive) cont.resume(null)
                    }
                }
                // If the activity leaves while PixelCopy is pending, release
                // the frame buffer as soon as the copy is cancelled.
                cont.invokeOnCancellation { recycleFrame() }
                try {
                    PixelCopy.request(
                        view as SurfaceView,
                        Rect(0, 0, w, h),
                        frame,
                        { result -> onCopy(result) },
                        handler,
                    )
                } catch (e: Exception) {
                    recycleFrame()
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    private fun saveScreenshot() {
        if (screenshotJob?.isActive == true) return
        screenshotJob = lifecycleScope.launch {
            val bmp = captureGameFrame()
            if (bmp == null) {
                Toast.makeText(this@GbaEmulatorActivity, R.string.emulator_screenshot_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val title = if (::rom.isInitialized) rom.title else ""
            val outcome = try {
                MediaSaveSupport.saveBitmapImage(
                    context = this@GbaEmulatorActivity,
                    bitmap = bmp,
                    displayPrefix = GbaMedia.screenshotDisplayPrefix(title),
                )
            } finally {
                // The frame buffer is owned by this save call; recycle it even
                // when the activity leaves mid-save.
                runCatching { if (!bmp.isRecycled) bmp.recycle() }
            }
            if (isFinishing || isDestroyed) return@launch
            Toast.makeText(
                this@GbaEmulatorActivity,
                if (outcome == MediaSaveOutcome.SAVED) {
                    R.string.emulator_screenshot_saved
                } else {
                    R.string.emulator_screenshot_failed
                },
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    /**
     * Saves device-voice audio for the active captured sentence (or the newest
     * dialogue-log line while the log is open). Uses the captured line's
     * language first, then the game's resolved language, so Thai and other
     * non-Japanese games keep their own voice.
     */
    private fun saveCapturedAudio() {
        if (audioSaveJob?.isActive == true) return
        val target = GbaMedia.audioTarget(ui.panel, ui.dialogLog)
        if (target == null) {
            Toast.makeText(this@GbaEmulatorActivity, R.string.media_save_audio_no_text, Toast.LENGTH_SHORT).show()
            return
        }
        val lang = GbaMedia.languageFor(target, resolvedLanguage)
        val title = if (::rom.isInitialized) rom.title else ""
        audioSaveJob = lifecycleScope.launch {
            val outcome = MediaSaveSupport.saveSpeechAudio(
                context = this@GbaEmulatorActivity,
                text = target.text,
                lang = lang,
                fileNamePrefix = "huabi-game-line",
                displayPrefix = GbaMedia.audioDisplayPrefix(title),
            )
            if (isFinishing || isDestroyed) return@launch
            Toast.makeText(
                this@GbaEmulatorActivity,
                getString(MediaSaveSupport.audioOutcomeMessage(outcome)),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    // ── Language detection ──────────────────────────────────────────────

    private fun scheduleAutoDetect() {
        if (!autoLanguage || detectedLanguage != null || rom.languageOverride != null) return
        autoDetectJob?.cancel()
        autoDetectJob = lifecycleScope.launch {
            delay(1700)
            if (!surfaceReady || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
            if (lookupPaused || sheetOpen || ui.panel.visible || ui.logVisible || ui.errorMessage != null) return@launch
            val frame = captureGameFrame() ?: return@launch
            val result = withContext(Dispatchers.Default) {
                GbaTextAnalyzer.recognizeScreen(
                    ctx = this@GbaEmulatorActivity,
                    bitmap = frame,
                    forcedLanguage = null,
                    cachedDetected = detectedLanguage,
                    headerHint = headerHint,
                    appLanguage = defaultAppLanguage(),
                )
            }
            frame.recycle()
            if (result == null || !autoLanguage || rom.languageOverride != null) return@launch
            detectedLanguage = result.language
            resolvedLanguage = result.language
            selectedLanguage = result.language
            GbaLibraryStore.markDetectedLanguage(this@GbaEmulatorActivity, rom.id, result.language.code)
            if (!lookupPaused && !sheetOpen && !ui.logVisible) {
                ui = ui.copy(
                    panel = ui.panel.copy(
                        languageLabel = GbaTextAnalyzer.languageLabel(result.language),
                        autoLanguage = true,
                    ),
                )
            }
        }
    }

    private fun applyLanguageChoice(code: String?) {
        languageOpen = false
        if (code == null) {
            GbaLibraryStore.setLanguageOverride(this, rom.id, null)
            autoLanguage = true
            selectedLanguage = detectedLanguage ?: headerHint ?: defaultAppLanguage()
            resolvedLanguage = selectedLanguage
            if (detectedLanguage == null) scheduleAutoDetect()
        } else {
            val id = SourceLangId.fromCode(code)?.takeIf { it in SUPPORTED_OCR_LANGS } ?: return
            GbaLibraryStore.setLanguageOverride(this, rom.id, id.code)
            autoLanguage = false
            selectedLanguage = id
            resolvedLanguage = id
            autoDetectJob?.cancel()
        }
        val label = GbaTextAnalyzer.languageLabel(selectedLanguage)
        ui = ui.copy(panel = ui.panel.copy(languageLabel = label, autoLanguage = autoLanguage))
        val wasLookupOpen = ui.panel.visible
        sheetOpen = false
        syncLogicalPause()
        if (wasLookupOpen) {
            // The frozen screen is re-read immediately in the new language.
            startLookup()
        }
    }

    // ── Input ───────────────────────────────────────────────────────────

    private fun inputBlocked(): Boolean =
        ui.panel.visible || ui.logVisible || sheetOpen || !ui.ready || ui.errorMessage != null

    private fun onPad(button: GbaPadButton, down: Boolean) {
        val view = retroView ?: return
        val keyCode = keyCodeFor(button) ?: return
        if (down) {
            if (inputBlocked()) return
            heldPadButtons.add(button)
            sendKey(view, KeyEvent.ACTION_DOWN, keyCode)
        } else {
            // Release only buttons whose press actually reached the core;
            // a cancel after an overlay opened must not inject a stray UP.
            if (!heldPadButtons.remove(button)) return
            sendKey(view, KeyEvent.ACTION_UP, keyCode)
        }
    }

    /** Releases on-screen and physical buttons still down before a pause. */
    private fun releaseHeldButtons() {
        if (heldPadButtons.isEmpty() && heldGamepadKeys.isEmpty()) return
        val view = retroView
        val padKeys = heldPadButtons.mapNotNull { keyCodeFor(it) }
        heldPadButtons.clear()
        val gamepadKeys = heldGamepadKeys.toList()
        heldGamepadKeys.clear()
        if (view == null) return
        padKeys.forEach { sendKey(view, KeyEvent.ACTION_UP, it) }
        gamepadKeys.forEach { sendKey(view, KeyEvent.ACTION_UP, it) }
    }

    private fun sendKey(view: GLRetroView, action: Int, keyCode: Int) {
        runCatching { view.sendKeyEvent(action, keyCode) }
            .onFailure { Log.w(TAG, "Key event failed", it) }
    }

    private fun keyCodeFor(button: GbaPadButton): Int? = RetroRuntime.keyCodeFor(button)

    /**
     * Analog stick from the on-screen deck. GLRetroView.sendMotionEvent takes
     * (source, x, y, port) and forwards to LibretroDroid.onMotionEvent with
     * x/y in -1..1, the same convention its own onGenericMotionEvent uses for
     * AXIS_X/AXIS_Y (left stick) and AXIS_Z/AXIS_RZ (right stick).
     */
    private fun handleAnalog(stick: GbaAnalogStick, x: Float, y: Float) {
        if (inputBlocked()) return
        val view = retroView ?: return
        val vector = RetroRuntime.analogVector(x, y)
        val source = when (stick) {
            GbaAnalogStick.LEFT -> GLRetroView.MOTION_SOURCE_ANALOG_LEFT
            GbaAnalogStick.RIGHT -> GLRetroView.MOTION_SOURCE_ANALOG_RIGHT
        }
        runCatching { view.sendMotionEvent(source, vector.x, vector.y, 0) }
            .onFailure { Log.w(TAG, "Analog event failed", it) }
    }

    /**
     * Touch-screen pointer for NDS/3DS-style cores. Coordinates arrive
     * normalized over the whole emulated frame; GLRetroView.onTouchEvent
     * expects view pixels and converts them to libretro's -1..1 touch space
     * (its ACTION_UP path always sends the library's outside release point).
     */
    private fun handlePointer(nx: Float, ny: Float, pressed: Boolean) {
        val view = retroView ?: return
        if (!pressed) {
            releasePointer(view)
            return
        }
        if (inputBlocked()) return
        val point = RetroRuntime.pointerToView(nx, ny, view.width, view.height) ?: return
        val action = if (pointerActive) MotionEvent.ACTION_MOVE else MotionEvent.ACTION_DOWN
        if (!pointerActive) {
            pointerActive = true
            pointerDownTime = SystemClock.uptimeMillis()
        }
        pointerLastX = point.x
        pointerLastY = point.y
        dispatchPointer(view, action, point.x, point.y)
    }

    private fun releasePointer(view: GLRetroView? = retroView) {
        if (!pointerActive) return
        pointerActive = false
        val target = view ?: return
        dispatchPointer(target, MotionEvent.ACTION_UP, pointerLastX, pointerLastY)
    }

    /** Clears held hat/stick axes in the core before emulation pauses. */
    private fun centerMotionAxes() {
        if (!surfaceReady || ui.errorMessage != null) return
        val view = retroView ?: return
        runCatching {
            view.sendMotionEvent(GLRetroView.MOTION_SOURCE_DPAD, 0f, 0f)
            view.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_LEFT, 0f, 0f, 0)
            view.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_RIGHT, 0f, 0f, 0)
        }.onFailure { Log.w(TAG, "Center motion failed", it) }
    }

    private fun dispatchPointer(view: GLRetroView, action: Int, x: Float, y: Float) {
        runCatching {
            val now = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(pointerDownTime, now, action, x, y, 0)
            try {
                view.onTouchEvent(event)
            } finally {
                event.recycle()
            }
        }.onFailure { Log.w(TAG, "Pointer event failed", it) }
    }

    /**
     * Runs a remappable controller shortcut (see [GbaControllerKeymap]).
     * Defaults keep the original reading-loop bindings so a gamepad alone can
     * read the screen and hear the captured line:
     *  - L3 scans the screen (start or refresh the lookup);
     *  - R3 reads the captured line aloud, or scans when no line exists yet.
     * The settings dialog can rebind L3/R3/L2/R2/Guide to log, menu, saves,
     * fast-forward or fold/resume, or turn a binding Off so the button reaches
     * the game again.
     */
    private fun performControllerAction(action: GbaControllerAction) {
        if (!ui.ready || ui.errorMessage != null) return
        when (action) {
            GbaControllerAction.NONE -> Unit
            GbaControllerAction.SCAN_SCREEN -> {
                if (sheetOpen || ui.logVisible || ui.panel.loading) return
                onGameTapped()
            }
            GbaControllerAction.READ_LINE -> {
                if (sheetOpen || ui.logVisible) return
                val panel = ui.panel
                if (panel.visible && !panel.loading && panel.sourceText.isNotBlank()) {
                    speakCapturedLine()
                } else if (!panel.loading) {
                    onGameTapped()
                }
            }
            GbaControllerAction.OPEN_LOG -> {
                if (sheetOpen) return
                if (!ui.logVisible) openLog()
            }
            GbaControllerAction.OPEN_MENU -> {
                if (!sheetOpen) openSheet { menuOpen = true }
            }
            GbaControllerAction.OPEN_SAVES -> {
                if (!sheetOpen) openSavesSheet()
            }
            GbaControllerAction.TOGGLE_FAST_FORWARD -> {
                if (!sheetOpen && !ui.logVisible) toggleFastForward()
            }
            GbaControllerAction.FOLD_OR_RESUME -> {
                when {
                    sheetOpen -> Unit
                    ui.logVisible -> closeLogAndResume()
                    ui.panel.visible -> {
                        if (ui.panel.expanded && ui.panel.error == null && !ui.panel.loading) {
                            collapseLookup()
                        } else {
                            closeLookupAndResume()
                        }
                    }
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val shortcut = GbaControllerKeymap.actionForKeyCode(
            event.keyCode,
            settings.controllerBindings,
        )
        if (shortcut != null && shortcut != GbaControllerAction.NONE) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                performControllerAction(shortcut)
            }
            return true
        }
        if (event.keyCode in GAMEPAD_KEYS) {
            // Never let gamepad buttons advance dialogue behind a lookup or
            // operate hidden Compose controls. A button whose DOWN reached the
            // core still gets its UP so it can never stay stuck.
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (!inputBlocked()) {
                        heldGamepadKeys.add(event.keyCode)
                        retroView?.let { sendKey(it, event.action, event.keyCode) }
                    }
                }
                KeyEvent.ACTION_UP -> {
                    if (heldGamepadKeys.remove(event.keyCode)) {
                        retroView?.let { sendKey(it, KeyEvent.ACTION_UP, event.keyCode) }
                    }
                }
                else -> {
                    if (!inputBlocked()) retroView?.let { sendKey(it, event.action, event.keyCode) }
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val joystick = event.source and android.view.InputDevice.SOURCE_JOYSTICK ==
            android.view.InputDevice.SOURCE_JOYSTICK
        if (!joystick) return super.onGenericMotionEvent(event)
        // Consume joystick motion while the reading panel, log or a sheet is
        // up so analog sticks never drive the core behind the overlay.
        if (inputBlocked()) return true
        val view = retroView ?: return super.onGenericMotionEvent(event)
        if (event.action == MotionEvent.ACTION_MOVE) {
            val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val left = RetroRuntime.analogVector(
                event.getAxisValue(MotionEvent.AXIS_X),
                event.getAxisValue(MotionEvent.AXIS_Y),
            )
            val right = RetroRuntime.analogVector(
                event.getAxisValue(MotionEvent.AXIS_Z),
                event.getAxisValue(MotionEvent.AXIS_RZ),
            )
            runCatching {
                // Always send all axes, including zeros, so a released hat or
                // stick clears its previous direction in the core.
                view.sendMotionEvent(GLRetroView.MOTION_SOURCE_DPAD, hatX, hatY)
                view.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_LEFT, left.x, left.y, 0)
                view.sendMotionEvent(GLRetroView.MOTION_SOURCE_ANALOG_RIGHT, right.x, right.y, 0)
            }.onFailure { Log.w(TAG, "Joystick motion failed", it) }
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    // ── Menu / settings / actions ───────────────────────────────────────

    private fun toggleSound() {
        settings = settings.copy(sound = !settings.sound)
        GbaLibraryStore.saveSettings(this, settings)
        ui = ui.copy(soundOn = settings.sound)
        if (surfaceReady) retroView?.audioEnabled = settings.sound
    }

    private fun toggleFastForward() {
        val next = !ui.fastForward
        ui = ui.copy(fastForward = next)
        applyFrameSpeed()
    }

    private fun updateSettings(transform: (GbaSettings) -> GbaSettings) {
        settings = transform(settings)
        GbaLibraryStore.saveSettings(this, settings)
        val view = retroView
        if (view != null && surfaceReady) {
            view.shader = shaderFor(settings.videoFilter)
            view.audioEnabled = settings.sound
        }
        ui = ui.copy(soundOn = settings.sound, hapticsEnabled = settings.haptics)
    }

    private fun restartGame() {
        closeAllSheets()
        GbaLibraryStore.deleteState(this, rom.id, GbaLibraryStore.SLOT_AUTO)
        pendingAutoState = null
        lifecycleScope.launch {
            val view = retroView ?: return@launch
            withContext(Dispatchers.IO) { runCatching { view.reset() } }
            closeLookupAndResume()
            Toast.makeText(this@GbaEmulatorActivity, R.string.emulator_restart_confirm, Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleBack() {
        // First-run coach marks: Back skips the tour instead of leaving the
        // game (and re-showing the tour next launch).
        if (gbaTourStep >= 0) {
            prefs.gbaTourDone = true
            gbaTourStep = -1
            return
        }
        // Confirmation dialogs sit above whatever opened them: Back cancels
        // the dialog first instead of closing the sheet beneath it or
        // finishing the game.
        if (sentenceEditor != null) {
            sentenceEditor = null
        } else if (confirmClearLog) {
            confirmClearLog = false
        } else if (confirmRestart) {
            confirmRestart = false
        } else if (confirmSlotDelete != null) {
            confirmSlotDelete = null
        } else if (confirmCheatDelete != null) {
            confirmCheatDelete = null
        } else if (anySheetOpen()) {
            closeAllSheets()
        } else if (ui.logVisible) {
            closeLogAndResume()
        } else if (ui.panel.visible) {
            // Expanded reader: first Back folds it to the peek card while the
            // game stays paused; the next Back (or Resume) returns to play.
            if (ui.panel.expanded && ui.panel.error == null && !ui.panel.loading) {
                collapseLookup()
            } else {
                closeLookupAndResume()
            }
        } else {
            finish()
        }
    }

    // ── Save states ─────────────────────────────────────────────────────

    private fun openSavesSheet() {
        openSheet { savesOpen = true }
        refreshSlots()
    }

    private fun refreshSlots() {
        lifecycleScope.launch {
            val ctx = applicationContext
            val slots = withContext(Dispatchers.IO) {
                val list = GbaLibraryStore.stateSlots(ctx, rom.id)
                val thumbs = HashMap<String, Bitmap?>()
                for (slot in list) {
                    if (slot.hasScreenshot) {
                        val f = GbaLibraryStore.stateScreenshotFile(ctx, rom.id, slot.key)
                        thumbs[slot.key] = runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
                    }
                }
                list to thumbs
            }
            slotThumbs.values.forEach { it?.recycle() }
            saveSlots = slots.first
            slotThumbs = slots.second
        }
    }

    private fun slotTitle(key: String): String =
        if (key == GbaLibraryStore.SLOT_AUTO) getString(R.string.emulator_slot_auto)
        else getString(R.string.emulator_slot_n, key.toIntOrNull() ?: 0)

    private fun saveSlot(slot: String) {
        if (slotBusy != null) return
        slotBusy = slot
        lifecycleScope.launch {
            val view = retroView
            val result = if (view == null) null else withContext(Dispatchers.IO) {
                runCatching {
                    val state = view.serializeState()
                    if (state.isEmpty()) return@runCatching null
                    val sram = runCatching { view.serializeSRAM() }.getOrNull()
                    if (sram != null && sram.isNotEmpty()) GbaLibraryStore.writeSram(this@GbaEmulatorActivity, rom.id, sram)
                    GbaLibraryStore.writeState(this@GbaEmulatorActivity, rom.id, slot, state)
                    true
                }.getOrNull()
            }
            val shot = if (result == true) captureGameFrame() else null
            if (result == true && shot != null) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        GbaLibraryStore.stateScreenshotFile(this@GbaEmulatorActivity, rom.id, slot)
                            .outputStream().use { out -> shot.compress(Bitmap.CompressFormat.PNG, 100, out) }
                    }
                    shot.recycle()
                }
            }
            slotBusy = null
            if (result == true) {
                Toast.makeText(this@GbaEmulatorActivity, getString(R.string.emulator_slot_saved_toast, slotTitle(slot)), Toast.LENGTH_SHORT).show()
                refreshSlots()
            } else {
                Toast.makeText(this@GbaEmulatorActivity, R.string.emulator_slot_save_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadSlot(slot: String) {
        if (slotBusy != null) return
        slotBusy = slot
        lifecycleScope.launch {
            val view = retroView
            val bytes = withContext(Dispatchers.IO) { GbaLibraryStore.readState(this@GbaEmulatorActivity, rom.id, slot) }
            val ok = if (view != null && bytes != null && bytes.isNotEmpty()) {
                withContext(Dispatchers.IO) { runCatching { view.unserializeState(bytes) }.getOrDefault(false) }
            } else false
            if (ok) {
                // Reapply cheats, then refresh SRAM immediately so the game's
                // saved state matches the restored moment.
                applyCheatsToCore()
                withContext(Dispatchers.IO) {
                    runCatching {
                        val sram = view?.serializeSRAM()
                        if (sram != null && sram.isNotEmpty()) GbaLibraryStore.writeSram(this@GbaEmulatorActivity, rom.id, sram)
                    }
                }
            }
            slotBusy = null
            if (ok) {
                Toast.makeText(this@GbaEmulatorActivity, getString(R.string.emulator_slot_loaded_toast, slotTitle(slot)), Toast.LENGTH_SHORT).show()
                closeAllSheets()
                closeLookupAndResume()
            } else {
                Toast.makeText(this@GbaEmulatorActivity, R.string.emulator_slot_load_failed, Toast.LENGTH_LONG).show()
                refreshSlots()
            }
        }
    }

    private fun deleteSaveSlot(slot: String) {
        val ctx = applicationContext
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                GbaLibraryStore.deleteState(ctx, rom.id, slot)
                runCatching { GbaLibraryStore.stateScreenshotFile(ctx, rom.id, slot).delete() }
            }
            refreshSlots()
        }
    }

    // ── Cheats ──────────────────────────────────────────────────────────

    private fun openCheatsSheet() {
        openSheet { cheatsOpen = true }
        cheats = GbaLibraryStore.cheats(this, rom.id)
    }

    private fun applyCheatsToCore() {
        if (!surfaceReady || ui.errorMessage != null) return
        if (!GbaCheatCodes.supportsCheats(system)) return
        val view = retroView ?: return
        val entries = cheats.asSequence()
            .filter { it.enabled }
            .flatMap { GbaCheatCodes.entriesForCore(it.code, system).asSequence() }
            .toList()
        view.queueEvent {
            runCatching {
                LibretroDroid.resetCheat()
                entries.forEachIndexed { index, code ->
                    LibretroDroid.setCheat(index, true, code)
                }
            }
        }
    }

    private fun updateCheats(next: List<GbaCheat>) {
        cheats = next
        GbaLibraryStore.saveCheats(this, rom.id, next)
        applyCheatsToCore()
    }

    private fun toggleCheat(cheat: GbaCheat, enabled: Boolean) {
        updateCheats(cheats.map { if (it.id == cheat.id) it.copy(enabled = enabled) else it })
    }

    private fun deleteCheat(id: String) {
        updateCheats(cheats.filterNot { it.id == id })
        Toast.makeText(this, R.string.emulator_cheat_deleted_toast, Toast.LENGTH_SHORT).show()
    }

    private fun saveCheatEditor(editor: GbaCheatEditorState) {
        val code = editor.code.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (code.isEmpty()) {
            cheatEditor = editor.copy(error = getString(R.string.emulator_cheat_code_required))
            return
        }
        if (!GbaCheatCodes.isValid(code, system)) {
            cheatEditor = editor.copy(error = getString(R.string.emulator_cheat_code_invalid))
            return
        }
        val name = editor.name.trim().ifEmpty { code.lineSequence().first().take(24) }
        val existing = editor.id
        val next = if (existing != null) {
            cheats.map { if (it.id == existing) it.copy(name = name, code = code) else it }
        } else {
            cheats + GbaCheat(
                id = java.util.UUID.randomUUID().toString(),
                name = name,
                code = code,
                enabled = false,
            )
        }
        updateCheats(next)
        cheatEditor = null
        Toast.makeText(
            this,
            if (existing == null) R.string.emulator_cheat_saved_off_toast
            else R.string.emulator_cheat_saved_toast,
            Toast.LENGTH_SHORT,
        ).show()
    }

    // ── Compose dialogs ─────────────────────────────────────────────────

    @Composable
    private fun MenuDialog() {
        val retro = LocalRetroStyle.current
        RetroDialogWindow(
            title = stringResource(R.string.emulator_menu_title),
            onDismiss = { closeAllSheets() },
            titleBarColor = retro.titleTeal,
            iconRes = R.drawable.ic_settings,
            footer = {
                RetroSupportButton(
                    text = stringResource(R.string.library_close),
                    onClick = { closeAllSheets() },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        ) {
            Column(Modifier.fillMaxWidth()) {
                MenuRow(
                    iconRes = R.drawable.ic_save,
                    title = stringResource(R.string.emulator_menu_saves),
                    subtitle = stringResource(R.string.emulator_menu_saves_sub),
                    onClick = {
                        menuOpen = false
                        savesOpen = true
                        refreshSlots()
                    },
                )
                MenuRow(
                    iconRes = R.drawable.ic_history,
                    title = stringResource(R.string.emulator_polish_menu_recap),
                    subtitle = stringResource(R.string.emulator_polish_menu_recap_sub),
                    onClick = {
                        closeAllSheets()
                        openSessionRecap()
                    },
                )
                // Cheats are validated and applied for every console whose
                // bundled core implements retro_cheat_set; 3DS hides the entry.
                if (GbaCheatCodes.supportsCheats(system)) {
                    MenuRow(
                        iconRes = R.drawable.ic_edit,
                        title = stringResource(R.string.emulator_menu_cheats),
                        subtitle = cheatSummary(),
                        onClick = {
                            menuOpen = false
                            cheatsOpen = true
                            cheats = GbaLibraryStore.cheats(this@GbaEmulatorActivity, rom.id)
                        },
                    )
                }
                val languageName = ui.panel.languageLabel.ifBlank {
                    GbaTextAnalyzer.languageLabel(selectedLanguage)
                }
                val languageSummary = if (autoLanguage) {
                    stringResource(R.string.emulator_library_lang_auto, languageName)
                } else {
                    stringResource(R.string.emulator_library_lang_forced, languageName)
                }
                MenuRow(
                    iconRes = R.drawable.ic_translate,
                    title = stringResource(R.string.emulator_menu_language),
                    subtitle = languageSummary,
                    onClick = {
                        menuOpen = false
                        languageOpen = true
                    },
                )
                MenuRow(
                    iconRes = R.drawable.ic_settings,
                    title = stringResource(R.string.emulator_menu_settings),
                    subtitle = stringResource(R.string.emulator_menu_settings_sub),
                    onClick = {
                        menuOpen = false
                        settingsOpen = true
                    },
                )
                MenuRow(
                    iconRes = R.drawable.ic_camera,
                    title = stringResource(R.string.emulator_menu_screenshot),
                    subtitle = stringResource(R.string.emulator_menu_screenshot_sub),
                    onClick = {
                        closeAllSheets()
                        saveScreenshot()
                    },
                )
                MenuRow(
                    iconRes = R.drawable.ic_export_notes,
                    title = stringResource(R.string.media_emulator_menu_save_audio),
                    subtitle = stringResource(R.string.media_emulator_menu_save_audio_sub),
                    onClick = {
                        closeAllSheets()
                        saveCapturedAudio()
                    },
                )
                MenuRow(
                    iconRes = R.drawable.ic_sync,
                    title = stringResource(R.string.emulator_menu_restart),
                    subtitle = stringResource(R.string.emulator_menu_restart_sub),
                    onClick = {
                        menuOpen = false
                        confirmRestart = true
                    },
                )
                MenuRow(
                    iconRes = R.drawable.ic_exit_to_app,
                    title = stringResource(R.string.emulator_menu_exit),
                    subtitle = stringResource(R.string.emulator_menu_exit_sub),
                    onClick = { closeAllSheets(); finish() },
                    last = true,
                )
            }
        }
    }

    @Composable
    private fun MenuRow(
        iconRes: Int,
        title: String,
        subtitle: String,
        onClick: () -> Unit,
        last: Boolean = false,
    ) {
        RetroSupportRow(
            title = title,
            subtitle = subtitle,
            iconRes = iconRes,
            onClick = onClick,
        )
        if (!last) PixelRule(color = LocalRetroStyle.current.divider)
    }

    private fun cheatSummary(): String {
        val active = cheats.count { it.enabled }
        return if (cheats.isEmpty()) getString(R.string.emulator_menu_cheats_sub)
        else getString(R.string.emulator_cheat_count, active)
    }

    private fun cheatFormatHintRes(system: ConsoleSystem): Int = when (system) {
        ConsoleSystem.GBA -> R.string.emulator_cheats_format_gba
        ConsoleSystem.GB -> R.string.emulator_cheats_format_gb
        ConsoleSystem.NDS -> R.string.emulator_cheats_format_nds
        ConsoleSystem.NES -> R.string.emulator_cheats_format_nes
        ConsoleSystem.SNES -> R.string.emulator_cheats_format_snes
        ConsoleSystem.PS1 -> R.string.emulator_cheats_format_ps1
        ConsoleSystem.PSP -> R.string.emulator_cheats_format_psp
        ConsoleSystem.N3DS -> R.string.emulator_cheats_hint
    }

    @Composable
    private fun SettingsDialog() {
        val retro = LocalRetroStyle.current
        RetroDialogWindow(
            title = stringResource(R.string.emulator_settings_title),
            onDismiss = { closeAllSheets() },
            titleBarColor = retro.titleTeal,
            iconRes = R.drawable.ic_settings,
            footer = {
                RetroSupportButton(
                    text = stringResource(R.string.emulator_settings_done),
                    onClick = { closeAllSheets() },
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        ) {
            Column(Modifier.fillMaxWidth()) {
                RetroSupportLabel(stringResource(R.string.emulator_settings_video_filter))
                ScrollChipRow {
                    VideoFilter.entries.forEach { filter ->
                        RetroFilterChip(
                            label = stringResource(filter.labelRes),
                            selected = settings.videoFilter == filter.value,
                            onClick = { updateSettings { it.copy(videoFilter = filter.value) } },
                        )
                    }
                }
                RetroSupportLabel(stringResource(R.string.emulator_settings_control_theme))
                ScrollChipRow {
                    ControlTheme.entries.forEach { theme ->
                        RetroFilterChip(
                            label = stringResource(theme.labelRes),
                            selected = settings.controlTheme == theme.value,
                            onClick = { updateSettings { it.copy(controlTheme = theme.value) } },
                        )
                    }
                }
                PixelRule(color = retro.divider)
                RetroSupportSwitchRow(
                    title = stringResource(R.string.emulator_settings_sound),
                    subtitle = stringResource(R.string.emulator_settings_sound_subtitle),
                    checked = settings.sound,
                    onCheckedChange = { checked -> updateSettings { it.copy(sound = checked) } },
                )
                RetroSupportSwitchRow(
                    title = stringResource(R.string.emulator_settings_haptics),
                    subtitle = stringResource(R.string.emulator_settings_haptics_subtitle),
                    checked = settings.haptics,
                    onCheckedChange = { checked -> updateSettings { it.copy(haptics = checked) } },
                )
                PixelRule(color = retro.divider)
                RetroSupportLabel(stringResource(R.string.emulator_polish_controller_section))
                Text(
                    text = stringResource(R.string.emulator_polish_controller_hint),
                    color = retro.textMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp),
                )
                GbaControllerInput.entries.forEach { input ->
                    val current = GbaControllerKeymap.actionFor(input, settings.controllerBindings)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = gbaControllerInputLabel(input),
                            color = retro.text,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        RetroFilterChip(
                            label = gbaControllerActionLabel(current),
                            selected = current != GbaControllerAction.NONE,
                            onClick = {
                                val next = GbaControllerKeymap.nextAction(current)
                                updateSettings {
                                    it.copy(
                                        controllerBindings = GbaControllerKeymap.withBinding(
                                            it.controllerBindings,
                                            input,
                                            next,
                                        ),
                                    )
                                }
                            },
                        )
                    }
                }
                RetroSupportButton(
                    text = stringResource(R.string.emulator_polish_controller_reset),
                    onClick = { updateSettings { it.copy(controllerBindings = emptyMap()) } },
                    modifier = Modifier.fillMaxWidth(),
                    iconRes = R.drawable.ic_sync,
                )
            }
        }
    }

    @Composable
    private fun gbaControllerInputLabel(input: GbaControllerInput): String = stringResource(
        when (input) {
            GbaControllerInput.L3 -> R.string.emulator_polish_input_l3
            GbaControllerInput.R3 -> R.string.emulator_polish_input_r3
            GbaControllerInput.L2 -> R.string.emulator_polish_input_l2
            GbaControllerInput.R2 -> R.string.emulator_polish_input_r2
            GbaControllerInput.GUIDE -> R.string.emulator_polish_input_mode
        },
    )

    @Composable
    private fun gbaControllerActionLabel(action: GbaControllerAction): String = stringResource(
        when (action) {
            GbaControllerAction.NONE -> R.string.emulator_polish_action_none
            GbaControllerAction.SCAN_SCREEN -> R.string.emulator_polish_action_scan
            GbaControllerAction.READ_LINE -> R.string.emulator_polish_action_read
            GbaControllerAction.OPEN_LOG -> R.string.emulator_polish_action_log
            GbaControllerAction.OPEN_MENU -> R.string.emulator_polish_action_menu
            GbaControllerAction.OPEN_SAVES -> R.string.emulator_polish_action_saves
            GbaControllerAction.TOGGLE_FAST_FORWARD -> R.string.emulator_polish_action_fast_forward
            GbaControllerAction.FOLD_OR_RESUME -> R.string.emulator_polish_action_fold
        },
    )

    private data class VideoFilter(val value: GbaVideoFilter, val labelRes: Int) {
        companion object {
            val entries = listOf(
                VideoFilter(GbaVideoFilter.SHARP, R.string.emulator_filter_sharp),
                VideoFilter(GbaVideoFilter.LCD, R.string.emulator_filter_lcd),
                VideoFilter(GbaVideoFilter.CRT, R.string.emulator_filter_crt),
                VideoFilter(GbaVideoFilter.SMOOTH, R.string.emulator_filter_smooth),
            )
        }
    }

    private data class ControlTheme(val value: GbaControlTheme, val labelRes: Int) {
        companion object {
            val entries = listOf(
                ControlTheme(GbaControlTheme.ARCADE, R.string.emulator_theme_arcade),
                ControlTheme(GbaControlTheme.DMG, R.string.emulator_theme_dmg),
                ControlTheme(GbaControlTheme.FAMICOM, R.string.emulator_theme_famicom),
                ControlTheme(GbaControlTheme.NEON, R.string.emulator_theme_neon),
            )
        }
    }

    @Composable
    private fun ScrollChipRow(content: @Composable () -> Unit) {
        androidx.compose.foundation.layout.FlowRow(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) { content() }
    }

    @Composable
    private fun LanguageDialog() {
        val retro = LocalRetroStyle.current
        val options = listOf(
            Triple<String?, Int, Int>(
                null,
                R.string.emulator_dialog_language_auto,
                R.string.emulator_dialog_language_auto_desc,
            ),
            Triple(SourceLangId.JA.code, R.string.gba_language_ja, R.string.emulator_dialog_language_fixed_desc),
            Triple(SourceLangId.ZH.code, R.string.gba_language_zh_cn, R.string.emulator_dialog_language_fixed_desc),
            Triple(SourceLangId.ZH_HANT.code, R.string.gba_language_zh_tw, R.string.emulator_dialog_language_fixed_desc),
            Triple(SourceLangId.KO.code, R.string.gba_language_ko, R.string.emulator_dialog_language_fixed_desc),
            Triple(SourceLangId.TH.code, R.string.emulator_polish_language_th, R.string.emulator_dialog_language_fixed_desc),
            Triple(SourceLangId.EN.code, R.string.gba_language_en, R.string.emulator_dialog_language_fixed_desc),
        )
        RetroDialogWindow(
            title = stringResource(R.string.emulator_dialog_language_title),
            onDismiss = { closeAllSheets() },
            titleBarColor = retro.titleYellow,
            iconRes = R.drawable.ic_translate,
            footer = {
                RetroSupportButton(
                    text = stringResource(R.string.library_close),
                    onClick = { closeAllSheets() },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        ) {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.emulator_dialog_language_hint),
                    color = retro.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
                val currentCode = if (autoLanguage) null else selectedLanguage.code
                options.forEach { (code, titleRes, descRes) ->
                    val selected = currentCode == code
                    LanguageOptionRow(
                        title = stringResource(titleRes),
                        subtitle = if (code == null) {
                            stringResource(R.string.emulator_dialog_language_auto_desc)
                        } else {
                            stringResource(descRes)
                        },
                        selected = selected,
                        onClick = { applyLanguageChoice(code) },
                    )
                    PixelRule(color = retro.divider, modifier = Modifier.padding(horizontal = 12.dp))
                }
                if (!autoLanguage) {
                    RetroSupportButton(
                        text = stringResource(R.string.emulator_dialog_language_use_auto_again),
                        onClick = { applyLanguageChoice(null) },
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        iconRes = R.drawable.ic_sync,
                    )
                }
            }
        }
    }

    @Composable
    private fun LanguageOptionRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
        val retro = LocalRetroStyle.current
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) retro.accent else retro.panelInset)
                    .border(2.dp, retro.ink, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(retro.titleInk))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = retro.text, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                if (subtitle.isNotBlank() && !selected) {
                    Text(subtitle, color = retro.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
                }
            }
        }
    }

    @Composable
    private fun SavesDialog() {
        val retro = LocalRetroStyle.current
        RetroDialogWindow(
            title = stringResource(R.string.emulator_dialog_saves_title),
            onDismiss = { closeAllSheets() },
            titleBarColor = retro.titleYellow,
            iconRes = R.drawable.ic_save,
            footer = {
                RetroSupportButton(
                    text = stringResource(R.string.library_close),
                    onClick = { closeAllSheets() },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        ) {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.emulator_dialog_saves_hint),
                    color = retro.textMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
                saveSlots.forEachIndexed { index, slot ->
                    if (index > 0) PixelRule(color = retro.divider, modifier = Modifier.padding(horizontal = 12.dp))
                    SaveSlotRow(slot)
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    @Composable
    private fun SaveSlotRow(slot: GbaSaveSlotInfo) {
        val retro = LocalRetroStyle.current
        val isAuto = slot.key == GbaLibraryStore.SLOT_AUTO
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    slotTitle(slot.key),
                    color = retro.text,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (slot.hasState) {
                    Text(
                        relativeTime(slot.savedAtMs),
                        color = retro.textMuted,
                        fontSize = 12.sp,
                    )
                }
            }
            val thumb = slotThumbs[slot.key]
            if (slot.hasState && thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(3f / 2f)
                        .clip(RoundedCornerShape(9.dp))
                        .border(2.dp, retro.ink, RoundedCornerShape(9.dp)),
                )
            } else if (!slot.hasState) {
                Text(
                    stringResource(R.string.emulator_slot_empty),
                    color = retro.textHint,
                    fontSize = 12.5.sp,
                )
            }
            if (slot.hasState) {
                androidx.compose.foundation.layout.FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RetroSupportButton(
                        text = stringResource(R.string.emulator_slot_load),
                        onClick = { loadSlot(slot.key) },
                        enabled = slotBusy == null,
                        primary = true,
                    )
                    if (!isAuto) {
                        RetroSupportButton(
                            text = stringResource(R.string.emulator_slot_overwrite),
                            onClick = { saveSlot(slot.key) },
                            enabled = slotBusy == null,
                            iconRes = R.drawable.ic_save,
                        )
                    }
                    RetroSupportButton(
                        text = stringResource(R.string.emulator_slot_delete),
                        onClick = { confirmSlotDelete = slot.key },
                        enabled = slotBusy == null,
                        iconRes = R.drawable.ic_delete,
                    )
                }
            } else {
                RetroSupportButton(
                    text = stringResource(R.string.emulator_slot_save),
                    onClick = { saveSlot(slot.key) },
                    enabled = slotBusy == null,
                    primary = true,
                    iconRes = R.drawable.ic_save,
                )
            }
        }
    }

    private fun relativeTime(ms: Long): String {
        if (ms <= 0L) return ""
        val diff = System.currentTimeMillis() - ms
        return when {
            diff < 60_000L -> getString(R.string.emulator_slot_saved_just_now)
            diff < 3_600_000L -> getString(R.string.emulator_library_played_minutes_ago, (diff / 60_000L).toInt())
            diff < 86_400_000L -> getString(R.string.emulator_library_played_hours_ago, (diff / 3_600_000L).toInt())
            else -> getString(R.string.emulator_library_played_days_ago, (diff / 86_400_000L).toInt())
        }
    }

    @Composable
    private fun CheatsDialog() {
        val retro = LocalRetroStyle.current
        RetroDialogWindow(
            title = stringResource(R.string.emulator_dialog_cheats_title),
            onDismiss = { closeAllSheets() },
            titleBarColor = retro.titleOrange,
            iconRes = R.drawable.ic_edit,
            footer = {
                RetroSupportButton(
                    text = stringResource(R.string.emulator_cheat_add),
                    onClick = { cheatEditor = GbaCheatEditorState() },
                    primary = true,
                    iconRes = R.drawable.ic_add,
                    modifier = Modifier.weight(1f),
                )
                RetroSupportButton(
                    text = stringResource(R.string.library_close),
                    onClick = { closeAllSheets() },
                    modifier = Modifier.weight(1f),
                )
            },
        ) {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(cheatFormatHintRes(system)) + "\n\n" +
                        stringResource(R.string.emulator_cheats_hint),
                    color = retro.textMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
                if (cheats.isEmpty()) {
                    Text(
                        text = stringResource(R.string.emulator_cheats_empty),
                        color = retro.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                    )
                } else {
                    cheats.forEach { cheat ->
                        Column(Modifier.fillMaxWidth()) {
                            RetroSupportSwitchRow(
                                title = cheat.name,
                                subtitle = cheat.code,
                                checked = cheat.enabled,
                                onCheckedChange = { checked -> toggleCheat(cheat, checked) },
                            )
                            Row(
                                Modifier.fillMaxWidth().padding(start = 60.dp, end = 12.dp, bottom = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                RetroSupportButton(
                                    text = stringResource(R.string.emulator_cheat_edit),
                                    onClick = {
                                        cheatEditor = GbaCheatEditorState(
                                            id = cheat.id,
                                            name = cheat.name,
                                            code = cheat.code,
                                        )
                                    },
                                    iconRes = R.drawable.ic_edit,
                                )
                                RetroSupportButton(
                                    text = stringResource(R.string.emulator_cheat_delete),
                                    onClick = { confirmCheatDelete = cheat.id },
                                    iconRes = R.drawable.ic_delete,
                                )
                            }
                        }
                        PixelRule(color = retro.divider, modifier = Modifier.padding(horizontal = 12.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    @Composable
    private fun CheatEditorDialog(editor: GbaCheatEditorState) {
        val retro = LocalRetroStyle.current
        RetroDialogWindow(
            title = stringResource(
                if (editor.id == null) R.string.emulator_cheat_add else R.string.emulator_cheat_edit,
            ),
            onDismiss = { cheatEditor = null },
            titleBarColor = retro.titleOrange,
            iconRes = R.drawable.ic_edit,
            footer = {
                RetroSupportButton(
                    text = stringResource(R.string.btn_cancel),
                    onClick = { cheatEditor = null },
                    modifier = Modifier.weight(1f),
                )
                RetroSupportButton(
                    text = stringResource(R.string.emulator_cheat_save),
                    onClick = { saveCheatEditor(editor) },
                    primary = true,
                    modifier = Modifier.weight(1f),
                )
            },
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (editor.error != null) {
                    Text(editor.error, color = retro.danger, fontSize = 13.sp, lineHeight = 18.sp)
                }
                RetroSupportLabel(stringResource(R.string.emulator_cheat_name))
                RetroInputField(
                    value = editor.name,
                    onValueChange = { cheatEditor = editor.copy(name = it, error = null) },
                    placeholder = stringResource(R.string.emulator_cheat_name_hint),
                    modifier = Modifier.fillMaxWidth(),
                )
                RetroSupportLabel(stringResource(R.string.emulator_cheat_code))
                RetroInputField(
                    value = editor.code,
                    onValueChange = { cheatEditor = editor.copy(code = it, error = null) },
                    placeholder = stringResource(R.string.emulator_cheat_code_hint),
                    singleLine = false,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(cheatFormatHintRes(system)) + "\n\n" +
                        stringResource(R.string.emulator_cheats_hint),
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }
    }
}
