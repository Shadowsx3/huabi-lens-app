package com.huabi.lens.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * JapaneseGrammar.grammarRows keeps the new explicit JitenGrammar lines on the
 * primary base chain (helper, obligation, hearsay, classical) and renders one
 * clean arrow line instead of merging alternative word-class analyses.
 */
@RunWith(RobolectricTestRunner::class)
class GrammarRowsTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun newHelperAndObligationLinesGroupUnderTheirBase() {
        val lines = listOf(
            "食べてくれた → 食べる · past tense",
            "食べてくれた → 食べる · do for me (てくれる)",
            "食べてくれた → 食べる · te-form (connecting form)",
            "食べてくれた → 食べる · ichidan verb (-る)",
            "食べてくれた → 食べる · do for me (てくれる)",
            "行かなくちゃ → 行く · must / have to (short for なければならない / なくてはいけない)",
            "行かなくちゃ → 行く · negative (ない)",
            "行かなくちゃ → 行く · godan verb (ends in く)",
        )
        val rows = JapaneseGrammar.grammarRows(ctx, emptyList(), lines)
        val main = rows.first()
        assertEquals("食べる", main.label)
        assertTrue(main.note, main.note.contains("past tense → do for me (てくれる) → te-form (connecting form) → ichidan verb (-る)"))
        // A repeated line is shown once.
        assertEquals(1, Regex(Regex.escape("do for me (てくれる)")).findAll(main.note).count())
        val obligation = rows.firstOrNull { it.label == "行く" }
        assertTrue(rows.toString(), obligation != null)
        assertTrue(obligation!!.note, obligation.note.startsWith("must / have to"))
        assertTrue(rows.toString(), rows.none { it.label.contains("→") })
        assertFalse(rows.toString(), rows.any { it.label.isBlank() && it.note.isBlank() })
    }

    @Test fun classicalAndHearsayLinesAreDescriptiveAndPreserved() {
        val lines = listOf(
            "行きけり → 行く · classical past / evidential (けり)",
            "行きけり → 行く · masu-stem / infinitive",
            "行きけり → 行く · godan verb (ends in く)",
            "降るそうだった → 降る · hearsay (そうだ: I heard that)",
            "降るそうだった → 降る · past tense",
        )
        val rows = JapaneseGrammar.grammarRows(ctx, emptyList(), lines)
        assertEquals(2, rows.size)
        assertTrue(rows[0].note, rows[0].note.contains("classical past / evidential (けり)"))
        assertTrue(rows[1].note, rows[1].note.contains("hearsay (そうだ: I heard that)"))
        assertTrue(rows.all { it.label.isNotBlank() && it.note.isNotBlank() })
    }
}
