package com.huabi.lens.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.huabi.lens.R
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.ReaderStudyText
import com.huabi.lens.ui.retro.LocalRetroStyle

/** Word-state label used in the lookup card, legend and vocabulary sheet. */
@Composable
fun readerStatusLabel(status: KnowledgeStatus): String = when (status) {
    KnowledgeStatus.NEW -> stringResource(R.string.reader_status_new)
    KnowledgeStatus.LEARNING -> stringResource(R.string.reader_status_learning)
    KnowledgeStatus.REVIEWING -> stringResource(R.string.reader_status_reviewing)
    KnowledgeStatus.KNOWN -> stringResource(R.string.reader_status_known)
    KnowledgeStatus.IGNORED -> stringResource(R.string.reader_status_ignored)
}

/** Tint colour for a word state, blended transparently over any paper theme. */
fun readerStatusColor(status: KnowledgeStatus): Color = when (status) {
    KnowledgeStatus.KNOWN -> Color(0xFF2E9E6B)
    KnowledgeStatus.LEARNING, KnowledgeStatus.REVIEWING -> Color(0xFFE8A23A)
    KnowledgeStatus.IGNORED -> Color(0xFF8A8494)
    KnowledgeStatus.NEW -> Color.Transparent
}

/** Readable text tint for a highlighted word-state span. */
fun readerStateTextColor(kind: ReaderStudyText.HighlightKind): Color = when (kind) {
    ReaderStudyText.HighlightKind.KNOWN -> Color(0xFF1F8A5B)
    ReaderStudyText.HighlightKind.LEARNING -> Color(0xFFC47A12)
    ReaderStudyText.HighlightKind.IGNORED -> Color(0xFF7A7484)
}

/**
 * Page vocabulary sheet built from [ReaderStudyText.pageVocabulary]:
 * word, reading, state pill and occurrence count. Tapping a row looks the
 * word up in the existing lookup card.
 */
@Composable
fun ReaderVocabularyDialog(
    vocab: List<ReaderStudyText.PageVocab>,
    onWordClick: (ReaderStudyText.PageVocab) -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    Dialog(onDismissRequest = onDismiss) {
        ReaderWindow(
            titleBarColor = retro.titlePink,
            modifier = Modifier.fillMaxWidth(),
            titleBar = {
                Text(
                    text = stringResource(R.string.reader_page_words),
                    color = retro.titleInk,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                ReaderChipButton(
                    text = stringResource(R.string.reader_lookup_close),
                    onClick = onDismiss,
                    fill = retro.panel,
                    textColor = retro.titleInk,
                )
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LegendDot(KnowledgeStatus.KNOWN)
                    LegendDot(KnowledgeStatus.LEARNING)
                    LegendDot(KnowledgeStatus.IGNORED)
                }
                if (vocab.isEmpty()) {
                    Text(
                        text = stringResource(R.string.reader_words_empty),
                        color = retro.textMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(items = vocab, key = { it.word }) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onWordClick(item) }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.word,
                                        color = retro.text,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (item.reading.isNotBlank()) {
                                        Text(
                                            text = item.reading,
                                            color = retro.textMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                if (item.count > 1) {
                                    Text(
                                        text = stringResource(R.string.reader_word_count, item.count),
                                        color = retro.textMuted,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 6.dp),
                                    )
                                }
                                StatePill(item.status)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StatePill(status: KnowledgeStatus) {
    val retro = LocalRetroStyle.current
    val tint = readerStatusColor(status)
    val background = if (status == KnowledgeStatus.NEW) retro.panelInset else tint.copy(alpha = 0.22f)
    val textColor = if (status == KnowledgeStatus.NEW) retro.textMuted else retro.text
    ReaderPill(
        text = readerStatusLabel(status),
        fill = background,
        textColor = textColor,
    )
}

@Composable
private fun LegendDot(status: KnowledgeStatus) {
    val retro = LocalRetroStyle.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(readerStatusColor(status).copy(alpha = 0.65f)),
        )
        Text(
            text = readerStatusLabel(status),
            color = retro.textMuted,
            fontSize = 10.sp,
        )
    }
}
