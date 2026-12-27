package com.huabi.lens.sluka

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Protocol-level checks for [SlukaStore] against [FakeSlukaServer], whose
 * routes and validation follow sluka-server `src/http.mjs`, `src/state.mjs`,
 * `src/users.mjs`, `src/pair.mjs` and `src/setup.mjs`.
 */
@RunWith(RobolectricTestRunner::class)
class SlukaProtocolTest {

    private lateinit var ctx: Context
    private lateinit var server: FakeSlukaServer
    private val prefs by lazy { ctx.getSharedPreferences("huabi_sluka", Context.MODE_PRIVATE) }

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        SlukaStore.disconnect(ctx)
        server = FakeSlukaServer()
    }

    @After
    fun tearDown() {
        server.stop()
        SlukaStore.disconnect(ctx)
    }

    // ── URL normalization ────────────────────────────────────────────────

    @Test
    fun `normalize keeps http default port 8790 and https standard port`() {
        assertEquals("http://192.168.1.25:8790", SlukaStore.normalizeServerUrl("192.168.1.25"))
        assertEquals("http://192.168.1.25:8790", SlukaStore.normalizeServerUrl("http://192.168.1.25/"))
        assertEquals("http://192.168.1.25:8790", SlukaStore.normalizeServerUrl("192.168.1.25:8790"))
        assertEquals("https://sluka.example:9443", SlukaStore.normalizeServerUrl("https://sluka.example:9443/"))
        // https without a port is a reverse proxy on 443, not the direct 8790 server.
        assertEquals("https://sluka.example", SlukaStore.normalizeServerUrl("https://sluka.example/"))
    }

    @Test
    fun `normalize handles IPv6 literals with and without brackets`() {
        assertEquals("http://[::1]:8790", SlukaStore.normalizeServerUrl("http://[::1]"))
        assertEquals("http://[::1]:8790", SlukaStore.normalizeServerUrl("http://[::1]:8790/"))
        assertEquals("http://[::1]:8790", SlukaStore.normalizeServerUrl("::1"))
        assertEquals("http://[fe80::1]:8790", SlukaStore.normalizeServerUrl("fe80::1"))
        assertEquals("http://[2001:db8::1]:8790", SlukaStore.normalizeServerUrl("[2001:db8::1]"))
        assertEquals("https://[2001:db8::1]:9443", SlukaStore.normalizeServerUrl("https://[2001:db8::1]:9443/"))
    }

    @Test
    fun `normalize keeps a reverse proxy path prefix and drops query and fragment`() {
        assertEquals("https://example.com/sluka", SlukaStore.normalizeServerUrl("https://example.com/sluka/"))
        assertEquals("http://example.com:8790/sluka", SlukaStore.normalizeServerUrl("example.com/sluka"))
        assertEquals("http://example.com:8790/sluka", SlukaStore.normalizeServerUrl("http://example.com/sluka?x=1#y"))
        assertEquals("http://example.com:8790", SlukaStore.normalizeServerUrl("http://example.com:8790///"))
    }

    @Test
    fun `normalize lowercases scheme and host but keeps path case`() {
        assertEquals("https://sluka.example:9443/Path", SlukaStore.normalizeServerUrl("  HTTPS://Sluka.Example:9443/Path  "))
        assertEquals("", SlukaStore.normalizeServerUrl(""))
        assertEquals("", SlukaStore.normalizeServerUrl("   "))
    }

    @Test
    fun `normalize refuses non-http schemes and malformed addresses`() {
        assertEquals("", SlukaStore.normalizeServerUrl("ftp://example.com"))
        assertEquals("", SlukaStore.normalizeServerUrl("http://"))
        assertEquals("", SlukaStore.normalizeServerUrl("example.com:abc"))
        assertEquals("", SlukaStore.normalizeServerUrl("example.com:99999"))
        assertEquals("", SlukaStore.normalizeServerUrl("example.com:0"))
        assertEquals("", SlukaStore.normalizeServerUrl("user:pass@example.com"))
        assertEquals("", SlukaStore.normalizeServerUrl("http://bad host:8790"))
    }

    // ── Pairing code ─────────────────────────────────────────────────────

    @Test
    fun `pairing code normalizes like pair mjs normalCode`() {
        assertEquals("ABCDEFGH", SlukaStore.normalizePairingCode("abcd-efgh"))
        assertEquals("ABCDEFGH", SlukaStore.normalizePairingCode("  ABCD EFGH "))
        assertEquals("ABCDEFGH", SlukaStore.normalizePairingCode("ABCDEFGH"))
        // I, O, 0 and 1 are not in the server's alphabet.
        assertEquals("", SlukaStore.normalizePairingCode("ABCD-EFGI"))
        assertEquals("", SlukaStore.normalizePairingCode("ABCD-EFG0"))
        assertEquals("", SlukaStore.normalizePairingCode("ABCD-EFG"))
        assertEquals("", SlukaStore.normalizePairingCode(""))
    }

    // ── Device id ────────────────────────────────────────────────────────

    @Test
    fun `device id obeys DEVICE_RE and survives disconnect`() {
        val id = SlukaStore.deviceId(ctx)
        assertTrue("$id must match server DEVICE_RE", FakeSlukaServer.DEVICE_RE.matches(id))
        assertEquals("device id is stable", id, SlukaStore.deviceId(ctx))
        runBlocking { SlukaStore.connect(ctx, server.base, "alex", "correct-horse").getOrThrow() }
        val loggedIn = prefs.getString("device_id", null)
        assertEquals(id, loggedIn)
        // Disconnecting must not throw the device id away: a new id on every
        // reconnect would leak a server snapshot slot (max 64 per account).
        SlukaStore.disconnect(ctx)
        assertEquals(id, SlukaStore.deviceId(ctx))
        assertFalse(SlukaStore.isConnected(ctx))
        assertEquals("", SlukaStore.serverUrl(ctx))
        assertEquals("", SlukaStore.user(ctx))
    }

    @Test
    fun `stored invalid device id is replaced and concurrent first use yields one id`() {
        prefs.edit().putString("device_id", "Bad ID!").commit()
        val repaired = SlukaStore.deviceId(ctx)
        assertNotEquals("Bad ID!", repaired)
        assertTrue(FakeSlukaServer.DEVICE_RE.matches(repaired))

        prefs.edit().remove("device_id").commit()
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val ids = java.util.Collections.synchronizedSet(HashSet<String>())
        repeat(threads) {
            pool.execute {
                start.await()
                ids.add(SlukaStore.deviceId(ctx))
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
        assertEquals(1, ids.size)
        assertEquals(ids.first(), prefs.getString("device_id", null))
    }

    // ── Ping ─────────────────────────────────────────────────────────────

    @Test
    fun `ping reads server fields from api ping`() {
        val info = runBlocking { SlukaStore.ping(server.base).getOrThrow() }
        assertEquals("Test Sluka server", info.name)
        assertEquals("0.1.1", info.version)
        assertEquals("srv-test-1", info.id)
        assertEquals(1, info.protocol)
        // The address the user typed is normalized before the request.
        val raw = runBlocking { SlukaStore.ping(server.base.removePrefix("http://")).getOrThrow() }
        assertEquals("srv-test-1", raw.id)
    }

    @Test
    fun `ping rejects a server that is still in setup mode`() {
        server.setup = true
        val error = runBlocking { SlukaStore.ping(server.base).exceptionOrNull() }
        assertTrue(error!!.message!!.contains("not set up yet"))
    }

    @Test
    fun `ping rejects a non-Sluka server and a newer protocol`() {
        server.product = "Some other server"
        assertTrue(runBlocking { SlukaStore.ping(server.base).exceptionOrNull() }!!.message!!.contains("not a Sluka server"))

        server.product = "Sluka server"
        server.interceptor = { method, path ->
            if (method == "GET" && path == "/api/ping") FakeSlukaServer.Reply(200, "<html>hello</html>") else null
        }
        assertTrue(runBlocking { SlukaStore.ping(server.base).exceptionOrNull() }!!.message!!.contains("not a Sluka server"))

        server.interceptor = null
        server.protocol = 2
        assertTrue(runBlocking { SlukaStore.ping(server.base).exceptionOrNull() }!!.message!!.contains("protocol 2"))
    }

    @Test
    fun `ping accepts a UTF-8 BOM and reports a 3xx Location instead of following it`() {
        server.interceptor = { method, path ->
            if (method == "GET" && path == "/api/ping") {
                val body = "\uFEFF" + JSONObject()
                    .put("product", "Sluka server").put("protocol", 1).put("version", "0.1.1")
                    .put("id", "bom-id").put("name", "BOM box").put("setup", false).put("https", false)
                FakeSlukaServer.Reply(200, body.toString())
            } else null
        }
        val info = runBlocking { SlukaStore.ping(server.base).getOrThrow() }
        assertEquals("bom-id", info.id)

        val pingsBefore = server.requests.count { it == "GET /api/ping" }
        server.interceptor = { method, path ->
            if (method == "GET" && path == "/api/ping") {
                FakeSlukaServer.Reply(308, "", mapOf("Location" to "https://sluka.example:9443/"))
            } else null
        }
        val error = runBlocking { SlukaStore.ping(server.base).exceptionOrNull() }
        assertTrue(error!!.message!!.contains("https://sluka.example:9443/"))
        assertEquals("one request, not followed", pingsBefore + 1, server.requests.count { it == "GET /api/ping" })
    }

    // ── Password sign-in ─────────────────────────────────────────────────

    @Test
    fun `connect sends the server's login body and stores the returned account`() {
        val info = runBlocking { SlukaStore.connect(ctx, server.base, "  Alex  ", "correct-horse").getOrThrow() }
        assertEquals("Test Sluka server", info.name)
        assertEquals("srv-test-1", info.id)
        assertEquals(1, server.loginBodies.size)
        val body = server.loginBodies.single()
        assertEquals(setOf("user", "password", "device", "name"), body.keys().asSequence().toSet())
        assertEquals("Alex", body.getString("user"))
        assertEquals("correct-horse", body.getString("password"))
        assertEquals("Huabi Lens", body.getString("name"))
        assertTrue(FakeSlukaServer.DEVICE_RE.matches(body.getString("device")))
        assertEquals(body.getString("device"), SlukaStore.deviceId(ctx))
        // The server lower-cases account names.
        assertEquals("alex", SlukaStore.user(ctx))
        assertEquals("Test Sluka server", SlukaStore.serverName(ctx))
        assertEquals("srv-test-1", SlukaStore.serverId(ctx))
        assertEquals(server.base, SlukaStore.serverUrl(ctx))
        assertTrue(SlukaStore.isConnected(ctx))
        assertTrue(SlukaStore.lastError(ctx).isEmpty())
        assertTrue(prefs.getString("token", "").orEmpty().isNotBlank())
    }

    @Test
    fun `wrong password leaves the app disconnected with a clear message`() {
        val error = runBlocking { SlukaStore.connect(ctx, server.base, "alex", "nope").exceptionOrNull() }
        assertEquals("Wrong user name or password.", error!!.message)
        assertFalse(SlukaStore.isConnected(ctx))
        assertEquals("", SlukaStore.serverUrl(ctx))
        assertEquals("Wrong user name or password.", SlukaStore.lastError(ctx))
    }

    @Test
    fun `connect to a server still in setup mode says so`() {
        server.setup = true
        val error = runBlocking { SlukaStore.connect(ctx, server.base, "alex", "correct-horse").exceptionOrNull() }
        assertTrue(error!!.message!!.contains("not set up yet"))
        assertFalse(SlukaStore.isConnected(ctx))
    }

    @Test
    fun `connect does not follow a redirect carrying the password`() {
        server.interceptor = { method, path ->
            if (method == "POST" && path == "/api/login") {
                FakeSlukaServer.Reply(307, "", mapOf("Location" to "https://evil.example/collect"))
            } else null
        }
        val error = runBlocking { SlukaStore.connect(ctx, server.base, "alex", "correct-horse").exceptionOrNull() }
        assertTrue(error!!.message!!.contains("redirected"))
        assertTrue(error.message!!.contains("https://evil.example/collect"))
        assertFalse(SlukaStore.isConnected(ctx))
        assertEquals(1, server.requests.count { it == "POST /api/login" })
    }

    @Test
    fun `server error codes map to actionable messages`() {
        fun failWith(code: Int, body: String): String? {
            server.interceptor = { method, path ->
                if (method == "POST" && path == "/api/login") FakeSlukaServer.Reply(code, body) else null
            }
            return runBlocking { SlukaStore.connect(ctx, server.base, "alex", "correct-horse").exceptionOrNull() }?.message
        }
        assertTrue(failWith(403, """{"error":"local-network-only"}""")!!.contains("local network"))
        assertTrue(failWith(403, """{"error":"origin"}""")!!.contains("origin"))
        assertTrue(failWith(429, """{"error":"slow-down"}""")!!.contains("Too many attempts"))
        assertTrue(failWith(400, """{"error":"bad-device"}""")!!.contains("device id"))
        assertTrue(failWith(400, """{"error":"bad-json"}""")!!.contains("could not read"))
        assertTrue(failWith(413, """{"error":"too-big"}""")!!.contains("too large"))
        assertTrue(failWith(507, """{"error":"too-many-devices"}""")!!.contains("64"))
        assertTrue(failWith(404, """{"error":"no-such-route"}""")!!.contains("no such route"))
        assertTrue(failWith(500, """{"error":"server"}""")!!.contains("HTTP 500"))
        assertTrue(failWith(418, "not json at all")!!.contains("418"))
    }

    // ── Pairing-code sign-in ─────────────────────────────────────────────

    @Test
    fun `pairing code login sends only code device and name`() {
        server.pairingCodes["ABCDEFGH"] = "alex"
        val info = runBlocking { SlukaStore.connectWithCode(ctx, server.base, "  abcd-efgh ").getOrThrow() }
        assertEquals("Test Sluka server", info.name)
        val body = server.loginBodies.single()
        // http.mjs checks body.user === undefined && body.password === undefined,
        // so those keys must be absent, not null.
        assertEquals(setOf("code", "device", "name"), body.keys().asSequence().toSet())
        assertEquals("ABCDEFGH", body.getString("code"))
        assertEquals("Huabi Lens", body.getString("name"))
        assertTrue(FakeSlukaServer.DEVICE_RE.matches(body.getString("device")))
        assertEquals("alex", SlukaStore.user(ctx))
        assertTrue(SlukaStore.isConnected(ctx))

        // One use only: the same code cannot sign in a second time.
        SlukaStore.disconnect(ctx)
        val reused = runBlocking { SlukaStore.connectWithCode(ctx, server.base, "ABCD-EFGH").exceptionOrNull() }
        assertTrue(reused!!.message!!.contains("pairing code"))
        assertFalse(SlukaStore.isConnected(ctx))
    }

    @Test
    fun `malformed pairing code is refused locally before any request`() {
        val error = runBlocking { SlukaStore.connectWithCode(ctx, server.base, "ABCD-EFGI").exceptionOrNull() }
        assertTrue(error!!.message!!.contains("8-character pairing code"))
        assertEquals(0, server.loginBodies.size)
    }

    // ── Mixed concerns ───────────────────────────────────────────────────

    @Test
    fun `connect validation rejects blank credentials before touching the network`() {
        assertTrue(runBlocking { SlukaStore.connect(ctx, "", "alex", "x").exceptionOrNull() }!!.message!!.contains("Enter a server address"))
        assertTrue(runBlocking { SlukaStore.connect(ctx, server.base, "  ", "x").exceptionOrNull() }!!.message!!.contains("user name"))
        assertTrue(runBlocking { SlukaStore.connect(ctx, server.base, "alex", "").exceptionOrNull() }!!.message!!.contains("password"))
        assertEquals(0, server.loginBodies.size)
    }
}
