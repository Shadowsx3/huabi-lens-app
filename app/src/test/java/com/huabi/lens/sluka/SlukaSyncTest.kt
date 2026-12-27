package com.huabi.lens.sluka

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * End-to-end store checks against [FakeSlukaServer]: snapshot pull/merge,
 * own-snapshot PUT shape and merge safety, offline pending grades, token
 * expiry, device management and account switching. The server behaviours
 * mirrored here are from sluka-server `src/http.mjs` and `src/state.mjs`.
 */
@RunWith(RobolectricTestRunner::class)
class SlukaSyncTest {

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

    private fun connect(user: String = "alex", password: String = "correct-horse") {
        runBlocking { SlukaStore.connect(ctx, server.base, user, password).getOrThrow() }
    }

    private fun refresh(lang: String = "ja"): SlukaStore.KnownSummary =
        runBlocking { SlukaStore.refresh(ctx, lang).getOrThrow() }

    private fun refreshError(lang: String = "ja"): String =
        runBlocking { SlukaStore.refresh(ctx, lang).exceptionOrNull()?.message ?: "" }

    private fun mark(lang: String, word: String, status: Int) =
        runBlocking { SlukaStore.markStatus(ctx, lang, word, status) }

    private fun wordsOf(snapshot: JSONObject, lang: String): JSONObject =
        snapshot.getJSONObject("langs").getJSONObject(lang).getJSONObject("words")

    // ── Pull + merge ─────────────────────────────────────────────────────

    @Test
    fun `refresh merges every device snapshot strongest status and own times`() {
        server.seedSnapshot(
            "alex", "phone-a",
            """{"format":"sluka-backup","version":1,"protocol":1,"langs":{"ja":{"words":{"食べる":5,"走る":2},"times":{"食べる":100,"走る":50}},"ko":{"words":{"먹다":5}},"shared":{},"settings":{}}}""",
        )
        server.seedSnapshot(
            "alex", "tablet-b",
            """{"langs":{"ja":{"words":{"食べる":1,"見る":6,"変な":99,"ゼロ":0,"負":-3},"times":{"食べる":200,"見る":300}}}}""",
        )
        val ownId = SlukaStore.deviceId(ctx)
        server.seedSnapshot(
            "alex", ownId,
            """{"langs":{"ja":{"words":{"走る":4,"飲む":1},"times":{"走る":400,"飲む":450}}}}""",
        )
        // Another account's snapshot must never leak into alex's view.
        server.seedSnapshot("other", "leak-device", """{"langs":{"ja":{"words":{"漏れ":5}}}}""")

        connect()
        val summary = refresh("ja")
        assertEquals(4, summary.tracked)
        assertEquals(1, summary.known) // 食べる 5
        assertEquals(2, summary.learning) // 走る 4, 飲む 1
        assertEquals(5, SlukaStore.statusFor(ctx, "ja", "食べる"))
        assertEquals(4, SlukaStore.statusFor(ctx, "ja", "走る"))
        assertEquals(6, SlukaStore.statusFor(ctx, "ja", "見る"))
        assertEquals(1, SlukaStore.statusFor(ctx, "ja", "飲む"))
        assertEquals(0, SlukaStore.statusFor(ctx, "ja", "変な"))
        assertEquals(0, SlukaStore.statusFor(ctx, "ja", "ゼロ"))
        assertEquals(0, SlukaStore.statusFor(ctx, "ja", "負"))
        assertEquals(0, SlukaStore.statusFor(ctx, "ja", "漏れ"))
        // Other languages are only pulled when that language is refreshed.
        assertEquals(0, SlukaStore.summaryFor(ctx, "ko").tracked)
        // Own snapshot times feed ownTimes so a later PUT keeps them.
        server.interceptor = null
        mark("ja", "新語", 2).getOrThrow()
        val pushed = server.putBodies.last()
        assertEquals(450L, pushed.getJSONObject("langs").getJSONObject("ja").getJSONObject("times").getLong("飲む"))
        assertTrue(SlukaStore.lastSyncAt(ctx) > 0L)
        assertTrue(SlukaStore.lastError(ctx).isEmpty())
        // All three of alex's devices were read; other accounts were not touched.
        assertEquals(listOf("phone-a", "tablet-b", ownId).sorted(), server.getStatePaths.distinct().sorted())
        assertFalse(server.getStatePaths.contains("leak-device"))
    }

    @Test
    fun `mergeSnapshot ignores invalid statuses and fills own times for our own device`() {
        val into = SlukaStore.LangData()
        SlukaStore.mergeSnapshot(
            "\uFEFF{\"langs\":{\"ja\":{\"words\":{\"a\":5,\"b\":99,\"c\":0,\"d\":-1,\"e\":7},\"times\":{\"a\":10,\"e\":20}}}}",
            "ja", into, isOwnDevice = true,
        )
        assertEquals(5, into.words["a"])
        assertEquals(7, into.words["e"])
        assertEquals(setOf("a", "e"), into.words.keys)
        assertEquals(5, into.own["a"])
        assertEquals(7, into.own["e"])
        assertEquals(10L, into.ownTimes["a"])
        assertEquals(20L, into.ownTimes["e"])
    }

    @Test
    fun `refresh tolerates malformed snapshots and ignores invalid device ids in the list`() {
        val valid = """{"langs":{"ja":{"words":{"良い":5}}}}"""
        server.seedSnapshot("alex", "bad-json", "{not json")
        server.seedSnapshot("alex", "phone-1", valid)
        // Simulate a malformed list entry that could otherwise steer the GET path.
        server.snapshots["alex" to "../evil"] = FakeSlukaServer.Snapshot("../evil", "evil", valid, 999L, 0, 0L)
        connect()
        val summary = refresh("ja")
        assertEquals(1, summary.tracked)
        assertEquals(5, SlukaStore.statusFor(ctx, "ja", "良い"))
        assertFalse(server.getStatePaths.contains("../evil"))
        assertTrue(server.getStatePaths.contains("bad-json"))
        assertTrue(server.getStatePaths.contains("phone-1"))
    }

    // ── Push shape ───────────────────────────────────────────────────────

    @Test
    fun `markStatus writes a complete sluka-backup snapshot with encoded device name`() {
        connect()
        refresh("ja")
        val device = SlukaStore.deviceId(ctx)
        mark("ja", "食べる", 5).getOrThrow()

        assertEquals(1, server.putBodies.size)
        val body = server.putBodies.last()
        assertEquals("sluka-backup", body.getString("format"))
        assertEquals(1, body.getInt("version"))
        assertEquals(1, body.getInt("protocol"))
        assertEquals(device, body.getString("device"))
        assertEquals("huabi-lens", body.getString("app"))
        assertEquals("", body.getString("licence"))
        assertTrue(body.getLong("writtenAt") > 0L)
        assertEquals(0, body.getJSONObject("shared").length())
        assertTrue(body.isNull("settings"))
        assertEquals(5, wordsOf(body, "ja").getInt("食べる"))
        val times = body.getJSONObject("langs").getJSONObject("ja").getJSONObject("times")
        assertTrue(times.getLong("食べる") > 0L)
        // x-sluka-name is decoded by decodeURIComponent on the server, where
        // '+' would stay a plus sign; the name must be percent-encoded with %20.
        assertEquals(listOf("Huabi%20Lens"), server.putNameHeaders)
        assertTrue(server.putContentTypes.single().orEmpty().startsWith("application/json"))
        assertEquals("Huabi Lens", server.snapshots["alex" to device]?.name)

        mark("ja", "走る", 2).getOrThrow()
        assertEquals(2, server.putBodies.size)
        val second = server.putBodies.last()
        assertEquals(5, wordsOf(second, "ja").getInt("食べる"))
        assertEquals(2, wordsOf(second, "ja").getInt("走る"))
        assertEquals(1, server.snapshotCount("alex"))
    }

    @Test
    fun `push preserves languages and words already on the server when local cache was cleared`() {
        connect()
        refresh("ja")
        val device = SlukaStore.deviceId(ctx)
        mark("ja", "食べる", 5).getOrThrow()

        // Local data wiped but the device id survives a disconnect, as it does
        // across reconnects. The server still holds our ja snapshot.
        SlukaStore.disconnect(ctx)
        assertEquals(device, SlukaStore.deviceId(ctx))
        assertFalse(File(ctx.filesDir, "sluka_known_ja.json").exists())
        connect()

        // Grade a word in another language without refreshing ja first.
        mark("ko", "먹다", 5).getOrThrow()
        var body = server.putBodies.last()
        assertEquals(5, wordsOf(body, "ja").getInt("食べる"))
        assertEquals(5, wordsOf(body, "ko").getInt("먹다"))

        // A new ja grade (fresh local ja file with only this word) must not
        // drop the ja word that only exists on the server.
        mark("ja", "走る", 2).getOrThrow()
        body = server.putBodies.last()
        assertEquals(5, wordsOf(body, "ja").getInt("食べる"))
        assertEquals(2, wordsOf(body, "ja").getInt("走る"))
        assertEquals(5, wordsOf(body, "ko").getInt("먹다"))
    }

    @Test
    fun `push preserves unknown snapshot fields another writer put in our snapshot`() {
        val device = SlukaStore.deviceId(ctx)
        // Imagine the snapshot was last written by a newer Sluka build.
        server.seedSnapshot(
            "alex", device,
            """{"format":"sluka-backup","version":1,"protocol":1,"app":"sluka-newer","langs":{"ja":{"words":{"既存":5},"times":{"既存":1},"positions":{"book-1":"12%"}},"de":{"words":{"Haus":5},"times":{"Haus":2}}},"shared":{"x":1},"settings":{"theme":"dark"},"extra":"keep-me"}""",
        )
        connect()
        mark("ja", "食べる", 5).getOrThrow()
        val body = server.putBodies.last()
        assertEquals("keep-me", body.getString("extra"))
        assertEquals("dark", body.getJSONObject("settings").getString("theme"))
        assertEquals(1, body.getJSONObject("shared").getInt("x"))
        val ja = body.getJSONObject("langs").getJSONObject("ja")
        assertEquals("12%", ja.getJSONObject("positions").getString("book-1"))
        assertEquals(5, ja.getJSONObject("words").getInt("既存"))
        assertEquals(5, ja.getJSONObject("words").getInt("食べる"))
        assertEquals(5, body.getJSONObject("langs").getJSONObject("de").getJSONObject("words").getInt("Haus"))
    }

    // ── Offline / pending grades ─────────────────────────────────────────

    @Test
    fun `failed push keeps the local grade pending and the next refresh uploads it`() {
        connect()
        refresh("ja")
        server.interceptor = { method, path ->
            if (method == "PUT" && path.startsWith("/api/state/")) {
                FakeSlukaServer.Reply(500, """{"error":"server"}""")
            } else null
        }
        val failed = mark("ja", "食べる", 5)
        assertTrue(failed.isFailure)
        assertTrue(failed.exceptionOrNull()!!.message!!.contains("HTTP 500"))
        // Local grade is visible at once and persisted as pending.
        assertEquals(5, SlukaStore.statusFor(ctx, "ja", "食べる"))
        assertEquals(1, SlukaStore.summaryFor(ctx, "ja").known)
        val localFile = File(ctx.filesDir, "sluka_known_ja.json")
        assertTrue(localFile.readText().contains("\"dirty\":true"))
        assertNull(server.snapshot("alex", SlukaStore.deviceId(ctx)))

        server.interceptor = null
        val summary = refresh("ja")
        assertEquals(1, summary.known)
        val body = server.putBodies.last()
        assertEquals(5, wordsOf(body, "ja").getInt("食べる"))
        assertTrue(localFile.readText().contains("\"dirty\":false"))
        assertTrue(SlukaStore.lastSyncAt(ctx) > 0L)
    }

    @Test
    fun `pending lower grade survives refresh and is uploaded instead of the stale remote status`() {
        connect()
        refresh("ja")
        mark("ja", "食べる", 5).getOrThrow()
        val device = SlukaStore.deviceId(ctx)
        assertEquals(5, wordsOf(JSONObject(server.snapshot("alex", device)!!), "ja").getInt("食べる"))

        server.interceptor = { method, path ->
            if (method == "PUT" && path.startsWith("/api/state/")) {
                FakeSlukaServer.Reply(503, """{"error":"server"}""")
            } else null
        }
        val failed = mark("ja", "食べる", 1)
        assertTrue(failed.isFailure)
        assertEquals(1, SlukaStore.statusFor(ctx, "ja", "食べる"))
        assertTrue(File(ctx.filesDir, "sluka_known_ja.json").readText().contains("\"dirty\":true"))

        // Refresh reads our old snapshot (still 5) and another device's 5.
        server.seedSnapshot("alex", "phone-2", """{"langs":{"ja":{"words":{"食べる":5}}}}""")
        server.interceptor = null
        val summary = refresh("ja")
        // The explicit lower grade wins locally while it is pending...
        assertEquals(1, SlukaStore.statusFor(ctx, "ja", "食べる"))
        assertEquals(1, summary.learning)
        // ...and the pending snapshot PUT carries the chosen grade 1.
        val body = server.putBodies.last()
        assertEquals(1, wordsOf(body, "ja").getInt("食べる"))
        assertEquals(1, wordsOf(JSONObject(server.snapshot("alex", device)!!), "ja").getInt("食べる"))
        // After the pending upload is confirmed, standard strongest-status
        // merge with the other device applies on the next refresh.
        refresh("ja")
        assertEquals(5, SlukaStore.statusFor(ctx, "ja", "食べる"))
    }

    // ── Auth / token ─────────────────────────────────────────────────────

    @Test
    fun `401 from refresh clears the token and says sign-in expired`() {
        connect()
        server.tokens.clear()
        val message = refreshError("ja")
        assertTrue(message.contains("Sign-in expired"))
        assertFalse(SlukaStore.isConnected(ctx))
        assertEquals("", prefs.getString("token", "").orEmpty())
        // Server address and user stay so the person only has to retype the password.
        assertEquals(server.base, SlukaStore.serverUrl(ctx))
        assertEquals("alex", SlukaStore.user(ctx))
    }

    @Test
    fun `reconnect after expiry keeps cached words and pending grades`() {
        connect()
        server.seedSnapshot("alex", "phone-1", """{"langs":{"ja":{"words":{"食べる":5}}}}""")
        assertEquals(1, refresh("ja").known)
        server.tokens.clear()
        assertTrue(refreshError("ja").contains("Sign-in expired"))
        connect()
        assertTrue(SlukaStore.isConnected(ctx))
        // Same server and account: cache is kept, so the lookup still works offline.
        assertEquals(5, SlukaStore.statusFor(ctx, "ja", "食べる"))
        assertEquals(1, refresh("ja").known)
    }

    @Test
    fun `a late 401 does not clear a token stored by a newer connect`() {
        connect()
        server.interceptor = { method, path ->
            if (method == "GET" && path == "/api/state") {
                // A re-connect happened while this request was in flight.
                prefs.edit().putString("token", "fresh-token").commit()
                FakeSlukaServer.Reply(401, """{"error":"unauthorised"}""")
            } else null
        }
        val message = refreshError("ja")
        assertTrue(message.contains("Sign-in expired"))
        assertEquals("fresh-token", prefs.getString("token", ""))

        server.interceptor = null
        prefs.edit().putString("token", "fresh-token").commit()
        // With a bogus token the server still says 401 and now it is cleared.
        assertTrue(refreshError("ja").contains("Sign-in expired"))
        assertEquals("", prefs.getString("token", ""))
    }

    @Test
    fun `refresh refuses a different server id at the same address and drops the token`() {
        connect()
        server.serverId = "srv-replaced"
        val message = refreshError("ja")
        assertTrue(message.contains("different Sluka server"))
        assertFalse(SlukaStore.isConnected(ctx))
        assertEquals(0, server.requests.count { it == "GET /api/state" })
    }

    // ── Server limits / errors on push ───────────────────────────────────

    @Test
    fun `507 too-many-devices and 413 too-big surface clear messages and keep the pending grade`() {
        connect()
        val device = SlukaStore.deviceId(ctx)
        // The server caps snapshots per account at 64 (state.mjs DEVICES_MAX).
        for (i in 0 until 64) {
            server.seedSnapshot("alex", "other-%02d".format(i), """{"langs":{"ja":{"words":{"x$i":5}}}}""")
        }
        val full = mark("ja", "食べる", 5)
        assertTrue(full.isFailure)
        assertTrue(full.exceptionOrNull()!!.message!!.contains("64"))
        assertEquals(5, SlukaStore.statusFor(ctx, "ja", "食べる"))
        assertNull(server.snapshot("alex", device))

        // Free one slot; the pending grade is uploaded on the next refresh.
        server.snapshots.remove("alex" to "other-00")
        server.interceptor = null
        val summary = refresh("ja")
        assertTrue(summary.tracked >= 1)
        assertNotNull(server.snapshot("alex", device))
        assertEquals(5, wordsOf(server.snapshotJson("alex", device), "ja").getInt("食べる"))

        // 413 from a server that thinks the body is too large.
        server.interceptor = { method, path ->
            if (method == "PUT" && path.startsWith("/api/state/")) {
                FakeSlukaServer.Reply(413, """{"error":"too-big"}""")
            } else null
        }
        val big = mark("ja", "走る", 2)
        assertTrue(big.exceptionOrNull()!!.message!!.contains("too large"))
        assertEquals(2, SlukaStore.statusFor(ctx, "ja", "走る"))
        assertTrue(File(ctx.filesDir, "sluka_known_ja.json").readText().contains("\"dirty\":true"))
    }

    @Test
    fun `403 not-your-device on PUT is reported and keeps the grade pending`() {
        connect()
        server.interceptor = { method, path ->
            if (method == "PUT" && path.startsWith("/api/state/")) {
                FakeSlukaServer.Reply(403, """{"error":"not-your-device"}""")
            } else null
        }
        val failed = mark("ja", "食べる", 5)
        assertTrue(failed.exceptionOrNull()!!.message!!.contains("different device"))
        assertEquals(5, SlukaStore.statusFor(ctx, "ja", "食べる"))
    }

    @Test
    fun `failed refresh does not move lastSyncAt and records lastError`() {
        connect()
        assertEquals(0L, SlukaStore.lastSyncAt(ctx))
        server.interceptor = { method, path ->
            if (method == "GET" && path == "/api/state") FakeSlukaServer.Reply(500, """{"error":"server"}""") else null
        }
        assertTrue(refreshError("ja").contains("HTTP 500"))
        assertEquals(0L, SlukaStore.lastSyncAt(ctx))
        assertTrue(SlukaStore.lastError(ctx).contains("HTTP 500"))
        server.interceptor = null
        refresh("ja")
        assertTrue(SlukaStore.lastSyncAt(ctx) > 0L)
        assertEquals("", SlukaStore.lastError(ctx))
    }

    // ── Account switching ────────────────────────────────────────────────

    @Test
    fun `failed reconnect keeps the previous session and switching accounts clears cached words`() {
        connect("alex")
        server.seedSnapshot("alex", "phone-1", """{"langs":{"ja":{"words":{"食べる":5}}}}""")
        assertEquals(1, refresh("ja").known)
        val alexToken = prefs.getString("token", "")
        val alexLastSync = SlukaStore.lastSyncAt(ctx)
        assertTrue(alexLastSync > 0L)

        server.users["bob"] = "bob-password"
        val wrong = runBlocking { SlukaStore.connect(ctx, server.base, "bob", "wrong").exceptionOrNull() }
        assertEquals("Wrong user name or password.", wrong!!.message)
        // The old session is untouched by a failed sign-in.
        assertEquals("alex", SlukaStore.user(ctx))
        assertEquals(alexToken, prefs.getString("token", ""))
        assertTrue(SlukaStore.isConnected(ctx))
        assertEquals(5, SlukaStore.statusFor(ctx, "ja", "食べる"))

        connect("bob", "bob-password")
        assertEquals("bob", SlukaStore.user(ctx))
        assertEquals(0L, SlukaStore.lastSyncAt(ctx))
        assertEquals(0, SlukaStore.summaryFor(ctx, "ja").tracked)
        assertFalse(File(ctx.filesDir, "sluka_known_ja.json").exists())
        // Bob does not see alex's snapshot.
        assertEquals(0, refresh("ja").tracked)
    }

    // ── Disconnect / logout / devices ────────────────────────────────────

    @Test
    fun `signOut clears local state keeps the device id and calls logout with the old token`() {
        connect()
        val device = SlukaStore.deviceId(ctx)
        val token = prefs.getString("token", "")!!
        server.seedSnapshot("alex", device, """{"langs":{"ja":{"words":{"食べる":5}}}}""")

        runBlocking { SlukaStore.signOut(ctx) }
        assertFalse(SlukaStore.isConnected(ctx))
        assertFalse(server.tokens.containsKey(token))
        assertTrue(server.requests.contains("POST /api/logout"))
        val logoutIndex = server.requests.indexOf("POST /api/logout")
        assertEquals("Bearer $token", server.authHeaders[logoutIndex])
        assertEquals(device, SlukaStore.deviceId(ctx))
        // The server keeps the snapshot; the next connection reuses the same device slot.
        assertNotNull(server.snapshot("alex", device))
        assertFalse(File(ctx.filesDir, "sluka_known_ja.json").exists())
    }

    @Test
    fun `devices lists this device and signOutDevice removes another`() {
        connect()
        val device = SlukaStore.deviceId(ctx)
        server.tokens["other-token"] = FakeSlukaServer.Token("other-token", "alex", "phone-x", "Phone", 1L)

        val list = runBlocking { SlukaStore.devices(ctx).getOrThrow() }
        assertEquals(2, list.size)
        val mine = list.single { it.device == device }
        assertTrue(mine.current)
        assertEquals("Huabi Lens", mine.name)
        assertTrue(mine.lastSeen > 0L)
        val other = list.single { it.device == "phone-x" }
        assertFalse(other.current)

        runBlocking { SlukaStore.signOutDevice(ctx, "PHONE-X").getOrThrow() }
        assertFalse(server.tokens.containsKey("other-token"))
        assertTrue(server.requests.contains("DELETE /api/devices/phone-x"))
        assertEquals(1, runBlocking { SlukaStore.devices(ctx).getOrThrow() }.size)

        val bad = runBlocking { SlukaStore.signOutDevice(ctx, "bad device!").exceptionOrNull() }
        assertTrue(bad!!.message!!.contains("not a valid Sluka device id"))
    }

    @Test
    fun `devices 401 clears the token`() {
        connect()
        server.tokens.clear()
        val error = runBlocking { SlukaStore.devices(ctx).exceptionOrNull() }
        assertTrue(error!!.message!!.contains("Sign-in expired"))
        assertFalse(SlukaStore.isConnected(ctx))
    }

    // ── Misc ─────────────────────────────────────────────────────────────

    @Test
    fun `refresh with no snapshots succeeds and marks sync time`() {
        connect()
        val summary = refresh("ja")
        assertEquals(0, summary.tracked)
        assertTrue(SlukaStore.lastSyncAt(ctx) > 0L)
    }

    @Test
    fun `markStatus rejects invalid status and blank word without writing`() {
        connect()
        assertTrue(mark("ja", "食べる", 0).isFailure)
        assertTrue(mark("ja", "食べる", 8).isFailure)
        assertEquals(0, server.putBodies.size)
        assertEquals(0, SlukaStore.summaryFor(ctx, "ja").tracked)
        assertTrue(mark("ja", "   ", 5).isSuccess)
        assertEquals(0, server.putBodies.size)
    }

    @Test
    fun `language parameter cannot escape the cache directory`() {
        connect()
        val weird = "../../outside"
        assertTrue(mark(weird, "食べる", 5).isSuccess)
        val files = ctx.filesDir.listFiles().orEmpty().map { it.name }.filter { it.startsWith("sluka_known_") }
        assertEquals(1, files.size)
        assertFalse(files.single().contains("/"))
        assertEquals(files.single(), "sluka_known_outside.json")
    }
}
