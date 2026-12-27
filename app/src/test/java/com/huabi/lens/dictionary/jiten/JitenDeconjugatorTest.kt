package com.huabi.lens.dictionary.jiten

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric is used because the rule table is loaded from
 * `assets/jiten/deconjugator.json` through a real Android [Context].
 *
 * Lists contain many speculative paths (the engine is a raw finite-state
 * search), so every assertion checks that an expected form and its rule
 * chain are present rather than asserting full-list equality.
 */
@RunWith(RobolectricTestRunner::class)
class JitenDeconjugatorTest {

    private lateinit var context: Context
    private lateinit var deconjugator: JitenDeconjugator

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        deconjugator = JitenDeconjugator.instance(context)
    }

    private fun deconjugate(text: String): List<JitenForm> = deconjugator.deconjugate(text)

    private fun requireForms(text: String, base: String): List<JitenForm> {
        val matches = deconjugate(text).filter { it.text == base }
        assertTrue("expected $text to de-conjugate to $base", matches.isNotEmpty())
        return matches
    }

    @Test
    fun instanceIsCached() {
        assertSame(deconjugator, JitenDeconjugator.instance(context))
    }

    @Test
    fun emptyInputReturnsEmptyList() {
        assertTrue(deconjugate("").isEmpty())
    }

    @Test
    fun causativePassivePolitePast() {
        val matches = requireForms("食べさせられました", "食べる")

        // The full chain: polite past -> passive/potential -> causative, in application order.
        val chain = matches.firstOrNull { form ->
            form.process.any { it.contains("causative") } &&
                form.process.any { it.contains("passive") } &&
                form.process.any { it.contains("polite") && it.contains("past") }
        }
        assertTrue("expected causative + passive/potential + polite past chain, got ${matches.map { it.process }}", chain != null)
        assertEquals("past polite", chain!!.process.first())

        // Tags accumulate from the surface toward the base.
        assertTrue(matches.any { it.tags.contains("v1") })
        assertTrue(matches.any { it.tags.last() == "v1" })

        // Public process keeps only non-empty rule details.
        assertTrue(deconjugate("食べさせられました").all { form -> form.process.none { it.isEmpty() } })
    }

    @Test
    fun teiru() {
        val matches = requireForms("見ている", "見る")
        val target = matches.firstOrNull { it.process.contains("teiru") }
        assertTrue("expected a teiru chain for 見る, got ${matches.map { it.process }}", target != null)
        val teiruForm = target!!
        assertTrue(teiruForm.tags.any { it.startsWith("stem-te") })
    }

    @Test
    fun pastSoundChange() {
        val matches = requireForms("行った", "行く")
        val target = matches.firstOrNull { it.process.contains("past") }
        assertTrue("expected a past chain for 行く, got ${matches.map { it.process }}", target != null)
        assertTrue(target!!.tags.contains("v5k-s"))
    }

    @Test
    fun negativeGodanVerb() {
        val matches = requireForms("読まない", "読む")
        val target = matches.firstOrNull { it.process.contains("negative") }
        assertTrue("expected a negative chain for 読む, got ${matches.map { it.process }}", target != null)
        val negativeForm = target!!
        assertTrue(negativeForm.tags.contains("adj-i"))
        assertTrue(negativeForm.tags.contains("v5m"))
    }

    @Test
    fun negativeIAdjective() {
        val matches = requireForms("高くない", "高い")
        val target = matches.firstOrNull { it.process.contains("negative") }
        assertTrue("expected a negative chain for 高い, got ${matches.map { it.process }}", target != null)
        assertTrue(target!!.tags.last() == "adj-i")
    }

    @Test
    fun contractedChauAndJau() {
        val chau = requireForms("食べちゃう", "食べる")
        val chauTarget = chau.firstOrNull { it.process.contains("contracted") }
        assertTrue("expected contracted chain for 食べちゃう -> 食べる", chauTarget != null)
        assertTrue(chauTarget!!.process.contains("finish/completely/end up"))

        val jau = requireForms("読んじゃう", "読む")
        val jauTarget = jau.firstOrNull { it.process.contains("contracted") }
        assertTrue("expected contracted chain for 読んじゃう -> 読む", jauTarget != null)
        val jauForm = jauTarget!!
        assertTrue(jauForm.process.contains("finish/completely/end up"))
    }

    @Test
    fun slurredNegativeConditional() {
        // んなきゃ is recognized as the slurred form of らなきゃ (slang negative conditional).
        val matches = requireForms("行かんなきゃ", "行からなきゃ")
        val target = matches.firstOrNull { it.process.contains("slang negative conditional") }
        assertTrue("expected slang negative conditional chain, got ${matches.map { it.process }}", target != null)

        // The uncontracted casual negative conditional resolves all the way back to 行く.
        val casual = requireForms("行かなきゃ", "行く")
        val casualTarget = casual.firstOrNull { form ->
            form.process.contains("contracted") &&
                form.process.contains("provisional conditional") &&
                form.process.contains("negative")
        }
        assertTrue("expected contracted + conditional + negative chain for 行かなきゃ -> 行く, got ${casual.map { it.process }}", casualTarget != null)
    }

    @Test
    fun katakanaToHiraganaHelper() {
        assertEquals("たべている", katakanaToHiragana("タベテイル"))
        assertEquals("たべている", JitenDeconjugator.katakanaToHiragana("タベテイル"))
        // Prolonged sound mark, kanji and Latin text are left untouched.
        assertEquals("こーひーを飲む", katakanaToHiragana("コーヒーを飲む"))
        assertEquals("こーひー", katakanaToHiragana("コーヒー"))
    }
}
