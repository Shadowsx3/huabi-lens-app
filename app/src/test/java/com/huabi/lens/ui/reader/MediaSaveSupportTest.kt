package com.huabi.lens.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Pure-JVM checks for media file naming, MIME mapping and result interpretation. */
class MediaSaveSupportTest {

    @Test
    fun sanitizeNamePartKeepsLettersAndDropsSeparators() {
        assertEquals("huabi_My_Manga_1", MediaSaveFiles.sanitizeNamePart("  huabi / My: Manga  1  ", "fallback"))
        assertEquals("日本語_タイトル", MediaSaveFiles.sanitizeNamePart("日本語 タイトル", "fallback"))
        assertEquals("fallback", MediaSaveFiles.sanitizeNamePart("   ///...  ", "fallback"))
        assertEquals("abcdef", MediaSaveFiles.sanitizeNamePart("abcdefghij", "fallback", maxLength = 6))
    }

    @Test
    fun extensionAndMimeHelpersCoverCommonFormats() {
        assertEquals("png", MediaSaveFiles.extensionFor("/tmp/page.PNG", "jpg"))
        assertEquals("jpeg", MediaSaveFiles.extensionFor("cover.jpeg"))
        assertEquals("png", MediaSaveFiles.extensionFor("no-extension", "png"))
        assertEquals("png", MediaSaveFiles.extensionFor("bad.ext!", "png"))

        assertEquals("image/png", MediaSaveFiles.imageMimeTypeFor("page.png"))
        assertEquals("image/jpeg", MediaSaveFiles.imageMimeTypeFor("page.jpg"))
        assertEquals("image/jpeg", MediaSaveFiles.imageMimeTypeFor("page.JPEG"))
        assertEquals("image/webp", MediaSaveFiles.imageMimeTypeFor("page.webp"))
        assertEquals("image/gif", MediaSaveFiles.imageMimeTypeFor("page.gif"))
        assertEquals("image/*", MediaSaveFiles.imageMimeTypeFor("page.unknown"))

        assertEquals("audio/wav", MediaSaveFiles.audioMimeTypeFor("speech.wav"))
        assertEquals("audio/mpeg", MediaSaveFiles.audioMimeTypeFor("speech.mp3"))
        assertEquals("audio/mp4", MediaSaveFiles.audioMimeTypeFor("speech.m4a"))
        assertEquals("audio/ogg", MediaSaveFiles.audioMimeTypeFor("speech.ogg"))
        assertEquals("audio/*", MediaSaveFiles.audioMimeTypeFor("speech.bin"))
    }

    @Test
    fun displayNamesIncludePageAndTimestamp() {
        assertEquals(
            "huabi-book_p12_1234567890.png",
            MediaSaveFiles.imageDisplayName("huabi-book", pageNumber = 12, extension = "PNG", timeMs = 1_234_567_890L),
        )
        assertEquals(
            "huabi-book_1234567890.jpg",
            MediaSaveFiles.imageDisplayName("huabi-book", pageNumber = 0, extension = "jpg", timeMs = 1_234_567_890L),
        )
        assertEquals(
            "huabi-sentence_42.wav",
            MediaSaveFiles.audioDisplayName("huabi-sentence", timeMs = 42L),
        )
        // Invalid extensions fall back instead of producing broken file names.
        assertEquals(
            "huabi_7.png",
            MediaSaveFiles.imageDisplayName("", pageNumber = 0, extension = "!!!", timeMs = 7L),
        )
    }

    @Test
    fun failureSaveResultReportsNotSaved() {
        val failure = com.huabi.lens.media.MediaSaver.SaveResult.Failure("disk full")
        assertFalse(failure.isSuccess)
        assertFalse(MediaSaveSupport.saveResultSucceeded(failure))
    }
}
