package com.huabi.lens.chinese

import com.huabi.lens.reader.EpubHtml
import com.huabi.lens.reader.EpubParser
import com.huabi.lens.reader.ReaderFormats
import com.huabi.lens.reader.TextPager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.Charset

/**
 * Chinese import/format coverage: legacy encodings (GBK/GB18030, Big5,
 * Big5-HKSCS), UTF-16 BOMs, plain-text language guessing, Chinese chapter
 * headings, CJK-aware line splitting and EPUB ruby/whitespace cleaning.
 */
class ChineseReaderFormatsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun charsetOrNull(name: String): Charset? =
        try {
            Charset.forName(name)
        } catch (_: Exception) {
            null
        }

    private fun assertBothPathsDecode(bytes: ByteArray, expected: String, fileName: String) {
        assertEquals(expected, ReaderFormats.decodeText(bytes))
        val file = tmp.newFile(fileName).apply { writeBytes(bytes) }
        assertEquals(expected, ReaderFormats.readTextFile(file, ReaderFormats.MAX_TEXT_BYTES))
    }

    private fun assertLegacyRoundTrip(charsetName: String, text: String, fileName: String) {
        val cs = charsetOrNull(charsetName)
        assumeTrue("$charsetName charset unavailable", cs != null)
        val bytes = text.toByteArray(cs!!)
        // Skip only when this JDK cannot round-trip a particular character.
        assumeTrue("$charsetName cannot encode fixture", String(bytes, cs) == text)
        assertBothPathsDecode(bytes, text, fileName)
    }

    @Test
    fun gbkAndGb18030SimplifiedChineseTxtDecode() {
        val text = "我们学习中文。这个问题没有问题。请打开图书馆的门。"
        assertLegacyRoundTrip("GB18030", text, "gb18030.txt")
        assertLegacyRoundTrip("GBK", text, "gbk.txt")
    }

    @Test
    fun big5AndBig5HkscsTraditionalChineseTxtDecode() {
        val traditional = "我們學習中文。這個問題沒有問題。請打開圖書館的門。"
        assertLegacyRoundTrip("Big5", traditional, "big5.txt")
        // Hong Kong Traditional characters outside plain Big5 (嘅/哋/咗/嘢).
        val hongKong = "我哋去咗茶餐廳，食咗好多嘢。佢哋嘅嘢好好食。"
        assertLegacyRoundTrip("Big5-HKSCS", hongKong, "big5-hkscs.txt")
    }

    @Test
    fun utf16BomTraditionalChineseDecodesOnBothPaths() {
        val text = "繁體中文與简体中文測試。我們學習中文。"
        val le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        val be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + text.toByteArray(Charsets.UTF_16BE)
        assertBothPathsDecode(le, text, "zh-utf16le.txt")
        assertBothPathsDecode(be, text, "zh-utf16be.txt")
    }

    @Test
    fun decodeUtf8HonoursUtf16BomForMarkupDocuments() {
        val text = "<p>繁體中文</p>"
        assertEquals(text, ReaderFormats.decodeUtf8(text.toByteArray(Charsets.UTF_8)))
        assertEquals(
            text,
            ReaderFormats.decodeUtf8(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)),
        )
        assertEquals(
            text,
            ReaderFormats.decodeUtf8(byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + text.toByteArray(Charsets.UTF_16BE)),
        )
    }

    @Test
    fun guessChineseLanguageDistinguishesScriptsAndMixedKana() {
        assertNull(ReaderFormats.guessChineseLanguage("Chapter 1\n\nThis is English prose."))
        assertNull(ReaderFormats.guessChineseLanguage("今日は晴れです。明日は雨でしょう。"))
        assertNull(ReaderFormats.guessChineseLanguage("短い"))
        assertEquals(
            "zh-CN",
            ReaderFormats.guessChineseLanguage("我们学习中文。这个问题没有问题。请打开图书馆的门。"),
        )
        assertEquals(
            "zh-Hant",
            ReaderFormats.guessChineseLanguage("我們學習中文。這個問題沒有問題。請打開圖書館的門。"),
        )
        // A few quoted kana words in Chinese text still default to Chinese.
        assertEquals(
            "zh-CN",
            ReaderFormats.guessChineseLanguage(
                "我们学习中文。这个问题没有问题。请打开图书馆的门。我们去唱「カラオケ」吧。",
            ),
        )
        // Traditional text mentioning 公里/里面 stays Traditional.
        assertEquals(
            "zh-Hant",
            ReaderFormats.guessChineseLanguage(
                "這個公園離圖書館只有三公里，裡面還有一個很大的湖，孩子們都喜歡去那裡玩。",
            ),
        )
    }

    @Test
    fun chineseChapterHeadingsAreRecognizedForBothScripts() {
        val raw = "第一章 開始\n\n" + "這是一段文字。".repeat(20) +
            "\n\n第一話 結束\n\n第一集 尾聲\n\n尾聲。"
        val paged = TextPager.paginate(raw, "book")
        assertEquals(listOf("第一章 開始", "第一話 結束", "第一集 尾聲"), paged.chapters.map { it.title })

        val simplified = TextPager.paginate("第一章 开始\n\n" + "这是一段文字。".repeat(20) + "\n\n第二回 继续\n\n结束。", "book")
        assertEquals(listOf("第一章 开始", "第二回 继续"), simplified.chapters.map { it.title })
    }

    @Test
    fun longChineseLineSplitsAtSentenceEndsAndKeepsClosingQuotes() {
        val line = "這是一句測試文字。」".repeat(700)
        val paged = TextPager.paginate(line, "zh")
        val pages = paged.pages
        assertTrue(pages.size >= 2)
        assertTrue(pages.all { it.length <= TextPager.PAGE_MAX_CHARS })
        assertTrue(pages.all { it.endsWith("。」") })
        assertTrue(pages.none { it.startsWith("」") })
        assertEquals(line, pages.joinToString(""))
    }

    @Test
    fun longChineseLineNeverSplitsASurrogatePair() {
        val line = "中".repeat(5999) + "\uD842\uDFB7" + "文".repeat(10)
        assertEquals(6011, line.length)
        val paged = TextPager.paginate(line, "zh")
        val pages = paged.pages
        assertTrue(pages.size >= 2)
        assertEquals(line, pages.joinToString(""))
        assertFalse(pages.any { page -> hasLoneSurrogate(page) })
    }

    private fun hasLoneSurrogate(text: String): Boolean {
        for (i in text.indices) {
            val ch = text[i]
            if (ch.isHighSurrogate()) {
                if (i + 1 >= text.length || !text[i + 1].isLowSurrogate()) return true
            } else if (ch.isLowSurrogate()) {
                if (i == 0 || !text[i - 1].isHighSurrogate()) return true
            }
        }
        return false
    }

    @Test
    fun epubPrettyPrintedInlineMarkupDoesNotInjectSpacesBetweenChinese() {
        val raw = """
            <html xmlns="http://www.w3.org/1999/xhtml"><body>
            <p>我們<ruby>學習<rt>xué xí</rt></ruby>
            <span>中文</span>，<span>真的</span>
            <br/>很好。</p>
            <p><span>中文</span>
            English</p>
            </body></html>
        """.trimIndent()
        val cleaned = EpubHtml.clean(raw) { null }
        assertEquals("我們學習中文，真的\n很好。\n\n中文 English", cleaned.text)
        assertFalse(cleaned.text.contains("xu"))
        assertTrue(cleaned.html.contains("<rt>xué xí</rt>"))
    }

    @Test
    fun epubStripMarkupDropsRubyPinyinAndCjkTagSpaces() {
        assertEquals("第一章 開始", EpubParser.stripMarkup("<ruby>第一<rt>dì yī</rt></ruby>章 <span>開始</span>"))
        assertEquals("第一章", EpubParser.stripMarkup("<ruby>第一章<rt>dì yī zhāng</rt></ruby>"))
        assertEquals("Chapter 1 開始", EpubParser.stripMarkup("<span>Chapter</span> <span>1</span> <span>開始</span>"))
        assertEquals("第一節 基礎", EpubParser.stripMarkup("第一節&nbsp;基礎"))
    }
}
