/*
 * GBA emulator Compose UI: a handheld stage, a reading panel that replaces the
 * control deck only while a lookup is open, and a tactile control deck for
 * portrait phones. The deck takes the screen's spare height so the LCD stays
 * as large as the phone width allows; no idle hint panel steals that space.
 * Game language lives in the game menu (the three-line button), not on the
 * stage. The LCD tap layer always re-scans; the panel footer resumes the game.
 *
 * Integration notes:
 *  - Host inside HuabiHomeTheme (or any MaterialTheme that provides
 *    LocalRetroStyle plus the HuabiFonts typography). All panel chrome uses the
 *    retro tokens; the stage and deck use the fixed hardware palette of the
 *    selected GbaControlThemeUi so each console style stays legible in both
 *    light and dark app themes.
 *  - gameView is called once inside the ink-framed LCD bezel (host the
 *    GLSurfaceView through AndroidView there). A transparent tap layer sits on
 *    top of it and always calls onTapGame while the emulator is ready.
 *  - While the reading panel is open the control deck is replaced by the
 *    panel, so every visible time the game reads or looks up it is protected.
 *    Read GbaEmulatorUiState.controlsEnabled instead of tracking the pause flag
 *    by hand: it is derived from panel.visible.
 *  - onRetryLookup is used both by the lookup error card and by the translation
 *    "Try translation again" action; the Activity decides whether to redo the
 *    whole lookup or only the translation.
 *  - Haptics use LocalHapticFeedback only; no Android framework calls live here.
 */

@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.huabi.lens.ui.emulator

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ClickableSpan
import android.view.View
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import com.huabi.lens.Prefs
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.session.GameSessionStore
import com.huabi.lens.vocab.states.LocalWordStates
import com.huabi.lens.vocab.states.WordStateActions
import com.huabi.lens.ui.FuriganaSpan
import com.huabi.lens.ui.LanguageSetupActivity
import com.huabi.lens.ui.isAnkiAvailable
import com.huabi.lens.ui.sendLookupWordToAnki
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.emulator.ConsoleSystem
import com.huabi.lens.emulator.GbaCheatCodes
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroButton
import com.huabi.lens.ui.retro.RetroStyle
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroSupportChevron
import com.huabi.lens.ui.retro.RetroWallpaper
import com.huabi.lens.ui.retro.RetroWindow
import com.huabi.lens.ui.retro.onFillInk
import com.huabi.lens.ui.retro.retroHardCase
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// Public models
// ---------------------------------------------------------------------------

/**
 * Every physical pad button the control deck can send to the emulator. The
 * first ten entries are the original GBA set; the rest are used by the other
 * retro console profiles (SNES, PS1, PSP and 3DS layouts).
 */
enum class GbaPadButton { UP, DOWN, LEFT, RIGHT, A, B, X, Y, L, R, L2, R2, L3, R3, START, SELECT, HOME }

/** Analog sticks reported through `onAnalog`; only LEFT has a profile-deck control today. */
enum class GbaAnalogStick { LEFT, RIGHT }

@StringRes
internal fun consoleSystemBadgeRes(system: ConsoleSystem): Int = when (system) {
    ConsoleSystem.GBA -> R.string.console_system_gba
    ConsoleSystem.GB -> R.string.console_system_gb
    ConsoleSystem.NDS -> R.string.console_system_nds
    ConsoleSystem.NES -> R.string.console_system_nes
    ConsoleSystem.SNES -> R.string.console_system_snes
    ConsoleSystem.PS1 -> R.string.console_system_ps1
    ConsoleSystem.PSP -> R.string.console_system_psp
    ConsoleSystem.N3DS -> R.string.console_system_3ds
}

@StringRes
internal fun consoleSystemNameRes(system: ConsoleSystem): Int = when (system) {
    ConsoleSystem.GBA -> R.string.console_system_name_gba
    ConsoleSystem.GB -> R.string.console_system_name_gb
    ConsoleSystem.NDS -> R.string.console_system_name_nds
    ConsoleSystem.NES -> R.string.console_system_name_nes
    ConsoleSystem.SNES -> R.string.console_system_name_snes
    ConsoleSystem.PS1 -> R.string.console_system_name_ps1
    ConsoleSystem.PSP -> R.string.console_system_name_psp
    ConsoleSystem.N3DS -> R.string.console_system_name_3ds
}

/**
 * Visual skin of the handheld shell and control deck. Local to this UI so the
 * screen does not depend on the emulator engine module; the Activity maps its
 * own theme enum onto this one.
 */
enum class GbaControlThemeUi { ARCADE, DMG, FAMICOM, NEON }

/** One tappable word chip in the lookup panel. */
data class GbaWordChip(
    val id: Int,
    val surface: String,
    val lookupForm: String = "",
    val reading: String = "",
    val definition: String? = null,
    val loading: Boolean = false,
    /** Normalized frame box of the word's approximate cell (LCD glow). */
    val box: GbaTextAnalyzer.NormBox? = null,
    /** Normalized frame box of the row/item the word sits on. */
    val lineBox: GbaTextAnalyzer.NormBox? = null,
    /** Conjugation / derivation lines (e.g. 選んで · -て « 〜くださる). */
    val forms: List<String> = emptyList(),
    /** Kanji/hanzi breakdown for the word. */
    val kanji: List<GbaTextAnalyzer.KanjiBrief> = emptyList(),
    /** True when no definition was found because this language's dictionary
     *  pack is not installed; the cards then offer a direct Language setup
     *  shortcut instead of only a sentence of guidance. */
    val dictionaryMissing: Boolean = false,
)

/** One detected sentence/row from the scanned screen with its own source
 *  pieces, word tokens and translation state. */
data class GbaSentenceUnit(
    val id: Int,
    val text: String,
    val pieces: List<GbaTextAnalyzer.SourcePiece> = emptyList(),
    val tokenIds: Set<Int> = emptySet(),
    val translation: String? = null,
    val translationLoading: Boolean = false,
    val translationFailed: Boolean = false,
    /** Grammar matched only in this sentence (or the selected word's sentence). */
    val grammarNotes: List<GbaGrammarNote> = emptyList(),
    /** True once sentence grammar matching has run for [text]. */
    val grammarChecked: Boolean = false,
)

/** One scanned line kept in the in-session dialogue log. */
data class GbaDialogLogEntry(
    val id: Int,
    val sourceText: String,
    /** Source with OCR furniture (copyright/logo footers) removed: what the
     *  word detail dialog and sentence build should treat as the line. */
    val studyText: String = "",
    val translation: String? = null,
    val translationFailed: Boolean = false,
    val languageLabel: String = "",
    val languageCode: String = "",
    val sameLanguage: Boolean = false,
    val words: List<GbaWordChip> = emptyList(),
    val grammarNotes: List<GbaGrammarNote> = emptyList(),
    val sourcePieces: List<GbaTextAnalyzer.SourcePiece> = emptyList(),
    val sentences: List<GbaSentenceUnit> = emptyList(),
)

/** One example sentence inside a tappable grammar note. */
data class GbaGrammarExample(
    val text: String,
    val reading: String = "",
    val translation: String = "",
)

/** Grammar point matched in the scanned line, with pinyin/furigana readings. */
data class GbaGrammarNote(
    val id: String,
    val pattern: String,
    val reading: String = "",
    val meaning: String = "",
    val formation: String = "",
    val notes: String = "",
    val examples: List<GbaGrammarExample> = emptyList(),
)

/** Content of the panel between the game screen and the deck. */
data class GbaLookupPanelState(
    val visible: Boolean = false,
    /** False while the compact peek card sits between screen and deck. */
    val expanded: Boolean = false,
    val loading: Boolean = false,
    val sourceText: String = "",
    /** Source text without OCR furniture, used for the rich word dialog's
     *  sentence/grammar panel. Empty falls back to [sourceText]. */
    val studyText: String = "",
    val translation: String? = null,
    val translationLoading: Boolean = false,
    val translationFailed: Boolean = false,
    /** Source text is already in the app's translation language. */
    val sameLanguage: Boolean = false,
    val words: List<GbaWordChip> = emptyList(),
    val selectedWordId: Int? = null,
    /** Sentence chosen in the Sentence tab when no word is selected. */
    val focusedSentenceId: Int? = null,
    val sentences: List<GbaSentenceUnit> = emptyList(),
    val grammarNotes: List<GbaGrammarNote> = emptyList(),
    /** Ruby-annotated, token-linked source runs (falls back to sourceText). */
    val sourcePieces: List<GbaTextAnalyzer.SourcePiece> = emptyList(),
    val languageLabel: String = "",
    /** Source language code (ja/ko/zh/zh-Hant/th/en) of the scanned/restored line. */
    val languageCode: String = "",
    val autoLanguage: Boolean = true,
    val error: String? = null,
)

/**
 * Screen state pushed by the Activity.
 *
 * [controlsEnabled] is derived (not stored) so the deck always locks while the
 * lookup panel is visible, even after `copy(panel = ...)`. Hosts that need to
 * lock the deck for another reason (for example a system dialog in front of the
 * game) set [controlsLocked]. A not-yet-[ready] emulator or an [errorMessage]
 * also keeps the deck inert.
 */
data class GbaEmulatorUiState(
    val title: String = "",
    val panel: GbaLookupPanelState = GbaLookupPanelState(),
    val soundOn: Boolean = true,
    val fastForward: Boolean = false,
    /** User's haptics preference; every deck/panel press checks this. */
    val hapticsEnabled: Boolean = true,
    val ready: Boolean = false,
    val errorMessage: String? = null,
    val controlsLocked: Boolean = false,
    val dialogLog: List<GbaDialogLogEntry> = emptyList(),
    val logVisible: Boolean = false,
) {
    /** True while pad input should be live: reading area closed and not host-locked. */
    val controlsEnabled: Boolean
        get() = !panel.visible && !logVisible && !controlsLocked
}

/** What a pad press should do given the current screen state. */
enum class GbaPadPressOutcome {
    /** Forward the press to the emulator (onPadDown / onPadUp). */
    DISPATCH,

    /** Lookup panel is open: resume the game instead of sending the button. */
    RESUME_ONLY,

    /** Emulator not ready, failed, or deck locked: swallow the press. */
    IGNORE,
}

/** What a tap on the game screen (or the Look up pill) should do. */
enum class GbaGameTapOutcome { LOOKUP, NONE }

/** Which kind of content the info panel is showing. */
enum class GbaPanelPhase { IDLE, LOADING, RESULT }

/**
 * Fixed hardware palette for one [GbaControlThemeUi]. Stage and deck colours
 * are deliberately fixed (they imitate physical handhelds) so the controls stay
 * readable in both light and dark app themes; the info panel and dialogs use
 * the app's [RetroStyle] tokens instead.
 */
@Immutable
data class GbaControlPalette(
    val theme: GbaControlThemeUi,
    val ink: Color,
    val shadow: Color,
    val shell: Color,
    val shellDeep: Color,
    val shellText: Color,
    val shellTextMuted: Color,
    val bezel: Color,
    val screenTint: Color,
    val scanline: Color,
    val glassShine: Color,
    val gloss: Color,
    val screenAccent: Color,
    val lcdInk: Color,
    val dpad: Color,
    val dpadPressed: Color,
    val dpadMark: Color,
    val faceA: Color,
    val faceAPressed: Color,
    val faceAInk: Color,
    val faceB: Color,
    val faceBPressed: Color,
    val faceBInk: Color,
    val faceX: Color,
    val faceXPressed: Color,
    val faceXInk: Color,
    val faceY: Color,
    val faceYPressed: Color,
    val faceYInk: Color,
    val shoulder: Color,
    val shoulderPressed: Color,
    val shoulderInk: Color,
    val pill: Color,
    val pillPressed: Color,
    val pillInk: Color,
    val quick: Color,
    val quickPressed: Color,
    val quickInk: Color,
    val quickActive: Color,
    val quickActiveInk: Color,
    val led: Color,
)

/**
 * Pure decision helpers behind the emulator screen. No Android framework calls
 * live here, so unit tests can exercise the D-pad geometry, the press routing
 * table and the palette set on the JVM.
 */
object GbaEmulatorUiLogic {

    /** Fraction of the D-pad half-extent an axis must cross to register. */
    const val DPAD_AXIS_THRESHOLD: Float = 0.35f

    /** Radius fraction around the D-pad centre that stays neutral. */
    const val DPAD_CENTER_DEAD_ZONE: Float = 0.18f

    /**
     * Resolves the D-pad buttons for one pointer at (dx, dy) relative to the
     * pad centre. The offset is normalised by [radius] and clamped to the pad
     * edge, so a thumb that slides slightly outside keeps its direction. Each
     * axis engages past [axisThreshold] from the centre (giving 8-way
     * diagonals), and a small circle around the centre stays neutral.
     */
    fun dpadButtonsFor(
        dx: Float,
        dy: Float,
        radius: Float,
        axisThreshold: Float = DPAD_AXIS_THRESHOLD,
        centerDeadZone: Float = DPAD_CENTER_DEAD_ZONE,
    ): Set<GbaPadButton> {
        if (radius <= 0f || !dx.isFinite() || !dy.isFinite()) return emptySet()
        val nx = (dx / radius).coerceIn(-1f, 1f)
        val ny = (dy / radius).coerceIn(-1f, 1f)
        if (nx * nx + ny * ny < centerDeadZone * centerDeadZone) return emptySet()
        val directions = LinkedHashSet<GbaPadButton>(4)
        if (nx <= -axisThreshold) directions.add(GbaPadButton.LEFT)
        if (nx >= axisThreshold) directions.add(GbaPadButton.RIGHT)
        if (ny <= -axisThreshold) directions.add(GbaPadButton.UP)
        if (ny >= axisThreshold) directions.add(GbaPadButton.DOWN)
        return directions
    }

    /** True when the deck (pad plus passive actions) should be lit and usable. */
    fun controlsLookEnabled(state: GbaEmulatorUiState): Boolean =
        state.ready && state.errorMessage == null && state.controlsEnabled

    /**
     * Routes one pad press. While the lookup panel is open a press resumes the
     * game (the button itself is not dispatched); a locked deck, a failed
     * emulator or a not-yet-ready emulator swallows the press.
     */
    fun padPressOutcome(state: GbaEmulatorUiState, button: GbaPadButton): GbaPadPressOutcome = when {
        state.errorMessage != null -> GbaPadPressOutcome.IGNORE
        // While the paused lookup card / log is up the pad keys are inert,
        // matching the dimmed deck; Resume and "Scan again" are the explicit
        // actions (a pad press must never silently unpause the game).
        state.panel.visible || state.logVisible -> GbaPadPressOutcome.IGNORE
        !state.controlsEnabled -> GbaPadPressOutcome.IGNORE
        !state.ready -> GbaPadPressOutcome.IGNORE
        else -> GbaPadPressOutcome.DISPATCH
    }

    /**
     * Hit-test a normalized tap (0..1 of the LCD) against the recognized word
     * boxes. A little padding forgives fingertips; the smallest matching box
     * wins when short particles sit inside a longer box.
     */
    fun hitTestWord(
        words: List<GbaWordChip>,
        nx: Float,
        ny: Float,
        padX: Float = 0.012f,
        padY: Float = 0.02f,
    ): Int? = words.asSequence().mapNotNull { word ->
        val box = word.box ?: return@mapNotNull null
        val inside = nx >= box.left - padX && nx <= box.right + padX &&
            ny >= box.top - padY && ny <= box.bottom + padY
        if (!inside) null else word to ((box.right - box.left) * (box.bottom - box.top))
    }.minByOrNull { it.second }?.first?.id

    /** True for the buttons the D-pad tracks (UP, DOWN, LEFT, RIGHT). */
    fun isDpadDirection(button: GbaPadButton): Boolean = when (button) {
        GbaPadButton.UP, GbaPadButton.DOWN, GbaPadButton.LEFT, GbaPadButton.RIGHT -> true
        else -> false
    }

    /**
     * Resolves a tap on the LCD or the Look up pill. A ready game always scans
     * the screen, including while the reading panel is already open, so a tap
     * never unexpectedly throws the reader back into the game.
     */
    fun gameTapOutcome(state: GbaEmulatorUiState): GbaGameTapOutcome = when {
        state.errorMessage != null -> GbaGameTapOutcome.NONE
        !state.ready -> GbaGameTapOutcome.NONE
        else -> GbaGameTapOutcome.LOOKUP
    }

    /** Visible phase of the lookup panel for the given panel state. */
    fun panelPhase(panel: GbaLookupPanelState): GbaPanelPhase = when {
        !panel.visible -> GbaPanelPhase.IDLE
        panel.loading -> GbaPanelPhase.LOADING
        else -> GbaPanelPhase.RESULT
    }

    /** The chip whose definition card should be shown, if any. */
    fun selectedWord(words: List<GbaWordChip>, selectedWordId: Int?): GbaWordChip? =
        if (selectedWordId == null) null else words.firstOrNull { it.id == selectedWordId }

    /** Fixed hardware palette for [theme]. */
    fun deckPalette(theme: GbaControlThemeUi): GbaControlPalette = when (theme) {
        GbaControlThemeUi.ARCADE -> GbaControlPalette(
            theme = theme,
            ink = Color(0xFF0B0913),
            shadow = Color(0xE60B0913),
            shell = Color(0xFF3B2C8C),
            shellDeep = Color(0xFF271C66),
            shellText = Color(0xFFF4EEFF),
            shellTextMuted = Color(0xFFC6B8F5),
            bezel = Color(0xFF140E36),
            screenTint = Color(0x00000000),
            scanline = Color(0x1F000000),
            glassShine = Color(0x24FFFFFF),
            gloss = Color(0x40FFFFFF),
            screenAccent = Color(0xFFFFC233),
            lcdInk = Color(0xFFF4EEFF),
            dpad = Color(0xFF2A2A3A),
            dpadPressed = Color(0xFF16161F),
            dpadMark = Color(0xFFC3BDE6),
            faceA = Color(0xFFD62B4E),
            faceAPressed = Color(0xFFB01E3D),
            faceAInk = Color(0xFFFFFFFF),
            faceB = Color(0xFFFFC233),
            faceBPressed = Color(0xFFE3A71C),
            faceBInk = Color(0xFF2A1A00),
            faceX = Color(0xFF57C785),
            faceXPressed = Color(0xFF3FA96B),
            faceXInk = Color(0xFF072414),
            faceY = Color(0xFFF286C4),
            faceYPressed = Color(0xFFD968A6),
            faceYInk = Color(0xFF2A0A1F),
            shoulder = Color(0xFF5B49C9),
            shoulderPressed = Color(0xFF4433A4),
            shoulderInk = Color(0xFFF4EEFF),
            pill = Color(0xFF241A52),
            pillPressed = Color(0xFF150E38),
            pillInk = Color(0xFFE7DEFF),
            quick = Color(0xFF4A38A8),
            quickPressed = Color(0xFF33247F),
            quickInk = Color(0xFFF4EEFF),
            quickActive = Color(0xFFFFC233),
            quickActiveInk = Color(0xFF2A1A00),
            led = Color(0xFFFFC233),
        )
        GbaControlThemeUi.DMG -> GbaControlPalette(
            theme = theme,
            // Warm oat shell, deep moss screen bezel, matcha accents and
            // berry/apricot face buttons: cozy paper handheld instead of the
            // cold grey-green industrial look.
            ink = Color(0xFF2B2A24),
            shadow = Color(0xE62B2A24),
            shell = Color(0xFFE8DFC8),
            shellDeep = Color(0xFFC9BCA0),
            shellText = Color(0xFF33312A),
            shellTextMuted = Color(0xFF6B6455),
            bezel = Color(0xFF3D4637),
            screenTint = Color(0x149BBC0F),
            scanline = Color(0x1A1F2A15),
            glassShine = Color(0x26FFFFFF),
            gloss = Color(0x80FFFFFF),
            screenAccent = Color(0xFFB5D46A),
            lcdInk = Color(0xFFFFF8E7),
            dpad = Color(0xFF4A4D45),
            dpadPressed = Color(0xFF2F322C),
            dpadMark = Color(0xFFE8DFC8),
            faceA = Color(0xFFBC4A57),
            faceAPressed = Color(0xFF9E3A47),
            faceAInk = Color(0xFFFFF6EE),
            faceB = Color(0xFFE0A15B),
            faceBPressed = Color(0xFFC48542),
            faceBInk = Color(0xFF2B241B),
            faceX = Color(0xFF7FA36B),
            faceXPressed = Color(0xFF739660),
            faceXInk = Color(0xFF14200E),
            faceY = Color(0xFF7C93B8),
            faceYPressed = Color(0xFF7187AB),
            faceYInk = Color(0xFF101A28),
            shoulder = Color(0xFFC4B59A),
            shoulderPressed = Color(0xFFA6987E),
            shoulderInk = Color(0xFF33312A),
            pill = Color(0xFF5B5A4E),
            pillPressed = Color(0xFF444338),
            pillInk = Color(0xFFFFF8E7),
            quick = Color(0xFFD6C9B0),
            quickPressed = Color(0xFFBCAF95),
            quickInk = Color(0xFF33312A),
            quickActive = Color(0xFFB5D46A),
            quickActiveInk = Color(0xFF233017),
            led = Color(0xFFE2685A),
        )
        GbaControlThemeUi.FAMICOM -> GbaControlPalette(
            theme = theme,
            ink = Color(0xFF2A1A14),
            shadow = Color(0xE62A1A14),
            shell = Color(0xFFEFE3CB),
            shellDeep = Color(0xFFD3C2A0),
            shellText = Color(0xFF33231D),
            shellTextMuted = Color(0xFF6B5545),
            bezel = Color(0xFF3A2620),
            screenTint = Color(0x00000000),
            scanline = Color(0x1A2A1A14),
            glassShine = Color(0x22FFFFFF),
            gloss = Color(0x80FFFFFF),
            screenAccent = Color(0xFFE0B24A),
            lcdInk = Color(0xFFFFF3DF),
            dpad = Color(0xFFC79B3F),
            dpadPressed = Color(0xFFA27A28),
            dpadMark = Color(0xFF3A2418),
            faceA = Color(0xFFC22B32),
            faceAPressed = Color(0xFF981D24),
            faceAInk = Color(0xFFFFF4E4),
            faceB = Color(0xFFE0B24A),
            faceBPressed = Color(0xFFBC8F2E),
            faceBInk = Color(0xFF33200F),
            faceX = Color(0xFF5FA0C7),
            faceXPressed = Color(0xFF5594BA),
            faceXInk = Color(0xFF0D2130),
            faceY = Color(0xFF6BA377),
            faceYPressed = Color(0xFF619769),
            faceYInk = Color(0xFF0F2415),
            shoulder = Color(0xFFB5342F),
            shoulderPressed = Color(0xFF8C221E),
            shoulderInk = Color(0xFFFFF1DF),
            pill = Color(0xFF4A3B31),
            pillPressed = Color(0xFF31261F),
            pillInk = Color(0xFFFFF3DF),
            quick = Color(0xFFE3D4B7),
            quickPressed = Color(0xFFC7B694),
            quickInk = Color(0xFF33231D),
            quickActive = Color(0xFFC22B32),
            quickActiveInk = Color(0xFFFFF4E4),
            led = Color(0xFFFFB02E),
        )
        GbaControlThemeUi.NEON -> GbaControlPalette(
            theme = theme,
            ink = Color(0xFF04060F),
            shadow = Color(0xF004060F),
            shell = Color(0xFF10162B),
            shellDeep = Color(0xFF070B18),
            shellText = Color(0xFFE8F8FF),
            shellTextMuted = Color(0xFF8FA6C8),
            bezel = Color(0xFF00030A),
            screenTint = Color(0x00000000),
            scanline = Color(0x1F39F2FF),
            glassShine = Color(0x1A9BF6FF),
            gloss = Color(0x33B8F6FF),
            screenAccent = Color(0xFF39F2FF),
            lcdInk = Color(0xFFE8F8FF),
            dpad = Color(0xFF1D2A4A),
            dpadPressed = Color(0xFF101A33),
            dpadMark = Color(0xFF39F2FF),
            faceA = Color(0xFF39F2FF),
            faceAPressed = Color(0xFF16BFD0),
            faceAInk = Color(0xFF03141C),
            faceB = Color(0xFFFF4FD8),
            faceBPressed = Color(0xFFD42FB0),
            faceBInk = Color(0xFF200316),
            faceX = Color(0xFF9BE564),
            faceXPressed = Color(0xFF7DC94A),
            faceXInk = Color(0xFF0A1A06),
            faceY = Color(0xFFA78BFA),
            faceYPressed = Color(0xFF8A6EE0),
            faceYInk = Color(0xFF150A2E),
            shoulder = Color(0xFF20305C),
            shoulderPressed = Color(0xFF141F40),
            shoulderInk = Color(0xFF9BF6FF),
            pill = Color(0xFF1B2A4D),
            pillPressed = Color(0xFF101A33),
            pillInk = Color(0xFFB8ECFF),
            quick = Color(0xFF182444),
            quickPressed = Color(0xFF0E1730),
            quickInk = Color(0xFFB8ECFF),
            quickActive = Color(0xFF39F2FF),
            quickActiveInk = Color(0xFF03141C),
            led = Color(0xFF39F2FF),
        )
    }
}

// ---------------------------------------------------------------------------
// Screen
// ---------------------------------------------------------------------------

/**
 * Full portrait emulator screen: handheld stage with the game viewport, the
 * always-visible lookup/translation panel, and the console control deck.
 *
 * @param gameView content placed inside the ink-framed LCD bezel. The caller
 *   usually hosts a GLSurfaceView here via AndroidView.
 * @param state title, lookup panel, toggle and readiness state.
 * @param controlTheme hardware palette of the shell and control deck.
 * @param onTapGame game screen tapped while idle: start a lookup.
 * @param onResumeGame resume the game (also called by a tap on the game screen
 *   while the panel is open and by any pad press while paused).
 * @param onRetryLookup retry after a lookup error or a failed translation.
 * @param onOpenWordEntry open the full dictionary entry for a word chip id.
 * @param onPadDown pad button pressed (only while the controls are live).
 * @param onPadUp pad button released for a button previously sent via onPadDown.
 * @param system console whose LCD shape and controller deck is shown. GBA by
 *   default so existing callers keep the original handheld unchanged.
 * @param onAnalog analog stick drag, normalized to -1..1 on each axis; a
 *   release reports (stick, 0, 0).
 * @param onPointer bottom-screen touch input for dual-screen consoles: (x, y,
 *   pressed) with x normalized across the full frame and y normalized over the
 *   full frame (0.5..1 inside the bottom half). Only sent while Touch input is
 *   on, the game is live and the touch lands on the bottom half; those touches
 *   never trigger the OCR tap layer.
 */
@Composable
fun GbaEmulatorScreen(
    gameView: @Composable () -> Unit,
    state: GbaEmulatorUiState,
    controlTheme: GbaControlThemeUi,
    onBack: () -> Unit,
    onOpenMenu: () -> Unit,
    onTapGame: () -> Unit,
    onResumeGame: () -> Unit,
    onRetryLookup: () -> Unit,
    onCopyTranslation: () -> Unit,
    onCopySource: () -> Unit,
    onSelectWord: (Int) -> Unit,
    onOpenWordEntry: (Int) -> Unit,
    onOpenSaves: () -> Unit,
    onOpenCheats: () -> Unit,
    onToggleSound: () -> Unit,
    onToggleFastForward: () -> Unit,
    onOpenLog: () -> Unit,
    onCloseLog: () -> Unit,
    onSelectLogEntry: (Int) -> Unit,
    onClearLog: () -> Unit,
    onShareLog: () -> Unit,
    onExpandLookup: () -> Unit,
    onCollapseLookup: () -> Unit,
    onTapScreenWord: (Int) -> Unit,
    onClearScreenWord: () -> Unit,
    onSpeakLine: () -> Unit = {},
    onSelectSentence: (Int) -> Unit = {},
    onEditSentence: (Int) -> Unit = {},
    onSaveAudio: () -> Unit = {},
    onPadDown: (GbaPadButton) -> Unit,
    onPadUp: (GbaPadButton) -> Unit,
    system: ConsoleSystem = ConsoleSystem.GBA,
    onAnalog: (GbaAnalogStick, Float, Float) -> Unit = { _, _, _ -> },
    onPointer: (Float, Float, Boolean) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val palette = remember(controlTheme) { GbaEmulatorUiLogic.deckPalette(controlTheme) }
    val profile = remember(system) { consoleUiProfile(system) }
    // Touch input is an input mode, not a game setting: it resets to off (the
    // safe, lookup-first default) whenever the console changes.
    var touchInput by rememberSaveable(system) { mutableStateOf(false) }
    SideEffect { GbaHaptics.enabled = state.hapticsEnabled }
    val actions = GbaEmuActions(
        system = system,
        onBack = onBack,
        onOpenMenu = onOpenMenu,
        onTapGame = onTapGame,
        onResumeGame = onResumeGame,
        onRetryLookup = onRetryLookup,
        onCopyTranslation = onCopyTranslation,
        onCopySource = onCopySource,
        onSelectWord = onSelectWord,
        onOpenWordEntry = onOpenWordEntry,
        onOpenSaves = onOpenSaves,
        onOpenCheats = onOpenCheats,
        onToggleSound = onToggleSound,
        onToggleFastForward = onToggleFastForward,
        onOpenLog = onOpenLog,
        onCloseLog = onCloseLog,
        onSelectLogEntry = onSelectLogEntry,
        onClearLog = onClearLog,
        onShareLog = onShareLog,
        onExpandLookup = onExpandLookup,
        onCollapseLookup = onCollapseLookup,
        onTapScreenWord = onTapScreenWord,
        onClearScreenWord = onClearScreenWord,
        onSpeakLine = onSpeakLine,
        onSelectSentence = onSelectSentence,
        onEditSentence = onEditSentence,
        onSaveAudio = onSaveAudio,
        onPadDown = onPadDown,
        onPadUp = onPadUp,
        onAnalog = onAnalog,
        onPointer = onPointer,
        onToggleTouchInput = { touchInput = !touchInput },
    )
    val expandedReading = state.panel.visible && state.panel.expanded
    val readingMode = expandedReading || state.errorMessage != null || state.logVisible
    val baseDensity = LocalDensity.current
    val config = LocalConfiguration.current
    // Tablet portrait: scale the whole handheld up a bit so controls and the
    // readout feel native instead of tiny on a 10-inch canvas.
    val tabletPortrait = config.screenWidthDp >= 600 && config.screenHeightDp >= 800
    val density = if (tabletPortrait) {
        Density(baseDensity.density * 1.3f, baseDensity.fontScale)
    } else {
        baseDensity
    }
    CompositionLocalProvider(LocalDensity provides density) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(retro.wallpaperBottom),
        ) {
            RetroWallpaper(Modifier.matchParentSize())
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.systemBars)
                    .displayCutoutPadding(),
            ) {
                val boxMaxWidth = maxWidth
                val boxMaxHeight = maxHeight
                val baseCompact = boxMaxWidth < 350.dp || boxMaxHeight < 760.dp
                val margin = if (boxMaxWidth < 380.dp) 3.dp else 8.dp
                val landscape = boxMaxWidth > boxMaxHeight * 1.25f && boxMaxWidth >= 600.dp
                // Tablets and large windows: Switch-style console with the
                // LCD in the middle and a controller wing on each side.
                val switchLayout = config.screenWidthDp >= 600 && boxMaxHeight >= 460.dp
                val shellShape = RoundedCornerShape(26.dp)
                // One handheld shell wraps header, screen, readout/reader and
                // controls, so the gap between screen and buttons reads as
                // part of the console (a mini readout panel) instead of an
                // empty page.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = margin, vertical = 2.dp)
                        .retroHardCase(palette.shadow, 26.dp, 3.dp)
                        .clip(shellShape)
                        .background(palette.shell)
                        .border(2.dp, palette.ink, shellShape)
                        .drawBehind {
                            drawLine(
                                color = palette.gloss,
                                start = Offset(30.dp.toPx(), 4.dp.toPx()),
                                end = Offset(size.width - 30.dp.toPx(), 4.dp.toPx()),
                                strokeWidth = 1.5.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                        },
                ) {
                    if (switchLayout) {
                        GbaEmuSwitchConsole(
                            gameView = gameView,
                            state = state,
                            palette = palette,
                            actions = actions,
                            profile = profile,
                            touchInput = touchInput,
                            readingMode = readingMode,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (landscape) {
                        // Landscape / wide windows: game screen on the left,
                        // readout or reader plus the deck on the right.
                        Row(Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .weight(0.56f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.Center,
                            ) {
                                GbaEmuStage(
                                    gameView = gameView,
                                    state = state,
                                    palette = palette,
                                    actions = actions,
                                    profile = profile,
                                    touchInput = touchInput,
                                    lcdHeightBudget = boxMaxHeight * 0.74f,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .weight(0.44f)
                                    .fillMaxHeight(),
                            ) {
                                if (readingMode) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(1f)
                                            .padding(horizontal = 5.dp, vertical = 4.dp),
                                    ) {
                                        if (state.logVisible && state.errorMessage == null) {
                                            GbaEmuLogPanel(
                                                entries = state.dialogLog,
                                                actions = actions,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        } else {
                                            GbaEmuInfoPanel(
                                                state = state,
                                                actions = actions,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(1f)
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (state.panel.visible) {
                                            GbaEmuPeekDock(
                                                panel = state.panel,
                                                palette = palette,
                                                onExpand = actions.onExpandLookup,
                                                onResume = actions.onResumeGame,
                                                onRetry = actions.onRetryLookup,
                                                onSelectWord = actions.onSelectWord,
                                                onFocusWord = actions.onTapScreenWord,
                                                onOpenWordEntry = actions.onOpenWordEntry,
                                                onSpeak = actions.onSpeakLine,
                                                onSelectSentence = actions.onSelectSentence,
                                                onEditSentence = actions.onEditSentence,
                                                onSaveAudio = actions.onSaveAudio,
                                                compact = true,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        } else {
                                            GbaEmuIdleDock(
                                                state = state,
                                                palette = palette,
                                                actions = actions,
                                                touchInput = profile.touchOnBottomScreen && touchInput,
                                                compact = true,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    }
                                }
                                AnimatedVisibility(
                                    visible = !readingMode,
                                    enter = slideInVertically(
                                        animationSpec = tween(durationMillis = 280),
                                        initialOffsetY = { it },
                                    ) + expandVertically(
                                        animationSpec = tween(durationMillis = 280),
                                        expandFrom = Alignment.Bottom,
                                    ),
                                    exit = slideOutVertically(
                                        animationSpec = tween(durationMillis = 240),
                                        targetOffsetY = { it },
                                    ) + shrinkVertically(
                                        animationSpec = tween(durationMillis = 240),
                                        shrinkTowards = Alignment.Top,
                                    ),
                                ) {
                                    GbaEmuControlDeck(
                                        state = state,
                                        palette = palette,
                                        actions = actions,
                                        profile = profile,
                                        compact = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 3.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        // Reserve the exact height of this profile's deck so
                        // analog sticks, extra shoulder keys and touch layouts
                        // never push the controls or the readout off screen.
                        // Dual-screen consoles (NDS/3DS) use the compact deck
                        // metrics and claim every spare pixel for their tall
                        // stacked frame, so both screens stay as large as the
                        // portrait canvas allows.
                        val deckCompact = baseCompact || profile.dualScreen
                        val deckReserve = consoleDeckHeight(profile, deckCompact) + 4.dp
                        val remainingForLcd =
                            (boxMaxHeight - deckReserve - 88.dp - 48.dp).coerceAtLeast(96.dp)
                        val lcdHeightBudget = if (readingMode) {
                            boxMaxHeight * 0.42f
                        } else if (profile.dualScreen) {
                            // While the peek card is open give it a little extra
                            // height (the dual-screen LCD still takes the rest)
                            // so the word summary and grade row are never clipped.
                            // The compact peek card needs ~220dp when it shows
                            // ruby source + translation + the word/grade row:
                            // 72dp clipped that bottom row on 3DS, so reserve
                            // the full card height (dual-screen LCD is still
                            // large above it).
                            (remainingForLcd - if (state.panel.visible) 116.dp else 0.dp)
                                .coerceAtLeast(96.dp)
                        } else {
                            // Leave room for the full control deck and the
                            // console readout even on short windows, so the
                            // peek card can never be squeezed to zero height.
                            minOf(boxMaxHeight * 0.42f, remainingForLcd)
                        }
                        Column(Modifier.fillMaxSize()) {
                            GbaEmuStage(
                                gameView = gameView,
                                state = state,
                                palette = palette,
                                actions = actions,
                                profile = profile,
                                touchInput = touchInput,
                                lcdHeightBudget = lcdHeightBudget,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (readingMode) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .padding(horizontal = 7.dp, vertical = 4.dp),
                                ) {
                                    if (state.logVisible && state.errorMessage == null) {
                                        GbaEmuLogPanel(
                                            entries = state.dialogLog,
                                            actions = actions,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        GbaEmuInfoPanel(
                                            state = state,
                                            actions = actions,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(3.dp))
                            } else {
                                // Console readout between screen and deck:
                                // before a scan it invites a tap; after a scan
                                // the same panel shows the source line and its
                                // translation preview, and tapping expands it.
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    // Tall tablet canvas: keep the readout a
                                    // neat strip (not a giant dark slab) and
                                    // enlarge its type so it stays readable.
                                    val roomy = !baseCompact && boxMaxHeight >= 1000.dp
                                    val readoutModifier = if (roomy) {
                                        Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 190.dp)
                                    } else {
                                        Modifier.fillMaxSize()
                                    }
                                    val outerDensity = LocalDensity.current
                                    if (roomy) {
                                        CompositionLocalProvider(
                                            LocalDensity provides Density(
                                                outerDensity.density * 1.28f,
                                                outerDensity.fontScale,
                                            ),
                                        ) {
                                            if (state.panel.visible) {
                                                GbaEmuPeekDock(
                                                    panel = state.panel,
                                                    palette = palette,
                                                    onExpand = actions.onExpandLookup,
                                                    onResume = actions.onResumeGame,
                                                    onRetry = actions.onRetryLookup,
                                                    onSelectWord = actions.onSelectWord,
                                                    onFocusWord = actions.onTapScreenWord,
                                                    onOpenWordEntry = actions.onOpenWordEntry,
                                                    onSpeak = actions.onSpeakLine,
                                                    onSelectSentence = actions.onSelectSentence,
                                                    onEditSentence = actions.onEditSentence,
                                                    onSaveAudio = actions.onSaveAudio,
                                                    compact = false,
                                                    modifier = readoutModifier,
                                                )
                                            } else {
                                                GbaEmuIdleDock(
                                                    state = state,
                                                    palette = palette,
                                                    actions = actions,
                                                    touchInput = profile.touchOnBottomScreen && touchInput,
                                                    compact = false,
                                                    modifier = readoutModifier,
                                                )
                                            }
                                        }
                                    } else if (state.panel.visible) {
                                        GbaEmuPeekDock(
                                            panel = state.panel,
                                            palette = palette,
                                            onExpand = actions.onExpandLookup,
                                            onResume = actions.onResumeGame,
                                            onRetry = actions.onRetryLookup,
                                            onSelectWord = actions.onSelectWord,
                                            onFocusWord = actions.onTapScreenWord,
                                            onOpenWordEntry = actions.onOpenWordEntry,
                                            onSpeak = actions.onSpeakLine,
                                            onSelectSentence = actions.onSelectSentence,
                                            onEditSentence = actions.onEditSentence,
                                            onSaveAudio = actions.onSaveAudio,
                                            compact = baseCompact,
                                            modifier = readoutModifier,
                                        )
                                    } else {
                                        GbaEmuIdleDock(
                                            state = state,
                                            palette = palette,
                                            actions = actions,
                                            touchInput = profile.touchOnBottomScreen && touchInput,
                                            compact = baseCompact,
                                            modifier = readoutModifier,
                                        )
                                    }
                                }
                            }
                            // Full-size controls during play and the peek
                            // readout. Expanding the reader lowers the deck
                            // out of the shell so the lookup panel can use
                            // that space; Resume in the panel header brings
                            // the deck back.
                            AnimatedVisibility(
                                visible = !readingMode,
                                enter = slideInVertically(
                                    animationSpec = tween(durationMillis = 280),
                                    initialOffsetY = { it },
                                ) + expandVertically(
                                    animationSpec = tween(durationMillis = 280),
                                    expandFrom = Alignment.Bottom,
                                ),
                                exit = slideOutVertically(
                                    animationSpec = tween(durationMillis = 240),
                                    targetOffsetY = { it },
                                ) + shrinkVertically(
                                    animationSpec = tween(durationMillis = 240),
                                    shrinkTowards = Alignment.Top,
                                ),
                            ) {
                                GbaEmuControlDeck(
                                    state = state,
                                    palette = palette,
                                    actions = actions,
                                    profile = profile,
                                    compact = deckCompact,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Runtime gate for the emulator's haptics setting (off = no vibrations). */
private object GbaHaptics {
    var enabled: Boolean = true
}

private fun gbaHaptic(haptics: HapticFeedback) {
    if (GbaHaptics.enabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
}

/**
 * First-run coach marks inside the handheld: four short cards explaining the
 * tap-to-scan loop, on-screen word boxes/popup, readout tabs/log and Resume.
 * Shown once over the ready shell until the user finishes or skips.
 */
@Composable
internal fun GbaEmuCoachOverlay(
    step: Int,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val total = 4
    val index = step.coerceIn(0, total - 1)
    val titleRes = when (index) {
        0 -> R.string.gba_coach_1_title
        1 -> R.string.gba_coach_2_title
        2 -> R.string.gba_coach_3_title
        else -> R.string.gba_coach_4_title
    }
    val bodyRes = when (index) {
        0 -> R.string.gba_coach_1_body
        1 -> R.string.gba_coach_2_body
        2 -> R.string.gba_coach_3_body
        else -> R.string.gba_coach_4_body
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f))
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
        contentAlignment = Alignment.Center,
    ) {
        RetroWindow(
            titleBarColor = retro.titleTeal,
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 350.dp)
                .fillMaxWidth(),
            shadow = 4.dp,
            corner = 16.dp,
            titleBar = {
                Text(
                    text = stringResource(R.string.gba_coach_title).uppercase(),
                    color = retro.titleInk,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${index + 1} / $total",
                    color = retro.titleInk.copy(alpha = 0.85f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            },
            content = {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    Text(
                        text = stringResource(titleRes),
                        color = retro.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Black,
                        lineHeight = 23.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(bodyRes),
                        color = retro.textMuted,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            repeat(total) { i ->
                                Box(
                                    Modifier
                                        .size(if (i == index) 9.dp else 7.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(if (i == index) retro.titleTeal else retro.divider),
                                )
                            }
                        }
                        RetroButton(
                            onClick = onSkip,
                            fill = retro.panelSoft,
                            corner = 10.dp,
                            elevation = 2.dp,
                            modifier = Modifier.height(38.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.gba_coach_skip),
                                color = retro.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp),
                            )
                        }
                        RetroButton(
                            onClick = onNext,
                            fill = retro.accent,
                            corner = 10.dp,
                            elevation = 2.dp,
                            modifier = Modifier.height(38.dp),
                        ) {
                            Text(
                                text = stringResource(if (index == total - 1) R.string.gba_coach_done else R.string.gba_coach_next),
                                color = retro.titleInk,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 12.dp),
                            )
                        }
                    }
                }
            },
        )
    }
}

/** Callback bundle passed to the private stage, panel and deck composables. */
private class GbaEmuActions(
    val system: ConsoleSystem,
    val onBack: () -> Unit,
    val onOpenMenu: () -> Unit,
    val onTapGame: () -> Unit,
    val onResumeGame: () -> Unit,
    val onRetryLookup: () -> Unit,
    val onCopyTranslation: () -> Unit,
    val onCopySource: () -> Unit,
    val onSelectWord: (Int) -> Unit,
    val onOpenWordEntry: (Int) -> Unit,
    val onOpenSaves: () -> Unit,
    val onOpenCheats: () -> Unit,
    val onToggleSound: () -> Unit,
    val onToggleFastForward: () -> Unit,
    val onOpenLog: () -> Unit,
    val onCloseLog: () -> Unit,
    val onSelectLogEntry: (Int) -> Unit,
    val onClearLog: () -> Unit,
    val onShareLog: () -> Unit,
    val onExpandLookup: () -> Unit,
    val onCollapseLookup: () -> Unit,
    val onTapScreenWord: (Int) -> Unit,
    val onClearScreenWord: () -> Unit,
    val onSpeakLine: () -> Unit,
    val onSelectSentence: (Int) -> Unit,
    val onEditSentence: (Int) -> Unit,
    val onSaveAudio: () -> Unit,
    val onPadDown: (GbaPadButton) -> Unit,
    val onPadUp: (GbaPadButton) -> Unit,
    val onAnalog: (GbaAnalogStick, Float, Float) -> Unit,
    val onPointer: (Float, Float, Boolean) -> Unit,
    val onToggleTouchInput: () -> Unit,
)

/** Text style built on the theme body font (HuabiFonts come through MaterialTheme). */
@Composable
private fun gbaEmuTextStyle(
    fontSize: TextUnit,
    lineHeight: TextUnit,
    fontWeight: FontWeight = FontWeight.Normal,
    letterSpacing: TextUnit = 0.sp,
): TextStyle = MaterialTheme.typography.bodyMedium.copy(
    fontSize = fontSize,
    lineHeight = lineHeight,
    fontWeight = fontWeight,
    letterSpacing = letterSpacing,
)

// ---------------------------------------------------------------------------
// Handheld stage: shell, status strip, LCD bezel and tap layer
// ---------------------------------------------------------------------------

@Composable
private fun GbaEmuStage(
    gameView: @Composable () -> Unit,
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    profile: ConsoleUiProfile,
    touchInput: Boolean,
    lcdHeightBudget: Dp,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        GbaEmuHeaderRow(state = state, palette = palette, actions = actions, profile = profile)
        GbaEmuLcdScreen(
            gameView = gameView,
            state = state,
            palette = palette,
            profile = profile,
            touchInput = touchInput,
            lcdHeightBudget = lcdHeightBudget,
            actions = actions,
        )
    }
}

/** Top strip: back, title with console badge and status line, dialogue log and game menu. */
@Composable
private fun GbaEmuHeaderRow(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    profile: ConsoleUiProfile,
    modifier: Modifier = Modifier,
) {
    val title = state.title.ifBlank { stringResource(R.string.gba_title_fallback) }
    val statusLine = when {
        state.errorMessage != null -> stringResource(R.string.gba_status_error)
        !state.ready -> stringResource(R.string.gba_status_loading)
        state.panel.visible || state.logVisible -> stringResource(R.string.gba_status_paused)
        state.fastForward -> stringResource(R.string.gba_status_fast_forward)
        else -> stringResource(R.string.gba_status_ready)
    }
    val ledOn = state.ready && state.errorMessage == null
    val backLabel = stringResource(R.string.retro_support_back)
    val logLabel = stringResource(R.string.gba_log_title)
    val menuLabel = stringResource(R.string.gba_menu)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GbaEmuChromeButton(
            description = backLabel,
            palette = palette,
            onTap = actions.onBack,
        ) { tint ->
            Icon(
                painter = painterResource(R.drawable.ic_arrow_back),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(5.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = gbaEmuTextStyle(13.5.sp, 16.sp, FontWeight.ExtraBold),
                color = palette.shellText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (ledOn) palette.led else palette.shellTextMuted.copy(alpha = 0.5f)),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = statusLine,
                    style = gbaEmuTextStyle(10.5.sp, 13.sp, FontWeight.Bold),
                    color = palette.shellTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(5.dp))
                GbaEmuConsoleChip(system = profile.system, palette = palette)
            }
        }
        Spacer(Modifier.width(4.dp))
        // Dialogue log: one tap opens every scanned line for rereading.
        Box {
            GbaEmuChromeButton(
                description = logLabel,
                palette = palette,
                onTap = actions.onOpenLog,
            ) { tint ->
                Icon(
                    painter = painterResource(R.drawable.ic_history),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (state.dialogLog.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(palette.led)
                        .border(1.5.dp, palette.ink, CircleShape),
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        GbaEmuChromeButton(
            description = menuLabel,
            palette = palette,
            onTap = actions.onOpenMenu,
        ) { tint ->
            GbaEmuMenuGlyph(color = tint, modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * LCD bezel with the profile-shaped game frame, glass overlay and tap layer.
 * The frame is sized from [ConsoleUiProfile.lcdAspect] inside the available
 * width and [lcdHeightBudget], so PSP stays wide, NES/SNES/PS1 stay 4:3, GB is
 * 10:9 and NDS/3DS stack two tall screens. Dual-screen frames draw a hinge seam
 * and a Touch input switch between the screens so the bottom touchscreen can
 * be used without leaving the game.
 */
@Composable
private fun GbaEmuLcdScreen(
    gameView: @Composable () -> Unit,
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    profile: ConsoleUiProfile,
    touchInput: Boolean,
    lcdHeightBudget: Dp,
    actions: GbaEmuActions,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        // The bezel adds a 2dp border and a lip on each side, so the LCD is
        // sized against the width left inside them. On phones the width is the
        // limit; the height budget steps in for short, wide or stacked frames.
        val maxLcdWidth = maxWidth - 8.dp
        val lcdFrame = fitConsoleLcd(profile, maxLcdWidth, lcdHeightBudget)
        val lcdWidth = lcdFrame.width
        val lcdHeight = lcdFrame.height
        val bezelShape = RoundedCornerShape(profile.bezelCornerDp.dp)
        Box(
            modifier = Modifier
                .clip(bezelShape)
                .background(palette.bezel)
                .border(1.5.dp, palette.ink, bezelShape)
                .padding(profile.bezelLipDp.dp),
        ) {
            val lcdShape = RoundedCornerShape(profile.lcdCornerDp.dp)
            Box(
                modifier = Modifier
                    .size(width = lcdWidth, height = lcdHeight)
                    .clip(lcdShape)
                    .background(Color.Black),
            ) {
                gameView()
                GbaEmuSelectionGlow(
                    panel = state.panel,
                    palette = palette,
                    modifier = Modifier.matchParentSize(),
                )
                if (profile.dualScreen) {
                    GbaEmuDualScreenOverlay(
                        palette = palette,
                        touchInput = touchInput,
                        topFraction = profile.topScreenFraction,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                GbaEmuLcdGlass(
                    palette = palette,
                    modifier = Modifier.matchParentSize(),
                )
                // Lookup pauses never dim or cover the game: the reader
                // wants the Japanese/Chinese line on screen visible next
                // to its translation, and a tap there re-scans. Only a
                // failed emulator gets the dark error veil.
                val failed = state.errorMessage != null
                if (failed) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(Color.Black.copy(alpha = 0.48f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        GbaEmuLcdBadge(
                            text = stringResource(R.string.gba_status_error),
                            palette = palette,
                            error = true,
                        )
                    }
                }
                // Transparent tap layer above the game view. While word boxes
                // are showing, a tap on a box focuses that word (and tapping
                // the focused box again opens its full details); a tap on
                // empty screen first dismisses the popup, then rescans. This
                // mirrors the normal OCR overlay's on-screen word boxes.
                //
                // Dual-screen consoles with Touch input on route touches that
                // start on the bottom half to onPointer instead (down, drag
                // and up keep the same pointer id), so a touchscreen drag
                // never fires a lookup. Everything else stays an OCR tap.
                val panel = state.panel
                val boxesActive = panel.visible && !panel.expanded && !panel.loading &&
                    panel.error == null && panel.words.any { it.box != null }
                val currentWords by rememberUpdatedState(panel.words)
                val currentSelected by rememberUpdatedState(panel.selectedWordId)
                val currentBoxes by rememberUpdatedState(boxesActive)
                val tapOutcome = GbaEmulatorUiLogic.gameTapOutcome(state)
                val currentTapOutcome by rememberUpdatedState(tapOutcome)
                val currentOnTapGame by rememberUpdatedState(actions.onTapGame)
                val currentOnTapWord by rememberUpdatedState(actions.onTapScreenWord)
                val currentOnSelectWord by rememberUpdatedState(actions.onSelectWord)
                val currentOnClearWord by rememberUpdatedState(actions.onClearScreenWord)
                val currentOnPointer by rememberUpdatedState(actions.onPointer)
                val touchLive = profile.touchOnBottomScreen && touchInput &&
                    GbaEmulatorUiLogic.controlsLookEnabled(state)
                val currentTouchLive by rememberUpdatedState(touchLive)
                val currentTouchTop by rememberUpdatedState(profile.topScreenFraction)
                val haptics = LocalHapticFeedback.current
                val scanLabel = stringResource(R.string.gba_status_ready)
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .semantics {
                            role = Role.Button
                            contentDescription = scanLabel
                            onClick(label = scanLabel) {
                                if (currentTapOutcome == GbaGameTapOutcome.LOOKUP) {
                                    currentOnTapGame()
                                    true
                                } else {
                                    false
                                }
                            }
                        }
                        .pointerInput(profile.touchOnBottomScreen, touchInput) {
                            val slop = viewConfiguration.touchSlop
                            fun handleScanTap(nx: Float, ny: Float) {
                                if (currentBoxes) {
                                    val hit = GbaEmulatorUiLogic.hitTestWord(currentWords, nx, ny)
                                    if (hit != null) {
                                        if (hit == currentSelected) currentOnSelectWord(hit)
                                        else currentOnTapWord(hit)
                                        return
                                    }
                                    if (currentSelected != null) {
                                        currentOnClearWord()
                                        return
                                    }
                                }
                                if (currentTapOutcome == GbaGameTapOutcome.LOOKUP) currentOnTapGame()
                            }
                            awaitPointerEventScope {
                                val width = size.width.toFloat().coerceAtLeast(1f)
                                val height = size.height.toFloat().coerceAtLeast(1f)
                                val touchTop = currentTouchTop
                                var touchId: PointerId? = null
                                var lastTouchX = 0f
                                var lastTouchY = 0f
                                var tapId: PointerId? = null
                                var tapDown = Offset.Zero
                                var tapMoved = false
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        for (change in event.changes) {
                                            val id = change.id
                                            if (id == touchId) {
                                                change.consume()
                                                val nx = (change.position.x / width).coerceIn(0f, 1f)
                                                val ny = (change.position.y / height).coerceIn(0f, 1f)
                                                lastTouchX = nx
                                                lastTouchY = ny
                                                if (change.pressed) {
                                                    currentOnPointer(nx, ny, true)
                                                } else {
                                                    touchId = null
                                                    currentOnPointer(nx, ny, false)
                                                }
                                                continue
                                            }
                                            if (id == tapId) {
                                                change.consume()
                                                if (change.pressed) {
                                                    if ((change.position - tapDown).getDistance() > slop) {
                                                        tapMoved = true
                                                    }
                                                } else {
                                                    tapId = null
                                                    val inside = change.position.x >= 0f &&
                                                        change.position.x <= width &&
                                                        change.position.y >= 0f &&
                                                        change.position.y <= height
                                                    if (!tapMoved && inside) {
                                                        handleScanTap(
                                                            (change.position.x / width).coerceIn(0f, 1f),
                                                            (change.position.y / height).coerceIn(0f, 1f),
                                                        )
                                                    }
                                                }
                                                continue
                                            }
                                            if (change.changedToDown()) {
                                                val ny = (change.position.y / height).coerceIn(0f, 1f)
                                                if (currentTouchLive && ny >= touchTop) {
                                                    touchId = id
                                                    change.consume()
                                                    val nx = (change.position.x / width).coerceIn(0f, 1f)
                                                    lastTouchX = nx
                                                    lastTouchY = ny
                                                    gbaHaptic(haptics)
                                                    currentOnPointer(nx, ny, true)
                                                } else if (tapId == null) {
                                                    tapId = id
                                                    tapDown = change.position
                                                    tapMoved = false
                                                    change.consume()
                                                }
                                            }
                                        }
                                    }
                                } finally {
                                    if (touchId != null) {
                                        touchId = null
                                        currentOnPointer(lastTouchX, lastTouchY, false)
                                    }
                                    tapId = null
                                }
                            }
                        },
                )
                val focused = if (boxesActive) {
                    GbaEmulatorUiLogic.selectedWord(panel.words, panel.selectedWordId)
                } else null
                if (focused != null && focused.box != null) {
                    GbaEmuScreenWordPopup(
                        panel = panel,
                        selected = focused,
                        palette = palette,
                        onDismiss = actions.onClearScreenWord,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                // The touch switch only matters while the game is live; while
                // the lookup panel or a word popup is open it would cover the
                // screen content and popup text.
                if (profile.touchOnBottomScreen && !panel.visible) {
                    GbaEmuTouchToggleChip(
                        palette = palette,
                        touchInput = touchInput,
                        onToggle = actions.onToggleTouchInput,
                        maxWidth = (lcdWidth - 10.dp).coerceAtLeast(56.dp),
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
        }
    }
}

/** Small console badge chip shown beside the game status line. */
@Composable
private fun GbaEmuConsoleChip(
    system: ConsoleSystem,
    palette: GbaControlPalette,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(consoleSystemBadgeRes(system))
    val shape = RoundedCornerShape(5.dp)
    Text(
        text = label,
        style = gbaEmuTextStyle(8.5.sp, 10.sp, FontWeight.Black, 1.0.sp),
        color = palette.lcdInk,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .clip(shape)
            .background(palette.ink.copy(alpha = 0.36f))
            .border(1.dp, palette.shellTextMuted.copy(alpha = 0.6f), shape)
            .padding(horizontal = 5.dp, vertical = 1.5.dp),
    )
}

/**
 * Hinge seam between the two screens of a clamshell frame, plus an accent
 * outline around the bottom half while Touch input is on so the active
 * touchscreen area is obvious at a glance.
 */
@Composable
private fun GbaEmuDualScreenOverlay(
    palette: GbaControlPalette,
    touchInput: Boolean,
    topFraction: Float,
    modifier: Modifier = Modifier,
) {
    val ink = palette.ink
    val gloss = palette.gloss
    val accent = palette.screenAccent
    Canvas(modifier) {
        val foldY = size.height * topFraction
        val seam = 3.dp.toPx()
        drawRect(
            color = ink.copy(alpha = 0.92f),
            topLeft = Offset(0f, foldY - seam / 2f),
            size = Size(size.width, seam),
        )
        drawLine(
            color = gloss,
            start = Offset(0f, foldY + seam / 2f + 0.8.dp.toPx()),
            end = Offset(size.width, foldY + seam / 2f + 0.8.dp.toPx()),
            strokeWidth = 1.dp.toPx(),
        )
        if (touchInput) {
            val inset = 2.5.dp.toPx()
            val top = foldY + inset
            val height = size.height - top - inset
            if (height > 0f) {
                drawRoundRect(
                    color = accent.copy(alpha = 0.92f),
                    topLeft = Offset(inset, top),
                    size = Size(size.width - inset * 2f, height),
                    cornerRadius = CornerRadius(5.dp.toPx()),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }
    }
}

/**
 * Touch input switch that sits on the hinge of dual-screen frames. Off is the
 * default (taps anywhere read text); on turns the bottom half into a
 * touchscreen routed to onPointer. Large invisible hit padding keeps the
 * switch comfortable to hit without covering game pixels.
 */
@Composable
private fun GbaEmuTouchToggleChip(
    palette: GbaControlPalette,
    touchInput: Boolean,
    onToggle: () -> Unit,
    maxWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.console_touch_input)
    val stateText = stringResource(if (touchInput) R.string.console_toggle_on else R.string.console_toggle_off)
    val hint = stringResource(R.string.console_touch_hint)
    val shape = RoundedCornerShape(50)
    val fill = if (touchInput) palette.quickActive else palette.bezel
    val ink = if (touchInput) palette.quickActiveInk else palette.lcdInk
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box(
        modifier = modifier
            .widthIn(max = maxWidth)
            .toggleable(
                value = touchInput,
                interactionSource = interaction,
                indication = null,
                role = Role.Switch,
                onValueChange = { onToggle() },
            )
            .semantics { contentDescription = "$label. $hint" }
            .padding(vertical = 6.dp, horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(shape)
                .background(fill.copy(alpha = if (touchInput) 1f else 0.94f))
                .border(
                    width = 1.5.dp,
                    color = if (touchInput) palette.ink else palette.lcdInk.copy(alpha = 0.72f),
                    shape = shape,
                )
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (touchInput) ink else ink.copy(alpha = 0.55f)),
            )
            Text(
                text = label,
                style = gbaEmuTextStyle(10.sp, 13.sp, FontWeight.ExtraBold),
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                text = stateText,
                style = gbaEmuTextStyle(9.sp, 12.sp, FontWeight.Black),
                color = ink.copy(alpha = 0.86f),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

// Switch-style console for tablets and wide windows
// ---------------------------------------------------------------------------

@Composable
private fun GbaEmuSwitchConsole(
    gameView: @Composable () -> Unit,
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    profile: ConsoleUiProfile,
    touchInput: Boolean,
    readingMode: Boolean,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val stacked = maxWidth < maxHeight
        val wingWidth = (maxWidth * 0.195f).coerceIn(146.dp, 224.dp)
        // Portrait tablet: the LCD spans the shell width like on a phone and
        // stays at the same call site across modes so the video surface is
        // never re-parented while the reader opens and closes.
        val stackedLcdBudget = (maxHeight * 0.46f).coerceAtLeast(120.dp)
        Column(Modifier.fillMaxSize()) {
            GbaEmuHeaderRow(state = state, palette = palette, actions = actions, profile = profile)
            if (stacked) {
                GbaEmuLcdScreen(
                    gameView = gameView,
                    state = state,
                    palette = palette,
                    profile = profile,
                    touchInput = touchInput,
                    lcdHeightBudget = stackedLcdBudget,
                    actions = actions,
                )
                Spacer(Modifier.height(4.dp))
                GbaEmuSwitchWingRow(
                    gameView = gameView,
                    state = state,
                    palette = palette,
                    actions = actions,
                    profile = profile,
                    touchInput = touchInput,
                    readingMode = readingMode,
                    wingWidth = wingWidth,
                    showLcdInCenter = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
            } else {
                GbaEmuSwitchWingRow(
                    gameView = gameView,
                    state = state,
                    palette = palette,
                    actions = actions,
                    profile = profile,
                    touchInput = touchInput,
                    readingMode = readingMode,
                    wingWidth = wingWidth,
                    showLcdInCenter = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
            }
        }
    }
}

/** Left wing, centre column and right wing in one row. */
@Composable
private fun GbaEmuSwitchWingRow(
    gameView: @Composable () -> Unit,
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    profile: ConsoleUiProfile,
    touchInput: Boolean,
    readingMode: Boolean,
    wingWidth: Dp,
    showLcdInCenter: Boolean,
    modifier: Modifier = Modifier,
) {
    val keyWidth = (wingWidth - 24.dp).coerceAtLeast(80.dp)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .width(wingWidth)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            val metrics = consoleLeftWingMetrics(profile, keyWidth, maxHeight)
            GbaEmuSwitchLeftWing(
                state = state,
                palette = palette,
                actions = actions,
                profile = profile,
                wingWidth = wingWidth,
                metrics = metrics,
            )
        }
        GbaEmuSwitchCenter(
            gameView = gameView,
            state = state,
            palette = palette,
            actions = actions,
            profile = profile,
            touchInput = touchInput,
            readingMode = readingMode,
            showLcd = showLcdInCenter,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        )
        BoxWithConstraints(
            modifier = Modifier
                .width(wingWidth)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            val metrics = consoleRightWingMetrics(profile, keyWidth, maxHeight)
            GbaEmuSwitchRightWing(
                state = state,
                palette = palette,
                actions = actions,
                profile = profile,
                wingWidth = wingWidth,
                metrics = metrics,
            )
        }
    }
}

/**
 * Centre column of the console. In landscape it holds the LCD on top and
 * then either the readout card (idle, peek) or the lookup / log panel
 * (reading). In portrait the LCD moves above the wing row and this column
 * holds the readout card between the wings, or the reader beside them. The
 * utility keys live on the wings so the column keeps its full width for the
 * screen and the translation beneath it.
 */
@Composable
private fun GbaEmuSwitchCenter(
    gameView: @Composable () -> Unit,
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    profile: ConsoleUiProfile,
    touchInput: Boolean,
    readingMode: Boolean,
    showLcd: Boolean,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        // The LCD call site must stay the same across idle, peek and reading
        // modes: moving the game view to another slot would drop its surface
        // and leave a paused game black until the next frame is drawn.
        val lcdHeightBudget = if (readingMode) {
            (maxHeight * 0.45f).coerceAtLeast(96.dp)
        } else {
            // LCD, readout card and utility keys share the centre column
            // under the header; keep their room before sizing the LCD.
            (maxHeight - 120.dp).coerceAtLeast(96.dp)
        }
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (readingMode) Arrangement.Top else Arrangement.Center,
        ) {
            if (showLcd) {
                GbaEmuLcdScreen(
                    gameView = gameView,
                    state = state,
                    palette = palette,
                    profile = profile,
                    touchInput = touchInput,
                    lcdHeightBudget = lcdHeightBudget,
                    actions = actions,
                )
            }
            if (readingMode) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                ) {
                    if (state.logVisible && state.errorMessage == null) {
                        GbaEmuLogPanel(
                            entries = state.dialogLog,
                            actions = actions,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        GbaEmuInfoPanel(
                            state = state,
                            actions = actions,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            } else {
                if (showLcd) Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp),
                ) {
                    if (state.panel.visible) {
                        GbaEmuPeekDock(
                            panel = state.panel,
                            palette = palette,
                            onExpand = actions.onExpandLookup,
                            onResume = actions.onResumeGame,
                            onRetry = actions.onRetryLookup,
                            onSelectWord = actions.onSelectWord,
                            onFocusWord = actions.onTapScreenWord,
                            onOpenWordEntry = actions.onOpenWordEntry,
                            onSpeak = actions.onSpeakLine,
                            onSelectSentence = actions.onSelectSentence,
                            onEditSentence = actions.onEditSentence,
                            onSaveAudio = actions.onSaveAudio,
                            compact = false,
                            spacious = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        GbaEmuIdleDock(
                            state = state,
                            palette = palette,
                            actions = actions,
                            compact = false,
                            touchInput = profile.touchOnBottomScreen && touchInput,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Two utility keys in one wing: Saves and Cheats on the left wing, the
 * Sound and Fast-forward toggles on the right wing. They used to sit under
 * the LCD, where they crowded the readout; on the wings they keep the centre
 * column for the game screen and its translation.
 */
@Composable
private fun GbaEmuQuickPair(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    onLeft: Boolean,
    modifier: Modifier = Modifier,
    keyHeight: Dp = 50.dp,
) {
    val deckEnabled = GbaEmulatorUiLogic.controlsLookEnabled(state)
    val deckAlpha by animateFloatAsState(
        targetValue = if (deckEnabled) 1f else 0.78f,
        label = "gbaEmuQuickPairAlpha",
    )
    Row(
        modifier = modifier
            .height(keyHeight)
            .alpha(deckAlpha),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onLeft) {
            GbaEmuQuickKey(
                label = stringResource(R.string.gba_pad_saves),
                glyph = GbaEmuGlyph.SAVES,
                active = false,
                enabled = deckEnabled,
                palette = palette,
                onTap = actions.onOpenSaves,
                contentDescription = stringResource(R.string.gba_pad_cd_saves),
                modifier = Modifier
                    .weight(1f)
                    .height(keyHeight),
            )
            if (GbaCheatCodes.supportsCheats(actions.system)) {
                GbaEmuQuickKey(
                    label = stringResource(R.string.gba_pad_cheats),
                    glyph = GbaEmuGlyph.CHEATS,
                    active = false,
                    enabled = deckEnabled,
                    palette = palette,
                    onTap = actions.onOpenCheats,
                    contentDescription = stringResource(R.string.gba_pad_cd_cheats),
                    modifier = Modifier
                        .weight(1f)
                        .height(keyHeight),
                )
            }
        } else {
            GbaEmuQuickKey(
                label = stringResource(R.string.gba_pad_sound),
                glyph = if (state.soundOn) GbaEmuGlyph.SOUND_ON else GbaEmuGlyph.SOUND_OFF,
                active = state.soundOn,
                enabled = deckEnabled,
                checked = state.soundOn,
                palette = palette,
                onTap = actions.onToggleSound,
                contentDescription = stringResource(
                    if (state.soundOn) R.string.gba_pad_cd_sound_on else R.string.gba_pad_cd_sound_off,
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(keyHeight),
            )
            GbaEmuQuickKey(
                label = stringResource(R.string.gba_pad_fast),
                glyph = GbaEmuGlyph.FAST_FORWARD,
                active = state.fastForward,
                enabled = deckEnabled,
                checked = state.fastForward,
                palette = palette,
                onTap = actions.onToggleFastForward,
                contentDescription = stringResource(
                    if (state.fastForward) R.string.gba_pad_cd_fast_on else R.string.gba_pad_cd_fast_off,
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(keyHeight),
            )
        }
    }
}

@Composable
private fun consoleShoulderLabel(label: ConsoleShoulderLabel): String = stringResource(
    when (label) {
        ConsoleShoulderLabel.L -> R.string.gba_pad_btn_l
        ConsoleShoulderLabel.R -> R.string.gba_pad_btn_r
        ConsoleShoulderLabel.L1 -> R.string.console_pad_btn_l1
        ConsoleShoulderLabel.L2 -> R.string.console_pad_btn_l2
        ConsoleShoulderLabel.R1 -> R.string.console_pad_btn_r1
        ConsoleShoulderLabel.R2 -> R.string.console_pad_btn_r2
        ConsoleShoulderLabel.ZL -> R.string.console_pad_btn_zl
        ConsoleShoulderLabel.ZR -> R.string.console_pad_btn_zr
    },
)

@Composable
private fun consoleShoulderDescription(label: ConsoleShoulderLabel): String = stringResource(
    when (label) {
        ConsoleShoulderLabel.L -> R.string.gba_pad_cd_l
        ConsoleShoulderLabel.R -> R.string.gba_pad_cd_r
        ConsoleShoulderLabel.L1 -> R.string.console_pad_cd_l1
        ConsoleShoulderLabel.L2 -> R.string.console_pad_cd_l2
        ConsoleShoulderLabel.R1 -> R.string.console_pad_cd_r1
        ConsoleShoulderLabel.R2 -> R.string.console_pad_cd_r2
        ConsoleShoulderLabel.ZL -> R.string.console_pad_cd_zl
        ConsoleShoulderLabel.ZR -> R.string.console_pad_cd_zr
    },
)

/**
 * One wing's shoulder keys. A single key fills the wing width like the GBA L/R
 * pill; two keys (PS1 L2/L1, 3DS ZL/L and R/ZR) share the width evenly.
 * Returns the column to place inside a [GbaEmuSwitchWingFrame].
 */
@Composable
private fun GbaEmuSwitchShoulderRow(
    keys: List<ConsoleShoulderKey>,
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    keyWidth: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.width(keyWidth),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        keys.forEach { key ->
            GbaEmuRectHoldKey(
                button = key.button,
                label = consoleShoulderLabel(key.label),
                description = consoleShoulderDescription(key.label),
                fill = palette.shoulder,
                pressedFill = palette.shoulderPressed,
                ink = palette.shoulderInk,
                palette = palette,
                corner = 17.dp,
                depth = 3.dp,
                fontSize = if (keys.size > 1) 13.sp else 16.sp,
                lineHeight = 18.sp,
                letterSpacing = if (keys.size > 1) 1.sp else 1.5.sp,
                outcome = GbaEmulatorUiLogic.padPressOutcome(state, key.button),
                onPadDown = actions.onPadDown,
                onPadUp = actions.onPadUp,
                onResumeGame = actions.onResumeGame,
                modifier = Modifier
                    .weight(1f)
                    .height(height),
            )
        }
    }
}

/** Left wing: shoulder keys, D-pad, optional analog stick, Start/Select and the Saves/Cheats pair. */
@Composable
private fun GbaEmuSwitchLeftWing(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    profile: ConsoleUiProfile,
    wingWidth: Dp,
    metrics: ConsoleWingMetrics,
    modifier: Modifier = Modifier,
) {
    val keyWidth = (wingWidth - 24.dp).coerceAtLeast(80.dp)
    val pillWidth = ((keyWidth - 8.dp) / 2).coerceAtLeast(40.dp)
    val pillFont = if (pillWidth < 68.dp) 9.sp else 10.5.sp
    GbaEmuSwitchWingFrame(
        palette = palette,
        metrics = metrics,
        modifier = modifier.width(wingWidth),
    ) {
        if (profile.leftShoulders.isNotEmpty()) {
            GbaEmuSwitchShoulderRow(
                keys = profile.leftShoulders,
                state = state,
                palette = palette,
                actions = actions,
                keyWidth = keyWidth,
                height = metrics.shoulderHeight,
            )
            Spacer(Modifier.height(metrics.spacer))
        }
        GbaEmuDPad(
            state = state,
            palette = palette,
            padSize = metrics.padSize,
            onPadDown = actions.onPadDown,
            onPadUp = actions.onPadUp,
            onResumeGame = actions.onResumeGame,
        )
        Spacer(Modifier.height(metrics.spacer))
        if (profile.hasAnalog) {
            GbaEmuAnalogStick(
                stick = GbaAnalogStick.LEFT,
                state = state,
                palette = palette,
                profile = profile,
                diameter = metrics.analogSize,
                onAnalog = actions.onAnalog,
            )
            Spacer(Modifier.height(metrics.spacer))
        }
        Row(
            modifier = Modifier.width(keyWidth),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GbaEmuRectHoldKey(
                button = GbaPadButton.SELECT,
                label = stringResource(R.string.gba_pad_btn_select),
                description = stringResource(R.string.gba_pad_cd_select),
                fill = palette.pill,
                pressedFill = palette.pillPressed,
                ink = palette.pillInk,
                palette = palette,
                corner = 24.dp,
                depth = 3.dp,
                fontSize = pillFont,
                lineHeight = 14.sp,
                letterSpacing = 0.8.sp,
                outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.SELECT),
                onPadDown = actions.onPadDown,
                onPadUp = actions.onPadUp,
                onResumeGame = actions.onResumeGame,
                modifier = Modifier
                    .weight(1f)
                    .height(metrics.pillHeight),
            )
            GbaEmuRectHoldKey(
                button = GbaPadButton.START,
                label = stringResource(R.string.gba_pad_btn_start),
                description = stringResource(R.string.gba_pad_cd_start),
                fill = palette.pill,
                pressedFill = palette.pillPressed,
                ink = palette.pillInk,
                palette = palette,
                corner = 24.dp,
                depth = 3.dp,
                fontSize = pillFont,
                lineHeight = 14.sp,
                letterSpacing = 0.8.sp,
                outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.START),
                onPadDown = actions.onPadDown,
                onPadUp = actions.onPadUp,
                onResumeGame = actions.onResumeGame,
                modifier = Modifier
                    .weight(1f)
                    .height(metrics.pillHeight),
            )
        }
        Spacer(Modifier.height(metrics.smallSpacer))
        GbaEmuQuickPair(
            state = state,
            palette = palette,
            actions = actions,
            onLeft = true,
            keyHeight = metrics.quickHeight,
            modifier = Modifier.width(keyWidth),
        )
    }
}

/** Right wing: shoulder keys, face cluster, Look up key and the Sound / Fast toggles. */
@Composable
private fun GbaEmuSwitchRightWing(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    profile: ConsoleUiProfile,
    wingWidth: Dp,
    metrics: ConsoleWingMetrics,
    modifier: Modifier = Modifier,
) {
    val keyWidth = (wingWidth - 24.dp).coerceAtLeast(80.dp)
    val clusterSize = metrics.clusterSize
    val faceDiameter = if (profile.faceLayout == ConsoleFaceLayout.AB) {
        (clusterSize * 0.42f).coerceIn(44.dp, 86.dp)
    } else {
        (clusterSize * 0.36f).coerceIn(40.dp, 76.dp)
    }
    val lookUpWidth = (clusterSize * 0.64f).coerceAtLeast(72.dp)
    GbaEmuSwitchWingFrame(
        palette = palette,
        metrics = metrics,
        modifier = modifier.width(wingWidth),
    ) {
        if (profile.rightShoulders.isNotEmpty()) {
            GbaEmuSwitchShoulderRow(
                keys = profile.rightShoulders,
                state = state,
                palette = palette,
                actions = actions,
                keyWidth = keyWidth,
                height = metrics.shoulderHeight,
            )
            Spacer(Modifier.height(metrics.spacer))
        }
        GbaEmuFaceCluster(
            state = state,
            palette = palette,
            profile = profile,
            clusterSize = clusterSize,
            buttonDiameter = faceDiameter,
            onPadDown = actions.onPadDown,
            onPadUp = actions.onPadUp,
            onResumeGame = actions.onResumeGame,
        )
        Spacer(Modifier.height(metrics.spacer))
        GbaEmuLookUpPill(
            state = state,
            palette = palette,
            onTapGame = actions.onTapGame,
            modifier = Modifier
                .width(lookUpWidth)
                .height(metrics.lookUpHeight),
        )
        Spacer(Modifier.height(metrics.smallSpacer))
        GbaEmuQuickPair(
            state = state,
            palette = palette,
            actions = actions,
            onLeft = false,
            keyHeight = metrics.quickHeight,
            modifier = Modifier.width(keyWidth),
        )
    }
}

/** Recessed controller panel that holds one wing's keys. */
@Composable
private fun GbaEmuSwitchWingFrame(
    palette: GbaControlPalette,
    metrics: ConsoleWingMetrics,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.shellDeep.copy(alpha = 0.34f))
            .border(1.5.dp, palette.ink.copy(alpha = 0.55f), shape)
            .padding(horizontal = 8.dp, vertical = metrics.frameVerticalPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        content = content,
    )
}

/**
 * Glowing selection over the emulated screen: a soft accent halo around the
 * row (line) and a tighter, brighter halo around the tapped word's cell. The
 * boxes are normalized to the scanned frame and drawn over the live LCD, so
 * the highlight sits exactly where the reader read the text.
 */
@Composable
private fun GbaEmuSelectionGlow(
    panel: GbaLookupPanelState,
    palette: GbaControlPalette,
    modifier: Modifier = Modifier,
) {
    val showAll = panel.visible && !panel.expanded && !panel.loading &&
        panel.error == null && panel.words.any { it.box != null }
    val selected = GbaEmulatorUiLogic.selectedWord(panel.words, panel.selectedWordId)
    if (!showAll && selected == null) return
    val accent = palette.screenAccent
    val ink = palette.ink
    val sentenceColor = palette.faceY
    val activeSentence = GbaSentenceSplitter.activeSentence(panel)
    val activeSentences = panel.sentences.size > 1 && activeSentence != null
    val activeTokenIds = if (activeSentences) activeSentence!!.tokenIds else emptySet()
    Canvas(modifier) {
        fun rr(b: GbaTextAnalyzer.NormBox, pad: Float = 0f): androidx.compose.ui.geometry.Rect? {
            val l = b.left.coerceIn(0f, 1f) * size.width - pad
            val t = b.top.coerceIn(0f, 1f) * size.height - pad
            val r = b.right.coerceIn(0f, 1f) * size.width + pad
            val bo = b.bottom.coerceIn(0f, 1f) * size.height + pad
            if (r <= l || bo <= t) return null
            return androidx.compose.ui.geometry.Rect(l, t, r, bo)
        }
        fun halo(rect: androidx.compose.ui.geometry.Rect, radius: Float, strength: Float) {
            val padded = rect.inflate(2.4.dp.toPx())
            val topLeft = Offset(padded.left, padded.top)
            val sz = Size(padded.width, padded.height)
            drawRoundRect(color = accent.copy(alpha = 0.10f * strength), topLeft = topLeft, size = sz,
                cornerRadius = CornerRadius(radius), style = androidx.compose.ui.graphics.drawscope.Fill)
            drawRoundRect(color = accent.copy(alpha = 0.22f * strength), topLeft = topLeft, size = sz,
                cornerRadius = CornerRadius(radius), style = Stroke(width = 5.5.dp.toPx()))
            drawRoundRect(color = accent.copy(alpha = 0.48f * strength), topLeft = topLeft, size = sz,
                cornerRadius = CornerRadius(radius), style = Stroke(width = 2.8.dp.toPx()))
            drawRoundRect(color = Color.White.copy(alpha = 0.82f * strength), topLeft = topLeft, size = sz,
                cornerRadius = CornerRadius(radius), style = Stroke(width = 1.1.dp.toPx()))
        }
        // The selected line glows under every word box, like the OCR overlay.
        selected?.let { sel ->
            val line = sel.lineBox ?: sel.box
            if (line != null) {
                val lineColor = if (activeSentences && sel.id in activeTokenIds) sentenceColor else accent
                val padded = rr(line, 1.dp.toPx())
                if (padded != null) {
                    val p2 = padded.inflate(2.4.dp.toPx())
                    val topLeft = Offset(p2.left, p2.top)
                    val sz = Size(p2.width, p2.height)
                    val radius = 5.dp.toPx()
                    drawRoundRect(color = lineColor.copy(alpha = 0.12f), topLeft = topLeft, size = sz,
                        cornerRadius = CornerRadius(radius))
                    drawRoundRect(color = lineColor.copy(alpha = 0.28f), topLeft = topLeft, size = sz,
                        cornerRadius = CornerRadius(radius), style = Stroke(width = 5.5.dp.toPx()))
                    drawRoundRect(color = lineColor.copy(alpha = 0.62f), topLeft = topLeft, size = sz,
                        cornerRadius = CornerRadius(radius), style = Stroke(width = 2.8.dp.toPx()))
                    drawRoundRect(color = Color.White.copy(alpha = 0.82f), topLeft = topLeft, size = sz,
                        cornerRadius = CornerRadius(radius), style = Stroke(width = 1.1.dp.toPx()))
                }
            }
        }
        if (showAll) {
            // Every recognized word gets a tappable box: dark under-stroke
            // keeps it legible on bright and dark game art, matcha line on top.
            panel.words.forEach { word ->
                val box = word.box ?: return@forEach
                val isSelected = word.id == panel.selectedWordId
                val inActiveSentence = word.id in activeTokenIds
                val boxColor = if (inActiveSentence) sentenceColor else accent
                val rect = rr(box, if (isSelected || inActiveSentence) 1.2.dp.toPx() else 0.5.dp.toPx())
                    ?: return@forEach
                val radius = CornerRadius(4.dp.toPx())
                if (isSelected) {
                    drawRoundRect(color = boxColor.copy(alpha = 0.24f), topLeft = rect.topLeft,
                        size = rect.size, cornerRadius = radius)
                } else if (inActiveSentence) {
                    drawRoundRect(color = boxColor.copy(alpha = 0.14f), topLeft = rect.topLeft,
                        size = rect.size, cornerRadius = radius)
                } else {
                    drawRoundRect(color = boxColor.copy(alpha = 0.06f), topLeft = rect.topLeft,
                        size = rect.size, cornerRadius = radius)
                }
                drawRoundRect(color = ink.copy(alpha = if (isSelected || inActiveSentence) 0.80f else 0.55f),
                    topLeft = rect.topLeft, size = rect.size, cornerRadius = radius,
                    style = Stroke(width = if (isSelected) 3.2.dp.toPx() else if (inActiveSentence) 2.5.dp.toPx() else 2.2.dp.toPx()))
                drawRoundRect(color = boxColor.copy(alpha = if (isSelected) 1f else if (inActiveSentence) 0.98f else 0.80f),
                    topLeft = rect.topLeft, size = rect.size, cornerRadius = radius,
                    style = Stroke(width = if (isSelected) 2.0.dp.toPx() else if (inActiveSentence) 1.8.dp.toPx() else 1.2.dp.toPx()))
            }
        }
        if (selected != null) {
            selected.box?.let { rr(it, 1.dp.toPx())?.let { r -> halo(r, 4.dp.toPx(), 1f) } }
        }
    }
}

/**
 * Compact word-info card anchored on the tapped word inside the LCD, the
 * GBA counterpart of the OCR overlay's word popup. Tapping the card opens
 * the full entry; the small close button (or tapping empty screen) dismisses.
 */
@Composable
private fun GbaEmuScreenWordPopup(
    panel: GbaLookupPanelState,
    selected: GbaWordChip,
    palette: GbaControlPalette,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val box = selected.box ?: return
    BoxWithConstraints(modifier) {
        val lcdW = maxWidth
        val lcdH = maxHeight
        val density = LocalDensity.current
        val cardW = maxOf(148.dp, minOf(lcdW * 0.62f, 236.dp))
        val cardShape = RoundedCornerShape(10.dp)
        val centerX = lcdW * ((box.left + box.right) / 2f)
        val x = (centerX - cardW / 2f).coerceIn(3.dp, (lcdW - cardW - 3.dp).coerceAtLeast(3.dp))
        // Choose the side with more room so the card never clips off the LCD;
        // the card is clamped inside the screen and scrolls if its content is
        // taller than the space beside the word.
        val spaceBelow = lcdH * (1f - box.bottom) - 5.dp
        val spaceAbove = lcdH * box.top - 5.dp
        val below = spaceBelow >= spaceAbove
        val chosenSpace = if (below) spaceBelow else spaceAbove
        val maxCardH = minOf(lcdH - 6.dp, maxOf(chosenSpace, 96.dp)).coerceAtLeast(72.dp)
        var cardHeightPx by remember(selected.id) { mutableStateOf(0) }
        val cardHeightDp = with(density) { cardHeightPx.toDp() }
        val desiredY = if (below) lcdH * box.bottom + 3.dp else lcdH * box.top - cardHeightDp - 3.dp
        val cardY = if (cardHeightPx == 0) {
            if (below) (lcdH * box.bottom + 3.dp).coerceAtMost(lcdH - maxCardH - 2.dp) else (lcdH * box.top - 3.dp - 100.dp)
        } else {
            desiredY.coerceIn(2.dp, (lcdH - cardHeightDp - 2.dp).coerceAtLeast(2.dp))
        }
        val defText = when {
            selected.loading -> stringResource(R.string.gba_definition_loading)
            !selected.definition.isNullOrBlank() -> selected.definition
            selected.lookupForm.isNotBlank() && selected.lookupForm != selected.surface -> selected.lookupForm
            else -> stringResource(R.string.gba_definition_missing)
        }
        val extras = buildList {
            if (selected.forms.isNotEmpty()) add(selected.forms.joinToString("  ·  "))
            if (selected.kanji.isNotEmpty()) {
                add(selected.kanji.joinToString("  ") { k ->
                    if (k.on.isNotBlank() || k.kun.isNotBlank()) {
                        "${k.literal} ${k.meanings} (${k.on}/${k.kun})".trim()
                    } else "${k.literal} ${k.meanings}"
                })
            }
        }.joinToString("\n")
        Column(
            modifier = Modifier
                .offset(x = x, y = cardY)
                .width(cardW)
                .heightIn(max = maxCardH)
                .onSizeChanged { cardHeightPx = it.height }
                .clip(cardShape)
                .background(palette.lcdInk)
                .border(2.dp, palette.ink, cardShape)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    if (selected.reading.isNotBlank() && selected.reading != selected.surface) {
                        Text(
                            text = selected.reading,
                            style = gbaEmuTextStyle(8.sp, 10.sp, FontWeight.Bold),
                            color = palette.ink.copy(alpha = 0.66f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = selected.surface,
                        style = gbaEmuTextStyle(15.sp, 18.sp, FontWeight.ExtraBold),
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(4.dp))
                val closeWordLabel = stringResource(R.string.cd_close)
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(palette.quick)
                        .border(1.5.dp, palette.ink, RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .semantics {
                            role = Role.Button
                            contentDescription = closeWordLabel
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "×",
                        style = gbaEmuTextStyle(12.sp, 14.sp, FontWeight.ExtraBold),
                        color = palette.ink,
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = defText,
                style = gbaEmuTextStyle(11.5.sp, 15.sp, FontWeight.Medium),
                color = palette.ink,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            if (extras.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = extras,
                    style = gbaEmuTextStyle(9.5.sp, 12.5.sp, FontWeight.Bold),
                    color = palette.ink.copy(alpha = 0.72f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** LCD glass: optional colour tint, CRT scanlines, top sheen and soft side vignette. */
@Composable
private fun GbaEmuLcdGlass(
    palette: GbaControlPalette,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        if (palette.screenTint.alpha > 0f) {
            drawRect(color = palette.screenTint)
        }
        val step = 3.dp.toPx()
        val thick = 1.dp.toPx()
        var y = step * 0.5f
        while (y < size.height) {
            drawLine(
                color = palette.scanline,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = thick,
            )
            y += step
        }
        val shineHeight = size.height * 0.42f
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(palette.glassShine, Color.Transparent),
                startY = 0f,
                endY = shineHeight,
            ),
            size = Size(size.width, shineHeight),
        )
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Black.copy(alpha = 0.20f),
                    Color.Transparent,
                    Color.Transparent,
                    Color.Black.copy(alpha = 0.20f),
                ),
            ),
        )
    }
}

/** Small status pill floating over the paused or failed LCD. */
@Composable
private fun GbaEmuLcdBadge(
    text: String,
    palette: GbaControlPalette,
    error: Boolean,
    modifier: Modifier = Modifier,
) {
    val accent = if (error) Color(0xFFFF6B5E) else palette.screenAccent
    val pill = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .clip(pill)
            .background(palette.bezel.copy(alpha = 0.94f))
            .border(1.5.dp, accent, pill)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GbaEmuGlyphIcon(
            glyph = GbaEmuGlyph.PAUSE,
            color = accent,
            modifier = Modifier.size(11.dp),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = text,
            style = gbaEmuTextStyle(12.sp, 16.sp, FontWeight.ExtraBold),
            color = palette.lcdInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 220.dp),
        )
    }
}

/** 48dp shell chrome key (back, menu) with a press-sink face. */
@Composable
private fun GbaEmuChromeButton(
    description: String,
    palette: GbaControlPalette,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    glyph: @Composable (Color) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val tapModifier = gbaEmuTapModifier(
        enabled = true,
        onPressedChange = { down ->
            pressed = down
            if (down) gbaHaptic(haptics)
        },
        onTap = onTap,
    )
    // 48dp touch target around the 38dp key face: the header's controls stay
    // comfortably tappable without growing the drawn key.
    Box(
        modifier = modifier
            .size(48.dp)
            .then(tapModifier)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = description
                onClick(label = description) {
                    onTap()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        GbaEmuKeyFace(
            pressed = pressed,
            fill = palette.shellDeep,
            pressedFill = lerp(palette.shellDeep, Color.Black, 0.25f),
            palette = palette,
            corner = 12.dp,
            depth = 3.dp,
            gloss = false,
            modifier = Modifier.size(38.dp),
        ) {
            glyph(palette.shellText)
        }
    }
}

// ---------------------------------------------------------------------------
// Info panel
// ---------------------------------------------------------------------------

@Composable
private fun GbaEmuInfoPanel(
    state: GbaEmulatorUiState,
    actions: GbaEmuActions,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val panel = state.panel
    val emulatorError = state.errorMessage
    val titleBarColor = if (emulatorError != null) retro.titleBerry else retro.titleOrange
    val panelTitle = if (emulatorError != null) {
        stringResource(R.string.gba_panel_title_error)
    } else {
        stringResource(R.string.gba_panel_title_lookup)
    }
    val badgeIcon = if (emulatorError != null) R.drawable.ic_warning_triangle else R.drawable.ic_lens_search

    RetroWindow(
        titleBarColor = titleBarColor,
        modifier = modifier,
        shadow = 3.dp,
        corner = 16.dp,
        titleBar = {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(titleBarColor)
                    .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(badgeIcon),
                    contentDescription = null,
                    tint = retro.titleInk,
                    modifier = Modifier.size(15.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = panelTitle.uppercase(),
                style = gbaEmuTextStyle(13.sp, 16.sp, FontWeight.ExtraBold, 1.sp),
                color = retro.titleInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (panel.visible && emulatorError == null) {
                Spacer(Modifier.width(6.dp))
                if (panel.loading) {
                    GbaEmuPixelSpinner(
                        color = retro.titleInk,
                        modifier = Modifier.size(width = 22.dp, height = 14.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                // Back to the compact peek card without leaving the lookup.
                if (panel.expanded && !panel.loading) {
                    GbaEmuPeekChip(onTap = actions.onCollapseLookup)
                    Spacer(Modifier.width(5.dp))
                }
                // Resume stays reachable even while OCR/translation spins or
                // after an error, so a slow engine never traps the user.
                GbaEmuResumeChip(onResume = actions.onResumeGame)
            }
        },
    ) {
        val scroll = rememberScrollState()
        LaunchedEffect(panel.visible, panel.loading, panel.sourceText) {
            scroll.scrollTo(0)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(scroll)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when {
                    emulatorError != null -> GbaEmuEmulatorErrorCard(
                        message = emulatorError,
                        onOpenMenu = actions.onOpenMenu,
                    )
                    panel.loading -> GbaEmuLoadingContent()
                    panel.error != null -> GbaEmuLookupErrorCard(
                        message = panel.error,
                        onRetry = actions.onRetryLookup,
                    )
                    else -> GbaEmuResultContent(
                        panel = panel,
                        onCopyTranslation = actions.onCopyTranslation,
                        onCopySource = actions.onCopySource,
                        onRetryLookup = actions.onRetryLookup,
                        onFocusWord = actions.onTapScreenWord,
                        onSelectSentence = actions.onSelectSentence,
                        onEditSentence = actions.onEditSentence,
                        onSaveAudio = actions.onSaveAudio,
                        onOpenWordEntry = actions.onOpenWordEntry,
                        onOpenLog = actions.onOpenLog,
                    )
                }
            }
        }
    }
}

/**
 * In-screen dialogue log: every scanned line, newest first, with its reading
 * hints (furigana or pinyin) and translation. Tapping an entry reopens the
 * full reading panel for that line (words, definitions, grammar).
 */
@Composable
private fun GbaEmuLogPanel(
    entries: List<GbaDialogLogEntry>,
    actions: GbaEmuActions,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    RetroWindow(
        titleBarColor = retro.titleTeal,
        modifier = modifier,
        shadow = 3.dp,
        corner = 16.dp,
        titleBar = {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(retro.titleTeal)
                    .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_history),
                    contentDescription = null,
                    tint = retro.titleInk,
                    modifier = Modifier.size(15.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.gba_log_title).uppercase(),
                style = gbaEmuTextStyle(13.sp, 16.sp, FontWeight.ExtraBold, 1.sp),
                color = retro.titleInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (entries.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(retro.ink.copy(alpha = 0.18f))
                        .border(1.5.dp, retro.ink.copy(alpha = 0.55f), RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = entries.size.toString(),
                        style = gbaEmuTextStyle(10.sp, 12.sp, FontWeight.ExtraBold),
                        color = retro.titleInk,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            GbaEmuResumeChip(onResume = actions.onCloseLog)
        },
    ) {
        val scroll = rememberScrollState()
        LaunchedEffect(entries.size) {
            if (entries.isNotEmpty()) scroll.scrollTo(0)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(scroll)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                if (entries.isEmpty()) {
                    GbaEmuLogEmptyCard()
                    GbaEmuTipsCard(
                        showActions = false,
                        onScanAgain = null,
                        onOpenLog = null,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.gba_log_hint),
                        style = gbaEmuTextStyle(12.5.sp, 17.sp),
                        color = retro.textMuted,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                    entries.forEach { entry ->
                        key(entry.id) {
                            GbaEmuLogEntryCard(
                                entry = entry,
                                onTap = { actions.onSelectLogEntry(entry.id) },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GbaEmuSmallAction(
                            text = stringResource(R.string.emulator_polish_share_log),
                            iconRes = R.drawable.ic_export_notes,
                            onTap = actions.onShareLog,
                        )
                        GbaEmuSmallAction(
                            text = stringResource(R.string.media_emulator_save_audio),
                            iconRes = R.drawable.ic_export_notes,
                            onTap = actions.onSaveAudio,
                        )
                        GbaEmuSmallAction(
                            text = stringResource(R.string.gba_log_clear),
                            iconRes = R.drawable.ic_delete,
                            onTap = actions.onClearLog,
                        )
                    }
                    GbaEmuTipsCard(
                        showActions = false,
                        onScanAgain = null,
                        onOpenLog = null,
                    )
                }
            }
        }
    }
}

@Composable
private fun GbaEmuLogEmptyCard(modifier: Modifier = Modifier) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panelSoft)
            .border(2.dp, retro.ink, shape)
            .padding(horizontal = 14.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(retro.accent)
                .border(2.dp, retro.ink, RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_history),
                contentDescription = null,
                tint = retro.titleInk,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            text = stringResource(R.string.gba_log_empty_title),
            style = gbaEmuTextStyle(15.sp, 20.sp, FontWeight.ExtraBold),
            color = retro.text,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.gba_log_empty_body),
            style = gbaEmuTextStyle(13.sp, 18.5.sp),
            color = retro.textMuted,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun GbaEmuLogEntryCard(
    entry: GbaDialogLogEntry,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(14.dp)
    val readingPreview = remember(entry.words) { gbaLogReadingPreview(entry.words) }
    val translation = entry.translation
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panelSoft)
            .border(2.dp, retro.ink, shape)
            .clickable(role = Role.Button, onClick = onTap)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (entry.languageLabel.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(retro.accent),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = entry.languageLabel.uppercase(),
                    style = gbaEmuTextStyle(10.sp, 13.sp, FontWeight.ExtraBold, 0.8.sp),
                    color = retro.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            // The log shows the study line (OCR copyright/logo furniture
            // removed) so a stray footer never reads as part of the line.
            text = entry.studyText.ifBlank { entry.sourceText },
            style = gbaEmuTextStyle(16.sp, 22.sp, FontWeight.SemiBold),
            color = retro.text,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (readingPreview.isNotBlank()) {
            Text(
                text = readingPreview,
                style = gbaEmuTextStyle(12.sp, 16.sp, FontWeight.Bold),
                color = retro.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PixelRule(
            color = retro.divider,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        Text(
            text = when {
                !translation.isNullOrBlank() -> translation
                entry.sameLanguage -> stringResource(R.string.gba_translation_same_language)
                entry.translationFailed -> stringResource(R.string.gba_translation_failed)
                else -> stringResource(R.string.gba_translation_empty)
            },
            style = gbaEmuTextStyle(13.5.sp, 19.sp),
            color = if (!translation.isNullOrBlank()) retro.text else retro.textMuted,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Compact furigana/pinyin hint line for a log entry: surface + reading pairs. */
private fun gbaLogReadingPreview(words: List<GbaWordChip>): String {
    val withReading = words.filter { it.reading.isNotBlank() }
    if (withReading.isEmpty()) return ""
    return withReading.joinToString("   ") { "${it.surface} ${it.reading}" }
}

/** Compact "Peek" chip in the full reader header: folds back to the small
 *  card while keeping the game paused. */
@Composable
private fun GbaEmuPeekChip(
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val label = stringResource(R.string.gba_peek_minimise)
    var pressed by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val tapModifier = gbaEmuTapModifier(
        enabled = true,
        onPressedChange = { down ->
            pressed = down
            if (down) gbaHaptic(haptics)
        },
        onTap = onTap,
    )
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(shape)
            .background(if (pressed) retro.titleInk.copy(alpha = 0.28f) else Color.Transparent)
            .border(1.5.dp, retro.titleInk, shape)
            .then(tapModifier)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = label
                onClick(label = label) {
                    onTap()
                    true
                }
            }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = gbaEmuTextStyle(11.5.sp, 14.sp, FontWeight.ExtraBold),
            color = retro.titleInk,
            maxLines = 1,
        )
    }
}

/** Compact Resume action in a panel title bar; controls stay visible too. */
@Composable
private fun GbaEmuResumeChip(
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val label = stringResource(R.string.emulator_resume)
    var pressed by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val tapModifier = gbaEmuTapModifier(
        enabled = true,
        onPressedChange = { down ->
            pressed = down
            if (down) gbaHaptic(haptics)
        },
        onTap = onResume,
    )
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .then(tapModifier)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = label
                onClick(label = label) {
                    onResume()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = 34.dp)
                .clip(shape)
                .background(if (pressed) retro.accent.copy(alpha = 0.8f) else retro.accent)
                .border(1.5.dp, retro.ink, shape)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = gbaEmuTextStyle(12.sp, 15.sp, FontWeight.ExtraBold),
                color = retro.titleInk,
                maxLines = 1,
            )
        }
    }
}

/**
 * Console readout shown between the game screen and the control deck while
 * idle: one tap starts a scan, and the Log chip opens the dialogue log. Colours
 * come from the handheld palette so it reads as part of the hardware shell.
 */
@Composable
private fun GbaEmuIdleDock(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    compact: Boolean = false,
    touchInput: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(13.dp)
    val enabled = state.ready && state.errorMessage == null
    val title = stringResource(R.string.gba_dock_title)
    val hint = stringResource(if (touchInput) R.string.console_touch_hint else R.string.gba_dock_hint)
    val logShort = stringResource(R.string.gba_log_short)
    val logDesc = stringResource(R.string.gba_log_title)
    val tileSize = if (compact) 34.dp else 42.dp
    Row(
        modifier = modifier
            .clip(shape)
            .background(palette.bezel)
            .border(2.dp, palette.ink, shape)
            .padding(
                horizontal = if (compact) 7.dp else 10.dp,
                vertical = if (compact) 5.dp else 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .then(
                    if (enabled) {
                        Modifier.clickable(role = Role.Button, onClick = actions.onTapGame)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = if (compact) 2.dp else 4.dp, vertical = if (compact) 2.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(tileSize)
                    .clip(RoundedCornerShape(if (compact) 9.dp else 11.dp))
                    .background(if (enabled) palette.screenAccent else palette.shellDeep)
                    .border(1.5.dp, palette.ink, RoundedCornerShape(if (compact) 9.dp else 11.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lens_search),
                    contentDescription = null,
                    tint = palette.ink,
                    modifier = Modifier.size(if (compact) 18.dp else 22.dp),
                )
            }
            Spacer(Modifier.width(if (compact) 7.dp else 9.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = if (compact) {
                        gbaEmuTextStyle(13.sp, 17.sp, FontWeight.ExtraBold)
                    } else {
                        gbaEmuTextStyle(15.sp, 19.sp, FontWeight.ExtraBold)
                    },
                    color = palette.lcdInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!compact) Spacer(Modifier.height(1.dp))
                Text(
                    text = hint,
                    style = if (compact) {
                        gbaEmuTextStyle(11.sp, 14.sp)
                    } else {
                        gbaEmuTextStyle(12.5.sp, 16.sp)
                    },
                    color = palette.lcdInk.copy(alpha = 0.74f),
                    maxLines = if (compact) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(if (compact) 5.dp else 8.dp))
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(palette.ink.copy(alpha = 0.28f))
                .border(1.5.dp, palette.lcdInk.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClick = actions.onOpenLog)
                .padding(
                    horizontal = if (compact) 6.dp else 8.dp,
                    vertical = if (compact) 4.dp else 6.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_history),
                contentDescription = logDesc,
                tint = palette.lcdInk,
                modifier = Modifier.size(if (compact) 13.dp else 15.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = logShort,
                style = gbaEmuTextStyle(if (compact) 10.5.sp else 11.5.sp, 14.sp, FontWeight.ExtraBold),
                color = palette.lcdInk,
                maxLines = 1,
            )
            if (state.dialogLog.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(if (compact) 17.dp else 19.dp)
                        .clip(CircleShape)
                        .background(palette.screenAccent)
                        .border(1.dp, palette.ink, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (state.dialogLog.size > 99) "99+" else state.dialogLog.size.toString(),
                        style = gbaEmuTextStyle(9.sp, 11.sp, FontWeight.ExtraBold),
                        color = palette.ink,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Stable identity of a word chip for de-duplicating chip rows while every
 *  on-screen occurrence keeps its own box/token id. */
private fun gbaWordKey(word: GbaWordChip): String = word.lookupForm + "\u001F" + word.surface

/**
 * Rich lookup readout shown after a scan and between the game screen and the
 * control deck. A compact header carries the word + reading (or "On screen"),
 * a small search badge and the top-right Open pill; tabs below switch between
 * Word, Sentence, Kanji and Grammar so each view gets the full card height.
 * The active tab defaults to Word when a word is focused, otherwise Sentence.
 */
private enum class GbaPeekTab { WORD, SENTENCE, KANJI, GRAMMAR }

/** Sends the focused emulator word to Anki with the captured line as context,
 *  through the same resolve-and-send pipeline as the Reader and News cards. */
private suspend fun sendEmulatorWordToAnki(
    ctx: android.content.Context,
    word: GbaWordChip,
    panel: GbaLookupPanelState,
) {
    val activeSentence = GbaSentenceSplitter.sentenceForToken(panel, word.id)
        ?: GbaSentenceSplitter.activeSentence(panel)
    sendLookupWordToAnki(
        ctx = ctx,
        word = word.lookupForm.ifBlank { word.surface },
        reading = word.reading,
        sourceLangId = SourceLangId.fromCode(panel.languageCode) ?: Prefs(ctx).sourceLangId,
        sentence = activeSentence?.text ?: panel.studyText.ifBlank { panel.sourceText },
        sentenceTranslation = activeSentence?.translation?.takeIf { it.isNotBlank() }
            ?: panel.translation,
        fallbackDefinition = word.definition.orEmpty(),
    )
}

@Composable
private fun GbaEmuPeekDock(
    panel: GbaLookupPanelState,
    palette: GbaControlPalette,
    onExpand: () -> Unit,
    onResume: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onSelectWord: ((Int) -> Unit)? = null,
    /** First tap on a word chip: focus the word in place (peek switches to
     *  its Word tab with definition/info) instead of opening the full page. */
    onFocusWord: ((Int) -> Unit)? = null,
    onOpenWordEntry: ((Int) -> Unit)? = null,
    onSpeak: (() -> Unit)? = null,
    onSelectSentence: ((Int) -> Unit)? = null,
    onEditSentence: ((Int) -> Unit)? = null,
    onSaveAudio: (() -> Unit)? = null,
    compact: Boolean = false,
    spacious: Boolean = false,
    modifier: Modifier = Modifier,
) {
    // The peek card lives in the fixed readout strip on phones, so keep its
    // typography and caps tight there; only the roomy tablet strip relaxes.
    val dense = !spacious
    val shape = RoundedCornerShape(13.dp)
    val failed = panel.error != null
    val selected = GbaEmulatorUiLogic.selectedWord(panel.words, panel.selectedWordId)
    val wordFocus = selected != null && !failed && !panel.loading
    val activeSentence = GbaSentenceSplitter.activeSentence(panel)
    val activeGrammarNotes = activeSentence?.grammarNotes ?: panel.grammarNotes
    val sentenceIndex = activeSentence?.let { unit ->
        panel.sentences.indexOfFirst { it.id == unit.id }
    } ?: -1
    val sentenceCount = panel.sentences.size
    val activeSentenceLoading = activeSentence?.translationLoading ?: panel.translationLoading
    val busy = if (wordFocus) selected!!.loading else panel.loading || activeSentenceLoading
    val errorTint = Color(0xFFFF8A7A)
    val muted = palette.lcdInk.copy(alpha = 0.84f)
    val faint = palette.lcdInk.copy(alpha = 0.74f)
    val openLabel = stringResource(R.string.gba_peek_open)
    val headerTitle = when {
        failed -> stringResource(R.string.gba_lookup_error_title)
        panel.loading -> stringResource(R.string.gba_reading_screen)
        else -> stringResource(R.string.gba_source_label)
    }
    // Reset the chosen tab only when the scanned line changes or the focused
    // word changes, never when async lookup details (kanji/forms) arrive and
    // would otherwise snap a Sentence/Grammar reader back to Word mid-read.
    var tabOverride by remember(panel.sourceText, panel.selectedWordId) {
        mutableStateOf<GbaPeekTab?>(null)
    }
    val hasKanji = selected != null && selected.kanji.isNotEmpty()
    val hasForms = selected != null && selected.forms.isNotEmpty()
    val tabs = when {
        failed -> emptyList()
        // Keep a stable single-tab row while loading so the card does not
        // jump when results arrive.
        panel.loading -> listOf(GbaPeekTab.SENTENCE)
        wordFocus -> buildList {
            add(GbaPeekTab.WORD)
            add(GbaPeekTab.SENTENCE)
            // Only offer tabs that have something to show; a kana-only word
            // has no Kanji tab, and Grammar shows forms / the selected
            // sentence's matched grammar.
            if (hasKanji) add(GbaPeekTab.KANJI)
            if (hasForms || activeSentence != null || activeGrammarNotes.isNotEmpty()) {
                add(GbaPeekTab.GRAMMAR)
            }
        }
        else -> buildList {
            add(GbaPeekTab.SENTENCE)
            if (activeSentence != null || activeGrammarNotes.isNotEmpty()) add(GbaPeekTab.GRAMMAR)
        }
    }
    val activeTab = (tabOverride ?: if (wordFocus) GbaPeekTab.WORD else GbaPeekTab.SENTENCE)
        .takeIf { it in tabs } ?: tabs.firstOrNull() ?: GbaPeekTab.SENTENCE
    // Tabs are changed by swiping the card left or right; there is no button
    // row eating lookup height. A word focus resets to Word, a fresh scan to
    // Sentence, via tabOverride above.
    fun swipeTab(step: Int) {
        if (tabs.size <= 1) return
        val index = tabs.indexOf(activeTab).coerceAtLeast(0)
        val next = (index + step).coerceIn(0, tabs.lastIndex)
        if (next != index) tabOverride = tabs[next]
    }
    val swipeTabs = Modifier.pointerInput(tabs, activeTab) {
        if (tabs.size <= 1) return@pointerInput
        var total = 0f
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onDragCancel = { total = 0f },
            onDragEnd = {
                val threshold = 40.dp.toPx()
                if (total <= -threshold) swipeTab(1)
                else if (total >= threshold) swipeTab(-1)
                total = 0f
            },
        ) { _, dragAmount ->
            total += dragAmount
        }
    }
    val badgeSize = if (dense) 22.dp else 27.dp
    val hPad = if (dense) 9.dp else 12.dp
    val vPad = if (dense) 6.dp else 9.dp

    Column(
        modifier = modifier
            .then(swipeTabs)
            .clip(shape)
            .background(palette.bezel)
            .border(2.dp, palette.ink, shape)
            // No card-wide clickable: word chips and the pills are
            // real buttons and must never also expand/fold the card. The
            // header title cluster and the explicit Open pill expand it.
            .padding(horizontal = hPad, vertical = vPad),
    ) {
        // Header: small inline search badge, word + reading or "On screen",
        // and the compact Open pill tucked top-right.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(role = Role.Button, onClick = onExpand)
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(badgeSize)
                        .clip(RoundedCornerShape(if (dense) 6.dp else 8.dp))
                        .background(if (failed) errorTint else palette.screenAccent)
                        .border(1.5.dp, palette.ink, RoundedCornerShape(if (dense) 6.dp else 8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (busy) {
                        GbaEmuPixelSpinner(
                            color = palette.ink,
                            modifier = Modifier.size(
                                width = if (dense) 12.dp else 15.dp,
                                height = if (dense) 8.dp else 10.dp,
                            ),
                        )
                    } else {
                        Icon(
                            painter = painterResource(if (failed) R.drawable.ic_warning_triangle else R.drawable.ic_lens_search),
                            contentDescription = null,
                            tint = palette.ink,
                            modifier = Modifier.size(if (dense) 12.dp else 15.dp),
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                if (wordFocus) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (selected.reading.isNotBlank() && selected.reading != selected.surface) {
                            Text(
                                text = selected.reading,
                                style = if (dense) gbaEmuTextStyle(8.5.sp, 10.sp, FontWeight.Bold)
                                else gbaEmuTextStyle(10.sp, 12.sp, FontWeight.Bold),
                                color = muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = selected.surface,
                            style = if (dense) gbaEmuTextStyle(15.sp, 18.sp, FontWeight.ExtraBold)
                            else gbaEmuTextStyle(17.sp, 21.sp, FontWeight.ExtraBold),
                            color = palette.lcdInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        text = headerTitle,
                        style = if (dense) gbaEmuTextStyle(12.sp, 15.sp, FontWeight.ExtraBold)
                        else gbaEmuTextStyle(13.5.sp, 17.sp, FontWeight.ExtraBold),
                        color = palette.lcdInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (onResume != null) {
                Spacer(Modifier.width(8.dp))
                GbaEmuPeekResumePill(onResume = onResume, palette = palette, dense = dense)
                Spacer(Modifier.width(8.dp))
            } else {
                Spacer(Modifier.width(10.dp))
            }
            if (onSpeak != null && !failed && !panel.loading && panel.sourceText.isNotBlank()) {
                GbaEmuPeekSpeakPill(palette, dense, onClick = onSpeak)
                Spacer(Modifier.width(6.dp))
            }
            GbaEmuPeekOpenPill(openLabel, palette, dense, onClick = onExpand)
        }

        if (tabs.size > 1 || activeSentence != null) {
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 2.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val sentenceNav = activeTab == GbaPeekTab.SENTENCE && sentenceCount > 1 &&
                    onSelectSentence != null && sentenceIndex >= 0
                Text(
                    text = if (sentenceNav) {
                        stringResource(
                            R.string.gba_peek_sentence_position,
                            sentenceIndex + 1,
                            sentenceCount,
                        )
                    } else {
                        peekTabLabel(activeTab)
                    },
                    style = if (dense) gbaEmuTextStyle(9.sp, 12.sp, FontWeight.Bold)
                    else gbaEmuTextStyle(10.5.sp, 14.sp, FontWeight.Bold),
                    color = faint,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (activeSentence != null && onEditSentence != null) {
                    GbaEmuPeekEditPill(
                        label = stringResource(R.string.gba_sentence_edit),
                        palette = palette,
                        dense = dense,
                        onClick = { onEditSentence.invoke(activeSentence.id) },
                    )
                    if (sentenceNav || tabs.size > 1) Spacer(Modifier.width(3.dp))
                }
                if (sentenceNav) {
                    GbaEmuPeekSentenceStep(
                        back = true,
                        enabled = sentenceIndex > 0,
                        palette = palette,
                        dense = dense,
                        onClick = {
                            panel.sentences.getOrNull(sentenceIndex - 1)?.let { onSelectSentence?.invoke(it.id) }
                        },
                    )
                    GbaEmuPeekSentenceStep(
                        back = false,
                        enabled = sentenceIndex < sentenceCount - 1,
                        palette = palette,
                        dense = dense,
                        onClick = {
                            panel.sentences.getOrNull(sentenceIndex + 1)?.let { onSelectSentence?.invoke(it.id) }
                        },
                    )
                    Spacer(Modifier.width(3.dp))
                }
                if (tabs.size > 1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        tabs.forEach { tab ->
                            val on = tab == activeTab
                            Box(
                                modifier = Modifier
                                    .size(if (dense) 22.dp else 26.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Tab) { tabOverride = tab },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(width = if (on) 11.dp else 5.dp, height = 4.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (on) palette.screenAccent else palette.lcdInk.copy(alpha = 0.35f),
                                        ),
                                )
                            }
                        }
                    }
                }
            }
        }

        val body: @Composable () -> Unit = {
            Spacer(Modifier.height(4.dp))
            if (failed) {
                Text(
                    text = panel.error.orEmpty(),
                    style = if (dense) gbaEmuTextStyle(11.5.sp, 16.sp) else gbaEmuTextStyle(13.sp, 18.sp),
                    color = errorTint,
                )
                if (onRetry != null) {
                    Spacer(Modifier.height(4.dp))
                    GbaEmuPeekInlineAction(
                        label = stringResource(R.string.emulator_scan_again),
                        palette = palette,
                        dense = dense,
                        onTap = onRetry,
                    )
                }
            } else if (panel.loading) {
                Text(
                    text = stringResource(R.string.gba_reading_hint),
                    style = if (dense) gbaEmuTextStyle(11.sp, 15.sp) else gbaEmuTextStyle(12.5.sp, 17.sp),
                    color = muted,
                )
            } else when (activeTab) {
                GbaPeekTab.WORD -> {
                    val word = selected
                    if (word != null) {
                        val defText = when {
                            word.loading -> stringResource(R.string.gba_definition_loading)
                            !word.definition.isNullOrBlank() -> word.definition
                            word.lookupForm.isNotBlank() && word.lookupForm != word.surface -> word.lookupForm
                            else -> stringResource(R.string.gba_definition_missing)
                        }
                        // The compact peek strip only has room for one summary
                        // line before the grade/action row; the full definition,
                        // forms and kanji live in the expanded reader and the
                        // anchored popup.
                        Text(
                            text = defText,
                            style = if (dense) gbaEmuTextStyle(12.sp, 17.sp) else gbaEmuTextStyle(13.sp, 18.sp),
                            color = palette.lcdInk,
                            // The peek card has room for a two-line gloss in the
                            // compact strip (the grade row sits under it); one
                            // line cut most definitions to "house...".
                            maxLines = if (dense) 2 else 6,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // One-tap grading (Learning / Known / Ignored) feeds the
                        // same on-device word knowledge store used by the reader
                        // and word log, so looked-up game words join the study
                        // loop immediately. The full entry pill stays alongside.
                        if (!word.loading) {
                            val context = LocalContext.current
                            val scope = rememberCoroutineScope()
                            val ankiAvailable = remember { isAnkiAvailable(context) }
                            val langCode = panel.languageCode.ifBlank {
                                Prefs(context).sourceLangId.code
                            }
                            val wordKey = word.lookupForm.ifBlank { word.surface }
                            var grade by remember(wordKey, panel.languageCode) {
                                mutableStateOf(
                                    WordStateActions.statusOf(context, langCode, wordKey, word.surface),
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                listOf(
                                    KnowledgeStatus.LEARNING,
                                    KnowledgeStatus.KNOWN,
                                    KnowledgeStatus.IGNORED,
                                ).forEach { status ->
                                    GbaEmuPeekGradeChip(
                                        label = stringResource(LocalWordStates.labelRes(status)),
                                        selected = grade == status,
                                        palette = palette,
                                        dense = dense,
                                        onTap = {
                                            val next = if (grade == status) KnowledgeStatus.NEW else status
                                            WordStateActions.grade(
                                                ctx = context,
                                                sourceLang = langCode,
                                                word = wordKey,
                                                status = next,
                                                reading = word.reading.ifBlank { null },
                                            )
                                            if (next != KnowledgeStatus.NEW) {
                                                runCatching {
                                                    GameSessionStore.recordGrade(
                                                        context = context,
                                                        status = next.name,
                                                        word = wordKey,
                                                    )
                                                }
                                            }
                                            grade = next
                                        },
                                    )
                                }
                                if (word.dictionaryMissing) {
                                    GbaEmuPeekInlineAction(
                                        label = stringResource(R.string.gba_open_language_setup),
                                        palette = palette,
                                        dense = dense,
                                        onTap = {
                                            LanguageSetupActivity.launch(
                                                context, LanguageSetupActivity.MODE_SOURCE,
                                            )
                                        },
                                    )
                                }
                                val openFull = onOpenWordEntry ?: onSelectWord
                                if (openFull != null) {
                                    GbaEmuPeekInlineAction(
                                        label = stringResource(R.string.gba_peek_full_entry),
                                        palette = palette,
                                        dense = dense,
                                        onTap = { openFull.invoke(word.id) },
                                    )
                                }
                                if (ankiAvailable) {
                                    GbaEmuPeekGradeChip(
                                        label = stringResource(R.string.gba_peek_anki),
                                        selected = false,
                                        palette = palette,
                                        dense = dense,
                                        onTap = {
                                            scope.launch { sendEmulatorWordToAnki(context, word, panel) }
                                        },
                                    )
                                }
                            }
                        }
                        if (!dense) {
                            val extras = buildList {
                                if (word.forms.isNotEmpty()) add(word.forms.joinToString("  ·  "))
                                if (word.kanji.isNotEmpty()) {
                                    add(word.kanji.joinToString("   ") { k ->
                                        if (k.on.isNotBlank() || k.kun.isNotBlank()) {
                                            "${k.literal} ${k.meanings} (${k.on}/${k.kun})".trim()
                                        } else "${k.literal} ${k.meanings}"
                                    })
                                }
                            }
                            if (extras.isNotEmpty()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = extras.joinToString("\n"),
                                    style = gbaEmuTextStyle(11.5.sp, 15.sp, FontWeight.Bold),
                                    color = faint,
                                    maxLines = 5,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                GbaPeekTab.SENTENCE -> {
                    val sentence = activeSentence
                    val studyLine = sentence?.text ?: panel.studyText.ifBlank { panel.sourceText }
                    val sentencePieces = if (sentence != null) sentence.pieces else panel.sourcePieces
                    val sentenceWords = remember(panel.words, sentence?.id, sentence?.tokenIds) {
                        val ids = sentence?.tokenIds.orEmpty()
                        if (ids.isEmpty()) panel.words else panel.words.filter { it.id in ids }
                    }
                    val sentenceTranslation = sentence?.translation
                        ?: if (sentence == null) panel.translation else null
                    val sentenceLoading = sentence?.translationLoading ?: panel.translationLoading
                    val sentenceFailed = sentence?.translationFailed ?: panel.translationFailed
                    var showKnownTranslation by remember(
                        panel.sourceText,
                        panel.languageCode,
                        sentence?.id,
                    ) { mutableStateOf(false) }
                    val sentenceContext = LocalContext.current
                    val sentenceLang = panel.languageCode.ifBlank {
                        Prefs(sentenceContext).sourceLangId.code
                    }
                    val unknownWords = remember(sentenceWords, sentenceLang) {
                        if (sentenceWords.isEmpty()) {
                            0
                        } else {
                            sentenceWords.count { word ->
                                val state = WordStateActions.statusOf(
                                    sentenceContext,
                                    sentenceLang,
                                    word.lookupForm.ifBlank { word.surface },
                                    word.surface,
                                )
                                state != KnowledgeStatus.KNOWN && state != KnowledgeStatus.IGNORED
                            }
                        }
                    }
                    val allKnown = sentenceWords.isNotEmpty() && unknownWords == 0
                    val hasTranslation = !sentenceTranslation.isNullOrBlank()
                    val hideTranslation = allKnown && !showKnownTranslation && hasTranslation
                    if (studyLine.isNotBlank()) {
                        if (sentencePieces.isNotEmpty()) {
                            val tokenSelect: (Int) -> Unit = { id ->
                                (onFocusWord ?: onSelectWord)?.invoke(id)
                            }
                            GbaEmuAnnotatedSource(
                                pieces = sentencePieces,
                                fallbackText = studyLine,
                                selectedTokenId = panel.selectedWordId,
                                onSelectWord = tokenSelect,
                                compact = dense,
                                textColorOverride = palette.lcdInk,
                                selectColorOverride = palette.screenAccent.copy(alpha = 0.30f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = if (dense) 62.dp else 180.dp),
                            )
                        } else {
                            Text(
                                text = studyLine,
                                style = if (dense) gbaEmuTextStyle(11.5.sp, 16.sp, FontWeight.ExtraBold)
                                else gbaEmuTextStyle(13.5.sp, 19.sp, FontWeight.ExtraBold),
                                color = palette.lcdInk,
                                // Reserve room for the translation line below,
                                // so both the original and its meaning stay visible
                                // without opening the full reader.
                                maxLines = if (dense) {
                                    if (hasTranslation || sentenceLoading) 2 else 3
                                } else 6,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.gba_source_empty),
                            style = if (dense) gbaEmuTextStyle(11.5.sp, 16.sp) else gbaEmuTextStyle(13.sp, 18.sp),
                            color = muted,
                        )
                    }
                    when {
                        panel.sameLanguage -> {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.gba_translation_same_language),
                                style = if (dense) gbaEmuTextStyle(10.sp, 14.sp) else gbaEmuTextStyle(12.sp, 16.sp),
                                color = muted,
                                maxLines = if (dense) 2 else 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        sentenceLoading -> {
                            Spacer(Modifier.height(3.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                GbaEmuPixelSpinner(
                                    color = palette.screenAccent,
                                    modifier = Modifier.size(width = 15.dp, height = 10.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.gba_translating),
                                    style = if (dense) gbaEmuTextStyle(10.5.sp, 14.sp, FontWeight.Bold)
                                    else gbaEmuTextStyle(12.sp, 16.sp, FontWeight.Bold),
                                    color = muted,
                                )
                            }
                        }
                        hasTranslation && !hideTranslation -> {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = sentenceTranslation.orEmpty(),
                                style = if (dense) gbaEmuTextStyle(10.5.sp, 14.sp) else gbaEmuTextStyle(12.sp, 16.sp),
                                color = muted,
                                maxLines = if (dense) 2 else 6,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        hideTranslation -> {
                            Spacer(Modifier.height(3.dp))
                            GbaEmuPeekInlineAction(
                                label = stringResource(R.string.gba_peek_show_translation),
                                palette = palette,
                                dense = dense,
                                onTap = { showKnownTranslation = true },
                            )
                        }
                        sentenceFailed -> {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.gba_translation_failed),
                                style = if (dense) gbaEmuTextStyle(10.5.sp, 14.sp) else gbaEmuTextStyle(12.sp, 16.sp),
                                color = errorTint,
                                maxLines = if (dense) 2 else 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (onRetry != null) {
                                Spacer(Modifier.height(3.dp))
                                GbaEmuPeekInlineAction(
                                    label = stringResource(R.string.gba_translation_retry),
                                    palette = palette,
                                    dense = dense,
                                    onTap = onRetry,
                                )
                            }
                        }
                    }
                    val saveAudioAction = onSaveAudio
                    if (saveAudioAction != null && studyLine.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        GbaEmuPeekInlineAction(
                            label = stringResource(R.string.media_emulator_save_audio_action),
                            palette = palette,
                            dense = dense,
                            onTap = saveAudioAction,
                        )
                    }
                    if (sentenceWords.isNotEmpty() && onSelectWord != null) {
                        val shownWords = remember(sentenceWords) {
                            sentenceWords.distinctBy { gbaWordKey(it) }
                        }
                        val selectedKey = selected?.let { gbaWordKey(it) }
                        Spacer(Modifier.height(5.dp))
                        // Wrap rather than a clipped horizontal strip: every
                        // word of the active sentence stays visible, and a
                        // horizontal drag on the chips can still switch tabs.
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            shownWords.forEach { word ->
                                key(word.id) {
                                    val isSelected = selectedKey != null && gbaWordKey(word) == selectedKey
                                    GbaEmuPeekWordChip(
                                        word = word,
                                        selected = isSelected,
                                        palette = palette,
                                        dense = dense,
                                        onTap = {
                                            // Focusing / selecting a word in the On Screen
                                            // area stays inline. The full word sheet is only
                                            // opened from the explicit Open full entry action.
                                            (onFocusWord ?: onSelectWord).invoke(word.id)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                GbaPeekTab.KANJI -> {
                    val word = selected
                    val kanji = word?.kanji.orEmpty()
                    if (kanji.isEmpty()) {
                        Text(
                            text = stringResource(R.string.gba_peek_no_kanji),
                            style = if (dense) gbaEmuTextStyle(11.sp, 15.sp) else gbaEmuTextStyle(12.5.sp, 17.sp),
                            color = faint,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            val cardShape = RoundedCornerShape(10.dp)
                            kanji.forEach { k ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(cardShape)
                                        .background(palette.lcdInk.copy(alpha = 0.07f))
                                        .border(1.dp, palette.lcdInk.copy(alpha = 0.24f), cardShape)
                                        .padding(
                                            horizontal = if (dense) 8.dp else 10.dp,
                                            vertical = if (dense) 6.dp else 8.dp,
                                        ),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    // Big accent literal like a character card, then
                                    // readings (bold) above the meanings (muted).
                                    Text(
                                        text = k.literal,
                                        style = gbaEmuTextStyle(
                                            if (dense) 23.sp else 28.sp,
                                            if (dense) 27.sp else 32.sp,
                                            FontWeight.ExtraBold,
                                        ),
                                        color = palette.screenAccent,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .widthIn(min = if (dense) 30.dp else 36.dp)
                                            .padding(end = if (dense) 8.dp else 10.dp),
                                    )
                                    Column(Modifier.weight(1f)) {
                                        val readings = listOf(
                                            k.on.takeIf { it.isNotBlank() }?.let { "on  $it" },
                                            k.kun.takeIf { it.isNotBlank() }?.let { "kun  $it" },
                                        ).filterNotNull()
                                        readings.forEach { line ->
                                            Text(
                                                text = line,
                                                style = gbaEmuTextStyle(
                                                    if (dense) 10.5.sp else 12.sp,
                                                    if (dense) 13.sp else 15.sp,
                                                    FontWeight.Bold,
                                                ),
                                                color = palette.lcdInk,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (readings.isNotEmpty()) Spacer(Modifier.height(1.dp))
                                        Text(
                                            text = k.meanings,
                                            style = gbaEmuTextStyle(
                                                if (dense) 10.sp else 11.5.sp,
                                                if (dense) 13.sp else 15.sp,
                                            ),
                                            color = muted,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                GbaPeekTab.GRAMMAR -> {
                    val forms = selected?.forms.orEmpty()
                    if (forms.isEmpty() && activeGrammarNotes.isEmpty()) {
                        Text(
                            text = stringResource(R.string.gba_peek_no_grammar),
                            style = if (dense) gbaEmuTextStyle(11.sp, 15.sp) else gbaEmuTextStyle(12.5.sp, 17.sp),
                            color = faint,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (forms.isNotEmpty()) {
                                Text(
                                    text = stringResource(R.string.gba_peek_forms_heading),
                                    style = gbaEmuTextStyle(if (dense) 9.5.sp else 11.sp, 12.sp, FontWeight.ExtraBold, 0.8.sp),
                                    color = faint,
                                )
                                Text(
                                    text = forms.joinToString("\n"),
                                    style = gbaEmuTextStyle(if (dense) 11.5.sp else 13.sp, 16.sp, FontWeight.Bold),
                                    color = palette.lcdInk,
                                )
                                if (activeGrammarNotes.isNotEmpty()) {
                                    Spacer(Modifier.height(2.dp))
                                }
                            }
                            if (activeGrammarNotes.isNotEmpty()) {
                                Text(
                                    text = stringResource(R.string.gba_peek_grammar_heading),
                                    style = gbaEmuTextStyle(if (dense) 9.5.sp else 11.sp, 12.sp, FontWeight.ExtraBold, 0.8.sp),
                                    color = faint,
                                )
                            }
                            activeGrammarNotes.take(6).forEach { note ->
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(
                                            text = note.pattern,
                                            style = gbaEmuTextStyle(if (dense) 12.sp else 14.sp, 16.sp, FontWeight.ExtraBold),
                                            color = palette.lcdInk,
                                        )
                                        if (note.reading.isNotBlank()) {
                                            Spacer(Modifier.width(5.dp))
                                            Text(
                                                text = note.reading,
                                                style = gbaEmuTextStyle(if (dense) 9.5.sp else 11.sp, 13.sp, FontWeight.Bold),
                                                color = muted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    if (note.meaning.isNotBlank()) {
                                        Text(
                                            text = note.meaning,
                                            style = gbaEmuTextStyle(if (dense) 10.5.sp else 12.sp, 14.sp),
                                            color = palette.lcdInk.copy(alpha = 0.82f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (note.notes.isNotBlank()) {
                                        Text(
                                            text = note.notes,
                                            style = gbaEmuTextStyle(if (dense) 9.5.sp else 11.sp, 13.sp),
                                            color = faint,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (spacious) {
            Column(Modifier.fillMaxWidth()) { body() }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
            ) { body() }
        }
    }
}

/** Compact Edit pill in the peek Sentence tab strip. */
@Composable
private fun GbaEmuPeekEditPill(
    label: String,
    palette: GbaControlPalette,
    dense: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = Modifier
            .heightIn(min = if (dense) 28.dp else 32.dp)
            .clip(shape)
            .background(palette.quick)
            .border(1.dp, palette.ink, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = if (dense) 8.dp else 10.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = gbaEmuTextStyle(
                if (dense) 9.sp else 10.5.sp,
                if (dense) 12.sp else 14.sp,
                FontWeight.ExtraBold,
            ),
            color = palette.quickInk,
            maxLines = 1,
        )
    }
}

/** Tiny sentence stepper inside the peek tab strip. */
@Composable
private fun GbaEmuPeekSentenceStep(
    back: Boolean,
    enabled: Boolean,
    palette: GbaControlPalette,
    dense: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(
        if (back) R.string.gba_peek_prev_sentence else R.string.gba_peek_next_sentence,
    )
    Box(
        modifier = Modifier
            .size(if (dense) 26.dp else 30.dp)
            .clip(RoundedCornerShape(7.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = if (enabled) palette.lcdInk else palette.lcdInk.copy(alpha = 0.28f),
            modifier = Modifier
                .size(if (dense) 16.dp else 18.dp)
                .rotate(if (back) 180f else 0f),
        )
    }
}

@Composable
private fun peekTabLabel(tab: GbaPeekTab): String = when (tab) {
    GbaPeekTab.WORD -> stringResource(R.string.gba_peek_tab_word)
    GbaPeekTab.SENTENCE -> stringResource(R.string.gba_peek_tab_sentence)
    GbaPeekTab.KANJI -> stringResource(R.string.gba_peek_tab_kanji)
    GbaPeekTab.GRAMMAR -> stringResource(R.string.gba_peek_tab_grammar)
}

@Composable
private fun GbaEmuPeekTabChip(
    label: String,
    selected: Boolean,
    palette: GbaControlPalette,
    dense: Boolean,
    onTap: () -> Unit,
) {
    val shape = RoundedCornerShape(7.dp)
    val fill = if (selected) palette.screenAccent else palette.lcdInk.copy(alpha = 0.07f)
    val ink = if (selected) palette.ink else palette.lcdInk.copy(alpha = 0.82f)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(fill)
            .border(
                if (selected) 1.5.dp else 1.dp,
                if (selected) palette.ink else palette.lcdInk.copy(alpha = 0.28f),
                shape,
            )
            .heightIn(min = if (dense) 32.dp else 36.dp)
            .clickable(role = Role.Tab, onClick = onTap)
            .padding(
                horizontal = if (dense) 8.dp else 10.dp,
                vertical = if (dense) 2.dp else 3.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = gbaEmuTextStyle(
                if (dense) 9.5.sp else 11.sp,
                if (dense) 12.sp else 14.sp,
                if (selected) FontWeight.ExtraBold else FontWeight.Bold,
            ),
            color = ink,
            maxLines = 1,
        )
    }
}

/** Toggleable one-tap word grade chip (Learning / Known / Ignored). */
@Composable
private fun GbaEmuPeekGradeChip(
    label: String,
    selected: Boolean,
    palette: GbaControlPalette,
    dense: Boolean,
    onTap: () -> Unit,
) {
    val shape = RoundedCornerShape(7.dp)
    val fill = if (selected) palette.screenAccent else palette.lcdInk.copy(alpha = 0.07f)
    val ink = if (selected) palette.ink else palette.lcdInk.copy(alpha = 0.86f)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(fill)
            .border(
                if (selected) 1.5.dp else 1.dp,
                if (selected) palette.ink else palette.lcdInk.copy(alpha = 0.3f),
                shape,
            )
            .heightIn(min = if (dense) 32.dp else 36.dp)
            .clickable(role = Role.Button, onClick = onTap)
            .padding(
                horizontal = if (dense) 8.dp else 10.dp,
                vertical = if (dense) 2.dp else 3.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = gbaEmuTextStyle(
                if (dense) 9.5.sp else 11.sp,
                if (dense) 12.sp else 14.sp,
                if (selected) FontWeight.ExtraBold else FontWeight.Bold,
            ),
            color = ink,
            maxLines = 1,
        )
    }
}

/** Compact "Open" pill moved into the peek header instead of a side column. */
@Composable
private fun GbaEmuPeekOpenPill(
    label: String,
    palette: GbaControlPalette,
    dense: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(palette.screenAccent)
            .border(1.5.dp, palette.ink, RoundedCornerShape(9.dp))
            .heightIn(min = if (dense) 36.dp else 40.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(
                start = if (dense) 8.dp else 10.dp,
                end = if (dense) 3.dp else 4.dp,
                top = 0.dp,
                bottom = 0.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = gbaEmuTextStyle(if (dense) 9.5.sp else 11.sp, 13.sp, FontWeight.ExtraBold),
            color = palette.ink,
            maxLines = 1,
        )
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = palette.ink,
            modifier = Modifier.size(if (dense) 13.dp else 15.dp),
        )
    }
}

/** Small inline retry action inside the peek card (e.g. failed translation). */
@Composable
private fun GbaEmuPeekInlineAction(
    label: String,
    palette: GbaControlPalette,
    dense: Boolean,
    onTap: () -> Unit,
) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(palette.quickActive)
            .border(1.dp, palette.ink, shape)
            .heightIn(min = if (dense) 32.dp else 36.dp)
            .clickable(role = Role.Button, onClick = onTap)
            .padding(horizontal = if (dense) 8.dp else 10.dp, vertical = 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = gbaEmuTextStyle(if (dense) 9.5.sp else 11.sp, 13.sp, FontWeight.ExtraBold),
            color = palette.quickActiveInk,
            maxLines = 1,
        )
    }
}

/** Explicit Resume pill in the peek header: the paused deck is inert, so
 *  returning to play is always this one labelled action (or Back). */
@Composable
private fun GbaEmuPeekSpeakPill(
    palette: GbaControlPalette,
    dense: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(R.string.gba_peek_read_aloud)
    // The peek card is always a dark bezel, so this compact icon button uses
    // the theme's quick-key fill and ink: readable on every theme (the old
    // bezel fill + near-black ink was invisible on dark palettes and low
    // contrast on light ones).
    val shape = RoundedCornerShape(9.dp)
    val lightFill = palette.theme == GbaControlThemeUi.DMG ||
        palette.theme == GbaControlThemeUi.FAMICOM
    val borderColor = if (lightFill) palette.ink else palette.lcdInk.copy(alpha = 0.62f)
    Box(
        modifier = Modifier
            .size(if (dense) 36.dp else 40.dp)
            .clip(shape)
            .background(palette.quick)
            .border(1.5.dp, borderColor, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = label
                onClick(label = label) {
                    onClick()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_lens_speak),
            contentDescription = null,
            tint = palette.quickInk,
            modifier = Modifier.size(if (dense) 17.dp else 19.dp),
        )
    }
}

@Composable
private fun GbaEmuPeekResumePill(
    onResume: () -> Unit,
    palette: GbaControlPalette,
    dense: Boolean,
) {
    val label = stringResource(R.string.emulator_resume)
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(palette.quickActive)
            .border(1.5.dp, palette.ink, shape)
            .heightIn(min = if (dense) 36.dp else 40.dp)
            .clickable(role = Role.Button, onClick = onResume)
            .padding(
                horizontal = if (dense) 8.dp else 10.dp,
                vertical = 0.dp,
            )
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = label
                onClick(label = label) {
                    onResume()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = gbaEmuTextStyle(if (dense) 9.5.sp else 11.sp, 13.sp, FontWeight.ExtraBold),
            color = palette.quickActiveInk,
            maxLines = 1,
        )
    }
}

/** Small tappable word chip in the peek readout. */
@Composable
private fun GbaEmuPeekWordChip(
    word: GbaWordChip,
    selected: Boolean,
    palette: GbaControlPalette,
    dense: Boolean,
    onTap: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    val fill = if (selected) palette.screenAccent else palette.lcdInk.copy(alpha = 0.07f)
    val ink = if (selected) palette.ink else palette.lcdInk
    Column(
        modifier = Modifier
            .clip(shape)
            .background(fill)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) palette.ink else palette.lcdInk.copy(alpha = 0.32f), shape)
            .heightIn(min = if (dense) 34.dp else 38.dp)
            .clickable(role = Role.Button, onClick = onTap)
            .padding(horizontal = if (dense) 8.dp else 10.dp, vertical = if (dense) 2.dp else 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (word.reading.isNotBlank() && word.reading != word.surface) {
            Text(
                text = word.reading,
                style = gbaEmuTextStyle(if (dense) 7.5.sp else 8.5.sp, 9.5.sp, FontWeight.Bold),
                color = ink.copy(alpha = 0.68f),
                maxLines = 1,
            )
        }
        Text(
            text = word.surface,
            style = gbaEmuTextStyle(if (dense) 10.5.sp else 12.sp, 14.sp, FontWeight.Bold),
            color = ink,
            maxLines = 1,
        )
    }
}

/** Loading panel: retro block spinner, status line and pulsing skeleton cards. */
@Composable
private fun GbaEmuLoadingContent(modifier: Modifier = Modifier) {
    val retro = LocalRetroStyle.current
    val transition = rememberInfiniteTransition(label = "gbaEmuLoading")
    val pulse by transition.animateFloat(
        initialValue = 0.3f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "gbaEmuLoadingPulse",
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GbaEmuPixelSpinner(
                color = retro.accent,
                modifier = Modifier.size(width = 30.dp, height = 20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.gba_reading_screen),
                    style = gbaEmuTextStyle(14.5.sp, 19.sp, FontWeight.ExtraBold),
                    color = retro.text,
                )
                Text(
                    text = stringResource(R.string.gba_reading_hint),
                    style = gbaEmuTextStyle(12.5.sp, 17.sp),
                    color = retro.textMuted,
                )
            }
        }
        GbaEmuSkeletonBlock(lineFractions = listOf(0.9f, 0.72f), pulse = pulse)
        GbaEmuSkeletonBlock(lineFractions = listOf(0.94f, 0.84f, 0.58f), pulse = pulse)
    }
}

@Composable
private fun GbaEmuSkeletonBlock(
    lineFractions: List<Float>,
    pulse: Float,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(retro.panelInset)
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        lineFractions.forEach { fraction ->
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(9.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(retro.textHint.copy(alpha = pulse * 0.5f)),
            )
        }
    }
}


/**
 * Source sentence with real ruby readings over kanji/hanzi (via the app's
 * [FuriganaSpan]) and tappable words: tapping any token-linked word opens the
 * same rich word popup as the chips, like the manga/book reader.
 */
@Composable
private fun GbaEmuAnnotatedSource(
    pieces: List<GbaTextAnalyzer.SourcePiece>,
    fallbackText: String,
    selectedTokenId: Int?,
    onSelectWord: (Int) -> Unit,
    compact: Boolean = false,
    textColorOverride: Color? = null,
    selectColorOverride: Color? = null,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val currentOnSelect by rememberUpdatedState(onSelectWord)
    val display = remember(pieces, fallbackText) {
        if (pieces.isNotEmpty()) pieces else listOf(GbaTextAnalyzer.SourcePiece(fallbackText))
    }
    val textColor = (textColorOverride ?: retro.text).toArgb()
    val selectColor = (selectColorOverride ?: retro.accent.copy(alpha = 0.28f)).toArgb()
    AndroidView(
        modifier = modifier.fillMaxWidth(),
        factory = { ctx ->
            TextView(ctx).apply {
                textSize = if (compact) 11f else 16f
                includeFontPadding = false
                setLineSpacing(0f, if (compact) 1.25f else 1.55f)
                if (compact) {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                movementMethod = LinkMovementMethod.getInstance()
                highlightColor = android.graphics.Color.TRANSPARENT
                setTextIsSelectable(false)
            }
        },
        update = { tv ->
            val sb = SpannableStringBuilder()
            val byToken = LinkedHashMap<Int, IntArray>()
            for (piece in display) {
                val start = sb.length
                sb.append(piece.text)
                val end = sb.length
                if (!piece.reading.isNullOrBlank() && piece.reading != piece.text) {
                    sb.setSpan(
                        FuriganaSpan(piece.reading),
                        start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                if (piece.tokenId != null) {
                    val range = byToken[piece.tokenId]
                    if (range == null) byToken[piece.tokenId] = intArrayOf(start, end)
                    else range[1] = end
                }
            }
            for ((tokenId, range) in byToken) {
                if (tokenId == selectedTokenId) {
                    sb.setSpan(
                        BackgroundColorSpan(selectColor),
                        range[0], range[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                sb.setSpan(
                    object : ClickableSpan() {
                        override fun onClick(widget: View) {
                            currentOnSelect(tokenId)
                        }

                        override fun updateDrawState(ds: TextPaint) {
                            ds.color = textColor
                            ds.isUnderlineText = false
                        }
                    },
                    range[0], range[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            tv.setTextColor(textColor)
            tv.text = sb
        },
    )
}

/** Sentence preview chip for the expanded reading panel: one tap jumps the
 *  source, translation and word chips to that sentence. */
@Composable
private fun GbaEmuSentencePickerChip(
    index: Int,
    sentence: GbaSentenceUnit,
    total: Int,
    selected: Boolean,
    onTap: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(8.dp)
    val fill = if (selected) retro.accent else retro.panelInset
    val ink = if (selected) onFillInk(retro.accent) else retro.text
    val flat = sentence.text.replace('\n', ' ').trim()
    val preview = if (flat.length > 18) flat.take(17).trimEnd() + "\u2026" else flat
    val description = stringResource(R.string.gba_peek_sentence_position, index + 1, total)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(fill)
            .border(if (selected) 2.dp else 1.5.dp, retro.ink, shape)
            .clickable(role = Role.Tab, onClick = onTap)
            .semantics { contentDescription = "$description: $flat" }
            .padding(horizontal = 9.dp, vertical = 6.dp),
    ) {
        Text(
            text = "${index + 1}  $preview",
            style = gbaEmuTextStyle(11.5.sp, 15.sp, FontWeight.Bold),
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Result panel: source text, translation, word chips, selected definition and grammar. */
@Composable
private fun GbaEmuResultContent(
    panel: GbaLookupPanelState,
    onCopyTranslation: () -> Unit,
    onCopySource: () -> Unit,
    onRetryLookup: () -> Unit,
    onFocusWord: (Int) -> Unit,
    onSelectSentence: (Int) -> Unit,
    onEditSentence: (Int) -> Unit,
    onOpenWordEntry: (Int) -> Unit,
    onOpenLog: () -> Unit,
    modifier: Modifier = Modifier,
    onSaveAudio: () -> Unit = {},
) {
    val retro = LocalRetroStyle.current
    val activeSentence = GbaSentenceSplitter.activeSentence(panel)
    val activeGrammarNotes = activeSentence?.grammarNotes ?: panel.grammarNotes
    var openGrammarId by remember(panel.sourceText, activeSentence?.id, activeGrammarNotes) {
        mutableStateOf<String?>(null)
    }
    val activeSentenceIndex = activeSentence?.let { unit ->
        panel.sentences.indexOfFirst { it.id == unit.id }
    } ?: -1
    val activeWordIds = activeSentence?.tokenIds.orEmpty()
    val activeWords = remember(panel.words, activeSentence?.id, activeWordIds) {
        if (activeWordIds.isEmpty()) panel.words else panel.words.filter { it.id in activeWordIds }
    }
    val scopeWords = if (activeWords.isNotEmpty()) activeWords else panel.words
    val copySource = activeSentence?.text ?: panel.sourceText
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GbaEmuSectionCard(
            label = stringResource(R.string.gba_source_label),
            trailing = if (copySource.isNotBlank()) {
                {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (activeSentence != null) {
                            GbaEmuSmallAction(
                                text = stringResource(R.string.gba_sentence_edit),
                                iconRes = R.drawable.ic_edit,
                                onTap = { onEditSentence(activeSentence.id) },
                            )
                        }
                        GbaEmuSmallAction(
                            text = stringResource(R.string.media_emulator_save_audio_action),
                            iconRes = R.drawable.ic_export_notes,
                            onTap = onSaveAudio,
                        )
                        GbaEmuCopyAction(
                            content = copySource,
                            description = stringResource(R.string.cd_copy_source_text),
                            onCopy = onCopySource,
                        )
                    }
                }
            } else {
                null
            },
        ) {
            if (panel.sourceText.isBlank()) {
                Text(
                    text = stringResource(R.string.gba_source_empty),
                    style = gbaEmuTextStyle(13.sp, 18.sp),
                    color = retro.textMuted,
                )
            } else {
                if (panel.sentences.size > 1) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        panel.sentences.forEachIndexed { index, sentence ->
                            key(sentence.id) {
                                GbaEmuSentencePickerChip(
                                    index = index,
                                    sentence = sentence,
                                    total = panel.sentences.size,
                                    selected = sentence.id == activeSentence?.id,
                                    onTap = { onSelectSentence(sentence.id) },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                GbaEmuAnnotatedSource(
                    pieces = activeSentence?.pieces ?: panel.sourcePieces,
                    fallbackText = activeSentence?.text ?: panel.sourceText,
                    selectedTokenId = panel.selectedWordId,
                    onSelectWord = onFocusWord,
                )
            }
        }

        GbaEmuTranslationCard(
            panel = panel,
            activeSentence = activeSentence,
            onCopy = onCopyTranslation,
            onRetry = onRetryLookup,
        )

        if (scopeWords.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GbaEmuSectionLabel(text = stringResource(R.string.gba_words_label))
                val shownWords = remember(scopeWords) {
                    scopeWords.distinctBy { gbaWordKey(it) }
                }
                val selectedWordId = GbaEmulatorUiLogic.selectedWord(panel.words, panel.selectedWordId)?.id
                val selectedKey = panel.selectedWordId?.let { id ->
                    panel.words.firstOrNull { it.id == id }?.let { gbaWordKey(it) }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    shownWords.forEach { word ->
                        key(word.id) {
                            val isSelected = selectedKey != null && gbaWordKey(word) == selectedKey
                            GbaEmuWordChipItem(
                                word = word,
                                isSelected = isSelected,
                                onTap = { onFocusWord(if (isSelected && selectedWordId != null) selectedWordId else word.id) },
                            )
                        }
                    }
                }
            }
        }

        val selectedWord = GbaEmulatorUiLogic.selectedWord(panel.words, panel.selectedWordId)
        val wordCardRequester = remember { BringIntoViewRequester() }
        LaunchedEffect(selectedWord?.id, selectedWord?.definition, selectedWord?.loading) {
            if (selectedWord != null && !selectedWord.loading && selectedWord.definition != null) {
                runCatching { wordCardRequester.bringIntoView() }
            }
        }
        if (selectedWord != null) {
            val ankiContext = LocalContext.current
            val ankiScope = rememberCoroutineScope()
            val ankiAvailable = remember { isAnkiAvailable(ankiContext) }
            GbaEmuWordDefinitionCard(
                word = selectedWord,
                onOpenEntry = { onOpenWordEntry(selectedWord.id) },
                onSendAnki = if (ankiAvailable) {
                    { ankiScope.launch { sendEmulatorWordToAnki(ankiContext, selectedWord, panel) } }
                } else {
                    null
                },
                modifier = Modifier.bringIntoViewRequester(wordCardRequester),
            )
        }

        if (activeGrammarNotes.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GbaEmuSectionLabel(text = stringResource(R.string.gba_grammar_label))
                activeGrammarNotes.forEach { note ->
                    key(note.id) {
                        GbaEmuGrammarNoteCard(
                            note = note,
                            expanded = openGrammarId == note.id,
                            onTap = {
                                openGrammarId = if (openGrammarId == note.id) null else note.id
                            },
                        )
                    }
                }
            }
        }

        if (selectedWord == null) {
            GbaEmuTipsCard(
                showActions = true,
                onScanAgain = onRetryLookup,
                onOpenLog = onOpenLog,
            )
        }
    }
}

/**
 * Tappable grammar note: collapsed it reads pattern and meaning, opened it
 * adds the pattern reading (pinyin or romaji), formation, notes and examples
 * with their pinyin/furigana readings and translations.
 */
@Composable
private fun GbaEmuGrammarNoteCard(
    note: GbaGrammarNote,
    expanded: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(11.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (expanded) retro.panelSoft else retro.panelInset)
            .border(if (expanded) 2.dp else 1.5.dp, retro.ink, shape)
            .clickable(role = Role.Button, onClick = onTap)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (expanded) retro.accent else retro.textMuted),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (note.meaning.isNotBlank()) "${note.pattern} · ${note.meaning}" else note.pattern,
                style = gbaEmuTextStyle(13.sp, 19.sp, FontWeight.SemiBold),
                color = retro.text,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = retro.textMuted,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(if (expanded) 90f else 0f),
            )
        }
        if (expanded) {
            PixelRule(
                color = retro.divider,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (note.reading.isNotBlank()) {
                Text(
                    text = note.reading,
                    style = gbaEmuTextStyle(13.sp, 18.sp, FontWeight.ExtraBold),
                    color = retro.text,
                )
            }
            if (note.formation.isNotBlank()) {
                Text(
                    text = stringResource(R.string.grammar_guide_formation, note.formation),
                    style = gbaEmuTextStyle(12.5.sp, 18.sp),
                    color = retro.text,
                )
            }
            if (note.notes.isNotBlank()) {
                Text(
                    text = stringResource(R.string.grammar_guide_notes, note.notes),
                    style = gbaEmuTextStyle(12.5.sp, 18.sp),
                    color = retro.textMuted,
                )
            }
            if (note.examples.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.grammar_guide_examples).uppercase(),
                    style = gbaEmuTextStyle(10.5.sp, 14.sp, FontWeight.ExtraBold, 0.8.sp),
                    color = retro.textMuted,
                    modifier = Modifier.padding(top = 2.dp),
                )
                note.examples.forEach { example ->
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = example.text,
                            style = gbaEmuTextStyle(13.5.sp, 19.sp, FontWeight.SemiBold),
                            color = retro.text,
                        )
                        if (example.reading.isNotBlank()) {
                            Text(
                                text = example.reading,
                                style = gbaEmuTextStyle(12.5.sp, 17.sp, FontWeight.Bold),
                                color = retro.text,
                            )
                        }
                        if (example.translation.isNotBlank()) {
                            Text(
                                text = example.translation,
                                style = gbaEmuTextStyle(12.5.sp, 17.sp),
                                color = retro.textMuted,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Friendly default content under a short lookup: how the paused reader works
 * plus the two useful next actions. Keeps the reading panel from ending in a
 * blank half-screen after a one-line menu scan.
 */
@Composable
private fun GbaEmuTipsCard(
    showActions: Boolean,
    onScanAgain: (() -> Unit)?,
    onOpenLog: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    GbaEmuSectionCard(
        label = stringResource(R.string.gba_tips_title),
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            GbaEmuTipRow(
                iconRes = R.drawable.ic_lens_search,
                text = stringResource(R.string.gba_tip_rescan),
            )
            GbaEmuTipRow(
                iconRes = R.drawable.ic_translate,
                text = stringResource(R.string.gba_tip_words),
            )
            GbaEmuTipRow(
                iconRes = R.drawable.ic_history,
                text = stringResource(R.string.gba_tip_log),
            )
        }
        if (showActions) {
            PixelRule(
                color = retro.divider,
                modifier = Modifier.padding(top = 2.dp),
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (onScanAgain != null) {
                    GbaEmuSmallAction(
                        text = stringResource(R.string.emulator_scan_again),
                        iconRes = R.drawable.ic_sync,
                        onTap = onScanAgain,
                    )
                }
                if (onOpenLog != null) {
                    GbaEmuSmallAction(
                        text = stringResource(R.string.gba_log_title),
                        iconRes = R.drawable.ic_history,
                        onTap = onOpenLog,
                    )
                }
            }
        }
    }
}

@Composable
private fun GbaEmuTipRow(
    @DrawableRes iconRes: Int,
    text: String,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 1.dp)
                .size(22.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(retro.panel)
                .border(1.5.dp, retro.ink, RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = retro.text,
                modifier = Modifier.size(12.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = gbaEmuTextStyle(12.5.sp, 17.sp),
            color = retro.textMuted,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Inset bordered card with an uppercase or small action header. */
@Composable
private fun GbaEmuSectionCard(
    label: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panelSoft)
            .border(2.dp, retro.ink, shape)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GbaEmuSectionLabel(
                text = label,
                modifier = Modifier.weight(1f),
            )
            if (trailing != null) trailing()
        }
        content()
    }
}

@Composable
private fun GbaEmuSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color? = null,
) {
    val retro = LocalRetroStyle.current
    Text(
        text = text.uppercase(),
        style = gbaEmuTextStyle(11.sp, 15.sp, FontWeight.ExtraBold, 0.9.sp),
        color = color ?: retro.textMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun GbaEmuTranslationCard(
    panel: GbaLookupPanelState,
    activeSentence: GbaSentenceUnit?,
    onCopy: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val translationText = if (activeSentence != null) activeSentence.translation else panel.translation
    val loading = activeSentence?.translationLoading ?: panel.translationLoading
    val failed = activeSentence?.translationFailed ?: panel.translationFailed
    val canCopy = !translationText.isNullOrBlank() && !loading && !failed
    GbaEmuSectionCard(
        label = stringResource(R.string.gba_translation_label),
        modifier = modifier,
        trailing = if (canCopy && translationText != null) {
            {
                GbaEmuCopyAction(
                    content = translationText,
                    description = stringResource(R.string.cd_copy_translation),
                    onCopy = onCopy,
                )
            }
        } else {
            null
        },
    ) {
        when {
            panel.sameLanguage -> {
                Text(
                    text = stringResource(R.string.gba_translation_same_language),
                    style = gbaEmuTextStyle(13.5.sp, 19.sp),
                    color = retro.textMuted,
                )
            }
            loading -> {
                Row(
                    modifier = Modifier.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GbaEmuPixelSpinner(
                        color = retro.accent,
                        modifier = Modifier.size(width = 18.dp, height = 12.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.gba_translating),
                        style = gbaEmuTextStyle(13.sp, 18.sp, FontWeight.Bold),
                        color = retro.textMuted,
                    )
                }
            }
            failed -> {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = stringResource(R.string.gba_translation_failed),
                        style = gbaEmuTextStyle(13.5.sp, 19.sp),
                        color = retro.text,
                    )
                    GbaEmuSmallAction(
                        text = stringResource(R.string.gba_translation_retry),
                        iconRes = R.drawable.ic_sync,
                        onTap = onRetry,
                    )
                }
            }
            !translationText.isNullOrBlank() -> {
                SelectionContainer {
                    Text(
                        text = translationText,
                        style = gbaEmuTextStyle(15.sp, 22.sp, FontWeight.Medium),
                        color = retro.text,
                    )
                }
            }
            else -> {
                Text(
                    text = stringResource(R.string.gba_translation_empty),
                    style = gbaEmuTextStyle(13.sp, 18.sp),
                    color = retro.textMuted,
                )
            }
        }
    }
}

/** Copy pill with its own short "Copied" feedback, keyed to the text it copies. */
@Composable
private fun GbaEmuCopyAction(
    content: String,
    description: String,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var copied by remember(content) { mutableStateOf(false) }
    LaunchedEffect(copied, content) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }
    GbaEmuSmallAction(
        text = stringResource(if (copied) R.string.gba_copied else R.string.history_action_copy),
        iconRes = if (copied) R.drawable.ic_check else R.drawable.ic_copy,
        active = copied,
        contentDescription = description,
        onTap = {
            copied = true
            onCopy()
        },
        modifier = modifier,
    )
}

/** Compact retro pill action (Copy, Try translation again) with a 34dp compact height. */
@Composable
private fun GbaEmuSmallAction(
    text: String,
    @DrawableRes iconRes: Int,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    contentDescription: String? = null,
) {
    val retro = LocalRetroStyle.current
    val description = contentDescription ?: text
    var pressed by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val tapModifier = gbaEmuTapModifier(
        enabled = true,
        onPressedChange = { down ->
            pressed = down
            if (down) gbaHaptic(haptics)
        },
        onTap = onTap,
    )
    Box(
        modifier = modifier
            // 48dp touch target; the drawn pill stays compact inside it.
            .heightIn(min = 48.dp)
            .then(tapModifier)
            .clearAndSetSemantics {
                role = Role.Button
                this.contentDescription = description
                onClick(label = text) {
                    onTap()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(10.dp)
        val ink = if (active) retro.titleInk else retro.text
        Row(
            modifier = Modifier
                .offset(y = if (pressed) 1.dp else 0.dp)
                .clip(shape)
                .background(if (active) retro.accent else retro.panel)
                .border(2.dp, retro.ink, shape)
                .padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = ink,
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = text,
                style = gbaEmuTextStyle(12.sp, 15.sp, FontWeight.ExtraBold),
                color = ink,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun GbaEmuWordChipItem(
    word: GbaWordChip,
    isSelected: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    var pressed by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val loadingLabel = stringResource(R.string.gba_word_looking_up)
    val tapModifier = gbaEmuTapModifier(
        enabled = true,
        onPressedChange = { down ->
            pressed = down
            if (down) gbaHaptic(haptics)
        },
        onTap = onTap,
    )
    val shape = RoundedCornerShape(12.dp)
    val fill = when {
        isSelected -> retro.accent
        pressed -> retro.panelSoft
        else -> retro.panel
    }
    val ink = when {
        isSelected -> retro.titleInk
        word.loading -> retro.textMuted
        else -> retro.text
    }
    Column(
        modifier = modifier
            .then(tapModifier)
            .heightIn(min = 48.dp)
            .then(
                if (isSelected) {
                    Modifier.shadow(10.dp, shape, ambientColor = retro.accent, spotColor = retro.accent)
                } else Modifier,
            )
            .clip(shape)
            .background(fill)
            .border(if (isSelected) 2.5.dp else 2.dp, if (isSelected) retro.accent else retro.ink, shape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                this.selected = isSelected
                if (word.loading) stateDescription = loadingLabel
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (word.reading.isNotBlank() && word.reading != word.surface) {
            Text(
                text = word.reading,
                style = gbaEmuTextStyle(8.5.sp, 10.sp, FontWeight.Bold),
                color = if (isSelected) retro.titleInk.copy(alpha = 0.75f) else retro.textMuted,
                maxLines = 1,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (word.loading) {
                GbaEmuPixelSpinner(
                    color = ink,
                    modifier = Modifier.size(width = 13.dp, height = 9.dp),
                )
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = word.surface,
                style = gbaEmuTextStyle(15.sp, 19.sp, FontWeight.Bold),
                color = ink,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun GbaEmuWordDefinitionCard(
    word: GbaWordChip,
    onOpenEntry: () -> Unit,
    onSendAnki: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .retroHardCase(retro.hardShadow, 14.dp, 2.dp)
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Column {
                if (word.reading.isNotBlank() && word.reading != word.surface) {
                    Text(
                        text = word.reading,
                        style = gbaEmuTextStyle(10.sp, 12.sp, FontWeight.Bold),
                        color = retro.textMuted,
                    )
                }
                Text(
                    text = word.surface,
                    style = gbaEmuTextStyle(20.sp, 25.sp, FontWeight.ExtraBold),
                    color = retro.text,
                )
            }
            when {
                !word.definition.isNullOrBlank() -> {
                    SelectionContainer {
                        Text(
                            text = word.definition,
                            style = gbaEmuTextStyle(14.sp, 20.sp),
                            color = retro.text,
                        )
                    }
                }
                word.loading -> {
                    Row(
                        modifier = Modifier.padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GbaEmuPixelSpinner(
                            color = retro.accent,
                            modifier = Modifier.size(width = 16.dp, height = 11.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.gba_definition_loading),
                            style = gbaEmuTextStyle(13.sp, 18.sp, FontWeight.Bold),
                            color = retro.textMuted,
                        )
                    }
                }
                else -> {
                    Text(
                        text = stringResource(R.string.gba_definition_missing),
                        style = gbaEmuTextStyle(13.sp, 18.sp),
                        color = retro.textMuted,
                    )
                }
            }
            if (word.forms.isNotEmpty()) {
                Text(
                    text = word.forms.joinToString("  ·  "),
                    style = gbaEmuTextStyle(12.5.sp, 18.sp, FontWeight.Bold),
                    color = retro.textMuted,
                )
            }
            if (word.kanji.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    word.kanji.forEach { k ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = k.literal,
                                style = gbaEmuTextStyle(17.sp, 21.sp, FontWeight.ExtraBold),
                                color = retro.text,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(retro.panelSoft)
                                    .border(1.5.dp, retro.ink, RoundedCornerShape(7.dp))
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = k.meanings,
                                    style = gbaEmuTextStyle(12.5.sp, 17.sp),
                                    color = retro.text,
                                )
                                val readings = listOf(
                                    k.on.takeIf { it.isNotBlank() }?.let { "on $it" },
                                    k.kun.takeIf { it.isNotBlank() }?.let { "kun $it" },
                                ).filterNotNull().joinToString("  ·  ")
                                if (readings.isNotEmpty()) {
                                    Text(
                                        text = readings,
                                        style = gbaEmuTextStyle(11.5.sp, 15.sp),
                                        color = retro.textMuted,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        PixelRule(
            color = retro.divider,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            val cardCtx = LocalContext.current
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                if (word.dictionaryMissing) {
                    RetroSupportButton(
                        text = stringResource(R.string.gba_open_language_setup),
                        onClick = {
                            LanguageSetupActivity.launch(cardCtx, LanguageSetupActivity.MODE_SOURCE)
                        },
                        primary = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RetroSupportButton(
                        text = stringResource(R.string.word_open_full_entry),
                        onClick = onOpenEntry,
                        primary = onSendAnki == null && !word.dictionaryMissing,
                        modifier = Modifier.weight(1f),
                    )
                    if (onSendAnki != null) {
                        RetroSupportButton(
                            text = stringResource(R.string.gba_send_anki),
                            onClick = onSendAnki,
                            primary = !word.dictionaryMissing,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/** Friendly lookup failure card with a retry button. */
@Composable
private fun GbaEmuLookupErrorCard(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.soft(retro.danger, 0.14f, 0.22f))
            .border(2.dp, retro.ink, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(retro.danger)
                    .border(2.dp, retro.ink, RoundedCornerShape(9.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_warning_triangle),
                    contentDescription = null,
                    tint = retro.dangerInk,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.gba_lookup_error_title),
                style = gbaEmuTextStyle(14.5.sp, 19.sp, FontWeight.ExtraBold),
                color = retro.text,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = message.ifBlank { stringResource(R.string.gba_lookup_error_fallback) },
            style = gbaEmuTextStyle(13.sp, 19.sp),
            color = retro.text,
        )
        RetroSupportButton(
            text = stringResource(R.string.ask_retry),
            onClick = onRetry,
            primary = true,
            iconRes = R.drawable.ic_sync,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Emulator-level failure card shown in the panel area. */
@Composable
private fun GbaEmuEmulatorErrorCard(
    message: String,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.soft(retro.danger, 0.14f, 0.22f))
            .border(2.dp, retro.ink, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(retro.danger)
                    .border(2.dp, retro.ink, RoundedCornerShape(9.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_warning_triangle),
                    contentDescription = null,
                    tint = retro.dangerInk,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.gba_emulator_error_title),
                style = gbaEmuTextStyle(14.5.sp, 19.sp, FontWeight.ExtraBold),
                color = retro.text,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = message.ifBlank { stringResource(R.string.gba_emulator_error_fallback) },
            style = gbaEmuTextStyle(13.sp, 19.sp),
            color = retro.text,
        )
        RetroSupportButton(
            text = stringResource(R.string.gba_emulator_error_action),
            onClick = onOpenMenu,
            primary = true,
            iconRes = R.drawable.ic_more_horiz,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Retro four-block spinner (blocks alternate height in a loop). */
@Composable
private fun GbaEmuPixelSpinner(
    color: Color,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "gbaEmuSpinner")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
        ),
        label = "gbaEmuSpinnerPhase",
    )
    Canvas(modifier) {
        val count = 4
        val gap = size.width * 0.09f
        val block = (size.width - gap * (count - 1)) / count
        val active = phase.toInt() % count
        for (index in 0 until count) {
            val on = index == active
            val blockHeight = if (on) size.height else size.height * 0.52f
            drawRoundRect(
                color = color.copy(alpha = if (on) 1f else 0.34f),
                topLeft = Offset(index * (block + gap), (size.height - blockHeight) / 2f),
                size = Size(block, blockHeight),
                cornerRadius = CornerRadius(block * 0.22f, block * 0.22f),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Control deck
// ---------------------------------------------------------------------------

@Composable
private fun GbaEmuControlDeck(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    profile: ConsoleUiProfile,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val deckEnabled = GbaEmulatorUiLogic.controlsLookEnabled(state)
    val deckAlpha by animateFloatAsState(
        targetValue = if (deckEnabled) 1f else 0.78f,
        label = "gbaEmuDeckAlpha",
    )
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        // Width inside the ink border and the hard-shadow reserve.
        val contentWidth = maxWidth - 16.dp
        val tiny = compact || contentWidth < 320.dp
        // The middle column between the D-pad and the face cluster carries
        // the four quick keys in ONE vertical column. A narrow column frees
        // width for a larger D-pad and larger face buttons. Consoles without
        // shoulder keys put Look up in the bottom row beside Start / Select.
        val hasShoulders = profile.shoulders.isNotEmpty()
        val quickGap = 4.dp
        val quickColumnWidth = if (tiny) 46.dp else 54.dp
        val centerSlot = quickColumnWidth + 4.dp
        val padSize = minOf(if (tiny) 148.dp else 160.dp, (contentWidth - centerSlot) / 2)
            .coerceAtLeast(96.dp)
        val faceDiameter = if (profile.faceLayout == ConsoleFaceLayout.AB) {
            (padSize * 0.44f).coerceIn(40.dp, 66.dp)
        } else {
            // Four-button diamonds need a little more air between the keys.
            (padSize * 0.36f).coerceIn(38.dp, 60.dp)
        }
        val shoulderHeight = if (tiny) 46.dp else 54.dp
        val shoulderWidth = if (tiny) 92.dp else 112.dp
        val lookUpWidth = if (tiny) 52.dp else 60.dp
        val pillHeight = if (tiny) 46.dp else 52.dp
        val pillWidth = if (tiny) 94.dp else 108.dp
        val analogSize = if (tiny) 62.dp else 76.dp
        val shouldersNone = !hasShoulders
        val bottomPillWidth = if (shouldersNone) {
            if (tiny) 84.dp else 92.dp
        } else {
            pillWidth
        }
        val bottomSpacer = if (shouldersNone) {
            if (tiny) 8.dp else 10.dp
        } else {
            if (tiny) 12.dp else 18.dp
        }
        val quickCount = if (GbaCheatCodes.supportsCheats(actions.system)) 4 else 3
        val quickCellHeight = ((padSize - quickGap * (quickCount - 1)) / quickCount)
            .coerceAtLeast(28.dp)


        Column(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(deckAlpha),
        ) {
            Spacer(Modifier.height(if (tiny) 6.dp else 9.dp))
            // Shoulder row: L/R pills (or L1/L2/L3-style pairs) at the outer
            // shell edges. GB and NES have no shoulders and skip the row.
            if (hasShoulders) {
                GbaEmuDeckShoulderRow(
                    profile = profile,
                    state = state,
                    palette = palette,
                    actions = actions,
                    tiny = tiny,
                    height = shoulderHeight,
                    singleWidth = shoulderWidth,
                    lookUpWidth = lookUpWidth,
                )
                Spacer(Modifier.height(if (tiny) 5.dp else 7.dp))
            }
            // Main pad row: 8-way D-pad, the single-column quick keys in the
            // middle, and the face cluster. One narrow column instead of a
            // 2x2 block gives the D-pad and face buttons noticeably more size.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GbaEmuDPad(
                    state = state,
                    palette = palette,
                    padSize = padSize,
                    onPadDown = actions.onPadDown,
                    onPadUp = actions.onPadUp,
                    onResumeGame = actions.onResumeGame,
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(padSize)
                        .padding(horizontal = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    GbaEmuQuickGrid(
                        state = state,
                        palette = palette,
                        actions = actions,
                        cellHeight = quickCellHeight,
                        modifier = Modifier.width(quickColumnWidth),
                    )
                }
                GbaEmuFaceCluster(
                    state = state,
                    palette = palette,
                    profile = profile,
                    clusterSize = padSize,
                    buttonDiameter = faceDiameter,
                    onPadDown = actions.onPadDown,
                    onPadUp = actions.onPadUp,
                    onResumeGame = actions.onResumeGame,
                )
            }
            Spacer(Modifier.height(if (tiny) 4.dp else 7.dp))
            // Bottom row: Start / Select pills centred below the pad row. On
            // PS1, PSP and 3DS profiles the analog stick shares this row on
            // the left so the deck stays the same height as a handheld's.
            if (profile.hasAnalog) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = analogSize)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GbaEmuAnalogStick(
                        stick = GbaAnalogStick.LEFT,
                        state = state,
                        palette = palette,
                        profile = profile,
                        diameter = analogSize,
                        onAnalog = actions.onAnalog,
                    )
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GbaEmuStartSelectKeys(
                            state = state,
                            palette = palette,
                            actions = actions,
                            pillHeight = pillHeight,
                            pillWidth = pillWidth,
                            tiny = tiny,
                            spacerWidth = if (tiny) 12.dp else 18.dp,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(pillHeight)
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GbaEmuStartSelectKeys(
                        state = state,
                        palette = palette,
                        actions = actions,
                        pillHeight = pillHeight,
                        pillWidth = bottomPillWidth,
                        tiny = tiny,
                        spacerWidth = bottomSpacer,
                        centerSlot = if (!hasShoulders) {
                            {
                                GbaEmuLookUpPill(
                                    state = state,
                                    palette = palette,
                                    onTapGame = actions.onTapGame,
                                    compact = true,
                                    modifier = Modifier
                                        .width(bottomPillWidth)
                                        .height(pillHeight),
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
            }
            Spacer(Modifier.height(if (tiny) 6.dp else 9.dp))
        }
    }
}

/** Shoulder row of the portrait deck: one L/R pair at the edges or two-key groups (L2/L1, ZL/L). */
@Composable
private fun GbaEmuDeckShoulderRow(
    profile: ConsoleUiProfile,
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    tiny: Boolean,
    height: Dp,
    singleWidth: Dp,
    lookUpWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val left = profile.leftShoulders
    val right = profile.rightShoulders
    val paired = left.size + right.size > 2
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (paired) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                left.forEach { key ->
                    GbaEmuDeckShoulderKey(
                        key = key,
                        state = state,
                        palette = palette,
                        actions = actions,
                        tiny = tiny,
                        modifier = Modifier
                            .weight(1f)
                            .height(height),
                    )
                }
            }
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                left.forEach { key ->
                    GbaEmuDeckShoulderKey(
                        key = key,
                        state = state,
                        palette = palette,
                        actions = actions,
                        tiny = tiny,
                        modifier = Modifier
                            .width(singleWidth)
                            .height(height),
                    )
                }
            }
        }
        if (!paired) Spacer(Modifier.weight(1f))
        // Look up sits between L and R, the natural thumb reach on the top
        // edge, so the pad row below is free for the D-pad, quick grid and
        // face cluster only.
        GbaEmuLookUpPill(
            state = state,
            palette = palette,
            onTapGame = actions.onTapGame,
            compact = true,
            modifier = Modifier
                .width(lookUpWidth)
                .height(height),
        )
        if (!paired) Spacer(Modifier.weight(1f))
        if (paired) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                right.forEach { key ->
                    GbaEmuDeckShoulderKey(
                        key = key,
                        state = state,
                        palette = palette,
                        actions = actions,
                        tiny = tiny,
                        modifier = Modifier
                            .weight(1f)
                            .height(height),
                    )
                }
            }
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                right.forEach { key ->
                    GbaEmuDeckShoulderKey(
                        key = key,
                        state = state,
                        palette = palette,
                        actions = actions,
                        tiny = tiny,
                        modifier = Modifier
                            .width(singleWidth)
                            .height(height),
                    )
                }
            }
        }
    }
}

/** Single-column quick keys (Saves / Sound / Fast / Cheats) between D-pad and face cluster. */
@Composable
private fun GbaEmuQuickGrid(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    cellHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val enabled = GbaEmulatorUiLogic.controlsLookEnabled(state)
    val soundDesc = stringResource(
        if (state.soundOn) R.string.gba_pad_cd_sound_on else R.string.gba_pad_cd_sound_off,
    )
    val fastDesc = stringResource(
        if (state.fastForward) R.string.gba_pad_cd_fast_on else R.string.gba_pad_cd_fast_off,
    )
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        GbaEmuQuickKey(
            label = stringResource(R.string.gba_pad_saves),
            glyph = GbaEmuGlyph.SAVES,
            active = false,
            enabled = enabled,
            palette = palette,
            onTap = actions.onOpenSaves,
            contentDescription = stringResource(R.string.gba_pad_cd_saves),
            dense = true,
            modifier = Modifier
                .fillMaxWidth()
                .height(cellHeight),
        )
        GbaEmuQuickKey(
            label = stringResource(R.string.gba_pad_sound),
            glyph = if (state.soundOn) GbaEmuGlyph.SOUND_ON else GbaEmuGlyph.SOUND_OFF,
            active = state.soundOn,
            enabled = enabled,
            checked = state.soundOn,
            palette = palette,
            onTap = actions.onToggleSound,
            contentDescription = soundDesc,
            dense = true,
            modifier = Modifier
                .fillMaxWidth()
                .height(cellHeight),
        )
        GbaEmuQuickKey(
            label = stringResource(R.string.gba_pad_fast),
            glyph = GbaEmuGlyph.FAST_FORWARD,
            active = state.fastForward,
            enabled = enabled,
            checked = state.fastForward,
            palette = palette,
            onTap = actions.onToggleFastForward,
            contentDescription = fastDesc,
            dense = true,
            modifier = Modifier
                .fillMaxWidth()
                .height(cellHeight),
        )
        if (GbaCheatCodes.supportsCheats(actions.system)) {
            GbaEmuQuickKey(
                label = stringResource(R.string.gba_pad_cheats),
                glyph = GbaEmuGlyph.CHEATS,
                active = false,
                enabled = enabled,
                palette = palette,
                onTap = actions.onOpenCheats,
                contentDescription = stringResource(R.string.gba_pad_cd_cheats),
                dense = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(cellHeight),
            )
        }
    }
}

@Composable
private fun GbaEmuDeckShoulderKey(
    key: ConsoleShoulderKey,
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    tiny: Boolean,
    modifier: Modifier = Modifier,
) {
    val compactPair = key.label == ConsoleShoulderLabel.L2 || key.label == ConsoleShoulderLabel.R2 ||
        key.label == ConsoleShoulderLabel.L1 || key.label == ConsoleShoulderLabel.R1 ||
        key.label == ConsoleShoulderLabel.ZL || key.label == ConsoleShoulderLabel.ZR
    GbaEmuRectHoldKey(
        button = key.button,
        label = consoleShoulderLabel(key.label),
        description = consoleShoulderDescription(key.label),
        fill = palette.shoulder,
        pressedFill = palette.shoulderPressed,
        ink = palette.shoulderInk,
        palette = palette,
        corner = 17.dp,
        depth = 3.dp,
        fontSize = if (compactPair) (if (tiny) 12.sp else 14.sp) else (if (tiny) 14.sp else 16.sp),
        lineHeight = if (compactPair) 15.sp else 18.sp,
        letterSpacing = if (compactPair) 0.8.sp else 1.5.sp,
        outcome = GbaEmulatorUiLogic.padPressOutcome(state, key.button),
        onPadDown = actions.onPadDown,
        onPadUp = actions.onPadUp,
        onResumeGame = actions.onResumeGame,
        modifier = modifier,
    )
}

/** START and SELECT pills shared by the deck and both layouts. */
@Composable
private fun GbaEmuStartSelectKeys(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    pillHeight: Dp,
    pillWidth: Dp,
    tiny: Boolean,
    spacerWidth: Dp,
    centerSlot: (@Composable () -> Unit)? = null,
) {
    GbaEmuRectHoldKey(
        button = GbaPadButton.START,
        label = stringResource(R.string.gba_pad_btn_start),
        description = stringResource(R.string.gba_pad_cd_start),
        fill = palette.pill,
        pressedFill = palette.pillPressed,
        ink = palette.pillInk,
        palette = palette,
        corner = 24.dp,
        depth = 3.dp,
        fontSize = if (tiny) 10.sp else 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 1.1.sp,
        outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.START),
        onPadDown = actions.onPadDown,
        onPadUp = actions.onPadUp,
        onResumeGame = actions.onResumeGame,
        modifier = Modifier
            .width(pillWidth)
            .height(pillHeight),
    )
    Spacer(Modifier.width(spacerWidth))
    if (centerSlot != null) {
        centerSlot()
        Spacer(Modifier.width(spacerWidth))
    }
    GbaEmuRectHoldKey(
        button = GbaPadButton.SELECT,
        label = stringResource(R.string.gba_pad_btn_select),
        description = stringResource(R.string.gba_pad_cd_select),
        fill = palette.pill,
        pressedFill = palette.pillPressed,
        ink = palette.pillInk,
        palette = palette,
        corner = 24.dp,
        depth = 3.dp,
        fontSize = if (tiny) 10.sp else 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 1.1.sp,
        outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.SELECT),
        onPadDown = actions.onPadDown,
        onPadUp = actions.onPadUp,
        onResumeGame = actions.onResumeGame,
        modifier = Modifier
            .width(pillWidth)
            .height(pillHeight),
    )
}

/**
 * Circular analog stick / Circle Pad. Drag reports normalized values through
 * onAnalog (x right, y down, each clamped to -1..1 at the rim); lifting the
 * thumb sends (0, 0). The knob position lives in a MutableState that is only
 * read inside the Canvas draw lambda, so dragging redraws the stick without
 * recomposing the deck or the emulator screen.
 */
@Composable
private fun GbaEmuAnalogStick(
    stick: GbaAnalogStick,
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    profile: ConsoleUiProfile,
    diameter: Dp,
    onAnalog: (GbaAnalogStick, Float, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val enabled = GbaEmulatorUiLogic.controlsLookEnabled(state)
    val label = stringResource(
        if (profile.analog == ConsoleAnalogStyle.CIRCLE_PAD) {
            R.string.console_analog_circle_pad
        } else {
            R.string.console_analog_stick
        },
    )
    val knob = remember { mutableStateOf(Offset.Zero) }
    val active = remember { mutableStateOf(false) }
    val currentOnAnalog by rememberUpdatedState(onAnalog)
    val currentEnabled by rememberUpdatedState(enabled)
    val gesture = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            val width = this@pointerInput.size.width.toFloat().coerceAtLeast(1f)
            val height = this@pointerInput.size.height.toFloat().coerceAtLeast(1f)
            val center = Offset(width / 2f, height / 2f)
            val radius = minOf(width, height) * 0.30f
            var pointer: PointerId? = null
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    for (change in event.changes) {
                        if (pointer == null) {
                            if (!change.changedToDown() || !currentEnabled) continue
                            pointer = change.id
                            gbaHaptic(haptics)
                        }
                        if (change.id != pointer) continue
                        change.consume()
                        val nx = ((change.position.x - center.x) / radius).coerceIn(-1f, 1f)
                        val ny = ((change.position.y - center.y) / radius).coerceIn(-1f, 1f)
                        if (change.pressed) {
                            knob.value = Offset(nx, ny)
                            active.value = true
                            currentOnAnalog(stick, nx, ny)
                        } else {
                            pointer = null
                            knob.value = Offset.Zero
                            active.value = false
                            currentOnAnalog(stick, 0f, 0f)
                        }
                    }
                }
            } finally {
                knob.value = Offset.Zero
                active.value = false
                if (pointer != null) {
                    pointer = null
                    currentOnAnalog(stick, 0f, 0f)
                }
            }
        }
    }
    Box(
        modifier = modifier
            .size(diameter)
            .semantics { contentDescription = label }
            .then(gesture),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            val side = size.minDimension
            val center = Offset(size.width / 2f, size.height / 2f)
            val wellRadius = side / 2f - 1.dp.toPx()
            // Recessed well with an ink edge.
            drawCircle(color = palette.shellDeep.copy(alpha = 0.62f), radius = wellRadius, center = center)
            drawCircle(
                color = palette.ink.copy(alpha = 0.62f),
                radius = wellRadius,
                center = center,
                style = Stroke(width = 1.5.dp.toPx()),
            )
            // Guide ring showing how far the stick can travel.
            val travel = wellRadius * 0.36f
            drawCircle(
                color = palette.dpadMark.copy(alpha = 0.18f),
                radius = travel + side * 0.27f,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
            drawCircle(
                color = palette.dpadMark.copy(alpha = 0.16f),
                radius = travel,
                center = center,
                style = Stroke(width = 1.2.dp.toPx()),
            )
            // Thumb knob: glides toward the rim and sinks when held.
            val offset = knob.value
            val pressed = active.value
            val knobCenter = Offset(center.x + offset.x * travel, center.y + offset.y * travel)
            val knobRadius = side * 0.27f
            val depth = 2.5.dp.toPx()
            val sink = if (pressed) depth * 0.5f else 0f
            drawCircle(
                color = palette.shadow.copy(alpha = 0.55f),
                radius = knobRadius,
                center = Offset(knobCenter.x, knobCenter.y + depth),
            )
            drawCircle(
                color = if (pressed) palette.shoulderPressed else palette.shoulder,
                radius = knobRadius,
                center = Offset(knobCenter.x, knobCenter.y + sink),
            )
            drawArc(
                color = palette.gloss,
                startAngle = 205f,
                sweepAngle = 65f,
                useCenter = false,
                topLeft = Offset(knobCenter.x - knobRadius * 0.62f, knobCenter.y + sink - knobRadius * 0.62f),
                size = Size(knobRadius * 1.24f, knobRadius * 1.24f),
                style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round),
            )
            drawCircle(
                color = palette.ink,
                radius = knobRadius - 1.dp.toPx(),
                center = Offset(knobCenter.x, knobCenter.y + sink),
                style = Stroke(width = 2.dp.toPx()),
            )
            // Grip dimple plus a lit accent ring while the stick is held.
            drawCircle(
                color = palette.shoulderInk.copy(alpha = 0.82f),
                radius = side * 0.045f,
                center = Offset(knobCenter.x, knobCenter.y + sink),
            )
            if (pressed) {
                drawCircle(
                    color = palette.screenAccent.copy(alpha = 0.9f),
                    radius = knobRadius + 1.5.dp.toPx(),
                    center = Offset(knobCenter.x, knobCenter.y + sink * 0.5f),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
        }
    }
}

/** 8-way D-pad with sliding direction changes and per-pointer multi-touch tracking. */
@Composable
private fun GbaEmuDPad(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    padSize: Dp,
    onPadDown: (GbaPadButton) -> Unit,
    onPadUp: (GbaPadButton) -> Unit,
    onResumeGame: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pressedDirs by remember { mutableStateOf(emptySet<GbaPadButton>()) }
    val haptics = LocalHapticFeedback.current
    val dpadDescription = stringResource(R.string.gba_pad_cd_dpad)
    val currentOnDown by rememberUpdatedState(onPadDown)
    val currentOnUp by rememberUpdatedState(onPadUp)
    val currentOnResume by rememberUpdatedState(onResumeGame)

    val canDispatch = GbaEmulatorUiLogic.controlsLookEnabled(state)
    // While the reading card is open the pad does nothing (Resume is an
    // explicit control); only a live game dispatches directions.
    val resumeOnly = false

    val gestureModifier = Modifier.pointerInput(canDispatch, resumeOnly) {
        if (!canDispatch && !resumeOnly) return@pointerInput
        awaitPointerEventScope {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = minOf(size.width, size.height) / 2f
            val pointerDirs = mutableMapOf<PointerId, Set<GbaPadButton>>()
            var dispatched: Set<GbaPadButton> = emptySet()
            var resumed = false
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    var unionChanged = false
                    var freshDown = false
                    for (change in event.changes) {
                        if (!change.pressed) {
                            if (change.previousPressed) change.consume()
                            if (pointerDirs.remove(change.id) != null) unionChanged = true
                        } else {
                            change.consume()
                            if (!change.previousPressed) freshDown = true
                            if (canDispatch) {
                                val dirs = GbaEmulatorUiLogic.dpadButtonsFor(
                                    dx = change.position.x - center.x,
                                    dy = change.position.y - center.y,
                                    radius = radius,
                                )
                                val old = pointerDirs.put(change.id, dirs)
                                if (old != dirs) unionChanged = true
                            }
                        }
                    }
                    if (!canDispatch) {
                        // Paused: the first touch on the pad resumes the game.
                        if (resumeOnly && freshDown && !resumed) {
                            resumed = true
                            gbaHaptic(haptics)
                            currentOnResume()
                        }
                        if (event.changes.none { it.pressed }) resumed = false
                        continue
                    }
                    if (unionChanged) {
                        val next = pointerDirs.values.flatten().toSet()
                        if (next != dispatched) {
                            val wasNeutral = dispatched.isEmpty()
                            val newlyDown = next - dispatched
                            val lifted = dispatched - next
                            dispatched = next
                            pressedDirs = next
                            lifted.forEach { button -> currentOnUp(button) }
                            if (wasNeutral && newlyDown.isNotEmpty()) {
                                gbaHaptic(haptics)
                            }
                            newlyDown.forEach { button -> currentOnDown(button) }
                        }
                    }
                }
            } finally {
                pressedDirs = emptySet()
                if (dispatched.isNotEmpty()) {
                    val stuck = dispatched
                    dispatched = emptySet()
                    stuck.forEach { button -> currentOnUp(button) }
                }
            }
        }
    }

    val wellShape = RoundedCornerShape(22.dp)
    Box(
        modifier = modifier
            .size(padSize)
            .clip(wellShape)
            .background(palette.shellDeep.copy(alpha = 0.55f))
            .then(gestureModifier)
            .clearAndSetSemantics {
                contentDescription = dpadDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val side = size.minDimension
            val inset = side * 0.03f
            val arm = side * 0.36f
            val center = side / 2f
            val barLength = side - inset * 2f
            val armRadius = CornerRadius(arm * 0.2f, arm * 0.2f)
            val horizontalTopLeft = Offset(inset, center - arm / 2f)
            val horizontalSize = Size(barLength, arm)
            val verticalTopLeft = Offset(center - arm / 2f, inset)
            val verticalSize = Size(arm, barLength)

            drawRoundRect(color = palette.dpad, topLeft = horizontalTopLeft, size = horizontalSize, cornerRadius = armRadius)
            drawRoundRect(color = palette.dpad, topLeft = verticalTopLeft, size = verticalSize, cornerRadius = armRadius)

            if (pressedDirs.isNotEmpty()) {
                if (GbaPadButton.LEFT in pressedDirs) {
                    clipRect(right = center) {
                        drawRoundRect(color = palette.dpadPressed, topLeft = horizontalTopLeft, size = horizontalSize, cornerRadius = armRadius)
                    }
                }
                if (GbaPadButton.RIGHT in pressedDirs) {
                    clipRect(left = center) {
                        drawRoundRect(color = palette.dpadPressed, topLeft = horizontalTopLeft, size = horizontalSize, cornerRadius = armRadius)
                    }
                }
                if (GbaPadButton.UP in pressedDirs) {
                    clipRect(bottom = center) {
                        drawRoundRect(color = palette.dpadPressed, topLeft = verticalTopLeft, size = verticalSize, cornerRadius = armRadius)
                    }
                }
                if (GbaPadButton.DOWN in pressedDirs) {
                    clipRect(top = center) {
                        drawRoundRect(color = palette.dpadPressed, topLeft = verticalTopLeft, size = verticalSize, cornerRadius = armRadius)
                    }
                }
            }

            // Centre dimple ring.
            drawCircle(
                color = palette.ink.copy(alpha = 0.32f),
                radius = arm * 0.30f,
                center = Offset(center, center),
                style = Stroke(width = 1.5.dp.toPx()),
            )

            // Direction chevrons.
            val stroke = 2.4.dp.toPx()
            val wing = arm * 0.22f
            val tip = inset + arm * 0.46f
            val mark = palette.dpadMark
            // Up.
            drawLine(mark, Offset(center - wing, tip + wing), Offset(center, tip), stroke, StrokeCap.Round)
            drawLine(mark, Offset(center + wing, tip + wing), Offset(center, tip), stroke, StrokeCap.Round)
            // Down.
            val bottomTip = side - tip
            drawLine(mark, Offset(center - wing, bottomTip - wing), Offset(center, bottomTip), stroke, StrokeCap.Round)
            drawLine(mark, Offset(center + wing, bottomTip - wing), Offset(center, bottomTip), stroke, StrokeCap.Round)
            // Left.
            drawLine(mark, Offset(tip + wing, center - wing), Offset(tip, center), stroke, StrokeCap.Round)
            drawLine(mark, Offset(tip + wing, center + wing), Offset(tip, center), stroke, StrokeCap.Round)
            // Right.
            val rightTip = side - tip
            drawLine(mark, Offset(rightTip - wing, center - wing), Offset(rightTip, center), stroke, StrokeCap.Round)
            drawLine(mark, Offset(rightTip - wing, center + wing), Offset(rightTip, center), stroke, StrokeCap.Round)
        }
    }
}

/**
 * Face buttons in one cluster: A (top-right) and B (bottom-left) for GBA, GB,
 * NES and NDS; a four-button diamond for SNES and 3DS; or the same diamond
 * with PlayStation symbols (○ × △ □) for PS1 and PSP, following the standard
 * RetroPad mapping (A = ○, B = ×, X = △, Y = □).
 */
@Composable
private fun GbaEmuFaceCluster(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    profile: ConsoleUiProfile,
    clusterSize: Dp,
    buttonDiameter: Dp,
    onPadDown: (GbaPadButton) -> Unit,
    onPadUp: (GbaPadButton) -> Unit,
    onResumeGame: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playstation = profile.faceLayout == ConsoleFaceLayout.PLAYSTATION
    val diamond = profile.faceLayout != ConsoleFaceLayout.AB
    val labelA = if (playstation) stringResource(R.string.console_pad_btn_circle) else stringResource(R.string.gba_pad_btn_a)
    val labelB = if (playstation) stringResource(R.string.console_pad_btn_cross) else stringResource(R.string.gba_pad_btn_b)
    val descA = if (playstation) stringResource(R.string.console_pad_cd_circle) else stringResource(R.string.gba_pad_cd_a)
    val descB = if (playstation) stringResource(R.string.console_pad_cd_cross) else stringResource(R.string.gba_pad_cd_b)
    val labelSize = if (playstation) 21.sp else 19.sp
    Box(
        modifier = modifier
            .size(clusterSize)
            .clip(RoundedCornerShape(22.dp))
            .background(palette.shellDeep.copy(alpha = 0.55f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(6.dp),
        ) {
            GbaEmuRoundKey(
                button = GbaPadButton.A,
                label = labelA,
                description = descA,
                fill = palette.faceA,
                pressedFill = palette.faceAPressed,
                ink = palette.faceAInk,
                palette = palette,
                diameter = buttonDiameter,
                labelSize = labelSize,
                outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.A),
                onPadDown = onPadDown,
                onPadUp = onPadUp,
                onResumeGame = onResumeGame,
                modifier = Modifier.align(if (diamond) Alignment.CenterEnd else Alignment.TopEnd),
            )
            GbaEmuRoundKey(
                button = GbaPadButton.B,
                label = labelB,
                description = descB,
                fill = palette.faceB,
                pressedFill = palette.faceBPressed,
                ink = palette.faceBInk,
                palette = palette,
                diameter = buttonDiameter,
                labelSize = labelSize,
                outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.B),
                onPadDown = onPadDown,
                onPadUp = onPadUp,
                onResumeGame = onResumeGame,
                modifier = Modifier.align(if (diamond) Alignment.BottomCenter else Alignment.BottomStart),
            )
            if (diamond) {
                val labelX = if (playstation) stringResource(R.string.console_pad_btn_triangle) else stringResource(R.string.gba_pad_btn_x)
                val descX = if (playstation) stringResource(R.string.console_pad_cd_triangle) else stringResource(R.string.gba_pad_cd_x)
                val labelY = if (playstation) stringResource(R.string.console_pad_btn_square) else stringResource(R.string.gba_pad_btn_y)
                val descY = if (playstation) stringResource(R.string.console_pad_cd_square) else stringResource(R.string.gba_pad_cd_y)
                GbaEmuRoundKey(
                    button = GbaPadButton.X,
                    label = labelX,
                    description = descX,
                    fill = palette.faceX,
                    pressedFill = palette.faceXPressed,
                    ink = palette.faceXInk,
                    palette = palette,
                    diameter = buttonDiameter,
                    labelSize = labelSize,
                    outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.X),
                    onPadDown = onPadDown,
                    onPadUp = onPadUp,
                    onResumeGame = onResumeGame,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
                GbaEmuRoundKey(
                    button = GbaPadButton.Y,
                    label = labelY,
                    description = descY,
                    fill = palette.faceY,
                    pressedFill = palette.faceYPressed,
                    ink = palette.faceYInk,
                    palette = palette,
                    diameter = buttonDiameter,
                    labelSize = labelSize,
                    outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.Y),
                    onPadDown = onPadDown,
                    onPadUp = onPadUp,
                    onResumeGame = onResumeGame,
                    modifier = Modifier.align(Alignment.CenterStart),
                )
            }
        }
    }
}

/** Round face key: press on down, release on up, hard-shadow face that sinks when held. */
@Composable
private fun GbaEmuRoundKey(
    button: GbaPadButton,
    label: String,
    description: String,
    fill: Color,
    pressedFill: Color,
    ink: Color,
    palette: GbaControlPalette,
    diameter: Dp,
    outcome: GbaPadPressOutcome,
    onPadDown: (GbaPadButton) -> Unit,
    onPadUp: (GbaPadButton) -> Unit,
    onResumeGame: () -> Unit,
    modifier: Modifier = Modifier,
    labelSize: TextUnit = 19.sp,
) {
    val haptics = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    var dispatched by remember { mutableStateOf(false) }
    val holdModifier = gbaEmuHoldModifier(
        enabled = outcome != GbaPadPressOutcome.IGNORE,
        onPress = {
            pressed = true
            gbaHaptic(haptics)
            when (outcome) {
                GbaPadPressOutcome.DISPATCH -> {
                    dispatched = true
                    onPadDown(button)
                }
                GbaPadPressOutcome.RESUME_ONLY -> onResumeGame()
                GbaPadPressOutcome.IGNORE -> Unit
            }
        },
        onRelease = {
            pressed = false
            if (dispatched) {
                dispatched = false
                onPadUp(button)
            }
        },
    )
    val active = pressed && dispatched
    val depth = 3.dp
    val contentShift = if (active) depth * 0.5f else depth * -0.5f
    Box(
        modifier = modifier
            .size(diameter)
            .then(holdModifier)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = description
                onClick(label = description) {
                    when (outcome) {
                        GbaPadPressOutcome.DISPATCH -> {
                            onPadDown(button)
                            onPadUp(button)
                            true
                        }
                        GbaPadPressOutcome.RESUME_ONLY -> {
                            onResumeGame()
                            true
                        }
                        GbaPadPressOutcome.IGNORE -> false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            val side = size.minDimension
            val depthPx = depth.toPx()
            val sink = if (active) depthPx else 0f
            val radius = (side - depthPx) / 2f
            val cx = size.width / 2f
            val cy = (side - depthPx) / 2f
            val border = 2.dp.toPx()
            drawCircle(color = palette.shadow, radius = radius, center = Offset(cx, cy + depthPx))
            drawCircle(
                color = if (active) pressedFill else fill,
                radius = radius,
                center = Offset(cx, cy + sink),
            )
            drawArc(
                color = palette.gloss,
                startAngle = 205f,
                sweepAngle = 65f,
                useCenter = false,
                topLeft = Offset(cx - radius * 0.62f, cy + sink - radius * 0.62f),
                size = Size(radius * 1.24f, radius * 1.24f),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
            drawCircle(
                color = palette.ink,
                radius = radius - border / 2f,
                center = Offset(cx, cy + sink),
                style = Stroke(width = border),
            )
        }
        Text(
            text = label,
            style = gbaEmuTextStyle(labelSize, labelSize * 1.26f, FontWeight.Black),
            color = ink,
            modifier = Modifier.offset(y = contentShift),
        )
    }
}

/** Rectangular hold key used for L, R, Start and Select. */
@Composable
private fun GbaEmuRectHoldKey(
    button: GbaPadButton,
    label: String,
    description: String,
    fill: Color,
    pressedFill: Color,
    ink: Color,
    palette: GbaControlPalette,
    corner: Dp,
    depth: Dp,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    letterSpacing: TextUnit,
    outcome: GbaPadPressOutcome,
    onPadDown: (GbaPadButton) -> Unit,
    onPadUp: (GbaPadButton) -> Unit,
    onResumeGame: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    var dispatched by remember { mutableStateOf(false) }
    val holdModifier = gbaEmuHoldModifier(
        enabled = outcome != GbaPadPressOutcome.IGNORE,
        onPress = {
            pressed = true
            gbaHaptic(haptics)
            when (outcome) {
                GbaPadPressOutcome.DISPATCH -> {
                    dispatched = true
                    onPadDown(button)
                }
                GbaPadPressOutcome.RESUME_ONLY -> onResumeGame()
                GbaPadPressOutcome.IGNORE -> Unit
            }
        },
        onRelease = {
            pressed = false
            if (dispatched) {
                dispatched = false
                onPadUp(button)
            }
        },
    )
    GbaEmuKeyFace(
        pressed = pressed && dispatched,
        fill = fill,
        pressedFill = pressedFill,
        palette = palette,
        corner = corner,
        depth = depth,
        modifier = modifier
            .then(holdModifier)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = description
                onClick(label = description) {
                    when (outcome) {
                        GbaPadPressOutcome.DISPATCH -> {
                            onPadDown(button)
                            onPadUp(button)
                            true
                        }
                        GbaPadPressOutcome.RESUME_ONLY -> {
                            onResumeGame()
                            true
                        }
                        GbaPadPressOutcome.IGNORE -> false
                    }
                }
            },
    ) {
        Text(
            text = label,
            style = gbaEmuTextStyle(fontSize, lineHeight, FontWeight.ExtraBold, letterSpacing),
            color = ink,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Tap key for the quick action row. Toggles show a lit face plus switch state. */
@Composable
private fun GbaEmuQuickKey(
    label: String,
    glyph: GbaEmuGlyph,
    active: Boolean,
    enabled: Boolean,
    palette: GbaControlPalette,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    checked: Boolean? = null,
    contentDescription: String? = null,
    dense: Boolean = false,
) {
    var pressed by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val tapModifier = gbaEmuTapModifier(
        enabled = enabled,
        onPressedChange = { down ->
            pressed = down
            if (down) gbaHaptic(haptics)
        },
        onTap = onTap,
    )
    val fill = if (active) palette.quickActive else palette.quick
    val pressedFill = if (active) lerp(palette.quickActive, Color.Black, 0.16f) else palette.quickPressed
    val ink = if (active) palette.quickActiveInk else palette.quickInk
    val description = contentDescription ?: label
    GbaEmuKeyFace(
        pressed = pressed && enabled,
        fill = fill,
        pressedFill = pressedFill,
        palette = palette,
        corner = if (dense) 10.dp else 14.dp,
        depth = 3.dp,
        modifier = modifier
            .then(tapModifier)
            .clearAndSetSemantics {
                role = if (checked != null) Role.Switch else Role.Button
                if (checked != null) toggleableState = ToggleableState(checked)
                this.contentDescription = description
                onClick(label = label) {
                    if (enabled) {
                        onTap()
                        true
                    } else {
                        false
                    }
                }
            },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = if (dense) 1.dp else 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            GbaEmuGlyphIcon(
                glyph = glyph,
                color = ink,
                modifier = Modifier.size(if (dense) 14.dp else 16.dp),
            )
            Spacer(Modifier.height(if (dense) 1.dp else 2.dp))
            Text(
                text = label,
                style = if (dense) gbaEmuTextStyle(8.5.sp, 10.5.sp, FontWeight.ExtraBold)
                else gbaEmuTextStyle(11.5.sp, 14.sp, FontWeight.ExtraBold),
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Centre Look up key: scans the game screen, same as tapping the LCD. */
@Composable
private fun GbaEmuLookUpPill(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    onTapGame: () -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val outcome = GbaEmulatorUiLogic.gameTapOutcome(state)
    val enabled = outcome == GbaGameTapOutcome.LOOKUP
    val label = stringResource(R.string.gba_pad_look_up)
    var pressed by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val tapModifier = gbaEmuTapModifier(
        enabled = enabled,
        onPressedChange = { down ->
            pressed = down
            if (down) gbaHaptic(haptics)
        },
        onTap = onTapGame,
    )
    val face = palette.quickActive
    val facePressed = lerp(palette.quickActive, Color.Black, 0.18f)
    val ink = palette.quickActiveInk
    GbaEmuKeyFace(
        pressed = pressed && enabled,
        fill = face,
        pressedFill = facePressed,
        palette = palette,
        corner = if (compact) 16.dp else 20.dp,
        depth = 3.dp,
        modifier = modifier
            .then(tapModifier)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = label
                onClick(label = label) {
                    if (enabled) {
                        onTapGame()
                        true
                    } else {
                        false
                    }
                }
            },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 1.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            GbaEmuGlyphIcon(
                glyph = GbaEmuGlyph.LOOK_UP,
                color = ink,
                modifier = Modifier.size(if (compact) 15.dp else 18.dp),
            )
            Spacer(Modifier.height(if (compact) 1.dp else 2.dp))
            Text(
                text = label,
                style = if (compact) gbaEmuTextStyle(8.sp, 10.sp, FontWeight.ExtraBold)
                else gbaEmuTextStyle(9.5.sp, 11.5.sp, FontWeight.ExtraBold),
                color = ink,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Key face drawing and pointer modifiers
// ---------------------------------------------------------------------------

/**
 * Rounded key face with a hard offset shadow. The drawn face occupies the top
 * `height - depth`, and the content is centred on the face and follows it when
 * the key is pressed. Callers always pass an explicit width or let the key wrap
 * its content horizontally.
 */
@Composable
private fun GbaEmuKeyFace(
    pressed: Boolean,
    fill: Color,
    pressedFill: Color,
    palette: GbaControlPalette,
    corner: Dp,
    depth: Dp,
    modifier: Modifier = Modifier,
    gloss: Boolean = true,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val contentShift = if (pressed) depth * 0.5f else depth * -0.5f
    Box(
        modifier = modifier.drawBehind {
            drawGbaEmuKeyFace(
                pressed = pressed,
                fill = fill,
                pressedFill = pressedFill,
                palette = palette,
                cornerPx = corner.toPx(),
                depthPx = depth.toPx(),
                gloss = gloss,
            )
        },
        contentAlignment = contentAlignment,
    ) {
        Box(
            modifier = Modifier.offset(y = contentShift),
            contentAlignment = contentAlignment,
            content = content,
        )
    }
}

private fun DrawScope.drawGbaEmuKeyFace(
    pressed: Boolean,
    fill: Color,
    pressedFill: Color,
    palette: GbaControlPalette,
    cornerPx: Float,
    depthPx: Float,
    gloss: Boolean,
) {
    val width = size.width
    val faceHeight = size.height - depthPx
    if (width <= 0f || faceHeight <= 0f) return
    val clampedCorner = cornerPx.coerceAtMost(faceHeight / 2f).coerceAtMost(width / 2f)
    val radius = CornerRadius(clampedCorner, clampedCorner)
    val border = 2.dp.toPx()
    val sink = if (pressed) depthPx else 0f

    // Hard offset shadow, then the face (which covers the shadow while pressed).
    drawRoundRect(
        color = palette.shadow,
        topLeft = Offset(0f, depthPx),
        size = Size(width, faceHeight),
        cornerRadius = radius,
    )
    drawRoundRect(
        color = if (pressed) pressedFill else fill,
        topLeft = Offset(0f, sink),
        size = Size(width, faceHeight),
        cornerRadius = radius,
    )
    if (gloss && width > clampedCorner * 2.6f) {
        val lineY = sink + border + 1.dp.toPx()
        drawLine(
            color = palette.gloss,
            start = Offset(clampedCorner + border, lineY),
            end = Offset(width - clampedCorner - border, lineY),
            strokeWidth = 1.5.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
    drawRoundRect(
        color = palette.ink,
        topLeft = Offset(border / 2f, sink + border / 2f),
        size = Size(width - border, faceHeight - border),
        cornerRadius = radius,
        style = Stroke(width = border),
    )
}

/** Tap gesture with press feedback (fires on tap, not on press) and cancellation cleanup. */
@Composable
private fun gbaEmuTapModifier(
    enabled: Boolean,
    onPressedChange: (Boolean) -> Unit,
    onTap: () -> Unit,
): Modifier {
    val currentPressed by rememberUpdatedState(onPressedChange)
    val currentTap by rememberUpdatedState(onTap)
    return Modifier.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            currentPressed(true)
            try {
                var upInside = false
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    change.consume()
                    if (!change.pressed) {
                        upInside = change.position.x >= 0f && change.position.x <= size.width.toFloat() &&
                            change.position.y >= 0f && change.position.y <= size.height.toFloat()
                        break
                    }
                }
                if (upInside) currentTap()
            } finally {
                currentPressed(false)
            }
        }
    }
}

/**
 * Hold gesture: press on the first finger down, release when every finger on
 * the key is up. When the modifier restarts (key disabled or removed mid-press)
 * the coroutine is cancelled and the finally block releases the held key so the
 * emulator never sees a stuck button.
 */
@Composable
private fun gbaEmuHoldModifier(
    enabled: Boolean,
    onPress: () -> Unit,
    onRelease: () -> Unit,
): Modifier {
    val currentPress by rememberUpdatedState(onPress)
    val currentRelease by rememberUpdatedState(onRelease)
    return Modifier.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        awaitPointerEventScope {
            val held = mutableSetOf<PointerId>()
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    for (change in event.changes) {
                        if (change.pressed) {
                            change.consume()
                            if (!change.previousPressed) {
                                held.add(change.id)
                                if (held.size == 1) currentPress()
                            }
                        } else if (change.previousPressed) {
                            change.consume()
                            if (held.remove(change.id) && held.isEmpty()) currentRelease()
                        }
                    }
                }
            } finally {
                if (held.isNotEmpty()) {
                    held.clear()
                    currentRelease()
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Drawn glyphs (no drawable or third-party icon dependency)
// ---------------------------------------------------------------------------

private enum class GbaEmuGlyph { SAVES, SOUND_ON, SOUND_OFF, FAST_FORWARD, CHEATS, LOOK_UP, PAUSE }

@Composable
private fun GbaEmuGlyphIcon(
    glyph: GbaEmuGlyph,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val unit = size.minDimension / 24f
        val ox = (size.width - 24f * unit) / 2f
        val oy = (size.height - 24f * unit) / 2f
        fun x(value: Float): Float = ox + value * unit
        fun y(value: Float): Float = oy + value * unit
        fun point(px: Float, py: Float): Offset = Offset(x(px), y(py))

        when (glyph) {
            GbaEmuGlyph.SAVES -> {
                drawRoundRect(
                    color = color,
                    topLeft = point(3f, 3f),
                    size = Size(18f * unit, 18f * unit),
                    cornerRadius = CornerRadius(2.5f * unit, 2.5f * unit),
                    style = Stroke(width = 2.4f * unit),
                )
                drawRect(color = color, topLeft = point(8f, 4.5f), size = Size(8f * unit, 5f * unit))
                drawRoundRect(
                    color = color,
                    topLeft = point(6.5f, 13f),
                    size = Size(11f * unit, 7f * unit),
                    cornerRadius = CornerRadius(1.5f * unit, 1.5f * unit),
                    style = Stroke(width = 2f * unit),
                )
            }
            GbaEmuGlyph.SOUND_ON, GbaEmuGlyph.SOUND_OFF -> {
                val speaker = Path().apply {
                    moveTo(x(3f), y(9f))
                    lineTo(x(7f), y(9f))
                    lineTo(x(12f), y(4.5f))
                    lineTo(x(12f), y(19.5f))
                    lineTo(x(7f), y(15f))
                    lineTo(x(3f), y(15f))
                    close()
                }
                drawPath(speaker, color)
                if (glyph == GbaEmuGlyph.SOUND_ON) {
                    drawArc(
                        color = color,
                        startAngle = -55f,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = point(10f, 6.5f),
                        size = Size(9f * unit, 11f * unit),
                        style = Stroke(width = 2.2f * unit, cap = StrokeCap.Round),
                    )
                } else {
                    drawLine(color, point(15f, 9f), point(21f, 15f), 2.3f * unit, StrokeCap.Round)
                    drawLine(color, point(21f, 9f), point(15f, 15f), 2.3f * unit, StrokeCap.Round)
                }
            }
            GbaEmuGlyph.FAST_FORWARD -> {
                val first = Path().apply {
                    moveTo(x(3.5f), y(5f))
                    lineTo(x(11.5f), y(12f))
                    lineTo(x(3.5f), y(19f))
                    close()
                }
                val second = Path().apply {
                    moveTo(x(12.5f), y(5f))
                    lineTo(x(20.5f), y(12f))
                    lineTo(x(12.5f), y(19f))
                    close()
                }
                drawPath(first, color)
                drawPath(second, color)
            }
            GbaEmuGlyph.CHEATS -> {
                val sparkle = Path().apply {
                    moveTo(x(12f), y(2.5f))
                    lineTo(x(14.4f), y(9.6f))
                    lineTo(x(21.5f), y(12f))
                    lineTo(x(14.4f), y(14.4f))
                    lineTo(x(12f), y(21.5f))
                    lineTo(x(9.6f), y(14.4f))
                    lineTo(x(2.5f), y(12f))
                    lineTo(x(9.6f), y(9.6f))
                    close()
                }
                drawPath(sparkle, color)
            }
            GbaEmuGlyph.LOOK_UP -> {
                drawCircle(
                    color = color,
                    radius = 6.2f * unit,
                    center = point(10.5f, 10.5f),
                    style = Stroke(width = 2.6f * unit),
                )
                drawLine(
                    color = color,
                    start = point(15.2f, 15.2f),
                    end = point(20.5f, 20.5f),
                    strokeWidth = 3f * unit,
                    cap = StrokeCap.Round,
                )
            }
            GbaEmuGlyph.PAUSE -> {
                drawRoundRect(
                    color = color,
                    topLeft = point(6f, 4.5f),
                    size = Size(4.6f * unit, 15f * unit),
                    cornerRadius = CornerRadius(1.6f * unit, 1.6f * unit),
                )
                drawRoundRect(
                    color = color,
                    topLeft = point(13.4f, 4.5f),
                    size = Size(4.6f * unit, 15f * unit),
                    cornerRadius = CornerRadius(1.6f * unit, 1.6f * unit),
                )
            }
        }
    }
}

@Composable
private fun GbaEmuMenuGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val unit = size.minDimension / 24f
        val ox = (size.width - 24f * unit) / 2f
        val oy = (size.height - 24f * unit) / 2f
        val stroke = 2.6f * unit
        listOf(6.5f, 12f, 17.5f).forEach { lineY ->
            drawLine(
                color = color,
                start = Offset(ox + 4f * unit, oy + lineY * unit),
                end = Offset(ox + 20f * unit, oy + lineY * unit),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun GbaEmuGlobeGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val radius = size.minDimension / 2f - 1.dp.toPx()
        val center = Offset(size.width / 2f, size.height / 2f)
        val stroke = 1.6.dp.toPx()
        drawCircle(color = color, radius = radius, center = center, style = Stroke(width = stroke))
        drawLine(
            color = color,
            start = Offset(center.x - radius, center.y),
            end = Offset(center.x + radius, center.y),
            strokeWidth = stroke,
        )
        drawOval(
            color = color,
            topLeft = Offset(center.x - radius * 0.5f, center.y - radius),
            size = Size(radius, radius * 2f),
            style = Stroke(width = stroke),
        )
    }
}
