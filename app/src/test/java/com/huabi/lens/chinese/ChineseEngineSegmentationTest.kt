package com.huabi.lens.chinese

import com.hankcs.hanlp.HanLP
import com.huabi.lens.language.ChineseWordMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HanLP segmentation as the Chinese engine consumes it: the segmenter emits
 * full-width punctuation as ordinary terms, and [ChineseWordMatch.isLookupWorthy]
 * keeps only the dictionary-worthy ones. HanLP is a plain Java library, so
 * this is pure JVM like the existing ChineseEngineTokenizerTest.
 */
class ChineseEngineSegmentationTest {

    private fun worthies(text: String): List<String> =
        HanLP.segment(text).mapNotNull { it.word }.filter(ChineseWordMatch::isLookupWorthy)

    @Test fun `full-width punctuation terms from HanLP are filtered out of lookups`() {
        val raw = HanLP.segment("你好，世界！").mapNotNull { it.word }
        assertTrue("HanLP emits the full-width comma term: $raw", "，" in raw)
        assertTrue("HanLP emits the full-width exclamation term: $raw", "！" in raw)
        assertEquals(listOf("你好", "世界"), worthies("你好，世界！"))
        assertEquals(listOf("你好", "世界"), worthies("「你好」世界。"))
        assertEquals(listOf("真的", "吗"), worthies("真的吗？"))
        assertEquals(listOf("我", "爱", "中国"), worthies("我爱中国。"))
    }

    @Test fun `ASCII punctuation whitespace digits and Latin terms are dropped`() {
        val words = worthies("Hello, 世界 123! 3D打印 100% 可以")
        assertFalse("Hello" in words)
        assertFalse("123" in words)
        assertFalse("3D" in words)
        assertFalse("%" in words)
        assertTrue("世界" in words)
        assertTrue("打印" in words)
        assertTrue("可以" in words)
        assertFalse(words.any { it.all { c -> c.code <= 0x7F } })
    }

    @Test fun `Traditional text keeps Traditional hanzi terms and drops its punctuation`() {
        val words = worthies("學生們正在學習中文，臺灣很好。")
        assertTrue(words.containsAll(listOf("正在", "中文", "很好")))
        // Characters the base HanLP dictionary does not compound still stay
        // as single lookup-worthy hanzi; no punctuation survives.
        assertTrue("學" in words)
        assertTrue("灣" in words)
        assertFalse("，" in words)
        assertFalse("。" in words)
        assertFalse(words.any { it.any { c -> c in "，。！？" } })
    }

    @Test fun `mixed kana and supplementary hanzi survive filtering`() {
        val words = worthies("アニメ很好看，𠮷野家。")
        assertTrue("アニメ" in words)
        assertTrue("好看" in words)
        assertTrue("𠮷" in words)
        assertFalse("，" in words)
        assertFalse("。" in words)
    }
}
