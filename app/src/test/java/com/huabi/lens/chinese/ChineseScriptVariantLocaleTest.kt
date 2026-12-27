package com.huabi.lens.chinese

import com.huabi.lens.language.ChineseScriptVariant
import com.huabi.lens.language.HintTextKind
import com.huabi.lens.language.ScriptFamily
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * Chinese target variants (zh-Hans / zh-Hant / TW / HK) and Chinese source
 * profiles (ZH / ZH_HANT): locale resolution, persisted-code parsing, script
 * detection and language-code parsing. Pure JVM.
 */
class ChineseScriptVariantLocaleTest {

    @Test fun `persisted codes parse exactly and case-insensitively`() {
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.fromCode("zh-Hans"))
        assertEquals(ChineseScriptVariant.TRADITIONAL, ChineseScriptVariant.fromCode("zh-Hant"))
        assertEquals(ChineseScriptVariant.TRADITIONAL_TW, ChineseScriptVariant.fromCode("zh-Hant-TW"))
        assertEquals(ChineseScriptVariant.TRADITIONAL_HK, ChineseScriptVariant.fromCode("zh-Hant-HK"))
        assertEquals(ChineseScriptVariant.TRADITIONAL, ChineseScriptVariant.fromCode("zh-hant"))
        assertEquals(ChineseScriptVariant.TRADITIONAL_TW, ChineseScriptVariant.fromCode("ZH-HANT-TW"))
        assertEquals(ChineseScriptVariant.TRADITIONAL_HK, ChineseScriptVariant.fromCode("  zh-Hant-HK "))
    }

    @Test fun `unknown persisted codes fail safe to Simplified`() {
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.fromCode(null))
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.fromCode(""))
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.fromCode("   "))
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.fromCode("zh"))
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.fromCode("zh-Hant-MO"))
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.fromCode("garbage"))
    }

    @Test fun `device locales resolve to the matching Traditional or Simplified variant`() {
        assertEquals(ChineseScriptVariant.TRADITIONAL_TW, ChineseScriptVariant.forLocale(locale("zh-TW")))
        assertEquals(ChineseScriptVariant.TRADITIONAL_HK, ChineseScriptVariant.forLocale(locale("zh-HK")))
        assertEquals(ChineseScriptVariant.TRADITIONAL_HK, ChineseScriptVariant.forLocale(locale("zh-MO")))
        assertEquals(ChineseScriptVariant.TRADITIONAL, ChineseScriptVariant.forLocale(locale("zh-Hant")))
        assertEquals(ChineseScriptVariant.TRADITIONAL_TW, ChineseScriptVariant.forLocale(locale("zh-Hant-TW")))
        assertEquals(ChineseScriptVariant.TRADITIONAL_HK, ChineseScriptVariant.forLocale(locale("zh-Hant-HK")))
        assertEquals(ChineseScriptVariant.TRADITIONAL, ChineseScriptVariant.forLocale(locale("zh-Hant-CN")))
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.forLocale(locale("zh-CN")))
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.forLocale(locale("zh-SG")))
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.forLocale(locale("zh-Hans")))
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.forLocale(locale("zh-Hans-CN")))
        // An explicit Hans script outranks a Traditional region.
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.forLocale(locale("zh-Hans-TW")))
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.forLocale(locale("en-US")))
        assertEquals(ChineseScriptVariant.SIMPLIFIED, ChineseScriptVariant.forLocale(Locale.CHINESE))
    }

    @Test fun `Chinese source language codes fold script and region`() {
        assertEquals(SourceLangId.ZH, SourceLangId.fromCode("zh"))
        assertEquals(SourceLangId.ZH, SourceLangId.fromCode("ZH"))
        assertEquals(SourceLangId.ZH, SourceLangId.fromCode("zh-CN"))
        assertEquals(SourceLangId.ZH, SourceLangId.fromCode("zh-SG"))
        assertEquals(SourceLangId.ZH, SourceLangId.fromCode("zh-Hans"))
        assertEquals(SourceLangId.ZH, SourceLangId.fromCode("zh-Hans-CN"))
        assertEquals(SourceLangId.ZH, SourceLangId.fromCode(" zh "))
        // Explicit Hans outranks a Traditional region.
        assertEquals(SourceLangId.ZH, SourceLangId.fromCode("zh-Hans-TW"))
        assertEquals(SourceLangId.ZH_HANT, SourceLangId.fromCode("zh-Hant"))
        assertEquals(SourceLangId.ZH_HANT, SourceLangId.fromCode("zh-hant"))
        assertEquals(SourceLangId.ZH_HANT, SourceLangId.fromCode("zh-TW"))
        assertEquals(SourceLangId.ZH_HANT, SourceLangId.fromCode("zh-HK"))
        assertEquals(SourceLangId.ZH_HANT, SourceLangId.fromCode("zh-MO"))
        assertEquals(SourceLangId.ZH_HANT, SourceLangId.fromCode("zh-Hant-TW"))
        assertEquals(SourceLangId.ZH_HANT, SourceLangId.fromCode("zh-Hant-HK"))
        assertEquals(SourceLangId.ZH_HANT, SourceLangId.fromCode("zh_Hant"))
        assertEquals(SourceLangId.JA, SourceLangId.fromCode("ja-JP"))
        assertNull(SourceLangId.fromCode("xx"))
        assertNull(SourceLangId.fromCode(null))
        assertNull(SourceLangId.fromCode("   "))
    }

    @Test fun `Chinese source profiles carry pinyin hints and script coverage`() {
        val hans = SourceLanguageProfiles[SourceLangId.ZH]
        val hant = SourceLanguageProfiles[SourceLangId.ZH_HANT]
        assertEquals(ScriptFamily.CJK_CHINESE, hans.scriptFamily)
        assertEquals(ScriptFamily.CJK_CHINESE, hant.scriptFamily)
        assertEquals(HintTextKind.PINYIN, hans.hintTextKind)
        assertEquals(HintTextKind.PINYIN, hant.hintTextKind)
        assertFalse(hans.preferTraditional)
        assertTrue(hant.preferTraditional)
        assertFalse(hans.wordsSeparatedByWhitespace)
        assertFalse(hant.wordsSeparatedByWhitespace)
        assertEquals(SourceLangId.ZH, SourceLangId.ZH_HANT.packId)
        assertEquals("zh-Hans", SourceLangId.ZH.yomitanConsumingLang())
        assertEquals("zh-Hant", SourceLangId.ZH_HANT.yomitanConsumingLang())

        // Script coverage includes the ideographic zero and compatibility
        // ideographs, but not punctuation or Latin letters.
        for (profile in listOf(hans, hant)) {
            for (c in listOf('中', '學', '㐀', '䶿', '\uF900', '〇')) {
                assertTrue("${profile.id} isScriptChar($c)", profile.isScriptChar(c))
            }
            for (c in listOf('。', '，', '「', 'A', 'a', '1', 'す')) {
                assertFalse("${profile.id} isScriptChar($c)", profile.isScriptChar(c))
            }
        }
    }

    @Test fun `variant metadata is stable`() {
        assertEquals("zh", ChineseScriptVariant.BACKEND_CODE)
        assertTrue(ChineseScriptVariant.isChineseTarget("zh"))
        assertFalse(ChineseScriptVariant.isChineseTarget("zh-Hant"))
        assertFalse(ChineseScriptVariant.isChineseTarget("ja"))
        assertEquals(4, ChineseScriptVariant.all.map { it.code }.distinct().size)
        assertEquals(ChineseScriptVariant.TRADITIONAL_TW, ChineseScriptVariant.all.first { it.code == "zh-Hant-TW" })
    }

    private fun locale(tag: String): Locale = Locale.forLanguageTag(tag)
}
