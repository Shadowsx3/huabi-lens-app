package com.huabi.lens.sluka

import android.content.Context
import android.util.Log
import com.huabi.lens.R
import com.huabi.lens.language.SourceLangId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.Reader
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLException

/**
 * Client and local cache for the official Sluka server (`sluka-server.mjs` and
 * `src/http.mjs` in the Sluka server repository). The server source is the
 * spec for everything in this file; docs/SLUKA_SERVER_AUDIT.md maps each
 * endpoint to what is implemented here.
 *
 * Protocol summary (server version 0.1.x, `PROTOCOL = 1`):
 *  - Every route except `/health`, `/api/ping` and `GET /api/pair/<code>` needs
 *    `Authorization: Bearer <token>`.
 *  - `POST /api/login` takes `{user, password, device, name}` or, for a pairing
 *    code, exactly `{code, device, name}` (the server only treats a body as a
 *    code sign-in when `user` and `password` are absent, not null).
 *  - `device` must match `^[a-z0-9](?:[a-z0-9._-]{0,62}[a-z0-9])?$` after
 *    lower-casing. A token is tied to its device: only that device may PUT its
 *    snapshot (`403 {"error":"not-your-device"}` otherwise).
 *  - `GET /api/state` lists `{seq, devices:[{device,name,seq,size,updated}]}`.
 *  - `GET /api/state/<device>` returns that device's raw snapshot file
 *    (`404 {"error":"no-such-state"}`, `400 {"error":"bad-device"}`),
 *    capped at 256 MB on PUT (`413 {"error":"too-big"}`), max 64 snapshots per
 *    account (`507 {"error":"too-many-devices"}`).
 *  - The server never merges snapshots. A snapshot is
 *    `{format:"sluka-backup", version:1, protocol:1, device, writtenAt, app,
 *    licence, langs:{<lang>:{words:{word:status}, times:{word:ms}}},
 *    shared:{}, settings}`. Sluka merges by taking the strongest status.
 *
 * Sluka stores each device's learned words in its own JSON snapshot under
 * `langs.<language>.words` (word -> 1..5, 5 = known; 6 ignored, 7 linked).
 * This store reads every device's snapshot for the language we are reading
 * and merges by taking the strongest status. Words marked here are written to
 * this app's own snapshot (`lens-...`), which Sluka's other devices merge on
 * their next sync.
 */
object SlukaStore {

    private const val TAG = "SlukaStore"
    private const val PREFS = "huabi_sluka"
    private const val KEY_SERVER = "server_url"
    private const val KEY_USER = "user"
    private const val KEY_TOKEN = "token"
    private const val KEY_DEVICE = "device_id"
    private const val KEY_LAST_SYNC = "last_sync_at"
    private const val KEY_LAST_ERROR = "last_error"
    private const val KEY_SERVER_ID = "server_id"
    private const val KEY_SERVER_NAME = "server_name"
    private const val KEY_SERVER_VERSION = "server_version"

    private const val FILE_PREFIX = "sluka_known_"
    private const val FILE_SUFFIX = ".json"
    private const val DEVICE_NAME = "Huabi Lens"
    private const val APP_ID = "huabi-lens"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val ERROR_BODY_LIMIT = 8_192
    private const val SNAPSHOT_PARALLELISM = 8

    /** `PROTOCOL` in sluka-server `src/http.mjs`. */
    const val PROTOCOL = 1

    /** `DEVICE_RE` in sluka-server `src/state.mjs`: lower case, 1-64 chars, never ending in a dot. */
    private val DEVICE_RE = Regex("^[a-z0-9](?:[a-z0-9._-]{0,62}[a-z0-9])?$")

    /** Pairing-code alphabet in sluka-server `src/pair.mjs` (no I, O, 0 or 1). */
    private const val PAIR_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val PAIR_LENGTH = 8

    private val SETUP_MESSAGE =
        "The Sluka server is not set up yet. Open its page in a browser and finish setup first."

    /** Serializes local grade writes, snapshot pushes and the local merge phase
     *  of refresh, so rapid taps and a sync cannot save over each other. */
    private val writeMutex = Mutex()
    private val deviceLock = Any()

    /** Sluka's word familiarity states (lib/constants.js). */
    const val STATUS_NEW = 0
    const val STATUS_L1 = 1
    const val STATUS_L2 = 2
    const val STATUS_L3 = 3
    const val STATUS_L4 = 4
    const val STATUS_KNOWN = 5
    const val STATUS_IGNORED = 6
    const val STATUS_LINKED = 7

    data class ServerInfo(
        val name: String,
        val version: String,
        val id: String,
        val protocol: Int = PROTOCOL,
        val https: Boolean = false,
    )

    data class KnownSummary(val tracked: Int, val known: Int, val learning: Int)

    /** One signed-in device from `GET /api/devices`. */
    data class DeviceInfo(
        val device: String,
        val name: String,
        val lastSeen: Long,
        val current: Boolean,
    )

    class SlukaException(message: String) : Exception(message)

    internal class LangData(
        val words: MutableMap<String, Int> = HashMap(),
        val times: MutableMap<String, Long> = HashMap(),
        /** Words this device marked, pushed in our own snapshot. */
        val own: MutableMap<String, Int> = HashMap(),
        val ownTimes: MutableMap<String, Long> = HashMap(),
        /** Local grades not yet confirmed by a successful PUT of our snapshot. */
        var dirty: Boolean = false,
    )

    private val cache = ConcurrentHashMap<String, LangData>()

    // ── Configuration ─────────────────────────────────────────────────────

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun serverUrl(ctx: Context): String = sp(ctx).getString(KEY_SERVER, "") ?: ""
    fun user(ctx: Context): String = sp(ctx).getString(KEY_USER, "") ?: ""
    private fun token(ctx: Context): String = (sp(ctx).getString(KEY_TOKEN, "") ?: "").trim()
    fun lastSyncAt(ctx: Context): Long = sp(ctx).getLong(KEY_LAST_SYNC, 0L)
    fun lastError(ctx: Context): String = sp(ctx).getString(KEY_LAST_ERROR, "") ?: ""
    fun isConnected(ctx: Context): Boolean = serverUrl(ctx).isNotBlank() && token(ctx).isNotBlank()

    /** Name the server gave for itself at sign-in, e.g. "Living room PC". */
    fun serverName(ctx: Context): String = sp(ctx).getString(KEY_SERVER_NAME, "") ?: ""

    /** Stable id of the server we signed in to (`id` in `/api/ping`). */
    fun serverId(ctx: Context): String = sp(ctx).getString(KEY_SERVER_ID, "") ?: ""

    internal fun isValidDeviceId(id: String): Boolean = DEVICE_RE.matches(id)

    fun deviceId(ctx: Context): String {
        synchronized(deviceLock) {
            val prefs = sp(ctx)
            val stored = prefs.getString(KEY_DEVICE, null)
            val normalized = stored?.trim()?.lowercase()
            if (normalized != null && DEVICE_RE.matches(normalized)) {
                if (normalized != stored) prefs.edit().putString(KEY_DEVICE, normalized).apply()
                return normalized
            }
            val bytes = ByteArray(6).also { SecureRandom().nextBytes(it) }
            val id = "lens-" + bytes.joinToString("") { "%02x".format(it) }
            prefs.edit().putString(KEY_DEVICE, id).apply()
            return id
        }
    }

    /**
     * Normalize what a person types into a base URL. Handles a missing scheme
     * (http), IPv6 literals with or without brackets, a port (8790 when none
     * is given for http; https keeps its standard 443 unless a port is
     * typed), a reverse-proxy path prefix (the Sluka server documents
     * `x-forwarded-prefix` deployments), trailing slashes, and query/fragment
     * noise. Returns "" when the text cannot be a server address.
     */
    fun normalizeServerUrl(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return ""
        val sep = s.indexOf("://")
        val scheme: String
        if (sep >= 0) {
            val typed = s.substring(0, sep).lowercase()
            if (typed != "http" && typed != "https") return ""
            scheme = typed
            s = s.substring(sep + 3)
        } else {
            if (s.startsWith("//")) s = s.substring(2)
            scheme = "http"
        }
        s = s.substringBefore('#').substringBefore('?')
        val authority = s.substringBefore('/')
        val path = s.substringAfter('/', "").trim('/')
        if (authority.isEmpty()) return ""
        // Credentials do not belong in a server address; refuse them rather than
        // storing a password-like string in prefs.
        if (authority.contains('@')) return ""
        val host: String
        var port: String? = null
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close <= 1) return ""
            host = authority.substring(1, close)
            if (!host.contains(':')) return ""
            val rest = authority.substring(close + 1)
            if (rest.isNotEmpty()) {
                if (!rest.startsWith(":")) return ""
                port = rest.substring(1)
            }
        } else {
            val colons = authority.count { it == ':' }
            if (colons > 1) {
                // Bare IPv6 literal such as ::1 or fe80::1.
                host = authority
            } else if (colons == 1) {
                host = authority.substringBefore(':')
                port = authority.substringAfter(':')
            } else {
                host = authority
            }
        }
        if (host.isEmpty() || host.any { it.isWhitespace() }) return ""
        if (path.any { it.isWhitespace() }) return ""
        if (port != null) {
            if (port.isEmpty()) {
                port = null
            } else {
                val p = port.toIntOrNull() ?: return ""
                if (p !in 1..65535) return ""
                port = p.toString()
            }
        }
        val lowerHost = host.lowercase()
        val hostOut = if (lowerHost.contains(':')) "[$lowerHost]" else lowerHost
        val effectivePort = port ?: if (scheme == "http") "8790" else null
        val authorityOut = if (effectivePort != null) "$hostOut:$effectivePort" else hostOut
        val prefix = if (path.isEmpty()) "" else "/$path"
        return "$scheme://$authorityOut$prefix"
    }

    /**
     * A pairing code as typed or scanned ("abcd-efgh", "ABCD EFGH") in the
     * server's stored form, or "" when it cannot be one. Mirrors `normalCode`
     * in sluka-server `src/pair.mjs`.
     */
    fun normalizePairingCode(raw: String): String {
        val text = raw.replace(Regex("[\\s-]"), "").uppercase()
        if (text.length != PAIR_LENGTH) return ""
        if (text.any { it !in PAIR_ALPHABET }) return ""
        return text
    }

    /**
     * Forget the connection locally. The device id is kept so reconnecting to
     * the same account keeps writing the same server snapshot instead of
     * creating a new device slot (the server caps an account at 64 snapshots).
     */
    fun disconnect(ctx: Context) {
        val prefs = sp(ctx)
        val device = prefs.getString(KEY_DEVICE, null)
        val editor = prefs.edit().clear()
        if (!device.isNullOrBlank()) editor.putString(KEY_DEVICE, device)
        editor.apply()
        cache.clear()
        clearCachedFiles(ctx)
    }

    /**
     * Disconnect locally and, best effort, tell the server to forget this
     * device's token (`POST /api/logout`) so the device disappears from the
     * account's signed-in device list. Local state is cleared before the
     * network call; an unreachable server or a short timeout never blocks
     * disconnecting.
     */
    suspend fun signOut(ctx: Context) {
        val base = serverUrl(ctx)
        val token = token(ctx)
        disconnect(ctx)
        if (base.isEmpty() || token.isEmpty()) return
        withContext(Dispatchers.IO) {
            runCatching {
                request(
                    "POST", "$base/api/logout", token = token, body = JSONObject(),
                    connectTimeoutMs = 3_000, readTimeoutMs = 4_000,
                )
            }
        }
        Unit
    }

    private fun clearCachedFiles(ctx: Context) {
        stateFiles(ctx).forEach { it.delete() }
    }

    private fun stateFiles(ctx: Context): Array<File> {
        val files = ctx.applicationContext.filesDir
            .listFiles { f -> f.name.startsWith(FILE_PREFIX) && f.name.endsWith(FILE_SUFFIX) }
        return files ?: emptyArray()
    }

    private fun saveError(ctx: Context, message: String?) {
        sp(ctx).edit().putString(KEY_LAST_ERROR, message.orEmpty()).apply()
    }

    /** Only drop the stored token when it is still the one that was refused:
     *  a re-connect that happened while a request was in flight must win. */
    private fun invalidateToken(ctx: Context, usedToken: String) {
        val prefs = sp(ctx)
        if ((prefs.getString(KEY_TOKEN, "") ?: "").trim() == usedToken) {
            prefs.edit().remove(KEY_TOKEN).apply()
        }
    }

    // ── Server calls ──────────────────────────────────────────────────────

    private class HttpResult(
        val code: Int,
        val body: String,
        val retryAfter: String? = null,
        val location: String? = null,
    )

    private enum class Op { LOGIN, PAIR, GENERAL }

    private fun stripBom(text: String): String = if (text.startsWith('\uFEFF')) text.substring(1) else text

    internal fun parseJsonObject(text: String): JSONObject = JSONObject(stripBom(text).trim())

    private fun parseJsonObjectOrNull(text: String): JSONObject? =
        runCatching { parseJsonObject(text) }.getOrNull()

    private fun readLimited(reader: Reader, max: Int): String {
        val sb = StringBuilder()
        val buf = CharArray(1024)
        while (sb.length < max) {
            val n = reader.read(buf, 0, minOf(buf.size, max - sb.length))
            if (n < 0) break
            sb.append(buf, 0, n)
        }
        return sb.toString()
    }

    private fun request(
        method: String,
        url: String,
        token: String? = null,
        body: JSONObject? = null,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): HttpResult {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = connectTimeoutMs
            c.readTimeout = readTimeoutMs
            // Never follow redirects: a 30x on a sign-in could carry the
            // password or token to another address. The 3xx is reported with
            // its Location instead, so the person can type the right address.
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.setRequestProperty("Accept", "application/json")
            if (!token.isNullOrBlank()) c.setRequestProperty("Authorization", "Bearer $token")
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (body != null) {
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                if (code in 200..299) reader.readText() else readLimited(reader, ERROR_BODY_LIMIT)
            } ?: ""
            return HttpResult(
                code = code,
                body = text,
                retryAfter = c.getHeaderField("Retry-After"),
                location = c.getHeaderField("Location"),
            )
        } finally {
            runCatching { c.disconnect() }
        }
    }

    private fun errorCodeOf(body: String): String {
        val obj = parseJsonObjectOrNull(body) ?: return ""
        return obj.optString("error").takeIf { it != "null" }.orEmpty()
    }

    private fun redirectMessage(r: HttpResult): String {
        val target = r.location?.trim().orEmpty().take(200)
        return if (target.isNotEmpty()) {
            "The server redirected this address to $target. Enter that address instead."
        } else {
            "The server answered with a redirect (${r.code}). Enter the full server address, including https:// if it uses it."
        }
    }

    private fun errorFor(r: HttpResult, op: Op = Op.GENERAL): String {
        val code = r.code
        val err = errorCodeOf(r.body)
        if (code in 300..399) return redirectMessage(r)
        // The server sends Retry-After: 60 with 429; the wording below already says a minute.
        return when {
            code == 401 && op == Op.LOGIN -> "Wrong user name or password."
            code == 401 && op == Op.PAIR ->
                "That pairing code is wrong, already used, or expired. Make a new code on the Sluka server page (or enter your password if you meant to sign in with a user name)."
            code == 401 -> "Sign-in expired. Connect again."
            code == 429 -> "Too many attempts. Wait a minute and try again."
            code == 413 || err == "too-big" ->
                "The server refused the request because it is too large."
            code == 507 || err == "too-many-devices" ->
                "This account already has the maximum of 64 device snapshots on the server. Remove an old device snapshot on the server, then try again."
            err == "local-network-only" ->
                "The server only accepts devices on its local network. Connect to the same Wi-Fi, or allow outside addresses on the server."
            err == "origin" -> "The server refused this app's origin."
            err == "not-your-device" ->
                "The server says this sign-in belongs to a different device. Connect again."
            err == "bad-device" -> "The server refused this device id. Connect again."
            err == "bad-json" -> "The server could not read the request."
            err == "interrupted" -> "The connection broke off while sending to the server."
            err == "already" -> "The server has already been set up."
            err == "setup" -> SETUP_MESSAGE
            err == "local-only" -> "That action is only allowed on the machine running the server."
            err == "no-such-state" -> "The server has no snapshot for that device."
            err == "no-such-route" || code == 404 ->
                "The server has no such route. Is this address a Sluka server?"
            code == 403 -> "The server refused this request."
            code == 400 -> "The server refused the request" + if (err.isNotEmpty()) " ($err)." else "."
            code >= 500 -> "The Sluka server ran into a problem (HTTP $code). Try again."
            else -> if (err.isNotEmpty()) "Server answered $code ($err)." else "Server answered $code."
        }
    }

    private fun failureOf(e: Throwable): SlukaException = when (e) {
        is SlukaException -> e
        is SocketTimeoutException ->
            SlukaException("The Sluka server did not answer in time. Check that it is running and on the same network.")
        is ConnectException ->
            SlukaException("Could not reach the Sluka server. Check the address and that the server is running.")
        is UnknownHostException ->
            SlukaException("Could not find that server address. Check the spelling.")
        is MalformedURLException ->
            SlukaException("That server address is not valid.")
        is SSLException ->
            SlukaException("The server's HTTPS certificate is not trusted on this device. Use http:// on a home network, or a certificate this device trusts.")
        is InterruptedIOException ->
            SlukaException("The connection to the Sluka server was interrupted. Check that the server is still running.")
        is JSONException ->
            SlukaException("The server sent an answer this app could not read. Is the address right?")
        is IOException ->
            SlukaException(e.message?.takeIf { it.isNotBlank() } ?: "Could not reach the Sluka server.")
        else ->
            SlukaException(e.message?.takeIf { it.isNotBlank() } ?: "Could not reach the Sluka server.")
    }

    private fun serverInfoOf(j: JSONObject?): ServerInfo {
        if (j == null) return ServerInfo("Sluka server", "", "", PROTOCOL, false)
        val protocol = j.optInt("protocol", PROTOCOL)
        if (protocol > PROTOCOL) {
            throw SlukaException(
                "The server speaks Sluka protocol $protocol, newer than this app supports ($PROTOCOL). Update the app.",
            )
        }
        return ServerInfo(
            name = j.optString("name").takeIf { it.isNotBlank() } ?: "Sluka server",
            version = j.optString("version", ""),
            id = j.optString("id", ""),
            protocol = protocol,
            https = j.optBoolean("https", false),
        )
    }

    /** `GET /api/ping`: which server is this. Rejects setup-mode servers and
     *  servers speaking a newer protocol. */
    private fun fetchPing(base: String): ServerInfo {
        val r = request("GET", "$base/api/ping")
        if (r.code != 200) throw SlukaException(errorFor(r))
        val j = parseJsonObjectOrNull(r.body)
            ?: throw SlukaException("That address is not a Sluka server.")
        if (j.optString("product") != "Sluka server") {
            throw SlukaException("That address is not a Sluka server.")
        }
        if (j.optBoolean("setup", false)) throw SlukaException(SETUP_MESSAGE)
        return serverInfoOf(j)
    }

    suspend fun ping(base: String): Result<ServerInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = normalizeServerUrl(base)
            if (normalized.isEmpty()) throw SlukaException("Enter a server address.")
            fetchPing(normalized)
        }.mapError()
    }

    /**
     * Sign in with user name and password and keep the token. The server ties
     * a token to a device id; this app uses its own stable id so it can also
     * write its snapshot.
     */
    suspend fun connect(ctx: Context, base: String, user: String, password: String): Result<ServerInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val normalized = normalizeServerUrl(base)
                if (normalized.isEmpty()) throw SlukaException("Enter a server address.")
                val name = user.trim()
                if (name.isEmpty()) throw SlukaException("Enter your user name.")
                if (password.isEmpty()) throw SlukaException("Enter your password.")
                val body = JSONObject()
                    .put("user", name)
                    .put("password", password)
                    .put("device", deviceId(ctx))
                    .put("name", DEVICE_NAME)
                val r = request("POST", "$normalized/api/login", body = body)
                if (r.code != 200) throw SlukaException(errorFor(r, Op.LOGIN))
                storeLogin(ctx, normalized, r.body, fallbackUser = name)
            }.mapError().onFailure { saveError(ctx, it.message) }
        }

    /**
     * Sign in on a second device with the one-time pairing code shown on the
     * server page (`POST /api/login` with `{code, device, name}`). The code is
     * eight characters, one use, ten minutes.
     */
    suspend fun connectWithCode(ctx: Context, base: String, code: String): Result<ServerInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val normalized = normalizeServerUrl(base)
                if (normalized.isEmpty()) throw SlukaException("Enter a server address.")
                val normalizedCode = normalizePairingCode(code)
                if (normalizedCode.isEmpty()) {
                    throw SlukaException("Enter the 8-character pairing code from the Sluka server page.")
                }
                // The server treats a login as a code sign-in only when `user`
                // and `password` are absent from the body; adding them (even as
                // null) would make it a password sign-in instead.
                val body = JSONObject()
                    .put("code", normalizedCode)
                    .put("device", deviceId(ctx))
                    .put("name", DEVICE_NAME)
                val r = request("POST", "$normalized/api/login", body = body)
                if (r.code != 200) throw SlukaException(errorFor(r, Op.PAIR))
                storeLogin(ctx, normalized, r.body, fallbackUser = "")
            }.mapError().onFailure { saveError(ctx, it.message) }
        }

    private fun storeLogin(ctx: Context, normalized: String, responseBody: String, fallbackUser: String): ServerInfo {
        val j = parseJsonObject(responseBody)
        val token = j.optString("token").trim()
        if (token.isEmpty()) throw SlukaException("The server did not send a sign-in token.")
        val server = serverInfoOf(j.optJSONObject("server"))
        val signedUser = j.optString("user").trim().ifEmpty { fallbackUser.trim().lowercase() }
        if (signedUser.isEmpty()) throw SlukaException("The server did not say which account signed in.")
        val prefs = sp(ctx)
        val prevServer = prefs.getString(KEY_SERVER, "").orEmpty()
        val prevUser = prefs.getString(KEY_USER, "").orEmpty()
        // First sign-in, or a different server/account: nothing cached may be
        // inherited (word keys and own snapshots are not comparable across
        // accounts). Re-signing in to the same server and account (for example
        // after the token expired) keeps the cache and pending local grades.
        val freshOrChanged = prevServer.isEmpty() || prevServer != normalized ||
            (prevUser.isNotEmpty() && prevUser != signedUser)
        if (freshOrChanged) {
            cache.clear()
            clearCachedFiles(ctx)
        }
        val device = deviceId(ctx)
        val editor = prefs.edit()
            .putString(KEY_SERVER, normalized)
            .putString(KEY_USER, signedUser)
            .putString(KEY_TOKEN, token)
            .putString(KEY_DEVICE, device)
            .putString(KEY_SERVER_ID, server.id)
            .putString(KEY_SERVER_NAME, server.name)
            .putString(KEY_SERVER_VERSION, server.version)
            .remove(KEY_LAST_ERROR)
        if (freshOrChanged) editor.putLong(KEY_LAST_SYNC, 0L)
        editor.apply()
        return server
    }

    /**
     * Pull every device snapshot on the server and merge the chosen language's
     * words into the local cache, taking the strongest status. Any local
     * grades whose earlier push failed are uploaded afterwards. Returns how
     * many tracked words are known.
     */
    suspend fun refresh(ctx: Context, lang: String): Result<KnownSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val prefs = sp(ctx)
            val base = serverUrl(ctx)
            val token = token(ctx)
            if (base.isEmpty() || token.isEmpty()) throw SlukaException("Connect to a Sluka server first.")
            val key = langKey(lang)

            // Confirm the address still answers as the same Sluka server before
            // releasing the token, and refuse a server that was reset to setup.
            val pong = fetchPing(base)
            val boundId = prefs.getString(KEY_SERVER_ID, "").orEmpty()
            if (boundId.isNotEmpty() && pong.id.isNotEmpty() && boundId != pong.id) {
                invalidateToken(ctx, token)
                throw SlukaException("This address now answers as a different Sluka server. Connect again.")
            }

            val list = request("GET", "$base/api/state", token = token)
            if (list.code == 401) {
                invalidateToken(ctx, token)
                throw SlukaException(errorFor(list, Op.GENERAL))
            }
            if (list.code != 200) throw SlukaException(errorFor(list))
            val root = parseJsonObject(list.body)
            val devicesJson = root.optJSONArray("devices")
                ?: throw SlukaException("The server sent an unexpected answer. Is the address right?")
            val ownId = deviceId(ctx)
            // Device ids go into a URL path: keep only ids that obey DEVICE_RE
            // so a malformed list entry can never point the request elsewhere.
            val deviceIds = LinkedHashSet<String>()
            for (i in 0 until devicesJson.length()) {
                val d = devicesJson.optJSONObject(i)?.optString("device").orEmpty().lowercase()
                if (d.isNotEmpty() && DEVICE_RE.matches(d)) deviceIds.add(d)
            }

            val merged = LangData()
            // Read every device's snapshot, a bounded batch at a time: one
            // round trip per batch instead of one per device.
            for (chunk in deviceIds.toList().chunked(SNAPSHOT_PARALLELISM)) {
                val part = coroutineScope {
                    chunk.map { dev ->
                        async(Dispatchers.IO) {
                            dev to request("GET", "$base/api/state/$dev", token = token)
                        }
                    }.awaitAll()
                }
                for ((dev, r) in part) {
                    when (r.code) {
                        200 -> mergeSnapshot(r.body, key, merged, isOwnDevice = ownId == dev)
                        404 -> Unit // snapshot removed between list and read
                        401 -> {
                            invalidateToken(ctx, token)
                            throw SlukaException(errorFor(r, Op.GENERAL))
                        }
                        else -> throw SlukaException(errorFor(r))
                    }
                }
            }

            writeMutex.withLock {
                // Disconnect (or switching servers) during the network fetch
                // wins: do not repopulate the cache of a connection now gone.
                if (token(ctx) != token || serverUrl(ctx) != base) {
                    throw SlukaException("Disconnected before the sync finished.")
                }
                // Merge into the cached object in place: a markKnown() that ran
                // while the snapshots downloaded wrote into this same object,
                // so replacing it would lose that mark from memory and disk.
                // Words are rebuilt from the snapshots plus any local grade
                // whose push has not succeeded yet, so a stale remote copy can
                // never undo a just-chosen lower grade or keep a deleted one.
                val local = load(ctx, key)
                synchronized(local) {
                    val pendingOwn = HashMap<String, Int>()
                    val pendingOwnTimes = HashMap<String, Long>()
                    if (local.dirty) {
                        for ((w, s) in local.own) {
                            val remoteS = merged.own[w]
                            val localT = local.ownTimes[w] ?: 0L
                            val remoteT = merged.ownTimes[w] ?: 0L
                            if (remoteS == null || remoteS != s || localT > remoteT) {
                                pendingOwn[w] = s
                                if (localT > 0) pendingOwnTimes[w] = localT
                            }
                        }
                    }
                    local.words.clear()
                    local.words.putAll(merged.words)
                    local.times.clear()
                    local.times.putAll(merged.times)
                    for ((w, s) in pendingOwn) {
                        local.words[w] = s
                        pendingOwnTimes[w]?.let { local.times[w] = it }
                    }
                    for ((w, s) in merged.own) {
                        val cur = local.own[w]
                        if (cur == null || (!pendingOwn.containsKey(w) && s > cur)) local.own[w] = s
                    }
                    for ((w, t) in merged.ownTimes) {
                        if (!pendingOwn.containsKey(w)) local.ownTimes[w] = maxOf(local.ownTimes[w] ?: 0L, t)
                    }
                    for ((w, t) in pendingOwnTimes) {
                        local.ownTimes[w] = maxOf(local.ownTimes[w] ?: 0L, t)
                    }
                    save(ctx, key, local)
                }
                if (anyLangDirty(ctx, key, local)) {
                    pushOwnLocked(ctx, key, local).getOrThrow()
                }
                prefs.edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).remove(KEY_LAST_ERROR).apply()
                summaryOf(local)
            }
        }.mapError().onFailure { saveError(ctx, it.message) }
    }

    /** Merge one snapshot's words for [lang] into [into]. A snapshot is
     *  `{ langs: { <lang>: { words: {word: status}, times: {word: ms} } } }`.
     *  Statuses outside Sluka's 1..7 range, and status 0 ("new"), are ignored. */
    internal fun mergeSnapshot(body: String, lang: String, into: LangData, isOwnDevice: Boolean) {
        val root = parseJsonObjectOrNull(body) ?: return
        val langs = root.optJSONObject("langs") ?: return
        val l = langs.optJSONObject(langKey(lang)) ?: langs.optJSONObject(lang.trim()) ?: return
        val words = l.optJSONObject("words") ?: return
        val times = l.optJSONObject("times")
        val keys = words.keys()
        while (keys.hasNext()) {
            val w = keys.next()
            val s = words.optInt(w, 0)
            if (s !in STATUS_L1..STATUS_LINKED) continue
            if (s > (into.words[w] ?: 0)) into.words[w] = s
            val t = times?.optLong(w, 0L) ?: 0L
            if (t > 0) {
                into.times[w] = maxOf(into.times[w] ?: 0L, t)
            }
            if (isOwnDevice) {
                if (s > (into.own[w] ?: 0)) into.own[w] = s
                if (t > 0) into.ownTimes[w] = maxOf(into.ownTimes[w] ?: 0L, t)
            }
        }
    }

    private fun summaryOf(data: LangData): KnownSummary {
        synchronized(data) {
            var known = 0
            var learning = 0
            for (s in data.words.values) {
                if (s == STATUS_KNOWN || s == STATUS_LINKED) known++
                else if (s in STATUS_L1..STATUS_L4) learning++
            }
            return KnownSummary(data.words.size, known, learning)
        }
    }

    // ── Local cache ───────────────────────────────────────────────────────

    private fun langKey(lang: String): String {
        val key = lang.trim().lowercase().filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        val cut = if (key.length > 32) key.substring(0, 32) else key
        return if (cut.isEmpty()) "und" else cut
    }

    private fun fileOf(ctx: Context, lang: String) =
        File(ctx.applicationContext.filesDir, "$FILE_PREFIX${langKey(lang)}$FILE_SUFFIX")

    private fun load(ctx: Context, lang: String): LangData {
        val key = langKey(lang)
        return cache.getOrPut(key) {
            val d = LangData()
            val f = fileOf(ctx, key)
            if (f.exists()) {
                runCatching { mergeFile(f.readText(Charsets.UTF_8), d) }
                    .onFailure { Log.w(TAG, "could not read cached Sluka words: ${it.message}") }
            }
            d
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun mergeFile(text: String, d: LangData) {
        val root = parseJsonObject(text)
        root.optJSONObject("words")?.let { o ->
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = o.optInt(k, 0)
                if (v in STATUS_L1..STATUS_LINKED && v > (d.words[k] ?: 0)) d.words[k] = v
            }
        }
        root.optJSONObject("times")?.let { o ->
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                val t = o.optLong(k, 0L)
                if (t > 0) d.times[k] = maxOf(d.times[k] ?: 0L, t)
            }
        }
        root.optJSONObject("own")?.let { o ->
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = o.optInt(k, 0)
                if (v in STATUS_L1..STATUS_LINKED && v > (d.own[k] ?: 0)) d.own[k] = v
            }
        }
        root.optJSONObject("ownTimes")?.let { o ->
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                val t = o.optLong(k, 0L)
                if (t > 0) d.ownTimes[k] = maxOf(d.ownTimes[k] ?: 0L, t)
            }
        }
        if (root.optBoolean("dirty", false)) d.dirty = true
    }

    private fun writeTextAtomic(f: File, text: String) {
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                f.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }.onFailure { Log.w(TAG, "could not save Sluka words: ${it.message}") }
    }

    @Suppress("UNCHECKED_CAST")
    private fun save(ctx: Context, lang: String, d: LangData) {
        synchronized(d) {
            val root = JSONObject()
                .put("words", JSONObject(d.words as Map<*, *>))
                .put("times", JSONObject(d.times as Map<*, *>))
                .put("own", JSONObject(d.own as Map<*, *>))
                .put("ownTimes", JSONObject(d.ownTimes as Map<*, *>))
                .put("dirty", d.dirty)
            writeTextAtomic(fileOf(ctx, lang), root.toString())
        }
    }

    /** Load the cached words for [lang] into memory (call once at startup). */
    fun warm(ctx: Context, lang: String) { load(ctx, lang) }

    /** The Sluka language id for an app source language: ja, zh, en, ko, ... */
    fun langFor(code: String): String = when {
        code.startsWith("zh", ignoreCase = true) -> "zh"
        else -> code.substringBefore('-').substringBefore('_').lowercase()
    }

    fun langFor(id: SourceLangId): String = langFor(id.code)

    /**
     * Status of the first of [candidates] Sluka has a record for, or 0 for a
     * word Sluka has never seen.
     */
    fun statusFor(ctx: Context, lang: String, vararg candidates: String): Int {
        val data = load(ctx, lang)
        synchronized(data) {
            for (c in candidates) {
                if (c.isBlank()) continue
                data.words[c]?.takeIf { it > 0 }?.let { return it }
                // A polite or inflected dictionary headword can differ by a
                // trailing する/だ; try the bare form once.
                if (c.endsWith("する") && c.length > 2) data.words[c.dropLast(2)]?.takeIf { it > 0 }?.let { return it }
            }
        }
        return STATUS_NEW
    }

    fun summaryFor(ctx: Context, lang: String): KnownSummary = summaryOf(load(ctx, lang))

    fun statusLabel(ctx: Context, status: Int): String? = when (status) {
        STATUS_L1 -> ctx.getString(R.string.sluka_status_l1)
        STATUS_L2 -> ctx.getString(R.string.sluka_status_l2)
        STATUS_L3 -> ctx.getString(R.string.sluka_status_l3)
        STATUS_L4 -> ctx.getString(R.string.sluka_status_l4)
        STATUS_KNOWN, STATUS_LINKED -> ctx.getString(R.string.sluka_status_known)
        STATUS_IGNORED -> ctx.getString(R.string.sluka_status_ignored)
        else -> null
    }

    /**
     * Grade [word] with [status] (STATUS_L1..STATUS_L4, STATUS_KNOWN,
     * STATUS_IGNORED or STATUS_LINKED) here and write our own device snapshot
     * back to the server. Sluka devices merge it on their next sync. An
     * explicit grade replaces whatever status the word had, including a lower
     * one; the same value goes into our own map so the next push carries the
     * chosen grade. A failed push leaves the local grade marked pending and it
     * is uploaded by the next successful refresh (or grade).
     */
    suspend fun markStatus(ctx: Context, lang: String, word: String, status: Int): Result<Unit> =
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    if (word.isBlank()) return@withContext Result.success(Unit)
                    if (status !in STATUS_L1..STATUS_LINKED) {
                        throw SlukaException("That is not a Sluka word status.")
                    }
                    val key = langKey(lang)
                    val data = load(ctx, key)
                    val now = System.currentTimeMillis()
                    synchronized(data) {
                        data.words[word] = status
                        data.times[word] = now
                        data.own[word] = status
                        data.ownTimes[word] = now
                        data.dirty = true
                        save(ctx, key, data)
                    }
                    pushOwnLocked(ctx, key, data).getOrThrow()
                    Result.success(Unit)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val failure = failureOf(e)
                    saveError(ctx, failure.message)
                    Result.failure<Unit>(failure)
                }
            }
        }

    /**
     * Mark [word] as known here and write our own device snapshot back to the
     * server. Sluka devices merge it on their next sync. A failed push leaves
     * the local mark pending for the next refresh.
     */
    suspend fun markKnown(ctx: Context, lang: String, word: String): Result<Unit> =
        markStatus(ctx, lang, word, STATUS_KNOWN)

    private fun anyLangDirty(ctx: Context, currentKey: String, currentData: LangData): Boolean {
        synchronized(currentData) { if (currentData.dirty) return true }
        for (f in stateFiles(ctx)) {
            val key = f.name.removePrefix(FILE_PREFIX).removeSuffix(FILE_SUFFIX)
            if (key == currentKey) continue
            val cached = cache[key]
            if (cached != null) {
                synchronized(cached) { if (cached.dirty) return true }
            } else {
                val d = LangData()
                runCatching { mergeFile(f.readText(Charsets.UTF_8), d) }
                if (d.dirty) return true
            }
        }
        return false
    }

    /** Read this device's own graded words for every language from local files. */
    private fun localOwnByLang(ctx: Context, currentKey: String, currentData: LangData): Map<String, LangData> {
        val out = LinkedHashMap<String, LangData>()
        for (f in stateFiles(ctx)) {
            val key = f.name.removePrefix(FILE_PREFIX).removeSuffix(FILE_SUFFIX)
            if (key == currentKey) continue
            val d = LangData()
            runCatching { mergeFile(f.readText(Charsets.UTF_8), d) }
            if (d.own.isNotEmpty()) out[key] = d
        }
        val cur = LangData()
        synchronized(currentData) {
            cur.own.putAll(currentData.own)
            cur.ownTimes.putAll(currentData.ownTimes)
        }
        if (cur.own.isNotEmpty()) out[currentKey] = cur
        return out
    }

    /**
     * Push this device's snapshot. Caller holds [writeMutex].
     *
     * The server keeps one file per device and never merges, so the whole
     * snapshot is replaced on every PUT. To make that safe the current remote
     * copy is read first and merged under the local words: languages and
     * other snapshots fields (which this app does not write) survive, and a
     * cleared local cache can never drop words that only exist remotely.
     */
    private suspend fun pushOwnLocked(ctx: Context, lang: String, data: LangData = load(ctx, lang)): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val prefs = sp(ctx)
                val base = serverUrl(ctx).ifEmpty { throw SlukaException("Connect to a Sluka server first.") }
                val token = token(ctx).ifEmpty { throw SlukaException("Connect to a Sluka server first.") }
                val device = deviceId(ctx)
                val key = langKey(lang)

                val remote = request("GET", "$base/api/state/$device", token = token)
                val root: JSONObject = when (remote.code) {
                    200 -> parseJsonObjectOrNull(remote.body) ?: JSONObject()
                    404 -> JSONObject()
                    401 -> {
                        invalidateToken(ctx, token)
                        throw SlukaException(errorFor(remote, Op.GENERAL))
                    }
                    else -> throw SlukaException(errorFor(remote))
                }

                val langs = root.optJSONObject("langs") ?: JSONObject()
                val localOwn = localOwnByLang(ctx, key, data)
                for ((langCode, ownData) in localOwn) {
                    val langObj = langs.optJSONObject(langCode) ?: JSONObject().also { langs.put(langCode, it) }
                    val wordsObj = langObj.optJSONObject("words") ?: JSONObject().also { langObj.put("words", it) }
                    val timesObj = langObj.optJSONObject("times") ?: JSONObject().also { langObj.put("times", it) }
                    for ((w, s) in ownData.own) {
                        wordsObj.put(w, s)
                        val t = ownData.ownTimes[w]
                        if (t != null && t > 0) timesObj.put(w, maxOf(timesObj.optLong(w, 0L), t))
                    }
                }

                val now = System.currentTimeMillis()
                root.put("format", "sluka-backup")
                    .put("version", 1)
                    .put("protocol", PROTOCOL)
                    .put("device", device)
                    .put("writtenAt", now)
                    .put("app", APP_ID)
                if (!root.has("licence")) root.put("licence", "")
                root.put("langs", langs)
                if (!root.has("shared")) root.put("shared", JSONObject())
                // The official sync-vocab.sh virtual device writes null here; keep
                // whatever an existing snapshot already had.
                if (!root.has("settings")) root.put("settings", JSONObject.NULL)

                // The server runs decodeURIComponent on x-sluka-name, so the
                // name must be percent-encoded (spaces as %20, not '+').
                val encodedName = URLEncoder.encode(DEVICE_NAME, "UTF-8").replace("+", "%20")
                val r = request(
                    "PUT", "$base/api/state/$device", token = token, body = root,
                    headers = mapOf("x-sluka-name" to encodedName),
                )
                if (r.code == 401) {
                    invalidateToken(ctx, token)
                    throw SlukaException(errorFor(r, Op.GENERAL))
                }
                if (r.code != 200) throw SlukaException(errorFor(r))
                prefs.edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).remove(KEY_LAST_ERROR).apply()
                clearDirtyAfterPush(ctx, key, data)
            }.mapError()
        }

    /** A successful PUT carried every local language's own words, so every
     *  pending flag is now confirmed. */
    private fun clearDirtyAfterPush(ctx: Context, currentKey: String, currentData: LangData) {
        synchronized(currentData) {
            if (currentData.dirty) {
                currentData.dirty = false
                save(ctx, currentKey, currentData)
            }
        }
        for ((k, d) in cache) {
            if (k == currentKey) continue
            synchronized(d) {
                if (d.dirty) {
                    d.dirty = false
                    save(ctx, k, d)
                }
            }
        }
        for (f in stateFiles(ctx)) {
            val k = f.name.removePrefix(FILE_PREFIX).removeSuffix(FILE_SUFFIX)
            if (k == currentKey || cache.containsKey(k)) continue
            runCatching {
                val root = parseJsonObject(f.readText(Charsets.UTF_8))
                if (root.optBoolean("dirty", false)) {
                    root.put("dirty", false)
                    writeTextAtomic(f, root.toString())
                }
            }
        }
    }

    // ── Devices on the account ────────────────────────────────────────────

    /** Signed-in devices of this account (`GET /api/devices`). */
    suspend fun devices(ctx: Context): Result<List<DeviceInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = serverUrl(ctx)
            val token = token(ctx)
            if (base.isEmpty() || token.isEmpty()) throw SlukaException("Connect to a Sluka server first.")
            val r = request("GET", "$base/api/devices", token = token)
            if (r.code == 401) {
                invalidateToken(ctx, token)
                throw SlukaException(errorFor(r, Op.GENERAL))
            }
            if (r.code != 200) throw SlukaException(errorFor(r))
            val arr = parseJsonObject(r.body).optJSONArray("devices") ?: JSONArray()
            val list = ArrayList<DeviceInfo>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    DeviceInfo(
                        device = o.optString("device", ""),
                        name = o.optString("name", ""),
                        lastSeen = o.optLong("lastSeen", 0L),
                        current = o.optBoolean("current", false),
                    ),
                )
            }
            list
        }.mapError().onFailure { saveError(ctx, it.message) }
    }

    /** Sign another signed-in device of this account out (`DELETE /api/devices/<device>`). */
    suspend fun signOutDevice(ctx: Context, device: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val base = serverUrl(ctx)
            val token = token(ctx)
            if (base.isEmpty() || token.isEmpty()) throw SlukaException("Connect to a Sluka server first.")
            val id = device.trim().lowercase()
            if (!DEVICE_RE.matches(id)) throw SlukaException("That is not a valid Sluka device id.")
            val r = request("DELETE", "$base/api/devices/$id", token = token)
            if (r.code == 401) {
                invalidateToken(ctx, token)
                throw SlukaException(errorFor(r, Op.GENERAL))
            }
            if (r.code != 200) throw SlukaException(errorFor(r))
            Unit
        }.mapError().onFailure { saveError(ctx, it.message) }
    }

    private fun <T> Result<T>.mapError(): Result<T> = fold(
        onSuccess = { Result.success(it) },
        onFailure = { e ->
            if (e is CancellationException) throw e
            Result.failure(failureOf(e))
        },
    )

    /** One-line subtitle for the Settings cell, e.g. "Connected · 120 known ·
     *  30 learning". */
    fun settingsSummary(ctx: Context, lang: String): String {
        if (!isConnected(ctx)) return ctx.getString(R.string.settings_sluka_summary_not_connected)
        val s = summaryFor(ctx, lang)
        val base = ctx.getString(R.string.settings_sluka_summary_connected)
        return if (s.tracked == 0) base
        else "$base · " + ctx.getString(R.string.settings_sluka_summary_counts, s.known, s.learning)
    }
}
