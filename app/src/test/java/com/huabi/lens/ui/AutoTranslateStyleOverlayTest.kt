package com.huabi.lens.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.view.View.MeasureSpec
import com.huabi.lens.OverlayToolkit
import com.huabi.lens.R
import com.huabi.lens.language.TextOrientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Robolectric coverage for the opt-in embedded style path and the style-only
 * fast path in [TranslationOverlayView], plus the readability guarantee of
 * [OverlayToolkit.sampleGroupColors]. Robolectric's legacy text metrics are
 * fake, so these pin structure (which renderer, which child instance, whether
 * a style-only update reuses it in place, readable colours), not glyph widths.
 */
@RunWith(RobolectricTestRunner::class)
class AutoTranslateStyleOverlayTest {

    private val ctx: Context = RuntimeEnvironment.getApplication()

    private fun layOut(v: TranslationOverlayView) {
        v.measure(
            MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(1920, MeasureSpec.EXACTLY),
        )
        v.layout(0, 0, 1080, 1920)
    }

    private fun overlay(
        styleMode: TranslationOverlayStyleMode = TranslationOverlayStyleMode.PANEL,
        config: OverlayRenderConfig = OverlayRenderConfig.DEFAULT,
    ): TranslationOverlayView {
        ctx.setTheme(androidx.appcompat.R.style.Theme_AppCompat_Light)
        val v = TranslationOverlayView(ctx, renderConfig = config, styleMode = styleMode)
        layOut(v)
        return v
    }

    // ── Style-only fast path (panel path) ────────────────────────────────

    @Test
    fun styleOnlyColourChange_restylesExistingChildInPlace() {
        val v = overlay()
        val box = TextBox(
            translatedText = "Hello",
            bounds = Rect(100, 200, 600, 300),
            bgColor = Color.rgb(20, 22, 30),
            textColor = Color.rgb(240, 240, 240),
            sourceText = "こんにちは",
        )
        v.setBoxes(listOf(box), 0, 0, 1080, 1920, authoritativeBounds = true)
        layOut(v)
        assertEquals(1, v.childCount)
        val child = v.getChildAt(0) as OutlinedTextView
        val style1 = TranslationStyleResolver.resolve(box.bgColor, box.textColor)
        assertEquals(style1.ink, child.currentTextColor)
        assertEquals(style1.background, (child.background as ColorDrawable).color)
        val widthBefore = child.width
        val heightBefore = child.height
        val leftBefore = child.left
        val topBefore = child.top

        // Next cycle: identical text, bounds and metadata, only the sampled
        // colours changed.
        val recoloured = box.copy(bgColor = Color.rgb(245, 240, 230), textColor = Color.rgb(30, 30, 30))
        v.setBoxes(listOf(recoloured), 0, 0, 1080, 1920, authoritativeBounds = true)

        assertSame("style-only change must reuse the child (no rebuild)", child, v.getChildAt(0))
        val style2 = TranslationStyleResolver.resolve(recoloured.bgColor, recoloured.textColor)
        assertEquals(style2.ink, child.currentTextColor)
        assertEquals(style2.background, (child.background as ColorDrawable).color)
        assertEquals(widthBefore, child.width)
        assertEquals(heightBefore, child.height)
        assertEquals(leftBefore, child.left)
        assertEquals(topBefore, child.top)
        assertFalse("style-only update must not request layout", child.isLayoutRequested)
    }

    @Test
    fun identicalBoxesAgain_areNoOp() {
        val v = overlay()
        val box = TextBox(
            translatedText = "Hello",
            bounds = Rect(100, 200, 600, 300),
            bgColor = Color.rgb(20, 22, 30),
            textColor = Color.rgb(240, 240, 240),
            sourceText = "こんにちは",
        )
        v.setBoxes(listOf(box), 0, 0, 1080, 1920)
        val child = v.getChildAt(0)
        v.setBoxes(listOf(box.copy()), 0, 0, 1080, 1920)
        assertSame(child, v.getChildAt(0))
        assertEquals(1, v.childCount)
    }

    @Test
    fun panelPath_correctsLowContrastSampledInk() {
        val v = overlay()
        val box = TextBox(
            translatedText = "Hi",
            bounds = Rect(100, 200, 600, 300),
            bgColor = Color.rgb(245, 245, 245),
            textColor = Color.rgb(232, 232, 232),
        )
        v.setBoxes(listOf(box), 0, 0, 1080, 1920)
        val child = v.getChildAt(0) as OutlinedTextView
        val style = TranslationStyleResolver.resolve(box.bgColor, box.textColor)
        assertEquals(style.ink, child.currentTextColor)
        val bg = (child.background as ColorDrawable).color
        assertEquals(style.background, bg)
        assertTrue(
            "panel ink must be readable on its plate",
            TranslationStyleResolver.contrastRatio(child.currentTextColor, bg) >=
                TranslationStyleResolver.TARGET_CONTRAST - 0.01f,
        )
    }

    // ── Embedded style path ──────────────────────────────────────────────

    @Test
    fun embeddedMode_buildsDirectDrawView_withMatchedPatch() {
        val v = overlay(styleMode = TranslationOverlayStyleMode.EMBEDDED)
        val box = TextBox(
            translatedText = "Line one\nLine two",
            bounds = Rect(100, 200, 600, 300),
            bgColor = Color.rgb(16, 20, 28),
            textColor = Color.rgb(236, 232, 220),
            sourceText = "一行目\n二行目",
        )
        v.setBoxes(listOf(box), 0, 0, 1080, 1920)
        assertEquals(1, v.childCount)
        val child = v.getChildAt(0)
        assertTrue("expected TranslationStyleView, got ${child.javaClass.simpleName}", child is TranslationStyleView)
        val style = TranslationStyleResolver.resolve(box.bgColor, box.textColor)
        assertEquals(style.background, (child.background as ColorDrawable).color)
        assertEquals(box.translatedText, child.contentDescription)
        assertNotNull("footprint tag is load-bearing for pinhole/detector paths", child.getTag(R.id.tag_bg_color))
        layOut(v)
        assertTrue("embedded child must be laid out at its box size", child.width > 0 && child.height > 0)
    }

    @Test
    fun embeddedMode_verticalCjkBox_buildsVerticalDirectDrawView() {
        val v = overlay(
            styleMode = TranslationOverlayStyleMode.EMBEDDED,
            config = OverlayRenderConfig(verticalTextTarget = true),
        )
        val box = TextBox(
            translatedText = "日本語ですよ",
            bounds = Rect(100, 100, 170, 600),
            bgColor = Color.rgb(12, 12, 12),
            textColor = Color.rgb(250, 250, 250),
            orientation = TextOrientation.VERTICAL,
        )
        v.setBoxes(listOf(box), 0, 0, 1080, 1920)
        assertEquals(1, v.childCount)
        val child = v.getChildAt(0)
        assertTrue(
            "expected TranslationStyleVerticalView, got ${child.javaClass.simpleName}",
            child is TranslationStyleVerticalView,
        )
        assertEquals("stacked text must not be rotated", 0f, child.rotation)
        assertNotNull("vertical child must carry a background fill", child.background)
    }

    @Test
    fun embeddedMode_slantedBox_stillUsesChipGeometry() {
        val v = overlay(styleMode = TranslationOverlayStyleMode.EMBEDDED)
        val box = TextBox(
            translatedText = "Hello",
            bounds = Rect(300, 300, 493, 435),
            bgColor = Color.rgb(20, 20, 20),
            textColor = Color.WHITE,
            orientation = TextOrientation.HORIZONTAL,
            angleDeg = 30f,
            orientedWidth = 200f,
            orientedHeight = 40f,
        )
        v.setBoxes(listOf(box), 0, 0, 1000, 1000)
        assertEquals(1, v.childCount)
        val child = v.getChildAt(0)
        assertTrue(child is TranslationStyleView)
        assertEquals(30f, child.rotation)
        assertFalse("slanted chip must not be zero-sized", child.layoutParams.width <= 0 || child.layoutParams.height <= 0)
    }

    @Test
    fun embeddedStyleOnlyChange_updatesPatchInPlace() {
        val v = overlay(styleMode = TranslationOverlayStyleMode.EMBEDDED)
        val box = TextBox(
            translatedText = "Hello",
            bounds = Rect(120, 220, 620, 320),
            bgColor = Color.rgb(20, 20, 20),
            textColor = Color.rgb(240, 240, 240),
        )
        v.setBoxes(listOf(box), 0, 0, 1080, 1920, authoritativeBounds = true)
        layOut(v)
        val child = v.getChildAt(0) as TranslationStyleView
        val widthBefore = child.width
        val heightBefore = child.height
        assertTrue(widthBefore > 0 && heightBefore > 0)

        val recoloured = box.copy(bgColor = Color.rgb(250, 246, 236), textColor = Color.rgb(24, 24, 24))
        v.setBoxes(listOf(recoloured), 0, 0, 1080, 1920, authoritativeBounds = true)

        assertSame("embedded style-only change must reuse the view", child, v.getChildAt(0))
        val style = TranslationStyleResolver.resolve(recoloured.bgColor, recoloured.textColor)
        assertEquals(style.background, (child.background as ColorDrawable).color)
        assertEquals(widthBefore, child.width)
        assertEquals(heightBefore, child.height)
        assertFalse("embedded style update must not request layout", child.isLayoutRequested)
    }

    @Test
    fun embeddedMode_colourJitterResolvingToSameStyle_keepsResolvedInk() {
        val v = overlay(styleMode = TranslationOverlayStyleMode.EMBEDDED)
        val base = TextBox(
            translatedText = "Hello",
            bounds = Rect(120, 220, 620, 320),
            bgColor = Color.rgb(20, 20, 20),
            textColor = Color.rgb(240, 240, 240),
        )
        v.setBoxes(listOf(base), 0, 0, 1080, 1920, authoritativeBounds = true)
        layOut(v)
        val child = v.getChildAt(0) as TranslationStyleView
        // Sampling jitter that keeps the ink readable must keep the sampled ink
        // exactly (and must not rebuild the child).
        val jittered = base.copy(bgColor = Color.rgb(22, 22, 24), textColor = Color.rgb(236, 238, 240))
        v.setBoxes(listOf(jittered), 0, 0, 1080, 1920, authoritativeBounds = true)
        assertSame(child, v.getChildAt(0))
        val style = TranslationStyleResolver.resolve(jittered.bgColor, jittered.textColor)
        assertEquals(style.ink, jittered.textColor)
        assertEquals(style.background, (child.background as ColorDrawable).color)
    }

    @Test
    fun styleModeAssignment_switchesRenderer_andRebuildsOnlyOnChange() {
        val v = overlay()
        val box = TextBox(
            translatedText = "Hello",
            bounds = Rect(100, 200, 600, 300),
            bgColor = Color.rgb(20, 20, 20),
            textColor = Color.WHITE,
        )
        v.setBoxes(listOf(box), 0, 0, 1080, 1920)
        assertTrue(v.getChildAt(0) is OutlinedTextView)

        v.styleMode = TranslationOverlayStyleMode.EMBEDDED
        assertEquals(TranslationOverlayStyleMode.EMBEDDED, v.styleMode)
        assertTrue(v.getChildAt(0) is TranslationStyleView)
        val embedded = v.getChildAt(0)

        v.styleMode = TranslationOverlayStyleMode.EMBEDDED
        assertSame("no rebuild when mode is unchanged", embedded, v.getChildAt(0))

        v.styleMode = TranslationOverlayStyleMode.PANEL
        assertTrue(v.getChildAt(0) is OutlinedTextView)
    }

    // ── Sampler feeds the resolver ─────────────────────────────────────────

    @Test
    fun sampleGroupColors_unreadableSourceInk_fallsBackToReadableNeutral() {
        val bmp = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        for (y in 20 until 40) for (x in 20 until 40) bmp.setPixel(x, y, Color.rgb(232, 232, 232))

        val (bg, ink) = OverlayToolkit.sampleGroupColors(
            bmp, listOf(Rect(20, 20, 40, 40)), 0, 0, 1,
        ).single()

        assertEquals("sampled plate stays opaque", 0xFFFFFFFF.toInt(), bg)
        assertTrue(
            "sampled ink must be readable",
            TranslationStyleResolver.contrastRatio(ink, bg) >= TranslationStyleResolver.TARGET_CONTRAST - 0.01f,
        )
        assertTrue(
            "near-white source ink must resolve dark on a white plate",
            TranslationStyleResolver.relativeLuminance(ink) < 0.2,
        )
    }

    @Test
    fun sampleGroupColors_readableColouredInk_isKept() {
        val sourceInk = Color.rgb(250, 210, 60)
        val plate = Color.rgb(10, 10, 10)
        val bmp = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(plate)
        for (y in 20 until 40) for (x in 20 until 40) bmp.setPixel(x, y, sourceInk)

        val (bg, ink) = OverlayToolkit.sampleGroupColors(
            bmp, listOf(Rect(20, 20, 40, 40)), 0, 0, 1,
        ).single()

        assertEquals(0xFF000000.toInt() or (plate and 0x00FFFFFF), bg)
        assertEquals(sourceInk, ink)
    }
}
