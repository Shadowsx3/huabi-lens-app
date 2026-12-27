package com.huabi.lens.ui

import com.huabi.lens.language.NumericCounterLookup
import com.huabi.lens.language.NumericCounterLookup.Pos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the numeric/counter presentation mapping in [SourceWordLookup]:
 * synthesized [NumericCounterLookup.Sense] rows become [SenseDisplay] rows
 * carrying the caller's localized part-of-speech labels and the target
 * language's glosses (English and Spanish), so the lens/card render useful
 * definitions instead of the "No definitions found." placeholder.
 */
class SourceWordLookupNumberTest {

    private val enLabels = mapOf(
        Pos.NUMBER to "Number",
        Pos.NUMERAL to "Numeral",
        Pos.COUNTER to "Counter",
    )
    private val esLabels = mapOf(
        Pos.NUMBER to "Número",
        Pos.NUMERAL to "Numeral",
        Pos.COUNTER to "Clasificador",
    )

    private fun match(surface: String, before: String = "", after: String = ""): NumericCounterLookup.Match =
        NumericCounterLookup.lookup(surface, before, after) ?: error("no numeric match for $surface")

    @Test fun `counter expression becomes a numeral and counter sense with English gloss`() {
        val senses = SourceWordLookup.numericSensesFor(match("3", after = "日"), "en", enLabels)
        assertEquals(1, senses.size)
        assertEquals(listOf("Numeral", "Counter"), senses[0].pos)
        assertEquals("the 3rd day of the month / three days", senses[0].definition)
        assertTrue(senses[0].misc.isEmpty())
    }

    @Test fun `counter expression becomes a Spanish sense with localized labels`() {
        val august = SourceWordLookup.numericSensesFor(match("8月"), "es", esLabels)
        assertEquals(1, august.size)
        assertEquals(listOf("Numeral", "Clasificador"), august[0].pos)
        assertEquals("agosto", august[0].definition)

        val day = SourceWordLookup.numericSensesFor(match("3日"), "es", esLabels)
        assertEquals("el día 3 del mes / 3 días", day[0].definition)
        assertEquals(listOf("Numeral", "Clasificador"), day[0].pos)
    }

    @Test fun `standalone digit carries number label and both reading rows`() {
        val senses = SourceWordLookup.numericSensesFor(match("3"), "en", enLabels)
        assertEquals(2, senses.size)
        assertEquals(listOf("Number"), senses[0].pos)
        assertEquals("three (3); number / numeral", senses[0].definition)
        assertEquals(listOf("Number"), senses[1].pos)
        assertEquals("readings: さん (on), みっつ (native count), み (on)", senses[1].definition)
    }

    @Test fun `standalone digit in Spanish`() {
        val senses = SourceWordLookup.numericSensesFor(match("3"), "es", esLabels)
        assertEquals(listOf("Número"), senses[0].pos)
        assertEquals("tres (3); número / numeral", senses[0].definition)
        assertEquals("lecturas: さん (on), みっつ (conteo nativo), み (on)", senses[1].definition)
    }

    @Test fun `ordinal keeps numeral label and alternate readings get no extra label`() {
        val second = SourceWordLookup.numericSensesFor(match("第2"), "en", enLabels)
        assertEquals(1, second.size)
        assertEquals(listOf("Numeral"), second[0].pos)
        assertEquals("second / number 2", second[0].definition)

        val ninthHour = SourceWordLookup.numericSensesFor(match("9時"), "en", enLabels)
        assertEquals(2, ninthHour.size)
        assertEquals("9 o'clock", ninthHour[0].definition)
        assertEquals(emptyList<String>(), ninthHour[1].pos)
        assertEquals("readings: くじ, きゅうじ", ninthHour[1].definition)
    }

    @Test fun `context merge from a split token reaches the same senses`() {
        // "47" tapped in "午前9時47分" arrives as two spans; contextAfter "分" merges it.
        val merged = match("47", after = "分")
        assertEquals("47分", merged.surface)
        val senses = SourceWordLookup.numericSensesFor(merged, "es", esLabels)
        assertEquals("47 minutos", senses[0].definition)

        val ordinal = match("2", before = "第")
        assertEquals("第2", ordinal.surface)
        assertEquals(
            "segundo / número 2",
            SourceWordLookup.numericSensesFor(ordinal, "es", esLabels)[0].definition,
        )
    }
}
