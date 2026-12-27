package com.huabi.lens.ui.reader

import com.huabi.lens.language.TokenSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderOcrTest {

    private fun samplePage(): ReaderOcrPage {
        val raw = RawOcrLine(text = "日本語", left = 20f, top = 20f, right = 120f, bottom = 60f)
        val tokens = listOf(
            TokenSpan("日", "日", "にち"),
            TokenSpan("本", "本", "ほん"),
            TokenSpan("語", "語", "ご"),
        )
        return ReaderOcrLayer.buildPage(
            pageIndex = 0,
            imageWidth = 200,
            imageHeight = 100,
            rawLines = listOf(raw),
            tokensByLine = listOf(tokens),
            engineLabel = "test",
        )
    }

    @Test
    fun ocrTextLayerIsOffByDefaultInSettingsAndCodec() {
        assertFalse(ReaderSettings().ocrTextLayerEnabled)
        val encoded = ReaderSettingsCodec.encode(ReaderSettings())
        assertTrue(encoded.contains("ocr=0"))
        assertFalse(ReaderSettingsCodec.decode(encoded).ocrTextLayerEnabled)
        assertFalse(ReaderSettingsCodec.decode(null).ocrTextLayerEnabled)

        val on = ReaderSettings(ocrTextLayerEnabled = true)
        val encodedOn = ReaderSettingsCodec.encode(on)
        assertTrue(encodedOn.contains("ocr=1"))
        assertTrue(ReaderSettingsCodec.decode(encodedOn).ocrTextLayerEnabled)
        assertFalse(ReaderSettingsCodec.decode("v=1;ocr=garbage").ocrTextLayerEnabled)
    }

    @Test
    fun policyGatesAllOcrWorkWhenDisabled() {
        assertFalse(ReaderOcrPolicy.shouldRun(enabled = false, pageReady = true, cached = false))
        assertFalse(ReaderOcrPolicy.shouldRun(enabled = false, pageReady = false, cached = false))
        assertTrue(ReaderOcrPolicy.shouldRun(enabled = true, pageReady = true, cached = false))
        assertFalse(ReaderOcrPolicy.shouldRun(enabled = true, pageReady = false, cached = false))
        assertFalse(ReaderOcrPolicy.shouldRun(enabled = true, pageReady = true, cached = true))

        val page = samplePage()
        assertFalse(ReaderOcrPolicy.shouldShowOverlay(enabled = false, page = page))
        assertFalse(ReaderOcrPolicy.shouldShowOverlay(enabled = true, page = null))
        assertFalse(
            ReaderOcrPolicy.shouldShowOverlay(
                enabled = true,
                page = ReaderOcrPage(0, 200, 100, emptyList()),
            ),
        )
        assertTrue(ReaderOcrPolicy.shouldShowOverlay(enabled = true, page = page))
    }

    @Test
    fun buildPageSplitsHorizontalLineIntoWordBoxes() {
        val raw = RawOcrLine(text = " 私は食べる ", left = 10f, top = 20f, right = 110f, bottom = 40f)
        val tokens = listOf(
            TokenSpan("私", "私", "わたし"),
            TokenSpan("は", "は", "は"),
            TokenSpan("食べる", "食べる", "たべる"),
        )
        val page = ReaderOcrLayer.buildPage(
            pageIndex = 3,
            imageWidth = 200,
            imageHeight = 100,
            rawLines = listOf(raw),
            tokensByLine = listOf(tokens),
        )
        assertEquals(3, page.pageIndex)
        assertEquals(200, page.imageWidth)
        assertEquals(100, page.imageHeight)
        assertFalse(page.isEmpty)
        assertEquals(1, page.lines.size)
        val line = page.lines.first()
        assertEquals("私は食べる", line.text)
        assertFalse(line.vertical)
        assertEquals(3, line.words.size)
        assertEquals(3, page.wordCount)

        // 5 chars across x=10..110: widths 20, 20, 60.
        assertEquals(10f, line.words[0].rect.left, 0.01f)
        assertEquals(30f, line.words[0].rect.right, 0.01f)
        assertEquals(30f, line.words[1].rect.left, 0.01f)
        assertEquals(50f, line.words[1].rect.right, 0.01f)
        assertEquals(50f, line.words[2].rect.left, 0.01f)
        assertEquals(110f, line.words[2].rect.right, 0.01f)
        for (word in line.words) {
            assertEquals(20f, word.rect.top, 0.01f)
            assertEquals(40f, word.rect.bottom, 0.01f)
        }
        assertEquals("私", line.words[0].lookupForm)
        assertEquals("わたし", line.words[0].reading)
        assertEquals("食べる", line.words[2].text)
        assertEquals("たべる", line.words[2].reading)
    }

    @Test
    fun buildPageSplitsVerticalLineAlongY() {
        val raw = RawOcrLine(
            text = "日本語",
            left = 0f,
            top = 0f,
            right = 20f,
            bottom = 90f,
            vertical = true,
        )
        val tokens = listOf(
            TokenSpan("日本", "日本", "にほん"),
            TokenSpan("語", "語", "ご"),
        )
        val page = ReaderOcrLayer.buildPage(0, 100, 100, listOf(raw), listOf(tokens))
        val line = page.lines.single()
        assertTrue(line.vertical)
        assertEquals(2, line.words.size)
        assertEquals(0f, line.words[0].rect.top, 0.01f)
        assertEquals(60f, line.words[0].rect.bottom, 0.01f)
        assertEquals(60f, line.words[1].rect.top, 0.01f)
        assertEquals(90f, line.words[1].rect.bottom, 0.01f)
        for (word in line.words) {
            assertEquals(0f, word.rect.left, 0.01f)
            assertEquals(20f, word.rect.right, 0.01f)
        }
    }

    @Test
    fun buildPageClampsRectsSkipsBlankLinesAndFallsBackToWholeLine() {
        val rawLines = listOf(
            RawOcrLine(text = "   ", left = 0f, top = 0f, right = 10f, bottom = 10f),
            RawOcrLine(text = " 空白なし ", left = -10f, top = 5f, right = 50f, bottom = 20f),
            RawOcrLine(text = "zero", left = 30f, top = 30f, right = 30f, bottom = 40f),
        )
        val page = ReaderOcrLayer.buildPage(1, 100, 50, rawLines, emptyList())
        assertEquals(1, page.lines.size)
        val line = page.lines.single()
        assertEquals("空白なし", line.text)
        assertEquals(1, line.words.size)
        val word = line.words.single()
        assertEquals("空白なし", word.text)
        assertEquals("空白なし", word.lookupForm)
        assertEquals("", word.reading)
        assertEquals(0f, word.rect.left, 0.01f)
        assertEquals(50f, word.rect.right, 0.01f)
        assertEquals(5f, word.rect.top, 0.01f)
        assertEquals(20f, word.rect.bottom, 0.01f)

        assertTrue(ReaderOcrLayer.buildPage(0, 0, 100, rawLines).isEmpty)
        assertTrue(ReaderOcrLayer.buildPage(0, 100, 100, emptyList()).isEmpty)
    }

    @Test
    fun wordBoxConvertsToLookupSpan() {
        val page = samplePage()
        val box = page.lines.single().words[1]
        val span = box.asReaderWordSpan()
        assertEquals("本", span.surface)
        assertEquals("本", span.lookupForm)
        assertEquals("ほん", span.reading)
        assertEquals(0, span.start)
        assertEquals(1, span.endExclusive)
        assertEquals(box.token, span.token)
    }

    @Test
    fun ocrCacheKeysByBookAndPageEvictsLruAndInvalidatesPerBook() {
        val cache = ReaderOcrCache(capacity = 2)
        val pageA0 = samplePage().copy(pageIndex = 0)
        val pageA1 = samplePage().copy(pageIndex = 1)
        val pageB0 = samplePage().copy(pageIndex = 0)
        cache.put("book-a", 0, pageA0)
        cache.put("book-a", 1, pageA1)
        assertEquals(pageA0, cache.get("book-a", 0))
        // Touch a0 so a1 is now least-recently-used; adding b0 evicts a1.
        cache.put("book-b", 0, pageB0)
        assertEquals(2, cache.size())
        assertNull(cache.get("book-a", 1))
        assertNotNull(cache.get("book-a", 0))
        assertNotNull(cache.get("book-b", 0))
        assertEquals(listOf(0), cache.cachedPageIndices("book-a"))
        assertEquals(listOf(0), cache.cachedPageIndices("book-b"))

        cache.invalidateBook("book-a")
        assertNull(cache.get("book-a", 0))
        assertNotNull(cache.get("book-b", 0))
        assertEquals(1, cache.size())
        cache.clear()
        assertEquals(0, cache.size())
    }

    @Test
    fun fittedImageRectCentersAndPreservesAspect() {
        val wide = ReaderOcrGeometry.fittedImageRect(500f, 400f, 1000f, 500f)
        assertEquals(0f, wide.left, 0.01f)
        assertEquals(500f, wide.right, 0.01f)
        assertEquals(75f, wide.top, 0.01f)
        assertEquals(325f, wide.bottom, 0.01f)

        val tall = ReaderOcrGeometry.fittedImageRect(500f, 400f, 500f, 1000f)
        assertEquals(150f, tall.left, 0.01f)
        assertEquals(350f, tall.right, 0.01f)
        assertEquals(0f, tall.top, 0.01f)
        assertEquals(400f, tall.bottom, 0.01f)

        val invalid = ReaderOcrGeometry.fittedImageRect(0f, 400f, 500f, 1000f)
        assertEquals(0f, invalid.width, 0.01f)
        assertEquals(0f, invalid.height, 0.01f)
    }

    @Test
    fun imageRectMapsToSlotAndBack() {
        val fitted = ReaderOcrGeometry.fittedImageRect(500f, 400f, 1000f, 500f)
        val slotRect = ReaderOcrGeometry.imageRectToSlot(
            imageRect = ReaderOcrRect(500f, 250f, 1000f, 500f),
            fitted = fitted,
            imageWidth = 1000f,
            imageHeight = 500f,
        )
        assertEquals(250f, slotRect.left, 0.01f)
        assertEquals(200f, slotRect.top, 0.01f)
        assertEquals(500f, slotRect.right, 0.01f)
        assertEquals(325f, slotRect.bottom, 0.01f)

        val mapped = ReaderOcrGeometry.slotPointToImage(
            localX = 375f,
            localY = 262.5f,
            fitted = fitted,
            imageWidth = 1000f,
            imageHeight = 500f,
        )
        assertNotNull(mapped)
        assertEquals(750f, mapped!!.first, 0.01f)
        assertEquals(375f, mapped.second, 0.01f)

        assertNull(
            ReaderOcrGeometry.slotPointToImage(10f, 10f, fitted, 1000f, 500f),
        )
        assertNull(
            ReaderOcrGeometry.slotPointToImage(0f, 0f, ReaderViewRect(0f, 0f, 0f, 0f), 100f, 100f),
        )
    }

    @Test
    fun viewTransformMapsZoomPanAndSpreadSlots() {
        // Zoomed 2x around center with pan offset: inverse maps back to pre-zoom coords.
        val hit = ReaderOcrGeometry.viewPointToSlot(
            viewX = 750f,
            viewY = 160f,
            containerWidth = 1000f,
            containerHeight = 800f,
            slots = 1,
            totalScale = 2f,
            offsetX = 50f,
            offsetY = -40f,
        )
        assertNotNull(hit)
        assertEquals(0, hit!!.slotIndex)
        assertEquals(600f, hit.localX, 0.01f)
        assertEquals(300f, hit.localY, 0.01f)

        // Outside the transformed row returns null.
        assertNull(
            ReaderOcrGeometry.viewPointToSlot(
                viewX = -2000f,
                viewY = 100f,
                containerWidth = 1000f,
                containerHeight = 800f,
                slots = 1,
                totalScale = 2f,
                offsetX = 0f,
                offsetY = 0f,
            ),
        )

        // Spread: x=1200 in a 1600-wide container falls into the right slot.
        val spreadHit = ReaderOcrGeometry.viewPointToSlot(
            viewX = 1200f,
            viewY = 500f,
            containerWidth = 1600f,
            containerHeight = 1000f,
            slots = 2,
            totalScale = 1f,
            offsetX = 0f,
            offsetY = 0f,
        )
        assertNotNull(spreadHit)
        assertEquals(1, spreadHit!!.slotIndex)
        assertEquals(400f, spreadHit.localX, 0.01f)
        assertEquals(500f, spreadHit.localY, 0.01f)
    }

    @Test
    fun hitTestFindsWordSmallerBoxAndRespectsZoomAndSlots() {
        val page = samplePage()
        val line = page.lines.single()
        assertEquals("日", ReaderOcrGeometry.hitTestWord(page, 25f, 30f)?.text)
        assertEquals("本", ReaderOcrGeometry.hitTestWord(page, 55f, 30f)?.text)
        assertEquals("語", ReaderOcrGeometry.hitTestWord(page, 115f, 59f)?.text)
        assertNull(ReaderOcrGeometry.hitTestWord(page, 5f, 30f))
        assertNull(ReaderOcrGeometry.hitTestWord(page, 60f, 80f))

        // Single slot, 500x400 container: fitted rect is x 50..450, y 100..300.
        // Image point (35, 40) lands at slot point (120, 180); hit word 日.
        assertEquals(
            "日",
            ReaderOcrGeometry.hitTestPageAtView(
                page = page,
                viewX = 120f,
                viewY = 180f,
                containerWidth = 500f,
                containerHeight = 400f,
                slots = 1,
                slotIndex = 0,
                totalScale = 1f,
                offsetX = 0f,
                offsetY = 0f,
            )?.text,
        )
        assertNull(
            ReaderOcrGeometry.hitTestPageAtView(
                page = page,
                viewX = 120f,
                viewY = 180f,
                containerWidth = 500f,
                containerHeight = 400f,
                slots = 1,
                slotIndex = 1,
                totalScale = 1f,
                offsetX = 0f,
                offsetY = 0f,
            ),
        )

        // Same pre-zoom point viewed at 2x zoom with pan (30, -20):
        // viewX = 250 + 2*(120-250) + 30 = 20; viewY = 200 + 2*(180-200) - 20 = 140.
        assertEquals(
            "日",
            ReaderOcrGeometry.hitTestPageAtView(
                page = page,
                viewX = 20f,
                viewY = 140f,
                containerWidth = 500f,
                containerHeight = 400f,
                slots = 1,
                slotIndex = 0,
                totalScale = 2f,
                offsetX = 30f,
                offsetY = -20f,
            )?.text,
        )

        // Spread: container 1000x400, two 500-wide slots; fitted rect x 50..450.
        // Choose image point x=100 (word 語), y=40 → slot local (250, 180);
        // right slot pre-zoom point is (500 + 250, 180) = (750, 180).
        assertEquals(
            "語",
            ReaderOcrGeometry.hitTestPageAtView(
                page = page,
                viewX = 750f,
                viewY = 180f,
                containerWidth = 1000f,
                containerHeight = 400f,
                slots = 2,
                slotIndex = 1,
                totalScale = 1f,
                offsetX = 0f,
                offsetY = 0f,
            )?.text,
        )

        // Hit test scales with zoom: same pre-zoom point under 1.5x and offset.
        val preX = 750f
        val preY = 180f
        val viewX = 500f + 1.5f * (preX - 500f) + 10f
        val viewY = 200f + 1.5f * (preY - 200f) - 25f
        assertEquals(
            "語",
            ReaderOcrGeometry.hitTestPageAtView(
                page = page,
                viewX = viewX,
                viewY = viewY,
                containerWidth = 1000f,
                containerHeight = 400f,
                slots = 2,
                slotIndex = 1,
                totalScale = 1.5f,
                offsetX = 10f,
                offsetY = -25f,
            )?.text,
        )
    }
}
