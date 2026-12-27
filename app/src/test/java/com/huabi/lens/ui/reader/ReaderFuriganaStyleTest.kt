package com.huabi.lens.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderFuriganaStyleTest {

    private fun rendered(text: String, vararg ranges: IntRange) =
        ReaderRenderedText(text = text, spans = emptyList(), readingRanges = ranges.toList())

    @Test
    fun readingStyleCoversTheSurroundingParentheses() {
        val r = rendered("私(わたし)は", 2..4)
        assertEquals(1..5, ReaderFurigana.readingStyleRange(r, 2..4))
        val tail = rendered("食べる(たべる)", 4..6)
        assertEquals(3..7, ReaderFurigana.readingStyleRange(tail, 4..6))
    }

    @Test
    fun readingStyleLeavesUnparenthesisedOrInvalidRangesAlone() {
        val bare = rendered("私わたし", 1..3)
        assertEquals(1..3, ReaderFurigana.readingStyleRange(bare, 1..3))
        val r = rendered("私(わたし)", 2..4)
        assertNull(ReaderFurigana.readingStyleRange(r, 6..8))
        assertNull(ReaderFurigana.readingStyleRange(r, 4..9))
        assertNull(ReaderFurigana.readingStyleRange(r, -1..2))
        assertNull(ReaderFurigana.readingStyleRange(rendered(""), 0..0))
    }
}
