package com.huabi.lens.ui

import android.content.Context
import com.huabi.lens.R
import com.huabi.lens.dictionary.jiten.JitenDeconjugator
import com.huabi.lens.dictionary.jiten.JitenGrammar
import com.huabi.lens.grammar.GrammarDatabase
import com.huabi.lens.grammar.GrammarPoint
import com.huabi.lens.language.InflectionTag

/** One learner-facing step in a Japanese word's agglutination (building) chain. */
internal data class ConjStep(
    val title: String,
    /** The resulting form on this step (script style matches the surface). */
    val form: String = "",
    /** Kana reading of [form] when the form carries kanji. */
    val reading: String = "",
    val note: String,
    /** Grammar pattern this step uses ("〜たい"), for a tappable rule card. */
    val pattern: String? = null,
)

internal data class ConjBreakdown(
    val base: String,
    val baseReading: String,
    val surface: String,
    val wordClass: String?,
    val steps: List<ConjStep>,
)

/**
 * Builds a plain-language, step-by-step conjugation breakdown for a Japanese
 * word, in the spirit of Cure Dolly / Bunpro explanations: what the dictionary
 * form is, what class it belongs to, and how each ending is attached.
 *
 * Common chains students meet constantly get exact intermediate forms (the
 * 〜たい family including negative / past / casual たくねえ, 〜なさすぎる,
 * 〜すぎる). Anything else falls back to the parser's rules rendered as
 * separate vertical steps (never as a confusing inline arrow chain).
 */
internal object ConjugationSteps {

    private val GODAN_STEM = mapOf(
        'う' to 'い', 'く' to 'き', 'ぐ' to 'ぎ', 'す' to 'し', 'つ' to 'ち',
        'ぬ' to 'に', 'ぶ' to 'び', 'む' to 'み', 'る' to 'り',
    )

    private fun kataToHira(s: String): String = buildString(s.length) {
        for (c in s) append(if (c in 'ァ'..'ヶ') (c.code - 0x60).toChar() else c)
    }

    private fun verbStems(base: String, reading: String, classLabel: String?): Pair<String, String>? {
        val b = base.trim()
        val r = reading.trim().ifEmpty { b }
        if (b.isEmpty() || r.isEmpty()) return null
        val a = kataToHira(r)
        val huge = classLabel?.lowercase().orEmpty()
        val ichidan = huge.contains("ichidan") || huge.contains("v1") || huge.contains("一段")
        val suruIrregular = huge.contains("する") || huge.contains("vs-") || b.endsWith("する") || a.endsWith("する")
        val kuruIrregular = huge.contains("くる") || huge.contains("来る") || huge.contains("vk") || b.endsWith("来る") || a.endsWith("くる")
        if (suruIrregular && (b.endsWith("する") || a.endsWith("する"))) {
            return b.dropLast(2) + "し" to a.dropLast(2) + "し"
        }
        if (kuruIrregular && (b.endsWith("来る") || a.endsWith("くる"))) {
            return b.dropLast(2) + "来" to a.dropLast(2) + "き"
        }
        if (ichidan) return b.dropLast(1) to a.dropLast(1)
        val bk = b.last()
        val ak = a.last()
        val bStem = bk in GODAN_STEM
        val aStem = ak in GODAN_STEM
        return when {
            bStem && aStem -> b.dropLast(1) + GODAN_STEM.getValue(bk) to
                a.dropLast(1) + GODAN_STEM.getValue(ak)
            aStem -> {
                val stemKana = a.dropLast(1) + GODAN_STEM.getValue(ak)
                // base is kana itself (e.g. つかまる): kanji stem is the same kana stem.
                if (b.all { it in 'ぁ'..'ん' || it in 'ァ'..'ヶ' }) stemKana to stemKana else b to stemKana
            }
            else -> null
        }
    }

    private val GODAN_A_STEM = mapOf(
        'う' to 'わ', 'く' to 'か', 'ぐ' to 'が', 'す' to 'さ', 'つ' to 'た',
        'ぬ' to 'な', 'ぶ' to 'ば', 'む' to 'ま', 'る' to 'ら',
    )

    private fun isKanaOnly(form: String): Boolean =
        form.isNotEmpty() && form.all { it in 'ぁ'..'ん' || it in 'ァ'..'ヶ' || it == 'ー' }

    private fun readOrEmpty(form: String, kana: String): String =
        if (isKanaOnly(form)) "" else kana

    /** Plain negative of a verb: 行く → 行かない / いく → いかない. */
    private fun negativeOf(base: String, reading: String, classLabel: String?): Pair<String, String>? {
        val b = base.trim()
        val r = kataToHira(reading.trim().ifEmpty { b })
        if (b.isEmpty() || r.isEmpty()) return null
        if (b == "ある" || r == "ある") return "ない" to "ない"
        val lc = classLabel?.lowercase().orEmpty()
        if ((lc.contains("する") || lc.contains("vs-") || b.endsWith("する") || r.endsWith("する")) &&
            b.endsWith("する") && r.endsWith("する")
        ) {
            return (b.dropLast(2) + "しない") to (r.dropLast(2) + "しない")
        }
        if ((lc.contains("くる") || lc.contains("来る") || lc.contains("vk") || b.endsWith("来る") || r.endsWith("くる")) &&
            b.endsWith("来る") && r.endsWith("くる")
        ) {
            return (b.dropLast(2) + "来ない") to (r.dropLast(2) + "こない")
        }
        val ichidan = lc.contains("ichidan") || lc.contains("v1") || lc.contains("一段")
        if (ichidan) return (b.dropLast(1) + "ない") to (r.dropLast(1) + "ない")
        val godan = lc.contains("godan") || lc.contains("v5") || lc.contains("五段")
        val rk = r.last()
        if (!godan && rk == 'る') return null
        val aKana = GODAN_A_STEM[rk] ?: return null
        val kana = r.dropLast(1) + aKana + "ない"
        val bk = b.last()
        val kanji = when {
            bk in GODAN_A_STEM -> b.dropLast(1) + GODAN_A_STEM.getValue(bk) + "ない"
            isKanaOnly(b) -> kana
            else -> return null
        }
        return kanji to kana
    }

    /** Verb te-form: 行く → 行って / いって, 食べる → 食べて / たべて. */
    private fun teFormOf(base: String, reading: String, classLabel: String?): Pair<String, String>? {
        val b = base.trim()
        val r = kataToHira(reading.trim().ifEmpty { b })
        if (b.isEmpty() || r.isEmpty()) return null
        val lc = classLabel?.lowercase().orEmpty()
        if ((lc.contains("する") || lc.contains("vs-") || b.endsWith("する") || r.endsWith("する")) &&
            b.endsWith("する") && r.endsWith("する")
        ) {
            return (b.dropLast(2) + "して") to (r.dropLast(2) + "して")
        }
        if ((lc.contains("くる") || lc.contains("来る") || lc.contains("vk") || b.endsWith("来る") || r.endsWith("くる")) &&
            b.endsWith("来る") && r.endsWith("くる")
        ) {
            return (b.dropLast(2) + "来て") to (r.dropLast(2) + "きて")
        }
        val ichidan = lc.contains("ichidan") || lc.contains("v1") || lc.contains("一段")
        if (ichidan) return (b.dropLast(1) + "て") to (r.dropLast(1) + "て")
        val rk = r.last()
        if (rk !in "うくぐすつぬぶむる") return null
        val ending = when (rk) {
            'う', 'つ', 'る' -> "って"
            'く' -> if (r.endsWith("いく") || b.endsWith("行く")) "って" else "いて"
            'ぐ' -> "いで"
            'す' -> "して"
            'ぬ', 'ぶ', 'む' -> "んで"
            else -> return null
        }
        return (b.dropLast(1) + ending) to (r.dropLast(1) + ending)
    }

    private data class AuxMeta(val dict: String, val label: String, val meaning: String, val pattern: String?)

    private fun auxMeta(kindKey: String): AuxMeta? = when (kindKey) {
        "miru" -> AuxMeta("みる", "みる", "try doing", "〜てみる")
        "kureru" -> AuxMeta("くれる", "くれる", "do for me", "〜てくれる")
        "kudasaru" -> AuxMeta("くださる", "くださる", "kindly do for me (honorific)", "〜てくださる / 〜ていただく")
        "itadaku" -> AuxMeta("いただく", "いただく", "have someone do for me (humble)", "〜てくださる / 〜ていただく")
        "morau" -> AuxMeta("もらう", "もらう", "receive the favor", "〜てもらう")
        "ageru" -> AuxMeta("あげる", "あげる", "do for someone", "〜てあげる")
        "yaru" -> AuxMeta("やる", "やる", "do for someone (casual or rough)", null)
        "sashiageru" -> AuxMeta("さしあげる", "さしあげる", "do for someone (humble)", null)
        else -> null
    }

    private fun auxTailStep(auxSurface: String, dict: String): Triple<String, String, String?>? {
        if (auxSurface == dict) return null
        if (dict == "みる" && auxSurface.startsWith("みた") && auxSurface != "みた") {
            return Triple(
                "Attach 〜たい (want to)",
                "たい attaches to the み-stem: みる → みたい = want to try doing. It conjugates like an i-adjective.",
                "〜たい",
            )
        }
        return when {
            auxSurface.endsWith("ましょう") -> Triple(
                "Polite volitional", "ましょう = let's ... (polite invitation or suggestion).", "〜ましょう",
            )
            auxSurface.endsWith("ました") -> Triple(
                "Polite past", "ました is the polite past of ます: the helper action is already done.", "〜ました",
            )
            auxSurface.endsWith("ますか") || auxSurface.endsWith("ます") -> Triple(
                "Polite form", "ます raises the helper verb to the neutral です・ます register.", "〜ます",
            )
            auxSurface.endsWith("ません") -> Triple(
                "Polite negative", "ません is the polite negative of ます.", "〜ません",
            )
            auxSurface.endsWith("なかった") -> Triple(
                "Past negative", "なかった is the plain past negative: it did not happen.", "〜なかった",
            )
            auxSurface.endsWith("ない") -> Triple(
                "Negative", "ない makes the helper verb negative.", "〜ない",
            )
            auxSurface.endsWith("た") || auxSurface.endsWith("だ") -> Triple(
                "Past tense", "The helper verb is in its past form: the favor or attempt is viewed as completed.", "〜た",
            )
            auxSurface.endsWith("て") || auxSurface.endsWith("で") -> Triple(
                "て-form of the helper", "The helper itself is in the て-form, linking it to what follows.", "〜て",
            )
            auxSurface.endsWith("れば") || auxSurface.endsWith("りゃ") -> Triple(
                "Conditional ば", "れば is the ば conditional of the helper: if someone does ...", "〜ば",
            )
            auxSurface.endsWith("よう") || auxSurface.endsWith("おう") -> Triple(
                "Volitional", "The helper is volitional: let's do ... / I will do ...", "〜よう",
            )
            auxSurface.endsWith("くれ") || auxSurface.endsWith("ろ") || auxSurface.endsWith("え") -> Triple(
                "Casual request / imperative", "A direct imperative form of the helper. It can sound rough; in polite speech use てください or てもらえますか.", "〜ろ",
            )
            else -> null
        }
    }

    /**
     * て-form + giving/receiving/trying helper: 食べてくれた, 行ってみたい,
     * 教えていただけますか. Intermediate forms keep the main verb's kanji and
     * reading, and the helper steps are plain-language titles.
     */
    private fun buildAuxChain(
        surface: String,
        base: String,
        reading: String,
        classLabel: String?,
    ): List<ConjStep>? {
        val chain = runCatching { JitenGrammar.splitAuxChain(surface) }.getOrNull() ?: return null
        val meta = auxMeta(chain.kindKey) ?: return null
        val te = teFormOf(base, reading, classLabel) ?: return null
        val teKanji = te.first
        val teKana = te.second
        if (chain.mainTe != teKanji && chain.mainTe != teKana) return null
        val steps = ArrayList<ConjStep>()
        fun add(title: String, form: String, kana: String, note: String, pattern: String?) {
            steps += ConjStep(title, form, readOrEmpty(form, kana), note, pattern)
        }
        add(
            "Make the て-form", teKanji, teKana,
            "The て-form connects the main verb to the helping verb that follows.", "〜て",
        )
        add(
            "Attach ${meta.label} (${meta.meaning})", teKanji + meta.dict, teKana + meta.dict,
            "て-form + ${meta.label} = ${meta.meaning}.", meta.pattern,
        )
        val auxSurface = chain.auxSurface
        if (auxSurface != meta.dict) {
            val potential = when {
                chain.kindKey == "itadaku" && auxSurface.startsWith("いただけ") -> "いただける"
                chain.kindKey == "morau" && auxSurface.startsWith("もらえ") -> "もらえる"
                else -> null
            }
            if (potential != null) {
                add(
                    "Potential (can do)", teKanji + potential, teKana + potential,
                    "The helper takes its potential form: ${meta.dict} → ${potential} (can receive the favor / can have someone do).",
                    "〜える / 〜られる（potential）",
                )
                if (auxSurface != potential) {
                    val title = when {
                        auxSurface.endsWith("ませんでした") -> "Polite past negative"
                        auxSurface.endsWith("ませんか") || auxSurface.endsWith("ません") -> "Polite negative / request"
                        auxSurface.endsWith("ました") -> "Polite past"
                        auxSurface.endsWith("ますか") || auxSurface.endsWith("ます") -> "Polite form"
                        auxSurface.endsWith("たくなかった") || auxSurface.endsWith("たかった") ||
                            auxSurface.endsWith("たくない") || auxSurface.endsWith("たく") ||
                            auxSurface.endsWith("たい") -> "たい-form of the helper"
                        auxSurface.endsWith("ない") || auxSurface.endsWith("なかった") -> "Negative"
                        auxSurface.endsWith("れば") || auxSurface.endsWith("りゃ") -> "Conditional ば"
                        else -> "Conjugate the helper"
                    }
                    val note = when (title) {
                        "Polite past negative" ->
                            "The potential helper takes polite past negative ませんでした: could not receive the favor / could not have someone do it."
                        "Polite negative / request" ->
                            "The potential helper is in its polite negative ません. In a question (ませんか) it asks \"could you ...?\" politely."
                        "Polite past" ->
                            "The potential helper takes polite past ました: could receive the favor (past)."
                        "Polite form" ->
                            "The potential helper takes polite ます; か makes it a request question (\"could you ...?\")."
                        "たい-form of the helper" ->
                            "The potential helper takes たい (want to): もらえる → もらえたい / いただける → いただけたい."
                        "Negative" -> "The potential helper is negative: ない = cannot receive the favor."
                        "Conditional ば" -> "The potential helper takes the ば conditional: れば = if ... can."
                        else -> "The helper is conjugated to \"${auxSurface}\" in the text."
                    }
                    add(title, teKanji + auxSurface, teKana + auxSurface, note, null)
                }
            } else {
                val tail = auxTailStep(auxSurface, meta.dict)
                if (tail != null) {
                    add(tail.first, teKanji + auxSurface, teKana + auxSurface, tail.second, tail.third)
                } else {
                    add(
                        "Conjugate the helper", teKanji + auxSurface, teKana + auxSurface,
                        "The helper appears as \"${auxSurface}\" in the text.", null,
                    )
                }
            }
        }
        if (steps.lastOrNull()?.form != surface) {
            add(
                "Written as in the text", surface, teKana + auxSurface,
                "This is the exact form found in the sentence.", null,
            )
        }
        return steps
    }

    private val OBLIGATION_SUFFIXES = listOf(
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

    /** Obligation chains: 行かなくてはいけない as 行かない → 行かなくては → 行かなくてはいけない. */
    private fun buildObligation(
        surface: String,
        base: String,
        reading: String,
        classLabel: String?,
    ): List<ConjStep>? {
        val suffix = OBLIGATION_SUFFIXES.firstOrNull { surface.endsWith(it) } ?: return null
        val neg = negativeOf(base, reading, classLabel) ?: return null
        if (!neg.first.endsWith("ない") || !neg.second.endsWith("ない")) return null
        val prefKanji = neg.first.dropLast(2)
        val prefKana = neg.second.dropLast(2)
        if (prefKanji.isEmpty()) return null
        val startsKanji = surface.startsWith(prefKanji)
        val startsKana = surface.startsWith(prefKana)
        if (!startsKanji && !startsKana) return null
        val useKana = !startsKanji && startsKana
        val pKanji = if (useKana) prefKana else prefKanji
        val pKana = prefKana
        if (surface.drop(pKanji.length) != suffix) return null
        val pattern = "〜なければならない / 〜なくてはいけない"
        val steps = ArrayList<ConjStep>()
        fun add(title: String, form: String, kana: String, note: String, rule: String?) {
            steps += ConjStep(title, form, readOrEmpty(form, kana), note, rule)
        }
        add(
            "Make it negative", neg.first, neg.second,
            "ない is the plain negative of the verb: \"do not ...\".", "〜ない",
        )
        when {
            suffix.startsWith("なくては") || suffix.startsWith("なくちゃ") -> {
                val head = if (suffix.startsWith("なくちゃ")) "なくちゃ" else "なくては"
                val headTitle = if (head == "なくちゃ") "Add 〜なくちゃ (casual must)" else "Add 〜なくては (if not / must)"
                val headNote = if (head == "なくちゃ") {
                    "Casual contraction of なくては: なくちゃ = must / have to. Keep it for casual talk, manga and games; in polite speech use なくてはいけない."
                } else {
                    "ない → なくては: the て-form なくて plus topic は (\"if not ...\"). With いけない / ならない it means must / have to."
                }
                add(headTitle, pKanji + head, pKana + head, headNote, pattern)
                if (suffix != head) {
                    add(
                        "Add いけない / ならない (must)", surface, pKana + suffix,
                        "なくては + いけない / ならない completes the obligation: must / have to.", pattern,
                    )
                }
            }
            suffix.startsWith("なければ") || suffix.startsWith("なけりゃ") -> {
                val head = if (suffix.startsWith("なけりゃ")) "なけりゃ" else "なければ"
                val headTitle = if (head == "なけりゃ") "Add 〜なけりゃ (casual must)" else "Add 〜なければ (if not)"
                val headNote = if (head == "なけりゃ") {
                    "Casual contraction of なければ. Keep it for casual talk and fiction dialogue."
                } else {
                    "ない → なければ: drop い and add ければ, the ば conditional of ない (\"if not ...\"). With ならない / いけない it means must / have to."
                }
                add(headTitle, pKanji + head, pKana + head, headNote, pattern)
                if (suffix != head) {
                    add(
                        "Add ならない / いけない (must)", surface, pKana + suffix,
                        "なければ + ならない / いけない completes the obligation: must / have to.", pattern,
                    )
                }
            }
            suffix.startsWith("なきゃ") -> {
                add(
                    "Add 〜なきゃ (casual must)", pKanji + "なきゃ", pKana + "なきゃ",
                    "Casual contraction of なければ: なきゃ = must / have to. Keep it for casual speech; in polite speech use なければならない or なくてはいけない.",
                    pattern,
                )
                if (suffix != "なきゃ") {
                    add(
                        "Add いけない / ならない (must)", surface, pKana + suffix,
                        "なきゃ + いけない / ならない completes the obligation: must / have to.", pattern,
                    )
                }
            }
            suffix.startsWith("ねば") -> {
                add(
                    "Add 〜ねば (written must)", pKanji + "ねば", pKana + "ねば",
                    "ねば is a written or classical-style form of なければ. With ならない / いけない it means must / have to.",
                    pattern,
                )
                if (suffix != "ねば") {
                    add(
                        "Add ならない / いけない (must)", surface, pKana + suffix,
                        "ねば + ならない / いけない completes the obligation: must / have to.", pattern,
                    )
                }
            }
            suffix.startsWith("ないと") -> {
                add(
                    "Add ないと / いけない (must)", surface, pKana + suffix,
                    "ない + と + いけない = must. The short form ないと alone also means \"must\" or \"if not\" depending on the sentence.",
                    pattern,
                )
            }
        }
        if (steps.lastOrNull()?.form != surface) {
            add(
                "Written as in the text", surface, pKana + suffix,
                "This is the exact form found in the sentence.", null,
            )
        }
        return steps
    }

    /** いい is irregular: かっこいい → かっこよく / かっこよかった. */
    private fun buildIi(
        surface: String,
        base: String,
        reading: String,
        classLabel: String?,
    ): List<ConjStep>? {
        val b = base.trim()
        if (!b.endsWith("いい")) return null
        val prefix = b.dropLast(2)
        if (!surface.startsWith(prefix)) return null
        val tail = surface.substring(prefix.length)
        val tails = listOf("よくなかった", "よくない", "よくて", "よかった", "よければ", "よさそう", "よすぎる", "よく", "よ")
        val politeTail = if (tail.endsWith("です") && tail.removeSuffix("です") in tails) tail.removeSuffix("です") else null
        val coreTail = politeTail ?: tail
        if (coreTail !in tails) return null
        val r = kataToHira(reading.trim().ifEmpty { b })
        if (!r.endsWith("いい")) return null
        val kanaPrefix = r.dropLast(2)
        val steps = ArrayList<ConjStep>()
        fun add(title: String, form: String, kana: String, note: String, pattern: String?) {
            steps += ConjStep(title, form, readOrEmpty(form, kana), note, pattern)
        }
        add(
            "Change いい to よ", prefix + "よ", kanaPrefix + "よ",
            "いい is irregular: before endings its stem changes to よ (いい → よく / よかった / よくない).", null,
        )
        val info: Triple<String, String, String?> = when (coreTail) {
            "よかった" -> Triple("Past tense", "かった is the past ending of an i-adjective: よかった = was good.", "〜かった")
            "よくない" -> Triple("Negative", "ない makes the i-adjective negative: よくない = is not good.", "〜ない")
            "よくなかった" -> Triple(
                "Past negative", "くなかった is the past negative of an i-adjective: よくなかった = was not good.",
                "〜くない / 〜かった / 〜くなかった",
            )
            "よくて" -> Triple("て-form", "i-adjective て-form: よくて links it to what follows.", "〜くて / 〜で")
            "よければ" -> Triple("Conditional ば", "ければ is the ば conditional of an i-adjective: よければ = if it is good.", "〜ば")
            "よさそう" -> Triple(
                "Attach 〜そう (looks like)", "いい → よさそう = looks good (irregular stem よさ before そう).",
                "〜そうだ（appearance）",
            )
            "よすぎる" -> Triple("Attach 〜すぎる (too much)", "いい → よすぎる = too good.", "〜すぎる")
            "よく" -> Triple("Adverbial く-form", "く turns the i-adjective into an adverb: よく = well / often.", null)
            else -> Triple("Form in the text", "This is a form of the irregular adjective いい.", null)
        }
        add(info.first, prefix + coreTail, kanaPrefix + coreTail, info.second, info.third)
        if (politeTail != null) {
            add("Polite form", prefix + tail, kanaPrefix + tail, "です makes the form polite.", "〜です")
        }
        return steps
    }

    /** Appearance そうだ: 降る → 降りそうだった, おいしい → おいしそうだった. */
    private fun buildSou(
        surface: String,
        base: String,
        reading: String,
        classLabel: String?,
    ): List<ConjStep>? {
        val b = base.trim()
        val r = kataToHira(reading.trim().ifEmpty { b })
        if (b.isEmpty() || r.isEmpty()) return null
        val lc = classLabel?.lowercase().orEmpty()
        val isVerb = lc.contains("verb") || lc.contains("godan") || lc.contains("ichidan") ||
            lc.contains("v5") || lc.contains("v1") || lc.contains("する") || lc.contains("くる") || lc.contains("動詞")
        val isNaAdj = lc.contains("adj-na") || lc.contains("na-adjective") || lc.contains("形容動詞") ||
            lc.contains("名詞") || lc.contains("noun")
        val isIAdj = !isVerb && !isNaAdj && (
            lc.contains("i-adjective") || lc.contains("adj-i") || lc.contains("形容詞") || r.endsWith("い")
            )
        val stemKanji: String
        val stemKana: String
        val stemNote: String
        when {
            isVerb -> {
                val stems = verbStems(base, reading, classLabel) ?: return null
                stemKanji = stems.first
                stemKana = stems.second
                stemNote = "Verbs use their stem before そう: 降る → 降りそう, 食べる → 食べそう."
            }
            isIAdj -> {
                if (!b.endsWith("い") || !r.endsWith("い")) return null
                if (b.endsWith("いい") && r.endsWith("いい")) {
                    // いい / かっこいい is irregular before そう: the stem is
                    // よさ, not い (いい → よさそう, かっこいい → かっこよさそう).
                    stemKanji = b.dropLast(2) + "よさ"
                    stemKana = r.dropLast(2) + "よさ"
                    stemNote = "いい is irregular before そう: its stem is よさ (いい → よさそう, かっこいい → かっこよさそう)."
                } else {
                    stemKanji = b.dropLast(1)
                    stemKana = r.dropLast(1)
                    stemNote = "i-adjective: drop い before そう (おいしい → おいしそう). いい is irregular: よさそう."
                }
            }
            isNaAdj -> {
                stemKanji = b
                stemKana = r
                stemNote = "na-adjective or noun: attach そう directly (元気そう, 静かそう)."
            }
            else -> {
                if (b.endsWith("い") && r.endsWith("い")) {
                    stemKanji = b.dropLast(1)
                    stemKana = r.dropLast(1)
                    stemNote = "i-adjective: drop い before そう."
                } else {
                    stemKanji = b
                    stemKana = r
                    stemNote = "Attach そう to the stem; verbs use the i-row stem and i-adjectives drop い."
                }
            }
        }
        val startsKanji = surface.startsWith(stemKanji)
        val startsKana = surface.startsWith(stemKana)
        if (!startsKanji && !startsKana) return null
        val useKana = !startsKanji && startsKana
        val pKanji = if (useKana) stemKana else stemKanji
        val pKana = stemKana
        val remainder = surface.drop(pKanji.length)
        if (!remainder.startsWith("そう")) return null
        val tail = remainder.removePrefix("そう")
        val allowed = listOf(
            "", "だ", "です", "だった", "でした", "で", "な", "に", "じゃない", "じゃなかった",
            "ではありません", "ではありませんでした",
        )
        if (tail !in allowed) return null
        val steps = ArrayList<ConjStep>()
        fun add(title: String, form: String, kana: String, note: String, pattern: String?) {
            steps += ConjStep(title, form, readOrEmpty(form, kana), note, pattern)
        }
        val rule = "〜そうだ（appearance）"
        add("Use the stem", pKanji, pKana, stemNote, null)
        add(
            "Attach 〜そうだ (looks like / seems)", pKanji + "そう", pKana + "そう",
            "Stem + そうだ judges from what you see or feel: looks like, seems about to. Hearsay そうだ attaches to the plain form instead.",
            rule,
        )
        if (tail.isNotEmpty()) {
            val info: Triple<String, String, String?> = when (tail) {
                "だ" -> Triple("Plain copula だ", "だ closes the conjecture in the plain form: よさそうだ = it looks good.", "〜だ")
                "です" -> Triple("Polite copula です", "です makes the conjecture polite.", "〜です")
                "だった" -> Triple("Past tense", "だった is the past of the copula だ: it looked like ...", "〜た")
                "でした" -> Triple("Polite past", "でした is the polite past of です: it looked like ...", "〜でした")
                "で" -> Triple("て-form", "で is the て-form of the copula だ, linking the conjecture to what follows.", "〜て")
                "な" -> Triple("Attributive な", "な links the conjecture to a following noun: おいしそうなケーキ.", null)
                "に" -> Triple("Adverbial に", "に turns the conjecture into an adverb before a verb: おいしそうに食べる.", null)
                "じゃない", "ではありません" -> Triple(
                    "Negative", "The copula becomes negative: it does not look like ...", "〜じゃない",
                )
                "じゃなかった", "ではありませんでした" -> Triple(
                    "Past negative", "Past negative of the conjecture: it did not look like ...", "〜なかった",
                )
                else -> Triple("Form in the text", "This is a form of そうだ.", null)
            }
            add(info.first, surface, pKana + "そう" + tail, info.second, info.third)
        }
        return steps
    }

    private fun classLabelFor(ctx: Context, data: WordDefinitionData, parserLines: List<String>): String? {
        val raw = data.senses.flatMap { it.pos }.map { ctx.localizePos(it) }
        val preferred = raw.firstOrNull {
            val l = it.lowercase()
            l.contains("godan") || l.contains("ichidan") || l.contains("する") || l.contains("くる") ||
                l.contains("i-adjective") || l.contains("na-adjective") || l.contains("verb") ||
                l.contains("adjective") || l.contains("v5") || l.contains("v1") ||
                l.contains("五段") || l.contains("一段") || l.contains("形容詞") || l.contains("動詞")
        }
        if (preferred != null) return preferred
        val parserClass = parserLines.firstOrNull { JitenGrammar.isWordClassLine(it) }
        return parserClass
    }

    private fun parseJitenLines(data: WordDefinitionData): List<String> {
        val wantedBase = data.lookupForm.trim()
        val out = ArrayList<String>()
        for (raw in data.jitenGrammar) {
            val trimmed = raw.trim()
            val arrow = trimmed.indexOf(" → ")
            if (arrow < 0) { out += trimmed; continue }
            val rest = trimmed.substring(arrow + 3)
            val dot = rest.indexOf(" · ")
            if (dot < 0) { out += rest.trim(); continue }
            val base = rest.substring(0, dot).trim()
            if (wantedBase.isNotEmpty() && base != wantedBase) continue
            val line = JitenGrammar.tidyLine(rest.substring(dot + 3))
            if (line.isNotEmpty()) out += line
        }
        return out.distinct()
    }

    fun build(
        ctx: Context,
        data: WordDefinitionData,
        surface: String,
        base: String,
    ): ConjBreakdown {
        val parserLines = parseJitenLines(data)
        val classLabel = classLabelFor(ctx, data, parserLines)
        val reading = data.reading.orEmpty().ifEmpty { base }
        val linesNoClass = parserLines.filterNot { JitenGrammar.isWordClassLine(it) }
        val surfaceToUse = surface.trim().ifEmpty { base }
        val steps = buildNasasugi(ctx, surfaceToUse, base, reading, classLabel, linesNoClass)
            ?: buildAuxChain(surfaceToUse, base, reading, classLabel)
            ?: buildObligation(surfaceToUse, base, reading, classLabel)
            ?: buildIi(surfaceToUse, base, reading, classLabel)
            ?: buildSou(surfaceToUse, base, reading, classLabel)
            ?: buildTai(ctx, surfaceToUse, base, reading, classLabel)
            ?: buildSugiru(ctx, surfaceToUse, base, reading, classLabel)
            ?: buildTryOrReceive(ctx, surfaceToUse, base, reading, classLabel)
            ?: buildCopula(ctx, surfaceToUse, base, reading, classLabel)
            ?: genericSteps(ctx, surfaceToUse, base, reading, classLabel, linesNoClass)
        return ConjBreakdown(base, reading, surfaceToUse, classLabel, steps)
    }

    // ── 〜なさすぎる (negative + さ + すぎる) ─────────────────────────────

    private fun buildNasasugi(
        ctx: Context,
        surface: String,
        base: String,
        reading: String,
        classLabel: String?,
        rules: List<String>,
    ): List<ConjStep>? {
        val sn = kataToHira(surface)
        val marker = "なさすぎ"
        val at = sn.indexOf(marker)
        if (at <= 0) return null
        val tail = sn.substring(at + marker.length)
        if (tail !in listOf("", "る", "た", "て", "ます", "ました")) return null
        val rn = kataToHira(reading.trim().ifEmpty { base })
        val lc = classLabel?.lowercase().orEmpty()
        val isVerb = lc.contains("verb") || lc.contains("godan") || lc.contains("ichidan") ||
            lc.contains("v5") || lc.contains("v1") || lc.contains("する") || lc.contains("くる") ||
            lc.contains("動詞") || lc.contains("五段") || lc.contains("一段")
        val adj = !isVerb && (
            lc.contains("i-adjective") || lc.contains("adj-i") || lc.contains("形容詞") || base.endsWith("い")
            )
        val prefixKanji: String
        val prefixKana: String
        val suffixBase: String
        if (adj) {
            if (!base.endsWith("い") || !rn.endsWith("い")) return null
            prefixKanji = base.dropLast(1)
            prefixKana = rn.dropLast(1)
            suffixBase = "くなさすぎ"
        } else {
            val neg = negativeOf(base, reading, classLabel) ?: return null
            if (!neg.first.endsWith("ない") || !neg.second.endsWith("ない")) return null
            prefixKanji = neg.first.dropLast(2)
            prefixKana = neg.second.dropLast(2)
            suffixBase = "なさすぎ"
        }
        if (prefixKanji.isEmpty() || prefixKana.isEmpty()) return null
        val startsKanji = surface.startsWith(prefixKanji)
        val startsKana = surface.startsWith(prefixKana)
        if (!startsKanji && !startsKana) return null
        val useKana = !startsKanji && startsKana
        val pKanji = if (useKana) prefixKana else prefixKanji
        val pKana = prefixKana
        fun pair(kanaTail: String): Pair<String, String> {
            val kana = pKana + kanaTail
            return if (useKana || isKanaOnly(pKanji + kanaTail)) (pKanji + kanaTail) to "" else (pKanji + kanaTail) to kana
        }
        val steps = ArrayList<ConjStep>()
        if (adj) {
            val (negForm, negRead) = pair("くない")
            steps += ConjStep(
                title = "Make it negative",
                form = negForm,
                reading = negRead,
                note = "i-adjective: drop い and add くない (\"not ...\").",
                pattern = "〜ない",
            )
        } else {
            val neg = negativeOf(base, reading, classLabel) ?: return null
            val negForm = if (useKana) neg.second else neg.first
            steps += ConjStep(
                title = "Make it negative",
                form = negForm,
                reading = readOrEmpty(negForm, neg.second),
                note = "verb: use the plain negative ない form (\"not ...\").",
                pattern = "〜ない",
            )
        }
        val (sugiForm, sugiRead) = pair(suffixBase + "る")
        steps += ConjStep(
            title = "Attach 〜すぎる to ない",
            form = sugiForm,
            reading = sugiRead,
            note = "ない is special before すぎる: drop its い and insert さ first. ない → なさ + すぎる (\"too not ...\" / \"not ... enough\").",
            pattern = "〜すぎる",
        )
        var current = sugiForm
        if (tail == "た") {
            val (f, r) = pair(suffixBase + "た")
            current = f
            steps += ConjStep(
                title = "Put it in the past",
                form = f,
                reading = r,
                note = "すぎる is an ichidan verb: すぎる → すぎた (past tense).",
                pattern = "〜すぎる",
            )
        } else if (tail == "て") {
            val (f, r) = pair(suffixBase + "て")
            current = f
            steps += ConjStep(
                title = "Make the て-form",
                form = f,
                reading = r,
                note = "Ichidan verb すぎる → すぎて (links to what follows).",
                pattern = "〜すぎる",
            )
        }
        if (tail == "ます" || tail == "ました") {
            val (f, r) = pair(suffixBase + tail)
            current = f
            steps += ConjStep(
                title = if (tail == "ました") "Polite past" else "Polite form",
                form = f,
                reading = r,
                note = "すぎる is an ichidan verb: すぎる → すぎます / すぎました.",
                pattern = "〜すぎる",
            )
        }
        if (surface != current) {
            val (f, r) = pair(suffixBase + tail)
            steps += ConjStep(
                title = "Written as in the text",
                form = surface,
                reading = if (useKana) "" else r.ifEmpty { pKana + suffixBase + tail },
                note = "This is the form the word takes in the sentence you are reading.",
            )
        }
        return steps
    }

    /** The kana prefix of [surface] before [len] kana, as a fallback when an
     *  i-adjective's stem is written in kana. */
    private fun String.prefix(surface: String, len: Int): String {
        val target = len.coerceAtMost(surface.length)
        return this.take(target)
    }

    // ── 〜たい (want to): stem → たい → negative/casual ───────────────────

    private fun buildTai(
        ctx: Context,
        surface: String,
        base: String,
        reading: String,
        classLabel: String?,
    ): List<ConjStep>? {
        val sn = kataToHira(surface)
        val tails = listOf("たくねえ", "たくねぇ", "たくなかった", "たくない", "たかった", "たくて", "たく", "たい")
        val tail = tails.firstOrNull { sn.endsWith(it) } ?: return null
        val stems = verbStems(base, reading, classLabel) ?: return null
        val (kanjiStem, kanaStem) = stems
        val useKana = kanaStem.isNotEmpty() && sn.startsWith(kanaStem)
        if (!useKana && !kataToHira(kanjiStem).let { sn.startsWith(it) || surface.startsWith(kanjiStem) }) {
            // Surface stem is neither the computed kanji stem nor kana stem; let another rule try.
            val surfaceStem = sn.dropLast(tail.length)
            if (surfaceStem != kanaStem) return null
        }
        val stem = if (useKana) kanaStem else kanjiStem
        val kana = kanaStem
        val r = if (useKana) "" else kana
        val steps = ArrayList<ConjStep>()
        val clsNote = when {
            classLabel?.lowercase()?.contains("godan") == true || classLabel?.lowercase()?.contains("v5") == true ->
                "Godan (u-verb): the final -u sound moves to the -i row (る → り, う → い) to make the stem used before たい."
            classLabel?.lowercase()?.contains("ichidan") == true || classLabel?.lowercase()?.contains("v1") == true ->
                "Ichidan (ru-verb): drop る to get the stem."
            classLabel?.lowercase()?.contains("する") == true -> "する becomes し before たい."
            classLabel?.lowercase()?.contains("くる") == true -> "来る (くる) becomes 来 (き) before たい."
            else -> "Use the verb stem (the -i row of a godan verb, or an ichidan verb without る)."
        }
        steps += ConjStep(
            title = "Take the verb stem",
            form = stem,
            reading = r,
            note = clsNote,
        )
        val taiForm = stem + "たい"
        val taiKana = if (useKana) "" else kana + "たい"
        steps += ConjStep(
            title = "Attach 〜たい",
            form = taiForm,
            reading = taiKana,
            note = "たい attaches to the verb stem and means \"want to do\". It conjugates like an i-adjective.",
            pattern = "〜たい",
        )
        var current = taiForm
        var currentKana = if (useKana) taiForm else taiKana
        fun add(title: String, form: String, note: String, pattern: String? = null) {
            if (form == current && title != "Written as in the text") return
            current = form
            steps += ConjStep(title, form = form, reading = if (useKana) "" else currentKana, note = note, pattern = pattern)
        }
        when (tail) {
            "たい" -> Unit
            "たく" -> {
                currentKana = (if (useKana) kana else kana) + "たく"
                add("Adverbial form of たい", kana.let { if (useKana) it + "たく" else kanjiStem + "たく" },
                    "たい is an i-adjective: drop い and add く (たく) when another word follows.")
            }
            "たくて" -> {
                currentKana = kana + "たくて"
                add("て-form of たい", if (useKana) kana + "たくて" else kanjiStem + "たくて",
                    "i-adjective て-form: drop い and add くて (たくて), linking it to what follows.")
            }
            "たかった" -> {
                currentKana = kana + "たかった"
                add("Past of たい", if (useKana) kana + "たかった" else kanjiStem + "たかった",
                    "i-adjective past: drop い and add かった (たかった) = \"wanted to\".")
            }
            "たくない", "たくねえ", "たくねぇ" -> {
                currentKana = kana + "たくない"
                add("Negative of たい", if (useKana) kana + "たくない" else kanjiStem + "たくない",
                    "i-adjective negative: drop い and add くない (たくない) = \"don't want to\".",
                    pattern = "〜ない")
                if (tail != "たくない") {
                    currentKana = kana + "たくねえ"
                    add("Casual contraction ない → ねえ", if (useKana) kana + "たくねえ" else kanjiStem + "たくねえ",
                        "Casual speech: ない often becomes ねえ/ねぇ (たくない → たくねえ), so the meaning stays \"don't want to\". Keep this for casual talk, manga and games; in polite speech use たくないです.")
                }
            }
            "たくなかった" -> {
                currentKana = kana + "たくない"
                add("Negative of たい", if (useKana) kana + "たくない" else kanjiStem + "たくない",
                    "i-adjective negative: drop い and add くない (たくない) = \"don't want to\".",
                    pattern = "〜ない")
                currentKana = kana + "たくなかった"
                add("Past negative of たい", if (useKana) kana + "たくなかった" else kanjiStem + "たくなかった",
                    "i-adjective negative past: くない → くなかった = \"didn't want to\".")
            }
        }
        if (surface != current) {
            steps += ConjStep(
                title = "Written as in the text",
                form = surface,
                reading = if (useKana) "" else kataToHira(reading),
                note = "This is the exact conjugated form found in the sentence.",
            )
        }
        return steps
    }

    // ── 〜すぎる ───────────────────────────────────────────────────────────

    private fun buildSugiru(
        ctx: Context,
        surface: String,
        base: String,
        reading: String,
        classLabel: String?,
    ): List<ConjStep>? {
        val sn = kataToHira(surface)
        val at = sn.indexOf("すぎ")
        if (at <= 0) return null
        val after = sn.substring(at) // すぎる / すぎた / すぎて ...
        if (!(after == "すぎる" || after == "すぎた" || after == "すぎて" || after == "すぎません" ||
                after == "すぎました" || after == "すぎない" || after == "すぎなかった")) return null
        val lc = classLabel?.lowercase().orEmpty()
        val isIAdj = lc.contains("i-adjective") || lc.contains("形容詞") || base.endsWith("い") && !lc.contains("verb")
        val isNaAdj = lc.contains("na-adjective")
        val stemKanji: String
        val stemKana: String
        val classNote: String
        if (isIAdj && base.endsWith("い")) {
            stemKanji = base.dropLast(1)
            stemKana = kataToHira(reading).dropLast(1)
            classNote = "i-adjective: drop い before すぎる (おいしい → おいしすぎる)."
        } else if (isNaAdj) {
            stemKanji = base
            stemKana = kataToHira(reading)
            classNote = "na-adjective: attach すぎる directly to the stem (しずか → しずかすぎる)."
        } else {
            val stems = verbStems(base, reading, classLabel) ?: return null
            stemKanji = stems.first
            stemKana = stems.second
            classNote = "Verb: attach すぎる to the verb stem (the -i row; 食べる → 食べすぎる)."
        }
        if (stemKanji.isEmpty()) return null
        val useKana = stemKana.isNotEmpty() && sn.startsWith(stemKana)
        val stem = if (useKana) stemKana else stemKanji
        val r = if (useKana) "" else stemKana
        val fullSugiru = stem + after
        val steps = ArrayList<ConjStep>()
        steps += ConjStep(
            title = "Use the stem",
            form = stem,
            reading = r,
            note = classNote,
        )
        if (after == "すぎる") {
            steps += ConjStep("Attach 〜すぎる", fullSugiru, r, "すぎる means \"too much / overdo\" and conjugates like an ichidan verb.", "〜すぎる")
        } else {
            steps += ConjStep("Attach 〜すぎる", stem + "すぎる", r, "すぎる means \"too much / overdo\" and conjugates like an ichidan verb.", "〜すぎる")
            val title = when (after) {
                "すぎた" -> "Past of すぎる"
                "すぎて" -> "て-form of すぎる"
                "すぎない" -> "Negative of すぎる"
                "すぎなかった" -> "Past negative of すぎる"
                "すぎました" -> "Polite past of すぎる"
                "すぎません" -> "Polite negative of すぎる"
                else -> "Conjugated form"
            }
            steps += ConjStep(title, fullSugiru, r, "すぎる is an ichidan verb: すぎる → $after.", "〜すぎる")
        }
        if (surface != fullSugiru) {
            steps += ConjStep("Written as in the text", surface, if (useKana) "" else kataToHira(reading),
                "This is the exact conjugated form found in the sentence.")
        }
        return steps
    }

    // ── てみる / てもらう / ないで ──────────────────────────────────────────

    private fun buildTryOrReceive(
        ctx: Context,
        surface: String,
        base: String,
        reading: String,
        classLabel: String?,
    ): List<ConjStep>? {
        val sn = kataToHira(surface)
        val stems = verbStems(base, reading, classLabel)
        if (stems == null) return null
        val readFor = { form: String ->
            if (form.all { it in 'ぁ'..'ん' || it in 'ァ'..'ヶ' || it == 'ー' }) "" else kanaFor(form, base, reading)
        }
        if (sn.contains("てみ") || sn.contains("でみ")) {
            val idx = sn.indexOf("てみ")
            val idxDe = sn.indexOf("でみ")
            val at = if (idx >= 0) idx else idxDe
            if (at <= 0) return null
            val te = surface.take(surface.length - (sn.length - at - 1))
            return listOf(
                ConjStep("Make the て-form", te, readFor(te), "The て-form of the verb connects it to a helping verb.", "〜て"),
                ConjStep("Attach 〜みる (try doing)", surface, readFor(surface), "て-form + みる = \"try doing (to see what it is like)\"." , "〜てみる"),
            )
        }
        if (sn.contains("てもら") || sn.contains("でもら")) {
            // てもらう starts at て; でもらう (読んでもらう) starts at で.
            // The て-form ends with that て/で, so its length is index + 1.
            val marker = if (sn.contains("てもら")) "てもら" else "でもら"
            val at = sn.indexOf(marker)
            if (at <= 0) return null
            val teLen = (at + 1).coerceAtMost(surface.length)
            val te = surface.take(teLen)
            return listOf(
                ConjStep("Make the て-form", te, readFor(te),
                    "The て-form links the action to the helping verb もらう.", "〜て"),
                ConjStep("Attach もらう (receive a favor)", surface, readFor(surface), "て-form + もらう = \"have someone do it for you / receive the favor\".", "〜てもらう"),
            )
        }
        if (sn.endsWith("ないで") || sn.endsWith("ないでね") || sn.endsWith("ないでください")) {
            val neg = when {
                sn.endsWith("ないでください") -> surface.dropLast(7) + "ない"
                sn.endsWith("ないでね") -> surface.dropLast(4) + "ない"
                else -> surface.dropLast(3) + "ない"
            }
            return listOf(
                ConjStep("Make it negative", neg, readFor(neg), "ない is the plain negative of the verb.", "〜ない"),
                ConjStep("Attach で (negative request)", surface, readFor(surface), "ない + で = \"please don't ...\" or \"without doing ...\".", null),
            )
        }
        return null
    }

    // ── Copula: noun / na-adjective + だ (だった, でした, じゃない ...) ────

    private fun buildCopula(
        ctx: Context,
        surface: String,
        base: String,
        reading: String,
        classLabel: String?,
    ): List<ConjStep>? {
        val sn = kataToHira(surface)
        val tails = listOf(
            "じゃありませんでした", "ではありませんでした", "じゃなかった", "ではなかった",
            "じゃありません", "ではありません", "じゃない", "ではない", "だった", "でした", "だ", "です",
        )
        val tail = tails.firstOrNull { sn.endsWith(it) } ?: return null
        val lc = classLabel?.lowercase().orEmpty()
        val looksCopula = lc.contains("noun") || lc.contains("na-adjective") || lc.contains("形容動詞") ||
            lc.contains("名詞") || lc.contains("adjectival noun")
        // A verb ending in だ? No: verbs do not take だ directly. Accept copula
        // when the POS is nominal, or the base is the stem itself and no verb class.
        val stemBase = base.trim().let { if (it.endsWith("だ")) it.dropLast(1) else it }
        val stemSurface = surface.dropLast(tail.length)
        if (!looksCopula && lc.isNotEmpty()) return null
        if (looksCopula.not() && stemSurface != stemBase && stemSurface != kataToHira(stemBase)) return null
        val noun = base.trim().removeSuffix("だ")
        val kanaNoun = kataToHira(reading.trim().ifEmpty { noun }).let { if (it.endsWith("だ")) it.dropLast(1) else it }
        val useKana = sn.endsWith(tail) && stemSurface == kanaNoun
        val stemForm = if (useKana) kanaNoun else noun
        val readingPrefix = if (useKana) "" else kanaNoun
        val steps = ArrayList<ConjStep>()
        fun add(title: String, form: String, kana: String, note: String, pattern: String?) {
            steps += ConjStep(title, form, readOrEmpty(form, kana), note, pattern)
        }
        add(
            "Add the copula だ", stemForm + "だ", readingPrefix + "だ",
            "だ is the plain copula (\"is\"): a noun or na-adjective + だ makes a statement. In polite speech だ → です.",
            "〜だ",
        )
        // Keep the input's own negative spelling: では (formal) vs じゃ
        // (casual), and polite ありません / ありませんでした vs plain
        // ない / なかった. The old branch rewrote every past negative to
        // plain だった and every ではありません to じゃありません.
        val formalNegative = tail.contains("では")
        val casualNegative = tail.contains("じゃ")
        val negative = formalNegative || casualNegative
        val conjunction = if (formalNegative) "では" else "じゃ"
        var current = stemForm + "だ"
        var currentKana = readingPrefix + "だ"
        if (negative) {
            val negForm = stemForm + conjunction + "ない"
            val negKana = readingPrefix + conjunction + "ない"
            val negNote = if (formalNegative) {
                "ではない is the plain negative of だ (\"is not\"). では is the formal written form of casual じゃ."
            } else {
                "じゃない is the plain negative of だ (\"is not\"). じゃ is the casual spoken form of formal では."
            }
            add("Make it negative", negForm, negKana, negNote, "〜じゃない")
            current = negForm
            currentKana = negKana
            if (tail.contains("ありません")) {
                val politeForm = stemForm + conjunction + "ありません"
                val politeKana = readingPrefix + conjunction + "ありません"
                add(
                    "Polite negative", politeForm, politeKana,
                    "${conjunction}ありません = is not (polite negative of です). Keep では for formal writing and じゃ for casual speech.",
                    "〜じゃありません",
                )
                current = politeForm
                currentKana = politeKana
                if (tail.endsWith("でした")) {
                    val pastForm = stemForm + conjunction + "ありませんでした"
                    val pastKana = readingPrefix + conjunction + "ありませんでした"
                    add(
                        "Polite past negative", pastForm, pastKana,
                        "ありませんでした is the polite past negative: was not (polite). It stays polite; it does not become だった.",
                        "〜じゃありません",
                    )
                    current = pastForm
                    currentKana = pastKana
                }
            } else if (tail.endsWith("なかった")) {
                val pastForm = stemForm + conjunction + "なかった"
                val pastKana = readingPrefix + conjunction + "なかった"
                add(
                    "Put it in the past", pastForm, pastKana,
                    "なかった is the past of ない: ${conjunction}ない → ${conjunction}なかった (\"was not\").",
                    "〜なかった",
                )
                current = pastForm
                currentKana = pastKana
            }
        } else if (tail == "だった" || tail == "でした") {
            val polite = tail == "でした"
            val pastForm = stemForm + tail
            val pastKana = readingPrefix + tail
            add(
                "Put it in the past", pastForm, pastKana,
                if (polite) "でした is the polite past of です (\"was\")."
                else "だった is the plain past of だ (\"was\").",
                if (polite) "〜でした" else "〜だった",
            )
            current = pastForm
            currentKana = pastKana
        } else if (tail == "です") {
            val politeForm = stemForm + "です"
            val politeKana = readingPrefix + "です"
            add(
                "Polite form", politeForm, politeKana,
                "です is the polite copula: だ → です.",
                "〜です",
            )
            current = politeForm
            currentKana = politeKana
        }
        if (surface != current) {
            steps += ConjStep(
                title = "Written as in the text",
                form = surface,
                reading = readOrEmpty(surface, currentKana),
                note = "This is the exact form found in the sentence.",
            )
        }
        return steps
    }

    // ── Generic fallback: vertical rule steps, never a long arrow chain ────

    private fun genericSteps(
        ctx: Context,
        surface: String,
        base: String,
        reading: String,
        classLabel: String?,
        rules: List<String>,
    ): List<ConjStep> {
        // A real chain from the de-conjugator: every intermediate form with
        // its kana reading, one numbered step per ending added.
        chainSteps(ctx, surface, base, reading)?.let { chain ->
            if (chain.isNotEmpty()) return chain
        }
        val steps = ArrayList<ConjStep>()
        for (line in rules.take(6)) {
            val named = noteForRuleLine(ctx, line)
            if (named != null) {
                steps += ConjStep(title = named.first, note = named.second, pattern = named.third)
            } else {
                steps += ConjStep(title = "Rule", note = line)
            }
        }
        val lc = classLabel?.lowercase().orEmpty()
        val inflectable = lc.contains("verb") || lc.contains("adjective") || lc.contains("godan") ||
            lc.contains("ichidan") || lc.contains("する") || lc.contains("くる") || lc.contains("動詞") ||
            lc.contains("形容詞") || lc.contains("v5") || lc.contains("v1")
        if (surface != base && steps.isNotEmpty()) {
            steps += ConjStep(
                title = "Resulting form",
                form = surface,
                reading = if (surface.all { it in 'ぁ'..'ん' }) "" else kanaFor(surface, base, reading),
                note = "Dictionary form $base + the steps above = $surface.",
            )
        }
        // A dictionary-form noun or particle has nothing to conjugate: no
        // card with an invented "Polite dictionary form" step.
        if (steps.isEmpty() && (surface == base || !inflectable)) return emptyList()
        if (steps.isEmpty()) {
            steps += ConjStep(
                "Resulting form", surface,
                if (surface.all { it in 'ぁ'..'ん' }) "" else kanaFor(surface, base, reading),
                "Dictionary form $base changes to $surface in this sentence.",
            )
        }
        return steps
    }

    /** Trailing kana after the last kanji, or the whole form when kana-only. */
    private fun kanaTail(form: String): String {
        val lastKanji = form.indexOfLast { it in '\u4e00'..'\u9fff' || it == '々' }
        return if (lastKanji < 0) form else form.substring(lastKanji + 1)
    }

    /** Kana reading of [form] derived from the base's [reading] and the kana
     *  ending it shares with the base's dictionary form. */
    private fun kanaFor(form: String, base: String, reading: String): String {
        val r = kataToHira(reading.trim().ifEmpty { base })
        // 来る is the irregular kuru verb: the kanji 来 is read き in the
        // masu/past/te forms (来た → きた), こ in the negative, potential,
        // causative and volitional forms (来ない → こない, 来られる →
        // こられる), く in 来れば, and こ in the imperative 来い. The generic
        // shared-tail formula would read every 来X as くX (来た → くた).
        if (base.endsWith("来る") && r.endsWith("くる")) {
            val baseStem = base.removeSuffix("来る")
            val readingStem = r.removeSuffix("くる")
            if (form.startsWith(baseStem + "来")) {
                val rest = form.substring(baseStem.length + 1)
                val kuru = when {
                    rest.startsWith("れば") -> "く"
                    rest.startsWith("い") && rest.length == 1 -> "こ"
                    rest.startsWith("ない") || rest.startsWith("なかった") ||
                        rest.startsWith("なく") || rest.startsWith("ないで") ||
                        rest.startsWith("なければ") || rest.startsWith("ねば") ||
                        rest.startsWith("られ") || rest.startsWith("させ") ||
                        rest.startsWith("よう") || rest.startsWith("まい") -> "こ"
                    rest.startsWith("て") || rest.startsWith("た") ||
                        rest.startsWith("ます") || rest.startsWith("ました") ||
                        rest.startsWith("ません") || rest.startsWith("まして") ||
                        rest.startsWith("たい") || rest.startsWith("たかった") ||
                        rest.startsWith("たく") || rest.startsWith("なさい") -> "き"
                    else -> null
                }
                if (kuru != null) return readingStem + kuru + rest
            }
        }
        val baseTail = kanaTail(base)
        val prefix = if (baseTail.isNotEmpty() && r.endsWith(baseTail)) r.dropLast(baseTail.length) else ""
        return prefix + kanaTail(form)
    }

    /**
     * Build steps from the de-conjugator's own chain when it reaches [base].
     * E.g. 食べさせられました: 食べる → 食べさせる → 食べさせられる →
     * 食べさせられました, each form with kana and a plain reason.
     */
    private fun chainSteps(
        ctx: Context,
        surface: String,
        base: String,
        reading: String,
    ): List<ConjStep>? {
        if (surface == base) return null
        val forms = runCatching {
            JitenDeconjugator.instance(ctx).deconjugate(kataToHira(surface))
        }.getOrNull() ?: return null
        val candidates = forms.asSequence()
            .filter { it.process.isNotEmpty() && it.chain.size >= 2 }
            .filter { it.text == base || kataToHira(it.text) == kataToHira(base) }
            .sortedBy { it.process.size + it.text.length }
        data class Raw(val to: String, val detail: String)
        var transitions: List<Raw> = emptyList()
        for (form in candidates) {
            val aligned = alignedChain(form.chain, form.process) ?: continue
            transitions = aligned.map { (to, detail) -> Raw(to, detail) }
            break
        }
        if (transitions.isEmpty()) return null
        // Stem-only steps (the masu-stem or a sound-change stem) are building
        // blocks of the next ending, not an ending of their own: fold them
        // into the step that follows so the chain reads as real endings.
        val kept = transitions.filterIndexed { i, t ->
            i == transitions.lastIndex || !isStemDetail(t.detail)
        }
        val steps = ArrayList<ConjStep>()
        for (t in kept) {
            val info = ruleInfo(ctx, t.detail)
            val kanaTo = kanaFor(t.to, base, reading)
            val toKanaOnly = t.to.all { it in 'ぁ'..'ん' || it in 'ァ'..'ヶ' || it == 'ー' }
            steps += ConjStep(
                title = info.first,
                form = t.to,
                reading = if (toKanaOnly || kanaTo == t.to) "" else kanaTo,
                note = info.second,
                pattern = info.third,
            )
        }
        return steps.take(6)
    }

    /**
     * Pairs each chain transition (dictionary form outward, ending at the
     * looked-up surface) with the Jiten rule detail that produced it.
     *
     * JitenForm.chain is a LinkedHashSet of texts, so a rule that only
     * normalises a tag without changing text (the godan mizenkei step
     * 知らない → 知ら + (mizenkei) → 知る is the common one) leaves one
     * process detail with no matching chain text. Requiring
     * chain.size == process.size + 1 dropped every negative/adverbial chain
     * to the generic "Resulting form" step; instead drop the no-op detail(s)
     * when the chain is shorter than the process list.
     */
    private fun alignedChain(
        chain: List<String>,
        process: List<String>,
    ): List<Pair<String, String>>? {
        val transitionsCount = chain.size - 1
        if (transitionsCount <= 0) return null
        val details = ArrayList(process)
        var excess = details.size - transitionsCount
        if (excess < 0) return null
        if (excess > 0) {
            for (i in details.indices) {
                if (excess == 0) break
                if (details[i] == "(mizenkei)" || details[i] == "(unstressed infinitive)") {
                    details.removeAt(i)
                    excess--
                }
            }
        }
        if (excess > 0) {
            var i = details.size - 1
            while (i >= 0 && excess > 0) {
                if (isStemDetail(details[i])) {
                    details.removeAt(i)
                    excess--
                }
                i--
            }
        }
        if (details.size != transitionsCount) return null
        // details run surface-side first; build dictionary form outward.
        return (0 until transitionsCount).map { j ->
            chain[transitionsCount - 1 - j] to details[transitionsCount - 1 - j]
        }
    }

    private fun isStemDetail(detail: String): Boolean {
        val d = detail.trim().lowercase()
        return d == "(infinitive)" || d == "(unstressed infinitive)" || d == "(stem)" ||
            d == "(suru verb noun stem)" || d == "(mizenkei)" || d == "(izenkei)" ||
            d == "(adverbial stem)" || d == "(ka stem)" || d == "(ke stem)" ||
            d == "masu-stem / infinitive" || d == "(a' stem)" || d == "('a' stem)"
    }

    /** Plain-language title, reason and grammar pattern for a Jiten rule detail. */
    private fun ruleInfo(ctx: Context, detail: String): Triple<String, String, String?> {
        val d = detail.trim()
        fun tagInfo(tag: InflectionTag, pattern: String?): Triple<String, String, String?>? {
            val note = JapaneseGrammar.noteFor(ctx, tag) ?: return null
            return Triple(note.title.ifBlank { note.pattern }, note.note, pattern ?: note.pattern.takeIf { it.startsWith("〜") })
        }
        // Common details get exact, learner-facing wording first.
        val custom: Triple<String, String, String?>? = when (d) {
            "past" -> Triple("Past tense", "The た ending marks something already done or a completed state (like \"did\" / \"was\").", "〜た")
            "polite" -> Triple("Polite form", "ます raises the verb to the neutral です・ます register for everyday conversation.", "〜ます")
            "negative" -> Triple("Negative", "ない turns the verb into its plain negative (\"do not\").", "〜ない")
            "polite negative" -> Triple("Polite negative", "ません is the negative of ます: polite, neutral \"do not\".", "〜ません")
            "past polite" -> Triple("Polite past", "ました is the polite past: ます → ました (\"did\").", "〜ました")
            "past negative polite" -> Triple("Polite past negative", "ませんでした = did not (polite). ません → ませんでした.", "〜ませんでした")
            "polite te-form" -> Triple("Polite て-form", "まして links a polite verb to what follows, like て but in ます register.", "〜まして")
            "passive" -> Triple("Passive", "Passive form: the subject receives the action (\"was done\"). For ichidan verbs る → られる; godan う-row → あ-row + れる.", "〜られる")
            "potential" -> Triple("Potential (can do)", "Potential form: the verb becomes \"can do\" (godan e-row + る; ichidan る → られる).", "〜られる")
            "passive or potential", "passive/potential" -> Triple("Passive / potential", "られる can mean passive (\"was done\") or potential (\"can do\"); the sentence tells you which.", "〜られる")
            "causative" -> Triple("Causative (make / let)", "Causative form: させる / せる means \"make someone do\" or \"let someone do\".", "〜させる")
            "short causative" -> Triple("Short causative", "Short causative さす: a shorter, more classical させる.", "〜さす")
            "te-form" -> Triple("て-form", "The て-form links the verb to what follows: another action, a helper verb, or a request.", "〜て")
            "(te form)" -> Triple("て-form", "The て-form links the verb to what follows: another action, a helper verb, or a request.", "〜て")
            "want" -> Triple("Want to (たい)", "たい attaches to the verb stem and conjugates like an i-adjective.", "〜たい")
            "too much" -> Triple("Too much (すぎる)", "すぎる attaches to a stem and means \"too much / overdo\"; it conjugates like an ichidan verb.", "〜すぎる")
            "excess" -> Triple("Too much (すぎる)", "すぎる attaches to a stem and means \"too much / overdo\"; it conjugates like an ichidan verb.", "〜すぎる")
            "contracted" -> Triple("Casual contraction", "A casual sound change shortens the ending; the meaning stays the same.", null)
            "contracted teiru (てる)" -> Triple("Contracted ている", "ている → てる in casual speech: ongoing action or state.", "〜てる")
            "teiru" -> Triple("ている (ongoing / state)", "て-form + いる: an action in progress or a state resulting from it.", "〜ている")
            "finish/completely/end up" -> Triple("てしまう (finish / end up)", "て-form + しまう: do something completely, or finish it with regret.", "〜てしまう")
            "conditional" -> Triple("Conditional たら (if / when)", "たら marks a condition or a when-clause: \"if\" or \"when\".", "〜たら")
            "provisional conditional" -> Triple("ば (if)", "ば is the provisional conditional: \"if [verb]\".", "〜ば")
            "volitional" -> Triple("Volitional (let's / will)", "Volitional form: \"let's do\" or \"I will\".", "〜よう")
            "imperative" -> Triple("Imperative (command)", "A direct command, often rough or masculine. Do not copy it into polite real-life speech.", "〜ろ")
            "while" -> Triple("ながら (while doing)", "Stem + ながら = do two things at the same time.", "〜ながら")
            "tari" -> Triple("たり (listing actions)", "て-form + たり lists representative actions: \"do things like ...\".", "〜たり")
            "seemingness" -> Triple("そう (looks like)", "Stem + そう = \"looks like / seems\".", "〜そう")
            "slurred" -> Triple("Casual ん", "A casual sound change; the surrounding sentence carries the meaning.", null)
            "slang negative" -> Triple("Casual negative", "A casual contraction of ない. Recognize it in speech and manga; use ない politely.", null)
            else -> null
        }
        if (custom != null) return custom
        // Fall back to the word-class/tag notes the app already localizes.
        val byDetail: Map<String, String> = mapOf(
            "past" to "past tense", "polite" to "polite (ます)", "negative" to "negative (ない)",
            "tara" to "conditional (たら/だら: if/when)", "teiru" to "teiru (ている: ongoing action or state)",
        )
        val line = byDetail[d] ?: d
        noteForRuleLine(ctx, line)?.let { return it }
        // Last resort: humanize the parser's detail text.
        val title = d.replaceFirstChar { it.uppercase() }
        return Triple(title, ctx.localizePos(d).takeIf { it != d } ?: d, null)
    }

    /** Map a Jiten parser line to a localized short title/note/pattern. */
    private fun noteForRuleLine(ctx: Context, line: String): Triple<String, String, String?>? {
        val l = line.lowercase()
        if (l.startsWith("copula negative")) {
            return Triple("Negative copula", "じゃない / ではない = is not. じゃ is the casual spoken form of では.", "〜じゃない")
        }
        if (l.startsWith("copula だ")) {
            return Triple("Copula だ", "だ is the plain copula (is): noun or na-adjective + だ. Past: だった.", "〜だ")
        }
        val tag: InflectionTag? = when {
            l.startsWith("past tense") -> InflectionTag.TA
            l.startsWith("polite (ます)") || l.startsWith("masu") -> InflectionTag.MASU
            l.startsWith("negative (ない)") && !l.contains("polite") -> InflectionTag.NEGATIVE
            l.startsWith("polite negative") -> InflectionTag.NEGATIVE
            l.startsWith("passive") -> InflectionTag.PASSIVE
            l.startsWith("potential") -> InflectionTag.POTENTIAL
            l.startsWith("causative") || l.startsWith("short causative") -> InflectionTag.CAUSATIVE
            l.startsWith("conditional") -> InflectionTag.TARA
            l.startsWith("provisional") -> InflectionTag.BA
            l.startsWith("volitional") -> InflectionTag.VOLITIONAL
            l.startsWith("imperative") -> InflectionTag.IMPERATIVE
            l.startsWith("te-form") -> InflectionTag.TE
            l.startsWith("want to") -> InflectionTag.TAI
            l.startsWith("too much") || l.startsWith("excess") -> InflectionTag.SUGIRU
            l.startsWith("teiru") || l.startsWith("contracted teiru") -> InflectionTag.IRU
            l.startsWith("finish") -> InflectionTag.SHIMAU
            l.startsWith("polite request") -> InflectionTag.TE
            l.startsWith("while") -> InflectionTag.CONTINUATIVE
            l.startsWith("listing") -> InflectionTag.TARI
            l.startsWith("seems") -> InflectionTag.SOU
            l.startsWith("stem") || l.startsWith("masu-stem") -> InflectionTag.CONTINUATIVE
            l.startsWith("slurred") || l.startsWith("contracted") -> InflectionTag.N
            else -> null
        }
        if (tag == null) return null
        val note = JapaneseGrammar.noteFor(ctx, tag) ?: return null
        val title = cleanUp(note.title.ifBlank { note.pattern })
        return Triple(title, note.note, note.pattern.takeIf { it.startsWith("〜") })
    }

    private fun cleanUp(raw: String): String = raw.trim().removePrefix("-").ifEmpty { "Ending" }

    /** Find the bundled grammar-guide point for an exact pattern like
     *  "〜たい". Only pattern text is compared (never meanings), including
     *  slash alternatives such as "〜くない / 〜かった / 〜くなかった". */
    fun grammarPoint(ctx: Context, pattern: String): GrammarPoint? {
        val p = pattern.trim()
        if (p.isEmpty()) return null
        val bare = p.trimStart('〜', '～', '~')
        val all = GrammarDatabase.all(ctx)
        fun variants(raw: String): List<String> =
            raw.split("/").map { it.trim().trimStart('〜', '～', '~').trim() }.filter { it.isNotEmpty() }
        all.firstOrNull { it.pattern == p }?.let { return it }
        all.firstOrNull { variants(it.pattern).contains(bare) }?.let { return it }
        return all.firstOrNull { variants(it.pattern).contains(p) }
    }

    /** Label for a pattern; empty for null. */
    fun patternLabel(pattern: String?): String = pattern.orEmpty()
}
