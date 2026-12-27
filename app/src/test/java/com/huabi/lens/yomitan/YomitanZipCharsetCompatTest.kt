package com.huabi.lens.yomitan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure-JVM tests for [openYomitanZip]: a zip whose entry names are CP932
 * bytes without the UTF-8 flag (Japanese Windows zip tools) must open on the
 * fallback, while ordinary UTF-8 archives keep the default path and a
 * non-zip file still fails.
 */
class YomitanZipCharsetCompatTest {

    @Test
    fun `CP932 entry names open on the Shift_JIS fallback`() {
        val file = File.createTempFile("cp932-entries", ".zip")
        try {
            val cp932 = Charset.forName("Shift_JIS")
            writeRawStoredZip(
                file,
                listOf(
                    "画像.png".toByteArray(cp932) to byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
                    "index.json".toByteArray(Charsets.UTF_8) to "{}".toByteArray(),
                ),
            )
            openYomitanZip(file).use { zip ->
                assertEquals(
                    listOf("画像.png", "index.json"),
                    zip.uniqueFileEntries().map { it.name },
                )
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun `ordinary UTF-8 archives still open on the default path`() {
        val file = File.createTempFile("utf8-entries", ".zip")
        try {
            ZipOutputStream(file.outputStream()).use { out ->
                out.putNextEntry(ZipEntry("画像.png"))
                out.write(byteArrayOf(1, 2, 3))
                out.closeEntry()
                out.putNextEntry(ZipEntry("index.json"))
                out.write("{}".toByteArray())
                out.closeEntry()
            }
            assertFalse(file.length() == 0L)
            openYomitanZip(file).use { zip ->
                assertEquals(listOf("画像.png", "index.json"), zip.uniqueFileEntries().map { it.name })
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun `a non-zip still fails after the fallback`() {
        val file = File.createTempFile("not-a-zip", ".zip")
        try {
            file.writeText("definitely not a zip archive")
            try {
                openYomitanZip(file).use { fail("expected openYomitanZip to reject a non-zip") }
            } catch (_: Exception) {
                // expected: the original ZipException is rethrown
            }
        } finally {
            file.delete()
        }
    }
}
