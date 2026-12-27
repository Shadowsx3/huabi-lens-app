package com.huabi.lens.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.reader.BookFormat
import com.huabi.lens.ui.retro.onFillInk
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroButton
import com.huabi.lens.ui.retro.retroHardCase
import com.huabi.lens.ui.retro.retroScanlines

/**
 * Retro window frame with a flexible-height body, mirroring the home screen
 * window chrome (ink outline, hard offset shadow, scanlined title bar).
 */
@Composable
fun ReaderWindow(
    titleBarColor: Color,
    modifier: Modifier = Modifier,
    weightContent: Boolean = false,
    showTitleBar: Boolean = true,
    titleBar: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .retroHardCase(retro.hardShadow, 16.dp, 4.dp)
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape),
    ) {
        if (showTitleBar) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(titleBarColor)
                    .retroScanlines(retro.scanline)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = titleBar,
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(retro.ink),
            )
        }
        Column(
            modifier = if (weightContent) {
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
            } else {
                Modifier.fillMaxWidth()
            },
            content = content,
        )
    }
}

/** Small retro chip button for compact controls (direction, spread, close). */
@Composable
fun ReaderChipButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    fill: Color? = null,
    textColor: Color? = null,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(8.dp)
    val background = when {
        fill != null -> fill
        selected -> retro.accent
        else -> retro.panelSoft
    }
    val foreground = textColor ?: if (selected) onFillInk(retro.accent) else retro.text
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .clip(shape)
            .background(background)
            .border(1.5.dp, retro.ink, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                if (selected) this.selected = true
                if (!enabled) disabled()
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = foreground,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Chunky retro action button built on the shared [RetroButton]. */
@Composable
fun ReaderActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fill: Color? = null,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    val retro = LocalRetroStyle.current
    val bg = fill ?: retro.accent
    val fg = if (fill == null || fill == retro.accent) onFillInk(bg) else retro.text
    Box(modifier = modifier.alpha(if (enabled) 1f else 0.45f)) {
        RetroButton(
            onClick = onClick,
            enabled = enabled,
            fill = bg,
            modifier = Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 48.dp),
            elevation = if (compact) 2.dp else 3.dp,
            corner = 10.dp,
        ) {
            Box(
                modifier = Modifier.height(44.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = text,
                    color = fg,
                    fontSize = if (compact) 12.sp else 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Retro progress bar drawn with Canvas: inset track, accent fill, ink outline. */
@Composable
fun ReaderProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 8.dp,
    trackColor: Color? = null,
    fillColor: Color? = null,
) {
    val retro = LocalRetroStyle.current
    val clamped = progress.coerceIn(0f, 1f)
    Canvas(modifier = modifier.height(height)) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(
            color = trackColor ?: retro.panelInset,
            cornerRadius = radius,
        )
        if (clamped > 0f && size.width > 0f) {
            val fillWidth = (size.width * clamped)
                .coerceAtLeast(size.height)
                .coerceAtMost(size.width)
            drawRoundRect(
                color = fillColor ?: retro.accent,
                size = Size(fillWidth, size.height),
                cornerRadius = radius,
            )
        }
        drawRoundRect(
            color = retro.ink,
            style = Stroke(width = 1.5.dp.toPx()),
            cornerRadius = radius,
        )
    }
}

/** Small rounded label used for format and progress pills. */
@Composable
fun ReaderPill(
    text: String,
    fill: Color,
    textColor: Color,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(fill)
            .border(1.dp, retro.ink, shape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/** Short format badge (EPUB, PDF, TXT, IMAGES, CBZ/ZIP). */
@Composable
fun ReaderFormatPill(format: BookFormat, modifier: Modifier = Modifier) {
    val retro = LocalRetroStyle.current
    val label = when (format) {
        BookFormat.EPUB -> stringResource(R.string.reader_format_epub)
        BookFormat.PDF -> stringResource(R.string.reader_format_pdf)
        BookFormat.TEXT -> stringResource(R.string.reader_format_text)
        BookFormat.IMAGES -> stringResource(R.string.reader_format_images)
        BookFormat.ARCHIVE -> stringResource(R.string.reader_format_archive)
    }
    val tint = when (format) {
        BookFormat.EPUB -> retro.titleTeal
        BookFormat.PDF -> retro.titleOrange
        BookFormat.TEXT -> retro.titleYellow
        BookFormat.IMAGES -> retro.titleBerry
        BookFormat.ARCHIVE -> retro.titlePink
    }
    ReaderPill(
        text = label,
        fill = retro.soft(tint),
        textColor = retro.onSoft(tint),
        modifier = modifier,
    )
}
