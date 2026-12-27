package com.huabi.lens.reader

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.huabi.lens.reader.library.LibraryMetaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipFile

/** Reader engine: [ReaderLibrary] plus internal document implementations. */

/**
 * On-device library for the reading feature.
 *
 * Storage layout (all under the app's private files directory, no network,
 * no extra permissions):
 *
 * - `filesDir/reader_library.json`: book metadata array, written through a
 *   temp file + rename under [storeLock].
 * - `filesDir/reader_books/<id>/`: one folder per imported book.
 *   - EPUB: `source.epub`, optional `cover.<ext>` (pages read lazily from the
 *     zip; image-only pages extracted on demand to `pages/epub-NNNN.<ext>`)
 *   - PDF: `source.pdf` (pages rendered lazily to `cacheDir/reader_pdf/<id>/`;
 *     cover rendered on demand by [ensureCover] to `cover.png`)
 *   - TEXT: `source.txt`
 *   - ARCHIVE (CBZ/ZIP): `source.cbz` (or `.zip`) plus `pages.json` with the
 *     natural-sorted central-directory index. Nothing is extracted at
 *     import; [open] streams one page at a time into the bounded
 *     `cacheDir/reader_pages/<id>/` cache.
 *   - IMAGES (folder): pages copied once into `pages/` inside the book
 *     folder, so the book does not depend on a temporary SAF copy, cache
 *     folder or original folder still existing. `pages.json` records the
 *     natural-sorted page index and the library-owned page root.
 *   - IMAGES (single image): referenced in place, never copied.
 *
 * Staged copies from content URIs (`importUri`) are written once and then
 * renamed into the book folder instead of being copied twice. [list] returns
 * books newest-added first. Imports accept an optional [ImportObserver] for
 * progress and cooperative cancellation. All methods block on
 * [Dispatchers.IO] internally and report failures through [Result] or `false`
 * instead of throwing (except coroutine cancellation).
 */
object ReaderLibrary {

    private const val LIBRARY_JSON = "reader_library.json"
    private const val BOOKS_DIR = "reader_books"
    private const val JSON_VERSION = 1
    private const val STAGING_PREFIX = ".import-"
    private const val STAGING_STALE_MS = 6L * 60L * 60L * 1000L
    private val ID_PATTERN = Regex("[A-Za-z0-9_-]{1,64}")

    /** Guards every read-modify-write of the library JSON and book folders. */
    private val storeLock = Any()

    private fun appCtx(ctx: Context): Context = ctx.applicationContext ?: ctx

    /**
     * Folder that holds the imported book folders (`filesDir/reader_books`).
     * Created on demand by imports.
     */
    fun libraryDir(ctx: Context): File = File(appCtx(ctx).filesDir, BOOKS_DIR)

    private fun libraryFile(ctx: Context): File = File(appCtx(ctx).filesDir, LIBRARY_JSON)

    private fun isValidId(id: String): Boolean = ID_PATTERN.matches(id)

    private fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(20)

    // ------------------------------------------------------------ public API

    /** All books in the library, newest added first. Empty when none or unreadable. */
    suspend fun list(ctx: Context): List<BookMeta> = withContext(Dispatchers.IO) {
        val app = appCtx(ctx)
        val books = synchronized(storeLock) { loadLocked(app) }
        books.sortedWith(compareByDescending<BookMeta> { it.addedAt }.thenBy { it.id })
    }

    /**
     * Imports a document picked through SAF or any content URI. The stream is
     * streamed once into a staging file inside the library folder (bounded to
     * [ReaderFormats.MAX_IMPORT_BYTES], with progress and cancellation through
     * [observer]) and then adopted into its own book folder, so the permission
     * grant is not needed afterwards and large files are never copied twice.
     * [displayName] overrides the provider's display name.
     */
    suspend fun importUri(
        ctx: Context,
        uri: Uri,
        formatHint: BookFormat? = null,
        displayName: String? = null,
        observer: ImportObserver? = null,
    ): Result<BookMeta> =
        withContext(Dispatchers.IO) {
            val app = appCtx(ctx)
            val job = kotlin.coroutines.coroutineContext[Job]
            val cancelAware = JobAwareObserver(observer, job)
            var staging: File? = null
            try {
                val resolvedName = displayName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: queryDisplayName(app, uri)
                    ?: decodeLastSegment(uri)
                    ?: "book"
                val dir = libraryDir(app)
                if (!dir.exists() && !dir.mkdirs()) throw IOException("Could not create the library folder")
                sweepStaleStaging(dir)
                val tmp = File(dir, STAGING_PREFIX + UUID.randomUUID().toString().replace("-", ""))
                staging = tmp
                val input = app.contentResolver.openInputStream(uri)
                    ?: throw IOException("Could not open the selected file")
                val total = querySize(app, uri)
                input.use { src ->
                    tmp.outputStream().use { out ->
                        ReaderFormats.boundedCopy(src, out, ReaderFormats.MAX_IMPORT_BYTES, cancelAware, total)
                    }
                }
                // Coroutine cancellation wins over committing a half-finished import.
                kotlin.coroutines.coroutineContext.ensureActive()
                // The staging copy already reported progress; adopting it by rename does no more byte I/O.
                val meta = importIntoLibrary(app, tmp, resolvedName, formatHint, uri.toString(), staged = true, observer = null)
                Result.success(meta)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                rethrowIfJobCancelled(t, job)
                Result.failure(wrapImportError(t))
            } finally {
                val tmp = staging
                if (tmp != null) runCatching { tmp.delete() }
            }
        }

    /**
     * Imports a local file (EPUB, PDF, text, CBZ/ZIP archive or single image).
     * EPUB/PDF/TEXT/ARCHIVE files are streamed into the library with progress
     * and cancellation through [observer]; a single image is referenced in
     * place without copying.
     */
    suspend fun importFile(
        ctx: Context,
        file: File,
        formatHint: BookFormat? = null,
        observer: ImportObserver? = null,
    ): Result<BookMeta> =
        withContext(Dispatchers.IO) {
            val app = appCtx(ctx)
            val job = kotlin.coroutines.coroutineContext[Job]
            val cancelAware = JobAwareObserver(observer, job)
            try {
                if (!file.isFile) throw IOException("File not found")
                kotlin.coroutines.coroutineContext.ensureActive()
                Result.success(importIntoLibrary(app, file, file.name, formatHint, file.name, staged = false, observer = cancelAware))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                rethrowIfJobCancelled(t, job)
                Result.failure(wrapImportError(t))
            }
        }

    /**
     * Imports a folder of images (recursively) as one manga-style book. The
     * folder is scanned, natural-sorted, and its images are copied into the
     * library-owned book folder (`reader_books/<id>/pages/`) without decoding.
     * The source folder can be a temporary SAF materialization removed right
     * after import. [observer] receives progress and can cancel.
     */
    suspend fun importFolder(ctx: Context, dir: File, observer: ImportObserver? = null): Result<BookMeta> =
        withContext(Dispatchers.IO) {
            val app = appCtx(ctx)
            val job = kotlin.coroutines.coroutineContext[Job]
            val cancelAware = JobAwareObserver(observer, job)
            try {
                if (!dir.isDirectory) throw IOException("Folder not found")
                kotlin.coroutines.coroutineContext.ensureActive()
                Result.success(importFolderIntoLibrary(app, dir, cancelAware))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                rethrowIfJobCancelled(t, job)
                Result.failure(wrapImportError(t))
            }
        }

    /**
     * Makes sure a cover image exists for the stored book and returns its
     * absolute path (or null for books without covers, such as plain text).
     * PDF covers are rendered lazily here (page 1 at a bounded width, written
     * to cover.png in the book folder) instead of during import; archive and
     * image covers are re-resolved or re-extracted from the first page when
     * missing. Call from a worker thread; safe to call repeatedly.
     */
    suspend fun ensureCover(
        ctx: Context,
        id: String,
        maxWidth: Int = ReaderFormats.PDF_COVER_MAX_WIDTH,
    ): Result<String?> = withContext(Dispatchers.IO) {
        try {
            Result.success(ensureCoverBlocking(appCtx(ctx), id, maxWidth))
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Result.failure(wrapOpenError(t))
        }
    }

    /** Opens a stored book for reading. Fails when the id is unknown or the stored files are damaged. */
    suspend fun open(ctx: Context, id: String): Result<BookDocument> = withContext(Dispatchers.IO) {
        try {
            Result.success(openBlocking(appCtx(ctx), id))
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Result.failure(wrapOpenError(t))
        }
    }

    /**
     * Stores the reading position (clamped to `0 until pageCount`) and
     * stamps [BookMeta.lastReadAt]. Returns false for an unknown id or a
     * failed write.
     */
    suspend fun updateProgress(ctx: Context, id: String, page: Int): Boolean = withContext(Dispatchers.IO) {
        if (!isValidId(id)) return@withContext false
        try {
            val app = appCtx(ctx)
            synchronized(storeLock) {
                val books = loadLocked(app)
                val idx = books.indexOfFirst { it.id == id }
                if (idx >= 0) {
                    val current = books[idx]
                    val clamped = if (current.pageCount > 0) page.coerceIn(0, current.pageCount - 1) else 0
                    val updated = ArrayList<BookMeta>(books)
                    updated[idx] = current.copy(lastPage = clamped, lastReadAt = System.currentTimeMillis())
                    saveLocked(app, updated)
                    true
                } else {
                    false
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            false
        }
    }

    /** Replaces the stored metadata for [meta]'s id (title, author, rtl, language, cover and so on). */
    suspend fun updateMeta(ctx: Context, meta: BookMeta): Boolean = withContext(Dispatchers.IO) {
        if (!isValidId(meta.id)) return@withContext false
        try {
            val app = appCtx(ctx)
            synchronized(storeLock) {
                val books = loadLocked(app)
                val idx = books.indexOfFirst { it.id == meta.id }
                if (idx >= 0) {
                    val updated = ArrayList<BookMeta>(books)
                    updated[idx] = meta
                    saveLocked(app, updated)
                    true
                } else {
                    false
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            false
        }
    }

    /** Removes a book from the library and deletes its copied files and PDF render cache. */
    suspend fun remove(ctx: Context, id: String): Boolean = withContext(Dispatchers.IO) {
        if (!isValidId(id)) return@withContext false
        try {
            val app = appCtx(ctx)
            val removed = synchronized(storeLock) {
                val books = loadLocked(app)
                val idx = books.indexOfFirst { it.id == id }
                if (idx >= 0) {
                    val updated = ArrayList<BookMeta>(books)
                    updated.removeAt(idx)
                    saveLocked(app, updated)
                    true
                } else {
                    false
                }
            }
            if (removed) {
                // Clean up user-managed metadata (rename, folder, tags) for this book only.
                runCatching { LibraryMetaStore.cleanupBookBlocking(app, id) }
                ReaderFormats.deleteRecursively(File(libraryDir(app), id))
                ReaderFormats.deleteRecursively(File(File(app.cacheDir, PDF_CACHE_DIR), id))
                ReaderFormats.deleteRecursively(File(File(app.cacheDir, ReaderFormats.PAGE_CACHE_DIR), id))
            }
            removed
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            false
        }
    }

    // ------------------------------------------------------------- importing

    private fun importIntoLibrary(
        ctx: Context,
        source: File,
        displayName: String,
        hint: BookFormat?,
        origin: String,
        staged: Boolean,
        observer: ImportObserver?,
    ): BookMeta {
        val format = ReaderFormats.detect(source, displayName, hint)
            ?: throw IOException("Unsupported or invalid book format")
        val id = newId()
        val booksDir = libraryDir(ctx)
        if (!booksDir.exists() && !booksDir.mkdirs()) throw IOException("Could not create the library folder")
        val bookDir = File(booksDir, id)
        if (!bookDir.mkdirs()) throw IOException("Could not create the book folder")
        try {
            val meta = when (format) {
                BookFormat.EPUB -> EpubImporter.import(bookDir, id, source, displayName, origin, staged, observer)
                BookFormat.PDF -> PdfImporter.import(bookDir, id, source, displayName, origin, staged, observer)
                BookFormat.TEXT -> TextImporter.import(bookDir, id, source, displayName, origin, staged, observer)
                BookFormat.ARCHIVE -> ImageBookImporter.importArchive(bookDir, id, source, displayName, origin, staged, observer)
                BookFormat.IMAGES -> ImageBookImporter.importSingleImage(bookDir, id, source, displayName, origin, staged, observer)
            }
            synchronized(storeLock) {
                val books = loadLocked(ctx)
                val updated = ArrayList<BookMeta>(books.size + 1)
                for (b in books) if (b.id != meta.id) updated.add(b)
                updated.add(meta)
                saveLocked(ctx, updated)
            }
            return meta
        } catch (t: Throwable) {
            ReaderFormats.deleteRecursively(bookDir)
            throw t
        }
    }

    private fun importFolderIntoLibrary(ctx: Context, dir: File, observer: ImportObserver?): BookMeta {
        val id = newId()
        val booksDir = libraryDir(ctx)
        if (!booksDir.exists() && !booksDir.mkdirs()) throw IOException("Could not create the library folder")
        val bookDir = File(booksDir, id)
        if (!bookDir.mkdirs()) throw IOException("Could not create the book folder")
        try {
            val meta = ImageBookImporter.importFolder(bookDir, id, dir, dir.name, dir.name, observer)
            synchronized(storeLock) {
                val books = loadLocked(ctx)
                val updated = ArrayList<BookMeta>(books.size + 1)
                for (b in books) if (b.id != meta.id) updated.add(b)
                updated.add(meta)
                saveLocked(ctx, updated)
            }
            return meta
        } catch (t: Throwable) {
            ReaderFormats.deleteRecursively(bookDir)
            throw t
        }
    }

    /**
     * Cancellation view for blocking import loops: combines the caller's
     * [ImportObserver.isCancelled] with the surrounding coroutine job so that
     * cancelling the importing coroutine also stops copies and scans promptly.
     */
    private class JobAwareObserver(private val delegate: ImportObserver?, private val job: Job?) : ImportObserver {
        override fun onProgress(bytesDone: Long, bytesTotal: Long) {
            delegate?.onProgress(bytesDone, bytesTotal)
        }

        override fun isCancelled(): Boolean {
            val current = job
            if (current != null && !current.isActive) return true
            return delegate?.isCancelled() == true
        }
    }

    /** Maps a cancel-triggered import failure back to structured cancellation when the job was cancelled. */
    private fun rethrowIfJobCancelled(t: Throwable, job: Job?) {
        if (t is ImportCancelledException && job != null && !job.isActive) {
            throw CancellationException("Import cancelled")
        }
    }

    private fun wrapImportError(t: Throwable): Throwable = when (t) {
        is IOException -> if (t.message.isNullOrBlank()) IOException("Could not import the book", t) else t
        is OutOfMemoryError -> IOException("Not enough memory to import this book", t)
        is SecurityException -> IOException("The selected file cannot be read", t)
        else -> IOException(t.message?.takeIf { it.isNotBlank() } ?: "Could not import the book", t)
    }

    private fun wrapOpenError(t: Throwable): Throwable = when (t) {
        is IOException -> if (t.message.isNullOrBlank()) IOException("Could not open the book", t) else t
        is OutOfMemoryError -> IOException("Not enough memory to open this book", t)
        else -> IOException(t.message?.takeIf { it.isNotBlank() } ?: "Could not open the book", t)
    }

    private fun queryDisplayName(ctx: Context, uri: Uri): String? {
        if (uri.scheme == "file") return decodeLastSegment(uri)
        return try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (col >= 0) {
                        val name = cursor.getString(col)
                        if (name != null && name.isNotBlank()) name.trim() else null
                    } else {
                        null
                    }
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Removes abandoned staging files from crashed imports; recent ones may still be in flight. */
    private fun sweepStaleStaging(dir: File) {
        val files = dir.listFiles() ?: return
        val cutoff = System.currentTimeMillis() - STAGING_STALE_MS
        for (f in files) {
            if (f.isFile && f.name.startsWith(STAGING_PREFIX) && f.lastModified() < cutoff) {
                runCatching { f.delete() }
            }
        }
    }

    /** Source size in bytes for progress reporting, or -1 when the provider does not say. */
    private fun querySize(ctx: Context, uri: Uri): Long {
        if (uri.scheme == "file") {
            val file = uri.path?.let { File(it) }
            return if (file != null && file.isFile) file.length() else -1L
        }
        return try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val col = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (col >= 0 && !cursor.isNull(col)) cursor.getLong(col) else -1L
                } else {
                    -1L
                }
            } ?: -1L
        } catch (e: Exception) {
            -1L
        }
    }

    private fun decodeLastSegment(uri: Uri): String? {
        val raw = uri.lastPathSegment?.substringAfterLast('/') ?: return null
        val decoded = try {
            Uri.decode(raw)
        } catch (e: Exception) {
            raw
        }
        return decoded.trim().takeIf { it.isNotEmpty() }
    }

    // --------------------------------------------------------------- opening

    private fun openBlocking(ctx: Context, id: String): BookDocument {
        if (!isValidId(id)) throw IOException("Book not found")
        val meta = synchronized(storeLock) {
            loadLocked(ctx).firstOrNull { it.id == id }
        } ?: throw IOException("Book not found")
        val bookDir = File(libraryDir(ctx), id)
        if (!bookDir.isDirectory) throw IOException("Book files are missing")
        return when (meta.format) {
            BookFormat.EPUB -> openEpub(meta, bookDir)
            BookFormat.PDF -> PdfDocument.open(meta, ctx.cacheDir)
            BookFormat.TEXT -> TextDocument(meta, File(bookDir, "source.txt"))
            BookFormat.IMAGES, BookFormat.ARCHIVE -> openImageBook(ctx, meta, bookDir)
        }
    }

    private fun openEpub(meta: BookMeta, bookDir: File): BookDocument {
        val src = File(bookDir, "source.epub")
        if (!src.isFile) throw IOException("EPUB file is missing")
        val zip = try {
            ZipFile(src)
        } catch (e: IOException) {
            throw IOException("This EPUB is corrupt or unreadable", e)
        }
        try {
            val parsed = EpubParser.parse(zip, meta.title)
            return EpubDocument(meta, zip, parsed.spine, parsed.chapters, File(bookDir, "pages"))
        } catch (t: Throwable) {
            runCatching { zip.close() }
            throw if (t is IOException) t else IOException(t.message?.takeIf { it.isNotBlank() } ?: "Could not open EPUB", t)
        }
    }

    private fun openImageBook(ctx: Context, meta: BookMeta, bookDir: File): BookDocument {
        var index = ImageBookStore.read(bookDir, meta.title)
            ?: ImageBookStore.scanFallback(bookDir, meta.title)
        if (index == null) {
            // Self-heal a lost/corrupt pages.json for a stored archive by rescanning its central directory.
            val archive = File(bookDir, "source.cbz").takeIf { it.isFile }
                ?: File(bookDir, "source.zip").takeIf { it.isFile }
            if (archive != null) {
                index = ImageBookImporter.rebuildArchiveIndex(bookDir, archive, meta.title)
            }
        }
        val resolved = index ?: throw IOException("Book pages are missing")
        if (resolved.kind == ImageBookStore.KIND_ARCHIVE) {
            val archive = File(bookDir, resolved.source)
            if (!archive.isFile) throw IOException("Archive file is missing")
            val pageCache = File(File(ctx.cacheDir, ReaderFormats.PAGE_CACHE_DIR), meta.id)
            return LazyArchiveDocument(meta, archive, resolved.pages, resolved.chapters, pageCache)
        }
        return ImageBookDocument(meta, bookDir, resolved)
    }

    /** Fills in a missing cover (rendering it for PDFs / re-extracting for archives) and returns its path. */
    private fun ensureCoverBlocking(ctx: Context, id: String, maxWidth: Int): String? {
        if (!isValidId(id)) throw IOException("Book not found")
        val meta = synchronized(storeLock) {
            loadLocked(ctx).firstOrNull { it.id == id }
        } ?: throw IOException("Book not found")
        val bookDir = File(libraryDir(ctx), id)
        val existing = meta.coverPath
        if (existing != null && File(existing).isFile) return existing
        var generated: String? = null
        when (meta.format) {
            BookFormat.PDF -> {
                if (!File(meta.sourcePath).isFile) throw IOException("PDF file is missing")
                generated = PdfImporter.renderCover(meta, maxWidth)
            }
            BookFormat.ARCHIVE, BookFormat.IMAGES -> {
                val index = ImageBookStore.read(bookDir, meta.title)
                val first = index?.pages?.firstOrNull()
                if (index != null && first != null) {
                    generated = when (index.kind) {
                        ImageBookStore.KIND_ARCHIVE -> {
                            val archive = File(bookDir, index.source)
                            if (!archive.isFile) {
                                null
                            } else {
                                try {
                                    ZipFile(archive).use { zip -> extractArchiveCover(zip, bookDir, first) }
                                } catch (e: Exception) {
                                    null
                                }
                            }
                        }
                        ImageBookStore.KIND_FOLDER -> {
                            val candidate = File(index.source, first.name)
                            if (candidate.isFile) candidate.absolutePath else null
                        }
                        ImageBookStore.KIND_SINGLE -> {
                            val candidate = File(index.source)
                            if (candidate.isFile) candidate.absolutePath else null
                        }
                        else -> {
                            val legacy = File(bookDir, first.name)
                            if (legacy.isFile) legacy.absolutePath else null
                        }
                    }
                }
            }
            else -> {
                generated = null
            }
        }
        val cover = generated
        if (cover != null && File(cover).isFile) {
            synchronized(storeLock) {
                val books = loadLocked(ctx)
                val idx = books.indexOfFirst { it.id == id }
                if (idx >= 0) {
                    val updated = ArrayList<BookMeta>(books)
                    updated[idx] = books[idx].copy(coverPath = cover)
                    saveLocked(ctx, updated)
                }
            }
            return cover
        }
        return existing?.takeIf { File(it).isFile }
    }

    // ------------------------------------------------------------ JSON store

    private fun loadLocked(ctx: Context): List<BookMeta> {
        val file = libraryFile(ctx)
        if (!file.isFile) return emptyList()
        return try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("books") ?: return emptyList()
            val out = ArrayList<BookMeta>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val meta = metaFromJson(o) ?: continue
                out.add(meta)
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveLocked(ctx: Context, books: List<BookMeta>) {
        val root = JSONObject()
        root.put("version", JSON_VERSION)
        val arr = JSONArray()
        for (b in books) arr.put(metaToJson(b))
        root.put("books", arr)
        ReaderFormats.writeTextAtomically(libraryFile(ctx), root.toString(2))
    }

    private fun metaToJson(m: BookMeta): JSONObject {
        val o = JSONObject()
        o.put("id", m.id)
        o.put("title", m.title)
        o.put("author", m.author ?: JSONObject.NULL)
        o.put("format", m.format.name)
        o.put("sourcePath", m.sourcePath)
        o.put("coverPath", m.coverPath ?: JSONObject.NULL)
        o.put("pageCount", m.pageCount)
        o.put("addedAt", m.addedAt)
        o.put("lastReadAt", m.lastReadAt)
        o.put("lastPage", m.lastPage)
        o.put("rtl", m.rtl)
        o.put("language", m.language ?: JSONObject.NULL)
        o.put("source", m.source ?: JSONObject.NULL)
        return o
    }

    private fun JSONObject.nullableString(key: String): String? {
        if (!has(key)) return null
        val v = opt(key)
        if (v == null || v == JSONObject.NULL) return null
        return v.toString()
    }

    private fun metaFromJson(o: JSONObject): BookMeta? {
        val id = o.optString("id", "")
        if (!isValidId(id)) return null
        val formatName = o.optString("format", "")
        val format = BookFormat.values().firstOrNull { it.name == formatName } ?: return null
        val sourcePath = o.optString("sourcePath", "")
        if (sourcePath.isEmpty()) return null
        val title = o.optString("title", "").ifBlank { "Untitled" }
        return BookMeta(
            id = id,
            title = title,
            author = o.nullableString("author"),
            format = format,
            sourcePath = sourcePath,
            coverPath = o.nullableString("coverPath"),
            pageCount = o.optInt("pageCount", 0).coerceAtLeast(0),
            addedAt = o.optLong("addedAt", 0L),
            lastReadAt = o.optLong("lastReadAt", 0L),
            lastPage = o.optInt("lastPage", 0).coerceAtLeast(0),
            rtl = o.optBoolean("rtl", false),
            language = o.nullableString("language"),
            source = o.nullableString("source"),
        )
    }
}
