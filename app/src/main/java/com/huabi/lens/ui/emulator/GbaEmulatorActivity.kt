package com.huabi.lens.ui.emulator

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.huabi.lens.BuildConfig
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.companion.CompanionLive
import com.huabi.lens.applyEdgeToEdge
import com.huabi.lens.applyTheme
import com.huabi.lens.emulator.GbaCheat
import com.huabi.lens.emulator.GbaCheatCodes
import com.huabi.lens.emulator.GbaControlTheme
import com.huabi.lens.emulator.GbaLibraryStore
import com.huabi.lens.emulator.GbaRom
import com.huabi.lens.emulator.GbaRomInspector
import com.huabi.lens.emulator.GbaSaveSlotInfo
import com.huabi.lens.emulator.GbaSettings
import com.huabi.lens.emulator.GbaVideoFilter
import com.huabi.lens.language.LanguagePackStore
import com.huabi.lens.language.ScriptFamily
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageProfiles
import com.huabi.lens.reader.study.ReaderLookupLog
import com.huabi.lens.ui.DictionaryLookupActivity
import com.huabi.lens.ui.WordDetailBottomSheet
import com.huabi.lens.ui.HuabiHomeTheme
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
import java.util.zip.ZipFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Portrait built-in GBA player: LibretroDroid + mGBA rendering in the upper
 * handheld stage, a friendly study panel for OCR/translation/words/grammar
 * that automatically pauses the game before scanning, and a tactile retro
 * control deck. Saves, auto-resume, save states with screenshots, cheats,
 * themes and language auto-detection are all managed here without any network
 * or account. Only user-imported .gba files are played.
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
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
        )
        private val SUPPORTED_OCR_LANGS = setOf(
            SourceLangId.JA, SourceLangId.ZH, SourceLangId.ZH_HANT, SourceLangId.KO,
            SourceLangId.EN,
        )
        private const val FAST_FORWARD_SPEED = 3

        fun intent(context: Context, romId: String): Intent =
            Intent(context, GbaEmulatorActivity::class.java).putExtra(EXTRA_ROM_ID, romId)
    }

    private lateinit var prefs: Prefs
    private lateinit var rom: GbaRom
    private var retroView: GLRetroView? = null
    private var data: GLRetroViewData? = null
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
    private var lookupGeneration = 0
    private val companionFrameToken = Any()
    private var lastCompanionJpeg: ByteArray? = null
    private var companionFrameRegistered = false
    private var currentLogEntryId: Int? = null
    /** On-screen chunks of the last scan, reused by translation retries so a
     *  retry never re-runs OCR. */
    private var lastLookupItems: List<String> = emptyList()
    private var nextLogEntryId = 1
    private val translationCache = HashMap<Pair<String, SourceLangId>, GbaTextAnalyzer.Translation>()
    private val wordCache = HashMap<Triple<SourceLangId, String, String>, GbaTextAnalyzer.WordInfo>()

    private var ui by mutableStateOf(GbaEmulatorUiState())
    private var fatalTitle by mutableStateOf<String?>(null)
    private var fatalMessage by mutableStateOf<String?>(null)

    // Dialogs (all Compose retro windows, hosted from this activity).
    private var menuOpen by mutableStateOf(false)
    private var languageOpen by mutableStateOf(false)
    private var settingsOpen by mutableStateOf(false)
    private var savesOpen by mutableStateOf(false)
    private var cheatsOpen by mutableStateOf(false)
    private var cheatEditor by mutableStateOf<GbaCheatEditorState?>(null)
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
        settings = GbaLibraryStore.settings(this)
        val info = GbaRomInspector.inspect(romFile)
        headerHint = info?.suggestedLanguage?.let { SourceLangId.fromCode(it) }
            ?.takeIf { it in SUPPORTED_OCR_LANGS }
        detectedLanguage = rom.detectedLanguage?.let { SourceLangId.fromCode(it) }
            ?.takeIf { it in SUPPORTED_OCR_LANGS }
        val override = rom.languageOverride?.let { SourceLangId.fromCode(it) }
            ?.takeIf { it in SUPPORTED_OCR_LANGS }
        autoLanguage = override == null
        selectedLanguage = override ?: detectedLanguage ?: headerHint ?: defaultAppLanguage()
        resolvedLanguage = selectedLanguage
        val core = resolveCoreFile()
        if (core == null) {
            showFatal(getString(R.string.emulator_core_missing_title), getString(R.string.emulator_core_missing_message))
            return
        }
        pendingAutoState = GbaLibraryStore.readState(this, rom.id, GbaLibraryStore.SLOT_AUTO)
            ?.takeIf { it.isNotEmpty() }
        cheats = GbaLibraryStore.cheats(this, rom.id)
        val viewData = buildViewData(romFile, core)
        data = viewData
        val view = GLRetroView(this, viewData).apply {
            keepScreenOn = true
        }
        retroView = view
        lifecycle.addObserver(view)
        registerCompanionGameFrame()
        ui = GbaEmulatorUiState(
            title = rom.title,
            soundOn = settings.sound,
            hapticsEnabled = settings.haptics,
            fastForward = false,
            ready = false,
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

    private fun buildViewData(romFile: File, core: File): GLRetroViewData {
        val systemDir = File(filesDir, "emulator/system").apply { mkdirs() }
        val savesDir = File(filesDir, "emulator/core_saves").apply { mkdirs() }
        return GLRetroViewData(this).apply {
            coreFilePath = core.absolutePath
            gameFilePath = romFile.absolutePath
            systemDirectory = systemDir.absolutePath
            savesDirectory = savesDir.absolutePath
            saveRAMState = GbaLibraryStore.readSram(this@GbaEmulatorActivity, rom.id)
            variables = arrayOf()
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

    /**
     * Resolve the mGBA libretro core packaged for this ABI. Debug/release
     * manifests may keep native libs inside the APK (not extracted), so look
     * in nativeLibraryDir first and otherwise extract the right lib/<abi>/
     * entry to filesDir/cores/ once.
     */
    private fun resolveCoreFile(): File? {
        val abi = Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "armeabi-v7a" }
            ?: return null
        val name = "libmgba_libretro_android.so"
        val extractedDir = File(filesDir, "cores").apply { mkdirs() }
        val dest = File(extractedDir, "${abi}_v${BuildConfig.VERSION_CODE}_$name")
        if (dest.isFile && dest.length() > 0L) return dest
        val nativeDirCandidate = File(applicationInfo.nativeLibraryDir, name)
        if (nativeDirCandidate.isFile && nativeDirCandidate.length() > 0L) return nativeDirCandidate
        return try {
            val apk = File(applicationInfo.sourceDir)
            ZipFile(apk).use { zip ->
                val entry = zip.getEntry("lib/$abi/$name") ?: return null
                val tmp = File(extractedDir, "${abi}_v${BuildConfig.VERSION_CODE}_$name.tmp")
                zip.getInputStream(entry).use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
            }
            dest.takeIf { it.isFile && it.length() > 0L }
        } catch (e: Exception) {
            Log.w(TAG, "Could not extract GBA core", e)
            null
        }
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
        GbaEmulatorScreen(
            gameView = {
                AndroidView(
                    factory = { retroView ?: android.view.View(it) },
                    modifier = Modifier.fillMaxSize(),
                )
            },
            state = state,
            controlTheme = themeUi,
            onBack = { handleBack() },
            onOpenMenu = { openSheet { menuOpen = true } },
            onTapGame = { onGameTapped() },
            onResumeGame = { closeLookupAndResume() },
            onRetryLookup = { retryLookup() },
            onCopyTranslation = { copyPanelText() },
            onCopySource = { copySourceText() },
            onSelectWord = { id -> selectWord(id) },
            onOpenWordEntry = { id -> openFullEntry(id) },
            onOpenSaves = { openSavesSheet() },
            onOpenCheats = { openCheatsSheet() },
            onToggleSound = ::toggleSound,
            onToggleFastForward = ::toggleFastForward,
            onOpenLog = { openLog() },
            onCloseLog = { closeLogAndResume() },
            onSelectLogEntry = { id -> openLogEntry(id) },
            onClearLog = { if (ui.dialogLog.isNotEmpty()) confirmClearLog = true },
            onExpandLookup = { expandLookup() },
            onCollapseLookup = { collapseLookup() },
            onPadDown = { button -> onPad(button, down = true) },
            onPadUp = { button -> onPad(button, down = false) },
        )
        GbaDialogs()
    }

    @Composable
    private fun GbaDialogs() {
        if (menuOpen) MenuDialog()
        if (settingsOpen) SettingsDialog()
        if (languageOpen) LanguageDialog()
        if (savesOpen) SavesDialog()
        if (cheatsOpen) CheatsDialog()
        cheatEditor?.let { CheatEditorDialog(it) }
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
                confirmTextColor = retro.dangerInk,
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
                confirmTextColor = retro.dangerInk,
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
                confirmTextColor = retro.dangerInk,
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
        if (ui.errorMessage != null) return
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
            GLRetroView.ERROR_LOAD_LIBRARY -> getString(R.string.emulator_core_missing_message)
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
        // Called by RemoteFrameSender on its IO thread; PixelCopy needs main.
        return try {
            runBlocking(Dispatchers.Main) {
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
            if (ok) lastCompanionJpeg = out.toByteArray()
            lastCompanionJpeg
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
        // A translation failure retries ONLY the translation of the frozen
        // line: re-running OCR would hit the same cached failure and also
        // discard the word chips and notes the user is reading.
        if (panel.error == null && panel.sourceText.isNotBlank() &&
            !panel.sameLanguage && !panel.translationLoading &&
            (panel.translationFailed || panel.translation.isNullOrBlank())
        ) {
            retryTranslation()
        } else {
            startLookup()
        }
    }

    /** Translates the on-screen chunks, caching only successful results so a
     *  failed service call is never replayed forever on Retry. */
    private suspend fun translateParts(items: List<String>, language: SourceLangId): GbaTextAnalyzer.Translation {
        val parts = items.filter { it.isNotBlank() }.map { item ->
            // Wrapped prose keeps its visual newline for display, but
            // translators get one continuous sentence.
            val request = if (language == SourceLangId.EN) item.replace('\n', ' ') else item.replace("\n", "")
            val key = request to language
            val cached = synchronized(translationCache) { translationCache[key] }
            cached ?: translateText(request, language).also { result ->
                if (!result.failed) synchronized(translationCache) { translationCache[key] = result }
            }
        }
        val translated = parts.mapNotNull { part -> part.text?.takeIf { it.isNotBlank() } }
        return GbaTextAnalyzer.Translation(
            text = if (translated.isEmpty()) null else translated.joinToString("\n"),
            failed = translated.isEmpty() && parts.any { it.failed },
        )
    }

    /** Retry a failed or cancelled translation for the current panel/log entry
     *  without touching OCR, word chips or the paused frame. */
    private fun retryTranslation() {
        val panel = ui.panel
        if (!panel.visible || panel.sourceText.isBlank() || panel.sameLanguage) return
        lookupJob?.cancel()
        val gen = ++lookupGeneration
        val entryId = currentLogEntryId
        val language = resolvedLanguage
        val items = lastLookupItems.ifEmpty { panel.sourceText.lines().filter { it.isNotBlank() } }
        ui = ui.copy(
            panel = panel.copy(
                translationLoading = true,
                translationFailed = false,
                error = null,
            ),
        )
        lookupJob = lifecycleScope.launch {
            val translation = translateParts(items, language)
            if (gen != lookupGeneration) return@launch
            if (ui.panel.visible && currentLogEntryId == entryId) {
                ui = ui.copy(
                    panel = ui.panel.copy(
                        translation = translation.text,
                        translationFailed = translation.failed,
                        translationLoading = false,
                    ),
                )
            }
            if (entryId != null) {
                updateLogEntry(entryId) {
                    it.copy(translation = translation.text, translationFailed = translation.failed)
                }
            }
        }
    }

    private fun startLookup() {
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
        lastLookupItems = emptyList()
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
            // Reuse the existing log row when the same line and language are
            // scanned again, otherwise add the new line at the top.
            val entryId = ui.dialogLog.firstOrNull {
                it.sourceText == ocr.text && it.languageCode == langCode
            }?.id ?: nextLogEntryId++
            currentLogEntryId = entryId
            val freshEntry = GbaDialogLogEntry(
                id = entryId,
                sourceText = ocr.text,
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
                    translationLoading = !sameLanguage,
                    sameLanguage = sameLanguage,
                    languageLabel = newLabel,
                    autoLanguage = autoLanguage,
                ),
                dialogLog = listOf(freshEntry) + ui.dialogLog.filter { it.id != entryId },
            )
            // On a CJK game screen an English copyright/logo footer is OCR
            // furniture, not study content: it stays in the visible source
            // line but is not translated or turned into word chips.
            val furnitureItems = if (ocr.language == SourceLangId.EN) {
                emptySet()
            } else {
                ocr.items.indices.filterTo(HashSet()) { i ->
                    GbaTextAnalyzer.isLatinFurnitureLine(ocr.items[i])
                }
            }
            val translatable = ocr.items.filterIndexed { i, _ -> i !in furnitureItems }
            val translationItems = translatable.ifEmpty { ocr.items }.ifEmpty { listOf(ocr.text) }
            lastLookupItems = translationItems
            coroutineScope {
                val tokensDef = async {
                    GbaTextAnalyzer.tokenize(
                        this@GbaEmulatorActivity, ocr.text, ocr.language, items = ocr.items,
                    ).filter { it.itemIndex !in furnitureItems }
                }
                val grammarDef = async { GbaTextAnalyzer.grammarNotes(this@GbaEmulatorActivity, ocr.text, ocr.language) }
                val transDef = async {
                    if (sameLanguage) return@async GbaTextAnalyzer.Translation(null, failed = false)
                    // Translate each on-screen item separately so menu labels
                    // and status values each get their own line instead of
                    // turning into one run-on sentence.
                    translateParts(translationItems, ocr.language)
                }
                val tokens = tokensDef.await()
                if (gen != lookupGeneration) return@coroutineScope
                val boxesAligned = ocr.itemBoxes.size == ocr.items.size
                val chips = tokens.map { tok ->
                    val itemText = ocr.items.getOrNull(tok.itemIndex).orEmpty()
                    val row = ocr.itemBoxes.getOrNull(tok.itemIndex)?.takeIf { boxesAligned }
                    val len = itemText.length.coerceAtLeast(1)
                    var wordBox: GbaTextAnalyzer.NormBox? = null
                    var lineBox: GbaTextAnalyzer.NormBox? = null
                    if (row != null) {
                        val f0 = (tok.startInItem.toFloat() / len).coerceIn(0f, 1f)
                        val f1 = (tok.endInItem.toFloat() / len).coerceIn(0f, 1f)
                        val width = row.right - row.left
                        val w0 = row.left + width * f0
                        val w1 = (w0 + (width * (f1 - f0)).coerceAtLeast(width * 0.04f))
                            .coerceAtMost(row.right)
                        wordBox = GbaTextAnalyzer.NormBox(w0, row.top, w1, row.bottom)
                        lineBox = row
                    }
                    GbaWordChip(
                        id = tok.id,
                        surface = tok.surface,
                        lookupForm = tok.lookupForm,
                        reading = tok.reading,
                        box = wordBox,
                        lineBox = lineBox,
                    )
                }
                val pieces = GbaTextAnalyzer.annotateSource(
                    this@GbaEmulatorActivity, ocr.text, ocr.language, tokens, ocr.items,
                )
                if (currentLogEntryId == entryId) {
                    ui = ui.copy(panel = ui.panel.copy(words = chips, sourcePieces = pieces))
                }
                updateLogEntry(entryId) { it.copy(words = chips, sourcePieces = pieces) }
                val grammar = grammarDef.await()
                if (gen != lookupGeneration) return@coroutineScope
                if (currentLogEntryId == entryId) {
                    ui = ui.copy(panel = ui.panel.copy(grammarNotes = grammar))
                }
                updateLogEntry(entryId) { it.copy(grammarNotes = grammar) }
                val translation = transDef.await()
                if (gen != lookupGeneration) return@coroutineScope
                if (currentLogEntryId == entryId && ui.panel.visible) {
                    ui = ui.copy(
                        panel = ui.panel.copy(
                            translation = translation.text,
                            translationFailed = translation.failed,
                            translationLoading = false,
                        ),
                    )
                }
                updateLogEntry(entryId) {
                    it.copy(
                        translation = translation.text,
                        translationFailed = translation.failed,
                    )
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
    }

    private fun openLogEntry(entryId: Int) {
        val entry = ui.dialogLog.firstOrNull { it.id == entryId } ?: return
        val gen = ++lookupGeneration
        lookupJob?.cancel()
        wordJob?.cancel()
        lookupJob = null
        wordJob = null
        resolvedLanguage = SourceLangId.fromCode(entry.languageCode)
            ?.takeIf { it in SUPPORTED_OCR_LANGS } ?: resolvedLanguage
        currentLogEntryId = entry.id
        lastLookupItems = entry.sourceText.lines().filter { it.isNotBlank() }
        // A log row saved while its translation was still in flight stays
        // blank; pick the translation back up instead of showing "No
        // translation yet" forever.
        val resumeTranslation = !entry.sameLanguage &&
            entry.translation.isNullOrBlank() && !entry.translationFailed &&
            entry.sourceText.isNotBlank()
        lookupPaused = true
        ui = ui.copy(
            panel = GbaLookupPanelState(
                visible = true,
                expanded = true,
                loading = false,
                sourceText = entry.sourceText,
                translation = entry.translation,
                translationFailed = entry.translationFailed,
                translationLoading = resumeTranslation,
                sameLanguage = entry.sameLanguage,
                words = entry.words,
                grammarNotes = entry.grammarNotes,
                sourcePieces = entry.sourcePieces,
                languageLabel = entry.languageLabel.ifBlank {
                    GbaTextAnalyzer.languageLabel(resolvedLanguage)
                },
                autoLanguage = autoLanguage,
            ),
            logVisible = false,
            controlsLocked = sheetOpen,
        )
        syncLogicalPause()
        if (resumeTranslation) {
            val language = resolvedLanguage
            val items = lastLookupItems.ifEmpty { listOf(entry.sourceText) }
            lookupJob = lifecycleScope.launch {
                val translation = translateParts(items, language)
                if (gen != lookupGeneration) return@launch
                if (ui.panel.visible && currentLogEntryId == entry.id) {
                    ui = ui.copy(
                        panel = ui.panel.copy(
                            translation = translation.text,
                            translationFailed = translation.failed,
                            translationLoading = false,
                        ),
                    )
                }
                updateLogEntry(entry.id) {
                    it.copy(translation = translation.text, translationFailed = translation.failed)
                }
            }
        }
    }

    private fun closeLookupAndResume() {
        lookupGeneration++
        lookupJob?.cancel()
        wordJob?.cancel()
        lookupJob = null
        wordJob = null
        lookupPaused = false
        currentLogEntryId = null
        lastLookupItems = emptyList()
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

    private fun selectWord(id: Int) {
        val panel = ui.panel
        val word = panel.words.firstOrNull { it.id == id } ?: return
        // Default popup behaviour mirrors the manga reader's word dialog:
        // tapping a chip opens the rich WordDetailBottomSheet over the paused
        // game. When the game language differs from the app source language,
        // fall back to the inline card (Open still reaches the dictionary).
        val popupShown = showWordDialog(word)
        if (word.definition != null && !word.loading) {
            // Preserve the reader mode the user is in: a chip tapped from the
            // compact peek stays in peek (now focused on this word), while one
            // tapped in the expanded reader returns to that reader after the
            // popup closes instead of collapsing unexpectedly.
            ui = ui.copy(panel = panel.copy(selectedWordId = id))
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
                words = panel.words.map { if (it.id == id) it.copy(loading = true) else it },
            ),
        )
        wordJob = lifecycleScope.launch {
            val key = Triple(lang, token.lookupForm, token.surface)
            val info = synchronized(wordCache) { wordCache[key] }
                ?: GbaTextAnalyzer.lookupWord(this@GbaEmulatorActivity, token, lang).also { found ->
                    synchronized(wordCache) { wordCache[key] = found }
                }
            val defText = if (info.definitions.isEmpty()) {
                getString(R.string.emulator_no_definition, token.surface)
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
                }
            }
        }
    }

    private fun openFullEntry(id: Int) {
        val word = ui.panel.words.firstOrNull { it.id == id } ?: return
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
        if (resolvedLanguage != prefs.sourceLangId) return false
        if (supportFragmentManager.findFragmentByTag(WordDetailBottomSheet.TAG) != null) return true
        val panel = ui.panel
        val results = panel.words.associate { w ->
            w.surface to Triple(w.reading, w.definition.orEmpty(), 0)
        }.takeIf { it.isNotEmpty() }
        WordDetailBottomSheet.newInstance(
            word = word.lookupForm.ifBlank { word.surface },
            reading = word.reading.ifBlank { null },
            surface = word.surface,
            screenshotPath = null,
            sentenceOriginal = panel.sourceText.takeIf { it.isNotBlank() },
            sentenceTranslation = panel.translation,
            sentenceWordResults = results,
            lookupForm = word.lookupForm.ifBlank { word.surface },
            lookupReading = word.reading.ifBlank { null },
            ownSentence = true,
        ).show(supportFragmentManager, WordDetailBottomSheet.TAG)
        return true
    }

    private fun copyPanelText() {
        // Only the translation itself: the copy pill appears beside the
        // translation card, and the "Copied" state on the pill is the
        // feedback (a second Toast here just double-confirms).
        val text = ui.panel.translation.orEmpty()
        if (text.isBlank()) return
        copyTextToClipboard(text, toast = false)
    }

    private fun copySourceText() {
        copyTextToClipboard(ui.panel.sourceText, toast = false)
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
        val handler = Handler(Looper.getMainLooper())
        return suspendCancellableCoroutine { cont ->
            // Copy the GL surface itself, never the composited window: the
            // Compose chrome, glass sheen and reading overlays sit above the
            // game and would otherwise be baked into the OCR frame and into
            // saved screenshots.
            val frame = runCatching {
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            }.getOrNull()
            if (frame == null) {
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            val onCopy = { status: Int ->
                if (status == PixelCopy.SUCCESS) {
                    if (cont.isActive) cont.resume(frame) else frame.recycle()
                } else {
                    frame.recycle()
                    if (cont.isActive) cont.resume(null)
                }
            }
            try {
                PixelCopy.request(
                    view as SurfaceView,
                    Rect(0, 0, w, h),
                    frame,
                    { result -> onCopy(result) },
                    handler,
                )
            } catch (e: Exception) {
                frame.recycle()
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    private fun saveScreenshot() {
        lifecycleScope.launch {
            val bmp = captureGameFrame()
            if (bmp == null) {
                Toast.makeText(this@GbaEmulatorActivity, R.string.emulator_screenshot_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val ok = withContext(Dispatchers.IO) { writeScreenshotToPictures(bmp) }
            bmp.recycle()
            Toast.makeText(
                this@GbaEmulatorActivity,
                if (ok) R.string.emulator_screenshot_saved else R.string.emulator_screenshot_failed,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun writeScreenshotToPictures(bitmap: Bitmap): Boolean {
        val name = "HuabiLens_${rom.title.take(24).replace(Regex("[^A-Za-z0-9_-]"), "_")}_${System.currentTimeMillis()}.png"
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Huabi Lens")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            val okOut = resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: false
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            okOut
        } catch (e: Exception) {
            Log.w(TAG, "Screenshot save failed", e)
            false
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

    private fun onPad(button: GbaPadButton, down: Boolean) {
        if (ui.panel.visible || ui.logVisible || sheetOpen || !ui.ready || ui.errorMessage != null) return
        val view = retroView ?: return
        val keyCode = keyCodeFor(button) ?: return
        view.sendKeyEvent(if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, keyCode)
    }

    private fun keyCodeFor(button: GbaPadButton): Int? = when (button) {
        GbaPadButton.UP -> KeyEvent.KEYCODE_DPAD_UP
        GbaPadButton.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
        GbaPadButton.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
        GbaPadButton.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
        GbaPadButton.A -> KeyEvent.KEYCODE_BUTTON_A
        GbaPadButton.B -> KeyEvent.KEYCODE_BUTTON_B
        GbaPadButton.L -> KeyEvent.KEYCODE_BUTTON_L1
        GbaPadButton.R -> KeyEvent.KEYCODE_BUTTON_R1
        GbaPadButton.START -> KeyEvent.KEYCODE_BUTTON_START
        GbaPadButton.SELECT -> KeyEvent.KEYCODE_BUTTON_SELECT
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode in GAMEPAD_KEYS) {
            if (ui.panel.visible || ui.logVisible || sheetOpen || !ui.ready || ui.errorMessage != null) {
                // Never let gamepad buttons advance dialogue behind a lookup
                // or operate hidden Compose controls.
                return true
            }
            retroView?.sendKeyEvent(event.action, event.keyCode)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (ui.panel.visible || ui.logVisible || sheetOpen || !ui.ready) return super.onGenericMotionEvent(event)
        val view = retroView ?: return super.onGenericMotionEvent(event)
        if (event.source and android.view.InputDevice.SOURCE_JOYSTICK == android.view.InputDevice.SOURCE_JOYSTICK) {
            if (event.action == MotionEvent.ACTION_MOVE) {
                val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
                val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
                if (hatX != 0f || hatY != 0f) {
                    view.sendMotionEvent(GLRetroView.MOTION_SOURCE_DPAD, hatX, hatY)
                }
                view.sendMotionEvent(
                    GLRetroView.MOTION_SOURCE_ANALOG_LEFT,
                    event.getAxisValue(MotionEvent.AXIS_X),
                    event.getAxisValue(MotionEvent.AXIS_Y),
                )
                return true
            }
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
        // Confirmation dialogs sit above whatever opened them: Back cancels
        // the dialog first instead of closing the sheet beneath it or
        // finishing the game.
        if (confirmClearLog) {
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
        val view = retroView ?: return
        val list = cheats
        view.queueEvent {
            runCatching {
                LibretroDroid.resetCheat()
                list.forEachIndexed { index, cheat ->
                    if (cheat.enabled) LibretroDroid.setCheat(index, true, cheat.code)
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
        val code = editor.code.trim()
        if (code.isEmpty()) {
            cheatEditor = editor.copy(error = getString(R.string.emulator_cheat_code_required))
            return
        }
        if (!GbaCheatCodes.isValid(code)) {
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
        Toast.makeText(this, R.string.emulator_cheat_saved_toast, Toast.LENGTH_SHORT).show()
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
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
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
                    iconRes = R.drawable.ic_edit,
                    title = stringResource(R.string.emulator_menu_cheats),
                    subtitle = cheatSummary(),
                    onClick = {
                        menuOpen = false
                        cheatsOpen = true
                        cheats = GbaLibraryStore.cheats(this@GbaEmulatorActivity, rom.id)
                    },
                )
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

    @Composable
    private fun SettingsDialog() {
        val retro = LocalRetroStyle.current
        RetroDialogWindow(
            title = stringResource(R.string.emulator_settings_title),
            onDismiss = { closeAllSheets() },
            titleBarColor = retro.titlePink,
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
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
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
            }
        }
    }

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
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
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
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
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
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.emulator_cheats_hint),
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
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(R.string.emulator_cheats_hint),
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }
    }
}
