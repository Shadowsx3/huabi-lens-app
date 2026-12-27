package com.huabi.lens.companion

import android.content.Context
import android.util.Log
import com.huabi.lens.CaptureService
import com.huabi.lens.CaptureState
import com.huabi.lens.Prefs
import com.huabi.lens.ask.AskPreset
import com.huabi.lens.ask.AskPresets
import com.huabi.lens.ask.AskPrompts
import com.huabi.lens.ask.AskQuestion
import com.huabi.lens.ask.AskSentence
import com.huabi.lens.audio.AudioRequest
import com.huabi.lens.audio.PlayOutcome
import com.huabi.lens.audio.PronunciationPlayer
import com.huabi.lens.grammar.GrammarDatabase
import com.huabi.lens.language.ChineseScriptVariant
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageProfiles
import com.huabi.lens.translation.SentenceAnswer
import com.huabi.lens.translation.TranslationBackendRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * Local HTTP server for the second-screen companion page. Plain
 * [ServerSocket] so the app stays dependency-free; requests are small (JSON
 * state, one JPEG, the static page) and come from one phone or laptop on the
 * same Wi-Fi. Every route requires the per-start token in `?token=`.
 *
 * Read endpoints are GET/HEAD. State-changing endpoints (add-sentence,
 * stream, anki, mark-known) are POST-only, while tapping the screen remains
 * a GET action.
 */
internal class CompanionServer(
    private val appCtx: Context,
    private val expectedToken: String,
    val port: Int,
) {
    private var socket: ServerSocket? = null
    @Volatile private var running = false
    private var acceptThread: Thread? = null
    private val pool = Executors.newFixedThreadPool(8) { r ->
        Thread(r, "CompanionHttp").apply { isDaemon = true }
    }
    /** Dedicated single lane for Sluka pushes, so slow HTTP to the Sluka
     *  server can never tie up the companion request threads. */
    private val slukaPush = Executors.newSingleThreadExecutor { r ->
        Thread(r, "CompanionSluka").apply { isDaemon = true }
    }
    private val html: ByteArray by lazy {
        runCatching { appCtx.assets.open("companion_web.html").readBytes() }
            .getOrElse { "<!doctype html><meta charset=utf-8><p>Companion page missing.</p>".toByteArray() }
    }

    fun start(): Boolean {
        val ss = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", port))
            }
        } catch (e: Exception) {
            return false
        }
        socket = ss
        running = true
        acceptThread = Thread({ acceptLoop(ss) }, "CompanionAccept").apply {
            isDaemon = true
            start()
        }
        return true
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
        pool.shutdownNow()
        slukaPush.shutdownNow()
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running) {
            val client = try {
                ss.accept()
            } catch (e: Exception) {
                if (!running) break
                Log.w(TAG, "accept failed: ${e.message}")
                continue
            }
            try {
                pool.execute { handle(client) }
            } catch (e: Exception) {
                runCatching { client.close() }
            }
        }
    }

    private fun handle(client: Socket) {
        client.use { s ->
            try {
                s.soTimeout = 10000
                val input: InputStream = s.getInputStream()
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0]
                val target = parts[1]
                var contentLength = 0
                var contentType = ""
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                    } else if (line.startsWith("Content-Type:", ignoreCase = true)) {
                        contentType = line.substringAfter(':').trim().lowercase()
                    }
                }
                val q = target.indexOf('?')
                val path = (if (q >= 0) target.substring(0, q) else target).ifEmpty { "/" }
                val query = parseQuery(if (q >= 0) target.substring(q + 1) else "")
                val providedToken = query["token"].orEmpty()
                if (!java.security.MessageDigest.isEqual(
                        expectedToken.toByteArray(Charsets.UTF_8),
                        providedToken.toByteArray(Charsets.UTF_8),
                    )
                ) {
                    respond(
                        s, 403, "Forbidden", "text/plain; charset=utf-8",
                        "Open the companion address shown in Huabi Lens on the game device.".toByteArray(),
                    )
                    return
                }
                // POST endpoints other than frame accept a small UTF-8 body:
                // JSON ({"text": ...}) or application/x-www-form-urlencoded.
                var bodyJson: JSONObject? = null
                var bodyForm: Map<String, String> = emptyMap()
                var rawBodyText: String? = null
                if (method == "POST" && path != "/api/frame") {
                    if (contentLength > 65536) {
                        respond(s, 413, "Payload Too Large", "application/json; charset=utf-8",
                            "{\"ok\":false,\"error\":\"Text too long\"}".toByteArray())
                        return
                    }
                    val raw = if (contentLength > 0) {
                        val buf = ByteArray(contentLength)
                        var off = 0
                        while (off < contentLength) {
                            val n = input.read(buf, off, contentLength - off)
                            if (n <= 0) break
                            off += n
                        }
                        String(buf, 0, off, Charsets.UTF_8)
                    } else ""
                    val trimmed = raw.trim()
                    if (trimmed.startsWith("{")) {
                        bodyJson = runCatching { JSONObject(trimmed) }.getOrNull()
                    } else if (trimmed.isNotEmpty() && contentType.contains("application/x-www-form-urlencoded") && trimmed.contains('=')) {
                        bodyForm = parseQuery(trimmed)
                    } else if (trimmed.isNotEmpty()) {
                        // Raw text/plain body, used by /api/stream for simple
                        // text-hooker POSTs.
                        rawBodyText = trimmed
                    }
                }
                fun param(name: String): String {
                    val j = bodyJson?.opt(name)
                    if (j != null && j !== JSONObject.NULL) {
                        val str = j.toString()
                        if (str.isNotEmpty()) return str
                    }
                    bodyForm[name]?.takeIf { it.isNotEmpty() }?.let { return it }
                    return query[name].orEmpty()
                }
                if (method == "POST" && path == "/api/frame") {
                    // A tablet/phone running the remote sender posts its
                    // screen frames here; this device then serves them on its
                    // companion page and runs OCR/lookups on tap.
                    if (contentLength <= 0 || contentLength > 4 * 1024 * 1024) {
                        respond(s, 413, "Payload Too Large", "application/json; charset=utf-8",
                            "{\"ok\":false,\"error\":\"Bad frame size\"}".toByteArray())
                    } else {
                        val body = ByteArray(contentLength)
                        var off = 0
                        while (off < contentLength) {
                            val n = input.read(body, off, contentLength - off)
                            if (n <= 0) break
                            off += n
                        }
                        if (off == contentLength && CompanionLive.isAcceptableJpeg(body)) {
                            CompanionLive.setRemoteFrame(body)
                            // The receiver's page shows this frame even while
                            // Auto mode is off: the sender is explicitly
                            // streaming, and taps resolve against this exact
                            // frame.
                            val frameAt = CompanionHub.recordFrame(appCtx, body, "remote")
                            respond(s, 200, "OK", "application/json; charset=utf-8",
                                "{\"ok\":true}".toByteArray(),
                                extraHeaders = mapOf("X-Frame-At" to frameAt.toString()))
                        } else {
                            respond(s, 400, "Bad Request", "application/json; charset=utf-8",
                                "{\"ok\":false,\"error\":\"Not a JPEG frame\"}".toByteArray())
                        }
                    }
                    return
                }
                val mutating = path == "/api/add-sentence" || path == "/api/stream" ||
                    path == "/api/anki" || path == "/api/mark-known" || path == "/api/grade" ||
                    path == "/api/scan" || path == "/api/live" || path == "/api/speak" ||
                    path == "/api/speak-stop" || path == "/api/ask"
                if (mutating) {
                    if (method != "POST") {
                        respond(s, 405, "Method Not Allowed", "application/json; charset=utf-8",
                            "{\"ok\":false,\"error\":\"Use POST for this action\"}".toByteArray())
                        return
                    }
                } else if (method != "GET" && method != "HEAD") {
                    respond(s, 405, "Method Not Allowed", "text/plain; charset=utf-8", "GET or HEAD expected".toByteArray())
                    return
                }
                val headOnly = method == "HEAD"
                when (path) {
                    "/", "/index.html" -> respond(s, 200, "OK", "text/html; charset=utf-8", html, headOnly)
                    "/api/state" -> {
                        val body = CompanionHub.snapshotJson(appCtx).toString().toByteArray(Charsets.UTF_8)
                        respond(s, 200, "OK", "application/json; charset=utf-8", body, headOnly)
                    }
                    "/api/sentences" -> {
                        val state = JSONObject(CompanionHub.snapshotJson(appCtx).toString())
                        val body = state.optJSONArray("sentences")?.toString().orEmpty().toByteArray(Charsets.UTF_8)
                        respond(s, 200, "OK", "application/json; charset=utf-8", body, headOnly)
                    }
                    "/api/words" -> {
                        val state = JSONObject(CompanionHub.snapshotJson(appCtx).toString())
                        val body = state.optJSONArray("words")?.toString().orEmpty().toByteArray(Charsets.UTF_8)
                        respond(s, 200, "OK", "application/json; charset=utf-8", body, headOnly)
                    }
                    "/screen.jpg" -> {
                        val bytes = CompanionHub.screenBytes()
                        if (bytes == null) {
                            respond(s, 404, "Not Found", "text/plain; charset=utf-8", "No screen captured yet.".toByteArray())
                        } else {
                            respond(
                                s, 200, "OK", "image/jpeg", bytes, headOnly,
                                extraHeaders = mapOf("X-Frame-At" to CompanionHub.screenCapturedAt().toString()),
                            )
                        }
                    }
                    "/api/live.jpg" -> {
                        // Auto frames are captured ONLY while the page has
                        // explicitly turned Auto mode on. A plain page load or
                        // a stale tab cannot make the phone scan.
                        if (!CompanionHub.isAutoActive()) {
                            respond(
                                s, 409, "Conflict", "application/json; charset=utf-8",
                                "{\"ok\":false,\"error\":\"Auto mode is off\"}".toByteArray(),
                                headOnly,
                            )
                        } else {
                            val bytes = try { CompanionLive.liveJpeg(appCtx) } catch (e: Exception) { null }
                            if (bytes == null) {
                                respond(
                                    s, 503, "Service Unavailable", "text/plain; charset=utf-8",
                                    "Live capture is not available right now. Grant capture permission in Huabi Lens or keep the floating controls on.".toByteArray(),
                                    headOnly,
                                )
                            } else {
                                val frameAt = CompanionHub.recordFrame(appCtx, bytes, "auto")
                                CompanionHub.noteAutoActivity()
                                respond(
                                    s, 200, "OK", "image/jpeg", bytes, headOnly,
                                    extraHeaders = mapOf("X-Frame-At" to frameAt.toString()),
                                )
                            }
                        }
                    }
                    "/api/scan" -> {
                        val auto = param("auto") == "1"
                        if (auto) CompanionHub.noteAutoActivity()
                        val result = scanNow(appCtx)
                        respond(
                            s, 200, "OK", "application/json; charset=utf-8",
                            result.toString().toByteArray(Charsets.UTF_8), headOnly,
                        )
                    }
                    "/api/live" -> {
                        val on = when (param("on").lowercase()) {
                            "1", "true", "on", "yes" -> true
                            else -> false
                        }
                        CompanionHub.setAutoMode(on)
                        val body = JSONObject().put("ok", true).put("on", on)
                            .put("active", CompanionHub.isAutoActive())
                        respond(
                            s, 200, "OK", "application/json; charset=utf-8",
                            body.toString().toByteArray(Charsets.UTF_8), headOnly,
                        )
                    }
                    "/api/speak" -> {
                        val body = speakOnPhone(appCtx) { name -> param(name) }
                        respond(
                            s, 200, "OK", "application/json; charset=utf-8",
                            body.toString().toByteArray(Charsets.UTF_8), headOnly,
                        )
                    }
                    "/api/speak-stop" -> {
                        try {
                            PronunciationPlayer.stop()
                        } catch (e: Exception) {
                            Log.w(TAG, "speak stop failed: ${e.message}")
                        }
                        respond(
                            s, 200, "OK", "application/json; charset=utf-8",
                            "{\"ok\":true}".toByteArray(Charsets.UTF_8), headOnly,
                        )
                    }
                    "/api/ask" -> {
                        val body = askOnPhone(appCtx) { name -> param(name) }
                        respond(
                            s, 200, "OK", "application/json; charset=utf-8",
                            body.toString().toByteArray(Charsets.UTF_8), headOnly,
                        )
                    }
                    "/api/add-sentence", "/api/stream" -> {
                        val text = param("text").trim().ifEmpty { rawBodyText?.trim().orEmpty() }
                        if (text.isEmpty()) {
                            respond(s, 400, "Bad Request", "application/json; charset=utf-8",
                                "{\"ok\":false,\"error\":\"No text\"}".toByteArray())
                        } else {
                            var translation = param("translation").trim()
                            val prefs = com.huabi.lens.Prefs(appCtx)
                            val src = prefs.sourceLangId
                            if (translation.isEmpty() &&
                                com.huabi.lens.language.SourceLanguageProfiles[src].translationCode != prefs.targetLang
                            ) {
                                translation = try {
                                    kotlinx.coroutines.runBlocking {
                                        kotlinx.coroutines.withTimeoutOrNull(5000) {
                                            com.huabi.lens.translation.MlKitBackend().translate(
                                                text,
                                                com.huabi.lens.language.SourceLanguageProfiles[src].translationCode,
                                                prefs.targetLang,
                                            )
                                        }
                                    }.orEmpty()
                                } catch (e: Exception) {
                                    ""
                                }
                            }
                            CompanionHub.addSentence(appCtx, text, translation)
                            respond(
                                s, 200, "OK", "application/json; charset=utf-8",
                                JSONObject().put("ok", true).put("translation", translation).toString().toByteArray(Charsets.UTF_8),
                                headOnly,
                            )
                        }
                    }
                    "/api/tokens" -> {
                        val text = query["text"].orEmpty()
                        val body = if (text.isBlank()) {
                            "{\"ok\":false,\"error\":\"No text\"}"
                        } else {
                            CompanionTap.tokensJson(appCtx, text).toString()
                        }
                        respond(s, 200, "OK", "application/json; charset=utf-8", body.toByteArray(Charsets.UTF_8), headOnly)
                    }
                    "/api/lookup" -> {
                        val text = query["text"].orEmpty()
                        val surface = query["surface"].orEmpty()
                        val form = query["lookupForm"].orEmpty().ifEmpty { query["form"].orEmpty() }
                        val reading = query["reading"].orEmpty()
                        val start = query["start"]?.toIntOrNull() ?: 0
                        val record = query["record"]?.let { it != "0" && !it.equals("false", ignoreCase = true) } ?: true
                        val result = if (text.isBlank() || surface.isBlank()) {
                            JSONObject().put("ok", false).put("error", "Missing word")
                        } else {
                            CompanionTap.lookupWordJson(appCtx, text, start, surface, form, reading, record)
                        }
                        respond(
                            s, 200, "OK", "application/json; charset=utf-8",
                            result.toString().toByteArray(Charsets.UTF_8), headOnly,
                        )
                    }
                    "/api/mark-known", "/api/grade" -> {
                        val word = param("word").trim()
                        val form = param("form").trim().ifEmpty { word }
                        val status = if (path == "/api/mark-known") {
                            com.huabi.lens.sluka.SlukaStore.STATUS_KNOWN
                        } else {
                            param("status").toIntOrNull()
                                ?: com.huabi.lens.sluka.SlukaStore.STATUS_KNOWN
                        }
                        val valid = status in com.huabi.lens.sluka.SlukaStore.STATUS_L1..
                            com.huabi.lens.sluka.SlukaStore.STATUS_IGNORED
                        val langParam = param("lang").trim().ifEmpty {
                            com.huabi.lens.sluka.SlukaStore.langFor(com.huabi.lens.Prefs(appCtx).sourceLangId)
                        }
                        val slukaLang = com.huabi.lens.sluka.SlukaStore.langFor(langParam)
                        if (word.isEmpty()) {
                            respond(s, 400, "Bad Request", "application/json; charset=utf-8",
                                "{\"ok\":false,\"error\":\"Missing word\"}".toByteArray())
                        } else if (!valid) {
                            respond(s, 400, "Bad Request", "application/json; charset=utf-8",
                                "{\"ok\":false,\"error\":\"Bad status\"}".toByteArray())
                        } else {
                            val marked = try {
                                val future = slukaPush.submit<Result<Unit>> {
                                    kotlinx.coroutines.runBlocking {
                                        com.huabi.lens.sluka.SlukaStore.markStatus(
                                            appCtx, slukaLang, form.ifEmpty { word }, status,
                                        )
                                    }
                                }
                                try {
                                    future.get(8, java.util.concurrent.TimeUnit.SECONDS)
                                } catch (e: java.util.concurrent.TimeoutException) {
                                    Result.failure(Exception("Still syncing with the Sluka server. Saved locally."))
                                }
                            } catch (e: Exception) {
                                Result.failure(e)
                            }
                            CompanionHub.markWordStatus(appCtx, slukaLang, word, form, status)
                            val err = marked.exceptionOrNull()?.message.orEmpty()
                            val synced = marked.isSuccess
                            val body = JSONObject()
                                .put("ok", true)
                                .put("word", word)
                                .put("status", status)
                                .put("synced", synced)
                            if (!synced) {
                                body.put("notice", if (err.contains("Connect to a Sluka", ignoreCase = true))
                                    "Saved on this device" else "Saved locally; Sluka sync is pending")
                            }
                            respond(s, 200, "OK", "application/json; charset=utf-8",
                                body.toString().toByteArray(Charsets.UTF_8), headOnly)
                        }
                    }
                    "/api/anki" -> {
                        val word = param("word").trim()
                        val reading = param("reading")
                        val sentence = param("sentence")
                        val translation = param("translation").ifEmpty { param("sentenceTranslation") }
                        val meanings = ArrayList<String>()
                        val arr = bodyJson?.optJSONArray("meanings")
                        if (arr != null) {
                            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { meanings.add(it) }
                        } else {
                            param("meanings").split('\n', '|').map { it.trim() }.filter { it.isNotEmpty() }.forEach { meanings.add(it) }
                        }
                        val result = if (word.isEmpty()) {
                            JSONObject().put("ok", false).put("error", "Missing word")
                        } else {
                            CompanionAnki.addWord(appCtx, word, reading, meanings, sentence, translation)
                        }
                        respond(s, 200, "OK", "application/json; charset=utf-8",
                            result.toString().toByteArray(Charsets.UTF_8), headOnly)
                    }
                    "/api/tap" -> {
                        val x = query["x"]?.toFloatOrNull()
                        val y = query["y"]?.toFloatOrNull()
                        if (x == null || y == null || x < 0f || x > 1f || y < 0f || y > 1f) {
                            respond(s, 400, "Bad Request", "application/json; charset=utf-8",
                                "{\"ok\":false,\"error\":\"Bad tap coordinates\"}".toByteArray())
                        } else {
                            val live = query["live"] == "1"
                            val frameAt = query["frame"]?.toLongOrNull() ?: 0L
                            // Resolve the tap against the exact frame the page
                            // showed (frame timestamp), so coordinates never
                            // land on a newer picture in Auto or remote mode.
                            val bytes = when {
                                frameAt > 0L -> CompanionHub.frameBytes(frameAt)
                                    ?: CompanionLive.lastJpeg() ?: CompanionHub.screenBytes()
                                live -> CompanionHub.screenBytes() ?: CompanionLive.lastJpeg() ?: CompanionHub.frameBytes(0L)
                                else -> CompanionHub.screenBytes() ?: CompanionLive.lastJpeg()
                            }
                            if (bytes == null) {
                                respond(s, 404, "Not Found", "application/json; charset=utf-8",
                                    (if (live) "{\"ok\":false,\"error\":\"Live screen is not available right now\"}"
                                    else "{\"ok\":false,\"error\":\"No screen to tap yet\"}").toByteArray(), headOnly)
                            } else {
                                val result = CompanionTap.resolveTap(appCtx, bytes, x, y)
                                respond(s, 200, "OK", "application/json; charset=utf-8",
                                    result.toString().toByteArray(Charsets.UTF_8), headOnly)
                            }
                        }
                    }
                    "/favicon.ico" -> respond(s, 204, "No Content", "image/x-icon", ByteArray(0), headOnly)
                    else -> respond(s, 404, "Not Found", "text/plain; charset=utf-8", "Not found.".toByteArray(), headOnly)
                }
            } catch (e: Exception) {
                Log.w(TAG, "request failed: ${e.message}")
            }
        }
    }

    /**
     * Explicit Scan now: run the app's normal one-shot capture so OCR,
     * translation and the compact overlay behave exactly like a floating-icon
     * scan, and [CompanionHub.onCapture] updates the page. Falls back to a
     * clean preview screenshot when the OCR pipeline is not configured.
     */
    private fun scanNow(appCtx: Context): JSONObject {
        val svc = CaptureService.instance
        if (svc != null && svc.isConfigured) {
            try {
                val session = svc.captureOnce()
                val terminal = runBlocking {
                    withTimeoutOrNull(9000L) { session.state.first { it.isTerminal } }
                }
                when (terminal) {
                    is CaptureState.Done -> {
                        CompanionHub.onCaptureNow(appCtx, terminal.result)
                        return JSONObject()
                            .put("ok", true)
                            .put("mode", "scan")
                            .put("hasText", terminal.result.originalText.isNotBlank())
                            .put("capturedAt", CompanionHub.screenCapturedAt())
                            .put("current", CompanionHub.currentJson())
                    }
                    is CaptureState.NoText -> {
                        CompanionHub.onNoText(appCtx, terminal.screenshotPath)
                        return JSONObject()
                            .put("ok", true)
                            .put("mode", "scan")
                            .put("hasText", false)
                            .put("message", "No text found on this screen.")
                            .put("capturedAt", CompanionHub.screenCapturedAt())
                            .put("current", CompanionHub.currentJson())
                    }
                    is CaptureState.Failed -> {
                        val preview = previewFallback(appCtx)
                        if (preview != null) {
                            preview.put("warning", terminal.message)
                            preview.put("message", "Text scan failed. Showing a fresh screen preview.")
                            return preview
                        }
                        return JSONObject().put("ok", false)
                            .put("error", terminal.message.ifBlank { "Scan failed." })
                    }
                    CaptureState.Cancelled -> return JSONObject().put("ok", false)
                        .put("error", "Scan cancelled by another capture.")
                    else -> return JSONObject().put("ok", true).put("mode", "scan").put("pending", true)
                        .put("capturedAt", CompanionHub.screenCapturedAt())
                }
            } catch (e: Exception) {
                Log.w(TAG, "scan failed: ${e.message}")
            }
        }
        val preview = previewFallback(appCtx)
        if (preview != null) return preview
        return JSONObject().put("ok", false)
            .put("error", "Capture is not available right now. Turn on capture permission or the floating controls on the game device, then try again.")
    }

    private fun previewFallback(appCtx: Context): JSONObject? {
        val bytes = try { CompanionLive.localJpeg(appCtx) } catch (e: Exception) { null } ?: return null
        val at = CompanionHub.recordFrame(appCtx, bytes, "scan")
        CompanionHub.onPreviewOnly(appCtx, at)
        return JSONObject()
            .put("ok", true)
            .put("mode", "preview")
            .put("hasText", false)
            .put("message", "Screen preview updated. Text scan is not available right now.")
            .put("capturedAt", at)
            .put("current", CompanionHub.currentJson())
    }

    /**
     * Speak text on the game device (the phone that owns the TTS engine and
     * speaker), never in the browser. Routed through PronunciationPlayer so it
     * shares the app's voice choice, recordings and volume/stop authority.
     */
    private fun speakOnPhone(appCtx: Context, param: (String) -> String): JSONObject {
        val stop = param("stop")
        if (stop == "1" || stop.equals("true", ignoreCase = true)) {
            runCatching { PronunciationPlayer.stop() }
            return JSONObject().put("ok", true).put("stopped", true)
        }
        val text = param("text").trim().take(2000)
        if (text.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "Nothing to speak")
        }
        val prefs = Prefs(appCtx)
        val lang = SourceLangId.fromCode(param("lang").ifBlank { prefs.sourceLangId.code }) ?: prefs.sourceLangId
        val reading = param("reading").trim().take(200)
        val request = if (param("kind").trim().lowercase() == "word") {
            AudioRequest.word(text, reading.ifBlank { null }, lang)
        } else {
            AudioRequest.sentence(text, lang)
        }
        val outcome = try {
            runBlocking {
                withTimeoutOrNull(6000L) {
                    PronunciationPlayer.play(appCtx, request, awaitCompletion = false)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "speak failed: ${e.message}")
            null
        }
        return when (outcome) {
            PlayOutcome.Played -> JSONObject().put("ok", true).put("played", true)
            // Timed out waiting for the start callback; the utterance may
            // still be starting on the phone, so do not report a failure.
            null -> JSONObject().put("ok", true).put("started", true)
            PlayOutcome.NoResult -> JSONObject().put("ok", false).put("code", "no_voice")
                .put("error", "No voice is available on the game device for this text.")
            PlayOutcome.TtsNoEngine -> JSONObject().put("ok", false).put("code", "no_engine")
                .put("error", "No text-to-speech engine is installed on the game device.")
            is PlayOutcome.TtsLanguageUnsupported -> JSONObject().put("ok", false).put("code", "unsupported_language")
                .put("error", "The game device has no voice for this language.")
            is PlayOutcome.Failed -> JSONObject().put("ok", false).put("code", "failed")
                .put("error", "Could not play audio on the game device.")
        }
    }

    /**
     * Grammar breakdown / Ask on the phone. Uses the app's own Ask pipeline
     * ([AskPrompts] + [TranslationBackendRegistry.complete]): the same
     * configured services and order as the app's Ask section, so an on-device
     * model answers when one is switched on and nothing remote is called
     * unless the user configured a remote service. When no model answers, a
     * deterministic grammar-database match is returned with guidance on how
     * to turn on an on-device model.
     */
    private fun askOnPhone(appCtx: Context, param: (String) -> String): JSONObject {
        val text = param("text").trim().take(2000)
        if (text.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "Nothing to explain. Scan the screen or select a sentence first.")
        }
        val custom = param("question").trim().take(1000)
        val prefs = Prefs(appCtx)
        val srcId = SourceLangId.fromCode(param("lang").ifBlank { prefs.sourceLangId.code }) ?: prefs.sourceLangId
        val langCtx = prefs.langContext(srcId)
        val askSentence = AskSentence(
            text = text,
            sourceLang = SourceLanguageProfiles[srcId].translationCode,
            targetLang = if (ChineseScriptVariant.isChineseTarget(langCtx.targetLang)) {
                langCtx.chineseVariant.code
            } else {
                langCtx.targetLang
            },
        )
        val question: AskQuestion = if (custom.isNotEmpty()) {
            AskQuestion.Custom(custom)
        } else {
            val preset = AskPresets.find(appCtx, prefs, AskPresets.GRAMMAR_BREAKDOWN) ?: AskPreset(
                id = AskPresets.GRAMMAR_BREAKDOWN,
                title = "Grammar breakdown",
                question = AskPrompts.GRAMMAR_BREAKDOWN,
            )
            runCatching { AskPresets.markAsked(prefs, preset) }
            AskQuestion.Preset(preset)
        }
        val completion = try {
            val prompt = AskPrompts.build(question, askSentence)
            runBlocking {
                withTimeoutOrNull(ASK_TIMEOUT_MS) {
                    TranslationBackendRegistry.complete(prompt, pastCooldowns = false) {}
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "ask failed: ${e.message}")
            null
        }
        if (completion != null) {
            when (val answer = completion.answer) {
                is SentenceAnswer.Text -> {
                    val answerText = answer.text.trim()
                    if (answerText.isNotEmpty()) {
                        return JSONObject()
                            .put("ok", true)
                            .put("answer", answerText)
                            .put("answeredBy", completion.backend.displayName)
                            .put("cut", answer.cut)
                            .put("fallback", false)
                    }
                }
                SentenceAnswer.OutOfScope -> return JSONObject()
                    .put("ok", false)
                    .put("code", "out_of_scope")
                    .put("error", "The AI model said this question is not about the sentence. Ask about the sentence's grammar instead.")
            }
        }
        val guidance = "No AI model answered on the game device. To use AI Grammar breakdown, open Huabi Lens there, go to Translation services, and switch on an on-device model."
        val fallback = deterministicBreakdown(appCtx, text)
        if (fallback != null) {
            return JSONObject()
                .put("ok", true)
                .put("answer", fallback)
                .put("answeredBy", "Built-in grammar database")
                .put("cut", false)
                .put("fallback", true)
                .put("notice", "$guidance Showing built-in grammar matches instead.")
        }
        return JSONObject()
            .put("ok", false)
            .put("code", "no_model")
            .put("error", "$guidance No built-in grammar matches were found for this sentence.")
    }

    /** Deterministic fallback: grammar points the app's bundled grammar
     *  database matches in the selected text. No AI involved. */
    private fun deterministicBreakdown(appCtx: Context, text: String): String? {
        val points = runCatching { GrammarDatabase.matchSentence(appCtx, text, 8) }.getOrNull().orEmpty()
        if (points.isEmpty()) return null
        val sb = StringBuilder("Built-in grammar matches\n")
        points.forEach { p ->
            sb.append("\n• ").append(p.pattern)
            if (p.level.isNotBlank()) sb.append(" [").append(p.level).append(']')
            if (p.reading.isNotBlank() && p.reading != p.pattern) sb.append(" (").append(p.reading).append(')')
            if (p.meaning.isNotBlank()) sb.append("\n  ").append(p.meaning)
            val note = p.notes.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            if (!note.isNullOrEmpty()) sb.append("\n  ").append(note.take(200))
        }
        return sb.toString().trim()
    }

    private fun readLine(input: InputStream): String? {
        val buf = java.io.ByteArrayOutputStream()
        var readAny = false
        while (true) {
            val b = input.read()
            if (b < 0) return if (readAny) buf.toString("UTF-8") else null
            readAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                if (buf.size() > 8192) return null
                buf.write(b)
            }
        }
        return buf.toString("UTF-8")
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val out = HashMap<String, String>()
        for (pair in raw.split('&')) {
            if (pair.isEmpty()) continue
            val k = pair.substringBefore('=')
            val v = pair.substringAfter('=', "")
            val dk = runCatching { URLDecoder.decode(k, "UTF-8") }.getOrDefault(k)
            val dv = runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
            out[dk] = dv
        }
        return out
    }

    private fun respond(
        socket: Socket,
        code: Int,
        reason: String,
        type: String,
        body: ByteArray,
        headOnly: Boolean = false,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val out: OutputStream = socket.getOutputStream()
        val extra = if (extraHeaders.isEmpty()) "" else extraHeaders.entries.joinToString("") { "${it.key}: ${it.value}\r\n" }
        val headers = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: $type\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            extra +
            "Connection: close\r\n\r\n"
        out.write(headers.toByteArray(Charsets.US_ASCII))
        if (!headOnly && body.isNotEmpty()) out.write(body)
        out.flush()
    }

    private companion object {
        const val TAG = "CompanionServer"
        const val ASK_TIMEOUT_MS = 90_000L
    }
}
