package com.huabi.lens.media

import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.huabi.lens.Prefs
import com.huabi.lens.audio.AudioRequest
import com.huabi.lens.audio.SpokenText
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.tts.TtsEngine
import com.huabi.lens.tts.ttsTextForWord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/**
 * Shared Android 10+ (minSdk 29) media export: images to
 * `Pictures/Huabi Lens`, audio to `Music/Huabi Lens`, documents to
 * `Download/Huabi Lens`, plus the system share sheet and phone-generated
 * speech audio. No storage permission is needed: every write goes through
 * MediaStore with `RELATIVE_PATH` and `IS_PENDING`.
 *
 * All `save*` functions are safe to call from any dispatcher (file and
 * MediaStore work runs on [Dispatchers.IO]) and never throw for storage
 * errors: a failed insert, write or permission check comes back as
 * [SaveResult.Failure] with a short reason. [SaveResult.Success.displayPath]
 * is user-readable, e.g. `Pictures/Huabi Lens/huabi-image-20260101-120000.png`.
 *
 * The two speech helpers wrap [TtsEngine.synthesizeToFile], applying the
 * user's saved voice ([Prefs.ttsVoiceName]) and speaking rate (the engine's
 * own `applyUserRate`). They return null when there is no engine, the engine
 * cannot speak the language, the text is blank or synthesis fails; callers
 * own the returned cache file (`cacheDir/tts-audio/huabi-*.wav`), which the
 * existing `tts` FileProvider path already exposes for sharing.
 */
object MediaSaver {

    /** Folder created under Pictures, Music and Download. */
    const val APP_FOLDER = "Huabi Lens"
    const val PICTURES_FOLDER = "Pictures/Huabi Lens"
    const val AUDIO_FOLDER = "Music/Huabi Lens"
    /** MediaStore's downloads directory is literally "Download". */
    const val DOWNLOADS_FOLDER = "Download/Huabi Lens"

    private const val FILE_PROVIDER_AUTHORITY_SUFFIX = ".fileprovider"
    private const val SHARE_CACHE_DIR = "screenshots"
    private const val TTS_CACHE_DIR = "tts-audio"
    private const val SPEECH_CACHE_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L

    /**
     * Outcome of a save. [Success] carries the MediaStore content Uri (safe
     * to share or open) and the human-readable relative path; [Failure]
     * carries a short reason suitable for logs, not shown verbatim to users.
     */
    sealed interface SaveResult {
        val isSuccess: Boolean
        val savedUri: Uri? get() = null

        data class Success(val uri: Uri, val displayPath: String) : SaveResult {
            override val isSuccess: Boolean get() = true
            override val savedUri: Uri get() = uri
        }

        data class Failure(val reason: String) : SaveResult {
            override val isSuccess: Boolean get() = false
        }
    }

    // ── Images ───────────────────────────────────────────────────────────

    /**
     * Compress [bitmap] as a PNG into `Pictures/Huabi Lens`. The caller's
     * bitmap is never recycled or mutated; a recycled bitmap returns
     * [SaveResult.Failure]. The returned Uri is the MediaStore image row.
     */
    suspend fun saveImage(
        context: Context,
        bitmap: Bitmap,
        displayName: String,
    ): SaveResult = withContext(Dispatchers.IO) {
        if (bitmap.isRecycled) {
            return@withContext SaveResult.Failure("Bitmap has already been recycled")
        }
        val appCtx = context.applicationContext
        val name = MediaNaming.withMediaExtension(
            MediaNaming.sanitizeMediaName(displayName, "huabi-image"), "png",
        )
        try {
            writeToMediaStore(
                context = appCtx,
                collection = imagesCollection(),
                mimeType = "image/png",
                displayName = name,
                relativePath = PICTURES_FOLDER,
            ) { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            SaveResult.Failure(t.message?.takeIf { it.isNotBlank() } ?: "Could not save the image")
        }
    }

    /**
     * Copy [source] (JPEG/PNG/WebP; other image types fail cleanly) into
     * `Pictures/Huabi Lens` without re-encoding, preserving its original
     * bytes. The MIME is taken from [mimeType] when it names a supported
     * image type, else from the source's magic bytes, else its extension.
     * The stored display name always gets the matching extension.
     */
    suspend fun saveImageFile(
        context: Context,
        source: File,
        displayName: String,
        mimeType: String? = null,
    ): SaveResult = withContext(Dispatchers.IO) {
        if (!source.isFile) return@withContext SaveResult.Failure("Image file not found")
        if (source.length() <= 0L) return@withContext SaveResult.Failure("Image file is empty")
        val appCtx = context.applicationContext
        val mime = MediaNaming.normalizeImageMime(mimeType)
            ?: MediaNaming.sniffImageMime(MediaNaming.readHeader(source, 16))
            ?: MediaNaming.imageMimeForFileName(source.name)
            ?: return@withContext SaveResult.Failure("Unsupported image type")
        val ext = MediaNaming.extensionForMime(mime)
        val name = MediaNaming.withMediaExtension(
            MediaNaming.sanitizeMediaName(displayName, "huabi-image"), ext,
        )
        try {
            writeToMediaStore(
                context = appCtx,
                collection = imagesCollection(),
                mimeType = mime,
                displayName = name,
                relativePath = PICTURES_FOLDER,
            ) { out -> copyFileInto(source, out) }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            SaveResult.Failure(t.message?.takeIf { it.isNotBlank() } ?: "Could not save the image")
        }
    }

    // ── Audio ────────────────────────────────────────────────────────────

    /**
     * Write [bytes] (WAV/MP3/OGG/M4A or another supported audio type) into
     * `Music/Huabi Lens`. The MIME is taken from [mimeType] when supported,
     * else inferred from [displayName]'s extension or the bytes' magic. The
     * stored name gets the extension matching the resolved MIME.
     */
    suspend fun saveAudioBytes(
        context: Context,
        bytes: ByteArray,
        mimeType: String,
        displayName: String,
    ): SaveResult = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) return@withContext SaveResult.Failure("No audio data")
        val appCtx = context.applicationContext
        val mime = MediaNaming.normalizeAudioMime(mimeType)
            ?: MediaNaming.audioMimeForFileName(displayName)
            ?: MediaNaming.sniffAudioMime(bytes)
            ?: return@withContext SaveResult.Failure("Unsupported audio type")
        val ext = MediaNaming.extensionForMime(mime)
        val name = MediaNaming.withMediaExtension(
            MediaNaming.sanitizeMediaName(displayName, "huabi-audio"), ext,
        )
        try {
            writeToMediaStore(
                context = appCtx,
                collection = audioCollection(),
                mimeType = mime,
                displayName = name,
                relativePath = AUDIO_FOLDER,
            ) { out ->
                out.write(bytes)
                true
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            SaveResult.Failure(t.message?.takeIf { it.isNotBlank() } ?: "Could not save the audio")
        }
    }

    /**
     * Copy an audio [source] into `Music/Huabi Lens` without re-encoding.
     * [mimeType] is resolved to a supported audio type, falling back to the
     * file's own magic bytes and then its / [displayName]'s extension.
     */
    suspend fun saveAudioFile(
        context: Context,
        source: File,
        mimeType: String,
        displayName: String,
    ): SaveResult = withContext(Dispatchers.IO) {
        if (!source.isFile) return@withContext SaveResult.Failure("Audio file not found")
        if (source.length() <= 0L) return@withContext SaveResult.Failure("Audio file is empty")
        val appCtx = context.applicationContext
        val mime = MediaNaming.normalizeAudioMime(mimeType)
            ?: MediaNaming.sniffAudioMime(MediaNaming.readHeader(source, 16))
            ?: MediaNaming.audioMimeForFileName(source.name)
            ?: MediaNaming.audioMimeForFileName(displayName)
            ?: return@withContext SaveResult.Failure("Unsupported audio type")
        val ext = MediaNaming.extensionForMime(mime)
        val name = MediaNaming.withMediaExtension(
            MediaNaming.sanitizeMediaName(displayName, "huabi-audio"), ext,
        )
        try {
            writeToMediaStore(
                context = appCtx,
                collection = audioCollection(),
                mimeType = mime,
                displayName = name,
                relativePath = AUDIO_FOLDER,
            ) { out -> copyFileInto(source, out) }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            SaveResult.Failure(t.message?.takeIf { it.isNotBlank() } ?: "Could not save the audio")
        }
    }

    // ── Documents ────────────────────────────────────────────────────────

    /**
     * Save text or any other document (TSV, JSON, CSV, HTML, PDF...) into
     * `Download/Huabi Lens[/<subdir>]` via MediaStore Downloads. [subdir] is
     * sanitized to at most four safe path segments; slashes and `..` cannot
     * escape the app's folder. Empty [bytes] is allowed (an empty text
     * file). The stored name gets the extension matching [mimeType].
     */
    suspend fun saveDocument(
        context: Context,
        bytes: ByteArray,
        mimeType: String,
        displayName: String,
        subdir: String,
    ): SaveResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val mime = MediaNaming.normalizeDocumentMime(mimeType)
        val ext = MediaNaming.extensionForMime(mime)
        val name = MediaNaming.withMediaExtension(
            MediaNaming.sanitizeMediaName(displayName, "huabi-document"), ext,
        )
        val safeSubdir = MediaNaming.sanitizeRelativeSubdir(subdir)
        val relativePath = if (safeSubdir.isEmpty()) DOWNLOADS_FOLDER else "$DOWNLOADS_FOLDER/$safeSubdir"
        try {
            writeToMediaStore(
                context = appCtx,
                collection = downloadsCollection(),
                mimeType = mime,
                displayName = name,
                relativePath = relativePath,
            ) { out ->
                out.write(bytes)
                true
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            SaveResult.Failure(t.message?.takeIf { it.isNotBlank() } ?: "Could not save the document")
        }
    }

    // ── Sharing ──────────────────────────────────────────────────────────

    /**
     * Open the system share sheet for [uris] (MediaStore content Uris or
     * FileProvider Uris) with read permission granted through
     * `FLAG_GRANT_READ_URI_PERMISSION` and [ClipData]. Uses
     * `ACTION_SEND_MULTIPLE` for more than one Uri, `ACTION_SEND` for one.
     * Returns false for an empty list or when no share sheet can be opened.
     * Call on the main thread.
     */
    fun shareUris(
        context: Context,
        uris: List<Uri>,
        mimeType: String,
        chooserTitle: String,
    ): Boolean {
        if (uris.isEmpty()) return false
        val appCtx = context.applicationContext
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mimeType
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
        }
        val clip = ClipData.newUri(appCtx.contentResolver, "media", uris.first())
        for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
        send.clipData = clip
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(send, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(chooser)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * FileProvider Uri for [file], or null when the file sits outside the
     * app's declared provider paths. Uses the existing
     * `${applicationId}.fileprovider` (no manifest change needed).
     */
    fun fileProviderUri(context: Context, file: File): Uri? = try {
        val appCtx = context.applicationContext
        FileProvider.getUriForFile(appCtx, appCtx.packageName + FILE_PROVIDER_AUTHORITY_SUFFIX, file)
    } catch (_: Throwable) {
        null
    }

    /**
     * Share [source] by FileProvider. Files already under the provider's
     * `tts-audio/` or `screenshots/` cache paths (speech helpers, capture
     * cache, share copies) are used in place; anything else (for example a
     * History image under noBackupFilesDir) is copied to
     * `cacheDir/screenshots/` first, which the existing provider paths
     * already cover. Returns false if the file is missing, cannot be copied
     * or no share sheet opens.
     */
    suspend fun shareFile(
        context: Context,
        source: File,
        mimeType: String,
        chooserTitle: String,
        displayName: String? = null,
    ): Boolean {
        val appCtx = context.applicationContext
        val shareable = ensureShareableCacheFile(appCtx, source, mimeType, displayName) ?: return false
        val uri = fileProviderUri(appCtx, shareable) ?: return false
        return withContext(Dispatchers.Main.immediate) {
            shareUris(context, listOf(uri), mimeType, chooserTitle)
        }
    }

    // ── Phone-generated speech audio ─────────────────────────────────────

    /**
     * Synthesize [text] in [lang] to a WAV file under `cacheDir/tts-audio`
     * using the system TTS engine and the user's saved voice and speech
     * rate. Sentence text goes through the language's spoken form (as the
     * app's normal speech playback does). Returns null for blank text, no
     * engine, an unsupported language, a rejected synthesis or empty output.
     *
     * [fileNamePrefix] is the clean base for the returned file's name. The
     * caller owns the returned `.wav` and should delete it after consuming
     * it (saving into MediaStore) or leave it in cache for sharing.
     */
    suspend fun synthesizeSpeechToAudioFile(
        context: Context,
        text: String,
        lang: SourceLangId,
        fileNamePrefix: String = "huabi-speech",
    ): File? {
        val appCtx = context.applicationContext
        val clean = text.trim()
        if (clean.isEmpty()) return null
        val spoken = try {
            SpokenText.forRequest(appCtx, AudioRequest.sentence(clean, lang)).trim().ifEmpty { clean }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            clean
        }
        return synthesize(appCtx, spoken, lang, fileNamePrefix)
    }

    /**
     * Synthesize a single dictionary word ([written], spoken as [reading]
     * for Japanese when known) to a WAV file, the audio counterpart of the
     * word page's Speak chip. Same voice/rate/ownership rules as
     * [synthesizeSpeechToAudioFile].
     */
    suspend fun synthesizeWordAudioFile(
        context: Context,
        written: String,
        reading: String?,
        lang: SourceLangId,
        fileNamePrefix: String = "huabi-word",
    ): File? {
        val appCtx = context.applicationContext
        val word = written.trim()
        if (word.isEmpty()) return null
        val spoken = ttsTextForWord(word, reading, lang).trim().ifEmpty { word }
        return synthesize(appCtx, spoken, lang, fileNamePrefix)
    }

    private suspend fun synthesize(
        appCtx: Context,
        spoken: String,
        lang: SourceLangId,
        fileNamePrefix: String,
    ): File? {
        val voice = try {
            Prefs(appCtx).ttsVoiceName(lang)
        } catch (_: Throwable) {
            null
        }
        val raw = (try {
            withContext(Dispatchers.Main.immediate) {
                TtsEngine.synthesizeToFile(appCtx, spoken, lang, voice)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }) ?: return null
        return try {
            materializeSpeechFile(appCtx, raw, fileNamePrefix)
        } catch (e: CancellationException) {
            raw.delete()
            throw e
        } catch (_: Throwable) {
            raw
        }
    }

    // ── Internals ────────────────────────────────────────────────────────

    private fun imagesCollection(): Uri =
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    private fun audioCollection(): Uri =
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    private fun downloadsCollection(): Uri =
        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /**
     * Insert a pending MediaStore row, write through [write], clear
     * IS_PENDING and return the final Uri plus the name MediaStore actually
     * stored (it may append " (1)" for duplicates). Any failure deletes the
     * pending row so no empty entry is left in the user's gallery.
     */
    private suspend fun writeToMediaStore(
        context: Context,
        collection: Uri,
        mimeType: String,
        displayName: String,
        relativePath: String,
        write: (OutputStream) -> Boolean,
    ): SaveResult = withContext(Dispatchers.IO) {
        val resolver = context.applicationContext.contentResolver
        val trimmed = relativePath.trim('/')
        val folder = if (trimmed.isEmpty()) "" else "$trimmed/"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri: Uri? = try {
            resolver.insert(collection, values)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            null
        }
        if (uri == null) return@withContext SaveResult.Failure("Could not create a file in shared storage")
        try {
            var wrote = false
            resolver.openOutputStream(uri)?.use { out ->
                wrote = write(out)
                out.flush()
            }
            if (!wrote) {
                runCatching { resolver.delete(uri, null, null) }
                return@withContext SaveResult.Failure("Could not write the file")
            }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            try {
                resolver.update(uri, done, null, null)
            } catch (_: Throwable) {
                // The row is complete; a provider that rejects the update
                // still publishes it once the pending flag times out.
            }
            val actualName = queryDisplayName(resolver, uri, displayName)
            SaveResult.Success(uri, joinDisplayPath(folder, actualName))
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            if (t is CancellationException) throw t
            SaveResult.Failure(t.message?.takeIf { it.isNotBlank() } ?: "Could not write the file")
        }
    }

    private fun queryDisplayName(
        resolver: android.content.ContentResolver,
        uri: Uri,
        fallback: String,
    ): String = try {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getString(0)?.takeIf { it.isNotBlank() } ?: fallback
            } else {
                fallback
            }
        } ?: fallback
    } catch (_: Throwable) {
        fallback
    }

    private fun joinDisplayPath(folder: String, name: String): String {
        val dir = folder.trim('/')
        return if (dir.isEmpty()) name else "$dir/$name"
    }

    private fun copyFileInto(source: File, out: OutputStream): Boolean =
        source.inputStream().use { input -> input.copyTo(out) > 0L }

    private suspend fun ensureShareableCacheFile(
        context: Context,
        source: File,
        mimeType: String,
        displayName: String?,
    ): File? = withContext(Dispatchers.IO) {
        if (!source.isFile) return@withContext null
        val cache = context.applicationContext.cacheDir
        val canonical = try {
            source.canonicalFile
        } catch (_: Throwable) {
            return@withContext null
        }
        val allowedRoots = listOf(
            File(cache, SHARE_CACHE_DIR),
            File(cache, TTS_CACHE_DIR),
        ).mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
        if (allowedRoots.any { canonical.startsWith(it) }) return@withContext canonical
        val ext = MediaNaming.extensionForMime(mimeType)
        val dir = File(cache, SHARE_CACHE_DIR).apply { mkdirs() }
        val base = MediaNaming.sanitizeMediaName(displayName ?: "huabi-share", "huabi-share")
        var dest = File(dir, MediaNaming.withMediaExtension(base, ext))
        var n = 2
        while (dest.exists()) {
            dest = File(dir, MediaNaming.withMediaExtension("$base-$n", ext))
            n++
        }
        try {
            source.inputStream().use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            dest
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            runCatching { dest.delete() }
            null
        }
    }

    private suspend fun materializeSpeechFile(
        context: Context,
        raw: File,
        prefix: String,
    ): File = withContext(Dispatchers.IO) {
        val dir = raw.parentFile ?: File(context.cacheDir, TTS_CACHE_DIR).apply { mkdirs() }
        val base = MediaNaming.sanitizeMediaName(prefix, "huabi-speech").replace(' ', '-')
        var dest = File(dir, MediaNaming.mediaDisplayName(base, "wav"))
        var n = 2
        while (dest.exists()) {
            dest = File(dir, MediaNaming.mediaDisplayName("$base-$n", "wav"))
            n++
        }
        if (raw.renameTo(dest)) {
            pruneOldSpeechFiles(dir)
            return@withContext dest
        }
        try {
            raw.copyTo(dest, overwrite = true)
            raw.delete()
            pruneOldSpeechFiles(dir)
            dest
        } catch (t: Throwable) {
            runCatching { dest.delete() }
            raw
        }
    }

    private fun pruneOldSpeechFiles(dir: File) {
        val cutoff = System.currentTimeMillis() - SPEECH_CACHE_MAX_AGE_MS
        runCatching {
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.startsWith("huabi-") && f.lastModified() < cutoff) {
                    f.delete()
                }
            }
        }
    }
}
