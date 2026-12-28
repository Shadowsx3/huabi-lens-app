package com.huabi.lens.ui.retro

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.ui.RecordingsUiState
import kotlin.math.pow

/** What one row in the voice-service or device-voice group is for. */
enum class TtsVoiceRowKind { CHOICE, NAV, STATUS }

/**
 * One row of the retro Text-to-speech page: a selectable voice, a navigation
 * row that opens another page, or a status row (loading, empty, failure).
 * [onClick] is null for rows that are only information.
 */
data class TtsVoiceRow(
    val title: String,
    val subtitle: String? = null,
    val selected: Boolean = false,
    val kind: TtsVoiceRowKind = TtsVoiceRowKind.NAV,
    val loading: Boolean = false,
    val onClick: (() -> Unit)? = null,
)

/** Complete state of the retro Text-to-speech page, resolved in the Activity. */
data class TtsVoiceUiState(
    val title: String = "",
    val speedPosition: Float = 0f,
    val autoPlayWords: Boolean = false,
    val autoPlayOriginal: Boolean = false,
    val readSentenceOnTap: Boolean = true,
    val serviceHeader: String = "",
    val serviceRows: List<TtsVoiceRow> = emptyList(),
    val deviceHeader: String = "",
    val deviceRows: List<TtsVoiceRow> = emptyList(),
    val recordingsHeader: String = "",
    val recordings: RecordingsUiState = RecordingsUiState(),
)

/** Pure label helpers for the retro Text-to-speech voice page. */
object TtsVoiceUiLogic {

    /**
     * Short speech-rate label for a slider position in -1..1, which maps to
     * 0.5x..2x on the page's log-scale slider (2^position). Shown as the
     * current speed and read out as the slider's state, so TalkBack users
     * hear the same number sighted users see.
     */
    fun speedRateLabel(position: Float): String {
        if (!position.isFinite()) return "1x"
        val clamped = position.coerceIn(-1f, 1f)
        val rate = 2.0.pow(clamped.toDouble()).toFloat()
        val tenths = Math.round(rate * 10f).coerceAtLeast(1)
        val whole = tenths / 10
        val fraction = tenths % 10
        return if (fraction == 0) "${whole}x" else "$whole.${fraction}x"
    }
}

/**
 * Retro Text-to-speech voice page: speech speed with the same log-scale
 * slider and magnetic detents as the legacy screen, the two "Play
 * automatically" switches, the connected voice service's voices (or the row
 * that connects one), the device's voices (or the row that says the device has
 * no engine), and the Imported recordings group. Tapping a voice ticks it and
 * previews a sample; Save writes the choice for the page's language.
 */
@Composable
fun TtsVoiceScreen(
    state: TtsVoiceUiState,
    onBack: () -> Unit,
    onSave: () -> Unit,
    onSpeedChange: (Float) -> Unit,
    onSpeedChangeFinished: () -> Unit,
    onAutoPlayWordsChange: (Boolean) -> Unit,
    onAutoPlayOriginalChange: (Boolean) -> Unit,
    onReadSentenceOnTapChange: (Boolean) -> Unit = {},
    onLoadRecording: () -> Unit,
    onRemoveRecording: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroSupportScaffold(
        title = state.title,
        titleBarColor = retro.titleOrange,
        iconRes = R.drawable.ic_text_to_speech,
        onBack = onBack,
        bottomBar = {
            RetroSupportButton(
                text = stringResource(R.string.btn_save),
                onClick = onSave,
                primary = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            )
        },
    ) {
        RetroSupportNote(text = stringResource(R.string.ui_polish_tts_page_hint))
        RetroSupportWindow(
            title = stringResource(R.string.tts_speed_title),
            titleBarColor = retro.titleYellow,
            iconRes = R.drawable.ic_text_to_speech,
        ) {
            SpeedControl(
                position = state.speedPosition,
                onValueChange = onSpeedChange,
                onValueChangeFinished = onSpeedChangeFinished,
            )
        }

        RetroSupportWindow(
            title = stringResource(R.string.tts_auto_play_header),
            titleBarColor = retro.titleTeal,
            iconRes = R.drawable.ic_play,
        ) {
            Column(Modifier.fillMaxWidth()) {
                RetroSupportSwitchRow(
                    title = stringResource(R.string.tts_auto_play_words_title),
                    subtitle = stringResource(R.string.tts_auto_play_words_subtitle),
                    checked = state.autoPlayWords,
                    onCheckedChange = onAutoPlayWordsChange,
                )
                PixelRule(
                    color = retro.divider,
                    modifier = Modifier.padding(horizontal = 13.dp),
                )
                RetroSupportSwitchRow(
                    title = stringResource(R.string.tts_auto_play_original_title),
                    subtitle = stringResource(R.string.tts_auto_play_original_subtitle),
                    checked = state.autoPlayOriginal,
                    onCheckedChange = onAutoPlayOriginalChange,
                )
                PixelRule(
                    color = retro.divider,
                    modifier = Modifier.padding(horizontal = 13.dp),
                )
                RetroSupportSwitchRow(
                    title = stringResource(R.string.tts_read_sentence_on_tap_title),
                    subtitle = stringResource(R.string.tts_read_sentence_on_tap_subtitle),
                    checked = state.readSentenceOnTap,
                    onCheckedChange = onReadSentenceOnTapChange,
                )
            }
        }

        RetroSupportWindow(
            title = state.serviceHeader,
            titleBarColor = retro.titlePink,
            iconRes = R.drawable.ic_cloud,
        ) {
            RowGroup(rows = state.serviceRows)
        }

        RetroSupportWindow(
            title = state.deviceHeader,
            titleBarColor = retro.titleOrange,
            iconRes = R.drawable.ic_text_to_speech,
        ) {
            RowGroup(rows = state.deviceRows)
        }

        RetroSupportWindow(
            title = state.recordingsHeader,
            titleBarColor = retro.titleYellow,
            iconRes = R.drawable.ic_folder,
        ) {
            RecordingsGroup(
                state = state.recordings,
                onLoadRecording = onLoadRecording,
                onRemoveRecording = onRemoveRecording,
            )
        }
    }
}

@Composable
private fun SpeedControl(
    position: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val sliderDescription = stringResource(R.string.tts_speed_slider_description)
    val speedText = TtsVoiceUiLogic.speedRateLabel(position)
    val speedState = stringResource(R.string.ui_polish_tts_speed_state, speedText)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            Text(
                speedText,
                color = retro.panelAccent,
                fontSize = 13.sp,
                fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                lineHeight = RetroTypography.lineHeightSp(13f, 18f, thai).sp,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
        Slider(
            value = position.coerceIn(-1f, 1f),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = -1f..1f,
            colors = SliderDefaults.colors(
                thumbColor = retro.accent,
                activeTrackColor = retro.accent,
                inactiveTrackColor = retro.panelInset,
                activeTickColor = retro.titleInk,
                inactiveTickColor = retro.textHint,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .semantics {
                    contentDescription = sliderDescription
                    stateDescription = speedState
                },
        )
        Row(
            Modifier
                .fillMaxWidth()
                .clearAndSetSemantics {}
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                stringResource(R.string.ui_polish_tts_speed_slow),
                color = retro.textMuted,
                fontSize = 11.5.sp,
                fontWeight = RetroTypography.weight(FontWeight.Bold, thai),
                lineHeight = RetroTypography.lineHeightSp(11.5f, 16f, thai).sp,
            )
            repeat(3) {
                Text(
                    stringResource(R.string.tts_speed_detent_dot),
                    color = retro.textMuted,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = RetroTypography.lineHeightSp(11.5f, 16f, thai).sp,
                )
            }
            Text(
                stringResource(R.string.tts_speed_fast_label),
                color = retro.textMuted,
                fontSize = 11.5.sp,
                fontWeight = RetroTypography.weight(FontWeight.Bold, thai),
                lineHeight = RetroTypography.lineHeightSp(11.5f, 16f, thai).sp,
            )
        }
    }
}

@Composable
private fun RowGroup(rows: List<TtsVoiceRow>) {
    val retro = LocalRetroStyle.current
    Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { index, row ->
            if (index > 0) {
                PixelRule(
                    color = retro.divider,
                    modifier = Modifier.padding(horizontal = 13.dp),
                )
            }
            TtsVoiceRowItem(row)
        }
    }
}

@Composable
private fun TtsVoiceRowItem(row: TtsVoiceRow) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val retryLabel = stringResource(R.string.ui_polish_tts_retry_action)
    when (row.kind) {
        TtsVoiceRowKind.CHOICE -> {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .selectable(
                        selected = row.selected,
                        enabled = row.onClick != null,
                        role = Role.RadioButton,
                        onClick = { row.onClick?.invoke() },
                    )
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        row.title,
                        color = if (row.selected) retro.panelAccent else retro.text,
                        fontSize = 15.sp,
                        fontWeight = RetroTypography.weight(FontWeight.Bold, thai),
                        lineHeight = RetroTypography.lineHeightSp(15f, 19f, thai).sp,
                    )
                    if (!row.subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            row.subtitle,
                            color = retro.textMuted,
                            fontSize = 12.5.sp,
                            lineHeight = RetroTypography.lineHeightSp(12.5f, 17f, thai).sp,
                        )
                    }
                }
                if (row.selected) {
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(retro.accent)
                            .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_check),
                            contentDescription = null,
                            tint = onFillInk(retro.accent),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
        TtsVoiceRowKind.NAV -> {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable(
                        enabled = row.onClick != null,
                        role = Role.Button,
                        onClick = { row.onClick?.invoke() },
                    )
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        row.title,
                        color = retro.text,
                        fontSize = 15.sp,
                        fontWeight = RetroTypography.weight(FontWeight.Bold, thai),
                        lineHeight = RetroTypography.lineHeightSp(15f, 19f, thai).sp,
                    )
                    if (!row.subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            row.subtitle,
                            color = retro.textMuted,
                            fontSize = 12.5.sp,
                            lineHeight = RetroTypography.lineHeightSp(12.5f, 17f, thai).sp,
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                RetroSupportChevron()
            }
        }
        TtsVoiceRowKind.STATUS -> {
            val rowModifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .then(
                    if (row.onClick != null) {
                        Modifier
                            .clickable(
                                role = Role.Button,
                                onClickLabel = retryLabel,
                                onClick = { row.onClick.invoke() },
                            )
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    } else {
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    },
                )
            Row(
                rowModifier.padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (row.loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = retro.accent,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        row.title,
                        color = retro.text,
                        fontSize = 15.sp,
                        fontWeight = RetroTypography.weight(FontWeight.Bold, thai),
                        lineHeight = RetroTypography.lineHeightSp(15f, 19f, thai).sp,
                    )
                    if (!row.subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            row.subtitle,
                            color = retro.textMuted,
                            fontSize = 12.5.sp,
                            lineHeight = RetroTypography.lineHeightSp(12.5f, 17f, thai).sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordingsGroup(
    state: RecordingsUiState,
    onLoadRecording: () -> Unit,
    onRemoveRecording: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    if (!state.imported) {
        RetroSupportRow(
            title = stringResource(R.string.local_audio_load_title),
            subtitle = stringResource(R.string.local_audio_load_subtitle),
            iconRes = R.drawable.ic_folder,
            onClick = onLoadRecording,
            trailing = { RetroSupportChevron() },
        )
        return
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 6.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                state.fileName,
                color = retro.text,
                fontSize = 15.sp,
                fontWeight = RetroTypography.weight(FontWeight.Bold, thai),
                lineHeight = RetroTypography.lineHeightSp(15f, 19f, thai).sp,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                state.sizeText,
                color = retro.textMuted,
                fontSize = 12.5.sp,
                lineHeight = RetroTypography.lineHeightSp(12.5f, 17f, thai).sp,
            )
            if (!state.problem.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    state.problem,
                    color = retro.danger,
                    fontSize = 12.5.sp,
                    lineHeight = RetroTypography.lineHeightSp(12.5f, 17f, thai).sp,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        val removeLabel = stringResource(R.string.local_audio_remove)
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClick = onRemoveRecording),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_delete),
                contentDescription = removeLabel,
                tint = retro.danger,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
