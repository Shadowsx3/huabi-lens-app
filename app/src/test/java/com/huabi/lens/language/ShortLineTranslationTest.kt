package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JUnit pins for the shared short-line formatting, script detection and
 * degenerate-output policy. No Android framework needed.
 */
class ShortLineTranslationTest {

    @Test fun `dictionary glosses get sentence casing and source punctuation`() {
        // Japanese
        assertEquals("Girl!", ShortLineTranslation.formatGloss("girl", "おんなのこ！"))
        assertEquals("Girl!", ShortLineTranslation.formatGloss("girl", "「おんなのこ！」"))
        assertEquals("To meet", ShortLineTranslation.formatGloss("to meet.", "会う"))
        assertEquals("Is it okay?", ShortLineTranslation.formatGloss("is it okay.", "大丈夫？"))
        // Chinese
        assertEquals("Girl!", ShortLineTranslation.formatGloss("girl", "女孩！"))
        assertEquals("Good", ShortLineTranslation.formatGloss("good。", "好。"))
        // Korean
        assertEquals("Woman!", ShortLineTranslation.formatGloss("woman", "여자!"))
        assertEquals("Hello", ShortLineTranslation.formatGloss("hello.", "안녕하세요"))
    }

    @Test fun `cjk target glosses keep their script without latin casing`() {
        assertEquals("女孩", ShortLineTranslation.formatGloss("女孩", "女孩"))
        assertEquals("女孩!", ShortLineTranslation.formatGloss("女孩", "女孩！"))
        assertEquals("여자", ShortLineTranslation.formatGloss("여자", "여자"))
        assertEquals("여자?", ShortLineTranslation.formatGloss("여자", "여자？"))
        assertEquals("かな?", ShortLineTranslation.formatGloss("かな", "かな？"))
    }

    @Test fun `spaced ellipsis is collapsed and existing ellipsis is preserved`() {
        assertEquals("Wait...", ShortLineTranslation.formatGloss("Wait . . .", ""))
        assertEquals("Wait...", ShortLineTranslation.formatGloss("Wait...", "「ちょっと待って……」"))
        assertEquals("Wait a minute...", ShortLineTranslation.formatGloss("wait a minute . . .", ""))
        assertEquals("“Wait a minute...", ShortLineTranslation.cleanNmtOutput("“wait a minute . . ."))
        assertEquals("Wait...", ShortLineTranslation.cleanNmtOutput("Wait...."))
        assertEquals("...", ShortLineTranslation.cleanNmtOutput(" . . . "))
    }

    @Test fun `nmt sentence cleanup capitalizes first letter and trims dangling punctuation`() {
        assertEquals(
            "I wonder if i can read it.",
            ShortLineTranslation.cleanNmtOutput("i wonder if i can read it."),
        )
        assertEquals("How are you?", ShortLineTranslation.cleanNmtOutput("  how are you?  "))
        assertEquals("Hello", ShortLineTranslation.cleanNmtOutput("hello,"))
        assertEquals("Hello", ShortLineTranslation.cleanNmtOutput("hello；"))
        // Deliberate camelCase/brand spellings are left alone.
        assertEquals("iPhone is here.", ShortLineTranslation.cleanNmtOutput("iPhone is here."))
        // CJK spacing and script are untouched.
        assertEquals("你好 世界", ShortLineTranslation.cleanNmtOutput("你好 世界"))
        assertEquals("여자", ShortLineTranslation.cleanNmtOutput("여자"))
        assertEquals("", ShortLineTranslation.cleanNmtOutput(""))
        assertEquals("", ShortLineTranslation.cleanNmtOutput("   "))
    }

    @Test fun `blank and punctuation-only glosses format to empty`() {
        assertEquals("", ShortLineTranslation.formatGloss("", "おんなのこ！"))
        assertEquals("", ShortLineTranslation.formatGloss("   ", "おんなのこ！"))
        assertEquals("", ShortLineTranslation.formatGloss(".", "おんなのこ！"))
    }

    @Test fun `same language detection collapses regions and script variants`() {
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.JA, "ja"))
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.JA, "JA-JP"))
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.ZH, "zh-Hant"))
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.ZH_HANT, "zh"))
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.ZH_HANT, "zh_TW"))
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.KO, "ko-KR"))
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.EN, "en-US"))
        assertFalse(ShortLineTranslation.isSameLanguage(SourceLangId.JA, "en"))
        assertFalse(ShortLineTranslation.isSameLanguage(SourceLangId.ZH, "ja"))
        assertFalse(ShortLineTranslation.isSameLanguage(SourceLangId.KO, "en"))
        assertFalse(ShortLineTranslation.isSameLanguage(SourceLangId.JA, "  "))
    }

    @Test fun `dictionary candidate requires source script and no internal spacing`() {
        assertTrue(ShortLineTranslation.isDictionaryCandidate("おんなのこ", SourceLangId.JA))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("セーブ", SourceLangId.JA))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("女孩", SourceLangId.ZH))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("女孩", SourceLangId.ZH_HANT))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("여자", SourceLangId.KO))
        // Spaces (including full-width) make it a phrase, not a headword.
        assertFalse(ShortLineTranslation.isDictionaryCandidate("おんな のこ", SourceLangId.JA))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("女孩　朋友", SourceLangId.ZH))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("안녕 하세요", SourceLangId.KO))
        // Wrong script or too long.
        assertFalse(ShortLineTranslation.isDictionaryCandidate("hello", SourceLangId.JA))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("かな", SourceLangId.ZH))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("女孩", SourceLangId.KO))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("おんなのこですから", SourceLangId.JA))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("hello", SourceLangId.EN))
    }

    @Test fun `gloss target validation accepts valid latin and cjk targets`() {
        assertTrue(ShortLineTranslation.glossFitsTarget("girl", "en"))
        assertTrue(ShortLineTranslation.glossFitsTarget("girl", "en-US"))
        assertTrue(ShortLineTranslation.glossFitsTarget("girl", "es"))
        assertTrue(ShortLineTranslation.glossFitsTarget("kanji (漢字)", "en"))
        assertTrue(ShortLineTranslation.glossFitsTarget("女孩", "zh"))
        assertTrue(ShortLineTranslation.glossFitsTarget("女孩", "zh-Hant"))
        assertTrue(ShortLineTranslation.glossFitsTarget("여자", "ko"))
        assertTrue(ShortLineTranslation.glossFitsTarget("かな", "ja"))
        assertTrue(ShortLineTranslation.glossFitsTarget("女孩", "ja"))

        // Untranslated source-script glosses must not leak into other targets.
        assertFalse(ShortLineTranslation.glossFitsTarget("かな", "en"))
        assertFalse(ShortLineTranslation.glossFitsTarget("かな", "zh"))
        assertFalse(ShortLineTranslation.glossFitsTarget("여자", "en"))
        assertFalse(ShortLineTranslation.glossFitsTarget("女孩", "en"))
        assertFalse(ShortLineTranslation.glossFitsTarget("girl", "zh"))
        assertFalse(ShortLineTranslation.glossFitsTarget("girl", "ko"))
    }

    @Test fun `degenerate outputs are rejected while valid short outputs pass`() {
        // Hallucinations / noise.
        assertTrue(OfflineFallbackTranslators.isDegenerateTranslation("nyako!"))
        assertTrue(OfflineFallbackTranslators.isDegenerateTranslation("Nyako!"))
        assertTrue(OfflineFallbackTranslators.isDegenerateTranslation("shhhhhhhhh"))
        assertTrue(OfflineFallbackTranslators.isDegenerateTranslation("shhhhhhhhhhhhhhhh"))
        assertTrue(
            OfflineFallbackTranslators.isDegenerateTranslation(
                "I said, ちさなひりととししりととししししししとしししししししし",
            ),
        )
        assertTrue(OfflineFallbackTranslators.isDegenerateTranslation(""))
        assertTrue(OfflineFallbackTranslators.isDegenerateTranslation("   "))
        assertTrue(OfflineFallbackTranslators.isDegenerateTranslation("..."))
        assertTrue(OfflineFallbackTranslators.isDegenerateTranslation("！？"))

        // Valid short translations in English and CJK targets.
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("Yes!"))
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("Girl!"))
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("Hello there."))
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("I wonder if i can read it."))
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("She said, \"I will go to the festival with you.\""))
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("カーニバルのようせいがきた！"))
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("女孩"))
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("여자"))
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("12:30"))
    }
}
