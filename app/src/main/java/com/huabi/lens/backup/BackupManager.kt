package com.huabi.lens.backup

import android.content.Context
import android.net.Uri

/**
 * Local backup, export and restore centre for "Your data, yours".
 *
 * Everything stays on the device: the archive is written to the SAF [Uri]
 * the caller hands in and read back through [Context.getContentResolver].
 * No network, no accounts, and no secrets. See [BackupInventory] for the
 * exact include/exclude allowlist and [BackupEngine] for archive and
 * validation details.
 *
 * Archive: a zip with `manifest.json` (`format` = [FORMAT], `createdAt`,
 * `appVersion`, `counts`, `entries`, `totalBytes`) plus `files/...` entries
 * and `prefs/<name>.json` reader preference slices.
 *
 * Restore behaviour:
 *  - [RestoreMode.REPLACE] atomically overwrites every archived app file
 *    (SQLite main file first, stale `-journal`/`-wal`/`-shm` companions
 *    removed) and replaces only the allowlisted reader preference keys.
 *    Files on disk that are not part of the archive are left alone.
 *  - [RestoreMode.MERGE] keeps existing state and fills gaps:
 *      * `word_knowledge.json` merges with the store's own rule (stronger
 *        knowledge rank wins, equal rank defers to the newer timestamp,
 *        ties keep local), producing a "restored" entry only when the
 *        merged file differs.
 *      * `marks.json` merges by id via the store's import (bookmarks and
 *        highlights added unless the same id exists with a newer or equal
 *        `createdAt`).
 *      * `review_deck.json` merges via the review store's import: new cards
 *        are added and an existing card is replaced only when the archived
 *        copy has a strictly newer `updatedAt` (schedules travel with it).
 *      * `review_history.json`, `lookup_log.json`, `reading_stats.json`,
 *        `hidden_words.sqlite`
 *        (with its companions), `news_cache/state.json`, the reader
 *        library index files, emulator `library.json`, saves, states,
 *        dialog logs and core saves have no merge semantic in their
 *        stores, so the current file is kept when present and the archived
 *        one is restored only when missing. An archived SQLite companion
 *        is ignored whenever the current database exists.
 *      * Reader preferences: missing keys are added, existing string keys
 *        are kept, existing string sets (page bookmarks, saved words) are
 *        unioned with the archived values.
 *    In-memory study and hidden-word caches are invalidated after restore
 *    so the next read reflects the files on disk.
 *
 * Corrupt, truncated, encrypted-looking, oversized or path-traversal
 * archives fail before any existing app file is modified.
 */
object BackupManager {

    /** Manifest format version written by this build. */
    const val FORMAT = 1

    data class BackupSummary(
        val fileCount: Int,
        val bytes: Long,
        val entries: List<String>,
        val createdAt: Long,
        val appVersion: String,
    )

    data class BackupPreview(
        val format: Int,
        val createdAt: Long,
        val appVersion: String,
        val counts: Map<String, Int>,
        val bytes: Long,
        val valid: Boolean,
        val error: String? = null,
    )

    sealed interface BackupResult {
        data class Success(val summary: BackupSummary) : BackupResult
        data class Failure(val message: String) : BackupResult
    }

    sealed interface RestoreResult {
        data class Success(val restored: Int, val skipped: Int) : RestoreResult
        data class Failure(val message: String) : RestoreResult
    }

    enum class RestoreMode { MERGE, REPLACE }

    /**
     * Writes a zip archive of the user's local study, reader, news and
     * emulator-progress data to [uri]. The zip is built in a private cache
     * file first and only then copied to the SAF stream, so a failure while
     * collecting or compressing never leaves a half-written archive.
     */
    suspend fun export(context: Context, uri: Uri): BackupResult =
        BackupEngine(context).export(uri)

    /**
     * Reads and validates the archive at [uri] without changing any app
     * data. Invalid input returns `valid = false` with a friendly [BackupPreview.error].
     */
    suspend fun inspect(context: Context, uri: Uri): BackupPreview =
        BackupEngine(context).inspect(uri)

    /**
     * Validates the archive at [uri] in a staging directory and applies it
     * with [mode]. [RestoreResult.Success.restored] and
     * [RestoreResult.Success.skipped] count archive entries (files and
     * reader preference slices); their sum equals the archive's file count.
     */
    suspend fun restore(context: Context, uri: Uri, mode: RestoreMode): RestoreResult =
        BackupEngine(context).restore(uri, mode)

    /** Suggested SAF display name: `huabi-backup-YYYYMMDD-HHmm.zip` in local time. */
    fun suggestedFileName(): String =
        BackupEngine.suggestedFileName(System.currentTimeMillis())
}
