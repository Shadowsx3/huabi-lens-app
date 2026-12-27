package com.huabi.lens.dictionary.jiten

import android.content.Context

/**
 * A learner-facing grammar note for one de-conjugated candidate.
 *
 * @property surface the original input text shown to the caller.
 * @property base the de-conjugated base form.
 * @property lines short explanations, in application order from [surface]
 *   toward [base], followed by a word-class line when one is known.
 */
data class JitenGrammarNote(
    val surface: String,
    val base: String,
    val lines: List<String>,
)

/**
 * Turns the de-conjugator's English rule labels and accumulated tags into
 * short grammar explanations. Only forms that actually changed from the input
 * and whose rule chain is recognized produce a note.
 */
object JitenGrammar {

    /** Recognized grammar labels, in the order they are applied. */
    private val DETAIL_EXPLANATIONS: Map<String, String> = mapOf(
        "past" to "past tense",
        "polite" to "polite (ます)",
        "negative" to "negative (ない)",
        "negative polite" to "polite negative (ません)",
        "past polite" to "polite past (ました)",
        "te polite" to "polite te-form (まして)",
        "past negative polite" to "polite past negative (ませんでした)",
        "formal negative" to "formal negative (ありません)",
        "formal negative past" to "formal negative past (ありませんでした)",
        "polite volitional" to "polite volitional (ましょう)",
        "polite (childish)" to "childish polite form (ましゅ)",
        "slurred negative" to "slurred negative (ん)",
        "adverbial negative" to "formal negative ず-form (without doing)",
        "without doing so" to "without doing (ずに)",
        "archaic negative" to "archaic negative (ぬ)",
        "potential" to "potential (can do)",
        "passive" to "passive",
        "passive/potential" to "passive or potential (られる)",
        "causative" to "causative (make/let someone do)",
        "short causative" to "short causative (さす)",
        "conditional" to "conditional (たら/だら: if/when)",
        "formal conditional" to "formal conditional (たらば)",
        "provisional conditional" to "provisional conditional (ば: if)",
        "volitional" to "volitional (let's / I will)",
        "negative volition/conjecture" to "negative volition / conjecture (まい)",
        "imperative" to "imperative (command)",
        "teiru" to "teiru (ている: ongoing action or state)",
        "teru (teiru)" to "contracted teiru (てる)",
        "teoru" to "teoru (ておる: ongoing / humble)",
        "toru (teoru)" to "contracted teoru (とる)",
        "tearu" to "tearu (てある: resulting state)",
        "teiku" to "teiku (ていく: go on / move away)",
        "teku (teiku)" to "contracted teiku (てく)",
        "tekuru" to "tekuru (てくる: come / continue)",
        "for now" to "do in advance / for now (ておく)",
        "toku (for now)" to "contracted ておく (とく)",
        "finish/completely/end up" to "finish / end up (てしまう)",
        "polite request" to "polite request (てください)",
        "do for someone" to "do for someone (て + あげる)",
        "want" to "want to (たい)",
        "too much" to "too much (すぎる)",
        "excess" to "too much (すぎる)",
        "seemingness" to "seems / looks like (そう)",
        "garu" to "shows signs of (がる)",
        "noun form" to "nominalized form (さ)",
        "while" to "while (ながら)",
        "tari" to "listing actions (たり)",
        "kind request" to "polite command (stem + なさい)",
        "casual kind request" to "casual request (stem + な)",
        "topic/condition" to "topic / condition (ては・では)",
        "slang negative" to "casual negative (ない → んない/らんない)",
        "slang negative conditional" to "casual negative conditional (なきゃ → んなきゃ: must / if not)",
        "slurred negative conditional" to "slurred negative conditional (なければ → んなければ)",
        "slurred" to "slurred ん (る → ん)",
        "contracted" to "contracted form (casual shortening)",
        "contracted conditional (te-ireba)" to "contracted conditional (てりゃ = ていれば)",
        "(te form)" to "te-form (connecting form)",
    )

    /** Technical stem labels: shown only when no grammar label above was recognized. */
    private val STEM_EXPLANATIONS: Map<String, String> = mapOf(
        "(infinitive)" to "masu-stem / infinitive",
        "(unstressed infinitive)" to "dictionary form (sound change)",
        "('a' stem)" to "a-stem (negative/passive base)",
        "(izenkei)" to "conditional stem (e-stem)",
        "(mizenkei)" to "negative stem (mizenkei)",
        "(adverbial stem)" to "く-form (adverbial stem)",
        "(ka stem)" to "ka-stem (conditional base)",
        "(ke stem)" to "ke-stem (conditional base)",
        "(stem)" to "stem (without い)",
        "(suru verb noun stem)" to "する verb stem",
    )

    /** Word-class notes derived from the accumulated tags (last class tag wins). */
    private val CLASS_EXPLANATIONS: Map<String, String> = mapOf(
        "v1" to "ichidan verb (-る)",
        "v1-s" to "ichidan verb (variant)",
        "v5k" to "godan verb (ends in く)",
        "v5s" to "godan verb (ends in す)",
        "v5t" to "godan verb (ends in つ)",
        "v5u" to "godan verb (ends in う)",
        "v5r" to "godan verb (ends in る)",
        "v5r-i" to "godan verb (irregular る)",
        "v5g" to "godan verb (ends in ぐ)",
        "v5b" to "godan verb (ends in ぶ)",
        "v5n" to "godan verb (ends in ぬ)",
        "v5m" to "godan verb (ends in む)",
        "v5u-s" to "godan verb (ends in う, sound change)",
        "v5k-s" to "godan verb 行く (irregular te/past)",
        "v5aru" to "godan verb (ある/なる type)",
        "v4r" to "classical godan verb (ends in る)",
        "vk" to "irregular verb くる (来る)",
        "vs-i" to "する verb (する / する-noun)",
        "vs-s" to "する verb (する / する-noun)",
        "vs-c" to "する verb (classical)",
        "vz" to "ずる verb (ずる)",
        "adj-i" to "i-adjective (ends in い)",
        "adj-pn" to "formal adjective form",
        "adj-na" to "na-adjective",
        "exp" to "expression",
        "n" to "noun",
    )

    private val WHITESPACE = Regex("\\s+")
    private val SPACE_BEFORE_PUNCT = Regex("""\s+([,.;:!?)\]])""")
    private val SPACE_AFTER_OPEN = Regex("""([(\[])\s+""")
    private val REPEATED_PUNCT = Regex("([,;:])\\1+")
    private val REPEATED_DOT = Regex("\\.{2,}")
    private val REPEATED_MIDDOT = Regex("(?:\\s*·\\s*){2,}")
    private val EMPTY_PARENS = Regex("\\(\\s*\\)")

    /**
     * One presentation-ready parser line: single-spaced, no stray space
     * before punctuation or after an opening bracket, no doubled punctuation
     * (`..`, `,,`, `::`) and no dangling separator. The wording and its
     * lowercase / parenthetical Japanese pattern stay as written.
     */
    internal fun tidyLine(raw: String): String {
        var s = raw.replace('\u00A0', ' ').replace('\u3000', ' ').trim()
        if (s.isEmpty()) return ""
        s = WHITESPACE.replace(s, " ")
        s = SPACE_BEFORE_PUNCT.replace(s) { it.groupValues[1] }
        s = SPACE_AFTER_OPEN.replace(s) { it.groupValues[1] }
        s = REPEATED_PUNCT.replace(s) { it.groupValues[1] }
        s = REPEATED_DOT.replace(s, ".")
        s = REPEATED_MIDDOT.replace(s, " · ")
        s = EMPTY_PARENS.replace(s, "")
        return s.trim(' ', '·', ',', ';', ':')
    }

    private fun addTidy(target: MutableSet<String>, raw: String) {
        val line = tidyLine(raw)
        if (line.isNotEmpty()) target.add(line)
    }

    /** True for the word-class line added after a candidate's grammar lines. */
    internal fun isWordClassLine(line: String): Boolean = line in CLASS_EXPLANATIONS.values

    // ── Explicit chains for common helpers the finite-state rules miss ─────

    private enum class AuxKind { MIRU, KURERU, KUDASARU, ITADAKU, MORAU, AGERU, YARU, SASHIAGERU }

    private class AuxSplit(val mainTe: String, val kind: AuxKind, val surface: String)

    private val AUX_SURFACES: List<Pair<String, AuxKind>> = buildList {
        fun put(kind: AuxKind, vararg surfaces: String) {
            for (s in surfaces) add(Pair(s, kind))
        }
        put(
            AuxKind.MIRU,
            "みる", "みた", "みます", "みました", "みません", "みませんでした", "みなかった", "みない",
            "みて", "みれば", "みよう", "みろ", "みたい", "みたく", "みたくて", "みたくない",
            "みたかった", "みたくなかった", "みたくねえ",
        )
        put(
            AuxKind.KURERU,
            "くれる", "くれた", "くれます", "くれました", "くれません", "くれませんでした", "くれなかった",
            "くれない", "くれて", "くれれば", "くれよう", "くれろ", "くれ",
        )
        put(
            AuxKind.KUDASARU,
            "くださる", "くださった", "くださいました", "くださいます", "くださいません", "くださいませんでした",
            "くださらなかった", "くださらない", "くださって", "くだされば", "くださらなくて",
        )
        put(
            AuxKind.ITADAKU,
            "いただく", "いただいた", "いただきます", "いただきました", "いただきません", "いただきませんでした",
            "いただけます", "いただけました", "いただけますか", "いただけません", "いただけませんか",
            "いただけませんでした", "いただけない", "いただけなかった", "いただければ", "いただけりゃ",
            "いただけ", "いただこう", "いただきたい", "いただきたかった", "いただきたくない", "いただきたくて",
            "いただいて", "いただきまして",
        )
        put(
            AuxKind.MORAU,
            "もらう", "もらった", "もらいます", "もらいました", "もらいません", "もらいませんでした",
            "もらえます", "もらえました", "もらえますか", "もらえません", "もらえませんか",
            "もらえませんでした", "もらえない", "もらえなかった", "もらえれば", "もらえりゃ", "もらえ",
            "もらおう", "もらいたい", "もらいたかった", "もらいたくない", "もらって", "もらいまして",
        )
        put(
            AuxKind.AGERU,
            "あげる", "あげた", "あげます", "あげました", "あげません", "あげませんでした", "あげなかった",
            "あげない", "あげれば", "あげよう", "あげて", "あげまして", "あげたい", "あげたかった",
        )
        put(
            AuxKind.YARU,
            "やる", "やった", "やります", "やりました", "やりません", "やりませんでした", "やらなかった",
            "やらない", "やれば", "やろう", "やって", "やりまして", "やりたい", "やりたかった",
        )
        put(
            AuxKind.SASHIAGERU,
            "さしあげる", "さしあげた", "さしあげます", "さしあげました", "さしあげて", "さしあげれば", "さしあげよう",
        )
    }.sortedByDescending { it.first.length }

    private const val KANA_I_ROW = "いきぎしじちぢにひびぴみり"
    private const val KANA_U_ROW = "うくぐすつぬぶむる"

    private fun splitTeAux(normalized: String): AuxSplit? {
        for ((surface, kind) in AUX_SURFACES) {
            if (!normalized.endsWith(surface)) continue
            val before = normalized.dropLast(surface.length)
            if (before.length < 2) continue
            val connector = before[before.length - 1]
            if (connector != 'て' && connector != 'で') continue
            return AuxSplit(before, kind, surface)
        }
        return null
    }

    internal data class AuxChain(val mainTe: String, val kindKey: String, val auxSurface: String)

    /**
     * Splits a te-form + giving/receiving/trying helper such as 食べてみたい
     * or 読ませてもらった into its main te-form, helper kind and helper form.
     * Used by the Grammar tab's step builder.
     */
    internal fun splitAuxChain(surface: String): AuxChain? {
        val split = splitTeAux(surface) ?: return null
        return AuxChain(split.mainTe, split.kind.name.lowercase(), split.surface)
    }

    private fun auxSemantic(kind: AuxKind): String = when (kind) {
        AuxKind.MIRU -> "try doing (てみる)"
        AuxKind.KURERU -> "do for me (てくれる)"
        AuxKind.KUDASARU -> "kindly do for me (てくださる, honorific)"
        AuxKind.ITADAKU -> "have someone do for me (ていただく, humble)"
        AuxKind.MORAU -> "receive favor (てもらう)"
        AuxKind.AGERU -> "do for someone (て + あげる)"
        AuxKind.YARU -> "do for someone (て + やる)"
        AuxKind.SASHIAGERU -> "do for someone (て + さしあげる, humble)"
    }

    private fun auxTailLines(surface: String): List<String> {
        val out = ArrayList<String>()
        if (surface.startsWith("いただけ") || surface.startsWith("もらえ")) {
            val rest = if (surface.startsWith("いただけ")) {
                surface.removePrefix("いただけ")
            } else {
                surface.removePrefix("もらえ")
            }
            when (rest) {
                "ませんでした" -> {
                    out.add("polite past negative (ませんでした)")
                    out.add("potential (can do)")
                }
                "ませんか", "ません" -> {
                    out.add("polite negative (ません)")
                    out.add("potential (can do)")
                }
                "ました" -> {
                    out.add("polite past (ました)")
                    out.add("potential (can do)")
                }
                "ます", "ますか" -> {
                    out.add("polite (ます)")
                    out.add("potential (can do)")
                }
                "なかった" -> {
                    out.add("past tense")
                    out.add("negative (ない)")
                    out.add("potential (can do)")
                }
                "ない" -> {
                    out.add("negative (ない)")
                    out.add("potential (can do)")
                }
                "た" -> {
                    out.add("past tense")
                    out.add("potential (can do)")
                }
                "て" -> {
                    out.add("te-form (connecting form)")
                    out.add("potential (can do)")
                }
                "れば", "りゃ" -> {
                    out.add("provisional conditional (ば: if)")
                    out.add("potential (can do)")
                }
                else -> out.add("potential (can do)")
            }
            return out
        }
        when {
            surface.endsWith("ませんでした") -> out.add("polite past negative (ませんでした)")
            surface.endsWith("ませんか") || surface.endsWith("ません") -> out.add("polite negative (ません)")
            surface.endsWith("ました") -> out.add("polite past (ました)")
            surface.endsWith("ますか") || surface.endsWith("ます") -> out.add("polite (ます)")
            surface.endsWith("たくなかった") -> {
                out.add("past tense")
                out.add("negative (ない)")
                out.add("want to (たい)")
            }
            surface.endsWith("たかった") -> {
                out.add("past tense")
                out.add("want to (たい)")
            }
            surface.endsWith("たくない") || surface.endsWith("たくねえ") || surface.endsWith("たくねぇ") -> {
                out.add("negative (ない)")
                out.add("want to (たい)")
            }
            surface.endsWith("たくて") -> {
                out.add("te-form (connecting form)")
                out.add("want to (たい)")
            }
            surface.endsWith("たく") || surface.endsWith("たい") -> out.add("want to (たい)")
            surface.endsWith("なかった") -> {
                out.add("past tense")
                out.add("negative (ない)")
            }
            surface.endsWith("ない") -> out.add("negative (ない)")
            surface.endsWith("た") || surface.endsWith("だ") -> out.add("past tense")
            surface.endsWith("て") || surface.endsWith("で") -> out.add("te-form (connecting form)")
            surface.endsWith("れば") || surface.endsWith("りゃ") -> out.add("provisional conditional (ば: if)")
            surface.endsWith("たら") -> out.add("conditional (たら/だら: if/when)")
            surface.endsWith("ましょう") || surface.endsWith("よう") || surface.endsWith("おう") ->
                out.add("volitional (let's / I will)")
        }
        return out
    }

    /** True when [mainTe] is the regular te-form of [base] (食べる → 食べて). */
    private fun matchesTeForm(base: String, mainTe: String): Boolean {
        val b = base.trim()
        if (b.isEmpty()) return false
        if (b.endsWith("する")) return mainTe == b.dropLast(2) + "して"
        if (b.endsWith("来る")) return mainTe == b.dropLast(2) + "来て"
        if (b.length < 2) return false
        val last = b.last()
        val stem = b.dropLast(1)
        return when (last) {
            'う', 'つ' -> mainTe == stem + "って"
            'る' -> mainTe == stem + "って" || mainTe == stem + "て"
            'く' -> mainTe == stem + "いて" || ((b.endsWith("行く") || b == "いく") && mainTe == stem + "って")
            'ぐ' -> mainTe == stem + "いで"
            'す' -> mainTe == stem + "して"
            'ぬ', 'ぶ', 'む' -> mainTe == stem + "んで"
            else -> false
        }
    }

    /** True when [mainTe] is the causative te-form of [base] (読む → 読ませて). */
    private fun matchesCausativeTe(base: String, mainTe: String): Boolean {
        val b = base.trim()
        if (b.isEmpty()) return false
        if (b.endsWith("する")) return mainTe == b.dropLast(2) + "させて"
        if (b.endsWith("来る")) return mainTe == b.dropLast(2) + "来させて"
        if (b.length < 2) return false
        val last = b.last()
        val stem = b.dropLast(1)
        if (last == 'る' && mainTe == stem + "させて") return true
        val a = when (last) {
            'う' -> 'わ'
            'く' -> 'か'
            'ぐ' -> 'が'
            'す' -> 'さ'
            'つ' -> 'た'
            'ぬ' -> 'な'
            'ぶ' -> 'ば'
            'む' -> 'ま'
            'る' -> 'ら'
            else -> null
        }
        return a != null && mainTe == stem + a + "せて"
    }

    private fun givingReceivingNote(
        original: String,
        normalized: String,
        preferredBase: String?,
        deconjugator: JitenDeconjugator,
    ): JitenGrammarNote? {
        val split = splitTeAux(normalized) ?: return null
        val mainNotes = explain(split.mainTe, deconjugator)
        val main = mainNotes.firstOrNull { note ->
            (preferredBase == null || note.base == preferredBase) &&
                note.lines.isNotEmpty() &&
                (matchesTeForm(note.base, split.mainTe) || matchesCausativeTe(note.base, split.mainTe))
        } ?: return null
        val lines = ArrayList<String>()
        fun add(raw: String) {
            val line = tidyLine(raw)
            if (line.isNotEmpty() && line !in lines) lines.add(line)
        }
        for (line in auxTailLines(split.surface)) add(line)
        add(auxSemantic(split.kind))
        add("te-form (connecting form)")
        for (line in main.lines) add(line)
        return JitenGrammarNote(original, main.base, lines)
    }

    private val obligationSuffixes = listOf(
        "なくてはいけませんでした", "なくてはいけません", "なくてはいけなかった", "なくてはいけない",
        "なくてはなりませんでした", "なくてはなりません", "なくてはならなかった", "なくてはならない", "なくては",
        "なくちゃいけません", "なくちゃいけなかった", "なくちゃいけない", "なくちゃならない", "なくちゃだめ", "なくちゃ",
        "なければいけません", "なければいけなかった", "なければいけない", "なければなりません", "なければならなかった",
        "なければならない", "なければならぬ", "なければ",
        "なきゃいけません", "なきゃいけなかった", "なきゃいけない", "なきゃならない", "なきゃだめ", "なきゃ",
        "なけりゃいけない", "なけりゃならない", "なけりゃだめ", "なけりゃ",
        "ないといけません", "ないといけなかった", "ないといけない", "ないといけないです", "ないとだめ", "ないと",
        "ねばなりません", "ねばならなかった", "ねばならない", "ねばならぬ", "ねばいけない", "ねば",
    )

    /** True when [negativeForm] is the plain negative of [base] (食べる → 食べない). */
    private fun matchesNegativeForm(base: String, negativeForm: String): Boolean {
        val b = base.trim()
        if (b.isEmpty()) return false
        if (b == "ある" || b == "ない") return negativeForm == "ない"
        if (b.endsWith("する")) return negativeForm == b.dropLast(2) + "しない"
        if (b.endsWith("来る")) return negativeForm == b.dropLast(2) + "来ない"
        if (b == "くる") return negativeForm == "こない"
        if (b.length < 2) return false
        val last = b.last()
        val stem = b.dropLast(1)
        return when (last) {
            'う' -> negativeForm == stem + "わない"
            'く' -> negativeForm == stem + "かない"
            'ぐ' -> negativeForm == stem + "がない"
            'す' -> negativeForm == stem + "さない"
            'つ' -> negativeForm == stem + "たない"
            'ぬ' -> negativeForm == stem + "なない"
            'ぶ' -> negativeForm == stem + "ばない"
            'む' -> negativeForm == stem + "まない"
            'る' -> negativeForm == stem + "ない" || negativeForm == stem + "らない"
            else -> false
        }
    }

    private fun obligationNote(
        original: String,
        normalized: String,
        preferredBase: String?,
        deconjugator: JitenDeconjugator,
    ): JitenGrammarNote? {
        for (suffix in obligationSuffixes) {
            if (!normalized.endsWith(suffix)) continue
            val prefix = normalized.dropLast(suffix.length)
            if (prefix.isEmpty()) continue
            // Slurred forms such as 行かんなきゃ keep the engine's own note.
            if (prefix.endsWith("ん")) continue
            val negativeForm = when (prefix) {
                "せ" -> "しない"
                "こ" -> "こない"
                else -> prefix + "ない"
            }
            val negNotes = explain(negativeForm, deconjugator)
            val neg = negNotes.filter { note ->
                (preferredBase == null || note.base == preferredBase) &&
                    note.lines.isNotEmpty() &&
                    matchesNegativeForm(note.base, negativeForm)
            }.minByOrNull { it.base.length } ?: continue
            val obligationLine = when (suffix) {
                "ないと" -> "must / have to (ないと = ないといけない; can also mean if not)"
                "なきゃ", "なくちゃ", "なけりゃ", "なくては", "なければ", "ねば" ->
                    "must / have to (short for なければならない / なくてはいけない)"
                else -> "must / have to (obligation: なければならない / なくてはいけない)"
            }
            val lines = ArrayList<String>()
            fun add(raw: String) {
                val line = tidyLine(raw)
                if (line.isNotEmpty() && line !in lines) lines.add(line)
            }
            add(obligationLine)
            for (line in neg.lines) add(line)
            return JitenGrammarNote(original, neg.base, lines)
        }
        return null
    }

    private fun iiNote(
        original: String,
        normalized: String,
        preferredBase: String?,
    ): JitenGrammarNote? {
        if (!normalized.contains("よ")) return null
        val tails = listOf(
            "よくなかった", "よくありませんでした", "よくない", "よくて", "よかった", "よければ", "よさそう",
            "よすぎる", "よく",
        )
        val iiPrefixes = listOf(
            "かっこ", "格好", "恰好", "きもち", "気持ち", "あたま", "頭", "かんじ", "感じ", "センス",
            "ちょうし", "調子", "つごう", "都合", "きげん", "機嫌", "ぐあい", "具合", "からだ", "体",
        )
        for (tail in tails) {
            if (!normalized.endsWith(tail)) continue
            val prefix = normalized.dropLast(tail.length)
            val base = prefix + "いい"
            val altBase = prefix + "よい"
            if (preferredBase != null) {
                if (preferredBase != base && preferredBase != altBase) return null
            } else if (prefix.isNotEmpty() && iiPrefixes.none { prefix.endsWith(it) }) {
                return null
            }
            val lines = ArrayList<String>()
            fun add(raw: String) {
                val line = tidyLine(raw)
                if (line.isNotEmpty() && line !in lines) lines.add(line)
            }
            for (line in auxTailLines(tail)) add(line)
            if (tail == "よく") add("adverbial く-form (well)")
            if (tail == "よさそう") add("seems / looks like (そう)")
            add("irregular i-adjective いい (よ- stem before endings)")
            add("i-adjective (ends in い)")
            val noteBase = if (preferredBase == altBase) altBase else base
            return JitenGrammarNote(original, noteBase, lines)
        }
        return null
    }

    private fun isHearsaySouStem(stem: String): Boolean {
        val prev = stem.last()
        val beforePrev = if (stem.length >= 2) stem[stem.length - 2] else '\u0000'
        return when {
            prev in KANA_U_ROW -> true
            prev == 'だ' -> true
            prev == 'た' -> beforePrev !in KANA_I_ROW && !stem.endsWith("ありがた")
            prev == 'い' -> beforePrev in KANA_I_ROW
            else -> false
        }
    }

    private fun souTailLines(tail: String): List<String> = when (tail) {
        "だ" -> emptyList()
        "です" -> listOf("polite copula (です)")
        "だった" -> listOf("past tense")
        "でした" -> listOf("polite past (でした)")
        "で" -> listOf("te-form (connecting form)")
        "な" -> listOf("attributive な (before a noun)")
        "に" -> listOf("adverbial に (before a verb)")
        "じゃない", "ではない" -> listOf("negative (ない)", "copula negative (じゃない / ではない)")
        "じゃなかった", "ではなかった" ->
            listOf("past tense", "negative (ない)", "copula negative (じゃない / ではない)")
        "じゃありません", "ではありません" ->
            listOf("polite negative (ません)", "copula negative (じゃない / ではない)")
        "じゃありませんでした", "ではありませんでした" ->
            listOf("polite past negative (ませんでした)", "copula negative (じゃない / ではない)")
        else -> emptyList()
    }

    /** True when [stem] can be the pre-そう form of [base] (降る → 降り, 静か → 静か). */
    private fun souStemMatches(base: String, stem: String): Boolean {
        val b = base.trim()
        if (b.isEmpty()) return false
        if (b == stem) return true
        if (b.length < 2) return false
        val last = b.last()
        val head = b.dropLast(1)
        val iRow = when (last) {
            'う' -> 'い'
            'く' -> 'き'
            'ぐ' -> 'ぎ'
            'す' -> 'し'
            'つ' -> 'ち'
            'ぬ' -> 'に'
            'ぶ' -> 'び'
            'む' -> 'み'
            'る' -> 'り'
            else -> null
        }
        return (last == 'る' && stem == head) || (iRow != null && stem == head + iRow)
    }

    private fun souNote(
        original: String,
        normalized: String,
        preferredBase: String?,
        deconjugator: JitenDeconjugator,
    ): JitenGrammarNote? {
        val tails = listOf(
            "じゃありませんでした", "ではありませんでした", "じゃなかった", "ではなかった",
            "じゃありません", "ではありません", "じゃない", "ではない", "でした", "だった", "です", "だ", "な", "に", "で",
        )
        for (tail in tails) {
            val suffix = "そう" + tail
            if (!normalized.endsWith(suffix)) continue
            val stem = normalized.dropLast(suffix.length)
            if (stem.isEmpty()) continue
            val hearsay = isHearsaySouStem(stem)
            val lines = ArrayList<String>()
            fun add(raw: String) {
                val line = tidyLine(raw)
                if (line.isNotEmpty() && line !in lines) lines.add(line)
            }
            if (hearsay) {
                val plainNotes = explain(stem, deconjugator)
                val plain = if (preferredBase != null) {
                    plainNotes.firstOrNull { it.base == preferredBase }
                } else {
                    plainNotes.firstOrNull { it.base != stem && it.lines.isNotEmpty() }
                }
                val base: String
                val copulaStem = stem.endsWith("だ") &&
                    ((preferredBase != null && stem.dropLast(1) == preferredBase) ||
                        (preferredBase == null && stem.length > 1))
                if (copulaStem && preferredBase != null) {
                    base = preferredBase
                    add("copula だ (is)")
                } else if (plain != null) {
                    base = plain.base
                    for (line in plain.lines) add(line)
                } else if (preferredBase != null) {
                    if (stem == preferredBase) {
                        base = stem
                    } else {
                        continue
                    }
                } else if (stem.endsWith("だ")) {
                    base = stem.dropLast(1)
                    add("copula だ (is)")
                } else {
                    base = stem
                }
                add("hearsay (そうだ: I heard that)")
                for (line in souTailLines(tail)) add(line)
                return JitenGrammarNote(original, base, lines)
            }
            val combined = stem + "そう"
            val mainNotes = explain(combined, deconjugator)
            val main = if (preferredBase != null) {
                mainNotes.firstOrNull { it.base == preferredBase && it.lines.isNotEmpty() }
            } else {
                mainNotes.firstOrNull { it.base.endsWith("い") && it.base.dropLast(1) == stem && it.lines.isNotEmpty() }
                    ?: mainNotes.firstOrNull { souStemMatches(it.base, stem) && it.lines.isNotEmpty() }
            } ?: continue
            for (line in souTailLines(tail)) add(line)
            add("seems / looks like (そう)")
            for (line in main.lines) add(line)
            return JitenGrammarNote(original, main.base, lines)
        }
        return null
    }

    private fun resolveClassicalBase(
        stem: String,
        preferredBase: String?,
        deconjugator: JitenDeconjugator,
        dictionaryStem: Boolean,
    ): Pair<String, List<String>>? {
        if (stem.isEmpty()) return null
        fun dictionaryFormOf(raw: String): String = when (raw) {
            "す" -> "する"
            "来" -> "来る"
            "くる" -> "くる"
            else -> raw
        }
        fun negativeStemInfo(inner: String): Pair<String, List<String>>? {
            if (inner == "あら") {
                val lines = listOf(
                    "classical negative (ざる = not)",
                    "negative (ない)",
                    "godan verb (ある)",
                )
                val base = "ある"
                if (preferredBase != null && preferredBase != base) return null
                return base to lines
            }
            val negForm = if (inner == "せ") "しない" else inner + "ない"
            val notes = explain(negForm, deconjugator)
            val picked = if (preferredBase != null) {
                notes.firstOrNull { it.base == preferredBase }
            } else {
                notes.firstOrNull { it.base != negForm && it.lines.isNotEmpty() }
            } ?: return null
            return picked.base to (listOf("classical negative (ざる = not)") + picked.lines)
        }
        if (stem.endsWith("ざる")) {
            negativeStemInfo(stem.dropLast(2))?.let { return it }
            if (preferredBase != null) return null
        }
        if (dictionaryStem) {
            // べし / べき / べく / べからず / まじ attach to the dictionary form,
            // so the stem is already the base (す → する, 来 → 来る).
            val base = dictionaryFormOf(stem)
            if (preferredBase != null && preferredBase != base) return null
            val lines = when (base.last()) {
                'う', 'く', 'ぐ', 'す', 'つ', 'ぬ', 'ぶ', 'む', 'る' -> listOf("verb (dictionary form)")
                else -> emptyList()
            }
            return base to lines
        }
        if (preferredBase != null) {
            if (stem == preferredBase) return preferredBase to emptyList()
            val notes = explain(stem, deconjugator)
            notes.firstOrNull { it.base == preferredBase && it.base != stem }?.let { return it.base to it.lines }
            return null
        }
        val notes = explain(stem, deconjugator)
        val best = notes.firstOrNull { it.base != stem && it.lines.isNotEmpty() }
        if (best != null) return best.base to best.lines
        return stem to emptyList()
    }

    private fun classicalNote(
        original: String,
        normalized: String,
        preferredBase: String?,
        deconjugator: JitenDeconjugator,
    ): JitenGrammarNote? {
        // Classical negative past: ざりき / ざりけり (未然形 + ざり + き/けり).
        for (pastSuffix in listOf("ざりけり", "ざりき")) {
            if (!normalized.endsWith(pastSuffix)) continue
            val stem = normalized.dropLast(pastSuffix.length)
            if (stem.isEmpty()) continue
            val resolved = resolveClassicalBase(stem + "ざる", preferredBase, deconjugator, dictionaryStem = true) ?: continue
            val lines = ArrayList<String>()
            lines.add(if (pastSuffix == "ざりけり") "classical past / evidential (けり)" else "classical past (き)")
            for (line in resolved.second) if (line !in lines) lines.add(line)
            return JitenGrammarNote(original, resolved.first, lines)
        }
        val endings = listOf(
            "べからざる", "べからず", "べからぬ", "べければ", "べけれ", "べから", "べく", "べし", "べき",
            "まじき", "まじく", "まじけれ", "まじ", "たりけり", "たりき", "けり",
        )
        for (ending in endings) {
            if (!normalized.endsWith(ending)) continue
            val stem = normalized.dropLast(ending.length)
            if (stem.isEmpty()) continue
            if (ending == "まじ" || ending.startsWith("まじ")) {
                val validStem = stem == "する" || stem == "す" || stem == "来" ||
                    stem.last() in KANA_U_ROW
                if (!validStem) continue
            }
            val dictionaryStem = ending != "けり" && ending != "たりけり" && ending != "たりき"
            val resolved = resolveClassicalBase(stem, preferredBase, deconjugator, dictionaryStem) ?: continue
            val lines = ArrayList<String>()
            fun add(raw: String) {
                val line = tidyLine(raw)
                if (line.isNotEmpty() && line !in lines) lines.add(line)
            }
            when (ending) {
                "べからざる", "べからず", "べからぬ" -> {
                    add("classical prohibition (べからず = must not / cannot)")
                    add("classical obligation / strong conjecture (べし)")
                }
                "べければ", "べけれ" -> add("classical obligation / strong conjecture (べし, conditional べければ)")
                "べから" -> add("classical obligation / strong conjecture (べし, 未然形 べから)")
                "べく" -> add("classical purpose / obligation (べく = in order to / should)")
                "べし" -> add("classical obligation / strong conjecture (べし = should / must / surely)")
                "べき" -> add("classical obligation / strong conjecture (べし, attributive べき)")
                "まじき", "まじく", "まじけれ", "まじ" -> add("classical negative conjecture (まじ = would not / should not)")
                "たりけり", "たりき" -> {
                    add(if (ending == "たりけり") "classical past / evidential (けり)" else "classical past (き)")
                    add("classical perfect / state (たり)")
                }
                "けり" -> add("classical past / evidential (けり)")
            }
            for (line in resolved.second) add(line)
            return JitenGrammarNote(original, resolved.first, lines)
        }
        return null
    }

    @JvmStatic
    fun explain(text: String, context: Context): List<JitenGrammarNote> =
        explain(text, JitenDeconjugator.instance(context))

    /**
     * Grammar notes restricted to chains whose base is [base] (the
     * dictionary form the lookup resolved the selection under), with
     * explicit handling for common auxiliary and copula chains the raw
     * finite-state rules do not assemble into the base: てみる, てもらう,
     * ないで, だった / じゃなかった.
     */
    @JvmStatic
    fun explainFor(text: String, base: String, context: Context): List<JitenGrammarNote> =
        explainFor(text, base, JitenDeconjugator.instance(context))

    fun explainFor(text: String, base: String, deconjugator: JitenDeconjugator): List<JitenGrammarNote> {
        val cleanBase = base.trim()
        if (cleanBase.isEmpty()) return explain(text, deconjugator)
        auxiliaryNote(text, cleanBase, deconjugator)?.let { return listOf(it) }
        return explain(text, deconjugator).filter { it.base == cleanBase }
    }

    private fun auxiliaryNote(text: String, base: String, deconjugator: JitenDeconjugator): JitenGrammarNote? {
        val n = katakanaToHiragana(text)
        givingReceivingNote(text, n, base, deconjugator)?.let { return it }
        obligationNote(text, n, base, deconjugator)?.let { return it }
        souNote(text, n, base, deconjugator)?.let { return it }
        iiNote(text, n, base)?.let { return it }
        fun baseLinesOf(surface: String): List<String>? =
            explain(surface, deconjugator).filter { it.base == base }
                .minByOrNull { it.lines.size }?.lines
        val suffixes = listOf("たい", "たかった", "たく", "た", "て", "る", "ます", "ました", "ない", "なかった")
        // て + みる / で + みる (try doing)
        for (tail in suffixes) {
            val marker = "み" + tail
            if (!n.endsWith("て" + marker) && !n.endsWith("で" + marker)) continue
            val connector = n[n.length - marker.length - 1]
            val mainSurface = n.substring(0, n.length - marker.length - 1) + connector
            val mainLines = baseLinesOf(mainSurface) ?: continue
            val aux = ArrayList<String>()
            if (tail == "た" || tail == "たかった" || tail == "なかった") aux.add("past tense")
            if (tail == "たい" || tail == "たかった" || tail == "たく") aux.add("want to (たい)")
            if (tail == "ない" || tail == "なかった") aux.add("negative (ない)")
            if (tail == "ます" || tail == "ました") aux.add("polite (ます)")
            aux.add("try doing (てみる)")
            val lines = aux + mainLines
            return JitenGrammarNote(text, base, lines.distinct())
        }
        // て + もらう (have someone do / receive the favor)
        for (tail in listOf("った", "う", "います", "いました", "いたい", "える", "えない")) {
            val marker = "もら" + tail
            if (!n.endsWith("て" + marker) && !n.endsWith("で" + marker)) continue
            val connector = n[n.length - marker.length - 1]
            val stem = n.substring(0, n.length - marker.length - 1)
            val mainSurface = stem + "る"
            val mainLines = baseLinesOf(mainSurface) ?: continue
            val aux = ArrayList<String>()
            if (tail == "った" || tail == "いました") aux.add("past tense")
            if (tail == "います" || tail == "いました" || tail == "いたい") aux.add("polite (ます)")
            if (tail == "いたい") aux.add("want to (たい)")
            if (tail == "える" || tail == "えない") aux.add("potential (can do)")
            if (tail == "えない") aux.add("negative (ない)")
            aux.add("receive favor (てもらう)")
            aux.add("te-form (connecting form)")
            return JitenGrammarNote(text, base, (aux + mainLines).distinct())
        }
        // Negative te-form / request: 忘れないで (please don't forget)
        if (n.endsWith("ないで") || n.endsWith("ないでね") || n.endsWith("ないでください")) {
            val negSurface = n.removeSuffix("ください").removeSuffix("ね").removeSuffix("ないで") + "ない"
            val negLines = baseLinesOf(negSurface) ?: emptyList()
            val aux = listOf("negative request (ないで: please don't / without doing)") + negLines
            return JitenGrammarNote(text, base, aux.distinct())
        }
        // Copula chains: 静かだった, 有名じゃなかった, 学生でした
        val copulaTail = listOf("じゃなかった", "じゃありませんでした", "ではなかった", "だった", "でした", "じゃない", "ではない", "じゃありません", "ではないです")
        for (tail in copulaTail) {
            if (!n.endsWith(tail)) continue
            val stem = n.removeSuffix(tail)
            if (stem.isEmpty()) continue
            if (base != stem && base != stem + "だ") continue
            val lines = ArrayList<String>()
            if (tail.contains("なかった") || tail.contains("でした") || tail == "だった" || tail.contains("ありませんでした") || tail == "ではありません") {
                lines.add("past tense")
            }
            if (tail.contains("じゃ") || tail.contains("では")) {
                lines.add("copula negative (じゃない / ではない: is not)")
                lines.add("copula だ (is)")
            } else if (tail == "でした" || tail == "じゃありません" || tail == "ではありません") {
                lines.add("copula だ (is)")
            } else {
                lines.add("copula だ (is)")
            }
            return JitenGrammarNote(text, base, lines.distinct())
        }
        return null
    }

    /**
     * De-conjugates [text] and returns recognized explanations, best chain
     * first. Katakana input is normalized to hiragana before rule matching;
     * [JitenGrammarNote.surface] keeps the original text.
     */
    fun explain(text: String, deconjugator: JitenDeconjugator): List<JitenGrammarNote> {
        if (text.isBlank()) return emptyList()
        val normalized = katakanaToHiragana(text)
        // The dictionary rules have no ない-stem + すぎる rule (なさすぎる),
        // so build that very common chain explicitly: 面白くなさすぎた →
        // past → too much → negative → i-adjective (base 面白い).
        nasaSugiNote(text, normalized, deconjugator)?.let { return listOf(it) }
        val explicit = ArrayList<JitenGrammarNote>()
        givingReceivingNote(text, normalized, null, deconjugator)?.let { explicit.add(it) }
        if (explicit.isEmpty()) obligationNote(text, normalized, null, deconjugator)?.let { explicit.add(it) }
        if (explicit.isEmpty()) souNote(text, normalized, null, deconjugator)?.let { explicit.add(it) }
        if (explicit.isEmpty()) iiNote(text, normalized, null)?.let { explicit.add(it) }
        if (explicit.isEmpty()) classicalNote(text, normalized, null, deconjugator)?.let { explicit.add(it) }
        val forms = deconjugator.deconjugate(normalized)

        val scored = ArrayList<ScoredNote>()
        val seen = HashSet<String>()
        for (form in forms) {
            if (form.text == text || form.text == normalized) continue
            if (form.process.isEmpty()) continue

            val primary = LinkedHashSet<String>()
            val stems = LinkedHashSet<String>()
            for (detail in form.process) {
                DETAIL_EXPLANATIONS[detail]?.let { addTidy(primary, it) }
                STEM_EXPLANATIONS[detail]?.let { addTidy(stems, it) }
            }

            val lines = ArrayList<String>()
            lines.addAll(if (primary.isNotEmpty()) primary else stems)
            classExplanation(form.tags)?.let { raw ->
                val classLine = tidyLine(raw)
                if (classLine.isNotEmpty() && lines.none { it == classLine }) lines.add(classLine)
            }
            if (lines.isEmpty()) continue

            val key = form.text + "\u0000" + lines.joinToString("\u0001")
            if (!seen.add(key)) continue

            var score = minOf(primary.size, 3) * 100
            if (looksLikeDictionaryForm(form.text, form.tags)) score += 150
            // Shorter derivations and shorter base forms are usually the real answer.
            score -= form.process.size + form.text.length * 2
            scored.add(ScoredNote(score, JitenGrammarNote(surface = text, base = form.text, lines = lines)))
        }

        // Stable sort: equally plausible chains keep the de-conjugator's BFS order.
        scored.sortByDescending { it.score }
        if (explicit.isEmpty()) return scored.map { it.note }
        val out = ArrayList<JitenGrammarNote>(explicit.size + scored.size)
        for (note in explicit) out.add(note)
        for (scoredNote in scored) {
            val note = scoredNote.note
            if (out.any { it.base == note.base && it.lines == note.lines }) continue
            out.add(note)
        }
        return out
    }

    private data class ScoredNote(val score: Int, val note: JitenGrammarNote)

    private fun nasaSugiNote(
        originalText: String,
        normalized: String,
        deconjugator: JitenDeconjugator,
    ): JitenGrammarNote? {
        val marker = listOf("なさすぎ", "なさ過ぎ")
            .firstOrNull { normalized.contains(it) } ?: return null
        val at = normalized.indexOf(marker)
        if (at <= 0) return null
        val prefix = normalized.substring(0, at)
        val tail = normalized.substring(at + marker.length)
        val negNotes = explain(prefix + "ない", deconjugator)
        val best = negNotes.firstOrNull() ?: return null
        val tailLines: List<String> = when (tail) {
            "", "る" -> emptyList()
            "た" -> listOf("past tense")
            "て", "で" -> listOf("te-form (connecting form)")
            "ます" -> listOf("polite (ます)")
            "ました" -> listOf("polite past (ました)")
            "ません" -> listOf("polite negative (ません)")
            "ない" -> listOf("negative (ない)")
            "れば" -> listOf("provisional conditional (ば: if)")
            "たら" -> listOf("conditional (たら/だら: if/when)")
            else -> emptyList()
        }
        val tooMuch = "too much (すぎる)"
        val lines = ArrayList<String>()
        for (line in tailLines + tooMuch + best.lines) {
            if (line !in lines) lines.add(line)
        }
        return JitenGrammarNote(surface = originalText, base = best.base, lines = lines)
    }

    private fun classExplanation(tags: List<String>): String? {
        for (tag in tags.asReversed()) {
            CLASS_EXPLANATIONS[tag]?.let { return it }
        }
        return null
    }

    /** Ranking heuristic: the base must end the way its word class (or a dictionary word) does. */
    private fun looksLikeDictionaryForm(base: String, tags: List<String>): Boolean {
        if (base.isEmpty()) return false
        val classTag = tags.asReversed().firstOrNull { it in CLASS_EXPLANATIONS }
            ?: return base.last() in "うくぐすつぬぶむる"
        return when (classTag) {
            "adj-i", "adj-pn" -> base.endsWith("い")
            "v1", "v1-s", "v5r", "v5r-i", "v5aru", "v4r", "vz" -> base.endsWith("る")
            "v5k", "v5k-s" -> base.endsWith("く")
            "v5g" -> base.endsWith("ぐ")
            "v5s" -> base.endsWith("す")
            "v5t" -> base.endsWith("つ")
            "v5u", "v5u-s" -> base.endsWith("う")
            "v5b" -> base.endsWith("ぶ")
            "v5n" -> base.endsWith("ぬ")
            "v5m" -> base.endsWith("む")
            "vk" -> base.endsWith("くる") || base.endsWith("来る") || base.endsWith("來る")
            "vs-i", "vs-s", "vs-c" -> base.endsWith("する")
            else -> false
        }
    }
}

/** Top-level alias for [JitenGrammar.explain]. */
fun explain(text: String, context: Context): List<JitenGrammarNote> = JitenGrammar.explain(text, context)
