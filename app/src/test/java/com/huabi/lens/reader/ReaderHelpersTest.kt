package com.huabi.lens.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure-JVM coverage of the reader helpers: natural ordering, BOM decoding,
 * zip entry sanitisation, format detection, EPUB href resolution, text
 * paging/chapter rules and the XHTML sanitizer. No Android runtime needed.
 */
class ReaderHelpersTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // ------------------------------------------------------------ natural sort

    @Test
    fun naturalCompareOrdersNumbersNumericallyAndCaseInsensitively() {
        val names = listOf(
            "page10.jpg", "page2.jpg", "Page1.jpg", "page001.jpg",
            "ch1/10.jpg", "ch1/2.jpg", "ch10/1.jpg", "ch2/1.jpg",
        )
        val sorted = names.sortedWith { a, b -> ReaderFormats.naturalCompare(a, b) }
        assertEquals(
            listOf(
                "ch1/2.jpg", "ch1/10.jpg", "ch2/1.jpg", "ch10/1.jpg",
                "Page1.jpg", "page001.jpg", "page2.jpg", "page10.jpg",
            ),
            sorted,
        )
        assertEquals(0, ReaderFormats.naturalCompare("same", "same"))
        assertTrue(ReaderFormats.naturalCompare("2", "10") < 0)
        assertTrue(ReaderFormats.naturalCompare("010", "10") < 0) // raw tie-break keeps order total
        assertTrue(ReaderFormats.naturalCompare("a2", "A10") < 0)
    }

    // ---------------------------------------------------------------- text BOM

    @Test
    fun decodeTextHonoursBomsAndStripsThem() {
        val utf8 = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "こんにちは".toByteArray(Charsets.UTF_8)
        assertEquals("こんにちは", ReaderFormats.decodeText(utf8))
        assertEquals("hello 世界", ReaderFormats.decodeText(
            byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "hello 世界".toByteArray(Charsets.UTF_16LE),
        ))
        assertEquals("hello 世界", ReaderFormats.decodeText(
            byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "hello 世界".toByteArray(Charsets.UTF_16BE),
        ))
        assertEquals("plain", ReaderFormats.decodeText("plain".toByteArray(Charsets.UTF_8)))
        assertEquals("no bom", ReaderFormats.decodeText(("\uFEFFno bom").toByteArray(Charsets.UTF_8)))
    }

    // ------------------------------------------------------------- entry names

    @Test
    fun zipEntryNamesAreSanitisedAgainstTraversal() {
        assertTrue(ReaderFormats.isSafeEntryName("ch1/001.jpg"))
        assertTrue(ReaderFormats.isSafeEntryName("./ch1/001.jpg"))
        assertTrue(ReaderFormats.isSafeEntryName("ch1//001.jpg"))
        assertEquals("ch1/001.jpg", ReaderFormats.normalizeZipName("ch1\\001.jpg"))
        assertEquals("ch1/001.jpg", ReaderFormats.normalizeZipName("./ch1/001.jpg"))

        assertFalse(ReaderFormats.isSafeEntryName("../evil.jpg"))
        assertFalse(ReaderFormats.isSafeEntryName("a/../../evil.jpg"))
        assertFalse(ReaderFormats.isSafeEntryName(".."))
        assertFalse(ReaderFormats.isSafeEntryName("/abs.jpg"))
        assertFalse(ReaderFormats.isSafeEntryName("C:\\evil.jpg"))
        assertFalse(ReaderFormats.isSafeEntryName("C:/evil.jpg"))
        assertFalse(ReaderFormats.isSafeEntryName(""))

        assertTrue(ReaderFormats.isHiddenPath("__MACOSX/._a.jpg"))
        assertTrue(ReaderFormats.isHiddenPath("ch1/.hidden/a.jpg"))
        assertFalse(ReaderFormats.isHiddenPath("ch1/a.jpg"))
    }

    // --------------------------------------------------------- name detection

    @Test
    fun extensionAndTitleHelpers() {
        assertEquals("pdf", ReaderFormats.extensionOf("dir/My Book.PDF"))
        assertEquals("", ReaderFormats.extensionOf("noext"))
        assertEquals("", ReaderFormats.extensionOf(".txt"))
        assertEquals("", ReaderFormats.extensionOf("book."))
        assertEquals("jpg", ReaderFormats.imageExtension("a/b/pic.JPEG"))
        assertEquals("png", ReaderFormats.imageExtension("pic.png"))
        assertNull(ReaderFormats.imageExtension("notes.txt"))
        assertEquals("My Book", ReaderFormats.titleFromName("My Book.epub"))
        assertEquals("vol.1", ReaderFormats.titleFromName("vol.1.cbz"))
        assertEquals("noext", ReaderFormats.titleFromName("noext"))
        assertEquals("material", ReaderFormats.titleFromName("dir/material"))
    }

    @Test
    fun detectUsesMagicFirstThenExtensionThenTextSniff() {
        val pdf = tmp.newFile("magic.bin").apply { writeBytes("%PDF-1.7\nbody".toByteArray(Charsets.UTF_8)) }
        assertEquals(BookFormat.PDF, ReaderFormats.detect(pdf, "magic.bin", null))
        assertEquals(BookFormat.PDF, ReaderFormats.detect(pdf, "misleading.epub", null))

        val png = tmp.newFile("pic.dat").apply { writeBytes(pngHeader()) }
        assertEquals(BookFormat.IMAGES, ReaderFormats.detect(png, "pic.dat", null))

        val text = tmp.newFile("notes.xyz").apply { writeText("plain text body") }
        assertEquals(BookFormat.TEXT, ReaderFormats.detect(text, "notes.xyz", null))

        val fakePdf = tmp.newFile("fake.pdf").apply { writeText("this is really text") }
        assertNull(ReaderFormats.detect(fakePdf, "fake.pdf", null))
        assertEquals(BookFormat.TEXT, ReaderFormats.detect(fakePdf, "fake.pdf", BookFormat.TEXT))

        val emptyCbz = tmp.newFile("empty.cbz")
        writeZip(emptyCbz, listOf("readme.txt" to "x".toByteArray(Charsets.UTF_8)))
        assertEquals(BookFormat.ARCHIVE, ReaderFormats.detect(emptyCbz, "empty.cbz", null))
        assertEquals(BookFormat.ARCHIVE, ReaderFormats.detect(emptyCbz, "empty.cbz", BookFormat.IMAGES))

        val epubZip = tmp.newFile("epub-noext")
        writeZip(epubZip, listOf(
            "mimetype" to "application/epub+zip".toByteArray(Charsets.UTF_8),
            "META-INF/container.xml" to "<container/>".toByteArray(Charsets.UTF_8),
        ))
        assertEquals(BookFormat.EPUB, ReaderFormats.detect(epubZip, "epub-noext", null))
        assertEquals(BookFormat.EPUB, ReaderFormats.detect(epubZip, "renamed.zip", null))

        val pngAsArchive = tmp.newFile("cover.png").apply { writeBytes(pngHeader()) }
        assertEquals(BookFormat.IMAGES, ReaderFormats.detect(pngAsArchive, "cover.png", BookFormat.ARCHIVE))
        // Real content wins over a mismatched container hint.
        assertEquals(BookFormat.IMAGES, ReaderFormats.detect(pngAsArchive, "cover.png", BookFormat.EPUB))
    }

    private fun writeZip(file: File, entries: List<Pair<String, ByteArray>>) {
        ZipOutputStream(file.outputStream()).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
    }

    private fun pngHeader(): ByteArray = byteArrayOf(
        0x89.toByte(), 0x50.toByte(), 0x4E.toByte(), 0x47.toByte(), 0x0D.toByte(), 0x0A.toByte(),
        0x1A.toByte(), 0x0A.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0x0D.toByte(),
    )

    // ------------------------------------------------------------ EPUB paths

    @Test
    fun epubHrefResolutionNeverEscapesTheArchiveRoot() {
        assertEquals("OEBPS/images/pic.png", EpubPaths.resolve("OEBPS/text", "../images/pic.png"))
        assertEquals("OEBPS/images/pic.png", EpubPaths.resolve("OEBPS/text", "../images/pic.png#frag"))
        assertEquals("OEBPS/text/pic one.png", EpubPaths.resolve("OEBPS/text", "pic%20one.png"))
        assertEquals("OEBPS/a.png", EpubPaths.resolve("OEBPS/text", "/OEBPS/a.png"))
        assertEquals("a.png", EpubPaths.resolve("", "./a.png"))
        assertNull(EpubPaths.resolve("OEBPS/text", "../../../etc/passwd"))
        assertNull(EpubPaths.resolve("OEBPS/text", "http://example.com/x.png"))
        assertNull(EpubPaths.resolve("OEBPS/text", "data:image/png;base64,AAAA"))
        assertNull(EpubPaths.resolve("OEBPS/text", "#only-a-fragment"))
        assertNull(EpubPaths.resolve("", ".."))
    }

    // ------------------------------------------------------------ text paging

    @Test
    fun headingDetectionRecognisesCommonChapterForms() {
        assertEquals("Chapter 7: The Return", TextPager.headingTitle("Chapter 7: The Return"))
        assertEquals("Part II", TextPager.headingTitle("Part II"))
        assertEquals("第3章 はじまり", TextPager.headingTitle("第3章 はじまり"))
        assertEquals("PROLOGUE", TextPager.headingTitle("PROLOGUE"))
        assertEquals("My Markdown Heading", TextPager.headingTitle("## My Markdown Heading ##"))
        assertNull(TextPager.headingTitle("Just a normal sentence."))
        assertNull(TextPager.headingTitle("Chapter 1\nwith a second line"))
        assertNull(TextPager.headingTitle(""))
    }

    @Test
    fun paginateKeepsPagesWithinCapAndSplitsChaptersAtHeadings() {
        val before = "Preface text that appears before any heading."
        val a = "A".repeat(3200)
        val b = "B".repeat(3200)
        val paged = TextPager.paginate("$before\n\nChapter 1\n\n$a\n\n$b\n\nChapter 2\n\nShort ending.", "Fallback")
        assertEquals(4, paged.pages.size)
        assertEquals(before, paged.pages[0])
        assertEquals("Chapter 1\n\n$a", paged.pages[1])
        assertEquals(b, paged.pages[2])
        assertEquals("Chapter 2\n\nShort ending.", paged.pages[3])

        assertEquals(
            listOf(
                Chapter(0, "Fallback", 0, 0),
                Chapter(1, "Chapter 1", 1, 2),
                Chapter(2, "Chapter 2", 3, 3),
            ),
            paged.chapters,
        )
        assertEquals(listOf("Fallback", "Chapter 1", "Chapter 1", "Chapter 2"), paged.titles)
        for (page in paged.pages) assertTrue(page.length <= TextPager.PAGE_MAX_CHARS)

        // No headings: a single chapter covering everything.
        val plain = TextPager.paginate("First paragraph.\n\nSecond paragraph.", "Plain Book")
        assertEquals(1, plain.pages.size)
        assertEquals("First paragraph.\n\nSecond paragraph.", plain.pages[0])
        assertEquals(listOf(Chapter(0, "Plain Book", 0, 0)), plain.chapters)
        assertEquals(listOf("Plain Book"), plain.titles)

        // Empty input still yields one (empty) page so documents never have zero pages.
        val empty = TextPager.paginate("   \n\n  ", "Empty")
        assertEquals(1, empty.pages.size)
        assertEquals("", empty.pages[0])
        assertEquals(1, empty.chapters.size)
    }

    @Test
    fun paginateSplitsOversizedParagraphsAtSentenceBoundaries() {
        val sentence = "これは長い段落の文です。"
        val long = sentence.repeat(800) // 10400 chars, no spaces
        val paged = TextPager.paginate(long, "Long")
        assertTrue(paged.pages.size >= 2)
        val joined = paged.pages.joinToString("")
        assertEquals(long, joined)
        for (page in paged.pages) {
            assertTrue(page.length <= TextPager.PAGE_MAX_CHARS)
            assertTrue(page.endsWith("。"))
        }
    }

    // -------------------------------------------------------- HTML sanitizer

    @Test
    fun sanitizerKeepsSafeMarkupAndDropsActiveContent() {
        val raw = """
            <html><head><title>T</title><style>p{color:red}</style></head><body>
            <p class="x" style="color:red" onclick="hack()">Hello <strong>bold</strong> &amp; <em>italic</em>.</p>
            <script>var a = 1 < 2;</script>
            <iframe src="http://evil.example"></iframe>
            <p><a href="javascript:alert(1)">link text</a></p>
            <img src="https://evil.example/x.png" alt="remote"/>
            <img src="local.png" alt="local" onerror="hack()"/>
            <ul><li>one</li><li>two</li></ul>
            <ruby>漢<rt>かん</rt></ruby>
            </body></html>
        """.trimIndent()
        val cleaned = EpubHtml.clean(raw) { src ->
            if (src == "local.png") "data:image/png;base64,AAAA" else null
        }
        assertEquals("Hello bold & italic.\n\nlink text\n\none\n\ntwo\n\n漢", cleaned.text)

        assertTrue(cleaned.html.contains("<p>Hello <strong>bold</strong> &amp; <em>italic</em>.</p>"))
        assertTrue(cleaned.html.contains("<img src=\"data:image/png;base64,AAAA\" alt=\"local\"/>"))
        assertTrue(cleaned.html.contains("<ul><li>one</li><li>two</li></ul>"))
        assertTrue(cleaned.html.contains("<ruby>漢<rt>かん</rt></ruby>"))
        assertFalse(cleaned.html.contains("class="))
        assertFalse(cleaned.html.contains("style"))
        assertFalse(cleaned.html.contains("onclick"))
        assertFalse(cleaned.html.contains("onerror"))
        assertFalse(cleaned.html.contains("hack"))
        assertFalse(cleaned.html.contains("script"))
        assertFalse(cleaned.html.contains("iframe"))
        assertFalse(cleaned.html.contains("javascript"))
        assertFalse(cleaned.html.contains("evil.example"))
        assertFalse(cleaned.html.contains("color:red"))
        assertFalse(cleaned.html.contains("<a "))
    }

    @Test
    fun sanitizerAcceptsOnlySafeDataImagesAndBalancesTags() {
        val raw = "<body><div><p>Unclosed <b>bold <i>italic</p>" +
            "<img src=\"data:image/png;base64,AAAA\"/>" +
            "<img src=\"data:text/html;base64,AAAA\"/>" +
            "<img src=\"x.png\" onload=\"x\"/></div>"
        val cleaned = EpubHtml.clean(raw) { src ->
            when (src) {
                "data:text/html;base64,AAAA" -> "javascript:alert(1)"
                "x.png" -> "data:image/jpeg;base64,BBBB\"; onload=\"x"
                else -> src
            }
        }
        assertTrue(cleaned.html.contains("<img src=\"data:image/png;base64,AAAA\"/>"))
        assertFalse(cleaned.html.contains("text/html"))
        assertFalse(cleaned.html.contains("javascript"))
        assertFalse(cleaned.html.contains("onload"))
        // Auto-closed elements keep the output balanced.
        assertEquals(countOf(cleaned.html, "<div>"), countOf(cleaned.html, "</div>"))
        assertEquals(countOf(cleaned.html, "<p>"), countOf(cleaned.html, "</p>"))
        assertEquals(countOf(cleaned.html, "<b>"), countOf(cleaned.html, "</b>"))
        assertEquals(countOf(cleaned.html, "<i>"), countOf(cleaned.html, "</i>"))
        assertTrue(cleaned.text.contains("Unclosed bold italic"))
    }

    @Test
    fun entityDecodingAndAttributeParsing() {
        assertEquals("a & b < c > d \"e\" 'f'", decodeHtmlEntities("a &amp; b &lt; c &gt; d &quot;e&quot; &#39;f&#39;"))
        assertEquals("A\u00A0B", decodeHtmlEntities("A&nbsp;B"))
        assertEquals("日本", decodeHtmlEntities("&#26085;&#x672c;"))
        assertEquals("&unknown; &broken", decodeHtmlEntities("&unknown; &broken"))
        val attrs = parseHtmlAttributes(" id=\"x\" href='a&amp;b' data-flag disabled data-x = unquoted ")
        assertEquals("x", attrs["id"])
        assertEquals("a&b", attrs["href"])
        assertEquals("", attrs["data-flag"])
        assertEquals("", attrs["disabled"])
        assertEquals("unquoted", attrs["data-x"])
    }

    // ------------------------------------------------------- image chapters

    @Test
    fun imageChaptersGroupByTopLevelFolder() {
        val flat = buildImageChapters(listOf("001.jpg", "002.jpg"), "Flat Book")
        assertEquals(listOf(Chapter(0, "Flat Book", 0, 1)), flat)

        val grouped = buildImageChapters(listOf("ch1/1.jpg", "ch1/2.jpg", "ch2/1.jpg", "extra.jpg"), "Book")
        assertEquals(
            listOf(
                Chapter(0, "ch1", 0, 1),
                Chapter(1, "ch2", 2, 2),
                Chapter(2, "Book", 3, 3),
            ),
            grouped,
        )
        assertNotNull(flat[0].title)
    }

    private fun countOf(haystack: String, needle: String): Int {
        var count = 0
        var from = 0
        while (true) {
            val idx = haystack.indexOf(needle, from)
            if (idx < 0) break
            count++
            from = idx + needle.length
        }
        return count
    }
}
