package com.huabi.lens.reader

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Hardening tests for very large books/archives: lazy archive imports (no
 * eager page extraction), bounded page-cache eviction, import progress and
 * cancellation, folder reference imports, capability caps and on-demand
 * covers. Fixtures stay small but exercise the streaming code paths and
 * caps; no 400 MB blobs are written to disk.
 */
@RunWith(RobolectricTestRunner::class)
class LargeBookHardeningTest {

    private lateinit var ctx: Context
    private lateinit var workDir: File

    @Before
    fun setUp() {
        ctx = ReaderTestFixtures.ctx
        workDir = File(ctx.cacheDir, "reader-hardening-test-" + System.nanoTime()).apply { mkdirs() }
        ReaderTestFixtures.reset(ctx)
    }

    @After
    fun tearDown() {
        ReaderTestFixtures.reset(ctx)
        workDir.deleteRecursively()
    }

    /** Records every progress callback; optionally flips to cancelled. */
    private class RecordingObserver(private val cancelWhen: (Long, Long, Int) -> Boolean = { _, _, _ -> false }) : ImportObserver {
        val events = ArrayList<Pair<Long, Long>>()
        var cancelled = false

        override fun onProgress(bytesDone: Long, bytesTotal: Long) {
            events.add(bytesDone to bytesTotal)
            if (!cancelled && cancelWhen(bytesDone, bytesTotal, events.size)) cancelled = true
        }

        override fun isCancelled(): Boolean = cancelled
    }

    private fun assertMonotonic(events: List<Pair<Long, Long>>) {
        assertTrue("expected progress events", events.isNotEmpty())
        for (i in 1 until events.size) {
            assertTrue("progress went backwards: ${events[i - 1]} -> ${events[i]}", events[i].first >= events[i - 1].first)
        }
    }

    private fun textFile(name: String, content: String): File = File(workDir, name).apply { writeText(content) }

    // -------------------------------------------------============= lazy archive

    @Test
    fun manyPageArchiveImportsWithoutExtractingPagesAndStreamsOnDemand(): Unit = runBlocking {
        val pageCount = 150
        val cbz = File(workDir, "big-book.cbz")
        val entries = ArrayList<Pair<String, ByteArray>>()
        // Stored in reverse order to prove natural sorting comes from the index.
        for (i in pageCount downTo 1) {
            entries.add("p$i.jpg" to "PAGE-$i".toByteArray(Charsets.UTF_8))
        }
        ReaderTestFixtures.writeZip(cbz, entries)
        val totalBytes = cbz.length()

        val observer = RecordingObserver()
        val meta = ReaderLibrary.importFile(ctx, cbz, observer = observer).getOrThrow()
        assertEquals(BookFormat.ARCHIVE, meta.format)
        assertEquals("big-book", meta.title)
        assertEquals(pageCount, meta.pageCount)
        assertTrue(meta.rtl)

        // Import progress: start at 0, monotonic, ends at the exact file size.
        assertMonotonic(observer.events)
        assertEquals(0L to totalBytes, observer.events.first())
        assertEquals(totalBytes to totalBytes, observer.events.last())
        assertTrue(observer.events.all { it.second == totalBytes })

        val bookDir = File(ReaderLibrary.libraryDir(ctx), meta.id)
        val cacheDir = File(File(ctx.cacheDir, ReaderFormats.PAGE_CACHE_DIR), meta.id)
        assertEquals(File(bookDir, "source.cbz").absolutePath, meta.sourcePath)
        assertEquals(File(bookDir, "cover.jpg").absolutePath, meta.coverPath)
        assertEquals("PAGE-1", File(meta.coverPath!!).readText())
        // Only archive + index + single-page cover: no page folder, no page cache, no temp files.
        assertEquals(setOf("source.cbz", "pages.json", "cover.jpg"), bookDir.listFiles()?.map { it.name }?.toSet())
        assertFalse(File(bookDir, "pages").exists())
        assertFalse(cacheDir.exists())

        // The index records natural order without decompressing anything.
        val indexText = File(bookDir, "pages.json").readText(Charsets.UTF_8)
        assertTrue(indexText.contains("\"name\":\"p1.jpg\""))
        assertTrue(indexText.indexOf("p2.jpg") in 0 until indexText.indexOf("p10.jpg"))
        assertTrue(indexText.indexOf("p10.jpg") < indexText.indexOf("p100.jpg"))

        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(pageCount, doc.pageCount)
            assertEquals(listOf(Chapter(0, "big-book", 0, pageCount - 1)), doc.chapters)

            val first = doc.page(0) as BookPage.Image
            assertEquals("PAGE-1", File(first.imagePath).readText())
            assertTrue(first.imagePath.endsWith("p0000.jpg"))
            assertTrue(cacheDir.isDirectory)
            assertEquals(1, cacheDir.listFiles()?.count { it.isFile } ?: 0)

            // Random access picks the right entry (natural order: p9 -> index 8 is p9.jpg, index 9 is p10.jpg).
            val ninth = doc.page(8) as BookPage.Image
            assertEquals("PAGE-9", File(ninth.imagePath).readText())
            val tenth = doc.page(9) as BookPage.Image
            assertEquals("PAGE-10", File(tenth.imagePath).readText())
            assertTrue(tenth.imagePath.endsWith("p0009.jpg"))
            val hundredth = doc.page(99) as BookPage.Image
            assertEquals("PAGE-100", File(hundredth.imagePath).readText())
            assertTrue(hundredth.imagePath.endsWith("p0099.jpg"))

            // Only requested pages were decompressed.
            assertEquals(4, cacheDir.listFiles()?.count { it.isFile } ?: 0)
            assertFalse(File(bookDir, "pages").exists())

            try {
                doc.page(pageCount)
                fail("out of range page should throw")
            } catch (expected: IndexOutOfBoundsException) {
                // expected
            }
            try {
                doc.page(-1)
                fail("negative page should throw")
            } catch (expected: IndexOutOfBoundsException) {
                // expected
            }
        } finally {
            doc.close()
        }

        // Reopen uses the persisted index and cached page files without re-extracting.
        val reopened = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(pageCount, reopened.pageCount)
            val again = reopened.page(99) as BookPage.Image
            assertEquals(File(cacheDir, "p0099.jpg").absolutePath, again.imagePath)
            assertEquals("PAGE-100", File(again.imagePath).readText())
            assertEquals(4, cacheDir.listFiles()?.count { it.isFile } ?: 0)
        } finally {
            reopened.close()
        }

        // Removal deletes the book folder and the page cache.
        assertTrue(ReaderLibrary.remove(ctx, meta.id))
        assertFalse(bookDir.exists())
        assertFalse(cacheDir.exists())
    }

    @Test
    fun missingIndexIsRebuiltFromArchiveCentralDirectoryOnOpen(): Unit = runBlocking {
        val cbz = File(workDir, "rebuild.cbz")
        ReaderTestFixtures.writeZip(
            cbz,
            listOf(
                "b.jpg" to "B".toByteArray(Charsets.UTF_8),
                "c.jpg" to "C".toByteArray(Charsets.UTF_8),
                "a.jpg" to "A".toByteArray(Charsets.UTF_8),
            ),
        )
        val meta = ReaderLibrary.importFile(ctx, cbz).getOrThrow()
        val bookDir = File(ReaderLibrary.libraryDir(ctx), meta.id)
        assertTrue(File(bookDir, "pages.json").delete())
        // Page cache is stale-free; no pages/ folder exists, so the index must be rebuilt from the zip.
        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(3, doc.pageCount)
            assertEquals("A", File((doc.page(0) as BookPage.Image).imagePath).readText())
            assertEquals("B", File((doc.page(1) as BookPage.Image).imagePath).readText())
            assertEquals("C", File((doc.page(2) as BookPage.Image).imagePath).readText())
        } finally {
            doc.close()
        }
        assertTrue(File(bookDir, "pages.json").isFile)
        val reopened = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(3, reopened.pageCount)
            assertEquals(listOf(Chapter(0, "rebuild", 0, 2)), reopened.chapters)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun archiveIndexKeepsRawEntryNamesForLazyExtraction(): Unit = runBlocking {
        val cbz = File(workDir, "weird-names.cbz")
        ReaderTestFixtures.writeZip(
            cbz,
            listOf(
                "./ch1//b.jpg" to "W-B".toByteArray(Charsets.UTF_8),
                "ch1/a.jpg" to "W-A".toByteArray(Charsets.UTF_8),
            ),
        )
        val meta = ReaderLibrary.importFile(ctx, cbz).getOrThrow()
        assertEquals(2, meta.pageCount)
        assertEquals("W-A", File(meta.coverPath!!).readText())
        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals("W-A", File((doc.page(0) as BookPage.Image).imagePath).readText())
            assertEquals("W-B", File((doc.page(1) as BookPage.Image).imagePath).readText())
            assertEquals(listOf("ch1"), doc.chapters.map { it.title })
        } finally {
            doc.close()
        }
        // Reopened from the persisted index, the raw "./ch1//b.jpg" entry is still found.
        val reopened = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals("W-B", File((reopened.page(1) as BookPage.Image).imagePath).readText())
        } finally {
            reopened.close()
        }
    }

    @Test
    fun tooManyArchivePagesAndZipGuardsAreRejected(): Unit = runBlocking {
        val oversizedCount = File(workDir, "too-many.cbz")
        val entries = ArrayList<Pair<String, ByteArray>>()
        for (i in 1..(ReaderFormats.MAX_PAGES + 1)) {
            entries.add("p$i.jpg" to "x".toByteArray(Charsets.UTF_8))
        }
        ReaderTestFixtures.writeZip(oversizedCount, entries)
        val result = ReaderLibrary.importFile(ctx, oversizedCount)
        assertTrue(result.isFailure)
        assertEquals("Too many images in archive (limit ${ReaderFormats.MAX_PAGES})", result.exceptionOrNull()?.message)
        assertTrue(ReaderLibrary.list(ctx).isEmpty())
        val dirs = ReaderLibrary.libraryDir(ctx).listFiles()?.filter { !it.name.startsWith(".") }.orEmpty()
        assertTrue("failed archive import must clean its book folder", dirs.isEmpty())

        // Declared-size cap and entry-count cap in validateZip.
        val small = File(workDir, "small.zip")
        ReaderTestFixtures.writeZip(small, listOf("a.jpg" to ByteArray(100) { 1.toByte() }, "b.jpg" to ByteArray(100) { 2.toByte() }))
        ZipFile(small).use { zip ->
            try {
                ReaderFormats.validateZip(zip, 100, 150L)
                fail("declared total above cap must fail")
            } catch (e: IOException) {
                assertEquals("Archive is too large", e.message)
            }
            try {
                ReaderFormats.validateZip(zip, 1, 1L shl 30)
                fail("entry count above cap must fail")
            } catch (e: IOException) {
                assertEquals("Archive has too many entries", e.message)
            }
            // Within caps passes.
            ReaderFormats.validateZip(zip, 2, 200L)
        }
    }

    // ------------------------------------------------------------- page cache

    @Test
    fun lazyPageCacheEvictsLeastRecentlyUsedFilesByCountAndBytes() {
        val dir = File(workDir, "page-cache")
        val cache = LazyPageCache(dir, maxFiles = 3, maxBytes = 25L)
        fun write(name: String, size: Int): File = cache.extract(name) { out ->
            out.write(ByteArray(size) { 7.toByte() })
            size.toLong()
        }

        write("a.bin", 10)
        write("b.bin", 10)
        assertEquals(20L, cache.cachedBytes())
        write("c.bin", 10) // 30 bytes > 25 -> least recently used (a.bin) evicted
        assertEquals(listOf("b.bin", "c.bin"), cache.cachedNames())
        assertEquals(20L, cache.cachedBytes())
        assertFalse(File(dir, "a.bin").exists())
        assertTrue(File(dir, "b.bin").isFile)
        assertTrue(File(dir, "c.bin").isFile)

        // Touching b.bin through existing() makes c.bin the least recently used.
        assertNotNull(cache.existing("b.bin"))
        assertNull(cache.existing("missing.bin"))
        write("d.bin", 8) // c(10)+b(10)+d(8)=28 > 25 -> c.bin evicted
        assertEquals(listOf("b.bin", "d.bin"), cache.cachedNames())
        assertEquals(18L, cache.cachedBytes())
        assertFalse(File(dir, "c.bin").exists())

        // Continue: b(10)+d(8)+e(10)=28 -> b.bin evicted; d(8)+e(10)+f(10)=28 -> d.bin evicted.
        write("e.bin", 10)
        assertEquals(listOf("d.bin", "e.bin"), cache.cachedNames())
        write("f.bin", 10)
        assertEquals(listOf("e.bin", "f.bin"), cache.cachedNames())
        assertEquals(20L, cache.cachedBytes())
        assertFalse(File(dir, "d.bin").exists())
        assertTrue(File(dir, "e.bin").isFile)
        assertTrue(File(dir, "f.bin").isFile)

        // A failing writer leaves no temp or target file and does not change the cache.
        try {
            cache.extract("bad.bin") { throw IOException("disk full") }
            fail("writer failure must propagate")
        } catch (e: IOException) {
            assertEquals("disk full", e.message)
        }
        assertFalse(File(dir, "bad.bin").exists())
        assertFalse(File(dir, "bad.bin.tmp").exists())
        assertEquals(listOf("e.bin", "f.bin"), cache.cachedNames())

        // Count-based eviction with a generous byte cap: maxFiles = 2.
        val countDir = File(workDir, "count-cache")
        val countCache = LazyPageCache(countDir, maxFiles = 2, maxBytes = 1000L)
        for (name in listOf("x.bin", "y.bin", "z.bin")) {
            countCache.extract(name) { out ->
                out.write(ByteArray(10) { 1.toByte() })
                10L
            }
        }
        assertEquals(listOf("y.bin", "z.bin"), countCache.cachedNames())
        assertFalse(File(countDir, "x.bin").exists())

        // A fresh instance adopts files left in the cache directory by an earlier session.
        val rescan = LazyPageCache(dir, maxFiles = 3, maxBytes = 25L)
        assertEquals(setOf("e.bin", "f.bin"), rescan.cachedNames().toSet())
        assertEquals(20L, rescan.cachedBytes())
        assertNotNull(rescan.existing("e.bin"))
        rescan.clear()
        assertEquals(0, dir.listFiles()?.size ?: 0)
        assertEquals(0L, rescan.cachedBytes())
    }

    // --------------------------------------------------- progress / cancel

    @Test
    fun cancellingObserverStopsFileAndUriImportsAndCleansUp(): Unit = runBlocking {
        // ~400 KB of text: large enough for the mid-copy progress path.
        val bigText = File(workDir, "cancel-me.txt").apply { writeText("word ".repeat(80_000)) }
        assertTrue(bigText.length() > ReaderFormats.PROGRESS_BYTES)

        // Cancel on the very first progress event (start of copy).
        val immediate = RecordingObserver { _, _, count -> count >= 1 }
        val first = ReaderLibrary.importFile(ctx, bigText, observer = immediate)
        assertTrue(first.isFailure)
        assertTrue("expected ImportCancelledException, got ${first.exceptionOrNull()}", first.exceptionOrNull() is ImportCancelledException)
        assertEquals("Import cancelled", first.exceptionOrNull()?.message)
        assertEquals(0L to bigText.length(), immediate.events.first())
        assertTrue(ReaderLibrary.list(ctx).isEmpty())
        assertTrue(ReaderLibrary.libraryDir(ctx).listFiles().orEmpty().isEmpty())
        assertTrue(bigText.isFile)

        // Cancel only after real bytes were copied (mid-copy progress event).
        val late = RecordingObserver { done, _, _ -> done >= ReaderFormats.PROGRESS_BYTES }
        val second = ReaderLibrary.importFile(ctx, bigText, observer = late)
        assertTrue(second.isFailure)
        assertTrue(second.exceptionOrNull() is ImportCancelledException)
        assertTrue(late.events.any { it.first >= ReaderFormats.PROGRESS_BYTES })
        assertTrue("progress must not exceed the source size", late.events.all { it.first <= bigText.length() })
        assertMonotonic(late.events)
        assertTrue(ReaderLibrary.list(ctx).isEmpty())
        assertTrue(ReaderLibrary.libraryDir(ctx).listFiles().orEmpty().isEmpty())

        // Cancel during a SAF/content URI staging copy: the staging file is removed.
        val uriObserver = RecordingObserver { _, _, count -> count >= 1 }
        val uriResult = ReaderLibrary.importUri(ctx, Uri.fromFile(bigText), observer = uriObserver)
        assertTrue(uriResult.isFailure)
        assertTrue(uriResult.exceptionOrNull() is ImportCancelledException)
        assertTrue(ReaderLibrary.list(ctx).isEmpty())
        assertTrue("staging file must be deleted on cancel", ReaderLibrary.libraryDir(ctx).listFiles().orEmpty().isEmpty())

        // A non-cancelling observer completes the import and reports start and final progress.
        val okObserver = RecordingObserver()
        val meta = ReaderLibrary.importFile(ctx, bigText, observer = okObserver).getOrThrow()
        assertMonotonic(okObserver.events)
        assertEquals(0L to bigText.length(), okObserver.events.first())
        assertEquals(bigText.length() to bigText.length(), okObserver.events.last())
        assertTrue(okObserver.events.size >= 3)
        assertEquals(1, ReaderLibrary.list(ctx).size)
        assertTrue(File(meta.sourcePath).isFile)
    }

    @Test
    fun cancellingTheImportCoroutineStopsCopyAndCleansUp(): Unit = runBlocking {
        val bigText = File(workDir, "job-cancel.txt").apply { writeText("word ".repeat(80_000)) }
        var importJob: Job? = null
        val observer = object : ImportObserver {
            override fun onProgress(bytesDone: Long, bytesTotal: Long) {
                if (bytesDone >= ReaderFormats.PROGRESS_BYTES) importJob?.cancel()
            }
        }
        val deferred = async(Dispatchers.Default) {
            importJob = coroutineContext[Job]
            ReaderLibrary.importFile(ctx, bigText, observer = observer)
        }
        try {
            deferred.await()
            fail("a cancelled import coroutine must not return a result")
        } catch (expected: CancellationException) {
            // expected: structured cancellation propagates instead of committing the import
        }
        assertTrue(importJob?.isCancelled == true)
        assertTrue(ReaderLibrary.list(ctx).isEmpty())
        assertTrue(ReaderLibrary.libraryDir(ctx).listFiles().orEmpty().isEmpty())
        assertTrue(bigText.isFile)
    }

    @Test
    fun folderImportReportsScanProgressAndSupportsCancellation(): Unit = runBlocking {
        val folder = File(workDir, "many-pages")
        folder.mkdirs()
        for (i in 1..60) {
            File(folder, "p$i.png").writeText(i.toString())
        }
        // Cancel on the first progress event: nothing is stored.
        val cancelObserver = RecordingObserver { _, _, count -> count >= 1 }
        val cancelled = ReaderLibrary.importFolder(ctx, folder, observer = cancelObserver)
        assertTrue(cancelled.isFailure)
        assertTrue(cancelled.exceptionOrNull() is ImportCancelledException)
        assertEquals(listOf(0L to -1L), cancelObserver.events)
        assertTrue(ReaderLibrary.list(ctx).isEmpty())
        assertTrue(ReaderLibrary.libraryDir(ctx).listFiles().orEmpty().isEmpty())

        // Full import: scan progress (total -1 = scanning) is followed by
        // byte-copy progress into the library-owned pages folder.
        val observer = RecordingObserver()
        val meta = ReaderLibrary.importFolder(ctx, folder, observer = observer).getOrThrow()
        assertEquals(BookFormat.IMAGES, meta.format)
        assertEquals(60, meta.pageCount)
        val bookDir = File(ReaderLibrary.libraryDir(ctx), meta.id)
        val pagesRoot = File(bookDir, "pages")
        assertEquals(pagesRoot.canonicalPath, meta.sourcePath)
        assertEquals(File(pagesRoot, "p1.png").canonicalPath, meta.coverPath)
        val totalBytes = (1..60).sumOf { i ->
            File(folder, "p$i.png").length().toInt()
        }.toLong()
        assertTrue("expected scan and copy progress, got ${observer.events}", observer.events.size >= 4)
        assertEquals(0L to -1L, observer.events.first())
        assertTrue("scan progress came first", observer.events[1].second == -1L)
        val copyEvents = observer.events.filter { it.second > 0L }
        assertTrue("expected copy progress events", copyEvents.isNotEmpty())
        assertTrue("copy events must be monotonic", copyEvents.zipWithNext().all { (a, b) -> b.first >= a.first })
        assertEquals(totalBytes to totalBytes, observer.events.last())
        assertEquals(setOf("pages", "pages.json"), bookDir.listFiles()?.map { it.name }?.toSet())

        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(60, doc.pageCount)
            assertEquals("1", File((doc.page(0) as BookPage.Image).imagePath).readText())
            assertEquals("10", File((doc.page(9) as BookPage.Image).imagePath).readText())
            assertEquals("60", File((doc.page(59) as BookPage.Image).imagePath).readText())
            assertEquals(listOf(Chapter(0, "many-pages", 0, 59)), doc.chapters)
        } finally {
            doc.close()
        }
        // Source removal no longer affects the imported book.
        folder.deleteRecursively()
        val after = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals("1", File((after.page(0) as BookPage.Image).imagePath).readText())
        } finally {
            after.close()
        }
    }

    // ---------------------------------------------------- streaming + covers

    @Test
    fun textImportStreamsWithProgressAndStripsBom(): Unit = runBlocking {
        val payload = "The quick brown fox jumps over the lazy dog. ".repeat(9000) // ~405 KB
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + payload.toByteArray(Charsets.UTF_8)
        val file = File(workDir, "streamed.txt").apply { writeBytes(bytes) }
        val observer = RecordingObserver()
        val meta = ReaderLibrary.importFile(ctx, file, observer = observer).getOrThrow()
        assertEquals("streamed", meta.title)
        assertTrue(meta.pageCount > 1)
        assertMonotonic(observer.events)
        assertEquals(0L to file.length(), observer.events.first())
        assertEquals(file.length() to file.length(), observer.events.last())
        assertEquals(observer.events.last().second, file.length())
        assertTrue("expected mid-copy progress, got ${observer.events.size} events", observer.events.size >= 3)

        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            for (i in 0 until minOf(doc.pageCount, 5)) {
                val page = doc.page(i) as BookPage.Text
                assertFalse(page.text.contains("\uFEFF"))
                assertTrue(page.text.length <= TextPager.PAGE_MAX_CHARS)
            }
            val firstPage = doc.page(0) as BookPage.Text
            assertTrue(firstPage.text.startsWith("The quick brown fox jumps over the lazy dog."))
        } finally {
            doc.close()
        }
    }

    @Test
    fun stagedUriImportReportsProgressAndAdoptsTheStagingFile(): Unit = runBlocking {
        val payload = "staged import body ".repeat(20_000) // ~380 KB
        val file = File(workDir, "staged.txt").apply { writeText(payload) }
        val uri = Uri.fromFile(file)
        val observer = RecordingObserver()
        val meta = ReaderLibrary.importUri(ctx, uri, observer = observer).getOrThrow()
        assertEquals("staged", meta.title)
        assertEquals(uri.toString(), meta.source)
        assertEquals(File(ReaderLibrary.libraryDir(ctx), meta.id).absolutePath + "/source.txt", meta.sourcePath)
        assertTrue(File(meta.sourcePath).isFile)
        assertTrue(File(meta.sourcePath).length() == file.length())
        assertTrue("original file must remain untouched", file.isFile && file.length() > 0L)
        assertMonotonic(observer.events)
        assertEquals(0L to file.length(), observer.events.first())
        assertEquals(file.length() to file.length(), observer.events.last())
        assertTrue(observer.events.all { it.second == file.length() })
        // No staging leftovers and no temp files in the library folder.
        val leftovers = ReaderLibrary.libraryDir(ctx).listFiles()?.filter { it.name.startsWith(".import-") }.orEmpty()
        assertTrue(leftovers.isEmpty())
        val bookFiles = File(ReaderLibrary.libraryDir(ctx), meta.id).listFiles()?.map { it.name }.orEmpty()
        assertTrue(bookFiles.none { it.endsWith(".tmp") })
        assertEquals(setOf("source.txt"), bookFiles.toSet())
    }

    @Test
    fun ensureCoverRendersOrReusesCoversOnDemand(): Unit = runBlocking {
        // Unknown id fails.
        assertTrue(ReaderLibrary.ensureCover(ctx, "missing-book").isFailure)

        // Text books have no cover: success with null.
        val text = ReaderLibrary.importFile(ctx, textFile("plain.txt", "Just words.")).getOrThrow()
        val textCover = ReaderLibrary.ensureCover(ctx, text.id)
        assertTrue(textCover.isSuccess)
        assertNull(textCover.getOrNull())

        // Archives: the cover is extracted lazily again when the cover file is missing.
        val cbz = File(workDir, "cover-me.cbz")
        ReaderTestFixtures.writeZip(
            cbz,
            listOf(
                "01.jpg" to "FIRST".toByteArray(Charsets.UTF_8),
                "02.jpg" to "SECOND".toByteArray(Charsets.UTF_8),
            ),
        )
        val archive = ReaderLibrary.importFile(ctx, cbz).getOrThrow()
        val bookDir = File(ReaderLibrary.libraryDir(ctx), archive.id)
        val coverFile = File(bookDir, "cover.jpg")
        assertTrue(coverFile.isFile)
        assertTrue(coverFile.delete())
        val ensured = ReaderLibrary.ensureCover(ctx, archive.id)
        assertTrue(ensured.isSuccess)
        assertEquals(coverFile.absolutePath, ensured.getOrNull())
        assertTrue(coverFile.isFile)
        assertEquals("FIRST", coverFile.readText())
        assertEquals(coverFile.absolutePath, ReaderLibrary.list(ctx).first { it.id == archive.id }.coverPath)
        // Repeated calls are cheap and idempotent.
        assertEquals(coverFile.absolutePath, ReaderLibrary.ensureCover(ctx, archive.id).getOrNull())

        // PDF covers are rendered on demand; with the Robolectric renderer unavailable the failure is a clean IOException.
        val brokenPdf = File(workDir, "broken.pdf").apply { writeText("%PDF-1.4\nnot a real pdf body\n") }
        val pdfMeta = BookMeta(
            id = "pdf-cover",
            title = "Broken",
            format = BookFormat.PDF,
            sourcePath = brokenPdf.absolutePath,
            pageCount = 1,
        )
        try {
            PdfImporter.renderCover(pdfMeta, 360)
            // Only reachable if the runtime has a working PdfRenderer; the fake PDF body still cannot render.
            fail("broken PDF cover render should fail")
        } catch (e: IOException) {
            assertFalse(e.message.isNullOrBlank())
        }
        try {
            PdfImporter.renderCover(pdfMeta.copy(sourcePath = File(workDir, "absent.pdf").absolutePath), 360)
            fail("missing PDF should fail")
        } catch (e: IOException) {
            assertEquals("PDF file is missing", e.message)
        }
    }
}
