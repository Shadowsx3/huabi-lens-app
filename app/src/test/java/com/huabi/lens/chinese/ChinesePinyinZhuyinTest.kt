package com.huabi.lens.chinese

import com.huabi.lens.language.PinyinFormatter
import com.huabi.lens.language.Zhuyin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Zhuyin (Bopomofo) readings as the numbered pinyin the pack stores, for
 * Taiwan and Hong Kong style readings. Pure JVM.
 */
class ChinesePinyinZhuyinTest {

    @Test fun `Traditional-word readings convert syllable by syllable`() {
        assertEquals("tai2 wan1", Zhuyin.toNumberedPinyin("ㄊㄞˊ ㄨㄢ"))
        assertEquals("xiang1 gang3", Zhuyin.toNumberedPinyin("ㄒㄧㄤ ㄍㄤˇ"))
        assertEquals("xue2 sheng1", Zhuyin.toNumberedPinyin("ㄒㄩㄝˊ ㄕㄥ"))
        assertEquals("nu:3 er2", Zhuyin.toNumberedPinyin("ㄋㄩˇ ㄦˊ"))
        assertEquals("lu:4", Zhuyin.toNumberedPinyin("ㄌㄩˋ"))
        assertEquals("lu:e4", Zhuyin.toNumberedPinyin("ㄌㄩㄝˋ"))
        assertEquals("yin2 hang2", Zhuyin.toNumberedPinyin("ㄧㄣˊㄏㄤˊ"))
        assertEquals("ju1 quan2 xue2 xun4", Zhuyin.toNumberedPinyin("ㄐㄩㄑㄩㄢˊㄒㄩㄝˊㄒㄩㄣˋ"))
    }

    @Test fun `zero-initial and medial finals spell the standard pinyin forms`() {
        assertEquals("yi1 wu3 yu3", Zhuyin.toNumberedPinyin("ㄧㄨˇㄩˇ"))
        assertEquals("you3 wei4 yue4 yuan2 yun2", Zhuyin.toNumberedPinyin("ㄧㄡˇㄨㄟˋㄩㄝˋㄩㄢˊㄩㄣˊ"))
        assertEquals("yao4 wai4 wan2 wang2 weng1", Zhuyin.toNumberedPinyin("ㄧㄠˋㄨㄞˋㄨㄢˊㄨㄤˊㄨㄥ"))
        assertEquals("liu2 dui4 lun2 dong1", Zhuyin.toNumberedPinyin("ㄌㄧㄡˊㄉㄨㄟˋㄌㄨㄣˊㄉㄨㄥ"))
        assertEquals("jiong3 xiong2 yong3", Zhuyin.toNumberedPinyin("ㄐㄩㄥˇㄒㄩㄥˊㄩㄥˇ"))
    }

    @Test fun `the neutral tone dot leads its syllable and erhua is r5`() {
        assertEquals("dong1 xi5", Zhuyin.toNumberedPinyin("ㄉㄨㄥ˙ㄒㄧ"))
        assertEquals("yi1 ge5", Zhuyin.toNumberedPinyin("ㄧ˙ㄍㄜ"))
        assertEquals("ba5", Zhuyin.toNumberedPinyin("˙ㄅㄚ"))
        assertEquals("ma5", Zhuyin.toNumberedPinyin("ㄇㄚ˙"))
        assertEquals("yi1 xia4 r5", Zhuyin.toNumberedPinyin("ㄧㄒㄧㄚˋ˙ㄦ"))
        assertEquals("er2", Zhuyin.toNumberedPinyin("ㄦˊ"))
        assertEquals(listOf("yī", "xià", "r"), PinyinFormatter.syllablesOf("ㄧㄒㄧㄚˋ˙ㄦ"))
    }

    @Test fun `standalone e is the interjection syllable`() {
        assertEquals("ê1", Zhuyin.toNumberedPinyin("ㄝ"))
        assertEquals(PinyinFormatter.canonicalPinyin("ê"), PinyinFormatter.canonicalPinyin("ㄝ"))
        assertEquals(listOf("ê"), PinyinFormatter.syllablesOf("ㄝ"))
        assertEquals("ê", PinyinFormatter.numberedToToneMarks(Zhuyin.toNumberedPinyin("ㄝ")!!))
        assertEquals("ế", PinyinFormatter.numberedToToneMarks("ê2"))
        assertEquals("ề", PinyinFormatter.numberedToToneMarks("ê4"))
    }

    @Test fun `syllables that are not Mandarin stay unconverted`() {
        assertNull(Zhuyin.toNumberedPinyin("ㄇˊ"))
        assertNull(Zhuyin.toNumberedPinyin("˙ㄏㄫ"))
        assertNull(Zhuyin.toNumberedPinyin("dōng xi"))
        assertNull(Zhuyin.toNumberedPinyin("dong1 xi5"))
        assertNull(Zhuyin.toNumberedPinyin(""))
    }

    @Test fun `a Zhuyin reading keys equal to its tone-marked and numbered pinyin`() {
        assertEquals(PinyinFormatter.canonicalPinyin("nǚ ér"), PinyinFormatter.canonicalPinyin("ㄋㄩˇ ㄦˊ"))
        assertEquals(PinyinFormatter.canonicalPinyin("dōng xi"), PinyinFormatter.canonicalPinyin("ㄉㄨㄥ˙ㄒㄧ"))
        assertEquals(PinyinFormatter.canonicalPinyin("tái wān"), PinyinFormatter.canonicalPinyin("ㄊㄞˊㄨㄢ"))
        assertEquals(PinyinFormatter.canonicalPinyin("lu:e4"), PinyinFormatter.canonicalPinyin("ㄌㄩㄝˋ"))
        // Zhuyin has no capital: a surname's capital is not reproduced.
        assertEquals(PinyinFormatter.canonicalPinyin("li3"), PinyinFormatter.canonicalPinyin("ㄌㄧˇ"))
        assertEquals("lǐ", PinyinFormatter.canonicalPinyin("ㄌㄧˇ"))
        // Non-Zhuyin characters pass through, as C in a reading.
        assertEquals("san1 C", Zhuyin.toNumberedPinyin("ㄙㄢC"))
    }
}
