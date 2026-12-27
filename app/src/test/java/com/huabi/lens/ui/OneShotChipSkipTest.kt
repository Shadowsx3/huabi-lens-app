package com.huabi.lens.ui

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.OcrManager
import com.huabi.lens.OneShotOverlayData
import com.huabi.lens.OverlayMode
import com.huabi.lens.Prefs
import com.huabi.lens.language.SourceLangId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * One-shot overlay chip filtering: a finished translation equal to its
 * source (symbol row, number, verbatim name) is not painted by
 * [CaptureOverlayLayer], leaving the captured game art untouched, while
 * pending skeletons and real translations still paint. The read text rects
 * stay the full set of OCR groups in every case.
 */
@RunWith(RobolectricTestRunner::class)
class OneShotChipSkipTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs(ctx)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val rectA = Rect(10, 10, 110, 40)
    private val rectB = Rect(10, 50, 160, 80)
    private val rectC = Rect(10, 90, 210, 120)

    @After fun tearDown() {
        scope.cancel()
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun group(text: String, rect: Rect) = OcrManager.OcrGroup(
        text, rect, lines = listOf(OcrManager.LineBox(text, rect, groupIndex = 0)),
    )

    private fun data(vararg boxes: TextBox) = OneShotOverlayData(
        boxes = boxes.toList(),
        cropLeft = 0, cropTop = 0, screenshotW = 400, screenshotH = 300,
        cropWidth = 400, cropHeight = 300,
        text = boxes.map { it.bounds },
        groups = boxes.map { group(it.sourceText, it.bounds) },
    )

    private fun layer(): CaptureOverlayLayer {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val l = CaptureOverlayLayer(activity, scope, prefs)
        activity.setContentView(l)
        size(l)
        return l
    }

    private fun size(l: CaptureOverlayLayer, w: Int = 400, h: Int = 300) {
        l.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        l.layout(0, 0, w, h)
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    private fun chipsView(l: CaptureOverlayLayer): TranslationOverlayView? =
        (0 until l.childCount).map { l.getChildAt(it) }.filterIsInstance<TranslationOverlayView>().firstOrNull()

    @Test
    fun identityChip_isNotPainted_whileSkeletonAndRealTranslationPaint() {
        val l = layer()
        size(l)
        val pending = TextBox("", rectA, sourceText = "こんにちは")
        val identity = TextBox("? ? ?", rectB, sourceText = "？ ？ ？")
        val real = TextBox("Hello", rectC, sourceText = "こんにちは")
        l.bind(data(pending, identity, real), SourceLangId.JA, OverlayMode.TRANSLATION)
        assertTrue(l.hasBoxes)
        assertTrue(l.expectsBoxes)
        val view = chipsView(l)!!
        view.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 400, 300)
        settle()
        assertEquals("only the skeleton and the real translation are drawn", 2, view.childCount)
        // The read text rects still cover every group read, the hidden one included.
        assertEquals(3, l.textRects().size)
    }

    @Test
    fun allIdentityChips_paintNothing_andExpectNothing() {
        val l = layer()
        size(l)
        l.bind(
            data(
                TextBox("? ? ?", rectA, sourceText = "？ ？ ？"),
                TextBox("100", rectB, sourceText = "100"),
            ),
            SourceLangId.JA, OverlayMode.TRANSLATION,
        )
        assertFalse("nothing to show for identity-only translations", l.hasBoxes)
        assertFalse(l.expectsBoxes)
        assertTrue(l.drawnBoxRects().isEmpty())
        assertEquals("read text rects are still reported", 2, l.textRects().size)
    }

    @Test
    fun filledIdentityUpdate_hidesTheChipThatWasASkeleton() {
        val l = layer()
        size(l)
        val pending = TextBox("", rectA, sourceText = "ナルト")
        l.bind(data(pending), SourceLangId.JA, OverlayMode.TRANSLATION)
        assertTrue("skeleton paints while pending", l.hasBoxes)
        l.update(data(pending.copy(translatedText = "ナルト")))
        assertFalse("identity result removes the box instead of covering the art", l.hasBoxes)
        assertFalse(l.expectsBoxes)
        assertEquals(1, l.textRects().size)
    }

    @Test
    fun translationData_keepsOpaqueEmbeddedStyleByDefault() {
        val l = layer()
        size(l)
        l.bind(data(TextBox("Hello", rectC, sourceText = "こんにちは")), SourceLangId.JA, OverlayMode.TRANSLATION)
        val view = chipsView(l)!!
        view.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 400, 300)
        settle()
        assertEquals(1, view.childCount)
        assertTrue("one-shot chips use the embedded renderer by default", view.getChildAt(0) is TranslationStyleView)
    }
}
