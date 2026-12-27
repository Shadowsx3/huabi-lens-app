package com.huabi.lens.chinese

import com.huabi.lens.language.JapaneseSentenceSplitter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sentence boundaries on Chinese text through the shared splitter the reader
 * and news pipeline use: full-width terminators, Chinese quotes and book
 * title brackets, commas that are not boundaries, decimals and ellipses.
 * Pure JVM.
 */
class ChineseEngineSentenceSplitTest {

    private fun texts(source: String): List<String> {
        val slices = JapaneseSentenceSplitter.split(source)
        for (s in slices) {
            assertEquals(s.text, source.substring(s.start, s.end))
            assertTrue(s.start < s.end)
        }
        return slices.map { it.text }
    }

    @Test fun `full-width terminators split Simplified and Traditional sentences`() {
        assertEquals(
            listOf("今天天气很好。", "明天会下雨吗？", "真的太好了！"),
            texts("今天天气很好。明天会下雨吗？真的太好了！"),
        )
        assertEquals(
            listOf("今天天氣很好。", "明天會下雨嗎？", "真的太好了！"),
            texts("今天天氣很好。明天會下雨嗎？真的太好了！"),
        )
        assertEquals(listOf("他来了。", "她走了。"), texts("他来了。她走了。"))
        assertEquals(listOf("太好了！？", "真的吗。"), texts("太好了！？真的吗。"))
    }

    @Test fun `commas enumeration marks and semicolons are not sentence boundaries`() {
        assertEquals(
            listOf("苹果、香蕉和橘子都很好吃，我很喜欢。"),
            texts("苹果、香蕉和橘子都很好吃，我很喜欢。"),
        )
        assertEquals(
            listOf("第一，要努力；第二，要坚持。"),
            texts("第一，要努力；第二，要坚持。"),
        )
        assertEquals(
            listOf("「你好，世界！」他说。"),
            texts("「你好，世界！」他说。"),
        )
    }

    @Test fun `Chinese quotes and book title brackets stay balanced`() {
        assertEquals(
            listOf("他说：“你好！”然后走了。"),
            texts("他说：“你好！”然后走了。"),
        )
        assertEquals(
            listOf("“你好！”", "“再见。”"),
            texts("“你好！”\n“再见。”"),
        )
        assertEquals(
            listOf("《红楼梦》很好看。", "我也喜欢《西游记》。"),
            texts("《红楼梦》很好看。我也喜欢《西游记》。"),
        )
        assertEquals(
            listOf("他问：「真的吗？」我说：「真的。」"),
            texts("他问：「真的吗？」我说：「真的。」"),
        )
    }

    @Test fun `decimals ellipses and line breaks behave like the shared splitter`() {
        assertEquals(listOf("价格是3.14元。"), texts("价格是3.14元。"))
        assertEquals(
            listOf("我想……还是算了吧。"),
            texts("我想……还是算了吧。"),
        )
        assertEquals(
            listOf("第一行。", "第二行！"),
            texts("第一行。\n第二行！"),
        )
        assertEquals(emptyList<String>(), texts("   \n　"))
    }
}
