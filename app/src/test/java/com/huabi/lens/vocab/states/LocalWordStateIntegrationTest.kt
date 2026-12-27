package com.huabi.lens.vocab.states

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.WordKnowledgeStore
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
class LocalWordStateIntegrationTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Before fun setUp() {
        WordKnowledgeStore.resetForTest(ctx)
        LocalWordStateSignals.resetForTest()
    }

    @After fun tearDown() {
        WordKnowledgeStore.resetForTest(ctx)
        LocalWordStateSignals.resetForTest()
    }

    @Test fun `local grade persists and drives resolution tone and hide without Sluka`() {
        WordStateActions.grade(ctx, "ja-JP", "食べる", KnowledgeStatus.KNOWN, reading = "たべる", atMs = 100L)
        assertEquals(KnowledgeStatus.KNOWN, WordStateActions.statusOf(ctx, "ja-JP", "食べる"))
        assertEquals(KnowledgeStatus.KNOWN, WordStateActions.statusOf(ctx, "ja", "食べた", "食べる"))
        assertEquals("たべる", WordStateActions.entryOf(ctx, "ja", "食べる")?.reading)

        // Simulated process restart: the store reloads from disk.
        WordKnowledgeStore.clearMemoryForTest()
        assertEquals(KnowledgeStatus.KNOWN, WordStateActions.statusOf(ctx, "ja", "食べる"))
        val map = WordKnowledgeStore.statusMap(ctx, "ja")
        assertEquals(LocalWordStates.WordBoxTone.KNOWN, LocalWordStates.toneFor(LocalWordStates.statusFor(map, "食べる")))
        assertTrue(LocalWordStates.shouldHide(LocalWordStates.statusFor(map, "食べる"), 0, hideKnown = true))
    }

    @Test fun `undo removes a new entry and restores the previous grade with its reading`() {
        val beforeFirst = WordStateActions.grade(ctx, "ja", "走る", KnowledgeStatus.LEARNING, reading = "はしる", atMs = 10L)
        assertNull(beforeFirst)
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "走る"))

        WordStateActions.undo(ctx, "ja", "走る", beforeFirst)
        assertNull("a new entry is removed", WordKnowledgeStore.entry(ctx, "ja", "走る"))

        WordStateActions.grade(ctx, "ja", "走る", KnowledgeStatus.LEARNING, reading = "はしる", atMs = 20L)
        val beforeKnown = WordStateActions.grade(ctx, "ja", "走る", KnowledgeStatus.KNOWN, atMs = 30L)
        assertEquals(KnowledgeStatus.LEARNING, beforeKnown?.status)
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "走る"))

        WordStateActions.undo(ctx, "ja", "走る", beforeKnown)
        val restored = WordKnowledgeStore.entry(ctx, "ja", "走る")
        assertNotNull(restored)
        assertEquals(KnowledgeStatus.LEARNING, restored!!.status)
        assertEquals("はしる", restored.reading)
    }

    @Test fun `mark seen counts encounters and bumps the signal only when the state changes`() {
        val base = LocalWordStateSignals.revision
        WordStateActions.markSeen(ctx, "ja", "食べる", "たべる")
        val enc1 = WordKnowledgeStore.entry(ctx, "ja", "食べる")!!
        assertEquals(1, enc1.encounters)
        assertEquals(KnowledgeStatus.NEW, enc1.status)
        assertEquals("no state change yet", base, LocalWordStateSignals.revision)

        WordStateActions.markSeen(ctx, "ja", "食べる")
        WordStateActions.markSeen(ctx, "ja", "食べる")
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "食べる"))
        assertEquals("promotion bumps", base + 1, LocalWordStateSignals.revision)

        WordStateActions.grade(ctx, "ja", "食べる", KnowledgeStatus.IGNORED)
        assertEquals(base + 2, LocalWordStateSignals.revision)
        assertEquals(KnowledgeStatus.IGNORED, WordStateActions.markSeen(ctx, "ja", "食べる"))
        assertEquals("ignored is never upgraded by encounters", base + 2, LocalWordStateSignals.revision)
    }

    @Test fun `Sluka merge keeps stronger ranks and never downgrades local states`() {
        WordKnowledgeStore.setStatus(ctx, "ja", "走る", KnowledgeStatus.LEARNING, reading = "はしる", atMs = 10L)
        WordKnowledgeStore.setStatus(ctx, "ja", "高い", KnowledgeStatus.IGNORED, reading = "たかい", atMs = 10L)
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "走る"))

        val changed = WordKnowledgeStore.mergeSlukaWords(
            ctx, "ja",
            mapOf("走る" to 5, "高い" to 5),
            mapOf("走る" to 20L, "高い" to 20L),
        )
        assertTrue(changed >= 1)
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "走る"))
        assertEquals("local ignored stays ignored", KnowledgeStatus.IGNORED, WordKnowledgeStore.status(ctx, "ja", "高い"))
        assertEquals("reading survives import", "はしる", WordKnowledgeStore.entry(ctx, "ja", "走る")?.reading)

        // A later weaker Sluka grade does not undo the local known grade.
        WordKnowledgeStore.mergeSlukaWords(ctx, "ja", mapOf("走る" to 1), mapOf("走る" to 999L))
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "走る"))

        // The reverse direction never downgrades either: local stronger wins.
        WordStateActions.grade(ctx, "ja", "本", KnowledgeStatus.IGNORED, atMs = 5L)
        WordKnowledgeStore.mergeSlukaWords(ctx, "ja", mapOf("本" to 1), mapOf("本" to 500L))
        assertEquals(KnowledgeStatus.IGNORED, WordKnowledgeStore.status(ctx, "ja", "本"))
    }

    @Test fun `mirror to Sluka is a no-op when not connected and never fails the local grade`() = runBlocking {
        WordStateActions.grade(ctx, "ja", "食べる", KnowledgeStatus.KNOWN, reading = "たべる")
        val result = WordStateActions.mirrorIfConnected(ctx, "ja", "食べる")
        assertNull("disconnected Sluka does nothing", result)
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "食べる"))
        assertFalse(WordKnowledgeStore.fileFor(ctx).readText().isEmpty())
    }
}
