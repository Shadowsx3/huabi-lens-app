package com.huabi.lens.grammar

import com.huabi.lens.language.ChineseScriptVariant
import com.huabi.lens.translation.ChineseScriptConverter
import java.util.Locale

/**
 * Original Mandarin Chinese grammar reference and sentence parser, built for
 * Simplified and Traditional readers.
 *
 * Matching runs on a Simplified normalization of the sentence (OpenCC
 * Traditional to Simplified) so every pattern is declared once. Returned
 * points carry the exact surface that triggered them in [GrammarPoint.anchor]
 * so cards can highlight the construction in the original sentence. Display
 * strings and examples are converted to Traditional when the reader is on
 * [ChineseScriptVariant.TRADITIONAL] (or one of its regional variants).
 *
 * Pure Kotlin plus the pure-Java OpenCC converter: no Android Context and no
 * native matcher, so it is fully unit-testable and works offline.
 */
object ChineseGrammarDatabase {

    const val LANGUAGE = "zh"

    /** Grade bands used by the Chinese grammar guide. */
    val LEVELS: List<String> = listOf("HSK 1", "HSK 2", "HSK 3", "HSK 4", "HSK 5", "HSK 6")

    private const val CJK = "[\\u4e00-\\u9fff]"
    private const val NOT_END = "[^。！？!?，,；;：:\\n]"
    private const val NOT_SENT = "[^。！？!?\\n]"

    private class Rule(
        val regex: Regex,
        val priority: Int = 50,
        val anchorGroup: Int = 0,
        val accept: (String, MatchResult) -> Boolean = { _, _ -> true },
    )

    private class Entry(
        val id: String,
        val pattern: String,
        val pinyin: String,
        val level: String,
        val meaning: String,
        val formation: String,
        val notes: String,
        val tags: List<String>,
        val examples: List<Example>,
        val rules: List<Rule>,
    )

    private class Example(
        val zh: String,
        val pinyin: String,
        val en: String,
    )

    private fun rule(
        source: String,
        priority: Int = 50,
        anchorGroup: Int = 0,
        accept: (String, MatchResult) -> Boolean = { _, _ -> true },
    ) = Rule(Regex(source), priority, anchorGroup, accept)

    private fun ex(zh: String, pinyin: String, en: String) = Example(zh, pinyin, en)

    private fun entry(
        id: String,
        pattern: String,
        pinyin: String,
        level: String,
        meaning: String,
        formation: String,
        notes: String,
        tags: List<String>,
        examples: List<Example>,
        vararg rules: Rule,
    ) = Entry(id, pattern, pinyin, level, meaning, formation, notes, tags, examples, rules.toList())

    // High-priority structural patterns (100+), conjunctions (90), aspects
    // and models (70-85), particles/adverbs (40-65).
    private val ENTRIES: List<Entry> = listOf(
        entry(
            id = "zh-shi-de-focus",
            pattern = "是…的（强调）",
            pinyin = "shì ... de",
            level = "HSK 3",
            meaning = "focuses attention on the detail before 的 (who, when, where, how)",
            formation = "Subject + 是 + focused detail + Verb/的, or Verb + 的 + focused detail",
            notes = "Use 是…的 to spotlight information already understood as part of a past event: 我是昨天来的 (It was yesterday that I came). The 是 is often dropped in speech. Do not confuse with a simple 是 copula sentence.",
            tags = listOf("structure", "focus", "past"),
            examples = listOf(
                ex("我是昨天来的。", "Wǒ shì zuótiān lái de.", "It was yesterday that I came."),
                ex("他是坐飞机去的北京。", "Tā shì zuò fēijī qù de Běijīng.", "He went to Beijing by plane."),
            ),
            rule("""是[^。！？!?\n]{1,24}的(?=[。！？!?，,\s]|$)""", priority = 120),
        ),
        entry(
            id = "zh-ba-construction",
            pattern = "把 + 宾语 + 动词",
            pinyin = "bǎ + object + verb",
            level = "HSK 3",
            meaning = "disposes of an object with a definite result or change (disposal construction)",
            formation = "Subject + 把 + Object + Verb + result/direction/了",
            notes = "The object after 把 is usually definite and known. The verb needs a result, direction, aspect marker or quantified phrase: 把书放在桌子上 (put the book on the table), not bare *把书放. 把 is never used with 是, 有, 在, 来, 去 or mental-state verbs such as 喜欢, 知道.",
            tags = listOf("structure", "object", "result"),
            examples = listOf(
                ex("我把书放在桌子上了。", "Wǒ bǎ shū fàng zài zhuōzi shang le.", "I put the book on the table."),
                ex("请把窗户打开。", "Qǐng bǎ chuānghu dǎkāi.", "Please open the window."),
            ),
            rule("""把$NOT_END{1,10}(?:放|拿|送|给|开|关|写|做|吃|喝|看|听|说|交|还|带|洗|打|卖|买|借|搬|修|改|翻译|用完|做好|吃完|看完|写完|送|忘|记|擦|扫|关掉|打开|放在|放到|送给|交给|借给|翻开|收好|准备好)""", priority = 130),
            rule("""把[我你他她它咱这那]""", priority = 126),
        ),
        entry(
            id = "zh-bei-passive",
            pattern = "被 +（施事）+ 动词",
            pinyin = "bèi + (agent) + verb",
            level = "HSK 3",
            meaning = "passive: something is done to the subject, often with an unwelcome result",
            formation = "Receiver + 被 + (Agent) + Verb + 了/result",
            notes = "The agent after 被 can be omitted: 我的自行车被偷了 (My bike was stolen). 叫 and 让 can replace 被 in spoken Chinese when an agent follows: 杯子叫他打破了. Unlike English passive, the verb still takes a result or 了.",
            tags = listOf("structure", "passive"),
            examples = listOf(
                ex("我的手机被偷了。", "Wǒ de shǒujī bèi tōu le.", "My phone was stolen."),
                ex("门被风关上了。", "Mén bèi fēng guān shàng le.", "The door was closed by the wind."),
            ),
            rule("""被(?:[^。！？!?，,\n]{1,6})?(?:打|抓|吃|喝|拿|偷|骗|批评|表扬|邀请|告诉|发现|看见|听见|选|派|叫|让|给|关|开|修|弄|杀|咬|踢|骂|罚|拦|困|感动|吓|急|难住|问|找到|偷走|打破|关上|打开|弄坏)""", priority = 125),
        ),
        entry(
            id = "zh-shi-haishi",
            pattern = "是…还是…？",
            pinyin = "shì ... háishì ...?",
            level = "HSK 2",
            meaning = "alternative question: is it A or B?",
            formation = "是 + A + 还是 + B + ？ (or A + 还是 + B + ？)",
            notes = "还是 asks a choice in a question: 你喝茶还是喝咖啡？ In a statement ('or'), use 或者 instead: 我喝茶或者咖啡都可以.",
            tags = listOf("question", "choice", "conjunction"),
            examples = listOf(
                ex("你是学生还是老师？", "Nǐ shì xuésheng háishì lǎoshī?", "Are you a student or a teacher?"),
                ex("我们坐地铁还是坐公交车？", "Wǒmen zuò dìtiě háishì zuò gōngjiāochē?", "Shall we take the subway or the bus?"),
            ),
            rule("""是$NOT_END{1,14}还是""", priority = 118),
        ),
        entry(
            id = "zh-yinwei-suoyi",
            pattern = "因为…所以…",
            pinyin = "yīnwèi ... suǒyǐ ...",
            level = "HSK 2",
            meaning = "because ... therefore ... (cause and result)",
            formation = "因为 + Cause,（所以）+ Result",
            notes = "In everyday speech 因为…所以 is a pair, though 所以 is often omitted when the cause is short. 因为 answers 为什么: 因为下雨，所以没去 (It rained, so I did not go).",
            tags = listOf("conjunction", "cause", "result"),
            examples = listOf(
                ex("因为下雨了，所以我没去公园。", "Yīnwèi xiàyǔ le, suǒyǐ wǒ méi qù gōngyuán.", "Because it rained, I did not go to the park."),
                ex("因为太贵，所以我没有买。", "Yīnwèi tài guì, suǒyǐ wǒ méiyǒu mǎi.", "It was too expensive, so I did not buy it."),
            ),
            rule("""因为$NOT_SENT{1,40}所以""", priority = 112),
            rule("""因为$NOT_END{1,24}""", priority = 94),
        ),
        entry(
            id = "zh-suiran-danshi",
            pattern = "虽然…但是…",
            pinyin = "suīrán ... dànshì ...",
            level = "HSK 2",
            meaning = "although ... (but) ...",
            formation = "虽然 + A,（但是/可是/不过）+ B",
            notes = "The clause after 虽然 states a fact that contrasts with the main clause. English 'although' cannot take 'but', but Chinese normally keeps 但是 or 可是. 可是 is more spoken; 不过 is softer.",
            tags = listOf("conjunction", "contrast"),
            examples = listOf(
                ex("虽然天气很冷，但是我还是去跑步了。", "Suīrán tiānqì hěn lěng, dànshì wǒ háishi qù pǎobù le.", "Although the weather was cold, I still went running."),
                ex("虽然很累，可是他很开心。", "Suīrán hěn lèi, kěshì tā hěn kāixīn.", "Although he was tired, he was happy."),
            ),
            rule("""(?:虽然|虽说|尽管)$NOT_SENT{1,36}(?:但是|可是|不过|还是|然而)""", priority = 112),
            rule("""(?:虽然|虽说|尽管)$NOT_END{1,24}""", priority = 92),
        ),
        entry(
            id = "zh-ruguo-jiu",
            pattern = "如果…就…",
            pinyin = "rúguǒ ... jiù ...",
            level = "HSK 2",
            meaning = "if ... then ...",
            formation = "如果/要是 + Condition,（就/那么）+ Result",
            notes = "要是 is more conversational than 如果. 就 often comes before the result verb; it is not required, but it makes the conditional link clear. Use 的话 at the end of the condition for extra emphasis: 下雨的话，我就不去了.",
            tags = listOf("conjunction", "condition"),
            examples = listOf(
                ex("如果明天有时间，我就去看你。", "Rúguǒ míngtiān yǒu shíjiān, wǒ jiù qù kàn nǐ.", "If I have time tomorrow, I will come to see you."),
                ex("要是你不喜欢，就告诉我。", "Yàoshi nǐ bù xǐhuan, jiù gàosu wǒ.", "If you do not like it, just tell me."),
            ),
            rule("""(?:如果|要是|假如|若是)$NOT_SENT{1,36}(?:就|那么)""", priority = 110),
            rule("""(?:如果|要是|假如|若是)$NOT_END{1,24}""", priority = 92),
        ),
        entry(
            id = "zh-zhiyao-jiu",
            pattern = "只要…就…",
            pinyin = "zhǐyào ... jiù ...",
            level = "HSK 3",
            meaning = "as long as ... then ... (sufficient condition)",
            formation = "只要 + Condition, 就 + Result",
            notes = "只要 introduces a condition that is enough for the result. Compare 只有…才, which introduces the only condition that works. The 就 is usually placed before the verb in the result clause.",
            tags = listOf("conjunction", "condition", "sufficient"),
            examples = listOf(
                ex("只要努力，就一定能学会。", "Zhǐyào nǔlì, jiù yí dìng néng xuéhuì.", "As long as you work hard, you can certainly learn it."),
                ex("只要不下雨，我们就去爬山。", "Zhǐyào bú xiàyǔ, wǒmen jiù qù páshān.", "As long as it does not rain, we will go hiking."),
            ),
            rule("""只要$NOT_SENT{1,34}就""", priority = 112),
        ),
        entry(
            id = "zh-zhiyou-cai",
            pattern = "只有…才…",
            pinyin = "zhǐyǒu ... cái ...",
            level = "HSK 3",
            meaning = "only if ... then ... (necessary condition)",
            formation = "只有 + Condition, 才 + Result",
            notes = "只有 marks the one condition that makes the result possible; 才 stresses that the result comes only after that condition. An optional 的时候 / 以后 may close the 只有 clause.",
            tags = listOf("conjunction", "condition", "necessary"),
            examples = listOf(
                ex("只有多练习，才能说好中文。", "Zhǐyǒu duō liànxí, cáinéng shuō hǎo Zhōngwén.", "Only by practicing more can you speak Chinese well."),
                ex("只有他有钥匙。", "Zhǐyǒu tā yǒu yàoshi.", "Only he has the key."),
            ),
            rule("""只有$NOT_SENT{1,34}才""", priority = 112),
            rule("""只有$NOT_END{1,20}""", priority = 90),
        ),
        entry(
            id = "zh-budan-erqie",
            pattern = "不但…而且…",
            pinyin = "bùdàn ... érqiě ...",
            level = "HSK 3",
            meaning = "not only ... but also ...",
            formation = "不但 + A, 而且/还/也 + B",
            notes = "When the subject of both clauses is the same, put 不但 before the subject or after it? Put the subject first and 不但 after it: 他不但会说英语，而且会说日语. 不仅 is a common formal alternative to 不但.",
            tags = listOf("conjunction", "addition", "progression"),
            examples = listOf(
                ex("他不但会说英语，而且会说日语。", "Tā búdàn huì shuō Yīngyǔ, érqiě huì shuō Rìyǔ.", "He can speak not only English but also Japanese."),
                ex("这件事不仅重要，而且很紧急。", "Zhè jiàn shì bùjǐn zhòngyào, érqiě hěn jǐnjí.", "This matter is not only important but also urgent."),
            ),
            rule("""(?:不但|不仅|不只)$NOT_SENT{1,30}(?:而且|并且|还|也)""", priority = 108),
        ),
        entry(
            id = "zh-jiran-jiu",
            pattern = "既然…就…",
            pinyin = "jìrán ... jiù ...",
            level = "HSK 4",
            meaning = "since ... then ... (given an accepted fact, draw the consequence)",
            formation = "既然 + Fact, 就 + Conclusion",
            notes = "既然 treats the first clause as something both speakers already accept. The second clause gives the natural conclusion or decision: 既然你来了，就一起吃饭吧.",
            tags = listOf("conjunction", "cause", "inference"),
            examples = listOf(
                ex("既然你来了，就一起吃饭吧。", "Jìrán nǐ lái le, jiù yìqǐ chīfàn ba.", "Since you are here, let us eat together."),
                ex("既然决定了，就不要放弃。", "Jìrán juédìng le, jiù búyào fàngqì.", "Since you have decided, do not give up."),
            ),
            rule("""既然$NOT_SENT{1,30}就""", priority = 108),
        ),
        entry(
            id = "zh-wulun-dou",
            pattern = "无论…都…",
            pinyin = "wúlùn ... dōu ...",
            level = "HSK 4",
            meaning = "no matter what/who/how ... still ...",
            formation = "无论/不管 + Question word or alternative, 都/也 + Result",
            notes = "The 无论 / 不管 clause contains a question word (什么, 谁, 怎么) or a pair like A 还是 B. The main clause takes 都 or 也 before the verb: 无论多忙，他都坚持读书.",
            tags = listOf("conjunction", "concession", "condition"),
            examples = listOf(
                ex("无论多忙，他都会坚持读书。", "Wúlùn duō máng, tā dōu huì jiānchí dúshū.", "No matter how busy he is, he keeps reading."),
                ex("不管天气怎么样，我们都要出发。", "Bùguǎn tiānqì zěnmeyàng, wǒmen dōu yào chūfā.", "No matter what the weather is like, we will set off."),
            ),
            rule("""(?:无论|不管|不论)$NOT_SENT{1,32}(?:都|也)""", priority = 106),
        ),
        entry(
            id = "zh-jishi-ye",
            pattern = "即使…也…",
            pinyin = "jíshǐ ... yě ...",
            level = "HSK 4",
            meaning = "even if ... still ...",
            formation = "即使/哪怕 + Concession, 也 + Result",
            notes = "即使 introduces a hypothetical concession: the result holds even in that extreme case. 哪怕 is more emphatic and conversational: 哪怕下雨，我也要去.",
            tags = listOf("conjunction", "concession", "hypothetical"),
            examples = listOf(
                ex("即使下雨，我也会去。", "Jíshǐ xiàyǔ, wǒ yě huì qù.", "Even if it rains, I will go."),
                ex("哪怕再难，我们也要试试。", "Nǎpà zài nán, wǒmen yě yào shìshi.", "Even if it is harder still, we still want to try."),
            ),
            rule("""(?:即使|哪怕|纵然)$NOT_SENT{1,30}(?:也|都)""", priority = 106),
        ),
        entry(
            id = "zh-chule-yiwai",
            pattern = "除了…以外，还/都…",
            pinyin = "chúle ... yǐwài, hái/dōu ...",
            level = "HSK 3",
            meaning = "besides / except for ... (also) ...",
            formation = "除了 + A + 以外，还/也 + Addition (or 都 + Result for 'except')",
            notes = "With 还 or 也 after the comma, 除了 adds: 除了汉语以外，他还会说法语. With 都 or a negative, it excludes: 除了我以外，大家都知道了. 以外 can be replaced by 之外.",
            tags = listOf("conjunction", "inclusion", "exclusion"),
            examples = listOf(
                ex("除了汉语以外，他还会说法语。", "Chúle Hànyǔ yǐwài, tā hái huì shuō Fǎyǔ.", "Besides Chinese, he can also speak French."),
                ex("除了周末，我每天都很忙。", "Chúle zhōumò, wǒ měitiān dōu hěn máng.", "Except for weekends, I am busy every day."),
            ),
            rule("""除了$NOT_SENT{1,28}(?:以外|之外)$NOT_SENT{1,18}(?:还|也|都)""", priority = 104),
            rule("""除了$NOT_END{1,24}(?:以外|之外)""", priority = 88),
        ),
        entry(
            id = "zh-yibian-yibian",
            pattern = "一边…一边…",
            pinyin = "yìbiān ... yìbiān ...",
            level = "HSK 2",
            meaning = "does one thing while doing another at the same time",
            formation = "一边 + Verb Phrase 1, 一边 + Verb Phrase 2",
            notes = "Both verbs describe actions that run at the same time, usually with the same subject. 一面…一面 is a more formal variant; 一边 can be shortened to 边 in fast speech.",
            tags = listOf("conjunction", "simultaneous", "action"),
            examples = listOf(
                ex("他一边听音乐，一边写作业。", "Tā yìbiān tīng yīnyuè, yìbiān xiě zuòyè.", "He listens to music while doing homework."),
                ex("我们一边走，一边聊天吧。", "Wǒmen yìbiān zǒu, yìbiān liáotiān ba.", "Let us chat while we walk."),
            ),
            rule("""一边$NOT_SENT{1,26}一边""", priority = 104),
            rule("""一面$NOT_SENT{1,26}一面""", priority = 104),
        ),
        entry(
            id = "zh-yi-jiu",
            pattern = "一…就…",
            pinyin = "yī ... jiù ...",
            level = "HSK 3",
            meaning = "as soon as ... then ...; every time ...",
            formation = "一 + Verb/Adjective, 就 + Result",
            notes = "The 一 clause names the event that immediately triggers the 就 clause: 我一回家就睡觉 (As soon as I get home, I sleep). It also describes repeated habits: 他一喝酒就脸红.",
            tags = listOf("conjunction", "time", "sequence"),
            examples = listOf(
                ex("我一回家就睡觉。", "Wǒ yì huí jiā jiù shuìjiào.", "As soon as I get home, I go to sleep."),
                ex("他一紧张就说不出话。", "Tā yì jǐnzhāng jiù shuōbuchū huà.", "Whenever he gets nervous, he cannot speak."),
            ),
            rule("""一$NOT_SENT{1,12}就$CJK""", priority = 102),
        ),
        entry(
            id = "zh-xian-zai",
            pattern = "先…再/然后…",
            pinyin = "xiān ... zài/ránhòu ...",
            level = "HSK 2",
            meaning = "first ... then ... (ordered sequence)",
            formation = "先 + Action 1, 再/然后 + Action 2",
            notes = "先 marks the first step; 再 (again/then) or 然后 (after that) introduces the next step. 再 focuses on the order; 然后 simply links what happens next.",
            tags = listOf("conjunction", "sequence", "time"),
            examples = listOf(
                ex("我先洗手，再吃饭。", "Wǒ xiān xǐshǒu, zài chīfàn.", "I wash my hands first, then eat."),
                ex("先做完作业，然后去玩。", "Xiān zuòwán zuòyè, ránhòu qù wán.", "Finish the homework first, then go play."),
            ),
            rule("""先$NOT_SENT{1,18}(?:再|然后)""", priority = 100),
        ),
        entry(
            id = "zh-lian-dou",
            pattern = "连…都/也…",
            pinyin = "lián ... dōu/yě ...",
            level = "HSK 3",
            meaning = "even ... (also / not even ...)",
            formation = "连 + Noun/Verb + 都/也 + Verb",
            notes = "连 raises an extreme example to show how strong a statement is: 他连自己的名字都不会写 (He cannot even write his own name). With a negative it means 'not even'.",
            tags = listOf("structure", "emphasis", "concession"),
            examples = listOf(
                ex("他连自己的名字都不会写。", "Tā lián zìjǐ de míngzi dōu bú huì xiě.", "He cannot even write his own name."),
                ex("连小孩子也知道这个道理。", "Lián xiǎoháizi yě zhīdào zhège dàolǐ.", "Even a child knows this truth."),
            ),
            rule("""连$NOT_SENT{1,14}(?:都|也)""", priority = 96),
        ),
        entry(
            id = "zh-chufei",
            pattern = "除非…否则/才…",
            pinyin = "chúfēi ... fǒuzé/cái ...",
            level = "HSK 5",
            meaning = "unless ...; only if ...",
            formation = "除非 + Condition,（否则/不然）+ Result",
            notes = "除非 introduces the only exception that can change the result. 否则 / 不然 means 'otherwise'; 才 emphasizes that the result happens only under that condition.",
            tags = listOf("conjunction", "condition", "exception"),
            examples = listOf(
                ex("除非你替我值班，否则我不能去。", "Chúfēi nǐ tì wǒ zhíbān, fǒuzé wǒ bùnéng qù.", "Unless you cover my shift, I cannot go."),
                ex("除非下雨，否则比赛照常进行。", "Chúfēi xiàyǔ, fǒuzé bǐsài zhàocháng jìnxíng.", "Unless it rains, the match will go ahead as usual."),
            ),
            rule("""除非$NOT_SENT{1,24}(?:否则|不然|才)""", priority = 96),
        ),
        entry(
            id = "zh-yiwei-zhe",
            pattern = "以…为…",
            pinyin = "yǐ ... wéi ...",
            level = "HSK 5",
            meaning = "take ... as ...; regard ... as ...",
            formation = "以 + A + 为 + B",
            notes = "A formal written pattern: 以质量为中心 (take quality as the center), 以朋友的身份参加 (take part as a friend). Common in news, notices and academic writing.",
            tags = listOf("structure", "formal", "preposition"),
            examples = listOf(
                ex("我们以质量为中心。", "Wǒmen yǐ zhìliàng wéi zhōngxīn.", "We take quality as the center."),
                ex("他以朋友的身份参加了会议。", "Tā yǐ péngyou de shēnfèn cānjiā le huìyì.", "He attended the meeting as a friend."),
            ),
            rule("""以$NOT_END{1,12}为$CJK""", priority = 90),
        ),
        entry(
            id = "zh-de-possessive",
            pattern = "A + 的 + B",
            pinyin = "A de B",
            level = "HSK 1",
            meaning = "links a modifier (owner, description, or relative clause) to a noun",
            formation = "Modifier + 的 + Noun",
            notes = "的 is the most common Chinese particle. It marks possession (我的书), description (漂亮的衣服), and relative clauses (我买的书). With close family or a pronoun plus people, 的 is often dropped (我妈妈). At sentence end, 的 can also nominalize: 红色的 (the red one).",
            tags = listOf("particle", "modifier", "possession"),
            examples = listOf(
                ex("这是我的书。", "Zhè shì wǒ de shū.", "This is my book."),
                ex("漂亮的花开了。", "Piàoliang de huā kāi le.", "The beautiful flowers have bloomed."),
            ),
            rule("的", priority = 48),
        ),
        entry(
            id = "zh-de-complement",
            pattern = "动词 + 得 + 补语",
            pinyin = "verb + de + complement",
            level = "HSK 2",
            meaning = "introduces a description or degree complement after a verb or adjective",
            formation = "Verb/Adjective + 得 + result/degree",
            notes = "得 (de) links a verb or adjective to how it is done: 他说得很快 (He speaks quickly), 跑得很快 (runs fast), 高兴得跳起来 (so happy that he jumped up). Do not confuse it with 的 (possessive) or 地 (adverbial marker).",
            tags = listOf("particle", "complement", "degree"),
            examples = listOf(
                ex("他说得很快。", "Tā shuō de hěn kuài.", "He speaks very quickly."),
                ex("她高兴得跳了起来。", "Tā gāoxìng de tiào le qǐlái.", "She was so happy that she jumped up."),
            ),
            rule("""${CJK}得(?=[很太非常真快慢好早晚多亮清楚开心高兴完懂见])""", priority = 84),
        ),
        entry(
            id = "zh-di-adverbial",
            pattern = "地 + 动词",
            pinyin = "de + verb (adverbial marker)",
            level = "HSK 2",
            meaning = "marks the phrase before 地 as an adverb describing how an action is done",
            formation = "Adjective/Adverb + 地 + Verb",
            notes = "地 (de) turns a modifier into an adverb of manner: 认真地学习 (study seriously), 慢慢地走 (walk slowly). A common reading mistake is to read 地 as dì (earth) here; in this grammar role it is neutral-tone de.",
            tags = listOf("particle", "adverb", "manner"),
            examples = listOf(
                ex("他认真地学习。", "Tā rènzhēn de xuéxí.", "He studies seriously."),
                ex("请慢慢地走。", "Qǐng mànmàn de zǒu.", "Please walk slowly."),
            ),
            rule("""(?:认真|高兴|努力|轻轻|慢慢|快快|静静|清楚|热情|突然|渐渐|仔细|小声|大声|开心|飞快|反复|悄悄)地$CJK""", priority = 82),
            rule("($CJK)\\1地$CJK", priority = 80),
        ),
        entry(
            id = "zh-shi-copula",
            pattern = "A + 是 + B",
            pinyin = "A shì B",
            level = "HSK 1",
            meaning = "A is B; links a subject to a noun phrase",
            formation = "Subject + 是 + Noun/Phrase",
            notes = "Use 是 between two noun phrases. With adjectives, do not add 是: 我很好 (I am fine), not *我是好. A sentence-final 是…的 has a different focus meaning (see 是…的).",
            tags = listOf("verb", "copula", "basic"),
            examples = listOf(
                ex("他是我的朋友。", "Tā shì wǒ de péngyou.", "He is my friend."),
                ex("我是学生。", "Wǒ shì xuésheng.", "I am a student."),
            ),
            rule("是", priority = 62),
        ),
        entry(
            id = "zh-you-existence",
            pattern = "有（没有）",
            pinyin = "yǒu (méiyǒu)",
            level = "HSK 1",
            meaning = "to have / there is; 没有 negates 有 and possession",
            formation = "Subject + 有 + Object; Subject + 没有 + Object",
            notes = "Use 有 for possession, existence and some states (我有时间, 教室里有人). Its negative is always 没有, never *不有. Use 在 to say where someone or something is located: 他在家, not *他有家.",
            tags = listOf("verb", "possession", "existence"),
            examples = listOf(
                ex("我有一本书。", "Wǒ yǒu yì běn shū.", "I have a book."),
                ex("教室里有很多学生。", "Jiàoshì lǐ yǒu hěn duō xuésheng.", "There are many students in the classroom."),
            ),
            rule("没有", priority = 78),
            rule("有", priority = 58),
        ),
        entry(
            id = "zh-zai-location",
            pattern = "在 + 地点",
            pinyin = "zài + place",
            level = "HSK 1",
            meaning = "to be in/at/on a place; existence at a location",
            formation = "Subject + 在 + Place (+ Verb)",
            notes = "在 is both a verb (他在家 'He is at home') and a preposition introducing where an action happens (我在学校学习 'I study at school'). Time phrases generally come before 在: 我明天在学校见你.",
            tags = listOf("verb", "preposition", "location"),
            examples = listOf(
                ex("他现在在家里。", "Tā xiànzài zài jiālǐ.", "He is at home now."),
                ex("我们在图书馆学习。", "Wǒmen zài túshūguǎn xuéxí.", "We study in the library."),
            ),
            rule("""在(?:桌子|椅子|家|家里|学校|公司|房间|公园|银行|医院|超市|图书馆|教室|这里|那里|哪儿|楼上|楼下|外面|里面|上面|下面|旁边|前面|后面|左边|右边|中间|北京|上海|中国|日本|家)""", priority = 64),
        ),
        entry(
            id = "zh-zai-progressive",
            pattern = "在/正在 + 动词（呢）",
            pinyin = "zài/zhèngzài + verb (ne)",
            level = "HSK 2",
            meaning = "action in progress right now: is doing",
            formation = "Subject + 在/正在 + Verb (+ 呢)",
            notes = "在 (before the verb) and 正在 both show an ongoing action; 正在 is stronger and more explicit. The sentence-final 呢 is optional and adds a 'right now, you see' tone: 我在睡觉呢.",
            tags = listOf("aspect", "progressive", "time"),
            examples = listOf(
                ex("他正在打电话呢。", "Tā zhèngzài dǎ diànhuà ne.", "He is making a phone call right now."),
                ex("我在看书。", "Wǒ zài kànshū.", "I am reading."),
            ),
            rule("""正在$NOT_END{1,10}(?:呢)?""", priority = 86),
            rule("""(?<![现正存实内潜在])在(?:看|吃|说|写|读|听|学|做|想|等|找|玩|睡|工作|开会|打电话|上网|做饭|洗|打扫|休息)""", priority = 76),
        ),
        entry(
            id = "zh-le-aspect",
            pattern = "动词 + 了",
            pinyin = "verb + le",
            level = "HSK 2",
            meaning = "completed action or new situation",
            formation = "Verb + 了 (+ Object) / Sentence-final 了",
            notes = "After a verb, 了 marks a completed event (我吃了饭). At the end of a sentence, 了 marks a change of state or current relevance (下雨了). Do not put 了 directly before a simple object unless there is a modifier or another verb: 我买了一本书 is natural; *我买了书 is context-dependent.",
            tags = listOf("aspect", "completion", "particle"),
            examples = listOf(
                ex("我昨天买了一本书。", "Wǒ zuótiān mǎi le yì běn shū.", "I bought a book yesterday."),
                ex("下雨了。", "Xià yǔ le.", "It has started to rain."),
            ),
            rule("""(?:吃|看|买|去|来|做|写|说|听|学|用|喝|开|关|拿|放|洗|打|问|答|找|见|买|看)了""", priority = 74),
            rule("""了(?=[。！？!?，,\s]|$)""", priority = 70),
        ),
        entry(
            id = "zh-guo-experience",
            pattern = "动词 + 过",
            pinyin = "verb + guo",
            level = "HSK 2",
            meaning = "have experienced something in the past (experiential aspect)",
            formation = "Verb + 过 (+ 了/没有)",
            notes = "过 says an experience happened at least once: 我去过北京 (I have been to Beijing). Its negative is 没(有)…过: 我没吃过. Do not confuse Aspect 过 with the direction word 过 in 过来/过去 or verbs such as 经过.",
            tags = listOf("aspect", "experience", "past"),
            examples = listOf(
                ex("我去过北京。", "Wǒ qùguò Běijīng.", "I have been to Beijing."),
                ex("我没吃过这个菜。", "Wǒ méi chīguò zhège cài.", "I have never eaten this dish."),
            ),
            rule("""(?:去|吃|看|听|学|做|见|用|读|写|买|喝|玩|住|试|问|说|想|开|坐|参加|到)过(?!来|去|程|于|年)""", priority = 80),
        ),
        entry(
            id = "zh-zhe-state",
            pattern = "动词 + 着",
            pinyin = "verb + zhe",
            level = "HSK 2",
            meaning = "an action is continuing as a state; something is attached or held",
            formation = "Verb + 着 (+ Object)",
            notes = "着 shows a state that continues: 门开着 (the door is open), 他拿着书 (he is holding a book), 她笑着说话 (she speaks smiling). It often describes posture or attachment (坐着, 穿着, 戴着, 拿着).",
            tags = listOf("aspect", "state", "continuation"),
            examples = listOf(
                ex("门开着。", "Mén kāizhe.", "The door is open."),
                ex("他拿着一本书。", "Tā názhe yì běn shū.", "He is holding a book."),
            ),
            rule("""(?:看|坐|穿|拿|开|笑|站|躺|写|放|带|挂|睡|等|听|说|聊|忙|玩|戴|关|留|跟)着""", priority = 80),
        ),
        entry(
            id = "zh-hui-ability",
            pattern = "会 + 动词",
            pinyin = "huì + verb",
            level = "HSK 1",
            meaning = "can / know how to (learned skill), or may happen",
            formation = "Subject + 会 + Verb",
            notes = "会 means having learned a skill: 我会说中文 (I can speak Chinese). It also predicts what may happen: 明天会下雨 (It will rain tomorrow). 能 and 可以 cover ability, possibility and permission instead.",
            tags = listOf("modal", "ability", "future"),
            examples = listOf(
                ex("我会说中文。", "Wǒ huì shuō Zhōngwén.", "I can speak Chinese."),
                ex("明天会下雨。", "Míngtiān huì xiàyǔ.", "It will rain tomorrow."),
            ),
            rule("""(?<![开社会机误领聚])会(?![议员计])""", priority = 72),
        ),
        entry(
            id = "zh-neng-ability",
            pattern = "能 + 动词",
            pinyin = "néng + verb",
            level = "HSK 2",
            meaning = "can / be able to / be permitted to",
            formation = "Subject + 能 + Verb",
            notes = "能 covers physical ability, possibility and permission: 我今天不能去 (I cannot go today). In the negative, 不能 is common for both inability and prohibition. Compare 会 (learned skill) and 可以 (permission/suggestion).",
            tags = listOf("modal", "ability", "possibility"),
            examples = listOf(
                ex("他今天不能来上课。", "Tā jīntiān bùnéng lái shàngkè.", "He cannot come to class today."),
                ex("我能帮你。", "Wǒ néng bāng nǐ.", "I can help you."),
            ),
            rule("""(?<!可)能(?![力量])""", priority = 68),
        ),
        entry(
            id = "zh-keyi-permission",
            pattern = "可以 + 动词",
            pinyin = "kěyǐ + verb",
            level = "HSK 2",
            meaning = "may / can (permission or a suggested option)",
            formation = "Subject + 可以 + Verb",
            notes = "可以 asks for or grants permission: 我可以进来吗？ It also suggests a possible action: 你可以坐地铁去. The negative is 不可以 (not allowed) or 不能 (cannot).",
            tags = listOf("modal", "permission", "possibility"),
            examples = listOf(
                ex("我可以进来吗？", "Wǒ kěyǐ jìnlái ma?", "May I come in?"),
                ex("你可以坐地铁去。", "Nǐ kěyǐ zuò dìtiě qù.", "You can take the subway there."),
            ),
            rule("可以", priority = 74),
        ),
        entry(
            id = "zh-yao-want",
            pattern = "要 + 动词",
            pinyin = "yào + verb",
            level = "HSK 1",
            meaning = "want to / need to / will (depending on context)",
            formation = "Subject + 要 + Verb",
            notes = "要 can mean want (我要喝茶), need (这个药一天要吃两次) or future (明天我们要考试). 不要 before a verb means 'do not': 不要走. For 'want', 想 is softer: 我想回家.",
            tags = listOf("modal", "volition", "future"),
            examples = listOf(
                ex("我要一杯茶。", "Wǒ yào yì bēi chá.", "I want a cup of tea."),
                ex("明天我们要考试。", "Míngtiān wǒmen yào kǎoshì.", "We will have an exam tomorrow."),
            ),
            rule("""(?<!重|不|只|需|主)要(?![求是点])""", priority = 66),
        ),
        entry(
            id = "zh-xiang-want",
            pattern = "想 + 动词",
            pinyin = "xiǎng + verb",
            level = "HSK 1",
            meaning = "want to (do something); to think / miss",
            formation = "Subject + 想 + Verb",
            notes = "Before a verb, 想 expresses a wish or intention: 我想去中国. Before a noun or clause it means 'think' or 'miss': 我想你, 我想他会来.",
            tags = listOf("verb", "volition", "thought"),
            examples = listOf(
                ex("我想去中国旅行。", "Wǒ xiǎng qù Zhōngguó lǚxíng.", "I want to travel to China."),
                ex("我想你了。", "Wǒ xiǎng nǐ le.", "I miss you."),
            ),
            rule("想(?![法])", priority = 64),
        ),
        entry(
            id = "zh-yinggai",
            pattern = "应该 + 动词",
            pinyin = "yīnggāi + verb",
            level = "HSK 2",
            meaning = "should / ought to",
            formation = "Subject + 应该 + Verb",
            notes = "应该 gives advice or states what is expected. 应当 is a slightly more formal variant. To say 'should have', add 早就 or use 本来应该; avoid stacking 应该 with 要 unless the sentence needs both ideas.",
            tags = listOf("modal", "advice", "obligation"),
            examples = listOf(
                ex("你应该多休息。", "Nǐ yīnggāi duō xiūxi.", "You should rest more."),
                ex("我们明天应该早点出发。", "Wǒmen míngtiān yīnggāi zǎodiǎn chūfā.", "We should set off earlier tomorrow."),
            ),
            rule("应该", priority = 72),
        ),
        entry(
            id = "zh-bixu-dei",
            pattern = "必须 / 得（děi）",
            pinyin = "bìxū / děi",
            level = "HSK 2",
            meaning = "must / have to (obligation)",
            formation = "Subject + 必须/得 + Verb",
            notes = "必须 is strong, often objective or rule-based obligation; its negative is 不必 or 不用 (need not), not *不必须. Spoken 得 (děi) means 'have to': 我得走了. 得 is also de (complement marker) and dé (obtain), so read the sentence context.",
            tags = listOf("modal", "obligation", "necessity"),
            examples = listOf(
                ex("我们必须遵守规则。", "Wǒmen bìxū zūnshǒu guīzé.", "We must follow the rules."),
                ex("我得走了。", "Wǒ děi zǒu le.", "I have to go now."),
            ),
            rule("必须", priority = 74),
            rule("""(?<=[我你他她它咱]们?)得(?=$CJK)""", priority = 70),
        ),
        entry(
            id = "zh-bie-prohibition",
            pattern = "别 / 不要 + 动词",
            pinyin = "bié / búyào + verb",
            level = "HSK 1",
            meaning = "do not ... (prohibition or advice)",
            formation = "别/不要 + Verb",
            notes = "别 is the short spoken prohibitive: 别走. 不要 is a little more explicit: 不要忘记. 不用 / 不必 means 'no need to', which is not the same as a prohibition.",
            tags = listOf("negation", "imperative", "advice"),
            examples = listOf(
                ex("别忘了带伞。", "Bié wàng le dài sǎn.", "Do not forget to bring an umbrella."),
                ex("请不要在教室里吃东西。", "Qǐng búyào zài jiàoshì lǐ chī dōngxi.", "Please do not eat in the classroom."),
            ),
            rule("""(?:别|不要|不用|不必)$CJK""", priority = 78),
        ),
        entry(
            id = "zh-bu-negation",
            pattern = "不 + 动词/形容词",
            pinyin = "bù + verb/adjective",
            level = "HSK 1",
            meaning = "not (general negation, habits, present/future)",
            formation = "不 + Verb/Adjective",
            notes = "不 negates verbs and adjectives for general facts, willingness and future: 我不去, 天气不冷. Before a fourth-tone syllable it is pronounced bú, but it is still written 不. Use 没(有) for completed actions and for 有.",
            tags = listOf("negation", "basic", "adverb"),
            examples = listOf(
                ex("我不喝咖啡。", "Wǒ bù hē kāfēi.", "I do not drink coffee."),
                ex("今天不冷。", "Jīntiān bù lěng.", "It is not cold today."),
            ),
            rule("不(?=$CJK)", priority = 52),
        ),
        entry(
            id = "zh-mei-negation",
            pattern = "没有 + 动词",
            pinyin = "méiyǒu + verb",
            level = "HSK 2",
            meaning = "did not (completed action); not have",
            formation = "Subject + 没有 + Verb (+ Object)",
            notes = "没(有) negates past or completed actions and the verb 有: 我没去, 我没有时间. Do not use 了 with 没有: *我没去了 is wrong. 不 describes habits or intention; 没 describes what did not happen.",
            tags = listOf("negation", "past", "completion"),
            examples = listOf(
                ex("我昨天没有去学校。", "Wǒ zuótiān méiyǒu qù xuéxiào.", "I did not go to school yesterday."),
                ex("他没有告诉我。", "Tā méiyǒu gàosu wǒ.", "He did not tell me."),
            ),
            rule("没有", priority = 76),
            rule("没(?=$CJK)", priority = 64),
        ),
        entry(
            id = "zh-hen-adjective",
            pattern = "很 + 形容词",
            pinyin = "hěn + adjective",
            level = "HSK 1",
            meaning = "links a subject to an adjective (very / unmarked degree)",
            formation = "Subject + 很 + Adjective",
            notes = "With a bare adjective predicate, 很 is normally needed: 我很好, not *我好 (which sounds like a contrast). In fast speech 很 can be weak, almost like 'is'. Stronger degree words: 非常, 特别, 太…了, 真.",
            tags = listOf("adverb", "adjective", "degree"),
            examples = listOf(
                ex("今天很热。", "Jīntiān hěn rè.", "It is very hot today."),
                ex("她很高兴。", "Tā hěn gāoxìng.", "She is very happy."),
            ),
            rule("很$CJK", priority = 66),
        ),
        entry(
            id = "zh-tai-exclamation",
            pattern = "太 + 形容词 + 了",
            pinyin = "tài + adjective + le",
            level = "HSK 1",
            meaning = "too ... / so ...! (strong degree or excess)",
            formation = "太 + Adjective + 了",
            notes = "太…了 expresses strong feeling or excess: 太贵了 (too expensive), 太好了 (great!). Without 了 it sounds unfinished. For 'not too', use 不太 + Adjective: 不太贵 (not too expensive).",
            tags = listOf("adverb", "degree", "exclamation"),
            examples = listOf(
                ex("这个太贵了。", "Zhège tài guì le.", "This is too expensive."),
                ex("太好了！", "Tài hǎo le!", "Great!"),
            ),
            rule("""太$NOT_END{0,8}了""", priority = 74),
        ),
        entry(
            id = "zh-zui-superlative",
            pattern = "最 + 形容词/动词",
            pinyin = "zuì + adjective/verb",
            level = "HSK 1",
            meaning = "the most / -est",
            formation = "最 + Adjective/Verb",
            notes = "最 marks the highest degree in a group: 他最高 (he is the tallest), 我最喜欢吃饺子. It can be combined with 喜欢, 想, 好 and other psychological verbs.",
            tags = listOf("adverb", "degree", "superlative"),
            examples = listOf(
                ex("这是我最喜欢的电影。", "Zhè shì wǒ zuì xǐhuan de diànyǐng.", "This is my favorite movie."),
                ex("他跑得最快。", "Tā pǎo de zuì kuài.", "He runs the fastest."),
            ),
            rule("最$CJK", priority = 66),
        ),
        entry(
            id = "zh-bi-comparison",
            pattern = "A + 比 + B + 形容词",
            pinyin = "A bǐ B + adjective",
            level = "HSK 2",
            meaning = "A is more ... than B",
            formation = "A + 比 + B + Adjective (+ 得多/一点儿/多了)",
            notes = "Word order is fixed: A 比 B + adjective. Do not put 很 or 非常 after 比: *他比我很高 is wrong; say 他比我高. Add 得多 or 多了 for 'much more', 一点儿 for 'a little more'.",
            tags = listOf("comparison", "structure", "adjective"),
            examples = listOf(
                ex("他比我高。", "Tā bǐ wǒ gāo.", "He is taller than me."),
                ex("今天比昨天冷一点儿。", "Jīntiān bǐ zuótiān lěng yìdiǎnr.", "Today is a little colder than yesterday."),
            ),
            rule("""$CJK{1,6}比$CJK{1,6}(?:更|还|多|少|大|小|高|低|快|慢|好|早|晚|漂亮|聪明|贵|便宜|远|近|冷|热|忙|累|喜欢|爱|想|能|快乐|高兴)""", priority = 84),
            rule("""(?<![如较赛对])比(?=$CJK)""", priority = 70),
        ),
        entry(
            id = "zh-compare-yiyang",
            pattern = "A + 跟/和 + B + 一样",
            pinyin = "A gēn/hé B yíyàng",
            level = "HSK 2",
            meaning = "A is the same as B",
            formation = "A + 跟/和 + B + 一样 (+ Adjective)",
            notes = "一样 means 'the same'. To say 'as ... as', put the adjective after 一样: 他跟我一样高 (He is as tall as I am). 跟 and 和 are interchangeable here; 像…一样 means 'like'.",
            tags = listOf("comparison", "structure", "equality"),
            examples = listOf(
                ex("我的书跟你的书一样。", "Wǒ de shū gēn nǐ de shū yíyàng.", "My book is the same as yours."),
                ex("他和我一样高。", "Tā hé wǒ yíyàng gāo.", "He is as tall as I am."),
            ),
            rule("""(?:跟|和|同)$NOT_END{1,12}一样""", priority = 88),
        ),
        entry(
            id = "zh-yue-yue",
            pattern = "越来越… / 越…越…",
            pinyin = "yuè lái yuè / yuè ... yuè ...",
            level = "HSK 3",
            meaning = "more and more ...; the more ..., the more ...",
            formation = "越来越 + Adjective/Verb; 越 + A + 越 + B",
            notes = "越来越 shows a continuous change: 天气越来越冷了. 越…越 links two changes that rise together: 他越说越快 (the more he talks, the faster he speaks).",
            tags = listOf("degree", "comparison", "change"),
            examples = listOf(
                ex("天气越来越冷了。", "Tiānqì yuèláiyuè lěng le.", "The weather is getting colder and colder."),
                ex("他越说越快。", "Tā yuè shuō yuè kuài.", "The more he speaks, the faster he speaks."),
            ),
            rule("""越来越$NOT_END{0,8}""", priority = 84),
            rule("""越$NOT_SENT{1,12}越$NOT_SENT{1,8}""", priority = 82),
        ),
        entry(
            id = "zh-measure-word",
            pattern = "数词/这/那 + 量词 + 名词",
            pinyin = "number/demonstrative + measure word + noun",
            level = "HSK 1",
            meaning = "measure word phrase between a number or demonstrative and a noun",
            formation = "Number/Demonstrative + Measure Word + Noun",
            notes = "Chinese needs a measure word between a number or 这/那 and a noun: 一个人, 两本书, 这张桌子. Common measure words: 个 (general), 位 (people, polite), 本 (books), 张 (flat things), 件 (clothes/matters), 只 (small animals), 条 (long things), 杯 (cups), 次 (times).",
            tags = listOf("measure word", "noun phrase", "basic"),
            examples = listOf(
                ex("我想买两本书。", "Wǒ xiǎng mǎi liǎng běn shū.", "I want to buy two books."),
                ex("这张桌子很大。", "Zhè zhāng zhuōzi hěn dà.", "This table is very big."),
            ),
            rule("""(?:这|那|哪|一|二|两|三|四|五|六|七|八|九|十|几|多少|半|每)(?:个|位|本|张|只|条|件|杯|瓶|次|天|年|点|块|元|口|双|台|辆|间|层|岁|分钟|小时|周|个月)""", priority = 80),
        ),
        entry(
            id = "zh-liang-two",
            pattern = "两 + 量词",
            pinyin = "liǎng + measure word",
            level = "HSK 1",
            meaning = "two (used before a measure word or before a noun without a measure word)",
            formation = "两 + Measure Word + Noun",
            notes = "Use 两 for 'two' before a measure word (两个人, 两本书) and before 百, 千, 万. Use 二 in numbers, dates, ordinals and after 第: 二月, 第二, 十二. Never say *二个 in careful speech; 两个 is standard.",
            tags = listOf("number", "measure word", "basic"),
            examples = listOf(
                ex("我们班有两个学生。", "Wǒmen bān yǒu liǎng gè xuésheng.", "There are two students in our class."),
                ex("他买了两个苹果。", "Tā mǎi le liǎng gè píngguǒ.", "He bought two apples."),
            ),
            rule("""两(?:个|位|本|张|只|条|件|杯|瓶|次|天|年|点|块|元|口|双|台|辆|间|层|岁|分钟|小时|周|百|千|万)""", priority = 86),
        ),
        entry(
            id = "zh-question-ma",
            pattern = "…吗？",
            pinyin = "... ma?",
            level = "HSK 1",
            meaning = "turns a statement into a yes/no question",
            formation = "Statement + 吗？",
            notes = "吗 comes at the very end of the sentence, after the predicate. Do not combine 吗 with a question word like 什么 or with 还是: *你去哪儿吗 is wrong. Without 吗, a statement is just a statement; sometimes a question is shown by rising intonation.",
            tags = listOf("particle", "question", "yes-no"),
            examples = listOf(
                ex("你是老师吗？", "Nǐ shì lǎoshī ma?", "Are you a teacher?"),
                ex("他明天会来吗？", "Tā míngtiān huì lái ma?", "Will he come tomorrow?"),
            ),
            rule("吗[？?]?", priority = 82),
        ),
        entry(
            id = "zh-question-word",
            pattern = "什么 / 谁 / 哪 / 怎么 / 为什么",
            pinyin = "shénme / shéi / nǎ / zěnme / wèishénme",
            level = "HSK 1",
            meaning = "question words stay in the position of the answer",
            formation = "Question word + (Noun) where the answer would go",
            notes = "Chinese question words do not move to the front: 你去哪儿？ (You go where?) answers 我去学校. 什么 asks 'what', 谁 'who', 哪儿/哪里 'where', 怎么 'how', 为什么 'why', 几/多少 'how many'. They can also form indefinite phrases with 都/也: 谁都喜欢她.",
            tags = listOf("question", "pronoun", "basic"),
            examples = listOf(
                ex("你叫什么名字？", "Nǐ jiào shénme míngzi?", "What is your name?"),
                ex("你去哪儿？", "Nǐ qù nǎr?", "Where are you going?"),
            ),
            rule("""(?:什么时候|为什么|怎么样|怎么|什么|哪儿|哪里|哪个|哪些|哪位|谁|多少|几|哪)""", priority = 84),
        ),
        entry(
            id = "zh-ne-particle",
            pattern = "…呢？",
            pinyin = "... ne?",
            level = "HSK 1",
            meaning = "follow-up question ('what about ...?') or softening an ongoing action",
            formation = "Topic/Noun + 呢？; 在/正在 + Verb + 呢",
            notes = "At the end of a noun phrase, 呢 asks 'and ...?': 你呢？ (And you?). After a progressive verb it softens the statement: 我在看书呢. It is also common in questions with a question word: 他去哪儿了呢？",
            tags = listOf("particle", "question", "tone"),
            examples = listOf(
                ex("我很好，你呢？", "Wǒ hěn hǎo, nǐ ne?", "I am fine, and you?"),
                ex("他在做什么呢？", "Tā zài zuò shénme ne?", "What is he doing?"),
            ),
            rule("呢[？?]?", priority = 78),
        ),
        entry(
            id = "zh-ba-particle",
            pattern = "…吧",
            pinyin = "... ba",
            level = "HSK 1",
            meaning = "suggestion, request, or softened assumption",
            formation = "Statement/Imperative + 吧",
            notes = "吧 softens a suggestion (我们走吧 'Let us go'), a request (帮我一下吧) or an assumption (你是学生吧 'You are a student, right?'). It is less direct than a bare command.",
            tags = listOf("particle", "suggestion", "tone"),
            examples = listOf(
                ex("我们一起吃饭吧。", "Wǒmen yìqǐ chīfàn ba.", "Let us eat together."),
                ex("你是新来的同学吧？", "Nǐ shì xīn lái de tóngxué ba?", "You are the new classmate, right?"),
            ),
            rule("吧[！!。.？?]?", priority = 74),
        ),
        entry(
            id = "zh-qing-request",
            pattern = "请 + 动词",
            pinyin = "qǐng + verb",
            level = "HSK 1",
            meaning = "please (do something); 请问 politely opens a question",
            formation = "请 + Verb; 请问 + Question",
            notes = "请 makes a request polite and direct: 请坐, 请进. 请问 is a fixed opener for asking a stranger something: 请问，车站怎么走？",
            tags = listOf("politeness", "request", "verb"),
            examples = listOf(
                ex("请坐。", "Qǐng zuò.", "Please sit down."),
                ex("请问，洗手间在哪里？", "Qǐngwèn, xǐshǒujiān zài nǎlǐ?", "Excuse me, where is the restroom?"),
            ),
            rule("""请问|请$CJK""", priority = 72),
        ),
        entry(
            id = "zh-yixia-soften",
            pattern = "动词 + 一下",
            pinyin = "verb + yíxià",
            level = "HSK 2",
            meaning = "do something briefly or softly (a little, for a moment)",
            formation = "Verb + 一下",
            notes = "一下 makes a request or action sound lighter and less demanding: 看一下 (take a look), 等一下 (wait a moment), 问一下 (just ask). It often pairs with 请 or a suggestion.",
            tags = listOf("complement", "politeness", "verb"),
            examples = listOf(
                ex("请等一下。", "Qǐng děng yíxià.", "Please wait a moment."),
                ex("我可以问一下吗？", "Wǒ kěyǐ wèn yíxià ma?", "May I ask a question?"),
            ),
            rule("""${CJK}一下""", priority = 76),
        ),
        entry(
            id = "zh-verb-reduplication",
            pattern = "动词重叠（看看、试试）",
            pinyin = "verb reduplication (kànkan, shìshi)",
            level = "HSK 2",
            meaning = "doing an action briefly, casually, or tentatively",
            formation = "Verb + Verb (AA) or Verb + 一 + Verb (A一A)",
            notes = "Reduplicating a one-syllable verb softens the action: 看看 (take a look), 想想 (think it over), 试试 (give it a try). Many two-syllable verbs repeat as ABAB: 休息休息, 学习学习. 一下 and verb reduplication are close in tone.",
            tags = listOf("verb", "aspect", "tone"),
            examples = listOf(
                ex("让我看看。", "Ràng wǒ kànkan.", "Let me take a look."),
                ex("你再想想吧。", "Nǐ zài xiǎngxiang ba.", "Think about it again."),
            ),
            rule("""(?:看看|试试|想想|说说|问问|走走|坐坐|听听|写写|读读|玩玩|等等|聊聊|休息休息|学习学习|讨论讨论|介绍介绍|看一看|试一试|想一想|问一问)""", priority = 76),
        ),
        entry(
            id = "zh-dou-all",
            pattern = "都 + 动词/形容词",
            pinyin = "dōu + verb/adjective",
            level = "HSK 1",
            meaning = "all / both; every one (sums up a plural or universal subject)",
            formation = "Subject + 都 + Verb/Adjective",
            notes = "都 comes after the subject and before the verb or adjective: 我们都是学生. It refers back to a plural or universal subject (大家, 每个, 所有, 谁). In negative sentences 都不 means 'none', while 不都 means 'not all'.",
            tags = listOf("adverb", "scope", "basic"),
            examples = listOf(
                ex("我们都是学生。", "Wǒmen dōu shì xuésheng.", "We are all students."),
                ex("他们都很高兴。", "Tāmen dōu hěn gāoxìng.", "They are all happy."),
            ),
            rule("""(?<!首)都(?![市])""", priority = 64),
        ),
        entry(
            id = "zh-ye-also",
            pattern = "也 + 动词/形容词",
            pinyin = "yě + verb/adjective",
            level = "HSK 1",
            meaning = "also / too (same situation applies to another item)",
            formation = "Subject + 也 + Verb/Adjective",
            notes = "也 goes before the verb or adjective, not at the end: 我也喜欢音乐. The subject can change while the predicate stays the same: 他是老师，我也是老师.",
            tags = listOf("adverb", "addition", "basic"),
            examples = listOf(
                ex("我也喜欢音乐。", "Wǒ yě xǐhuan yīnyuè.", "I also like music."),
                ex("今天也很热。", "Jīntiān yě hěn rè.", "It is also very hot today."),
            ),
            rule("也(?![许])", priority = 62),
        ),
        entry(
            id = "zh-hai-continuation",
            pattern = "还 / 还是 / 还有",
            pinyin = "hái / háishi / háiyǒu",
            level = "HSK 2",
            meaning = "still, also, in addition; 还是 can mean 'or' in questions",
            formation = "还 + Verb/Adjective; 还是 + Option; 还有 + Noun",
            notes = "还 (hái) adds a continuing or additional idea: 他还在学习 (he is still studying), 我还要一杯茶 (I want another cup). 还是 has the extra sense 'or' in questions. When 还 means 'return' it is read huán: 还书, 还钱.",
            tags = listOf("adverb", "continuation", "conjunction"),
            examples = listOf(
                ex("他还在睡觉。", "Tā hái zài shuìjiào.", "He is still sleeping."),
                ex("我还想去一次。", "Wǒ hái xiǎng qù yí cì.", "I still want to go once more."),
            ),
            rule("""还是|还有|还没|还在|还能|还想|还要|还好|还可以|还差|还早|还小""", priority = 68),
        ),
        entry(
            id = "zh-zai-again",
            pattern = "再 + 动词",
            pinyin = "zài + verb",
            level = "HSK 2",
            meaning = "again (future or repeat), more, then",
            formation = "再 + Verb",
            notes = "再 looks forward: 再说一遍 (say it again), 明天再来 (come again tomorrow). 又 describes something that already happened again: 他又迟到了. 再 is also common in 再见 (goodbye) and 先…再… sequencing.",
            tags = listOf("adverb", "repetition", "future"),
            examples = listOf(
                ex("请再说一遍。", "Qǐng zài shuō yí biàn.", "Please say it again."),
                ex("我明天再来。", "Wǒ míngtiān zài lái.", "I will come again tomorrow."),
            ),
            rule("再(?!见)", priority = 62),
        ),
        entry(
            id = "zh-you-again",
            pattern = "又 + 动词",
            pinyin = "yòu + verb",
            level = "HSK 2",
            meaning = "again (something happened again); also, moreover",
            formation = "又 + Verb/Adjective",
            notes = "又 reports a repeated action that has already happened: 他又打电话来了 (he called again). With an adjective it often adds an emotional evaluation: 他又高又帅 (he is tall and handsome). Contrast 再, which looks to future repeats.",
            tags = listOf("adverb", "repetition", "past"),
            examples = listOf(
                ex("他又迟到了。", "Tā yòu chídào le.", "He was late again."),
                ex("她又聪明又努力。", "Tā yòu cōngming yòu nǔlì.", "She is both clever and hardworking."),
            ),
            rule("又", priority = 60),
        ),
        entry(
            id = "zh-jiu-then",
            pattern = "就 + 动词/形容词",
            pinyin = "jiù + verb/adjective",
            level = "HSK 2",
            meaning = "then, right away, only, precisely (links and emphasizes)",
            formation = "Condition/Time + 就 + Result; 就 + Verb",
            notes = "就 links a condition or time to its result (一…就…, 如果…就…). It also stresses earliness or ease: 他六点就起床了 (he got up as early as six), 这个很容易，我一学就会 (easy, I learned it right away). Contrast 才 for 'only then / late'.",
            tags = listOf("adverb", "linking", "time"),
            examples = listOf(
                ex("他六点就起床了。", "Tā liù diǎn jiù qǐchuáng le.", "He got up as early as six o'clock."),
                ex("没问题，我马上就来。", "Méi wèntí, wǒ mǎshàng jiù lái.", "No problem, I will come right away."),
            ),
            rule("""就(?!业)""", priority = 58),
        ),
        entry(
            id = "zh-cai-only-then",
            pattern = "才 + 动词/形容词",
            pinyin = "cái + verb/adjective",
            level = "HSK 2",
            meaning = "only then; not until; only (emphasizes lateness or a hard condition)",
            formation = "Time/Condition + 才 + Verb; 才 + Number",
            notes = "才 stresses that something happens late or only under a condition: 他十点才来 (he did not come until ten), 只有努力才能成功 (only by working hard can you succeed). With numbers it means 'only': 他才五岁 (he is only five). Exclude 刚才 (just now), which is a fixed time word.",
            tags = listOf("adverb", "time", "condition"),
            examples = listOf(
                ex("他十点才来。", "Tā shí diǎn cái lái.", "He did not come until ten o'clock."),
                ex("只有努力才能成功。", "Zhǐyǒu nǔlì cáinéng chénggōng.", "Only by working hard can one succeed."),
            ),
            rule("""(?<!刚)才(?![能华])""", priority = 60),
        ),
        entry(
            id = "zh-zhi-only",
            pattern = "只 + 动词/名词",
            pinyin = "zhǐ + verb/noun",
            level = "HSK 2",
            meaning = "only / just",
            formation = "只 + Verb/Noun",
            notes = "只 limits the scope of what follows: 我只学中文 (I only study Chinese), 我只有一个哥哥 (I have only one older brother). Place 只 before the item being limited. It is not the measure word 只 (zhī) after a number, as in 一只猫.",
            tags = listOf("adverb", "scope", "limit"),
            examples = listOf(
                ex("我只有一个哥哥。", "Wǒ zhǐyǒu yí gè gēge.", "I have only one older brother."),
                ex("他只喝咖啡。", "Tā zhǐ hē kāfēi.", "He only drinks coffee."),
            ),
            rule("""(?<![一两三四五六七八九十几这那每])只(?!好)""", priority = 60),
        ),
        entry(
            id = "zh-cong-dao",
            pattern = "从…到…",
            pinyin = "cóng ... dào ...",
            level = "HSK 2",
            meaning = "from ... to ... (place, time, or range)",
            formation = "从 + Start + 到 + End",
            notes = "从 marks the starting point and 到 the endpoint: 从家到学校 (from home to school), 从昨天到现在 (from yesterday until now). For clock times 从 is often paired with 到 or 一直到.",
            tags = listOf("preposition", "range", "time"),
            examples = listOf(
                ex("从我家到学校很近。", "Cóng wǒ jiā dào xuéxiào hěn jìn.", "It is very close from my home to school."),
                ex("我们上课从八点到十点。", "Wǒmen shàngkè cóng bā diǎn dào shí diǎn.", "Our class runs from eight to ten."),
            ),
            rule("""从$NOT_END{1,12}到$NOT_END{1,10}""", priority = 82),
        ),
        entry(
            id = "zh-li-distance",
            pattern = "…离… far/near",
            pinyin = "... lí ... yuǎn/jìn",
            level = "HSK 2",
            meaning = "distance from A to B: A is far from/near B",
            formation = "A + 离 + B + 远/近 (+ 很/不远)",
            notes = "离 measures distance between two places: 我家离学校很近. Do not confuse with 离开 (to leave a place) or 分离 (to separate). The pattern is A 离 B 远/近, not *A 从 B 远.",
            tags = listOf("preposition", "distance", "place"),
            examples = listOf(
                ex("我家离学校很近。", "Wǒ jiā lí xuéxiào hěn jìn.", "My home is very close to school."),
                ex("这里离车站远吗？", "Zhèlǐ lí chēzhàn yuǎn ma?", "Is it far from here to the station?"),
            ),
            rule("""$NOT_END{1,10}离$NOT_END{1,10}(?:远|近|有)""", priority = 82),
        ),
        entry(
            id = "zh-dui-preposition",
            pattern = "对 + 对象 + 形容词/动词",
            pinyin = "duì + target + ...",
            level = "HSK 2",
            meaning = "towards / to / regarding (target of attitude or action)",
            formation = "Subject + 对 + Target + Adjective/Verb",
            notes = "对 introduces the person or thing an attitude is directed at: 他对我很好 (he is very good to me), 我对汉语感兴趣 (I am interested in Chinese). 对...来说 adds the viewpoint of a person: 对我来说...",
            tags = listOf("preposition", "target", "attitude"),
            examples = listOf(
                ex("他对我很好。", "Tā duì wǒ hěn hǎo.", "He is very good to me."),
                ex("我对中国文化很感兴趣。", "Wǒ duì Zhōngguó wénhuà hěn gǎn xìngqù.", "I am very interested in Chinese culture."),
            ),
            rule("""对(?:我|你|他|她|它|我们|你们|他们|这个|那个|学习|工作|生活|身体|别人|朋友|老师|中国|中文|汉语|日本|日语|英语|历史|艺术|音乐|运动|游戏|未来)""", priority = 72),
        ),
        entry(
            id = "zh-causative-rang",
            pattern = "让 / 叫 / 使 + 人 + 动词",
            pinyin = "ràng / jiào / shǐ + person + verb",
            level = "HSK 2",
            meaning = "to make / let / have someone do something",
            formation = "Subject + 让/叫 + Person + Verb Phrase",
            notes = "让 and 叫 mean 'let' or 'make' in speech: 妈妈让我早点回家 (Mom told me to go home early). 使 is more formal and often takes a result instead of a personal command: 这件事使我很高兴.",
            tags = listOf("verb", "causative", "sentence pattern"),
            examples = listOf(
                ex("妈妈让我早点回家。", "Māma ràng wǒ zǎodiǎn huíjiā.", "Mom told me to go home early."),
                ex("这个消息使大家很吃惊。", "Zhège xiāoxi shǐ dàjiā hěn chījīng.", "This news made everyone very surprised."),
            ),
            rule("""(让|叫|使|令)$NOT_END{1,6}(?:去|来|做|看|听|说|写|吃|喝|买|拿|给|帮|等|走|进|出|笑|哭|高兴|生气|担心|放心|明白|知道|感动|吃惊|回家|休息|学习|一起)""", priority = 82, anchorGroup = 1),
        ),
        entry(
            id = "zh-gei-benefactive",
            pattern = "给 + 人 + 动词；动词 + 给",
            pinyin = "gěi + person + verb; verb + gěi",
            level = "HSK 2",
            meaning = "for / to someone; transfer to someone",
            formation = "Subject + 给 + Person + Verb; Verb + 给 + Person",
            notes = "给 introduces the recipient or beneficiary: 他给我买了一本书 (he bought me a book), 我把书给了他 (I gave him the book). In the second pattern the verb comes before 给.",
            tags = listOf("preposition", "verb", "recipient"),
            examples = listOf(
                ex("他给我买了一本书。", "Tā gěi wǒ mǎi le yì běn shū.", "He bought me a book."),
                ex("请把这本书给他。", "Qǐng bǎ zhè běn shū gěi tā.", "Please give this book to him."),
            ),
            rule("""给(?:我|你|他|她|它|我们|你们|他们|大家|妈妈|爸爸|老师|朋友)""", priority = 62),
            rule("""(?:送|交|借|还|写|买|做|拿|递|分|卖|带)给""", priority = 70),
        ),
        entry(
            id = "zh-he-conjunction",
            pattern = "A + 和/跟/与 + B",
            pinyin = "A hé/gēn/yǔ B",
            level = "HSK 1",
            meaning = "and (joins two nouns or noun phrases)",
            formation = "Noun + 和/跟/与 + Noun",
            notes = "和 joins nouns, pronouns and noun phrases: 我和他是朋友. It does not join two verbs or clauses; use 而且, 并且 or separate clauses there. 跟 is common in speech; 与 is formal or written.",
            tags = listOf("conjunction", "basic", "noun phrase"),
            examples = listOf(
                ex("我和他是朋友。", "Wǒ hé tā shì péngyou.", "He and I are friends."),
                ex("桌上有书和笔。", "Zhuō shàng yǒu shū hé bǐ.", "There are books and pens on the desk."),
            ),
            rule("""(?:我|你|他|她|它|我们|你们|他们|老师|同学|朋友|家人|爸爸|妈妈|哥哥|姐姐|弟弟|妹妹)[和跟同与并变的]?[和跟同与][$CJK]{1,4}""", priority = 50),
        ),
        entry(
            id = "zh-danshi-contrast",
            pattern = "但是 / 可是 / 不过",
            pinyin = "dànshì / kěshì / búguò",
            level = "HSK 2",
            meaning = "but / however (contrast)",
            formation = "Clause 1, 但是/可是/不过 + Clause 2",
            notes = "但是 is neutral and can be written or spoken; 可是 is more conversational; 不过 is softer and often introduces a limitation. They can follow 虽然 in a pair: 虽然…，但是….",
            tags = listOf("conjunction", "contrast", "connector"),
            examples = listOf(
                ex("我想去，但是我没有时间。", "Wǒ xiǎng qù, dànshì wǒ méiyǒu shíjiān.", "I want to go, but I do not have time."),
                ex("这个很好，不过有点贵。", "Zhège hěn hǎo, búguò yǒudiǎn guì.", "This is good, but it is a bit expensive."),
            ),
            rule("""(?:但是|可是|不过|然而)""", priority = 72),
        ),
        entry(
            id = "zh-erqie-addition",
            pattern = "而且 / 并且 / 还",
            pinyin = "érqiě / bìngqiě / hái",
            level = "HSK 2",
            meaning = "and moreover / in addition",
            formation = "Clause 1, 而且/并且 + Clause 2",
            notes = "而且 adds a further point, often stronger than the first: 他又聪明，而且很努力. 并且 connects compatible statements in a neutral or formal tone. Do not use 和 to join clauses; use 而且 / 并且 / 还有.",
            tags = listOf("conjunction", "addition", "connector"),
            examples = listOf(
                ex("我喜欢运动，而且每天跑步。", "Wǒ xǐhuan yùndòng, érqiě měitiān pǎobù.", "I like sports, and I run every day."),
                ex("他会说英语，并且会说日语。", "Tā huì shuō Yīngyǔ, bìngqiě huì shuō Rìyǔ.", "He can speak English and also Japanese."),
            ),
            rule("""(?:而且|并且|况且|何况)""", priority = 70),
        ),
        entry(
            id = "zh-huozhe-or",
            pattern = "或者",
            pinyin = "huòzhě",
            level = "HSK 3",
            meaning = "or (in statements and options)",
            formation = "A + 或者 + B",
            notes = "Use 或者 for 'or' in a statement or when offering options in a non-question form: 明天或者后天都可以. In a direct alternative question use 还是: 你喝茶还是喝咖啡？",
            tags = listOf("conjunction", "choice", "connector"),
            examples = listOf(
                ex("明天或者后天都可以。", "Míngtiān huòzhě hòutiān dōu kěyǐ.", "Either tomorrow or the day after is fine."),
                ex("我们可以坐地铁或者坐公交。", "Wǒmen kěyǐ zuò dìtiě huòzhě zuò gōngjiāo.", "We can take the subway or the bus."),
            ),
            rule("或者", priority = 70),
        ),
        entry(
            id = "zh-weile-purpose",
            pattern = "为了 + 目的",
            pinyin = "wèile + purpose",
            level = "HSK 3",
            meaning = "in order to / for the sake of",
            formation = "为了 + Purpose, Subject + Action",
            notes = "为了 introduces a purpose or beneficiary, normally before the subject or main verb: 为了学好中文，他每天练习. For simple purpose with a verb, 为了 + Verb Phrase is common. Do not confuse with 因为 (because), which gives a cause.",
            tags = listOf("preposition", "purpose", "connector"),
            examples = listOf(
                ex("为了学好中文，他每天练习。", "Wèile xué hǎo Zhōngwén, tā měitiān liànxí.", "In order to learn Chinese well, he practices every day."),
                ex("这是为了你好。", "Zhè shì wèile nǐ hǎo.", "This is for your own good."),
            ),
            rule("为了", priority = 74),
        ),
        entry(
            id = "zh-direction-complement",
            pattern = "动词 + 来/去/起来/下去…",
            pinyin = "verb + directional complement",
            level = "HSK 3",
            meaning = "direction or extension of an action (come/go up/down/out/in and figurative start/continue)",
            formation = "Verb + 来/去/上/下/起/过/回/进/出 (+ 来/去)",
            notes = "Simple direction complements are 来 (towards the speaker) and 去 (away), often combined: 进来, 出去, 上来, 下去, 回来, 过去. With verbs of movement they show physical direction; with other verbs they extend or start an action: 笑起来 (start laughing), 说下去 (keep talking).",
            tags = listOf("complement", "direction", "verb"),
            examples = listOf(
                ex("他站起来回答问题。", "Tā zhàn qǐlái huídá wèntí.", "He stood up to answer the question."),
                ex("请把书拿出来。", "Qǐng bǎ shū ná chūlái.", "Please take the book out."),
            ),
            rule("""$CJK(?:起来|下去|下来|出来|出去|进来|进去|上来|上去|过来|过去|回来|回去|进来|进来)""", priority = 78),
        ),
        entry(
            id = "zh-resultative-complement",
            pattern = "动词 + 完/好/到/见/懂…",
            pinyin = "verb + resultative complement",
            level = "HSK 2",
            meaning = "shows the result or completion of an action",
            formation = "Verb + Result (完, 好, 到, 见, 懂, 开, 上, 下, 成, 坏, 错, 掉)",
            notes = "A resultative complement tells you how an action ends: 吃完 (finish eating), 做好 (do well / finish), 看见 (see / catch sight of), 听懂 (understand by hearing), 找到 (find), 打开 (open), 写完 (finish writing). Some verbs have a lexicalized result, such as 明白 or 觉得, which are not action plus complement.",
            tags = listOf("complement", "result", "verb"),
            examples = listOf(
                ex("我吃完饭了。", "Wǒ chīwán fàn le.", "I have finished eating."),
                ex("你听懂了吗？", "Nǐ tīngdǒng le ma?", "Did you understand (by listening)?"),
            ),
            rule("""(?:吃|看|听|说|写|做|学|买|拿|放|洗|打|找|想|记|开|关|穿|走|跑|站|坐|睡|醒|改|修|准备|打扫|用|读|翻译|看|听|写|做|买|吃|喝)(?:完|好|到|见|懂|清楚|干净|开|上|下|成|坏|错|会|掉|光|遍|住)""", priority = 80),
        ),
        entry(
            id = "zh-potential-complement",
            pattern = "动词 + 得/不 + 结果",
            pinyin = "verb + de/bu + result",
            level = "HSK 3",
            meaning = "can / cannot achieve a result (potential complement)",
            formation = "Verb + 得/不 + Result/Direction",
            notes = "Insert 得 (can) or 不 (cannot) between a verb and its result or direction: 看得懂 (can understand by reading), 听不懂 (cannot understand by listening), 做得完 (can finish), 去不了 (cannot go), 来得及 (can make it in time). This is different from the 得 complement with a degree word after it.",
            tags = listOf("complement", "potential", "ability"),
            examples = listOf(
                ex("这本书我看得懂。", "Zhè běn shū wǒ kàn de dǒng.", "I can understand this book."),
                ex("老师说的话我听不懂。", "Lǎoshī shuō de huà wǒ tīng bu dǒng.", "I cannot understand what the teacher says."),
            ),
            rule("""$CJK[得不](?:懂|见|完|好|到|着|了|起|下|上|出|进|开|住|动|清楚|住)""", priority = 82),
            rule("""${CJK}不了|${CJK}不起|${CJK}得及""", priority = 80),
        ),
        entry(
            id = "zh-zhuyu-predicate",
            pattern = "话题 + 评论",
            pinyin = "topic + comment",
            level = "HSK 2",
            meaning = "topic-comment sentence: name the topic first, then comment on it",
            formation = "Topic + Comment",
            notes = "Chinese often puts the thing being talked about first, then comments on it: 这本书我看过 (this book, I have read it), 今天很热 (today, very hot), 我头疼 (I, head aches). The comment may not contain a verb that agrees with the topic; context makes the relation clear.",
            tags = listOf("sentence pattern", "topic", "basic"),
            examples = listOf(
                ex("这本书我看过。", "Zhè běn shū wǒ kànguo.", "This book, I have read it."),
                ex("他身体很好。", "Tā shēntǐ hěn hǎo.", "His health is very good."),
            ),
            rule("""(?:这本书|那本书|这个|那个|今天|明天|昨天|我|你|他|她|我们|他们)""", priority = 15),
        ),
        entry(
            id = "zh-ordinary-verb-category",
            pattern = "普通动词谓语句",
            pinyin = "subject + verb (+ object)",
            level = "HSK 1",
            meaning = "standard subject-verb-object sentence order",
            formation = "Subject + Verb + (Object)",
            notes = "The basic Chinese clause order is subject first, then the verb, then the object: 我喝茶. Time words and adverbs normally come between the subject and the verb (我明天早上在家喝茶). Chinese verbs do not change for person, number or tense; time words and aspect particles (了, 过, 着) carry that information.",
            tags = listOf("word order", "basic", "verb"),
            examples = listOf(
                ex("我每天喝茶。", "Wǒ měitiān hē chá.", "I drink tea every day."),
                ex("他们昨天去了公园。", "Tāmen zuótiān qù le gōngyuán.", "They went to the park yesterday."),
            ),
            rule("""(?:我|你|他|她|它|我们|你们|他们|老师|学生|妈妈|爸爸|朋友)$CJK{1,6}(?:喝|吃|看|听|说|写|读|学|去|来|做|买|卖|给|拿|放|开|关|坐|走|跑|玩|睡|工作|学习|喜欢|爱|想|知道|明白)""", priority = 20),
        ),
        entry(
            id = "zh-zhi-suoyi-shi-yinwei",
            pattern = "之所以…是因为…",
            pinyin = "zhī suǒyǐ ... shì yīnwèi ...",
            level = "HSK 6",
            meaning = "the reason why ... is that ... (explains the cause after naming the result)",
            formation = "Result + 之所以 + ..., 是因为 + Reason",
            notes = "Unlike 因为…所以, this pattern names the result first and then explains its cause with emphasis: 他之所以成功，是因为他一直努力. 是由于 is a slightly more formal alternative to 是因为.",
            tags = listOf("conjunction", "cause", "formal", "emphasis"),
            examples = listOf(
                ex("他之所以成功，是因为他一直很努力。", "Tā zhī suǒyǐ chénggōng, shì yīnwèi tā yízhí hěn nǔlì.", "The reason he succeeded is that he has always worked hard."),
                ex("我之所以没来，是因为生病了。", "Wǒ zhī suǒyǐ méi lái, shì yīnwèi shēngbìng le.", "The reason I did not come is that I was sick."),
            ),
            rule("""之所以$NOT_SENT{1,28}(?:是因为|是由于|就是因为)""", priority = 116),
        ),
        entry(
            id = "zh-yuqi-buru",
            pattern = "与其…不如…",
            pinyin = "yǔqí ... bùrú ...",
            level = "HSK 6",
            meaning = "rather than ..., it is better to ... (chooses the better alternative)",
            formation = "与其 + Option A,（不如）+ Option B",
            notes = "The pattern rejects the first option and recommends the second. 还不如 adds a tone of 'might as well'. Keep the same subject on both sides or repeat it in the second clause.",
            tags = listOf("conjunction", "comparison", "choice", "formal"),
            examples = listOf(
                ex("与其在家等着，不如出去走走。", "Yǔqí zài jiā děngzhe, bùrú chūqù zǒuzou.", "Rather than waiting at home, it is better to go out for a walk."),
                ex("与其买新的，还不如先修一修。", "Yǔqí mǎi xīn de, hái bùrú xiān xiū yì xiū.", "Rather than buying a new one, we might as well repair it first."),
            ),
            rule("""与其$NOT_SENT{1,26}(?:不如|还不如|倒不如)""", priority = 114),
        ),
        entry(
            id = "zh-fei-bu-ke",
            pattern = "非…不可 / 非…不可",
            pinyin = "fēi ... bùkě",
            level = "HSK 6",
            meaning = "must ...; it simply must be ... (double negative emphasis)",
            formation = "非 + Verb/Phrase + 不可",
            notes = "Literally 'if not ..., it will not do': 非去不可 (simply must go), 非他不可 (it has to be him). In speech 非…不行 is a common variant. Avoid using it for mild suggestions; it is strong.",
            tags = listOf("structure", "obligation", "emphasis"),
            examples = listOf(
                ex("这件事非做不可。", "Zhè jiàn shì fēi zuò bùkě.", "This simply has to be done."),
                ex("今天非把它修好不行。", "Jīntiān fēi bǎ tā xiūhǎo bùxíng.", "Today it must be fixed, no way around it."),
            ),
            rule("""非$NOT_SENT{1,10}(?:不可|不行)""", priority = 112),
        ),
    )

    /**
     * All Chinese grammar points, converted for the reader's script. Base
     * patterns and examples are authored in Simplified Chinese; Traditional
     * display converts pattern, formation and examples with OpenCC, keeping
     * the English explanation and pinyin unchanged.
     */
    fun all(preferTraditional: Boolean = false): List<GrammarPoint> =
        ENTRIES.map { it.toPoint(preferTraditional, anchor = "") }

    /**
     * Grammar points found in [text], most important first, with each point's
     * exact trigger surface in [GrammarPoint.anchor] (for highlighting in the
     * source sentence). [max] caps the result; a blank text returns empty.
     */
    fun matchSentence(
        text: String,
        max: Int = 6,
        preferTraditional: Boolean = false,
    ): List<GrammarPoint> {
        if (text.isBlank() || max <= 0) return emptyList()
        val normalized = toSimplified(text)
        val matches = ArrayList<Triple<Entry, MatchResult, Int>>()
        for (entry in ENTRIES) {
            for (rule in entry.rules) {
                val match = rule.regex.find(normalized) ?: continue
                if (!rule.accept(normalized, match)) continue
                val priority = rule.priority
                val start = match.range.first
                val found = matches.firstOrNull { it.first.id == entry.id }
                if (found == null || priority > found.third) {
                    matches.removeAll { it.first.id == entry.id }
                    matches.add(Triple(entry, match, priority))
                }
                break
            }
        }
        return matches
            .sortedWith(
                compareByDescending<Triple<Entry, MatchResult, Int>> { it.third }
                    .thenBy { it.second.range.first }
                    .thenBy { it.second.range.last },
            )
            .take(max)
            .map { (entry, match, _) ->
                val html = match.value
                // Slice the original text when the Simplified normalization
                // kept its length, so the anchor mirrors the reader's exact
                // glyphs (為 stays 為, never OpenCC's 爲 variant).
                val anchor = if (normalized.length == text.length) {
                    text.substring(match.range.first, match.range.last + 1)
                } else {
                    displayText(html, preferTraditional)
                }
                entry.toPoint(preferTraditional, anchor = anchor)
            }
    }

    /** Search the Chinese grammar guide by pattern, pinyin, meaning or tag. */
    fun search(
        query: String,
        level: String? = null,
        limit: Int = 120,
        preferTraditional: Boolean = false,
    ): List<GrammarPoint> {
        val all = all(preferTraditional)
        val lvl = level?.takeIf { it in LEVELS }
        val pool = if (lvl == null) all else all.filter { it.level == lvl }
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return pool.take(limit)
        val qSimple = toSimplified(q)
        val qPinyin = foldPinyin(q)
        return pool.mapNotNull { point ->
            var score = 0
            val pattern = point.pattern.lowercase(Locale.ROOT)
            val patternSimple = toSimplified(point.pattern).lowercase(Locale.ROOT)
            val romaji = point.romaji.lowercase(Locale.ROOT)
            val romajiPlain = foldPinyin(point.romaji)
            val meaning = point.meaning.lowercase(Locale.ROOT)
            val formation = point.formation.lowercase(Locale.ROOT)
            val formationSimple = toSimplified(point.formation).lowercase(Locale.ROOT)
            val notes = point.notes.lowercase(Locale.ROOT)
            val patternMatches = pattern.contains(q) || patternSimple.contains(qSimple)
            when {
                pattern == q || patternSimple == qSimple || romaji == q || romajiPlain == qPinyin -> score += 200
                pattern.startsWith(q) || patternSimple.startsWith(qSimple) ||
                    romaji.startsWith(q) || romajiPlain.startsWith(qPinyin) -> score += 100
                patternMatches || romaji.contains(q) || romajiPlain.contains(qPinyin) -> score += 60
            }
            if (meaning.contains(q)) score += 40
            if (formation.contains(q) || formationSimple.contains(qSimple)) score += 25
            if (notes.contains(q)) score += 15
            if (point.tags.any { it.contains(q) }) score += 14
            if (point.examples.any {
                    it.ja.lowercase(Locale.ROOT).contains(q) ||
                        toSimplified(it.ja).lowercase(Locale.ROOT).contains(qSimple) ||
                        it.en.lowercase(Locale.ROOT).contains(q)
                }
            ) score += 8
            if (score > 0) point to score else null
        }.sortedWith(
            compareByDescending<Pair<GrammarPoint, Int>> { it.second }
                .thenBy { it.first.pattern.length }
                .thenBy { levelRank(it.first.level) },
        ).take(limit).map { it.first }
    }

    private fun levelRank(level: String): Int = LEVELS.indexOf(level).let { if (it < 0) LEVELS.size else it }

    /** Tone-less, separator-free lowercase pinyin so guide search finds a
     *  point by typing "yinwei" for "yīnwèi". */
    private fun foldPinyin(input: String): String =
        java.text.Normalizer.normalize(input, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)

    private fun Entry.toPoint(preferTraditional: Boolean, anchor: String): GrammarPoint {
        fun show(input: String): String =
            if (preferTraditional) displayText(input, true) else input
        return GrammarPoint(
            id = id,
            pattern = show(pattern),
            reading = "",
            romaji = pinyin,
            level = level,
            meaning = meaning,
            formation = show(formation),
            notes = notes,
            examples = examples.map {
                GrammarExample(
                    ja = show(it.zh),
                    furigana = "",
                    en = it.en,
                    pinyin = it.pinyin,
                )
            },
            tags = tags,
            language = LANGUAGE,
            anchor = anchor,
            langTag = if (preferTraditional) "zh-Hant" else "zh-Hans",
        )
    }

    /** Display-script conversion for authored Simplified strings; safe fallback
     *  to the input when OpenCC is unavailable. */
    private fun displayText(input: String, preferTraditional: Boolean): String {
        if (!preferTraditional || input.isEmpty()) return input
        return runCatching {
            ChineseScriptConverter.forVariant(
                ChineseScriptVariant.TRADITIONAL,
                inputIsTraditional = false,
            )?.convert(input) ?: input
        }.getOrDefault(input)
    }

    private fun toSimplified(input: String): String =
        runCatching {
            ChineseScriptConverter.forVariant(
                ChineseScriptVariant.SIMPLIFIED,
                inputIsTraditional = true,
            )?.convert(input) ?: input
        }.getOrDefault(input)
}
