package com.huabi.lens.emulator

import com.github.houbb.opencc4j.util.ZhConverterUtil
import com.huabi.lens.language.SourceLangId
import java.io.File
import java.util.Locale

/**
 * Retro console systems supported by the built-in emulator library.
 *
 * [id] is the stable lower-case identifier used in `library.json`; [extensions]
 * are the lower-case file extensions recognised for imports (the first entry is
 * the canonical extension used when a file has no usable extension).
 */
enum class ConsoleSystem(val id: String, val extensions: List<String>) {
    GBA("gba", listOf("gba")),
    GB("gb", listOf("gb", "gbc")),
    NDS("nds", listOf("nds")),
    NES("nes", listOf("nes")),
    SNES("snes", listOf("sfc", "smc")),
    PS1("ps1", listOf("chd", "pbp", "bin", "img", "cue")),
    PSP("psp", listOf("iso", "cso")),
    N3DS("3ds", listOf("3ds", "cci", "cxi", "cia"));

    companion object {
        private val byExtension: Map<String, ConsoleSystem> =
            ConsoleSystem.values().flatMap { system -> system.extensions.map { it to system } }.toMap()

        /** Maps a file extension (with or without a leading dot, any case) to its system, or null. */
        fun forExtension(ext: String): ConsoleSystem? {
            val normalized = ext.trim().lowercase(Locale.ROOT).removePrefix(".")
            if (normalized.isEmpty()) return null
            return byExtension[normalized]
        }

        /**
         * Maps a display/file name to its system by its last dot segment.
         * `.zip` archives and names without a known extension return null.
         */
        fun forFileName(name: String): ConsoleSystem? {
            val base = name.trim().substringAfterLast('/').substringAfterLast('\\')
            if (base.isEmpty()) return null
            if (base.lowercase(Locale.ROOT).endsWith(".zip")) return null
            val dot = base.lastIndexOf('.')
            if (dot < 0 || dot == base.length - 1) return null
            return forExtension(base.substring(dot + 1))
        }

        /** Every supported extension, in [ConsoleSystem] declaration order. */
        val allExtensions: List<String> = ConsoleSystem.values().flatMap { it.extensions }
    }
}

/** Resolves a persisted system id; missing or unknown ids load as [ConsoleSystem.GBA]. */
internal fun consoleSystemForId(raw: String?): ConsoleSystem {
    val id = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (id.isEmpty()) return ConsoleSystem.GBA
    return ConsoleSystem.entries.firstOrNull { it.id == id } ?: ConsoleSystem.GBA
}

/** Visual theme for the on-screen GBA controller. */
enum class GbaControlTheme { ARCADE, DMG, FAMICOM, NEON }

/** Scaling/colour filter applied to the emulated video output. */
enum class GbaVideoFilter { SHARP, LCD, CRT, SMOOTH }

/** User preferences for the built-in GBA emulator. */
data class GbaSettings(
    val controlTheme: GbaControlTheme = GbaControlTheme.DMG,
    val videoFilter: GbaVideoFilter = GbaVideoFilter.SHARP,
    val haptics: Boolean = true,
    val sound: Boolean = true,
    /**
     * Physical controller shortcut overrides keyed by `GbaControllerInput.name`
     * to `GbaControllerAction.name`. Empty means the defaults (L3 scans the
     * screen, R3 reads the captured line). See [GbaControllerKeymap].
     */
    val controllerBindings: Map<String, String> = emptyMap(),
)

/**
 * A user-imported retro ROM (GBA, GB/GBC, NDS, NES, SNES, PS1, PSP or 3DS).
 * [id] is the lower-case SHA-256 hex digest of the ROM bytes, so identical
 * content always maps to the same library entry regardless of system.
 * [system] defaults to [ConsoleSystem.GBA] for old libraries and callers.
 */
data class GbaRom(
    val id: String,
    val title: String,
    val fileName: String,
    val sizeBytes: Long,
    val importedAtMs: Long,
    val lastPlayedAtMs: Long = 0L,
    val languageOverride: String? = null,
    val detectedLanguage: String? = null,
    val playTimeMs: Long = 0L,
    /** Console system this ROM belongs to; old libraries without a system load as GBA. */
    val system: ConsoleSystem = ConsoleSystem.GBA,
)

/** A single cheat entry. [code] is the raw user-entered code string. */
data class GbaCheat(
    val id: String,
    val name: String,
    val code: String,
    /** Whether the cheat is armed; entries built for saving default on, while the editor adds new ones off. */
    val enabled: Boolean = true,
)

/**
 * Lightweight syntax validation and core-specific normalization for cheat
 * codes before they are stored or sent to retro_cheat_set.
 *
 * GBA keeps the original GameShark / CodeBreaker / Action Replay rules.
 * GB, NES, SNES, NDS, PS1 and PSP follow the formats accepted by their
 * bundled libretro cores. Nintendo 3DS (Azahar) does not implement
 * retro_cheat_set, so [supportsCheats] is false there.
 */
object GbaCheatCodes {
    private val WHITESPACE = Regex("\\s+")
    private val GB_SPLIT = Regex("[\\s+]+")
    private val NES_SPLIT = Regex("[\\s,;._+]+")
    private val PS1_SPLIT = Regex("[\\s:]+")

    private val GB_VBA = Regex("[0-9a-fA-F]{4}:[0-9a-fA-F]{2}")
    private val GB_CODEBREAKER = Regex("[0-9a-fA-F]{6}-[0-9a-fA-F]{2}")
    private val GB_GAMESHARK = Regex("[0-9a-fA-F]{8}")
    private val GB_GAME_GENIE = Regex("[0-9a-fA-F]{3}-[0-9a-fA-F]{3}(-[0-9a-fA-F]{3})?")

    private val NES_ADDRESS = Regex("[0-9a-fA-F]{4}:[0-9a-fA-F]{2}")
    private val NES_ADDRESS_COMPARE = Regex("[0-9a-fA-F]{4}\\?[0-9a-fA-F]{2}:[0-9a-fA-F]{2}")
    private val NES_GAME_GENIE = Regex("[APZLGITYEOXUKSVNapzlgityeoxuksvn]{6}|[APZLGITYEOXUKSVNapzlgityeoxuksvn]{8}")
    private val NES_PRO_ACTION_ROCKY = Regex("[0-9a-fA-F]{8}")

    private val SNES_GAME_GENIE = Regex("[0-9a-fA-F]{4}-[0-9a-fA-F]{4}")
    private val SNES_PRO_ACTION_REPLAY = Regex("[0-9a-fA-F]{8}")
    private val SNES_HIGAN = Regex("[0-9a-fA-F]{6}=[0-9a-fA-F]{2}")
    private val SNES_HIGAN_COMPARE = Regex("[0-9a-fA-F]{6}=[0-9a-fA-F]{2}\\?[0-9a-fA-F]{2}")

    private val NDS_CODE = Regex("[0-9a-fA-F]{8}([+\\s-]*[0-9a-fA-F]{8})*")

    private val PS1_ADDRESS = Regex("[0-9a-fA-F]{8}")
    private val PS1_VALUE = Regex("[0-9a-fA-F]{1,8}")

    private val PSP_HEX = Regex("0[xX][0-9a-fA-F]{1,8}|[0-9a-fA-F]{3,8}")

    /** Consoles whose bundled core actually applies codes from retro_cheat_set. */
    fun supportsCheats(system: ConsoleSystem): Boolean = when (system) {
        ConsoleSystem.GBA,
        ConsoleSystem.GB,
        ConsoleSystem.NDS,
        ConsoleSystem.NES,
        ConsoleSystem.SNES,
        ConsoleSystem.PS1,
        ConsoleSystem.PSP -> true
        ConsoleSystem.N3DS -> false
    }

    fun isValid(code: String): Boolean = isValid(code, ConsoleSystem.GBA)

    fun isValid(code: String, system: ConsoleSystem): Boolean = when (system) {
        ConsoleSystem.GBA -> isValidGba(code)
        ConsoleSystem.GB -> isValidGb(code)
        ConsoleSystem.NDS -> isValidNds(code)
        ConsoleSystem.NES -> isValidNes(code)
        ConsoleSystem.SNES -> isValidSnes(code)
        ConsoleSystem.PS1 -> isValidPs1(code)
        ConsoleSystem.PSP -> isValidPsp(code)
        ConsoleSystem.N3DS -> false
    }

    /**
     * Converts a stored user code into the strings passed to retro_cheat_set.
     * Most cores accept a multi-line code as one string; bsnes decodes one code
     * per call, Nestopia needs space separators, and PCSX-ReARMed and PPSSPP
     * need tidy tokens. Returns an empty list for blank or unsupported codes.
     */
    fun entriesForCore(code: String, system: ConsoleSystem): List<String> = when (system) {
        ConsoleSystem.GBA,
        ConsoleSystem.GB,
        ConsoleSystem.NDS -> listOf(code.replace("\r\n", "\n").replace('\r', '\n').trim())
            .filter { it.isNotEmpty() }
        ConsoleSystem.NES -> listOf(code.trim().replace(WHITESPACE, " ")).filter { it.isNotEmpty() }
        ConsoleSystem.SNES -> code.split(WHITESPACE).filter { it.isNotEmpty() }.map { it.lowercase() }
        ConsoleSystem.PS1 -> ps1Lines(code)
            .takeIf { it.isNotEmpty() }
            ?.joinToString("\n") { it.joinToString(" ") }
            ?.let { listOf(it) }
            ?: emptyList<String>()
        ConsoleSystem.PSP -> pspTokens(code)
            .takeIf { it.isNotEmpty() }
            ?.let { listOf(it.joinToString(" ")) }
            ?: emptyList<String>()
        ConsoleSystem.N3DS -> emptyList<String>()
    }

    /** Original GBA rules: GameShark / CodeBreaker / Action Replay hex pairs. */
    private fun isValidGba(code: String): Boolean {
        val lines = code.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return false
        return lines.all { line ->
            val parts = line.split('+').map { it.trim() }.filter { it.isNotEmpty() }
            parts.isNotEmpty() && parts.all { isValidGbaPart(it) }
        }
    }

    private fun isValidGbaPart(part: String): Boolean {
        val tokens = part.split(Regex("[:\\s]+")).filter { it.isNotEmpty() }
        return when (tokens.size) {
            1 -> {
                val token = tokens[0]
                token.length in 10..16 && token.length % 2 == 0 && token.all(::isHex)
            }
            2 -> {
                val (a, b) = tokens
                a.length in 6..8 && b.length in 2..8 &&
                    a.length % 2 == 0 && b.length % 2 == 0 &&
                    (a.length + b.length) in 8..16 &&
                    a.all(::isHex) && b.all(::isHex)
            }
            else -> false
        }
    }

    /**
     * mGBA Game Boy: Game Genie (XXX-XXX-XXX or XXX-XXX), GameShark (8 hex
     * digits), CodeBreaker (AAAAAA-VV) and VBA (AAAA:VV) lines.
     */
    private fun isValidGb(code: String): Boolean {
        val parts = code.split(GB_SPLIT).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return false
        return parts.all { part ->
            GB_VBA.matches(part) ||
                GB_CODEBREAKER.matches(part) ||
                GB_GAMESHARK.matches(part) ||
                GB_GAME_GENIE.matches(part)
        }
    }

    /**
     * Nestopia NES: Game Genie (6 or 8 letters), Pro Action Rocky (8 hex
     * digits), and raw HHHH:VV or HHHH?CC:VV codes. Delimiters follow the
     * core: spaces, plus, commas, semicolons, dots and underscores.
     */
    private fun isValidNes(code: String): Boolean {
        val parts = code.split(NES_SPLIT).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return false
        return parts.all { part ->
            NES_ADDRESS.matches(part) ||
                NES_ADDRESS_COMPARE.matches(part) ||
                NES_PRO_ACTION_ROCKY.matches(part) ||
                NES_GAME_GENIE.matches(part)
        }
    }

    /** bsnes SNES: Game Genie XXXX-XXXX, Pro Action Replay (8 hex), higan AAAAAA=DD and AAAAAA=CC?DD. */
    private fun isValidSnes(code: String): Boolean {
        val parts = code.split(WHITESPACE).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return false
        return parts.all { part ->
            SNES_GAME_GENIE.matches(part) ||
                SNES_PRO_ACTION_REPLAY.matches(part) ||
                SNES_HIGAN.matches(part) ||
                SNES_HIGAN_COMPARE.matches(part)
        }
    }

    /** melonDS DS: Action Replay 32-bit hex words, optionally separated by +, - or whitespace. */
    private fun isValidNds(code: String): Boolean {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return false
        return NDS_CODE.matches(trimmed)
    }

    /** PCSX-ReARMed: one 8-digit hex address plus a hex value per line. */
    private fun isValidPs1(code: String): Boolean {
        val lines = ps1Lines(code)
        if (lines.isEmpty()) return false
        return lines.all { tokens ->
            tokens.size == 2 && PS1_ADDRESS.matches(tokens[0]) && PS1_VALUE.matches(tokens[1])
        }
    }

    private fun ps1Lines(code: String): List<List<String>> {
        val lines = code.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()
        val out = ArrayList<List<String>>(lines.size)
        for (line in lines) {
            val tokens = line.split(PS1_SPLIT).filter { it.isNotEmpty() }
            if (tokens.size != 2) return emptyList()
            out += tokens
        }
        return out
    }

    /**
     * PPSSPP: CWCheat hex address/value token pairs. Optional _L or _M line
     * prefixes and _C/_S/_G header lines are ignored so database snippets work.
     */
    private fun isValidPsp(code: String): Boolean {
        val tokens = pspTokens(code)
        if (tokens.size < 2 || tokens.size % 2 != 0) return false
        return tokens.all { PSP_HEX.matches(it) }
    }

    private fun pspTokens(code: String): List<String> {
        val tokens = ArrayList<String>()
        for (raw in code.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("_C") || line.startsWith("_S") || line.startsWith("_G")) continue
            for (part in line.split(WHITESPACE)) {
                if (part.isEmpty() || part == "_L" || part == "_M") continue
                tokens += part
            }
        }
        return tokens
    }

    private fun isHex(c: Char): Boolean =
        c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
}

/** Metadata for one save-state slot of a ROM. */
data class GbaSaveSlotInfo(
    val key: String,
    val savedAtMs: Long,
    val hasState: Boolean,
    val hasScreenshot: Boolean,
)

/** Outcome of importing a ROM through the Storage Access Framework. */
sealed interface GbaImportResult {
    data class Success(val rom: GbaRom) : GbaImportResult
    data class Duplicate(val rom: GbaRom) : GbaImportResult
    data class Invalid(val reason: String) : GbaImportResult
    data class Error(val message: String) : GbaImportResult
}

/**
 * User-facing import guidance shared by the store and the library UI.
 * All strings are plain English without em dashes.
 */
object RomImportMessages {
    /** Comma-separated extensions with leading dots, e.g. ".gb, .gbc". */
    fun supportedExtensionsLabel(system: ConsoleSystem? = null): String =
        (system?.extensions ?: ConsoleSystem.allExtensions).joinToString(", ") { ".$it" }

    /**
     * Clear unsupported-extension reason. When [system] is known the message
     * names that system's extensions; otherwise it lists every supported one.
     */
    fun unsupportedExtension(system: ConsoleSystem? = null): String =
        if (system == null) {
            "Unsupported file extension. Supported extensions: ${supportedExtensionsLabel()}."
        } else {
            "Unsupported file extension for ${system.id.uppercase(Locale.ROOT)}. " +
                "Supported extensions: ${supportedExtensionsLabel(system)}."
        }

    /** Guided message for a `.zip` archive picked instead of an extracted ROM. */
    fun zipArchive(): String =
        "ZIP archives are not supported. Extract the game file and import it instead."

    /**
     * Guided message for a `.cue` picked through the single-file picker: a cue
     * sheet only points at its track files, which are not readable without
     * access to the folder that holds them.
     */
    fun cueNeedsFolder(): String =
        "A .cue file needs its track files. Use Add game folder and pick the folder that holds the .cue and its .bin files."
}

/**
 * Reads and validates the cartridge header of a GBA ROM.
 *
 * Layout used (offsets from the start of the ROM):
 *  - 0xA0..0xAB: 12-byte game title, printable ASCII, NUL/space padded
 *  - 0xAC..0xAF: 4-byte game code (first char usually 'A'/'B', last char region)
 *  - 0xB2: fixed value 0x96 required on every GBA cartridge
 *
 * Only the header is inspected here; no emulator code runs. A valid ROM is
 * at least [HEADER_SIZE] bytes and at most [MAX_ROM_BYTES] bytes, and [inspect]
 * additionally rejects `.zip` files by name so an archive picked by mistake is
 * never treated as a cartridge.
 *
 * [Info.suggestedLanguage] is a [SourceLangId.code] hint derived from the last
 * game-code character:
 *  - 'J' -> "ja"
 *  - 'C' -> "zh", or "zh-Hant" when the title contains CHT/TRAD/HANT/CHINESE
 *  - 'K' -> "ko"
 *  - any other ASCII letter (E/P/U/X and the rest) -> "en"
 */
object GbaRomInspector {
    const val HEADER_SIZE = 192
    const val MAX_ROM_BYTES = 64L * 1024L * 1024L

    private const val MIN_NON_GBA_BYTES = 256L
    private const val NES_HEADER_SIZE = 16
    private const val NDS_MAX_BYTES = 512L * 1024L * 1024L
    private const val DISC_MAX_BYTES = 4L * 1024L * 1024L * 1024L
    private const val N3DS_MAX_BYTES = 8L * 1024L * 1024L * 1024L

    private const val TITLE_START = 0xA0
    private const val TITLE_END = 0xAB
    private const val CODE_START = 0xAC
    private const val CODE_END = 0xAF
    private const val FIXED_BYTE_OFFSET = 0xB2
    private const val FIXED_BYTE_VALUE = 0x96

    private const val GB_TITLE_START = 0x134
    private const val GB_TITLE_END = 0x143
    private const val GB_HEADER_READ_BYTES = 0x144
    private const val NDS_TITLE_BYTES = 12

    data class Info(
        val title: String,
        val gameCode: String,
        val suggestedLanguage: String?,
    )

    /** Smallest file size accepted for [system] (empty/truncated files are always rejected). */
    fun minSizeBytes(system: ConsoleSystem): Long = when (system) {
        ConsoleSystem.GBA -> HEADER_SIZE.toLong()
        ConsoleSystem.NES -> NES_HEADER_SIZE.toLong()
        ConsoleSystem.GB,
        ConsoleSystem.NDS,
        ConsoleSystem.SNES,
        ConsoleSystem.PS1,
        ConsoleSystem.PSP,
        ConsoleSystem.N3DS,
        -> MIN_NON_GBA_BYTES
    }

    /** Largest file size accepted for [system] in bytes. */
    fun maxSizeBytes(system: ConsoleSystem): Long = when (system) {
        ConsoleSystem.GBA,
        ConsoleSystem.GB,
        ConsoleSystem.NES,
        ConsoleSystem.SNES,
        -> MAX_ROM_BYTES
        ConsoleSystem.NDS -> NDS_MAX_BYTES
        ConsoleSystem.PS1,
        ConsoleSystem.PSP,
        -> DISC_MAX_BYTES
        ConsoleSystem.N3DS -> N3DS_MAX_BYTES
    }

    /** Human-readable size cap used in error messages, e.g. "64 MB". */
    fun maxSizeLabel(system: ConsoleSystem): String = when (system) {
        ConsoleSystem.GBA,
        ConsoleSystem.GB,
        ConsoleSystem.NES,
        ConsoleSystem.SNES,
        -> "64 MB"
        ConsoleSystem.NDS -> "512 MB"
        ConsoleSystem.PS1,
        ConsoleSystem.PSP,
        -> "4 GB"
        ConsoleSystem.N3DS -> "8 GB"
    }

    /**
     * Validates the file's name, size and header for [system]. Returns null when
     * the file is missing, a `.zip`, too small, too large or fails the system's
     * header checks. GBA keeps the strict cartridge-header validation; other
     * systems use the lightweight checks documented on each branch.
     */
    fun inspect(file: File, system: ConsoleSystem): Info? {
        if (!file.isFile) return null
        if (file.name.lowercase(Locale.ROOT).endsWith(".zip")) return null
        // A PlayStation .cue sheet is a tiny text index (often 100-200 bytes),
        // below the 256-byte floor for binary disc images. Accept a non-empty
        // sheet up to the parser's cap; the tracks themselves are validated by
        // the core when it opens the cue.
        if (system == ConsoleSystem.PS1 && file.extension.equals("cue", ignoreCase = true)) {
            val length = file.length()
            if (length <= 0L || length > Ps1CueSheet.maxCueBytes()) return null
            return Info(title = "", gameCode = "", suggestedLanguage = null)
        }
        val length = file.length()
        if (length < minSizeBytes(system) || length > maxSizeBytes(system)) return null
        return when (system) {
            ConsoleSystem.GBA -> {
                val header = readPrefix(file, HEADER_SIZE) ?: return null
                inspectHeader(header)
            }
            ConsoleSystem.GB -> inspectGameBoy(file, length)
            ConsoleSystem.NES -> inspectNes(file)
            ConsoleSystem.SNES -> Info(title = "", gameCode = "", suggestedLanguage = null)
            ConsoleSystem.NDS -> inspectNds(file)
            ConsoleSystem.PS1,
            ConsoleSystem.PSP,
            ConsoleSystem.N3DS,
            -> Info(title = "", gameCode = "", suggestedLanguage = null)
        }
    }

    /**
     * Validates the file's name, size and header as a GBA ROM. Returns null
     * when the file is missing, a `.zip`, too small, too large or lacks a
     * valid GBA header.
     */
    fun inspect(file: File): Info? = inspect(file, ConsoleSystem.GBA)

    private fun readPrefix(file: File, count: Int): ByteArray? {
        if (count <= 0) return ByteArray(0)
        return runCatching {
            file.inputStream().use { input ->
                val buffer = ByteArray(count)
                var offset = 0
                while (offset < count) {
                    val n = input.read(buffer, offset, count - offset)
                    if (n < 0) return@use null
                    offset += n
                }
                buffer
            }
        }.getOrNull()
    }

    /**
     * Game Boy / Game Boy Color: no strict header requirement (homebrew and
     * custom carts are accepted). Reads the 16-byte title at 0x134..0x143 when
     * present and printable ASCII; otherwise returns a blank title so the
     * store falls back to the file name. No language hint is guessed.
     */
    private fun inspectGameBoy(file: File, length: Long): Info? {
        val readSize = minOf(length, GB_HEADER_READ_BYTES.toLong()).toInt()
        val bytes = readPrefix(file, readSize) ?: return null
        val title = StringBuilder()
        var printable = true
        for (i in GB_TITLE_START..GB_TITLE_END) {
            if (i >= bytes.size) break
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) break
            if (b in 0x20..0x7E) {
                title.append(b.toChar())
            } else {
                printable = false
                break
            }
        }
        return Info(
            title = if (printable) title.toString().trim() else "",
            gameCode = "",
            suggestedLanguage = null,
        )
    }

    /** NES: iNES header magic "NES\x1A" is required; title is left to the file name. */
    private fun inspectNes(file: File): Info? {
        val header = readPrefix(file, NES_HEADER_SIZE) ?: return null
        val magicOk = header[0] == 0x4E.toByte() &&
            header[1] == 0x45.toByte() &&
            header[2] == 0x53.toByte() &&
            header[3] == 0x1A.toByte()
        if (!magicOk) return null
        return Info(title = "", gameCode = "", suggestedLanguage = null)
    }

    /**
     * Nintendo DS: reads the 12-byte UTF-16LE title at 0x00..0x0B when it is
     * printable ASCII; otherwise returns a blank title.
     */
    private fun inspectNds(file: File): Info? {
        val header = readPrefix(file, NDS_TITLE_BYTES) ?: return null
        val title = StringBuilder()
        var printable = true
        var i = 0
        while (i + 1 < header.size) {
            val unit = (header[i].toInt() and 0xFF) or ((header[i + 1].toInt() and 0xFF) shl 8)
            if (unit == 0) break
            if (unit in 0x20..0x7E) {
                title.append(unit.toChar())
            } else {
                printable = false
                break
            }
            i += 2
        }
        return Info(
            title = if (printable) title.toString().trim() else "",
            gameCode = "",
            suggestedLanguage = null,
        )
    }

    /**
     * Validates a header buffer (a full ROM or just its first >= 192 bytes).
     * Blank titles are returned as "" so the caller can fall back to the file
     * name. A blank (zero/space) game code is tolerated and yields a null
     * language hint; non-printable bytes in the game-code region are rejected.
     */
    fun inspectHeader(header: ByteArray): Info? {
        if (header.size < HEADER_SIZE || header.size.toLong() > MAX_ROM_BYTES) return null
        if ((header[FIXED_BYTE_OFFSET].toInt() and 0xFF) != FIXED_BYTE_VALUE) return null

        val title = buildString {
            for (i in TITLE_START..TITLE_END) {
                val b = header[i].toInt() and 0xFF
                if (b == 0) break
                if (b in 0x20..0x7E) append(b.toChar())
            }
        }.trim()

        val code = buildString {
            for (i in CODE_START..CODE_END) {
                val b = header[i].toInt() and 0xFF
                if (b == 0) continue
                if (b !in 0x20..0x7E) return null
                append(b.toChar())
            }
        }.trim()
        // A blank game code is tolerated (some synthetic/homebrew headers leave
        // the region zeroed and get no language hint); non-printable bytes are not.
        return Info(title = title, gameCode = code, suggestedLanguage = suggestLanguage(code, title))
    }

    /** Documented header-only language hint; see the class comment. */
    internal fun suggestLanguage(gameCode: String, title: String): String? {
        val region = gameCode.trim().lastOrNull()?.uppercaseChar() ?: return null
        val upperTitle = title.uppercase(Locale.ROOT)
        return when (region) {
            'J' -> SourceLangId.JA.code
            'C' -> if (
                upperTitle.contains("CHT") ||
                upperTitle.contains("TRAD") ||
                upperTitle.contains("HANT") ||
                upperTitle.contains("CHINESE")
            ) {
                SourceLangId.ZH_HANT.code
            } else {
                SourceLangId.ZH.code
            }
            'K' -> SourceLangId.KO.code
            in 'A'..'Z' -> SourceLangId.EN.code
            else -> null
        }
    }
}

/**
 * Lightweight, offline script/language detection for text sampled from a ROM
 * (title screen, dialogue, menus). It is not a statistical language identifier:
 *
 *  - Kana present -> Japanese.
 *  - Hangul present -> Korean.
 *  - Thai script letters present -> Thai.
 *  - Hanzi without kana -> Simplified vs Traditional Chinese by comparing how
 *    many characters OpenCC changes when converting the text to Traditional
 *    versus to Simplified. A tie returns [fallback].
 *  - Latin letters only -> English once at least [MIN_LATIN_LETTERS] letters
 *    are present; shorter fragments return [fallback].
 *  - Digits, punctuation, symbols or empty text -> null (nothing meaningful).
 *  - Any other script letters -> [fallback] (unsupported, treated as ambiguous).
 */
object GbaLanguageDetector {
    const val MIN_LATIN_LETTERS = 4

    /**
     * Detects a source language for [text]. Returns null when the text has no
     * meaningful letters or Hanzi at all. [fallback] is returned only when the
     * text is ambiguous (a short Latin fragment, an unsupported script, or a
     * Chinese script tie).
     */
    fun detectFromText(
        text: String,
        fallback: SourceLangId = SourceLangId.JA,
    ): SourceLangId? {
        if (text.isBlank()) return null
        var kana = 0
        var hangul = 0
        var hanzi = 0
        var thai = 0
        var latin = 0
        var otherLetters = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when {
                isKana(cp) -> kana++
                isHangul(cp) -> hangul++
                isHanzi(cp) -> hanzi++
                isThaiLetter(cp) -> thai++
                isLatinLetter(cp) -> latin++
                Character.isLetter(cp) -> otherLetters++
            }
        }
        if (kana > 0) return SourceLangId.JA
        if (hangul > 0) return SourceLangId.KO
        // Thai is a strong script signal even when a line mixes in Latin
        // labels or digits (HP 100 / เลือด). Checked before Hanzi because Thai
        // vowels and tone marks are distinct code points.
        if (thai > 0) return SourceLangId.TH
        if (hanzi > 0) return detectChineseScript(text, fallback)
        if (latin > 0) {
            return if (latin >= MIN_LATIN_LETTERS) SourceLangId.EN else fallback
        }
        if (otherLetters > 0) return fallback
        return null
    }

    /**
     * Decides Simplified ([SourceLangId.ZH]) versus Traditional
     * ([SourceLangId.ZH_HANT]) Chinese from how OpenCC conversion changes the
     * text. Simplified text changes more when converted to Traditional; a tie
     * (or text without Hanzi / conversion failure) returns [fallback].
     */
    fun detectChineseScript(
        text: String,
        fallback: SourceLangId = SourceLangId.ZH,
    ): SourceLangId {
        if (text.isBlank()) return fallback
        var hasHanzi = false
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (isHanzi(cp)) {
                hasHanzi = true
                break
            }
        }
        if (!hasHanzi) return fallback

        val toTraditional = runCatching { ZhConverterUtil.toTraditional(text) }.getOrNull() ?: return fallback
        val toSimplified = runCatching { ZhConverterUtil.toSimple(text) }.getOrNull() ?: return fallback
        // Changes needed to turn the text into Traditional = Simplified-only chars.
        val simplifiedChars = diffCount(text, toTraditional)
        // Changes needed to turn the text into Simplified = Traditional-only chars.
        val traditionalChars = diffCount(text, toSimplified)
        return when {
            simplifiedChars > traditionalChars -> SourceLangId.ZH
            traditionalChars > simplifiedChars -> SourceLangId.ZH_HANT
            else -> fallback
        }
    }

    private fun diffCount(a: String, b: String): Int {
        if (a == b) return 0
        val n = maxOf(a.length, b.length)
        var diff = 0
        for (i in 0 until n) {
            val ca = if (i < a.length) a[i] else '\u0000'
            val cb = if (i < b.length) b[i] else '\u0000'
            if (ca != cb) diff++
        }
        return diff
    }

    internal fun isKana(cp: Int): Boolean =
        cp in 0x3040..0x309F || // Hiragana
            cp in 0x30A0..0x30FF || // Katakana
            cp in 0x31F0..0x31FF || // Katakana Phonetic Extensions
            cp in 0xFF66..0xFF9F // Halfwidth Katakana

    internal fun isHanzi(cp: Int): Boolean =
        cp in 0x3400..0x4DBF || // CJK Unified Ideographs Extension A
            cp in 0x4E00..0x9FFF || // CJK Unified Ideographs
            cp in 0xF900..0xFAFF || // CJK Compatibility Ideographs
            cp in 0x20000..0x2A6DF || // Extension B
            cp in 0x2A700..0x2EBEF || // Extensions C-F
            cp in 0x30000..0x323AF // Extensions G-H

    internal fun isHangul(cp: Int): Boolean =
        cp in 0xAC00..0xD7A3 || // Hangul Syllables
            cp in 0x1100..0x11FF || // Hangul Jamo
            cp in 0x3130..0x318F || // Hangul Compatibility Jamo
            cp in 0xA960..0xA97F || // Hangul Jamo Extended-A
            cp in 0xD7B0..0xD7FF // Hangul Jamo Extended-B

    /**
     * Thai letters (consonants and vowel letters) in the Thai block
     * U+0E00..U+0E7F. Combining vowels and tone marks are not letters, so a
     * lone mark or Thai punctuation never counts as Thai text.
     */
    internal fun isThaiLetter(cp: Int): Boolean =
        cp in 0x0E00..0x0E7F && Character.isLetter(cp)

    internal fun isLatinLetter(cp: Int): Boolean =
        cp in 'A'.code..'Z'.code ||
            cp in 'a'.code..'z'.code ||
            (Character.isLetter(cp) && (
                cp in 0x00C0..0x024F || // Latin-1 Supplement + Extended-A/B letters
                    cp in 0x1E00..0x1EFF // Latin Extended Additional
                ))
}
