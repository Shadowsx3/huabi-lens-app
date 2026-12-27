package com.huabi.lens.ui.reader

import com.huabi.lens.language.TokenSpan
import com.huabi.lens.reader.BookFormat
import com.huabi.lens.reader.Chapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderNavTextTest {

    @Test
    fun progressIsOneBasedAndClamped() {
        assertEquals(0, ReaderNav.progressPercent(0, 0))
        assertEquals(20, ReaderNav.progressPercent(0, 5))
        assertEquals(60, ReaderNav.progressPercent(2, 5))
        assertEquals(100, ReaderNav.progressPercent(4, 5))
        assertEquals(100, ReaderNav.progressPercent(99, 5))
        assertEquals(20, ReaderNav.progressPercent(-4, 5))
        assertEquals(1f, ReaderNav.progressFraction(4, 5), 0.0001f)
        assertEquals(0.2f, ReaderNav.progressFraction(0, 5), 0.0001f)
        assertEquals(0f, ReaderNav.progressFraction(2, 0), 0.0001f)
    }

    @Test
    fun clampPageKeepsIndexInsideBook() {
        assertEquals(0, ReaderNav.clampPage(-2, 10))
        assertEquals(5, ReaderNav.clampPage(5, 10))
        assertEquals(9, ReaderNav.clampPage(12, 10))
        assertEquals(0, ReaderNav.clampPage(3, 0))
    }

    @Test
    fun swipeDirectionFollowsReadingDirection() {
        // LTR: dragging a finger left advances, dragging right goes back.
        assertEquals(6, ReaderNav.pageAfterSwipe(5, 10, dragRight = false, rtl = false))
        assertEquals(4, ReaderNav.pageAfterSwipe(5, 10, dragRight = true, rtl = false))
        // RTL manga: dragging right advances, dragging left goes back.
        assertEquals(6, ReaderNav.pageAfterSwipe(5, 10, dragRight = true, rtl = true))
        assertEquals(4, ReaderNav.pageAfterSwipe(5, 10, dragRight = false, rtl = true))
        // Clamps at both ends and honours spread step.
        assertEquals(0, ReaderNav.pageAfterSwipe(0, 10, dragRight = true, rtl = false))
        assertEquals(9, ReaderNav.pageAfterSwipe(9, 10, dragRight = false, rtl = false))
        assertEquals(7, ReaderNav.pageAfterSwipe(5, 10, dragRight = false, rtl = false, step = 2))
        assertEquals(3, ReaderNav.pageAfterSwipe(5, 10, dragRight = true, rtl = false, step = 2))
        assertEquals(0, ReaderNav.pageAfterSwipe(0, 0, dragRight = false, rtl = false))
    }

    @Test
    fun tapZonesMapToTurnsByDirection() {
        assertEquals(ReaderTapZone.LEFT, ReaderNav.tapZone(10f, 300f))
        assertEquals(ReaderTapZone.CENTER, ReaderNav.tapZone(150f, 300f))
        assertEquals(ReaderTapZone.RIGHT, ReaderNav.tapZone(290f, 300f))
        assertEquals(ReaderTapZone.CENTER, ReaderNav.tapZone(10f, 0f))

        // LTR: right third advances, left third goes back.
        assertEquals(6, ReaderNav.pageForTapZone(ReaderTapZone.RIGHT, 5, 10, rtl = false))
        assertEquals(4, ReaderNav.pageForTapZone(ReaderTapZone.LEFT, 5, 10, rtl = false))
        // RTL: left third advances, right third goes back.
        assertEquals(6, ReaderNav.pageForTapZone(ReaderTapZone.LEFT, 5, 10, rtl = true))
        assertEquals(4, ReaderNav.pageForTapZone(ReaderTapZone.RIGHT, 5, 10, rtl = true))
        assertNull(ReaderNav.pageForTapZone(ReaderTapZone.CENTER, 5, 10, rtl = false))
        assertEquals(8, ReaderNav.pageForTapZone(ReaderTapZone.RIGHT, 5, 10, rtl = false, step = 3))
        assertEquals(0, ReaderNav.pageForTapZone(ReaderTapZone.LEFT, 0, 10, rtl = false))
        assertEquals(9, ReaderNav.pageForTapZone(ReaderTapZone.RIGHT, 9, 10, rtl = false))
    }

    @Test
    fun turnStepClampsAndRespectsDirection() {
        assertEquals(4, ReaderNav.pageForTurn(5, 10, PageTurn.PREV))
        assertEquals(6, ReaderNav.pageForTurn(5, 10, PageTurn.NEXT))
        assertEquals(3, ReaderNav.pageForTurn(5, 10, PageTurn.PREV, step = 2))
        assertEquals(7, ReaderNav.pageForTurn(5, 10, PageTurn.NEXT, step = 2))
        assertEquals(9, ReaderNav.pageForTurn(9, 10, PageTurn.NEXT, step = 2))
        assertEquals(0, ReaderNav.pageForTurn(0, 10, PageTurn.PREV, step = 2))
    }

    @Test
    fun spreadOrderRespectsDirectionAndOddLastPage() {
        assertEquals(listOf(4, 5), ReaderNav.spreadVisualOrder(4, 10, rtl = false))
        assertEquals(listOf(5, 4), ReaderNav.spreadVisualOrder(4, 10, rtl = true))
        assertEquals(listOf(9), ReaderNav.spreadVisualOrder(9, 10, rtl = false))
        assertEquals(listOf(9), ReaderNav.spreadVisualOrder(9, 10, rtl = true))
        assertTrue(ReaderNav.spreadVisualOrder(0, 0, rtl = false).isEmpty())

        assertTrue(ReaderNav.shouldSpread(true, true, 10, 4))
        assertFalse(ReaderNav.shouldSpread(true, true, 10, 9))
        assertFalse(ReaderNav.shouldSpread(false, true, 10, 4))
        assertFalse(ReaderNav.shouldSpread(true, false, 10, 4))
        assertFalse(ReaderNav.shouldSpread(true, true, 1, 0))

        assertEquals(2, ReaderNav.stepForTurn(spreadEnabled = true, isWide = true))
        assertEquals(1, ReaderNav.stepForTurn(spreadEnabled = true, isWide = false))
        assertEquals(1, ReaderNav.stepForTurn(spreadEnabled = false, isWide = true))
    }

    @Test
    fun wideScreenHeuristic() {
        assertTrue(ReaderNav.isWideForSpread(800, 1200))
        assertTrue(ReaderNav.isWideForSpread(640, 360))
        assertFalse(ReaderNav.isWideForSpread(620, 900))
        assertFalse(ReaderNav.isWideForSpread(412, 915))
    }

    @Test
    fun fontAndLineSpacingStepsClamp() {
        assertEquals(1.1f, ReaderNav.stepFontScale(1.0f, true), 0.0001f)
        assertEquals(0.9f, ReaderNav.stepFontScale(1.0f, false), 0.0001f)
        assertEquals(0.8f, ReaderNav.stepFontScale(0.8f, false), 0.0001f)
        assertEquals(1.8f, ReaderNav.stepFontScale(1.8f, true), 0.0001f)
        assertEquals(1.6f, ReaderNav.stepLineHeightScale(1.5f, true), 0.0001f)
        assertEquals(1.4f, ReaderNav.stepLineHeightScale(1.5f, false), 0.0001f)
        assertEquals(1.3f, ReaderNav.stepLineHeightScale(1.3f, false), 0.0001f)
        assertEquals(2.2f, ReaderNav.stepLineHeightScale(2.2f, true), 0.0001f)
    }

    @Test
    fun effectiveRtlPrefersOverrideThenPageOrBook() {
        assertTrue(ReaderNav.effectiveRtl(null, pageRtl = true, bookRtl = false))
        assertTrue(ReaderNav.effectiveRtl(null, pageRtl = false, bookRtl = true))
        assertFalse(ReaderNav.effectiveRtl(null, pageRtl = false, bookRtl = false))
        assertTrue(ReaderNav.effectiveRtl(true, pageRtl = false, bookRtl = false))
        assertFalse(ReaderNav.effectiveRtl(false, pageRtl = true, bookRtl = true))
    }

    @Test
    fun contentKindFollowsFormat() {
        assertEquals(ReaderContentKind.TEXT, ReaderNav.contentKindFor(BookFormat.EPUB))
        assertEquals(ReaderContentKind.TEXT, ReaderNav.contentKindFor(BookFormat.TEXT))
        assertEquals(ReaderContentKind.IMAGE, ReaderNav.contentKindFor(BookFormat.PDF))
        assertEquals(ReaderContentKind.IMAGE, ReaderNav.contentKindFor(BookFormat.IMAGES))
        assertEquals(ReaderContentKind.IMAGE, ReaderNav.contentKindFor(BookFormat.ARCHIVE))
    }

    @Test
    fun chapterTitleForPage() {
        val chapters = listOf(
            Chapter(0, "Intro", 0, 2),
            Chapter(1, "  ", 3, 5),
            Chapter(2, "Middle", 3, 6),
            Chapter(3, "End", 7, 9),
        )
        assertEquals("Intro", ReaderNav.chapterTitleFor(1, chapters))
        assertEquals("Middle", ReaderNav.chapterTitleFor(4, chapters))
        assertEquals("End", ReaderNav.chapterTitleFor(9, chapters))
        assertEquals("Middle", ReaderNav.chapterTitleFor(6, chapters))
        assertNull(ReaderNav.chapterTitleFor(10, chapters))
        assertNull(ReaderNav.chapterTitleFor(0, emptyList()))
    }

    @Test
    fun chromePolicyAutoHideAndToggle() {
        assertTrue(ReaderChromePolicy.shouldAutoHide(chromeVisible = true, settingsOpen = false))
        assertFalse(ReaderChromePolicy.shouldAutoHide(chromeVisible = true, settingsOpen = true))
        assertFalse(ReaderChromePolicy.shouldAutoHide(chromeVisible = false, settingsOpen = false))
        assertFalse(ReaderChromePolicy.toggled(true))
        assertTrue(ReaderChromePolicy.toggled(false))
    }

    @Test
    fun htmlStrippingAndParagraphSplitting() {
        val html = "<html><head><style>p{color:red}</style></head><body>" +
            "<h1>Title &amp; More</h1>" +
            "<p>First&nbsp;para<br/>second line</p>" +
            "<p>Second &#39;quoted&#39; &#x3042; paragraph</p>" +
            "<script>alert(1)</script>" +
            "<ul><li>Item A</li><li>Item B</li></ul>" +
            "</body></html>"
        val stripped = ReaderTextFormatting.stripHtml(html)
        assertFalse(stripped.contains("<"))
        assertFalse(stripped.contains("color:red"))
        assertFalse(stripped.contains("alert"))
        assertTrue(stripped.contains("Title & More"))
        assertTrue(stripped.contains("First para"))
        assertTrue(stripped.contains("'quoted'"))
        assertTrue(stripped.contains("\u3042"))
        val paragraphs = ReaderTextFormatting.splitParagraphs(stripped)
        assertTrue(paragraphs.any { it.contains("First para\nsecond line") })
        assertTrue(paragraphs.any { it.contains("'quoted'") && it.contains("\u3042") })
        assertTrue(paragraphs.any { it.contains("- Item A") })
        assertTrue(paragraphs.any { it.contains("- Item B") })
    }

    @Test
    fun entityDecodingKeepsUnknownAndAmpersandOrder() {
        assertEquals("a & b < c > d \"e\" 'f'", ReaderTextFormatting.decodeEntities("a &amp; b &lt; c &gt; d &quot;e&quot; &apos;f&apos;"))
        assertEquals("&lt;stays&gt;", ReaderTextFormatting.decodeEntities("&amp;lt;stays&amp;gt;"))
        assertEquals("&#xZZ;", ReaderTextFormatting.decodeEntities("&#xZZ;"))
        assertEquals("\u3042", ReaderTextFormatting.decodeEntities("&#12354;"))
    }

    @Test
    fun splitParagraphsHandlesCrlfBlankLinesAndFullWidthSpaces() {
        val text = "Line one\r\ncontinues\r\n\r\n\r\n  Second\u3000paragraph  \r\n"
        val paragraphs = ReaderTextFormatting.splitParagraphs(text)
        assertEquals(listOf("Line one\ncontinues", "Second paragraph"), paragraphs)
        assertTrue(ReaderTextFormatting.splitParagraphs(" \n\n ").isEmpty())
        assertTrue(ReaderTextFormatting.splitParagraphs("").isEmpty())
    }

    @Test
    fun paragraphsForTextPrefersPlainThenHtmlFallback() {
        assertEquals(
            listOf("plain text"),
            ReaderTextFormatting.paragraphsForText("plain text", "<p>ignored</p>"),
        )
        assertEquals(
            listOf("from html"),
            ReaderTextFormatting.paragraphsForText("   ", "<p>from html</p>"),
        )
        assertTrue(ReaderTextFormatting.paragraphsForText("", null).isEmpty())
    }

    @Test
    fun tokenizerMapsRepeatedTokensInOrderAndSkipsMissing() {
        val tokens = listOf(
            TokenSpan("私", "私", "わたし"),
            TokenSpan("食べる", "食べる", "たべる"),
            TokenSpan("missing", "missing", null),
            TokenSpan("私", "私", "わたし"),
        )
        val spans = ReaderTokenizer.spansFor("私は食べる、私", tokens)
        assertEquals(3, spans.size)

        assertEquals(0, spans[0].start)
        assertEquals(1, spans[0].endExclusive)
        assertEquals("わたし", spans[0].reading)

        assertEquals(2, spans[1].start)
        assertEquals(5, spans[1].endExclusive)
        assertEquals("たべる", spans[1].reading)
        assertEquals("食べる", spans[1].lookupForm)

        assertEquals(6, spans[2].start)
        assertEquals(7, spans[2].endExclusive)
        assertEquals("わたし", spans[2].reading)

        assertEquals(spans[1], ReaderTokenizer.spanAt(spans, 3))
        assertEquals(spans[1], ReaderTokenizer.spanAt(spans, 2))
        assertEquals(spans[2], ReaderTokenizer.spanAt(spans, 6))
        assertNull(ReaderTokenizer.spanAt(spans, 1))
        assertNull(ReaderTokenizer.spanAt(spans, 5))
        assertNull(ReaderTokenizer.spanAt(spans, -1))
        assertNull(ReaderTokenizer.spanAt(spans, 7))
        assertNull(ReaderTokenizer.spanAt(emptyList(), 0))
        assertTrue(ReaderTokenizer.spansFor("", tokens).isEmpty())
        assertTrue(ReaderTokenizer.spansFor("text", emptyList()).isEmpty())
    }
}
