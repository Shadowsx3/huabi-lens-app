package com.huabi.lens.ui.reader

import com.huabi.lens.Prefs

import com.huabi.lens.ui.ankiOneTapSendScope
import com.huabi.lens.ui.isAnkiAvailable
import com.huabi.lens.ui.sendLookupWordToAnki

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.reader.study.KnowledgeStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Hoisted transient-overlay state for the text reader (word lookup card,
 * long-press sentence card). Owned by [ReaderDocumentScreen] when it hosts
 * the overlays so the cards paint above the top/bottom chrome instead of
 * being buried under it; a standalone [ReaderTextBody] falls back to a
 * local instance and draws them itself.
 */
@Stable
class ReaderTextOverlayState {
    var lookupState: ReaderLookupUiState by mutableStateOf(ReaderLookupUiState.Idle)
    var sentence: ReaderSentenceUiState? by mutableStateOf(null)
    internal var lookupJob: Job? = null
    internal var sentenceJob: Job? = null
    /** Replaces the open lookup card's sentence and retranslates it. */
    internal var sentenceEditHandler: ((String) -> Unit)? = null

    fun closeLookup() {
        lookupJob?.cancel()
        lookupJob = null
        lookupState = ReaderLookupUiState.Idle
    }

    fun closeSentence() {
        sentenceJob?.cancel()
        sentenceJob = null
        sentence = null
    }
}

/**
 * Hoisted transient-overlay state for the image reader: the "look up on
 * page" chip, OCR text-layer progress indicator, OCR notice/card and the
 * shared word lookup card. The image body mutates it; the document host
 * renders it after the chrome layer.
 */
@Stable
class ReaderImageOverlayState {
    var pageReady: Boolean by mutableStateOf(false)
    /** Latest look-up action from the body; read on click, not observed. */
    internal var lookupPageHandler: (() -> Unit)? = null
    var ocrRunning: Boolean by mutableStateOf(false)
    /** Whether the yellow OCR word boxes are painted over the page. Tapping
     *  still looks up recognized words when the boxes are hidden. */
    var ocrBoxesVisible: Boolean by mutableStateOf(true)
    /** True when the visible page has recognized OCR boxes to toggle. */
    var ocrBoxesAvailable: Boolean by mutableStateOf(false)
    var ocrNotice: String? by mutableStateOf(null)
    var ocrText: String? by mutableStateOf(null)
    var ocrParagraphs: List<String> by mutableStateOf(emptyList())
    var ocrSpans: List<List<ReaderWordSpan>> by mutableStateOf(emptyList())
    var ocrAwaiting: Boolean by mutableStateOf(false)
    var activeOcrWord: ReaderOcrWordBox? by mutableStateOf(null)
    var lookupState: ReaderLookupUiState by mutableStateOf(ReaderLookupUiState.Idle)
    internal var lookupJob: Job? = null
    internal var ocrWordTap: ((ReaderWordSpan, String?, String?) -> Unit)? = null
    /** Replaces the open lookup card's sentence and retranslates it. */
    internal var sentenceEditHandler: ((String) -> Unit)? = null

    fun closeLookup() {
        lookupJob?.cancel()
        lookupJob = null
        lookupState = ReaderLookupUiState.Idle
        activeOcrWord = null
    }

    fun closeOcr() {
        ocrText = null
        ocrParagraphs = emptyList()
        ocrSpans = emptyList()
    }
}

/**
 * Shared word-lookup card for both readers: resolves the saved state and
 * maps the model's word/reading onto the save and knowledge-status actions.
 * Rendered in the hoisted overlay layer, above chrome.
 */
@Composable
internal fun ReaderLookupOverlay(
    state: ReaderLookupUiState,
    wordStates: Map<String, KnowledgeStatus>,
    onSetWordStatus: (String, String?, KnowledgeStatus) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    sourceLangId: SourceLangId? = null,
    onEditSentence: ((String) -> Unit)? = null,
    preferSentenceTab: Boolean = false,
    onSaveWordAudio: ((String) -> Unit)? = null,
    onSaveSentenceAudio: ((String) -> Unit)? = null,
) {
    if (state !is ReaderLookupUiState.Result) {
        if (state is ReaderLookupUiState.Loading) {
            ReaderLookupCard(
                state = state,
                onClose = onClose,
                modifier = modifier,
            )
        }
        return
    }
    val appCtx = LocalContext.current.applicationContext
    val model = state.model
    val cardKey = model.word + "\u0001" + model.reading.orEmpty()
    var savedKey by remember { mutableStateOf<String?>(null) }
    val saved = cardKey == savedKey || ReaderWordSaver.isSaved(appCtx, model)
    val currentStatus = ReaderStudySpans.statusFor(wordStates, model.word)
    val saveWord = onSaveWordAudio
    val saveWordAction: (() -> Unit)? = if (saveWord != null) {
        val action: () -> Unit = { saveWord(model.word) }
        action
    } else {
        null
    }
    val sentenceText = model.sentence
    val saveSentence = onSaveSentenceAudio
    val saveSentenceAction: (() -> Unit)? = if (saveSentence != null && !sentenceText.isNullOrBlank()) {
        val action: () -> Unit = { saveSentence(sentenceText) }
        action
    } else {
        null
    }
    ReaderLookupCard(
        state = state,
        onClose = onClose,
        saved = saved,
        onSave = {
            ReaderWordSaver.save(appCtx, model, sourceLangId)
            savedKey = cardKey
            // Saving a new word promotes it to Learning in storage; reflect
            // that immediately in the open card and on the page.
            if (currentStatus == KnowledgeStatus.NEW) {
                onSetWordStatus(model.word, model.reading, KnowledgeStatus.LEARNING)
            }
        },
        wordStatus = currentStatus,
        onSetStatus = { status ->
            // Keep the sentence this word was looked up in, so the Word log
            // and lookup history can show it even when the learner grades
            // from the chips without pressing Save first.
            val sentence = model.sentence.orEmpty().trim()
            if (sentence.isNotEmpty()) {
                runCatching {
                    val effective = ReaderBookLanguage.lookupLanguageFor(
                        text = model.word,
                        bookLanguage = sourceLangId,
                        appFallback = Prefs(appCtx).sourceLangId,
                    )
                    com.huabi.lens.reader.study.ReaderLookupLog.record(
                        ctx = appCtx,
                        word = model.word,
                        reading = model.reading.orEmpty(),
                        context = sentence.take(200),
                        lang = com.huabi.lens.sluka.SlukaStore.langFor(effective),
                    )
                }
            }
            onSetWordStatus(model.word, model.reading, status)
        },
        onAddToAnki = if (isAnkiAvailable(appCtx)) {
            {
                val sentence = model.sentence
                val translation = model.sentenceTranslation
                val fallback = model.senses.joinToString("\n") { it.definition }
                val effectiveSource = sourceLangId ?: Prefs(appCtx).sourceLangId
                ankiOneTapSendScope.launch {
                    sendLookupWordToAnki(
                        ctx = appCtx,
                        word = model.word,
                        reading = model.reading.orEmpty(),
                        sourceLangId = effectiveSource,
                        sentence = sentence,
                        sentenceTranslation = translation,
                        fallbackDefinition = fallback,
                    )
                }
            }
        } else null,
        onEditSentence = onEditSentence,
        preferSentenceTab = preferSentenceTab,
        onSaveWordAudio = saveWordAction,
        onSaveSentenceAudio = saveSentenceAction,
        modifier = modifier,
    )
}

/**
 * Transient overlays for the text reader, drawn in a BoxScope layer that sits
 * above the chrome. Cards bottom-align inside the layer, which the host pads
 * clear of the top/bottom chrome while it is visible.
 */
@Composable
internal fun BoxScope.ReaderTextOverlays(
    overlay: ReaderTextOverlayState,
    wordStates: Map<String, KnowledgeStatus>,
    onSetWordStatus: (String, String?, KnowledgeStatus) -> Unit,
    sourceLangId: SourceLangId? = null,
    onSaveWordAudio: ((String) -> Unit)? = null,
    onSaveSentenceAudio: ((String) -> Unit)? = null,
) {
    ReaderLookupOverlay(
        state = overlay.lookupState,
        wordStates = wordStates,
        onSetWordStatus = onSetWordStatus,
        onClose = { overlay.closeLookup() },
        modifier = Modifier
            .fillMaxWidth()
            .align(Alignment.BottomCenter)
            .padding(8.dp),
        sourceLangId = sourceLangId,
        onEditSentence = overlay.sentenceEditHandler,
        preferSentenceTab = false,
        onSaveWordAudio = onSaveWordAudio,
        onSaveSentenceAudio = onSaveSentenceAudio,
    )
    overlay.sentence?.let { sentence ->
        val sourceText = when (sentence) {
            is ReaderSentenceUiState.Loading -> sentence.source
            is ReaderSentenceUiState.Done -> sentence.source
            is ReaderSentenceUiState.Notice -> sentence.source
        }
        val saveSentenceAudio = onSaveSentenceAudio
        val saveAudioAction: (() -> Unit)? = if (saveSentenceAudio != null) {
            val action: () -> Unit = { saveSentenceAudio(sourceText) }
            action
        } else {
            null
        }
        ReaderSentenceCard(
            state = sentence,
            onClose = { overlay.closeSentence() },
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(8.dp),
            onSaveAudio = saveAudioAction,
        )
    }
}
