package com.huabi.lens.backup

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.ReaderLookupLog
import com.huabi.lens.reader.study.ReaderMarksStore
import com.huabi.lens.reader.study.ReadingStatsStore
import com.huabi.lens.reader.study.WordKnowledgeStore
import com.huabi.lens.vocab.HiddenWordsStore
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.function.Supplier
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Robolectric tests for the local backup centre: export manifest and
 * allowlist, REPLACE round-trip, MERGE semantics, rejection of corrupt and
 * hostile archives without touching existing files, and format/limit guards.
 * All I/O goes through temp files and Robolectric's in-memory ContentResolver
 * streams; nothing touches the network.
 */
@RunWith(RobolectricTestRunner::class)
class BackupManagerTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val root: File get() = ctx.filesDir
    private val resolver get() = ctx.contentResolver

    @Before
    fun setUp() {
        wipe()
    }

    @After
    fun tearDown() {
        wipe()
    }

    // ------------------------------------------------------------- fixtures

    private fun newUri(): Uri = Uri.parse("content://com.huabi.lens.backup.test/doc/${UUID.randomUUID()}")

    private fun tempOut(name: String): File {
        val dir = File(ctx.cacheDir, "backup_test_out").apply { mkdirs() }
        val file = File(dir, name)
        if (file.exists()) file.delete()
        return file
    }

    private fun serveFile(uri: Uri, file: File) {
        shadowOf(resolver).registerInputStreamSupplier(uri, Supplier<InputStream> { FileInputStream(file) })
    }

    private fun captureTo(uri: Uri, file: File) {
        shadowOf(resolver).registerOutputStreamSupplier(uri, Supplier<OutputStream> { FileOutputStream(file) })
    }

    private fun exportTo(uri: Uri, outFile: File, engine: BackupEngine = BackupEngine(ctx)): BackupManager.BackupResult {
        captureTo(uri, outFile)
        return runBlocking { engine.export(uri) }
    }

    private fun writeFile(relative: String, bytes: ByteArray) {
        val file = File(root, relative)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }

    private fun writeFile(relative: String, text: String) = writeFile(relative, text.toByteArray(Charsets.UTF_8))

    private fun readerPrefs() = ctx.getSharedPreferences("huabi_reader_prefs", Context.MODE_PRIVATE)

    private fun savedWordsPrefs() = ctx.getSharedPreferences("huabi_reader_saved_words", Context.MODE_PRIVATE)

    private fun seedStudy() {
        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.KNOWN, reading = "たべる", atMs = 1_000L)
        WordKnowledgeStore.setStatus(ctx, "ja", "走る", KnowledgeStatus.LEARNING, reading = "はしる", atMs = 2_000L)
        ReaderLookupLog.record(
            ctx, "食べる", reading = "たべる", lang = "ja", timestamp = 3_000L, context = "ご飯を食べる",
        )
        ReaderMarksStore.addBookmark(ctx, "book-1", 3, "Chapter one", createdAt = 4_000L)
        ReaderMarksStore.addHighlight(
            ctx, "book-1", page = 3, start = 0, end = 3, text = "日本語", note = "note", createdAt = 4_100L,
        )
        ReadingStatsStore.recordSession(
            ctx, bookId = "book-1", format = "epub", startedAt = 5_000L, endedAt = 6_000L,
            pagesRead = 4, wordsLookedUp = 2,
        )
    }

    private fun seedEverything() {
        seedStudy()
        assertTrue(runBlocking { HiddenWordsStore.setHidden(ctx, SourceLangId.JA, "猫", "ねこ", hidden = true) })
        writeFile("reader_library.json", """{"version":1,"books":[{"id":"book-1","title":"Test Book"}]}""")
        writeFile("reader_library_meta.json", """{"folders":[],"books":{"book-1":{"tags":["jp"]}}}""")
        writeFile("news_cache/state.json", NEWS_STATE)
        writeFile("news_cache/lists/feed.json", """{"fetchedAt":1,"articles":[]}""")
        writeFile("news_cache/articles/a1.json", """{"id":"a1","body":"cached public article"}""")
        writeFile("reader_books/book-1/source.epub", "imported book payload")
        writeFile("emulator/library.json", EMULATOR_LIBRARY)
        writeFile("emulator/saves/abc.sav", byteArrayOf(1, 2, 3, 4, 5))
        writeFile("emulator/saves/abc.sav.bak", byteArrayOf(9, 9, 9))
        writeFile("emulator/states/abc_1.state", ByteArray(64) { (it % 17).toByte() })
        writeFile("emulator/states/abc_1.png", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))
        writeFile("emulator/states/abc_auto.state", ByteArray(32) { 7 })
        writeFile("emulator/dialog_logs/abc.json", """{"version":1,"entries":[{"text":"こんにちは"}]}""")
        writeFile("emulator/core_saves/Pocket Quest (USA).srm", ByteArray(128) { 3 })
        // Never exported: ROMs, temp imports, firmware, cores, models, books.
        writeFile("emulator/roms/abc.gba", "rom payload")
        writeFile("emulator/tmp/import-part.bin", "temp")
        writeFile("emulator/system/nds/bios.bin", "firmware")
        writeFile("cores/arm64_v27_mgba.so", "core binary")
        writeFile("vad/silero.onnx", "model")
        writeFile("dictionary/jmdict.sqlite", "dictionary")
        readerPrefs().edit()
            .putString("reader_settings_global_v1", "v=1;font=1.15;paper=SEPIA")
            .putString("book_position_book-1", "v=1;p=12;f=0.25")
            .putStringSet("book_bookmarks_book-1", setOf("3", "9"))
            .putString("unrelated_reader_key", "not exported")
            .commit()
        savedWordsPrefs().edit()
            .putStringSet("entries", setOf("猫\u0001ねこ\u0001cat"))
            .commit()
        // Secrets live in huabi_prefs and must never reach the archive.
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit()
            .putString("openai_api_key", SECRET_VALUE)
            .putString("deepl_api_key", SECRET_VALUE)
            .commit()
    }

    /** Deletes local app data and clears caches/prefs, leaving archive files in cache untouched. */
    private fun clearLocalData() {
        WordKnowledgeStore.resetForTest(ctx)
        ReaderLookupLog.resetForTest(ctx)
        ReaderMarksStore.resetForTest(ctx)
        ReadingStatsStore.resetForTest(ctx)
        runBlocking { HiddenWordsStore.resetForTest(ctx) }
        for (dir in listOf(
            "reader_study", "vocab", "news_cache", "emulator", "reader_books", "cores", "vad", "dictionary",
        )) {
            File(root, dir).deleteRecursively()
        }
        File(root, "reader_library.json").delete()
        File(root, "reader_library_meta.json").delete()
        File(root.parentFile, "evil.txt").delete()
        File(root.parentFile, "escape.txt").delete()
        for (name in listOf("huabi_reader_prefs", "huabi_reader_saved_words", "huabi_prefs")) {
            ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    private fun wipe() {
        clearLocalData()
        File(ctx.cacheDir, "backup_test_out").deleteRecursively()
        File(ctx.cacheDir, "backup_io").deleteRecursively()
    }

    private fun zipText(zip: ZipFile, name: String): String {
        val entry = zip.getEntry(name) ?: error("missing zip entry $name")
        return zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun manifestFor(entries: List<String>, format: Int = 1): ByteArray {
        val arr = JSONArray()
        for (entry in entries) arr.put(entry)
        return JSONObject()
            .put("kind", "huabi-lens-backup")
            .put("format", format)
            .put("createdAt", 1_700_000_000_000L)
            .put("appVersion", "test")
            .put("counts", JSONObject())
            .put("entries", arr)
            .toString()
            .toByteArray(Charsets.UTF_8)
    }

    private fun zipOf(entries: List<Pair<String, ByteArray>>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    // --------------------------------------------------------------- test 1

    @Test
    fun exportWritesValidZipWithManifestCountsAndExcludesPrivateData() {
        seedEverything()
        val out = tempOut("export.zip")
        val result = exportTo(newUri(), out)
        assertTrue(result.toString(), result is BackupManager.BackupResult.Success)
        val summary = (result as BackupManager.BackupResult.Success).summary

        assertEquals(out.length(), summary.bytes)
        assertEquals(summary.entries.size, summary.fileCount)
        assertTrue(summary.createdAt > 0L)
        assertEquals(BackupEngine.defaultAppVersion(), summary.appVersion)
        assertTrue(summary.appVersion.isNotBlank())

        val expected = setOf(
            "files/reader_study/word_knowledge.json",
            "files/reader_study/lookup_log.json",
            "files/reader_study/marks.json",
            "files/reader_study/reading_stats.json",
            "files/vocab/hidden_words.sqlite",
            "files/reader_library.json",
            "files/reader_library_meta.json",
            "files/news_cache/state.json",
            "files/emulator/library.json",
            "files/emulator/saves/abc.sav",
            "files/emulator/saves/abc.sav.bak",
            "files/emulator/states/abc_1.state",
            "files/emulator/states/abc_1.png",
            "files/emulator/states/abc_auto.state",
            "files/emulator/dialog_logs/abc.json",
            "files/emulator/core_saves/Pocket Quest (USA).srm",
            "prefs/huabi_reader_prefs.json",
            "prefs/huabi_reader_saved_words.json",
        )
        assertTrue("missing entries: ${expected - summary.entries.toSet()}", summary.entries.containsAll(expected))
        assertEquals(summary.entries.sorted(), summary.entries)
        for (entry in summary.entries) {
            assertFalse(entry, entry.contains("/roms/"))
            assertFalse(entry, entry.contains("/tmp/"))
            assertFalse(entry, entry.contains("/system/"))
            assertFalse(entry, entry.startsWith("cores/"))
            assertFalse(entry, entry.contains("reader_books"))
            assertFalse(entry, entry.contains("news_cache/lists"))
            assertFalse(entry, entry.contains("news_cache/articles"))
            assertFalse(entry, entry.contains("huabi_prefs"))
            assertFalse(entry, entry.contains("vad/"))
            assertFalse(entry, entry.contains("dictionary/"))
        }

        val expectedCounts = mapOf(
            "reader_study" to 4,
            "vocab" to summary.entries.count { it.startsWith("files/vocab/") },
            "reader_library" to 2,
            "news" to 1,
            "emulator_library" to 1,
            "emulator_saves" to 2,
            "emulator_states" to 3,
            "emulator_dialog_logs" to 1,
            "emulator_core_saves" to 1,
            "reader_prefs" to 2,
        )
        assertEquals(summary.fileCount, expectedCounts.values.sum())

        ZipFile(out).use { zip ->
            val names = zip.entries().toList().map { it.name }
            assertEquals((setOf("manifest.json") + summary.entries).toSet(), names.toSet())
            assertEquals(summary.entries.size + 1, names.size)
            val manifest = JSONObject(zipText(zip, "manifest.json"))
            assertEquals("huabi-lens-backup", manifest.getString("kind"))
            assertEquals(BackupManager.FORMAT, manifest.getInt("format"))
            assertEquals(summary.createdAt, manifest.getLong("createdAt"))
            assertEquals(summary.appVersion, manifest.getString("appVersion"))
            val manifestEntriesArr = manifest.getJSONArray("entries")
            val manifestEntries = (0 until manifestEntriesArr.length()).map { manifestEntriesArr.getString(it) }
            assertEquals(summary.entries, manifestEntries)
            val declaredTotal = manifest.getLong("totalBytes")
            assertTrue(declaredTotal > 0L)
            val actualTotal = manifestEntries.sumOf { zip.getEntry(it).size.coerceAtLeast(0L) }
            assertEquals(actualTotal, declaredTotal)
            val countsObj = manifest.getJSONObject("counts")
            for ((key, value) in expectedCounts) {
                assertEquals(key, value, countsObj.getInt(key))
            }
            // No archived payload or reader-prefs slice leaks secrets or non-allowlisted keys.
            for (name in names) {
                val text = zip.getInputStream(zip.getEntry(name)).use { it.readBytes().toString(Charsets.ISO_8859_1) }
                assertFalse(name, text.contains(SECRET_VALUE))
            }
            val readerPrefsJson = JSONObject(zipText(zip, "prefs/huabi_reader_prefs.json"))
            val prefEntries = readerPrefsJson.getJSONObject("entries")
            assertTrue(prefEntries.has("reader_settings_global_v1"))
            assertTrue(prefEntries.has("book_bookmarks_book-1"))
            assertTrue(prefEntries.has("book_position_book-1"))
            assertFalse(prefEntries.has("unrelated_reader_key"))
        }

        val inspectUri = newUri()
        serveFile(inspectUri, out)
        val preview = runBlocking { BackupManager.inspect(ctx, inspectUri) }
        assertTrue(preview.error ?: "preview should be valid", preview.valid)
        assertNull(preview.error)
        assertEquals(BackupManager.FORMAT, preview.format)
        assertEquals(summary.createdAt, preview.createdAt)
        assertEquals(summary.appVersion, preview.appVersion)
        assertEquals(summary.bytes, preview.bytes)
        assertEquals(expectedCounts, preview.counts)
    }

    // --------------------------------------------------------------- test 2

    @Test
    fun replaceRestoreRoundTripsStudyHiddenWordsNewsReaderAndEmulatorData() {
        seedEverything()
        val out = tempOut("roundtrip.zip")
        val exported = exportTo(newUri(), out)
        assertTrue(exported.toString(), exported is BackupManager.BackupResult.Success)
        val summary = (exported as BackupManager.BackupResult.Success).summary

        val originalWordKnowledge = File(root, "reader_study/word_knowledge.json").readText()
        val originalNews = File(root, "news_cache/state.json").readText()
        val originalSave = File(root, "emulator/saves/abc.sav").readBytes()
        val originalDialog = File(root, "emulator/dialog_logs/abc.json").readText()
        val originalLibrary = File(root, "emulator/library.json").readText()
        val originalHidden = runBlocking { HiddenWordsStore.loaded(ctx, SourceLangId.JA) }
        assertEquals(setOf("猫"), originalHidden)

        // Diverge the live state after the backup. Study stores keep their caches loaded.
        WordKnowledgeStore.setStatus(ctx, "ja", "犬", KnowledgeStatus.KNOWN, atMs = 9_000L)
        writeFile("reader_study/word_knowledge.json", """{"format":"huabi-reader-word-knowledge","version":1,"langs":{}}""")
        assertTrue(runBlocking { HiddenWordsStore.setHidden(ctx, SourceLangId.JA, "犬", "いぬ", hidden = true) })
        assertEquals(setOf("猫", "犬"), runBlocking { HiddenWordsStore.loaded(ctx, SourceLangId.JA) })
        writeFile("news_cache/state.json", """{"version":1,"noticeAcknowledged":false}""")
        writeFile("emulator/saves/abc.sav", byteArrayOf(42))
        writeFile("emulator/dialog_logs/abc.json", """{"version":1,"entries":[]}""")
        File(root, "emulator/library.json").delete()
        File(root, "reader_library.json").delete()
        File(root, "reader_library_meta.json").delete()
        readerPrefs().edit()
            .putString("reader_settings_global_v1", "v=1;font=9.9")
            .remove("book_position_book-1")
            .commit()

        val restoreUri = newUri()
        serveFile(restoreUri, out)
        val result = runBlocking { BackupManager.restore(ctx, restoreUri, BackupManager.RestoreMode.REPLACE) }
        assertTrue(result.toString(), result is BackupManager.RestoreResult.Success)
        result as BackupManager.RestoreResult.Success
        assertEquals(summary.fileCount, result.restored)
        assertEquals(0, result.skipped)

        // Study stores reload from the restored files (caches were invalidated).
        assertEquals(originalWordKnowledge, File(root, "reader_study/word_knowledge.json").readText())
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "食べる"))
        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.status(ctx, "ja", "犬"))
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "走る"))
        assertNotNull(ReaderLookupLog.find(ctx, "ja", "食べる"))
        assertEquals(1, ReaderMarksStore.bookmarkCount(ctx, "book-1"))
        assertEquals(1, ReaderMarksStore.highlightCount(ctx, "book-1"))
        assertEquals(1, ReadingStatsStore.recentSessions(ctx).size)

        // Hidden words reload from the restored SQLite file, not the stale cache.
        assertEquals(originalHidden, runBlocking { HiddenWordsStore.loaded(ctx, SourceLangId.JA) })

        // News state, reader index files and emulator progress round-trip byte for byte.
        assertEquals(originalNews, File(root, "news_cache/state.json").readText())
        assertTrue(File(root, "reader_library.json").readText().contains("\"book-1\""))
        assertTrue(File(root, "reader_library_meta.json").readText().contains("jp"))
        assertArrayEquals(originalSave, File(root, "emulator/saves/abc.sav").readBytes())
        assertEquals(originalDialog, File(root, "emulator/dialog_logs/abc.json").readText())
        assertEquals(originalLibrary, File(root, "emulator/library.json").readText())
        assertArrayEquals(ByteArray(32) { 7 }, File(root, "emulator/states/abc_auto.state").readBytes())
        assertArrayEquals(ByteArray(128) { 3 }, File(root, "emulator/core_saves/Pocket Quest (USA).srm").readBytes())

        // Reader preferences: archived allowlisted keys replace current values, unrelated keys stay.
        val prefs = readerPrefs()
        assertEquals("v=1;font=1.15;paper=SEPIA", prefs.getString("reader_settings_global_v1", null))
        assertEquals(setOf("3", "9"), prefs.getStringSet("book_bookmarks_book-1", emptySet()))
        assertEquals("v=1;p=12;f=0.25", prefs.getString("book_position_book-1", null))
        assertEquals("not exported", prefs.getString("unrelated_reader_key", null))
        assertEquals(
            setOf("猫\u0001ねこ\u0001cat"),
            savedWordsPrefs().getStringSet("entries", emptySet()),
        )
    }

    // --------------------------------------------------------------- test 3

    @Test
    fun mergeKeepsExistingStateAndAddsOnlyWhatIsMissing() {
        // Archive state A.
        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.LEARNING, atMs = 1_000L)
        WordKnowledgeStore.setStatus(ctx, "ja", "走る", KnowledgeStatus.KNOWN, atMs = 1_000L)
        ReaderMarksStore.addBookmark(ctx, "book-1", 1, "Archived bookmark", createdAt = 100L)
        ReaderLookupLog.record(ctx, "食べる", lang = "ja", timestamp = 100L)
        ReadingStatsStore.recordSession(
            ctx, bookId = "book-1", format = "epub", startedAt = 100L, endedAt = 200L, pagesRead = 1,
        )
        assertTrue(runBlocking { HiddenWordsStore.setHidden(ctx, SourceLangId.JA, "猫", "ねこ", hidden = true) })
        writeFile("news_cache/state.json", """{"marker":"archived"}""")
        writeFile("reader_library.json", """{"version":1,"books":[{"id":"archived-book"}]}""")
        writeFile("emulator/saves/abc.sav", byteArrayOf(1, 1, 1))
        writeFile("emulator/states/abc_1.state", byteArrayOf(2, 2, 2))
        writeFile("emulator/dialog_logs/abc.json", """{"version":1,"entries":[{"text":"archived"}]}""")
        readerPrefs().edit()
            .putString("reader_settings_global_v1", "archived-settings")
            .putStringSet("book_bookmarks_book-1", setOf("1"))
            .putString("book_position_book-1", "archived-position")
            .commit()
        savedWordsPrefs().edit().putStringSet("entries", setOf("archived-word")).commit()

        val out = tempOut("merge.zip")
        val exported = exportTo(newUri(), out)
        assertTrue(exported.toString(), exported is BackupManager.BackupResult.Success)
        val summary = (exported as BackupManager.BackupResult.Success).summary

        // Current state B: stronger/newer where both exist, different content, some files missing.
        clearLocalData()
        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.KNOWN, atMs = 500L)
        WordKnowledgeStore.setStatus(ctx, "ja", "飲む", KnowledgeStatus.LEARNING, atMs = 9_000L)
        ReaderMarksStore.addBookmark(ctx, "book-1", 5, "Current bookmark", createdAt = 500L)
        ReaderLookupLog.record(ctx, "犬", lang = "ja", timestamp = 500L)
        ReadingStatsStore.recordSession(
            ctx, bookId = "book-1", format = "pdf", startedAt = 500L, endedAt = 600L, pagesRead = 9,
        )
        assertTrue(runBlocking { HiddenWordsStore.setHidden(ctx, SourceLangId.JA, "犬", "いぬ", hidden = true) })
        writeFile("news_cache/state.json", """{"marker":"current"}""")
        writeFile("emulator/saves/abc.sav", byteArrayOf(9, 9, 9))
        readerPrefs().edit()
            .putString("reader_settings_global_v1", "current-settings")
            .putStringSet("book_bookmarks_book-1", setOf("2"))
            .commit()
        savedWordsPrefs().edit().putStringSet("entries", setOf("current-word")).commit()

        val mergeUri = newUri()
        serveFile(mergeUri, out)
        val result = runBlocking { BackupManager.restore(ctx, mergeUri, BackupManager.RestoreMode.MERGE) }
        assertTrue(result.toString(), result is BackupManager.RestoreResult.Success)
        result as BackupManager.RestoreResult.Success
        assertTrue("restored=${result.restored}", result.restored > 0)
        assertTrue("skipped=${result.skipped}", result.skipped > 0)
        assertEquals(summary.fileCount, result.restored + result.skipped)

        // Word knowledge merges by rank then timestamp: current stronger state wins, missing word added.
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "食べる"))
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "走る"))
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "飲む"))
        assertEquals(500L, WordKnowledgeStore.entry(ctx, "ja", "食べる")?.updatedAt)

        // Bookmarks merge by id: both the archived and current bookmark exist.
        val bookmarkLabels = ReaderMarksStore.listBookmarks(ctx, "book-1").map { it.label }.toSet()
        assertEquals(setOf("Archived bookmark", "Current bookmark"), bookmarkLabels)

        // Stores without a merge rule keep the current file and never add archive entries to it.
        assertNotNull(ReaderLookupLog.find(ctx, "ja", "犬"))
        assertNull(ReaderLookupLog.find(ctx, "ja", "食べる"))
        val sessions = ReadingStatsStore.recentSessions(ctx)
        assertEquals(1, sessions.size)
        assertEquals("pdf", sessions.single().format)
        assertEquals(9, sessions.single().pagesRead)
        assertEquals(setOf("犬"), runBlocking { HiddenWordsStore.loaded(ctx, SourceLangId.JA) })

        // Missing files are restored; existing ones are kept.
        assertEquals("""{"marker":"current"}""", File(root, "news_cache/state.json").readText())
        assertTrue(File(root, "reader_library.json").readText().contains("archived-book"))
        assertArrayEquals(byteArrayOf(9, 9, 9), File(root, "emulator/saves/abc.sav").readBytes())
        assertArrayEquals(byteArrayOf(2, 2, 2), File(root, "emulator/states/abc_1.state").readBytes())
        assertEquals(
            """{"version":1,"entries":[{"text":"archived"}]}""",
            File(root, "emulator/dialog_logs/abc.json").readText(),
        )

        // Reader preferences: existing string kept, string sets unioned, missing key added.
        val prefs = readerPrefs()
        assertEquals("current-settings", prefs.getString("reader_settings_global_v1", null))
        assertEquals(setOf("1", "2"), prefs.getStringSet("book_bookmarks_book-1", emptySet()))
        assertEquals("archived-position", prefs.getString("book_position_book-1", null))
        assertEquals(
            setOf("current-word", "archived-word"),
            savedWordsPrefs().getStringSet("entries", emptySet()),
        )
        // Same-rank newer archived timestamp wins for word knowledge.
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "走る"))
        assertEquals(1_000L, WordKnowledgeStore.entry(ctx, "ja", "走る")?.updatedAt)
    }

    // --------------------------------------------------------------- test 4

    @Test
    fun corruptAndHostileArchivesAreRejectedWithoutTouchingExistingFiles() {
        seedEverything()
        val wordPath = File(root, "reader_study/word_knowledge.json")
        val newsPath = File(root, "news_cache/state.json")
        val hiddenPath = File(root, "vocab/hidden_words.sqlite")
        val savePath = File(root, "emulator/saves/abc.sav")
        val wordBefore = wordPath.readBytes()
        val newsBefore = newsPath.readBytes()
        val hiddenBefore = hiddenPath.readBytes()
        val saveBefore = savePath.readBytes()

        fun assertUntouched() {
            assertArrayEquals(wordBefore, wordPath.readBytes())
            assertArrayEquals(newsBefore, newsPath.readBytes())
            assertArrayEquals(hiddenBefore, hiddenPath.readBytes())
            assertArrayEquals(saveBefore, savePath.readBytes())
            assertFalse(File(root.parentFile, "evil.txt").exists())
            assertFalse(File(root.parentFile, "escape.txt").exists())
            assertFalse(File(root, "secret.txt").exists())
        }

        // A. Plain garbage.
        val garbage = tempOut("garbage.zip").apply { writeText("this is definitely not a zip archive") }
        val garbageUri = newUri()
        serveFile(garbageUri, garbage)
        val garbagePreview = runBlocking { BackupManager.inspect(ctx, garbageUri) }
        assertFalse(garbagePreview.valid)
        assertNotNull(garbagePreview.error)
        assertEquals(0, garbagePreview.format)
        val garbageRestoreUri = newUri()
        serveFile(garbageRestoreUri, garbage)
        val garbageResult = runBlocking { BackupManager.restore(ctx, garbageRestoreUri, BackupManager.RestoreMode.REPLACE) }
        assertTrue(garbageResult is BackupManager.RestoreResult.Failure)
        assertTrue((garbageResult as BackupManager.RestoreResult.Failure).message.isNotBlank())
        assertUntouched()

        // B. Truncated valid archive.
        val validOut = tempOut("valid.zip")
        assertTrue(exportTo(newUri(), validOut) is BackupManager.BackupResult.Success)
        val validBytes = validOut.readBytes()
        val truncated = tempOut("truncated.zip")
        truncated.writeBytes(validBytes.copyOf(validBytes.size / 2))
        val truncUri = newUri()
        serveFile(truncUri, truncated)
        val truncResult = runBlocking { BackupManager.restore(ctx, truncUri, BackupManager.RestoreMode.REPLACE) }
        assertTrue(truncResult is BackupManager.RestoreResult.Failure)
        assertUntouched()

        // C. Path traversal, absolute path, unsupported entry and missing manifest.
        val manifestWithKnownFile = manifestFor(listOf("files/news_cache/state.json"))
        val hostileArchives = listOf(
            "traversal" to zipOf(
                listOf(
                    "manifest.json" to manifestFor(listOf("../evil.txt", "files/news_cache/state.json")),
                    "../evil.txt" to "pwned".toByteArray(),
                    "files/news_cache/state.json" to "{}".toByteArray(),
                ),
            ),
            "absolute" to zipOf(
                listOf(
                    "manifest.json" to manifestWithKnownFile,
                    "/absolute-evil.txt" to "pwned".toByteArray(),
                    "files/news_cache/state.json" to "{}".toByteArray(),
                ),
            ),
            "nested-traversal" to zipOf(
                listOf(
                    "manifest.json" to manifestFor(listOf("files/emulator/core_saves/../../evil.txt")),
                    "files/emulator/core_saves/../../evil.txt" to "pwned".toByteArray(),
                ),
            ),
            "unsupported-entry" to zipOf(
                listOf(
                    "manifest.json" to manifestFor(listOf("files/secret.txt")),
                    "files/secret.txt" to "hidden".toByteArray(),
                ),
            ),
            "missing-manifest" to zipOf(
                listOf("files/news_cache/state.json" to "{}".toByteArray()),
            ),
            "not-a-backup" to zipOf(
                listOf("manifest.json" to """{"kind":"something-else","format":1}""".toByteArray()),
            ),
        )
        for ((label, bytes) in hostileArchives) {
            val file = tempOut("hostile-$label.zip").apply { writeBytes(bytes) }
            val inspectUri = newUri()
            serveFile(inspectUri, file)
            val preview = runBlocking { BackupManager.inspect(ctx, inspectUri) }
            assertFalse(label, preview.valid)
            assertNotNull(label, preview.error)
            val restoreUri = newUri()
            serveFile(restoreUri, file)
            val result = runBlocking { BackupManager.restore(ctx, restoreUri, BackupManager.RestoreMode.REPLACE) }
            assertTrue("$label: $result", result is BackupManager.RestoreResult.Failure)
            assertUntouched()
        }

        // D. Structurally valid archive whose study file has the wrong content is rejected at staging.
        val badContent = tempOut("bad-content.zip").apply {
            writeBytes(
                zipOf(
                    listOf(
                        "manifest.json" to manifestFor(listOf("files/reader_study/word_knowledge.json")),
                        "files/reader_study/word_knowledge.json" to """{"format":"wrong-format","langs":{}}""".toByteArray(),
                    ),
                ),
            )
        }
        val badUri = newUri()
        serveFile(badUri, badContent)
        val badResult = runBlocking { BackupManager.restore(ctx, badUri, BackupManager.RestoreMode.REPLACE) }
        assertTrue(badResult is BackupManager.RestoreResult.Failure)
        assertTrue((badResult as BackupManager.RestoreResult.Failure).message.contains("damaged"))
        assertUntouched()

        // E. Newer manifest format gets a specific friendly message in both inspect and restore.
        val newer = tempOut("newer.zip").apply {
            writeBytes(
                zipOf(
                    listOf(
                        "manifest.json" to manifestFor(listOf("files/news_cache/state.json"), format = BackupManager.FORMAT + 1),
                        "files/news_cache/state.json" to "{}".toByteArray(),
                    ),
                ),
            )
        }
        val newerInspectUri = newUri()
        serveFile(newerInspectUri, newer)
        val newerPreview = runBlocking { BackupManager.inspect(ctx, newerInspectUri) }
        assertFalse(newerPreview.valid)
        assertEquals(BackupManager.FORMAT + 1, newerPreview.format)
        assertTrue(newerPreview.error.orEmpty().contains("newer version"))
        val newerRestoreUri = newUri()
        serveFile(newerRestoreUri, newer)
        val newerResult = runBlocking { BackupManager.restore(ctx, newerRestoreUri, BackupManager.RestoreMode.MERGE) }
        assertTrue(newerResult is BackupManager.RestoreResult.Failure)
        assertTrue((newerResult as BackupManager.RestoreResult.Failure).message.contains("newer version"))
        assertUntouched()
    }

    // --------------------------------------------------------------- test 5

    @Test
    fun suggestedFileNameFollowsTheExpectedPattern() {
        val name = BackupManager.suggestedFileName()
        assertTrue(name, Regex("^huabi-backup-\\d{8}-\\d{4}\\.zip$").matches(name))
        assertEquals(30, name.length)
        // Fixed instant is formatted in local time with zero padding.
        val fixed = BackupEngine.suggestedFileName(0L)
        assertTrue(fixed, Regex("^huabi-backup-\\d{8}-\\d{4}\\.zip$").matches(fixed))
    }

    @Test
    fun archiveLimitsRejectTooManyEntriesAndOversizedFilesOrArchives() {
        writeFile("reader_study/word_knowledge.json", """{"format":"huabi-reader-word-knowledge","version":1,"langs":{}}""")
        writeFile("reader_study/marks.json", """{"format":"huabi-reader-marks","version":1,"books":{}}""")
        writeFile("reader_study/lookup_log.json", """{"format":"huabi-reader-lookup-log","version":1,"entries":[]}""")
        val out = tempOut("limits.zip")
        val export = exportTo(newUri(), out)
        assertTrue(export.toString(), export is BackupManager.BackupResult.Success)
        assertEquals(3, (export as BackupManager.BackupResult.Success).summary.fileCount)

        fun restoreWith(engine: BackupEngine, file: File): BackupManager.RestoreResult {
            val uri = newUri()
            serveFile(uri, file)
            return runBlocking { engine.restore(uri, BackupManager.RestoreMode.REPLACE) }
        }

        // Too many archive entries (3 files + manifest = 4).
        val tooMany = BackupEngine(ctx, limits = BackupLimits(maxEntries = 3))
        val tooManyUri = newUri()
        serveFile(tooManyUri, out)
        val tooManyPreview = runBlocking { tooMany.inspect(tooManyUri) }
        assertFalse(tooManyPreview.valid)
        assertTrue(tooManyPreview.error.orEmpty(), tooManyPreview.error.orEmpty().contains("too many"))
        assertTrue(restoreWith(tooMany, out) is BackupManager.RestoreResult.Failure)

        // A single file beyond the per-entry cap.
        val entryCap = BackupEngine(ctx, limits = BackupLimits(maxEntryBytes = 40))
        val entryUri = newUri()
        serveFile(entryUri, out)
        val entryPreview = runBlocking { entryCap.inspect(entryUri) }
        assertFalse(entryPreview.valid)
        assertTrue(entryPreview.error.orEmpty(), entryPreview.error.orEmpty().contains("too large"))
        assertTrue(restoreWith(entryCap, out) is BackupManager.RestoreResult.Failure)

        // Uncompressed total beyond the total cap.
        val totalCap = BackupEngine(ctx, limits = BackupLimits(maxTotalBytes = 60))
        val totalUri = newUri()
        serveFile(totalUri, out)
        val totalPreview = runBlocking { totalCap.inspect(totalUri) }
        assertFalse(totalPreview.valid)
        assertTrue(totalPreview.error.orEmpty(), totalPreview.error.orEmpty().contains("too large"))
        assertTrue(restoreWith(totalCap, out) is BackupManager.RestoreResult.Failure)

        // Archive file itself beyond the archive cap.
        val archiveCap = BackupEngine(ctx, limits = BackupLimits(maxArchiveBytes = 32))
        val archiveUri = newUri()
        serveFile(archiveUri, out)
        val archivePreview = runBlocking { archiveCap.inspect(archiveUri) }
        assertFalse(archivePreview.valid)
        assertTrue(archivePreview.error.orEmpty(), archivePreview.error.orEmpty().contains("too large"))
        assertTrue(restoreWith(archiveCap, out) is BackupManager.RestoreResult.Failure)

        // Export refuses to exceed the entry budget and leaves no output behind.
        val smallExport = tempOut("limits-export.zip")
        val exportUri = newUri()
        val exportResult = exportTo(exportUri, smallExport, BackupEngine(ctx, limits = BackupLimits(maxEntries = 2)))
        assertTrue(exportResult is BackupManager.BackupResult.Failure)
        assertTrue((exportResult as BackupManager.BackupResult.Failure).message.contains("Too many files"))

        // Nothing above modified the existing study files.
        assertTrue(File(root, "reader_study/word_knowledge.json").isFile)
        assertEquals(
            """{"format":"huabi-reader-marks","version":1,"books":{}}""",
            File(root, "reader_study/marks.json").readText(),
        )
    }

    private companion object {
        const val SECRET_VALUE = "sk-secret-test-value-should-never-be-exported"
        const val NEWS_STATE =
            """{"version":1,"bookmarks":[{"id":"a1"}],"history":[],"words":[],"progress":{},"customSources":[],"noticeAcknowledged":true}"""
        const val EMULATOR_LIBRARY = """{"version":2,"roms":[],"settings":{"videoFilter":"NEAREST"}}"""
    }
}
