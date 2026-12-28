package com.huabi.lens.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.panelAccent

/** One line shown in the first-run reading tips card. */
enum class ReaderTip {
    TAP_WORD,
    LONG_PRESS_SENTENCE,
    TAP_GAP_FOR_CONTROLS,
    DISPLAY_SETTINGS,
    DISPLAY_SETTINGS_READINGS,
    LOOK_UP_ON_PAGE,
    TAP_RECOGNIZED_WORD,
    TAP_PAGE_FOR_CONTROLS,
    DISPLAY_SETTINGS_OCR,
}

/**
 * Chooses the first-run reading tips for a book kind and its current settings.
 * Pure so the selection is unit tested on the JVM; the Compose card below
 * resolves each tip through string resources in the current app language.
 */
object ReaderTips {
    fun tipsFor(
        kind: ReaderContentKind,
        readingHintsSupported: Boolean,
        ocrTextLayerEnabled: Boolean,
    ): List<ReaderTip> = when (kind) {
        ReaderContentKind.TEXT -> {
            val tips = ArrayList<ReaderTip>(4)
            tips.add(ReaderTip.TAP_WORD)
            tips.add(ReaderTip.LONG_PRESS_SENTENCE)
            tips.add(ReaderTip.TAP_GAP_FOR_CONTROLS)
            tips.add(
                if (readingHintsSupported) {
                    ReaderTip.DISPLAY_SETTINGS_READINGS
                } else {
                    ReaderTip.DISPLAY_SETTINGS
                },
            )
            tips
        }
        ReaderContentKind.IMAGE -> {
            val tips = ArrayList<ReaderTip>(3)
            if (ocrTextLayerEnabled) {
                tips.add(ReaderTip.TAP_RECOGNIZED_WORD)
            } else {
                tips.add(ReaderTip.LOOK_UP_ON_PAGE)
            }
            tips.add(ReaderTip.TAP_PAGE_FOR_CONTROLS)
            tips.add(
                if (ocrTextLayerEnabled) {
                    ReaderTip.DISPLAY_SETTINGS
                } else {
                    ReaderTip.DISPLAY_SETTINGS_OCR
                },
            )
            tips
        }
    }

    @Composable
    fun textFor(tip: ReaderTip): String = stringResource(
        when (tip) {
            ReaderTip.TAP_WORD -> R.string.reader_tips_tap_word
            ReaderTip.LONG_PRESS_SENTENCE -> R.string.reader_tips_long_press
            ReaderTip.TAP_GAP_FOR_CONTROLS -> R.string.reader_tips_tap_gap
            ReaderTip.DISPLAY_SETTINGS -> R.string.reader_tips_display
            ReaderTip.DISPLAY_SETTINGS_READINGS -> R.string.reader_tips_display_readings
            ReaderTip.LOOK_UP_ON_PAGE -> R.string.reader_tips_lookup_page
            ReaderTip.TAP_RECOGNIZED_WORD -> R.string.reader_tips_tap_recognized
            ReaderTip.TAP_PAGE_FOR_CONTROLS -> R.string.reader_tips_tap_page
            ReaderTip.DISPLAY_SETTINGS_OCR -> R.string.reader_tips_display_ocr
        },
    )
}

/**
 * First-run coach card over the reader. A scrim catches taps behind it; the
 * card itself is scrollable on short landscape viewports and always closes
 * with Got it, the header Close button, a scrim tap or system Back.
 */
@Composable
fun ReaderTipsCard(
    tips: List<ReaderTip>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(retro.ink.copy(alpha = 0.55f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { },
                )
                .clip(RoundedCornerShape(16.dp))
                .background(retro.panel)
                .border(2.dp, retro.ink, RoundedCornerShape(16.dp)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(retro.titleTeal)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.reader_tips_title),
                    color = retro.titleInk,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                ReaderChipButton(
                    text = stringResource(R.string.reader_lookup_close),
                    onClick = onDismiss,
                    fill = retro.panel,
                    textColor = retro.text,
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text(
                    text = stringResource(R.string.reader_tips_intro),
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(10.dp))
                tips.forEach { tip ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = "•",
                            color = retro.panelAccent,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.width(16.dp),
                        )
                        Text(
                            text = ReaderTips.textFor(tip),
                            color = retro.text,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
                ) {
                    ReaderChipButton(
                        text = stringResource(R.string.reader_tips_dismiss),
                        onClick = onDismiss,
                        fill = retro.accent,
                        textColor = com.huabi.lens.ui.retro.onFillInk(retro.accent),
                    )
                }
            }
        }
    }
}
