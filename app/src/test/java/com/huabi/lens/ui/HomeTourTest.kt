package com.huabi.lens.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The quick tour stays complete, ordered and anchored to real home elements. */
class HomeTourTest {

    @Test fun everyStepHasUniqueTitleAndBodyAndValidDemo() {
        assertTrue(HOME_TOUR_STEPS.size >= 8)
        assertEquals(HOME_TOUR_STEPS.size, HOME_TOUR_STEPS.map { it.title }.distinct().size)
        assertEquals(HOME_TOUR_STEPS.size, HOME_TOUR_STEPS.map { it.body }.distinct().size)
    }

    @Test fun anchorsAreUniqueAndNullOnlyForExplainers() {
        val anchors = HOME_TOUR_STEPS.mapNotNull { it.anchor }
        assertEquals(anchors.size, anchors.distinct().size)
        val nullCount = HOME_TOUR_STEPS.count { it.anchor == null }
        assertEquals("only the word-card explainer is anchorless", 1, nullCount)
        val expected = setOf(
            "home.capture", "home.power", "home.gestures", "home.language",
            "home.reading", "home.play", "home.configure", "home.learning", "home.tools",
            "home.support",
        )
        assertEquals(expected, anchors.toSet())
    }

    @Test fun wordCardStepShowsTheDemoArt() {
        val step = HOME_TOUR_STEPS.single { it.anchor == null }
        assertEquals(HomeTourDemo.WORD_CARD, step.demo)
        assertTrue(HOME_TOUR_STEPS.any { it.demo == HomeTourDemo.MODES })
    }

    @Test fun copyContainsNoEmDash() {
        // The copy lives in strings.xml, but the demo labels are inline constants
        // in the tour code and must not smuggle one in either.
        val source = java.io.File("src/main/java/com/huabi/lens/ui/HomeTour.kt").readText()
        assertFalse(source.contains('\u2014'))
        val strings = java.io.File("src/main/res/values/strings.xml").readText()
        val tourStrings = strings.lines().filter { it.contains("home_tour_") }
        assertTrue(tourStrings.isNotEmpty())
        assertTrue(tourStrings.none { it.contains('\u2014') })
        val esHome = java.io.File("src/main/res/values-es/strings_home.xml").readText()
        assertFalse(esHome.contains('\u2014'))
    }

    @Test fun tourCopyExplainsValueBeforeJargon() {
        val strings = java.io.File("src/main/res/values/strings.xml").readText()
        val tour = strings.lines().filter { it.contains("home_tour_") }.joinToString("\n")
        assertFalse("tour should not lead with OCR", tour.contains("OCR"))
        assertFalse("tour should not lead with Yomitan", tour.contains("Yomitan"))
        assertFalse("tour should not lead with JLPT N1", tour.contains("JLPT N1"))
        assertFalse("tour should not promise a double tap gesture", tour.lowercase().contains("double tap"))
        val esHome = java.io.File("src/main/res/values-es/strings_home.xml").readText()
        assertFalse(esHome.contains("OCR"))
        assertFalse(esHome.contains("Yomitan"))
        assertFalse(esHome.contains("JLPT N1"))
        assertFalse(esHome.lowercase().contains("toca dos veces"))
    }

    @Test fun floatingIconStepMatchesActualDefaults() {
        // Defaults from IconGestureBindings: tap = tap-to-lookup, hold = quick
        // menu, drag = magnifier lens. The tour and Home legend must agree.
        assertEquals(com.huabi.lens.TapAction.TAP_TO_LOOKUP, com.huabi.lens.TapAction.DEFAULT)
        assertEquals(com.huabi.lens.HoldAction.OPEN_QUICK_MENU, com.huabi.lens.HoldAction.DEFAULT)
        assertEquals(com.huabi.lens.DragAction.LOOKUP_WORDS, com.huabi.lens.DragAction.DEFAULT)
        val strings = java.io.File("src/main/res/values/strings.xml").readText()
        val step3 = strings.lines().single { it.contains("name=\"home_tour_3_body\"") }
        assertTrue(step3.contains("Tap the floating icon"))
        assertTrue(step3.contains("Hold it to open the quick menu"))
        assertTrue(step3.contains("lens"))
        val esHome = java.io.File("src/main/res/values-es/strings_home.xml").readText()
        val step3Es = esHome.lines().single { it.contains("name=\"home_tour_3_body\"") }
        assertTrue(step3Es.contains("menú rápido"))
        assertTrue(step3Es.contains("lupa"))
    }
}
