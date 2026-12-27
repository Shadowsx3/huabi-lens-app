package com.huabi.lens.reader.study

import android.content.Context
import androidx.annotation.VisibleForTesting
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Local word knowledge state, first-class and independent of any companion
 * app. Sluka grades can be imported and exported, but the reader never needs
 * Sluka to colour a word, build a per-page vocabulary list or count states.
 *
 * Mapping to Sluka word statuses (see `SlukaStore.STATUS_*`):
 *
 * | Local state        | Stored code | Exported Sluka status | Imported from Sluka statuses |
 * |--------------------|-------------|-----------------------|------------------------------|
 * | [NEW]              | 0           | 0 (not written)       | 0, anything unknown          |
 * | [LEARNING]         | 1           | 1 (Sluka L1)          | 1 (L1), 2 (L2)               |
 * | [REVIEWING]        | 2           | 3 (Sluka L3)          | 3 (L3), 4 (L4)               |
 * | [KNOWN]            | 3           | 5 (Sluka known)       | 5 (known), 7 (linked)        |
 * | [IGNORED]          | 4           | 6 (Sluka ignored)     | 6 (ignored)                  |
 *
 * Merge strength follows the exported Sluka order (NEW < LEARNING < REVIEWING
 * < KNOWN < IGNORED), which matches Sluka's "strongest status wins" rule.
 * A stronger state always wins over a weaker one regardless of timestamp;
 * when both sides have the same strength the newer timestamp wins and on an
 * exact tie the local entry is kept.
 *
 * Deterministic encounter rules:
 *  - [recordEncounter] and [markSeen] add one encounter (capped).
 *  - A word at [NEW] promotes to [LEARNING] at 3 encounters.
 *  - A word at [LEARNING] promotes to [REVIEWING] at 8 encounters.
 *  - [KNOWN] and [IGNORED] are never changed by encounters.
 *  - Explicit [setStatus] always wins; setting [NEW] resets encounters to 0.
 *
 * Thread safety: each JSON file has one in-memory [WordKnowledgeBook]; all
 * reads and writes synchronize on that book and the file is written
 * atomically on every mutation. Entry counts per language are bounded by
 * [MAX_ENTRIES_PER_LANG], evicting the lowest-strength oldest entry first.
 */
enum class KnowledgeStatus(val code: Int, val slukaStatus: Int) {
    NEW(0, 0),
    LEARNING(1, 1),
    REVIEWING(2, 3),
    KNOWN(3, 5),
    IGNORED(4, 6);

    /**
     * Merge strength. Ordered like [slukaStatus] (0 < 1 < 3 < 5 < 6) so the
     * strongest-status rule here and in Sluka agree. [IGNORED] ranks above
     * [KNOWN] on purpose: ignoring a word is a final decision that an
     * external "learning" or "known" grade must not silently undo.
     */
    val rank: Int get() = ordinal

    companion object {
        const val SLUKA_NEW = 0
        const val SLUKA_L1 = 1
        const val SLUKA_L2 = 2
        const val SLUKA_L3 = 3
        const val SLUKA_L4 = 4
        const val SLUKA_KNOWN = 5
        const val SLUKA_IGNORED = 6
        const val SLUKA_LINKED = 7

        fun fromCode(code: Int): KnowledgeStatus {
            for (s in values()) if (s.code == code) return s
            return NEW
        }

        /** Accepts a state name ("KNOWN", "learning") or a stored code ("0".."4"); returns null when unrecognized. */
        fun parseOrNull(raw: String?): KnowledgeStatus? {
            val text = raw?.trim() ?: return null
            if (text.isEmpty()) return null
            val asInt = text.toIntOrNull()
            if (asInt != null) return values().firstOrNull { it.code == asInt }
            val upper = text.uppercase(Locale.ROOT)
            return values().firstOrNull { it.name == upper }
        }

        /** Like [parseOrNull] but falls back to [NEW] for unknown input. */
        fun fromNameOrCode(raw: String?): KnowledgeStatus = parseOrNull(raw) ?: NEW

        /** Maps a Sluka status (0..7) to the local state. */
        fun fromSluka(slukaStatus: Int): KnowledgeStatus = when (slukaStatus) {
            SLUKA_L1, SLUKA_L2 -> LEARNING
            SLUKA_L3, SLUKA_L4 -> REVIEWING
            SLUKA_KNOWN, SLUKA_LINKED -> KNOWN
            SLUKA_IGNORED -> IGNORED
            else -> NEW
        }
    }
}

/** One stored word state. [word] and [lang] are sanitized keys. */
data class WordKnowledge(
    val lang: String,
    val word: String,
    val reading: String = "",
    val status: KnowledgeStatus = KnowledgeStatus.NEW,
    val updatedAt: Long = 0L,
    val lastSeenAt: Long = 0L,
    val encounters: Int = 0,
    val source: String = WordKnowledgeStore.SOURCE_LOCAL,
)

/** Per-language counts over stored entries. Untracked words are reported as [KnowledgeStatus.NEW] by lookup, not counted here. */
data class KnowledgeSummary(
    val new: Int = 0,
    val learning: Int = 0,
    val reviewing: Int = 0,
    val known: Int = 0,
    val ignored: Int = 0,
) {
    val total: Int get() = new + learning + reviewing + known + ignored

    fun count(status: KnowledgeStatus): Int = when (status) {
        KnowledgeStatus.NEW -> new
        KnowledgeStatus.LEARNING -> learning
        KnowledgeStatus.REVIEWING -> reviewing
        KnowledgeStatus.KNOWN -> known
        KnowledgeStatus.IGNORED -> ignored
    }
}

object WordKnowledgeStore {

    const val FORMAT = "huabi-reader-word-knowledge"
    const val VERSION = 1
    const val FILE_NAME = "word_knowledge.json"

    const val LEARNING_ENCOUNTER_THRESHOLD = 3
    const val REVIEWING_ENCOUNTER_THRESHOLD = 8
    const val MAX_ENTRIES_PER_LANG = 20_000
    const val MAX_WORD_LENGTH = 64
    const val MAX_READING_LENGTH = 64
    const val MAX_ENCOUNTERS = 1_000_000

    const val SOURCE_LOCAL = "local"
    const val SOURCE_ENCOUNTER = "encounter"
    const val SOURCE_IMPORT = "import"
    const val SOURCE_SLUKA = "sluka"

    private val books = ConcurrentHashMap<String, WordKnowledgeBook>()

    fun fileFor(ctx: Context): File = StudyIo.file(ctx, FILE_NAME)

    private fun book(ctx: Context): WordKnowledgeBook {
        val file = fileFor(ctx)
        val key = file.absolutePath
        books[key]?.let { return it }
        synchronized(books) {
            books[key]?.let { return it }
            val loaded = WordKnowledgeBook()
            val text = StudyIo.readText(file)
            if (text != null) runCatching { loaded.importJson(text, replace = true) }
            books[key] = loaded
            return loaded
        }
    }

    private fun persist(ctx: Context, book: WordKnowledgeBook) {
        StudyIo.writeTextAtomic(fileFor(ctx), book.toJson(exportedAt = System.currentTimeMillis()))
    }

    /** Automatic promotion rule applied by encounters. */
    fun promotedStatus(current: KnowledgeStatus, encounters: Int): KnowledgeStatus {
        var status = current
        if (status == KnowledgeStatus.NEW && encounters >= LEARNING_ENCOUNTER_THRESHOLD) {
            status = KnowledgeStatus.LEARNING
        }
        if (status == KnowledgeStatus.LEARNING && encounters >= REVIEWING_ENCOUNTER_THRESHOLD) {
            status = KnowledgeStatus.REVIEWING
        }
        return status
    }

    /** Local state for [word], or [KnowledgeStatus.NEW] when it has no entry. */
    fun status(ctx: Context, lang: String, word: String): KnowledgeStatus {
        val b = book(ctx)
        synchronized(b) { return b.status(lang, word) }
    }

    /** Full entry for [word], or null when it has never been stored. */
    fun entry(ctx: Context, lang: String, word: String): WordKnowledge? {
        val b = book(ctx)
        synchronized(b) { return b.entry(lang, word) }
    }

    /**
     * Explicitly grades [word]. [reading] null keeps any stored reading, an
     * empty string clears it. Setting [KnowledgeStatus.NEW] resets encounters
     * to 0; other states keep the encounter count. Returns the stored state
     * (NEW for a blank word, which is not stored).
     */
    fun setStatus(
        ctx: Context,
        lang: String,
        word: String,
        status: KnowledgeStatus,
        reading: String? = null,
        atMs: Long = System.currentTimeMillis(),
    ): KnowledgeStatus {
        if (StudyIo.normalizeWord(word).isEmpty()) return KnowledgeStatus.NEW
        val b = book(ctx)
        synchronized(b) {
            val result = b.setStatus(lang, word, status, reading, atMs, SOURCE_LOCAL)
            persist(ctx, b)
            return result
        }
    }

    /**
     * Adds one encounter for [word] and applies [promotedStatus]. Returns the
     * updated entry, or null for a blank word.
     */
    fun recordEncounter(
        ctx: Context,
        lang: String,
        word: String,
        atMs: Long = System.currentTimeMillis(),
        reading: String? = null,
    ): WordKnowledge? {
        if (StudyIo.normalizeWord(word).isEmpty()) return null
        val b = book(ctx)
        synchronized(b) {
            val updated = b.recordEncounter(lang, word, atMs, reading) ?: return null
            persist(ctx, b)
            return updated
        }
    }

    /** Same as [recordEncounter] but returns only the resulting state. */
    fun markSeen(
        ctx: Context,
        lang: String,
        word: String,
        reading: String? = null,
        atMs: Long = System.currentTimeMillis(),
    ): KnowledgeStatus = recordEncounter(ctx, lang, word, atMs, reading)?.status ?: KnowledgeStatus.NEW

    /** Stored entries for [lang], most recently updated first, optionally filtered by [status]. */
    fun list(ctx: Context, lang: String, status: KnowledgeStatus? = null): List<WordKnowledge> {
        val b = book(ctx)
        synchronized(b) { return b.list(lang, status) }
    }

    /** Word to state map for every stored entry of [lang], ready for `ReaderStudyText`. */
    fun statusMap(ctx: Context, lang: String): Map<String, KnowledgeStatus> {
        val b = book(ctx)
        synchronized(b) {
            return b.list(lang, null).associate { it.word to it.status }
        }
    }

    fun summary(ctx: Context, lang: String): KnowledgeSummary {
        val b = book(ctx)
        synchronized(b) { return b.summary(lang) }
    }

    fun remove(ctx: Context, lang: String, word: String): Boolean {
        val b = book(ctx)
        synchronized(b) {
            val removed = b.remove(lang, word)
            if (removed) persist(ctx, b)
            return removed
        }
    }

    /**
     * Sluka-compatible word map for [lang]: word -> Sluka status (1, 3, 5 or
     * 6). [KnowledgeStatus.NEW] entries are omitted (Sluka stores no "new"
     * record). Feed each pair to `SlukaStore.markStatus` when connected.
     */
    fun toSlukaWordMap(ctx: Context, lang: String): Map<String, Int> {
        val b = book(ctx)
        synchronized(b) { return b.toSlukaWordMap(lang) }
    }

    /**
     * Merges an external Sluka-style word map (word -> status 0..7) into the
     * local store. [times] optionally carries the Sluka snapshot timestamps
     * for the same words (missing means timestamp 0). Returns how many
     * entries changed or were added. Status 0 (and unknown codes) are ignored.
     */
    fun mergeSlukaWords(
        ctx: Context,
        lang: String,
        words: Map<String, Int>,
        times: Map<String, Long> = emptyMap(),
    ): Int {
        if (words.isEmpty()) return 0
        val b = book(ctx)
        synchronized(b) {
            val changed = b.mergeSluka(lang, words, times)
            if (changed > 0) persist(ctx, b)
            return changed
        }
    }

    /** JSON export of one language or (when [lang] is null) every stored language. */
    fun exportJson(
        ctx: Context,
        lang: String? = null,
        exportedAt: Long = System.currentTimeMillis(),
    ): String {
        val b = book(ctx)
        synchronized(b) { return b.toJson(langFilter = lang, exportedAt = exportedAt) }
    }

    /** Imports [json] produced by [exportJson], merging with the same rank/timestamp rule. Returns entries applied. */
    fun importJson(ctx: Context, json: String): Int {
        val b = book(ctx)
        synchronized(b) {
            val applied = b.importJson(json, replace = false)
            if (applied > 0) persist(ctx, b)
            return applied
        }
    }

    /** Drops in-memory books so the next call reloads from disk (simulated process restart). */
    @VisibleForTesting
    fun clearMemoryForTest() {
        books.clear()
    }

    /**
     * Drops in-memory books so the next call reloads the file from disk.
     * Called by the local backup centre after a restore replaced the JSON.
     */
    fun invalidateCacheForRestore() {
        books.clear()
    }

    /** Drops the in-memory book and deletes its JSON file. */
    @VisibleForTesting
    fun resetForTest(ctx: Context) {
        val file = fileFor(ctx)
        books.remove(file.absolutePath)
        StudyIo.delete(file)
    }
}

/**
 * Pure in-memory word knowledge book. Android-free so merge, promotion,
 * eviction and import/export rules can be tested directly; the public
 * [WordKnowledgeStore] adds file persistence on top.
 */
internal class WordKnowledgeBook(
    maxEntriesPerLang: Int = WordKnowledgeStore.MAX_ENTRIES_PER_LANG,
) {
    private val cap: Int = maxEntriesPerLang.coerceAtLeast(1)
    private val langs: MutableMap<String, MutableMap<String, WordKnowledge>> = LinkedHashMap()

    fun status(lang: String, word: String): KnowledgeStatus {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        return langs[l]?.get(w)?.status ?: KnowledgeStatus.NEW
    }

    fun entry(lang: String, word: String): WordKnowledge? {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        return langs[l]?.get(w)
    }

    fun setStatus(
        lang: String,
        word: String,
        status: KnowledgeStatus,
        reading: String? = null,
        atMs: Long = 0L,
        source: String = WordKnowledgeStore.SOURCE_LOCAL,
    ): KnowledgeStatus {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        if (w.isEmpty()) return KnowledgeStatus.NEW
        val map = langs.getOrPut(l) { LinkedHashMap() }
        val existing = map[w]
        val now = atMs.coerceAtLeast(0L)
        val next = if (existing == null) {
            WordKnowledge(
                lang = l,
                word = w,
                reading = reading?.let { StudyIo.normalizeReading(it) } ?: "",
                status = status,
                updatedAt = now,
                lastSeenAt = 0L,
                encounters = 0,
                source = source,
            )
        } else {
            existing.copy(
                reading = if (reading == null) existing.reading else StudyIo.normalizeReading(reading),
                status = status,
                updatedAt = maxOf(existing.updatedAt, now),
                encounters = if (status == KnowledgeStatus.NEW) 0 else existing.encounters,
                source = source,
            )
        }
        map[w] = next
        trim(l, w)
        return next.status
    }

    fun recordEncounter(
        lang: String,
        word: String,
        atMs: Long,
        reading: String? = null,
    ): WordKnowledge? {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        if (w.isEmpty()) return null
        val map = langs.getOrPut(l) { LinkedHashMap() }
        val existing = map[w]
        val now = atMs.coerceAtLeast(0L)
        val normalizedReading = reading?.let { StudyIo.normalizeReading(it) }
        val next = if (existing == null) {
            val fresh = WordKnowledge(
                lang = l,
                word = w,
                reading = normalizedReading ?: "",
                status = KnowledgeStatus.NEW,
                updatedAt = now,
                lastSeenAt = now,
                encounters = 1,
                source = WordKnowledgeStore.SOURCE_ENCOUNTER,
            )
            fresh.copy(status = WordKnowledgeStore.promotedStatus(fresh.status, fresh.encounters))
        } else {
            val encounters = if (existing.encounters >= WordKnowledgeStore.MAX_ENCOUNTERS) {
                existing.encounters
            } else {
                existing.encounters + 1
            }
            val newStatus = WordKnowledgeStore.promotedStatus(existing.status, encounters)
            existing.copy(
                reading = if (!normalizedReading.isNullOrEmpty()) normalizedReading else existing.reading,
                status = newStatus,
                updatedAt = maxOf(existing.updatedAt, now),
                lastSeenAt = maxOf(existing.lastSeenAt, now),
                encounters = encounters,
                source = if (newStatus != existing.status) WordKnowledgeStore.SOURCE_ENCOUNTER else existing.source,
            )
        }
        map[w] = next
        trim(l, w)
        return next
    }

    fun remove(lang: String, word: String): Boolean {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        val map = langs[l] ?: return false
        val removed = map.remove(w) != null
        if (map.isEmpty()) langs.remove(l)
        return removed
    }

    fun list(lang: String, status: KnowledgeStatus? = null): List<WordKnowledge> {
        val l = StudyIo.normalizeLang(lang)
        val map = langs[l] ?: return emptyList()
        return map.values
            .filter { status == null || it.status == status }
            .sortedWith(compareByDescending<WordKnowledge> { it.updatedAt }.thenBy { it.word })
    }

    fun summary(lang: String): KnowledgeSummary {
        val l = StudyIo.normalizeLang(lang)
        val map = langs[l] ?: return KnowledgeSummary()
        var new = 0
        var learning = 0
        var reviewing = 0
        var known = 0
        var ignored = 0
        for (e in map.values) {
            when (e.status) {
                KnowledgeStatus.NEW -> new++
                KnowledgeStatus.LEARNING -> learning++
                KnowledgeStatus.REVIEWING -> reviewing++
                KnowledgeStatus.KNOWN -> known++
                KnowledgeStatus.IGNORED -> ignored++
            }
        }
        return KnowledgeSummary(new, learning, reviewing, known, ignored)
    }

    fun toSlukaWordMap(lang: String): Map<String, Int> {
        val l = StudyIo.normalizeLang(lang)
        val map = langs[l] ?: return emptyMap()
        val out = LinkedHashMap<String, Int>()
        for (e in map.values) {
            if (e.status.slukaStatus != KnowledgeStatus.SLUKA_NEW) out[e.word] = e.status.slukaStatus
        }
        return out
    }

    fun mergeSluka(
        lang: String,
        words: Map<String, Int>,
        times: Map<String, Long> = emptyMap(),
        source: String = WordKnowledgeStore.SOURCE_SLUKA,
    ): Int {
        var changed = 0
        for ((rawWord, rawStatus) in words) {
            val w = StudyIo.normalizeWord(rawWord)
            if (w.isEmpty()) continue
            val mapped = KnowledgeStatus.fromSluka(rawStatus)
            if (mapped == KnowledgeStatus.NEW) continue
            val ts = times[rawWord] ?: times[w] ?: 0L
            val applied = mergeIncoming(
                lang = lang,
                word = w,
                status = mapped,
                reading = "",
                updatedAt = ts,
                lastSeenAt = ts,
                encounters = 0,
                source = source,
                createWhenNew = false,
            )
            if (applied) changed++
        }
        return changed
    }

    /**
     * Merges one incoming record. Higher rank wins; equal rank defers to the
     * newer timestamp; ties keep the local record. [createWhenNew] controls
     * whether an incoming [KnowledgeStatus.NEW] with no local entry is stored
     * (true for own JSON imports, false for Sluka maps).
     */
    fun mergeIncoming(
        lang: String,
        word: String,
        status: KnowledgeStatus,
        reading: String = "",
        updatedAt: Long = 0L,
        lastSeenAt: Long = 0L,
        encounters: Int = 0,
        source: String = WordKnowledgeStore.SOURCE_IMPORT,
        createWhenNew: Boolean = true,
    ): Boolean {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        if (w.isEmpty()) return false
        val map = langs.getOrPut(l) { LinkedHashMap() }
        val local = map[w]
        val incomingAt = updatedAt.coerceAtLeast(0L)
        val incomingSeen = maxOf(lastSeenAt.coerceAtLeast(0L), incomingAt)
        val incomingEncounters = encounters.coerceAtLeast(0).coerceAtMost(WordKnowledgeStore.MAX_ENCOUNTERS)
        val normalizedReading = StudyIo.normalizeReading(reading)
        val incomingSource = StudyIo.normalizeToken(source, 24).ifEmpty { WordKnowledgeStore.SOURCE_IMPORT }
        if (local == null) {
            if (status == KnowledgeStatus.NEW && !createWhenNew) return false
            map[w] = WordKnowledge(
                lang = l,
                word = w,
                reading = normalizedReading,
                status = status,
                updatedAt = incomingAt,
                lastSeenAt = incomingSeen,
                encounters = incomingEncounters,
                source = incomingSource,
            )
            trim(l, w)
            return true
        }
        val takeIncoming = when {
            status.rank > local.status.rank -> true
            status.rank < local.status.rank -> false
            else -> incomingAt > local.updatedAt
        }
        if (!takeIncoming) return false
        val merged = local.copy(
            reading = if (normalizedReading.isNotEmpty()) normalizedReading else local.reading,
            status = status,
            updatedAt = maxOf(local.updatedAt, incomingAt),
            lastSeenAt = maxOf(local.lastSeenAt, incomingSeen),
            encounters = maxOf(local.encounters, incomingEncounters),
            source = incomingSource,
        )
        if (merged == local) return false
        map[w] = merged
        return true
    }

    fun toJson(langFilter: String? = null, exportedAt: Long = 0L): String {
        val root = JSONObject()
        root.put("format", WordKnowledgeStore.FORMAT)
        root.put("version", WordKnowledgeStore.VERSION)
        root.put("exportedAt", exportedAt)
        val langsObj = JSONObject()
        val keys: List<String> = if (langFilter == null) {
            langs.keys.toList()
        } else {
            listOf(StudyIo.normalizeLang(langFilter))
        }
        for (l in keys) {
            val map = langs[l] ?: continue
            val wordsObj = JSONObject()
            for (e in map.values.sortedBy { it.word }) {
                val o = JSONObject()
                o.put("word", e.word)
                o.put("status", e.status.name)
                o.put("reading", e.reading)
                o.put("updatedAt", e.updatedAt)
                o.put("lastSeenAt", e.lastSeenAt)
                o.put("encounters", e.encounters)
                o.put("source", e.source)
                wordsObj.put(e.word, o)
            }
            val langObj = JSONObject()
            langObj.put("words", wordsObj)
            langsObj.put(l, langObj)
        }
        root.put("langs", langsObj)
        return root.toString()
    }

    /**
     * Imports the JSON format written by [toJson]. When [replace] is true the
     * current contents are dropped first (disk load). Returns how many
     * entries were created or changed.
     */
    fun importJson(text: String, replace: Boolean = false): Int {
        val root = StudyIo.parseObject(text) ?: return 0
        val langsObj = root.optJSONObject("langs") ?: return 0
        if (replace) langs.clear()
        var applied = 0
        val langKeys = langsObj.keys()
        while (langKeys.hasNext()) {
            val rawLang = langKeys.next()
            val wordsObj = langsObj.optJSONObject(rawLang)?.optJSONObject("words") ?: continue
            val wordKeys = wordsObj.keys()
            while (wordKeys.hasNext()) {
                val key = wordKeys.next()
                val obj = wordsObj.optJSONObject(key) ?: continue
                val rawStatus = obj.opt("status")?.toString() ?: continue
                val status = KnowledgeStatus.parseOrNull(rawStatus) ?: continue
                val word = StudyIo.normalizeWord(obj.optString("word", key))
                if (word.isEmpty()) continue
                val reading = StudyIo.normalizeReading(obj.optString("reading", ""))
                val updatedAt = obj.optLong("updatedAt", 0L).coerceAtLeast(0L)
                val lastSeenAt = obj.optLong("lastSeenAt", updatedAt).coerceAtLeast(0L)
                val encounters = obj.optInt("encounters", 0).coerceAtLeast(0)
                val source = StudyIo.normalizeToken(obj.optString("source", WordKnowledgeStore.SOURCE_IMPORT), 24)
                    .ifEmpty { WordKnowledgeStore.SOURCE_IMPORT }
                val ok = mergeIncoming(
                    lang = rawLang,
                    word = word,
                    status = status,
                    reading = reading,
                    updatedAt = updatedAt,
                    lastSeenAt = lastSeenAt,
                    encounters = encounters,
                    source = source,
                    createWhenNew = true,
                )
                if (ok) applied++
            }
        }
        return applied
    }

    private fun trim(lang: String, protectedWord: String? = null) {
        val map = langs[lang] ?: return
        while (map.size > cap) {
            val pool = map.values.filter { it.word != protectedWord }
            val victim = pool.minWithOrNull(EVICT_ORDER) ?: map.values.minWithOrNull(EVICT_ORDER) ?: break
            map.remove(victim.word)
        }
    }

    private companion object {
        val EVICT_ORDER: Comparator<WordKnowledge> = compareBy<WordKnowledge> { it.status.rank }
            .thenBy { it.updatedAt }
            .thenBy { it.word }
    }
}
