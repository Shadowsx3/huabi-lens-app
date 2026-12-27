package com.huabi.lens.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.huabi.lens.R
import com.huabi.lens.reader.library.FolderOpError
import com.huabi.lens.reader.library.FolderOpResult
import com.huabi.lens.reader.library.LibraryCatalog
import com.huabi.lens.reader.library.LibraryEntry
import com.huabi.lens.reader.library.LibraryFolder
import com.huabi.lens.reader.library.LibraryManagement
import com.huabi.lens.reader.library.LibraryMetadataOps
import com.huabi.lens.reader.library.LibraryMetadataRules
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroInputField

@Composable
private fun LibraryDialogFrame(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val retro = LocalRetroStyle.current
    Dialog(onDismissRequest = onDismiss) {
        ReaderWindow(
            titleBarColor = retro.titlePink,
            modifier = Modifier.fillMaxWidth(),
            titleBar = {
                Text(
                    text = title,
                    color = retro.titleInk,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                ReaderChipButton(
                    text = stringResource(R.string.library_close),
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
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun DialogActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    fill: androidx.compose.ui.graphics.Color? = null,
    textColor: androidx.compose.ui.graphics.Color? = null,
) {
    val retro = LocalRetroStyle.current
    ReaderChipButton(
        text = text,
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        selected = selected,
        fill = fill,
        textColor = textColor,
    )
}

@Composable
internal fun LibraryRowActionsDialog(
    entry: LibraryEntry,
    onRename: () -> Unit,
    onEditTags: () -> Unit,
    onMoveToFolder: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    LibraryDialogFrame(
        title = stringResource(R.string.library_actions_title),
        onDismiss = onDismiss,
    ) {
        Text(
            text = entry.title,
            color = retro.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        DialogActionButton(
            text = stringResource(R.string.library_rename),
            onClick = onRename,
        )
        DialogActionButton(
            text = stringResource(R.string.library_edit_tags),
            onClick = onEditTags,
        )
        DialogActionButton(
            text = stringResource(R.string.library_move_folder),
            onClick = onMoveToFolder,
        )
        DialogActionButton(
            text = stringResource(R.string.library_remove_action),
            onClick = onRemove,
            fill = retro.danger,
            textColor = com.huabi.lens.ui.retro.onFillInk(retro.danger),
        )
        DialogActionButton(
            text = stringResource(R.string.library_cancel),
            onClick = onDismiss,
            fill = retro.panel,
            textColor = retro.text,
        )
    }
}

@Composable
internal fun RenameBookDialog(
    entry: LibraryEntry,
    onRename: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    var title by remember(entry.id) { mutableStateOf(entry.title) }
    LibraryDialogFrame(
        title = stringResource(R.string.library_rename_title),
        onDismiss = onDismiss,
    ) {
        RetroInputField(
            value = title,
            onValueChange = { title = it.replace('\n', ' ').take(LibraryMetadataRules.MAX_TITLE_LENGTH) },
            placeholder = stringResource(R.string.library_rename_hint),
            modifier = Modifier.fillMaxWidth(),
        )
        if (entry.isRenamed) {
            Text(
                text = stringResource(R.string.library_rename_original, entry.originalTitle),
                color = retro.textMuted,
                fontSize = 11.sp,
            )
            DialogActionButton(
                text = stringResource(R.string.library_rename_reset),
                onClick = { onRename(entry.originalTitle) },
                fill = retro.panelSoft,
                textColor = retro.text,
            )
        }
        Text(
            text = stringResource(R.string.library_rename_body),
            color = retro.textMuted,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DialogActionButton(
                text = stringResource(R.string.library_save),
                onClick = { onRename(title) },
                modifier = Modifier.weight(1f),
                enabled = title.isNotBlank(),
            )
            DialogActionButton(
                text = stringResource(R.string.library_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                fill = retro.panel,
                textColor = retro.text,
            )
        }
    }
}

@Composable
internal fun EditTagsDialog(
    entry: LibraryEntry,
    allEntries: List<LibraryEntry>,
    onSave: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    var tags by remember(entry.id) { mutableStateOf(entry.tags) }
    var input by remember(entry.id) { mutableStateOf("") }
    var limitReached by remember(entry.id) { mutableStateOf(false) }

    fun addTag(raw: String) {
        val normalized = LibraryMetadataRules.normalizeTag(raw) ?: return
        if (tags.any { it.equals(normalized, ignoreCase = true) }) {
            input = ""
            return
        }
        if (tags.size >= LibraryMetadataRules.MAX_TAGS_PER_BOOK) {
            limitReached = true
            return
        }
        tags = tags + normalized
        input = ""
        limitReached = false
    }

    val suggestions = remember(allEntries, tags, input) {
        LibraryCatalog.tagSuggestions(allEntries, input, exclude = tags)
    }

    LibraryDialogFrame(
        title = stringResource(R.string.library_tags_title, entry.title),
        onDismiss = onDismiss,
    ) {
        if (tags.isEmpty()) {
            Text(
                text = stringResource(R.string.library_tags_empty),
                color = retro.textMuted,
                fontSize = 12.sp,
            )
        } else {
            for (tag in tags) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.library_tag_chip, tag),
                        color = retro.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ReaderChipButton(
                        text = stringResource(R.string.library_tags_remove),
                        onClick = {
                            tags = tags.filterNot { it.equals(tag, ignoreCase = true) }
                            limitReached = false
                        },
                        fill = retro.soft(retro.danger),
                        textColor = retro.onSoft(retro.danger),
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RetroInputField(
                value = input,
                onValueChange = { input = it.replace('\n', ' ').take(LibraryMetadataRules.MAX_TAG_LENGTH + 4) },
                placeholder = stringResource(R.string.library_tags_input_hint),
                modifier = Modifier.weight(1f),
                onImeAction = { if (input.isNotBlank() && !limitReached) addTag(input) },
            )
            ReaderChipButton(
                text = stringResource(R.string.library_tags_add),
                onClick = { addTag(input) },
                enabled = input.isNotBlank() && !limitReached,
                fill = retro.accent,
                textColor = com.huabi.lens.ui.retro.onFillInk(retro.accent),
            )
        }
        if (limitReached) {
            Text(
                text = stringResource(
                    R.string.library_tags_limit,
                    LibraryMetadataRules.MAX_TAGS_PER_BOOK,
                ),
                color = retro.danger,
                fontSize = 11.sp,
            )
        }
        if (suggestions.isNotEmpty()) {
            Text(
                text = stringResource(R.string.library_tags_suggestions),
                color = retro.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(items = suggestions, key = { it.lowercase() }) { suggestion ->
                    ReaderChipButton(
                        text = stringResource(R.string.library_tag_chip, suggestion),
                        onClick = { addTag(suggestion) },
                        fill = retro.panelSoft,
                        textColor = retro.text,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DialogActionButton(
                text = stringResource(R.string.library_save),
                onClick = { onSave(tags) },
                modifier = Modifier.weight(1f),
            )
            DialogActionButton(
                text = stringResource(R.string.library_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                fill = retro.panel,
                textColor = retro.text,
            )
        }
    }
}

@Composable
internal fun MoveToFolderDialog(
    entry: LibraryEntry,
    folders: List<LibraryFolder>,
    onSelectFolder: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    LibraryDialogFrame(
        title = stringResource(R.string.library_move_title),
        onDismiss = onDismiss,
    ) {
        Text(
            text = entry.title,
            color = retro.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val current = entry.folderName
        if (current != null) {
            Text(
                text = stringResource(R.string.library_move_current, current),
                color = retro.textMuted,
                fontSize = 11.sp,
            )
        }
        if (folders.isEmpty()) {
            Text(
                text = stringResource(R.string.library_move_hint_empty),
                color = retro.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
        DialogActionButton(
            text = stringResource(R.string.library_folder_unfiled),
            onClick = { onSelectFolder(null) },
            selected = entry.folderId == null,
        )
        for (folder in folders) {
            DialogActionButton(
                text = folder.name,
                onClick = { onSelectFolder(folder.id) },
                selected = entry.folderId == folder.id,
            )
        }
        DialogActionButton(
            text = stringResource(R.string.library_cancel),
            onClick = onDismiss,
            fill = retro.panel,
            textColor = retro.text,
        )
    }
}

@Composable
private fun folderErrorText(error: FolderOpError): String = when (error) {
    FolderOpError.EMPTY_NAME -> stringResource(R.string.library_error_empty_folder_name)
    FolderOpError.NAME_TOO_LONG -> stringResource(
        R.string.library_error_folder_name_long,
        LibraryMetadataRules.MAX_FOLDER_NAME_LENGTH,
    )
    FolderOpError.DUPLICATE_NAME -> stringResource(R.string.library_error_folder_duplicate)
    FolderOpError.LIMIT -> stringResource(R.string.library_error_folder_limit)
    FolderOpError.NOT_FOUND -> stringResource(R.string.library_error_folder_missing)
}

@Composable
internal fun ManageFoldersDialog(
    management: LibraryManagement,
    entries: List<LibraryEntry>,
    onReplace: (LibraryManagement) -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val counts = remember(entries) { LibraryCatalog.folderCounts(entries) }
    var newName by remember { mutableStateOf("") }
    var renameTargetId by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<FolderOpError?>(null) }
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }

    fun applyResult(result: FolderOpResult) {
        if (result.error != null) {
            error = result.error
        } else {
            error = null
            onReplace(result.management)
        }
    }

    LibraryDialogFrame(
        title = stringResource(R.string.library_manage_title),
        onDismiss = onDismiss,
    ) {
        val pendingDelete = pendingDeleteId?.let { id -> management.folders.firstOrNull { it.id == id } }
        if (pendingDelete != null) {
            val confirmShape = RoundedCornerShape(10.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(confirmShape)
                    .background(retro.panelInset)
                    .border(1.5.dp, retro.ink, confirmShape)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.library_manage_delete_confirm_title, pendingDelete.name),
                    color = retro.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.library_manage_delete_confirm_body),
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DialogActionButton(
                        text = stringResource(R.string.library_manage_delete_confirm),
                        onClick = {
                            applyResult(LibraryMetadataOps.deleteFolder(management, pendingDelete.id))
                            pendingDeleteId = null
                            if (renameTargetId == pendingDelete.id) renameTargetId = null
                        },
                        modifier = Modifier.weight(1f),
                        fill = retro.danger,
                        textColor = com.huabi.lens.ui.retro.onFillInk(retro.danger),
                    )
                    DialogActionButton(
                        text = stringResource(R.string.library_cancel),
                        onClick = { pendingDeleteId = null },
                        modifier = Modifier.weight(1f),
                        fill = retro.panel,
                        textColor = retro.text,
                    )
                }
            }
        }

        val renameTarget = renameTargetId?.let { id -> management.folders.firstOrNull { it.id == id } }
        if (renameTarget != null) {
            RetroInputField(
                value = renameText,
                onValueChange = {
                    renameText = it.replace('\n', ' ').take(LibraryMetadataRules.MAX_FOLDER_NAME_LENGTH + 8)
                    error = null
                },
                placeholder = stringResource(R.string.library_manage_edit_name_hint),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DialogActionButton(
                    text = stringResource(R.string.library_manage_save_name),
                    onClick = {
                        val result = LibraryMetadataOps.renameFolder(management, renameTarget.id, renameText)
                        applyResult(result)
                        if (result.ok) {
                            renameTargetId = null
                            renameText = ""
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = renameText.isNotBlank(),
                )
                DialogActionButton(
                    text = stringResource(R.string.library_cancel),
                    onClick = {
                        renameTargetId = null
                        renameText = ""
                        error = null
                    },
                    modifier = Modifier.weight(1f),
                    fill = retro.panel,
                    textColor = retro.text,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RetroInputField(
                    value = newName,
                    onValueChange = {
                        newName = it.replace('\n', ' ').take(LibraryMetadataRules.MAX_FOLDER_NAME_LENGTH + 8)
                        error = null
                    },
                    placeholder = stringResource(R.string.library_manage_new_folder_hint),
                    modifier = Modifier.weight(1f),
                )
                ReaderChipButton(
                    text = stringResource(R.string.library_manage_create),
                    onClick = {
                        val result = LibraryMetadataOps.createFolder(management, newName)
                        applyResult(result)
                        if (result.ok) newName = ""
                    },
                    enabled = newName.isNotBlank(),
                    fill = retro.accent,
                    textColor = com.huabi.lens.ui.retro.onFillInk(retro.accent),
                )
            }
        }

        val currentError = error
        if (currentError != null) {
            Text(
                text = folderErrorText(currentError),
                color = retro.danger,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        Text(
            text = stringResource(R.string.library_manage_folders),
            color = retro.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
        if (management.folders.isEmpty()) {
            Text(
                text = stringResource(R.string.library_manage_no_folders),
                color = retro.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        } else {
            for (folder in management.folders) {
                val count = counts.byFolder[folder.id] ?: 0
                val shape = RoundedCornerShape(10.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(retro.panelSoft)
                        .border(1.5.dp, retro.ink, shape)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = folder.name,
                            color = retro.text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.library_manage_folder_count, count),
                            color = retro.textMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ReaderChipButton(
                            text = stringResource(R.string.library_manage_rename),
                            onClick = {
                                renameTargetId = folder.id
                                renameText = folder.name
                                pendingDeleteId = null
                                error = null
                            },
                            modifier = Modifier.weight(1f),
                            fill = retro.panel,
                            textColor = retro.text,
                        )
                        ReaderChipButton(
                            text = stringResource(R.string.library_manage_delete),
                            onClick = {
                                pendingDeleteId = folder.id
                                error = null
                            },
                            modifier = Modifier.weight(1f),
                            fill = retro.soft(retro.danger),
                            textColor = retro.onSoft(retro.danger),
                        )
                    }
                }
            }
        }

        Text(
            text = stringResource(R.string.library_manage_tags_note),
            color = retro.textMuted,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
        DialogActionButton(
            text = stringResource(R.string.library_close),
            onClick = onDismiss,
            fill = retro.panel,
            textColor = retro.text,
        )
    }
}
