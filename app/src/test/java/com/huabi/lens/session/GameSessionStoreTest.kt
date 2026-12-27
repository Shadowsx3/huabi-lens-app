package com.huabi.lens.session

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
 * Robolectric persistence tests for [GameSessionStore]: atomic file layout,
 * process-death round trip without double counting, idle close event once,
 * tolerant parsing and the bounded history cap.
 */
@RunWith(RobolectricTestRunner::class)
class GameSessionStoreTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext<Context>()
    private val minute = 60_000L
    private val start = 1_800_000_000_000L
    private var now = start

    @Before
    fun setUp() {
        GameSessionStore.resetForTest(ctx)
        GameSessionStore.clearMemoryForTest()
        GameSessionStore.resetClockForTest()
        now = start
        GameSessionStore.clock = { now }
    }

    @After
    fun tearDown() {
        GameSessionStore.resetForTest(ctx)
        GameSessionStore.clearMemoryForTest()
        GameSessionStore.resetClockForTest()
    }

    @Test
    fun activeSessionPersistsAcrossProcessDeathWithoutDoubleCounting() {
        val first = GameSessionStore.recordLookup(
            ctx, "猫", reading = "ねこ", status = "NEW", sourceLang = "ja", targetLang = "en",
        )!!
        val file = GameSessionStore.fileFor(ctx)
        assertTrue(file.isFile)
        assertEquals(File(ctx.filesDir, "game_sessions/sessions.json").absolutePath, file.absolutePath)
        // Atomic temp + rename leaves no temp file behind.
        assertEquals(listOf("sessions.json"), file.parentFile!!.list()!!.sorted())

        now = start + 2 * minute
        GameSessionStore.recordCapture(ctx, sourceLang = "ja", targetLang = "en")
        GameSessionStore.recordLookup(ctx, "猫", reading = "ねこ", status = "LEARNING", sourceLang = "ja", targetLang = "en")
        GameSessionStore.recordLookup(ctx, "犬", reading = "いぬ", sourceLang = "ja", targetLang = "en")
        assertEquals("gs1", first.id)

        // Simulated process death: drop all in-memory state and reload from disk.
        GameSessionStore.clearMemoryForTest()
        now = start + 6 * minute
        val resumed = GameSessionStore.recordLookup(ctx, "鳥", reading = "とり", sourceLang = "ja", targetLang = "en")!!
        assertEquals("gs1", resumed.id)
        assertEquals(4, resumed.lookupTotal)
        assertEquals(3, resumed.uniqueLookups)
        assertEquals(1, resumed.captureCount)
        assertTrue(resumed.isActive)
        assertEquals(start, resumed.startedAtMs)
        assertEquals(start + 6 * minute, resumed.lastActivityAtMs)
        assertTrue(GameSessionStore.recentSessions(ctx).isEmpty())

        val root = JSONObject(file.readText(Charsets.UTF_8))
        assertEquals(GameSessionStore.FORMAT, root.getString("format"))
        assertEquals(GameSessionStore.VERSION, root.getInt("version"))
        assertEquals("gs1", root.getJSONObject("active").getString("id"))
        assertEquals(0, root.getJSONArray("sessions").length())

        val ended = GameSessionStore.endSession(ctx, nowMs = start + 10 * minute)!!
        assertEquals("gs1", ended.id)
        assertEquals(start + 10 * minute, ended.endedAtMs)
        assertEquals(10 * minute, ended.durationMs)
        GameSessionStore.clearMemoryForTest()
        val reloaded = GameSessionStore.activeOrLastSession(ctx)!!
        assertEquals("gs1", reloaded.id)
        assertFalse(reloaded.isActive)
        assertEquals(start + 10 * minute, reloaded.endedAtMs)
        assertEquals(4, reloaded.lookupTotal)
        assertEquals(3, reloaded.uniqueLookups)
        assertEquals(mapOf("猫" to 2, "犬" to 1, "鳥" to 1), reloaded.lookups.associate { it.word to it.count })
        assertEquals("とり", reloaded.lookupFor("鳥")!!.reading)
        assertEquals("LEARNING", reloaded.lookupFor("猫")!!.status)
        assertNull(GameSessionStore.activeSession(ctx))
    }

    @Test
    fun idleClosePersistsAndBumpsRevisionOnce() {
        now = start
        val revBefore = GameSessionStore.revision.value
        GameSessionStore.recordLookup(ctx, "猫", sourceLang = "ja", targetLang = "en")
        val revAfterLookup = GameSessionStore.revision.value
        assertEquals(revBefore + 1L, revAfterLookup)

        // 21 minutes later the next read closes the session at its last activity.
        now = start + 21 * minute
        val closed = GameSessionStore.activeOrLastSession(ctx)!!
        assertEquals("gs1", closed.id)
        assertEquals(start, closed.endedAtMs)
        assertFalse(closed.isActive)
        val revAfterIdle = GameSessionStore.revision.value
        assertEquals(revAfterLookup + 1L, revAfterIdle)

        // Fires once: repeated reads do not bump the revision again.
        assertEquals("gs1", GameSessionStore.activeOrLastSession(ctx)!!.id)
        assertNull(GameSessionStore.activeSession(ctx))
        assertEquals(revAfterIdle, GameSessionStore.revision.value)

        // Persisted as finished; reloading does not fire again.
        GameSessionStore.clearMemoryForTest()
        val reloaded = GameSessionStore.activeOrLastSession(ctx)!!
        assertFalse(reloaded.isActive)
        assertEquals(start, reloaded.endedAtMs)
        assertEquals(revAfterIdle, GameSessionStore.revision.value)

        // The next event opens a new session.
        now = start + 22 * minute
        val next = GameSessionStore.recordLookup(ctx, "犬", sourceLang = "ja", targetLang = "en")!!
        assertEquals("gs2", next.id)
        assertEquals(1, next.lookupTotal)
        assertEquals(listOf("gs1"), GameSessionStore.recentSessions(ctx).map { it.id })
        assertEquals(revAfterIdle + 1L, GameSessionStore.revision.value)
    }

    @Test
    fun corruptFileIsToleratedAndNextEventStartsClean() {
        val file = GameSessionStore.fileFor(ctx)
        file.parentFile!!.mkdirs()
        file.writeText("{ not valid json", Charsets.UTF_8)
        assertNull(GameSessionStore.activeOrLastSession(ctx))
        assertNull(GameSessionStore.activeSession(ctx))
        assertTrue(GameSessionStore.recentSessions(ctx).isEmpty())

        val opened = GameSessionStore.recordLookup(ctx, "猫", sourceLang = "ja", targetLang = "en")!!
        assertEquals("gs1", opened.id)
        assertEquals(1, opened.lookupTotal)
        // The garbage was replaced by a valid document.
        assertEquals("gs1", JSONObject(file.readText(Charsets.UTF_8)).getJSONObject("active").getString("id"))
        assertEquals(listOf("sessions.json"), file.parentFile!!.list()!!.sorted())
    }

    @Test
    fun partialAndLegacyJsonIsNormalisedOnLoad() {
        val file = GameSessionStore.fileFor(ctx)
        file.parentFile!!.mkdirs()
        file.writeText(
            """
            {
              "sessions": [
                {"id": "gs7", "startedAtMs": 1000, "endedAtMs": 900, "captureCount": -4,
                 "lookups": [{"word": " 猫 ", "count": 3}, {"word": "猫", "count": 9}, {"word": ""}],
                 "grades": {"known": 2, "bogus": 5}},
                {"id": ""},
                {"id": "gs5", "startedAtMs": 500, "endedAtMs": 600},
                "not an object"
              ],
              "active": {"id": "gs9", "startedAtMs": 5000, "sourceLang": "zh_CN", "targetLang": "EN"},
              "nextSeq": 2
            }
            """.trimIndent(),
            Charsets.UTF_8,
        )
        GameSessionStore.clearMemoryForTest()

        val active = GameSessionStore.activeSession(ctx, nowMs = 5000)!!
        assertEquals("gs9", active.id)
        assertEquals("zh-cn", active.sourceLang)
        assertEquals("en", active.targetLang)
        assertEquals(0, active.lookupTotal)
        assertEquals(5000L, active.startedAtMs)

        GameSessionStore.clearMemoryForTest()
        val completed = GameSessionStore.recentSessions(ctx, 10, nowMs = 5000)
        assertEquals(listOf("gs7", "gs5"), completed.map { it.id })
        val gs7 = completed.first()
        assertEquals(1000L, gs7.startedAtMs)
        assertEquals(1000L, gs7.endedAtMs) // clamped to at least startedAtMs
        assertEquals(0, gs7.captureCount) // negative count clamped
        assertEquals(1, gs7.lookups.size) // duplicate/blank words dropped
        assertEquals("猫", gs7.lookups.single().word)
        assertEquals(3, gs7.lookups.single().count)
        assertEquals("NEW", gs7.lookups.single().status) // missing status defaults to NEW
        assertEquals(3, gs7.lookupTotal) // derived from lookups when missing
        assertEquals(mapOf("KNOWN" to 2), gs7.grades) // unknown grade keys dropped

        // nextSeq resumes above the largest stored id, not the stale nextSeq.
        GameSessionStore.endSession(ctx, nowMs = 6000)
        val next = GameSessionStore.recordLookup(ctx, "犬", nowMs = 7000)!!
        assertEquals("gs10", next.id)
    }

    @Test
    fun anActiveSlotWithAnEndTimeIsTreatedAsFinished() {
        val file = GameSessionStore.fileFor(ctx)
        file.parentFile!!.mkdirs()
        file.writeText(
            """{"active": {"id": "gs4", "startedAtMs": 1000, "endedAtMs": 2000}, "sessions": [], "nextSeq": 5}""",
            Charsets.UTF_8,
        )
        GameSessionStore.clearMemoryForTest()
        assertNull(GameSessionStore.activeSession(ctx, nowMs = 3000))
        val last = GameSessionStore.activeOrLastSession(ctx, nowMs = 3000)!!
        assertEquals("gs4", last.id)
        assertFalse(last.isActive)
        assertEquals(2000L, last.endedAtMs)
        // Next id continues from max(stored nextSeq, largest id + 1).
        assertEquals("gs5", GameSessionStore.recordLookup(ctx, "猫", nowMs = 3000)!!.id)
    }

    @Test
    fun historyCapPersistsAcrossReload() {
        GameSessionStore.maxSessions = 3
        for (i in 0 until 5) {
            val at = start + i * 30 * minute
            GameSessionStore.recordLookup(ctx, "語$i", sourceLang = "ja", targetLang = "en", nowMs = at)
            GameSessionStore.endSession(ctx, nowMs = at + minute)
        }
        GameSessionStore.clearMemoryForTest()
        val recent = GameSessionStore.recentSessions(ctx, 10, nowMs = start + 200 * minute)
        assertEquals(listOf("gs5", "gs4", "gs3"), recent.map { it.id })
        assertEquals("gs5", GameSessionStore.activeOrLastSession(ctx, nowMs = start + 200 * minute)!!.id)
        val arr = JSONObject(GameSessionStore.fileFor(ctx).readText(Charsets.UTF_8)).getJSONArray("sessions")
        assertEquals(3, arr.length())
    }

    @Test
    fun gradesRecapSeenAndLanguageSplitPersist() {
        now = start
        GameSessionStore.recordLookup(ctx, "猫", reading = "ねこ", status = "NEW", sourceLang = "ja", targetLang = "en")
        val graded = GameSessionStore.recordGrade(ctx, "LEARNING", word = "猫", sessionId = "gs1", nowMs = start + minute)!!
        assertEquals("gs1", graded.id)
        assertEquals(mapOf("LEARNING" to 1), graded.grades)

        // Language switch: the Japanese session closes and a Chinese one opens.
        now = start + 2 * minute
        val switched = GameSessionStore.recordLookup(ctx, "猫", sourceLang = "zh", targetLang = "en")!!
        assertEquals("gs2", switched.id)
        assertEquals("zh", switched.sourceLang)
        assertEquals(1, switched.lookupTotal)

        now = start + 3 * minute
        val ended = GameSessionStore.endSession(ctx)!!
        assertEquals("gs2", ended.id)
        val seen = GameSessionStore.markRecapSeen(ctx, "gs1", nowMs = start + 4 * minute)!!
        assertEquals(start + 4 * minute, seen.recapSeenAtMs)

        GameSessionStore.clearMemoryForTest()
        val recent = GameSessionStore.recentSessions(ctx, 10, nowMs = start + 5 * minute)
        assertEquals(listOf("gs2", "gs1"), recent.map { it.id })
        val gs1 = recent.last()
        assertEquals(mapOf("LEARNING" to 1), gs1.grades)
        assertEquals("LEARNING", gs1.lookupFor("猫")!!.status)
        assertEquals(start + 4 * minute, gs1.recapSeenAtMs)
        assertNull(recent.first().recapSeenAtMs)
        assertEquals("zh", recent.first().sourceLang)
        assertEquals(3L, JSONObject(GameSessionStore.fileFor(ctx).readText(Charsets.UTF_8)).getLong("nextSeq"))
    }

    @Test
    fun emptyStoreQueriesAreSafeAndDoNotCreateAFile() {
        assertNull(GameSessionStore.activeSession(ctx))
        assertNull(GameSessionStore.activeOrLastSession(ctx))
        assertNull(GameSessionStore.endSession(ctx))
        assertNull(GameSessionStore.markRecapSeen(ctx))
        assertNull(GameSessionStore.recordGrade(ctx, "KNOWN"))
        assertNull(GameSessionStore.recordLookup(ctx, "  "))
        assertNull(GameSessionStore.recordGrade(ctx, "BOGUS"))
        assertTrue(GameSessionStore.recentSessions(ctx).isEmpty())
        assertNull(GameSessionStore.session(ctx, "gs1"))
        assertFalse(GameSessionStore.fileFor(ctx).exists())
    }
}
