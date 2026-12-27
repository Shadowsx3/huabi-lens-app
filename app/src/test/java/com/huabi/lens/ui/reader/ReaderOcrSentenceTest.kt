package com.huabi.lens.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReaderOcrSentenceTest {
    private fun rect(l: Float, t: Float, r: Float, b: Float) = ReaderOcrRect(l, t, r, b)

    private fun word(
        text: String,
        rect: ReaderOcrRect,
    ): ReaderOcrWordBox = ReaderOcrWordBox(
        text = text,
        lookupForm = text,
        reading = "",
        token = com.huabi.lens.language.TokenSpan(surface = text, lookupForm = text, reading = null),
        rect = rect,
    )

    private fun line(
        text: String,
        rect: ReaderOcrRect,
        words: List<ReaderOcrWordBox>,
        groupIndex: Int = 0,
        vertical: Boolean = false,
    ) = ReaderOcrLineBox(text = text, rect = rect, vertical = vertical, words = words, groupIndex = groupIndex)

    private fun page(vararg lines: ReaderOcrLineBox) = ReaderOcrPage(
        pageIndex = 0,
        imageWidth = 1000,
        imageHeight = 1500,
        lines = lines.toList(),
    )

    @Test
    fun `wrapped bubble lines stay one full sentence`() {
        val l1Rect = rect(40f, 100f, 400f, 150f)
        val l2Rect = rect(40f, 160f, 330f, 210f)
        val l1 = line("今日は友達と一緒に", l1Rect, listOf(word("今日", rect(40f, 100f, 120f, 150f))))
        val l2 = line("公園へ行きました", l2Rect, listOf(word("公園", rect(40f, 160f, 140f, 210f))))
        val hit = l2.words.first()
        assertEquals("今日は友達と一緒に公園へ行きました", ReaderOcrSentence.sentenceFor(page(l1, l2), hit))
    }

    @Test
    fun `separate menu rows give different sentences`() {
        val row1 = line(
            "はじめから",
            rect(120f, 200f, 300f, 240f),
            listOf(word("はじめ", rect(120f, 200f, 220f, 240f))),
        )
        val row2 = line(
            "ホームページごっこ",
            rect(100f, 260f, 340f, 300f),
            listOf(word("ホームページ", rect(100f, 260f, 260f, 300f))),
        )
        val page = page(row1, row2)
        assertEquals("はじめから", ReaderOcrSentence.sentenceFor(page, row1.words.first()))
        assertEquals("ホームページごっこ", ReaderOcrSentence.sentenceFor(page, row2.words.first()))
    }

    @Test
    fun `different OCR groups never share a sentence`() {
        val g0 = line(
            "一つ目の文です。",
            rect(40f, 100f, 300f, 140f),
            listOf(word("一つ目", rect(40f, 100f, 140f, 140f))),
            groupIndex = 0,
        )
        val g1 = line(
            "二つ目の文です。",
            rect(40f, 300f, 300f, 340f),
            listOf(word("二つ目", rect(40f, 300f, 140f, 340f))),
            groupIndex = 1,
        )
        val page = page(g0, g1)
        assertEquals("一つ目の文です。", ReaderOcrSentence.sentenceFor(page, g0.words.first()))
        assertEquals("二つ目の文です。", ReaderOcrSentence.sentenceFor(page, g1.words.first()))
    }

    @Test
    fun `vertical bubble columns combine in reading order`() {
        val c1 = line(
            "四つ葉の",
            rect(400f, 80f, 440f, 260f),
            listOf(word("四つ葉", rect(400f, 80f, 440f, 220f))),
            vertical = true,
        )
        val c2 = line(
            "クローバー",
            rect(330f, 80f, 370f, 320f),
            listOf(word("クローバー", rect(330f, 80f, 370f, 320f))),
            vertical = true,
        )
        val page = page(c1, c2)
        assertEquals("四つ葉のクローバー", ReaderOcrSentence.sentenceFor(page, c1.words.first()))
    }

    @Test
    fun `wrapped line split into another OCR group still joins when it continues`() {
        val l1 = line(
            "ページ4の",
            rect(95f, 768f, 330f, 820f),
            listOf(word("ページ", rect(95f, 768f, 220f, 820f))),
            groupIndex = 0,
        )
        val l2 = line(
            "テストです。",
            rect(95f, 860f, 380f, 912f),
            listOf(word("テスト", rect(95f, 860f, 240f, 912f))),
            groupIndex = 1,
        )
        val page = page(l1, l2)
        val result = ReaderOcrSentence.forBox(page, l1.words.first())!!
        assertEquals("ページ4のテストです。", result.sentence)
        assertEquals("ページ4のテストです。", result.context ?: result.sentence)
    }

    @Test
    fun `separate menu rows in different groups do not join`() {
        val l1 = line(
            "はじめから",
            rect(120f, 200f, 300f, 240f),
            listOf(word("はじめ", rect(120f, 200f, 220f, 240f))),
            groupIndex = 0,
        )
        val l2 = line(
            "ホームページごっこ",
            rect(100f, 420f, 340f, 460f),
            listOf(word("ホームページ", rect(100f, 420f, 260f, 460f))),
            groupIndex = 1,
        )
        val page = page(l1, l2)
        assertEquals("はじめから", ReaderOcrSentence.sentenceFor(page, l1.words.first()))
        assertEquals("ホームページごっこ", ReaderOcrSentence.sentenceFor(page, l2.words.first()))
    }

    @Test
    fun `wider context keeps the block for sentence extension`() {
        val l1 = line(
            "最初の文です。二番目の",
            rect(95f, 200f, 420f, 252f),
            listOf(word("二番目", rect(260f, 200f, 370f, 252f))),
            groupIndex = 0,
        )
        val l2 = line(
            "文です。",
            rect(95f, 264f, 230f, 316f),
            listOf(word("文", rect(95f, 264f, 150f, 316f))),
            groupIndex = 0,
        )
        val page = page(l1, l2)
        val result = ReaderOcrSentence.forBox(page, l1.words.first())!!
        assertEquals("二番目の文です。", result.sentence)
        assertEquals("最初の文です。二番目の文です。", result.context)
    }
}
