package com.huabi.lens.ui.news

import com.huabi.lens.news.NewsArticle
import com.huabi.lens.news.NewsSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Pure-JVM checks of the home feed's derived lists: source filter, search,
 * timezone-local date filter and available date chips.
 */
class NewsFeedUiStateTest {

    private val zone = ZoneId.of("Asia/Tokyo")

    private fun ts(day: Int, hour: Int = 9): Long =
        LocalDateTime.of(2026, 12, day, hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun article(
        id: String,
        day: Int?,
        sourceId: String = NewsSources.NHK_EASY_ID,
        title: String = "記事 $id",
        summary: String = "",
    ) = NewsArticle(
        id = id,
        title = title,
        sourceId = sourceId,
        sourceName = if (sourceId == NewsSources.NHK_EASY_ID) NewsSources.NHK_EASY.name else NewsSources.NHK_NEWS.name,
        url = "https://news.web.nhk/news/easy/$id/$id.html",
        publishedAt = day?.let { ts(it) },
        summary = summary,
    )

    private fun state(
        articles: List<NewsArticle>,
        selectedDateEpochDay: Long? = null,
        search: String = "",
        source: String? = null,
    ) = NewsUiState(
        sources = NewsSources.defaults,
        selectedSourceId = source,
        searchQuery = search,
        selectedDateEpochDay = selectedDateEpochDay,
        articlesBySource = mapOf(NewsSources.NHK_EASY_ID to articles),
    )

    private val articles = listOf(
        article("old", 24, title = "古い記事"),
        article("mid", 25, title = "電車の記事"),
        article("new1", 26, title = "新しい記事", summary = "雪が降ります"),
        article("new2", 26, title = "天気の記事"),
        article("undated", null, title = "日付なし"),
    )

    @Test
    fun todayDateEpochDaysListsDistinctLocalDatesNewestFirst() {
        val days = state(articles).todayDateEpochDays(zone)
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 26).toEpochDay(),
                LocalDate.of(2026, 12, 25).toEpochDay(),
                LocalDate.of(2026, 12, 24).toEpochDay(),
            ),
            days,
        )
        // Search narrows date choices to days that actually have matches;
        // the selected date itself does not add other dates.
        assertEquals(
            listOf(LocalDate.of(2026, 12, 25).toEpochDay()),
            state(articles, selectedDateEpochDay = days[0], search = "電車").todayDateEpochDays(zone),
        )
        assertTrue(state(articles, search = "存在しない語").todayDateEpochDays(zone).isEmpty())
    }

    @Test
    fun todayListAppliesSourceSearchAndLocalDateFilter() {
        // No filter: every article of the selected source(s), newest first.
        val all = state(articles).todayList(zone)
        assertEquals(listOf("new1", "new2", "mid", "old", "undated"), all.map { it.id })

        // Date filter keeps only that local calendar day.
        val day25 = LocalDate.of(2026, 12, 25).toEpochDay()
        assertEquals(listOf("mid"), state(articles, selectedDateEpochDay = day25).todayList(zone).map { it.id })
        val day26 = LocalDate.of(2026, 12, 26).toEpochDay()
        assertEquals(listOf("new1", "new2"), state(articles, selectedDateEpochDay = day26).todayList(zone).map { it.id })

        // Search matches title and summary, and combines with the date filter.
        assertEquals(listOf("mid"), state(articles, search = "電車").todayList(zone).map { it.id })
        assertEquals(listOf("new1"), state(articles, search = "雪").todayList(zone).map { it.id })
        assertTrue(state(articles, selectedDateEpochDay = day25, search = "雪").todayList(zone).isEmpty())

        // A different source with no stored articles yields nothing, including no dates.
        assertTrue(state(articles, source = NewsSources.NHK_NEWS_ID).todayList(zone).isEmpty())
        assertTrue(state(articles, source = NewsSources.NHK_NEWS_ID).todayDateEpochDays(zone).isEmpty())
    }
}
