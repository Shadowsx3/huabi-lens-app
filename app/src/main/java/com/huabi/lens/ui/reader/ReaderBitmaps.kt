package com.huabi.lens.ui.reader

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.DocumentsContract
import java.io.File

/** Bitmap decoding helpers for covers and page images (no image library). */
object ReaderBitmaps {
    /**
     * Decode a file into an ARGB bitmap sampled down to at most [maxDim] px on
     * the long side. Bounds are read first, then a power-of-two inSampleSize is
     * applied so 8000 px+ scans decode at the target size without allocating a
     * full-size bitmap or hitting OOM.
     */
    fun decodeBitmapFile(path: String?, maxDim: Int = 2560): Bitmap? {
        if (path.isNullOrBlank()) return null
        val limit = maxDim.coerceAtLeast(64)
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val width = bounds.outWidth
            val height = bounds.outHeight
            if (width <= 0 || height <= 0) return null
            val sample = ReaderMemoryPolicy.downsampleFactor(maxOf(width, height), limit)
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(path, options)
        }.getOrNull()
    }
}

/** Android-side entry point for the pure [ReaderMemoryPolicy]. */
object ReaderMemory {
    fun androidProfile(
        ctx: Context,
        screenWidthPx: Int,
        screenHeightPx: Int,
    ): ReaderMemoryProfile {
        val appCtx = ctx.applicationContext
        val lowRam = runCatching {
            val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.isLowRamDevice == true
        }.getOrDefault(false)
        val maxHeap = Runtime.getRuntime().maxMemory()
        return ReaderMemoryPolicy.profile(
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            isLowRam = lowRam,
            maxHeapBytes = maxHeap,
        )
    }
}

/**
 * Copies a user-picked document tree (OpenDocumentTree) into a cache folder so
 * the core [com.huabi.lens.reader.ReaderLibrary.importFolder] can consume a
 * plain [File] directory. Uses only framework DocumentsContract queries; no
 * extra dependency. Returns null when nothing could be copied or cancellation
 * was requested. Callers should delete the returned directory after import.
 */
object ReaderFolderImport {

    fun materialize(
        ctx: Context,
        treeUri: android.net.Uri,
        onProgress: ((Int) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): File? = runCatching {
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val displayName = queryTreeName(ctx, treeUri, treeDocId)
        val tempParent = File(ctx.cacheDir, "reader_folder_import_${System.currentTimeMillis()}")
        val root = File(tempParent, displayName)
        if (!root.mkdirs() && !root.isDirectory) return null
        val copied = copyChildren(ctx, treeUri, treeDocId, root, 0, onProgress, isCancelled)
        if (copied == 0 || isCancelled?.invoke() == true) {
            runCatching { tempParent.deleteRecursively() }
            null
        } else {
            onProgress?.invoke(copied)
            root
        }
    }.getOrNull()

    /** Remove a materialized folder and its temporary parent directory. */
    fun cleanup(root: File?) {
        val target = root ?: return
        val parent = target.parentFile
        runCatching {
            target.deleteRecursively()
            if (parent != null && parent.name.startsWith("reader_folder_import_")) {
                parent.deleteRecursively()
            }
        }
    }

    private fun queryTreeName(ctx: Context, treeUri: android.net.Uri, treeDocId: String): String {
        val fromProvider = runCatching {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
            ctx.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        val cleaned = sanitizeName(fromProvider.orEmpty())
        return if (cleaned == "item") "Imported folder" else cleaned
    }

    private fun copyChildren(
        ctx: Context,
        treeUri: android.net.Uri,
        parentDocId: String,
        dest: File,
        depth: Int,
        onProgress: ((Int) -> Unit)?,
        isCancelled: (() -> Boolean)?,
    ): Int {
        if (depth > 4 || isCancelled?.invoke() == true) return 0
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        var copied = 0
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        ctx.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            if (idCol < 0 || nameCol < 0 || mimeCol < 0) return 0
            while (cursor.moveToNext()) {
                if (isCancelled?.invoke() == true) return copied
                val docId = cursor.getString(idCol) ?: continue
                val rawName = cursor.getString(nameCol).orEmpty()
                val mime = cursor.getString(mimeCol).orEmpty()
                val safeName = sanitizeName(rawName)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    val sub = File(dest, safeName)
                    if (sub.exists() || sub.mkdirs()) {
                        copied += copyChildren(ctx, treeUri, docId, sub, depth + 1, onProgress, isCancelled)
                    }
                } else {
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    val ok = runCatching {
                        ctx.contentResolver.openInputStream(docUri)?.use { input ->
                            File(dest, safeName).outputStream().use { output ->
                                input.copyTo(output, DEFAULT_COPY_BUFFER)
                            }
                        } != null
                    }.getOrDefault(false)
                    if (ok) {
                        copied++
                        if (copied % PROGRESS_EVERY_FILES == 0) onProgress?.invoke(copied)
                    }
                }
            }
        }
        return copied
    }

    private const val DEFAULT_COPY_BUFFER = 128 * 1024
    private const val PROGRESS_EVERY_FILES = 8

    private fun sanitizeName(raw: String): String {
        val cleaned = raw.replace('/', '_').replace('\\', '_').trim()
        return cleaned.ifEmpty { "item" }
    }
}

/**
 * Bridge for saving reading progress when the host Activity stops. The reader
 * screen installs [listener] while a book is open; [ReaderActivity] calls
 * [trigger] from onStop so progress is persisted even if the page never changed.
 */
object ReaderStopSignal {
    @Volatile
    var listener: (() -> Unit)? = null

    fun trigger() {
        listener?.invoke()
    }
}
