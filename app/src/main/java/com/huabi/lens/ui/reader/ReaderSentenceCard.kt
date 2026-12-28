package com.huabi.lens.ui.reader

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.ui.retro.LocalRetroStyle

/** UI state for the tap-hold sentence translation card. */
sealed interface ReaderSentenceUiState {
    data class Loading(val source: String) : ReaderSentenceUiState
    data class Done(val source: String, val translation: String) : ReaderSentenceUiState
    data class Notice(val source: String, val message: String) : ReaderSentenceUiState
}

/**
 * Small bottom card for a long-pressed sentence: source sentence, then a
 * loading bar, translation, or a short notice when translation is not wired.
 */
@Composable
fun ReaderSentenceCard(
    state: ReaderSentenceUiState,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onSaveAudio: (() -> Unit)? = null,
) {
    val retro = LocalRetroStyle.current
    ReaderWindow(
        titleBarColor = retro.titleBerry,
        modifier = modifier,
        titleBar = {
            Text(
                text = stringResource(R.string.reader_sentence_title),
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            val source = when (state) {
                is ReaderSentenceUiState.Loading -> state.source
                is ReaderSentenceUiState.Done -> state.source
                is ReaderSentenceUiState.Notice -> state.source
            }
            Text(
                text = source,
                color = retro.textMuted,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                fontStyle = FontStyle.Italic,
            )
            if (onSaveAudio != null) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ReaderChipButton(
                        text = stringResource(R.string.media_reader_save_audio_short),
                        onClick = onSaveAudio,
                        fill = retro.panelSoft,
                        textColor = retro.text,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            when (state) {
                is ReaderSentenceUiState.Loading -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ReaderIndeterminateBar(
                            modifier = Modifier
                                .width(52.dp)
                                .height(8.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.reader_sentence_loading),
                            color = retro.text,
                            fontSize = 13.sp,
                        )
                    }
                }
                is ReaderSentenceUiState.Done -> {
                    Text(
                        text = state.translation,
                        color = retro.text,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                is ReaderSentenceUiState.Notice -> {
                    Text(
                        text = state.message,
                        color = retro.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                }
            }
        }
    }
}
