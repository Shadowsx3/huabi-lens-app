package com.huabi.lens.review

import com.huabi.lens.Prefs
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric tests for the deck & card studio store layer: multiple decks per
 * language, legacy single-deck migration, cloze cards, tags, rename/move,
 * duplicate, delete + undo and JSON persistence.
 */
@RunWith(RobolectricTestRunner::class)
class ReviewDeckStudioStoreTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val t0 = 1_700_000_000_000L
    private val day = ReviewScheduler.DAY_MS

    @Before
    fun setUp() {
        ReviewDeckStore.resetForTest(ctx)
        Prefs(ctx).reviewFsrsEnabled = false
    }

    @After
    fun tearDown() {
        ReviewDeckStore.resetForTest(ctx)
        Prefs(ctx).reviewFsrsEnabled = true
    }

    private fun writeDeckFile(text: String) {
        val file = ReviewDeckStore.fileFor(ctx)
        file.parentFile?.mkdirs()
        file.writeText(text, Charsets.UTF_8)
        ReviewDeckStore.clearMemoryForTest()
    }

    // ------------------------------------------------------------ default deck

    @Test
    fun everyLanguageStartsWithOneDefaultDeck() {
        val decks = ReviewDeckStore.decks(ctx, "ja")
        assertEquals(1, decks.size)
        assertTrue(decks[0].isDefault)
        assertEquals(ReviewDeckStore.DEFAULT_DECK_ID, decks[0].id)
        assertEquals("ja", decks[0].lang)
        assertNotNull(ReviewDeckStore.deck(ctx, "ja", ReviewDeckStore.DEFAULT_DECK_ID))
        assertNull(ReviewDeckStore.deck(ctx, "ja", "missing"))
        val summaries = ReviewDeckStore.deckSummaries(ctx, "ja", t0)
        assertEquals(1, summaries.size)
        assertEquals(ReviewCounts(), summaries[0].counts)
        // Unknown custom deck queries are empty, never the whole language.
        assertTrue(ReviewDeckStore.listInDeck(ctx, "ja", "missing").isEmpty())
        assertEquals(ReviewCounts(), ReviewDeckStore.countsInDeck(ctx, "ja", "missing", t0))
        assertTrue(ReviewDeckStore.dueCardsInDeck(ctx, "ja", "missing", 10, t0).isEmpty())
        assertNull(ReviewDeckStore.cardInDeck(ctx, "ja", "missing", "猫"))
    }

    // -------------------------------------------------------------- deck CRUD

    @Test
    fun createRenameAndValidateDeckNames() {
        assertNull(ReviewDeckStore.createDeck(ctx, "ja", "   ", t0))
        val kanji = ReviewDeckStore.createDeck(ctx, "ja", "  Kanji  N3 ", t0 + 1)
        assertNotNull(kanji)
        kanji!!
        assertEquals("Kanji N3", kanji.name)
        assertEquals("ja", kanji.lang)
        assertFalse(kanji.isDefault)
        assertEquals(t0 + 1, kanji.createdAt)
        assertEquals(t0 + 1, kanji.updatedAt)

        // Duplicate names (case-insensitive) are rejected, including "Default".
        assertNull(ReviewDeckStore.createDeck(ctx, "ja", "kanji n3", t0 + 2))
        assertNull(ReviewDeckStore.createDeck(ctx, "ja", "default", t0 + 2))

        // Same deck name in another language is fine.
        val thai = ReviewDeckStore.createDeck(ctx, "th", "Kanji N3", t0 + 3)
        assertNotNull(thai)
        assertTrue(thai!!.id != kanji.id)

        // Creation order: default first, then customs.
        val decks = ReviewDeckStore.decks(ctx, "ja")
        assertEquals(listOf(ReviewDeckStore.DEFAULT_DECK_ID, kanji.id), decks.map { it.id })

        // Rename to a new name and no-op on the same name.
        val renamed = ReviewDeckStore.renameDeck(ctx, "ja", kanji.id, "  Kanji  ", t0 + 4)
        assertNotNull(renamed)
        assertEquals("Kanji", renamed!!.name)
        assertEquals(t0 + 4, renamed.updatedAt)
        val noop = ReviewDeckStore.renameDeck(ctx, "ja", kanji.id, "Kanji", t0 + 99)
        assertEquals(t0 + 4, noop!!.updatedAt)

        val other = ReviewDeckStore.createDeck(ctx, "ja", "Vocabulary", t0 + 5)!!
        assertNull(ReviewDeckStore.renameDeck(ctx, "ja", other.id, "kanji", t0 + 6))
        assertNull(ReviewDeckStore.renameDeck(ctx, "ja", other.id, "  ", t0 + 6))
        assertNull(ReviewDeckStore.renameDeck(ctx, "ja", "missing", "Anything", t0 + 6))
        assertEquals("Kanji", ReviewDeckStore.deck(ctx, "ja", kanji.id)!!.name)

        // The default deck itself can be renamed; its id stays "default".
        val renamedDefault = ReviewDeckStore.renameDeck(ctx, "ja", ReviewDeckStore.DEFAULT_DECK_ID, "Inbox", t0 + 7)!!
        assertEquals("Inbox", renamedDefault.name)
        assertTrue(renamedDefault.isDefault)
        assertNull(ReviewDeckStore.renameDeck(ctx, "ja", ReviewDeckStore.DEFAULT_DECK_ID, "kanji", t0 + 8))

        // Everything survives a simulated restart.
        ReviewDeckStore.clearMemoryForTest()
        assertEquals("Inbox", ReviewDeckStore.deck(ctx, "ja", ReviewDeckStore.DEFAULT_DECK_ID)!!.name)
        assertEquals("Kanji", ReviewDeckStore.deck(ctx, "ja", kanji.id)!!.name)
        assertEquals(3, ReviewDeckStore.decks(ctx, "ja").size)
    }

    @Test
    fun deckLimitIsEnforcedAndIdsStayUnique() {
        val ids = HashSet<String>()
        val names = ArrayList<String>()
        repeat(ReviewDeckStore.MAX_DECKS_PER_LANG - 1) { i ->
            val deck = ReviewDeckStore.createDeck(ctx, "ja", "Deck $i", t0)
            assertNotNull(deck)
            ids += deck!!.id
            names += deck.name
        }
        assertEquals(ReviewDeckStore.MAX_DECKS_PER_LANG - 1, ids.size)
        assertEquals(ReviewDeckStore.MAX_DECKS_PER_LANG, ReviewDeckStore.decks(ctx, "ja").size)
        // Same timestamp still yields distinct ids.
        assertNull(ReviewDeckStore.createDeck(ctx, "ja", "One too many", t0))
        assertNull(ReviewDeckStore.duplicateDeck(ctx, "ja", ReviewDeckStore.DEFAULT_DECK_ID, nowMs = t0))
        assertNull(ReviewDeckStore.duplicateDeck(ctx, "ja", ReviewDeckStore.DEFAULT_DECK_ID, nowMs = t0 + 500))
    }

    // ------------------------------------------------------------ cards in decks

    @Test
    fun sameWordCanLiveInDefaultAndCustomDecksWithoutColliding() {
        val custom = ReviewDeckStore.createDeck(ctx, "ja", "Kanji", t0)!!
        val defaultCard = ReviewDeckStore.addCard(ctx, "ja", "猫", reading = "ねこ", gloss = "cat", nowMs = t0)!!
        val customCard = ReviewDeckStore.addCard(
            ctx, "ja", "猫", reading = "ねこ", gloss = "cat (deck)", nowMs = t0,
            deckId = custom.id,
        )!!
        assertEquals("ja|猫", defaultCard.id)
        assertEquals("ja|${custom.id}|猫", customCard.id)
        assertEquals(ReviewDeckStore.DEFAULT_DECK_ID, defaultCard.deckId)
        assertEquals(custom.id, customCard.deckId)
        assertEquals(2, ReviewDeckStore.totalCount(ctx, "ja"))
        assertEquals(2, ReviewDeckStore.list(ctx, "ja").size)
        assertEquals(1, ReviewDeckStore.listInDeck(ctx, "ja", custom.id).size)
        assertEquals(1, ReviewDeckStore.listInDeck(ctx, "ja", ReviewDeckStore.DEFAULT_DECK_ID).size)

        val customCounts = ReviewDeckStore.countsInDeck(ctx, "ja", custom.id, t0)
        assertEquals(ReviewCounts(total = 1, due = 1, new = 1), customCounts)
        assertEquals(1, ReviewDeckStore.dueCardsInDeck(ctx, "ja", custom.id, 10, t0).size)
        assertEquals(listOf(defaultCard), ReviewDeckStore.dueCardsInDeck(ctx, "ja", ReviewDeckStore.DEFAULT_DECK_ID, 10, t0))
        assertEquals(defaultCard, ReviewDeckStore.card(ctx, "ja", "猫"))
        assertEquals(customCard, ReviewDeckStore.cardInDeck(ctx, "ja", custom.id, "猫"))
        assertEquals(customCard, ReviewDeckStore.cardById(ctx, customCard.id))

        val summaries = ReviewDeckStore.deckSummaries(ctx, "ja", t0)
        assertEquals(1, summaries.first { it.deck.isDefault }.counts.total)
        assertEquals(1, summaries.first { !it.deck.isDefault }.counts.total)

        // Unknown deck id on addCard falls back to the default deck.
        val fallback = ReviewDeckStore.addCard(ctx, "ja", "犬", gloss = "dog", deckId = "nope", nowMs = t0)!!
        assertEquals(ReviewDeckStore.DEFAULT_DECK_ID, fallback.deckId)
        assertEquals("ja|犬", fallback.id)
    }

    @Test
    fun gradingAndSuspendingCustomDeckCardsByIdKeepsDeckAndSchedule() {
        val custom = ReviewDeckStore.createDeck(ctx, "ja", "Verbs", t0)!!
        val card = ReviewDeckStore.addCard(ctx, "ja", "走る", gloss = "to run", nowMs = t0, deckId = custom.id)!!
        val parked = ReviewDeckStore.setSuspendedById(ctx, card.id, true, t0 + 10)!!
        assertTrue(parked.suspended)
        assertEquals(ReviewState.SUSPENDED, parked.state)
        assertEquals(ReviewCounts(total = 1, suspended = 1), ReviewDeckStore.countsInDeck(ctx, "ja", custom.id, t0 + 20))

        // Grading a suspended card is a no-op and keeps the custom deck id.
        assertEquals(parked, ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.GOOD, t0 + 30))

        val resumed = ReviewDeckStore.setSuspendedById(ctx, card.id, false, t0 + 40)!!
        assertFalse(resumed.suspended)
        assertEquals(ReviewState.NEW, resumed.state)
        val graded = ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.GOOD, t0 + 50)!!
        assertEquals(ReviewState.REVIEW, graded.state)
        assertEquals(t0 + 50 + day, graded.dueAt)
        assertEquals(custom.id, graded.deckId)
        assertEquals(graded, ReviewDeckStore.cardInDeck(ctx, "ja", custom.id, "走る"))
        assertNull(ReviewDeckStore.card(ctx, "ja", "走る"))
        assertEquals(ReviewCounts(total = 1, due = 0, review = 1), ReviewDeckStore.countsInDeck(ctx, "ja", custom.id, t0 + 60))
    }

    // ------------------------------------------------------------ cloze & tags

    @Test
    fun clozeCardsValidateMarkupAndMergeWithoutDowngrading() {
        // A cloze card needs valid {{cN::...}} markup and a non-blank word.
        assertNull(
            ReviewDeckStore.addCard(
                ctx, "ja", "猫", nowMs = t0, cardKind = ReviewCardKind.CLOZE,
                clozeText = "私は猫が好きです",
            ),
        )
        assertNull(
            ReviewDeckStore.addCard(
                ctx, "ja", " ", nowMs = t0, cardKind = ReviewCardKind.CLOZE, clozeText = "{{c1::猫}}",
            ),
        )

        val cloze = ReviewDeckStore.addCard(
            ctx,
            lang = "ja",
            word = "猫",
            reading = "ねこ",
            gloss = "cat",
            context = "I like cats.",
            source = ReviewDeckStore.SOURCE_MANUAL,
            nowMs = t0,
            cardKind = ReviewCardKind.CLOZE,
            clozeText = "私は{{c1::猫::animal}}が好きです",
            tags = listOf("N5", "n5", "  animals ", "", "x".repeat(40)),
        )!!
        assertEquals(ReviewCardKind.CLOZE, cloze.cardKind)
        assertEquals("私は{{c1::猫::animal}}が好きです", cloze.clozeText)
        assertEquals(listOf("N5", "animals", "x".repeat(ReviewDeckStore.MAX_TAG_LENGTH)), cloze.tags)
        assertTrue(cloze.isCloze)

        // Lookup-style addCard without kind/cloze keeps cloze data and fills the gloss.
        val merged = ReviewDeckStore.addCard(
            ctx, "ja", "猫", gloss = "feline", context = "note", nowMs = t0 + 5,
        )!!
        assertEquals(ReviewCardKind.CLOZE, merged.cardKind)
        assertEquals("私は{{c1::猫::animal}}が好きです", merged.clozeText)
        assertEquals("feline", merged.gloss)
        assertEquals("note", merged.context)
        assertEquals(listOf("N5", "animals", "x".repeat(ReviewDeckStore.MAX_TAG_LENGTH)), merged.tags)
        assertEquals(t0 + 5, merged.updatedAt)

        // A basic card converts to cloze in place when given valid markup.
        val basic = ReviewDeckStore.addCard(ctx, "ja", "犬", gloss = "dog", nowMs = t0)!!
        assertEquals(ReviewCardKind.BASIC, basic.cardKind)
        val converted = ReviewDeckStore.addCard(
            ctx, "ja", "犬", nowMs = t0 + 10,
            cardKind = ReviewCardKind.CLOZE, clozeText = "{{c1::犬}}が走る", tags = listOf("pets"),
        )!!
        assertEquals(ReviewCardKind.CLOZE, converted.cardKind)
        assertEquals("{{c1::犬}}が走る", converted.clozeText)
        assertEquals(listOf("pets"), converted.tags)
        assertEquals("dog", converted.gloss)

        // Invalid markup never overwrites an existing card.
        assertNull(
            ReviewDeckStore.addCard(
                ctx, "ja", "犬", nowMs = t0 + 20,
                cardKind = ReviewCardKind.CLOZE, clozeText = "no markup",
            ),
        )
        assertEquals("{{c1::犬}}が走る", ReviewDeckStore.card(ctx, "ja", "犬")!!.clozeText)

        // Persists across restart.
        ReviewDeckStore.clearMemoryForTest()
        val reloaded = ReviewDeckStore.card(ctx, "ja", "猫")!!
        assertEquals(ReviewCardKind.CLOZE, reloaded.cardKind)
        assertEquals("私は{{c1::猫::animal}}が好きです", reloaded.clozeText)
        assertEquals(merged.tags, reloaded.tags)
        assertEquals("猫", ClozeSupport.answer(reloaded.clozeText))
    }

    @Test
    fun tagHelpersNormalizeSplitCapAndApplyInBulk() {
        assertEquals(listOf("a", "b", "c", "d", "e"), ReviewDeckStore.splitTags("a, b，c;d、e"))
        assertEquals(emptyList<String>(), ReviewDeckStore.splitTags(" , ， "))
        assertEquals(
            listOf("n5", "N4", "Kanji"),
            ReviewDeckStore.normalizeTags(listOf(" n5 ", "N5", "N4", "", "Kanji")),
        )
        val capped = ReviewDeckStore.normalizeTags((1..40).map { "t$it" })
        assertEquals(ReviewDeckStore.MAX_TAGS, capped.size)

        val a = ReviewDeckStore.addCard(ctx, "th", "กิน", gloss = "to eat", nowMs = t0)!!
        val b = ReviewDeckStore.addCard(ctx, "th", "ดื่ม", gloss = "to drink", nowMs = t0)!!
        assertEquals(2, ReviewDeckStore.addTagsToCards(ctx, listOf(a.id, b.id, "missing"), listOf("food", "Food", "verb"), t0 + 1))
        assertEquals(0, ReviewDeckStore.addTagsToCards(ctx, listOf(a.id), listOf("FOOD"), t0 + 2))
        assertEquals(2, ReviewDeckStore.addTagsToCards(ctx, listOf(a.id, b.id), listOf("verb", "n5"), t0 + 3))
        val first = ReviewDeckStore.cardById(ctx, a.id)!!
        assertEquals(listOf("food", "verb", "n5"), first.tags)
        assertEquals(t0 + 3, first.updatedAt)
        assertEquals(0, ReviewDeckStore.addTagsToCards(ctx, listOf(a.id), listOf("  "), t0 + 4))

        ReviewDeckStore.clearMemoryForTest()
        assertEquals(listOf("food", "verb", "n5"), ReviewDeckStore.cardById(ctx, a.id)!!.tags)
    }

    // ---------------------------------------------------------------- updateCard

    @Test
    fun updateCardCanRenameMoveConvertAndEditClozeWithoutTouchingSchedule() {
        val custom = ReviewDeckStore.createDeck(ctx, "ja", "Sentences", t0)!!
        val added = ReviewDeckStore.addCard(
            ctx, "ja", "猫", reading = "ねこ", gloss = "cat", context = "猫がいる", nowMs = t0,
        )!!
        val graded = ReviewDeckStore.gradeById(ctx, added.id, ReviewGrade.GOOD, t0)!!
        assertEquals(ReviewState.REVIEW, graded.state)

        // Rename the word: id changes, schedule/content is preserved.
        val renamed = ReviewDeckStore.updateCard(
            ctx, id = graded.id, word = " 猫科 ", nowMs = t0 + 10,
        )!!
        assertEquals("ja|猫科", renamed.id)
        assertEquals("猫科", renamed.word)
        assertEquals(graded.state, renamed.state)
        assertEquals(graded.dueAt, renamed.dueAt)
        assertEquals(graded.ease, renamed.ease)
        assertEquals(graded.repetitions, renamed.repetitions)
        assertEquals(graded.lastReviewedAt, renamed.lastReviewedAt)
        assertEquals(t0 + 10, renamed.updatedAt)
        assertNull(ReviewDeckStore.cardById(ctx, graded.id))
        assertEquals(renamed, ReviewDeckStore.cardById(ctx, "ja|猫科"))

        // Convert to a cloze card in a custom deck in one edit.
        val converted = ReviewDeckStore.updateCard(
            ctx,
            id = renamed.id,
            deckId = custom.id,
            cardKind = ReviewCardKind.CLOZE,
            clozeText = "私は{{c1::猫科}}が好きです",
            tags = listOf("animals", "N5"),
            nowMs = t0 + 20,
        )!!
        assertEquals("ja|${custom.id}|猫科", converted.id)
        assertEquals(custom.id, converted.deckId)
        assertEquals(ReviewCardKind.CLOZE, converted.cardKind)
        assertEquals("私は{{c1::猫科}}が好きです", converted.clozeText)
        assertEquals(listOf("animals", "N5"), converted.tags)
        assertEquals(graded.dueAt, converted.dueAt)
        assertEquals(graded.state, converted.state)
        assertEquals(listOf(converted), ReviewDeckStore.listInDeck(ctx, "ja", custom.id))
        assertNull(ReviewDeckStore.card(ctx, "ja", "猫科"))

        // Cloze edits and blank-field clearing work; null keeps fields.
        val editedCloze = ReviewDeckStore.updateCard(
            ctx, id = converted.id,
            clozeText = "私は{{c1::猫科::ねこか}}が好きです",
            gloss = "",
            nowMs = t0 + 30,
        )!!
        assertEquals("私は{{c1::猫科::ねこか}}が好きです", editedCloze.clozeText)
        assertEquals("", editedCloze.gloss)
        assertEquals("ねこ", editedCloze.reading)
        assertEquals("猫がいる", editedCloze.context)

        // Invalid cloze edits and empty words are rejected.
        assertNull(ReviewDeckStore.updateCard(ctx, id = editedCloze.id, clozeText = "plain", nowMs = t0 + 40))
        assertNull(ReviewDeckStore.updateCard(ctx, id = editedCloze.id, word = "   ", nowMs = t0 + 40))
        assertNull(ReviewDeckStore.updateCard(ctx, id = editedCloze.id, deckId = "missing", nowMs = t0 + 40))
        assertNull(ReviewDeckStore.updateCard(ctx, id = "ja|missing", gloss = "x", nowMs = t0 + 40))
        assertEquals("私は{{c1::猫科::ねこか}}が好きです", ReviewDeckStore.cardById(ctx, editedCloze.id)!!.clozeText)

        // Converting back to basic clears the cloze field.
        val backToBasic = ReviewDeckStore.updateCard(
            ctx, id = editedCloze.id, cardKind = ReviewCardKind.BASIC, clozeText = "ignored", nowMs = t0 + 50,
        )!!
        assertEquals(ReviewCardKind.BASIC, backToBasic.cardKind)
        assertEquals("", backToBasic.clozeText)
        assertFalse(backToBasic.isCloze)

        // Tags are replaced by an explicit list and cleared by a blank list.
        val tagged = ReviewDeckStore.updateCard(ctx, id = backToBasic.id, tags = listOf("one", "two", "ONE"), nowMs = t0 + 60)!!
        assertEquals(listOf("one", "two"), tagged.tags)
        val cleared = ReviewDeckStore.updateCard(ctx, id = tagged.id, tags = emptyList(), nowMs = t0 + 70)!!
        assertEquals(emptyList<String>(), cleared.tags)

        // Rename/move conflict checks.
        ReviewDeckStore.addCard(ctx, "ja", "犬", gloss = "dog", nowMs = t0)!!
        ReviewDeckStore.addCard(ctx, "ja", "鳥", gloss = "bird", nowMs = t0, deckId = custom.id)!!
        // "鳥" already exists in the custom deck, so renaming within that deck conflicts.
        assertNull(ReviewDeckStore.updateCard(ctx, id = cleared.id, word = "鳥", nowMs = t0 + 80))
        // The same word exists in another deck (default "犬"), which is not a conflict here.
        val renamedToInu = ReviewDeckStore.updateCard(ctx, id = cleared.id, word = "犬", nowMs = t0 + 85)!!
        assertEquals("ja|${custom.id}|犬", renamedToInu.id)
        val inDefault = ReviewDeckStore.updateCard(ctx, id = renamedToInu.id, deckId = ReviewDeckStore.DEFAULT_DECK_ID, nowMs = t0 + 90)
        // Moving into the default deck collides with its own "犬", so the move is rejected.
        assertNull(inDefault)
        val backToCat = ReviewDeckStore.updateCard(ctx, id = renamedToInu.id, word = "猫科", nowMs = t0 + 95)!!
        val movedDefault = ReviewDeckStore.updateCard(ctx, id = backToCat.id, deckId = ReviewDeckStore.DEFAULT_DECK_ID, nowMs = t0 + 96)!!
        assertEquals("ja|猫科", movedDefault.id)
        assertEquals(ReviewDeckStore.DEFAULT_DECK_ID, movedDefault.deckId)
        // Moving back into the custom deck where the same word can coexist works.
        val backCustom = ReviewDeckStore.updateCard(ctx, id = movedDefault.id, deckId = custom.id, nowMs = t0 + 100)!!
        assertEquals("ja|${custom.id}|猫科", backCustom.id)
        // An identical resubmit is a no-op and keeps updatedAt.
        val noop = ReviewDeckStore.updateCard(
            ctx, id = backCustom.id, word = "猫科", reading = "ねこ", gloss = "", context = "猫がいる",
            deckId = custom.id, cardKind = ReviewCardKind.BASIC, clozeText = "", tags = emptyList(), nowMs = t0 + 999,
        )!!
        assertEquals(backCustom.updatedAt, noop.updatedAt)

        ReviewDeckStore.clearMemoryForTest()
        assertEquals(backCustom, ReviewDeckStore.cardById(ctx, backCustom.id))
    }

    // -------------------------------------------------------------- move / bulk

    @Test
    fun moveCardsMovesBetweenDecksAndSkipsConflicts() {
        val a = ReviewDeckStore.createDeck(ctx, "ja", "A", t0)!!
        val b = ReviewDeckStore.createDeck(ctx, "ja", "B", t0)!!
        val defaultCat = ReviewDeckStore.addCard(ctx, "ja", "猫", gloss = "cat", nowMs = t0)!!
        val customCat = ReviewDeckStore.addCard(ctx, "ja", "猫", gloss = "cat custom", nowMs = t0, deckId = a.id)!!
        val customDog = ReviewDeckStore.addCard(ctx, "ja", "犬", gloss = "dog", nowMs = t0, deckId = a.id)!!
        val gradedDog = ReviewDeckStore.gradeById(ctx, customDog.id, ReviewGrade.GOOD, t0 + 10)!!

        // Moving "猫" from A into the default deck collides with the default "猫".
        val conflict = ReviewDeckStore.moveCards(ctx, listOf(customCat.id), ReviewDeckStore.DEFAULT_DECK_ID, t0 + 20)
        assertEquals(CardMoveResult(moved = 0, skipped = 1), conflict)
        // Unknown, same-deck and missing ids are skipped.
        val skipped = ReviewDeckStore.moveCards(
            ctx, listOf(customCat.id, "ja|missing", defaultCat.id), a.id, t0 + 20,
        )
        assertEquals(CardMoveResult(moved = 0, skipped = 3), skipped)
        val unknownDeck = ReviewDeckStore.moveCards(ctx, listOf(customCat.id), "nope", t0 + 20)
        assertEquals(CardMoveResult(moved = 0, skipped = 1), unknownDeck)

        // Moving "犬" from A to B works, keeps schedule and drops the old id.
        val moved = ReviewDeckStore.moveCards(ctx, listOf(customDog.id), b.id, t0 + 30)
        assertEquals(CardMoveResult(moved = 1, skipped = 0), moved)
        assertNull(ReviewDeckStore.cardById(ctx, customDog.id))
        val newDog = ReviewDeckStore.cardInDeck(ctx, "ja", b.id, "犬")!!
        assertEquals("ja|${b.id}|犬", newDog.id)
        assertEquals(b.id, newDog.deckId)
        assertEquals(gradedDog.dueAt, newDog.dueAt)
        assertEquals(ReviewState.REVIEW, newDog.state)
        assertEquals(t0 + 30, newDog.updatedAt)
        assertTrue(ReviewDeckStore.listInDeck(ctx, "ja", a.id).none { it.word == "犬" })

        // Move default "猫" into empty deck A (which already has a custom "猫") -> conflict.
        val defaultToA = ReviewDeckStore.moveCards(ctx, listOf(defaultCat.id), a.id, t0 + 40)
        assertEquals(CardMoveResult(moved = 0, skipped = 1), defaultToA)

        // Move custom "猫" from A to B (free) works.
        assertEquals(CardMoveResult(moved = 1, skipped = 0), ReviewDeckStore.moveCards(ctx, listOf(customCat.id), b.id, t0 + 50))
        assertEquals(2, ReviewDeckStore.countsInDeck(ctx, "ja", b.id, t0 + 50).total)
        assertEquals(0, ReviewDeckStore.countsInDeck(ctx, "ja", a.id, t0 + 50).total)

        ReviewDeckStore.clearMemoryForTest()
        assertEquals(2, ReviewDeckStore.listInDeck(ctx, "ja", b.id).size)
        assertEquals("cat custom", ReviewDeckStore.cardInDeck(ctx, "ja", b.id, "猫")!!.gloss)
    }

    @Test
    fun removeCardsAndRestoreCardsRoundTripSchedules() {
        val custom = ReviewDeckStore.createDeck(ctx, "ja", "Mine", t0)!!
        val one = ReviewDeckStore.addCard(ctx, "ja", "猫", gloss = "cat", nowMs = t0)!!
        val two = ReviewDeckStore.addCard(ctx, "ja", "犬", gloss = "dog", nowMs = t0, deckId = custom.id)!!
        val gradedTwo = ReviewDeckStore.gradeById(ctx, two.id, ReviewGrade.GOOD, t0 + 10)!!

        assertNull(ReviewDeckStore.removeById(ctx, "ja|missing"))
        val removed = ReviewDeckStore.removeCards(ctx, listOf(one.id, two.id, "ja|missing"))
        assertEquals(listOf(one, gradedTwo), removed)
        assertTrue(ReviewDeckStore.list(ctx, "ja").isEmpty())
        assertEquals(0, ReviewDeckStore.totalCount(ctx, "ja"))

        assertEquals(2, ReviewDeckStore.restoreCards(ctx, removed))
        // Existing ids are not overwritten.
        assertEquals(0, ReviewDeckStore.restoreCards(ctx, removed))
        assertEquals(gradedTwo, ReviewDeckStore.cardById(ctx, gradedTwo.id))
        assertEquals(one, ReviewDeckStore.cardById(ctx, one.id))
        assertEquals(custom.id, ReviewDeckStore.cardById(ctx, gradedTwo.id)!!.deckId)

        ReviewDeckStore.clearMemoryForTest()
        assertEquals(listOf(one, gradedTwo).map { it.id }.toSet(), ReviewDeckStore.list(ctx, "ja").map { it.id }.toSet())
        val single = ReviewDeckStore.removeById(ctx, one.id)!!
        assertEquals(one, single)
    }

    // ----------------------------------------------------- duplicate / delete / undo

    @Test
    fun duplicateDeckCopiesCardsAsFreshNewCardsAndKeepsSource() {
        val source = ReviewDeckStore.createDeck(ctx, "ja", "Core", t0)!!
        val basic = ReviewDeckStore.addCard(ctx, "ja", "猫", gloss = "cat", nowMs = t0, deckId = source.id)!!
        val graded = ReviewDeckStore.gradeById(ctx, basic.id, ReviewGrade.GOOD, t0 + 10)!!
        val cloze = ReviewDeckStore.addCard(
            ctx, "ja", "犬", gloss = "dog", context = "note", nowMs = t0, deckId = source.id,
            cardKind = ReviewCardKind.CLOZE, clozeText = "{{c1::犬}}が走る", tags = listOf("pets"),
        )!!

        val copy = ReviewDeckStore.duplicateDeck(ctx, "ja", source.id, nowMs = t0 + 100)!!
        assertEquals("Core (copy)", copy.name)
        assertFalse(copy.isDefault)
        assertTrue(copy.id != source.id)
        val copies = ReviewDeckStore.listInDeck(ctx, "ja", copy.id)
        assertEquals(2, copies.size)
        val copiedBasic = copies.first { it.word == "猫" }
        assertEquals("ja|${copy.id}|猫", copiedBasic.id)
        assertEquals(copy.id, copiedBasic.deckId)
        assertEquals("cat", copiedBasic.gloss)
        assertEquals(ReviewState.NEW, copiedBasic.state)
        assertEquals(t0 + 100, copiedBasic.dueAt)
        assertEquals(0f, copiedBasic.intervalDays, 0f)
        assertEquals(ReviewScheduler.INITIAL_EASE, copiedBasic.ease, 0f)
        assertEquals(0, copiedBasic.repetitions)
        assertNull(copiedBasic.lastGrade)
        val copiedCloze = copies.first { it.word == "犬" }
        assertEquals(ReviewCardKind.CLOZE, copiedCloze.cardKind)
        assertEquals("{{c1::犬}}が走る", copiedCloze.clozeText)
        assertEquals(listOf("pets"), copiedCloze.tags)
        assertEquals("note", copiedCloze.context)

        // Source cards are untouched.
        assertEquals(graded, ReviewDeckStore.cardById(ctx, graded.id))
        assertEquals(cloze, ReviewDeckStore.cardById(ctx, cloze.id))

        // A second copy gets a unique name; a localized name is used when given.
        val copy2 = ReviewDeckStore.duplicateDeck(ctx, "ja", source.id, nowMs = t0 + 200)!!
        assertEquals("Core (copy) 2", copy2.name)
        val localized = ReviewDeckStore.duplicateDeck(ctx, "ja", source.id, name = "Copia de Core", nowMs = t0 + 300)!!
        assertEquals("Copia de Core", localized.name)
        // Duplicating the default empty deck is allowed too.
        val defaultCopy = ReviewDeckStore.duplicateDeck(ctx, "ja", ReviewDeckStore.DEFAULT_DECK_ID, nowMs = t0 + 400)!!
        assertEquals("Default (copy)", defaultCopy.name)
        assertTrue(ReviewDeckStore.listInDeck(ctx, "ja", defaultCopy.id).isEmpty())
        assertNull(ReviewDeckStore.duplicateDeck(ctx, "ja", "missing", nowMs = t0 + 500))

        ReviewDeckStore.clearMemoryForTest()
        assertEquals(2, ReviewDeckStore.listInDeck(ctx, "ja", copy.id).size)
        assertEquals(6, ReviewDeckStore.decks(ctx, "ja").size)
    }

    @Test
    fun deleteCustomDeckRemovesDeckAndCardsAndUndoRestoresEverything() {
        val keep = ReviewDeckStore.createDeck(ctx, "ja", "Keep", t0)!!
        val doomed = ReviewDeckStore.createDeck(ctx, "ja", "Doomed", t0 + 1)!!
        val defaultCard = ReviewDeckStore.addCard(ctx, "ja", "猫", gloss = "cat", nowMs = t0)!!
        val doomedCard = ReviewDeckStore.addCard(ctx, "ja", "犬", gloss = "dog", nowMs = t0, deckId = doomed.id)!!
        val graded = ReviewDeckStore.gradeById(ctx, doomedCard.id, ReviewGrade.GOOD, t0 + 10)!!
        val keepCard = ReviewDeckStore.addCard(ctx, "ja", "鳥", gloss = "bird", nowMs = t0, deckId = keep.id)!!

        val result = ReviewDeckStore.deleteDeck(ctx, "ja", doomed.id)
        assertTrue(result.deleted)
        assertEquals("Doomed", result.deck!!.name)
        assertEquals(listOf(graded), result.removedCards)
        assertNull(ReviewDeckStore.deck(ctx, "ja", doomed.id))
        assertTrue(ReviewDeckStore.listInDeck(ctx, "ja", doomed.id).isEmpty())
        assertEquals(2, ReviewDeckStore.totalCount(ctx, "ja"))
        assertNotNull(ReviewDeckStore.cardById(ctx, defaultCard.id))
        assertEquals(keepCard, ReviewDeckStore.cardById(ctx, keepCard.id))
        assertNull(ReviewDeckStore.cardById(ctx, graded.id))

        // Unknown deck delete reports nothing deleted.
        val missing = ReviewDeckStore.deleteDeck(ctx, "ja", "missing")
        assertFalse(missing.deleted)
        assertTrue(missing.removedCards.isEmpty())

        // Persisted deletion.
        ReviewDeckStore.clearMemoryForTest()
        assertNull(ReviewDeckStore.deck(ctx, "ja", doomed.id))
        assertEquals(2, ReviewDeckStore.decks(ctx, "ja").size)

        // Undo restores the deck (same id/name) and the card with its schedule.
        assertEquals(1, ReviewDeckStore.restoreDeck(ctx, "ja", result.deck!!, result.removedCards))
        ReviewDeckStore.clearMemoryForTest()
        val restoredDeck = ReviewDeckStore.deck(ctx, "ja", doomed.id)!!
        assertEquals("Doomed", restoredDeck.name)
        assertEquals(graded, ReviewDeckStore.cardById(ctx, graded.id))
        assertEquals(3, ReviewDeckStore.totalCount(ctx, "ja"))
    }

    @Test
    fun deletingDefaultDeckRemovesItsCardsButKeepsTheDeckAndUndoRestores() {
        val custom = ReviewDeckStore.createDeck(ctx, "ja", "Other", t0)!!
        val defaultCard = ReviewDeckStore.addCard(ctx, "ja", "猫", gloss = "cat", nowMs = t0)!!
        val customCard = ReviewDeckStore.addCard(ctx, "ja", "犬", gloss = "dog", nowMs = t0, deckId = custom.id)!!

        val result = ReviewDeckStore.deleteDeck(ctx, "ja", ReviewDeckStore.DEFAULT_DECK_ID)
        assertTrue(result.deleted)
        assertTrue(result.deck!!.isDefault)
        assertEquals(listOf(defaultCard), result.removedCards)
        // Default deck remains available (empty); custom deck and its card are untouched.
        assertNotNull(ReviewDeckStore.deck(ctx, "ja", ReviewDeckStore.DEFAULT_DECK_ID))
        assertTrue(ReviewDeckStore.listInDeck(ctx, "ja", ReviewDeckStore.DEFAULT_DECK_ID).isEmpty())
        assertEquals(listOf(customCard), ReviewDeckStore.listInDeck(ctx, "ja", custom.id))
        assertEquals(2, ReviewDeckStore.decks(ctx, "ja").size)

        assertEquals(1, ReviewDeckStore.restoreDeck(ctx, "ja", result.deck!!, result.removedCards))
        assertEquals(defaultCard, ReviewDeckStore.cardById(ctx, defaultCard.id))
        assertEquals(2, ReviewDeckStore.decks(ctx, "ja").size)
    }

    @Test
    fun deckFieldsSurviveRestartEvenWithNoCards() {
        val empty = ReviewDeckStore.createDeck(ctx, "zh", "Empty", t0)!!
        ReviewDeckStore.renameDeck(ctx, "zh", empty.id, "Still empty", t0 + 1)
        ReviewDeckStore.clearMemoryForTest()
        val decks = ReviewDeckStore.decks(ctx, "zh")
        assertEquals(listOf(ReviewDeckStore.DEFAULT_DECK_ID, empty.id), decks.map { it.id })
        assertEquals("Still empty", decks[1].name)
    }

    // ------------------------------------------------------- migration / JSON

    @Test
    fun versionOneDeckFileMigratesEveryCardIntoTheDefaultBasicDeck() {
        val legacy = """
            {"format":"huabi-review-deck","version":1,"exportedAt":123,"langs":{"th":{"cards":{
              "th|กิน":{"id":"th|กิน","lang":"th","word":"กิน","reading":"kin","gloss":"to eat",
                "context":"ฉันกินข้าว","source":"reader","createdAt":100,"updatedAt":200,
                "dueAt":86400100,"intervalDays":1,"ease":2.6,"repetitions":1,"lapses":0,
                "state":"REVIEW","lastReviewedAt":100,"lastGrade":"GOOD","suspended":false}
            }}}}
        """.trimIndent()
        writeDeckFile(legacy)

        val card = ReviewDeckStore.card(ctx, "th", "กิน")!!
        assertEquals("th|กิน", card.id)
        assertEquals(ReviewDeckStore.DEFAULT_DECK_ID, card.deckId)
        assertEquals(ReviewCardKind.BASIC, card.cardKind)
        assertEquals("", card.clozeText)
        assertTrue(card.tags.isEmpty())
        assertEquals(ReviewState.REVIEW, card.state)
        assertEquals(86400100L, card.dueAt)
        assertEquals(1, card.repetitions)
        assertFalse(card.isCloze)

        val decks = ReviewDeckStore.decks(ctx, "th")
        assertEquals(1, decks.size)
        assertTrue(decks[0].isDefault)
        assertEquals("Default", decks[0].name)
        assertEquals(1, ReviewDeckStore.countsInDeck(ctx, "th", ReviewDeckStore.DEFAULT_DECK_ID, 86_400_200L).review)
        assertEquals(ReviewCounts(total = 1, due = 1, review = 1), ReviewDeckStore.counts(ctx, "th", 86_400_100L))
    }

    @Test
    fun importJsonLoadsVersionOnePayloadAsDefaultDeck() {
        val legacy = """
            {"langs":{"ar":{"cards":{"ar|كتاب":{"word":"كتاب","reading":"kitaab","gloss":"book",
              "context":"هذا كتاب","source":"manual","createdAt":5,"updatedAt":5,"dueAt":5,
              "state":"NEW","suspended":false}}}}}
        """.trimIndent()
        assertEquals(1, ReviewDeckStore.importJson(ctx, legacy))
        val card = ReviewDeckStore.card(ctx, "ar", "كتاب")!!
        assertEquals(ReviewDeckStore.DEFAULT_DECK_ID, card.deckId)
        assertEquals(ReviewCardKind.BASIC, card.cardKind)
        assertEquals("book", card.gloss)
        assertEquals("هذا كتاب", card.context)
        assertEquals(1, ReviewDeckStore.decks(ctx, "ar").size)
    }

    @Test
    fun exportImportRoundTripsDecksClozeTagsAndSchedules() {
        val custom = ReviewDeckStore.createDeck(ctx, "ja", "Sentences", t0)!!
        val defaultCard = ReviewDeckStore.addCard(ctx, "ja", "猫", gloss = "cat", nowMs = t0)!!
        ReviewDeckStore.gradeById(ctx, defaultCard.id, ReviewGrade.GOOD, t0 + 10)
        ReviewDeckStore.addCard(
            ctx, "ja", "犬", reading = "いぬ", gloss = "dog", context = "translation", nowMs = t0,
            deckId = custom.id, cardKind = ReviewCardKind.CLOZE,
            clozeText = "{{c1::犬}}が走る", tags = listOf("pets", "N5"),
        )
        val suspended = ReviewDeckStore.addCard(ctx, "ja", "鳥", gloss = "bird", nowMs = t0, deckId = custom.id)!!
        ReviewDeckStore.setSuspendedById(ctx, suspended.id, true, t0 + 20)

        val beforeJa = ReviewDeckStore.list(ctx, "ja")
        val beforeDecks = ReviewDeckStore.decks(ctx, "ja")
        val json = ReviewDeckStore.exportJson(ctx, "ja", exportedAt = 999L)

        ReviewDeckStore.resetForTest(ctx)
        assertEquals(3, ReviewDeckStore.importJson(ctx, json))
        assertEquals(beforeJa.map { it.id }.toSet(), ReviewDeckStore.list(ctx, "ja").map { it.id }.toSet())
        assertEquals(beforeJa.toSet(), ReviewDeckStore.list(ctx, "ja").toSet())
        assertEquals(beforeDecks, ReviewDeckStore.decks(ctx, "ja"))

        val cloze = ReviewDeckStore.cardInDeck(ctx, "ja", custom.id, "犬")!!
        assertEquals(ReviewCardKind.CLOZE, cloze.cardKind)
        assertEquals("{{c1::犬}}が走る", cloze.clozeText)
        assertEquals(listOf("pets", "N5"), cloze.tags)
        assertEquals(custom.id, cloze.deckId)
        val parked = ReviewDeckStore.cardInDeck(ctx, "ja", custom.id, "鳥")!!
        assertTrue(parked.suspended)
        assertEquals(ReviewState.SUSPENDED, parked.state)
        assertEquals(ReviewState.NEW, parked.suspendedFrom)

        ReviewDeckStore.clearMemoryForTest()
        assertEquals(beforeJa.toSet(), ReviewDeckStore.list(ctx, "ja").toSet())
        assertEquals(beforeDecks, ReviewDeckStore.decks(ctx, "ja"))
    }

    @Test
    fun importToleratesMalformedClozeNumbersAndUnknownDecks() {
        val json = """
            {"format":"huabi-review-deck","version":2,"langs":{"ja":{
              "decks":[{"id":"d1","name":"Sentences","createdAt":1,"updatedAt":2}],
              "cards":{
                "ja|猫":{"word":"猫","gloss":"cat","updatedAt":1,"deckId":"d1",
                  "cardKind":"CLOZE","clozeText":"私は{{c1::猫}}が好き","tags":["N5","n5","","animals"]},
                "ja|犬":{"word":"犬","updatedAt":2,"cardKind":"CLOZE","clozeText":"not cloze markup"},
                "ja|鳥":{"word":"鳥","updatedAt":3,"deckId":"ghost"},
                "ja|空":{"word":"空","updatedAt":4,"tags":"not-an-array","deckId":"???"}
              }
            }}}
        """.trimIndent()
        assertEquals(4, ReviewDeckStore.importJson(ctx, json))
        val decks = ReviewDeckStore.decks(ctx, "ja")
        assertEquals(listOf(ReviewDeckStore.DEFAULT_DECK_ID, "d1"), decks.map { it.id })
        assertEquals("Sentences", decks[1].name)

        val cloze = ReviewDeckStore.cardInDeck(ctx, "ja", "d1", "猫")!!
        assertEquals("d1", cloze.deckId)
        assertEquals(ReviewCardKind.CLOZE, cloze.cardKind)
        assertEquals(listOf("N5", "animals"), cloze.tags)

        // Broken cloze markup degrades to a basic card instead of crashing or being dropped.
        val broken = ReviewDeckStore.card(ctx, "ja", "犬")!!
        assertEquals(ReviewCardKind.BASIC, broken.cardKind)
        assertEquals("", broken.clozeText)
        assertFalse(broken.isCloze)

        // Unknown deck ids fall back to the default deck so cards are never lost.
        assertEquals(ReviewDeckStore.DEFAULT_DECK_ID, ReviewDeckStore.card(ctx, "ja", "鳥")!!.deckId)
        assertEquals(ReviewDeckStore.DEFAULT_DECK_ID, ReviewDeckStore.card(ctx, "ja", "空")!!.deckId)
        assertTrue(ReviewDeckStore.card(ctx, "ja", "空")!!.tags.isEmpty())

        // Malformed JSON never throws and changes nothing.
        assertEquals(0, ReviewDeckStore.importJson(ctx, "{"))
        assertEquals(0, ReviewDeckStore.importJson(ctx, """{"langs":{"ja":{"decks":"oops","cards":[]}}}"""))
    }

    @Test
    fun importOfDeckOnlyPayloadPersistsTheNewDeck() {
        val custom = ReviewDeckStore.createDeck(ctx, "ja", "Empty deck", t0)!!
        val json = ReviewDeckStore.exportJson(ctx, "ja", exportedAt = 1L)
        ReviewDeckStore.resetForTest(ctx)
        assertEquals(0, ReviewDeckStore.importJson(ctx, json))
        assertEquals(listOf(ReviewDeckStore.DEFAULT_DECK_ID, custom.id), ReviewDeckStore.decks(ctx, "ja").map { it.id })
        ReviewDeckStore.clearMemoryForTest()
        assertEquals("Empty deck", ReviewDeckStore.deck(ctx, "ja", custom.id)!!.name)
    }

    @Test
    fun mergeImportAddsNewCustomDecksAndUpdatesRenamedDeck() {
        val jsonAt = { updatedAt: Long, name: String ->
            """{"langs":{"ja":{"decks":[{"id":"d1","name":"$name","createdAt":1,"updatedAt":$updatedAt}],
                "cards":{"ja|d1|猫":{"word":"猫","gloss":"cat","deckId":"d1","createdAt":1,"updatedAt":1}}}}}"""
        }
        assertEquals(1, ReviewDeckStore.importJson(ctx, jsonAt(5L, "Old name")))
        val deck = ReviewDeckStore.deck(ctx, "ja", "d1")!!
        assertEquals("Old name", deck.name)
        val card = ReviewDeckStore.cardInDeck(ctx, "ja", "d1", "猫")!!
        assertEquals("cat", card.gloss)

        // Older incoming deck name does not overwrite the local one; card tie keeps local.
        assertEquals(0, ReviewDeckStore.importJson(ctx, jsonAt(4L, "Stale")))
        assertEquals("Old name", ReviewDeckStore.deck(ctx, "ja", "d1")!!.name)

        // Newer deck metadata renames it; a newer card copy wins.
        val newer = """{"langs":{"ja":{"decks":[{"id":"d1","name":"New name","createdAt":1,"updatedAt":10}],
            "cards":{"ja|d1|猫":{"word":"猫","gloss":"kitty","deckId":"d1","createdAt":1,"updatedAt":20}}}}}"""
        assertEquals(1, ReviewDeckStore.importJson(ctx, newer))
        assertEquals("New name", ReviewDeckStore.deck(ctx, "ja", "d1")!!.name)
        assertEquals("kitty", ReviewDeckStore.cardInDeck(ctx, "ja", "d1", "猫")!!.gloss)
    }
}
