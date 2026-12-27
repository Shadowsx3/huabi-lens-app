package com.huabi.lens.ui.reader

import android.content.Context
import android.net.Uri
import com.huabi.lens.reader.BookMeta
import com.huabi.lens.reader.ImportCancelledException
import com.huabi.lens.reader.ImportObserver
import com.huabi.lens.reader.ReaderLibrary
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Thin import wrapper over [ReaderLibrary]'s observer API. Progress is
 * reported as a 0..1 fraction, or null when the total size is unknown
 * (`bytesTotal < 0`), and cancellation is polled cooperatively by the core
 * through [ImportObserver.isCancelled]. Failures include a short
 * human-readable reason for notices.
 */
object ReaderImportBridge {

    /** Fraction for a progress callback, or null when total bytes are unknown. */
    fun progressFraction(bytesDone: Long, bytesTotal: Long): Float? {
        if (bytesTotal <= 0L) return null
        return (bytesDone.toDouble() / bytesTotal.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    fun isCancelled(result: Result<BookMeta>?): Boolean {
        val error = result?.exceptionOrNull() ?: return false
        return error is ImportCancelledException || error is CancellationException
    }

    fun failureReason(result: Result<BookMeta>?): String? {
        val throwable = result?.exceptionOrNull() ?: return null
        val message = throwable.message?.trim().orEmpty()
        if (message.isEmpty()) return null
        return message.take(140)
    }

    suspend fun importUri(
        ctx: Context,
        uri: Uri,
        onProgress: ((Float?) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): Result<BookMeta> {
        val observer = object : ImportObserver {
            override fun onProgress(bytesDone: Long, bytesTotal: Long) {
                onProgress?.invoke(progressFraction(bytesDone, bytesTotal))
            }

            override fun isCancelled(): Boolean = isCancelled()
        }
        return try {
            ReaderLibrary.importUri(ctx, uri, observer = observer)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun importFolder(
        ctx: Context,
        dir: File,
        onProgress: ((Float?) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): Result<BookMeta> {
        val observer = object : ImportObserver {
            override fun onProgress(bytesDone: Long, bytesTotal: Long) {
                onProgress?.invoke(progressFraction(bytesDone, bytesTotal))
            }

            override fun isCancelled(): Boolean = isCancelled()
        }
        return try {
            ReaderLibrary.importFolder(ctx, dir, observer = observer)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
}
