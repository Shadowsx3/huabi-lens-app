package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [JapaneseSentenceSplitter]: real-world mixing of dialogue quotes, nested
 * quotes, ellipses, decimals, version numbers, ASCII exclamation/question
 * marks, hard line breaks and full-width spaces. Every slice must be an exact
 * substring at its recorded offsets and slices must stay ordered.
 */
class JapaneseSentenceSplitterTest {

    private fun assertSlices(source: String, vararg expected: String): List<SentenceSlice> {
        val slices = JapaneseSentenceSplitter.split(source)
        assertEquals(expected.toList(), slices.map { it.text })
        var previousEnd = 0
        for (s in slices) {
            assertTrue("start must be >= previous end", s.start >= previousEnd)
            assertTrue("non-empty", s.end > s.start)
            assertEquals("offsets must match slice text", s.text, source.substring(s.start, s.end))
            previousEnd = s.end
        }
        return slices
    }

    @Test
    fun `multiple sentences on one line split after terminators`() {
        assertSlices(
            "今日は晴れです。明日は雨でしょう！",
            "今日は晴れです。", "明日は雨でしょう！",
        )
        assertSlices(
            "本当ですか！？そうですか。",
            "本当ですか！？", "そうですか。",
        )
    }

    @Test
    fun `question inside dialogue stays with its closing quote`() {
        assertSlices("「本当？そうなの？」", "「本当？そうなの？」")
        assertSlices("「行く？」と聞いた。", "「行く？」と聞いた。")
        assertSlices("「行く。」「え？」", "「行く。」", "「え？」")
        assertSlices("「本当？」　「え？」", "「本当？」", "「え？」")
        assertSlices("「終わらない", "「終わらない")
    }

    @Test
    fun `long sentence with embedded quoted exclamation stays one slice`() {
        val source = "それをみたまおうのおうじょは、「カーニバルのようせいがきた！」といって" +
            "ちいさなひかりがとまったいえにむかってはしりだしたのでした。"
        assertSlices(source, source)
    }

    @Test
    fun `nested quotes and quotes inside a narrative sentence do not split early`() {
        assertSlices("「彼は『行く。』と言った。」", "「彼は『行く。』と言った。」")
        assertSlices("彼は「行く。」と言った。", "彼は「行く。」と言った。")
        assertSlices("『吾輩は猫である。』を読んだ。", "『吾輩は猫である。』を読んだ。")
        assertSlices("（注。）です。次。", "（注。）です。", "次。")
        assertSlices("「行く」。次", "「行く」。", "次")
    }

    @Test
    fun `decimals versions and abbreviations survive an ASCII period`() {
        assertSlices("価格は3.14ドルです。次の文。", "価格は3.14ドルです。", "次の文。")
        assertSlices("Ver.1.2は公開された。", "Ver.1.2は公開された。")
        assertSlices("1.5倍！", "1.5倍！")
        assertSlices("Hello! How are you? 元気？", "Hello!", "How are you?", "元気？")
    }

    @Test
    fun `ellipses are not boundaries and hard line breaks are`() {
        assertSlices(
            "「どうして……」と彼は言った。次の文。",
            "「どうして……」と彼は言った。", "次の文。",
        )
        assertSlices("「どうして……」\n「知らない。」", "「どうして……」", "「知らない。」")
        assertSlices("えっ……。そうなんだ。", "えっ……。", "そうなんだ。")
        assertSlices("第一段落。\n\n第二段落！\n第三", "第一段落。", "第二段落！", "第三")
    }

    @Test
    fun `surrounding whitespace is trimmed and offsets stay exact`() {
        val source = "\u3000今日はいい天気だ。\u3000明日は雨だ。 \n\n"
        val slices = assertSlices(source, "今日はいい天気だ。", "明日は雨だ。")
        assertEquals(1, slices[0].start)
        assertEquals(source.indexOf("明日"), slices[1].start)
    }

    @Test
    fun `quoted speech followed by などといって stays with its reporting clause`() {
        assertSlices(
            "「どうかと思ったら、大丈夫だ」などといって帰るものがあった。次の文。",
            "「どうかと思ったら、大丈夫だ」などといって帰るものがあった。",
            "次の文。",
        )
    }

    @Test
    fun `closing quote from an earlier wrapped line stays with its sentence`() {
        // Aozora/wrapped prose can open 「 on one line and close it on a later
        // line; the splitter runs line by line, so an orphan 」 must not become
        // a separator-less slice of its own.
        assertSlices("の泥を落してください。」", "の泥を落してください。」")
    }

    @Test
    fun `terminator after a closed parenthetical stays in the same slice`() {
        assertSlices(
            "（もっともこれは空虚な言葉でもなかったのですから）。最後に発議しました。",
            "（もっともこれは空虚な言葉でもなかったのですから）。",
            "最後に発議しました。",
        )
    }

    @Test
    fun `unclosed quote does not swallow the rest of a paragraph`() {
        // No closing 」 exists on this line, so sentence punctuation inside the
        // quotation still splits instead of producing one giant slice.
        assertSlices("「一行目。二行目。", "「一行目。", "二行目。")
    }

    @Test
    fun `blank and punctuation-only input is handled without losing text`() {
        assertEquals(emptyList<SentenceSlice>(), JapaneseSentenceSplitter.split(""))
        assertEquals(emptyList<SentenceSlice>(), JapaneseSentenceSplitter.split("   \n\t"))
        assertSlices("……", "……")
        assertSlices("！？", "！？")
    }
}
