@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.huabi.lens.ui.news

import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import com.huabi.lens.ui.isAnkiAvailable
import com.huabi.lens.ui.sendLookupWordToAnki
import com.huabi.lens.news.NewsLanguages
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ui.HuabiFonts
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.grammar.GrammarPoint
import com.huabi.lens.news.AnalyzedSentence
import com.huabi.lens.news.FollowDecision
import com.huabi.lens.news.KaraokeFollowState
import com.huabi.lens.news.KaraokePresentation
import com.huabi.lens.news.KaraokeSpan
import com.huabi.lens.news.KaraokeSpanKind
import com.huabi.lens.news.KaraokeSpans
import com.huabi.lens.news.KaraokeTextMap
import com.huabi.lens.news.NewsArticle
import com.huabi.lens.news.NewsIds
import com.huabi.lens.news.NewsTextAnalyzer
import com.huabi.lens.news.ReaderParagraph
import com.huabi.lens.news.ReaderSentence
import com.huabi.lens.news.ReaderToken
import com.huabi.lens.news.SavedWord
import com.huabi.lens.news.VocabCandidate
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroTypography
import com.huabi.lens.ui.retro.RetroWallpaper
import com.huabi.lens.ui.retro.RetroDialogWindow
import com.huabi.lens.ui.retro.RetroWindow
import com.huabi.lens.ui.retro.WindowControls
import com.huabi.lens.ui.retro.isRetroThaiLocale
import com.huabi.lens.ui.retro.panelAccent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Immersive daily-news study reader:
 *  - title, source/date, attribution link (opens the browser only on tap),
 *    level estimate pill, reading time / word count;
 *  - the article body reads as one continuous column of flowing paragraphs
 *    (no per-paragraph cards or grammar panels between paragraphs): tappable
 *    word boxes with toggleable furigana/pinyin above each word, optional
 *    word spacing (off by default, so Japanese text has natural spacing);
 *  - tap a word for the dictionary card (reading, senses, conjugation,
 *    sentence grammar) and save it;
 *  - per-sentence and translate-all on-device translation;
 *  - one collapsible "Grammar in this article" section after the body with
 *    every matched point (deduped; tap a pattern for its meaning/example);
 *  - vocabulary sheet (this article's candidates + saved words);
 *  - read-aloud with play/pause/stop, speed control, per-sentence play chip,
 *    sentence follow-along plus word-level karaoke highlight (solid word fill
 *    over a soft sentence highlight/underline when TextToSpeech reports
 *    onRangeStart ranges; sentence-only otherwise) and Sluka-style HANDS_OFF
 *    auto-follow;
 *  - bookmark and explicit download-for-offline.
 */
@Composable
fun NewsArticleScreen(
    reader: ReaderUiState,
    savedWords: List<SavedWord>,
    resumeSentence: Int,
    onBack: () -> Unit,
    onToggleBookmark: () -> Unit,
    onDownloadOffline: () -> Unit,
    onFontDelta: (Int) -> Unit,
    onToggleReadings: () -> Unit,
    onToggleWordSpacing: () -> Unit,
    onToggleAllTranslations: () -> Unit,
    onToggleSpeech: () -> Unit,
    onStopSpeech: () -> Unit,
    onCycleRate: () -> Unit,
    onDismissSpeechMessage: () -> Unit,
    onSentenceTap: (ReaderSentence) -> Unit,
    onPlaySentence: (Int) -> Unit,
    onWordTap: (ReaderToken, String) -> Unit,
    onDismissWordCard: () -> Unit,
    onSaveWord: () -> Unit,
    onToggleVocab: () -> Unit,
    onCloseVocab: () -> Unit,
    onSaveCandidate: (VocabCandidate) -> Unit,
    onRemoveSavedWord: (String) -> Unit,
    onParagraphVisible: (Int) -> Unit,
    onRetry: () -> Unit,
    onOpenSource: (String) -> Unit,
) {
    // Follow/HANDS_OFF state lives for one open article; followNonce forces a
    // follow re-evaluation after user playback controls, manual scrolls and
    // hands-off timeouts even when the highlighted word has not changed yet.
    val wordLang = remember(reader.article.language) {
        NewsLanguages.sourceLangId(reader.article.language) ?: SourceLangId.JA
    }
    val appContext = LocalContext.current.applicationContext
    val mediaScope = rememberCoroutineScope()
    // Atomic guards: a fast double tap can arrive before recomposition
    // refreshes a captured Boolean, which used to start two exports at once.
    val savingAudio = remember { AtomicBoolean(false) }
    val savingImage = remember { AtomicBoolean(false) }
    val showMediaToast: (Int) -> Unit = { messageRes ->
        Toast.makeText(appContext, appContext.getString(messageRes), Toast.LENGTH_SHORT).show()
    }
    val saveSentenceAudio: (ReaderSentence) -> Unit = { sentence ->
        if (savingAudio.compareAndSet(false, true)) {
            val article = reader.article
            val text = sentence.text
            mediaScope.launch {
                val outcome = try {
                    NewsMedia.saveSentenceAudio(appContext, article, text)
                } finally {
                    savingAudio.set(false)
                }
                showMediaToast(NewsMedia.audioMessageRes(outcome))
            }
        }
    }
    val saveArticleAudio: () -> Unit = {
        if (savingAudio.compareAndSet(false, true)) {
            val article = reader.article
            val text = NewsMedia.speechTextForArticle(reader)
            mediaScope.launch {
                val outcome = try {
                    NewsMedia.saveArticleAudio(appContext, article, text)
                } finally {
                    savingAudio.set(false)
                }
                showMediaToast(NewsMedia.audioMessageRes(outcome))
            }
        }
    }
    val saveArticleImage: () -> Unit = {
        val imageUrl = reader.article.imageUrls.firstOrNull()
        if (imageUrl != null && savingImage.compareAndSet(false, true)) {
            val article = reader.article
            mediaScope.launch {
                val outcome = try {
                    NewsMedia.saveArticleImage(appContext, article, imageUrl)
                } finally {
                    savingImage.set(false)
                }
                showMediaToast(NewsMedia.imageMessageRes(outcome))
            }
        }
    }
    val followState = remember(reader.article.id) { KaraokeFollowState() }
    var followNonce by remember(reader.article.id) { mutableStateOf(0) }
    val nudgeFollow = { followNonce += 1 }
    Box(Modifier.fillMaxSize()) {
        RetroWallpaper(Modifier.matchParentSize())
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            ReaderTopBar(
                reader = reader,
                onBack = onBack,
                onToggleBookmark = onToggleBookmark,
                onDownloadOffline = onDownloadOffline,
                onFontDelta = onFontDelta,
                onToggleReadings = onToggleReadings,
                onToggleWordSpacing = onToggleWordSpacing,
                onToggleAllTranslations = onToggleAllTranslations,
                // Play, pause, resume, speed restart and stop are hands-on:
                // auto-follow resumes immediately instead of waiting out the
                // 5 second hands-off window.
                onToggleSpeech = {
                    followState.onPlaybackControl()
                    nudgeFollow()
                    onToggleSpeech()
                },
                onStopSpeech = {
                    followState.onReset()
                    nudgeFollow()
                    onStopSpeech()
                },
                onCycleRate = {
                    followState.onPlaybackControl()
                    nudgeFollow()
                    onCycleRate()
                },
                onToggleVocab = onToggleVocab,
                onSaveArticleAudio = saveArticleAudio,
                onSaveArticleImage = if (reader.article.imageUrls.isNotEmpty()) saveArticleImage else null,
            )
            when (reader.speech.status) {
                SpeechStatus.UNAVAILABLE -> SpeechMessageBar(
                    text = stringResource(R.string.news_speech_unavailable),
                    onDismiss = onDismissSpeechMessage,
                )
                SpeechStatus.ERROR -> SpeechMessageBar(
                    text = stringResource(R.string.news_speech_error),
                    onDismiss = onDismissSpeechMessage,
                )
                else -> Unit
            }
            ReaderBody(
                reader = reader,
                resumeSentence = resumeSentence,
                followState = followState,
                followNonce = followNonce,
                onFollowNudge = { followNonce += 1 },
                onOpenSource = onOpenSource,
                onRetry = onRetry,
                onSentenceTap = onSentenceTap,
                onPlaySentence = { index ->
                    followState.onPlaybackControl()
                    followNonce += 1
                    onPlaySentence(index)
                },
                onSaveSentenceAudio = saveSentenceAudio,
                onWordTap = onWordTap,
                onParagraphVisible = onParagraphVisible,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        }

        val card = reader.wordCard
        if (reader.vocabOpen) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.35f))
                    .clickable(onClick = onCloseVocab),
            )
            VocabPanel(
                reader = reader,
                savedWords = savedWords,
                onClose = onCloseVocab,
                onSaveCandidate = onSaveCandidate,
                onRemoveSavedWord = onRemoveSavedWord,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(8.dp),
            )
        } else if (card != null) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.35f))
                    .clickable(onClick = onDismissWordCard),
            )
            WordCardPanel(
                card = card,
                sourceLangId = wordLang,
                onDismiss = onDismissWordCard,
                onSave = onSaveWord,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(8.dp),
            )
        }
    }
}

// ----------------------------------------------------------------- top bar

@Composable
private fun ReaderTopBar(
    reader: ReaderUiState,
    onBack: () -> Unit,
    onToggleBookmark: () -> Unit,
    onDownloadOffline: () -> Unit,
    onFontDelta: (Int) -> Unit,
    onToggleReadings: () -> Unit,
    onToggleWordSpacing: () -> Unit,
    onToggleAllTranslations: () -> Unit,
    onToggleSpeech: () -> Unit,
    onStopSpeech: () -> Unit,
    onCycleRate: () -> Unit,
    onToggleVocab: () -> Unit,
    onSaveArticleAudio: () -> Unit = {},
    onSaveArticleImage: (() -> Unit)? = null,
) {
    val retro = LocalRetroStyle.current
    val article = reader.article
    val speech = reader.speech
    val hasDocument = reader.document != null
    var toolsOpen by remember { mutableStateOf(false) }

    // One slim action row. Everything secondary (text size, readings,
    // spacing, translate-all, words, offline, speech stop/rate) lives in the
    // tools sheet behind the menu button so the article keeps the screen.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(retro.panel)
            .border(1.5.dp, retro.ink.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RetroIconTextButton(
            glyph = "←",
            onClick = onBack,
            fill = retro.panelSoft,
            contentDescription = stringResource(R.string.news_back),
        )
        RetroIconTextButton(
            glyph = if (article.saved) "★" else "☆",
            onClick = onToggleBookmark,
            active = article.saved,
            contentDescription = stringResource(
                if (article.saved) R.string.news_toolbar_unsave else R.string.news_toolbar_save,
            ),
        )
        RetroIconTextButton(
            glyph = when (speech.status) {
                SpeechStatus.PLAYING -> "❚❚"
                else -> "▶"
            },
            onClick = onToggleSpeech,
            active = hasDocument && speech.active,
            enabled = hasDocument,
            fill = if (hasDocument && speech.status == SpeechStatus.PLAYING) retro.titleTeal else null,
            contentDescription = stringResource(
                when (speech.status) {
                    SpeechStatus.PLAYING -> R.string.news_toolbar_pause
                    SpeechStatus.PAUSED -> R.string.news_toolbar_resume
                    else -> R.string.news_toolbar_speak
                },
            ),
        )
        Spacer(Modifier.weight(1f))
        RetroIconTextButton(
            glyph = "☰",
            onClick = { toolsOpen = true },
            fill = retro.panelSoft,
            contentDescription = stringResource(R.string.news_tools_open),
        )
    }

    if (toolsOpen) {
        ReaderToolsDialog(
            reader = reader,
            onDownloadOffline = onDownloadOffline,
            onFontDelta = onFontDelta,
            onToggleReadings = onToggleReadings,
            onToggleWordSpacing = onToggleWordSpacing,
            onToggleAllTranslations = onToggleAllTranslations,
            onStopSpeech = onStopSpeech,
            onCycleRate = onCycleRate,
            onToggleVocab = onToggleVocab,
            onDismiss = { toolsOpen = false },
            onSaveArticleAudio = onSaveArticleAudio,
            onSaveArticleImage = onSaveArticleImage,
        )
    }
}

@Composable
private fun ReaderToolsDialog(
    reader: ReaderUiState,
    onDownloadOffline: () -> Unit,
    onFontDelta: (Int) -> Unit,
    onToggleReadings: () -> Unit,
    onToggleWordSpacing: () -> Unit,
    onToggleAllTranslations: () -> Unit,
    onStopSpeech: () -> Unit,
    onCycleRate: () -> Unit,
    onToggleVocab: () -> Unit,
    onDismiss: () -> Unit,
    onSaveArticleAudio: () -> Unit = {},
    onSaveArticleImage: (() -> Unit)? = null,
) {
    val retro = LocalRetroStyle.current
    val speech = reader.speech
    val hasDocument = reader.document != null
    val neutralFill = retro.panelSoft
    // Furigana/pinyin only exist for Japanese and Chinese articles; Korean,
    // Thai and other scripts have no reading row, so the toggle is hidden
    // instead of offering a switch that changes nothing.
    val supportsReadings = NewsReaderSettings.supportsReadings(reader.article.language)
    RetroDialogWindow(
        title = stringResource(R.string.news_tools_title),
        onDismiss = onDismiss,
        titleBarColor = retro.titleOrange,
        footer = {
            NewsActionButton(
                label = stringResource(R.string.news_word_close),
                onClick = onDismiss,
                fill = neutralFill,
                textColor = retro.text,
                fillWidth = true,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Text(
            text = stringResource(R.string.news_tools_text_size),
            color = retro.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 15.sp,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RetroIconTextButton(
                glyph = "A−",
                onClick = { onFontDelta(-1) },
                enabled = reader.fontSizeStep > 0,
                fill = neutralFill,
                contentDescription = stringResource(R.string.news_toolbar_font_down),
            )
            RetroIconTextButton(
                glyph = "A+",
                onClick = { onFontDelta(1) },
                enabled = reader.fontSizeStep < 4,
                fill = neutralFill,
                contentDescription = stringResource(R.string.news_toolbar_font_up),
            )
            Spacer(Modifier.width(2.dp))
            RetroChip(
                label = stringResource(R.string.news_toolbar_label_words),
                selected = reader.vocabOpen,
                onClick = {
                    onDismiss()
                    onToggleVocab()
                },
                fill = if (reader.vocabOpen) retro.titleTeal else neutralFill,
                textColor = if (reader.vocabOpen) retro.titleInk else retro.text,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            if (supportsReadings) {
                RetroChip(
                    label = stringResource(
                        if (reader.showReadings) R.string.news_audit_readings_on else R.string.news_audit_readings_off,
                    ),
                    selected = reader.showReadings,
                    onClick = onToggleReadings,
                    fill = if (reader.showReadings) retro.titleTeal else neutralFill,
                    textColor = if (reader.showReadings) retro.titleInk else retro.text,
                )
            }
            RetroChip(
                label = stringResource(
                    if (reader.wordSpacing) R.string.news_toolbar_spacing_on else R.string.news_toolbar_spacing_off,
                ),
                selected = reader.wordSpacing,
                onClick = onToggleWordSpacing,
                fill = if (reader.wordSpacing) retro.titleTeal else neutralFill,
                textColor = if (reader.wordSpacing) retro.titleInk else retro.text,
            )
            if (hasDocument) {
                RetroChip(
                    label = stringResource(R.string.news_toolbar_label_translate),
                    selected = reader.showAllTranslations,
                    onClick = onToggleAllTranslations,
                    fill = if (reader.showAllTranslations) retro.titleTeal else neutralFill,
                    textColor = if (reader.showAllTranslations) retro.titleInk else retro.text,
                )
            }
            RetroChip(
                label = stringResource(R.string.media_news_save_article_audio),
                selected = false,
                onClick = onSaveArticleAudio,
                fill = neutralFill,
                textColor = retro.text,
            )
            val saveImageAction = onSaveArticleImage
            if (saveImageAction != null) {
                RetroChip(
                    label = stringResource(R.string.media_news_save_image),
                    selected = false,
                    onClick = saveImageAction,
                    fill = neutralFill,
                    textColor = retro.text,
                )
            }
            if (reader.offlineReady) {
                // Plain status pill (not a chip): offline is not a warning
                // and must not look like a tappable action that does nothing.
                RetroPill(
                    text = stringResource(R.string.news_offline_ready),
                    fill = neutralFill,
                    textColor = retro.textMuted,
                )
            } else {
                RetroChip(
                    label = if (reader.downloadingOffline) {
                        stringResource(R.string.news_downloading)
                    } else {
                        stringResource(R.string.news_toolbar_download_short)
                    },
                    selected = false,
                    onClick = onDownloadOffline,
                    fill = neutralFill,
                    textColor = retro.text,
                )
            }
            if (speech.status != SpeechStatus.IDLE || speech.active) {
                RetroChip(
                    label = String.format(java.util.Locale.US, "%.2fx", speech.rate),
                    selected = false,
                    onClick = onCycleRate,
                    fill = neutralFill,
                    textColor = retro.text,
                )
                RetroChip(
                    label = stringResource(R.string.news_toolbar_label_stop),
                    selected = false,
                    onClick = onStopSpeech,
                    fill = neutralFill,
                    textColor = retro.text,
                )
            }
        }
    }
}

@Composable
private fun SpeechMessageBar(text: String, onDismiss: () -> Unit) {
    val retro = LocalRetroStyle.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(retro.panel)
            .border(2.dp, retro.ink, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = retro.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        RetroChip(label = stringResource(R.string.news_word_close), selected = false, onClick = onDismiss)
    }
}

// -------------------------------------------------------------------- body

private const val FOLLOW_SETTLE_MS = 24L

@Composable
private fun ReaderBody(
    reader: ReaderUiState,
    resumeSentence: Int,
    followState: KaraokeFollowState,
    followNonce: Int,
    onFollowNudge: () -> Unit,
    onOpenSource: (String) -> Unit,
    onRetry: () -> Unit,
    onSentenceTap: (ReaderSentence) -> Unit,
    onPlaySentence: (Int) -> Unit,
    onSaveSentenceAudio: (ReaderSentence) -> Unit = {},
    onWordTap: (ReaderToken, String) -> Unit,
    onParagraphVisible: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val doc = reader.document
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val bodyFont = remember(reader.article.language) { articleBodyFontFamily(reader.article.language) }
    val images = reader.article.imageUrls.take(6)
    val showLoadingRow = reader.loadingArticle || (reader.analysisLoading && doc == null)
    // Items before the first paragraph: header, optional image strip, optional
    // loading row. Resume and karaoke follow share this count so list indices
    // stay aligned with whatever is actually composed.
    val leadingItemCount = 1 + (if (images.isNotEmpty()) 1 else 0) + (if (showLoadingRow) 1 else 0)
    var resumed by rememberSaveable(reader.article.id) { mutableStateOf(false) }
    LaunchedEffect(doc, reader.article.id) {
        if (!resumed && doc != null && resumeSentence > 0) {
            resumed = true
            val target = doc.paragraphs.indexOfFirst { paragraph -> paragraph.sentences.any { it.index >= resumeSentence } }
            if (target > 0) listState.scrollToItem(leadingItemCount + target)
        }
    }

    // Karaoke follow geometry: paragraph boxes and the list viewport are both
    // recorded in window coordinates, so the pure follower can compare them
    // directly. Plain map/holder reads happen inside effects, not composition.
    val paragraphBounds = remember(doc) { HashMap<Int, Rect>() }
    val viewportRef = remember { mutableStateOf(Rect.Zero) }
    val currentNudge by rememberUpdatedState(onFollowNudge)

    // Sluka HANDS_OFF: a drag of the learner's own pauses auto-follow for five
    // seconds while the highlight keeps updating. Programmatic scrolls
    // (animateScrollBy / animateScrollToItem) never emit DragInteraction, so
    // they cannot trip hands-off.
    LaunchedEffect(listState, reader.article.id) {
        listState.interactionSource.interactions.collect { interaction ->
            // Start opens the window as soon as the finger moves; Stop/Cancel
            // restart it from the release moment, so a slow drag or its fling
            // never has auto-follow fighting the learner.
            if (interaction is DragInteraction.Start ||
                interaction is DragInteraction.Stop ||
                interaction is DragInteraction.Cancel
            ) {
                followState.onUserScroll()
                currentNudge()
            }
        }
    }

    // Follow the highlight only while it is being spoken, and only when the
    // follower says the highlighted paragraph left the comfortable zone.
    val activeSentence = reader.activeSentence
    val activeWordToken = reader.activeWordToken
    LaunchedEffect(doc, activeSentence, activeWordToken, reader.speech.status, followNonce, leadingItemCount) {
        if (doc == null || activeSentence == null) return@LaunchedEffect
        if (reader.speech.status != SpeechStatus.PLAYING) return@LaunchedEffect
        val paragraphIndex = doc.paragraphs.indexOfFirst { paragraph -> paragraph.sentences.any { it.index == activeSentence } }
        if (paragraphIndex < 0) return@LaunchedEffect
        val viewport = viewportRef.value
        if (viewport.height <= 0f) return@LaunchedEffect
        // Match the composed paragraph by its stable key instead of assuming
        // a fixed item offset (images and the loading row shift indices).
        val paragraphKey = "paragraph_${doc.paragraphs[paragraphIndex].index}"
        val visible = listState.layoutInfo.visibleItemsInfo.any { it.key == paragraphKey }
        if (!visible) {
            // Paragraph not composed on screen: go to it unless hands-off.
            if (followState.isHandsOff()) {
                val wait = followState.handsOffRemainingMs()
                if (wait > 0L) {
                    delay(wait + FOLLOW_SETTLE_MS)
                    currentNudge()
                }
            } else {
                val offset = -(viewport.height * 0.25f).toInt()
                listState.animateScrollToItem(leadingItemCount + paragraphIndex, scrollOffset = offset)
            }
            return@LaunchedEffect
        }
        val rect = paragraphBounds[paragraphIndex] ?: return@LaunchedEffect
        when (followState.decide(rect.top, rect.bottom, viewport.top, viewport.bottom)) {
            FollowDecision.FOLLOW -> {
                val delta = followState.followScrollDelta(rect.top, rect.bottom, viewport.top, viewport.bottom)
                if (delta != null && abs(delta) > 1f) {
                    // Do not ask for a scroll the list cannot perform (top/bottom edge).
                    val canMove = if (delta > 0f) listState.canScrollForward else listState.canScrollBackward
                    if (canMove) listState.animateScrollBy(delta)
                }
            }
            FollowDecision.STAY_HANDS_OFF -> {
                val wait = followState.handsOffRemainingMs()
                if (wait > 0L) {
                    delay(wait + FOLLOW_SETTLE_MS)
                    currentNudge()
                }
            }
            else -> Unit
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.onGloballyPositioned { coordinates ->
            viewportRef.value = coordinates.boundsInWindow()
        },
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item(key = "reader_header") {
            Box(Modifier.padding(bottom = 10.dp)) {
                ReaderHeader(reader = reader, onOpenSource = onOpenSource, onRetry = onRetry)
            }
        }
        if (images.isNotEmpty()) {
            item(key = "reader_images") {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    items(images, key = { it }) { url ->
                        NewsThumbnail(
                            url = url,
                            modifier = Modifier.size(width = 248.dp, height = 156.dp),
                            contentDescription = stringResource(R.string.news_article_image_desc),
                        )
                    }
                }
            }
        }
        if (showLoadingRow) {
            item(key = "reader_loading") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = LocalRetroStyle.current.accent,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (reader.loadingArticle) {
                            stringResource(R.string.news_article_loading)
                        } else {
                            stringResource(R.string.news_analysis_loading)
                        },
                        color = LocalRetroStyle.current.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        if (doc != null) {
            val paragraphs = doc.paragraphs
            // One continuous paper column: paragraphs share the same panel
            // background with no borders or gaps between them, so the body
            // reads like a normal article instead of a stack of cards.
            itemsIndexed(paragraphs, key = { _, paragraph -> "paragraph_${paragraph.index}" }) { position, paragraph ->
                // Mark progress only after the paragraph's middle stays in
                // the viewport briefly: prefetched rows and a fast fling past
                // a paragraph must not jump "Continue reading" ahead.
                LaunchedEffect(doc, paragraph.index) {
                    delay(600)
                    val rect = paragraphBounds[paragraph.index] ?: return@LaunchedEffect
                    val viewport = viewportRef.value
                    val middle = (rect.top + rect.bottom) / 2f
                    if (viewport.height > 0f && middle in viewport.top..viewport.bottom) {
                        onParagraphVisible(paragraph.index)
                    }
                }
                val isFirst = position == 0
                val isLast = position == paragraphs.lastIndex
                ParagraphBlock(
                    reader = reader,
                    paragraph = paragraph,
                    fontFamily = bodyFont,
                    shape = RoundedCornerShape(
                        topStart = if (isFirst) 14.dp else 0.dp,
                        topEnd = if (isFirst) 14.dp else 0.dp,
                        bottomStart = if (isLast) 14.dp else 0.dp,
                        bottomEnd = if (isLast) 14.dp else 0.dp,
                    ),
                    first = isFirst,
                    last = isLast,
                    onSentenceTap = onSentenceTap,
                    onPlaySentence = onPlaySentence,
                    onSaveSentenceAudio = onSaveSentenceAudio,
                    onWordTap = onWordTap,
                    onBounds = { rect -> paragraphBounds[paragraph.index] = rect },
                )
            }
            if (paragraphs.isEmpty() && !reader.loadingArticle && !reader.analysisLoading) {
                item(key = "reader_no_body") {
                    NoBodyText(modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp))
                }
            }
            if (doc.analysis.grammarPoints.isNotEmpty()) {
                item(key = "reader_grammar") {
                    GrammarInArticleCard(
                        points = doc.analysis.grammarPoints,
                        sentences = doc.analysis.sentences,
                        baseSp = (15 + reader.fontSizeStep * 2).toFloat(),
                        onScrollToSentence = { sentence ->
                            val target = doc.paragraphs.indexOfFirst { paragraph ->
                                paragraph.sentences.any { it.index == sentence.index }
                            }
                            if (target >= 0) {
                                scope.launch {
                                    listState.animateScrollToItem(
                                        leadingItemCount + target,
                                        scrollOffset = 96,
                                    )
                                }
                            }
                        },
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
        } else if (reader.articleError != null && !reader.loadingArticle && !reader.analysisLoading) {
            item(key = "reader_no_body_error") {
                NoBodyText(modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp))
            }
        }
    }
}

@Composable
private fun NoBodyText(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.news_article_no_body),
        color = LocalRetroStyle.current.text,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier,
    )
}

@Composable
private fun ReaderHeader(
    reader: ReaderUiState,
    onOpenSource: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val article = reader.article
    val doc = reader.document
    val level = doc?.analysis?.level
    val openSourceLabel = stringResource(R.string.news_open_source)
    val thai = isRetroThaiLocale() || NewsLanguages.isThai(article.language)
    // Compact title card: source + source link, title, then one quiet line
    // of useful facts. The bulky pills, helper paragraphs and window chrome
    // used to eat half the article screen; reading space comes first here.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(retro.panel)
            .border(1.5.dp, retro.ink.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = article.sourceName.uppercase(),
                color = retro.textMuted,
                fontSize = 9.5.sp,
                fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                lineHeight = RetroTypography.lineHeightSp(9.5f, 13f, thai).sp,
                letterSpacing = RetroTypography.titleLetterSpacingSp(0.7f, thai).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .sizeIn(minWidth = 44.dp, minHeight = 44.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button) { onOpenSource(article.url) }
                    .semantics { contentDescription = openSourceLabel },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "↗",
                    color = retro.accent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Black,
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = article.title,
            color = retro.text,
            fontSize = 17.sp,
            fontWeight = RetroTypography.weight(FontWeight.Black, thai),
            lineHeight = RetroTypography.lineHeightSp(17f, 22f, thai).sp,
        )
        val meta = buildList {
            if (article.publishedAt != null) add(formatShortDate(article.publishedAt) to retro.textMuted)
            if (level != null) {
                val label = if (level.isEstimate) {
                    stringResource(R.string.news_level_estimate, level.level)
                } else {
                    stringResource(R.string.news_level_source, level.level)
                }
                val tone = when (newsLevelBand(level.level)) {
                    NewsLevelBand.FOUNDATION -> retro.accent
                    NewsLevelBand.INTERMEDIATE -> retro.warning
                    NewsLevelBand.ADVANCED -> retro.danger
                }
                add(label to tone)
            }
            if (doc != null) {
                add(stringResource(R.string.news_read_min, doc.analysis.readingMinutes) to retro.textMuted)
            }
            if (article.saved) add(stringResource(R.string.news_saved_badge) to retro.textMuted)
            if (reader.offlineReady) add(stringResource(R.string.news_offline_ready) to retro.textMuted)
        }
        if (meta.isNotEmpty()) {
            Spacer(Modifier.height(3.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                meta.forEachIndexed { index, (text, color) ->
                    if (index > 0) {
                        Text(
                            text = "·",
                            color = retro.textHint,
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                        )
                    }
                    Text(
                        text = text,
                        color = color,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        if (doc != null && doc.paragraphs.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            val translateLabel = stringResource(R.string.news_sentence_translate_label)
            val playLabel = NewsSentenceUi.playChipLabel(stringResource(R.string.news_sentence_play_label))
            Text(
                text = stringResource(R.string.news_reader_help_hint, translateLabel, playLabel),
                color = retro.textMuted,
                fontSize = 10.sp,
                lineHeight = RetroTypography.lineHeightSp(10f, 14f, thai).sp,
                fontWeight = RetroTypography.weight(FontWeight.SemiBold, thai),
            )
            // Thai text without the TH dictionary pack falls back to whole
            // sentences, so word lookup is unavailable. Say how to enable it
            // instead of leaving dead-looking text.
            val needsThaiPack = NewsLanguages.isThai(article.language) &&
                doc.sentences.any { sentence -> sentence.tokens.any { it.isFallback } }
            if (needsThaiPack) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = stringResource(R.string.news_reader_thai_pack_hint),
                    color = retro.warning,
                    fontSize = 10.sp,
                    lineHeight = RetroTypography.lineHeightSp(10f, 14f, thai).sp,
                    fontWeight = RetroTypography.weight(FontWeight.Bold, thai),
                )
            }
        }
        if (reader.articleError != null) {
            Spacer(Modifier.height(6.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(retro.panelSoft)
                    .border(2.dp, retro.ink, RoundedCornerShape(10.dp))
                    .padding(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.news_article_error, reader.articleError),
                    color = retro.text,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                NewsActionButton(
                    label = stringResource(R.string.news_retry),
                    onClick = onRetry,
                    fill = retro.titleYellow,
                    textColor = retro.titleInk,
                )
            }
        }
    }
}

private fun levelColorFor(level: String, retro: com.huabi.lens.ui.retro.RetroStyle): Color = when (newsLevelBand(level)) {
    NewsLevelBand.FOUNDATION -> retro.titleTeal
    NewsLevelBand.INTERMEDIATE -> retro.titleYellow
    NewsLevelBand.ADVANCED -> retro.titleBerry
}

/**
 * One font family for every word box in an article: the user's imported font
 * for that article language when set, otherwise the device's normal system
 * font (which already provides CJK fallback and a shared baseline).
 */
private fun articleBodyFontFamily(language: String): FontFamily =
    HuabiFonts.familyForLanguageTag(NewsLanguages.sourceLangId(language)?.code ?: language)

// -------------------------------------------------------------- paragraphs

/**
 * One paragraph of the article body: flowing sentence tokens inside a single
 * paper surface (no border, no grammar panel, no card per paragraph). Every
 * sentence keeps its own karaoke spans, inline play/translate chips and any
 * translation line shown under the paragraph.
 */
@Composable
private fun ParagraphBlock(
    reader: ReaderUiState,
    paragraph: ReaderParagraph,
    fontFamily: FontFamily,
    shape: RoundedCornerShape,
    first: Boolean,
    last: Boolean,
    onSentenceTap: (ReaderSentence) -> Unit,
    onPlaySentence: (Int) -> Unit,
    onSaveSentenceAudio: (ReaderSentence) -> Unit = {},
    onWordTap: (ReaderToken, String) -> Unit,
    onBounds: (Rect) -> Unit,
) {
    val retro = LocalRetroStyle.current
    val baseSp = (15 + reader.fontSizeStep * 2).toFloat()
    val readingSp = (baseSp * 0.55f).coerceAtLeast(8f)
    // Only Japanese/Chinese tokens can carry readings; never render blank
    // reading rows for Thai/Korean/English even if a stale toggle was saved.
    val showReadings = reader.showReadings && NewsReaderSettings.supportsReadings(reader.article.language)
    // Korean/Thai/English tokens carry explicit whitespace gap tokens (so
    // "27일" stays joined while "AP 통신" keeps its real space). Only sentences
    // without explicit space tokens (Japanese, Chinese, a Thai clause with no
    // parenthetical space) get the optional 4dp word gaps.
    val addWordGaps = reader.wordSpacing
    val active = reader.activeSentence?.let { index ->
        paragraph.sentences.any { it.index == index }
    } == true
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coordinates -> onBounds(coordinates.boundsInWindow()) }
            .clip(shape)
            .background(retro.panel),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 8.dp,
                    end = 12.dp,
                    top = if (first) 10.dp else 4.dp,
                    bottom = if (last) 10.dp else 4.dp,
                ),
        ) {
            // Read-aloud status: a small accent marker beside the paragraph
            // instead of painting the text yellow or underlining every word.
            Box(
                modifier = Modifier
                    .padding(top = 3.dp, end = 6.dp)
                    .width(3.dp)
                    .height(15.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (active) retro.accent else Color.Transparent),
            )
            Column(modifier = Modifier.weight(1f)) {
                paragraph.sentences.forEach { sentence ->
                    key(sentence.index) {
                        val karaokeMap = remember(sentence) { KaraokeTextMap.of(sentence) }
                        val sentenceSpans = remember(
                            karaokeMap,
                            sentence.index,
                            reader.activeSentence,
                            reader.activeWordToken,
                        ) {
                            if (reader.activeSentence == sentence.index) {
                                karaokeMap.spansFor(
                                    KaraokePresentation(
                                        sentenceIndex = reader.activeSentence,
                                        wordTokenIndex = reader.activeWordToken,
                                    ),
                                    sentence.index,
                                )
                            } else {
                                emptyList()
                            }
                        }
                        val isFallbackSentence = sentence.tokens.size == 1 && sentence.tokens[0].isFallback
                        if (isFallbackSentence) {
                            // Whole-sentence fallback (no tokenizer): text keeps
                            // the full column width and the chips sit right-aligned
                            // directly beneath this sentence.
                            val token = sentence.tokens[0]
                            val localSpans = KaraokeSpans.localSpans(sentenceSpans, 0, token.surface.length)
                            Column(Modifier.fillMaxWidth()) {
                                ReaderTokenContent(
                                    token = token,
                                    isSpaceOnly = false,
                                    localSpans = localSpans,
                                    showReading = showReadings,
                                    fontFamily = fontFamily,
                                    leadingGap = 0.dp,
                                    baseSp = baseSp,
                                    readingSp = readingSp,
                                    sentenceText = sentence.text,
                                    onWordTap = onWordTap,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    SentenceActionChips(
                                        sentence = sentence,
                                        reader = reader,
                                        onTranslate = { onSentenceTap(sentence) },
                                        onPlay = { onPlaySentence(sentence.index) },
                                        onSaveAudio = { onSaveSentenceAudio(sentence) },
                                    )
                                }
                            }
                        } else {
                            // One FlowRow per sentence: each sentence flows as
                            // its own block so the next sentence never continues
                            // after the previous sentence's chips. The chip
                            // group follows the last token as a sibling flow
                            // item: it sits right after a short sentence, and
                            // wraps to the next line (never squeezed or clipped)
                            // on narrow screens or large font scales.
                            val sentenceHasExplicitSpaces = sentence.tokens.any { token ->
                                token.surface.isNotEmpty() && token.surface.all { it.isWhitespace() }
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(0.dp),
                                verticalArrangement = Arrangement.spacedBy(0.dp),
                            ) {
                                var previousWasWord = false
                                sentence.tokens.forEachIndexed { tokenIndex, token ->
                                    val isSpaceOnly = token.surface.isNotEmpty() && token.surface.all { it.isWhitespace() }
                                    // Clip the active sentence/word spans to this token.
                                    // The word box still owns tap-to-lookup; karaoke only
                                    // paints style spans over the same text.
                                    val localSpans = if (sentenceSpans.isEmpty()) {
                                        emptyList()
                                    } else {
                                        karaokeMap.rangeForToken(tokenIndex)?.let { range ->
                                            KaraokeSpans.localSpans(sentenceSpans, range.start, range.end)
                                        }.orEmpty()
                                    }
                                    val gap = if (addWordGaps && !sentenceHasExplicitSpaces && previousWasWord && token.isWord && !isSpaceOnly) {
                                        4.dp
                                    } else {
                                        0.dp
                                    }
                                    ReaderTokenContent(
                                        token = token,
                                        isSpaceOnly = isSpaceOnly,
                                        localSpans = localSpans,
                                        showReading = showReadings,
                                        fontFamily = fontFamily,
                                        leadingGap = gap,
                                        baseSp = baseSp,
                                        readingSp = readingSp,
                                        sentenceText = sentence.text,
                                        onWordTap = onWordTap,
                                    )
                                    previousWasWord = !isSpaceOnly && token.isWord
                                }
                                SentenceActionChips(
                                    sentence = sentence,
                                    reader = reader,
                                    onTranslate = { onSentenceTap(sentence) },
                                    onPlay = { onPlaySentence(sentence.index) },
                                    onSaveAudio = { onSaveSentenceAudio(sentence) },
                                )
                            }
                        }
                    }
                }
                val translated = paragraph.sentences.mapNotNull { sentence ->
                    reader.translations[sentence.index]?.let { translation -> sentence to translation }
                }
                if (translated.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    translated.forEachIndexed { index, pair ->
                        if (index > 0) Spacer(Modifier.height(3.dp))
                        SentenceTranslationLine(pair.second, baseSp)
                    }
                }
            }
        }
    }
}

/**
 * One token inside a sentence: real whitespace from the article (preserved
 * for Thai/Korean spaces even when extra word gaps are off), a wrapped
 * fallback sentence for feeds/languages without a tokenizer, or a tappable
 * word box painted with the clipped karaoke spans.
 */
@Composable
private fun ReaderTokenContent(
    token: ReaderToken,
    isSpaceOnly: Boolean,
    localSpans: List<KaraokeSpan>,
    showReading: Boolean,
    fontFamily: FontFamily,
    leadingGap: Dp,
    baseSp: Float,
    readingSp: Float,
    sentenceText: String,
    onWordTap: (ReaderToken, String) -> Unit,
) {
    when {
        isSpaceOnly -> Spacer(Modifier.width((baseSp * 0.28f).dp))
        token.isFallback -> FallbackSentenceText(
            text = token.surface,
            localSpans = localSpans,
            baseSp = baseSp,
            fontFamily = fontFamily,
        )
        else -> WordBox(
            token = token,
            showReading = showReading,
            fontFamily = fontFamily,
            leadingGap = leadingGap,
            baseSp = baseSp,
            readingSp = readingSp,
            localSpans = localSpans,
            onClick = { onWordTap(token, sentenceText) },
        )
    }
}

/**
 * Per-sentence actions: play from this sentence and translate just this
 * sentence. 44dp-tall targets (matching the toolbar) with localized short
 * labels, so a kana-only or Thai learner never has to decode a bare 訳 glyph.
 */
@Composable
private fun SentenceActionChips(
    sentence: ReaderSentence,
    reader: ReaderUiState,
    onTranslate: () -> Unit,
    onPlay: () -> Unit,
    onSaveAudio: () -> Unit = {},
) {
    val retro = LocalRetroStyle.current
    val state = NewsSentenceUi.actionState(reader, sentence.index)
    val playLabel = NewsSentenceUi.playChipLabel(stringResource(R.string.news_sentence_play_label))
    val translateLabel = stringResource(R.string.news_sentence_translate_label)
    val translateFill = when (state.translate) {
        SentenceTranslateChip.IDLE -> retro.panelSoft
        SentenceTranslateChip.LOADING, SentenceTranslateChip.SHOWN -> retro.titleYellow
        SentenceTranslateChip.FAILED -> retro.danger
    }
    // FlowRow so the chip group itself wraps on narrow screens / large font
    // scales instead of overflowing horizontally.
    FlowRow(
        modifier = Modifier.padding(start = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        SentenceActionChip(
            text = playLabel,
            contentDescription = stringResource(R.string.news_sentence_play_desc, state.sentenceNumber),
            fill = if (state.playing) retro.titleTeal else retro.panelSoft,
            onClick = onPlay,
        )
        SentenceActionChip(
            text = translateLabel,
            contentDescription = stringResource(R.string.news_sentence_translate_desc, state.sentenceNumber),
            fill = translateFill,
            onClick = onTranslate,
        )
        SentenceActionChip(
            text = stringResource(R.string.media_news_save_sentence_short),
            contentDescription = stringResource(
                R.string.media_news_save_sentence_desc,
                state.sentenceNumber,
            ),
            fill = retro.panelSoft,
            onClick = onSaveAudio,
        )
    }
}

@Composable
private fun SentenceActionChip(
    text: String,
    contentDescription: String,
    fill: Color,
    onClick: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(10.dp)
    val foreground = if (fill.luminance() > 0.52f) retro.text else retro.titleInk
    Row(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .widthIn(min = 44.dp)
            .clip(shape)
            .background(fill)
            .border(2.dp, retro.ink, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = text,
            color = foreground,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * One collapsible grammar card for the whole article, placed after the body
 * so it never interrupts the reading flow. Lists every matched point once
 * (pattern + level); tapping a point reveals its meaning, formation and
 * first example.
 */
@Composable
private fun GrammarInArticleCard(
    points: List<GrammarPoint>,
    sentences: List<AnalyzedSentence>,
    baseSp: Float,
    onScrollToSentence: (AnalyzedSentence) -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val distinct = remember(points) { points.distinctBy { it.id } }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var expandedPointId by rememberSaveable { mutableStateOf("") }
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.news_grammar_title),
                    color = retro.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Black,
                    lineHeight = 18.sp,
                )
                Text(
                    text = stringResource(R.string.news_grammar_summary, distinct.size),
                    color = retro.textMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 15.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (expanded) "▾" else "▸",
                color = retro.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Black,
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    distinct.forEach { point ->
                        val open = expandedPointId == point.id
                        RetroChip(
                            label = "${point.pattern} ${point.level}",
                            selected = open,
                            onClick = { expandedPointId = if (open) "" else point.id },
                            fill = if (open) retro.titleTeal else retro.panelSoft,
                            textColor = if (open) retro.titleInk else retro.text,
                        )
                    }
                }
                val openPoint = distinct.firstOrNull { it.id == expandedPointId && it.id.isNotEmpty() }
                if (openPoint != null) {
                    val used = remember(openPoint.id, sentences) {
                        sentences.filter { sentence ->
                            sentence.grammarPoints.any { it.id == openPoint.id }
                        }.distinctBy { it.index }.take(5)
                    }
                    GrammarDetailLine(
                        point = openPoint,
                        usedIn = used,
                        baseSp = baseSp,
                        onScrollToSentence = onScrollToSentence,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.news_grammar_hint),
                        color = retro.textMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun GrammarDetailLine(
    point: GrammarPoint,
    usedIn: List<AnalyzedSentence>,
    baseSp: Float,
    onScrollToSentence: (AnalyzedSentence) -> Unit,
) {
    val retro = LocalRetroStyle.current
    // Reader sizes are anchored at the default step (baseSp 17), so grammar
    // details keep their original proportions while following A+/A-.
    val scale = baseSp / 17f
    val bodySp = (12f * scale).sp
    val bodyLine = (16f * scale).sp
    val smallSp = (11f * scale).sp
    val smallLine = (15f * scale).sp
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(retro.panelInset)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        val heading = buildString {
            append(point.pattern)
            append(" (")
            append(point.level)
            append(")")
            if (point.reading.isNotBlank()) {
                append(" · ")
                append(point.reading)
            }
        }
        Text(
            text = heading,
            color = retro.text,
            fontSize = bodySp,
            fontWeight = FontWeight.ExtraBold,
            lineHeight = bodyLine,
        )
        if (point.meaning.isNotBlank()) {
            Text(
                text = point.meaning,
                color = retro.textMuted,
                fontSize = bodySp,
                lineHeight = bodyLine,
            )
        }
        if (usedIn.isNotEmpty()) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = stringResource(R.string.news_grammar_used_in),
                color = retro.textMuted,
                fontSize = smallSp,
                fontWeight = FontWeight.Bold,
                lineHeight = smallLine,
            )
            usedIn.forEach { sentence ->
                Text(
                    text = "・${sentence.text}",
                    color = retro.text,
                    fontSize = bodySp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = bodyLine,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button) { onScrollToSentence(sentence) }
                        .padding(vertical = 2.dp),
                )
            }
        } else {
            val example = point.examples.firstOrNull()
            if (example != null && example.ja.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = example.ja,
                    color = retro.text,
                    fontSize = bodySp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = (17f * scale).sp,
                )
                if (example.en.isNotBlank()) {
                    Text(
                        text = example.en,
                        color = retro.textHint,
                        fontSize = smallSp,
                        lineHeight = smallLine,
                    )
                }
            }
        }
    }
}

/** Theme-safe karaoke colours resolved from the retro palette for light and dark. */
private data class KaraokeColors(
    val wordFill: Color,
    val wordText: Color,
    val sentenceSoft: Color,
    val sentenceLine: Color,
)

@Composable
private fun rememberKaraokeColors(): KaraokeColors {
    val retro = LocalRetroStyle.current
    return remember(retro) {
        KaraokeColors(
            wordFill = retro.titleYellow,
            wordText = retro.titleInk,
            // Soft sentence wash behind the spoken sentence; the solid word
            // fill shares the yellow family so the word reads as "on" inside it.
            sentenceSoft = retro.titleYellow.copy(alpha = if (retro.dark) 0.22f else 0.30f),
            sentenceLine = retro.titleTeal,
        )
    }
}

/**
 * Base word text as an AnnotatedString: the soft sentence span applies a
 * tinted background + underline, the solid word span paints a solid fill with
 * contrasting text over it. No clickable annotations are added here; the
 * enclosing word box keeps its tap-to-lookup modifier untouched.
 */
private fun buildWordText(text: String, localSpans: List<KaraokeSpan>, colors: KaraokeColors): AnnotatedString {
    if (localSpans.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        for (span in localSpans) {
            val start = span.start.coerceIn(0, text.length)
            val end = span.end.coerceIn(start, text.length)
            if (end <= start) continue
            when (span.kind) {
                KaraokeSpanKind.SENTENCE_SOFT -> addStyle(
                    SpanStyle(background = colors.sentenceSoft, textDecoration = TextDecoration.Underline),
                    start,
                    end,
                )
                KaraokeSpanKind.WORD_SOLID -> addStyle(
                    SpanStyle(
                        background = colors.wordFill,
                        color = colors.wordText,
                        fontWeight = FontWeight.Bold,
                        textDecoration = TextDecoration.None,
                    ),
                    start,
                    end,
                )
            }
        }
    }
}

/**
 * Whole-sentence fallback when no tokenizer is available (plain English feed
 * or missing dictionary pack): wrapped plain text, never a lookup box and
 * never clipped to two lines. Karaoke sentence highlighting still applies.
 */
@Composable
private fun FallbackSentenceText(
    text: String,
    localSpans: List<KaraokeSpan>,
    baseSp: Float,
    fontFamily: FontFamily,
) {
    val retro = LocalRetroStyle.current
    val karaokeColors = rememberKaraokeColors()
    val styled = remember(text, localSpans, karaokeColors) {
        buildWordText(text, localSpans, karaokeColors)
    }
    Text(
        text = styled,
        style = TextStyle(
            color = retro.text,
            fontSize = baseSp.sp,
            lineHeight = (baseSp * 1.55f).sp,
            fontWeight = FontWeight.Normal,
            fontFamily = fontFamily,
        ),
        modifier = Modifier.padding(vertical = 2.dp),
    )
}

@Composable
private fun WordBox(
    token: ReaderToken,
    showReading: Boolean,
    fontFamily: FontFamily,
    leadingGap: androidx.compose.ui.unit.Dp,
    baseSp: Float,
    readingSp: Float,
    localSpans: List<KaraokeSpan>,
    onClick: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val karaokeColors = rememberKaraokeColors()
    val reading = if (showReading) token.reading else ""
    val wordSolid = localSpans.any { it.kind == KaraokeSpanKind.WORD_SOLID }
    val sentenceSoft = localSpans.any { it.kind == KaraokeSpanKind.SENTENCE_SOFT }
    // Style-only AnnotatedString spans; the tap target stays the whole word
    // box, so tap-to-lookup keeps working while karaoke paints highlights.
    val baseText = buildWordText(token.surface, localSpans, karaokeColors)
    // With readings on, every token (kanji, kana, punctuation) renders the
    // same one-line reading box: the reading when there is one, a non-breaking
    // space otherwise. Same font size, weight and line height means every
    // word text shares one baseline at any font scale, and no token drops
    // below its neighbours. With readings off, text lines breathe a little
    // more because there is no reading row between them.
    val baseLineHeight = baseSp * (if (showReading) 1.24f else 1.64f)
    // Bottom-align the glyph line inside the fixed line height and drop the
    // extra font padding. Mixed scripts (e.g. Latin digits beside kanji) use
    // different fallback fonts with different ascenders, so centring each
    // line box made numbers float above the surrounding text. Bottom
    // alignment keeps every token on one baseline, and the tighter reading
    // line tucks furigana/pinyin closer to the word it belongs to.
    val glyphAlignment = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Bottom,
        trim = LineHeightStyle.Trim.None,
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .padding(start = leadingGap)
            // No clip on the whole word box: a long reading may extend
            // slightly left/right of a narrow base character and must stay
            // readable instead of being cut off by the tap clip.
            .clickable(enabled = token.isWord, role = Role.Button, onClick = onClick),
    ) {
        if (showReading) {
            Text(
                text = reading.ifEmpty { "\u00A0" },
                style = TextStyle(
                    color = when {
                        reading.isEmpty() -> Color.Transparent
                        wordSolid -> karaokeColors.wordText
                        sentenceSoft -> retro.textMuted
                        else -> retro.panelAccent
                    },
                    fontSize = readingSp.sp,
                    lineHeight = (readingSp * 1.04f).sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = fontFamily,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    lineHeightStyle = glyphAlignment,
                ),
                maxLines = 1,
                softWrap = false,
                // Pull the reading visually closer to its word: the font's
                // natural ascent leaves a large empty gap above the glyphs.
                modifier = Modifier.offset(y = (baseSp * 0.24f).dp),
            )
        }
        Text(
            text = baseText,
            style = TextStyle(
                color = if (token.isWord) retro.text else retro.textMuted,
                fontSize = baseSp.sp,
                lineHeight = baseLineHeight.sp,
                fontWeight = if (token.isWord) FontWeight.Medium else FontWeight.Normal,
                fontFamily = fontFamily,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = glyphAlignment,
            ),
        )
    }
}

@Composable
private fun SentenceTranslationLine(translation: SentenceTranslationUi, baseSp: Float) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(8.dp)
    // Anchored at the default reader step (baseSp 17) so translations start
    // at 13sp/12sp and follow the same A+/A- scale as the article text.
    val scale = baseSp / 17f
    val doneSp = (13f * scale).sp
    val noteSp = (12f * scale).sp
    val thaiDone = (translation as? SentenceTranslationUi.Done)?.text?.any { NewsTextAnalyzer.isThai(it) } == true
    val doneLineSp = RetroTypography.lineHeightSp(13f * scale, 18f * scale, thaiDone).sp
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, end = 2.dp, bottom = 2.dp)
            .clip(shape)
            .background(retro.panelInset)
            .border(1.dp, retro.divider, shape)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        when (translation) {
            SentenceTranslationUi.Loading -> Text(
                text = stringResource(R.string.news_translating),
                color = retro.textHint,
                fontSize = noteSp,
                fontWeight = FontWeight.SemiBold,
            )
            SentenceTranslationUi.Failed -> Text(
                text = stringResource(R.string.news_translation_failed),
                color = retro.danger,
                fontSize = noteSp,
                fontWeight = FontWeight.Bold,
            )
            is SentenceTranslationUi.Done -> Text(
                text = translation.text,
                color = retro.text,
                fontSize = doneSp,
                lineHeight = doneLineSp,
                fontWeight = RetroTypography.weight(FontWeight.SemiBold, thaiDone),
            )
        }
    }
}

// ---------------------------------------------------------------- word card

@Composable
private fun WordCardPanel(
    card: WordCardUi,
    sourceLangId: SourceLangId,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val ankiCtx = LocalContext.current.applicationContext
    val ankiScope = rememberCoroutineScope()
    var ankiSending by remember(card.word) { mutableStateOf(false) }
    val ankiAvailable = remember(ankiCtx) { isAnkiAvailable(ankiCtx) }
    val thai = isRetroThaiLocale() || card.sentence.any { NewsTextAnalyzer.isThai(it) } ||
        card.word.any { NewsTextAnalyzer.isThai(it) }
    RetroWindow(
        titleBarColor = retro.titleOrange,
        modifier = modifier.fillMaxWidth(),
        shadow = 4.dp,
        corner = 16.dp,
        titleBar = {
            Text(
                text = stringResource(R.string.news_word_title).uppercase(),
                color = retro.titleInk,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.weight(1f),
            )
            RetroIconTextButton(glyph = "✕", onClick = onDismiss, fill = retro.panel, contentDescription = stringResource(R.string.news_word_close))
        },
        content = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                if (card.loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = retro.accent, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.news_word_loading),
                            color = retro.textMuted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    return@Column
                }
                // FlowRow so a long Thai/Latin headword and its reading wrap
                // instead of pushing the reading off the right edge.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = card.word.ifBlank { card.token.surface },
                        color = retro.text,
                        fontSize = 24.sp,
                        fontWeight = RetroTypography.weight(FontWeight.Black, thai),
                        lineHeight = RetroTypography.lineHeightSp(24f, 28f, thai).sp,
                    )
                    if (card.reading.isNotBlank() && card.reading != card.word) {
                        Text(
                            text = card.reading,
                            color = retro.panelAccent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = RetroTypography.lineHeightSp(14f, 18f, thai).sp,
                            modifier = Modifier.padding(top = 5.dp),
                        )
                    }
                }
                if (card.inflectedFrom != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.news_word_conjugation, card.inflectedFrom),
                        color = retro.textHint,
                        fontSize = 11.sp,
                        lineHeight = RetroTypography.lineHeightSp(11f, 14f, thai).sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                // Save / Close stay under the headword instead of scrolling
                // out of reach behind definitions, characters and grammar.
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    NewsActionButton(
                        label = if (card.saved) stringResource(R.string.news_word_saved) else stringResource(R.string.news_word_save),
                        onClick = onSave,
                        enabled = !card.saved && !card.lookupFailed,
                        fill = if (card.saved) retro.titleTeal else retro.titleYellow,
                        textColor = retro.titleInk,
                    )
                    if (ankiAvailable && card.senses.isNotEmpty()) {
                        NewsActionButton(
                            label = stringResource(R.string.reader_anki_button),
                            onClick = {
                                if (!ankiSending) {
                                    ankiSending = true
                                    val word = card.word.ifBlank { card.token.surface }
                                    val fallback = card.senses.joinToString("\n")
                                    ankiScope.launch {
                                        try {
                                            sendLookupWordToAnki(
                                                ctx = ankiCtx,
                                                word = word,
                                                reading = card.reading,
                                                sourceLangId = sourceLangId,
                                                sentence = card.sentence,
                                                sentenceTranslation = null,
                                                fallbackDefinition = fallback,
                                            )
                                        } finally {
                                            ankiSending = false
                                        }
                                    }
                                }
                            },
                            enabled = !ankiSending && !card.lookupFailed,
                            fill = retro.panelSoft,
                            textColor = retro.text,
                        )
                    }
                    NewsActionButton(
                        label = stringResource(R.string.news_word_close),
                        onClick = onDismiss,
                        fill = retro.panelSoft,
                        textColor = retro.text,
                    )
                }
                Spacer(Modifier.height(8.dp))
                when {
                    card.lookupFailed -> Text(
                        text = stringResource(R.string.news_word_lookup_failed),
                        color = retro.danger,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    card.missingEntry -> Text(
                        text = stringResource(R.string.news_word_not_found),
                        color = retro.textMuted,
                        fontSize = 13.sp,
                        lineHeight = RetroTypography.lineHeightSp(13f, 18f, thai).sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    else -> {
                        card.senses.forEachIndexed { index, sense ->
                            if (index > 0) Spacer(Modifier.height(3.dp))
                            Text(
                                text = "• $sense",
                                color = retro.text,
                                fontSize = 14.sp,
                                lineHeight = RetroTypography.lineHeightSp(14f, 19f, thai).sp,
                            )
                        }
                    }
                }
                if (card.sentence.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    PixelRule(color = retro.divider, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.news_word_sentence),
                        color = retro.textMuted,
                        fontSize = 10.sp,
                        lineHeight = RetroTypography.lineHeightSp(10f, 14f, thai).sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = RetroTypography.titleLetterSpacingSp(0.5f, thai).sp,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = card.sentence,
                        color = retro.text,
                        fontSize = 13.sp,
                        lineHeight = RetroTypography.lineHeightSp(13f, 18f, thai).sp,
                        fontWeight = RetroTypography.weight(FontWeight.SemiBold, thai),
                    )
                }
                if (card.sentenceGrammar.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.news_word_grammar),
                        color = retro.textMuted,
                        fontSize = 10.sp,
                        lineHeight = RetroTypography.lineHeightSp(10f, 14f, thai).sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = RetroTypography.titleLetterSpacingSp(0.5f, thai).sp,
                    )
                    Spacer(Modifier.height(3.dp))
                    card.sentenceGrammar.forEach { line ->
                        Text(
                            text = "• $line",
                            color = retro.textMuted,
                            fontSize = 12.sp,
                            lineHeight = RetroTypography.lineHeightSp(12f, 16f, thai).sp,
                        )
                    }
                }
            }
        },
    )
}

// -------------------------------------------------------------- vocab panel

@Composable
private fun VocabPanel(
    reader: ReaderUiState,
    savedWords: List<SavedWord>,
    onClose: () -> Unit,
    onSaveCandidate: (VocabCandidate) -> Unit,
    onRemoveSavedWord: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val article = reader.article
    val vocabulary = reader.document?.analysis?.vocabulary.orEmpty()
    var showSaved by remember { mutableStateOf(false) }
    val savedIds = remember(savedWords) { savedWords.mapTo(HashSet()) { it.id } }
    RetroWindow(
        titleBarColor = retro.titleTeal,
        modifier = modifier.fillMaxWidth(),
        shadow = 4.dp,
        corner = 16.dp,
        titleBar = {
            Text(
                text = stringResource(R.string.news_vocab_title).uppercase(),
                color = retro.titleInk,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.weight(1f),
            )
            RetroIconTextButton(glyph = "✕", onClick = onClose, fill = retro.panel, contentDescription = stringResource(R.string.news_word_close))
        },
        content = {
            Column(Modifier.padding(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RetroChip(
                        label = stringResource(R.string.news_vocab_article_tab),
                        selected = !showSaved,
                        onClick = { showSaved = false },
                    )
                    RetroChip(
                        label = stringResource(R.string.news_vocab_saved_tab, savedWords.size),
                        selected = showSaved,
                        onClick = { showSaved = true },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (showSaved) {
                        if (savedWords.isEmpty()) {
                            Text(
                                text = stringResource(R.string.news_empty_words_body),
                                color = retro.textMuted,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                        savedWords.forEach { word ->
                            SavedWordRow(word = word, onRemove = { onRemoveSavedWord(word.id) })
                        }
                    } else {
                        if (vocabulary.isEmpty()) {
                            Text(
                                text = stringResource(R.string.news_vocab_empty),
                                color = retro.textMuted,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                        vocabulary.forEach { candidate ->
                            val wordId = NewsIds.savedWordId(article.id, candidate.lemma)
                            val saved = savedIds.contains(wordId)
                            val thaiRow = isRetroThaiLocale() || NewsLanguages.isThai(article.language)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(retro.panelInset)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(0.dp),
                                    ) {
                                        Text(
                                            text = candidate.lemma,
                                            color = retro.text,
                                            fontSize = 15.sp,
                                            fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thaiRow),
                                            lineHeight = RetroTypography.lineHeightSp(15f, 20f, thaiRow).sp,
                                        )
                                        if (candidate.reading.isNotBlank() && candidate.reading != candidate.lemma) {
                                            Text(
                                                text = candidate.reading,
                                                color = retro.panelAccent,
                                                fontSize = 11.sp,
                                                lineHeight = RetroTypography.lineHeightSp(11f, 15f, thaiRow).sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                        if (candidate.count > 1) {
                                            Text(
                                                text = stringResource(R.string.news_vocab_count, candidate.count),
                                                color = retro.textHint,
                                                fontSize = 10.sp,
                                                lineHeight = RetroTypography.lineHeightSp(10f, 14f, thaiRow).sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                    if (candidate.surface != candidate.lemma) {
                                        Text(
                                            text = stringResource(R.string.news_vocab_in_text, candidate.surface),
                                            color = retro.textHint,
                                            fontSize = 10.sp,
                                            lineHeight = RetroTypography.lineHeightSp(10f, 14f, thaiRow).sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                Spacer(Modifier.width(6.dp))
                                if (saved) {
                                    RetroPill(stringResource(R.string.news_vocab_saved), fill = retro.titleTeal, textColor = retro.titleInk)
                                } else {
                                    RetroChip(
                                        label = stringResource(R.string.news_vocab_save),
                                        selected = false,
                                        onClick = { onSaveCandidate(candidate) },
                                        fill = retro.titleYellow,
                                        textColor = retro.titleInk,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun SavedWordRow(word: SavedWord, onRemove: () -> Unit) {
    val retro = LocalRetroStyle.current
    val thaiRow = isRetroThaiLocale() || NewsLanguages.isThai(word.language)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(retro.panelInset)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                Text(
                    text = word.word,
                    color = retro.text,
                    fontSize = 15.sp,
                    fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thaiRow),
                    lineHeight = RetroTypography.lineHeightSp(15f, 20f, thaiRow).sp,
                )
                if (word.reading.isNotBlank() && word.reading != word.word) {
                    Text(
                        text = word.reading,
                        color = retro.panelAccent,
                        fontSize = 11.sp,
                        lineHeight = RetroTypography.lineHeightSp(11f, 15f, thaiRow).sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            if (word.meaning.isNotBlank()) {
                Text(
                    text = word.meaning,
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = RetroTypography.lineHeightSp(12f, 16f, thaiRow).sp,
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        RetroChip(
            label = stringResource(R.string.news_vocab_remove),
            selected = false,
            onClick = onRemove,
            fill = retro.panelSoft,
            textColor = retro.text,
        )
    }
}
