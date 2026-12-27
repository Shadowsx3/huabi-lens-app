package com.huabi.lens.reader.library

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Persistence for user-managed library metadata (renames, folders, tags).
 *
 * Stored in `filesDir/reader_library_meta.json`, separate from the engine's
 * `reader_library.json`, and written through a temp file + rename under a
 * single lock. Corrupt or unreadable files are treated as empty and are
 * replaced by the next successful write; loads never throw.
 */
object LibraryMetaStore {
    const val FILE_NAME = "reader_library_meta.json"

    private val lock = Any()

    private fun appCtx(ctx: Context): Context = ctx.applicationContext ?: ctx

    fun file(ctx: Context): File = File(appCtx(ctx).filesDir, FILE_NAME)

    /** Blocking load for IO threads: returns normalized metadata, or empty on any failure. */
    fun loadBlocking(ctx: Context): LibraryManagement = synchronized(lock) {
        try {
            readLocked(file(ctx))
        } catch (e: Exception) {
            LibraryManagement()
        }
    }

    /**
     * Blocking atomic read-modify-write for IO threads. Returns the normalized
     * metadata that was actually persisted, or a failure when writing failed
     * (the previous file is left intact).
     */
    fun updateBlocking(
        ctx: Context,
        transform: (LibraryManagement) -> LibraryManagement,
    ): Result<LibraryManagement> = synchronized(lock) {
        try {
            val target = file(ctx)
            val current = readLocked(target)
            val next = transform(current)
            val encoded = LibraryMetaCodec.encode(next)
            writeAtomically(target, encoded)
            Result.success(LibraryMetaCodec.decode(encoded))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /** Blocking whole-state replace for IO threads. */
    fun replaceBlocking(ctx: Context, management: LibraryManagement): Result<LibraryManagement> =
        updateBlocking(ctx) { management }

    /**
     * Blocking cleanup used when a book is removed from the library. Removes
     * only that book's metadata; folders stay. Returns true when a record was
     * removed and written. Never throws.
     */
    fun cleanupBookBlocking(ctx: Context, bookId: String): Boolean = synchronized(lock) {
        if (!LibraryMetadataRules.isValidId(bookId)) return@synchronized false
        try {
            val target = file(ctx)
            if (!target.isFile) return@synchronized false
            val current = readLocked(target)
            if (!current.books.containsKey(bookId)) return@synchronized false
            val next = LibraryMetadataOps.removeBook(current, bookId)
            writeAtomically(target, LibraryMetaCodec.encode(next))
            true
        } catch (t: Throwable) {
            false
        }
    }

    suspend fun load(ctx: Context): LibraryManagement = withContext(Dispatchers.IO) {
        loadBlocking(ctx)
    }

    suspend fun replace(ctx: Context, management: LibraryManagement): Result<LibraryManagement> =
        withContext(Dispatchers.IO) {
            replaceBlocking(ctx, management)
        }

    suspend fun update(
        ctx: Context,
        transform: (LibraryManagement) -> LibraryManagement,
    ): Result<LibraryManagement> = withContext(Dispatchers.IO) {
        updateBlocking(ctx, transform)
    }

    suspend fun cleanupBook(ctx: Context, bookId: String): Boolean = withContext(Dispatchers.IO) {
        cleanupBookBlocking(ctx, bookId)
    }

    private fun readLocked(target: File): LibraryManagement {
        if (!target.isFile) return LibraryManagement()
        val raw = try {
            target.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return LibraryManagement()
        }
        return LibraryMetaCodec.decode(raw)
    }

    private fun writeAtomically(target: File, text: String) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(target.absolutePath + ".tmp")
        try {
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (t: Throwable) {
            runCatching { tmp.delete() }
            throw t
        }
    }
}
