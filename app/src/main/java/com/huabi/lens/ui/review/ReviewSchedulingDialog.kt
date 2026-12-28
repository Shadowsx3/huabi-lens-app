package com.huabi.lens.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.review.ReviewSchedulingSettings
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroDialogWindow
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroSupportSwitchRow

/** Desired-retention choices offered in the scheduling dialog (percent). */
val REVIEW_RETENTION_CHOICES: List<Int> = listOf(80, 85, 90, 95)

/**
 * Full scheduling settings for the Review deck: FSRS-7 on/off, target recall,
 * interval fuzz, grade-button interval hints, and personalized weight fitting
 * from the native Rust optimizer.
 */
@Composable
fun ReviewSchedulingDialog(
    settings: ReviewSchedulingSettings,
    reviews: Int,
    cardCount: Int,
    hasCustomWeights: Boolean,
    optimizing: Boolean,
    message: String?,
    onToggleFsrs: (Boolean) -> Unit,
    onRetentionChange: (Int) -> Unit,
    onToggleFuzz: (Boolean) -> Unit,
    onToggleShowIntervals: (Boolean) -> Unit,
    onOptimize: () -> Unit,
    onResetWeights: () -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val retentionPercent = kotlin.math.round(settings.desiredRetention * 100.0).toInt().coerceIn(70, 97)
    RetroDialogWindow(
        title = stringResource(R.string.review_fsrs_title),
        onDismiss = onDismiss,
        titleBarColor = retro.titleTeal,
        footer = {
            RetroSupportButton(
                text = stringResource(R.string.review_fsrs_close),
                onClick = onDismiss,
                primary = true,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Text(
            text = stringResource(R.string.review_fsrs_intro),
            color = retro.textMuted,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
        )
        RetroSupportSwitchRow(
            title = stringResource(R.string.review_fsrs_enable),
            subtitle = if (settings.fsrsEnabled) null else stringResource(R.string.review_fsrs_disable_hint),
            checked = settings.fsrsEnabled,
            onCheckedChange = onToggleFsrs,
        )
        if (settings.fsrsEnabled) {
            Text(
                text = stringResource(R.string.review_fsrs_retention),
                color = retro.text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                REVIEW_RETENTION_CHOICES.forEach { percent ->
                    StudioChip(
                        label = stringResource(R.string.review_fsrs_retention_value, percent),
                        selected = percent == retentionPercent,
                        onClick = { onRetentionChange(percent) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Text(
                text = stringResource(R.string.review_fsrs_retention_hint),
                color = retro.textMuted,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
            )
            RetroSupportSwitchRow(
                title = stringResource(R.string.review_fsrs_fuzz),
                subtitle = stringResource(R.string.review_fsrs_fuzz_hint),
                checked = settings.enableFuzz,
                onCheckedChange = onToggleFuzz,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(retro.panelInset)
                    .border(1.5.dp, retro.ink, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.review_fsrs_weights),
                    color = retro.text,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    text = if (hasCustomWeights) {
                        stringResource(R.string.review_fsrs_weights_custom, reviews)
                    } else {
                        stringResource(R.string.review_fsrs_weights_default)
                    },
                    color = retro.textMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                )
                Text(
                    text = stringResource(R.string.review_fsrs_reviews_available, reviews, cardCount),
                    color = retro.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                )
                Text(
                    text = stringResource(R.string.review_fsrs_optimize_hint),
                    color = retro.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                )
                RetroSupportButton(
                    text = if (optimizing) {
                        stringResource(R.string.review_fsrs_optimizing)
                    } else {
                        stringResource(R.string.review_fsrs_optimize)
                    },
                    onClick = onOptimize,
                    enabled = !optimizing && reviews > 0,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hasCustomWeights) {
                    RetroSupportButton(
                        text = stringResource(R.string.review_fsrs_reset_weights),
                        onClick = onResetWeights,
                        enabled = !optimizing,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        RetroSupportSwitchRow(
            title = stringResource(R.string.review_fsrs_show_intervals),
            subtitle = null,
            checked = settings.showIntervals,
            onCheckedChange = onToggleShowIntervals,
        )
        message?.let { text ->
            Text(
                text = text,
                color = retro.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 16.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(retro.panelSoft)
                    .border(1.5.dp, retro.ink, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}
