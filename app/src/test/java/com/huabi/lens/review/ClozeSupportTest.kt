package com.huabi.lens.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plain JUnit tests for plain-text cloze parsing, preview and target wrapping. */
class ClozeSupportTest {

    @Test
    fun parseSeparatesLiteralTextAndDeletions() {
        val parts = ClozeSupport.parse("私は{{c1::猫}}が好きです")
        assertEquals(3, parts.size)
        assertEquals("私は", parts[0].text)
        assertFalse(parts[0].deletion)
        assertEquals("猫", parts[1].text)
        assertTrue(parts[1].deletion)
        assertEquals(1, parts[1].index)
        assertEquals("", parts[1].hint)
        assertEquals("が好きです", parts[2].text)
    }

    @Test
    fun frontHidesOnlyActiveNumberAndShowsHint() {
        val text = "{{c1::猫::animal}}と{{c2::犬}}"
        assertEquals("____ (animal)と犬", ClozeSupport.front(text))
        assertEquals("猫と____", ClozeSupport.front(text, index = 2))
        assertEquals(listOf(1, 2), ClozeSupport.numbers(text))
        assertEquals(2, ClozeSupport.cardCount(text))
        assertEquals(3, ClozeSupport.nextIndex(text))
        assertEquals("猫", ClozeSupport.answer(text))
        assertEquals("犬", ClozeSupport.answer(text, index = 2))
        assertEquals("猫と犬", ClozeSupport.back(text))
        assertEquals("猫と犬", ClozeSupport.strip(text))
    }

    @Test
    fun sameNumberHidesEveryOccurrenceTogether() {
        val text = "{{c1::猫}}と{{c1::猫}}"
        assertEquals("____と____", ClozeSupport.front(text))
        assertEquals("猫と猫", ClozeSupport.back(text))
        assertEquals(listOf(1), ClozeSupport.numbers(text))
        assertEquals(1, ClozeSupport.cardCount(text))
    }

    @Test
    fun frontFallsBackToFirstNumberForUnknownExplicitIndex() {
        val text = "{{c1::猫}}と{{c2::犬}}"
        assertEquals("____と犬", ClozeSupport.front(text, index = 9))
        assertEquals("猫", ClozeSupport.answer(text, index = 9))
        assertNull(ClozeSupport.activeIndex("ふつうの文"))
        assertEquals("", ClozeSupport.answer("ふつうの文"))
    }

    @Test
    fun malformedOrForeignBracesStayLiteralText() {
        val plain = "a { b } c {{hello}} {{c0::zero}} {{c1::unclosed"
        assertFalse(ClozeSupport.hasCloze(plain))
        assertEquals(plain, ClozeSupport.front(plain))
        assertEquals(plain, ClozeSupport.back(plain))
        assertEquals(emptyList<Int>(), ClozeSupport.numbers(plain))
        assertEquals("", ClozeSupport.strip(""))
        assertEquals("", ClozeSupport.front(""))
    }

    @Test
    fun thaiAndCjkClozeWorkWithoutWordBoundaries() {
        val thai = "ฉัน{{c1::กิน}}ข้าวทุกเช้า"
        assertEquals("ฉัน____ข้าวทุกเช้า", ClozeSupport.front(thai))
        assertEquals("กิน", ClozeSupport.answer(thai))
        assertEquals("ฉันกินข้าวทุกเช้า", ClozeSupport.back(thai))

        val chinese = "我每天{{c1::学习::動詞}}汉语"
        assertEquals("我每天____ (動詞)汉语", ClozeSupport.front(chinese))
        assertEquals("学习", ClozeSupport.answer(chinese))
    }

    @Test
    fun wrapTargetWrapsEveryOccurrenceWithOneNumber() {
        assertEquals(
            "{{c1::猫}}と{{c1::猫}}がいる",
            ClozeSupport.wrapTarget("猫と猫がいる", "猫"),
        )
        assertEquals(
            "The {{c1::cat::animal}} sat.",
            ClozeSupport.wrapTarget("The cat sat.", "cat", hint = " animal "),
        )
    }

    @Test
    fun wrapTargetUsesNextNumberAndSkipsExistingDeletions() {
        val first = ClozeSupport.wrapTarget("私は猫が好きです", "猫")!!
        assertEquals("私は{{c1::猫}}が好きです", first)
        val second = ClozeSupport.wrapTarget(first, "好き")!!
        assertEquals("私は{{c1::猫}}が{{c2::好き}}です", second)
        // Already wrapped target is never wrapped a second time.
        assertNull(ClozeSupport.wrapTarget(second, "猫"))
        // An explicit index is honoured.
        assertEquals("私は{{c5::猫}}が好きです", ClozeSupport.wrapTarget("私は猫が好きです", "猫", index = 5))
    }

    @Test
    fun wrapTargetHandlesBlankSentenceMissingTargetAndSanitizesMarkup() {
        assertEquals("{{c1::食べる}}", ClozeSupport.wrapTarget("", "食べる"))
        assertNull(ClozeSupport.wrapTarget("私は猫が好きです", "犬"))
        assertNull(ClozeSupport.wrapTarget("私は猫が好きです", "   "))
        assertEquals("a {{c1::x:y}} b", ClozeSupport.wrapTarget("a x:y b", "x:y"))
        val wrapped = ClozeSupport.wrapTarget("a b c", "b", hint = "h::{{x}}")!!
        assertEquals("a {{c1::b::h:x}} c", wrapped)
        assertEquals("b", ClozeSupport.answer(wrapped))
        assertEquals("a ____ (h:x) c", ClozeSupport.front(wrapped))
        assertNull(ClozeSupport.wrapTarget("a b c", "{x}"))
    }

    @Test
    fun wrapWordWrapsWholePhraseAndRejectsBlank() {
        assertEquals("{{c1::食べる}}", ClozeSupport.wrapWord("食べる"))
        assertEquals("{{c2::食べる::to eat}}", ClozeSupport.wrapWord(" 食べる ", "to eat", index = 2))
        assertEquals("{{c1::食べる}}", ClozeSupport.wrapWord("食べる", index = 0))
        assertEquals("", ClozeSupport.wrapWord("   "))
    }

    @Test
    fun wrapTargetDoesNotBreakUnicodeSurrogatePairsOrThai() {
        val sentence = "ฉันกินข้าวและกินน้ำ"
        val wrapped = ClozeSupport.wrapTarget(sentence, "กิน")!!
        assertEquals("ฉัน{{c1::กิน}}ข้าวและ{{c1::กิน}}น้ำ", wrapped)
        assertEquals("ฉัน____ข้าวและ____น้ำ", ClozeSupport.front(wrapped))
        assertEquals("กิน", ClozeSupport.answer(wrapped))
        assertTrue(ClozeSupport.hasCloze(wrapped))
    }
}
