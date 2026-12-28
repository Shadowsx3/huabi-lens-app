package com.huabi.lens.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.ui.retro.LocalRetroStyle

/**
 * Compact header audio control: Play/Pause/Resume, Stop, speed cycle,
 * Sentence/Full mode toggle (text books), sentence-mode toggle and page
 * vocabulary. Horizontally scrollable so nothing clips at large font scales.
 */
@Composable
fun ReaderAudioRow(
    status: ReaderTtsStatus,
    speedLabel: String,
    fullMode: Boolean,
    isTextBook: Boolean,
    sentenceMode: Boolean,
    translating: Boolean,
    translationVisible: Boolean,
    canTranslate: Boolean,
    onPlayPause: () -> Unit,
    onStop: () -> Unit,
    onCycleSpeed: () -> Unit,
    onToggleAudioMode: () -> Unit,
    onToggleSentenceMode: () -> Unit,
    onOpenWords: () -> Unit,
    onTranslate: () -> Unit,
    onToggleTranslationVisible: () -> Unit,
    canSaveSentenceAudio: Boolean = false,
    savingAudio: Boolean = false,
    onSaveSentenceAudio: (() -> Unit)? = null,
) {
    val retro = LocalRetroStyle.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val playLabel = when (status) {
            ReaderTtsStatus.PLAYING -> stringResource(R.string.reader_audio_pause)
            ReaderTtsStatus.PAUSED -> stringResource(R.string.reader_audio_resume)
            ReaderTtsStatus.IDLE -> stringResource(R.string.reader_audio_play)
        }
        ReaderChipButton(
            text = playLabel,
            onClick = onPlayPause,
            fill = retro.accent,
            textColor = com.huabi.lens.ui.retro.onFillInk(retro.accent),
        )
        ReaderChipButton(
            text = stringResource(R.string.reader_audio_stop),
            onClick = onStop,
            enabled = status != ReaderTtsStatus.IDLE,
            fill = retro.panel,
            textColor = retro.text,
        )
        ReaderChipButton(
            text = stringResource(R.string.reader_audio_speed, speedLabel),
            onClick = onCycleSpeed,
            fill = retro.panel,
            textColor = retro.text,
        )
        if (isTextBook) {
            ReaderChipButton(
                text = if (fullMode) {
                    stringResource(R.string.reader_audio_full)
                } else {
                    stringResource(R.string.reader_audio_sentence)
                },
                onClick = onToggleAudioMode,
                selected = !fullMode,
                fill = if (!fullMode) retro.accent else retro.panel,
                textColor = if (!fullMode) com.huabi.lens.ui.retro.onFillInk(retro.accent) else retro.text,
            )
            ReaderChipButton(
                text = stringResource(R.string.reader_sentence_mode),
                onClick = onToggleSentenceMode,
                selected = sentenceMode,
                fill = if (sentenceMode) retro.accent else retro.panel,
                textColor = if (sentenceMode) com.huabi.lens.ui.retro.onFillInk(retro.accent) else retro.text,
            )
            ReaderChipButton(
                text = stringResource(R.string.reader_words),
                onClick = onOpenWords,
                fill = retro.panel,
                textColor = retro.text,
            )
        }
        if (isTextBook && sentenceMode) {
            ReaderChipButton(
                text = if (translating) {
                    stringResource(R.string.reader_translating)
                } else {
                    stringResource(R.string.reader_translate)
                },
                onClick = onTranslate,
                enabled = canTranslate && !translating,
                fill = retro.panel,
                textColor = retro.text,
            )
            ReaderChipButton(
                text = if (translationVisible) {
                    stringResource(R.string.reader_translation_hide)
                } else {
                    stringResource(R.string.reader_translation_show)
                },
                onClick = onToggleTranslationVisible,
                selected = translationVisible,
                fill = if (translationVisible) retro.accent else retro.panel,
                textColor = if (translationVisible) com.huabi.lens.ui.retro.onFillInk(retro.accent) else retro.text,
            )
        }
        if (isTextBook && onSaveSentenceAudio != null) {
            ReaderChipButton(
                text = stringResource(R.string.media_reader_save_audio_short),
                onClick = onSaveSentenceAudio,
                enabled = canSaveSentenceAudio && !savingAudio,
                fill = retro.panel,
                textColor = retro.text,
            )
        }
    }
}

/** Prev/Next sentence navigation and sentence progress (text books). */
@Composable
fun ReaderSentenceBar(
    sentenceNumber: Int,
    sentenceCount: Int,
    canPrev: Boolean,
    canNext: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.reader_sentence_progress, sentenceNumber, sentenceCount),
            color = retro.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        ReaderChipButton(
            text = stringResource(R.string.reader_sentence_prev),
            onClick = onPrev,
            enabled = canPrev,
            fill = retro.panelSoft,
            textColor = retro.text,
        )
        ReaderChipButton(
            text = stringResource(R.string.reader_sentence_next),
            onClick = onNext,
            enabled = canNext,
            fill = retro.panelSoft,
            textColor = retro.text,
        )
    }
}

/** Small coloured legend swatch used in the settings panel. */
@Composable
fun ReaderStateLegend(colors: List<Pair<String, Color>>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val retro = LocalRetroStyle.current
        colors.forEach { (label, color) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier
                        .padding(2.dp)
                        .then(
                            Modifier
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
                                .background(color.copy(alpha = 0.35f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ),
                ) {
                    Text(text = label, color = retro.text, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
