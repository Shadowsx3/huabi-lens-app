package com.huabi.lens.ui.emulator

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.huabi.lens.emulator.ConsoleSystem

/**
 * Pure UI profile model for the eight supported retro consoles. It carries no
 * Android or emulator-engine state, so the screen, the control deck and unit
 * tests can all share one source of truth for:
 *
 *  - the LCD shape (aspect ratio, native frame, bezel and hinge treatment);
 *  - which face buttons, shoulder keys and analog stick the deck shows;
 *  - whether the frame stacks two screens with a touchable bottom half.
 *
 * GBA is the reference profile and keeps the exact deck it always had.
 */

/** Face button arrangement on the right-hand cluster. */
enum class ConsoleFaceLayout {
    /** A (top-right) and B (bottom-left). */
    AB,

    /** X top, Y left, A right, B bottom with letter labels. */
    DIAMOND,

    /** X top, Y left, A right, B bottom with PlayStation symbols. */
    PLAYSTATION,
}

/** Printed cap of a shoulder key; [ConsoleShoulderKey.button] is the pad button it sends. */
enum class ConsoleShoulderLabel { L, R, L1, L2, R1, R2, ZL, ZR }

/**
 * One shoulder key. [left] keeps the left and right groups apart so e.g. the
 * PS1 row renders L2, L1 on the left and R1, R2 on the right.
 */
@Immutable
data class ConsoleShoulderKey(
    val button: GbaPadButton,
    val label: ConsoleShoulderLabel,
    val left: Boolean,
)

/** Analog control flavour. NONE hides the stick entirely. */
enum class ConsoleAnalogStyle { NONE, STICK, NUB, CIRCLE_PAD }

/** Bezel treatment around the emulated frame. */
enum class ConsoleBezelStyle {
    /** Rounded handheld bezel (GBA, GB, PSP). */
    HANDHELD,

    /** Squarer screen bezel for home consoles on the retro shell. */
    CLASSIC,

    /** Clamshell bezel with a hinge seam and touchable bottom half (NDS, 3DS). */
    DUAL,

    /** Wide, slim bezel for the PSP screen. */
    WIDE,
}

@Immutable
data class ConsoleUiProfile(
    val system: ConsoleSystem,
    /** Width divided by height of the whole emulated frame. */
    val lcdAspect: Float,
    /** Native frame width in pixels (both screens stacked when [dualScreen]). */
    val frameWidthPx: Int,
    /** Native frame height in pixels (both screens stacked when [dualScreen]). */
    val frameHeightPx: Int,
    val bezelStyle: ConsoleBezelStyle,
    /** Outer bezel corner radius. */
    val bezelCornerDp: Float,
    /** Bezel lip between the ink border and the LCD glass. */
    val bezelLipDp: Float,
    /** Inner LCD corner radius. */
    val lcdCornerDp: Float,
    val faceLayout: ConsoleFaceLayout,
    val shoulders: List<ConsoleShoulderKey>,
    val analog: ConsoleAnalogStyle,
    val dualScreen: Boolean,
) {
    /** Share of the frame height taken by the top screen (1 when not dual screen). */
    val topScreenFraction: Float
        get() = if (dualScreen) 0.5f else 1f

    /** True when the bottom half is a touchscreen with a Touch input toggle. */
    val touchOnBottomScreen: Boolean
        get() = dualScreen

    val hasDpad: Boolean
        get() = true

    val hasStartSelect: Boolean
        get() = true

    /** NDS-style clamshell: two shoulder keys only, so Start/Select ride
     *  between them and the bottom row is freed for taller screens. */
    val startSelectInShoulderRow: Boolean
        get() = dualScreen && shoulders.size <= 2 && !hasAnalog

    /** True for the four-button diamonds (SNES, PS1, PSP, N3DS). */
    val hasX: Boolean
        get() = faceLayout != ConsoleFaceLayout.AB

    val hasY: Boolean
        get() = hasX

    val hasAnalog: Boolean
        get() = analog != ConsoleAnalogStyle.NONE

    val faceButtonCount: Int
        get() = if (faceLayout == ConsoleFaceLayout.AB) 2 else 4

    /** Visible face buttons. A/B are always present; X/Y only on four-button layouts. */
    val visibleFaceButtons: List<GbaPadButton>
        get() = if (faceLayout == ConsoleFaceLayout.AB) {
            listOf(GbaPadButton.A, GbaPadButton.B)
        } else {
            listOf(GbaPadButton.A, GbaPadButton.B, GbaPadButton.X, GbaPadButton.Y)
        }

    val hasL: Boolean get() = shoulders.any { it.button == GbaPadButton.L }
    val hasR: Boolean get() = shoulders.any { it.button == GbaPadButton.R }
    val hasL2: Boolean get() = shoulders.any { it.button == GbaPadButton.L2 }
    val hasR2: Boolean get() = shoulders.any { it.button == GbaPadButton.R2 }
    val shoulderCount: Int get() = shoulders.size

    val leftShoulders: List<ConsoleShoulderKey>
        get() = shoulders.filter { it.left }

    val rightShoulders: List<ConsoleShoulderKey>
        get() = shoulders.filterNot { it.left }
}

private val GBA_UI_PROFILE = ConsoleUiProfile(
    system = ConsoleSystem.GBA,
    lcdAspect = 3f / 2f,
    frameWidthPx = 240,
    frameHeightPx = 160,
    bezelStyle = ConsoleBezelStyle.HANDHELD,
    bezelCornerDp = 9f,
    bezelLipDp = 2f,
    lcdCornerDp = 6f,
    faceLayout = ConsoleFaceLayout.AB,
    shoulders = listOf(
        ConsoleShoulderKey(GbaPadButton.L, ConsoleShoulderLabel.L, left = true),
        ConsoleShoulderKey(GbaPadButton.R, ConsoleShoulderLabel.R, left = false),
    ),
    analog = ConsoleAnalogStyle.NONE,
    dualScreen = false,
)

private val GB_UI_PROFILE = ConsoleUiProfile(
    system = ConsoleSystem.GB,
    lcdAspect = 10f / 9f,
    frameWidthPx = 160,
    frameHeightPx = 144,
    bezelStyle = ConsoleBezelStyle.HANDHELD,
    bezelCornerDp = 12f,
    bezelLipDp = 3f,
    lcdCornerDp = 8f,
    faceLayout = ConsoleFaceLayout.AB,
    shoulders = emptyList(),
    analog = ConsoleAnalogStyle.NONE,
    dualScreen = false,
)

private val NDS_UI_PROFILE = ConsoleUiProfile(
    system = ConsoleSystem.NDS,
    lcdAspect = 256f / 384f,
    frameWidthPx = 256,
    frameHeightPx = 384,
    bezelStyle = ConsoleBezelStyle.DUAL,
    bezelCornerDp = 12f,
    bezelLipDp = 3f,
    lcdCornerDp = 5f,
    faceLayout = ConsoleFaceLayout.DIAMOND,
    shoulders = listOf(
        ConsoleShoulderKey(GbaPadButton.L, ConsoleShoulderLabel.L, left = true),
        ConsoleShoulderKey(GbaPadButton.R, ConsoleShoulderLabel.R, left = false),
    ),
    analog = ConsoleAnalogStyle.NONE,
    dualScreen = true,
)

private val NES_UI_PROFILE = ConsoleUiProfile(
    system = ConsoleSystem.NES,
    lcdAspect = 4f / 3f,
    frameWidthPx = 256,
    frameHeightPx = 240,
    bezelStyle = ConsoleBezelStyle.CLASSIC,
    bezelCornerDp = 6f,
    bezelLipDp = 2f,
    lcdCornerDp = 4f,
    faceLayout = ConsoleFaceLayout.AB,
    shoulders = emptyList(),
    analog = ConsoleAnalogStyle.NONE,
    dualScreen = false,
)

private val SNES_UI_PROFILE = ConsoleUiProfile(
    system = ConsoleSystem.SNES,
    lcdAspect = 4f / 3f,
    frameWidthPx = 256,
    frameHeightPx = 224,
    bezelStyle = ConsoleBezelStyle.CLASSIC,
    bezelCornerDp = 8f,
    bezelLipDp = 2f,
    lcdCornerDp = 5f,
    faceLayout = ConsoleFaceLayout.DIAMOND,
    shoulders = listOf(
        ConsoleShoulderKey(GbaPadButton.L, ConsoleShoulderLabel.L, left = true),
        ConsoleShoulderKey(GbaPadButton.R, ConsoleShoulderLabel.R, left = false),
    ),
    analog = ConsoleAnalogStyle.NONE,
    dualScreen = false,
)

private val PS1_UI_PROFILE = ConsoleUiProfile(
    system = ConsoleSystem.PS1,
    lcdAspect = 4f / 3f,
    frameWidthPx = 320,
    frameHeightPx = 240,
    bezelStyle = ConsoleBezelStyle.CLASSIC,
    bezelCornerDp = 8f,
    bezelLipDp = 2f,
    lcdCornerDp = 5f,
    faceLayout = ConsoleFaceLayout.PLAYSTATION,
    shoulders = listOf(
        ConsoleShoulderKey(GbaPadButton.L2, ConsoleShoulderLabel.L2, left = true),
        ConsoleShoulderKey(GbaPadButton.L, ConsoleShoulderLabel.L1, left = true),
        ConsoleShoulderKey(GbaPadButton.R, ConsoleShoulderLabel.R1, left = false),
        ConsoleShoulderKey(GbaPadButton.R2, ConsoleShoulderLabel.R2, left = false),
    ),
    analog = ConsoleAnalogStyle.STICK,
    dualScreen = false,
)

private val PSP_UI_PROFILE = ConsoleUiProfile(
    system = ConsoleSystem.PSP,
    lcdAspect = 480f / 272f,
    frameWidthPx = 480,
    frameHeightPx = 272,
    bezelStyle = ConsoleBezelStyle.WIDE,
    bezelCornerDp = 10f,
    bezelLipDp = 2f,
    lcdCornerDp = 6f,
    faceLayout = ConsoleFaceLayout.PLAYSTATION,
    shoulders = listOf(
        ConsoleShoulderKey(GbaPadButton.L, ConsoleShoulderLabel.L, left = true),
        ConsoleShoulderKey(GbaPadButton.R, ConsoleShoulderLabel.R, left = false),
    ),
    analog = ConsoleAnalogStyle.NUB,
    dualScreen = false,
)

private val N3DS_UI_PROFILE = ConsoleUiProfile(
    system = ConsoleSystem.N3DS,
    lcdAspect = 400f / 480f,
    frameWidthPx = 400,
    frameHeightPx = 480,
    bezelStyle = ConsoleBezelStyle.DUAL,
    bezelCornerDp = 12f,
    bezelLipDp = 3f,
    lcdCornerDp = 5f,
    faceLayout = ConsoleFaceLayout.DIAMOND,
    shoulders = listOf(
        ConsoleShoulderKey(GbaPadButton.L2, ConsoleShoulderLabel.ZL, left = true),
        ConsoleShoulderKey(GbaPadButton.L, ConsoleShoulderLabel.L, left = true),
        ConsoleShoulderKey(GbaPadButton.R, ConsoleShoulderLabel.R, left = false),
        ConsoleShoulderKey(GbaPadButton.R2, ConsoleShoulderLabel.ZR, left = false),
    ),
    analog = ConsoleAnalogStyle.CIRCLE_PAD,
    dualScreen = true,
)

/** Returns the stable, prebuilt UI profile for [system]. */
fun consoleUiProfile(system: ConsoleSystem): ConsoleUiProfile = when (system) {
    ConsoleSystem.GBA -> GBA_UI_PROFILE
    ConsoleSystem.GB -> GB_UI_PROFILE
    ConsoleSystem.NDS -> NDS_UI_PROFILE
    ConsoleSystem.NES -> NES_UI_PROFILE
    ConsoleSystem.SNES -> SNES_UI_PROFILE
    ConsoleSystem.PS1 -> PS1_UI_PROFILE
    ConsoleSystem.PSP -> PSP_UI_PROFILE
    ConsoleSystem.N3DS -> N3DS_UI_PROFILE
}

/**
 * Fits the emulated frame inside [maxWidth] and [maxHeightBudget] while keeping
 * [ConsoleUiProfile.lcdAspect]. Width is the limit on tall phones; the height
 * budget steps in for short or wide windows so the deck or reading panel keeps
 * its room. Never returns a width larger than the limits or a height over budget.
 */
fun fitConsoleLcd(profile: ConsoleUiProfile, maxWidth: Dp, maxHeightBudget: Dp): DpSize {
    val aspect = profile.lcdAspect
    if (aspect <= 0f || maxWidth <= 0.dp || maxHeightBudget <= 0.dp) return DpSize(0.dp, 0.dp)
    val width = minOf(maxWidth, maxHeightBudget * aspect)
    return DpSize(width, width / aspect)
}

/**
 * Vertical budget the portrait control deck needs for [profile]. The screen
 * reserves this so the LCD never squeezes the controls (or the readout strip)
 * off the bottom of short windows.
 */
fun consoleDeckHeight(profile: ConsoleUiProfile, compact: Boolean): Dp {
    val topMargin = if (compact) 6.dp else 9.dp
    val bottomMargin = if (compact) 6.dp else 9.dp
    val shoulder = if (compact) 46.dp else 54.dp
    val afterShoulders = if (compact) 5.dp else 7.dp
    val quick = if (compact) 50.dp else 58.dp
    val afterQuick = if (compact) 5.dp else 8.dp
    val pad = if (compact) 132.dp else 148.dp
    val afterPad = if (compact) 4.dp else 7.dp
    val pill = if (compact) 46.dp else 52.dp
    val analog = if (compact) 62.dp else 76.dp
    val bottomRow = when {
        profile.hasAnalog -> maxOf(pill, analog)
        profile.startSelectInShoulderRow -> 0.dp
        else -> pill
    }
    var total = topMargin + bottomMargin + quick + afterQuick + pad + afterPad + bottomRow
    if (profile.shoulders.isNotEmpty()) total += shoulder + afterShoulders
    return total
}

/**
 * Sizes for the detachable controller wings used on tablets and wide windows.
 * Comfortable metrics match the original GBA wing; when the wing is short the
 * deck switches to dense spacing and shrinks the D-pad / analog stick so every
 * key stays inside the wing instead of being cut off.
 */
@Immutable
data class ConsoleWingMetrics(
    val dense: Boolean,
    val padSize: Dp,
    val analogSize: Dp,
    val clusterSize: Dp,
    val shoulderHeight: Dp,
    val pillHeight: Dp,
    val quickHeight: Dp,
    val lookUpHeight: Dp,
    val spacer: Dp,
    val smallSpacer: Dp,
    val frameVerticalPadding: Dp,
)

private fun wingMetrics(
    dense: Boolean,
    padSize: Dp,
    analogSize: Dp,
    clusterSize: Dp,
): ConsoleWingMetrics = if (dense) {
    ConsoleWingMetrics(
        dense = true,
        padSize = padSize,
        analogSize = analogSize,
        clusterSize = clusterSize,
        shoulderHeight = 42.dp,
        pillHeight = 42.dp,
        quickHeight = 44.dp,
        lookUpHeight = 42.dp,
        spacer = 8.dp,
        smallSpacer = 6.dp,
        frameVerticalPadding = 8.dp,
    )
} else {
    ConsoleWingMetrics(
        dense = false,
        padSize = padSize,
        analogSize = analogSize,
        clusterSize = clusterSize,
        shoulderHeight = 52.dp,
        pillHeight = 48.dp,
        quickHeight = 50.dp,
        lookUpHeight = 48.dp,
        spacer = 16.dp,
        smallSpacer = 8.dp,
        frameVerticalPadding = 14.dp,
    )
}

private val WING_ANALOG_MIN = 52.dp
private val WING_PAD_MIN = 80.dp

/** Wing metrics for the left wing: shoulders, D-pad, optional analog stick, Start/Select, quick pair. */
fun consoleLeftWingMetrics(
    profile: ConsoleUiProfile,
    keyWidth: Dp,
    availableHeight: Dp,
): ConsoleWingMetrics {
    val hasLeftShoulders = profile.leftShoulders.isNotEmpty()
    val shoulderBlock = if (hasLeftShoulders) 52.dp + 16.dp else 0.dp
    val shoulderBlockDense = if (hasLeftShoulders) 42.dp + 8.dp else 0.dp
    val maxAnalog = maxOf(WING_ANALOG_MIN, keyWidth * 0.86f)
    if (profile.hasAnalog) {
        // Comfortable: frame + shoulders + spacer + pad + spacer + analog + spacer + pill + small + quick + frame.
        val comfortableFixed = 14.dp + 14.dp + shoulderBlock + 16.dp + 16.dp + 48.dp + 8.dp + 50.dp
        if (availableHeight >= comfortableFixed + keyWidth + maxAnalog) {
            return wingMetrics(
                dense = false,
                padSize = keyWidth,
                analogSize = maxAnalog,
                clusterSize = keyWidth,
            )
        }
        val denseFixed = 8.dp + 8.dp + shoulderBlockDense + 8.dp + 8.dp + 42.dp + 6.dp + 44.dp
        val pad = minOf(keyWidth, maxOf(WING_PAD_MIN, availableHeight - denseFixed - WING_ANALOG_MIN))
        val analog = (availableHeight - denseFixed - pad).coerceIn(WING_ANALOG_MIN, maxAnalog)
        return wingMetrics(dense = true, padSize = pad, analogSize = analog, clusterSize = pad)
    }
    val comfortableFixed = 14.dp + 14.dp + shoulderBlock + 16.dp + 48.dp + 8.dp + 50.dp
    if (availableHeight >= comfortableFixed + keyWidth) {
        return wingMetrics(dense = false, padSize = keyWidth, analogSize = 0.dp, clusterSize = keyWidth)
    }
    val denseFixed = 8.dp + 8.dp + shoulderBlockDense + 8.dp + 42.dp + 6.dp + 44.dp
    val pad = (availableHeight - denseFixed).coerceIn(WING_PAD_MIN, maxOf(WING_PAD_MIN, keyWidth))
    return wingMetrics(dense = true, padSize = pad, analogSize = 0.dp, clusterSize = pad)
}

/** Wing metrics for the right wing: shoulders, face cluster, Look up pill, quick pair. */
fun consoleRightWingMetrics(
    profile: ConsoleUiProfile,
    keyWidth: Dp,
    availableHeight: Dp,
): ConsoleWingMetrics {
    val hasRightShoulders = profile.rightShoulders.isNotEmpty()
    val shoulderBlock = if (hasRightShoulders) 52.dp + 16.dp else 0.dp
    val shoulderBlockDense = if (hasRightShoulders) 42.dp + 8.dp else 0.dp
    val comfortableFixed = 14.dp + 14.dp + shoulderBlock + 16.dp + 48.dp + 8.dp + 50.dp
    if (availableHeight >= comfortableFixed + keyWidth) {
        return wingMetrics(dense = false, padSize = keyWidth, analogSize = 0.dp, clusterSize = keyWidth)
    }
    val denseFixed = 8.dp + 8.dp + shoulderBlockDense + 8.dp + 42.dp + 6.dp + 44.dp
    val cluster = (availableHeight - denseFixed).coerceIn(WING_PAD_MIN, maxOf(WING_PAD_MIN, keyWidth))
    return wingMetrics(dense = true, padSize = keyWidth, analogSize = 0.dp, clusterSize = cluster)
}
