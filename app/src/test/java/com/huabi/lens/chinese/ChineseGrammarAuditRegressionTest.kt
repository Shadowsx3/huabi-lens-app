package com.huabi.lens.chinese

import com.huabi.lens.grammar.ChineseGrammarDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression coverage from the open-corpus Chinese grammar audit
 * (tools/corpus_audit/zh, data/open_corpus_audit/zh). Every sentence is a
 * short synthetic example, except where marked as a short public-domain
 * snippet from the audited corpus (Lu Xun, 1921; Liu E, 1907).
 */
class ChineseGrammarAuditRegressionTest {

    private fun ids(sentence: String, preferTraditional: Boolean = false, max: Int = 50): List<String> =
        ChineseGrammarDatabase.matchSentence(sentence, max, preferTraditional).map { it.id }

    private fun assertHit(sentence: String, id: String, preferTraditional: Boolean = false) {
        assertTrue("expected $id in: $sentence (got ${ids(sentence, preferTraditional)})", id in ids(sentence, preferTraditional))
    }

    private fun assertNoHit(sentence: String, id: String, preferTraditional: Boolean = false) {
        assertFalse("did not expect $id in: $sentence (got ${ids(sentence, preferTraditional)})", id in ids(sentence, preferTraditional))
    }

    private fun assertAnchorsInSource(sentence: String, preferTraditional: Boolean = false) {
        val points = ChineseGrammarDatabase.matchSentence(sentence, 50, preferTraditional)
        assertTrue(points.isNotEmpty())
        for (p in points) {
            assertTrue("anchor ${p.anchor} is not in source: $sentence", sentence.contains(p.anchor))
        }
    }

    @Test fun `every grammar point matches its own bundled examples`() {
        val misses = ArrayList<String>()
        for (point in ChineseGrammarDatabase.all(false)) {
            for ((i, ex) in point.examples.withIndex()) {
                val found = ChineseGrammarDatabase.matchSentence(ex.ja, 50, false)
                if (found.none { it.id == point.id }) misses.add("${point.id} ex$i: ${ex.ja}")
            }
        }
        assertTrue("own examples not matched: $misses", misses.isEmpty())
    }

    @Test fun `copula is not matched inside conjunctions and remains clausal`() {
        assertNoHit("但是我不知道。", "zh-shi-copula")
        assertNoHit("可是我不知道。", "zh-shi-copula")
        assertNoHit("于是我不知道。", "zh-shi-copula")
        assertNoHit("他总是迟到。", "zh-shi-copula")
        assertNoHit("只是我不知道。", "zh-shi-copula")
        assertNoHit("他只是走了。", "zh-shi-copula")
        assertHit("他是我的老师。", "zh-shi-copula")
        assertHit("这就是我的书。", "zh-shi-copula")
        assertHit("他还是学生。", "zh-shi-copula")
    }

    @Test fun `de complement and lexical de words are separated`() {
        assertNoHit("这个目的很好。", "zh-de-possessive")
        assertNoHit("他的确是老师。", "zh-de-possessive")
        assertNoHit("他仿佛睡着了似的。", "zh-de-possessive")
        assertHit("这是我的书。", "zh-de-possessive")
        assertNoHit("我觉得很好。", "zh-de-complement")
        assertNoHit("显得很高兴。", "zh-de-complement")
        assertNoHit("我得到一本书。", "zh-de-complement")
        assertHit("他跑得很快。", "zh-de-complement")
        assertHit("她高兴得跳了起来。", "zh-de-complement")
        assertNoHit("我得到一本书。", "zh-potential-complement")
        assertNoHit("对不起，我迟到了。", "zh-potential-complement")
        assertNoHit("他了不起。", "zh-potential-complement")
        assertNoHit("对得起父母。", "zh-potential-complement")
        assertHit("这本书我看得懂。", "zh-potential-complement")
        assertNoHit("我得到一本书。", "zh-bixu-dei")
        assertHit("我得走了。", "zh-bixu-dei")
    }

    @Test fun `modal and volition patterns skip noun compounds`() {
        assertNoHit("今天的会议很重要。", "zh-hui-ability")
        assertNoHit("这个音乐会很好听。", "zh-hui-ability")
        assertHit("我会说中文。", "zh-hui-ability")
        assertNoHit("这项功能很好用。", "zh-neng-ability")
        assertNoHit("他的能力很强。", "zh-neng-ability")
        assertHit("我能帮你。", "zh-neng-ability")
        assertHit("我能见到他。", "zh-neng-ability")
        assertNoHit("这是必要的措施。", "zh-yao-want")
        assertNoHit("这是次要的问题。", "zh-yao-want")
        assertHit("我要喝茶。", "zh-yao-want")
        assertNoHit("他的思想很深刻。", "zh-xiang-want")
        assertNoHit("这个理想很难实现。", "zh-xiang-want")
        assertNoHit("请想象一下。", "zh-xiang-want")
        assertHit("我想去中国。", "zh-xiang-want")
    }

    @Test fun `negation prohibition and degree skip lexicalised words`() {
        assertNoHit("我特别喜欢吃别人做的菜。", "zh-bie-prohibition")
        assertNoHit("你不用来。", "zh-bie-prohibition")
        assertNoHit("这件事不要紧。", "zh-bie-prohibition")
        assertHit("别忘了带伞。", "zh-bie-prohibition")
        assertHit("请不要在教室里吃东西。", "zh-bie-prohibition")
        assertNoHit("这件事不但重要，而且很紧急。", "zh-bu-negation")
        assertNoHit("他不过是个孩子。", "zh-bu-negation")
        assertHit("我不喝咖啡。", "zh-bu-negation")
        assertNoHit("洪水淹没了村庄。", "zh-mei-negation")
        assertNoHit("这本书没收了。", "zh-mei-negation")
        assertHit("我没去学校。", "zh-mei-negation")
        assertNoHit("太太来了。", "zh-tai-exclamation")
        assertNoHit("太阳出来了。", "zh-tai-exclamation")
        assertNoHit("他去了太原。", "zh-tai-exclamation")
        assertHit("这个太贵了。", "zh-tai-exclamation")
    }

    @Test fun `comparison question particle and noun compounds are precise`() {
        assertNoHit("他比较高。", "zh-bi-comparison")
        assertNoHit("我们比赛跑步。", "zh-bi-comparison")
        assertNoHit("比如苹果。", "zh-bi-comparison")
        assertNoHit("他比划了一下。", "zh-bi-comparison")
        assertHit("他比我高。", "zh-bi-comparison")
        assertHit("今天比昨天冷一点儿。", "zh-bi-comparison")
        assertNoHit("吗啡是一种药物。", "zh-question-ma")
        assertHit("你是老师吗？", "zh-question-ma")
        assertNoHit("他几乎哭了。", "zh-question-word")
        assertNoHit("哪怕下雨我也去。", "zh-question-word")
        assertNoHit("所剩无几。", "zh-question-word")
        assertHit("你去哪儿？", "zh-question-word")
        assertNoHit("我们去酒吧。", "zh-ba-particle")
        assertHit("我们走吧。", "zh-ba-particle")
    }

    @Test fun `request yixia dou jiu cai and zhi skip non-pattern words`() {
        assertNoHit("我提交了申请材料。", "zh-qing-request")
        assertNoHit("他向大家请教。", "zh-qing-request")
        assertHit("请坐。", "zh-qing-request")
        assertNoHit("他一下车就跑了。", "zh-yixia-soften")
        assertNoHit("天一下雨我就担心。", "zh-yixia-soften")
        assertHit("请等一下。", "zh-yixia-soften")
        assertNoHit("我住在成都。", "zh-dou-all")
        assertHit("我们都是学生。", "zh-dou-all")
        assertNoHit("他取得了很大的成就。", "zh-jiu-then")
        assertNoHit("这件事将就一下吧。", "zh-jiu-then")
        assertHit("他六点就起床了。", "zh-jiu-then")
        assertNoHit("他是个人才。", "zh-cai-only-then")
        assertNoHit("他考中了秀才。", "zh-cai-only-then")
        assertHit("只有努力才能成功。", "zh-cai-only-then")
        assertNoHit("只要努力就会成功。", "zh-zhi-only")
        assertHit("我只喝咖啡。", "zh-zhi-only")
    }

    @Test fun `prepositions conjunction and paired patterns are not lexical fragments`() {
        assertNoHit("他离开家有十年了。", "zh-li-distance")
        assertHit("我家离学校很近。", "zh-li-distance")
        assertNoHit("大家都反对我。", "zh-dui-preposition")
        assertHit("他对我很好。", "zh-dui-preposition")
        assertNoHit("即使我去，他也不去。", "zh-causative-rang")
        assertHit("妈妈让我早点回家。", "zh-causative-rang")
        assertNoHit("他给我一本书。", "zh-gei-benefactive")
        assertHit("他给我买了一本书。", "zh-gei-benefactive")
        assertHit("请把这本书给他。", "zh-gei-benefactive")
        assertNoHit("他给我吧。", "zh-gei-benefactive")
        assertNoHit("他和解了。", "zh-he-conjunction")
        assertNoHit("今天很暖和。", "zh-he-conjunction")
        assertHit("我和他是朋友。", "zh-he-conjunction")
        assertHit("桌上有书和笔。", "zh-he-conjunction")
        assertNoHit("他不过十岁。", "zh-danshi-contrast")
        assertNoHit("不过如此。", "zh-danshi-contrast")
        assertHit("这个很好，但是有点贵。", "zh-danshi-contrast")
        assertNoHit("在过去，人们很穷。", "zh-direction-complement")
        assertHit("他跑过去了。", "zh-direction-complement")
    }

    @Test fun `clause crossing false positives are fixed`() {
        assertNoHit("他只是走了。", "zh-shi-de-focus")
        assertHit("我是昨天来的。", "zh-shi-de-focus")
        assertHit("他是坐飞机去的北京。", "zh-shi-de-focus")
        assertNoHit("先生不准他革命，他再没有别的路。", "zh-xian-zai")
        assertHit("我先洗手，再吃饭。", "zh-xian-zai")
        assertNoHit("一个人就应该努力。", "zh-yi-jiu")
        assertHit("我一回家就睡觉。", "zh-yi-jiu")
        assertHit("他一回家，就睡觉。", "zh-yi-jiu")
        assertNoHit("他以为不足为奇。", "zh-yiwei-zhe")
        assertHit("我们以质量为中心。", "zh-yiwei-zhe")
        assertHit("他以朋友的身份参加了会议。", "zh-yiwei-zhe")
        assertNoHit("他连忙说，大家也都笑了。", "zh-lian-dou")
        assertHit("他连自己的名字都不会写。", "zh-lian-dou")
        assertHit("你是学生，还是老师？", "zh-shi-haishi")
        assertHit("我们坐地铁还是坐公交车？", "zh-shi-haishi")
        assertNoHit("可是他还是走了。", "zh-shi-haishi")
    }

    @Test fun `chule and hai shi examples and causative anchor group`() {
        assertHit("除了周末，我每天都很忙。", "zh-chule-yiwai")
        assertHit("除了汉语以外，他还会说法语。", "zh-chule-yiwai")
        val causative = ChineseGrammarDatabase.matchSentence("妈妈让我早点回家。", 50, false)
            .first { it.id == "zh-causative-rang" }
        assertEquals("让", causative.anchor)
    }

    @Test fun `traditional text keeps source anchors and fixed rules apply`() {
        assertAnchorsInSource("因為下雨了，所以我沒有去公園。", preferTraditional = true)
        assertAnchorsInSource("他是坐飛機去的北京。", preferTraditional = true)
        assertAnchorsInSource("我們以質量為中心。", preferTraditional = true)
        assertAnchorsInSource("請把這本書給他。", preferTraditional = true)
        assertAnchorsInSource("他還是學生。", preferTraditional = true)
        assertNoHit("他以為不足為奇。", "zh-yiwei-zhe", preferTraditional = true)
        assertNoHit("他連忙說，大家也都笑了。", "zh-lian-dou", preferTraditional = true)
        assertNoHit("他不過十歲。", "zh-danshi-contrast", preferTraditional = true)
        assertNoHit("我得到一本書。", "zh-potential-complement", preferTraditional = true)
        assertNoHit("我得到一本書。", "zh-bixu-dei", preferTraditional = true)
        assertNoHit("即使我去，他也不去。", "zh-causative-rang", preferTraditional = true)
        assertNoHit("他特別喜歡別人做的菜。", "zh-bie-prohibition", preferTraditional = true)
    }

    @Test fun `old Gutenberg small comma stops clause crossing`() {
        // Short public-domain snippet, Lu Xun, 阿Q正傳 (1921), Gutenberg edition.
        assertNoHit("他似乎以為不足貴的﹐因為他諱說癩以及一切近於賴的音。", "zh-yiwei-zhe", preferTraditional = true)
        assertNoHit("洋先生不准他革命﹐他再沒有別的路。", "zh-xian-zai", preferTraditional = true)
        assertHit("因為他諱說癩以及一切近於賴的音。", "zh-yinwei-suoyi", preferTraditional = true)
    }

    @Test fun `classical final ye and shi-gu are not modern adverbs or copula`() {
        // Short public-domain snippet, Han Feizi, 初見秦 (Gutenberg edition).
        assertNoHit("白刃在前，斧鑕在後，而卻走不能死也。", "zh-ye-also", preferTraditional = true)
        assertNoHit("是故明主不聽也。", "zh-shi-copula", preferTraditional = true)
        assertNoHit("是故明主不聽也。", "zh-ye-also", preferTraditional = true)
        assertHit("他也是學生。", "zh-ye-also", preferTraditional = true)
        assertHit("他也是學生。", "zh-shi-copula", preferTraditional = true)
    }
}
