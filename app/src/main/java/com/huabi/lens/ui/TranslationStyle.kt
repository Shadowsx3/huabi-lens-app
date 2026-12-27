package com.huabi.lens.ui

import kotlin.math.pow

/**
 * How [TranslationOverlayView] paints a translated box.
 *
 * Both modes cover the same resolved box footprint with an opaque fill
 * (pinhole detection and OCR masking key off that footprint, so the fill must
 * never be transparent). They differ only in how the text sits on top of it.
 */
enum class TranslationOverlayStyleMode {
    /**
     * Historical path: sampled background fill plus a bold autosizing
     * [OutlinedTextView] (or [VerticalTextView] for upright columns) with a
     * contrasting outline.
     */
    PANEL,

    /**
     * In-place path: a matched background patch with the sampled ink drawn
     * directly, no outline and no TextView/autosize layout pass. The text is
     * fitted inside the box by [TranslationStyleView] /
     * [TranslationStyleVerticalView], which cache their layout and only
     * re-measure when the text or the box size changes. Opt in per view via
     * `TranslationOverlayView(styleMode = ...)` or by assigning
     * `TranslationOverlayView.styleMode`.
     */
    EMBEDDED,
}

/**
 * Resolved visual style of one translated box. Every colour is opaque ARGB:
 * the background patch must cover the original glyphs completely and the ink
 * must not depend on whatever the game paints behind the overlay.
 *
 * @property background opaque fill painted behind the text.
 * @property ink opaque, readable text colour derived from the sampled ink.
 * @property outline opaque halo / stroke colour derived from [background]
 *   (the background pushed away from [ink], so the rim follows the patch's
 *   own hue instead of inverting the ink into a clashing colour).
 * @property contrastRatio WCAG 2.x contrast ratio between [ink] and
 *   [background], always at or above [TranslationStyleResolver.TARGET_CONTRAST].
 * @property sampledInkKept true when [ink] is the sampled colour unmodified.
 * @property backgroundAdjusted true when [background] was pushed away from
 *   the sampled background to survive an alpha-clamped window composite.
 */
internal data class TranslationStyle(
    val background: Int,
    val ink: Int,
    val outline: Int,
    val contrastRatio: Float,
    val sampledInkKept: Boolean,
    val backgroundAdjusted: Boolean,
)

/**
 * Pure colour logic behind the translation overlay's "mimic the original"
 * styling. Takes the colours sampled off the game frame ([bgColor],
 * [textColor]) and turns them into a readable [TranslationStyle] without
 * abandoning the sampled look:
 *
 * - A sampled ink that already clears [TARGET_CONTRAST] is kept untouched.
 * - An ink that is too close to the background is pushed toward whichever
 *   luminance pole (near-white or near-black) reads better on that
 *   background, so its hue survives as far as legibility allows.
 * - An ink that carries no usable signal at all (contrast below
 *   [INK_SIGNAL_MIN_CONTRAST]) is replaced by a soft neutral derived from the
 *   background: mostly near-white or near-black with a hint of the
 *   background's own tint. This is the "no usable sampled ink" fallback and
 *   it is deliberately low-chroma, so the result is never a neon green or
 *   magenta patch.
 * - When [boostContrast] is set (the hosting window composites at alpha < 1,
 *   e.g. the platform clamps it near 0.8), the background is pushed away
 *   from the ink while keeping its hue, capped at [MAX_BOOST_MIX] so the box
 *   still reads as the sampled background.
 *
 * No Android framework types are used here, so the whole decision table is
 * plain JVM unit-testable ([AutoTranslateStyleTest]).
 */
internal object TranslationStyleResolver {

    /** Minimum ink-on-background contrast ratio guaranteed by [resolve]. */
    const val TARGET_CONTRAST = 4.5f

    /** Higher bar when the window composites below full opacity. */
    const val BOOST_TARGET_CONTRAST = 7.0f

    /** Below this ratio the sampled ink is treated as noise, not as ink. */
    const val INK_SIGNAL_MIN_CONTRAST = 1.5f

    /** How far the neutral fallback ink starts from the pole toward the
     *  background's tint (1.0 would be pure white / black). */
    const val NEUTRAL_INK_MIX = 0.92f

    /** Cap on the luminance shift applied to the background when boosting. */
    const val MAX_BOOST_MIX = 0.6f

    /** Cap on the background nudge used when sampled ink is already at its
     *  pole (white or black) and still needs a little more contrast. */
    const val MAX_SIGNAL_BG_MIX = 0.25f

    /** How far the outline colour moves from the background toward the pole
     *  opposite the ink. */
    const val OUTLINE_DEPTH = 0.45f

    const val WHITE = 0xFFFFFFFF.toInt()
    const val BLACK = 0xFF000000.toInt()

    private const val BISECT_STEPS = 14

    // ── ARGB helpers (bit arithmetic only) ─────────────────────────────────

    fun opaque(color: Int): Int = color or BLACK

    fun alpha(color: Int): Int = (color ushr 24) and 0xFF

    fun red(color: Int): Int = (color ushr 16) and 0xFF

    fun green(color: Int): Int = (color ushr 8) and 0xFF

    fun blue(color: Int): Int = color and 0xFF

    fun rgb(r: Int, g: Int, b: Int): Int =
        BLACK or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    // ── Contrast math ────────────────────────────────────────────────────

    /** sRGB channel (0..255) to linear light (0..1). */
    fun linearize(channel: Int): Double {
        val s = channel.coerceIn(0, 255) / 255.0
        return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    /** WCAG 2.x relative luminance of an opaque colour (alpha ignored). */
    fun relativeLuminance(color: Int): Double =
        0.2126 * linearize(red(color)) +
            0.7152 * linearize(green(color)) +
            0.0722 * linearize(blue(color))

    /** WCAG 2.x contrast ratio, in 1..21. Alpha is ignored: pass opaque colours. */
    fun contrastRatio(a: Int, b: Int): Float {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val hi = if (la >= lb) la else lb
        val lo = if (la >= lb) lb else la
        return ((hi + 0.05) / (lo + 0.05)).toFloat()
    }

    /** Linear RGB blend: [amount] 0 returns [from], 1 returns [to]. */
    fun mix(from: Int, to: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        fun ch(a: Int, b: Int): Int = (a + (b - a) * t + 0.5f).toInt().coerceIn(0, 255)
        return rgb(ch(red(from), red(to)), ch(green(from), green(to)), ch(blue(from), blue(to)))
    }

    /** The pole (near-white or near-black) that reads better on [background]. */
    fun readablePole(background: Int): Int =
        if (contrastRatio(WHITE, background) >= contrastRatio(BLACK, background)) WHITE else BLACK

    // ── Resolution ───────────────────────────────────────────────────────

    fun resolve(
        bgColor: Int,
        textColor: Int,
        boostContrast: Boolean = false,
    ): TranslationStyle {
        val sampledBg = opaque(bgColor)
        val sampledInk = opaque(textColor)
        val sampledContrast = contrastRatio(sampledInk, sampledBg)

        var background = sampledBg
        var adjusted = false
        val ink: Int
        when {
            sampledContrast >= TARGET_CONTRAST -> ink = sampledInk
            sampledContrast >= INK_SIGNAL_MIN_CONTRAST -> {
                // Usable sampled ink: keep its light/dark polarity relative to
                // the background, so a caption lighter than its plate stays
                // light and a darker caption stays dark. Blending toward that
                // pole lowers chroma as it gains contrast, so a saturated
                // sampled ink turns pale or deep instead of clipping into a
                // neon colour. If the ink is already at its pole and still
                // falls short, nudge the background away from it.
                val inkPole = if (relativeLuminance(sampledInk) >= relativeLuminance(sampledBg)) {
                    WHITE
                } else {
                    BLACK
                }
                var candidate = pushedToContrast(sampledInk, inkPole, sampledBg, TARGET_CONTRAST)
                if (contrastRatio(candidate, sampledBg) < TARGET_CONTRAST) {
                    val bgPole = oppositePole(inkPole)
                    val pushed = cappedPush(
                        sampledBg, bgPole, candidate, TARGET_CONTRAST, MAX_SIGNAL_BG_MIX,
                    )
                    if (pushed != sampledBg) {
                        background = pushed
                        adjusted = true
                    }
                    candidate = pushedToContrast(candidate, inkPole, background, TARGET_CONTRAST)
                }
                ink = candidate
            }
            else -> {
                // No usable ink signal. Start from a near-neutral tinted by the
                // background and only move further toward the pole if the tinted
                // neutral is still short of the target. The pole is whichever
                // extreme reads better on the background, and the tint keeps
                // the fallback low-chroma, never a neon colour.
                val pole = readablePole(sampledBg)
                val neutral = mix(sampledBg, pole, NEUTRAL_INK_MIX)
                ink = pushedToContrast(neutral, pole, sampledBg, TARGET_CONTRAST)
            }
        }

        if (boostContrast) {
            // Move the background away from the ink along the luminance axis,
            // keeping its hue, with a capped shift so the box still passes for
            // the sampled background.
            val bgPole = if (relativeLuminance(ink) >= 0.5) BLACK else WHITE
            val pushed = cappedPush(background, bgPole, ink, BOOST_TARGET_CONTRAST, MAX_BOOST_MIX)
            if (pushed != background) {
                background = pushed
                adjusted = true
            }
        }

        var finalInk = ink
        var contrast = contrastRatio(finalInk, background)
        if (contrast < TARGET_CONTRAST) {
            // Safety net: after any background shift the ink must still clear
            // the floor against the final background.
            finalInk = pushedToContrast(finalInk, readablePole(background), background, TARGET_CONTRAST)
            contrast = contrastRatio(finalInk, background)
        }

        val outlinePole = if (relativeLuminance(finalInk) >= 0.5) BLACK else WHITE
        val outline = mix(background, outlinePole, OUTLINE_DEPTH)

        return TranslationStyle(
            background = background,
            ink = finalInk,
            outline = outline,
            contrastRatio = contrast,
            sampledInkKept = finalInk == sampledInk,
            backgroundAdjusted = adjusted,
        )
    }

    private fun oppositePole(pole: Int): Int = if (pole == WHITE) BLACK else WHITE

    /**
     * Minimal blend of [from] toward [pole] that reaches [target] contrast
     * against [against]. The pole is assumed to clear the target on its own
     * (always true for white/black against any opaque colour at 4.5:1).
     * If even the pole falls short, the pole itself is returned.
     */
    private fun pushedToContrast(from: Int, pole: Int, against: Int, target: Float): Int {
        if (contrastRatio(from, against) >= target) return from
        if (contrastRatio(pole, against) < target) return pole
        var lo = 0f
        var hi = 1f
        repeat(BISECT_STEPS) {
            val mid = (lo + hi) * 0.5f
            if (contrastRatio(mix(from, pole, mid), against) >= target) hi = mid else lo = mid
        }
        return mix(from, pole, hi)
    }

    /**
     * Blend [from] toward [pole] to reach [target] contrast against [against],
     * never moving more than [maxMix]. If the cap is reached without meeting
     * the target, the capped colour is returned (better contrast than the
     * starting colour, still recognisably the sampled background).
     */
    private fun cappedPush(from: Int, pole: Int, against: Int, target: Float, maxMix: Float): Int {
        val startContrast = contrastRatio(from, against)
        if (startContrast >= target) return from
        val cap = maxMix.coerceIn(0f, 1f)
        val capped = mix(from, pole, cap)
        val capContrast = contrastRatio(capped, against)
        if (capContrast <= startContrast) return from
        if (capContrast < target) return capped
        var lo = 0f
        var hi = cap
        repeat(BISECT_STEPS) {
            val mid = (lo + hi) * 0.5f
            if (contrastRatio(mix(from, pole, mid), against) >= target) hi = mid else lo = mid
        }
        return mix(from, pole, hi)
    }
}
