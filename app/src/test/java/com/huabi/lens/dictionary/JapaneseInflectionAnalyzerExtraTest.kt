package com.huabi.lens.dictionary

import com.huabi.lens.dictionary.JaCategory.ADJ_I
import com.huabi.lens.dictionary.JaCategory.AUX
import com.huabi.lens.dictionary.JaCategory.PARTICLE
import com.huabi.lens.dictionary.JaCategory.VERB
import com.huabi.lens.language.InflectionTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [JapaneseInflectionAnalyzer] hardening beyond the pinned survey chains:
 * -ざる vs -ず/-ぬ/-ん, まい, and defensive handling of empty forms.
 */
class JapaneseInflectionAnalyzerExtraTest {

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

    private fun assertTags(expected: List<InflectionTag>, vararg chain: JaToken) =
        assertEquals(expected, JapaneseInflectionAnalyzer.analyze(chain.first(), chain.drop(1)))

    private val kaku = tok("書か", VERB, "書く", "書く", "未然形-一般", "五段-カ行")
    private val taberu = tok("食べ", VERB, "食べる", "食べる", "連用形-一般", "下一段-バ行")

    @Test
    fun `zaru is -ざる, not plain -ず`() {
        // UniDic gives every ず form dictionary/normalized ず; the surface is
        // the only signal that separates 行かざる from 行かず.
        assertTags(
            listOf(InflectionTag.ZARU), // 行かざる
            kaku,
            tok("ざる", AUX, "ず", "ず", "連体形-一般", "助動詞-ズ"),
        )
        assertTags(
            listOf(InflectionTag.ZARU), // 食べざる
            taberu,
            tok("ざる", AUX, "ず", "ず", "連体形-一般", "助動詞-ズ"),
        )
        assertTags(
            listOf(InflectionTag.ZU), // 行かざり: other ざ forms keep plain -ず
            kaku,
            tok("ざり", AUX, "ず", "ず", "連用形-一般", "助動詞-ズ"),
        )
    }

    @Test
    fun `zu nu and n keep their own tags`() {
        assertTags(
            listOf(InflectionTag.ZU), // 行かず
            kaku,
            tok("ず", AUX, "ず", "ず", "終止形-一般", "助動詞-ズ"),
        )
        assertTags(
            listOf(InflectionTag.NU), // 行かぬ
            kaku,
            tok("ぬ", AUX, "ぬ", "ず", "終止形-一般", "助動詞-ヌ"),
        )
        assertTags(
            listOf(InflectionTag.N), // 行かん
            kaku,
            tok("ん", AUX, "ぬ", "ず", "終止形-撥音便", "助動詞-ヌ"),
        )
        assertTags(
            listOf(InflectionTag.MASU, InflectionTag.NEGATIVE), // 食べません: ませ + ん
            taberu,
            tok("ませ", AUX, "ます", "ます", "未然形-一般", "助動詞-マス"),
            tok("ん", AUX, "ぬ", "ず", "終止形-撥音便", "助動詞-ヌ"),
        )
    }

    @Test
    fun `mai is -まい`() {
        assertTags(
            listOf(InflectionTag.MAI), // 行くまい: 行く + まい
            tok("行く", VERB, "行く", "行く", "終止形-一般", "五段-カ行", aux = true),
            tok("まい", AUX, "まい", "まい", "終止形-一般", "助動詞-マイ"),
        )
        assertTags(
            listOf(InflectionTag.MAI), // 食べまい
            tok("食べ", VERB, "食べる", "食べる", "未然形-一般", "下一段-バ行"),
            tok("まい", AUX, "まい", "まい", "終止形-一般", "助動詞-マイ"),
        )
    }

    @Test
    fun `zaru still composes with following glue`() {
        assertTags(
            listOf(InflectionTag.ZU, InflectionTag.BA), // 行かざれば (ざれ + ば)
            kaku,
            tok("ざれ", AUX, "ず", "ず", "仮定形-一般", "助動詞-ズ"),
            tok("ば", PARTICLE, "ば", "ば", null, null, conj = true),
        )
    }

    @Test
    fun `empty normalized or dictionary forms do not crash or invent a potential`() {
        val emptyNorm = tok("食べ", VERB, dictionaryForm = "食べる", normalizedForm = "")
        assertEquals(emptyList<InflectionTag>(), JapaneseInflectionAnalyzer.analyze(emptyNorm, emptyList()))
        val emptyDict = tok("食べ", VERB, dictionaryForm = "", normalizedForm = "")
        assertEquals(emptyList<InflectionTag>(), JapaneseInflectionAnalyzer.analyze(emptyDict, emptyList()))
    }

    @Test
    fun `kana potentials still read potential before their steps`() {
        assertTags(
            listOf(InflectionTag.TE, InflectionTag.ITADAKU, InflectionTag.POTENTIAL, InflectionTag.MASU),
            tok("来", VERB, "来る", "来る", "連用形-一般", "カ行変格", aux = true),
            tok("て", PARTICLE, "て", "て", null, null, conj = true),
            tok("いただけ", VERB, "いただける", "頂く", "連用形-一般", "下一段-カ行", aux = true),
            tok("ます", AUX, "ます", "ます", "終止形-一般", "助動詞-マス"),
        )
        // 高くない still reads negative (guard did not disturb 無い handling).
        assertTrue(
            JapaneseInflectionAnalyzer.analyze(
                tok("高く", ADJ_I, "高い", "高い", "連用形-一般", "形容詞"),
                listOf(tok("ない", ADJ_I, "ない", "無い", "終止形-一般", "形容詞", aux = true)),
            ).contains(InflectionTag.NEGATIVE),
        )
    }
}
