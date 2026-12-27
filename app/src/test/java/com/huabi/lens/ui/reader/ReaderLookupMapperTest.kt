package com.huabi.lens.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderLookupMapperTest {

    @Test
    fun classifiesDictionaryPosLabels() {
        assertEquals(ReaderLookupMapper.WordKind.NOUN, ReaderLookupMapper.classifyPos("Noun"))
        assertEquals(ReaderLookupMapper.WordKind.I_ADJECTIVE, ReaderLookupMapper.classifyPos("I-adjective"))
        assertEquals(ReaderLookupMapper.WordKind.I_ADJECTIVE, ReaderLookupMapper.classifyPos("adjective (keiyoushi)"))
        assertEquals(ReaderLookupMapper.WordKind.NA_ADJECTIVE, ReaderLookupMapper.classifyPos("Na-adjective"))
        assertEquals(ReaderLookupMapper.WordKind.VERB, ReaderLookupMapper.classifyPos("Godan verb"))
        assertEquals(ReaderLookupMapper.WordKind.VERB, ReaderLookupMapper.classifyPos("Ichidan verb"))
        assertEquals(ReaderLookupMapper.WordKind.OTHER, ReaderLookupMapper.classifyPos("Adverb"))
    }

    @Test
    fun rejectsOcrNoiseAsInflectionButAcceptsRealForms() {
        assertFalse(
            ReaderLookupMapper.isPlausibleForm(
                surface = "大きいせ",
                base = "大きい",
                kinds = setOf(ReaderLookupMapper.WordKind.I_ADJECTIVE),
                inflectedFormsPresent = false,
            ),
        )
        assertTrue(
            ReaderLookupMapper.isPlausibleForm(
                "大きかった",
                "大きい",
                setOf(ReaderLookupMapper.WordKind.I_ADJECTIVE),
                false,
            ),
        )
        assertTrue(
            ReaderLookupMapper.isPlausibleForm(
                "大きくなかった",
                "大きい",
                setOf(ReaderLookupMapper.WordKind.I_ADJECTIVE),
                false,
            ),
        )
        assertTrue(
            ReaderLookupMapper.isPlausibleForm(
                "食べなかった",
                "食べる",
                setOf(ReaderLookupMapper.WordKind.VERB),
                false,
            ),
        )
        assertFalse(
            ReaderLookupMapper.isPlausibleForm(
                "食べなかった",
                "食べる",
                setOf(ReaderLookupMapper.WordKind.NOUN),
                false,
            ),
        )
        assertTrue(
            ReaderLookupMapper.isPlausibleForm(
                "静かだった",
                "静か",
                setOf(ReaderLookupMapper.WordKind.NA_ADJECTIVE),
                false,
            ),
        )
        assertTrue(
            ReaderLookupMapper.isPlausibleForm(
                "学生です",
                "学生",
                setOf(ReaderLookupMapper.WordKind.NOUN),
                false,
            ),
        )
    }

    @Test
    fun filtersContradictoryJitenCandidatesForAdjective() {
        val raw = listOf(
            "大きいせ → 大きい · imperative (command)",
            "大きいせ → 大きい · short causative (さす)",
            "大きいせ → 大きい · godan verb (ends in す)",
            "大きいせ → 大きい · noun",
            "大きいせ → 大きい · causative (make/let someone do)",
            "大きいせ → 大きい · ichidan verb (-る)",
        )
        assertTrue(
            ReaderLookupMapper.filterJitenCandidates(raw, "大きい", setOf(ReaderLookupMapper.WordKind.I_ADJECTIVE))
                .isEmpty(),
        )
        val verbCandidates = listOf(
            "書いた → 書く · godan verb (ends in く)",
            "書いた → 書く · past tense",
            "書いた → 別の · noun",
        )
        val kept = ReaderLookupMapper.filterJitenCandidates(verbCandidates, "書く", setOf(ReaderLookupMapper.WordKind.VERB))
        assertEquals(2, kept.size)
        assertFalse(kept.any { it.contains("noun") })
    }

    @Test
    fun modelKeepsCharactersSentenceAndTranslationState() {
        val model = ReaderLookupModels.buildModel(
            word = "魔導書",
            reading = "まどうしょ",
            senses = listOf(ReaderSenseLine("Noun", "grimoire")),
            characters = listOf(
                ReaderCharacterLine("魔", "witch, demon", "On マ · Kun ま", "14 strokes · JLPT N1"),
                ReaderCharacterLine("魔", "duplicate"),
                ReaderCharacterLine(" 導 ", "lead", "On ドウ · Kun みちびく", "15 strokes"),
            ),
            sentence = "  魔導書を読む。 ",
            sentenceTranslationLoading = true,
        )
        assertEquals(listOf("魔", "導"), model.characters.map { it.literal })
        assertEquals("魔導書を読む。", model.sentence)
        assertTrue(model.sentenceTranslationLoading)
        assertFalse(model.sentenceTranslationUnavailable)
        val done = ReaderLookupModels.buildModel(
            word = "魔導書",
            reading = "まどうしょ",
            senses = emptyList(),
            characters = model.characters,
            sentence = "魔導書を読む。",
            sentenceTranslation = "Read the grimoire.",
            sentenceTranslationLoading = true,
        )
        assertFalse(done.sentenceTranslationLoading)
        assertEquals("Read the grimoire.", done.sentenceTranslation)
        val unavailable = model.copy(sentenceTranslationLoading = false, sentenceTranslationUnavailable = true)
        assertTrue(unavailable.sentenceTranslationUnavailable)
        assertEquals("魔導書", model.word)
        assertEquals("まどうしょ", model.reading)
    }
}
