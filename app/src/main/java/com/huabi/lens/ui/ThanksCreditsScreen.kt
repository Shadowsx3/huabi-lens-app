package com.huabi.lens.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroSupportNote
import com.huabi.lens.ui.retro.RetroSupportScaffold
import com.huabi.lens.ui.retro.RetroSupportWindow

/**
 * Retro "Thanks & credits" page: the same upstream thank-you, open-source
 * groups, footer and license note as the old XML page, grouped into retro
 * windows on the shared retro wallpaper. The upstream URL stays visible in
 * the body text and also gets an explicit button that opens it.
 */
@Composable
fun ThanksCreditsScreen(onBack: () -> Unit) {
    val retro = LocalRetroStyle.current
    val uriHandler = LocalUriHandler.current
    val upstreamBody = stringResource(R.string.thanks_upstream_body)

    RetroSupportScaffold(
        title = stringResource(R.string.thanks_credits_title),
        titleBarColor = retro.titleYellow,
        iconRes = R.drawable.ic_volunteer_activism,
        onBack = onBack,
    ) {
        RetroSupportNote(stringResource(R.string.thanks_credits_intro))

        RetroSupportWindow(
            title = stringResource(R.string.thanks_playtranslate_title),
            titleBarColor = retro.titleOrange,
            iconRes = R.drawable.ic_volunteer_activism,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
            ) {
                Text(
                    stringResource(R.string.thanks_playtranslate_body),
                    color = retro.text,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(12.dp))
                RetroSupportButton(
                    text = stringResource(R.string.thanks_playtranslate_button),
                    onClick = {
                        runCatching { uriHandler.openUri("https://github.com/dominostars/playtranslate") }
                    },
                    iconRes = R.drawable.ic_open_in_new,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        RetroSupportWindow(
            title = stringResource(R.string.thanks_upstream_title),
            titleBarColor = retro.titlePink,
            iconRes = R.drawable.ic_volunteer_activism,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
            ) {
                Text(
                    upstreamBody,
                    color = retro.text,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(12.dp))
                RetroSupportButton(
                    text = stringResource(R.string.retro_thanks_upstream_button),
                    onClick = { runCatching { uriHandler.openUri("https://www.gnu.org/licenses/gpl-3.0.html") } },
                    iconRes = R.drawable.ic_open_in_new,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        RetroSupportWindow(
            title = stringResource(R.string.thanks_section_opensource),
            titleBarColor = retro.titleTeal,
            iconRes = R.drawable.ic_description,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
            ) {
                ThanksCreditsCopy.groups.forEachIndexed { index, (titleRes, bodyRes) ->
                    if (index > 0) {
                        Spacer(Modifier.height(13.dp))
                        PixelRule(color = retro.divider)
                        Spacer(Modifier.height(13.dp))
                    }
                    Text(
                        stringResource(titleRes),
                        color = retro.text,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 19.sp,
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        stringResource(bodyRes),
                        color = retro.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                }
            }
        }

        RetroSupportNote(stringResource(R.string.thanks_credits_footer))
    }
}
