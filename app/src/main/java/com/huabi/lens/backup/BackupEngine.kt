package com.huabi.lens.backup

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.huabi.lens.BuildConfig
import com.huabi.lens.reader.study.ReaderLookupLog
import com.huabi.lens.reader.study.ReaderMarksStore
import com.huabi.lens.reader.study.ReadingStatsStore
import com.huabi.lens.reader.study.WordKnowledgeStore
import com.huabi.lens.review.ReviewDeckStore
import com.huabi.lens.review.ReviewHistoryStore
import com.huabi.lens.review.ReviewLogStore
import com.huabi.lens.vocab.HiddenWordsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Size and count limits applied to both exports and restores. */
internal data class BackupLimits(
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    val maxEntryBytes: Long = DEFAULT_MAX_ENTRY_BYTES,
    val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    val maxArchiveBytes: Long = DEFAULT_MAX_ARCHIVE_BYTES,
    val maxCoreSaveBytes: Long = DEFAULT_MAX_CORE_SAVE_BYTES,
    val maxManifestBytes: Long = DEFAULT_MAX_MANIFEST_BYTES,
    val maxCompressionRatio: Long = DEFAULT_MAX_COMPRESSION_RATIO,
) {
    companion object {
        /** Archive entries including `manifest.json`. */
        const val DEFAULT_MAX_ENTRIES = 5_000
        const val DEFAULT_MAX_ENTRY_BYTES = 128L * 1024 * 1024
        const val DEFAULT_MAX_TOTAL_BYTES = 512L * 1024 * 1024
        const val DEFAULT_MAX_ARCHIVE_BYTES = 512L * 1024 * 1024
        const val DEFAULT_MAX_CORE_SAVE_BYTES = 16L * 1024 * 1024
        const val DEFAULT_MAX_MANIFEST_BYTES = 1024L * 1024
        const val DEFAULT_MAX_COMPRESSION_RATIO = 500L
        val DEFAULT = BackupLimits()
    }
}

internal class BackupValidationException(
    message: String,
    val format: Int = 0,
    val createdAt: Long = 0L,
    val appVersion: String = "",
    val counts: Map<String, Int> = emptyMap(),
) : Exception(message)

/**
 * Fully local backup engine. All work happens on the app's private files
 * directory plus the SAF [Uri] opened through [Context.getContentResolver].
 * No network calls are made anywhere in this file.
 *
 * Archive layout (zip, first entry `manifest.json`):
 *  - `manifest.json`: `kind`, `format`, `createdAt`, `appVersion`, `counts`,
 *    `entries` (sorted archive paths), `totalBytes` (uncompressed sum)
 *  - `files/...`: app files from [BackupInventory]
 *  - `prefs/<name>.json`: allowlisted reader preference keys
 *
 * Restore safety:
 *  - the archive is copied to a private temp file and fully validated
 *    (allowlisted names only, no traversal, entry count/size/ratio limits,
 *    manifest format, entry list match) before any app file is touched;
 *  - every payload is extracted to a staging directory, size checked and
 *    JSON/prefs content validated, so a corrupt or truncated archive fails
 *    without modifying existing data;
 *  - files are then written through a sibling temp file plus rename.
 *
 * [root] defaults to the app's `filesDir`. Merge delegates for
 * `word_knowledge.json`, `marks.json` and `review_deck.json` call the stores'
 * own import APIs, which are bound to [context]'s `filesDir`; tests
 * overriding [root] should keep it equal to `context.filesDir` when
 * exercising MERGE.
 */
internal class BackupEngine(
    context: Context,
    private val root: File = (context.applicationContext ?: context).filesDir,
    private val appVersion: String = defaultAppVersion(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val limits: BackupLimits = BackupLimits.DEFAULT,
) {
    private val appContext: Context = context.applicationContext ?: context
    private val resolver = appContext.contentResolver

    // ---------------------------------------------------------------- export

    suspend fun export(uri: Uri): BackupManager.BackupResult = withContext(Dispatchers.IO) {
        val work = newWorkDir("export")
        try {
            val createdAt = clock()
            val items = collectItems()
            if (items.size + 1 > limits.maxEntries) {
                return@withContext BackupManager.BackupResult.Failure(
                    "Too many files to include in one backup (limit ${(limits.maxEntries - 1).coerceAtLeast(0)}).",
                )
            }
            val totalBytes = items.sumOf { it.size }
            if (totalBytes > limits.maxTotalBytes) {
                return@withContext BackupManager.BackupResult.Failure(
                    "Your app data is too large for one backup (limit ${humanBytes(limits.maxTotalBytes)}).",
                )
            }
            val manifest = buildManifest(createdAt, appVersion, items)
            val zipFile = File(work, "backup.zip")
            try {
                ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                    writeZipEntry(zos, BackupInventory.MANIFEST_NAME, manifest, createdAt)
                    for (item in items) {
                        val entry = ZipEntry(item.archivePath)
                        entry.time = createdAt
                        zos.putNextEntry(entry)
                        val bytes = item.bytes
                        if (bytes != null) {
                            zos.write(bytes)
                        } else {
                            val file = item.file ?: throw IOException("Missing backup source file")
                            FileInputStream(file).use { input -> input.copyTo(zos, COPY_BUFFER_BYTES) }
                        }
                        zos.closeEntry()
                    }
                }
            } catch (e: IOException) {
                return@withContext BackupManager.BackupResult.Failure(
                    "Could not build the backup file. Check free space and try again.",
                )
            }
            val zipBytes = zipFile.length()
            if (zipBytes > limits.maxArchiveBytes) {
                return@withContext BackupManager.BackupResult.Failure(
                    "The backup is too large (limit ${humanBytes(limits.maxArchiveBytes)}).",
                )
            }
            val out = openOutput(uri)
                ?: return@withContext BackupManager.BackupResult.Failure(
                    "Could not open the selected file for writing. Pick another location and try again.",
                )
            try {
                out.use { output ->
                    FileInputStream(zipFile).use { input -> input.copyTo(output, COPY_BUFFER_BYTES) }
                    output.flush()
                }
            } catch (e: IOException) {
                return@withContext BackupManager.BackupResult.Failure(
                    "Could not save the backup. Check the selected location and try again.",
                )
            }
            BackupManager.BackupResult.Success(
                BackupManager.BackupSummary(
                    fileCount = items.size,
                    bytes = zipBytes,
                    entries = items.map { it.archivePath },
                    createdAt = createdAt,
                    appVersion = appVersion,
                ),
            )
        } catch (e: BackupValidationException) {
            BackupManager.BackupResult.Failure(e.message ?: "Could not create the backup.")
        } catch (e: SecurityException) {
            BackupManager.BackupResult.Failure("No permission to write the selected file. Pick another location and try again.")
        } catch (e: IOException) {
            BackupManager.BackupResult.Failure("Could not create the backup. Check free space and try again.")
        } finally {
            work.deleteRecursively()
        }
    }

    // --------------------------------------------------------------- inspect

    suspend fun inspect(uri: Uri): BackupManager.BackupPreview = withContext(Dispatchers.IO) {
        val work = newWorkDir("inspect")
        val tmp = File(work, "input.zip")
        try {
            val size = copyUriToTemp(uri, tmp, limits.maxArchiveBytes)
            try {
                val archive = validateArchive(tmp)
                BackupManager.BackupPreview(
                    format = archive.format,
                    createdAt = archive.createdAt,
                    appVersion = archive.appVersion,
                    counts = archive.counts,
                    bytes = size,
                    valid = true,
                    error = null,
                )
            } catch (e: BackupValidationException) {
                BackupManager.BackupPreview(
                    format = e.format,
                    createdAt = e.createdAt,
                    appVersion = e.appVersion,
                    counts = e.counts,
                    bytes = size,
                    valid = false,
                    error = e.message ?: "This backup file is not valid.",
                )
            }
        } catch (e: BackupValidationException) {
            BackupManager.BackupPreview(
                format = 0,
                createdAt = 0L,
                appVersion = "",
                counts = emptyMap(),
                bytes = if (tmp.isFile) tmp.length() else 0L,
                valid = false,
                error = e.message ?: "Could not read the backup file.",
            )
        } catch (e: Exception) {
            BackupManager.BackupPreview(
                format = 0,
                createdAt = 0L,
                appVersion = "",
                counts = emptyMap(),
                bytes = if (tmp.isFile) tmp.length() else 0L,
                valid = false,
                error = "Could not read the backup file.",
            )
        } finally {
            work.deleteRecursively()
        }
    }

    // --------------------------------------------------------------- restore

    suspend fun restore(uri: Uri, mode: BackupManager.RestoreMode): BackupManager.RestoreResult =
        withContext(Dispatchers.IO) {
            val work = newWorkDir("restore")
            val archiveFile = File(work, "input.zip")
            val stageDir = File(work, "stage").apply { mkdirs() }
            try {
                copyUriToTemp(uri, archiveFile, limits.maxArchiveBytes)
                val archive = validateArchive(archiveFile)
                val staged = stageArchive(archiveFile, archive, stageDir)
                var restored = 0
                var skipped = 0
                try {
                    when (mode) {
                        BackupManager.RestoreMode.REPLACE -> {
                            applyReplace(staged)
                            restored = staged.size
                            skipped = 0
                        }
                        BackupManager.RestoreMode.MERGE -> {
                            val counts = applyMerge(staged)
                            restored = counts.first
                            skipped = counts.second
                        }
                    }
                } finally {
                    invalidateStores()
                }
                BackupManager.RestoreResult.Success(restored = restored, skipped = skipped)
            } catch (e: BackupValidationException) {
                BackupManager.RestoreResult.Failure(e.message ?: "The backup could not be restored.")
            } catch (e: IOException) {
                BackupManager.RestoreResult.Failure("Could not restore the backup. Check free space and try again.")
            } catch (e: SecurityException) {
                BackupManager.RestoreResult.Failure("No permission to read or write backup files.")
            } finally {
                work.deleteRecursively()
            }
        }

    // ------------------------------------------------------------- collecting

    private data class ExportItem(
        val archivePath: String,
        val category: BackupCategory,
        val size: Long,
        val file: File?,
        val bytes: ByteArray?,
    )

    private fun collectItems(): List<ExportItem> {
        val items = ArrayList<ExportItem>()
        val fixed = ArrayList<String>()
        for (kind in StudyKind.entries) fixed.add(BackupInventory.studyRelative(kind))
        fixed.add(BackupInventory.SQLITE_MAIN_FILE)
        fixed.addAll(BackupInventory.sqliteCompanionFiles)
        fixed.add(BackupInventory.READER_LIBRARY_FILE)
        fixed.add(BackupInventory.READER_LIBRARY_META_FILE)
        fixed.add(BackupInventory.NEWS_STATE_FILE)
        fixed.add(BackupInventory.EMULATOR_LIBRARY_FILE)
        val hasSqliteMain = File(root, BackupInventory.SQLITE_MAIN_FILE).isFile
        for (relative in fixed) {
            if (relative in BackupInventory.sqliteCompanionFiles && !hasSqliteMain) continue
            val file = File(root, relative)
            if (!file.isFile || isSymlink(file)) continue
            addFileByArchive("files/$relative", file, items)
        }
        addFlatDirectory(BackupInventory.SAVES_DIR, items)
        addFlatDirectory(BackupInventory.STATES_DIR, items)
        addFlatDirectory(BackupInventory.DIALOG_LOGS_DIR, items)
        collectCoreSaves(items)
        collectPrefs(items)
        items.sortBy { it.archivePath }
        return items
    }

    private fun exportCapFor(spec: BackupEntrySpec): Long =
        if (spec.category == BackupCategory.EMULATOR_CORE_SAVES) {
            minOf(limits.maxEntryBytes, limits.maxCoreSaveBytes)
        } else {
            limits.maxEntryBytes
        }

    private fun addFileByArchive(archivePath: String, file: File, items: MutableList<ExportItem>) {
        val spec = BackupInventory.classify(archivePath) ?: return
        val length = file.length()
        if (length > exportCapFor(spec)) return
        items.add(ExportItem(archivePath, spec.category, length, file = file, bytes = null))
    }

    private fun addFlatDirectory(relativeDir: String, items: MutableList<ExportItem>) {
        val children = File(root, relativeDir).listFiles() ?: return
        for (child in children.sortedBy { it.name }) {
            if (!child.isFile || child.name.startsWith(".") || isSymlink(child)) continue
            addFileByArchive("files/$relativeDir/${child.name}", child, items)
        }
    }

    private fun collectCoreSaves(items: MutableList<ExportItem>) {
        val base = File(root, BackupInventory.CORE_SAVES_DIR)
        if (!base.isDirectory || isSymlink(base)) return
        val queue = ArrayDeque<Pair<File, Int>>()
        queue.addLast(base to 0)
        while (queue.isNotEmpty()) {
            val (dir, depth) = queue.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children.sortedBy { it.name }) {
                if (child.name.startsWith(".") || isSymlink(child)) continue
                if (child.isDirectory) {
                    if (depth + 1 < BackupInventory.MAX_CORE_SAVE_DEPTH) queue.addLast(child to depth + 1)
                } else if (child.isFile) {
                    val relative = BackupInventory.CORE_SAVES_DIR + "/" +
                        child.relativeTo(base).invariantSeparatorsPath
                    addFileByArchive("files/$relative", child, items)
                }
            }
        }
    }

    private fun collectPrefs(items: MutableList<ExportItem>) {
        for (kind in PrefsKind.entries) {
            val prefs = appContext.getSharedPreferences(kind.prefsName, Context.MODE_PRIVATE)
            val all = runCatching { prefs.all }.getOrNull() ?: continue
            val entries = sortedMapOf<String, PrefValue>()
            for ((key, raw) in all) {
                if (!PrefsCodec.isAllowedKey(kind, key)) continue
                when (raw) {
                    is String -> if (raw.length <= PrefsCodec.MAX_STRING_CHARS) {
                        entries[key] = PrefValue.Str(raw)
                    }
                    is Set<*> -> {
                        if (raw.size > PrefsCodec.MAX_SET_SIZE) continue
                        if (raw.any { it !is String }) continue
                        val values = raw.mapNotNull { it as? String }
                        if (values.any { it.length > PrefsCodec.MAX_STRING_CHARS }) continue
                        entries[key] = PrefValue.StrSet(values.toSortedSet())
                    }
                }
            }
            if (entries.isEmpty()) continue
            if (entries.size > PrefsCodec.MAX_ENTRIES) {
                throw BackupValidationException("You have too many reader settings entries to include in one backup.")
            }
            val bytes = PrefsCodec.encode(kind, entries).toByteArray(Charsets.UTF_8)
            if (bytes.size > limits.maxEntryBytes) continue
            items.add(
                ExportItem(
                    archivePath = kind.archivePath,
                    category = BackupCategory.READER_PREFS,
                    size = bytes.size.toLong(),
                    file = null,
                    bytes = bytes,
                ),
            )
        }
    }

    private fun buildManifest(createdAt: Long, appVersion: String, items: List<ExportItem>): ByteArray {
        val counts = LinkedHashMap<String, Int>()
        for (category in BackupCategory.entries) {
            val count = items.count { it.category == category }
            if (count > 0) counts[category.key] = count
        }
        val countsObj = JSONObject()
        for ((key, value) in counts) countsObj.put(key, value)
        val entriesArr = JSONArray()
        for (item in items) entriesArr.put(item.archivePath)
        val rootObj = JSONObject()
        rootObj.put("kind", BackupInventory.KIND)
        rootObj.put("format", BackupManager.FORMAT)
        rootObj.put("createdAt", createdAt)
        rootObj.put("appVersion", appVersion)
        rootObj.put("counts", countsObj)
        rootObj.put("entries", entriesArr)
        rootObj.put("totalBytes", items.sumOf { it.size })
        return rootObj.toString().toByteArray(Charsets.UTF_8)
    }

    private fun writeZipEntry(zos: ZipOutputStream, name: String, bytes: ByteArray, time: Long) {
        val entry = ZipEntry(name)
        entry.time = time
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
    }

    // -------------------------------------------------------------- validation

    private data class ValidatedEntry(val spec: BackupEntrySpec, val declaredSize: Long)

    private data class ValidatedArchive(
        val format: Int,
        val createdAt: Long,
        val appVersion: String,
        val counts: Map<String, Int>,
        val entries: List<ValidatedEntry>,
        val totalBytes: Long,
    )

    private data class StagedEntry(
        val spec: BackupEntrySpec,
        val stagedFile: File,
        val size: Long,
        val prefsData: Map<String, PrefValue>?,
    )

    private fun validateArchive(zipPath: File): ValidatedArchive {
        val zip = try {
            ZipFile(zipPath)
        } catch (e: IOException) {
            throw BackupValidationException("This file is damaged or is not a Huabi Lens backup.")
        }
        zip.use { z ->
            val all: List<ZipEntry> = try {
                val list = ArrayList<ZipEntry>()
                val en = z.entries()
                while (en.hasMoreElements()) list.add(en.nextElement())
                list
            } catch (e: Exception) {
                throw BackupValidationException("This file is damaged or is not a Huabi Lens backup.")
            }
            if (all.size > limits.maxEntries) {
                throw BackupValidationException("This backup contains too many entries (limit ${limits.maxEntries}).")
            }
            var manifestEntry: ZipEntry? = null
            val files = LinkedHashMap<String, ValidatedEntry>()
            var declaredTotal = 0L
            for (entry in all) {
                val name = entry.name ?: throw BackupValidationException("This backup contains an invalid entry.")
                if (!BackupInventory.isSafeArchiveName(name)) {
                    throw BackupValidationException("This backup contains unsafe file paths and was rejected.")
                }
                if (entry.isDirectory) {
                    throw BackupValidationException("This backup contains unsupported entries.")
                }
                if (name == BackupInventory.MANIFEST_NAME) {
                    if (manifestEntry != null) {
                        throw BackupValidationException("This backup contains duplicate manifest entries.")
                    }
                    if (entry.size > limits.maxManifestBytes) {
                        throw BackupValidationException("The backup manifest is too large.")
                    }
                    manifestEntry = entry
                    continue
                }
                val spec = BackupInventory.classify(name)
                    ?: throw BackupValidationException("This backup contains an unsupported entry.")
                if (files.containsKey(name)) {
                    throw BackupValidationException("This backup contains duplicate entries.")
                }
                val declared = entry.size
                if (declared > limits.maxEntryBytes) {
                    throw BackupValidationException(
                        "The backup contains a file that is too large (limit ${humanBytes(limits.maxEntryBytes)}).",
                    )
                }
                val compressed = entry.compressedSize
                if (declared > MIN_RATIO_CHECK_BYTES && compressed > 0L &&
                    declared > compressed * limits.maxCompressionRatio
                ) {
                    throw BackupValidationException("The backup archive looks unsafe and was rejected.")
                }
                files[name] = ValidatedEntry(spec, declared)
                if (declared > 0L) declaredTotal += declared
                if (declaredTotal > limits.maxTotalBytes) {
                    throw BackupValidationException(
                        "This backup is too large to restore (limit ${humanBytes(limits.maxTotalBytes)}).",
                    )
                }
            }
            val mEntry = manifestEntry
                ?: throw BackupValidationException("This file is not a Huabi Lens backup (manifest missing).")
            val manifestBytes = try {
                readEntryBytes(z, mEntry, limits.maxManifestBytes)
            } catch (e: BackupValidationException) {
                throw e
            } catch (e: Exception) {
                throw BackupValidationException(
                    "The backup manifest cannot be read (damaged, encrypted or unsupported archive).",
                )
            }
            val manifest = try {
                JSONObject(String(manifestBytes, Charsets.UTF_8))
            } catch (e: Exception) {
                throw BackupValidationException("The backup manifest is damaged.")
            }
            if (manifest.optString("kind", "") != BackupInventory.KIND) {
                throw BackupValidationException("This file is not a Huabi Lens backup.")
            }
            val format = manifest.optInt("format", -1)
            if (format <= 0) {
                throw BackupValidationException("The backup manifest is damaged (unsupported format).")
            }
            val createdAt = manifest.optLong("createdAt", 0L).coerceAtLeast(0L)
            val appVersion = manifest.optString("appVersion", "").take(MAX_APP_VERSION_CHARS)
            val manifestCounts = parseCounts(manifest.optJSONObject("counts"))
            fun reject(message: String): Nothing =
                throw BackupValidationException(message, format, createdAt, appVersion, manifestCounts)
            if (format > BackupManager.FORMAT) {
                reject(
                    "This backup was made by a newer version of Huabi Lens (format $format). " +
                        "Update the app and try again.",
                )
            }
            val entriesArr = manifest.optJSONArray("entries")
                ?: reject("The backup manifest is damaged (entry list missing).")
            val manifestEntries = LinkedHashSet<String>()
            for (i in 0 until entriesArr.length()) {
                val path = entriesArr.opt(i) as? String
                    ?: reject("The backup manifest is damaged (entry list is invalid).")
                if (path.isEmpty() || !manifestEntries.add(path)) {
                    reject("The backup manifest is damaged (entry list is invalid).")
                }
            }
            if (manifestEntries != files.keys) {
                reject("The backup manifest does not match the archive contents.")
            }
            val vocabMain = "files/${BackupInventory.SQLITE_MAIN_FILE}"
            if (files.keys.any { it in BackupInventory.sqliteCompanionArchivePaths } && vocabMain !in files) {
                reject("The backup contains an incomplete hidden words database.")
            }
            val sorted = files.values.sortedBy { it.spec.archivePath }
            val counts = BackupInventory.countsFor(sorted.map { it.spec })
            return ValidatedArchive(format, createdAt, appVersion, counts, sorted, declaredTotal)
        }
    }

    private fun parseCounts(obj: JSONObject?): Map<String, Int> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (out.size >= MAX_COUNT_KEYS) break
            val value = obj.optInt(key, 0)
            if (key.isNotEmpty() && value >= 0) out[key.take(64)] = value
        }
        return out
    }

    private fun readEntryBytes(zip: ZipFile, entry: ZipEntry, limit: Long): ByteArray {
        val out = ByteArrayOutputStream()
        zip.getInputStream(entry).use { input ->
            val buf = ByteArray(8 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > limit) throw BackupValidationException("The backup manifest is too large.")
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    private fun validateJsonContent(spec: BackupEntrySpec, file: File) {
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            throw BackupValidationException("The backup contains an unreadable ${spec.label} file.")
        }
        val rootObj = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw BackupValidationException("The backup contains a damaged ${spec.label} file.")
        }
        val study = spec.study
        if (study != null && rootObj.optString("format", "") != study.expectedFormat) {
            throw BackupValidationException("The backup contains a damaged ${spec.label} file.")
        }
    }

    private fun stageArchive(zipPath: File, archive: ValidatedArchive, stageDir: File): List<StagedEntry> {
        val stageRoot = stageDir.canonicalFile
        val staged = ArrayList<StagedEntry>()
        val zip = try {
            ZipFile(zipPath)
        } catch (e: IOException) {
            throw BackupValidationException("This file is damaged or is not a Huabi Lens backup.")
        }
        zip.use { z ->
            var actualTotal = 0L
            for (ve in archive.entries) {
                val ze = z.getEntry(ve.spec.archivePath)
                    ?: throw BackupValidationException("The backup archive is incomplete.")
                val dest = File(stageDir, ve.spec.archivePath)
                val canonical = try {
                    dest.canonicalFile
                } catch (e: IOException) {
                    throw BackupValidationException("This backup contains unsafe file paths and was rejected.")
                }
                if (!canonical.path.startsWith(stageRoot.path + File.separator)) {
                    throw BackupValidationException("This backup contains unsafe file paths and was rejected.")
                }
                val parent = canonical.parentFile
                if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
                    throw IOException("Could not prepare restore staging.")
                }
                var written = 0L
                try {
                    z.getInputStream(ze).use { input ->
                        FileOutputStream(canonical).use { output ->
                            val buf = ByteArray(COPY_BUFFER_BYTES)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                written += n
                                if (written > limits.maxEntryBytes ||
                                    (ve.declaredSize >= 0L && written > ve.declaredSize)
                                ) {
                                    throw BackupValidationException(
                                        "The backup contains a file that is too large or damaged " +
                                            "(limit ${humanBytes(limits.maxEntryBytes)}).",
                                    )
                                }
                                output.write(buf, 0, n)
                            }
                        }
                    }
                } catch (e: BackupValidationException) {
                    throw e
                } catch (e: Exception) {
                    throw BackupValidationException(
                        "The backup archive is damaged, encrypted or uses unsupported compression.",
                    )
                }
                if (ve.declaredSize >= 0L && written != ve.declaredSize) {
                    throw BackupValidationException("The backup archive is damaged (entry size mismatch).")
                }
                actualTotal += written
                if (actualTotal > limits.maxTotalBytes) {
                    throw BackupValidationException(
                        "This backup is too large to restore (limit ${humanBytes(limits.maxTotalBytes)}).",
                    )
                }
                val prefsData = ve.spec.prefs?.let { kind ->
                    PrefsCodec.decode(kind, canonical.readText(Charsets.UTF_8))
                }
                if (ve.spec.jsonObjectRequired) validateJsonContent(ve.spec, canonical)
                staged.add(StagedEntry(ve.spec, canonical, written, prefsData))
            }
        }
        return staged
    }

    // ------------------------------------------------------------------ apply

    private fun targetFile(spec: BackupEntrySpec): File {
        val relative = spec.fileRelative ?: throw IOException("Invalid restore target")
        return File(root, relative)
    }

    private fun applyReplace(staged: List<StagedEntry>) {
        for (entry in staged) {
            val spec = entry.spec
            val prefs = spec.prefs
            if (prefs != null) {
                applyPrefsReplace(prefs, entry.prefsData ?: emptyMap())
            } else {
                val target = targetFile(spec)
                if (spec.isSqliteMain) deleteSqliteCompanions(target)
                atomicCopy(entry.stagedFile, target)
            }
        }
    }

    /** Returns (restored, skipped) counts over archive entries. */
    private fun applyMerge(staged: List<StagedEntry>): Pair<Int, Int> {
        var restored = 0
        var skipped = 0
        val sqliteMainFile = File(root, BackupInventory.SQLITE_MAIN_FILE)
        val hadSqliteMain = sqliteMainFile.isFile
        for (entry in staged) {
            val spec = entry.spec
            val prefs = spec.prefs
            val applied: Boolean = when {
                prefs != null -> applyPrefsMerge(prefs, entry.prefsData ?: emptyMap())
                spec.study == StudyKind.WORD_KNOWLEDGE ->
                    WordKnowledgeStore.importJson(appContext, entry.stagedFile.readText(Charsets.UTF_8)) > 0
                spec.study == StudyKind.MARKS ->
                    ReaderMarksStore.importJson(appContext, entry.stagedFile.readText(Charsets.UTF_8)) > 0
                spec.study == StudyKind.REVIEW_DECK -> {
                    // Reload from disk first so the merge sees the live deck, not a stale cache.
                    ReviewDeckStore.invalidateCacheForRestore()
                    ReviewDeckStore.importJson(appContext, entry.stagedFile.readText(Charsets.UTF_8)) > 0
                }
                spec.isSqliteMain -> {
                    if (hadSqliteMain) {
                        false
                    } else {
                        deleteSqliteCompanions(sqliteMainFile)
                        atomicCopy(entry.stagedFile, sqliteMainFile)
                        true
                    }
                }
                spec.isSqliteCompanion -> {
                    if (hadSqliteMain) {
                        false
                    } else {
                        atomicCopy(entry.stagedFile, targetFile(spec))
                        true
                    }
                }
                else -> {
                    val target = targetFile(spec)
                    if (target.exists()) {
                        false
                    } else {
                        atomicCopy(entry.stagedFile, target)
                        true
                    }
                }
            }
            if (applied) restored++ else skipped++
        }
        return restored to skipped
    }

    private fun deleteSqliteCompanions(main: File) {
        val dir = main.parentFile ?: return
        for (suffix in BackupInventory.SQLITE_COMPANION_SUFFIXES) {
            val companion = File(dir, main.name + suffix)
            if (companion.exists() && !companion.delete()) {
                throw IOException("Could not replace hidden words database files.")
            }
        }
    }

    private fun atomicCopy(source: File, target: File) {
        val parent = target.parentFile ?: throw IOException("Invalid restore target")
        if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("Could not create restore directory")
        }
        val tmp = File(parent, ".${target.name}.restore.tmp")
        try {
            FileInputStream(source).use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output, COPY_BUFFER_BYTES)
                    output.flush()
                }
            }
            if (!tmp.renameTo(target)) {
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    source.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun applyPrefsReplace(kind: PrefsKind, data: Map<String, PrefValue>) {
        val prefs = appContext.getSharedPreferences(kind.prefsName, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        for (key in prefs.all.keys.toList()) {
            if (PrefsCodec.isAllowedKey(kind, key)) editor.remove(key)
        }
        for ((key, value) in data) putPref(editor, key, value)
        if (!editor.commit()) throw IOException("Could not save reader settings.")
    }

    /** Returns true when any preference key was added or extended. */
    private fun applyPrefsMerge(kind: PrefsKind, data: Map<String, PrefValue>): Boolean {
        val prefs = appContext.getSharedPreferences(kind.prefsName, Context.MODE_PRIVATE)
        val existing = prefs.all
        val editor = prefs.edit()
        var changed = false
        for ((key, value) in data) {
            if (!existing.containsKey(key)) {
                putPref(editor, key, value)
                changed = true
                continue
            }
            if (value is PrefValue.StrSet) {
                val current = (existing[key] as? Set<*>)?.filterIsInstance<String>()?.toSet() ?: continue
                if (!current.containsAll(value.values)) {
                    editor.putStringSet(key, current + value.values)
                    changed = true
                }
            }
        }
        if (changed && !editor.commit()) throw IOException("Could not save reader settings.")
        return changed
    }

    private fun putPref(editor: SharedPreferences.Editor, key: String, value: PrefValue) {
        when (value) {
            is PrefValue.Str -> editor.putString(key, value.value)
            is PrefValue.StrSet -> editor.putStringSet(key, value.values.toSet())
        }
    }

    private suspend fun invalidateStores() {
        WordKnowledgeStore.invalidateCacheForRestore()
        ReaderLookupLog.invalidateCacheForRestore()
        ReaderMarksStore.invalidateCacheForRestore()
        ReadingStatsStore.invalidateCacheForRestore()
        ReviewDeckStore.invalidateCacheForRestore()
        ReviewHistoryStore.invalidateCacheForRestore()
        ReviewLogStore.invalidateCacheForRestore()
        HiddenWordsStore.invalidateCacheForRestore()
    }

    // ------------------------------------------------------------------- I/O

    private fun newWorkDir(prefix: String): File {
        val base = File(appContext.cacheDir, "backup_io")
        if (!base.exists()) base.mkdirs()
        val dir = File(base, "$prefix-${UUID.randomUUID()}")
        dir.mkdirs()
        return dir
    }

    private fun openOutput(uri: Uri): OutputStream? {
        for (mode in listOf("wt", "w")) {
            val stream = try {
                resolver.openOutputStream(uri, mode)
            } catch (e: Exception) {
                null
            }
            if (stream != null) return stream
        }
        return try {
            resolver.openOutputStream(uri)
        } catch (e: Exception) {
            null
        }
    }

    private fun copyUriToTemp(uri: Uri, dest: File, maxBytes: Long): Long {
        val input = try {
            resolver.openInputStream(uri)
        } catch (e: Exception) {
            null
        } ?: throw BackupValidationException("Could not open the selected file.")
        try {
            input.use { source ->
                FileOutputStream(dest).use { sink ->
                    val buf = ByteArray(COPY_BUFFER_BYTES)
                    var total = 0L
                    while (true) {
                        val n = try {
                            source.read(buf)
                        } catch (e: IOException) {
                            throw BackupValidationException("Could not read the selected file.")
                        }
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) {
                            throw BackupValidationException(
                                "This backup is too large (limit ${humanBytes(maxBytes)}).",
                            )
                        }
                        sink.write(buf, 0, n)
                    }
                    return total
                }
            }
        } catch (e: BackupValidationException) {
            throw e
        } catch (e: IOException) {
            throw BackupValidationException("Could not read the selected file.")
        }
    }

    private fun isSymlink(file: File): Boolean = try {
        Files.isSymbolicLink(file.toPath())
    } catch (e: Exception) {
        false
    }

    companion object {
        private const val COPY_BUFFER_BYTES = 64 * 1024
        private const val MAX_APP_VERSION_CHARS = 64
        private const val MAX_COUNT_KEYS = 64
        private const val MIN_RATIO_CHECK_BYTES = 16L * 1024 * 1024

        fun defaultAppVersion(): String = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

        fun suggestedFileName(nowMs: Long): String {
            val format = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US)
            format.timeZone = TimeZone.getDefault()
            return "huabi-backup-${format.format(Date(nowMs))}.zip"
        }

        private fun humanBytes(bytes: Long): String {
            val mb = 1024L * 1024L
            if (bytes >= mb && bytes % mb == 0L) return "${bytes / mb} MB"
            val kb = 1024L
            if (bytes >= kb && bytes % kb == 0L) return "${bytes / kb} KB"
            return "$bytes bytes"
        }
    }
}
