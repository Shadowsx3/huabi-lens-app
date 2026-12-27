package com.huabi.lens.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Reader text-formatting and sentence-detection regressions for EPUB/text and
 * OCR-derived bodies: ruby readings must stay out of plain text (both in the
 * primary EPUB text and in the HTML fallback), hard line breaks survive, and
 * Japanese/English sentence splitting keeps quotes, decimals, abbreviations
 * and paragraph offsets intact.
 */
class ReaderDetectionFormattingTest {

    @Test
    fun stripHtmlDropsRubyReadingsAndRpMarkers() {
        val html = "<p>彼は<ruby>漢<rt>かん</rt></ruby>を<ruby><rb>読</rb><rp>（</rp><rt>よ</rt><rp>）</rp></ruby>む。</p>"
        val stripped = ReaderTextFormatting.stripHtml(html)
        assertFalse(stripped.contains("かん"))
        assertFalse(stripped.contains("よ"))
        assertFalse(stripped.contains("（"))
        assertEquals(listOf("彼は漢を読む。"), ReaderTextFormatting.splitParagraphs(stripped))
    }

    @Test
    fun paragraphsForTextHtmlFallbackDoesNotDuplicateRubyReadings() {
        val html = "<p>吾輩は<ruby>猫<rt>ねこ</rt></ruby>である。</p>" +
            "<p>名前は<ruby>漢<rt>かん</rt></ruby>字にする。</p>"
        val paragraphs = ReaderTextFormatting.paragraphsForText("   ", html)
        assertEquals(
            listOf("吾輩は猫である。", "名前は漢字にする。"),
            paragraphs,
        )
        // Primary plain text still wins over the HTML rendition.
        assertEquals(
            listOf("plain"),
            ReaderTextFormatting.paragraphsForText("plain", html),
        )
    }

    @Test
    fun verticalHardLineBreaksStayInsideParagraph_andSplitPageKeepsExactOffsets() {
        val paragraphs = ReaderTextFormatting.splitParagraphs(
            "今日は晴れです。\n明日は雨です。\n\n第二段落。",
        )
        assertEquals(
            listOf("今日は晴れです。\n明日は雨です。", "第二段落。"),
            paragraphs,
        )
        val sentences = ReaderSentences.splitPage(paragraphs, "ja")
        assertEquals(
            listOf("今日は晴れです。", "明日は雨です。", "第二段落。"),
            sentences.map { it.text },
        )
        assertEquals(listOf(0, 0, 1), sentences.map { it.paragraphIndex })
        assertEquals(listOf(0, 1, 2), sentences.map { it.index })
        for (s in sentences) {
            assertEquals(s.text, paragraphs[s.paragraphIndex].substring(s.start, s.end))
        }
    }

    @Test
    fun japaneseSplitterKeepsQuotedQuestionsAndFullWidthPunctuationTogether() {
        val source = "「本当？」と彼は聞いた。「え？」"
        val sentences = ReaderSentences.split(source, "ja")
        assertEquals(
            listOf("「本当？」と彼は聞いた。", "「え？」"),
            sentences.map { it.text },
        )
        for (s in sentences) assertEquals(s.text, source.substring(s.start, s.end))
    }

    @Test
    fun englishSplitterKeepsAbbreviationsAndDecimalsInsideSentences() {
        val source = "Mr. Smith paid 3.14 dollars. \"Hello.\" Next line!\nNew line."
        val sentences = ReaderSentences.split(source, "en")
        assertEquals(
            listOf(
                "Mr. Smith paid 3.14 dollars.",
                "\"Hello.\"",
                "Next line!",
                "New line.",
            ),
            sentences.map { it.text },
        )
        for (s in sentences) assertEquals(s.text, source.substring(s.start, s.end))
    }

    @Test
    fun tokensForSentenceDropsCrossingTokensAndRebasesOffsets() {
        val paragraphs = listOf("最初の文。次の文です。")
        val sentences = ReaderSentences.splitPage(paragraphs, "ja")
        assertEquals(2, sentences.size)
        val spans = listOf(
            ReaderWordSpan(0, 4, "最初", "最初", "さいしょ", com.huabi.lens.language.TokenSpan("最初", "最初", "さいしょ")),
            ReaderWordSpan(5, 7, "次の", "次", "つぎ", com.huabi.lens.language.TokenSpan("次の", "次", "つぎ")),
            // Crosses the boundary between the two sentences: dropped, not clipped.
            ReaderWordSpan(4, 5, "。次", "。次", "", com.huabi.lens.language.TokenSpan("。次", "。次", null)),
        )
        val second = ReaderSentences.tokensForSentence(sentences[1], spans)
        assertEquals(1, second.size)
        assertEquals("次の", second.single().surface)
        // Sentence 2 starts at paragraph offset 5, so its span starts at 0.
        assertEquals(0, second.single().start)
        assertEquals(2, second.single().endExclusive)
    }
}
