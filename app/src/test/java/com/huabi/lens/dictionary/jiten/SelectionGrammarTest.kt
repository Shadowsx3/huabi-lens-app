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
class SelectionGrammarTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun lines(text: String, base: String): List<String> {
        val n = JitenGrammar.explainFor(text, base, ctx).firstOrNull()
        assertNotNull("$text -> $base", n)
        assertEquals(text, n!!.surface)
        assertEquals(base, n.base)
        return n.lines
    }

    @Test fun teMiruWant() {
        val l = lines("食べてみたい", "食べる")
        assertTrue(l.toString(), l.indexOfFirst { it.contains("want") } < l.indexOfFirst { it.contains("try doing") })
        assertTrue(l.toString(), l.any { it.contains("te-form") })
    }

    @Test fun causativeTeMorauPast() {
        val l = lines("読ませてもらった", "読む")
        val order = listOf("past", "receive favor", "te-form", "causative").map { key ->
            l.indexOfFirst { it.contains(key) }
        }
        assertTrue("$l order=$order", order.all { it >= 0 } && order == order.sorted())
    }

    @Test fun negativeRequest() {
        val l = lines("忘れないで", "忘れる")
        assertTrue(l.toString(), l.first().contains("negative request"))
        assertTrue(l.toString(), l.any { it.contains("negative") && !it.contains("request") })
    }

    @Test fun copulaPastAndNegativePast() {
        assertTrue(lines("静かだった", "静か").any { it.contains("copula") })
        val neg = lines("有名じゃなかった", "有名")
        assertTrue(neg.toString(), neg.first().contains("past"))
        assertTrue(neg.toString(), neg.any { it.contains("copula negative") })
    }

    @Test fun directBaseFilteredChains() {
        assertTrue(lines("現れたら", "現れる").first().contains("conditional"))
        assertTrue(lines("戦おう", "戦う").first().contains("volitional"))
        assertTrue(lines("落ち着いて", "落ち着く").first().contains("te-form"))
        assertTrue(lines("静かにならなかった", "静かになる").first().contains("past"))
    }
}
