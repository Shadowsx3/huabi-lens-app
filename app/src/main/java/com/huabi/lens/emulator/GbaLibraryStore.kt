package com.huabi.lens.emulator

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * On-disk library for the built-in GBA emulator. Pure data and file
 * persistence: no UI and no emulator library types are referenced here.
 *
 * Layout under `context.filesDir/emulator`:
 *  - `library.json`            versioned metadata: ROM list, per-ROM cheats,
 *                              save-state timestamps, settings
 *  - `roms/<id>.gba`           imported ROM copy, [id] = SHA-256 hex of contents
 *  - `saves/<id>.sav`          battery save (SRAM); previous copy kept as `.sav.bak`
 *  - `states/<id>_<slot>.state` quick-save-state payload
 *  - `states/<id>_<slot>.png`  optional screenshot for that slot
 *  - `tmp/`                    in-flight imports only
 *
 * Every metadata mutation is a read-modify-write of `library.json` under one
 * lock, written atomically through a temp file plus rename. Corrupt or
 * unreadable metadata falls back to an empty library and default settings,
 * and is replaced by the next successful write. Binary files are written the
 * same atomic way. State timestamps are bookkeeping only: a slot's file
 * presence is always the source of truth for `hasState`/`hasScreenshot`.
 */
object GbaLibraryStore {
    const val SLOT_AUTO = "auto"
    val MANUAL_SLOTS: List<String> = listOf("1", "2", "3", "4")

    const val ROOT_DIR = "emulator"
    const val LIBRARY_FILE = "library.json"
    const val LIBRARY_VERSION = 1

    private const val ROMS_DIR = "roms"
    private const val SAVES_DIR = "saves"
    private const val STATES_DIR = "states"
    private const val TMP_DIR = "tmp"

    private const val MAX_TITLE_LENGTH = 200
    private const val MAX_FILE_NAME_LENGTH = 200
    private const val MAX_LANGUAGE_LENGTH = 32
    private const val MAX_CHEAT_NAME_LENGTH = 200
    private const val STREAM_BUFFER_BYTES = 64 * 1024

    private val ALL_SLOTS: List<String> = listOf(SLOT_AUTO) + MANUAL_SLOTS
    private val ALL_SLOT_SET: Set<String> = ALL_SLOTS.toSet()
    private val SAFE_ID = Regex("^[A-Za-z0-9_-]{1,128}$")
    private val lock = Any()

    // ---------------------------------------------------------------- paths

    private fun appCtx(ctx: Context): Context = ctx.applicationContext ?: ctx

    /** Root folder for emulator data (`filesDir/emulator`). */
    fun rootDir(ctx: Context): File = File(appCtx(ctx).filesDir, ROOT_DIR)

    /** Metadata file (`filesDir/emulator/library.json`). */
    fun libraryFile(ctx: Context): File = File(rootDir(ctx), LIBRARY_FILE)

    private fun romsDir(ctx: Context): File = File(rootDir(ctx), ROMS_DIR)
    private fun savesDir(ctx: Context): File = File(rootDir(ctx), SAVES_DIR)
    private fun statesDir(ctx: Context): File = File(rootDir(ctx), STATES_DIR)
    private fun tmpDir(ctx: Context): File = File(rootDir(ctx), TMP_DIR)

    private fun romFileUnsafe(ctx: Context, id: String): File = File(romsDir(ctx), "$id.gba")
    private fun sramFile(ctx: Context, id: String): File = File(savesDir(ctx), "$id.sav")
    private fun sramBackupFile(ctx: Context, id: String): File = File(savesDir(ctx), "$id.sav.bak")
    private fun stateFileUnsafe(ctx: Context, id: String, slot: String): File =
        File(statesDir(ctx), "${id}_$slot.state")

    private fun isSafeId(id: String): Boolean = SAFE_ID.matches(id)

    // ------------------------------------------------------------- library

    /** ROMs ordered newest activity first (last played, else import time), stable on ties. */
    fun snapshot(ctx: Context): List<GbaRom> = synchronized(lock) {
        val sortKey = { rom: GbaRom -> if (rom.lastPlayedAtMs > 0L) rom.lastPlayedAtMs else rom.importedAtMs }
        load(ctx).records.values.map { it.rom }.sortedWith(
            compareByDescending<GbaRom> { sortKey(it) }
                .thenByDescending { it.importedAtMs }
                .thenBy { it.id },
        )
    }

    fun rom(ctx: Context, id: String): GbaRom? = synchronized(lock) {
        if (!isSafeId(id)) return@synchronized null
        load(ctx).records[id]?.rom
    }

    /**
     * Copies the picked document into `roms/<sha256>.gba` while hashing it,
     * validates the GBA header and registers the ROM. Identical content that
     * is already in the library returns [GbaImportResult.Duplicate] and leaves
     * the existing entry untouched. A `.zip` name, oversize file or invalid
     * header returns [GbaImportResult.Invalid]; stream/storage failures return
     * [GbaImportResult.Error]. Nothing partial is left behind on any outcome.
     */
    suspend fun importRom(
        ctx: Context,
        uri: Uri,
        displayName: String? = null,
    ): GbaImportResult = withContext(Dispatchers.IO) {
        importRomBlocking(ctx, uri, displayName)
    }

    private fun importRomBlocking(ctx: Context, uri: Uri, displayName: String?): GbaImportResult {
        val app = appCtx(ctx)
        val rawName = displayName?.takeIf { it.isNotBlank() } ?: queryDisplayName(app.contentResolver, uri)
        val fileName = cleanFileName(rawName)
        if (fileName != null && fileName.lowercase(Locale.ROOT).endsWith(".zip")) {
            return GbaImportResult.Invalid("ZIP archives are not supported. Extract the .gba file and import it instead.")
        }
        val opened: InputStream? = try {
            app.contentResolver.openInputStream(uri)
        } catch (e: Exception) {
            return GbaImportResult.Error(e.message ?: "Could not open the selected file.")
        }
        val input: InputStream = opened
            ?: return GbaImportResult.Error("Could not open the selected file.")

        val tmpRoot = tmpDir(ctx)
        if (!tmpRoot.exists() && !tmpRoot.mkdirs()) {
            runCatching { input.close() }
            return GbaImportResult.Error("Could not prepare storage for the import.")
        }
        val tmp = File(tmpRoot, "import-${UUID.randomUUID()}.part")
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var total = 0L
        var tooBig = false
        try {
            input.use { stream ->
                FileOutputStream(tmp).use { out ->
                    while (true) {
                        val n = stream.read(buffer)
                        if (n < 0) break
                        if (n == 0) continue
                        total += n
                        if (total > GbaRomInspector.MAX_ROM_BYTES) {
                            tooBig = true
                            break
                        }
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                    out.flush()
                }
            }
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            return GbaImportResult.Error(e.message ?: "Could not read the selected file.")
        } catch (t: Throwable) {
            runCatching { tmp.delete() }
            throw t
        }

        if (tooBig) {
            runCatching { tmp.delete() }
            return GbaImportResult.Invalid("ROM is larger than 64 MB.")
        }
        if (total < GbaRomInspector.HEADER_SIZE) {
            runCatching { tmp.delete() }
            return GbaImportResult.Invalid("File is too small to be a GBA ROM.")
        }
        val info = GbaRomInspector.inspect(tmp)
        if (info == null) {
            runCatching { tmp.delete() }
            return GbaImportResult.Invalid("Not a valid GBA ROM: the cartridge header is missing or damaged.")
        }
        val id = hex(digest.digest())

        return synchronized(lock) {
            val state = load(ctx)
            val existing = state.records[id]
            if (existing != null) {
                runCatching { tmp.delete() }
                return@synchronized GbaImportResult.Duplicate(existing.rom)
            }
            val roms = romsDir(ctx)
            if (!roms.exists() && !roms.mkdirs()) {
                runCatching { tmp.delete() }
                return@synchronized GbaImportResult.Error("Could not prepare storage for the import.")
            }
            val dest = romFileUnsafe(ctx, id)
            if (!moveInto(tmp, dest)) {
                runCatching { tmp.delete() }
                return@synchronized GbaImportResult.Error("Could not store the ROM file.")
            }
            val title = info.title.ifBlank { titleFromFileName(fileName, id) }
            val resolvedFileName = fileName ?: "$title.gba"
            val rom = GbaRom(
                id = id,
                title = title,
                fileName = resolvedFileName,
                sizeBytes = total,
                importedAtMs = System.currentTimeMillis(),
                detectedLanguage = info.suggestedLanguage,
            )
            val nextRecords = LinkedHashMap(state.records)
            nextRecords[id] = RomRecord(rom = rom)
            if (!persist(ctx, state.copy(records = nextRecords))) {
                runCatching { dest.delete() }
                return@synchronized GbaImportResult.Error("Could not save the library.")
            }
            GbaImportResult.Success(rom)
        }
    }

    /**
     * Removes a ROM and everything tied to it: the ROM copy, SRAM and its
     * backup, every state file and screenshot, and its metadata (library
     * entry, cheats, state timestamps). Returns false for unknown/invalid ids.
     */
    fun deleteRom(ctx: Context, id: String): Boolean = synchronized(lock) {
        if (!isSafeId(id)) return@synchronized false
        val state = load(ctx)
        if (!state.records.containsKey(id)) return@synchronized false
        val nextRecords = LinkedHashMap(state.records)
        nextRecords.remove(id)
        val saved = persist(ctx, state.copy(records = nextRecords))
        runCatching { romFileUnsafe(ctx, id).delete() }
        runCatching { sramFile(ctx, id).delete() }
        runCatching { sramBackupFile(ctx, id).delete() }
        deleteStateFiles(ctx, id)
        saved
    }

    /** Applies [transform] to a stored ROM, keeping its [GbaRom.id] fixed. */
    fun updateRom(ctx: Context, id: String, transform: (GbaRom) -> GbaRom): GbaRom? = synchronized(lock) {
        if (!isSafeId(id)) return@synchronized null
        val state = load(ctx)
        val record = state.records[id] ?: return@synchronized null
        val updated = transform(record.rom).copy(id = id)
        val nextRecords = LinkedHashMap(state.records)
        nextRecords[id] = record.copy(rom = updated)
        if (!persist(ctx, state.copy(records = nextRecords))) return@synchronized null
        updated
    }

    /** Renames a ROM; blank titles are rejected (returns null). */
    fun renameRom(ctx: Context, id: String, title: String): GbaRom? {
        val clean = sanitizeTitle(title)
        if (clean.isEmpty()) return null
        return updateRom(ctx, id) { it.copy(title = clean) }
    }

    /** Records a play session: stamps last-played to now and adds [addedPlayMs] (>= 0). */
    fun touchPlayed(ctx: Context, id: String, addedPlayMs: Long = 0L): GbaRom? = synchronized(lock) {
        if (!isSafeId(id)) return@synchronized null
        val state = load(ctx)
        val record = state.records[id] ?: return@synchronized null
        val current = record.rom
        val add = if (addedPlayMs > 0L) addedPlayMs else 0L
        val base = if (current.playTimeMs > 0L) current.playTimeMs else 0L
        val playTime = if (Long.MAX_VALUE - base < add) Long.MAX_VALUE else base + add
        val updated = current.copy(
            lastPlayedAtMs = System.currentTimeMillis(),
            playTimeMs = playTime,
        )
        val nextRecords = LinkedHashMap(state.records)
        nextRecords[id] = record.copy(rom = updated)
        if (!persist(ctx, state.copy(records = nextRecords))) return@synchronized null
        updated
    }

    /** Stores the language detected from ROM text; blank/null clears it. */
    fun markDetectedLanguage(ctx: Context, id: String, languageCode: String?): GbaRom? =
        updateRom(ctx, id) { it.copy(detectedLanguage = normalizeLanguage(languageCode)) }

    /** Stores the user's language override; blank/null clears it. */
    fun setLanguageOverride(ctx: Context, id: String, languageCode: String?): GbaRom? =
        updateRom(ctx, id) { it.copy(languageOverride = normalizeLanguage(languageCode)) }

    /** Returns the imported ROM file, or null when the id is invalid or the file is missing. */
    fun romFile(ctx: Context, id: String): File? {
        if (!isSafeId(id)) return null
        val file = romFileUnsafe(ctx, id)
        return if (file.isFile) file else null
    }

    // ---------------------------------------------------------------- SRAM

    /** Reads the battery save, or null when absent/unreadable. */
    fun readSram(ctx: Context, id: String): ByteArray? = synchronized(lock) {
        if (!isSafeId(id)) return@synchronized null
        val file = sramFile(ctx, id)
        runCatching { if (file.isFile) file.readBytes() else null }.getOrNull()
    }

    /**
     * Writes the battery save atomically. When a previous save exists, it is
     * first copied to `saves/<id>.sav.bak`. Returns true when the new save
     * was written.
     */
    fun writeSram(ctx: Context, id: String, data: ByteArray): Boolean = synchronized(lock) {
        if (!isSafeId(id)) return@synchronized false
        val dir = savesDir(ctx)
        if (!dir.exists() && !dir.mkdirs()) return@synchronized false
        val target = sramFile(ctx, id)
        if (target.isFile) {
            val previous = runCatching { target.readBytes() }.getOrNull()
            if (previous != null) writeAtomic(sramBackupFile(ctx, id), previous)
        }
        writeAtomic(target, data)
    }

    // -------------------------------------------------------------- states

    /** Reads a save-state payload for [slot] ("auto" or "1".."4"), or null when absent. */
    fun readState(ctx: Context, id: String, slot: String): ByteArray? = synchronized(lock) {
        if (!isSafeId(id) || slot !in ALL_SLOT_SET) return@synchronized null
        val file = stateFileUnsafe(ctx, id, slot)
        runCatching { if (file.isFile) file.readBytes() else null }.getOrNull()
    }

    /**
     * Writes a save-state payload atomically and records its timestamp in
     * `library.json` so the slot metadata survives reloads and restarts.
     */
    fun writeState(ctx: Context, id: String, slot: String, data: ByteArray): Boolean = synchronized(lock) {
        if (!isSafeId(id) || slot !in ALL_SLOT_SET) return@synchronized false
        val dir = statesDir(ctx)
        if (!dir.exists() && !dir.mkdirs()) return@synchronized false
        val target = stateFileUnsafe(ctx, id, slot)
        if (!writeAtomic(target, data)) return@synchronized false
        val state = load(ctx)
        val record = state.records[id] ?: return@synchronized true
        val times = LinkedHashMap(record.stateTimes)
        times[slot] = System.currentTimeMillis()
        val nextRecords = LinkedHashMap(state.records)
        nextRecords[id] = record.copy(stateTimes = times)
        persist(ctx, state.copy(records = nextRecords))
    }

    /** Deletes a slot's state file, screenshot and timestamp. True if anything was removed. */
    fun deleteState(ctx: Context, id: String, slot: String): Boolean = synchronized(lock) {
        if (!isSafeId(id) || slot !in ALL_SLOT_SET) return@synchronized false
        var removed = false
        val stateFile = stateFileUnsafe(ctx, id, slot)
        if (stateFile.exists()) {
            if (runCatching { stateFile.delete() }.getOrDefault(false)) removed = true
        }
        val shot = stateScreenshotFile(ctx, id, slot)
        if (shot.exists()) {
            if (runCatching { shot.delete() }.getOrDefault(false)) removed = true
        }
        val state = load(ctx)
        val record = state.records[id]
        if (record != null && record.stateTimes.containsKey(slot)) {
            val times = LinkedHashMap(record.stateTimes)
            times.remove(slot)
            val nextRecords = LinkedHashMap(state.records)
            nextRecords[id] = record.copy(stateTimes = times)
            persist(ctx, state.copy(records = nextRecords))
            removed = true
        }
        removed
    }

    /**
     * Metadata for the 5 fixed slots in order: `auto`, `1`, `2`, `3`, `4`.
     * Always returns 5 entries; missing files yield zero timestamps. The
     * metadata timestamp is used when present, otherwise the file's modified
     * time is used as a fallback.
     */
    fun stateSlots(ctx: Context, id: String): List<GbaSaveSlotInfo> = synchronized(lock) {
        if (!isSafeId(id)) {
            return@synchronized ALL_SLOTS.map { GbaSaveSlotInfo(it, 0L, hasState = false, hasScreenshot = false) }
        }
        val record = load(ctx).records[id]
        ALL_SLOTS.map { slot ->
            val stateFile = stateFileUnsafe(ctx, id, slot)
            val shot = stateScreenshotFile(ctx, id, slot)
            val hasState = stateFile.isFile
            val hasScreenshot = shot.isFile
            val recorded = record?.stateTimes?.get(slot) ?: 0L
            val savedAt = when {
                recorded > 0L -> recorded
                hasState -> stateFile.lastModified()
                hasScreenshot -> shot.lastModified()
                else -> 0L
            }
            GbaSaveSlotInfo(
                key = slot,
                savedAtMs = savedAt,
                hasState = hasState,
                hasScreenshot = hasScreenshot,
            )
        }
    }

    /** File where the screenshot for [slot] is stored (may not exist). */
    fun stateScreenshotFile(ctx: Context, id: String, slot: String): File {
        val safeId = if (isSafeId(id)) {
            id
        } else {
            id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(128).ifEmpty { "_" }
        }
        val safeSlot = if (slot in ALL_SLOT_SET) {
            slot
        } else {
            slot.filter { it.isLetterOrDigit() }.take(16).ifEmpty { SLOT_AUTO }
        }
        return File(statesDir(ctx), "${safeId}_$safeSlot.png")
    }

    /** Deletes every state file and screenshot for the ROM and clears its timestamps. */
    fun clearAllStates(ctx: Context, id: String) {
        synchronized(lock) {
            if (!isSafeId(id)) return@synchronized
            deleteStateFiles(ctx, id)
            val state = load(ctx)
            val record = state.records[id] ?: return@synchronized
            if (record.stateTimes.isEmpty()) return@synchronized
            val nextRecords = LinkedHashMap(state.records)
            nextRecords[id] = record.copy(stateTimes = emptyMap())
            persist(ctx, state.copy(records = nextRecords))
        }
    }

    private fun deleteStateFiles(ctx: Context, id: String) {
        val files = runCatching { statesDir(ctx).listFiles() }.getOrNull() ?: return
        val prefix = "${id}_"
        for (file in files) {
            val name = file.name
            if (name.startsWith(prefix) && (name.endsWith(".state") || name.endsWith(".png"))) {
                runCatching { file.delete() }
            }
        }
    }

    // -------------------------------------------------------------- cheats

    /** Cheats registered for the ROM, in insertion order. Empty when unknown. */
    fun cheats(ctx: Context, id: String): List<GbaCheat> = synchronized(lock) {
        if (!isSafeId(id)) return@synchronized emptyList()
        load(ctx).records[id]?.cheats?.toList() ?: emptyList()
    }

    /**
     * Replaces the ROM's cheat list. Names/codes are trimmed, blank-code
     * entries are dropped and blank ids are generated.
     */
    fun saveCheats(ctx: Context, id: String, list: List<GbaCheat>) {
        synchronized(lock) {
            if (!isSafeId(id)) return@synchronized
            val state = load(ctx)
            val record = state.records[id] ?: return@synchronized
            val nextRecords = LinkedHashMap(state.records)
            nextRecords[id] = record.copy(cheats = normalizeCheats(list))
            persist(ctx, state.copy(records = nextRecords))
        }
    }

    /**
     * Adds one enabled cheat after trimming. Returns null when [code] is
     * blank or the ROM is unknown. The generated id is a random UUID.
     */
    fun addCheat(ctx: Context, id: String, name: String, code: String): GbaCheat? = synchronized(lock) {
        if (!isSafeId(id)) return@synchronized null
        val cleanCode = code.trim()
        if (cleanCode.isEmpty()) return@synchronized null
        val state = load(ctx)
        val record = state.records[id] ?: return@synchronized null
        val cheat = GbaCheat(
            id = UUID.randomUUID().toString(),
            name = name.trim().take(MAX_CHEAT_NAME_LENGTH),
            code = cleanCode,
            enabled = true,
        )
        val nextRecords = LinkedHashMap(state.records)
        nextRecords[id] = record.copy(cheats = record.cheats + cheat)
        if (!persist(ctx, state.copy(records = nextRecords))) return@synchronized null
        cheat
    }

    private fun normalizeCheats(list: List<GbaCheat>): List<GbaCheat> {
        val out = ArrayList<GbaCheat>(list.size)
        for (entry in list) {
            val code = entry.code.trim()
            if (code.isEmpty()) continue
            val cheatId = entry.id.trim().ifEmpty { UUID.randomUUID().toString() }
            out += GbaCheat(
                id = cheatId,
                name = entry.name.trim().take(MAX_CHEAT_NAME_LENGTH),
                code = code,
                enabled = entry.enabled,
            )
        }
        return out
    }

    // ------------------------------------------------------------ settings

    /** Current settings; defaults when nothing is stored or the file is corrupt. */
    fun settings(ctx: Context): GbaSettings = synchronized(lock) { load(ctx).settings }

    fun saveSettings(ctx: Context, settings: GbaSettings) {
        synchronized(lock) {
            val state = load(ctx)
            persist(ctx, state.copy(settings = settings))
        }
    }

    // --------------------------------------------------------------- model

    private data class RomRecord(
        val rom: GbaRom,
        val cheats: List<GbaCheat> = emptyList(),
        val stateTimes: Map<String, Long> = emptyMap(),
    )

    private data class LibraryState(
        val settings: GbaSettings = GbaSettings(),
        val records: LinkedHashMap<String, RomRecord> = LinkedHashMap(),
    )

    // ----------------------------------------------------------- json load

    private fun load(ctx: Context): LibraryState = loadFile(libraryFile(ctx))

    private fun loadFile(file: File): LibraryState {
        if (!file.isFile) return LibraryState()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return LibraryState()
        if (text.isBlank()) return LibraryState()
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return LibraryState()
        val settings = parseSettings(root.optJSONObject("settings"))
        val records = LinkedHashMap<String, RomRecord>()
        val array = root.optJSONArray("roms")
        if (array != null) {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val record = runCatching { parseRecord(obj) }.getOrNull() ?: continue
                records[record.rom.id] = record
            }
        }
        return LibraryState(settings = settings, records = records)
    }

    private fun parseSettings(obj: JSONObject?): GbaSettings {
        val defaults = GbaSettings()
        if (obj == null) return defaults
        val themeName = obj.optNullableString("controlTheme")
        val theme = GbaControlTheme.entries.firstOrNull { it.name == themeName } ?: defaults.controlTheme
        val filterName = obj.optNullableString("videoFilter")
        val filter = GbaVideoFilter.entries.firstOrNull { it.name == filterName } ?: defaults.videoFilter
        return GbaSettings(
            controlTheme = theme,
            videoFilter = filter,
            haptics = obj.optBoolean("haptics", defaults.haptics),
            sound = obj.optBoolean("sound", defaults.sound),
        )
    }

    private fun parseRecord(obj: JSONObject): RomRecord? {
        val id = obj.optNullableString("id")?.trim().orEmpty()
        if (!isSafeId(id)) return null
        val rom = GbaRom(
            id = id,
            title = obj.optNullableString("title").orEmpty(),
            fileName = obj.optNullableString("fileName").orEmpty(),
            sizeBytes = obj.optLong("sizeBytes", 0L),
            importedAtMs = obj.optLong("importedAtMs", 0L),
            lastPlayedAtMs = obj.optLong("lastPlayedAtMs", 0L),
            languageOverride = normalizeLanguage(obj.optNullableString("languageOverride")),
            detectedLanguage = normalizeLanguage(obj.optNullableString("detectedLanguage")),
            playTimeMs = obj.optLong("playTimeMs", 0L),
        )
        val cheats = ArrayList<GbaCheat>()
        obj.optJSONArray("cheats")?.let { array ->
            for (i in 0 until array.length()) {
                val c = array.optJSONObject(i) ?: continue
                val code = c.optNullableString("code")?.trim().orEmpty()
                if (code.isEmpty()) continue
                val cheatId = c.optNullableString("id")?.trim().orEmpty()
                    .ifEmpty { UUID.randomUUID().toString() }
                cheats += GbaCheat(
                    id = cheatId,
                    name = c.optNullableString("name").orEmpty(),
                    code = code,
                    enabled = c.optBoolean("enabled", true),
                )
            }
        }
        val stateTimes = LinkedHashMap<String, Long>()
        obj.optJSONObject("states")?.let { states ->
            for (key in states.keys()) {
                if (key in ALL_SLOT_SET) {
                    val at = states.optLong(key, 0L)
                    if (at > 0L) stateTimes[key] = at
                }
            }
        }
        return RomRecord(rom = rom, cheats = cheats, stateTimes = stateTimes)
    }

    // ---------------------------------------------------------- json write

    private fun persist(ctx: Context, state: LibraryState): Boolean {
        val bytes = runCatching { encode(state).toByteArray(Charsets.UTF_8) }.getOrNull() ?: return false
        return writeAtomic(libraryFile(ctx), bytes)
    }

    private fun encode(state: LibraryState): String {
        val root = JSONObject()
        root.put("version", LIBRARY_VERSION)
        val s = state.settings
        root.put(
            "settings",
            JSONObject()
                .put("controlTheme", s.controlTheme.name)
                .put("videoFilter", s.videoFilter.name)
                .put("haptics", s.haptics)
                .put("sound", s.sound),
        )
        val roms = JSONArray()
        for (record in state.records.values) {
            val rom = record.rom
            val obj = JSONObject()
            obj.put("id", rom.id)
            obj.put("title", rom.title)
            obj.put("fileName", rom.fileName)
            obj.put("sizeBytes", rom.sizeBytes)
            obj.put("importedAtMs", rom.importedAtMs)
            obj.put("lastPlayedAtMs", rom.lastPlayedAtMs)
            rom.languageOverride?.let { obj.put("languageOverride", it) }
            rom.detectedLanguage?.let { obj.put("detectedLanguage", it) }
            obj.put("playTimeMs", rom.playTimeMs)
            val cheats = JSONArray()
            for (cheat in record.cheats) {
                cheats.put(
                    JSONObject()
                        .put("id", cheat.id)
                        .put("name", cheat.name)
                        .put("code", cheat.code)
                        .put("enabled", cheat.enabled),
                )
            }
            obj.put("cheats", cheats)
            val states = JSONObject()
            for ((key, value) in record.stateTimes) states.put(key, value)
            obj.put("states", states)
            roms.put(obj)
        }
        root.put("roms", roms)
        return root.toString(2)
    }

    // --------------------------------------------------------------- utils

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return runCatching { getString(key) }.getOrNull()
    }

    private fun normalizeLanguage(code: String?): String? {
        val trimmed = code?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return if (trimmed.length > MAX_LANGUAGE_LENGTH) trimmed.substring(0, MAX_LANGUAGE_LENGTH) else trimmed
    }

    private fun sanitizeTitle(raw: String): String {
        val cleaned = buildString {
            for (ch in raw.trim()) {
                if (!ch.isISOControl()) append(ch)
            }
        }.trim()
        return if (cleaned.length > MAX_TITLE_LENGTH) cleaned.substring(0, MAX_TITLE_LENGTH).trim() else cleaned
    }

    private fun cleanFileName(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val base = raw.trim().substringAfterLast('/').substringAfterLast('\\')
        val cleaned = buildString {
            for (ch in base) {
                if (!ch.isISOControl()) append(ch)
            }
        }.trim()
        if (cleaned.isEmpty()) return null
        return if (cleaned.length > MAX_FILE_NAME_LENGTH) cleaned.substring(0, MAX_FILE_NAME_LENGTH) else cleaned
    }

    private fun titleFromFileName(fileName: String?, id: String): String {
        val raw = fileName?.trim().orEmpty()
        val withoutExt = if (raw.lowercase(Locale.ROOT).endsWith(".gba")) raw.dropLast(4).trim() else raw
        val cleaned = sanitizeTitle(withoutExt)
        return cleaned.ifEmpty { "Game ${id.take(8)}" }
    }

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? {
        if (uri.scheme == "content") {
            val fromProvider = runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) cursor.getString(index) else null
                    } else {
                        null
                    }
                }
            }.getOrNull()
            if (!fromProvider.isNullOrBlank()) return fromProvider
        }
        return uri.lastPathSegment
    }

    private fun hex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(HEX_DIGITS[v ushr 4])
            out.append(HEX_DIGITS[v and 0x0F])
        }
        return out.toString()
    }

    private const val HEX_DIGITS = "0123456789abcdef"

    private fun moveInto(tmp: File, dest: File): Boolean {
        if (runCatching { tmp.renameTo(dest) }.getOrDefault(false)) return true
        return try {
            tmp.copyTo(dest, overwrite = true)
            runCatching { tmp.delete() }
            true
        } catch (t: Throwable) {
            runCatching { dest.delete() }
            false
        }
    }

    /**
     * Temp file in the same directory, fsync, then rename over the target.
     * Falls back to a direct write if the filesystem refuses the rename.
     */
    private fun writeAtomic(file: File, bytes: ByteArray): Boolean {
        var tmp: File? = null
        return try {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            val staged = File(parent, file.name + ".tmp")
            tmp = staged
            FileOutputStream(staged).use { out ->
                out.write(bytes)
                out.flush()
                runCatching { out.fd.sync() }
            }
            if (staged.renameTo(file)) {
                true
            } else {
                file.delete()
                if (staged.renameTo(file)) {
                    true
                } else {
                    FileOutputStream(file).use { it.write(bytes) }
                    runCatching { staged.delete() }
                    true
                }
            }
        } catch (t: Throwable) {
            runCatching { tmp?.delete() }
            false
        }
    }
}
