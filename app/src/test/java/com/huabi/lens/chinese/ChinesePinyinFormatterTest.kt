package com.huabi.lens.chinese

import com.huabi.lens.language.PinyinFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Chinese pinyin normalization across the formats dictionaries write it in:
 * numbered CC-CEDICT readings, tone-marked readings, unspaced readings and
 * Zhuyin. Pure JVM, no Android or dictionary.
 */
class ChinesePinyinFormatterTest {

    @Test fun `the four tones and the neutral tone get their marks`() {
        assertEquals("mā má mǎ mà ma", PinyinFormatter.numberedToToneMarks("ma1 ma2 ma3 ma4 ma5"))
        assertEquals("mā má mǎ mà ma", PinyinFormatter.numberedToToneMarks("ma1 ma2 ma3 ma4 ma0"))
        assertEquals("nǐ hǎo", PinyinFormatter.numberedToToneMarks("ni3 hao3"))
        assertEquals("xué xí", PinyinFormatter.numberedToToneMarks("xue2 xi2"))
        assertEquals("nǚ hái", PinyinFormatter.numberedToToneMarks("nu:3 hai2"))
        assertEquals("lǜ sè", PinyinFormatter.numberedToToneMarks("lv4 se4"))
        assertEquals("lǜ", PinyinFormatter.numberedToToneMarks("lü4"))
        assertEquals("lüè guò", PinyinFormatter.numberedToToneMarks("lve4 guo4"))
        assertEquals("lüe", PinyinFormatter.numberedToToneMarks("lu:e0"))
    }

    @Test fun `tone mark placement follows a e ou then the last vowel`() {
        // a and e outrank the other vowels; in ou the mark goes on o; else
        // the last vowel, so iu marks u and ui marks i.
        val cases = mapOf(
            "hao3" to "hǎo", "xiao3" to "xiǎo", "guai1" to "guāi",
            "lei4" to "lèi", "xue2" to "xué", "bei3" to "běi",
            "hou2" to "hóu", "you3" to "yǒu", "zhou1" to "zhōu",
            "jiu3" to "jiǔ", "liu2" to "liú", "shui3" to "shuǐ", "gui4" to "guì",
            "qiong2" to "qióng", "xiong1" to "xiōng", "zuo4" to "zuò",
            "zhuang1" to "zhuāng", "shuang1" to "shuāng",
        )
        for ((numbered, marked) in cases) {
            assertEquals(numbered, marked, PinyinFormatter.numberedToToneMarks(numbered))
        }
    }

    @Test fun `capitalisation is kept for proper nouns and shouty labels are left alone`() {
        assertEquals("Běi jīng", PinyinFormatter.numberedToToneMarks("Bei3 jing1"))
        assertEquals("Lǚ", PinyinFormatter.numberedToToneMarks("Lu:3"))
        assertEquals("Xī'ān", PinyinFormatter.numberedToToneMarks("Xi1'an1"))
        assertEquals("Xīān", PinyinFormatter.numberedToToneMarks("Xi1an1"))
        for (label in listOf("H2O", "CO2", "N5", "JLPT N5", "version", "vw")) {
            assertEquals(label, label, PinyinFormatter.numberedToToneMarks(label))
        }
    }

    @Test fun `SyllablesOf splits every reading form dictionary data uses`() {
        assertEquals(listOf("nǐ", "hǎo"), PinyinFormatter.syllablesOf("ni3 hao3"))
        assertEquals(listOf("nǐ", "hǎo"), PinyinFormatter.syllablesOf("ni3hao3"))
        assertEquals(listOf("nǚ", "rén"), PinyinFormatter.syllablesOf("nu:3ren2"))
        assertEquals(listOf("lǜ", "sè"), PinyinFormatter.syllablesOf("lv4 se4"))
        assertEquals(listOf("dōng", "xī"), PinyinFormatter.syllablesOf("dōng-xī"))
        assertEquals(listOf("xī", "ān"), PinyinFormatter.syllablesOf("xī'ān"))
        assertEquals(listOf("yī", "xià", "r"), PinyinFormatter.syllablesOf("yi1 xia4 r5"))
        assertEquals(listOf("yín", "háng"), PinyinFormatter.syllablesOf("ㄧㄣˊ ㄏㄤˊ"))
        assertEquals(listOf("tái", "wān"), PinyinFormatter.syllablesOf("tai2 wan1"))
        assertEquals(emptyList<String>(), PinyinFormatter.syllablesOf(null))
        assertEquals(emptyList<String>(), PinyinFormatter.syllablesOf("   "))
    }

    @Test fun `punctuation kept inside a reading is not a syllable`() {
        // CC-CEDICT keeps a punctuation token in the reading of a headword
        // with punctuation, e.g. 一不做，二不休. Only the six hanzi count.
        assertEquals(
            listOf("yī", "bù", "zuò", "èr", "bù", "xiū"),
            PinyinFormatter.syllablesOf("yī bù zuò , èr bù xiū"),
        )
        assertEquals(
            listOf("yī", "bù", "zuò", "èr", "bù", "xiū"),
            PinyinFormatter.syllablesOf("yī bù zuò ， èr bù xiū"),
        )
        assertEquals(
            listOf("yī", "bù", "zuò", "èr", "bù", "xiū"),
            PinyinFormatter.syllablesOf("yi1 bu4 zuo4 , er4 bu4 xiu1"),
        )
    }

    @Test fun `a reading mixing tone-marked and numbered syllables keeps both`() {
        // Imported dictionaries occasionally write one syllable tone-marked
        // and another numbered.
        assertEquals(listOf("dōng", "xi"), PinyinFormatter.syllablesOf("dōng xi5"))
        assertEquals(listOf("nǐ", "hǎo"), PinyinFormatter.syllablesOf("nǐ hao3"))
        assertEquals(listOf("nǚ", "ér"), PinyinFormatter.syllablesOf("nǚ er2"))
    }

    @Test fun `readings compare equal across formats and differ by tone and case`() {
        assertTrue(PinyinFormatter.readingsEqual("dong1 xi5", "dōng xi"))
        assertTrue(PinyinFormatter.readingsEqual("dōng xi", "dong1 xi5"))
        assertTrue(PinyinFormatter.readingsEqual("nu:3", "nǚ"))
        assertTrue(PinyinFormatter.readingsEqual("lv4", "lǜ"))
        assertTrue(PinyinFormatter.readingsEqual("tai2 wan1", "ㄊㄞˊ ㄨㄢ"))
        assertFalse(PinyinFormatter.readingsEqual("dong1 xi5", "dōng xī"))
        assertFalse(PinyinFormatter.readingsEqual("ma0", "mà"))
        // Proper nouns keep their capital: Lǐ is not lǐ.
        assertFalse(PinyinFormatter.readingsEqual("Li3", "li3"))
        assertEquals("Táiwān", PinyinFormatter.canonicalPinyin("Tai2wan1"))
        assertEquals("dōngxī", PinyinFormatter.canonicalPinyin("dōng xī"))
        assertEquals("dōngxi", PinyinFormatter.canonicalPinyin("dong1 xi0"))
        assertEquals("nǚér", PinyinFormatter.canonicalPinyin("ㄋㄩˇ ㄦˊ"))
        // Kana readings stay exact.
        assertTrue(PinyinFormatter.readingsEqual("たべる", "たべる"))
        assertFalse(PinyinFormatter.readingsEqual("たべる", "のむ"))
    }

    @Test fun `bracketed pinyin citations in glosses are converted, outside text is not`() {
        assertEquals(
            "capital of Hebei Province 河北省[Hé běi shěng] in China",
            PinyinFormatter.convertPinyinInBrackets("capital of Hebei Province 河北省[He2 bei3 sheng3] in China"),
        )
        assertEquals(
            "variant of 裡|里[lǐ]",
            PinyinFormatter.convertPinyinInBrackets("variant of 裡|里[li3]"),
        )
        assertEquals(
            "water H2O and 一个[yī gè] see 中国[Zhōng guó]",
            PinyinFormatter.convertPinyinInBrackets("water H2O and 一个[yi1 ge4] see 中国[Zhong1 guo2]"),
        )
        // A non-pinyin bracket and a formula outside brackets are untouched.
        assertEquals("H2O [note] NO2", PinyinFormatter.convertPinyinInBrackets("H2O [note] NO2"))
    }
}
