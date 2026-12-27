package com.huabi.lens.vocab.states

import com.huabi.lens.R
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.WordKnowledge
import com.huabi.lens.reader.study.WordKnowledgeStore
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pure helpers that map local word knowledge ([KnowledgeStatus], stored on
 * device by `WordKnowledgeStore`) to every game-surface decision: outline
 * tone in the tap-to-lookup boxes, what the hide-known filter drops, which
 * candidates name a word, how the grade row reads, and what Undo restores.
 *
 * Sluka statuses are still accepted as a fallback so existing Sluka setups
 * keep their colours. A local state that is not [KnowledgeStatus.NEW] always
 * wins over a Sluka status; Sluka is only consulted when the local store has
 * no tracked state for the word.
 */
object LocalWordStates {

    /** Sluka's Known, Ignored and Linked statuses. Kept in sync with
     *  `SlukaStore.STATUS_KNOWN`, `STATUS_IGNORED` and `STATUS_LINKED`. */
    val SLUKA_HIDDEN_STATUSES = setOf(5, 6, 7)

    /** Outline treatment of one word box. */
    enum class WordBoxTone {
        /** New or untracked: the theme accent, the existing default. */
        ACCENT,
        LEARNING,
        REVIEWING,
        KNOWN,
        IGNORED,
    }

    /** Chip order of the word card's local grade row. */
    val GRADE_ORDER: List<KnowledgeStatus> = listOf(
        KnowledgeStatus.NEW,
        KnowledgeStatus.LEARNING,
        KnowledgeStatus.REVIEWING,
        KnowledgeStatus.KNOWN,
        KnowledgeStatus.IGNORED,
    )

    private val WHITESPACE = Regex("\\s+")

    /**
     * Normalizes a word key the way the local store does: trims, collapses
     * whitespace, drops control characters and replacement characters, and
     * caps at 64 code points. Kept in step with the store's own key rule so a
     * map lookup matches what [WordKnowledgeStore] wrote.
     */
    fun normalizeWord(raw: String): String = normalizeToken(raw, WordKnowledgeStore.MAX_WORD_LENGTH)

    private fun normalizeToken(raw: String, maxLen: Int): String {
        if (raw.isEmpty() || maxLen <= 0) return ""
        val collapsed = WHITESPACE.replace(raw.trim(), " ")
        val out = StringBuilder(collapsed.length.coerceAtMost(maxLen))
        var i = 0
        while (i < collapsed.length) {
            val cp = collapsed.codePointAt(i)
            val count = Character.charCount(cp)
            if (cp != 0xFFFD && !Character.isISOControl(cp)) {
                if (out.length + count > maxLen) break
                out.appendCodePoint(cp)
            }
            i += count
        }
        return out.toString().trim()
    }

    /** Base source language key ("ja-JP" -> "ja"), matching the store and Sluka. */
    fun langFor(sourceLang: String): String {
        val base = sourceLang.trim().lowercase(Locale.ROOT)
            .substringBefore('-')
            .substringBefore('_')
        val cleaned = buildString {
            for (ch in base) {
                if (ch in 'a'..'z' || ch in '0'..'9') append(ch)
            }
        }
        return when {
            cleaned.isEmpty() -> "und"
            cleaned.length > 16 -> cleaned.substring(0, 16)
            else -> cleaned
        }
    }

    /**
     * Local state for the first of [candidates] with a tracked (non-NEW)
     * entry, trying a bare form without a trailing する once, as the Sluka
     * lookup does. Returns [KnowledgeStatus.NEW] when none is tracked.
     */
    fun statusFor(map: Map<String, KnowledgeStatus>, vararg candidates: String): KnowledgeStatus {
        for (raw in candidates) {
            if (raw.isBlank()) continue
            val key = normalizeWord(raw)
            if (key.isEmpty()) continue
            map[key]?.takeIf { it != KnowledgeStatus.NEW }?.let { return it }
            if (key.endsWith("する") && key.length > 2) {
                val bare = key.dropLast(2)
                map[bare]?.takeIf { it != KnowledgeStatus.NEW }?.let { return it }
            }
        }
        return KnowledgeStatus.NEW
    }

    /** Box treatment from a local state, falling back to a Sluka status. */
    fun toneFor(local: KnowledgeStatus?, slukaStatus: Int = 0): WordBoxTone = when (local) {
        KnowledgeStatus.LEARNING -> WordBoxTone.LEARNING
        KnowledgeStatus.REVIEWING -> WordBoxTone.REVIEWING
        KnowledgeStatus.KNOWN -> WordBoxTone.KNOWN
        KnowledgeStatus.IGNORED -> WordBoxTone.IGNORED
        KnowledgeStatus.NEW, null -> when (slukaStatus) {
            // Keep the earlier Sluka colouring: known, ignored and linked
            // all read as green, levels 1 to 4 as amber.
            5, 6, 7 -> WordBoxTone.KNOWN
            in 1..4 -> WordBoxTone.LEARNING
            else -> WordBoxTone.ACCENT
        }
    }

    /**
     * Whether the hide-known filter drops a box. Local KNOWN and IGNORED
     * words are hidden even with no Sluka; local learning and reviewing
     * states stay visible even when Sluka still lists the word as known.
     * With no tracked local state the existing Sluka hidden statuses apply.
     */
    fun shouldHide(local: KnowledgeStatus, slukaStatus: Int, hideKnown: Boolean): Boolean {
        if (!hideKnown) return false
        return when (local) {
            KnowledgeStatus.KNOWN, KnowledgeStatus.IGNORED -> true
            KnowledgeStatus.LEARNING, KnowledgeStatus.REVIEWING -> false
            KnowledgeStatus.NEW -> slukaStatus in SLUKA_HIDDEN_STATUSES
        }
    }

    /** Word-log filter key for a local status (matches the filter button keys). */
    fun filterKey(status: KnowledgeStatus): String = when (status) {
        KnowledgeStatus.NEW -> "new"
        KnowledgeStatus.LEARNING -> "learning"
        KnowledgeStatus.REVIEWING -> "reviewing"
        KnowledgeStatus.KNOWN -> "known"
        KnowledgeStatus.IGNORED -> "ignored"
    }

    /** True when a local status passes the word log's [filterKey] filter. */
    fun matchesFilter(status: KnowledgeStatus, filterKey: String): Boolean =
        filterKey == "all" || filterKey(status) == filterKey

    /** Label string for a local state in the grade row, word log and chips. */
    fun labelRes(status: KnowledgeStatus): Int = when (status) {
        KnowledgeStatus.NEW -> R.string.word_state_new
        KnowledgeStatus.LEARNING -> R.string.word_state_learning
        KnowledgeStatus.REVIEWING -> R.string.word_state_reviewing
        KnowledgeStatus.KNOWN -> R.string.word_state_known
        KnowledgeStatus.IGNORED -> R.string.word_state_ignored
    }
}

/**
 * Exact Undo for one local grade: restore the entry that existed before the
 * tap, or remove the entry the tap created. Pure so the mapping is testable
 * without the store.
 */
sealed class WordStateUndo {
    object Remove : WordStateUndo()
    data class Restore(val entry: WordKnowledge) : WordStateUndo()

    companion object {
        fun forBefore(before: WordKnowledge?): WordStateUndo =
            if (before == null) Remove else Restore(before)
    }
}

/**
 * In-process signal fired after a local word state changes, so open word
 * boxes and cards can refresh from the in-memory store without re-running
 * OCR or tokenization. Cheap and synchronous; listeners must not block.
 */
object LocalWordStateSignals {
    @Volatile
    var revision: Long = 0L
        private set

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun bump() {
        revision++
        for (listener in listeners) {
            runCatching { listener() }
        }
    }

    /** Test helper: drop listeners and reset the revision. */
    fun resetForTest() {
        listeners.clear()
        revision = 0L
    }
}
