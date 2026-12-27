package com.huabi.lens.reader

import android.content.Context
import com.huabi.lens.ui.reader.ReaderSentences
import com.huabi.lens.ui.reader.ReaderTextFormatting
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

/**
 * End-to-end EPUB detection through EpubParser -> EpubDocument -> EpubHtml ->
 * ReaderTextFormatting -> ReaderSentences for vertical Japanese with ruby and
 * for horizontal English, plus an SVG image-wrapper spine page that must become
 * a BookPage.Image while the text page stays text.
 */
@RunWith(RobolectricTestRunner::class)
class EpubDetectionIntegrationTest {

    private lateinit var ctx: Context
    private lateinit var workDir: File

    @Before
    fun setUp() {
        ctx = ReaderTestFixtures.ctx
        workDir = File(ctx.cacheDir, "reader-epub-detect-" + System.nanoTime()).apply { mkdirs() }
        ReaderTestFixtures.reset(ctx)
    }

    @After
    fun tearDown() {
        ReaderTestFixtures.reset(ctx)
        workDir.deleteRecursively()
    }

    private val containerXml = """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>
"""

    private fun opf(title: String, language: String, items: String, spine: String) = """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="uid">urn:uuid:$title</dc:identifier>
    <dc:title>$title</dc:title>
    <dc:language>$language</dc:language>
  </metadata>
  <manifest>$items</manifest>
  <spine>$spine</spine>
</package>
"""

    private fun verticalJapaneseEpub(file: File): File {
        val items = """
    <item id="ch1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
    <item id="ch2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
    <item id="plate" href="images/plate.png" media-type="image/png"/>
"""
        val spine = """
    <itemref idref="ch1"/>
    <itemref idref="ch2"/>
"""
        val ch1 = """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml">
<head><style>body { writing-mode: vertical-rl; }</style></head>
<body>
<h1>第一章 縦書きの本</h1>
<p class="v" style="writing-mode: vertical-rl; text-orientation: upright">「本当？」と彼は聞いた。<ruby>漢<rt>かん</rt></ruby>字を読む。</p>
<p>次の段落です。もう一文。</p>
</body>
</html>
"""
        val ch2 = """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml">
<body>
<div><svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink"><image xlink:href="../images/plate.png" width="4" height="4"/></svg></div>
</body>
</html>
"""
        ReaderTestFixtures.writeZip(
            file,
            listOf(
                "mimetype" to "application/epub+zip".toByteArray(Charsets.UTF_8),
                "META-INF/container.xml" to containerXml.toByteArray(Charsets.UTF_8),
                "OEBPS/content.opf" to opf("縦書きの本", "ja", items, spine).toByteArray(Charsets.UTF_8),
                "OEBPS/text/ch1.xhtml" to ch1.toByteArray(Charsets.UTF_8),
                "OEBPS/text/ch2.xhtml" to ch2.toByteArray(Charsets.UTF_8),
                "OEBPS/images/plate.png" to ReaderTestFixtures.pngBytes(4, 4),
            ),
            stored = setOf("mimetype"),
        )
        return file
    }

    private fun englishEpub(file: File): File {
        val items = """<item id="ch1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>"""
        val spine = """<itemref idref="ch1"/>"""
        val ch1 = """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml">
<body>
<p>Mr. Smith paid 3.14 dollars. "Hello." Next line!</p>
<p>New paragraph here.</p>
</body>
</html>
"""
        ReaderTestFixtures.writeZip(
            file,
            listOf(
                "mimetype" to "application/epub+zip".toByteArray(Charsets.UTF_8),
                "META-INF/container.xml" to containerXml.toByteArray(Charsets.UTF_8),
                "OEBPS/content.opf" to opf("English Sample", "en", items, spine).toByteArray(Charsets.UTF_8),
                "OEBPS/text/ch1.xhtml" to ch1.toByteArray(Charsets.UTF_8),
            ),
            stored = setOf("mimetype"),
        )
        return file
    }

    @Test
    fun verticalJapaneseEpub_textRubySentenceAndImagePagesWorkEndToEnd(): Unit = runBlocking {
        val meta = ReaderLibrary.importFile(ctx, verticalJapaneseEpub(File(workDir, "vertical.epub"))).getOrThrow()
        assertEquals(BookFormat.EPUB, meta.format)
        assertEquals("ja", meta.language)
        assertEquals(2, meta.pageCount)

        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            val textPage = doc.page(0) as BookPage.Text
            assertFalse(textPage.html.isNullOrBlank())
            val html = textPage.html!!
            assertTrue(html.contains("<h1>第一章 縦書きの本</h1>"))
            assertTrue(html.contains("<ruby>漢<rt>かん</rt></ruby>"))
            assertFalse(html.contains("writing-mode"))
            assertFalse(html.contains("class="))
            assertFalse(html.contains("style"))

            assertFalse(textPage.text.contains("かん"))
            assertFalse(textPage.text.contains("漢 字"))
            val paragraphs = ReaderTextFormatting.withoutRepeatedTitle(
                ReaderTextFormatting.paragraphsForText(textPage.text, textPage.html),
                textPage.title,
            )
            assertEquals(
                listOf(
                    "第一章 縦書きの本",
                    "「本当？」と彼は聞いた。漢字を読む。",
                    "次の段落です。もう一文。",
                ),
                paragraphs,
            )
            val sentences = ReaderSentences.splitPage(paragraphs, "ja")
            assertEquals(
                listOf(
                    "第一章 縦書きの本",
                    "「本当？」と彼は聞いた。",
                    "漢字を読む。",
                    "次の段落です。",
                    "もう一文。",
                ),
                sentences.map { it.text },
            )
            for (s in sentences) {
                assertEquals(s.text, paragraphs[s.paragraphIndex].substring(s.start, s.end))
            }

            val imagePage = doc.page(1) as BookPage.Image
            assertEquals(1, imagePage.index)
            assertTrue(imagePage.imagePath.endsWith("epub-0001.png"))
            val imageFile = File(imagePage.imagePath)
            assertTrue(imageFile.isFile)
            assertTrue(imageFile.length() > 0L)
        } finally {
            doc.close()
        }
    }

    @Test
    fun horizontalEnglishEpub_splitsSentencesWithAbbreviationsDecimalsAndQuotes(): Unit = runBlocking {
        val meta = ReaderLibrary.importFile(ctx, englishEpub(File(workDir, "english.epub"))).getOrThrow()
        assertEquals("English Sample", meta.title)
        assertEquals("en", meta.language)
        val doc = ReaderLibrary.open(ctx, meta.id).getOrThrow()
        try {
            val page = doc.page(0) as BookPage.Text
            val paragraphs = ReaderTextFormatting.paragraphsForText(page.text, page.html)
            assertEquals(
                listOf(
                    "Mr. Smith paid 3.14 dollars. \"Hello.\" Next line!",
                    "New paragraph here.",
                ),
                paragraphs,
            )
            val sentences = ReaderSentences.splitPage(paragraphs, "en")
            assertEquals(
                listOf(
                    "Mr. Smith paid 3.14 dollars.",
                    "\"Hello.\"",
                    "Next line!",
                    "New paragraph here.",
                ),
                sentences.map { it.text },
            )
            for (s in sentences) {
                assertEquals(s.text, paragraphs[s.paragraphIndex].substring(s.start, s.end))
            }
        } finally {
            doc.close()
        }
    }
}
