package com.huabi.lens.ui.reader

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.reader.BookDocument
import com.huabi.lens.reader.BookFormat
import com.huabi.lens.reader.BookPage
import com.huabi.lens.reader.ReaderLibrary
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.ReaderLookupLog
import com.huabi.lens.reader.study.ReaderMarksStore
import com.huabi.lens.reader.study.ReaderStudyBridge
import com.huabi.lens.reader.study.WordKnowledgeStore
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroWallpaper
import com.huabi.lens.ui.retro.WindowControls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private sealed interface ReaderDocState {
    data object Loading : ReaderDocState
    data object Error : ReaderDocState
    data class Ready(val document: BookDocument) : ReaderDocState
}

/**
 * Loads a book through [ReaderLibrary.open] and hosts the distraction-free
 * paged reading experience. The document is closed when the screen leaves
 * composition; progress saves are debounced and also flushed on stop/dispose.
 */
@Composable
fun ReaderDocumentScreen(
    bookId: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    ocrHook: ReaderPageOcrHook = OcrManagerReaderOcrHook,
    sentenceHook: ReaderSentenceTranslationHook = OfflineReaderSentenceTranslationHook,
    ocrTextEngine: ReaderOcrTextEngine = OcrManagerTextEngine,
) {
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val retro = LocalRetroStyle.current
    var state by remember(bookId) { mutableStateOf<ReaderDocState>(ReaderDocState.Loading) }
    var attempt by remember(bookId) { mutableIntStateOf(0) }

    LaunchedEffect(bookId, attempt) {
        state = ReaderDocState.Loading
        val opened = try {
            withContext(Dispatchers.IO) { ReaderLibrary.open(appCtx, bookId) }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
        val doc = opened.getOrNull()
        state = if (doc != null) ReaderDocState.Ready(doc) else ReaderDocState.Error
    }

    when (val current = state) {
        ReaderDocState.Loading -> ReaderMessageScreen(
            titleBarColor = retro.titleTeal,
            message = stringResource(R.string.reader_loading),
            onBack = onBack,
            modifier = modifier,
        )
        ReaderDocState.Error -> ReaderMessageScreen(
            titleBarColor = retro.titleTeal,
            message = stringResource(R.string.reader_open_failed),
            onBack = onBack,
            onRetry = { attempt++ },
            modifier = modifier,
        )
        is ReaderDocState.Ready -> {
            val doc = current.document
            DisposableEffect(doc) {
                onDispose { runCatching { doc.close() } }
            }
            ReaderDocContent(
                document = doc,
                onBack = onBack,
                ocrHook = ocrHook,
                sentenceHook = sentenceHook,
                ocrTextEngine = ocrTextEngine,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun ReaderDocContent(
    document: BookDocument,
    onBack: () -> Unit,
    ocrHook: ReaderPageOcrHook,
    sentenceHook: ReaderSentenceTranslationHook,
    ocrTextEngine: ReaderOcrTextEngine,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val retro = LocalRetroStyle.current
    val meta = document.meta
    val bookId = meta.id
    val prefs = remember(appCtx) { ReaderPrefs(appCtx) }
    val total = remember(document) {
        if (document.pageCount > 0) document.pageCount else meta.pageCount
    }
    val kind = remember(meta.format) { ReaderNav.contentKindFor(meta.format) }
    val isPdf = remember(meta.format) { meta.format == BookFormat.PDF }
    // total is needed to tell a single imported picture (OCR off by default,
    // it is rarely a manga page) from an image folder/archive book.
    val isMangaBook = remember(meta.format, total) {
        ReaderSettingsDefaults.isMangaLike(meta.format, total)
    }
    val defaultPaper = if (retro.dark) ReaderPaper.DIM else ReaderPaper.PAPER
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val isWide = remember(configuration.screenWidthDp, configuration.screenHeightDp) {
        ReaderNav.isWideForSpread(configuration.screenWidthDp, configuration.screenHeightDp)
    }
    val screenWidthPx = (configuration.screenWidthDp * density.density).toInt()
    val screenHeightPx = (configuration.screenHeightDp * density.density).toInt()
    val memoryProfile = remember(appCtx, screenWidthPx, screenHeightPx) {
        ReaderMemory.androidProfile(appCtx, screenWidthPx, screenHeightPx)
    }
    val spreadAllowed = memoryProfile.spreadAllowed

    val savedPosition = remember(bookId) { prefs.loadPosition(bookId) }
    var settings by remember(bookId) {
        val stored = prefs.loadForBook(bookId, defaultPaper)
        mutableStateOf(
            ReaderSettingsDefaults.forBook(
                stored = stored,
                global = prefs.loadGlobal(defaultPaper),
                isMangaBook = isMangaBook,
            ),
        )
    }
    var page by remember(bookId, total) {
        mutableIntStateOf(
            ReaderNav.clampPage(
                savedPosition?.page ?: meta.lastPage,
                total,
            ),
        )
    }
    val restoredFraction = remember(bookId) {
        val saved = savedPosition
        if (saved != null && saved.layout == ReaderPdfLayout.SCROLL) {
            saved.fraction.coerceIn(0f, 1f)
        } else {
            0f
        }
    }
    // Live exact position shared with the long-scroll PDF body. Stored
    // outside Compose state so per-frame scrolling does not recompose the
    // whole reader, while on-stop/dispose always persist the newest value.
    val livePosition = remember(bookId) { ReaderLivePosition(page, restoredFraction) }
    var scrollOpenFraction by remember(bookId) { mutableFloatStateOf(restoredFraction) }
    var pdfScrollRequestPage by remember(bookId) { mutableIntStateOf(-1) }
    var pdfScrollRequestId by remember(bookId) { mutableIntStateOf(0) }
    var bookmarks by remember(bookId) {
        mutableStateOf(
            prefs.bookmarks(bookId) + runCatching {
                ReaderMarksStore.listBookmarks(appCtx, bookId).map { it.page }.toSet()
            }.getOrDefault(emptySet()),
        )
    }
    var showSettings by remember(bookId) { mutableStateOf(false) }
    var showJump by remember(bookId) { mutableStateOf(false) }
    var showVocab by remember(bookId) { mutableStateOf(false) }
    var showInsights by remember(bookId) { mutableStateOf(false) }
    // First-run reading tips: shown once after the first book opens and
    // re-openable from Display ("Reading tips") at any time.
    var showTips by remember(bookId) { mutableStateOf(!prefs.tipsSeen()) }
    val dismissTips: () -> Unit = {
        showTips = false
        runCatching { prefs.markTipsSeen() }
    }
    var pendingSentenceText by remember(bookId) { mutableStateOf<String?>(null) }
    var chromeVisible by remember(bookId) { mutableStateOf(true) }
    // Transient reader cards/chips are hoisted here so the overlay layer in
    // this screen can paint them ABOVE the top/bottom chrome (and hit-test
    // them there) instead of burying them under it inside the body.
    val textOverlays = remember(bookId) { ReaderTextOverlayState() }
    val imageOverlays = remember(bookId) { ReaderImageOverlayState() }

    val chapters = remember(document) { runCatching { document.chapters }.getOrDefault(emptyList()) }
    val targetLang = remember(appCtx) {
        runCatching { Prefs(appCtx).targetLang }.getOrDefault("en")
    }
    val view = LocalView.current

    val updateSettings: (ReaderSettings) -> Unit = { updated ->
        val layoutChanged = updated.pdfLayout != settings.pdfLayout
        settings = updated
        prefs.saveForBook(bookId, updated)
        // OCR is a per-book choice for manga, image folders and single
        // pictures (manga starts on, a single picture starts off); only a PDF
        // passes its OCR choice into the global default.
        val globalOcr = if (isPdf) {
            updated.ocrTextLayerEnabled
        } else {
            prefs.loadGlobal(defaultPaper).ocrTextLayerEnabled
        }
        // The per-book language override belongs to this book only; keeping it
        // out of the global snapshot leaves Auto books on app-wide fallback.
        prefs.saveGlobal(updated.copy(ocrTextLayerEnabled = globalOcr, bookLanguage = null))
        if (layoutChanged) {
            // The scroll body is created fresh on switch; never replay an old
            // programmatic page request against the new list state.
            pdfScrollRequestPage = -1
            pdfScrollRequestId = 0
            if (updated.pdfLayout == ReaderPdfLayout.SCROLL) {
                val stored = prefs.loadPosition(bookId)
                val fraction = if (stored != null && stored.layout == ReaderPdfLayout.SCROLL && stored.page == page) {
                    stored.fraction
                } else {
                    0f
                }
                scrollOpenFraction = fraction
                livePosition.page = page
                livePosition.fraction = fraction
            } else {
                livePosition.page = page
                livePosition.fraction = 0f
                prefs.savePosition(bookId, page, 0f, ReaderPdfLayout.PAGED)
            }
        }
    }
    val isPdfScroll = isPdf && settings.pdfLayout == ReaderPdfLayout.SCROLL

    // Every explicit navigation routes through here: page mode saves the new
    // position immediately (so a quick close/reopen resumes there), while PDF
    // long-scroll mode asks the list to jump to the target page.
    val navigateToPage: (Int) -> Unit = { requested ->
        val target = ReaderNav.clampPage(requested, total)
        livePosition.page = target
        livePosition.fraction = 0f
        if (isPdfScroll) {
            pdfScrollRequestPage = target
            pdfScrollRequestId++
        }
        prefs.savePosition(bookId, target, 0f, settings.pdfLayout)
        page = target
    }

    val scope = rememberCoroutineScope()
    val sourceLangId = remember(meta.language, bookId, settings.bookLanguage) {
        val fallback = runCatching { Prefs(appCtx).sourceLangId }.getOrDefault(SourceLangId.JA)
        ReaderBookLanguage.resolve(settings.bookLanguage, meta.language, fallback)
    }
    val sourceLangCode = sourceLangId.code
    val languageIndicator = ReaderBookLanguage.indicatorLabel(sourceLangId)
    val latestSourceLangCode by rememberUpdatedState(sourceLangCode)
    val appFallbackLang = remember(appCtx) {
        runCatching { Prefs(appCtx).sourceLangId }.getOrDefault(SourceLangId.JA)
    }
    // Sentence/word speech may come from another script inside the book (for
    // example Thai OCR text in an English-metadata manga), so route the voice
    // through the same script-aware lookup language resolution.
    val speechLangFor: (String) -> SourceLangId = { text ->
        ReaderBookLanguage.lookupLanguageFor(text, sourceLangId, appFallbackLang)
    }
    var savingPageImage by remember(bookId) { mutableStateOf(false) }
    var savingAudio by remember(bookId) { mutableStateOf(false) }
    val showMediaToast: (Int) -> Unit = { messageRes ->
        Toast.makeText(appCtx, appCtx.getString(messageRes), Toast.LENGTH_SHORT).show()
    }
    val saveCurrentPageImage: () -> Unit = {
        if (!savingPageImage && kind == ReaderContentKind.IMAGE) {
            savingPageImage = true
            val targetPage = page
            scope.launch {
                val outcome = try {
                    MediaSaveSupport.saveDocumentPageImage(
                        context = appCtx,
                        document = document,
                        pageIndex = targetPage,
                        displayPrefix = "huabi-${meta.title}",
                    )
                } finally {
                    savingPageImage = false
                }
                showMediaToast(MediaSaveSupport.imageOutcomeMessage(outcome))
            }
        }
    }
    val saveSpeechAudio: (String, String) -> Unit = { text, prefix ->
        if (!savingAudio && text.isNotBlank()) {
            savingAudio = true
            val lang = speechLangFor(text)
            val speechText = text.trim()
            scope.launch {
                val outcome = try {
                    MediaSaveSupport.saveSpeechAudio(appCtx, speechText, lang, prefix)
                } finally {
                    savingAudio = false
                }
                showMediaToast(MediaSaveSupport.audioOutcomeMessage(outcome))
            }
        }
    }
    var selectedSentence by remember(bookId) { mutableIntStateOf(0) }
    var pendingSentence by remember(bookId) { mutableStateOf<Int?>(null) }
    var pageSentences by remember(bookId) { mutableStateOf<List<ReaderPageSentence>>(emptyList()) }

    // Local word-knowledge states (known / learning / ignored) for colouring
    // and lookup-card grading. Reads/writes go through WordKnowledgeStore.
    var wordStates by remember(bookId) { mutableStateOf<Map<String, KnowledgeStatus>>(emptyMap()) }
    val setWordStatus: (String, String?, KnowledgeStatus) -> Unit = { word, reading, status ->
        val cleanWord = word.trim()
        if (cleanWord.isNotEmpty()) {
            wordStates = wordStates + (cleanWord to status)
            val bookLang = sourceLangId
            scope.launch {
                val wordLang = ReaderBookLanguage.lookupLanguageFor(
                    text = cleanWord,
                    bookLanguage = bookLang,
                    appFallback = Prefs(appCtx).sourceLangId,
                ).code
                val refreshed = withContext(Dispatchers.IO) {
                    runCatching {
                        WordKnowledgeStore.setStatus(appCtx, wordLang, cleanWord, status, reading)
                        ReaderLookupLog.record(appCtx, cleanWord, reading.orEmpty(), lang = wordLang)
                        ReaderStudyBridge.pushToSluka(appCtx, wordLang, listOf(cleanWord))
                    }
                    loadReaderWordStates(appCtx, bookLang.code)
                }
                if (bookLang == sourceLangId) wordStates = refreshed
            }
        }
    }

    // Sentence translation cache (bounded per-book LRU, keyed by language pair
    // and normalized sentence) + hook invocation.
    val translationCache = remember(bookId, sourceLangCode) { ReaderTranslationCache(64) }
    var translationRevision by remember(bookId) { mutableIntStateOf(0) }
    var translatingKey by remember(bookId) { mutableStateOf<ReaderTranslationKey?>(null) }
    var translationNotice by remember(bookId) { mutableStateOf<String?>(null) }
    var translationJob by remember(bookId) { mutableStateOf<Job?>(null) }
    val latestSettings by rememberUpdatedState(settings)

    val imageOcrTexts = remember(bookId) { mutableStateMapOf<Int, String>() }
    val audioSegmentsByPage = remember(bookId) { mutableStateMapOf<Int, List<ReaderAudioSegment>>() }
    val audioProvider = remember(document, total, sourceLangCode, kind) {
        ReaderAudioPageProvider { pageIndex ->
            // PDF / CBZ / image books must never call document.page() here:
            // rendering or extracting every page just to discover there is no
            // text would freeze the reader and exhaust memory. They only read
            // pages OCR/vision has already turned into text.
            if (kind != ReaderContentKind.TEXT) {
                val ocrText = imageOcrTexts[pageIndex]
                if (ocrText.isNullOrBlank()) {
                    null
                } else {
                    val paragraphs = ReaderTextFormatting.splitParagraphs(ocrText)
                    val segments = ReaderSentences.splitPage(paragraphs, sourceLangCode)
                        .map { ReaderAudioSegment(pageIndex, it.index, it.text) }
                    audioSegmentsByPage[pageIndex] = segments
                    segments
                }
            } else {
                val ocrText = imageOcrTexts[pageIndex]
                if (!ocrText.isNullOrBlank()) {
                    val paragraphs = ReaderTextFormatting.splitParagraphs(ocrText)
                    val segments = ReaderSentences.splitPage(paragraphs, sourceLangCode)
                        .map { ReaderAudioSegment(pageIndex, it.index, it.text) }
                    audioSegmentsByPage[pageIndex] = segments
                    segments
                } else {
                    val pageData = withContext(Dispatchers.IO) {
                        runCatching { document.page(pageIndex) }.getOrNull()
                    }
                    when (pageData) {
                        is BookPage.Text -> {
                            val paragraphs = ReaderTextFormatting.withoutRepeatedTitle(
                                ReaderTextFormatting.paragraphsForText(pageData.text, pageData.html),
                                pageData.title,
                            )
                            val segments = ReaderSentences.splitPage(paragraphs, sourceLangCode)
                                .map { ReaderAudioSegment(pageIndex, it.index, it.text) }
                            audioSegmentsByPage[pageIndex] = segments
                            segments
                        }
                        else -> null
                    }
                }
            }
        }
    }

    val ttsSpeaker = remember(appCtx) { ReaderNewsTtsSpeaker(appCtx) }
    var sentenceTapJob by remember(bookId) { mutableStateOf<Job?>(null) }
    var ttsState by remember(bookId) { mutableStateOf(ReaderTtsState()) }
    var ttsNoticeText by remember(bookId) { mutableStateOf<String?>(null) }
    var spokenSegment by remember(bookId) { mutableStateOf<ReaderAudioSegment?>(null) }
    var spokenRange by remember(bookId) { mutableStateOf<IntRange?>(null) }
    val ttsController = remember(bookId, audioProvider, total) {
        ReaderTtsController(
            speaker = ttsSpeaker,
            scope = scope,
            provider = audioProvider,
            totalPages = total,
            langCode = sourceLangCode,
            // Only text books may skip empty pages by rendering the next
            // page; image books read already-OCR'd text and stop on the
            // first empty page.
            allowEmptyPageSkip = kind == ReaderContentKind.TEXT,
            onEvent = { event ->
                when (event) {
                    is ReaderTtsEvent.State -> {
                        ttsState = event.state
                        if (event.state.status == ReaderTtsStatus.IDLE) {
                            spokenSegment = null
                            spokenRange = null
                        }
                    }
                    is ReaderTtsEvent.Segment -> {
                        spokenSegment = event.segment
                        spokenRange = null
                        val segment = event.segment
                        if (segment.pageIndex != page) {
                            if (segment.pageIndex in 0 until total) {
                                pendingSentence = segment.sentenceIndex
                                navigateToPage(segment.pageIndex)
                            }
                        } else {
                            selectedSentence = segment.sentenceIndex
                        }
                    }
                    is ReaderTtsEvent.Range -> {
                        if (spokenSegment == event.segment) {
                            spokenRange = ReaderKaraoke.normalizeRange(event.segment.text.length, event.start, event.end)
                        }
                    }
                    is ReaderTtsEvent.Notice -> {
                        ttsNoticeText = when (event.notice) {
                            ReaderTtsNotice.NO_ENGINE -> ctx.getString(R.string.reader_audio_no_engine)
                            ReaderTtsNotice.LANGUAGE_UNSUPPORTED -> ctx.getString(R.string.reader_audio_language_unsupported)
                            ReaderTtsNotice.SILENT -> ctx.getString(R.string.reader_audio_silent)
                            ReaderTtsNotice.NO_TEXT -> ctx.getString(R.string.reader_audio_no_text)
                            ReaderTtsNotice.FOCUS_BUSY -> ctx.getString(R.string.reader_audio_focus_busy)
                            ReaderTtsNotice.ERROR -> ctx.getString(R.string.reader_audio_error)
                        }
                        chromeVisible = true
                    }
                }
            },
        )
    }
    // Read the tapped word's sentence aloud when the user has "Read sentence
    // on tap" on (default). One sentence only; it highlights through the same
    // spoken sentence state as the full read-aloud controller.
    val readSentenceOnTap: (String) -> Unit = { raw ->
        val enabled = runCatching { Prefs(appCtx).readSentenceOnTap }.getOrDefault(true)
        val text = raw.trim()
        if (enabled && text.isNotEmpty()) {
            if (ttsState.status != ReaderTtsStatus.IDLE) ttsController.stop()
            sentenceTapJob?.cancel()
            ttsSpeaker.stop()
            val idx = pageSentences.indexOfFirst { it.text.trim() == text }
            val segment = if (idx >= 0) ReaderAudioSegment(page, idx, text) else null
            spokenSegment = segment
            spokenRange = null
            val rate = settings.ttsSpeed
            val langCode = sourceLangCode
            sentenceTapJob = scope.launch {
                runCatching {
                    ttsSpeaker.speak(text, langCode, rate) { range ->
                        if (segment != null && spokenSegment == segment) spokenRange = range
                    }
                }
                if (segment != null && spokenSegment == segment) {
                    spokenSegment = null
                    spokenRange = null
                }
            }
        }
    }
    DisposableEffect(ttsController) {
        onDispose {
            sentenceTapJob?.cancel()
            ttsController.dispose()
        }
    }
    // Leaving the reader (home, another app) pauses read-aloud at the
    // sentence on screen instead of talking on with no controls in sight.
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, ttsController) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP &&
                ttsController.state.status == ReaderTtsStatus.PLAYING
            ) {
                ttsController.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Book language changed: cancel in-flight audio, drop old-language
    // translation/OCR caches and close cards that showed the previous script.
    LaunchedEffect(bookId, sourceLangCode) {
        textOverlays.closeLookup()
        textOverlays.closeSentence()
        imageOverlays.closeOcr()
        imageOverlays.closeLookup()
        imageOverlays.ocrRunning = false
        imageOverlays.ocrNotice = null
        imageOcrTexts.clear()
        audioSegmentsByPage.clear()
        translationCache.clear()
        translationRevision++
        translationJob?.cancel()
        translationJob = null
        translatingKey = null
        translationNotice = null
        ttsState = ReaderTtsState()
        ttsNoticeText = null
        spokenSegment = null
        spokenRange = null
    }

    val toggleBookmark: () -> Unit = {
        val marks = runCatching { ReaderMarksStore.listBookmarks(appCtx, bookId) }.getOrDefault(emptyList())
        val current = prefs.bookmarks(bookId) + marks.map { it.page }
        val makeBookmark = page !in current
        if ((page in prefs.bookmarks(bookId)) != makeBookmark) {
            prefs.toggleBookmark(bookId, page)
        }
        runCatching {
            val existing = marks.firstOrNull { it.page == page }
            if (makeBookmark) {
                if (existing == null) {
                    ReaderMarksStore.addBookmark(
                        appCtx, bookId, page,
                        label = ctx.getString(R.string.reader_bookmark_page_label, page + 1),
                    )
                }
            } else if (existing != null) {
                ReaderMarksStore.removeBookmark(appCtx, bookId, existing.id)
            }
        }
        val merged = prefs.bookmarks(bookId) +
            runCatching { ReaderMarksStore.listBookmarks(appCtx, bookId).map { it.page } }.getOrDefault(emptyList())
        bookmarks = merged.toSet()
    }

    // Keep the page's sentences in sync for sentence mode, translation and TTS.
    LaunchedEffect(bookId, page, kind, sourceLangCode) {
        // Never render the previous page's sentences on the new page while
        // the new page's sentences load.
        pageSentences = emptyList()
        pageSentences = if (kind == ReaderContentKind.TEXT) {
            loadReaderPageSentences(document, page, sourceLangCode)
        } else {
            emptyList()
        }
    }
    LaunchedEffect(page) {
        selectedSentence = pendingSentence ?: 0
        pendingSentence = null
        translationJob?.cancel()
        translationJob = null
        translatingKey = null
        translationNotice = null
    }
    LaunchedEffect(pageSentences) {
        val wanted = pendingSentenceText
        if (wanted != null && pageSentences.isNotEmpty()) {
            val found = pageSentences.indexOfFirst { it.text.trim() == wanted.trim() }
            if (found >= 0) selectedSentence = found
            pendingSentenceText = null
        }
        selectedSentence = ReaderSentenceNav.clamp(selectedSentence, pageSentences.size)
    }
    LaunchedEffect(bookId, sourceLangCode) {
        wordStates = withContext(Dispatchers.IO) {
            loadReaderWordStates(appCtx, sourceLangCode)
        }
    }
    LaunchedEffect(ttsState.status) {
        // Audio highlights only make sense while chrome is not hiding the page.
        if (ttsState.status != ReaderTtsStatus.IDLE) chromeVisible = true
    }

    // Keep screen on while reading, restoring the host view's previous flag.
    DisposableEffect(view, settings.keepScreenOn) {
        val previous = view.keepScreenOn
        view.keepScreenOn = settings.keepScreenOn
        onDispose { view.keepScreenOn = previous }
    }

    if (total <= 0) {
        ReaderMessageScreen(
            titleBarColor = retro.titleTeal,
            message = stringResource(R.string.reader_no_pages),
            onBack = onBack,
            modifier = modifier,
        )
        return
    }

    // Debounced progress save on page change, plus flush on stop/leaving.
    val latestPage by rememberUpdatedState(page)
    // Reading-study session: record time and pages moved when the reader leaves.
    val sessionStartedAt = remember(bookId) { System.currentTimeMillis() }
    val sessionStartPage = remember(bookId) { page }
    var furthestPage by remember(bookId) { mutableIntStateOf(page) }
    LaunchedEffect(page) { if (page > furthestPage) furthestPage = page }
    DisposableEffect(bookId) {
        onDispose {
            runCatching {
                val pages = (maxOf(furthestPage, latestPage) - minOf(sessionStartPage, latestPage)).coerceAtLeast(1)
                com.huabi.lens.reader.study.ReadingStatsStore.recordSession(
                    appCtx, bookId, meta.format.name, sessionStartedAt,
                    pagesRead = pages,
                )
            }
        }
    }
    val latestLayout by rememberUpdatedState(settings.pdfLayout)
    val latestPdfScroll by rememberUpdatedState(isPdfScroll)
    LaunchedEffect(bookId, page, settings.pdfLayout) {
        val fraction = if (isPdfScroll) livePosition.fraction else 0f
        prefs.savePosition(bookId, page, fraction, settings.pdfLayout)
        delay(450L)
        ReaderProgressWriter.saveNow(appCtx, bookId, page)
        prefs.savePosition(bookId, page, if (isPdfScroll) livePosition.fraction else 0f, settings.pdfLayout)
    }
    DisposableEffect(bookId, total, appCtx) {
        onDispose {
            val fraction = if (latestPdfScroll) livePosition.fraction else 0f
            ReaderProgressWriter.savePositionAsync(appCtx, bookId, latestPage, fraction, latestLayout)
        }
    }
    DisposableEffect(bookId, appCtx, total) {
        ReaderStopSignal.listener = {
            val fraction = if (latestPdfScroll) livePosition.fraction else 0f
            ReaderProgressWriter.savePositionAsync(appCtx, bookId, latestPage, fraction, latestLayout)
            // The activity went to the background: pause read-aloud instead
            // of continuing to speak (and advance progress) with no reader UI.
            if (ttsController.state.status == ReaderTtsStatus.PLAYING) ttsController.pause()
        }
        onDispose {
            if (ReaderStopSignal.listener != null) ReaderStopSignal.listener = null
        }
    }

    // Auto-hide chrome while reading; any chrome interaction reveals it again.
    // Sentence mode and active audio keep the study controls visible.
    val readingCardOpen =
        (kind == ReaderContentKind.TEXT &&
            (textOverlays.lookupState !is ReaderLookupUiState.Idle || textOverlays.sentence != null)) ||
            (kind == ReaderContentKind.IMAGE &&
                (imageOverlays.lookupState !is ReaderLookupUiState.Idle || imageOverlays.ocrText != null))
    val keepChromeForStudy =
        (kind == ReaderContentKind.TEXT && settings.sentenceModeEnabled) ||
            ttsState.status != ReaderTtsStatus.IDLE || readingCardOpen || showTips
    LaunchedEffect(chromeVisible, showSettings, page, keepChromeForStudy) {
        if (!keepChromeForStudy && ReaderChromePolicy.shouldAutoHide(chromeVisible, showSettings)) {
            delay(ReaderChromePolicy.AUTO_HIDE_MS)
            chromeVisible = false
        }
    }

    val chapter = remember(page, chapters) {
        ReaderNav.chapterTitleFor(page, chapters)
    }
    val spreadEnabledHere = kind == ReaderContentKind.IMAGE && !isPdfScroll &&
        settings.spreadEnabled && spreadAllowed
    val spreadActive = kind == ReaderContentKind.IMAGE && !isPdfScroll &&
        ReaderNav.shouldSpread(spreadEnabledHere, isWide, total, page)
    val shownEnd = if (spreadActive) minOf(page + 2, total) else page + 1
    val pageLabel = if (spreadActive && shownEnd > page + 1) {
        ctx.getString(R.string.reader_pages_label, page + 1, shownEnd, total)
    } else {
        ctx.getString(R.string.reader_page_label, page + 1, total)
    }
    val subtitle = chapter ?: pageLabel
    val step = if (kind == ReaderContentKind.IMAGE && !isPdfScroll) {
        ReaderNav.stepForTurn(spreadEnabledHere, isWide)
    } else {
        1
    }
    val spreadShowsLast = spreadActive && page + 1 >= total - 1
    val canPrev = page > 0
    val canNext = page < total - 1 && !spreadShowsLast
    val isBookmarked = page in bookmarks
    val palette = ReaderPaperPalettes.forPaper(settings.paper)
    val background = if (kind == ReaderContentKind.TEXT) {
        Color(palette.backgroundArgb)
    } else {
        Color(0xFF0B0A10)
    }

    val sentences = if (kind == ReaderContentKind.TEXT) pageSentences else emptyList()
    val safeSentence = ReaderSentenceNav.clamp(selectedSentence, sentences.size)
    val currentSentenceText = sentences.getOrNull(safeSentence)?.text?.trim().orEmpty()
    val currentTranslationKey = if (currentSentenceText.isEmpty()) {
        null
    } else {
        translationCache.key(bookId, sourceLangCode, targetLang, currentSentenceText)
    }
    val translationTick = translationRevision
    val pageTranslations: Map<Int, String> = remember(sentences, translationTick, sourceLangCode, targetLang, bookId) {
        if (translationTick >= 0) {
            sentences.mapIndexedNotNull { idx, sentence ->
                translationCache.get(bookId, sourceLangCode, targetLang, sentence.text)?.let { idx to it }
            }.toMap()
        } else {
            emptyMap()
        }
    }
    val translateCurrent: () -> Unit = {
        val sentence = sentences.getOrNull(safeSentence)?.text?.trim().orEmpty()
        if (sentence.isNotEmpty()) {
            val key = translationCache.key(bookId, sourceLangCode, targetLang, sentence)
            // A different sentence was requested: cancel the old request so
            // the Translate control never becomes a dead tap on the new page.
            if (translatingKey != null && translatingKey != key) {
                translationJob?.cancel()
                translationJob = null
                translatingKey = null
                translationNotice = null
            }
            val cached = translationCache.get(bookId, sourceLangCode, targetLang, sentence)
            if (cached != null) {
                translationJob?.cancel()
                translationJob = null
                translatingKey = null
                translationRevision++
                if (!latestSettings.sentenceTranslationVisible) {
                    updateSettings(latestSettings.copy(sentenceTranslationVisible = true))
                }
            } else if (translatingKey != key) {
                translationNotice = null
                translatingKey = key
                translationJob = scope.launch {
                    val result = try {
                        withContext(Dispatchers.IO) {
                            sentenceHook.translate(appCtx, sentence, targetLang, sourceLangId)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        ReaderSentenceTranslationResult.Unavailable
                    }
                    if (sourceLangCode != latestSourceLangCode || translatingKey != key) return@launch
                    translatingKey = null
                    when (result) {
                        is ReaderSentenceTranslationResult.Text -> {
                            translationCache.put(bookId, sourceLangCode, targetLang, sentence, result.translation)
                            translationRevision++
                            if (!latestSettings.sentenceTranslationVisible) {
                                updateSettings(latestSettings.copy(sentenceTranslationVisible = true))
                            }
                        }
                        ReaderSentenceTranslationResult.Unavailable -> {
                            translationNotice = ctx.getString(R.string.reader_sentence_translation_unavailable)
                        }
                    }
                }
            }
        }
    }
    val ttsStatus = ttsState.status
    val playPauseAudio: () -> Unit = {
        when (ttsStatus) {
            ReaderTtsStatus.PLAYING -> ttsController.pause()
            ReaderTtsStatus.PAUSED -> ttsController.resume()
            ReaderTtsStatus.IDLE -> {
                ttsNoticeText = null
                val mode = if (kind == ReaderContentKind.TEXT && !settings.ttsFullMode) {
                    ReaderAudioMode.SENTENCE
                } else {
                    ReaderAudioMode.FULL
                }
                val startSentence = if (kind == ReaderContentKind.TEXT) {
                    ReaderSentenceNav.clamp(selectedSentence, sentences.size)
                } else {
                    0
                }
                ttsController.playFrom(page, startSentence, mode, settings.ttsSpeed)
            }
        }
    }
    val stopAudio: () -> Unit = {
        ttsController.stop()
        ttsNoticeText = null
    }
    val cycleAudioSpeed: () -> Unit = {
        val nextSpeed = ReaderAudioSpeeds.next(settings.ttsSpeed)
        updateSettings(settings.copy(ttsSpeed = nextSpeed))
        ttsController.updateSpeed(nextSpeed)
    }
    val toggleAudioMode: () -> Unit = {
        if (ttsStatus != ReaderTtsStatus.IDLE) ttsController.stop()
        updateSettings(settings.copy(ttsFullMode = !settings.ttsFullMode))
    }
    val toggleSentenceMode: () -> Unit = {
        updateSettings(settings.copy(sentenceModeEnabled = !settings.sentenceModeEnabled))
    }
    val spokenIndexForPage = spokenSegment?.takeIf { it.pageIndex == page }?.sentenceIndex
    val spokenRangeForPage = if (spokenIndexForPage != null) spokenRange else null
    val sentenceBarVisible = kind == ReaderContentKind.TEXT &&
        settings.sentenceModeEnabled && sentences.isNotEmpty()
    val chromeNoticeVisible = !(ttsNoticeText ?: translationNotice).isNullOrBlank()
    val isImageBook = kind == ReaderContentKind.IMAGE
    val overlayTopPadding = if (chromeVisible) {
        (if (isImageBook) ReaderLayout.imageChromeInsetDp + 6 else ReaderLayout.textChromeInsetDp + 6).dp +
            (if (!isImageBook && sentenceBarVisible) 56.dp else 0.dp) +
            (if (!isImageBook && chromeNoticeVisible) 26.dp else 0.dp)
    } else {
        8.dp
    }
    val overlayBottomPadding = if (chromeVisible) {
        (if (isImageBook) ReaderLayout.imageOverlayBottomClearanceDp else ReaderLayout.overlayBottomClearanceDp).dp
    } else {
        8.dp
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(background),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars),
        ) {
            when (kind) {
                ReaderContentKind.TEXT -> ReaderTextBody(
                    document = document,
                    page = page,
                    settings = settings,
                    onToggleChrome = { chromeVisible = ReaderChromePolicy.toggled(chromeVisible) },
                    sentenceHook = sentenceHook,
                    sourceLangCode = sourceLangCode,
                    targetLang = targetLang,
                    onReadSentenceOnTap = readSentenceOnTap,
                    modifier = Modifier.fillMaxSize(),
                    tokenCachePages = memoryProfile.tokenCachePages,
                    sentenceUnits = sentences,
                    selectedSentenceIndex = safeSentence,
                    onSelectSentence = { selectedSentence = ReaderSentenceNav.clamp(it, sentences.size) },
                    spokenSentenceIndex = spokenIndexForPage,
                    spokenRange = spokenRangeForPage,
                    sentenceTranslations = pageTranslations,
                    wordStates = wordStates,
                    onSetWordStatus = setWordStatus,
                    showVocab = showVocab,
                    onDismissVocab = { showVocab = false },
                    sentenceModeEnabled = settings.sentenceModeEnabled,
                    chromeVisible = chromeVisible,
                    chromeExtraTopDp = (if (sentenceBarVisible) 56f else 0f) +
                        (if (chromeNoticeVisible) 26f else 0f),
                    sourceLangId = sourceLangId,
                    overlayState = textOverlays,
                    translationCache = translationCache,
                    onSaveWordAudio = { word -> saveSpeechAudio(word, "huabi-word") },
                    onSaveSentenceAudio = { sentence -> saveSpeechAudio(sentence, "huabi-sentence") },
                )
                ReaderContentKind.IMAGE -> if (isPdfScroll) {
                    ReaderPdfScrollBody(
                        appCtx = appCtx,
                        document = document,
                        total = total,
                        initialPage = page,
                        initialFraction = scrollOpenFraction,
                        settings = settings,
                        chromeVisible = chromeVisible,
                        requestPage = pdfScrollRequestPage,
                        requestId = pdfScrollRequestId,
                        livePosition = livePosition,
                        onVisiblePage = { visible ->
                            if (visible != page) {
                                page = visible
                                livePosition.page = visible
                            }
                        },
                        onPosition = { visible, fraction ->
                            livePosition.page = visible
                            livePosition.fraction = fraction
                            prefs.savePosition(bookId, visible, fraction, ReaderPdfLayout.SCROLL)
                        },
                        onToggleChrome = { chromeVisible = ReaderChromePolicy.toggled(chromeVisible) },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else ReaderImageBody(
                    document = document,
                    page = page,
                    total = total,
                    settings = settings,
                    isWide = isWide,
                    bookRtl = meta.rtl,
                    chromeVisible = chromeVisible,
                    onPageChange = { target ->
                        val adjusted = if (spreadShowsLast && target >= total - 1 && target > page) page else target
                        navigateToPage(adjusted)
                    },
                    onToggleChrome = { chromeVisible = ReaderChromePolicy.toggled(chromeVisible) },
                    modifier = Modifier.fillMaxSize(),
                    ocrHook = ocrHook,
                    ocrTextEngine = ocrTextEngine,
                    sourceLangId = sourceLangId,
                    memoryProfile = memoryProfile,
                    wordStates = wordStates,
                    onSetWordStatus = setWordStatus,
                    onOcrPageText = { pageIndex, text -> imageOcrTexts[pageIndex] = text },
                    targetLang = targetLang,
                    sentenceHook = sentenceHook,
                    onReadSentenceOnTap = readSentenceOnTap,
                    onSaveWordAudio = { word -> saveSpeechAudio(word, "huabi-word") },
                    onSaveSentenceAudio = { sentence -> saveSpeechAudio(sentence, "huabi-sentence") },
                    overlayState = imageOverlays,
                    translationCache = translationCache,
                )
            }
        }

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { -it / 3 },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(140)) { -it / 3 },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            ReaderWindow(
                titleBarColor = retro.titleTeal,
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.systemBars)
                    .padding(6.dp),
                titleBar = {
                    ReaderChipButton(
                        text = stringResource(R.string.reader_back),
                        onClick = onBack,
                        fill = retro.panel,
                        textColor = retro.text,
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = meta.title,
                            color = retro.titleInk,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.reader_subtitle_language, languageIndicator, subtitle),
                            color = retro.titleInk.copy(alpha = 0.72f),
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    ReaderChipButton(
                        text = stringResource(R.string.reader_display),
                        onClick = { showSettings = !showSettings },
                        fill = if (showSettings) retro.accent else retro.panel,
                        textColor = if (showSettings) com.huabi.lens.ui.retro.onFillInk(retro.accent) else retro.text,
                    )
                },
            ) {
                if (showSettings && !isWide) {
                    ReaderSettingsPanel(
                        settings = settings,
                        kind = kind,
                        isWide = isWide,
                        spreadAllowed = spreadAllowed,
                        onSettingsChange = updateSettings,
                        onDone = { showSettings = false },
                        onOpenInsights = {
                            showSettings = false
                            showInsights = true
                        },
                        onOpenTips = {
                            showSettings = false
                            showTips = true
                        },
                        resolvedLanguage = sourceLangId,
                        isPdf = isPdf,
                        maxHeight = ReaderLayout.inlineSettingsMaxHeightDp(configuration.screenHeightDp).dp,
                        onSavePageImage = if (kind == ReaderContentKind.IMAGE) saveCurrentPageImage else null,
                        onSaveCurrentSentenceAudio = if (
                            kind == ReaderContentKind.TEXT && currentSentenceText.isNotEmpty()
                        ) {
                            { saveSpeechAudio(currentSentenceText, "huabi-sentence") }
                        } else {
                            null
                        },
                        savingMedia = savingPageImage || savingAudio,
                    )
                }
                if (!(showSettings && !isWide)) {
                    if (kind == ReaderContentKind.TEXT) {
                        ReaderAudioRow(
                            status = ttsStatus,
                            speedLabel = ReaderAudioSpeeds.label(settings.ttsSpeed),
                            fullMode = settings.ttsFullMode,
                            isTextBook = true,
                            sentenceMode = settings.sentenceModeEnabled,
                            translating = currentTranslationKey != null && translatingKey == currentTranslationKey,
                            translationVisible = settings.sentenceTranslationVisible,
                            canTranslate = currentSentenceText.isNotEmpty(),
                            onPlayPause = playPauseAudio,
                            onStop = stopAudio,
                            onCycleSpeed = cycleAudioSpeed,
                            onToggleAudioMode = toggleAudioMode,
                            onToggleSentenceMode = toggleSentenceMode,
                            onOpenWords = { showVocab = true },
                            onTranslate = translateCurrent,
                            onToggleTranslationVisible = {
                                updateSettings(settings.copy(sentenceTranslationVisible = !settings.sentenceTranslationVisible))
                            },
                            canSaveSentenceAudio = currentSentenceText.isNotEmpty(),
                            savingAudio = savingAudio,
                            onSaveSentenceAudio = {
                                saveSpeechAudio(currentSentenceText, "huabi-sentence")
                            },
                        )
                        if (settings.sentenceModeEnabled && sentences.isNotEmpty()) {
                            ReaderSentenceBar(
                                sentenceNumber = safeSentence + 1,
                                sentenceCount = sentences.size,
                                canPrev = !ReaderSentenceNav.atStart(safeSentence, sentences.size),
                                canNext = !ReaderSentenceNav.atEnd(safeSentence, sentences.size),
                                onPrev = { selectedSentence = ReaderSentenceNav.prev(safeSentence, sentences.size) },
                                onNext = { selectedSentence = ReaderSentenceNav.next(safeSentence, sentences.size) },
                            )
                        }
                        val combinedNotice = ttsNoticeText ?: translationNotice
                        if (!combinedNotice.isNullOrBlank()) {
                            Text(
                                text = combinedNotice,
                                color = retro.textMuted,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ReaderProgressBar(
                                progress = ReaderNav.progressFraction(page, total),
                                modifier = Modifier.weight(1f),
                                height = 7.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = pageLabel,
                                color = retro.textMuted,
                                fontSize = 10.sp,
                                maxLines = 1,
                            )
                            if (ReaderBookLanguage.supportsReadingHints(sourceLangId)) {
                                Spacer(Modifier.width(8.dp))
                                ReaderChipButton(
                                    text = stringResource(
                                        if (ReaderBookLanguage.usesPinyin(sourceLangId)) {
                                            R.string.reader_pinyin
                                        } else {
                                            R.string.reader_furigana
                                        },
                                    ),
                                    onClick = {
                                        updateSettings(
                                            settings.copy(
                                                furiganaVisible = !settings.furiganaVisible,
                                                furiganaPreferenceSet = true,
                                            ),
                                        )
                                    },
                                    selected = settings.furiganaVisible,
                                )
                            }
                        }
                    }
                    // Image, manga and PDF pages: the top chrome is just the
                    // slim title row. Audio controls are not part of image
                    // reading and used to eat a large part of the page.
                }
            }
        }

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { it / 3 },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(140)) { it / 3 },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.systemBars)
                    .padding(6.dp),
            ) {
                if (kind == ReaderContentKind.IMAGE) {
                    val jumpLabel = stringResource(R.string.reader_jump)
                    ReaderWindow(
                        titleBarColor = retro.panelSoft,
                        modifier = Modifier.fillMaxWidth(),
                        showTitleBar = false,
                        titleBar = {},
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ReaderChipButton(
                                text = stringResource(R.string.reader_prev),
                                onClick = {
                                    navigateToPage(ReaderNav.pageForTurn(page, total, PageTurn.PREV, step))
                                },
                                enabled = canPrev,
                                fill = retro.panelSoft,
                                textColor = retro.text,
                            )
                            ReaderChipButton(
                                text = "${page + 1} / $total",
                                onClick = { showJump = true },
                                fill = retro.panelSoft,
                                textColor = retro.text,
                                modifier = Modifier.semantics { contentDescription = jumpLabel },
                            )
                            ReaderChipButton(
                                text = stringResource(R.string.reader_next),
                                onClick = {
                                    navigateToPage(ReaderNav.pageForTurn(page, total, PageTurn.NEXT, step))
                                },
                                enabled = canNext,
                                fill = retro.panelSoft,
                                textColor = retro.text,
                            )
                            ReaderChipButton(
                                text = stringResource(R.string.media_reader_save_page),
                                onClick = saveCurrentPageImage,
                                enabled = !savingPageImage,
                                fill = retro.panelSoft,
                                textColor = retro.text,
                            )
                            ReaderChipButton(
                                text = if (isBookmarked) {
                                    stringResource(R.string.reader_bookmark_added)
                                } else {
                                    stringResource(R.string.reader_bookmark_add)
                                },
                                onClick = toggleBookmark,
                                selected = isBookmarked,
                                fill = if (isBookmarked) retro.accent else retro.panelSoft,
                                textColor = if (isBookmarked) {
                                    com.huabi.lens.ui.retro.onFillInk(retro.accent)
                                } else {
                                    retro.text
                                },
                            )
                        }
                    }
                } else {
                    ReaderWindow(
                        titleBarColor = retro.panelSoft,
                        modifier = Modifier.fillMaxWidth(),
                        titleBar = {
                            Text(
                                text = "${page + 1} / $total",
                                color = retro.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                            Spacer(Modifier.width(8.dp))
                            Spacer(Modifier.weight(1f))
                            ReaderChipButton(
                                text = stringResource(R.string.reader_jump),
                                onClick = { showJump = true },
                                fill = retro.panel,
                                textColor = retro.text,
                            )
                            Spacer(Modifier.width(6.dp))
                            ReaderChipButton(
                                text = if (isBookmarked) {
                                    stringResource(R.string.reader_bookmark_added)
                                } else {
                                    stringResource(R.string.reader_bookmark_add)
                                },
                                onClick = toggleBookmark,
                                fill = if (isBookmarked) retro.accent else retro.panel,
                                textColor = if (isBookmarked) com.huabi.lens.ui.retro.onFillInk(retro.accent) else retro.text,
                            )
                        },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ReaderActionButton(
                                text = stringResource(R.string.reader_prev),
                                onClick = {
                                    navigateToPage(ReaderNav.pageForTurn(page, total, PageTurn.PREV, step))
                                },
                                enabled = canPrev,
                                compact = true,
                                modifier = Modifier.weight(1f),
                            )
                            ReaderActionButton(
                                text = stringResource(R.string.reader_next),
                                onClick = {
                                    navigateToPage(ReaderNav.pageForTurn(page, total, PageTurn.NEXT, step))
                                },
                                enabled = canNext,
                                compact = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        // Wide screens (tablets, foldables, landscape): settings open in a side
        // panel instead of stacking under the top bar.
        AnimatedVisibility(
            visible = showSettings && isWide,
            enter = fadeIn(tween(160)) + slideInHorizontally(tween(160)) { it / 3 },
            exit = fadeOut(tween(140)) + slideOutHorizontally(tween(140)) { it / 3 },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            ReaderWindow(
                titleBarColor = retro.titlePink,
                modifier = Modifier
                    .widthIn(max = ReaderLayout.sidePanelMaxWidthDp(isWide).dp)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.systemBars)
                    .padding(8.dp),
                titleBar = {
                    Text(
                        text = stringResource(R.string.reader_display),
                        color = retro.titleInk,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                    )
                    Spacer(Modifier.weight(1f))
                    ReaderChipButton(
                        text = stringResource(R.string.reader_lookup_close),
                        onClick = { showSettings = false },
                        fill = retro.panel,
                        textColor = retro.text,
                    )
                },
            ) {
                ReaderSettingsPanel(
                    settings = settings,
                    kind = kind,
                    isWide = isWide,
                    spreadAllowed = spreadAllowed,
                    onSettingsChange = updateSettings,
                    onDone = { showSettings = false },
                    onOpenInsights = {
                        showSettings = false
                        showInsights = true
                    },
                    onOpenTips = {
                        showSettings = false
                        showTips = true
                    },
                    resolvedLanguage = sourceLangId,
                    isPdf = isPdf,
                    maxHeight = ReaderLayout.sidePanelMaxHeightDp(configuration.screenHeightDp).dp,
                    onSavePageImage = if (kind == ReaderContentKind.IMAGE) saveCurrentPageImage else null,
                    onSaveCurrentSentenceAudio = if (
                        kind == ReaderContentKind.TEXT && currentSentenceText.isNotEmpty()
                    ) {
                        { saveSpeechAudio(currentSentenceText, "huabi-sentence") }
                    } else {
                        null
                    },
                    savingMedia = savingPageImage || savingAudio,
                )
            }
        }

        // Subtle grab handle to bring hidden chrome back (tapping center or a
        // non-word area also toggles it while reading).
        val showControlsLabel = stringResource(R.string.reader_show_controls)
        if (!chromeVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.systemBars)
                    .padding(bottom = 2.dp)
                    .size(width = 64.dp, height = 44.dp)
                    .clickable(role = Role.Button) { chromeVisible = true }
                    .semantics {
                        contentDescription = showControlsLabel
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 42.dp, height = 6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(retro.panel.copy(alpha = 0.82f))
                        .border(1.dp, retro.ink.copy(alpha = 0.7f), RoundedCornerShape(3.dp)),
                )
            }
        }

        // Transient reader overlays paint ABOVE the top/bottom chrome and
        // hit-test there too: lookup cards, sentence cards, OCR notices and
        // chips stay reachable while chrome is visible. The layer is padded
        // clear of the chrome panels while they are shown (collapsing to a
        // small inset when chrome auto-hides); on short landscape viewports
        // the clearance tightens so the card keeps a usable height.
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars),
        ) {
            val clearance = ReaderLayout.overlayClearance(
                preferredTopDp = overlayTopPadding.value.toInt(),
                preferredBottomDp = overlayBottomPadding.value.toInt(),
                availableHeightDp = maxHeight.value.toInt(),
            )
            // While a lookup, sentence or OCR card is up, a full-screen scrim
            // above the page and chrome catches every outside tap: it closes
            // that card and never turns the manga page, toggles chrome or
            // fires a page-edge tap underneath.
            val textCardOpen = kind == ReaderContentKind.TEXT &&
                (textOverlays.lookupState !is ReaderLookupUiState.Idle || textOverlays.sentence != null)
            val imageCardOpen = kind == ReaderContentKind.IMAGE &&
                (imageOverlays.lookupState !is ReaderLookupUiState.Idle || imageOverlays.ocrText != null)
            if (textCardOpen || imageCardOpen) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                if (kind == ReaderContentKind.IMAGE) {
                                    when {
                                        imageOverlays.lookupState !is ReaderLookupUiState.Idle -> imageOverlays.closeLookup()
                                        imageOverlays.ocrText != null -> imageOverlays.closeOcr()
                                    }
                                } else {
                                    when {
                                        textOverlays.lookupState !is ReaderLookupUiState.Idle -> textOverlays.closeLookup()
                                        textOverlays.sentence != null -> textOverlays.closeSentence()
                                    }
                                }
                            },
                        ),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = clearance.topDp.dp, bottom = clearance.bottomDp.dp),
            ) {
                when (kind) {
                    ReaderContentKind.TEXT -> ReaderTextOverlays(
                        overlay = textOverlays,
                        wordStates = wordStates,
                        onSetWordStatus = setWordStatus,
                        sourceLangId = sourceLangId,
                        onSaveWordAudio = { word -> saveSpeechAudio(word, "huabi-word") },
                        onSaveSentenceAudio = { sentence -> saveSpeechAudio(sentence, "huabi-sentence") },
                    )
                    ReaderContentKind.IMAGE -> ReaderImageOverlays(
                        overlay = imageOverlays,
                        settings = settings,
                        wordStates = wordStates,
                        onSetWordStatus = setWordStatus,
                        showLookupPageChip = chromeVisible && !settings.ocrTextLayerEnabled,
                        sourceLangId = sourceLangId,
                        chromeVisible = chromeVisible,
                        onSaveWordAudio = { word -> saveSpeechAudio(word, "huabi-word") },
                        onSaveSentenceAudio = { sentence -> saveSpeechAudio(sentence, "huabi-sentence") },
                    )
                }
            }
        }

        // First-run reading tips (re-openable from Display > Reading tips),
        // painted above the page, chrome and cards so it is never covered.
        if (showTips) {
            ReaderTipsCard(
                tips = ReaderTips.tipsFor(
                    kind = kind,
                    readingHintsSupported = ReaderBookLanguage.supportsReadingHints(sourceLangId),
                    ocrTextLayerEnabled = settings.ocrTextLayerEnabled,
                ),
                onDismiss = dismissTips,
            )
        }
    }

    // Back closes the topmost card, panel or dialog first; only when the
    // reader is clear does back leave for the library. Without this, system
    // back abandoned the book while a lookup card or settings panel was open.
    val textCardOpen = kind == ReaderContentKind.TEXT &&
        (textOverlays.lookupState !is ReaderLookupUiState.Idle || textOverlays.sentence != null)
    val imageCardOpen = kind == ReaderContentKind.IMAGE &&
        (imageOverlays.lookupState !is ReaderLookupUiState.Idle || imageOverlays.ocrText != null)
    val readerOverlayOpen = textCardOpen || imageCardOpen || showInsights || showJump || showVocab || showSettings || showTips
    BackHandler(enabled = readerOverlayOpen) {
        when {
            showTips -> dismissTips()
            kind == ReaderContentKind.IMAGE && imageOverlays.lookupState !is ReaderLookupUiState.Idle ->
                imageOverlays.closeLookup()
            kind == ReaderContentKind.TEXT && textOverlays.lookupState !is ReaderLookupUiState.Idle ->
                textOverlays.closeLookup()
            kind == ReaderContentKind.IMAGE && imageOverlays.ocrText != null ->
                imageOverlays.closeOcr()
            kind == ReaderContentKind.TEXT && textOverlays.sentence != null ->
                textOverlays.closeSentence()
            showInsights -> showInsights = false
            showJump -> showJump = false
            showVocab -> showVocab = false
            showSettings -> showSettings = false
        }
    }

    if (showInsights) {
        ReaderBookInsightsDialog(
            appCtx = appCtx,
            document = document,
            langId = sourceLangId,
            onJump = { target, sentence ->
                val foundOnCurrent = if (target == page) {
                    pageSentences.indexOfFirst { it.text.trim() == sentence.trim() }
                } else {
                    -1
                }
                if (foundOnCurrent >= 0) {
                    selectedSentence = foundOnCurrent
                    pendingSentenceText = null
                } else if (target == page) {
                    pendingSentenceText = null
                } else {
                    pendingSentenceText = sentence
                }
                navigateToPage(target)
                updateSettings(settings.copy(sentenceModeEnabled = true))
                showInsights = false
            },
            onDismiss = { showInsights = false },
        )
    }
    if (showJump) {
        ReaderJumpDialog(
            totalPages = total,
            currentPage = page,
            chapters = chapters,
            onJump = { target -> navigateToPage(target) },
            onDismiss = { showJump = false },
            bookmarks = bookmarks.toList(),
        )
    }
}

private suspend fun loadReaderPageSentences(
    document: BookDocument,
    pageIndex: Int,
    sourceLangCode: String,
): List<ReaderPageSentence> {
    val pageData = withContext(Dispatchers.IO) {
        runCatching { document.page(pageIndex) }.getOrNull()
    } ?: return emptyList()
    return when (pageData) {
        is BookPage.Text -> {
            val paragraphs = ReaderTextFormatting.withoutRepeatedTitle(
                ReaderTextFormatting.paragraphsForText(pageData.text, pageData.html),
                pageData.title,
            )
            ReaderSentences.splitPage(paragraphs, sourceLangCode)
        }
        is BookPage.Image -> emptyList()
    }
}

@Composable
private fun ReaderMessageScreen(
    titleBarColor: Color,
    message: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
) {
    val retro = LocalRetroStyle.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(retro.wallpaperBottom),
    ) {
        RetroWallpaper(Modifier.matchParentSize())
        ReaderWindow(
            titleBarColor = titleBarColor,
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(8.dp),
            weightContent = true,
            titleBar = {
                ReaderChipButton(
                    text = stringResource(R.string.reader_back),
                    onClick = onBack,
                    fill = retro.panel,
                    textColor = retro.text,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.reader_title),
                    color = retro.titleInk,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                WindowControls(color = retro.titleInk)
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = message,
                    color = retro.text,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                if (onRetry != null) {
                    Spacer(Modifier.height(14.dp))
                    ReaderActionButton(
                        text = stringResource(R.string.reader_retry),
                        onClick = onRetry,
                        compact = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReaderSettingsPanel(
    settings: ReaderSettings,
    kind: ReaderContentKind,
    isWide: Boolean,
    spreadAllowed: Boolean = true,
    onSettingsChange: (ReaderSettings) -> Unit,
    onDone: () -> Unit,
    onOpenInsights: (() -> Unit)? = null,
    onOpenTips: (() -> Unit)? = null,
    resolvedLanguage: SourceLangId = SourceLangId.JA,
    isPdf: Boolean = false,
    modifier: Modifier = Modifier,
    maxHeight: Dp = 330.dp,
    onSavePageImage: (() -> Unit)? = null,
    onSaveCurrentSentenceAudio: (() -> Unit)? = null,
    savingMedia: Boolean = false,
) {
    val retro = LocalRetroStyle.current
    val hintsSupported = ReaderBookLanguage.supportsReadingHints(resolvedLanguage)
    val usesPinyin = ReaderBookLanguage.usesPinyin(resolvedLanguage)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState())
            .background(retro.panelSoft)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Per-book language (lookup, sentence translation, TTS and OCR)
        SettingsRow(label = stringResource(R.string.reader_language)) {
            ReaderChipButton(
                text = stringResource(R.string.reader_language_auto),
                onClick = { onSettingsChange(settings.copy(bookLanguage = null)) },
                selected = settings.bookLanguage == null,
            )
            ReaderBookLanguage.EXPLICIT_CHOICES.forEach { choice ->
                ReaderChipButton(
                    text = readerLanguageChoiceLabel(choice),
                    onClick = { onSettingsChange(settings.copy(bookLanguage = choice)) },
                    selected = settings.bookLanguage == choice,
                )
            }
        }
        Text(
            text = stringResource(
                R.string.reader_language_current,
                ReaderBookLanguage.indicatorLabel(resolvedLanguage),
            ),
            color = retro.textMuted,
            fontSize = 10.sp,
            lineHeight = 14.sp,
        )

        // Text size
        SettingsRow(label = stringResource(R.string.reader_font_size)) {
            ReaderChipButton(
                text = stringResource(R.string.reader_font_smaller),
                onClick = {
                    onSettingsChange(settings.copy(fontScale = ReaderNav.stepFontScale(settings.fontScale, false)))
                },
                enabled = settings.fontScale > ReaderNav.MIN_FONT_SCALE + 0.001f,
            )
            Text(
                text = stringResource(R.string.reader_font_percent, (settings.fontScale * 100f).roundToInt()),
                color = retro.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
            ReaderChipButton(
                text = stringResource(R.string.reader_font_larger),
                onClick = {
                    onSettingsChange(settings.copy(fontScale = ReaderNav.stepFontScale(settings.fontScale, true)))
                },
                enabled = settings.fontScale < ReaderNav.MAX_FONT_SCALE - 0.001f,
            )
        }

        // Line spacing
        SettingsRow(label = stringResource(R.string.reader_line_spacing)) {
            ReaderChipButton(
                text = stringResource(R.string.reader_minus),
                onClick = {
                    onSettingsChange(settings.copy(lineHeightScale = ReaderNav.stepLineHeightScale(settings.lineHeightScale, false)))
                },
                enabled = settings.lineHeightScale > ReaderNav.MIN_LINE_HEIGHT + 0.001f,
            )
            Text(
                text = stringResource(R.string.reader_spacing_value, (settings.lineHeightScale * 100f).roundToInt()),
                color = retro.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
            ReaderChipButton(
                text = stringResource(R.string.reader_plus),
                onClick = {
                    onSettingsChange(settings.copy(lineHeightScale = ReaderNav.stepLineHeightScale(settings.lineHeightScale, true)))
                },
                enabled = settings.lineHeightScale < ReaderNav.MAX_LINE_HEIGHT - 0.001f,
            )
        }

        // Typeface
        SettingsRow(label = stringResource(R.string.reader_typeface)) {
            ReaderChipButton(
                text = stringResource(R.string.reader_typeface_serif),
                onClick = { onSettingsChange(settings.copy(typeface = ReaderTypeface.SERIF)) },
                selected = settings.typeface == ReaderTypeface.SERIF,
            )
            ReaderChipButton(
                text = stringResource(R.string.reader_typeface_sans),
                onClick = { onSettingsChange(settings.copy(typeface = ReaderTypeface.SANS)) },
                selected = settings.typeface == ReaderTypeface.SANS,
            )
        }

        // Paper theme
        SettingsRow(label = stringResource(R.string.reader_paper)) {
            ReaderChipButton(
                text = stringResource(R.string.reader_paper_paper),
                onClick = { onSettingsChange(settings.copy(paper = ReaderPaper.PAPER)) },
                selected = settings.paper == ReaderPaper.PAPER,
            )
            ReaderChipButton(
                text = stringResource(R.string.reader_paper_sepia),
                onClick = { onSettingsChange(settings.copy(paper = ReaderPaper.SEPIA)) },
                selected = settings.paper == ReaderPaper.SEPIA,
            )
            ReaderChipButton(
                text = stringResource(R.string.reader_paper_dark),
                onClick = { onSettingsChange(settings.copy(paper = ReaderPaper.DARK)) },
                selected = settings.paper == ReaderPaper.DARK,
            )
            ReaderChipButton(
                text = stringResource(R.string.reader_paper_dim),
                onClick = { onSettingsChange(settings.copy(paper = ReaderPaper.DIM)) },
                selected = settings.paper == ReaderPaper.DIM,
            )
        }

        // Furigana / Pinyin (only meaningful for Japanese and Chinese books)
        if (hintsSupported) {
            SettingsRow(
                label = stringResource(
                    if (usesPinyin) R.string.reader_pinyin else R.string.reader_furigana,
                ),
            ) {
                ReaderChipButton(
                    text = stringResource(R.string.reader_on),
                    onClick = { onSettingsChange(settings.copy(furiganaVisible = true, furiganaPreferenceSet = true)) },
                    selected = settings.furiganaVisible,
                )
                ReaderChipButton(
                    text = stringResource(R.string.reader_off),
                    onClick = { onSettingsChange(settings.copy(furiganaVisible = false, furiganaPreferenceSet = true)) },
                    selected = !settings.furiganaVisible,
                )
            }
        }

        // Keep screen on
        SettingsRow(label = stringResource(R.string.reader_keep_screen_on)) {
            ReaderChipButton(
                text = stringResource(R.string.reader_on),
                onClick = { onSettingsChange(settings.copy(keepScreenOn = true)) },
                selected = settings.keepScreenOn,
            )
            ReaderChipButton(
                text = stringResource(R.string.reader_off),
                onClick = { onSettingsChange(settings.copy(keepScreenOn = false)) },
                selected = !settings.keepScreenOn,
            )
        }

        if (kind == ReaderContentKind.TEXT) {
            SettingsRow(label = stringResource(R.string.reader_sentence_mode)) {
                ReaderChipButton(
                    text = stringResource(R.string.reader_on),
                    onClick = { onSettingsChange(settings.copy(sentenceModeEnabled = true)) },
                    selected = settings.sentenceModeEnabled,
                )
                ReaderChipButton(
                    text = stringResource(R.string.reader_off),
                    onClick = { onSettingsChange(settings.copy(sentenceModeEnabled = false)) },
                    selected = !settings.sentenceModeEnabled,
                )
            }
            SettingsRow(label = stringResource(R.string.reader_show_translations)) {
                ReaderChipButton(
                    text = stringResource(R.string.reader_on),
                    onClick = { onSettingsChange(settings.copy(sentenceTranslationVisible = true)) },
                    selected = settings.sentenceTranslationVisible,
                )
                ReaderChipButton(
                    text = stringResource(R.string.reader_off),
                    onClick = { onSettingsChange(settings.copy(sentenceTranslationVisible = false)) },
                    selected = !settings.sentenceTranslationVisible,
                )
            }
            SettingsRow(label = stringResource(R.string.reader_word_colors)) {
                ReaderChipButton(
                    text = stringResource(R.string.reader_on),
                    onClick = { onSettingsChange(settings.copy(wordColorsEnabled = true)) },
                    selected = settings.wordColorsEnabled,
                )
                ReaderChipButton(
                    text = stringResource(R.string.reader_off),
                    onClick = { onSettingsChange(settings.copy(wordColorsEnabled = false)) },
                    selected = !settings.wordColorsEnabled,
                )
            }
            ReaderStateLegend(
                colors = listOf(
                    stringResource(R.string.reader_status_known) to readerStatusColor(KnowledgeStatus.KNOWN),
                    stringResource(R.string.reader_status_learning) to readerStatusColor(KnowledgeStatus.LEARNING),
                    stringResource(R.string.reader_status_ignored) to readerStatusColor(KnowledgeStatus.IGNORED),
                ),
            )
        }

        if (kind == ReaderContentKind.IMAGE) {
            if (isPdf) {
                SettingsRow(label = stringResource(R.string.reader_pdf_layout)) {
                    ReaderChipButton(
                        text = stringResource(R.string.reader_pdf_paged),
                        onClick = { onSettingsChange(settings.copy(pdfLayout = ReaderPdfLayout.PAGED)) },
                        selected = settings.pdfLayout == ReaderPdfLayout.PAGED,
                    )
                    ReaderChipButton(
                        text = stringResource(R.string.reader_pdf_scroll),
                        onClick = { onSettingsChange(settings.copy(pdfLayout = ReaderPdfLayout.SCROLL)) },
                        selected = settings.pdfLayout == ReaderPdfLayout.SCROLL,
                    )
                }
            }
            SettingsRow(label = stringResource(R.string.reader_direction)) {
                ReaderChipButton(
                    text = stringResource(R.string.reader_language_auto),
                    onClick = { onSettingsChange(settings.copy(rtlOverride = null)) },
                    selected = settings.rtlOverride == null,
                )
                ReaderChipButton(
                    text = stringResource(R.string.reader_ltr),
                    onClick = { onSettingsChange(settings.copy(rtlOverride = false)) },
                    selected = settings.rtlOverride == false,
                )
                ReaderChipButton(
                    text = stringResource(R.string.reader_rtl),
                    onClick = { onSettingsChange(settings.copy(rtlOverride = true)) },
                    selected = settings.rtlOverride == true,
                )
            }
            if (!(isPdf && settings.pdfLayout == ReaderPdfLayout.SCROLL)) {
                SettingsRow(label = stringResource(R.string.reader_fit)) {
                    ReaderChipButton(
                        text = stringResource(R.string.reader_fit_page),
                        onClick = { onSettingsChange(settings.copy(imageFit = ReaderImageFit.FIT_PAGE)) },
                        selected = settings.imageFit == ReaderImageFit.FIT_PAGE,
                    )
                    ReaderChipButton(
                        text = stringResource(R.string.reader_fit_width),
                        onClick = { onSettingsChange(settings.copy(imageFit = ReaderImageFit.FIT_WIDTH)) },
                        selected = settings.imageFit == ReaderImageFit.FIT_WIDTH,
                    )
                }
            }
            if (spreadAllowed && !(isPdf && settings.pdfLayout == ReaderPdfLayout.SCROLL)) {
                SettingsRow(label = stringResource(R.string.reader_spread)) {
                    ReaderChipButton(
                        text = stringResource(R.string.reader_spread_off),
                        onClick = { onSettingsChange(settings.copy(spreadEnabled = false)) },
                        selected = !settings.spreadEnabled,
                    )
                    ReaderChipButton(
                        text = stringResource(R.string.reader_spread_on),
                        onClick = { onSettingsChange(settings.copy(spreadEnabled = true)) },
                        selected = settings.spreadEnabled,
                        enabled = isWide || settings.spreadEnabled,
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.reader_ocr_layer_title),
                    color = retro.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ReaderChipButton(
                        text = stringResource(R.string.reader_on),
                        onClick = {
                            onSettingsChange(settings.copy(ocrTextLayerEnabled = true, ocrPreferenceSet = true))
                        },
                        selected = settings.ocrTextLayerEnabled,
                    )
                    ReaderChipButton(
                        text = stringResource(R.string.reader_off),
                        onClick = {
                            onSettingsChange(settings.copy(ocrTextLayerEnabled = false, ocrPreferenceSet = true))
                        },
                        selected = !settings.ocrTextLayerEnabled,
                    )
                }
                Text(
                    text = stringResource(R.string.reader_ocr_layer_hint),
                    color = retro.textMuted,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
            }
        }

        val savePageImageAction = onSavePageImage
        val saveSentenceAudioAction = onSaveCurrentSentenceAudio
        if (savePageImageAction != null || saveSentenceAudioAction != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (savePageImageAction != null) {
                    ReaderChipButton(
                        text = stringResource(R.string.media_reader_save_page_image),
                        onClick = savePageImageAction,
                        enabled = !savingMedia,
                        fill = retro.panel,
                        textColor = retro.text,
                    )
                }
                if (saveSentenceAudioAction != null) {
                    ReaderChipButton(
                        text = stringResource(R.string.media_reader_save_sentence_audio),
                        onClick = saveSentenceAudioAction,
                        enabled = !savingMedia,
                        fill = retro.panel,
                        textColor = retro.text,
                    )
                }
            }
        }

        if (onOpenInsights != null || onOpenTips != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (onOpenInsights != null) {
                    ReaderChipButton(
                        text = stringResource(R.string.reader_insights_title),
                        onClick = onOpenInsights,
                        fill = retro.panel,
                        textColor = retro.text,
                    )
                }
                if (onOpenTips != null) {
                    ReaderChipButton(
                        text = stringResource(R.string.reader_tips_title),
                        onClick = onOpenTips,
                        fill = retro.panel,
                        textColor = retro.text,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            ReaderChipButton(
                text = stringResource(R.string.reader_done),
                onClick = onDone,
                fill = retro.accent,
                textColor = com.huabi.lens.ui.retro.onFillInk(retro.accent),
            )
        }
    }
}

@Composable
private fun readerLanguageChoiceLabel(id: SourceLangId): String = stringResource(
    when (id) {
        SourceLangId.JA -> R.string.reader_language_ja
        SourceLangId.ZH -> R.string.reader_language_zh
        SourceLangId.ZH_HANT -> R.string.reader_language_zh_hant
        SourceLangId.KO -> R.string.reader_language_ko
        SourceLangId.EN -> R.string.reader_language_en
        SourceLangId.TH -> R.string.reader_language_th
        else -> R.string.reader_language_auto
    },
)

@Composable
private fun SettingsRow(
    label: String,
    trailing: @Composable () -> Unit,
) {
    val retro = LocalRetroStyle.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            color = retro.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            trailing()
        }
    }
}


/** Word states across the book's language and the CJK scripts, so a language
 *  textbook with English metadata still shows the grades of its Japanese,
 *  Korean or Chinese example words. */
private suspend fun loadReaderWordStates(
    appCtx: android.content.Context,
    bookLangCode: String,
): Map<String, KnowledgeStatus> {
    val merged = LinkedHashMap<String, KnowledgeStatus>()
    val codes = linkedSetOf("ja", "zh", "ko", "en", "es", "th", bookLangCode)
    for (code in codes) {
        runCatching { WordKnowledgeStore.statusMap(appCtx, code) }.getOrNull()?.let { merged.putAll(it) }
    }
    return merged
}
