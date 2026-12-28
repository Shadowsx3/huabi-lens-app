package com.huabi.lens.language

import com.huabi.lens.ui.GbaSentenceEnds
import com.huabi.lens.ui.OcrSentenceCutter
import com.huabi.lens.ui.SentenceEditSuggestions
import com.huabi.lens.ui.SentenceSuggestionPlacement
import com.huabi.lens.ui.emulator.GbaSentenceSplitter
import com.huabi.lens.ui.reader.ReaderSentence
import com.huabi.lens.ui.reader.ReaderSentences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Regression and property audit of every sentence detector surface for the
 * four primary source languages (Japanese, Korean, Chinese, Thai) plus a
 * secondary English guard: [JapaneseSentenceSplitter], [SentenceBoundaries],
 * [ReaderSentences], [ReaderSentence], [OcrSentenceCutter],
 * [GbaSentenceSplitter], [GbaSentenceEnds] and [SentenceEditSuggestions].
 * Pure JVM, deterministic seeds, no Android/Robolectric dependencies.
 */
class SentenceDetectionAuditTest {

    // ── helpers ───────────────────────────────────────────────────────────

    private fun ja(text: String): List<String> = JapaneseSentenceSplitter.split(text).map { it.text }

    private fun br(
        text: String,
        breakOnNewline: Boolean = false,
        ellipsisAsBoundary: Boolean = false,
    ): List<String> = SentenceBoundaries.ranges(
        text,
        breakOnNewline = breakOnNewline,
        ellipsisAsBoundary = ellipsisAsBoundary,
    ).map { text.substring(it) }

    private fun rd(text: String, code: String = ""): List<String> =
        ReaderSentences.split(text, code).map { it.text }

    private fun gba(text: String): List<String> =
        GbaSentenceSplitter.splitRanges(text).map { text.substring(it) }

    private fun assertSlicesExact(source: String, slices: List<SentenceSlice>) {
        var previousEnd = 0
        val covered = BooleanArray(source.length)
        for (slice in slices) {
            assertTrue("slice must be non-empty: <$source>", slice.end > slice.start)
            assertTrue("slice start ordered: <$source>", slice.start >= previousEnd)
            assertTrue("slice bounds: <$source>", slice.end <= source.length)
            assertEquals("slice text matches offsets: <$source>", slice.text, source.substring(slice.start, slice.end))
            assertFalse("slice start trimmed: <$source>", slice.text.first().isWhitespace())
            assertFalse("slice end trimmed: <$source>", slice.text.last().isWhitespace())
            for (i in slice.start until slice.end) covered[i] = true
            previousEnd = slice.end
        }
        assertCovered(source, covered)
    }

    private fun assertRangesExact(source: String, ranges: List<IntRange>, from: Int = 0, to: Int = source.length) {
        var previousEnd = from
        val covered = BooleanArray(source.length)
        for (range in ranges) {
            assertTrue("range non-empty: <$source>", !range.isEmpty())
            assertTrue("range ordered: $range after $previousEnd <$source>", range.first >= previousEnd)
            assertTrue("range inside [$from,$to): $range <$source>", range.first >= from && range.last < to)
            assertFalse("range start trimmed: <$source>", source[range.first].isWhitespace())
            assertFalse("range end trimmed: <$source>", source[range.last].isWhitespace())
            for (i in range) covered[i] = true
            previousEnd = range.last + 1
        }
        for (i in from until to) {
            if (!source[i].isWhitespace()) assertTrue("index $i covered: <$source>", covered[i])
        }
        for (i in 0 until from) assertFalse("no coverage before start: <$source>", covered[i])
        for (i in to until source.length) assertFalse("no coverage after end: <$source>", covered[i])
    }

    private fun assertCovered(source: String, covered: BooleanArray) {
        for (i in source.indices) {
            if (!source[i].isWhitespace()) assertTrue("non-whitespace index $i covered: <$source>", covered[i])
        }
    }

    private fun assertThaiEnds(text: String, vararg expected: String) {
        val ends = OcrSentenceCutter.sentenceEnds(text)
        assertEquals(expected.toList(), ends.map { text.substring(0, it) })
    }

    /** Trimmed sentence ranges reconstructed from raw end offsets plus tail. */
    private fun rangesFromEnds(text: String, ends: List<Int>): List<IntRange> {
        val out = ArrayList<IntRange>()
        var cursor = 0
        fun emit(from: Int, to: Int) {
            var a = from.coerceIn(0, text.length)
            var b = to.coerceIn(a, text.length)
            while (a < b && text[a].isWhitespace()) a++
            while (b > a && text[b - 1].isWhitespace()) b--
            if (b > a) out.add(a until b)
        }
        for (e in ends) {
            if (e <= cursor) continue
            emit(cursor, e)
            cursor = e
        }
        emit(cursor, text.length)
        return out
    }

    // ── Japanese ──────────────────────────────────────────────────────────

    @Test
    fun `japanese straight double quotes are balanced with attribution and continuation`() {
        assertEquals(listOf("\"真的吗？\"他问。"), ja("\"真的吗？\"他问。"))
        assertEquals(listOf("\"真的吗？\"他问。"), br("\"真的吗？\"他问。"))
        assertEquals(listOf("彼は\"本当？\"と聞いた。"), ja("彼は\"本当？\"と聞いた。"))
        assertEquals(listOf("彼は\"本当？\"と聞いた。"), br("彼は\"本当？\"と聞いた。"))
        assertEquals(listOf("他说：\"你好！\"然后走了。"), ja("他说：\"你好！\"然后走了。"))
        assertEquals(listOf("他说：\"你好！\"然后走了。"), br("他说：\"你好！\"然后走了。"))
        assertEquals(listOf("\"你好！\"", "然后走了。"), ja("\"你好！\"然后走了。"))
        assertEquals(listOf("\"你好！\"", "然后走了。"), br("\"你好！\"然后走了。"))
        // An unmatched straight quote stays a literal and cannot swallow the
        // rest of the paragraph.
        assertEquals(listOf("彼は\"と言った。", "次。"), ja("彼は\"と言った。次。"))
        assertEquals(listOf("彼は\"と言った。", "次。"), br("彼は\"と言った。次。"))
        // Adjacent straight-quoted utterances still split.
        assertEquals(listOf("\"おはよう！\"", "\"元気？\""), ja("\"おはよう！\"\"元気？\""))
        assertEquals(listOf("\"おはよう！\"", "\"元気？\""), br("\"おはよう！\"\"元気？\""))
    }

    @Test
    fun `japanese nested quotes attributes and parenthetical terminals stay balanced`() {
        assertEquals(
            listOf("「彼は『行く。』と言った。」", "次。"),
            ja("「彼は『行く。』と言った。」次。"),
        )
        assertEquals(
            listOf("『彼は「行く。」と言った。』", "次。"),
            ja("『彼は「行く。」と言った。』次。"),
        )
        assertEquals(listOf("「A（B。）C」", "次。"), ja("「A（B。）C」次。"))
        assertEquals(listOf("「A（B。）C」", "次。"), br("「A（B。）C」次。"))
        assertEquals(listOf("「本当？そうなの」", "次。"), ja("「本当？そうなの」次。"))
        assertEquals(listOf("「本当？そうなの」", "次。"), br("「本当？そうなの」次。"))
        assertEquals(listOf("「行く。」", "次。"), ja("「行く。」次。"))
        assertEquals(listOf("「行く。」", "次。"), br("「行く。」次。"))
        assertEquals(listOf("彼は「行く。」と言った。", "次。"), ja("彼は「行く。」と言った。次。"))
        assertEquals(listOf("彼は「行く。」と言った。", "次。"), br("彼は「行く。」と言った。次。"))
    }

    @Test
    fun `japanese quote continuation punctuation follows shared binders`() {
        assertEquals(listOf("「行く。」、次。"), ja("「行く。」、次。"))
        assertEquals(listOf("「行く。」、次。"), br("「行く。」、次。"))
        assertEquals(listOf("「え？」…「そう。」"), ja("「え？」…「そう。」"))
        assertEquals(listOf("「え？」…「そう。」"), br("「え？」…「そう。」"))
        assertEquals(listOf("「行く。」…次。"), ja("「行く。」…次。"))
        assertEquals(listOf("「行く。」…次。"), br("「行く。」…次。"))
        assertEquals(listOf("「おはよう！」", "「元気？」"), ja("「おはよう！」「元気？」"))
        assertEquals(listOf("「え？」！", "「そう。」"), ja("「え？」！「そう。」"))
        // けど is not a binder: a new sentence starts after the quote.
        assertEquals(listOf("彼は「行く。」", "けど？"), ja("彼は「行く。」けど？"))
        assertEquals(listOf("彼は「行く。」", "けど？"), br("彼は「行く。」けど？"))
        // Ellipses never end a sentence on their own.
        assertEquals(
            listOf("「どうして……」と彼は言った。", "次の文。"),
            ja("「どうして……」と彼は言った。次の文。"),
        )
    }

    @Test
    fun `japanese urls decimals versions and fullwidth decimal survive`() {
        assertEquals(
            listOf("詳しくはhttps://example.com/?q=1&x=2をご覧ください。", "次。"),
            ja("詳しくはhttps://example.com/?q=1&x=2をご覧ください。次。"),
        )
        assertEquals(
            listOf("詳しくはhttps://example.com/?q=1&x=2をご覧ください。", "次。"),
            br("詳しくはhttps://example.com/?q=1&x=2をご覧ください。次。"),
        )
        assertEquals(
            listOf("user@example.com?subject=hi を見て。", "次。"),
            ja("user@example.com?subject=hi を見て。次。"),
        )
        assertEquals(
            listOf("user@example.com?subject=hi を見て。", "次。"),
            br("user@example.com?subject=hi を見て。次。"),
        )
        assertEquals(listOf("価格は3.14ドルです。", "次の文。"), ja("価格は3.14ドルです。次の文。"))
        assertEquals(listOf("３．１４円です。", "次。"), ja("３．１４円です。次。"))
        assertEquals(listOf("３．１４円です。", "次。"), br("３．１４円です。次。"))
        assertEquals(listOf("Ver.1.2は公開された。", "次。"), ja("Ver.1.2は公開された。次。"))
    }

    @Test
    fun `japanese emoji surrogate pairs crlf and whitespace keep exact offsets`() {
        val emoji = "😊「あ！」😊次。"
        val slices = JapaneseSentenceSplitter.split(emoji)
        assertEquals(listOf("😊「あ！」", "😊次。"), slices.map { it.text })
        assertSlicesExact(emoji, slices)

        val rare = "𠮷野家に行く。次。"
        val rareSlices = JapaneseSentenceSplitter.split(rare)
        assertEquals(listOf("𠮷野家に行く。", "次。"), rareSlices.map { it.text })
        assertSlicesExact(rare, rareSlices)

        assertEquals(listOf("「行く。」", "次。"), ja("「行く。」\r\n次。"))
        assertEquals(listOf("「行く。」", "次。"), ja("「行く。」\r次。"))
        assertEquals(listOf("第一段落。", "第二段落！"), ja("第一段落。\r\n\r\n第二段落！\r\n"))
        val spaced = "\u3000今日はいい天気だ。\u3000明日は雨だ。 \n\n"
        val spacedSlices = JapaneseSentenceSplitter.split(spaced)
        assertEquals(listOf("今日はいい天気だ。", "明日は雨だ。"), spacedSlices.map { it.text })
        assertSlicesExact(spaced, spacedSlices)
        assertEquals(1, spacedSlices[0].start)
    }

    // ── Chinese ───────────────────────────────────────────────────────────

    @Test
    fun `chinese mid-sentence curly quotes continue and sentence-start quotes split`() {
        assertEquals(listOf("他说：“你好！”然后走了。"), ja("他说：“你好！”然后走了。"))
        assertEquals(listOf("他说：“你好！”然后走了。"), br("他说：“你好！”然后走了。"))
        assertEquals(listOf("他说：“《西游记》很有意思。”然后笑了。"), br("他说：“《西游记》很有意思。”然后笑了。"))
        assertEquals(
            listOf("“你好！”", "然后走了。", "“再见！”"),
            ja("“你好！”然后走了。“再见！”"),
        )
        assertEquals(
            listOf("“你好！”", "然后走了。", "“再见！”"),
            br("“你好！”然后走了。“再见！”"),
        )
        assertEquals(
            listOf("“你好！”他说。", "“再见！”"),
            ja("“你好！”他说。“再见！”"),
        )
        assertEquals(
            listOf("“你好！”他说。", "“再见！”"),
            br("“你好！”他说。“再见！”"),
        )
        assertEquals(
            listOf("他问：“为什么？”我说：“不知道。”"),
            ja("他问：“为什么？”我说：“不知道。”"),
        )
        assertEquals(
            listOf("他问：“为什么？”我说：“不知道。”"),
            br("他问：“为什么？”我说：“不知道。”"),
        )
        assertEquals(
            listOf("“为什么？”他问。", "“不知道。”我说。"),
            br("“为什么？”他问。“不知道。”我说。"),
        )
    }

    @Test
    fun `chinese attribution scans suppress common non-reporting words`() {
        assertEquals(listOf("“真的吗？”他问。"), ja("“真的吗？”他问。"))
        assertEquals(listOf("“真的吗？”他问。"), br("“真的吗？”他问。"))
        assertEquals(listOf("「真的吗？」他问。"), br("「真的吗？」他问。"))
        assertEquals(listOf("\"真的吗？\"他问。"), ja("\"真的吗？\"他问。"))
        assertEquals(listOf("\"真的吗？\"他问。"), br("\"真的吗？\"他问。"))
        assertEquals(listOf("“你好！”他笑着说。"), br("“你好！”他笑着说。"))
        assertEquals(listOf("“你好！”他笑道。"), br("“你好！”他笑道。"))
        assertEquals(listOf("“你好！”他问道。"), br("“你好！”他问道。"))
        assertEquals(listOf("“你好！”他答道。"), br("“你好！”他答道。"))
        // 知道 / 问题 / 答案 / 小说 / 说明 contain marker characters but are new sentences.
        assertEquals(listOf("“真的吗？”", "知道了吗？"), ja("“真的吗？”知道了吗？"))
        assertEquals(listOf("“真的吗？”", "知道了吗？"), br("“真的吗？”知道了吗？"))
        assertEquals(listOf("“你好！”", "问题很严重。"), ja("“你好！”问题很严重。"))
        assertEquals(listOf("“你好！”", "问题很严重。"), br("“你好！”问题很严重。"))
        assertEquals(listOf("“你好！”", "答案很简单。"), br("“你好！”答案很简单。"))
        assertEquals(listOf("“你好！”", "小说很有意思。"), br("“你好！”小说很有意思。"))
        assertEquals(listOf("“你好！”", "说明了一切。"), br("“你好！”说明了一切。"))
        assertEquals(listOf("\"你好！\"", "知道了吗？"), ja("\"你好！\"知道了吗？"))
        assertEquals(listOf("\"你好！\"", "知道了吗？"), br("\"你好！\"知道了吗？"))
    }

    @Test
    fun `chinese book titles letters fullwidth decimals and urls`() {
        assertEquals(listOf("《西游记》是我最喜欢的书。", "下一句。"), ja("《西游记》是我最喜欢的书。下一句。"))
        assertEquals(listOf("《西游记》是我最喜欢的书。", "下一句。"), br("《西游记》是我最喜欢的书。下一句。"))
        assertEquals(listOf("他说：“《西游记》很有意思。”然后笑了。"), ja("他说：“《西游记》很有意思。”然后笑了。"))
        assertEquals(listOf("价格是3．14元。", "下一句。"), ja("价格是3．14元。下一句。"))
        assertEquals(listOf("价格是3．14元。", "下一句。"), br("价格是3．14元。下一句。"))
        assertEquals(listOf("价格是3.14元。", "下一句。"), ja("价格是3.14元。下一句。"))
        assertEquals(listOf("见 http://example.com/?a=1。", "下一句。"), ja("见 http://example.com/?a=1。下一句。"))
        assertEquals(listOf("见 http://example.com/?a=1。", "下一句。"), br("见 http://example.com/?a=1。下一句。"))
        assertEquals(listOf("你好……。", "下一句！"), ja("你好……。下一句！"))
        assertEquals(listOf("真的吗？！", "是的。"), ja("真的吗？！是的。"))
    }

    // ── Korean ────────────────────────────────────────────────────────────

    @Test
    fun `korean unspaced periods split on hangul while decimals and versions stay`() {
        assertEquals(listOf("안녕하세요.", "오늘 날씨가 좋아요."), br("안녕하세요.오늘 날씨가 좋아요."))
        assertEquals(listOf("안녕하세요.", "오늘 날씨가 좋아요."), rd("안녕하세요.오늘 날씨가 좋아요.", "ko"))
        assertEquals(listOf("안녕하세요.", "오늘 날씨가 좋아요."), gba("안녕하세요.오늘 날씨가 좋아요."))
        assertEquals(listOf("가.", "나.", "다."), br("가.나.다."))
        assertEquals(listOf("1.", "첫째.", "둘째."), br("1.첫째.둘째."))
        assertEquals(listOf("한국어.", "영어."), br("한국어.영어."))
        assertEquals(listOf("가격은 3.14달러입니다.", "다음."), br("가격은 3.14달러입니다. 다음."))
        assertEquals(listOf("가격은 3.14달러입니다"), br("가격은 3.14달러입니다"))
        assertEquals(listOf("버전 1.2.3입니다.", "다음."), br("버전 1.2.3입니다. 다음."))
        assertEquals(listOf("192.168.0.1"), br("192.168.0.1"))
        assertEquals(listOf("ㅋㅋㅋㅋ.", "진짜?"), br("ㅋㅋㅋㅋ. 진짜?"))
        assertEquals(listOf("ㅋㅋㅋ 진짜?", "웃겨!!"), br("ㅋㅋㅋ 진짜? 웃겨!!"))
        assertEquals(listOf("안녕하세요...", "오늘 날씨가 좋아요."), br("안녕하세요... 오늘 날씨가 좋아요."))
        assertEquals(listOf("안녕하세요...오늘 날씨가 좋아요."), br("안녕하세요...오늘 날씨가 좋아요."))
        assertEquals(listOf("안녕하세요…오늘"), br("안녕하세요…오늘"))
    }

    @Test
    fun `korean urls emails domains and abbreviations are not split`() {
        assertEquals(
            listOf("https://example.com/a?b=1 입니다.", "다음."),
            br("https://example.com/a?b=1 입니다. 다음."),
        )
        assertEquals(
            listOf("example.com입니다.", "다음."),
            br("example.com입니다. 다음."),
        )
        assertEquals(
            listOf("user@example.com에게 보냈다.", "다음."),
            br("user@example.com에게 보냈다. 다음."),
        )
        assertEquals(
            listOf("user@example.com?subject=hi 에게 보냈다.", "다음."),
            rd("user@example.com?subject=hi 에게 보냈다. 다음.", "ko"),
        )
        assertEquals(listOf("Dr. Smith 씨가 왔습니다.", "다음."), br("Dr. Smith 씨가 왔습니다. 다음."))
        assertEquals(listOf("J. K. Rowling 씨입니다."), br("J. K. Rowling 씨입니다."))
    }

    @Test
    fun `korean quote attributions with direct quotative particles and speech verbs stay whole`() {
        assertEquals(listOf("\"안녕하세요!\" 그가 말했다."), br("\"안녕하세요!\" 그가 말했다."))
        assertEquals(listOf("\"안녕하세요!\"라고 그가 말했다."), br("\"안녕하세요!\"라고 그가 말했다."))
        assertEquals(listOf("\"안녕하세요!\" 라고 그가 말했다."), br("\"안녕하세요!\" 라고 그가 말했다."))
        assertEquals(listOf("\"가지 마!\"하고 소리쳤다."), br("\"가지 마!\"하고 소리쳤다."))
        assertEquals(listOf("\"정말?\" 하고 물었다."), br("\"정말?\" 하고 물었다."))
        assertEquals(listOf("\"좋아!\"라며 웃었다."), br("\"좋아!\"라며 웃었다."))
        assertEquals(listOf("\"좋아!\"이라고 말했다."), br("\"좋아!\"이라고 말했다."))
        assertEquals(listOf("\"정말?\"라고 그녀가 물었다."), br("\"정말?\"라고 그녀가 물었다."))
        assertEquals(
            listOf("그는 \"좋아.\"라고 말했다.", "그리고 갔다."),
            br("그는 \"좋아.\"라고 말했다. 그리고 갔다."),
        )
        assertEquals(
            listOf("그녀는 \"정말?\" 하고 놀랐다.", "다음."),
            br("그녀는 \"정말?\" 하고 놀랐다. 다음."),
        )
        assertEquals(
            listOf("나는 \"할 수 있어!\"라고 외쳤다.", "다음."),
            br("나는 \"할 수 있어!\"라고 외쳤다. 다음."),
        )
        assertEquals(listOf("그가 말했다: \"안녕!\" 그리고 갔다."), br("그가 말했다: \"안녕!\" 그리고 갔다."))
        assertEquals(listOf("그는 (정말?) 물었다."), br("그는 (정말?) 물었다."))
        assertEquals(listOf("(정말?) 물었다."), br("(정말?) 물었다."))
        assertEquals(listOf("“안녕!” 그가 말했다."), br("“안녕!” 그가 말했다."))
        assertEquals(listOf("「안녕!」 그가 말했다."), br("「안녕!」 그가 말했다."))
    }

    @Test
    fun `korean non-attribution follow-ups still split and offsets stay exact`() {
        assertEquals(listOf("\"안녕!\"", "그리고 갔다."), br("\"안녕!\" 그리고 갔다."))
        assertEquals(listOf("\"안녕!\"", "하지만 갔다."), br("\"안녕!\" 하지만 갔다."))
        assertEquals(listOf("\"안녕!\"", "하늘을 봤다."), br("\"안녕!\" 하늘을 봤다."))
        assertEquals(listOf("\"안녕!\"", "대학에 갔다."), br("\"안녕!\" 대학에 갔다."))
        assertEquals(listOf("\"안녕!\"", "\"잘 가!\""), br("\"안녕!\" \"잘 가!\""))
        assertEquals(listOf("(정말?)", "좋아."), br("(정말?) 좋아."))

        val source = "\"안녕하세요!\"라고 그가 말했다. 오늘 날씨가 좋아요. 가격은 3.14달러입니다."
        val ranges = SentenceBoundaries.ranges(source)
        assertRangesExact(source, ranges)
        assertEquals(
            listOf("\"안녕하세요!\"라고 그가 말했다.", "오늘 날씨가 좋아요.", "가격은 3.14달러입니다."),
            ranges.map { source.substring(it) },
        )
        val slices = JapaneseSentenceSplitter.split(source)
        assertSlicesExact(source, slices)
    }

    @Test
    fun `korean reader routing and sentenceAt agree across fullwidth punctuation and hanja`() {
        val fullwidth = "안녕하세요（테스트）. 다음 문장."
        assertEquals(listOf("안녕하세요（테스트）.", "다음 문장."), rd(fullwidth, "ko"))
        assertEquals(listOf("안녕하세요（테스트）.", "다음 문장."), rd(fullwidth, ""))
        assertEquals("안녕하세요（테스트）.", ReaderSentence.sentenceAt(fullwidth, 0, "ko"))
        assertEquals("다음 문장.", ReaderSentence.sentenceAt(fullwidth, fullwidth.indexOf("다음"), "ko"))
        assertEquals("안녕하세요（테스트）.", ReaderSentence.sentenceAt(fullwidth, 0, ""))
        assertEquals("다음 문장.", ReaderSentence.sentenceAt(fullwidth, fullwidth.indexOf("다음"), ""))

        val hanja = "韓國은 民主主義國家다. 다음 문장."
        assertEquals(listOf("韓國은 民主主義國家다.", "다음 문장."), rd(hanja, "ko"))
        assertEquals(listOf("韓國은 民主主義國家다.", "다음 문장."), rd(hanja, ""))
        assertEquals("韓國은 民主主義國家다.", ReaderSentence.sentenceAt(hanja, 0, "ko"))
        assertEquals("다음 문장.", ReaderSentence.sentenceAt(hanja, hanja.indexOf("다음"), "ko"))
        assertEquals("韓國은 民主主義國家다.", ReaderSentence.sentenceAt(hanja, 0, ""))

        val multiline = "첫 줄.\n둘째 줄."
        assertEquals(listOf("첫 줄.", "둘째 줄."), rd(multiline, "ko"))
        assertEquals("둘째 줄.", ReaderSentence.sentenceAt(multiline, multiline.indexOf("둘째"), "ko"))
    }

    // ── Thai ──────────────────────────────────────────────────────────────

    @Test
    fun `thai ocr cutter keeps latin abbreviations dot runs and unit words intact`() {
        assertThaiEnds("Dr.สมชายมาถึงแล้ว.เราไปกันเถอะ", "Dr.สมชายมาถึงแล้ว.")
        assertThaiEnds("Mr.สมชายมาถึงแล้ว.เราไปกันเถอะ", "Mr.สมชายมาถึงแล้ว.")
        assertThaiEnds("U.S.สมชายมาถึงแล้ว.เราไปกันเถอะ", "U.S.สมชายมาถึงแล้ว.")
        assertThaiEnds("ผมคิดว่า...ไม่รู้สิ.จริงๆ", "ผมคิดว่า...ไม่รู้สิ.")
        assertThaiEnds("ผมคิดว่า…ไม่รู้สิ.จริงๆ", "ผมคิดว่า…", "ผมคิดว่า…ไม่รู้สิ.")
        assertThaiEnds("ฉันชอบชม.เขาก็ชอบ", "ฉันชอบชม.")
        assertThaiEnds("เวลา 2 ชม. ผ่านไป")
        assertThaiEnds("ราคา 3.14 บาท.ดูที่ https://example.com/a?b=1 แล้วไป.", "ราคา 3.14 บาท.", "ราคา 3.14 บาท.ดูที่ https://example.com/a?b=1 แล้วไป.")
        assertThaiEnds("“สวัสดี!” เขากล่าว. แล้วไป.", "“สวัสดี!” เขากล่าว.", "“สวัสดี!” เขากล่าว. แล้วไป.")
        assertThaiEnds("ดี.่")
        assertThaiEnds("วันที่ ๑ ม.ค. ๒๕๖๗ เขาไปตลาด")
        assertThaiEnds("มี.ค. เม.ย. พ.ค.")
    }

    @Test
    fun `thai shared boundaries cover section marks quotes abbreviations and emails`() {
        assertEquals(
            listOf("บทหนึ่ง๚", "บทสอง๛", "บทสาม"),
            br("บทหนึ่ง๚บทสอง๛บทสาม"),
        )
        assertEquals(listOf("สวัสดีครับ.", "ผมชื่อสมชาย."), br("สวัสดีครับ.ผมชื่อสมชาย."))
        assertEquals(listOf("จริงหรือ?!", "ไม่จริง!!"), br("จริงหรือ?!ไม่จริง!!"))
        assertEquals(
            listOf("ความเร็ว 120.5 กม./ชม.", "ไม่เร็วมาก"),
            br("ความเร็ว 120.5 กม./ชม.ไม่เร็วมาก"),
        )
        assertEquals(listOf("เวลา 2 ชม. ผ่านไป"), br("เวลา 2 ชม. ผ่านไป"))
        assertEquals(listOf("ฉันชอบชม.", "เขาก็ชอบ"), br("ฉันชอบชม.เขาก็ชอบ"))
        assertEquals(listOf("ดร.สมชายมาถึงแล้ว.", "เราไปกันเถอะ"), br("ดร.สมชายมาถึงแล้ว.เราไปกันเถอะ"))
        assertEquals(
            listOf("ติดต่อ user@example.com?subject=hi.", "ขอบคุณ"),
            br("ติดต่อ user@example.com?subject=hi.ขอบคุณ"),
        )
        assertEquals(
            listOf("ติดต่อ user@example.com?subject=hi"),
            br("ติดต่อ user@example.com?subject=hi"),
        )
        assertEquals(
            listOf("“สวัสดี!” เขากล่าว.", "แล้วก็ไป."),
            br("“สวัสดี!” เขากล่าว. แล้วก็ไป."),
        )
        assertEquals(
            listOf("“สวัสดี!”", "แล้วก็ไป."),
            br("“สวัสดี!”แล้วก็ไป."),
        )
        assertEquals(listOf("แล้วไป.", "บทสอง"), br("แล้วไป.บทสอง"))
        assertEquals(listOf("น้ำ.", "ใจ"), br("น้ำ.ใจ"))
        assertEquals(listOf("ดี.่"), br("ดี.่"))
    }

    // ── English regression guard ──────────────────────────────────────────

    @Test
    fun `english abbreviations decimals quotes and urls remain guarded`() {
        assertEquals(listOf("Mr. Smith paid 3.14 dollars.", "\"Wait!\" she said.", "Next."), br("Mr. Smith paid 3.14 dollars. \"Wait!\" she said. Next."))
        assertEquals(listOf("J. K. Rowling wrote it."), br("J. K. Rowling wrote it."))
        assertEquals(listOf("We met on Jan. 5 at Acme Inc. headquarters."), br("We met on Jan. 5 at Acme Inc. headquarters."))
        assertEquals(listOf("The answer is no.", "Next question."), br("The answer is no. Next question."))
        assertEquals(listOf("Visit example.com!", "Ready?", "Yes."), br("Visit example.com! Ready? Yes."))
        assertEquals(listOf("See https://example.com/a?b=1 now.", "Then."), br("See https://example.com/a?b=1 now. Then."))
        assertEquals(listOf("Wait...", "Next."), br("Wait... Next."))
        assertEquals(listOf("\"Hi!\"", "\"Bye!\""), br("\"Hi!\" \"Bye!\""))
    }

    // ── cross-surface agreement and property/fuzz tests ──────────────────

    private val corpus = listOf(
        "彼は「そんな……無理だ！」と言った。でも、本当は……行きたいんだ。",
        "「行く？」と聞いた。次。",
        "「おはよう！」「元気？」",
        "彼は「行く。」次。",
        "彼は\"行く！\"と言った。次。",
        "https://example.com/?q=1 を見て。次。",
        "３．１４円です。次。",
        "他说：“你好！”然后走了。",
        "“真的吗？”他问。",
        "“你好！”问题很严重。",
        "他说：\"你好！\"然后走了。",
        "《西游记》是我最喜欢的书。下一句。",
        "见 http://example.com/?a=1。下一句。",
        "안녕하세요.오늘 날씨가 좋아요.",
        "\"안녕하세요!\"라고 그가 말했다. 그리고 갔다.",
        "그는 \"좋아.\"라고 말했다. 다음.",
        "가격은 3.14달러입니다. 정말요?",
        "ㅋㅋㅋ 진짜? 웃겨!!",
        "안녕하세요（테스트）. 다음 문장.",
        "韓國은 民主主義國家다. 다음 문장.",
        "Mr. Smith 씨가 왔습니다. 다음.",
        "https://example.com/a?b=1 입니다. 다음.",
        "สวัสดีครับ.ผมชื่อสมชาย.ยินดีที่ได้รู้จักครับ.",
        "Dr.สมชายมาถึงแล้ว.เราไปกันเถอะ",
        "ผมคิดว่า...ไม่รู้สิ.จริงๆ",
        "“สวัสดี!” เขากล่าว. แล้วไป.",
        "ราคา 3.14 บาท.ดูที่ https://example.com/a?b=1 แล้วไป.",
        "วันที่ ๑ ม.ค. ๒๕๖๗ เขาไปตลาด",
        "บทหนึ่ง๚บทสอง๛บทสาม",
        "Mr. Smith paid 3.14 dollars. \"Wait!\" she said. Next.",
        "Line one\nLine two.",
    )

    @Test
    fun `gba splitter and suggestion ends agree with shared SentenceBoundaries`() {
        for (text in corpus) {
            assertEquals("GbaSentenceSplitter ranges for <$text>", SentenceBoundaries.ranges(text), GbaSentenceSplitter.splitRanges(text))
            assertEquals("GbaSentenceEnds for <$text>", SentenceBoundaries.ends(text), GbaSentenceEnds.ends(text))
            assertEquals("GbaSentenceEnds trims to ranges", br(text), gba(text))
        }
    }

    @Test
    fun `ocr sentenceEnds agrees with shared boundaries apart from dropped thai trailing abbreviation`() {
        for (text in corpus) {
            val shared = SentenceBoundaries.ends(text, ellipsisAsBoundary = true)
            val ocr = OcrSentenceCutter.sentenceEnds(text)
            if (text.any { it in '\u0E00'..'\u0E7F' }) {
                // Thai trailing dotted abbreviation at the very end (มี.ค.) is
                // dropped by the Thai abbreviation filter; every non-final cut
                // must otherwise match the shared scanner.
                assertEquals("OCR prefixes for <$text>", shared.map { text.substring(0, it) }, ocr.map { text.substring(0, it) })
            } else {
                assertEquals("OCR ends for <$text>", shared, ocr)
            }
        }
    }

    @Test
    fun `reader splitting invariants and sentenceAt containment hold on the corpus`() {
        val codes = listOf("ja", "zh", "ko", "th", "en", "")
        for (text in corpus) {
            val slices = JapaneseSentenceSplitter.split(text)
            assertSlicesExact(text, slices)
            for (nl in listOf(false, true)) {
                for (ell in listOf(false, true)) {
                    for (code in codes) {
                        val ranges = SentenceBoundaries.ranges(text, breakOnNewline = nl, ellipsisAsBoundary = ell)
                        assertRangesExact(text, ranges)
                    }
                }
            }
            for (code in codes) {
                val units = ReaderSentences.split(text, code)
                var prevEnd = 0
                for (u in units) {
                    assertTrue("unit non-blank <$text>", u.text.isNotBlank())
                    assertTrue("unit ordered <$text>", u.start >= prevEnd && u.end > u.start && u.end <= text.length)
                    assertEquals("unit exact <$text>", u.text, text.substring(u.start, u.end))
                    prevEnd = u.end
                }
                for (off in text.indices) {
                    if (text[off].isWhitespace()) continue
                    val at = ReaderSentence.sentenceAt(text, off, code)
                    val unit = units.firstOrNull { off >= it.start && off < it.end }
                    assertTrue("unit covers offset $off in <$text> code=$code", unit != null)
                    assertEquals("sentenceAt matches unit at $off in <$text> code=$code", unit!!.text, at)
                }
                // Out-of-range offsets clamp to the last sentence; blank text is empty.
                assertEquals(units.last().text, ReaderSentence.sentenceAt(text, 9999, code))
            }
            assertEquals("", ReaderSentence.sentenceAt("   ", 0, "ja"))
            assertEquals("", ReaderSentence.sentenceAt("", 0, "ko"))
            assertEquals("", ReaderSentence.sentenceAt("   ", 0, "th"))
        }
    }

    @Test
    fun `sentenceEditSuggestions splits thai korean and chinese quotes without fragments`() {
        val thai = SentenceEditSuggestions.fromContext(
            "ผมชื่อสมชาย.",
            "สวัสดีครับ.ผมชื่อสมชาย.ยินดีที่ได้รู้จักครับ.",
            "th",
        )
        assertEquals(listOf("ยินดีที่ได้รู้จักครับ.", "สวัสดีครับ."), thai.map { it.text })
        assertEquals("ผมชื่อสมชาย.ยินดีที่ได้รู้จักครับ.", SentenceEditSuggestions.applyDraft("ผมชื่อสมชาย.", thai.first(), "th"))
        assertEquals("สวัสดีครับผมชื่อสมชาย.", SentenceEditSuggestions.join("สวัสดีครับ", "ผมชื่อสมชาย.", "th"))

        val zh = SentenceEditSuggestions.fromContext(
            "他说：“你好！”然后走了。",
            "他说：“你好！”然后走了。“真的吗？”他问。",
            "zh",
        )
        assertEquals(listOf("“真的吗？”他问。"), zh.map { it.text })
        assertEquals(SentenceSuggestionPlacement.AFTER, zh.single().placement)

        val ko = SentenceEditSuggestions.fromContext(
            "\"안녕!\"라고 그가 말했다.",
            "\"안녕!\"라고 그가 말했다. 다음 문장.",
            "ko",
        )
        assertEquals(listOf("다음 문장."), ko.map { it.text })
        assertEquals("\"안녕!\"라고 그가 말했다. 다음 문장.", SentenceEditSuggestions.applyDraft("\"안녕!\"라고 그가 말했다.", ko.single(), "ko"))

        assertEquals("一行目二行目", SentenceEditSuggestions.join("一行目", "二行目", "cmn"))
        assertEquals("一行目二行目", SentenceEditSuggestions.join("一行目", "二行目", "yue"))
        assertEquals("一行目二行目", SentenceEditSuggestions.join("一行目", "二行目", "cmn-Hans"))
    }

    @Test
    fun `deterministic fuzz ja ko zh th detects punctuation quotes and words without breaking invariants`() {
        val jaPieces = listOf(
            "今日", "は", "晴れ", "です", "。", "！", "？", "「", "」", "『", "』", "と", "言った",
            "、", "…", "……", "3.14", "３．１４", "\n", "\r\n", " ", "A", "!", "?", ".", "\"",
            "（", "）", "《", "》", "😊", "https://example.com/?q=1", "や", "しかし",
        )
        val zhPieces = listOf(
            "他", "说", "：", "“", "”", "‘", "’", "你好", "！", "？", "。", "，", "道", "问",
            "知道", "问题", "然后", "走了", "「", "」", "《", "》", "西游记", "\"", "\n", " ",
            "3.14", "...", "…", "https://example.com/?a=1", "（", "）",
        )
        val koPieces = listOf(
            "안녕하세요", "오늘", "날씨", ".", "?", "!", " ", "\n", "\"", "라고", "하고", "그가",
            "말했다", "물었다", "그리고", "갔다", "3.14", "…", "...", "（", "）", "「", "」", "“", "”",
            "ㅋㅋ", "https://example.com/a?b=1", "대학에",
        )
        val thPieces = listOf(
            "สวัสดี", "ครับ", "ผม", "ชื่อ", ".", "!", "?", " ", "\n", "“", "”", "เขากล่าว", "แล้วไป",
            "ดร.", "พ.ศ.", "ม.ค.", "ชม.", "3.14", "...", "…", "ฯ", "ๆ", "๚", "๛",
            "https://example.com/a?b=1", "(", ")", "Mr.", "สมชาย",
        )
        val configs = listOf(
            "ja" to jaPieces, "zh" to zhPieces, "ko" to koPieces, "th" to thPieces,
        )
        val rnd = Random(20261228)
        var count = 0
        for ((code, pieces) in configs) {
            repeat(70) {
                val text = buildString {
                    repeat(rnd.nextInt(1, 11)) { append(pieces[rnd.nextInt(pieces.size)]) }
                }
                if (text.isEmpty()) return@repeat
                count++
                assertSlicesExact(text, JapaneseSentenceSplitter.split(text))
                for (nl in listOf(false, true)) {
                    for (ell in listOf(false, true)) {
                        val ranges = SentenceBoundaries.ranges(text, breakOnNewline = nl, ellipsisAsBoundary = ell)
                        assertRangesExact(text, ranges)
                    }
                }
                val gbaRanges = GbaSentenceSplitter.splitRanges(text)
                assertEquals("fuzz gba=shared <$text>", SentenceBoundaries.ranges(text), gbaRanges)
                assertEquals("fuzz gba ends <$text>", SentenceBoundaries.ends(text), GbaSentenceEnds.ends(text))

                val units = ReaderSentences.split(text, code)
                var prevEnd = 0
                for (u in units) {
                    assertTrue("fuzz unit ordered <$text>", u.start >= prevEnd && u.end > u.start && u.end <= text.length)
                    assertEquals("fuzz unit substring <$text>", u.text, text.substring(u.start, u.end))
                    assertFalse("fuzz unit trimmed <$text>", u.text.first().isWhitespace() || u.text.last().isWhitespace())
                    prevEnd = u.end
                }
                val checkedOffsets = text.indices.filter { !text[it].isWhitespace() }.let { list ->
                    if (list.size <= 24) list else List(24) { list[rnd.nextInt(list.size)] }
                }
                for (off in checkedOffsets) {
                    val at = ReaderSentence.sentenceAt(text, off, code)
                    val unit = units.firstOrNull { off >= it.start && off < it.end }
                    assertTrue("fuzz unit covers $off <$text> code=$code", unit != null)
                    assertEquals("fuzz sentenceAt $off <$text> code=$code", unit!!.text, at)
                }
                val shared = SentenceBoundaries.ends(text, ellipsisAsBoundary = true)
                val ocr = OcrSentenceCutter.sentenceEnds(text)
                if (code != "th") assertEquals("fuzz ocr=shared <$text>", shared, ocr)
                assertRangesExact(text, rangesFromEnds(text, ocr))
                // Sub-range starts/ends never leak outside the requested window.
                val a = rnd.nextInt(0, text.length)
                val b = rnd.nextInt(a, text.length + 1)
                val sub = SentenceBoundaries.ranges(text, a, b)
                assertRangesExact(text, sub, a, b)
                for (end in SentenceBoundaries.ends(text, a, b)) {
                    assertTrue("ends within window", end > a && end <= b)
                }
            }
        }
        assertTrue("fuzz exercised cases", count >= 280)
    }
}
