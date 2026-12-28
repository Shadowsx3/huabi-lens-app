package com.huabi.lens.ui.retro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.sluka.SlukaStore

/** State of the retro Sluka settings screen. */
data class SlukaSettingsUiState(
    val server: String = "",
    val user: String = "",
    val password: String = "",
    val busy: Boolean = false,
    val connected: Boolean = false,
    val statusText: String = "",
    val summaryText: String = "",
    val lastSyncText: String = "",
    val hideKnown: Boolean = false,
)

/** How the typed server credentials are submitted to [SlukaStore]. */
enum class SlukaCredentialRoute {
    /** Password field holds a pairing code (user blank). */
    CODE_IN_PASSWORD,

    /** User field holds a pairing code (password blank). */
    CODE_IN_USER,

    /** Ordinary user name + password sign-in. */
    PASSWORD,
}

/**
 * Chooses which Sluka sign-in call the two credential fields mean. The server
 * accepts an 8-character pairing code in either credential field when the
 * other is empty; otherwise it is a user/password sign-in. Mirrors the legacy
 * `codeInUser` / `codeInPassword` checks (password-code checked first).
 */
fun slukaCredentialRoute(userText: String, passwordText: String): SlukaCredentialRoute {
    // The Activity trims the user field before signing in; do the same here
    // so whitespace-only input counts as blank.
    val trimmedUser = userText.trim()
    val codeInUser = passwordText.isEmpty() && SlukaStore.normalizePairingCode(trimmedUser).isNotEmpty()
    val codeInPassword = trimmedUser.isEmpty() && SlukaStore.normalizePairingCode(passwordText).isNotEmpty()
    return when {
        codeInPassword -> SlukaCredentialRoute.CODE_IN_PASSWORD
        codeInUser -> SlukaCredentialRoute.CODE_IN_USER
        else -> SlukaCredentialRoute.PASSWORD
    }
}

/**
 * Retro Sluka settings page: server address, user name, masked password,
 * pairing-code hint, Connect button; status window with the state dot,
 * summary counts, last-sync line and the connected-only Sync now / Disconnect
 * actions; and the hide-known tap-to-lookup switch. All state and [SlukaStore]
 * calls stay in the Activity.
 */
@Composable
fun SlukaSettingsScreen(
    state: SlukaSettingsUiState,
    onBack: () -> Unit,
    onServerChange: (String) -> Unit,
    onUserChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onConnect: () -> Unit,
    onSync: () -> Unit,
    onDisconnect: () -> Unit,
    onHideKnownChange: (Boolean) -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    RetroSupportScaffold(
        title = stringResource(R.string.settings_cell_sluka),
        titleBarColor = retro.titleOrange,
        iconRes = R.drawable.ic_cloud,
        onBack = onBack,
    ) {
        RetroSupportNote(stringResource(R.string.sluka_page_description))

        RetroSupportWindow(
            title = stringResource(R.string.sluka_section_connection),
            titleBarColor = retro.titleOrange,
            iconRes = R.drawable.ic_cloud,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
            ) {
                RetroSupportLabel(
                    text = stringResource(R.string.sluka_server_label),
                    color = retro.text,
                )
                Spacer(Modifier.height(6.dp))
                RetroInputField(
                    value = state.server,
                    onValueChange = onServerChange,
                    placeholder = stringResource(R.string.sluka_server_url_hint),
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                RetroSupportLabel(
                    text = stringResource(R.string.sluka_user_hint),
                    color = retro.text,
                )
                Spacer(Modifier.height(6.dp))
                RetroInputField(
                    value = state.user,
                    onValueChange = onUserChange,
                    placeholder = stringResource(R.string.sluka_user_hint),
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Done,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                RetroSupportLabel(
                    text = stringResource(R.string.sluka_password_hint),
                    color = retro.text,
                )
                Spacer(Modifier.height(6.dp))
                RetroInputField(
                    value = state.password,
                    onValueChange = onPasswordChange,
                    placeholder = stringResource(R.string.sluka_password_hint),
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.sluka_pairing_hint),
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = RetroTypography.lineHeightSp(12f, 17f, thai).sp,
                )
                Spacer(Modifier.height(14.dp))
                RetroSupportButton(
                    text = stringResource(R.string.sluka_connect),
                    onClick = onConnect,
                    enabled = !state.busy,
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        RetroSupportWindow(
            title = stringResource(R.string.sluka_section_status),
            titleBarColor = retro.titleTeal,
            iconRes = R.drawable.ic_sync,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RetroSupportStatus(
                    text = state.statusText,
                    tone = if (state.connected) RetroTone.ACTIVE else RetroTone.IDLE,
                )
                if (state.connected) {
                    if (state.summaryText.isNotBlank()) {
                        Text(
                            state.summaryText,
                            color = retro.text,
                            fontSize = 14.sp,
                            lineHeight = RetroTypography.lineHeightSp(14f, 20f, thai).sp,
                            modifier = Modifier.padding(start = 22.dp),
                        )
                    }
                    if (state.lastSyncText.isNotBlank()) {
                        Text(
                            state.lastSyncText,
                            color = retro.textMuted,
                            fontSize = 12.sp,
                            lineHeight = RetroTypography.lineHeightSp(12f, 17f, thai).sp,
                            modifier = Modifier.padding(start = 22.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    RetroSupportButton(
                        text = stringResource(R.string.sluka_sync_now),
                        onClick = onSync,
                        enabled = !state.busy && state.connected,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    RetroSupportButton(
                        text = stringResource(R.string.sluka_disconnect),
                        onClick = onDisconnect,
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        RetroSupportWindow(
            title = stringResource(R.string.sluka_section_lookup),
            titleBarColor = retro.titlePink,
            iconRes = R.drawable.ic_dictionary,
        ) {
            RetroSupportSwitchRow(
                title = stringResource(R.string.sluka_hide_known_title),
                subtitle = stringResource(R.string.sluka_hide_known_subtitle),
                checked = state.hideKnown,
                onCheckedChange = onHideKnownChange,
            )
        }
    }
}
