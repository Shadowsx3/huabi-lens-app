package com.huabi.lens.chinese

import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.ui.DefinitionTapGate
import com.huabi.lens.ui.SourceWordLookup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Chinese tap-to-lookup units: contiguous Hanzi runs need no spaces to get
 * a tap span, and the definition tap gate keeps Chinese (Simplified and
 * Traditional) apart from Japanese by kana in mixed lines.
 */
@RunWith(RobolectricTestRunner::class)
class ChineseTapLookupTest {

    private fun gate(source: SourceLangId, declared: String, other: String, run: String, token: String) =
        DefinitionTapGate.tappable(source, declared, other, run, token)

    private fun spans(
        text: String,
        tokens: List<TokenSpan>,
        lookupToReading: Map<String, String> = emptyMap(),
    ) = SourceWordLookup.computeTapSpans(text, tokens, lookupToReading, emptyList())

    // Mutation: a token not separated by whitespace was dropped or mapped to
    // the wrong range.
    @Test fun `contiguous Simplified Hanzi get one tap span per token without spaces`() {
        val text = "我喜欢银行"
        val taps = spans(
            text,
            listOf(
                TokenSpan("我", "我"),
                TokenSpan("喜欢", "喜欢", "xǐ huan"),
                TokenSpan("银行", "银行", "yín háng"),
            ),
            mapOf("银行" to "yín háng"),
        )
        assertEquals(listOf(0..0, 1..2, 3..4), taps.map { it.range })
        assertEquals(listOf("我", "喜欢", "银行"), taps.map { it.lookupForm })
        assertEquals(listOf("", "xǐ huan", "yín háng"), taps.map { it.reading })
        assertEquals("银行", text.substring(taps[2].range.first, taps[2].range.last + 1))
    }

    @Test fun `contiguous Traditional Hanzi get tap spans and keep their own readings`() {
        val text = "我喜歡銀行"
        val taps = spans(
            text,
            listOf(
                TokenSpan("我", "我"),
                TokenSpan("喜歡", "喜歡", "xǐ huan"),
                TokenSpan("銀行", "銀行", "yín háng"),
            ),
        )
        assertEquals(listOf(0..0, 1..2, 3..4), taps.map { it.range })
        assertEquals(listOf("我", "喜歡", "銀行"), taps.map { it.lookupForm })
        assertEquals("yín háng", taps[2].reading)
    }

    // A Chinese digit and its counter word stay separate spans of the
    // Chinese source: Japanese counter merging never runs for Chinese.
    @Test fun `Chinese digit and counter keep their own tap spans`() {
        val text = "3个苹果"
        val taps = spans(
            text,
            listOf(
                TokenSpan("3", "3"),
                TokenSpan("个", "个", "gè"),
                TokenSpan("苹果", "苹果", "píng guǒ"),
            ),
        )
        assertEquals(listOf(0..0, 1..1, 2..3), taps.map { it.range })
        assertEquals(listOf("3", "个", "苹果"), taps.map { it.lookupForm })
    }

    @Test fun `Chinese beside Japanese is tappable only in a line with no kana`() {
        assertTrue(gate(SourceLangId.ZH_HANT, "", "ja", "我喜歡銀行", "銀行"))
        assertFalse(gate(SourceLangId.ZH_HANT, "", "ja", "銀行のテスト", "銀行"))
        assertTrue(gate(SourceLangId.ZH, "", "ja", "我喜欢银行", "银行"))
        assertFalse(gate(SourceLangId.ZH, "", "ja", "銀行を出る", "銀行"))

        assertTrue(gate(SourceLangId.JA, "", "zh-Hant", "銀行のテスト", "銀行"))
        assertFalse(gate(SourceLangId.JA, "", "zh-Hant", "銀行", "銀行"))
    }

    @Test fun `Traditional Chinese is recognised by its declared, target and source labels`() {
        assertTrue(gate(SourceLangId.ZH_HANT, "zh-Hant", "en", "我喜歡銀行", "銀行"))
        assertTrue(gate(SourceLangId.ZH_HANT, "", "zh-Hant", "我喜歡銀行", "銀行"))
        assertTrue(gate(SourceLangId.ZH_HANT, "", "en", "我喜歡銀行", "銀行"))
        // Text marked as another language is never tappable.
        assertFalse(gate(SourceLangId.ZH_HANT, "en", "zh", "我喜歡銀行", "銀行"))
    }
}
