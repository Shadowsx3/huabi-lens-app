package com.huabi.lens.ui.reader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One sentence queued for read-aloud playback. */
data class ReaderAudioSegment(
    val pageIndex: Int,
    val sentenceIndex: Int,
    val text: String,
)

/** Loads the sentences of one page for audio playback; null when no text. */
fun interface ReaderAudioPageProvider {
    suspend fun segmentsFor(pageIndex: Int): List<ReaderAudioSegment>?
}

sealed interface ReaderTtsOutcome {
    data object Spoken : ReaderTtsOutcome
    data object Unavailable : ReaderTtsOutcome
    data object LanguageUnsupported : ReaderTtsOutcome
    data object Silent : ReaderTtsOutcome
    data object FocusDenied : ReaderTtsOutcome
    /** Audio focus was taken away mid-sentence (a call, another player):
     *  the reading pauses at this sentence so it can be resumed. */
    data object FocusLost : ReaderTtsOutcome
    data object Error : ReaderTtsOutcome
}

/**
 * Platform TTS seam. [onRange] receives the character range currently being
 * spoken relative to [text] (API 26+ onRangeStart). Speakers that cannot
 * report ranges simply never call it; the sentence highlight still follows.
 */
interface ReaderTtsSpeaker {
    suspend fun speak(
        text: String,
        langCode: String,
        rate: Float,
        onRange: (IntRange) -> Unit,
    ): ReaderTtsOutcome

    fun stop()
    fun release()
}

enum class ReaderTtsStatus { IDLE, PLAYING, PAUSED }

enum class ReaderTtsNotice { NO_ENGINE, LANGUAGE_UNSUPPORTED, SILENT, NO_TEXT, FOCUS_BUSY, ERROR }

data class ReaderTtsState(
    val status: ReaderTtsStatus = ReaderTtsStatus.IDLE,
    val pageIndex: Int = 0,
    val sentenceIndex: Int = 0,
    val speed: Float = 1.0f,
    val mode: ReaderAudioMode = ReaderAudioMode.FULL,
)

sealed interface ReaderTtsEvent {
    data class State(val state: ReaderTtsState) : ReaderTtsEvent
    data class Segment(val segment: ReaderAudioSegment) : ReaderTtsEvent
    data class Range(
        val segment: ReaderAudioSegment,
        val start: Int,
        val end: Int,
    ) : ReaderTtsEvent
    data class Notice(val notice: ReaderTtsNotice) : ReaderTtsEvent
}

/** Pure karaoke range helpers (Sluka-style current word + sentence sync). */
object ReaderKaraoke {
    fun normalizeRange(textLength: Int, start: Int, end: Int): IntRange? {
        if (textLength <= 0) return null
        val s = start.coerceIn(0, textLength)
        val e = end.coerceIn(0, textLength)
        if (e <= s) return null
        return s until e
    }

    fun wordAt(spans: List<ReaderWordSpan>, range: IntRange?): ReaderWordSpan? {
        if (range == null || spans.isEmpty()) return null
        val start = range.first
        val endExclusive = range.last + 1
        return spans.firstOrNull { it.start < endExclusive && it.endExclusive > start }
            ?: spans.firstOrNull { it.start >= start }
    }

    data class Hit(val sentenceIndex: Int, val localRange: IntRange, val text: String)

    /** Resolve an utterance range inside [sentences] (current sentence first). */
    fun mapRange(
        sentences: List<ReaderAudioSegment>,
        currentSentenceIndex: Int,
        start: Int,
        end: Int,
    ): Hit? {
        if (sentences.isEmpty()) return null
        val current = sentences.firstOrNull { it.sentenceIndex == currentSentenceIndex } ?: return null
        val range = normalizeRange(current.text.length, start, end) ?: return null
        return Hit(current.sentenceIndex, range, current.text.substring(range.first, range.last + 1))
    }

    /** Resolve a concatenated-page character offset to sentence + local range. */
    fun mapPageOffset(sentences: List<ReaderAudioSegment>, pageOffset: Int, length: Int = 1): Hit? {
        var cursor = 0
        for (segment in sentences) {
            val end = cursor + segment.text.length
            if (pageOffset in cursor until end) {
                val localStart = pageOffset - cursor
                val local = normalizeRange(segment.text.length, localStart, localStart + length.coerceAtLeast(1)) ?: return null
                return Hit(segment.sentenceIndex, local, segment.text.substring(local.first, local.last + 1))
            }
            cursor = end
        }
        return null
    }
}

/**
 * Sentence-by-sentence on-device read-aloud controller. The coroutine loop
 * speaks each sentence and advances to the next (and to following pages in
 * FULL mode). Pause stops the engine and remembers the current sentence;
 * resume restarts that sentence. Speed changes apply to the next utterance.
 */
class ReaderTtsController(
    private val speaker: ReaderTtsSpeaker,
    private val scope: CoroutineScope,
    private val provider: ReaderAudioPageProvider,
    private val totalPages: Int,
    private val langCode: String,
    private val onEvent: (ReaderTtsEvent) -> Unit,
    /**
     * Whether FULL mode may skip empty pages looking for text. Text books
     * usually can (a title/cover page may be blank); PDF/CBZ/image books
     * must not: asking for every page's text would render/extract every page
     * just to discover there is nothing to read. For image books the provider
     * serves already-OCR'd pages only and the first empty page stops with
     * NO_TEXT.
     */
    private val allowEmptyPageSkip: Boolean = true,
) {
    var state: ReaderTtsState = ReaderTtsState()
        private set

    private var job: Job? = null
    private var speed: Float = 1.0f
    private var generation: Int = 0

    fun playFrom(pageIndex: Int, sentenceIndex: Int, mode: ReaderAudioMode, speed: Float) {
        job?.cancel()
        speaker.stop()
        val myGeneration = ++generation
        this.speed = ReaderAudioSpeeds.clamp(speed)
        val startPage = pageIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
        state = state.copy(
            status = ReaderTtsStatus.PLAYING,
            pageIndex = startPage,
            sentenceIndex = sentenceIndex.coerceAtLeast(0),
            speed = this.speed,
            mode = mode,
        )
        emitState()
        val launched = scope.launch {
            var page = startPage
            var sentence = sentenceIndex.coerceAtLeast(0)
            var spokeAny = false
            try {
                while (isActive && totalPages > 0) {
                    ensureActive()
                    val segments = provider.segmentsFor(page)
                    if (segments.isNullOrEmpty()) {
                        if (mode == ReaderAudioMode.FULL && allowEmptyPageSkip && page + 1 < totalPages) {
                            page++
                            sentence = 0
                            continue
                        }
                        // No text on this page: report it both on the first
                        // page and when full-book audio reaches an image page
                        // whose OCR text is not available yet.
                        if (!spokeAny || mode == ReaderAudioMode.FULL) {
                            emitNotice(ReaderTtsNotice.NO_TEXT)
                        }
                        break
                    }
                    if (sentence >= segments.size) {
                        if (mode == ReaderAudioMode.FULL && page + 1 < totalPages) {
                            page++
                            sentence = 0
                            continue
                        }
                        break
                    }
                    val segment = segments[sentence.coerceAtLeast(0)]
                    state = state.copy(
                        status = ReaderTtsStatus.PLAYING,
                        pageIndex = page,
                        sentenceIndex = segment.sentenceIndex,
                        speed = this@ReaderTtsController.speed,
                        mode = mode,
                    )
                    onEvent(ReaderTtsEvent.Segment(segment))
                    emitState()
                    val outcome = try {
                        speaker.speak(segment.text, langCode, this@ReaderTtsController.speed) { range ->
                            onEvent(ReaderTtsEvent.Range(segment, range.first, range.last + 1))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        ReaderTtsOutcome.Error
                    }
                    if (!isActive) break
                    when (outcome) {
                        ReaderTtsOutcome.Spoken -> {
                            spokeAny = true
                            if (mode == ReaderAudioMode.SENTENCE) break
                            sentence = segment.sentenceIndex + 1
                            if (sentence >= segments.size) {
                                if (page + 1 < totalPages) {
                                    page++
                                    sentence = 0
                                } else {
                                    break
                                }
                            }
                        }
                        ReaderTtsOutcome.Unavailable -> {
                            emitNotice(ReaderTtsNotice.NO_ENGINE)
                            break
                        }
                        ReaderTtsOutcome.LanguageUnsupported -> {
                            emitNotice(ReaderTtsNotice.LANGUAGE_UNSUPPORTED)
                            break
                        }
                        ReaderTtsOutcome.Silent -> {
                            emitNotice(ReaderTtsNotice.SILENT)
                            break
                        }
                        ReaderTtsOutcome.FocusDenied -> {
                            emitNotice(ReaderTtsNotice.FOCUS_BUSY)
                            break
                        }
                        ReaderTtsOutcome.FocusLost -> {
                            state = state.copy(status = ReaderTtsStatus.PAUSED)
                            emitState()
                            break
                        }
                        ReaderTtsOutcome.Error -> {
                            emitNotice(ReaderTtsNotice.ERROR)
                            break
                        }
                    }
                }
            } finally {
                if (myGeneration == generation && state.status == ReaderTtsStatus.PLAYING) {
                    state = state.copy(status = ReaderTtsStatus.IDLE)
                    emitState()
                }
            }
        }
        job = launched
    }

    fun pause() {
        if (state.status != ReaderTtsStatus.PLAYING) return
        generation++
        val paused = state.copy(status = ReaderTtsStatus.PAUSED)
        job?.cancel()
        job = null
        speaker.stop()
        state = paused
        emitState()
    }

    fun resume() {
        val current = state
        if (current.status != ReaderTtsStatus.PAUSED) return
        playFrom(current.pageIndex, current.sentenceIndex, current.mode, speed)
    }

    fun stop() {
        generation++
        job?.cancel()
        job = null
        speaker.stop()
        if (state.status != ReaderTtsStatus.IDLE) {
            state = state.copy(status = ReaderTtsStatus.IDLE)
            emitState()
        }
    }

    fun updateSpeed(newSpeed: Float) {
        speed = ReaderAudioSpeeds.clamp(newSpeed)
        state = state.copy(speed = speed)
        emitState()
    }

    fun dispose() {
        generation++
        job?.cancel()
        job = null
        runCatching { speaker.stop() }
        runCatching { speaker.release() }
        state = state.copy(status = ReaderTtsStatus.IDLE)
    }

    private fun emitState() {
        onEvent(ReaderTtsEvent.State(state))
    }

    private fun emitNotice(notice: ReaderTtsNotice) {
        onEvent(ReaderTtsEvent.Notice(notice))
    }
}
