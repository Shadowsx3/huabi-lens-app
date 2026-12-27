package com.huabi.lens.ui.reading

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import com.huabi.lens.OneShotOverlayData
import com.huabi.lens.R
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageEngines
import com.huabi.lens.language.TextOrientation
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroSupportCard
import com.huabi.lens.ui.retro.RetroSupportLabel
import com.huabi.lens.ui.retro.RetroSupportNote
import com.huabi.lens.ui.retro.RetroSupportScaffold

/** Height reserved above word tokens for a reading hint row. */
private val ReadingBandHeight = 15.dp

/**
 * Self-contained retro-styled reading mode over OCR text. Every OCR group is
 * shown as a card of its lines in reading order: the original line with
 * tappable word tokens (furigana / pinyin hints where the analyzer supplied
 * them) and an optional translation line under the group.
 *
 * The screen is presentation-only: the host owns the state and decides what a
 * word tap opens (the existing lookup card, word page, etc.). Use
 * [OcrLineReadingRoute] to get the state holder and analyzer wired for a
 * capture, or drive [OcrLineReadingController] / [OcrLineReadingScreen]
 * directly.
 */
@Composable
fun OcrLineReadingScreen(
    state: OcrLineReadingUiState,
    onWordTap: (OcrReadingWordTap) -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit = onBack,
    onToggleTranslations: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    title: String = stringResource(R.string.ocr_line_reading_title),
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val document = state.document
    val loadFailedText = stringResource(R.string.reader_ocr_failed)
    RetroSupportScaffold(
        title = title,
        titleBarColor = retro.titleTeal,
        iconRes = R.drawable.ic_translate,
        onBack = onBack,
        modifier = modifier,
        bottomBar = {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (document != null && document.hasTranslations && onToggleTranslations != null) {
                    RetroSupportButton(
                        text = if (state.showTranslations) {
                            stringResource(R.string.reader_translation_hide)
                        } else {
                            stringResource(R.string.reader_translation_show)
                        },
                        onClick = onToggleTranslations,
                        modifier = Modifier.weight(1f),
                        iconRes = R.drawable.ic_translate,
                    )
                }
                RetroSupportButton(
                    text = stringResource(R.string.reader_lookup_close),
                    onClick = onClose,
                    modifier = Modifier.weight(1f),
                    primary = true,
                    iconRes = R.drawable.ic_close,
                )
            }
        },
    ) {
        when {
            state.loading -> {
                RetroSupportNote(
                    text = stringResource(R.string.reader_ocr_running),
                    textAlign = TextAlign.Center,
                )
            }
            state.errorMessage != null -> {
                RetroSupportNote(
                    text = state.errorMessage.ifBlank { loadFailedText },
                    textAlign = TextAlign.Center,
                )
                if (onRetry != null) {
                    RetroSupportButton(
                        text = stringResource(R.string.reader_retry),
                        onClick = onRetry,
                        modifier = Modifier.fillMaxWidth(),
                        primary = true,
                    )
                }
            }
            document == null || document.groups.isEmpty() -> {
                RetroSupportNote(
                    text = stringResource(R.string.reader_ocr_empty),
                    textAlign = TextAlign.Center,
                )
            }
            else -> {
                RetroSupportLabel(
                    text = stringResource(R.string.section_original),
                    color = retro.textMuted,
                )
                document.groups.forEachIndexed { ordinal, group ->
                    OcrReadingGroupCard(
                        group = group,
                        ordinal = ordinal,
                        showTranslations = state.showTranslations,
                        showReadings = state.showReadings,
                        selectedWordKey = state.selectedWordKey,
                        onWordTap = onWordTap,
                    )
                }
            }
        }
    }
}

/**
 * Ready-to-host entry point: remembers a controller and a source-engine
 * analyzer for [sourceLangId], converts [data] on every change, and routes the
 * screen's callbacks. [onWordTap] receives the tapped word with its surface,
 * dictionary form, reading and original token span for the host's lookup.
 */
@Composable
fun OcrLineReadingRoute(
    data: OneShotOverlayData?,
    sourceLangId: SourceLangId,
    onWordTap: (OcrReadingWordTap) -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit = onBack,
    modifier: Modifier = Modifier,
    includeTranslations: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val analyzer = remember(context, sourceLangId) {
        OcrLineAnalyzer { text ->
            OcrLineReadingAnalyzer.analyzeWith(
                SourceLanguageEngines.get(context.applicationContext, sourceLangId),
                text,
            )
        }
    }
    val currentWordTap by rememberUpdatedState(onWordTap)
    val currentBack by rememberUpdatedState(onBack)
    val currentClose by rememberUpdatedState(onClose)
    val controller = remember(analyzer) {
        OcrLineReadingController(
            analyzer = analyzer,
            scope = scope,
            onWordTap = { tap -> currentWordTap(tap) },
            onExit = { reason ->
                if (reason == OcrReadingExit.BACK) currentBack() else currentClose()
            },
        )
    }
    LaunchedEffect(controller, data, includeTranslations) {
        controller.loadNow(data, includeTranslations)
    }
    DisposableEffect(controller) {
        onDispose { controller.cancel() }
    }
    val state by controller.state.collectAsState()
    OcrLineReadingScreen(
        state = state,
        onWordTap = controller::onWordTapped,
        onBack = controller::back,
        onClose = controller::close,
        onToggleTranslations = controller::toggleTranslations,
        onRetry = controller::retry,
        modifier = modifier,
    )
}

@Composable
private fun OcrReadingGroupCard(
    group: OcrReadingGroup,
    ordinal: Int,
    showTranslations: Boolean,
    showReadings: Boolean,
    selectedWordKey: String?,
    onWordTap: (OcrReadingWordTap) -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroSupportCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(retro.panelSoft)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(retro.titleTeal)
                    .border(1.5.dp, retro.ink, RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${ordinal + 1}",
                    color = retro.titleInk,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (group.orientation == TextOrientation.VERTICAL) {
                Box(
                    Modifier
                        .width(4.dp)
                        .height(18.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(retro.titleOrange),
                )
                Spacer(Modifier.width(8.dp))
            }
            Spacer(Modifier.weight(1f))
            if (showTranslations && group.hasTranslation) {
                Box(
                    Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(retro.accent)
                        .border(1.dp, retro.ink, CircleShape),
                )
            }
        }
        if (group.orientation == TextOrientation.VERTICAL && group.lines.isNotEmpty()) {
            OcrReadingVerticalLines(group, showReadings, selectedWordKey, onWordTap)
        } else {
            Column(Modifier.fillMaxWidth()) {
                group.lines.forEachIndexed { index, line ->
                    if (index > 0) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .height(1.dp)
                                .background(retro.divider),
                        )
                    }
                    OcrReadingHorizontalLine(group, line, showReadings, selectedWordKey, onWordTap)
                }
            }
        }
        if (showTranslations && group.hasTranslation) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(retro.panelInset)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                RetroSupportLabel(
                    text = stringResource(R.string.section_translation),
                    color = retro.textMuted,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = group.translation.orEmpty(),
                    color = retro.text,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OcrReadingHorizontalLine(
    group: OcrReadingGroup,
    line: OcrReadingLine,
    showReadings: Boolean,
    selectedWordKey: String?,
    onWordTap: (OcrReadingWordTap) -> Unit,
) {
    val retro = LocalRetroStyle.current
    val items = remember(line.text, line.words) { line.displayItems() }
    val showHints = showReadings && line.hasReading
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Start,
        verticalArrangement = Arrangement.Top,
    ) {
        for (item in items) {
            when (item) {
                is OcrReadingItem.Gap -> {
                    Text(
                        // Non-breaking spaces keep the OCR gap visible and
                        // prevent flow layout from trimming it away.
                        text = item.text.replace(' ', '\u00A0'),
                        color = retro.text,
                        fontSize = 20.sp,
                        lineHeight = 28.sp,
                        modifier = if (showHints) Modifier.padding(top = ReadingBandHeight) else Modifier,
                    )
                }
                is OcrReadingItem.Word -> {
                    val tap = group.tapFor(line, item.wordIndex)
                    val selected = tap != null && tap.key == selectedWordKey
                    val shape = RoundedCornerShape(6.dp)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(shape)
                            .background(if (selected) retro.accent.copy(alpha = 0.24f) else Color.Transparent)
                            .then(if (selected) Modifier.border(1.5.dp, retro.accent, shape) else Modifier)
                            .clickable(enabled = tap != null, role = Role.Button) {
                                tap?.let(onWordTap)
                            }
                            .padding(horizontal = 1.dp, vertical = 1.dp),
                    ) {
                        if (showHints) {
                            if (item.word.hasReading) {
                                Text(
                                    text = item.word.reading.orEmpty(),
                                    color = retro.textMuted,
                                    fontSize = 10.sp,
                                    lineHeight = 13.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            } else {
                                Spacer(Modifier.height(ReadingBandHeight))
                            }
                        }
                        Text(
                            text = item.word.surface,
                            color = if (selected) retro.accent else retro.text,
                            fontSize = 20.sp,
                            lineHeight = 28.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OcrReadingVerticalLines(
    group: OcrReadingGroup,
    showReadings: Boolean,
    selectedWordKey: String?,
    onWordTap: (OcrReadingWordTap) -> Unit,
) {
    val scroll = rememberScrollState()
    // Vertical Japanese / Chinese reads right to left: RTL lays the first
    // column at the right edge, where horizontal scrolling starts.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scroll)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            for (line in group.lines) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    OcrReadingVerticalColumn(group, line, showReadings, selectedWordKey, onWordTap)
                }
            }
        }
    }
}

@Composable
private fun OcrReadingVerticalColumn(
    group: OcrReadingGroup,
    line: OcrReadingLine,
    showReadings: Boolean,
    selectedWordKey: String?,
    onWordTap: (OcrReadingWordTap) -> Unit,
) {
    val retro = LocalRetroStyle.current
    val items = remember(line.text, line.words) { line.displayItems() }
    val showHints = showReadings && line.hasReading
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(retro.panelInset.copy(alpha = 0.45f))
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (item in items) {
            when (item) {
                is OcrReadingItem.Gap -> {
                    for (ch in item.text) {
                        if (ch.isWhitespace()) continue
                        Text(
                            text = ch.toString(),
                            color = retro.text,
                            fontSize = 20.sp,
                            lineHeight = 22.sp,
                        )
                    }
                }
                is OcrReadingItem.Word -> {
                    val tap = group.tapFor(line, item.wordIndex)
                    val selected = tap != null && tap.key == selectedWordKey
                    val shape = RoundedCornerShape(6.dp)
                    Row(
                        verticalAlignment = Alignment.Top,
                        modifier = Modifier
                            .clip(shape)
                            .background(if (selected) retro.accent.copy(alpha = 0.24f) else Color.Transparent)
                            .then(if (selected) Modifier.border(1.5.dp, retro.accent, shape) else Modifier)
                            .clickable(enabled = tap != null, role = Role.Button) {
                                tap?.let(onWordTap)
                            }
                            .padding(vertical = 1.dp),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            for (ch in item.word.surface) {
                                Text(
                                    text = ch.toString(),
                                    color = if (selected) retro.accent else retro.text,
                                    fontSize = 20.sp,
                                    lineHeight = 22.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        if (showHints && item.word.hasReading) {
                            Text(
                                text = item.word.reading.orEmpty(),
                                color = retro.textMuted,
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                modifier = Modifier.padding(start = 2.dp, top = 1.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
