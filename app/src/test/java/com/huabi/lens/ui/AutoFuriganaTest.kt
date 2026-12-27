package com.huabi.lens.ui

import com.huabi.lens.OverlayMode
import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the automatic reading-hint decisions in [AutoFurigana]: which runs
 * take furigana, when the overlay hint pass should run, how inline furigana
 * and inline pinyin stay separate opt-ins, and which kanji an annotation
 * left unread.
 */
class AutoFuriganaTest {

    @Test fun `kanji runs skip kana katakana and latin`() {
        val runs = AutoFurigana.kanjiRuns("食べて、飲む。ABCが")
        assertEquals(listOf("食", "飲"), runs.map { it.text })
        assertEquals(listOf(0 to 1, 4 to 5), runs.map { it.start to it.end })

        assertEquals(
            listOf("今日", "天気"),
            AutoFurigana.kanjiRuns("今日はいい天気ですね").map { it.text },
        )
        // 々 is part of its run; the katakana long-vowel mark is not kanji.
        assertEquals(listOf("人々"), AutoFurigana.kanjiRuns("人々とコーヒー").map { it.text })
        assertTrue(AutoFurigana.kanjiRuns("ひらがなとカタカナ123").isEmpty())
        assertTrue(AutoFurigana.kanjiRuns("").isEmpty())
    }

    @Test fun `readings are hiragana and never attach to kana or equal surfaces`() {
        assertEquals("たべる", AutoFurigana.readingFor("食べる", "タベル"))
        assertEquals("たべる", AutoFurigana.readingFor("食べる", "たべる"))
        assertEquals("こーひー", AutoFurigana.toHiragana("コーヒー"))
        assertNull(AutoFurigana.readingFor("食べる", "食べる"))
        assertNull(AutoFurigana.readingFor("食べる", "  "))
        assertNull(AutoFurigana.readingFor("ひらがな", "ひらがな"))
        assertNull(AutoFurigana.readingFor("コーヒー", "コーヒー"))
        assertNull(AutoFurigana.readingFor("ABC", "エービーシー"))
        assertFalse(AutoFurigana.needsReading("カタカナ", "かたかな"))
        assertTrue(AutoFurigana.needsReading("食べる", "タベル"))
    }

    @Test fun `pure kana lines are recognized`() {
        assertTrue(AutoFurigana.isPureKana("ひらがな"))
        assertTrue(AutoFurigana.isPureKana("カタカナ"))
        assertTrue(AutoFurigana.isPureKana("そうですね。"))
        assertFalse(AutoFurigana.isPureKana("食べる"))
        assertFalse(AutoFurigana.isPureKana("ABC"))
        assertFalse(AutoFurigana.isPureKana(""))
    }

    @Test fun `overlay auto readings need hint mode a hinted language and kanji or hanzi`() {
        assertTrue(AutoFurigana.shouldAnnotateOverlay(SourceLangId.JA, OverlayMode.FURIGANA, "食べる"))
        assertFalse(AutoFurigana.shouldAnnotateOverlay(SourceLangId.JA, OverlayMode.FURIGANA, "たべる"))
        assertFalse(AutoFurigana.shouldAnnotateOverlay(SourceLangId.JA, OverlayMode.FURIGANA, "カタカナ"))
        assertFalse(AutoFurigana.shouldAnnotateOverlay(SourceLangId.JA, OverlayMode.FURIGANA, "hello"))
        assertFalse(AutoFurigana.shouldAnnotateOverlay(SourceLangId.JA, OverlayMode.TRANSLATION, "食べる"))
        assertFalse(AutoFurigana.shouldAnnotateOverlay(SourceLangId.JA, OverlayMode.DEFINITIONS, "食べる"))
        assertFalse(AutoFurigana.shouldAnnotateOverlay(SourceLangId.EN, OverlayMode.FURIGANA, "eat"))

        assertTrue(AutoFurigana.shouldAnnotateOverlay(SourceLangId.ZH, OverlayMode.FURIGANA, "汉字"))
        assertTrue(AutoFurigana.shouldAnnotateOverlay(SourceLangId.ZH_HANT, OverlayMode.FURIGANA, "漢字"))
        assertFalse(AutoFurigana.shouldAnnotateOverlay(SourceLangId.ZH, OverlayMode.FURIGANA, "hello"))
        assertFalse(AutoFurigana.shouldAnnotateOverlay(SourceLangId.ZH, OverlayMode.TRANSLATION, "汉字"))
    }

    @Test fun `inline furigana and inline pinyin are separate opt-ins and default off`() {
        assertFalse(AutoFurigana.inlineReadingsVisible(SourceLangId.JA, showFuriganaInline = false))
        assertTrue(AutoFurigana.inlineReadingsVisible(SourceLangId.JA, showFuriganaInline = true))
        assertFalse(
            AutoFurigana.inlineReadingsVisible(
                SourceLangId.ZH, showFuriganaInline = false, showPinyinInline = false,
            ),
        )
        assertTrue(
            AutoFurigana.inlineReadingsVisible(
                SourceLangId.ZH, showFuriganaInline = false, showPinyinInline = true,
            ),
        )
        // The legacy Japanese toggle must not force pinyin on a Chinese reader
        // once the dedicated pinyin preference is passed.
        assertFalse(
            AutoFurigana.inlineReadingsVisible(
                SourceLangId.ZH, showFuriganaInline = true, showPinyinInline = false,
            ),
        )
        assertFalse(AutoFurigana.inlineReadingsVisible(SourceLangId.EN, true, true))
    }

    @Test fun `uncovered kanji runs report kanji an annotation left unread`() {
        val taberu = "食べる"
        assertTrue(
            AutoFurigana.uncoveredKanjiRuns(taberu, listOf(HintTextAnnotation(0, 1, "た"))).isEmpty(),
        )
        assertEquals(
            listOf("食"),
            AutoFurigana.uncoveredKanjiRuns(taberu, emptyList()).map { it.text },
        )
        assertEquals(
            listOf("字"),
            AutoFurigana.uncoveredKanjiRuns("漢字", listOf(HintTextAnnotation(0, 1, "かん"))).map { it.text },
        )
        assertEquals(
            listOf("天気"),
            AutoFurigana.uncoveredKanjiRuns(
                "今日は天気", listOf(HintTextAnnotation(0, 2, "きょう")),
            ).map { it.text },
        )
        // Zero-length and out-of-bounds ranges never throw.
        assertEquals(
            listOf("漢字"),
            AutoFurigana.uncoveredKanjiRuns("漢字", listOf(HintTextAnnotation(1, 1, ""))).map { it.text },
        )
        assertTrue(
            AutoFurigana.uncoveredKanjiRuns("漢字", listOf(HintTextAnnotation(-4, 99, "かんじ"))).isEmpty(),
        )
        assertTrue(AutoFurigana.uncoveredKanjiRuns("", listOf(HintTextAnnotation(0, 1, "た"))).isEmpty())
    }

    @Test fun `reading labels normalize per language`() {
        assertEquals("たべる", AutoFurigana.readingLabel(SourceLangId.JA, "タベル"))
        assertEquals("yín háng", AutoFurigana.readingLabel(SourceLangId.ZH, "yin2 hang2"))
        assertEquals("yín háng", AutoFurigana.readingLabel(SourceLangId.ZH_HANT, "ㄧㄣˊ ㄏㄤˊ"))
        assertNull(AutoFurigana.readingLabel(SourceLangId.ZH, "  "))
        assertNull(AutoFurigana.readingLabel(SourceLangId.EN, "yín háng"))
    }
}
