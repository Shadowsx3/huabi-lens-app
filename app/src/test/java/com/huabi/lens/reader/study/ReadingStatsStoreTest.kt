package com.huabi.lens.reader.study

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class ReadingStatsStoreTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val utc: ZoneId = ZoneOffset.UTC
    private val tokyo: ZoneId = ZoneId.of("Asia/Tokyo")

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute).toInstant(ZoneOffset.UTC).toEpochMilli()

    private val minute = 60_000L

    @Before
    fun setUp() {
        ReadingStatsStore.resetForTest(ctx)
        ReadingStatsStore.resetClockForTest()
        ReadingStatsStore.zoneId = utc
    }

    @After
    fun tearDown() {
        ReadingStatsStore.resetForTest(ctx)
        ReadingStatsStore.resetClockForTest()
    }

    @Test
    fun sessionsAggregateIntoDailyBucketsAndTotals() {
        val start1 = at(2026, 12, 20, 10, 0)
        val session1 = ReadingStatsStore.recordSession(
            ctx, "book-a", "EPUB", start1, start1 + 30 * minute, pagesRead = 12, wordsLookedUp = 4,
        )
        assertEquals("s1", session1.id)
        assertEquals("book-a", session1.bookId)
        assertEquals("epub", session1.format)
        assertEquals(start1, session1.startedAt)
        assertEquals(start1 + 30 * minute, session1.endedAt)
        assertEquals(30 * minute, session1.durationMs)
        assertEquals(12, session1.pagesRead)
        assertEquals(4, session1.wordsLookedUp)

        val start2 = at(2026, 12, 20, 18, 0)
        val session2 = ReadingStatsStore.recordSession(
            ctx, "book-b", "pdf", start2, start2 + 15 * minute + 30_000L, pagesRead = 3, wordsLookedUp = 1,
        )
        assertEquals("s2", session2.id)
        assertEquals("pdf", session2.format)

        val now = at(2026, 12, 20, 23, 0)
        val summary = ReadingStatsStore.summary(ctx, now, utc)
        assertEquals(30 * minute + 15 * minute + 30_000L, summary.totalMillis)
        assertEquals(45, summary.totalMinutes)
        assertEquals(15, summary.totalPages)
        assertEquals(5, summary.totalWordsLookedUp)
        assertEquals(2, summary.totalSessions)
        assertEquals(2, summary.books)
        assertEquals(1, summary.activeDays)
        assertEquals(1, summary.currentStreakDays)
        assertEquals(1, summary.longestStreakDays)
        assertEquals(summary.totalMillis, summary.todayMillis)
        assertEquals(45, summary.todayMinutes)
        assertEquals(15, summary.todayPages)
        assertEquals(now, summary.generatedAtMs)

        assertEquals(30, summary.last30Days.size)
        assertEquals("2026-11-21", summary.last30Days.first().date)
        assertEquals("2026-12-20", summary.last30Days.last().date)
        val today = summary.last30Days.last()
        assertEquals(summary.totalMillis, today.millis)
        assertEquals(45, today.minutes)
        assertEquals(15, today.pages)
        assertEquals(5, today.wordsLookedUp)
        assertEquals(2, today.sessions)
        assertTrue(today.isActive)
        val yesterday = summary.last30Days[28]
        assertEquals("2026-12-19", yesterday.date)
        assertEquals(0L, yesterday.millis)
        assertEquals(0, yesterday.minutes)
        assertEquals(0, yesterday.pages)
        assertEquals(0, yesterday.sessions)
        assertFalse(yesterday.isActive)

        // A third session on another day for an existing book adds the day, not a book.
        val start3 = at(2026, 12, 18, 9, 0)
        ReadingStatsStore.recordSession(ctx, "book-a", "epub", start3, start3 + 60 * minute, pagesRead = 5, wordsLookedUp = 0)
        val after = ReadingStatsStore.getSummary(ctx, now, utc)
        assertEquals(3, after.totalSessions)
        assertEquals(2, after.books)
        assertEquals(2, after.activeDays)
        assertEquals(20, after.totalPages)
        assertEquals(45, after.todayMinutes)
        assertEquals("2026-12-18", after.last30Days[27].date)
        assertEquals(60, after.last30Days[27].minutes)
        assertEquals(5, after.last30Days[27].pages)
        assertEquals(1, after.last30Days[27].sessions)
    }

    @Test
    fun summaryUsesInjectedClockAndKeepsStreakAliveThroughYesterday() {
        val d20 = at(2026, 12, 20, 10, 0)
        val d21 = at(2026, 12, 21, 10, 0)
        val d22 = at(2026, 12, 22, 10, 0)
        ReadingStatsStore.recordSession(ctx, "book-a", "epub", d20, d20 + 10 * minute, 2, 0)
        ReadingStatsStore.recordSession(ctx, "book-a", "epub", d21, d21 + 10 * minute, 2, 0)
        ReadingStatsStore.recordSession(ctx, "book-a", "epub", d22, d22 + 10 * minute, 2, 0)

        ReadingStatsStore.clock = { at(2026, 12, 23, 9, 0) }
        val beforeReading = ReadingStatsStore.summary(ctx)
        assertEquals(3, beforeReading.currentStreakDays)
        assertEquals(3, beforeReading.longestStreakDays)
        assertEquals(3, beforeReading.activeDays)
        assertEquals(30, beforeReading.totalMinutes)
        assertEquals(0L, beforeReading.todayMillis)
        assertEquals(0, beforeReading.todayMinutes)
        assertEquals("2026-12-23", beforeReading.last30Days.last().date)
        assertFalse(beforeReading.last30Days.last().isActive)
        assertEquals("2026-12-22", beforeReading.last30Days[28].date)
        assertTrue(beforeReading.last30Days[28].isActive)
        assertEquals(at(2026, 12, 23, 9, 0), beforeReading.generatedAtMs)

        // A whole missed day resets the current streak but not the longest one.
        ReadingStatsStore.clock = { at(2026, 12, 24, 9, 0) }
        val afterMissedDay = ReadingStatsStore.summary(ctx)
        assertEquals(0, afterMissedDay.currentStreakDays)
        assertEquals(3, afterMissedDay.longestStreakDays)
        assertEquals(3, afterMissedDay.totalSessions)

        // With today active again the streak counts backwards through today.
        ReadingStatsStore.clock = { at(2026, 12, 22, 12, 0) }
        val todayActive = ReadingStatsStore.summary(ctx)
        assertEquals(3, todayActive.currentStreakDays)
        assertEquals(3, todayActive.longestStreakDays)
        assertEquals(10, todayActive.todayMinutes)
    }

    @Test
    fun streakBreaksOnGapsAndLongestTracksTheBestRun() {
        fun add(day: Int, month: Int = 12) {
            val start = at(2026, month, day, 10, 0)
            ReadingStatsStore.recordSession(ctx, "book", "text", start, start + 5 * minute, 1, 0)
        }
        // Runs: Dec 1-3 (3), Dec 5-6 (2), Dec 20-22 (3).
        add(1); add(2); add(3)
        add(5); add(6)
        add(20); add(21); add(22)

        val first = ReadingStatsStore.summary(ctx, at(2026, 12, 22, 20, 0), utc)
        assertEquals(3, first.currentStreakDays)
        assertEquals(3, first.longestStreakDays)
        assertEquals(8, first.activeDays)
        assertEquals(8, first.totalSessions)
        assertEquals(40, first.totalMinutes)

        add(23); add(24); add(25); add(26)
        val second = ReadingStatsStore.summary(ctx, at(2026, 12, 26, 20, 0), utc)
        assertEquals(7, second.currentStreakDays)
        assertEquals(7, second.longestStreakDays)
        assertEquals(12, second.activeDays)

        val missed = ReadingStatsStore.summary(ctx, at(2026, 12, 28, 20, 0), utc)
        assertEquals(0, missed.currentStreakDays)
        assertEquals(7, missed.longestStreakDays)

        val yesterdayRun = ReadingStatsStore.summary(ctx, at(2026, 12, 27, 20, 0), utc)
        assertEquals(7, yesterdayRun.currentStreakDays)
        assertEquals(7, yesterdayRun.longestStreakDays)

        val empty = StatsBook()
        val emptySummary = empty.summary(at(2026, 12, 26, 20, 0), utc)
        assertEquals(0, emptySummary.currentStreakDays)
        assertEquals(0, emptySummary.longestStreakDays)
        assertEquals(0, emptySummary.totalSessions)
        assertEquals(30, emptySummary.last30Days.size)
        assertTrue(emptySummary.last30Days.all { !it.isActive })
    }

    @Test
    fun last30DaysZeroFillsWindowWhileTotalsIncludeOlderSessions() {
        val oldStart = at(2026, 11, 20, 9, 0)
        ReadingStatsStore.recordSession(ctx, "book-old", "pdf", oldStart, oldStart + 60 * minute, 10, 2)

        val firstWindowStart = at(2026, 12, 2, 9, 0)
        ReadingStatsStore.recordSession(ctx, "book-a", "epub", firstWindowStart, firstWindowStart + 5 * minute, 2, 1)

        val todayStart = at(2026, 12, 31, 9, 0)
        ReadingStatsStore.recordSession(ctx, "book-a", "epub", todayStart, todayStart + 1 * minute, 1, 0)

        val now = at(2026, 12, 31, 20, 0)
        val summary = ReadingStatsStore.summary(ctx, now, utc)
        assertEquals(30, summary.last30Days.size)
        assertEquals("2026-12-02", summary.last30Days.first().date)
        assertEquals("2026-12-31", summary.last30Days.last().date)
        assertEquals("2026-12-03", summary.last30Days[1].date)
        assertFalse(summary.last30Days[1].isActive)

        val first = summary.last30Days.first()
        assertEquals(5, first.minutes)
        assertEquals(2, first.pages)
        assertEquals(1, first.sessions)
        val last = summary.last30Days.last()
        assertEquals(1, last.minutes)
        assertEquals(1, last.pages)
        assertEquals(1, last.sessions)
        assertEquals(now, summary.generatedAtMs)

        // The November session is outside the 30 buckets but inside lifetime totals.
        assertEquals(66, summary.totalMinutes)
        assertEquals(13, summary.totalPages)
        assertEquals(3, summary.totalWordsLookedUp)
        assertEquals(3, summary.totalSessions)
        assertEquals(2, summary.books)
        assertEquals(3, summary.activeDays)
        assertEquals(1, summary.currentStreakDays)
        assertEquals(1, summary.longestStreakDays)
        assertEquals(1, summary.todayMinutes)
        assertEquals(1, summary.todayPages)
    }

    @Test
    fun sessionsAreClampedAndBooksFormatsSanitized() {
        val start = at(2026, 12, 20, 10, 0)
        // endedAt before startedAt collapses to zero duration.
        val reversed = ReadingStatsStore.recordSession(
            ctx, "  book   a  ", "  EPUB  ", start, start - 50_000L, pagesRead = -3, wordsLookedUp = -2,
        )
        assertEquals("book a", reversed.bookId)
        assertEquals("epub", reversed.format)
        assertEquals(0L, reversed.durationMs)
        assertEquals(0, reversed.pagesRead)
        assertEquals(0, reversed.wordsLookedUp)
        assertEquals("s1", reversed.id)

        // Negative start clamps to 0 and end clamps to start.
        val negative = ReadingStatsStore.recordSession(ctx, "", "", -500L, -100L, 0, 0)
        assertEquals("unknown", negative.bookId)
        assertEquals("unknown", negative.format)
        assertEquals(0L, negative.startedAt)
        assertEquals(0L, negative.endedAt)
        assertEquals("s2", negative.id)

        // A 20 hour session counts as at most 12 hours of reading time.
        val longStart = at(2026, 12, 20, 1, 0)
        val longEnd = longStart + 20 * 60 * minute
        val longSession = ReadingStatsStore.recordSession(ctx, "book-a", "pdf", longStart, longEnd, 100, 0)
        assertEquals(20 * 60 * minute, longSession.durationMs)
        assertEquals(longEnd, longSession.endedAt)

        val summary = ReadingStatsStore.summary(ctx, at(2026, 12, 20, 23, 0), utc)
        assertEquals(ReadingStatsStore.MAX_SESSION_MILLIS, summary.totalMillis)
        assertEquals(720, summary.totalMinutes)
        assertEquals(100, summary.totalPages)
        assertEquals(3, summary.totalSessions)
        // book a, unknown, and book-a (different id after whitespace normalization).
        assertEquals(3, summary.books)
    }

    @Test
    fun recentSessionsAreNewestRecordedFirstAndBounded() {
        val start = at(2026, 12, 20, 10, 0)
        ReadingStatsStore.recordSession(ctx, "a", "epub", start, start + minute, 1, 0)
        ReadingStatsStore.recordSession(ctx, "b", "epub", start + 2 * minute, start + 3 * minute, 2, 0)
        ReadingStatsStore.recordSession(ctx, "c", "epub", start + 4 * minute, start + 5 * minute, 3, 0)

        assertEquals(listOf("s3", "s2", "s1"), ReadingStatsStore.recentSessions(ctx).map { it.id })
        assertEquals(listOf("s3", "s2"), ReadingStatsStore.recentSessions(ctx, limit = 2).map { it.id })
        assertTrue(ReadingStatsStore.recentSessions(ctx, limit = 0).isEmpty())
        assertTrue(ReadingStatsStore.recentSessions(ctx, limit = -3).isEmpty())

        val capped = StatsBook(maxRecentSessions = 2)
        capped.recordSession("a", "epub", start, start + minute, 1, 0, utc)
        capped.recordSession("b", "epub", start + 2 * minute, start + 3 * minute, 2, 0, utc)
        capped.recordSession("c", "epub", start + 4 * minute, start + 5 * minute, 3, 0, utc)
        assertEquals(listOf("s3", "s2"), capped.recentSessions(10).map { it.id })
        val cappedSummary = capped.summary(start + 10 * minute, utc)
        // Aggregates still cover every session even though the raw list was trimmed.
        assertEquals(3, cappedSummary.totalSessions)
        assertEquals(6, cappedSummary.totalPages)
        assertEquals(3, cappedSummary.totalMinutes)
        assertEquals(3, cappedSummary.books)
    }

    @Test
    fun statsPersistAcrossCacheDropIncludingSequence() {
        val start1 = at(2026, 12, 20, 10, 0)
        val start2 = at(2026, 12, 21, 11, 0)
        ReadingStatsStore.recordSession(ctx, "book-a", "epub", start1, start1 + 12 * minute, 4, 2)
        ReadingStatsStore.recordSession(ctx, "book-b", "pdf", start2, start2 + 8 * minute, 6, 1)

        val now = at(2026, 12, 21, 20, 0)
        val before = ReadingStatsStore.summary(ctx, now, utc)
        val json = ReadingStatsStore.exportJson(ctx)
        assertTrue(json.contains(ReadingStatsStore.FORMAT))
        assertTrue(ReadingStatsStore.fileFor(ctx).isFile)

        ReadingStatsStore.clearMemoryForTest()
        val after = ReadingStatsStore.summary(ctx, now, utc)
        assertEquals(before, after)
        assertEquals(20, after.totalMinutes)
        assertEquals(10, after.totalPages)
        assertEquals(3, after.totalWordsLookedUp)
        assertEquals(2, after.totalSessions)
        assertEquals(2, after.books)
        assertEquals(2, after.activeDays)
        assertEquals(2, after.currentStreakDays)
        assertEquals(2, after.longestStreakDays)
        assertEquals("2026-12-20", after.last30Days[28].date)
        assertEquals(12, after.last30Days[28].minutes)
        assertEquals("2026-12-21", after.last30Days.last().date)
        assertEquals(8, after.last30Days.last().minutes)
        assertEquals(listOf("s2", "s1"), ReadingStatsStore.recentSessions(ctx).map { it.id })

        val start3 = at(2026, 12, 21, 15, 0)
        val third = ReadingStatsStore.recordSession(ctx, "book-a", "epub", start3, start3 + 5 * minute, 1, 0)
        assertEquals("s3", third.id)
        assertEquals(3, ReadingStatsStore.summary(ctx, now, utc).totalSessions)
    }

    @Test
    fun recordTimeZoneDecidesTheDayBucketAndSummaryZoneDecidesToday() {
        // 2026-12-20 23:30 UTC is already 2026-12-21 08:30 in Tokyo.
        val start = at(2026, 12, 20, 23, 30)
        ReadingStatsStore.recordSession(ctx, "book-a", "epub", start, start + 30 * minute, 3, 0)

        // Bucketed in UTC: still Dec 20. At 00:30 UTC on Dec 21 today has no session yet, yesterday does.
        val afterMidnightUtc = ReadingStatsStore.summary(ctx, at(2026, 12, 21, 0, 30), utc)
        assertEquals("2026-12-21", afterMidnightUtc.last30Days.last().date)
        assertEquals(0, afterMidnightUtc.todayMinutes)
        assertEquals(0, afterMidnightUtc.todayPages)
        assertEquals("2026-12-20", afterMidnightUtc.last30Days[28].date)
        assertEquals(30, afterMidnightUtc.last30Days[28].minutes)
        assertEquals(3, afterMidnightUtc.last30Days[28].pages)
        assertEquals(1, afterMidnightUtc.currentStreakDays)

        val beforeMidnightUtc = ReadingStatsStore.summary(ctx, at(2026, 12, 20, 23, 50), utc)
        assertEquals(30, beforeMidnightUtc.todayMinutes)
        assertEquals(3, beforeMidnightUtc.todayPages)

        // Record with the zone set to Tokyo: the same instant lands in the Dec 21 bucket.
        ReadingStatsStore.resetForTest(ctx)
        ReadingStatsStore.zoneId = tokyo
        ReadingStatsStore.recordSession(ctx, "book-a", "epub", start, start + 30 * minute, 3, 0)
        val tokyoNow = at(2026, 12, 20, 15, 30) // 2026-12-21 00:30 Tokyo
        val tokyoSummary = ReadingStatsStore.summary(ctx, tokyoNow, tokyo)
        assertEquals("2026-12-21", tokyoSummary.last30Days.last().date)
        assertEquals(30, tokyoSummary.todayMinutes)
        assertEquals(3, tokyoSummary.todayPages)
        assertEquals(30, tokyoSummary.last30Days.last().minutes)
        assertEquals(0, tokyoSummary.last30Days[28].minutes)
    }

    @Test
    fun getSummaryDefaultsToInjectedClockAndZone() {
        val start = at(2026, 12, 20, 10, 0)
        ReadingStatsStore.clock = { at(2026, 12, 20, 22, 0) }
        ReadingStatsStore.recordSession(ctx, "book-a", "epub", start, start + 25 * minute, 7, 3)

        val viaDefault = ReadingStatsStore.summary(ctx)
        val viaExplicit = ReadingStatsStore.summary(ctx, at(2026, 12, 20, 22, 0), utc)
        val viaGetter = ReadingStatsStore.getSummary(ctx)
        assertEquals(viaExplicit, viaDefault)
        assertEquals(viaExplicit, viaGetter)
        assertEquals(25, viaDefault.todayMinutes)
        assertEquals(7, viaDefault.todayPages)
        assertEquals(3, viaDefault.totalWordsLookedUp)
        assertEquals(1, viaDefault.currentStreakDays)
        // Default endedAt comes from the injected clock.
        val openEnded = ReadingStatsStore.recordSession(ctx, "book-b", "epub", start + 30 * minute)
        assertEquals(at(2026, 12, 20, 22, 0), openEnded.endedAt)
        assertNotNull(ReadingStatsStore.recentSessions(ctx, 1).firstOrNull())
        assertEquals("s2", ReadingStatsStore.recentSessions(ctx, 1).first().id)
    }
}
