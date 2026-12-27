package com.huabi.lens.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.companion.CompanionNsd
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroSupportNote
import com.huabi.lens.ui.retro.RetroSupportScaffold
import com.huabi.lens.ui.retro.RetroSupportStatus
import com.huabi.lens.ui.retro.RetroSupportTextField
import com.huabi.lens.ui.retro.RetroSupportWindow
import com.huabi.lens.ui.retro.RetroTone

/**
 * View state for [CompanionWebScreen], pushed from [CompanionWebActivity]'s
 * existing render methods. Every label is already resolved by the Activity so
 * the screen stays a pure projection of the Activity's state.
 */
data class CompanionWebUiState(
    val serverButtonLabel: String = "",
    val serverButtonEnabled: Boolean = true,
    val statusText: String = "",
    val statusTone: RetroTone = RetroTone.IDLE,
    val showUrlNote: Boolean = false,
    val showUrls: Boolean = false,
    val urlsText: String = "",
    val showAddressActions: Boolean = false,
    val findButtonLabel: String = "",
    val showFindProgress: Boolean = false,
    val findStatusText: String = "",
    val foundDevices: List<CompanionNsd.FoundDevice> = emptyList(),
    val sendAddress: String = "",
    val sendAddressEnabled: Boolean = true,
    val sendButtonLabel: String = "",
    val sendButtonEnabled: Boolean = true,
    val sendStatusText: String = "",
    val sendTone: RetroTone = RetroTone.IDLE,
    val streamButtonLabel: String = "",
    val streamStatusText: String = "",
    val streamTone: RetroTone = RetroTone.IDLE,
)

/**
 * Retro Companion web page: same four groups as the legacy XML page (local
 * server, link another device, stream this screen, clipboard text stream)
 * drawn as retro windows on the wallpaper. All behavior stays in the Activity;
 * this composable only renders [state] and forwards the existing actions.
 */
@Composable
fun CompanionWebScreen(
    state: CompanionWebUiState,
    onBack: () -> Unit,
    onToggleServer: () -> Unit,
    onCopyAddress: () -> Unit,
    onShareAddress: () -> Unit,
    onToggleFind: () -> Unit,
    onOpenDevice: (CompanionNsd.FoundDevice) -> Unit,
    onSendAddressChange: (String) -> Unit,
    onToggleSend: () -> Unit,
    onToggleStream: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroSupportScaffold(
        title = stringResource(R.string.settings_cell_companion),
        titleBarColor = retro.titleTeal,
        iconRes = R.drawable.ic_cloud,
        onBack = onBack,
    ) {
        RetroSupportNote(stringResource(R.string.companion_page_description))

        // ── Local server ─────────────────────────────────────────────────
        RetroSupportWindow(
            title = stringResource(R.string.companion_section_server),
            titleBarColor = retro.titleTeal,
            iconRes = R.drawable.ic_cloud,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RetroSupportButton(
                    text = state.serverButtonLabel,
                    onClick = onToggleServer,
                    primary = true,
                    enabled = state.serverButtonEnabled,
                    modifier = Modifier.fillMaxWidth(),
                )
                RetroSupportStatus(state.statusText, state.statusTone)

                if (state.showUrlNote) {
                    Text(
                        stringResource(R.string.companion_url_note),
                        color = retro.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 16.sp,
                    )
                }
                if (state.showUrls) {
                    val shape = RoundedCornerShape(10.dp)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(retro.panelInset)
                            .border(2.dp, retro.ink, shape)
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                state.urlsText,
                                color = retro.text,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
                if (state.showAddressActions) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RetroSupportButton(
                            text = stringResource(R.string.companion_copy_address),
                            onClick = onCopyAddress,
                            iconRes = R.drawable.ic_copy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        RetroSupportButton(
                            text = stringResource(R.string.companion_share_address),
                            onClick = onShareAddress,
                            iconRes = R.drawable.ic_send,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        // ── Link another device ──────────────────────────────────────────
        RetroSupportWindow(
            title = stringResource(R.string.companion_link_section),
            titleBarColor = retro.titlePink,
            iconRes = R.drawable.ic_wifi,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.companion_link_intro),
                    color = retro.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                RetroSupportButton(
                    text = state.findButtonLabel,
                    onClick = onToggleFind,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.showFindProgress) {
                        CircularProgressIndicator(
                            color = retro.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(
                        state.findStatusText,
                        color = retro.text,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (state.foundDevices.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.foundDevices.forEach { device ->
                            RetroSupportButton(
                                text = stringResource(
                                    R.string.companion_find_open_device,
                                    device.displayName,
                                ),
                                onClick = { onOpenDevice(device) },
                                iconRes = R.drawable.ic_open_in_new,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }

        RetroSupportNote(stringResource(R.string.companion_retroarch_note))

        // ── Stream this screen to another device ─────────────────────────
        RetroSupportWindow(
            title = stringResource(R.string.companion_send_section),
            titleBarColor = retro.titleOrange,
            iconRes = R.drawable.ic_send,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.companion_send_intro),
                    color = retro.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(R.string.companion_send_address_label),
                        color = retro.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 16.sp,
                    )
                    RetroSupportTextField(
                        value = state.sendAddress,
                        onValueChange = onSendAddressChange,
                        placeholder = stringResource(R.string.companion_send_address_hint),
                        enabled = state.sendAddressEnabled,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                RetroSupportButton(
                    text = state.sendButtonLabel,
                    onClick = onToggleSend,
                    primary = true,
                    enabled = state.sendButtonEnabled,
                    modifier = Modifier.fillMaxWidth(),
                )
                RetroSupportStatus(state.sendStatusText, state.sendTone)
            }
        }

        // ── Clipboard text stream ────────────────────────────────────────
        RetroSupportWindow(
            title = stringResource(R.string.companion_stream_section),
            titleBarColor = retro.titleYellow,
            iconRes = R.drawable.ic_content_paste,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.companion_stream_intro),
                    color = retro.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                RetroSupportButton(
                    text = state.streamButtonLabel,
                    onClick = onToggleStream,
                    modifier = Modifier.fillMaxWidth(),
                )
                RetroSupportStatus(state.streamStatusText, state.streamTone)
            }
        }

        Spacer(Modifier.height(4.dp))
    }
}
