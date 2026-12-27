package com.huabi.lens.chinese

import com.huabi.lens.language.ChineseWordMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ChineseWordMatch]: hanzi classification (including 〇 and compatibility
 * ideographs), dictionary-worthy tokens among HanLP's punctuation and mixed
 * script terms, and member/reading slicing over Simplified and Traditional
 * words. Pure JVM.
 */
class ChineseEngineWordMatchTest {

    @Test fun `hanzi covers unified, extension A, compatibility and the ideographic zero`() {
        for (c in listOf('一', '中', '㐀', '䶿', '㑺', '\uF900', '〇')) {
            assertTrue("expected hanzi: $c (U+${c.code.toString(16)})", ChineseWordMatch.isHanzi(c))
        }
        for (c in listOf('。', '，', '！', 'A', 'a', '1', 'す', 'ア', '・')) {
            assertFalse("not hanzi: $c", ChineseWordMatch.isHanzi(c))
        }
        assertTrue(ChineseWordMatch.isHanziWord("二〇二六"))
        assertTrue(ChineseWordMatch.isHanziWord("學生"))
        assertFalse(ChineseWordMatch.isHanziWord("3D打印"))
        assertFalse(ChineseWordMatch.isHanziWord(""))
    }

    @Test fun `hanziOf keeps distinct Chinese ideographs in order for the Hanzi row`() {
        assertEquals(listOf('二', '〇', '六', '年'), ChineseWordMatch.hanziOf("二〇二六年"))
        assertEquals(listOf('银', '行'), ChineseWordMatch.hanziOf("银行A"))
        assertEquals(listOf('學', '生'), ChineseWordMatch.hanziOf("學生"))
        assertEquals(emptyList<Char>(), ChineseWordMatch.hanziOf("OK, 3!・ー"))
    }

    @Test fun `full-width punctuation digits and Latin tokens are never lookup-worthy`() {
        // HanLP emits full-width punctuation as ordinary terms (nature w);
        // none of these should become a tappable word.
        for (bad in listOf(
            "", " ", "　", ",", ".", "，", "。", "！", "？", "；", "：", "、",
            "「", "」", "『", "』", "（", "）", "《", "》", "【", "】", "…", "—", "％", "￥",
            "123", "１２３", "OK", "hello", "A", "3D", "%", "😀",
        )) {
            assertFalse("not lookup-worthy: '$bad'", ChineseWordMatch.isLookupWorthy(bad))
        }
    }

    @Test fun `hanzi mixed script and supplementary-plane tokens stay lookup-worthy`() {
        for (good in listOf(
            "你好", "放在", "包里", "3D打印", "T恤", "卡拉OK", "〇", "アニメ", "𠮷", "𠮷野家",
        )) {
            assertTrue("lookup-worthy: '$good'", ChineseWordMatch.isLookupWorthy(good))
        }
    }

    @Test fun `backward maximal match handles the ideographic zero like any hanzi`() {
        assertEquals(
            listOf("二〇", "二六"),
            ChineseWordMatch.pieces("二〇二六", setOf("二〇", "二六")),
        )
        assertEquals(
            listOf("二", "〇", "二", "六"),
            ChineseWordMatch.pieces("二〇二六", emptySet()),
        )
        // Unlisted mixed text keeps its characters: narrowing is only for pure hanzi.
        assertEquals(listOf("3D打印"), ChineseWordMatch.pieces("3D打印", setOf("打印")))
    }

    @Test fun `members of a Traditional compound carry their syllables`() {
        val members = ChineseWordMatch.memberSplit("學生", setOf("學生"), "xué shēng")
        assertEquals(listOf("學", "生"), members.map { it.surface })
        assertEquals(listOf("xué", "shēng"), members.map { it.reading })
        assertEquals(listOf("學", "生"), members.map { it.lookupForm })
    }

    @Test fun `members of a word with the ideographic zero include it`() {
        val members = ChineseWordMatch.memberSplit("二〇二六", setOf("二〇二六"), "èr líng èr liù")
        assertEquals(listOf("二", "〇", "六"), members.map { it.surface })
        assertEquals(listOf("èr", "líng", "liù"), members.map { it.reading })
    }

    @Test fun `member reading hints tolerate extra whitespace and reject blank readings`() {
        val bank = ChineseWordMatch.memberSplit("银行", setOf("银行"), "  yín   háng  ")
        assertEquals(listOf("yín", "háng"), bank.map { it.reading })
        for (reading in listOf(null, "", "   ")) {
            for (span in ChineseWordMatch.memberSplit("银行", setOf("银行"), reading)) {
                assertNull("blank reading yields no hint", span.reading)
            }
        }
    }

    @Test fun `character readings read Traditional hanzi and the ideographic zero`() {
        assertEquals(
            mapOf('銀' to listOf("yín"), '行' to listOf("háng")),
            ChineseWordMatch.characterReadings("銀行", "yín háng"),
        )
        assertEquals(
            mapOf('二' to listOf("èr"), '〇' to listOf("líng"), '六' to listOf("liù")),
            ChineseWordMatch.characterReadings("二〇二六", "èr líng èr liù"),
        )
        // A blank or miscounted reading names no character.
        assertEquals(emptyMap<Char, List<String>>(), ChineseWordMatch.characterReadings("银行", ""))
        assertEquals(emptyMap<Char, List<String>>(), ChineseWordMatch.characterReadings("银行", "   "))
        assertEquals(emptyMap<Char, List<String>>(), ChineseWordMatch.characterReadings("银行", "yínháng"))
        assertEquals(emptyMap<Char, List<String>>(), ChineseWordMatch.characterReadings("银行", "yín"))
    }

    @Test fun `a punctuation-bearing reading still aligns with its headword characters`() {
        assertEquals(
            mapOf(
                '一' to listOf("yī"), '不' to listOf("bù"), '做' to listOf("zuò"),
                '，' to listOf(","), '二' to listOf("èr"), '休' to listOf("xiū"),
            ),
            ChineseWordMatch.characterReadings("一不做，二不休", "yī bù zuò , èr bù xiū"),
        )
    }
}
