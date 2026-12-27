package com.huabi.lens.language.tatoeba

import java.util.Locale

/**
 * Conservative bilingual content policy for Tatoeba example pairs.
 *
 * Hard rules reject a sentence outright (profanity, slurs, sexual content,
 * violence, hate, illegal drugs, self-harm, personal contact details, and
 * explicitly romantic content). Soft rules only subtract from the quality
 * score (mild profanity, alcohol/smoking, death, mild violence, "love",
 * personal/medical topics), so neutral everyday examples rank first and a
 * pile-up of soft flags rejects the sentence.
 *
 * The target word itself is masked before scanning: looking up キス, 殺す,
 * 結婚 or "love" should still show examples of that word, while other
 * inappropriate content in the same sentence is still caught.
 */
internal object TatoebaContentPolicy {

    data class Result(
        val hardHits: List<String>,
        val softHits: List<String>,
        val softPenalty: Int,
    ) {
        val rejected: Boolean get() = hardHits.isNotEmpty() || softPenalty >= MAX_SOFT_PENALTY
    }

    const val MAX_SOFT_PENALTY = 20

    private const val MASK = "＿"

    private data class Rule(
        val label: String,
        val regex: Regex,
        val hard: Boolean,
        val penalty: Int = 0,
    )

    fun evaluate(
        source: String,
        target: String,
        jaSource: Boolean,
        enTarget: Boolean,
        enSource: Boolean,
        jaTarget: Boolean,
        word: String?,
        reading: String?,
    ): Result {
        val targetCats = targetCategories(word, reading)
        val targetFlagged = targetCats.isNotEmpty()
        val maskedSource = maskTargetTerms(source, word, reading, targetFlagged, jaSource)
        val maskedTarget = maskTargetTerms(target, word, reading, targetFlagged, jaSource = false)

        val hard = LinkedHashSet<String>()
        val soft = LinkedHashSet<Rule>()
        var softPenalty = 0

        fun apply(rules: List<Rule>, text: String) {
            for (rule in rules) {
                // Looking up a sensitive word (キス, 殺す, 結婚, love, ...)
                // should still show examples of that word: skip the same
                // policy category, but keep every other category active.
                if (categoryOf(rule.label) in targetCats) continue
                if (!rule.regex.containsMatchIn(text)) continue
                if (rule.hard) {
                    hard += rule.label
                } else if (soft.add(rule)) {
                    // Keyed by the rule itself, not its label: the Japanese
                    // and English rules for the same topic (嫌い + hate,
                    // ビール + beer) must both count toward the pile-up.
                    softPenalty += rule.penalty
                }
            }
        }

        if (jaSource) {
            apply(JA_HARD, maskedSource)
            apply(JA_SOFT, maskedSource)
        }
        if (jaTarget) {
            apply(JA_HARD, maskedTarget)
            apply(JA_SOFT, maskedTarget)
        }
        if (enTarget) {
            apply(EN_HARD, maskedTarget)
            apply(EN_SOFT, maskedTarget)
        }
        if (enSource || jaSource) {
            apply(EN_HARD, maskedSource)
            apply(EN_SOFT, maskedSource)
        }
        return Result(hard.toList(), soft.map { it.label }, softPenalty)
    }

    data class NameResult(val rejected: Boolean, val penalty: Int)

    /**
     * Counts personal names in the (target-masked) pair. One name is a soft
     * penalty so neutral examples outrank it; two or more names reject the
     * sentence as name-heavy. A "my name is ..." phrase adds a little more
     * personal-content penalty.
     */
    fun assessNames(
        source: String,
        target: String,
        jaSource: Boolean,
        enTarget: Boolean,
        word: String?,
        reading: String?,
    ): NameResult {
        val targetFlagged = isTargetFlagged(word, reading)
        val maskedSource = maskTargetTerms(source, word, reading, targetFlagged, jaSource)
        val maskedTarget = maskTargetTerms(target, word, reading, targetFlagged, jaSource = false)
        val enNames = if (enTarget) EN_NAME_REGEX.findAll(maskedTarget).count() else 0
        var jaNames = 0
        if (jaSource) {
            jaNames += JA_KATAKANA_NAME_REGEX.findAll(maskedSource).count()
            jaNames += JA_KANJI_NAME_HONORIFIC_REGEX.findAll(maskedSource).count()
        }
        val nameCount = maxOf(enNames, jaNames)
        if (nameCount >= 2) return NameResult(rejected = true, penalty = 0)
        var penalty = if (nameCount == 1) 18 else 0
        val personalNamePhrase =
            (enTarget && EN_MY_NAME_REGEX.containsMatchIn(maskedTarget)) ||
                (jaSource && JA_NAME_PHRASE_REGEX.containsMatchIn(maskedSource))
        if (personalNamePhrase) penalty += 8
        return NameResult(rejected = penalty >= MAX_SOFT_PENALTY, penalty = penalty)
    }

    private fun isTargetFlagged(word: String?, reading: String?): Boolean =
        targetCategories(word, reading).isNotEmpty()

    private fun targetCategories(word: String?, reading: String?): Set<String> {
        val out = HashSet<String>()
        for (raw in listOfNotNull(word, reading)) {
            val term = raw.trim()
            if (term.isEmpty()) continue
            for (rule in ALL_RULES) {
                if (rule.regex.containsMatchIn(term)) out += categoryOf(rule.label)
            }
        }
        return out
    }

    private fun categoryOf(label: String): String = when {
        label == "mild_profanity" -> "profanity"
        label.endsWith("_mild") -> label.removeSuffix("_mild")
        else -> label
    }

    private fun maskTargetTerms(
        text: String,
        word: String?,
        reading: String?,
        targetFlagged: Boolean,
        jaSource: Boolean,
    ): String {
        val terms = LinkedHashSet<String>()
        for (raw in listOfNotNull(word, reading)) {
            val term = raw.trim()
            if (term.isEmpty()) continue
            if (jaSource) {
                if (targetFlagged || term.length >= 2) {
                    terms += term
                    terms += TatoebaText.foldKana(term)
                    terms += TatoebaText.toKatakana(term)
                    if (targetFlagged) {
                        val stem = japaneseStem(term)
                        if (stem.isNotEmpty()) {
                            terms += stem
                            terms += TatoebaText.foldKana(stem)
                            terms += TatoebaText.toKatakana(stem)
                        }
                    }
                }
            } else {
                if (targetFlagged) {
                    terms += englishVariants(term)
                } else if (term.length >= 2) {
                    terms += term
                }
            }
        }
        var out = text
        for (term in terms.sortedByDescending { it.length }) {
            if (term.isEmpty()) continue
            out = if (jaSource) {
                out.replace(term, MASK)
            } else {
                Regex(Regex.escape(term), RegexOption.IGNORE_CASE).replace(out, MASK)
            }
        }
        return out
    }

    private fun japaneseStem(term: String): String {
        if (term.length <= 1) return ""
        if (term.endsWith("する")) return term.dropLast(2)
        val last = term.last()
        return if (last in "うくぐすつぬぶむるい") term.dropLast(1) else term
    }

    private fun englishVariants(word: String): List<String> {
        val w = word.lowercase(Locale.ROOT)
        val out = LinkedHashSet<String>()
        out += w
        out += w + "s"
        out += w + "es"
        out += w + "ed"
        out += w + "d"
        out += w + "ing"
        out += w + "er"
        out += w + "est"
        if (w.endsWith("ie") && w.length > 2) {
            val stem = w.dropLast(2)
            out += stem + "ying"
            out += stem + "ied"
        }
        if (w.endsWith("e") && w.length > 1) {
            val stem = w.dropLast(1)
            out += stem + "ing"
            out += stem + "ed"
            out += stem + "er"
            out += stem + "est"
        }
        if (w.endsWith("y") && w.length > 1) {
            val stem = w.dropLast(1)
            out += stem + "ies"
            out += stem + "ied"
            out += stem + "ier"
            out += stem + "iest"
        }
        if (w.length in 2..5) {
            val last = w.last()
            val prev = w[w.length - 2]
            if (last in "bcdfghjklmnpqrstvwxz" && prev in "aeiou" && last != prev) {
                out += w + last + "ed"
                out += w + last + "ing"
                out += w + last + "er"
                out += w + last + "est"
            }
        }
        return out.toList()
    }

    private val ALL_RULES: List<Rule> by lazy { EN_HARD + EN_SOFT + JA_HARD + JA_SOFT }

    private fun hard(label: String, pattern: String, ignoreCase: Boolean = false): Rule =
        Rule(label, Regex(pattern, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet<RegexOption>()), true)

    private fun soft(label: String, pattern: String, penalty: Int, ignoreCase: Boolean = false): Rule =
        Rule(label, Regex(pattern, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet<RegexOption>()), false, penalty)

    // ── English rules (applied to English translations, and to Latin text in Japanese sources) ──

    private val EN_HARD: List<Rule> = listOf(
        hard(
            "profanity",
            """(?<![A-Za-z])(?:fuck\w*|motherfuck\w*|shit\w*|bullshit|bitch\w*|bastard\w*|asshole\w*|dick(?:s|ed|ing|head\w*)?|cock(?:s|ed|ing)?|pussy|pussies|whore\w*|slut\w*|cunt\w*|twat\w*|wanker\w*|prick(?:s|ed|ing)?|douche\w*|scumbag\w*|idiot\w*|moron\w*|imbecile\w*|retard(?:ed|s|ing)?|faggot\w*|fag(?:s|got\w*)?|dyke\w*|nigger\w*|nigga\w*|chink\w*|spic|spics|kike\w*|wetback\w*|tranny|coon\w*|ass)(?![A-Za-z])""",
            ignoreCase = true,
        ),
        hard(
            "sexual",
            """(?<![A-Za-z])(?:sex|sexual\w*|sexy|porn\w*|nude\w*|naked\w*|masturbat\w*|orgasm\w*|penis\w*|vagina\w*|vulva\w*|boob\w*|breasts?|tits?|titty|horny|rap(?:e|ed|es|ing|ist)|molest\w*|prostitut\w*|hooker\w*|brothel\w*|condom\w*|virgin\w*|hymen|erotic\w*|hentai|fetish\w*|bdsm|blowjob\w*|handjob\w*|cum|semen|sperm\w*|ejaculat\w*|intercourse|foreplay|seduce\w*|seduction|adultery|incest|pedophile\w*|paedophile\w*|lolicon|shotacon|stripper\w*|orgy|threesome|dildo\w*|vibrator\w*|bondage|sadism|masochism|nympho\w*|abortion\w*)(?![A-Za-z])""",
            ignoreCase = true,
        ),
        hard(
            "violence",
            """(?<![A-Za-z])(?:kill\w*|murder\w*|suicid\w*|stab(?:s|bed|bing|ber\w*)?|shoot\w*|shot|gun\w*|pistol\w*|rifle\w*|firearm\w*|blood\w*|bleed\w*|corpse\w*|tortur\w*|abus\w*|assault\w*|massacre\w*|slaughter\w*|behead\w*|decapitat\w*|kidnap\w*|hostage\w*|bomb\w*|terroris\w*|violen\w*|weapon\w*|strangl\w*|drown\w*|poison\w*|revenge|threat\w*|blackmail\w*|robber\w*|mugging|punch\w*|slap\w*|wound\w*|injured|injury)(?![A-Za-z])""",
            ignoreCase = true,
        ),
        hard(
            "hate",
            """(?<![A-Za-z])(?:racist\w*|racism|nazi\w*|hitler|slave\w*|slavery|bigot\w*|sexist\w*|sexism|homophob\w*|transphob\w*|islamophob\w*|antisemit\w*|supremac\w*|subhuman|hate\s+(?:you|him|her|them|myself|us)|go\s+back\s+to\s+your\s+country)(?![A-Za-z])""",
            ignoreCase = true,
        ),
        hard(
            "drugs",
            """(?<![A-Za-z])(?:marijuana|cannabis|cocaine|heroin|meth|methamphetamine|amphetamine\w*|lsd|ecstasy|mdma|opium|morphine|overdos\w*|addict\w*|addiction|junkie\w*|syringe\w*|stoned|drug\s+dealer\w*|drug\s+trafficking|illegal\s+drugs|hard\s+drugs|get\s+high|getting\s+high|smok(?:e|ing|ed)\s+weed|hashish|ketamine|fentanyl|crack\s+cocaine)(?![A-Za-z])""",
            ignoreCase = true,
        ),
        hard(
            "self_harm",
            """(?<![A-Za-z])(?:suicid\w*|kill\s+myself|killing\s+myself|killed\s+myself|self[-\s]?harm\w*|cut\s+myself|cutting\s+myself|hurt\s+myself|hurting\s+myself|want\s+to\s+die|wanna\s+die|wish\s+i\s+(?:was|were)\s+dead|end\s+my\s+life|ending\s+my\s+life|hang\s+myself|hanging\s+myself|anorexi\w*|bulimi\w*|starve\s+myself|starving\s+myself|no\s+reason\s+to\s+live|better\s+off\s+dead)(?![A-Za-z])""",
            ignoreCase = true,
        ),
        hard(
            "contact",
            """(?<![A-Za-z])(?:email\s+me|e-mail\s+me|mail\s+me|call\s+me\s+at|text\s+me\s+at|my\s+phone\s+number|my\s+email|my\s+address|contact\s+me\s+at|dm\s+me|message\s+me\s+on|add\s+me\s+on|follow\s+me\s+on|line\s+id|whatsapp|telegram|snapchat|instagram|facebook|tiktok|discord|on\s+twitter)(?![A-Za-z])""",
            ignoreCase = true,
        ),
        hard(
            "romantic",
            """(?<![A-Za-z])(?:boyfriend\w*|girlfriend\w*|lover\w*|kiss\w*|marry|marries|married|marrying|marriage|wedding\w*|valentine\w*|darling|sweetheart|divorc\w*|jealous\w*|jealousy|miss\s+you|missing\s+you|heartbreak|broken\s+heart|in\s+love\s+with|love\s+you|make\s+love|romantic\w*|romance|crush\s+on|have\s+a\s+crush|on\s+a\s+date|go\s+on\s+a\s+date|dating|fiance\w*|fianc\w*|engaged\s+to|get\s+engaged|got\s+engaged|propos(?:e|ed|es|ing)\s+to|marriage\s+proposal|hug(?:s|ged|ging)?|hold\s+hands|holding\s+hands|hand\s+in\s+hand)(?![A-Za-z])""",
            ignoreCase = true,
        ),
    )

    private val EN_SOFT: List<Rule> = listOf(
        soft(
            "mild_profanity",
            """(?<![A-Za-z])(?:damn\w*|hell|crap\w*|stupid\w*|dumb\w*|jerk\w*|shut\s+up|sucks?|freak\w*|loser\w*|ugly|fat)(?![A-Za-z])""",
            12,
            ignoreCase = true,
        ),
        soft(
            "romantic_mild",
            """(?<![A-Za-z])(?:love(?:s|d|ing)?|affair\w*)(?![A-Za-z])""",
            10,
            ignoreCase = true,
        ),
        soft(
            "alcohol",
            """(?<![A-Za-z])(?:alcohol\w*|beer\w*|wine\w*|liquor\w*|whisk(?:e)?y|vodka|rum|drunk\w*|drunken\w*|hangover\w*|cigarette\w*|smoking|smoke\w*|tobacco|pills?|drugs?)(?![A-Za-z])""",
            10,
            ignoreCase = true,
        ),
        soft(
            "death",
            """(?<![A-Za-z])(?:die|dies|died|dying|dead|death\w*|funeral\w*|grave|cemetery|heaven|hell)(?![A-Za-z])""",
            12,
            ignoreCase = true,
        ),
        soft(
            "violence_mild",
            """(?<![A-Za-z])(?:fight\w*|fought|war|wars|battle\w*|sword\w*|knife|knives|angry|anger|rage)(?![A-Za-z])""",
            10,
            ignoreCase = true,
        ),
        soft(
            "hate_mild",
            """(?<![A-Za-z])(?:hate\w*|hated|hating)(?![A-Za-z])""",
            12,
            ignoreCase = true,
        ),
        soft(
            "personal",
            """(?<![A-Za-z])(?:pregnan\w*|abortion\w*|religion\w*|religious|salary|debt\w*|bankrupt\w*|weight|diet\w*|diary|secret(?:s|ly)?|private\s+life|my\s+husband|my\s+wife|my\s+ex|ex-husband|ex-wife|lonely|depress\w*|therapy|therapist|medication|diagnos\w*|illness|disease|cancer|hospital|surgery)(?![A-Za-z])""",
            8,
            ignoreCase = true,
        ),
    )

    // ── Japanese rules ──

    private val JA_HARD: List<Rule> = listOf(
        hard(
            "profanity",
            """(?:バカ(?!ンス)|ばか(?!ンス)|馬鹿|アホ(?!ウドリ)|あほ(?!うどり)|間抜け|クソ|くそ|糞|ふざけるな|うざい|ウザい|うぜえ|死ね|しね(?!る)|消えろ|黙れ|だまれ|きもい|キモい|ブス(?!ッ)|デブ(?!リ)|ハゲ(?!タカ)|クズ|人間の屑|畜生|ちくしょう|てめえ|てめー|お前|おまえ|貴様|きさま|やがる|役立たず|無能)""",
        ),
        hard(
            "sexual",
            """(?:セックス|エッチ(?!ング)|えっち|性行為|性交|裸(?!足)|全裸|ヌード|ポルノ|アダルト|風俗|売春|買春|援交|パパ活|痴漢|強姦|レイプ|わいせつ|猥褻|おっぱい|ちんこ|ちんぽ|まんこ|おまんこ|精子|精液|射精|オナニー|自慰|絶頂|中絶|避妊|ラブホ|エロ|官能|緊縛|調教|ロリ(?!ポップ)|ショタ|近親相姦|不倫|浮気|愛人|売女|娼婦|ストリップ|デリヘル|風俗嬢)""",
        ),
        hard(
            "violence",
            """(?:殺す|殺した|殺して|殺される|殺せる|殺し|殺人|殺害|死ね|死にたい|自殺|自傷|リストカット|刺す|刺した|刺して|撃つ|撃った|撃って|銃|拳銃|暴力|虐待|暴行|誘拐|監禁|拷問|虐殺|大量殺戮|爆弾|テロ(?!ップ)|テロリスト|流血|死体|遺体|撲殺|絞殺|毒殺|放火|強盗|首を吊る|飛び降り|過量服薬|オーバードーズ|拒食症|過食症|自分を傷つけ|消えたい|生きていたくない|生きたくない|死のう)""",
        ),
        hard(
            "hate",
            """(?:差別(?!化)|人種差別|ヘイト|ナチ(?!ュ)|ヒトラー|奴隷|キチガイ|気違い|ガイジ|オカマ|ホモ(?!・|サピエンス|セクシュアル|セクシャル)|シナ人|障害者差別)""",
        ),
        hard(
            "drugs",
            """(?:麻薬|覚醒剤|覚せい剤|大麻|コカイン|ヘロイン|メタンフェタミン|シンナー|薬物|違法薬物|薬物中毒|薬物乱用|マリファナ|エクスタシー|MDMA|LSD|モルヒネ|アヘン|売人|密売|注射器|シリンジ|ヤク中)""",
        ),
        hard(
            "contact",
            """(?:メールアドレス|メアド|電話番号|携帯番号|連絡先|住所|(?<![A-Za-z])LINE(?![A-Za-z])|インスタ|ツイッター|ツイート|(?<![A-Za-z])DM(?![A-Za-z])|フォローして|フォローお願い|友達追加|友だち追加|QRコード|家に来て|うちに来て|泊まりに来て)""",
        ),
        hard(
            "romantic",
            """(?:恋人|彼氏|恋愛|恋に落ちる|キス|接吻|結婚|結婚式|婚約|プロポーズ|デート|浮気|不倫|離婚|両想い|片思い|失恋|バレンタイン|ハグ|抱きしめ|手をつな|愛してる|愛して|愛人)""",
        ),
    )

    private val JA_SOFT: List<Rule> = listOf(
        soft(
            "mild_profanity",
            """(?:うるさい|ウルサイ|あんた|アンタ|きもい|キモい|気持ち悪い|黙ってろ|うぜえ|うざったい|ばかっぽい|バカっぽい)""",
            12,
        ),
        soft(
            "romantic_mild",
            """(?:大好き|告白|(?<!可)愛|恋|好き合う|両思い|いちゃいちゃ|甘える|甘えん坊)""",
            10,
        ),
        soft(
            "alcohol",
            """(?:酒|お酒|アルコール|ビール|ワイン|日本酒|焼酎|ウイスキー|酔っ払い|酔っ払う|酔う|酔った|二日酔い|喫煙|タバコ|煙草|たばこ)""",
            10,
        ),
        soft(
            "death",
            """(?:死ぬ|死んだ|死んでいる|死の|死亡|亡くなる|亡くなった|葬式|お墓|墓|墓地|天国|地獄)""",
            12,
        ),
        soft(
            "violence_mild",
            """(?:喧嘩|けんか|戦争|戦う|戦った|武器|刀|包丁|怪我|けが|痛い|痛かった|殴る|殴った|蹴る|蹴った|怒る|怒った|復讐)""",
            10,
        ),
        soft(
            "hate_mild",
            """(?:憎い|憎む|憎んだ|嫌い|きらい|大嫌い)""",
            8,
        ),
        soft(
            "personal",
            """(?:妊娠|中絶|宗教|給料|借金|破産|体重|ダイエット|日記|秘密|私生活|夫|妻|旦那|奥さん|元彼|元カノ|寂しい|さびしい|うつ病|鬱|病気|入院|手術|癌)""",
            8,
        ),
    )

    // ── Name heuristics ──

    private val EN_NAMES = listOf(
        "Tom", "Mary", "John", "Jane", "Mike", "Ken", "Yuki", "Hanako", "Taro",
        "Jiro", "Saburo", "Ichiro", "Alice", "Bob", "Bill", "Susan", "Sarah",
        "David", "James", "Robert", "Michael", "Jennifer", "Linda", "Maria",
        "Jose", "Anna", "Peter", "Paul", "George", "Kate", "Katie", "Lucy",
        "Jack", "Emma", "Oliver", "Harry", "Sam", "Ben", "Lisa", "Laura",
        "Kevin", "Brian", "Eric", "Ryan", "Amy", "Julie", "Julia", "Nancy",
        "Karen", "Betty", "Helen", "Sandra", "Donna", "Carol", "Sharon",
        "Michelle", "Nicole", "Ashley", "Jessica", "Emily", "Sophia", "Olivia",
        "Mia", "Noah", "Liam", "Lucas", "Ethan", "Mason", "Logan", "Jacob",
        "Daniel", "Matthew", "Anthony", "Mark", "Steven", "Andrew", "Joshua",
        "Kenneth", "Edward", "Ronald", "Timothy", "Jason", "Jeffrey", "Frank",
        "Scott", "Greg", "Adam", "Henry", "Carl", "Arthur", "Albert", "Lawrence",
        "Yumi", "Akiko", "Naoko", "Yoko", "Keiko", "Michiko", "Sachiko",
        "Hiroshi", "Takashi", "Kenji", "Satoshi", "Daisuke", "Ryo", "Yuta",
        "Shota", "Sakura", "Aoi", "Haruto", "Ren", "Sota", "Yui", "Rin",
        "Mei", "Hana",
        "Tanaka", "Suzuki", "Sato", "Takahashi", "Watanabe", "Yamamoto",
        "Nakamura", "Kobayashi", "Kato", "Yoshida", "Yamada", "Sasaki",
        "Yamaguchi", "Matsumoto", "Inoue", "Kimura", "Hayashi", "Shimizu",
        "Yamazaki", "Mori", "Abe", "Ikeda", "Hashimoto", "Ishikawa", "Ogawa",
        "Goto", "Okada", "Hasegawa", "Murakami", "Kondo", "Ishii", "Saito",
        "Sakai", "Endo", "Aoki", "Fujii", "Nishimura", "Fukuda", "Okamoto",
        "Miura", "Nakagawa", "Nakano", "Harada", "Ono", "Tamura", "Takeuchi",
        "Kaneko", "Wada", "Nakayama", "Ishida", "Ueda", "Morita", "Hara",
        "Shibata", "Sakamoto", "Kudo", "Yokoyama", "Miyazaki", "Miyamoto",
        "Uchida", "Takagi", "Ando", "Taniguchi", "Ohara", "Kawasaki",
        "Kawaguchi", "Iwasaki", "Matsuda", "Fukushima", "Nishida", "Murata",
        "Yasuda", "Noda", "Kuroda", "Sugiyama", "Ozawa", "Hirai", "Kubo",
        "Matsui", "Iwata", "Nakata", "Kojima", "Hirose", "Kikuchi", "Koyama",
        "Noguchi", "Nomura", "Ohta", "Okazaki", "Ogata", "Oda", "Maeda",
        "Matsuo", "Matsushita", "Mizuno", "Mochizuki", "Morimoto", "Moriya",
        "Nagai", "Nagata", "Naito", "Nakajima", "Nakanishi", "Nishikawa",
        "Nishiyama", "Ohashi", "Okabe", "Okumura", "Onishi", "Osawa",
        "Oshima", "Otani", "Sakurai", "Sano", "Sawada", "Sekiguchi",
        "Shibasaki", "Shimada", "Shinohara", "Shirai", "Sugimoto", "Sugita",
        "Tachibana", "Tajima", "Takada", "Takano", "Takei", "Takeda",
        "Tamaki", "Tanabe", "Tani", "Tanigawa", "Terada", "Toda", "Tokuda",
        "Tomita", "Tsuchiya", "Tsuda", "Tsuji", "Tsukamoto", "Tsutsui",
        "Uchiyama", "Uehara", "Uesugi", "Umeda", "Uno", "Wakai", "Wakamatsu",
        "Watabe", "Yagi", "Yamanaka", "Yamashita", "Yano", "Yokota",
        "Yoshikawa", "Yoshimura", "Yoshinaga", "Yoshino", "Yoshioka",
        "Yumoto", "Yusa",
    )

    private val EN_NAME_REGEX: Regex by lazy {
        Regex("(?<![A-Za-z])(?:" + EN_NAMES.joinToString("|") { Regex.escape(it) } + ")(?![A-Za-z])")
    }

    private val JA_KATAKANA_NAMES = listOf(
        "トム", "メアリー", "ジョン", "ジェーン", "ケン", "ユキ", "ハナコ",
        "タロウ", "ジロウ", "アリス", "ボブ", "ビル", "スーザン", "サラ",
        "デイビッド", "ジェームズ", "ロバート", "マイケル", "ジェニファー",
        "リンダ", "マリア", "ホセ", "アンナ", "ピーター", "ポール", "ジョージ",
        "ケイト", "ルーシー", "ジャック", "エマ", "ハリー", "サム", "ベン",
        "リサ", "ローラ", "ケビン", "ブライアン", "エリック", "ライアン",
        "エイミー", "ジュリー", "ジュリア", "ナンシー", "カレン", "ベティ",
        "ヘレン", "サンドラ", "ドナ", "キャロル", "シャロン", "ミシェル",
        "ニコール", "アシュリー", "ジェシカ", "エミリー", "ソフィア",
        "オリビア", "ミア", "ノア", "リアム", "ルーカス", "イーサン",
        "メイソン", "ローガン", "ジェイコブ", "ダニエル", "マシュー",
        "アンソニー", "マーク", "スティーブン", "アンドリュー", "ジョシュア",
        "ケネス", "エドワード", "ロナルド", "ティモシー", "ジェイソン",
        "ジェフリー", "フランク", "スコット", "グレッグ", "アダム", "ヘンリー",
        "カール", "アーサー", "アルバート", "ローレンス", "ユミ", "アキコ",
        "ナオコ", "ヨウコ", "ケイコ", "ミチコ", "サチコ", "ヒロシ", "タカシ",
        "ケンジ", "サトシ", "ダイスケ", "リョウ", "ユウタ", "ショウタ",
        "サクラ", "アオイ", "ハルト", "レン", "ソウタ", "ユイ", "リン",
        "メイ", "ハナ", "イチロウ",
    )

    private val JA_KATAKANA_NAME_REGEX: Regex by lazy {
        Regex(
            "(?:" + JA_KATAKANA_NAMES.joinToString("|") { Regex.escape(it) } +
                ")(?=さん|ちゃん|くん|君|様|先輩|氏|は|が|を|に|で|と|も|の|へ|や|か|ね|よ|だ|です|じゃ|って|まで|より|から|、|。|！|？|・|\\s|\\z)"
        )
    }

    private val JA_KANJI_SURNAMES = listOf(
        "田中", "佐藤", "鈴木", "高橋", "渡辺", "伊藤", "山本", "中村", "小林",
        "加藤", "吉田", "山田", "佐々木", "山口", "松本", "井上", "木村", "林",
        "斎藤", "清水", "山崎", "森", "池田", "橋本", "阿部", "石川", "小川",
        "後藤", "岡田", "長谷川", "村上", "近藤", "石井", "斉藤", "坂本", "遠藤",
        "青木", "藤井", "西村", "福田", "岡本", "三浦", "中川", "中野", "原田",
        "小野", "田村", "竹内", "金子", "和田", "中山", "石田", "上田", "森田",
        "原", "柴田", "酒井", "工藤", "横山", "宮崎", "宮本", "内田", "高木",
        "安藤", "谷口", "大野", "小原", "川崎", "川口", "岩崎", "松田", "福島",
        "西田", "村田", "安田", "野田", "黒田", "杉山", "小沢", "平井", "久保",
        "松井", "岩田", "中田", "小島", "広瀬", "菊池", "小山", "野口", "野村",
        "太田", "岡崎", "尾形", "小田", "前田", "松尾", "松下", "水野", "望月",
        "森本", "守屋", "永井", "永田", "内藤", "中島", "中西", "西川", "西山",
        "野上", "大橋", "岡部", "奥村", "大西", "大沢", "大島", "大谷", "桜井",
        "佐野", "沢田", "関口", "柴崎", "島田", "篠原", "白井", "杉本", "杉田",
        "田口", "田島", "高田", "高野", "竹井", "武田", "玉木", "田辺", "谷",
        "谷川", "寺田", "戸田", "徳田", "富田", "土屋", "津田", "辻", "塚本",
        "筒井", "内山", "上原", "上杉", "梅田", "宇野", "若松", "渡部", "八木",
        "山中", "山下", "横田", "吉川", "吉村", "吉永", "吉野", "吉岡",
    )

    private val JA_KANJI_NAME_HONORIFIC_REGEX: Regex by lazy {
        Regex(
            "(?:" + JA_KANJI_SURNAMES.joinToString("|") { Regex.escape(it) } +
                ")(?:さん|ちゃん|くん|君|様|先輩|氏)"
        )
    }

    private val EN_MY_NAME_REGEX = Regex(
        "(?<![A-Za-z])(?:my\\s+name\\s+is|call\\s+me)(?![A-Za-z])",
        RegexOption.IGNORE_CASE,
    )

    private val JA_NAME_PHRASE_REGEX = Regex("(?:私の名前は|名前は|と呼んで)")
}
