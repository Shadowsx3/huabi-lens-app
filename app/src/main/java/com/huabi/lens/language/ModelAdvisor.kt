package com.huabi.lens.language

import java.util.Locale

/**
 * Pure, Android-free "suggest good models" recommender for on-device
 * translation and OCR.
 *
 * The advisor never touches disk, Prefs, the registry or Android APIs: every
 * fact it reasons about (device RAM, ABI, Bergamot direction install state,
 * on-device LLM backend state, offered OCR engines) arrives in
 * [ModelAdvisorInput]. That keeps the ranking deterministic and unit-testable,
 * and keeps every user-visible piece of copy in the UI layer (the result only
 * carries stable [AdvisorModel] / [AdvisorReason] / [AdvisorAction] enums plus
 * numeric facts such as download size and RAM floor).
 *
 * Rules of honesty:
 *  - A model is never offered when it is unavailable, deprecated, not 64-bit
 *    when its runtime needs arm64, or heavier than the device's total RAM.
 *  - Unknown/blank language codes produce only the built-in fallback note and
 *    no OCR advice, never a guessed model.
 *  - On-device LLMs are always flagged heavy + slow so the UI can show their
 *    RAM/download cost next to the recommendation.
 */
object ModelAdvisor {

    /** Fallback download size for one Bergamot direction when the caller did
     *  not inject catalog sizes (real directions are ~21-55 MB). */
    const val DEFAULT_BERGAMOT_DIRECTION_MB: Int = 50

    /** Total RAM (MB) at which the heaviest LLM (Gemma 4 E2B, ~2.9 GB download,
     *  6 GB floor) is ranked above the smaller translation specialist. Android
     *  reports ~7.3-7.8 GB total on an 8 GB phone and ~5.5-5.9 GB on a 6 GB one,
     *  so 7000 MB separates the two device classes instead of the nominal 8 GB. */
    const val COMFORTABLE_LLM_RAM_MB: Int = 7000

    const val GEMMA_E2B_MIN_RAM_MB: Int = 6000
    const val HY_MT3_MIN_RAM_MB: Int = 5000
    const val QWEN_35_2B_MIN_RAM_MB: Int = 6000

    const val GEMMA_E2B_SIZE_MB: Int = 2887
    const val HY_MT3_SIZE_MB: Int = 1014
    const val QWEN_35_2B_SIZE_MB: Int = 1381

    private const val ID_GEMMA_E2B = "gemma_e2b_mnn"
    private const val ID_HY_MT3 = "hymt3_mnn"
    private const val ID_QWEN_35_2B = "qwen35_mnn_2b"

    private val KNOWN_LANGS: Set<String> = setOf(
        "ja", "en", "zh", "es", "fr", "de", "it", "pt", "nl", "tr", "vi", "id",
        "sv", "da", "no", "fi", "hu", "ro", "ca", "ko", "ru", "ar", "th", "hi", "pl",
    )

    private val LATIN_LANGS: Set<String> = setOf(
        "en", "es", "fr", "de", "it", "pt", "nl", "sv", "da", "no", "fi", "hu",
        "ro", "ca", "id", "vi", "tr", "pl",
    )

    /** Languages whose special letters PaddleOCR's shared Latin recognizer
     *  handles less reliably, so ML Kit is the preferred default (mirrors the
     *  priority list in SourceLanguageProfile.ocrBackends). */
    private val MLKIT_PREFERRED_LATIN: Set<String> = setOf("vi", "tr", "pl")

    private data class LlmSpec(
        val id: String,
        val model: AdvisorModel,
        val order: Int,
        val minRamMb: Int,
        val sizeMb: Int,
        val missingReason: AdvisorReason,
        val installAction: AdvisorAction,
        val enableAction: AdvisorAction,
    )

    private val LLM_SPECS: List<LlmSpec> = listOf(
        LlmSpec(
            id = ID_GEMMA_E2B,
            model = AdvisorModel.GEMMA_E2B,
            order = 0,
            minRamMb = GEMMA_E2B_MIN_RAM_MB,
            sizeMb = GEMMA_E2B_SIZE_MB,
            missingReason = AdvisorReason.LLM_GEMMA_MISSING,
            installAction = AdvisorAction.INSTALL_GEMMA_E2B,
            enableAction = AdvisorAction.ENABLE_GEMMA_E2B,
        ),
        LlmSpec(
            id = ID_HY_MT3,
            model = AdvisorModel.HY_MT3,
            order = 1,
            minRamMb = HY_MT3_MIN_RAM_MB,
            sizeMb = HY_MT3_SIZE_MB,
            missingReason = AdvisorReason.LLM_HYMT3_MISSING,
            installAction = AdvisorAction.INSTALL_HY_MT3,
            enableAction = AdvisorAction.ENABLE_HY_MT3,
        ),
        LlmSpec(
            id = ID_QWEN_35_2B,
            model = AdvisorModel.QWEN_35_2B,
            order = 2,
            minRamMb = QWEN_35_2B_MIN_RAM_MB,
            sizeMb = QWEN_35_2B_SIZE_MB,
            missingReason = AdvisorReason.LLM_QWEN35_MISSING,
            installAction = AdvisorAction.INSTALL_QWEN_35_2B,
            enableAction = AdvisorAction.ENABLE_QWEN_35_2B,
        ),
    )

    /**
     * Primary language subtag of [code] when it is one of the app's
     * languages, else null. Region/script subtags are stripped and aliases
     * folded (`zh-Hant`, `zh_TW`, `pt-BR`, `ja-JP` -> `zh`, `zh`, `pt`, `ja`).
     */
    fun normalizeLanguage(code: String?): String? {
        val raw = code?.trim()?.lowercase(Locale.ROOT) ?: return null
        if (raw.isEmpty()) return null
        val primary = raw.replace('_', '-').substringBefore('-')
        val mapped = when (primary) {
            "nb", "nn" -> "no"
            else -> primary
        }
        return if (mapped in KNOWN_LANGS) mapped else null
    }

    /**
     * Bergamot directions required for [source] -> [target]: one hop when one
     * side is English, two hops through English otherwise, or null when the
     * pair is unsupported / identical. Mirrors BergamotModelManager's rule.
     */
    fun requiredBergamotDirections(
        source: String,
        target: String,
        supportedDirections: Set<String>,
    ): List<String>? {
        val s = normalizeLanguage(source) ?: return null
        val t = normalizeLanguage(target) ?: return null
        if (s == t) return null
        val dirs = when {
            s == "en" -> listOf("en-$t")
            t == "en" -> listOf("$s-en")
            else -> listOf("$s-en", "en-$t")
        }
        return if (dirs.all { it in supportedDirections }) dirs else null
    }

    /** Rank the translation and OCR recommendations for [input]. */
    fun recommend(input: ModelAdvisorInput): AdvisorResult {
        val source = normalizeLanguage(input.sourceLang)
        val target = normalizeLanguage(input.targetLang)
        val translation = when {
            source == null || target == null -> listOf(fallbackOnlyMlKit(input))
            source == target -> emptyList()
            else -> recommendTranslation(input, source, target)
        }
        val ocr = if (source == null) emptyList() else recommendOcr(input, source)
        return AdvisorResult(
            translation = translation,
            ocr = ocr,
            languageRecognized = source != null && target != null,
        )
    }

    private fun fallbackOnlyMlKit(input: ModelAdvisorInput): Recommendation {
        val current = input.currentTranslationBackendId
        val active = current == "mlkit" || current == null
        return Recommendation(
            domain = AdvisorDomain.TRANSLATION,
            model = AdvisorModel.ML_KIT_TRANSLATION,
            rank = 1,
            reason = AdvisorReason.MLKIT_ONLY_OPTION,
            action = AdvisorAction.NONE,
            installed = true,
            active = active,
            builtIn = true,
        )
    }

    private fun recommendTranslation(
        input: ModelAdvisorInput,
        source: String,
        target: String,
    ): List<Recommendation> {
        val out = ArrayList<Recommendation>()
        var rank = 0

        // ── Bergamot: fast, small, low-memory offline NMT ──────────────────
        if (input.is64Bit) {
            val dirs = requiredBergamotDirections(
                source, target, input.bergamot.supportedDirections,
            )
            if (dirs != null) {
                val installed = dirs.all { it in input.bergamot.installedDirections }
                val active = installed && input.bergamot.enabled
                val sizeMb = dirs.sumOf {
                    input.bergamot.directionSizeMb[it] ?: DEFAULT_BERGAMOT_DIRECTION_MB
                }
                val pivot = dirs.size > 1
                val reason = when {
                    active -> AdvisorReason.BERGAMOT_ACTIVE
                    installed -> AdvisorReason.BERGAMOT_INSTALLED_OFF
                    pivot -> AdvisorReason.BERGAMOT_MISSING_PIVOT
                    else -> AdvisorReason.BERGAMOT_MISSING
                }
                val action = when {
                    active -> AdvisorAction.NONE
                    installed -> AdvisorAction.ENABLE_BERGAMOT
                    else -> AdvisorAction.INSTALL_BERGAMOT
                }
                rank++
                out += Recommendation(
                    domain = AdvisorDomain.TRANSLATION,
                    model = AdvisorModel.BERGAMOT,
                    rank = rank,
                    reason = reason,
                    action = action,
                    installed = installed,
                    active = active,
                    sizeMb = sizeMb,
                    pivotViaEnglish = pivot,
                )
            }
        }

        // ── On-device LLMs: only current, available and within RAM ─────────
        if (input.is64Bit && input.totalMemMb > 0) {
            val states = input.llms.associateBy { it.id }
            val eligible = LLM_SPECS.mapNotNull { spec ->
                val state = states[spec.id] ?: return@mapNotNull null
                if (!state.available || state.deprecated) return@mapNotNull null
                if (input.totalMemMb < spec.minRamMb) return@mapNotNull null
                spec to state
            }.sortedWith(
                compareBy({ llmRank(it.first.model, input.totalMemMb) }, { it.first.order }),
            )
            for ((spec, state) in eligible) {
                val active = state.installed && state.enabled
                val reason = when {
                    active -> AdvisorReason.LLM_ACTIVE
                    state.installed -> AdvisorReason.LLM_INSTALLED_OFF
                    else -> spec.missingReason
                }
                val action = when {
                    active -> AdvisorAction.NONE
                    state.installed -> spec.enableAction
                    else -> spec.installAction
                }
                rank++
                out += Recommendation(
                    domain = AdvisorDomain.TRANSLATION,
                    model = spec.model,
                    rank = rank,
                    reason = reason,
                    action = action,
                    installed = state.installed,
                    active = active,
                    heavy = true,
                    slow = true,
                    sizeMb = spec.sizeMb,
                    minRamMb = spec.minRamMb,
                )
            }
        }

        // ── ML Kit: always-on built-in floor, shown as the fallback note ───
        val current = input.currentTranslationBackendId
        val onlyMlKit = out.isEmpty()
        val currentIsMlKit = current == "mlkit" || (current == null && onlyMlKit)
        val fallbackReason = when {
            onlyMlKit -> AdvisorReason.MLKIT_ONLY_OPTION
            currentIsMlKit -> AdvisorReason.MLKIT_CURRENT_FALLBACK
            else -> AdvisorReason.MLKIT_FALLBACK
        }
        rank++
        out += Recommendation(
            domain = AdvisorDomain.TRANSLATION,
            model = AdvisorModel.ML_KIT_TRANSLATION,
            rank = rank,
            reason = fallbackReason,
            action = AdvisorAction.NONE,
            installed = true,
            active = currentIsMlKit,
            builtIn = true,
        )
        return out
    }

    /** On a roomy device Gemma's quality wins; on a 6 GB-class device Hy-MT3's
     *  smaller download and lower RAM floor make it the better first pick. */
    private fun llmRank(model: AdvisorModel, totalMemMb: Int): Int =
        if (totalMemMb >= COMFORTABLE_LLM_RAM_MB) {
            when (model) {
                AdvisorModel.GEMMA_E2B -> 0
                AdvisorModel.HY_MT3 -> 1
                else -> 2
            }
        } else {
            when (model) {
                AdvisorModel.HY_MT3 -> 0
                AdvisorModel.GEMMA_E2B -> 1
                else -> 2
            }
        }

    private fun recommendOcr(input: ModelAdvisorInput, source: String): List<Recommendation> {
        val byToken = input.ocr.candidates
            .filter { it.available }
            .associateBy { it.token.trim().lowercase(Locale.ROOT) }
        val selected = input.ocr.selectedToken?.trim()?.lowercase(Locale.ROOT)
        val out = ArrayList<Recommendation>()

        fun add(
            model: AdvisorModel,
            reason: AdvisorReason,
            action: AdvisorAction,
            token: String,
            sizeMb: Int? = null,
            installed: Boolean = false,
            active: Boolean = false,
            builtIn: Boolean = false,
        ) {
            out += Recommendation(
                domain = AdvisorDomain.OCR,
                model = model,
                rank = out.size + 1,
                reason = reason,
                action = action,
                installed = installed,
                active = active,
                sizeMb = sizeMb?.takeIf { it > 0 },
                builtIn = builtIn,
                ocrToken = token,
            )
        }

        fun paddleCandidate(): OcrCandidateFacts? =
            byToken["paddle"] ?: byToken["paddle-fast"]

        fun addPaddle(noFloor: Boolean) {
            if (!input.is64Bit) return
            val c = paddleCandidate() ?: return
            val active = selected == "paddle" || selected == "paddle-fast"
            val installed = c.installed || c.bundled
            val size = if (c.bundled) null else c.sizeMb
            when {
                active -> add(
                    AdvisorModel.PADDLE_OCR, AdvisorReason.PADDLE_ACTIVE, AdvisorAction.NONE,
                    c.token, size, installed = true, active = true, builtIn = c.bundled,
                )
                installed -> add(
                    AdvisorModel.PADDLE_OCR, AdvisorReason.PADDLE_INSTALLED, AdvisorAction.USE_PADDLE,
                    c.token, size, installed = true, builtIn = c.bundled,
                )
                else -> add(
                    AdvisorModel.PADDLE_OCR,
                    if (noFloor) AdvisorReason.PADDLE_REQUIRED_MISSING else AdvisorReason.PADDLE_MISSING,
                    AdvisorAction.INSTALL_PADDLE,
                    c.token, size, builtIn = c.bundled,
                )
            }
        }

        fun addMlKit(preferred: Boolean = false) {
            if ("mlkit" !in byToken) return
            val active = selected == "mlkit"
            if (active) {
                add(
                    AdvisorModel.ML_KIT_OCR, AdvisorReason.MLKIT_OCR_ACTIVE, AdvisorAction.NONE,
                    "mlkit", installed = true, active = true, builtIn = true,
                )
            } else {
                add(
                    AdvisorModel.ML_KIT_OCR,
                    if (preferred) AdvisorReason.MLKIT_OCR_PREFERRED else AdvisorReason.MLKIT_OCR_FALLBACK,
                    AdvisorAction.USE_MLKIT_OCR,
                    "mlkit", installed = true, builtIn = true,
                )
            }
        }

        when (source) {
            "ja" -> {
                // Meiki: best for Japanese reading (vertical/manga/furigana).
                if (input.is64Bit) {
                    byToken["meiki"]?.let { c ->
                        val active = selected == "meiki"
                        val installed = c.installed
                        val size = if (c.bundled) null else c.sizeMb
                        when {
                            active -> add(
                                AdvisorModel.MEIKI, AdvisorReason.MEIKI_ACTIVE, AdvisorAction.NONE,
                                "meiki", size, installed = true, active = true, builtIn = c.bundled,
                            )
                            installed -> add(
                                AdvisorModel.MEIKI, AdvisorReason.MEIKI_INSTALLED, AdvisorAction.USE_MEIKI,
                                "meiki", size, installed = true, builtIn = c.bundled,
                            )
                            else -> add(
                                AdvisorModel.MEIKI, AdvisorReason.MEIKI_MISSING, AdvisorAction.INSTALL_MEIKI,
                                "meiki", size, builtIn = c.bundled,
                            )
                        }
                    }
                }
                // mida + VOCR6: bundled fast local reader, works on 32-bit too.
                byToken["mida-vocr"]?.let { c ->
                    val active = selected == "mida-vocr"
                    val size = if (c.bundled) null else c.sizeMb
                    if (active) {
                        add(
                            AdvisorModel.MIDA_VOCR6, AdvisorReason.MIDA_ACTIVE, AdvisorAction.NONE,
                            "mida-vocr", size, installed = true, active = true, builtIn = c.bundled,
                        )
                    } else {
                        add(
                            AdvisorModel.MIDA_VOCR6, AdvisorReason.MIDA_BUNDLED, AdvisorAction.USE_MIDA_VOCR6,
                            "mida-vocr", size, installed = true, builtIn = c.bundled,
                        )
                    }
                }
                addPaddle(noFloor = false)
                addMlKit()
            }
            "zh", "ko" -> {
                // PaddleOCR is the strongest reader for Chinese and Korean.
                addPaddle(noFloor = false)
                addMlKit()
            }
            in LATIN_LANGS -> {
                if (source in MLKIT_PREFERRED_LATIN) {
                    // VI/TR/PL: ML Kit handles the special letters more reliably.
                    addMlKit(preferred = true)
                    addPaddle(noFloor = false)
                } else {
                    addPaddle(noFloor = false)
                    addMlKit()
                }
            }
            "ru", "ar", "th" -> {
                // No ML Kit floor for these scripts: Paddle is the only reader.
                addPaddle(noFloor = true)
            }
            "hi" -> addMlKit()
            else -> {
                addPaddle(noFloor = false)
                addMlKit()
            }
        }
        return out
    }
}

/** Which part of the app a recommendation belongs to. */
enum class AdvisorDomain { TRANSLATION, OCR }

/** Stable model identity; the UI maps it to a display name. */
enum class AdvisorModel {
    BERGAMOT,
    ML_KIT_TRANSLATION,
    GEMMA_E2B,
    HY_MT3,
    QWEN_35_2B,
    MEIKI,
    PADDLE_OCR,
    MIDA_VOCR6,
    ML_KIT_OCR,
}

/** What the host screen can do when the user taps a recommendation. [NONE]
 *  means the model is already in use or built in; the UI shows a status tag,
 *  never a dead button. */
enum class AdvisorAction {
    NONE,
    INSTALL_BERGAMOT,
    ENABLE_BERGAMOT,
    INSTALL_GEMMA_E2B,
    ENABLE_GEMMA_E2B,
    INSTALL_HY_MT3,
    ENABLE_HY_MT3,
    INSTALL_QWEN_35_2B,
    ENABLE_QWEN_35_2B,
    INSTALL_MEIKI,
    USE_MEIKI,
    INSTALL_PADDLE,
    USE_PADDLE,
    USE_MIDA_VOCR6,
    USE_MLKIT_OCR,
}

/** Stable reason codes; copy lives in strings_model_advisor.xml. */
enum class AdvisorReason {
    // Translation
    BERGAMOT_ACTIVE,
    BERGAMOT_INSTALLED_OFF,
    BERGAMOT_MISSING,
    BERGAMOT_MISSING_PIVOT,
    LLM_GEMMA_MISSING,
    LLM_HYMT3_MISSING,
    LLM_QWEN35_MISSING,
    LLM_ACTIVE,
    LLM_INSTALLED_OFF,
    MLKIT_CURRENT_FALLBACK,
    MLKIT_FALLBACK,
    MLKIT_ONLY_OPTION,

    // OCR
    MEIKI_ACTIVE,
    MEIKI_INSTALLED,
    MEIKI_MISSING,
    MIDA_ACTIVE,
    MIDA_BUNDLED,
    PADDLE_ACTIVE,
    PADDLE_INSTALLED,
    PADDLE_MISSING,
    PADDLE_REQUIRED_MISSING,
    MLKIT_OCR_ACTIVE,
    MLKIT_OCR_PREFERRED,
    MLKIT_OCR_FALLBACK,
}

/** One ranked recommendation. Pure data: no Android types, no display copy. */
data class Recommendation(
    val domain: AdvisorDomain,
    val model: AdvisorModel,
    /** 1-based position within [AdvisorResult.translation] or [AdvisorResult.ocr]. */
    val rank: Int,
    val reason: AdvisorReason,
    val action: AdvisorAction,
    val installed: Boolean,
    val active: Boolean,
    /** On-device LLM: always needs gigabytes of RAM and is slower than Bergamot. */
    val heavy: Boolean = false,
    val slow: Boolean = false,
    /** Download size in decimal megabytes when a download is relevant. */
    val sizeMb: Int? = null,
    /** Device total-RAM floor in decimal megabytes (heavy on-device models only). */
    val minRamMb: Int? = null,
    val pivotViaEnglish: Boolean = false,
    /** Built into the app / bundled pack: no download needed. */
    val builtIn: Boolean = false,
    /** OcrBackend.selectionToken the action targets, for OCR rows. */
    val ocrToken: String? = null,
)

/** State of one on-device translation LLM backend, supplied by the UI layer. */
data class LlmBackendFacts(
    /** Backend id, e.g. "gemma_e2b_mnn", "hymt3_mnn", "qwen35_mnn_2b". */
    val id: String,
    val installed: Boolean = false,
    val enabled: Boolean = false,
    /** Shippable catalog entry, permitted in this region, not deprecated. */
    val available: Boolean = true,
    val deprecated: Boolean = false,
)

/** Bergamot catalog facts for the current install. Direction keys look like
 *  "ja-en" / "en-es"; sizes are decimal megabytes per direction. */
data class BergamotFacts(
    val supportedDirections: Set<String> = emptySet(),
    val installedDirections: Set<String> = emptySet(),
    val enabled: Boolean = false,
    val directionSizeMb: Map<String, Int> = emptyMap(),
)

/** One OCR engine offered for the current source language. */
data class OcrCandidateFacts(
    /** OcrBackend.selectionToken: "meiki", "mida-vocr", "paddle", "paddle-fast", "mlkit". */
    val token: String,
    val installed: Boolean,
    val available: Boolean = true,
    /** Download size in decimal megabytes; null/0 for built-in/bundled engines. */
    val sizeMb: Int? = null,
    /** Ships inside the APK (no download). */
    val bundled: Boolean = false,
)

data class OcrFacts(
    val candidates: List<OcrCandidateFacts> = emptyList(),
    /** The OCR token that actually resolves for the current language. */
    val selectedToken: String? = null,
)

/** Everything the recommender needs to know, injected so the core stays pure. */
data class ModelAdvisorInput(
    val sourceLang: String,
    val targetLang: String,
    /** Device total RAM in decimal megabytes; 0/unknown excludes heavy LLMs. */
    val totalMemMb: Int = 0,
    /** Whether the process is 64-bit (arm64-only MNN/Bergamot need it). */
    val is64Bit: Boolean = true,
    val bergamot: BergamotFacts = BergamotFacts(),
    val llms: List<LlmBackendFacts> = emptyList(),
    val ocr: OcrFacts = OcrFacts(),
    /** Backend the waterfall would engage first for the pair, if known. */
    val currentTranslationBackendId: String? = null,
)

data class AdvisorResult(
    val translation: List<Recommendation>,
    val ocr: List<Recommendation>,
    val languageRecognized: Boolean,
)
