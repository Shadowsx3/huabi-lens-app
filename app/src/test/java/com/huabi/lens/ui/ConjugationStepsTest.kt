package com.huabi.lens.ui

import android.app.Activity
import android.os.Bundle
import com.huabi.lens.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * [ConjugationSteps]: the Grammar tab's plain-language agglutination chain.
 * Pins intermediate forms, kana readings and the order of common endings
 * (negative すぎる, want-to casual negative, causative-passive-past, copula)
 * so a card never merges alternative word-class analyses into an arrow soup.
 */
@RunWith(RobolectricTestRunner::class)
class ConjugationStepsTest {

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

    private fun data(
        word: String,
        reading: String,
        pos: List<String>,
        jiten: List<String> = emptyList(),
    ) = WordDefinitionData(
        word = word,
        reading = reading,
        senses = listOf(SenseDisplay(pos, "gloss", emptyList())),
        freqScore = 0,
        isCommon = true,
        lookupForm = word,
        jitenGrammar = jiten,
    )

    private fun forms(d: WordDefinitionData, surface: String): List<String> =
        ConjugationSteps.build(ctx, d, surface, d.lookupForm).steps.map { it.form }

    @Test fun iAdjectiveNegativeSugiruPastHasIntermediateFormsAndKana() {
        val d = data("面白い", "おもしろい", listOf("adj-i"))
        val b = ConjugationSteps.build(ctx, d, "面白くなさすぎた", "面白い")
        val steps = b.steps
        assertEquals(listOf("面白くない", "面白くなさすぎる", "面白くなさすぎた"), steps.map { it.form })
        assertEquals("おもしろくない", steps[0].reading)
        assertEquals("おもしろくなさすぎる", steps[1].reading)
        assertEquals("おもしろくなさすぎた", steps[2].reading)
        assertTrue(steps[0].note.contains("drop い"))
        assertTrue(steps[1].note.contains("なさ"))
        assertNotNull(steps[1].pattern)
    }

    @Test fun casualWantNegativeBuildsFullChain() {
        val d = data("捕まる", "つかまる", listOf("v5r"))
        val steps = ConjugationSteps.build(ctx, d, "つかまりたくねえ", "捕まる").steps
        assertEquals(
            listOf("つかまり", "つかまりたい", "つかまりたくない", "つかまりたくねえ"),
            steps.map { it.form },
        )
        assertTrue(steps[0].note.contains("Godan"))
        assertTrue(steps[2].note.contains("don't want"))
        assertTrue(steps[3].note.contains("ねえ"))
    }

    @Test fun pastTenseOfGodanVerbHasNoMergedWordClassChain() {
        val d = data("やる", "やる", listOf("v5r"))
        val b = ConjugationSteps.build(ctx, d, "やった", "やる")
        val steps = b.steps
        assertTrue(steps.map { it.form }.contains("やった"))
        assertTrue(steps.any { it.title == "Past tense" })
        // Only one coherent chain, no arrows mixing godan/ichidan alternatives.
        assertFalse(steps.any { it.note.contains("→") && it.note.contains("ichidan") })
    }

    @Test fun causativePassivePolitePastIsOrderedWithKana() {
        val d = data("食べる", "たべる", listOf("v1"))
        val steps = ConjugationSteps.build(ctx, d, "食べさせられました", "食べる").steps
        val forms = steps.map { it.form }
        assertEquals(listOf("食べさせる", "食べさせられる", "食べさせられました"), forms)
        assertEquals(listOf("たべさせる", "たべさせられる", "たべさせられました"), steps.map { it.reading })
        assertTrue(steps[0].note.contains("make someone do"))
        assertTrue(steps[1].note.lowercase().contains("passive"))
        assertTrue(steps[2].note.lowercase().contains("polite past"))
    }

    @Test fun naAdjectiveCopulaChain() {
        val d = data("静か", "しずか", listOf("adj-na"))
        val steps = ConjugationSteps.build(ctx, d, "静かだった", "静か").steps
        assertEquals(listOf("静かだ", "静かだった"), steps.map { it.form })
        assertEquals(listOf("しずかだ", "しずかだった"), steps.map { it.reading })
        assertTrue(steps[1].note.contains("だった"))

        val neg = ConjugationSteps.build(ctx, data("有名", "ゆうめい", listOf("adj-na")), "有名じゃなかった", "有名").steps
        assertEquals(listOf("有名だ", "有名じゃない", "有名じゃなかった"), neg.map { it.form })
        assertEquals(listOf("ゆうめいだ", "ゆうめいじゃない", "ゆうめいじゃなかった"), neg.map { it.reading })
    }

    @Test fun negativeRequestExplained() {
        val d = data("忘れる", "わすれる", listOf("v1"))
        val steps = ConjugationSteps.build(ctx, d, "忘れないで", "忘れる").steps
        assertTrue(steps.toString(), steps.any { it.form == "忘れない" })
        assertTrue(steps.last().note.contains("please don't"))
    }

    @Test fun nounHasNoInventedConjugationSteps() {
        val d = data("その", "その", listOf("prt"))
        val steps = ConjugationSteps.build(ctx, d, "その", "その").steps
        assertTrue("no steps for a non-inflecting word: $steps", steps.isEmpty())
    }

    @Test fun longGameSentenceWordChainStillWorks() {
        // A N1-plus visual-novel style line with a long agglutinated verb.
        val d = data("捕まる", "つかまる", listOf("v5r"))
        val steps = ConjugationSteps.build(ctx, d, "つかまりたくねえ", "捕まる").steps
        assertEquals(4, steps.size)
    }
}
