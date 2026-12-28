package com.huabi.lens.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.huabi.lens.R
import com.huabi.lens.ankiexport.AnkiDeckExportData
import com.huabi.lens.ankiexport.AnkiDeckExportPlanner
import com.huabi.lens.ankiexport.AnkiExportCollection
import com.huabi.lens.ankiexport.AnkiExportErrorKind
import com.huabi.lens.ankiexport.AnkiExportException
import com.huabi.lens.ankiexport.AnkiExportFormat
import com.huabi.lens.ankiexport.AnkiExportPreview
import com.huabi.lens.ankiexport.AnkiExportSelection
import com.huabi.lens.ankiexport.AnkiExportWriter
import com.huabi.lens.ankiexport.AnkiReviewFilter
import com.huabi.lens.language.SourceLangId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Export screen for building a portable Anki deck package (`.apkg`) from the
 * app's own study data: review-deck cards and the word log / saved words.
 *
 * Flow:
 *  1. [AnkiDeckExportData.load] reads both sources on IO (no store is
 *     modified) and the pure [AnkiDeckExportPlanner] computes the preview.
 *  2. "Export deck" runs [AnkiExportWriter.write] on IO into a cache file
 *     (`cacheDir/anki-export/`) so the file always exists, then opens the
 *     system "save as" picker (SAF `CreateDocument`). The chosen document is
 *     written from the cache copy on IO.
 *  3. The cache file can be shared (`ACTION_SEND`) or opened (`ACTION_VIEW`)
 *     through the app's FileProvider at any time, even if the picker was
 *     cancelled or no document manager is available.
 *
 * Rotation keeps the deck name, the export choices and the shown result;
 * the cache file is re-resolved from the saved file name.
 */
class AnkiDeckExportActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    private var ui by mutableStateOf(AnkiDeckExportUiState())
    private var collection: AnkiExportCollection? = null
    private var loadJob: Job? = null
    private var previewJob: Job? = null
    private var exportJob: Job? = null
    private var saveJob: Job? = null
    private var lastExportFile: File? = null

    private val createDocument =
        registerForActivityResult(ActivityResultContracts.CreateDocument(AnkiExportWriter.MIME_TYPE)) { uri ->
            onDocumentPicked(uri)
        }

    @Composable
    override fun ComposeContent() {
        BackHandler(enabled = ui.busy) { /* keep the page up while a file is being written */ }
        AnkiDeckExportScreen(
            state = ui,
            onBack = { if (!ui.busy) finish() },
            onRetryLoad = ::loadCollection,
            onDeckNameChange = ::onDeckNameChange,
            onSelectionChange = ::onSelectionChange,
            onExport = ::startExport,
            onShare = ::shareExport,
            onOpen = ::openExport,
            onSaveCopy = ::launchSavePicker,
            scrollState = rememberScrollState(),
        )
    }

    override fun onContentCreated(savedInstanceState: Bundle?) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var deckName = savedInstanceState?.getString(STATE_DECK_NAME)
            ?: prefs.getString(PREF_DECK_NAME, null)
            ?: AnkiExportWriter.DEFAULT_DECK_NAME
        if (savedInstanceState != null) {
            val filter = runCatching {
                AnkiReviewFilter.valueOf(
                    savedInstanceState.getString(STATE_REVIEW_FILTER, AnkiReviewFilter.ALL.name),
                )
            }.getOrDefault(AnkiReviewFilter.ALL)
            ui = ui.copy(
                deckName = deckName,
                deckPreviewName = AnkiExportFormat.sanitizeDeckName(deckName),
                selection = AnkiExportSelection(
                    includeReview = savedInstanceState.getBoolean(STATE_INCLUDE_REVIEW, true),
                    includeWordLog = savedInstanceState.getBoolean(STATE_INCLUDE_WORDLOG, true),
                    includeSuspended = savedInstanceState.getBoolean(STATE_INCLUDE_SUSPENDED, true),
                    preserveScheduling = savedInstanceState.getBoolean(STATE_PRESERVE_SCHEDULING, true),
                    reverseCards = savedInstanceState.getBoolean(STATE_REVERSE_CARDS, false),
                    reviewFilter = filter,
                    reviewLang = savedInstanceState.getString(STATE_REVIEW_LANG),
                    keepDecks = savedInstanceState.getBoolean(STATE_KEEP_DECKS, true),
                ),
            )
            val fileName = savedInstanceState.getString(STATE_RESULT_FILE)
            if (fileName != null) {
                val file = File(exportDir(applicationContext), fileName)
                if (file.isFile) {
                    lastExportFile = file
                    ui = ui.copy(
                        result = AnkiDeckExportResultUi(
                            fileName = fileName,
                            deckName = savedInstanceState.getString(STATE_RESULT_DECK, ""),
                            noteCount = savedInstanceState.getInt(STATE_RESULT_NOTES, 0),
                            cardCount = savedInstanceState.getInt(STATE_RESULT_CARDS, 0),
                            mediaCount = savedInstanceState.getInt(STATE_RESULT_MEDIA, 0),
                            sizeBytes = savedInstanceState.getLong(STATE_RESULT_SIZE, 0L),
                            savedAs = savedInstanceState.getString(STATE_RESULT_SAVED_AS),
                            savedUri = savedInstanceState.getString(STATE_RESULT_SAVED_URI),
                        ),
                    )
                }
            }
        } else {
            ui = ui.copy(
                deckName = deckName,
                deckPreviewName = AnkiExportFormat.sanitizeDeckName(deckName),
            )
        }
        loadCollection()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val selection = ui.selection
        outState.putString(STATE_DECK_NAME, ui.deckName)
        outState.putBoolean(STATE_INCLUDE_REVIEW, selection.includeReview)
        outState.putBoolean(STATE_INCLUDE_WORDLOG, selection.includeWordLog)
        outState.putBoolean(STATE_INCLUDE_SUSPENDED, selection.includeSuspended)
        outState.putBoolean(STATE_PRESERVE_SCHEDULING, selection.preserveScheduling)
        outState.putBoolean(STATE_REVERSE_CARDS, selection.reverseCards)
        outState.putString(STATE_REVIEW_FILTER, selection.reviewFilter.name)
        outState.putString(STATE_REVIEW_LANG, selection.reviewLang)
        outState.putBoolean(STATE_KEEP_DECKS, selection.keepDecks)
        ui.result?.let { result ->
            outState.putString(STATE_RESULT_FILE, result.fileName)
            outState.putString(STATE_RESULT_DECK, result.deckName)
            outState.putInt(STATE_RESULT_NOTES, result.noteCount)
            outState.putInt(STATE_RESULT_CARDS, result.cardCount)
            outState.putInt(STATE_RESULT_MEDIA, result.mediaCount)
            outState.putLong(STATE_RESULT_SIZE, result.sizeBytes)
            outState.putString(STATE_RESULT_SAVED_AS, result.savedAs)
            outState.putString(STATE_RESULT_SAVED_URI, result.savedUri)
        }
    }

    // ── Data loading & preview ───────────────────────────────────────────

    private fun languageLabel(code: String): String {
        val locale = Locale.getDefault()
        return SourceLangId.fromCode(code)?.displayName(locale) ?: code.uppercase(locale)
    }

    private fun loadCollection() {
        if (loadJob?.isActive == true || ui.busy) return
        ui = ui.copy(loading = true, loadError = null)
        val appCtx = applicationContext
        val now = System.currentTimeMillis()
        loadJob = lifecycleScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) { AnkiDeckExportData.load(appCtx, now) }
                collection = loaded
                val normalized = normalizeSelection(ui.selection, loaded)
                ui = ui.copy(
                    loaded = true,
                    loading = false,
                    loadError = null,
                    selection = normalized,
                    reviewLanguages = loaded.reviewLanguages.map { code ->
                        AnkiExportLanguageOption(code, languageLabel(code))
                    },
                    reviewTotal = loaded.reviewTotal,
                    lookupTotal = loaded.lookupTotal,
                )
                recomputePreview()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ui = ui.copy(
                    loaded = false,
                    loading = false,
                    loadError = getString(
                        R.string.anki_export_load_failed,
                        e.message ?: e.javaClass.simpleName,
                    ),
                )
            }
        }
    }

    private fun normalizeSelection(
        selection: AnkiExportSelection,
        data: AnkiExportCollection,
    ): AnkiExportSelection = selection.copy(
        includeReview = selection.includeReview && data.reviewTotal > 0,
        includeWordLog = selection.includeWordLog && data.lookupTotal > 0,
        reviewLang = selection.reviewLang?.takeIf { it in data.reviewLanguages },
    )

    private fun onSelectionChange(selection: AnkiExportSelection) {
        if (ui.busy) return
        val data = collection ?: return
        val normalized = normalizeSelection(selection, data)
        if (normalized == ui.selection) return
        ui = ui.copy(selection = normalized, error = null, notice = null)
        recomputePreview()
    }

    private fun recomputePreview() {
        val data = collection ?: return
        val selection = normalizeSelection(ui.selection, data)
        val pendingDeckName = ui.deckName
        previewJob?.cancel()
        previewJob = lifecycleScope.launch {
            val computed = withContext(Dispatchers.Default) {
                PreviewComputation(
                    preview = AnkiDeckExportPlanner.preview(
                        collection = data,
                        selection = selection,
                        languageLabel = ::languageLabel,
                        deckName = pendingDeckName,
                    ),
                    reviewSelected = AnkiDeckExportPlanner.reviewCount(data, selection),
                    lookupSelected = AnkiDeckExportPlanner.wordLogCount(data, selection),
                )
            }
            ui = ui.copy(
                preview = computed.preview,
                reviewSelectedCount = computed.reviewSelected,
                lookupSelectedCount = computed.lookupSelected,
            )
        }
    }

    private data class PreviewComputation(
        val preview: AnkiExportPreview,
        val reviewSelected: Int,
        val lookupSelected: Int,
    )

    private fun onDeckNameChange(value: String) {
        if (ui.busy) return
        val text = value.take(MAX_DECK_NAME_INPUT)
        ui = ui.copy(
            deckName = text,
            deckPreviewName = AnkiExportFormat.sanitizeDeckName(text),
            error = null,
            notice = null,
        )
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(PREF_DECK_NAME, text.trim())
            .apply()
        if (collection != null && ui.loaded) recomputePreview()
    }

    // ── Export ───────────────────────────────────────────────────────────

    private fun startExport() {
        if (!ui.canExport) return
        val data = collection ?: return
        val selection = normalizeSelection(ui.selection, data)
        val now = System.currentTimeMillis()
        val request = AnkiDeckExportPlanner.buildRequest(
            collection = data,
            selection = selection,
            deckName = ui.deckName,
            languageLabel = ::languageLabel,
            nowMs = now,
        )
        if (request.notes.isEmpty()) {
            ui = ui.copy(error = getString(R.string.anki_export_error_empty), notice = null)
            return
        }
        previewJob?.cancel()
        lastExportFile = null
        ui = ui.copy(
            busy = true,
            busyLabel = getString(R.string.anki_export_exporting),
            result = null,
            error = null,
            notice = null,
        )
        val appCtx = applicationContext
        exportJob = lifecycleScope.launch {
            try {
                val written = withContext(Dispatchers.IO) {
                    val dir = exportDir(appCtx).apply { if (!exists()) mkdirs() }
                    // A new export replaces the cache copy; older picks are stale.
                    dir.listFiles()?.forEach { if (it.isFile) it.delete() }
                    val workDir = File(appCtx.cacheDir, WORK_DIR_NAME).apply { if (!exists()) mkdirs() }
                    val fileName = AnkiExportFormat.suggestedFileName(request.deckName, request.nowMs)
                    val output = File(dir, fileName)
                    AnkiExportWriter.write(request, output, workDir)
                }
                lastExportFile = written.file
                ui = ui.copy(
                    busy = false,
                    busyLabel = null,
                    result = AnkiDeckExportResultUi(
                        fileName = written.file.name,
                        deckName = written.deckName,
                        noteCount = written.noteCount,
                        cardCount = written.cardCount,
                        mediaCount = written.mediaCount,
                        sizeBytes = written.sizeBytes,
                    ),
                )
                launchSavePicker()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = when {
                    e is AnkiExportException && e.kind == AnkiExportErrorKind.EMPTY ->
                        getString(R.string.anki_export_error_empty)
                    else -> getString(
                        R.string.anki_export_error_generic,
                        e.message ?: e.javaClass.simpleName,
                    )
                }
                ui = ui.copy(busy = false, busyLabel = null, error = message)
            }
        }
    }

    // ── Saving through the system picker ─────────────────────────────────

    private fun launchSavePicker() {
        if (ui.busy) return
        val name = ui.result?.fileName
            ?: lastExportFile?.name
            ?: AnkiExportFormat.suggestedFileName(ui.deckName, System.currentTimeMillis())
        try {
            createDocument.launch(name)
        } catch (e: ActivityNotFoundException) {
            ui = ui.copy(error = getString(R.string.anki_export_no_file_picker))
        } catch (e: Exception) {
            ui = ui.copy(error = getString(R.string.anki_export_no_file_picker))
        }
    }

    private fun onDocumentPicked(uri: Uri?) {
        val file = currentExportFile() ?: run {
            ui = ui.copy(
                busy = false,
                busyLabel = null,
                result = null,
                error = getString(R.string.anki_export_file_missing),
            )
            return
        }
        if (uri == null) {
            // The picker was dismissed: the cache copy remains shareable/savable.
            ui = ui.copy(busy = false, busyLabel = null, notice = getString(R.string.anki_export_canceled))
            return
        }
        if (ui.busy) return
        ui = ui.copy(
            busy = true,
            busyLabel = getString(R.string.anki_export_saving),
            error = null,
            notice = null,
        )
        val resolver = applicationContext.contentResolver
        saveJob?.cancel()
        saveJob = lifecycleScope.launch {
            try {
                val displayName = withContext(Dispatchers.IO) {
                    val stream = resolver.openOutputStream(uri, "w")
                        ?: throw IOException("Cannot open the selected file")
                    stream.use { output ->
                        file.inputStream().use { input -> input.copyTo(output) }
                    }
                    displayNameFor(uri)
                }
                val savedAs = displayName ?: file.name
                val current = ui.result
                ui = if (current != null) {
                    ui.copy(
                        busy = false,
                        busyLabel = null,
                        result = current.copy(savedAs = savedAs, savedUri = uri.toString()),
                    )
                } else {
                    ui.copy(busy = false, busyLabel = null)
                }
                Toast.makeText(
                    this@AnkiDeckExportActivity,
                    getString(R.string.anki_export_toast_saved, savedAs),
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ui = ui.copy(
                    busy = false,
                    busyLabel = null,
                    error = getString(
                        R.string.anki_export_save_failed,
                        e.message ?: e.javaClass.simpleName,
                    ),
                )
            }
        }
    }

    private fun displayNameFor(uri: Uri): String? = runCatching {
        applicationContext.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
            }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment

    // ── Share / open from the cache copy ─────────────────────────────────

    private fun currentExportFile(): File? {
        lastExportFile?.takeIf { it.isFile }?.let { return it }
        val name = ui.result?.fileName ?: return null
        val file = File(exportDir(applicationContext), name)
        if (file.isFile) {
            lastExportFile = file
            return file
        }
        return null
    }

    private fun contentUriFor(file: File): Uri =
        FileProvider.getUriForFile(this, FILE_PROVIDER_AUTHORITY, file)

    private fun shareExport() {
        if (ui.busy) return
        val file = currentExportFile() ?: run {
            ui = ui.copy(error = getString(R.string.anki_export_share_failed))
            return
        }
        try {
            val uri = contentUriFor(file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = AnkiExportWriter.MIME_TYPE
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.name)
                clipData = ClipData.newRawUri(file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, getString(R.string.anki_export_share_chooser)))
        } catch (e: Exception) {
            ui = ui.copy(error = getString(R.string.anki_export_share_failed))
        }
    }

    private fun openExport() {
        if (ui.busy) return
        val file = currentExportFile() ?: run {
            ui = ui.copy(error = getString(R.string.anki_export_open_failed))
            return
        }
        try {
            val uri = contentUriFor(file)
            val view = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, AnkiExportWriter.MIME_TYPE)
                clipData = ClipData.newRawUri(file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(view)
        } catch (e: ActivityNotFoundException) {
            ui = ui.copy(error = getString(R.string.anki_export_open_failed))
        } catch (e: Exception) {
            ui = ui.copy(error = getString(R.string.anki_export_open_failed))
        }
    }

    companion object {
        const val FILE_PROVIDER_AUTHORITY = "com.huabi.lens.fileprovider"
        const val EXPORT_DIR_NAME = "anki-export"
        const val WORK_DIR_NAME = "anki-export-work"
        private const val PREFS_NAME = "anki_deck_export"
        private const val PREF_DECK_NAME = "deck_name"
        private const val MAX_DECK_NAME_INPUT = 60

        private const val STATE_DECK_NAME = "anki_export_deck_name"
        private const val STATE_INCLUDE_REVIEW = "anki_export_include_review"
        private const val STATE_INCLUDE_WORDLOG = "anki_export_include_wordlog"
        private const val STATE_INCLUDE_SUSPENDED = "anki_export_include_suspended"
        private const val STATE_PRESERVE_SCHEDULING = "anki_export_preserve_scheduling"
        private const val STATE_REVERSE_CARDS = "anki_export_reverse_cards"
        private const val STATE_REVIEW_FILTER = "anki_export_review_filter"
        private const val STATE_REVIEW_LANG = "anki_export_review_lang"
        private const val STATE_KEEP_DECKS = "anki_export_keep_decks"
        private const val STATE_RESULT_FILE = "anki_export_result_file"
        private const val STATE_RESULT_DECK = "anki_export_result_deck"
        private const val STATE_RESULT_NOTES = "anki_export_result_notes"
        private const val STATE_RESULT_CARDS = "anki_export_result_cards"
        private const val STATE_RESULT_MEDIA = "anki_export_result_media"
        private const val STATE_RESULT_SIZE = "anki_export_result_size"
        private const val STATE_RESULT_SAVED_AS = "anki_export_result_saved_as"
        private const val STATE_RESULT_SAVED_URI = "anki_export_result_saved_uri"

        fun exportDir(ctx: Context): File = File(ctx.applicationContext.cacheDir, EXPORT_DIR_NAME)

        /** Intent that opens [AnkiDeckExportActivity] (used by the Anki settings row). */
        fun intent(ctx: Context): Intent = Intent(ctx, AnkiDeckExportActivity::class.java)
    }
}
