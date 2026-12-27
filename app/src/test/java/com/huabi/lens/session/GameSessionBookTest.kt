package com.huabi.lens.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Pure JVM tests for the session model and boundary policy in
 * [GameSessionBook] / [SessionPolicy]. No Robolectric or Android APIs.
 */
class GameSessionBookTest {

    private val minute = 60_000L
    private val second = 1_000L

    /** 2026-12-26 20:00:00 UTC. */
    private val t0 = LocalDateTime.of(2026, 12, 26, 20, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun firstLookupOpensSessionAndCountsUniqueVersusTotal() {
        val book = GameSessionBook()
        assertNull(book.activeOrLastSession(t0))
        assertTrue(book.recentSessions(10).isEmpty())

        // Blank words are ignored and do not open a session.
        assertNull(book.recordLookup("   ", nowMs = t0))
        assertNull(book.recordLookup("", nowMs = t0))
        assertNull(book.activeOrLastSession(t0))

        val first = book.recordLookup(
            word = "猫",
            reading = "ねこ",
            status = "NEW",
            sourceLang = "ja",
            targetLang = "en",
            nowMs = t0,
        )!!
        assertEquals("gs1", first.id)
        assertTrue(first.isActive)
        assertEquals(t0, first.startedAtMs)
        assertEquals(t0, first.lastActivityAtMs)
        assertEquals("ja", first.sourceLang)
        assertEquals("en", first.targetLang)
        assertEquals(1, first.lookupTotal)
        assertEquals(1, first.uniqueLookups)
        assertEquals(0, first.captureCount)
        assertEquals(0, first.gradeTotal)
        val cat = first.lookups.single()
        assertEquals("猫", cat.word)
        assertEquals("ねこ", cat.reading)
        assertEquals("NEW", cat.status)
        assertEquals(1, cat.count)
        assertEquals(t0, cat.firstAtMs)
        assertEquals(t0, cat.lastAtMs)

        // Same word again (with surrounding whitespace): total grows, unique does not.
        val second = book.recordLookup(
            word = " 猫 ",
            reading = null,
            status = "learning",
            sourceLang = "ja",
            targetLang = "en",
            nowMs = t0 + 2 * minute,
        )!!
        assertEquals("gs1", second.id)
        assertEquals(2, second.lookupTotal)
        assertEquals(1, second.uniqueLookups)
        val catAgain = second.lookups.single()
        assertEquals("猫", catAgain.word)
        assertEquals(2, catAgain.count)
        assertEquals(t0, catAgain.firstAtMs)
        assertEquals(t0 + 2 * minute, catAgain.lastAtMs)
        assertEquals("ねこ", catAgain.reading) // a blank reading keeps the stored one
        assertEquals("LEARNING", catAgain.status)
        assertEquals(t0 + 2 * minute, second.lastActivityAtMs)

        // A different word: unique grows too. Defaults apply when omitted.
        val third = book.recordLookup("犬", nowMs = t0 + 3 * minute)!!
        assertEquals(3, third.lookupTotal)
        assertEquals(2, third.uniqueLookups)
        assertEquals(listOf("猫", "犬"), third.lookups.map { it.word })
        assertEquals("NEW", third.lookups[1].status)
        assertEquals("ja", third.sourceLang)
        assertEquals("en", third.targetLang)
        assertNotNull(third.lookupFor("犬"))
        assertNull(third.lookupFor("鳥"))

        val fourth = book.recordCapture(nowMs = t0 + 4 * minute)!!
        assertEquals("gs1", fourth.id)
        assertEquals(1, fourth.captureCount)

        val closed = book.endSession(t0 + 30 * minute)!!
        assertEquals("gs1", closed.id)
        assertEquals(t0 + 30 * minute, closed.endedAtMs)
        assertEquals(30 * minute, closed.durationMs)
        assertFalse(closed.isActive)
        assertNull(book.activeSession(t0 + 30 * minute))
        assertNull(book.endSession(t0 + 31 * minute))

        val last = book.activeOrLastSession(t0 + 31 * minute)!!
        assertEquals("gs1", last.id)
        assertEquals(30 * minute, last.durationMs)
        assertEquals(listOf("gs1"), book.recentSessions(10).map { it.id })

        // A capture with no active session opens the next implicit session.
        val next = book.recordCapture(nowMs = t0 + 40 * minute)!!
        assertEquals("gs2", next.id)
        assertEquals(1, next.captureCount)
        assertEquals(0, next.lookupTotal)
        assertEquals(0, next.uniqueLookups)
        assertEquals(t0 + 40 * minute, next.startedAtMs)
        assertEquals(listOf("gs1"), book.recentSessions(10).map { it.id })
        assertEquals("gs2", book.activeOrLastSession(t0 + 40 * minute)!!.id)
    }

    @Test
    fun idleGapClosesActiveSessionOnceAndNextEventOpensANewOne() {
        val idle = 20 * minute
        val book = GameSessionBook(idleGapMs = idle)
        book.recordLookup("猫", nowMs = t0)
        book.recordCapture(nowMs = t0 + 5 * minute)
        // 19 minutes after the last activity is still the same session.
        val still = book.recordCapture(nowMs = t0 + 24 * minute)!!
        assertEquals("gs1", still.id)
        assertEquals(2, still.captureCount)
        assertEquals(t0 + 24 * minute, still.lastActivityAtMs)

        // One millisecond before the gap: still open.
        val beforeGap = book.activeSession(t0 + 24 * minute + idle - 1)
        assertNotNull(beforeGap)
        assertEquals("gs1", beforeGap!!.id)

        // Exactly at the gap: closes at the last activity (idle tail excluded).
        val closed = book.closeIfIdle(t0 + 24 * minute + idle)!!
        assertEquals("gs1", closed.id)
        assertEquals(t0 + 24 * minute, closed.endedAtMs)
        assertEquals(24 * minute, closed.durationMs)
        assertFalse(closed.isActive)
        // Idle close fires once, not on every later tick.
        assertNull(book.closeIfIdle(t0 + 24 * minute + idle + 1))
        assertNull(book.closeIfIdle(t0 + 3 * 60 * minute))
        assertEquals("gs1", book.activeOrLastSession(t0 + 3 * 60 * minute)!!.id)

        // The next event opens a fresh session.
        val next = book.recordLookup("犬", nowMs = t0 + 24 * minute + idle + minute)!!
        assertEquals("gs2", next.id)
        assertEquals(1, next.lookupTotal)
        assertEquals(1, next.uniqueLookups)
        // Only the closed first session is in history; the new one is active.
        assertEquals(listOf("gs1"), book.recentSessions(10).map { it.id })
    }

    @Test
    fun idleCloseHappensAutomaticallyWhenTheNextEventArrives() {
        val idle = 20 * minute
        val book = GameSessionBook(idleGapMs = idle)
        book.recordLookup("猫", nowMs = t0)
        book.recordLookup("犬", nowMs = t0 + 10 * minute)
        // 19 minutes after the last lookup: same session.
        assertEquals("gs1", book.recordLookup("鳥", nowMs = t0 + 29 * minute)!!.id)
        // Exactly 20 minutes after the last lookup: closes gs1 at t0+29m and opens gs2.
        val next = book.recordLookup("魚", nowMs = t0 + 49 * minute)!!
        assertEquals("gs2", next.id)
        assertEquals(1, next.lookupTotal)
        val closed = book.recentSessions(10).single()
        assertEquals("gs1", closed.id)
        assertEquals(t0 + 29 * minute, closed.endedAtMs)
        assertEquals(29 * minute, closed.durationMs)
        assertEquals(3, closed.lookupTotal)
    }

    @Test
    fun clockRollbackKeepsOneSessionAndNonNegativeDurations() {
        val book = GameSessionBook(idleGapMs = 20 * minute)
        book.recordLookup("猫", nowMs = t0)

        // Clock jumps back one hour after the session started.
        val rolled = book.recordLookup("猫", nowMs = t0 - 60 * minute)!!
        assertEquals("gs1", rolled.id)
        assertEquals(2, rolled.lookupTotal)
        assertEquals(1, rolled.uniqueLookups)
        assertEquals(t0, rolled.startedAtMs)
        assertEquals(t0, rolled.lastActivityAtMs) // never moves backwards
        assertEquals(t0, rolled.lookups.single().lastAtMs)
        assertEquals(t0, rolled.lookups.single().firstAtMs)

        // Rollback is not an idle gap and never splits the session.
        assertNull(book.closeIfIdle(t0 - 30 * minute))
        assertNull(book.closeIfIdle(t0))
        assertNull(book.closeIfIdle(t0 + 19 * minute + 999))
        assertEquals("gs1", book.activeSession(t0 + 20 * minute - 1)!!.id)

        // Ending while the clock is behind clamps to the last activity.
        val closed = book.endSession(t0 - 45 * minute)!!
        assertEquals(t0, closed.endedAtMs)
        assertEquals(0L, closed.durationMs)

        // A session opened after a rollback is clamped at zero too.
        val after = book.recordLookup("犬", nowMs = -5_000L)!!
        assertEquals("gs2", after.id)
        assertEquals(0L, after.startedAtMs)
        assertEquals(0L, after.durationMs)
        val afterClosed = book.endSession(-1_000L)!!
        assertEquals(0L, afterClosed.endedAtMs)
        assertEquals(0L, afterClosed.durationMs)
    }

    @Test
    fun activityAcrossMidnightStaysOneSession() {
        val beforeMidnight = LocalDateTime.of(2026, 12, 26, 23, 50).toInstant(ZoneOffset.UTC).toEpochMilli()
        val afterMidnight = LocalDateTime.of(2026, 12, 27, 0, 5).toInstant(ZoneOffset.UTC).toEpochMilli()

        val book = GameSessionBook()
        book.recordLookup("夜", nowMs = beforeMidnight)
        assertEquals("gs1", book.recordCapture(nowMs = afterMidnight)!!.id)
        assertEquals("gs1", book.recordLookup("朝", nowMs = afterMidnight + 10 * minute)!!.id)
        assertTrue(book.recentSessions(10).isEmpty())

        val closed = book.endSession(afterMidnight + 20 * minute)!!
        assertEquals("gs1", closed.id)
        assertEquals(beforeMidnight, closed.startedAtMs)
        assertEquals(35 * minute, closed.durationMs)
        assertEquals(2, closed.lookupTotal)
        assertEquals(1, closed.captureCount)
        assertEquals(1, book.recentSessions(10).size)
        assertEquals("gs1", book.activeOrLastSession(afterMidnight + 20 * minute)!!.id)
    }

    @Test
    fun languageSwitchClosesSessionAndOpensANewOne() {
        val book = GameSessionBook()
        book.recordLookup("猫", sourceLang = "ja", targetLang = "en", nowMs = t0)

        val switched = book.recordLookup(
            word = "猫",
            sourceLang = "zh-Hant",
            targetLang = "en",
            nowMs = t0 + minute,
        )!!
        assertEquals("gs2", switched.id)
        assertEquals("zh-hant", switched.sourceLang)
        assertEquals("en", switched.targetLang)
        assertEquals(1, switched.lookupTotal)
        assertEquals("NEW", switched.lookups.single().status)
        assertEquals(1, switched.lookups.single().count)
        val closed = book.recentSessions(10).single()
        assertEquals("gs1", closed.id)
        assertEquals(t0 + minute, closed.endedAtMs)
        assertEquals(minute, closed.durationMs)

        // Events without a language inherit the active pair.
        val inherited = book.recordCapture(nowMs = t0 + 2 * minute)!!
        assertEquals("gs2", inherited.id)
        assertEquals("zh-hant", inherited.sourceLang)
        assertEquals("en", inherited.targetLang)

        // A target language change also splits.
        val targetSwitch = book.recordLookup(
            word = "猫",
            sourceLang = "zh-Hant",
            targetLang = "es",
            nowMs = t0 + 3 * minute,
        )!!
        assertEquals("gs3", targetSwitch.id)
        assertEquals("zh-hant", targetSwitch.sourceLang)
        assertEquals("es", targetSwitch.targetLang)
        assertEquals(1, targetSwitch.lookupTotal) // lookup count restarts in the new session
        assertEquals("gs3", book.activeOrLastSession(t0 + 3 * minute)!!.id)
        // gs3 is active; history holds the two closed sessions, newest first.
        assertEquals(listOf("gs2", "gs1"), book.recentSessions(10).map { it.id })
    }

    @Test
    fun historyIsBoundedAndKeepsNewestSessions() {
        val book = GameSessionBook(maxSessions = 3)
        for (i in 0 until 5) {
            val at = t0 + i * 30 * minute
            val session = book.recordLookup("語$i", nowMs = at)!!
            assertEquals("gs${i + 1}", session.id)
            assertNotNull(book.endSession(at + minute))
        }
        assertEquals(listOf("gs5", "gs4", "gs3"), book.recentSessions(10).map { it.id })
        assertEquals(listOf("gs5", "gs4"), book.recentSessions(2).map { it.id })
        assertTrue(book.recentSessions(0).isEmpty())
        assertEquals("gs5", book.activeOrLastSession(t0 + 5 * 30 * minute)!!.id)
        assertNull(book.sessionById("gs1"))
        assertNotNull(book.sessionById("gs3"))

        // Ids keep increasing after eviction.
        val next = book.recordLookup("次", nowMs = t0 + 200 * minute)!!
        assertEquals("gs6", next.id)
        assertNotNull(book.endSession(t0 + 201 * minute))
        assertEquals(listOf("gs6", "gs5", "gs4"), book.recentSessions(10).map { it.id })
    }

    @Test
    fun gradesTargetActiveThenLastFinishedSessionAndRecapSeen() {
        val book = GameSessionBook()
        // Grades never open a session.
        assertNull(book.recordGrade("KNOWN", nowMs = t0))
        assertNull(book.activeOrLastSession(t0 + minute))
        assertNull(book.recordGrade("NOT_A_STATUS", nowMs = t0))

        book.recordLookup("猫", status = "NEW", nowMs = t0)
        val graded = book.recordGrade("LEARNING", word = "猫", nowMs = t0 + minute)!!
        assertEquals("gs1", graded.id)
        assertEquals(mapOf("LEARNING" to 1), graded.grades)
        assertEquals("LEARNING", graded.lookupFor("猫")!!.status)
        assertEquals(t0 + minute, graded.lastActivityAtMs)
        assertEquals(1, graded.gradeTotal)

        val closed = book.endSession(t0 + 10 * minute)!!
        assertEquals(1, closed.grades["LEARNING"])

        // Grading from the recap after the session closed counts on that session
        // and neither reopens nor extends it.
        val afterClose = book.recordGrade("KNOWN", word = "猫", sessionId = closed.id, nowMs = t0 + 15 * minute)!!
        assertEquals(mapOf("LEARNING" to 1, "KNOWN" to 1), afterClose.grades)
        assertEquals("KNOWN", afterClose.lookupFor("猫")!!.status)
        assertEquals(closed.endedAtMs, afterClose.endedAtMs)
        assertNull(book.activeSession(t0 + 20 * minute))
        assertNull(book.recordGrade("KNOWN", sessionId = "gs999", nowMs = t0 + 20 * minute))

        // Recap seen marks the requested finished session.
        val seen = book.markRecapSeen(t0 + 21 * minute, closed.id)!!
        assertEquals(t0 + 21 * minute, seen.recapSeenAtMs)
        assertEquals(t0 + 21 * minute, book.recentSessions(5).single().recapSeenAtMs)
        assertNull(book.markRecapSeen(t0 + 21 * minute, "gs999"))

        // Active session + default target: grade and recap seen apply to it.
        val active = book.recordLookup("犬", nowMs = t0 + 22 * minute)!!
        assertEquals("gs2", active.id)
        val activeSeen = book.markRecapSeen(t0 + 23 * minute)!!
        assertEquals("gs2", activeSeen.id)
        assertEquals(t0 + 23 * minute, activeSeen.recapSeenAtMs)
        assertTrue(activeSeen.isActive)
        val activeGraded = book.recordGrade("ignored", nowMs = t0 + 24 * minute)!!
        assertEquals("gs2", activeGraded.id)
        assertEquals(1, activeGraded.grades["IGNORED"])
        assertEquals(t0 + 24 * minute, activeGraded.lastActivityAtMs)
    }

    @Test
    fun uniqueLookupStorageIsCappedButTotalStillCounts() {
        val book = GameSessionBook(maxLookupsPerSession = 2)
        book.recordLookup("一", nowMs = t0)
        book.recordLookup("二", nowMs = t0 + second)
        book.recordLookup("三", nowMs = t0 + 2 * second)
        val session = book.recordLookup("一", nowMs = t0 + 3 * second)!!
        assertEquals(2, session.uniqueLookups)
        assertEquals(4, session.lookupTotal)
        assertEquals(2, session.lookupFor("一")!!.count)
        assertNull(session.lookupFor("三"))
    }

    @Test
    fun policyHelpersArePureAndSafe() {
        assertEquals(20L * 60L * 1000L, SessionPolicy.DEFAULT_IDLE_MS)
        assertEquals(200, SessionPolicy.MAX_SESSIONS)
        assertFalse(SessionPolicy.isIdle(t0, t0, minute))
        assertTrue(SessionPolicy.isIdle(t0 + minute, t0, minute))
        assertFalse(SessionPolicy.isIdle(t0 - minute, t0, minute)) // rollback is never idle
        assertFalse(SessionPolicy.isIdle(t0 + minute - 1, t0, minute))

        assertEquals("NEW", SessionPolicy.canonicalStatus("new"))
        assertEquals("LEARNING", SessionPolicy.canonicalStatus(" 1 "))
        assertEquals("REVIEWING", SessionPolicy.canonicalStatus("2"))
        assertEquals("KNOWN", SessionPolicy.canonicalStatus("Known"))
        assertEquals("IGNORED", SessionPolicy.canonicalStatus("4"))
        assertNull(SessionPolicy.canonicalStatus("bogus"))
        assertNull(SessionPolicy.canonicalStatus(null))
    }
}
