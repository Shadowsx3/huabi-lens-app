package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        assertTrue(KoreanEngine.isSpeakerLabelContext("“미나: 안녕”", 1, 3))
        assertTrue(KoreanEngine.isSpeakerLabelContext("(해설: 오늘)", 1, 3))
        assertFalse(KoreanEngine.isSpeakerLabelContext("미나를", 0, 2))
        assertFalse(KoreanEngine.isSpeakerLabelContext("미나", 0, 2))
        assertFalse(KoreanEngine.isSpeakerLabelContext("", 0, 0))
    }

    @Test fun `deulda and deutda cover abstract and body-part states`() {
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", "고개를 "))
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", "잠이 "))
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", "생각이 "))
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", "느낌이 "))
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들어요", "예를 "))
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", "맘에 "))
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들어요", "돈이 "))
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들어", "번쩍 "))
        assertEquals("들다", KoreanEngine.resolveDeuldaOrDeutda("들어라", "장가 "))
        assertEquals("듣다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", "소리를 "))
        assertEquals("듣다", KoreanEngine.resolveDeuldaOrDeutda("들었어요", "못 "))
    }

    @Test fun `noun and interjection citation recovery is limited to predicate endings`() {
        fun candidates(word: String): List<String> = when (word) {
            "영어" -> listOf("영어", "영다")
            "한국어" -> listOf("한국어", "한국다")
            "지난해" -> listOf("지난해", "지난하다")
            "올해" -> listOf("올해", "올하다")
            "여보세요" -> listOf("여보세요", "여보다")
            "천만에요" -> listOf("천만에요", "천만에다")
            "글쎄요" -> listOf("글쎄요", "글쎄다")
            "아아" -> listOf("아아", "아다")
            "자리에다가" -> listOf("자리에다가", "자리에다")
            "대학교래요" -> listOf("대학교래요", "대학교랗다")
            "사랑해요" -> listOf("사랑해요", "사랑하다")
            "감사합니다" -> listOf("감사합니다", "감사하다")
            "가세요" -> listOf("가세요", "가다")
            "아니요" -> listOf("아니요", "아니다")
            "그래요" -> listOf("그래요", "그러다", "그렇다")
            "좋아요" -> listOf("좋아요", "좋다")
            "주무세요" -> listOf("주무세요", "주무다")
            else -> listOf(word)
        }
        for (word in listOf(
            "영어", "한국어", "지난해", "올해", "여보세요", "천만에요",
            "글쎄요", "아아", "자리에다가", "대학교래요",
        )) {
            assertNull(
                "must keep noun/interjection form for $word",
                KoreanEngine.recoverCitationCandidate(word, ::candidates),
            )
        }
        assertEquals("사랑하다", KoreanEngine.recoverCitationCandidate("사랑해요", ::candidates))
        assertEquals("감사하다", KoreanEngine.recoverCitationCandidate("감사합니다", ::candidates))
        assertEquals("가다", KoreanEngine.recoverCitationCandidate("가세요", ::candidates))
        assertEquals("아니다", KoreanEngine.recoverCitationCandidate("아니요", ::candidates))
        assertEquals("그러다", KoreanEngine.recoverCitationCandidate("그래요", ::candidates))
        assertEquals("좋다", KoreanEngine.recoverCitationCandidate("좋아요", ::candidates))
        assertEquals("주무시다", KoreanEngine.recoverCitationCandidate("주무세요", ::candidates))
    }

    @Test fun `honorific jumusida and noun reported speech stay safe`() {
        val cands = { word: String ->
            when (word) {
                "주무셨습니까" -> listOf("주무셨습니까", "주무다", "주무시다")
                "주무세요" -> listOf("주무세요", "주무다")
                "대학교래요" -> listOf("대학교래요", "대학교랗다")
                else -> listOf(word)
            }
        }
        assertEquals("주무시다", KoreanEngine.recoverCitationCandidate("주무셨습니까", cands))
        assertEquals("주무시다", KoreanEngine.recoverCitationCandidate("주무세요", cands))
        assertNull(KoreanEngine.recoverCitationCandidate("대학교래요", cands))
    }

    @Test fun `known predicate corrections fix deusida deulda jitda natda without harming deseuda`() {
        assertEquals("드세다", KoreanEngine.applyKnownPredicateCorrection("드세게", "드세다", ""))
        assertEquals("드세다", KoreanEngine.applyKnownPredicateCorrection("드세다", "드세다", ""))
        assertEquals("드시다", KoreanEngine.applyKnownPredicateCorrection("드세요", "드세다", ""))
        assertEquals("드시다", KoreanEngine.applyKnownPredicateCorrection("드셨어요", "드시다", ""))
        assertEquals("드시다", KoreanEngine.applyKnownPredicateCorrection("드셔요", "드시다", ""))
        assertEquals("드시다", KoreanEngine.applyKnownPredicateCorrection("드시고", "드시다", ""))
        assertEquals("주무시다", KoreanEngine.applyKnownPredicateCorrection("주무세요", "주무다", ""))
        assertEquals("들다", KoreanEngine.applyKnownPredicateCorrection("들었어요", "들다", "고개를 "))
        assertEquals("듣다", KoreanEngine.applyKnownPredicateCorrection("들었어요", "들다", "노래를 "))
        assertEquals("짓다", KoreanEngine.applyKnownPredicateCorrection("지었어요", "지다", ""))
        assertEquals("돕다", KoreanEngine.applyKnownPredicateCorrection("도와요", "돕다", ""))
        assertEquals("낫다", KoreanEngine.applyKnownPredicateCorrection("나아요", "나다", ""))
    }

    @Test fun `noun homographs are preferred over adjective or verb lemmas`() {
        assertTrue(KoreanEngine.prefersNounOverPredicate("검", "ETM", "을"))
        assertTrue(KoreanEngine.prefersNounOverPredicate("알", "ETM", "을"))
        assertFalse(KoreanEngine.prefersNounOverPredicate("밝", "ETM", "을"))
        assertFalse(KoreanEngine.prefersNounOverPredicate("먹", "ETM", "을"))
        assertFalse(KoreanEngine.prefersNounOverPredicate("검", "JKO", "을"))
    }
}
