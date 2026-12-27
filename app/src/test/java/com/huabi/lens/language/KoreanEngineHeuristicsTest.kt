package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the Korean engine's context heuristics: chat slur
 * masking, citation candidate ordering, 들다/듣다 disambiguation, speaker
 * labels and noun-vs-predicate overreach guards. No Android/KOMORAN needed.
 */
class KoreanEngineHeuristicsTest {

    @Test fun `slurs are masked with same-length neutral punctuation`() {
        val a = KoreanEngine.maskSlursForAnalysis("좋아요ㅋㅋ")
        assertEquals("좋아요!!", a)
        assertEquals(5, a.length)
        assertEquals("좋아요!!!", KoreanEngine.maskSlursForAnalysis("좋아요ㅎㅎ!"))
        assertEquals("좋아요!!!", KoreanEngine.maskSlursForAnalysis("좋아요ㅠㅠ!"))
        assertEquals("ㅋㅋ", KoreanEngine.maskSlursForAnalysis("ㅋㅋ"))
        assertEquals("진짜!!", KoreanEngine.maskSlursForAnalysis("진짜ㅋㅋ"))
    }

    @Test fun `lookup candidates prefer citations over bare stems`() {
        assertEquals(
            listOf("가다", "가"),
            KoreanEngine.prioritizeLookupCandidates("가요", listOf("가요", "가", "가다")),
        )
        assertEquals(
            listOf("그러다", "그렇다", "그래"),
            KoreanEngine.prioritizeLookupCandidates(
                "그래요",
                listOf("그래요", "그래", "그러다", "그렇다"),
            ),
        )
        assertEquals(
            listOf("사과"),
            KoreanEngine.prioritizeLookupCandidates("사과를", listOf("사과를", "사과")),
        )
    }

    @Test fun `deulda and deutda are disambiguated by the preceding object`() {
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", "손을 "))
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", "가방을 "))
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", "마음에 "))
        assertEquals("듣다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", "노래를 "))
        assertEquals("듣다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", "음악을 "))
        assertEquals("듣다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", "이야기를 "))
        assertEquals("듣다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", ""))
        assertEquals("듣다", KoreanEngine.resolveDeuldaOrDeutda("들으세요", "음악을 "))
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들으세요", "손을 "))
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들어요", "가방을 "))
        assertEquals("듣다", KoreanEngine.resolveDeuldaOrDeutda("들어요", "이야기를 "))
    }

    @Test fun `speaker label before colon is recognized`() {
        assertTrue(KoreanEngine.isSpeakerLabelContext("미나: 여기서", 0, 2))
        assertTrue(KoreanEngine.isSpeakerLabelContext("용사 미나: 안녕", 3, 5))
        assertFalse(KoreanEngine.isSpeakerLabelContext("미나를", 0, 2))
        assertFalse(KoreanEngine.isSpeakerLabelContext("미나", 0, 2))
        assertFalse(KoreanEngine.isSpeakerLabelContext("", 0, 0))
    }

    @Test fun `noun homographs are preferred over adjective or verb lemmas`() {
        assertTrue(KoreanEngine.prefersNounOverPredicate("검", "ETM", "을"))
        assertTrue(KoreanEngine.prefersNounOverPredicate("알", "ETM", "을"))
        assertFalse(KoreanEngine.prefersNounOverPredicate("밝", "ETM", "을"))
        assertFalse(KoreanEngine.prefersNounOverPredicate("먹", "ETM", "을"))
        assertFalse(KoreanEngine.prefersNounOverPredicate("검", "JKO", "을"))
    }
}
