package com.huabi.lens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.capture.CapturedFrame
import com.huabi.lens.language.TextAlignment
import com.huabi.lens.language.TextOrientation
import com.huabi.lens.translation.FakeOnlineBackend
import com.huabi.lens.translation.TranslationBackendRegistry
import com.huabi.lens.ui.TextBox
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.GraphicsMode

/**
 * Live translation presenter skip rules: rows with nothing to translate
 * (punctuation/symbols/bare numbers) never become placeholders or paint
 * skeletons; a translation that comes back effectively identical to its
 * source keeps its anchor (so the reconciler does not re-translate it) but
 * is filtered out of the display, leaving the original game art untouched;
 * a blank failed translation is dropped and is not re-flashed as a skeleton
 * on the next cycle within the retry cooldown.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class LiveTranslationSkipTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private var built: ServiceController<CaptureService>? = null
    private lateinit var service: CaptureService
    private lateinit var waterfall: FakeOnlineBackend
    private val frame = CapturedFrame(
        Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888), includesSystemUi = false, includesOwnOverlays = false,
    )

    private fun useBackend(response: String) {
        waterfall = FakeOnlineBackend(id = "fake", priority = 10, displayName = "Fake", response = response)
        TranslationBackendRegistry.init(listOf(waterfall))
    }

    @Before fun setUp() {
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        TranslationCache.shared.resetForTest()
        useBackend("Hello")
        built = Robolectric.buildService(CaptureService::class.java).create()
        service = built!!.get()
    }

    @After fun tearDown() {
        built?.destroy()
        built = null
        TranslationCache.shared.resetForTest()
        TranslationBackendRegistry.close()
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun region(text: String, top: Int = 4) = ScanlineReconciler.Region(
        text = text, bounds = Rect(4, top, 40, top + 16), lineCount = 1,
        orientation = TextOrientation.HORIZONTAL, alignment = TextAlignment.LEFT,
    )

    @Test
    fun symbolAndNumberRows_areSkippedBeforeAnySkeletonOrTranslation() = runBlocking {
        val painted = mutableListOf<List<TextBox>>()
        val result = TranslationPresenter(service, displayId = 0).present(
            listOf(region("？ ？ ？"), region("100", top = 24), region("...", top = 44)),
            frame, 0, 0,
            onPartial = { painted += it },
        )
        assertTrue("nothing painted for untranslatable rows", painted.isEmpty())
        assertTrue("no anchors for untranslatable rows", result.isEmpty())
        assertEquals("no backend call for untranslatable rows", 0, waterfall.translateCalls.get())
    }

    @Test
    fun mixedRows_onlyTranslatableOnesProduceAnchors() = runBlocking {
        val result = TranslationPresenter(service, displayId = 0).present(
            listOf(region("？ ？ ？"), region("こんにちは", top = 24)),
            frame, 0, 0,
            onPartial = {},
        )
        assertEquals(1, result.size)
        assertEquals("こんにちは", result[0].sourceText)
        assertEquals("Hello", result[0].translatedText)
    }

    @Test
    fun identityTranslation_staysAsAnchor_butIsHiddenFromDisplay() {
        val p = TranslationPresenter(service, displayId = 0)
        val pending = TextBox("", Rect(4, 4, 40, 20), sourceText = "ナルト")
        val identity = pending.copy(translatedText = "ナルト")
        val normal = pending.copy(sourceText = "こんにちは", translatedText = "Hello")
        assertEquals("pending skeleton is displayed", listOf(pending), p.displayBoxesFor(pending))
        assertEquals("normal translation is displayed", listOf(normal), p.displayBoxesFor(normal))
        assertTrue("identity translation is not painted", p.displayBoxesFor(identity).isEmpty())
        assertTrue(
            "symbol row translated as symbols is not painted",
            p.displayBoxesFor(pending.copy(sourceText = "？ ？ ？", translatedText = "? ? ?")).isEmpty(),
        )
    }

    @Test
    fun cachedIdentityTranslation_isFilteredFromTheFirstPaint() = runBlocking {
        useBackend("ナルト")
        // Seed the cache so the first paint already carries the identity text.
        service.translateGroupsSeparately(listOf("ナルト"))
        val painted = mutableListOf<List<TextBox>>()
        val result = TranslationPresenter(service, displayId = 0).present(
            listOf(region("ナルト")), frame, 0, 0,
            onPartial = { painted += it },
        )
        assertTrue("identity cache fill must not paint a patch", painted.all { boxes -> boxes.none { it.translatedText == "ナルト" } })
        assertEquals(1, result.size)
        assertTrue("anchor kept so reconciler KEEPs instead of retranslating", result[0].translatedText == "ナルト")
        assertTrue(TranslationPresenter(service, displayId = 0).displayBoxesFor(result[0]).isEmpty())
    }

    @Test
    fun blankFailedTranslation_isDropped_andNotReFlashedNextCycle() = runBlocking {
        useBackend("")
        val p = TranslationPresenter(service, displayId = 0)
        val firstPaint = mutableListOf<List<TextBox>>()
        val first = p.present(listOf(region("こんにちは")), frame, 0, 0, onPartial = { firstPaint += it })
        assertTrue("failed translation produces no anchor", first.isEmpty())
        // First cycle showed the skeleton while the request was in flight.
        assertTrue(firstPaint.any { boxes -> boxes.any { it.translatedText.isEmpty() } })
        val callsAfterFirst = waterfall.translateCalls.get()

        val secondPaint = mutableListOf<List<TextBox>>()
        val second = p.present(listOf(region("こんにちは")), frame, 0, 0, onPartial = { secondPaint += it })
        assertTrue(second.isEmpty())
        assertTrue("cooldown skips the failed text without a skeleton flash", secondPaint.isEmpty())
        assertEquals("no immediate retry hammering the backend", callsAfterFirst, waterfall.translateCalls.get())
    }

    @Test
    fun changedTextRetriesImmediately_afterAFailedLine() = runBlocking {
        useBackend("")
        val p = TranslationPresenter(service, displayId = 0)
        p.present(listOf(region("こんにちは")), frame, 0, 0, onPartial = {})
        useBackend("Hello")
        val result = p.present(listOf(region("こんにちは。")), frame, 0, 0, onPartial = {})
        assertEquals(1, result.size)
        assertEquals("Hello", result[0].translatedText)
    }
}
