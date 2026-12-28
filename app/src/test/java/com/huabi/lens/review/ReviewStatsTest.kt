package com.huabi.lens.review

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
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Tests for the pure review history / session summary math and its store. */
@RunWith(RobolectricTestRunner::class)
class ReviewStatsTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val utc: ZoneId = ZoneId.of("UTC")

    @Before
    fun setUp() {
        ReviewHistoryStore.zoneId = utc
        ReviewHistoryStore.resetForTest(ctx)
    }

    @After
    fun tearDown() {
        ReviewHistoryStore.resetForTest(ctx)
        ReviewHistoryStore.zoneId = ZoneId.systemDefault()
    }

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12, zone: ZoneId = utc): Long =
        ZonedDateTime.of(year, month, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun sessionSummaryCountsGradesAndPercentages() {
        val empty = ReviewSessionSummary()
        assertEquals(0, empty.total)
        assertEquals(0, empty.recalled)
        assertEquals(0, empty.recalledPercent)

        val summary = ReviewSessionSummary.fromGrades(
            listOf(
                ReviewGrade.AGAIN,
                ReviewGrade.GOOD,
                ReviewGrade.GOOD,
                ReviewGrade.EASY,
                ReviewGrade.HARD,
            ),
        )
        assertEquals(5, summary.total)
        assertEquals(1, summary.again)
        assertEquals(1, summary.hard)
        assertEquals(2, summary.good)
        assertEquals(1, summary.easy)
        assertEquals(4, summary.recalled)
        assertEquals(80, summary.recalledPercent)

        val allAgain = summary.plus(ReviewGrade.AGAIN)
        assertEquals(6, allAgain.total)
        assertEquals(4, allAgain.recalled)
        assertEquals(67, allAgain.recalledPercent)

        val perfect = ReviewSessionSummary.fromGrades(listOf(ReviewGrade.EASY, ReviewGrade.GOOD))
        assertEquals(100, perfect.recalledPercent)
    }

    @Test
    fun dayKeyUsesLocalCalendarDayInTheGivenZone() {
        val instant = at(2026, 12, 28, hour = 23)
        assertEquals("2026-12-28", ReviewHistory.dayKey(instant, utc))
        // In Tokyo the same instant is already the 29th.
        assertEquals("2026-12-29", ReviewHistory.dayKey(instant, ZoneId.of("Asia/Tokyo")))
        // Negative clocks are clamped rather than throwing.
        assertEquals("1970-01-01", ReviewHistory.dayKey(-5_000L, utc))
    }

    @Test
    fun recordTalliesPerGradePerLocalDay() {
        var days = emptyMap<String, ReviewDayCount>()
        days = ReviewHistory.record(days, ReviewGrade.GOOD, at(2026, 12, 28, 9), utc)
        days = ReviewHistory.record(days, ReviewGrade.GOOD, at(2026, 12, 28, 10), utc)
        days = ReviewHistory.record(days, ReviewGrade.AGAIN, at(2026, 12, 28, 11), utc)
        days = ReviewHistory.record(days, ReviewGrade.EASY, at(2026, 12, 29, 9), utc)
        assertEquals(2, days.size)
        val first = days.getValue("2026-12-28")
        assertEquals(3, first.reviewed)
        assertEquals(2, first.good)
        assertEquals(1, first.again)
        assertEquals(0, first.hard)
        assertEquals(1, days.getValue("2026-12-29").easy)
    }

    @Test
    fun recordKeepsOnlyTheMostRecentDaysWhenFull() {
        var days = emptyMap<String, ReviewDayCount>()
        val start = LocalDate.of(2024, 1, 1)
        for (i in 0 until ReviewHistory.MAX_DAYS + 5) {
            val dayMs = start.plusDays(i.toLong()).atStartOfDay(utc).toInstant().toEpochMilli() + 3_600_000L
            days = ReviewHistory.record(days, ReviewGrade.GOOD, dayMs, utc)
        }
        assertEquals(ReviewHistory.MAX_DAYS, days.size)
        assertFalse(days.containsKey("2024-01-01"))
        assertTrue(days.containsKey("2024-01-06"))
        assertTrue(days.containsKey(start.plusDays((ReviewHistory.MAX_DAYS + 4).toLong()).toString()))
    }

    @Test
    fun summarizeCountsStreakEndingTodayOrYesterday() {
        val empty = ReviewHistory.summarize(emptyMap(), at(2026, 12, 28), utc)
        assertEquals(ReviewStatsSummary(), empty)

        val days = mapOf(
            "2026-12-25" to ReviewDayCount("2026-12-25", good = 2),
            "2026-12-26" to ReviewDayCount("2026-12-26", easy = 1),
            "2026-12-27" to ReviewDayCount("2026-12-27", hard = 3, again = 1),
        )
        // Today (28th) not reviewed yet: streak still counts through yesterday.
        val beforeToday = ReviewHistory.summarize(days, at(2026, 12, 28, 8), utc)
        assertEquals(3, beforeToday.currentStreakDays)
        assertEquals(3, beforeToday.longestStreakDays)
        assertEquals(0, beforeToday.todayReviewed)
        assertEquals(7, beforeToday.totalReviewed)
        assertEquals(3, beforeToday.activeDays)

        // Reviewing today extends it and shows today's count.
        val todayKey = "2026-12-28"
        val withToday = days + (todayKey to ReviewDayCount(todayKey, good = 4))
        val today = ReviewHistory.summarize(withToday, at(2026, 12, 28, 20), utc)
        assertEquals(4, today.currentStreakDays)
        assertEquals(4, today.longestStreakDays)
        assertEquals(4, today.todayReviewed)
        assertEquals(11, today.totalReviewed)
    }

    @Test
    fun missingFullDayBreaksTheCurrentStreakButNotTheLongest() {
        val days = mapOf(
            "2026-12-01" to ReviewDayCount("2026-12-01", good = 1),
            "2026-12-02" to ReviewDayCount("2026-12-02", good = 1),
            "2026-12-03" to ReviewDayCount("2026-12-03", good = 1),
            "2026-12-04" to ReviewDayCount("2026-12-04", good = 1),
            "2026-12-27" to ReviewDayCount("2026-12-27", good = 2),
        )
        val summary = ReviewHistory.summarize(days, at(2026, 12, 29, 9), utc)
        // Last activity was 2 days ago (27th), so the current streak is 0.
        assertEquals(0, summary.currentStreakDays)
        assertEquals(4, summary.longestStreakDays)
        assertEquals(6, summary.totalReviewed)
        assertEquals(5, summary.activeDays)
    }

    @Test
    fun summarizeIgnoresZeroDaysAndMalformedKeys() {
        val days = mapOf(
            "2026-12-28" to ReviewDayCount("2026-12-28", good = 1),
            "2026-12-27" to ReviewDayCount("2026-12-27"),
            "not-a-date" to ReviewDayCount("not-a-date", good = 9),
        )
        val summary = ReviewHistory.summarize(days, at(2026, 12, 28, 12), utc)
        assertEquals(1, summary.currentStreakDays)
        assertEquals(1, summary.longestStreakDays)
        assertEquals(1, summary.todayReviewed)
        assertEquals(1, summary.totalReviewed)
        assertEquals(1, summary.activeDays)
    }

    @Test
    fun storePersistsTalliesAcrossCacheDropAndResets() {
        val day1 = at(2026, 12, 28, 10)
        ReviewHistoryStore.record(ctx, ReviewGrade.GOOD, day1)
        ReviewHistoryStore.record(ctx, ReviewGrade.EASY, day1 + 60_000L)
        ReviewHistoryStore.record(ctx, ReviewGrade.AGAIN, day1 + 120_000L)
        assertTrue(ReviewHistoryStore.fileFor(ctx).isFile)

        ReviewHistoryStore.clearMemoryForTest()
        val reloaded = ReviewHistoryStore.summary(ctx, at(2026, 12, 28, 23))
        assertEquals(3, reloaded.todayReviewed)
        assertEquals(1, reloaded.currentStreakDays)
        assertEquals(3, reloaded.totalReviewed)

        // Yesterday's review extends the streak today.
        ReviewHistoryStore.record(ctx, ReviewGrade.HARD, at(2026, 12, 29, 8))
        val nextDay = ReviewHistoryStore.summary(ctx, at(2026, 12, 29, 9))
        assertEquals(2, nextDay.currentStreakDays)
        assertEquals(4, nextDay.totalReviewed)
        assertEquals(1, nextDay.todayReviewed)

        ReviewHistoryStore.clearMemoryForTest()
        val reloadedAgain = ReviewHistoryStore.summary(ctx, at(2026, 12, 29, 9))
        assertEquals(2, reloadedAgain.currentStreakDays)
        assertEquals(4, reloadedAgain.totalReviewed)

        ReviewHistoryStore.resetForTest(ctx)
        assertFalse(ReviewHistoryStore.fileFor(ctx).isFile)
        assertEquals(ReviewStatsSummary(), ReviewHistoryStore.summary(ctx, at(2026, 12, 29, 9)))
    }

    @Test
    fun corruptOrForeignHistoryFileDegradesToEmpty() {
        val file = ReviewHistoryStore.fileFor(ctx)
        file.parentFile?.mkdirs()
        file.writeText("{not json", Charsets.UTF_8)
        ReviewHistoryStore.clearMemoryForTest()
        assertEquals(0, ReviewHistoryStore.summary(ctx, at(2026, 12, 28)).totalReviewed)

        file.writeText("""{"format":"other-app","days":{"2026-12-28":{"good":5}}}""", Charsets.UTF_8)
        ReviewHistoryStore.clearMemoryForTest()
        assertEquals(0, ReviewHistoryStore.summary(ctx, at(2026, 12, 28)).totalReviewed)

        file.writeText(
            """{"format":"huabi-review-history","version":1,"days":{""" +
                """"2026-12-28":{"again":1,"hard":2,"good":3,"easy":4},""" +
                """"bad":{"good":9},"2026-12-27":{"good":-5}}}""",
            Charsets.UTF_8,
        )
        ReviewHistoryStore.clearMemoryForTest()
        val summary = ReviewHistoryStore.summary(ctx, at(2026, 12, 28, 23))
        assertEquals(10, summary.todayReviewed)
        assertEquals(1, summary.currentStreakDays)
        assertEquals(10, summary.totalReviewed)
        assertEquals(1, summary.activeDays)

        // Recording after a corrupt file repairs it into a valid document.
        file.writeText("garbage", Charsets.UTF_8)
        ReviewHistoryStore.clearMemoryForTest()
        val day = ReviewHistoryStore.record(ctx, ReviewGrade.GOOD, at(2026, 12, 28, 10))
        assertNotNull(day)
        assertTrue(ReviewHistoryStore.fileFor(ctx).readText().contains("huabi-review-history"))
    }
}
