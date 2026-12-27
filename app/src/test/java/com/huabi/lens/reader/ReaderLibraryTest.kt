package com.huabi.lens.reader

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Library store behaviour: JSON persistence under filesDir, list ordering,
 * clamping and isolation of progress updates, corrupt-file recovery, schema
 * tolerance and atomic rewrite leftovers.
 */
@RunWith(RobolectricTestRunner::class)
class ReaderLibraryTest {

    private lateinit var ctx: Context
    private lateinit var workDir: File

    @Before
    fun setUp() {
        ctx = ReaderTestFixtures.ctx
        workDir = File(ctx.cacheDir, "reader-lib-test-" + System.nanoTime()).apply { mkdirs() }
        ReaderTestFixtures.reset(ctx)
    }

    @After
    fun tearDown() {
        ReaderTestFixtures.reset(ctx)
        workDir.deleteRecursively()
    }

    private fun textFile(name: String, body: String): File = File(workDir, name).apply { writeText(body) }

    @Test
    fun libraryDirIsReaderBooksUnderFilesDir(): Unit = runBlocking {
        assertEquals(
            File(ctx.filesDir, "reader_books").absolutePath,
            ReaderLibrary.libraryDir(ctx).absolutePath,
        )
        assertTrue(ReaderLibrary.list(ctx).isEmpty())
    }

    @Test
    fun listReturnsNewestAddedFirstAndMetadataRoundTripsThroughJson(): Unit = runBlocking {
        val metaA = ReaderLibrary.importFile(ctx, textFile("first.txt", "Alpha book content.")).getOrThrow()
        Thread.sleep(5)
        val metaB = ReaderLibrary.importFile(ctx, textFile("second.txt", "Beta book content.")).getOrThrow()
        Thread.sleep(5)
        val metaC = ReaderLibrary.importFile(ctx, textFile("third.txt", "Gamma book content.")).getOrThrow()

        val listed = ReaderLibrary.list(ctx)
        assertEquals(listOf(metaC.id, metaB.id, metaA.id), listed.map { it.id })
        assertTrue(listed.zipWithNext().all { it.first.addedAt >= it.second.addedAt })

        // The JSON file on disk is the single source of truth.
        val jsonFile = File(ctx.filesDir, "reader_library.json")
        assertTrue(jsonFile.isFile)
        val root = JSONObject(jsonFile.readText(Charsets.UTF_8))
        assertEquals(3, root.getJSONArray("books").length())
        assertFalse(File(ctx.filesDir, "reader_library.json.tmp").exists())

        // Every field survives the JSON round trip, including nulls.
        val reloaded = listed.first { it.id == metaA.id }
        assertEquals(metaA, reloaded)
        assertEquals("first", reloaded.title)
        assertNull(reloaded.author)
        assertNull(reloaded.coverPath)
        assertNull(reloaded.language)
        assertEquals("first.txt", reloaded.source)
        assertEquals(BookFormat.TEXT, reloaded.format)
        assertTrue(File(metaA.sourcePath).isFile)
        assertTrue(File(reloaded.sourcePath).isFile)
    }

    @Test
    fun progressUpdatesOneBookClampsAndIgnoresUnsafeIds(): Unit = runBlocking {
        val a = ReaderLibrary.importFile(ctx, textFile("a.txt", "Alpha")).getOrThrow()
        Thread.sleep(5)
        val b = ReaderLibrary.importFile(ctx, textFile("b.txt", "Beta")).getOrThrow()

        assertTrue(ReaderLibrary.updateProgress(ctx, a.id, 50))
        val byId = ReaderLibrary.list(ctx).associateBy { it.id }
        // Single-page text book clamps any requested page to 0.
        assertEquals(0, byId.getValue(a.id).lastPage)
        assertTrue(byId.getValue(a.id).lastReadAt > 0L)
        assertEquals(0L, byId.getValue(b.id).lastReadAt)
        assertEquals(0, byId.getValue(b.id).lastPage)

        assertFalse(ReaderLibrary.updateProgress(ctx, "../" + a.id, 1))
        assertFalse(ReaderLibrary.updateProgress(ctx, "", 1))
        assertFalse(ReaderLibrary.updateProgress(ctx, "unknown-book", 1))
        assertEquals(byId.getValue(a.id).lastReadAt, ReaderLibrary.list(ctx).first { it.id == a.id }.lastReadAt)
    }

    @Test
    fun updateMetaKeepsOtherBooksAndRejectsUnknownIds(): Unit = runBlocking {
        val a = ReaderLibrary.importFile(ctx, textFile("alpha.txt", "Alpha")).getOrThrow()
        Thread.sleep(5)
        val b = ReaderLibrary.importFile(ctx, textFile("beta.txt", "Beta")).getOrThrow()

        assertTrue(ReaderLibrary.updateMeta(ctx, a.copy(title = "Alpha Renamed", rtl = true)))
        val byId = ReaderLibrary.list(ctx).associateBy { it.id }
        assertEquals("Alpha Renamed", byId.getValue(a.id).title)
        assertTrue(byId.getValue(a.id).rtl)
        assertEquals(b, byId.getValue(b.id))
        assertFalse(ReaderLibrary.updateMeta(ctx, a.copy(id = "no-such-id")))
    }

    @Test
    fun removeDeletesOnlyTheChosenBookAndItsFolder(): Unit = runBlocking {
        val a = ReaderLibrary.importFile(ctx, textFile("alpha.txt", "Alpha")).getOrThrow()
        val b = ReaderLibrary.importFile(ctx, textFile("beta.txt", "Beta")).getOrThrow()

        assertTrue(ReaderLibrary.remove(ctx, a.id))
        assertFalse(File(ReaderLibrary.libraryDir(ctx), a.id).exists())
        assertTrue(File(ReaderLibrary.libraryDir(ctx), b.id).isDirectory)
        assertEquals(listOf(b.id), ReaderLibrary.list(ctx).map { it.id })
        assertFalse(ReaderLibrary.remove(ctx, a.id))
        assertFalse(ReaderLibrary.remove(ctx, "../" + b.id))
        val stillOpenable = ReaderLibrary.open(ctx, b.id).getOrThrow()
        try {
            assertEquals(1, stillOpenable.pageCount)
        } finally {
            stillOpenable.close()
        }
    }

    @Test
    fun corruptLibraryFileIsTreatedAsEmptyAndReplacedByNextImport(): Unit = runBlocking {
        val jsonFile = File(ctx.filesDir, "reader_library.json")
        jsonFile.writeText("{ this is not valid json", Charsets.UTF_8)
        assertTrue(ReaderLibrary.list(ctx).isEmpty())

        val meta = ReaderLibrary.importFile(ctx, textFile("recovered.txt", "Recovered text")).getOrThrow()
        assertEquals(listOf(meta.id), ReaderLibrary.list(ctx).map { it.id })
        val root = JSONObject(jsonFile.readText(Charsets.UTF_8))
        assertEquals(1, root.getJSONArray("books").length())
        assertEquals(meta.id, root.getJSONArray("books").getJSONObject(0).getString("id"))
    }

    @Test
    fun invalidStoredEntriesAreSkippedAndMissingFilesFailOpen(): Unit = runBlocking {
        val good = ReaderLibrary.importFile(ctx, textFile("good.txt", "Good text")).getOrThrow()
        val jsonFile = File(ctx.filesDir, "reader_library.json")
        val root = JSONObject(jsonFile.readText(Charsets.UTF_8))
        val books = root.getJSONArray("books")
        books.put(JSONObject().put("id", "../bad").put("title", "Bad").put("format", "TEXT").put("sourcePath", "/tmp/x"))
        books.put(JSONObject().put("id", "unknownformat").put("title", "Bad2").put("format", "COMIC").put("sourcePath", "/tmp/y"))
        books.put(
            JSONObject()
                .put("id", "missingfiles")
                .put("title", "Ghost")
                .put("format", "TEXT")
                .put("sourcePath", File(workDir, "ghost.txt").absolutePath)
                .put("pageCount", 3),
        )
        jsonFile.writeText(root.toString(), Charsets.UTF_8)

        val listed = ReaderLibrary.list(ctx)
        assertEquals(setOf(good.id, "missingfiles"), listed.map { it.id }.toSet())

        val goodDoc = ReaderLibrary.open(ctx, good.id).getOrThrow()
        try {
            assertTrue((goodDoc.page(0) as BookPage.Text).text.contains("Good text"))
        } finally {
            goodDoc.close()
        }
        val ghostOpen = ReaderLibrary.open(ctx, "missingfiles")
        assertTrue(ghostOpen.isFailure)
        assertFalse(ghostOpen.exceptionOrNull()!!.message.isNullOrBlank())
        assertTrue(ReaderLibrary.open(ctx, "../bad").isFailure)
        assertTrue(ReaderLibrary.open(ctx, "unknownformat").isFailure)

        assertTrue(ReaderLibrary.remove(ctx, "missingfiles"))
        assertEquals(listOf(good.id), ReaderLibrary.list(ctx).map { it.id })
    }

    @Test
    fun importUriHonoursDisplayNameOverrideAndRejectsUnreadableUris(): Unit = runBlocking {
        val file = textFile("raw-name.txt", "Body text for display name override.")
        val uri = android.net.Uri.fromFile(file)
        val meta = ReaderLibrary.importUri(ctx, uri, formatHint = BookFormat.TEXT, displayName = "Custom Title.txt").getOrThrow()
        assertEquals("Custom Title", meta.title)
        assertEquals(BookFormat.TEXT, meta.format)
        assertEquals(uri.toString(), meta.source)
        // Original was not modified or removed by the import.
        assertTrue(file.isFile)

        val missing = android.net.Uri.fromFile(File(workDir, "does-not-exist.epub"))
        val result = ReaderLibrary.importUri(ctx, missing, null, null)
        assertTrue(result.isFailure)
        assertFalse(result.exceptionOrNull()!!.message.isNullOrBlank())
        assertEquals(1, ReaderLibrary.list(ctx).size)
        val staging = ReaderLibrary.libraryDir(ctx).listFiles()?.filter { it.name.startsWith(".import-") }.orEmpty()
        assertTrue(staging.isEmpty())
    }
}
