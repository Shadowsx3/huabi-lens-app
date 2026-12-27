package com.huabi.lens.dictionary

import com.huabi.lens.dictionary.deinflect.JapaneseDeinflector
import com.huabi.lens.dictionary.jiten.JitenDeconjugator
import com.huabi.lens.dictionary.jiten.katakanaToHiragana
import com.huabi.lens.language.DefinitionResolver
import com.huabi.lens.language.DefinitionResult
import com.huabi.lens.language.InflectionTag
import com.huabi.lens.language.PreloadResult
import com.huabi.lens.language.SourceLanguageEngine
import com.huabi.lens.language.SourceLanguageProfile
import com.huabi.lens.language.SourceLanguageProfiles
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.TargetGlossLookup
import com.huabi.lens.language.TargetSense
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.model.DictionaryEntry
import com.huabi.lens.model.DictionaryResponse
import com.huabi.lens.model.Headword
import com.huabi.lens.model.Sense
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure regression tests for deinflection kana variants, local べし
 * extensions, inflection auxiliary aliases and [DefinitionResolver]'s native
 * gloss reading fallback.
 */
class DictionaryCoreHardeningTest {

    // ── Kana normalization ─────────────────────────────────────────────

    @Test fun `half-width katakana is widened before kana conversion`() {
        assertEquals("こんにちは", Deinflector.katakanaToHiragana("ｺﾝﾆﾁﾊ"))
        assertEquals("がぎぐげご", Deinflector.katakanaToHiragana("ｶﾞｷﾞｸﾞｹﾞｺﾞ"))
        assertEquals("ぱぴぷぺぽ", Deinflector.katakanaToHiragana("ﾊﾟﾋﾟﾌﾟﾍﾟﾎﾟ"))
        assertEquals("こーひー", Deinflector.katakanaToHiragana("ｺｰﾋｰ"))
        assertEquals("こんにちは", Deinflector.katakanaToHiragana("コンニチハ"))
        assertEquals("こんにちは", katakanaToHiragana("ｺﾝﾆﾁﾊ"))
        assertEquals("たべている", JitenDeconjugator.katakanaToHiragana("タベテイル"))
    }

    @Test fun `hiragana and katakana folds compose marks and iteration marks`() {
        assertEquals("コンピュータ", Deinflector.hiraganaToKatakana("こんぴゅーた"))
        assertEquals("コン", Deinflector.hiraganaToKatakana("ｺﾝ"))
        assertEquals("が", Deinflector.katakanaToHiragana("カ\u3099"))
        assertEquals("が", Deinflector.katakanaToHiragana("\u304B\u3099"))
        assertEquals("ゝゞ", Deinflector.katakanaToHiragana("ヽヾ"))
        assertEquals("ヽヾ", Deinflector.hiraganaToKatakana("ゝゞ"))
        assertEquals("コンニチハ", Deinflector.normalizeJapaneseQuery("ｺﾝﾆﾁﾊ"))
        assertEquals("コンピュータ", Deinflector.normalizeJapaneseQuery("ｺﾝﾋﾟｭｰﾀ"))
        assertEquals("が", Deinflector.normalizeJapaneseQuery("\u304B\u3099"))
    }

    // ── Local べし forms ───────────────────────────────────────────────

    private fun candidateTexts(word: String): Set<String> =
        JapaneseDeinflector.candidates(word).mapTo(HashSet()) { it.text }

    @Test fun `classical beshi covers su and zaru forms`() {
        assertTrue("する" in candidateTexts("すべからず"))
        assertTrue("する" in candidateTexts("すべからぬ"))
        assertTrue("する" in candidateTexts("すべからざる"))
        assertTrue("行く" in candidateTexts("行くべからざる"))
        assertTrue("行く" in candidateTexts("行くべからぬ"))
    }

    // ── Inflection analyzer auxiliary aliases ──────────────────────────

    private fun tok(
        surface: String,
        category: JaCategory,
        dictionaryForm: String = surface,
        normalizedForm: String = dictionaryForm,
        inflectionForm: String? = null,
        conjugationType: String? = null,
        conj: Boolean = false,
        aux: Boolean = false,
        auxStem: Boolean = false,
    ) = JaToken(
        surface = surface, begin = 0, end = surface.length, category = category,
        dictionaryForm = dictionaryForm, normalizedForm = normalizedForm, reading = null,
        isOov = false, inflectionForm = inflectionForm, isConjunctiveParticle = conj,
        conjugationType = conjugationType, isAuxiliaryCapable = aux, isAuxiliaryStem = auxStem,
    )

    @Test fun `auxiliary verb tags accept kana normalized forms too`() {
        val te = tok("て", JaCategory.PARTICLE, conj = true)
        val iru = tok("いる", JaCategory.VERB, "いる", "いる", "終止形-一般", "上一段-ア行", aux = true)
        assertEquals(
            listOf(InflectionTag.TE, InflectionTag.IRU),
            JapaneseInflectionAnalyzer.analyze(
                tok("食べ", JaCategory.VERB, "食べる", "食べる", "連用形-一般", "下一段-バ行"),
                listOf(te, iru),
            ),
        )
        val shimau = tok("しまう", JaCategory.VERB, "しまう", "しまう", "終止形-一般", "五段-ワア行", aux = true)
        assertEquals(
            listOf(InflectionTag.TE, InflectionTag.SHIMAU),
            JapaneseInflectionAnalyzer.analyze(
                tok("食べ", JaCategory.VERB, "食べる", "食べる", "連用形-一般", "下一段-バ行"),
                listOf(te, shimau),
            ),
        )
    }

    // ── DefinitionResolver native reading fallback ─────────────────────

    private class FakeEngine(
        private val responses: Map<String, DictionaryResponse> = emptyMap(),
        override val profile: SourceLanguageProfile = SourceLanguageProfiles[SourceLangId.JA],
    ) : SourceLanguageEngine {
        override suspend fun preload(): PreloadResult = PreloadResult.Success
        override suspend fun tokenize(text: String) = emptyList<TokenSpan>()
        override suspend fun lookup(word: String, reading: String?): DictionaryResponse? = responses[word]
        override fun close() {}
    }

    private fun entry(
        slug: String,
        written: String? = slug,
        reading: String? = null,
    ) = DictionaryEntry(
        slug = slug,
        isCommon = null,
        tags = emptyList(),
        jlpt = emptyList(),
        headwords = listOf(Headword(written, reading)),
        senses = listOf(
            Sense(
                targetDefinitions = listOf("to eat"),
                partsOfSpeech = emptyList(),
                tags = emptyList(),
                restrictions = emptyList(),
                info = emptyList(),
            ),
        ),
    )

    private fun sense(gloss: String, source: String = "jmdict") =
        TargetSense(0, emptyList(), listOf(gloss), source)

    @Test fun `conjugated surface reading falls back to the entry headword reading`() = runBlocking {
        val resp = DictionaryResponse(listOf(entry("食べる", written = "食べる", reading = "たべる")))
        val calls = mutableListOf<String?>()
        val glossDb = object : TargetGlossLookup {
            override fun lookup(sourceLang: String, written: String, reading: String?): List<TargetSense>? {
                calls += reading
                return if (written == "食べる" && reading == "たべる") listOf(sense("manger")) else null
            }
        }
        val resolver = DefinitionResolver(FakeEngine(mapOf("食べた" to resp)), glossDb, null, "fr")
        val result = resolver.resolve(resp, "食べた", "たべた")
        assertTrue(result is DefinitionResult.Native)
        assertEquals("manger", (result as DefinitionResult.Native).targetSenses.single().glosses.single())
        assertEquals(listOf("たべた", "たべる"), calls)
        assertTrue(!resolver.needsMachineTranslation(resp, "食べた", "たべた"))
    }

    @Test fun `native gloss probe retries reading-agnostic when reading-specific rows miss`() = runBlocking {
        val resp = DictionaryResponse(listOf(entry("食べる", written = "食べる", reading = "たべる")))
        val calls = mutableListOf<String?>()
        val glossDb = object : TargetGlossLookup {
            override fun lookup(sourceLang: String, written: String, reading: String?): List<TargetSense>? {
                calls += reading
                return if (written == "食べる" && reading == null) listOf(sense("essen", "other")) else null
            }
        }
        val resolver = DefinitionResolver(FakeEngine(mapOf("食べた" to resp)), glossDb, null, "de")
        val result = resolver.resolve(resp, "食べた", "たべた")
        assertTrue(result is DefinitionResult.Native)
        assertEquals(listOf("たべた", "たべる", null), calls)
        assertEquals("other", (result as DefinitionResult.Native).source)
    }

    @Test fun `an empty target sense list is a miss not a crash`() = runBlocking {
        val resp = DictionaryResponse(listOf(entry("食べる", written = "食べる", reading = "たべる")))
        val glossDb = object : TargetGlossLookup {
            override fun lookup(sourceLang: String, written: String, reading: String?): List<TargetSense>? =
                emptyList()
        }
        val resolver = DefinitionResolver(FakeEngine(mapOf("食べる" to resp)), glossDb, null, "fr")
        val result = resolver.resolve(resp, "食べる", null)
        assertTrue(result is DefinitionResult.EnglishFallback)
    }
}
