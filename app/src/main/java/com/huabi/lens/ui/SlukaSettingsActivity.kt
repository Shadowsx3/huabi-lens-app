package com.huabi.lens.ui

import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.sluka.SlukaStore
import com.huabi.lens.ui.retro.SlukaCredentialRoute
import com.huabi.lens.ui.retro.SlukaSettingsScreen
import com.huabi.lens.ui.retro.SlukaSettingsUiState
import com.huabi.lens.ui.retro.slukaCredentialRoute
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Give a settings page's scroll content a readable centred column: full width
 * on phones, capped at [maxWidthDp] on tablets and wide landscape windows.
 */
internal fun applyReadableContentWidth(content: View, maxWidthDp: Int = 600) {
    val resources = content.resources
    if (resources.configuration.screenWidthDp <= maxWidthDp) return
    val params = content.layoutParams
    params.width = (maxWidthDp * resources.displayMetrics.density).toInt()
    when (params) {
        is FrameLayout.LayoutParams -> params.gravity = Gravity.CENTER_HORIZONTAL
        is LinearLayout.LayoutParams -> params.gravity = Gravity.CENTER_HORIZONTAL
    }
    content.layoutParams = params
}

/**
 * Sluka server settings: sign in to a self-hosted Sluka server and pull the
 * known/learning words for the language being read. The word cards then show
 * each looked-up word's Sluka status, and the word list is cached on device
 * so lookups stay instant and offline.
 *
 * Drawn by the retro Compose [SlukaSettingsScreen]. The [SlukaStore] calls,
 * field/status persistence, busy-state button gating, pairing-code routing
 * ([slukaCredentialRoute]), disconnect toast and hide-known pref stay here
 * with the legacy behavior unchanged.
 */
class SlukaSettingsActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    private lateinit var prefs: Prefs
    private var server by mutableStateOf("")
    private var user by mutableStateOf("")
    private var password by mutableStateOf("")
    private var statusMessage by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var connected by mutableStateOf(false)
    private var summaryText by mutableStateOf("")
    private var lastSyncText by mutableStateOf("")
    private var hideKnown by mutableStateOf(false)

    private val lang by lazy { SlukaStore.langFor(prefs.sourceLangId) }

    private val ui: SlukaSettingsUiState
        get() = SlukaSettingsUiState(
            server = server,
            user = user,
            password = password,
            busy = busy,
            connected = connected,
            statusText = statusMessage,
            summaryText = summaryText,
            lastSyncText = lastSyncText,
            hideKnown = hideKnown,
        )

    @Composable
    override fun ComposeContent() {
        SlukaSettingsScreen(
            state = ui,
            onBack = { finish() },
            onServerChange = { server = it },
            onUserChange = { user = it },
            onPasswordChange = { password = it },
            onConnect = ::connectFromFields,
            onSync = ::syncNow,
            onDisconnect = ::disconnect,
            onHideKnownChange = ::updateHideKnown,
        )
    }

    override fun onContentCreated(savedInstanceState: Bundle?) {
        prefs = Prefs(this)
        if (savedInstanceState != null) {
            server = savedInstanceState.getString(STATE_SERVER).orEmpty()
            user = savedInstanceState.getString(STATE_USER).orEmpty()
            // The password is intentionally never put in saved instance state:
            // it lives only in this Activity's memory while the user types it.
            password = ""
            statusMessage = savedInstanceState.getString(STATE_STATUS).orEmpty()
        } else {
            server = SlukaStore.serverUrl(this)
            user = SlukaStore.user(this)
            statusMessage = ""
        }
        hideKnown = prefs.slukaHideKnownBoxes
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_SERVER, server)
        outState.putString(STATE_USER, user)
        outState.putString(STATE_STATUS, statusMessage)
    }

    override fun onResume() {
        super.onResume()
        if (::prefs.isInitialized) render()
    }

    private fun updateHideKnown(checked: Boolean) {
        hideKnown = checked
        prefs.slukaHideKnownBoxes = checked
    }

    private fun disconnect() {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            // signOut clears local state before its network call (best-effort
            // POST /api/logout), so the app is disconnected at once and the
            // device also leaves the server's signed-in device list.
            SlukaStore.signOut(this@SlukaSettingsActivity)
            server = ""
            user = ""
            password = ""
            statusMessage = ""
            busy = false
            render()
            Toast.makeText(
                this@SlukaSettingsActivity,
                R.string.sluka_status_not_connected,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun connectFromFields() {
        if (busy) return
        val base = server.trim()
        if (base.isEmpty()) {
            statusMessage = getString(R.string.sluka_error_no_server)
            return
        }
        val userText = user.trim()
        val passText = password
        // The Sluka server also signs a device in with a one-time 8-character
        // pairing code (POST /api/login {code, device, name}). A code is
        // accepted in either credential field when the other is empty: user
        // blank + code in Password, or code in User + Password blank.
        val route = slukaCredentialRoute(userText, passText)
        busy = true
        statusMessage = getString(R.string.sluka_status_checking)
        lifecycleScope.launch {
            val result = when (route) {
                SlukaCredentialRoute.CODE_IN_PASSWORD -> SlukaStore.connectWithCode(
                    this@SlukaSettingsActivity, base, passText,
                )
                SlukaCredentialRoute.CODE_IN_USER -> SlukaStore.connectWithCode(
                    this@SlukaSettingsActivity, base, userText,
                )
                SlukaCredentialRoute.PASSWORD -> SlukaStore.connect(
                    this@SlukaSettingsActivity, base, userText, passText,
                )
            }
            result.onFailure { e ->
                Log.w(TAG, "Sluka connect failed", e)
                busy = false
                statusMessage = failureStatus(SlukaFailureKind.CONNECT)
                render()
            }.onSuccess { info ->
                password = ""
                server = SlukaStore.serverUrl(this@SlukaSettingsActivity)
                user = SlukaStore.user(this@SlukaSettingsActivity)
                statusMessage = getString(
                    R.string.sluka_status_connected_to,
                    info.name.ifBlank { base },
                    SlukaStore.user(this@SlukaSettingsActivity),
                )
                // Pull the words right away so the cards have statuses as soon
                // as the person goes back to a game.
                statusMessage = getString(R.string.sluka_status_syncing)
                SlukaStore.refresh(this@SlukaSettingsActivity, lang)
                    .onFailure { e ->
                        Log.w(TAG, "Sluka refresh after connect failed", e)
                        statusMessage = failureStatus(SlukaFailureKind.SYNC)
                    }
                    .onSuccess { statusMessage = connectedStatus() }
                busy = false
                render()
            }
        }
    }

    private fun syncNow() {
        if (!SlukaStore.isConnected(this)) {
            statusMessage = getString(R.string.sluka_status_not_connected)
            render()
            return
        }
        busy = true
        statusMessage = getString(R.string.sluka_status_syncing)
        lifecycleScope.launch {
            SlukaStore.refresh(this@SlukaSettingsActivity, lang)
                .onFailure { e ->
                    Log.w(TAG, "Sluka sync failed", e)
                    statusMessage = failureStatus(SlukaFailureKind.SYNC)
                }
                .onSuccess { statusMessage = connectedStatus() }
            busy = false
            render()
        }
    }

    /** Typed failure kinds so the status line never shows raw store text. */
    private enum class SlukaFailureKind { CONNECT, SYNC }

    /** Localized status copy for a failed Sluka call. */
    private fun failureStatus(kind: SlukaFailureKind): String = when (kind) {
        SlukaFailureKind.CONNECT -> getString(R.string.sluka_status_not_connected)
        SlukaFailureKind.SYNC -> if (SlukaStore.isConnected(this)) {
            getString(R.string.sluka_grade_sync_failed_generic)
        } else {
            getString(R.string.sluka_status_not_connected)
        }
    }

    private fun connectedStatus(): String = getString(
        R.string.sluka_status_connected_to,
        SlukaStore.serverName(this).ifBlank { SlukaStore.serverUrl(this) },
        SlukaStore.user(this),
    )

    private fun render() {
        val isConnected = SlukaStore.isConnected(this)
        hideKnown = prefs.slukaHideKnownBoxes
        if (server.isBlank()) server = SlukaStore.serverUrl(this)

        // Keep a live progress or error sentence on screen; only fill in the
        // resting status when the field is blank or still says "not connected".
        val currentStatus = statusMessage
        if (isConnected) {
            if (currentStatus.isBlank() || currentStatus == getString(R.string.sluka_status_not_connected)) {
                statusMessage = connectedStatus()
            }
        } else if (currentStatus.isBlank()) {
            statusMessage = getString(R.string.sluka_status_not_connected)
        }
        connected = isConnected

        summaryText = if (isConnected) {
            val s = SlukaStore.summaryFor(this, lang)
            getString(R.string.settings_sluka_summary_counts, s.known, s.learning)
        } else {
            ""
        }

        val last = SlukaStore.lastSyncAt(this)
        lastSyncText = when {
            !isConnected -> ""
            last > 0L -> getString(
                R.string.sluka_last_synced,
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(last)),
            )
            else -> getString(R.string.sluka_never_synced)
        }
    }

    companion object {
        private const val TAG = "SlukaSettings"
        private const val STATE_SERVER = "sluka_field_server"
        private const val STATE_USER = "sluka_field_user"
        private const val STATE_STATUS = "sluka_field_status"
    }
}
