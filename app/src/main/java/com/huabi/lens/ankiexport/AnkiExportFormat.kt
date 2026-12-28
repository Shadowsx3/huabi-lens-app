package com.huabi.lens.ankiexport

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure text, naming, id and media helpers for the `.apkg` exporter. No
 * Android types live here so the rules can be unit-tested on the plain JVM.
 */
object AnkiExportFormat {

    const val DEFAULT_DECK_NAME = "Huabi Lens"
    const val DEFAULT_MODEL_NAME = "Huabi Lens"
    const val REVERSE_MODEL_NAME = "Huabi Lens (Reversed)"
    const val CLOZE_MODEL_NAME = "Huabi Lens Cloze"

    /** Anki maps cloze card `ord` to `min(clozeNumber - 1, 499)`, so only c1..c500 make cards. */
    const val MAX_CLOZE_NUMBER = 500

    const val MAX_DECK_NAME_LENGTH = 120
    const val MAX_MODEL_NAME_LENGTH = 80
    const val MAX_TAG_LENGTH = 60
    const val MAX_MEDIA_NAME_LENGTH = 120
    const val MAX_SORT_TEXT_LENGTH = 1_000

    const val APKG_FILE_PREFIX = "Huabi-Lens"
    const val APKG_EXTENSION = "apkg"

    /** Anki's guid alphabet (the 91 printable ASCII characters it generates from). */
    private const val BASE91_ALPHABET =
        "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!#\$%&()*+,-./:;<=>?@[]^_`{|}~"

    private val MEDIA_TOKEN = Regex("\\{\\{(img|sound):([^{}\\r\\n]+)\\}\\}|\\[sound:([^\\[\\]\\r\\n]+)\\]")

    /** Same deletion grammar as `ClozeSupport`: `{{cN::answer}}` or `{{cN::answer::hint}}`. */
    private val CLOZE_SPAN = Regex(
        """\{\{c(\d+)::(.*?)(?:::(.*?))?\}\}""",
        RegexOption.DOT_MATCHES_ALL,
    )

    private val FORBIDDEN_NAME_CHARS = setOf('<', '>', '"', '\\', '/', '|', '?', '*')
    private val FORBIDDEN_DECK_CHARS = FORBIDDEN_NAME_CHARS + ':'

    // ── Names ────────────────────────────────────────────────────────────

    /**
     * Sanitizes a deck name for Anki: `::` sub-deck separators are kept,
     * forbidden and control characters become spaces, whitespace collapses,
     * empty components and trailing dots are dropped, and a blank result
     * falls back to [DEFAULT_DECK_NAME].
     */
    fun sanitizeDeckName(raw: String): String {
        val parts = raw.split("::")
            .map { sanitizeNamePart(it, FORBIDDEN_DECK_CHARS) }
            .filter { it.isNotEmpty() }
        var name = if (parts.isEmpty()) DEFAULT_DECK_NAME else parts.joinToString("::")
        if (name.length > MAX_DECK_NAME_LENGTH) {
            name = name.take(MAX_DECK_NAME_LENGTH).trim().trimEnd(':', ' ')
            if (name.isEmpty()) name = DEFAULT_DECK_NAME
        }
        // Anki keeps one built-in deck called "Default"; normalize its casing
        // so it maps to deck id 1 instead of creating a second default deck.
        return if (name.equals("Default", ignoreCase = true)) "Default" else name
    }

    /**
     * Appends a stable numeric suffix to the last component of a deck name
     * (so `Parent::Child` becomes `Parent::Child (2)`) while keeping the name
     * within [MAX_DECK_NAME_LENGTH] and preserving `::` hierarchy.
     */
    internal fun numberedDeckName(base: String, number: Int): String {
        val suffix = " ($number)"
        val sep = base.lastIndexOf("::")
        val head = if (sep >= 0) base.substring(0, sep + 2) else ""
        var tail = if (sep >= 0) base.substring(sep + 2) else base
        val room = MAX_DECK_NAME_LENGTH - head.length - suffix.length
        if (room < 1) {
            val trimmed = base.take((MAX_DECK_NAME_LENGTH - suffix.length).coerceAtLeast(1)).trim().trimEnd(':', ' ')
            return (trimmed + suffix).take(MAX_DECK_NAME_LENGTH)
        }
        if (tail.length > room) {
            tail = tail.take(room).trim().trimEnd('.', ' ')
        }
        if (tail.isEmpty()) tail = "Deck".take(room.coerceAtMost(4))
        return head + tail + suffix
    }

    /** Sanitizes a note-type name: no hierarchy, forbidden characters become spaces. */
    fun sanitizeModelName(raw: String): String {
        var name = sanitizeNamePart(raw, FORBIDDEN_DECK_CHARS)
        if (name.length > MAX_MODEL_NAME_LENGTH) name = name.take(MAX_MODEL_NAME_LENGTH).trim().trimEnd(' ', '.')
        return name.ifEmpty { DEFAULT_MODEL_NAME }
    }

    private fun sanitizeNamePart(raw: String, forbidden: Set<Char>): String {
        val sb = StringBuilder(raw.length)
        var pendingSpace = false
        for (ch in raw) {
            when {
                ch.isISOControl() || ch in forbidden || ch.isWhitespace() || Character.isSpaceChar(ch) -> {
                    if (sb.isNotEmpty()) pendingSpace = true
                }
                else -> {
                    if (pendingSpace) {
                        sb.append(' ')
                        pendingSpace = false
                    }
                    sb.append(ch)
                }
            }
        }
        return sb.toString().trim().trim('.')
    }

    /** `lang::ja` style language tag; blank or unknown falls back to `und`. */
    fun languageTag(raw: String): String {
        val cleaned = raw.trim().lowercase(Locale.ROOT)
            .map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '-' }
            .joinToString("")
            .trim('-')
            .take(24)
        return "lang::" + cleaned.ifEmpty { "und" }
    }

    /**
     * A single Anki tag: whitespace, control characters and double quotes are
     * not allowed, so they become underscores. Case is preserved; callers
     * de-duplicate and [AnkiExportFormat] joins them with single spaces.
     */
    fun sanitizeTag(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.trim()) {
            when {
                ch.isISOControl() || ch.isWhitespace() || Character.isSpaceChar(ch) || ch == '"' -> {
                    if (sb.isNotEmpty() && sb.last() != '_') sb.append('_')
                }
                else -> sb.append(ch)
            }
        }
        return sb.toString().trim('_').take(MAX_TAG_LENGTH).trim('_')
    }

    /** De-duplicates tags case-insensitively (first spelling wins) and sanitizes each. */
    fun sanitizeTags(raw: List<String>): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>(raw.size)
        for (item in raw) {
            val tag = sanitizeTag(item)
            if (tag.isEmpty()) continue
            if (seen.add(tag.lowercase(Locale.ROOT))) out += tag
        }
        return out
    }

    // ── File names ───────────────────────────────────────────────────────

    /**
     * Suggested package file name: `Huabi-Lens-<deck>-<yyyy-MM-dd>.apkg`.
     * The deck part is reduced to letters and digits joined by hyphens.
     */
    fun suggestedFileName(deckName: String, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val sanitized = sanitizeDeckName(deckName)
        val date = DateTimeFormatter.ISO_LOCAL_DATE.format(Instant.ofEpochMilli(nowMs).atZone(zone))
        // The app's own default deck name is already the file prefix; avoid
        // "Huabi-Lens-Huabi-Lens-..." and use the short form for the default.
        val slug = fileSlug(sanitized)
        val deckPart = if (sanitized.equals(DEFAULT_DECK_NAME, ignoreCase = true) || slug.isEmpty()) {
            ""
        } else {
            "-$slug"
        }
        return "$APKG_FILE_PREFIX$deckPart-$date.$APKG_EXTENSION"
    }

    internal fun fileSlug(deckName: String): String {
        val sb = StringBuilder()
        var lastDash = true
        for (ch in deckName) {
            if (ch.isLetterOrDigit()) {
                sb.append(ch)
                lastDash = false
            } else if (!lastDash && sb.isNotEmpty()) {
                sb.append('-')
                lastDash = true
            }
            if (sb.length >= 40) break
        }
        val slug = sb.toString().trim('-')
        return slug.ifEmpty { "Deck" }
    }

    /**
     * Sanitizes a media file name: paths are stripped, forbidden and control
     * characters become underscores, surrounding dots/spaces are trimmed and
     * long names are shortened while keeping the extension.
     */
    fun sanitizeMediaFileName(raw: String, fallbackBase: String = "media"): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = buildString(base.length) {
            for (ch in base) {
                when {
                    ch.isISOControl() || ch in FORBIDDEN_NAME_CHARS || ch == ':' -> append('_')
                    ch.isWhitespace() || Character.isSpaceChar(ch) -> append('_')
                    else -> append(ch)
                }
            }
        }.trim('.', ' ', '_')
        if (cleaned.isEmpty() || cleaned.all { it == '.' || it == '_' }) return fallbackBase
        if (cleaned.length <= MAX_MEDIA_NAME_LENGTH) return cleaned
        val dot = cleaned.lastIndexOf('.')
        if (dot <= 0 || cleaned.length - dot > 12) return cleaned.take(MAX_MEDIA_NAME_LENGTH).trimEnd('.', '_')
        val ext = cleaned.substring(dot)
        val stem = cleaned.substring(0, dot).take(MAX_MEDIA_NAME_LENGTH - ext.length).trimEnd('.', '_')
        return (stem.ifEmpty { fallbackBase }) + ext
    }

    // ── HTML fields ──────────────────────────────────────────────────────

    /** Escapes the five HTML-sensitive characters; safe for text and attributes. */
    fun escapeHtml(text: String): String {
        if (text.none { it == '&' || it == '<' || it == '>' || it == '"' || it == '\'' }) return text
        val sb = StringBuilder(text.length + 16)
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Renders one plain-text field into Anki field HTML: text is escaped,
     * line breaks become `<br>`, media markers become real Anki markup, and
     * media names resolve through [mediaNames] (original -> final entry name).
     */
    fun renderField(raw: String, mediaNames: Map<String, String>): String {
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        val sb = StringBuilder(normalized.length + 16)
        var last = 0
        for (match in MEDIA_TOKEN.findAll(normalized)) {
            appendEscaped(sb, normalized.substring(last, match.range.first))
            val marker = match.groupValues[1]
            val markerName = match.groupValues[2].trim()
            val literalSound = match.groupValues[3].trim()
            when {
                marker == "img" -> {
                    val finalName = resolveMediaName(markerName, mediaNames)
                    if (finalName.isEmpty()) {
                        // Nothing to point at: keep the visible text rather than a broken image.
                        appendEscaped(sb, markerName)
                    } else {
                        sb.append("<img src=\"").append(escapeHtml(finalName)).append("\">")
                    }
                }
                marker == "sound" || literalSound.isNotEmpty() -> {
                    val original = if (marker == "sound") markerName else literalSound
                    val finalName = mediaNames[original] ?: when {
                        original.isEmpty() -> ""
                        marker == "sound" -> sanitizeMediaFileName(original, fallbackBase = "media")
                        // A literal [sound:name] with no bundled media keeps its name as typed.
                        else -> original
                    }
                    // [sound:...] is parsed by Anki before HTML; escaping would corrupt the name.
                    sb.append("[sound:").append(escapeHtml(finalName)).append("]")
                }
                else -> appendEscaped(sb, match.value)
            }
            last = match.range.last + 1
        }
        if (last < normalized.length) appendEscaped(sb, normalized.substring(last))
        return sb.toString()
    }

    // ── Cloze fields ─────────────────────────────────────────────────────

    /**
     * Distinct cloze numbers that produce Anki cards, ascending. Only
     * `c1`..`c500` are valid: Anki ignores `c0` and clamps ordinals above
     * `c500`. Numbers above what one field can carry are ignored too.
     */
    fun clozeNumbers(raw: String): List<Int> =
        CLOZE_SPAN.findAll(raw)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it in 1..MAX_CLOZE_NUMBER }
            .distinct()
            .sorted()
            .toList()

    /** True when [raw] carries at least one cloze deletion that produces a card. */
    fun hasClozeDeletion(raw: String): Boolean = CLOZE_SPAN.findAll(raw).any { match ->
        val number = match.groupValues[1].toIntOrNull() ?: 0
        number in 1..MAX_CLOZE_NUMBER
    }

    /** Cloze numbers as 0-based Anki card ordinals (`c1` -> 0, `c2` -> 1, ...). */
    fun clozeCardOrds(raw: String): List<Int> = clozeNumbers(raw).map { it - 1 }

    /** Plain sentence with every cloze span replaced by its answer text. */
    fun clozeStrippedText(raw: String): String =
        CLOZE_SPAN.replace(raw) { it.groupValues[2] }

    /**
     * Turns a plain review-deck cloze sentence into a valid Anki `Text` field:
     * literal text is HTML-escaped (line breaks become `<br>`, stray braces
     * are neutralised so text can never open/close cloze markup), while every
     * valid `{{cN::answer}}` / `{{cN::answer::hint}}` span is preserved with
     * its answer and hint escaped inside. Multiple numbers, hints and any
     * script (Thai, CJK, ...) pass through untouched. Invalid spans such as
     * `{{c0::...}}` or `{{c999::...}}` stay literal escaped text.
     */
    fun renderClozeField(raw: String): String {
        if (raw.isEmpty()) return ""
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        val out = StringBuilder(normalized.length + 16)
        var last = 0
        for (match in CLOZE_SPAN.findAll(normalized)) {
            if (match.range.first > last) {
                appendClozeEscaped(out, normalized.substring(last, match.range.first), escapeColons = false)
            }
            val number = match.groupValues[1].toIntOrNull() ?: 0
            if (number in 1..MAX_CLOZE_NUMBER) {
                out.append("{{c").append(number).append("::")
                appendClozeEscaped(out, match.groupValues[2], escapeColons = true)
                val hint = match.groupValues[3]
                if (hint.isNotEmpty()) {
                    val cleanHint = hint.replace(Regex("[\\r\\n]+"), " ").trim()
                    if (cleanHint.isNotEmpty()) {
                        out.append("::")
                        appendClozeEscaped(out, cleanHint, escapeColons = true)
                    }
                }
                out.append("}}")
            } else {
                appendClozeEscaped(out, match.value, escapeColons = false)
            }
            last = match.range.last + 1
        }
        if (last < normalized.length) {
            appendClozeEscaped(out, normalized.substring(last), escapeColons = false)
        }
        return out.toString()
    }

    /**
     * Escapes literal text or a cloze body/hint for an Anki field. Double
     * braces are written as character references that render identically but
     * cannot be parsed as cloze or template markup. When [escapeColons] is
     * true, `::` is neutralised too so answer/hint text cannot create an extra
     * hint separator.
     */
    private fun appendClozeEscaped(out: StringBuilder, text: String, escapeColons: Boolean) {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch == '\r' || ch == '\n' -> {
                    out.append("<br>")
                    if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                }
                ch == '&' -> out.append("&amp;")
                ch == '<' -> out.append("&lt;")
                ch == '>' -> out.append("&gt;")
                ch == '"' -> out.append("&quot;")
                ch == '\'' -> out.append("&#39;")
                ch == '{' && i + 1 < text.length && text[i + 1] == '{' -> {
                    out.append("&#123;{")
                    i++
                }
                ch == '}' && i + 1 < text.length && text[i + 1] == '}' -> {
                    out.append("}&#125;")
                    i++
                }
                escapeColons && ch == ':' && i + 1 < text.length && text[i + 1] == ':' -> {
                    out.append("&#58;&#58;")
                    i++
                }
                else -> out.append(ch)
            }
            i++
        }
    }

    private fun resolveMediaName(name: String, mediaNames: Map<String, String>): String =
        mediaNames[name] ?: if (name.isEmpty()) "" else sanitizeMediaFileName(name, fallbackBase = "media")

    private fun appendEscaped(sb: StringBuilder, text: String) {
        for (ch in text) {
            when (ch) {
                '\n' -> sb.append("<br>")
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(ch)
            }
        }
    }

    /**
     * Plain text of a field for the note's sort field and checksum: media
     * markers are dropped, line breaks and runs of whitespace collapse to a
     * single space, and the result is bounded.
     */
    fun plainText(raw: String): String {
        val withoutTokens = MEDIA_TOKEN.replace(raw) { " " }
        val sb = StringBuilder(withoutTokens.length)
        var pendingSpace = false
        for (ch in withoutTokens) {
            when {
                ch.isISOControl() || ch.isWhitespace() || Character.isSpaceChar(ch) -> {
                    if (sb.isNotEmpty()) pendingSpace = true
                }
                else -> {
                    if (pendingSpace) {
                        sb.append(' ')
                        pendingSpace = false
                    }
                    sb.append(ch)
                }
            }
        }
        return sb.toString().trim().take(MAX_SORT_TEXT_LENGTH)
    }

    // ── Ids, GUIDs, checksums ────────────────────────────────────────────

    /** FNV-1a 64-bit hash, used for stable deck/model ids. */
    internal fun fnv1a64(text: String): Long {
        var hash = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        for (b in text.toByteArray(Charsets.UTF_8)) {
            hash = hash xor (b.toLong() and 0xFF)
            hash *= 0x100000001b3L
        }
        return hash
    }

    /**
     * Stable positive id in `[1_600_000_000_000, 2_600_000_000_000)`, below
     * 2^53 so it survives JSON in every JavaScript runtime Anki uses.
     */
    internal fun stableId(namespace: String, sanitizedKey: String): Long {
        val h = fnv1a64("huabi-lens\u0000$namespace\u0000$sanitizedKey")
        val span = 1_000_000_000_000L
        val offset = (h and Long.MAX_VALUE) % span
        return 1_600_000_000_000L + offset
    }

    /**
     * Deterministic 10-character base-91 GUID derived from [seed]. The same
     * seed yields the same GUID on every export, which lets Anki update a
     * previously imported note instead of duplicating it.
     */
    fun guidFor(seed: String, attempt: Int = 0): String {
        val material = if (attempt == 0) seed else "$seed#$attempt"
        val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        var value = 0L
        for (i in 0 until 8) {
            value = (value shl 8) or (digest[i].toLong() and 0xFF)
        }
        value = value and 0x7FFF_FFFF_FFFF_FFFFL
        return base91(value)
    }

    private fun base91(valueIn: Long): String {
        if (valueIn <= 0L) return "a"
        var value = valueIn
        val sb = StringBuilder(11)
        while (value > 0L) {
            sb.append(BASE91_ALPHABET[(value % 91L).toInt()])
            value /= 91L
        }
        return sb.toString()
    }

    /**
     * Anki's note checksum: the first 8 hex digits of the SHA-1 of the sort
     * field's plain text, read as an unsigned 32-bit integer.
     */
    fun fieldChecksum(plainText: String): Long {
        val digest = MessageDigest.getInstance("SHA-1").digest(plainText.toByteArray(Charsets.UTF_8))
        var value = 0L
        for (i in 0 until 4) {
            value = (value shl 8) or (digest[i].toLong() and 0xFF)
        }
        return value
    }

    /** Anki note tags column: tags surrounded by single spaces, or empty. */
    fun tagsColumn(raw: List<String>): String {
        val tags = sanitizeTags(raw)
        return if (tags.isEmpty()) "" else " " + tags.joinToString(" ") + " "
    }
}

/** One media file as it will be written to the package. */
internal data class PlannedMedia(val name: String, val bytes: ByteArray)

/** Result of resolving and de-duplicating the request's media list. */
internal data class MediaPlan(
    val files: List<PlannedMedia>,
    /** Original request name (and sanitized name) -> final package name. */
    val namesByOriginal: Map<String, String>,
)

/**
 * Sanitizes and de-duplicates media names. Identical bytes under the same
 * name family share one entry; different bytes with a colliding name get a
 * `-2`, `-3`, ... suffix before the extension.
 */
internal fun planMedia(media: List<AnkiExportMedia>): MediaPlan {
    val files = ArrayList<PlannedMedia>()
    val namesByOriginal = LinkedHashMap<String, String>()
    val contentByFinal = LinkedHashMap<String, ByteArray>()

    media.forEachIndexed { index, item ->
        val original = item.fileName
        val sanitized = AnkiExportFormat.sanitizeMediaFileName(original, fallbackBase = "media_${index + 1}")
        val already = namesByOriginal[original] ?: namesByOriginal[sanitized]
        if (already != null) {
            val existing = contentByFinal[already]
            if (existing != null && existing.contentEquals(item.bytes)) {
                namesByOriginal[original] = already
                return@forEachIndexed
            }
        }
        var candidate = sanitized
        var suffix = 2
        while (true) {
            val existing = contentByFinal[candidate]
            if (existing == null) {
                files += PlannedMedia(candidate, item.bytes)
                contentByFinal[candidate] = item.bytes
                break
            }
            if (existing.contentEquals(item.bytes)) break
            candidate = numberedName(sanitized, suffix)
            suffix++
            if (suffix > 10_000) break
        }
        // Fields reference media by the name they were given; when two files
        // share a name the first one keeps that reference.
        if (original !in namesByOriginal) namesByOriginal[original] = candidate
        if (sanitized !in namesByOriginal) namesByOriginal[sanitized] = candidate
    }
    return MediaPlan(files, namesByOriginal)
}

private fun numberedName(name: String, number: Int): String {
    val dot = name.lastIndexOf('.')
    return if (dot <= 0) "$name-$number" else "${name.substring(0, dot)}-$number${name.substring(dot)}"
}
