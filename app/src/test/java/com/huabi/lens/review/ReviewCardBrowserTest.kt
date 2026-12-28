package com.huabi.lens.review

import org.junit.Assert.assertEquals
import org.junit.Test

/** Plain JUnit tests for the Review studio card-browser filter. */
class ReviewCardBrowserTest {

    private val now = 1_700_000_000_000L
    private val day = ReviewScheduler.DAY_MS

    private fun card(
        word: String,
        deckId: String = ReviewDeckStore.DEFAULT_DECK_ID,
        state: ReviewState = ReviewState.NEW,
        dueAt: Long = now,
        suspended: Boolean = false,
        gloss: String = "",
        context: String = "",
        clozeText: String = "",
        tags: List<String> = emptyList(),
        lang: String = "ja",
    ) = ReviewCard(
        id = ReviewDeckStore.cardId(lang, word, deckId),
        lang = lang,
        word = word,
        gloss = gloss,
        context = context,
        deckId = deckId,
        state = if (suspended) ReviewState.SUSPENDED else state,
        suspended = suspended,
        suspendedFrom = if (suspended) state else null,
        dueAt = dueAt,
        cardKind = if (clozeText.isNotEmpty()) ReviewCardKind.CLOZE else ReviewCardKind.BASIC,
        clozeText = clozeText,
        tags = tags,
    )

    private val cards = listOf(
        card("猫", gloss = "cat", context = "猫が好き", tags = listOf("N5", "animals")),
        card("犬", deckId = "d1", gloss = "dog", state = ReviewState.REVIEW, dueAt = now + day, tags = listOf("pets")),
        card("鳥", deckId = "d1", gloss = "bird", state = ReviewState.LEARNING, dueAt = now - 60_000L),
        card("魚", deckId = "d2", gloss = "fish", suspended = true, state = ReviewState.REVIEW, dueAt = now - day),
        card("猫科", gloss = "feline", clozeText = "私は{{c1::猫科}}が好きです", state = ReviewState.REVIEW, dueAt = now + 2 * day),
    )

    private val deckNames = mapOf(
        ReviewDeckStore.DEFAULT_DECK_ID to "Default deck",
        "d1" to "Animals",
        "d2" to "Parked",
    )

    private fun filter(
        deckId: String? = null,
        state: CardStateFilter = CardStateFilter.ALL,
        query: String = "",
    ): List<String> = ReviewCardBrowser.filter(
        cards = cards,
        filter = CardFilter(deckId = deckId, state = state, query = query),
        nowMs = now,
        deckNames = deckNames,
    ).map { it.word }

    @Test
    fun filtersByDeckAndKeepsInputOrder() {
        assertEquals(listOf("猫", "犬", "鳥", "魚", "猫科"), filter())
        assertEquals(listOf("猫", "猫科"), filter(deckId = ReviewDeckStore.DEFAULT_DECK_ID))
        assertEquals(listOf("犬", "鳥"), filter(deckId = "d1"))
        assertEquals(emptyList<String>(), filter(deckId = "missing"))
    }

    @Test
    fun filtersByStateIncludingDueAndSuspended() {
        assertEquals(listOf("猫", "鳥"), filter(state = CardStateFilter.DUE))
        assertEquals(listOf("猫"), filter(state = CardStateFilter.NEW))
        assertEquals(listOf("鳥"), filter(state = CardStateFilter.LEARNING))
        assertEquals(listOf("犬", "猫科"), filter(state = CardStateFilter.REVIEW))
        assertEquals(listOf("魚"), filter(state = CardStateFilter.SUSPENDED))
        // Relearning counts as learning; a suspended card is never "due".
        val relearning = cards[0].copy(state = ReviewState.RELEARNING)
        assertEquals(
            true,
            ReviewCardBrowser.matchesState(relearning, CardStateFilter.LEARNING, now),
        )
        assertEquals(
            false,
            ReviewCardBrowser.matchesState(cards[3].copy(dueAt = now - 1L), CardStateFilter.DUE, now),
        )
        // Due is evaluated against the supplied clock, not the card's state.
        assertEquals(false, ReviewCardBrowser.matchesState(cards[1], CardStateFilter.DUE, now))
        assertEquals(true, ReviewCardBrowser.matchesState(cards[1], CardStateFilter.DUE, now + day))
    }

    @Test
    fun searchMatchesTextFieldsTagsClozeAndDeckNameCaseInsensitively() {
        assertEquals(listOf("猫"), filter(query = "CAT"))
        assertEquals(listOf("猫", "犬", "鳥"), filter(query = "animals"))
        assertEquals(listOf("猫", "猫科"), filter(query = "猫"))
        assertEquals(listOf("猫科"), filter(query = "feline"))
        // Search also matches the revealed cloze sentence, context and the deck name.
        assertEquals(listOf("猫", "猫科"), filter(query = "好き"))
        assertEquals(listOf("魚"), filter(query = "parked"))
        // Multiple space-separated terms must all match.
        assertEquals(listOf("猫"), filter(query = "n5 animals"))
        assertEquals(emptyList<String>(), filter(query = "cat fish"))
        // A blank query keeps every card.
        assertEquals(listOf("猫", "犬", "鳥", "魚", "猫科"), filter(query = "   "))
    }

    @Test
    fun combinesDeckStateAndQuery() {
        assertEquals(listOf("犬"), filter(deckId = "d1", state = CardStateFilter.REVIEW, query = "pets"))
        assertEquals(emptyList<String>(), filter(deckId = "d1", state = CardStateFilter.SUSPENDED))
        assertEquals(listOf("鳥"), filter(deckId = "d1", state = CardStateFilter.DUE, query = "bird"))
    }
}
