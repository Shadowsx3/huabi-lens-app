package com.huabi.lens.ui.reading

import com.huabi.lens.OneShotOverlayData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which exit control left the reading mode. */
enum class OcrReadingExit { BACK, CLOSE }

/** UI state of [OcrLineReadingScreen]. */
data class OcrLineReadingUiState(
    val loading: Boolean = false,
    val document: OcrReadingDocument? = null,
    /** Non-null when building the document failed. */
    val errorMessage: String? = null,
    val showTranslations: Boolean = true,
    val showReadings: Boolean = true,
    /** [OcrReadingWordTap.key] of the tapped word, if any. */
    val selectedWordKey: String? = null,
    val closed: Boolean = false,
) {
    val isEmpty: Boolean
        get() = !loading && errorMessage == null && (document == null || document.isEmpty)

    val hasTranslations: Boolean get() = document?.hasTranslations == true
    val hasReadings: Boolean get() = document?.hasReadings == true
}

/**
 * State holder for the line-by-line OCR reading mode. It converts a capture to
 * an [OcrReadingDocument] on a coroutine, tracks translation/reading toggles
 * and word selection, and forwards tap/exit events to host callbacks.
 *
 * The class has no Android or Compose dependencies, so tests drive it with a
 * plain coroutine scope and a fake [OcrLineAnalyzer].
 */
class OcrLineReadingController(
    private val analyzer: OcrLineAnalyzer = OcrLineReadingAnalyzer.NONE,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val onWordTap: (OcrReadingWordTap) -> Unit = {},
    private val onExit: (OcrReadingExit) -> Unit = {},
) {
    private val _state = MutableStateFlow(OcrLineReadingUiState())
    val state: StateFlow<OcrLineReadingUiState> = _state.asStateFlow()

    private var job: Job? = null
    private var lastData: OneShotOverlayData? = null
    private var lastIncludeTranslations: Boolean = true

    /** Starts converting [data] (and any later reload) off the caller. */
    fun load(data: OneShotOverlayData?, includeTranslations: Boolean = true) {
        lastData = data
        lastIncludeTranslations = includeTranslations
        job?.cancel()
        _state.update { it.copy(loading = true, errorMessage = null, closed = false) }
        job = scope.launch { loadInternal(data, includeTranslations) }
    }

    /** Reloads the last capture (the retry action after an error). */
    fun retry() = load(lastData, lastIncludeTranslations)

    /** Suspend variant for callers already in a coroutine (and for tests). */
    suspend fun loadNow(data: OneShotOverlayData?, includeTranslations: Boolean = true) {
        lastData = data
        lastIncludeTranslations = includeTranslations
        _state.update { it.copy(loading = true, errorMessage = null, closed = false) }
        loadInternal(data, includeTranslations)
    }

    private suspend fun loadInternal(data: OneShotOverlayData?, includeTranslations: Boolean) {
        try {
            val document = OcrLineReadingBuilder.buildFromCapture(data, analyzer, includeTranslations)
            _state.update { current ->
                current.copy(
                    loading = false,
                    document = document,
                    errorMessage = null,
                    selectedWordKey = current.selectedWordKey?.takeIf { key ->
                        document.lines.any { line -> line.words.indices.any { "${line.id}:w$it" == key } }
                    },
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _state.update {
                it.copy(loading = false, errorMessage = e.message.orEmpty())
            }
        }
    }

    /** Records the tapped word and forwards the tap to the host. */
    fun onWordTapped(tap: OcrReadingWordTap) {
        _state.update { it.copy(selectedWordKey = tap.key) }
        onWordTap(tap)
    }

    fun clearSelection() {
        _state.update { it.copy(selectedWordKey = null) }
    }

    /** Toggles the translation lines when the document has any. */
    fun toggleTranslations() {
        _state.update { current ->
            if (current.hasTranslations) current.copy(showTranslations = !current.showTranslations) else current
        }
    }

    /** Toggles furigana / pinyin hints when any word has a reading. */
    fun toggleReadings() {
        _state.update { current ->
            if (current.hasReadings) current.copy(showReadings = !current.showReadings) else current
        }
    }

    /** The top bar's back action. */
    fun back() = exit(OcrReadingExit.BACK)

    /** The explicit Close button. */
    fun close() = exit(OcrReadingExit.CLOSE)

    private fun exit(reason: OcrReadingExit) {
        _state.update { it.copy(closed = true) }
        onExit(reason)
    }

    /** Cancels an in-flight conversion (the host screen is going away). */
    fun cancel() {
        job?.cancel()
    }
}
