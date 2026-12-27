package com.huabi.lens.chinese

import android.content.Context
import android.graphics.Rect
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.OcrManager
import com.huabi.lens.OneShotOverlayData
import com.huabi.lens.OverlayMode
import com.huabi.lens.Prefs
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ui.CaptureOverlayLayer
import com.huabi.lens.ui.TextBox
import com.huabi.lens.ui.TranslationIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Chinese captures through [CaptureOverlayLayer]: the capture's source
 * variant (ZH / ZH_HANT) is handed to the reading-box builder, Chinese
 * translation boxes that only repeat the source are skipped, Simplified ->
 * Traditional conversions stay visible, and pending skeletons stay up.
 */
@RunWith(RobolectricTestRunner::class)
class ChineseCaptureOverlayTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs(ctx)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val rect = Rect(10, 10, 110, 40)
    private val group = OcrManager.OcrGroup(
        "今天天气很好", rect, lines = listOf(OcrManager.LineBox("今天天气很好", rect, groupIndex = 0)),
    )
    private val readingBox = TextBox("jīn", Rect(10, 0, 110, 10), isFurigana = true)

    @After fun tearDown() {
        scope.cancel()
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun data(
        boxes: List<TextBox> = listOf(TextBox("hi", rect)),
        withGroups: Boolean = true,
    ) = OneShotOverlayData(
        boxes = boxes.map { it.copy(bounds = rect) },
        cropLeft = 0, cropTop = 0, screenshotW = 400, screenshotH = 300,
        cropWidth = 200, cropHeight = 160,
        text = listOf(rect),
        groups = if (withGroups) listOf(group) else emptyList(),
    )

    private fun box(
        source: String,
        translated: String,
        isFurigana: Boolean = false,
        sourceText: String = source,
    ) = TextBox(
        translatedText = translated,
        bounds = rect,
        isFurigana = isFurigana,
    ).copy(sourceText = sourceText)

    private fun settle(layer: CaptureOverlayLayer) {
        val deadline = System.currentTimeMillis() + 3000
        while (layer.pending && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun `chinese readings build with the capture's exact variant and expose it`() {
        var seen: SourceLangId? = null
        var calls = 0
        val settled = ArrayList<Boolean>()
        val layer = CaptureOverlayLayer(ctx, scope, prefs).also {
            it.readingBoxes = { _, src ->
                calls++
                seen = src
                listOf(readingBox)
            }
            it.onBoxesSettled = { settled += it }
        }
        val zhHant = data(
            boxes = listOf(box("今天天氣很好", "")),
            withGroups = true,
        )
        layer.bind(zhHant, SourceLangId.ZH_HANT, OverlayMode.FURIGANA)
        assertTrue("readings are pending before the build lands", layer.pending)
        assertTrue(layer.expectsBoxes)
        assertEquals(SourceLangId.ZH_HANT, layer.sourceLanguage)
        settle(layer)
        assertEquals(1, calls)
        assertEquals(SourceLangId.ZH_HANT, seen)
        assertEquals(listOf(true), settled)
        assertTrue(layer.hasBoxes)
        assertFalse(layer.pending)
    }

    @Test fun `chinese same-text translations are skipped but traditional conversion stays`() {
        val layer = CaptureOverlayLayer(ctx, scope, prefs)
        // Every chip repeats its Chinese source: nothing should be painted.
        layer.bind(
            data(
                listOf(
                    box("今天天气很好", "今天天气很好"),
                    box("我们去公园", "我们去公园。"),
                    box("。！？", "。！？"),
                ),
            ),
            SourceLangId.ZH,
            OverlayMode.TRANSLATION,
        )
        assertFalse(layer.expectsBoxes)
        assertFalse(layer.hasBoxes)
        assertTrue(layer.drawnBoxRects().isEmpty())

        // Simplified -> Traditional is real output and still paints.
        layer.bind(
            data(listOf(box("汉语", "漢語"))),
            SourceLangId.ZH,
            OverlayMode.TRANSLATION,
        )
        assertTrue(layer.expectsBoxes)
        assertTrue(layer.hasBoxes)

        // Pending skeletons (blank translation) are not skipped.
        layer.bind(
            data(listOf(box("明天会下雨", ""))),
            SourceLangId.ZH_HANT,
            OverlayMode.TRANSLATION,
        )
        assertTrue(layer.expectsBoxes)
        assertTrue(layer.hasBoxes)

        // Reading/furigana boxes pass through even when text matches.
        assertFalse(
            TranslationIdentity.isRedundantBox(
                TextBox("jīn", rect, isFurigana = true).copy(sourceText = "今"),
            ),
        )
        layer.clear()
        assertNull(layer.data)
        assertFalse(layer.hasBoxes)
        assertTrue(layer.drawnBoxRects().isEmpty())
    }

    @Test fun `chinese boxes_redundancy_helper`() {
        assertTrue(TranslationIdentity.isRedundantBox(box("今天天气很好", "今天天气很好").let {
            TextBox(it.translatedText, rect).copy(sourceText = it.sourceText)
        }))
        assertFalse(TranslationIdentity.isRedundantBox(box("汉语", "漢語").let {
            TextBox(it.translatedText, rect).copy(sourceText = it.sourceText)
        }))
        assertFalse(TranslationIdentity.isRedundantBox(box("明天会下雨", "").let {
            TextBox(it.translatedText, rect).copy(sourceText = it.sourceText)
        }))
        assertFalse(TranslationIdentity.isRedundantBox(box("今天", "jīn tiān", isFurigana = true).let {
            TextBox(it.translatedText, rect, isFurigana = true).copy(sourceText = it.sourceText)
        }))
    }
}
