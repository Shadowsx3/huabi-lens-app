package com.huabi.lens.reader

import android.content.Context
import android.net.Uri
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

/**
 * EPUB engine coverage: container/OPF/nav/NCX parsing, metadata and cover
 * extraction, clean page text/HTML, chapter ranges, error paths, progress
 * persistence across reopen and updateMeta/remove behaviour.
 */
@RunWith(RobolectricTestRunner::class)
class EpubReaderTest {

    private lateinit var ctx: Context
    private lateinit var workDir: File

    @Before
    fun setUp() {
        ctx = ReaderTestFixtures.ctx
        workDir = File(ctx.cacheDir, "reader-epub-test-" + System.nanoTime()).apply { mkdirs() }
        ReaderTestFixtures.reset(ctx)
    }

    @After
    fun tearDown() {
        ReaderTestFixtures.reset(ctx)
        workDir.deleteRecursively()
    }

    @Test
    fun importEpubExtractsMetadataCoverChaptersAndCleanPages(): Unit = runBlocking {
        val epub = ReaderTestFixtures.sampleEpub(File(workDir, "sample.epub"))
        val meta = ReaderLibrary.importFile(ctx, epub).getOrThrow()

        assertEquals(BookFormat.EPUB, meta.format)
        assertEquals("Test EPUB Title", meta.title)
        assertEquals("Test Author", meta.author)
        assertEquals("ja", meta.language)
        assertEquals(2, meta.pageCount)
        assertEquals(0, meta.lastPage)
        assertEquals(0L, meta.lastReadAt)
        assertTrue(meta.addedAt > 0L)
        assertFalse(meta.rtl)
        assertEquals("sample.epub", meta.source)
        assertTrue(meta.id.matches(Regex("[a-z0-9]{20}")))
        assertTrue(File(meta.sourcePath).isFile)
        assertTrue(File(meta.sourcePath).name == "source.epub")

        val cover = meta.coverPath
        assertNotNull(cover)
        assertTrue(File(cover!!).isFile)
        assertTrue(cover.endsWith("cover.png"))
        assertEquals(cover, ReaderLibrary.list(ctx).single().coverPath)

        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(meta, doc.meta)
            assertEquals(2, doc.pageCount)
            assertEquals(2, doc.chapters.size)
            assertEquals(Chapter(0, "Chapter One", 0, 0), doc.chapters[0])
            assertEquals(Chapter(1, "Chapter Two", 1, 1), doc.chapters[1])

            val first = doc.page(0) as BookPage.Text
            assertEquals(0, first.index)
            assertEquals("Chapter One", first.title)
            assertTrue(first.text.contains("Hello world."))
            assertTrue(first.text.contains("Second & last."))
            assertFalse(first.text.contains("alert"))
            assertFalse(first.text.contains("Ignored Head Title"))
            assertFalse(first.text.contains("color: red"))
            assertEquals("Chapter One\n\nHello world.\n\nSecond & last.", first.text)

            val html = first.html
            assertNotNull(html)
            assertTrue(html!!.contains("<h1>Chapter One</h1>"))
            assertTrue(html.contains("<p>Hello <em>world</em>.</p>"))
            assertTrue(html.contains("<p>Second &amp; last.</p>"))
            assertTrue(html.contains("<img src=\"data:image/png;base64,"))
            assertTrue(html.contains("alt=\"pic\""))
            assertFalse(html.contains("script"))
            assertFalse(html.contains("onclick"))
            assertFalse(html.contains("onerror"))
            assertFalse(html.contains("outside.png"))
            assertFalse(html.contains("style"))

            val second = doc.page(1) as BookPage.Text
            assertEquals(1, second.index)
            assertEquals("Chapter Two", second.title)
            assertTrue(second.text.contains("Ruby 漢 and bold text."))
            assertFalse(second.text.contains("かん"))
            val secondHtml = second.html
            assertNotNull(secondHtml)
            assertTrue(secondHtml!!.contains("<ruby>漢<rt>かん</rt></ruby>"))
            assertTrue(secondHtml.contains("<b>bold</b>"))
            assertFalse(secondHtml.contains("<img"))

            try {
                doc.page(2)
                fail("page(2) should throw IndexOutOfBoundsException")
            } catch (expected: IndexOutOfBoundsException) {
                // expected
            }
            try {
                doc.page(-1)
                fail("page(-1) should throw IndexOutOfBoundsException")
            } catch (expected: IndexOutOfBoundsException) {
                // expected
            }
        } finally {
            doc.close()
        }

        try {
            doc.page(0)
            fail("page after close should throw IllegalStateException")
        } catch (expected: IllegalStateException) {
            // expected
        }
    }

    @Test
    fun progressIsClampedPersistedAndSurvivesReopen(): Unit = runBlocking {
        val meta = ReaderLibrary.importFile(ctx, ReaderTestFixtures.sampleEpub(File(workDir, "persist.epub"))).getOrThrow()

        assertTrue(ReaderLibrary.updateProgress(ctx, meta.id, 99))
        val afterHigh = ReaderLibrary.list(ctx).single()
        assertEquals(1, afterHigh.lastPage)
        assertTrue(afterHigh.lastReadAt > 0L)

        assertTrue(ReaderLibrary.updateProgress(ctx, meta.id, -4))
        assertEquals(0, ReaderLibrary.list(ctx).single().lastPage)

        assertTrue(ReaderLibrary.updateProgress(ctx, meta.id, 1))
        assertFalse(ReaderLibrary.updateProgress(ctx, "does-not-exist", 0))

        // The library JSON file is the source of truth: reopening reads it back.
        assertTrue(File(ctx.filesDir, "reader_library.json").isFile)
        val reopened = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(1, reopened.meta.lastPage)
            assertEquals(2, reopened.pageCount)
            assertEquals("Chapter Two", reopened.chapters[1].title)
            assertEquals("Chapter Two", (reopened.page(1) as BookPage.Text).title)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun ncxTableOfContentsBuildsChapters(): Unit = runBlocking {
        val epub = ReaderTestFixtures.sampleNcxEpub(File(workDir, "ncx.epub"))
        val meta = ReaderLibrary.importFile(ctx, epub).getOrThrow()
        assertEquals("NCX Book", meta.title)
        assertEquals("Classic Author", meta.author)
        assertEquals("en", meta.language)
        assertEquals(2, meta.pageCount)
        assertNull(meta.coverPath)

        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(listOf("First Part", "Second Part"), doc.chapters.map { it.title })
            assertEquals(0, doc.chapters[0].startPage)
            assertEquals(0, doc.chapters[0].endPage)
            assertEquals(1, doc.chapters[1].startPage)
            assertEquals(1, doc.chapters[1].endPage)
            val p0 = doc.page(0) as BookPage.Text
            assertEquals("First Part", p0.title)
            assertTrue(p0.text.contains("First chapter body."))
            val p1 = doc.page(1) as BookPage.Text
            assertEquals("Second Part", p1.title)
            assertTrue(p1.text.contains("Second chapter body."))
        } finally {
            doc.close()
        }
    }

    @Test
    fun rtlSpineAndMissingTocFallBackToTitleChapter(): Unit = runBlocking {
        val epub = ReaderTestFixtures.rtlEpub(File(workDir, "rtl.epub"))
        val meta = ReaderLibrary.importFile(ctx, epub).getOrThrow()
        assertEquals("Right To Left", meta.title)
        assertTrue(meta.rtl)
        assertEquals(1, meta.pageCount)
        assertNull(meta.coverPath)

        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(1, doc.chapters.size)
            assertEquals(Chapter(0, "Right To Left", 0, 0), doc.chapters[0])
            val p = doc.page(0) as BookPage.Text
            assertEquals("Right To Left", p.title)
            assertTrue(p.text.contains("右から左へ。"))
        } finally {
            doc.close()
        }
    }

    @Test
    fun imageOnlyPagesInEpubBecomeImagePagesWithExtractedFiles(): Unit = runBlocking {
        val epub = ReaderTestFixtures.imagePageEpub(File(workDir, "illustrated.epub"))
        val meta = ReaderLibrary.importFile(ctx, epub).getOrThrow()
        assertEquals("Illustrated EPUB", meta.title)
        assertEquals(BookFormat.EPUB, meta.format)
        assertEquals(3, meta.pageCount)
        assertFalse(meta.rtl)

        var firstImagePath = ""
        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(3, doc.pageCount)
            assertEquals(listOf(Chapter(0, "Illustrated EPUB", 0, 2)), doc.chapters)

            val textPage = doc.page(0) as BookPage.Text
            assertEquals("An opening line with words.", textPage.text)
            assertFalse(textPage.html.orEmpty().contains("<img"))

            val plate = doc.page(1) as BookPage.Image
            assertEquals(1, plate.index)
            assertFalse(plate.rtl)
            assertTrue(plate.imagePath.endsWith("epub-0001.png"))
            assertTrue(File(plate.imagePath).isFile)
            assertTrue(plate.width >= 0 && plate.height >= 0)
            firstImagePath = plate.imagePath

            val raw = doc.page(2) as BookPage.Image
            assertEquals(2, raw.index)
            assertTrue(raw.imagePath.endsWith("epub-0002.png"))
            assertTrue(File(raw.imagePath).isFile)
            assertTrue(File(raw.imagePath).readBytes().isNotEmpty())
        } finally {
            doc.close()
        }

        // Extracted image pages are reused on the next open.
        val reopened = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(firstImagePath, (reopened.page(1) as BookPage.Image).imagePath)
            assertEquals(3, reopened.pageCount)
        } finally {
            reopened.close()
        }

        // Removing the book also removes the extracted pages.
        assertTrue(ReaderLibrary.remove(ctx, meta.id))
        assertFalse(File(firstImagePath).exists())
    }

    @Test
    fun updateMetaEditsStoredMetadataAndRejectsUnknownOrUnsafeIds(): Unit = runBlocking {
        val meta = ReaderLibrary.importFile(ctx, ReaderTestFixtures.sampleEpub(File(workDir, "meta.epub"))).getOrThrow()
        val edited = meta.copy(title = "Renamed", author = "Someone Else", rtl = true, language = "en", lastPage = 1)
        assertTrue(ReaderLibrary.updateMeta(ctx, edited))
        assertEquals(edited, ReaderLibrary.list(ctx).single())

        assertFalse(ReaderLibrary.updateMeta(ctx, meta.copy(id = "missing-id")))
        assertFalse(ReaderLibrary.updateMeta(ctx, meta.copy(id = "../escape")))
        assertEquals(edited, ReaderLibrary.list(ctx).single())
    }

    @Test
    fun importUriCopiesContentIntoTheLibrary(): Unit = runBlocking {
        val epub = ReaderTestFixtures.sampleEpub(File(workDir, "uri-book.epub"))
        val uri = Uri.fromFile(epub)
        val meta = ReaderLibrary.importUri(ctx, uri, formatHint = null, displayName = null).getOrThrow()
        assertEquals(BookFormat.EPUB, meta.format)
        assertEquals("Test EPUB Title", meta.title)
        assertEquals(uri.toString(), meta.source)

        // Original file can vanish after import, and the book still opens from its copy.
        assertTrue(epub.delete())
        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(2, doc.pageCount)
            assertEquals("Chapter One", (doc.page(0) as BookPage.Text).title)
        } finally {
            doc.close()
        }
        // The staging file is removed after import.
        val leftovers = ReaderLibrary.libraryDir(ctx).listFiles()?.filter { it.name.startsWith(".import-") }.orEmpty()
        assertTrue("staging files must be cleaned up", leftovers.isEmpty())
    }

    @Test
    fun invalidEpubFilesFailWithoutLeavingLibraryEntriesOrFolders(): Unit = runBlocking {
        val plainText = File(workDir, "broken.epub").apply { writeText("this is not a zip") }
        val first = ReaderLibrary.importFile(ctx, plainText)
        assertTrue(first.isFailure)
        assertTrue(first.exceptionOrNull() is java.io.IOException)
        assertFalse(first.exceptionOrNull()!!.message.isNullOrBlank())

        val zipNotEpub = File(workDir, "not-an-epub.epub")
        ReaderTestFixtures.writeZip(zipNotEpub, listOf("word/document.xml" to "<doc/>".toByteArray(Charsets.UTF_8)))
        val second = ReaderLibrary.importFile(ctx, zipNotEpub)
        assertTrue(second.isFailure)
        assertTrue(second.exceptionOrNull()!!.message!!.contains("container.xml"))

        assertTrue(ReaderLibrary.list(ctx).isEmpty())
        val dirs = ReaderLibrary.libraryDir(ctx).listFiles()?.filter { !it.name.startsWith(".") }.orEmpty()
        assertTrue("failed imports must clean their book folder", dirs.isEmpty())
        assertTrue(ReaderLibrary.open(ctx, "0123456789abcdef0123").isFailure)
    }

    @Test
    fun removeDeletesBookFolderAndLibraryEntry(): Unit = runBlocking {
        val meta = ReaderLibrary.importFile(ctx, ReaderTestFixtures.sampleEpub(File(workDir, "gone.epub"))).getOrThrow()
        val bookDir = File(ReaderLibrary.libraryDir(ctx), meta.id)
        assertTrue(bookDir.isDirectory)

        assertTrue(ReaderLibrary.remove(ctx, meta.id))
        assertFalse(bookDir.exists())
        assertTrue(ReaderLibrary.list(ctx).isEmpty())
        assertFalse(ReaderLibrary.remove(ctx, meta.id))
        assertFalse(ReaderLibrary.remove(ctx, "../etc"))
        assertTrue(ReaderLibrary.open(ctx, meta.id).isFailure)
        assertFalse(ReaderLibrary.updateProgress(ctx, meta.id, 0))
    }
}
