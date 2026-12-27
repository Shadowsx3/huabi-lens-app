package com.huabi.lens.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.View
import android.view.View.MeasureSpec
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.OverlayUiController
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.TextAlignment
import com.huabi.lens.language.TextOrientation
import com.huabi.lens.overlay.OverlayHost
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Wiring for the in-place auto-translate style: "Match game style" defaults
 * ON in prefs, [OverlayRenderConfig.from] selects EMBEDDED for every
 * production overlay (live, one-shot, camera rasterizer), the overlay view
 * derives its initial renderer from the config, the live overlay's reuse
 * guard distinguishes EMBEDDED from PANEL, and embedded boxes keep the exact
 * opaque-footprint contract while furigana stays on its reading renderer.
 */
@RunWith(RobolectricTestRunner::class)
class AutoTranslateWiringTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        clearPrefs()
        ctx.setTheme(androidx.appcompat.R.style.Theme_AppCompat_Light)
    }

    @After fun tearDown() {
        clearPrefs()
    }

    private fun clearPrefs() {
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun layOut(v: TranslationOverlayView, w: Int = 1080, h: Int = 1920) {
        v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
    }

    private fun overlay(config: OverlayRenderConfig): TranslationOverlayView {
        val v = TranslationOverlayView(ctx, renderConfig = config)
        layOut(v)
        return v
    }

    private fun box(
        translated: String = "Hello",
        source: String = "こんにちは",
        bounds: Rect = Rect(100, 200, 600, 300),
        bg: Int = Color.rgb(20, 22, 30),
        ink: Int = Color.rgb(240, 240, 240),
        lineCount: Int = 1,
        isFurigana: Boolean = false,
        orientation: TextOrientation = TextOrientation.HORIZONTAL,
        alignment: TextAlignment = TextAlignment.LEFT,
    ) = TextBox(
        translatedText = translated,
        bounds = bounds,
        bgColor = bg,
        textColor = ink,
        lineCount = lineCount,
        isFurigana = isFurigana,
        sourceText = source,
        orientation = orientation,
        alignment = alignment,
    )

    // ── Pref / config default ─────────────────────────────────────────────

    @Test
    fun matchGameStyle_defaultsOn_andSelectsEmbedded() {
        val prefs = Prefs(ctx)
        assertTrue("match-game-style defaults ON", prefs.matchGameStyle)
        assertEquals(TranslationOverlayStyleMode.EMBEDDED, OverlayRenderConfig.from(prefs).styleMode)
        prefs.matchGameStyle = false
        assertEquals(TranslationOverlayStyleMode.PANEL, OverlayRenderConfig.from(prefs).styleMode)
        prefs.matchGameStyle = true
        assertEquals(TranslationOverlayStyleMode.EMBEDDED, OverlayRenderConfig.from(prefs).styleMode)
    }

    @Test
    fun handBuiltDefaultConfig_staysPanel_forLegacyCallers() {
        assertEquals(TranslationOverlayStyleMode.PANEL, OverlayRenderConfig.DEFAULT.styleMode)
        assertEquals(TranslationOverlayStyleMode.PANEL, OverlayRenderConfig(verticalTextTarget = true).styleMode)
    }

    @Test
    fun overlayView_derivesStyleModeFromConfig() {
        val embedded = overlay(OverlayRenderConfig(styleMode = TranslationOverlayStyleMode.EMBEDDED))
        embedded.setBoxes(listOf(box()), 0, 0, 1080, 1920, authoritativeBounds = true)
        assertEquals(TranslationOverlayStyleMode.EMBEDDED, embedded.styleMode)
        assertTrue(embedded.getChildAt(0) is TranslationStyleView)

        val panel = overlay(OverlayRenderConfig(styleMode = TranslationOverlayStyleMode.PANEL))
        panel.setBoxes(listOf(box()), 0, 0, 1080, 1920, authoritativeBounds = true)
        assertEquals(TranslationOverlayStyleMode.PANEL, panel.styleMode)
        assertTrue(panel.getChildAt(0) is OutlinedTextView)
    }

    @Test
    fun productionConfigFromPrefs_buildsEmbeddedRendererByDefault() {
        val config = OverlayRenderConfig.from(Prefs(ctx))
        val v = overlay(config)
        v.setBoxes(listOf(box()), 0, 0, 1080, 1920, authoritativeBounds = true)
        assertTrue("default live overlay must use the embedded renderer", v.getChildAt(0) is TranslationStyleView)
    }

    // ── Embedded box contract ─────────────────────────────────────────────

    @Test
    fun embeddedBox_coversExactPaddedFootprint_withOpaqueSampledPlate() {
        val config = OverlayRenderConfig(styleMode = TranslationOverlayStyleMode.EMBEDDED)
        val cases = listOf(
            // light background, dark ink
            Triple(Color.rgb(245, 240, 228), Color.rgb(30, 30, 30), "Dark on light"),
            // dark background, light ink
            Triple(Color.rgb(12, 16, 28), Color.rgb(236, 232, 220), "Light on dark"),
            // coloured, saturated plate
            Triple(Color.rgb(24, 96, 160), Color.rgb(255, 214, 64), "Coloured"),
            // low-signal sampled ink (ink equals plate): resolver must repair it
            Triple(Color.rgb(120, 120, 120), Color.rgb(120, 120, 120), "Low signal"),
        )
        for ((bg, ink, label) in cases) {
            val v = overlay(config)
            val b = box(bg = bg, ink = ink, bounds = Rect(100, 200, 600, 300))
            v.setBoxes(listOf(b), 0, 0, 1080, 1920, authoritativeBounds = true)
            val child = v.getChildAt(0) as TranslationStyleView
            val style = TranslationStyleResolver.resolve(bg, ink)
            val plate = (child.background as ColorDrawable).color
            assertEquals("$label: plate must be resolved opaque background", style.background, plate)
            assertEquals("$label: plate alpha must be opaque", 255, Color.alpha(plate))
            assertNotNull("$label: footprint tag", child.getTag(R.id.tag_bg_color))
            // 6dp padding at density 1.
            val lp = child.layoutParams as FrameLayout.LayoutParams
            assertEquals("$label: left", 94, lp.leftMargin)
            assertEquals("$label: top", 194, lp.topMargin)
            assertEquals("$label: width", 512, lp.width)
            assertEquals("$label: height", 112, lp.height)
            assertTrue("$label: ink readable", TranslationStyleResolver.contrastRatio(style.ink, plate) >= TranslationStyleResolver.TARGET_CONTRAST - 0.01f)
        }
    }

    @Test
    fun embeddedBox_scaledScreenshotAndDensity_keepsExactPaddedFootprint() {
        val config = OverlayRenderConfig(styleMode = TranslationOverlayStyleMode.EMBEDDED)
        val v = overlay(config)
        // screenshot 540x960 is half the 1080x1920 view: scale 2x.
        val b = box(bounds = Rect(50, 100, 250, 150))
        v.setBoxes(listOf(b), 0, 0, 540, 960, authoritativeBounds = true)
        val child = v.getChildAt(0) as TranslationStyleView
        val lp = child.layoutParams as FrameLayout.LayoutParams
        // mapped source (100..500, 200..300), padded by 6px on every side.
        assertEquals(94, lp.leftMargin)
        assertEquals(194, lp.topMargin)
        assertEquals(506 - 94, lp.width)
        assertEquals(306 - 194, lp.height)
        assertTrue("covers mapped source horizontally", lp.leftMargin <= 100 && lp.leftMargin + lp.width >= 500)
        assertTrue("covers mapped source vertically", lp.topMargin <= 200 && lp.topMargin + lp.height >= 300)
    }

    @Test
    fun embeddedCenteredBox_keepsSourceAlignment() {
        val config = OverlayRenderConfig(styleMode = TranslationOverlayStyleMode.EMBEDDED)
        val v = overlay(config)
        v.setBoxes(
            listOf(box(alignment = TextAlignment.CENTER), box(alignment = TextAlignment.LEFT, bounds = Rect(100, 400, 600, 500))),
            0, 0, 1080, 1920, authoritativeBounds = true,
        )
        assertTrue(v.getChildAt(0) is TranslationStyleView)
        assertTrue(v.getChildAt(1) is TranslationStyleView)
    }

    @Test
    fun mixedFuriganaAndTranslation_furiganaStaysOutlinedReading() {
        val config = OverlayRenderConfig(styleMode = TranslationOverlayStyleMode.EMBEDDED)
        val v = overlay(config)
        val ruby = box(translated = "かな", source = "かな", bounds = Rect(120, 180, 220, 200), isFurigana = true)
        val trans = box(bounds = Rect(100, 220, 600, 320))
        v.setBoxes(listOf(ruby, trans), 0, 0, 1080, 1920, authoritativeBounds = true)
        assertEquals(2, v.childCount)
        assertTrue("furigana stays on its outlined reading renderer", v.getChildAt(0) is OutlinedTextView)
        assertTrue("translation uses embedded renderer", v.getChildAt(1) is TranslationStyleView)
        assertNotEquals(
            "furigana must not take the sampled plate style",
            (v.getChildAt(0).background as? ColorDrawable)?.color,
            (v.getChildAt(1).background as ColorDrawable).color,
        )
    }

    @Test
    fun embeddedVerticalCjk_usesVerticalDirectDrawView() {
        val config = OverlayRenderConfig(
            verticalTextTarget = true,
            styleMode = TranslationOverlayStyleMode.EMBEDDED,
        )
        val v = overlay(config)
        val b = box(
            translated = "日本語ですよ",
            bounds = Rect(100, 100, 170, 600),
            bg = Color.rgb(12, 12, 12), ink = Color.rgb(250, 250, 250),
            orientation = TextOrientation.VERTICAL,
        )
        v.setBoxes(listOf(b), 0, 0, 1080, 1920, authoritativeBounds = true)
        val child = v.getChildAt(0)
        assertTrue("expected TranslationStyleVerticalView, got ${child.javaClass.simpleName}", child is TranslationStyleVerticalView)
        assertEquals(0f, child.rotation)
        assertEquals(255, Color.alpha((child.background as ColorDrawable).color))
    }

    // ── Skeleton pending state ────────────────────────────────────────────

    @Test
    fun pendingSkeleton_keepsOpaquePlate_andUsesSoftBarsNotInk() {
        val config = OverlayRenderConfig(styleMode = TranslationOverlayStyleMode.EMBEDDED)
        val v = overlay(config)
        val b = box(translated = "", source = "こんにちは", bounds = Rect(100, 200, 600, 320), lineCount = 2)
        v.setBoxes(listOf(b), 0, 0, 1080, 1920, authoritativeBounds = true)
        val child = v.getChildAt(0) as FrameLayout
        val style = TranslationStyleResolver.resolve(b.bgColor, b.textColor)
        assertEquals(255, Color.alpha((child.background as ColorDrawable).color))
        assertEquals(style.background, (child.background as ColorDrawable).color)
        assertEquals("one bar per source line", 2, child.childCount)
        val expectedBar = TranslationStyleResolver.mix(style.background, style.ink, 0.42f)
        val barDrawable = child.getChildAt(0).background as GradientDrawable
        val barColor = barDrawable.color?.defaultColor ?: 0
        assertEquals("pending bars are soft, not full ink", expectedBar, barColor)
        assertNotEquals("bars must not be the bright ink colour", style.ink, barColor)
        assertNotNull(child.getTag(R.id.tag_bg_color))
    }

    @Test
    fun pendingToTranslatedSwap_keepsSameFootprint() {
        val config = OverlayRenderConfig(styleMode = TranslationOverlayStyleMode.EMBEDDED)
        val v = overlay(config)
        val b = box(translated = "", source = "こんにちは")
        v.setBoxes(listOf(b), 0, 0, 1080, 1920, authoritativeBounds = true)
        val before = v.getChildAt(0).layoutParams as FrameLayout.LayoutParams
        val w0 = before.width
        val h0 = before.height
        val l0 = before.leftMargin
        val t0 = before.topMargin

        v.setBoxes(listOf(b.copy(translatedText = "Hello")), 0, 0, 1080, 1920, authoritativeBounds = true)
        assertTrue(v.getChildAt(0) is TranslationStyleView)
        val after = v.getChildAt(0).layoutParams as FrameLayout.LayoutParams
        assertEquals("swap must not resize", w0, after.width)
        assertEquals(h0, after.height)
        assertEquals("swap must not jump", l0, after.leftMargin)
        assertEquals(t0, after.topMargin)
        assertEquals(
            "same plate across the swap",
            (v.getChildAt(0).background as ColorDrawable).color,
            TranslationStyleResolver.resolve(b.bgColor, b.textColor).background,
        )
    }

    // ── Live overlay reuse guard ──────────────────────────────────────────

    @Test
    fun liveOverlayReuseGuard_distinguishesStyleMode() {
        val host = OverlayHost(ctx, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        val controller = OverlayUiController(ctx, host)
        try {
            val display = ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            val boxes = listOf(box())
            val embedded = OverlayRenderConfig(styleMode = TranslationOverlayStyleMode.EMBEDDED)
            val panel = OverlayRenderConfig(styleMode = TranslationOverlayStyleMode.PANEL)

            controller.showTranslationOverlay(
                display, boxes, 0, 0, 1080, 1920, renderConfig = embedded,
            )
            val first = controller.translationOverlayForDisplay(display.displayId)
            assertNotNull("overlay should be registered", first)
            assertEquals(TranslationOverlayStyleMode.EMBEDDED, first!!.styleMode)

            controller.showTranslationOverlay(
                display, boxes, 0, 0, 1080, 1920, renderConfig = embedded,
            )
            assertSame("same config reuses the view", first, controller.translationOverlayForDisplay(display.displayId))

            controller.showTranslationOverlay(
                display, boxes, 0, 0, 1080, 1920, renderConfig = panel,
            )
            val second = controller.translationOverlayForDisplay(display.displayId)
            assertNotNull(second)
            assertNotSame("a styleMode change must force a fresh view", first, second)
            assertEquals(TranslationOverlayStyleMode.PANEL, second!!.styleMode)
        } finally {
            controller.hideTranslationOverlay()
        }
    }

    // ── Box-level identity filter ─────────────────────────────────────────

    @Test
    fun boxIdentityFilter_skipsFinishedIdenticalOrSymbolBoxes_keepsPendingAndFurigana() {
        assertFalse("pending skeleton is not redundant", TranslationIdentity.isRedundantBox(box(translated = "", source = "こんにちは")))
        assertFalse("pending symbol row is not redundant", TranslationIdentity.isRedundantBox(box(translated = "", source = "？ ？ ？")))
        assertTrue("symbol row translated as symbols", TranslationIdentity.isRedundantBox(box(translated = "? ? ?", source = "？ ？ ？")))
        assertTrue("verbatim name", TranslationIdentity.isRedundantBox(box(translated = "ナルト", source = "ナルト")))
        assertTrue("same-language bypass", TranslationIdentity.isRedundantBox(box(translated = "こんにちは", source = "こんにちは")))
        assertFalse("real translation", TranslationIdentity.isRedundantBox(box(translated = "Hello", source = "こんにちは")))
        assertFalse("unknown source keeps its box", TranslationIdentity.isRedundantBox(box(translated = "Hello", source = "")))
        assertFalse(
            "furigana is a reading annotation, never filtered by identity",
            TranslationIdentity.isRedundantBox(box(translated = "かな", source = "かな", isFurigana = true)),
        )
    }

    @Test
    fun liveOverlayReuseGuard_defaultConfigFollowsPrefs() {
        val host = OverlayHost(ctx, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        val controller = OverlayUiController(ctx, host)
        try {
            val display = ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            controller.showTranslationOverlay(display, listOf(box()), 0, 0, 1080, 1920)
            val view = controller.translationOverlayForDisplay(display.displayId)
            assertNotNull(view)
            assertEquals(
                "omitting renderConfig still picks the pref-selected style",
                TranslationOverlayStyleMode.EMBEDDED, view!!.styleMode,
            )
        } finally {
            controller.hideTranslationOverlay()
        }
    }
}
