package com.huabi.lens.ui.reader

import android.content.Context
import com.huabi.lens.reader.ReaderLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Fire-and-forget progress writer on an application-scoped IO scope. Used by
 * the debounced page-change save, the on-stop signal and the reader dispose
 * fallback so progress is never lost when a screen leaves composition.
 */
object ReaderProgressWriter {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun saveNow(ctx: Context, bookId: String, page: Int): Boolean {
        val appCtx = ctx.applicationContext
        return runCatching {
            ReaderLibrary.updateProgress(appCtx, bookId, page)
        }.getOrDefault(false)
    }

    fun saveAsync(ctx: Context, bookId: String, page: Int) {
        val appCtx = ctx.applicationContext
        scope.launch {
            runCatching { ReaderLibrary.updateProgress(appCtx, bookId, page) }
        }
    }

    /**
     * Persists an exact position (page + in-page scroll fraction + layout)
     * both to the fast reader prefs (immediately, for a quick close/reopen)
     * and to the library's lastPage used by the bookshelf.
     */
    fun savePositionAsync(
        ctx: Context,
        bookId: String,
        page: Int,
        fraction: Float,
        layout: ReaderPdfLayout,
    ) {
        val appCtx = ctx.applicationContext
        ReaderPrefs(appCtx).savePosition(bookId, page, fraction, layout)
        scope.launch {
            runCatching { ReaderLibrary.updateProgress(appCtx, bookId, page) }
        }
    }
}
