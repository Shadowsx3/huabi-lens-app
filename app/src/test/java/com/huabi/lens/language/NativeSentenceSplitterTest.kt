package com.huabi.lens.language

import com.huabi.lens.nativebridge.HuabiNative
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end JNI tests for the native Rust sentence-boundary engine
 * (`rust/huabi-core/src/sentence.rs`) behind [SentenceBoundaries] and
 * [JapaneseSentenceSplitter]. Pure JVM: loads the host dylib via
 * `-Dhuabi.core.lib` (Gradle wires `:app:cargoBuildHuabiHost`), like the
 * Korean romanization tests.
 */
class NativeSentenceSplitterTest {

    private fun ranges(text: String, breakOnNewline: Boolean = false, ellipsisAsBoundary: Boolean = false): List<String> =
        SentenceBoundaries.ranges(text, breakOnNewline = breakOnNewline, ellipsisAsBoundary = ellipsisAsBoundary)
            .map { text.substring(it) }

    @Test
    fun `jni wrappers return utf16 offsets and full kotlin api parity`() {
        val text = "「行く。」次。"
        assertArrayEquals(intArrayOf(5, 7), HuabiNative.sentenceEnds(text, 0, text.length, false, false))
        assertArrayEquals(intArrayOf(0, 5, 5, 7), HuabiNative.sentenceRanges(text, 0, text.length, false, false))
        assertArrayEquals(intArrayOf(0, 5, 5, 7), HuabiNative.sentenceSlices(text))
        assertEquals(listOf("「行く。」", "次。"), ranges(text))
        assertEquals(
            listOf("「行く。」", "次。"),
            JapaneseSentenceSplitter.split(text).map { it.text },
        )
        val slices = JapaneseSentenceSplitter.split(text)
        assertEquals(0, slices[0].start)
        assertEquals(5, slices[0].end)
        assertEquals(5, slices[1].start)
        assertEquals(7, slices[1].end)
        assertEquals(text, slices.joinToString("") { it.text })
    }

    @Test
    fun `surrogate pairs and emoji keep exact utf16 offsets`() {
        val emoji = "😊「あ！」😊次。"
        val slices = JapaneseSentenceSplitter.split(emoji)
        assertEquals(listOf("😊「あ！」", "😊次。"), slices.map { it.text })
        assertEquals(6, slices[0].end)
        assertEquals(6, slices[1].start)
        assertEquals(10, slices[1].end)
        val ranges = SentenceBoundaries.ranges(emoji)
        assertEquals(emoji.substring(ranges[0]), "😊「あ！」")
        assertEquals(emoji.substring(ranges[1]), "😊次。")
        val rare = "𠮷野家に行く。次。"
        assertEquals(listOf("𠮷野家に行く。", "次。"), ranges(rare))
        // A lone high surrogate is still one UTF-16 unit and must not shift
        // later offsets or crash the direct UTF-16 JNI reader.
        val lone = "\uD83Dabc。次。"
        val loneRanges = SentenceBoundaries.ranges(lone)
        assertEquals(listOf("\uD83Dabc。", "次。"), loneRanges.map { lone.substring(it) })
        assertEquals(5, loneRanges[0].last + 1)
        assertEquals(7, loneRanges[1].last + 1)
    }

    @Test
    fun `quote attribution and ellipsis rules span ja zh ko th en`() {
        assertEquals(listOf("彼は「行く。」と言った。", "次。"), ranges("彼は「行く。」と言った。次。"))
        assertEquals(listOf("「A（B。）C」", "次。"), ranges("「A（B。）C」次。"))
        assertEquals(listOf("「え？」…「そう。」"), ranges("「え？」…「そう。」"))
        assertEquals(listOf("他说：“你好！”然后走了。"), ranges("他说：“你好！”然后走了。"))
        assertEquals(listOf("“真的吗？”", "知道了吗？"), ranges("“真的吗？”知道了吗？"))
        assertEquals(listOf("“为什么？”他问。", "“不知道。”我说。"), ranges("“为什么？”他问。“不知道。”我说。"))
        assertEquals(
            listOf("\"안녕하세요!\"라고 그가 말했다.", "오늘 날씨가 좋아요.", "가격은 3.14달러입니다."),
            ranges("\"안녕하세요!\"라고 그가 말했다. 오늘 날씨가 좋아요. 가격은 3.14달러입니다."),
        )
        assertEquals(
            listOf("สวัสดีครับ.", "ผมชื่อสมชาย.", "ยินดีที่ได้รู้จักครับ."),
            ranges("สวัสดีครับ.ผมชื่อสมชาย.ยินดีที่ได้รู้จักครับ."),
        )
        assertEquals(
            listOf("Mr. Smith paid 3.14 dollars.", "\"Wait!\" she said.", "Next."),
            ranges("Mr. Smith paid 3.14 dollars. \"Wait!\" she said. Next."),
        )
    }

    @Test
    fun `options newline ellipsis and clamped subranges behave like the shared scanner`() {
        val multiline = "第一段落。\r\n\r\n第二段落！\r\n"
        assertEquals(listOf("第一段落。", "第二段落！"), ranges(multiline, breakOnNewline = true))
        val thai = "บรรทัดหนึ่ง\nบรรทัดสอง"
        assertEquals(listOf("บรรทัดหนึ่ง", "บรรทัดสอง"), ranges(thai, breakOnNewline = true))
        assertEquals(listOf("บรรทัดหนึ่ง\nบรรทัดสอง"), ranges(thai, breakOnNewline = false))
        val ell = "ผมคิดว่า…ไม่รู้สิ.จริงๆ"
        assertEquals(listOf("ผมคิดว่า…ไม่รู้สิ.", "จริงๆ"), ranges(ell))
        assertEquals(listOf("ผมคิดว่า…", "ผมคิดว่า…ไม่รู้สิ."), SentenceBoundaries.ends(ell, ellipsisAsBoundary = true).map { ell.substring(0, it) })

        val source = "가.나.다. 라."
        val sub = SentenceBoundaries.ranges(source, 2, source.length)
        assertTrue(sub.isNotEmpty())
        for (r in sub) {
            assertTrue(r.first >= 2 && r.last < source.length)
            assertFalse(source[r.first].isWhitespace())
            assertFalse(source[r.last].isWhitespace())
        }
        assertEquals(listOf("abc def"), ranges("abc def").also { assertEquals(1, it.size) })
        assertEquals(emptyList<IntRange>(), SentenceBoundaries.ranges("", 0, 0))
        assertEquals(emptyList<IntRange>(), SentenceBoundaries.ranges("   "))
        assertEquals(emptyList<Int>(), SentenceBoundaries.ends("abc", 2, 1))
        assertEquals(listOf(0 until 7), SentenceBoundaries.ranges("abc def", -5, 99))
    }

    @Test
    fun `repeated calls are deterministic`() {
        val source = "“你好！”他说。\n「行く？」と聞いた。次。\n\"안녕!\" 그리고 갔다.\n“สวัสดี!” เขากล่าว. แล้วไป."
        val firstRanges = SentenceBoundaries.ranges(source, breakOnNewline = true)
        val firstEnds = SentenceBoundaries.ends(source, breakOnNewline = true)
        val firstSlices = JapaneseSentenceSplitter.split(source)
        repeat(5) {
            assertEquals(firstRanges, SentenceBoundaries.ranges(source, breakOnNewline = true))
            assertEquals(firstEnds, SentenceBoundaries.ends(source, breakOnNewline = true))
            assertEquals(firstSlices, JapaneseSentenceSplitter.split(source))
        }
    }
}
