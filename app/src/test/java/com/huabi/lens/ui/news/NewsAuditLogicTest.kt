package com.huabi.lens.ui.news

import com.huabi.lens.news.NewsArticle
import com.huabi.lens.news.NewsSources
import com.huabi.lens.news.NewsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM checks for the News UI audit fixes:
 *  - adding/removing a custom feed clears leftover filters that would hide
 *    the new feed's articles;
 *  - the offline Download actions only target saved easy articles whose body
 *    the app can actually fetch (RSS bookmarks already carry their body).
 */
class NewsAuditLogicTest {

    private fun article(
        id: String,
        sourceId: String,
        paragraphs: List<String> = emptyList(),
        saved: Boolean = true,
    ) = NewsArticle(
        id = id,
        title = "Article $id",
        sourceId = sourceId,
        sourceName = "Source $sourceId",
        url = "https://example.test/$id",
        paragraphs = paragraphs,
        saved = saved,
    )

    private val thaiCustom = NewsSources.customSource(
        id = "custom_th",
        name = "ข่าวไทย",
        url = "https://example.test/th.xml",
        language = "th",
    )

    @Test
    fun addingCustomSourceClearsLeftoverSearchDateAndPage() {
        val before = NewsUiState(
            sources = NewsSources.defaults + thaiCustom,
            selectedSourceId = NewsSources.NHK_EASY_ID,
            section = NewsSection.SAVED,
            searchQuery = "leftover",
            selectedDateEpochDay = 20_000L,
            feedPage = 3,
        )
        val after = before.selectNewCustomSource(thaiCustom.id)
        assertEquals(thaiCustom.id, after.selectedSourceId)
        assertEquals(NewsSection.TODAY, after.section)
        assertEquals("", after.searchQuery)
        assertNull(after.selectedDateEpochDay)
        assertEquals(0, after.feedPage)
    }

    @Test
    fun removingSelectedCustomSourceClearsItsFiltersAndArticles() {
        val before = NewsUiState(
            sources = NewsSources.defaults + thaiCustom,
            selectedSourceId = thaiCustom.id,
            searchQuery = "ข่าว",
            selectedDateEpochDay = 20_000L,
            feedPage = 2,
            articlesBySource = mapOf(thaiCustom.id to listOf(article("a1", thaiCustom.id))),
            syncBySource = mapOf(thaiCustom.id to SourceSyncState(lastUpdated = 1L)),
        )
        val after = before.afterCustomSourceRemoved(thaiCustom.id)
        assertNull(after.selectedSourceId)
        assertEquals("", after.searchQuery)
        assertNull(after.selectedDateEpochDay)
        assertEquals(0, after.feedPage)
        assertTrue(after.articlesBySource.isEmpty())
        assertTrue(after.syncBySource.isEmpty())
    }

    @Test
    fun removingSelectedSourceStillClearsFiltersAfterSelectionWasAlreadyDropped() {
        // applySnapshot validates selectedSourceId against the new sources and
        // nulls it before the removal update runs; the explicit wasSelected
        // flag must still clear date/page/search filters in that case.
        val before = NewsUiState(
            sources = NewsSources.defaults,
            selectedSourceId = null,
            section = NewsSection.TODAY,
            searchQuery = "leftover",
            selectedDateEpochDay = 20_000L,
            feedPage = 2,
            articlesBySource = mapOf(thaiCustom.id to listOf(article("a1", thaiCustom.id))),
        )
        val after = before.afterCustomSourceRemoved(thaiCustom.id, wasSelected = true)
        assertNull(after.selectedSourceId)
        assertEquals("", after.searchQuery)
        assertNull(after.selectedDateEpochDay)
        assertEquals(0, after.feedPage)
        assertTrue(after.articlesBySource.isEmpty())
    }

    @Test
    fun removingAnotherCustomSourceKeepsCurrentSelectionAndFilters() {
        val other = NewsSources.customSource(
            id = "custom_other",
            name = "Other",
            url = "https://example.test/other.xml",
            language = "ja",
        )
        val before = NewsUiState(
            sources = NewsSources.defaults + thaiCustom + other,
            selectedSourceId = thaiCustom.id,
            searchQuery = "ข่าว",
            selectedDateEpochDay = 20_000L,
            feedPage = 1,
            articlesBySource = mapOf(
                thaiCustom.id to listOf(article("a1", thaiCustom.id)),
                other.id to listOf(article("a2", other.id)),
            ),
        )
        val after = before.afterCustomSourceRemoved(other.id)
        assertEquals(thaiCustom.id, after.selectedSourceId)
        assertEquals("ข่าว", after.searchQuery)
        assertEquals(20_000L, after.selectedDateEpochDay)
        assertEquals(1, after.feedPage)
        assertTrue(after.articlesBySource.containsKey(thaiCustom.id))
        assertFalse(after.articlesBySource.containsKey(other.id))
    }

    @Test
    fun offlineDownloadCountOnlyIncludesSavedEasyArticlesMissingBody() {
        val easyMissing = article("easy_missing", NewsSources.NHK_EASY_ID)
        val easyReady = article("easy_ready", NewsSources.NHK_EASY_ID, paragraphs = listOf("Full body."))
        val rssWithBody = article("rss_body", NewsSources.TH_BBC_ID, paragraphs = listOf("ข่าว"))
        val rssNoBody = article("rss_empty", NewsSources.TH_BBC_ID)
        val customNoBody = article("custom_empty", thaiCustom.id)

        val state = NewsUiState(
            sources = NewsSources.defaults + NewsSources.TH_BBC + thaiCustom,
            saved = listOf(easyMissing, easyReady, rssWithBody, rssNoBody, customNoBody),
        )
        // Only the easy bookmark without a body can and should be downloaded.
        assertEquals(1, state.offlineDownloadableCount())
        assertTrue(state.hasSavedNeedingDownload())
        assertTrue(state.isOfflineDownloadable(easyMissing))
        assertTrue(state.isOfflineDownloadable(easyReady))
        assertFalse(state.isOfflineDownloadable(rssWithBody))
        assertFalse(state.isOfflineDownloadable(rssNoBody))
        assertFalse(state.isOfflineDownloadable(customNoBody))

        // With no easy articles missing a body, the Saved hint and Offline
        // download button disappear even though RSS bookmarks exist.
        val rssOnly = state.copy(saved = listOf(rssWithBody, rssNoBody, customNoBody))
        assertEquals(0, rssOnly.offlineDownloadableCount())
        assertFalse(rssOnly.hasSavedNeedingDownload())
    }

    @Test
    fun snapshotAppliedToFeedAndDerivedListsStillWorkWithThaiSources() {
        val saved = article("th1", NewsSources.TH_BBC_ID, paragraphs = listOf("วันนี้ฝนตก"))
        val snapshot = NewsSnapshot(saved = listOf(saved))
        val state = NewsUiState(
            sources = NewsSources.thaiDefaults,
            saved = snapshot.saved,
            articlesBySource = mapOf(NewsSources.TH_BBC_ID to listOf(article("th1", NewsSources.TH_BBC_ID, saved = false))),
        )
        assertEquals(listOf("th1"), state.todayList().map { it.id })
        assertEquals(listOf("th1"), state.savedList().map { it.id })
    }
}
