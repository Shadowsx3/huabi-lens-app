package com.huabi.lens.vocab.states

import android.content.Context
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.ReaderStudyBridge
import com.huabi.lens.reader.study.WordKnowledge
import com.huabi.lens.reader.study.WordKnowledgeStore

/**
 * Small Android-side wrapper around `WordKnowledgeStore` for the game
 * surfaces. Every local write persists through the store and then bumps
 * [LocalWordStateSignals] so the boxes recolour live. Sluka is an optional
 * mirror only: nothing here needs a Sluka server, and a failed mirror never
 * rolls back the local grade.
 */
object WordStateActions {

    val MAX_WORD_LENGTH = WordKnowledgeStore.MAX_WORD_LENGTH

    private fun appContext(ctx: Context): Context = ctx.applicationContext ?: ctx

    /** Resolve a local state for [candidates] from the in-memory status map. */
    fun statusOf(ctx: Context, sourceLang: String, vararg candidates: String): KnowledgeStatus {
        val lang = LocalWordStates.langFor(sourceLang)
        val map = runCatching { WordKnowledgeStore.statusMap(appContext(ctx), lang) }.getOrDefault(emptyMap())
        return LocalWordStates.statusFor(map, *candidates)
    }

    fun entryOf(ctx: Context, sourceLang: String, word: String): WordKnowledge? =
        WordKnowledgeStore.entry(appContext(ctx), LocalWordStates.langFor(sourceLang), word)

    /**
     * Grades [word] locally, storing [reading] when supplied, and bumps the
     * change signal. Returns the entry as it was before the write so the
     * caller can offer exact Undo.
     */
    fun grade(
        ctx: Context,
        sourceLang: String,
        word: String,
        status: KnowledgeStatus,
        reading: String? = null,
        atMs: Long = System.currentTimeMillis(),
    ): WordKnowledge? {
        val app = appContext(ctx)
        val lang = LocalWordStates.langFor(sourceLang)
        val before = WordKnowledgeStore.entry(app, lang, word)
        WordKnowledgeStore.setStatus(app, lang, word, status, reading = reading, atMs = atMs)
        LocalWordStateSignals.bump()
        return before
    }

    /** Restores the state recorded by [before], or removes a newly created entry. */
    fun undo(ctx: Context, sourceLang: String, word: String, before: WordKnowledge?) {
        val app = appContext(ctx)
        val lang = LocalWordStates.langFor(sourceLang)
        when (val plan = WordStateUndo.forBefore(before)) {
            WordStateUndo.Remove -> WordKnowledgeStore.remove(app, lang, word)
            is WordStateUndo.Restore -> WordKnowledgeStore.setStatus(
                app, lang, word, plan.entry.status, reading = plan.entry.reading,
            )
        }
        LocalWordStateSignals.bump()
    }

    /**
     * Counts one lookup encounter for [word] (with [reading] when known).
     * Bumps the signal only when the stored state changed, such as a
     * promotion from new to learning.
     */
    fun markSeen(ctx: Context, sourceLang: String, word: String, reading: String? = null): KnowledgeStatus {
        if (word.isBlank()) return KnowledgeStatus.NEW
        val app = appContext(ctx)
        val lang = LocalWordStates.langFor(sourceLang)
        val before = WordKnowledgeStore.status(app, lang, word)
        val after = WordKnowledgeStore.markSeen(app, lang, word, reading = reading)
        if (after != before) LocalWordStateSignals.bump()
        return after
    }

    /**
     * Pushes [word]'s local grade to Sluka when a server is connected.
     * Returns null when Sluka is not connected (nothing done). Call from a
     * background coroutine; never throws.
     */
    suspend fun mirrorIfConnected(ctx: Context, sourceLang: String, word: String): Result<Int>? {
        val app = appContext(ctx)
        if (!ReaderStudyBridge.isSlukaConnected(app)) return null
        return runCatching {
            ReaderStudyBridge.pushToSluka(app, LocalWordStates.langFor(sourceLang), listOf(word))
        }.getOrElse { Result.failure(it) }
    }
}
