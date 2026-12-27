package com.huabi.lens.ui.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReaderPdfLayoutTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun settingsCodecRoundTripsPdfLayoutAndDefaultsToPaged() {
        assertEquals(ReaderPdfLayout.PAGED, ReaderSettingsCodec.decode(null).pdfLayout)
        val scroll = ReaderSettings(pdfLayout = ReaderPdfLayout.SCROLL)
        val encoded = ReaderSettingsCodec.encode(scroll)
        assertTrue(encoded.contains("pdflayout=SCROLL"))
        val decoded = ReaderSettingsCodec.decode(encoded)
        assertEquals(ReaderPdfLayout.SCROLL, decoded.pdfLayout)
        assertEquals(ReaderPdfLayout.PAGED, ReaderSettingsCodec.decode("v=1;pdflayout=garbage").pdfLayout)
        assertEquals(ReaderPdfLayout.PAGED, ReaderSettingsCodec.decode(encoded.replace("SCROLL", "PAGED")).pdfLayout)
    }

    @Test
    fun positionCodecRoundTripsAndClampsFraction() {
        val pos = ReaderBookPosition(page = 12, fraction = 0.4375f, layout = ReaderPdfLayout.SCROLL, updatedAt = 123L)
        val decoded = ReaderPositionCodec.decode(ReaderPositionCodec.encode(pos))
        assertEquals(pos, decoded)
        val high = ReaderPositionCodec.decode("v=1;page=4;f=9;mode=SCROLL;at=5")
        assertEquals(1f, high!!.fraction, 1e-6f)
        val low = ReaderPositionCodec.decode("v=1;page=4;f=-3;mode=PAGED")
        assertEquals(0f, low!!.fraction, 1e-6f)
        assertNull(ReaderPositionCodec.decode("v=1;f=0.5"))
        assertNull(ReaderPositionCodec.decode("garbage"))
        assertNull(ReaderPositionCodec.decode(null))
        assertEquals(ReaderPdfLayout.PAGED, ReaderPositionCodec.decode("page=2")!!.layout)
    }

    @Test
    fun prefsStoreExactPositionPerBook() {
        val prefs = ReaderPrefs(ctx)
        prefs.clearPosition("book-a")
        prefs.clearPosition("book-b")
        assertNull(prefs.loadPosition("book-a"))
        prefs.savePosition("book-a", 7, 0.62f, ReaderPdfLayout.SCROLL, atMs = 55L)
        prefs.savePosition("book-b", 2, 0f, ReaderPdfLayout.PAGED, atMs = 66L)
        val a = prefs.loadPosition("book-a")!!
        assertEquals(7, a.page)
        assertEquals(0.62f, a.fraction, 1e-6f)
        assertEquals(ReaderPdfLayout.SCROLL, a.layout)
        assertEquals(55L, a.updatedAt)
        val b = prefs.loadPosition("book-b")!!
        assertEquals(2, b.page)
        assertEquals(ReaderPdfLayout.PAGED, b.layout)
        // Updating the same book replaces the position immediately, which is
        // what makes a quick close/reopen land on the latest page.
        prefs.savePosition("book-a", 9, 0.1f, ReaderPdfLayout.SCROLL, atMs = 77L)
        assertEquals(9, prefs.loadPosition("book-a")!!.page)
        assertEquals(0.1f, prefs.loadPosition("book-a")!!.fraction, 1e-6f)
        prefs.clearPosition("book-a")
        assertNull(prefs.loadPosition("book-a"))
        assertEquals(2, prefs.loadPosition("book-b")!!.page)
    }

    @Test
    fun livePositionHolderDefaultsAndMutates() {
        val p = ReaderLivePosition()
        assertEquals(0, p.page)
        assertEquals(0f, p.fraction, 0f)
        p.page = 5
        p.fraction = 0.25f
        assertEquals(5, p.page)
        assertEquals(0.25f, p.fraction, 0f)
    }
    @Test
    fun pdfScrollAnchorUsesTopVisiblePageAndExactFraction() {
        // Page 4 has a visible sliver at top, so it is the top anchor and its
        // fraction says how much of it has scrolled off.
        val items = listOf(
            PdfScrollItem(index = 4, offset = -950, size = 1000),
            PdfScrollItem(index = 5, offset = 60, size = 1000),
            PdfScrollItem(index = 6, offset = 1070, size = 1000),
        )
        val anchor = ReaderPdfScrollMath.anchor(items, viewportHeight = 1080)!!
        assertEquals(4, anchor.first)
        assertEquals(0.95f, anchor.second, 1e-6f)
        // Once page 4 has fully left, page 5 is the anchor with a 40% scroll.
        val partial = listOf(
            PdfScrollItem(index = 5, offset = -400, size = 1000),
            PdfScrollItem(index = 6, offset = 610, size = 1000),
        )
        assertEquals(5 to 0.4f, ReaderPdfScrollMath.anchor(partial, viewportHeight = 1080))
        // First page sitting below the top padding has fraction 0.
        val first = listOf(PdfScrollItem(index = 0, offset = 120, size = 1000))
        assertEquals(0 to 0f, ReaderPdfScrollMath.anchor(first, viewportHeight = 1080))
        // Off-screen / zero-sized entries are ignored.
        assertNull(ReaderPdfScrollMath.anchor(emptyList(), 1080))
        assertNull(ReaderPdfScrollMath.anchor(listOf(PdfScrollItem(1, 0, 0)), 1080))
        assertNull(ReaderPdfScrollMath.anchor(listOf(PdfScrollItem(1, -1000, 500)), 1080))
    }

    @Test
    fun mangaDefaultsOcrScanOnUnlessExplicitlyDisabled() {
        val globalOff = ReaderSettings(ocrTextLayerEnabled = false)
        assertTrue(
            ReaderSettingsDefaults.forBook(stored = null, global = globalOff, isMangaBook = true)
                .ocrTextLayerEnabled,
        )
        assertFalse(
            ReaderSettingsDefaults.forBook(stored = null, global = globalOff, isMangaBook = false)
                .ocrTextLayerEnabled,
        )
        // Legacy manga settings saved before the OCR marker migrate to on.
        val legacy = ReaderSettings(ocrTextLayerEnabled = false, ocrPreferenceSet = false)
        assertTrue(
            ReaderSettingsDefaults.forBook(stored = legacy, global = globalOff, isMangaBook = true)
                .ocrTextLayerEnabled,
        )
        // Explicit Off stays Off.
        val explicitOff = ReaderSettings(ocrTextLayerEnabled = false, ocrPreferenceSet = true)
        assertFalse(
            ReaderSettingsDefaults.forBook(stored = explicitOff, global = globalOff, isMangaBook = true)
                .ocrTextLayerEnabled,
        )
        // Explicit On persists for non-manga too.
        val explicitOn = ReaderSettings(ocrTextLayerEnabled = true, ocrPreferenceSet = true)
        assertTrue(
            ReaderSettingsDefaults.forBook(stored = explicitOn, global = globalOff, isMangaBook = false)
                .ocrTextLayerEnabled,
        )
    }

}
