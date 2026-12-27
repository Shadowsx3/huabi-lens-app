package com.huabi.lens.ui.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.huabi.lens.R
import com.huabi.lens.reader.Chapter
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroInputField

/**
 * Quick page/chapter jump dialog for very large books (hundreds/thousands of
 * pages). Offers a slider, numeric page entry, fast -50/-10/+10/+50 steps and
 * a scrollable chapter list. Works identically for text and image books.
 */
@Composable
fun ReaderJumpDialog(
    totalPages: Int,
    currentPage: Int,
    chapters: List<Chapter>,
    onJump: (Int) -> Unit,
    onDismiss: () -> Unit,
    bookmarks: List<Int> = emptyList(),
) {
    if (totalPages <= 0) return
    val retro = LocalRetroStyle.current
    val startPage = ReaderJump.sliderForPage(currentPage, totalPages).toInt()
        .coerceIn(0, totalPages - 1)
    var selectedPage by remember(totalPages, currentPage) { mutableIntStateOf(startPage) }
    var input by remember(totalPages, currentPage) { mutableStateOf((startPage + 1).toString()) }
    val jumpableChapters = remember(chapters, totalPages) {
        ReaderJump.jumpChapters(chapters, totalPages)
    }

    fun select(page: Int) {
        val clamped = page.coerceIn(0, totalPages - 1)
        selectedPage = clamped
        input = (clamped + 1).toString()
    }

    fun jumpFromInput() {
        val target = ReaderJump.parsePageInput(input, totalPages)
            ?: selectedPage.coerceIn(0, totalPages - 1)
        onJump(target)
        onDismiss()
    }

    Dialog(onDismissRequest = onDismiss) {
        ReaderWindow(
            titleBarColor = retro.titlePink,
            modifier = Modifier.fillMaxWidth(),
            titleBar = {
                Text(
                    text = stringResource(R.string.reader_jump_title),
                    color = retro.titleInk,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                ReaderChipButton(
                    text = stringResource(R.string.reader_lookup_close),
                    onClick = onDismiss,
                    fill = retro.panel,
                    textColor = retro.text,
                )
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.reader_page_label, selectedPage + 1, totalPages),
                    color = retro.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (totalPages > 1) {
                    Slider(
                        value = ReaderJump.sliderForPage(selectedPage, totalPages),
                        onValueChange = { value ->
                            select(ReaderJump.pageFromSlider(value, totalPages))
                        },
                        valueRange = ReaderJump.sliderRange(totalPages),
                        colors = SliderDefaults.colors(
                            thumbColor = retro.accent,
                            activeTrackColor = retro.accent,
                            inactiveTrackColor = retro.panelInset,
                            activeTickColor = retro.ink,
                            inactiveTickColor = retro.divider,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    JumpStepButton(stringResource(R.string.reader_jump_minus_50), -50, selectedPage, totalPages, Modifier.weight(1f)) { select(it) }
                    JumpStepButton(stringResource(R.string.reader_jump_minus_10), -10, selectedPage, totalPages, Modifier.weight(1f)) { select(it) }
                    JumpStepButton(stringResource(R.string.reader_jump_plus_10), 10, selectedPage, totalPages, Modifier.weight(1f)) { select(it) }
                    JumpStepButton(stringResource(R.string.reader_jump_plus_50), 50, selectedPage, totalPages, Modifier.weight(1f)) { select(it) }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RetroInputField(
                        value = input,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }.take(7)
                            input = digits
                            digits.toIntOrNull()?.let { number ->
                                if (number >= 1) {
                                    selectedPage = (number - 1).coerceIn(0, totalPages - 1)
                                }
                            }
                        },
                        placeholder = stringResource(R.string.reader_jump_page_number),
                        modifier = Modifier.weight(1f),
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                        onImeAction = { jumpFromInput() },
                    )
                    ReaderActionButton(
                        text = stringResource(R.string.reader_jump_go),
                        onClick = { jumpFromInput() },
                        compact = true,
                    )
                }
                val bookmarkPages = remember(bookmarks, totalPages) {
                    bookmarks.filter { it in 0 until totalPages }.distinct().sorted()
                }
                if (bookmarkPages.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.reader_jump_bookmarks),
                        color = retro.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 120.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(items = bookmarkPages, key = { page -> "bm:$page" }) { marked ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        onJump(marked)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.reader_page_label, marked + 1, totalPages),
                                    color = retro.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = stringResource(R.string.reader_jump_chapter_page, marked + 1),
                                    color = retro.textMuted,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                if (jumpableChapters.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.reader_jump_chapters),
                        color = retro.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(
                            items = jumpableChapters,
                            key = { chapter -> "${chapter.index}:${chapter.startPage}:${chapter.title}" },
                        ) { chapter ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        onJump(ReaderJump.chapterStartPage(chapter, totalPages))
                                        onDismiss()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = chapter.title,
                                    color = retro.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = stringResource(
                                        R.string.reader_jump_chapter_page,
                                        ReaderJump.chapterStartPage(chapter, totalPages) + 1,
                                    ),
                                    color = retro.textMuted,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JumpStepButton(
    label: String,
    delta: Int,
    currentPage: Int,
    totalPages: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    val target = ReaderJump.stepPage(currentPage, delta, totalPages)
    ReaderChipButton(
        text = label,
        onClick = { onSelect(target) },
        enabled = target != currentPage,
        modifier = modifier,
    )
}
