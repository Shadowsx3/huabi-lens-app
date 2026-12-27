package com.huabi.lens.capture

import kotlin.math.roundToInt

/**
 * Pure model, formatting and persistence codec for the optional Translation
 * Log overlay: detected source lines and their translations appended during
 * auto scan, newest at the bottom, repeated OCR lines suppressed.
 *
 * No Android types here so the rules are JVM unit-testable.
 */
data class TranslationLogEntry(
    val id: Long,
    val source: String,
    /** Null while the background translation is still running. */
    val translation: String? = null,
    /** True when translation ran and produced nothing / failed. */
    val failed: Boolean = false,
) {
    val pending: Boolean get() = translation == null && !failed
}

/** Rectangle of the log overlay as fractions of the display (0..1). */
data class TranslationLogArea(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    /** Clamp to the display and keep a usable minimum size. */
    fun clamped(): TranslationLogArea {
        var l = left.coerceIn(0f, 1f)
        var t = top.coerceIn(0f, 1f)
        var r = right.coerceIn(0f, 1f)
        var b = bottom.coerceIn(0f, 1f)
        if (r < l) { val x = l; l = r; r = x }
        if (b < t) { val y = t; t = b; b = y }
        if (r - l < MIN_SPAN) {
            r = (l + MIN_SPAN).coerceAtMost(1f)
            l = (r - MIN_SPAN).coerceAtLeast(0f)
        }
        if (b - t < MIN_SPAN) {
            b = (t + MIN_SPAN).coerceAtMost(1f)
            t = (b - MIN_SPAN).coerceAtLeast(0f)
        }
        return TranslationLogArea(l, t, r, b)
    }

    /** Pixel rectangle inside a [width] x [height] display, with a minimum
     *  pixel size so the log stays readable and its controls reachable. */
    fun toPixels(width: Int, height: Int, minWidthPx: Int, minHeightPx: Int): IntArray {
        val c = clamped()
        var w = ((c.right - c.left) * width).roundToInt()
        var h = ((c.bottom - c.top) * height).roundToInt()
        var x = (c.left * width).roundToInt()
        var y = (c.top * height).roundToInt()
        if (w < minWidthPx) {
            w = minWidthPx.coerceAtMost(width.coerceAtLeast(1))
            x = x.coerceAtMost((width - w).coerceAtLeast(0))
        }
        if (h < minHeightPx) {
            h = minHeightPx.coerceAtMost(height.coerceAtLeast(1))
            y = y.coerceAtMost((height - h).coerceAtLeast(0))
        }
        x = x.coerceIn(0, (width - w).coerceAtLeast(0))
        y = y.coerceIn(0, (height - h).coerceAtLeast(0))
        return intArrayOf(x, y, w, h)
    }

    fun encode(): String = "$left,$top,$right,$bottom"

    companion object {
        const val MIN_SPAN = 0.12f
        val DEFAULT = TranslationLogArea(0.05f, 0.56f, 0.95f, 0.93f)

        /** Decode the stored string; null when missing or malformed. */
        fun decode(raw: String?): TranslationLogArea? {
            val parts = raw?.split(',') ?: return null
            if (parts.size != 4) return null
            val v = parts.map { it.trim().toFloatOrNull() ?: return null }
            if (v.any { it.isNaN() }) return null
            return TranslationLogArea(v[0], v[1], v[2], v[3]).clamped()
        }
    }
}

/** Pure pixel rectangle of one Translation Log window. */
data class TranslationLogRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

/** The log overlay's separate windows: a compact touchable header strip and,
 *  while expanded, a non-touchable scrollable body. */
enum class TranslationLogWindowKind { HEADER, BODY }

data class TranslationLogLayout(
    val header: TranslationLogRect,
    val body: TranslationLogRect?,
)

/**
 * Pure window-splitting policy for the Translation Log.
 *
 * Android touchability flags apply to a whole window, so the log is split:
 * [TranslationLogWindowKind.HEADER] is the only touchable window (drag,
 * collapse/expand, edit, clear, stop) and [TranslationLogWindowKind.BODY]
 * carries the scrolling text with FLAG_NOT_TOUCHABLE. Touches over the log
 * body therefore pass through to the game. When collapsed only the header
 * strip exists, so the game stays visible and touchable everywhere below it.
 */
object TranslationLogWindowPolicy {
    const val HEADER_HEIGHT_DP = 48

    /** Only the header strip consumes touches; the body is touch-through. */
    fun isTouchable(kind: TranslationLogWindowKind): Boolean =
        kind == TranslationLogWindowKind.HEADER

    fun layout(
        area: TranslationLogArea,
        displayWidth: Int,
        displayHeight: Int,
        density: Float,
        collapsed: Boolean,
        minWidthPx: Int,
        minAreaHeightPx: Int,
    ): TranslationLogLayout {
        val px = area.toPixels(displayWidth, displayHeight, minWidthPx, minAreaHeightPx)
        val areaH = px[3].coerceAtLeast(1)
        val headerH = (HEADER_HEIGHT_DP * density).roundToInt().coerceIn(1, areaH)
        val header = TranslationLogRect(px[0], px[1], px[0] + px[2], px[1] + headerH)
        val body = if (collapsed || headerH >= areaH) {
            null
        } else {
            TranslationLogRect(px[0], px[1] + headerH, px[0] + px[2], px[1] + areaH)
        }
        return TranslationLogLayout(header, body)
    }
}

/** Pure formatting, identity, noise-gate and window rules for the log. */
object TranslationLogPolicy {
    const val MAX_ENTRIES = 40
    const val MAX_SOURCE_CHARS = 600
    const val MAX_TRANSLATION_CHARS = 900

    /** Key that makes repeated OCR reads of the same line compare equal:
     *  trimmed, runs of whitespace (including full-width spaces) collapsed. */
    fun normalize(text: String): String =
        text.trim().replace(Regex("[\\s\\u3000]+"), " ")

    /**
     * Pair-aware identity of a source/translation string: NFKC folds
     * full-width letters/digits and half-width kana, case folds Latin, and
     * only Unicode letters and digits stay. Punctuation, spacing and symbol
     * jitter therefore cannot mint a second log row for the same line, while
     * "第一" and "第二" remain distinct. Same idea as
     * [com.huabi.lens.ui.TranslationIdentity.normalizedText], kept here so the
     * log model stays free of UI dependencies.
     */
    fun identityKey(text: String): String {
        if (text.isEmpty()) return ""
        val nfkc = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC)
        val out = StringBuilder(nfkc.length)
        for (ch in nfkc) {
            if (ch.isLetterOrDigit()) out.append(ch.lowercaseChar())
        }
        return out.toString()
    }

    /**
     * Noise gate for a detected OCR line. Rejects blank lines, lines with no
     * letters at all (numbers, clocks, punctuation or symbol rows), and very
     * short non-ideograph noise (a lone Latin letter or lone kana). A single
     * CJK ideograph is kept because real menus and visual novels use one-
     * character lines ("一", "空"); punctuation or digits alone are not.
     */
    fun isLoggableSource(source: String): Boolean {
        val text = normalize(source)
        if (text.isEmpty()) return false
        var letters = 0
        var ideographs = 0
        for (ch in text) {
            if (ch.isLetter()) {
                letters++
                if (isCjkIdeograph(ch)) ideographs++
            }
        }
        if (letters == 0) return false
        if (letters == 1 && ideographs == 0) return false
        return true
    }

    /**
     * True when a finished translation is blank, failed, or says nothing new
     * over its source (verbatim name, same-language pass-through, symbol
     * row). Such rows are discarded instead of adding "(no translation)" or
     * duplicate-looking noise to the log.
     */
    fun isRedundantTranslation(source: String, translation: String?): Boolean {
        if (translation.isNullOrBlank()) return true
        val tr = identityKey(translation)
        if (tr.isEmpty()) return true
        val src = identityKey(source)
        if (src.isEmpty()) return true
        return src == tr
    }

    fun isLoggablePair(source: String, translation: String?): Boolean =
        isLoggableSource(source) && !isRedundantTranslation(source, translation)

    private fun isCjkIdeograph(ch: Char): Boolean =
        ch in '\u4E00'..'\u9FFF' || ch in '\u3400'..'\u4DBF' || ch in '\uF900'..'\uFAFF'

    /** Display text for one entry: source, then its translation line. */
    fun formatEntry(
        entry: TranslationLogEntry,
        pendingMark: String = "...",
        failedMark: String = "(no translation)",
    ): String {
        val src = clip(entry.source, MAX_SOURCE_CHARS)
        val tr = when {
            entry.failed -> failedMark
            entry.translation == null -> pendingMark
            else -> clip(entry.translation, MAX_TRANSLATION_CHARS)
        }
        return "$src\n$tr"
    }

    fun formatLog(entries: List<TranslationLogEntry>): String =
        entries.joinToString("\n\n") { formatEntry(it) }

    private fun clip(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max - 1).trimEnd() + "\u2026"
}

/**
 * In-memory ordered log of detected lines. Append-only per unique normalized
 * source (a repeated OCR line never adds a second row), bounded to
 * [maxEntries] with oldest dropped first. Pure Kotlin, thread-safe.
 */
class TranslationLogBook(private val maxEntries: Int = TranslationLogPolicy.MAX_ENTRIES) {
    private val entries = ArrayList<TranslationLogEntry>()
    private var nextId = 1L

    @Synchronized
    fun snapshot(): List<TranslationLogEntry> = entries.toList()

    @Synchronized
    fun size(): Int = entries.size

    /** Append [source] unless blank, noise-gated, or already present. Returns
     *  the new entry (with its id) so the caller can fill its translation, or
     *  null. Duplicates compare by [TranslationLogPolicy.identityKey], so
     *  punctuation/spacing OCR jitter does not mint a second row. */
    @Synchronized
    fun addDetected(source: String): TranslationLogEntry? {
        if (!TranslationLogPolicy.isLoggableSource(source)) return null
        val key = TranslationLogPolicy.identityKey(source)
        if (key.isEmpty()) return null
        if (entries.any { TranslationLogPolicy.identityKey(it.source) == key }) return null
        val entry = TranslationLogEntry(
            id = nextId++,
            source = source.trim().take(TranslationLogPolicy.MAX_SOURCE_CHARS),
        )
        entries.add(entry)
        while (entries.size > maxEntries) entries.removeAt(0)
        return entry
    }

    /** Drop an entry that failed or produced no useful translation. Returns
     *  true when a row was removed. */
    @Synchronized
    fun discard(id: Long): Boolean {
        val idx = entries.indexOfFirst { it.id == id }
        if (idx < 0) return false
        entries.removeAt(idx)
        return true
    }

    /** Fill in (or fail) a pending entry's translation. Missing ids (cleared
     *  or trimmed meanwhile) are ignored. Returns the updated entry or null. */
    @Synchronized
    fun complete(id: Long, translation: String?, failed: Boolean = false): TranslationLogEntry? {
        val idx = entries.indexOfFirst { it.id == id }
        if (idx < 0) return null
        val old = entries[idx]
        val clean = translation?.trim()?.takeIf { it.isNotEmpty() }
        val updated = old.copy(
            translation = if (failed) null else clean ?: old.translation,
            failed = failed || (!failed && clean == null && old.translation == null),
        )
        entries[idx] = updated
        return updated
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }
}
