package com.huabi.lens.ui.news

import com.huabi.lens.news.NewsArticle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM checks for the reader/home presentation logic:
 *  - level labels map to the same three visual bands for JLPT, CEFR and HSK;
 *  - per-sentence play/translate controls resolve the right state and
 *    1-based accessibility numbers;
 *  - chip labels stay plain-language instead of a bare kanji glyph.
 */
class NewsUiLogicTest {

    private fun reader(
        activeSentence: Int? = null,
        activeWordToken: Int? = null,
        translations: Map<Int, SentenceTranslationUi> = emptyMap(),
    ) = ReaderUiState(
        article = NewsArticle(
            id = "a1",
            title = "ข่าว",
            sourceId = "th_bbc",
            sourceName = "BBC News ไทย",
            url = "https://www.bbc.com/thai/articles/a1",
            language = "th",
            level = "B1",
        ),
        activeSentence = activeSentence,
        activeWordToken = activeWordToken,
        translations = translations,
    )

    @Test
    fun jlptCefrAndHskLevelsMapToTheSameThreeBands() {
        for (level in listOf("N5", "N4", "A1", "A2", "HSK 1", "HSK 2", " a1 ")) {
            assertEquals(level, NewsLevelBand.FOUNDATION, newsLevelBand(level))
        }
        for (level in listOf("N3", "B1", "B2", "HSK 3", "HSK 4", " b1 ")) {
            assertEquals(level, NewsLevelBand.INTERMEDIATE, newsLevelBand(level))
        }
        for (level in listOf("N2", "N1", "C1", "C2", "C2", "HSK 5", "HSK 6", "c1")) {
            assertEquals(level, NewsLevelBand.ADVANCED, newsLevelBand(level))
        }
        // Thai B1 (CEFR) is no longer pushed into the red/berry advanced bucket.
        assertEquals(NewsLevelBand.INTERMEDIATE, newsLevelBand("B1"))
        assertEquals(NewsLevelBand.INTERMEDIATE, newsLevelBand("b2"))
    }

    @Test
    fun sentenceActionStateTracksPlaybackAndTranslationStates() {
        val state = reader(
            activeSentence = 1,
            activeWordToken = 2,
            translations = mapOf(
                0 to SentenceTranslationUi.Loading,
                1 to SentenceTranslationUi.Done("hello"),
                2 to SentenceTranslationUi.Failed,
            ),
        )
        // Sentence indices are 0-based internally but 1-based for accessibility.
        assertEquals(
            SentenceActionUiState(sentenceNumber = 1, playing = false, translate = SentenceTranslateChip.LOADING),
            NewsSentenceUi.actionState(state, 0),
        )
        assertEquals(
            SentenceActionUiState(sentenceNumber = 2, playing = true, translate = SentenceTranslateChip.SHOWN),
            NewsSentenceUi.actionState(state, 1),
        )
        assertEquals(
            SentenceActionUiState(sentenceNumber = 3, playing = false, translate = SentenceTranslateChip.FAILED),
            NewsSentenceUi.actionState(state, 2),
        )
        // No translation entry and not speaking: idle, inactive.
        assertEquals(
            SentenceActionUiState(sentenceNumber = 4, playing = false, translate = SentenceTranslateChip.IDLE),
            NewsSentenceUi.actionState(state, 3),
        )
        // Removing the highlight clears playing for the previously active sentence.
        assertFalse(NewsSentenceUi.actionState(state.copy(activeSentence = null), 1).playing)
    }

    @Test
    fun playChipUsesPlayArrowAndLocalizedWord() {
        assertEquals("▶ Hear", NewsSentenceUi.playChipLabel("Hear"))
        assertEquals("▶ ฟัง", NewsSentenceUi.playChipLabel("ฟัง"))
        for (verb in listOf("Hear", "Oír", "听", "ฟัง")) {
            val label = NewsSentenceUi.playChipLabel(verb)
            assertTrue(label.startsWith("▶ "))
            assertFalse(label.contains("訳"))
        }
    }
}
