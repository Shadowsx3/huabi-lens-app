package com.huabi.lens.media

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure naming, extension and MIME rules shared by [MediaSaver] and its
 * callers. Kept free of Android framework types (apart from nothing at all)
 * so the sanitize/extension/MIME matrix is JVM-testable without Robolectric.
 *
 * Every public name rule returns a single safe path segment: path
 * separators, control characters and characters shared storage rejects are
 * folded to '-', leading/trailing dots and spaces are dropped, and the base
 * is capped so a long sentence never becomes an illegal filename.
 */
object MediaNaming {

    const val DEFAULT_BASE_NAME = "huabi-media"
    const val MAX_BASE_NAME_LENGTH = 80
    private const val TIME_PATTERN = "yyyyMMdd-HHmmss"

    private val IMAGE_MIME_BY_EXT = mapOf(
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp",
    )

    private val AUDIO_MIME_BY_EXT = mapOf(
        "wav" to "audio/wav",
        "mp3" to "audio/mpeg",
        "ogg" to "audio/ogg",
        "oga" to "audio/ogg",
        "opus" to "audio/opus",
        "m4a" to "audio/mp4",
        "aac" to "audio/aac",
        "flac" to "audio/flac",
        "webm" to "audio/webm",
    )

    private val DOCUMENT_MIME_BY_EXT = mapOf(
        "txt" to "text/plain",
        "tsv" to "text/tab-separated-values",
        "csv" to "text/csv",
        "json" to "application/json",
        "md" to "text/markdown",
        "html" to "text/html",
        "htm" to "text/html",
        "xml" to "application/xml",
        "pdf" to "application/pdf",
    )

    /** Every extension this app knows how to name; [withMediaExtension]
     *  replaces a trailing one of these with the resolved type's extension. */
    private val KNOWN_EXTENSIONS: Set<String> =
        IMAGE_MIME_BY_EXT.keys + AUDIO_MIME_BY_EXT.keys + DOCUMENT_MIME_BY_EXT.keys

    /**
     * Turn arbitrary caller text into one safe filename segment. Unicode
     * letters (Japanese, Chinese, Thai, accents) are preserved; path
     * separators, control characters and `:*?"<>|` become '-', whitespace
     * runs collapse to a single space, repeated '-' collapse, and a name
     * that ends up empty or only dots falls back to [fallback]. The result
     * never contains '/' or '\' and is never "." or "..".
     */
    fun sanitizeMediaName(raw: String, fallback: String = DEFAULT_BASE_NAME): String {
        val replaced = buildString(raw.length) {
            for (ch in raw) {
                val bad = ch.isISOControl() || ch.code == 0x7F ||
                    ch == '/' || ch == '\\' || ch == ':' || ch == '*' ||
                    ch == '?' || ch == '"' || ch == '<' || ch == '>' || ch == '|'
                append(if (bad) '-' else ch)
            }
        }
        val collapsed = replaced.trim()
            .replace(Regex("\\s+"), " ")
            .replace(Regex("-{2,}"), "-")
            .replace(Regex("\\.{2,}"), ".")
            .trim('-', ' ', '.')
        val limited = if (collapsed.length > MAX_BASE_NAME_LENGTH) {
            collapsed.take(MAX_BASE_NAME_LENGTH).trim('-', ' ', '.')
        } else {
            collapsed
        }
        return if (limited.isEmpty() || limited == "." || limited == "..") fallback else limited
    }

    /** Lowercase alphanumeric extension without a leading dot. */
    fun normalizeExtension(ext: String): String {
        val cleaned = ext.trim().trimStart('.').lowercase(Locale.ROOT)
            .filter { it in 'a'..'z' || it in '0'..'9' }
        return cleaned.ifEmpty { "bin" }
    }

    /**
     * Clean default name: sanitized [prefix] (spaces become '-'), a local
     * `yyyyMMdd-HHmmss` stamp for [timeMs], and the normalized [ext], e.g.
     * `huabi-image-20261228-142530.png`. [timeZone] and [locale] exist so
     * tests are deterministic; production uses the device's zone.
     */
    fun mediaDisplayName(
        prefix: String,
        ext: String,
        timeMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.US,
    ): String {
        val base = sanitizeMediaName(prefix).replace(' ', '-').ifEmpty { DEFAULT_BASE_NAME }
        val stamp = SimpleDateFormat(TIME_PATTERN, locale).apply { this.timeZone = timeZone }
            .format(Date(timeMs))
        return "$base-$stamp.${normalizeExtension(ext)}"
    }

    /**
     * Ensure [displayName] ends with [ext]. A trailing extension already
     * equal to [ext] (case-insensitive) is kept as typed; a different known
     * media extension is replaced so `photo.png` saved as JPEG becomes
     * `photo.jpg`, not `photo.png.jpg`; any other name (including dotted
     * versions like `notes.v2`) gets `.ext` appended.
     */
    fun withMediaExtension(displayName: String, ext: String): String {
        val safeExt = normalizeExtension(ext)
        val base = sanitizeMediaName(displayName)
        val dot = base.lastIndexOf('.')
        if (dot > 0) {
            val current = base.substring(dot + 1).lowercase(Locale.ROOT)
            if (current == safeExt) return base
            if (current in KNOWN_EXTENSIONS) return base.substring(0, dot) + "." + safeExt
        }
        return "$base.$safeExt"
    }

    /** Canonical MIME for a supported image type, or null when unknown. */
    fun normalizeImageMime(mime: String?): String? {
        val clean = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when (clean) {
            "image/jpeg", "image/jpg", "image/pjpeg" -> "image/jpeg"
            "image/png" -> "image/png"
            "image/webp" -> "image/webp"
            else -> null
        }
    }

    /** Canonical MIME for a supported audio type, or null when unknown. */
    fun normalizeAudioMime(mime: String?): String? {
        val clean = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when (clean) {
            "audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave" -> "audio/wav"
            "audio/mpeg", "audio/mp3", "audio/mpeg3", "audio/x-mpeg-3" -> "audio/mpeg"
            "audio/ogg", "application/ogg", "audio/vorbis" -> "audio/ogg"
            "audio/opus" -> "audio/opus"
            "audio/mp4", "audio/m4a", "audio/x-m4a" -> "audio/mp4"
            "audio/aac", "audio/aacp" -> "audio/aac"
            "audio/flac", "audio/x-flac" -> "audio/flac"
            "audio/webm" -> "audio/webm"
            else -> null
        }
    }

    /** Canonical MIME for a document export; empty or unknown falls back to
     *  a generic binary stream so MediaStore still accepts the row. */
    fun normalizeDocumentMime(mime: String?): String {
        val clean = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when (clean) {
            "" -> "application/octet-stream"
            "text/tsv" -> "text/tab-separated-values"
            "text/json", "application/x-json" -> "application/json"
            "text/x-markdown" -> "text/markdown"
            "text/xml" -> "application/xml"
            "text/htm" -> "text/html"
            else -> clean
        }
    }

    /** Canonical extension for a MIME type (no dot). Unknown types get their
     *  sanitized subtype, with generic octet-stream/binary mapped to "bin". */
    fun extensionForMime(mime: String?): String {
        val clean = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (clean.isEmpty()) return "bin"
        IMAGE_MIME_BY_EXT.entries.firstOrNull { it.value == normalizeImageMime(clean) }?.let { return it.key }
        normalizeAudioMime(clean)?.let { canonical ->
            AUDIO_MIME_BY_EXT.entries.firstOrNull { it.value == canonical }?.let { return it.key }
        }
        val docCanonical = normalizeDocumentMime(clean)
        DOCUMENT_MIME_BY_EXT.entries.firstOrNull { it.value == docCanonical }?.let { return it.key }
        val subtype = clean.substringAfter('/', "").substringBefore('+')
        if (subtype.isEmpty() || subtype == "octet-stream" || subtype == "binary" || subtype == "x-unknown") {
            return "bin"
        }
        return normalizeExtension(subtype).ifEmpty { "bin" }
    }

    /** Canonical MIME for a file extension, or null when unknown. */
    fun mimeForExtension(ext: String?): String? {
        val clean = ext?.trim()?.trimStart('.')?.lowercase(Locale.ROOT).orEmpty()
        if (clean.isEmpty()) return null
        return IMAGE_MIME_BY_EXT[clean]
            ?: AUDIO_MIME_BY_EXT[clean]
            ?: DOCUMENT_MIME_BY_EXT[clean]
    }

    fun imageMimeForFileName(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return IMAGE_MIME_BY_EXT[ext]
    }

    fun audioMimeForFileName(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return AUDIO_MIME_BY_EXT[ext]
    }

    /** Sniff JPEG/PNG/WebP from the leading bytes; null when not one. */
    fun sniffImageMime(bytes: ByteArray): String? {
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        ) return "image/jpeg"
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
        ) return "image/png"
        if (bytes.size >= 12 &&
            ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WEBP"
        ) return "image/webp"
        return null
    }

    /** Sniff WAV/OGG/FLAC/MP3/M4A/AAC from the leading bytes; null when not
     *  one of the formats this exporter writes. */
    fun sniffAudioMime(bytes: ByteArray): String? {
        if (bytes.size >= 12 && ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WAVE") {
            return "audio/wav"
        }
        if (bytes.size >= 4 && ascii(bytes, 0, 4) == "OggS") return "audio/ogg"
        if (bytes.size >= 4 && ascii(bytes, 0, 4) == "fLaC") return "audio/flac"
        if (bytes.size >= 3 && ascii(bytes, 0, 3) == "ID3") return "audio/mpeg"
        if (bytes.size >= 12 && ascii(bytes, 4, 4) == "ftyp") {
            val brand = ascii(bytes, 8, 4)
            if (brand.startsWith("M4A") || brand.startsWith("M4B") ||
                brand == "mp42" || brand == "mp41" || brand == "isom"
            ) return "audio/mp4"
        }
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF) {
                // ADTS AAC: sync word 0xFFF with layer bits 00.
                if ((b1 and 0xF6) == 0xF0) return "audio/aac"
                // MPEG audio frame sync: 11 sync bits, non-zero layer, valid bitrate.
                if ((b1 and 0xE0) == 0xE0 && (b1 and 0x06) != 0) return "audio/mpeg"
            }
        }
        return null
    }

    fun sniffMime(bytes: ByteArray): String? = sniffImageMime(bytes) ?: sniffAudioMime(bytes)

    /** Leading bytes of [file] (up to [max] bytes); empty when unreadable. */
    internal fun readHeader(file: File, max: Int = 16): ByteArray = try {
        file.inputStream().use { input ->
            val buffer = ByteArray(max)
            val count = input.read(buffer)
            if (count <= 0) ByteArray(0) else buffer.copyOf(count)
        }
    } catch (_: Throwable) {
        ByteArray(0)
    }

    /** MIME of an image file from its magic bytes first, then its extension. */
    fun imageMimeForFile(file: File): String? =
        sniffImageMime(readHeader(file)) ?: imageMimeForFileName(file.name)

    /** MIME of an audio file from its magic bytes first, then its extension. */
    fun audioMimeForFile(file: File): String? =
        sniffAudioMime(readHeader(file)) ?: audioMimeForFileName(file.name)

    /**
     * Safe relative sub-folder under Downloads/Huabi Lens: each segment goes
     * through [sanitizeMediaName], empty/./.. segments vanish, at most four
     * levels remain, and the result never starts or ends with '/'.
     */
    fun sanitizeRelativeSubdir(subdir: String): String {
        val parts = subdir.replace('\\', '/').split('/')
            .map { sanitizeMediaName(it, fallback = "") }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
        return parts.take(4).joinToString("/")
    }

    private fun ascii(bytes: ByteArray, offset: Int, length: Int): String {
        if (offset < 0 || length <= 0 || offset + length > bytes.size) return ""
        val chars = CharArray(length)
        for (i in 0 until length) {
            chars[i] = (bytes[offset + i].toInt() and 0xFF).toChar()
        }
        return String(chars)
    }
}
