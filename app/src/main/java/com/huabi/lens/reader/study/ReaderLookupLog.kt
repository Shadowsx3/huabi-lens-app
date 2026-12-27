package com.huabi.lens.reader.study

import android.content.Context
import androidx.annotation.VisibleForTesting
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * One word looked up while reading. [word] and [reading] are sanitized,
 * [context] is a short snippet of the surrounding sentence, [count] is how
 * many times the word has been looked up since it entered the log.
 */
data class LookupEntry(
    val word: String,
    val reading: String = "",
    val bookId: String = "",
    val page: Int = 0,
    val timestamp: Long = 0L,
    val context: String = "",
    val lang: String = "ja",
    val count: Int = 1,
)

/**
 * Recent words looked up while reading, deduplicated per (language, word).
 * A repeated lookup moves the word to the front of recency, bumps [LookupEntry.count]
 * and refreshes any non-blank reading, context, book or page. At most
 * [MAX_ENTRIES] unique words are kept; the least recently looked-up word is
 * evicted first.
 *
 * Persisted under `filesDir/reader_study/lookup_log.json`.
 *
 * Bridges (no edits to `SlukaStore`):
 *  - [toSlukaWordMap] produces word -> Sluka status (all entries default to
 *    [SLUKA_STATUS_LEARNING], words in `knownWords` get [SLUKA_STATUS_KNOWN]).
 *    The UI sends each pair through `SlukaStore.markStatus` only when
 *    `SlukaStore.isConnected(ctx)` is true, as a background coroutine.
 *  - [toTsv] produces tab-separated rows (word, reading, context, book id,
 *    page) that can be imported into a flashcard app or saved as a file.
 *
 * [ReaderStudyBridge] wraps both flows.
 */
object ReaderLookupLog {

    const val FORMAT = "huabi-reader-lookup-log"
    const val VERSION = 1
    const val FILE_NAME = "lookup_log.json"
    const val MAX_ENTRIES = 500
    const val MAX_CONTEXT_LENGTH = 240

    /** Same values as `SlukaStore.STATUS_L1`, `STATUS_L3`, `STATUS_KNOWN`, `STATUS_IGNORED`. */
    const val SLUKA_STATUS_LEARNING = 1
    const val SLUKA_STATUS_REVIEWING = 3
    const val SLUKA_STATUS_KNOWN = 5
    const val SLUKA_STATUS_IGNORED = 6

    private val books = ConcurrentHashMap<String, LookupLogBook>()

    fun fileFor(ctx: Context): File = StudyIo.file(ctx, FILE_NAME)

    private fun book(ctx: Context): LookupLogBook {
        val file = fileFor(ctx)
        val key = file.absolutePath
        books[key]?.let { return it }
        synchronized(books) {
            books[key]?.let { return it }
            val loaded = LookupLogBook()
            val text = StudyIo.readText(file)
            if (text != null) runCatching { loaded.loadJson(text) }
            books[key] = loaded
            return loaded
        }
    }

    private fun persist(ctx: Context, book: LookupLogBook) {
        StudyIo.writeTextAtomic(fileFor(ctx), book.toJson())
    }

    /**
     * Logs a lookup of [word] and returns the stored entry (with its new
     * [LookupEntry.count]), or null for a blank word. [lang] is reduced to
     * its base code ("ja-JP" -> "ja"). Timestamps move forward only.
     */
    fun record(
        ctx: Context,
        word: String,
        reading: String = "",
        bookId: String = "",
        page: Int = 0,
        timestamp: Long = System.currentTimeMillis(),
        context: String = "",
        lang: String = "ja",
    ): LookupEntry? {
        if (StudyIo.normalizeWord(word).isEmpty()) return null
        val b = book(ctx)
        synchronized(b) {
            val entry = b.record(word, reading, bookId, page, timestamp, context, lang) ?: return null
            persist(ctx, b)
            return entry
        }
    }

    /** Newest lookup first; [limit] caps the result. */
    fun listRecent(ctx: Context, limit: Int = 50, lang: String? = null): List<LookupEntry> {
        val b = book(ctx)
        synchronized(b) { return b.listRecent(limit, lang) }
    }

    /** Entries whose most recent lookup happened in [bookId], newest first. */
    fun listForBook(ctx: Context, bookId: String, limit: Int = 100): List<LookupEntry> {
        val b = book(ctx)
        synchronized(b) { return b.listForBook(bookId, limit) }
    }

    /** Most looked-up words first; ties broken by most recent lookup. */
    fun frequentWords(
        ctx: Context,
        limit: Int = 20,
        lang: String? = null,
        minCount: Int = 1,
    ): List<LookupEntry> {
        val b = book(ctx)
        synchronized(b) { return b.frequentWords(limit, lang, minCount) }
    }

    /** The stored entry for (language, word), or null when it is not in the log. */
    fun find(ctx: Context, lang: String, word: String): LookupEntry? {
        val b = book(ctx)
        synchronized(b) { return b.find(lang, word) }
    }

    fun count(ctx: Context): Int {
        val b = book(ctx)
        synchronized(b) { return b.count() }
    }

    /**
     * Sluka-style word map built from the log for [lang]. Every logged word
     * maps to [status] (default [SLUKA_STATUS_LEARNING]) unless it is in
     * [knownWords] (sanitized word text), which maps to [knownStatus]
     * (default [SLUKA_STATUS_KNOWN]).
     */
    fun toSlukaWordMap(
        ctx: Context,
        lang: String = "ja",
        status: Int = SLUKA_STATUS_LEARNING,
        knownWords: Set<String> = emptySet(),
        knownStatus: Int = SLUKA_STATUS_KNOWN,
    ): Map<String, Int> {
        val b = book(ctx)
        synchronized(b) { return b.toSlukaWordMap(lang, status, knownWords, knownStatus) }
    }

    /**
     * Tab-separated rows for flashcard import: word, reading, context, book
     * id, page. No header row; tabs and newlines never appear inside fields
     * because every field is whitespace-sanitized. Most recent first.
     */
    fun toTsv(ctx: Context, lang: String? = null, limit: Int = MAX_ENTRIES): String {
        val b = book(ctx)
        synchronized(b) { return b.toTsv(lang, limit) }
    }

    /** JSON dump of the stored log (backup/debug and persistence tests). */
    fun exportJson(ctx: Context): String {
        val b = book(ctx)
        synchronized(b) { return b.toJson() }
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
 * Pure in-memory lookup log. Android-free so dedupe, eviction, ordering and
 * export rules can be tested directly.
 */
internal class LookupLogBook(
    maxEntries: Int = ReaderLookupLog.MAX_ENTRIES,
) {
    private val cap: Int = maxEntries.coerceAtLeast(1)
    private val entries: MutableMap<String, LookupEntry> = LinkedHashMap()

    private fun keyOf(lang: String, word: String): String =
        StudyIo.normalizeLang(lang) + "\u001F" + StudyIo.normalizeWord(word)

    fun record(
        word: String,
        reading: String,
        bookId: String,
        page: Int,
        timestamp: Long,
        context: String,
        lang: String,
    ): LookupEntry? {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        if (w.isEmpty()) return null
        val key = l + "\u001F" + w
        val ts = timestamp.coerceAtLeast(0L)
        val newReading = StudyIo.normalizeReading(reading)
        val newBook = StudyIo.normalizeToken(bookId, 128)
        val newContext = StudyIo.normalizeToken(context, ReaderLookupLog.MAX_CONTEXT_LENGTH)
        val safePage = page.coerceAtLeast(0)
        val existing = entries[key]
        val next = if (existing == null) {
            LookupEntry(
                word = w,
                reading = newReading,
                bookId = newBook,
                page = if (newBook.isNotEmpty()) safePage else 0,
                timestamp = ts,
                context = newContext,
                lang = l,
                count = 1,
            )
        } else {
            val bookChanged = newBook.isNotEmpty()
            existing.copy(
                reading = if (newReading.isNotEmpty()) newReading else existing.reading,
                bookId = if (bookChanged) newBook else existing.bookId,
                page = if (bookChanged) safePage else existing.page,
                timestamp = maxOf(existing.timestamp, ts),
                context = if (newContext.isNotEmpty()) newContext else existing.context,
                count = if (existing.count >= Int.MAX_VALUE) existing.count else existing.count + 1,
            )
        }
        if (existing == null) {
            while (entries.size >= cap) evictOldest()
        }
        entries[key] = next
        return next
    }

    fun find(lang: String, word: String): LookupEntry? = entries[keyOf(lang, word)]

    fun count(): Int = entries.size

    fun listRecent(limit: Int, lang: String? = null): List<LookupEntry> {
        val take = limit.coerceAtLeast(0)
        if (take == 0) return emptyList()
        val filter = lang?.let { StudyIo.normalizeLang(it) }
        return entries.values
            .asSequence()
            .filter { filter == null || it.lang == filter }
            .sortedWith(RECENCY_ORDER)
            .take(take)
            .toList()
    }

    fun listForBook(bookId: String, limit: Int): List<LookupEntry> {
        val take = limit.coerceAtLeast(0)
        val id = StudyIo.normalizeToken(bookId, 128)
        if (take == 0 || id.isEmpty()) return emptyList()
        return entries.values
            .asSequence()
            .filter { it.bookId == id }
            .sortedWith(RECENCY_ORDER)
            .take(take)
            .toList()
    }

    fun frequentWords(limit: Int, lang: String?, minCount: Int): List<LookupEntry> {
        val take = limit.coerceAtLeast(0)
        if (take == 0) return emptyList()
        val filter = lang?.let { StudyIo.normalizeLang(it) }
        val threshold = minCount.coerceAtLeast(1)
        return entries.values
            .asSequence()
            .filter { it.count >= threshold && (filter == null || it.lang == filter) }
            .sortedWith(FREQUENCY_ORDER)
            .take(take)
            .toList()
    }

    fun toSlukaWordMap(
        lang: String,
        status: Int,
        knownWords: Set<String>,
        knownStatus: Int,
    ): Map<String, Int> {
        val l = StudyIo.normalizeLang(lang)
        val known = knownWords.map { StudyIo.normalizeWord(it) }.filter { it.isNotEmpty() }.toHashSet()
        val out = LinkedHashMap<String, Int>()
        for (e in entries.values.sortedWith(RECENCY_ORDER)) {
            if (e.lang != l) continue
            out[e.word] = if (known.contains(e.word)) knownStatus else status
        }
        return out
    }

    fun toTsv(lang: String?, limit: Int): String {
        val take = limit.coerceAtLeast(0)
        if (take == 0) return ""
        val filter = lang?.let { StudyIo.normalizeLang(it) }
        return entries.values
            .asSequence()
            .filter { filter == null || it.lang == filter }
            .sortedWith(RECENCY_ORDER)
            .take(take)
            .joinToString("\n") { e ->
                listOf(e.word, e.reading, e.context, e.bookId, e.page.toString()).joinToString("\t")
            }
    }

    fun toJson(): String {
        val root = JSONObject()
        root.put("format", ReaderLookupLog.FORMAT)
        root.put("version", ReaderLookupLog.VERSION)
        val arr = JSONArray()
        for (e in entries.values.sortedWith(RECENCY_ORDER)) {
            arr.put(
                JSONObject()
                    .put("word", e.word)
                    .put("reading", e.reading)
                    .put("bookId", e.bookId)
                    .put("page", e.page)
                    .put("timestamp", e.timestamp)
                    .put("context", e.context)
                    .put("lang", e.lang)
                    .put("count", e.count)
            )
        }
        root.put("entries", arr)
        return root.toString()
    }

    fun loadJson(text: String) {
        val root = StudyIo.parseObject(text) ?: return
        entries.clear()
        val arr = root.optJSONArray("entries") ?: return
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val word = StudyIo.normalizeWord(o.optString("word", ""))
            if (word.isEmpty()) continue
            val lang = StudyIo.normalizeLang(o.optString("lang", "ja"))
            val parsed = LookupEntry(
                word = word,
                reading = StudyIo.normalizeReading(o.optString("reading", "")),
                bookId = StudyIo.normalizeToken(o.optString("bookId", ""), 128),
                page = o.optInt("page", 0).coerceAtLeast(0),
                timestamp = o.optLong("timestamp", 0L).coerceAtLeast(0L),
                context = StudyIo.normalizeToken(o.optString("context", ""), ReaderLookupLog.MAX_CONTEXT_LENGTH),
                lang = lang,
                count = o.optInt("count", 1).coerceAtLeast(1),
            )
            val key = lang + "\u001F" + word
            val existing = entries[key]
            entries[key] = if (existing == null) {
                parsed
            } else {
                val newer = if (parsed.timestamp >= existing.timestamp) parsed else existing
                newer.copy(count = maxOf(existing.count, parsed.count))
            }
        }
        while (entries.size > cap) evictOldest()
    }

    private fun evictOldest() {
        val victim = entries.values
            .minWithOrNull(compareBy<LookupEntry> { it.timestamp }.thenBy { it.word }.thenBy { it.lang })
            ?: return
        entries.remove(victim.lang + "\u001F" + victim.word)
    }

    private companion object {
        val RECENCY_ORDER: Comparator<LookupEntry> = compareByDescending<LookupEntry> { it.timestamp }
            .thenBy { it.word }
            .thenBy { it.lang }

        val FREQUENCY_ORDER: Comparator<LookupEntry> = compareByDescending<LookupEntry> { it.count }
            .thenByDescending { it.timestamp }
            .thenBy { it.word }
            .thenBy { it.lang }
    }
}
