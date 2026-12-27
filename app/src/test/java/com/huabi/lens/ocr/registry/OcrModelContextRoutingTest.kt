package com.huabi.lens.ocr.registry

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.OcrTokenScope
import com.huabi.lens.Prefs
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ocr.OcrModelPreferences
import com.huabi.lens.ocr.OcrUsageContext
import com.huabi.lens.ocr.core.OcrCapabilities
import com.huabi.lens.ocr.core.OcrEngine
import com.huabi.lens.ocr.core.OcrImage
import com.huabi.lens.ocr.core.OcrOrientationSupport
import com.huabi.lens.ocr.core.RecognizedRegion
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OcrModelContextRoutingTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = Prefs(ctx)
    private val modelPrefs = OcrModelPreferences.from(ctx)

    private object FakeEngine : OcrEngine {
        override val capabilities = OcrCapabilities(
            orientation = OcrOrientationSupport.HORIZONTAL_ONLY,
            emitsCharBoxes = false,
            emitsElementBoxes = false,
            wholeRegionInput = false,
            threadSafe = true,
            selfPreprocesses = true,
            emitsSubLineBoxes = false,
        )
        override suspend fun recognize(image: OcrImage): List<RecognizedRegion> = emptyList()
        override fun close() {}
    }

    @Before
    fun setUp() {
        OcrModelManager.appContext = ctx
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        modelPrefs.clearAll()
    }

    @After
    fun tearDown() {
        modelPrefs.clearAll()
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        OcrModelManager.appContext = null
    }

    private fun resolved(
        scope: OcrTokenScope = OcrTokenScope.GLOBAL,
        context: OcrUsageContext? = null,
    ): String? = OcrModelManager.engineForSelected(
        SourceLangId.JA,
        scope = scope,
        isInstalled = { true },
        build = { FakeEngine },
        context = context,
    )?.first?.selectionToken

    @Test
    fun explicitContextOverride_routesOnlyThatContext() {
        prefs.setOcrBackendToken(SourceLangId.JA, "paddle")
        assertEquals("paddle", resolved())
        assertEquals("paddle", resolved(scope = OcrTokenScope.CAMERA))
        assertEquals("paddle", resolved(scope = OcrTokenScope.IMPORT))

        modelPrefs.setToken(OcrUsageContext.READING, SourceLangId.JA, "paddle-fast")
        assertEquals("paddle-fast", resolved(context = OcrUsageContext.READING))
        assertEquals("paddle", resolved(scope = OcrTokenScope.GLOBAL))
        assertEquals("paddle", resolved(scope = OcrTokenScope.CAMERA))
        assertEquals("paddle", resolved(scope = OcrTokenScope.IMPORT))

        modelPrefs.setToken(OcrUsageContext.GAME_SCAN, SourceLangId.JA, "paddle-fast")
        assertEquals("paddle-fast", resolved(scope = OcrTokenScope.GLOBAL))
        assertEquals("paddle-fast", resolved(context = OcrUsageContext.GAME_SCAN))
        assertEquals("paddle-fast", resolved(context = OcrUsageContext.READING))

        modelPrefs.setToken(OcrUsageContext.READING, SourceLangId.JA, "meiki")
        assertEquals("meiki", resolved(context = OcrUsageContext.READING))
        assertEquals("paddle-fast", resolved(scope = OcrTokenScope.GLOBAL))
        assertEquals("paddle-fast", resolved(scope = OcrTokenScope.CAMERA))
    }

    @Test
    fun cameraAndImportContexts_overrideLegacyTokensAndFallBackToThem() {
        prefs.setOcrBackendToken(SourceLangId.JA, "paddle")
        prefs.setCameraOcrBackendToken(SourceLangId.JA, "paddle-fast")
        prefs.setImportOcrBackendToken(SourceLangId.JA, "meiki")
        assertEquals("paddle-fast", resolved(scope = OcrTokenScope.CAMERA))
        assertEquals("meiki", resolved(scope = OcrTokenScope.IMPORT))

        modelPrefs.setToken(OcrUsageContext.CAMERA, SourceLangId.JA, "paddle")
        assertEquals("paddle", resolved(scope = OcrTokenScope.CAMERA))
        assertEquals("paddle", resolved(context = OcrUsageContext.CAMERA))
        assertEquals("paddle", resolved(scope = OcrTokenScope.GLOBAL))
        assertEquals("meiki", resolved(scope = OcrTokenScope.IMPORT))

        modelPrefs.clear(OcrUsageContext.CAMERA, SourceLangId.JA)
        assertEquals("paddle-fast", resolved(scope = OcrTokenScope.CAMERA))
    }

    @Test
    fun standardBackendAndToken_ignoreContextOverrides() {
        prefs.setOcrBackendToken(SourceLangId.JA, "paddle")
        modelPrefs.setToken(OcrUsageContext.GAME_SCAN, SourceLangId.JA, "paddle-fast")
        assertEquals("paddle", OcrModelManager.standardToken(ctx, SourceLangId.JA, OcrTokenScope.GLOBAL))
        assertEquals("paddle", OcrModelManager.standardBackend(ctx, SourceLangId.JA)?.selectionToken)
        assertEquals("paddle-fast", OcrModelManager.effectiveToken(ctx, SourceLangId.JA, OcrTokenScope.GLOBAL))
    }
}
