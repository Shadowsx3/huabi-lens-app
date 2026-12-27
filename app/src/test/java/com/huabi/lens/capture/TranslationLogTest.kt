package com.huabi.lens.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure rules of the optional Translation Log overlay: dedupe, ordering,
 *  formatting, bounded growth and area codec/clamping. */
class TranslationLogTest {

    @Test fun `repeated OCR line is appended once`() {
        val book = TranslationLogBook()
        val first = book.addDetected("こんにちは")
        val dup = book.addDetected("  こんにちは  ")
        val spaced = book.addDetected("こんにちは\u3000世界")
        assertNotNull(first)
        assertNull(dup)
        assertNotNull(spaced)
        assertEquals(2, book.size())
    }

    @Test fun `blank lines are ignored`() {
        val book = TranslationLogBook()
        assertNull(book.addDetected(""))
        assertNull(book.addDetected("  \n  "))
        assertEquals(0, book.size())
    }

    @Test fun `entries keep detection order and fill translations in place`() {
        val book = TranslationLogBook()
        val a = book.addDetected("第一")!!
        val b = book.addDetected("第二")!!
        assertTrue(a.pending)
        val filled = book.complete(a.id, "first")
        assertEquals("first", filled?.translation)
        assertFalse(filled!!.pending)
        assertEquals(listOf("第一", "第二"), book.snapshot().map { it.source })
        // b is still pending while a is translated
        assertTrue(book.snapshot()[1].pending)
        book.complete(b.id, "second")
        assertEquals(listOf("first", "second"), book.snapshot().map { it.translation })
    }

    @Test fun `blank or failed translation marks entry not pending`() {
        val book = TranslationLogBook()
        val a = book.addDetected("失敗")!!
        val failed = book.complete(a.id, null, failed = true)!!
        assertTrue(failed.failed)
        assertFalse(failed.pending)
        assertNull(failed.translation)

        val b = book.addDetected("空")!!
        val blank = book.complete(b.id, "   ")!!
        assertFalse(blank.pending)
        assertTrue(blank.failed)
    }

    @Test fun `completing an id removed by clear is ignored`() {
        val book = TranslationLogBook()
        val a = book.addDetected("消す")!!
        book.clear()
        assertNull(book.complete(a.id, "gone"))
        assertEquals(0, book.size())
    }

    @Test fun `log is bounded and drops oldest entries first`() {
        val book = TranslationLogBook(maxEntries = 3)
        listOf("一", "二", "三", "四").forEach { book.addDetected(it) }
        assertEquals(listOf("二", "三", "四"), book.snapshot().map { it.source })
    }

    @Test fun `format shows source and translation or placeholder`() {
        val pending = TranslationLogEntry(1, "原文")
        val done = TranslationLogEntry(2, "原文", "translation")
        val failed = TranslationLogEntry(3, "原文", null, failed = true)
        assertEquals("原文\n...", TranslationLogPolicy.formatEntry(pending))
        assertEquals("原文\ntranslation", TranslationLogPolicy.formatEntry(done))
        assertEquals("原文\n(no translation)", TranslationLogPolicy.formatEntry(failed))
        assertEquals("a\nb\n\nc\nd", TranslationLogPolicy.formatLog(listOf(
            TranslationLogEntry(1, "a", "b"), TranslationLogEntry(2, "c", "d"),
        )))
    }

    @Test fun `long text is clipped without breaking surrogate-free CJK`() {
        val long = "あ".repeat(TranslationLogPolicy.MAX_SOURCE_CHARS + 20)
        val formatted = TranslationLogPolicy.formatEntry(TranslationLogEntry(1, long, "x"))
        val sourceLine = formatted.substringBefore("\n")
        assertTrue(sourceLine.length <= TranslationLogPolicy.MAX_SOURCE_CHARS)
        assertTrue(sourceLine.endsWith("\u2026"))
    }

    @Test fun `area codec round-trips and defaults on missing or malformed input`() {
        assertNull(TranslationLogArea.decode(null))
        assertNull(TranslationLogArea.decode("1,2,3"))
        assertNull(TranslationLogArea.decode("a,b,c,d"))
        val a = TranslationLogArea(0.1f, 0.2f, 0.5f, 0.7f)
        assertEquals(a, TranslationLogArea.decode(a.encode()))
        assertEquals(TranslationLogArea.DEFAULT, TranslationLogArea.decode("  ") ?: TranslationLogArea.DEFAULT)
    }

    @Test fun `latest 40 clean entries only`() {
        val book = TranslationLogBook()
        for (i in 1..50) {
            assertNull(book.addDetected("$i:00"))
            assertNotNull(book.addDetected("Line $i"))
        }
        assertEquals("noise never consumes the 40-row budget", TranslationLogPolicy.MAX_ENTRIES, book.size())
        val snap = book.snapshot()
        assertEquals("Line 11", snap.first().source)
        assertEquals("Line 50", snap.last().source)
    }

    @Test fun `discard removes a pending or failed row and ignores late completion`() {
        val book = TranslationLogBook()
        val a = book.addDetected("失敗")!!
        assertTrue(book.discard(a.id))
        assertNull(book.complete(a.id, "late translation"))
        assertFalse(book.discard(a.id))
        assertEquals(0, book.size())
    }

    @Test fun `noise gate drops lines without letters, symbol rows and very short noise`() {
        val book = TranslationLogBook()
        assertNull(book.addDetected("12345"))
        assertNull(book.addDetected("12:41"))
        assertNull(book.addDetected("？？？"))
        assertNull(book.addDetected("... !!! ---"))
        assertNull(book.addDetected("A"))
        assertNull(book.addDetected("x"))
        assertNull(book.addDetected("あ"))
        assertNull(book.addDetected("ア"))
        assertEquals(0, book.size())

        assertNotNull(book.addDetected("こんにちは"))
        assertNotNull("a single CJK ideograph is meaningful", book.addDetected("空"))
        assertEquals(2, book.size())
    }

    @Test fun `duplicates fold punctuation, width and spacing but keep distinct lines`() {
        val book = TranslationLogBook()
        assertNotNull(book.addDetected("こんにちは。"))
        assertNull(book.addDetected("こんにちは"))
        assertNull(book.addDetected(" こんにちは "))
        assertNotNull(book.addDetected("こんにちは、世界"))
        assertNotNull(book.addDetected("第一"))
        assertNotNull(book.addDetected("第二"))
        assertNotNull(book.addDetected("ハロー"))
        assertNull("half-width katakana folds to the same identity", book.addDetected("ﾊﾛｰ"))
        assertEquals(5, book.size())
    }

    @Test fun `redundant or failed translation pairs are skipped`() {
        assertTrue(TranslationLogPolicy.isRedundantTranslation("こんにちは", null))
        assertTrue(TranslationLogPolicy.isRedundantTranslation("こんにちは", "   "))
        assertTrue(TranslationLogPolicy.isRedundantTranslation("こんにちは", "こんにちは"))
        assertTrue(TranslationLogPolicy.isRedundantTranslation("こんにちは。", "こんにちは"))
        assertFalse(TranslationLogPolicy.isRedundantTranslation("こんにちは", "Hello"))
        assertFalse(TranslationLogPolicy.isRedundantTranslation("第一", "First"))
        assertTrue(TranslationLogPolicy.isLoggablePair("こんにちは", "Hello"))
        assertFalse(TranslationLogPolicy.isLoggablePair("123", "123"))
        assertFalse(TranslationLogPolicy.isLoggablePair("こんにちは", "こんにちは"))
    }

    @Test fun `window policy splits a touchable header and a touch-through body`() {
        val area = TranslationLogArea(0.05f, 0.55f, 0.95f, 0.93f)
        val px = area.toPixels(1000, 2000, 200, 360)
        val layout = TranslationLogWindowPolicy.layout(
            area, displayWidth = 1000, displayHeight = 2000, density = 3f,
            collapsed = false, minWidthPx = 200, minAreaHeightPx = 360,
        )
        assertEquals(px[0], layout.header.left)
        assertEquals(px[1], layout.header.top)
        assertEquals(px[2], layout.header.width)
        assertEquals(48 * 3, layout.header.height)
        val body = layout.body
        assertNotNull(body)
        assertEquals(layout.header.left, body!!.left)
        assertEquals(layout.header.right, body.right)
        assertEquals(layout.header.bottom, body.top)
        assertEquals(px[1] + px[3], body.bottom)
        assertTrue("header strip is the touch target", TranslationLogWindowPolicy.isTouchable(TranslationLogWindowKind.HEADER))
        assertFalse("body lets touches through to the game", TranslationLogWindowPolicy.isTouchable(TranslationLogWindowKind.BODY))
    }

    @Test fun `collapsed window policy exposes only the compact header strip`() {
        val area = TranslationLogArea(0.05f, 0.55f, 0.95f, 0.93f)
        val expanded = TranslationLogWindowPolicy.layout(
            area, 1000, 2000, density = 3f, collapsed = false, minWidthPx = 200, minAreaHeightPx = 360,
        )
        val collapsed = TranslationLogWindowPolicy.layout(
            area, 1000, 2000, density = 3f, collapsed = true, minWidthPx = 200, minAreaHeightPx = 360,
        )
        assertNull("no body window while collapsed", collapsed.body)
        assertEquals(expanded.header, collapsed.header)
    }

    @Test fun `area is clamped into display with minimum span`() {
        val inverted = TranslationLogArea(0.9f, 0.8f, 0.1f, 0.2f).clamped()
        assertTrue(inverted.left <= inverted.right)
        assertTrue(inverted.top <= inverted.bottom)
        assertTrue(inverted.right - inverted.left >= TranslationLogArea.MIN_SPAN - 1e-4f)
        assertTrue(inverted.bottom - inverted.top >= TranslationLogArea.MIN_SPAN - 1e-4f)

        val tiny = TranslationLogArea(0.5f, 0.5f, 0.5f, 0.5f).clamped()
        assertTrue(tiny.right - tiny.left >= TranslationLogArea.MIN_SPAN - 1e-4f)
        assertTrue(tiny.bottom - tiny.top >= TranslationLogArea.MIN_SPAN - 1e-4f)
        assertTrue(tiny.right <= 1f && tiny.bottom <= 1f)
    }

    @Test fun `area pixels respect minimum readable size and stay inside screen`() {
        val tiny = TranslationLogArea(0.98f, 0.98f, 0.99f, 0.99f)
        val px = tiny.toPixels(1000, 2000, minWidthPx = 200, minHeightPx = 120)
        assertTrue(px[2] >= 200)
        assertTrue(px[3] >= 120)
        assertTrue(px[0] in 0..800)
        assertTrue(px[1] in 0..1880)
        assertEquals(1000, px[0] + px[2])
        assertEquals(2000, px[1] + px[3])

        val normal = TranslationLogArea(0.05f, 0.5f, 0.95f, 0.9f)
            .toPixels(1000, 2000, 100, 100)
        assertEquals(50, normal[0])
        assertEquals(1000, normal[1])
        assertEquals(900, normal[2])
        assertEquals(800, normal[3])
    }
}
