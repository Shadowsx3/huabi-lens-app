package com.huabi.lens.ui

import com.huabi.lens.Prefs
import com.huabi.lens.language.stackableTargetScript
import com.huabi.lens.language.targetSupportsVerticalText

/**
 * The user settings a [TranslationOverlayView] renders with, fixed when the
 * view is built. One value instead of loose constructor flags so every place
 * that builds an overlay derives it the same way ([from]), and so the live
 * overlay's reuse guard compares all of it at once: a setting added here can't
 * be forgotten at a construction site or silently reused from a stale view.
 *
 * @property verticalTextTarget the target language is written vertically
 *   ([targetSupportsVerticalText]): its vertical boxes stack upright.
 * @property verticalTextStackable the target script can stack as upright cells
 *   ([stackableTargetScript]); gates STACK_UPRIGHT for non-CJK targets.
 * @property verticalGrowEnabled [Prefs.verticalTextGrow].
 * @property minTextSp [Prefs.overlayMinTextSp]; at
 *   [Prefs.OVERLAY_MIN_TEXT_SP_DEFAULT] the layout is exactly the historical one.
 * @property styleMode how translated boxes are painted: [OverlayRenderConfig.from]
 *   selects [TranslationOverlayStyleMode.EMBEDDED] while [Prefs.matchGameStyle]
 *   is on (the default) and [TranslationOverlayStyleMode.PANEL] when the user
 *   opts out. [DEFAULT] keeps PANEL so hand-built configs (tests, legacy
 *   callers) stay on the historical renderer unless they ask for embedded.
 *   [TranslationOverlayView] derives its initial style from this field, and
 *   the live overlay's reuse guard compares the whole config plus the view's
 *   `styleMode`, so flipping the pref can never reuse a stale renderer.
 */
data class OverlayRenderConfig(
    val verticalTextTarget: Boolean = false,
    val verticalTextStackable: Boolean = false,
    val verticalGrowEnabled: Boolean = false,
    val minTextSp: Int = Prefs.OVERLAY_MIN_TEXT_SP_DEFAULT,
    val styleMode: TranslationOverlayStyleMode = TranslationOverlayStyleMode.PANEL,
) {
    companion object {
        /** A Latin-like target with every optional behaviour off. */
        val DEFAULT = OverlayRenderConfig()

        fun from(prefs: Prefs) = OverlayRenderConfig(
            verticalTextTarget = targetSupportsVerticalText(prefs.targetLang),
            verticalTextStackable = stackableTargetScript(prefs.targetLang),
            verticalGrowEnabled = prefs.verticalTextGrow,
            minTextSp = prefs.overlayMinTextSp,
            styleMode = if (prefs.matchGameStyle) {
                TranslationOverlayStyleMode.EMBEDDED
            } else {
                TranslationOverlayStyleMode.PANEL
            },
        )
    }
}
