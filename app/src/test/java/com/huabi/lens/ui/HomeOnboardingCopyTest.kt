package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** New Home help and onboarding copy stays bilingual, jargon-free and dash-free. */
class HomeOnboardingCopyTest {

    private val files = listOf(
        "src/main/res/values/strings_home_help.xml",
        "src/main/res/values-es/strings_home.xml",
        "src/main/res/values/strings_onboarding.xml",
        "src/main/res/values-es/strings_onboarding.xml",
    )

    private val stringPattern = Regex("<string name=\"([^\"]+)\">(.*?)</string>")

    private fun parse(path: String): Map<String, String> =
        stringPattern.findAll(java.io.File(path).readText())
            .associate { it.groupValues[1] to it.groupValues[2] }

    @Test fun newEnglishAndSpanishKeysMatch() {
        val enHome = parse("src/main/res/values/strings_home_help.xml")
        val esHome = parse("src/main/res/values-es/strings_home.xml")
        val homeHelpKeys = setOf(
            "home_gesture_action_tap",
            "home_gesture_action_drag",
            "home_help_window_title",
            "home_help_heading",
            "home_help_summary",
            "home_help_step_1_title",
            "home_help_step_1_body",
            "home_help_step_2_title",
            "home_help_step_2_body",
            "home_help_step_3_title",
            "home_help_step_3_body",
            "home_help_open_reader",
            "home_help_close",
            "home_help_heading_ko",
            "home_help_summary_ko",
            "home_help_step_1_title_ko",
            "home_help_step_1_body_ko",
            "home_help_step_2_title_ko",
            "home_help_step_2_body_ko",
            "home_help_heading_zh",
            "home_help_summary_zh",
            "home_help_step_1_title_zh",
            "home_help_step_1_body_zh",
            "home_help_step_2_title_zh",
            "home_help_step_2_body_zh",
        )
        assertEquals(homeHelpKeys, enHome.keys)
        assertTrue(esHome.keys.containsAll(homeHelpKeys))

        val enOnboarding = parse("src/main/res/values/strings_onboarding.xml")
        val esOnboarding = parse("src/main/res/values-es/strings_onboarding.xml")
        assertEquals(enOnboarding.keys, esOnboarding.keys)
        assertTrue(
            setOf(
                "onboarding_gesture_hint",
                "onboarding_welcome_learn_body_plain",
                "onboarding_install_cancel",
                "onboarding_install_error_hint",
                "onboarding_install_retry",
                "onboarding_install_choose_language",
                "onboarding_install_not_now",
            ).all { it in enOnboarding.keys },
        )
    }

    @Test fun allNewCopyIsNonEmptyAndHasNoEmDash() {
        for (path in files) {
            val map = parse(path)
            assertTrue("$path should contain strings", map.isNotEmpty())
            for ((key, value) in map) {
                assertTrue("$path:$key is empty", value.isNotBlank())
                assertFalse("$path:$key contains an em dash", value.contains('\u2014'))
            }
        }
    }

    @Test fun onboardingPlainCopyAvoidsJargonBeforeValue() {
        val en = parse("src/main/res/values/strings_onboarding.xml")
        val hint = en.getValue("onboarding_gesture_hint")
        assertTrue(hint.contains("Tap a word"))
        assertTrue(hint.contains("Hold the floating icon"))
        val learn = en.getValue("onboarding_welcome_learn_body_plain")
        assertFalse(learn.contains("Anki"))
        val all = en.values.joinToString(" ")
        assertFalse(all.contains("OCR"))
        assertFalse(all.contains("Yomitan"))
        assertFalse(all.contains("JLPT"))
        val es = parse("src/main/res/values-es/strings_onboarding.xml")
        val allEs = es.values.joinToString(" ")
        assertFalse(allEs.contains("Anki"))
        assertFalse(allEs.contains("OCR"))
        assertFalse(allEs.contains("Yomitan"))
        assertFalse(allEs.contains("JLPT"))
    }

    @Test fun helpSheetCoversKanaFuriganaAndImport() {
        val en = parse("src/main/res/values/strings_home_help.xml")
        val all = en.values.joinToString(" ").lowercase()
        assertTrue(all.contains("kana"))
        assertTrue(all.contains("furigana"))
        assertTrue(all.contains("readings"))
        assertTrue(all.contains("import book"))
        assertTrue(all.contains("reading library"))
        val es = parse("src/main/res/values-es/strings_home.xml")
        val allEs = es.values.joinToString(" ").lowercase()
        assertTrue(allEs.contains("kana"))
        assertTrue(allEs.contains("furigana"))
        assertTrue(allEs.contains("importar libro"))
        assertTrue(allEs.contains("biblioteca de lectura"))
    }
}
