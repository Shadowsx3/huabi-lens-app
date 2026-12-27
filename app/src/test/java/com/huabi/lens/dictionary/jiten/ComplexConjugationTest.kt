package com.huabi.lens.dictionary.jiten

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ComplexConjugationTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun iAdjectiveNegativeSugiruPastExplainedInOrder() {
        val note = JitenGrammar.explain("面白くなさすぎた", ctx).firstOrNull()
        assertNotNull(note)
        assertEquals("面白い", note!!.base)
        assertEquals("面白くなさすぎた", note.surface)
        val iPast = note.lines.indexOfFirst { it.contains("past") }
        val iSugi = note.lines.indexOfFirst { it.contains("すぎる") }
        val iNeg = note.lines.indexOfFirst { it.contains("negative") }
        val iAdj = note.lines.indexOfFirst { it.contains("i-adjective") }
        assertTrue(note.lines.toString(), iPast >= 0 && iPast < iSugi && iSugi < iNeg && iNeg < iAdj)
    }

    @Test fun naAdjectiveNaruNegativePast() {
        val note = JitenGrammar.explain("静かにならなかった", ctx).firstOrNull { it.base == "静かになる" }
        assertNotNull(note)
        val lines = note!!.lines
        assertTrue(lines.toString(), lines.any { it.contains("past") })
        assertTrue(lines.toString(), lines.any { it.contains("negative") })
    }

    @Test fun causativePassivePolitePastOrder() {
        val note = JitenGrammar.explain("食べさせられました", ctx).firstOrNull { it.base == "食べる" }
        assertNotNull(note)
        val lines = note!!.lines
        val iPolite = lines.indexOfFirst { it.contains("polite") }
        val iPassive = lines.indexOfFirst { it.contains("passive") }
        val iCaus = lines.indexOfFirst { it.contains("causative") }
        assertTrue(lines.toString(), iPolite >= 0 && iPolite < iPassive && iPassive < iCaus)
    }

    @Test fun highIAdjectiveNegativeSugiru() {
        val note = JitenGrammar.explain("高くなさすぎた", ctx).firstOrNull()
        assertNotNull(note)
        assertEquals("高い", note!!.base)
    }
}
