package com.huabi.lens.ui.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.ui.SourceWordLookup
import com.huabi.lens.ui.WordDefinitionData
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReaderLookupSourceLanguageTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun resolvedWord(word: String, reading: String): SourceWordLookup.Resolved =
        SourceWordLookup.Resolved(
            word = word,
            reading = reading,
            surface = word,
            lookupForm = word,
            lookupReading = null,
            label = null,
            data = WordDefinitionData(
                word = word,
                reading = reading,
                senses = emptyList(),
                freqScore = 0,
                isCommon = false,
            ),
            entry = null,
            entries = emptyList(),
        )

    @Test
    fun mapperReceivesExplicitBookSourceLanguage() = runBlocking {
        val ctx = context()
        var seen: ReaderLookupMapper.LookupRequest? = null
        val token = TokenSpan(surface = "中文", lookupForm = "中文", reading = "zhōngwén")
        val span = ReaderWordSpan(
            start = 0,
            endExclusive = 2,
            surface = "中文",
            lookupForm = "中文",
            reading = "zhōngwén",
            token = token,
        )
        val model = ReaderLookupMapper.resolveWithLookup(
            appCtx = ctx,
            span = span,
            sentence = "这是中文书。",
            sourceLangId = SourceLangId.ZH,
        ) { request ->
            seen = request
            resolvedWord("中文", "zhōngwén")
        }
        val request = seen!!
        assertEquals(SourceLangId.ZH, request.sourceLangId)
        assertEquals("中文", request.lookupForm)
        assertEquals("中文", request.surface)
        assertEquals("这是中文书。".substring(0, 2), request.contextBefore)
        assertEquals("书。", request.contextAfter)
        assertEquals("中文", model.word)
        assertEquals("zhōngwén", model.reading)
        // A Chinese book gets Chinese sentence grammar (HSK), never a
        // Japanese fallback from the Japanese grammar database.
        assertTrue(model.sentenceGrammarLines.isNotEmpty())
        assertTrue(model.sentenceGrammarLines.all { it.contains("(HSK ") })
    }

    @Test
    fun mapperCarriesEachResolvedLanguageToTheLookupPipeline() = runBlocking {
        val ctx = context()
        val token = TokenSpan(surface = "書", lookupForm = "書", reading = "shū")
        val span = ReaderWordSpan(
            start = 0,
            endExclusive = 1,
            surface = "書",
            lookupForm = "書",
            reading = "shū",
            token = token,
        )
        val captured = ArrayList<SourceLangId?>()
        for (lang in ReaderBookLanguage.EXPLICIT_CHOICES) {
            ReaderLookupMapper.resolveWithLookup(
                appCtx = ctx,
                span = span,
                sentence = null,
                sourceLangId = lang,
            ) { request ->
                captured.add(request.sourceLangId)
                resolvedWord("書", "shū")
            }
        }
        assertEquals(ReaderBookLanguage.EXPLICIT_CHOICES, captured.toList())
    }
}
