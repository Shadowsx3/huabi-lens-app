package com.huabi.lens.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Normalizer

/**
 * Revised Romanization ("as it is said") table for the Korean reading hint.
 * Covers the sound-change families the transcriber implements: liaison,
 * nasalization, liquid assimilation, ㅎ aspiration/deletion, clusters and
 * palatalization, plus pass-through of non-Hangul text.
 */
class KoreanRomanizerTest {

    private fun r(s: String) = KoreanRomanizer.romanize(s)

    @Test fun `basic words and greetings`() {
        assertEquals("annyeonghaseyo", r("안녕하세요"))
        assertEquals("gamsahamnida", r("감사합니다"))
        assertEquals("hangugeo", r("한국어"))
        assertEquals("hangeul", r("한글"))
        assertEquals("seoul", r("서울"))
        assertEquals("busan", r("부산"))
        assertEquals("saram", r("사람"))
        assertEquals("saranghaeyo", r("사랑해요"))
        assertEquals("gyeseyo", r("계세요"))
        assertEquals("hanguk", r("한국"))
    }

    @Test fun `liaison moves final consonants to a vowel-initial syllable`() {
        assertEquals("babeul", r("밥을"))
        assertEquals("mureul", r("물을"))
        assertEquals("osi", r("옷이"))
        assertEquals("kkochi", r("꽃이"))
        assertEquals("meogeoyo", r("먹어요"))
        assertEquals("isseoyo", r("있어요"))
        assertEquals("meogeosseoyo", r("먹었어요"))
        assertEquals("sara", r("살아"))
    }

    @Test fun `clusters before a vowel keep the first consonant and move the second`() {
        assertEquals("ilgeoyo", r("읽어요"))
        assertEquals("anjayo", r("앉아요"))
        assertEquals("neolbeoyo", r("넓어요"))
        assertEquals("haltayo", r("핥아요"))
        assertEquals("gapssi", r("값이"))
        assertEquals("manayo", r("많아요"))
        assertEquals("sireoyo", r("싫어요"))
    }

    @Test fun `clusters before a consonant simplify`() {
        assertEquals("ilgo", r("읽고"))
        assertEquals("ikda", r("읽다"))
        assertEquals("gap", r("값"))
        assertEquals("dak", r("닭"))
        assertEquals("sam", r("삶"))
    }

    @Test fun `h aspiration and deletion`() {
        assertEquals("jota", r("좋다"))
        assertEquals("joayo", r("좋아요"))
        assertEquals("manta", r("많다"))
        assertEquals("silta", r("싫다"))
        assertEquals("noko", r("놓고"))
        assertEquals("chuka", r("축하"))
        assertEquals("ipak", r("입학"))
        assertEquals("haengbokada", r("행복하다"))
        assertEquals("jeonhwa", r("전화"))
        assertEquals("munhwa", r("문화"))
        assertEquals("beonho", r("번호"))
        assertEquals("hwaginhaesseoyo", r("확인했어요"))
        assertEquals("pigonhaeseo", r("피곤해서"))
        assertEquals("nonneun", r("놓는"))
        assertEquals("dachyeoyo", r("닫혀요"))
        assertEquals("dachida", r("닫히다"))
        assertEquals("guchyeo", r("굳혀"))
        assertEquals("muchyeo", r("묻혀"))
    }

    @Test fun `nasalization and liquid rules`() {
        assertEquals("gungmul", r("국물"))
        assertEquals("jongno", r("종로"))
        assertEquals("eumnyo", r("음료"))
        assertEquals("silla", r("신라"))
        assertEquals("baengma", r("백마"))
        assertEquals("dongnip", r("독립"))
        assertEquals("hakgyo", r("학교"))
        assertEquals("guksu", r("국수"))
        assertEquals("mollayo", r("몰라요"))
    }

    @Test fun `palatalization and common contractions`() {
        assertEquals("gachi", r("같이"))
        assertEquals("guji", r("굳이"))
        assertEquals("gwaenchanayo", r("괜찮아요"))
    }

    @Test fun `words break sound changes across whitespace and non-Hangul is preserved`() {
        assertEquals("hal su", r("할 수"))
        assertEquals("annyeong, seoul!", r("안녕, 서울!"))
        assertEquals("abc hangugeo 123", r("abc 한국어 123"))
        assertEquals("", r(""))
        assertEquals("!!", r("!!"))
    }

    @Test fun `lexical exceptions override the regular cluster rules`() {
        assertEquals("bapda", r("밟다"))
        assertEquals("bapgo", r("밟고"))
        assertEquals("bamneun", r("밟는"))
        assertEquals("balba", r("밟아"))
        assertEquals("ilkida", r("읽히다"))
        assertEquals("neoljuk", r("넓죽"))
        assertEquals("halta", r("핥다"))
        assertEquals("haltayo", r("핥아요"))
    }

    @Test fun `particle ui is read as e while lexical ui is kept`() {
        assertEquals("hanguge", r("한국의"))
        assertEquals("chingue", r("친구의"))
        assertEquals("nae", r("나의"))
        assertEquals("urie", r("우리의"))
        assertEquals("hoeui", r("회의"))
        assertEquals("jeongui", r("정의"))
        assertEquals("juui", r("주의"))
        assertEquals("minjujuui", r("민주주의"))
        assertEquals("uisa", r("의사"))
        assertEquals("ui", r("의"))
    }

    @Test fun `decomposed Hangul input is normalized before romanization`() {
        val nfd = Normalizer.normalize("한국어", Normalizer.Form.NFD)
        assertEquals("hangugeo", r(nfd))
        assertTrue(KoreanRomanizer.containsHangul(nfd))
    }

    @Test fun `containsHangul detects composed syllables only`() {
        assertEquals(true, KoreanRomanizer.containsHangul("한국"))
        assertEquals(false, KoreanRomanizer.containsHangul("漢字"))
        assertEquals(false, KoreanRomanizer.containsHangul("english"))
    }
}
