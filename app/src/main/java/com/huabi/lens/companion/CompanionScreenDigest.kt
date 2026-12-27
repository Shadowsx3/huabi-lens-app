package com.huabi.lens.companion

import java.text.Normalizer
import java.util.Locale

/**
 * Pure text logic behind the companion's "on screen now" line and sentence
 * history.
 *
 * OCR scans overlap heavily: a floating-icon scan, the Scan now button and
 * Auto mode can all read the same screen, a wrapped line can come back as
 * two fragments, and neighbouring engine runs can differ by a stray space or
 * punctuation mark. Feeding every result straight into the log produces
 * duplicates and half-sentences, so this object:
 *
 *  - coalesces OCR lines into one clean block per paragraph and drops pure
 *    punctuation / numeric UI noise;
 *  - compares a new scan with recent history using width-folded keys (NFKC,
 *    case-folded, punctuation-free) and bigram similarity;
 *  - treats an identical scan as a refresh, a longer overlapping scan as a
 *    completion of the previous entry, and a shorter overlapping scan as a
 *    fragment that must not replace the complete line;
 *  - never appends untranslated fragments (for example a compact tap-to-lookup
 *    capture, which only carries a screenshot and source text) to the history.
 *
 * No Android classes are used so the behavior is unit-testable on the JVM.
 */
object CompanionScreenDigest {

    const val MAX_HISTORY = 150
    private const val MAX_MATCH_LOOKBACK = 24
    private const val CONTAINMENT_MIN_LEN = 3
    private const val SIMILARITY_THRESHOLD = 0.82

    /** One history row. Mirrors the hub's persisted sentence entry fields. */
    data class Entry(
        val id: String,
        val at: Long,
        val text: String,
        val translation: String,
    )

    /**
     * Result of folding one capture into the current line and history.
     * [entries] is the full updated list, newest first.
     */
    data class Update(
        val currentText: String,
        val currentTranslation: String,
        val currentId: String,
        val currentMatchedExisting: Boolean,
        val entries: List<Entry>,
        val historyChanged: Boolean,
        val newEntryAdded: Boolean,
    )

    /** Normalizes one OCR line: full-width spaces, tabs and control chars. */
    fun cleanLine(raw: String): String {
        val sb = StringBuilder(raw.length)
        var lastSpace = false
        for (ch in raw) {
            when {
                ch == '\u3000' || ch == ' ' || ch == '\t' -> {
                    if (!lastSpace) {
                        sb.append(' ')
                        lastSpace = true
                    }
                }
                ch.code < 0x20 || ch.code == 0x7F || ch == '\u200B' || ch == '\uFEFF' -> Unit
                else -> {
                    sb.append(ch)
                    lastSpace = false
                }
            }
        }
        return sb.toString().trim()
    }

    private fun isCjk(ch: Char): Boolean {
        val c = ch.code
        return c in 0x3040..0x30FF || // hiragana + katakana
            c in 0x3400..0x4DBF || // CJK ext A
            c in 0x4E00..0x9FFF || // CJK unified
            c in 0xF900..0xFAFF || // compatibility ideographs
            c in 0xAC00..0xD7AF || // hangul
            c in 0xFF66..0xFF9F // half-width katakana
    }

    /** A line worth showing: at least one letter (kana, kanji, hangul, Latin). */
    private fun isMeaningfulLine(line: String): Boolean {
        for (ch in line) {
            if (ch.isLetter()) return true
        }
        return false
    }

    private fun joinWrapped(a: String, b: String): String {
        if (a.isEmpty()) return b
        if (b.isEmpty()) return a
        val last = a[a.length - 1]
        val first = b[0]
        val noSpace = isCjk(last) || isCjk(first) ||
            last == '、' || last == '。' || last == '，' || last == '．' ||
            last == '！' || last == '？' || last == '」' || last == '』' ||
            first == '、' || first == '。' || first == '，' || first == '．' ||
            first == '！' || first == '？'
        return if (noSpace) a + b else "$a $b"
    }

    /**
     * Coalesces raw OCR text into coherent paragraphs: lines inside one
     * paragraph are joined (no space between CJK lines), repeated identical
     * lines are collapsed, punctuation-only / number-only noise is dropped,
     * and blank lines separate paragraphs. Returns an empty string when no
     * meaningful text remains.
     */
    fun coalesce(raw: String): String {
        if (raw.isEmpty()) return ""
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        val paragraphs = normalized.split(Regex("\\n\\s*\\n"))
        val out = ArrayList<String>()
        for (paragraph in paragraphs) {
            var current = ""
            var lastKey = ""
            for (rawLine in paragraph.split('\n')) {
                val line = cleanLine(rawLine)
                if (line.isEmpty() || !isMeaningfulLine(line)) continue
                val key = normalizedKey(line)
                if (key.isNotEmpty() && key == lastKey) continue
                current = if (current.isEmpty()) line else joinWrapped(current, line)
                lastKey = key
            }
            if (current.isNotEmpty()) out.add(current)
        }
        return out.joinToString("\n")
    }

    /**
     * Comparison key: NFKC width folding, lower case, letters and digits only.
     * Punctuation and spacing differences between scans do not create a new
     * history row.
     */
    fun normalizedKey(text: String): String {
        if (text.isEmpty()) return ""
        val norm = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val sb = StringBuilder(norm.length)
        var i = 0
        while (i < norm.length) {
            val cp = norm.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) sb.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    /** Edit-distance similarity (1 = identical, 0 = no shared characters) over
     *  normalized keys. One misread character in a sentence still scores high,
     *  so a noisy re-scan updates the existing row instead of adding a near
     *  duplicate. */
    fun similarity(aKey: String, bKey: String): Double {
        if (aKey.isEmpty() || bKey.isEmpty()) return 0.0
        if (aKey == bKey) return 1.0
        val a = aKey.codePoints().toArray()
        val b = bKey.codePoints().toArray()
        val maxLen = maxOf(a.size, b.size)
        if (maxLen == 0) return 1.0
        var prev = IntArray(b.size + 1) { it }
        var cur = IntArray(b.size + 1)
        for (i in 1..a.size) {
            cur[0] = i
            for (j in 1..b.size) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val tmp = prev
            prev = cur
            cur = tmp
        }
        return 1.0 - prev[b.size].toDouble() / maxLen
    }

    /**
     * Folds one capture's source and translation into the history.
     *
     * @param entries existing history, newest first.
     * @param newId id to use when a new row is appended.
     */
    fun merge(
        entries: List<Entry>,
        rawText: String,
        rawTranslation: String,
        now: Long,
        newId: String,
    ): Update {
        val text = coalesce(rawText)
        if (text.isEmpty()) {
            return Update("", "", "", false, entries, false, false)
        }
        val translation = coalesce(rawTranslation)
        val key = normalizedKey(text)
        val list = ArrayList(entries)

        var exactIdx = -1
        var extendIdx = -1
        var fragmentIdx = -1
        var similarIdx = -1
        var similarScore = 0.0
        val limit = minOf(list.size, MAX_MATCH_LOOKBACK)
        for (i in 0 until limit) {
            val eKey = normalizedKey(list[i].text)
            if (eKey.isEmpty()) continue
            if (eKey == key) {
                exactIdx = i
                break
            }
            if (key.length >= CONTAINMENT_MIN_LEN && eKey.length >= CONTAINMENT_MIN_LEN) {
                if (extendIdx < 0 && key.length > eKey.length && key.contains(eKey) && eKey.length * 2 >= key.length) {
                    extendIdx = i
                }
                if (fragmentIdx < 0 && eKey.length > key.length && eKey.contains(key)) {
                    fragmentIdx = i
                }
            }
            val sim = similarity(key, eKey)
            if (sim >= SIMILARITY_THRESHOLD && sim > similarScore) {
                similarScore = sim
                similarIdx = i
            }
        }

        // 1. Same line again (punctuation/spacing noise only): refresh in place
        // and move to the top so history order matches "on screen now".
        if (exactIdx >= 0) {
            val old = list[exactIdx]
            // Keep the existing display text so punctuation/width noise between
            // identical scans does not make the line flicker.
            val chosenText = old.text
            val chosenTr = if (translation.isNotEmpty()) translation else old.translation
            val updated = old.copy(text = chosenText, translation = chosenTr)
            val changed = updated.translation != old.translation || exactIdx != 0
            if (exactIdx != 0) {
                list.removeAt(exactIdx)
                list.add(0, updated)
            } else {
                list[0] = updated
            }
            return Update(
                currentText = updated.text,
                currentTranslation = chosenTr,
                currentId = old.id,
                currentMatchedExisting = true,
                entries = list,
                historyChanged = changed,
                newEntryAdded = false,
            )
        }

        // 2. New scan is a longer version of a recent line: the old row was a
        // partial read. Prefer the complete text and keep one row.
        if (extendIdx >= 0) {
            val old = list[extendIdx]
            if (translation.isEmpty()) {
                // Compact tap-to-lookup (no translation): do not rewrite the
                // translated history row with untranslated text.
                return Update(text, old.translation, old.id, true, list, false, false)
            }
            val updated = old.copy(text = text, translation = translation)
            val changed = updated.text != old.text || updated.translation != old.translation || extendIdx != 0
            if (extendIdx != 0) {
                list.removeAt(extendIdx)
                list.add(0, updated)
            } else {
                list[0] = updated
            }
            return Update(
                currentText = text,
                currentTranslation = translation,
                currentId = old.id,
                currentMatchedExisting = true,
                entries = list,
                historyChanged = changed,
                newEntryAdded = false,
            )
        }

        // 3. New scan is a shorter fragment of a recent complete line: keep
        // the complete line (it is what the user is reading) and do not add
        // the fragment to history.
        if (fragmentIdx >= 0) {
            val old = list[fragmentIdx]
            val updated = if (translation.isNotEmpty() && old.translation.isEmpty()) {
                old.copy(translation = translation)
            } else {
                old
            }
            val moved = fragmentIdx != 0
            val changed = moved || updated != old
            if (moved) {
                list.removeAt(fragmentIdx)
                list.add(0, updated)
            } else if (updated != old) {
                list[0] = updated
            }
            return Update(
                currentText = old.text,
                currentTranslation = updated.translation,
                currentId = old.id,
                currentMatchedExisting = true,
                entries = list,
                historyChanged = changed,
                newEntryAdded = false,
            )
        }

        // 4. Near-identical OCR read (a character or two differ): keep the
        // more complete text and refresh the translation when one arrived.
        if (similarIdx >= 0) {
            val old = list[similarIdx]
            val preferNew = translation.isNotEmpty() &&
                (text.length > old.text.length || (old.translation.isEmpty() && text.length >= old.text.length))
            val chosenText = if (preferNew) text else old.text
            val chosenTr = if (translation.isNotEmpty() && (preferNew || old.translation.isEmpty())) {
                translation
            } else {
                old.translation
            }
            val updated = old.copy(text = chosenText, translation = chosenTr)
            val changed = updated.text != old.text || updated.translation != old.translation || similarIdx != 0
            if (similarIdx != 0) {
                list.removeAt(similarIdx)
                list.add(0, updated)
            } else {
                list[0] = updated
            }
            return Update(
                currentText = updated.text,
                currentTranslation = chosenTr,
                currentId = old.id,
                currentMatchedExisting = true,
                entries = list,
                historyChanged = changed,
                newEntryAdded = false,
            )
        }

        // 5. New line. Only translated text enters the history; an
        // untranslated compact capture still updates "on screen now".
        if (translation.isEmpty()) {
            return Update(text, "", "", false, list, false, false)
        }
        val entry = Entry(id = newId, at = now, text = text, translation = translation)
        list.add(0, entry)
        while (list.size > MAX_HISTORY) list.removeAt(list.size - 1)
        return Update(
            currentText = text,
            currentTranslation = translation,
            currentId = newId,
            currentMatchedExisting = false,
            entries = list,
            historyChanged = true,
            newEntryAdded = true,
        )
    }
}
