package com.huabi.lens.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.huabi.lens.R
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroSupportChevron
import com.huabi.lens.ui.retro.RetroSupportNote
import com.huabi.lens.ui.retro.RetroSupportRow
import com.huabi.lens.ui.retro.RetroSupportScaffold
import com.huabi.lens.ui.retro.RetroSupportWindow

/** One card on the "Fix disappearing icon" page. */
data class KeepRunningCard(
    val id: KeepRunningItems.Id,
    val title: String,
    val line: String,
    val hasAction: Boolean,
    val onAction: (() -> Unit)? = null,
)

/**
 * Retro "Fix disappearing icon" page. Every recommended setting is a row in
 * one retro window; rows with a settings screen show a chevron and run the
 * Activity's ROM-first intent opener (with the App-info + toast fallback),
 * instruction-only rows have no chevron and are not clickable. When nothing
 * is left to recommend the window is replaced by the empty-state note. Under
 * the settings, always, sits the Report a bug card with the same two
 * gestures as before: tap emails the logs, hold opens the share sheet.
 */
@Composable
fun KeepRunningScreen(
    cards: List<KeepRunningCard>,
    onBack: () -> Unit,
    onReportBug: () -> Unit,
    onShareBug: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroSupportScaffold(
        title = stringResource(R.string.keep_running_title),
        titleBarColor = retro.titleOrange,
        iconRes = R.drawable.ic_mobile_wrench,
        onBack = onBack,
    ) {
        RetroSupportNote(stringResource(R.string.keep_running_intro))

        if (cards.isEmpty()) {
            RetroSupportNote(
                text = stringResource(R.string.keep_running_empty),
                textAlign = TextAlign.Center,
            )
        } else {
            RetroSupportWindow(
                title = stringResource(R.string.retro_keep_running_settings_title),
                titleBarColor = retro.titleTeal,
                iconRes = R.drawable.ic_mobile_wrench,
            ) {
                Column(Modifier.padding(vertical = 2.dp)) {
                    cards.forEachIndexed { index, card ->
                        if (index > 0) {
                            PixelRule(
                                color = retro.divider,
                                modifier = Modifier.padding(start = 62.dp, end = 13.dp),
                            )
                        }
                        val trailing: (@Composable () -> Unit)? =
                            if (card.hasAction && card.onAction != null) {
                                { RetroSupportChevron() }
                            } else {
                                null
                            }
                        RetroSupportRow(
                            title = card.title,
                            subtitle = card.line,
                            iconRes = KeepRunningCopy.iconRes(card.id),
                            badgeFill = if (card.id == KeepRunningItems.Id.ACCESSIBILITY) {
                                retro.soft(retro.accent, light = 0.5f, dark = 0.26f)
                            } else {
                                retro.panelSoft
                            },
                            enabled = true,
                            onClick = card.onAction,
                            trailing = trailing,
                        )
                    }
                }
            }
        }

        RetroSupportWindow(
            title = stringResource(R.string.retro_keep_running_help_title),
            titleBarColor = retro.titlePink,
            iconRes = R.drawable.ic_ai_info,
        ) {
            Column(Modifier.padding(vertical = 2.dp)) {
                RetroSupportRow(
                    title = stringResource(R.string.settings_support_report_bug_title),
                    subtitle = stringResource(R.string.settings_support_report_bug_subtitle),
                    iconRes = R.drawable.ic_send,
                    onClick = onReportBug,
                    onLongClick = onShareBug,
                    trailing = { RetroSupportChevron() },
                )
            }
        }
    }
}
