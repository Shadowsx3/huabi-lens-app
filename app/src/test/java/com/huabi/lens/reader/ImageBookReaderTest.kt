package com.huabi.lens.reader

import android.content.Context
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

/**
 * Image books: lazy CBZ/zip archives (central-directory index, on-demand
 * streaming extraction into a bounded cache), referenced folders and single
 * images (no copying), natural order, traversal rejection and failure cleanup.
 */
@RunWith(RobolectricTestRunner::class)
class ImageBookReaderTest {

    private lateinit var ctx: Context
    private lateinit var workDir: File

    @Before
    fun setUp() {
        ctx = ReaderTestFixtures.ctx
        workDir = File(ctx.cacheDir, "reader-image-test-" + System.nanoTime()).apply { mkdirs() }
        ReaderTestFixtures.reset(ctx)
    }

    @After
    fun tearDown() {
        ReaderTestFixtures.reset(ctx)
        workDir.deleteRecursively()
    }

    private fun writeFile(file: File, content: String) {
        file.parentFile?.mkdirs()
        file.writeText(content)
    }

    @Test
    fun archiveImportIndexesLazilyWithoutExtractingPages(): Unit = runBlocking {
        val cbz = File(workDir, "manga-vol1.cbz")
        ReaderTestFixtures.writeZip(
            cbz,
            listOf(
                "ch1/10.jpg" to "ch1-10".toByteArray(Charsets.UTF_8),
                "../evil.jpg" to "evil".toByteArray(Charsets.UTF_8),
                "ch1/2.jpg" to "ch1-2".toByteArray(Charsets.UTF_8),
                "notes.txt" to "notes".toByteArray(Charsets.UTF_8),
                "ch2/001.png" to "ch2-001".toByteArray(Charsets.UTF_8),
                "/abs.jpg" to "abs".toByteArray(Charsets.UTF_8),
                "ch2/002.png" to "ch2-002".toByteArray(Charsets.UTF_8),
                "__MACOSX/ch1/._1.jpg" to "mac".toByteArray(Charsets.UTF_8),
                ".hidden/secret.jpg" to "hidden".toByteArray(Charsets.UTF_8),
                "a/../../escape.jpg" to "escape".toByteArray(Charsets.UTF_8),
            ),
        )
        val meta = ReaderLibrary.importFile(ctx, cbz).getOrThrow()
        assertEquals(BookFormat.ARCHIVE, meta.format)
        assertEquals("manga-vol1", meta.title)
        assertNull(meta.author)
        assertNull(meta.language)
        assertEquals("manga-vol1.cbz", meta.source)
        assertTrue(meta.rtl)
        assertEquals(4, meta.pageCount)

        val bookDir = File(ReaderLibrary.libraryDir(ctx), meta.id)
        assertEquals(File(bookDir, "source.cbz").absolutePath, meta.sourcePath)
        assertTrue(File(meta.sourcePath).isFile)
        // Lazy import: the archive, its index and the single-page cover exist; no extracted pages.
        assertTrue(File(bookDir, "pages.json").isFile)
        assertFalse(File(bookDir, "pages").exists())
        val cacheDir = File(File(ctx.cacheDir, ReaderFormats.PAGE_CACHE_DIR), meta.id)
        assertFalse("page cache must not exist before any page is read", cacheDir.exists())
        // Cover is a single-page, size-capped extraction of the first page.
        assertNotNull(meta.coverPath)
        assertEquals(File(bookDir, "cover.jpg").absolutePath, meta.coverPath)
        assertEquals("ch1-2", File(meta.coverPath!!).readText())
        assertEquals(setOf("source.cbz", "pages.json", "cover.jpg"), bookDir.listFiles()?.map { it.name }?.toSet())

        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(meta, doc.meta)
            assertEquals(4, doc.pageCount)
            assertEquals(listOf("ch1", "ch2"), doc.chapters.map { it.title })
            assertEquals(Chapter(0, "ch1", 0, 1), doc.chapters[0])
            assertEquals(Chapter(1, "ch2", 2, 3), doc.chapters[1])

            val expected = listOf("ch1-2", "ch1-10", "ch2-001", "ch2-002")
            val paths = ArrayList<String>()
            for (i in expected.indices) {
                val page = doc.page(i) as BookPage.Image
                assertEquals(i, page.index)
                assertTrue(page.rtl)
                val file = File(page.imagePath)
                assertTrue("page $i file missing: ${page.imagePath}", file.isFile)
                assertEquals(expected[i], file.readText())
                assertTrue(page.imagePath.startsWith(cacheDir.absolutePath))
                assertTrue(page.width >= 0 && page.height >= 0)
                paths.add(page.imagePath)
            }
            assertTrue(paths[0].endsWith("p0000.jpg"))
            assertTrue(paths[1].endsWith("p0001.jpg"))
            assertTrue(paths[2].endsWith("p0002.png"))
            assertTrue(paths[3].endsWith("p0003.png"))
            // Only the four requested pages were streamed out of the archive.
            assertEquals(4, cacheDir.listFiles()?.count { it.isFile } ?: 0)

            try {
                doc.page(4)
                fail("out of range page should throw")
            } catch (expectedEx: IndexOutOfBoundsException) {
                // expected
            }
            try {
                doc.page(-1)
                fail("negative page should throw")
            } catch (expectedEx: IndexOutOfBoundsException) {
                // expected
            }

            // No unsafe, hidden or non-image entry is indexed or extracted.
            val booksRoot = ReaderLibrary.libraryDir(ctx)
            assertFalse(File(booksRoot, "evil.jpg").exists())
            assertFalse(File(booksRoot, "abs.jpg").exists())
            assertFalse(File(ctx.filesDir, "evil.jpg").exists())
            assertFalse(File(ctx.filesDir, "escape.jpg").exists())
            assertFalse(File(booksRoot, "escape.jpg").exists())
            val allNames = booksRoot.walkTopDown().map { it.name }.toList() +
                cacheDir.listFiles()?.map { it.name }.orEmpty()
            assertFalse(allNames.any { it.contains("evil") || it.contains("escape") || it.contains("secret") || it.contains("notes") || it.contains("abs") })
        } finally {
            doc.close()
        }
        try {
            doc.page(0)
            fail("page after close should throw")
        } catch (expectedEx: IllegalStateException) {
            // expected
        }

        // Reopening reuses the cached page files without re-extracting.
        val reopened = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            val again = reopened.page(0) as BookPage.Image
            assertEquals(File(cacheDir, "p0000.jpg").absolutePath, again.imagePath)
            assertEquals("ch1-2", File(again.imagePath).readText())
            assertEquals(4, reopened.pageCount)
        } finally {
            reopened.close()
        }

        // Removing the book deletes archive, index, cover and the page cache.
        assertTrue(ReaderLibrary.remove(ctx, meta.id))
        assertFalse(bookDir.exists())
        assertFalse(cacheDir.exists())
    }

    @Test
    fun folderImportCopiesPagesIntoTheLibraryAndSurvivesSourceDeletion(): Unit = runBlocking {
        val folder = File(workDir, "My Manga")
        writeFile(File(folder, "ch1/10.png"), "F-10")
        writeFile(File(folder, "ch1/2.png"), "F-2")
        writeFile(File(folder, "ch1/1.png"), "F-1")
        writeFile(File(folder, "ch2/extra.jpg"), "F-E")
        writeFile(File(folder, "cover.jpg"), "F-C")
        writeFile(File(folder, ".DS_Store"), "junk")
        writeFile(File(folder, "notes.txt"), "not an image")
        writeFile(File(File(folder, ".hidden"), "secret.png"), "junk")

        val meta = ReaderLibrary.importFolder(ctx, folder).getOrThrow()
        assertEquals(BookFormat.IMAGES, meta.format)
        assertEquals("My Manga", meta.title)
        assertEquals("My Manga", meta.source)
        assertTrue(meta.rtl)
        assertEquals(5, meta.pageCount)

        // Folder pages are copied into the library-owned book folder so the
        // imported book never depends on the temporary SAF/cache copy or the
        // original folder still existing.
        val bookDir = File(ReaderLibrary.libraryDir(ctx), meta.id)
        val pagesRoot = File(bookDir, "pages")
        assertEquals(setOf("pages", "pages.json"), bookDir.listFiles()?.map { it.name }?.toSet())
        assertEquals(pagesRoot.canonicalPath, meta.sourcePath)
        assertEquals(File(pagesRoot, "ch1/1.png").canonicalPath, meta.coverPath)
        assertTrue(File(pagesRoot, "ch2/extra.jpg").isFile)

        // Simulate the SAF flow's finally cleanup / Android clearing the cache
        // and the user later moving the original folder away.
        folder.deleteRecursively()
        assertFalse(folder.exists())

        val expectedFiles = listOf("ch1/1.png", "ch1/2.png", "ch1/10.png", "ch2/extra.jpg", "cover.jpg")
        val expectedContent = listOf("F-1", "F-2", "F-10", "F-E", "F-C")
        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            for (i in expectedFiles.indices) {
                val page = doc.page(i) as BookPage.Image
                assertEquals(expectedContent[i], File(page.imagePath).readText())
                assertEquals(File(pagesRoot, expectedFiles[i]).canonicalPath, page.imagePath)
                assertTrue(page.rtl)
                assertTrue(page.width >= 0 && page.height >= 0)
            }
            assertEquals(listOf("ch1", "ch2", "My Manga"), doc.chapters.map { it.title })
            assertEquals(0, doc.chapters[0].startPage)
            assertEquals(2, doc.chapters[0].endPage)
            assertEquals(3, doc.chapters[1].startPage)
            assertEquals(3, doc.chapters[1].endPage)
            assertEquals(4, doc.chapters[2].startPage)
            assertEquals(4, doc.chapters[2].endPage)
        } finally {
            doc.close()
        }

        // Reopening after a process death / cache wipe still reads every page.
        val reopened = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(5, reopened.pageCount)
            assertEquals("F-C", File((reopened.page(4) as BookPage.Image).imagePath).readText())
            assertEquals("ch2", reopened.chapters[1].title)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun singleImageIsReferencedInPlaceAndBadInputsFailCleanly(): Unit = runBlocking {
        val single = File(workDir, "cover.png").apply { writeBytes(ReaderTestFixtures.pngBytes(2, 3)) }
        val singleMeta = ReaderLibrary.importFile(ctx, single).getOrThrow()
        assertEquals(BookFormat.IMAGES, singleMeta.format)
        assertEquals("cover", singleMeta.title)
        assertTrue(singleMeta.rtl)
        assertEquals(1, singleMeta.pageCount)
        assertEquals(single.canonicalPath, singleMeta.sourcePath)
        assertEquals(single.canonicalPath, singleMeta.coverPath)
        val singleBookDir = File(ReaderLibrary.libraryDir(ctx), singleMeta.id)
        assertEquals(setOf("pages.json"), singleBookDir.listFiles()?.map { it.name }?.toSet())

        val singleDoc = ReaderLibrary.open(ctx, singleMeta.id).getOrThrow()
        try {
            val page = singleDoc.page(0) as BookPage.Image
            assertEquals(single.canonicalPath, page.imagePath)
            assertTrue(File(page.imagePath).isFile)
            assertTrue(page.width >= 0 && page.height >= 0)
            assertEquals(1, singleDoc.chapters.size)
            assertEquals(Chapter(0, "cover", 0, 0), singleDoc.chapters[0])
        } finally {
            singleDoc.close()
        }
        // Deleting the referenced image makes the page fail cleanly without crashing.
        assertTrue(single.delete())
        val afterDelete = ReaderLibrary.open(ctx, singleMeta.id).getOrThrow()
        try {
            try {
                afterDelete.page(0)
                fail("missing image should throw IOException")
            } catch (expectedEx: IOException) {
                assertEquals("Page image is missing", expectedEx.message)
            }
        } finally {
            afterDelete.close()
        }
        assertTrue(ReaderLibrary.remove(ctx, singleMeta.id))

        // A zip with only unsafe, hidden or non-image entries fails and extracts nothing.
        val badZip = File(workDir, "evil.cbz")
        ReaderTestFixtures.writeZip(
            badZip,
            listOf(
                "../evil.jpg" to "x".toByteArray(Charsets.UTF_8),
                "/abs.jpg" to "x".toByteArray(Charsets.UTF_8),
                "a/../../escape.png" to "x".toByteArray(Charsets.UTF_8),
                "notes.txt" to "x".toByteArray(Charsets.UTF_8),
                "__MACOSX/._1.jpg" to "x".toByteArray(Charsets.UTF_8),
            ),
        )
        val bad = ReaderLibrary.importFile(ctx, badZip)
        assertTrue(bad.isFailure)
        assertEquals("No images found in archive", bad.exceptionOrNull()?.message)
        assertFalse(File(ReaderLibrary.libraryDir(ctx), "evil.jpg").exists())
        assertFalse(File(ctx.filesDir, "evil.jpg").exists())
        assertFalse(File(ctx.filesDir, "escape.png").exists())

        // A zip that is not a readable archive fails without crashing.
        val corrupt = File(workDir, "corrupt.cbz").apply { writeText("PK\u0003\u0004 truncated") }
        val corruptResult = ReaderLibrary.importFile(ctx, corrupt)
        assertTrue(corruptResult.isFailure)
        assertEquals("The archive is corrupt or unreadable", corruptResult.exceptionOrNull()?.message)

        // A folder without images fails cleanly.
        val emptyFolder = File(workDir, "no-images").apply { mkdirs() }
        writeFile(File(emptyFolder, "readme.txt"), "text")
        val noImages = ReaderLibrary.importFolder(ctx, emptyFolder)
        assertTrue(noImages.isFailure)
        assertEquals("No images found in folder", noImages.exceptionOrNull()?.message)

        val missingFolder = ReaderLibrary.importFolder(ctx, File(workDir, "does-not-exist"))
        assertTrue(missingFolder.isFailure)
        assertEquals("Folder not found", missingFolder.exceptionOrNull()?.message)

        // No failed import leaked a book folder.
        assertTrue(ReaderLibrary.list(ctx).isEmpty())
        val dirs = ReaderLibrary.libraryDir(ctx).listFiles()?.filter { !it.name.startsWith(".") }.orEmpty()
        assertTrue(dirs.isEmpty())
    }
}
