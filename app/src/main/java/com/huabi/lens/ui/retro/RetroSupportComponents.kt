package com.huabi.lens.ui.retro

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R

/** Status colour family for a [RetroSupportDot] / [RetroSupportStatus] line. */
enum class RetroTone { ACTIVE, MUTED, IDLE, ERROR }

/**
 * Shared retro chrome for the Support and settings sub-pages:
 *
 *  - full-bleed [RetroWallpaper] backdrop;
 *  - an inset-safe, IME-safe column (status/nav bars and display cutout via
 *    `WindowInsets.systemBars`, keyboard via `imePadding`);
 *  - a retro window-style header with an ink-bordered back button, a small
 *    icon badge, the title and decorative window controls;
 *  - a scrollable, centred readable column capped at 600dp on tablets and
 *    landscape, with an optional pinned bottom bar (for Save-style pages).
 */
@Composable
fun RetroSupportScaffold(
    title: String,
    titleBarColor: Color,
    @DrawableRes iconRes: Int,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val retro = LocalRetroStyle.current
    Box(
        modifier
            .fillMaxSize()
            .background(retro.wallpaperBottom),
    ) {
        RetroWallpaper(Modifier.matchParentSize())
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .displayCutoutPadding()
                .imePadding(),
        ) {
            RetroSupportTopBar(
                title = title,
                titleBarColor = titleBarColor,
                iconRes = iconRes,
                onBack = onBack,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .widthIn(max = 620.dp)
                    .fillMaxWidth(),
            )
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )
            }
            if (bottomBar != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .widthIn(max = 600.dp)
                            .fillMaxWidth(),
                    ) {
                        bottomBar()
                    }
                }
            }
        }
    }
}

@Composable
private fun RetroSupportTopBar(
    title: String,
    titleBarColor: Color,
    @DrawableRes iconRes: Int,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val shape = RoundedCornerShape(16.dp)
    val backLabel = stringResource(R.string.retro_support_back)
    Column(
        modifier
            .retroHardCase(retro.hardShadow, 16.dp, 3.dp)
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(titleBarColor)
                .retroScanlines(retro.scanline)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(retro.panel)
                    .border(2.dp, retro.ink, RoundedCornerShape(9.dp))
                    .clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_arrow_back),
                    contentDescription = backLabel,
                    tint = retro.text,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(9.dp))
            Box(
                Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(titleBarColor)
                    .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(iconRes),
                    contentDescription = null,
                    tint = retro.titleInk,
                    modifier = Modifier.size(15.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                title.uppercase(),
                color = retro.titleInk,
                fontSize = 13.sp,
                fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                letterSpacing = RetroTypography.titleLetterSpacingSp(1.0f, thai).sp,
                lineHeight = RetroTypography.lineHeightSp(13f, 16f, thai).sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
        }
    }
}

/** Retro window with a coloured, scanlined title bar and an icon badge. */
@Composable
fun RetroSupportWindow(
    title: String,
    titleBarColor: Color,
    @DrawableRes iconRes: Int,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    RetroWindow(
        titleBarColor = titleBarColor,
        modifier = modifier.fillMaxWidth(),
        shadow = 3.dp,
        corner = 16.dp,
        titleBar = {
            Box(
                Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(titleBarColor)
                    .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(iconRes),
                    contentDescription = null,
                    tint = retro.titleInk,
                    modifier = Modifier.size(15.dp),
                )
            }
            Spacer(Modifier.width(9.dp))
            Text(
                title.uppercase(),
                color = retro.titleInk,
                fontSize = 12.sp,
                fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                letterSpacing = RetroTypography.titleLetterSpacingSp(1.0f, thai).sp,
                lineHeight = RetroTypography.lineHeightSp(12f, 15f, thai).sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
        },
        content = content,
    )
}

/** Plain rounded panel card (no title bar) holding rows or notes. */
@Composable
fun RetroSupportCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .fillMaxWidth()
            .retroHardCase(retro.hardShadow, 16.dp, 3.dp)
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape),
        content = content,
    )
}

/** Paper-coloured note card for intro, footer and empty-state copy. */
@Composable
fun RetroSupportNote(
    text: String,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Start,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val shape = RoundedCornerShape(12.dp)
    Text(
        text,
        color = retro.textMuted,
        fontSize = 13.sp,
        lineHeight = RetroTypography.lineHeightSp(13f, 19f, thai).sp,
        textAlign = textAlign,
        modifier = modifier
            .fillMaxWidth()
            .retroHardCase(retro.hardShadow, 12.dp, 2.dp)
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    )
}

/** Small uppercase label used inside a window body. */
@Composable
fun RetroSupportLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color? = null,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    Text(
        text.uppercase(),
        color = color ?: retro.textMuted,
        fontSize = 11.sp,
        fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
        letterSpacing = RetroTypography.titleLetterSpacingSp(0.9f, thai).sp,
        lineHeight = RetroTypography.lineHeightSp(11f, 15f, thai).sp,
        modifier = modifier,
    )
}

/** Chunky primary or secondary button with an optional leading icon. */
@Composable
fun RetroSupportButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    @DrawableRes iconRes: Int? = null,
    fill: Color? = null,
    textColor: Color? = null,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val bg = fill ?: if (primary) retro.accent else retro.panelSoft
    val fg = textColor ?: onFillInk(bg)
    RetroButton(
        onClick = onClick,
        enabled = enabled,
        fill = bg,
        modifier = modifier
            .alpha(if (enabled) 1f else 0.5f)
            .heightIn(min = 48.dp),
        elevation = if (primary) 3.dp else 2.dp,
        corner = 12.dp,
    ) {
        if (iconRes != null) {
            Icon(
                painterResource(iconRes),
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text,
            color = fg,
            fontSize = 14.sp,
            fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
            lineHeight = RetroTypography.lineHeightSp(14f, 18f, thai).sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 10.dp),
        )
    }
}

/**
 * Generic row inside a retro window: optional leading badge icon, title,
 * optional subtitle, and optional trailing content (chevron, toggle, check).
 * When [onLongClick] is set the row handles tap and long-press separately.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RetroSupportRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    @DrawableRes iconRes: Int? = null,
    badgeFill: Color? = null,
    iconTint: Color? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    role: Role = Role.Button,
    /** Checked state for a [Role.Switch] row; exposed to accessibility services. */
    checkedState: Boolean? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val fill = badgeFill ?: retro.panelSoft
    val tint = iconTint ?: retro.onSoft(fill)
    val gesture = when {
        onLongClick != null -> Modifier.combinedClickable(
            enabled = enabled,
            role = role,
            onClick = { onClick?.invoke() },
            onLongClick = onLongClick,
        )
        onClick != null -> Modifier.clickable(enabled = enabled, role = role) { onClick() }
        else -> Modifier
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(
                if (selected) retro.soft(retro.accent, light = 0.24f, dark = 0.18f)
                else Color.Transparent,
            )
            .then(gesture)
            .semantics {
                if (checkedState != null) toggleableState = ToggleableState(checkedState)
                if (selected || role == Role.RadioButton) this.selected = selected
            }
            .alpha(if (enabled) 1f else 0.55f)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null || selected) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) retro.accent else fill)
                    .border(2.dp, retro.ink, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(if (selected) R.drawable.ic_check else iconRes!!),
                    contentDescription = null,
                    tint = if (selected) onFillInk(retro.accent) else tint,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(11.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = retro.text,
                fontSize = 15.sp,
                fontWeight = RetroTypography.weight(FontWeight.Bold, thai),
                lineHeight = RetroTypography.lineHeightSp(15f, 19f, thai).sp,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    color = retro.textMuted,
                    fontSize = 12.5.sp,
                    lineHeight = RetroTypography.lineHeightSp(12.5f, 17f, thai).sp,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

/** Small chevron badge that marks a row as opening another screen. */
@Composable
fun RetroSupportChevron(modifier: Modifier = Modifier) {
    val retro = LocalRetroStyle.current
    Box(
        modifier
            .size(26.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(retro.panelSoft)
            .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = retro.text,
            modifier = Modifier.size(15.dp),
        )
    }
}

/** Retro switch row; the whole row is one touch target with Switch semantics. */
@Composable
fun RetroSupportSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    RetroSupportRow(
        title = title,
        subtitle = subtitle,
        modifier = modifier,
        enabled = enabled,
        role = Role.Switch,
        checkedState = checked,
        onClick = { if (enabled) onCheckedChange(!checked) },
        trailing = { RetroToggle(checked = checked) },
    )
}

/** Tiny ink-ringed status dot; colours follow [RetroTone]. */
@Composable
fun RetroSupportDot(tone: RetroTone, modifier: Modifier = Modifier) {
    val retro = LocalRetroStyle.current
    val color = when (tone) {
        RetroTone.ACTIVE -> retro.accent
        RetroTone.MUTED -> retro.textMuted
        RetroTone.IDLE -> retro.textHint
        RetroTone.ERROR -> retro.danger
    }
    Box(
        modifier
            .size(12.dp)
            .clip(CircleShape)
            .background(color)
            .border(1.5.dp, retro.ink, CircleShape),
    )
}

/** State dot + one sentence, the retro counterpart of the old status line. */
@Composable
fun RetroSupportStatus(
    text: String,
    tone: RetroTone,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RetroSupportDot(tone)
        Spacer(Modifier.width(10.dp))
        Text(
            text,
            color = retro.text,
            fontSize = 13.5.sp,
            lineHeight = RetroTypography.lineHeightSp(13.5f, 19f, thai).sp,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Single-line retro text field built on [BasicTextField]. */
@Composable
fun RetroSupportTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onDone: (() -> Unit)? = null,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val focusManager = LocalFocusManager.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.55f)
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(retro.panelInset)
            .border(2.dp, retro.ink, shape)
            .padding(horizontal = 11.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(
                placeholder,
                color = retro.textHint,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            textStyle = TextStyle(
                color = retro.text,
                fontSize = 13.sp,
                lineHeight = RetroTypography.lineHeightSp(13f, 18f, thai).sp,
                fontFamily = FontFamily.Monospace,
            ),
            cursorBrush = SolidColor(retro.accent),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onDone = {
                    focusManager.clearFocus()
                    onDone?.invoke()
                },
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
