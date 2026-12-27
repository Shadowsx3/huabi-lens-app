package com.huabi.lens

import android.app.Activity
import android.os.Bundle
import com.huabi.lens.grammar.GrammarDatabase
import com.huabi.lens.ui.ConjugationSteps
import com.huabi.lens.ui.SenseDisplay
import com.huabi.lens.ui.WordDefinitionData
import com.huabi.lens.language.InflectedForm
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * Stress cases for text harder than JLPT N1: very long game / visual-novel
 * lines with many clauses and N1+ patterns, and deeply layered verbs. Nothing
 * here may crash, hang or drop the form the reader is looking at.
 */
@RunWith(RobolectricTestRunner::class)
class LongGameSentenceTest {

    class Host : Activity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_Huabi)
            super.onCreate(savedInstanceState)
        }
    }

    private lateinit var ctx: Activity

    @Before fun setUp() {
        ctx = Robolectric.buildActivity(Host::class.java).setup().get()
    }

    private val longLine =
        "彼女は王国の運命を背負い、どれほど困難な道であろうとしても二度と諦めないと誓ったにもかかわらず、" +
            "現実は想像を絶するほど残酷で、仲間たちの無事を案じてたまらない夜が続き、" +
            "もはや遠くで待つことなどできず、自らの足で危険な森へ踏み込まざるを得なかった。" +
            "だが、そんな彼女の決意は仲間たちに限らず、国中の人々にも希望を与えてやまない。" +
            "扉が開くが早いか、奥から聞こえた声は味方のものに違いないと直感した。"

    @Test fun longN1PlusLineMatchesSeveralPatternsWithoutSlowingDown() {
        // Cold run (loads the 588 points and builds matchers).
        val first = GrammarDatabase.matchSentence(ctx, longLine, 8)
        val start = System.nanoTime()
        var last = first
        repeat(20) { last = GrammarDatabase.matchSentence(ctx, longLine, 8) }
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        println("long sentence matches=${first.map { it.pattern }} elapsedMs=$elapsedMs")
        assertTrue("expected several N1+ patterns in a long line: ${first.map { it.pattern }}", first.size >= 3)
        assertTrue("max respected", last.size <= 8)
        assertTrue("matching a long line stays fast (was ${elapsedMs}ms)", elapsedMs < 2000)
        // Patterns come back without duplicates.
        assertTrue(first.map { it.pattern }.distinct().size == first.size)
    }

    @Test fun veryLongParagraphIsTrimmedAndHandled() {
        val huge = buildString { repeat(40) { append(longLine).append(' ') } }
        val hits = GrammarDatabase.matchSentence(ctx, huge, 5)
        assertFalse("matches from a huge paragraph", hits.isEmpty())
        assertTrue(hits.size <= 5)
    }

    @Test fun deeplyLayeredVerbStillProducesAChain() {
        val d = WordDefinitionData(
            word = "食べる",
            reading = "たべる",
            senses = listOf(SenseDisplay(listOf("v1"), "to eat", emptyList())),
            freqScore = 500,
            isCommon = true,
            lookupForm = "食べる",
            inflectedForms = listOf(InflectedForm("食べさせられてしまいませんでした", emptyList())),
        )
        val steps = ConjugationSteps.build(ctx, d, "食べさせられてしまいませんでした", "食べる").steps
        println("deep chain=" + steps.map { it.form + "(" + it.title + ")" })
        assertTrue("a deeply layered verb still gets steps", steps.isNotEmpty())
        assertTrue("the surface form is represented", steps.any { it.form.isNotEmpty() })
    }

    @Test fun katakanaAndMixedScriptWordDoesNotCrashConjugation() {
        val d = WordDefinitionData(
            word = "ググる",
            reading = "ぐぐる",
            senses = listOf(SenseDisplay(listOf("v5r"), "to google", emptyList())),
            freqScore = 0,
            isCommon = false,
            lookupForm = "ググる",
            inflectedForms = listOf(InflectedForm("ググった", emptyList())),
        )
        val steps = ConjugationSteps.build(ctx, d, "ググった", "ググる").steps
        assertTrue("katakana godan verb conjugates", steps.isNotEmpty())
        assertTrue(steps.toString(), steps.any { it.title == "Past tense" })
    }
}
