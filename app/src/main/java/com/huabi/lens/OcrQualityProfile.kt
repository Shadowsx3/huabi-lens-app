package com.huabi.lens

/**
 * On-device OCR preprocessing profiles. Each maps to a preprocessing recipe
 * that runs before the selected OCR engine: standard sigmoid contrast with
 * automatic dark-background inversion, gentler or stronger contrast for
 * washed-out or low-contrast sources, and explicit inversion for screens or
 * scans whose text is always dark-on-light or light-on-dark.
 */
enum class OcrQualityProfile(val key: String) {
    STANDARD("standard"),
    GENTLE("gentle"),
    STRONG("strong"),
    DARK_TEXT("dark_text"),
    LIGHT_TEXT("light_text");

    fun recipeFor(sourceLangCode: String): OcrPreprocessingRecipe {
        // Diacritic languages keep their 1400-px upscale and unsharp mask;
        // only contrast and inversion vary with the clarity profile.
        if (sourceLangCode in DIACRITIC_LANGS) {
            val diacritic: OcrPreprocessingRecipe = when (this) {
                STANDARD -> DiacriticsOcrPreprocessing
                GENTLE -> DiacriticsOcrPreprocessing.withProfile(2.5f, InvertMode.AUTO)
                STRONG -> DiacriticsOcrPreprocessing.withProfile(8f, InvertMode.AUTO)
                DARK_TEXT -> DiacriticsOcrPreprocessing.withProfile(4f, InvertMode.NEVER)
                LIGHT_TEXT -> DiacriticsOcrPreprocessing.withProfile(4f, InvertMode.ALWAYS)
            }
            return diacritic
        }
        return when (this) {
            STANDARD -> selectOcrRecipe(sourceLangCode)
            GENTLE -> OcrPreprocessingRecipe.SigmoidContrast(4f, InvertMode.AUTO)
            STRONG -> OcrPreprocessingRecipe.SigmoidContrast(10f, InvertMode.AUTO)
            DARK_TEXT -> OcrPreprocessingRecipe.SigmoidContrast(7f, InvertMode.NEVER)
            LIGHT_TEXT -> OcrPreprocessingRecipe.SigmoidContrast(7f, InvertMode.ALWAYS)
        }
    }

    companion object {
        fun fromKey(key: String?): OcrQualityProfile =
            entries.firstOrNull { it.key == key } ?: STANDARD
    }
}
