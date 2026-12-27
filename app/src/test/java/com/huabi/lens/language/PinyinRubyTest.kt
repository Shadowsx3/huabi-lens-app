package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins per-character pinyin ruby alignment ([PinyinRuby]) and the opt-in
 * display helpers ([PinyinDisplay]): heteronym readings override
 * tokenizer guesses, erhua lines up, and pinyin is never shown when its
 * toggle is off.
 */
class PinyinRubyTest {

    @Test fun `aligned reading is one syllable per hanzi`() {
        assertEquals(listOf("yín", "háng"), PinyinRuby.align("银行", "yín háng")?.filterNotNull())
        assertEquals(listOf("yín", "háng"), PinyinRuby.align("银行", "yin2 hang2")?.filterNotNull())
        assertEquals(
            listOf("yín", "háng"),
            PinyinRuby.align("银行", "ㄧㄣˊ ㄏㄤˊ")?.filterNotNull(),
        )
    }

    @Test fun `heteronym reading overrides per-character fallback`() {
        // 银行 is yín háng, not yín xíng; 长大 is zhǎng dà, not cháng dà.
        assertEquals(
            listOf("yín", "háng"),
            PinyinRuby.perCharacterReading("银行", "yín háng", listOf("yín", "xíng")),
        )
        assertEquals(
            listOf("zhǎng", "dà"),
            PinyinRuby.perCharacterReading("长大", "zhǎng dà", listOf("cháng", "dà")),
        )
        // 东西 read dōng xi (thing): the neutral-tone second syllable overrides xī.
        assertEquals(
            listOf("dōng", "xi"),
            PinyinRuby.perCharacterReading("东西", "dōng xi", listOf("dōng", "xī")),
        )
    }

    @Test fun `unalignable reading keeps the fallback unchanged`() {
        assertEquals(
            listOf("yín", "xíng"),
            PinyinRuby.perCharacterReading("银行", "yín háng shān", listOf("yín", "xíng")),
        )
        assertEquals(
            listOf("yín", "xíng"),
            PinyinRuby.perCharacterReading("银行", null, listOf("yín", "xíng")),
        )
        assertEquals(listOf(null, null), PinyinRuby.perCharacterReading("银行", "", emptyList()))
        assertNull(PinyinRuby.align("银行", "not pinyin at all"))
        assertNull(PinyinRuby.align("hello", "nǐ hǎo"))
    }

    @Test fun `erhua reading lines up with the final er hanzi`() {
        assertEquals(listOf("huā", "r"), PinyinRuby.align("花儿", "huār")?.filterNotNull())
        assertEquals(listOf("wán", "r"), PinyinRuby.align("玩儿", "wánr")?.filterNotNull())
        assertEquals(listOf("huā", "r"), PinyinRuby.align("花儿", "huā r")?.filterNotNull())
        assertEquals(listOf("nǚ", "ér"), PinyinRuby.align("女儿", "nǚ'ér")?.filterNotNull())
        // A non-erhua count mismatch is never guessed at.
        assertNull(PinyinRuby.align("巧克力", "qiǎo kè"))
    }

    @Test fun `non-hanzi runs stay plain and keep the reading aligned`() {
        val parts = PinyinRuby.parts("3D打印", "dǎ yìn")!!
        assertEquals(listOf(PinyinRubyPiece("3D", null), PinyinRubyPiece("打", "dǎ"), PinyinRubyPiece("印", "yìn")), parts)
    }

    @Test fun `ruby html emits native ruby per hanzi`() {
        assertEquals(
            "<ruby>银<rt>yín</rt></ruby><ruby>行<rt>háng</rt></ruby>",
            PinyinRuby.rubyHtml("银行", "yín háng"),
        )
        assertEquals(
            "<ruby>第<rt>dì</rt></ruby><ruby>三<rt>sān</rt></ruby><ruby>课<rt>kè</rt></ruby>",
            PinyinRuby.rubyHtml("第三课", "dì sān kè"),
        )
    }

    @Test fun `mixed text with a matching syllable count keeps non-hanzi plain`() {
        assertEquals(
            "3D<ruby>打<rt>dǎ</rt></ruby><ruby>印<rt>yìn</rt></ruby>",
            PinyinRuby.rubyHtml("3D打印", "dǎ yìn"),
        )
    }

    @Test fun `ruby html escapes text and attributes and falls back to whole-word ruby`() {
        assertEquals(
            "a &amp; b &lt;c&gt;",
            PinyinRuby.rubyHtml("a & b <c>", "yín háng"),
        )
        // 巧克力 with a two-syllable reading cannot align per character:
        // one whole-word ruby carrying the normalized reading, never misaligned.
        assertEquals(
            "<ruby class=\"zh-py\">巧克力<rt class=\"zh-rt\">qiǎo kè</rt></ruby>",
            PinyinRuby.rubyHtml("巧克力", "qiao3 ke4", "zh-py", "zh-rt"),
        )
    }

    @Test fun `ruby html renders plain text for missing or non-pinyin readings`() {
        assertEquals("银行", PinyinRuby.rubyHtml("银行", null))
        assertEquals("银行", PinyinRuby.rubyHtml("银行", "  "))
        assertEquals("银行", PinyinRuby.rubyHtml("银行", "ぎんこう"))
        assertEquals("&lt;b&gt;", PinyinRuby.rubyHtml("<b>", "yín"))
        assertEquals("", PinyinRuby.rubyHtml("", "yín"))
    }

    @Test fun `anki furigana brackets align per hanzi and fall back to null`() {
        assertEquals(
            "<wbr>银[yín]<wbr>行[háng]<wbr>",
            PinyinRuby.ankiFurigana("银行", "yin2 hang2", "<wbr>"),
        )
        assertEquals(
            "<wbr>好[hǎo]<wbr>玩[wán]<wbr>儿[r]<wbr>",
            PinyinRuby.ankiFurigana("好玩儿", "hǎo wánr", "<wbr>"),
        )
        assertEquals("银[yín]行[háng]", PinyinRuby.ankiFurigana("银行", "yín háng"))
        assertEquals(
            "A&amp;B银[yín]",
            PinyinRuby.ankiFurigana("A&B银", "yín"),
        )
        assertNull(PinyinRuby.ankiFurigana("巧克力", "qiao3 ke4", "<wbr>"))
        assertNull(PinyinRuby.ankiFurigana("银行", null, "<wbr>"))
    }

    @Test fun `toReadingParts produces per-hanzi parts with plain runs`() {
        val parts = PinyinRuby.toReadingParts(
            "银行A", "yín háng", listOf(ReadingPart("银行A", null)),
        )
        assertEquals(
            listOf(ReadingPart("银", "yín"), ReadingPart("行", "háng"), ReadingPart("A", null)),
            parts,
        )
        val fallback = listOf(ReadingPart("银", "yín"), ReadingPart("行", "xíng"))
        assertEquals(fallback, PinyinRuby.toReadingParts("银行", "yín háng shān", fallback))
    }

    @Test fun `pinyin display is off by default and toggle aware`() {
        assertFalse(PinyinDisplay.DEFAULT_SHOW_PINYIN)
        assertFalse(PinyinDisplay.shouldShow(false, SourceLangId.ZH, "yín háng"))
        assertTrue(PinyinDisplay.shouldShow(true, SourceLangId.ZH, "yín háng"))
        assertTrue(PinyinDisplay.shouldShow(true, SourceLangId.ZH_HANT, "yín háng"))
        assertFalse(PinyinDisplay.shouldShow(true, SourceLangId.JA, "yín háng"))
        assertFalse(PinyinDisplay.shouldShow(true, SourceLangId.ZH, ""))

        assertEquals("银行", PinyinDisplay.rubyHtml("银行", "yin2 hang2", enabled = false))
        assertEquals(
            "<ruby>银<rt>yín</rt></ruby><ruby>行<rt>háng</rt></ruby>",
            PinyinDisplay.rubyHtml("银行", "yin2 hang2", enabled = true),
        )
        assertEquals("银行", PinyinDisplay.wordWithReading("银行", "yin2 hang2", enabled = false))
        assertEquals("银行 (yín háng)", PinyinDisplay.wordWithReading("银行", "yin2 hang2", enabled = true))
        assertEquals("银行", PinyinDisplay.wordWithReading("银行", null, enabled = true))
        assertNull(PinyinDisplay.readingLabel("yín háng", enabled = false))
        assertEquals("yín háng", PinyinDisplay.readingLabel("yin2 hang2", enabled = true))
    }
}
