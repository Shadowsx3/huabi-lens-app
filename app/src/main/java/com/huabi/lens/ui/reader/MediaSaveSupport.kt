package com.huabi.lens.ui.reader

import android.content.Context
import android.graphics.Bitmap
import com.huabi.lens.R
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.media.MediaSaver
import com.huabi.lens.reader.BookDocument
import com.huabi.lens.reader.BookPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** User-facing outcome of a save request handled by [MediaSaveSupport]. */
enum class MediaSaveOutcome {
    SAVED,
    FAILED,
    EMPTY_TEXT,
    VOICE_UNAVAILABLE,
}

/** Pure file naming and MIME helpers shared by the reader, news and emulator. */
object MediaSaveFiles {
    private val SEPARATORS = Regex("[^\\p{L}\\p{N}_-]+")
    private val UNDERSCORES = Regex("_+")

    /** Safe cross-platform name fragment: keeps letters/numbers, collapses separators. */
    fun sanitizeNamePart(raw: String?, fallback: String, maxLength: Int = 40): String {
        val cleaned = raw.orEmpty()
            .trim()
            .replace(SEPARATORS, "_")
            .replace(UNDERSCORES, "_")
            .trim('_', '-', '.', ' ')
        if (cleaned.isEmpty()) return fallback
        val limited = cleaned.take(maxLength.coerceAtLeast(1)).trim('_', '-', '.', ' ')
        return limited.ifEmpty { fallback }
    }

    fun extensionFor(path: String?, fallback: String = "png"): String {
        val ext = path.orEmpty().substringAfterLast('.', "").lowercase(Locale.ROOT)
        return if (ext.length in 2..5 && ext.all { it.isLetterOrDigit() }) ext else fallback
    }

    fun imageMimeTypeFor(path: String?): String {
        val ext = path.orEmpty().substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "heic", "heif" -> "image/heif"
            else -> "image/*"
        }
    }

    fun audioMimeTypeFor(path: String?): String = when (extensionFor(path, "wav")) {
        "wav" -> "audio/wav"
        "mp3" -> "audio/mpeg"
        "m4a", "mp4" -> "audio/mp4"
        "ogg", "oga" -> "audio/ogg"
        "flac" -> "audio/flac"
        else -> "audio/*"
    }

    fun imageDisplayName(prefix: String, pageNumber: Int, extension: String, timeMs: Long): String {
        val base = sanitizeNamePart(prefix, "huabi", 36)
        val pagePart = if (pageNumber > 0) "_p$pageNumber" else ""
        val ext = sanitizeExtension(extension, "png")
        return "${base}${pagePart}_$timeMs.$ext"
    }

    fun audioDisplayName(prefix: String, timeMs: Long, extension: String = "wav"): String {
        val base = sanitizeNamePart(prefix, "huabi-audio", 36)
        return "${base}_$timeMs.${sanitizeExtension(extension, "wav")}"
    }

    private fun sanitizeExtension(raw: String?, fallback: String): String {
        val ext = raw.orEmpty().trim().trimStart('.').lowercase(Locale.ROOT)
        return if (ext.length in 2..5 && ext.all { it.isLetterOrDigit() }) ext else fallback
    }
}

/**
 * Thin, failure-safe facade over [MediaSaver] used by the reader, news reader
 * and emulator. Every call returns a [MediaSaveOutcome] so screens can show
 * localized success/failure feedback without try/catch noise.
 */
object MediaSaveSupport {

    /** True only for [MediaSaver.SaveResult.Success]. */
    fun saveResultSucceeded(result: MediaSaver.SaveResult): Boolean = result.isSuccess

    /**
     * Synthesizes [text] with the device voice in [lang] and saves the WAV to
     * the user's audio collection. The temporary synthesis file is always
     * removed once the save finishes.
     */
    suspend fun saveSpeechAudio(
        context: Context,
        text: String,
        lang: SourceLangId,
        fileNamePrefix: String,
        displayPrefix: String = fileNamePrefix,
    ): MediaSaveOutcome {
        val clean = text.trim()
        if (clean.isEmpty()) return MediaSaveOutcome.EMPTY_TEXT
        val appCtx = context.applicationContext
        val safePrefix = MediaSaveFiles.sanitizeNamePart(fileNamePrefix, "huabi-speech", 32)
        val file = try {
            MediaSaver.synthesizeSpeechToAudioFile(appCtx, clean, lang, safePrefix)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } ?: return MediaSaveOutcome.VOICE_UNAVAILABLE
        return try {
            val ext = MediaSaveFiles.extensionFor(file.name, "wav")
            val displayName = MediaSaveFiles.audioDisplayName(displayPrefix, System.currentTimeMillis(), ext)
            val result = MediaSaver.saveAudioFile(appCtx, file, MediaSaveFiles.audioMimeTypeFor(file.name), displayName)
            if (saveResultSucceeded(result)) MediaSaveOutcome.SAVED else MediaSaveOutcome.FAILED
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            MediaSaveOutcome.FAILED
        } finally {
            runCatching { file.delete() }
        }
    }

    /** Saves a bitmap as a PNG through [MediaSaver.saveImage]. */
    suspend fun saveBitmapImage(
        context: Context,
        bitmap: Bitmap,
        displayPrefix: String,
    ): MediaSaveOutcome {
        val appCtx = context.applicationContext
        val displayName = MediaSaveFiles.imageDisplayName(
            displayPrefix,
            pageNumber = 0,
            extension = "png",
            timeMs = System.currentTimeMillis(),
        )
        return try {
            val result = MediaSaver.saveImage(appCtx, bitmap, displayName)
            if (saveResultSucceeded(result)) MediaSaveOutcome.SAVED else MediaSaveOutcome.FAILED
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            MediaSaveOutcome.FAILED
        }
    }

    /** Saves an existing image file (for example a rendered page or manga page) without re-encoding. */
    suspend fun saveImageFileCopy(
        context: Context,
        source: File,
        displayPrefix: String,
        pageNumber: Int = 0,
    ): MediaSaveOutcome {
        if (!source.isFile) return MediaSaveOutcome.FAILED
        val appCtx = context.applicationContext
        val ext = MediaSaveFiles.extensionFor(source.name, "png")
        val displayName = MediaSaveFiles.imageDisplayName(displayPrefix, pageNumber, ext, System.currentTimeMillis())
        return try {
            val result = MediaSaver.saveImageFile(
                appCtx,
                source,
                displayName,
                MediaSaveFiles.imageMimeTypeFor(source.name),
            )
            if (saveResultSucceeded(result)) MediaSaveOutcome.SAVED else MediaSaveOutcome.FAILED
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            MediaSaveOutcome.FAILED
        }
    }

    /**
     * Resolves the current page of an image/CBZ/PDF book and saves its image
     * file. The page renderer is called on IO so the reading UI never blocks.
     */
    suspend fun saveDocumentPageImage(
        context: Context,
        document: BookDocument,
        pageIndex: Int,
        displayPrefix: String,
    ): MediaSaveOutcome {
        val image = withContext(Dispatchers.IO) {
            runCatching { document.page(pageIndex) }.getOrNull()
        } as? BookPage.Image ?: return MediaSaveOutcome.FAILED
        val source = image.imagePath.takeIf { it.isNotBlank() }?.let(::File)
            ?: return MediaSaveOutcome.FAILED
        return saveImageFileCopy(
            context = context,
            source = source,
            displayPrefix = displayPrefix,
            pageNumber = pageIndex + 1,
        )
    }

    fun imageOutcomeMessage(outcome: MediaSaveOutcome): Int = when (outcome) {
        MediaSaveOutcome.SAVED -> R.string.media_save_image_done
        else -> R.string.media_save_image_failed
    }

    fun audioOutcomeMessage(outcome: MediaSaveOutcome): Int = when (outcome) {
        MediaSaveOutcome.SAVED -> R.string.media_save_audio_done
        MediaSaveOutcome.EMPTY_TEXT -> R.string.media_save_audio_no_text
        MediaSaveOutcome.VOICE_UNAVAILABLE -> R.string.media_save_audio_no_voice
        MediaSaveOutcome.FAILED -> R.string.media_save_audio_failed
    }
}
