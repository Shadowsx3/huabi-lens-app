package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM pins for Thai short-line dictionary candidates, Thai target script
 * validation, same-language handling, gloss formatting and the offline
 * fallback pair/degenerate guards. No Android framework needed.
 */
class ThaiShortLineTranslationTest {

    @Test fun `thai dictionary candidates accept words with combining marks`() {
        assertTrue(ShortLineTranslation.isDictionaryCandidate("สวัสดี", SourceLangId.TH))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("ขอบคุณ", SourceLangId.TH))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("ใช่", SourceLangId.TH))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("ไม่ใช่", SourceLangId.TH))
        // Longer words whose combining marks must not inflate the limit.
        assertTrue(ShortLineTranslation.isDictionaryCandidate("ประเทศไทย", SourceLangId.TH))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("มหาวิทยาลัย", SourceLangId.TH))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("ชื่อของคุณ", SourceLangId.TH))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("น้ำ", SourceLangId.TH))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("ผู้ใหญ่", SourceLangId.TH))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("ปั่น", SourceLangId.TH))
    }

    @Test fun `thai dictionary candidates reject spaces mixed scripts marks and long lines`() {
        assertFalse(ShortLineTranslation.isDictionaryCandidate("", SourceLangId.TH))
        // Internal whitespace makes it a phrase, not a headword.
        assertFalse(ShortLineTranslation.isDictionaryCandidate("สวัสดี ครับ", SourceLangId.TH))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("สวัสดี\u3000ครับ", SourceLangId.TH))
        // Mixed script / digits / punctuation.
        assertFalse(ShortLineTranslation.isDictionaryCandidate("hello", SourceLangId.TH))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("สวัสดีabc", SourceLangId.TH))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("สวัสดี123", SourceLangId.TH))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("๑๒๓", SourceLangId.TH))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("สวัสดี!", SourceLangId.TH))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("女孩", SourceLangId.TH))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("여자", SourceLangId.TH))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("かな", SourceLangId.TH))
        // Malformed combining marks / vowel-only strings.
        assertFalse(ShortLineTranslation.isDictionaryCandidate("\u0E48ก", SourceLangId.TH))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("\u0E31\u0E35", SourceLangId.TH))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("เ", SourceLangId.TH))
        // Too long (unspaced sentence / long compound over the cluster cap).
        assertFalse(
            ShortLineTranslation.isDictionaryCandidate("ฉันรักเธอมากเลยครับวันนี้", SourceLangId.TH),
        )
        assertFalse(ShortLineTranslation.isDictionaryCandidate("กรุงเทพมหานคร", SourceLangId.TH))
    }

    @Test fun `non thai dictionary candidate behavior is unchanged`() {
        assertTrue(ShortLineTranslation.isDictionaryCandidate("おんなのこ", SourceLangId.JA))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("女孩", SourceLangId.ZH))
        assertTrue(ShortLineTranslation.isDictionaryCandidate("여자", SourceLangId.KO))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("女孩", SourceLangId.KO))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("สวัสดี", SourceLangId.JA))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("สวัสดี", SourceLangId.ZH))
        assertFalse(ShortLineTranslation.isDictionaryCandidate("สวัสดี", SourceLangId.EN))
    }

    @Test fun `thai target gloss validation accepts thai and rejects other scripts`() {
        assertTrue(ShortLineTranslation.glossFitsTarget("สวัสดี", "th"))
        assertTrue(ShortLineTranslation.glossFitsTarget("สวัสดี", "th-TH"))
        assertTrue(ShortLineTranslation.glossFitsTarget("สวัสดี", "TH"))
        assertTrue(ShortLineTranslation.glossFitsTarget("สวัสดี", "th_TH"))
        assertTrue(ShortLineTranslation.glossFitsTarget("สวัสดีครับ", "th"))
        assertTrue(ShortLineTranslation.glossFitsTarget("คำว่า \"สวัสดี\" (hello)", "th"))
        assertTrue(ShortLineTranslation.glossFitsTarget("สวัสดี 123", "th"))

        // Latin / CJK / Hangul / digits-only glosses are not Thai.
        assertFalse(ShortLineTranslation.glossFitsTarget("girl", "th"))
        assertFalse(ShortLineTranslation.glossFitsTarget("hello", "th-TH"))
        assertFalse(ShortLineTranslation.glossFitsTarget("女孩", "th"))
        assertFalse(ShortLineTranslation.glossFitsTarget("かな", "th"))
        assertFalse(ShortLineTranslation.glossFitsTarget("여자", "th"))
        assertFalse(ShortLineTranslation.glossFitsTarget("๑๒๓", "th"))
        assertFalse(ShortLineTranslation.glossFitsTarget("", "th"))
        // Mixed leakage must still fail.
        assertFalse(ShortLineTranslation.glossFitsTarget("สวัสดี 女孩", "th"))
        assertFalse(ShortLineTranslation.glossFitsTarget("สวัสดี かな", "th"))
        assertFalse(ShortLineTranslation.glossFitsTarget("สวัสดี 여자", "th"))
    }

    @Test fun `thai gloss is rejected for non thai targets`() {
        assertFalse(ShortLineTranslation.glossFitsTarget("สวัสดี", "en"))
        assertFalse(ShortLineTranslation.glossFitsTarget("สวัสดี", "ja"))
        assertFalse(ShortLineTranslation.glossFitsTarget("สวัสดี", "zh"))
        assertFalse(ShortLineTranslation.glossFitsTarget("สวัสดี", "zh-Hant"))
        assertFalse(ShortLineTranslation.glossFitsTarget("สวัสดี", "ko"))
        // Existing targets keep working.
        assertTrue(ShortLineTranslation.glossFitsTarget("girl", "en"))
        assertTrue(ShortLineTranslation.glossFitsTarget("女孩", "zh"))
        assertTrue(ShortLineTranslation.glossFitsTarget("여자", "ko"))
        assertTrue(ShortLineTranslation.glossFitsTarget("かな", "ja"))
    }

    @Test fun `thai same language detection collapses regions and separators`() {
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.TH, "th"))
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.TH, "TH"))
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.TH, "th-TH"))
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.TH, "th_TH"))
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.TH, "th-th"))
        assertFalse(ShortLineTranslation.isSameLanguage(SourceLangId.TH, "en"))
        assertFalse(ShortLineTranslation.isSameLanguage(SourceLangId.TH, "ja"))
        assertFalse(ShortLineTranslation.isSameLanguage(SourceLangId.TH, "zh"))
        assertFalse(ShortLineTranslation.isSameLanguage(SourceLangId.TH, "  "))
        assertFalse(ShortLineTranslation.isSameLanguage(SourceLangId.JA, "th"))
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.JA, "ja-JP"))
        assertTrue(ShortLineTranslation.isSameLanguage(SourceLangId.KO, "ko-KR"))
    }

    @Test fun `thai gloss formatting keeps thai case and source punctuation`() {
        assertEquals("สวัสดี", ShortLineTranslation.formatGloss("สวัสดี", "สวัสดี"))
        assertEquals("สวัสดี!", ShortLineTranslation.formatGloss("สวัสดี", "สวัสดี!"))
        assertEquals("สวัสดี?", ShortLineTranslation.formatGloss("สวัสดี", "สวัสดี？"))
        assertEquals("สวัสดี", ShortLineTranslation.formatGloss("สวัสดี。", "สวัสดี"))
        // English gloss of a Thai line still gets normal English sentence casing.
        assertEquals("Hello!", ShortLineTranslation.formatGloss("hello", "สวัสดี!"))
        assertEquals("Your name", ShortLineTranslation.formatGloss("your name", "ชื่อของคุณ"))
        assertEquals("Your name!", ShortLineTranslation.formatGloss("your name", "ชื่อของคุณ!"))
        // NMT cleanup leaves Thai script untouched (no Latin casing assumption).
        assertEquals("สวัสดีครับ", ShortLineTranslation.cleanNmtOutput("  สวัสดีครับ  "))
        assertEquals("สวัสดี", ShortLineTranslation.cleanNmtOutput("สวัสดี,"))
        assertEquals("สวัสดี", ShortLineTranslation.cleanNmtOutput("สวัสดี", capitalize = false))
    }

    @Test fun `thai degenerate outputs are rejected while normal thai passes`() {
        // Normal Thai words / sentences and polite particles pass.
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("สวัสดี"))
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("สวัสดีครับ"))
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("ขอบคุณมาก"))
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("ไม่ใช่"))
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("ฉันรักเธอ"))
        assertFalse(OfflineFallbackTranslators.isDegenerateTranslation("สวัสดี ยินดีที่ได้รู้จัก"))
        // Looping tiny-NMT output: repeated word/chunk or one repeated consonant.
        assertTrue(
            OfflineFallbackTranslators.isDegenerateTranslation("สวัสดีสวัสดีสวัสดีสวัสดี"),
        )
        assertTrue(
            OfflineFallbackTranslators.isDegenerateTranslation("สวัสดีสวัสดีสวัสดีสวัสดีครับ"),
        )
        assertTrue(
            OfflineFallbackTranslators.isDegenerateTranslation("กกกกกกกกก"),
        )
        // Marks-only / punctuation-only noise is still degenerate.
        assertTrue(OfflineFallbackTranslators.isDegenerateTranslation("\u0E31\u0E35\u0E48"))
        assertTrue(OfflineFallbackTranslators.isDegenerateTranslation("ๆๆๆๆๆๆๆๆ"))
    }

    @Test fun `fallback pair collapses thai locale variants but preserves other pairs`() {
        assertNull(OfflineFallbackTranslators.forPair("th", "th-TH"))
        assertNull(OfflineFallbackTranslators.forPair("th-TH", "th"))
        assertNull(OfflineFallbackTranslators.forPair("th_TH", "th"))
        assertNull(OfflineFallbackTranslators.forPair("TH", "th-th"))
        assertNull(OfflineFallbackTranslators.forSentencePair("th", "th-TH"))
        assertTrue(OfflineFallbackTranslators.isSameTranslationLanguage("th", "th-TH"))
        assertFalse(OfflineFallbackTranslators.isSameTranslationLanguage("th", "en"))
        assertEquals("th", OfflineFallbackTranslators.canonicalTranslationCode("th-TH"))
        assertEquals("th", OfflineFallbackTranslators.canonicalTranslationCode("th_TH"))
        assertEquals("th", OfflineFallbackTranslators.canonicalTranslationCode("th"))
        assertEquals("en", OfflineFallbackTranslators.canonicalTranslationCode("en"))
        assertEquals("zh-Hant", OfflineFallbackTranslators.canonicalTranslationCode("zh-Hant"))
        assertNotNull(OfflineFallbackTranslators.forPair("th-TH", "en"))
        assertNotNull(OfflineFallbackTranslators.forPair("en", "th-TH"))
        assertNotNull(OfflineFallbackTranslators.forTarget("th-TH"))
        assertNotNull(OfflineFallbackTranslators.forPair("th", "en"))
        assertNotNull(OfflineFallbackTranslators.forPair("en", "th"))
        assertNotNull(OfflineFallbackTranslators.forTarget("th"))
        assertNotNull(OfflineFallbackTranslators.forSentencePair("th", "en"))
        // Existing exact-tag behavior is unchanged.
        assertNull(OfflineFallbackTranslators.forPair("ja", "ja"))
        assertNull(OfflineFallbackTranslators.forPair("en", "EN"))
        assertNotNull(OfflineFallbackTranslators.forPair("ja", "en"))
        assertNotNull(OfflineFallbackTranslators.forPair("zh-Hant", "zh"))
    }
}
