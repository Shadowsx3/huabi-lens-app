package com.huabi.lens.ui.reader

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageEngines
import com.huabi.lens.reader.BookDocument
import com.huabi.lens.reader.BookPage
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.ui.retro.LocalRetroStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private data class CachedImagePage(val page: BookPage.Image, val bitmap: Bitmap)

private data class ReaderImagePage(
    val pageIndex: Int,
    val page: BookPage.Image,
    val bitmap: Bitmap,
)

private sealed interface ImagePageLoad {
    data object Loading : ImagePageLoad
    data object Error : ImagePageLoad
    data class Ready(val pages: List<ReaderImagePage>, val rtl: Boolean) : ImagePageLoad
}

private class CenterTapState {
    var lastTapAt: Long = 0L
    var pending: Job? = null
}

/**
 * Page image reader for PDF, manga archives, image folders and picture pages.
 *
 * - Bounded LRU of decoded pages (keyed by page index) + background prefetch
 *   of adjacent pages; cached page turns show instantly with no loading frame.
 * - Downsampled BitmapFactory decode sized from the screen so large pages do
 *   not OOM; stale loads are cancelled when the page changes.
 * - Pinch zoom / pan, centre double-tap zoom (or tap to reset when zoomed),
 *   fit-page / fit-width toggle, double-page spread on wide screens.
 * - RTL manga swipe and edge taps (left/right thirds), centre tap toggles chrome.
 * - Optional "Look up on page" OCR hook above the page.
 */
@Composable
fun ReaderImageBody(
    document: BookDocument,
    page: Int,
    total: Int,
    settings: ReaderSettings,
    isWide: Boolean,
    bookRtl: Boolean,
    chromeVisible: Boolean,
    sourceLangId: com.huabi.lens.language.SourceLangId? = null,
    onPageChange: (Int) -> Unit,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier,
    ocrHook: ReaderPageOcrHook = OcrManagerReaderOcrHook,
    ocrTextEngine: ReaderOcrTextEngine = OcrManagerTextEngine,
    memoryProfile: ReaderMemoryProfile = ReaderMemoryPolicy.profile(
        screenWidthPx = 1080,
        screenHeightPx = 1920,
        isLowRam = false,
        maxHeapBytes = 384L * 1024L * 1024L,
    ),
    wordStates: Map<String, KnowledgeStatus> = emptyMap(),
    onSetWordStatus: (String, String?, KnowledgeStatus) -> Unit = { _, _, _ -> },
    onOcrPageText: ((Int, String) -> Unit)? = null,
    targetLang: String = "en",
    sentenceHook: ReaderSentenceTranslationHook = OfflineReaderSentenceTranslationHook,
    onReadSentenceOnTap: (String) -> Unit = {},
    /** Optional save-audio callbacks for the lookup card (standalone use). */
    onSaveWordAudio: ((String) -> Unit)? = null,
    onSaveSentenceAudio: ((String) -> Unit)? = null,
    /**
     * Hoisted transient-overlay state (OCR chip/progress/notice/card, word
     * lookup). When the document host passes its own instance it renders the
     * overlays above the chrome layer; null keeps this body drawing them.
     */
    overlayState: ReaderImageOverlayState? = null,
    /** Shared per-book sentence translation cache, so a sentence already
     *  translated in sentence mode is not sent to the translator again. */
    translationCache: ReaderTranslationCache? = null,
) {
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val scope = rememberCoroutineScope()
    val overlays = overlayState ?: remember(document) { ReaderImageOverlayState() }

    val bookId = remember(document) { document.meta.id }
    val fallbackLangId = remember(appCtx) {
        runCatching { Prefs(appCtx).sourceLangId }.getOrDefault(SourceLangId.JA)
    }
    val effectiveLangId = sourceLangId ?: fallbackLangId
    val cache = remember(document, memoryProfile.pageCacheCapacity) {
        ReaderLruCache<Int, CachedImagePage>(memoryProfile.pageCacheCapacity)
    }
    // OCR text layer cache: bounded LRU keyed by (bookId, pageIndex), default off.
    // Recreated when the book language changes so positions/tokens from the old
    // OCR engine are never reused for the new language.
    val ocrCache = remember(document, memoryProfile.ocrCacheCapacity, effectiveLangId) {
        ReaderOcrCache(memoryProfile.ocrCacheCapacity)
    }
    var ocrRevision by remember { mutableIntStateOf(0) }
    val ocrSkippedPages = remember(document, effectiveLangId) {
        mutableStateMapOf<Int, Boolean>()
    }
    val density = LocalDensity.current
    val decodeMaxDim = memoryProfile.decodeTargetMaxDim

    DisposableEffect(cache, ocrCache) {
        onDispose {
            cache.clear()
            ocrCache.clear()
        }
    }

    // Language changed: drop OCR/lookup output derived under the old language
    // so stale text or word boxes from another script are never shown or tapped.
    LaunchedEffect(effectiveLangId) {
        overlays.closeOcr()
        overlays.closeLookup()
        overlays.activeOcrWord = null
        overlays.ocrNotice = null
        overlays.ocrRunning = false
        ocrRevision++
    }

    val spreadActive = ReaderNav.shouldSpread(
        spreadEnabled = settings.spreadEnabled && memoryProfile.spreadAllowed,
        isWide = isWide,
        pageCount = total,
        current = page,
    )
    val step = ReaderNav.stepForTurn(
        spreadEnabled = settings.spreadEnabled && memoryProfile.spreadAllowed,
        isWide = isWide,
    )

    val initialCached = remember(
        page, total, spreadActive, settings.rtlOverride, bookRtl, cache,
    ) {
        buildReadyFromCache(cache, page, total, spreadActive, settings.rtlOverride, bookRtl)
    }
    var loadState by remember(page, spreadActive, total, settings.rtlOverride, bookRtl) {
        mutableStateOf<ImagePageLoad>(initialCached ?: ImagePageLoad.Loading)
    }
    var attempt by remember { mutableIntStateOf(0) }

    val translationSourceLang = effectiveLangId.code
    val appFallbackLang = remember(appCtx) {
        runCatching { Prefs(appCtx).sourceLangId }.getOrDefault(SourceLangId.JA)
    }
    // OCR-card lookups, edited sentences and sentence mode share one LRU key
    // (book, language pair, normalized sentence) and route the sentence to
    // its own language engine (e.g. Thai OCR text on an English-metadata book).
    suspend fun translateOcrSentence(sentence: String): ReaderSentenceTranslationResult {
        translationCache?.get(bookId, translationSourceLang, targetLang, sentence)?.let {
            return ReaderSentenceTranslationResult.Text(it)
        }
        val sentenceLang = ReaderBookLanguage.lookupLanguageFor(
            text = sentence,
            bookLanguage = effectiveLangId,
            appFallback = appFallbackLang,
        )
        val outcome = try {
            withContext(Dispatchers.IO) {
                sentenceHook.translate(appCtx, sentence, targetLang, sentenceLang)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            ReaderSentenceTranslationResult.Unavailable
        }
        if (outcome is ReaderSentenceTranslationResult.Text) {
            translationCache?.put(bookId, translationSourceLang, targetLang, sentence, outcome.translation)
        }
        return outcome
    }

    val ocrParagraphs = remember(overlays.ocrText) {
        overlays.ocrText?.let { ReaderTextFormatting.splitParagraphs(it) }.orEmpty()
    }
    val engine = remember(appCtx, effectiveLangId) {
        runCatching {
            SourceLanguageEngines.get(appCtx, effectiveLangId)
        }.getOrNull()
    }

    LaunchedEffect(page, spreadActive, total, settings.rtlOverride, bookRtl, attempt, decodeMaxDim) {
        if (initialCached == null) {
            loadState = ImagePageLoad.Loading
            val first = try {
                loadDecodedPage(document, cache, page, decodeMaxDim)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (first == null) {
                loadState = ImagePageLoad.Error
                return@LaunchedEffect
            }
            val second = if (spreadActive && page + 1 < total) {
                try {
                    loadDecodedPage(document, cache, page + 1, decodeMaxDim)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
            } else {
                null
            }
            val rtl = ReaderNav.effectiveRtl(settings.rtlOverride, first.page.rtl, bookRtl)
            val pages = ArrayList<ReaderImagePage>(2)
            pages.add(ReaderImagePage(page, first.page, first.bitmap))
            if (second != null) {
                pages.add(ReaderImagePage(page + 1, second.page, second.bitmap))
            }
            loadState = ImagePageLoad.Ready(pages, rtl)
        }
        // Warm neighbouring pages once the visible page is on screen.
        val targets = ReaderPagePrefetch.targets(
            current = page,
            total = total,
            spreadActive = spreadActive,
            limit = memoryProfile.prefetchLimit,
        )
        for (target in targets) {
            if (cache.get(target) == null) {
                try {
                    loadDecodedPage(document, cache, target, decodeMaxDim)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Prefetch failures are silent; the page loads on demand.
                }
            }
        }
    }

    // On tight-memory devices keep no stale page bitmaps after a turn.
    LaunchedEffect(page, spreadActive, total, memoryProfile.pageCacheCapacity) {
        if (memoryProfile.pageCacheCapacity <= 2) {
            val keep = HashSet<Int>(2)
            keep.add(page)
            if (spreadActive && page + 1 < total) keep.add(page + 1)
            cache.retainOnly(keep)
        }
    }

    LaunchedEffect(overlays.ocrText, engine) {
        if (overlays.ocrText != null && ocrParagraphs.isNotEmpty() && engine != null && overlays.ocrSpans.isEmpty()) {
            val spans = withContext(Dispatchers.Default) {
                ocrParagraphs.map { paragraph -> tokenizeReaderSpans(engine, paragraph) }
            }
            overlays.ocrSpans = spans
        }
    }

    LaunchedEffect(page) {
        overlays.ocrRunning = false
        overlays.ocrNotice = null
        overlays.closeOcr()
        overlays.activeOcrWord = null
        overlays.closeLookup()
    }

    val onOcrWordTap: (ReaderWordSpan, String?, String?) -> Unit = { span, rawSentence, rawContext ->
        overlays.lookupJob?.cancel()
        val sentence = rawSentence?.trim()?.takeIf { it.isNotEmpty() && it != span.surface.trim() }
        if (sentence != null) onReadSentenceOnTap(sentence)
        val sentenceContext = rawContext?.trim()?.takeIf { it.isNotEmpty() && it != sentence }
        overlays.lookupState = ReaderLookupUiState.Loading(span.surface, span.reading)
        overlays.lookupJob = scope.launch {
            val resolved = try {
                ReaderLookupMapper.resolve(appCtx, span, sentence, sourceLangId = effectiveLangId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                ReaderLookupModels.noDefinition(span.surface, span.reading).let {
                    if (sentence == null) it else ReaderLookupModels.buildModel(
                        word = it.word,
                        reading = it.reading,
                        senses = emptyList(),
                        sentence = sentence,
                        sentenceTranslationLoading = true,
                    )
                }
            }
            val model = if (sentence != null) {
                resolved.copy(sentenceContext = sentenceContext)
            } else {
                resolved
            }
            overlays.lookupState = ReaderLookupUiState.Result(model)
            if (sentence != null) {
                val outcome = translateOcrSentence(sentence)
                val current = overlays.lookupState
                if (current is ReaderLookupUiState.Result && current.model.word == model.word) {
                    overlays.lookupState = when (outcome) {
                        is ReaderSentenceTranslationResult.Text -> ReaderLookupUiState.Result(
                            current.model.copy(
                                sentenceTranslation = outcome.translation,
                                sentenceTranslationLoading = false,
                                sentenceTranslationUnavailable = false,
                            ),
                        )
                        else -> ReaderLookupUiState.Result(
                            current.model.copy(
                                sentenceTranslationLoading = false,
                                sentenceTranslationUnavailable = true,
                            ),
                        )
                    }
                }
            }
        }
    }

    val onOcrBoxTap: (ReaderOcrWordBox) -> Unit = { box ->
        overlays.activeOcrWord = box
        // The OCR text layer keeps groups (bubbles/paragraphs/menu rows) on
        // its cached page lines. Cut the sentence from those lines so the
        // lookup card gets the full sentence and its translation.
        val cachedPage = listOf(page, page + 1)
            .mapNotNull { index -> ocrCache.get(bookId, index) }
            .firstOrNull { ocrPage ->
                ocrPage.lines.any { line ->
                    line.words.any { word -> word.rect == box.rect && word.text == box.text }
                }
            }
        val ocrSentence = cachedPage?.let { ReaderOcrSentence.forBox(it, box) }
        val sentence = ocrSentence?.sentence?.takeIf { it.isNotBlank() }
            ?: overlays.ocrText?.let { raw ->
                val idx = raw.indexOf(box.text)
                if (idx >= 0) runCatching { ReaderSentence.sentenceAt(raw, idx) }.getOrNull() else null
            }?.takeIf { it.isNotBlank() }
            ?: ocrParagraphs.firstOrNull { it.contains(box.text) }
        onOcrWordTap(box.asReaderWordSpan(), sentence, ocrSentence?.context)
    }

    val onEditSentence: (String) -> Unit = { raw ->
        val current = overlays.lookupState as? ReaderLookupUiState.Result
        if (current != null) {
            val clean = raw.trim()
            if (clean.isNotEmpty() && clean != current.model.sentence) {
                val model = beginSentenceEdit(current.model, clean)
                overlays.lookupJob?.cancel()
                val cached = translationCache?.get(bookId, translationSourceLang, targetLang, clean)
                if (cached != null) {
                    overlays.lookupState = ReaderLookupUiState.Result(
                        model.copy(
                            sentenceTranslation = cached,
                            sentenceTranslationLoading = false,
                            sentenceTranslationUnavailable = false,
                        ),
                    )
                } else {
                    overlays.lookupState = ReaderLookupUiState.Result(model)
                    overlays.lookupJob = scope.launch {
                        val updated = finishSentenceEdit(
                            appCtx = appCtx,
                            model = model,
                            newSentence = clean,
                            sentenceHook = sentenceHook,
                            targetLang = targetLang,
                            effectiveLangId = effectiveLangId,
                        )
                        updated.sentenceTranslation?.let { translation ->
                            translationCache?.put(
                                bookId, translationSourceLang, targetLang, clean, translation,
                            )
                        }
                        val latest = overlays.lookupState
                        if (latest is ReaderLookupUiState.Result &&
                            latest.model.word == model.word &&
                            latest.model.sentence == clean
                        ) {
                            overlays.lookupState = ReaderLookupUiState.Result(updated)
                        }
                    }
                }
            }
        }
    }

    val ready = loadState as? ImagePageLoad.Ready

    // Optional OCR text layer. Default off: no engine call, CPU or cache work
    // happens unless the user enabled the setting. When on, OCR runs off the
    // main thread after the page image is visible; stale jobs are cancelled on
    // page change and results are cached per (book, page).
    val ocrReadyPagesKey = ready?.pages
        ?.joinToString("|") { "${it.pageIndex}:${it.bitmap.width}x${it.bitmap.height}" }
        .orEmpty()
    LaunchedEffect(
        settings.ocrTextLayerEnabled,
        page,
        spreadActive,
        total,
        ocrReadyPagesKey,
        ocrTextEngine,
        effectiveLangId,
    ) {
        if (!settings.ocrTextLayerEnabled) return@LaunchedEffect
        val visible = ready ?: return@LaunchedEffect
        for (imagePage in visible.pages) {
            if (!ReaderOcrPolicy.shouldRun(
                    enabled = true,
                    pageReady = true,
                    cached = ocrCache.get(bookId, imagePage.pageIndex) != null,
                )
            ) {
                continue
            }
            ensureActive()
            val result = try {
                withContext(Dispatchers.Default) {
                    ocrTextEngine.readPage(
                        appCtx,
                        imagePage.pageIndex,
                        imagePage.bitmap,
                        effectiveLangId,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                ReaderOcrPage(
                    pageIndex = imagePage.pageIndex,
                    imageWidth = imagePage.bitmap.width,
                    imageHeight = imagePage.bitmap.height,
                    lines = emptyList(),
                    engineLabel = "failed",
                )
            }
            ensureActive()
            val unavailable = result.engineLabel == "unavailable"
            val failed = result.engineLabel == "failed"
            // Never cache "no engine" or thrown failures as an empty page:
            // after installing an OCR engine the same page must be retried.
            if (!unavailable && !failed) {
                ocrCache.put(bookId, imagePage.pageIndex, result)
            } else if (imagePage.pageIndex == page) {
                ocrSkippedPages[imagePage.pageIndex] = true
            }
            if (imagePage.pageIndex == page && result.lines.isEmpty()) {
                // Give the learner feedback instead of a silent no-op when
                // OCR cannot run (no engine installed) or finds no text.
                overlays.ocrNotice = ctx.getString(
                    when {
                        unavailable -> R.string.reader_ocr_unavailable
                        failed -> R.string.reader_ocr_failed
                        else -> R.string.reader_ocr_empty
                    },
                )
            }
            onOcrPageText?.invoke(
                imagePage.pageIndex,
                result.lines.joinToString("\n") { it.text },
            )
            ocrRevision++
        }
    }

    val currentEffectiveLang by rememberUpdatedState(effectiveLangId)
    val currentPageIndex by rememberUpdatedState(page)
    val onLookupPage: () -> Unit = {
        val currentPage = ready?.let { state ->
            state.pages.firstOrNull { it.pageIndex == page } ?: state.pages.firstOrNull()
        }
        if (currentPage != null && !overlays.ocrRunning) {
            val requestedLang = effectiveLangId
            val requestedPage = currentPage.pageIndex
            overlays.ocrRunning = true
            overlays.ocrNotice = null
            overlays.closeOcr()
            overlays.closeLookup()
            scope.launch {
                val outcome = try {
                    withContext(Dispatchers.IO) {
                        ocrHook.readPage(appCtx, currentPage.page, currentPage.bitmap, requestedLang)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    ReaderPageOcrResult.Unavailable
                }
                // The page turned or the book language changed while OCR ran:
                // drop the stale result instead of overlaying it on the new
                // page or language. Those change effects already cleared the
                // running indicator, so leave the overlay state alone.
                if (requestedLang != currentEffectiveLang || requestedPage != currentPageIndex) return@launch
                overlays.ocrRunning = false
                when (outcome) {
                    is ReaderPageOcrResult.Text -> {
                        overlays.ocrText = outcome.text
                        overlays.ocrNotice = null
                    }
                    ReaderPageOcrResult.NoText -> {
                        overlays.ocrText = null
                        overlays.ocrNotice = ctx.getString(R.string.reader_ocr_empty)
                    }
                    ReaderPageOcrResult.Unavailable -> {
                        overlays.ocrText = null
                        overlays.ocrNotice = ctx.getString(R.string.reader_ocr_coming)
                    }
                }
            }
        }
    }

    // Keep the hoisted overlay host in sync with this body's live readiness
    // and handlers (the host renders above the chrome layer).
    val ocrTickForAwaiting = ocrRevision
    val awaitingOcr = settings.ocrTextLayerEnabled && ready != null &&
        ocrTickForAwaiting >= 0 && ready.pages.any {
            ocrCache.get(bookId, it.pageIndex) == null && ocrSkippedPages[it.pageIndex] != true
        }
    val boxesAvailable = settings.ocrTextLayerEnabled && ready != null &&
        ocrTickForAwaiting >= 0 && ready.pages.any {
            ocrCache.get(bookId, it.pageIndex)?.lines?.isNotEmpty() == true
        }
    SideEffect {
        overlays.pageReady = ready != null
        overlays.lookupPageHandler = onLookupPage
        overlays.ocrWordTap = onOcrWordTap
        overlays.sentenceEditHandler = onEditSentence
        overlays.ocrAwaiting = awaitingOcr
        overlays.ocrBoxesAvailable = boxesAvailable
        if (overlays.ocrParagraphs != ocrParagraphs) overlays.ocrParagraphs = ocrParagraphs
    }

    val pageAlpha by animateFloatAsState(
        targetValue = if (ready != null) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
        label = "readerImagePageAlpha",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0B0A10)),
    ) {
        when (val state = loadState) {
            ImagePageLoad.Loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.reader_loading_page),
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 14.sp,
                    )
                }
            }
            ImagePageLoad.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(R.string.reader_page_load_failed),
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    ReaderActionButton(
                        text = stringResource(R.string.reader_retry),
                        onClick = { attempt++ },
                        compact = true,
                    )
                }
            }
            is ImagePageLoad.Ready -> {
                val rtl = state.rtl
                val order = if (spreadActive) {
                    ReaderNav.spreadVisualOrder(page, total, rtl)
                } else {
                    listOf(page)
                }
                val byIndex = remember(state) { state.pages.associateBy { it.pageIndex } }
                val visualPages = order.mapNotNull { byIndex[it] }.ifEmpty { state.pages.take(1) }
                val slots = visualPages.size.coerceAtLeast(1)
                val firstBitmap = visualPages.firstOrNull()?.bitmap
                val pageAspect = if (firstBitmap != null && firstBitmap.height > 0) {
                    firstBitmap.width.toFloat() / firstBitmap.height.toFloat()
                } else {
                    1f
                }
                val fit = settings.imageFit

                var containerSize by remember { mutableStateOf(IntSize.Zero) }
                var zoom by remember(page, spreadActive, fit, slots, pageAspect) {
                    mutableFloatStateOf(1f)
                }
                var offset by remember(page, spreadActive, fit, slots, pageAspect) {
                    mutableStateOf(OffsetZero)
                }
                val centerTap = remember(page, spreadActive, fit, slots, pageAspect) {
                    CenterTapState()
                }
                LaunchedEffect(page, spreadActive, fit, slots, pageAspect, containerSize) {
                    zoom = 1f
                    offset = Offset(
                        x = 0f,
                        y = ReaderZoomMath.initialOffsetY(
                            fit = fit,
                            containerWidth = containerSize.width.toFloat(),
                            containerHeight = containerSize.height.toFloat(),
                            pageAspect = pageAspect,
                            pageSlots = slots,
                        ),
                    )
                }
                DisposableEffect(centerTap) {
                    onDispose {
                        centerTap.pending?.cancel()
                        centerTap.pending = null
                    }
                }

                val viewConfig = LocalViewConfiguration.current
                val touchSlop = viewConfig.touchSlop
                val swipeThreshold = with(density) { 56.dp.toPx() }

                val handleCenterTap: () -> Unit = {
                    val now = System.currentTimeMillis()
                    if (now - centerTap.lastTapAt <= DOUBLE_TAP_WINDOW_MS) {
                        centerTap.lastTapAt = 0L
                        centerTap.pending?.cancel()
                        centerTap.pending = null
                        val width = containerSize.width.toFloat()
                        val height = containerSize.height.toFloat()
                        val base = ReaderZoomMath.baseScale(fit, width, height, pageAspect, slots)
                        val targetZoom = ReaderZoomMath.doubleTapZoom(zoom, base)
                        zoom = targetZoom
                        if (targetZoom <= 1.01f) {
                            offset = Offset(
                                x = 0f,
                                y = ReaderZoomMath.initialOffsetY(fit, width, height, pageAspect, slots),
                            )
                        } else {
                            val totalScale = ReaderZoomMath.totalScale(base, targetZoom)
                            val bounds = ReaderZoomMath.panBounds(
                                width, height, pageAspect, slots, totalScale,
                            )
                            val (cx, cy) = ReaderZoomMath.clampOffset(offset.x, offset.y, bounds)
                            offset = Offset(cx, cy)
                        }
                    } else {
                        centerTap.lastTapAt = now
                        centerTap.pending?.cancel()
                        centerTap.pending = scope.launch {
                            delay(DOUBLE_TAP_WINDOW_MS)
                            centerTap.lastTapAt = 0L
                            onToggleChrome()
                        }
                    }
                }

                val currentOnPageChange by rememberUpdatedState(onPageChange)
                val currentOnCenterTap by rememberUpdatedState(handleCenterTap)
                val currentOnOcrBoxTap by rememberUpdatedState(onOcrBoxTap)

                // Map a tap in the gesture container through zoom/pan, the slot
                // layout and ContentScale.Fit centring to an OCR word box.
                fun hitOcrWordAt(viewX: Float, viewY: Float): ReaderOcrWordBox? {
                    if (!settings.ocrTextLayerEnabled) return null
                    val width = containerSize.width.toFloat()
                    val height = containerSize.height.toFloat()
                    if (width <= 0f || height <= 0f) return null
                    val base = ReaderZoomMath.baseScale(fit, width, height, pageAspect, slots)
                    val total = ReaderZoomMath.totalScale(base, zoom)
                    val slotPoint = ReaderOcrGeometry.viewPointToSlot(
                        viewX = viewX,
                        viewY = viewY,
                        containerWidth = width,
                        containerHeight = height,
                        slots = slots,
                        totalScale = total,
                        offsetX = offset.x,
                        offsetY = offset.y,
                    ) ?: return null
                    val slotPage = visualPages.getOrNull(slotPoint.slotIndex) ?: return null
                    val ocrPage = ocrCache.get(bookId, slotPage.pageIndex) ?: return null
                    val slotWidth = width / slots
                    val fitted = ReaderOcrGeometry.fittedImageRect(
                        slotWidth = slotWidth,
                        slotHeight = height,
                        imageWidth = ocrPage.imageWidth.toFloat(),
                        imageHeight = ocrPage.imageHeight.toFloat(),
                    )
                    val (imageX, imageY) = ReaderOcrGeometry.slotPointToImage(
                        localX = slotPoint.localX,
                        localY = slotPoint.localY,
                        fitted = fitted,
                        imageWidth = ocrPage.imageWidth.toFloat(),
                        imageHeight = ocrPage.imageHeight.toFloat(),
                    ) ?: return null
                    return ReaderOcrGeometry.hitTestWord(ocrPage, imageX, imageY)
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { containerSize = it }
                        .pointerInput(
                            page, total, rtl, step, spreadActive, fit, slots, pageAspect,
                            touchSlop, swipeThreshold, settings.ocrTextLayerEnabled,
                            ocrCache, effectiveLangId,
                        ) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val startPos = down.position
                                var totalPan = OffsetZero
                                var moved = false
                                var multiTouch = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break
                                    val width = containerSize.width.toFloat()
                                    val height = containerSize.height.toFloat()
                                    if (pressed.size >= 2) {
                                        multiTouch = true
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        val centroid = event.calculateCentroid(useCurrent = true)
                                        if (width > 0f && height > 0f) {
                                            val base = ReaderZoomMath.baseScale(
                                                fit, width, height, pageAspect, slots,
                                            )
                                            val oldZoom = zoom
                                            val newZoom = ReaderZoomMath.clampZoom(
                                                oldZoom * zoomChange, base,
                                            )
                                            val oldTotal = ReaderZoomMath.totalScale(base, oldZoom)
                                            val newTotal = ReaderZoomMath.totalScale(base, newZoom)
                                            if (newZoom != oldZoom || panChange != OffsetZero) {
                                                val focusX = centroid.x - width / 2f
                                                val focusY = centroid.y - height / 2f
                                                val (nx, ny) = ReaderZoomMath.focalZoomOffset(
                                                    oldTotalScale = oldTotal,
                                                    newTotalScale = newTotal,
                                                    focusX = focusX,
                                                    focusY = focusY,
                                                    currentOffsetX = offset.x,
                                                    currentOffsetY = offset.y,
                                                    panX = panChange.x,
                                                    panY = panChange.y,
                                                )
                                                val bounds = ReaderZoomMath.panBounds(
                                                    width, height, pageAspect, slots, newTotal,
                                                )
                                                val (cx, cy) = ReaderZoomMath.clampOffset(nx, ny, bounds)
                                                zoom = newZoom
                                                offset = Offset(cx, cy)
                                            }
                                        }
                                        event.changes.forEach { it.consume() }
                                    } else {
                                        val change = pressed.first()
                                        val delta = change.position - change.previousPosition
                                        totalPan += delta
                                        if (delta.getDistance() > 0.5f && totalPan.getDistance() > touchSlop) {
                                            moved = true
                                        }
                                        if (!multiTouch && width > 0f && height > 0f) {
                                            val base = ReaderZoomMath.baseScale(
                                                fit, width, height, pageAspect, slots,
                                            )
                                            val totalScale = ReaderZoomMath.totalScale(base, zoom)
                                            if (totalScale > 1.01f) {
                                                val fitWidthIdle =
                                                    fit == ReaderImageFit.FIT_WIDTH && zoom <= 1.01f
                                                val horizontalIntent = fitWidthIdle &&
                                                    abs(totalPan.x) > abs(totalPan.y) * 1.2f &&
                                                    abs(totalPan.x) > touchSlop
                                                if (!horizontalIntent) {
                                                    val bounds = ReaderZoomMath.panBounds(
                                                        width, height, pageAspect, slots, totalScale,
                                                    )
                                                    val (cx, cy) = ReaderZoomMath.clampOffset(
                                                        offset.x + delta.x,
                                                        offset.y + delta.y,
                                                        bounds,
                                                    )
                                                    offset = Offset(cx, cy)
                                                    change.consume()
                                                }
                                            }
                                        }
                                    }
                                }
                                if (multiTouch) return@awaitEachGesture
                                val width = containerSize.width.toFloat()
                                val height = containerSize.height.toFloat()
                                val base = ReaderZoomMath.baseScale(
                                    fit, width, height, pageAspect, slots,
                                )
                                val isTap = !moved || totalPan.getDistance() < touchSlop
                                if (isTap) {
                                    val ocrWord = if (settings.ocrTextLayerEnabled) {
                                        hitOcrWordAt(startPos.x, startPos.y)
                                    } else {
                                        null
                                    }
                                    if (ocrWord != null) {
                                        overlays.activeOcrWord = ocrWord
                                        currentOnOcrBoxTap(ocrWord)
                                    } else if (zoom > 1.01f) {
                                        zoom = 1f
                                        offset = Offset(
                                            x = 0f,
                                            y = ReaderZoomMath.initialOffsetY(
                                                fit, width, height, pageAspect, slots,
                                            ),
                                        )
                                    } else if (width > 0f) {
                                        when (ReaderNav.tapZone(startPos.x, width)) {
                                            ReaderTapZone.CENTER -> currentOnCenterTap()
                                            ReaderTapZone.LEFT, ReaderTapZone.RIGHT -> {
                                                val target = ReaderNav.pageForTapZone(
                                                    zone = ReaderNav.tapZone(startPos.x, width),
                                                    current = page,
                                                    pageCount = total,
                                                    rtl = rtl,
                                                    step = step,
                                                )
                                                if (target != null && target != page) {
                                                    currentOnPageChange(target)
                                                }
                                            }
                                        }
                                    }
                                } else if (
                                    zoom <= 1.01f &&
                                    abs(totalPan.x) > abs(totalPan.y) &&
                                    abs(totalPan.x) >= swipeThreshold
                                ) {
                                    val target = ReaderNav.pageAfterSwipe(
                                        current = page,
                                        pageCount = total,
                                        dragRight = totalPan.x > 0f,
                                        rtl = rtl,
                                        step = step,
                                    )
                                    if (target != page) currentOnPageChange(target)
                                }
                            }
                        },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val width = size.width
                                val height = size.height
                                val base = ReaderZoomMath.baseScale(fit, width, height, pageAspect, slots)
                                val total = ReaderZoomMath.totalScale(base, zoom)
                                scaleX = total
                                scaleY = total
                                translationX = offset.x
                                translationY = offset.y
                                alpha = pageAlpha
                            },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        visualPages.forEach { imagePage ->
                            key(imagePage.pageIndex) {
                                val imageBitmap = remember(imagePage.bitmap) {
                                    imagePage.bitmap.asImageBitmap()
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                ) {
                                    Image(
                                        bitmap = imageBitmap,
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Fit,
                                    )
                                    // OCR reading overlay boxes live inside the zoomed Row, so they
                                    // scale exactly with the page image at any zoom/pan.
                                    if (settings.ocrTextLayerEnabled &&
                                        containerSize.width > 0 &&
                                        containerSize.height > 0
                                    ) {
                                        val ocrTick = ocrRevision
                                        val ocrPage = if (ocrTick >= 0) {
                                            ocrCache.get(bookId, imagePage.pageIndex)
                                        } else {
                                            null
                                        }
                                        if (ocrPage != null && ocrPage.lines.isNotEmpty()) {
                                            val slotWidthPx = containerSize.width.toFloat() / slots
                                            val slotHeightPx = containerSize.height.toFloat()
                                            val fitted = remember(
                                                slotWidthPx,
                                                slotHeightPx,
                                                ocrPage.imageWidth,
                                                ocrPage.imageHeight,
                                            ) {
                                                ReaderOcrGeometry.fittedImageRect(
                                                    slotWidth = slotWidthPx,
                                                    slotHeight = slotHeightPx,
                                                    imageWidth = ocrPage.imageWidth.toFloat(),
                                                    imageHeight = ocrPage.imageHeight.toFloat(),
                                                )
                                            }
                                            ReaderOcrOverlay(
                                                page = ocrPage,
                                                fitted = fitted,
                                                selected = overlays.activeOcrWord,
                                                showAllBoxes = overlays.ocrBoxesVisible,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (overlayState == null) {
            ReaderImageOverlays(
                overlay = overlays,
                settings = settings,
                wordStates = wordStates,
                onSetWordStatus = onSetWordStatus,
                showLookupPageChip = chromeVisible && !settings.ocrTextLayerEnabled,
                sourceLangId = effectiveLangId,
                chromeVisible = chromeVisible,
                onSaveWordAudio = onSaveWordAudio,
                onSaveSentenceAudio = onSaveSentenceAudio,
            )
        }
    }
}

/**
 * Transient overlays for the image reader (look-up-on-page chip, OCR
 * progress/notice/card, word lookup card), drawn in a BoxScope layer above
 * the chrome. The host pads the layer clear of top/bottom chrome while it is
 * visible; a standalone body draws the same content in its own Box.
 */
@Composable
internal fun BoxScope.ReaderImageOverlays(
    overlay: ReaderImageOverlayState,
    settings: ReaderSettings,
    wordStates: Map<String, KnowledgeStatus>,
    onSetWordStatus: (String, String?, KnowledgeStatus) -> Unit,
    showLookupPageChip: Boolean,
    sourceLangId: SourceLangId? = null,
    chromeVisible: Boolean = true,
    onSaveWordAudio: ((String) -> Unit)? = null,
    onSaveSentenceAudio: ((String) -> Unit)? = null,
) {
    val retro = LocalRetroStyle.current
    if (showLookupPageChip && overlay.pageReady && !settings.ocrTextLayerEnabled) {
        ReaderChipButton(
            text = stringResource(R.string.reader_lookup_page),
            onClick = { overlay.lookupPageHandler?.invoke() },
            enabled = overlay.lookupPageHandler != null && !overlay.ocrRunning,
            fill = retro.panel,
            textColor = retro.text,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp),
        )
    } else if (settings.ocrTextLayerEnabled && overlay.pageReady &&
        overlay.ocrBoxesAvailable && (chromeVisible || !overlay.ocrBoxesVisible)
    ) {
        // The OCR word grid helps find tappable text, but on manga it also
        // covers the art. One tap hides the grid (tap lookup still works);
        // the chip stays visible while hidden so boxes can be brought back.
        val stateLabel = stringResource(if (overlay.ocrBoxesVisible) R.string.reader_on else R.string.reader_off)
        ReaderChipButton(
            text = stringResource(R.string.reader_ocr_boxes_toggle, stateLabel),
            onClick = { overlay.ocrBoxesVisible = !overlay.ocrBoxesVisible },
            fill = retro.panel,
            textColor = retro.text,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp),
        )
    }

    // Small non-intrusive indicator while the OCR text layer reads a page.
    if (settings.ocrTextLayerEnabled && overlay.pageReady && overlay.ocrAwaiting) {
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(10.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(retro.panel)
                .border(2.dp, retro.ink, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReaderIndeterminateBar(
                modifier = Modifier
                    .width(44.dp)
                    .height(7.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.reader_ocr_running),
                color = retro.text,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }

    val notice = overlay.ocrNotice
    if (notice != null) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(12.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(retro.panel)
                .border(2.dp, retro.ink, RoundedCornerShape(10.dp))
                .clickable { overlay.ocrNotice = null }
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                text = notice,
                color = retro.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    } else if (overlay.ocrRunning) {
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(12.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(retro.panel)
                .border(2.dp, retro.ink, RoundedCornerShape(10.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReaderIndeterminateBar(
                modifier = Modifier
                    .width(52.dp)
                    .height(8.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.reader_ocr_running),
                color = retro.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }

    if (overlay.ocrText != null) {
        ReaderOcrCard(
            paragraphs = overlay.ocrParagraphs,
            spans = overlay.ocrSpans,
            fontScale = settings.fontScale,
            onWordTap = { span -> overlay.ocrWordTap?.invoke(span, null, null) },
            onWordTapWithSentence = { span, sentence -> overlay.ocrWordTap?.invoke(span, sentence, null) },
            onClose = { overlay.closeOcr() },
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(8.dp),
        )
    }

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
        preferSentenceTab = true,
        onSaveWordAudio = onSaveWordAudio,
        onSaveSentenceAudio = onSaveSentenceAudio,
    )
}

private const val DOUBLE_TAP_WINDOW_MS = 280L
private val OffsetZero = Offset.Zero

private fun buildReadyFromCache(
    cache: ReaderLruCache<Int, CachedImagePage>,
    page: Int,
    total: Int,
    spreadActive: Boolean,
    rtlOverride: Boolean?,
    bookRtl: Boolean,
): ImagePageLoad.Ready? {
    val first = cache.get(page) ?: return null
    val wantNext = spreadActive && page + 1 < total
    val second = if (wantNext) cache.get(page + 1) else null
    if (wantNext && second == null) return null
    val pages = ArrayList<ReaderImagePage>(2)
    pages.add(ReaderImagePage(page, first.page, first.bitmap))
    if (second != null) {
        pages.add(ReaderImagePage(page + 1, second.page, second.bitmap))
    }
    val rtl = ReaderNav.effectiveRtl(rtlOverride, first.page.rtl, bookRtl)
    return ImagePageLoad.Ready(pages, rtl)
}

private suspend fun loadDecodedPage(
    document: BookDocument,
    cache: ReaderLruCache<Int, CachedImagePage>,
    index: Int,
    maxDim: Int,
): CachedImagePage? {
    cache.get(index)?.let { return it }
    return withContext(Dispatchers.IO) {
        val page = try {
            document.page(index)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        if (page !is BookPage.Image) return@withContext null
        val bitmap = ReaderBitmaps.decodeBitmapFile(page.imagePath, maxDim) ?: return@withContext null
        val decoded = CachedImagePage(page, bitmap)
        cache.put(index, decoded)
        decoded
    }
}

@Composable
internal fun ReaderOcrCard(
    paragraphs: List<String>,
    spans: List<List<ReaderWordSpan>>,
    fontScale: Float,
    onWordTap: (ReaderWordSpan) -> Unit,
    onWordTapWithSentence: ((ReaderWordSpan, String?) -> Unit)? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    ReaderWindow(
        titleBarColor = retro.titleBerry,
        modifier = modifier,
        titleBar = {
            Text(
                text = stringResource(R.string.reader_ocr_title),
                color = retro.titleInk,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            ReaderChipButton(
                text = stringResource(R.string.reader_lookup_close),
                onClick = onClose,
                fill = retro.panel,
                textColor = retro.text,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 230.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            if (paragraphs.isEmpty()) {
                Text(
                    text = stringResource(R.string.reader_ocr_empty),
                    color = retro.textMuted,
                    fontSize = 13.sp,
                )
            } else {
                paragraphs.forEachIndexed { index, paragraph ->
                    ReaderTokenizedParagraph(
                        paragraph = paragraph,
                        spans = spans.getOrNull(index).orEmpty(),
                        fontScale = fontScale,
                        lineHeightScale = 1.55f,
                        fontFamily = FontFamily.SansSerif,
                        textColor = retro.text,
                        tokenColor = retro.accent,
                        readingColor = retro.textMuted,
                        showFurigana = false,
                        onWordTap = onWordTap,
                        onWordTapWithSentence = onWordTapWithSentence,
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}
