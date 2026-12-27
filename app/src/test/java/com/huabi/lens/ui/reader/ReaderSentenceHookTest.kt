package com.huabi.lens.ui.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.language.OfflineFallbackTranslators
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.translation.BackendId
import com.huabi.lens.translation.TranslationBackend
import com.huabi.lens.translation.TranslationBackendRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Offline reader hook: short-line pass, NMT cleanup, degenerate rejection. */
@RunWith(RobolectricTestRunner::class)
class ReaderSentenceHookTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private class FakeNmt(private val output: String) : TranslationBackend {
        override val id: BackendId = "fake-reader-nmt"
        override val displayName: String = "Fake NMT"
        override val priority: Int = 1
        override val requiresInternet: Boolean = false
        override val isDegradedFallback: Boolean = false
        override val usableAsOfflineFallback: Boolean = true
        override fun isUsable(source: String, target: String): Boolean = true
        override suspend fun translate(text: String, source: String, target: String): String = output
    }

    @After fun tearDown() {
        TranslationBackendRegistry.close()
    }

    /** Contains whitespace so the short-line dictionary pass is skipped and
     *  the fake offline NMT backend answers. */
    private val sentence = "ちょっと待って ください"

    @Test fun `nmt sentence output gets capitalization and ellipsis cleanup`() = runBlocking {
        TranslationBackendRegistry.init(listOf(FakeNmt("“wait a minute . . .")))
        val result = OfflineReaderSentenceTranslationHook.translate(
            ctx, sentence, "en", SourceLangId.JA,
        )
        assertEquals(
            ReaderSentenceTranslationResult.Text("“Wait a minute..."),
            result,
        )
    }

    @Test fun `degenerate nmt outputs become unavailable`() = runBlocking {
        for (bad in listOf("nyako!", "shhhhhhhhh")) {
            TranslationBackendRegistry.init(listOf(FakeNmt(bad)))
            val result = OfflineReaderSentenceTranslationHook.translate(
                ctx, sentence, "en", SourceLangId.JA,
            )
            assertEquals(ReaderSentenceTranslationResult.Unavailable, result)
        }
    }

    @Test fun `checked prompt beats nmt`() = runBlocking {
        TranslationBackendRegistry.init(listOf(FakeNmt("nyako!")))
        val result = OfflineReaderSentenceTranslationHook.translate(
            ctx, "おなまえをどうぞ！", "en", SourceLangId.JA,
        )
        assertEquals(
            ReaderSentenceTranslationResult.Text("Please enter your name!"),
            result,
        )
    }

    @Test fun `same-language and blank lines are unavailable`() = runBlocking {
        TranslationBackendRegistry.init(listOf(FakeNmt("should not be used")))
        assertEquals(
            ReaderSentenceTranslationResult.Unavailable,
            OfflineReaderSentenceTranslationHook.translate(ctx, sentence, "ja", SourceLangId.JA),
        )
        assertEquals(
            ReaderSentenceTranslationResult.Unavailable,
            OfflineReaderSentenceTranslationHook.translate(ctx, "   ", "en", SourceLangId.JA),
        )
        assertTrue(
            OfflineReaderSentenceTranslationHook.translate(ctx, "女孩", "zh-Hant", SourceLangId.ZH)
                is ReaderSentenceTranslationResult.Unavailable,
        )
    }

    @Test fun `sentence tier waterfall cleans nmt output while word tier stays verbatim`() = runBlocking {
        TranslationBackendRegistry.init(listOf(FakeNmt("wait a minute . . .")))
        val sentenceTranslator = OfflineFallbackTranslators.forSentencePair("ja", "en")!!
        assertEquals("Wait a minute...", sentenceTranslator.translate("ちょっと待って"))

        TranslationBackendRegistry.init(listOf(FakeNmt("lowercase gloss")))
        val wordTranslator = OfflineFallbackTranslators.forPair("ja", "en")!!
        assertEquals("lowercase gloss", wordTranslator.translate("おんなのこ"))

        TranslationBackendRegistry.init(listOf(FakeNmt("nyako!")))
        try {
            OfflineFallbackTranslators.forSentencePair("ja", "en")!!.translate("おんなのこ")
            fail("expected degenerate sentence output to be rejected")
        } catch (_: IllegalStateException) {
        }
    }
}
