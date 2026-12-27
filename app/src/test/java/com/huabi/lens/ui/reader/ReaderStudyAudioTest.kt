package com.huabi.lens.ui.reader

import com.huabi.lens.language.TokenSpan
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.ReaderStudyText
import com.huabi.lens.reader.study.ReaderToken
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderStudyAudioTest {

    // ------------------------------------------------------------ sentences

    @Test
    fun multilingualSplitterKeepsAbbreviationsDecimalsEllipsesQuotesAndOffsets() {
        val text = "Mr. Smith paid 3.14 dollars. Wait... Really?! \"Yes!\" Next line.\nSecond line."
        val sentences = ReaderSentences.splitMultilingual(text)
        assertEquals(
            listOf(
                "Mr. Smith paid 3.14 dollars.",
                "Wait...",
                "Really?!",
                "\"Yes!\"",
                "Next line.",
                "Second line.",
            ),
            sentences.map { it.text },
        )
        for (s in sentences) {
            assertEquals(s.text, text.substring(s.start, s.end))
        }
    }

    @Test
    fun splitPageNumbersSentencesAcrossParagraphs() {
        val paragraphs = listOf("First one. Second one!", "Third one.")
        val units = ReaderSentences.splitPage(paragraphs, "en")
        assertEquals(3, units.size)
        assertEquals(0, units[0].index)
        assertEquals(0, units[0].paragraphIndex)
        assertEquals("First one.", units[0].text)
        assertEquals(1, units[1].index)
        assertEquals(0, units[1].paragraphIndex)
        assertEquals("Second one!", units[1].text)
        assertEquals(2, units[2].index)
        assertEquals(1, units[2].paragraphIndex)
        assertEquals("Third one.", units[2].text)
        assertEquals("Third one.", paragraphs[1].substring(units[2].start, units[2].end))
        assertEquals(1, ReaderSentences.sentencesForParagraph(units, 1).size)
    }

    @Test
    fun tokensForSentenceRebasesAndDropsCrossingTokens() {
        val paragraph = "私は食べる。そして飲む。"
        val tokens = listOf(
            TokenSpan("私", "私", "わたし"),
            TokenSpan("は", "は", "は"),
            TokenSpan("食べる", "食べる", "たべる"),
            TokenSpan("そして", "そして", null),
            TokenSpan("飲む", "飲む", "のむ"),
        )
        val paraSpans = ReaderTokenizer.spansFor(paragraph, tokens)
        val units = ReaderSentences.splitPage(listOf(paragraph), "ja")
        assertEquals(2, units.size)
        val first = units[0]
        val firstSpans = ReaderSentences.tokensForSentence(first, paraSpans)
        assertEquals(listOf("私", "は", "食べる"), firstSpans.map { it.surface })
        assertEquals(0, firstSpans[0].start)
        assertEquals("食べる", first.text.substring(firstSpans[2].start, firstSpans[2].endExclusive))
        val second = units[1]
        val secondSpans = ReaderSentences.tokensForSentence(second, paraSpans)
        assertEquals(listOf("そして", "飲む"), secondSpans.map { it.surface })
        assertEquals(0, secondSpans[0].start)
        assertTrue(paragraph.substring(second.start + secondSpans[1].start, second.start + secondSpans[1].endExclusive) == "飲む")
    }

    @Test
    fun sentenceNavigationAndVisualsComposeWithKaraoke() {
        assertEquals(0, ReaderSentenceNav.clamp(5, 0))
        assertEquals(2, ReaderSentenceNav.clamp(9, 3))
        assertEquals(4, ReaderSentenceNav.next(3, 5))
        assertEquals(4, ReaderSentenceNav.next(4, 5))
        assertEquals(0, ReaderSentenceNav.prev(0, 5))
        assertEquals(2, ReaderSentenceNav.prev(3, 5))
        assertTrue(ReaderSentenceNav.atStart(0, 5))
        assertTrue(ReaderSentenceNav.atEnd(4, 5))
        assertTrue(ReaderSentenceNav.atEnd(0, 0))

        val sentenceMode = ReaderSentences.visuals(3, selected = 1, spoken = null, speaking = false, sentenceMode = true)
        assertEquals(listOf(false, true, false), sentenceMode.map { it.active })
        assertEquals(listOf(true, false, true), sentenceMode.map { it.dimmed })

        val spokenWins = ReaderSentences.visuals(3, selected = 0, spoken = 2, speaking = true, sentenceMode = true)
        assertEquals(2, spokenWins.indexOfFirst { it.active })
        assertEquals(2, spokenWins.indexOfFirst { it.spoken })
        assertFalse(spokenWins[0].active)

        val normalAudio = ReaderSentences.visuals(3, selected = 0, spoken = 1, speaking = true, sentenceMode = false)
        assertEquals(1, normalAudio.indexOfFirst { it.active })
        assertTrue(normalAudio.none { it.dimmed })
    }

    // ------------------------------------------------------------ translation cache

    @Test
    fun translationCacheKeysByBookLanguagesAndNormalizedSentence() {
        val cache = ReaderTranslationCache(capacity = 2)
        cache.put("book-1", "JA", "en", "  Hello   world. ", "Hola mundo.")
        assertEquals("Hola mundo.", cache.get("book-1", "ja", "EN", "Hello world."))
        assertNull(cache.get("book-2", "ja", "en", "Hello world."))
        assertNull(cache.get("book-1", "ja", "es", "Hello world."))
        assertNull(cache.get("book-1", "ja", "en", "Other sentence."))

        cache.put("book-1", "ja", "en", "Second.", "Segundo.")
        cache.put("book-1", "ja", "en", "Third.", "Tercero.")
        assertEquals(2, cache.size())
        assertNull(cache.get("book-1", "ja", "en", "Hello world."))
        assertNotNull(cache.get("book-1", "ja", "en", "Second."))
        cache.put("book-1", "ja", "en", "Blank test", "   ")
        assertNull(cache.get("book-1", "ja", "en", "Blank test"))
        cache.clear()
        assertEquals(0, cache.size())
    }

    // ------------------------------------------------------------ TTS controller

    private class FakeSpeaker(
        var outcomes: ArrayDeque<ReaderTtsOutcome> = ArrayDeque(),
        val emitRange: IntRange? = null,
    ) : ReaderTtsSpeaker {
        val spoken = mutableListOf<Triple<String, String, Float>>()
        var stops = 0
        var releases = 0

        override suspend fun speak(
            text: String,
            langCode: String,
            rate: Float,
            onRange: (IntRange) -> Unit,
        ): ReaderTtsOutcome {
            spoken.add(Triple(text, langCode, rate))
            emitRange?.let(onRange)
            return if (outcomes.isEmpty()) ReaderTtsOutcome.Spoken else outcomes.removeFirst()
        }

        override fun stop() {
            stops++
        }

        override fun release() {
            releases++
        }
    }

    private fun sampleAudioProvider(): ReaderAudioPageProvider = ReaderAudioPageProvider { pageIndex ->
        when (pageIndex) {
            0 -> listOf(
                ReaderAudioSegment(0, 0, "One."),
                ReaderAudioSegment(0, 1, "Two."),
            )
            1 -> listOf(
                ReaderAudioSegment(1, 0, "Three."),
            )
            else -> emptyList()
        }
    }

    @Test
    fun ttsControllerFullModeAdvancesSentencesAndPagesInOrder() {
        val speaker = FakeSpeaker(emitRange = 0 until 3)
        val events = mutableListOf<ReaderTtsEvent>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = ReaderTtsController(
            speaker = speaker,
            scope = scope,
            provider = sampleAudioProvider(),
            totalPages = 2,
            langCode = "ja",
            onEvent = { events.add(it) },
        )
        controller.playFrom(0, 0, ReaderAudioMode.FULL, 1.5f)
        assertEquals(listOf("One.", "Two.", "Three."), speaker.spoken.map { it.first })
        assertTrue(speaker.spoken.all { it.second == "ja" && it.third == 1.5f })
        val segments = events.filterIsInstance<ReaderTtsEvent.Segment>().map { it.segment }
        assertEquals(listOf(0, 0, 1), segments.map { it.pageIndex })
        assertEquals(listOf(0, 1, 0), segments.map { it.sentenceIndex })
        assertEquals(ReaderTtsStatus.IDLE, controller.state.status)
        val ranges = events.filterIsInstance<ReaderTtsEvent.Range>()
        assertEquals(3, ranges.size)
        assertTrue(ranges[0].start == 0 && ranges[0].end == 3)
        scope.cancel()
    }

    @Test
    fun ttsControllerSentenceModeSpeaksOnlySelectedSentence() {
        val speaker = FakeSpeaker()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = ReaderTtsController(
            speaker = speaker,
            scope = scope,
            provider = sampleAudioProvider(),
            totalPages = 2,
            langCode = "ja",
            onEvent = {},
        )
        controller.playFrom(0, 1, ReaderAudioMode.SENTENCE, 1.0f)
        assertEquals(listOf("Two."), speaker.spoken.map { it.first })
        assertEquals(ReaderTtsStatus.IDLE, controller.state.status)
        scope.cancel()
    }

    @Test
    fun ttsControllerMapsOutcomesToNoticesAndSkipsEmptyPages() {
        fun run(provider: ReaderAudioPageProvider, outcome: ReaderTtsOutcome, total: Int = 2): List<ReaderTtsEvent> {
            val events = mutableListOf<ReaderTtsEvent>()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val controller = ReaderTtsController(
                speaker = FakeSpeaker(ArrayDeque(listOf(outcome))),
                scope = scope,
                provider = provider,
                totalPages = total,
                langCode = "ja",
                onEvent = { events.add(it) },
            )
            controller.playFrom(0, 0, ReaderAudioMode.FULL, 1.0f)
            scope.cancel()
            return events
        }
        assertEquals(
            ReaderTtsNotice.NO_ENGINE,
            run(sampleAudioProvider(), ReaderTtsOutcome.Unavailable).filterIsInstance<ReaderTtsEvent.Notice>().first().notice,
        )
        assertEquals(
            ReaderTtsNotice.LANGUAGE_UNSUPPORTED,
            run(sampleAudioProvider(), ReaderTtsOutcome.LanguageUnsupported).filterIsInstance<ReaderTtsEvent.Notice>().first().notice,
        )
        assertEquals(
            ReaderTtsNotice.SILENT,
            run(sampleAudioProvider(), ReaderTtsOutcome.Silent).filterIsInstance<ReaderTtsEvent.Notice>().first().notice,
        )
        assertEquals(
            ReaderTtsNotice.ERROR,
            run(sampleAudioProvider(), ReaderTtsOutcome.Error).filterIsInstance<ReaderTtsEvent.Notice>().first().notice,
        )
        val empty = ProviderWithNoText()
        assertEquals(
            ReaderTtsNotice.NO_TEXT,
            run(empty, ReaderTtsOutcome.Spoken, total = 1).filterIsInstance<ReaderTtsEvent.Notice>().first().notice,
        )
        // Empty first page in FULL mode skips to the next page that has text.
        val pageOneOnly = ReaderAudioPageProvider { pageIndex ->
            if (pageIndex == 1) listOf(ReaderAudioSegment(1, 0, "Later.")) else null
        }
        val skipped = run(pageOneOnly, ReaderTtsOutcome.Spoken)
        val segs = skipped.filterIsInstance<ReaderTtsEvent.Segment>().map { it.segment }
        assertEquals(listOf(1), segs.map { it.pageIndex })
        assertEquals(listOf("Later."), segs.map { it.text })
    }

    @Test
    fun ttsControllerFocusLossPausesAtTheSentenceAndCanResume() {
        val speaker = FakeSpeaker(ArrayDeque(listOf(ReaderTtsOutcome.FocusLost)))
        val events = mutableListOf<ReaderTtsEvent>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = ReaderTtsController(
            speaker = speaker,
            scope = scope,
            provider = sampleAudioProvider(),
            totalPages = 2,
            langCode = "ja",
            onEvent = { events.add(it) },
        )
        controller.playFrom(0, 1, ReaderAudioMode.SENTENCE, 1.0f)
        assertEquals("paused, not idle", ReaderTtsStatus.PAUSED, controller.state.status)
        assertEquals(0, controller.state.pageIndex)
        assertEquals(1, controller.state.sentenceIndex)
        assertTrue(
            "no error notice for an interruption",
            events.filterIsInstance<ReaderTtsEvent.Notice>().isEmpty(),
        )

        controller.resume()
        assertEquals(listOf("Two.", "Two."), speaker.spoken.map { it.first })
        assertEquals(ReaderTtsStatus.IDLE, controller.state.status)
        scope.cancel()
    }

    @Test
    fun ttsControllerImageBookStopsOnFirstEmptyPageWithoutWalkingEveryPage() {
        var providerCalls = 0
        val before = providerCalls
        val pageOneOnly = ReaderAudioPageProvider { pageIndex ->
            providerCalls++
            if (pageIndex == 0) listOf(ReaderAudioSegment(0, 0, "First.")) else null
        }
        val events = mutableListOf<ReaderTtsEvent>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val speaker = FakeSpeaker()
        val controller = ReaderTtsController(
            speaker = speaker,
            scope = scope,
            provider = pageOneOnly,
            totalPages = 280,
            langCode = "ja",
            onEvent = { events.add(it) },
            allowEmptyPageSkip = false,
        )
        controller.playFrom(0, 0, ReaderAudioMode.FULL, 1.0f)
        assertEquals(listOf("First."), speaker.spoken.map { it.first })
        // It consulted page 0 and page 1 only; never walked the remaining 278
        // pages (which for a PDF would render each one).
        assertEquals(2, providerCalls - before)
        // Full-book audio tells the user when it reaches a page with no text
        // it can read (an image page not OCR'd yet) instead of stopping mute.
        assertEquals(
            listOf(ReaderTtsNotice.NO_TEXT),
            events.filterIsInstance<ReaderTtsEvent.Notice>().map { it.notice },
        )
        scope.cancel()

        var emptyCalls = 0
        val emptyBook = ReaderAudioPageProvider { emptyCalls++; null }
        val emptyEvents = mutableListOf<ReaderTtsEvent>()
        val emptyScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val emptyController = ReaderTtsController(
            speaker = FakeSpeaker(),
            scope = emptyScope,
            provider = emptyBook,
            totalPages = 280,
            langCode = "ja",
            onEvent = { emptyEvents.add(it) },
            allowEmptyPageSkip = false,
        )
        emptyController.playFrom(0, 0, ReaderAudioMode.FULL, 1.0f)
        assertEquals(1, emptyCalls)
        assertEquals(
            ReaderTtsNotice.NO_TEXT,
            emptyEvents.filterIsInstance<ReaderTtsEvent.Notice>().single().notice,
        )
        emptyScope.cancel()
    }

    private class ProviderWithNoText : ReaderAudioPageProvider {
        override suspend fun segmentsFor(pageIndex: Int): List<ReaderAudioSegment>? = null
    }

    @Test
    fun ttsControllerPauseResumeStopsAndSpeedUpdate() {
        val gate = CompletableDeferred<ReaderTtsOutcome>()
        val spoken = mutableListOf<String>()
        var stopCount = 0
        val gatedSpeaker = object : ReaderTtsSpeaker {
            override suspend fun speak(text: String, langCode: String, rate: Float, onRange: (IntRange) -> Unit): ReaderTtsOutcome {
                spoken.add(text)
                return gate.await()
            }

            override fun stop() {
                stopCount++
            }

            override fun release() = Unit
        }
        val events = mutableListOf<ReaderTtsEvent>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = ReaderTtsController(
            speaker = gatedSpeaker,
            scope = scope,
            provider = sampleAudioProvider(),
            totalPages = 2,
            langCode = "ja",
            onEvent = { events.add(it) },
        )
        controller.playFrom(0, 0, ReaderAudioMode.SENTENCE, 1.0f)
        assertEquals(ReaderTtsStatus.PLAYING, controller.state.status)
        assertEquals(listOf("One."), spoken)
        controller.updateSpeed(1.25f)
        assertEquals(1.25f, controller.state.speed, 0.0001f)
        controller.pause()
        assertEquals(ReaderTtsStatus.PAUSED, controller.state.status)
        assertEquals(0, controller.state.sentenceIndex)
        controller.resume()
        assertEquals(ReaderTtsStatus.PLAYING, controller.state.status)
        assertEquals(listOf("One.", "One."), spoken)
        gate.complete(ReaderTtsOutcome.Spoken)
        assertEquals(ReaderTtsStatus.IDLE, controller.state.status)
        controller.stop()
        controller.dispose()
        assertTrue(stopCount > 0)
        scope.cancel()
    }

    @Test
    fun audioSpeedCycleClampsAndFormats() {
        assertEquals(1.25f, ReaderAudioSpeeds.next(1.0f))
        assertEquals(1.25f, ReaderAudioSpeeds.next(1.1f))
        assertEquals(0.75f, ReaderAudioSpeeds.next(2.0f))
        assertEquals(2.0f, ReaderAudioSpeeds.clamp(9f))
        assertEquals(0.5f, ReaderAudioSpeeds.clamp(-3f))
        assertEquals("1x", ReaderAudioSpeeds.label(1.0f))
        assertEquals("0.75x", ReaderAudioSpeeds.label(0.75f))
        assertEquals("1.25x", ReaderAudioSpeeds.label(1.25f))
    }

    // ------------------------------------------------------------ karaoke ranges

    @Test
    fun karaokeMapsRangeToWordAndSentence() {
        val tokens = listOf(
            TokenSpan("私", "私", "わたし"),
            TokenSpan("は", "は", "は"),
            TokenSpan("食べる", "食べる", "たべる"),
        )
        val spans = ReaderTokenizer.spansFor("私は食べる", tokens)
        assertEquals(2..4, ReaderKaraoke.normalizeRange(5, 2, 5))
        assertNull(ReaderKaraoke.normalizeRange(5, 5, 5))
        assertNull(ReaderKaraoke.normalizeRange(0, 0, 1))
        val word = ReaderKaraoke.wordAt(spans, 3..3)
        assertNotNull(word)
        assertEquals("食べる", word!!.surface)

        val segments = listOf(
            ReaderAudioSegment(0, 0, "One."),
            ReaderAudioSegment(0, 1, "Two."),
            ReaderAudioSegment(0, 2, "Three."),
        )
        val hit = ReaderKaraoke.mapRange(segments, 1, 1, 3)
        assertNotNull(hit)
        assertEquals(1, hit!!.sentenceIndex)
        assertEquals(1..2, hit.localRange)
        assertEquals("wo", hit.text)
        assertNull(ReaderKaraoke.mapRange(segments, 99, 0, 1))
        assertNull(ReaderKaraoke.mapRange(segments, 0, -3, -1))
        // Out-of-range end is clamped to the sentence length.
        val clampedHit = ReaderKaraoke.mapRange(segments, 0, 0, 99)
        assertEquals(0, clampedHit?.sentenceIndex)
        assertEquals(0..3, clampedHit?.localRange)
        val offsetHit = ReaderKaraoke.mapPageOffset(segments, 4, 2)
        assertNotNull(offsetHit)
        assertEquals(1, offsetHit!!.sentenceIndex)
        assertEquals(0..1, offsetHit.localRange)
        assertEquals("Tw", offsetHit.text)
        assertNull(ReaderKaraoke.mapPageOffset(segments, 999, 1))
    }

    @Test
    fun karaokeRangeMapsThroughFuriganaRenderedSpans() {
        val paragraph = "私は食べる。"
        val tokens = listOf(
            TokenSpan("私", "私", "わたし"),
            TokenSpan("は", "は", "は"),
            TokenSpan("食べる", "食べる", "たべる"),
        )
        val spans = ReaderTokenizer.spansFor(paragraph, tokens)
        val rendered = ReaderFurigana.render(paragraph, spans, showReadings = true)
        assertEquals("私(わたし)は食べる(たべる)。", rendered.text)
        // Original range covering 食べる (2..4) maps to the rendered token.
        val renderedRange = ReaderFurigana.renderedRangeFor(rendered, 2, 5)
        assertNotNull(renderedRange)
        assertEquals("食べる", rendered.text.substring(renderedRange!!.first, renderedRange.last + 1))
        val word = ReaderKaraoke.wordAt(rendered.spans, renderedRange)
        assertEquals("食べる", word?.surface)
        assertNull(ReaderFurigana.renderedRangeFor(rendered, 5, 5))
    }

    // ------------------------------------------------------------ study spans

    @Test
    fun wordStateHighlightAndVocabComposeWithParagraphSpans() {
        val paragraph = "私は食べる。そして飲む。"
        val tokens = listOf(
            TokenSpan("私", "私", "わたし"),
            TokenSpan("は", "は", "は"),
            TokenSpan("食べる", "食べる", "たべる"),
            TokenSpan("そして", "そして", null),
            TokenSpan("飲む", "飲む", "のむ"),
        )
        val spans = ReaderTokenizer.spansFor(paragraph, tokens)
        val states = mapOf(
            "私" to KnowledgeStatus.KNOWN,
            "食べる" to KnowledgeStatus.LEARNING,
            "飲む" to KnowledgeStatus.IGNORED,
        )
        val highlights = ReaderStudyText.highlightSpans(paragraph, spans.map {
            ReaderToken(it.lookupForm, it.reading, it.start, it.endExclusive)
        }, states)
        assertEquals(3, highlights.size)
        assertEquals(ReaderStudyText.HighlightKind.KNOWN, highlights.first { it.word == "私" }.kind)
        assertEquals(ReaderStudyText.HighlightKind.LEARNING, highlights.first { it.word == "食べる" }.kind)
        assertEquals(ReaderStudyText.HighlightKind.IGNORED, highlights.first { it.word == "飲む" }.kind)

        val vocab = ReaderStudySpans.pageVocabulary(
            paragraphs = listOf(paragraph),
            spansByParagraph = listOf(spans),
            states = states,
            limit = 50,
        )
        assertEquals(listOf("私", "は", "食べる", "そして", "飲む"), vocab.map { it.word })
        assertEquals(KnowledgeStatus.KNOWN, vocab.first { it.word == "私" }.status)
        assertEquals(KnowledgeStatus.NEW, vocab.first { it.word == "は" }.status)
        assertEquals("たべる", vocab.first { it.word == "食べる" }.reading)
        assertEquals(KnowledgeStatus.NEW, ReaderStudySpans.statusFor(states, "は"))
        assertEquals(KnowledgeStatus.KNOWN, ReaderStudySpans.statusFor(states, " 私 "))
    }

    @Test
    fun renderedHighlightSpansFollowFuriganaOffsets() {
        val paragraph = "私は食べる。"
        val tokens = listOf(
            TokenSpan("私", "私", "わたし"),
            TokenSpan("は", "は", "は"),
            TokenSpan("食べる", "食べる", "たべる"),
        )
        val spans = ReaderTokenizer.spansFor(paragraph, tokens)
        val rendered = ReaderFurigana.render(paragraph, spans, showReadings = true)
        val states = mapOf(
            "私" to KnowledgeStatus.KNOWN,
            "食べる" to KnowledgeStatus.LEARNING,
            "は" to KnowledgeStatus.IGNORED,
        )
        val highlights = ReaderStudySpans.highlightSpans(rendered.text, rendered.spans, states)
        assertEquals(3, highlights.size)
        val known = highlights.first { it.kind == ReaderStudyText.HighlightKind.KNOWN }
        assertEquals("私", rendered.text.substring(known.start, known.end))
        val learning = highlights.first { it.kind == ReaderStudyText.HighlightKind.LEARNING }
        assertEquals("食べる", rendered.text.substring(learning.start, learning.end))
        val ignored = highlights.first { it.kind == ReaderStudyText.HighlightKind.IGNORED }
        assertEquals("は", rendered.text.substring(ignored.start, ignored.end))
    }

    // ------------------------------------------------------------ settings persistence

    @Test
    fun studyAndAudioSettingsDefaultAndRoundTrip() {
        val defaults = ReaderSettings()
        assertFalse(defaults.sentenceModeEnabled)
        assertTrue(defaults.sentenceTranslationVisible)
        assertTrue(defaults.wordColorsEnabled)
        assertEquals(1.0f, defaults.ttsSpeed, 0.0001f)
        assertTrue(defaults.ttsFullMode)
        val defaultDecoded = ReaderSettingsCodec.decode(null)
        assertFalse(defaultDecoded.sentenceModeEnabled)
        assertEquals(1.0f, defaultDecoded.ttsSpeed, 0.0001f)

        val custom = ReaderSettings(
            sentenceModeEnabled = true,
            sentenceTranslationVisible = false,
            wordColorsEnabled = false,
            ttsSpeed = 1.5f,
            ttsFullMode = false,
        )
        val encoded = ReaderSettingsCodec.encode(custom)
        val decoded = ReaderSettingsCodec.decode(encoded)
        assertTrue(decoded.sentenceModeEnabled)
        assertFalse(decoded.sentenceTranslationVisible)
        assertFalse(decoded.wordColorsEnabled)
        assertEquals(1.5f, decoded.ttsSpeed, 0.0001f)
        assertFalse(decoded.ttsFullMode)

        val clamped = ReaderSettingsCodec.decode("v=1;tts_speed=99;sentence=1")
        assertEquals(2.0f, clamped.ttsSpeed, 0.0001f)
        assertTrue(clamped.sentenceModeEnabled)
    }
}
