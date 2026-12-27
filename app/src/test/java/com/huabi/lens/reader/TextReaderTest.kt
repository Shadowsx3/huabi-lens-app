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

/** Plain-text import and paging: BOM handling, page bounds, paragraph preservation, chapters. */
@RunWith(RobolectricTestRunner::class)
class TextReaderTest {

    private lateinit var ctx: Context
    private lateinit var workDir: File

    @Before
    fun setUp() {
        ctx = ReaderTestFixtures.ctx
        workDir = File(ctx.cacheDir, "reader-text-test-" + System.nanoTime()).apply { mkdirs() }
        ReaderTestFixtures.reset(ctx)
    }

    @After
    fun tearDown() {
        ReaderTestFixtures.reset(ctx)
        workDir.deleteRecursively()
    }

    @Test
    fun bomsTextIsPagedAtParagraphBoundariesWithChapters(): Unit = runBlocking {
        val firstParagraph = "First paragraph of the book. ".repeat(60)
        val thirdParagraph = "Third paragraph in the second chapter. ".repeat(60)
        val body = "Chapter 1\n\n$firstParagraph\n\nSecond paragraph with dialogue.\n\n" +
            "Chapter 2\n\n$thirdParagraph\n\nThe end."
        val fd = File(workDir, "My Notes.txt")
        fd.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + body.toByteArray(Charsets.UTF_8))

        val meta = ReaderLibrary.importFile(ctx, fd).getOrThrow()
        assertEquals(BookFormat.TEXT, meta.format)
        assertEquals("My Notes", meta.title)
        assertNull(meta.author)
        assertNull(meta.language)
        assertNull(meta.coverPath)
        assertFalse(meta.rtl)
        assertEquals("My Notes.txt", meta.source)
        assertEquals(2, meta.pageCount)
        assertTrue(File(meta.sourcePath).name == "source.txt")

        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(meta.pageCount, doc.pageCount)
            val page0 = doc.page(0) as BookPage.Text
            assertEquals(0, page0.index)
            assertEquals("Chapter 1", page0.title)
            assertFalse(page0.text.contains("\uFEFF"))
            assertTrue(page0.text.startsWith("Chapter 1\n\nFirst paragraph of the book."))
            assertTrue(page0.text.contains("Second paragraph with dialogue."))
            assertFalse(page0.text.contains("Third paragraph"))
            assertNotNull(page0.html)
            assertTrue(page0.html!!.startsWith("<p>Chapter 1</p><p>First paragraph of the book."))
            assertTrue(page0.html!!.endsWith("</p>"))

            val page1 = doc.page(1) as BookPage.Text
            assertEquals("Chapter 2", page1.title)
            assertTrue(page1.text.startsWith("Chapter 2\n\nThird paragraph in the second chapter."))
            assertTrue(page1.text.endsWith("The end."))

            val all = StringBuilder()
            for (i in 0 until doc.pageCount) {
                val p = doc.page(i) as BookPage.Text
                assertTrue("page $i exceeds cap: ${p.text.length}", p.text.length <= TextPager.PAGE_MAX_CHARS)
                all.append(p.text).append('\n')
            }
            assertTrue(all.contains("First paragraph of the book."))
            assertTrue(all.contains("Second paragraph with dialogue."))
            assertTrue(all.contains("Third paragraph in the second chapter."))
            assertTrue(all.contains("The end."))

            assertEquals(2, doc.chapters.size)
            assertEquals(Chapter(0, "Chapter 1", 0, 0), doc.chapters[0])
            assertEquals(Chapter(1, "Chapter 2", 1, 1), doc.chapters[1])
            assertEquals(listOf("Chapter 1", "Chapter 2"), doc.chapters.map { it.title })

            try {
                doc.page(doc.pageCount)
                fail("out of range page should throw")
            } catch (expected: IndexOutOfBoundsException) {
                // expected
            }
        } finally {
            doc.close()
        }
    }

    @Test
    fun oversizedParagraphSplitsAtSentenceBoundariesWithoutLosingText(): Unit = runBlocking {
        val sentences = (1..400).joinToString(" ") { "Sentence number $it is here." }
        val file = File(workDir, "long.txt").apply { writeText("Chapter One\n\n$sentences") }
        val meta = ReaderLibrary.importFile(ctx, file).getOrThrow()
        assertEquals("long", meta.title)
        assertTrue(meta.pageCount >= 2)

        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            val joined = StringBuilder()
            for (i in 0 until doc.pageCount) {
                val p = doc.page(i) as BookPage.Text
                assertTrue("page $i exceeds cap: ${p.text.length}", p.text.length <= TextPager.PAGE_MAX_CHARS)
                assertTrue(p.text.isNotBlank())
                joined.append(p.text).append('\n')
            }
            val all = joined.toString()
            for (i in 1..400) assertTrue("missing sentence $i", all.contains("Sentence number $i is here."))
            // Chapter heading stays the title of the first page only; later pages belong to the same chapter.
            assertEquals("Chapter One", doc.chapters.single().title)
            assertEquals(0, doc.chapters.single().startPage)
            assertEquals(doc.pageCount - 1, doc.chapters.single().endPage)
            assertEquals("Chapter One", (doc.page(doc.pageCount - 1) as BookPage.Text).title)
        } finally {
            doc.close()
        }
    }

    @Test
    fun utf16BomTextIsDecodedAndProgressPersists(): Unit = runBlocking {
        val text = "第一段落です。\n\nSecond paragraph."
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        val file = File(workDir, "utf16.txt").apply { writeBytes(bytes) }
        val meta = ReaderLibrary.importFile(ctx, file).getOrThrow()
        assertEquals(1, meta.pageCount)

        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            val p = doc.page(0) as BookPage.Text
            assertTrue(p.text.contains("第一段落です。"))
            assertTrue(p.text.contains("Second paragraph."))
            assertFalse(p.text.contains("\uFEFF"))
            assertEquals("utf16", p.title)
        } finally {
            doc.close()
        }

        assertTrue(ReaderLibrary.updateProgress(ctx, meta.id, 0))
        val reopened = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            assertEquals(0, reopened.meta.lastPage)
            assertTrue(reopened.meta.lastReadAt > 0L)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun emptyOrMissingTextFailsImportCleanly(): Unit = runBlocking {
        val empty = File(workDir, "empty.txt").apply { writeText("   \n\n\t\n") }
        val result = ReaderLibrary.importFile(ctx, empty)
        assertTrue(result.isFailure)
        assertEquals("Text file is empty", result.exceptionOrNull()?.message)

        val missing = File(workDir, "missing.txt")
        val missingResult = ReaderLibrary.importFile(ctx, missing)
        assertTrue(missingResult.isFailure)
        assertEquals("File not found", missingResult.exceptionOrNull()?.message)

        assertTrue(ReaderLibrary.list(ctx).isEmpty())
        val dirs = ReaderLibrary.libraryDir(ctx).listFiles()?.filter { !it.name.startsWith(".") }.orEmpty()
        assertTrue(dirs.isEmpty())
    }
}
