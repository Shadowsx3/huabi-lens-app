package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure furigana-markup to inline ruby HTML conversion used by grammar
 *  examples: valid pairs render native ruby, and partial/raw brace markup
 *  never reaches the page. */
class FuriganaHtmlTest {

    @Test
    fun `valid pairs render native ruby with the base and reading escaped`() {
        assertEquals(
            "<ruby>食<rt>た</rt></ruby>べすぎた。",
            FuriganaHtml.rubyHtml("{食|た}べすぎた。"),
        )
        assertEquals(
            "<ruby>雨<rt>あめ</rt></ruby>の<ruby>日<rt>ひ</rt></ruby>",
            FuriganaHtml.rubyHtml("{雨|あめ}の{日|ひ}"),
        )
        assertEquals(
            "<ruby>A&amp;B<rt>x&lt;y</rt></ruby>",
            FuriganaHtml.rubyHtml("{A&B|x<y}"),
        )
    }

    @Test
    fun `plain text without markup is escaped unchanged`() {
        assertEquals("食べすぎた。", FuriganaHtml.rubyHtml("食べすぎた。"))
        assertEquals("a &amp; b &lt; c", FuriganaHtml.rubyHtml("a & b < c"))
        assertEquals("", FuriganaHtml.rubyHtml(""))
    }

    @Test
    fun `broken or partial markup never leaks raw braces or pipes`() {
        val unclosed = FuriganaHtml.rubyHtml("今日は{雨|あめ")
        assertEquals("今日は雨", unclosed)
        assertFalse(unclosed.contains("{"))
        assertFalse(unclosed.contains("|"))

        val danglingClose = FuriganaHtml.rubyHtml("{食|た}べた}。")
        assertEquals("<ruby>食<rt>た</rt></ruby>べた。", danglingClose)

        val emptyReading = FuriganaHtml.rubyHtml("{食|}べた")
        assertEquals("食べた", emptyReading)

        val onlyBrace = FuriganaHtml.rubyHtml("a { b")
        assertFalse(onlyBrace.contains("{"))
    }

    @Test
    fun `containsRuby sees only complete pairs`() {
        assertTrue(FuriganaHtml.containsRuby("{食|た}べる"))
        assertFalse(FuriganaHtml.containsRuby("{食|た"))
        assertFalse(FuriganaHtml.containsRuby("食べる"))
    }
}
