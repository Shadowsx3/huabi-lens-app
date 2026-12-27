package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the additive Tatoeba helpers on [WordCardExamples]: raw pairs are
 * filtered, deduplicated, ranked and capped before being drawn, and an
 * all-filtered list draws nothing so the existing empty state applies.
 */
class WordCardExamplesTatoebaTest {

    private val raw = listOf(
        CardExample("犬が好きだ。", "I like dogs."),
        CardExample("猫が好きだ。", "I like cats."),
        CardExample("猫を殺した。", "I killed the cat."),
        CardExample("猫が好きだ。", "I like cats."),
        CardExample("猫は寝ている。", "The cat is sleeping."),
    )

    @Test
    fun `tatoebaExamples filters, deduplicates and ranks`() {
        assertEquals(
            listOf(
                CardExample("猫は寝ている。", "The cat is sleeping."),
                CardExample("猫が好きだ。", "I like cats."),
            ),
            WordCardExamples.tatoebaExamples(raw, word = "猫"),
        )
    }

    @Test
    fun `tatoebaExamples caps at maxResults and returns empty when all filtered`() {
        assertEquals(
            listOf(CardExample("猫は寝ている。", "The cat is sleeping.")),
            WordCardExamples.tatoebaExamples(raw, word = "猫", maxResults = 1),
        )
        assertTrue(WordCardExamples.tatoebaExamples(raw, word = "鳥").isEmpty())
        assertTrue(WordCardExamples.tatoebaExamples(emptyList(), word = "猫").isEmpty())
    }

    @Test
    fun `tatoebaBlockHtml and tatoebaRowsHtml draw only filtered examples`() {
        assertEquals(
            "<div class=\"gl-section\">More examples</div>" +
                "<div class=\"gl-rows\">" +
                "<div class=\"gl-row\" style=\"border-top:0;\">猫は寝ている。" +
                "<div class=\"gl-ex-tr\">The cat is sleeping.</div></div>" +
                "<div class=\"gl-row\">猫が好きだ。" +
                "<div class=\"gl-ex-tr\">I like cats.</div></div>" +
                "</div>",
            WordCardExamples.tatoebaBlockHtml(raw, classStyler, "More examples", word = "猫"),
        )
        assertEquals(
            "<div class=\"gl-ex\">猫は寝ている。<div class=\"gl-ex-tr\">The cat is sleeping.</div></div>" +
                "<div class=\"gl-ex\">猫が好きだ。<div class=\"gl-ex-tr\">I like cats.</div></div>",
            WordCardExamples.tatoebaRowsHtml(raw, classStyler, word = "猫"),
        )
        assertEquals(
            "",
            WordCardExamples.tatoebaBlockHtml(raw, classStyler, "More examples", word = "鳥"),
        )
        assertEquals("", WordCardExamples.tatoebaRowsHtml(raw, classStyler, word = "鳥"))
    }
}
