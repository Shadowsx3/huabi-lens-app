package com.huabi.lens.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Test

/** English abbreviation/initial sentence-boundary rules in [ReaderSentences]. */
class ReaderSentencesEnglishAbbrevTest {

    private fun count(text: String) = ReaderSentences.splitMultilingual(text).size

    @Test fun `single capital initials do not split a name`() {
        assertEquals(1, count("J. K. Rowling wrote it."))
    }

    @Test fun `common titles and times stay in one sentence`() {
        assertEquals(1, count("Mr. Jones met Mrs. Lee at 3 p.m. today."))
        assertEquals(1, count("Dr. Smith arrived at 9 a.m. sharp."))
        assertEquals(1, count("She earned a Ph.D. in 2020."))
    }

    @Test fun `no is no longer treated as an abbreviation`() {
        assertEquals(2, count("The answer is no. Next question."))
    }

    @Test fun `quoted exclamation with attribution stays one sentence`() {
        val text = "\"Wait!\" she said. Next."
        assertEquals(
            listOf("\"Wait!\" she said.", "Next."),
            ReaderSentences.splitMultilingual(text).map { it.text },
        )
        val adjacent = "\"Hi!\" \"Bye!\""
        assertEquals(
            listOf("\"Hi!\"", "\"Bye!\""),
            ReaderSentences.splitMultilingual(adjacent).map { it.text },
        )
    }

    @Test fun `months and corporate suffixes do not split`() {
        assertEquals(1, count("We met on Jan. 5 at Acme Inc. headquarters."))
    }
}
