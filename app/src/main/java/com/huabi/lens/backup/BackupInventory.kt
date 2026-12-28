package com.huabi.lens.backup

import com.huabi.lens.emulator.GbaLibraryStore
import com.huabi.lens.reader.library.LibraryMetaStore
import com.huabi.lens.reader.study.ReaderLookupLog
import com.huabi.lens.reader.study.ReaderMarksStore
import com.huabi.lens.reader.study.ReadingStatsStore
import com.huabi.lens.reader.study.WordKnowledgeStore
import com.huabi.lens.review.ReviewDeckStore
import com.huabi.lens.review.ReviewHistoryStore
import com.huabi.lens.review.ReviewLogStore
import com.huabi.lens.vocab.HiddenWordsStore

/**
 * Category keys reported in the backup manifest and in
 * [BackupManager.BackupPreview.counts]. Each key maps to the number of
 * archived files in that category.
 */
internal enum class BackupCategory(val key: String) {
    READER_STUDY("reader_study"),
    VOCAB("vocab"),
    READER_LIBRARY("reader_library"),
    NEWS("news"),
    EMULATOR_LIBRARY("emulator_library"),
    EMULATOR_SAVES("emulator_saves"),
    EMULATOR_STATES("emulator_states"),
    EMULATOR_DIALOG_LOGS("emulator_dialog_logs"),
    EMULATOR_CORE_SAVES("emulator_core_saves"),
    READER_PREFS("reader_prefs"),
}

/** JSON study stores under `filesDir/reader_study` and their format tags. */
internal enum class StudyKind(val expectedFormat: String, val label: String) {
    WORD_KNOWLEDGE(WordKnowledgeStore.FORMAT, "word knowledge"),
    LOOKUP_LOG(ReaderLookupLog.FORMAT, "lookup log"),
    MARKS(ReaderMarksStore.FORMAT, "bookmarks"),
    READING_STATS(ReadingStatsStore.FORMAT, "reading stats"),
    REVIEW_DECK(ReviewDeckStore.FORMAT, "review deck"),
    REVIEW_HISTORY(ReviewHistoryStore.FORMAT, "review history"),
    REVIEW_LOG(ReviewLogStore.FORMAT, "review log"),
}

/**
 * How one archived file maps back into app storage. Exactly one of
 * [fileRelative] (path under `filesDir`) and [prefs] (reader-only shared
 * preferences file) is set.
 */
internal data class BackupEntrySpec(
    val archivePath: String,
    val category: BackupCategory,
    val fileRelative: String? = null,
    val prefs: PrefsKind? = null,
    val study: StudyKind? = null,
    val isSqliteMain: Boolean = false,
    val isSqliteCompanion: Boolean = false,
    val jsonObjectRequired: Boolean = false,
    val label: String = "data",
)

/**
 * Allowlist for the local backup archive. Anything not classified here is
 * never exported and is rejected if found in a backup being restored.
 *
 * Included:
 *  - `files/reader_study/{word_knowledge,lookup_log,marks,reading_stats,review_deck,review_history}.json`
 *  - `files/vocab/hidden_words.sqlite` plus SQLite `-journal`, `-wal`, `-shm`
 *  - `files/reader_library.json`, `files/reader_library_meta.json`
 *  - `files/news_cache/state.json` (saved articles, words, progress, custom feeds)
 *  - `files/emulator/library.json`, `saves/<id>.sav` and `.sav.bak`,
 *    `states/<id>_<slot>.state` and `.png`, `dialog_logs/<id>.json`, and
 *    small regular files under `core_saves/`
 *  - allowlisted keys of the reader-only preferences `huabi_reader_prefs` and
 *    `huabi_reader_saved_words`, exported as `prefs/<name>.json`
 *
 * Excluded: `huabi_prefs` and every other SharedPreferences file (API keys,
 * tokens, cloud service settings), translation history, translation caches,
 * imported book payloads (`reader_books/`), news feed/article caches
 * (`news_cache/lists`, `news_cache/articles`), emulator ROMs (`emulator/roms`),
 * firmware/BIOS (`emulator/system`), emulator cores (`cores/`), derived CIA
 * extracts (app cache), VAD/OCR/LLM/dictionary models and language packs.
 */
internal object BackupInventory {
    const val MANIFEST_NAME = "manifest.json"
    const val KIND = "huabi-lens-backup"

    const val STUDY_DIR = "reader_study"
    const val READER_LIBRARY_FILE = "reader_library.json"
    const val READER_LIBRARY_META_FILE = LibraryMetaStore.FILE_NAME
    const val NEWS_STATE_FILE = "news_cache/state.json"
    const val EMULATOR_DIR = GbaLibraryStore.ROOT_DIR
    const val EMULATOR_LIBRARY_FILE = "$EMULATOR_DIR/${GbaLibraryStore.LIBRARY_FILE}"
    const val SAVES_DIR = "$EMULATOR_DIR/saves"
    const val STATES_DIR = "$EMULATOR_DIR/states"
    const val DIALOG_LOGS_DIR = "$EMULATOR_DIR/dialog_logs"
    const val CORE_SAVES_DIR = "$EMULATOR_DIR/core_saves"
    const val SQLITE_MAIN_FILE = HiddenWordsStore.BACKUP_PATH
    const val MAX_CORE_SAVE_DEPTH = 4
    const val MAX_ARCHIVE_PATH_CHARS = 320

    val SQLITE_COMPANION_SUFFIXES: List<String> = listOf("-journal", "-wal", "-shm")
    val sqliteCompanionFiles: List<String> = SQLITE_COMPANION_SUFFIXES.map { SQLITE_MAIN_FILE + it }
    val sqliteCompanionArchivePaths: List<String> = sqliteCompanionFiles.map { "files/$it" }

    private val SAVE_NAME = Regex("^[A-Za-z0-9_-]{1,128}\\.sav(\\.bak)?$")
    private val STATE_NAME = Regex("^[A-Za-z0-9_-]{1,128}_(auto|[1-4])\\.(state|png)$")
    private val DIALOG_NAME = Regex("^[A-Za-z0-9_-]{1,128}\\.json$")
    private val CORE_SEGMENT = Regex("^[^/\\\\:\u0000-\u001F\u007F]{1,160}$")

    fun studyRelative(kind: StudyKind): String = "$STUDY_DIR/" + when (kind) {
        StudyKind.WORD_KNOWLEDGE -> WordKnowledgeStore.FILE_NAME
        StudyKind.LOOKUP_LOG -> ReaderLookupLog.FILE_NAME
        StudyKind.MARKS -> ReaderMarksStore.FILE_NAME
        StudyKind.READING_STATS -> ReadingStatsStore.FILE_NAME
        StudyKind.REVIEW_DECK -> ReviewDeckStore.FILE_NAME
        StudyKind.REVIEW_HISTORY -> ReviewHistoryStore.FILE_NAME
        StudyKind.REVIEW_LOG -> ReviewLogStore.FILE_NAME
    }

    /** Maps an archive entry path to its storage target, or null when it is not allowed. */
    fun classify(archivePath: String): BackupEntrySpec? {
        for (kind in StudyKind.entries) {
            val relative = studyRelative(kind)
            if (archivePath == "files/$relative") {
                return BackupEntrySpec(
                    archivePath = archivePath,
                    category = BackupCategory.READER_STUDY,
                    fileRelative = relative,
                    study = kind,
                    jsonObjectRequired = true,
                    label = kind.label,
                )
            }
        }
        when (archivePath) {
            "files/$SQLITE_MAIN_FILE" -> return BackupEntrySpec(
                archivePath = archivePath,
                category = BackupCategory.VOCAB,
                fileRelative = SQLITE_MAIN_FILE,
                isSqliteMain = true,
                label = "hidden words database",
            )
            "files/$READER_LIBRARY_FILE" -> return BackupEntrySpec(
                archivePath = archivePath,
                category = BackupCategory.READER_LIBRARY,
                fileRelative = READER_LIBRARY_FILE,
                jsonObjectRequired = true,
                label = "reader library",
            )
            "files/$READER_LIBRARY_META_FILE" -> return BackupEntrySpec(
                archivePath = archivePath,
                category = BackupCategory.READER_LIBRARY,
                fileRelative = READER_LIBRARY_META_FILE,
                jsonObjectRequired = true,
                label = "reader library metadata",
            )
            "files/$NEWS_STATE_FILE" -> return BackupEntrySpec(
                archivePath = archivePath,
                category = BackupCategory.NEWS,
                fileRelative = NEWS_STATE_FILE,
                jsonObjectRequired = true,
                label = "news state",
            )
            "files/$EMULATOR_LIBRARY_FILE" -> return BackupEntrySpec(
                archivePath = archivePath,
                category = BackupCategory.EMULATOR_LIBRARY,
                fileRelative = EMULATOR_LIBRARY_FILE,
                jsonObjectRequired = true,
                label = "emulator library",
            )
        }
        for (suffix in SQLITE_COMPANION_SUFFIXES) {
            if (archivePath == "files/$SQLITE_MAIN_FILE$suffix") {
                return BackupEntrySpec(
                    archivePath = archivePath,
                    category = BackupCategory.VOCAB,
                    fileRelative = "$SQLITE_MAIN_FILE$suffix",
                    isSqliteCompanion = true,
                    label = "hidden words database journal",
                )
            }
        }
        for (kind in PrefsKind.entries) {
            if (archivePath == kind.archivePath) {
                return BackupEntrySpec(
                    archivePath = archivePath,
                    category = BackupCategory.READER_PREFS,
                    prefs = kind,
                    label = "reader settings",
                )
            }
        }
        if (archivePath.startsWith("files/$SAVES_DIR/")) {
            val name = archivePath.removePrefix("files/$SAVES_DIR/")
            if (SAVE_NAME.matches(name)) {
                return BackupEntrySpec(archivePath, BackupCategory.EMULATOR_SAVES, "$SAVES_DIR/$name", label = "emulator save")
            }
            return null
        }
        if (archivePath.startsWith("files/$STATES_DIR/")) {
            val name = archivePath.removePrefix("files/$STATES_DIR/")
            if (STATE_NAME.matches(name)) {
                return BackupEntrySpec(archivePath, BackupCategory.EMULATOR_STATES, "$STATES_DIR/$name", label = "emulator save state")
            }
            return null
        }
        if (archivePath.startsWith("files/$DIALOG_LOGS_DIR/")) {
            val name = archivePath.removePrefix("files/$DIALOG_LOGS_DIR/")
            if (DIALOG_NAME.matches(name)) {
                return BackupEntrySpec(
                    archivePath,
                    BackupCategory.EMULATOR_DIALOG_LOGS,
                    "$DIALOG_LOGS_DIR/$name",
                    jsonObjectRequired = true,
                    label = "emulator dialogue log",
                )
            }
            return null
        }
        if (archivePath.startsWith("files/$CORE_SAVES_DIR/")) {
            val rest = archivePath.removePrefix("files/$CORE_SAVES_DIR/")
            val segments = rest.split('/')
            if (segments.isEmpty() || segments.size > MAX_CORE_SAVE_DEPTH) return null
            for (segment in segments) {
                if (segment == "." || segment == ".." || segment.startsWith(".")) return null
                if (!CORE_SEGMENT.matches(segment)) return null
            }
            if (rest.endsWith(".tmp", ignoreCase = true) || rest.endsWith(".part", ignoreCase = true)) return null
            return BackupEntrySpec(
                archivePath,
                BackupCategory.EMULATOR_CORE_SAVES,
                "$CORE_SAVES_DIR/$rest",
                label = "emulator core save",
            )
        }
        return null
    }

    /** Rejects absolute paths, backslashes, drive prefixes and `.`/`..` segments. */
    fun isSafeArchiveName(name: String): Boolean {
        if (name.isEmpty() || name.length > MAX_ARCHIVE_PATH_CHARS) return false
        if (name.startsWith("/") || name.contains('\\')) return false
        if (name.contains(':') || name.any { it.code < 0x20 || it.code == 0x7F }) return false
        val segments = name.split('/')
        return segments.none { it.isEmpty() || it == "." || it == ".." }
    }

    fun countsFor(specs: Collection<BackupEntrySpec>): Map<String, Int> {
        val counts = LinkedHashMap<String, Int>()
        for (category in BackupCategory.entries) {
            val count = specs.count { it.category == category }
            if (count > 0) counts[category.key] = count
        }
        return counts
    }
}
