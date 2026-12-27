package com.huabi.lens.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the read-aloud karaoke layer:
 *  - onRangeStart character ranges to word-token mapping,
 *  - layered highlight spans (sentence soft + word solid) clipped per token
 *    without disturbing lookup/tap or reading layers,
 *  - Sluka-style follow / HANDS_OFF behavior with a fake clock.
 */
class NewsKaraokeTest {

    private fun token(surface: String, reading: String = "", lemma: String = surface): ReaderToken =
        ReaderToken(surface = surface, lookupForm = lemma, reading = reading)

    private val sentence = ReaderSentence(
        index = 5,
        text = "新しい電車が来ました。",
        tokens = listOf(
            token("新しい", "あたらしい"),
            token("電車", "でんしゃ"),
            token("が", "が"),
            token("来ました", "きました", lemma = "来る"),
            token("。"),
        ),
    )

    private fun tokenRanges(sentence: ReaderSentence): List<Triple<Int, IntRange, Boolean>> =
        KaraokeTextMap.of(sentence).tokenRanges.map { Triple(it.tokenIndex, it.start until it.end, it.isWord) }

    // ------------------------------------------------------ range -> word

    @Test
    fun textMapPlacesTokensInTheSentenceText() {
        val ranges = tokenRanges(sentence)
        assertEquals(5, ranges.size)
        assertEquals(Triple(0, 0 until 3, true), ranges[0])   // 新しい
        assertEquals(Triple(1, 3 until 5, true), ranges[1])   // 電車
        assertEquals(Triple(2, 5 until 6, true), ranges[2])   // が
        assertEquals(Triple(3, 6 until 10, true), ranges[3])  // 来ました
        assertEquals(Triple(4, 10 until 11, false), ranges[4]) // 。
        val map = KaraokeTextMap.of(sentence)
        assertEquals(0 until 3, map.rangeForToken(0)!!.start until map.rangeForToken(0)!!.end)
        assertNull(map.rangeForToken(99))
    }

    @Test
    fun spokenRangeMapsToTheWordTokenBeingSaid() {
        val map = KaraokeTextMap.of(sentence)
        // Every character offset in 新しい電車が来ました。 maps to the token covering it.
        val expected = mapOf(
            0 to 0, 1 to 0, 2 to 0,
            3 to 1, 4 to 1,
            5 to 2,
            6 to 3, 7 to 3, 8 to 3, 9 to 3,
            // A trailing range on the full stop keeps the word just spoken lit.
            10 to 3,
        )
        for ((offset, word) in expected) {
            assertEquals("offset $offset", word, map.wordTokenAt(offset))
            assertEquals("range $offset..${offset + 1}", word, map.wordTokenAt(offset, offset + 1))
        }
        // Ranges reported by engines vary in length; the start decides the word.
        assertEquals(0, map.wordTokenAt(0, 3))
        assertEquals(1, map.wordTokenAt(4, 5))
        assertEquals(3, map.wordTokenAt(8, 10))
        assertEquals(3, map.wordTokenAt(9, 12))
        // The non-word punctuation token (index 4) is never returned.
        for (offset in 0..10) {
            assertTrue(map.wordTokenAt(offset) in 0..3)
        }
    }

    @Test
    fun wordMappingHandlesWhitespaceLeadingPunctuationAndUnmappedTokens() {
        // A space between tokens (tokenizers omit it): the mapping still uses text offsets.
        val spaced = ReaderSentence(
            index = 0,
            text = "今日は 晴れです。",
            tokens = listOf(token("今日は", "きょうは"), token("晴れ", "はれ"), token("です", "です"), token("。")),
        )
        val spacedMap = KaraokeTextMap.of(spaced)
        assertEquals(Triple(0, 0 until 3, true), tokenRanges(spaced)[0])
        assertEquals(Triple(1, 4 until 6, true), tokenRanges(spaced)[1])
        assertEquals(0, spacedMap.wordTokenAt(3)) // the space belongs to the word just spoken
        assertEquals(1, spacedMap.wordTokenAt(4))
        assertEquals(2, spacedMap.wordTokenAt(8, 9)) // 。 after です keeps です lit

        // Leading punctuation lights the first word instead of returning nothing.
        val quoted = ReaderSentence(
            index = 0,
            text = "「本当」",
            tokens = listOf(token("「"), token("本当", "ほんとう"), token("」")),
        )
        val quotedMap = KaraokeTextMap.of(quoted)
        assertEquals(1, quotedMap.wordTokenAt(0))
        assertEquals(1, quotedMap.wordTokenAt(1, 3))
        assertEquals(1, quotedMap.wordTokenAt(3, 4))

        // A multi-word spoken range maps by its start.
        assertEquals(0, KaraokeTextMap.of(sentence).wordTokenAt(2, 5))

        // Punctuation-only or empty token lists never produce a word highlight.
        val punctuationOnly = ReaderSentence(index = 0, text = "。！", tokens = listOf(token("。"), token("！")))
        assertNull(KaraokeTextMap.of(punctuationOnly).wordTokenAt(0, 2))
        val empty = ReaderSentence(index = 0, text = "", tokens = emptyList())
        assertNull(KaraokeTextMap.of(empty).wordTokenAt(0, 1))
        assertTrue(KaraokeTextMap.of(empty).tokenRanges.isEmpty())

        // Tokens whose surface is missing from the text are skipped; later tokens still map.
        val partial = KaraokeTextMap.of("ABC", listOf(token("A"), token("X"), token("C")))
        assertEquals(2, partial.tokenRanges.size)
        assertEquals(Triple(0, 0 until 1, true), tokenRanges(ReaderSentence(0, "ABC", listOf(token("A"), token("X"), token("C"))))[0])
        assertEquals(Triple(2, 2 until 3, true), tokenRanges(ReaderSentence(0, "ABC", listOf(token("A"), token("X"), token("C"))))[1])
        // "X" does not exist in the text, so it is not returned; A is the word just spoken.
        assertEquals(0, partial.wordTokenAt(1))
    }

    // ------------------------------------------------------ highlight spans

    @Test
    fun spansLayerSentenceSoftThenWordSolidOnlyForTheActiveSentence() {
        val map = KaraokeTextMap.of(sentence)

        // Inactive sentence: no spans, even when a word index is present.
        assertTrue(map.spansFor(KaraokePresentation(null, null), sentence.index).isEmpty())
        assertTrue(map.spansFor(KaraokePresentation(sentenceIndex = 4, wordTokenIndex = 1), sentence.index).isEmpty())

        // Active sentence without a word yet: sentence-level highlight only.
        assertEquals(
            listOf(KaraokeSpan(0, 11, KaraokeSpanKind.SENTENCE_SOFT)),
            map.spansFor(KaraokePresentation(sentenceIndex = 5, wordTokenIndex = null), sentence.index),
        )

        // Word highlight: sentence span first, solid word span on top (layering order).
        assertEquals(
            listOf(
                KaraokeSpan(0, 11, KaraokeSpanKind.SENTENCE_SOFT),
                KaraokeSpan(6, 10, KaraokeSpanKind.WORD_SOLID),
            ),
            map.spansFor(KaraokePresentation(sentenceIndex = 5, wordTokenIndex = 3), sentence.index),
        )
        assertEquals(
            listOf(
                KaraokeSpan(0, 11, KaraokeSpanKind.SENTENCE_SOFT),
                KaraokeSpan(0, 3, KaraokeSpanKind.WORD_SOLID),
            ),
            map.spansFor(KaraokePresentation(sentenceIndex = 5, wordTokenIndex = 0), sentence.index),
        )

        // A punctuation token or unknown token never gets a solid highlight.
        assertEquals(
            listOf(KaraokeSpan(0, 11, KaraokeSpanKind.SENTENCE_SOFT)),
            map.spansFor(KaraokePresentation(sentenceIndex = 5, wordTokenIndex = 4), sentence.index),
        )
        assertEquals(
            listOf(KaraokeSpan(0, 11, KaraokeSpanKind.SENTENCE_SOFT)),
            map.spansFor(KaraokePresentation(sentenceIndex = 5, wordTokenIndex = 99), sentence.index),
        )
        assertTrue(KaraokeTextMap("", emptyList()).spansFor(KaraokePresentation(0, 0), 0).isEmpty())
    }

    @Test
    fun localSpansClipSentenceAndWordHighlightsToEachTokenText() {
        val map = KaraokeTextMap.of(sentence)
        // Sentence active, word 電車 (token 1, text [3,5)) spoken.
        val spans = map.spansFor(KaraokePresentation(sentenceIndex = 5, wordTokenIndex = 1), sentence.index)

        val sentenceSoft = listOf(KaraokeSpan(0, 2, KaraokeSpanKind.SENTENCE_SOFT))
        val wordSolid = listOf(KaraokeSpan(0, 2, KaraokeSpanKind.WORD_SOLID))

        // The spoken word keeps both layers, sentence soft first and word solid on top.
        assertEquals(
            listOf(
                KaraokeSpan(0, 2, KaraokeSpanKind.SENTENCE_SOFT),
                KaraokeSpan(0, 2, KaraokeSpanKind.WORD_SOLID),
            ),
            KaraokeSpans.localSpans(spans, 3, 5),
        )
        // Other words in the active sentence get only the soft sentence span.
        assertEquals(listOf(KaraokeSpan(0, 3, KaraokeSpanKind.SENTENCE_SOFT)), KaraokeSpans.localSpans(spans, 0, 3)) // 新しい
        assertTrue(sentenceSoft.isNotEmpty())
        assertEquals(listOf(KaraokeSpan(0, 1, KaraokeSpanKind.SENTENCE_SOFT)), KaraokeSpans.localSpans(spans, 5, 6)) // が
        assertEquals(listOf(KaraokeSpan(0, 4, KaraokeSpanKind.SENTENCE_SOFT)), KaraokeSpans.localSpans(spans, 6, 10)) // 来ました
        assertEquals(listOf(KaraokeSpan(0, 1, KaraokeSpanKind.SENTENCE_SOFT)), KaraokeSpans.localSpans(spans, 10, 11)) // 。
        // Token text outside the highlight spans gets nothing.
        assertTrue(KaraokeSpans.localSpans(spans, 20, 25).isEmpty())
        assertTrue(KaraokeSpans.localSpans(spans, 5, 5).isEmpty())
        // Clipping never produces offsets outside the token's own text length.
        for (range in map.tokenRanges) {
            val local = KaraokeSpans.localSpans(spans, range.start, range.end)
            assertTrue(local.all { it.start >= 0 && it.end <= range.end - range.start && it.end > it.start })
        }
        // Word span from token 3 localises to the whole 来ました token with both layers.
        val word3Spans = map.spansFor(KaraokePresentation(sentenceIndex = 5, wordTokenIndex = 3), sentence.index)
        assertEquals(
            listOf(
                KaraokeSpan(0, 4, KaraokeSpanKind.SENTENCE_SOFT),
                KaraokeSpan(0, 4, KaraokeSpanKind.WORD_SOLID),
            ),
            KaraokeSpans.localSpans(word3Spans, 6, 10),
        )
        assertTrue(wordSolid.isNotEmpty())
    }

    @Test
    fun layersKeepLookupAndReadingsWhileAddingHighlightsOnTop() {
        val active = KaraokePresentation(sentenceIndex = 5, wordTokenIndex = 3)
        val layers = KaraokeSpans.layers(sentence, active, showReadings = true)

        val lookups = layers.filter { it.kind == KaraokeLayerKind.LOOKUP }
        assertEquals(listOf(0, 1, 2, 3), lookups.map { it.tokenIndex })
        assertEquals(listOf(0 until 3, 3 until 5, 5 until 6, 6 until 10), lookups.map { it.start until it.end })
        assertTrue(lookups.all { it.end > it.start })
        // Punctuation is not a lookup layer.
        assertTrue(lookups.none { it.tokenIndex == 4 })

        val readings = layers.filter { it.kind == KaraokeLayerKind.READING }
        assertEquals(listOf(0, 1, 2, 3), readings.map { it.tokenIndex })
        assertEquals(listOf("あたらしい", "でんしゃ", "が", "きました"), readings.map { it.reading })
        assertEquals(lookups.map { it.start until it.end }, readings.map { it.start until it.end })

        // Highlights come last so they paint above lookup/reading layers.
        val highlights = layers.filter { it.kind == KaraokeLayerKind.SENTENCE_HIGHLIGHT || it.kind == KaraokeLayerKind.WORD_HIGHLIGHT }
        assertEquals(listOf(KaraokeLayerKind.SENTENCE_HIGHLIGHT, KaraokeLayerKind.WORD_HIGHLIGHT), highlights.map { it.kind })
        assertEquals(KaraokeSpan(0, 11, KaraokeSpanKind.SENTENCE_SOFT).let { it.start to it.end }, highlights[0].let { it.start to it.end })
        assertEquals(6 to 10, highlights[1].let { it.start to it.end })
        val lastLookupOrReading = layers.indexOfLast { it.kind == KaraokeLayerKind.LOOKUP || it.kind == KaraokeLayerKind.READING }
        val firstHighlight = layers.indexOfFirst { it.kind == KaraokeLayerKind.SENTENCE_HIGHLIGHT || it.kind == KaraokeLayerKind.WORD_HIGHLIGHT }
        assertTrue(firstHighlight > lastLookupOrReading)

        // Tap/lookup spans are identical whether or not karaoke is active: highlight
        // layers only append and never rewrite lookup ranges.
        val inactive = KaraokeSpans.layers(sentence, KaraokePresentation(null, null), showReadings = true)
        assertEquals(lookups, inactive.filter { it.kind == KaraokeLayerKind.LOOKUP })
        assertTrue(inactive.none { it.kind == KaraokeLayerKind.SENTENCE_HIGHLIGHT || it.kind == KaraokeLayerKind.WORD_HIGHLIGHT })

        // Readings toggled off removes only the reading layers.
        val noReadings = KaraokeSpans.layers(sentence, active, showReadings = false)
        assertTrue(noReadings.none { it.kind == KaraokeLayerKind.READING })
        assertEquals(lookups, noReadings.filter { it.kind == KaraokeLayerKind.LOOKUP })
        assertEquals(highlights, noReadings.filter { it.kind == KaraokeLayerKind.SENTENCE_HIGHLIGHT || it.kind == KaraokeLayerKind.WORD_HIGHLIGHT })

        // A word token with an empty reading gets no reading layer.
        val kanaOnly = sentence.copy(
            tokens = listOf(token("新しい", "あたらしい"), token("です", ""), token("。")),
            text = "新しいです。",
        )
        val kanaLayers = KaraokeSpans.layers(kanaOnly, KaraokePresentation(5, null), showReadings = true)
        assertEquals(listOf(0), kanaLayers.filter { it.kind == KaraokeLayerKind.READING }.map { it.tokenIndex })
        assertEquals(listOf(0, 1), kanaLayers.filter { it.kind == KaraokeLayerKind.LOOKUP }.map { it.tokenIndex })
    }

    // ------------------------------------------------------------ follow state

    private val viewportTop = 0f
    private val viewportBottom = 1000f

    @Test
    fun followStaysPutInsideTheComfortableZoneAndFollowsOutside() {
        val follow = KaraokeFollowState(clock = { 0L })
        // Comfortable zone: 12% to 72% of the viewport height.
        assertEquals(120f, follow.comfortableTop(viewportTop, viewportBottom), 0.001f)
        assertEquals(720f, follow.comfortableBottom(viewportTop, viewportBottom), 0.001f)

        assertEquals(FollowDecision.STAY_IN_ZONE, follow.decide(300f, 360f, viewportTop, viewportBottom))
        assertEquals(FollowDecision.STAY_IN_ZONE, follow.decide(120f, 720f, viewportTop, viewportBottom)) // boundaries are inside
        assertEquals(FollowDecision.FOLLOW, follow.decide(800f, 860f, viewportTop, viewportBottom)) // below the zone
        assertEquals(FollowDecision.FOLLOW, follow.decide(40f, 100f, viewportTop, viewportBottom)) // above the zone
        assertEquals(FollowDecision.FOLLOW, follow.decide(700f, 760f, viewportTop, viewportBottom)) // straddles the bottom edge
        assertEquals(FollowDecision.NO_BOX, follow.decide(500f, 500f, viewportTop, viewportBottom)) // not measured
        assertEquals(FollowDecision.NO_BOX, follow.decide(800f, 860f, 0f, 0f)) // no viewport yet

        // A highlight taller than the zone counts as inside when its center is in the zone.
        assertEquals(FollowDecision.STAY_IN_ZONE, follow.decide(100f, 900f, viewportTop, viewportBottom))
        assertEquals(FollowDecision.FOLLOW, follow.decide(800f, 1600f, viewportTop, viewportBottom))
        // Viewport offset (window coordinates): zone moves with the viewport.
        assertEquals(FollowDecision.STAY_IN_ZONE, follow.decide(450f, 520f, 200f, 1200f)) // zone 320..920
        assertEquals(FollowDecision.FOLLOW, follow.decide(250f, 300f, 200f, 1200f))
    }

    @Test
    fun handsOffPausesFollowForFiveSecondsWhileHighlightKeepsUpdating() {
        var now = 1_000L
        val follow = KaraokeFollowState(clock = { now })
        assertFalse(follow.isHandsOff())
        assertEquals(0L, follow.handsOffRemainingMs())

        // The learner scrolls: hands-off starts and lasts 5000 ms.
        follow.onUserScroll()
        assertTrue(follow.isHandsOff())
        assertEquals(5_000L, follow.handsOffRemainingMs())

        // The highlight moves below the comfortable zone during the window:
        // the follower refuses to scroll, but deciding for other zones and the
        // highlight state itself is unaffected.
        assertEquals(FollowDecision.STAY_HANDS_OFF, follow.decide(800f, 860f, viewportTop, viewportBottom))
        assertEquals(FollowDecision.STAY_HANDS_OFF, follow.decide(40f, 100f, viewportTop, viewportBottom))
        assertEquals(FollowDecision.STAY_IN_ZONE, follow.decide(300f, 360f, viewportTop, viewportBottom))
        assertNull(follow.followScrollDelta(800f, 860f, viewportTop, viewportBottom))

        now = 1_000L + 4_999L
        assertTrue(follow.isHandsOff())
        assertEquals(1L, follow.handsOffRemainingMs())
        assertEquals(FollowDecision.STAY_HANDS_OFF, follow.decide(800f, 860f, viewportTop, viewportBottom))
        assertNull(follow.followScrollDelta(800f, 860f, viewportTop, viewportBottom))

        // At exactly 5000 ms the window has expired and follow resumes.
        now = 1_000L + 5_000L
        assertFalse(follow.isHandsOff())
        assertEquals(0L, follow.handsOffRemainingMs())
        assertEquals(FollowDecision.FOLLOW, follow.decide(800f, 860f, viewportTop, viewportBottom))
        assertNotNull(follow.followScrollDelta(800f, 860f, viewportTop, viewportBottom))

        // Another manual scroll later opens a fresh window from that moment.
        now = 20_000L
        follow.onUserScroll()
        assertEquals(25_000L, now + follow.handsOffRemainingMs())
        now = 24_999L
        assertTrue(follow.isHandsOff())
        now = 25_000L
        assertFalse(follow.isHandsOff())
        assertEquals(FollowDecision.FOLLOW, follow.decide(800f, 860f, viewportTop, viewportBottom))

        // Repeated scroll gestures extend the window from the latest gesture.
        now = 30_000L
        follow.onUserScroll()
        now = 32_000L
        follow.onUserScroll()
        now = 36_000L
        assertTrue(follow.isHandsOff())
        assertEquals(1_000L, follow.handsOffRemainingMs())
        now = 37_000L
        assertFalse(follow.isHandsOff())
    }

    @Test
    fun playPauseSeekOrStopResumeFollowImmediately() {
        var now = 50_000L
        val follow = KaraokeFollowState(clock = { now })
        follow.onUserScroll()
        assertEquals(FollowDecision.STAY_HANDS_OFF, follow.decide(800f, 860f, viewportTop, viewportBottom))

        // Play / pause / resume / seek (play from a sentence): hands-on again.
        follow.onPlaybackControl()
        assertFalse(follow.isHandsOff())
        assertEquals(0L, follow.handsOffRemainingMs())
        assertEquals(FollowDecision.FOLLOW, follow.decide(800f, 860f, viewportTop, viewportBottom))

        // A later manual scroll pauses again until the next playback control.
        now = 52_000L
        follow.onUserScroll()
        assertTrue(follow.isHandsOff())
        follow.onPlaybackControl()
        assertFalse(follow.isHandsOff())
        assertEquals(FollowDecision.FOLLOW, follow.decide(800f, 860f, viewportTop, viewportBottom))

        // Stop clears hands-off as well.
        follow.onUserScroll()
        assertTrue(follow.isHandsOff())
        follow.onReset()
        assertFalse(follow.isHandsOff())

        // Inside the zone nothing happens regardless of controls.
        assertNull(follow.followScrollDelta(300f, 360f, viewportTop, viewportBottom))
    }

    @Test
    fun followScrollDeltaCentersOutsideHighlightsAndStopsOnceComfortable() {
        val follow = KaraokeFollowState(clock = { 0L })
        // Comfortable center target is 40% of the viewport (400 px here).
        assertNull(follow.followScrollDelta(300f, 360f, viewportTop, viewportBottom))
        assertNull(follow.followScrollDelta(500f, 500f, viewportTop, viewportBottom))

        // Below the zone: center 820 -> delta +420 moves it to 400.
        val below = follow.followScrollDelta(800f, 840f, viewportTop, viewportBottom)!!
        assertEquals(420f, below, 0.01f)
        // After scrolling by delta the box sits at 380..420, inside the zone.
        val movedBelowTop = 800f - below
        val movedBelowBottom = 840f - below
        assertEquals(400f, (movedBelowTop + movedBelowBottom) / 2f, 0.01f)
        assertNull(follow.followScrollDelta(movedBelowTop, movedBelowBottom, viewportTop, viewportBottom))

        // Above the zone: center 40 -> delta -360 moves it down to 400.
        val above = follow.followScrollDelta(20f, 60f, viewportTop, viewportBottom)!!
        assertEquals(-360f, above, 0.01f)
        val movedAboveTop = 20f - above
        val movedAboveBottom = 60f - above
        assertEquals(400f, (movedAboveTop + movedAboveBottom) / 2f, 0.01f)
        assertNull(follow.followScrollDelta(movedAboveTop, movedAboveBottom, viewportTop, viewportBottom))

        // Tall sentence below the zone: centered once, then stable (no endless nudging).
        val tall = follow.followScrollDelta(800f, 1600f, viewportTop, viewportBottom)!!
        assertEquals(800f, tall, 0.01f)
        assertNull(follow.followScrollDelta(800f - tall, 1600f - tall, viewportTop, viewportBottom))

        // Hands-off suppresses the delta even when the highlight is outside.
        var now = 10_000L
        val handsOff = KaraokeFollowState(clock = { now })
        handsOff.onUserScroll()
        assertNull(handsOff.followScrollDelta(800f, 860f, viewportTop, viewportBottom))
        now += KaraokeFollowState.HANDS_OFF_MS
        assertNotNull(handsOff.followScrollDelta(800f, 860f, viewportTop, viewportBottom))
        assertEquals(5_000L, KaraokeFollowState.HANDS_OFF_MS)

        // Window-coordinate viewport (reader below the toolbar): same geometry.
        val windowDelta = follow.followScrollDelta(1_000f, 1_040f, 200f, 1_200f)!!
        assertEquals(1_020f - 600f, windowDelta, 0.01f)
    }
}
