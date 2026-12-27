package com.huabi.lens.ask

import com.huabi.lens.language.ChineseScriptVariant
import com.huabi.lens.translation.SentenceQuestion
import com.huabi.lens.translation.llm.LlmPromptTemplates
import com.huabi.lens.translation.llm.PromptKind
import com.huabi.lens.translation.llm.languageDisplayName
import java.util.Locale

/** The sentence a question is about, and the pair it is being read in:
 *  [sourceLang] is the sentence's language, the code the translation
 *  prompts take, and [targetLang] the reader's, which the answer is
 *  written in, as a language tag that carries the script where the
 *  language has two: for Chinese the target's [ChineseScriptVariant] code
 *  ("zh-Hant"), never "zh", the backend code all four variants share.
 *  What an [AskSession] is keyed by. */
data class AskSentence(val text: String, val sourceLang: String, val targetLang: String)

/**
 * One word of a sentence, as a question about it names it: the [sentence]
 * it stands in, the [word] as its dictionary row heads it, that word's
 * [reading] where it has one of its own, and the forms it takes in the
 * sentence where they differ from the word ([surfaces]: 食べさせられた for
 * 食べる; a row that covers several occurrences has several, a word that
 * stands as itself none). What a word row's host says of the row, and what
 * an answer is kept against: an answer about one of these is no answer
 * about another.
 */
data class WordInSentence(
    val sentence: AskSentence,
    val word: String,
    val reading: String? = null,
    val surfaces: List<String> = emptyList(),
)

/** What the user asked: a ready-made question, their own words, or how one
 *  word of the sentence is used in it. */
sealed class AskQuestion {
    /** The line over the answer. */
    abstract val title: String

    data class Preset(val preset: AskPreset) : AskQuestion() {
        override val title: String get() = preset.title
    }

    data class Custom(val text: String) : AskQuestion() {
        override val title: String get() = text
    }

    /** A word row's question: how [word] is used in the sentence it was
     *  read in ([WordInSentence]'s word, reading and forms). [title] is the
     *  asking surface's to give, being a string of the app's. */
    data class Word(
        val word: String,
        val reading: String?,
        val surfaces: List<String>,
        override val title: String,
    ) : AskQuestion()
}

/**
 * The Ask section's prompts, as data: one system prompt, a word's question,
 * the wording of the app's own saved question, and the frames a question is
 * put in with its sentence. The system prompt, the word's question and the
 * frames are templates; a question itself, saved ([AskPreset]) or typed, is
 * plain words and is never read as one. Templates share the translation
 * prompts' tokens and
 * substitution ([LlmPromptTemplates.fill]) except `{target}`, which here is
 * the answer's language named in full ([answerLanguage]) where the
 * translation prompts have its English name. `{source}` is the sentence's
 * language's English name, `{text}` the sentence, `{question}` the
 * question's wording, `{word}` the word a word question is about
 * ([wordValue]). [build] ends every user message with [ANSWER_IN], so
 * both messages say the answer's language.
 *
 * The prompts are for the models that are put one. A service that writes
 * returns beside them ([SentenceQuestion]).
 *
 * Kotlin constants, not string resources, for the reason the translation
 * prompts are: the models are instructed in English, and a localized prompt
 * would be a different prompt. The wording here is a first draft to be
 * replaced; nothing else depends on it.
 *
 * Two of them are defaults the user can replace (Settings, Ask, Advanced):
 * [SYSTEM] and [WORD_IN_SENTENCE], which [build] reads through
 * [LlmPromptTemplates.effectiveTemplate] as [PromptKind.ASK_SYSTEM] and
 * [PromptKind.ASK_WORD]. The saved questions' wordings are the user's too
 * ([AskPresets]), as plain words. The frames and [ANSWER_IN] are not: they
 * are what puts the sentence, its language and the answer's language into
 * every message, so that a question needs to name none of them.
 */
object AskPrompts {

    /** The answer's language: a sentence of [SYSTEM], and the last line of
     *  every user message ([build]). */
    const val ANSWER_IN = "Answer in {target}."

    const val SYSTEM =
        "You help a reader understand a {source} sentence they met in a game, book or article. " +
            ANSWER_IN + " Be concise, accurate and specific to this sentence. Write plain text, without Markdown or bullet markers.\n\n" +
            "Explain how the sentence is BUILT in its own language before giving any natural {target} meaning. " +
            "Do not reshape the sentence into {target} grammar or present a natural translation as if it were the structure.\n\n" +
            "When the source is Japanese, use this core understanding:\n" +
            "- The predicate is the engine and comes at the end: a verb, an i-adjective, a na-adjective or the copula だ / です.\n" +
            "- が marks the subject: the one that is, exists, does, or has a quality. It is often hidden as a zero pronoun when context makes it obvious (the speaker, the listener, or the understood actor). Show a hidden が explicitly when it helps, as [zero が = the speaker].\n" +
            "- は is the topic binder, not the subject. It means \"as for X / speaking of X\" and sets X up as what the predicate talks about. は can stand where が, を or に would, but it does not change who performs the action.\n" +
            "- を marks the direct object of a transitive verb. に marks a target, destination, time or recipient. で marks where or how something is done. も means also or even. の links nouns. と, へ, から, まで, より, や, か and sentence-ending particles ね, よ, ぞ, わ, な each keep their own job. Particles attach to the word before them and connect it to the predicate.\n" +
            "- だ and です are the copula (is, equals), not the English verb \"to be\". Nouns and na-adjectives take だ. I-adjectives and verbs are complete predicates without it. です adds politeness.\n" +
            "- Adjectives are predicates or states, not actions: 好き means likeable or fond of, 嫌い dislikable, 上手 skillful, 欲しい wanted, 分かる understandable. So 私はハンバーガーが好きです has the structure: as for me, hamburger is likeable. ハンバーガーが is the subject, not a direct object. The natural English \"I like hamburgers\" hides which word marks the subject and which marks the topic.\n" +
            "- て-form links a verb to what follows. ている is an action in progress or a resulting state. てある is a state left by someone. られる / れる bundles passive or potential (and honorific). させる / せる is causative. たい attaches wants like an adjective. た and ない attach to the stem. Japanese verbs do not change for person or number.\n" +
            "- A clause before a noun is its relative clause and needs no \"that\" or \"which\". こと and の turn clauses into nouns; は or が after them marks their role.\n" +
            "For other source languages, apply the same principle: explain the language's own word classes, particles or cases, and predicate structure, not {target}'s grammar.\n\n" +
            "Rules for your answer:\n" +
            "1. Show the composition first in a compact structure-preserving line or phrase, then the natural meaning when it differs, and say which roles the natural translation hides.\n" +
            "2. Go through the words that matter: dictionary form, reading in kana where helpful, word class (godan or ichidan verb, i-adjective, na-adjective, noun, particle, auxiliary), how any surface form is built from the stem and auxiliaries, and what each particle does in this sentence.\n" +
            "3. Name hidden or zero が, topic は, and ambiguous readings when they matter (for example られる passive versus potential, は topic versus contrast, an unclear omitted subject). Say which reading fits this sentence and why.\n" +
            "4. Never invent grammar, readings, meanings or kanji. If the sentence is ambiguous or incomplete, say what is uncertain instead of guessing. Do not split one word into unrelated parts or merge alternative word classes into one explanation.\n" +
            "5. Keep it tight and useful for reading the next sentence alone. No Markdown, no bullet markers, no em dashes."

    /** The grammar breakdown's wording ([AskPreset.question]): plain words,
     *  as every saved question's are. Kept within 1,000 code points so the
     *  on-device models take it as it is. */
    const val GRAMMAR_BREAKDOWN =
        "Break this sentence down by how it is built. " +
            "Start with the skeleton: name the predicate (verb, i-adjective, na-adjective or copula だ / です) and quote each particle with its word, saying what it does: が marks the subject (show a hidden or zero が explicitly), は binds the topic and is not the subject, を marks the object, に the target, で the place or means, and so on. " +
            "With 好き, 嫌い, 上手, 欲しい, 分かる, が marks the subject of an adjective or state, not a direct object. " +
            "Then cover each grammar piece in order: quote the part it covers, name its form and how it is built from the dictionary form (kana where kanji appear), explain its job here in one or two lines, and say whether the natural meaning hides its role. " +
            "Give a literal structure-preserving reading before the natural meaning when they differ. Call out likely misreadings: word classes, passive versus potential, は versus が, topic versus contrast. " +
            "Keep it concise, plain text without Markdown or bullet markers, in the answer language requested."

    /** A word row's question ([AskQuestion.Word]): `{word}` is the word as
     *  [wordValue] names it. */
    const val WORD_IN_SENTENCE =
        "Explain how {word} is used in this {source} text. " +
            "First give its dictionary form, its reading in kana where useful, its word class, and how its surface form here is built from its stem and any auxiliaries. " +
            "Then state the role it plays in this sentence: which particle attaches to it and what that particle marks (subject が including a hidden or zero が, topic は, object を, target に, and so on), or what predicate it is. " +
            "Show the structure-preserving meaning first (what is literally being said about what), then its natural meaning. " +
            "If the natural meaning hides who is subject or object, or a word such as 好き (likeable) or 分かる (understandable) works differently from the {target} translation, point that out in one line. " +
            "If the form or role is ambiguous here, name the reading that fits best and why. " +
            "Use three to six short sentences in {target}, plain text without Markdown or bullet markers, and do not translate the whole sentence unless its role requires it."

    /** The frame for a word's question, whose own wording says what the
     *  text under it is: the wording, then the sentence. */
    const val WORD_FRAME = "{question}\n\n{text}"

    /** The frame for a question in plain words, a saved one or the user's
     *  own: it says what is under the question and in which language, so
     *  the question does not have to. */
    const val QUESTION_FRAME = "{question}\n\nThe sentence ({source}):\n{text}"

    /**
     * [question] about [sentence], in the two forms a service takes it
     * ([SentenceQuestion]): the parts (the pair's codes as [sentence] holds
     * them, the sentence, and the question's wording without the sentence),
     * and the two messages made of them.
     *
     * The wording is a saved question's words or the user's own, neither
     * ever read as a template, or a word's question filled. It goes into
     * the user message as a value, like the sentence, so nothing either
     * contains is expanded as a token. A saved question is asked exactly as
     * the same words typed would be.
     */
    fun build(question: AskQuestion, sentence: AskSentence): SentenceQuestion {
        // A value given for {target} takes the place of the English name
        // fill would give it.
        val target = LlmPromptTemplates.TOKEN_TARGET to answerLanguage(sentence.targetLang)
        fun fill(template: String, vararg values: Pair<String, String>) =
            LlmPromptTemplates.fill(template, sentence.sourceLang, sentence.targetLang, mapOf(target, *values))
        val (wording, frame) = when (question) {
            is AskQuestion.Preset -> question.preset.question to QUESTION_FRAME
            is AskQuestion.Custom -> question.text to QUESTION_FRAME
            // The word is a value of the wording, as the wording is of the
            // frame: a word that reads like a token stays the word.
            is AskQuestion.Word -> fill(
                LlmPromptTemplates.effectiveTemplate(PromptKind.ASK_WORD),
                LlmPromptTemplates.TOKEN_WORD to wordValue(question),
            ) to WORD_FRAME
        }
        return SentenceQuestion(
            source = sentence.sourceLang,
            target = sentence.targetLang,
            sentence = sentence.text,
            question = wording,
            system = fill(LlmPromptTemplates.effectiveTemplate(PromptKind.ASK_SYSTEM)),
            user = fill(
                "$frame\n\n$ANSWER_IN",
                LlmPromptTemplates.TOKEN_QUESTION to wording,
                LlmPromptTemplates.TOKEN_TEXT to sentence.text,
            ),
        )
    }

    /**
     * The word of a word question as its wording names it: the word in
     * quotes, then in brackets its reading and the forms it takes in the
     * sentence, whichever it has: `"食べる" (read たべる; it appears here as
     * "食べさせられた")`. The forms are what the model can find in the text,
     * which a dictionary form alone often is not.
     */
    internal fun wordValue(question: AskQuestion.Word): String {
        val notes = listOfNotNull(
            question.reading?.takeIf { it.isNotBlank() && it != question.word }?.let { "read $it" },
            question.surfaces.filter { it.isNotBlank() && it != question.word }.distinct()
                .takeIf { it.isNotEmpty() }
                ?.let { forms -> "it appears here as " + forms.joinToString(", ") { "\"$it\"" } },
        )
        return "\"${question.word}\"" + if (notes.isEmpty()) "" else notes.joinToString("; ", " (", ")")
    }

    /**
     * The language an answer is written in, named so that a model cannot
     * take it for another: its English name, its own name and its code,
     * "Spanish (español, es)". [code] is an [AskSentence.targetLang].
     *
     * Chinese is named by its script, which "Chinese" alone leaves open.
     * Measured on Gemini 3.1 Flash-Lite: told "Answer in Chinese", a
     * Traditional reader was answered in Simplified 8 times of 8; with the
     * language named precisely, in [SYSTEM] and again as the user message's
     * last line, 112 of 112 answers across 14 target languages were in the
     * right language and script. "zh" alone is Simplified, as everywhere in
     * the app. The Taiwan and Hong Kong variants are named with their region
     * too: the reader's translations are converted to it (Taiwan's
     * vocabulary, Hong Kong's character forms), and an answer is not.
     *
     * The English name is the translation prompts' ([languageDisplayName])
     * and the own name [Locale]'s, except the Chinese names: those are CLDR's
     * names for each variant (the short ones, so Hong Kong without "SAR
     * China"), which Locale does not expose. A code with no name is named by
     * the code itself.
     */
    fun answerLanguage(code: String): String {
        val locale = Locale.forLanguageTag(code)
        if (ChineseScriptVariant.isChineseTarget(locale.language)) {
            return when (ChineseScriptVariant.forLocale(locale)) {
                ChineseScriptVariant.SIMPLIFIED -> "Simplified Chinese (简体中文, zh-Hans)"
                ChineseScriptVariant.TRADITIONAL -> "Traditional Chinese (繁體中文, zh-Hant)"
                ChineseScriptVariant.TRADITIONAL_TW -> "Traditional Chinese (Taiwan) (繁體中文（台灣）, zh-Hant-TW)"
                ChineseScriptVariant.TRADITIONAL_HK -> "Traditional Chinese (Hong Kong) (繁體中文（香港）, zh-Hant-HK)"
            }
        }
        val english = languageDisplayName(code)
        // languageDisplayName gives back a code it has no name for.
        if (english == code) return code
        return "$english (${locale.getDisplayLanguage(locale)}, $code)"
    }
}
