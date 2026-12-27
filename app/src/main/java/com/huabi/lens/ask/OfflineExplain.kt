package com.huabi.lens.ask

import com.huabi.lens.dictionary.jiten.JitenGrammarNote
import com.huabi.lens.grammar.ChineseGrammarDatabase
import com.huabi.lens.grammar.GrammarPoint
import com.huabi.lens.language.InflectedForm
import com.huabi.lens.language.InflectionTag
import com.huabi.lens.language.NumericCounterLookup
import com.huabi.lens.model.CharacterDetail
import com.huabi.lens.model.HanziDetail
import com.huabi.lens.model.KanjiDetail
import com.huabi.lens.model.PosVocabulary
import com.huabi.lens.model.PosVocabulary.PosCode
import com.huabi.lens.ui.WordDefinitionData
import java.util.Locale

/**
 * One part of a built-in (offline) word explanation. [lines] are rendered
 * with the labels the caller supplied on [OfflineExplainInput.labels], and
 * [kind] lets a surface relabel or rearrange the section without parsing
 * text. [heading] is already localized; it may be blank for a heading-less
 * section.
 */
enum class OfflineSectionKind {
    WORD_CLASS,
    DICTIONARY_SENSES,
    SENTENCE_ROLE,
    INFLECTION,
    SENTENCE_GRAMMAR,
    CHARACTERS,
    NUMBER,
    CAUTION,
}

/** One section of an [OfflineExplanation]. */
data class OfflineSection(
    val kind: OfflineSectionKind,
    val heading: String = "",
    val lines: List<String> = emptyList(),
)

/**
 * The deterministic, offline answer to "Explain how this word is used".
 *
 * [title] names the word with its reading when one is known. [lines] are
 * the display lines in order, section headings included; [detail] is those
 * lines joined by newlines, ready for a single body text view. [sections]
 * carries the same content grouped for a surface that wants to localize or
 * style each part itself. [fittedSenseIndex] indexes [OfflineExplainInput.senses]
 * when the word's class makes one sense the best fit, else null. [uncertain]
 * is true when a caution says the form is uncertain, non-standard, ambiguous
 * or not found in the sentence.
 */
data class OfflineExplanation(
    val title: String,
    val lines: List<String>,
    val detail: String? = null,
    val sections: List<OfflineSection> = emptyList(),
    val fittedSenseIndex: Int? = null,
    val uncertain: Boolean = false,
)

/**
 * One dictionary sense as the offline explainer needs it: raw part-of-speech
 * tokens (the same tokens a [com.huabi.lens.ui.SenseDisplay.pos] holds),
 * the definition text in the user's dictionary language, and whether the row
 * came from an imported dictionary (its `pos` is then a source header and is
 * never read as grammar).
 */
data class OfflineSense(
    val pos: List<String> = emptyList(),
    val definition: String = "",
    val misc: List<String> = emptyList(),
    val imported: Boolean = false,
)

/**
 * Everything the offline explainer may draw on for one word in one sentence.
 * Every field has a safe default so missing local data never fails a build.
 *
 *  - [languageCode] is the sentence's language tag ("ja", "zh", "zh-Hant",
 *    "ko", ...). Japanese-only heuristics run only for Japanese; Chinese
 *    grammar is matched automatically from the bundled database when
 *    [grammarPoints] is empty; other languages keep to dictionary and
 *    character facts.
 *  - [surfaces] are the forms the word takes in the sentence (食べた for
 *    食べる), as [WordInSentence.surfaces] carries them.
 *  - [senses] are the dictionary rows in display order.
 *  - [inflectedForms] are the conjugation lines from `InflectionChain` (the
 *    same list `WordDefinitionData.inflectedForms` carries). [deinflection]
 *    and [tokenTags] are used to compose one form when [inflectedForms] has
 *    no tagged form.
 *  - [jitenGrammar] takes the stored `surface → base · line` records from
 *    `WordDefinitionData.jitenGrammar`; [jitenNotes] takes structured
 *    [JitenGrammarNote]s directly.
 *  - [grammarPoints] takes the sentence matches from `GrammarDatabase`
 *    (`WordDefinitionData.sentenceGrammar`) or `ChineseGrammarDatabase`.
 *  - [characters] takes the kanji / hanzi breakdown passed for the word.
 *  - [numeric] overrides the built-in number/counter detection; when null
 *    and the word has no dictionary sense, a Japanese numeric surface is
 *    looked up in [NumericCounterLookup].
 *  - [labels] supplies every fixed phrase and heading, so a localized
 *    caller can replace them all.
 */
data class OfflineExplainInput(
    val sentence: String = "",
    val word: String = "",
    val reading: String? = null,
    val surfaces: List<String> = emptyList(),
    val languageCode: String = "ja",
    val senses: List<OfflineSense> = emptyList(),
    val inflectedForms: List<InflectedForm> = emptyList(),
    val deinflection: List<InflectionTag> = emptyList(),
    val tokenTags: List<InflectionTag> = emptyList(),
    val jitenGrammar: List<String> = emptyList(),
    val jitenNotes: List<JitenGrammarNote> = emptyList(),
    val grammarPoints: List<GrammarPoint> = emptyList(),
    val characters: List<CharacterDetail> = emptyList(),
    val numeric: NumericCounterLookup.Match? = null,
    val labels: OfflineExplainLabels = OfflineExplainLabels(),
) {
    companion object
}

/**
 * Maps the word page's existing data holder onto [OfflineExplainInput]
 * without touching Android resources. Every input comes from types the word
 * page already holds: [WordDefinitionData] and [WordInSentence].
 */
fun OfflineExplainInput.Companion.fromWordData(
    data: WordDefinitionData,
    subject: WordInSentence,
    labels: OfflineExplainLabels = OfflineExplainLabels(),
): OfflineExplainInput = OfflineExplainInput(
    sentence = subject.sentence.text,
    word = data.word.ifBlank { subject.word },
    reading = data.reading ?: subject.reading,
    surfaces = subject.surfaces,
    languageCode = subject.sentence.sourceLang,
    senses = data.senses.map { sense ->
        OfflineSense(
            pos = sense.pos,
            definition = sense.definition,
            misc = sense.misc,
            imported = sense.imported,
        )
    },
    inflectedForms = data.inflectedForms,
    jitenGrammar = data.jitenGrammar,
    grammarPoints = data.sentenceGrammar,
    characters = data.characters,
    labels = labels,
)

/**
 * Every fixed phrase the offline explainer emits. The defaults are English;
 * pass a copy with localized strings and resolvers to localize the whole
 * output. No default contains an em dash or names another product.
 *
 * The resolver functions carry parameters whose meaning is fixed by the
 * default:
 *  - [posLabel] receives the sense's raw part-of-speech tokens.
 *  - [tagLabel] receives one inflection tag; [tagNote] returns its short note
 *    or null.
 *  - [particleRole] receives a Japanese particle and returns its role or null.
 *  - [aspectNote] receives a tagged form's tags and returns an aspect note or
 *    null.
 *  - [noFormAnalysis] receives the form in the sentence and the dictionary
 *    form.
 *  - [formNotInSentence] receives the form that was not found.
 *  - [moreSenses], [moreCharacters] and [moreGrammar] receive the hidden count.
 */
data class OfflineExplainLabels(
    val wordClass: String = "Word class",
    val dictionarySenses: String = "Dictionary senses",
    val inThisSentence: String = "In this sentence",
    val formBreakdown: String = "Form breakdown",
    val grammarInSentence: String = "Grammar in this sentence",
    val characters: String = "Kanji and hanzi",
    val numberAndCounter: String = "Number and counter",
    val caution: String = "Note",
    val noDictionaryEntry: String = "No dictionary entry was found for this word.",
    val fitsHere: String = "Fits here",
    val formation: String = "Formation",
    val onReading: String = "On",
    val kunReading: String = "Kun",
    val readings: String = "Readings",
    val strokes: String = "Strokes",
    val jlptLevel: String = "JLPT",
    val schoolGrade: String = "Grade",
    val numberKindLabel: String = "Kind",
    val numberKindNumber: String = "number",
    val numberKindCounter: String = "counter",
    val numberKindOrdinal: String = "ordinal",
    val counterWord: String = "Counter",
    val valueLabel: String = "Value",
    val predicateRole: String = "predicate of the sentence",
    val copulaPredicateRole: String = "predicate of the sentence with the copula",
    val ambiguousPotentialOrPassive: String =
        "られる here can be passive or potential. The sentence decides which one fits.",
    val casualOrDialectForm: String =
        "This ending is casual, slang or dialectal. Prefer the standard form in formal speech.",
    val emptyWord: String = "No word was given to explain.",
    val minimal: String = "Not enough local data is available to explain this word.",
    val unknownWordTitle: String = "Word",
    val posLabel: (List<String>) -> String = { defaultPosLabel(it) },
    val tagLabel: (InflectionTag) -> String = { defaultTagLabel(it) },
    val tagNote: (InflectionTag) -> String? = { defaultTagNote(it) },
    val particleRole: (String) -> String? = { defaultParticleRole(it) },
    val aspectNote: (List<InflectionTag>) -> String? = { defaultAspectNote(it) },
    val noFormAnalysis: (String, String) -> String = { surface, word ->
        "No form analysis is available for $surface. It may be an inflected or non-standard form of $word."
    },
    val formNotInSentence: (String) -> String = { form ->
        "The form $form does not appear in the sentence text."
    },
    val moreSenses: (Int) -> String = { count -> "...and $count more senses." },
    val moreCharacters: (Int) -> String = { count -> "...and $count more characters." },
    val moreGrammar: (Int) -> String = { count -> "...and $count more grammar points." },
) {
    companion object {
        /** The English defaults, named for callers that start from them. */
        val English: OfflineExplainLabels = OfflineExplainLabels()

        /** English label of one inflection tag, matching the app's strings. */
        fun defaultTagLabel(tag: InflectionTag): String = when (tag) {
            InflectionTag.NEGATIVE -> "Negative"
            InflectionTag.CAUSATIVE, InflectionTag.SHORT_CAUSATIVE -> "Causative"
            InflectionTag.PASSIVE -> "Passive"
            InflectionTag.POTENTIAL -> "Potential"
            InflectionTag.POTENTIAL_OR_PASSIVE -> "Potential or passive"
            InflectionTag.VOLITIONAL, InflectionTag.VOLITIONAL_SLANG -> "Volitional"
            InflectionTag.IMPERATIVE -> "Imperative"
            InflectionTag.CONTINUATIVE -> "Continuative"
            InflectionTag.KANSAI_BEN_NEGATIVE, InflectionTag.KANSAI_BEN_TE, InflectionTag.KANSAI_BEN_TA,
            InflectionTag.KANSAI_BEN_TARA, InflectionTag.KANSAI_BEN_TARI, InflectionTag.KANSAI_BEN_KU,
            InflectionTag.KANSAI_BEN_ADJ_TE, InflectionTag.KANSAI_BEN_ADJ_NEGATIVE -> "kansai-ben"
            InflectionTag.IMPERATIVE_NEGATIVE_SLANG -> "-んな"
            else -> tag.key
        }

        /** Short English note for one inflection tag, or null when none. */
        fun defaultTagNote(tag: InflectionTag): String? = when (tag) {
            InflectionTag.NEGATIVE -> "not: makes the word negative"
            InflectionTag.CAUSATIVE, InflectionTag.SHORT_CAUSATIVE -> "make or let someone do it"
            InflectionTag.PASSIVE -> "done to someone; also respectful speech"
            InflectionTag.POTENTIAL -> "can do it, be able to"
            InflectionTag.POTENTIAL_OR_PASSIVE -> "done to someone, or can do it: context decides"
            InflectionTag.VOLITIONAL, InflectionTag.VOLITIONAL_SLANG -> "let's do it; I think I will"
            InflectionTag.IMPERATIVE -> "a blunt order: do it"
            InflectionTag.CONTINUATIVE -> "the stem that joins another ending"
            InflectionTag.TE -> "links actions: and, then; also asks with 〜て下さい"
            InflectionTag.TA -> "happened before now, or is done"
            InflectionTag.MASU -> "the polite ending"
            InflectionTag.TAI -> "want to do it"
            InflectionTag.TARA -> "if, or when: once this has happened"
            InflectionTag.BA -> "if: when this holds, the rest follows"
            InflectionTag.TARI -> "things like: doing this, that and so on"
            InflectionTag.ZU -> "not, in writing; ずに means without doing"
            InflectionTag.NU -> "an old form of not, kept in set phrases"
            InflectionTag.N -> "not: ません is the polite negative"
            InflectionTag.SOU -> "looks like, or seems about to"
            InflectionTag.SUGIRU, InflectionTag.SUGIRU_KANJI -> "too much; overdo it"
            InflectionTag.NARA -> "if, or as for"
            InflectionTag.DESU -> "polite ending"
            InflectionTag.IRU -> "is doing / has done, after て"
            InflectionTag.SHIMAU, InflectionTag.CHAU, InflectionTag.CHIMAU -> "finish it; often regret it"
            InflectionTag.OKU -> "do it in advance"
            InflectionTag.MIRU -> "try doing it"
            InflectionTag.IKU, InflectionTag.KURU -> "go on doing / come to do"
            InflectionTag.AGERU, InflectionTag.KURERU, InflectionTag.MORAU, InflectionTag.YARU,
            InflectionTag.KUDASARU, InflectionTag.ITADAKU -> "helping verb: do for someone / receive"
            InflectionTag.NASAI -> "please do it"
            else -> null
        }

        /** English part-of-speech label for raw tokens, mirrors the app POS strings. */
        fun defaultPosLabel(tokens: List<String>): String =
            tokens.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { token -> PosVocabulary.canonical(token)?.let(::englishPos) ?: token }
                .distinct()
                .joinToString(" · ")

        /** Short English role of one Japanese particle, or null when unknown. */
        fun defaultParticleRole(particle: String): String? = when (particle.trim()) {
            "は" -> "marks the topic (as for ...); it does not mark the subject."
            "が" -> "marks the subject: the one that is, exists, does or has the quality."
            "を" -> "marks the direct object of the verb."
            "に" -> "marks a target, destination, time or recipient."
            "で" -> "marks where or how something is done, or the means used."
            "と" -> "marks with or and, or quotes what follows."
            "も" -> "means also or even."
            "の" -> "links two nouns (possession or description)."
            "へ" -> "marks a direction or destination."
            "から" -> "marks a starting point or source (from)."
            "まで" -> "marks an end point (until or as far as)."
            "より" -> "marks a comparison (than) or a formal from."
            "や" -> "lists nouns (and so on)."
            "か" -> "marks a question or an alternative (or)."
            "ね" -> "seeks agreement at the end of a sentence."
            "よ" -> "adds emphasis or new information at the end of a sentence."
            "ぞ" -> "adds strong emphasis, often masculine or rough."
            "わ" -> "adds mild emphasis or feeling at the end of a sentence."
            "な" -> "adds emphasis or feeling at the end of a sentence; after a verb it can mean do not in casual speech."
            "って" -> "a casual quoting or topic particle (said that, as for)."
            "ばかり" -> "means only or just, or about."
            "だけ" -> "means only or just."
            "しか" -> "means only, with a negative predicate."
            "ながら" -> "means while doing."
            "には" -> "marks a target or location as the topic (に + は)."
            "では" -> "marks a place or means as the topic (で + は)."
            "とは" -> "marks a definition or topic (と + は)."
            "へは" -> "marks a direction as the topic (へ + は)."
            else -> null
        }

        /** Short English aspect note for a tagged form, or null when none applies. */
        fun defaultAspectNote(tags: List<InflectionTag>): String? {
            val set = tags.toSet()
            return when {
                InflectionTag.IRU in set -> "ている: ongoing action or resulting state."
                InflectionTag.SHIMAU in set || InflectionTag.CHAU in set || InflectionTag.CHIMAU in set ->
                    "てしまう: finish it, often with regret."
                InflectionTag.OKU in set -> "ておく: do it in advance."
                InflectionTag.MIRU in set -> "てみる: try doing it."
                InflectionTag.IKU in set || InflectionTag.KURU in set -> "ていく / てくる: go on doing or come to do."
                InflectionTag.TAI in set -> "たい: want to do it."
                InflectionTag.SOU in set -> "そう: looks like or seems about to."
                InflectionTag.SUGIRU in set || InflectionTag.SUGIRU_KANJI in set -> "すぎる: too much."
                else -> null
            }
        }

        private fun englishPos(code: PosCode): String = when (code) {
            PosCode.NOUN -> "Noun"
            PosCode.PRONOUN -> "Pronoun"
            PosCode.VERB -> "Verb"
            PosCode.ADJECTIVE -> "Adjective"
            PosCode.ADVERB -> "Adverb"
            PosCode.PARTICLE -> "Particle"
            PosCode.CONJUNCTION -> "Conjunction"
            PosCode.INTERJECTION -> "Interjection"
            PosCode.PREPOSITION -> "Preposition"
            PosCode.POSTPOSITION -> "Postposition"
            PosCode.DETERMINER -> "Determiner"
            PosCode.ARTICLE -> "Article"
            PosCode.PREFIX -> "Prefix"
            PosCode.SUFFIX -> "Suffix"
            PosCode.COUNTER -> "Counter"
            PosCode.NUMERAL -> "Numeral"
            PosCode.EXPRESSION -> "Expression"
            PosCode.PHRASE -> "Phrase"
            PosCode.PROVERB -> "Proverb"
            PosCode.ABBREVIATION -> "Abbreviation"
            PosCode.CONTRACTION -> "Contraction"
            PosCode.AUXILIARY -> "Auxiliary"
            PosCode.TRANSITIVE -> "Transitive"
            PosCode.INTRANSITIVE -> "Intransitive"
            PosCode.COPULA -> "Copula"
            PosCode.UNCLASSIFIED -> "Unclassified"
            PosCode.SURU_VERB -> "Suru verb"
            PosCode.SU_VERB -> "Su verb"
            PosCode.KURU_VERB -> "Kuru verb"
            PosCode.ZURU_VERB -> "Zuru verb"
            PosCode.ICHIDAN_VERB -> "Ichidan verb"
            PosCode.ICHIDAN_VERB_SPECIAL -> "Ichidan verb (special)"
            PosCode.GODAN_VERB -> "Godan verb"
            PosCode.GODAN_VERB_SPECIAL -> "Godan verb (special)"
            PosCode.GODAN_VERB_IRREGULAR -> "Godan verb (irregular)"
            PosCode.NIDAN_VERB -> "Nidan verb"
            PosCode.YODAN_VERB -> "Yodan verb"
            PosCode.NU_VERB -> "Nu verb"
            PosCode.RI_VERB -> "Ri verb"
            PosCode.I_ADJECTIVE -> "I-adjective"
            PosCode.NA_ADJECTIVE -> "Na-adjective"
            PosCode.NO_ADJECTIVE -> "No-adjective"
            PosCode.TARU_ADJECTIVE -> "Taru-adjective"
            PosCode.KU_ADJECTIVE -> "Ku-adjective"
            PosCode.SHIKU_ADJECTIVE -> "Shiku-adjective"
            PosCode.NARI_ADJECTIVE -> "Nari-adjective"
            PosCode.PRENOMINAL -> "Prenominal"
            PosCode.TO_ADVERB -> "To-adverb"
        }
    }
}

/**
 * Deterministic, offline "how is this word used here" explainer. It uses
 * only the data passed in [OfflineExplainInput] plus the app's bundled local
 * tables ([NumericCounterLookup], [ChineseGrammarDatabase], part-of-speech
 * and inflection labels). No network, no model, no invented facts: every
 * line comes from a sense, an inflection tag, a parser note, a grammar
 * point, a character entry, a numeric match or a cited particle/aspect
 * heuristic. [build] never throws and always returns at least one line.
 */
object OfflineExplain {

    private const val MAX_SENSES = 3
    private const val MAX_SENSE_CHARS = 180
    private const val MAX_FORMS = 3
    private const val MAX_JITEN_GROUPS = 4
    private const val MAX_GRAMMAR = 3
    private const val MAX_CHARACTERS = 4
    private const val NUMERIC_CONTEXT = 32

    private val WHITESPACE = Regex("\\s+")
    private val PAREN_CONTENT = Regex("[（(][^）)]*[）)]")
    private val SENTENCE_PUNCT = "。．.!！?？…、,」』）)】〉》\"'".toSet()
    private val FINAL_PARTICLES = listOf("ね", "よ", "な", "わ", "ぞ", "か", "の")
    private val POLITE_VERB_ENDINGS = listOf("ませんでした", "ましょう", "ました", "ません", "ます", "まして")
    private val COPULA_FORMS = listOf(
        "じゃありませんでした", "ではありませんでした", "じゃなかった", "ではなかった",
        "じゃありません", "ではありません", "じゃない", "ではない", "だった", "でした", "です", "だ",
    )
    private val FOLLOWING_PARTICLES = listOf(
        "ばかり", "ながら", "だけ", "しか", "から", "まで", "より", "って", "には", "では", "とは", "へは",
        "は", "が", "を", "に", "で", "と", "も", "の", "へ", "や", "か", "ね", "よ", "ぞ", "わ",
    )
    private val PARTICLE_WORDS = setOf(
        "は", "が", "を", "に", "で", "と", "も", "の", "へ", "や", "か", "ね", "よ", "ぞ", "わ", "な",
        "から", "まで", "より", "って", "ばかり", "だけ", "しか", "ながら", "には", "では", "とは", "へは",
    )

    private enum class Lang { JAPANESE, CHINESE_SIMPLIFIED, CHINESE_TRADITIONAL, KOREAN, OTHER }

    private enum class WordKind { VERB, I_ADJECTIVE, NA_ADJECTIVE, NOUN }

    private data class IndexedSense(val index: Int, val sense: OfflineSense)

    private data class Occurrence(val form: String, val index: Int)

    private data class JitenGroup(val surface: String, val base: String, val lines: List<String>)

    /**
     * The offline explanation for [input]. Missing pieces simply drop their
     * section; blank input returns a one-line notice, and an unexpected
     * failure returns the same minimal notice instead of throwing.
     */
    fun build(input: OfflineExplainInput): OfflineExplanation =
        runCatching { explain(input) }.getOrElse { failureFallback(input) }

    private fun failureFallback(input: OfflineExplainInput): OfflineExplanation {
        val labels = input.labels
        val line = sanitize(labels.minimal).ifBlank { "Not enough local data is available to explain this word." }
        val title = sanitize(input.word).ifBlank {
            input.reading?.let(::sanitize).orEmpty().ifBlank {
                sanitize(labels.unknownWordTitle).ifBlank { "Word" }
            }
        }
        return OfflineExplanation(title, listOf(line), line)
    }

    private fun explain(input: OfflineExplainInput): OfflineExplanation {
        val labels = input.labels
        val lang = languageOf(input.languageCode)
        val rawWord = input.word.trim()
        val rawReading = input.reading?.trim()?.takeIf { it.isNotEmpty() }
        val word = sanitize(rawWord)
        val reading = rawReading?.let { sanitize(it) }?.takeIf { it.isNotEmpty() && it != word }
        val sentenceRaw = input.sentence.trim()
        val rawSurfaces = input.surfaces.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        val title = when {
            word.isNotEmpty() && reading != null -> "$word ($reading)"
            word.isNotEmpty() -> word
            reading != null -> reading
            else -> sanitize(labels.unknownWordTitle).ifBlank { "Word" }
        }

        val displayableSenses = input.senses.mapIndexedNotNull { index, sense ->
            if (sense.definition.isBlank()) null else IndexedSense(index, sense)
        }
        val builtInSenses = displayableSenses.filter { !it.sense.imported }
        val posTokens = builtInSenses.flatMap { it.sense.pos }
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        val forms = buildForms(input, rawSurfaces, rawWord)
        val jitenGroups = buildJitenGroups(input)
        val allJitenLines = jitenGroups.flatMap { it.lines }
        val inferredKind = kindFromJitenLines(allJitenLines) ?: posTokens.mapNotNull { kindOfToken(it) }.firstOrNull()
        val hasDictionarySenses = input.senses.any { it.definition.isNotBlank() }
        val numeric = resolveNumeric(input, lang, rawWord, rawSurfaces, sentenceRaw, hasDictionarySenses)

        val sections = ArrayList<OfflineSection>()
        var fittedSenseIndex: Int? = null

        // Word class: dictionary POS first, then a parser class line, then numeric class.
        val classText = when {
            posTokens.isNotEmpty() -> sanitize(labels.posLabel(posTokens))
            else -> {
                val jitenClass = classTokenFromJiten(allJitenLines)
                when {
                    jitenClass != null -> sanitize(labels.posLabel(listOf(jitenClass)))
                    numeric != null -> sanitize(labels.posLabel(numericPosTokens(numeric)))
                    else -> ""
                }
            }
        }
        if (classText.isNotBlank()) {
            addSection(sections, OfflineSectionKind.WORD_CLASS, labels.wordClass, listOf(classText))
        }

        // Dictionary senses, built-in rows first, then the sense that fits the form.
        if (displayableSenses.isNotEmpty()) {
            val ordered = builtInSenses + displayableSenses.filter { it.sense.imported }
            val shown = ordered.take(MAX_SENSES)
            val senseLines = ArrayList<String>()
            for (item in shown) senseLines.add(renderSense(item.sense, item.index, labels))
            val remaining = ordered.size - shown.size
            if (remaining > 0) senseLines.add(sanitize(labels.moreSenses(remaining)))
            val fit = chooseFittedSense(ordered, inferredKind)
            if (fit != null) {
                fittedSenseIndex = fit.index
                senseLines.add("${sanitize(labels.fitsHere)}: ${renderSense(fit.sense, fit.index, labels)}")
            }
            addSection(sections, OfflineSectionKind.DICTIONARY_SENSES, labels.dictionarySenses, senseLines)
        } else if (numeric == null && (word.isNotEmpty() || reading != null)) {
            val line = sanitize(labels.noDictionaryEntry).ifBlank {
                "No dictionary entry was found for this word."
            }
            addSection(sections, OfflineSectionKind.DICTIONARY_SENSES, labels.dictionarySenses, listOf(line))
        }

        val occurrence = findOccurrence(sentenceRaw, rawSurfaces, forms, rawWord, rawReading)

        // Japanese sentence-role heuristics: predicate, attached particle, aspect.
        if (lang == Lang.JAPANESE && sentenceRaw.isNotEmpty() && (rawWord.isNotEmpty() || rawSurfaces.isNotEmpty())) {
            val roleLines = sentenceRoleLines(
                rawWord, rawSurfaces, forms, occurrence, sentenceRaw, inferredKind, labels,
            )
            if (roleLines.isNotEmpty()) {
                addSection(sections, OfflineSectionKind.SENTENCE_ROLE, labels.inThisSentence, roleLines)
            }
        }

        val inflectionLines = inflectionLines(word, forms, jitenGroups, labels)
        if (inflectionLines.isNotEmpty()) {
            addSection(sections, OfflineSectionKind.INFLECTION, labels.formBreakdown, inflectionLines)
        }

        val grammarLines = grammarLines(input, lang, sentenceRaw, rawSurfaces, forms, rawWord, rawReading, labels)
        if (grammarLines.isNotEmpty()) {
            addSection(sections, OfflineSectionKind.SENTENCE_GRAMMAR, labels.grammarInSentence, grammarLines)
        }

        val characterLines = characterLines(input.characters, rawReading, labels)
        if (characterLines.isNotEmpty()) {
            addSection(sections, OfflineSectionKind.CHARACTERS, labels.characters, characterLines)
        }

        if (numeric != null) {
            val numericLines = numericLines(numeric, labels)
            if (numericLines.isNotEmpty()) {
                addSection(sections, OfflineSectionKind.NUMBER, labels.numberAndCounter, numericLines)
            }
        }

        // Cautions: only when the form itself is unanalysed, ambiguous, casual or absent.
        var uncertain = false
        val cautions = LinkedHashSet<String>()
        val analyzed = forms.any { it.tags.isNotEmpty() } || jitenGroups.any { it.lines.isNotEmpty() || it.base.isNotEmpty() }
        if (lang == Lang.JAPANESE || lang == Lang.KOREAN) {
            val differing = rawSurfaces.firstOrNull { it != rawWord && it != rawReading }
            if (differing != null && !analyzed) {
                val line = sanitize(labels.noFormAnalysis(sanitize(differing), word.ifBlank { sanitize(rawWord) }))
                if (line.isNotBlank()) {
                    cautions.add(line)
                    uncertain = true
                }
            }
        }
        val allTags = forms.flatMap { it.tags }.toSet()
        val jitenLower = allJitenLines.joinToString("\n").lowercase(Locale.ROOT)
        val looksPassiveOrPotential = InflectionTag.POTENTIAL_OR_PASSIVE in allTags ||
            jitenLower.contains("passive or potential") || jitenLower.contains("passive/potential") ||
            jitenLower.contains("potential or passive")
        if (looksPassiveOrPotential) {
            val line = sanitize(labels.ambiguousPotentialOrPassive)
            if (line.isNotBlank()) {
                cautions.add(line)
                uncertain = true
            }
        }
        val looksCasual = forms.any { form -> form.tags.any { isCasualOrDialect(it) } } ||
            jitenLower.contains("kansai-ben") || jitenLower.contains("slang")
        if (looksCasual) {
            val line = sanitize(labels.casualOrDialectForm)
            if (line.isNotBlank()) {
                cautions.add(line)
                uncertain = true
            }
        }
        if (sentenceRaw.isNotEmpty() && rawSurfaces.isNotEmpty()) {
            val candidates = (rawSurfaces + forms.map { it.surface.trim() } +
                listOfNotNull(rawWord.takeIf { it.isNotEmpty() }, rawReading)).distinct()
            if (candidates.none { sentenceRaw.contains(it) }) {
                val line = sanitize(labels.formNotInSentence(sanitize(rawSurfaces.first())))
                if (line.isNotBlank()) {
                    cautions.add(line)
                    uncertain = true
                }
            }
        }
        if (cautions.isNotEmpty()) {
            addSection(sections, OfflineSectionKind.CAUTION, labels.caution, cautions.toList())
        }

        if (sections.isEmpty()) {
            val empty = sanitize(labels.emptyWord).ifBlank { "No word was given to explain." }
            val minimal = sanitize(labels.minimal).ifBlank {
                "Not enough local data is available to explain this word."
            }
            val line = if (word.isEmpty() && reading == null) empty else minimal
            return OfflineExplanation(title, listOf(line), line)
        }
        return explanationOf(title, sections, fittedSenseIndex, uncertain)
    }

    private fun explanationOf(
        title: String,
        sections: List<OfflineSection>,
        fittedSenseIndex: Int?,
        uncertain: Boolean,
    ): OfflineExplanation {
        val flat = ArrayList<String>()
        for (section in sections) {
            if (section.heading.isNotBlank()) flat.add(section.heading)
            flat.addAll(section.lines)
        }
        return OfflineExplanation(
            title = title,
            lines = flat,
            detail = flat.joinToString("\n").ifEmpty { null },
            sections = sections,
            fittedSenseIndex = fittedSenseIndex,
            uncertain = uncertain,
        )
    }

    private fun addSection(
        out: MutableList<OfflineSection>,
        kind: OfflineSectionKind,
        heading: String,
        lines: List<String>,
    ) {
        val cleaned = lines.map(::sanitize).filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return
        out.add(OfflineSection(kind, sanitize(heading), cleaned))
    }

    private fun renderSense(sense: OfflineSense, index: Int, labels: OfflineExplainLabels): String {
        val definition = shorten(sanitize(sense.definition), MAX_SENSE_CHARS)
        val posTokens = sense.pos.map { it.trim() }.filter { it.isNotEmpty() }
        val posText = when {
            posTokens.isEmpty() -> ""
            sense.imported -> sanitize(posTokens.joinToString(" · "))
            else -> sanitize(labels.posLabel(posTokens))
        }
        return buildString {
            append(index + 1).append(". ")
            if (posText.isNotEmpty()) append("(").append(posText).append(") ")
            append(definition)
        }
    }

    private fun shorten(text: String, max: Int): String {
        if (text.length <= max) return text
        var cut = max
        val space = text.lastIndexOf(' ', max)
        if (space > max / 2) cut = space
        return text.substring(0, cut).trimEnd(' ', ',', ';', ':', '-') + "..."
    }

    private fun chooseFittedSense(ordered: List<IndexedSense>, inferredKind: WordKind?): IndexedSense? {
        if (ordered.isEmpty()) return null
        val preferred = ordered.filter { !it.sense.imported }.ifEmpty { ordered }
        if (inferredKind != null) {
            val match = preferred.firstOrNull { kindOfSense(it.sense) == inferredKind }
            if (match != null) return match
        }
        if (preferred.size == 1) return preferred.first()
        val kinds = preferred.mapNotNull { kindOfSense(it.sense) }.distinct()
        if (kinds.size == 1) return preferred.firstOrNull { kindOfSense(it.sense) == kinds.first() }
        return null
    }

    private fun kindOfSense(sense: OfflineSense): WordKind? =
        sense.pos.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { kindOfToken(it) }
            .firstOrNull()

    private fun kindOfToken(token: String): WordKind? {
        val code = PosVocabulary.canonical(token)
        if (code != null) {
            return when (code) {
                PosCode.VERB, PosCode.SURU_VERB, PosCode.SU_VERB, PosCode.KURU_VERB, PosCode.ZURU_VERB,
                PosCode.ICHIDAN_VERB, PosCode.ICHIDAN_VERB_SPECIAL, PosCode.GODAN_VERB,
                PosCode.GODAN_VERB_SPECIAL, PosCode.GODAN_VERB_IRREGULAR, PosCode.NIDAN_VERB,
                PosCode.YODAN_VERB, PosCode.NU_VERB, PosCode.RI_VERB -> WordKind.VERB
                PosCode.I_ADJECTIVE, PosCode.KU_ADJECTIVE, PosCode.SHIKU_ADJECTIVE -> WordKind.I_ADJECTIVE
                PosCode.NA_ADJECTIVE, PosCode.ADJECTIVE, PosCode.NARI_ADJECTIVE, PosCode.TARU_ADJECTIVE ->
                    WordKind.NA_ADJECTIVE
                PosCode.NOUN, PosCode.PRONOUN, PosCode.COUNTER, PosCode.NUMERAL, PosCode.NO_ADJECTIVE,
                PosCode.PRENOMINAL -> WordKind.NOUN
                else -> null
            }
        }
        val p = token.trim().lowercase(Locale.ROOT)
        return when {
            p == "adj-i" || p == "adj-ix" || p.contains("i-adjective") ||
                p.contains("adjective (keiyoushi)") || p.contains("形容詞") || p.contains("形-い") ||
                (p.contains("adjective") && !p.contains("na-adjective") &&
                    !p.contains("adjectival noun") && !p.contains("形状詞") && !p.contains("形-な")) ->
                WordKind.I_ADJECTIVE
            p == "adj-na" || p.contains("na-adjective") || p.contains("adjectival noun") ||
                p.contains("形状詞") || p.contains("形-な") -> WordKind.NA_ADJECTIVE
            p == "v1" || p == "v1-s" || p.startsWith("v5") || p.startsWith("vs-") || p == "vs" ||
                p == "vk" || p == "vz" || p.startsWith("v-") || p == "aux-v" || p.contains("verb") ||
                p.contains("godan") || p.contains("ichidan") || p.contains("動詞") ||
                p.contains("する") || p.contains("来る") -> WordKind.VERB
            p == "n" || p.startsWith("n-") || p == "pn" || p == "ctr" || p.contains("noun") ||
                p.contains("名詞") || p.contains("pronoun") || p.contains("代名詞") ||
                p.contains("counter") || p.contains("助数詞") -> WordKind.NOUN
            else -> null
        }
    }

    private fun buildForms(
        input: OfflineExplainInput,
        rawSurfaces: List<String>,
        rawWord: String,
    ): List<InflectedForm> {
        val out = ArrayList<InflectedForm>()
        val seen = HashSet<InflectedForm>()
        fun add(form: InflectedForm) {
            if (form.surface.isBlank() && form.tags.isEmpty() && form.paradigm == null) return
            if (seen.add(form)) out.add(form)
        }
        input.inflectedForms.forEach(::add)
        if (out.none { it.tags.isNotEmpty() } && (input.deinflection.isNotEmpty() || input.tokenTags.isNotEmpty())) {
            add(InflectedForm(rawSurfaces.firstOrNull() ?: rawWord, input.deinflection + input.tokenTags))
        }
        return out
    }

    private fun buildJitenGroups(input: OfflineExplainInput): List<JitenGroup> {
        val structured = LinkedHashMap<Pair<String, String>, MutableList<String>>()
        val rawLines = LinkedHashSet<String>()

        fun usableLine(line: String): Boolean = line.isNotEmpty() && line.any { it.isLetterOrDigit() }

        fun addGroup(surfaceRaw: String, baseRaw: String, lineRaw: String) {
            val surface = sanitize(surfaceRaw)
            val base = sanitize(baseRaw)
            val line = sanitize(lineRaw)
            if (surface.isEmpty() && base.isEmpty()) {
                if (usableLine(line)) rawLines.add(line)
                return
            }
            val list = structured.getOrPut(surface to base) { ArrayList() }
            if (usableLine(line) && line !in list) list.add(line)
        }

        fun parseRecord(raw: String) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return
            val arrow = trimmed.indexOf(" → ")
            if (arrow > 0) {
                val surface = trimmed.substring(0, arrow).trim()
                val rest = trimmed.substring(arrow + 3)
                val dot = rest.indexOf(" · ")
                if (dot >= 0) {
                    addGroup(surface, rest.substring(0, dot), rest.substring(dot + 3))
                    return
                }
                val base = rest.trim()
                if (surface.isNotEmpty() && base.isNotEmpty()) {
                    addGroup(surface, base, "")
                    return
                }
            }
            val line = sanitize(trimmed)
            if (usableLine(line)) rawLines.add(line)
        }

        input.jitenGrammar.forEach(::parseRecord)
        for (note in input.jitenNotes) {
            val lines = note.lines.map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) addGroup(note.surface, note.base, "")
            else lines.forEach { addGroup(note.surface, note.base, it) }
        }

        val out = ArrayList<JitenGroup>()
        for ((key, lines) in structured) out.add(JitenGroup(key.first, key.second, lines.toList()))
        for (line in rawLines) out.add(JitenGroup("", "", listOf(line)))
        return out
    }

    private fun kindFromJitenLines(lines: List<String>): WordKind? {
        var best: WordKind? = null
        for (raw in lines) {
            val l = raw.lowercase(Locale.ROOT)
            when {
                l.contains("i-adjective") || l.contains("adjective (keiyoushi)") -> return WordKind.I_ADJECTIVE
                l.contains("na-adjective") || l.contains("adjectival noun") -> return WordKind.NA_ADJECTIVE
                l.contains("verb") || l.contains("godan") || l.contains("ichidan") -> if (best == null) best = WordKind.VERB
                l == "noun" || l.startsWith("noun (") -> if (best == null) best = WordKind.NOUN
            }
        }
        return best
    }

    private fun classTokenFromJiten(lines: List<String>): String? {
        for (raw in lines) {
            val l = raw.lowercase(Locale.ROOT)
            when {
                l.contains("i-adjective") || l.contains("adjective (keiyoushi)") -> return "i-adjective"
                l.contains("na-adjective") || l.contains("adjectival noun") -> return "na-adjective"
                l.contains("ichidan verb") -> return "ichidan verb"
                l.contains("godan verb") -> return "godan verb"
                l.contains("suru verb") -> return "suru verb"
                l.contains("kuru verb") -> return "kuru verb"
                l == "noun" || l.startsWith("noun (") -> return "noun"
            }
        }
        return null
    }

    private fun numericPosTokens(match: NumericCounterLookup.Match): List<String> = when (match.kind) {
        NumericCounterLookup.Kind.NUMBER -> listOf("numeric")
        NumericCounterLookup.Kind.COUNTER -> listOf("numeric", "counter")
        NumericCounterLookup.Kind.ORDINAL -> if (match.counter != null) listOf("numeric", "counter") else listOf("numeric")
    }

    private fun resolveNumeric(
        input: OfflineExplainInput,
        lang: Lang,
        rawWord: String,
        rawSurfaces: List<String>,
        sentenceRaw: String,
        hasDictionarySenses: Boolean,
    ): NumericCounterLookup.Match? {
        input.numeric?.let { return it }
        if (lang != Lang.JAPANESE || hasDictionarySenses) return null
        val surface = rawSurfaces.firstOrNull() ?: rawWord.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val idx = if (sentenceRaw.isNotEmpty()) sentenceRaw.indexOf(surface) else -1
            if (idx >= 0) {
                val before = sentenceRaw.substring(0, idx).takeLast(NUMERIC_CONTEXT)
                val after = sentenceRaw.substring(minOf(sentenceRaw.length, idx + surface.length)).take(NUMERIC_CONTEXT)
                NumericCounterLookup.lookup(surface, before, after)
            } else {
                NumericCounterLookup.lookup(surface)
            }
        }.getOrNull()
    }

    private fun findOccurrence(
        sentenceRaw: String,
        rawSurfaces: List<String>,
        forms: List<InflectedForm>,
        rawWord: String,
        rawReading: String?,
    ): Occurrence? {
        if (sentenceRaw.isEmpty()) return null
        val candidates = buildList {
            addAll(rawSurfaces)
            addAll(forms.map { it.surface.trim() }.filter { it.isNotEmpty() })
            if (rawWord.isNotEmpty()) add(rawWord)
            if (!rawReading.isNullOrEmpty()) add(rawReading)
        }.distinct()
        for (form in candidates) {
            val idx = sentenceRaw.indexOf(form)
            if (idx >= 0) return Occurrence(form, idx)
        }
        return null
    }

    private fun sentenceRoleLines(
        rawWord: String,
        rawSurfaces: List<String>,
        forms: List<InflectedForm>,
        occurrence: Occurrence?,
        sentenceRaw: String,
        kind: WordKind?,
        labels: OfflineExplainLabels,
    ): List<String> {
        val out = ArrayList<String>()
        val particleWord = (rawSurfaces.firstOrNull() ?: rawWord).takeIf { it.isNotEmpty() && it in PARTICLE_WORDS }
        if (particleWord != null) {
            val role = labels.particleRole(particleWord)?.let(::sanitize)
            if (!role.isNullOrBlank()) out.add("${sanitize(particleWord)}: $role")
            return out
        }
        if (occurrence == null) return out
        val form = occurrence.form
        val formClean = sanitize(form)
        val after = sentenceRaw.substring(occurrence.index + form.length)
        val afterTrim = after.trimStart()
        var predicateFound = false
        when (kind) {
            WordKind.VERB -> {
                if (endsSentence(after)) {
                    out.add("$formClean: ${sanitize(labels.predicateRole)}")
                    predicateFound = true
                } else {
                    val aux = POLITE_VERB_ENDINGS.firstOrNull { afterTrim.startsWith(it) }
                    if (aux != null && endsSentence(afterTrim.removePrefix(aux))) {
                        out.add("$formClean + ${sanitize(aux)}: ${sanitize(labels.predicateRole)}")
                        predicateFound = true
                    }
                }
            }
            WordKind.I_ADJECTIVE -> {
                if (endsSentence(after)) {
                    out.add("$formClean: ${sanitize(labels.predicateRole)}")
                    predicateFound = true
                } else if (afterTrim.startsWith("です") && endsSentence(afterTrim.removePrefix("です"))) {
                    out.add("$formClean + です: ${sanitize(labels.predicateRole)}")
                    predicateFound = true
                }
            }
            WordKind.NOUN, WordKind.NA_ADJECTIVE -> {
                val copula = leadingCopula(afterTrim)
                if (copula != null && endsSentence(afterTrim.removePrefix(copula))) {
                    out.add("$formClean + ${sanitize(copula)}: ${sanitize(labels.copulaPredicateRole)}")
                    predicateFound = true
                }
            }
            null -> Unit
        }
        if (!predicateFound) {
            val particle = followingParticle(afterTrim)
            if (particle != null) {
                val role = labels.particleRole(particle)?.let(::sanitize)
                if (!role.isNullOrBlank()) out.add("$formClean + ${sanitize(particle)}: $role")
            }
        }
        val aspectTags = (forms.firstOrNull { it.surface.trim() == form && it.tags.isNotEmpty() }
            ?: forms.firstOrNull { it.tags.isNotEmpty() })?.tags
        if (aspectTags != null) {
            val aspect = labels.aspectNote(aspectTags)?.let(::sanitize)
            if (!aspect.isNullOrBlank()) out.add(aspect)
        }
        return out
    }

    private fun endsSentence(after: String): Boolean {
        var t = after.trim()
        var changed = true
        while (changed && t.isNotEmpty()) {
            changed = false
            val particle = FINAL_PARTICLES.firstOrNull { t.startsWith(it) }
            if (particle != null) {
                t = t.removePrefix(particle).trim()
                changed = true
            }
        }
        return t.all { it in SENTENCE_PUNCT || it.isWhitespace() }
    }

    private fun leadingCopula(afterTrim: String): String? = COPULA_FORMS.firstOrNull { afterTrim.startsWith(it) }

    private fun followingParticle(afterTrim: String): String? {
        if (afterTrim.isEmpty()) return null
        if (afterTrim.startsWith("です") || afterTrim.startsWith("では") || afterTrim.startsWith("じゃ") ||
            afterTrim.startsWith("だった") || afterTrim.startsWith("でした") || afterTrim.startsWith("だ")
        ) {
            return null
        }
        val particle = FOLLOWING_PARTICLES.firstOrNull { afterTrim.startsWith(it) } ?: return null
        if (particle == "で") {
            val rest = afterTrim.removePrefix("で").trim()
            if (rest.isEmpty() || rest.all { it in SENTENCE_PUNCT }) return null
        }
        return particle
    }

    private fun inflectionLines(
        word: String,
        forms: List<InflectedForm>,
        jitenGroups: List<JitenGroup>,
        labels: OfflineExplainLabels,
    ): List<String> {
        val lines = ArrayList<String>()
        val seen = HashSet<String>()
        fun add(raw: String) {
            val clean = sanitize(raw)
            if (clean.isNotEmpty() && seen.add(clean)) lines.add(clean)
        }
        val withTags = forms.filter { it.tags.isNotEmpty() }.distinctBy { it.surface.trim() to it.tags }
        for (form in withTags.take(MAX_FORMS)) {
            val surface = sanitize(form.surface).ifBlank { word }
            val tags = form.tags.distinct()
            val chain = tags.joinToString(" « ") { sanitize(labels.tagLabel(it)) }
            add(if (surface.isNotEmpty()) "$surface · $chain" else chain)
            val notes = tags.mapNotNull { tag ->
                val note = labels.tagNote(tag)?.let(::sanitize)?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                "${sanitize(labels.tagLabel(tag))}: $note"
            }.distinct()
            if (notes.isNotEmpty()) add(notes.joinToString("; "))
        }
        for (group in jitenGroups.take(MAX_JITEN_GROUPS)) {
            val surface = sanitize(group.surface)
            val base = sanitize(group.base)
            val body = group.lines.map(::sanitize).filter { it.isNotEmpty() }.joinToString(" → ")
            val line = when {
                surface.isNotEmpty() && base.isNotEmpty() ->
                    if (body.isNotEmpty()) "$surface → $base: $body" else "$surface → $base"
                base.isNotEmpty() -> if (body.isNotEmpty()) "$base: $body" else base
                surface.isNotEmpty() -> if (body.isNotEmpty()) "$surface: $body" else surface
                else -> body
            }
            add(line)
        }
        return lines
    }

    private fun grammarLines(
        input: OfflineExplainInput,
        lang: Lang,
        sentenceRaw: String,
        rawSurfaces: List<String>,
        forms: List<InflectedForm>,
        rawWord: String,
        rawReading: String?,
        labels: OfflineExplainLabels,
    ): List<String> {
        var points = input.grammarPoints
        if (points.isEmpty() && sentenceRaw.isNotEmpty() &&
            (lang == Lang.CHINESE_SIMPLIFIED || lang == Lang.CHINESE_TRADITIONAL)
        ) {
            points = runCatching {
                ChineseGrammarDatabase.matchSentence(
                    sentenceRaw,
                    4,
                    preferTraditional = lang == Lang.CHINESE_TRADITIONAL,
                )
            }.getOrDefault(emptyList())
        }
        val valid = points.filter { it.pattern.isNotBlank() || it.meaning.isNotBlank() }
        if (valid.isEmpty()) return emptyList()
        val occurrence = findOccurrence(sentenceRaw, rawSurfaces, forms, rawWord, rawReading)
        val formList = (rawSurfaces + forms.map { it.surface.trim() } + listOfNotNull(rawWord, rawReading))
            .filter { it.isNotEmpty() }.distinct()
        val ranked = valid.withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<GrammarPoint>> {
                    grammarRelevance(it.value, sentenceRaw, formList, occurrence?.index)
                }.thenBy { it.index }
            )
            .map { it.value }
        val lines = ArrayList<String>()
        for (point in ranked.take(MAX_GRAMMAR)) {
            val pattern = sanitize(point.pattern)
            val meaning = sanitize(point.meaning)
            val level = sanitize(point.level)
            val head = buildString {
                if (pattern.isNotEmpty()) append(pattern) else append(meaning)
                if (level.isNotEmpty()) append(" (").append(level).append(")")
                if (meaning.isNotEmpty() && pattern.isNotEmpty()) append(" · ").append(meaning)
            }
            if (head.isNotBlank()) lines.add(head)
            val formation = sanitize(point.formation)
            if (formation.isNotBlank()) lines.add("${sanitize(labels.formation)}: $formation")
        }
        val remaining = ranked.size - minOf(MAX_GRAMMAR, ranked.size)
        if (remaining > 0) {
            val more = sanitize(labels.moreGrammar(remaining))
            if (more.isNotBlank()) lines.add(more)
        }
        return lines
    }

    private fun grammarRelevance(
        point: GrammarPoint,
        sentenceRaw: String,
        forms: List<String>,
        occurrenceIndex: Int?,
    ): Int {
        var score = 0
        val anchor = point.anchor.trim()
        if (anchor.isNotEmpty()) {
            if (forms.any { it == anchor || it.contains(anchor) || anchor.contains(it) }) score += 4
            if (occurrenceIndex != null) {
                val at = sentenceRaw.indexOf(anchor, occurrenceIndex)
                val span = (forms.maxOfOrNull { it.length } ?: 0) + anchor.length + 4
                if (at in occurrenceIndex until (occurrenceIndex + span)) score += 2
            }
        }
        val core = corePattern(point.pattern)
        if (core.isNotEmpty()) {
            if (forms.any { it.contains(core) }) {
                score += 3
            } else if (occurrenceIndex != null) {
                val formLen = forms.firstOrNull()?.length ?: 0
                val end = minOf(sentenceRaw.length, occurrenceIndex + formLen + 8)
                if (occurrenceIndex <= end && sentenceRaw.substring(occurrenceIndex, end).contains(core)) score += 1
            }
        }
        if (forms.any { it.isNotEmpty() && point.pattern.contains(it) }) score += 2
        return score
    }

    private fun corePattern(pattern: String): String =
        pattern.replace("〜", "").replace("～", "").replace("~", "")
            .replace(PAREN_CONTENT, "")
            .replace(WHITESPACE, "")
            .trim('・', '。', '、', ',', ':', '：')

    private fun characterLines(
        characters: List<CharacterDetail>,
        readingRaw: String?,
        labels: OfflineExplainLabels,
    ): List<String> {
        if (characters.isEmpty()) return emptyList()
        val lines = ArrayList<String>()
        for (detail in characters.take(MAX_CHARACTERS)) {
            when (detail) {
                is KanjiDetail -> {
                    val literal = sanitize(detail.literal.toString())
                    val parts = ArrayList<String>()
                    val meanings = detail.meanings.map(::sanitize).filter { it.isNotEmpty() }.distinct().take(6)
                    if (meanings.isNotEmpty()) parts.add(meanings.joinToString(", "))
                    val on = detail.onReadings.map(::sanitize).filter { it.isNotEmpty() }.distinct().take(8)
                    val kun = detail.kunReadings.map(::sanitize).filter { it.isNotEmpty() }.distinct().take(8)
                    val combined = detail.combinedReadings.map(::sanitize).filter { it.isNotEmpty() }.distinct().take(8)
                    if (on.isNotEmpty()) parts.add("${sanitize(labels.onReading)}: ${on.joinToString(", ")}")
                    if (kun.isNotEmpty()) parts.add("${sanitize(labels.kunReading)}: ${kun.joinToString(", ")}")
                    if (on.isEmpty() && kun.isEmpty() && combined.isNotEmpty()) {
                        parts.add("${sanitize(labels.readings)}: ${combined.joinToString(", ")}")
                    }
                    if (detail.strokeCount > 0) parts.add("${sanitize(labels.strokes)}: ${detail.strokeCount}")
                    if (detail.jlpt in 1..5) parts.add("${sanitize(labels.jlptLevel)} N${detail.jlpt}")
                    if (detail.grade > 0) parts.add("${sanitize(labels.schoolGrade)}: ${detail.grade}")
                    lines.add(if (parts.isEmpty()) literal else "$literal: ${parts.joinToString(" · ")}")
                }
                is HanziDetail -> {
                    val literal = sanitize(detail.literal.toString())
                    val entries = orderedHanziEntries(detail, readingRaw).take(2)
                    if (entries.isEmpty()) {
                        lines.add(literal)
                    } else {
                        for (entry in entries) {
                            val readings = entry.readings.map(::sanitize).filter { it.isNotEmpty() }.distinct()
                            val meanings = entry.meanings.map(::sanitize).filter { it.isNotEmpty() }.distinct().take(6)
                            val head = if (readings.isNotEmpty()) "$literal (${readings.joinToString(", ")})" else literal
                            lines.add(if (meanings.isNotEmpty()) "$head: ${meanings.joinToString("; ")}" else head)
                        }
                    }
                }
            }
        }
        val remaining = characters.size - minOf(MAX_CHARACTERS, characters.size)
        if (remaining > 0) lines.add(sanitize(labels.moreCharacters(remaining)))
        return lines
    }

    private fun orderedHanziEntries(
        detail: HanziDetail,
        readingRaw: String?,
    ): List<com.huabi.lens.model.HanziEntry> {
        val reading = readingRaw?.trim()
        if (!reading.isNullOrEmpty()) {
            val idx = detail.entries.indexOfFirst { entry ->
                entry.readings.any { it.trim().equals(reading, ignoreCase = true) }
            }
            if (idx > 0) {
                val matched = detail.entries[idx]
                return listOf(matched) + detail.entries.filterIndexed { i, _ -> i != idx }
            }
        }
        return detail.entries
    }

    private fun numericLines(match: NumericCounterLookup.Match, labels: OfflineExplainLabels): List<String> {
        val surface = sanitize(match.surface)
        val readings = match.allReadings.map(::sanitize).filter { it.isNotEmpty() }.distinct()
        val lines = ArrayList<String>()
        val head = if (readings.isNotEmpty()) "$surface · ${readings.joinToString(" / ")}" else surface
        if (head.isNotBlank()) lines.add(head)
        val kind = when (match.kind) {
            NumericCounterLookup.Kind.NUMBER -> labels.numberKindNumber
            NumericCounterLookup.Kind.COUNTER -> labels.numberKindCounter
            NumericCounterLookup.Kind.ORDINAL -> labels.numberKindOrdinal
        }
        val parts = ArrayList<String>()
        parts.add("${sanitize(labels.numberKindLabel)}: ${sanitize(kind)}")
        match.counter?.takeIf { it.isNotBlank() }?.let {
            parts.add("${sanitize(labels.counterWord)}: ${sanitize(it)}")
        }
        parts.add("${sanitize(labels.valueLabel)}: ${match.value}")
        lines.add(parts.joinToString(" · "))
        return lines
    }

    private fun isCasualOrDialect(tag: InflectionTag): Boolean =
        tag.name.startsWith("KANSAI_BEN") ||
            tag == InflectionTag.VOLITIONAL_SLANG ||
            tag == InflectionTag.IMPERATIVE_NEGATIVE_SLANG ||
            tag == InflectionTag.N_SLANG

    private fun languageOf(code: String): Lang {
        val c = code.trim().lowercase(Locale.ROOT).replace('_', '-')
        return when {
            c == "ja" || c.startsWith("ja-") -> Lang.JAPANESE
            c == "zh" || c.startsWith("zh-") ->
                if (c.contains("hant") || c.contains("-tw") || c.contains("-hk") || c.contains("-mo")) {
                    Lang.CHINESE_TRADITIONAL
                } else {
                    Lang.CHINESE_SIMPLIFIED
                }
            c == "ko" || c.startsWith("ko-") -> Lang.KOREAN
            else -> Lang.OTHER
        }
    }

    private fun sanitize(raw: String): String = WHITESPACE.replace(
        raw.replace("\u200B", "")
            .replace("\uFEFF", "")
            .replace('\u2014', '-')
            .replace('\u2013', '-')
            .replace('\u2015', '-'),
        " ",
    ).trim()
}
