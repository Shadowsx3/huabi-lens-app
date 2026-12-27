package com.huabi.lens.ocr

import android.content.Context
import android.content.SharedPreferences
import com.huabi.lens.language.SourceLangId

/**
 * Where OCR runs, used to pick a per-use OCR model override. Each context can
 * either name its own engine token or inherit the standard selection. The
 * tokens are the same coarse tokens the engine picker stores
 * ("mlkit", "meiki", "paddle", "paddle-fast"); an unknown or unavailable
 * token is resolved by [com.huabi.lens.ocr.registry.OcrModelManager] with its
 * usual availability and installed-pack checks.
 */
enum class OcrUsageContext(val storageKey: String) {
    /** Live capture / over-game capture ("game scan"). */
    GAME_SCAN("game_scan"),

    /** Books, manga and the reader image/PDF OCR layer. */
    READING("reading"),

    /** Files and screenshots imported as images. */
    IMAGE_IMPORT("image_import"),

    /** The camera translation tool. */
    CAMERA("camera"),

    /** News and other listening/reading surfaces that OCR text. */
    NEWS_AUDIO("news_audio"),
}

/**
 * Pure, JVM-testable codec and precedence rules for [OcrModelPreferences].
 * No Android types live here so the keys, token normalization and fallback
 * order can be pinned by plain unit tests.
 */
object OcrModelPreferenceCodec {

    const val KEY_PREFIX = "ocr_context_model_"
    const val MAX_TOKEN_LENGTH = 32

    /** Stable storage key for one use + source language. */
    fun storageKey(context: OcrUsageContext, langCode: String): String =
        KEY_PREFIX + context.storageKey + "_" + normalizeLangCode(langCode)

    fun normalizeLangCode(raw: String): String =
        raw.trim().lowercase().replace('-', '_').take(24)

    /** Blank, oversized and whitespace-bearing values are not engine tokens. */
    fun parseToken(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > MAX_TOKEN_LENGTH) return null
        if (trimmed.any { it.isWhitespace() }) return null
        return trimmed
    }

    /** Value written to disk, or null meaning "no override" (the key is removed). */
    fun encodeToken(token: String?): String? = parseToken(token)

    /**
     * Precedence for one context:
     *  1. an explicit per-context choice (even ML Kit, which is a real choice);
     *  2. for [OcrUsageContext.READING], the context's sensible default (Meiki
     *     for Japanese when its pack is installed) before falling back to the
     *     standard selection;
     *  3. the legacy tool selection for camera/import (their old pickers wrote
     *     separate tokens) before the global selection;
     *  4. the global selection.
     */
    fun resolveToken(
        context: OcrUsageContext,
        explicitContextToken: String?,
        legacyToolToken: String?,
        globalToken: String?,
        preferredContextDefaultToken: String? = null,
    ): String? {
        parseToken(explicitContextToken)?.let { return it }
        return when (context) {
            OcrUsageContext.READING ->
                parseToken(preferredContextDefaultToken) ?: parseToken(globalToken)
            OcrUsageContext.CAMERA,
            OcrUsageContext.IMAGE_IMPORT ->
                parseToken(legacyToolToken) ?: parseToken(globalToken)
            OcrUsageContext.GAME_SCAN,
            OcrUsageContext.NEWS_AUDIO ->
                parseToken(globalToken)
        }
    }

    /**
     * Token the context resolves to when the user has not set an explicit
     * override ("standard" in the UI), ignoring a reading default.
     */
    fun standardToken(
        context: OcrUsageContext,
        legacyToolToken: String?,
        globalToken: String?,
    ): String? = resolveToken(
        context = context,
        explicitContextToken = null,
        legacyToolToken = legacyToolToken,
        globalToken = globalToken,
        preferredContextDefaultToken = null,
    )
}

/**
 * Persistent per-context OCR model overrides, stored in their own
 * SharedPreferences file so this feature never touches the global Prefs store.
 * A missing key means "no override" and [OcrModelPreferenceCodec.resolveToken]
 * supplies the fallback.
 */
class OcrModelPreferences private constructor(private val sp: SharedPreferences) {

    fun token(context: OcrUsageContext, langCode: String): String? =
        OcrModelPreferenceCodec.parseToken(
            sp.getString(OcrModelPreferenceCodec.storageKey(context, langCode), null),
        )

    fun token(context: OcrUsageContext, id: SourceLangId): String? = token(context, id.code)

    /** Persists [token] for [context] + [id], or clears the override when null/blank. */
    fun setToken(context: OcrUsageContext, id: SourceLangId, token: String?) {
        val key = OcrModelPreferenceCodec.storageKey(context, id.code)
        val clean = OcrModelPreferenceCodec.encodeToken(token)
        if (clean == null) sp.edit().remove(key).apply()
        else sp.edit().putString(key, clean).apply()
    }

    fun clear(context: OcrUsageContext, id: SourceLangId) = setToken(context, id, null)

    fun clearAll() {
        sp.edit().clear().apply()
    }

    companion object {
        const val PREFS_NAME = "ocr_model_prefs"

        fun from(ctx: Context): OcrModelPreferences = OcrModelPreferences(
            ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        )
    }
}
