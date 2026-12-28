package com.huabi.lens.ui.retro

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.huabi.lens.R

/**
 * Shared retro window dialog: the same ink-framed, hard-shadow window as the
 * Home and Support pages, centred over a dimmed scrim, with a coloured title
 * strip, a 44dp close target and safe side margins on narrow phones. Use for
 * every Compose dialog so no screen falls back to stock Material dialog
 * chrome.
 */
@Composable
fun RetroDialogWindow(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    titleBarColor: Color = LocalRetroStyle.current.titleOrange,
    @DrawableRes iconRes: Int? = null,
    maxWidth: Int = 460,
    footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val baseDensity = LocalDensity.current
    val tablet = LocalConfiguration.current.screenWidthDp >= 600
    // On tablets, keep dialogs a comfortable sheet instead of a full-bleed
    // page and scale type/controls up a touch to match the bigger canvas.
    val dialogDensity = if (tablet) {
        Density(baseDensity.density * 1.15f, baseDensity.fontScale)
    } else {
        baseDensity
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
      CompositionLocalProvider(LocalDensity provides dialogDensity) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            // The window body is vertically scrollable, which requires a finite
            // max-height constraint. Normally BoxWithConstraints reports the
            // dialog window bounds; if a transient measure pass hands down an
            // unbounded height, fall back to the screen height so the scroll
            // container never crashes with "infinite maximum height".
            val dialogMaxHeight = if (maxHeight.value.isFinite()) {
                maxHeight
            } else {
                LocalConfiguration.current.screenHeightDp.dp
            }
            RetroWindow(
                titleBarColor = titleBarColor,
                modifier = modifier
                    .widthIn(max = maxWidth.dp)
                    .fillMaxWidth()
                    .heightIn(max = dialogMaxHeight),
                shadow = 4.dp,
                corner = 16.dp,
                titleBar = {
                    if (iconRes != null) {
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(8.dp))
                                // Cream tile + dark glyph reads on both themes; the
                                // old panel/titleInk pair was cream-on-cream in light.
                                .background(retro.titleInk)
                                .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(iconRes),
                                contentDescription = null,
                                tint = retro.ink,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        text = title,
                        color = retro.titleInk,
                        fontSize = 15.sp,
                        fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                        lineHeight = RetroTypography.lineHeightSp(15f, 19f, thai).sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    RetroDialogCloseButton(onDismiss)
                },
            ) {
                // Long messages (or large font scales) scroll inside the
                // window body so the title and the action row always stay on
                // screen instead of being clipped by the dialog window.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = dialogMaxHeight)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content,
                )
                if (footer != null) {
                    PixelRule(
                        color = retro.divider,
                        modifier = Modifier.padding(horizontal = 14.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = footer,
                    )
                }
            }
        }
      }
    }
}

@Composable
private fun RetroDialogCloseButton(onDismiss: () -> Unit) {
    val retro = LocalRetroStyle.current
    val closeLabel = stringResource(R.string.library_close)
    val shape = RoundedCornerShape(9.dp)
    Box(
        Modifier
            .size(48.dp)
            .clip(shape)
            .background(retro.titleInk)
            .border(2.dp, retro.ink, shape)
            .semantics { contentDescription = closeLabel }
            .clickable(role = Role.Button, onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_close),
            contentDescription = null,
            tint = retro.ink,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * Compact retro alert dialog: title, message and two or one 48dp actions.
 * Confirm sits on the right (primary/danger), cancel on the left.
 */
@Composable
fun RetroAlertDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String? = null,
    @DrawableRes iconRes: Int? = null,
    titleBarColor: Color = LocalRetroStyle.current.titleOrange,
    confirmPrimary: Boolean = true,
    confirmFill: Color? = null,
    confirmTextColor: Color? = null,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    RetroDialogWindow(
        title = title,
        onDismiss = onDismiss,
        titleBarColor = titleBarColor,
        iconRes = iconRes,
        footer = {
            if (dismissLabel != null) {
                RetroSupportButton(
                    text = dismissLabel,
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
            }
            RetroSupportButton(
                text = confirmLabel,
                onClick = onConfirm,
                primary = confirmPrimary,
                fill = confirmFill,
                textColor = confirmTextColor,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Text(
            text = message,
            color = retro.text,
            fontSize = 13.sp,
            lineHeight = RetroTypography.lineHeightSp(13f, 19f, thai).sp,
            modifier = Modifier.heightIn(min = 20.dp),
        )
    }
}
