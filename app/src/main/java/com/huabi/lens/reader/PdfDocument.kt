package com.huabi.lens.reader

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** Sub-folder of cacheDir holding rendered PDF page images, one folder per book id. */
internal const val PDF_CACHE_DIR = "reader_pdf"

/**
 * Renders one PDF page to a PNG file at [maxWidth] (bounded further by the
 * height cap so extreme page aspect ratios cannot allocate giant bitmaps).
 * Serialized by the caller. Returns the pixel size written.
 */
private fun renderPdfPageToFile(renderer: PdfRenderer, index: Int, maxWidth: Int, outFile: File): Pair<Int, Int> {
    var outW = 1
    var outH = 1
    renderer.openPage(index).use { page ->
        val pw = page.width.coerceAtLeast(1)
        val ph = page.height.coerceAtLeast(1)
        val scale = minOf(
            maxWidth.toFloat() / pw.toFloat(),
            ReaderFormats.PDF_RENDER_MAX_HEIGHT.toFloat() / ph.toFloat(),
        )
        val w = (pw * scale).roundToInt().coerceAtLeast(1)
        val h = (ph * scale).roundToInt().coerceAtLeast(1)
        outW = w
        outH = h
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            val matrix = Matrix()
            matrix.setScale(w.toFloat() / pw.toFloat(), h.toFloat() / ph.toFloat())
            page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            val parent = outFile.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            val tmp = File(outFile.absolutePath + ".tmp")
            try {
                tmp.outputStream().use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        throw IOException("Could not encode page image")
                    }
                }
                if (!tmp.renameTo(outFile)) {
                    tmp.copyTo(outFile, overwrite = true)
                    tmp.delete()
                }
            } catch (e: Throwable) {
                tmp.delete()
                throw e
            }
        } finally {
            bitmap.recycle()
        }
    }
    return outW to outH
}

/**
 * Renders a page with adaptive memory backoff: starts at [ReaderFormats.PDF_RENDER_MAX_WIDTH]
 * and retries at half width on [OutOfMemoryError] down to
 * [ReaderFormats.PDF_RENDER_MIN_WIDTH] before giving up with an [IOException].
 * Keeps huge PDFs usable on low-memory devices without ever holding more
 * than one page bitmap at a time.
 */
private fun renderPdfPageAdaptive(renderer: PdfRenderer, index: Int, outFile: File): Pair<Int, Int> {
    var width = ReaderFormats.PDF_RENDER_MAX_WIDTH
    while (true) {
        try {
            return renderPdfPageToFile(renderer, index, width, outFile)
        } catch (e: OutOfMemoryError) {
            if (width <= ReaderFormats.PDF_RENDER_MIN_WIDTH) {
                throw IOException("Not enough memory to render page $index", e)
            }
            width = maxOf(ReaderFormats.PDF_RENDER_MIN_WIDTH, width / 2)
        } catch (e: IOException) {
            throw e
        } catch (e: IndexOutOfBoundsException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Could not render page $index", e)
        }
    }
}

/**
 * PDF book backed by the platform [PdfRenderer].
 *
 * All renderer access is serialized on [lock] (PdfRenderer is not thread
 * safe and allows one open page at a time). Pages are rendered lazily to
 * `cacheDir/reader_pdf/<id>/page-NNNN.png` and reused across opens while the
 * cache survives. Every render target is filled white first.
 */
internal class PdfDocument(
    override val meta: BookMeta,
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    private val cacheDir: File,
) : BookDocument {

    private val lock = Any()
    private var closed = false

    /** Captured once at open: the renderer must not be queried after close. */
    private val totalPages: Int = renderer.pageCount

    override val pageCount: Int get() = totalPages

    override val chapters: List<Chapter>
        get() = listOf(Chapter(0, meta.title, 0, (totalPages - 1).coerceAtLeast(0)))

    override suspend fun page(index: Int): BookPage = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (closed) throw IllegalStateException("Document is closed")
        }
        if (index < 0 || index >= totalPages) {
            throw IndexOutOfBoundsException("Page $index out of range 0..${totalPages - 1}")
        }
        val outFile = File(cacheDir, "page-" + index.toString().padStart(4, '0') + ".png")
        val cached = if (outFile.isFile && outFile.length() > 0L) outFile else null
        if (cached != null) {
            val dims = ReaderFormats.readImageDimensions(cached)
            return@withContext BookPage.Image(
                index = index,
                imagePath = cached.absolutePath,
                width = dims.first,
                height = dims.second,
                rtl = meta.rtl,
            )
        }
        val size: Pair<Int, Int> = synchronized(lock) {
            if (closed) throw IllegalStateException("Document is closed")
            val dims = if (outFile.isFile && outFile.length() > 0L) {
                // Another coroutine rendered this page while we waited for the lock.
                ReaderFormats.readImageDimensions(outFile)
            } else {
                val rendered = renderPdfPageAdaptive(renderer, index, outFile)
                pruneCacheLocked(outFile)
                rendered
            }
            dims
        }
        BookPage.Image(
            index = index,
            imagePath = outFile.absolutePath,
            width = size.first,
            height = size.second,
            rtl = meta.rtl,
        )
    }

    /**
     * Keeps the disk page cache bounded for long PDFs: after rendering a
     * page, delete the least-recently-rendered PNGs beyond [MAX_CACHE_FILES]
     * or [MAX_CACHE_BYTES], never touching the page just rendered. This keeps
     * a 1,000-page PDF from filling the phone's cache directory while still
     * making re-reads near the current position instant.
     */
    private fun pruneCacheLocked(keep: File) {
        val files = cacheDir.listFiles { f ->
            f.isFile && f.name.startsWith("page-") && f.name.endsWith(".png")
        } ?: return
        if (files.size <= MAX_CACHE_FILES) {
            var total = 0L
            for (f in files) total += f.length()
            if (total <= MAX_CACHE_BYTES) return
        }
        val sorted = files.sortedBy { it.lastModified() }
        var total = sorted.sumOf { it.length() }
        var count = sorted.size
        for (f in sorted) {
            if (count <= MAX_CACHE_FILES && total <= MAX_CACHE_BYTES) break
            if (f == keep) continue
            val len = f.length()
            if (f.delete()) {
                total -= len
                count--
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
    }

    companion object {
        private const val MAX_CACHE_FILES = 180
        private const val MAX_CACHE_BYTES = 192L * 1024L * 1024L

        fun open(meta: BookMeta, cacheRoot: File): PdfDocument {
            val source = File(meta.sourcePath)
            if (!source.isFile) throw IOException("PDF file is missing")
            val pfd = try {
                ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
            } catch (e: Exception) {
                throw IOException("Could not open PDF", e)
            }
            val renderer: PdfRenderer = try {
                PdfRenderer(pfd)
            } catch (e: SecurityException) {
                runCatching { pfd.close() }
                throw IOException("This PDF is password-protected and cannot be opened", e)
            } catch (e: Exception) {
                runCatching { pfd.close() }
                throw IOException("This PDF is corrupt or unreadable", e)
            }
            try {
                if (renderer.pageCount <= 0) throw IOException("This PDF has no pages")
            } catch (t: Throwable) {
                runCatching { renderer.close() }
                runCatching { pfd.close() }
                throw if (t is IOException) t else IOException("This PDF is corrupt or unreadable", t)
            }
            val dir = File(File(cacheRoot, PDF_CACHE_DIR), meta.id)
            dir.mkdirs()
            return PdfDocument(meta, pfd, renderer, dir)
        }
    }
}

/**
 * Validates a PDF with [PdfRenderer], adopts/copies it into source.pdf and
 * records its page count. No page is rendered during import: covers are
 * rendered on demand through [renderCover] (bounded width), so importing a
 * huge PDF stays a pure streaming copy plus a renderer open. Password-
 * protected, corrupt, empty and unsupported files fail with a readable message.
 */
internal object PdfImporter {

    fun import(
        bookDir: File,
        id: String,
        source: File,
        displayName: String,
        origin: String,
        staged: Boolean,
        observer: ImportObserver?,
    ): BookMeta {
        val dest = File(bookDir, "source.pdf")
        if (staged) {
            // The URI import already streamed the bytes once into its staging file; adopt it by rename.
            val total = source.length()
            ReaderFormats.moveOrCopyInto(source, dest, ReaderFormats.MAX_IMPORT_BYTES, null)
            observer?.onProgress(total, total)
        } else {
            ReaderFormats.copyFileBounded(source, dest, ReaderFormats.MAX_IMPORT_BYTES, observer, source.length())
        }
        val title = ReaderFormats.titleFromName(displayName)
        var pageCount = 0
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            val descriptor = ParcelFileDescriptor.open(dest, ParcelFileDescriptor.MODE_READ_ONLY)
            pfd = descriptor
            val opened: PdfRenderer = try {
                PdfRenderer(descriptor)
            } catch (e: SecurityException) {
                throw IOException("This PDF is password-protected and cannot be opened", e)
            } catch (e: Exception) {
                throw IOException("This PDF is corrupt or unreadable", e)
            }
            renderer = opened
            pageCount = opened.pageCount
            if (pageCount <= 0) throw IOException("This PDF has no pages")
        } finally {
            val r = renderer
            if (r != null) runCatching { r.close() }
            val p = pfd
            if (p != null) runCatching { p.close() }
        }
        return BookMeta(
            id = id,
            title = title,
            author = null,
            format = BookFormat.PDF,
            sourcePath = dest.absolutePath,
            coverPath = null,
            pageCount = pageCount,
            addedAt = System.currentTimeMillis(),
            lastReadAt = 0L,
            lastPage = 0,
            rtl = false,
            language = null,
            source = origin,
        )
    }

    /**
     * Renders page 1 of a stored PDF to `<bookDir>/cover.png` at [maxWidth]
     * (clamped to 160..640 px) and returns the cover path. Only one page
     * bitmap is allocated, then recycled.
     */
    fun renderCover(meta: BookMeta, maxWidth: Int = ReaderFormats.PDF_COVER_MAX_WIDTH): String {
        val source = File(meta.sourcePath)
        if (!source.isFile) throw IOException("PDF file is missing")
        val coverFile = File(source.parentFile, "cover.png")
        val pfd = try {
            ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (e: Exception) {
            throw IOException("Could not open PDF", e)
        }
        val renderer: PdfRenderer = try {
            PdfRenderer(pfd)
        } catch (e: SecurityException) {
            runCatching { pfd.close() }
            throw IOException("This PDF is password-protected and cannot be opened", e)
        } catch (e: Exception) {
            runCatching { pfd.close() }
            throw IOException("This PDF is corrupt or unreadable", e)
        }
        try {
            if (renderer.pageCount <= 0) throw IOException("This PDF has no pages")
            renderPdfPageToFile(renderer, 0, maxWidth.coerceIn(160, 640), coverFile)
        } finally {
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
        if (!coverFile.isFile || coverFile.length() <= 0L) {
            coverFile.delete()
            throw IOException("Could not render the PDF cover")
        }
        return coverFile.absolutePath
    }
}
