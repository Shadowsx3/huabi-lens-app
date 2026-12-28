package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Thai-specific pins for [ModelAdvisor]: language normalization and OCR branch. */
class ThaiModelAdvisorTest {

    private fun facts(ocrCandidates: List<OcrCandidateFacts>, selected: String? = null) =
        ModelAdvisorInput(
            sourceLang = "th",
            targetLang = "en",
            totalMemMb = 4000,
            bergamot = BergamotFacts(),
            llms = emptyList(),
            ocr = OcrFacts(candidates = ocrCandidates, selectedToken = selected),
        )

    @Test fun `thai locale tags normalize to th`() {
        assertEquals("th", ModelAdvisor.normalizeLanguage("th"))
        assertEquals("th", ModelAdvisor.normalizeLanguage("th-TH"))
        assertEquals("th", ModelAdvisor.normalizeLanguage("TH_th"))
        assertEquals("th", ModelAdvisor.normalizeLanguage(" th "))
    }

    @Test fun `thai same language variants need no translation advice`() {
        val result = ModelAdvisor.recommend(
            ModelAdvisorInput(sourceLang = "th-TH", targetLang = "th", totalMemMb = 8000),
        )
        assertTrue(result.languageRecognized)
        assertTrue(result.translation.isEmpty())
    }

    @Test fun `thai ocr offers paddle only with no ml kit floor`() {
        // ML Kit has no Thai OCR model: even if an mlkit candidate is injected,
        // the Thai branch must recommend Paddle only.
        val candidates = listOf(
            OcrCandidateFacts("paddle", installed = true, sizeMb = null, bundled = true),
            OcrCandidateFacts("mlkit", installed = true, bundled = true),
        )
        val installed = ModelAdvisor.recommend(facts(candidates, selected = "paddle"))
        assertEquals(listOf(AdvisorModel.PADDLE_OCR), installed.ocr.map { it.model })
        assertEquals(AdvisorReason.PADDLE_ACTIVE, installed.ocr.single().reason)
        assertEquals(AdvisorAction.NONE, installed.ocr.single().action)

        val missing = ModelAdvisor.recommend(
            facts(
                ocrCandidates = listOf(OcrCandidateFacts("paddle", installed = false, sizeMb = 11)),
                selected = null,
            ),
        )
        assertEquals(listOf(AdvisorModel.PADDLE_OCR), missing.ocr.map { it.model })
        assertEquals(AdvisorReason.PADDLE_REQUIRED_MISSING, missing.ocr.single().reason)
        assertEquals(AdvisorAction.INSTALL_PADDLE, missing.ocr.single().action)

        // 32-bit devices cannot run the native Paddle recognizer; no ML Kit fallback.
        val bit32 = ModelAdvisor.recommend(
            ModelAdvisorInput(
                sourceLang = "th",
                targetLang = "en",
                is64Bit = false,
                ocr = OcrFacts(candidates = candidates, selectedToken = "paddle"),
            ),
        )
        assertTrue(bit32.ocr.isEmpty())

        // Translation still lists ML Kit as the only built-in floor for th->en.
        val translation = ModelAdvisor.recommend(facts(candidates, selected = "paddle"))
        assertEquals(listOf(AdvisorModel.ML_KIT_TRANSLATION), translation.translation.map { it.model })
        assertEquals(AdvisorReason.MLKIT_ONLY_OPTION, translation.translation.single().reason)
        assertTrue(translation.translation.single().active)
    }
}
