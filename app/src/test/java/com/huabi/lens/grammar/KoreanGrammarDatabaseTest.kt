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

    @Test
    fun searchNormalizesSpacingSlashesAndGrammarNotation() {
        // Typed without spaces / with grammar brackets the guide still finds the point.
        assertEquals("ko-go-sipda", KoreanGrammarDatabase.search("고싶다").first().id)
        assertEquals("ko-topic-eun-neun", KoreanGrammarDatabase.search("은는").first().id)
        assertEquals("ko-object-eul-reul", KoreanGrammarDatabase.search("을를").first().id)
        assertEquals("ko-lgeyo", KoreanGrammarDatabase.search("을게요").first().id)
        assertEquals("ko-future-lgeoyeyo", KoreanGrammarDatabase.search("을 거예요").first().id)
        // "아/어요" is either 아요 or 어요; the stored pattern writes each full form.
        assertEquals("ko-polite-present-ayo", KoreanGrammarDatabase.search("아/어요").first().id)
        assertEquals("ko-subject-i-ga", KoreanGrammarDatabase.search("이/가").first().id)
    }

    @Test
    fun coreTenseFormalAndHonorificPointsAreCovered() {
        assertTrue(KoreanGrammarDatabase.search("past", level = "A2").any { it.id == "ko-past-asseoyo" })
        assertTrue(KoreanGrammarDatabase.search("formal", level = "A2").any { it.id == "ko-formal-polite-seumnida" })
        assertTrue(KoreanGrammarDatabase.search("honorific", level = "B1").any { it.id == "ko-honorific-si" })
        assertTrue(KoreanGrammarDatabase.search("습니다").first().id == "ko-formal-polite-seumnida")
    }
}
