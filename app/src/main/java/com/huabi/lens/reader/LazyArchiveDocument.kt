package com.huabi.lens.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipFile

/**
 * Bounded LRU disk cache for lazily extracted page images (archive pages and
 * other transient page files). Only the file names/sizes are tracked in
 * memory; eviction deletes least-recently-used files from [dir] so a 400 MB+
 * archive never pins more than [maxBytes] / [maxFiles] in cache storage.
 *
 * All public methods are synchronized on an internal lock; the cache is safe
 * to share between coroutines.
 */
internal class LazyPageCache(
    private val dir: File,
    private val maxFiles: Int = ReaderFormats.PAGE_CACHE_MAX_FILES,
    private val maxBytes: Long = ReaderFormats.PAGE_CACHE_MAX_BYTES,
) {
    private val lock = Any()
    private val entries = LinkedHashMap<String, Long>(16, 0.75f, true)
    private var trackedBytes = 0L
    private val dims = HashMap<String, Pair<Int, Int>>()

    init {
        // Account for files left in the cache by a previous session.
        val existing = dir.listFiles()
        if (existing != null) {
            for (f in existing) {
                if (f.isFile && !f.name.endsWith(".tmp")) {
                    val len = f.length()
                    entries[f.name] = len
                    trackedBytes += len
                }
            }
        }
    }

    /** Existing cached file for [name], touched as most recently used; null when absent. */
    fun existing(name: String): File? = synchronized(lock) {
        val file = File(dir, name)
        if (file.isFile && file.length() > 0L) {
            entries[name] = file.length()
            file
        } else {
            null
        }
    }

    /** Pixel dimensions for [name], measured once per session via a bounds-only decode. */
    fun dimensionsOf(name: String, file: File): Pair<Int, Int> = synchronized(lock) {
        val known = dims[name]
        if (known != null) {
            known
        } else {
            val measured = ReaderFormats.readImageDimensions(file)
            if (dims.size >= DIMS_CACHE_MAX) dims.clear()
            dims[name] = measured
            measured
        }
    }

    /**
     * Streams one page into the cache through [writer] (which returns the
     * bytes written), commits it atomically, and evicts least-recently-used
     * files beyond the count/byte caps. [name] itself is never evicted.
     */
    fun extract(name: String, writer: (OutputStream) -> Long): File = synchronized(lock) {
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Could not create the page cache")
        val target = File(dir, name)
        val tmp = File(dir, name + ".tmp")
        try {
            val written: Long = tmp.outputStream().use { out -> writer(out) }
            if (written <= 0L) throw IOException("Page image is empty")
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
            val size = target.length().coerceAtLeast(1L)
            entries.remove(name)
            entries[name] = size
            dims.remove(name)
            trimLocked(keep = name)
            target
        } catch (e: Throwable) {
            tmp.delete()
            target.delete()
            entries.remove(name)
            throw e
        }
    }

    /** Names currently tracked as cached files, least recently used first. */
    fun cachedNames(): List<String> = synchronized(lock) { entries.keys.toList() }

    /** Total bytes of tracked cached files. */
    fun cachedBytes(): Long = synchronized(lock) { trackedBytes }

    /** Deletes every tracked cache file. */
    fun clear() {
        synchronized(lock) {
            for (name in entries.keys) File(dir, name).delete()
            entries.clear()
            dims.clear()
            trackedBytes = 0L
        }
    }

    private fun trimLocked(keep: String) {
        var sum = 0L
        for (v in entries.values) sum += v
        trackedBytes = sum
        val iterator = entries.entries.iterator()
        while ((entries.size > maxFiles || trackedBytes > maxBytes) && iterator.hasNext()) {
            val entry = iterator.next()
            val victim = entry.key
            if (victim == keep) continue
            val size = entry.value
            iterator.remove()
            dims.remove(victim)
            trackedBytes -= size
            File(dir, victim).delete()
        }
    }

    private companion object {
        const val DIMS_CACHE_MAX = 64
    }
}

/**
 * Archive (CBZ/ZIP) book that is read lazily.
 *
 * The source archive is kept intact in the book folder and only its central
 * directory is indexed at import; nothing is extracted up front. [page]
 * streams the requested entry into a bounded page cache under cacheDir
 * (decompression happens on demand, bounded per entry), so a 400 MB+ archive
 * costs one archive copy on import and at most the cache cap of extra disk
 * space later. Natural page order and chapters come from the persisted index.
 *
 * All zip access is serialized on [lock]; [close] releases the archive handle.
 */
internal class LazyArchiveDocument(
    override val meta: BookMeta,
    private val archive: File,
    private val pages: List<ImagePageEntry>,
    override val chapters: List<Chapter>,
    cacheDir: File,
    maxCacheFiles: Int = ReaderFormats.PAGE_CACHE_MAX_FILES,
    maxCacheBytes: Long = ReaderFormats.PAGE_CACHE_MAX_BYTES,
) : BookDocument {

    private val lock = Any()
    private var closed = false
    private var zip: ZipFile? = null
    private val cache = LazyPageCache(cacheDir, maxCacheFiles, maxCacheBytes)

    override val pageCount: Int get() = pages.size

    override suspend fun page(index: Int): BookPage = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (closed) throw IllegalStateException("Document is closed")
        }
        if (index < 0 || index >= pages.size) {
            throw IndexOutOfBoundsException("Page $index out of range 0..${pages.size - 1}")
        }
        val entry = pages[index]
        val cacheName = "p" + index.toString().padStart(4, '0') + "." + entry.ext
        val cached = cache.existing(cacheName)
        if (cached != null) {
            val dims = cache.dimensionsOf(cacheName, cached)
            return@withContext BookPage.Image(
                index = index,
                imagePath = cached.absolutePath,
                width = dims.first,
                height = dims.second,
                rtl = meta.rtl,
            )
        }
        val extracted: Pair<File, Pair<Int, Int>> = synchronized(lock) {
            if (closed) throw IllegalStateException("Document is closed")
            // Another coroutine may have extracted this page while we waited for the lock.
            val again = cache.existing(cacheName)
            if (again != null) {
                again to cache.dimensionsOf(cacheName, again)
            } else {
                val z = ensureZipLocked()
                val zipEntry = z.getEntry(entry.rawEntryName())
                    ?: throw IOException("Page image is missing from the archive")
                if (zipEntry.size > ReaderFormats.MAX_LAZY_PAGE_BYTES) {
                    throw IOException("Page image is too large")
                }
                val file = try {
                    cache.extract(cacheName) { out ->
                        z.getInputStream(zipEntry).use { input ->
                            ReaderFormats.boundedCopy(input, out, ReaderFormats.MAX_LAZY_PAGE_BYTES)
                        }
                    }
                } catch (e: IOException) {
                    throw IOException("Could not read page ${index + 1} from the archive", e)
                } catch (e: OutOfMemoryError) {
                    throw IOException("Not enough memory to read page ${index + 1}", e)
                }
                file to cache.dimensionsOf(cacheName, file)
            }
        }
        BookPage.Image(
            index = index,
            imagePath = extracted.first.absolutePath,
            width = extracted.second.first,
            height = extracted.second.second,
            rtl = meta.rtl,
        )
    }

    private fun ensureZipLocked(): ZipFile {
        val current = zip
        if (current != null) return current
        if (!archive.isFile) throw IOException("Archive file is missing")
        val opened = try {
            ZipFile(archive)
        } catch (e: IOException) {
            throw IOException("This archive is corrupt or unreadable", e)
        }
        zip = opened
        return opened
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            val current = zip
            zip = null
            if (current != null) runCatching { current.close() }
        }
    }
}

/**
 * Scans the zip central directory only (no decompression) and returns the
 * visible, safe, natural-sorted image entries that become pages. Rejects
 * absolute paths, drive letters, ".." traversal, hidden/metadata entries and
 * non-image files; enforces the entry-count, page-count and declared-size caps.
 */
internal fun scanArchiveImageEntries(zip: ZipFile): List<ImagePageEntry> {
    ReaderFormats.validateZip(zip, ReaderFormats.MAX_ZIP_ENTRIES, ReaderFormats.MAX_ARCHIVE_TOTAL_BYTES)
    val found = ArrayList<Triple<String, String, Long>>() // normalised name, raw entry name, size
    val all = zip.entries()
    while (all.hasMoreElements()) {
        val entry = all.nextElement()
        if (entry.isDirectory) continue
        // Only visible, root-relative image entries become pages. Unsafe names
        // (absolute paths, drive letters, ".." traversal) are rejected here.
        val normalized = ReaderFormats.normalizeZipName(entry.name) ?: continue
        if (ReaderFormats.isHiddenPath(normalized)) continue
        if (ReaderFormats.imageExtension(normalized) == null) continue
        if (entry.size > ReaderFormats.MAX_LAZY_PAGE_BYTES) continue
        found.add(Triple(normalized, entry.name, entry.size))
        if (found.size > ReaderFormats.MAX_PAGES) {
            throw IOException("Too many images in archive (limit ${ReaderFormats.MAX_PAGES})")
        }
    }
    if (found.isEmpty()) throw IOException("No images found in archive")
    found.sortWith { a, b -> ReaderFormats.naturalCompare(a.first, b.first) }
    val pages = ArrayList<ImagePageEntry>(found.size)
    for (item in found) {
        val ext = ReaderFormats.imageExtension(item.first) ?: continue
        val raw = if (item.second == item.first) "" else item.second
        pages.add(ImagePageEntry(item.first, ext, item.third, raw))
    }
    return pages
}

/**
 * Best-effort cover extraction for lazy archives: streams only the first page
 * to `<bookDir>/cover.<ext>` inside the cover size cap. Returns null when the
 * first page is too large or unreadable. Observer cancellation propagates.
 */
internal fun extractArchiveCover(
    zip: ZipFile,
    bookDir: File,
    first: ImagePageEntry?,
    observer: ImportObserver? = null,
): String? {
    if (first == null) return null
    if (first.size > ReaderFormats.MAX_COVER_BYTES) return null
    ReaderFormats.checkCancelled(observer)
    val entry = zip.getEntry(first.rawEntryName()) ?: return null
    if (entry.size > ReaderFormats.MAX_COVER_BYTES) return null
    val coverFile = File(bookDir, "cover." + first.ext)
    val tmp = File(bookDir, "cover." + first.ext + ".tmp")
    return try {
        val copied = tmp.outputStream().use { out ->
            zip.getInputStream(entry).use { input ->
                ReaderFormats.boundedCopy(input, out, ReaderFormats.MAX_COVER_BYTES)
            }
        }
        ReaderFormats.checkCancelled(observer)
        if (copied <= 0L) {
            tmp.delete()
            null
        } else {
            if (!tmp.renameTo(coverFile)) {
                coverFile.delete()
                if (!tmp.renameTo(coverFile)) {
                    tmp.copyTo(coverFile, overwrite = true)
                    tmp.delete()
                }
            }
            coverFile.absolutePath
        }
    } catch (e: ImportCancelledException) {
        tmp.delete()
        throw e
    } catch (e: IOException) {
        tmp.delete()
        null
    } catch (e: OutOfMemoryError) {
        tmp.delete()
        null
    }
}
