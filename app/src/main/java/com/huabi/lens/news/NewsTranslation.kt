package com.huabi.lens.news

import com.huabi.lens.language.ChineseScriptVariant
import com.huabi.lens.language.OfflineFallbackTranslators
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageProfiles
import com.huabi.lens.translation.ChineseScriptConverter
import java.util.Locale

/**
 * Sentence translation seam for the news reader. The ViewModel calls this
 * only when the learner taps a sentence's translate action or turns on
 * "Translate all"; results are cached per sentence for the open article.
 *
 * [text] is the source-language sentence (never pre-processed), [source] the
 * article language and [targetLang] the app's current target language code
 * (`Prefs.targetLang`). Implementations should be on-device: the default
 * [OfflineNewsTranslator] uses the app's offline fallback chain only.
 */
fun interface NewsTranslator {
    suspend fun translate(text: String, source: SourceLangId, targetLang: String): String
}

/** Backend translation code for a news source language: both Chinese
 *  variants translate through "zh" (never the raw "zh-Hant" storage code). */
fun newsTranslationCode(source: SourceLangId): String =
    SourceLanguageProfiles[source].translationCode

/**
 * Localize a finished news translation for [targetLang] under the learner's
 * Chinese script choice. Backend output is Simplified for Chinese targets;
 * same-language passthrough carries the source script instead. Mirrors
 * [com.huabi.lens.translation.GroupTranslator]'s render-time conversion so
 * news sentences respect `Prefs.targetChineseVariant`.
 */
fun localizeNewsTranslation(
    text: String,
    targetLang: String,
    variant: ChineseScriptVariant = ChineseScriptVariant.SIMPLIFIED,
    inputIsTraditional: Boolean = false,
): String {
    val target = targetLang.trim().lowercase(Locale.ROOT)
    val converter = ChineseScriptConverter.forTarget(target, variant, inputIsTraditional) ?: return text
    return converter.convert(text)
}

/**
 * Default on-device translator: routes through [OfflineFallbackTranslators],
 * the same offline waterfall (local engines, then the on-device ML Kit floor)
 * used for dictionary gloss fallback. It never calls an online translation
 * service; if no on-device backend can serve the pair it throws and the
 * reader shows its "translation unavailable" state.
 *
 * Chinese variants share the backend "zh" code:
 *  - a Chinese source (ZH or ZH_HANT) -> non-Chinese target asks for zh->X,
 *    not a nonexistent zh-Hant->X pair (ML Kit rejects "zh-Hant");
 *  - Chinese source -> Chinese target is the same-language passthrough,
 *    converted to the selected target script when the source script differs;
 *  - non-Chinese output targeted at Chinese is converted to the selected
 *    Traditional variant at return time.
 *
 * The translator lambda is injectable so tests can pin the pair routing and
 * script conversion without devices or models.
 */
class OfflineNewsTranslator(
    private val chineseVariant: () -> ChineseScriptVariant = { ChineseScriptVariant.SIMPLIFIED },
    private val backend: suspend (text: String, sourceCode: String, targetCode: String) -> String = { text, sourceCode, targetCode ->
        val translator = OfflineFallbackTranslators.forSentencePair(sourceCode, targetCode)
            ?: throw IllegalStateException("No offline translator for $sourceCode -> $targetCode")
        translator.translate(text)
    },
) : NewsTranslator {
    override suspend fun translate(text: String, source: SourceLangId, targetLang: String): String {
        val sourceCode = newsTranslationCode(source)
        val target = targetLang.trim().lowercase(Locale.ROOT)
        val variant = chineseVariant()
        if (sourceCode.equals(target, ignoreCase = true)) {
            // Same-language bypass: OCR/feed text is final, except Chinese
            // script conversion when source and chosen target scripts differ.
            return localizeNewsTranslation(
                text = text,
                targetLang = target,
                variant = variant,
                inputIsTraditional = source == SourceLangId.ZH_HANT,
            )
        }
        val translated = backend(text, sourceCode, target)
        return localizeNewsTranslation(
            text = translated,
            targetLang = target,
            variant = variant,
            inputIsTraditional = false,
        )
    }
}
