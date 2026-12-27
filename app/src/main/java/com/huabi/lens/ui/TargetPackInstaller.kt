package com.huabi.lens.ui

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.huabi.lens.R
import com.huabi.lens.preloadMlKitFallbackModels
import com.huabi.lens.translation.bergamot.BergamotWarmup
import com.huabi.lens.language.DownloadProgress
import com.huabi.lens.language.InstallResult
import com.huabi.lens.language.LanguagePackCatalogLoader
import com.huabi.lens.language.LanguagePackStore
import com.huabi.lens.translation.llm.humanSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val TAG = "TargetPackInstaller"

/** Typed reason a pack/model load step failed; never shown to the user as-is. */
internal enum class PackOperationFailure {
    DOWNLOAD_FAILED,
    PACK_MISSING,
    PACK_CORRUPT,
    TOKENIZER_INIT_FAILED,
    MODEL_LOAD_FAILED,
}

/** Carries a user-safe failure kind while keeping the raw detail for logs. */
internal class PackOperationException(
    val failure: PackOperationFailure,
    detail: String,
    cause: Throwable? = null,
) : Exception(detail, cause)

/**
 * Minimal progress surface used by the installer and the picker's source-load
 * flow. Legacy View hosts adapt an [OverlayProgress] through
 * [OverlayProgressHandle]; the Compose retro picker drives its own state, so
 * the download/preload state machine stays shared and unchanged.
 */
interface PickerProgressHandle {
    fun setMessage(message: String)
    fun setProgress(percent: Int)
    fun setIndeterminate(indeterminate: Boolean)
    fun dismiss()
}

/** Adapts an [OverlayProgress] (View/Activity/workspace host) to [PickerProgressHandle]. */
internal class OverlayProgressHandle(
    private val dialog: OverlayProgress,
) : PickerProgressHandle {
    override fun setMessage(message: String) = dialog.setMessage(message)
    override fun setProgress(percent: Int) = dialog.setProgress(percent)
    override fun setIndeterminate(indeterminate: Boolean) = dialog.setIndeterminate(indeterminate)
    override fun dismiss() = dialog.dismiss()
}

/** Determinate Bergamot warm-up progress, mirroring the OverlayProgress helper. */
internal fun PickerProgressHandle.showBergamotWarmupProgress(
    context: Context,
    index: Int,
    count: Int,
    received: Long,
    total: Long,
) {
    setIndeterminate(false)
    setProgress(if (total > 0) ((received * 100L) / total).toInt() else 0)
    setMessage(
        if (count > 1) {
            context.getString(
                R.string.bergamot_warmup_downloading_multi,
                index, count, humanSize(context, received), humanSize(context, total),
            )
        } else {
            context.getString(
                R.string.bergamot_warmup_downloading,
                humanSize(context, received), humanSize(context, total),
            )
        },
    )
}

/** Determinate OCR-recognizer download progress, mirroring the OverlayProgress helper. */
internal fun PickerProgressHandle.showOcrDownloadProgress(
    context: Context,
    received: Long,
    total: Long,
) {
    setIndeterminate(false)
    setProgress(if (total > 0) ((received * 100L) / total).toInt() else 0)
    setMessage(
        context.getString(
            R.string.lang_setup_downloading_ocr_model,
            humanSize(context, received), humanSize(context, total),
        ),
    )
}

/**
 * Downloads the target-gloss pack (if the catalog has one and it isn't
 * installed yet) plus the ML Kit translation models needed for a given
 * source → target pair, streaming progress through [InstallerUi] (or the
 * Compose callbacks below); on completion calls [installAndLoad]'s `onSuccess`
 * callback on the main thread.
 *
 * Host-agnostic: the Activity hosts ([LanguageSetupActivity]'s target list,
 * [com.huabi.lens.MainActivity]'s welcome Continue) use the
 * (activity, scope) constructor — bit-for-bit the old behavior — while the
 * floating workspace supplies its own in-window [InstallerUi], and the Compose
 * picker supplies Compose progress callbacks. The helper intentionally does
 * NOT write [com.huabi.lens.Prefs.targetLang] — the caller is responsible for
 * committing prefs and deciding what to do next (finish activity vs. advance
 * onboarding vs. dismiss the workspace).
 *
 * Cancellation is silent — if the user cancels the progress popup, the job
 * is cancelled, the popup dismisses, and no callback fires. Errors surface
 * via the host's error callback; the caller's onSuccess simply doesn't fire.
 */
class TargetPackInstaller internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val host: Host,
) {
    /** Internal host seam unifying the legacy [InstallerUi] and Compose callbacks. */
    internal interface Host {
        fun progress(title: String, onDismiss: (DismissReason) -> Unit): PickerProgressHandle
        fun error(reason: String)
        fun toast(text: String)
    }

    /** The host seam: progress/error surfaces for the install flow. */
    interface InstallerUi {
        /** Progress popup; [onDismiss] must cancel the in-flight install. */
        fun progress(title: String, onDismiss: (DismissReason) -> Unit): OverlayProgress
        fun error(reason: String)
        fun toast(text: String)
    }

    /** Legacy View hosts (workspace and pre-Compose callers). */
    constructor(context: Context, scope: CoroutineScope, ui: InstallerUi) : this(
        context,
        scope,
        object : Host {
            override fun progress(
                title: String,
                onDismiss: (DismissReason) -> Unit,
            ): PickerProgressHandle = OverlayProgressHandle(ui.progress(title, onDismiss))
            override fun error(reason: String) = ui.error(reason)
            override fun toast(text: String) = ui.toast(text)
        },
    )

    /** Activity-host behavior, unchanged: OverlayProgress rides the
     *  foreground activity's decor, errors are an AlertDialog, toasts are
     *  plain toasts. */
    constructor(activity: Activity, scope: CoroutineScope) : this(
        activity,
        scope,
        object : InstallerUi {
            override fun progress(
                title: String,
                onDismiss: (DismissReason) -> Unit,
            ): OverlayProgress =
                OverlayProgress.Builder(activity)
                    .setTitle(title)
                    .setOnDismiss(onDismiss)
                    .show()

            override fun error(reason: String) {
                AlertDialog.Builder(activity)
                    .setTitle(R.string.lang_download_error_title)
                    .setMessage(reason)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }

            override fun toast(text: String) {
                Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
            }
        },
    )

    /** Compose host: progress is rendered by the caller's Compose state and
     *  [onProgress] must return a handle tied to that state. */
    constructor(
        context: Context,
        scope: CoroutineScope,
        onProgress: (title: String, onDismiss: (DismissReason) -> Unit) -> PickerProgressHandle,
        onError: (String) -> Unit,
        onToast: (String) -> Unit,
    ) : this(
        context,
        scope,
        object : Host {
            override fun progress(
                title: String,
                onDismiss: (DismissReason) -> Unit,
            ): PickerProgressHandle = onProgress(title, onDismiss)
            override fun error(reason: String) = onError(reason)
            override fun toast(text: String) = onToast(text)
        },
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeJob: Job? = null

    fun installAndLoad(
        sourceLangCode: String,
        targetCode: String,
        onSuccess: () -> Unit,
        /** Always called once when the attempt settles (success, error or cancel), on the main thread. */
        onFinished: (() -> Unit)? = null,
    ) {
        // Single-flight: if an install is already in progress (or still
        // cancelling), ignore the re-entry. Protects against rapid double-taps
        // on the welcome page's Continue button (the install dialog's scrim
        // blocks most but not all double-taps in-frame) and similarly for
        // picker rows.
        if (activeJob?.isCompleted == false) return
        var finished = false
        fun settle() {
            if (finished) return
            finished = true
            if (onFinished != null) mainHandler.post { onFinished() }
        }

        val targetName = Locale.forLanguageTag(targetCode).getDisplayLanguage(Locale.getDefault())
            .replaceFirstChar { it.uppercase(Locale.getDefault()) }
        val needsTargetPack = targetCode != "en"
            && LanguagePackCatalogLoader.entryForKey(context, "target-$targetCode") != null
            && !LanguagePackStore.isTargetInstalled(context, targetCode)

        val dialog = host.progress(targetName) { activeJob?.cancel() }

        if (needsTargetPack) {
            dialog.setMessage(context.getString(R.string.install_downloading_definitions))
            dialog.setProgress(0)
            val job = scope.launch(start = CoroutineStart.LAZY) {
                val result = LanguagePackStore.installTarget(
                    context.applicationContext, targetCode
                ) { progress ->
                    if (progress is DownloadProgress.Downloading && progress.totalBytes > 0) {
                        val pct = (progress.bytesReceived * 100L / progress.totalBytes).toInt()
                        mainHandler.post {
                            dialog.setProgress(pct)
                            dialog.setMessage(
                                context.getString(
                                    R.string.install_downloading_definitions_with_bytes,
                                    humanSize(context, progress.bytesReceived),
                                    humanSize(context, progress.totalBytes)
                                )
                            )
                        }
                    }
                }
                when (result) {
                    is InstallResult.Success -> {
                        mainHandler.post {
                            dialog.setMessage(context.getString(R.string.lang_setup_preloading_message))
                            dialog.setIndeterminate(true)
                        }
                        runLoadThenFinish(dialog, sourceLangCode, targetCode, onSuccess)
                    }
                    is InstallResult.Failed -> {
                        Log.w(TAG, "target pack install failed for $targetCode: ${result.reason}", result.cause)
                        dialog.dismiss()
                        host.error(context.getString(R.string.lang_download_error_title))
                    }
                    is InstallResult.Cancelled -> dialog.dismiss()
                }
            }
            trackActiveJob(job) { settle() }
        } else {
            dialog.setMessage(context.getString(R.string.install_downloading_translation_model))
            dialog.setIndeterminate(true)
            val job = scope.launch(start = CoroutineStart.LAZY) {
                runLoadThenFinish(dialog, sourceLangCode, targetCode, onSuccess)
            }
            trackActiveJob(job) { settle() }
        }
    }

    private fun trackActiveJob(job: Job, finish: () -> Unit) {
        activeJob = job
        job.invokeOnCompletion {
            mainHandler.post { if (activeJob === job) activeJob = null }
            finish()
        }
        job.start()
    }

    fun cancel() {
        activeJob?.cancel()
    }

    private suspend fun runLoadThenFinish(
        dialog: PickerProgressHandle,
        sourceLangCode: String,
        targetCode: String,
        onSuccess: () -> Unit,
    ) {
        try {
            // Best-effort: a failed ML Kit fallback download must not block the
            // language — the gloss pack is already installed and the online /
            // on-device backends don't need ML Kit. See [preloadMlKitFallbackModels].
            val mlKitReady = withContext(Dispatchers.IO) {
                // Prefer Bergamot (the default offline tier): download its model
                // for this pair and skip ML Kit on success. Falls back to ML Kit
                // for unsupported pairs / download failures.
                val warmed = BergamotWarmup.ensureForPair(
                    context, sourceLangCode, targetCode
                ) { i, n, recv, total ->
                    mainHandler.post {
                        dialog.showBergamotWarmupProgress(context, i, n, recv, total)
                    }
                }
                if (warmed) true
                else preloadMlKitFallbackModels(sourceLangCode, targetCode)
            }
            dialog.dismiss()
            if (!mlKitReady) {
                host.toast(context.getString(R.string.lang_setup_offline_model_unavailable))
            }
            onSuccess()
        } catch (_: kotlin.coroutines.cancellation.CancellationException) {
            // User tapped Cancel - dialog already dismissed, silent.
        } catch (e: Exception) {
            Log.e(TAG, "translation model preload failed for $sourceLangCode -> $targetCode", e)
            dialog.dismiss()
            host.error(context.getString(R.string.lang_setup_offline_model_unavailable))
        }
    }
}
