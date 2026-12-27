package com.huabi.lens.reader.study

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.sluka.SlukaStore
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
class ReaderStudyBridgeTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        WordKnowledgeStore.resetForTest(ctx)
    }

    @After
    fun tearDown() {
        WordKnowledgeStore.resetForTest(ctx)
    }

    @Test
    fun slukaLanguageMirrorsSlukaStoreLanguageKeys() {
        assertEquals("ja", ReaderStudyBridge.slukaLanguage("ja"))
        assertEquals("ja", ReaderStudyBridge.slukaLanguage("ja-JP"))
        assertEquals("zh", ReaderStudyBridge.slukaLanguage("zh-Hant"))
        assertEquals("zh", ReaderStudyBridge.slukaLanguage("zh_CN"))
        assertEquals("en", ReaderStudyBridge.slukaLanguage("en-US"))
        assertEquals("es", ReaderStudyBridge.slukaLanguage("es"))
        assertEquals(SlukaStore.langFor("ja-JP"), ReaderStudyBridge.slukaLanguage("ja-JP"))
    }

    @Test
    fun localSlukaStatusCodesMatchSlukaStoreConstants() {
        assertEquals(SlukaStore.STATUS_NEW, KnowledgeStatus.NEW.slukaStatus)
        assertEquals(SlukaStore.STATUS_L1, KnowledgeStatus.LEARNING.slukaStatus)
        assertEquals(SlukaStore.STATUS_L3, KnowledgeStatus.REVIEWING.slukaStatus)
        assertEquals(SlukaStore.STATUS_KNOWN, KnowledgeStatus.KNOWN.slukaStatus)
        assertEquals(SlukaStore.STATUS_IGNORED, KnowledgeStatus.IGNORED.slukaStatus)

        assertEquals(KnowledgeStatus.NEW, KnowledgeStatus.fromSluka(SlukaStore.STATUS_NEW))
        assertEquals(KnowledgeStatus.LEARNING, KnowledgeStatus.fromSluka(SlukaStore.STATUS_L1))
        assertEquals(KnowledgeStatus.LEARNING, KnowledgeStatus.fromSluka(SlukaStore.STATUS_L2))
        assertEquals(KnowledgeStatus.REVIEWING, KnowledgeStatus.fromSluka(SlukaStore.STATUS_L3))
        assertEquals(KnowledgeStatus.REVIEWING, KnowledgeStatus.fromSluka(SlukaStore.STATUS_L4))
        assertEquals(KnowledgeStatus.KNOWN, KnowledgeStatus.fromSluka(SlukaStore.STATUS_KNOWN))
        assertEquals(KnowledgeStatus.IGNORED, KnowledgeStatus.fromSluka(SlukaStore.STATUS_IGNORED))
        assertEquals(KnowledgeStatus.KNOWN, KnowledgeStatus.fromSluka(SlukaStore.STATUS_LINKED))
    }

    @Test
    fun disconnectedSlukaIsANoOpAndNeverBlocksLocalState() = runBlocking {
        assertFalse(ReaderStudyBridge.isSlukaConnected(ctx))
        assertNull(ReaderStudyBridge.mirrorLookupToSluka(ctx, "ja", "食べる"))

        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.LEARNING, reading = "たべる", atMs = 10L)
        WordKnowledgeStore.setStatus(ctx, "ja", "走る", KnowledgeStatus.KNOWN, atMs = 20L)
        val pushed = ReaderStudyBridge.pushToSluka(ctx, "ja")
        assertTrue(pushed.isSuccess)
        assertEquals(0, pushed.getOrNull())

        // Local state is untouched by the skipped push.
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "食べる"))
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "走る"))
        assertEquals(mapOf("食べる" to 1, "走る" to 5), WordKnowledgeStore.toSlukaWordMap(ctx, "ja"))
    }

    @Test
    fun mirrorLookupSkipsWhenDisconnectedAndImportHandlesMissingSnapshot() = runBlocking {
        // Not connected: null result signals "skipped", nothing else happens.
        assertNull(ReaderStudyBridge.mirrorLookupToSluka(ctx, "ja", "   "))
        assertEquals(0, ReaderStudyBridge.importFromSluka(ctx, "ja", emptyList()))

        // A language with no Sluka snapshot file has no grades to import.
        assertEquals(0, ReaderStudyBridge.importFromSluka(ctx, "xx-test", listOf("食べる", "走る")))
        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.status(ctx, "xx-test", "食べる"))
        assertEquals(0, WordKnowledgeStore.summary(ctx, "xx-test").total)
    }

    @Test
    fun pushToSlukaReturnsZeroForEmptyLocalMapWhenConnectedRuleIsSkipped() = runBlocking {
        // onlyIfConnected = false with no local grades returns early before any network call.
        val result = ReaderStudyBridge.pushToSluka(ctx, "ja", onlyIfConnected = false)
        assertTrue(result.isSuccess)
        assertEquals(0, result.getOrNull())
        assertNotNull(WordKnowledgeStore.summary(ctx, "ja"))
    }
}
