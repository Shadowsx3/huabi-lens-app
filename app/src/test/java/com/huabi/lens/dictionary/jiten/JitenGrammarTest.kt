package com.huabi.lens.dictionary.jiten

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class JitenGrammarTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun notesFor(text: String): List<JitenGrammarNote> = JitenGrammar.explain(text, context)

    private fun javaJoined(note: JitenGrammarNote): String = note.lines.joinToString(" ").lowercase()

    @Test
    fun explainsCausativePassivePolitePastChain() {
        val notes = notesFor("食べさせられました")
        val note = notes.firstOrNull { it.base == "食べる" }
        assertNotNull("expected a note for base 食べる", note)
        val found = note!!
        assertEquals("食べさせられました", found.surface)

        val joined = javaJoined(found)
        assertTrue("causative missing: $joined", joined.contains("causative"))
        assertTrue("passive missing: $joined", joined.contains("passive"))
        assertTrue("polite missing: $joined", joined.contains("polite"))
        assertTrue("past missing: $joined", joined.contains("past"))
        // Empty details never leak into lines.
        assertTrue(found.lines.none { it.isEmpty() })
    }

    @Test
    fun explainsTeiru() {
        val note = notesFor("見ている").firstOrNull { it.base == "見る" }
        assertNotNull(note)
        val joined = javaJoined(note!!)
        assertTrue("teiru missing: $joined", joined.contains("teiru"))
        assertTrue("te-form missing: $joined", joined.contains("te-form"))
        assertTrue("ichidan class missing: $joined", joined.contains("ichidan"))
    }

    @Test
    fun explainsPastNegativeAndAdjectiveNegative() {
        val past = notesFor("行った").firstOrNull { it.base == "行く" }
        assertNotNull(past)
        assertTrue(javaJoined(past!!).contains("past"))

        val verbNegative = notesFor("読まない").firstOrNull { it.base == "読む" }
        assertNotNull(verbNegative)
        assertTrue(javaJoined(verbNegative!!).contains("negative"))

        val adjectiveNegative = notesFor("高くない").firstOrNull { it.base == "高い" }
        assertNotNull(adjectiveNegative)
        val adjectiveText = javaJoined(adjectiveNegative!!)
        assertTrue(adjectiveText.contains("negative"))
        assertTrue(adjectiveText.contains("i-adjective"))
    }

    @Test
    fun explainsContractedForms() {
        val chau = notesFor("食べちゃう").firstOrNull { it.base == "食べる" }
        assertNotNull(chau)
        val chauText = javaJoined(chau!!)
        assertTrue(chauText.contains("contracted"))
        assertTrue(chauText.contains("finish"))

        val jau = notesFor("読んじゃう").firstOrNull { it.base == "読む" }
        assertNotNull(jau)
        assertTrue(javaJoined(jau!!).contains("contracted"))
    }

    @Test
    fun explainsSlangNegativeConditional() {
        val notes = notesFor("行かんなきゃ")
        assertTrue(
            "expected a note about the casual negative conditional",
            notes.any { it.base == "行からなきゃ" && it.lines.any { line -> line.contains("negative conditional") } }
        )
        assertTrue(notes.all { it.base != "行かんなきゃ" })
    }

    @Test
    fun onlyDeconjugatedFormsWithRecognizedChainsAreReturned() {
        val notes = notesFor("食べさせられました")
        assertTrue(notes.isNotEmpty())
        assertTrue(notes.all { it.base != "食べさせられました" })
        assertTrue(notes.all { it.surface == "食べさせられました" })
        assertTrue(notes.all { it.lines.isNotEmpty() })
        assertFalse(notes.any { note -> note.lines.any { it.isBlank() } })
    }

    @Test
    fun normalizesKatakanaInputForMatching() {
        val notes = notesFor("タベテイル")
        val note = notes.firstOrNull { it.base == "たべる" }
        assertNotNull("expected katakana input to de-conjugate to たべる", note)
        val found = note!!
        assertEquals("タベテイル", found.surface)
        assertTrue(javaJoined(found).contains("teiru"))
    }

    @Test
    fun blankInputHasNoNotes() {
        assertTrue(JitenGrammar.explain("", context).isEmpty())
        assertTrue(JitenGrammar.explain("   ", context).isEmpty())
    }
}
