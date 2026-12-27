package com.huabi.lens.ui.reader

import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderTextFormattingTest {

    @Test
    fun repeatedLeadingChapterTitleIsDropped() {
        val paragraphs = listOf("第一章 坂の上の灯り", "放課後、エマはいつもの坂道をのぼった。")
        assertEquals(
            listOf("放課後、エマはいつもの坂道をのぼった。"),
            ReaderTextFormatting.withoutRepeatedTitle(paragraphs, "第一章 坂の上の灯り"),
        )
        assertEquals(paragraphs, ReaderTextFormatting.withoutRepeatedTitle(paragraphs, "別の章"))
        assertEquals(paragraphs, ReaderTextFormatting.withoutRepeatedTitle(paragraphs, null))
        assertEquals(emptyList<String>(), ReaderTextFormatting.withoutRepeatedTitle(emptyList(), "章"))
    }

    @Test
    fun repeatedTitleComparisonIgnoresWhitespace() {
        val paragraphs = listOf("第一章   坂の上の灯り", "本文")
        assertEquals(
            listOf("本文"),
            ReaderTextFormatting.withoutRepeatedTitle(paragraphs, " 第一章 坂の上の灯り "),
        )
    }

    @Test
    fun bookLanguageMetadataWinsOverAppFallback() {
        assertEquals(SourceLangId.ZH, ReaderBookLanguage.langIdFor("zh-CN", SourceLangId.JA))
        assertEquals(SourceLangId.ZH, ReaderBookLanguage.langIdFor("zh", SourceLangId.JA))
        assertEquals(SourceLangId.ZH_HANT, ReaderBookLanguage.langIdFor("zh-Hant", SourceLangId.JA))
        assertEquals(SourceLangId.ZH_HANT, ReaderBookLanguage.langIdFor("zh_TW", SourceLangId.JA))
        assertEquals(SourceLangId.JA, ReaderBookLanguage.langIdFor("ja", SourceLangId.EN))
        assertEquals(SourceLangId.EN, ReaderBookLanguage.langIdFor("en-US", SourceLangId.JA))
        assertEquals(SourceLangId.JA, ReaderBookLanguage.langIdFor(null, SourceLangId.JA))
        assertEquals(SourceLangId.JA, ReaderBookLanguage.langIdFor("unknown", SourceLangId.JA))
    }

    @Test
    fun furiganaNeverSitsOverDigitsOrLatinButAllowsPinyin() {
        fun span(surface: String, start: Int, endExclusive: Int, reading: String) = ReaderWordSpan(
            start = start,
            endExclusive = endExclusive,
            surface = surface,
            lookupForm = surface,
            reading = reading,
            token = com.huabi.lens.language.TokenSpan(surface = surface, lookupForm = surface, reading = reading),
        )
        val spans = listOf(
            span("2", 0, 1, "ふつ"),
            span("26日", 2, 5, "にむいか"),
            span("今日", 6, 8, "きょう"),
            span("今", 9, 10, "jīn"),
        )
        val rendered = ReaderFurigana.render("2、26日、今日、今", spans, showReadings = true)
        assertEquals("2、26日、今日(きょう)、今(jīn)", rendered.text)
    }
}
