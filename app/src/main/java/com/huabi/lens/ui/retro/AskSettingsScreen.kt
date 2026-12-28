package com.huabi.lens.ui.retro

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.ask.AskPreset

/**
 * Retro Ask settings page: the saved questions (each under the add row, in
 * [AskPresets.ordered] order) where a row opens [AskPresetEditorActivity] for
 * that question, and the Advanced window with the system prompt and the word
 * question rows opening the prompt editor. The Activity owns navigation and
 * re-reads the list on every resume.
 */
@Composable
fun AskSettingsScreen(
    presets: List<AskPreset>,
    onBack: () -> Unit,
    onAddQuestion: () -> Unit,
    onEditQuestion: (String) -> Unit,
    onOpenSystemPrompt: () -> Unit,
    onOpenWordPrompt: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroSupportScaffold(
        title = stringResource(R.string.settings_cell_ask),
        titleBarColor = retro.titlePink,
        iconRes = R.drawable.ic_ai_info,
        onBack = onBack,
    ) {
        RetroSupportWindow(
            title = stringResource(R.string.ask_settings_header_saved),
            titleBarColor = retro.titlePink,
            iconRes = R.drawable.ic_ai_info,
        ) {
            Column(Modifier.padding(vertical = 2.dp)) {
                RetroSupportRow(
                    title = stringResource(R.string.ask_settings_add_title),
                    iconRes = R.drawable.ic_add,
                    badgeFill = retro.soft(retro.accent, light = 0.5f, dark = 0.26f),
                    iconTint = retro.onSoft(retro.accent),
                    onClick = onAddQuestion,
                    trailing = { RetroSupportChevron() },
                )
                presets.forEach { preset ->
                    PixelRule(
                        color = retro.divider,
                        modifier = Modifier.padding(start = 13.dp, end = 13.dp),
                    )
                    AskPresetRow(
                        title = preset.title,
                        question = preset.question,
                        onClick = { onEditQuestion(preset.id) },
                    )
                }
            }
        }

        RetroSupportWindow(
            title = stringResource(R.string.ask_settings_header_advanced),
            titleBarColor = retro.titleTeal,
            iconRes = R.drawable.ic_description,
        ) {
            Column(Modifier.padding(vertical = 2.dp)) {
                RetroSupportRow(
                    title = stringResource(R.string.ask_prompt_system_row_title),
                    subtitle = stringResource(R.string.ask_prompt_system_row_subtitle),
                    onClick = onOpenSystemPrompt,
                    trailing = { RetroSupportChevron() },
                )
                PixelRule(
                    color = retro.divider,
                    modifier = Modifier.padding(start = 13.dp, end = 13.dp),
                )
                RetroSupportRow(
                    title = stringResource(R.string.ask_prompt_word_row_title),
                    subtitle = stringResource(R.string.ask_prompt_word_row_subtitle),
                    onClick = onOpenWordPrompt,
                    trailing = { RetroSupportChevron() },
                )
            }
        }
    }
}

/** Saved-question row: title plus the question clipped to one line. */
@Composable
private fun AskPresetRow(
    title: String,
    question: String,
    onClick: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = retro.text,
                fontSize = 15.sp,
                fontWeight = RetroTypography.weight(FontWeight.Bold, thai),
                lineHeight = RetroTypography.lineHeightSp(15f, 19f, thai).sp,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                question,
                color = retro.textMuted,
                fontSize = 12.5.sp,
                lineHeight = RetroTypography.lineHeightSp(12.5f, 17f, thai).sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        RetroSupportChevron()
    }
}
