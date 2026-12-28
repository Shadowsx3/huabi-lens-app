package com.huabi.lens.ui.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.language.SourceLangId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReaderSentenceEditorTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private class RecordingHook(
        private val result: ReaderSentenceTranslationResult,
    ) : ReaderSentenceTranslationHook {
        val sentences = mutableListOf<String>()
        override suspend fun translate(
            ctx: Context,
            sentence: String,
            targetLang: String,
        ): ReaderSentenceTranslationResult {
            sentences += sentence
            return result
        }
    }

    private fun model(sentence: String? = "古い文。", context: String? = "古い文。次の文。") =
        ReaderLookupModels.buildModel(
            word = "言葉",
            reading = "ことば",
            senses = listOf(ReaderSenseLine("Noun", "word")),
            sentence = sentence,
            sentenceContext = context,
            sentenceTranslation = "Old sentence.",
        )

    @Test
    fun `begin edit clears the old translation and marks loading`() {
        val edited = beginSentenceEdit(model(), "  新しい文。  ")
        assertEquals("新しい文。", edited.sentence)
        assertNull(edited.sentenceTranslation)
        assertTrue(edited.sentenceTranslationLoading)
        assertFalse(edited.sentenceTranslationUnavailable)
        assertTrue(edited.sentenceGrammarLines.isEmpty())
        assertEquals("古い文。次の文。", edited.sentenceContext)
    }

    @Test
    fun `finish edit translates the edited sentence and updates grammar`() = runBlocking {
        val hook = RecordingHook(ReaderSentenceTranslationResult.Text("New sentence."))
        val edited = beginSentenceEdit(model(), "古い文。次の文。")
        val done = finishSentenceEdit(
            appCtx = ctx,
            model = edited,
            newSentence = "古い文。次の文。",
            sentenceHook = hook,
            targetLang = "en",
            effectiveLangId = SourceLangId.JA,
        )
        assertEquals(listOf("古い文。次の文。"), hook.sentences)
        assertEquals("New sentence.", done.sentenceTranslation)
        assertFalse(done.sentenceTranslationLoading)
        assertFalse(done.sentenceTranslationUnavailable)
        assertEquals("古い文。次の文。", done.sentence)
        // Existing word senses survive a sentence edit.
        assertEquals("word", done.senses.first().definition)
    }

    private class LanguageRecordingHook : ReaderSentenceTranslationHook {
        val calls = mutableListOf<Pair<String, SourceLangId?>>()

        override suspend fun translate(
            ctx: Context,
            sentence: String,
            targetLang: String,
        ): ReaderSentenceTranslationResult = ReaderSentenceTranslationResult.Unavailable

        override suspend fun translate(
            ctx: Context,
            sentence: String,
            targetLang: String,
            sourceLangId: SourceLangId?,
        ): ReaderSentenceTranslationResult {
            calls += sentence to sourceLangId
            return ReaderSentenceTranslationResult.Text("Hello.")
        }
    }

    @Test
    fun `thai sentence edit routes to thai translation and skips japanese grammar`() = runBlocking {
        val hook = LanguageRecordingHook()
        val thai = "สวัสดีครับ.ผมชื่อสมชาย."
        val edited = beginSentenceEdit(model(sentence = "สวัสดีครับ."), thai)
        val done = finishSentenceEdit(
            appCtx = ctx,
            model = edited,
            newSentence = thai,
            sentenceHook = hook,
            targetLang = "en",
            effectiveLangId = SourceLangId.TH,
        )
        assertEquals(thai, hook.calls.single().first)
        // Thai text always uses the Thai translator even if the book metadata
        // language was different.
        assertEquals(SourceLangId.TH, hook.calls.single().second)
        assertEquals("Hello.", done.sentenceTranslation)
        assertFalse(done.sentenceTranslationLoading)
        assertTrue(done.sentenceGrammarLines.isEmpty())
    }

    @Test
    fun `finish edit handles unavailable translation without losing the sentence`() = runBlocking {
        val hook = RecordingHook(ReaderSentenceTranslationResult.Unavailable)
        val edited = beginSentenceEdit(model(), "短く。")
        val done = finishSentenceEdit(
            appCtx = ctx,
            model = edited,
            newSentence = "短く。",
            sentenceHook = hook,
            targetLang = "en",
            effectiveLangId = SourceLangId.JA,
        )
        assertEquals("短く。", done.sentence)
        assertNull(done.sentenceTranslation)
        assertTrue(done.sentenceTranslationUnavailable)
        assertFalse(done.sentenceTranslationLoading)
    }
}
