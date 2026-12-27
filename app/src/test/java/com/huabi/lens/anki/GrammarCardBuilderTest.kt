package com.huabi.lens.anki

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests for the grammar notes HTML field. */
class GrammarCardBuilderTest {

    private val item = GrammarCardBuilder.Item("〜ている", "N5", "ongoing action or state")

    @Test fun `no items renders empty so the field stays blank`() {
        assertEquals("", GrammarCardBuilder.html(emptyList()))
        assertEquals("", GrammarCardBuilder.html(listOf(GrammarCardBuilder.Item("", "", ""))))
        assertEquals("", GrammarCardBuilder.html(listOf(GrammarCardBuilder.Item("   ", "N5", "  "))))
    }

    @Test fun `one item renders pattern level meaning and header`() {
        val html = GrammarCardBuilder.html(listOf(item), "Grammar")
        assertTrue(html, html.startsWith("<div class=\"pt-grammar\""))
        assertTrue(html, html.contains(">Grammar</div>"))
        assertTrue(html, html.contains("<span class=\"pt-grammar-pattern\" style=\"font-weight:700;\">〜ている</span>"))
        assertTrue(html, html.contains("<span class=\"pt-grammar-level\" style=\"font-size:0.8em;opacity:0.65;\">(N5)</span>"))
        assertTrue(html, html.contains("<span class=\"pt-grammar-meaning\">· ongoing action or state</span>"))
        assertTrue(html.trim().endsWith("</div>"))
    }

    @Test fun `blank header or level or meaning are omitted cleanly`() {
        val noHeader = GrammarCardBuilder.html(listOf(item), "")
        assertFalse(noHeader, noHeader.contains("gl-section"))
        assertTrue(noHeader, noHeader.contains("pt-grammar-pattern"))

        val patternOnly = GrammarCardBuilder.html(listOf(GrammarCardBuilder.Item("〜たい")), "Grammar")
        assertTrue(patternOnly, patternOnly.contains("〜たい"))
        assertFalse(patternOnly, patternOnly.contains("pt-grammar-level"))
        assertFalse(patternOnly, patternOnly.contains("pt-grammar-meaning"))

        val meaningOnly = GrammarCardBuilder.html(listOf(GrammarCardBuilder.Item("", "N4", "if / when")), "Grammar")
        assertFalse(meaningOnly, meaningOnly.contains("pt-grammar-pattern"))
        assertTrue(meaningOnly, meaningOnly.contains("(N4)"))
        assertTrue(meaningOnly, meaningOnly.contains("if / when"))
    }

    @Test fun `multiple items render in order`() {
        val html = GrammarCardBuilder.html(
            listOf(
                GrammarCardBuilder.Item("〜ている", "N5", "ongoing"),
                GrammarCardBuilder.Item("〜たい", "N5", "want to"),
                GrammarCardBuilder.Item("〜すぎる", "N4", "too much"),
            ),
            "Grammar",
        )
        assertEquals(3, Regex("class=\"pt-grammar-item\"").findAll(html).count())
        assertTrue(html.indexOf("〜ている") < html.indexOf("〜たい"))
        assertTrue(html.indexOf("〜たい") < html.indexOf("〜すぎる"))
    }

    @Test fun `markup in pattern meaning and header is escaped`() {
        val html = GrammarCardBuilder.html(
            listOf(GrammarCardBuilder.Item("<b>〜たい</b>", "N5", "a & b <c>")),
            "<Grammar>",
        )
        assertTrue(html, html.contains("&lt;b&gt;〜たい&lt;/b&gt;"))
        assertTrue(html, html.contains("a &amp; b &lt;c&gt;"))
        assertTrue(html, html.contains("&lt;Grammar&gt;"))
        assertFalse(html, html.contains("<b>〜たい</b>"))
    }

    @Test fun `grammar html contains no em dash`() {
        val html = GrammarCardBuilder.html(listOf(item), "Grammar")
        assertFalse(html.contains('\u2014'))
    }
}
