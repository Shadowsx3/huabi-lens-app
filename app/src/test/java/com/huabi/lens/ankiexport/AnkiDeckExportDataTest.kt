package com.huabi.lens.ankiexport

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.ReaderLookupLog
import com.huabi.lens.reader.study.WordKnowledgeStore
import com.huabi.lens.review.ReviewCardKind
import com.huabi.lens.review.ReviewDeckStore
import kotlinx.coroutines.runBlocking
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
 * Reads the real stores through [AnkiDeckExportData.load] and checks the
 * snapshot feeds the planner: review-deck cards for several languages and
 * saved words from word knowledge, without changing either store.
 */
@RunWith(RobolectricTestRunner::class)
class AnkiDeckExportDataTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val t0 = 1_700_000_000_000L

    @Before
    fun setUp() {
        ReviewDeckStore.resetForTest(ctx)
        WordKnowledgeStore.resetForTest(ctx)
        ReaderLookupLog.resetForTest(ctx)
    }

    @After
    fun tearDown() {
        ReviewDeckStore.resetForTest(ctx)
        WordKnowledgeStore.resetForTest(ctx)
        ReaderLookupLog.resetForTest(ctx)
    }

    @Test
    fun `loads review cards across languages and merges saved words`() = runBlocking {
        ReviewDeckStore.addCard(
            ctx,
            lang = "ja",
            word = "食べる",
            reading = "たべる",
            gloss = "to eat",
            context = "ご飯を食べる。",
            source = "reader",
            nowMs = t0,
        )
        ReviewDeckStore.addCard(ctx, "ja", "猫", reading = "ねこ", gloss = "cat", nowMs = t0)
        ReviewDeckStore.suspend(ctx, "ja", "猫", nowMs = t0)
        ReviewDeckStore.addCard(ctx, "en", "run", gloss = "to run", source = "reader", nowMs = t0)
        ReviewDeckStore.addCard(ctx, "zh-Hant", "你好", reading = "nǐ hǎo", gloss = "hello", nowMs = t0)

        WordKnowledgeStore.setStatus(
            ctx,
            lang = "ja",
            word = "蛍",
            status = KnowledgeStatus.LEARNING,
            reading = "ほたる",
            atMs = t0,
        )
        WordKnowledgeStore.setStatus(
            ctx,
            lang = "ja",
            word = "隠犬",
            status = KnowledgeStatus.IGNORED,
            reading = "かくしいぬ",
            atMs = t0,
        )
        ReaderLookupLog.record(
            ctx,
            word = "蛍",
            reading = "ほたる",
            context = "蛍を見る。",
            lang = "ja",
            timestamp = t0,
        )

        val loaded = AnkiDeckExportData.load(ctx, nowMs = t0 + 5_000L) { _, word, _ ->
            if (word == "蛍") listOf("firefly") else emptyList()
        }

        // Review deck: one card per language key discovered from the store.
        assertEquals(4, loaded.reviewTotal)
        assertEquals(4, loaded.review.size)
        assertTrue("ja" in loaded.reviewLanguages)
        assertTrue("en" in loaded.reviewLanguages)
        assertTrue("zh" in loaded.reviewLanguages)
        assertEquals(loaded.reviewLanguages.distinct(), loaded.reviewLanguages)
        val eat = loaded.review.single { it.lang == "ja" && it.card.word == "食べる" }
        assertEquals("たべる", eat.card.reading)
        assertEquals("to eat", eat.card.gloss)
        assertEquals("ご飯を食べる。", eat.card.context)
        assertEquals("reader", eat.card.source)
        val cat = loaded.review.single { it.lang == "ja" && it.card.word == "猫" }
        assertTrue("suspended state is carried", cat.card.suspended)
        val hello = loaded.review.single { it.card.word == "你好" }
        assertEquals("zh", hello.lang)
        assertEquals(5_000L, loaded.loadedAtMs - t0)

        // Saved words: the graded word shows up with its reading and context;
        // ignored words are left out; the store is not modified.
        val hotaru = loaded.lookup.firstOrNull { it.lang == "ja" && it.word == "蛍" }
        assertNotNull("saved word is offered", hotaru)
        assertEquals("ほたる", hotaru!!.reading)
        assertEquals(listOf("firefly"), hotaru.meanings)
        assertEquals("ほたる", hotaru.reading)
        assertEquals("蛍を見る。", hotaru.sentence)
        assertTrue(loaded.lookup.none { it.word == "隠犬" })
        assertEquals(2, loaded.review.count { it.lang == "ja" })
        assertEquals(2, ReviewDeckStore.list(ctx, "ja").size)
        assertEquals(KnowledgeStatus.IGNORED, WordKnowledgeStore.entry(ctx, "ja", "隠犬")?.status)

        // Planner integration: review-only preview uses exactly the loaded cards.
        val reviewOnly = AnkiDeckExportPlanner.preview(
            loaded,
            AnkiExportSelection(includeWordLog = false),
            languageLabel = { it.uppercase() },
        )
        assertEquals(4, reviewOnly.noteCount)
        assertEquals(4, reviewOnly.cardCount)
        assertEquals(loaded.review.first().card.word, reviewOnly.sample?.fields?.first())

        // With the word log included, the saved word becomes a note.
        val notes = AnkiDeckExportPlanner.buildNotes(loaded, AnkiExportSelection(), { it.uppercase() })
        val saved = notes.firstOrNull { it.fields.first() == "蛍" }
        assertNotNull("saved word becomes a note", saved)
        assertEquals("ほたる", saved!!.fields[1])
        assertEquals("蛍を見る。", saved.fields[3])
        assertEquals("saved word", saved.fields[5])
    }

    @Test
    fun `empty stores load an empty collection without throwing`() = runBlocking {
        val loaded = AnkiDeckExportData.load(ctx, nowMs = t0) { _, _, _ -> emptyList() }
        assertTrue(loaded.review.isEmpty())
        assertTrue(loaded.reviewLanguages.isEmpty())
        assertEquals(0, loaded.reviewTotal)
        assertFalse(loaded.lookup.any { it.word == "蛍" })
        assertEquals(t0, loaded.loadedAtMs)
    }

    @Test
    fun `loads named decks and cloze cards and feeds deck names to the planner`() = runBlocking {
        val core = ReviewDeckStore.createDeck(ctx, "ja", "Core", t0)
        assertNotNull("custom deck created", core)
        val coreId = core!!.id
        ReviewDeckStore.addCard(
            ctx,
            lang = "ja",
            word = "食べる",
            reading = "たべる",
            gloss = "to eat",
            nowMs = t0,
        )
        val clozeCard = ReviewDeckStore.addCard(
            ctx,
            lang = "ja",
            word = "東京",
            reading = "とうきょう",
            gloss = "Tokyo",
            context = "Capital of Japan",
            nowMs = t0,
            deckId = coreId,
            cardKind = ReviewCardKind.CLOZE,
            clozeText = "{{c1::東京}}は日本の首都です。",
            tags = listOf("geo", "N5"),
        )
        assertNotNull("cloze card added", clozeCard)

        val loaded = AnkiDeckExportData.load(ctx, nowMs = t0 + 1_000L) { _, _, _ -> emptyList() }
        assertEquals(2, loaded.reviewTotal)
        assertEquals("Default", loaded.deckNameFor("ja", ReviewDeckStore.DEFAULT_DECK_ID))
        assertEquals("Core", loaded.deckNameFor("ja", coreId))
        assertNull(loaded.deckNameFor("ja", "missing"))

        val selection = AnkiExportSelection(includeWordLog = false)
        val notes = AnkiDeckExportPlanner.buildNotes(loaded, selection, { it.uppercase() })
        assertEquals(2, notes.size)
        val eat = notes.single { it.fields[0] == "食べる" }
        assertNull("raw Default deck follows the requested deck", eat.deckName)
        assertEquals(AnkiExportNoteKind.BASIC, eat.kind)
        val tokyo = notes.single { it.fields[0] == "東京" }
        assertEquals("Core", tokyo.deckName)
        assertEquals(AnkiExportNoteKind.CLOZE, tokyo.kind)
        assertEquals("{{c1::東京}}は日本の首都です。", tokyo.clozeText)
        assertEquals("Tokyo", tokyo.fields[2])
        assertEquals("Capital of Japan", tokyo.fields[3])
        assertTrue("kind::cloze" in tokyo.tags)
        assertTrue("geo" in tokyo.tags)
        assertTrue("N5" in tokyo.tags)

        val preview = AnkiDeckExportPlanner.preview(
            loaded,
            selection,
            { it.uppercase() },
            deckName = "Huabi Lens",
        )
        assertEquals(2, preview.noteCount)
        assertEquals(2, preview.cardCount)
        assertEquals(1, preview.clozeNoteCount)
        assertEquals(2, preview.deckCount)
        // 東京 sorts before 食べる at the same due time, so the cloze note is the sample.
        assertEquals(AnkiExportNoteKind.CLOZE, preview.sample?.kind)
        assertEquals("{{c1::東京}}は日本の首都です。", preview.sample?.clozeText)

        // Planner request carries the deck assignment into the package writer.
        val request = AnkiDeckExportPlanner.buildRequest(
            collection = loaded,
            selection = selection,
            deckName = "Huabi Lens",
            languageLabel = { it.uppercase() },
            nowMs = t0,
        )
        assertEquals(2, request.notes.size)
        assertEquals(1, request.notes.count { it.deckName == "Core" })
        assertEquals(1, request.notes.count { it.deckName == null })
    }
}
