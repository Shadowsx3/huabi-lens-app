package com.huabi.lens.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.panelAccent
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroSupportScaffold
import com.huabi.lens.ui.retro.RetroSupportSwitchRow
import com.huabi.lens.ui.retro.RetroSupportWindow
import com.huabi.lens.ui.retro.RetroTypography
import com.huabi.lens.ui.retro.isRetroThaiLocale
import com.huabi.lens.ui.retro.onFillInk

/** One language row in the Fonts card: label plus its imported file name, if any. */
data class AppearanceFontSlot(
    val key: String,
    val label: String,
    val customName: String? = null,
)

/**
 * Retro Appearance settings page: theme-mode tiles (System / Dark / Light),
 * the accent colour swatches, the "Readings in hover magnifier" switch and
 * per-language font import (system font by default). Same state source
 * ([AppearanceViewModel]) and same write-then-recreate behavior as before;
 * only the presentation moved to Compose.
 */
@Composable
fun AppearanceScreen(
    state: AppearanceUiState,
    hoverReadings: Boolean,
    onBack: () -> Unit,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onAccentSelected: (AccentColor) -> Unit,
    onHoverReadingsChange: (Boolean) -> Unit,
    fontSlots: List<AppearanceFontSlot> = emptyList(),
    fontMessage: String? = null,
    onImportFont: (String) -> Unit = {},
    onRemoveFont: (String) -> Unit = {},
) {
    val retro = LocalRetroStyle.current
    val thaiUi = isRetroThaiLocale()
    RetroSupportScaffold(
        title = stringResource(R.string.settings_cell_appearance),
        titleBarColor = retro.titlePink,
        iconRes = R.drawable.ic_palette,
        onBack = onBack,
    ) {
        RetroSupportWindow(
            title = stringResource(R.string.retro_appearance_window_title),
            titleBarColor = retro.titlePink,
            iconRes = R.drawable.ic_palette,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ThemeModePicker(
                    current = state.themeMode,
                    onThemeModeSelected = onThemeModeSelected,
                )
                PixelRule(color = retro.divider)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.pt_accent_label),
                        color = retro.text,
                        fontSize = 13.sp,
                        lineHeight = RetroTypography.lineHeightSp(13f, 20f, thaiUi).sp,
                        fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thaiUi),
                    )
                    Text(
                        stringResource(state.accent.displayName),
                        color = retro.panelAccent,
                        fontSize = 13.sp,
                        lineHeight = RetroTypography.lineHeightSp(13f, 20f, thaiUi).sp,
                        fontWeight = RetroTypography.weight(FontWeight.Bold, thaiUi),
                    )
                }
                AccentPicker(
                    current = state.accent,
                    onAccentSelected = onAccentSelected,
                )
            }
            PixelRule(
                color = retro.divider,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
            RetroSupportSwitchRow(
                title = stringResource(R.string.settings_hover_readings_title),
                subtitle = stringResource(R.string.settings_hover_readings_subtitle),
                checked = hoverReadings,
                onCheckedChange = onHoverReadingsChange,
            )
        }
        if (fontSlots.isNotEmpty()) {
            RetroSupportWindow(
                title = stringResource(R.string.settings_fonts_title),
                titleBarColor = retro.titleTeal,
                iconRes = R.drawable.ic_edit,
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        stringResource(R.string.settings_fonts_subtitle),
                        color = retro.textMuted,
                        fontSize = 12.5.sp,
                        lineHeight = RetroTypography.lineHeightSp(12.5f, 19f, thaiUi).sp,
                    )
                    if (!fontMessage.isNullOrBlank()) {
                        Text(
                            text = fontMessage,
                            color = retro.text,
                            fontSize = 12.5.sp,
                            lineHeight = RetroTypography.lineHeightSp(12.5f, 19f, thaiUi).sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(9.dp))
                                .background(retro.panelInset)
                                .border(1.5.dp, retro.ink.copy(alpha = 0.55f), RoundedCornerShape(9.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        PixelRule(color = retro.divider)
                    }
                    fontSlots.forEachIndexed { index, slot ->
                        if (index > 0) PixelRule(color = retro.divider)
                        FontSlotRow(
                            slot = slot,
                            onImport = { onImportFont(slot.key) },
                            onRemove = { onRemoveFont(slot.key) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FontSlotRow(
    slot: AppearanceFontSlot,
    onImport: () -> Unit,
    onRemove: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thaiUi = isRetroThaiLocale()
    val stacked = RetroTypography.stackPairedButtons(LocalDensity.current.fontScale)
    val importLabel = stringResource(
        if (slot.customName != null) R.string.settings_fonts_replace else R.string.settings_fonts_import,
    )
    val removeLabel = stringResource(R.string.settings_fonts_remove)
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(
            text = slot.label,
            color = retro.text,
            fontSize = 13.5.sp,
            lineHeight = RetroTypography.lineHeightSp(13.5f, 20f, thaiUi).sp,
            fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thaiUi),
        )
        Text(
            text = slot.customName ?: stringResource(R.string.settings_fonts_system),
            color = if (slot.customName != null) retro.text else retro.textMuted,
            fontSize = 11.5.sp,
            lineHeight = RetroTypography.lineHeightSp(11.5f, 17.5f, thaiUi).sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (slot.key == HuabiFonts.SLOT_TH) {
            // Thai vowels and tone marks stack above and below the letter, so
            // the Thai slot explains what to look for when marks crowd or clip.
            Text(
                stringResource(R.string.ui_polish_thai_font_hint),
                color = retro.textMuted,
                fontSize = 12.sp,
                lineHeight = RetroTypography.lineHeightSp(12f, 18f, thaiUi).sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(retro.panelInset)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        if (stacked) {
            // Large font scales: give each label its own full-width row so
            // long translated action names wrap cleanly instead of crowding.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (slot.customName != null) {
                    RetroSupportButton(
                        text = removeLabel,
                        onClick = onRemove,
                        modifier = Modifier.fillMaxWidth(),
                        iconRes = R.drawable.ic_delete,
                    )
                }
                RetroSupportButton(
                    text = importLabel,
                    onClick = onImport,
                    modifier = Modifier.fillMaxWidth(),
                    primary = slot.customName == null,
                    iconRes = R.drawable.ic_folder,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (slot.customName != null) {
                    RetroSupportButton(
                        text = removeLabel,
                        onClick = onRemove,
                        modifier = Modifier.weight(1f),
                        iconRes = R.drawable.ic_delete,
                    )
                }
                RetroSupportButton(
                    text = importLabel,
                    onClick = onImport,
                    modifier = Modifier.weight(1f),
                    primary = slot.customName == null,
                    iconRes = R.drawable.ic_folder,
                )
            }
        }
    }
}

@Composable
private fun ThemeModePicker(
    current: ThemeMode,
    onThemeModeSelected: (ThemeMode) -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thaiUi = isRetroThaiLocale()
    val modes = listOf(
        ThemeMode.SYSTEM to stringResource(R.string.pt_theme_mode_system),
        ThemeMode.DARK to stringResource(R.string.pt_theme_mode_dark),
        ThemeMode.LIGHT to stringResource(R.string.pt_theme_mode_light),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .selectableGroup(),
    ) {
        modes.forEachIndexed { index, (mode, label) ->
            if (index > 0) Spacer(Modifier.width(8.dp))
            val selected = mode == current
            val shape = RoundedCornerShape(12.dp)
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(shape)
                    .background(if (selected) retro.accent else retro.panelSoft)
                    .border(2.dp, retro.ink, shape)
                    .selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { onThemeModeSelected(mode) },
                    )
                    .padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ThemeModeSwatch(mode)
                Spacer(Modifier.height(6.dp))
                Text(
                    label,
                    color = if (selected) onFillInk(retro.accent) else retro.text,
                    fontSize = 12.sp,
                    lineHeight = RetroTypography.lineHeightSp(12f, 18f, thaiUi).sp,
                    fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thaiUi),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(2.dp))
            }
        }
    }
}

@Composable
private fun ThemeModeSwatch(mode: ThemeMode) {
    val retro = LocalRetroStyle.current
    val darkBg = colorResource(R.color.pt_dark_bg)
    val darkText = colorResource(R.color.pt_dark_text)
    val lightBg = colorResource(R.color.pt_light_bg)
    val lightText = colorResource(R.color.pt_light_text)
    val shape = RoundedCornerShape(8.dp)
    val background = when (mode) {
        ThemeMode.DARK -> Modifier.background(darkBg)
        ThemeMode.LIGHT -> Modifier.background(lightBg)
        ThemeMode.SYSTEM -> Modifier.drawBehind {
            drawRect(lightBg)
            val path = Path().apply {
                moveTo(0f, 0f)
                lineTo(size.width, 0f)
                lineTo(0f, size.height)
                close()
            }
            drawPath(path, darkBg)
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(shape)
            .then(background)
            .border(1.5.dp, retro.ink, shape),
    ) {
        if (mode != ThemeMode.SYSTEM) {
            val barColor = if (mode == ThemeMode.DARK) darkText else lightText
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(0.40f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(barColor.copy(alpha = 0.8f)),
                )
                Box(
                    Modifier
                        .fillMaxWidth(0.70f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(barColor.copy(alpha = 0.4f)),
                )
                Box(
                    Modifier
                        .fillMaxWidth(0.55f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(barColor.copy(alpha = 0.4f)),
                )
            }
        }
    }
}

@Composable
private fun AccentPicker(
    current: AccentColor,
    onAccentSelected: (AccentColor) -> Unit,
) {
    val retro = LocalRetroStyle.current
    val accents = AccentColor.values().toList()
    Column(
        modifier = Modifier.selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        accents.chunked(4).forEach { rowAccents ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rowAccents.forEach { accent ->
                    val swatch = colorResource(accent.color)
                    val selected = accent == current
                    val name = stringResource(accent.displayName)
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .border(
                                width = 2.dp,
                                color = if (selected) swatch else Color.Transparent,
                                shape = CircleShape,
                            )
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = { onAccentSelected(accent) },
                            )
                            .semantics { contentDescription = name }
                            .padding(8.dp),
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                                .background(swatch)
                                .border(1.5.dp, retro.ink, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            // A tick, not colour alone, marks the chosen accent.
                            if (selected) {
                                Icon(
                                    painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    tint = onFillInk(swatch),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
