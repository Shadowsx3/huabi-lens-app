package com.huabi.lens.media

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.R
import com.huabi.lens.language.SourceLangId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.io.FileNotFoundException

/**
 * [MediaSaver] storage paths against a fake MediaStore provider registered
 * through Robolectric's ShadowContentResolver, so no real shared storage or
 * MediaStore is touched. Verifies the inserted row's MIME, relative folder,
 * pending flag lifecycle, written bytes and resulting display path, plus
 * failure paths, share intent shape and the blank-input guards.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MediaSaverTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var provider: FakeMediaProvider
    private lateinit var tempDir: File

    /** Minimal MediaStore stand-in: one temp file per inserted row, the row's
     *  values kept for assertions, query returning DISPLAY_NAME. */
    private class FakeMediaProvider(private val root: File) : ContentProvider() {
        class Row(
            val uri: Uri,
            val collection: String,
            val relativePath: String,
            val displayName: String,
            val mimeType: String,
            val file: File,
        )

        private val rows = LinkedHashMap<String, Row>()
        private var nextId = 1
        val insertedPending = mutableListOf<Int?>()
        val updatedPending = mutableListOf<Int?>()

        override fun onCreate(): Boolean = true

        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            val id = nextId++
            val name = values?.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) ?: "unnamed"
            val rel = values?.getAsString(MediaStore.MediaColumns.RELATIVE_PATH) ?: ""
            val mime = values?.getAsString(MediaStore.MediaColumns.MIME_TYPE) ?: ""
            insertedPending += values?.getAsInteger(MediaStore.MediaColumns.IS_PENDING)
            val file = File(root, "row-$id.bin")
            file.parentFile?.mkdirs()
            file.createNewFile()
            val rowUri = Uri.withAppendedPath(uri, id.toString())
            val collection = uri.pathSegments.joinToString("/")
            rows[rowUri.toString()] = Row(rowUri, collection, rel, name, mime, file)
            return rowUri
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val row = rows[uri.toString()] ?: throw FileNotFoundException(uri.toString())
            val flags = if (mode.contains("w")) {
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_TRUNCATE
            } else {
                ParcelFileDescriptor.MODE_READ_ONLY
            }
            return ParcelFileDescriptor.open(row.file, flags)
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            if (!rows.containsKey(uri.toString())) return 0
            updatedPending += values?.getAsInteger(MediaStore.MediaColumns.IS_PENDING)
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            val removed = rows.remove(uri.toString()) ?: return 0
            removed.file.delete()
            return 1
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            val row = rows[uri.toString()] ?: return null
            val cols: Array<String> = projection?.let { p -> Array(p.size) { i -> p[i] } }
                ?: arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
            return MatrixCursor(cols).apply { addRow(arrayOf<Any>(row.displayName)) }
        }

        override fun getType(uri: Uri): String? = rows[uri.toString()]?.mimeType

        fun row(uri: Uri): Row? = rows[uri.toString()]
        fun allRows(): List<Row> = rows.values.toList()
    }

    @Before
    fun setUp() {
        clearPrefs()
        // FileProvider caches its path strategy statically; Robolectric gives
        // every test a fresh cache dir, so reset it like the other provider tests.
        FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
            .let { (it.get(null) as MutableMap<*, *>).clear() }
        tempDir = File(app.cacheDir, "media-saver-test-${System.nanoTime()}").apply { mkdirs() }
        provider = FakeMediaProvider(tempDir)
        provider.attachInfo(
            app,
            ProviderInfo().apply {
                authority = MediaStore.AUTHORITY
                exported = true
                packageName = app.packageName
            },
        )
        ShadowContentResolver.registerProviderInternal("media", provider)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
        clearPrefs()
    }

    private fun clearPrefs() {
        app.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun jpegBytes() = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)

    private fun wavBytes() = "RIFF\u0000\u0000\u0000\u0000WAVEfmt ".toByteArray(Charsets.US_ASCII)

    @Test
    fun `saveImageFile copies bytes into Pictures with sniffed jpeg MIME and repaired extension`() = runBlocking {
        val source = File(tempDir, "shot.jpg").apply { writeBytes(jpegBytes()) }
        val result = MediaSaver.saveImageFile(app, source, "my screenshot.png")
        assertTrue(result is MediaSaver.SaveResult.Success)
        val success = result as MediaSaver.SaveResult.Success
        assertEquals("Pictures/Huabi Lens/my screenshot.jpg", success.displayPath)
        val row = provider.row(success.uri)!!
        assertTrue(row.collection, row.collection.contains("/images"))
        assertEquals("image/jpeg", row.mimeType)
        assertEquals("Pictures/Huabi Lens/", row.relativePath)
        assertEquals("my screenshot.jpg", row.displayName)
        assertTrue(row.file.readBytes().contentEquals(jpegBytes()))
        assertEquals(listOf(1), provider.insertedPending)
        assertEquals(listOf(0), provider.updatedPending)
    }

    @Test
    fun `saveImageFile infers PNG from magic bytes when the file name lies`() = runBlocking {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 5, 6)
        val source = File(tempDir, "upload.bin").apply { writeBytes(png) }
        val result = MediaSaver.saveImageFile(app, source, "capture")
        val success = result as MediaSaver.SaveResult.Success
        assertEquals("Pictures/Huabi Lens/capture.png", success.displayPath)
        assertEquals("image/png", provider.row(success.uri)!!.mimeType)
        assertTrue(provider.row(success.uri)!!.file.readBytes().contentEquals(png))
    }

    @Test
    fun `saveImage compresses to a PNG in Pictures and leaves the bitmap usable`() = runBlocking {
        val bitmap = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xFF336699.toInt())
        val result = MediaSaver.saveImage(app, bitmap, "capture")
        val success = result as MediaSaver.SaveResult.Success
        assertEquals("Pictures/Huabi Lens/capture.png", success.displayPath)
        val row = provider.row(success.uri)!!
        assertEquals("image/png", row.mimeType)
        val written = row.file.readBytes()
        assertTrue("PNG magic", written.size > 8 && written[0] == 0x89.toByte() && written[1] == 0x50.toByte())
        assertFalse("caller's bitmap stays usable", bitmap.isRecycled)
        bitmap.recycle()
    }

    @Test
    fun `saveImage refuses a recycled bitmap without touching MediaStore`() = runBlocking {
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { recycle() }
        val result = MediaSaver.saveImage(app, bitmap, "capture")
        assertTrue(result is MediaSaver.SaveResult.Failure)
        assertFalse(result.isSuccess)
        assertNull(result.savedUri)
        assertTrue(provider.allRows().isEmpty())
    }

    @Test
    fun `saveAudioBytes writes WAV into Music with canonical MIME and extension`() = runBlocking {
        val bytes = wavBytes()
        val result = MediaSaver.saveAudioBytes(app, bytes, "audio/x-wav", "speech")
        val success = result as MediaSaver.SaveResult.Success
        assertEquals("Music/Huabi Lens/speech.wav", success.displayPath)
        val row = provider.row(success.uri)!!
        assertTrue(row.collection, row.collection.contains("/audio"))
        assertEquals("audio/wav", row.mimeType)
        assertEquals("Music/Huabi Lens/", row.relativePath)
        assertTrue(row.file.readBytes().contentEquals(bytes))
    }

    @Test
    fun `saveAudioFile copies an m4a and keeps its bytes untouched`() = runBlocking {
        val m4a = "\u0000\u0000\u0000\u0018ftypM4A \u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        val source = File(tempDir, "voice.m4a").apply { writeBytes(m4a) }
        val result = MediaSaver.saveAudioFile(app, source, "audio/m4a", "word")
        val success = result as MediaSaver.SaveResult.Success
        assertEquals("Music/Huabi Lens/word.m4a", success.displayPath)
        val row = provider.row(success.uri)!!
        assertEquals("audio/mp4", row.mimeType)
        assertTrue(row.file.readBytes().contentEquals(m4a))
    }

    @Test
    fun `saveDocument writes into Download with a sanitized subfolder and extension`() = runBlocking {
        val json = "{\"word\":\"猫\"}".toByteArray(Charsets.UTF_8)
        val result = MediaSaver.saveDocument(app, json, "application/json", "notes", "../../exports/run/..")
        val success = result as MediaSaver.SaveResult.Success
        assertEquals("Download/Huabi Lens/exports/run/notes.json", success.displayPath)
        val row = provider.row(success.uri)!!
        assertTrue(row.collection, row.collection.contains("/downloads"))
        assertEquals("application/json", row.mimeType)
        assertEquals("Download/Huabi Lens/exports/run/", row.relativePath)
        assertTrue(row.file.readBytes().contentEquals(json))
    }

    @Test
    fun `missing, empty and unsupported inputs fail cleanly without inserting rows`() = runBlocking {
        val missing = File(tempDir, "missing.jpg")
        assertTrue(MediaSaver.saveImageFile(app, missing, "x") is MediaSaver.SaveResult.Failure)
        assertTrue(MediaSaver.saveAudioFile(app, missing, "audio/wav", "x") is MediaSaver.SaveResult.Failure)

        val empty = File(tempDir, "empty.wav").apply { writeBytes(ByteArray(0)) }
        assertTrue(MediaSaver.saveImageFile(app, empty, "x") is MediaSaver.SaveResult.Failure)
        assertTrue(MediaSaver.saveAudioFile(app, empty, "audio/wav", "x") is MediaSaver.SaveResult.Failure)

        assertTrue(MediaSaver.saveAudioBytes(app, ByteArray(0), "audio/wav", "x") is MediaSaver.SaveResult.Failure)
        assertTrue(
            MediaSaver.saveAudioBytes(app, byteArrayOf(1, 2, 3), "application/x-unknown", "x")
                is MediaSaver.SaveResult.Failure,
        )
        val gif = File(tempDir, "anim.gif").apply { writeBytes("GIF89a".toByteArray()) }
        assertTrue(MediaSaver.saveImageFile(app, gif, "anim") is MediaSaver.SaveResult.Failure)
        assertTrue("nothing was inserted", provider.allRows().isEmpty())
    }

    @Test
    fun `shareUris with no uris returns false and starts nothing`() {
        assertFalse(MediaSaver.shareUris(app, emptyList(), "image/png", "Share"))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `shareUris sends one uri with ACTION_SEND and grants read permission`() {
        val uri = Uri.parse("content://media/external_primary/images/media/7")
        assertTrue(MediaSaver.shareUris(app, listOf(uri), "image/png", "Share with"))
        val chooser = shadowOf(app).nextStartedActivity
        assertNotNull(chooser)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertEquals("Share with", chooser.getCharSequenceExtra(Intent.EXTRA_TITLE))
        assertTrue(chooser.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("image/png", send.type)
        assertEquals(uri, send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    fun `shareUris sends several uris with ACTION_SEND_MULTIPLE`() {
        val first = Uri.parse("content://media/external_primary/images/media/7")
        val second = Uri.parse("content://media/external_primary/audio/media/8")
        assertTrue(MediaSaver.shareUris(app, listOf(first, second), "image/*", "Share with"))
        val chooser = shadowOf(app).nextStartedActivity
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND_MULTIPLE, send.action)
        val streams = send.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals(listOf(first, second), streams)
    }

    @Test
    fun `shareFile copies a file outside provider paths into the screenshots cache and shares it`() = runBlocking {
        val source = File(app.filesDir, "history-shot.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(jpegBytes())
        }
        assertTrue(MediaSaver.shareFile(app, source, "image/jpeg", "Share image", "huabi-share"))
        val copies = File(app.cacheDir, "screenshots").listFiles().orEmpty()
            .filter { it.name.startsWith("huabi-share") }
        assertEquals(1, copies.size)
        assertTrue(copies.first().readBytes().contentEquals(jpegBytes()))
        val chooser = shadowOf(app).nextStartedActivity
        assertNotNull(chooser)
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        val stream = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals("content", stream.scheme)
        assertEquals("com.huabi.lens.fileprovider", stream.authority)
        assertTrue(stream.path!!.endsWith("/huabi-share.jpg"))
        source.delete()
        Unit
    }

    @Test
    fun `shareFile reuses a speech cache file in place without copying`() = runBlocking {
        val ttsDir = File(app.cacheDir, "tts-audio").apply { mkdirs() }
        val speech = File(ttsDir, "huabi-speech-test.wav").apply { writeBytes(wavBytes()) }
        assertTrue(MediaSaver.shareFile(app, speech, "audio/wav", "Share audio"))
        assertTrue("original stays in tts-audio", speech.isFile)
        assertTrue(
            "no copy lands in screenshots",
            File(app.cacheDir, "screenshots").listFiles().orEmpty().none { it.name.startsWith("huabi-share") },
        )
        val send = shadowOf(app).nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertTrue(send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!.path!!.endsWith("/huabi-speech-test.wav"))
        speech.delete()
        Unit
    }

    @Test
    fun `blank speech input returns null without binding a TTS engine`() = runBlocking {
        assertNull(MediaSaver.synthesizeSpeechToAudioFile(app, "   ", SourceLangId.JA))
        assertNull(MediaSaver.synthesizeWordAudioFile(app, "", null, SourceLangId.JA))
    }

    @Test
    fun `MediaExport reports localized failures and saves images with readable paths`() = runBlocking {
        val missing = MediaExport.saveImageFromFile(app, File(tempDir, "nope.jpg"))
        assertEquals(
            MediaExport.Outcome.Failed(R.string.media_save_no_image),
            missing,
        )
        val blankSpeech = MediaExport.saveSpeechFromText(app, "  ", SourceLangId.JA)
        assertEquals(MediaExport.Outcome.Failed(R.string.media_tts_no_text), blankSpeech)
        val blankShare = MediaExport.shareSpeechFromText(app, "", SourceLangId.JA, "Share with")
        assertEquals(MediaExport.Outcome.Failed(R.string.media_tts_no_text), blankShare)

        val source = File(tempDir, "capture.jpg").apply { writeBytes(jpegBytes()) }
        val outcome = MediaExport.saveImageFromFile(app, source)
        assertTrue(outcome is MediaExport.Outcome.Saved)
        val saved = outcome as MediaExport.Outcome.Saved
        assertEquals(R.string.media_saved_image, saved.messageRes)
        assertTrue(saved.path.startsWith("Pictures/Huabi Lens/huabi-image-"))
        assertTrue(saved.path.endsWith(".jpg"))

        MediaExport.showToast(app, outcome)
        assertEquals(app.getString(R.string.media_saved_image, saved.path), ShadowToast.getTextOfLatestToast())

        MediaExport.showToast(app, MediaExport.Outcome.Failed(R.string.media_save_failed))
        assertEquals(app.getString(R.string.media_save_failed), ShadowToast.getTextOfLatestToast())
    }
}
