package com.huabi.lens.vocab.states

import com.huabi.lens.R
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.WordKnowledge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests for local word-knowledge display, filtering and grade rows. */
class LocalWordStatesTest {

    @Test fun `language keys match the store base language`() {
        assertEquals("ja", LocalWordStates.langFor("ja"))
        assertEquals("ja", LocalWordStates.langFor("ja-JP"))
        assertEquals("zh", LocalWordStates.langFor("zh-Hant"))
        assertEquals("zh", LocalWordStates.langFor("zh_CN"))
        assertEquals("en", LocalWordStates.langFor("en-US"))
        assertEquals("und", LocalWordStates.langFor("  "))
    }

    @Test fun `word keys collapse whitespace and trim like the store`() {
        assertEquals("食べ る", LocalWordStates.normalizeWord("  食べ  る  "))
        assertEquals("eat", LocalWordStates.normalizeWord(" eat\n"))
        assertEquals("", LocalWordStates.normalizeWord("   "))
    }

    @Test fun `candidate resolution picks the first tracked state and retries a bare suru form`() {
        val map = mapOf(
            "食べる" to KnowledgeStatus.LEARNING,
            "走る" to KnowledgeStatus.KNOWN,
            "勉強" to KnowledgeStatus.IGNORED,
        )
        assertEquals(KnowledgeStatus.LEARNING, LocalWordStates.statusFor(map, "食べない", "食べる"))
        assertEquals(KnowledgeStatus.KNOWN, LocalWordStates.statusFor(map, "走る"))
        assertEquals(KnowledgeStatus.IGNORED, LocalWordStates.statusFor(map, "勉強する"))
        assertEquals(KnowledgeStatus.KNOWN, LocalWordStates.statusFor(map, " 走る "))
        assertEquals(KnowledgeStatus.NEW, LocalWordStates.statusFor(map, "", "  ", "ない"))
    }

    @Test fun `untracked NEW entries are not treated as a tracked grade`() {
        val map = mapOf(
            "見る" to KnowledgeStatus.NEW,
            "見" to KnowledgeStatus.KNOWN,
        )
        assertEquals(KnowledgeStatus.KNOWN, LocalWordStates.statusFor(map, "見る", "見"))
        assertEquals(KnowledgeStatus.NEW, LocalWordStates.statusFor(map, "見る"))
    }

    @Test fun `tone comes from the local state first and falls back to Sluka colours`() {
        assertEquals(LocalWordStates.WordBoxTone.ACCENT, LocalWordStates.toneFor(KnowledgeStatus.NEW, 0))
        assertEquals(LocalWordStates.WordBoxTone.ACCENT, LocalWordStates.toneFor(null, 0))
        assertEquals(LocalWordStates.WordBoxTone.LEARNING, LocalWordStates.toneFor(KnowledgeStatus.NEW, 1))
        assertEquals(LocalWordStates.WordBoxTone.LEARNING, LocalWordStates.toneFor(KnowledgeStatus.NEW, 4))
        assertEquals(LocalWordStates.WordBoxTone.KNOWN, LocalWordStates.toneFor(KnowledgeStatus.NEW, 5))
        assertEquals(LocalWordStates.WordBoxTone.KNOWN, LocalWordStates.toneFor(KnowledgeStatus.NEW, 6))
        assertEquals(LocalWordStates.WordBoxTone.KNOWN, LocalWordStates.toneFor(KnowledgeStatus.NEW, 7))

        assertEquals(LocalWordStates.WordBoxTone.LEARNING, LocalWordStates.toneFor(KnowledgeStatus.LEARNING, 5))
        assertEquals(LocalWordStates.WordBoxTone.REVIEWING, LocalWordStates.toneFor(KnowledgeStatus.REVIEWING, 0))
        assertEquals(LocalWordStates.WordBoxTone.KNOWN, LocalWordStates.toneFor(KnowledgeStatus.KNOWN, 0))
        assertEquals(LocalWordStates.WordBoxTone.IGNORED, LocalWordStates.toneFor(KnowledgeStatus.IGNORED, 0))
        assertEquals(LocalWordStates.WordBoxTone.LEARNING, LocalWordStates.toneFor(KnowledgeStatus.LEARNING, 0))
    }

    @Test fun `hide known filter drops local known and ignored and keeps learning and reviewing`() {
        assertFalse(LocalWordStates.shouldHide(KnowledgeStatus.KNOWN, 0, hideKnown = false))
        assertTrue(LocalWordStates.shouldHide(KnowledgeStatus.KNOWN, 0, hideKnown = true))
        assertTrue(LocalWordStates.shouldHide(KnowledgeStatus.IGNORED, 0, hideKnown = true))
        assertFalse(LocalWordStates.shouldHide(KnowledgeStatus.LEARNING, 5, hideKnown = true))
        assertFalse(LocalWordStates.shouldHide(KnowledgeStatus.REVIEWING, 5, hideKnown = true))
        assertFalse(LocalWordStates.shouldHide(KnowledgeStatus.NEW, 0, hideKnown = true))
        assertFalse(LocalWordStates.shouldHide(KnowledgeStatus.NEW, 4, hideKnown = true))
        assertTrue(LocalWordStates.shouldHide(KnowledgeStatus.NEW, 5, hideKnown = true))
        assertTrue(LocalWordStates.shouldHide(KnowledgeStatus.NEW, 6, hideKnown = true))
        assertTrue(LocalWordStates.shouldHide(KnowledgeStatus.NEW, 7, hideKnown = true))
    }

    @Test fun `word log filter keys cover every local state`() {
        for (status in KnowledgeStatus.values()) {
            val key = LocalWordStates.filterKey(status)
            assertTrue(LocalWordStates.matchesFilter(status, key))
            assertTrue(LocalWordStates.matchesFilter(status, "all"))
        }
        assertEquals("reviewing", LocalWordStates.filterKey(KnowledgeStatus.REVIEWING))
        assertFalse(LocalWordStates.matchesFilter(KnowledgeStatus.KNOWN, "learning"))
    }

    @Test fun `grade row lists every state in order with its own string`() {
        assertEquals(
            listOf(
                KnowledgeStatus.NEW,
                KnowledgeStatus.LEARNING,
                KnowledgeStatus.REVIEWING,
                KnowledgeStatus.KNOWN,
                KnowledgeStatus.IGNORED,
            ),
            LocalWordStates.GRADE_ORDER,
        )
        assertEquals(R.string.word_state_new, LocalWordStates.labelRes(KnowledgeStatus.NEW))
        assertEquals(R.string.word_state_learning, LocalWordStates.labelRes(KnowledgeStatus.LEARNING))
        assertEquals(R.string.word_state_reviewing, LocalWordStates.labelRes(KnowledgeStatus.REVIEWING))
        assertEquals(R.string.word_state_known, LocalWordStates.labelRes(KnowledgeStatus.KNOWN))
        assertEquals(R.string.word_state_ignored, LocalWordStates.labelRes(KnowledgeStatus.IGNORED))
        assertEquals(5, LocalWordStates.GRADE_ORDER.map { LocalWordStates.labelRes(it) }.toSet().size)
    }

    @Test fun `undo plan removes a newly created entry and restores an existing one`() {
        assertTrue(WordStateUndo.forBefore(null) is WordStateUndo.Remove)
        val before = WordKnowledge(
            lang = "ja",
            word = "食べる",
            reading = "たべる",
            status = KnowledgeStatus.LEARNING,
            updatedAt = 10L,
            encounters = 3,
        )
        val plan = WordStateUndo.forBefore(before)
        assertTrue(plan is WordStateUndo.Restore)
        assertEquals(before, (plan as WordStateUndo.Restore).entry)
    }
}
