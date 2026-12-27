package com.huabi.lens.ui.emulator

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class GbaDialogueLogStoreTest {

    private lateinit var ctx: Context
    private val romId = "abc123def456"

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        GbaDialogueLogStore.delete(ctx, romId)
    }

    private fun sampleEntry() = GbaDialogLogEntry(
        id = 7,
        sourceText = "はじめから",
        studyText = "はじめから",
        translation = "From the beginning",
        translationFailed = false,
        languageLabel = "Japanese",
        languageCode = "ja",
        sameLanguage = false,
        words = listOf(
            GbaWordChip(
                id = 3,
                surface = "はじめ",
                lookupForm = "はじめ",
                reading = "はじめ",
                definition = "beginning; start",
                loading = false,
                box = GbaTextAnalyzer.NormBox(0.1f, 0.2f, 0.3f, 0.4f),
                lineBox = GbaTextAnalyzer.NormBox(0.0f, 0.2f, 1.0f, 0.4f),
                forms = listOf("-て « 〜くださる"),
                kanji = listOf(GbaTextAnalyzer.KanjiBrief("始", "begin", "シ", "はじ")),
            ),
        ),
        grammarNotes = listOf(
            GbaGrammarNote(
                id = "g1",
                pattern = "〜から",
                reading = "から",
                meaning = "from",
                formation = "N + から",
                notes = "起点",
                examples = listOf(GbaGrammarExample("家から", "いえから", "from home")),
            ),
        ),
        sourcePieces = listOf(
            GbaTextAnalyzer.SourcePiece("はじめ", null, 1),
            GbaTextAnalyzer.SourcePiece("から", null, 2),
        ),
    )

    @Test
    fun roundTripsThroughJson() {
        val entry = sampleEntry()
        val restored = GbaDialogueLogStore.parse(GbaDialogueLogStore.buildJson(listOf(entry)))
        assertEquals(1, restored.size)
        assertEquals(entry, restored.single())
    }

    @Test
    fun saveLoadAndDeleteWorkOnDisk() {
        val entry = sampleEntry()
        GbaDialogueLogStore.save(ctx, romId, listOf(entry))
        assertEquals(listOf(entry), GbaDialogueLogStore.load(ctx, romId))
        GbaDialogueLogStore.delete(ctx, romId)
        assertTrue(GbaDialogueLogStore.load(ctx, romId).isEmpty())
    }

    @Test
    fun oldestEntriesAreCapped() {
        val entries = (1..100).map { sampleEntry().copy(id = it) }
        GbaDialogueLogStore.save(ctx, romId, entries)
        val loaded = GbaDialogueLogStore.load(ctx, romId)
        assertEquals(80, loaded.size)
        assertEquals(1, loaded.first().id)
        assertEquals(80, loaded.last().id)
    }

    @Test
    fun corruptOrUnsafeInputDegradesToEmpty() {
        val dir = File(File(ctx.filesDir, "emulator"), "dialog_logs").apply { mkdirs() }
        File(dir, "$romId.json").writeText("{not json")
        assertTrue(GbaDialogueLogStore.load(ctx, romId).isEmpty())
        GbaDialogueLogStore.save(ctx, "../escape", listOf(sampleEntry()))
        assertTrue(GbaDialogueLogStore.load(ctx, "../escape").isEmpty())
    }

    @Test
    fun sentenceUnitsRoundTripWithPiecesAndTokens() {
        val sentences = listOf(
            GbaSentenceUnit(
                id = 0,
                text = "元気ですか。",
                pieces = listOf(
                    GbaTextAnalyzer.SourcePiece("元気", "げんき", 1),
                    GbaTextAnalyzer.SourcePiece("ですか。"),
                ),
                tokenIds = setOf(1, 2),
                translation = "How are you?",
            ),
            GbaSentenceUnit(
                id = 1,
                text = "ありがとう。",
                tokenIds = setOf(3),
                translationFailed = true,
            ),
        )
        val entry = sampleEntry().copy(sentences = sentences)
        val restored = GbaDialogueLogStore.parse(
            GbaDialogueLogStore.buildJson(listOf(entry)),
        ).single()
        assertEquals(sentences, restored.sentences)
    }

    @Test
    fun nullTranslationSurvivesRoundTrip() {
        val entry = sampleEntry().copy(translation = null, words = emptyList(), grammarNotes = emptyList(), sourcePieces = emptyList())
        val restored = GbaDialogueLogStore.parse(GbaDialogueLogStore.buildJson(listOf(entry))).single()
        assertNull(restored.translation)
        assertEquals(entry, restored)
    }
}
