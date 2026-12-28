@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.huabi.lens.ui.news

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.news.ArticleProgress
import com.huabi.lens.news.FeedWindow
import com.huabi.lens.news.NewsArticle
import com.huabi.lens.news.NewsFeedPaging
import com.huabi.lens.news.NewsSource
import com.huabi.lens.news.NewsSources
import com.huabi.lens.news.NewsFeedUrlRules
import com.huabi.lens.news.NewsLanguages
import com.huabi.lens.news.NewsTextAnalyzer
import com.huabi.lens.news.SavedWord
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.PixelRule
import com.huabi.lens.ui.retro.RetroAlertDialog
import com.huabi.lens.ui.retro.RetroDialogWindow
import com.huabi.lens.ui.retro.RetroInputField
import com.huabi.lens.ui.retro.RetroLed
import com.huabi.lens.ui.retro.RetroTypography
import com.huabi.lens.ui.retro.RetroWallpaper
import com.huabi.lens.ui.retro.RetroWindow
import com.huabi.lens.ui.retro.WindowControls
import com.huabi.lens.ui.retro.RetroStyle
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.isRetroThaiLocale
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Daily graded news home: automatic feed with cache-first paint, Today /
 * Saved / Read / Words / Offline sections, source filters, search, add-feed
 * dialog and offline management. Retro-home style, Compose only.
 */
@Composable
fun NewsHomeScreen(
    state: NewsUiState,
    onSection: (NewsSection) -> Unit,
    onSource: (String?) -> Unit,
    onSearch: (String) -> Unit,
    onDate: (Long?) -> Unit,
    onLoadMore: () -> Unit,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onRefresh: () -> Unit,
    onOpenArticle: (NewsArticle) -> Unit,
    onToggleSaved: (NewsArticle) -> Unit,
    onDownloadSaved: (NewsArticle) -> Unit,
    onAcknowledgeNotice: () -> Unit,
    onAddSource: (String, String, String) -> Unit,
    onRemoveSource: (String) -> Unit,
    onDownloadAllSaved: () -> Unit,
    onClearFeedCache: () -> Unit,
    onClearArticleCache: (Boolean) -> Unit,
    onRefreshOfflineInfo: () -> Unit,
    onRemoveWord: (String) -> Unit,
) {
    val retro = LocalRetroStyle.current
    var showAddSource by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize()) {
        RetroWallpaper(Modifier.matchParentSize())
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            NewsHeader(state = state, onRefresh = onRefresh)
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "tabs") {
                    SectionTabs(state = state, onSection = onSection)
                }
                if (state.section == NewsSection.TODAY || state.section == NewsSection.SAVED || state.section == NewsSection.HISTORY) {
                    item(key = "sources") {
                        SourceChips(
                            state = state,
                            onSource = onSource,
                            onAddFeed = { showAddSource = true },
                            onRemoveSource = onRemoveSource,
                        )
                    }
                }
                if (state.section != NewsSection.OFFLINE) {
                    item(key = "search") {
                        NewsTextField(
                            value = state.searchQuery,
                            onValueChange = onSearch,
                            placeholder = stringResource(R.string.news_search_hint),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (!state.noticeAcknowledged) {
                    item(key = "notice") {
                        NetworkNoticeCard(onAcknowledge = onAcknowledgeNotice)
                    }
                }
                when (state.section) {
                    NewsSection.TODAY -> todaySectionContent(
                        state = state,
                        onRefresh = onRefresh,
                        onOpenArticle = onOpenArticle,
                        onToggleSaved = onToggleSaved,
                        onDownloadSaved = onDownloadSaved,
                        onDate = { epochDay ->
                            onDate(epochDay)
                            scope.launch { listState.scrollToItem(0) }
                        },
                        onLoadMore = onLoadMore,
                        onPrevPage = {
                            onPrevPage()
                            scope.launch { listState.animateScrollToItem(0) }
                        },
                        onNextPage = {
                            onNextPage()
                            scope.launch { listState.animateScrollToItem(0) }
                        },
                    )
                    NewsSection.SAVED -> savedSectionContent(state, onOpenArticle, onToggleSaved, onDownloadSaved)
                    NewsSection.HISTORY -> historySectionContent(state, onOpenArticle, onToggleSaved, onDownloadSaved)
                    NewsSection.WORDS -> wordsSectionContent(state, onRemoveWord)
                    NewsSection.OFFLINE -> offlineSectionContent(
                        state = state,
                        onDownloadAllSaved = onDownloadAllSaved,
                        onClearFeedCache = onClearFeedCache,
                        onClearArticleCache = onClearArticleCache,
                        onOpenArticle = onOpenArticle,
                        onToggleSaved = onToggleSaved,
                        onDownloadSaved = onDownloadSaved,
                        onRefreshInfo = onRefreshOfflineInfo,
                    )
                }
            }
        }
    }

    if (showAddSource) {
        // Start the language chips on the selected feed's language (the first
        // built-in when "All sources" is active) so a Korean reader adding a
        // Korean feed does not have to switch away from the Japanese default.
        val initialLanguage = (state.sources.firstOrNull { it.id == state.selectedSourceId } ?: state.sources.firstOrNull())
            ?.language
            ?.let { NewsLanguages.canonical(it) }
            ?.takeIf { it in NewsLanguages.customFeedChoices }
            ?: "ja"
        AddSourceDialog(
            onDismiss = { showAddSource = false },
            initialLanguage = initialLanguage,
            onAdd = { name, url, language ->
                showAddSource = false
                onAddSource(name, url, language)
            },
        )
    }
}

// ------------------------------------------------------------------- header

@Composable
private fun NewsHeader(state: NewsUiState, onRefresh: () -> Unit) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val loading = state.syncLoading()
    RetroWindow(
        titleBarColor = retro.titleTeal,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        shadow = 3.dp,
        corner = 16.dp,
        titleBar = {
            Text(
                text = stringResource(R.string.news_kicker).uppercase(),
                color = retro.titleInk,
                fontSize = 10.sp,
                fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                lineHeight = RetroTypography.lineHeightSp(10f, 14f, thai).sp,
                letterSpacing = RetroTypography.titleLetterSpacingSp(1.2f, thai).sp,
                modifier = Modifier.weight(1f),
            )
            WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
        },
        content = {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.news_title),
                        color = retro.text,
                        fontSize = 22.sp,
                        fontWeight = RetroTypography.weight(FontWeight.Black, thai),
                        lineHeight = RetroTypography.lineHeightSp(22f, 26f, thai).sp,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    RetroIconTextButton(
                        glyph = "↻",
                        onClick = onRefresh,
                        enabled = !loading,
                        fill = if (loading) retro.panelSoft else retro.titleYellow,
                        contentDescription = stringResource(R.string.news_refresh),
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.news_subtitle),
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = RetroTypography.lineHeightSp(12f, 16f, thai).sp,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RetroLed(active = loading, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(6.dp))
                    val status = when {
                        loading -> stringResource(R.string.news_syncing)
                        state.latestUpdated() != null -> stringResource(R.string.news_updated, formatShortDate(state.latestUpdated()))
                        else -> stringResource(R.string.news_not_synced)
                    }
                    Text(
                        text = status,
                        color = retro.textMuted,
                        fontSize = 11.sp,
                        lineHeight = RetroTypography.lineHeightSp(11f, 14f, thai).sp,
                        fontWeight = RetroTypography.weight(FontWeight.Bold, thai),
                        modifier = Modifier.weight(1f),
                    )
                    if (state.sources.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.news_sources_ready, state.syncedSourceCount(), state.sources.size),
                            color = retro.textHint,
                            fontSize = 11.sp,
                            lineHeight = RetroTypography.lineHeightSp(11f, 14f, thai).sp,
                            fontWeight = RetroTypography.weight(FontWeight.Bold, thai),
                        )
                    }
                }
            }
        },
    )
}

// ---------------------------------------------------------------- navigation

@Composable
private fun SectionTabs(state: NewsUiState, onSection: (NewsSection) -> Unit) {
    val retro = LocalRetroStyle.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SectionChip(
            label = stringResource(R.string.news_tab_today),
            selected = state.section == NewsSection.TODAY,
            onClick = { onSection(NewsSection.TODAY) },
        )
        SectionChip(
            label = if (state.saved.isNotEmpty()) {
                stringResource(R.string.news_tab_saved_count, state.saved.size)
            } else {
                stringResource(R.string.news_tab_saved)
            },
            selected = state.section == NewsSection.SAVED,
            onClick = { onSection(NewsSection.SAVED) },
        )
        SectionChip(
            label = stringResource(R.string.news_tab_history),
            selected = state.section == NewsSection.HISTORY,
            onClick = { onSection(NewsSection.HISTORY) },
        )
        SectionChip(
            label = if (state.savedWords.isNotEmpty()) {
                stringResource(R.string.news_tab_words_count, state.savedWords.size)
            } else {
                stringResource(R.string.news_tab_words)
            },
            selected = state.section == NewsSection.WORDS,
            onClick = { onSection(NewsSection.WORDS) },
        )
        SectionChip(
            label = stringResource(R.string.news_tab_offline),
            selected = state.section == NewsSection.OFFLINE,
            onClick = { onSection(NewsSection.OFFLINE) },
        )
    }
}

@Composable
private fun SectionChip(label: String, selected: Boolean, onClick: () -> Unit, fill: Color? = null) {
    RetroChip(label = label, selected = selected, onClick = onClick, fill = fill)
}

@Composable
private fun SourceChips(
    state: NewsUiState,
    onSource: (String?) -> Unit,
    onAddFeed: () -> Unit,
    onRemoveSource: (String) -> Unit,
) {
    val retro = LocalRetroStyle.current
    val selectedSource = state.sources.firstOrNull { it.id == state.selectedSourceId }
    var pendingRemove by remember { mutableStateOf<NewsSource?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RetroChip(
                label = stringResource(R.string.news_filter_all),
                selected = state.selectedSourceId == null,
                onClick = { onSource(null) },
            )
            state.sources.forEach { source ->
                RetroChip(
                    label = source.name,
                    selected = state.selectedSourceId == source.id,
                    onClick = { onSource(source.id) },
                )
            }
            RetroChip(
                label = "+ " + stringResource(R.string.news_add_feed),
                selected = false,
                onClick = onAddFeed,
                fill = retro.titleYellow,
                textColor = retro.titleInk,
            )
            if (selectedSource != null && !selectedSource.builtIn) {
                RetroChip(
                    label = stringResource(R.string.news_remove_feed),
                    selected = false,
                    onClick = { pendingRemove = selectedSource },
                    fill = retro.titleBerry,
                    textColor = retro.titleInk,
                )
            }
        }
        if (selectedSource != null) {
            val levelNote = NewsSources.displayLevelNote(selectedSource)
            if (levelNote.isNotBlank()) {
                Text(
                    text = stringResource(R.string.news_source_level_note, levelNote, selectedSource.language.uppercase()),
                    color = retro.textHint,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
    val sourceToRemove = pendingRemove
    if (sourceToRemove != null) {
        RetroAlertDialog(
            title = stringResource(R.string.news_remove_feed),
            message = sourceToRemove.name,
            confirmLabel = stringResource(R.string.news_remove_feed),
            onConfirm = {
                pendingRemove = null
                onRemoveSource(sourceToRemove.id)
            },
            onDismiss = { pendingRemove = null },
            dismissLabel = stringResource(R.string.news_cancel),
            titleBarColor = retro.titleBerry,
            confirmFill = retro.titleBerry,
            confirmTextColor = retro.titleInk,
        )
    }
}

@Composable
private fun NetworkNoticeCard(onAcknowledge: () -> Unit) {
    val retro = LocalRetroStyle.current
    RetroWindow(
        titleBarColor = retro.titleOrange,
        modifier = Modifier.fillMaxWidth(),
        shadow = 3.dp,
        corner = 14.dp,
        titleBar = {
            Text(
                text = stringResource(R.string.news_notice_title).uppercase(),
                color = retro.titleInk,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.weight(1f),
            )
            WindowControls(color = retro.titleInk.copy(alpha = 0.8f))
        },
        content = {
            Column(Modifier.padding(10.dp)) {
                Text(
                    text = stringResource(R.string.news_notice_body),
                    color = retro.text,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(8.dp))
                NewsActionButton(
                    label = stringResource(R.string.news_notice_dismiss),
                    onClick = onAcknowledge,
                    fill = retro.titleYellow,
                    textColor = retro.titleInk,
                )
            }
        },
    )
}

// ------------------------------------------------------------------- Today

private fun androidx.compose.foundation.lazy.LazyListScope.todaySectionContent(
    state: NewsUiState,
    onRefresh: () -> Unit,
    onOpenArticle: (NewsArticle) -> Unit,
    onToggleSaved: (NewsArticle) -> Unit,
    onDownloadSaved: (NewsArticle) -> Unit,
    onDate: (Long?) -> Unit,
    onLoadMore: () -> Unit,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
) {
    item(key = "stats") { DailyBriefingCard(state) }
    val resume = state.continueReading()
    if (resume != null) {
        item(key = "continue") {
            ContinueCard(article = resume.first, progress = resume.second, onClick = { onOpenArticle(resume.first) })
        }
    }
    val error = state.syncError()
    if (error != null) {
        item(key = "offline_notice") {
            OfflineNoticeCard(error = error, stale = state.staleSources().isNotEmpty(), onRefresh = onRefresh)
        }
    }
    if (!state.loadedFromCache) {
        item(key = "restoring") {
            Text(
                text = stringResource(R.string.news_loading_cache),
                color = LocalRetroStyle.current.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
    }
    val dateOptions = state.todayDateEpochDays()
    if (dateOptions.isNotEmpty()) {
        item(key = "date_filter") {
            DateFilterChips(state = state, dates = dateOptions, onDate = onDate)
        }
    }
    val filtered = state.todayList()
    val window = NewsFeedPaging.window(filtered, state.feedPage, NewsFeedPaging.PAGE_SIZE)
    val articles = window.visible
    val grouped = articles.groupBy { dayKey(it.publishedAt) }.toList()
    if (articles.isEmpty() && state.loadedFromCache && !state.refreshing && state.syncBySource.values.none { it.loading }) {
        val filteredByDate = state.selectedDateEpochDay != null
        item(key = "empty_today") {
            EmptyStateCard(
                title = when {
                    state.searchQuery.isNotBlank() -> stringResource(R.string.news_empty_search)
                    filteredByDate -> stringResource(R.string.news_empty_date)
                    else -> stringResource(R.string.news_empty_title)
                },
                body = when {
                    state.searchQuery.isNotBlank() -> stringResource(R.string.news_search_hint)
                    filteredByDate -> stringResource(R.string.news_empty_date_body)
                    else -> stringResource(R.string.news_empty_body)
                },
            )
        }
    }
    for ((day, dayArticles) in grouped) {
        item(key = "day_$day") {
            DayHeader(label = relativeDayLabel(dayArticles.firstOrNull()?.publishedAt))
        }
        items(dayArticles, key = { it.id }) { article ->
            ArticleCard(
                article = article,
                state = state,
                onOpen = { onOpenArticle(article) },
                onToggleSaved = { onToggleSaved(article) },
                onDownload = { onDownloadSaved(article) },
                showDownloadAction = false,
            )
        }
    }
    if (articles.isNotEmpty()) {
        item(key = "today_footer") {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (window.totalCount > window.pageSize) {
                        val first = window.page * window.pageSize + 1
                        stringResource(R.string.news_showing_range, first, first + articles.size - 1, window.totalCount)
                    } else {
                        stringResource(R.string.news_article_count, articles.size)
                    },
                    color = LocalRetroStyle.current.text,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = levelLegend(state),
                    color = LocalRetroStyle.current.textMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        if (window.pageCount > 1) {
            item(key = "today_pager") {
                FeedPager(
                    window = window,
                    onPrevPage = onPrevPage,
                    onNextPage = onNextPage,
                    onLoadMore = onLoadMore,
                )
            }
        }
    }
}

/**
 * Date filter: All dates, the seven newest days, and a picker for older
 * days. A day with no articles matching the current search never appears, so
 * every choice opens a non-empty list. The row is lazy so a year of dates
 * never composes hundreds of chips.
 */
@Composable
private fun DateFilterChips(state: NewsUiState, dates: List<Long>, onDate: (Long?) -> Unit) {
    val retro = LocalRetroStyle.current
    val selected = state.selectedDateEpochDay
    val recent = dates.take(7)
    val hasOlder = dates.size > recent.size
    var showPicker by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = "all_dates") {
                RetroChip(
                    label = stringResource(R.string.news_date_filter_all),
                    selected = selected == null,
                    onClick = { onDate(null) },
                )
            }
            if (selected != null && selected !in recent) {
                item(key = "selected_$selected") {
                    RetroChip(
                        label = feedDateChipLabel(selected),
                        selected = true,
                        onClick = { onDate(null) },
                    )
                }
            }
            items(recent, key = { "date_$it" }) { epochDay ->
                val isSelected = selected == epochDay
                RetroChip(
                    label = feedDateChipLabel(epochDay),
                    selected = isSelected,
                    onClick = { onDate(if (isSelected) null else epochDay) },
                )
            }
            if (hasOlder) {
                item(key = "more_dates") {
                    RetroChip(
                        label = stringResource(R.string.news_date_more),
                        selected = false,
                        onClick = { showPicker = true },
                        fill = retro.titleYellow,
                        textColor = retro.titleInk,
                    )
                }
            }
        }
    }
    if (showPicker) {
        DatePickerDialog(
            dates = dates,
            selected = selected,
            onSelect = { epochDay ->
                showPicker = false
                onDate(epochDay)
            },
            onDismiss = { showPicker = false },
        )
    }
}

/** Month-grouped list of every day with matching articles (newest first). */
@Composable
private fun DatePickerDialog(
    dates: List<Long>,
    selected: Long?,
    onSelect: (Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val monthFormat = remember { DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()) }
    val grouped = remember(dates) {
        val fmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())
        dates.groupBy { LocalDate.ofEpochDay(it).format(fmt) }
    }
    RetroDialogWindow(
        title = stringResource(R.string.news_date_picker_title),
        onDismiss = onDismiss,
        titleBarColor = retro.titlePink,
        iconRes = R.drawable.ic_history,
        footer = {
            RetroSupportButton(
                text = stringResource(R.string.news_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Text(
            text = stringResource(R.string.news_date_picker_hint, dates.size),
            color = retro.textMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        NewsActionButton(
            label = stringResource(R.string.news_date_filter_all),
            onClick = { onSelect(null) },
            fill = if (selected == null) retro.titleYellow else retro.panelSoft,
            textColor = if (selected == null) retro.titleInk else retro.text,
        )
        PixelRule(color = retro.divider, modifier = Modifier.fillMaxWidth())
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            grouped.forEach { (month, days) ->
                item(key = "month_$month") {
                    Text(
                        text = month.uppercase(),
                        color = retro.textMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                    )
                }
                items(days, key = { "pick_$it" }) { epochDay ->
                    val isSelected = selected == epochDay
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) retro.titleYellow else retro.panelSoft)
                            .border(2.dp, retro.ink, RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { onSelect(epochDay) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = feedDateChipLabel(epochDay),
                            color = if (isSelected) retro.titleInk else retro.text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.weight(1f),
                        )
                        if (isSelected) {
                            Text(
                                text = "\u2713",
                                color = retro.titleInk,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Black,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun feedDateChipLabel(epochDay: Long, now: Long = System.currentTimeMillis()): String {
    val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
    val date = LocalDate.ofEpochDay(epochDay)
    return when (date) {
        today -> stringResource(R.string.news_today_header)
        today.minusDays(1) -> stringResource(R.string.news_yesterday_header)
        else -> {
            val pattern = if (date.year == today.year) "MMM d" else "MMM d, yyyy"
            date.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
        }
    }
}

/** Previous / Next true page controls (one page of [NewsFeedPaging.PAGE_SIZE] articles). */
@Composable
private fun FeedPager(
    window: FeedWindow<NewsArticle>,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onLoadMore: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    if (window.pageCount > 1) {
        // Page label and full-width stacked buttons so long localized labels
        // (Spanish "Página anterior/siguiente", Thai) and large font scales
        // never squeeze or clip a button in a single row.
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.news_page_of, window.page + 1, window.pageCount),
                color = retro.text,
                fontSize = 11.sp,
                lineHeight = RetroTypography.lineHeightSp(11f, 14f, thai).sp,
                fontWeight = RetroTypography.weight(FontWeight.Bold, thai),
            )
            NewsActionButton(
                label = stringResource(R.string.news_page_prev),
                onClick = onPrevPage,
                enabled = window.hasPrevious,
                fill = retro.panelSoft,
                textColor = retro.text,
                fillWidth = true,
                modifier = Modifier.fillMaxWidth(),
            )
            NewsActionButton(
                label = stringResource(R.string.news_page_next),
                onClick = onNextPage,
                enabled = window.hasNext,
                fill = retro.panelSoft,
                textColor = retro.text,
                fillWidth = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun dayKey(timestamp: Long?): Long {
    if (timestamp == null) return Long.MIN_VALUE
    return Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
}

@Composable
private fun DayHeader(label: String) {
    val retro = LocalRetroStyle.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp, bottom = 1.dp)) {
        Box(
            Modifier
                .size(width = 8.dp, height = 8.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(retro.titleYellow)
                .border(1.5.dp, retro.ink, RoundedCornerShape(2.dp)),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label.uppercase(),
            color = retro.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 1.sp,
        )
    }
}

/** JLPT wording only when every visible feed is Japanese; other languages get the neutral note. */
@Composable
private fun levelLegend(state: NewsUiState): String = stringResource(
    if (state.sources.isNotEmpty() && state.sources.all { it.language.trim().lowercase().startsWith("ja") }) {
        R.string.news_legend_estimate
    } else {
        R.string.news_legend_estimate_plain
    },
)

@Composable
private fun DailyBriefingCard(state: NewsUiState) {
    val retro = LocalRetroStyle.current
    RetroWindow(
        titleBarColor = retro.titlePink,
        modifier = Modifier.fillMaxWidth(),
        shadow = 3.dp,
        corner = 14.dp,
        titleBar = {
            Text(
                text = stringResource(R.string.news_daily_briefing).uppercase(),
                color = retro.titleInk,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.weight(1f),
            )
            WindowControls(color = retro.titleInk.copy(alpha = 0.8f))
        },
        content = {
            Column(Modifier.padding(10.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StatPill(stringResource(R.string.news_stat_read_today, countReadToday(state.history)))
                    StatPill(stringResource(R.string.news_stat_read_total, state.history.size))
                    StatPill(stringResource(R.string.news_stat_saved, state.saved.size))
                    StatPill(stringResource(R.string.news_stat_words, state.savedWords.size))
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = levelLegend(state),
                    color = retro.textHint,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
            }
        },
    )
}

@Composable
private fun StatPill(text: String) {
    val retro = LocalRetroStyle.current
    RetroPill(text = text, fill = retro.panelSoft, textColor = retro.text)
}

@Composable
private fun ContinueCard(article: NewsArticle, progress: ArticleProgress, onClick: () -> Unit) {
    val retro = LocalRetroStyle.current
    val thaiContent = isRetroThaiLocale() || NewsLanguages.isThai(article.language)
    RetroWindow(
        titleBarColor = retro.titleYellow,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick),
        shadow = 3.dp,
        corner = 14.dp,
        titleBar = {
            Text(
                text = stringResource(R.string.news_continue_title).uppercase(),
                color = retro.titleInk,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${progress.percent}%",
                color = retro.titleInk,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
            )
        },
        content = {
            Column(Modifier.padding(10.dp)) {
                Text(
                    text = article.title,
                    color = retro.text,
                    fontSize = 14.sp,
                    fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thaiContent),
                    lineHeight = RetroTypography.lineHeightSp(14f, 19f, thaiContent).sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.news_continue_progress, progress.percent),
                    color = retro.textMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(5.dp))
                RetroProgressBar(fraction = progress.fraction, fill = retro.titleTeal)
            }
        },
    )
}

@Composable
private fun OfflineNoticeCard(error: String, stale: Boolean, onRefresh: () -> Unit) {
    val retro = LocalRetroStyle.current
    RetroWindow(
        titleBarColor = retro.titleOrange,
        modifier = Modifier.fillMaxWidth(),
        shadow = 3.dp,
        corner = 14.dp,
        titleBar = {
            Text(
                text = stringResource(R.string.news_offline_title).uppercase(),
                color = retro.titleInk,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.weight(1f),
            )
            WindowControls(color = retro.titleInk.copy(alpha = 0.8f))
        },
        content = {
            Column(Modifier.padding(10.dp)) {
                Text(
                    text = if (stale) stringResource(R.string.news_offline_notice) else stringResource(R.string.news_error_generic),
                    color = retro.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 17.sp,
                )
                // Raw network internals (HTTP status codes, DNS/socket text)
                // read like a developer error to a learner offline, so the
                // detail line only appears for genuinely readable messages.
                val friendlyDetail = error.trim().takeIf { raw ->
                    raw.isNotEmpty() &&
                        !raw.startsWith("HTTP ", ignoreCase = true) &&
                        !raw.contains("Unable to resolve host", ignoreCase = true) &&
                        !raw.contains("Failed to connect", ignoreCase = true) &&
                        !raw.contains("timeout", ignoreCase = true) &&
                        !raw.contains("Connection refused", ignoreCase = true)
                }
                if (friendlyDetail != null) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = stringResource(R.string.news_error_detail, friendlyDetail),
                        color = retro.textMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(8.dp))
                NewsActionButton(
                    label = stringResource(R.string.news_refresh),
                    onClick = onRefresh,
                    fill = retro.titleYellow,
                    textColor = retro.titleInk,
                )
            }
        },
    )
}

// ------------------------------------------------------------ article cards

@Composable
private fun ArticleCard(
    article: NewsArticle,
    state: NewsUiState,
    onOpen: () -> Unit,
    onToggleSaved: () -> Unit,
    onDownload: () -> Unit,
    showDownloadAction: Boolean,
) {
    val retro = LocalRetroStyle.current
    val progress = state.progress[article.id]
    val isEasy = state.sources.firstOrNull { it.id == article.sourceId }?.isEasy ?: (article.sourceId == NewsSources.NHK_EASY_ID)
    val barColor = if (isEasy) retro.titleTeal else retro.titleOrange
    RetroWindow(
        titleBarColor = barColor,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpen),
        shadow = 3.dp,
        corner = 14.dp,
        titleBar = {
            val thaiBar = isRetroThaiLocale() || NewsLanguages.isThai(article.language)
            Text(
                text = article.sourceName.uppercase(),
                color = retro.titleInk,
                fontSize = 10.sp,
                fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thaiBar),
                lineHeight = RetroTypography.lineHeightSp(10f, 14f, thaiBar).sp,
                letterSpacing = RetroTypography.titleLetterSpacingSp(0.7f, thaiBar).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val published = formatShortDate(article.publishedAt)
            if (published.isNotBlank()) {
                Text(
                    text = published,
                    color = retro.titleInk.copy(alpha = 0.85f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(6.dp))
            }
            WindowControls(color = retro.titleInk.copy(alpha = 0.8f))
        },
        content = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                if (isEasy && !article.thumbnailUrl.isNullOrBlank()) {
                    NewsThumbnail(
                        url = article.thumbnailUrl,
                        modifier = Modifier.size(width = 86.dp, height = 64.dp),
                        contentDescription = stringResource(R.string.news_thumbnail_desc),
                    )
                    Spacer(Modifier.width(10.dp))
                }
                val thaiContent = isRetroThaiLocale() || NewsLanguages.isThai(article.language)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = article.title,
                        color = retro.text,
                        fontSize = 15.sp,
                        fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thaiContent),
                        lineHeight = RetroTypography.lineHeightSp(15f, 20f, thaiContent).sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (article.summary.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = article.summary,
                            color = retro.textMuted,
                            fontSize = 12.sp,
                            lineHeight = RetroTypography.lineHeightSp(12f, 16f, thaiContent).sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val levelText = if (article.levelIsEstimate) {
                            stringResource(R.string.news_level_estimate, article.level)
                        } else {
                            stringResource(R.string.news_level_source, article.level)
                        }
                        RetroPill(text = levelText, fill = levelFill(article.level, retro), textColor = retro.titleInk)
                        val minutes = NewsTextAnalyzer.estimateReadingMinutes(
                            text = article.bodyText.ifBlank { article.summary }.ifBlank { article.title },
                            language = article.language,
                        )
                        if (minutes > 0) {
                            RetroPill(
                                text = stringResource(R.string.news_read_min, minutes),
                                fill = retro.panelSoft,
                                textColor = retro.text,
                            )
                        }
                        if (article.saved) {
                            RetroPill(stringResource(R.string.news_saved_badge), fill = retro.titlePink, textColor = retro.titleInk)
                        }
                        if (article.saved && article.hasBody) {
                            RetroPill(stringResource(R.string.news_offline_ready), fill = retro.panelSoft, textColor = retro.textMuted)
                        }
                        if (article.read) {
                            RetroPill(stringResource(R.string.news_read_badge), fill = retro.panelSoft, textColor = retro.textMuted)
                        }
                    }
                    if (progress != null && progress.totalSentences > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.news_progress_continue, progress.percent),
                            color = retro.textMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(3.dp))
                        RetroProgressBar(fraction = progress.fraction, fill = retro.titleTeal)
                    }
                }
            }
            PixelRule(color = retro.divider, modifier = Modifier.fillMaxWidth())
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if ((showDownloadAction || article.saved) && article.saved && !article.hasBody && isEasy) {
                    RetroChip(
                        label = stringResource(R.string.news_download),
                        selected = false,
                        onClick = onDownload,
                        fill = retro.titleYellow,
                        textColor = retro.titleInk,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Spacer(Modifier.weight(1f))
                RetroChip(
                    label = if (article.saved) stringResource(R.string.news_unsave_short) else stringResource(R.string.news_save_short),
                    selected = article.saved,
                    onClick = onToggleSaved,
                )
                Spacer(Modifier.width(6.dp))
                RetroChip(
                    label = stringResource(R.string.news_read_more),
                    selected = true,
                    onClick = onOpen,
                )
            }
        },
    )
}

private fun levelFill(level: String, retro: RetroStyle): Color = when (newsLevelBand(level)) {
    NewsLevelBand.FOUNDATION -> retro.titleTeal
    NewsLevelBand.INTERMEDIATE -> retro.titleYellow
    NewsLevelBand.ADVANCED -> retro.titleBerry
}

@Composable
private fun RetroProgressBar(fraction: Float, fill: Color, modifier: Modifier = Modifier) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(shape)
            .background(retro.panelInset)
            .border(1.5.dp, retro.ink, shape),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .background(fill),
        )
    }
}

// ------------------------------------------------------------- other tabs

private fun androidx.compose.foundation.lazy.LazyListScope.savedSectionContent(
    state: NewsUiState,
    onOpenArticle: (NewsArticle) -> Unit,
    onToggleSaved: (NewsArticle) -> Unit,
    onDownloadSaved: (NewsArticle) -> Unit,
) {
    val saved = state.savedList()
    if (saved.isEmpty()) {
        item(key = "empty_saved") {
            EmptyStateCard(
                title = if (state.searchQuery.isNotBlank()) stringResource(R.string.news_empty_search) else stringResource(R.string.news_empty_saved_title),
                body = if (state.searchQuery.isNotBlank()) stringResource(R.string.news_search_hint) else stringResource(R.string.news_empty_saved_body),
            )
        }
        return
    }
    if (state.hasSavedNeedingDownload()) {
        item(key = "saved_hint") {
            Text(
                text = stringResource(R.string.news_saved_download_hint),
                color = LocalRetroStyle.current.text,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 15.sp,
            )
        }
    }
    items(saved, key = { "saved_${it.id}" }) { article ->
        ArticleCard(
            article = article,
            state = state,
            onOpen = { onOpenArticle(article) },
            onToggleSaved = { onToggleSaved(article) },
            onDownload = { onDownloadSaved(article) },
            showDownloadAction = true,
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.historySectionContent(
    state: NewsUiState,
    onOpenArticle: (NewsArticle) -> Unit,
    onToggleSaved: (NewsArticle) -> Unit,
    onDownloadSaved: (NewsArticle) -> Unit,
) {
    val history = state.historyList()
    if (history.isEmpty()) {
        item(key = "empty_history") {
            EmptyStateCard(
                title = if (state.searchQuery.isNotBlank()) stringResource(R.string.news_empty_search) else stringResource(R.string.news_empty_history_title),
                body = if (state.searchQuery.isNotBlank()) stringResource(R.string.news_search_hint) else stringResource(R.string.news_empty_history_body),
            )
        }
        return
    }
    items(history, key = { "history_${it.id}" }) { article ->
        ArticleCard(
            article = article,
            state = state,
            onOpen = { onOpenArticle(article) },
            onToggleSaved = { onToggleSaved(article) },
            onDownload = { onDownloadSaved(article) },
            showDownloadAction = false,
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.wordsSectionContent(
    state: NewsUiState,
    onRemoveWord: (String) -> Unit,
) {
    val words = state.wordList()
    if (words.isEmpty()) {
        item(key = "empty_words") {
            EmptyStateCard(
                title = if (state.searchQuery.isNotBlank()) stringResource(R.string.news_empty_search) else stringResource(R.string.news_empty_words_title),
                body = if (state.searchQuery.isNotBlank()) stringResource(R.string.news_search_hint) else stringResource(R.string.news_empty_words_body),
            )
        }
        return
    }
    items(words, key = { "word_${it.id}" }) { word ->
        SavedWordCard(word = word, onRemove = { onRemoveWord(word.id) })
    }
}

@Composable
private fun SavedWordCard(word: SavedWord, onRemove: () -> Unit) {
    val retro = LocalRetroStyle.current
    val thaiContent = isRetroThaiLocale() || NewsLanguages.isThai(word.language)
    RetroWindow(
        titleBarColor = retro.titleTeal,
        modifier = Modifier.fillMaxWidth(),
        shadow = 3.dp,
        corner = 14.dp,
        titleBar = {
            Text(
                text = word.word,
                color = retro.titleInk,
                fontSize = 14.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (word.reading.isNotBlank() && word.reading != word.word) {
                Text(
                    text = word.reading,
                    color = retro.titleInk.copy(alpha = 0.85f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Spacer(Modifier.width(6.dp))
            }
            WindowControls(color = retro.titleInk.copy(alpha = 0.8f))
        },
        content = {
            Column(Modifier.padding(10.dp)) {
                if (word.meaning.isNotBlank()) {
                    Text(
                        text = word.meaning,
                        color = retro.text,
                        fontSize = 13.sp,
                        fontWeight = RetroTypography.weight(FontWeight.SemiBold, thaiContent),
                        lineHeight = RetroTypography.lineHeightSp(13f, 18f, thaiContent).sp,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                if (word.sentence.isNotBlank()) {
                    Text(
                        text = "“" + word.sentence + "”",
                        color = retro.textMuted,
                        fontSize = 12.sp,
                        lineHeight = RetroTypography.lineHeightSp(12f, 17f, thaiContent).sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                if (word.articleTitle.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.news_word_from_article, word.articleTitle),
                        color = retro.textHint,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                NewsActionButton(
                    label = stringResource(R.string.news_vocab_remove),
                    onClick = onRemove,
                    fill = retro.panelSoft,
                    textColor = retro.text,
                )
            }
        },
    )
}

// -------------------------------------------------------------- offline tab

/** Destructive offline-library actions that ask for confirmation first. */
private enum class OfflineClearAction { TEMP_CACHE, DOWNLOADED_ARTICLES, FEED_CACHE }

private fun androidx.compose.foundation.lazy.LazyListScope.offlineSectionContent(
    state: NewsUiState,
    onDownloadAllSaved: () -> Unit,
    onClearFeedCache: () -> Unit,
    onClearArticleCache: (Boolean) -> Unit,
    onOpenArticle: (NewsArticle) -> Unit,
    onToggleSaved: (NewsArticle) -> Unit,
    onDownloadSaved: (NewsArticle) -> Unit,
    onRefreshInfo: () -> Unit,
) {
    val info = state.offlineInfo
    item(key = "offline_summary") {
        OfflineSummaryCard(
            state = state,
            onDownloadAllSaved = onDownloadAllSaved,
            onClearFeedCache = onClearFeedCache,
            onClearArticleCache = onClearArticleCache,
        )
    }
    item(key = "offline_refresh") {
        NewsActionButton(
            label = stringResource(R.string.news_offline_refresh_info),
            onClick = onRefreshInfo,
            fill = LocalRetroStyle.current.titleYellow,
            textColor = LocalRetroStyle.current.titleInk,
        )
    }
    if (info.savedArticles == 0) {
        item(key = "offline_empty") {
            EmptyStateCard(
                title = stringResource(R.string.news_empty_saved_title),
                body = stringResource(R.string.news_offline_empty_body),
            )
        }
        return
    }
    item(key = "offline_saved_header") { DayHeader(label = stringResource(R.string.news_offline_saved_list)) }
    items(state.saved, key = { "offline_${it.id}" }) { article ->
        OfflineSavedRow(
            article = article,
            state = state,
            onOpen = { onOpenArticle(article) },
            onToggleSaved = { onToggleSaved(article) },
            onDownload = { onDownloadSaved(article) },
        )
    }
}

@Composable
private fun OfflineSummaryCard(
    state: NewsUiState,
    onDownloadAllSaved: () -> Unit,
    onClearFeedCache: () -> Unit,
    onClearArticleCache: (Boolean) -> Unit,
) {
    val retro = LocalRetroStyle.current
    val info = state.offlineInfo
    var pendingClear by remember { mutableStateOf<OfflineClearAction?>(null) }
    RetroWindow(
        titleBarColor = retro.titleTeal,
        modifier = Modifier.fillMaxWidth(),
        shadow = 3.dp,
        corner = 14.dp,
        titleBar = {
            Text(
                text = stringResource(R.string.news_offline_title).uppercase(),
                color = retro.titleInk,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.weight(1f),
            )
            WindowControls(color = retro.titleInk.copy(alpha = 0.8f))
        },
        content = {
            Column(Modifier.padding(10.dp)) {
                val thai = isRetroThaiLocale()
                Text(
                    text = stringResource(R.string.news_offline_intro),
                    color = retro.text,
                    fontSize = 12.sp,
                    lineHeight = RetroTypography.lineHeightSp(12f, 17f, thai).sp,
                )
                Spacer(Modifier.height(8.dp))
                OfflineStatRow(
                    stringResource(R.string.news_offline_stat_feeds, info.cachedFeeds, formatBytes(info.feedCacheBytes)),
                )
                OfflineStatRow(
                    stringResource(R.string.news_offline_stat_articles, info.cachedArticles, formatBytes(info.articleCacheBytes)),
                )
                OfflineStatRow(
                    stringResource(R.string.news_offline_stat_saved, info.savedArticlesWithBody, info.savedArticles),
                )
                OfflineStatRow(
                    stringResource(R.string.news_offline_stat_words, info.savedWords),
                )
                OfflineStatRow(
                    stringResource(R.string.news_offline_stat_total, formatBytes(info.totalBytes)),
                )
                val report = state.offlineReport
                if (report != null) {
                    Spacer(Modifier.height(6.dp))
                    val reportText = when {
                        report.attempted == 0 -> stringResource(R.string.news_offline_nothing_to_download)
                        report.failed > 0 -> stringResource(R.string.news_offline_report_partial, report.downloaded, report.attempted, report.failed)
                        else -> stringResource(R.string.news_offline_report_done, report.downloaded)
                    }
                    Text(
                        text = reportText,
                        color = if (report.failed > 0) retro.danger else retro.text,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 15.sp,
                    )
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val downloadableMissing = state.offlineDownloadableCount()
                    NewsActionButton(
                        label = if (state.downloadingSaved) {
                            stringResource(R.string.news_downloading)
                        } else {
                            stringResource(R.string.news_offline_download_saved, downloadableMissing)
                        },
                        onClick = onDownloadAllSaved,
                        enabled = !state.downloadingSaved && downloadableMissing > 0,
                        fill = retro.titleYellow,
                        textColor = retro.titleInk,
                    )
                    NewsActionButton(
                        label = stringResource(R.string.news_offline_clear_temp),
                        onClick = { pendingClear = OfflineClearAction.TEMP_CACHE },
                        fill = retro.panelSoft,
                        textColor = retro.text,
                        enabled = info.cachedArticles > 0,
                    )
                    NewsActionButton(
                        label = stringResource(R.string.news_offline_clear_downloads),
                        onClick = { pendingClear = OfflineClearAction.DOWNLOADED_ARTICLES },
                        fill = retro.titleBerry,
                        textColor = retro.titleInk,
                        enabled = info.cachedArticles > 0 || info.savedArticlesWithBody > 0,
                    )
                    NewsActionButton(
                        label = stringResource(R.string.news_offline_clear_feeds),
                        onClick = { pendingClear = OfflineClearAction.FEED_CACHE },
                        fill = retro.panelSoft,
                        textColor = retro.text,
                        enabled = info.cachedFeeds > 0,
                    )
                }
            }
        },
    )
    val clearAction = pendingClear
    if (clearAction != null) {
        val clearLabel = stringResource(
            when (clearAction) {
                OfflineClearAction.TEMP_CACHE -> R.string.news_offline_clear_temp
                OfflineClearAction.DOWNLOADED_ARTICLES -> R.string.news_offline_clear_downloads
                OfflineClearAction.FEED_CACHE -> R.string.news_offline_clear_feeds
            },
        )
        RetroAlertDialog(
            title = clearLabel,
            message = stringResource(R.string.news_offline_intro),
            confirmLabel = clearLabel,
            onConfirm = {
                pendingClear = null
                when (clearAction) {
                    OfflineClearAction.TEMP_CACHE -> onClearArticleCache(true)
                    OfflineClearAction.DOWNLOADED_ARTICLES -> onClearArticleCache(false)
                    OfflineClearAction.FEED_CACHE -> onClearFeedCache()
                }
            },
            onDismiss = { pendingClear = null },
            dismissLabel = stringResource(R.string.news_cancel),
            titleBarColor = retro.titleOrange,
            confirmFill = retro.titleBerry,
            confirmTextColor = retro.titleInk,
        )
    }
}

@Composable
private fun OfflineStatRow(text: String) {
    val retro = LocalRetroStyle.current
    Text(
        text = text,
        color = retro.textMuted,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 18.sp,
    )
}

@Composable
private fun OfflineSavedRow(
    article: NewsArticle,
    state: NewsUiState,
    onOpen: () -> Unit,
    onToggleSaved: () -> Unit,
    onDownload: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val isEasy = state.isOfflineDownloadable(article)
    val needsDownload = !article.hasBody && isEasy
    val thaiContent = isRetroThaiLocale() || NewsLanguages.isThai(article.language)
    RetroWindow(
        titleBarColor = if (needsDownload) retro.titleOrange else retro.titleYellow,
        modifier = Modifier.fillMaxWidth(),
        shadow = 3.dp,
        corner = 14.dp,
        titleBar = {
            Text(
                text = article.sourceName.uppercase(),
                color = retro.titleInk,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.7.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            WindowControls(color = retro.titleInk.copy(alpha = 0.8f))
        },
        content = {
            Column(Modifier.padding(10.dp)) {
                Text(
                    text = article.title,
                    color = retro.text,
                    fontSize = 14.sp,
                    fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thaiContent),
                    lineHeight = RetroTypography.lineHeightSp(14f, 19f, thaiContent).sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(role = Role.Button, onClick = onOpen),
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (article.hasBody) {
                        RetroPill(stringResource(R.string.news_offline_ready), fill = retro.panelSoft, textColor = retro.textMuted)
                    } else if (isEasy) {
                        // RSS/custom-feed items cannot be fetched from the
                        // publisher page; only easy-source articles show the
                        // actionable "Needs download" state.
                        RetroPill(stringResource(R.string.news_offline_missing), fill = retro.titleOrange, textColor = retro.titleInk)
                    }
                    if (needsDownload) {
                        RetroChip(
                            label = stringResource(R.string.news_download),
                            selected = false,
                            onClick = onDownload,
                            fill = retro.titleYellow,
                            textColor = retro.titleInk,
                        )
                    }
                    RetroChip(
                        label = stringResource(R.string.news_toolbar_unsave),
                        selected = false,
                        onClick = onToggleSaved,
                        fill = retro.panelSoft,
                        textColor = retro.text,
                    )
                    RetroChip(
                        label = stringResource(R.string.news_read_more),
                        selected = true,
                        onClick = onOpen,
                    )
                }
            }
        },
    )
}

// ------------------------------------------------------------- empty & dialog

@Composable
private fun EmptyStateCard(title: String, body: String) {
    val retro = LocalRetroStyle.current
    RetroWindow(
        titleBarColor = retro.titleYellow,
        modifier = Modifier.fillMaxWidth(),
        shadow = 3.dp,
        corner = 14.dp,
        titleBar = {
            Text(
                text = stringResource(R.string.news_kicker).uppercase(),
                color = retro.titleInk,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.weight(1f),
            )
            WindowControls(color = retro.titleInk.copy(alpha = 0.8f))
        },
        content = {
            Column(Modifier.padding(14.dp)) {
                Text(
                    text = title,
                    color = retro.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Black,
                    lineHeight = 21.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = body,
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        },
    )
}

@Composable
private fun AddSourceDialog(
    onDismiss: () -> Unit,
    onAdd: (String, String, String) -> Unit,
    initialLanguage: String = "ja",
) {
    val retro = LocalRetroStyle.current
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var language by remember {
        mutableStateOf(initialLanguage.takeIf { it in NewsLanguages.customFeedChoices } ?: "ja")
    }
    var invalid by remember { mutableStateOf<NewsFeedUrlRules.UrlProblem?>(null) }
    var missingName by remember { mutableStateOf(false) }
    fun submit() {
        val trimmedName = name.trim()
        val trimmedUrl = url.trim()
        missingName = trimmedName.isBlank()
        val problem = NewsFeedUrlRules.urlProblem(trimmedUrl)
        invalid = problem
        if (!missingName && problem == null) onAdd(trimmedName, trimmedUrl, language)
    }
    RetroDialogWindow(
        title = stringResource(R.string.news_add_feed_title),
        onDismiss = onDismiss,
        titleBarColor = retro.titleYellow,
        iconRes = R.drawable.ic_add,
        footer = {
            RetroSupportButton(
                text = stringResource(R.string.news_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            RetroSupportButton(
                text = stringResource(R.string.news_add_feed_confirm),
                onClick = ::submit,
                primary = true,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Text(
            text = stringResource(R.string.news_add_feed_hint),
            color = retro.textMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        RetroInputField(
            value = name,
            onValueChange = { name = it; missingName = false },
            placeholder = stringResource(R.string.news_add_feed_name),
            modifier = Modifier.fillMaxWidth(),
            keyboardType = KeyboardType.Text,
        )
        RetroInputField(
            value = url,
            onValueChange = { url = it; invalid = null },
            placeholder = stringResource(R.string.news_add_feed_url),
            modifier = Modifier.fillMaxWidth(),
            keyboardType = KeyboardType.Uri,
            onImeAction = { submit() },
        )
        // Feed language drives tokenizer/pinyin hints, lookup and read-aloud;
        // custom Chinese, Korean, Thai and English feeds select their language here.
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            NewsLanguages.customFeedChoices.forEach { code ->
                val label = when (code) {
                    "ja" -> stringResource(R.string.reader_language_ja)
                    "zh" -> stringResource(R.string.reader_language_zh)
                    "zh-Hant" -> stringResource(R.string.reader_language_zh_hant)
                    "ko" -> stringResource(R.string.reader_language_ko)
                    "en" -> stringResource(R.string.reader_language_en)
                    "th" -> stringResource(R.string.reader_language_th)
                    else -> code
                }
                RetroChip(
                    label = label,
                    selected = language == code,
                    onClick = { language = code },
                )
            }
        }
        when {
            invalid == NewsFeedUrlRules.UrlProblem.INSECURE_PUBLIC -> Text(
                text = stringResource(R.string.news_feed_https_only),
                color = retro.danger,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 17.sp,
            )
            missingName || invalid != null -> Text(
                text = stringResource(R.string.news_feed_invalid),
                color = retro.danger,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 17.sp,
            )
        }
    }
}
