package com.huabi.lens.ui.reader

import com.huabi.lens.language.TokenSpan
import com.huabi.lens.ocr.ReaderOcrCharInput
import com.huabi.lens.ocr.ReaderOcrLineInput
import com.huabi.lens.ocr.ReaderOcrPageBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Layout stress cases for OCR box building and OCR sentence grouping on
 * synthetic manga pages: vertical columns read right-to-left, horizontal
 * wrapped paragraphs, mixed vertical/horizontal pages, side-by-side and
 * stacked bubbles, multi-sentence vertical bubbles, quotes/ellipses, furigana
 * bands, and Korean/Chinese/English line joining.
 */
@RunWith(RobolectricTestRunner::class)
class ReaderOcrLayoutStressTest {

    private fun rect(l: Float, t: Float, r: Float, b: Float) = ReaderOcrRect(l, t, r, b)

    private fun token(text: String) = TokenSpan(surface = text, lookupForm = text, reading = null)

    private fun word(text: String, rect: ReaderOcrRect) = ReaderOcrWordBox(
        text = text,
        lookupForm = text,
        reading = "",
        token = token(text),
        rect = rect,
    )

    private fun line(
        text: String,
        rect: ReaderOcrRect,
        vertical: Boolean = false,
        groupIndex: Int = 0,
        hitWords: List<String> = listOf(text),
    ) = ReaderOcrLineBox(
        text = text,
        rect = rect,
        vertical = vertical,
        words = hitWords.map { word(it, rect) },
        groupIndex = groupIndex,
    )

    private fun page(vararg lines: ReaderOcrLineBox) = ReaderOcrPage(
        pageIndex = 0,
        imageWidth = 1000,
        imageHeight = 1500,
        lines = lines.toList(),
    )

    private fun charBoxes(
        text: String,
        left: Float,
        top: Float,
        width: Float,
        stepY: Float,
        cellHeight: Float,
    ): List<ReaderOcrCharInput> = text.mapIndexed { i, c ->
        val y = top + i * stepY
        ReaderOcrCharInput(c.toString(), left, y, left + width, y + cellHeight, i)
    }

    // ── Vertical columns and RTL reading order ────────────────────────────

    @Test
    fun `vertical 3 columns read right to left even when lines arrive left to right`() {
        val right = line(
            "今日は友達と",
            rect(420f, 80f, 460f, 300f),
            vertical = true,
            groupIndex = 0,
            hitWords = listOf("今日"),
        )
        val middle = line(
            "一緒に公園へ",
            rect(360f, 90f, 400f, 320f),
            vertical = true,
            groupIndex = 0,
            hitWords = listOf("公園"),
        )
        val left = line(
            "行きました。",
            rect(300f, 100f, 340f, 340f),
            vertical = true,
            groupIndex = 0,
            hitWords = listOf("行き"),
        )
        // Deliberately listed left-to-right; reading order must still be RTL.
        val page = page(left, middle, right)
        val expected = "今日は友達と一緒に公園へ行きました。"
        assertEquals(expected, ReaderOcrSentence.sentenceFor(page, right.words.first()))
        assertEquals(expected, ReaderOcrSentence.sentenceFor(page, middle.words.first()))
        assertEquals(expected, ReaderOcrSentence.sentenceFor(page, left.words.first()))
    }

    @Test
    fun `vertical 3 columns without OCR groups still join and read right to left`() {
        val right = line(
            "今日は友達と",
            rect(420f, 80f, 460f, 300f),
            vertical = true,
            groupIndex = -1,
        )
        val middle = line(
            "一緒に公園へ",
            rect(360f, 90f, 400f, 320f),
            vertical = true,
            groupIndex = -1,
        )
        val left = line(
            "行きました。",
            rect(300f, 100f, 340f, 340f),
            vertical = true,
            groupIndex = -1,
            hitWords = listOf("行き"),
        )
        val page = page(left, middle, right)
        assertEquals(
            "今日は友達と一緒に公園へ行きました。",
            ReaderOcrSentence.sentenceFor(page, left.words.first()),
        )
    }

    @Test
    fun `vertical bubble with several sentences splits on punctuation and keeps quotes`() {
        val right = line(
            "おはよう。",
            rect(420f, 80f, 450f, 180f),
            vertical = true,
            groupIndex = 0,
            hitWords = listOf("おはよう"),
        )
        val middle = line(
            "元気ですか？",
            rect(370f, 85f, 400f, 220f),
            vertical = true,
            groupIndex = 0,
            hitWords = listOf("元気", "ですか"),
        )
        val left = line(
            "またね。",
            rect(320f, 90f, 350f, 190f),
            vertical = true,
            groupIndex = 0,
            hitWords = listOf("またね"),
        )
        val page = page(right, middle, left)
        assertEquals("おはよう。", ReaderOcrSentence.sentenceFor(page, right.words.first()))
        assertEquals("元気ですか？", ReaderOcrSentence.sentenceFor(page, middle.words.first()))
        assertEquals("元気ですか？", ReaderOcrSentence.sentenceFor(page, middle.words.last()))
        assertEquals("またね。", ReaderOcrSentence.sentenceFor(page, left.words.first()))
    }

    @Test
    fun `vertical quote spanning columns keeps its closing bracket and period`() {
        val right = line(
            "「おはよう",
            rect(420f, 80f, 450f, 220f),
            vertical = true,
            groupIndex = 0,
            hitWords = listOf("おはよう"),
        )
        val left = line(
            "ございます。」",
            rect(370f, 90f, 400f, 270f),
            vertical = true,
            groupIndex = 0,
            hitWords = listOf("ございます"),
        )
        // Left column listed first to exercise RTL sorting as well.
        val page = page(left, right)
        val expected = "「おはようございます。」"
        assertEquals(expected, ReaderOcrSentence.sentenceFor(page, right.words.first()))
        assertEquals(expected, ReaderOcrSentence.sentenceFor(page, left.words.first()))
    }

    @Test
    fun `vertical ellipsis ending stays with the quoted sentence`() {
        val line = line(
            "「そんな……！」",
            rect(400f, 80f, 440f, 360f),
            vertical = true,
            groupIndex = 0,
            hitWords = listOf("そんな"),
        )
        assertEquals(
            "「そんな……！」",
            ReaderOcrSentence.sentenceFor(page(line), line.words.first()),
        )
    }

    // ── Horizontal wrapped lines and stacked bubbles ──────────────────────

    @Test
    fun `horizontal wrapped 3 lines combine top to bottom even when listed scrambled`() {
        val l1 = line(
            "今日は友達と一緒に",
            rect(50f, 100f, 430f, 140f),
            groupIndex = 0,
            hitWords = listOf("友達"),
        )
        val l2 = line(
            "公園へ行って",
            rect(50f, 150f, 350f, 190f),
            groupIndex = 0,
            hitWords = listOf("公園"),
        )
        val l3 = line(
            "たくさん遊びました。",
            rect(50f, 200f, 390f, 240f),
            groupIndex = 0,
            hitWords = listOf("遊び"),
        )
        val page = page(l3, l1, l2)
        val expected = "今日は友達と一緒に公園へ行ってたくさん遊びました。"
        val result = ReaderOcrSentence.forBox(page, l3.words.first())!!
        assertEquals(expected, result.sentence)
        assertNull(result.context)
        assertEquals(expected, ReaderOcrSentence.sentenceFor(page, l1.words.first()))
        assertEquals(expected, ReaderOcrSentence.sentenceFor(page, l2.words.first()))
    }

    @Test
    fun `horizontal wrapped lines split across OCR groups continue on particles`() {
        val l1 = line(
            "今日は友達と",
            rect(50f, 400f, 360f, 440f),
            groupIndex = 0,
        )
        val l2 = line(
            "公園へ行って",
            rect(50f, 450f, 330f, 490f),
            groupIndex = 1,
        )
        val l3 = line(
            "遊びました。",
            rect(50f, 500f, 280f, 540f),
            groupIndex = 2,
            hitWords = listOf("遊び"),
        )
        val page = page(l1, l2, l3)
        assertEquals(
            "今日は友達と公園へ行って遊びました。",
            ReaderOcrSentence.sentenceFor(page, l3.words.first()),
        )
    }

    @Test
    fun `horizontal continuation starting with hiragana joins for legacy ungrouped lines`() {
        val l1 = line("彼の名前は太郎", rect(60f, 600f, 360f, 640f), groupIndex = -1)
        val l2 = line(
            "といいます。",
            rect(60f, 650f, 280f, 690f),
            groupIndex = -1,
            hitWords = listOf("とい"),
        )
        val page = page(l1, l2)
        assertEquals(
            "彼の名前は太郎といいます。",
            ReaderOcrSentence.sentenceFor(page, l2.words.first()),
        )
    }

    @Test
    fun `stacked separate bubbles do not merge on a weak hiragana start`() {
        val top = line("またね", rect(80f, 700f, 300f, 740f), groupIndex = 0)
        val bottom = line("あしたも会おう", rect(80f, 790f, 320f, 830f), groupIndex = 1)
        val page = page(top, bottom)
        assertEquals("またね", ReaderOcrSentence.sentenceFor(page, top.words.first()))
        assertEquals("あしたも会おう", ReaderOcrSentence.sentenceFor(page, bottom.words.first()))
    }

    // ── Side-by-side bubbles and mixed pages ──────────────────────────────

    @Test
    fun `side-by-side vertical bubbles stay independent even when the left starts with hiragana`() {
        val right = line(
            "おはよう",
            rect(420f, 80f, 460f, 240f),
            vertical = true,
            groupIndex = 0,
            hitWords = listOf("おはよう"),
        )
        val left = line(
            "がんばって",
            rect(350f, 80f, 390f, 260f),
            vertical = true,
            groupIndex = 1,
            hitWords = listOf("がんばって"),
        )
        val page = page(right, left)
        assertEquals("おはよう", ReaderOcrSentence.sentenceFor(page, right.words.first()))
        assertEquals("がんばって", ReaderOcrSentence.sentenceFor(page, left.words.first()))
    }

    @Test
    fun `side-by-side horizontal bubbles on the same row stay independent`() {
        val a = line("こんにちは", rect(40f, 100f, 280f, 140f), groupIndex = 0)
        val b = line("さようなら", rect(320f, 100f, 560f, 140f), groupIndex = 1)
        val page = page(a, b)
        assertEquals("こんにちは", ReaderOcrSentence.sentenceFor(page, a.words.first()))
        assertEquals("さようなら", ReaderOcrSentence.sentenceFor(page, b.words.first()))
    }

    @Test
    fun `mixed vertical and horizontal bubbles on one page keep their own sentences`() {
        val vRight = line(
            "おはよう",
            rect(420f, 80f, 450f, 220f),
            vertical = true,
            groupIndex = 0,
            hitWords = listOf("おはよう"),
        )
        val vLeft = line(
            "ございます。",
            rect(370f, 90f, 400f, 250f),
            vertical = true,
            groupIndex = 0,
            hitWords = listOf("ございます"),
        )
        val h1 = line(
            "今日はいい天気",
            rect(40f, 100f, 300f, 140f),
            groupIndex = 1,
            hitWords = listOf("天気"),
        )
        val h2 = line(
            "ですね。",
            rect(40f, 150f, 160f, 190f),
            groupIndex = 1,
            hitWords = listOf("です"),
        )
        // Scrambled list order: groups must be assembled independently.
        val page = page(h2, vLeft, h1, vRight)
        assertEquals(
            "おはようございます。",
            ReaderOcrSentence.sentenceFor(page, vRight.words.first()),
        )
        assertEquals(
            "おはようございます。",
            ReaderOcrSentence.sentenceFor(page, vLeft.words.first()),
        )
        assertEquals(
            "今日はいい天気ですね。",
            ReaderOcrSentence.sentenceFor(page, h1.words.first()),
        )
        assertEquals(
            "今日はいい天気ですね。",
            ReaderOcrSentence.sentenceFor(page, h2.words.first()),
        )
    }

    // ── Punctuation, ellipsis and quotes in one OCR block ─────────────────

    @Test
    fun `ellipsis splits the next sentence in the same horizontal OCR group`() {
        val l1 = line(
            "えっと……",
            rect(50f, 300f, 250f, 340f),
            groupIndex = 0,
            hitWords = listOf("えっと"),
        )
        val l2 = line(
            "そうですね。",
            rect(50f, 350f, 260f, 390f),
            groupIndex = 0,
            hitWords = listOf("そう"),
        )
        val page = page(l1, l2)
        assertEquals("えっと……", ReaderOcrSentence.sentenceFor(page, l1.words.first()))
        assertEquals("そうですね。", ReaderOcrSentence.sentenceFor(page, l2.words.first()))
    }

    @Test
    fun `closing quotes stay with the sentence they close`() {
        val l = line(
            "「本当？」次です。",
            rect(50f, 300f, 420f, 340f),
            groupIndex = 0,
            hitWords = listOf("本当", "次"),
        )
        val page = page(l)
        assertEquals("「本当？」", ReaderOcrSentence.sentenceFor(page, l.words.first()))
        assertEquals("次です。", ReaderOcrSentence.sentenceFor(page, l.words.last()))
    }

    // ── Furigana noise exclusion / language spacing ───────────────────────

    @Test
    fun `vertical furigana bands stay outside word boxes and sentence grouping`() {
        val rightText = "おはよう"
        val rightChars = charBoxes(rightText, left = 300f, top = 20f, width = 20f, stepY = 26f, cellHeight = 24f)
        val rightLine = ReaderOcrLineInput(
            text = rightText,
            left = 300f,
            top = 20f,
            right = 340f, // 20px furigana band on the right of the base glyphs
            bottom = 20f + 4 * 26f,
            vertical = true,
            chars = rightChars,
            groupIndex = 0,
        )
        val leftText = "ございます。"
        val leftChars = charBoxes(leftText, left = 240f, top = 30f, width = 20f, stepY = 26f, cellHeight = 24f)
        val leftLine = ReaderOcrLineInput(
            text = leftText,
            left = 240f,
            top = 30f,
            right = 280f, // 20px furigana band on the right of the base glyphs
            bottom = 30f + 6 * 26f,
            vertical = true,
            chars = leftChars,
            groupIndex = 0,
        )
        // Left column listed first; the sentence still has to read RTL.
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0,
            imageWidth = 600,
            imageHeight = 800,
            rawLines = listOf(leftLine, rightLine),
            tokensByLine = listOf(
                listOf(TokenSpan("ございます", "ございます", "ございます"), TokenSpan("。", "。", null)),
                listOf(TokenSpan("おはよう", "おはよう", "おはよう")),
            ),
            engineLabel = "synthetic",
            sourceLang = "ja",
        )
        assertEquals(2, page.lines.size)
        val rightWords = page.lines[1].words
        val leftWords = page.lines[0].words
        assertEquals(listOf("おはよう"), rightWords.map { it.text })
        assertEquals(listOf("ございます。"), leftWords.map { it.text })
        assertEquals("ございます", leftWords.single().lookupForm)
        // No word box reaches into the furigana band beside its base column.
        assertTrue(rightWords.all { it.rect.right <= 320.01f })
        assertTrue(rightWords.all { it.rect.left >= 300f - 0.01f })
        assertTrue(leftWords.all { it.rect.right <= 260.01f })
        assertTrue(leftWords.all { it.rect.left >= 240f - 0.01f })
        assertEquals(
            "おはようございます。",
            ReaderOcrSentence.sentenceFor(page, leftWords.single()),
        )
    }

    @Test
    fun `vertical Chinese counters are not given Japanese readings or merged`() {
        val text = "8月"
        val chars = charBoxes(text, left = 50f, top = 0f, width = 24f, stepY = 26f, cellHeight = 24f)
        val line = ReaderOcrLineInput(
            text = text,
            left = 50f,
            top = 0f,
            right = 74f,
            bottom = 4f * 26f,
            vertical = true,
            chars = chars,
        )
        val page = ReaderOcrPageBuilder.buildPage(
            pageIndex = 0,
            imageWidth = 200,
            imageHeight = 200,
            rawLines = listOf(line),
            tokensByLine = listOf(listOf(TokenSpan("8", "8", null), TokenSpan("月", "月", null))),
            sourceLang = "zh-Hant",
        )
        val words = page.lines.single().words
        assertEquals(listOf("8", "月"), words.map { it.text })
        assertTrue(words.all { it.reading.isEmpty() })
        assertEquals("8月", words.joinToString("") { it.text })
    }

    @Test
    fun `OCR group text spacing follows English Korean Chinese and Japanese rules`() {
        // English wrapped lines: one space between words.
        val en1 = line("This is a long English", rect(50f, 100f, 360f, 140f), hitWords = listOf("long"))
        val en2 = line(
            "sentence wrapped in two lines.",
            rect(50f, 150f, 430f, 190f),
            hitWords = listOf("wrapped"),
        )
        val enPage = page(en1, en2)
        assertEquals(
            "This is a long English sentence wrapped in two lines.",
            ReaderOcrSentence.sentenceFor(enPage, en2.words.first()),
        )

        // Chinese wrapped lines: no artificial spaces.
        val zh1 = line("今天天气非常", rect(50f, 100f, 300f, 140f), hitWords = listOf("天气"))
        val zh2 = line(
            "好，我们去公园吧。",
            rect(50f, 150f, 300f, 190f),
            hitWords = listOf("公园"),
        )
        val zhPage = page(zh1, zh2)
        assertEquals(
            "今天天气非常好，我们去公园吧。",
            ReaderOcrSentence.sentenceFor(zhPage, zh2.words.first()),
        )

        // Korean wrapped lines: a space between the lines.
        val ko1 = line("안녕하세요 여러분", rect(50f, 100f, 300f, 140f), hitWords = listOf("여러분"))
        val ko2 = line(
            "오늘도 좋은 하루예요.",
            rect(50f, 150f, 280f, 190f),
            hitWords = listOf("오늘도"),
        )
        val koPage = page(ko1, ko2)
        assertEquals(
            "안녕하세요 여러분 오늘도 좋은 하루예요.",
            ReaderOcrSentence.sentenceFor(koPage, ko2.words.first()),
        )
    }

    // ── Text-level sentence splitting (CJK / Korean / English) ────────────

    @Test
    fun `Japanese long quoted sentence with ellipsis stays whole until full stop`() {
        val source = "彼は「そんな……無理だ！」と言った。でも、本当は……行きたいんだ。"
        val sentences = ReaderSentences.split(source, "ja")
        assertEquals(
            listOf(
                "彼は「そんな……無理だ！」と言った。",
                "でも、本当は……行きたいんだ。",
            ),
            sentences.map { it.text },
        )
        for (s in sentences) assertEquals(s.text, source.substring(s.start, s.end))
        assertEquals(
            "彼は「そんな……無理だ！」と言った。",
            ReaderSentence.sentenceAt(source, source.indexOf("無理")),
        )
        assertEquals(
            "でも、本当は……行きたいんだ。",
            ReaderSentence.sentenceAt(source, source.indexOf("行き")),
        )
    }

    @Test
    fun `Korean splits on sentences and keeps decimals and spacing`() {
        assertFalse(ReaderSentences.prefersCjkSplitter("ko", "안녕하세요。おはよう。"))
        val source = "안녕하세요. 오늘 날씨가 좋네요! 가격은 3.14달러입니다. 정말요?"
        val sentences = ReaderSentences.split(source, "ko-KR")
        assertEquals(
            listOf(
                "안녕하세요.",
                "오늘 날씨가 좋네요!",
                "가격은 3.14달러입니다.",
                "정말요?",
            ),
            sentences.map { it.text },
        )
        for (s in sentences) assertEquals(s.text, source.substring(s.start, s.end))
    }

    @Test
    fun `Chinese splits without spaces and keeps quoted questions together`() {
        val source = "今天天气很好。我们去公园吧！「真的吗？」他问。"
        val sentences = ReaderSentences.split(source, "zh-CN")
        assertEquals(
            listOf("今天天气很好。", "我们去公园吧！", "「真的吗？」他问。"),
            sentences.map { it.text },
        )
        for (s in sentences) assertEquals(s.text, source.substring(s.start, s.end))
    }

    @Test
    fun `English quotes ellipses and punctuation spacing split cleanly`() {
        val source = "He said \"Hello!\" Then left. Wait... What? Fine."
        val sentences = ReaderSentences.split(source, "en")
        assertEquals(
            listOf(
                "He said \"Hello!\"",
                "Then left.",
                "Wait...",
                "What?",
                "Fine.",
            ),
            sentences.map { it.text },
        )
        for (s in sentences) assertEquals(s.text, source.substring(s.start, s.end))

        val longText = "He said \"Hello!\" Then left. (Really?) Yes."
        assertEquals(
            "He said \"Hello!\"",
            ReaderSentence.sentenceAt(longText, longText.indexOf("Hello")),
        )
        assertEquals(
            "Then left.",
            ReaderSentence.sentenceAt(longText, longText.indexOf("Then")),
        )
        assertEquals(
            "(Really?)",
            ReaderSentence.sentenceAt(longText, longText.indexOf("Really")),
        )
        assertEquals(
            "Yes.",
            ReaderSentence.sentenceAt(longText, longText.indexOf("Yes")),
        )
    }
}
