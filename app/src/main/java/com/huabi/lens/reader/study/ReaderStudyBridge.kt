package com.huabi.lens.reader.study

import android.content.Context
import com.huabi.lens.sluka.SlukaStore

/**
 * Thin, read-only bridge to the existing `SlukaStore`. It never edits Sluka
 * files directly; every read and write goes through SlukaStore's public API.
 * The reader study layer works with Sluka absent, so every caller can ignore
 * a null/failed bridge result without affecting local state.
 *
 * Usage from the reader UI:
 *  - On lookup of [word] while Sluka is connected:
 *    `lifecycleScope.launch { ReaderStudyBridge.mirrorLookupToSluka(ctx, "ja", word) }`
 *    This calls `SlukaStore.markStatus(ctx, SlukaStore.langFor(lang), word, STATUS_L1)`
 *    only when `SlukaStore.isConnected(ctx)` is true.
 *  - On opening a book or the study panel: call [importFromSluka] with the
 *    candidate words (page vocabulary, lookup log words) to pull existing
 *    Sluka grades into local [WordKnowledgeStore] state. SlukaStore has no
 *    public "list every word" API, so the caller supplies the candidate list.
 *  - To push local grades back to Sluka: call [pushToSluka] in a background
 *    coroutine when `SlukaStore.isConnected(ctx)`; it reads
 *    [WordKnowledgeStore.toSlukaWordMap] and calls `SlukaStore.markStatus`
 *    for each changed/allowed word.
 */
object ReaderStudyBridge {

    /** Sluka snapshot language key for an app source language ("ja-JP" -> "ja"). */
    fun slukaLanguage(lang: String): String = SlukaStore.langFor(lang)

    /** True when Sluka has a server URL and token configured. */
    fun isSlukaConnected(ctx: Context): Boolean = SlukaStore.isConnected(ctx)

    /**
     * Reads Sluka statuses for [words] (through `SlukaStore.statusFor`) and
     * merges any graded ones into [WordKnowledgeStore] using its rank and
     * timestamp merge rule. Returns how many local entries changed. Never
     * touches the network.
     */
    fun importFromSluka(ctx: Context, lang: String, words: Collection<String>): Int {
        if (words.isEmpty()) return 0
        val slukaLang = SlukaStore.langFor(lang)
        val map = LinkedHashMap<String, Int>()
        for (raw in words) {
            val word = StudyIo.normalizeWord(raw)
            if (word.isEmpty() || map.containsKey(word)) continue
            val status = SlukaStore.statusFor(ctx, slukaLang, word)
            if (status != SlukaStore.STATUS_NEW) map[word] = status
        }
        if (map.isEmpty()) return 0
        return WordKnowledgeStore.mergeSlukaWords(ctx, lang, map)
    }

    /**
     * Mirrors one lookup to Sluka as a Sluka L1 (learning) grade when Sluka
     * is connected. Returns null when Sluka is not connected (nothing was
     * done); otherwise returns SlukaStore's Result. Call from a coroutine.
     */
    suspend fun mirrorLookupToSluka(
        ctx: Context,
        lang: String,
        word: String,
        slukaStatus: Int = SlukaStore.STATUS_L1,
    ): Result<Unit>? {
        if (!SlukaStore.isConnected(ctx)) return null
        val clean = StudyIo.normalizeWord(word)
        if (clean.isEmpty()) return Result.success(Unit)
        return SlukaStore.markStatus(ctx, SlukaStore.langFor(lang), clean, slukaStatus)
    }

    /**
     * Pushes local word grades to Sluka. When [words] is null every graded
     * local word (NEW entries excluded) is pushed; otherwise only the listed
     * words that have a local grade. Returns the number of successful pushes,
     * or the first failure after attempting the rest. When
     * [onlyIfConnected] is true and Sluka is not connected, returns success(0)
     * without any network call.
     *
     * Each push goes through `SlukaStore.markStatus`, which may persist and
     * push a snapshot; call this from a background coroutine and do not call
     * it per keystroke.
     */
    suspend fun pushToSluka(
        ctx: Context,
        lang: String,
        words: Collection<String>? = null,
        onlyIfConnected: Boolean = true,
    ): Result<Int> {
        if (onlyIfConnected && !SlukaStore.isConnected(ctx)) return Result.success(0)
        val map = WordKnowledgeStore.toSlukaWordMap(ctx, lang)
        if (map.isEmpty()) return Result.success(0)
        val targets: List<String> = if (words == null) {
            map.keys.toList()
        } else {
            words.map { StudyIo.normalizeWord(it) }.filter { it.isNotEmpty() && map.containsKey(it) }.distinct()
        }
        if (targets.isEmpty()) return Result.success(0)
        val slukaLang = SlukaStore.langFor(lang)
        var pushed = 0
        var firstError: Throwable? = null
        for (word in targets) {
            val status = map[word] ?: continue
            val result = SlukaStore.markStatus(ctx, slukaLang, word, status)
            if (result.isSuccess) {
                pushed++
            } else if (firstError == null) {
                firstError = result.exceptionOrNull()
            }
        }
        val error = firstError
        return if (error != null) Result.failure(error) else Result.success(pushed)
    }
}
