package com.huabi.lens.ui.reader

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroInputField
import com.huabi.lens.ui.retro.RetroDialogWindow
import com.huabi.lens.ui.retro.panelAccent

/**
 * Compact retro window card for word lookup results. It overlays the reading
 * surface at the bottom; closing it only hides the card, never leaves the
 * reader. Tapping another word replaces [state].
 */
@Composable
fun ReaderLookupCard(
    state: ReaderLookupUiState,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    saved: Boolean = false,
    onSave: (() -> Unit)? = null,
    wordStatus: KnowledgeStatus? = null,
    onSetStatus: ((KnowledgeStatus) -> Unit)? = null,
    onAddToAnki: (() -> Unit)? = null,
    onEditSentence: ((String) -> Unit)? = null,
    preferSentenceTab: Boolean = false,
) {
    if (state is ReaderLookupUiState.Idle) return
    val retro = LocalRetroStyle.current
    ReaderWindow(
        titleBarColor = retro.titleYellow,
        modifier = modifier,
        titleBar = {
            Text(
                text = stringResource(R.string.reader_lookup_title),
                color = retro.titleInk,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                maxLines = 1,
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
        when (state) {
            ReaderLookupUiState.Idle -> Unit
            is ReaderLookupUiState.Loading -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReaderIndeterminateBar(
                        modifier = Modifier
                            .width(56.dp)
                            .height(8.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(
                            R.string.reader_lookup_loading,
                            lookupHeading(state.word, state.reading),
                        ),
                        color = retro.text,
                        fontSize = 14.sp,
                        maxLines = 2,
                    )
                }
            }
            is ReaderLookupUiState.Result -> LookupResultBody(
                state = state,
                saved = saved,
                onSave = onSave,
                onClose = onClose,
                wordStatus = wordStatus,
                onSetStatus = onSetStatus,
                onAddToAnki = onAddToAnki,
                onEditSentence = onEditSentence,
                preferSentenceTab = preferSentenceTab,
            )
        }
    }
}

private fun lookupHeading(word: String, reading: String?): String {
    val cleanWord = word.trim()
    val cleanReading = reading?.trim().orEmpty()
    return if (cleanReading.isNotEmpty() && cleanReading != cleanWord) {
        "$cleanWord ($cleanReading)"
    } else {
        cleanWord
    }
}

private enum class LookupTab { VOCABULARY, SENTENCE }

@Composable
private fun LookupResultBody(
    state: ReaderLookupUiState.Result,
    saved: Boolean,
    onSave: (() -> Unit)?,
    onClose: () -> Unit,
    wordStatus: KnowledgeStatus?,
    onSetStatus: ((KnowledgeStatus) -> Unit)?,
    onAddToAnki: (() -> Unit)?,
    onEditSentence: ((String) -> Unit)?,
    preferSentenceTab: Boolean,
) {
    val retro = LocalRetroStyle.current
    val model = state.model
    val sentence = model.sentence
    var tab by remember(model.word, model.reading, sentence) {
        mutableStateOf(
            if (sentence != null && preferSentenceTab) LookupTab.SENTENCE else LookupTab.VOCABULARY,
        )
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 470.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = model.word,
                color = retro.text,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
            )
            val reading = model.reading
            if (reading != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = reading,
                    color = retro.panelAccent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }
        }

        // Save / Close stay at the top of the card instead of scrolling out
        // of reach behind a long definition, grammar notes and sentence.
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onSave != null) {
                ReaderActionButton(
                    text = if (saved) {
                        stringResource(R.string.reader_lookup_saved)
                    } else {
                        stringResource(R.string.reader_lookup_save)
                    },
                    onClick = onSave,
                    enabled = !saved,
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
            }
            ReaderActionButton(
                text = stringResource(R.string.reader_lookup_close),
                onClick = onClose,
                fill = retro.panelSoft,
                compact = true,
                modifier = Modifier.weight(1f),
            )
            if (onAddToAnki != null) {
                ReaderActionButton(
                    text = stringResource(R.string.reader_anki_button),
                    onClick = onAddToAnki,
                    fill = retro.panelSoft,
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Grading sits right under Save / Close so a learner can mark the
        // word without scrolling past a long definition or sentence.
        if (onSetStatus != null) {
            Spacer(Modifier.height(10.dp))
            LookupStatusRow(wordStatus = wordStatus, onSetStatus = onSetStatus)
        }

        if (sentence != null) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ReaderLookupTab(
                    label = stringResource(R.string.word_popup_tab_vocabulary),
                    selected = tab == LookupTab.VOCABULARY,
                    onClick = { tab = LookupTab.VOCABULARY },
                    modifier = Modifier.weight(1f),
                )
                ReaderLookupTab(
                    label = stringResource(R.string.word_popup_tab_sentence),
                    selected = tab == LookupTab.SENTENCE,
                    onClick = { tab = LookupTab.SENTENCE },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (sentence != null && tab == LookupTab.SENTENCE) {
            Spacer(Modifier.height(8.dp))
            SentenceTabContent(
                model = model,
                sentence = sentence,
                onEditSentence = onEditSentence,
            )
        } else {
            VocabularyTabContent(state = state, model = model, hasSentence = sentence != null)
        }
    }
}

@Composable
private fun ReaderLookupTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)
    val fill = if (selected) retro.accent else retro.panelSoft
    val ink = if (selected) com.huabi.lens.ui.retro.onFillInk(retro.accent) else retro.text
    Box(
        modifier = modifier
            .height(40.dp)
            .clip(shape)
            .background(fill)
            .border(2.dp, retro.ink, shape)
            .clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun SentenceTabContent(
    model: ReaderLookupCardModel,
    sentence: String,
    onEditSentence: ((String) -> Unit)?,
) {
    val retro = LocalRetroStyle.current
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
    var showEditor by remember(sentence) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panelInset)
            .border(1.5.dp, retro.ink, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.reader_lookup_sentence).uppercase(),
                color = retro.textMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.weight(1f),
            )
            if (onEditSentence != null) {
                val editShape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
                Box(
                    modifier = Modifier
                        .height(28.dp)
                        .clip(editShape)
                        .background(retro.panelSoft)
                        .border(1.5.dp, retro.ink, editShape)
                        .clickable(role = Role.Button) { showEditor = true }
                        .padding(horizontal = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.reader_lookup_sentence_adjust),
                        color = retro.text,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = sentence,
            color = retro.text,
            fontSize = 15.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.reader_lookup_translation).uppercase(),
            color = retro.textMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.8.sp,
        )
        Spacer(Modifier.height(4.dp))
        when {
            model.sentenceTranslation != null -> Text(
                text = model.sentenceTranslation,
                color = retro.text,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
            model.sentenceTranslationLoading -> Row(verticalAlignment = Alignment.CenterVertically) {
                ReaderIndeterminateBar(Modifier.width(44.dp).height(7.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.reader_lookup_translating_sentence),
                    color = retro.textMuted,
                    fontSize = 12.sp,
                )
            }
            else -> Text(
                text = stringResource(R.string.reader_lookup_translation_unavailable),
                color = retro.textMuted,
                fontSize = 12.sp,
            )
        }
        if (model.sentenceGrammarLines.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.reader_lookup_sentence_grammar).uppercase(),
                color = retro.textMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
            )
            Spacer(Modifier.height(4.dp))
            model.sentenceGrammarLines.forEach { line ->
                LookupBulletLine(line)
                Spacer(Modifier.height(4.dp))
            }
        }
    }
    if (showEditor && onEditSentence != null) {
        SentenceAdjustDialog(
            sentence = sentence,
            context = model.sentenceContext,
            onDismiss = { showEditor = false },
            onApply = { edited ->
                showEditor = false
                onEditSentence(edited)
            },
        )
    }
}

@Composable
private fun SentenceAdjustDialog(
    sentence: String,
    context: String?,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit,
) {
    val retro = LocalRetroStyle.current
    var draft by remember(sentence) { mutableStateOf(sentence) }
    val hasContext = !context.isNullOrBlank() && context != sentence
    RetroDialogWindow(
        title = stringResource(R.string.reader_lookup_sentence_edit_title),
        onDismiss = onDismiss,
        titleBarColor = retro.titleOrange,
        footer = {
            RetroSupportButton(
                text = stringResource(R.string.reader_lookup_sentence_cancel),
                onClick = onDismiss,
                fill = retro.panelSoft,
                modifier = Modifier.weight(1f),
            )
            RetroSupportButton(
                text = stringResource(R.string.reader_lookup_sentence_apply),
                onClick = { onApply(draft.trim()) },
                enabled = draft.isNotBlank(),
                primary = true,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Text(
            text = stringResource(R.string.reader_lookup_sentence_edit_hint),
            color = retro.textMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        RetroInputField(
            value = draft,
            onValueChange = { draft = it },
            placeholder = stringResource(R.string.reader_lookup_sentence),
            singleLine = false,
            modifier = Modifier.fillMaxWidth(),
        )
        if (hasContext) {
            Text(
                text = stringResource(R.string.reader_lookup_sentence_context).uppercase(),
                color = retro.textMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
            )
            Text(
                text = context.orEmpty(),
                color = retro.text,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 120.dp)
                    .verticalScroll(rememberScrollState()),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReaderChipButton(
                    text = stringResource(R.string.reader_lookup_sentence_use_context),
                    onClick = { draft = context.orEmpty() },
                    fill = retro.panelSoft,
                    textColor = retro.text,
                    modifier = Modifier.weight(1f),
                )
                ReaderChipButton(
                    text = stringResource(R.string.reader_lookup_sentence_reset),
                    onClick = { draft = sentence },
                    fill = retro.panelSoft,
                    textColor = retro.text,
                )
            }
        }
    }
}

@Composable
private fun VocabularyTabContent(
    state: ReaderLookupUiState.Result,
    model: ReaderLookupCardModel,
    hasSentence: Boolean,
) {
    val retro = LocalRetroStyle.current
    if (hasSentence) {
        Spacer(Modifier.height(8.dp))
    }
    val error = state.error
    if (error != null) {
        Spacer(Modifier.height(6.dp))
        Text(text = error, color = retro.warningInk, fontSize = 12.sp)
    }

    val progression = model.formProgression
    if (progression != null) {
        Spacer(Modifier.height(10.dp))
        LookupSectionLabel(stringResource(R.string.reader_lookup_form_progression))
        Spacer(Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val parts = progression.split("→").map { it.trim() }.filter { it.isNotEmpty() }
            parts.forEachIndexed { index, part ->
                if (index > 0) {
                    Text(text = "→", color = retro.panelAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                val isResult = index == parts.lastIndex
                Box(
                    modifier = Modifier
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                        .background(if (isResult) retro.accent else retro.panelInset)
                        .border(1.5.dp, retro.ink, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = part,
                        color = if (isResult) retro.titleInk else retro.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        val derivation = model.derivations
        if (derivation != null) {
            Spacer(Modifier.height(8.dp))
            LookupSectionLabel(stringResource(R.string.reader_lookup_derivations))
            Spacer(Modifier.height(4.dp))
            Text(
                text = derivation,
                color = retro.panelAccent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 18.sp,
            )
        }
    }

    if (model.senses.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        LookupSectionLabel(stringResource(R.string.reader_lookup_meanings))
        Spacer(Modifier.height(6.dp))
        model.senses.forEachIndexed { index, sense ->
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "${index + 1}.",
                    color = retro.textMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    if (sense.pos.isNotBlank()) {
                        Text(
                            text = sense.pos,
                            color = retro.textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Text(
                        text = sense.definition,
                        color = retro.text,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }

    if (model.characters.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        LookupSectionLabel(stringResource(R.string.reader_lookup_characters))
        Spacer(Modifier.height(6.dp))
        model.characters.forEach { ch ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier = Modifier
                        .width(42.dp)
                        .height(42.dp)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(9.dp))
                        .background(retro.soft(retro.titleTeal, light = 0.5f, dark = 0.3f))
                        .border(1.5.dp, retro.ink, androidx.compose.foundation.shape.RoundedCornerShape(9.dp))
                        .padding(2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = ch.literal,
                        color = retro.onSoft(retro.titleTeal),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    if (ch.meanings.isNotBlank()) {
                        Text(
                            text = ch.meanings,
                            color = retro.text,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    }
                    if (ch.readings.isNotBlank()) {
                        Text(
                            text = ch.readings,
                            color = retro.panelAccent,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                        )
                    }
                    if (ch.meta.isNotBlank()) {
                        Text(
                            text = ch.meta,
                            color = retro.textMuted,
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                        )
                    }
                }
            }
        }
    }

    if (model.grammarLines.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        LookupSectionLabel(stringResource(R.string.reader_lookup_grammar))
        Spacer(Modifier.height(6.dp))
        model.grammarLines.forEach { line ->
            LookupBulletLine(line)
            Spacer(Modifier.height(4.dp))
        }
    }

    if (model.conjugationLines.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        LookupSectionLabel(stringResource(R.string.reader_lookup_conjugation))
        Spacer(Modifier.height(6.dp))
        model.conjugationLines.forEach { line ->
            LookupBulletLine(line)
            Spacer(Modifier.height(4.dp))
        }
    }

    if (!model.hasEntry) {
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.reader_lookup_no_definition, model.word),
            color = retro.textMuted,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
    }
}

@Composable
private fun LookupStatusRow(
    wordStatus: KnowledgeStatus?,
    onSetStatus: (KnowledgeStatus) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReaderChipButton(
            text = stringResource(R.string.reader_status_known),
            onClick = { onSetStatus(KnowledgeStatus.KNOWN) },
            selected = wordStatus == KnowledgeStatus.KNOWN,
            modifier = Modifier.weight(1f),
        )
        ReaderChipButton(
            text = stringResource(R.string.reader_status_learning),
            onClick = { onSetStatus(KnowledgeStatus.LEARNING) },
            selected = wordStatus == KnowledgeStatus.LEARNING,
            modifier = Modifier.weight(1f),
        )
        if (wordStatus == KnowledgeStatus.REVIEWING) {
            ReaderChipButton(
                text = stringResource(R.string.reader_status_reviewing),
                onClick = { },
                selected = true,
                modifier = Modifier.weight(1f),
            )
        }
        ReaderChipButton(
            text = stringResource(R.string.reader_status_ignored),
            onClick = { onSetStatus(KnowledgeStatus.IGNORED) },
            selected = wordStatus == KnowledgeStatus.IGNORED,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun LookupSectionLabel(text: String) {
    val retro = LocalRetroStyle.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = retro.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(retro.divider),
        )
    }
}

@Composable
private fun LookupBulletLine(text: String) {
    val retro = LocalRetroStyle.current
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "-",
            color = retro.panelAccent,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(12.dp),
        )
        Text(
            text = text,
            color = retro.text,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Small animated determinate-looking bar for importing and lookup waits. */
@Composable
fun ReaderIndeterminateBar(modifier: Modifier = Modifier) {
    val retro = LocalRetroStyle.current
    val transition = rememberInfiniteTransition(label = "readerIndeterminate")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200),
            repeatMode = RepeatMode.Restart,
        ),
        label = "readerIndeterminatePhase",
    )
    Canvas(modifier = modifier) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(color = retro.panelInset, cornerRadius = radius)
        val seg = (size.width * 0.36f).coerceAtLeast(1f)
        val x = (size.width - seg) * phase
        drawRoundRect(
            color = retro.accent,
            topLeft = Offset(x, 0f),
            size = Size(seg, size.height),
            cornerRadius = radius,
        )
        drawRoundRect(
            color = retro.ink,
            style = Stroke(width = 1.5.dp.toPx()),
            cornerRadius = radius,
        )
    }
}
