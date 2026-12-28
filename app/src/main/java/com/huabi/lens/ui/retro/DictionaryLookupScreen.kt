package com.huabi.lens.ui.retro

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.huabi.lens.R

/** State of the retro Dictionary lookup screen, resolved in the Activity. */
data class DictionaryLookupUiState(
    val statusText: String = "",
    val isLoading: Boolean = false,
    val hasRows: Boolean = false,
    val langPair: String = "",
)

/**
 * Retro Dictionary lookup screen: the same search field with paste and clear
 * actions, the same status row (entry count / no results / error replaced by
 * a spinner while loading) with the language pair on the right, and the same
 * definitions results. The results stay the existing [WordRowList] /
 * DefinitionsDocument WebView rendered by the ViewModel host; it is embedded
 * through [AndroidView] inside the retro results window, so word taps, speak,
 * Anki and reference links keep working unchanged.
 *
 * The results view is always kept in composition (collapsed to zero height
 * while there are no rows) so the WebView document stays attached across a
 * loading emission, matching the legacy card's visibility toggle instead of
 * detaching and reloading the page.
 */
@Composable
fun DictionaryLookupScreen(
    state: DictionaryLookupUiState,
    query: String,
    resultsContainer: ViewGroup,
    onQueryChange: (String) -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val searchingLabel = stringResource(R.string.ui_polish_dictionary_searching)
    RetroSupportScaffold(
        title = stringResource(R.string.dictionary_screen_title),
        titleBarColor = retro.titleTeal,
        iconRes = R.drawable.ic_dictionary,
        onBack = onBack,
    ) {
        RetroInputField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = stringResource(R.string.dictionary_search_hint),
            imeAction = ImeAction.Search,
            leadingIconRes = R.drawable.ic_lens_search,
            modifier = Modifier.fillMaxWidth(),
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RetroIconAction(
                        iconRes = R.drawable.ic_content_paste,
                        contentDescription = stringResource(R.string.dictionary_paste_clipboard),
                        onClick = onPaste,
                    )
                    if (query.isNotEmpty()) {
                        RetroIconAction(
                            iconRes = R.drawable.ic_close,
                            contentDescription = stringResource(R.string.dictionary_clear_query),
                            onClick = onClear,
                        )
                    }
                }
            },
        )

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (state.isLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = retro.accent,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            searchingLabel,
                            color = retro.textMuted,
                            fontSize = 13.sp,
                            lineHeight = RetroTypography.lineHeightSp(13f, 18f, thai).sp,
                        )
                    }
                } else {
                    Text(
                        state.statusText,
                        color = retro.textMuted,
                        fontSize = 13.sp,
                        lineHeight = RetroTypography.lineHeightSp(13f, 18f, thai).sp,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                state.langPair,
                color = retro.textHint,
                fontSize = 13.sp,
                lineHeight = RetroTypography.lineHeightSp(13f, 18f, thai).sp,
            )
        }

        DictionaryResultsFrame(visible = state.hasRows) {
            AndroidView(
                factory = { resultsContainer },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (state.hasRows) Modifier else Modifier.height(0.dp)),
            )
        }
    }
}

/**
 * Retro window frame around the lookup results. Collapsed (and undecorated)
 * while [visible] is false without removing [content] from composition.
 */
@Composable
private fun DictionaryResultsFrame(
    visible: Boolean,
    content: @Composable () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .then(
                if (visible) {
                    Modifier
                        .retroHardCase(retro.hardShadow, 16.dp, 3.dp)
                        .clip(shape)
                        .background(retro.panel)
                        .border(2.dp, retro.ink, shape)
                } else {
                    Modifier
                },
            ),
    ) {
        if (visible) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(retro.titleTeal)
                    .retroScanlines(retro.scanline)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(retro.titleTeal)
                        .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_dictionary),
                        contentDescription = null,
                        tint = retro.titleInk,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Spacer(Modifier.width(9.dp))
                Text(
                    stringResource(R.string.retro_dictionary_results_title).uppercase(),
                    color = retro.titleInk,
                    fontSize = 12.sp,
                    fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                    letterSpacing = RetroTypography.titleLetterSpacingSp(1.0f, thai).sp,
                    lineHeight = RetroTypography.lineHeightSp(12f, 15f, thai).sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(retro.ink),
            )
        }
        content()
    }
}
