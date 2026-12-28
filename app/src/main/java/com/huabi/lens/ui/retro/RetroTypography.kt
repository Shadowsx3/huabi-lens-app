package com.huabi.lens.ui.retro

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight

/**
 * Typography helpers shared by the retro screens for scripts that stack
 * marks above and below the base letter (Thai) and for layouts that must
 * breathe when the reader enlarges text. Pure functions so they can be
 * pinned by plain unit tests.
 */
object RetroTypography {

    /** Minimum line height, as a multiple of the font size, for stacked marks. */
    const val THAI_LINE_HEIGHT_FACTOR = 1.55f

    /** Font scale at or above which paired action buttons stack vertically. */
    const val STACK_BUTTONS_FONT_SCALE = 1.3f

    /** Tracking cap for Thai title bars; wide letter spacing pulls tone marks off their letter. */
    private const val THAI_MAX_TRACKING_SP = 0.2f

    /**
     * Line height in sp: the design's [baseLineHeightSp] normally, but never
     * less than [THAI_LINE_HEIGHT_FACTOR] x [fontSizeSp] when [thai] is true,
     * so Thai vowels and tone marks above and below the base letter keep
     * their room inside a single line box instead of being clipped.
     */
    fun lineHeightSp(fontSizeSp: Float, baseLineHeightSp: Float, thai: Boolean): Float =
        if (!thai) baseLineHeightSp else maxOf(baseLineHeightSp, fontSizeSp * THAI_LINE_HEIGHT_FACTOR)

    /**
     * Heavy weights thicken Thai loops and close up tone marks, so Thai text
     * steps Bold and heavier down to SemiBold. Other scripts keep [weight].
     */
    fun weight(weight: FontWeight, thai: Boolean): FontWeight =
        if (thai && weight.weight >= FontWeight.Bold.weight) FontWeight.SemiBold else weight

    /** Wide tracking crowds Thai marks, so title bars tighten it for Thai. */
    fun titleLetterSpacingSp(baseLetterSpacingSp: Float, thai: Boolean): Float =
        if (thai) minOf(baseLetterSpacingSp, THAI_MAX_TRACKING_SP) else baseLetterSpacingSp

    /**
     * True when paired action buttons (Import/Replace and Remove) should
     * stack instead of sharing one row: at large font scales or very large
     * display sizes, side-by-side labels wrap into cramped multi-line blocks.
     */
    fun stackPairedButtons(fontScale: Float): Boolean = fontScale >= STACK_BUTTONS_FONT_SCALE
}

/** True when the first device locale is Thai. */
@Composable
fun isRetroThaiLocale(): Boolean {
    val locales = LocalConfiguration.current.locales
    return !locales.isEmpty && locales[0].language == "th"
}
