package com.huabi.lens.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.review.ClozeSupport
import com.huabi.lens.review.ReviewCard
import com.huabi.lens.review.ReviewCardKind
import com.huabi.lens.review.ReviewDeck
import com.huabi.lens.review.ReviewDeckStore
import com.huabi.lens.review.ReviewDeckSummary
import com.huabi.lens.ui.retro.RetroDialogWindow
import com.huabi.lens.ui.retro.RetroInputField
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.onFillInk
import com.huabi.lens.ui.retro.panelAccent
import com.huabi.lens.ui.retro.LocalRetroStyle

/** Editable state of the add/edit card dialog (shared by basic and cloze cards). */
data class CardEditorState(
    val existing: ReviewCard? = null,
    val word: String = "",
    val reading: String = "",
    val gloss: String = "",
    val context: String = "",
    val clozeText: String = "",
    val kind: ReviewCardKind = ReviewCardKind.BASIC,
    val deckId: String = ReviewDeckStore.DEFAULT_DECK_ID,
    val tags: String = "",
    val error: String? = null,
    val ankiAvailable: Boolean = false,
)

/** Comfortable 48dp-high selectable chip used for deck, kind and filter choices in the studio. */
@Composable
fun StudioChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(10.dp)
    val fill = if (selected) retro.titleYellow else retro.panelSoft
    val ink = onFillInk(fill)
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(fill)
            .border(2.dp, retro.ink, shape)
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = ink,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Inline undo strip shown after a delete; the action button stays at least 48dp tall. */
@Composable
fun UndoBanner(
    message: String,
    undoLabel: String,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panelSoft)
            .border(2.dp, retro.ink, shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = message,
            color = retro.text,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f),
        )
        RetroSupportButton(
            text = undoLabel,
            onClick = onUndo,
            fill = retro.titleYellow,
            textColor = retro.titleInk,
            modifier = Modifier.heightIn(min = 44.dp),
        )
    }
}

/**
 * Renders a plain-text cloze sentence. Before reveal, the active deletion is
 * shown as a styled blank (with its hint, if any) while other deletions show
 * their answer, matching one-card-per-cloze-number behaviour. After reveal,
 * the active answer is highlighted and underlined.
 */
@Composable
fun ClozeSentence(
    text: String,
    revealed: Boolean,
    fontSize: Int,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Start,
) {
    val retro = LocalRetroStyle.current
    val annotated = remember(text, revealed, retro.panelAccent) {
        val parts = ClozeSupport.parse(text)
        val active = ClozeSupport.activeIndex(text)
        buildAnnotatedString {
            for (part in parts) {
                if (!part.deletion) {
                    append(part.text)
                } else if (!revealed) {
                    if (part.index == active) {
                        val hidden = if (part.hint.isBlank()) {
                            ClozeSupport.BLANK
                        } else {
                            "${ClozeSupport.BLANK} (${part.hint})"
                        }
                        withStyle(SpanStyle(fontWeight = FontWeight.Black, color = retro.panelAccent)) {
                            append(hidden)
                        }
                    } else {
                        append(part.text)
                    }
                } else {
                    if (part.index == active) {
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.Black,
                                color = retro.panelAccent,
                                textDecoration = TextDecoration.Underline,
                            ),
                        ) {
                            append(part.text)
                        }
                    } else {
                        append(part.text)
                    }
                }
            }
        }
    }
    Text(
        text = annotated,
        color = retro.text,
        fontSize = fontSize.sp,
        fontWeight = FontWeight.Bold,
        lineHeight = (fontSize + 7).sp,
        textAlign = textAlign,
        modifier = modifier,
    )
}

/** Small dialog with one name field, used for creating and renaming decks. */
@Composable
fun DeckNameDialog(
    title: String,
    initialName: String,
    error: String?,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    var value by remember { mutableStateOf(initialName) }
    RetroDialogWindow(
        title = title,
        onDismiss = onDismiss,
        titleBarColor = retro.titleTeal,
        footer = {
            RetroSupportButton(
                text = stringResource(R.string.review_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            RetroSupportButton(
                text = confirmLabel,
                onClick = { onConfirm(value) },
                primary = true,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        RetroInputField(
            value = value,
            onValueChange = { value = it },
            placeholder = stringResource(R.string.deck_studio_deck_name_placeholder),
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Done,
            onImeAction = { onConfirm(value) },
            modifier = Modifier.fillMaxWidth(),
        )
        val message = error
        if (message != null) {
            Text(
                text = message,
                color = retro.titleBerry,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 16.sp,
            )
        }
    }
}

/** Dialog that lists every deck of the language so selected cards can be moved into one of them. */
@Composable
fun MoveCardsDialog(
    count: Int,
    decks: List<ReviewDeckSummary>,
    deckLabel: (ReviewDeck) -> String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroDialogWindow(
        title = stringResource(R.string.deck_studio_move_title),
        onDismiss = onDismiss,
        titleBarColor = retro.titleOrange,
        footer = {
            RetroSupportButton(
                text = stringResource(R.string.review_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Text(
            text = stringResource(R.string.deck_studio_move_message, count),
            color = retro.textMuted,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            decks.forEach { summary ->
                val name = deckLabel(summary.deck)
                RetroSupportButton(
                    text = "$name (${summary.counts.total})",
                    onClick = { onPick(summary.deck.id) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Dialog that adds one or more comma-separated tags to the selected cards. */
@Composable
fun AddTagDialog(
    count: Int,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val ctx = LocalContext.current
    var tag by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    RetroDialogWindow(
        title = stringResource(R.string.deck_studio_tag_title),
        onDismiss = onDismiss,
        titleBarColor = retro.titleOrange,
        footer = {
            RetroSupportButton(
                text = stringResource(R.string.review_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            RetroSupportButton(
                text = stringResource(R.string.deck_studio_tag_confirm),
                onClick = {
                    if (ReviewDeckStore.splitTags(tag).isEmpty()) {
                        error = ctx.getString(R.string.deck_studio_tag_empty)
                    } else {
                        onConfirm(tag)
                    }
                },
                primary = true,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Text(
            text = stringResource(R.string.deck_studio_selected_count, count),
            color = retro.textMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
        RetroInputField(
            value = tag,
            onValueChange = {
                tag = it
                error = null
            },
            placeholder = stringResource(R.string.deck_studio_tag_placeholder),
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Done,
            onImeAction = {
                if (ReviewDeckStore.splitTags(tag).isNotEmpty()) onConfirm(tag)
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(R.string.deck_studio_tag_hint),
            color = retro.textMuted,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
        )
        val message = error
        if (message != null) {
            Text(
                text = message,
                color = retro.titleBerry,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 16.sp,
            )
        }
    }
}

/**
 * Add/edit card dialog with a Basic/Cloze type switch, deck picker, tags and
 * a cloze editor: sentence field, target-word wrapper (auto-creates
 * `{{c1::word}}` / `{{c1::word::hint}}`), live front/back preview and error
 * messages. Every interactive control is at least 48dp tall.
 */
@Composable
fun CardEditDialog(
    state: CardEditorState,
    decks: List<ReviewDeck>,
    deckLabel: (ReviewDeck) -> String,
    onWordChange: (String) -> Unit,
    onReadingChange: (String) -> Unit,
    onGlossChange: (String) -> Unit,
    onContextChange: (String) -> Unit,
    onKindChange: (ReviewCardKind) -> Unit,
    onClozeChange: (String) -> Unit,
    onDeckChange: (String) -> Unit,
    onTagsChange: (String) -> Unit,
    onSave: () -> Unit,
    onToggleSuspend: () -> Unit,
    onRemove: () -> Unit,
    onSendAnki: () -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val ctx = LocalContext.current
    val existing = state.existing
    val isNew = existing == null
    val isCloze = state.kind == ReviewCardKind.CLOZE
    val editorKey = existing?.id ?: "new"
    var target by remember(editorKey) { mutableStateOf("") }
    var hint by remember(editorKey) { mutableStateOf("") }
    var helperError by remember(editorKey) { mutableStateOf<String?>(null) }

    RetroDialogWindow(
        title = stringResource(
            when {
                isNew && isCloze -> R.string.deck_studio_new_cloze_title
                isNew -> R.string.study_polish_add_card_title
                else -> R.string.review_card_edit_title
            },
        ),
        onDismiss = onDismiss,
        titleBarColor = retro.titleYellow,
        footer = {
            RetroSupportButton(
                text = stringResource(R.string.review_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            RetroSupportButton(
                text = stringResource(R.string.review_save),
                onClick = onSave,
                primary = true,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!isNew) {
                Text(
                    text = stringResource(R.string.deck_studio_edit_hint),
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StudioChip(
                    label = stringResource(R.string.deck_studio_kind_basic),
                    selected = !isCloze,
                    onClick = {
                        helperError = null
                        onKindChange(ReviewCardKind.BASIC)
                    },
                    modifier = Modifier.weight(1f),
                )
                StudioChip(
                    label = stringResource(R.string.deck_studio_kind_cloze),
                    selected = isCloze,
                    onClick = {
                        helperError = null
                        onKindChange(ReviewCardKind.CLOZE)
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            RetroInputField(
                value = state.word,
                onValueChange = onWordChange,
                placeholder = stringResource(
                    if (isCloze) R.string.deck_studio_cloze_answer_placeholder else R.string.study_polish_word_placeholder,
                ),
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Next,
                onImeAction = null,
                modifier = Modifier.fillMaxWidth(),
            )
            RetroInputField(
                value = state.reading,
                onValueChange = onReadingChange,
                placeholder = stringResource(R.string.study_polish_reading_placeholder),
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Next,
                onImeAction = null,
                modifier = Modifier.fillMaxWidth(),
            )
            if (isCloze) {
                Text(
                    text = stringResource(R.string.deck_studio_cloze_section),
                    color = retro.textMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
                RetroInputField(
                    value = state.clozeText,
                    onValueChange = {
                        helperError = null
                        onClozeChange(it)
                    },
                    placeholder = stringResource(R.string.deck_studio_cloze_text_placeholder),
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Default,
                    singleLine = false,
                    onImeAction = null,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.deck_studio_cloze_help),
                    color = retro.textMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
                RetroInputField(
                    value = target,
                    onValueChange = {
                        target = it
                        helperError = null
                    },
                    placeholder = stringResource(R.string.deck_studio_cloze_target_placeholder),
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next,
                    onImeAction = null,
                    modifier = Modifier.fillMaxWidth(),
                )
                RetroInputField(
                    value = hint,
                    onValueChange = { hint = it },
                    placeholder = stringResource(R.string.deck_studio_cloze_hint_placeholder),
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Done,
                    onImeAction = null,
                    modifier = Modifier.fillMaxWidth(),
                )
                RetroSupportButton(
                    text = stringResource(R.string.deck_studio_wrap_target),
                    onClick = {
                        val wrapped = ClozeSupport.wrapTarget(state.clozeText, target, hint)
                        if (wrapped == null) {
                            helperError = ctx.getString(R.string.deck_studio_target_not_found)
                        } else {
                            onClozeChange(wrapped)
                            if (state.word.isBlank()) onWordChange(target.trim())
                            target = ""
                            hint = ""
                            helperError = null
                        }
                    },
                    enabled = target.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (ClozeSupport.hasCloze(state.clozeText)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ClozePreviewBox(
                            label = stringResource(R.string.deck_studio_preview_front),
                            text = state.clozeText,
                            revealed = false,
                            modifier = Modifier.weight(1f),
                        )
                        ClozePreviewBox(
                            label = stringResource(R.string.deck_studio_preview_back),
                            text = state.clozeText,
                            revealed = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.deck_studio_preview_empty),
                        color = retro.textHint,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                }
            }
            RetroInputField(
                value = state.gloss,
                onValueChange = onGlossChange,
                placeholder = stringResource(R.string.deck_studio_meaning_placeholder),
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Next,
                onImeAction = null,
                modifier = Modifier.fillMaxWidth(),
            )
            RetroInputField(
                value = state.context,
                onValueChange = onContextChange,
                placeholder = stringResource(
                    if (isCloze) R.string.deck_studio_cloze_note_placeholder else R.string.deck_studio_context_placeholder,
                ),
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Default,
                singleLine = false,
                onImeAction = null,
                modifier = Modifier.fillMaxWidth(),
            )
            RetroInputField(
                value = state.tags,
                onValueChange = onTagsChange,
                placeholder = stringResource(R.string.deck_studio_tags_placeholder),
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Done,
                onImeAction = null,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = stringResource(R.string.deck_studio_deck_label),
                color = retro.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                decks.forEach { deck ->
                    StudioChip(
                        label = deckLabel(deck),
                        selected = deck.id == state.deckId,
                        onClick = { onDeckChange(deck.id) },
                    )
                }
            }
            val shownError = state.error ?: helperError
            if (shownError != null) {
                Text(
                    text = shownError,
                    color = retro.titleBerry,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 16.sp,
                )
            }
            if (!isNew && existing != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RetroSupportButton(
                        text = stringResource(
                            if (existing.suspended) R.string.deck_studio_resume else R.string.deck_studio_suspend,
                        ),
                        onClick = onToggleSuspend,
                        modifier = Modifier.weight(1f),
                    )
                    RetroSupportButton(
                        text = stringResource(R.string.deck_studio_remove),
                        onClick = onRemove,
                        fill = retro.titleBerry,
                        textColor = retro.titleInk,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (state.ankiAvailable && !isCloze) {
                    RetroSupportButton(
                        text = stringResource(R.string.deck_studio_send_anki),
                        onClick = onSendAnki,
                        fill = retro.titleTeal,
                        textColor = retro.titleInk,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ClozePreviewBox(
    label: String,
    text: String,
    revealed: Boolean,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            color = retro.textMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.6.sp,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(retro.panelInset)
                .border(1.5.dp, retro.ink, shape)
                .padding(horizontal = 9.dp, vertical = 8.dp),
        ) {
            ClozeSentence(
                text = text,
                revealed = revealed,
                fontSize = 15,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
