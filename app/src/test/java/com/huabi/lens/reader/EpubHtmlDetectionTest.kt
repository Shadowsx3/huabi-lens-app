package com.huabi.lens.reader

import com.huabi.lens.language.JapaneseSentenceSplitter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Vertical / ruby / full-width punctuation fidelity of the EPUB HTML cleaner.
 * Plain text is what the reader's sentence and word detection consumes, so
 * reading annotations must never duplicate into it and pretty-printed ruby
 * markup must not manufacture spaces between Japanese words.
 */
class EpubHtmlDetectionTest {

    private fun clean(raw: String, resolve: (String) -> String? = { null }): EpubHtml.Cleaned =
        EpubHtml.clean(raw, resolve)

    @Test
    fun prettyPrintedRuby_doesNotLeakSpacesBetweenBaseAndFollowingText() {
        val raw = """
            <html xmlns="http://www.w3.org/1999/xhtml"><body>
            <p>彼は<ruby>
              漢
              <rt>かん</rt>
            </ruby>を読む。</p>
            </body></html>
        """.trimIndent()
        val cleaned = clean(raw)
        assertEquals("彼は漢を読む。", cleaned.text)
        assertFalse(cleaned.text.contains("かん"))
        assertFalse(cleaned.text.contains(" 漢"))
        assertFalse(cleaned.text.contains("漢 "))
        assertTrue(cleaned.html.contains("<rt>かん</rt>"))
        assertTrue(cleaned.html.contains("漢"))
    }

    @Test
    fun rubyWithRbAndRp_textIsOnlyTheBase_andHtmlKeepsTheReading() {
        val raw = "<body><p><ruby><rb>漢</rb><rp>（</rp><rt>かん</rt><rp>）</rp></ruby>字</p></body>"
        val cleaned = clean(raw)
        assertEquals("漢字", cleaned.text)
        assertFalse(cleaned.text.contains("かん"))
        assertFalse(cleaned.text.contains("（"))
        assertFalse(cleaned.text.contains("<rb>"))
        assertTrue(cleaned.html.contains("<rt>かん</rt>"))
        assertTrue(cleaned.html.contains("<rp>（</rp>"))
    }

    @Test
    fun inlineRubyBetweenJapaneseWords_insertsNoSpaces() {
        val raw = "<p>吾輩は<ruby>猫<rt>ねこ</rt></ruby>である。</p>"
        val cleaned = clean(raw)
        assertEquals("吾輩は猫である。", cleaned.text)
        assertTrue(cleaned.html.contains("<ruby>猫<rt>ねこ</rt></ruby>"))
    }

    @Test
    fun rubyReadingContainingNestedInlineMarkup_isStillExcludedFromText() {
        val raw = "<p><ruby>漢<rt><span>かん</span></rt></ruby>字</p>"
        val cleaned = clean(raw)
        assertEquals("漢字", cleaned.text)
        assertTrue(cleaned.html.contains("<rt><span>かん</span></rt>"))
    }

    @Test
    fun verticalWritingModeStylesAreDropped_butLogicalTextAndBreaksSurvive() {
        val raw = """
            <html xmlns="http://www.w3.org/1999/xhtml"><body>
            <div class="vertical" style="writing-mode: vertical-rl; text-orientation: upright" lang="ja" dir="rtl">
            今日は晴れです。<br/>明日は雨でしょう。<ruby>漢<rt>かん</rt></ruby>。
            </div>
            </body></html>
        """.trimIndent()
        val cleaned = clean(raw)
        assertEquals("今日は晴れです。\n明日は雨でしょう。漢。", cleaned.text)
        assertFalse(cleaned.html.contains("writing-mode"))
        assertFalse(cleaned.html.contains("class="))
        assertFalse(cleaned.html.contains("style"))
        assertTrue(cleaned.html.contains("<br/>"))
        assertTrue(cleaned.html.contains("<rt>かん</rt>"))
        assertTrue(cleaned.html.contains("lang=\"ja\""))
        assertTrue(cleaned.html.contains("dir=\"rtl\""))
    }

    @Test
    fun fullWidthPunctuationAndQuotesSurviveForSentenceSplitting() {
        val raw = "<body><p>「本当？」と聞いた。</p><p>「え？」</p></body>"
        val cleaned = clean(raw)
        assertEquals("「本当？」と聞いた。\n\n「え？」", cleaned.text)
        val slices = JapaneseSentenceSplitter.split(cleaned.text)
        assertEquals(
            listOf("「本当？」と聞いた。", "「え？」"),
            slices.map { it.text },
        )
    }

    @Test
    fun paragraphBreaksAndSingleImageWrapper_arePreservedForImagePages() {
        val raw = "<body><p>一。</p><p>二。</p><div><img src=\"p.png\" alt=\"pic\"/></div></body>"
        val cleaned = clean(raw) { if (it == "p.png") "data:image/png;base64,AAAA" else null }
        assertEquals("一。\n\n二。", cleaned.text)
        assertTrue(cleaned.html.contains("<p>一。</p>"))
        assertTrue(cleaned.html.contains("<p>二。</p>"))
        assertTrue(cleaned.html.contains("<img src=\"data:image/png;base64,AAAA\" alt=\"pic\"/>"))
        // A wrapper around the single image stays clean, which is what lets
        // EpubDocument expose an image-only page as a BookPage.Image.
        assertTrue(cleaned.html.endsWith("<div><img src=\"data:image/png;base64,AAAA\" alt=\"pic\"/></div>"))
        assertEquals(1, Regex("<img ").findAll(cleaned.html).count())
    }
}
