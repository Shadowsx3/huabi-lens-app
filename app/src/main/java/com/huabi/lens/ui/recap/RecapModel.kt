package com.huabi.lens.ui.recap

import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.session.GameSession
import com.huabi.lens.vocab.states.LocalWordStates

/**
 * One row in the session recap's "Words to keep" list: the word and reading,
 * how often it was looked up in the session, and both the state recorded at
 * lookup time and the current local state (resolved from `WordKnowledgeStore`).
 */
data class RecapWord(
    val word: String,
    val reading: String = "",
    val lookupCount: Int = 1,
    val firstAtMs: Long = 0L,
    val lastAtMs: Long = 0L,
    val statusAtLookup: KnowledgeStatus = KnowledgeStatus.NEW,
    val currentStatus: KnowledgeStatus = KnowledgeStatus.NEW,
)

/** Header numbers for a session recap. [durationMs] is clamped non-negative. */
data class RecapStats(
    val durationMs: Long = 0L,
    val captureCount: Int = 0,
    val uniqueWords: Int = 0,
    val lookupTotal: Int = 0,
    val gradeTotal: Int = 0,
)

/**
 * Pure recap logic: stat extraction, unique-word merging, ordering and
 * paging. Android-free so it is covered by plain JUnit tests.
 *
 * Ordering of "Words to keep": words whose current state is NEW come first,
 * then LEARNING, then REVIEWING, KNOWN and IGNORED. Within one state, more
 * lookups come first, then the most recently looked-up word, then the word
 * text, so the words most worth acting on are at the top.
 */
object RecapModel {

    /** How many words the recap shows before "Show all". */
    const val DEFAULT_VISIBLE: Int = 50

    fun stats(session: GameSession, nowMs: Long = session.lastActivityAtMs): RecapStats = RecapStats(
        durationMs = session.durationAt(nowMs),
        captureCount = session.captureCount.coerceAtLeast(0),
        uniqueWords = session.lookups.size,
        lookupTotal = session.lookupTotal.coerceAtLeast(0),
        gradeTotal = session.gradeTotal,
    )

    /**
     * Builds the sorted "Words to keep" list from the session's unique
     * lookups, resolving each word's current local state from [states]
     * (a `WordKnowledgeStore.statusMap` for the session language). Duplicate
     * words are merged defensively: counts add up and first/last times widen.
     */
    fun wordsToKeep(session: GameSession, states: Map<String, KnowledgeStatus>): List<RecapWord> {
        val merged = LinkedHashMap<String, RecapWord>()
        for (lookup in session.lookups) {
            val key = LocalWordStates.normalizeWord(lookup.word)
            if (key.isEmpty()) continue
            val current = LocalWordStates.statusFor(states, lookup.word, lookup.reading)
            val existing = merged[key]
            if (existing == null) {
                merged[key] = RecapWord(
                    word = key,
                    reading = lookup.reading,
                    lookupCount = lookup.count.coerceAtLeast(1),
                    firstAtMs = lookup.firstAtMs,
                    lastAtMs = lookup.lastAtMs,
                    statusAtLookup = parseStatus(lookup.status),
                    currentStatus = current,
                )
            } else {
                val count = existing.lookupCount.toLong() + lookup.count.coerceAtLeast(1).toLong()
                merged[key] = existing.copy(
                    reading = existing.reading.ifBlank { lookup.reading },
                    lookupCount = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    firstAtMs = minOf(existing.firstAtMs, lookup.firstAtMs),
                    lastAtMs = maxOf(existing.lastAtMs, lookup.lastAtMs),
                    statusAtLookup = if (existing.statusAtLookup == KnowledgeStatus.NEW) {
                        parseStatus(lookup.status)
                    } else {
                        existing.statusAtLookup
                    },
                    currentStatus = if (existing.currentStatus != KnowledgeStatus.NEW) {
                        existing.currentStatus
                    } else {
                        current
                    },
                )
            }
        }
        return sort(merged.values.toList())
    }

    /** Parses a stored session status ("NEW", "LEARNING", ...) into a local state. */
    fun parseStatus(raw: String?): KnowledgeStatus =
        KnowledgeStatus.parseOrNull(raw) ?: KnowledgeStatus.NEW

    /** Sort bucket: NEW (0), LEARNING (1), REVIEWING (2), KNOWN (3), IGNORED (4). */
    fun sortRank(status: KnowledgeStatus): Int = when (status) {
        KnowledgeStatus.NEW -> 0
        KnowledgeStatus.LEARNING -> 1
        KnowledgeStatus.REVIEWING -> 2
        KnowledgeStatus.KNOWN -> 3
        KnowledgeStatus.IGNORED -> 4
    }

    fun sort(words: List<RecapWord>): List<RecapWord> = words.sortedWith(
        compareBy<RecapWord> { sortRank(it.currentStatus) }
            .thenByDescending { it.lookupCount }
            .thenByDescending { it.lastAtMs }
            .thenBy { it.word }
    )

    /** First [limit] words, or all of them once the list is expanded. */
    fun visibleWords(words: List<RecapWord>, expanded: Boolean, limit: Int = DEFAULT_VISIBLE): List<RecapWord> =
        if (expanded) words else words.take(limit.coerceAtLeast(0))

    /** How many words are hidden behind "Show all". */
    fun hiddenCount(words: List<RecapWord>, limit: Int = DEFAULT_VISIBLE): Int =
        (words.size - limit.coerceAtLeast(0)).coerceAtLeast(0)

    /** True when "Show all" should be offered. */
    fun canExpand(words: List<RecapWord>, limit: Int = DEFAULT_VISIBLE): Boolean =
        hiddenCount(words, limit) > 0
}
