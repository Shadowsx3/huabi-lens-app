package com.huabi.lens.language

import com.huabi.lens.model.DictionaryEntry
import com.huabi.lens.model.DictionaryResponse
import com.huabi.lens.model.Headword
import com.huabi.lens.model.Sense
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Thai-specific pins for [DefinitionResolver]: the source pack key is "th",
 * Tier 1 serves Thai target senses from the target-th pack, and Tier 2/3
 * fallbacks still translate headwords/definitions into Thai.
 */
class ThaiDefinitionResolverTest {

    private class FakeEngine(
        private val responses: Map<String, DictionaryResponse>,
    ) : SourceLanguageEngine {
        override val profile: SourceLanguageProfile = SourceLanguageProfiles[SourceLangId.TH]
        override suspend fun preload(): PreloadResult = PreloadResult.Success
        override suspend fun tokenize(text: String) = emptyList<TokenSpan>()
        override suspend fun lookup(word: String, reading: String?): DictionaryResponse? = responses[word]
        override fun close() {}
    }

    private class FakeTargetGlossDb(
        private val data: Map<String, List<TargetSense>>,
    ) : TargetGlossLookup {
        val queried = mutableListOf<String>()
        override fun lookup(sourceLang: String, written: String, reading: String?): List<TargetSense>? {
            queried.add("$sourceLang:$written")
            return data["$sourceLang:$written"]
        }
    }

    private class FakeTranslator(private val prefix: String) : WordTranslator {
        val calls = mutableListOf<String>()
        override suspend fun translate(text: String): String {
            calls.add(text)
            return "$prefix$text"
        }
    }

    private fun response(vararg entries: DictionaryEntry) = DictionaryResponse(entries.toList())

    private fun entry(slug: String, vararg definitions: String) = DictionaryEntry(
        slug = slug,
        isCommon = null,
        tags = emptyList(),
        jlpt = emptyList(),
        headwords = listOf(Headword(slug, null)),
        senses = definitions.map {
            Sense(
                targetDefinitions = listOf(it),
                partsOfSpeech = emptyList(),
                tags = emptyList(),
                restrictions = emptyList(),
                info = emptyList(),
            )
        },
        freqScore = 0,
    )

    @Test fun `tier 1 serves thai target senses with the th source pack key`() = runBlocking {
        val resp = response(entry("สวัสดี", "a greeting"))
        val db = FakeTargetGlossDb(
            mapOf("th:สวัสดี" to listOf(TargetSense(0, emptyList(), listOf("คำทักทาย"), "wiktionary"))),
        )
        val resolver = DefinitionResolver(
            FakeEngine(mapOf("สวัสดี" to resp)), db, null, "th",
        )

        val result = resolver.lookup("สวัสดี", null)

        assertTrue(result is DefinitionResult.Native)
        val native = result as DefinitionResult.Native
        assertEquals(listOf("คำทักทาย"), native.targetSenses.single().glosses)
        assertEquals(listOf("th:สวัสดี"), db.queried)
        assertFalse(resolver.needsMachineTranslation(resp, "สวัสดี", null))
    }

    @Test fun `tier 2 and tier 3 translate into thai when no native gloss exists`() = runBlocking {
        val resp = response(entry("ขอบคุณ", "to thank", "thanks"))
        val headword = FakeTranslator("TH:")
        val definitions = FakeTranslator("DEF:")
        val resolver = DefinitionResolver(
            FakeEngine(mapOf("ขอบคุณ" to resp)),
            FakeTargetGlossDb(emptyMap()),
            headword,
            "th",
            definitions,
        )

        val result = resolver.lookup("ขอบคุณ", null)

        assertTrue(result is DefinitionResult.MachineTranslated)
        val mt = result as DefinitionResult.MachineTranslated
        assertEquals("TH:ขอบคุณ", mt.translatedHeadword)
        assertEquals(listOf("DEF:to thank", "DEF:thanks"), mt.translatedDefinitions)
    }
}
