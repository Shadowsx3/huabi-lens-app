package com.huabi.lens.companion

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.huabi.lens.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Streams this device's screen to the Companion web server running on another
 * device in the same Wi-Fi. Every ~650 ms it takes a fresh live JPEG from
 * [CompanionLive] and POSTs the raw bytes to `/api/frame?token=...` on the
 * receiver, which serves that picture on its companion page and runs OCR on
 * taps. Sends are sequential, so frames never overlap; the loop keeps retrying
 * and reports status changes on the main thread until [stop] or cancellation.
 */
object RemoteFrameSender {

    /** Delay between the end of one send/capture cycle and the next start. */
    const val FRAME_INTERVAL_MS = 650L

    private const val CONNECT_TIMEOUT_MS = 2_500
    private const val READ_TIMEOUT_MS = 4_000
    private const val FAILURES_BEFORE_WARNING = 2

    enum class UrlProblem {
        EMPTY,
        SCHEME,
        HOST,
        PORT,
        TOKEN_MISSING,
        TOKEN_INVALID,
        MALFORMED,
    }

    /** Thrown by [parseTarget] so callers can show a localized message for [problem]. */
    class InvalidUrlException(
        val problem: UrlProblem,
        message: String,
    ) : IllegalArgumentException(message)

    /** A parsed companion address, e.g. `http://192.168.1.25:8765/?token=abc123`. */
    data class Target(
        val scheme: String,
        val host: String,
        val port: Int,
        val token: String,
    ) {
        val authority: String
            get() = if ((scheme == "http" && port == 80) || (scheme == "https" && port == 443)) {
                host
            } else {
                "$host:$port"
            }

        /** URL of the receiver's frame endpoint, with the token safely encoded. */
        val frameUrl: String
            get() = "$scheme://$authority/api/frame?token=" + URLEncoder.encode(token, "UTF-8")
    }

    private enum class PostResult { OK, REJECTED, UNREACHABLE }

    private class Run(
        val target: Target,
        val appContext: Context,
        val onStatus: (String) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var job: Job? = null
        var lastStatus: String? = null
    }

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sendInFlight = AtomicBoolean(false)

    @Volatile
    private var currentRun: Run? = null

    /**
     * Parse a companion page address copied from the other device. Accepts
     * http/https, an optional port (default 80/443), and requires a non-blank
     * `token` query parameter.
     */
    fun parseTarget(companionUrl: String): Result<Target> {
        val raw = companionUrl.trim()
        if (raw.isEmpty()) {
            return Result.failure(
                InvalidUrlException(
                    UrlProblem.EMPTY,
                    "Enter the other device's Companion web address, for example http://192.168.1.25:8765/?token=abc123.",
                ),
            )
        }
        if (!raw.contains("://")) {
            return Result.failure(
                InvalidUrlException(
                    UrlProblem.SCHEME,
                    "The address must start with http:// or https://.",
                ),
            )
        }
        val uri = try {
            URI(raw)
        } catch (e: Exception) {
            return Result.failure(
                InvalidUrlException(
                    UrlProblem.MALFORMED,
                    "That does not look like a Companion web address. Copy the full address shown on the other device.",
                ),
            )
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") {
            return Result.failure(
                InvalidUrlException(
                    UrlProblem.SCHEME,
                    "The address must start with http:// or https://.",
                ),
            )
        }
        var host = uri.host
        if (host.isNullOrBlank()) {
            return Result.failure(
                InvalidUrlException(
                    UrlProblem.HOST,
                    "The address is missing the other device's IP address or host name.",
                ),
            )
        }
        if (host.contains(':') && !host.startsWith("[")) {
            // IPv6 literal: keep it bracketed when rebuilding the authority.
            host = "[$host]"
        }
        val explicitPort = uri.port
        val port = if (explicitPort == -1) {
            if (scheme == "https") 443 else 80
        } else {
            explicitPort
        }
        if (explicitPort == 0 || port !in 1..65535) {
            return Result.failure(
                InvalidUrlException(
                    UrlProblem.PORT,
                    "The port in the address is not valid.",
                ),
            )
        }
        val query = uri.rawQuery
        if (query.isNullOrEmpty()) {
            return Result.failure(
                InvalidUrlException(
                    UrlProblem.TOKEN_MISSING,
                    "The address is missing its token. Copy the full address shown on the other device, including ?token=.",
                ),
            )
        }
        var token: String? = null
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val eq = part.indexOf('=')
            val rawKey = if (eq >= 0) part.substring(0, eq) else part
            val rawValue = if (eq >= 0) part.substring(eq + 1) else ""
            val key = try {
                URLDecoder.decode(rawKey, "UTF-8")
            } catch (e: Exception) {
                return Result.failure(
                    InvalidUrlException(
                        UrlProblem.MALFORMED,
                        "That does not look like a Companion web address. Copy the full address shown on the other device.",
                    ),
                )
            }
            if (key == "token") {
                token = try {
                    URLDecoder.decode(rawValue, "UTF-8")
                } catch (e: Exception) {
                    return Result.failure(
                        InvalidUrlException(
                            UrlProblem.TOKEN_INVALID,
                            "The token in the address is empty or not valid. Copy the full address shown on the other device again.",
                        ),
                    )
                }
            }
        }
        if (token == null) {
            return Result.failure(
                InvalidUrlException(
                    UrlProblem.TOKEN_MISSING,
                    "The address is missing its token. Copy the full address shown on the other device, including ?token=.",
                ),
            )
        }
        if (token.isBlank() || token.any { it.isWhitespace() || Character.isISOControl(it) }) {
            return Result.failure(
                InvalidUrlException(
                    UrlProblem.TOKEN_INVALID,
                    "The token in the address is empty or not valid. Copy the full address shown on the other device again.",
                ),
            )
        }
        return Result.success(Target(scheme, host, port, token))
    }

    /**
     * Start streaming to [companionUrl]. Status messages are delivered on the
     * main thread. Fails without starting when the address is invalid; an
     * already-running stream is stopped first.
     */
    fun start(context: Context, companionUrl: String, onStatus: (String) -> Unit): Result<Unit> {
        val target = parseTarget(companionUrl).getOrElse { return Result.failure(it) }
        val appContext = context.applicationContext
        val run = Run(target, appContext, onStatus)
        synchronized(lock) {
            currentRun?.let { previous ->
                previous.job?.cancel()
                previous.scope.cancel()
            }
            currentRun = run
            run.job = run.scope.launch { sendLoop(run) }
        }
        return Result.success(Unit)
    }

    /** Stop the stream. Any in-flight send finishes or times out, and its result is ignored. */
    fun stop() {
        val run = synchronized(lock) {
            currentRun?.also { currentRun = null }
        } ?: return
        run.job?.cancel()
        run.scope.cancel()
    }

    fun isRunning(): Boolean = currentRun != null

    /** Host and port currently being sent to, or null while stopped. */
    fun currentTarget(): String? = currentRun?.target?.authority

    private suspend fun sendLoop(run: Run) {
        val scope = run.scope
        val context = run.appContext
        val target = run.target
        val host = target.authority
        postStatus(run, context.getString(R.string.companion_send_status_sending, host))
        var consecutiveFailures = 0
        while (scope.isActive) {
            val cycleStart = SystemClock.elapsedRealtime()
            if (!sendInFlight.compareAndSet(false, true)) {
                // A previous send is still finishing (for example after a
                // restart): wait briefly instead of overlapping frames.
                delay(100L)
                continue
            }
            try {
                if (!scope.isActive) break
                val jpeg = try {
                    CompanionLive.localJpeg(context)
                } catch (e: Exception) {
                    null
                }
                if (!scope.isActive) break
                if (jpeg == null || jpeg.isEmpty()) {
                    consecutiveFailures = 0
                    postStatus(run, context.getString(R.string.companion_send_status_permission))
                } else {
                    val result = postFrame(target, jpeg)
                    if (!scope.isActive) break
                    when (result) {
                        PostResult.OK -> {
                            consecutiveFailures = 0
                            postStatus(run, context.getString(R.string.companion_send_status_sending, host))
                        }
                        PostResult.REJECTED -> {
                            consecutiveFailures++
                            postStatus(run, context.getString(R.string.companion_send_status_rejected))
                        }
                        PostResult.UNREACHABLE -> {
                            consecutiveFailures++
                            if (consecutiveFailures >= FAILURES_BEFORE_WARNING) {
                                postStatus(
                                    run,
                                    context.getString(R.string.companion_send_status_unreachable, host),
                                )
                            }
                        }
                    }
                }
            } finally {
                sendInFlight.set(false)
            }
            val elapsed = SystemClock.elapsedRealtime() - cycleStart
            val wait = FRAME_INTERVAL_MS - elapsed
            if (wait > 0) delay(wait)
        }
    }

    private fun postStatus(run: Run, message: String) {
        mainHandler.post {
            if (currentRun !== run) return@post
            if (run.lastStatus == message) return@post
            run.lastStatus = message
            run.onStatus(message)
        }
    }

    private fun postFrame(target: Target, jpeg: ByteArray): PostResult {
        val conn = try {
            URL(target.frameUrl).openConnection() as? HttpURLConnection
        } catch (e: Exception) {
            null
        } ?: return PostResult.UNREACHABLE
        return try {
            conn.requestMethod = "POST"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.doOutput = true
            conn.useCaches = false
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Content-Type", "image/jpeg")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Connection", "close")
            conn.setFixedLengthStreamingMode(jpeg.size)
            conn.outputStream.use { it.write(jpeg) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            try {
                stream?.use { input ->
                    val buf = ByteArray(512)
                    while (input.read(buf) != -1) {
                        // Drain the small JSON reply so the socket closes cleanly.
                    }
                }
            } catch (e: Exception) {
                // The status code already tells us what happened.
            }
            when {
                code == HttpURLConnection.HTTP_OK -> PostResult.OK
                code == HttpURLConnection.HTTP_FORBIDDEN ||
                    code == HttpURLConnection.HTTP_UNAUTHORIZED -> PostResult.REJECTED
                else -> PostResult.UNREACHABLE
            }
        } catch (e: Exception) {
            PostResult.UNREACHABLE
        } finally {
            conn.disconnect()
        }
    }
}
