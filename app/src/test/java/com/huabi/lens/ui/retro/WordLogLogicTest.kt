package com.huabi.lens.ui.retro

import com.huabi.lens.reader.study.KnowledgeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure checks for the Word log's status grouping, filter keys and
 * filter/search predicates shared by [WordLogScreen] and the Activity.
 */
class WordLogLogicTest {

    private fun row(
        word: String,
        reading: String = "",
        statusLabel: String = "New",
        filterKey: String = "new",
        meanings: List<String> = emptyList(),
        sentence: String = "",
    ) = WordLogRow(
        word = word,
        reading = reading,
        statusLabel = statusLabel,
        filterKey = filterKey,
        meanings = meanings,
        sentence = sentence,
    )

    @Test fun `legacy Sluka statuses group into the filter keys`() {
        assertEquals("new", WordLogLogic.statusGroup(0))
        assertEquals("learning", WordLogLogic.statusGroup(1))
        assertEquals("learning", WordLogLogic.statusGroup(2))
        assertEquals("reviewing", WordLogLogic.statusGroup(3))
        assertEquals("reviewing", WordLogLogic.statusGroup(4))
        assertEquals("known", WordLogLogic.statusGroup(5))
        assertEquals("ignored", WordLogLogic.statusGroup(6))
        assertEquals("known", WordLogLogic.statusGroup(7))
        assertEquals("new", WordLogLogic.statusGroup(99))
    }

    @Test fun `local tracked status wins over the legacy Sluka status`() {
        assertEquals("known", WordLogLogic.filterKeyFor(true, KnowledgeStatus.KNOWN, 1))
        assertEquals("learning", WordLogLogic.filterKeyFor(true, KnowledgeStatus.LEARNING, 5))
        assertEquals("reviewing", WordLogLogic.filterKeyFor(true, KnowledgeStatus.REVIEWING, 6))
        assertEquals("ignored", WordLogLogic.filterKeyFor(true, KnowledgeStatus.IGNORED, 5))
        assertEquals("new", WordLogLogic.filterKeyFor(true, KnowledgeStatus.NEW, 5))
        assertEquals("known", WordLogLogic.filterKeyFor(false, KnowledgeStatus.LEARNING, 5))
        assertEquals("learning", WordLogLogic.filterKeyFor(false, KnowledgeStatus.KNOWN, 2))
    }

    @Test fun `search matches word reading meanings sentence and status label ignoring case`() {
        val eat = row(
            word = "食べる",
            reading = "たべる",
            statusLabel = "Learning",
            filterKey = "learning",
            meanings = listOf("to eat", "to live on"),
            sentence = "パンを食べる",
        )
        assertTrue(WordLogLogic.matchesQuery(eat, ""))
        assertTrue(WordLogLogic.matchesQuery(eat, "   "))
        assertTrue(WordLogLogic.matchesQuery(eat, "食べる"))
        assertTrue(WordLogLogic.matchesQuery(eat, "たべる"))
        assertTrue(WordLogLogic.matchesQuery(eat, "EAT"))
        assertTrue(WordLogLogic.matchesQuery(eat, "LEARNING"))
        assertTrue(WordLogLogic.matchesQuery(eat, "パン"))
        assertFalse(WordLogLogic.matchesQuery(eat, "drink"))
    }

    @Test fun `filtered applies filter predicate query and drops blank words`() {
        val eat = row("食べる", "たべる", "Learning", "learning", listOf("to eat"), "パンを食べる")
        val see = row("見る", "みる", "Known", "known", listOf("to see"), "映画を見る")
        val newWord = row("猫", "ねこ", "New", "new", listOf("cat"), "猫がいる")
        val blank = row("", statusLabel = "Known", filterKey = "known")
        val rows = listOf(eat, see, newWord, blank)

        assertEquals(listOf(eat, see, newWord), WordLogLogic.filtered(rows, "all", ""))
        assertEquals(listOf(eat), WordLogLogic.filtered(rows, "learning", ""))
        assertEquals(listOf(see), WordLogLogic.filtered(rows, "known", ""))
        assertEquals(emptyList<WordLogRow>(), WordLogLogic.filtered(rows, "ignored", ""))
        assertEquals(listOf(see), WordLogLogic.filtered(rows, "all", "SEE"))
        assertEquals(listOf(eat), WordLogLogic.filtered(rows, "all", "eat"))
        assertEquals(listOf(eat), WordLogLogic.filtered(rows, "learning", "eat"))
        assertEquals(emptyList<WordLogRow>(), WordLogLogic.filtered(rows, "learning", "see"))
        assertEquals(listOf(newWord), WordLogLogic.filtered(rows, "new", "  cat  "))
    }

    @Test fun `tsv export has a header one row per word and collapses tabs and breaks`() {
        val rows = listOf(
            row("食べる", "たべる", "Learning", "learning", listOf("to eat", "to live on"), "パンを\t食べる\n今"),
            row("", reading = "x", statusLabel = "Known", filterKey = "known"),
            row("猫", "ねこ", "Known", "known", listOf("cat"), "猫がいる"),
        )
        val lines = WordLogLogic.toTsv(rows).split('\n')
        assertEquals("Word\tReading\tStatus\tMeaning\tSentence", lines[0])
        assertEquals(3, lines.size)
        assertEquals("食べる\tたべる\tLearning\tto eat; to live on\tパンを 食べる 今", lines[1])
        assertEquals("猫\tねこ\tKnown\tcat\t猫がいる", lines[2])
        assertEquals("Word\tReading\tStatus\tMeaning\tSentence\n", WordLogLogic.toTsv(emptyList()))
    }
}
