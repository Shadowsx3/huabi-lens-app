package com.huabi.lens.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.huabi.lens.R
import com.huabi.lens.capture.CaptureBackendResolver
import com.huabi.lens.companion.CompanionHub
import com.huabi.lens.companion.CompanionNsd
import com.huabi.lens.companion.RemoteFrameSender
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Starts and stops the local-network companion web server and shows the
 * addresses a second device on the same Wi-Fi can open. The page is read-only
 * and protected by the private token in each address.
 *
 * The UI is a retro Compose screen ([CompanionWebScreen]); all state and
 * behavior (server lifecycle, discovery, screen streaming, clipboard stream,
 * send-to-device) stay here, and the `render*` methods only push labels and
 * state into [ui], exactly like the old view updates.
 */
class CompanionWebActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    private var ui by mutableStateOf(CompanionWebUiState())
    private var sendAddress by mutableStateOf("")
    private var ready = false

    private var starting = false
    private var startError: String? = null

    private var discovering = false
    private var discoveryError = false
    private var foundDevices: List<CompanionNsd.FoundDevice> = emptyList()

    private var preparingSend = false
    private var sendError = false
    private var sendStatusFromSender = false
    private var sendStatusText: String? = null

    private var streamEnabled = false
    private var streamAttached = false
    private var lastClipText: String? = null
    private var lastIngestedClip: String? = null
    private var clipboardManager: ClipboardManager? = null
    private val clipQueue = Channel<String>(Channel.UNLIMITED)
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { onClipboardChanged() }

    private val discoveryListener = object : CompanionNsd.DiscoveryListener {
        override fun onDevicesChanged(devices: List<CompanionNsd.FoundDevice>) {
            foundDevices = devices
            renderDiscovery()
        }

        override fun onError(message: String?) {
            discovering = false
            discoveryError = true
            foundDevices = emptyList()
            renderDiscovery()
        }
    }

    override fun onContentCreated(savedInstanceState: Bundle?) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        sendAddress = savedInstanceState?.getString(STATE_SEND_ADDRESS)
            ?: prefs.getString(KEY_SEND_ADDRESS, "").orEmpty()
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        streamEnabled = false
        // One consumer orders captures and keeps translation off the main
        // thread, so fast copies append in arrival order.
        lifecycleScope.launch {
            for (line in clipQueue) {
                val translation = withContext(Dispatchers.IO) { translateClip(line.take(2000)) }
                withContext(Dispatchers.IO) { CompanionHub.addSentence(applicationContext, line.take(2000), translation) }
                if (isDestroyed || isFinishing) continue
                lastClipText = line
                renderStream()
            }
        }
        ready = true
        render()
        renderDiscovery()
        renderSend()
        renderStream()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_SEND_ADDRESS, sendAddress)
    }

    @Composable
    override fun ComposeContent() {
        CompanionWebScreen(
            state = ui.copy(sendAddress = sendAddress),
            onBack = { finish() },
            onToggleServer = {
                if (CompanionHub.isServerRunning()) stopServer() else startServer()
            },
            onCopyAddress = { copyAddress() },
            onShareAddress = { shareAddress() },
            onToggleFind = { if (discovering) stopFinding() else startFinding() },
            onOpenDevice = { openDevice(it) },
            onSendAddressChange = { sendAddress = it },
            onToggleSend = { toggleSending() },
            onToggleStream = { toggleClipboardWatch() },
        )
    }

    override fun onResume() {
        super.onResume()
        if (streamEnabled && !streamAttached) attachClipboardListener()
        if (ready && !starting) {
            startError = null
            render()
        }
        if (ready) renderDiscovery()
        if (ready) {
            if (RemoteFrameSender.isRunning() && sendStatusText == null) {
                sendStatusText = getString(
                    R.string.companion_send_status_sending,
                    RemoteFrameSender.currentTarget().orEmpty(),
                )
                sendStatusFromSender = true
            }
            renderSend()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android 10+ only returns primaryClip to the focused app; ingesting
        // on focus (not onResume) catches the line copied in another app
        // after returning here.
        if (hasFocus && streamEnabled && streamAttached) ingestCurrentClipboard()
    }

    override fun onPause() {
        super.onPause()
        detachClipboardListener()
        if (ready && discovering) {
            discovering = false
            CompanionNsd.stopDiscovery()
            renderDiscovery()
        }
    }

    override fun onDestroy() {
        RemoteFrameSender.stop()
        super.onDestroy()
    }

    // ── Send this screen to the other device ─────────────────────────────

    private fun toggleSending() {
        if (RemoteFrameSender.isRunning()) {
            stopSending()
            return
        }
        if (preparingSend) return
        val raw = sendAddress.trim()
        val parsed = RemoteFrameSender.parseTarget(raw)
        if (parsed.isFailure) {
            sendStatusFromSender = false
            sendError = true
            sendStatusText = urlErrorText(parsed.exceptionOrNull())
            renderSend()
            return
        }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_SEND_ADDRESS, raw)
            .apply()
        preparingSend = true
        sendStatusFromSender = false
        sendError = false
        sendStatusText = getString(R.string.companion_send_status_permission)
        renderSend()
        lifecycleScope.launch {
            val allowed = try {
                CaptureBackendResolver.active().ensureCaptureReady()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (isDestroyed || isFinishing) return@launch
            preparingSend = false
            if (allowed) {
                val started = RemoteFrameSender.start(
                    context = applicationContext,
                    companionUrl = raw,
                    onStatus = { status ->
                        if (!isDestroyed) {
                            sendStatusFromSender = true
                            sendError = false
                            sendStatusText = status
                            renderSend()
                        }
                    },
                )
                if (started.isFailure) {
                    sendStatusFromSender = false
                    sendError = true
                    sendStatusText = getString(R.string.companion_send_status_start_failed)
                }
            } else {
                sendStatusFromSender = false
                sendError = true
                sendStatusText = getString(R.string.companion_send_status_denied)
            }
            renderSend()
        }
    }

    private fun stopSending() {
        RemoteFrameSender.stop()
        sendStatusFromSender = false
        sendError = false
        sendStatusText = getString(R.string.companion_send_status_stopped)
        renderSend()
    }

    private fun renderSend() {
        if (!ready) return
        val running = RemoteFrameSender.isRunning()
        if (!running && sendStatusFromSender) {
            sendStatusFromSender = false
            sendStatusText = getString(R.string.companion_send_status_stopped)
        }
        ui = ui.copy(
            sendButtonLabel = getString(
                when {
                    preparingSend -> R.string.companion_send_preparing
                    running -> R.string.companion_send_stop
                    else -> R.string.companion_send_start
                }
            ),
            sendButtonEnabled = !preparingSend,
            sendAddressEnabled = !running && !preparingSend,
            sendStatusText = sendStatusText ?: getString(R.string.companion_send_status_idle),
            sendTone = CompanionUiLogic.sendTone(
                preparing = preparingSend,
                error = sendError,
                running = running,
                hasStatus = sendStatusText != null,
            ),
        )
    }

    private fun urlErrorText(error: Throwable?): String {
        val res = when ((error as? RemoteFrameSender.InvalidUrlException)?.problem) {
            RemoteFrameSender.UrlProblem.EMPTY -> R.string.companion_send_error_empty
            RemoteFrameSender.UrlProblem.SCHEME -> R.string.companion_send_error_scheme
            RemoteFrameSender.UrlProblem.HOST -> R.string.companion_send_error_host
            RemoteFrameSender.UrlProblem.PORT -> R.string.companion_send_error_port
            RemoteFrameSender.UrlProblem.TOKEN_MISSING -> R.string.companion_send_error_token_missing
            RemoteFrameSender.UrlProblem.TOKEN_INVALID -> R.string.companion_send_error_token_invalid
            RemoteFrameSender.UrlProblem.MALFORMED, null -> R.string.companion_send_error_invalid
        }
        return getString(res)
    }

    // ── Clipboard text stream ────────────────────────────────────────────

    private fun toggleClipboardWatch() {
        streamEnabled = !streamEnabled
        if (streamEnabled) attachClipboardListener() else detachClipboardListener()
        renderStream()
    }

    private fun attachClipboardListener() {
        val cm = clipboardManager ?: return
        if (streamAttached) return
        streamAttached = runCatching { cm.addPrimaryClipChangedListener(clipListener) }.isSuccess
        renderStream()
    }

    private fun detachClipboardListener() {
        val cm = clipboardManager
        if (streamAttached && cm != null) {
            runCatching { cm.removePrimaryClipChangedListener(clipListener) }
        }
        streamAttached = false
        if (ready) renderStream()
    }

    private fun onClipboardChanged() {
        if (!streamAttached) return
        ingestCurrentClipboard()
    }

    private fun ingestCurrentClipboard() {
        val clip = clipboardManager?.primaryClip ?: return
        if (clip.itemCount == 0) return
        val desc = clip.description
        // Password managers and OTP apps flag sensitive clips; never copy
        // those into the LAN log.
        if (desc != null) {
            val sensitive = desc.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
            if (sensitive) return
            val mimes = desc.mimeTypeCount
            var plain = mimes == 0
            for (i in 0 until mimes) {
                val m = desc.getMimeType(i)
                if (m == "text/plain" || m == "text/html") plain = true
            }
            if (!plain) return
        }
        val item = clip.getItemAt(0)
        // Text fields only: coerceToText on a content URI reads the provider
        // on the main thread and can block. HTML clips use their plain text.
        val text = (item.text ?: item.htmlText)?.toString()?.trim().orEmpty()
        if (text.isEmpty() || text == lastIngestedClip || text == lastClipText) return
        lastIngestedClip = text
        clipQueue.trySend(text)
    }

    private suspend fun translateClip(line: String): String = try {
        val prefs = com.huabi.lens.Prefs(applicationContext)
        val src = prefs.sourceLangId
        if (com.huabi.lens.language.SourceLanguageProfiles[src].translationCode == prefs.targetLang) {
            ""
        } else {
            kotlinx.coroutines.withTimeoutOrNull(5000) {
                com.huabi.lens.translation.MlKitBackend().translate(
                    line,
                    com.huabi.lens.language.SourceLanguageProfiles[src].translationCode,
                    prefs.targetLang,
                )
            }.orEmpty()
        }
    } catch (e: Exception) {
        ""
    }

    private fun renderStream() {
        if (!ready) return
        ui = ui.copy(
            streamButtonLabel = getString(
                if (streamEnabled) R.string.companion_stream_stop else R.string.companion_stream_start
            ),
            streamStatusText = when {
                streamEnabled && streamAttached && lastClipText != null ->
                    getString(R.string.companion_stream_captured, lastClipText.orEmpty().take(40))
                streamEnabled && streamAttached -> getString(R.string.companion_stream_watching)
                else -> getString(R.string.companion_stream_idle)
            },
            streamTone = CompanionUiLogic.streamTone(streamEnabled, streamAttached),
        )
    }

    // ── Nearby devices ───────────────────────────────────────────────────

    private fun startFinding() {
        discoveryError = false
        discovering = true
        foundDevices = emptyList()
        renderDiscovery()
        CompanionNsd.startDiscovery(applicationContext, discoveryListener)
    }

    private fun stopFinding() {
        discovering = false
        CompanionNsd.stopDiscovery()
        renderDiscovery()
    }

    private fun renderDiscovery() {
        val label = getString(
            when {
                discovering -> R.string.companion_find_stop
                foundDevices.isNotEmpty() -> R.string.companion_find_again
                else -> R.string.companion_find_action
            }
        )
        val status = getString(
            when {
                discovering && foundDevices.isEmpty() -> R.string.companion_find_searching
                foundDevices.isNotEmpty() -> R.string.companion_find_found
                discoveryError -> R.string.companion_find_error
                else -> R.string.companion_find_none
            }
        )
        ui = ui.copy(
            findButtonLabel = label,
            showFindProgress = discovering,
            findStatusText = status,
            foundDevices = foundDevices,
        )
    }

    private fun openDevice(device: CompanionNsd.FoundDevice) {
        val opened = runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(device.url)))
        }.isSuccess
        if (!opened) {
            Toast.makeText(this, R.string.companion_find_open_error, Toast.LENGTH_LONG).show()
        }
    }

    private fun startServer() {
        if (starting) return
        starting = true
        startError = null
        render()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                CompanionHub.startServer(applicationContext)
            }
            starting = false
            result.onFailure { e ->
                startError = e.message ?: getString(R.string.companion_status_error)
                render()
            }.onSuccess {
                startError = null
                render()
            }
        }
    }

    private fun stopServer() {
        CompanionHub.stopServer()
        startError = null
        render()
    }

    private fun render() {
        val running = CompanionHub.isServerRunning()
        val urls = if (running) CompanionHub.serverUrls() else emptyList()
        val error = startError
        val statusText = when {
            starting -> getString(R.string.companion_status_starting)
            running -> getString(R.string.companion_status_running)
            !error.isNullOrBlank() -> error.orEmpty()
            else -> getString(R.string.companion_status_stopped)
        }
        val showAddresses = running
        val hasUrls = showAddresses && urls.isNotEmpty()
        val urlsText = when {
            !showAddresses -> ""
            urls.isEmpty() -> getString(R.string.companion_no_wifi)
            else -> urls.joinToString("\n")
        }
        ui = ui.copy(
            serverButtonLabel = getString(
                when {
                    starting -> R.string.companion_starting
                    running -> R.string.companion_stop
                    else -> R.string.companion_start
                }
            ),
            serverButtonEnabled = !starting,
            statusText = statusText,
            statusTone = CompanionUiLogic.serverTone(
                starting = starting,
                running = running,
                hasError = !error.isNullOrBlank(),
            ),
            showUrlNote = hasUrls,
            showUrls = showAddresses,
            urlsText = urlsText,
            showAddressActions = hasUrls,
        )
    }

    private fun copyAddress() {
        val urls = currentUrlsOrWarn() ?: return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copied = urls.joinToString("\n")
        lastClipText = copied
        lastIngestedClip = copied
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.settings_cell_companion), copied))
        Toast.makeText(this, R.string.companion_address_copied, Toast.LENGTH_SHORT).show()
    }

    private fun shareAddress() {
        val urls = currentUrlsOrWarn() ?: return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, urls.joinToString("\n"))
        }
        runCatching {
            startActivity(Intent.createChooser(send, getString(R.string.companion_share_address)))
        }
    }

    private fun currentUrlsOrWarn(): List<String>? {
        if (!CompanionHub.isServerRunning()) {
            render()
            return null
        }
        val urls = CompanionHub.serverUrls()
        if (urls.isEmpty()) {
            Toast.makeText(this, R.string.companion_no_wifi, Toast.LENGTH_LONG).show()
            return null
        }
        return urls
    }

    private companion object {
        const val PREFS_NAME = "huabi_prefs"
        const val KEY_SEND_ADDRESS = "companion_send_address"
        const val STATE_SEND_ADDRESS = "companion_send_address_text"
    }
}
