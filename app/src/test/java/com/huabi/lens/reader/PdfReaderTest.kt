package com.huabi.lens.reader

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

/**
 * PDF handling that is testable without a native PDF renderer: magic
 * detection, clean failure paths (corrupt/empty/unopenable PDFs never leave
 * library entries or folders behind) and a tolerant success path in case the
 * test runtime provides a working PdfRenderer.
 */
@RunWith(RobolectricTestRunner::class)
class PdfReaderTest {

    private lateinit var ctx: Context
    private lateinit var workDir: File

    @Before
    fun setUp() {
        ctx = ReaderTestFixtures.ctx
        workDir = File(ctx.cacheDir, "reader-pdf-test-" + System.nanoTime()).apply { mkdirs() }
        ReaderTestFixtures.reset(ctx)
    }

    @After
    fun tearDown() {
        ReaderTestFixtures.reset(ctx)
        workDir.deleteRecursively()
    }

    private fun leftoverBookDirs(): List<File> =
        ReaderLibrary.libraryDir(ctx).listFiles()?.filter { !it.name.startsWith(".") }.orEmpty()

    @Test
    fun pdfMagicIsDetectedIndependentlyOfTheRenderer(): Unit = runBlocking {
        val minimal = File(workDir, "sample.pdf")
        minimal.writeText("%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF\n")
        assertEquals(ReaderFormats.Magic.PDF, ReaderFormats.sniffMagic(minimal))
        assertEquals(BookFormat.PDF, ReaderFormats.detect(minimal, "sample.pdf", null))
        // A PDF renamed to another extension is still a PDF.
        assertEquals(BookFormat.PDF, ReaderFormats.detect(minimal, "sample.dat", null))

        val result = ReaderLibrary.importFile(ctx, minimal)
        if (result.isSuccess) {
            // Only reachable when the runtime has a working PdfRenderer.
            val meta = result.getOrThrow()
            assertEquals(BookFormat.PDF, meta.format)
            assertEquals("sample", meta.title)
            assertFalse(meta.rtl)
            assertTrue(meta.pageCount >= 1)
            assertTrue(File(meta.sourcePath).isFile)
            val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
            try {
                assertEquals(meta.pageCount, doc.pageCount)
                assertEquals(1, doc.chapters.size)
                assertEquals(0, doc.chapters[0].startPage)
                assertEquals(meta.pageCount - 1, doc.chapters[0].endPage)
                try {
                    doc.page(meta.pageCount)
                    org.junit.Assert.fail("out of range page should throw")
                } catch (expected: IndexOutOfBoundsException) {
                    // expected
                }
            } finally {
                doc.close()
            }
            assertTrue(ReaderLibrary.remove(ctx, meta.id))
        } else {
            // Robolectric does not provide a native PdfRenderer: the import must fail cleanly.
            val error = result.exceptionOrNull()
            assertTrue("expected IOException, got $error", error is IOException)
            assertFalse(error!!.message.isNullOrBlank())
            assertTrue(ReaderLibrary.list(ctx).isEmpty())
            assertTrue("failed PDF import must clean its book folder", leftoverBookDirs().isEmpty())
        }
    }

    @Test
    fun corruptOrEmptyPdfFailsCleanly(): Unit = runBlocking {
        val garbage = File(workDir, "broken.pdf")
        garbage.writeText("%PDF-1.4\nthis body is not a real pdf\n%%EOF\n")
        val result = ReaderLibrary.importFile(ctx, garbage)
        assertTrue(result.isFailure)
        val error = result.exceptionOrNull()
        assertTrue(error is IOException)
        assertFalse(error!!.message.isNullOrBlank())
        assertTrue(ReaderLibrary.list(ctx).isEmpty())
        assertTrue(leftoverBookDirs().isEmpty())

        // Bytes that only claim to be a PDF (no %PDF header) are rejected before any parser runs.
        val fake = File(workDir, "fake.pdf").apply { writeText("plain text pretending to be a pdf") }
        val fakeResult = ReaderLibrary.importFile(ctx, fake)
        assertTrue(fakeResult.isFailure)
        assertEquals("Unsupported or invalid book format", fakeResult.exceptionOrNull()?.message)
        assertTrue(ReaderLibrary.list(ctx).isEmpty())
        assertTrue(leftoverBookDirs().isEmpty())
    }

    @Test
    fun pdfDocumentOpenRejectsMissingSourceWithoutTouchingPdfRenderer() {
        val meta = BookMeta(
            id = "pdfmissing",
            title = "Missing",
            format = BookFormat.PDF,
            sourcePath = File(workDir, "nope.pdf").absolutePath,
            pageCount = 3,
        )
        try {
            PdfDocument.open(meta, ctx.cacheDir)
            org.junit.Assert.fail("expected IOException for missing source")
        } catch (e: IOException) {
            assertEquals("PDF file is missing", e.message)
        }
        // Nothing was cached for a document that never opened.
        assertFalse(File(File(ctx.cacheDir, PDF_CACHE_DIR), "pdfmissing").exists())
    }
}
