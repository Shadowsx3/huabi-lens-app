package com.huabi.lens.ui

import android.graphics.Rect
import com.huabi.lens.OcrManager
import com.huabi.lens.language.TextOrientation
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Smart sentence cutting for OCR groups: wrapped paragraph lines stay one
 * sentence, while menu/table rows split into their own sentences. Also
 * covers punctuation closers, Latin decimals/domains and vertical text.
 */
@RunWith(RobolectricTestRunner::class)
class OcrSentenceCutterTest {

    private fun line(
        text: String,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        groupText: String,
        groupIndex: Int = 0,
        orientation: TextOrientation = TextOrientation.HORIZONTAL,
    ) = OcrManager.OcrLine(
        text = text,
        bounds = Rect(left, top, right, bottom),
        groupIndex = groupIndex,
        groupText = groupText,
        orientation = orientation,
    )

    @Test
    fun `wrapped paragraph lines stay one sentence`() {
        val text = "今日は友達と一緒に公園へ行きました"
        val l1 = line("今日は友達と一緒に", 20, 100, 200, 122, text)
        val l2 = line("公園へ行きました", 20, 124, 150, 146, text)
        val cut = OcrSentenceCutter.cut(text, l2, 0, listOf(l1, l2))
        assertEquals(text, cut)
        val cutMid = OcrSentenceCutter.cut(text, l1, 5, listOf(l1, l2))
        assertEquals(text, cutMid)
    }

    @Test
    fun `game menu rows split into two sentences and include same-row items`() {
        val text = "Dはじめからホームページごっこ"
        val row1 = line("Dはじめから", 80, 100, 230, 125, text)
        val row2a = line("ホームページ", 95, 128, 220, 153, text)
        val row2b = line("ごっこ", 228, 128, 300, 153, text)
        val lines = listOf(row1, row2a, row2b)

        assertEquals("Dはじめから", OcrSentenceCutter.cut(text, row1, 1, lines))
        assertEquals("ホームページごっこ", OcrSentenceCutter.cut(text, row2a, 0, lines))
        assertEquals("ホームページごっこ", OcrSentenceCutter.cut(text, row2b, 0, lines))
    }

    @Test
    fun `centered standalone rows split even without side-by-side items`() {
        val text = "はじめからホームページごっこ"
        val row1 = line("はじめから", 140, 100, 260, 124, text)
        val row2 = line("ホームページごっこ", 100, 128, 300, 152, text)
        val lines = listOf(row1, row2)
        assertEquals("はじめから", OcrSentenceCutter.cut(text, row1, 0, lines))
        assertEquals("ホームページごっこ", OcrSentenceCutter.cut(text, row2, 0, lines))
    }

    @Test
    fun `wide vertical gaps split stacked labels`() {
        val text = "保存する設定を開く"
        val row1 = line("保存する", 20, 100, 140, 125, text)
        val row2 = line("設定を開く", 20, 170, 160, 195, text)
        assertEquals("保存する", OcrSentenceCutter.cut(text, row1, 0, listOf(row1, row2)))
        assertEquals("設定を開く", OcrSentenceCutter.cut(text, row2, 0, listOf(row1, row2)))
    }

    @Test
    fun `closing quotes and brackets stay with the sentence that ends`() {
        val text = "「行く。」次です。"
        val l = line(text, 10, 10, 400, 40, text)
        assertEquals("次です。", OcrSentenceCutter.cut(text, l, 6, listOf(l)))
        assertEquals("「行く。」", OcrSentenceCutter.cut(text, l, 1, listOf(l)))
    }

    @Test
    fun `latin decimals and domains do not split sentences`() {
        val text = "Price is 3.14 today. See example.com now."
        val l = line(text, 10, 10, 600, 40, text)
        assertEquals("Price is 3.14 today.", OcrSentenceCutter.cut(text, l, 13, listOf(l)))
        assertEquals("See example.com now.", OcrSentenceCutter.cut(text, l, 35, listOf(l)))
    }

    @Test
    fun `punctuation splits sentences inside a wrapped paragraph`() {
        val text = "今日は晴れです。明日は雨でしょう。"
        val l1 = line("今日は晴れです。", 20, 100, 220, 124, text)
        val l2 = line("明日は雨でしょう。", 20, 128, 220, 152, text)
        assertEquals("今日は晴れです。", OcrSentenceCutter.cut(text, l1, 2, listOf(l1, l2)))
        assertEquals("明日は雨でしょう。", OcrSentenceCutter.cut(text, l2, 2, listOf(l1, l2)))
    }

    @Test
    fun `embedded quoted exclamation continues with attribution in one sentence`() {
        val text = "それをみたまおうのおうじょは、「カーニバルのようせいがきた！」といって" +
            "ちいさなひかりがとまったいえにむかってはしりだしたのでした。"
        val l = line(text, 10, 10, 880, 50, text)
        assertEquals(text, OcrSentenceCutter.cut(text, l, 3, listOf(l)))
        // Adjacent quoted sentences still split at the closing quote.
        val two = "「おはよう！」「元気？」"
        val l2 = line(two, 10, 10, 400, 40, two)
        assertEquals("「おはよう！」", OcrSentenceCutter.cut(two, l2, 2, listOf(l2)))
        assertEquals("「元気？」", OcrSentenceCutter.cut(two, l2, 8, listOf(l2)))
        // Attribution after a short quote stays whole.
        val attr = "「行く？」と聞いた。"
        val l3 = line(attr, 10, 10, 300, 40, attr)
        assertEquals(attr, OcrSentenceCutter.cut(attr, l3, 5, listOf(l3)))
    }

    @Test
    fun `vertical columns keep the group sentence for punctuation splitting`() {
        val text = "四つ葉のクローバー"
        val c1 = line("四つ葉の", 300, 50, 326, 180, text, orientation = TextOrientation.VERTICAL)
        val c2 = line("クローバー", 260, 50, 286, 200, text, orientation = TextOrientation.VERTICAL)
        // No sentence punctuation: the vertical bubble stays one sentence.
        assertEquals(text, OcrSentenceCutter.cut(text, c1, 1, listOf(c1, c2)))
    }
}
