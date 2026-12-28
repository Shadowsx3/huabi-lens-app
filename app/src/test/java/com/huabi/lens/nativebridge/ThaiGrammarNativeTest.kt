package com.huabi.lens.nativebridge

import com.huabi.lens.grammar.ThaiGrammarLexicon
import com.huabi.lens.grammar.ThaiTokenKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JNI tests for [ThaiGrammarNative]: the Rust Thai pipeline in `libhuabi_core`
 * (`rust/huabi-core/src/thai_grammar.rs`) is the only Thai tokenizer/matcher.
 * Loads the host dylib built by `:app:cargoBuildHuabiHost` through the
 * per-classloader copy in [ThaiGrammarNative], so plain JUnit is safe.
 */
class ThaiGrammarNativeTest {

    private val conditional = "ถ้าคุณมีเวลาเราก็ไปด้วยกัน"

    @Test
    fun matchSentenceReturnsTypedRowsWithExactSpans() {
        val rows = ThaiGrammarNative.matchSentence(conditional, 6)
        assertEquals(
            listOf(
                "th-if-then-ko", "th-possession-mii", "th-reciprocal-kan", "th-word-order-svo",
            ),
            rows.map { it.entryId },
        )
        val first = rows.first()
        assertEquals(70, first.priority)
        assertEquals(0, first.startToken)
        assertEquals(5, first.endToken)
        assertEquals("ถ้าคุณมีเวลาเราก็", conditional.substring(first.charStart, first.charEnd))
        assertEquals(
            listOf(70, 52, 46, 30),
            rows.map { it.priority },
        )
        for (row in rows) {
            assertTrue("start token", row.startToken <= row.endToken)
            assertTrue("char span", row.charStart < row.charEnd && row.charEnd <= conditional.length)
            assertTrue("priority", row.priority > 0)
        }
        // Rows are ordered by priority descending.
        assertEquals(rows.map { it.priority }.sortedDescending(), rows.map { it.priority })
    }

    @Test
    fun matchSentenceHonoursMaxAndBlankInputs() {
        val capped = ThaiGrammarNative.matchSentence(conditional, 2)
        assertEquals(listOf("th-if-then-ko", "th-possession-mii"), capped.map { it.entryId })
        assertEquals(1, ThaiGrammarNative.matchSentence(conditional, 1).size)
        assertTrue(ThaiGrammarNative.matchSentence(conditional, 0).isEmpty())
        assertTrue(ThaiGrammarNative.matchSentence(conditional, -3).isEmpty())
        assertTrue(ThaiGrammarNative.matchSentence("", 6).isEmpty())
        assertTrue(ThaiGrammarNative.matchSentence("   \n\t ", 6).isEmpty())
        assertTrue(ThaiGrammarNative.matchSentence("Hello world! 12345", 6).isEmpty())
    }

    @Test
    fun multiLineTextKeepsGlobalOffsetsAndIsolatesLines() {
        val text = "คุณชื่ออะไรคะ\nอันนี้อร่อยนะ"
        val rows = ThaiGrammarNative.matchSentence(text, 12)
        val ids = rows.map { it.entryId }
        assertTrue(ids.contains("th-question-arai"))
        assertTrue(ids.contains("th-polite-kha"))
        assertTrue(ids.contains("th-polite-na"))
        val na = rows.first { it.entryId == "th-polite-na" }
        assertEquals("นะ", text.substring(na.charStart, na.charEnd))
        assertTrue(na.charStart > text.indexOf('\n'))

        // ถ้า...ก็ must not span a line break between two sentences.
        val twoLines = "ถ้าฝนตก ฉันอยู่บ้าน\nเขามีเวลา เขาก็ไป"
        val lineIds = ThaiGrammarNative.matchSentence(twoLines, 12).map { it.entryId }
        assertTrue(!lineIds.contains("th-if-then-ko"))
        assertTrue(lineIds.contains("th-if-tha"))
        assertTrue(lineIds.contains("th-particle-ko"))
    }

    @Test
    fun tokenizerRowsAndLexiconWrapperAgree() {
        val sentence = "ฉันกินข้าวที่ร้าน"
        val rows = ThaiGrammarNative.tokenize(sentence)
        assertEquals(
            listOf("ฉัน", "กิน", "ข้าว", "ที่", "ร้าน"),
            rows.map { it.surface },
        )
        assertEquals(listOf(0, 3, 6, 10, 13), rows.map { it.start })
        assertEquals(listOf(3, 6, 10, 13, 17), rows.map { it.end })
        assertTrue(rows.all { it.kindCode == 0 })

        val tokens = ThaiGrammarLexicon.tokenize(sentence)
        assertEquals(rows.map { it.surface }, tokens.map { it.surface })
        assertEquals(rows.map { it.start }, tokens.map { it.start })
        assertEquals(rows.map { it.end }, tokens.map { it.end })
        assertTrue(tokens.all { it.kind == ThaiTokenKind.WORD })

        val mixed = ThaiGrammarLexicon.tokenize("ช่วยพูดช้าๆหน่อยครับ")
        assertEquals(
            listOf("ช่วย", "พูด", "ช้า", "ๆ", "หน่อย", "ครับ"),
            mixed.map { it.surface },
        )
        assertEquals(ThaiTokenKind.OTHER, mixed[3].kind)

        val numeric = ThaiGrammarLexicon.tokenize("มีประชากร 1,996,669 คน")
        val number = numeric.first { it.kind == ThaiTokenKind.NUMBER }
        assertEquals("1,996,669", number.surface)
        assertEquals(10, number.start)
        assertEquals(19, number.end)
        assertTrue(ThaiGrammarLexicon.tokenize("").isEmpty())
    }

    @Test
    fun tokenizerPreservesVerbatimSurfacesIncludingNonBmpCodeUnits() {
        val text = "😀ฉัน"
        val tokens = ThaiGrammarLexicon.tokenize(text)
        assertEquals(3, tokens.size)
        assertEquals(text.substring(0, 1), tokens[0].surface)
        assertEquals(text.substring(1, 2), tokens[1].surface)
        assertEquals("ฉัน", tokens[2].surface)
        assertEquals(2, tokens[2].start)
        assertEquals(5, tokens[2].end)
        assertTrue(tokens.all { it.kind == ThaiTokenKind.OTHER || it.kind == ThaiTokenKind.WORD })
        assertEquals(text, tokens.joinToString("") { it.surface })
    }
}
