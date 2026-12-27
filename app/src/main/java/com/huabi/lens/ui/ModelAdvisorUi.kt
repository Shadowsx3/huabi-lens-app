package com.huabi.lens.ui

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import androidx.annotation.StringRes
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.AdvisorAction
import com.huabi.lens.language.AdvisorDomain
import com.huabi.lens.language.AdvisorModel
import com.huabi.lens.language.AdvisorReason
import com.huabi.lens.language.BergamotFacts
import com.huabi.lens.language.LanguagePackCatalogLoader
import com.huabi.lens.language.LlmBackendFacts
import com.huabi.lens.language.ModelAdvisorInput
import com.huabi.lens.language.OcrCandidateFacts
import com.huabi.lens.language.OcrFacts
import com.huabi.lens.language.Recommendation
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageProfiles
import com.huabi.lens.ocr.registry.OcrModelManager
import com.huabi.lens.ocr.registry.OcrPackModelHelper
import com.huabi.lens.ocr.registry.selectionToken
import com.huabi.lens.translation.TranslationBackendRegistry
import com.huabi.lens.translation.bergamot.BergamotModel
import com.huabi.lens.translation.bergamot.BergamotModelManager
import com.huabi.lens.translation.llm.OnDeviceLlmBackend
import com.huabi.lens.translation.llm.humanSize
import java.util.Locale

/**
 * Android glue for [com.huabi.lens.language.ModelAdvisor].
 *
 * Collects the runtime facts the pure recommender needs (device RAM, Bergamot
 * catalog/install state, on-device LLM backend state, OCR engines offered for
 * the current source language) and maps recommendation enums to localized
 * strings. Never starts a download by itself.
 */
fun collectAdvisorInput(ctx: Context, prefs: Prefs): ModelAdvisorInput {
    val app = ctx.applicationContext
    val sourceId = prefs.sourceLangId
    val sourceCode = SourceLanguageProfiles[sourceId].translationCode
    val targetCode = prefs.targetLang
    val catalog = runCatching { LanguagePackCatalogLoader.load(app) }.getOrNull()

    // ── Bergamot: catalog directions + sizes + hash-validated installs ─────
    val supported = LinkedHashSet<String>()
    val directionSizesMb = HashMap<String, Int>()
    catalog?.packs?.forEach { (key, entry) ->
        if (key.startsWith(BergamotModelManager.CATALOG_PREFIX)) {
            val dir = key.removePrefix(BergamotModelManager.CATALOG_PREFIX)
            supported += dir
            directionSizesMb[dir] = ((entry.size + 500_000L) / 1_000_000L).toInt().coerceAtLeast(1)
        }
    }
    val installedDirections = runCatching {
        BergamotModelManager(app).installedDirections()
            .filter { dir ->
                dir in supported &&
                    runCatching { BergamotModel(dir).isInstalled(app) }.getOrDefault(false)
            }
            .toSet()
    }.getOrDefault(emptySet())

    // ── On-device LLM backends (current + retired, so the advisor can
    //    explicitly skip unavailable/deprecated entries) ───────────────────
    val llmStates = listOf(
        Triple("gemma_e2b_mnn", "engine-gemma-4-e2b-mnn", prefs.gemmaE2bEnabled),
        Triple("hymt3_mnn", "engine-hy-mt3-1-8b-mnn", prefs.hyMt3Enabled),
        Triple("qwen35_mnn_2b", "engine-qwen-3-5-2b-mnn", prefs.qwen35Mnn2bEnabled),
        Triple("hymt2_mnn", "engine-hy-mt2-1-8b-mnn", prefs.hyMt2Enabled),
        Triple("hymt_mnn", "engine-hunyuan-mt1-5-1-8b-mnn", prefs.hyMtEnabled),
        Triple("qwen_mnn", "engine-qwen-1-5b-mnn", prefs.qwenMnnEnabled),
    ).map { (id, catalogKey, enabled) ->
        val backend = runCatching { TranslationBackendRegistry.byId(id) as? OnDeviceLlmBackend }.getOrNull()
        val entry = catalog?.packs?.get(catalogKey)
        val deprecated = runCatching { backend?.isDeprecated() == true }.getOrDefault(false) ||
            entry?.deprecated == true
        val installed = runCatching { backend?.isInstalled() == true }.getOrDefault(false)
        LlmBackendFacts(
            id = id,
            installed = installed,
            enabled = enabled,
            available = backend != null && entry != null && !deprecated,
            deprecated = deprecated,
        )
    }

    // ── Device total RAM ───────────────────────────────────────────────────
    val totalMemMb = runCatching {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return@runCatching 0
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        (mi.totalMem / 1_000_000L).toInt().coerceAtLeast(0)
    }.getOrDefault(0)

    // ── OCR engines offered for the current source language ────────────────
    val ocrCandidates = runCatching {
        OcrModelManager.availableBackends(app, sourceId).map { backend ->
            val helpers = backend.packKeys.map { OcrPackModelHelper(it) }
            val bundled = backend.packKeys.isEmpty() || helpers.all { it.isBundled }
            val installed = helpers.all { helper ->
                runCatching { helper.isInstalled(app) }.getOrDefault(bundled)
            }
            val sizeMb = if (bundled) {
                null
            } else {
                val bytes = helpers.sumOf { h ->
                    runCatching { h.expectedSize(app) }.getOrDefault(0L)
                }
                (bytes / 1_000_000L).toInt().takeIf { it > 0 }
            }
            OcrCandidateFacts(
                token = backend.selectionToken,
                installed = installed,
                available = true,
                sizeMb = sizeMb,
                bundled = bundled,
            )
        }
    }.getOrDefault(emptyList())
    val selectedOcr = runCatching {
        OcrModelManager.standardBackend(app, sourceId)?.selectionToken
    }.getOrNull()

    val currentTranslation = runCatching {
        TranslationBackendRegistry.orderedBackends()
            .firstOrNull { it.isUsable(sourceCode, targetCode) }?.id
    }.getOrNull()

    return ModelAdvisorInput(
        sourceLang = sourceCode,
        targetLang = targetCode,
        totalMemMb = totalMemMb,
        is64Bit = Process.is64Bit(),
        bergamot = BergamotFacts(
            supportedDirections = supported,
            installedDirections = installedDirections,
            enabled = prefs.bergamotEnabled,
            directionSizeMb = directionSizesMb,
        ),
        llms = llmStates,
        ocr = OcrFacts(
            candidates = ocrCandidates,
            selectedToken = selectedOcr,
        ),
        currentTranslationBackendId = currentTranslation,
    )
}

@StringRes
fun advisorModelNameRes(model: AdvisorModel): Int = when (model) {
    AdvisorModel.BERGAMOT -> R.string.advisor_model_bergamot
    AdvisorModel.ML_KIT_TRANSLATION -> R.string.advisor_model_mlkit_translation
    AdvisorModel.GEMMA_E2B -> R.string.advisor_model_gemma_e2b
    AdvisorModel.HY_MT3 -> R.string.advisor_model_hymt3
    AdvisorModel.QWEN_35_2B -> R.string.advisor_model_qwen35
    AdvisorModel.MEIKI -> R.string.advisor_model_meiki
    AdvisorModel.PADDLE_OCR -> R.string.advisor_model_paddle
    AdvisorModel.MIDA_VOCR6 -> R.string.advisor_model_mida_vocr6
    AdvisorModel.ML_KIT_OCR -> R.string.advisor_model_mlkit_ocr
}

@StringRes
fun advisorReasonRes(reason: AdvisorReason): Int = when (reason) {
    AdvisorReason.BERGAMOT_ACTIVE -> R.string.advisor_reason_bergamot_active
    AdvisorReason.BERGAMOT_INSTALLED_OFF -> R.string.advisor_reason_bergamot_installed_off
    AdvisorReason.BERGAMOT_MISSING -> R.string.advisor_reason_bergamot_missing
    AdvisorReason.BERGAMOT_MISSING_PIVOT -> R.string.advisor_reason_bergamot_missing_pivot
    AdvisorReason.LLM_GEMMA_MISSING -> R.string.advisor_reason_llm_gemma
    AdvisorReason.LLM_HYMT3_MISSING -> R.string.advisor_reason_llm_hymt3
    AdvisorReason.LLM_QWEN35_MISSING -> R.string.advisor_reason_llm_qwen35
    AdvisorReason.LLM_ACTIVE -> R.string.advisor_reason_llm_active
    AdvisorReason.LLM_INSTALLED_OFF -> R.string.advisor_reason_llm_installed_off
    AdvisorReason.MLKIT_CURRENT_FALLBACK -> R.string.advisor_reason_mlkit_current_fallback
    AdvisorReason.MLKIT_FALLBACK -> R.string.advisor_reason_mlkit_fallback
    AdvisorReason.MLKIT_ONLY_OPTION -> R.string.advisor_reason_mlkit_only
    AdvisorReason.MEIKI_ACTIVE -> R.string.advisor_reason_meiki_active
    AdvisorReason.MEIKI_INSTALLED -> R.string.advisor_reason_meiki_installed
    AdvisorReason.MEIKI_MISSING -> R.string.advisor_reason_meiki_missing
    AdvisorReason.MIDA_ACTIVE -> R.string.advisor_reason_mida_active
    AdvisorReason.MIDA_BUNDLED -> R.string.advisor_reason_mida_bundled
    AdvisorReason.PADDLE_ACTIVE -> R.string.advisor_reason_paddle_active
    AdvisorReason.PADDLE_INSTALLED -> R.string.advisor_reason_paddle_installed
    AdvisorReason.PADDLE_MISSING -> R.string.advisor_reason_paddle_missing
    AdvisorReason.PADDLE_REQUIRED_MISSING -> R.string.advisor_reason_paddle_required_missing
    AdvisorReason.MLKIT_OCR_ACTIVE -> R.string.advisor_reason_mlkit_ocr_active
    AdvisorReason.MLKIT_OCR_PREFERRED -> R.string.advisor_reason_mlkit_ocr_preferred
    AdvisorReason.MLKIT_OCR_FALLBACK -> R.string.advisor_reason_mlkit_ocr_fallback
}

/** Button label for an actionable recommendation, or null for [AdvisorAction.NONE]
 *  (the UI then shows a status tag instead of a button). */
@StringRes
fun advisorActionLabelRes(action: AdvisorAction): Int? = when (action) {
    AdvisorAction.NONE -> null
    AdvisorAction.INSTALL_BERGAMOT,
    AdvisorAction.INSTALL_GEMMA_E2B,
    AdvisorAction.INSTALL_HY_MT3,
    AdvisorAction.INSTALL_QWEN_35_2B,
    -> R.string.advisor_action_download
    AdvisorAction.ENABLE_BERGAMOT,
    AdvisorAction.ENABLE_GEMMA_E2B,
    AdvisorAction.ENABLE_HY_MT3,
    AdvisorAction.ENABLE_QWEN_35_2B,
    -> R.string.advisor_action_turn_on
    AdvisorAction.INSTALL_MEIKI,
    AdvisorAction.INSTALL_PADDLE,
    -> R.string.advisor_action_download_use
    AdvisorAction.USE_MEIKI,
    AdvisorAction.USE_PADDLE,
    AdvisorAction.USE_MIDA_VOCR6,
    AdvisorAction.USE_MLKIT_OCR,
    -> R.string.advisor_action_use
}

/**
 * One concise size/RAM caution line for [rec], or null when nothing extra
 * needs saying (already active, or installed and only waiting to be selected).
 * Download sizes are formatted with the platform's short-file-size formatter
 * so "55 MB" / "1.0 GB" match the rest of Settings.
 */
fun formatAdvisorCaution(ctx: Context, rec: Recommendation): String? {
    if (rec.active) return null
    // An installed model needs no download, so only mention its RAM floor.
    val size = if (rec.installed) {
        null
    } else {
        rec.sizeMb?.let { humanSize(ctx, it.toLong() * 1_000_000L) }
    }
    return when {
        rec.minRamMb != null -> {
            val ramGb = (rec.minRamMb + 999) / 1000
            if (size != null) {
                ctx.getString(R.string.advisor_caution_ram_download, ramGb, size)
            } else {
                ctx.getString(R.string.advisor_caution_ram, ramGb)
            }
        }
        rec.builtIn -> ctx.getString(R.string.advisor_caution_builtin)
        size != null && rec.pivotViaEnglish -> ctx.getString(R.string.advisor_caution_pivot, size)
        size != null && rec.domain == AdvisorDomain.TRANSLATION && !rec.heavy ->
            ctx.getString(R.string.advisor_caution_download_lowmem, size)
        size != null -> ctx.getString(R.string.advisor_caution_download, size)
        else -> null
    }
}

/** Localized, script-qualified name for a source language code (for subtitles). */
fun advisorSourceLanguageName(code: String): String =
    SourceLangId.fromCode(code)?.displayName() ?: code.uppercase(Locale.getDefault())

/** Localized target-language name without script qualifier ("English", "Chinese"). */
fun advisorTargetLanguageName(code: String): String =
    SourceLangId.fromCode(code)?.languageName() ?: code.uppercase(Locale.getDefault())
