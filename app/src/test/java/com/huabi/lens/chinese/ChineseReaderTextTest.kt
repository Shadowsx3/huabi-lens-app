package com.huabi.lens.chinese

import com.huabi.lens.model.DictionaryResponse
import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.PreloadResult
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageEngine
import com.huabi.lens.language.SourceLanguageProfiles
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.ui.reader.ReaderBookLanguage
import com.huabi.lens.ui.reader.ReaderFurigana
import com.huabi.lens.ui.reader.ReaderSentence
import com.huabi.lens.ui.reader.ReaderSentences
import com.huabi.lens.ui.reader.ReaderTextFormatting
import com.huabi.lens.ui.reader.ReaderWordSpan
import com.huabi.lens.ui.reader.fillReadingHints
import com.huabi.lens.ui.reader.offlineTranslationSourceCode
import com.huabi.lens.ui.reader.tokenizeReaderSpans
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Chinese reader text behavior: Simplified and Traditional sentence
 * splitting, mixed kana/hanzi routing, Chinese quote/bracket boundaries,
 * per-book language tags, pinyin hint rendering and ruby/pinyin suppression.
 */
class ChineseReaderTextTest {

    private fun span(surface: String, start: Int, endExclusive: Int, reading: String): ReaderWordSpan =
        ReaderWordSpan(
            start = start,
            endExclusive = endExclusive,
            surface = surface,
            lookupForm = surface,
            reading = reading,
            token = TokenSpan(surface = surface, lookupForm = surface, reading = reading.ifEmpty { null }),
        )

    @Test
    fun chineseLanguageCodesUseSharedCjkSplitterEvenWithQuotedKana() {
        // Chinese books can quote Japanese words in kana (カラオケ, パーティー);
        // the explicit Chinese code must still pick the CJK quote/bracket-aware
        // splitter rather than the Latin-oriented multilingual fallback.
        assertTrue(ReaderSentences.prefersCjkSplitter("zh-CN", "我買了「カラオケ」的設備。"))
        assertTrue(ReaderSentences.prefersCjkSplitter("zh-Hant", "他喜歡唱カラオケ。"))
        assertTrue(ReaderSentences.prefersCjkSplitter("zh-HK", "佢哋去咗カラオケ。"))
        assertTrue(ReaderSentences.prefersCjkSplitter("zh-Hant-TW", "這是パーティー。"))
        assertTrue(ReaderSentences.prefersCjkSplitter("ja", "彼はカラオケが好き。"))
        assertTrue(ReaderSentences.prefersCjkSplitter("ja-JP", "漢字"))
        // No language code: kana remains the fallback signal.
        assertTrue(ReaderSentences.prefersCjkSplitter("", "我喜歡カラオケ。"))
        assertFalse(ReaderSentences.prefersCjkSplitter("", "我喜歡中文。"))
        assertFalse(ReaderSentences.prefersCjkSplitter("en", "hello"))
    }

    @Test
    fun simplifiedAndTraditionalSentencesSplitWithQuotesAndExactOffsets() {
        val simplified = "今天天气很好。我们去公园，好吗？「真的吗？」他问。"
        val zhCn = ReaderSentences.split(simplified, "zh-CN")
        assertEquals(
            listOf("今天天气很好。", "我们去公园，好吗？", "「真的吗？」他问。"),
            zhCn.map { it.text },
        )
        for (s in zhCn) assertEquals(s.text, simplified.substring(s.start, s.end))

        val traditional = "今天天氣很好。我們去公園，好嗎？「真的嗎？」他問。"
        val zhHant = ReaderSentences.split(traditional, "zh-Hant")
        assertEquals(
            listOf("今天天氣很好。", "我們去公園，好嗎？", "「真的嗎？」他問。"),
            zhHant.map { it.text },
        )
        for (s in zhHant) assertEquals(s.text, traditional.substring(s.start, s.end))
    }

    @Test
    fun chineseCurlyQuotesAndFullWidthPeriodStayBalanced() {
        val source = "他說：“你好。”然後走了．我們也走吧。"
        val sentences = ReaderSentences.split(source, "zh-Hant")
        assertEquals(
            listOf("他說：“你好。”然後走了．", "我們也走吧。"),
            sentences.map { it.text },
        )
        for (s in sentences) assertEquals(s.text, source.substring(s.start, s.end))
    }

    @Test
    fun asciiQuestionMarkBeforeChineseCharacterStillEndsSentence() {
        val source = "這是什麼?我來看看。"
        val sentences = ReaderSentences.split(source, "zh-TW")
        assertEquals(listOf("這是什麼?", "我來看看。"), sentences.map { it.text })
        for (s in sentences) assertEquals(s.text, source.substring(s.start, s.end))
    }

    @Test
    fun mixedKanaChineseSentenceIsNotMangledByJapaneseSplitter() {
        val source = "我買了「カラオケ」的設備。真的嗎？"
        val sentences = ReaderSentences.split(source, "zh-Hant")
        assertEquals(
            listOf("我買了「カラオケ」的設備。", "真的嗎？"),
            sentences.map { it.text },
        )
        for (s in sentences) assertEquals(s.text, source.substring(s.start, s.end))
    }

    @Test
    fun sentenceAtKeepsChineseClosingQuotesWithTheSentence() {
        val text = "他說：「你好。」然後走了。"
        assertEquals("他說：「你好。」", ReaderSentence.sentenceAt(text, text.indexOf("你")))
        assertEquals("然後走了。", ReaderSentence.sentenceAt(text, text.indexOf("然")))
        val fullWidthPeriod = "第一句．第二句．"
        assertEquals(
            "第二句．",
            ReaderSentence.sentenceAt(fullWidthPeriod, fullWidthPeriod.indexOf("二")),
        )
    }

    @Test
    fun bookLanguageRecognizesTraditionalAndSimplifiedTagVariants() {
        assertEquals(SourceLangId.ZH_HANT, ReaderBookLanguage.langIdFor("zh-CHT", SourceLangId.JA))
        assertEquals(SourceLangId.ZH_HANT, ReaderBookLanguage.langIdFor("zh-Hant-TW", SourceLangId.JA))
        assertEquals(SourceLangId.ZH_HANT, ReaderBookLanguage.langIdFor("zh-HK", SourceLangId.JA))
        assertEquals(SourceLangId.ZH_HANT, ReaderBookLanguage.langIdFor("zh_Hant_HK", SourceLangId.JA))
        assertEquals(SourceLangId.ZH_HANT, ReaderBookLanguage.langIdFor("cmn-Hant-TW", SourceLangId.JA))
        assertEquals(SourceLangId.ZH, ReaderBookLanguage.langIdFor("zh-CN", SourceLangId.JA))
        assertEquals(SourceLangId.ZH, ReaderBookLanguage.langIdFor("zh-Hans-SG", SourceLangId.JA))
        assertEquals(SourceLangId.ZH, ReaderBookLanguage.langIdFor("zh-CHS", SourceLangId.JA))
        assertEquals(SourceLangId.ZH, ReaderBookLanguage.langIdFor("zh-Hans-TW", SourceLangId.JA))
        assertEquals(SourceLangId.ZH, ReaderBookLanguage.langIdFor("cmn-CN", SourceLangId.JA))
        assertTrue(ReaderBookLanguage.usesPinyin("zh-Hant"))
        assertTrue(ReaderBookLanguage.supportsReadingHints("zh-Hant"))
        assertTrue(ReaderBookLanguage.usesPinyin("zh-TW"))
        assertEquals(SourceLangId.ZH_HANT, ReaderBookLanguage.parseExplicit("zh-CHT"))
        assertEquals(SourceLangId.ZH_HANT, ReaderBookLanguage.parseExplicit("cmn-Hant-TW"))
        assertEquals(SourceLangId.ZH, ReaderBookLanguage.parseExplicit("zh-CN"))
        assertEquals(null, ReaderBookLanguage.parseExplicit("Klingon"))
    }

    @Test
    fun chineseRubyPinyinIsDroppedFromPlainTextAndEntitiesDecode() {
        val html = "<p>我們<ruby>學習<rt>xué xí</rt></ruby>中文，" +
            "<ruby><rb>漢</rb><rp>（</rp><rt>hàn</rt><rp>）</rp></ruby>字。</p>"
        val stripped = ReaderTextFormatting.stripHtml(html)
        assertFalse(stripped.contains("xu"))
        assertFalse(stripped.contains("hàn"))
        assertEquals(listOf("我們學習中文，漢字。"), ReaderTextFormatting.splitParagraphs(stripped))

        val paragraphs = ReaderTextFormatting.paragraphsForText(
            "  ",
            "<p>&ldquo;你好&rdquo;&hellip;&#x4E2D;&#25991;&nbsp;世界</p>",
        )
        assertEquals(listOf("\u201C你好\u201D\u2026中文 世界"), paragraphs)
        assertEquals("\u201C你好\u201D", ReaderTextFormatting.decodeEntities("&ldquo;你好&rdquo;"))
    }

    @Test
    fun pinyinRendersInParenthesesForSimplifiedAndTraditionalSurfaces() {
        val paragraph = "我們學習中文"
        val spans = listOf(
            span("我們", 0, 2, "wǒ men"),
            span("學習", 2, 4, "xué xí"),
            span("中文", 4, 6, "zhōng wén"),
        )
        val rendered = ReaderFurigana.render(paragraph, spans, showReadings = true)
        assertEquals("我們(wǒ men)學習(xué xí)中文(zhōng wén)", rendered.text)
        assertEquals(3, rendered.readingRanges.size)
        for (s in rendered.spans) {
            assertEquals(s.surface, rendered.text.substring(s.start, s.endExclusive))
        }
        for (range in rendered.readingRanges) {
            assertTrue(rendered.text.substring(range.first, range.last + 1).isNotBlank())
        }
        // Toggle off: the paragraph is untouched.
        val off = ReaderFurigana.render(paragraph, spans, showReadings = false)
        assertEquals(paragraph, off.text)
        assertTrue(off.readingRanges.isEmpty())

        val simplified = listOf(
            span("学习", 0, 2, "xué xí"),
            span("汉字", 2, 4, "hàn zì"),
        )
        assertEquals(
            "学习(xué xí)汉字(hàn zì)",
            ReaderFurigana.render("学习汉字", simplified, showReadings = true).text,
        )
    }

    @Test
    fun furiganaNeverSitsOverDigitsLatinOrDecorationsButHandlesExtensionBHan() {
        val paragraph = "3月T恤𠮷"
        val spans = listOf(
            span("3月", 0, 2, "sān yuè"),
            span("T恤", 2, 4, "T xù"),
            span("𠮷", 4, 6, "jí"),
        )
        val rendered = ReaderFurigana.render(paragraph, spans, showReadings = true)
        assertEquals("3月T恤𠮷(jí)", rendered.text)
        assertTrue(ReaderFurigana.isKanjiSurface("𠮷"))
        assertTrue(ReaderFurigana.isKanjiSurface("學習"))
        assertFalse(ReaderFurigana.isKanjiSurface("abc"))
    }

    @Test
    fun fillReadingHintsFillsEveryBlankChineseTokenAndPreservesHeteronyms() {
        // 东西 carries the heteronym reading dōngxi from tokenize(); the other
        // tokens are blank and must still receive their pinyin hints.
        val spans = listOf(
            span("东西", 0, 2, "dōngxi"),
            span("学习", 2, 4, ""),
            span("中文", 4, 6, ""),
        )
        val hints = listOf(
            HintTextAnnotation(0, 1, "dōng"),
            HintTextAnnotation(1, 2, "xi"),
            HintTextAnnotation(2, 3, "xué"),
            HintTextAnnotation(3, 4, "xí"),
            HintTextAnnotation(4, 5, "zhōng"),
            HintTextAnnotation(5, 6, "wén"),
        )
        val filled = fillReadingHints(spans, hints)
        assertEquals(listOf("dōngxi", "xué xí", "zhōng wén"), filled.map { it.reading })
        assertEquals(
            "东西(dōngxi)学习(xué xí)中文(zhōng wén)",
            ReaderFurigana.render("东西学习中文", filled, showReadings = true).text,
        )
        // A token with no overlapping hint stays blank rather than guessed.
        val partial = fillReadingHints(listOf(span("中文", 0, 2, "")), listOf(HintTextAnnotation(0, 1, "zhōng")))
        assertEquals("zhōng", partial.single().reading)
        val none = fillReadingHints(listOf(span("中文", 0, 2, "")), emptyList())
        assertEquals("", none.single().reading)
    }

    @Test
    fun tokenizeReaderSpansFillsBlankPinyinDespiteHeteronymReading() = runBlocking {
        val hints = listOf(
            HintTextAnnotation(0, 1, "dōng"),
            HintTextAnnotation(1, 2, "xi"),
            HintTextAnnotation(2, 3, "xué"),
            HintTextAnnotation(3, 4, "xí"),
            HintTextAnnotation(4, 5, "zhōng"),
            HintTextAnnotation(5, 6, "wén"),
        )
        val engine = object : SourceLanguageEngine {
            override val profile = SourceLanguageProfiles[SourceLangId.ZH_HANT]
            override suspend fun preload(): PreloadResult = PreloadResult.Success
            override suspend fun tokenize(text: String): List<TokenSpan> = listOf(
                TokenSpan("東西", "東西", "dōngxi"),
                TokenSpan("學習", "學習", null),
                TokenSpan("中文", "中文", null),
            )
            override suspend fun lookup(word: String, reading: String?): DictionaryResponse? = null
            override suspend fun annotateForHintText(text: String): List<HintTextAnnotation> = hints
            override fun close() {}
        }
        val spans = tokenizeReaderSpans(engine, "東西學習中文")
        assertEquals(listOf("dōngxi", "xué xí", "zhōng wén"), spans.map { it.reading })
        assertEquals(listOf("東西", "學習", "中文"), spans.map { it.surface })
    }

    @Test
    fun offlineSentenceTranslationCollapsesChineseVariantsToSharedCode() {
        assertEquals("zh", offlineTranslationSourceCode(SourceLangId.ZH_HANT))
        assertEquals("zh", offlineTranslationSourceCode(SourceLangId.ZH))
        assertEquals("ja", offlineTranslationSourceCode(SourceLangId.JA))
    }
}
