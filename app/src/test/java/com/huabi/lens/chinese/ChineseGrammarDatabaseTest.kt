package com.huabi.lens.chinese

import com.huabi.lens.grammar.ChineseGrammarDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Chinese grammar reference and parser: Simplified/Traditional display,
 * structural matching, anchors for highlighting, priority and guide search.
 */
class ChineseGrammarDatabaseTest {

    @Test fun `reference covers core Mandarin grammar across HSK levels in both scripts`() {
        val simplified = ChineseGrammarDatabase.all(preferTraditional = false)
        val traditional = ChineseGrammarDatabase.all(preferTraditional = true)
        assertTrue("expected a full core library, got ${simplified.size}", simplified.size >= 40)
        assertEquals(simplified.size, traditional.size)
        assertEquals(ChineseGrammarDatabase.LEVELS.toSet(), simplified.map { it.level }.toSet())
        assertTrue(simplified.all { it.language == "zh" && it.langTag == "zh-Hans" })
        assertTrue(traditional.all { it.language == "zh" && it.langTag == "zh-Hant" })
        assertTrue(simplified.all { it.examples.isNotEmpty() && it.notes.isNotBlank() })
        assertTrue(simplified.all { it.pattern.isNotBlank() && it.meaning.isNotBlank() })
        assertTrue(simplified.map { it.id }.toSet().size == simplified.size)
        // Both Chinese scripts are genuinely represented in display copy.
        val sBy = simplified.associateBy { it.id }
        val tBy = traditional.associateBy { it.id }
        val focus = "zh-shi-de-focus"
        assertTrue(sBy.getValue(focus).examples.first().ja.contains("昨天"))
        assertTrue(tBy.getValue(focus).examples.first().ja.contains("來") || tBy.getValue(focus).examples.first().ja.contains("來"))
        val possession = "zh-de-possessive"
        assertTrue(sBy.getValue(possession).examples.first().ja.contains("书"))
        assertTrue(tBy.getValue(possession).examples.first().ja.contains("書"))
        assertNotEquals(sBy.getValue("zh-ruguo-jiu").examples.first().ja, tBy.getValue("zh-ruguo-jiu").examples.first().ja)
    }

    @Test fun `parses core structures with exact anchors in Simplified and Traditional text`() {
        val sentence = "因为下雨了，所以我没有去公园。"
        val points = ChineseGrammarDatabase.matchSentence(sentence, 8)
        val ids = points.map { it.id }
        assertTrue(ids.toString(), "zh-yinwei-suoyi" in ids)
        points.forEach { point ->
            assertTrue("anchor ${point.anchor} must be in the sentence", sentence.contains(point.anchor))
            assertEquals("zh-Hans", point.langTag)
        }
        val traditional = "因為下雨了，所以我沒有去公園。"
        val tPoints = ChineseGrammarDatabase.matchSentence(traditional, 8, preferTraditional = true)
        assertTrue(tPoints.any { it.id == "zh-yinwei-suoyi" })
        tPoints.forEach { point ->
            assertTrue("traditional anchor ${point.anchor} must be in the sentence", traditional.contains(point.anchor))
            assertEquals("zh-Hant", point.langTag)
        }
    }

    @Test fun `recognises ba bei shi de le guo and zhe constructions`() {
        assertTrue(ChineseGrammarDatabase.matchSentence("我把书放在桌子上了。", 8).any { it.id == "zh-ba-construction" })
        assertTrue(ChineseGrammarDatabase.matchSentence("我的手机被偷了。", 8).any { it.id == "zh-bei-passive" })
        assertTrue(ChineseGrammarDatabase.matchSentence("我是昨天来的。", 8).any { it.id == "zh-shi-de-focus" })
        assertTrue(ChineseGrammarDatabase.matchSentence("我去过北京。", 8).any { it.id == "zh-guo-experience" })
        assertTrue(ChineseGrammarDatabase.matchSentence("门开着。", 8).any { it.id == "zh-zhe-state" })
        assertTrue(ChineseGrammarDatabase.matchSentence("我昨天买了一本书。", 8).any { it.id == "zh-le-aspect" })
        assertTrue(ChineseGrammarDatabase.matchSentence("这是我最喜欢的电影。", 8).any { it.id == "zh-de-possessive" })
    }

    @Test fun `recognises modals comparisons complements and conjunctions with priority`() {
        val conjunction = ChineseGrammarDatabase.matchSentence("他不但会说英语，而且会说日语。", 4)
        assertEquals("zh-budan-erqie", conjunction.first().id)
        assertTrue(conjunction.first().anchor.contains("不但"))
        assertTrue(ChineseGrammarDatabase.matchSentence("只有多练习，才能说好中文。", 6).any { it.id == "zh-zhiyou-cai" })
        assertTrue(ChineseGrammarDatabase.matchSentence("无论多忙，他都会坚持读书。", 6).any { it.id == "zh-wulun-dou" })
        assertTrue(ChineseGrammarDatabase.matchSentence("他比我高。", 8).any { it.id == "zh-bi-comparison" })
        assertTrue(ChineseGrammarDatabase.matchSentence("我吃完饭了。", 8).any { it.id == "zh-resultative-complement" })
        assertTrue(ChineseGrammarDatabase.matchSentence("这本书我看得懂。", 8).any { it.id == "zh-potential-complement" })
        assertTrue(ChineseGrammarDatabase.matchSentence("他站起來回答問題。", 8, preferTraditional = true).any { it.id == "zh-direction-complement" })
        assertTrue(ChineseGrammarDatabase.matchSentence("我们班有两个学生。", 8).any { it.id == "zh-liang-two" })
        assertTrue(ChineseGrammarDatabase.matchSentence("你去哪儿？", 8).any { it.id == "zh-question-word" })
    }

    @Test fun `empty text returns no points and max caps results`() {
        assertTrue(ChineseGrammarDatabase.matchSentence("", 6).isEmpty())
        assertTrue(ChineseGrammarDatabase.matchSentence("   ", 6).isEmpty())
        val all = ChineseGrammarDatabase.matchSentence("因为太贵，所以我没有买，而且没有吃。", 2)
        assertEquals(2, all.size)
        assertEquals(0, ChineseGrammarDatabase.matchSentence("我吃饭。", 0).size)
    }

    @Test fun `search covers pattern pinyin meaning tags and HSK levels`() {
        val ba = ChineseGrammarDatabase.search("把", limit = 20)
        assertTrue(ba.any { it.id == "zh-ba-construction" })
        val pinyin = ChineseGrammarDatabase.search("yinwei", limit = 20)
        assertTrue(pinyin.any { it.id == "zh-yinwei-suoyi" })
        val level = ChineseGrammarDatabase.search("", level = "HSK 1", limit = 200)
        assertTrue(level.isNotEmpty())
        assertTrue(level.all { it.level == "HSK 1" })
        val traditional = ChineseGrammarDatabase.search("因為", limit = 20, preferTraditional = true)
        assertTrue(traditional.any { it.id == "zh-yinwei-suoyi" })
        assertFalse(ChineseGrammarDatabase.search("zzzz-not-a-point", limit = 20).isNotEmpty())
    }
}
