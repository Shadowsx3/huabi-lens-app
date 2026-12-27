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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import com.huabi.lens.ui.FuriganaSpan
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
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalConfiguration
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
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroStyle
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroSupportChevron
import com.huabi.lens.ui.retro.RetroWallpaper
import com.huabi.lens.ui.retro.RetroWindow
import com.huabi.lens.ui.retro.retroHardCase
import kotlinx.coroutines.delay

// ---------------------------------------------------------------------------
// Public models
// ---------------------------------------------------------------------------

/** Every physical pad button the control deck can send to the emulator. */
enum class GbaPadButton { UP, DOWN, LEFT, RIGHT, A, B, L, R, START, SELECT }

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
)

/** One scanned line kept in the in-session dialogue log. */
data class GbaDialogLogEntry(
    val id: Int,
    val sourceText: String,
    val translation: String? = null,
    val translationFailed: Boolean = false,
    val languageLabel: String = "",
    val languageCode: String = "",
    val sameLanguage: Boolean = false,
    val words: List<GbaWordChip> = emptyList(),
    val grammarNotes: List<GbaGrammarNote> = emptyList(),
    val sourcePieces: List<GbaTextAnalyzer.SourcePiece> = emptyList(),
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
    val translation: String? = null,
    val translationLoading: Boolean = false,
    val translationFailed: Boolean = false,
    /** Source text is already in the app's translation language. */
    val sameLanguage: Boolean = false,
    val words: List<GbaWordChip> = emptyList(),
    val selectedWordId: Int? = null,
    val grammarNotes: List<GbaGrammarNote> = emptyList(),
    /** Ruby-annotated, token-linked source runs (falls back to sourceText). */
    val sourcePieces: List<GbaTextAnalyzer.SourcePiece> = emptyList(),
    val languageLabel: String = "",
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
    onExpandLookup: () -> Unit,
    onCollapseLookup: () -> Unit,
    onPadDown: (GbaPadButton) -> Unit,
    onPadUp: (GbaPadButton) -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val palette = remember(controlTheme) { GbaEmulatorUiLogic.deckPalette(controlTheme) }
    SideEffect { GbaHaptics.enabled = state.hapticsEnabled }
    val actions = GbaEmuActions(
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
        onExpandLookup = onExpandLookup,
        onCollapseLookup = onCollapseLookup,
        onPadDown = onPadDown,
        onPadUp = onPadUp,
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
                                                compact = true,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        } else {
                                            GbaEmuIdleDock(
                                                state = state,
                                                palette = palette,
                                                actions = actions,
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
                                        compact = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 3.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        val deckReserve = if (baseCompact) 304.dp else 346.dp
                        val lcdHeightBudget = if (readingMode) {
                            boxMaxHeight * 0.42f
                        } else {
                            // Leave room for the full control deck and the
                            // console readout even on short windows, so the
                            // peek card can never be squeezed to zero height.
                            minOf(
                                boxMaxHeight * 0.42f,
                                (boxMaxHeight - deckReserve - 88.dp - 48.dp).coerceAtLeast(96.dp),
                            )
                        }
                        Column(Modifier.fillMaxSize()) {
                            GbaEmuStage(
                                gameView = gameView,
                                state = state,
                                palette = palette,
                                actions = actions,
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
                                                    compact = false,
                                                    modifier = readoutModifier,
                                                )
                                            } else {
                                                GbaEmuIdleDock(
                                                    state = state,
                                                    palette = palette,
                                                    actions = actions,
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
                                            compact = baseCompact,
                                            modifier = readoutModifier,
                                        )
                                    } else {
                                        GbaEmuIdleDock(
                                            state = state,
                                            palette = palette,
                                            actions = actions,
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
                                    compact = baseCompact,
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

/** Callback bundle passed to the private stage, panel and deck composables. */
private class GbaEmuActions(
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
    val onExpandLookup: () -> Unit,
    val onCollapseLookup: () -> Unit,
    val onPadDown: (GbaPadButton) -> Unit,
    val onPadUp: (GbaPadButton) -> Unit,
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
    lcdHeightBudget: Dp,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        GbaEmuHeaderRow(state = state, palette = palette, actions = actions)
        GbaEmuLcdScreen(
            gameView = gameView,
            state = state,
            palette = palette,
            lcdHeightBudget = lcdHeightBudget,
            onTapGame = actions.onTapGame,
        )
    }
}

/** Top strip: back, title and status line, dialogue log and game menu. */
@Composable
private fun GbaEmuHeaderRow(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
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
                )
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

/** LCD bezel with the 3:2 game screen, glass overlay and scan tap layer. */
@Composable
private fun GbaEmuLcdScreen(
    gameView: @Composable () -> Unit,
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    lcdHeightBudget: Dp,
    onTapGame: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        // The bezel adds a 2dp border and 2dp lip on each side, so the 3:2
        // LCD is sized against the width left inside them. On phones the
        // width is the limit; the height budget only steps in for short or
        // wide windows so the deck or the reading panel keeps its room.
        val maxLcdWidth = maxWidth - 8.dp
        val lcdWidth = minOf(maxLcdWidth, lcdHeightBudget * 1.5f).coerceAtLeast(120.dp)
        val lcdHeight = lcdWidth * (2f / 3f)
        val bezelShape = RoundedCornerShape(9.dp)
        Box(
            modifier = Modifier
                .clip(bezelShape)
                .background(palette.bezel)
                .border(1.5.dp, palette.ink, bezelShape)
                .padding(2.dp),
        ) {
            val lcdShape = RoundedCornerShape(6.dp)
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
                // Transparent tap layer above the game view. A ready game
                // always scans on tap, even when the reading panel is
                // already open, so one more tap reads another screen.
                val tapOutcome = GbaEmulatorUiLogic.gameTapOutcome(state)
                val currentOnTapGame by rememberUpdatedState(onTapGame)
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(tapOutcome) {
                            detectTapGestures(
                                onTap = {
                                    if (tapOutcome == GbaGameTapOutcome.LOOKUP) currentOnTapGame()
                                },
                            )
                        },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Switch-style console for tablets and wide windows
// ---------------------------------------------------------------------------

/**
 * Wide-screen console for tablets and large windows, Switch style: the game
 * LCD sits in the middle with a controller wing on each side, like a handheld
 * with detachable controllers. Idle, peek and reading modes all keep the
 * wings beside the screen, so the pad never leaves the player's thumbs and
 * the lookup panel opens between them instead of pushing the controls off
 * the bottom.
 *
 * In portrait the tablet is tall enough for the phone-style big screen:
 * the LCD spans the shell width at the top and the wings flank the readout
 * or reader panel beneath it. In landscape the wings flank the LCD itself.
 */
@Composable
private fun GbaEmuSwitchConsole(
    gameView: @Composable () -> Unit,
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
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
            GbaEmuHeaderRow(state = state, palette = palette, actions = actions)
            if (stacked) {
                GbaEmuLcdScreen(
                    gameView = gameView,
                    state = state,
                    palette = palette,
                    lcdHeightBudget = stackedLcdBudget,
                    onTapGame = actions.onTapGame,
                )
                Spacer(Modifier.height(4.dp))
                GbaEmuSwitchWingRow(
                    gameView = gameView,
                    state = state,
                    palette = palette,
                    actions = actions,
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
    readingMode: Boolean,
    wingWidth: Dp,
    showLcdInCenter: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(wingWidth)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            GbaEmuSwitchLeftWing(
                state = state,
                palette = palette,
                actions = actions,
                wingWidth = wingWidth,
            )
        }
        GbaEmuSwitchCenter(
            gameView = gameView,
            state = state,
            palette = palette,
            actions = actions,
            readingMode = readingMode,
            showLcd = showLcdInCenter,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        )
        Box(
            modifier = Modifier
                .width(wingWidth)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            GbaEmuSwitchRightWing(
                state = state,
                palette = palette,
                actions = actions,
                wingWidth = wingWidth,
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
                    lcdHeightBudget = lcdHeightBudget,
                    onTapGame = actions.onTapGame,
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

/** Left wing: L shoulder, 8-way D-pad and the Select / Start pair. */
@Composable
private fun GbaEmuSwitchLeftWing(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    wingWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val keyWidth = (wingWidth - 24.dp).coerceAtLeast(80.dp)
    val padSize = keyWidth
    val pillWidth = ((keyWidth - 8.dp) / 2).coerceAtLeast(40.dp)
    val pillFont = if (pillWidth < 68.dp) 9.sp else 10.5.sp
    val keyHeight = 52.dp
    val pillHeight = 48.dp
    GbaEmuSwitchWingFrame(
        palette = palette,
        modifier = modifier.width(wingWidth),
    ) {
        GbaEmuRectHoldKey(
            button = GbaPadButton.L,
            label = stringResource(R.string.gba_pad_btn_l),
            description = stringResource(R.string.gba_pad_cd_l),
            fill = palette.shoulder,
            pressedFill = palette.shoulderPressed,
            ink = palette.shoulderInk,
            palette = palette,
            corner = 17.dp,
            depth = 3.dp,
            fontSize = 16.sp,
            lineHeight = 18.sp,
            letterSpacing = 1.5.sp,
            outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.L),
            onPadDown = actions.onPadDown,
            onPadUp = actions.onPadUp,
            onResumeGame = actions.onResumeGame,
            modifier = Modifier
                .width(keyWidth)
                .height(keyHeight),
        )
        Spacer(Modifier.height(16.dp))
        GbaEmuDPad(
            state = state,
            palette = palette,
            padSize = padSize,
            onPadDown = actions.onPadDown,
            onPadUp = actions.onPadUp,
            onResumeGame = actions.onResumeGame,
        )
        Spacer(Modifier.height(16.dp))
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
                    .height(pillHeight),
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
                    .height(pillHeight),
            )
        }
        Spacer(Modifier.height(8.dp))
        GbaEmuQuickPair(
            state = state,
            palette = palette,
            actions = actions,
            onLeft = true,
            modifier = Modifier.width(keyWidth),
        )
    }
}

/** Right wing: R shoulder, A/B cluster, Look up key and the Sound / Fast toggles. */
@Composable
private fun GbaEmuSwitchRightWing(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    actions: GbaEmuActions,
    wingWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val keyWidth = (wingWidth - 24.dp).coerceAtLeast(80.dp)
    val clusterSize = keyWidth
    val faceDiameter = (clusterSize * 0.42f).coerceIn(44.dp, 86.dp)
    val lookUpWidth = (clusterSize * 0.64f).coerceAtLeast(72.dp)
    val keyHeight = 52.dp
    GbaEmuSwitchWingFrame(
        palette = palette,
        modifier = modifier.width(wingWidth),
    ) {
        GbaEmuRectHoldKey(
            button = GbaPadButton.R,
            label = stringResource(R.string.gba_pad_btn_r),
            description = stringResource(R.string.gba_pad_cd_r),
            fill = palette.shoulder,
            pressedFill = palette.shoulderPressed,
            ink = palette.shoulderInk,
            palette = palette,
            corner = 17.dp,
            depth = 3.dp,
            fontSize = 16.sp,
            lineHeight = 18.sp,
            letterSpacing = 1.5.sp,
            outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.R),
            onPadDown = actions.onPadDown,
            onPadUp = actions.onPadUp,
            onResumeGame = actions.onResumeGame,
            modifier = Modifier
                .width(keyWidth)
                .height(keyHeight),
        )
        Spacer(Modifier.height(16.dp))
        GbaEmuFaceCluster(
            state = state,
            palette = palette,
            clusterSize = clusterSize,
            buttonDiameter = faceDiameter,
            onPadDown = actions.onPadDown,
            onPadUp = actions.onPadUp,
            onResumeGame = actions.onResumeGame,
        )
        Spacer(Modifier.height(16.dp))
        GbaEmuLookUpPill(
            state = state,
            palette = palette,
            onTapGame = actions.onTapGame,
            modifier = Modifier
                .width(lookUpWidth)
                .height(48.dp),
        )
        Spacer(Modifier.height(8.dp))
        GbaEmuQuickPair(
            state = state,
            palette = palette,
            actions = actions,
            onLeft = false,
            modifier = Modifier.width(keyWidth),
        )
    }
}

/** Recessed controller panel that holds one wing's keys. */
@Composable
private fun GbaEmuSwitchWingFrame(
    palette: GbaControlPalette,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.shellDeep.copy(alpha = 0.34f))
            .border(1.5.dp, palette.ink.copy(alpha = 0.55f), shape)
            .padding(horizontal = 8.dp, vertical = 14.dp),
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
    val selected = GbaEmulatorUiLogic.selectedWord(panel.words, panel.selectedWordId) ?: return
    val line = selected.lineBox ?: selected.box ?: return
    val word = selected.box
    val glow = palette.screenAccent
    Canvas(modifier) {
        fun rr(b: GbaTextAnalyzer.NormBox): androidx.compose.ui.geometry.Rect? {
            val l = b.left.coerceIn(0f, 1f) * size.width
            val t = b.top.coerceIn(0f, 1f) * size.height
            val r = b.right.coerceIn(0f, 1f) * size.width
            val bo = b.bottom.coerceIn(0f, 1f) * size.height
            if (r <= l || bo <= t) return null
            return androidx.compose.ui.geometry.Rect(l, t, r, bo)
        }
        fun halo(rect: androidx.compose.ui.geometry.Rect, radius: Float, strength: Float) {
            val padded = rect.inflate(2.4.dp.toPx())
            val topLeft = Offset(padded.left, padded.top)
            val sz = Size(padded.width, padded.height)
            drawRoundRect(color = glow.copy(alpha = 0.10f * strength), topLeft = topLeft, size = sz,
                cornerRadius = CornerRadius(radius), style = androidx.compose.ui.graphics.drawscope.Fill)
            drawRoundRect(color = glow.copy(alpha = 0.22f * strength), topLeft = topLeft, size = sz,
                cornerRadius = CornerRadius(radius), style = Stroke(width = 5.5.dp.toPx()))
            drawRoundRect(color = glow.copy(alpha = 0.48f * strength), topLeft = topLeft, size = sz,
                cornerRadius = CornerRadius(radius), style = Stroke(width = 2.8.dp.toPx()))
            drawRoundRect(color = Color.White.copy(alpha = 0.82f * strength), topLeft = topLeft, size = sz,
                cornerRadius = CornerRadius(radius), style = Stroke(width = 1.1.dp.toPx()))
        }
        rr(line)?.let { halo(it, 5.dp.toPx(), 0.85f) }
        if (word != null) rr(word)?.let { halo(it, 4.dp.toPx(), 1f) }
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
    GbaEmuKeyFace(
        pressed = pressed,
        fill = palette.shellDeep,
        pressedFill = lerp(palette.shellDeep, Color.Black, 0.25f),
        palette = palette,
        corner = 12.dp,
        depth = 3.dp,
        gloss = false,
        modifier = modifier
            .size(38.dp)
            .then(tapModifier)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = description
                onClick(label = description) {
                    onTap()
                    true
                }
            },
    ) {
        glyph(palette.shellText)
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
                        onSelectWord = actions.onSelectWord,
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
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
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
            text = entry.sourceText,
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
            .height(34.dp)
            .clip(shape)
            .background(if (pressed) retro.accent.copy(alpha = 0.8f) else retro.accent)
            .border(1.5.dp, retro.ink, shape)
            .then(tapModifier)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = label
                onClick(label = label) {
                    onResume()
                    true
                }
            }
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
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(13.dp)
    val enabled = state.ready && state.errorMessage == null
    val title = stringResource(R.string.gba_dock_title)
    val hint = stringResource(R.string.gba_dock_hint)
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

/**
 * Rich lookup readout shown after a scan and between the game screen and the
 * control deck. A compact header carries the word + reading (or "On screen"),
 * a small search badge and the top-right Open pill; tabs below switch between
 * Word, Sentence, Kanji and Grammar so each view gets the full card height.
 * The active tab defaults to Word when a word is focused, otherwise Sentence.
 */
private enum class GbaPeekTab { WORD, SENTENCE, KANJI, GRAMMAR }

@Composable
private fun GbaEmuPeekDock(
    panel: GbaLookupPanelState,
    palette: GbaControlPalette,
    onExpand: () -> Unit,
    onResume: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onSelectWord: ((Int) -> Unit)? = null,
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
    val busy = if (wordFocus) selected!!.loading else panel.loading || panel.translationLoading
    val errorTint = Color(0xFFFF8A7A)
    val muted = palette.lcdInk.copy(alpha = 0.84f)
    val faint = palette.lcdInk.copy(alpha = 0.74f)
    val openLabel = stringResource(R.string.gba_peek_open)
    val headerTitle = when {
        failed -> stringResource(R.string.gba_lookup_error_title)
        panel.loading -> stringResource(R.string.gba_reading_screen)
        else -> stringResource(R.string.gba_source_label)
    }
    val translationLine = when {
        panel.error != null -> null
        panel.loading -> null
        panel.sameLanguage -> stringResource(R.string.gba_translation_same_language)
        panel.translationLoading -> stringResource(R.string.gba_translating)
        !panel.translation.isNullOrBlank() -> panel.translation
        panel.translationFailed -> stringResource(R.string.gba_translation_failed)
        else -> null
    }
    var tabOverride by remember(panel.sourceText, panel.selectedWordId, selected?.kanji?.size, selected?.forms?.size) {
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
            // has no Kanji tab, and Grammar appears for conjugation forms or
            // sentence notes.
            if (hasKanji) add(GbaPeekTab.KANJI)
            if (hasForms || panel.grammarNotes.isNotEmpty()) add(GbaPeekTab.GRAMMAR)
        }
        else -> buildList {
            add(GbaPeekTab.SENTENCE)
            if (panel.grammarNotes.isNotEmpty()) add(GbaPeekTab.GRAMMAR)
        }
    }
    val activeTab = (tabOverride ?: if (wordFocus) GbaPeekTab.WORD else GbaPeekTab.SENTENCE)
        .takeIf { it in tabs } ?: tabs.firstOrNull() ?: GbaPeekTab.SENTENCE
    val badgeSize = if (dense) 22.dp else 27.dp
    val hPad = if (dense) 9.dp else 12.dp
    val vPad = if (dense) 6.dp else 9.dp

    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.bezel)
            .border(2.dp, palette.ink, shape)
            .clickable(role = Role.Button, onClick = onExpand)
            .padding(horizontal = hPad, vertical = vPad),
    ) {
        // Header: small inline search badge, word + reading or "On screen",
        // and the compact Open pill tucked top-right.
        Row(verticalAlignment = Alignment.CenterVertically) {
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
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        text = selected!!.surface,
                        style = if (dense) gbaEmuTextStyle(15.sp, 18.sp, FontWeight.ExtraBold)
                        else gbaEmuTextStyle(17.sp, 21.sp, FontWeight.ExtraBold),
                        color = palette.lcdInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (selected.reading.isNotBlank() && selected.reading != selected.surface) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = selected.reading,
                            style = if (dense) gbaEmuTextStyle(10.5.sp, 13.sp, FontWeight.Bold)
                            else gbaEmuTextStyle(12.sp, 15.sp, FontWeight.Bold),
                            color = muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 1.dp),
                        )
                    }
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
            Spacer(Modifier.width(4.dp))
            if (onResume != null) {
                GbaEmuPeekResumePill(onResume = onResume, palette = palette, dense = dense)
                Spacer(Modifier.width(4.dp))
            }
            GbaEmuPeekOpenPill(openLabel, palette, dense)
        }

        if (tabs.isNotEmpty()) {
            Spacer(Modifier.height(3.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                tabs.forEach { tab ->
                    GbaEmuPeekTabChip(
                        label = peekTabLabel(tab),
                        selected = tab == activeTab,
                        palette = palette,
                        dense = dense,
                        onTap = { tabOverride = tab },
                    )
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
                        Text(
                            text = defText,
                            style = if (dense) gbaEmuTextStyle(12.sp, 17.sp) else gbaEmuTextStyle(13.sp, 18.sp),
                            color = palette.lcdInk,
                            maxLines = if (dense) 4 else 8,
                            overflow = TextOverflow.Ellipsis,
                        )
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
                                style = if (dense) gbaEmuTextStyle(10.5.sp, 14.sp, FontWeight.Bold)
                                else gbaEmuTextStyle(11.5.sp, 15.sp, FontWeight.Bold),
                                color = faint,
                                maxLines = if (dense) 3 else 5,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        // Keep the word in context on the same tab: one compact
                        // sentence + translation line below the definition so the
                        // most useful facts are visible without switching tabs.
                        if (panel.sourceText.isNotBlank()) {
                            Spacer(Modifier.height(3.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(palette.lcdInk.copy(alpha = 0.16f)),
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = panel.sourceText,
                                style = if (dense) gbaEmuTextStyle(10.5.sp, 14.sp, FontWeight.Bold)
                                else gbaEmuTextStyle(12.sp, 16.sp, FontWeight.Bold),
                                color = muted,
                                maxLines = if (dense) 2 else 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!translationLine.isNullOrBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = translationLine,
                                    style = if (dense) gbaEmuTextStyle(10.5.sp, 14.sp)
                                    else gbaEmuTextStyle(11.5.sp, 15.sp),
                                    color = palette.lcdInk.copy(alpha = 0.80f),
                                    maxLines = if (dense) 2 else 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (panel.translationFailed && onRetry != null) {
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
                }
                GbaPeekTab.SENTENCE -> {
                    if (panel.sourceText.isNotBlank()) {
                        Text(
                            text = panel.sourceText,
                            style = if (dense) gbaEmuTextStyle(11.5.sp, 16.sp, FontWeight.ExtraBold)
                            else gbaEmuTextStyle(13.5.sp, 19.sp, FontWeight.ExtraBold),
                            color = palette.lcdInk,
                            maxLines = if (dense) 4 else 6,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.gba_source_empty),
                            style = if (dense) gbaEmuTextStyle(11.5.sp, 16.sp) else gbaEmuTextStyle(13.sp, 18.sp),
                            color = muted,
                        )
                    }
                    if (!translationLine.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = translationLine,
                            style = if (dense) gbaEmuTextStyle(10.5.sp, 14.sp) else gbaEmuTextStyle(12.sp, 16.sp),
                            color = muted,
                            maxLines = if (dense) 4 else 6,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (panel.translationFailed && onRetry != null) {
                        Spacer(Modifier.height(3.dp))
                        GbaEmuPeekInlineAction(
                            label = stringResource(R.string.gba_translation_retry),
                            palette = palette,
                            dense = dense,
                            onTap = onRetry,
                        )
                    }
                    if (panel.words.isNotEmpty() && onSelectWord != null) {
                        Spacer(Modifier.height(5.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            panel.words.forEach { word ->
                                key(word.id) {
                                    GbaEmuPeekWordChip(
                                        word = word,
                                        selected = word.id == panel.selectedWordId,
                                        palette = palette,
                                        dense = dense,
                                        onTap = { onSelectWord.invoke(word.id) },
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
                    if (forms.isEmpty() && panel.grammarNotes.isEmpty()) {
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
                                if (panel.grammarNotes.isNotEmpty()) {
                                    Spacer(Modifier.height(2.dp))
                                }
                            }
                            if (panel.grammarNotes.isNotEmpty()) {
                                Text(
                                    text = stringResource(R.string.gba_peek_grammar_heading),
                                    style = gbaEmuTextStyle(if (dense) 9.5.sp else 11.sp, 12.sp, FontWeight.ExtraBold, 0.8.sp),
                                    color = faint,
                                )
                            }
                            panel.grammarNotes.take(6).forEach { note ->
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
            .clickable(role = Role.Tab, onClick = onTap)
            .padding(
                horizontal = if (dense) 6.dp else 8.dp,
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
private fun GbaEmuPeekOpenPill(label: String, palette: GbaControlPalette, dense: Boolean) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(palette.screenAccent)
            .border(1.5.dp, palette.ink, RoundedCornerShape(9.dp))
            .padding(
                start = if (dense) 6.dp else 8.dp,
                end = if (dense) 2.dp else 3.dp,
                top = if (dense) 2.dp else 3.dp,
                bottom = if (dense) 2.dp else 3.dp,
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
            .clickable(role = Role.Button, onClick = onTap)
            .padding(horizontal = if (dense) 6.dp else 8.dp, vertical = if (dense) 2.dp else 3.dp),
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
            .clickable(role = Role.Button, onClick = onResume)
            .padding(
                horizontal = if (dense) 6.dp else 8.dp,
                vertical = if (dense) 2.dp else 3.dp,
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
    Row(
        modifier = Modifier
            .clip(shape)
            .background(fill)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) palette.ink else palette.lcdInk.copy(alpha = 0.32f), shape)
            .clickable(role = Role.Button, onClick = onTap)
            .padding(horizontal = if (dense) 6.dp else 8.dp, vertical = if (dense) 2.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = word.surface,
            style = gbaEmuTextStyle(if (dense) 10.5.sp else 12.sp, 14.sp, FontWeight.Bold),
            color = ink,
            maxLines = 1,
        )
        if (word.reading.isNotBlank()) {
            Spacer(Modifier.width(4.dp))
            Text(
                text = word.reading,
                style = gbaEmuTextStyle(if (dense) 8.5.sp else 10.sp, 12.sp, FontWeight.Bold),
                color = ink.copy(alpha = 0.65f),
                maxLines = 1,
            )
        }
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
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val currentOnSelect by rememberUpdatedState(onSelectWord)
    val display = remember(pieces, fallbackText) {
        if (pieces.isNotEmpty()) pieces else listOf(GbaTextAnalyzer.SourcePiece(fallbackText))
    }
    val textColor = retro.text.toArgb()
    val selectColor = retro.accent.copy(alpha = 0.28f).toArgb()
    AndroidView(
        modifier = modifier.fillMaxWidth(),
        factory = { ctx ->
            TextView(ctx).apply {
                textSize = 16f
                includeFontPadding = false
                setLineSpacing(0f, 1.55f)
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

/** Result panel: source text, translation, word chips, selected definition and grammar. */
@Composable
private fun GbaEmuResultContent(
    panel: GbaLookupPanelState,
    onCopyTranslation: () -> Unit,
    onCopySource: () -> Unit,
    onRetryLookup: () -> Unit,
    onSelectWord: (Int) -> Unit,
    onOpenWordEntry: (Int) -> Unit,
    onOpenLog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    var openGrammarId by remember(panel.sourceText, panel.grammarNotes) { mutableStateOf<String?>(null) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GbaEmuSectionCard(
            label = stringResource(R.string.gba_source_label),
            trailing = if (panel.sourceText.isNotBlank()) {
                {
                    GbaEmuCopyAction(
                        content = panel.sourceText,
                        description = stringResource(R.string.cd_copy_source_text),
                        onCopy = onCopySource,
                    )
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
                GbaEmuAnnotatedSource(
                    pieces = panel.sourcePieces,
                    fallbackText = panel.sourceText,
                    selectedTokenId = panel.selectedWordId,
                    onSelectWord = onSelectWord,
                )
            }
        }

        GbaEmuTranslationCard(
            panel = panel,
            onCopy = onCopyTranslation,
            onRetry = onRetryLookup,
        )

        if (panel.words.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GbaEmuSectionLabel(text = stringResource(R.string.gba_words_label))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    panel.words.forEach { word ->
                        key(word.id) {
                            GbaEmuWordChipItem(
                                word = word,
                                isSelected = word.id == panel.selectedWordId,
                                onTap = { onSelectWord(word.id) },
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
            GbaEmuWordDefinitionCard(
                word = selectedWord,
                onOpenEntry = { onOpenWordEntry(selectedWord.id) },
                modifier = Modifier.bringIntoViewRequester(wordCardRequester),
            )
        }

        if (panel.grammarNotes.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GbaEmuSectionLabel(text = stringResource(R.string.gba_grammar_label))
                panel.grammarNotes.forEach { note ->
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
    onCopy: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val translationText = panel.translation
    val canCopy = !translationText.isNullOrBlank() && !panel.translationLoading && !panel.translationFailed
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
            panel.translationLoading -> {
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
            panel.translationFailed -> {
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
            // Compact pill so it sits on the section-label baseline instead
            // of inflating the header row and pushing the body text down.
            .heightIn(min = 34.dp)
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
        if (word.reading.isNotBlank()) {
            Text(
                text = word.reading,
                style = gbaEmuTextStyle(11.sp, 13.sp, FontWeight.Bold),
                color = if (isSelected) retro.titleInk.copy(alpha = 0.8f) else retro.textMuted,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun GbaEmuWordDefinitionCard(
    word: GbaWordChip,
    onOpenEntry: () -> Unit,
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
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = word.surface,
                    style = gbaEmuTextStyle(20.sp, 25.sp, FontWeight.ExtraBold),
                    color = retro.text,
                )
                if (word.reading.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = word.reading,
                        style = gbaEmuTextStyle(13.sp, 18.sp, FontWeight.Bold),
                        color = retro.textMuted,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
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
            RetroSupportButton(
                text = stringResource(R.string.word_open_full_entry),
                onClick = onOpenEntry,
                primary = true,
                modifier = Modifier.fillMaxWidth(),
            )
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
        val tiny = compact || contentWidth < 310.dp
        // The pad and face cluster share the row with the centre Look up key.
        // Deriving the pad size from the space left keeps the key visible on
        // narrow phones while letting the controls grow on wider screens.
        val lookUpSlot = if (tiny) 52.dp else 58.dp
        val padSize = minOf(if (tiny) 132.dp else 148.dp, (contentWidth - lookUpSlot) / 2)
            .coerceAtLeast(108.dp)
        val faceDiameter = (padSize * 0.42f).coerceIn(46.dp, 62.dp)
        val shoulderHeight = if (tiny) 46.dp else 54.dp
        val shoulderWidth = if (tiny) 96.dp else 116.dp
        val quickHeight = if (tiny) 50.dp else 58.dp
        val pillHeight = if (tiny) 46.dp else 52.dp
        val pillWidth = if (tiny) 94.dp else 108.dp
        val padRowSlot = contentWidth - padSize * 2
        val showLookUp = padRowSlot >= 42.dp

        val labelL = stringResource(R.string.gba_pad_btn_l)
        val labelR = stringResource(R.string.gba_pad_btn_r)
        val labelStart = stringResource(R.string.gba_pad_btn_start)
        val labelSelect = stringResource(R.string.gba_pad_btn_select)
        val descL = stringResource(R.string.gba_pad_cd_l)
        val descR = stringResource(R.string.gba_pad_cd_r)
        val descStart = stringResource(R.string.gba_pad_cd_start)
        val descSelect = stringResource(R.string.gba_pad_cd_select)
        val savesLabel = stringResource(R.string.gba_pad_saves)
        val soundLabel = stringResource(R.string.gba_pad_sound)
        val fastLabel = stringResource(R.string.gba_pad_fast)
        val cheatsLabel = stringResource(R.string.gba_pad_cheats)
        val soundDesc = stringResource(if (state.soundOn) R.string.gba_pad_cd_sound_on else R.string.gba_pad_cd_sound_off)
        val fastDesc = stringResource(if (state.fastForward) R.string.gba_pad_cd_fast_on else R.string.gba_pad_cd_fast_off)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(deckAlpha),
        ) {
            Spacer(Modifier.height(if (tiny) 6.dp else 9.dp))
            // Shoulder row: L and R pills at the outer shell edges.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(shoulderHeight)
                    .padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GbaEmuRectHoldKey(
                    button = GbaPadButton.L,
                    label = labelL,
                    description = descL,
                    fill = palette.shoulder,
                    pressedFill = palette.shoulderPressed,
                    ink = palette.shoulderInk,
                    palette = palette,
                    corner = 17.dp,
                    depth = 3.dp,
                    fontSize = if (tiny) 14.sp else 16.sp,
                    lineHeight = 18.sp,
                    letterSpacing = 1.5.sp,
                    outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.L),
                    onPadDown = actions.onPadDown,
                    onPadUp = actions.onPadUp,
                    onResumeGame = actions.onResumeGame,
                    modifier = Modifier
                        .width(shoulderWidth)
                        .height(shoulderHeight),
                )
                GbaEmuRectHoldKey(
                    button = GbaPadButton.R,
                    label = labelR,
                    description = descR,
                    fill = palette.shoulder,
                    pressedFill = palette.shoulderPressed,
                    ink = palette.shoulderInk,
                    palette = palette,
                    corner = 17.dp,
                    depth = 3.dp,
                    fontSize = if (tiny) 14.sp else 16.sp,
                    lineHeight = 18.sp,
                    letterSpacing = 1.5.sp,
                    outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.R),
                    onPadDown = actions.onPadDown,
                    onPadUp = actions.onPadUp,
                    onResumeGame = actions.onResumeGame,
                    modifier = Modifier
                        .width(shoulderWidth)
                        .height(shoulderHeight),
                )
            }
            Spacer(Modifier.height(if (tiny) 5.dp else 7.dp))
            // Quick action row: Saves, Sound, Fast-forward (lit when on), Cheats.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(quickHeight)
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GbaEmuQuickKey(
                    label = savesLabel,
                    glyph = GbaEmuGlyph.SAVES,
                    active = false,
                    enabled = deckEnabled,
                    palette = palette,
                    onTap = actions.onOpenSaves,
                    contentDescription = stringResource(R.string.gba_pad_cd_saves),
                    modifier = Modifier
                        .weight(1f)
                        .height(quickHeight),
                )
                GbaEmuQuickKey(
                    label = soundLabel,
                    glyph = if (state.soundOn) GbaEmuGlyph.SOUND_ON else GbaEmuGlyph.SOUND_OFF,
                    active = state.soundOn,
                    enabled = deckEnabled,
                    checked = state.soundOn,
                    palette = palette,
                    onTap = actions.onToggleSound,
                    contentDescription = soundDesc,
                    modifier = Modifier
                        .weight(1f)
                        .height(quickHeight),
                )
                GbaEmuQuickKey(
                    label = fastLabel,
                    glyph = GbaEmuGlyph.FAST_FORWARD,
                    active = state.fastForward,
                    enabled = deckEnabled,
                    checked = state.fastForward,
                    palette = palette,
                    onTap = actions.onToggleFastForward,
                    contentDescription = fastDesc,
                    modifier = Modifier
                        .weight(1f)
                        .height(quickHeight),
                )
                GbaEmuQuickKey(
                    label = cheatsLabel,
                    glyph = GbaEmuGlyph.CHEATS,
                    active = false,
                    enabled = deckEnabled,
                    palette = palette,
                    onTap = actions.onOpenCheats,
                    contentDescription = stringResource(R.string.gba_pad_cd_cheats),
                    modifier = Modifier
                        .weight(1f)
                        .height(quickHeight),
                )
            }
            Spacer(Modifier.height(if (tiny) 5.dp else 8.dp))
            // Main pad row: 8-way D-pad, discovery Look up key, A/B cluster.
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
                        .padding(horizontal = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (showLookUp) {
                        GbaEmuLookUpPill(
                            state = state,
                            palette = palette,
                            onTapGame = actions.onTapGame,
                            modifier = Modifier
                                .widthIn(max = 56.dp)
                                .fillMaxWidth()
                                .height(if (tiny) 56.dp else 64.dp),
                        )
                    }
                }
                GbaEmuFaceCluster(
                    state = state,
                    palette = palette,
                    clusterSize = padSize,
                    buttonDiameter = faceDiameter,
                    onPadDown = actions.onPadDown,
                    onPadUp = actions.onPadUp,
                    onResumeGame = actions.onResumeGame,
                )
            }
            Spacer(Modifier.height(if (tiny) 4.dp else 7.dp))
            // Start / Select pills centred below the pad row.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(pillHeight)
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GbaEmuRectHoldKey(
                    button = GbaPadButton.START,
                    label = labelStart,
                    description = descStart,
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
                Spacer(Modifier.width(if (tiny) 14.dp else 20.dp))
                GbaEmuRectHoldKey(
                    button = GbaPadButton.SELECT,
                    label = labelSelect,
                    description = descSelect,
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
            Spacer(Modifier.height(if (tiny) 6.dp else 9.dp))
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

/** A (top-right) and B (bottom-left) round face buttons in one cluster. */
@Composable
private fun GbaEmuFaceCluster(
    state: GbaEmulatorUiState,
    palette: GbaControlPalette,
    clusterSize: Dp,
    buttonDiameter: Dp,
    onPadDown: (GbaPadButton) -> Unit,
    onPadUp: (GbaPadButton) -> Unit,
    onResumeGame: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val labelA = stringResource(R.string.gba_pad_btn_a)
    val labelB = stringResource(R.string.gba_pad_btn_b)
    val descA = stringResource(R.string.gba_pad_cd_a)
    val descB = stringResource(R.string.gba_pad_cd_b)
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
                outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.A),
                onPadDown = onPadDown,
                onPadUp = onPadUp,
                onResumeGame = onResumeGame,
                modifier = Modifier.align(Alignment.TopEnd),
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
                outcome = GbaEmulatorUiLogic.padPressOutcome(state, GbaPadButton.B),
                onPadDown = onPadDown,
                onPadUp = onPadUp,
                onResumeGame = onResumeGame,
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }
    }
}

/** Round A/B key: press on down, release on up, hard-shadow face that sinks when held. */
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
            style = gbaEmuTextStyle(19.sp, 24.sp, FontWeight.Black),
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
        corner = 14.dp,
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
            modifier = Modifier.padding(horizontal = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            GbaEmuGlyphIcon(
                glyph = glyph,
                color = ink,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = gbaEmuTextStyle(11.5.sp, 14.sp, FontWeight.ExtraBold),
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
        corner = 20.dp,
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
            modifier = Modifier.padding(horizontal = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            GbaEmuGlyphIcon(
                glyph = GbaEmuGlyph.LOOK_UP,
                color = ink,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = gbaEmuTextStyle(9.5.sp, 11.5.sp, FontWeight.ExtraBold),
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
