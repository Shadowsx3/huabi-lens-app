package com.huabi.lens.ui.retro

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Retro single-line input used by the retro-migrated reference and settings
 * screens (Grammar guide search, Word log search, Sluka server fields and the
 * Dictionary lookup search). Same ink-bordered inset look as the shared
 * [RetroSupportTextField], with keyboard type, IME action, masking, a leading
 * icon and optional trailing actions.
 */
@Composable
fun RetroInputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    singleLine: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    onImeAction: (() -> Unit)? = null,
    @DrawableRes leadingIconRes: Int? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val focusManager = LocalFocusManager.current
    val shape = RoundedCornerShape(10.dp)
    val submit: () -> Unit = {
        focusManager.clearFocus()
        onImeAction?.invoke()
    }
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.55f)
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(retro.panelInset)
            .border(2.dp, retro.ink, shape)
            .padding(
                start = if (leadingIconRes != null) 10.dp else 11.dp,
                end = if (trailing != null) 4.dp else 11.dp,
                top = 4.dp,
                bottom = 4.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIconRes != null) {
            Icon(
                painterResource(leadingIconRes),
                contentDescription = null,
                tint = retro.textHint,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Box(
            Modifier
                .weight(1f)
                .padding(vertical = 2.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    placeholder,
                    color = retro.textHint,
                    fontSize = 14.sp,
                    lineHeight = RetroTypography.lineHeightSp(14f, 19f, thai).sp,
                    maxLines = if (singleLine) 1 else 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = singleLine,
                maxLines = if (singleLine) 1 else 8,
                minLines = if (singleLine) 1 else 3,
                textStyle = TextStyle(
                    color = retro.text,
                    fontSize = 15.sp,
                    lineHeight = RetroTypography.lineHeightSp(15f, 21f, thai).sp,
                ),
                cursorBrush = SolidColor(retro.accent),
                visualTransformation = visualTransformation,
                keyboardOptions = KeyboardOptions(
                    keyboardType = keyboardType,
                    imeAction = imeAction,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { submit() },
                    onSearch = { submit() },
                    onGo = { submit() },
                    onSend = { submit() },
                    onNext = { submit() },
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(2.dp))
            trailing()
        }
    }
}

/** Retro pill chip for level and status filter rows. */
@Composable
fun RetroFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .clip(shape)
            .background(if (selected) retro.accent else retro.panel)
            .border(2.dp, retro.ink, shape)
            .heightIn(min = 48.dp)
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) onFillInk(retro.accent) else retro.text,
            fontSize = 12.sp,
            fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
            lineHeight = RetroTypography.lineHeightSp(12f, 16f, thai).sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Compact inkless icon action used inside retro input fields. */
@Composable
fun RetroIconAction(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val retro = LocalRetroStyle.current
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .size(48.dp)
            .clip(RoundedCornerShape(9.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = contentDescription,
            tint = retro.textMuted,
            modifier = Modifier.size(20.dp),
        )
    }
}
