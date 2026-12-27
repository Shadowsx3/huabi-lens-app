package com.huabi.lens.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroDialogWindow
import com.huabi.lens.ui.retro.RetroInputField
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.panelAccent

/**
 * Shared sentence editor used by the emulator readout, Reader lookup cards
 * and capture/result surfaces. It keeps the same features everywhere:
 * editable text, one-tap suggested additions from nearby detected lines,
 * optional full-context replacement, reset, validation and Apply.
 */
@Composable
fun SharedSentenceEditDialog(
    sentence: String,
    languageCode: String,
    context: String? = null,
    suggestForDraft: (String) -> List<SentenceEditSuggestion> = { draft ->
        SentenceEditSuggestions.fromContext(sentence, context, languageCode, draft = draft)
    },
    onDismiss: () -> Unit,
    onApply: (String) -> Unit,
) {
    val retro = LocalRetroStyle.current
    var draft by remember(sentence) { mutableStateOf(sentence) }
    var error by remember(sentence) { mutableStateOf(false) }
    val hasContext = !context.isNullOrBlank() && context.trim() != sentence.trim()
    val suggestions = suggestForDraft(draft)
    val previewScroll = rememberScrollState()

    RetroDialogWindow(
        title = stringResource(R.string.gba_sentence_edit_title),
        onDismiss = onDismiss,
        titleBarColor = retro.titleOrange,
        iconRes = R.drawable.ic_edit,
        footer = {
            RetroSupportButton(
                text = stringResource(R.string.reader_lookup_sentence_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            RetroSupportButton(
                text = stringResource(R.string.gba_sentence_edit_apply),
                onClick = {
                    val clean = draft.trim()
                    if (clean.isEmpty()) {
                        error = true
                    } else {
                        onApply(clean)
                    }
                },
                enabled = draft.isNotBlank(),
                primary = true,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (error) {
                Text(
                    text = stringResource(R.string.gba_sentence_edit_error_empty),
                    color = retro.danger,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
            Text(
                text = stringResource(R.string.gba_sentence_edit_hint),
                color = retro.textMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            RetroInputField(
                value = draft,
                onValueChange = {
                    draft = it
                    error = false
                },
                placeholder = stringResource(R.string.gba_sentence_edit_placeholder),
                singleLine = false,
                modifier = Modifier.fillMaxWidth(),
            )
            if (suggestions.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.gba_sentence_suggestions),
                    color = retro.textMuted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                )
                Text(
                    text = stringResource(R.string.gba_sentence_suggestions_hint),
                    color = retro.textMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
                suggestions.forEach { suggestion ->
                    val shape = RoundedCornerShape(10.dp)
                    val label = stringResource(
                        if (suggestion.placement == SentenceSuggestionPlacement.BEFORE) {
                            R.string.gba_sentence_suggestion_before
                        } else {
                            R.string.gba_sentence_suggestion_after
                        },
                    )
                    val preview = suggestionPreview(suggestion.text)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(shape)
                            .background(retro.panelSoft)
                            .border(1.5.dp, retro.ink, shape)
                            .clickable(role = Role.Button, onClickLabel = label) {
                                draft = SentenceEditSuggestions.applyDraft(
                                    draft, suggestion, languageCode,
                                )
                                error = false
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = label,
                                color = retro.text,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                            if (suggestion.likelyContinuation) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.gba_sentence_suggestion_likely),
                                    color = retro.panelAccent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Text(
                            text = preview,
                            color = retro.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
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
                        .verticalScroll(previewScroll),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RetroSupportButton(
                        text = stringResource(R.string.reader_lookup_sentence_use_context),
                        onClick = {
                            draft = context.orEmpty().trim()
                            error = false
                        },
                        modifier = Modifier.weight(1f),
                    )
                    RetroSupportButton(
                        text = stringResource(R.string.gba_sentence_edit_reset),
                        onClick = {
                            draft = sentence
                            error = false
                        },
                        enabled = draft != sentence,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                RetroSupportButton(
                    text = stringResource(R.string.gba_sentence_edit_reset),
                    onClick = {
                        draft = sentence
                        error = false
                    },
                    enabled = draft != sentence,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private const val SUGGESTION_PREVIEW_MAX_CODE_POINTS = 60
private val SUGGESTION_WHITESPACE = Regex("\\s+")

/**
 * Single-line, code-point-safe preview for a suggestion row. The row itself
 * also ellipsizes at two lines, so this only guards against very long OCR
 * fragments and never splits a surrogate pair.
 */
internal fun suggestionPreview(
    text: String,
    maxCodePoints: Int = SUGGESTION_PREVIEW_MAX_CODE_POINTS,
): String {
    val clean = text.trim().replace(SUGGESTION_WHITESPACE, " ")
    if (maxCodePoints <= 0) return "\u2026"
    var index = 0
    var seen = 0
    while (index < clean.length && seen < maxCodePoints) {
        val high = clean[index]
        index += if (high.isHighSurrogate() && index + 1 < clean.length &&
            clean[index + 1].isLowSurrogate()
        ) {
            2
        } else {
            1
        }
        seen++
    }
    if (index >= clean.length) return clean
    return clean.substring(0, index).trimEnd() + "\u2026"
}
