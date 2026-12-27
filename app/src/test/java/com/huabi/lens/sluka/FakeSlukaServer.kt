package com.huabi.lens.sluka

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * In-process stand-in for the official Sluka server, mirroring the routes,
 * validation and error bodies of `sluka-server.mjs` and `src/http.mjs` /
 * `src/state.mjs` / `src/users.mjs` / `src/pair.mjs` that [SlukaStore] talks
 * to. Tests can inject one-shot replies with [interceptor] to stand in for
 * server failures, redirects and proxy errors.
 */
class FakeSlukaServer {

    data class Reply(
        val code: Int,
        val body: String = "",
        val headers: Map<String, String> = emptyMap(),
        val delayMs: Long = 0L,
    )

    class Token(val token: String, val user: String, val device: String, val name: String, val used: Long)

    class Snapshot(
        val device: String,
        val name: String,
        var body: String,
        val seq: Long,
        val size: Int,
        val updated: Long,
    )

    private val http: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool: ExecutorService = Executors.newFixedThreadPool(8)
    private val lock = Any()

    var serverId = "srv-test-1"
    var serverName = "Test Sluka server"
    var version = "0.1.1"
    var protocol = 1
    var setup = false
    var https = false
    var product = "Sluka server"

    val users = mutableMapOf("alex" to "correct-horse")
    val tokens = LinkedHashMap<String, Token>()
    val snapshots = LinkedHashMap<Pair<String, String>, Snapshot>()
    val pairingCodes = mutableMapOf<String, String>()
    val loginBodies = mutableListOf<JSONObject>()
    val putBodies = mutableListOf<JSONObject>()
    val putNameHeaders = mutableListOf<String?>()
    val putContentTypes = mutableListOf<String?>()
    val requests = mutableListOf<String>()
    val authHeaders = mutableListOf<String?>()
    val getStatePaths = mutableListOf<String>()
    var seq = 0L
        private set

    @Volatile var interceptor: ((method: String, path: String) -> Reply?)? = null
    @Volatile var beforeReply: ((method: String, path: String) -> Unit)? = null

    val base: String get() = "http://127.0.0.1:${http.address.port}"

    init {
        http.executor = pool
        http.createContext("/") { ex -> handle(ex) }
        http.start()
    }

    fun stop() {
        http.stop(0)
        pool.shutdownNow()
    }

    fun seedSnapshot(user: String, device: String, body: String, name: String = device) {
        synchronized(lock) {
            seq += 1
            snapshots[user to device] = Snapshot(device, name, body, seq, body.length, System.currentTimeMillis())
        }
    }

    fun snapshot(user: String, device: String): String? = synchronized(lock) { snapshots[user to device]?.body }

    fun snapshotJson(user: String, device: String): JSONObject = JSONObject(snapshot(user, device) ?: "{}")

    fun snapshotCount(user: String): Int = synchronized(lock) { snapshots.keys.count { it.first == user } }

    private fun handle(ex: HttpExchange) {
        val method = ex.requestMethod.uppercase()
        val path = ex.requestURI.path.ifEmpty { "/" }.trimEnd('/').ifEmpty { "/" }
        val auth = ex.requestHeaders.getFirst("Authorization")
        synchronized(lock) {
            requests.add("$method $path")
            authHeaders.add(auth)
        }
        try {
            beforeReply?.invoke(method, path)
            val forced = interceptor?.invoke(method, path)
            if (forced != null) {
                if (forced.delayMs > 0) Thread.sleep(forced.delayMs)
                respond(ex, forced.code, forced.body, forced.headers)
                return
            }
            synchronized(lock) { route(ex, method, path, auth) }
        } catch (e: Exception) {
            respond(ex, 500, """{"error":"server"}""", emptyMap(), force = true)
        } finally {
            ex.close()
        }
    }

    private fun about(): JSONObject = JSONObject()
        .put("product", product)
        .put("protocol", protocol)
        .put("version", version)
        .put("id", serverId)
        .put("name", serverName)
        .put("setup", setup)
        .put("https", https)

    private fun issue(user: String, device: String, name: String): String {
        val it = tokens.entries.iterator()
        while (it.hasNext()) {
            val t = it.next().value
            // src/users.mjs issue(): dropDevice before putToken, old token dies.
            if (t.user == user && t.device == device) it.remove()
        }
        val token = "tok-" + UUID.randomUUID().toString().replace("-", "")
        tokens[token] = Token(token, user, device, name.take(80), System.currentTimeMillis())
        return token
    }

    private fun route(ex: HttpExchange, method: String, path: String, auth: String?) {
        if (method == "OPTIONS") {
            respond(ex, 204, "")
            return
        }
        if (path == "/health" && method == "GET") {
            respond(ex, 200, """{"ok":true}""")
            return
        }
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.firstOrNull() != "api") {
            respond(ex, 404, """{"error":"no-such-route"}""")
            return
        }
        if (path == "/api/ping" && method == "GET") {
            respond(ex, 200, about().toString())
            return
        }
        if (path == "/api/login" && method == "POST") {
            login(ex)
            return
        }
        if (parts.size == 3 && parts[1] == "pair" && method == "GET") {
            val entry = pairingCodes[normalizeCode(parts[2])]
            if (entry == null || !users.containsKey(entry)) {
                respond(ex, 404, """{"error":"gone"}""")
            } else {
                respond(
                    ex, 200,
                    JSONObject().put("ok", true)
                        .put("server", JSONObject().put("id", serverId).put("name", serverName))
                        .put("user", entry).put("expires", System.currentTimeMillis() + 600_000)
                        .put("address", base).toString(),
                )
            }
            return
        }

        val token = bearer(auth)?.let { tokens[it] }
        if (token == null) {
            respond(ex, 401, """{"error":"unauthorised"}""")
            return
        }
        val user = token.user

        if (path == "/api/logout" && method == "POST") {
            tokens.remove(token.token)
            respond(ex, 200, """{"ok":true}""")
            return
        }
        if (parts.size == 2 && parts[1] == "devices" && method == "GET") {
            val arr = JSONArray()
            for (t in tokens.values.filter { it.user == user }.sortedByDescending { it.used }) {
                arr.put(
                    JSONObject().put("device", t.device).put("name", t.name)
                        .put("lastSeen", t.used).put("current", t.device == token.device),
                )
            }
            respond(ex, 200, JSONObject().put("devices", arr).toString())
            return
        }
        if (parts.size == 3 && parts[1] == "devices" && method == "DELETE") {
            val device = parts[2].lowercase()
            if (!DEVICE_RE.matches(device)) {
                respond(ex, 400, """{"error":"bad-device"}""")
                return
            }
            val it = tokens.entries.iterator()
            while (it.hasNext()) {
                val t = it.next().value
                if (t.user == user && t.device == device) it.remove()
            }
            respond(ex, 200, """{"ok":true}""")
            return
        }
        if (parts.size == 2 && parts[1] == "state" && method == "GET") {
            val owned = JSONArray()
            var ownedTop = 0L
            val entries = snapshots.entries.filter { it.key.first == user }.sortedBy { it.value.device }
            for (e in entries) {
                val s = e.value
                owned.put(
                    JSONObject().put("device", s.device).put("name", s.name).put("seq", s.seq)
                        .put("size", s.size).put("updated", s.updated),
                )
                if (s.seq > ownedTop) ownedTop = s.seq
            }
            respond(ex, 200, JSONObject().put("seq", ownedTop).put("devices", owned).toString())
            return
        }
        if (parts.size == 3 && parts[1] == "state") {
            val device = parts[2].lowercase()
            if (!DEVICE_RE.matches(device)) {
                respond(ex, 400, """{"error":"bad-device"}""")
                return
            }
            val key = user to device
            if (method == "GET") {
                getStatePaths.add(device)
                val snap = snapshots[key]
                if (snap == null) {
                    respond(ex, 404, """{"error":"no-such-state"}""")
                } else {
                    respond(ex, 200, snap.body, mapOf("X-Sluka-Seq" to snap.seq.toString()))
                }
                return
            }
            if (method == "PUT") {
                if (token.device != device) {
                    respond(ex, 403, """{"error":"not-your-device"}""")
                    return
                }
                if (!snapshots.containsKey(key) && snapshots.keys.count { it.first == user } >= 64) {
                    respond(ex, 507, """{"error":"too-many-devices"}""")
                    return
                }
                val raw = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                val rawName = ex.requestHeaders.getFirst("x-sluka-name")
                putNameHeaders.add(rawName)
                putContentTypes.add(ex.requestHeaders.getFirst("Content-Type"))
                val decodedName = try {
                    if (rawName.isNullOrEmpty()) token.name else URLDecoder.decode(rawName, "UTF-8")
                } catch (e: Exception) {
                    ""
                }
                seq += 1
                snapshots[key] = Snapshot(device, decodedName.take(80), raw, seq, raw.length, System.currentTimeMillis())
                putBodies.add(runCatching { JSONObject(raw) }.getOrDefault(JSONObject()))
                respond(ex, 200, JSONObject().put("seq", seq).put("size", raw.length).toString())
                return
            }
            if (method == "DELETE") {
                val removed = snapshots.remove(key) != null
                if (removed) seq += 1
                respond(ex, 200, JSONObject().put("ok", removed).toString())
                return
            }
        }
        respond(ex, 404, """{"error":"no-such-route"}""")
    }

    private fun login(ex: HttpExchange) {
        val raw = ex.requestBody.readBytes().toString(Charsets.UTF_8)
        val body = runCatching { JSONObject(raw) }.getOrNull()
        if (body == null) {
            respond(ex, 400, """{"error":"bad-json"}""")
            return
        }
        loginBodies.add(body)
        if (setup) {
            // setup.mjs: anything under /api except ping answers 404 {"error":"setup"}.
            respond(ex, 404, """{"error":"setup"}""")
            return
        }
        val device = body.optString("device", "").lowercase()
        if (!DEVICE_RE.matches(device)) {
            respond(ex, 400, """{"error":"bad-device"}""")
            return
        }
        // http.mjs: const byCode = body.code !== undefined && body.user === undefined && body.password === undefined;
        val byCode = body.has("code") && !body.has("user") && !body.has("password")
        val name = body.optString("name", "")
        if (byCode) {
            val code = normalizeCode(body.optString("code", ""))
            val user = pairingCodes.remove(code)
            if (user == null || !users.containsKey(user)) {
                respond(ex, 401, """{"error":"unauthorised"}""")
                return
            }
            signedIn(ex, user, device, name)
            return
        }
        val user = body.optString("user", "").trim().lowercase()
        val password = body.optString("password", "")
        if (users[user] != null && users[user] == password) {
            signedIn(ex, user, device, name)
        } else {
            respond(ex, 401, """{"error":"unauthorised"}""")
        }
    }

    private fun signedIn(ex: HttpExchange, user: String, device: String, name: String) {
        val token = issue(user, device, name)
        val pass = JSONObject().put("ticket", "ticket-" + token.takeLast(6)).put("expires", System.currentTimeMillis() + 12 * 3600_000L)
        respond(
            ex, 200,
            JSONObject().put("token", token).put("user", user)
                .put("ticket", pass.getString("ticket"))
                .put("ticketExpires", pass.getLong("expires"))
                .put("server", about()).toString(),
        )
    }

    private fun bearer(auth: String?): String? =
        Regex("^Bearer\\s+(\\S+)$", RegexOption.IGNORE_CASE).find(auth ?: "")?.groupValues?.get(1)

    private fun normalizeCode(raw: String): String {
        val text = raw.replace(Regex("[\\s-]"), "").uppercase()
        if (text.length != 8) return ""
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return if (text.all { it in alphabet }) text else ""
    }

    private fun respond(
        ex: HttpExchange,
        code: Int,
        body: String,
        headers: Map<String, String> = emptyMap(),
        force: Boolean = false,
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        try {
            ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
            ex.responseHeaders.set("Cache-Control", "no-store")
            for ((k, v) in headers) ex.responseHeaders.set(k, v)
            if (bytes.isEmpty() || code == 204) {
                ex.sendResponseHeaders(code, -1)
            } else {
                ex.sendResponseHeaders(code, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        } catch (e: Exception) {
            if (force) Unit else throw e
        }
    }

    companion object {
        /** `DEVICE_RE` in sluka-server `src/state.mjs`. */
        val DEVICE_RE = Regex("^[a-z0-9](?:[a-z0-9._-]{0,62}[a-z0-9])?$")
    }
}
