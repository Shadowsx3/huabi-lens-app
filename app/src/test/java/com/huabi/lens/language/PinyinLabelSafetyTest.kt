package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regression guards for the numbered-pinyin converter and ruby renderer on
 * non-pinyin Latin + digit strings (labels, versions, player names) and on
 * readings that happen to have the same length as the hanzi but are not pinyin.
 */
class PinyinLabelSafetyTest {

    @Test fun `labels versions and player names are not converted as pinyin`() {
        val inputs = listOf(
            "A1 E3 I2 O2 U2 A4",
            "v2.0 version2 player1 Chapter3 Lv5 R2D2 O2O co2 A1B2",
            "CO2 H2O N5 512MB",
            "HP 250/250",
        )
        for (s in inputs) {
            assertEquals(s, PinyinFormatter.numberedToToneMarks(s))
        }
    }

    @Test fun `real numbered pinyin still converts`() {
        assertEquals("Běi jīng", PinyinFormatter.numberedToToneMarks("Bei3 jing1"))
        assertEquals("dōng xi", PinyinFormatter.numberedToToneMarks("dong1 xi5"))
        assertEquals("nǚ", PinyinFormatter.numberedToToneMarks("nu:3"))
        assertEquals("nǚ", PinyinFormatter.numberedToToneMarks("nv3"))
        assertEquals("lǜ", PinyinFormatter.numberedToToneMarks("lv4"))
        assertEquals("nǐ hǎo", PinyinFormatter.numberedToToneMarks("ni3 hao3"))
        assertEquals("yín háng", PinyinFormatter.numberedToToneMarks("yin2 hang2"))
        assertEquals("xī'an", PinyinFormatter.numberedToToneMarks("xi1'an"))
    }

    @Test fun `ruby rejects non pinyin readings even when the syllable count matches`() {
        assertEquals("银行", PinyinRuby.rubyHtml("银行", "not pinyin"))
        assertEquals("学生", PinyinRuby.rubyHtml("学生", "がくせい です"))
        assertEquals("学生", PinyinRuby.rubyHtml("学生", "not two"))
        assertEquals("银行", PinyinRuby.escapeHtml("银行"))
        // Real pinyin still renders ruby.
        assertEquals(
            "<ruby>银<rt>yín</rt></ruby><ruby>行<rt>háng</rt></ruby>",
            PinyinRuby.rubyHtml("银行", "yín háng"),
        )
    }

    @Test fun `parts and reading parts refuse non pinyin aligned readings`() {
        val fallback = listOf(ReadingPart("银", "yín"), ReadingPart("行", "xíng"))
        assertEquals(fallback, PinyinRuby.toReadingParts("银行", "not pinyin", fallback))
        assertEquals(null, PinyinRuby.parts("银行", "not pinyin"))
        assertEquals(listOf("yín", "háng"), PinyinRuby.align("银行", "yín háng"))
    }
}
