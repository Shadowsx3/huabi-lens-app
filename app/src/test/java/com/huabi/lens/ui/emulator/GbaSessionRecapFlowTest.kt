package com.huabi.lens.ui.emulator

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.session.GameSessionStore
import com.huabi.lens.ui.recap.RecapModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric regression test for the emulator -> shared session -> recap
 * flow: captures and word lookups from a Thai game screen open one session,
 * record the Thai words, and feed the recap model and post-session grading.
 */
@RunWith(RobolectricTestRunner::class)
class GbaSessionRecapFlowTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val minute = 60_000L
    private var now = 1_800_000_000_000L

    @Before
    fun setUp() {
        GameSessionStore.resetForTest(ctx)
        GameSessionStore.clearMemoryForTest()
        GameSessionStore.resetClockForTest()
        GameSessionStore.clock = { now }
    }

    @After
    fun tearDown() {
        GameSessionStore.resetForTest(ctx)
        GameSessionStore.clearMemoryForTest()
        GameSessionStore.resetClockForTest()
    }

    @Test
    fun thaiEmulatorCaptureAndLookupsFeedTheRecapAndAcceptGrades() {
        val captured = GameSessionStore.recordCapture(
            ctx,
            sourceLang = "th",
            targetLang = "en",
        )
        assertNotNull(captured)
        now += minute
        val lookedUp = GameSessionStore.recordLookup(
            ctx,
            word = "สวัสดี",
            reading = "",
            status = "NEW",
            sourceLang = "th",
            targetLang = "en",
        )
        assertEquals("gs1", lookedUp!!.id)
        now += minute
        GameSessionStore.recordLookup(
            ctx,
            word = "ครับ",
            reading = "",
            status = "LEARNING",
            sourceLang = "th",
            targetLang = "en",
        )
        // The same word looked up again only increments total lookups.
        GameSessionStore.recordLookup(
            ctx,
            word = "สวัสดี",
            reading = "",
            status = "LEARNING",
            sourceLang = "th",
            targetLang = "en",
        )
        now += minute
        val ended = GameSessionStore.endSession(ctx)
        assertNotNull(ended)
        val session = ended!!
        assertEquals(1, session.captureCount)
        assertEquals(3, session.lookupTotal)
        assertEquals(2, session.uniqueLookups)
        assertEquals("th", session.sourceLang)
        assertTrue(session.endedAtMs != null)

        val words = RecapModel.wordsToKeep(
            session,
            mapOf(
                "สวัสดี" to KnowledgeStatus.KNOWN,
                "ครับ" to KnowledgeStatus.LEARNING,
            ),
        )
        assertEquals(listOf("ครับ", "สวัสดี"), words.map { it.word })
        assertEquals(KnowledgeStatus.LEARNING, words[0].currentStatus)
        assertEquals(KnowledgeStatus.KNOWN, words[1].currentStatus)
        assertEquals(2, words[1].lookupCount)

        val graded = GameSessionStore.recordGrade(
            ctx,
            status = "KNOWN",
            word = "ครับ",
            sessionId = session.id,
        )
        assertNotNull(graded)
        assertEquals(1, graded!!.gradeTotal)
        val reloaded = GameSessionStore.session(ctx, session.id)
        assertNotNull(reloaded)
        assertEquals(1, reloaded!!.gradeTotal)

        // A later capture in another language starts a fresh session.
        now += minute
        val next = GameSessionStore.recordCapture(ctx, sourceLang = "ja", targetLang = "en")
        assertNotNull(next)
        val nextSession = next!!
        assertEquals("gs2", nextSession.id)
        assertEquals("ja", nextSession.sourceLang)
    }
}
