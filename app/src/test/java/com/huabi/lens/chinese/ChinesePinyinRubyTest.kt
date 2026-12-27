package com.huabi.lens.chinese

import com.huabi.lens.language.PinyinDisplay
import com.huabi.lens.language.PinyinRuby
import com.huabi.lens.language.PinyinRubyPiece
import com.huabi.lens.language.ReadingPart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Per-hanzi pinyin ruby for Simplified and Traditional Chinese, punctuation,
 * mixed CJK/kana/Latin text and the non-pinyin fallback guard. Pure JVM.
 */
class ChinesePinyinRubyTest {

    @Test fun `alignment works for Simplified and Traditional hanzi alike`() {
        assertEquals(listOf("xué", "shēng"), PinyinRuby.align("学生", "xué shēng")?.filterNotNull())
        assertEquals(listOf("xué", "shēng"), PinyinRuby.align("學生", "xué shēng")?.filterNotNull())
        assertEquals(listOf("yín", "háng"), PinyinRuby.align("銀行", "yin2 hang2")?.filterNotNull())
        assertEquals(listOf("ruǎn", "tǐ"), PinyinRuby.align("軟體", "ruǎn tǐ")?.filterNotNull())
        assertEquals(listOf("tái", "wān"), PinyinRuby.align("臺灣", "ㄊㄞˊ ㄨㄢ")?.filterNotNull())
        assertEquals(listOf("xiāng", "gǎng"), PinyinRuby.align("香港", "xiāng gǎng")?.filterNotNull())
    }

    @Test fun `the ideographic zero is a hanzi and takes its own syllable`() {
        assertTrue(PinyinRuby.isHanzi('〇'))
        assertEquals(
            listOf("èr", "líng", "èr", "liù"),
            PinyinRuby.align("二〇二六", "èr líng èr liù")?.filterNotNull(),
        )
        assertEquals(
            "<ruby>二<rt>èr</rt></ruby><ruby>〇<rt>líng</rt></ruby>" +
                "<ruby>二<rt>èr</rt></ruby><ruby>六<rt>liù</rt></ruby>",
            PinyinRuby.rubyHtml("二〇二六", "èr líng èr liù"),
        )
        assertEquals(
            "<wbr>二[èr]<wbr>〇[líng]<wbr>",
            PinyinRuby.ankiFurigana("二〇", "èr líng", "<wbr>"),
        )
    }

    @Test fun `punctuation in text stays plain while hanzi keep their syllables`() {
        assertEquals(
            listOf("nǐ", "hǎo", null, "shì", "jiè", null),
            PinyinRuby.align("你好，世界！", "nǐ hǎo , shì jiè !"),
        )
        assertEquals(
            "<ruby>你<rt>nǐ</rt></ruby><ruby>好<rt>hǎo</rt></ruby>，" +
                "<ruby>世<rt>shì</rt></ruby><ruby>界<rt>jiè</rt></ruby>！",
            PinyinRuby.rubyHtml("你好，世界！", "nǐ hǎo , shì jiè !"),
        )
        // 一不做，二不休 as CC-CEDICT reads it: the comma is not a syllable.
        assertEquals(
            listOf("yī", "bù", "zuò", null, "èr", "bù", "xiū"),
            PinyinRuby.align("一不做，二不休", "yī bù zuò , èr bù xiū"),
        )
        val parts = PinyinRuby.parts("「你好」", "nǐ hǎo")!!
        assertEquals(
            listOf(
                PinyinRubyPiece("「", null),
                PinyinRubyPiece("你", "nǐ"),
                PinyinRubyPiece("好", "hǎo"),
                PinyinRubyPiece("」", null),
            ),
            parts,
        )
    }

    @Test fun `mixed CJK kana and Latin text aligns only the hanzi`() {
        assertEquals(listOf(null, null, "dǎ", "yìn"), PinyinRuby.align("3D打印", "dǎ yìn"))
        assertEquals(
            "AすB<ruby>好<rt>hǎo</rt></ruby>，C！",
            PinyinRuby.rubyHtml("AすB好，C！", "hǎo"),
        )
        assertEquals(
            "<ruby>第<rt>dì</rt></ruby>1<ruby>课<rt>kè</rt></ruby>",
            PinyinRuby.rubyHtml("第1课", "dì kè"),
        )
        // One syllable for two hanzi cannot align: whole-word fallback.
        assertEquals(
            "<ruby>第课<rt>kè</rt></ruby>",
            PinyinRuby.rubyHtml("第课", "kè"),
        )
    }

    @Test fun `ruby html keeps punctuation inside the ruby text plain`() {
        assertEquals(
            "3D<ruby>打<rt>dǎ</rt></ruby><ruby>印<rt>yìn</rt></ruby>",
            PinyinRuby.rubyHtml("3D打印", "dǎ yìn"),
        )
        assertEquals(
            "<ruby>银<rt>yín</rt></ruby><ruby>行<rt>háng</rt></ruby>",
            PinyinRuby.rubyHtml("银行", "yin2 hang2"),
        )
    }

    @Test fun `erhua attaches the r syllable in Simplified and Traditional`() {
        assertEquals(listOf("huā", "r"), PinyinRuby.align("花儿", "huār")?.filterNotNull())
        assertEquals(listOf("huā", "r"), PinyinRuby.align("花兒", "huār")?.filterNotNull())
        assertEquals(listOf("hǎo", "wán", "r"), PinyinRuby.align("好玩儿", "hǎo wánr")?.filterNotNull())
        assertEquals(listOf("nǚ", "ér"), PinyinRuby.align("女儿", "nǚ'ér")?.filterNotNull())
        assertNull(PinyinRuby.align("花儿", "huā ér shān"))
    }

    @Test fun `heteronym readings override the fallback per character`() {
        assertEquals(
            listOf("yín", "háng"),
            PinyinRuby.perCharacterReading("銀行", "yín háng", listOf("yín", "xíng")),
        )
        assertEquals(
            listOf("zhǎng", "dà"),
            PinyinRuby.perCharacterReading("長大", "zhǎng dà", listOf("cháng", "dà")),
        )
        assertEquals(
            listOf("dōng", "xi"),
            PinyinRuby.perCharacterReading("東西", "dōng xi", listOf("dōng", "xī")),
        )
        // An unalignable reading never damages the fallback.
        assertEquals(
            listOf("yín", "xíng"),
            PinyinRuby.perCharacterReading("银行", "yín háng shān", listOf("yín", "xíng")),
        )
    }

    @Test fun `kana and English readings never become Chinese ruby`() {
        assertEquals("銀行", PinyinRuby.rubyHtml("銀行", "ぎんこう"))
        assertEquals("學生", PinyinRuby.rubyHtml("學生", "がくせい"))
        // A reading made only of Latin letters but not pinyin syllables is
        // still not ruby: the whole-word fallback validates syllables.
        assertEquals("巧克力", PinyinRuby.rubyHtml("巧克力", "not pinyin at all"))
        assertEquals("你好", PinyinRuby.rubyHtml("你好", "hello"))
        assertEquals("你好", PinyinRuby.rubyHtml("你好", "world"))
        assertEquals("银行", PinyinRuby.rubyHtml("银行", null))
        assertEquals("银行", PinyinRuby.rubyHtml("银行", "  "))
    }

    @Test fun `whole-word fallback still works for real pinyin that cannot align`() {
        // 巧克力 with two syllables cannot align per character, and the
        // unspaced tone-marked form is pinyin too: one whole-word ruby.
        assertEquals(
            "<ruby>巧克力<rt>qiǎo kè</rt></ruby>",
            PinyinRuby.rubyHtml("巧克力", "qiao3 ke4"),
        )
        assertEquals(
            "<ruby>巧克力<rt>qiǎokè</rt></ruby>",
            PinyinRuby.rubyHtml("巧克力", "qiǎokè"),
        )
        assertEquals(
            "<ruby>銀行<rt>yín háng shān</rt></ruby>",
            PinyinRuby.rubyHtml("銀行", "yín háng shān"),
        )
    }

    @Test fun `ruby escapes markup and attributes`() {
        assertEquals(
            "<ruby>银<rt>yín</rt></ruby>&amp;<ruby>行<rt>háng</rt></ruby>",
            PinyinRuby.rubyHtml("银&行", "yín háng"),
        )
        assertEquals(
            "<ruby class=\"zh-&quot;py\">银<rt class=\"zh-rt\">yín</rt></ruby>",
            PinyinRuby.rubyHtml("银", "yín", "zh-\"py", "zh-rt"),
        )
    }

    @Test fun `anki brackets and reading parts cover Traditional text and punctuation`() {
        assertEquals(
            "<wbr>銀[yín]<wbr>行[háng]<wbr>",
            PinyinRuby.ankiFurigana("銀行", "yin2 hang2", "<wbr>"),
        )
        assertEquals("銀[yín]行[háng]", PinyinRuby.ankiFurigana("銀行", "yín háng"))
        assertEquals(
            "好[hǎo]！",
            PinyinRuby.ankiFurigana("好！", "hǎo"),
        )
        assertNull(PinyinRuby.ankiFurigana("巧克力", "qiao3 ke4", "<wbr>"))
        val parts = PinyinRuby.toReadingParts(
            "銀行A", "yín háng", listOf(ReadingPart("銀行A", null)),
        )
        // (Text with a trailing Latin letter keeps it as a plain run.)
        assertEquals(
            listOf(ReadingPart("銀", "yín"), ReadingPart("行", "háng"), ReadingPart("A", null)),
            parts,
        )
        val fallback = listOf(ReadingPart("银", "yín"), ReadingPart("行", "xíng"))
        assertEquals(
            fallback,
            PinyinRuby.toReadingParts("銀行", "yín háng shān", fallback),
        )
    }

    @Test fun `pinyin display is toggle aware for Traditional Chinese`() {
        assertFalse(PinyinDisplay.DEFAULT_SHOW_PINYIN)
        assertFalse(PinyinDisplay.shouldShow(false, com.huabi.lens.language.SourceLangId.ZH_HANT, "yín háng"))
        assertTrue(PinyinDisplay.shouldShow(true, com.huabi.lens.language.SourceLangId.ZH_HANT, "yín háng"))
        assertEquals("銀行", PinyinDisplay.rubyHtml("銀行", "yin2 hang2", enabled = false))
        assertEquals(
            "<ruby>銀<rt>yín</rt></ruby><ruby>行<rt>háng</rt></ruby>",
            PinyinDisplay.rubyHtml("銀行", "yin2 hang2", enabled = true),
        )
        assertEquals("銀行 (yín háng)", PinyinDisplay.wordWithReading("銀行", "yin2 hang2", enabled = true))
        assertNull(PinyinDisplay.readingLabel("yín háng", enabled = false))
        assertEquals("yín háng", PinyinDisplay.readingLabel("ㄧㄣˊ ㄏㄤˊ", enabled = true))
    }
}
