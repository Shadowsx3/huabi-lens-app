package com.huabi.lens.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * One page of an IMAGES/ARCHIVE book. [name] is the normalised relative path
 * (inside a referenced folder, the archive entry path, or the book-folder
 * path for a legacy copied layout). [entryName] is the raw archive entry name
 * when it differs from [name] (for example "./ch1/2.jpg"); empty for folders.
 * [ext] is the normalised image extension; [size] is the known byte size or -1.
 */
internal data class ImagePageEntry(
    val name: String,
    val ext: String,
    val size: Long = -1L,
    val entryName: String = "",
) {
    /** Raw zip entry name used for extraction/lookup. */
    fun rawEntryName(): String = if (entryName.isNotEmpty()) entryName else name
}

/**
 * Persisted page index of an image-based book (pages.json in the book folder).
 *
 * - [KIND_ARCHIVE]: [source] is the archive file name inside the book folder;
 *   pages are streamed out of the archive lazily on demand.
 * - [KIND_FOLDER]: [source] is the absolute path of the referenced folder;
 *   page names are relative paths inside it and are read in place.
 * - [KIND_SINGLE]: [source] is the absolute path of the referenced image file.
 * - [KIND_LEGACY]: v1 layout where pages were copied under `pages/` inside the
 *   book folder; page names are book-folder-relative paths.
 */
internal data class ImageBookIndex(
    val kind: String,
    val source: String,
    val pages: List<ImagePageEntry>,
    val chapters: List<Chapter>,
)

/**
 * Groups already-ordered image names into chapters by their top-level folder
 * ("ch1/001.jpg" belongs to chapter "ch1"). Pages at the root get the book
 * title; a flat list yields exactly one chapter.
 */
internal fun buildImageChapters(names: List<String>, fallbackTitle: String): List<Chapter> {
    val fallback = fallbackTitle.trim().ifEmpty { "Untitled" }
    if (names.isEmpty()) return listOf(Chapter(0, fallback, 0, 0))
    val out = ArrayList<Chapter>()
    var i = 0
    while (i < names.size) {
        val key = topLevelKey(names[i])
        var j = i
        while (j + 1 < names.size && topLevelKey(names[j + 1]) == key) j++
        out.add(Chapter(out.size, if (key.isEmpty()) fallback else key, i, j))
        i = j + 1
    }
    return out
}

private fun topLevelKey(name: String): String {
    val slash = name.indexOf('/')
    return if (slash > 0) name.substring(0, slash).trim() else ""
}

/** Reads and writes the pages.json index of IMAGES/ARCHIVE books. */
internal object ImageBookStore {
    const val KIND_ARCHIVE = "archive"
    const val KIND_FOLDER = "folder"
    const val KIND_SINGLE = "single"
    const val KIND_LEGACY = "legacy"

    private const val INDEX_FILE = "pages.json"

    fun write(bookDir: File, kind: String, source: String, pages: List<ImagePageEntry>, chapters: List<Chapter>) {
        val root = JSONObject()
        root.put("version", 2)
        root.put("lazy", true)
        root.put("kind", kind)
        root.put("source", source)
        val pageArray = JSONArray()
        for (p in pages) {
            pageArray.put(
                JSONObject()
                    .put("name", p.name)
                    .put("ext", p.ext)
                    .put("size", p.size)
                    .put("entry", p.entryName)
            )
        }
        val chapterArray = JSONArray()
        for (c in chapters) {
            chapterArray.put(
                JSONObject()
                    .put("index", c.index)
                    .put("title", c.title)
                    .put("startPage", c.startPage)
                    .put("endPage", c.endPage)
            )
        }
        root.put("pages", pageArray)
        root.put("chapters", chapterArray)
        ReaderFormats.writeTextAtomically(File(bookDir, INDEX_FILE), root.toString())
    }

    fun read(bookDir: File, fallbackTitle: String): ImageBookIndex? {
        val file = File(bookDir, INDEX_FILE)
        if (!file.isFile) return null
        return try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("pages") ?: return null
            if (arr.length() == 0) return null
            val lazy = root.optBoolean("lazy", false)
            if (lazy) {
                val kind = root.optString("kind", "")
                if (kind != KIND_ARCHIVE && kind != KIND_FOLDER && kind != KIND_SINGLE) return null
                val source = root.optString("source", "")
                if (source.isEmpty()) return null
                // Archive sources are plain file names inside the book folder, never paths.
                if (kind == KIND_ARCHIVE && EpubPaths.normalize(source) != source) return null
                val pages = ArrayList<ImagePageEntry>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name", "")
                    val safe = EpubPaths.normalize(name) ?: continue
                    if (safe != name) continue
                    val ext = o.optString("ext", "").ifBlank { ReaderFormats.imageExtension(name) ?: "jpg" }
                    val rawEntry = o.optString("entry", "")
                    // Keep the raw zip entry name only when it normalises to the same safe path.
                    var entryName = ""
                    if (rawEntry.isNotEmpty() && rawEntry != name) {
                        if (ReaderFormats.normalizeZipName(rawEntry) != safe) continue
                        entryName = rawEntry
                    }
                    pages.add(ImagePageEntry(safe, ext, o.optLong("size", -1L), entryName))
                }
                if (pages.isEmpty()) return null
                ImageBookIndex(kind, source, pages, readChapters(root, pages, fallbackTitle))
            } else {
                // v1 layout: pages were copied to pages/pNNNN.ext inside the book folder.
                val pages = ArrayList<ImagePageEntry>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val rawFile = o.optString("file", "")
                    val safe = EpubPaths.normalize(rawFile) ?: continue
                    if (safe != rawFile) continue
                    val ext = ReaderFormats.imageExtension(safe) ?: "jpg"
                    pages.add(ImagePageEntry(safe, ext, -1L))
                }
                if (pages.isEmpty()) return null
                ImageBookIndex(KIND_LEGACY, "", pages, readChapters(root, pages, fallbackTitle))
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun readChapters(root: JSONObject, pages: List<ImagePageEntry>, fallbackTitle: String): List<Chapter> {
        val count = pages.size
        val chapters = ArrayList<Chapter>()
        val chapterArray = root.optJSONArray("chapters")
        if (chapterArray != null) {
            for (i in 0 until chapterArray.length()) {
                val o = chapterArray.optJSONObject(i) ?: continue
                val title = o.optString("title", fallbackTitle).ifBlank { fallbackTitle }
                val start = o.optInt("startPage", 0).coerceIn(0, count - 1)
                val end = o.optInt("endPage", count - 1).coerceIn(start, count - 1)
                chapters.add(Chapter(chapters.size, title, start, end))
            }
        }
        if (chapters.isEmpty()) chapters.addAll(buildImageChapters(pages.map { it.name }, fallbackTitle))
        return chapters
    }

    /** Rebuilds a legacy page index from files in pages/ when pages.json is missing or unreadable. */
    fun scanFallback(bookDir: File, fallbackTitle: String): ImageBookIndex? {
        val pagesDir = File(bookDir, "pages")
        val files = pagesDir.listFiles() ?: return null
        val images = files.filter { it.isFile && ReaderFormats.imageExtension(it.name) != null }
        if (images.isEmpty()) return null
        val sorted = images.sortedWith { a, b -> ReaderFormats.naturalCompare(a.name, b.name) }
        val pages = sorted.map {
            ImagePageEntry("pages/" + it.name, ReaderFormats.imageExtension(it.name) ?: "jpg", it.length())
        }
        return ImageBookIndex(KIND_LEGACY, "", pages, buildImageChapters(pages.map { it.name }, fallbackTitle))
    }
}

/**
 * Image book backed by files inside the library: a folder import is copied
 * into `bookDir/pages/` at import time, and a single image file is referenced
 * in place. Each [page] resolves the stored file (re-checking that folder
 * pages stay inside the book's page root) and probes its dimensions with a
 * bounds-only decode.
 */
internal class ImageBookDocument(
    override val meta: BookMeta,
    private val bookDir: File,
    private val stored: ImageBookIndex,
) : BookDocument {

    @Volatile
    private var closed = false

    override val pageCount: Int get() = stored.pages.size

    override val chapters: List<Chapter> get() = stored.chapters

    override suspend fun page(index: Int): BookPage = withContext(Dispatchers.IO) {
        if (closed) throw IllegalStateException("Document is closed")
        if (index < 0 || index >= stored.pages.size) {
            throw IndexOutOfBoundsException("Page $index out of range 0..${stored.pages.size - 1}")
        }
        val entry = stored.pages[index]
        val file: File? = when (stored.kind) {
            ImageBookStore.KIND_FOLDER -> resolveInsideRoot(File(stored.source), entry.name)
            ImageBookStore.KIND_SINGLE -> {
                val single = File(stored.source)
                if (single.isFile) single else null
            }
            else -> {
                val legacy = File(bookDir, entry.name)
                if (legacy.isFile) legacy else null
            }
        }
        if (file == null) throw IOException("Page image is missing")
        val dims = ReaderFormats.readImageDimensions(file)
        BookPage.Image(
            index = index,
            imagePath = file.absolutePath,
            width = dims.first,
            height = dims.second,
            rtl = meta.rtl,
        )
    }

    override fun close() {
        closed = true
    }

    /** Resolves a relative page path inside [root], rejecting anything that escapes it. */
    private fun resolveInsideRoot(root: File, relative: String): File? {
        val safe = EpubPaths.normalize(relative) ?: return null
        val rootPath = try {
            root.canonicalPath
        } catch (e: IOException) {
            return null
        }
        val candidate = File(root, safe)
        val canonical = try {
            candidate.canonicalFile
        } catch (e: IOException) {
            return null
        }
        if (canonical.path != rootPath && !canonical.path.startsWith(rootPath + File.separator)) return null
        if (!canonical.isFile) return null
        return canonical
    }
}

/**
 * Imports folders by copying their images into the book folder (durable
 * library pages), single images by reference, and archives (CBZ/ZIP) by
 * streaming the archive into the book folder and indexing its central
 * directory only. Archive pages are never extracted at import time; only the
 * first page is streamed out as a size-capped cover.
 */
internal object ImageBookImporter {

    fun importSingleImage(
        bookDir: File,
        id: String,
        source: File,
        displayName: String,
        origin: String,
        persist: Boolean,
        observer: ImportObserver?,
    ): BookMeta {
        val title = ReaderFormats.titleFromName(displayName)
        val baseName = displayName.substringAfterLast('/').substringAfterLast('\\')
        val ext = ReaderFormats.imageExtension(displayName)
            ?: ReaderFormats.imageExtensionFromBytes(ReaderFormats.readHead(source, 16))
            ?: throw IOException("Unsupported image format")
        val referenced: File = if (persist) {
            val dest = File(bookDir, "source.$ext")
            ReaderFormats.moveOrCopyInto(source, dest, ReaderFormats.MAX_IMPORT_BYTES, observer)
            dest
        } else {
            try {
                source.canonicalFile
            } catch (e: IOException) {
                throw IOException("File not found", e)
            }
        }
        val pages = listOf(ImagePageEntry(referenced.name, ext, referenced.length()))
        val chapters = buildImageChapters(listOf(baseName), title)
        ImageBookStore.write(bookDir, ImageBookStore.KIND_SINGLE, referenced.absolutePath, pages, chapters)
        return lazyMeta(
            id = id,
            title = title,
            format = BookFormat.IMAGES,
            sourcePath = referenced.absolutePath,
            coverPath = referenced.absolutePath,
            pageCount = pages.size,
            origin = origin,
        )
    }

    fun importArchive(
        bookDir: File,
        id: String,
        source: File,
        displayName: String,
        origin: String,
        staged: Boolean,
        observer: ImportObserver?,
    ): BookMeta {
        val title = ReaderFormats.titleFromName(displayName)
        val requestedExt = ReaderFormats.extensionOf(displayName)
        val archiveExt = if (requestedExt == "cbz" || requestedExt == "zip") requestedExt else "cbz"
        val dest = File(bookDir, "source.$archiveExt")
        if (staged) {
            // The URI import already streamed the bytes once into its staging file.
            val total = source.length()
            ReaderFormats.moveOrCopyInto(source, dest, ReaderFormats.MAX_IMPORT_BYTES, null)
            observer?.onProgress(total, total)
        } else {
            ReaderFormats.copyFileBounded(source, dest, ReaderFormats.MAX_IMPORT_BYTES, observer, source.length())
        }
        val scanned: Pair<List<ImagePageEntry>, String?> = try {
            ZipFile(dest).use { zip ->
                val list = scanArchiveImageEntries(zip)
                val cover = extractArchiveCover(zip, bookDir, list.firstOrNull(), observer)
                Pair(list, cover)
            }
        } catch (e: ZipException) {
            throw IOException("The archive is corrupt or unreadable", e)
        }
        val pages = scanned.first
        val coverPath = scanned.second
        val chapters = buildImageChapters(pages.map { it.name }, title)
        ImageBookStore.write(bookDir, ImageBookStore.KIND_ARCHIVE, dest.name, pages, chapters)
        return lazyMeta(
            id = id,
            title = title,
            format = BookFormat.ARCHIVE,
            sourcePath = dest.absolutePath,
            coverPath = coverPath,
            pageCount = pages.size,
            origin = origin,
        )
    }

    fun importFolder(
        bookDir: File,
        id: String,
        dir: File,
        origin: String,
        displayName: String?,
        observer: ImportObserver?,
    ): BookMeta {
        val root = try {
            dir.canonicalFile
        } catch (e: IOException) {
            throw IOException("Folder not found", e)
        }
        if (!root.isDirectory) throw IOException("Folder not found")
        val title = ReaderFormats.titleFromName(displayName?.trim()?.takeIf { it.isNotEmpty() } ?: dir.name)
        val found = ArrayList<Pair<String, File>>()
        observer?.onProgress(0L, -1L)
        collectImages(root, root, "", 0, found, observer)
        if (found.isEmpty()) throw IOException("No images found in folder")
        if (found.size > ReaderFormats.MAX_PAGES) {
            throw IOException("Too many images in folder (limit ${ReaderFormats.MAX_PAGES})")
        }
        found.sortWith { a, b -> ReaderFormats.naturalCompare(a.first, b.first) }
        // Copy the images into the library-owned book folder. Folder imports
        // may arrive as a temporary SAF materialization under cacheDir that
        // the caller deletes right after import, and cacheDir can be cleared
        // by Android at any time; referencing the source folder in place
        // silently lost every page after import. Keeping the pages under
        // bookDir/pages/ makes the imported folder a durable library book.
        val pagesDir = File(bookDir, "pages")
        if (!pagesDir.mkdirs() && !pagesDir.isDirectory) {
            throw IOException("Could not create the book folder")
        }
        val pagesRoot = try { pagesDir.canonicalFile } catch (e: IOException) { pagesDir.absoluteFile }
        val valid = found.mapNotNull { item ->
            val ext = ReaderFormats.imageExtension(item.first) ?: return@mapNotNull null
            val safeRel = EpubPaths.normalize(item.first) ?: return@mapNotNull null
            if (safeRel != item.first) return@mapNotNull null
            Triple(safeRel, ext, item.second)
        }
        val totalBytes = valid.sumOf { it.third.length().coerceAtLeast(0L) }
        if (totalBytes > ReaderFormats.MAX_IMPORT_BYTES) {
            throw IOException("Folder is too large to import")
        }
        val pages = ArrayList<ImagePageEntry>(valid.size)
        var copiedSoFar = 0L
        for ((safeRel, ext, src) in valid) {
            ReaderFormats.checkCancelled(observer)
            val dst = File(pagesRoot, safeRel)
            val base = copiedSoFar
            // Per-file copy progress folded into one cumulative folder bar.
            val proxy = observer?.let {
                object : ImportObserver {
                    override fun onProgress(bytesDone: Long, bytesTotal: Long) {
                        it.onProgress(base + bytesDone, totalBytes)
                    }
                    override fun isCancelled(): Boolean = it.isCancelled()
                }
            }
            val copied = ReaderFormats.copyFileBounded(
                src = src,
                dst = dst,
                maxBytes = ReaderFormats.MAX_IMPORT_BYTES - copiedSoFar,
                observer = proxy,
                totalHint = src.length(),
            )
            copiedSoFar += copied
            pages.add(ImagePageEntry(safeRel, ext, copied))
        }
        if (pages.isEmpty()) throw IOException("No readable images found in folder")
        val chapters = buildImageChapters(pages.map { it.name }, title)
        ImageBookStore.write(bookDir, ImageBookStore.KIND_FOLDER, pagesRoot.absolutePath, pages, chapters)
        val cover = File(pagesRoot, pages[0].name)
        return lazyMeta(
            id = id,
            title = title,
            format = BookFormat.IMAGES,
            sourcePath = pagesRoot.absolutePath,
            coverPath = if (cover.isFile) cover.absolutePath else null,
            pageCount = pages.size,
            origin = origin,
        )
    }

    /**
     * Rebuilds a missing archive index from the archive's central directory
     * (no decompression) when pages.json was lost or corrupted.
     */
    fun rebuildArchiveIndex(bookDir: File, archive: File, title: String): ImageBookIndex? {
        return try {
            ZipFile(archive).use { zip ->
                val pages = scanArchiveImageEntries(zip)
                val chapters = buildImageChapters(pages.map { it.name }, title)
                ImageBookStore.write(bookDir, ImageBookStore.KIND_ARCHIVE, archive.name, pages, chapters)
                ImageBookIndex(ImageBookStore.KIND_ARCHIVE, archive.name, pages, chapters)
            }
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    private fun lazyMeta(
        id: String,
        title: String,
        format: BookFormat,
        sourcePath: String,
        coverPath: String?,
        pageCount: Int,
        origin: String,
    ): BookMeta = BookMeta(
        id = id,
        title = title,
        author = null,
        format = format,
        sourcePath = sourcePath,
        coverPath = coverPath,
        pageCount = pageCount,
        addedAt = System.currentTimeMillis(),
        lastReadAt = 0L,
        lastPage = 0,
        rtl = true,
        language = null,
        source = origin,
    )

    private fun collectImages(
        root: File,
        dir: File,
        prefix: String,
        depth: Int,
        out: MutableList<Pair<String, File>>,
        observer: ImportObserver?,
    ) {
        if (depth > 8 || out.size > ReaderFormats.MAX_PAGES) return
        ReaderFormats.checkCancelled(observer)
        val children = dir.listFiles() ?: return
        val rootPrefix = root.path + File.separator
        for (child in children) {
            if (out.size % 25 == 0) {
                ReaderFormats.checkCancelled(observer)
                if (out.isNotEmpty()) observer?.onProgress(out.size.toLong(), -1L)
            }
            val name = child.name
            if (name.startsWith(".") || name.equals("__MACOSX", ignoreCase = true)) continue
            if (java.nio.file.Files.isSymbolicLink(child.toPath())) continue
            val canonical: String? = try {
                child.canonicalPath
            } catch (e: IOException) {
                null
            }
            // Canonical containment check also blocks symlinked parents that point outside the folder.
            if (canonical == null || !canonical.startsWith(rootPrefix)) continue
            val rel = if (prefix.isEmpty()) name else "$prefix/$name"
            if (child.isDirectory) {
                collectImages(root, child, rel, depth + 1, out, observer)
            } else if (child.isFile && ReaderFormats.imageExtension(name) != null) {
                out.add(rel to child)
            }
            if (out.size > ReaderFormats.MAX_PAGES) return
        }
    }
}
