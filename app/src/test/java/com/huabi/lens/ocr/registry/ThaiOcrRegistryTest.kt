package com.huabi.lens.ocr.registry

import com.huabi.lens.language.OcrBackend
import com.huabi.lens.language.SourceLangId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Thai has no ML Kit floor: its only OCR is the arm64-only `paddle-rec-thai`
 * pack, offered as accurate + fast tiers over the same pack key. These pins
 * cover the selection/readiness/rescue rules for that no-floor shape.
 */
class ThaiOcrRegistryTest {

    private val accurate = OcrBackend.Paddle("paddle-rec-thai")
    private val fast = OcrBackend.Paddle("paddle-rec-thai", fast = true)

    @Test
    fun thaiHasNoMlKitFloorAndResolvesToThaiPaddleTiers() {
        assertFalse(OcrModelManager.hasMlKitFloor(SourceLangId.TH))
        assertEquals(
            listOf(accurate, fast),
            com.huabi.lens.language.SourceLanguageProfiles[SourceLangId.TH].ocrBackends,
        )
    }

    @Test
    fun thaiSelectionPrefersStoredTokenThenInstalledAccurateTier() {
        val available = listOf(accurate, fast)
        assertEquals(
            accurate,
            OcrModelManager.resolveSelectedBackend(available, token = null, mlKitFloor = null, isInstalled = { true }),
        )
        assertEquals(
            fast,
            OcrModelManager.resolveSelectedBackend(available, token = "paddle-fast", mlKitFloor = null, isInstalled = { true }),
        )
        // A stale token falls back to the installed accurate tier.
        assertEquals(
            accurate,
            OcrModelManager.resolveSelectedBackend(available, token = "stale", mlKitFloor = null, isInstalled = { true }),
        )
        // Nothing deliverable and no floor → null (32-bit / unavailable runtime).
        assertNull(
            OcrModelManager.resolveSelectedBackend(emptyList(), token = null, mlKitFloor = null, isInstalled = { false }),
        )
    }

    @Test
    fun thaiReadinessRequiresThePaddlePack() {
        assertTrue(
            OcrModelManager.requiredOcrReady(hasFloor = false, selected = accurate, isInstalled = { true }),
        )
        assertFalse(
            OcrModelManager.requiredOcrReady(hasFloor = false, selected = accurate, isInstalled = { false }),
        )
        assertFalse(
            OcrModelManager.requiredOcrReady(hasFloor = false, selected = null, isInstalled = { true }),
        )
    }

    @Test
    fun thaiSlowRescueOffersTheFastTier() {
        assertEquals(
            fast,
            OcrModelManager.slowOcrRescue(listOf(accurate, fast), selected = accurate, mlKitFloor = null),
        )
        assertNull(OcrModelManager.slowOcrRescue(listOf(accurate, fast), selected = fast, mlKitFloor = null))
    }
}
