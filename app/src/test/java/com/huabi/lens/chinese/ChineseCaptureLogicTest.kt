package com.huabi.lens.chinese

import com.huabi.lens.OverlayMode
import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ui.AutoFurigana
import com.huabi.lens.ui.TranslationIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Chinese capture/overlay decision logic that is pure Kotlin: which source
 * text needs translation, what counts as a redundant (skipped) chip, and
 * when an automatic reading pass applies to Chinese/Japanese text.
 */
class ChineseCaptureLogicTest {

    // ── translation identity / chip skip ────────────────────────────────

    @Test fun `chinese punctuation-only and symbol rows are not translatable`() {
        assertFalse(TranslationIdentity.isTranslatableSource("。，！？"))
        assertFalse(TranslationIdentity.isTranslatableSource("……！！"))
        assertFalse(TranslationIdentity.isTranslatableSource("１２３"))
        assertTrue(TranslationIdentity.isTranslatableSource("今天天气很好"))
        assertTrue(TranslationIdentity.isTranslatableSource("今天的天氣"))
        assertTrue(TranslationIdentity.isTranslatableSource("OK 好的"))
    }

    @Test fun `chinese identical translations are skipped while script conversions paint`() {
        assertTrue(TranslationIdentity.isRedundantTranslation("今天天气很好", "今天天气很好"))
        assertTrue(TranslationIdentity.isRedundantTranslation("今天天气很好。", "今天天气很好"))
        // Simplified <-> Traditional conversion is a real change, never skipped.
        assertFalse(TranslationIdentity.isRedundantTranslation("汉语", "漢語"))
        assertFalse(TranslationIdentity.isRedundantTranslation("今天天气很好", "今天的天氣很好"))
        assertTrue(TranslationIdentity.isRedundantTranslation("今天天气很好", "   "))
        assertTrue(TranslationIdentity.isRedundantTranslation("汉语", "汉语"))
    }

    // ── automatic reading gates ─────────────────────────────────────────

    @Test fun `chinese reading gate needs pinyin hint mode and hanzi text`() {
        assertTrue(AutoFurigana.shouldAnnotateOverlay(SourceLangId.ZH, OverlayMode.FURIGANA, "今天天气很好"))
        assertTrue(AutoFurigana.shouldAnnotateOverlay(SourceLangId.ZH_HANT, OverlayMode.FURIGANA, "今天的天氣"))
        assertFalse(AutoFurigana.shouldAnnotateOverlay(SourceLangId.ZH, OverlayMode.TRANSLATION, "今天天气很好"))
        assertFalse(AutoFurigana.shouldAnnotateOverlay(SourceLangId.ZH, OverlayMode.FURIGANA, "hello"))
        assertFalse(AutoFurigana.shouldAnnotateOverlay(SourceLangId.ZH, OverlayMode.FURIGANA, "。！？"))
        assertFalse("kana-only text is nothing for Chinese pinyin", AutoFurigana.isAnnotatableText(SourceLangId.ZH, "こんにちは"))
        assertTrue(AutoFurigana.isAnnotatableText(SourceLangId.ZH, "汉字"))
        assertFalse(AutoFurigana.isAnnotatableText(SourceLangId.EN, "hello"))
        assertFalse(AutoFurigana.hasReadableHint(SourceLangId.RU))
        assertTrue(AutoFurigana.hasReadableHint(SourceLangId.ZH_HANT))
    }

    @Test fun `chinese kanji ranges and reading labels cover traditional and numbered pinyin`() {
        assertTrue(AutoFurigana.isHanzi('汉'))
        assertTrue(AutoFurigana.isHanzi('漢'))
        assertTrue(AutoFurigana.isHanzi('\u3400'))
        assertFalse(AutoFurigana.isHanzi('あ'))
        assertFalse(AutoFurigana.isHanzi('々'))
        assertEquals(1, AutoFurigana.kanjiRuns("abc今天def").size)
        assertEquals("今天", AutoFurigana.kanjiRuns("abc今天def").single().text)
        assertEquals("nǐ hǎo", AutoFurigana.readingLabel(SourceLangId.ZH, "ni3 hao3"))
        assertEquals("nǐ hǎo", AutoFurigana.readingLabel(SourceLangId.ZH_HANT, "nǐ hǎo"))
        assertEquals(null, AutoFurigana.readingLabel(SourceLangId.ZH, "  "))
        assertEquals("あ", AutoFurigana.toHiragana("ア"))
    }

    @Test fun `uncovered kanji runs report gaps for fallback diagnostics`() {
        val text = "今天天气很好"
        val covered = listOf(HintTextAnnotation(0, 2, "jīn tiān"), HintTextAnnotation(2, 4, "tiān qì"))
        val gaps = AutoFurigana.uncoveredKanjiRuns(text, covered)
        assertEquals(listOf("很好"), gaps.map { it.text })
        assertTrue(AutoFurigana.uncoveredKanjiRuns("hello", covered).isEmpty())
    }
}
