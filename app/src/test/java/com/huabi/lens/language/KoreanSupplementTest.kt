package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KoreanSupplementTest {

    @Test
    fun buildsCommonEntryWithGlossesAndHanja() {
        val entry = KoreanSupplementDictionary.buildEntry(
            surface = "일본",
            glosses = listOf("Japan"),
            hanja = "日本",
            level = "D",
        )
        assertEquals("일본", entry.slug)
        assertEquals("일본", entry.headwords.single().written)
        assertEquals(listOf("Japan"), entry.senses.single().targetDefinitions)
        assertEquals(listOf("日本"), entry.senses.single().misc)
        assertEquals(false, entry.isCommon)
    }

    @Test
    fun levelAMarksWordCommonAndRanksHigh() {
        val entry = KoreanSupplementDictionary.buildEntry(
            surface = "사람",
            glosses = listOf("Person"),
            hanja = "",
            level = "A",
        )
        assertTrue(entry.isCommon!!)
        assertEquals(4, entry.freqScore)
        assertTrue(entry.senses.single().misc.isEmpty())
    }

    @Test
    fun multipleGlossesStayInOneSense() {
        val entry = KoreanSupplementDictionary.buildEntry(
            surface = "눈",
            glosses = listOf("Eyes", "Snow"),
            hanja = "",
            level = "A",
        )
        assertEquals(listOf("Eyes", "Snow"), entry.senses.single().targetDefinitions)
    }
}
