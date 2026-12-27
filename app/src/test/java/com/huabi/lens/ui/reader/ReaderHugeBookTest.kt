package com.huabi.lens.ui.reader

import com.huabi.lens.reader.BookFormat
import com.huabi.lens.reader.BookMeta
import com.huabi.lens.reader.Chapter
import com.huabi.lens.reader.ImportCancelledException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ReaderHugeBookTest {

    private val mb = 1024L * 1024L

    // ------------------------------------------------------------ memory policy

    @Test
    fun lowRamDeviceUsesTightBudgetEvenWithLargeHeap() {
        val profile = ReaderMemoryPolicy.profile(
            screenWidthPx = 1080,
            screenHeightPx = 1920,
            isLowRam = true,
            maxHeapBytes = 512L * mb,
        )
        assertTrue(profile.lowRam)
        assertEquals(512, profile.maxHeapMb)
        assertEquals(1536, profile.decodeTargetMaxDim)
        assertEquals(2, profile.pageCacheCapacity)
        assertEquals(0, profile.prefetchLimit)
        assertEquals(3, profile.ocrCacheCapacity)
        assertEquals(2, profile.tokenCachePages)
        assertFalse(profile.spreadAllowed)
    }

    @Test
    fun heapTiersScaleDecodeAndCachesConservatively() {
        val tight = ReaderMemoryPolicy.profile(1080, 1920, false, 128L * mb)
        assertTrue(tight.maxHeapMb < 160)
        assertEquals(2, tight.pageCacheCapacity)
        assertEquals(0, tight.prefetchLimit)
        assertFalse(tight.spreadAllowed)

        val constrained = ReaderMemoryPolicy.profile(1080, 1920, false, 200L * mb)
        assertEquals(3, constrained.pageCacheCapacity)
        assertEquals(1, constrained.prefetchLimit)
        assertEquals(3, constrained.tokenCachePages)
        assertTrue(constrained.spreadAllowed)
        assertTrue(constrained.decodeTargetMaxDim in 1280..2200)

        val medium = ReaderMemoryPolicy.profile(1080, 1920, false, 256L * mb)
        assertEquals(4, medium.pageCacheCapacity)
        assertEquals(2, medium.prefetchLimit)
        assertEquals(6, medium.tokenCachePages)
        assertTrue(medium.spreadAllowed)

        val large = ReaderMemoryPolicy.profile(1080, 1920, false, 512L * mb)
        assertEquals(6, large.pageCacheCapacity)
        assertEquals(4, large.prefetchLimit)
        assertEquals(8, large.ocrCacheCapacity)
        assertEquals(12, large.tokenCachePages)
        assertTrue(large.spreadAllowed)
        assertTrue(large.decodeTargetMaxDim <= 3200)
    }

    @Test
    fun decodeTargetNeverExceedsCapsForAnyScreen() {
        val smHuge = ReaderMemoryPolicy.profile(3200, 8000, false, 1024L * mb)
        assertTrue(smHuge.decodeTargetMaxDim <= 3200)
        val small = ReaderMemoryPolicy.profile(480, 800, false, 512L * mb)
        assertTrue(small.decodeTargetMaxDim in 1280..3200)
        val invalid = ReaderMemoryPolicy.profile(0, 0, true, 0L)
        assertTrue(invalid.decodeTargetMaxDim in 960..1536)
        assertEquals(16, invalid.maxHeapMb)
    }

    @Test
    fun downsampleFactorIsPowerOfTwoAndMeetsTarget() {
        assertEquals(8, ReaderMemoryPolicy.downsampleFactor(8000, 1350))
        assertTrue(8000 / 8 <= 1350)
        assertTrue(8000 / 4 > 1350)
        assertEquals(4, ReaderMemoryPolicy.downsampleFactor(4000, 1350))
        assertEquals(1, ReaderMemoryPolicy.downsampleFactor(500, 1350))
        assertEquals(1, ReaderMemoryPolicy.downsampleFactor(8000, 8000))
        assertEquals(1, ReaderMemoryPolicy.downsampleFactor(0, 1350))
        assertEquals(1, ReaderMemoryPolicy.downsampleFactor(8000, 0))
        assertEquals(1, ReaderMemoryPolicy.downsampleFactor(8000, -5))
        val factor = ReaderMemoryPolicy.downsampleFactor(12000, 1200)
        assertEquals(0, factor and (factor - 1))
        assertTrue(12000 / factor <= 1200)

        assertEquals(8, ReaderMemoryPolicy.downsampleFactorFor(8000, 6000, 1600))
        assertEquals(16, ReaderMemoryPolicy.downsampleFactorFor(8000, 12000, 1000))
    }

    @Test
    fun bitmapHeapBudgetMathIsSafe() {
        assertEquals(96_000_000L, ReaderMemoryPolicy.decodedBytesEstimate(4000, 6000))
        assertEquals(0L, ReaderMemoryPolicy.decodedBytesEstimate(0, 6000))
        val heap = 256L * mb
        assertTrue(ReaderMemoryPolicy.fitsHeapBudget(2000, 3000, heap))
        assertFalse(ReaderMemoryPolicy.fitsHeapBudget(4000, 6000, heap))
        assertFalse(ReaderMemoryPolicy.fitsHeapBudget(4000, 6000, 0L))
        assertFalse(ReaderMemoryPolicy.fitsHeapBudget(0, 100, heap))
    }

    @Test
    fun lruTrimAndRetainOnlyReleasePages() {
        val cache = ReaderLruCache<Int, String>(5)
        for (i in 1..5) cache.put(i, "p$i")
        cache.trimTo(2)
        assertEquals(listOf(4, 5), cache.keysLruOrder())
        assertEquals("p4", cache.get(4))
        cache.retainOnly(setOf(4))
        assertEquals(1, cache.size())
        assertTrue(cache.contains(4))
        assertNull(cache.get(5))
        cache.trimTo(0)
        assertEquals(0, cache.size())
    }

    // ------------------------------------------------------------ jump / large nav

    @Test
    fun jumpInputParsesClampsAndRejectsInvalid() {
        assertEquals(836, ReaderJump.parsePageInput("837", 1200))
        assertEquals(0, ReaderJump.parsePageInput("1", 1200))
        assertEquals(1199, ReaderJump.parsePageInput("1200", 1200))
        assertEquals(1199, ReaderJump.parsePageInput("  99999 ", 1200))
        assertEquals(0, ReaderJump.parsePageInput("1", 1))
        assertNull(ReaderJump.parsePageInput("0", 1200))
        assertNull(ReaderJump.parsePageInput("-5", 1200))
        assertNull(ReaderJump.parsePageInput("abc", 1200))
        assertNull(ReaderJump.parsePageInput("", 1200))
        assertNull(ReaderJump.parsePageInput("999999999999999999999", 1200))
        assertNull(ReaderJump.parsePageInput("5", 0))
    }

    @Test
    fun jumpStepSliderAndChaptersClampAtScale() {
        assertEquals(1199, ReaderJump.stepPage(1190, 50, 1200))
        assertEquals(0, ReaderJump.stepPage(3, -50, 1200))
        assertEquals(499_999, ReaderJump.stepPage(499_999, 50, 500_000))
        assertEquals(0, ReaderJump.stepPage(5, 10, 0))

        assertEquals(0f..1199f, ReaderJump.sliderRange(1200))
        assertEquals(0f..1f, ReaderJump.sliderRange(1))
        assertEquals(0f..1f, ReaderJump.sliderRange(0))

        assertEquals(0, ReaderJump.pageFromSlider(-10f, 1200))
        assertEquals(1199, ReaderJump.pageFromSlider(5000f, 1200))
        assertEquals(836, ReaderJump.pageFromSlider(836.4f, 1200))
        assertEquals(0, ReaderJump.pageFromSlider(50f, 0))

        assertEquals(1199f, ReaderJump.sliderForPage(5000, 1200), 0.01f)
        assertEquals(0f, ReaderJump.sliderForPage(-1, 1200), 0.01f)
        assertEquals(0f, ReaderJump.sliderForPage(10, 0), 0.01f)

        assertEquals(1199, ReaderJump.chapterStartPage(Chapter(0, "c", 1500, 1510), 1200))
        assertEquals(0, ReaderJump.chapterStartPage(Chapter(1, "c", -5, 0), 1200))
        assertEquals(0, ReaderJump.chapterStartPage(Chapter(1, "c", 4, 6), 0))

        val chapters = listOf(
            Chapter(0, "One", 0, 9),
            Chapter(1, " ", 10, 19),
            Chapter(2, "Two", 20, 29),
            Chapter(3, "Out of range", 500, 510),
        )
        val jumpable = ReaderJump.jumpChapters(chapters, 100)
        assertEquals(listOf("One", "Two"), jumpable.map { it.title })
        assertTrue(ReaderJump.jumpChapters(chapters, 0).isEmpty())
    }

    @Test
    fun largePageCountNavigationStaysExactAndClamped() {
        val total = 250_000
        assertEquals(0, ReaderNav.progressPercent(0, total))
        assertEquals(50, ReaderNav.progressPercent(124_999, total))
        assertEquals(100, ReaderNav.progressPercent(total - 1, total))
        assertEquals(1f, ReaderNav.progressFraction(total - 1, total), 0.0001f)

        assertEquals(249_999, ReaderNav.pageForTurn(249_999, total, PageTurn.NEXT, step = 2))
        assertEquals(249_997, ReaderNav.pageForTurn(249_999, total, PageTurn.PREV, step = 2))
        assertEquals(0, ReaderNav.pageAfterSwipe(0, total, dragRight = true, rtl = false, step = 2))
        assertEquals(
            249_999,
            ReaderNav.pageAfterSwipe(249_998, total, dragRight = false, rtl = false, step = 2),
        )
        assertEquals(
            249_999,
            ReaderNav.pageForTapZone(ReaderTapZone.RIGHT, 249_999, total, rtl = false, step = 2),
        )
        assertEquals(listOf(249_998, 249_999), ReaderNav.spreadVisualOrder(249_998, total, rtl = false))
        assertEquals(listOf(249_999, 249_998), ReaderNav.spreadVisualOrder(249_998, total, rtl = true))
        assertFalse(ReaderNav.shouldSpread(true, true, total, 249_999))
        assertTrue(ReaderNav.shouldSpread(true, true, total, 249_998))
    }

    @Test
    fun prefetchPolicyRespectsLimitAndHugeBookBounds() {
        val total = 250_000
        assertEquals(
            listOf(125_000, 125_001, 124_998, 124_997),
            ReaderPagePrefetch.targets(124_999, total, spreadActive = false, limit = 4),
        )
        assertEquals(
            listOf(125_000),
            ReaderPagePrefetch.targets(124_999, total, spreadActive = false, limit = 1),
        )
        assertTrue(ReaderPagePrefetch.targets(124_999, total, spreadActive = false, limit = 0).isEmpty())
        assertEquals(
            listOf(249_998, 249_997),
            ReaderPagePrefetch.targets(249_999, total, spreadActive = false, limit = 4),
        )
        val spreadTargets = ReaderPagePrefetch.targets(124_998, total, spreadActive = true, limit = 4)
        assertEquals(listOf(124_999, 125_000, 125_001, 124_997), spreadTargets)
    }

    @Test
    fun responsiveLayoutDecisions() {
        assertEquals(680, ReaderLayout.readingColumnMaxDp(isWide = false))
        assertEquals(820, ReaderLayout.readingColumnMaxDp(isWide = true))
        assertEquals(22, ReaderLayout.horizontalPaddingDp(isWide = false))
        assertEquals(36, ReaderLayout.horizontalPaddingDp(isWide = true))
        assertEquals(380, ReaderLayout.sidePanelMaxWidthDp(isWide = true))
        assertEquals(0, ReaderLayout.sidePanelMaxWidthDp(isWide = false))
        assertEquals(220, ReaderLayout.inlineSettingsMaxHeightDp(320))
        assertEquals(330, ReaderLayout.inlineSettingsMaxHeightDp(600))
        assertEquals(360, ReaderLayout.inlineSettingsMaxHeightDp(900))
        assertEquals(280, ReaderLayout.sidePanelMaxHeightDp(320))
        assertEquals(432, ReaderLayout.sidePanelMaxHeightDp(600))
        assertEquals(560, ReaderLayout.sidePanelMaxHeightDp(900))
    }

    // ------------------------------------------------------------ import helpers

    @Test
    fun importProgressFractionsNormalizeAndRejectUnknownTotals() {
        assertEquals(0.5f, ReaderImportBridge.progressFraction(50, 100))
        assertEquals(0f, ReaderImportBridge.progressFraction(0, 100))
        assertEquals(1f, ReaderImportBridge.progressFraction(120, 100))
        assertNull(ReaderImportBridge.progressFraction(25, -1))
        assertNull(ReaderImportBridge.progressFraction(25, 0))
    }

    @Test
    fun importCancellationAndFailureHelpers() {
        val meta = BookMeta(
            id = "book-1",
            title = "Huge Manga",
            format = BookFormat.ARCHIVE,
            sourcePath = "/books/huge.cbz",
            pageCount = 1200,
        )
        val cancelled = Result.failure<BookMeta>(ImportCancelledException())
        assertTrue(ReaderImportBridge.isCancelled(cancelled))
        assertFalse(ReaderImportBridge.isCancelled(Result.success(meta)))
        assertFalse(ReaderImportBridge.isCancelled(Result.failure(IOException("disk full"))))

        val failure = Result.failure<BookMeta>(IOException("disk full"))
        assertEquals("disk full", ReaderImportBridge.failureReason(failure))
        assertNull(ReaderImportBridge.failureReason(Result.success(meta)))
        assertNull(ReaderImportBridge.failureReason(Result.failure(IOException())))
        val longReason = "x".repeat(200)
        val reason = ReaderImportBridge.failureReason(Result.failure(IOException(longReason)))
        assertEquals(140, reason?.length)
    }
}
