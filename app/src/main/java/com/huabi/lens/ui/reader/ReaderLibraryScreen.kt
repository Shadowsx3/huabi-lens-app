package com.huabi.lens.ui.reader

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.reader.BookMeta
import com.huabi.lens.reader.ReaderLibrary
import com.huabi.lens.reader.library.LibraryCatalog
import com.huabi.lens.reader.library.LibraryEntry
import com.huabi.lens.reader.library.LibraryFilter
import com.huabi.lens.reader.library.LibraryManagement
import com.huabi.lens.reader.library.LibraryMetaStore
import com.huabi.lens.reader.library.LibraryMetadataOps
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroDialogWindow
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroWallpaper
import com.huabi.lens.ui.retro.WindowControls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val BOOK_MIME_TYPES = arrayOf(
    "application/epub+zip",
    "application/pdf",
    "text/plain",
    "application/vnd.comicbook+zip",
    "application/vnd.comicbook-rar",
    "application/zip",
    "application/x-cbz",
    "application/octet-stream",
    "image/*",
)

private fun sortedForLibrary(list: List<BookMeta>): List<BookMeta> =
    list.sortedWith(
        compareByDescending<BookMeta> { it.lastReadAt }
            .thenByDescending { it.addedAt },
    )

/**
 * Local-only reading library: recent/continue cards, full book list, import
 * from files or folders, removal with confirmation, plus user-managed
 * metadata (title edits, folders, tags, search/filter/sort). Files stay on
 * device.
 */
@Composable
fun ReaderLibraryScreen(
    onOpenBook: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenNews: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val retro = LocalRetroStyle.current
    val scope = rememberCoroutineScope()

    var books by remember { mutableStateOf<List<BookMeta>>(emptyList()) }
    var management by remember { mutableStateOf(LibraryManagement()) }
    var loaded by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var importLabel by remember { mutableStateOf<String?>(null) }
    var importProgress by remember { mutableStateOf<Float?>(null) }
    var importJob by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingRemove by remember { mutableStateOf<BookMeta?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    val lastProgressAt = remember { longArrayOf(0L) }
    // Only the six languages with original starter stories offer the sample
    // action; other study languages keep the import actions and empty state
    // without promising a story that isn't in their language.
    val sampleAvailable = remember(ctx) {
        StarterStory.hasSample(
            runCatching { Prefs(ctx).sourceLangId }.getOrDefault(SourceLangId.JA),
        )
    }

    // Management UI state. Targets are stored by book id so rows stay fresh.
    var filter by remember { mutableStateOf(LibraryFilter()) }
    var filtersOpen by remember { mutableStateOf(false) }
    var organizeOpen by remember { mutableStateOf(false) }
    var actionsForId by remember { mutableStateOf<String?>(null) }
    var renameForId by remember { mutableStateOf<String?>(null) }
    var tagsForId by remember { mutableStateOf<String?>(null) }
    var moveForId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(reloadKey) {
        val list = runCatching {
            withContext(Dispatchers.IO) { ReaderLibrary.list(appCtx) }
        }.getOrNull()
        val meta = runCatching {
            withContext(Dispatchers.IO) { LibraryMetaStore.load(appCtx) }
        }.getOrDefault(LibraryManagement())
        if (list != null) books = sortedForLibrary(list)
        management = meta
        loaded = true
    }

    val entries = remember(books, management) {
        LibraryCatalog.entries(books, management)
    }
    val effectiveFilter = remember(filter, entries, management) {
        LibraryCatalog.sanitizeFilter(filter, entries, management)
    }
    val filteredEntries = remember(entries, effectiveFilter) {
        LibraryCatalog.apply(entries, effectiveFilter)
    }
    val continueEntries = remember(entries, effectiveFilter) {
        LibraryCatalog.continueReading(entries, effectiveFilter)
    }
    val folderCounts = remember(entries) { LibraryCatalog.folderCounts(entries) }
    val tagCounts = remember(entries) { LibraryCatalog.tagCounts(entries) }

    fun replaceManagement(next: LibraryManagement) {
        scope.launch {
            val result = LibraryMetaStore.replace(appCtx, next)
            result.onSuccess { management = it }
            result.onFailure { message = ctx.getString(R.string.library_save_failed) }
        }
    }

    // Progress callbacks may arrive on a background thread; marshal to main and
    // throttle UI updates so huge imports stay responsive.
    val emitProgress: (String?, Float?) -> Unit = { label, fraction ->
        scope.launch {
            val now = android.os.SystemClock.uptimeMillis()
            if (label != importLabel || fraction == null || now - lastProgressAt[0] >= 120L) {
                lastProgressAt[0] = now
                importLabel = label
                importProgress = fraction?.let { if (it.isFinite()) it.coerceIn(0f, 1f) else null }
            }
        }
    }

    val runImport: (suspend ((String?, Float?) -> Unit) -> String?) -> Unit = { task ->
        if (!importing) {
            importing = true
            message = null
            importLabel = null
            importProgress = null
            importJob = scope.launch {
                val myJob = kotlinx.coroutines.currentCoroutineContext()[Job]
                var resultMessage: String? = null
                try {
                    resultMessage = task { label, fraction -> emitProgress(label, fraction) }
                } catch (e: CancellationException) {
                    resultMessage = ctx.getString(R.string.reader_import_cancelled)
                } catch (t: Throwable) {
                    val reason = t.message?.trim().orEmpty().take(140)
                    resultMessage = if (reason.isNotEmpty()) {
                        ctx.getString(R.string.reader_import_failed_reason, reason)
                    } else {
                        ctx.getString(R.string.reader_import_failed)
                    }
                } finally {
                    // A cancelled run's finally can arrive after a new import
                    // started; only the current job may clear its state.
                    if (importJob === myJob) {
                        importing = false
                        importJob = null
                        importLabel = null
                        importProgress = null
                        message = resultMessage
                        reloadKey++
                    }
                }
            }
        }
    }

    val trySample: () -> Unit = {
        if (!importing && !removing) {
            runImport { report ->
                report(ctx.getString(R.string.reader_sample_importing), null)
                val result = withContext(Dispatchers.IO) { StarterStory.importSample(appCtx) }
                val book = result.getOrNull()
                if (book != null) {
                    onOpenBook(book.id)
                    ctx.getString(R.string.reader_sample_added)
                } else {
                    ctx.getString(R.string.reader_import_failed)
                }
            }
        }
    }

    val bookPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) {
            message = ctx.getString(R.string.reader_import_none)
        } else {
            runImport { report ->
                val currentJob = currentCoroutineContext()[Job]
                var imported = 0
                var lastFailure: Result<BookMeta>? = null
                for ((index, uri) in uris.withIndex()) {
                    if (currentJob?.isActive == false) break
                    val label = ctx.getString(R.string.reader_importing_file, index + 1, uris.size)
                    report(label, null)
                    val result = withContext(Dispatchers.IO) {
                        ReaderImportBridge.importUri(
                            ctx = ctx,
                            uri = uri,
                            onProgress = { fraction -> report(label, fraction) },
                            isCancelled = { currentJob?.isActive == false },
                        )
                    }
                    if (ReaderImportBridge.isCancelled(result)) return@runImport ctx.getString(R.string.reader_import_cancelled)
                    if (result.isSuccess) imported++ else lastFailure = result
                }
                if (imported == 0) {
                    val reason = ReaderImportBridge.failureReason(lastFailure)
                    if (reason != null) {
                        ctx.getString(R.string.reader_import_failed_reason, reason)
                    } else {
                        ctx.getString(R.string.reader_import_failed)
                    }
                } else {
                    ctx.getString(R.string.reader_import_done, imported, uris.size)
                }
            }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri: Uri? ->
        if (treeUri == null) {
            message = ctx.getString(R.string.reader_import_none)
        } else {
            runImport { report ->
                val preparing = ctx.getString(R.string.reader_importing_folder)
                report(preparing, null)
                val job = currentCoroutineContext()[Job]
                val dir = withContext(Dispatchers.IO) {
                    ReaderFolderImport.materialize(
                        ctx = appCtx,
                        treeUri = treeUri,
                        onProgress = { files ->
                            report(ctx.getString(R.string.reader_importing_folder_files, files), null)
                        },
                        isCancelled = { job?.isActive == false },
                    )
                }
                if (dir == null) {
                    if (job?.isActive == false) {
                        ctx.getString(R.string.reader_import_cancelled)
                    } else {
                        ctx.getString(R.string.reader_import_failed)
                    }
                } else {
                    try {
                        val label = ctx.getString(R.string.reader_importing)
                        report(label, null)
                        val result = withContext(Dispatchers.IO) {
                            ReaderImportBridge.importFolder(
                                ctx = ctx,
                                dir = dir,
                                onProgress = { fraction -> report(label, fraction) },
                                isCancelled = { job?.isActive == false },
                            )
                        }
                        if (ReaderImportBridge.isCancelled(result)) {
                            ctx.getString(R.string.reader_import_cancelled)
                        } else if (result.isSuccess) {
                            ctx.getString(R.string.reader_import_folder_done)
                        } else {
                            val reason = ReaderImportBridge.failureReason(result)
                            if (reason != null) {
                                ctx.getString(R.string.reader_import_failed_reason, reason)
                            } else {
                                ctx.getString(R.string.reader_import_failed)
                            }
                        }
                    } finally {
                        // Free the temporary SAF copy right away, even on cancel/failure.
                        withContext(NonCancellable + Dispatchers.IO) {
                            ReaderFolderImport.cleanup(dir)
                        }
                    }
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(retro.wallpaperBottom),
    ) {
        RetroWallpaper(Modifier.matchParentSize())
        Box(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(8.dp),
        ) {
            ReaderWindow(
                titleBarColor = retro.titlePink,
                modifier = Modifier.fillMaxSize(),
                weightContent = true,
                titleBar = {
                    Text(
                        text = stringResource(R.string.reader_library_title),
                        color = retro.titleInk,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.reader_library_offline_subtitle),
                        color = retro.titleInk.copy(alpha = 0.7f),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    val news = onOpenNews
                    if (news != null) {
                        ReaderChipButton(
                            text = stringResource(R.string.reader_news),
                            onClick = { news() },
                            fill = retro.panel,
                            textColor = retro.text,
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    WindowControls(color = retro.titleInk)
                },
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "tools") {
                        LibraryToolsCard(
                            enabled = !importing && !removing,
                            onImportBook = { if (!importing && !removing) bookPicker.launch(BOOK_MIME_TYPES) },
                            onImportFolder = { if (!importing && !removing) folderPicker.launch(null) },
                            onTrySample = if (sampleAvailable) trySample else null,
                        )
                    }
                    if (importing) {
                        item(key = "busy") {
                            ImportStatusCard(
                                label = importLabel ?: stringResource(R.string.reader_importing),
                                progress = importProgress,
                                onCancel = {
                                    val job = importJob
                                    importJob = null
                                    // Unblock the UI immediately even if a core IO copy
                                    // finishes on its IO thread a moment later.
                                    importing = false
                                    importLabel = null
                                    importProgress = null
                                    message = ctx.getString(R.string.reader_import_cancelled)
                                    job?.cancel()
                                },
                            )
                        }
                    }
                    if (loaded && books.isNotEmpty()) {
                        item(key = "library_controls") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                LibrarySearchRow(
                                    filter = effectiveFilter,
                                    filtersOpen = filtersOpen,
                                    onQueryChange = { filter = effectiveFilter.copy(query = it) },
                                    onToggleFilters = { filtersOpen = !filtersOpen },
                                    onOrganize = { organizeOpen = true },
                                )
                                if (management.folders.isNotEmpty()) {
                                    LibraryFolderStrip(
                                        folders = management.folders,
                                        counts = folderCounts,
                                        selected = effectiveFilter.folder,
                                        onSelect = { filter = effectiveFilter.copy(folder = it) },
                                    )
                                }
                                if (filtersOpen) {
                                    LibraryFilterPanel(
                                        filter = effectiveFilter,
                                        tagCounts = tagCounts,
                                        onFilterChange = { filter = it },
                                        onClear = { filter = LibraryFilter() },
                                    )
                                }
                            }
                        }
                    }
                    if (!loaded) {
                        item(key = "loading") {
                            Text(
                                text = stringResource(R.string.reader_loading),
                                color = retro.textMuted,
                                fontSize = 13.sp,
                            )
                        }
                    } else if (books.isEmpty()) {
                        item(key = "empty") {
                            EmptyLibraryCard(
                                onTrySample = if (sampleAvailable) trySample else null,
                                sampleEnabled = !importing && !removing,
                            )
                        }
                    } else if (filteredEntries.isEmpty()) {
                        item(key = "no_results") {
                            LibraryNoResultsCard(
                                onClear = {
                                    filter = LibraryFilter()
                                    filtersOpen = false
                                },
                            )
                        }
                    } else {
                        if (continueEntries.isNotEmpty()) {
                            item(key = "recent_title") {
                                SectionTitle(stringResource(R.string.reader_continue_reading))
                            }
                            item(key = "recent_row") {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(items = continueEntries, key = { "recent_${it.id}" }) { entry ->
                                        ContinueBookCard(
                                            entry = entry,
                                            onOpen = { onOpenBook(entry.id) },
                                        )
                                    }
                                }
                            }
                        }
                        item(key = "all_title") {
                            SectionTitle(
                                if (effectiveFilter.hasActiveFilters) {
                                    stringResource(
                                        R.string.library_all_books_filtered,
                                        filteredEntries.size,
                                        entries.size,
                                    )
                                } else {
                                    "${stringResource(R.string.reader_all_books)} (${filteredEntries.size})"
                                },
                            )
                        }
                        items(items = filteredEntries, key = { it.id }) { entry ->
                            BookRowCard(
                                entry = entry,
                                onOpen = { onOpenBook(entry.id) },
                                onActions = { actionsForId = entry.id },
                            )
                        }
                    }
                }
            }
        }

        val notice = message
        if (notice != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.systemBars)
                    .padding(14.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(retro.panel)
                    .border(2.dp, retro.ink, RoundedCornerShape(10.dp))
                    .clickable { message = null }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(
                    text = notice,
                    color = retro.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }

    val actionsEntry = actionsForId?.let { id -> entries.firstOrNull { it.id == id } }
    if (actionsEntry != null) {
        LibraryRowActionsDialog(
            entry = actionsEntry,
            onRename = {
                actionsForId = null
                renameForId = actionsEntry.id
            },
            onEditTags = {
                actionsForId = null
                tagsForId = actionsEntry.id
            },
            onMoveToFolder = {
                actionsForId = null
                moveForId = actionsEntry.id
            },
            onRemove = {
                actionsForId = null
                pendingRemove = actionsEntry.book
            },
            onDismiss = { actionsForId = null },
        )
    }

    val renameEntry = renameForId?.let { id -> entries.firstOrNull { it.id == id } }
    if (renameEntry != null) {
        RenameBookDialog(
            entry = renameEntry,
            onRename = { newTitle ->
                replaceManagement(
                    LibraryMetadataOps.renameBook(
                        management = management,
                        bookId = renameEntry.id,
                        newTitle = newTitle,
                        originalTitle = renameEntry.originalTitle,
                    ),
                )
                renameForId = null
            },
            onDismiss = { renameForId = null },
        )
    }

    val tagsEntry = tagsForId?.let { id -> entries.firstOrNull { it.id == id } }
    if (tagsEntry != null) {
        EditTagsDialog(
            entry = tagsEntry,
            allEntries = entries,
            onSave = { tags ->
                replaceManagement(LibraryMetadataOps.setTags(management, tagsEntry.id, tags))
                tagsForId = null
            },
            onDismiss = { tagsForId = null },
        )
    }

    val moveEntry = moveForId?.let { id -> entries.firstOrNull { it.id == id } }
    if (moveEntry != null) {
        MoveToFolderDialog(
            entry = moveEntry,
            folders = management.folders,
            onSelectFolder = { folderId ->
                replaceManagement(LibraryMetadataOps.setFolder(management, moveEntry.id, folderId))
                moveForId = null
            },
            onDismiss = { moveForId = null },
        )
    }

    if (organizeOpen) {
        ManageFoldersDialog(
            management = management,
            entries = entries,
            onReplace = { next -> replaceManagement(next) },
            onDismiss = { organizeOpen = false },
        )
    }

    val removeTarget = pendingRemove
    if (removeTarget != null) {
        val removeTitle = entries.firstOrNull { it.id == removeTarget.id }?.title ?: removeTarget.title
        RetroDialogWindow(
            title = stringResource(R.string.reader_remove_title),
            onDismiss = { pendingRemove = null },
            titleBarColor = retro.titlePink,
            iconRes = R.drawable.ic_delete,
            footer = {
                RetroSupportButton(
                    text = stringResource(R.string.reader_cancel),
                    onClick = { pendingRemove = null },
                    modifier = Modifier.weight(1f),
                )
                RetroSupportButton(
                    text = stringResource(R.string.reader_remove_confirm),
                    onClick = {
                        pendingRemove = null
                        if (!importing && !removing) {
                            scope.launch {
                                removing = true
                                val removed = withContext(Dispatchers.IO) {
                                    runCatching { ReaderLibrary.remove(appCtx, removeTarget.id) }
                                        .getOrDefault(false)
                                }
                                val list = runCatching {
                                    withContext(Dispatchers.IO) { ReaderLibrary.list(appCtx) }
                                }.getOrNull()
                                val meta = runCatching {
                                    withContext(Dispatchers.IO) { LibraryMetaStore.load(appCtx) }
                                }.getOrDefault(management)
                                if (list != null) books = sortedForLibrary(list)
                                management = meta
                                removing = false
                                if (!removed) {
                                    message = ctx.getString(R.string.reader_remove_failed)
                                }
                            }
                        }
                    },
                    fill = retro.danger,
                    textColor = com.huabi.lens.ui.retro.onFillInk(retro.danger),
                    modifier = Modifier.weight(1f),
                )
            },
        ) {
            Text(
                text = stringResource(R.string.reader_remove_body, removeTitle),
                color = retro.text,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        }
    }
}

@Composable
private fun ImportStatusCard(
    label: String,
    progress: Float?,
    onCancel: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panelSoft)
            .border(1.5.dp, retro.ink, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (progress != null) {
                ReaderProgressBar(
                    progress = progress,
                    modifier = Modifier.weight(1f),
                    height = 8.dp,
                )
            } else {
                ReaderIndeterminateBar(
                    modifier = Modifier
                        .weight(1f)
                        .height(8.dp),
                )
            }
            ReaderChipButton(
                text = stringResource(R.string.reader_cancel),
                onClick = onCancel,
                fill = retro.soft(retro.danger),
                textColor = retro.onSoft(retro.danger),
            )
        }
        Text(
            text = label,
            color = retro.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun LibraryToolsCard(
    enabled: Boolean,
    onImportBook: () -> Unit,
    onImportFolder: () -> Unit,
    onTrySample: (() -> Unit)?,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panelSoft)
            .border(1.5.dp, retro.ink, shape)
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ReaderActionButton(
                text = stringResource(R.string.reader_import_book),
                onClick = onImportBook,
                enabled = enabled,
                compact = true,
                modifier = Modifier.weight(1f),
            )
            ReaderActionButton(
                text = stringResource(R.string.reader_import_folder),
                onClick = onImportFolder,
                fill = retro.panel,
                enabled = enabled,
                compact = true,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.reader_supported_title),
            color = retro.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = stringResource(R.string.reader_supported_body),
            color = retro.textMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        if (onTrySample != null) {
            Spacer(Modifier.height(9.dp))
            ReaderActionButton(
                text = stringResource(R.string.reader_try_sample),
                onClick = onTrySample,
                fill = retro.panel,
                enabled = enabled,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    val retro = LocalRetroStyle.current
    Text(
        text = text,
        color = retro.text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 2.dp),
    )
}

@Composable
private fun EmptyLibraryCard(
    onTrySample: (() -> Unit)?,
    sampleEnabled: Boolean,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panelSoft)
            .border(1.5.dp, retro.ink, shape)
            .padding(16.dp),
    ) {
        Text(
            text = stringResource(R.string.reader_empty_title),
            color = retro.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = stringResource(R.string.reader_empty_body),
            color = retro.textMuted,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        if (onTrySample != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.reader_try_sample_hint),
                color = retro.textMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(8.dp))
            ReaderActionButton(
                text = stringResource(R.string.reader_try_sample),
                onClick = onTrySample,
                enabled = sampleEnabled,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ContinueBookCard(
    entry: LibraryEntry,
    onOpen: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    val book = entry.book
    val started = entry.started
    val percent = if (started) entry.progressPercent else 0
    val fraction = if (started) entry.progressFraction else 0f
    Row(
        modifier = Modifier
            .width(248.dp)
            .clip(shape)
            .background(retro.panelSoft)
            .border(1.5.dp, retro.ink, shape)
            .clickable(onClick = onOpen)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookCoverThumb(book = book, displayTitle = entry.title, width = 52.dp, height = 72.dp)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title,
                color = retro.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ReaderFormatPill(book.format)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.reader_progress_percent, percent),
                    color = retro.textMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(6.dp))
            ReaderProgressBar(
                progress = fraction,
                modifier = Modifier.fillMaxWidth(),
                height = 6.dp,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = lastReadLabel(book.lastReadAt),
                color = retro.textHint,
                fontSize = 10.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun BookRowCard(
    entry: LibraryEntry,
    onOpen: () -> Unit,
    onActions: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    val book = entry.book
    val started = entry.started
    val percent = if (started) entry.progressPercent else 0
    val fraction = if (started) entry.progressFraction else 0f
    val actionsCd = stringResource(R.string.library_actions_cd, entry.title)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panelSoft)
            .border(1.5.dp, retro.ink, shape)
            .clickable(onClick = onOpen)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookCoverThumb(book = book, displayTitle = entry.title, width = 56.dp, height = 78.dp)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = entry.title,
                    color = retro.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                ReaderFormatPill(book.format)
            }
            val author = entry.author
            if (author.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = author,
                    color = retro.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val folderName = entry.folderName
            if (folderName != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.library_in_folder, folderName),
                    color = retro.textMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (entry.tags.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = entry.tags.joinToString("  ") { "#" + it },
                    color = retro.textMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ReaderProgressBar(
                    progress = fraction,
                    modifier = Modifier.weight(1f),
                    height = 6.dp,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.reader_progress_percent, percent),
                    color = retro.textMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = lastReadLabel(book.lastReadAt),
                    color = retro.textHint,
                    fontSize = 10.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                ReaderChipButton(
                    text = stringResource(R.string.library_actions),
                    onClick = onActions,
                    fill = retro.panel,
                    textColor = retro.text,
                    modifier = Modifier.semantics { contentDescription = actionsCd },
                )
            }
        }
    }
}

@Composable
private fun BookCoverThumb(
    book: BookMeta,
    displayTitle: String,
    width: Dp,
    height: Dp,
) {
    val retro = LocalRetroStyle.current
    val appCtx = LocalContext.current.applicationContext
    val shape = RoundedCornerShape(6.dp)
    val coverPath = book.coverPath.orEmpty()
    // Keys intentionally exclude the display title so renaming never reloads covers.
    val cover by produceState<ImageBitmap?>(initialValue = null, coverPath, book.id, book.format) {
        value = withContext(Dispatchers.IO) {
            var path = coverPath
            // PDF imports and some archives have no cover yet: render lazily,
            // off the main thread, and bound the bitmap to a thumbnail size.
            if (path.isBlank() && book.format != com.huabi.lens.reader.BookFormat.TEXT) {
                val ensured = runCatching {
                    ReaderLibrary.ensureCover(appCtx, book.id).getOrNull()
                }.getOrNull()
                if (!ensured.isNullOrBlank()) path = ensured
            }
            if (path.isBlank()) null else ReaderBitmaps.decodeBitmapFile(path, 384)?.asImageBitmap()
        }
    }
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(shape)
            .background(retro.panelInset)
            .border(1.5.dp, retro.ink, shape),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = cover
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Text(
                text = displayTitle.trim().take(1).uppercase().ifEmpty { "?" },
                color = retro.textMuted,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun lastReadLabel(lastReadAt: Long): String {
    if (lastReadAt <= 0L) return stringResource(R.string.reader_not_started)
    val elapsed = (System.currentTimeMillis() - lastReadAt).coerceAtLeast(0L)
    return when {
        elapsed < 60_000L -> stringResource(R.string.reader_time_just_now)
        elapsed < 3_600_000L -> stringResource(
            R.string.reader_time_minutes_ago,
            (elapsed / 60_000L).toInt(),
        )
        elapsed < 86_400_000L -> stringResource(
            R.string.reader_time_hours_ago,
            (elapsed / 3_600_000L).toInt(),
        )
        else -> stringResource(
            R.string.reader_time_days_ago,
            (elapsed / 86_400_000L).toInt(),
        )
    }
}
