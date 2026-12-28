package com.huabi.lens.ui

import android.text.format.Formatter
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.ankiexport.AnkiExportFields
import com.huabi.lens.ankiexport.AnkiExportFormat
import com.huabi.lens.ankiexport.AnkiExportNote
import com.huabi.lens.ankiexport.AnkiExportNoteKind
import com.huabi.lens.ankiexport.AnkiExportPreview
import com.huabi.lens.ankiexport.AnkiExportSelection
import com.huabi.lens.ankiexport.AnkiExportWriter
import com.huabi.lens.ankiexport.AnkiReviewFilter
import com.huabi.lens.review.ClozeSupport
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroFilterChip
import com.huabi.lens.ui.retro.RetroInputField
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroSupportCard
import com.huabi.lens.ui.retro.RetroSupportLabel
import com.huabi.lens.ui.retro.RetroSupportNote
import com.huabi.lens.ui.retro.RetroSupportScaffold
import com.huabi.lens.ui.retro.RetroSupportStatus
import com.huabi.lens.ui.retro.RetroSupportSwitchRow
import com.huabi.lens.ui.retro.RetroSupportWindow
import com.huabi.lens.ui.retro.RetroTone
import com.huabi.lens.ui.retro.RetroTypography
import com.huabi.lens.ui.retro.isRetroThaiLocale
import com.huabi.lens.ui.retro.retroHardCase

/** Display label for a normalized language key offered by the review deck. */
data class AnkiExportLanguageOption(
    val code: String,
    val label: String,
)

/** Result shown in the "Deck ready" window after a package was built. */
data class AnkiDeckExportResultUi(
    val fileName: String,
    val deckName: String,
    val noteCount: Int,
    val cardCount: Int,
    val mediaCount: Int,
    val sizeBytes: Long,
    /** Display name of the saved copy, or null while only the cache copy exists. */
    val savedAs: String? = null,
    /** String form of the saved document Uri, kept across recreation. */
    val savedUri: String? = null,
)

/** View state for [AnkiDeckExportScreen], owned by [AnkiDeckExportActivity]. */
data class AnkiDeckExportUiState(
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val loadError: String? = null,
    val deckName: String = AnkiExportWriter.DEFAULT_DECK_NAME,
    /** Sanitized deck name that will actually be used inside the package. */
    val deckPreviewName: String = AnkiExportWriter.DEFAULT_DECK_NAME,
    val selection: AnkiExportSelection = AnkiExportSelection(),
    val reviewLanguages: List<AnkiExportLanguageOption> = emptyList(),
    val reviewTotal: Int = 0,
    val lookupTotal: Int = 0,
    val reviewSelectedCount: Int = 0,
    val lookupSelectedCount: Int = 0,
    val preview: AnkiExportPreview = AnkiExportPreview(),
    val busy: Boolean = false,
    val busyLabel: String? = null,
    val result: AnkiDeckExportResultUi? = null,
    val error: String? = null,
    val notice: String? = null,
) {
    val canExport: Boolean get() = loaded && !busy && preview.noteCount > 0
}

/**
 * Retro-styled Anki deck export page. Purely presentational: all data
 * loading, package building and file handling live in
 * [AnkiDeckExportActivity]. Every control is at least 48dp tall and carries
 * text labels for accessibility.
 */
@Composable
fun AnkiDeckExportScreen(
    state: AnkiDeckExportUiState,
    onBack: () -> Unit,
    onRetryLoad: () -> Unit,
    onDeckNameChange: (String) -> Unit,
    onSelectionChange: (AnkiExportSelection) -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onOpen: () -> Unit,
    onSaveCopy: () -> Unit,
    scrollState: ScrollState = rememberScrollState(),
) {
    val retro = LocalRetroStyle.current
    val busy = state.busy

    // Bring a finished export or a fresh error into view once it is laid out.
    LaunchedEffect(state.result?.fileName, state.error) {
        if (state.result != null || state.error != null) {
            withFrameNanos { }
            withFrameNanos { }
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    RetroSupportScaffold(
        title = stringResource(R.string.anki_export_title),
        titleBarColor = retro.titleTeal,
        iconRes = R.drawable.ic_export_notes,
        onBack = onBack,
        scrollState = scrollState,
        bottomBar = {
            ExportBar(state = state, onExport = onExport)
        },
    ) {
        RetroSupportNote(text = stringResource(R.string.anki_export_intro))

        if (state.loading && !state.loaded) {
            LoadingCard(text = stringResource(R.string.anki_export_loading))
        }

        val loadError = state.loadError
        if (loadError != null && !state.loaded) {
            MessageCard(text = loadError, isError = true)
            RetroSupportButton(
                text = stringResource(R.string.anki_export_retry),
                onClick = onRetryLoad,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (state.loaded) {
            IncludeWindow(
                state = state,
                onSelectionChange = onSelectionChange,
            )
            OptionsWindow(
                state = state,
                onDeckNameChange = onDeckNameChange,
                onSelectionChange = onSelectionChange,
            )
            SummaryWindow(preview = state.preview)

            val sample = state.preview.sample
            state.error?.let { MessageCard(text = it, isError = true) }
            state.notice?.let { MessageCard(text = it, isError = false) }
            if (sample != null) {
                SampleWindow(note = sample, noteCount = state.preview.noteCount)
            }
            state.result?.let { result ->
                ResultWindow(
                    result = result,
                    busy = busy,
                    onShare = onShare,
                    onOpen = onOpen,
                    onSaveCopy = onSaveCopy,
                )
            }
        }
    }
}

@Composable
private fun ExportBar(
    state: AnkiDeckExportUiState,
    onExport: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    Column(Modifier.fillMaxWidth()) {
        if (state.preview.noteCount > 0 && state.loaded) {
            Text(
                text = stringResource(
                    R.string.anki_export_summary_counts,
                    state.preview.noteCount,
                    state.preview.cardCount,
                    state.preview.mediaCount,
                ),
                color = retro.textMuted,
                fontSize = 12.sp,
                lineHeight = RetroTypography.lineHeightSp(12f, 16f, thai).sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        RetroSupportButton(
            text = if (state.busy) {
                state.busyLabel ?: stringResource(R.string.anki_export_exporting)
            } else {
                stringResource(R.string.anki_export_button)
            },
            onClick = onExport,
            enabled = state.canExport,
            primary = true,
            iconRes = R.drawable.ic_export_notes,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun LoadingCard(text: String) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    RetroSupportCard {
        Row(
            Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(horizontal = 14.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = retro.accent,
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text,
                color = retro.textMuted,
                fontSize = 13.sp,
                lineHeight = RetroTypography.lineHeightSp(13f, 19f, thai).sp,
            )
        }
    }
}

@Composable
private fun MessageCard(
    text: String,
    isError: Boolean,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val shape = RoundedCornerShape(12.dp)
    Text(
        text = text,
        color = if (isError) retro.danger else retro.text,
        fontSize = 13.5.sp,
        lineHeight = RetroTypography.lineHeightSp(13.5f, 20f, thai).sp,
        modifier = Modifier
            .fillMaxWidth()
            .retroHardCase(retro.hardShadow, 12.dp, 2.dp)
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, if (isError) retro.danger else retro.ink, shape)
            .padding(horizontal = 12.dp, vertical = 11.dp)
            .semantics {
                liveRegion = if (isError) LiveRegionMode.Assertive else LiveRegionMode.Polite
            },
    )
}

@Composable
private fun SectionDivider() {
    val retro = LocalRetroStyle.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 13.dp)
            .height(1.5.dp)
            .background(retro.divider),
    )
}

@Composable
private fun IncludeWindow(
    state: AnkiDeckExportUiState,
    onSelectionChange: (AnkiExportSelection) -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val selection = state.selection
    val busy = state.busy
    val hasReview = state.reviewTotal > 0
    val hasLookup = state.lookupTotal > 0

    RetroSupportWindow(
        title = stringResource(R.string.anki_export_section_source),
        titleBarColor = retro.titleTeal,
        iconRes = R.drawable.ic_export_notes,
    ) {
        RetroSupportSwitchRow(
            title = stringResource(R.string.anki_export_review_title),
            subtitle = if (hasReview) {
                stringResource(R.string.anki_export_review_count, state.reviewTotal)
            } else {
                stringResource(R.string.anki_export_review_none)
            },
            checked = selection.includeReview && hasReview,
            onCheckedChange = { onSelectionChange(selection.copy(includeReview = it)) },
            enabled = hasReview && !busy,
        )

        if (hasReview && selection.includeReview) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 13.dp, end = 13.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RetroSupportLabel(
                    text = stringResource(R.string.anki_export_language_label),
                    color = retro.text,
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RetroFilterChip(
                        label = stringResource(R.string.anki_export_language_all),
                        selected = selection.reviewLang == null,
                        onClick = {
                            if (!busy) onSelectionChange(selection.copy(reviewLang = null))
                        },
                    )
                    state.reviewLanguages.forEach { option ->
                        RetroFilterChip(
                            label = option.label,
                            selected = selection.reviewLang == option.code,
                            onClick = {
                                if (!busy) onSelectionChange(selection.copy(reviewLang = option.code))
                            },
                        )
                    }
                }

                RetroSupportLabel(
                    text = stringResource(R.string.anki_export_scope_label),
                    color = retro.text,
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RetroFilterChip(
                        label = stringResource(R.string.anki_export_filter_all),
                        selected = selection.reviewFilter == AnkiReviewFilter.ALL,
                        onClick = {
                            if (!busy) onSelectionChange(selection.copy(reviewFilter = AnkiReviewFilter.ALL))
                        },
                    )
                    RetroFilterChip(
                        label = stringResource(R.string.anki_export_filter_due),
                        selected = selection.reviewFilter == AnkiReviewFilter.DUE,
                        onClick = {
                            if (!busy) onSelectionChange(selection.copy(reviewFilter = AnkiReviewFilter.DUE))
                        },
                    )
                }

                RetroSupportSwitchRow(
                    title = stringResource(R.string.anki_export_include_suspended_title),
                    subtitle = stringResource(R.string.anki_export_include_suspended_subtitle),
                    checked = selection.includeSuspended,
                    onCheckedChange = { onSelectionChange(selection.copy(includeSuspended = it)) },
                    enabled = !busy,
                )
                RetroSupportSwitchRow(
                    title = stringResource(R.string.anki_export_preserve_schedule_title),
                    subtitle = stringResource(R.string.anki_export_preserve_schedule_subtitle),
                    checked = selection.preserveScheduling,
                    onCheckedChange = { onSelectionChange(selection.copy(preserveScheduling = it)) },
                    enabled = !busy,
                )
                Text(
                    text = stringResource(
                        R.string.anki_export_review_count,
                        state.reviewSelectedCount,
                    ),
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = RetroTypography.lineHeightSp(12f, 17f, thai).sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }

        SectionDivider()

        RetroSupportSwitchRow(
            title = stringResource(R.string.anki_export_wordlog_title),
            subtitle = if (hasLookup) {
                stringResource(R.string.anki_export_wordlog_count, state.lookupTotal)
            } else {
                stringResource(R.string.anki_export_wordlog_none)
            },
            checked = selection.includeWordLog && hasLookup,
            onCheckedChange = { onSelectionChange(selection.copy(includeWordLog = it)) },
            enabled = hasLookup && !busy,
        )
    }
}

@Composable
private fun OptionsWindow(
    state: AnkiDeckExportUiState,
    onDeckNameChange: (String) -> Unit,
    onSelectionChange: (AnkiExportSelection) -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val busy = state.busy
    val typed = state.deckName.trim()
    val showSanitized = typed.isNotEmpty() && state.deckPreviewName != typed
    val previewFileName = remember(state.deckPreviewName) {
        AnkiExportFormat.suggestedFileName(state.deckPreviewName, System.currentTimeMillis())
    }

    RetroSupportWindow(
        title = stringResource(R.string.anki_export_section_options),
        titleBarColor = retro.titleOrange,
        iconRes = R.drawable.ic_save,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RetroSupportLabel(
                text = stringResource(R.string.anki_export_deck_name_label),
                color = retro.text,
            )
            RetroInputField(
                value = state.deckName,
                onValueChange = onDeckNameChange,
                placeholder = stringResource(R.string.anki_export_deck_name_placeholder),
                enabled = !busy,
                imeAction = ImeAction.Done,
                modifier = Modifier.fillMaxWidth(),
            )
            if (showSanitized) {
                Text(
                    text = stringResource(R.string.anki_export_deck_name_sanitized, state.deckPreviewName),
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = RetroTypography.lineHeightSp(12f, 17f, thai).sp,
                )
            }
            Text(
                text = stringResource(R.string.anki_export_file_pattern_hint, previewFileName),
                color = retro.textHint,
                fontSize = 11.5.sp,
                lineHeight = RetroTypography.lineHeightSp(11.5f, 16f, thai).sp,
            )
        }

        SectionDivider()

        RetroSupportSwitchRow(
            title = stringResource(R.string.anki_export_keep_decks_title),
            subtitle = stringResource(R.string.anki_export_keep_decks_subtitle),
            checked = state.selection.keepDecks,
            onCheckedChange = { onSelectionChange(state.selection.copy(keepDecks = it)) },
            enabled = !busy,
        )

        SectionDivider()

        RetroSupportSwitchRow(
            title = stringResource(R.string.anki_export_reverse_title),
            subtitle = stringResource(R.string.anki_export_reverse_subtitle),
            checked = state.selection.reverseCards,
            onCheckedChange = { onSelectionChange(state.selection.copy(reverseCards = it)) },
            enabled = !busy,
        )
    }
}

@Composable
private fun SummaryWindow(preview: AnkiExportPreview) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    RetroSupportWindow(
        title = stringResource(R.string.anki_export_summary_title),
        titleBarColor = retro.titleBerry,
        iconRes = R.drawable.ic_description,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (preview.noteCount == 0) {
                Text(
                    text = stringResource(R.string.anki_export_summary_empty),
                    color = retro.textMuted,
                    fontSize = 13.sp,
                    lineHeight = RetroTypography.lineHeightSp(13f, 19f, thai).sp,
                )
            } else {
                RetroSupportStatus(
                    text = stringResource(
                        R.string.anki_export_summary_counts,
                        preview.noteCount,
                        preview.cardCount,
                        preview.mediaCount,
                    ),
                    tone = RetroTone.ACTIVE,
                )
                if (preview.mergedCount > 0) {
                    Text(
                        text = stringResource(R.string.anki_export_summary_merged, preview.mergedCount),
                        color = retro.textMuted,
                        fontSize = 12.sp,
                        lineHeight = RetroTypography.lineHeightSp(12f, 17f, thai).sp,
                        modifier = Modifier.padding(start = 22.dp),
                    )
                }
                if (preview.deckCount > 1) {
                    Text(
                        text = stringResource(R.string.anki_export_summary_decks, preview.deckCount),
                        color = retro.textMuted,
                        fontSize = 12.sp,
                        lineHeight = RetroTypography.lineHeightSp(12f, 17f, thai).sp,
                        modifier = Modifier.padding(start = 22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SampleWindow(
    note: AnkiExportNote,
    noteCount: Int,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val word = AnkiExportFields.field(note.fields, AnkiExportFields.WORD)
    val reading = AnkiExportFields.field(note.fields, AnkiExportFields.READING)
    val meaning = AnkiExportFields.field(note.fields, AnkiExportFields.MEANING)
    val sentence = AnkiExportFields.field(note.fields, AnkiExportFields.SENTENCE)
    val language = AnkiExportFields.field(note.fields, AnkiExportFields.LANGUAGE)
    val source = AnkiExportFields.field(note.fields, AnkiExportFields.SOURCE)
    val isCloze = note.kind == AnkiExportNoteKind.CLOZE && ClozeSupport.hasCloze(note.clozeText)
    // For cloze notes the front hides the active deletion and the reading is
    // withheld so it cannot give the answer away; the back reveals the sentence.
    val frontText = if (isCloze) ClozeSupport.front(note.clozeText).ifBlank { word } else word
    val revealedText = if (isCloze) ClozeSupport.back(note.clozeText) else ""

    RetroSupportWindow(
        title = stringResource(R.string.anki_export_preview_title),
        titleBarColor = retro.titlePink,
        iconRes = R.drawable.ic_card_stack,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RetroSupportLabel(text = stringResource(R.string.anki_export_preview_front), color = retro.text)
            SampleBox {
                if (language.isNotBlank()) {
                    Text(
                        text = language.uppercase(),
                        color = retro.textMuted,
                        fontSize = 10.5.sp,
                        letterSpacing = RetroTypography.titleLetterSpacingSp(0.8f, thai).sp,
                        fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                        lineHeight = RetroTypography.lineHeightSp(10.5f, 14f, thai).sp,
                    )
                }
                if (isCloze) {
                    Text(
                        text = stringResource(R.string.anki_export_preview_cloze),
                        color = retro.accent,
                        fontSize = 10.5.sp,
                        letterSpacing = RetroTypography.titleLetterSpacingSp(0.8f, thai).sp,
                        fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                        lineHeight = RetroTypography.lineHeightSp(10.5f, 14f, thai).sp,
                    )
                }
                Text(
                    text = frontText.ifBlank { " " },
                    color = retro.text,
                    fontSize = if (isCloze) 20.sp else 26.sp,
                    fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                    lineHeight = RetroTypography.lineHeightSp(
                        if (isCloze) 20f else 26f,
                        if (isCloze) 29f else 33f,
                        thai,
                    ).sp,
                    textAlign = TextAlign.Center,
                )
                if (!isCloze && reading.isNotBlank() && reading != word) {
                    Text(
                        text = reading,
                        color = retro.textMuted,
                        fontSize = 15.sp,
                        lineHeight = RetroTypography.lineHeightSp(15f, 21f, thai).sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            RetroSupportLabel(text = stringResource(R.string.anki_export_preview_back), color = retro.text)
            SampleBox(centered = false) {
                if (isCloze && revealedText.isNotBlank()) {
                    Text(
                        text = revealedText,
                        color = retro.text,
                        fontSize = 15.sp,
                        fontWeight = RetroTypography.weight(FontWeight.SemiBold, thai),
                        lineHeight = RetroTypography.lineHeightSp(15f, 22f, thai).sp,
                    )
                }
                if (meaning.isNotBlank()) {
                    Text(
                        text = meaning,
                        color = retro.text,
                        fontSize = 16.sp,
                        fontWeight = RetroTypography.weight(FontWeight.SemiBold, thai),
                        lineHeight = RetroTypography.lineHeightSp(16f, 23f, thai).sp,
                    )
                }
                if (sentence.isNotBlank()) {
                    val shape = RoundedCornerShape(8.dp)
                    Text(
                        text = sentence,
                        color = retro.text,
                        fontSize = 14.sp,
                        lineHeight = RetroTypography.lineHeightSp(14f, 21f, thai).sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(retro.panel)
                            .border(1.dp, retro.divider, shape)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
                if (source.isNotBlank()) {
                    Text(
                        text = source,
                        color = retro.textMuted,
                        fontSize = 11.5.sp,
                        lineHeight = RetroTypography.lineHeightSp(11.5f, 16f, thai).sp,
                    )
                }
            }
            if (noteCount > 1) {
                Text(
                    text = stringResource(R.string.anki_export_preview_more, noteCount),
                    color = retro.textMuted,
                    fontSize = 11.5.sp,
                    lineHeight = RetroTypography.lineHeightSp(11.5f, 16f, thai).sp,
                )
            }
        }
    }
}

@Composable
private fun SampleBox(
    centered: Boolean = true,
    content: @Composable () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panelInset)
            .border(1.5.dp, retro.ink, shape)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        content()
    }
}

@Composable
private fun ResultWindow(
    result: AnkiDeckExportResultUi,
    busy: Boolean,
    onShare: () -> Unit,
    onOpen: () -> Unit,
    onSaveCopy: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val context = LocalContext.current
    val sizeText = Formatter.formatShortFileSize(context, result.sizeBytes)
    RetroSupportWindow(
        title = stringResource(R.string.anki_export_result_title),
        titleBarColor = retro.titleTeal,
        iconRes = R.drawable.ic_check,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RetroSupportStatus(
                text = stringResource(
                    R.string.anki_export_result_counts,
                    result.noteCount,
                    result.cardCount,
                    result.mediaCount,
                    sizeText,
                ),
                tone = RetroTone.ACTIVE,
            )
            Text(
                text = stringResource(R.string.anki_export_result_file, result.fileName),
                color = retro.text,
                fontSize = 12.5.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = RetroTypography.lineHeightSp(12.5f, 18f, thai).sp,
            )
            Text(
                text = if (result.savedAs != null) {
                    stringResource(R.string.anki_export_result_saved, result.savedAs)
                } else {
                    stringResource(R.string.anki_export_result_not_saved)
                },
                color = if (result.savedAs != null) retro.text else retro.textMuted,
                fontSize = 13.sp,
                lineHeight = RetroTypography.lineHeightSp(13f, 19f, thai).sp,
            )
            Text(
                text = stringResource(R.string.anki_export_result_hint),
                color = retro.textMuted,
                fontSize = 12.sp,
                lineHeight = RetroTypography.lineHeightSp(12f, 17f, thai).sp,
            )
            Spacer(Modifier.height(2.dp))
            RetroSupportButton(
                text = stringResource(R.string.anki_export_share),
                onClick = onShare,
                enabled = !busy,
                primary = true,
                iconRes = R.drawable.ic_send,
                modifier = Modifier.fillMaxWidth(),
            )
            RetroSupportButton(
                text = stringResource(R.string.anki_export_open),
                onClick = onOpen,
                enabled = !busy,
                iconRes = R.drawable.ic_open_in_new,
                modifier = Modifier.fillMaxWidth(),
            )
            RetroSupportButton(
                text = stringResource(R.string.anki_export_save_copy),
                onClick = onSaveCopy,
                enabled = !busy,
                iconRes = R.drawable.ic_save,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
