package com.huabi.lens.ui.reader

import android.content.Context
import kotlinx.coroutines.CancellationException

/** Outcome of translating the sentence under a long press. */
sealed interface ReaderSentenceTranslationResult {
    data class Text(val translation: String) : ReaderSentenceTranslationResult
    data object Unavailable : ReaderSentenceTranslationResult
}

/**
 * Extension point for tap-hold sentence translation. Text pages pass the
 * sentence under the finger; the hook translates it on demand. The default
 * hook is a no-op so the reader never blocks on a translation engine.
 */
interface ReaderSentenceTranslationHook {
    suspend fun translate(
        ctx: Context,
        sentence: String,
        targetLang: String,
    ): ReaderSentenceTranslationResult

    /**
     * Translate [sentence] with an explicit source language. Reader hosts pass
     * the book's resolved language so a Chinese book is never translated as
     * Japanese. Implementations that only override the 3-argument form keep
     * working through this default.
     */
    suspend fun translate(
        ctx: Context,
        sentence: String,
        targetLang: String,
        sourceLangId: com.huabi.lens.language.SourceLangId?,
    ): ReaderSentenceTranslationResult = translate(ctx, sentence, targetLang)
}

/**
 * Default sentence translator: the app's offline fallback chain (installed
 * on-device NMT tiers, then the on-device ML Kit floor). Never calls an online
 * service; returns [ReaderSentenceTranslationResult.Unavailable] when no
 * offline engine serves the language pair.
 */
object OfflineReaderSentenceTranslationHook : ReaderSentenceTranslationHook {
    override suspend fun translate(
        ctx: Context,
        sentence: String,
        targetLang: String,
    ): ReaderSentenceTranslationResult = translate(ctx, sentence, targetLang, null)

    override suspend fun translate(
        ctx: Context,
        sentence: String,
        targetLang: String,
        sourceLangId: com.huabi.lens.language.SourceLangId?,
    ): ReaderSentenceTranslationResult {
        val text = sentence.trim()
        if (text.isEmpty()) return ReaderSentenceTranslationResult.Unavailable
        return try {
            val prefs = com.huabi.lens.Prefs(ctx.applicationContext)
            val target = targetLang.ifBlank { prefs.targetLang }
            val source = sourceLangId ?: prefs.sourceLangId
            // Variants share a translation code (zh-Hant and zh both translate
            // as "zh"); raw source.code ("zh-Hant") is not an ML Kit language
            // code and would fail to resolve a translator.
            val sourceCode = offlineTranslationSourceCode(source)
            val translator = com.huabi.lens.language.OfflineFallbackTranslators
                .forPair(sourceCode, target)
                ?: return ReaderSentenceTranslationResult.Unavailable
            val translated = translator.translate(text).trim()
            if (translated.isEmpty()) ReaderSentenceTranslationResult.Unavailable
            else ReaderSentenceTranslationResult.Text(translated)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            ReaderSentenceTranslationResult.Unavailable
        }
    }
}

/**
 * Source code for the offline translators: variants collapse onto their
 * profile's translation code (zh-Hant -> zh, ja-JP -> ja) so ML Kit and the
 * offline fallback resolve a real model pair.
 */
internal fun offlineTranslationSourceCode(source: com.huabi.lens.language.SourceLangId): String =
    com.huabi.lens.language.SourceLanguageProfiles[source].translationCode
