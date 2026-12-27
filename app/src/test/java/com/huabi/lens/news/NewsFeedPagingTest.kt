package com.huabi.lens.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/**
 * Pure-JVM tests for the home feed's date filter and cumulative pager helpers.
 */
class NewsFeedPagingTest {

    private fun article(id: String, publishedAt: Long?) = NewsArticle(
        id = id,
        title = "記事 $id",
        sourceId = NewsSources.NHK_EASY_ID,
        sourceName = NewsSources.NHK_EASY.name,
        url = "https://news.web.nhk/news/easy/$id/$id.html",
        publishedAt = publishedAt,
    )

    // ---------------------------------------------------------------- paging

    @Test
    fun emptyFeedHasNoPagesAndNoControls() {
        val window = NewsFeedPaging.window(emptyList<String>(), page = 3)
        assertTrue(window.visible.isEmpty())
        assertEquals(0, window.totalCount)
        assertEquals(0, window.pageCount)
        assertEquals(0, window.page)
        assertFalse(window.hasPrevious)
        assertFalse(window.hasNext)
    }

    @Test
    fun singlePageFeedHidesPagerAndLoadMore() {
        val items = (1..20).map { "a$it" }
        val window = NewsFeedPaging.window(items, page = 0)
        assertEquals(20, window.visibleCount)
        assertEquals(1, window.pageCount)
        assertFalse(window.hasPrevious)
        assertFalse(window.hasNext)
        // A page number past the end clamps to the only page.
        val clamped = NewsFeedPaging.window(items, page = 9)
        assertEquals(0, clamped.page)
        assertEquals(20, clamped.visibleCount)
        assertFalse(clamped.hasNext)
    }

    @Test
    fun pagerShowsOnePageSliceAtATimeAndClamps() {
        val items = (1..45).map { "a$it" }
        val page0 = NewsFeedPaging.window(items, page = 0)
        assertEquals(20, page0.visibleCount)
        assertEquals(3, page0.pageCount)
        assertEquals(45, page0.totalCount)
        assertFalse(page0.hasPrevious)
        assertTrue(page0.hasNext)
        assertEquals((1..20).map { "a$it" }, page0.visible)

        // Next shows only page 2's items, not the first page again.
        val page1 = NewsFeedPaging.window(items, page = 1)
        assertEquals(20, page1.visibleCount)
        assertEquals(1, page1.page)
        assertTrue(page1.hasPrevious)
        assertTrue(page1.hasNext)
        assertEquals((21..40).map { "a$it" }, page1.visible)

        val page2 = NewsFeedPaging.window(items, page = 2)
        assertEquals(5, page2.visibleCount)
        assertEquals(2, page2.page)
        assertTrue(page2.hasPrevious)
        assertFalse(page2.hasNext)
        assertEquals((41..45).map { "a$it" }, page2.visible)

        // Out-of-range pages clamp to the last page; negative pages clamp to 0.
        assertEquals(2, NewsFeedPaging.window(items, page = 99).page)
        assertEquals((41..45).map { "a$it" }, NewsFeedPaging.window(items, page = 99).visible)
        assertEquals(0, NewsFeedPaging.window(items, page = -5).page)
        assertEquals(20, NewsFeedPaging.window(items, page = -5).visibleCount)
    }

    @Test
    fun exactlyFortyItemsEndsOnTheSecondPage() {
        val items = (1..40).map { "a$it" }
        val page1 = NewsFeedPaging.window(items, page = 1)
        assertEquals(2, page1.pageCount)
        assertEquals(20, page1.visibleCount)
        assertTrue(page1.hasPrevious)
        assertFalse(page1.hasNext)
        assertEquals((21..40).map { "a$it" }, page1.visible)
    }

    // ------------------------------------------------------------ date filter

    @Test
    fun localEpochDayUsesTheGivenTimeZone() {
        // 2026-12-25 23:30 UTC is already 2026-12-26 08:30 in Tokyo.
        val timestamp = java.time.Instant.parse("2026-12-25T23:30:00Z").toEpochMilli()
        val tokyo = NewsFeedDates.localEpochDay(timestamp, ZoneId.of("Asia/Tokyo"))
        val utc = NewsFeedDates.localEpochDay(timestamp, ZoneId.of("UTC"))
        assertEquals(java.time.LocalDate.of(2026, 12, 26).toEpochDay(), tokyo)
        assertEquals(java.time.LocalDate.of(2026, 12, 25).toEpochDay(), utc)
        assertEquals(tokyo, (utc ?: 0L) + 1L)
        assertEquals(null, NewsFeedDates.localEpochDay(null, ZoneId.of("Asia/Tokyo")))
    }

    @Test
    fun availableDatesAreDistinctNewestFirstAndFilterByLocalDay() {
        val zone = ZoneId.of("Asia/Tokyo")
        val dec26Morning = java.time.LocalDateTime.of(2026, 12, 26, 8, 0).atZone(zone).toInstant().toEpochMilli()
        val dec26Evening = java.time.LocalDateTime.of(2026, 12, 26, 20, 5).atZone(zone).toInstant().toEpochMilli()
        val dec25Late = java.time.LocalDateTime.of(2026, 12, 25, 23, 30).atZone(zone).toInstant().toEpochMilli()
        val dec24 = java.time.LocalDateTime.of(2026, 12, 24, 9, 0).atZone(zone).toInstant().toEpochMilli()
        // 23:30 UTC on the 25th is 08:30 on the 26th in Tokyo: stays on the 26th locally.
        val utcLate = java.time.Instant.parse("2026-12-25T23:30:00Z").toEpochMilli()

        val articles = listOf(
            article("a", dec24),
            article("b", dec26Morning),
            article("c", dec25Late),
            article("d", dec26Evening),
            article("e", utcLate),
            article("f", null),
        )
        val days = NewsFeedDates.availableEpochDays(articles, zone)
        assertEquals(
            listOf(
                java.time.LocalDate.of(2026, 12, 26).toEpochDay(),
                java.time.LocalDate.of(2026, 12, 25).toEpochDay(),
                java.time.LocalDate.of(2026, 12, 24).toEpochDay(),
            ),
            days,
        )

        val dec26 = NewsFeedDates.filterByEpochDay(articles, days[0], zone)
        assertEquals(listOf("b", "d", "e"), dec26.map { it.id })
        assertEquals(listOf("c"), NewsFeedDates.filterByEpochDay(articles, days[1], zone).map { it.id })
        assertEquals(listOf("a"), NewsFeedDates.filterByEpochDay(articles, days[2], zone).map { it.id })
        // No date selected keeps every article, including undated ones.
        assertEquals(6, NewsFeedDates.filterByEpochDay(articles, null, zone).size)
    }
}
