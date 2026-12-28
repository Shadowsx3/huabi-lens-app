package com.huabi.lens.ankiexport

import com.huabi.lens.review.ReviewCard
import com.huabi.lens.review.ReviewCardKind
import com.huabi.lens.review.ReviewDeckStore
import com.huabi.lens.review.ReviewState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure checks for choosing sources, merging duplicates and previewing counts. */
class AnkiDeckExportPlannerTest {

    private val now = 1_700_000_000_000L
    private val day = 86_400_000L

    private fun card(
        lang: String = "ja",
        word: String,
        reading: String = "",
        gloss: String = "",
        context: String = "",
        source: String = "reader",
        dueAt: Long = now - 1_000L,
        intervalDays: Float = 0f,
        ease: Float = 2.5f,
        repetitions: Int = 0,
        lapses: Int = 0,
        state: ReviewState = ReviewState.NEW,
        suspended: Boolean = false,
        suspendedFrom: ReviewState? = null,
        deckId: String = ReviewDeckStore.DEFAULT_DECK_ID,
        cardKind: ReviewCardKind = ReviewCardKind.BASIC,
        clozeText: String = "",
        tags: List<String> = emptyList(),
    ) = ReviewCard(
        id = if (deckId == ReviewDeckStore.DEFAULT_DECK_ID) "$lang|$word" else "$lang|$deckId|$word",
        lang = lang,
        word = word,
        reading = reading,
        gloss = gloss,
        context = context,
        source = source,
        dueAt = dueAt,
        intervalDays = intervalDays,
        ease = ease,
        repetitions = repetitions,
        lapses = lapses,
        state = state,
        suspended = suspended,
        suspendedFrom = suspendedFrom,
        deckId = deckId,
        cardKind = cardKind,
        clozeText = clozeText,
        tags = tags,
    )

    private fun lookup(
        lang: String = "ja",
        word: String,
        reading: String = "",
        meanings: List<String> = emptyList(),
        sentence: String = "",
        origin: AnkiExportWordOrigin = AnkiExportWordOrigin.WORD_LOG,
    ) = AnkiExportLookupWord(lang, word, reading, meanings, sentence, origin)

    private fun collection() = AnkiExportCollection(
        review = listOf(
            AnkiExportReviewEntry(
                "ja",
                card(
                    word = "食べる",
                    reading = "たべる",
                    gloss = "to eat",
                    context = "ご飯を食べる。",
                    source = "reader",
                    dueAt = now - 1_000L,
                    intervalDays = 3f,
                    repetitions = 2,
                    state = ReviewState.REVIEW,
                ),
            ),
            AnkiExportReviewEntry(
                "ja",
                card(
                    word = "猫",
                    reading = "ねこ",
                    gloss = "cat",
                    source = "emulator",
                    dueAt = now + day,
                    state = ReviewState.NEW,
                ),
            ),
            AnkiExportReviewEntry(
                "ja",
                card(
                    word = "犬",
                    reading = "いぬ",
                    gloss = "dog",
                    source = "manual",
                    dueAt = now - 5_000L,
                    state = ReviewState.SUSPENDED,
                    suspended = true,
                    suspendedFrom = ReviewState.NEW,
                ),
            ),
            AnkiExportReviewEntry(
                "en",
                card(
                    lang = "en",
                    word = "run",
                    gloss = "to run",
                    source = "reader",
                    dueAt = now - 1_000L,
                    state = ReviewState.LEARNING,
                ),
            ),
        ),
        lookup = listOf(
            lookup(word = "食べる", reading = "たべる", meanings = listOf("to eat", "to live on")),
            lookup(
                word = "水",
                reading = "みず",
                meanings = listOf("water"),
                sentence = "水を飲む。",
                origin = AnkiExportWordOrigin.SAVED_WORD,
            ),
            lookup(word = "猫", meanings = listOf("cat"), sentence = "猫がいる。"),
            lookup(lang = "en", word = "run", meanings = listOf("to operate")),
        ),
        loadedAtMs = now,
    )

    private val labels: (String) -> String = { code -> if (code == "ja") "Japanese" else code.uppercase() }

    // ── Selection ────────────────────────────────────────────────────────

    @Test
    fun `review selection honors language due filter and suspended toggle`() {
        val data = collection()
        val all = AnkiExportSelection()

        assertEquals(listOf("食べる", "猫", "犬", "run"), AnkiDeckExportPlanner.selectedReview(data, all).map { it.card.word })
        assertEquals(4, AnkiDeckExportPlanner.reviewCount(data, all))

        val noSuspended = AnkiExportSelection(includeSuspended = false)
        assertEquals(listOf("食べる", "猫", "run"), AnkiDeckExportPlanner.selectedReview(data, noSuspended).map { it.card.word })

        val due = AnkiExportSelection(reviewFilter = AnkiReviewFilter.DUE)
        assertEquals(listOf("食べる", "run"), AnkiDeckExportPlanner.selectedReview(data, due).map { it.card.word })
        assertTrue("suspended cards are never due", AnkiDeckExportPlanner.selectedReview(data, due).none { it.card.suspended })

        val english = AnkiExportSelection(reviewLang = "en")
        assertEquals(listOf("run"), AnkiDeckExportPlanner.selectedReview(data, english).map { it.card.word })

        val greek = AnkiExportSelection(reviewLang = "el")
        assertTrue(AnkiDeckExportPlanner.selectedReview(data, greek).isEmpty())

        val reviewOff = AnkiExportSelection(includeReview = false)
        assertTrue(AnkiDeckExportPlanner.selectedReview(data, reviewOff).isEmpty())
        assertEquals(4, AnkiDeckExportPlanner.wordLogCount(data, all))
        assertEquals(0, AnkiDeckExportPlanner.wordLogCount(data, AnkiExportSelection(includeWordLog = false)))
    }

    // ── Building & merging notes ─────────────────────────────────────────

    @Test
    fun `merges words present in both sources into one note with combined provenance`() {
        val data = collection()
        val notes = AnkiDeckExportPlanner.buildNotes(data, AnkiExportSelection(), labels)
        assertEquals(5, notes.size)

        val eat = notes[0]
        assertEquals(
            listOf("食べる", "たべる", "to eat", "ご飯を食べる。", "Japanese", "reader + word log"),
            eat.fields,
        )
        assertEquals(
            listOf("huabi-lens", "lang::ja", "source::reader", "source::word-log"),
            eat.tags,
        )
        assertEquals("ja\u0000食べる", eat.guidSeed)
        assertNotNull(eat.schedule)
        assertEquals(AnkiExportCardState.REVIEW, eat.schedule!!.state)
        assertEquals(now - 1_000L, eat.schedule!!.dueAtMs)
        assertEquals(3f, eat.schedule!!.intervalDays, 0f)
        assertEquals(2, eat.schedule!!.repetitions)

        // Review data wins where present; the lookup only fills a blank sentence.
        val cat = notes[1]
        assertEquals(
            listOf("猫", "ねこ", "cat", "猫がいる。", "Japanese", "emulator + word log"),
            cat.fields,
        )
        assertEquals(AnkiExportCardState.NEW, cat.schedule!!.state)
        assertFalse(cat.schedule!!.suspended)

        val dog = notes[2]
        assertEquals(listOf("犬", "いぬ", "dog", "", "Japanese", "manual"), dog.fields)
        assertEquals(listOf("huabi-lens", "lang::ja", "source::manual"), dog.tags)
        assertTrue(dog.schedule!!.suspended)
        assertEquals(AnkiExportCardState.NEW, dog.schedule!!.state)

        val run = notes[3]
        assertEquals(listOf("run", "", "to run", "", "EN", "reader + word log"), run.fields)
        assertEquals(AnkiExportCardState.LEARNING, run.schedule!!.state)

        // Lookup-only word: no schedule, saved-word provenance.
        val water = notes[4]
        assertEquals(
            listOf("水", "みず", "water", "水を飲む。", "Japanese", "saved word"),
            water.fields,
        )
        assertEquals(listOf("huabi-lens", "lang::ja", "source::saved-word"), water.tags)
        assertNull(water.schedule)
        assertEquals("ja\u0000水", water.guidSeed)
    }

    @Test
    fun `preview counts match the notes that are built`() {
        val data = collection()
        val selection = AnkiExportSelection(reverseCards = false)
        val preview = AnkiDeckExportPlanner.preview(data, selection, labels)

        assertEquals(5, preview.noteCount)
        assertEquals(5, preview.cardCount)
        assertEquals(4, preview.reviewNoteCount)
        assertEquals(4, preview.wordLogNoteCount)
        assertEquals(3, preview.mergedCount)
        assertEquals(0, preview.mediaCount)
        assertEquals(AnkiDeckExportPlanner.buildNotes(data, selection, labels).first(), preview.sample)

        val reversed = AnkiDeckExportPlanner.preview(data, selection.copy(reverseCards = true), labels)
        assertEquals(5, reversed.noteCount)
        assertEquals(10, reversed.cardCount)
    }

    @Test
    fun `including suspended cards can be turned off for review exports`() {
        val data = collection()
        val selection = AnkiExportSelection(includeSuspended = false)
        val notes = AnkiDeckExportPlanner.buildNotes(data, selection, labels)
        assertEquals(4, notes.size)
        assertEquals(listOf("食べる", "猫", "run", "水"), notes.map { it.fields[0] })
        assertEquals(3, AnkiDeckExportPlanner.reviewCount(data, selection))
        assertEquals(4, AnkiDeckExportPlanner.preview(data, selection, labels).noteCount)
    }

    @Test
    fun `due-only export leaves word-log words as new notes`() {
        val data = collection()
        val selection = AnkiExportSelection(reviewFilter = AnkiReviewFilter.DUE)
        val notes = AnkiDeckExportPlanner.buildNotes(data, selection, labels)
        assertEquals(listOf("食べる", "run", "水", "猫"), notes.map { it.fields[0] })
        // 猫 and 犬 fall out of the review selection: 猫 survives through the word log.
        val cat = notes.single { it.fields[0] == "猫" }
        assertEquals("word log", cat.fields[5])
        assertNull(cat.schedule)
        assertEquals(listOf("huabi-lens", "lang::ja", "source::word-log"), cat.tags)
        assertTrue(notes.none { it.fields[0] == "犬" })
        assertEquals(2, AnkiDeckExportPlanner.reviewCount(data, selection))

        val preview = AnkiDeckExportPlanner.preview(data, selection, labels)
        assertEquals(4, preview.noteCount)
        assertEquals(2, preview.reviewNoteCount)
        assertEquals(2, preview.mergedCount)
    }

    @Test
    fun `language filter narrows review cards while the word log still contributes`() {
        val data = collection()
        val selection = AnkiExportSelection(reviewLang = "en")
        assertEquals(listOf("run"), AnkiDeckExportPlanner.selectedReview(data, selection).map { it.card.word })
        val notes = AnkiDeckExportPlanner.buildNotes(data, selection, labels)
        assertEquals(listOf("run", "食べる", "水", "猫"), notes.map { it.fields[0] })
        val run = notes.first()
        assertEquals("reader + word log", run.fields[5])
        assertNotNull(run.schedule)
        val eat = notes.single { it.fields[0] == "食べる" }
        assertNull(eat.schedule)
        assertEquals("word log", eat.fields[5])
    }

    @Test
    fun `each source can be exported on its own`() {
        val data = collection()

        val reviewOnly = AnkiDeckExportPlanner.buildNotes(
            data,
            AnkiExportSelection(includeWordLog = false),
            labels,
        )
        assertEquals(listOf("食べる", "猫", "犬", "run"), reviewOnly.map { it.fields[0] })
        assertEquals("reader", reviewOnly[0].fields[5])
        assertEquals("", reviewOnly[1].fields[3])
        assertTrue(reviewOnly.all { it.schedule != null })
        assertEquals(0, AnkiDeckExportPlanner.preview(data, AnkiExportSelection(includeWordLog = false), labels).mergedCount)

        val lookupOnly = AnkiDeckExportPlanner.buildNotes(
            data,
            AnkiExportSelection(includeReview = false),
            labels,
        )
        assertEquals(listOf("食べる", "水", "猫", "run"), lookupOnly.map { it.fields[0] })
        assertEquals("word log", lookupOnly[0].fields[5])
        assertEquals("to eat; to live on", lookupOnly[0].fields[2])
        assertTrue(lookupOnly.all { it.schedule == null })
        assertEquals(0, AnkiDeckExportPlanner.preview(data, AnkiExportSelection(includeReview = false), labels).reviewNoteCount)

        val nothing = AnkiDeckExportPlanner.preview(
            data,
            AnkiExportSelection(includeReview = false, includeWordLog = false),
            labels,
        )
        assertEquals(0, nothing.noteCount)
        assertEquals(0, nothing.cardCount)
        assertNull(nothing.sample)
        assertTrue(nothing.isEmpty)
    }

    @Test
    fun `preserveScheduling off drops every schedule`() {
        val data = collection()
        val notes = AnkiDeckExportPlanner.buildNotes(
            data,
            AnkiExportSelection(preserveScheduling = false),
            labels,
        )
        assertTrue(notes.all { it.schedule == null })
    }

    @Test
    fun `duplicate lookup words are merged into one note`() {
        val data = AnkiExportCollection(
            lookup = listOf(
                lookup(lang = "en", word = "Run", meanings = listOf("move fast")),
                lookup(lang = "en", word = "run", meanings = listOf("operate"), sentence = "Run it."),
                lookup(lang = "en", word = "RUN", reading = "rʌn"),
            ),
            loadedAtMs = now,
        )
        val selection = AnkiExportSelection(includeReview = false)
        assertEquals(3, AnkiDeckExportPlanner.wordLogCount(data, selection))
        val notes = AnkiDeckExportPlanner.buildNotes(data, selection, labels)
        assertEquals(1, notes.size)
        val fields = notes.single().fields
        assertEquals("Run", fields[0])
        assertEquals("move fast; operate", fields[2])
        assertEquals("Run it.", fields[3])
        assertEquals("rʌn", fields[1])
        val preview = AnkiDeckExportPlanner.preview(data, selection, labels)
        assertEquals(1, preview.noteCount)
        assertEquals(0, preview.mergedCount)
    }

    @Test
    fun `custom language labels reach the Language field`() {
        val data = AnkiExportCollection(
            lookup = listOf(lookup(lang = "th", word = "สวัสดี", meanings = listOf("hello"))),
            loadedAtMs = now,
        )
        val notes = AnkiDeckExportPlanner.buildNotes(
            data,
            AnkiExportSelection(includeReview = false),
            languageLabel = { code -> "Language:$code" },
        )
        assertEquals("Language:th", notes.single().fields[4])
    }

    // ── Schedules from review cards ──────────────────────────────────────

    @Test
    fun `scheduleFrom maps every review state and suspension`() {
        val new = AnkiDeckExportPlanner.scheduleFrom(card(word = "a", state = ReviewState.NEW, dueAt = 1234L))
        assertEquals(AnkiExportCardState.NEW, new.state)
        assertFalse(new.suspended)
        assertEquals(1234L, new.dueAtMs)

        val review = AnkiDeckExportPlanner.scheduleFrom(
            card(
                word = "b",
                state = ReviewState.REVIEW,
                intervalDays = 12f,
                ease = 2.36f,
                repetitions = 5,
                lapses = 1,
                dueAt = 999L,
            ),
        )
        assertEquals(AnkiExportCardState.REVIEW, review.state)
        assertEquals(12f, review.intervalDays, 0f)
        assertEquals(2.36f, review.ease, 0.0001f)
        assertEquals(5, review.repetitions)
        assertEquals(1, review.lapses)
        assertEquals(999L, review.dueAtMs)

        val learning = AnkiDeckExportPlanner.scheduleFrom(card(word = "c", state = ReviewState.LEARNING))
        assertEquals(AnkiExportCardState.LEARNING, learning.state)
        val relearning = AnkiDeckExportPlanner.scheduleFrom(card(word = "d", state = ReviewState.RELEARNING, suspended = true))
        assertEquals(AnkiExportCardState.RELEARNING, relearning.state)
        assertTrue(relearning.suspended)

        val suspendedReview = AnkiDeckExportPlanner.scheduleFrom(
            card(
                word = "e",
                state = ReviewState.SUSPENDED,
                suspended = true,
                suspendedFrom = ReviewState.REVIEW,
                intervalDays = 4f,
            ),
        )
        assertEquals(AnkiExportCardState.REVIEW, suspendedReview.state)
        assertTrue(suspendedReview.suspended)
        assertEquals(4f, suspendedReview.intervalDays, 0f)

        val suspendedNew = AnkiDeckExportPlanner.scheduleFrom(
            card(word = "f", state = ReviewState.SUSPENDED, suspended = true, suspendedFrom = null),
        )
        assertEquals(AnkiExportCardState.NEW, suspendedNew.state)
        assertTrue(suspendedNew.suspended)
    }

    // ── Request building & tag tokens ────────────────────────────────────

    @Test
    fun `buildRequest carries deck options and the built notes`() {
        val data = collection()
        val selection = AnkiExportSelection(
            includeSuspended = false,
            preserveScheduling = false,
            reverseCards = true,
            reviewFilter = AnkiReviewFilter.ALL,
        )
        val request = AnkiDeckExportPlanner.buildRequest(
            collection = data,
            selection = selection,
            deckName = "  My Deck  ",
            languageLabel = labels,
            nowMs = 42L,
        )
        assertEquals("  My Deck  ", request.deckName)
        assertEquals(4, request.notes.size)
        assertEquals(AnkiDeckExportPlanner.buildNotes(data, selection, labels), request.notes)
        assertTrue(request.reverseCards)
        assertFalse(request.includeSuspended)
        assertFalse(request.preserveScheduling)
        assertEquals(42L, request.nowMs)
        assertTrue(request.media.isEmpty())
        assertEquals(8, AnkiExportWriter.plannedCardCount(request.notes, request.reverseCards))
        assertNull(request.modelName)
    }

    @Test
    fun `source tokens become lowercase hyphenated tags`() {
        assertEquals("word-log", AnkiDeckExportPlanner.sourceToken("word log"))
        assertEquals("saved-word", AnkiDeckExportPlanner.sourceToken("  Saved Word "))
        assertEquals("word-knowledge", AnkiDeckExportPlanner.sourceToken("Word  Knowledge!"))
        assertEquals("reader", AnkiDeckExportPlanner.sourceToken("reader"))
        assertEquals("", AnkiDeckExportPlanner.sourceToken("   "))
    }

    @Test
    fun `blank lookup words are ignored`() {
        val data = AnkiExportCollection(
            lookup = listOf(
                lookup(word = "  ", meanings = listOf("nothing")),
                lookup(word = "ありがとう", meanings = listOf("thank you")),
            ),
            loadedAtMs = now,
        )
        val notes = AnkiDeckExportPlanner.buildNotes(data, AnkiExportSelection(includeReview = false), labels)
        assertEquals(listOf("ありがとう"), notes.map { it.fields[0] })
        assertEquals(1, AnkiDeckExportPlanner.preview(data, AnkiExportSelection(includeReview = false), labels).noteCount)
    }

    // ── Cloze cards and named decks ──────────────────────────────────────

    @Test
    fun `cloze review cards become cloze notes with one card per deletion`() {
        val clozeText = "{{c1::東京}}は{{c2::日本}}の首都です。{{c1::東京::とうきょう}}。"
        val data = AnkiExportCollection(
            review = listOf(
                AnkiExportReviewEntry(
                    "ja",
                    card(
                        word = "東京",
                        reading = "とうきょう",
                        gloss = "Tokyo",
                        context = "Capital note",
                        source = "manual",
                        clozeText = clozeText,
                        cardKind = ReviewCardKind.CLOZE,
                        tags = listOf("capital", "N5", "bad tag!"),
                    ),
                ),
            ),
            loadedAtMs = now,
        )
        val selection = AnkiExportSelection(includeWordLog = false)
        val notes = AnkiDeckExportPlanner.buildNotes(data, selection, labels)
        assertEquals(1, notes.size)
        val note = notes.single()
        assertEquals(AnkiExportNoteKind.CLOZE, note.kind)
        assertEquals(clozeText, note.clozeText)
        assertEquals(
            listOf("東京", "とうきょう", "Tokyo", "Capital note", "Japanese", "manual"),
            note.fields,
        )
        assertEquals(
            listOf(
                "huabi-lens",
                "lang::ja",
                "source::manual",
                "kind::cloze",
                "capital",
                "N5",
                "bad_tag!",
            ),
            note.tags,
        )
        assertNull(note.deckName)
        assertEquals(
            AnkiDeckExportPlanner.guidSeedFor("ja", null, "東京", AnkiExportNoteKind.CLOZE),
            note.guidSeed,
        )
        assertNotEquals("ja\u0000東京", note.guidSeed)

        val preview = AnkiDeckExportPlanner.preview(data, selection, labels)
        assertEquals(1, preview.noteCount)
        assertEquals(2, preview.cardCount)
        assertEquals(1, preview.clozeNoteCount)
        assertEquals(1, preview.deckCount)
        assertEquals(note, preview.sample)
        // Reverse cards never multiply cloze notes.
        assertEquals(
            2,
            AnkiDeckExportPlanner.preview(data, selection.copy(reverseCards = true), labels).cardCount,
        )
        assertEquals(2, AnkiExportWriter.plannedCardCount(notes, reverseCards = true))
    }

    @Test
    fun `cloze card without a valid deletion degrades to a basic note`() {
        val data = AnkiExportCollection(
            review = listOf(
                AnkiExportReviewEntry(
                    "ja",
                    card(
                        word = "猫",
                        reading = "ねこ",
                        gloss = "cat",
                        context = "猫がいる。",
                        cardKind = ReviewCardKind.CLOZE,
                        clozeText = "plain sentence {{c0::x}} {{c999::y}}",
                    ),
                ),
            ),
            loadedAtMs = now,
        )
        val selection = AnkiExportSelection(includeWordLog = false)
        val note = AnkiDeckExportPlanner.buildNotes(data, selection, labels).single()
        assertEquals(AnkiExportNoteKind.BASIC, note.kind)
        assertEquals("", note.clozeText)
        assertEquals(listOf("huabi-lens", "lang::ja", "source::reader"), note.tags)
        val preview = AnkiDeckExportPlanner.preview(data, selection, labels)
        assertEquals(1, preview.cardCount)
        assertEquals(0, preview.clozeNoteCount)
    }

    @Test
    fun `keepDecks assigns review cards to their named decks and separates same word across decks`() {
        val data = AnkiExportCollection(
            review = listOf(
                AnkiExportReviewEntry(
                    "ja",
                    card(word = "食べる", gloss = "to eat", source = "reader", deckId = ReviewDeckStore.DEFAULT_DECK_ID),
                ),
                AnkiExportReviewEntry(
                    "ja",
                    card(word = "猫", gloss = "cat core", source = "manual", deckId = "core"),
                ),
                AnkiExportReviewEntry(
                    "ja",
                    card(word = "犬", gloss = "dog", source = "manual", deckId = "kanji"),
                ),
                AnkiExportReviewEntry(
                    "ja",
                    card(word = "猫", gloss = "cat kanji", source = "manual", deckId = "kanji"),
                ),
            ),
            loadedAtMs = now,
            deckNames = mapOf(
                AnkiDeckExportData.deckKey("ja", "default") to "Default",
                AnkiDeckExportData.deckKey("ja", "core") to "Core",
                AnkiDeckExportData.deckKey("ja", "kanji") to "Kanji::N5",
            ),
        )
        val selection = AnkiExportSelection(includeWordLog = false)
        val notes = AnkiDeckExportPlanner.buildNotes(data, selection, labels, deckName = "Huabi Lens")
        assertEquals(4, notes.size)
        val eat = notes.single { it.fields[0] == "食べる" }
        assertNull("raw Default deck follows the requested deck name", eat.deckName)
        assertEquals("ja\u0000食べる", eat.guidSeed)
        val coreCat = notes.single { it.fields[0] == "猫" && it.deckName == "Core" }
        assertEquals("cat core", coreCat.fields[2])
        val kanjiDog = notes.single { it.fields[0] == "犬" }
        assertEquals("Kanji::N5", kanjiDog.deckName)
        val kanjiCat = notes.single { it.fields[0] == "猫" && it.deckName == "Kanji::N5" }
        assertEquals("cat kanji", kanjiCat.fields[2])
        assertNotEquals("same word in two decks has distinct GUIDs", coreCat.guidSeed, kanjiCat.guidSeed)
        assertNotEquals(eat.guidSeed, coreCat.guidSeed)

        val preview = AnkiDeckExportPlanner.preview(data, selection, labels, deckName = "Huabi Lens")
        assertEquals(4, preview.noteCount)
        assertEquals(4, preview.cardCount)
        assertEquals(3, preview.deckCount)

        // Turning "Keep decks" off puts every note in the requested deck and
        // merges cards that share a word.
        val flatSelection = selection.copy(keepDecks = false)
        val flat = AnkiDeckExportPlanner.buildNotes(data, flatSelection, labels, deckName = "Huabi Lens")
        assertEquals(3, flat.size)
        assertTrue(flat.all { it.deckName == null })
        assertEquals(1, AnkiDeckExportPlanner.preview(data, flatSelection, labels).deckCount)
        assertEquals(3, AnkiDeckExportPlanner.buildRequest(data, flatSelection, "Huabi Lens", labels).notes.size)

        // A lookup word keeps going to the requested deck; it merges only
        // with a basic note already destined for that same deck.
        val withLookup = data.copy(
            lookup = listOf(lookup(word = "猫", meanings = listOf("cat lookup"))),
        )
        val merged = AnkiDeckExportPlanner.buildNotes(withLookup, AnkiExportSelection(), labels, deckName = "Huabi Lens")
        val lookupCat = merged.single { it.fields[2] == "cat lookup" }
        assertNull(lookupCat.deckName)
        assertEquals(AnkiExportNoteKind.BASIC, lookupCat.kind)
        assertEquals(5, merged.size)
    }

    @Test
    fun `renamed default deck keeps its name unless it matches the requested deck`() {
        val data = AnkiExportCollection(
            review = listOf(
                AnkiExportReviewEntry(
                    "ja",
                    card(word = "猫", gloss = "cat", deckId = ReviewDeckStore.DEFAULT_DECK_ID),
                ),
            ),
            loadedAtMs = now,
            deckNames = mapOf(
                AnkiDeckExportData.deckKey("ja", "default") to "Japanese Core",
            ),
        )
        val selection = AnkiExportSelection(includeWordLog = false)
        val note = AnkiDeckExportPlanner.buildNotes(data, selection, labels, deckName = "Huabi Lens").single()
        assertEquals("Japanese Core", note.deckName)
        assertEquals(
            AnkiDeckExportPlanner.guidSeedFor("ja", "Japanese Core", "猫", AnkiExportNoteKind.BASIC),
            note.guidSeed,
        )
        val sameAsRequest = AnkiDeckExportPlanner.buildNotes(
            data,
            selection,
            labels,
            deckName = "  Japanese Core  ",
        ).single()
        assertNull("deck already in the requested deck uses the request-deck path", sameAsRequest.deckName)
        assertEquals("ja\u0000猫", sameAsRequest.guidSeed)
    }

    @Test
    fun `guid seeds include language deck and kind and stay deterministic`() {
        val legacy = AnkiDeckExportPlanner.guidSeedFor("ja", null, "猫", AnkiExportNoteKind.BASIC)
        assertEquals("ja\u0000猫", legacy)
        val seeds = listOf(
            legacy,
            AnkiDeckExportPlanner.guidSeedFor("en", null, "猫", AnkiExportNoteKind.BASIC),
            AnkiDeckExportPlanner.guidSeedFor("ja", null, "猫", AnkiExportNoteKind.CLOZE),
            AnkiDeckExportPlanner.guidSeedFor("ja", "Deck A", "猫", AnkiExportNoteKind.BASIC),
            AnkiDeckExportPlanner.guidSeedFor("ja", "Deck B", "猫", AnkiExportNoteKind.BASIC),
            AnkiDeckExportPlanner.guidSeedFor("ja", "Deck A", "猫", AnkiExportNoteKind.CLOZE),
            AnkiDeckExportPlanner.guidSeedFor("ja", null, "猫", AnkiExportNoteKind.BASIC),
        )
        assertEquals(seeds[0], seeds[6])
        assertEquals("all distinct except the repeated legacy seed", 6, seeds.toSet().size)
        val guids = seeds.take(6).map { AnkiExportFormat.guidFor(it) }
        assertEquals(6, guids.toSet().size)
    }
}
