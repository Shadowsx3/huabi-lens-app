package com.huabi.lens.ui.reader

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.huabi.lens.Prefs
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.tts.ttsLocaleFor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * On-device Android [TextToSpeech] speaker for the reader. Reports exact
 * spoken character ranges through [UtteranceProgressListener.onRangeStart]
 * (API 26+) for karaoke highlighting and requests transient audio focus.
 * Read-aloud is an explicit media action, so it is not blocked by a silent
 * ringer mode (a learner may have the phone on silent while studying).
 * Releases the engine on [release].
 */
class ReaderNewsTtsSpeaker(context: Context) : ReaderTtsSpeaker {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var failed = false
    private var initLatch: CompletableDeferred<Boolean>? = null
    private var active: CompletableDeferred<ReaderTtsOutcome>? = null
    private var activeId: String? = null
    private var activeRange: ((IntRange) -> Unit)? = null
    private var sequence = 0
    private var languageTag: String? = null
    private var focusRequest: AudioFocusRequest? = null
    private var hasFocus = false

    private fun isMainThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    private fun postMain(block: () -> Unit) {
        if (isMainThread()) block() else mainHandler.post(block)
    }

    private fun audioManager(): AudioManager? =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private fun requestFocus(): Boolean {
        val am = audioManager() ?: return true
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener { change ->
                        if (change == AudioManager.AUDIOFOCUS_LOSS ||
                            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                        ) {
                            postMain { stopInternal(ReaderTtsOutcome.FocusLost) }
                        }
                    }
                    .build()
                focusRequest = request
                hasFocus = am.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                @Suppress("DEPRECATION")
                hasFocus = am.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
            hasFocus
        } catch (_: Throwable) {
            true
        }
    }

    private fun abandonFocus() {
        if (!hasFocus) return
        hasFocus = false
        val am = audioManager() ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        }
        focusRequest = null
    }

    private suspend fun ensureEngine(): TextToSpeech? {
        if (failed) return null
        if (ready) return tts
        val latch: CompletableDeferred<Boolean>
        val existing = initLatch
        if (existing != null) {
            latch = existing
        } else {
            val fresh = CompletableDeferred<Boolean>()
            initLatch = fresh
            latch = fresh
            val engine = TextToSpeech(appContext) { status ->
                ready = status == TextToSpeech.SUCCESS
                if (!ready) failed = true
                initLatch?.complete(ready)
            }
            tts = engine
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    complete(utteranceId, ReaderTtsOutcome.Spoken)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    complete(utteranceId, ReaderTtsOutcome.Error)
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    complete(utteranceId, ReaderTtsOutcome.Error)
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    complete(utteranceId, ReaderTtsOutcome.Error)
                }

                override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                    if (utteranceId == null || utteranceId != activeId) return
                    val listener = activeRange ?: return
                    postMain { if (utteranceId == activeId) listener(start until end) }
                }
            })
        }
        val ok = withTimeoutOrNull(INIT_TIMEOUT_MS) { latch.await() } ?: false
        if (!ok) {
            failed = true
            return null
        }
        return tts.takeIf { ready }
    }

    private fun complete(utteranceId: String?, outcome: ReaderTtsOutcome) {
        val id = activeId
        if (utteranceId != null && id != null && utteranceId != id) return
        val deferred = active
        active = null
        activeId = null
        activeRange = null
        deferred?.complete(outcome)
    }

    private fun stopInternal(outcome: ReaderTtsOutcome = ReaderTtsOutcome.Error) {
        runCatching { tts?.stop() }
        val deferred = active
        active = null
        activeId = null
        activeRange = null
        deferred?.complete(outcome)
        abandonFocus()
    }

    override suspend fun speak(
        text: String,
        langCode: String,
        rate: Float,
        onRange: (IntRange) -> Unit,
    ): ReaderTtsOutcome = withContext(Dispatchers.Main) {
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext ReaderTtsOutcome.Spoken
        val engine = ensureEngine() ?: return@withContext ReaderTtsOutcome.Unavailable
        val lang = SourceLangId.fromCode(langCode) ?: Prefs(appContext).sourceLangId
        val locale = localeFor(lang)
        val tag = locale.toLanguageTag()
        if (languageTag != tag) {
            val support = try {
                engine.setLanguage(locale)
            } catch (_: Exception) {
                TextToSpeech.LANG_NOT_SUPPORTED
            }
            if (support == TextToSpeech.LANG_MISSING_DATA || support == TextToSpeech.LANG_NOT_SUPPORTED) {
                return@withContext ReaderTtsOutcome.LanguageUnsupported
            }
            languageTag = tag
        }
        if (!requestFocus()) return@withContext ReaderTtsOutcome.FocusDenied
        val id = "reader-tts-${++sequence}"
        val deferred = CompletableDeferred<ReaderTtsOutcome>()
        active = deferred
        activeId = id
        activeRange = onRange
        val queued = try {
            engine.setSpeechRate(ReaderAudioSpeeds.clamp(rate))
            engine.setPitch(1.0f)
            engine.speak(clean, TextToSpeech.QUEUE_FLUSH, Bundle(), id)
        } catch (_: Exception) {
            TextToSpeech.ERROR
        }
        if (queued == TextToSpeech.ERROR) {
            if (active === deferred) {
                active = null
                activeId = null
                activeRange = null
            }
            abandonFocus()
            return@withContext ReaderTtsOutcome.Error
        }
        // Slower speech rates take proportionally longer; keep the utterance
        // budget in sync with the speed so a slow reading voice is not cut off.
        val rateScale = 1f / ReaderAudioSpeeds.clamp(rate)
        val budget = ((12_000L + clean.length * 260L) * rateScale).toLong().coerceAtMost(360_000L)
        val outcome = try {
            withTimeoutOrNull(budget) { deferred.await() } ?: ReaderTtsOutcome.Error
        } finally {
            if (active === deferred) {
                active = null
                activeId = null
                activeRange = null
            }
        }
        abandonFocus()
        outcome
    }

    override fun stop() {
        if (isMainThread()) stopInternal() else mainHandler.post { stopInternal() }
    }

    override fun release() {
        val block: () -> Unit = {
            stopInternal()
            tts?.let { engine ->
                runCatching { engine.stop() }
                runCatching { engine.shutdown() }
            }
            tts = null
            ready = false
            failed = false
            initLatch = null
            languageTag = null
        }
        if (isMainThread()) block() else mainHandler.post(block)
    }

    companion object {
        const val INIT_TIMEOUT_MS = 8_000L

        fun localeFor(lang: SourceLangId): Locale = when (lang) {
            SourceLangId.JA -> Locale.JAPANESE
            SourceLangId.ZH -> Locale.SIMPLIFIED_CHINESE
            SourceLangId.ZH_HANT -> Locale.TRADITIONAL_CHINESE
            SourceLangId.KO -> Locale.KOREAN
            // Thai voices are region-tagged th-TH; keep the reader on the
            // same locale the shared engine uses.
            else -> ttsLocaleFor(lang)
        }
    }
}
