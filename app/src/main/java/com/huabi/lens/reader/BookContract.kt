package com.huabi.lens.reader

/**
 * Public contract of the reading engine, consumed by the reader UI.
 *
 * Everything in this file is stable API: the UI layer compiles against these
 * exact names, property orders and defaults. Implementation details live in
 * the internal classes of this package.
 */

/** Container / source kind of an imported book. */
enum class BookFormat { EPUB, PDF, TEXT, IMAGES, ARCHIVE }

/**
 * Library entry for one imported book.
 *
 * - [sourcePath] is the copied source file for EPUB/PDF/TEXT, the copied
 *   archive file for ARCHIVE, and the referenced original folder or single
 *   image file for IMAGES (folders and single images are never copied).
 *   ARCHIVE pages are read lazily from the archive; IMAGES pages are read
 *   directly from the referenced folder or file.
 * - [coverPath] is an absolute path to a cover image, or null when no cover
 *   is available yet. PDF covers are rendered on demand through
 *   [ReaderLibrary.ensureCover].
 * - [lastPage] is zero-based and clamped to the book's page range.
 * - [rtl] defaults to true for IMAGES/ARCHIVE (manga reading direction) and
 *   is taken from the EPUB spine progression for EPUBs.
 * - [source] records where the book came from (original file name, folder
 *   name or URI string) for display only.
 */
data class BookMeta(
    val id: String,
    val title: String,
    val author: String? = null,
    val format: BookFormat,
    val sourcePath: String,
    val coverPath: String? = null,
    val pageCount: Int = 0,
    val addedAt: Long = 0L,
    val lastReadAt: Long = 0L,
    val lastPage: Int = 0,
    val rtl: Boolean = false,
    val language: String? = null,
    val source: String? = null,
)

/**
 * One rendered page.
 *
 * - [BookPage.Text]: [text] is plain readable text (no ruby annotations, no
 *   scripts/styles). [html] is a cleaned HTML fragment (safe tags only,
 *   images inlined as data URIs) or null for plain-text books. [title] is
 *   the chapter or section title covering the page. TEXT books always return
 *   Text pages; EPUB returns Text for every page with readable text.
 * - [BookPage.Image]: [imagePath] is an absolute path to an image file on
 *   disk (extracted page or PDF render cache). PDF, IMAGES and ARCHIVE books
 *   always return Image pages; EPUB returns Image for image-only spine
 *   items or XHTML pages that only wrap a single image, with the image
 *   extracted under the book folder.
 */
sealed interface BookPage {
    data class Text(
        val index: Int,
        val text: String,
        val html: String? = null,
        val title: String? = null,
    ) : BookPage

    data class Image(
        val index: Int,
        val imagePath: String,
        val width: Int = 0,
        val height: Int = 0,
        val rtl: Boolean = false,
    ) : BookPage
}

/** Inclusive page range [startPage]..[endPage] for a chapter or section. */
data class Chapter(val index: Int, val title: String, val startPage: Int, val endPage: Int)

/**
 * An open book. Every implementation works from [kotlinx.coroutines.Dispatchers.IO]
 * and guards its own resources.
 *
 * Errors:
 * - [page] with an index outside `0 until pageCount` throws
 *   [IndexOutOfBoundsException].
 * - [page] after [close] throws [IllegalStateException].
 * - Render / read failures for an in-range page throw [java.io.IOException].
 */
interface BookDocument {
    val meta: BookMeta
    val pageCount: Int
    val chapters: List<Chapter>
    suspend fun page(index: Int): BookPage
    fun close()
}

/**
 * Optional progress and cooperative cancellation sink for imports.
 *
 * Callbacks run on the import worker thread, never on the main thread.
 * [onProgress] is throttled (a start event, updates at most every 256 KiB or
 * 100 ms of copied data, and a final event); [bytesTotal] is -1 when the
 * source size is unknown. Copied file imports report copied bytes; folder
 * imports report scanned files (bytesDone = files found, bytesTotal = -1).
 */
interface ImportObserver {
    fun onProgress(bytesDone: Long, bytesTotal: Long) {}
    /** Return true to abort the running import; it then fails with [ImportCancelledException]. */
    fun isCancelled(): Boolean = false
}

/** Failure reported when [ImportObserver.isCancelled] stops an import. */
class ImportCancelledException : java.io.IOException("Import cancelled")
