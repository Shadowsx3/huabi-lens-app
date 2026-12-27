package com.huabi.lens.chinese

import android.text.Spanned
import com.huabi.lens.R
import com.huabi.lens.model.HanziDetail
import com.huabi.lens.model.HanziEntry
import com.huabi.lens.ui.CharacterBlock
import com.huabi.lens.ui.FuriganaSpan
import com.huabi.lens.ui.buildPinyinAnnotatedReading
import com.huabi.lens.ui.characterBlocks
import com.huabi.lens.ui.characterTabLabelRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Pure Chinese word-card helpers: the character tab's label for both
 * Chinese scripts, per-hanzi pinyin ruby spans for the native word detail
 * header, and the Traditional hanzi breakdown.
 */
@RunWith(RobolectricTestRunner::class)
class ChineseDefinitionsPinyinTest {

    private fun pinyinRanges(spanned: CharSequence): List<IntRange> {
        val s = spanned as Spanned
        return s.getSpans(0, s.length, FuriganaSpan::class.java)
            .sortedBy { s.getSpanStart(it) }
            .map { s.getSpanStart(it)..(s.getSpanEnd(it) - 1) }
    }

    @Test fun `the character tab reads Hanzi for both Chinese scripts only`() {
        for (code in listOf("zh", "zh-Hant", "zh_CN", "ZH-HANT", "zh-Hans-CN")) {
            assertEquals(code, R.string.word_detail_group_hanzi, characterTabLabelRes(code))
        }
        for (code in listOf("ja", "ja-JP", "en", "ko", "")) {
            assertEquals(code, R.string.word_popup_tab_kanji, characterTabLabelRes(code))
        }
    }

    @Test fun `native pinyin ruby puts one span over each hanzi, Simplified and Traditional alike`() {
        val simplified = buildPinyinAnnotatedReading("银行", "yín háng")
        assertEquals("银行", simplified.toString())
        assertEquals(listOf(0..0, 1..1), pinyinRanges(simplified))

        val traditional = buildPinyinAnnotatedReading("銀行", "yín háng")
        assertEquals("銀行", traditional.toString())
        assertEquals(listOf(0..0, 1..1), pinyinRanges(traditional))

        assertEquals(listOf(0..0, 1..1), pinyinRanges(buildPinyinAnnotatedReading("东西", "dōng xi")))
        assertEquals(listOf(0..0, 1..1), pinyinRanges(buildPinyinAnnotatedReading("花儿", "huār")))
    }

    @Test fun `an unalignable or kana reading leaves the native headword plain`() {
        val kana = buildPinyinAnnotatedReading("银行", "ぎんこう")
        assertFalse(kana is Spanned)
        assertEquals("银行", kana.toString())

        val numbered = buildPinyinAnnotatedReading("银行", "yin2 hang2")
        assertEquals(listOf(0..0, 1..1), pinyinRanges(numbered))
    }

    @Test fun `a Traditional hanzi keeps one block per reading with pinyin over its own meanings`() {
        val detail = HanziDetail(
            literal = '銀',
            entries = listOf(
                HanziEntry(listOf("yín"), listOf("silver", "money")),
                HanziEntry(listOf("yín"), listOf("bank", "commercial bank")),
            ),
            isCommon = true, freqScore = 3,
        )
        assertEquals(
            listOf(
                CharacterBlock(listOf("silver", "money"), listOf("pinyin" to "yín")),
                CharacterBlock(listOf("bank", "commercial bank"), listOf("pinyin" to "yín")),
            ),
            characterBlocks(detail),
        )
    }
}
