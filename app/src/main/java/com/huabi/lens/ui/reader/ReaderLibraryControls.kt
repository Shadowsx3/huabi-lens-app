package com.huabi.lens.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.reader.BookFormat
import com.huabi.lens.reader.library.FolderCounts
import com.huabi.lens.reader.library.FolderFilter
import com.huabi.lens.reader.library.LibraryFilter
import com.huabi.lens.reader.library.LibraryFolder
import com.huabi.lens.reader.library.LibrarySort
import com.huabi.lens.reader.library.ReadingStatus
import com.huabi.lens.reader.library.TagCount
import com.huabi.lens.ui.retro.LocalRetroStyle

private val FORMAT_OPTIONS = listOf(
    BookFormat.EPUB,
    BookFormat.PDF,
    BookFormat.TEXT,
    BookFormat.ARCHIVE,
    BookFormat.IMAGES,
)

@Composable
internal fun LibrarySearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(8.dp)
    val searchCd = stringResource(R.string.library_search_cd)
    BasicTextField(
        value = query,
        onValueChange = { if (it.length <= 120) onQueryChange(it) },
        singleLine = true,
        textStyle = TextStyle(
            color = retro.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        ),
        cursorBrush = SolidColor(retro.accent),
        modifier = modifier
            .height(46.dp)
            .semantics { contentDescription = searchCd },
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .background(retro.panelInset)
                    .border(1.5.dp, retro.ink, shape)
                    .padding(start = 10.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            text = stringResource(R.string.library_search_hint),
                            color = retro.textHint,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
                if (query.isNotEmpty()) {
                    val clearCd = stringResource(R.string.library_search_clear)
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(role = Role.Button) { onQueryChange("") }
                            .semantics { contentDescription = clearCd },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "\u00D7",
                            color = retro.textMuted,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        },
    )
}

@Composable
internal fun LibrarySearchRow(
    filter: LibraryFilter,
    filtersOpen: Boolean,
    onQueryChange: (String) -> Unit,
    onToggleFilters: () -> Unit,
    onOrganize: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LibrarySearchField(
            query = filter.query,
            onQueryChange = onQueryChange,
            modifier = Modifier.weight(1f),
        )
        val activeCount = filter.activeFilterCount
        ReaderChipButton(
            text = if (activeCount > 0) {
                stringResource(R.string.library_filters_count, activeCount)
            } else {
                stringResource(R.string.library_filters)
            },
            onClick = onToggleFilters,
            selected = filtersOpen,
        )
        ReaderChipButton(
            text = stringResource(R.string.library_organize),
            onClick = onOrganize,
            fill = retro.panel,
            textColor = retro.text,
        )
    }
}

@Composable
internal fun LibraryFolderStrip(
    folders: List<LibraryFolder>,
    counts: FolderCounts,
    selected: FolderFilter,
    onSelect: (FolderFilter) -> Unit,
) {
    if (folders.isEmpty()) return
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "folder_all") {
            ReaderChipButton(
                text = stringResource(
                    R.string.library_folder_chip_count,
                    stringResource(R.string.library_folder_all),
                    counts.total,
                ),
                onClick = { onSelect(FolderFilter.All) },
                selected = selected == FolderFilter.All,
            )
        }
        items(items = folders, key = { "folder_${it.id}" }) { folder ->
            val isSelected = selected is FolderFilter.Folder && selected.folderId == folder.id
            ReaderChipButton(
                text = stringResource(
                    R.string.library_folder_chip_count,
                    folder.name,
                    counts.byFolder[folder.id] ?: 0,
                ),
                onClick = { onSelect(FolderFilter.Folder(folder.id)) },
                selected = isSelected,
            )
        }
        item(key = "folder_unfiled") {
            ReaderChipButton(
                text = stringResource(
                    R.string.library_folder_chip_count,
                    stringResource(R.string.library_folder_unfiled),
                    counts.unfiled,
                ),
                onClick = { onSelect(FolderFilter.Unfiled) },
                selected = selected == FolderFilter.Unfiled,
            )
        }
    }
}

@Composable
private fun FilterSectionLabel(text: String) {
    val retro = LocalRetroStyle.current
    Text(
        text = text,
        color = retro.textMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun formatLabel(format: BookFormat): String = stringResource(
    when (format) {
        BookFormat.EPUB -> R.string.reader_format_epub
        BookFormat.PDF -> R.string.reader_format_pdf
        BookFormat.TEXT -> R.string.reader_format_text
        BookFormat.ARCHIVE -> R.string.reader_format_archive
        BookFormat.IMAGES -> R.string.reader_format_images
    },
)

@Composable
internal fun LibraryFilterPanel(
    filter: LibraryFilter,
    tagCounts: List<TagCount>,
    onFilterChange: (LibraryFilter) -> Unit,
    onClear: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panelSoft)
            .border(1.5.dp, retro.ink, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        FilterSectionLabel(stringResource(R.string.library_filter_format))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item(key = "format_all") {
                ReaderChipButton(
                    text = stringResource(R.string.library_format_all),
                    onClick = { onFilterChange(filter.copy(format = null)) },
                    selected = filter.format == null,
                )
            }
            items(items = FORMAT_OPTIONS, key = { "format_${it.name}" }) { format ->
                ReaderChipButton(
                    text = formatLabel(format),
                    onClick = {
                        onFilterChange(
                            filter.copy(format = if (filter.format == format) null else format),
                        )
                    },
                    selected = filter.format == format,
                )
            }
        }

        FilterSectionLabel(stringResource(R.string.library_filter_status))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item(key = "status_any") {
                ReaderChipButton(
                    text = stringResource(R.string.library_status_any),
                    onClick = { onFilterChange(filter.copy(status = ReadingStatus.ANY)) },
                    selected = filter.status == ReadingStatus.ANY,
                )
            }
            item(key = "status_not_started") {
                ReaderChipButton(
                    text = stringResource(R.string.library_status_not_started),
                    onClick = { onFilterChange(filter.copy(status = ReadingStatus.NOT_STARTED)) },
                    selected = filter.status == ReadingStatus.NOT_STARTED,
                )
            }
            item(key = "status_reading") {
                ReaderChipButton(
                    text = stringResource(R.string.library_status_reading),
                    onClick = { onFilterChange(filter.copy(status = ReadingStatus.READING)) },
                    selected = filter.status == ReadingStatus.READING,
                )
            }
            item(key = "status_finished") {
                ReaderChipButton(
                    text = stringResource(R.string.library_status_finished),
                    onClick = { onFilterChange(filter.copy(status = ReadingStatus.FINISHED)) },
                    selected = filter.status == ReadingStatus.FINISHED,
                )
            }
        }

        FilterSectionLabel(stringResource(R.string.library_filter_sort))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item(key = "sort_recent") {
                ReaderChipButton(
                    text = stringResource(R.string.library_sort_recent),
                    onClick = { onFilterChange(filter.copy(sort = LibrarySort.RECENT)) },
                    selected = filter.sort == LibrarySort.RECENT,
                )
            }
            item(key = "sort_title") {
                ReaderChipButton(
                    text = stringResource(R.string.library_sort_title),
                    onClick = { onFilterChange(filter.copy(sort = LibrarySort.TITLE)) },
                    selected = filter.sort == LibrarySort.TITLE,
                )
            }
            item(key = "sort_author") {
                ReaderChipButton(
                    text = stringResource(R.string.library_sort_author),
                    onClick = { onFilterChange(filter.copy(sort = LibrarySort.AUTHOR)) },
                    selected = filter.sort == LibrarySort.AUTHOR,
                )
            }
            item(key = "sort_progress") {
                ReaderChipButton(
                    text = stringResource(R.string.library_sort_progress),
                    onClick = { onFilterChange(filter.copy(sort = LibrarySort.PROGRESS)) },
                    selected = filter.sort == LibrarySort.PROGRESS,
                )
            }
        }

        if (tagCounts.isNotEmpty()) {
            FilterSectionLabel(stringResource(R.string.library_filter_tag))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item(key = "tag_all") {
                    ReaderChipButton(
                        text = stringResource(R.string.library_tag_all),
                        onClick = { onFilterChange(filter.copy(tag = null)) },
                        selected = filter.tag == null,
                    )
                }
                items(
                    items = tagCounts,
                    key = { "tag_${it.tag.lowercase()}" },
                ) { tagCount ->
                    val selected = filter.tag?.equals(tagCount.tag, ignoreCase = true) == true
                    ReaderChipButton(
                        text = stringResource(R.string.library_tag_chip, tagCount.tag),
                        onClick = {
                            onFilterChange(filter.copy(tag = if (selected) null else tagCount.tag))
                        },
                        selected = selected,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            ReaderChipButton(
                text = stringResource(R.string.library_clear_filters),
                onClick = onClear,
                enabled = filter.hasAnyControlChanged,
                fill = retro.panel,
                textColor = retro.text,
            )
        }
    }
}

@Composable
internal fun LibraryNoResultsCard(onClear: () -> Unit) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panelSoft)
            .border(1.5.dp, retro.ink, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.library_no_results_title),
            color = retro.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.library_no_results_body),
            color = retro.textMuted,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        Spacer(Modifier.height(4.dp))
        ReaderChipButton(
            text = stringResource(R.string.library_clear_filters),
            onClick = onClear,
            fill = retro.accent,
            textColor = com.huabi.lens.ui.retro.onFillInk(retro.accent),
        )
    }
}
