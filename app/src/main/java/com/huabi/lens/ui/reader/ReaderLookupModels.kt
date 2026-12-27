package com.huabi.lens.ui.reader

/** A single definition row shown in the lookup card. */
data class ReaderSenseLine(
    val pos: String,
    val definition: String,
)

/**
 * One character of the looked-up word (kanji or hanzi) with its readings and
 * meanings, shown under "Characters" so a learner can see what each character
 * in a compound contributes (for example 魔 + 導 + 書 in 魔導書).
 */
data class ReaderCharacterLine(
    val literal: String,
    val meanings: String,
    val readings: String = "",
    val meta: String = "",
)

/** Immutable content of the word lookup bottom card. */
data class ReaderLookupCardModel(
    val word: String,
    val reading: String?,
    val senses: List<ReaderSenseLine>,
    /** Clean word-class / form explanation; never raw speculative analyses. */
    val grammarLines: List<String>,
    val conjugationLines: List<String>,
    val characters: List<ReaderCharacterLine> = emptyList(),
    val sentenceGrammarLines: List<String> = emptyList(),
    /** Maru-Mori-style form summary, e.g. "保存する → 保存して". */
    val formProgression: String? = null,
    /** Derivation chain, e.g. "Dictionary Form → て Form". */
    val derivations: String? = null,
    val sentence: String? = null,
    /** Wider OCR block/paragraph this sentence was cut from, for extending. */
    val sentenceContext: String? = null,
    val sentenceTranslation: String? = null,
    val sentenceTranslationLoading: Boolean = false,
    val sentenceTranslationUnavailable: Boolean = false,
) {
    val hasEntry: Boolean
        get() = senses.isNotEmpty() || grammarLines.isNotEmpty() || conjugationLines.isNotEmpty() ||
            characters.isNotEmpty()
}

/** UI state of the lookup card. The card closes only on [Idle]. */
sealed interface ReaderLookupUiState {
    data object Idle : ReaderLookupUiState
    data class Loading(val word: String, val reading: String? = null) : ReaderLookupUiState
    data class Result(
        val model: ReaderLookupCardModel,
        val error: String? = null,
    ) : ReaderLookupUiState
}

/** Pure mapping helpers for lookup card content. */
object ReaderLookupModels {
    private const val MAX_SENSES = 20
    private const val MAX_GRAMMAR_LINES = 8
    private const val MAX_CONJUGATION_LINES = 10
    private const val MAX_CHARACTERS = 12
    private const val MAX_SENTENCE_GRAMMAR = 6

    /** Reading to show next to the headword; dropped when it equals the word. */
    fun displayReading(word: String, reading: String?): String? {
        val w = word.trim()
        val r = reading?.trim()
        if (r.isNullOrEmpty()) return null
        return r.takeIf { it != w }
    }

    fun buildModel(
        word: String,
        reading: String?,
        senses: List<ReaderSenseLine>,
        grammarLines: List<String> = emptyList(),
        conjugationLines: List<String> = emptyList(),
        characters: List<ReaderCharacterLine> = emptyList(),
        sentenceGrammarLines: List<String> = emptyList(),
        sentence: String? = null,
        sentenceContext: String? = null,
        sentenceTranslation: String? = null,
        sentenceTranslationLoading: Boolean = false,
        sentenceTranslationUnavailable: Boolean = false,
        formProgression: String? = null,
        derivations: String? = null,
    ): ReaderLookupCardModel {
        val cleanWord = word.trim().ifEmpty { "?" }
        val cleanSenses = senses.mapNotNull { line ->
            val definition = line.definition.trim()
            if (definition.isEmpty()) null else ReaderSenseLine(line.pos.trim(), definition)
        }.distinct().take(MAX_SENSES)
        val cleanGrammar = grammarLines.map { it.trim() }
            .filter { it.isNotEmpty() }.distinct().take(MAX_GRAMMAR_LINES)
        val cleanConjugation = conjugationLines.map { it.trim() }
            .filter { it.isNotEmpty() }.distinct().take(MAX_CONJUGATION_LINES)
        val cleanCharacters = characters.mapNotNull { line ->
            val literal = line.literal.trim()
            if (literal.isEmpty()) null else line.copy(literal = literal)
        }.distinctBy { it.literal }.take(MAX_CHARACTERS)
        val cleanSentenceGrammar = sentenceGrammarLines.map { it.trim() }
            .filter { it.isNotEmpty() }.distinct().take(MAX_SENTENCE_GRAMMAR)
        val cleanSentence = sentence?.trim()?.takeIf { it.isNotEmpty() }
        val cleanContext = sentenceContext?.trim()?.takeIf { it.isNotEmpty() && it != cleanSentence }
        val cleanTranslation = sentenceTranslation?.trim()?.takeIf { it.isNotEmpty() }
        return ReaderLookupCardModel(
            word = cleanWord,
            reading = displayReading(cleanWord, reading),
            senses = cleanSenses,
            grammarLines = cleanGrammar,
            conjugationLines = cleanConjugation,
            characters = cleanCharacters,
            sentenceGrammarLines = cleanSentenceGrammar,
            sentence = cleanSentence,
            sentenceTranslation = cleanTranslation,
            sentenceContext = cleanContext,
            sentenceTranslationLoading = sentenceTranslationLoading && cleanSentence != null && cleanTranslation == null,
            sentenceTranslationUnavailable = sentenceTranslationUnavailable && cleanSentence != null && cleanTranslation == null,
            formProgression = formProgression?.trim()?.takeIf { it.isNotEmpty() },
            derivations = derivations?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    fun noDefinition(word: String, reading: String?): ReaderLookupCardModel =
        buildModel(word, reading, emptyList(), emptyList(), emptyList())
}
