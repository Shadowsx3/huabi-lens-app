package com.huabi.lens.ui.reading

import android.graphics.Rect
import com.huabi.lens.OcrManager
import com.huabi.lens.OneShotOverlayData
import com.huabi.lens.fillOneShotOverlayData
import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.HintTextKind
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.ui.TextBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Token mapping, reading hints, display-item coverage and controller callbacks
 * of the OCR line reading mode. Robolectric only supplies [Rect].
 */
@RunWith(RobolectricTestRunner::class)
class OcrLineReadingControllerTest {

    private fun group(
        text: String,
        bounds: Rect = Rect(0, 0, 160, 30),
        lines: List<OcrManager.LineBox> = listOf(OcrManager.LineBox(text, bounds, groupIndex = 0)),
    ) = OcrManager.OcrGroup(text = text, bounds = bounds, lines = lines)

    private fun capture(
        groups: List<OcrManager.OcrGroup>,
        translations: List<String> = emptyList(),
    ): OneShotOverlayData {
        val skeleton = OneShotOverlayData(
            boxes = groups.map { g -> TextBox("", g.bounds, sourceText = g.text) },
            cropLeft = 0, cropTop = 0, screenshotW = 320, screenshotH = 200,
            cropWidth = 320, cropHeight = 200,
            text = groups.map { it.bounds },
            groups = groups,
        )
        return if (translations.isEmpty()) {
            skeleton
        } else {
            fillOneShotOverlayData(skeleton, translations)!!
        }
    }

    @Test
    fun `word mapping keeps ranges and adds furigana only for kanji with normalized readings`() {
        val text = "私は食べた"
        val tokens = listOf(
            TokenSpan("私", "私", "ワタシ"),
            TokenSpan("は", "は", "は"),
            TokenSpan("食べ", "食べる", "タベ"),
            TokenSpan("た", "た", "た"),
        )

        val words = OcrLineReadingTextMapper.mapWords(text, tokens, hintKind = HintTextKind.FURIGANA)

        assertEquals(listOf("私", "は", "食べ", "た"), words.map { it.surface })
        assertEquals(listOf(0, 1, 2, 4), words.map { it.start })
        assertEquals(listOf(1, 2, 4, 5), words.map { it.endExclusive })
        assertEquals("わたし", words[0].reading)
        assertNull("kana never gets a reading", words[1].reading)
        assertEquals("たべ", words[2].reading)
        assertNull(words[3].reading)
        assertEquals("食べる", words[2].lookupForm)
        assertEquals(tokens[2], words[2].token)
        assertTrue(words[0].hasReading)
        assertFalse(words[1].hasReading)
    }

    @Test
    fun `Chinese pinyin hints are folded per word and token reading is the fallback`() {
        val text = "你好，世界。"
        val tokens = listOf(
            TokenSpan("你好", "你好"),
            TokenSpan("世界", "世界"),
        )
        val hints = listOf(
            HintTextAnnotation(0, 1, "nǐ"),
            HintTextAnnotation(1, 2, "hǎo"),
            HintTextAnnotation(3, 4, "shì"),
            HintTextAnnotation(4, 5, "jiè"),
        )

        val withHints = OcrLineReadingTextMapper.mapWords(
            text, tokens, hints, hintKind = HintTextKind.PINYIN,
        )
        assertEquals(listOf("nǐ hǎo", "shì jiè"), withHints.map { it.reading })

        val fallback = OcrLineReadingTextMapper.mapWords(
            text, listOf(TokenSpan("你好", "你好", "nǐ hǎo")), hintKind = HintTextKind.PINYIN,
        )
        assertEquals(listOf("nǐ hǎo"), fallback.map { it.reading })

        // A non-hanzi token never receives a pinyin hint, even if hints exist.
        val punctuation = OcrLineReadingTextMapper.mapWords(
            "。", listOf(TokenSpan("。", "。", "jù")), hints = emptyList(), hintKind = HintTextKind.PINYIN,
        )
        assertNull(punctuation.single().reading)
    }

    @Test
    fun `no hint kind yields no readings and invalid tokens are skipped`() {
        val text = "abc def"
        val tokens = listOf(
            TokenSpan("bc", "bc"),
            TokenSpan(" ", " "),
            TokenSpan("zzz", "zzz"),
            TokenSpan("def", "def"),
        )

        val words = OcrLineReadingTextMapper.mapWords(text, tokens)

        assertEquals(listOf("bc", "def"), words.map { it.surface })
        assertEquals(listOf(1, 4), words.map { it.start })
        assertEquals(listOf(3, 7), words.map { it.endExclusive })
        assertTrue(words.all { it.reading == null })
        // The blank token is never mapped, and zzz is not in the text.
        assertEquals(2, words.size)
    }

    @Test
    fun `display items cover the full text in order with words tappable by real index`() {
        val text = "私は食べた"
        val tokens = listOf(
            TokenSpan("私", "私", "ワタシ"),
            TokenSpan("は", "は", "は"),
            TokenSpan("食べ", "食べる", "タベ"),
        )
        val words = OcrLineReadingTextMapper.mapWords(text, tokens, hintKind = HintTextKind.FURIGANA)
        val line = OcrReadingLine(id = "g0-l0", text = text, words = words)

        val items = line.displayItems()

        assertEquals(
            listOf(OcrReadingItem.Word(words[0], 0), OcrReadingItem.Word(words[1], 1), OcrReadingItem.Word(words[2], 2), OcrReadingItem.Gap("た")),
            items,
        )
        val rebuilt = items.joinToString("") { item ->
            when (item) {
                is OcrReadingItem.Gap -> item.text
                is OcrReadingItem.Word -> item.word.surface
            }
        }
        assertEquals(text, rebuilt)
        val untokenized = OcrReadingLine(id = "g0-l1", text = "  未解析の行 ")
        assertEquals(listOf(OcrReadingItem.Gap("  未解析の行 ")), untokenized.displayItems())
    }

    @Test
    fun `group tap payload resolves a word and rejects out of range indexes`() {
        val text = "你好 世界"
        val words = OcrLineReadingTextMapper.mapWords(
            text,
            listOf(TokenSpan("你好", "你好"), TokenSpan("世界", "世界")),
        )
        val line = OcrReadingLine(id = "g0-l0", text = text, words = words, groupIndex = 0, lineIndex = 0)
        val g = OcrReadingGroup(id = "g0", groupIndex = 3, lines = listOf(line), sourceText = text)

        val tap = g.tapFor(line, 1)!!

        assertEquals("g0-l0:w1", tap.key)
        assertEquals(3, tap.groupIndex)
        assertEquals(0, tap.lineIndex)
        assertEquals("世界", tap.surface)
        assertEquals("世界", tap.lookupForm)
        assertNull(tap.reading)
        assertSame(words[1], tap.word)
        assertNull(g.tapFor(line, 2))
        assertNull(g.tapFor(line, -1))
    }

    @Test
    fun `controller loads a capture and forwards taps, selection, toggles and exits`() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val taps = ArrayList<OcrReadingWordTap>()
        val exits = ArrayList<OcrReadingExit>()
        val tokens = listOf(TokenSpan("你好", "你好"), TokenSpan("世界", "世界"))
        val controller = OcrLineReadingController(
            analyzer = OcrLineAnalyzer { text ->
                OcrLineReadingTextMapper.mapWords(text, tokens)
            },
            scope = scope,
            onWordTap = { taps.add(it) },
            onExit = { exits.add(it) },
        )
        val data = capture(
            groups = listOf(group("你好 世界")),
            translations = listOf("Hello world"),
        )

        controller.loadNow(data)
        val ready = controller.state.value
        assertFalse(ready.loading)
        assertNull(ready.errorMessage)
        assertFalse(ready.closed)
        assertTrue(ready.hasTranslations)
        val doc = ready.document!!
        assertEquals(1, doc.groups.size)
        assertEquals("Hello world", doc.groups[0].translation)
        assertEquals(listOf("你好", "世界"), doc.lines[0].words.map { it.surface })

        val tap = doc.groups[0].tapFor(doc.lines[0], 1)!!
        controller.onWordTapped(tap)
        assertEquals(listOf(tap), taps)
        assertEquals("g0-l0:w1", controller.state.value.selectedWordKey)

        controller.toggleTranslations()
        assertFalse(controller.state.value.showTranslations)
        controller.toggleTranslations()
        assertTrue(controller.state.value.showTranslations)

        // No word has a reading, so the readings toggle is a no-op.
        controller.toggleReadings()
        assertTrue(controller.state.value.showReadings)

        controller.clearSelection()
        assertNull(controller.state.value.selectedWordKey)

        controller.back()
        controller.close()
        assertEquals(listOf(OcrReadingExit.BACK, OcrReadingExit.CLOSE), exits)
        assertTrue(controller.state.value.closed)
        controller.cancel()
    }

    @Test
    fun `controller keeps readings toggle only when words carry readings`() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val tokens = listOf(TokenSpan("私", "私", "ワタシ"))
        val controller = OcrLineReadingController(
            analyzer = OcrLineAnalyzer { text ->
                OcrLineReadingTextMapper.mapWords(text, tokens, hintKind = HintTextKind.FURIGANA)
            },
            scope = scope,
        )

        controller.loadNow(capture(listOf(group("私"))))
        val ready = controller.state.value
        assertTrue(ready.hasReadings)
        assertFalse(ready.hasTranslations)
        assertEquals("わたし", ready.document!!.lines[0].words[0].reading)

        controller.toggleTranslations()
        assertTrue("no translations to toggle", controller.state.value.showTranslations)

        controller.toggleReadings()
        assertFalse(controller.state.value.showReadings)
        controller.toggleReadings()
        assertTrue(controller.state.value.showReadings)
        controller.cancel()
    }

    @Test
    fun `controller reports analyzer failure and retry rebuilds the plain text lines`() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        var fail = true
        val controller = OcrLineReadingController(
            analyzer = OcrLineAnalyzer {
                if (fail) throw IllegalStateException("boom")
                emptyList()
            },
            scope = scope,
        )
        val data = capture(listOf(group("解析できない")))

        controller.loadNow(data)

        assertEquals("boom", controller.state.value.errorMessage)
        assertNull(controller.state.value.document)
        assertFalse(controller.state.value.isEmpty)

        fail = false
        controller.retry()
        val recovered = controller.state.value
        assertNull(recovered.errorMessage)
        assertFalse(recovered.loading)
        assertEquals(listOf("解析できない"), recovered.document!!.lines.map { it.text })
        assertTrue(recovered.document!!.lines[0].words.isEmpty())
        assertEquals(listOf(OcrReadingItem.Gap("解析できない")), recovered.document!!.lines[0].displayItems())
        controller.cancel()
    }

    @Test
    fun `loading null yields an empty ready document`() = runBlocking {
        val controller = OcrLineReadingController(
            analyzer = OcrLineReadingAnalyzer.NONE,
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

        controller.loadNow(null)

        val state = controller.state.value
        assertNotNull(state.document)
        assertTrue(state.document!!.isEmpty)
        assertTrue(state.isEmpty)
        assertNull(state.errorMessage)
        assertFalse(state.loading)
        controller.cancel()
    }
}
