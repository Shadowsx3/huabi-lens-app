package com.huabi.lens.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.language.AdvisorAction
import com.huabi.lens.language.Recommendation
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroSupportWindow
import com.huabi.lens.ui.retro.onFillInk

/**
 * Retro "RECOMMENDED FOR YOU" window for the Compose [OcrModelsActivity].
 *
 * Uses the same [RetroSupportWindow] chrome as the model catalog below it.
 * Actionable rows route through the existing useModel flow (which downloads a
 * missing pack only after the user taps, then selects it); rows already in
 * use, or the built-in ML Kit floor, show a status tag rather than a button.
 */
@Composable
fun OcrAdvisorWindow(
    recommendations: List<Recommendation>,
    subtitle: String,
    enabled: Boolean,
    onAction: (Recommendation) -> Unit,
) {
    if (recommendations.isEmpty()) return
    val retro = LocalRetroStyle.current
    RetroSupportWindow(
        title = stringResource(R.string.advisor_title),
        titleBarColor = retro.titleTeal,
        iconRes = R.drawable.ic_check,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                subtitle,
                color = retro.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            )
            recommendations.forEachIndexed { index, rec ->
                if (index > 0) {
                    PixelRule(color = retro.divider, modifier = Modifier.padding(horizontal = 12.dp))
                }
                OcrAdvisorRow(rec = rec, enabled = enabled, onAction = onAction)
            }
        }
    }
}

@Composable
private fun OcrAdvisorRow(
    rec: Recommendation,
    enabled: Boolean,
    onAction: (Recommendation) -> Unit,
) {
    val retro = LocalRetroStyle.current
    val ctx = LocalContext.current
    val actionLabelRes = advisorActionLabelRes(rec.action)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(advisorModelNameRes(rec.model)),
                color = retro.text,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            if (rec.action != AdvisorAction.NONE && actionLabelRes != null) {
                RetroSupportButton(
                    text = stringResource(actionLabelRes),
                    onClick = { onAction(rec) },
                    enabled = enabled,
                    primary = true,
                    iconRes = if (
                        rec.action == AdvisorAction.INSTALL_MEIKI ||
                        rec.action == AdvisorAction.INSTALL_PADDLE
                    ) {
                        R.drawable.ic_download
                    } else {
                        null
                    },
                )
            } else {
                AdvisorTag(
                    text = stringResource(
                        if (rec.active) R.string.advisor_tag_in_use else R.string.advisor_tag_builtin,
                    ),
                    fill = if (rec.active) retro.accent else retro.titleYellow,
                )
            }
        }
        Text(
            stringResource(advisorReasonRes(rec.reason)),
            color = retro.textMuted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        formatAdvisorCaution(ctx, rec)?.let { caution ->
            Text(
                caution,
                color = retro.textHint,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
private fun AdvisorTag(text: String, fill: androidx.compose.ui.graphics.Color) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(7.dp)
    Box(
        Modifier
            .clip(shape)
            .background(fill)
            .border(1.5.dp, retro.ink, shape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text.uppercase(),
            color = onFillInk(fill),
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.4.sp,
            maxLines = 1,
        )
    }
}
