package com.huabi.lens.ui.retro

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * Solid, offset "pixel" drop shadow with room reserved for it on the right
 * and bottom. Apply it before clip/background/border modifiers.
 */
fun Modifier.retroHardCase(
    shadowColor: Color,
    corner: Dp,
    shadow: Dp = 3.dp,
): Modifier = this
    .drawBehind {
        val sh = shadow.toPx()
        drawRoundRect(
            color = shadowColor,
            topLeft = Offset(sh, sh),
            size = Size(
                (size.width - sh).coerceAtLeast(0f),
                (size.height - sh).coerceAtLeast(0f),
            ),
            cornerRadius = CornerRadius(corner.toPx(), corner.toPx()),
        )
    }
    .padding(end = shadow, bottom = shadow)

/** Subtle horizontal CRT scanlines drawn over an existing fill, under content. */
fun Modifier.retroScanlines(
    color: Color,
    step: Dp = 4.dp,
    thickness: Dp = 1.dp,
): Modifier = this.drawBehind {
    val stepPx = step.toPx()
    val thick = thickness.toPx()
    var y = stepPx * 0.5f
    while (y < size.height) {
        drawLine(
            color = color,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = thick,
        )
        y += stepPx
    }
}

/**
 * Full-bleed stylised wallpaper: bright purple gradient (deep aubergine in the
 * dark theme), a square desktop grid with brighter major lines, a soft radial
 * glow at the top and sparse four-point pixel stars. Drawn with Compose only.
 */
@Composable
fun RetroWallpaper(modifier: Modifier = Modifier) {
    val retro = LocalRetroStyle.current
    Canvas(modifier) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(retro.wallpaperTop, retro.wallpaperBottom),
                startY = 0f,
                endY = size.height,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(retro.wallpaperGlow, Color.Transparent),
                center = Offset(size.width * 0.5f, size.height * 0.05f),
                radius = size.maxDimension * 0.8f,
            ),
        )

        val step = 26.dp.toPx()
        val thin = 1.dp.toPx()
        val thick = 1.5.dp.toPx()
        var index = 0
        var x = 0f
        while (x <= size.width + step) {
            val major = index % 4 == 0
            drawLine(
                color = if (major) retro.gridLineMajor else retro.gridLine,
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = if (major) thick else thin,
            )
            x += step
            index++
        }
        index = 0
        var y = 0f
        while (y <= size.height + step) {
            val major = index % 4 == 0
            drawLine(
                color = if (major) retro.gridLineMajor else retro.gridLine,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = if (major) thick else thin,
            )
            y += step
            index++
        }

        // Sparse paper flecks: gentle ink dots like a sketchbook margin,
        // never glossy sparkles.
        val stars = listOf(
            Offset(0.08f, 0.09f), Offset(0.48f, 0.032f), Offset(0.93f, 0.06f),
            Offset(0.86f, 0.19f), Offset(0.055f, 0.33f), Offset(0.945f, 0.44f),
            Offset(0.07f, 0.57f), Offset(0.935f, 0.68f), Offset(0.05f, 0.81f),
            Offset(0.93f, 0.9f),
        )
        stars.forEachIndexed { i, fraction ->
            val c = Offset(fraction.x * size.width, fraction.y * size.height)
            drawCircle(
                color = retro.star,
                radius = (if (i % 3 == 0) 2.2.dp else 1.4.dp).toPx(),
                center = c,
            )
        }
    }
}

/**
 * Chunky window frame: thick ink outline, rounded corners, solid offset
 * shadow, a coloured title bar with faint scanlines and an ink separator
 * above the panel body.
 */
@Composable
fun RetroWindow(
    titleBarColor: Color,
    modifier: Modifier = Modifier,
    shadow: Dp = 4.dp,
    corner: Dp = 16.dp,
    titleBar: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(corner)
    Column(
        modifier = modifier
            .retroHardCase(retro.hardShadow, corner, shadow)
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(titleBarColor)
                .retroScanlines(retro.scanline)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = titleBar,
        )
        WindowSeparator(color = retro.ink)
        Column(
            modifier = Modifier.fillMaxWidth(),
            content = content,
        )
    }
}

/** 2dp ink rule that separates a title bar from the window body. */
@Composable
private fun WindowSeparator(color: Color) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp),
    ) {
        drawRect(color = color)
    }
}

/** Dotted "pixel" divider for use between rows inside a window panel. */
@Composable
fun PixelRule(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(2.dp),
    ) {
        val dot = 2.dp.toPx()
        val step = 6.dp.toPx()
        var x = 0f
        while (x < size.width) {
            drawRect(
                color = color,
                topLeft = Offset(x, 0f),
                size = Size(dot, size.height),
            )
            x += step
        }
    }
}

/**
 * Decorative little square window controls (minimise, maximise, close glyphs)
 * for the right edge of a title bar. Purely visual chrome.
 */
@Composable
fun WindowControls(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier.size(width = 38.dp, height = 12.dp),
    ) {
        val boxSize = 10.dp.toPx()
        val gap = (size.width - boxSize * 3f) / 2f
        val top = (size.height - boxSize) / 2f
        val stroke = 1.25.dp.toPx()
        val glyph = 2.1.dp.toPx()
        val corner = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        for (i in 0..2) {
            val left = i * (boxSize + gap)
            drawRoundRect(
                color = color,
                topLeft = Offset(left + stroke / 2f, top + stroke / 2f),
                size = Size(boxSize - stroke, boxSize - stroke),
                cornerRadius = corner,
                style = Stroke(width = stroke),
            )
            val cx = left + boxSize / 2f
            val cy = top + boxSize / 2f
            when (i) {
                0 -> drawLine(
                    color = color,
                    start = Offset(cx - glyph, cy + glyph * 0.5f),
                    end = Offset(cx + glyph, cy + glyph * 0.5f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                1 -> drawRect(
                    color = color,
                    topLeft = Offset(cx - glyph * 0.8f, cy - glyph * 0.8f),
                    size = Size(glyph * 1.6f, glyph * 1.6f),
                )
                else -> {
                    drawLine(
                        color = color,
                        start = Offset(cx - glyph, cy - glyph),
                        end = Offset(cx + glyph, cy + glyph),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = color,
                        start = Offset(cx + glyph, cy - glyph),
                        end = Offset(cx - glyph, cy + glyph),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

/**
 * Status LED with an ink ring and, while lit, a slow breathing glow. Give it a
 * size through [modifier] (14dp works well in rows and pills).
 */
@Composable
fun RetroLed(
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val glowAlpha = if (active) {
        val transition = rememberInfiniteTransition(label = "retroLed")
        val pulse by transition.animateFloat(
            initialValue = 0.25f,
            targetValue = 0.7f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "retroLedGlow",
        )
        pulse
    } else {
        0f
    }
    Canvas(modifier = modifier.size(14.dp)) {
        val radius = size.minDimension / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        val inner = radius * 0.62f
        if (active) {
            drawCircle(
                color = retro.ledGlow.copy(alpha = glowAlpha),
                radius = radius,
                center = center,
            )
        }
        drawCircle(
            color = if (active) retro.ledOn else retro.ledOff,
            radius = inner,
            center = center,
        )
        if (active) {
            drawCircle(
                color = Color.White.copy(alpha = 0.7f),
                radius = inner * 0.28f,
                center = Offset(center.x - inner * 0.3f, center.y - inner * 0.3f),
            )
        }
        drawCircle(
            color = retro.ink,
            radius = inner,
            center = center,
            style = Stroke(width = 1.5.dp.toPx()),
        )
    }
}

/**
 * Chunky tactile button: thick ink outline, pastel fill, solid offset shadow,
 * a small top gloss line and a press animation that sinks the face into the
 * shadow. Callers pass text / icons with their own colours.
 */
@Composable
fun RetroButton(
    onClick: () -> Unit,
    fill: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    elevation: Dp = 3.dp,
    corner: Dp = 12.dp,
    shadowColor: Color = Color.Unspecified,
    content: @Composable RowScope.() -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shadow = if (shadowColor == Color.Unspecified) retro.hardShadow else shadowColor
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val press by animateDpAsState(
        targetValue = if (pressed) elevation else 0.dp,
        label = "retroButtonPress",
    )
    val gloss = if (retro.dark) {
        Color.White.copy(alpha = 0.16f)
    } else {
        Color.White.copy(alpha = 0.38f)
    }
    Row(
        modifier = modifier
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { if (!enabled) disabled() }
            .drawBehind {
                val elev = elevation.toPx()
                val border = 2.dp.toPx()
                val cornerPx = corner.toPx()
                val radius = CornerRadius(cornerPx, cornerPx)
                val faceW = (size.width - elev).coerceAtLeast(1f)
                val faceH = (size.height - elev).coerceAtLeast(1f)
                val p = press.toPx()

                drawRoundRect(
                    color = shadow,
                    topLeft = Offset(elev, elev),
                    size = Size(faceW, faceH),
                    cornerRadius = radius,
                )
                drawRoundRect(
                    color = fill,
                    topLeft = Offset(p, p),
                    size = Size(faceW, faceH),
                    cornerRadius = radius,
                )
                val glossInset = p + border + cornerPx * 0.6f
                if (faceW > glossInset * 2f) {
                    drawLine(
                        color = gloss,
                        start = Offset(glossInset, p + border + 1.dp.toPx()),
                        end = Offset(p + faceW - border - cornerPx * 0.6f, p + border + 1.dp.toPx()),
                        strokeWidth = 1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
                drawRoundRect(
                    color = retro.ink,
                    topLeft = Offset(p + border / 2f, p + border / 2f),
                    size = Size(faceW - border, faceH - border),
                    cornerRadius = radius,
                    style = Stroke(width = border),
                )
            }
            .padding(
                start = press + 16.dp,
                top = press,
                end = elevation - press + 16.dp,
                bottom = elevation - press,
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * Chunky segmented on/off switch drawn purely in Compose. Visual only: the
 * host row owns the click and switch semantics, so the whole row is one large
 * touch target.
 */
@Composable
fun RetroToggle(
    checked: Boolean,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val fraction by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        label = "retroToggle",
    )
    Canvas(
        modifier = modifier.size(width = 58.dp, height = 32.dp),
    ) {
        val sh = 2.dp.toPx()
        val border = 2.dp.toPx()
        val faceW = size.width - sh
        val faceH = size.height - sh
        val radius = CornerRadius(9.dp.toPx(), 9.dp.toPx())

        drawRoundRect(
            color = retro.hardShadow,
            topLeft = Offset(sh, sh),
            size = Size(faceW, faceH),
            cornerRadius = radius,
        )
        drawRoundRect(
            color = if (checked) retro.accent else retro.panelInset,
            topLeft = Offset.Zero,
            size = Size(faceW, faceH),
            cornerRadius = radius,
        )
        // Two tiny pixel ticks on the empty side of the track (the side the
        // knob is not on, mirrored in RTL).
        val tick = 2.dp.toPx()
        val tickColor = retro.textHint.copy(alpha = 0.55f)
        val trackMid = faceH / 2f
        val ticksOnLeft = checked != rtl
        val leftTickX = if (ticksOnLeft) 9.dp.toPx() else faceW - 13.dp.toPx()
        drawRect(
            color = tickColor,
            topLeft = Offset(leftTickX, trackMid - tick * 1.6f),
            size = Size(tick, tick),
        )
        drawRect(
            color = tickColor,
            topLeft = Offset(leftTickX, trackMid + tick * 0.6f),
            size = Size(tick, tick),
        )
        drawRoundRect(
            color = retro.ink,
            topLeft = Offset(border / 2f, border / 2f),
            size = Size(faceW - border, faceH - border),
            cornerRadius = radius,
            style = Stroke(width = border),
        )

        // Sliding knob.
        val knob = 20.dp.toPx()
        val pad = 4.dp.toPx()
        val startX = pad
        val endX = faceW - pad - knob
        val kx = if (rtl) endX + (startX - endX) * fraction else startX + (endX - startX) * fraction
        val ky = (faceH - knob) / 2f
        val knobRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
        drawRoundRect(
            color = retro.hardShadow,
            topLeft = Offset(kx + sh * 0.5f, ky + sh * 0.5f),
            size = Size(knob, knob),
            cornerRadius = knobRadius,
        )
        drawRoundRect(
            color = retro.panel,
            topLeft = Offset(kx, ky),
            size = Size(knob, knob),
            cornerRadius = knobRadius,
        )
        drawRoundRect(
            color = retro.ink,
            topLeft = Offset(kx + border / 2f, ky + border / 2f),
            size = Size(knob - border, knob - border),
            cornerRadius = knobRadius,
            style = Stroke(width = border),
        )
        // Grip pixels on the knob.
        val dot = 2.dp.toPx()
        val dotColor = retro.ink.copy(alpha = 0.55f)
        val dotY = ky + knob / 2f - dot / 2f
        drawRect(
            color = dotColor,
            topLeft = Offset(kx + knob / 2f - dot * 1.5f, dotY),
            size = Size(dot, dot),
        )
        drawRect(
            color = dotColor,
            topLeft = Offset(kx + knob / 2f + dot * 0.5f, dotY),
            size = Size(dot, dot),
        )
    }
}
