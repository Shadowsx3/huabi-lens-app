package com.huabi.lens.emulator

import com.github.houbb.opencc4j.util.ZhConverterUtil
import com.huabi.lens.language.SourceLangId
import java.io.File
import java.util.Locale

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
)

/**
 * A user-imported GBA ROM. [id] is the lower-case SHA-256 hex digest of the
 * ROM bytes, so identical content always maps to the same library entry.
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
)

/** A single cheat entry. [code] is the raw user-entered code string. */
data class GbaCheat(
    val id: String,
    val name: String,
    val code: String,
    /** New cheats start off until the player checks them in the list. */
    val enabled: Boolean = false,
)

/**
 * Lightweight syntax validation for GameShark / CodeBreaker / Action Replay
 * GBA codes before they are stored. Accepts hex address+value pairs with a
 * space or colon (8+4, 8+8, 8+2, etc.), solid hex runs of 8-16 digits, and
 * `+`/newline-separated combinations. Rejects arbitrary text so an invalid
 * code cannot be armed silently.
 */
object GbaCheatCodes {
    fun isValid(code: String): Boolean {
        val lines = code.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return false
        return lines.all { line ->
            val parts = line.split('+').map { it.trim() }.filter { it.isNotEmpty() }
            parts.isNotEmpty() && parts.all { isValidPart(it) }
        }
    }

    private fun isValidPart(part: String): Boolean {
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

    private const val TITLE_START = 0xA0
    private const val TITLE_END = 0xAB
    private const val CODE_START = 0xAC
    private const val CODE_END = 0xAF
    private const val FIXED_BYTE_OFFSET = 0xB2
    private const val FIXED_BYTE_VALUE = 0x96

    data class Info(
        val title: String,
        val gameCode: String,
        val suggestedLanguage: String?,
    )

    /**
     * Validates the file's name, size and header. Returns null when the file is
     * missing, a `.zip`, too small, too large or lacks a valid GBA header.
     */
    fun inspect(file: File): Info? {
        if (!file.isFile) return null
        if (file.name.lowercase(Locale.ROOT).endsWith(".zip")) return null
        val length = file.length()
        if (length < HEADER_SIZE || length > MAX_ROM_BYTES) return null
        val header = ByteArray(HEADER_SIZE)
        val readOk = runCatching {
            file.inputStream().use { input ->
                var offset = 0
                while (offset < header.size) {
                    val n = input.read(header, offset, header.size - offset)
                    if (n < 0) return@use false
                    offset += n
                }
                true
            }
        }.getOrNull() ?: false
        if (!readOk) return null
        return inspectHeader(header)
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
                isLatinLetter(cp) -> latin++
                Character.isLetter(cp) -> otherLetters++
            }
        }
        if (kana > 0) return SourceLangId.JA
        if (hangul > 0) return SourceLangId.KO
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

    internal fun isLatinLetter(cp: Int): Boolean =
        cp in 'A'.code..'Z'.code ||
            cp in 'a'.code..'z'.code ||
            (Character.isLetter(cp) && (
                cp in 0x00C0..0x024F || // Latin-1 Supplement + Extended-A/B letters
                    cp in 0x1E00..0x1EFF // Latin Extended Additional
                ))
}
