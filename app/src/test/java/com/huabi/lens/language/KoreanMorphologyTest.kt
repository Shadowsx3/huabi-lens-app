package com.huabi.lens.language

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ordered dictionary-form candidates for the Korean lookup fallback. These
 * backstop the cases where KOMORAN's analyzer tags a whole eojeol as one token
 * (interjections, some formal endings) or where a surface arrives without a
 * morphological split; the first candidate is always the normalized input.
 */
class KoreanMorphologyTest {

    private fun candidates(s: String) = KoreanMorphology.lookupCandidates(s)

    private fun assertHas(word: String, expected: String) {
        val c = candidates(word)
        assertTrue("Expected '$expected' among candidates for '$word': $c", expected in c)
    }

    @Test fun `original normalized input comes first`() {
        for (word in listOf("감사합니다", "먹었습니다", "사람", "사과를", "가요")) {
            val c = candidates(word)
            assertTrue(c.isNotEmpty())
            assertTrue("first candidate for $word should be original: $c", c.first() == word)
        }
    }

    @Test fun `formal polite endings recover the dictionary form`() {
        assertHas("먹었습니다", "먹다")
        assertHas("먹겠습니다", "먹다")
        assertHas("좋았습니다", "좋다")
        assertHas("시작했습니다", "시작하다")
        assertHas("공부합니다", "공부하다")
        assertHas("사랑합니다", "사랑하다")
        assertHas("감사합니다", "감사하다")
        assertHas("사용됩니다", "사용되다")
        assertHas("학생입니다", "학생이다")
        assertHas("학생입니다", "학생")
    }

    @Test fun `polite informal endings recover the dictionary form`() {
        assertHas("먹었어요", "먹다")
        assertHas("먹어요", "먹다")
        assertHas("좋아요", "좋다")
        assertHas("읽어요", "읽다")
        assertHas("했어요", "하다")
        assertHas("갔어요", "가다")
        assertHas("왔어요", "오다")
        assertHas("봤어요", "보다")
        assertHas("썼어요", "쓰다")
        assertHas("좋았어요", "좋다")
        assertHas("사랑해요", "사랑하다")
        assertHas("공부해요", "공부하다")
        assertHas("예요", "이다")
    }

    @Test fun `contracted 요 forms recover uncontracted stems`() {
        assertHas("가요", "가다")
        assertHas("와요", "오다")
        assertHas("봐요", "보다")
        assertHas("줘요", "주다")
        assertHas("써요", "쓰다")
        assertHas("해요", "하다")
        assertHas("좋아요", "좋다")
    }

    @Test fun `noun plus particle surface forms strip the particle`() {
        assertHas("사람은", "사람")
        assertHas("사람이", "사람")
        assertHas("사과를", "사과")
        assertHas("학교에서", "학교")
        assertHas("집으로", "집")
        assertHas("친구와", "친구")
        assertHas("서울까지", "서울")
        assertHas("학생에게", "학생")
        assertHas("한국어에서는", "한국어")
        assertHas("여행자님", "여행자")
        assertHas("친구들", "친구")
    }

    @Test fun `honorific and courtesy endings recover citations`() {
        assertHas("주세요", "주다")
        assertHas("드세요", "드시다")
        assertHas("가세요", "가다")
        assertHas("하세요", "하다")
        assertHas("읽으세요", "읽다")
        assertHas("먹으세요", "먹다")
        assertHas("가십시오", "가다")
        assertHas("읽으십시오", "읽다")
        assertHas("가셨어요", "가다")
        assertHas("가셨어요", "가시다")
        assertHas("드셨어요", "드시다")
        assertHas("오셨어요", "오다")
        assertHas("먹으셨어요", "먹다")
        assertHas("먹을게요", "먹다")
        assertHas("할게요", "하다")
        assertHas("갈게요", "가다")
        assertHas("먹을래요", "먹다")
        assertHas("할래요", "하다")
        assertHas("갈래요", "가다")
        assertHas("갈래", "가다")
    }

    @Test fun `irregular contractions recover citations`() {
        assertHas("고마워요", "고맙다")
        assertHas("바빠요", "바쁘다")
        assertHas("바빴어요", "바쁘다")
        assertHas("아파요", "아프다")
        assertHas("아팠어요", "아프다")
        assertHas("도와요", "돕다")
        assertHas("도왔어요", "돕다")
        assertHas("어때요", "어떻다")
        assertHas("어땠어요", "어떻다")
        assertHas("빨개요", "빨갛다")
        assertHas("하얘요", "하얗다")
        assertHas("추워요", "춥다")
        assertHas("더워요", "덥다")
        assertHas("어려워요", "어렵다")
        assertHas("무서워요", "무섭다")
        assertHas("귀여워요", "귀엽다")
        assertHas("몰라요", "모르다")
        assertHas("기다려요", "기다리다")
        assertHas("가져요", "가지다")
        assertHas("사랑해", "사랑하다")
    }

    @Test fun `있 and 없 keep their stem final ssang siot`() {
        assertHas("있어요", "있다")
        assertHas("있습니다", "있다")
        assertHas("없어요", "없다")
        assertHas("없습니다", "없다")
        assertFalse("이다 must not be offered for 있어요", "이다" in candidates("있어요"))
        assertHas("멋있어요", "멋있다")
        assertHas("재밌어요", "재밌다")
    }

    @Test fun `whole eojeol and chat forms recover safely`() {
        assertHas("아니야", "아니다")
        assertHas("아니에요", "아니다")
        assertHas("그래", "그러다")
        assertHas("그래요", "그러다")
        assertHas("가요", "가다")
        assertHas("좋아", "좋다")
        assertHas("좋아요ㅋㅋ", "좋다")
        assertTrue(
            "Slur input should offer the cleaned surface first: ${candidates("좋아요ㅋㅋ")}",
            candidates("좋아요ㅋㅋ").first() == "좋아요",
        )
        val c = candidates("좋아요ㅋㅋ")
        assertFalse("Slur noise must not leak: $c", c.any { ch -> ch.any { it in "ㅋㅎㅠㅜ" } })
        val greeting = candidates("안녕하세요")
        assertTrue("Greeting keeps its surface: $greeting", greeting.first() == "안녕하세요")
        assertFalse("No fake -다 candidate for greeting: $greeting", greeting.any { it.endsWith("다") })
        assertFalse("필다 must not be offered for 필요", "필다" in candidates("필요"))
        assertFalse("중다 must not be offered for 중요", "중다" in candidates("중요"))
        assertFalse("주다 must not be offered for 주요", "주다" in candidates("주요"))
    }

    @Test fun `noun-hada and noun-ida bases are offered after the compound`() {
        val c = candidates("공부하다")
        assertTrue("공부 in $c", "공부" in c)
        val c2 = candidates("학생이다")
        assertTrue("학생 in $c2", "학생" in c2)
    }

    @Test fun `candidates are deduplicated bounded and never blank`() {
        for (word in listOf("감사합니다", "먹었어요", "사과를", "가", "   ", "", "123", "abc")) {
            val c = candidates(word)
            assertTrue("bounded for '$word': $c", c.size <= 24)
            assertFalse("no blank entries for '$word': $c", c.any { it.isBlank() })
            assertTrue("unique entries for '$word': $c", c.size == c.distinct().size)
        }
        assertTrue(candidates("").isEmpty())
        assertTrue(candidates("   ").isEmpty())
    }

    @Test fun `non-Korean input is returned safely`() {
        assertHas("hello", "hello")
        assertHas("123", "123")
        assertTrue(candidates("hello").size == 1)
    }
}
