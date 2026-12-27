package com.huabi.lens.ui.recap

import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.session.GameSession
import com.huabi.lens.session.SessionLookup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM tests for the recap model: ordering, dedupe, paging and stats. */
class RecapModelTest {

    private fun session(
        lookups: List<SessionLookup>,
        total: Int = lookups.sumOf { it.count },
        captures: Int = 2,
    ) = GameSession(
        id = "gs1",
        startedAtMs = 1_000L,
        endedAtMs = 61_000L,
        lastActivityAtMs = 60_000L,
        captureCount = captures,
        lookupTotal = total,
        lookups = lookups,
    )

    @Test
    fun sortsNewThenLearningThenByLookupCount() {
        val s = session(
            listOf(
                SessionLookup("犬", "いぬ", "NEW", 0, 10, 1),
                SessionLookup("猫", "ねこ", "NEW", 0, 20, 5),
                SessionLookup("鳥", "とり", "NEW", 0, 30, 5),
                SessionLookup("花", "はな", "LEARNING", 0, 40, 2),
                SessionLookup("水", "みず", "LEARNING", 0, 50, 7),
                SessionLookup("山", "やま", "KNOWN", 0, 60, 1),
                SessionLookup("川", "かわ", "REVIEWING", 0, 70, 3),
            )
        )
        val states = mapOf(
            "花" to KnowledgeStatus.LEARNING,
            "水" to KnowledgeStatus.LEARNING,
            "山" to KnowledgeStatus.KNOWN,
            "川" to KnowledgeStatus.REVIEWING,
        )
        val words = RecapModel.wordsToKeep(s, states)
        // NEW first (5 lookups before 1, newer before older on a tie), then
        // LEARNING (7 before 2), then REVIEWING, then KNOWN.
        assertEquals(listOf("鳥", "猫", "犬", "水", "花", "川", "山"), words.map { it.word })
        assertEquals(KnowledgeStatus.NEW, words.first { it.word == "猫" }.currentStatus)
        assertEquals(KnowledgeStatus.LEARNING, words.first { it.word == "水" }.currentStatus)
        assertEquals(KnowledgeStatus.KNOWN, words.first { it.word == "山" }.currentStatus)
        assertEquals(KnowledgeStatus.KNOWN, words.first { it.word == "山" }.statusAtLookup)
        assertEquals(7, words.first { it.word == "水" }.lookupCount)
        assertEquals("みず", words.first { it.word == "水" }.reading)
        // Buckets are strictly non-decreasing in state rank.
        val ranks = words.map { RecapModel.sortRank(it.currentStatus) }
        assertEquals(ranks.sorted(), ranks)
    }

    @Test
    fun duplicateLookupsMergeCountsAndTimes() {
        val s = session(
            lookups = listOf(
                SessionLookup("猫", "", "NEW", 100, 200, 2),
                SessionLookup(" 猫 ", "ねこ", "LEARNING", 50, 400, 3),
            ),
            total = 5,
        )
        val words = RecapModel.wordsToKeep(s, mapOf("猫" to KnowledgeStatus.LEARNING))
        val word = words.single()
        assertEquals("猫", word.word)
        assertEquals("ねこ", word.reading)
        assertEquals(5, word.lookupCount)
        assertEquals(50L, word.firstAtMs)
        assertEquals(400L, word.lastAtMs)
        assertEquals(KnowledgeStatus.LEARNING, word.currentStatus)
        assertEquals(KnowledgeStatus.LEARNING, word.statusAtLookup)

        // Blank words are dropped.
        val blank = RecapModel.wordsToKeep(
            session(listOf(SessionLookup("  ", "", "NEW", 0, 0, 1))),
            emptyMap(),
        )
        assertTrue(blank.isEmpty())
    }

    @Test
    fun pagingAndStats() {
        val lookups = (1..60).map { SessionLookup("語$it", "", "NEW", it.toLong(), it.toLong(), 1) }
        val s = session(lookups, total = 75, captures = 4)
        val words = RecapModel.wordsToKeep(s, emptyMap())
        assertEquals(60, words.size)
        assertEquals(50, RecapModel.visibleWords(words, expanded = false).size)
        assertEquals(60, RecapModel.visibleWords(words, expanded = true).size)
        assertTrue(RecapModel.canExpand(words))
        assertEquals(10, RecapModel.hiddenCount(words))
        assertFalse(RecapModel.canExpand(words, limit = 60))

        val stats = RecapModel.stats(s, nowMs = 999_999L)
        assertEquals(60_000L, stats.durationMs) // finished session ignores nowMs
        assertEquals(4, stats.captureCount)
        assertEquals(60, stats.uniqueWords)
        assertEquals(75, stats.lookupTotal)
        assertEquals(0, stats.gradeTotal)

        // Active session duration uses nowMs and is clamped non-negative.
        val active = s.copy(endedAtMs = null, lastActivityAtMs = 60_000L)
        assertEquals(30_000L, RecapModel.stats(active, nowMs = 31_000L).durationMs)
        assertEquals(0L, RecapModel.stats(active, nowMs = 500L).durationMs)
        assertEquals(
            0L,
            RecapModel.stats(s.copy(startedAtMs = 5_000L, endedAtMs = 1_000L, lastActivityAtMs = 1_000L)).durationMs,
        )
    }

    @Test
    fun parseStatusFallsBackToNew() {
        assertEquals(KnowledgeStatus.IGNORED, RecapModel.parseStatus("ignored"))
        assertEquals(KnowledgeStatus.REVIEWING, RecapModel.parseStatus("REVIEWING"))
        assertEquals(KnowledgeStatus.NEW, RecapModel.parseStatus(null))
        assertEquals(KnowledgeStatus.NEW, RecapModel.parseStatus("??"))
        assertEquals(0, RecapModel.sortRank(KnowledgeStatus.NEW))
        assertEquals(1, RecapModel.sortRank(KnowledgeStatus.LEARNING))
        assertEquals(4, RecapModel.sortRank(KnowledgeStatus.IGNORED))
    }
}
