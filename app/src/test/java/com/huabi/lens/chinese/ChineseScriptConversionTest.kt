package com.huabi.lens.chinese

import com.huabi.lens.language.ChineseScriptVariant
import com.huabi.lens.translation.ChineseScriptConverter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Render-time Simplified/Traditional conversion for the Chinese target
 * variants: generic Traditional, Taiwan vocabulary and Hong Kong glyphs, plus
 * the Traditional-to-Simplified reverse direction. Pure JVM.
 */
class ChineseScriptConversionTest {

    @Test fun `Simplified output is a no-op for Simplified input and converts Traditional input`() {
        assertNull(ChineseScriptConverter.forVariant(ChineseScriptVariant.SIMPLIFIED))
        assertNull(ChineseScriptConverter.forTarget("zh", ChineseScriptVariant.SIMPLIFIED))
        val t2s = ChineseScriptConverter.forVariant(ChineseScriptVariant.SIMPLIFIED, inputIsTraditional = true)!!
        assertEquals("学生在学习", t2s.convert("學生在學習"))
        assertEquals("鼠标", t2s.convert("鼠標"))
        assertEquals("时间", t2s.convert("時間"))
    }

    @Test fun `Traditional output keeps vocabulary while converting glyphs`() {
        val t = ChineseScriptConverter.forVariant(ChineseScriptVariant.TRADITIONAL)!!
        assertEquals("軟件", t.convert("软件"))
        assertEquals("學生在學習", t.convert("学生在学习"))
        assertEquals("時間", t.convert("时间"))
        assertEquals("軟件", t.convert(t.convert("软件")))
    }

    @Test fun `Taiwan output localizes vocabulary and is idempotent`() {
        val tw = ChineseScriptConverter.forVariant(ChineseScriptVariant.TRADITIONAL_TW)!!
        assertEquals("軟體", tw.convert("软件"))
        assertEquals("滑鼠", tw.convert("鼠标"))
        assertEquals("網際網路", tw.convert("互联网"))
        assertEquals("軟體", tw.convert("軟體"))
        // A Chinese sentence: glyph conversion applies to Hanzi, Latin and
        // digits pass through untouched.
        assertEquals("這個軟體很好用，有 3 個功能。", tw.convert("这个软件很好用，有 3 个功能。"))
    }

    @Test fun `Hong Kong output converts glyphs without Taiwan vocabulary`() {
        val hk = ChineseScriptConverter.forVariant(ChineseScriptVariant.TRADITIONAL_HK)!!
        assertEquals("軟件", hk.convert("软件"))
        assertEquals("出租車", hk.convert("出租车"))
        assertEquals("學生", hk.convert("学生"))
        assertEquals("軟件", hk.convert(hk.convert("软件")))
    }

    @Test fun `already Traditional input is left alone for every Traditional target`() {
        assertNull(ChineseScriptConverter.forVariant(ChineseScriptVariant.TRADITIONAL, inputIsTraditional = true))
        assertNull(ChineseScriptConverter.forVariant(ChineseScriptVariant.TRADITIONAL_TW, inputIsTraditional = true))
        assertNull(ChineseScriptConverter.forVariant(ChineseScriptVariant.TRADITIONAL_HK, inputIsTraditional = true))
    }

    @Test fun `non-Chinese targets and non-Chinese text pass through`() {
        assertNull(ChineseScriptConverter.forTarget("ja", ChineseScriptVariant.TRADITIONAL_TW))
        assertNull(ChineseScriptConverter.forTarget("en", ChineseScriptVariant.TRADITIONAL_HK))
        assertNull(ChineseScriptConverter.forTarget("fr", ChineseScriptVariant.TRADITIONAL_TW))
        val tw = ChineseScriptConverter.forVariant(ChineseScriptVariant.TRADITIONAL_TW)!!
        assertEquals("", tw.convert(""))
        assertEquals("   ", tw.convert("   "))
        assertEquals("Hello 123", tw.convert("Hello 123"))
        assertEquals("こんにちは", tw.convert("こんにちは"))
    }

    @Test fun `each target variant has its own converter with the expected direction`() {
        val tw = ChineseScriptConverter.forVariant(ChineseScriptVariant.TRADITIONAL_TW)!!
        assertEquals("軟體", tw.convert("软件"))
        val t2s = ChineseScriptConverter.forVariant(ChineseScriptVariant.SIMPLIFIED, inputIsTraditional = true)!!
        assertEquals("这个软件", t2s.convert("這個軟件"))
        // Same-script requests never hand back a converter.
        assertNull(ChineseScriptConverter.forVariant(ChineseScriptVariant.TRADITIONAL_TW, inputIsTraditional = true))
        assertNull(ChineseScriptConverter.forVariant(ChineseScriptVariant.TRADITIONAL_HK, inputIsTraditional = true))
        assertNull(ChineseScriptConverter.forVariant(ChineseScriptVariant.SIMPLIFIED, inputIsTraditional = false))
    }
}
