package com.huabi.lens.ui

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.grammar.ChineseGrammarDatabase
import com.huabi.lens.grammar.KoreanGrammarDatabase
import com.huabi.lens.grammar.ThaiGrammarDatabase
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ui.retro.GRAMMAR_FILTER_ALL
import com.huabi.lens.ui.retro.GRAMMAR_LEVEL_FILTERS
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * GrammarGuideActivity Thai mode: when the source language is Thai the guide
 * loads ThaiGrammarDatabase (A1-B2), filters by its LEVELS, searches through
 * ThaiGrammarDatabase.search and uses the dedicated Thai strings, while the
 * Japanese/Korean/Chinese level rows stay unchanged.
 */
@RunWith(RobolectricTestRunner::class)
class GrammarGuideThaiTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @After
    fun clearPrefs() {
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `level filters keep existing guides and add Thai A1 to B2`() {
        assertEquals(GRAMMAR_LEVEL_FILTERS, GrammarGuideActivity.guideLevelFiltersFor(SourceLangId.JA))
        assertEquals(
            listOf(GRAMMAR_FILTER_ALL) + KoreanGrammarDatabase.LEVELS,
            GrammarGuideActivity.guideLevelFiltersFor(SourceLangId.KO),
        )
        assertEquals(
            listOf(GRAMMAR_FILTER_ALL) + ChineseGrammarDatabase.LEVELS,
            GrammarGuideActivity.guideLevelFiltersFor(SourceLangId.ZH),
        )
        assertEquals(
            listOf(GRAMMAR_FILTER_ALL) + ChineseGrammarDatabase.LEVELS,
            GrammarGuideActivity.guideLevelFiltersFor(SourceLangId.ZH_HANT),
        )
        assertEquals(
            listOf(GRAMMAR_FILTER_ALL) + ThaiGrammarDatabase.LEVELS,
            GrammarGuideActivity.guideLevelFiltersFor(SourceLangId.TH),
        )
        assertTrue(ThaiGrammarDatabase.LEVELS.contains("A1"))
        assertTrue(ThaiGrammarDatabase.LEVELS.contains("B2"))
    }

    @Test
    fun `thai source loads Thai grammar points and Thai strings`() {
        Prefs(ctx).sourceLang = SourceLangId.TH.code
        val controller = Robolectric.buildActivity(GrammarGuideActivity::class.java).setup()
        val activity = controller.get()

        val deadline = System.nanoTime() + 5_000_000_000L
        while (!activity.loadedForTest && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Thai grammar points did not finish loading", activity.loadedForTest)

        assertTrue(activity.thaiModeForTest)
        assertEquals(
            listOf(GRAMMAR_FILTER_ALL) + ThaiGrammarDatabase.LEVELS,
            activity.levelFiltersForTest,
        )
        assertEquals(ThaiGrammarDatabase.all(), activity.loadedPointsForTest)
        assertEquals(
            activity.loadedPointsForTest.take(2000),
            activity.shownPointsForTest,
        )
        assertTrue(activity.loadedPointsForTest.all { it.language == "th" && it.langTag == "th" })

        assertEquals(R.string.grammar_guide_title_thai, activity.guideTitleRes)
        assertEquals(R.string.grammar_guide_attribution_thai, activity.guideAttributionRes)
        assertEquals(
            ctx.getString(R.string.grammar_guide_empty_thai),
            activity.guideEmptyMessage,
        )
        assertEquals("Thai grammar guide", activity.getString(activity.guideTitleRes))

        controller.pause().stop().destroy()
    }

    @Test
    fun `non-Thai guide labels stay on the existing resources`() {
        Prefs(ctx).sourceLang = SourceLangId.KO.code
        val controller = Robolectric.buildActivity(GrammarGuideActivity::class.java).setup()
        val activity = controller.get()

        // Wait for the Korean library to load (pure in-memory).
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!activity.loadedForTest && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(activity.loadedForTest)

        assertEquals(false, activity.thaiModeForTest)
        assertEquals(R.string.grammar_guide_title_korean, activity.guideTitleRes)
        assertEquals(R.string.grammar_guide_attribution_korean, activity.guideAttributionRes)
        assertEquals(
            ctx.getString(R.string.grammar_guide_empty_korean),
            activity.guideEmptyMessage,
        )
        assertTrue(activity.loadedPointsForTest.all { it.language == "ko" })

        controller.pause().stop().destroy()
    }
}
