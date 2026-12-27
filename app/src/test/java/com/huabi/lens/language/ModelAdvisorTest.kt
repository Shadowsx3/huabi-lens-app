package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for [ModelAdvisor]: no Android classes, no Robolectric.
 * Facts (RAM, install state, OCR candidates) are injected directly.
 */
class ModelAdvisorTest {

    private val llmModels = setOf(
        AdvisorModel.GEMMA_E2B, AdvisorModel.HY_MT3, AdvisorModel.QWEN_35_2B,
    )

    private fun llmStates(
        installed: Set<String> = emptySet(),
        enabled: Set<String> = emptySet(),
        available: Set<String> = setOf("gemma_e2b_mnn", "hymt3_mnn", "qwen35_mnn_2b"),
    ): List<LlmBackendFacts> = listOf(
        "gemma_e2b_mnn" to false,
        "hymt3_mnn" to false,
        "qwen35_mnn_2b" to false,
        "hymt2_mnn" to true,
        "hymt_mnn" to true,
        "qwen_mnn" to true,
    ).map { (id, deprecated) ->
        LlmBackendFacts(
            id = id,
            installed = id in installed,
            enabled = id in enabled,
            available = id in available && !deprecated,
            deprecated = deprecated,
        )
    }

    private fun jaCandidates(
        meikiInstalled: Boolean = false,
        meikiAvailable: Boolean = true,
    ): List<OcrCandidateFacts> = listOf(
        OcrCandidateFacts("meiki", installed = meikiInstalled, available = meikiAvailable, sizeMb = 47),
        OcrCandidateFacts("mida-vocr", installed = true, sizeMb = null, bundled = true),
        OcrCandidateFacts("paddle", installed = true, sizeMb = null, bundled = true),
        OcrCandidateFacts("mlkit", installed = true, bundled = true),
    )

    private fun input(
        source: String = "ja",
        target: String = "en",
        totalMemMb: Int = 4000,
        is64Bit: Boolean = true,
        supported: Set<String> = setOf("ja-en", "en-es", "en-ja", "zh-en", "ko-en"),
        installedDirs: Set<String> = emptySet(),
        bergamotEnabled: Boolean = false,
        directionSizeMb: Map<String, Int> = mapOf("ja-en" to 55, "en-es" to 37),
        llms: List<LlmBackendFacts> = llmStates(),
        ocr: OcrFacts = OcrFacts(candidates = jaCandidates(), selectedToken = "mlkit"),
        currentTranslation: String? = null,
    ) = ModelAdvisorInput(
        sourceLang = source,
        targetLang = target,
        totalMemMb = totalMemMb,
        is64Bit = is64Bit,
        bergamot = BergamotFacts(supported, installedDirs, bergamotEnabled, directionSizeMb),
        llms = llms,
        ocr = ocr,
        currentTranslationBackendId = currentTranslation,
    )

    // ── Language normalization ────────────────────────────────────────────

    @Test fun languageCodesNormalizeToPrimarySubtag() {
        assertEquals("ja", ModelAdvisor.normalizeLanguage("ja-JP"))
        assertEquals("zh", ModelAdvisor.normalizeLanguage("zh-Hant"))
        assertEquals("zh", ModelAdvisor.normalizeLanguage("zh_TW"))
        assertEquals("pt", ModelAdvisor.normalizeLanguage("pt-BR"))
        assertEquals("no", ModelAdvisor.normalizeLanguage("nb"))
        assertEquals("en", ModelAdvisor.normalizeLanguage(" EN "))
        assertNull(ModelAdvisor.normalizeLanguage(""))
        assertNull(ModelAdvisor.normalizeLanguage("   "))
        assertNull(ModelAdvisor.normalizeLanguage("xx"))
        assertNull(ModelAdvisor.normalizeLanguage(null))
    }

    @Test fun bergamotDirectionsMirrorEnglishPivotRule() {
        val supported = setOf("ja-en", "en-es", "en-ja")
        assertEquals(listOf("ja-en"), ModelAdvisor.requiredBergamotDirections("ja", "en", supported))
        assertEquals(listOf("ja-en", "en-es"), ModelAdvisor.requiredBergamotDirections("ja", "es", supported))
        assertNull(ModelAdvisor.requiredBergamotDirections("ja", "ja", supported))
        assertNull(ModelAdvisor.requiredBergamotDirections("pl", "en", supported))
    }

    // ── RAM gating for on-device LLMs ─────────────────────────────────────

    @Test fun lowRamDeviceExcludesHeavyLlms() {
        val result = ModelAdvisor.recommend(input(totalMemMb = 4000, llms = llmStates()))
        assertEquals(
            listOf(AdvisorModel.BERGAMOT, AdvisorModel.ML_KIT_TRANSLATION),
            result.translation.map { it.model },
        )
        assertTrue(result.translation.none { it.model in llmModels })
        assertTrue(result.translation.none { it.heavy })
        assertTrue(result.ocr.isNotEmpty())
    }

    @Test fun unknownRamAnd32BitExcludeHeavyLlms() {
        val unknownRam = ModelAdvisor.recommend(input(totalMemMb = 0, llms = llmStates()))
        assertTrue(unknownRam.translation.none { it.model in llmModels })

        val bit32 = ModelAdvisor.recommend(input(totalMemMb = 12000, is64Bit = false, llms = llmStates()))
        assertTrue(bit32.translation.none { it.model in llmModels })
        // Bergamot's native engine is arm64-only too, so only the ML Kit floor remains.
        assertEquals(listOf(AdvisorModel.ML_KIT_TRANSLATION), bit32.translation.map { it.model })
    }

    @Test fun highRamDeviceIncludesTranslationLlmOptions() {
        val result = ModelAdvisor.recommend(
            input(
                totalMemMb = 8000,
                installedDirs = setOf("ja-en"),
                bergamotEnabled = true,
                llms = llmStates(),
            ),
        )
        assertEquals(
            listOf(
                AdvisorModel.BERGAMOT,
                AdvisorModel.GEMMA_E2B,
                AdvisorModel.HY_MT3,
                AdvisorModel.QWEN_35_2B,
                AdvisorModel.ML_KIT_TRANSLATION,
            ),
            result.translation.map { it.model },
        )
        assertEquals(listOf(1, 2, 3, 4, 5), result.translation.map { it.rank })

        val llmRecs = result.translation.filter { it.model in llmModels }
        assertEquals(3, llmRecs.size)
        for (rec in llmRecs) {
            assertTrue("$rec must be marked heavy", rec.heavy)
            assertTrue("$rec must be marked slow", rec.slow)
            assertFalse(rec.installed)
            assertFalse(rec.active)
            assertNotNull(rec.minRamMb)
            assertNotNull(rec.sizeMb)
            assertTrue(rec.minRamMb!! >= ModelAdvisor.HY_MT3_MIN_RAM_MB)
            assertTrue(rec.action.name.startsWith("INSTALL_"))
        }
        val gemma = llmRecs.first { it.model == AdvisorModel.GEMMA_E2B }
        assertEquals(AdvisorReason.LLM_GEMMA_MISSING, gemma.reason)
        assertEquals(AdvisorAction.INSTALL_GEMMA_E2B, gemma.action)
        assertEquals(ModelAdvisor.GEMMA_E2B_MIN_RAM_MB, gemma.minRamMb)
        assertEquals(ModelAdvisor.GEMMA_E2B_SIZE_MB, gemma.sizeMb)

        val hymt = llmRecs.first { it.model == AdvisorModel.HY_MT3 }
        assertEquals(AdvisorReason.LLM_HYMT3_MISSING, hymt.reason)
        assertEquals(AdvisorAction.INSTALL_HY_MT3, hymt.action)
    }

    @Test fun sixGbClassDeviceRanksTranslationSpecialistFirst() {
        // Exactly 6 GB: all three floors are met, but Gemma is not the best fit.
        val atSixGb = ModelAdvisor.recommend(input(totalMemMb = 6000, llms = llmStates()))
        assertEquals(
            listOf(
                AdvisorModel.BERGAMOT,
                AdvisorModel.HY_MT3,
                AdvisorModel.GEMMA_E2B,
                AdvisorModel.QWEN_35_2B,
                AdvisorModel.ML_KIT_TRANSLATION,
            ),
            atSixGb.translation.map { it.model },
        )
        // Android 6 GB phones report ~5.5 GB total: only the 5 GB-floor Hy-MT3 fits.
        val realSixGb = ModelAdvisor.recommend(input(totalMemMb = 5500, llms = llmStates()))
        assertEquals(
            listOf(
                AdvisorModel.BERGAMOT,
                AdvisorModel.HY_MT3,
                AdvisorModel.ML_KIT_TRANSLATION,
            ),
            realSixGb.translation.map { it.model },
        )
    }

    @Test fun llmInstalledAndEnabledStatesDriveAction() {
        val installedOff = ModelAdvisor.recommend(
            input(
                totalMemMb = 5500,
                llms = llmStates(installed = setOf("hymt3_mnn")),
            ),
        )
        val offRec = installedOff.translation.first { it.model == AdvisorModel.HY_MT3 }
        assertTrue(offRec.installed)
        assertFalse(offRec.active)
        assertEquals(AdvisorReason.LLM_INSTALLED_OFF, offRec.reason)
        assertEquals(AdvisorAction.ENABLE_HY_MT3, offRec.action)

        val active = ModelAdvisor.recommend(
            input(
                totalMemMb = 5500,
                llms = llmStates(installed = setOf("hymt3_mnn"), enabled = setOf("hymt3_mnn")),
                currentTranslation = "hymt3_mnn",
            ),
        )
        val onRec = active.translation.first { it.model == AdvisorModel.HY_MT3 }
        assertTrue(onRec.installed)
        assertTrue(onRec.active)
        assertEquals(AdvisorReason.LLM_ACTIVE, onRec.reason)
        assertEquals(AdvisorAction.NONE, onRec.action)
    }

    @Test fun unavailableDeprecatedAndUnknownLlmsAreNeverRecommended() {
        // All current LLMs marked unavailable / deprecated.
        val llms = llmStates().map { it.copy(available = false, deprecated = true) }
        val result = ModelAdvisor.recommend(input(totalMemMb = 12000, llms = llms))
        assertTrue(result.translation.none { it.model in llmModels })
        assertEquals(
            listOf(AdvisorModel.BERGAMOT, AdvisorModel.ML_KIT_TRANSLATION),
            result.translation.map { it.model },
        )

        // A model state the advisor does not know is ignored as well.
        val unknown = listOf(
            LlmBackendFacts("some_future_model", installed = false, available = true),
        )
        val unknownResult = ModelAdvisor.recommend(input(totalMemMb = 12000, llms = unknown))
        assertTrue(unknownResult.translation.none { it.model in llmModels })
    }

    // ── Bergamot installed / missing / pivot ──────────────────────────────

    @Test fun bergamotMissingOffersInstallWithSize() {
        val result = ModelAdvisor.recommend(input(totalMemMb = 4000))
        val rec = result.translation.first { it.model == AdvisorModel.BERGAMOT }
        assertEquals(1, rec.rank)
        assertEquals(AdvisorReason.BERGAMOT_MISSING, rec.reason)
        assertEquals(AdvisorAction.INSTALL_BERGAMOT, rec.action)
        assertFalse(rec.installed)
        assertFalse(rec.active)
        assertFalse(rec.heavy)
        assertEquals(55, rec.sizeMb)
        assertFalse(rec.pivotViaEnglish)
    }

    @Test fun bergamotInstalledOffPromptsEnableAndActiveNeedsNoButton() {
        val off = ModelAdvisor.recommend(
            input(installedDirs = setOf("ja-en"), bergamotEnabled = false),
        ).translation.first { it.model == AdvisorModel.BERGAMOT }
        assertTrue(off.installed)
        assertFalse(off.active)
        assertEquals(AdvisorReason.BERGAMOT_INSTALLED_OFF, off.reason)
        assertEquals(AdvisorAction.ENABLE_BERGAMOT, off.action)

        val on = ModelAdvisor.recommend(
            input(installedDirs = setOf("ja-en"), bergamotEnabled = true),
        ).translation.first { it.model == AdvisorModel.BERGAMOT }
        assertTrue(on.installed)
        assertTrue(on.active)
        assertEquals(AdvisorReason.BERGAMOT_ACTIVE, on.reason)
        assertEquals(AdvisorAction.NONE, on.action)
    }

    @Test fun bergamotPivotNeedsBothDirectionsAndSumsSizes() {
        val partial = ModelAdvisor.recommend(
            input(
                target = "es",
                supported = setOf("ja-en", "en-es"),
                installedDirs = setOf("ja-en"),
                directionSizeMb = mapOf("ja-en" to 55, "en-es" to 37),
            ),
        ).translation.first { it.model == AdvisorModel.BERGAMOT }
        assertTrue(partial.pivotViaEnglish)
        assertFalse(partial.installed)
        assertEquals(AdvisorReason.BERGAMOT_MISSING_PIVOT, partial.reason)
        assertEquals(AdvisorAction.INSTALL_BERGAMOT, partial.action)
        assertEquals(92, partial.sizeMb)

        val complete = ModelAdvisor.recommend(
            input(
                target = "es",
                supported = setOf("ja-en", "en-es"),
                installedDirs = setOf("ja-en", "en-es"),
                bergamotEnabled = true,
                directionSizeMb = mapOf("ja-en" to 55, "en-es" to 37),
            ),
        ).translation.first { it.model == AdvisorModel.BERGAMOT }
        assertTrue(complete.installed)
        assertTrue(complete.active)
        assertEquals(AdvisorReason.BERGAMOT_ACTIVE, complete.reason)
    }

    @Test fun unsupportedBergamotPairIsNotRecommended() {
        val result = ModelAdvisor.recommend(
            input(source = "pl", target = "en", supported = setOf("ja-en", "en-es")),
        )
        assertTrue(result.translation.none { it.model == AdvisorModel.BERGAMOT })
        assertEquals(listOf(AdvisorModel.ML_KIT_TRANSLATION), result.translation.map { it.model })
        val mlKit = result.translation.single()
        assertEquals(AdvisorReason.MLKIT_ONLY_OPTION, mlKit.reason)
        assertTrue(mlKit.active)
        assertTrue(mlKit.builtIn)
    }

    @Test fun mlKitFallbackNoteReflectsCurrentBackend() {
        val onMlKit = ModelAdvisor.recommend(
            input(installedDirs = setOf("ja-en"), bergamotEnabled = false, currentTranslation = "mlkit"),
        ).translation.last()
        assertEquals(AdvisorModel.ML_KIT_TRANSLATION, onMlKit.model)
        assertEquals(AdvisorReason.MLKIT_CURRENT_FALLBACK, onMlKit.reason)
        assertTrue(onMlKit.active)
        assertEquals(AdvisorAction.NONE, onMlKit.action)

        val behindBetter = ModelAdvisor.recommend(
            input(installedDirs = setOf("ja-en"), bergamotEnabled = true, currentTranslation = "bergamot"),
        ).translation.last()
        assertEquals(AdvisorReason.MLKIT_FALLBACK, behindBetter.reason)
        assertFalse(behindBetter.active)
        assertEquals(AdvisorAction.NONE, behindBetter.action)
    }

    // ── OCR: installed vs missing, ordering, active state ────────────────

    @Test fun japaneseMissingMeikiIsRankedFirstForReading() {
        val result = ModelAdvisor.recommend(
            input(
                source = "ja",
                ocr = OcrFacts(candidates = jaCandidates(meikiInstalled = false), selectedToken = "mida-vocr"),
            ),
        )
        assertEquals(
            listOf(AdvisorModel.MEIKI, AdvisorModel.MIDA_VOCR6, AdvisorModel.PADDLE_OCR, AdvisorModel.ML_KIT_OCR),
            result.ocr.map { it.model },
        )
        assertEquals(listOf(1, 2, 3, 4), result.ocr.map { it.rank })

        val meiki = result.ocr[0]
        assertEquals(AdvisorReason.MEIKI_MISSING, meiki.reason)
        assertEquals(AdvisorAction.INSTALL_MEIKI, meiki.action)
        assertEquals("meiki", meiki.ocrToken)
        assertEquals(47, meiki.sizeMb)
        assertFalse(meiki.installed)

        val mida = result.ocr[1]
        assertEquals(AdvisorReason.MIDA_ACTIVE, mida.reason)
        assertEquals(AdvisorAction.NONE, mida.action)
        assertTrue(mida.active)
        assertTrue(mida.builtIn)
        assertNull(mida.sizeMb)

        val paddle = result.ocr[2]
        assertEquals(AdvisorReason.PADDLE_INSTALLED, paddle.reason)
        assertEquals(AdvisorAction.USE_PADDLE, paddle.action)
        assertEquals("paddle", paddle.ocrToken)
        assertTrue(paddle.builtIn)

        val mlKit = result.ocr[3]
        assertEquals(AdvisorReason.MLKIT_OCR_FALLBACK, mlKit.reason)
        assertEquals(AdvisorAction.USE_MLKIT_OCR, mlKit.action)
        assertTrue(mlKit.builtIn)
        assertTrue(mlKit.installed)
    }

    @Test fun japaneseInstalledAndSelectedMeikiStates() {
        val installedNotSelected = ModelAdvisor.recommend(
            input(
                source = "ja",
                ocr = OcrFacts(candidates = jaCandidates(meikiInstalled = true), selectedToken = "mlkit"),
            ),
        ).ocr
        val installedMeiki = installedNotSelected[0]
        assertEquals(AdvisorModel.MEIKI, installedMeiki.model)
        assertTrue(installedMeiki.installed)
        assertFalse(installedMeiki.active)
        assertEquals(AdvisorReason.MEIKI_INSTALLED, installedMeiki.reason)
        assertEquals(AdvisorAction.USE_MEIKI, installedMeiki.action)
        assertEquals(AdvisorReason.MLKIT_OCR_ACTIVE, installedNotSelected.last().reason)
        assertEquals(AdvisorAction.NONE, installedNotSelected.last().action)

        val selected = ModelAdvisor.recommend(
            input(
                source = "ja",
                ocr = OcrFacts(candidates = jaCandidates(meikiInstalled = true), selectedToken = "meiki"),
            ),
        ).ocr
        val activeMeiki = selected[0]
        assertTrue(activeMeiki.active)
        assertTrue(activeMeiki.installed)
        assertEquals(AdvisorReason.MEIKI_ACTIVE, activeMeiki.reason)
        assertEquals(AdvisorAction.NONE, activeMeiki.action)
        assertEquals(AdvisorReason.MIDA_BUNDLED, selected[1].reason)
        assertEquals(AdvisorAction.USE_MIDA_VOCR6, selected[1].action)
    }

    @Test fun unavailableOcrEnginesAnd32BitAreRespected() {
        val noMeiki = ModelAdvisor.recommend(
            input(
                source = "ja",
                ocr = OcrFacts(candidates = jaCandidates(meikiAvailable = false), selectedToken = "mida-vocr"),
            ),
        ).ocr
        assertTrue(noMeiki.none { it.model == AdvisorModel.MEIKI })
        assertEquals(AdvisorModel.MIDA_VOCR6, noMeiki.first().model)

        // 32-bit: MNN engines (Meiki, Paddle) are skipped; bundled Mida + ML Kit stay.
        val bit32 = ModelAdvisor.recommend(
            input(
                source = "ja",
                is64Bit = false,
                ocr = OcrFacts(candidates = jaCandidates(meikiInstalled = true), selectedToken = "mida-vocr"),
            ),
        ).ocr
        assertEquals(
            listOf(AdvisorModel.MIDA_VOCR6, AdvisorModel.ML_KIT_OCR),
            bit32.map { it.model },
        )
    }

    @Test fun chineseAndKoreanRankPaddleFirst() {
        val zhCandidates = listOf(
            OcrCandidateFacts("paddle", installed = true, bundled = true),
            OcrCandidateFacts("mlkit", installed = true, bundled = true),
        )
        val zh = ModelAdvisor.recommend(
            input(
                source = "zh-Hant",
                target = "en",
                ocr = OcrFacts(candidates = zhCandidates, selectedToken = "mlkit"),
            ),
        )
        assertTrue(zh.languageRecognized)
        assertEquals(
            listOf(AdvisorModel.PADDLE_OCR, AdvisorModel.ML_KIT_OCR),
            zh.ocr.map { it.model },
        )
        assertEquals(AdvisorReason.PADDLE_INSTALLED, zh.ocr[0].reason)
        assertEquals(AdvisorAction.USE_PADDLE, zh.ocr[0].action)

        val koCandidates = listOf(
            OcrCandidateFacts("paddle", installed = false, sizeMb = 13),
            OcrCandidateFacts("mlkit", installed = true, bundled = true),
        )
        val ko = ModelAdvisor.recommend(
            input(
                source = "ko",
                target = "en",
                ocr = OcrFacts(candidates = koCandidates, selectedToken = "mlkit"),
            ),
        )
        assertEquals(
            listOf(AdvisorModel.PADDLE_OCR, AdvisorModel.ML_KIT_OCR),
            ko.ocr.map { it.model },
        )
        val paddle = ko.ocr[0]
        assertEquals(AdvisorReason.PADDLE_MISSING, paddle.reason)
        assertEquals(AdvisorAction.INSTALL_PADDLE, paddle.action)
        assertEquals(13, paddle.sizeMb)
        assertEquals(AdvisorReason.MLKIT_OCR_ACTIVE, ko.ocr[1].reason)

        // Fast tier selected still counts as PaddleOCR being in use.
        val fast = ModelAdvisor.recommend(
            input(
                source = "zh",
                target = "en",
                ocr = OcrFacts(
                    candidates = listOf(
                        OcrCandidateFacts("paddle", installed = true, bundled = true),
                        OcrCandidateFacts("paddle-fast", installed = true, bundled = true),
                        OcrCandidateFacts("mlkit", installed = true, bundled = true),
                    ),
                    selectedToken = "paddle-fast",
                ),
            ),
        ).ocr
        val paddleRec = fast.first { it.model == AdvisorModel.PADDLE_OCR }
        assertTrue(paddleRec.active)
        assertEquals(AdvisorReason.PADDLE_ACTIVE, paddleRec.reason)
        assertEquals(AdvisorAction.NONE, paddleRec.action)
    }

    @Test fun latinAndNoFloorLanguagesPickTheRightDefault() {
        val latinCandidates = listOf(
            OcrCandidateFacts("paddle", installed = true, bundled = true),
            OcrCandidateFacts("mlkit", installed = true, bundled = true),
        )
        val es = ModelAdvisor.recommend(
            input(source = "es", target = "en", ocr = OcrFacts(latinCandidates, selectedToken = "paddle")),
        ).ocr
        assertEquals(listOf(AdvisorModel.PADDLE_OCR, AdvisorModel.ML_KIT_OCR), es.map { it.model })
        assertEquals(AdvisorReason.PADDLE_ACTIVE, es[0].reason)

        // VI/TR/PL prefer ML Kit for their special letters.
        val vi = ModelAdvisor.recommend(
            input(
                source = "vi",
                target = "en",
                ocr = OcrFacts(latinCandidates, selectedToken = "paddle"),
            ),
        ).ocr
        assertEquals(listOf(AdvisorModel.ML_KIT_OCR, AdvisorModel.PADDLE_OCR), vi.map { it.model })
        assertEquals(AdvisorReason.MLKIT_OCR_PREFERRED, vi[0].reason)
        assertEquals(AdvisorAction.USE_MLKIT_OCR, vi[0].action)

        // Russian has no ML Kit floor: Paddle is the only reader and must be downloaded.
        val ru = ModelAdvisor.recommend(
            input(
                source = "ru",
                target = "en",
                ocr = OcrFacts(
                    candidates = listOf(OcrCandidateFacts("paddle", installed = false, sizeMb = 11)),
                    selectedToken = null,
                ),
            ),
        ).ocr
        assertEquals(listOf(AdvisorModel.PADDLE_OCR), ru.map { it.model })
        assertEquals(AdvisorReason.PADDLE_REQUIRED_MISSING, ru.single().reason)
        assertEquals(AdvisorAction.INSTALL_PADDLE, ru.single().action)

        // Hindi only has the ML Kit Devanagari floor.
        val hi = ModelAdvisor.recommend(
            input(
                source = "hi",
                target = "en",
                ocr = OcrFacts(
                    candidates = listOf(OcrCandidateFacts("mlkit", installed = true, bundled = true)),
                    selectedToken = "mlkit",
                ),
            ),
        ).ocr
        assertEquals(listOf(AdvisorModel.ML_KIT_OCR), hi.map { it.model })
        assertEquals(AdvisorReason.MLKIT_OCR_ACTIVE, hi.single().reason)
    }

    // ── Empty / unknown language fallback ────────────────────────────────

    @Test fun emptyOrUnknownLanguageFallsBackToBuiltInNoteOnly() {
        for ((source, target) in listOf("" to "en", "xx" to "yy", "  " to "")) {
            val result = ModelAdvisor.recommend(
                input(
                    source = source,
                    target = target,
                    totalMemMb = 12000,
                    llms = llmStates(),
                    ocr = OcrFacts(candidates = jaCandidates(meikiInstalled = true), selectedToken = "meiki"),
                ),
            )
            assertFalse(result.languageRecognized)
            assertEquals(listOf(AdvisorModel.ML_KIT_TRANSLATION), result.translation.map { it.model })
            assertEquals(AdvisorReason.MLKIT_ONLY_OPTION, result.translation.single().reason)
            assertEquals(AdvisorAction.NONE, result.translation.single().action)
            assertTrue(result.translation.single().builtIn)
            assertTrue(result.ocr.isEmpty())
        }
    }

    @Test fun knownSourceWithUnknownTargetStillGivesOcrAdviceForSource() {
        val result = ModelAdvisor.recommend(
            input(
                source = "ja",
                target = "zz",
                ocr = OcrFacts(candidates = jaCandidates(meikiInstalled = true), selectedToken = "meiki"),
            ),
        )
        assertFalse(result.languageRecognized)
        assertEquals(listOf(AdvisorModel.ML_KIT_TRANSLATION), result.translation.map { it.model })
        assertEquals(AdvisorModel.MEIKI, result.ocr.first().model)
    }

    @Test fun sameSourceAndTargetNeedsNoTranslationAdvice() {
        val result = ModelAdvisor.recommend(
            input(
                source = "ja",
                target = "ja",
                totalMemMb = 8000,
                llms = llmStates(),
                ocr = OcrFacts(candidates = jaCandidates(), selectedToken = "mlkit"),
            ),
        )
        assertTrue(result.languageRecognized)
        assertTrue(result.translation.isEmpty())
        assertEquals(AdvisorModel.MEIKI, result.ocr.first().model)
    }
}
