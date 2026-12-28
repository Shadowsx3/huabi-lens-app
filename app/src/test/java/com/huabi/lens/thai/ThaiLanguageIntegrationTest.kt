package com.huabi.lens.thai

import com.google.mlkit.nl.translate.TranslateLanguage
import com.huabi.lens.language.ChineseScriptVariant
import com.huabi.lens.language.HintTextKind
import com.huabi.lens.language.OcrBackend
import com.huabi.lens.language.ScriptFamily
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageProfiles
import com.huabi.lens.language.THAI_RANGE
import com.huabi.lens.language.TextDirection
import com.huabi.lens.news.NewsLanguages
import com.huabi.lens.news.NewsTextAnalyzer
import com.huabi.lens.ui.WelcomeDefaults
import com.huabi.lens.ui.news.NewsReaderSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * Pure-JVM coverage for Thai language setup: the TH profile, codes and
 * display names, OCR packs, translation code, picker defaults and News
 * reading settings. No Android runtime or network.
 */
class ThaiLanguageIntegrationTest {

    private val thai = Locale.forLanguageTag("th")

    @Test
    fun thaiSourceIdAndProfileAreComplete() {
        val id = SourceLangId.TH
        assertEquals("th", id.code)
        assertEquals(SourceLangId.TH, id.packId)
        assertEquals("th", id.yomitanConsumingLang())
        assertEquals("th", id.locale.language)

        // BCP47/Java Locale tags and stored News tags all resolve to TH.
        for (tag in listOf("th", "TH", "th-TH", "th_TH", "th-TH-u-nu-thai")) {
            assertEquals("tag $tag", SourceLangId.TH, SourceLangId.fromCode(tag))
            assertEquals(SourceLangId.TH, NewsLanguages.sourceLangId(tag))
            assertTrue(NewsLanguages.isThai(tag))
        }
        assertEquals("th", NewsLanguages.canonical("th-TH"))
        assertEquals("th", NewsLanguages.canonical("th_TH"))

        val profile = SourceLanguageProfiles[id]
        assertEquals(id, profile.id)
        assertEquals(ScriptFamily.THAI, profile.scriptFamily)
        assertEquals(TextDirection.LTR, profile.textDirection)
        assertEquals(HintTextKind.NONE, profile.hintTextKind)
        assertFalse("Thai has no inter-word spaces", profile.wordsSeparatedByWhitespace)
        assertEquals(TranslateLanguage.THAI, profile.translationCode)
        assertEquals("th", profile.translationCode)
        assertEquals(null, profile.mlKitFloor)
        assertEquals(
            listOf(
                OcrBackend.Paddle("paddle-rec-thai"),
                OcrBackend.Paddle("paddle-rec-thai", fast = true),
            ),
            profile.ocrBackends,
        )
        for (backend in profile.ocrBackends) {
            assertTrue("Paddle Thai is arm64/MNN backed", backend.requiresMnn)
            assertEquals(setOf("paddle-rec-thai"), backend.packKeys)
        }

        // Thai block characters are script characters; Latin/digits outside it are not.
        for (c in "กขคระำ่้ๆไทย") assertTrue("missing $c", profile.isScriptChar(c))
        for (c in "aA1 ") assertFalse(profile.isScriptChar(c))
        assertEquals('฀', THAI_RANGE.first)
        assertEquals('๿', THAI_RANGE.last)
        assertTrue(NewsTextAnalyzer.isThai('ก'))
        assertTrue(NewsTextAnalyzer.isThai('ำ'))
        assertFalse(NewsTextAnalyzer.isThai('a'))
    }

    @Test
    fun thaiEndonymAndTargetLabelsComeFromLocaleData() {
        // Endonym in the Thai locale, and the English label used on other UIs.
        assertEquals("ไทย", SourceLangId.TH.displayName(thai))
        assertEquals("ไทย", SourceLangId.TH.languageName(thai))
        assertEquals("Thai", SourceLangId.TH.displayName(Locale.ENGLISH))
        assertEquals("Thai", SourceLangId.TH.languageName(Locale.ENGLISH))

        // Language names on a Thai device stay in Thai (no Latin fallback):
        // several values-th strings concatenate the name without a space.
        val japaneseInThai = SourceLangId.JA.displayName(thai)
        assertEquals("ญี่ปุ่น", japaneseInThai)
        assertTrue(japaneseInThai.none { it.code < 0x0E00 })

        // Target label helper: Thai is not Chinese, so it renders the plain name.
        assertEquals("Thai", ChineseScriptVariant.targetDisplayName("th", ChineseScriptVariant.SIMPLIFIED, Locale.ENGLISH))
        assertEquals("ไทย", ChineseScriptVariant.targetDisplayName("th", ChineseScriptVariant.SIMPLIFIED, thai))
        assertEquals("Thai", ChineseScriptVariant.targetLanguageName("th", Locale.ENGLISH))
        assertEquals("th", Locale.forLanguageTag("th").language)
    }

    @Test
    fun thaiFallsBackToEnglishForOnboardingTargetWhenDeviceIsThai() {
        val target = WelcomeDefaults.computeDefaultTarget("th", thai)
        assertEquals("en", target.code)
        // A device in Thai with a non-Thai source pre-populates Thai target.
        val fromJapanese = WelcomeDefaults.computeDefaultTarget("ja", thai)
        assertEquals("th", fromJapanese.code)
        assertNotEquals("th", WelcomeDefaults.computeDefaultTarget("th", Locale.ENGLISH).code)
    }

    @Test
    fun newsReaderSettingsTreatThaiAsUnspacedNoReadingHints() {
        // Thai has no furigana/pinyin hints and no inter-word spaces.
        for (tag in listOf("th", "th-TH", "TH", "th_TH")) {
            assertFalse("readings off for $tag", NewsReaderSettings.defaultShowReadings(tag))
            assertFalse("spacing off for $tag", NewsReaderSettings.defaultWordSpacing(tag))
        }
        // Existing defaults are unchanged.
        assertTrue(NewsReaderSettings.defaultShowReadings("ja"))
        assertTrue(NewsReaderSettings.defaultShowReadings("zh"))
        assertFalse(NewsReaderSettings.defaultWordSpacing("ja"))
        assertFalse(NewsReaderSettings.defaultWordSpacing("zh-Hant"))
        assertTrue(NewsReaderSettings.defaultWordSpacing("ko"))
        assertTrue(NewsReaderSettings.defaultWordSpacing("en"))
    }

    @Test
    fun thaiCustomFeedChoicesIncludeThaiAlongsideExistingLanguages() {
        val choices = NewsLanguages.customFeedChoices
        assertTrue(choices.containsAll(listOf("ja", "zh", "zh-Hant", "ko", "en")))
        assertTrue("Thai must be selectable for a custom Thai feed", choices.contains("th"))
        assertEquals(choices.size, choices.distinct().size)
        assertTrue(NewsLanguages.isThai("th"))
        assertFalse(NewsLanguages.isThai("ja"))
        assertFalse(NewsLanguages.isThai(null))
    }

    @Test
    fun thaiTranslationRoutesThroughThCode() {
        assertEquals("th", SourceLanguageProfiles[SourceLangId.TH].translationCode)
        assertEquals("th", com.huabi.lens.news.newsTranslationCode(SourceLangId.TH))
    }
}
