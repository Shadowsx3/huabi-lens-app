package com.huabi.lens.media

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import com.huabi.lens.R
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.tts.TtsEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * UI-facing convenience layer over [MediaSaver]: the exact save/share flows
 * the result, capture and word-detail surfaces offer, each returning an
 * [Outcome] that already carries the localized feedback message
 * (`media_*` strings, existing `tts_error_*` strings). Surface code only
 * decides which flow to run, guards double taps, and calls [showToast]
 * unless the outcome is [Outcome.Shared] (the share sheet is its own
 * feedback).
 */
object MediaExport {

    sealed interface Outcome {
        /** File stored in shared storage; [path] is the readable display path. */
        data class Saved(val path: String, @StringRes val messageRes: Int) : Outcome

        /** The system share sheet was opened. */
        object Shared : Outcome

        /** Nothing was saved/shared; [messageRes] explains why to the user. */
        data class Failed(@StringRes val messageRes: Int, val args: List<Any> = emptyList()) : Outcome
    }

    /** Save a capture screenshot (JPEG/PNG/WebP file) to `Pictures/Huabi Lens`. */
    suspend fun saveImageFromFile(
        context: Context,
        source: File,
        prefix: String = "huabi-image",
    ): Outcome {
        val appCtx = context.applicationContext
        if (!source.isFile || source.length() <= 0L) {
            return Outcome.Failed(R.string.media_save_no_image)
        }
        val mime = withContext(Dispatchers.IO) { MediaNaming.imageMimeForFile(source) }
        val ext = mime?.let(MediaNaming::extensionForMime) ?: "jpg"
        val name = MediaNaming.mediaDisplayName(prefix, ext)
        return when (val result = MediaSaver.saveImageFile(appCtx, source, name, mime)) {
            is MediaSaver.SaveResult.Success ->
                Outcome.Saved(result.displayPath, R.string.media_saved_image)
            is MediaSaver.SaveResult.Failure ->
                Outcome.Failed(R.string.media_save_failed)
        }
    }

    /** Synthesize [text] in [lang] and save the WAV to `Music/Huabi Lens`. */
    suspend fun saveSpeechFromText(
        context: Context,
        text: String,
        lang: SourceLangId,
        prefix: String = "huabi-speech",
    ): Outcome {
        val appCtx = context.applicationContext
        val clean = text.trim()
        if (clean.isEmpty()) return Outcome.Failed(R.string.media_tts_no_text)
        val temp = MediaSaver.synthesizeSpeechToAudioFile(appCtx, clean, lang, prefix)
            ?: return speechFailure(appCtx, lang)
        return try {
            saveSpeechFile(appCtx, temp, prefix)
        } finally {
            temp.delete()
        }
    }

    /** Synthesize the word's pronunciation and save the WAV to `Music/Huabi Lens`. */
    suspend fun saveWordAudio(
        context: Context,
        written: String,
        reading: String?,
        lang: SourceLangId,
        prefix: String = "huabi-word",
    ): Outcome {
        val appCtx = context.applicationContext
        val word = written.trim()
        if (word.isEmpty()) return Outcome.Failed(R.string.media_tts_no_text)
        val temp = MediaSaver.synthesizeWordAudioFile(appCtx, word, reading, lang, prefix)
            ?: return speechFailure(appCtx, lang)
        return try {
            saveSpeechFile(appCtx, temp, prefix)
        } finally {
            temp.delete()
        }
    }

    private suspend fun saveSpeechFile(context: Context, temp: File, prefix: String): Outcome {
        val name = MediaNaming.mediaDisplayName(prefix, "wav")
        return when (val result = MediaSaver.saveAudioFile(context, temp, "audio/wav", name)) {
            is MediaSaver.SaveResult.Success ->
                Outcome.Saved(result.displayPath, R.string.media_saved_audio)
            is MediaSaver.SaveResult.Failure ->
                Outcome.Failed(R.string.media_save_failed)
        }
    }

    /** Open the share sheet for a capture image (via FileProvider). */
    suspend fun shareImageFile(
        context: Context,
        source: File,
        chooserTitle: String,
    ): Outcome {
        if (!source.isFile || source.length() <= 0L) {
            return Outcome.Failed(R.string.media_save_no_image)
        }
        val appCtx = context.applicationContext
        val mime = withContext(Dispatchers.IO) { MediaNaming.imageMimeForFile(source) } ?: "image/jpeg"
        val shared = MediaSaver.shareFile(context, source, mime, chooserTitle, "huabi-share")
        return if (shared) Outcome.Shared else Outcome.Failed(R.string.media_share_failed)
    }

    /** Synthesize [text] in [lang] and open the share sheet for the WAV. */
    suspend fun shareSpeechFromText(
        context: Context,
        text: String,
        lang: SourceLangId,
        chooserTitle: String,
        prefix: String = "huabi-speech",
    ): Outcome {
        val appCtx = context.applicationContext
        val clean = text.trim()
        if (clean.isEmpty()) return Outcome.Failed(R.string.media_tts_no_text)
        val temp = MediaSaver.synthesizeSpeechToAudioFile(appCtx, clean, lang, prefix)
            ?: return speechFailure(appCtx, lang)
        val shared = MediaSaver.shareFile(context, temp, "audio/wav", chooserTitle, "huabi-speech")
        if (shared) return Outcome.Shared
        temp.delete()
        return Outcome.Failed(R.string.media_share_failed)
    }

    /** Show the localized feedback for [outcome]; [Outcome.Shared] is silent. */
    fun showToast(context: Context, outcome: Outcome) {
        val text = when (outcome) {
            is Outcome.Saved -> context.getString(outcome.messageRes, outcome.path)
            is Outcome.Failed -> if (outcome.args.isEmpty()) {
                context.getString(outcome.messageRes)
            } else {
                context.getString(outcome.messageRes, *outcome.args.toTypedArray())
            }
            Outcome.Shared -> return
        }
        Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
    }

    /** Distinguish "no engine" from "engine can't speak this language" the
     *  same way the existing speech controls do. */
    private suspend fun speechFailure(context: Context, lang: SourceLangId): Outcome.Failed {
        val available = try {
            TtsEngine.isEngineAvailable(context)
        } catch (_: Throwable) {
            false
        }
        return if (!available) {
            Outcome.Failed(R.string.tts_error_no_engine)
        } else {
            Outcome.Failed(R.string.tts_error_lang_unsupported, listOf(lang.displayName()))
        }
    }
}
