package com.huabi.lens.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.Charset

/**
 * Text decoding regressions for TXT books: BOM/UTF-8/UTF-16 behavior is
 * preserved, while BOM-less legacy Japanese and Chinese files no longer import
 * as silent UTF-8 mojibake. Both the in-memory [ReaderFormats.decodeText] and
 * the streaming [ReaderFormats.readTextFile] path are checked.
 */
class ReaderFormatsEncodingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun charsetOrNull(name: String): Charset? =
        try {
            Charset.forName(name)
        } catch (e: Exception) {
            null
        }

    private fun encode(name: String, text: String): ByteArray {
        val cs = charsetOrNull(name)
        assumeTrue("$name charset unavailable", cs != null)
        return text.toByteArray(cs!!)
    }

    private fun writeTemp(name: String, bytes: ByteArray): File =
        tmp.newFile(name).apply { writeBytes(bytes) }

    private fun assertBothPathsDecode(bytes: ByteArray, expected: String, fileName: String) {
        assertEquals(expected, ReaderFormats.decodeText(bytes))
        val file = writeTemp(fileName, bytes)
        assertEquals(expected, ReaderFormats.readTextFile(file, ReaderFormats.MAX_TEXT_BYTES))
    }

    @Test
    fun utf8AndUtf16Boms_andPlainUtf8AreUnchanged() {
        val text = "今日は晴れです。我們學習中文。"
        assertEquals(text, ReaderFormats.decodeText(text.toByteArray(Charsets.UTF_8)))
        assertEquals(text, ReaderFormats.readTextFile(writeTemp("utf8.txt", text.toByteArray(Charsets.UTF_8)), ReaderFormats.MAX_TEXT_BYTES))

        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8)
        assertBothPathsDecode(utf8Bom, text, "utf8bom.txt")

        val utf16Le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        assertBothPathsDecode(utf16Le, text, "utf16le.txt")

        val utf16Be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + text.toByteArray(Charsets.UTF_16BE)
        assertBothPathsDecode(utf16Be, text, "utf16be.txt")

        assertEquals("", ReaderFormats.decodeText(ByteArray(0)))
        assertEquals("plain ASCII", ReaderFormats.decodeText("plain ASCII".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun shiftJisJapaneseTxtDecodesWithoutMojibake() {
        val text = "今日は晴れです。明日は雨でしょう。"
        val bytes = encode("Shift_JIS", text)
        assertBothPathsDecode(bytes, text, "shift_jis.txt")
    }

    @Test
    fun cp932WindowsJapaneseExtensionsDecode() {
        val text = "①テスト：日本語の文章です。"
        val bytes = encode("windows-31j", text)
        assertBothPathsDecode(bytes, text, "cp932.txt")
    }

    @Test
    fun gb18030GbkSimplifiedChineseTxtDecodes() {
        val text = "我们学习中文。这个问题没有问题。"
        val bytes = encode("GB18030", text)
        assertBothPathsDecode(bytes, text, "gb18030.txt")
    }

    @Test
    fun big5TraditionalChineseTxtDecodes() {
        val text = "我們學習中文。這個問題沒有問題。"
        val bytes = encode("Big5", text)
        assertBothPathsDecode(bytes, text, "big5.txt")
    }

    @Test
    fun malformedBytesFallBackToUtf8ReplacementWithoutThrowing() {
        val bytes = byteArrayOf(0x80.toByte(), 0xFF.toByte(), 0x41, 0x80.toByte(), 0xFE.toByte())
        val decoded = ReaderFormats.decodeText(bytes)
        assertTrue(decoded.isNotEmpty())
        assertTrue(decoded.contains('\uFFFD'))
        val file = writeTemp("malformed.txt", bytes)
        val streamed = ReaderFormats.readTextFile(file, ReaderFormats.MAX_TEXT_BYTES)
        assertEquals(decoded, streamed)

        // Pure invalid bytes remain safe too (no exception, no crash).
        val allInvalid = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        val fallback = ReaderFormats.decodeText(allInvalid)
        assertFalse(fallback.isEmpty())
        assertEquals(fallback, ReaderFormats.readTextFile(writeTemp("invalid.txt", allInvalid), ReaderFormats.MAX_TEXT_BYTES))
    }

    @Test
    fun legacyBytesBeyondSampleBoundaryStillStreamDecode() {
        // File longer than the bounded detection sample: the head is ASCII and
        // valid UTF-8, and the multibyte Japanese tail sits past the sample.
        val head = "ASCII header\n".repeat(25_000)
        val tail = "最後の段落です。"
        val bytes = head.toByteArray(Charsets.UTF_8) + tail.toByteArray(Charsets.UTF_8)
        val file = writeTemp("long-utf8.txt", bytes)
        val decoded = ReaderFormats.readTextFile(file, ReaderFormats.MAX_TEXT_BYTES)
        assertTrue(decoded.startsWith("ASCII header\nASCII header"))
        assertTrue(decoded.endsWith(tail))
    }
}
