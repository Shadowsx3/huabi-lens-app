package com.huabi.lens.ui.retro

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp

/**
 * Colour tokens for the retro console / classic desktop skin used by the
 * Compose home screen. Two hand-tuned sets (bright purple wallpaper in the
 * light theme, deep aubergine wallpaper in the dark theme) share the same
 * structure so every component stays readable in both themes. The user's
 * selected accent colour is folded in for active controls, LEDs and the
 * primary action, while window title bars use the fixed pink / teal / orange
 * / yellow trio (plus a berry tone for the debug window).
 */
@Immutable
data class RetroStyle(
    val dark: Boolean,
    // Wallpaper
    val wallpaperTop: Color,
    val wallpaperBottom: Color,
    val wallpaperGlow: Color,
    val gridLine: Color,
    val gridLineMajor: Color,
    val star: Color,
    // Frames and panels
    val ink: Color,
    val panel: Color,
    val panelSoft: Color,
    val panelInset: Color,
    val hardShadow: Color,
    val scanline: Color,
    // Text
    val text: Color,
    val textMuted: Color,
    val textHint: Color,
    val divider: Color,
    // Title bars
    val titleInk: Color,
    val titlePink: Color,
    val titleTeal: Color,
    val titleOrange: Color,
    val titleYellow: Color,
    val titleBerry: Color,
    // Accent-driven controls
    val accent: Color,
    val accentInk: Color,
    // Status
    val ledOn: Color,
    val ledOff: Color,
    val ledGlow: Color,
    val warning: Color,
    val warningInk: Color,
    val danger: Color,
    val dangerInk: Color,
) {
    /** Soft tinted fill for icon blocks and inset rows inside a window. */
    fun soft(color: Color, light: Float = 0.5f, dark: Float = 0.24f): Color =
        lerp(panel, color, if (this@RetroStyle.dark) dark else light)

    /** Readable glyph colour on top of a [soft] fill. */
    fun onSoft(color: Color): Color =
        if (dark) lerp(color, Color.White, 0.45f) else text
}

val LocalRetroStyle = staticCompositionLocalOf<RetroStyle> {
    error("RetroStyle not provided")
}

/**
 * Readable ink on a filled accent/danger chip or button: dark ink for bright
 * fills (mint, amber, coral, lime), near-white for deep fills.
 */
fun onFillInk(fill: Color): Color =
    if (fill.luminance() >= 0.18f) Color(0xFF17211A) else Color(0xFFFFFDF7)

/**
 * Accent used for text, icons and focus rings sitting on panels/paper.
 * [RetroStyle.accentInk] is near-white because it labels filled accent
 * buttons; on a light panel it disappears, so darken the accent toward ink
 * on light themes.
 */
val RetroStyle.panelAccent: Color
    get() = if (dark) accent else lerp(accent, ink, 0.32f)

@Suppress("LongParameterList")
fun retroStyleFor(
    dark: Boolean,
    accent: Color,
    warning: Color,
    danger: Color,
): RetroStyle = if (dark) {
    RetroStyle(
        dark = true,
        wallpaperTop = Color(0xFF121B15),
        wallpaperBottom = Color(0xFF0B110D),
        wallpaperGlow = Color(0x335B8F6B),
        gridLine = Color(0x18E9EFE3),
        gridLineMajor = Color(0x2CE9EFE3),
        star = Color(0x38E9EFE3),
        ink = Color(0xFF070C08),
        panel = Color(0xFF17231A),
        panelSoft = Color(0xFF203025),
        panelInset = Color(0xFF101912),
        hardShadow = Color(0xFF040705),
        scanline = Color(0x1A000000),
        text = Color(0xFFF3F1E2),
        textMuted = Color(0xFFA8B7AB),
        textHint = Color(0xFF8A9B8E),
        divider = Color(0x33E9EFE3),
        titleInk = Color(0xFFF7F2E6),
        titlePink = Color(0xFF8E4459),
        titleTeal = Color(0xFF2E6E56),
        titleOrange = Color(0xFF955235),
        titleYellow = Color(0xFF80611F),
        titleBerry = Color(0xFF57457A),
        accent = accent,
        accentInk = Color(0xFFFFFDF7),
        ledOn = Color(0xFF7BC79B),
        ledOff = Color(0xFF5D6E61),
        ledGlow = Color(0xFF7BC79B),
        warning = warning,
        warningInk = warning,
        danger = danger,
        dangerInk = Color(0xFFFFFDF7),
    )
} else {
    RetroStyle(
        dark = false,
        wallpaperTop = Color(0xFFFAF6EC),
        wallpaperBottom = Color(0xFFF1E7D4),
        wallpaperGlow = Color(0x99FFFDF7),
        gridLine = Color(0x1217211A),
        gridLineMajor = Color(0x2217211A),
        star = Color(0x3017211A),
        ink = Color(0xFF17211A),
        panel = Color(0xFFFFFDF7),
        panelSoft = Color(0xFFF3EEDF),
        panelInset = Color(0xFFEAE3D2),
        hardShadow = Color(0xCC17211A),
        scanline = Color(0x1117211A),
        text = Color(0xFF17211A),
        textMuted = Color(0xFF4C5B50),
        textHint = Color(0xFF6B786D),
        divider = Color(0x2E17211A),
        titleInk = Color(0xFFFFFDF7),
        titlePink = Color(0xFFAE4D63),
        titleTeal = Color(0xFF2F7A5E),
        titleOrange = Color(0xFFB45A34),
        titleYellow = Color(0xFF8E6B1C),
        titleBerry = Color(0xFF6F5A90),
        accent = accent,
        accentInk = Color(0xFFFFFDF7),
        ledOn = Color(0xFF2F8F63),
        ledOff = Color(0xFFB5B0A2),
        ledGlow = Color(0xFF2F8F63),
        warning = warning,
        warningInk = lerp(warning, Color(0xFF17211A), 0.30f),
        danger = danger,
        dangerInk = lerp(danger, Color(0xFF17211A), 0.35f),
    )
}
