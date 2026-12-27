package com.huabi.lens.ui.reading

import android.graphics.Rect
import com.huabi.lens.OcrManager
import com.huabi.lens.OneShotOverlayData
import com.huabi.lens.fillOneShotOverlayData
import com.huabi.lens.language.TextOrientation
import com.huabi.lens.ui.TextBox
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Pure ordering, splitting/joining, identity/blank filtering and translation
 * alignment rules of the OCR line reading builder. Robolectric only supplies
 * [Rect] (legacy graphics; nothing is drawn).
 */
@RunWith(RobolectricTestRunner::class)
class OcrLineReadingBuilderTest {

    private fun lineBox(
        text: String,
        bounds: Rect,
        textStart: Int = 0,
    ) = OcrManager.LineBox(
        text = text,
        bounds = bounds,
        groupIndex = 0,
        textStart = textStart,
    )

    private fun group(
        text: String,
        bounds: Rect,
        orientation: TextOrientation = TextOrientation.HORIZONTAL,
        lines: List<OcrManager.LineBox> = emptyList(),
    ) = OcrManager.OcrGroup(
        text = text,
        bounds = bounds,
        orientation = orientation,
        lines = lines,
    )

    @Test
    fun `groups and lines stay in reading order with stable identities`() = runBlocking {
        val first = group(
            text = "FirstSecond",
            bounds = Rect(0, 0, 200, 80),
            lines = listOf(
                lineBox("First", Rect(10, 0, 100, 20)),
                lineBox("Second", Rect(10, 30, 100, 50)),
            ),
        )
        val second = group(
            text = "Third",
            bounds = Rect(0, 90, 200, 120),
            lines = listOf(lineBox("Third", Rect(10, 90, 100, 110))),
        )

        val doc = OcrLineReadingBuilder.buildFromGroups(listOf(first, second))

        assertEquals(listOf("g0", "g1"), doc.groups.map { it.id })
        assertEquals(listOf(0, 1), doc.groups.map { it.groupIndex })
        assertEquals(listOf("First", "Second", "Third"), doc.lines.map { it.text })
        assertEquals(listOf("g0-l0", "g0-l1", "g1-l0"), doc.lines.map { it.id })
        assertEquals(listOf(0, 0, 1), doc.lines.map { it.groupIndex })
        assertEquals(listOf(0, 1, 0), doc.lines.map { it.lineIndex })
        assertEquals("FirstSecond", doc.groups[0].sourceText)
        assertFalse(doc.isEmpty)
        assertFalse(doc.hasTranslations)
        assertFalse(doc.hasReadings)
    }

    @Test
    fun `horizontal lines sort top to bottom and same-row fragments join left to right`() = runBlocking {
        val group = group(
            text = "world below Hello",
            bounds = Rect(0, 0, 200, 80),
            lines = listOf(
                lineBox("world", Rect(70, 1, 140, 21)),
                lineBox("below", Rect(10, 40, 90, 60)),
                lineBox("Hello", Rect(10, 1, 60, 21)),
            ),
        )

        val doc = OcrLineReadingBuilder.buildFromGroups(listOf(group))

        assertEquals(listOf("Hello world", "below"), doc.lines.map { it.text })
        assertEquals(Rect(10, 1, 140, 21), doc.lines[0].bounds)
        assertEquals(Rect(10, 40, 90, 60), doc.lines[1].bounds)
    }

    @Test
    fun `CJK same-row fragments join without inserting a space`() = runBlocking {
        val group = group(
            text = "今日はいい天気",
            bounds = Rect(0, 0, 200, 30),
            lines = listOf(
                lineBox("今日は", Rect(10, 0, 70, 20)),
                lineBox("いい天気", Rect(75, 0, 160, 20)),
            ),
        )

        val doc = OcrLineReadingBuilder.buildFromGroups(listOf(group))

        assertEquals(listOf("今日はいい天気"), doc.lines.map { it.text })
    }

    @Test
    fun `vertical groups order columns right to left and join fragments top to bottom`() = runBlocking {
        val group = group(
            text = "先頭後",
            bounds = Rect(0, 0, 60, 60),
            orientation = TextOrientation.VERTICAL,
            lines = listOf(
                lineBox("後", Rect(0, 0, 20, 60)),
                lineBox("先", Rect(40, 0, 60, 30)),
                lineBox("頭", Rect(40, 32, 60, 60)),
            ),
        )

        val doc = OcrLineReadingBuilder.buildFromGroups(listOf(group))

        assertEquals(listOf("先頭", "後"), doc.lines.map { it.text })
        assertEquals(TextOrientation.VERTICAL, doc.lines[0].orientation)
        assertEquals(Rect(40, 0, 60, 60), doc.lines[0].bounds)
    }

    @Test
    fun `groups without line boxes split their text on line breaks and drop blanks`() = runBlocking {
        val group = group(
            text = "  第一行 \n\n   \n第二行\n 第三行  ",
            bounds = Rect(0, 0, 100, 80),
        )

        val doc = OcrLineReadingBuilder.buildFromGroups(listOf(group))

        assertEquals(listOf("第一行", "第二行", "第三行"), doc.lines.map { it.text })
        assertTrue(doc.lines.all { it.bounds == null })
        assertEquals(1, doc.groups.size)
    }

    @Test
    fun `a box holding embedded line breaks splits into separate lines`() = runBlocking {
        val group = group(
            text = "Line one\nLine two",
            bounds = Rect(0, 0, 120, 50),
            lines = listOf(lineBox("Line one\nLine two", Rect(0, 0, 120, 50))),
        )

        val doc = OcrLineReadingBuilder.buildFromGroups(listOf(group))

        assertEquals(listOf("Line one", "Line two"), doc.lines.map { it.text })
    }

    @Test
    fun `blank groups and duplicate groups and duplicate boxes are filtered`() = runBlocking {
        val sameBounds = Rect(0, 0, 100, 70)
        val lines = listOf(
            lineBox("同じ", Rect(0, 0, 50, 20)),
            lineBox("同じ", Rect(0, 0, 50, 20)), // exact duplicate box
            lineBox("   ", Rect(0, 25, 50, 35)), // blank line
            lineBox("同じ", Rect(0, 40, 50, 60)), // repeated text elsewhere stays
        )
        val original = group("同じ\n同じ", sameBounds, lines = lines)
        val duplicate = group("同じ\n同じ", Rect(sameBounds))
        val movedCopy = group("同じ\n同じ", Rect(0, 100, 100, 170), lines = lines.map { it.copy(bounds = Rect(it.bounds)) })

        val doc = OcrLineReadingBuilder.buildFromGroups(listOf(original, duplicate, movedCopy))

        // duplicate group dropped, moved copy kept; repeated line with another
        // position kept, duplicate box and blank line dropped.
        assertEquals(listOf("g0", "g2"), doc.groups.map { it.id })
        assertEquals(listOf("同じ", "同じ", "同じ", "同じ"), doc.lines.map { it.text })
        assertEquals(listOf("g0-l0", "g0-l1", "g2-l0", "g2-l1"), doc.lines.map { it.id })
    }

    @Test
    fun `blank-only groups are dropped`() = runBlocking {
        val blank = group("  \n \n ", Rect(0, 0, 100, 20))

        val doc = OcrLineReadingBuilder.buildFromGroups(listOf(blank))

        assertTrue(doc.isEmpty)
        assertTrue(doc.lines.isEmpty())
    }

    @Test
    fun `translations attach to groups after blank translations were dropped from boxes`() = runBlocking {
        val rectA = Rect(0, 0, 100, 20)
        val rectB = Rect(0, 30, 100, 50)
        val rectC = Rect(0, 60, 100, 80)
        val groups = listOf(
            group("A", rectA, lines = listOf(lineBox("A", rectA))),
            group("B", rectB, lines = listOf(lineBox("B", rectB))),
            group("C", rectC, lines = listOf(lineBox("C", rectC))),
        )
        val skeleton = OneShotOverlayData(
            boxes = groups.map { g -> TextBox("", g.bounds, sourceText = g.text) },
            cropLeft = 0, cropTop = 0, screenshotW = 200, screenshotH = 200,
            cropWidth = 200, cropHeight = 200,
            text = groups.map { it.bounds },
            groups = groups,
        )
        val filled = fillOneShotOverlayData(skeleton, listOf("Trans A", "   ", "Trans C"))!!
        assertEquals(2, filled.boxes.size) // blank translation box was dropped

        val doc = OcrLineReadingBuilder.buildFromCapture(filled)
        assertEquals(listOf("Trans A", null, "Trans C"), doc.groups.map { it.translation })
        assertEquals(listOf(true, false, true), doc.groups.map { it.hasTranslation })
        assertTrue(doc.hasTranslations)

        val noTranslations = OcrLineReadingBuilder.buildFromCapture(filled, includeTranslations = false)
        assertEquals(listOf(null, null, null), noTranslations.groups.map { it.translation })
        assertFalse(noTranslations.hasTranslations)
    }

    @Test
    fun `repeated source texts align translations in order by bounds`() = runBlocking {
        val rectA = Rect(0, 0, 100, 20)
        val rectB = Rect(0, 30, 100, 50)
        val groups = listOf(
            group("Same", rectA, lines = listOf(lineBox("Same", rectA))),
            group("Same", rectB, lines = listOf(lineBox("Same", rectB))),
        )
        val boxes = listOf(
            // Deliberately listed out of group order: bounds must win.
            TextBox("Second trans", rectB, sourceText = "Same"),
            TextBox("First trans", rectA, sourceText = "Same"),
        )
        val data = OneShotOverlayData(
            boxes = boxes, cropLeft = 0, cropTop = 0, screenshotW = 200, screenshotH = 200,
            cropWidth = 200, cropHeight = 200, text = listOf(rectA, rectB), groups = groups,
        )

        val doc = OcrLineReadingBuilder.buildFromCapture(data)

        assertEquals(listOf("First trans", "Second trans"), doc.groups.map { it.translation })
    }

    @Test
    fun `capture without groups falls back to box source text and translation`() = runBlocking {
        val data = OneShotOverlayData(
            boxes = listOf(
                TextBox("訳1", Rect(0, 0, 80, 20), sourceText = "原文1"),
                TextBox(" ", Rect(0, 30, 80, 60), sourceText = "原文2\n原文3"),
                TextBox("no source", Rect(0, 70, 80, 90), sourceText = " "),
            ),
            cropLeft = 0, cropTop = 0, screenshotW = 200, screenshotH = 200,
            cropWidth = 200, cropHeight = 200,
            text = emptyList(),
        )

        val doc = OcrLineReadingBuilder.buildFromCapture(data)

        assertEquals(listOf("原文1", "原文2", "原文3"), doc.lines.map { it.text })
        assertEquals(listOf("訳1", null), doc.groups.map { it.translation })
        assertEquals(2, doc.groups.size)
    }

    @Test
    fun `null capture builds an empty document`() = runBlocking {
        val doc = OcrLineReadingBuilder.buildFromCapture(null)
        assertNotNull(doc)
        assertTrue(doc.isEmpty)
        assertNull(doc.groups.firstOrNull())
    }
}
