package com.huabi.lens.review

import java.util.Locale

/** State filter used by the card browser in the Review studio. */
enum class CardStateFilter {
    ALL,
    DUE,
    NEW,
    LEARNING,
    REVIEW,
    SUSPENDED,
}

/** Which cards the Review studio browser should show. Null [deckId] means every deck. */
data class CardFilter(
    val deckId: String? = null,
    val state: CardStateFilter = CardStateFilter.ALL,
    val query: String = "",
)

/**
 * Pure filtering for the card browser: deck + state + free-text search over
 * word, reading, gloss, context, cloze text, tags and deck name. Search is
 * case-insensitive, trims the query and matches every whitespace-separated
 * term (all terms must match somewhere). Order of the input list is kept.
 */
object ReviewCardBrowser {

    fun filter(
        cards: List<ReviewCard>,
        filter: CardFilter,
        nowMs: Long,
        deckNames: Map<String, String> = emptyMap(),
    ): List<ReviewCard> {
        val terms = filter.query.trim().lowercase(Locale.ROOT)
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        return cards.filter { card ->
            matchesDeck(card, filter.deckId) &&
                matchesState(card, filter.state, nowMs) &&
                matchesQuery(card, terms, deckNames)
        }
    }

    fun matchesDeck(card: ReviewCard, deckId: String?): Boolean =
        deckId == null || card.deckId == deckId

    fun matchesState(card: ReviewCard, state: CardStateFilter, nowMs: Long): Boolean = when (state) {
        CardStateFilter.ALL -> true
        CardStateFilter.DUE -> card.isDueAt(nowMs)
        CardStateFilter.NEW -> !card.isSuspendedForFilter() && card.state == ReviewState.NEW
        CardStateFilter.LEARNING ->
            !card.isSuspendedForFilter() &&
                (card.state == ReviewState.LEARNING || card.state == ReviewState.RELEARNING)
        CardStateFilter.REVIEW -> !card.isSuspendedForFilter() && card.state == ReviewState.REVIEW
        CardStateFilter.SUSPENDED -> card.isSuspendedForFilter()
    }

    private fun ReviewCard.isSuspendedForFilter(): Boolean =
        suspended || state == ReviewState.SUSPENDED

    private fun matchesQuery(card: ReviewCard, terms: List<String>, deckNames: Map<String, String>): Boolean {
        if (terms.isEmpty()) return true
        val haystack = buildString {
            append(card.word).append(' ')
            append(card.reading).append(' ')
            append(card.gloss).append(' ')
            append(card.context).append(' ')
            append(card.clozeText).append(' ')
            append(ClozeSupport.strip(card.clozeText)).append(' ')
            append(card.tags.joinToString(" ")).append(' ')
            append(deckNames[card.deckId].orEmpty())
        }.lowercase(Locale.ROOT)
        return terms.all { haystack.contains(it) }
    }
}
