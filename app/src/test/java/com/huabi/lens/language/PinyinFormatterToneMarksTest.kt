package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the numbered-pinyin edge cases [PinyinFormatter.numberedToToneMarks]
 * and [PinyinFormatter.syllablesOf] handle beyond simple space-separated
 * CC-CEDICT readings: unspaced numbered strings, neutral tone written as
 * digit 0, and labels that merely look numbered ("H2O", "N5", "CO2").
 */
class PinyinFormatterToneMarksTest {

    @Test fun `unspaced numbered pinyin converts syllable by syllable`() {
        assertEquals("dōngxī", PinyinFormatter.numberedToToneMarks("dong1xi1"))
        assertEquals("Xīān", PinyinFormatter.numberedToToneMarks("Xi1an1"))
        assertEquals("nǚrén", PinyinFormatter.numberedToToneMarks("nu:3ren2"))
    }

    @Test fun `digit zero is a neutral tone and is dropped like five`() {
        assertEquals("ma", PinyinFormatter.numberedToToneMarks("ma0"))
        assertEquals("Ma", PinyinFormatter.numberedToToneMarks("Ma0"))
        assertEquals("hǎo ma", PinyinFormatter.numberedToToneMarks("hao3 ma0"))
        assertEquals("lü", PinyinFormatter.numberedToToneMarks("lu:0"))
    }

    @Test fun `chemistry formulas and labels are not mistaken for numbered pinyin`() {
        assertEquals("H2O", PinyinFormatter.numberedToToneMarks("H2O"))
        assertEquals("CO2", PinyinFormatter.numberedToToneMarks("CO2"))
        assertEquals("N5", PinyinFormatter.numberedToToneMarks("N5"))
        assertEquals("JLPT N5", PinyinFormatter.numberedToToneMarks("JLPT N5"))
        assertEquals("version", PinyinFormatter.numberedToToneMarks("version"))
    }

    @Test fun `separators between numbered syllables are preserved`() {
        assertEquals("xī'ān", PinyinFormatter.numberedToToneMarks("xi1'an1"))
        assertEquals("dōng-xī", PinyinFormatter.numberedToToneMarks("dong1-xi1"))
        assertEquals("nǚ  rén", PinyinFormatter.numberedToToneMarks("nu:3  ren2"))
    }

    @Test fun `syllablesOf splits numbered readings with or without spaces`() {
        assertEquals(listOf("nǐ", "hǎo"), PinyinFormatter.syllablesOf("ni3 hao3"))
        assertEquals(listOf("nǐ", "hǎo"), PinyinFormatter.syllablesOf("ni3hao3"))
        assertEquals(
            listOf("yín", "háng"),
            PinyinFormatter.syllablesOf("yin2 hang2"),
        )
        assertEquals(listOf("nǚ", "rén"), PinyinFormatter.syllablesOf("nu:3ren2"))
        assertEquals(listOf("yī", "xià", "r"), PinyinFormatter.syllablesOf("yi1 xia4 r5"))
    }

    @Test fun `syllablesOf splits tone-marked apostrophes hyphens and decomposed accents`() {
        assertEquals(listOf("xī", "ān"), PinyinFormatter.syllablesOf("xī'ān"))
        assertEquals(listOf("dōng", "xī"), PinyinFormatter.syllablesOf("dōng-xī"))
        assertEquals(listOf("dōng", "xī"), PinyinFormatter.syllablesOf("do\u0304ng xi\u0304"))
        assertEquals(listOf("nǚ", "ér"), PinyinFormatter.syllablesOf("nǚ'ér"))
        assertEquals(emptyList<String>(), PinyinFormatter.syllablesOf(null))
        assertEquals(emptyList<String>(), PinyinFormatter.syllablesOf("   "))
    }

    @Test fun `syllablesOf reads zhuyin through the pinyin it spells`() {
        assertEquals(listOf("yín", "háng"), PinyinFormatter.syllablesOf("ㄧㄣˊ ㄏㄤˊ"))
        assertEquals(listOf("dōng", "xi"), PinyinFormatter.syllablesOf("ㄉㄨㄥ˙ㄒㄧ"))
    }

    @Test fun `tone mark placement follows standard pinyin rules`() {
        assertEquals("hǎo", PinyinFormatter.numberedToToneMarks("hao3"))
        assertEquals("xiǎo", PinyinFormatter.numberedToToneMarks("xiao3"))
        assertEquals("lèi", PinyinFormatter.numberedToToneMarks("lei4"))
        assertEquals("liù", PinyinFormatter.numberedToToneMarks("liu4"))
        assertEquals("guì", PinyinFormatter.numberedToToneMarks("gui4"))
        assertEquals("lüè", PinyinFormatter.numberedToToneMarks("lu:e4"))
        assertEquals("lüè", PinyinFormatter.numberedToToneMarks("lve4"))
        assertTrue(PinyinFormatter.readingsEqual("dong1xi1", "dōng xī"))
    }
}
