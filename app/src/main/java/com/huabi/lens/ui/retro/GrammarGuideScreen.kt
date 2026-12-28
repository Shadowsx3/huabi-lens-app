package com.huabi.lens.ui.retro

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.grammar.GrammarPoint
import kotlinx.coroutines.flow.collect

/** Filter key for "all levels"; mirrors the legacy GrammarGuideActivity. */
const val GRAMMAR_FILTER_ALL = "ALL"

/** Level filter row order: All, then N5 through N1. */
val GRAMMAR_LEVEL_FILTERS: List<String> = listOf(
    GRAMMAR_FILTER_ALL,
    "N5",
    "N4",
    "N3",
    "N2",
    "N1",
)

/**
 * Retro Grammar guide: all 588 bundled grammar points with the same search
 * (pattern, reading, romaji, meaning, formation, notes, tags, examples), the
 * same JLPT level chips, the same count line and the same tap-to-expand
 * details. The list is a [LazyColumn] so only the visible cards are composed
 * and measured, keeping long-list scrolling light on low-RAM phones.
 */
@Composable
fun GrammarGuideScreen(
    points: List<GrammarPoint>,
    totalCount: Int,
    loaded: Boolean,
    query: String,
    levelFilter: String,
    expandedId: String?,
    onQueryChange: (String) -> Unit,
    onLevelFilter: (String) -> Unit,
    onTogglePoint: (String) -> Unit,
    onBack: () -> Unit,
    initialScrollIndex: Int = 0,
    initialScrollOffset: Int = 0,
    onScrollPositionChange: (Int, Int) -> Unit = { _, _ -> },
    levels: List<String> = GRAMMAR_LEVEL_FILTERS,
    titleRes: Int = R.string.grammar_guide_title,
    attributionRes: Int = R.string.grammar_guide_attribution,
    emptyMessage: String? = null,
) {
    val retro = LocalRetroStyle.current
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialScrollIndex,
        initialFirstVisibleItemScrollOffset = initialScrollOffset,
    )
    LaunchedEffect(loaded, listState) {
        if (!loaded) return@LaunchedEffect
        if (initialScrollIndex > 0 || initialScrollOffset > 0) {
            val maxIndex = (points.size - 1).coerceAtLeast(0)
            listState.scrollToItem(initialScrollIndex.coerceIn(0, maxIndex), initialScrollOffset)
        }
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) -> onScrollPositionChange(index, offset) }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(retro.wallpaperBottom),
    ) {
        RetroWallpaper(Modifier.matchParentSize())
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .displayCutoutPadding()
                .imePadding(),
        ) {
            GrammarGuideTopBar(
                title = stringResource(titleRes),
                onBack = onBack,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .widthIn(max = 620.dp)
                    .fillMaxWidth(),
            )
            Column(
                Modifier
                    .weight(1f)
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
            ) {
                Spacer(Modifier.height(2.dp))
                RetroInputField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = stringResource(R.string.grammar_guide_search_hint),
                    imeAction = ImeAction.Search,
                    leadingIconRes = R.drawable.ic_lens_search,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(9.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    levels.forEach { level ->
                        val label = if (level == GRAMMAR_FILTER_ALL) {
                            stringResource(R.string.grammar_guide_level_all)
                        } else {
                            level
                        }
                        RetroFilterChip(
                            label = label,
                            selected = level == levelFilter,
                            onClick = { onLevelFilter(level) },
                        )
                    }
                }
                Spacer(Modifier.height(7.dp))
                Text(
                    if (loaded) {
                        stringResource(R.string.grammar_guide_count, points.size, totalCount)
                    } else {
                        stringResource(R.string.grammar_guide_loading)
                    },
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
                Spacer(Modifier.height(6.dp))
                if (emptyMessage != null && points.isEmpty()) {
                    Text(
                        emptyMessage,
                        color = retro.text,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .retroHardCase(retro.hardShadow, 14.dp, 2.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(retro.panel)
                            .padding(16.dp),
                    )
                } else if (loaded && points.isEmpty()) {
                    // Zero matches used to leave a blank page with only
                    // "0 of 588" above it; give a reason and a one-tap way out.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .retroHardCase(retro.hardShadow, 14.dp, 2.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(retro.panel)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            stringResource(R.string.grammar_guide_empty_search),
                            color = retro.text,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                        RetroSupportButton(
                            text = stringResource(R.string.grammar_guide_clear_filters),
                            onClick = {
                                onQueryChange("")
                                onLevelFilter(GRAMMAR_FILTER_ALL)
                            },
                            primary = true,
                            iconRes = R.drawable.ic_sync,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    state = listState,
                    contentPadding = PaddingValues(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(points) { point ->
                        GrammarPointCard(
                            point = point,
                            expanded = point.id == expandedId,
                            onClick = { onTogglePoint(point.id) },
                        )
                    }
                }
                Text(
                    stringResource(attributionRes),
                    color = retro.textHint,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
                )
            }
        }
    }
}

/** Fixed retro window-style top bar with ink back button and title. */
@Composable
private fun GrammarGuideTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .retroHardCase(retro.hardShadow, 16.dp, 3.dp)
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(retro.titleYellow)
                .retroScanlines(retro.scanline)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(retro.panel)
                    .border(2.dp, retro.ink, RoundedCornerShape(9.dp))
                    .clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_arrow_back),
                    contentDescription = stringResource(R.string.retro_support_back),
                    tint = retro.text,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(9.dp))
            Box(
                Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(retro.titleYellow)
                    .border(1.5.dp, retro.ink, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_translate),
                    contentDescription = null,
                    tint = retro.titleInk,
                    modifier = Modifier.size(15.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                title.uppercase(),
                color = retro.titleInk,
                fontSize = 13.sp,
                fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                letterSpacing = RetroTypography.titleLetterSpacingSp(1.0f, thai).sp,
                lineHeight = RetroTypography.lineHeightSp(13f, 16f, thai).sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
        }
    }
}

@Composable
private fun GrammarPointCard(
    point: GrammarPoint,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val shape = RoundedCornerShape(16.dp)
    val stateLabel = stringResource(
        if (expanded) R.string.grammar_guide_expanded else R.string.grammar_guide_collapsed,
    )
    Column(
        Modifier
            .fillMaxWidth()
            .retroHardCase(retro.hardShadow, 16.dp, 3.dp)
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape)
            .semantics { stateDescription = stateLabel }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                point.pattern,
                color = retro.text,
                fontSize = 16.sp,
                fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                lineHeight = RetroTypography.lineHeightSp(16f, 21f, thai).sp,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            GrammarLevelChip(point.level)
        }
        val sub = buildList {
            if (point.romaji.isNotBlank()) add(point.romaji)
            if (point.reading.isNotBlank() && point.reading != point.pattern) add(point.reading)
        }.joinToString(" · ")
        if (sub.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(
                sub,
                color = retro.textMuted,
                fontSize = 12.sp,
                lineHeight = RetroTypography.lineHeightSp(12f, 16f, thai).sp,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            point.meaning,
            color = retro.text,
            fontSize = 14.sp,
            lineHeight = RetroTypography.lineHeightSp(14f, 20f, thai).sp,
        )
        if (expanded) {
            if (point.formation.isNotBlank()) {
                Spacer(Modifier.height(9.dp))
                Text(
                    stringResource(R.string.grammar_guide_formation, point.formation),
                    color = retro.textMuted,
                    fontSize = 13.sp,
                    lineHeight = RetroTypography.lineHeightSp(13f, 19f, thai).sp,
                )
            }
            if (point.notes.isNotBlank()) {
                Spacer(Modifier.height(9.dp))
                Text(
                    stringResource(R.string.grammar_guide_notes, point.notes),
                    color = retro.textMuted,
                    fontSize = 13.sp,
                    lineHeight = RetroTypography.lineHeightSp(13f, 19f, thai).sp,
                )
            }
            if (point.examples.isNotEmpty()) {
                Spacer(Modifier.height(9.dp))
                Text(
                    stringResource(R.string.grammar_guide_examples),
                    color = retro.text,
                    fontSize = 13.sp,
                    fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                    lineHeight = RetroTypography.lineHeightSp(13f, 18f, thai).sp,
                )
                point.examples.forEach { example ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "・${example.ja}",
                        color = retro.text,
                        fontSize = 13.sp,
                        lineHeight = RetroTypography.lineHeightSp(13f, 19f, thai).sp,
                    )
                    if (example.pinyin.isNotBlank()) {
                        Text(
                            "   ${example.pinyin}",
                            color = retro.textHint,
                            fontSize = 12.sp,
                            lineHeight = RetroTypography.lineHeightSp(12f, 17f, thai).sp,
                        )
                    }
                    if (example.en.isNotBlank()) {
                        Text(
                            "   ${example.en}",
                            color = retro.textMuted,
                            fontSize = 12.5.sp,
                            lineHeight = RetroTypography.lineHeightSp(12.5f, 18f, thai).sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GrammarLevelChip(level: String) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val shape = RoundedCornerShape(7.dp)
    Box(
        Modifier
            .clip(shape)
            .background(retro.panelSoft)
            .border(1.5.dp, retro.ink, shape)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            level,
            color = retro.textMuted,
            fontSize = 11.sp,
            fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
            lineHeight = RetroTypography.lineHeightSp(11f, 14f, thai).sp,
        )
    }
}
