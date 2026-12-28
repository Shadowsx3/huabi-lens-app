package com.huabi.lens.ui.reader

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.HintTextAnnotation
import com.huabi.lens.language.HintTextKind
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageEngine
import com.huabi.lens.language.SourceLanguageEngines
import com.huabi.lens.language.TokenSpan
import com.huabi.lens.reader.BookDocument
import com.huabi.lens.reader.BookPage
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.ReaderStudyText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface TextPageLoad {
    data object Loading : TextPageLoad
    data object Error : TextPageLoad
    data class Ready(val page: BookPage) : TextPageLoad
}

/**
 * Flowing text reader body for EPUB and plain-text pages.
 *
 * Comfort features: generous serif/sans typography, calm paper/sepia/dark/dim
 * palettes, adjustable font scale and line spacing, inline furigana toggle,
 * word tap lookup (non-blocking bottom card) and long-press sentence
 * translation hook. Each page's tokens are computed off the main thread and
 * cached per page index.
 */
/** Bottom chrome height reserved while the top/bottom controls are visible. */
private const val BOTTOM_CHROME_RESERVE_DP = 176

@Composable
fun ReaderTextBody(
    document: BookDocument,
    page: Int,
    settings: ReaderSettings,
    onToggleChrome: () -> Unit,
    sentenceHook: ReaderSentenceTranslationHook,
    sourceLangCode: String,
    targetLang: String,
    /** Called when a word/sentence is tapped: the host may read the tapped
     *  sentence aloud (Read sentence on tap, on by default). */
    onReadSentenceOnTap: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    tokenCachePages: Int = 12,
    sentenceUnits: List<ReaderPageSentence> = emptyList(),
    selectedSentenceIndex: Int = 0,
    onSelectSentence: (Int) -> Unit = {},
    spokenSentenceIndex: Int? = null,
    spokenRange: IntRange? = null,
    sentenceTranslations: Map<Int, String> = emptyMap(),
    wordStates: Map<String, KnowledgeStatus> = emptyMap(),
    onSetWordStatus: (String, String?, KnowledgeStatus) -> Unit = { _, _, _ -> },
    showVocab: Boolean = false,
    onDismissVocab: () -> Unit = {},
    sentenceModeEnabled: Boolean = settings.sentenceModeEnabled,
    chromeVisible: Boolean = false,
    /** Extra top chrome height beyond the base chrome inset (sentence bar,
     *  translation/TTS notices) so sentence mode never hides the first line. */
    chromeExtraTopDp: Float = 0f,
    sourceLangId: com.huabi.lens.language.SourceLangId? = null,
    /**
     * Hoisted transient-overlay state (lookup + sentence cards). When the
     * document host passes its own instance it also renders the cards above
     * the chrome layer; null keeps the standalone body drawing them itself.
     */
    overlayState: ReaderTextOverlayState? = null,
    /**
     * Shared per-book sentence translation cache (same instance used by
     * sentence mode). When supplied, lookup-card, edited and long-press
     * sentence translations reuse it instead of calling the translator again.
     */
    translationCache: ReaderTranslationCache? = null,
    /** Optional save-audio callbacks for the lookup and sentence cards (standalone use). */
    onSaveWordAudio: ((String) -> Unit)? = null,
    onSaveSentenceAudio: ((String) -> Unit)? = null,
) {
    val appCtx = LocalContext.current.applicationContext
    val fallbackLangId = remember(appCtx) {
        runCatching { Prefs(appCtx).sourceLangId }.getOrDefault(SourceLangId.JA)
    }
    val effectiveLangId = remember(sourceLangId, sourceLangCode, fallbackLangId) {
        sourceLangId ?: SourceLangId.fromCode(sourceLangCode) ?: fallbackLangId
    }
    // Rebuild the token cache whenever the book language changes so spans
    // tokenized by the previous language engine never leak into the new one.
    val tokenCache = remember(document, tokenCachePages, effectiveLangId) {
        ReaderLruCache<Int, List<List<ReaderWordSpan>>>(tokenCachePages.coerceAtLeast(1))
    }
    var tokenCacheRevision by remember(document) { mutableIntStateOf(0) }
    DisposableEffect(tokenCache) {
        onDispose { tokenCache.clear() }
    }
    val configuration = LocalConfiguration.current
    val isWide = remember(configuration.screenWidthDp, configuration.screenHeightDp) {
        ReaderNav.isWideForSpread(configuration.screenWidthDp, configuration.screenHeightDp)
    }
    key(document, page) {
        ReaderTextPage(
            document = document,
            page = page,
            tokenCache = tokenCache,
            tokenCacheRevision = tokenCacheRevision,
            onTokenCacheUpdated = { tokenCacheRevision++ },
            isWide = isWide,
            settings = settings,
            onToggleChrome = onToggleChrome,
            sentenceHook = sentenceHook,
            targetLang = targetLang,
            onReadSentenceOnTap = onReadSentenceOnTap,
            modifier = modifier,
            sentenceUnits = sentenceUnits,
            selectedSentenceIndex = selectedSentenceIndex,
            onSelectSentence = onSelectSentence,
            spokenSentenceIndex = spokenSentenceIndex,
            spokenRange = spokenRange,
            sentenceTranslations = sentenceTranslations,
            wordStates = wordStates,
            onSetWordStatus = onSetWordStatus,
            showVocab = showVocab,
            onDismissVocab = onDismissVocab,
            chromeVisible = chromeVisible,
            chromeExtraTopDp = chromeExtraTopDp,
            sourceLangId = effectiveLangId,
            overlayState = overlayState,
            translationCache = translationCache,
            onSaveWordAudio = onSaveWordAudio,
            onSaveSentenceAudio = onSaveSentenceAudio,
        )
    }
}

@Composable
private fun ReaderTextPage(
    document: BookDocument,
    page: Int,
    tokenCache: ReaderLruCache<Int, List<List<ReaderWordSpan>>>,
    tokenCacheRevision: Int,
    onTokenCacheUpdated: () -> Unit,
    isWide: Boolean,
    settings: ReaderSettings,
    onToggleChrome: () -> Unit,
    sentenceHook: ReaderSentenceTranslationHook,
    targetLang: String,
    onReadSentenceOnTap: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    sentenceUnits: List<ReaderPageSentence> = emptyList(),
    selectedSentenceIndex: Int = 0,
    onSelectSentence: (Int) -> Unit = {},
    spokenSentenceIndex: Int? = null,
    spokenRange: IntRange? = null,
    sentenceTranslations: Map<Int, String> = emptyMap(),
    wordStates: Map<String, KnowledgeStatus> = emptyMap(),
    onSetWordStatus: (String, String?, KnowledgeStatus) -> Unit = { _, _, _ -> },
    showVocab: Boolean = false,
    onDismissVocab: () -> Unit = {},
    chromeVisible: Boolean = false,
    chromeExtraTopDp: Float = 0f,
    sourceLangId: com.huabi.lens.language.SourceLangId? = null,
    overlayState: ReaderTextOverlayState? = null,
    translationCache: ReaderTranslationCache? = null,
    onSaveWordAudio: ((String) -> Unit)? = null,
    onSaveSentenceAudio: ((String) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val scope = rememberCoroutineScope()
    val overlays = overlayState ?: remember { ReaderTextOverlayState() }

    var loadState by remember { mutableStateOf<TextPageLoad>(TextPageLoad.Loading) }
    var attempt by remember { mutableIntStateOf(0) }
    // Active sentence position inside the scroll viewport, in pixels relative
    // to the viewport top. Drives TTS auto-scroll that keeps the spoken
    // sentence inside the band between the top and bottom chrome overlays.
    var activeBlockTop by remember { mutableStateOf(Float.NaN) }
    var activeBlockHeight by remember { mutableStateOf(0f) }
    var viewportTop by remember { mutableStateOf(0f) }
    var viewportHeight by remember { mutableStateOf(0) }

    val fallbackLangId = remember(appCtx) {
        runCatching { Prefs(appCtx).sourceLangId }.getOrDefault(SourceLangId.JA)
    }
    val effectiveLangId = sourceLangId ?: fallbackLangId
    val translationBookId = document.meta.id
    val translationSourceLang = effectiveLangId.code
    val sentenceLangCode = effectiveLangId.code
    val appFallbackLang = remember(appCtx) {
        runCatching { Prefs(appCtx).sourceLangId }.getOrDefault(SourceLangId.JA)
    }
    // Shared translation path for lookup-card, edited and long-press
    // sentences: reuses the sentence-mode LRU (same key) and routes the
    // sentence to its own language engine (Thai inside an English textbook,
    // Japanese inside a Korean textbook) so non-CJK and mixed books behave
    // like sentence mode.
    suspend fun translateSentence(sentence: String): ReaderSentenceTranslationResult {
        translationCache?.get(translationBookId, translationSourceLang, targetLang, sentence)?.let {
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
            translationCache?.put(translationBookId, translationSourceLang, targetLang, sentence, outcome.translation)
        }
        return outcome
    }
    val showReadingHints = settings.furiganaVisible && ReaderBookLanguage.supportsReadingHints(effectiveLangId)
    val engine = remember(appCtx, effectiveLangId) {
        runCatching {
            SourceLanguageEngines.get(appCtx, effectiveLangId)
        }.getOrNull()
    }

    LaunchedEffect(page, attempt) {
        loadState = TextPageLoad.Loading
        val loaded = try {
            withContext(Dispatchers.IO) { document.page(page) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        loadState = if (loaded == null) TextPageLoad.Error else TextPageLoad.Ready(loaded)
    }

    val readyPage = (loadState as? TextPageLoad.Ready)?.page
    val textPage = readyPage as? BookPage.Text
    val paragraphs: List<String> = if (textPage != null) {
        remember(textPage) {
            ReaderTextFormatting.withoutRepeatedTitle(
                ReaderTextFormatting.paragraphsForText(textPage.text, textPage.html),
                textPage.title,
            )
        }
    } else {
        emptyList()
    }

    val cachedSpans: List<List<ReaderWordSpan>>? =
        if (tokenCacheRevision >= 0) tokenCache.get(page) else null

    LaunchedEffect(page, paragraphs, engine, tokenCacheRevision) {
        if (textPage != null && paragraphs.isNotEmpty() && tokenCache.get(page) == null && engine != null) {
            val computed = withContext(Dispatchers.Default) {
                paragraphs.map { paragraph -> tokenizeReaderSpans(engine, paragraph) }
            }
            tokenCache.put(page, computed)
            onTokenCacheUpdated()
        }
    }

    val onWordTap: (ReaderWordSpan, String?) -> Unit = { span, rawSentence ->
        overlays.lookupJob?.cancel()
        overlays.sentence = null
        val sentence = rawSentence?.trim()?.takeIf { it.isNotEmpty() && it != span.surface.trim() }
        if (sentence != null) onReadSentenceOnTap(sentence)
        // The paragraph around the sentence is offered in the sentence
        // adjust dialog so the learner can extend it with one tap.
        val paragraphContext = if (sentence == null) null else {
            paragraphs.firstOrNull { it.contains(sentence) }
                ?: paragraphs.firstOrNull { it.contains(span.surface) }
        }?.replace(Regex("\\s*\\n+\\s*"), " ")?.trim()
            ?.takeIf { it.isNotEmpty() && it != sentence }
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
                resolved.copy(sentenceContext = paragraphContext)
            } else {
                resolved
            }
            overlays.lookupState = ReaderLookupUiState.Result(model)
            if (sentence != null) {
                val outcome = translateSentence(sentence)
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

    val onEditSentence: (String) -> Unit = { raw ->
        val current = overlays.lookupState as? ReaderLookupUiState.Result
        if (current != null) {
            val clean = raw.trim()
            if (clean.isNotEmpty() && clean != current.model.sentence) {
                val model = beginSentenceEdit(current.model, clean)
                overlays.lookupJob?.cancel()
                val cached = translationCache?.get(translationBookId, translationSourceLang, targetLang, clean)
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
                                translationBookId, translationSourceLang, targetLang, clean, translation,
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

    SideEffect { overlays.sentenceEditHandler = onEditSentence }

    val onSentence: (String) -> Unit = { rawSentence ->
        val sentence = rawSentence.trim()
        if (sentence.isNotEmpty()) {
            overlays.sentenceJob?.cancel()
            overlays.sentence = ReaderSentenceUiState.Loading(sentence)
            overlays.sentenceJob = scope.launch {
                val result = translateSentence(sentence)
                overlays.sentence = when (result) {
                    is ReaderSentenceTranslationResult.Text -> ReaderSentenceUiState.Done(
                        source = sentence,
                        translation = result.translation,
                    )
                    ReaderSentenceTranslationResult.Unavailable -> ReaderSentenceUiState.Notice(
                        source = sentence,
                        message = ctx.getString(R.string.reader_sentence_coming),
                    )
                }
            }
        }
    }

    val palette = ReaderPaperPalettes.forPaper(settings.paper)
    val paper = Color(palette.backgroundArgb)
    val ink = Color(palette.textArgb)
    val tokenInk = Color(palette.tokenArgb)
    val muted = Color(palette.mutedArgb)
    val rule = Color(palette.ruleArgb)

    val baseSp = ReaderNav.BASE_FONT_SP * settings.fontScale
    val lineSp = baseSp * settings.lineHeightScale
    val titleSp = baseSp * 1.3f
    val titleLineSp = titleSp * 1.35f
    val paragraphGap = (baseSp * 0.62f).coerceIn(10f, 26f).dp
    val fontFamily = if (settings.typeface == ReaderTypeface.SERIF) FontFamily.Serif else FontFamily.SansSerif

    val speaking = spokenSentenceIndex != null
    val renderSentenceBlocks = settings.sentenceModeEnabled || speaking
    val visuals = remember(
        sentenceUnits.size, selectedSentenceIndex, spokenSentenceIndex, speaking, settings.sentenceModeEnabled,
    ) {
        ReaderSentences.visuals(
            total = sentenceUnits.size,
            selected = selectedSentenceIndex,
            spoken = spokenSentenceIndex,
            speaking = speaking,
            sentenceMode = settings.sentenceModeEnabled,
        )
    }
    val unitsByParagraph = remember(sentenceUnits) { sentenceUnits.groupBy { it.paragraphIndex } }
    val activeSentence = ReaderSentences.activeSentenceIndex(
        sentenceUnits.size, selectedSentenceIndex, spokenSentenceIndex, speaking,
    )
    val activeRequester = remember { BringIntoViewRequester() }
    val density = LocalDensity.current
    val currentChromeVisible by rememberUpdatedState(chromeVisible)
    val vocabItems = remember(paragraphs, cachedSpans, wordStates) {
        val spansByParagraph = paragraphs.indices.map { cachedSpans?.getOrNull(it).orEmpty() }
        ReaderStudySpans.pageVocabulary(paragraphs, spansByParagraph, wordStates, limit = 200)
    }
    val isDarkPaper = settings.paper == ReaderPaper.DARK || settings.paper == ReaderPaper.DIM
    val sentenceBg = if (isDarkPaper) Color(0xFFFFD76A).copy(alpha = 0.12f) else Color(0xFFE9B949).copy(alpha = 0.24f)
    val spokenBg = if (isDarkPaper) Color(0xFFFFD76A).copy(alpha = 0.20f) else Color(0xFFE9B949).copy(alpha = 0.34f)
    val sentenceBorder = Color(0xFFD9912B).copy(alpha = 0.78f)
    val karaokeWordColor = if (isDarkPaper) Color(0xFFFFD76A) else Color(0xFFF2B93B)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(paper),
    ) {
        when (val state = loadState) {
            TextPageLoad.Loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.reader_loading_page),
                        color = ink.copy(alpha = 0.7f),
                        fontSize = 14.sp,
                    )
                }
            }
            TextPageLoad.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(R.string.reader_page_load_failed),
                        color = ink,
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
            is TextPageLoad.Ready -> {
                if (textPage != null) {
                    val scroll = rememberScrollState()
                    // Sluka-style hands-off: after the learner scrolls by
                    // hand, TTS auto-follow waits five seconds before moving
                    // the page again, so a manual peek is never yanked back.
                    var lastManualScrollAt by remember { mutableStateOf(0L) }
                    var autoScrolling by remember { mutableStateOf(false) }
                    LaunchedEffect(scroll) {
                        snapshotFlow { scroll.isScrollInProgress }.collect { inProgress ->
                            if (inProgress && !autoScrolling) {
                                lastManualScrollAt = System.currentTimeMillis()
                            }
                        }
                    }
                    // Keep the spoken/selected sentence inside the readable
                    // band above the bottom chrome instead of letting
                    // bringIntoView put it underneath the overlay panel.
                    LaunchedEffect(activeSentence, renderSentenceBlocks, sentenceUnits.size) {
                        if (!renderSentenceBlocks || sentenceUnits.isEmpty()) return@LaunchedEffect
                        delay(40)
                        if (System.currentTimeMillis() - lastManualScrollAt < 5000L) return@LaunchedEffect
                        val topPx = viewportTop
                        val heightPx = viewportHeight
                        val top = activeBlockTop
                        val blockH = activeBlockHeight
                        if (heightPx > 0 && !top.isNaN() && blockH > 0f) {
                            val chrome = currentChromeVisible
                            val topMargin = with(density) {
                                (if (chrome) ReaderLayout.textChromeInsetDp + chromeExtraTopDp else 12f).dp.toPx()
                            }
                            val bottomMargin = with(density) { (if (chrome) BOTTOM_CHROME_RESERVE_DP else 24).dp.toPx() }
                            val zoneTop = topMargin + with(density) { 8.dp.toPx() }
                            val zoneBottom = heightPx - bottomMargin - with(density) { 8.dp.toPx() }
                            if (zoneBottom > zoneTop && (top < zoneTop || top + blockH > zoneBottom)) {
                                val span = zoneBottom - zoneTop
                                val target = zoneTop + span * 0.28f
                                val delta = top - target
                                val next = (scroll.value + delta.toInt()).coerceIn(0, scroll.maxValue)
                                autoScrolling = true
                                try {
                                    runCatching { scroll.animateScrollTo(next) }
                                } finally {
                                    autoScrolling = false
                                }
                            }
                        }
                    }
                    // Reserve room for the top chrome while it is shown so
                    // the first paragraph is never hidden behind the title
                    // bar and audio controls; the reserved space collapses
                    // smoothly when chrome auto-hides.
                    val expandedInsetDp = (ReaderLayout.textChromeInsetDp + chromeExtraTopDp).dp
                    val topInset by animateDpAsState(
                        targetValue = if (chromeVisible) expandedInsetDp else 20.dp,
                        animationSpec = tween(160),
                        label = "readerTextTopInset",
                    )
                    // Compensate scroll for the inset change so hiding/showing
                    // chrome never makes the paragraph being read jump.
                    var lastInsetPx by remember { mutableStateOf<Float?>(null) }
                    LaunchedEffect(scroll) {
                        snapshotFlow { topInset }.collect { inset ->
                            val px = with(density) { inset.toPx() }
                            val last = lastInsetPx
                            lastInsetPx = px
                            if (last != null && last != px) {
                                runCatching { scroll.dispatchRawDelta(px - last) }
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { coords ->
                                viewportTop = coords.positionInWindow().y
                                viewportHeight = coords.size.height
                            }
                            .verticalScroll(scroll),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = ReaderLayout.readingColumnMaxDp(isWide).dp)
                                .padding(
                                    start = ReaderLayout.horizontalPaddingDp(isWide).dp,
                                    end = ReaderLayout.horizontalPaddingDp(isWide).dp,
                                    top = topInset,
                                    bottom = 20.dp,
                                ),
                        ) {
                            val title = textPage.title?.trim().orEmpty()
                            if (title.isNotEmpty()) {
                                Text(
                                    text = title,
                                    color = ink,
                                    fontSize = titleSp.sp,
                                    lineHeight = titleLineSp.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = fontFamily,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(onClick = onToggleChrome),
                                )
                                Box(
                                    Modifier
                                        .padding(top = 8.dp, bottom = 14.dp)
                                        .fillMaxWidth(0.22f)
                                        .height(2.dp)
                                        .background(tokenInk.copy(alpha = 0.55f)),
                                )
                            }
                            if (paragraphs.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.reader_page_load_failed),
                                    color = ink.copy(alpha = 0.75f),
                                    fontSize = 14.sp,
                                )
                            } else if (renderSentenceBlocks && sentenceUnits.isNotEmpty()) {
                                paragraphs.forEachIndexed { paragraphIndex, paragraph ->
                                    val paragraphSpans = cachedSpans?.getOrNull(paragraphIndex).orEmpty()
                                    val units = unitsByParagraph[paragraphIndex]
                                    if (units.isNullOrEmpty()) {
                                        ReaderTokenizedParagraph(
                                            paragraph = paragraph,
                                            spans = paragraphSpans,
                                            fontScale = settings.fontScale,
                                            lineHeightScale = settings.lineHeightScale,
                                            fontFamily = fontFamily,
                                            textColor = ink,
                                            tokenColor = tokenInk,
                                            readingColor = muted,
                                            showFurigana = showReadingHints,
                                            sentenceLangCode = sentenceLangCode,
                                            onWordTap = { span -> onWordTap(span, null) },
                                            onWordTapWithSentence = onWordTap,
                                            onToggleChrome = onToggleChrome,
                                            onSentence = onSentence,
                                            wordStates = if (settings.wordColorsEnabled) wordStates else emptyMap(),
                                            showWordStates = settings.wordColorsEnabled,
                                            karaokeRange = if (visuals.getOrNull(activeSentence)?.spoken == true && activeSentence < sentenceUnits.size && sentenceUnits[activeSentence].paragraphIndex == paragraphIndex) {
                                                // Fallback: paragraph contains the spoken sentence but no split units.
                                                null
                                            } else {
                                                null
                                            },
                                            karaokeColor = karaokeWordColor,
                                        )
                                        Spacer(Modifier.height(paragraphGap))
                                    } else {
                                        units.forEach { unit ->
                                            val visual = visuals.getOrNull(unit.index)
                                            val isActive = visual?.active == true
                                            val isSpoken = visual?.spoken == true
                                            val sentenceSpans = remember(unit, paragraphSpans) {
                                                ReaderSentences.tokensForSentence(unit, paragraphSpans)
                                            }
                                            val blockShape = RoundedCornerShape(10.dp)
                                            var blockModifier: Modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(blockShape)
                                                .background(
                                                    when {
                                                        isSpoken -> spokenBg
                                                        isActive -> sentenceBg
                                                        else -> Color.Transparent
                                                    },
                                                )
                                            if (isActive) {
                                                blockModifier = blockModifier
                                                    .border(
                                                        width = if (isSpoken) 2.dp else 1.5.dp,
                                                        color = sentenceBorder,
                                                        shape = blockShape,
                                                    )
                                                    .bringIntoViewRequester(activeRequester)
                                                    .onGloballyPositioned { coords ->
                                                        activeBlockTop = coords.positionInWindow().y - viewportTop
                                                        activeBlockHeight = coords.size.height.toFloat()
                                                    }
                                            }
                                            Column(
                                                modifier = blockModifier
                                                    .alpha(if (visual?.dimmed == true) 0.55f else 1f)
                                                    .padding(horizontal = 6.dp, vertical = 5.dp),
                                            ) {
                                                ReaderTokenizedParagraph(
                                                    paragraph = unit.text,
                                                    spans = sentenceSpans,
                                                    fontScale = settings.fontScale,
                                                    lineHeightScale = settings.lineHeightScale,
                                                    fontFamily = fontFamily,
                                                    textColor = ink,
                                                    tokenColor = tokenInk,
                                                    readingColor = muted,
                                                    showFurigana = showReadingHints,
                                                    sentenceLangCode = sentenceLangCode,
                                                    onWordTap = { span ->
                                                        onSelectSentence(unit.index)
                                                        onWordTap(span, unit.text)
                                                    },
                                                    onWordTapWithSentence = { span, sentence ->
                                                        onSelectSentence(unit.index)
                                                        onWordTap(span, sentence ?: unit.text)
                                                    },
                                                    onToggleChrome = {
                                                        onSelectSentence(unit.index)
                                                        onReadSentenceOnTap(unit.text)
                                                    },
                                                    onSentence = onSentence,
                                                    wordStates = if (settings.wordColorsEnabled) wordStates else emptyMap(),
                                                    showWordStates = settings.wordColorsEnabled,
                                                    karaokeRange = if (isSpoken) spokenRange else null,
                                                    karaokeColor = karaokeWordColor,
                                                )
                                                if (settings.sentenceTranslationVisible) {
                                                    val translation = sentenceTranslations[unit.index]
                                                    if (!translation.isNullOrBlank()) {
                                                        Text(
                                                            text = translation,
                                                            color = muted,
                                                            fontSize = (baseSp * 0.82f).sp,
                                                            lineHeight = (baseSp * 1.25f).sp,
                                                            fontStyle = FontStyle.Italic,
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(start = 6.dp, top = 5.dp, bottom = 2.dp),
                                                        )
                                                    }
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                        }
                                        Spacer(Modifier.height(paragraphGap.coerceAtLeast(8.dp)))
                                    }
                                }
                            } else {
                                paragraphs.forEachIndexed { index, paragraph ->
                                    ReaderTokenizedParagraph(
                                        paragraph = paragraph,
                                        spans = cachedSpans?.getOrNull(index).orEmpty(),
                                        fontScale = settings.fontScale,
                                        lineHeightScale = settings.lineHeightScale,
                                        fontFamily = fontFamily,
                                        textColor = ink,
                                        tokenColor = tokenInk,
                                        readingColor = muted,
                                        showFurigana = showReadingHints,
                                        sentenceLangCode = sentenceLangCode,
                                        onWordTap = { span -> onWordTap(span, null) },
                                        onWordTapWithSentence = onWordTap,
                                        onToggleChrome = onToggleChrome,
                                        onSentence = onSentence,
                                        wordStates = if (settings.wordColorsEnabled) wordStates else emptyMap(),
                                        showWordStates = settings.wordColorsEnabled,
                                        karaokeColor = karaokeWordColor,
                                    )
                                    Spacer(Modifier.height(paragraphGap))
                                }
                            }
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(rule),
                            )
                            // Room so the lookup/sentence cards never hide the last lines.
                            Spacer(Modifier.height(220.dp))
                        }
                    }
                } else if (state.page is BookPage.Image) {
                    InlinePageImage(page = state.page)
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(R.string.reader_page_load_failed),
                            color = ink.copy(alpha = 0.75f),
                            fontSize = 14.sp,
                        )
                    }
                }
            }
        }

        if (overlayState == null) {
            ReaderTextOverlays(
                overlay = overlays,
                wordStates = wordStates,
                onSetWordStatus = onSetWordStatus,
                sourceLangId = effectiveLangId,
                onSaveWordAudio = onSaveWordAudio,
                onSaveSentenceAudio = onSaveSentenceAudio,
            )
        }
    }

    if (showVocab && textPage != null) {
        ReaderVocabularyDialog(
            vocab = vocabItems,
            onWordClick = { item ->
                onDismissVocab()
                onWordTap(
                    ReaderWordSpan(
                        start = 0,
                        endExclusive = item.word.length,
                        surface = item.word,
                        lookupForm = item.word,
                        reading = item.reading,
                        token = TokenSpan(item.word, item.word, item.reading.ifEmpty { null }),
                    ),
                    null,
                )
            },
            onDismiss = onDismissVocab,
        )
    }
}

/**
 * Fold per-character display hints (Chinese pinyin) into token readings whose
 * own reading is still blank. Tokens that already carry a reading (Chinese
 * heteronym corrections such as 东西 dōngxi, or Japanese kana readings) keep
 * it untouched.
 */
internal fun fillReadingHints(
    spans: List<ReaderWordSpan>,
    hints: List<HintTextAnnotation>,
): List<ReaderWordSpan> {
    if (spans.isEmpty() || hints.isEmpty()) return spans
    return spans.map { span ->
        if (span.reading.isNotBlank()) {
            span
        } else {
            val parts = hints.asSequence()
                .filter { it.baseStart >= span.start && it.baseEnd <= span.endExclusive && it.hintText.isNotBlank() }
                .sortedBy { it.baseStart }
                .map { it.hintText.trim() }
                .toList()
            if (parts.isEmpty()) span else span.copy(reading = parts.joinToString(" "))
        }
    }
}

internal suspend fun tokenizeReaderSpans(
    engine: SourceLanguageEngine,
    paragraph: String,
): List<ReaderWordSpan> {
    return try {
        val spans = ReaderTokenizer.spansFor(paragraph, engine.tokenizeForBoxes(paragraph))
        if (spans.isEmpty()) return spans
        // Chinese tokenize() carries only heteronym corrections as readings;
        // the per-character pinyin lives in annotateForHintText. Fill every
        // still-blank token's reading so the Pinyin display shows contextual
        // pinyin for the whole paragraph, not only the heteronym word(s).
        // Other engines keep their historical all-or-nothing fallback.
        if (spans.none { it.reading.isBlank() }) return spans
        val pinyinHints = engine.profile.hintTextKind == HintTextKind.PINYIN
        if (!pinyinHints && spans.any { it.reading.isNotBlank() }) return spans
        val hints = runCatching { engine.annotateForHintText(paragraph) }.getOrNull().orEmpty()
        if (hints.isEmpty()) return spans
        fillReadingHints(spans, hints)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        emptyList()
    }
}

/**
 * One paragraph rendered with underlined tappable word spans and an optional
 * inline furigana pass. Tap offsets come from TextLayoutResult so no
 * experimental link APIs are used; tapping a gap toggles chrome, and a long
 * press hands the sentence under the finger to [onSentence].
 */
@Composable
fun ReaderTokenizedParagraph(
    paragraph: String,
    spans: List<ReaderWordSpan>,
    fontScale: Float,
    lineHeightScale: Float,
    fontFamily: FontFamily,
    textColor: Color,
    tokenColor: Color,
    readingColor: Color,
    showFurigana: Boolean,
    onWordTap: (ReaderWordSpan) -> Unit,
    onWordTapWithSentence: ((ReaderWordSpan, String?) -> Unit)? = null,
    /** Book language code ("th", "ja", "zh", ...) for sentence extraction. */
    sentenceLangCode: String = "",
    modifier: Modifier = Modifier,
    onToggleChrome: (() -> Unit)? = null,
    onSentence: ((String) -> Unit)? = null,
    wordStates: Map<String, KnowledgeStatus> = emptyMap(),
    showWordStates: Boolean = true,
    karaokeRange: IntRange? = null,
    karaokeColor: Color = Color(0xFFFFD54A),
) {
    val rendered = remember(paragraph, spans, showFurigana) {
        ReaderFurigana.render(paragraph, spans, showFurigana)
    }
    val baseSp = ReaderNav.BASE_FONT_SP * fontScale
    // Reading annotations sit at 0.58x the body size: small enough to read as
    // ruby, large enough to stay legible at the smallest reader scale.
    val readingSp = baseSp * 0.58f
    val readingStyleRanges = remember(rendered) {
        rendered.readingRanges.mapNotNull { ReaderFurigana.readingStyleRange(rendered, it) }
    }
    val stateSpans = remember(rendered, wordStates, showWordStates) {
        if (showWordStates && wordStates.isNotEmpty()) {
            ReaderStudySpans.highlightSpans(rendered.text, rendered.spans, wordStates)
        } else {
            emptyList()
        }
    }
    val karaokeSpan = remember(rendered, karaokeRange) {
        val original = karaokeRange ?: return@remember null
        val range = ReaderFurigana.renderedRangeFor(rendered, original.first, original.last + 1)
            ?: return@remember null
        val word = ReaderKaraoke.wordAt(rendered.spans, range)
        if (word != null) {
            word.start.coerceIn(0, rendered.text.length) until
                word.endExclusive.coerceIn(0, rendered.text.length)
        } else {
            range
        }
    }
    val annotated = remember(
        rendered, tokenColor, readingColor, readingSp, readingStyleRanges, stateSpans, karaokeSpan, karaokeColor,
    ) {
        buildAnnotatedString {
            append(rendered.text)
            for (range in readingStyleRanges) {
                if (range.first >= 0 && range.last < rendered.text.length) {
                    addStyle(
                        style = SpanStyle(
                            color = readingColor,
                            fontSize = readingSp.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        start = range.first,
                        end = range.last + 1,
                    )
                }
            }
            // Plain tokens render in the calm body ink with no underline, so
            // the page reads like a book instead of a wall of links. Tapping
            // any word still opens lookup; word-state colours and underlines
            // appear only for words the learner has actually graded.
            if (tokenColor != textColor) {
                for (span in rendered.spans) {
                    if (span.start >= 0 && span.endExclusive <= rendered.text.length && span.start < span.endExclusive) {
                        addStyle(
                            style = SpanStyle(color = textColor),
                            start = span.start,
                            end = span.endExclusive,
                        )
                    }
                }
            }
            // Word-state colour/tint layers over the plain token style.
            for (study in stateSpans) {
                if (study.start >= 0 && study.end <= rendered.text.length) {
                    addStyle(
                        style = SpanStyle(
                            color = readerStateTextColor(study.kind),
                            textDecoration = if (study.kind == ReaderStudyText.HighlightKind.IGNORED) {
                                TextDecoration.LineThrough
                            } else {
                                TextDecoration.Underline
                            },
                        ),
                        start = study.start,
                        end = study.end,
                    )
                }
            }
            // Karaoke word lit background (Sluka-style lit word layer). Only
            // background/bold so word-state colour/underline stays visible.
            val lit = karaokeSpan
            if (lit != null && lit.first < lit.last + 1 && lit.last < rendered.text.length) {
                addStyle(
                    style = SpanStyle(
                        background = karaokeColor.copy(alpha = 0.46f),
                        fontWeight = FontWeight.Bold,
                    ),
                    start = lit.first,
                    end = lit.last + 1,
                )
            }
        }
    }
    var layout by remember(annotated) { mutableStateOf<TextLayoutResult?>(null) }
    val currentOnWordTap by rememberUpdatedState(onWordTap)
    val currentOnWordTapWithSentence by rememberUpdatedState(onWordTapWithSentence)
    val currentOnToggleChrome by rememberUpdatedState(onToggleChrome)
    val currentOnSentence by rememberUpdatedState(onSentence)

    Text(
        text = annotated,
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(rendered) {
                // Only taps on the actual glyph band count: getOffsetForPosition
                // clamps to the nearest character, so a tap in the empty margin
                // right of a short line or below the paragraph used to open the
                // nearest word (or translate a sentence) instead of just closing
                // the chrome.
                val slop = 10.dp.toPx()
                fun offsetAt(position: Offset): Int? {
                    val result = layout ?: return null
                    if (result.layoutInput.text.isEmpty()) return null
                    val nearest = result.getOffsetForPosition(position)
                    val line = result.getLineForOffset(nearest)
                    if (position.y < result.getLineTop(line) - slop ||
                        position.y > result.getLineBottom(line) + slop
                    ) return null
                    if (position.x < result.getLineLeft(line) - slop ||
                        position.x > result.getLineRight(line) + slop
                    ) return null
                    return nearest
                }
                detectTapGestures(
                    onTap = { position ->
                        val offset = offsetAt(position)
                        if (offset != null) {
                            val span = ReaderTokenizer.spanAt(rendered.spans, offset)
                            if (span != null) {
                                val withSentence = currentOnWordTapWithSentence
                                if (withSentence != null) {
                                    val originalOffset = ReaderFurigana.originalOffsetFor(rendered, offset)
                                    val sentence = ReaderSentence.sentenceAt(paragraph, originalOffset, sentenceLangCode)
                                    withSentence(span, sentence.takeIf { it.isNotBlank() })
                                } else {
                                    currentOnWordTap(span)
                                }
                            } else {
                                currentOnToggleChrome?.invoke()
                            }
                        } else {
                            currentOnToggleChrome?.invoke()
                        }
                    },
                    onLongPress = { position ->
                        val hook = currentOnSentence
                        val offset = offsetAt(position)
                        if (hook != null && offset != null) {
                            val originalOffset = ReaderFurigana.originalOffsetFor(rendered, offset)
                            val sentence = ReaderSentence.sentenceAt(paragraph, originalOffset, sentenceLangCode)
                            if (sentence.isNotBlank()) hook(sentence)
                        }
                    },
                )
            },
        color = textColor,
        fontSize = baseSp.sp,
        lineHeight = (baseSp * lineHeightScale).sp,
        fontFamily = fontFamily,
        onTextLayout = { result -> layout = result },
    )
}

@Composable
private fun InlinePageImage(page: BookPage.Image) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, page.imagePath) {
        value = withContext(Dispatchers.IO) {
            ReaderBitmaps.decodeBitmapFile(page.imagePath, 2048)?.asImageBitmap()
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0A10)),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }
    }
}
