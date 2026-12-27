package com.huabi.lens.reader.study

import android.content.Context
import androidx.annotation.VisibleForTesting
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A reader bookmark. [offset] is an optional character offset inside [page]
 * (null when the bookmark points at a whole page). [id] is assigned by
 * [ReaderMarksStore.addBookmark].
 */
data class Bookmark(
    val id: String,
    val bookId: String,
    val page: Int,
    val label: String,
    val offset: Int? = null,
    val createdAt: Long = 0L,
)

/**
 * A reader highlight with an optional note. [start] and [end] are character
 * offsets into the page text, end exclusive. [color] is a short style key
 * (default [ReaderMarksStore.DEFAULT_HIGHLIGHT_COLOR]), not an ARGB value, so
 * the UI maps it to theme tokens.
 */
data class Highlight(
    val id: String,
    val bookId: String,
    val page: Int,
    val start: Int,
    val end: Int,
    val text: String,
    val note: String = "",
    val color: String = ReaderMarksStore.DEFAULT_HIGHLIGHT_COLOR,
    val createdAt: Long = 0L,
)

/**
 * Bookmarks and highlights/notes per book. Persisted as one JSON document
 * under `filesDir/reader_study/marks.json`; every mutation rewrites it
 * atomically. Per-book lists are bounded ([MAX_BOOKMARKS_PER_BOOK],
 * [MAX_HIGHLIGHTS_PER_BOOK]) and evict the oldest entry when full.
 *
 * Book ids are sanitized (trim, collapse whitespace, remove control
 * characters, cap 128 chars) and so are labels, highlight text and notes.
 */
object ReaderMarksStore {

    const val FORMAT = "huabi-reader-marks"
    const val VERSION = 1
    const val FILE_NAME = "marks.json"

    const val MAX_BOOKMARKS_PER_BOOK = 500
    const val MAX_HIGHLIGHTS_PER_BOOK = 2_000
    const val MAX_BOOK_ID_LENGTH = 128
    const val MAX_LABEL_LENGTH = 200
    const val MAX_TEXT_LENGTH = 4_000
    const val MAX_NOTE_LENGTH = 4_000
    const val MAX_COLOR_LENGTH = 24
    const val DEFAULT_HIGHLIGHT_COLOR = "yellow"

    private val books = ConcurrentHashMap<String, MarksBook>()

    fun fileFor(ctx: Context): File = StudyIo.file(ctx, FILE_NAME)

    private fun book(ctx: Context): MarksBook {
        val file = fileFor(ctx)
        val key = file.absolutePath
        books[key]?.let { return it }
        synchronized(books) {
            books[key]?.let { return it }
            val loaded = MarksBook()
            val text = StudyIo.readText(file)
            if (text != null) runCatching { loaded.importJson(text, replace = true) }
            books[key] = loaded
            return loaded
        }
    }

    private fun persist(ctx: Context, book: MarksBook) {
        StudyIo.writeTextAtomic(fileFor(ctx), book.toJson(exportedAt = System.currentTimeMillis()))
    }

    /**
     * Adds a bookmark and returns it, or null when [bookId] is blank.
     * [page] is clamped to 0 or above; a negative [offset] becomes null.
     */
    fun addBookmark(
        ctx: Context,
        bookId: String,
        page: Int,
        label: String,
        offset: Int? = null,
        createdAt: Long = System.currentTimeMillis(),
    ): Bookmark? {
        val b = book(ctx)
        synchronized(b) {
            val added = b.addBookmark(bookId, page, label, offset, createdAt) ?: return null
            persist(ctx, b)
            return added
        }
    }

    fun removeBookmark(ctx: Context, bookId: String, bookmarkId: String): Boolean {
        val b = book(ctx)
        synchronized(b) {
            val removed = b.removeBookmark(bookId, bookmarkId)
            if (removed) persist(ctx, b)
            return removed
        }
    }

    /** Bookmarks of [bookId] ordered by page, then offset, then creation time. */
    fun listBookmarks(ctx: Context, bookId: String): List<Bookmark> {
        val b = book(ctx)
        synchronized(b) { return b.listBookmarks(bookId) }
    }

    /**
     * Adds a highlight and returns it, or null when [bookId] or [text] is
     * blank, [start] is negative or [end] is not greater than [start].
     */
    fun addHighlight(
        ctx: Context,
        bookId: String,
        page: Int,
        start: Int,
        end: Int,
        text: String,
        note: String = "",
        color: String = DEFAULT_HIGHLIGHT_COLOR,
        createdAt: Long = System.currentTimeMillis(),
    ): Highlight? {
        val b = book(ctx)
        synchronized(b) {
            val added = b.addHighlight(bookId, page, start, end, text, note, color, createdAt) ?: return null
            persist(ctx, b)
            return added
        }
    }

    fun removeHighlight(ctx: Context, bookId: String, highlightId: String): Boolean {
        val b = book(ctx)
        synchronized(b) {
            val removed = b.removeHighlight(bookId, highlightId)
            if (removed) persist(ctx, b)
            return removed
        }
    }

    /** Replaces the note on an existing highlight. Returns false when the highlight is not found. */
    fun updateHighlightNote(ctx: Context, bookId: String, highlightId: String, note: String): Boolean {
        val b = book(ctx)
        synchronized(b) {
            val updated = b.updateHighlightNote(bookId, highlightId, note)
            if (updated) persist(ctx, b)
            return updated
        }
    }

    /** Highlights of [bookId] ordered by page, start, end, then creation time. */
    fun listHighlights(ctx: Context, bookId: String): List<Highlight> {
        val b = book(ctx)
        synchronized(b) { return b.listHighlights(bookId) }
    }

    fun highlightsOnPage(ctx: Context, bookId: String, page: Int): List<Highlight> {
        val b = book(ctx)
        synchronized(b) { return b.listHighlights(bookId).filter { it.page == page.coerceAtLeast(0) } }
    }

    fun bookmarkCount(ctx: Context, bookId: String): Int {
        val b = book(ctx)
        synchronized(b) { return b.bookmarkCount(bookId) }
    }

    fun highlightCount(ctx: Context, bookId: String): Int {
        val b = book(ctx)
        synchronized(b) { return b.highlightCount(bookId) }
    }

    /** JSON export of one book or, when [bookId] is null, every book. */
    fun exportJson(
        ctx: Context,
        bookId: String? = null,
        exportedAt: Long = System.currentTimeMillis(),
    ): String {
        val b = book(ctx)
        synchronized(b) { return b.toJson(bookId = bookId, exportedAt = exportedAt) }
    }

    /**
     * Imports [json] produced by [exportJson]. Entries are merged by id: an
     * existing id is replaced only when the imported copy has a newer
     * createdAt. Returns how many entries were added or replaced.
     */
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
 * Pure in-memory marks book. Android-free so ordering, validation, bounds
 * and import/export rules can be tested directly.
 */
internal class MarksBook(
    maxBookmarksPerBook: Int = ReaderMarksStore.MAX_BOOKMARKS_PER_BOOK,
    maxHighlightsPerBook: Int = ReaderMarksStore.MAX_HIGHLIGHTS_PER_BOOK,
) {
    private val bookmarkCap = maxBookmarksPerBook.coerceAtLeast(1)
    private val highlightCap = maxHighlightsPerBook.coerceAtLeast(1)
    private val bookmarks: MutableMap<String, MutableList<Bookmark>> = LinkedHashMap()
    private val highlights: MutableMap<String, MutableList<Highlight>> = LinkedHashMap()

    private fun normalizeBookId(bookId: String): String =
        StudyIo.normalizeToken(bookId, ReaderMarksStore.MAX_BOOK_ID_LENGTH)

    private fun normalizeLabel(label: String): String =
        StudyIo.normalizeToken(label, ReaderMarksStore.MAX_LABEL_LENGTH)

    private fun normalizeText(text: String): String =
        StudyIo.normalizeToken(text, ReaderMarksStore.MAX_TEXT_LENGTH)

    private fun normalizeNote(note: String): String =
        StudyIo.normalizeToken(note, ReaderMarksStore.MAX_NOTE_LENGTH)

    private fun normalizeColor(color: String): String {
        val cleaned = StudyIo.normalizeToken(color, ReaderMarksStore.MAX_COLOR_LENGTH)
            .lowercase(Locale.ROOT)
            .filter { it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }
        return cleaned.ifEmpty { ReaderMarksStore.DEFAULT_HIGHLIGHT_COLOR }
    }

    fun addBookmark(
        rawBookId: String,
        page: Int,
        label: String,
        offset: Int?,
        createdAt: Long,
    ): Bookmark? {
        val bookId = normalizeBookId(rawBookId)
        if (bookId.isEmpty()) return null
        val list = bookmarks.getOrPut(bookId) { ArrayList() }
        val bookmark = Bookmark(
            id = "bm-" + UUID.randomUUID().toString(),
            bookId = bookId,
            page = page.coerceAtLeast(0),
            label = normalizeLabel(label),
            offset = offset?.takeIf { it >= 0 },
            createdAt = createdAt.coerceAtLeast(0L),
        )
        list.add(bookmark)
        trimBookmarks(list)
        return bookmark
    }

    fun removeBookmark(rawBookId: String, bookmarkId: String): Boolean {
        val bookId = normalizeBookId(rawBookId)
        val id = StudyIo.normalizeToken(bookmarkId, 64)
        if (bookId.isEmpty() || id.isEmpty()) return false
        val list = bookmarks[bookId] ?: return false
        val removed = list.removeAll { it.id == id }
        if (list.isEmpty()) bookmarks.remove(bookId)
        return removed
    }

    fun listBookmarks(rawBookId: String): List<Bookmark> {
        val bookId = normalizeBookId(rawBookId)
        val list = bookmarks[bookId] ?: return emptyList()
        return list.sortedWith(
            compareBy<Bookmark> { it.page }
                .thenBy { it.offset ?: Int.MAX_VALUE }
                .thenBy { it.createdAt }
                .thenBy { it.id }
        )
    }

    fun bookmarkCount(rawBookId: String): Int = bookmarks[normalizeBookId(rawBookId)]?.size ?: 0

    fun addHighlight(
        rawBookId: String,
        page: Int,
        start: Int,
        end: Int,
        text: String,
        note: String,
        color: String,
        createdAt: Long,
    ): Highlight? {
        val bookId = normalizeBookId(rawBookId)
        if (bookId.isEmpty()) return null
        if (start < 0 || end <= start) return null
        val normalizedText = normalizeText(text)
        if (normalizedText.isEmpty()) return null
        val list = highlights.getOrPut(bookId) { ArrayList() }
        val highlight = Highlight(
            id = "hl-" + UUID.randomUUID().toString(),
            bookId = bookId,
            page = page.coerceAtLeast(0),
            start = start,
            end = end,
            text = normalizedText,
            note = normalizeNote(note),
            color = normalizeColor(color),
            createdAt = createdAt.coerceAtLeast(0L),
        )
        list.add(highlight)
        trimHighlights(list)
        return highlight
    }

    fun removeHighlight(rawBookId: String, highlightId: String): Boolean {
        val bookId = normalizeBookId(rawBookId)
        val id = StudyIo.normalizeToken(highlightId, 64)
        if (bookId.isEmpty() || id.isEmpty()) return false
        val list = highlights[bookId] ?: return false
        val removed = list.removeAll { it.id == id }
        if (list.isEmpty()) highlights.remove(bookId)
        return removed
    }

    fun updateHighlightNote(rawBookId: String, highlightId: String, note: String): Boolean {
        val bookId = normalizeBookId(rawBookId)
        val id = StudyIo.normalizeToken(highlightId, 64)
        if (bookId.isEmpty() || id.isEmpty()) return false
        val list = highlights[bookId] ?: return false
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return false
        list[index] = list[index].copy(note = normalizeNote(note))
        return true
    }

    fun listHighlights(rawBookId: String): List<Highlight> {
        val bookId = normalizeBookId(rawBookId)
        val list = highlights[bookId] ?: return emptyList()
        return list.sortedWith(
            compareBy<Highlight> { it.page }
                .thenBy { it.start }
                .thenBy { it.end }
                .thenBy { it.createdAt }
                .thenBy { it.id }
        )
    }

    fun highlightCount(rawBookId: String): Int = highlights[normalizeBookId(rawBookId)]?.size ?: 0

    fun toJson(bookId: String? = null, exportedAt: Long = 0L): String {
        val root = JSONObject()
        root.put("format", ReaderMarksStore.FORMAT)
        root.put("version", ReaderMarksStore.VERSION)
        root.put("exportedAt", exportedAt)
        val booksObj = JSONObject()
        val ids: List<String> = if (bookId == null) {
            val all = LinkedHashSet<String>()
            all.addAll(bookmarks.keys)
            all.addAll(highlights.keys)
            all.toList()
        } else {
            listOfNotNull(normalizeBookId(bookId).takeIf { it.isNotEmpty() })
        }
        for (id in ids) {
            val bms = listBookmarks(id)
            val hls = listHighlights(id)
            if (bms.isEmpty() && hls.isEmpty()) continue
            val bookObj = JSONObject()
            val bmArr = JSONArray()
            for (bm in bms) {
                val o = JSONObject()
                o.put("id", bm.id)
                o.put("page", bm.page)
                o.put("label", bm.label)
                if (bm.offset != null) o.put("offset", bm.offset)
                o.put("createdAt", bm.createdAt)
                bmArr.put(o)
            }
            bookObj.put("bookmarks", bmArr)
            val hlArr = JSONArray()
            for (hl in hls) {
                val o = JSONObject()
                o.put("id", hl.id)
                o.put("page", hl.page)
                o.put("start", hl.start)
                o.put("end", hl.end)
                o.put("text", hl.text)
                o.put("note", hl.note)
                o.put("color", hl.color)
                o.put("createdAt", hl.createdAt)
                hlArr.put(o)
            }
            bookObj.put("highlights", hlArr)
            booksObj.put(id, bookObj)
        }
        root.put("books", booksObj)
        return root.toString()
    }

    fun importJson(text: String, replace: Boolean = false): Int {
        val root = StudyIo.parseObject(text) ?: return 0
        val booksObj = root.optJSONObject("books") ?: return 0
        if (replace) {
            bookmarks.clear()
            highlights.clear()
        }
        var applied = 0
        val bookKeys = booksObj.keys()
        while (bookKeys.hasNext()) {
            val rawBookId = bookKeys.next()
            val bookId = normalizeBookId(rawBookId)
            if (bookId.isEmpty()) continue
            val bookObj = booksObj.optJSONObject(rawBookId) ?: continue
            val bmArr = bookObj.optJSONArray("bookmarks")
            if (bmArr != null) {
                for (i in 0 until bmArr.length()) {
                    val o = bmArr.optJSONObject(i) ?: continue
                    val id = StudyIo.normalizeToken(o.optString("id", ""), 64)
                        .ifEmpty { "bm-" + UUID.randomUUID().toString() }
                    val offset = if (o.has("offset") && !o.isNull("offset")) {
                        o.optInt("offset", -1).takeIf { it >= 0 }
                    } else {
                        null
                    }
                    val bm = Bookmark(
                        id = id,
                        bookId = bookId,
                        page = o.optInt("page", 0).coerceAtLeast(0),
                        label = normalizeLabel(o.optString("label", "")),
                        offset = offset,
                        createdAt = o.optLong("createdAt", 0L).coerceAtLeast(0L),
                    )
                    if (ingestBookmark(bookId, bm)) applied++
                }
            }
            val hlArr = bookObj.optJSONArray("highlights")
            if (hlArr != null) {
                for (i in 0 until hlArr.length()) {
                    val o = hlArr.optJSONObject(i) ?: continue
                    val start = o.optInt("start", -1)
                    val end = o.optInt("end", -1)
                    if (start < 0 || end <= start) continue
                    val parsedText = normalizeText(o.optString("text", ""))
                    if (parsedText.isEmpty()) continue
                    val id = StudyIo.normalizeToken(o.optString("id", ""), 64)
                        .ifEmpty { "hl-" + UUID.randomUUID().toString() }
                    val hl = Highlight(
                        id = id,
                        bookId = bookId,
                        page = o.optInt("page", 0).coerceAtLeast(0),
                        start = start,
                        end = end,
                        text = parsedText,
                        note = normalizeNote(o.optString("note", "")),
                        color = normalizeColor(o.optString("color", ReaderMarksStore.DEFAULT_HIGHLIGHT_COLOR)),
                        createdAt = o.optLong("createdAt", 0L).coerceAtLeast(0L),
                    )
                    if (ingestHighlight(bookId, hl)) applied++
                }
            }
        }
        return applied
    }

    private fun ingestBookmark(bookId: String, incoming: Bookmark): Boolean {
        val list = bookmarks.getOrPut(bookId) { ArrayList() }
        val index = list.indexOfFirst { it.id == incoming.id }
        if (index >= 0) {
            if (incoming.createdAt <= list[index].createdAt) return false
            list[index] = incoming
            return true
        }
        list.add(incoming)
        trimBookmarks(list)
        return true
    }

    private fun ingestHighlight(bookId: String, incoming: Highlight): Boolean {
        val list = highlights.getOrPut(bookId) { ArrayList() }
        val index = list.indexOfFirst { it.id == incoming.id }
        if (index >= 0) {
            if (incoming.createdAt <= list[index].createdAt) return false
            list[index] = incoming
            return true
        }
        list.add(incoming)
        trimHighlights(list)
        return true
    }

    private fun trimBookmarks(list: MutableList<Bookmark>) {
        while (list.size > bookmarkCap) {
            val victim = list.minWithOrNull(compareBy<Bookmark> { it.createdAt }.thenBy { it.id }) ?: break
            list.remove(victim)
        }
    }

    private fun trimHighlights(list: MutableList<Highlight>) {
        while (list.size > highlightCap) {
            val victim = list.minWithOrNull(compareBy<Highlight> { it.createdAt }.thenBy { it.id }) ?: break
            list.remove(victim)
        }
    }
}
