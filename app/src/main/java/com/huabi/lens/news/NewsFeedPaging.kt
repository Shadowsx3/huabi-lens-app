package com.huabi.lens.news

import java.time.Instant
import java.time.ZoneId

/**
 * One page of the home feed ([page] is 0-based). [visible] is only that
 * page's slice ([PAGE_SIZE] items, or fewer on the last page); [hasNext] /
 * [hasPrevious] tell whether another page exists. The pager is real page
 * navigation, so "Next" never re-shows the same top items.
 */
data class FeedWindow<T>(
    val visible: List<T>,
    val page: Int,
    val pageCount: Int,
    val totalCount: Int,
    val pageSize: Int,
) {
    val hasPrevious: Boolean get() = page > 0
    val hasNext: Boolean get() = page + 1 < pageCount
    val visibleCount: Int get() = visible.size
}

/** Pure paging helpers for the home feed (unit-tested without Android). */
object NewsFeedPaging {

    const val PAGE_SIZE = 20

    /**
     * One page slice of [items] (0-based). An empty list yields an empty
     * window with `pageCount = 0`; a single-page list yields
     * `hasPrevious = false` and `hasNext = false`; out-of-range page numbers
     * clamp to the first/last page.
     */
    fun <T> window(items: List<T>, page: Int, pageSize: Int = PAGE_SIZE): FeedWindow<T> {
        val size = pageSize.coerceAtLeast(1)
        val pageCount = if (items.isEmpty()) 0 else (items.size + size - 1) / size
        val clamped = if (pageCount == 0) 0 else page.coerceIn(0, pageCount - 1)
        val start = clamped * size
        val end = if (items.isEmpty()) 0 else minOf(items.size, start + size)
        return FeedWindow(
            visible = if (end <= start) emptyList() else items.subList(start, end).toList(),
            page = clamped,
            pageCount = pageCount,
            totalCount = items.size,
            pageSize = size,
        )
    }

    /** Page index (0-based) that holds the item at [index], or 0 when empty. */
    fun pageOfIndex(index: Int, pageSize: Int = PAGE_SIZE): Int {
        if (index <= 0) return 0
        return index / pageSize.coerceAtLeast(1)
    }
}

/**
 * Timezone-local date helpers for the home feed's date filter. A story
 * published at 00:30 JST belongs to that local day, not to the previous UTC
 * day, so every conversion goes through [ZoneId.systemDefault] unless a test
 * supplies another zone.
 */
object NewsFeedDates {

    /** Local calendar day (epoch day) of [timestamp] in [zone], or null. */
    fun localEpochDay(timestamp: Long?, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (timestamp == null) return null
        return Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate().toEpochDay()
    }

    /** Distinct local dates present in [articles], newest first. */
    fun availableEpochDays(articles: List<NewsArticle>, zone: ZoneId = ZoneId.systemDefault()): List<Long> =
        articles.asSequence()
            .mapNotNull { localEpochDay(it.publishedAt, zone) }
            .distinct()
            .sortedDescending()
            .toList()

    /** Keep only articles published on [epochDay] (null keeps every article). */
    fun filterByEpochDay(
        articles: List<NewsArticle>,
        epochDay: Long?,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<NewsArticle> {
        if (epochDay == null) return articles
        return articles.filter { localEpochDay(it.publishedAt, zone) == epochDay }
    }
}
