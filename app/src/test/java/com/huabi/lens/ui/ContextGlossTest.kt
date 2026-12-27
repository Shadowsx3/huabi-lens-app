package com.huabi.lens.ui

import com.huabi.lens.model.FrequencyTag
import com.huabi.lens.model.KanjiDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM rules behind the compact-card context gloss and its level /
 * frequency chips: sense selection, markup/ruby cleanup, code-point-safe
 * truncation, empty inputs, CJK text and chip label building.
 */
class ContextGlossTest {

    // ── Sense selection ──────────────────────────────────────────────────

    @Test
    fun `first non-empty sense wins when no POS hint is known`() {
        val senses = listOf(
            ContextGloss.Sense(listOf("n"), "   "),
            ContextGloss.Sense(listOf("n"), "<b></b>"),
            ContextGloss.Sense(listOf("n"), "first real gloss"),
            ContextGloss.Sense(listOf("v5u"), "second real gloss"),
        )
        assertEquals("first real gloss", ContextGloss.pickGloss(senses))
    }

    @Test
    fun `matching POS hint picks that sense instead of the first one`() {
        val senses = listOf(
            ContextGloss.Sense(listOf("n"), "a thing"),
            ContextGloss.Sense(listOf("v5u", "vi"), "to do"),
        )
        assertEquals("to do", ContextGloss.pickGloss(senses, posHints = listOf("v5u")))
        assertEquals("to do", ContextGloss.pickGloss(senses, posHints = listOf("verb")))
        assertEquals("a thing", ContextGloss.pickGloss(senses, posHints = listOf("noun")))
    }

    @Test
    fun `inflection hints also steer the POS match`() {
        val senses = listOf(
            ContextGloss.Sense(listOf("n"), "a thing"),
            ContextGloss.Sense(listOf("adj-i"), "busy"),
        )
        assertEquals("busy", ContextGloss.pickGloss(senses, inflectionHints = listOf("adjective")))
    }

    @Test
    fun `unknown POS hint falls back to the first usable sense`() {
        val senses = listOf(
            ContextGloss.Sense(listOf("n"), "a thing"),
            ContextGloss.Sense(listOf("v5u"), "to do"),
        )
        assertEquals("a thing", ContextGloss.pickGloss(senses, posHints = listOf("adj-na")))
        assertEquals("a thing", ContextGloss.pickGloss(senses, posHints = listOf("unheard-of-tag")))
    }

    @Test
    fun `a matching sense with no usable text is skipped for the next usable one`() {
        val senses = listOf(
            ContextGloss.Sense(listOf("v5u"), "   "),
            ContextGloss.Sense(listOf("n"), "fallback"),
        )
        assertEquals("fallback", ContextGloss.pickGloss(senses, posHints = listOf("verb")))
    }

    @Test
    fun `sense display overload uses the row's own payload`() {
        val displays = listOf(
            SenseDisplay(listOf("n"), "  ", emptyList()),
            SenseDisplay(listOf("v5u"), "<i>to meet</i>", emptyList()),
        )
        assertEquals("to meet", ContextGloss.pickGlossFromDisplays(displays))
    }

    // ── Empty and missing data ───────────────────────────────────────────

    @Test
    fun `no senses produces no gloss`() {
        assertNull(ContextGloss.pickGloss(emptyList()))
        assertNull(ContextGloss.pickGlossFromDisplays(emptyList()))
    }

    @Test
    fun `blank and markup-only senses produce no gloss`() {
        assertNull(
            ContextGloss.pickGloss(
                listOf(
                    ContextGloss.Sense(listOf("n"), ""),
                    ContextGloss.Sense(listOf("n"), "   \n\t "),
                    ContextGloss.Sense(listOf("n"), "<span class=\"x\"> </span><br>"),
                    ContextGloss.Sense(listOf("n"), "<span></span>"),
                    ContextGloss.Sense(listOf("n"), "&nbsp;"),
                ),
            ),
        )
    }

    // ── Markup, ruby, entities, romaji ───────────────────────────────────

    @Test
    fun `html tags are stripped and block breaks collapse to one space`() {
        assertEquals(
            "to meet someone",
            ContextGloss.cleanMarkup("<span class=\"x\">to <b>meet</b></span><br>someone"),
        )
        assertEquals("one two", ContextGloss.cleanMarkup("one\n\n  two"))
        assertEquals("one two", ContextGloss.cleanMarkup("one&nbsp;&nbsp;two"))
    }

    @Test
    fun `ruby readings are removed and the base text stays`() {
        assertEquals("会う", ContextGloss.cleanMarkup("<ruby>会<rt>あ</rt></ruby>う"))
        assertEquals("会う", ContextGloss.cleanMarkup("<ruby>会<rp>(</rp><rt>あ</rt><rp>)</rp></ruby>う"))
        // A romaji rt is an annotation too and never survives.
        assertEquals("会う", ContextGloss.cleanMarkup("<ruby>会<rt>au</rt></ruby>う"))
        // The app's own brace ruby keeps the base only.
        assertEquals("会って", ContextGloss.cleanMarkup("{会|あ}って"))
    }

    @Test
    fun `romaji annotation after Japanese is removed`() {
        assertEquals("会う - to meet", ContextGloss.cleanMarkup("会う (au) - to meet"))
        assertEquals("日本語", ContextGloss.cleanMarkup("日本語 [nihongo]"))
        // Parentheses after Latin gloss text are ordinary gloss content.
        assertEquals("to meet (someone)", ContextGloss.cleanMarkup("to meet (someone)"))
        // Kana readings in brackets are not romaji and stay.
        assertEquals("会う(あう)", ContextGloss.cleanMarkup("会う(あう)"))
    }

    @Test
    fun `entities are decoded`() {
        assertEquals("to meet & greet", ContextGloss.cleanMarkup("to meet &amp; greet"))
        assertEquals("a < b", ContextGloss.cleanMarkup("a &lt; b"))
        assertEquals("会う", ContextGloss.cleanMarkup("&#x4F1A;う"))
        assertEquals("会う", ContextGloss.cleanMarkup("&#20250;う"))
        assertEquals("to meet", ContextGloss.cleanMarkup("&lt;b&gt;to meet&lt;/b&gt;"))
        assertEquals("wait…", ContextGloss.cleanMarkup("wait&hellip;"))
    }

    @Test
    fun `CJK gloss text and kana words survive cleanup`() {
        assertEquals("会う", ContextGloss.cleanMarkup(" 会う "))
        assertEquals("ひと", ContextGloss.cleanMarkup("<b>ひと</b>"))
        assertEquals("人；ひと", ContextGloss.cleanMarkup("人；ひと"))
        assertEquals("见面", ContextGloss.cleanMarkup("见面"))
        assertEquals("学校", ContextGloss.cleanMarkup("{学校|がっこう}"))
    }

    // ── Truncation on code-point boundaries ──────────────────────────────

    private fun assertWellFormed(s: String) {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (Character.isHighSurrogate(c)) {
                assertTrue("high surrogate at $i must be followed by a low one", i + 1 < s.length)
                assertTrue("high surrogate at $i must be followed by a low one", Character.isLowSurrogate(s[i + 1]))
                i += 2
            } else {
                assertFalse("unpaired low surrogate at $i", Character.isLowSurrogate(c))
                i++
            }
        }
    }

    @Test
    fun `short text is unchanged and fits within the limit`() {
        assertEquals("to meet", ContextGloss.truncateCodePoints("to meet", 40))
        assertEquals("a".repeat(40), ContextGloss.truncateCodePoints("a".repeat(40), 40))
        assertEquals("会".repeat(40), ContextGloss.truncateCodePoints("会".repeat(40), 40))
        assertEquals("", ContextGloss.truncateCodePoints("abc", 0))
        assertEquals("", ContextGloss.truncateCodePoints("", 40))
    }

    @Test
    fun `long ASCII gloss is trimmed to 40 code points with an ellipsis`() {
        val long = "abcdefghij".repeat(5) // 50 chars
        val out = ContextGloss.truncateCodePoints(long, 40)
        assertEquals(40, out.codePointCount(0, out.length))
        assertEquals(long.take(39) + "…", out)
        assertTrue(out.endsWith("…"))
    }

    @Test
    fun `CJK gloss truncates by code points, not UTF-16 units`() {
        val long = "会".repeat(45)
        val out = ContextGloss.truncateCodePoints(long, 40)
        assertEquals(40, out.codePointCount(0, out.length))
        assertEquals(39, out.count { it == '会' })
        assertTrue(out.endsWith("…"))
    }

    @Test
    fun `surrogate pairs are never split`() {
        // 38 ASCII + astral emoji (2 UTF-16 units) + two more ASCII = 41 code points.
        val text = "a".repeat(38) + "😀" + "bc"
        val out = ContextGloss.truncateCodePoints(text, 40)
        assertWellFormed(out)
        assertEquals(40, out.codePointCount(0, out.length))
        // 39 kept code points = 38 a's + the complete emoji, then the ellipsis.
        assertEquals("a".repeat(38) + "😀…", out)

        // A cut that would land right before the emoji drops it whole.
        val beforeEmoji = "a".repeat(39) + "😀" + "b"
        val out2 = ContextGloss.truncateCodePoints(beforeEmoji, 40)
        assertWellFormed(out2)
        assertEquals("a".repeat(39) + "…", out2)

        // A tiny limit keeps complete code points only.
        val tiny = ContextGloss.truncateCodePoints("😀😀😀", 2)
        assertWellFormed(tiny)
        assertEquals("😀…", tiny)
        assertEquals(2, tiny.codePointCount(0, tiny.length))
        val one = ContextGloss.truncateCodePoints("😀😀", 1)
        assertWellFormed(one)
        assertEquals("…", one)
    }

    @Test
    fun `pickGloss truncates a long definition and trims trailing spaces before the ellipsis`() {
        val phrase = "word ".repeat(12) // 60 chars
        val out = ContextGloss.pickGloss(listOf(ContextGloss.Sense(listOf("n"), phrase)))!!
        assertEquals(40, out.codePointCount(0, out.length))
        assertTrue(out.endsWith("…"))
        assertFalse("no space stranded before the ellipsis", out.contains(" …"))
        assertWellFormed(out)
    }

    // ── Level and frequency chips ────────────────────────────────────────

    private fun kanji(ch: Char, jlpt: Int): KanjiDetail = KanjiDetail(
        literal = ch,
        meanings = listOf("meaning"),
        meaningsLang = "en",
        onReadings = emptyList(),
        kunReadings = emptyList(),
        jlpt = jlpt,
        grade = 0,
        strokeCount = 0,
    )

    @Test
    fun `jlpt labels normalize without inventing levels`() {
        assertEquals(listOf(3, 4), ContextGloss.jlptLevels(listOf("N3", "3", "jlpt n4", "N3")))
        assertEquals(emptyList<Int>(), ContextGloss.jlptLevels(listOf("", "N0", "N6", "unknown", "JLPT")))
        assertEquals(1, ContextGloss.parseJlptLevel("JLPT-N1"))
        assertEquals(5, ContextGloss.parseJlptLevel(" n5 "))
        assertNull(ContextGloss.parseJlptLevel("N9"))
        // Only the first two distinct levels fit a compact card row.
        assertEquals(listOf(3, 4), ContextGloss.jlptLevels(listOf("N3", "N4", "N5")))
    }

    @Test
    fun `kanji level hint is the hardest known character level`() {
        assertEquals(3, ContextGloss.kanjiLevel(listOf(kanji('学', 5), kanji('校', 3))))
        assertEquals(5, ContextGloss.kanjiLevel(listOf(kanji('山', 5))))
        assertNull(ContextGloss.kanjiLevel(emptyList()))
        assertNull(ContextGloss.kanjiLevel(listOf(kanji('山', 0))))
    }

    @Test
    fun `compact chips keep order, drop blanks and cap frequency chips`() {
        val freqs = listOf(
            FrequencyTag("JPDB", "1234"),
            FrequencyTag(" ", "Top 5k"),
            FrequencyTag("Novel", " "),
            FrequencyTag("Extra", "99"),
            FrequencyTag("Fourth", "1"),
        )
        val chips = ContextGloss.chips(
            levelLabels = listOf("JLPT N4", " ", "JLPT N4"),
            commonLabel = "Common",
            freqScore = 3,
            frequencies = freqs,
            maxFrequencyChips = 2,
        )
        assertEquals(
            listOf(
                ContextGloss.Chip(ContextGloss.ChipKind.LEVEL, "JLPT N4"),
                ContextGloss.Chip(ContextGloss.ChipKind.COMMON, "Common"),
                ContextGloss.Chip(ContextGloss.ChipKind.STARS, "★★★"),
                ContextGloss.Chip(ContextGloss.ChipKind.FREQUENCY, "JPDB: 1234"),
                ContextGloss.Chip(ContextGloss.ChipKind.FREQUENCY, "Top 5k"),
            ),
            chips,
        )
    }

    @Test
    fun `missing chip data omits that chip cleanly`() {
        assertTrue(ContextGloss.chips().isEmpty())
        assertTrue(
            ContextGloss.chips(
                levelLabels = listOf(" "),
                commonLabel = "   ",
                freqScore = 0,
                frequencies = listOf(FrequencyTag("", "")),
            ).isEmpty(),
        )
        // Stars are capped at five; frequency chips can be switched off.
        val stars = ContextGloss.chips(freqScore = 9)
        assertEquals(listOf(ContextGloss.Chip(ContextGloss.ChipKind.STARS, "★★★★★")), stars)
        assertTrue(
            ContextGloss.chips(
                frequencies = listOf(FrequencyTag("JPDB", "1")),
                maxFrequencyChips = 0,
            ).isEmpty(),
        )
    }

    @Test
    fun `frequency chip text trims and skips empty halves`() {
        assertEquals("JPDB: 1234", ContextGloss.frequencyChipText(FrequencyTag(" JPDB ", " 1234 ")))
        assertEquals("Top 5k", ContextGloss.frequencyChipText(FrequencyTag("", "Top 5k")))
        assertEquals("Novel", ContextGloss.frequencyChipText(FrequencyTag("Novel", " ")))
        assertNull(ContextGloss.frequencyChipText(FrequencyTag("", "")))
    }
}
