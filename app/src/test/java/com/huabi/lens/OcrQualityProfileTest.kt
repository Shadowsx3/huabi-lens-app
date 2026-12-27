package com.huabi.lens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrQualityProfileTest {
    @Test fun unknownKeysFallBackToStandard() {
        assertEquals(OcrQualityProfile.STANDARD, OcrQualityProfile.fromKey(null))
        assertEquals(OcrQualityProfile.STANDARD, OcrQualityProfile.fromKey("nope"))
        assertEquals(OcrQualityProfile.STRONG, OcrQualityProfile.fromKey("strong"))
    }

    @Test fun standardMatchesLanguageRecipe() {
        assertTrue(OcrQualityProfile.STANDARD.recipeFor("ja") === OcrPreprocessingRecipe.Default)
        assertTrue(OcrQualityProfile.STANDARD.recipeFor("vi") === DiacriticsOcrPreprocessing)
    }

    @Test fun profilesChangeContrastAndInversion() {
        val gentle = OcrQualityProfile.GENTLE.recipeFor("ja") as OcrPreprocessingRecipe.SigmoidContrast
        val strong = OcrQualityProfile.STRONG.recipeFor("ja") as OcrPreprocessingRecipe.SigmoidContrast
        val dark = OcrQualityProfile.DARK_TEXT.recipeFor("ja") as OcrPreprocessingRecipe.SigmoidContrast
        val light = OcrQualityProfile.LIGHT_TEXT.recipeFor("ja") as OcrPreprocessingRecipe.SigmoidContrast
        assertTrue(gentle.k < strong.k)
        assertEquals(InvertMode.NEVER, dark.invert)
        assertEquals(InvertMode.ALWAYS, light.invert)
    }

    @Test fun diacriticLanguagesKeepTheirOwnRecipeForEveryProfile() {
        for (profile in OcrQualityProfile.entries) {
            val recipe = profile.recipeFor("vi")
            assertTrue("$profile", recipe !is OcrPreprocessingRecipe.SigmoidContrast)
        }
    }
}
