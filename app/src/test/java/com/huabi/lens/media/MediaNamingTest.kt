package com.huabi.lens.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.TimeZone

/**
 * Pure JVM tests for [MediaNaming]: filename sanitizing, timestamped
 * default names, extension repair, MIME/extension mapping, magic-byte
 * sniffing and safe Download sub-folders. No Android or MediaStore needed.
 */
class MediaNamingTest {

    private val utc = TimeZone.getTimeZone("UTC")

    // ── sanitizeMediaName ────────────────────────────────────────────────

    @Test fun `sanitize strips path separators and reserved characters`() {
        assertEquals("a-b-c", MediaNaming.sanitizeMediaName("a/b\\c"))
        assertEquals("a-b-c-d-e-f-g-h-i-j", MediaNaming.sanitizeMediaName("a/b\\c:d*e?f\"g<h>i|j"))
        // No traversal: separators become '-', leading dots are trimmed.
        val traversal = MediaNaming.sanitizeMediaName("../../etc/passwd")
        assertTrue(!traversal.contains('/'))
        assertTrue(!traversal.contains('\\'))
        assertTrue(!traversal.startsWith("."))
        assertEquals("etc-passwd", traversal)
    }

    @Test fun `sanitize replaces control characters and collapses whitespace`() {
        assertEquals("a-b-c", MediaNaming.sanitizeMediaName("a\u0000b\tc"))
        assertEquals("a b c", MediaNaming.sanitizeMediaName("  a   b c  "))
        assertEquals("a-b-c", MediaNaming.sanitizeMediaName("a:b?c"))
        assertEquals("a.b", MediaNaming.sanitizeMediaName("a...b"))
    }

    @Test fun `sanitize preserves unicode words and caps long names`() {
        assertEquals("日本語 の 音声", MediaNaming.sanitizeMediaName("日本語 の 音声"))
        assertEquals("เสียงไทย", MediaNaming.sanitizeMediaName("เสียงไทย"))
        val long = MediaNaming.sanitizeMediaName("a".repeat(200))
        assertEquals(MediaNaming.MAX_BASE_NAME_LENGTH, long.length)
        val dotted = MediaNaming.sanitizeMediaName(". . .")
        assertEquals(MediaNaming.DEFAULT_BASE_NAME, dotted)
    }

    @Test fun `sanitize falls back for empty or dot-only names`() {
        assertEquals("huabi-media", MediaNaming.sanitizeMediaName(""))
        assertEquals("huabi-media", MediaNaming.sanitizeMediaName("   "))
        assertEquals("huabi-media", MediaNaming.sanitizeMediaName("..."))
        assertEquals("huabi-media", MediaNaming.sanitizeMediaName(".."))
        assertEquals("custom", MediaNaming.sanitizeMediaName("///", fallback = "custom"))
    }

    // ── mediaDisplayName ─────────────────────────────────────────────────

    @Test fun `display name carries prefix, UTC timestamp and normalized extension`() {
        assertEquals(
            "huabi-image-19700101-000000.png",
            MediaNaming.mediaDisplayName("huabi-image", ".PNG", 0L, utc),
        )
        assertEquals(
            "my-capture-20231114-221320.jpg",
            MediaNaming.mediaDisplayName("my capture", "JPG", 1_700_000_000_000L, utc),
        )
        assertEquals(
            "a-b-19700101-000000.wav",
            MediaNaming.mediaDisplayName("a/b", "wav", 0L, utc),
        )
        assertEquals(
            "huabi-media-19700101-000000.mp3",
            MediaNaming.mediaDisplayName("   ", "mp3", 0L, utc),
        )
    }

    @Test fun `display name never contains a path separator`() {
        val name = MediaNaming.mediaDisplayName("../evil/name", "..wav", 0L, utc)
        assertTrue(!name.contains('/'))
        assertTrue(!name.contains(".."))
        assertEquals("evil-name-19700101-000000.wav", name)
    }

    // ── withMediaExtension ───────────────────────────────────────────────

    @Test fun `withMediaExtension appends, keeps or replaces the trailing extension`() {
        assertEquals("photo.jpg", MediaNaming.withMediaExtension("photo.png", "jpg"))
        assertEquals("photo.JPG", MediaNaming.withMediaExtension("photo.JPG", "jpg"))
        assertEquals("notes.v2.txt", MediaNaming.withMediaExtension("notes.v2", "txt"))
        assertEquals("my file.wav", MediaNaming.withMediaExtension("my file", "wav"))
        assertEquals("a-b.png", MediaNaming.withMediaExtension("a/b.png", "png"))
        assertEquals("huabi-media.png", MediaNaming.withMediaExtension("..", "png"))
    }

    // ── MIME and extension mappings ──────────────────────────────────────

    @Test fun `image MIME and extension mapping covers jpg png webp`() {
        assertEquals("image/jpeg", MediaNaming.normalizeImageMime("image/jpg"))
        assertEquals("image/jpeg", MediaNaming.normalizeImageMime("IMAGE/JPEG; charset=binary"))
        assertEquals("image/png", MediaNaming.normalizeImageMime("image/png"))
        assertEquals("image/webp", MediaNaming.normalizeImageMime("image/webp"))
        assertNull(MediaNaming.normalizeImageMime("image/gif"))
        assertNull(MediaNaming.normalizeImageMime(null))

        assertEquals("jpg", MediaNaming.extensionForMime("image/jpeg"))
        assertEquals("png", MediaNaming.extensionForMime("image/png"))
        assertEquals("webp", MediaNaming.extensionForMime("image/webp"))
        assertEquals("image/jpeg", MediaNaming.imageMimeForFileName("CAPTURE.JPG"))
        assertEquals("image/png", MediaNaming.imageMimeForFileName("screen.png"))
        assertEquals("image/webp", MediaNaming.imageMimeForFileName("anim.webp"))
        assertNull(MediaNaming.imageMimeForFileName("noextension"))
        assertNull(MediaNaming.imageMimeForFileName("file.gif"))
    }

    @Test fun `audio MIME and extension mapping covers wav mp3 ogg m4a`() {
        assertEquals("audio/wav", MediaNaming.normalizeAudioMime("audio/x-wav"))
        assertEquals("audio/mpeg", MediaNaming.normalizeAudioMime("audio/MP3"))
        assertEquals("audio/ogg", MediaNaming.normalizeAudioMime("application/ogg"))
        assertEquals("audio/mp4", MediaNaming.normalizeAudioMime("audio/x-m4a"))
        assertNull(MediaNaming.normalizeAudioMime("audio/unknown"))

        assertEquals("wav", MediaNaming.extensionForMime("audio/x-wav"))
        assertEquals("mp3", MediaNaming.extensionForMime("audio/mpeg"))
        assertEquals("ogg", MediaNaming.extensionForMime("audio/ogg"))
        assertEquals("m4a", MediaNaming.extensionForMime("audio/mp4"))
        assertEquals("m4a", MediaNaming.extensionForMime("audio/m4a"))

        assertEquals("audio/wav", MediaNaming.audioMimeForFileName("voice.WAV"))
        assertEquals("audio/mpeg", MediaNaming.audioMimeForFileName("voice.mp3"))
        assertEquals("audio/ogg", MediaNaming.audioMimeForFileName("voice.ogg"))
        assertEquals("audio/mp4", MediaNaming.audioMimeForFileName("voice.m4a"))
        assertNull(MediaNaming.audioMimeForFileName("voice.xyz"))
    }

    @Test fun `document MIME and extension mapping`() {
        assertEquals("txt", MediaNaming.extensionForMime("text/plain"))
        assertEquals("tsv", MediaNaming.extensionForMime("text/tab-separated-values"))
        assertEquals("json", MediaNaming.extensionForMime("application/json"))
        assertEquals("csv", MediaNaming.extensionForMime("text/csv"))
        assertEquals("bin", MediaNaming.extensionForMime("application/octet-stream"))
        assertEquals("bin", MediaNaming.extensionForMime(null))
        assertEquals("application/octet-stream", MediaNaming.normalizeDocumentMime(null))
        assertEquals("application/json", MediaNaming.normalizeDocumentMime("application/x-json"))
        assertEquals("text/tab-separated-values", MediaNaming.normalizeDocumentMime("text/tsv"))
        assertEquals("text/plain", MediaNaming.mimeForExtension(".TXT"))
        assertEquals("application/json", MediaNaming.mimeForExtension("json"))
        assertNull(MediaNaming.mimeForExtension("unknown"))
    }

    // ── magic-byte sniffing ──────────────────────────────────────────────

    @Test fun `image sniffing recognises jpeg png and webp`() {
        assertEquals("image/jpeg", MediaNaming.sniffImageMime(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals(
            "image/png",
            MediaNaming.sniffImageMime(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)),
        )
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.US_ASCII)
        assertEquals("image/webp", MediaNaming.sniffImageMime(webp))
        assertNull(MediaNaming.sniffImageMime("not an image".toByteArray()))
        assertNull(MediaNaming.sniffImageMime(byteArrayOf()))
    }

    @Test fun `audio sniffing recognises wav ogg mp3 m4a aac and flac`() {
        val wav = "RIFF\u0000\u0000\u0000\u0000WAVEfmt ".toByteArray(Charsets.US_ASCII)
        assertEquals("audio/wav", MediaNaming.sniffAudioMime(wav))
        assertEquals("audio/ogg", MediaNaming.sniffAudioMime("OggS\u0000\u0002".toByteArray(Charsets.US_ASCII)))
        assertEquals("audio/mpeg", MediaNaming.sniffAudioMime("ID3\u0004".toByteArray(Charsets.US_ASCII)))
        val m4a = "\u0000\u0000\u0000\u0018ftypM4A ".toByteArray(Charsets.ISO_8859_1)
        assertEquals("audio/mp4", MediaNaming.sniffAudioMime(m4a))
        // MPEG frame sync 0xFF 0xFB (layer III, no CRC).
        assertEquals("audio/mpeg", MediaNaming.sniffAudioMime(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte())))
        // ADTS AAC sync 0xFF 0xF1.
        assertEquals("audio/aac", MediaNaming.sniffAudioMime(byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x50.toByte())))
        assertEquals("audio/flac", MediaNaming.sniffAudioMime("fLaC\u0000\u0000".toByteArray(Charsets.US_ASCII)))
        assertNull(MediaNaming.sniffAudioMime(byteArrayOf(1, 2, 3)))
        assertEquals("image/png", MediaNaming.sniffMime(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
    }

    @Test fun `file MIME prefers magic bytes and falls back to the extension`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "huabi-media-naming-test-${System.nanoTime()}")
        dir.mkdirs()
        try {
            val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2)
            val disguised = File(dir, "capture.bin").apply { writeBytes(pngBytes) }
            assertEquals("image/png", MediaNaming.imageMimeForFile(disguised))

            val noMagic = File(dir, "voice.m4a").apply { writeText("not really audio") }
            assertEquals("audio/mp4", MediaNaming.audioMimeForFile(noMagic))

            val mp3 = File(dir, "blob.dat").apply {
                writeBytes(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte()))
            }
            assertEquals("audio/mpeg", MediaNaming.audioMimeForFile(mp3))

            val missing = File(dir, "missing.jpg")
            assertEquals("image/jpeg", MediaNaming.imageMimeForFile(missing))
        } finally {
            dir.deleteRecursively()
        }
    }

    // ── relative sub-folders ─────────────────────────────────────────────

    @Test fun `sanitizeRelativeSubdir keeps at most four safe segments`() {
        assertEquals("", MediaNaming.sanitizeRelativeSubdir(""))
        assertEquals("", MediaNaming.sanitizeRelativeSubdir("../../.."))
        assertEquals("etc/passwd", MediaNaming.sanitizeRelativeSubdir("../../etc/passwd"))
        assertEquals("a/b/c", MediaNaming.sanitizeRelativeSubdir("a\\b/c"))
        assertEquals("a/b/c/d", MediaNaming.sanitizeRelativeSubdir("a/b/c/d/e/f"))
        assertEquals("My Notes", MediaNaming.sanitizeRelativeSubdir("My Notes"))
        val weird = MediaNaming.sanitizeRelativeSubdir("/x/../y:z/")
        assertTrue(!weird.startsWith("/"))
        assertTrue(!weird.endsWith("/"))
        assertTrue(!weird.split('/').any { it == ".." })
    }
}
