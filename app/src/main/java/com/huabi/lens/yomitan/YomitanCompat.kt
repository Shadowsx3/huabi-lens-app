package com.huabi.lens.yomitan

import com.huabi.lens.language.ChineseScriptVariant
import com.huabi.lens.translation.ChineseScriptConverter
import com.google.gson.stream.JsonReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PushbackInputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Format-compatibility helpers shared by the Yomitan importers: UTF-8 BOM
 * tolerance, zip-entry de-duplication, media path normalization and the
 * H/L-pitch-pattern conversion. Pure JVM so each rule is unit-testable
 * without SQLite or Android.
 */

/**
 * Skips a leading UTF-8 byte-order mark (EF BB BF) from [this] stream. JSON
 * files written by Windows tools (or re-encoded through editors) often carry
 * one; Yomitan's own importer reads banks with `TextDecoder`, which strips a
 * BOM transparently, so a BOM-prefixed dictionary imports there while a
 * strict `JsonReader` here would reject the whole bank (and index.json).
 * A stream without a BOM is replayed byte-for-byte.
 */
internal fun InputStream.skipUtf8Bom(): InputStream {
    val pushback = PushbackInputStream(this, 3)
    val head = ByteArray(3)
    var n = 0
    while (n < 3) {
        val r = pushback.read(head, n, 3 - n)
        if (r < 0) break
        n += r
    }
    val hasBom = n == 3 &&
        head[0] == 0xEF.toByte() &&
        head[1] == 0xBB.toByte() &&
        head[2] == 0xBF.toByte()
    if (!hasBom && n > 0) pushback.unread(head, 0, n)
    return pushback
}

/** A UTF-8 [JsonReader] over [input] that tolerates a leading BOM. */
internal fun bomStrippedJsonReader(input: InputStream): JsonReader =
    JsonReader(InputStreamReader(input.skipUtf8Bom().buffered(), Charsets.UTF_8))

/** Drops a leading U+FEFF from already-decoded text. */
internal fun String.stripUtf8Bom(): String =
    if (isNotEmpty() && this[0] == '\uFEFF') substring(1) else this

/**
 * The archive's file entries with duplicate names collapsed the way
 * Yomitan's importer collapses them: the file map is keyed by entry name, so
 * a later entry of the same name replaces an earlier one while keeping the
 * original iteration position. Directory entries are dropped. Without this,
 * a zip carrying a stale duplicate `term_bank_1.json` (common when an
 * archive is re-zipped by appending) would be validated and ingested twice,
 * duplicating every definition.
 */
internal fun ZipFile.uniqueFileEntries(): List<ZipEntry> {
    val byName = LinkedHashMap<String, ZipEntry>()
    val entries = entries()
    while (entries.hasMoreElements()) {
        val entry = entries.nextElement()
        if (entry.isDirectory) continue
        byName[entry.name] = entry
    }
    return byName.values.toList()
}

/**
 * Normalizes a zip-relative media path for storage/lookup: strips leading
 * `./` and `/` prefixes that zip tools and some converters prepend. Yomitan
 * keys media by the archive path as written, so structured content normally
 * references the same spelling; normalizing makes the mismatched spellings
 * seen in packages created by generic zip tools resolve instead of silently
 * dropping the image.
 */
internal fun normalizeMediaPath(path: String): String {
    var p = path
    while (true) {
        p = when {
            p.startsWith("./") -> p.substring(2)
            p.startsWith("/") -> p.substring(1)
            else -> return p
        }
    }
}

/**
 * Opens a dictionary archive, falling back to the Japanese Windows code page
 * (CP932/Shift_JIS) when the central directory's entry names are not valid
 * UTF-8. Yomitan-exported zips set the UTF-8 flag and decode on the first
 * try; archives re-zipped by Japanese Windows tools frequently carry CP932
 * filename bytes without that flag, which makes Java's default UTF-8
 * `ZipFile` throw ("invalid CEN header (bad entry name)") before we can read
 * a single entry. The fallback is only tried after the default open fails,
 * and the original exception is rethrown if the archive is genuinely bad.
 */
internal fun openYomitanZip(file: File): ZipFile {
    try {
        return ZipFile(file)
    } catch (first: Exception) {
        try {
            return ZipFile(file, ZipFile.OPEN_READ, Charset.forName("Shift_JIS"))
        } catch (_: Exception) {
            throw first
        }
    }
}

/**
 * True when every character of [text] is kana (hiragana, katakana, the
 * prolonged sound mark, the middle dot or halfwidth katakana). Used to
 * decide whether a reading-index fallback may match rows of ANY written
 * form (a kana lookup legitimately reaches kanji headwords pronounced that
 * way) or only kana-only headwords (a kanji lookup must never pull an
 * unrelated kanji homophone through its reading).
 */
internal fun isKanaOnlyTerm(text: String): Boolean {
    if (text.isEmpty()) return false
    return text.all { c ->
        c in '\u3040'..'\u309F' || // hiragana
            c in '\u30A0'..'\u30FF' || // katakana (includes ー \u30FC)
            c in '\uFF61'..'\uFF9F' || // halfwidth katakana
            c == '・'
    }
}

/** Bounds for the optional Chinese script-variant retry. */
private const val MAX_VARIANT_TERM_CHARS = 64
private const val MAX_VARIANT_RESULT_CHARS = 128

/**
 * Alternate script/spelling forms of a Chinese [term] for the imported-term
 * fallback: Simplified -> Traditional (generic, Taiwan and Hong Kong
 * conversions) and Traditional -> Simplified, through the app's existing
 * OpenCC helpers. Ordered, de-duplicated, capped to four forms (every
 * conversion is plain dictionary lookup over a short word). Failures inside
 * OpenCC are swallowed: variant retry is optional enrichment and must never
 * sink a lookup.
 */
internal fun chineseVariantTerms(term: String): List<String> {
    if (term.isEmpty() || term.length > MAX_VARIANT_TERM_CHARS) return emptyList()
    val out = LinkedHashSet<String>()
    fun add(variant: ChineseScriptVariant, inputIsTraditional: Boolean) {
        val converted = try {
            ChineseScriptConverter.forVariant(variant, inputIsTraditional)?.convert(term)
        } catch (_: Exception) {
            null
        } ?: return
        if (converted.isNotEmpty() && converted != term && converted.length <= MAX_VARIANT_RESULT_CHARS) {
            out += converted
        }
    }
    add(ChineseScriptVariant.TRADITIONAL, inputIsTraditional = false)
    add(ChineseScriptVariant.TRADITIONAL_TW, inputIsTraditional = false)
    add(ChineseScriptVariant.TRADITIONAL_HK, inputIsTraditional = false)
    add(ChineseScriptVariant.SIMPLIFIED, inputIsTraditional = true)
    return out.toList()
}

/**
 * Pitch-accent position decoding. Yomitan's term-meta `pitch` schema allows
 * each `position` to be either a non-negative integer downstep (0 =
 * heiban) or an `H`/`L` pattern string ("LHHL"; an extra trailing level
 * describes the suffix). Some older converters also emit the downstep as a
 * numeric string ("2"). All three forms resolve to the integer downstep the
 * `pitch` table stores.
 */
internal object PitchData {

    /** Non-negative integral downstep from a JSON number, else null. */
    fun downstepFromNumber(value: Double): Int? {
        if (!value.isFinite() || value < 0 || value > 1_000_000) return null
        val rounded = Math.rint(value)
        if (rounded != value) return null
        return rounded.toInt()
    }

    /**
     * Downstep from a string position: an all-digit string is an integer
     * downstep; an all-`H`/`L` string is a pitch pattern whose downstep is
     * the index of the first `L` after an `H` (0 when the pitch never
     * falls: heiban). Anything else is unusable (null).
     *
     * Pattern proof: "HL" (atamadaka, 1 mora + suffix L) -> 1;
     * "HHLL" -> 2; "LHHL" (odaka, 3 morae + suffix L) -> 3;
     * "LHLL" (nakadaka, accent 2) -> 2; "LHHH" (heiban) -> 0.
     */
    fun downstepFromString(raw: String): Int? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        if (s.all { it in '0'..'9' }) return s.toIntOrNull()
        if (!s.all { it == 'H' || it == 'L' }) return null
        var sawHigh = false
        for (i in s.indices) {
            when (s[i]) {
                'H' -> sawHigh = true
                'L' -> if (sawHigh) return i
            }
        }
        return 0
    }
}
