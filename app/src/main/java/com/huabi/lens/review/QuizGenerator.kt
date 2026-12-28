package com.huabi.lens.review

import java.util.Locale
import kotlin.random.Random

/** How a [QuizQuestion] asks the learner to recall a card. */
enum class QuizMode {
    /** Prompt shows the word (with reading); options are glosses. */
    FORWARD,

    /** Prompt shows the gloss; options are words. */
    REVERSE,

    /** Prompt shows the context sentence with the word blanked out; options are words. */
    CLOZE,
}

/**
 * One multiple-choice quiz question.
 *
 * [options] holds 2 to 4 unique display strings, [correctIndex] points at the
 * correct one inside [options], and [answer] is that option's text. [prompt]
 * never contains the correct answer for REVERSE and CLOZE (the word is either
 * the prompt itself in FORWARD mode or blanked out in CLOZE mode).
 */
data class QuizQuestion(
    val cardId: String,
    val prompt: String,
    val options: List<String>,
    val correctIndex: Int,
    val mode: QuizMode,
    val word: String = "",
    val reading: String = "",
) {
    /** Text of the correct option. */
    val answer: String get() = options.getOrElse(correctIndex) { "" }
}

/**
 * Pure multiple-choice quiz builder over review cards. No Android types and no
 * global randomness: callers pass cards, an injected [Random] and suspend
 * providers, so results are deterministic and easy to test.
 *
 * Rules
 * -----
 * - Cards are processed in the order given (feed `dueCards` for a due-only
 *   quiz). `modes` is tried per card in order; the first mode that can build a
 *   valid question wins, and a card contributes at most one question. Stop once
 *   [maxQuestions] questions are built.
 * - FORWARD: the correct option is the card gloss, taken from `card.gloss`
 *   when non-blank or else from [glossProvider]. Cards whose resolved gloss is
 *   still blank are skipped. Distractors come from `distractorProvider(card)`.
 * - REVERSE: requires a non-blank resolved gloss. The correct option is
 *   `card.word`; distractors are other words in [cards] (same deck), so a
 *   single-card deck cannot build a REVERSE or CLOZE question.
 * - CLOZE: requires `card.context` to contain `card.word` (exact, case
 *   sensitive). Every occurrence of the word in the context becomes `____`.
 *   The correct option is `card.word`; distractors are other words in [cards].
 *   A gloss is not needed for CLOZE.
 * - Options are trimmed, whitespace collapsed, deduplicated case-insensitively
 *   and compared against the correct answer the same way. At least one usable
 *   distractor is required (otherwise the card is skipped). Up to 3 distractors
 *   are chosen (random picks when the pool is larger than 3) and the correct
 *   answer is inserted at a random position. With the same cards, providers
 *   and Random seed the output is identical.
 * - FORWARD prompt: `word（reading）` when the reading is non-blank and differs
 *   from the word, otherwise just `word`.
 */
object QuizGenerator {

    const val MAX_OPTIONS = 4
    const val MIN_OPTIONS = 2
    const val MAX_DISTRACTORS = MAX_OPTIONS - 1
    const val DEFAULT_MAX_QUESTIONS = 20
    const val CLOZE_BLANK = "____"

    /** Default mode set: plain word-to-gloss questions. */
    val DEFAULT_MODES: List<QuizMode> = listOf(QuizMode.FORWARD)

    suspend fun generate(
        cards: List<ReviewCard>,
        distractorProvider: suspend (ReviewCard) -> List<String> = { emptyList() },
        glossProvider: suspend (word: String, reading: String?, lang: String) -> String? =
            { _, _, _ -> null },
        random: Random = Random.Default,
        maxQuestions: Int = DEFAULT_MAX_QUESTIONS,
        modes: List<QuizMode> = DEFAULT_MODES,
    ): List<QuizQuestion> {
        if (cards.isEmpty() || maxQuestions <= 0 || modes.isEmpty()) return emptyList()
        val result = ArrayList<QuizQuestion>(minOf(maxQuestions, cards.size))
        val wordPool = distinctPool(cards.map { it.word })
        for (card in cards) {
            if (result.size >= maxQuestions) break
            if (card.word.isBlank()) continue
            val gloss = resolveGloss(card, glossProvider)
            for (mode in modes) {
                val question = when (mode) {
                    QuizMode.FORWARD -> if (card.cardKind == ReviewCardKind.CLOZE) {
                        cloze(card, wordPool, random)
                    } else {
                        forward(card, gloss, distractorProvider, random)
                    }
                    QuizMode.REVERSE -> reverse(card, gloss, wordPool, random)
                    QuizMode.CLOZE -> cloze(card, wordPool, random)
                } ?: continue
                result.add(question)
                break
            }
        }
        return result
    }

    /** Builds the forward (word -> gloss) question for one card, or null when it cannot be built. */
    suspend fun forwardQuestion(
        card: ReviewCard,
        gloss: String?,
        distractorProvider: suspend (ReviewCard) -> List<String>,
        random: Random = Random.Default,
    ): QuizQuestion? = forward(card, clean(gloss.orEmpty()), distractorProvider, random)

    /** Builds the reverse (gloss -> word) question for one card, or null when it cannot be built. */
    fun reverseQuestion(
        card: ReviewCard,
        gloss: String?,
        otherWords: List<String>,
        random: Random = Random.Default,
    ): QuizQuestion? = reverse(card, clean(gloss.orEmpty()), distinctPool(otherWords), random)

    /**
     * Builds the fill-in-the-blank question for one card, or null when it cannot be built.
     * Basic cards need `card.context` to contain `card.word`; cloze cards use
     * their native `{{cN::...}}` deletion text instead.
     */
    fun clozeQuestion(
        card: ReviewCard,
        otherWords: List<String>,
        random: Random = Random.Default,
    ): QuizQuestion? = cloze(card, distinctPool(otherWords), random)

    /**
     * Prompt text shown on the question side of a cloze card: the cloze
     * sentence with the active deletion blanked (and its hint, if any).
     * Returns null for a basic card or when no cloze deletion exists.
     */
    fun nativeClozePrompt(card: ReviewCard): String? {
        if (card.cardKind != ReviewCardKind.CLOZE) return null
        if (!ClozeSupport.hasCloze(card.clozeText)) return null
        val prompt = ClozeSupport.front(card.clozeText)
        return prompt.ifBlank { null }
    }

    /** Answer text of a cloze card's active deletion (falls back to `card.word` when missing). */
    fun nativeClozeAnswer(card: ReviewCard): String =
        ClozeSupport.answer(card.clozeText).trim().ifEmpty { card.word.trim() }

    /** Resolves the gloss for [card]: stored gloss first, then [glossProvider]; empty when neither yields one. */
    suspend fun resolveGloss(
        card: ReviewCard,
        glossProvider: suspend (word: String, reading: String?, lang: String) -> String?,
    ): String {
        val stored = clean(card.gloss)
        if (stored.isNotEmpty()) return stored
        val fetched = runCatching {
            glossProvider(card.word, card.reading.ifBlank { null }, card.lang)
        }.getOrNull()
        return clean(fetched.orEmpty())
    }

    /**
     * Prompt text for a FORWARD question: word plus reading in parentheses when
     * the reading adds information. Japanese and Chinese keep full-width
     * parentheses; every other language (Thai, Arabic, Hindi, Korean, English,
     * Spanish, ...) uses ASCII parentheses so the prompt does not look like
     * Japanese text.
     */
    fun forwardPrompt(card: ReviewCard): String {
        val word = card.word.trim()
        val reading = card.reading.trim()
        if (reading.isEmpty() || reading == word) return word
        return if (usesFullWidthParentheses(card.lang)) "$word（$reading）" else "$word ($reading)"
    }

    /**
     * Context with every occurrence of [word] replaced by [CLOZE_BLANK], or
     * null when the word is absent. Targets that start or end with a Latin
     * letter only match on letter/digit boundaries, so "cat" does not blank
     * the "cat" inside "catch". Unspaced scripts (Japanese, Chinese, Thai)
     * keep plain substring replacement.
     */
    fun clozePrompt(context: String, word: String): String? {
        val text = context.trim()
        val target = word.trim()
        if (text.isEmpty() || target.isEmpty() || !text.contains(target)) return null
        if (!needsWordBoundaries(target)) return text.replace(target, CLOZE_BLANK)
        val out = StringBuilder(text.length)
        var index = 0
        var replaced = false
        while (index < text.length) {
            val found = text.indexOf(target, index)
            if (found < 0) {
                out.append(text, index, text.length)
                break
            }
            val before = if (found > 0) text[found - 1] else null
            val afterIndex = found + target.length
            val after = if (afterIndex < text.length) text[afterIndex] else null
            val leftOk = before == null || !before.isLetterOrDigit()
            val rightOk = after == null || !after.isLetterOrDigit()
            if (leftOk && rightOk) {
                out.append(text, index, found)
                out.append(CLOZE_BLANK)
                index = afterIndex
                replaced = true
            } else {
                out.append(text, index, found + 1)
                index = found + 1
            }
        }
        return if (replaced) out.toString() else null
    }

    private fun usesFullWidthParentheses(lang: String): Boolean {
        val base = lang.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
        return base == "ja" || base == "zh"
    }

    private fun needsWordBoundaries(word: String): Boolean =
        isLatinLetter(word.first()) || isLatinLetter(word.last())

    private fun isLatinLetter(ch: Char): Boolean =
        ch.isLetter() && Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.LATIN

    private suspend fun forward(
        card: ReviewCard,
        gloss: String,
        distractorProvider: suspend (ReviewCard) -> List<String>,
        random: Random,
    ): QuizQuestion? {
        if (gloss.isEmpty()) return null
        val raw = runCatching { distractorProvider(card) }.getOrDefault(emptyList())
        val options = buildOptions(gloss, raw, random) ?: return null
        return QuizQuestion(
            cardId = card.id,
            prompt = forwardPrompt(card),
            options = options.first,
            correctIndex = options.second,
            mode = QuizMode.FORWARD,
            word = card.word,
            reading = card.reading,
        )
    }

    private fun reverse(
        card: ReviewCard,
        gloss: String,
        wordPool: List<String>,
        random: Random,
    ): QuizQuestion? {
        if (gloss.isEmpty()) return null
        val distractors = wordPool.filter { optionKey(it) != optionKey(card.word) }
        val options = buildOptions(card.word, distractors, random) ?: return null
        return QuizQuestion(
            cardId = card.id,
            prompt = gloss,
            options = options.first,
            correctIndex = options.second,
            mode = QuizMode.REVERSE,
            word = card.word,
            reading = card.reading,
        )
    }

    private fun cloze(
        card: ReviewCard,
        wordPool: List<String>,
        random: Random,
    ): QuizQuestion? {
        if (card.cardKind == ReviewCardKind.CLOZE && ClozeSupport.hasCloze(card.clozeText)) {
            return nativeCloze(card, wordPool, random)
        }
        val prompt = clozePrompt(card.context, card.word) ?: return null
        val options = wordOptions(card.word, wordPool, random) ?: return null
        return QuizQuestion(
            cardId = card.id,
            prompt = prompt,
            options = options.first,
            correctIndex = options.second,
            mode = QuizMode.CLOZE,
            word = card.word,
            reading = card.reading,
        )
    }

    /**
     * Native cloze question: the prompt is the cloze sentence with the active
     * deletion blanked; the correct option is the deletion's answer (falling
     * back to `card.word`) and distractors are other words in the deck.
     */
    private fun nativeCloze(
        card: ReviewCard,
        wordPool: List<String>,
        random: Random,
    ): QuizQuestion? {
        val prompt = nativeClozePrompt(card) ?: return null
        val answer = nativeClozeAnswer(card)
        if (answer.isEmpty()) return null
        val options = wordOptions(answer, wordPool, random) ?: return null
        return QuizQuestion(
            cardId = card.id,
            prompt = prompt,
            options = options.first,
            correctIndex = options.second,
            mode = QuizMode.CLOZE,
            word = card.word,
            reading = card.reading,
        )
    }

    private fun wordOptions(
        correctWord: String,
        wordPool: List<String>,
        random: Random,
    ): Pair<List<String>, Int>? {
        val distractors = wordPool.filter { optionKey(it) != optionKey(correctWord) }
        return buildOptions(correctWord, distractors, random)
    }

    /**
     * Builds a shuffled option list with [correct] placed at a random index.
     * Returns (options, correctIndex) or null when [correct] is blank or no
     * usable distractor remains.
     */
    internal fun buildOptions(
        correct: String,
        rawDistractors: List<String>,
        random: Random,
        maxOptions: Int = MAX_OPTIONS,
    ): Pair<List<String>, Int>? {
        val correctText = clean(correct)
        if (correctText.isEmpty()) return null
        val slots = maxOptions.coerceAtLeast(MIN_OPTIONS) - 1
        val correctKey = optionKey(correctText)
        val seen = HashSet<String>()
        seen.add(correctKey)
        val candidates = ArrayList<String>()
        for (raw in rawDistractors) {
            val text = clean(raw)
            if (text.isEmpty()) continue
            if (!seen.add(optionKey(text))) continue
            candidates.add(text)
        }
        if (candidates.isEmpty() || slots <= 0) return null
        val chosen: List<String> = if (candidates.size <= slots) {
            candidates.toList()
        } else {
            val remaining = candidates.toMutableList()
            val picked = ArrayList<String>(slots)
            repeat(slots) {
                val index = random.nextInt(remaining.size)
                picked.add(remaining.removeAt(index))
            }
            picked
        }
        val options = (chosen + correctText).shuffled(random)
        val correctIndex = options.indexOf(correctText)
        if (correctIndex < 0) return null
        return options to correctIndex
    }

    private fun clean(raw: String): String =
        raw.trim().replace(WHITESPACE, " ")

    private fun optionKey(raw: String): String = clean(raw).lowercase(Locale.ROOT)

    private fun distinctPool(raw: List<String>): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>(raw.size)
        for (item in raw) {
            val text = clean(item)
            if (text.isEmpty()) continue
            if (seen.add(optionKey(text))) out.add(text)
        }
        return out
    }

    private val WHITESPACE = Regex("\\s+")
}
