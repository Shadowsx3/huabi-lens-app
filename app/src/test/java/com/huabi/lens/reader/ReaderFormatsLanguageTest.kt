package com.huabi.lens.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** TXT language sniffing: Thai books resolve to Thai, Chinese keeps its script guess. */
class ReaderFormatsLanguageTest {

    @Test
    fun thaiDominatedTextIsTaggedThai() {
        val thai = "สวัสดีครับ วันนี้ฝนตกหนักมาก ฉันจึงนั่งอ่านหนังสืออยู่ในร้านกาแฟเล็กๆ ใกล้บ้าน"
        assertEquals("th", ReaderFormats.guessTextLanguage(thai))
    }

    @Test
    fun minorityThaiInsideLatinOrJapaneseTextDoesNotOverrideBookLanguage() {
        val english = "Chapter one. The Thai word สวัสดี appeared once in the footnote. ".repeat(8)
        assertNull(ReaderFormats.guessTextLanguage(english))
        val japanese = "今日は晴れです。明日は雨でしょう。".repeat(4) + "สวัสดี"
        assertNull(ReaderFormats.guessTextLanguage(japanese))
    }

    @Test
    fun chineseGuessIsPreserved() {
        assertEquals(
            "zh-CN",
            ReaderFormats.guessTextLanguage("我们学习中文。这个问题没有问题。请打开图书馆的门。"),
        )
        assertEquals(
            "zh-Hant",
            ReaderFormats.guessTextLanguage("我們學習中文。這個問題沒有問題。請打開圖書館的門。"),
        )
    }
}
