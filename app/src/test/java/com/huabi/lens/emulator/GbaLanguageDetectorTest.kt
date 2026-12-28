package com.huabi.lens.emulator

import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure JVM tests for kana/Hanzi/Latin language and Chinese script detection. */
class GbaLanguageDetectorTest {

    @Test
    fun emptyOrSymbolOnlyTextReturnsNull() {
        assertNull(GbaLanguageDetector.detectFromText(""))
        assertNull(GbaLanguageDetector.detectFromText("   "))
        assertNull(GbaLanguageDetector.detectFromText("12345"))
        assertNull(GbaLanguageDetector.detectFromText("!!! --- ???"))
        assertNull(GbaLanguageDetector.detectFromText("♪→□×", SourceLangId.ES))
    }

    @Test
    fun kanaAloneOrWithKanjiIsJapanese() {
        assertEquals(SourceLangId.JA, GbaLanguageDetector.detectFromText("こんにちは"))
        assertEquals(SourceLangId.JA, GbaLanguageDetector.detectFromText("ゲーム"))
        assertEquals(SourceLangId.JA, GbaLanguageDetector.detectFromText("日本語のゲーム"))
        assertEquals(SourceLangId.JA, GbaLanguageDetector.detectFromText("セーブしますか？", SourceLangId.EN))
        assertEquals(SourceLangId.JA, GbaLanguageDetector.detectFromText("ｹﾞｰﾑ"))
    }

    @Test
    fun simplifiedChineseWithoutKanaIsSimplified() {
        assertEquals(SourceLangId.ZH, GbaLanguageDetector.detectFromText("简体中文"))
        assertEquals(SourceLangId.ZH, GbaLanguageDetector.detectFromText("请选择开始游戏"))
        assertEquals(SourceLangId.ZH, GbaLanguageDetector.detectFromText("开始游戏", SourceLangId.JA))
    }

    @Test
    fun traditionalChineseWithoutKanaIsTraditional() {
        assertEquals(SourceLangId.ZH_HANT, GbaLanguageDetector.detectFromText("繁體中文"))
        assertEquals(SourceLangId.ZH_HANT, GbaLanguageDetector.detectFromText("請選擇開始遊戲"))
        assertEquals(SourceLangId.ZH_HANT, GbaLanguageDetector.detectFromText("存檔與設定", SourceLangId.EN))
    }

    @Test
    fun hangulIsKoreanRegardlessOfFallback() {
        assertEquals(SourceLangId.KO, GbaLanguageDetector.detectFromText("한국어"))
        assertEquals(SourceLangId.KO, GbaLanguageDetector.detectFromText("게임 시작", SourceLangId.JA))
        assertEquals(SourceLangId.KO, GbaLanguageDetector.detectFromText("한국어 게임", SourceLangId.EN))
        assertEquals("ko", SourceLangId.KO.code)
    }

    @Test
    fun thaiScriptIsDetectedRegardlessOfFallback() {
        assertEquals(SourceLangId.TH, GbaLanguageDetector.detectFromText("สวัสดีครับ"))
        assertEquals(SourceLangId.TH, GbaLanguageDetector.detectFromText("ยินดีต้อนรับ", SourceLangId.EN))
        assertEquals(SourceLangId.TH, GbaLanguageDetector.detectFromText("HP 100 เลือด", SourceLangId.JA))
        assertEquals("th", SourceLangId.TH.code)
        // Thai punctuation or digits alone are not letters.
        assertNull(GbaLanguageDetector.detectFromText("๑๒๓ !!!", SourceLangId.TH))
    }

    @Test
    fun latinTextUsesEnglishOnlyWithEnoughLetters() {
        assertEquals(SourceLangId.EN, GbaLanguageDetector.detectFromText("Press Start"))
        assertEquals(SourceLangId.EN, GbaLanguageDetector.detectFromText("HELLO"))
        assertEquals(SourceLangId.EN, GbaLanguageDetector.detectFromText("Continue?", SourceLangId.JA))
        // Too short to be meaningful: ambiguous, so the fallback is used.
        assertEquals(SourceLangId.JA, GbaLanguageDetector.detectFromText("OK"))
        assertEquals(SourceLangId.ES, GbaLanguageDetector.detectFromText("Sí", SourceLangId.ES))
        assertEquals(GbaLanguageDetector.MIN_LATIN_LETTERS, 4)
    }

    @Test
    fun chineseScriptConversionDiffDirectionIsUsed() {
        assertEquals(SourceLangId.ZH, GbaLanguageDetector.detectChineseScript("简体中文"))
        assertEquals(SourceLangId.ZH_HANT, GbaLanguageDetector.detectChineseScript("繁體中文"))
        // The majority script wins in mixed text.
        assertEquals(SourceLangId.ZH_HANT, GbaLanguageDetector.detectChineseScript("简体中文遊戲遊戲"))
        assertEquals(SourceLangId.ZH, GbaLanguageDetector.detectChineseScript("繁體中文游戏游戏"))
    }

    @Test
    fun chineseScriptTiesAndNonHanziUseFallback() {
        assertEquals(SourceLangId.ZH, GbaLanguageDetector.detectChineseScript("中文"))
        assertEquals(SourceLangId.ZH_HANT, GbaLanguageDetector.detectChineseScript("中文", SourceLangId.ZH_HANT))
        assertEquals(
            SourceLangId.ES,
            GbaLanguageDetector.detectChineseScript("plain latin", SourceLangId.ES),
        )
        assertEquals(SourceLangId.ZH, GbaLanguageDetector.detectChineseScript(""))
        assertEquals(
            SourceLangId.ZH_HANT,
            GbaLanguageDetector.detectChineseScript("中文", SourceLangId.ZH_HANT),
        )
    }

    @Test
    fun hanziTieInDetectFromTextReturnsCallerFallback() {
        assertEquals(
            SourceLangId.ZH_HANT,
            GbaLanguageDetector.detectFromText("中文", SourceLangId.ZH_HANT),
        )
        // Unsupported script letters are meaningful text but ambiguous for this detector.
        assertEquals(SourceLangId.JA, GbaLanguageDetector.detectFromText("Привет"))
        assertEquals(SourceLangId.EN, GbaLanguageDetector.detectFromText("Привет", SourceLangId.EN))
    }
}
