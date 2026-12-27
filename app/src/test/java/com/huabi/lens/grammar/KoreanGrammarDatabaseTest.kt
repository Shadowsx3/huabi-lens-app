package com.huabi.lens.grammar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KoreanGrammarDatabaseTest {

    @Test
    fun allCoversEveryLevelWithOriginalExamples() {
        val all = KoreanGrammarDatabase.all()
        assertTrue("Expected a substantial Korean guide, got ${all.size}", all.size >= 50)
        assertEquals(KoreanGrammarDatabase.LEVELS.toSet(), all.map { it.level }.toSet())
        assertTrue(all.all { it.language == "ko" && it.langTag == "ko" })
        assertTrue(all.all { it.pattern.isNotBlank() && it.romaji.isNotBlank() })
        assertTrue(all.all { it.meaning.isNotBlank() && it.formation.isNotBlank() })
        assertTrue(all.all { it.examples.isNotEmpty() })
        assertTrue(all.all { point ->
            point.examples.all { it.ja.isNotBlank() && it.en.isNotBlank() && it.pinyin.isNotBlank() }
        })
        assertEquals(all.size, all.map { it.id }.distinct().size)
    }

    @Test
    fun searchFindsPatternsRomanizationMeaningsAndLevels() {
        assertTrue(KoreanGrammarDatabase.search("은/는").any { it.id == "ko-topic-eun-neun" })
        assertTrue(KoreanGrammarDatabase.search("eun / neun").any { it.id == "ko-topic-eun-neun" })
        assertTrue(KoreanGrammarDatabase.search("progressive").any { it.id == "ko-go-itda" })
        assertTrue(KoreanGrammarDatabase.search("particle", level = "A1").all { it.level == "A1" })
        assertFalse(KoreanGrammarDatabase.search("zzzzzz").isNotEmpty())
    }
}
