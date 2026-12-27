package com.huabi.lens.reader

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * EPUB book: one page per spine item. Page text and cleaned HTML are produced
 * on demand from the copied source.epub; images referenced by a text page are
 * inlined as data URIs, so the HTML is self-contained.
 *
 * Pages that carry an image and no readable text (image spine items, or an
 * XHTML wrapper around a single image) are extracted on demand to
 * `pages/epub-NNNN.<ext>` inside the book folder and returned as
 * [BookPage.Image], so manga and illustrated EPUBs render without a WebView.
 */
internal class EpubDocument(
    override val meta: BookMeta,
    private val zip: ZipFile,
    private val spine: List<EpubSpineItem>,
    override val chapters: List<Chapter>,
    private val pageDir: File,
) : BookDocument {

    private val lock = Any()
    private val pageLock = Any()
    private var closed = false

    override val pageCount: Int get() = spine.size

    private fun chapterTitleFor(index: Int): String {
        for (chapter in chapters) {
            if (index >= chapter.startPage && index <= chapter.endPage) return chapter.title
        }
        return meta.title
    }

    private fun ensureOpen() {
        synchronized(lock) {
            if (closed) throw IllegalStateException("Document is closed")
        }
    }

    override suspend fun page(index: Int): BookPage = withContext(Dispatchers.IO) {
        if (index < 0 || index >= spine.size) {
            throw IndexOutOfBoundsException("Page $index out of range 0..${spine.size - 1}")
        }
        ensureOpen()
        val item = spine[index]
        val title = chapterTitleFor(index)
        val ext = ReaderFormats.imageExtension(item.href)
        val isImageSpine = item.mediaType.startsWith("image/", ignoreCase = true) || ext != null
        if (isImageSpine) {
            // Image-only spine items (fixed-layout and manga-style EPUBs) become image pages.
            val bytes = readEntryOrNull(item.href, ReaderFormats.MAX_XHTML_BYTES)
            if (bytes != null) {
                val image = writePageImage(index, bytes)
                if (image != null) return@withContext image
            }
            return@withContext BookPage.Text(index = index, text = "", html = null, title = title)
        }
        val bytes = readEntryOrNull(item.href, ReaderFormats.MAX_XHTML_BYTES)
            ?: return@withContext BookPage.Text(index = index, text = "", html = null, title = title)
        val raw = ReaderFormats.decodeUtf8(bytes)
        val budget = longArrayOf(ReaderFormats.MAX_INLINE_PAGE_BYTES)
        val cleaned = EpubHtml.clean(raw) { src -> resolveImage(src, item.href, budget) }
        if (cleaned.text.isBlank()) {
            // An XHTML wrapper around a single image (common for illustrations and manga pages)
            // is served as an image page so no image data is lost in text rendering.
            val image = imageFromSingleImageHtml(index, cleaned.html)
            if (image != null) return@withContext image
        }
        BookPage.Text(
            index = index,
            text = cleaned.text,
            html = cleaned.html.ifBlank { null },
            title = title,
        )
    }

    private fun isWrapperMarkupOnly(fragment: String): Boolean {
        var i = 0
        val n = fragment.length
        while (i < n) {
            val c = fragment[i]
            if (c.isWhitespace()) {
                i++
                continue
            }
            if (c != '<') return false
            val gt = fragment.indexOf('>', i)
            if (gt < 0) return false
            val tag = fragment.substring(i + 1, gt).trim()
            val name = tag.trimStart('/').substringBefore(' ').substringBefore('/').lowercase(Locale.ROOT)
            if (name !in WRAPPER_TAGS) return false
            i = gt + 1
        }
        return true
    }

    private fun imageFromSingleImageHtml(index: Int, html: String): BookPage.Image? {
        val start = html.indexOf("<img ")
        if (start < 0) return null
        if (html.indexOf("<img ", start + 1) >= 0) return null
        val end = html.indexOf("/>", start)
        if (end < 0) return null
        if (!isWrapperMarkupOnly(html.substring(0, start))) return null
        if (!isWrapperMarkupOnly(html.substring(end + 2))) return null
        val srcStart = html.indexOf("src=\"data:image/", start)
        if (srcStart < 0 || srcStart > end) return null
        val valueStart = srcStart + 5
        val valueEnd = html.indexOf('"', valueStart)
        if (valueEnd < 0 || valueEnd > end) return null
        val bytes = decodeDataUri(html.substring(valueStart, valueEnd)) ?: return null
        return writePageImage(index, bytes)
    }

    private fun decodeDataUri(uri: String): ByteArray? {
        if (!uri.startsWith("data:image/")) return null
        val comma = uri.indexOf(',')
        if (comma < 0) return null
        val meta = uri.substring(5, comma)
        if (!meta.endsWith(";base64")) return null
        return try {
            Base64.decode(uri.substring(comma + 1), Base64.DEFAULT)
        } catch (e: RuntimeException) {
            null
        }
    }

    /** Writes (or reuses) an extracted EPUB image page under pageDir and returns its Image page. */
    private fun writePageImage(index: Int, bytes: ByteArray): BookPage.Image? {
        if (bytes.isEmpty() || bytes.size > ReaderFormats.MAX_XHTML_BYTES) return null
        val ext = ReaderFormats.imageExtensionFromBytes(bytes) ?: return null
        val file = File(pageDir, "epub-" + index.toString().padStart(4, '0') + "." + ext)
        if (!file.isFile || file.length() != bytes.size.toLong()) {
            synchronized(pageLock) {
                val tmp = File(pageDir, file.name + ".tmp")
                try {
                    if (!pageDir.exists()) pageDir.mkdirs()
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(file) || file.length() != bytes.size.toLong()) {
                        tmp.copyTo(file, overwrite = true)
                        tmp.delete()
                    }
                } catch (e: IOException) {
                    tmp.delete()
                    return null
                }
            }
        }
        val dims = ReaderFormats.readImageDimensions(file)
        return BookPage.Image(
            index = index,
            imagePath = file.absolutePath,
            width = dims.first,
            height = dims.second,
            rtl = meta.rtl,
        )
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            runCatching { zip.close() }
        }
    }

    /** Reads a zip entry under the document lock; null on missing/oversize/corrupt entries. */
    private fun readEntryOrNull(path: String, maxBytes: Long): ByteArray? {
        synchronized(lock) {
            if (closed) throw IllegalStateException("Document is closed")
            return try {
                if (maxBytes <= 0L) {
                    null
                } else {
                    EpubParser.readZipBytes(zip, path, maxBytes)
                }
            } catch (e: IOException) {
                null
            } catch (e: OutOfMemoryError) {
                null
            }
        }
    }

    private fun dataImageUri(bytes: ByteArray): String? {
        if (bytes.isEmpty() || bytes.size > ReaderFormats.MAX_INLINE_IMAGE_BYTES) return null
        val ext = ReaderFormats.imageExtensionFromBytes(bytes) ?: return null
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return "data:${ReaderFormats.imageMimeType(ext)};base64,$encoded"
    }

    private fun resolveImage(src: String, baseHref: String, budget: LongArray): String? {
        if (src.startsWith("data:image/")) {
            if (src.length > ReaderFormats.MAX_INLINE_IMAGE_BYTES * 2) return null
            return src
        }
        val path = EpubPaths.resolve(EpubPaths.dirOf(baseHref), src) ?: return null
        val limit = minOf(ReaderFormats.MAX_INLINE_IMAGE_BYTES, budget[0])
        if (limit <= 0L) return null
        val bytes = readEntryOrNull(path, limit) ?: return null
        if (bytes.isEmpty() || bytes.size > budget[0]) return null
        val uri = dataImageUri(bytes) ?: return null
        budget[0] -= bytes.size.toLong()
        return uri
    }

    private companion object {
        /** Tags that may wrap a single image without adding readable content. */
        val WRAPPER_TAGS = setOf("div", "p", "figure", "section", "span", "center", "article", "main")
    }
}

/** Copies an EPUB into its book folder, validates it and extracts metadata and cover. */
internal object EpubImporter {

    fun import(
        bookDir: File,
        id: String,
        source: File,
        displayName: String,
        origin: String,
        staged: Boolean,
        observer: ImportObserver?,
    ): BookMeta {
        val dest = File(bookDir, "source.epub")
        if (staged) {
            // The URI import already streamed the bytes once into its staging file; adopt it by rename.
            val total = source.length()
            ReaderFormats.moveOrCopyInto(source, dest, ReaderFormats.MAX_IMPORT_BYTES, null)
            observer?.onProgress(total, total)
        } else {
            ReaderFormats.copyFileBounded(source, dest, ReaderFormats.MAX_IMPORT_BYTES, observer, source.length())
        }
        val fallbackTitle = ReaderFormats.titleFromName(displayName)

        val fromZip: Pair<ParsedEpub, ByteArray?> = try {
            ZipFile(dest).use { zip ->
                val result = EpubParser.parse(zip, fallbackTitle)
                val href = result.coverHref
                val bytes: ByteArray? = if (href != null) {
                    try {
                        EpubParser.readZipBytes(zip, href, ReaderFormats.MAX_COVER_BYTES)
                    } catch (e: IOException) {
                        null
                    }
                } else {
                    null
                }
                Pair(result, bytes)
            }
        } catch (e: ZipException) {
            throw IOException("This EPUB is corrupt or unreadable", e)
        }
        val parsed = fromZip.first
        val coverBytes = fromZip.second

        var coverPath: String? = null
        if (coverBytes != null) {
            val ext = ReaderFormats.imageExtensionFromBytes(coverBytes)
            if (ext != null) {
                val coverFile = File(bookDir, "cover.$ext")
                coverFile.writeBytes(coverBytes)
                coverPath = coverFile.absolutePath
            }
        }

        val title = parsed.title?.takeIf { it.isNotBlank() } ?: fallbackTitle
        val now = System.currentTimeMillis()
        return BookMeta(
            id = id,
            title = title,
            author = parsed.author?.takeIf { it.isNotBlank() },
            format = BookFormat.EPUB,
            sourcePath = dest.absolutePath,
            coverPath = coverPath,
            pageCount = parsed.spine.size,
            addedAt = now,
            lastReadAt = 0L,
            lastPage = 0,
            rtl = parsed.rtl,
            language = parsed.language?.takeIf { it.isNotBlank() },
            source = origin,
        )
    }
}
