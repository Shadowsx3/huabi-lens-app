package com.huabi.lens.ocr

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.huabi.lens.OcrManager
import com.huabi.lens.OcrQualityProfile
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.OcrBackend
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageProfiles
import com.huabi.lens.ocr.registry.OcrModelManager
import com.huabi.lens.ocr.registry.selectionToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val TAG = "OcrProfiles"

/**
 * One user-created OCR profile: a named, reusable setup for a language.
 * [standardToken] is the main reader token (or null to follow the default),
 * [contextTokens] maps [OcrUsageContext.storageKey] to an explicit reader
 * token (absent means inherit the standard selection), and [clarityKey] picks
 * the preprocessing clarity profile.
 */
data class OcrProfile(
    val id: String,
    val name: String,
    val languageCode: String,
    val standardToken: String? = null,
    val contextTokens: Map<String, String> = emptyMap(),
    val clarityKey: String = OcrQualityProfile.STANDARD.key,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

/** Built-in starter profiles offered per language in the OCR catalog. */
enum class OcrProfileTemplate(val id: String, val titleRes: Int, val descriptionRes: Int) {
    GAME_DIALOGUE(
        "game_dialogue",
        R.string.ocr_template_game_title,
        R.string.ocr_template_game_desc,
    ),
    MANGA_VERTICAL(
        "manga_vertical",
        R.string.ocr_template_manga_title,
        R.string.ocr_template_manga_desc,
    ),
    FAST_MENUS(
        "fast_menus",
        R.string.ocr_template_fast_title,
        R.string.ocr_template_fast_desc,
    ),
    LIGHT_ON_DARK(
        "light_on_dark",
        R.string.ocr_template_light_title,
        R.string.ocr_template_light_desc,
    ),
    DARK_ON_LIGHT(
        "dark_on_light",
        R.string.ocr_template_dark_title,
        R.string.ocr_template_dark_desc,
    ),
    SOFT_TEXT(
        "soft_text",
        R.string.ocr_template_soft_title,
        R.string.ocr_template_soft_desc,
    ),
}

object OcrProfileCodec {
    const val VERSION = 1
    const val MAX_NAME = 48

    fun cleanName(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ").take(MAX_NAME)

    fun cleanToken(raw: String?): String? {
        val t = raw?.trim() ?: return null
        if (t.isEmpty() || t.length > OcrModelPreferenceCodec.MAX_TOKEN_LENGTH) return null
        if (t.any { it.isWhitespace() }) return null
        return t
    }

    fun cleanClarity(raw: String?): String =
        OcrQualityProfile.fromKey(raw).key

    fun cleanProfile(profile: OcrProfile, now: Long = System.currentTimeMillis()): OcrProfile? {
        val name = cleanName(profile.name)
        if (name.isEmpty()) return null
        val lang = SourceLangId.fromCode(profile.languageCode)?.code ?: return null
        val contexts = linkedMapOf<String, String>()
        for (context in OcrUsageContext.entries) {
            cleanToken(profile.contextTokens[context.storageKey])?.let { contexts[context.storageKey] = it }
        }
        return profile.copy(
            id = profile.id.ifBlank { UUID.randomUUID().toString() },
            name = name,
            languageCode = lang,
            standardToken = cleanToken(profile.standardToken),
            contextTokens = contexts,
            clarityKey = cleanClarity(profile.clarityKey),
            createdAtMs = if (profile.createdAtMs > 0L) profile.createdAtMs else now,
            updatedAtMs = now,
        )
    }

    fun encode(profiles: List<OcrProfile>): String {
        val root = JSONObject()
        root.put("version", VERSION)
        val arr = JSONArray()
        for (p in profiles) {
            val o = JSONObject()
                .put("id", p.id)
                .put("name", p.name)
                .put("language", p.languageCode)
                .put("standardToken", p.standardToken ?: JSONObject.NULL)
                .put("clarity", p.clarityKey)
                .put("createdAt", p.createdAtMs)
                .put("updatedAt", p.updatedAtMs)
            val ctx = JSONObject()
            for ((k, v) in p.contextTokens) ctx.put(k, v)
            o.put("contexts", ctx)
            arr.put(o)
        }
        root.put("profiles", arr)
        return root.toString()
    }

    fun decode(raw: String?): List<OcrProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("profiles") ?: return emptyList()
        val out = ArrayList<OcrProfile>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val ctxObj = o.optJSONObject("contexts")
            val contexts = LinkedHashMap<String, String>()
            if (ctxObj != null) {
                for (context in OcrUsageContext.entries) {
                    cleanToken(ctxObj.optString(context.storageKey, null))?.let {
                        contexts[context.storageKey] = it
                    }
                }
            }
            val name = cleanName(o.optString("name", ""))
            val lang = SourceLangId.fromCode(o.optString("language", ""))?.code ?: continue
            if (name.isEmpty()) continue
            val profile = OcrProfile(
                id = o.optString("id", "").trim().ifEmpty { UUID.randomUUID().toString() },
                name = name,
                languageCode = lang,
                standardToken = cleanToken(o.optString("standardToken", "").ifBlank { null }),
                contextTokens = contexts,
                clarityKey = cleanClarity(o.optString("clarity", OcrQualityProfile.STANDARD.key)),
                createdAtMs = o.optLong("createdAt", 0L).coerceAtLeast(0L),
                updatedAtMs = o.optLong("updatedAt", 0L).coerceAtLeast(0L),
            )
            out.add(profile)
        }
        return out.distinctBy { it.id }
    }
}

/**
 * Persists user-created OCR profiles + active profile per language in a
 * dedicated SharedPreferences file. All methods are safe to call from any
 * thread; callers should still use IO for file-like work.
 */
class OcrProfileStore private constructor(private val sp: SharedPreferences) {

    fun profiles(): List<OcrProfile> = OcrProfileCodec.decode(sp.getString(KEY_PROFILES, null))

    fun profilesFor(language: SourceLangId): List<OcrProfile> =
        profiles().filter { SourceLangId.fromCode(it.languageCode) == canonical(language) }

    fun profile(id: String): OcrProfile? = profiles().firstOrNull { it.id == id }

    /** Adds or replaces [profile] (new id when blank), returning the saved
     *  profile or null when the name/language is invalid. */
    @Synchronized
    fun save(profile: OcrProfile): OcrProfile? {
        val clean = OcrProfileCodec.cleanProfile(profile) ?: return null
        val list = profiles().toMutableList()
        val index = list.indexOfFirst { it.id == clean.id }
        if (index >= 0) list[index] = clean else list.add(clean)
        sp.edit().putString(KEY_PROFILES, OcrProfileCodec.encode(list)).apply()
        return clean
    }

    @Synchronized
    fun delete(id: String): Boolean {
        val list = profiles().toMutableList()
        val removed = list.removeAll { it.id == id }
        if (!removed) return false
        val editor = sp.edit().putString(KEY_PROFILES, OcrProfileCodec.encode(list))
        for (lang in SourceLangId.entries) {
            if (activeId(lang) == id) editor.remove(activeKey(lang))
        }
        editor.apply()
        return true
    }

    fun activeId(language: SourceLangId): String? {
        val id = sp.getString(activeKey(canonical(language)), null)?.trim().orEmpty()
        return id.ifEmpty { null }
    }

    @Synchronized
    fun setActiveId(language: SourceLangId, id: String?) {
        val editor = sp.edit()
        val key = activeKey(canonical(language))
        if (id.isNullOrBlank()) editor.remove(key) else editor.putString(key, id)
        editor.apply()
    }

    private fun canonical(language: SourceLangId): SourceLangId = when (language) {
        SourceLangId.ZH_HANT -> SourceLangId.ZH_HANT
        else -> language
    }

    private fun activeKey(language: SourceLangId) = "active_${language.code}"

    companion object {
        private const val PREFS_NAME = "ocr_profiles"
        private const val KEY_PROFILES = "profiles_json"

        fun from(ctx: Context): OcrProfileStore = OcrProfileStore(
            ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        )

        /** For tests: a store over an arbitrary SharedPreferences instance. */
        internal fun over(sp: SharedPreferences): OcrProfileStore = OcrProfileStore(sp)
    }
}

/** Reader token / backend helpers for profile editing and summaries. */
object OcrProfileBackends {
    fun backendsFor(language: SourceLangId): List<OcrBackend> =
        SourceLanguageProfiles[language].ocrBackends

    fun backendFor(language: SourceLangId, token: String?): OcrBackend? {
        val t = token?.trim()?.ifEmpty { null } ?: return null
        return backendsFor(language).firstOrNull { it.selectionToken == t }
    }

    fun isValidToken(language: SourceLangId, token: String?): Boolean =
        token == null || backendFor(language, token) != null

    /** Tokens actually offerable on this device for [language], always keeping
     *  the ML Kit floor if present. */
    fun availableTokens(ctx: Context, language: SourceLangId): List<String> =
        OcrModelManager.availableBackends(ctx, language).map { it.selectionToken }.distinct()

    fun bestToken(ctx: Context, language: SourceLangId): String? {
        val available = OcrModelManager.availableBackends(ctx, language)
        return available.firstOrNull()?.selectionToken ?: available.lastOrNull()?.selectionToken
    }

    fun fastToken(ctx: Context, language: SourceLangId): String? {
        val available = OcrModelManager.availableBackends(ctx, language)
        return available.firstOrNull { (it as? OcrBackend.Paddle)?.fast == true }?.selectionToken
            ?: available.firstOrNull { it.packKeys.isEmpty() }?.selectionToken
            ?: available.firstOrNull()?.selectionToken
    }

    /** Builds the token set for a built-in starter template for [language]. */
    fun templateProfile(
        ctx: Context,
        template: OcrProfileTemplate,
        language: SourceLangId,
    ): OcrProfile? {
        val available = OcrModelManager.availableBackends(ctx, language)
        if (available.isEmpty()) return null
        val tokens = available.map { it.selectionToken }
        val best = tokens.firstOrNull() ?: return null
        val fast = fastToken(ctx, language) ?: best
        val mlKit = tokens.firstOrNull { it == "mlkit" } ?: best
        val meiki = tokens.firstOrNull { it == "meiki" }
        val accuratePaddle = tokens.firstOrNull { it == "paddle" }
        val standard: String
        val contexts: Map<String, String>
        val clarity: OcrQualityProfile
        when (template) {
            OcrProfileTemplate.GAME_DIALOGUE -> {
                standard = best
                contexts = emptyMap()
                clarity = OcrQualityProfile.STANDARD
            }
            OcrProfileTemplate.MANGA_VERTICAL -> {
                standard = best
                val reading = meiki ?: accuratePaddle ?: best
                contexts = mapOf(OcrUsageContext.READING.storageKey to reading)
                clarity = OcrQualityProfile.STANDARD
            }
            OcrProfileTemplate.FAST_MENUS -> {
                standard = fast
                contexts = mapOf(OcrUsageContext.GAME_SCAN.storageKey to fast)
                clarity = OcrQualityProfile.STANDARD
            }
            OcrProfileTemplate.LIGHT_ON_DARK -> {
                standard = best
                contexts = emptyMap()
                clarity = OcrQualityProfile.LIGHT_TEXT
            }
            OcrProfileTemplate.DARK_ON_LIGHT -> {
                standard = best
                contexts = emptyMap()
                clarity = OcrQualityProfile.DARK_TEXT
            }
            OcrProfileTemplate.SOFT_TEXT -> {
                standard = mlKit
                contexts = emptyMap()
                clarity = OcrQualityProfile.GENTLE
            }
        }
        return OcrProfile(
            id = "template_${template.id}_${language.code}",
            name = template.id,
            languageCode = language.code,
            standardToken = standard,
            contextTokens = contexts,
            clarityKey = clarity.key,
        )
    }

    /** A copy of the current live setup as a new unsaved profile draft. */
    fun currentDraft(ctx: Context, language: SourceLangId, name: String = ""): OcrProfile {
        val prefs = Prefs(ctx)
        val store = OcrModelPreferences.from(ctx)
        val available = availableTokens(ctx, language)
        val standard = OcrModelManager.standardBackend(ctx, language)?.selectionToken
            ?.takeIf { it in available }
            ?: bestToken(ctx, language)
        val contexts = linkedMapOf<String, String>()
        for (context in OcrUsageContext.entries) {
            val token = store.token(context, language) ?: continue
            if (token in available) contexts[context.storageKey] = token
        }
        return OcrProfile(
            id = "",
            name = name,
            languageCode = language.code,
            standardToken = standard,
            contextTokens = contexts,
            clarityKey = prefs.ocrQualityProfileKey,
            createdAtMs = 0L,
            updatedAtMs = 0L,
        )
    }
}

/** Typed reason applying an OCR profile failed; safe to log or map to UI copy. */
sealed interface OcrProfileApplyError {
    data object UnknownLanguage : OcrProfileApplyError
    data object NoReadersAvailable : OcrProfileApplyError
    data object MainReaderUnavailable : OcrProfileApplyError
    data class ContextReaderUnavailable(val context: OcrUsageContext) : OcrProfileApplyError
    data object ReaderDownloadFailed : OcrProfileApplyError
}

/**
 * Outcome of applying an OCR profile to the live app settings.
 * [error] is already localized for direct display; [errorKind] is the typed
 * cause for callers that want to choose their own copy or log details.
 */
data class OcrProfileApplyOutcome(
    val ok: Boolean,
    val error: String? = null,
    val errorKind: OcrProfileApplyError? = null,
)

private fun OcrProfileApplyError.localizedMessage(ctx: Context): String = when (this) {
    OcrProfileApplyError.ReaderDownloadFailed ->
        ctx.getString(R.string.ocr_catalog_download_failed)
    OcrProfileApplyError.UnknownLanguage,
    OcrProfileApplyError.NoReadersAvailable,
    OcrProfileApplyError.MainReaderUnavailable,
    is OcrProfileApplyError.ContextReaderUnavailable ->
        ctx.getString(R.string.reader_ocr_unavailable)
}

/**
 * Applies a profile atomically after making sure its readers are installed:
 * 1. validates every token against the language's known backends;
 * 2. downloads missing packs for all referenced readers (best effort per pack);
 * 3. persists the standard selection, each context override, clarity, and
 *    the active profile marker; legacy camera/import tokens are cleared so the
 *    profile's context values govern those tools too;
 * 4. refreshes live OCR if running.
 */
object OcrProfileApplier {

    private fun failure(ctx: Context, error: OcrProfileApplyError): OcrProfileApplyOutcome =
        OcrProfileApplyOutcome(
            ok = false,
            error = error.localizedMessage(ctx),
            errorKind = error,
        )

    suspend fun apply(
        ctx: Context,
        profile: OcrProfile,
        onProgress: (packKey: String, received: Long, total: Long) -> Unit = { _, _, _ -> },
    ): OcrProfileApplyOutcome = withContext(Dispatchers.IO) {
        val appCtx = ctx.applicationContext
        val language = SourceLangId.fromCode(profile.languageCode)
            ?: return@withContext failure(appCtx, OcrProfileApplyError.UnknownLanguage)
        val available = OcrModelManager.availableBackends(appCtx, language)
        if (available.isEmpty()) {
            return@withContext failure(appCtx, OcrProfileApplyError.NoReadersAvailable)
        }
        val availableTokens = available.map { it.selectionToken }.toSet()
        val standardToken = profile.standardToken?.takeIf { it in availableTokens }
        if (profile.standardToken != null && standardToken == null) {
            return@withContext failure(appCtx, OcrProfileApplyError.MainReaderUnavailable)
        }
        val contextTokens = linkedMapOf<OcrUsageContext, String>()
        for (context in OcrUsageContext.entries) {
            val token = profile.contextTokens[context.storageKey] ?: continue
            if (token !in availableTokens) {
                Log.w(
                    TAG,
                    "profile ${profile.id} needs ${context.storageKey} token '$token', which is not available on this device",
                )
                return@withContext failure(
                    appCtx,
                    OcrProfileApplyError.ContextReaderUnavailable(context),
                )
            }
            contextTokens[context] = token
        }
        try {
            // Ensure every referenced reader's packs are on disk. Persist
            // nothing until all are ready, so a failed download never leaves a
            // half-applied profile pointing at a missing model.
            val needed = LinkedHashSet<String>()
            standardToken?.let { needed.add(it) }
            needed.addAll(contextTokens.values)
            for (token in needed) {
                val backend = available.firstOrNull { it.selectionToken == token } ?: continue
                if (backend.packKeys.all { com.huabi.lens.ocr.registry.OcrPackModelHelper(it).isInstalled(appCtx) }) continue
                val installed = OcrModelManager.installBackend(appCtx, backend) { key, progress ->
                    if (progress is com.huabi.lens.translation.llm.OnDeviceLlmDownloader.Progress.Downloading) {
                        onProgress(key, progress.received, progress.total)
                    }
                }
                if (!installed) {
                    Log.w(TAG, "reader model install failed for ${backend.selectionToken} (${backend.packKeys})")
                    return@withContext failure(appCtx, OcrProfileApplyError.ReaderDownloadFailed)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "reader model install threw for profile ${profile.id}", e)
            return@withContext failure(appCtx, OcrProfileApplyError.ReaderDownloadFailed)
        }

        val prefs = Prefs(appCtx)
        if (standardToken != null) prefs.setOcrBackendToken(language, standardToken)
        else prefs.clearOcrBackendToken(language)
        val contextStore = OcrModelPreferences.from(appCtx)
        for (context in OcrUsageContext.entries) {
            val token = contextTokens[context]
            if (token != null) contextStore.setToken(context, language, token)
            else contextStore.clear(context, language)
        }
        // The per-use overrides supersede old tool-only tokens.
        prefs.clearCameraOcrBackendToken(language)
        prefs.clearImportOcrBackendToken(language)
        val clarity = OcrQualityProfile.fromKey(profile.clarityKey)
        prefs.ocrQualityProfileKey = clarity.key
        OcrManager.instance.ocrQualityProfile = clarity
        if (profile.id.isNotEmpty() && !profile.id.startsWith("template_")) {
            OcrProfileStore.from(appCtx).setActiveId(language, profile.id)
        } else {
            OcrProfileStore.from(appCtx).setActiveId(language, null)
        }
        try {
            com.huabi.lens.CaptureService.instance?.refreshLiveOverlay()
        } catch (_: Throwable) {
            // Service not running: nothing to refresh.
        }
        OcrProfileApplyOutcome(true)
    }
}
