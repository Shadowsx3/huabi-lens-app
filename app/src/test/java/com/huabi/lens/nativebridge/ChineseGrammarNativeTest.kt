package com.huabi.lens.nativebridge

import com.huabi.lens.grammar.ChineseGrammarDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JNI tests for [ChineseGrammarNative]: the Rust Chinese grammar matcher in
 * `libhuabi_core` (`rust/huabi-core/src/chinese_grammar.rs`) is the only
 * pattern matcher. Loads the host dylib built by `:app:cargoBuildHuabiHost`
 * through the per-classloader copy in [ChineseGrammarNative], so plain JUnit
 * is safe.
 */
class ChineseGrammarNativeTest {

    private val reasonSentence = "因为下雨了，所以我没有去公园。"

    @Test
    fun matchSentenceReturnsTypedRowsWithExactSpans() {
        val rows = ChineseGrammarNative.matchSentence(reasonSentence, 6)
        assertEquals(
            listOf(
                "zh-yinwei-suoyi",
                "zh-you-existence",
                "zh-mei-negation",
                "zh-le-aspect",
                "zh-ordinary-verb-category",
                "zh-zhuyu-predicate",
            ),
            rows.map { it.entryId },
        )
        assertEquals(listOf(112, 78, 76, 70, 20, 15), rows.map { it.priority })
        val first = rows.first()
        assertEquals(0, first.charStart)
        assertEquals(8, first.charEnd)
        assertEquals("因为下雨了，所以", reasonSentence.substring(first.charStart, first.charEnd))
        val mei = rows[1]
        assertEquals("没有", reasonSentence.substring(mei.charStart, mei.charEnd))
        // Rows are ordered by priority descending.
        assertEquals(rows.map { it.priority }.sortedDescending(), rows.map { it.priority })
        for (row in rows) {
            assertTrue("char span", row.charStart < row.charEnd && row.charEnd <= reasonSentence.length)
            assertTrue("priority", row.priority > 0)
        }
    }

    @Test
    fun anchorGroupResolvesToTriggerAndOffsetsAreUtf16() {
        val causative = ChineseGrammarNative.matchSentence("妈妈让我早点回家。", 8)
            .first { it.entryId == "zh-causative-rang" }
        assertEquals(2, causative.charStart)
        assertEquals(3, causative.charEnd)
        assertEquals("让", "妈妈让我早点回家。".substring(causative.charStart, causative.charEnd))

        val emoji = "😀我觉得这本书我看得懂😀。"
        val potential = ChineseGrammarNative.matchSentence(emoji, 8)
            .first { it.entryId == "zh-potential-complement" }
        assertEquals("看得懂", emoji.substring(potential.charStart, potential.charEnd))
        // The leading emoji occupies two UTF-16 code units.
        assertEquals(9, potential.charStart)
        assertEquals(12, potential.charEnd)
    }

    @Test
    fun matchSentenceHonoursMaxAndBlankInputs() {
        assertEquals(
            listOf("zh-yinwei-suoyi", "zh-you-existence"),
            ChineseGrammarNative.matchSentence(reasonSentence, 2).map { it.entryId },
        )
        assertEquals(1, ChineseGrammarNative.matchSentence(reasonSentence, 1).size)
        assertTrue(ChineseGrammarNative.matchSentence(reasonSentence, 0).isEmpty())
        assertTrue(ChineseGrammarNative.matchSentence(reasonSentence, -3).isEmpty())
        assertTrue(ChineseGrammarNative.matchSentence("", 6).isEmpty())
        assertTrue(ChineseGrammarNative.matchSentence("   \n\t ", 6).isEmpty())
        assertTrue(ChineseGrammarNative.matchSentence("Hello world! 12345", 6).isEmpty())
    }

    @Test
    fun acceptPredicatesAndLexicalGuardsRunInRust() {
        val ids = ChineseGrammarNative.matchSentence("他给我一本书。", 8).map { it.entryId }
        assertTrue("gei + object is not benefactive: $ids", "zh-gei-benefactive" !in ids)
        val real = ChineseGrammarNative.matchSentence("他给我买了一本书。", 8).map { it.entryId }
        assertTrue("gei + verb is benefactive: $real", "zh-gei-benefactive" in real)
        val copula = ChineseGrammarNative.matchSentence("但是我不知道。", 8).map { it.entryId }
        assertTrue("但是 is not a copula: $copula", "zh-shi-copula" !in copula)
        val de = ChineseGrammarNative.matchSentence("难道白白地看他们死吗？", 8).map { it.entryId }
        assertTrue("reduplicated 地 adverb: $de", "zh-di-adverbial" in de)
    }

    @Test
    fun databaseDelegatesMatchingToNativeAndKeepsTraditionalAnchors() {
        val traditional = "因為下雨了，所以我沒有去公園。"
        val points = ChineseGrammarDatabase.matchSentence(traditional, 8, preferTraditional = true)
        assertTrue(points.any { it.id == "zh-yinwei-suoyi" })
        for (point in points) {
            assertTrue("anchor ${point.anchor} must be in $traditional", traditional.contains(point.anchor))
            assertEquals("zh-Hant", point.langTag)
        }
        val simplified = ChineseGrammarDatabase.matchSentence(reasonSentence, 8)
        for (point in simplified) {
            assertTrue("anchor ${point.anchor} must be in $reasonSentence", reasonSentence.contains(point.anchor))
            assertEquals("zh-Hans", point.langTag)
        }
    }
}
