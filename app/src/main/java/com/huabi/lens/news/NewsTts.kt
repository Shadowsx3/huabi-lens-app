package com.huabi.lens.news

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.tts.ttsLocaleFor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** Result of one sentence utterance. */
sealed interface NewsTtsOutcome {
    /** The utterance finished (or the text had nothing to say). */
    data object Spoken : NewsTtsOutcome

    /** No usable on-device speech engine is installed or enabled. */
    data object Unavailable : NewsTtsOutcome

    /** The engine has no voice for the article language. */
    data object LanguageUnsupported : NewsTtsOutcome

    /** Synthesis failed, timed out or was stopped before finishing. */
    data object Error : NewsTtsOutcome
}

/**
 * Self-contained on-device read-aloud helper for the news reader.
 *
 * Uses the platform [TextToSpeech] engine directly (no network, no new
 * dependency, no coupling to the capture pipeline's playback state) and
 * exposes one utterance at a time. The reader calls [speak] per sentence in a
 * loop of its own, which gives sentence highlighting, sentence-level
 * pause/resume and adjustable rate (0.5x to 2.0x) without needing a streaming
 * audio pipeline. All calls must come from the main thread (the ViewModel
 * launches on `Dispatchers.Main`); callbacks from the TTS binder thread only
 * complete the pending utterance deferred.
 *
 * A clean seam for the main agent: if read-aloud should instead share the
 * capture screen's voice selection or cloud/local recordings, replace this
 * class behind a small interface in the ViewModel; nothing in the data layer
 * depends on it.
 */
class NewsTtsPlayer(context: Context) {

    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var failed = false
    private var initLatch: CompletableDeferred<Boolean>? = null
    private var active: CompletableDeferred<Boolean>? = null
    private var activeId: String? = null
    private var activeRange: ((Int, Int) -> Unit)? = null
    private var activeRangeOffset: Int = 0
    private var sequence = 0
    private var languageTag: String? = null

    private fun isMainThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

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
                    complete(utteranceId, true)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    complete(utteranceId, false)
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    complete(utteranceId, false)
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    complete(utteranceId, false)
                }

                /**
                 * Character range of the text currently being spoken
                 * (API 26+). Engines are free not to call this: when they do
                 * not, the reader simply keeps sentence-level highlighting.
                 * Delivered on the main thread so the caller can update UI
                 * state directly; stale ids from a previous utterance are
                 * dropped.
                 */
                override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                    val id = activeId
                    if (id == null || (utteranceId != null && utteranceId != id)) return
                    val callback = activeRange ?: return
                    val shift = activeRangeOffset
                    mainHandler.post {
                        if (activeId == id && activeRange === callback) {
                            callback(start + shift, end + shift)
                        }
                    }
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

    private fun complete(utteranceId: String?, success: Boolean) {
        val id = activeId
        if (utteranceId != null && id != null && utteranceId != id) return
        active?.complete(success)
    }

    /**
     * Speak [text] in [lang] at [rate] (1.0 is normal) and suspend until the
     * utterance finishes, fails, is stopped via [stop], or times out.
     *
     * [onRange], when supplied, receives the character range of the text
     * currently being spoken (from [UtteranceProgressListener.onRangeStart],
     * API 26+), with offsets into the original [text] (leading whitespace
     * shifted back in). It is called on the main thread and only while this
     * utterance is the active one. Engines that do not report ranges never
     * invoke it; callers keep sentence-level highlighting in that case.
     */
    suspend fun speak(
        text: String,
        lang: SourceLangId,
        rate: Float = 1.0f,
        onRange: ((start: Int, end: Int) -> Unit)? = null,
    ): NewsTtsOutcome = withContext(Dispatchers.Main) {
        val leading = text.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext NewsTtsOutcome.Spoken
        val engine = ensureEngine() ?: return@withContext NewsTtsOutcome.Unavailable
        val locale = localeFor(lang)
        val tag = locale.toLanguageTag()
        if (languageTag != tag) {
            val support = try {
                engine.setLanguage(locale)
            } catch (e: Exception) {
                TextToSpeech.LANG_NOT_SUPPORTED
            }
            if (support == TextToSpeech.LANG_MISSING_DATA || support == TextToSpeech.LANG_NOT_SUPPORTED) {
                return@withContext NewsTtsOutcome.LanguageUnsupported
            }
            languageTag = tag
        }
        val id = "news-tts-${++sequence}"
        val deferred = CompletableDeferred<Boolean>()
        active = deferred
        activeId = id
        activeRange = onRange
        activeRangeOffset = leading
        val queued = try {
            engine.setSpeechRate(rate.coerceIn(0.5f, 2.0f))
            engine.setPitch(1.0f)
            engine.speak(clean, TextToSpeech.QUEUE_FLUSH, Bundle(), id)
        } catch (e: Exception) {
            TextToSpeech.ERROR
        }
        if (queued == TextToSpeech.ERROR) {
            if (active === deferred) {
                active = null
                activeId = null
                activeRange = null
            }
            return@withContext NewsTtsOutcome.Error
        }
        // Slow playback needs proportionally more time: a 0.7x voice takes
        // ~1/0.7 longer per character, and long sentences otherwise timed out
        // mid-utterance and stopped the whole article.
        val rateScale = 1f / rate.coerceIn(0.5f, 2.0f)
        val budget = ((12_000L + clean.length * 220L) * rateScale).toLong().coerceAtMost(300_000L)
        val ok = try {
            withTimeoutOrNull(budget) { deferred.await() } ?: false
        } finally {
            if (active === deferred) {
                active = null
                activeId = null
                activeRange = null
            }
        }
        if (ok) NewsTtsOutcome.Spoken else NewsTtsOutcome.Error
    }

    /** Stop the current utterance immediately; a pending [speak] returns Error. */
    fun stop() {
        val block: () -> Unit = {
            active?.complete(false)
            active = null
            activeId = null
            activeRange = null
            tts?.let { engine -> runCatching { engine.stop() } }
        }
        if (isMainThread()) block() else mainHandler.post(block)
    }

    /** Stop and shut the engine down. Call from the ViewModel's onCleared. */
    fun release() {
        val block: () -> Unit = {
            active?.complete(false)
            active = null
            activeId = null
            activeRange = null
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
            // Thai voices are region-tagged th-TH; keep news read-aloud on the
            // same locale the shared engine uses.
            else -> ttsLocaleFor(lang)
        }
    }
}
