package com.huabi.lens.ui

import android.content.Context
import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.widget.TextView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.huabi.lens.R
import com.huabi.lens.applyAccentOverlay
import com.huabi.lens.baseActivityTheme
import com.huabi.lens.isEffectivelyDark
import com.huabi.lens.themeColor
import com.huabi.lens.ui.retro.RetroStyle
import com.huabi.lens.ui.retro.retroStyleFor

/**
 * View-side bridge to the retro Huabi visual system ([RetroStyle] /
 * [retroStyleFor]) for the non-Compose word popups: the overlay lens card,
 * the full word entry, the capture result sheet and the selection editor.
 *
 * The Compose Home and Reader read the same tokens through
 * `LocalRetroStyle`; the View surfaces here resolve the identical palette
 * from the themed context and paint the matching aubergine panels, bright
 * title strips, chunky ink outlines and hard offset shadows. Nothing here
 * touches content or behaviour: it supplies colours, shapes and the
 * theme-overlay context that lets existing `?attr/pt*` lookups resolve to
 * the retro palette.
 */
internal object RetroPopupUi {

    /** The retro palette for [ctx]'s current in-app dark/light mode and
     *  accent. Mirrors `HuabiHomeTheme`'s `retroStyleFor` call. */
    fun style(ctx: Context): RetroStyle = retroStyleFor(
        dark = isEffectivelyDark(ctx),
        accent = Color(ctx.themeColor(R.attr.ptAccent)),
        warning = Color(ctx.themeColor(R.attr.ptWarning)),
        danger = Color(ctx.themeColor(R.attr.ptDanger)),
    )

    /** Compose Color → Android ARGB int. */
    fun argb(color: Color): Int = color.toArgb()

    fun dp(ctx: Context, value: Float): Int =
        (value * ctx.resources.displayMetrics.density).toInt()

    private fun overlayRes(ctx: Context): Int =
        if (isEffectivelyDark(ctx)) R.style.ThemeOverlay_PT_Retro_Popup_Dark
        else R.style.ThemeOverlay_PT_Retro_Popup_Light

    /** Applies the retro overlay onto an arbitrary theme (after the user's
     *  accent overlay, which the retro overlay leaves in place). */
    fun applyOverlay(theme: Resources.Theme, ctx: Context) {
        theme.applyStyle(overlayRes(ctx), true)
    }

    /**
     * A context whose `?attr/pt*` tokens resolve to the retro palette:
     * base light/dark activity theme, the user's accent overlay, then the
     * retro panel/text/outline overlay. All existing `themeColor(R.attr.pt*)`
     * and themed XML inflation in the wrapped surface follow the retro
     * palette with no per-view rewrite.
     */
    fun retroContext(base: Context): Context {
        val wrapper = ContextThemeWrapper(base, baseActivityTheme(base))
        applyAccentOverlay(wrapper.theme, base)
        applyOverlay(wrapper.theme, base)
        return wrapper
    }

    /** Vertical wallpaper gradient used behind a full-entry page. */
    fun pageBackground(ctx: Context): Drawable {
        val retro = style(ctx)
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(argb(retro.wallpaperTop), argb(retro.wallpaperBottom)),
        ).apply { cornerRadius = 0f }
    }

    /** Rounded retro fill with a chunky ink outline. */
    fun outlined(
        ctx: Context,
        fill: Int,
        ink: Int,
        radiusDp: Float = 12f,
        strokeDp: Float = 2f,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        setStroke(dp(ctx, strokeDp).coerceAtLeast(1), ink)
        cornerRadius = dp(ctx, radiusDp).toFloat()
    }

    /** Retro card: chunky ink outline + hard offset shadow, rounded. */
    fun hardCard(
        ctx: Context,
        fill: Int,
        shadow: Int,
        ink: Int,
        radiusDp: Float = 14f,
        shadowDp: Float = 3f,
        strokeDp: Float = 2f,
    ): Drawable {
        val s = dp(ctx, shadowDp).coerceAtLeast(1)
        val face = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            setStroke(dp(ctx, strokeDp).coerceAtLeast(1), ink)
            cornerRadius = dp(ctx, radiusDp).toFloat()
        }
        val shade = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(shadow)
            cornerRadius = dp(ctx, radiusDp).toFloat()
        }
        return LayerDrawable(arrayOf(shade, face)).apply {
            setLayerInset(0, s, s, 0, 0)
            setLayerInset(1, 0, 0, s, s)
        }
    }

    /** The hard card for semantic retro tokens, with the right palette. */
    fun panelCard(
        ctx: Context,
        fill: Int? = null,
        radiusDp: Float = 14f,
        shadowDp: Float = 3f,
        strokeDp: Float = 2f,
    ): Drawable {
        val retro = style(ctx)
        return hardCard(
            ctx,
            fill = fill ?: argb(retro.panel),
            shadow = argb(retro.hardShadow),
            ink = argb(retro.ink),
            radiusDp = radiusDp,
            shadowDp = shadowDp,
            strokeDp = strokeDp,
        )
    }

    /** One of the four bright title-strip colours, cycling by [index]. */
    fun stripColor(ctx: Context, index: Int): Int {
        val retro = style(ctx)
        val colors = intArrayOf(
            argb(retro.titleTeal),
            argb(retro.titleYellow),
            argb(retro.titlePink),
            argb(retro.titleOrange),
        )
        return colors[((index % colors.size) + colors.size) % colors.size]
    }

    /** A bright title strip / section header / heading chip. */
    fun titleStrip(
        ctx: Context,
        color: Int,
        radiusDp: Float = 10f,
        strokeDp: Float = 2f,
    ): GradientDrawable {
        val retro = style(ctx)
        return outlined(ctx, color, argb(retro.ink), radiusDp = radiusDp, strokeDp = strokeDp)
    }

    /** The text colour on a bright title strip / accent fill. */
    fun titleInk(ctx: Context): Int = argb(style(ctx).titleInk)

    /** A tactile retro chip / small button view: bright or soft fill, ink
     *  outline, bold label, minimum touch height. The caller wires click. */
    fun chip(
        ctx: Context,
        text: CharSequence,
        fill: Int,
        textColor: Int,
        minHeightDp: Float = 36f,
        radiusDp: Float = 10f,
        textSizeSp: Float = 12.5f,
    ): TextView {
        val retro = style(ctx)
        return TextView(ctx).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            typeface = (HuabiFonts.typeface(ctx, bold=true) ?: Typeface.create("sans-serif-medium", Typeface.BOLD))
            setTextColor(textColor)
            gravity = Gravity.CENTER
            minHeight = dp(ctx, minHeightDp)
            setPadding(dp(ctx, 12f), dp(ctx, 6f), dp(ctx, 12f), dp(ctx, 6f))
            background = outlined(ctx, fill, argb(retro.ink), radiusDp = radiusDp, strokeDp = 2f)
            isClickable = true
            isFocusable = true
        }
    }

    /** The solid accent button fill. */
    fun accentFill(ctx: Context): Int = argb(style(ctx).accent)

    /** Retro chrome for a definitions document rendered inside the popup:
     *  the handmade-handheld palette from the GBA console shell (moss bezel,
     *  matcha selected states, apricot highlights) so the word dialog and its
     *  Sentence tab read as one system with the emulator lookup card. */
    fun docChrome(ctx: Context): DefinitionsDocument.RetroChrome {
        val r = style(ctx)
        val dark = r.dark
        return DefinitionsDocument.RetroChrome(
            ink = argb(r.ink),
            panelSoft = argb(r.panelSoft),
            shadow = argb(r.hardShadow),
            strip = if (dark) 0xFF26352A.toInt() else 0xFF3D4637.toInt(),
            teal = 0xFF9FC25E.toInt(),       // deeper matcha (rest / retry / back)
            pink = 0xFFE0A15B.toInt(),       // apricot (open entry, form chip)
            orange = if (dark) 0xFFE9B77A.toInt() else 0xFFD98B4A.toInt(),
            yellow = 0xFFB5D46A.toInt(),     // matcha (selected tab / step)
            screen = if (dark) 0xFF263A2C.toInt() else 0xFF3D4637.toInt(),
            screenInk = if (dark) 0xFFF3F1E2.toInt() else 0xFFFFF8E7.toInt(),
            screenLine = if (dark) 0xFF5B7A62.toInt() else 0xFF2B2A24.toInt(),
        )
    }
}
