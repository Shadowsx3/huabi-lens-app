package com.huabi.lens.grammar

/**
 * TEST-ONLY reference implementation of the former Kotlin GrammarDatabase
 * sentence matcher, kept verbatim so [GrammarNativeParityTest] can prove the
 * Rust `huabi_core` matcher returns the exact same hits, order and ranges.
 *
 * Production code never calls this class: the only runtime implementation is
 * the native library. Do not "fix" matching behaviour here; parity fixes go
 * into `rust/huabi-core/src/engine.rs` (and this file stays as the oracle).
 */
internal class GrammarReference(points: List<GrammarPoint>) {

    private val LEVELS: List<String> = listOf("N5", "N4", "N3", "N2", "N1")

    // Lazy so every regex/constant property below is initialized before
    // buildMatchers() runs (the original object did this via all()).
    private val matchers: List<PatternMatcher> by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { buildMatchers(points) }

    private val whitespace = Regex("\\s+")

    /** One concrete surface regex built from one written pattern alternative. */
    private class BuiltRegex(
        val regex: Regex,
        val literalCount: Int,
        val singleParticle: Boolean,
        /** The pattern alternative this regex came from (used by validators). */
        val source: String,
    )

    private class PatternMatcher(
        val point: GrammarPoint,
        val variants: List<BuiltRegex>,
        val literalCount: Int,
        val isParticle: Boolean,
    )

    private class Hit(
        val matcher: PatternMatcher,
        val literalCount: Int,
        val start: Int,
        val end: Int,
    )

    /**
     * Grammar points whose pattern appears in [text], most specific first.
     * (Former GrammarDatabase.matchSentence, unchanged apart from taking the
     * points/matchers through the constructor.)
     */
    fun matchSentence(text: String, max: Int = 6): List<GrammarPoint> {
        if (text.isBlank()) return emptyList()
        val sentence = whitespace.replace(text, " ").trim()
        if (sentence.isEmpty()) return emptyList()
        val hits = ArrayList<Hit>()
        for (m in matchers) {
            // Bare particles are left to the Grammar guide: matching one
            // character anywhere would fire inside unrelated words.
            if (m.isParticle) continue
            var best: MatchResult? = null
            var bestLiteral = 0
            for (variant in m.variants) {
                val found = variant.regex.findAll(sentence).firstOrNull { match ->
                    !insideParenthetical(sentence, match.range.first, match.range.last + 1) &&
                        isValidMatch(m.point.id, variant.source, sentence, match.range.first, match.range.last + 1)
                } ?: continue
                if (best == null || found.range.first < best.range.first ||
                    (found.range.first == best.range.first && found.range.last > best.range.last)
                ) {
                    best = found
                    bestLiteral = variant.literalCount
                }
            }
            if (best != null) hits.add(Hit(m, bestLiteral, best.range.first, best.range.last + 1))
        }
        if (hits.isEmpty()) return emptyList()
        hits.sortWith(
            compareByDescending<Hit> { it.literalCount }
                .thenByDescending { it.end - it.start }
                .thenByDescending { it.matcher.point.pattern.length }
                .thenBy { levelRank(it.matcher.point.level) }
        )
        val out = ArrayList<GrammarPoint>(max)
        val acceptedRanges = ArrayList<IntRange>(max)
        for (hit in hits) {
            val range = hit.start until hit.end
            if (acceptedRanges.any { range.first <= it.last && it.first <= range.last }) continue
            acceptedRanges.add(range)
            out.add(hit.matcher.point)
            if (out.size >= max) break
        }
        return out
    }


    /**
     * True when [start, end) lies strictly inside a balanced full-width
     * （…） or ASCII (…) parenthetical, such as a reading gloss (天皇（てんのう）).
     * The native engine applies the same filter.
     */
    private fun insideParenthetical(sentence: String, start: Int, end: Int): Boolean {
        if (start >= end || end > sentence.length) return false
        var depth = 0
        var i = 0
        while (i < start) {
            when (sentence[i]) {
                '（', '(' -> { depth++; if (depth == 1) { /* track below */ } }
                '）', ')' -> if (depth > 0) depth--
            }
            i++
        }
        if (depth <= 0) return false
        var j = start
        while (j < sentence.length && j < end + 1) {
            when (sentence[j]) {
                '（', '(' -> depth++
                '）', ')' -> { depth--; if (depth <= 0) return j + 1 >= end }
            }
            j++
        }
        return false
    }

    // ── Pattern-to-regex matching ───────────────────────────────────────

    private fun buildMatchers(points: List<GrammarPoint>): List<PatternMatcher> {
        val out = ArrayList<PatternMatcher>(points.size)
        for (p in points) {
            // Match the written pattern only. Kana readings (e.g. 〜さい（に）)
            // would match inside unrelated words such as ください.
            val variants = ArrayList<String>()
            for (alt in splitAlternatives(p.pattern)) {
                variants.add(alt)
                variants.addAll(politeVariants(alt))
            }
            val builtAlternatives = ArrayList<BuiltRegex>()
            if (p.id != "o-kudasai-honorific") {
                for (variant in variants) {
                    buildRegex(variant)?.let { builtAlternatives.add(it) }
                }
            }
            builtAlternatives.addAll(contextualVariants(p.id))
            if (builtAlternatives.isEmpty()) continue
            val maxLiteral = builtAlternatives.maxOf { it.literalCount }
            // In a multi-form entry such as "〜くて / 〜で", a bare particle
            // alternative must not fire on every で in a sentence.
            val kept = builtAlternatives.filter { it.literalCount > 1 || (it.singleParticle && maxLiteral <= 1) }
            if (kept.isEmpty()) continue
            val distinct = ArrayList<BuiltRegex>()
            val seenSources = HashSet<String>()
            for (b in kept) {
                if (seenSources.add(b.regex.pattern)) distinct.add(b)
            }
            val bestLiteral = distinct.maxOf { it.literalCount }
            val onlyParticle = distinct.all { it.singleParticle }
            out.add(PatternMatcher(p, distinct, bestLiteral, onlyParticle))
        }
        return out
    }

    /**
     * A few grammar points have patterns that are too short or too abstract to
     * compile literally (〜ば, 〜方, 〜的, 〜おう/〜よう). These contextual
     * regexes add the reliable surfaces only: verb e-stem + ば, verb stem + 方,
     * suffix 的 + ending, and godan volitional o-row + う.
     */
    private fun contextualVariants(id: String): List<BuiltRegex> = when (id) {
        "ba" -> listOf(
            BuiltRegex(Regex("[けせてねべめれげ]ば"), 2, false, CONTEXT_BA),
        )
        "kata" -> listOf(
            BuiltRegex(Regex("[いきぎしじちぢにひびぴみりえけげせぜてでねべめれ]方"), 2, false, "context:kata"),
        )
        "teki" -> listOf(
            BuiltRegex(Regex("的(?:な|に|の|だ|で|です|じゃ)"), 2, false, "context:teki"),
        )
        "ou-you" -> listOf(
            BuiltRegex(Regex("[おこごそとどのぼもろ]う"), 2, false, CONTEXT_OU),
        )
        "o-kudasai-honorific" -> listOf(
            BuiltRegex(Regex("[おご][^\\s、。をがにはでとも]{1,8}ください"), 4, false, "context:o-kudasai"),
        )
        "o-negau" -> listOf(
            BuiltRegex(Regex("[おご][^\\s、。をがにはでとも]{1,8}願(?:います|う|った|って|え)"), 4, false, "context:o-negau"),
        )
        else -> emptyList()
    }

    /** Top-level `/` alternatives; slashes inside qualifier parentheses stay literal. */
    private fun splitAlternatives(pattern: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var depth = 0
        for (c in pattern) {
            when (c) {
                '(', '（' -> { depth++; sb.append(c) }
                ')', '）' -> { if (depth > 0) depth--; sb.append(c) }
                '/' -> if (depth == 0) {
                    val part = sb.toString().trim()
                    if (part.isNotEmpty()) out.add(part)
                    sb.setLength(0)
                } else {
                    sb.append(c)
                }
                else -> sb.append(c)
            }
        }
        val tail = sb.toString().trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out
    }

    /**
     * Common polite, past, negative and contracted forms for dictionary-form
     * pattern endings, so a pattern such as 〜ことができる also matches
     * ことができます and 〜てしまう matches ちゃった in real text.
     */
    private val politeEndings: List<Pair<String, List<String>>> = listOf(
        "ざるを得ない" to listOf(
            "ざるを得なかった", "ざるを得ません", "ざるを得ませんでした", "ざるを得なく", "ざるを得ず", "ざるを得ない",
        ),
        "ずにはいられない" to listOf(
            "ずにはいられなかった", "ずにはいられません", "ないではいられない", "ないではいられなかった", "ないではいられません",
        ),
        "ずにはすまない" to listOf("ずにはすまなかった", "ずにはすみません", "ないではすまなかった"),
        "ずにはおかない" to listOf("ずにはおかなかった", "ずにはおきません", "ないではおかなかった"),
        "ことができる" to listOf("ことができます", "ことができた", "ことができました", "ことができない", "ことができません", "ことができなかった"),
        "たことがある" to listOf(
            "たことがあります", "たことがあった", "たことがありません", "たことがありませんでした",
            "たことがない", "たことがなく", "たことがなくて", "たことがあって", "たことがあり",
            "たことがあれば", "たことがあろう",
        ),
        "かもしれない" to listOf("かもしれません", "かもしれなかった", "かもしれないです"),
        "なければならない" to listOf(
            "なければなりません", "なければならなかった", "なければいけない", "なければいけません", "なければいけなかった",
            "なきゃいけない", "なきゃいけません", "なきゃいけなかった", "なきゃならない", "なきゃだめ",
            "なけりゃいけない", "なけりゃならない", "なけりゃだめ", "なきゃ",
            "なくちゃいけない", "なくちゃいけません", "なくちゃいけなかった", "なくちゃならない", "なくちゃだめ",
            "ねばならない", "ねばなりません", "ねばならなかった", "ねばならぬ",
            "なければ", "なけりゃ",
        ),
        "なくてはいけない" to listOf(
            "なくてはいけません", "なくてはいけなかった", "なくてはならない", "なくてはなりません", "なくてはならなかった", "なくては",
        ),
        "ている" to listOf(
            "ています", "ていた", "ていました", "ていない", "ていません", "ていなかった",
            "ていて", "ていれば", "ていよう", "ていましたら", "ており", "ております", "ておって", "ておった",
            "てる", "てた", "てて", "てます", "てました", "てない", "てなかった", "てなくて", "てれば", "てりゃ",
            "でいて", "でいれば", "でいよう", "でいましたら", "でおり", "でおります", "でおって", "でおった",
            "でる", "でた", "でて", "でます", "でました", "でない", "でなかった", "でなくて", "でれば", "でりゃ",
        ),
        "ていない" to listOf(
            "てない", "てなかった", "ていなかった", "ていません", "ていませんでした", "てなくて",
            "でない", "でなかった", "でいなかった", "でいません", "でいませんでした", "でなくて",
        ),
        "てはいけない" to listOf(
            "てはいけません", "てはいけなかった", "ではいけない", "ではいけません",
            "ちゃいけない", "ちゃいけません", "じゃいけない", "じゃいけません", "ちゃだめ", "じゃだめ",
        ),
        "てしまう" to listOf(
            "てしまった", "てしまいます", "てしまいました", "てしまいません", "てしまわない", "てしまおう",
            "でしまった", "でしまいます", "でしまいました", "でしまわない", "でしまおう",
            "ちゃう", "ちゃった", "ちゃって", "ちゃいます", "ちゃいました", "ちゃおう", "ちゃえ", "ちゃわない",
            "じゃう", "じゃった", "じゃって", "じゃいます", "じゃいました", "じゃおう", "じゃえ",
            "ちまう", "ちまった", "ちまって", "ちまおう", "じまう", "じまった", "じまって", "じまおう",
        ),
        "ておく" to listOf(
            "ておきます", "ておいた", "ておきました", "ておいて", "ておかない", "ておこう",
            "でおきます", "でおいた", "でおいて", "でおかない",
            "とく", "といた", "といて", "ときます", "ときました", "とこう", "とけ",
            "どく", "どいた", "どいて", "どきます", "どきました", "どこう", "どけ",
        ),
        "てみる" to listOf(
            "てみます", "てみた", "てみました", "てみて", "てみない", "てみなかった", "てみよう", "てみれば",
            "てみたい", "てみたかった", "てみたく", "てみたくて", "てみたくない", "てみたくなかった",
            "てみろ", "てみなさい", "てみたいです", "てみましょう",
            "でみます", "でみた", "でみました", "でみて", "でみない", "でみなかった", "でみよう",
            "でみたい", "でみたかった", "でみたく", "でみたくない",
        ),
        "てくる" to listOf(
            "てきます", "てきた", "てきました", "てきて", "てこない", "てこなかった", "てこよう", "てくれば",
            "できました", "できた", "できて",
        ),
        "ていく" to listOf(
            "ていきます", "ていった", "ていきました", "ていって", "ていかない", "ていこう", "ていけば",
            "てく", "てった", "てって", "てかない", "てこう",
            "でく", "でった", "でって", "でかない", "でこう",
        ),
        "てある" to listOf("てあります", "てあった", "てあって"),
        "てあげる" to listOf("てあげます", "てあげた", "てあげました", "てあげて", "てあげない", "てあげよう"),
        "てくれる" to listOf(
            "てくれます", "てくれた", "てくれました", "てくれて", "てくれない", "てくれなかった",
            "てくれません", "てくれませんでした", "てくれれば", "てくれよう", "てくれ",
        ),
        "てもらう" to listOf(
            "てもらいます", "てもらった", "てもらいました", "てもらって", "てもらえない", "てもらえなかった",
            "てもらえません", "てもらえます", "てもらえますか", "てもらえませんか", "てもらえれば",
            "てもらおう", "てもらいたい", "てもらいたかった", "てもらって",
        ),
        "てくださる" to listOf(
            "てくださいます", "てくださった", "てくださいました", "てくださって", "てくださらない",
            "てくださらなかった", "てくだされば",
        ),
        "ていただく" to listOf(
            "ていただきます", "ていただいた", "ていただきました", "ていただいて", "ていただけない",
            "ていただけなかった", "ていただけません", "ていただけます", "ていただけますか",
            "ていただけませんか", "ていただければ", "ていただきたい", "ていただきたかった",
        ),
        "たい" to listOf(
            "たく", "たくて", "たくない", "たくなかった", "たかった", "たくねえ", "たくねぇ",
            "たくありません", "たかったです", "たくないです", "たくなさそう",
        ),
        "べきではない" to listOf(
            "べきではなかった", "べきじゃない", "べきじゃなかった", "べきではありません", "べきではありませんでした",
        ),
        "すぎる" to listOf(
            "すぎます", "すぎた", "すぎました", "すぎて", "すぎない", "すぎなかった", "すぎません",
            "すぎませんでした", "すぎれば", "すぎよう", "すぎろ",
        ),
        "そうだ" to listOf("そうです", "そうだった", "そうでした", "そうな", "そうに", "そうで"),
        "ようだ" to listOf("ようです", "ようだった", "ようでした", "ようで"),
        "みたい" to listOf("みたいだ", "みたいです", "みたいな", "みたいに", "みたいだった", "みたいでした"),
        "らしい" to listOf("らしいです", "らしかった", "らしく", "らしくて"),
        "はずだ" to listOf("はずです", "はずだった", "はずでした", "はずで"),
        "つもり" to listOf("つもりだ", "つもりです", "つもりだった", "つもりでした", "つもりで"),
        "ことにする" to listOf(
            "ことにします", "ことにした", "ことにしました", "ことにして", "ことにしよう",
            "ことにしない", "ことにしなかった", "ことにすれば", "ことにしておく",
        ),
        "ことになる" to listOf(
            "ことになります", "ことになりました", "ことになった", "ことになって", "ことになろう",
            "ことになれば", "ことにならない", "ことにならなかった",
        ),
        "ようになる" to listOf(
            "ようになります", "ようになりました", "ようになった", "ようになって", "ようになろう",
            "ようになれば", "ようにならない", "ようにならなかった",
        ),
        "ようにする" to listOf(
            "ようにします", "ようにしました", "ようにした", "ようにして", "ようにしよう",
            "ようにしない", "ようにしなかった", "ようにすれば",
        ),
        "に違いない" to listOf("に違いなかった", "に違いありません", "に違いありませんでした"),
        "わけにはいかない" to listOf("わけにはいきません", "わけにはいかなかった", "わけにはいきませんでした"),
        "なくてもいい" to listOf("なくてもいいです", "なくてもよかった", "なくてもいいんだ"),
        "てもいい" to listOf("てもいいです", "てもよかった", "てもいいですか", "てもいいんだ", "でもいい", "でもよかった", "でもいいですか"),
        "てはいられない" to listOf("てはいられなかった", "てはいられません", "てはいられなくて"),
        "てやまない" to listOf("てやまなかった", "てやまぬ", "てやみません"),
        "てからというもの" to listOf("てからというものは"),
        "てもかまわない" to listOf("てもかまいません", "てもかまわなかった", "でもかまわない", "でもかまいません"),
        "てもさしつかえない" to listOf("てもさしつかえありません", "でもさしつかえない", "でもさしつかえありません"),
        "ほうがいい" to listOf("ほうがいいです", "ほうがよかった", "ほうがいいでしょう", "ほうがいいかも"),
        "ばよかった" to listOf("ばよかったです", "ばよかったのに"),
        "たらどう" to listOf("たらどうですか", "たらどうでしょう", "たらどうか"),
        "さもないと" to listOf("さもなくば", "さもなければ"),
        "ともすれば" to listOf("ともすると"),
        "べからず" to listOf("べからぬ", "べからざる"),
        "でできる" to listOf("でできます", "でできている", "でできています", "でできた", "でできていた", "でできない", "でできません"),
        "から作る" to listOf("から作ります", "から作られる", "から作られた", "から作って", "から作った", "から作りました"),
        "必要がある" to listOf("必要があります", "必要がありました", "必要があった", "必要がない", "必要がありません", "必要もない"),
        "と聞いた" to listOf("と聞きます", "と聞きました", "と聞いて", "と聞いていた"),
        "に気がつく" to listOf("に気がついた", "に気がついて", "に気がつきます", "に気がつきました", "に気がつかない", "に気がつかなかった"),
        "羽目になる" to listOf("羽目になった", "羽目になって", "羽目になります", "羽目になりました", "羽目にならない"),
        "を控えて" to listOf("を控えた", "を控えている", "を控えていて"),
        "に忍びない" to listOf("に忍びなかった", "に忍びなくて", "に忍びません"),
        "込む" to listOf("込んだ", "込んで", "込みます", "込みました", "込んでいる", "込んでいた", "込まない"),
        "と言われている" to listOf("と言われていた", "と言われています", "と言われており"),
    )

    private val trailingQualifier = Regex("[（(][^）)]*[）)]\\s*$")

    private fun politeVariants(alt: String): List<String> {
        val out = ArrayList<String>()
        val core = alt.replace(trailingQualifier, "")
        for ((ending, replacements) in politeEndings) {
            if (ending.isNotEmpty() && core.endsWith(ending)) {
                val prefix = core.removeSuffix(ending)
                for (replacement in replacements) out.add(prefix + replacement)
            }
        }
        return out
    }

    private val singleParticles = setOf("は", "が", "を", "に", "で", "と", "も", "の", "へ", "や", "か", "ね", "よ")

    private fun buildRegex(raw: String): BuiltRegex? {
        // Remove spaces between Japanese characters; keep none in the pattern.
        val alt = raw.replace(" ", "").replace("　", "")
        if (alt.isEmpty()) return null
        val sb = StringBuilder()
        val plain = StringBuilder()
        var literal = 0
        var i = 0
        var sawSlot = false
        var afterSlot = false
        var wroteAny = false
        while (i < alt.length) {
            val c = alt[i]
            when {
                c == '〜' || c == '～' || c == '~' -> {
                    // A leading slot names the variable part BEFORE the pattern
                    // (〜すぎる); the pattern itself is what follows. Anchoring
                    // the regex at the pattern keeps its match range tight, so
                    // several patterns in one long sentence do not all appear
                    // to overlap from index zero. Internal slots stay lazy.
                    if (i > 0) sb.append(".*?")
                    sawSlot = true
                    afterSlot = true
                    i++
                }
                c == '(' || c == '（' -> {
                    val close = if (c == '(') ')' else '）'
                    val end = alt.indexOf(close, i + 1)
                    if (end < 0) {
                        i++
                        continue
                    }
                    val content = alt.substring(i + 1, end)
                    if (content.any { isJapanese(it) }) {
                        val optional = Regex.escape(content)
                        sb.append("(?:").append(optional).append(")?")
                        literal += content.count { isJapaneseLiteral(it) }
                        wroteAny = true
                    }
                    // ASCII-only parentheses are English usage hints: drop them.
                    afterSlot = false
                    i = end + 1
                }
                c == ' ' || c == '　' -> i++
                else -> {
                    val rest = alt.substring(i)
                    val voiceableTa = c == 'た' && !rest.startsWith("たい") &&
                        !rest.startsWith("たく") && !rest.startsWith("たが") &&
                        !rest.startsWith("たび") && !rest.startsWith("ため")
                    if (afterSlot && (c == 'て' || voiceableTa)) {
                        val voiced = if (c == 'て') 'で' else 'だ'
                        sb.append("(?:").append(c).append('|').append(voiced).append(')')
                    } else {
                        sb.append(Regex.escape(c.toString()))
                    }
                    plain.append(c)
                    if (isJapaneseLiteral(c)) literal++
                    wroteAny = true
                    afterSlot = false
                    i++
                }
            }
        }
        if (!wroteAny) return null
        val regex = runCatching { Regex(sb.toString()) }.getOrNull() ?: return null
        // A bare particle such as 〜は or 〜が（subject） is allowed only when
        // the whole mandatory pattern is one of the true particles.
        val singleParticle = sawSlot && plain.length == 1 && plain.toString() in singleParticles
        if (literal <= 1 && !singleParticle) return null
        return BuiltRegex(regex, literal, singleParticle, raw)
    }

    // ── Context validators: precision guards for ambiguous short endings ───

    private val CONTEXT_BA = "context:ba"
    private val CONTEXT_OU = "context:ou"

    private val O_ROW = "おこごそとどのぼもろ"
    private val A_ROW = "かがさざただなばまらわ"
    private val I_ROW = "いきぎしじちぢにひびぴみり"
    private val E_ROW = "えけげせぜてでねべぺめれ"
    private val U_ROW = "うくぐすつぬぶむる"
    private val CLAUSE_END = "。、！？!?…」』）)"

    /** Common lexical ichidan verbs ending in える that are not potential forms. */
    private val lexicalEru = listOf(
        "教える", "考える", "答える", "覚える", "変える", "超える", "越える", "燃える", "消える",
        "見える", "聞こえる", "できる", "仕える", "訴える", "支える", "構える", "捕らえる", "堪える",
        "与える", "迎える", "抱える", "増える", "植える", "そなえる", "備える", "こたえる", "おしえる",
        "かんがえる", "おぼえる", "かえる", "こえる", "もえる", "きえる", "みえる", "きこえる",
        "あたえる", "むかえる", "かかえる", "ふまえる", "とらえる", "こらえる",
    )

    private val TE_STEM_PREV = "っんいきぎしじちぢにひびぴみりえけげせぜてでねべめれ"

    /** True when [prev] can be the last kana/kanji of a verb te-form before a contraction. */
    private fun hasTeStemBefore(prev: Char): Boolean =
        prev in TE_STEM_PREV || prev.code in 0x4E00..0x9FFF || prev == '々'

    private fun isVolitionalBoundary(next: Char): Boolean =
        next == '\u0000' || next in CLAUSE_END || next in "とかねよがぜじなっ"

    private fun isVolitionalOEnding(next: Char): Boolean =
        next == '\u0000' || next in CLAUSE_END || next in "とかねよがぜじな"

    private fun isValidMatch(id: String, source: String, sentence: String, start: Int, end: Int): Boolean {
        val matched = sentence.substring(start, end)
        val prev = if (start > 0) sentence[start - 1] else '\u0000'
        val next = if (end < sentence.length) sentence[end] else '\u0000'
        val beforePrev = if (start > 1) sentence[start - 2] else '\u0000'
        val ctx3 = sentence.substring(maxOf(0, start - 2), end)
        val ctx4 = sentence.substring(maxOf(0, start - 4), end)
        val ctxLong = sentence.substring(maxOf(0, start - 24), end)
        val after = sentence.substring(end)
        return when (id) {
            // 〜(よ)う...: when よ is absent the う must follow an o-row kana.
            "you-to-omou", "you-mono-nara", "you-ga-you-to",
            "you-ga-mai-ga-you-to-mai-to", "you-ni-mo-nai", "you-de-wa-nai-ka" -> {
                if (matched.startsWith("う")) prev in O_ROW else true
            }
            "ou-you" -> when {
                source == CONTEXT_OU -> {
                    // Godan volitional o-row + う. だろう / であろう / かろう are not volitional.
                    if (matched.first() == 'ろ') {
                        prev != 'だ' && prev != 'で' && prev != 'か' && isVolitionalOEnding(next)
                    } else {
                        isVolitionalOEnding(next)
                    }
                }
                matched.startsWith("よう") || matched.startsWith("おう") -> isVolitionalBoundary(next)
                else -> true
            }
            "reru-rareru-passive" -> {
                if (matched == "れる") {
                    if (prev !in A_ROW) return false
                    if (ctx4.endsWith("生まれる") || ctx4.endsWith("恵まれる") ||
                        ctx4.endsWith("うまれる") || ctx4.endsWith("めぐまれる")
                    ) return false
                }
                true
            }
            "eru-rareru-potential" -> {
                if (matched == "える" && lexicalEru.any { ctx4.endsWith(it) }) return false
                true
            }
            "seru-saseru" -> {
                if (matched == "せる") {
                    if (prev !in A_ROW) return false
                    if (ctx4.endsWith("合わせる") || ctx4.endsWith("あわせる")) return false
                }
                true
            }
            "garu" -> {
                if (matched == "がる") {
                    val blocked = listOf("上がる", "下がる", "曲がる", "逃がる", "あがる", "さがる", "まがる", "にがる")
                    if (blocked.any { ctx3.endsWith(it) }) return false
                }
                true
            }
            "kana-kashira" -> {
                if (matched == "かな") {
                    val ok = next == '\u0000' || next in CLAUSE_END || next in "とねよっ"
                    if (!ok) return false
                    if (prev == 'な') return false
                } else if (matched == "かしら") {
                    val ok = next == '\u0000' || next in CLAUSE_END || next in "とっ"
                    if (!ok) return false
                }
                true
            }
            "te-aru" -> if (matched.startsWith("であ")) prev == 'ん' else true
            "taru" -> {
                if (matched == "たる") {
                    val blocked = listOf("当たる", "語る", "渡る", "至る", "あたる", "かたる", "わたる", "いたる")
                    if (blocked.any { ctx4.endsWith(it) }) return false
                }
                true
            }
            "tsu-tsu" -> {
                if (!matched.startsWith("つ") || !matched.endsWith("つ") || matched.length > 12) return false
                if (prev !in I_ROW && prev !in E_ROW) return false
                val beforeSecond = if (end >= 2) sentence[end - 2] else '\u0000'
                if (beforeSecond !in I_ROW && beforeSecond !in E_ROW) return false
                if (matched.any { it in "。、！？!? \u3000" }) return false
                true
            }
            "nari" -> {
                if (matched == "なり") {
                    if (next in "たまな") return false
                    if (prev == 'か' || prev == 'に') return false
                }
                true
            }
            "no-koto-nominalizer", "koto-instruction" -> {
                if (matched == "こと" && next in "しなばさ") return false
                true
            }
            "mono-mon" -> when (matched) {
                "もの" -> next != 'す'
                "もん" -> next !in "くど"
                else -> true
            }
            "sae" -> !(matched == "さえ" && (next == 'ぎ' || next == 'ず'))
            "sura" -> !(matched == "すら" && (next == 'す' || next == 'り'))
            "mai" -> {
                if (matched == "まい") {
                    val ok = next == '\u0000' || next in CLAUSE_END || next in "とかねよが"
                    if (!ok) return false
                    val blocked = listOf("しまい", "うまい", "やまい", "じまい")
                    if (blocked.any { ctx4.endsWith(it) }) return false
                }
                true
            }
            "tote" -> !(matched == "とて" && next == 'つ')
            "sou-da-appearance" -> {
                if (matched.startsWith("そう")) {
                    if (prev in U_ROW || prev == 'だ') return false
                    if (prev == 'た' && beforePrev !in I_ROW) return false
                    if (prev == 'い' && beforePrev in I_ROW) return false
                }
                true
            }
            "sou-da-hearsay" -> {
                if (matched.startsWith("そう")) {
                    if (prev.code in 0x4E00..0x9FFF) return false
                    if (prev in "きぎしちにびみり") return false
                    if (prev == 'た' && beforePrev in I_ROW) return false
                    if (prev == 'い' && beforePrev !in I_ROW) return false
                }
                true
            }
            "teki" -> {
                if (matched.startsWith("的") && (prev == '目' || prev == '標')) return false
                true
            }
            "kata-how-to-n5" -> {
                if (matched.startsWith("方")) {
                    if (prev !in I_ROW && prev !in E_ROW) return false
                }
                true
            }
            "wake-ari" -> {
                // 訳あり (with reasons / imperfect goods) must not fire on 申し訳ありません.
                if (matched.startsWith("訳あり") && next == 'ま') return false
                true
            }
            "wa-wa-de" -> {
                if (!matched.startsWith("わ")) return false
                val finalWa = when {
                    matched.endsWith("で") -> end - 2
                    matched.endsWith("わ") -> end - 1
                    else -> return false
                }
                if (finalWa <= start) return false
                if (sentence[finalWa] != 'わ') return false
                if (finalWa - start > 18) return false
                if (prev !in "うくぐすつぬぶむるい") return false
                if (sentence[finalWa - 1] !in "うくぐすつぬぶむるい") return false
                true
            }
            "te-oku" -> {
                if (source.startsWith("〜と") || source.startsWith("〜ど")) {
                    if (matched.startsWith("と") || matched.startsWith("ど")) {
                        return prev == 'っ' || prev == 'ん'
                    }
                }
                when {
                    matched.startsWith("で") -> return prev == 'ん' || prev == 'い'
                    matched.startsWith("て") -> return hasTeStemBefore(prev)
                }
                true
            }
            "te-iku" -> {
                if (matched.startsWith("で")) return prev == 'ん' || prev == 'い'
                if (matched.startsWith("て") && !hasTeStemBefore(prev)) return false
                true
            }
            "te-iru" -> {
                if (matched.startsWith("で")) return prev == 'ん' || prev == 'い'
                if (matched.startsWith("て") && !hasTeStemBefore(prev)) return false
                true
            }
            "te-kuru" -> {
                if (matched.startsWith("で")) return prev == 'ん' || prev == 'い'
                if (matched.startsWith("て") && !hasTeStemBefore(prev)) return false
                true
            }
            "te-miru" -> {
                if (matched.startsWith("で")) return prev == 'ん' || prev == 'い'
                if (matched.startsWith("て") && !hasTeStemBefore(prev)) return false
                true
            }
            "tai" -> {
                val blocked = listOf(
                    "冷たい", "めでたい", "ありがたい", "ねむたい", "眠たい", "いたい", "痛い",
                    "だいたい", "おめでたい", "しつこい", "やぼったい", "もったい",
                )
                if (matched.startsWith("たい") || matched.startsWith("たく") || matched.startsWith("だい")) {
                    if (blocked.any { ctxLong.endsWith(it) }) return false
                    if (ctxLong.endsWith("もったい") && after.startsWith("ない")) return false
                    if (matched.startsWith("たく") && after.startsWith("さん")) return false
                }
                true
            }
            "gatai" -> !(ctxLong.endsWith("ありがたい") || ctxLong.endsWith("ありがたく"))
            "gachi" -> {
                if (after.startsWith("がう") || after.startsWith("く") || after.startsWith("ゃ")) return false
                if (ctxLong.endsWith("おなかがち") || ctxLong.endsWith("ちがち")) return false
                true
            }
            "buri" -> {
                val blocked = listOf("かぶり", "しぶり", "あぶり", "さぶり")
                blocked.none { ctxLong.endsWith(it) }
            }
            "hodo" -> !(after.startsWith("く") || after.startsWith("け"))
            "tara", "tara-ta" -> {
                if (prev == 'く' && matched.startsWith("だら")) return false
                if (ctxLong.endsWith("くだら") || ctxLong.endsWith("くだらない")) return false
                if (ctxLong.endsWith("もったら")) return false
                true
            }
            "ue-ni" -> if (matched == "上") next in "にでの" else true
            "de-mo-suggestion" -> {
                if (matched != "でも") true
                else {
                    val blocked = listOf("何", "誰", "どこ", "いつ", "いくら", "なん", "なに", "どれ", "どちら", "ど")
                    blocked.none { sentence.substring(0, start).endsWith(it) }
                }
            }
            "o-suru" -> {
                if (matched.startsWith("お") && matched.endsWith("する")) {
                    val inner = matched.substring(1, matched.length - 2)
                    if (inner.isEmpty() || inner.length > 8) return false
                    if (inner.any { it in "はがをにでともへやの、。！？!? 　" }) return false
                }
                true
            }
            "mono-dakara-mono-de" -> !(matched.endsWith("もので") && next == 'あ')
            "yori" -> !(matched.startsWith("より") && prev == 'に')
            "shika-nai" -> {
                if (matched.startsWith("しか")) {
                    if (matched.length == 2) next != 'し' && next != 'も'
                    else matched[2] != 'し' && matched[2] != 'も'
                } else true
            }
            "masu" -> !(matched == "ます" && next == 'ま')
            else -> true
        }
    }

    private fun isJapanese(c: Char): Boolean {
        val code = c.code
        return code in 0x3040..0x30FF || code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF ||
            c == '々' || c == '〜' || c == '～'
    }

    private fun isJapaneseLiteral(c: Char): Boolean {
        val code = c.code
        return code in 0x3040..0x30FF || code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF || c == '々'
    }

    private fun levelRank(level: String): Int = LEVELS.indexOf(level).let { if (it < 0) LEVELS.size else it }
}
