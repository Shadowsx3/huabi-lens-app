package com.huabi.lens.reader.library

import com.huabi.lens.reader.BookFormat
import com.huabi.lens.reader.BookMeta

/** Reading status derived from progress fields. */
enum class ReadingStatus { ANY, NOT_STARTED, READING, FINISHED }

sealed class FolderFilter {
    object All : FolderFilter()
    object Unfiled : FolderFilter()
    data class Folder(val folderId: String) : FolderFilter()
}

enum class LibrarySort { RECENT, TITLE, AUTHOR, PROGRESS }

/** Complete library search/filter/sort state. Immutable and testable off Compose. */
data class LibraryFilter(
    val query: String = "",
    val format: BookFormat? = null,
    val status: ReadingStatus = ReadingStatus.ANY,
    val folder: FolderFilter = FolderFilter.All,
    val tag: String? = null,
    val sort: LibrarySort = LibrarySort.RECENT,
) {
    val hasQuery: Boolean get() = query.isNotBlank()

    /** Number of active filters, excluding the free-text query and sort order. */
    val activeFilterCount: Int
        get() = (if (format != null) 1 else 0) +
            (if (status != ReadingStatus.ANY) 1 else 0) +
            (if (folder != FolderFilter.All) 1 else 0) +
            (if (tag != null) 1 else 0)

    val hasActiveFilters: Boolean get() = activeFilterCount > 0 || hasQuery

    val isDefault: Boolean get() = !hasActiveFilters && sort == LibrarySort.RECENT

    val hasAnyControlChanged: Boolean get() = !isDefault

    /** Resets search, filters and sort back to the default view. */
    fun cleared(): LibraryFilter = LibraryFilter()
}

/** A book joined with its user-managed metadata; all UI and search uses [title]. */
data class LibraryEntry(
    val book: BookMeta,
    val title: String,
    val originalTitle: String = book.title,
    val folderId: String? = null,
    val folderName: String? = null,
    val tags: List<String> = emptyList(),
) {
    val id: String get() = book.id
    val isRenamed: Boolean get() = title != book.title
    val author: String get() = book.author?.trim().orEmpty()
    val started: Boolean get() = book.lastReadAt > 0L || book.lastPage > 0
    val finished: Boolean get() = started && book.pageCount > 0 && book.lastPage >= book.pageCount - 1

    val status: ReadingStatus
        get() = when {
            !started -> ReadingStatus.NOT_STARTED
            finished -> ReadingStatus.FINISHED
            else -> ReadingStatus.READING
        }

    /** 1-based progress fraction matching ReaderNav.progressFraction. */
    val progressFraction: Float
        get() {
            if (!started || book.pageCount <= 0) return 0f
            val page = book.lastPage.coerceIn(0, book.pageCount - 1)
            return ((page + 1).toFloat() / book.pageCount.toFloat()).coerceIn(0f, 1f)
        }

    /** 1-based progress percent matching ReaderNav.progressPercent. */
    val progressPercent: Int
        get() {
            if (!started || book.pageCount <= 0) return 0
            val page = book.lastPage.coerceIn(0, book.pageCount - 1)
            return (((page + 1) * 100) / book.pageCount).coerceIn(0, 100)
        }

    /** Lowercased, accent-folded haystack for title/author/tags/source search. */
    val searchText: String by lazy(LazyThreadSafetyMode.NONE) {
        buildString {
            append(LibraryCatalog.foldForSearch(title))
            append('\n')
            if (originalTitle != title) {
                append(LibraryCatalog.foldForSearch(originalTitle))
                append('\n')
            }
            for (part in listOfNotNull(book.author, book.source, book.sourcePath)) {
                append(LibraryCatalog.foldForSearch(part))
                append('\n')
            }
            for (tag in tags) {
                append(LibraryCatalog.foldForSearch(tag))
                append('\n')
            }
        }
    }
}

data class FolderCounts(
    val total: Int,
    val unfiled: Int,
    val byFolder: Map<String, Int>,
)

data class TagCount(val tag: String, val count: Int)

/** Pure catalog projection: joins, searches, filters, sorts and counts entries. */
object LibraryCatalog {

    fun entries(books: List<BookMeta>, management: LibraryManagement): List<LibraryEntry> {
        val folderNames = management.folders.associate { it.id to it.name }
        return books.map { book ->
            val record = management.books[book.id]
            val customTitle = record?.customTitle?.takeIf { it.isNotBlank() }
            val folderId = record?.folderId?.takeIf { it in folderNames }
            LibraryEntry(
                book = book,
                title = customTitle ?: book.title,
                originalTitle = book.title,
                folderId = folderId,
                folderName = folderId?.let { folderNames[it] },
                tags = record?.tags.orEmpty(),
            )
        }
    }

    /** Clears folder/tag selections that no longer exist after a delete or edit. */
    fun sanitizeFilter(
        filter: LibraryFilter,
        entries: List<LibraryEntry>,
        management: LibraryManagement,
    ): LibraryFilter {
        val folder = when (val selected = filter.folder) {
            is FolderFilter.Folder ->
                if (management.folders.any { it.id == selected.folderId }) selected else FolderFilter.All
            else -> selected
        }
        val tag = filter.tag?.let { wanted ->
            val folded = foldForSearch(wanted)
            entries.asSequence()
                .flatMap { it.tags.asSequence() }
                .firstOrNull { foldForSearch(it) == folded }
        }
        if (folder == filter.folder && tag == filter.tag) return filter
        return filter.copy(folder = folder, tag = tag)
    }

    fun matches(entry: LibraryEntry, filter: LibraryFilter): Boolean {
        if (filter.format != null && entry.book.format != filter.format) return false
        if (filter.status != ReadingStatus.ANY && entry.status != filter.status) return false
        when (val folder = filter.folder) {
            FolderFilter.All -> Unit
            FolderFilter.Unfiled -> if (entry.folderId != null) return false
            is FolderFilter.Folder -> if (entry.folderId != folder.folderId) return false
        }
        val wantedTag = filter.tag?.let { LibraryMetadataRules.normalizeTag(it) }
        if (filter.tag != null) {
            if (wantedTag == null) return false
            val foldedTag = foldForSearch(wantedTag)
            if (entry.tags.none { foldForSearch(it) == foldedTag }) return false
        }
        val tokens = searchTokens(filter.query)
        if (tokens.isNotEmpty()) {
            val haystack = entry.searchText
            for (token in tokens) if (!haystack.contains(token)) return false
        }
        return true
    }

    fun apply(entries: List<LibraryEntry>, filter: LibraryFilter): List<LibraryEntry> =
        sort(entries.filter { matches(it, filter) }, filter.sort)

    /** Started books that match the current search/filters; bounded for the recent strip. */
    fun continueReading(
        entries: List<LibraryEntry>,
        filter: LibraryFilter,
        limit: Int = 12,
    ): List<LibraryEntry> {
        if (limit <= 0) return emptyList()
        val matching = entries.filter { it.started && matches(it, filter) }
        return sort(matching, filter.sort).take(limit)
    }

    fun sort(entries: List<LibraryEntry>, sort: LibrarySort): List<LibraryEntry> = when (sort) {
        LibrarySort.RECENT -> entries.sortedWith(
            compareByDescending<LibraryEntry> { it.book.lastReadAt }
                .thenByDescending { it.book.addedAt }
                .thenBy { it.id },
        )
        LibrarySort.TITLE -> entries.sortedWith(
            compareBy<LibraryEntry> { foldForSearch(it.title) }
                .thenBy { it.id },
        )
        LibrarySort.AUTHOR -> entries.sortedWith(
            compareBy<LibraryEntry> {
                val author = it.author
                if (author.isEmpty()) "\uFFFF" else foldForSearch(author)
            }
                .thenBy { foldForSearch(it.title) }
                .thenBy { it.id },
        )
        LibrarySort.PROGRESS -> entries.sortedWith(
            compareByDescending<LibraryEntry> { it.progressPercent }
                .thenByDescending { it.book.lastReadAt }
                .thenByDescending { it.book.addedAt }
                .thenBy { it.id },
        )
    }

    fun folderCounts(entries: List<LibraryEntry>): FolderCounts {
        val byFolder = HashMap<String, Int>()
        var unfiled = 0
        for (entry in entries) {
            val folderId = entry.folderId
            if (folderId == null) {
                unfiled++
            } else {
                byFolder[folderId] = (byFolder[folderId] ?: 0) + 1
            }
        }
        return FolderCounts(total = entries.size, unfiled = unfiled, byFolder = byFolder)
    }

    /** All tags in use, most used first then alphabetically, preserving stored spelling. */
    fun tagCounts(entries: List<LibraryEntry>): List<TagCount> {
        val counts = HashMap<String, Int>()
        val display = HashMap<String, String>()
        for (entry in entries) {
            for (tag in entry.tags) {
                val key = foldForSearch(tag)
                if (key.isEmpty()) continue
                counts[key] = (counts[key] ?: 0) + 1
                if (!display.containsKey(key)) display[key] = tag
            }
        }
        return counts.entries
            .map { TagCount(tag = display.getValue(it.key), count = it.value) }
            .sortedWith(compareByDescending<TagCount> { it.count }.thenBy { foldForSearch(it.tag) })
    }

    fun allTags(entries: List<LibraryEntry>): List<String> = tagCounts(entries).map { it.tag }

    /** Existing tags matching [query], excluding tags already on the target book. */
    fun tagSuggestions(
        entries: List<LibraryEntry>,
        query: String,
        exclude: Collection<String> = emptyList(),
        limit: Int = 8,
    ): List<String> {
        if (limit <= 0) return emptyList()
        val excluded = exclude.mapTo(HashSet()) { foldForSearch(it) }
        val wanted = foldForSearch(query.trim())
        val out = ArrayList<String>()
        for (item in tagCounts(entries)) {
            val key = foldForSearch(item.tag)
            if (key in excluded) continue
            if (wanted.isNotEmpty() && !key.contains(wanted)) continue
            out.add(item.tag)
            if (out.size >= limit) break
        }
        return out
    }

    private fun searchTokens(query: String): List<String> {
        if (query.isBlank()) return emptyList()
        return query.trim().split(WHITESPACE).mapNotNull { raw ->
            val token = foldForSearch(raw)
            if (token.isEmpty()) null else token
        }
    }

    private val WHITESPACE = Regex("\\s+")

    /** Lowercase and fold common Latin accents so "japones" matches "japonés". */
    internal fun foldForSearch(text: String): String {
        val lower = text.lowercase()
        val sb = StringBuilder(lower.length)
        for (ch in lower) {
            when (ch) {
                'á', 'à', 'ä', 'â', 'ã', 'å' -> sb.append('a')
                'é', 'è', 'ë', 'ê' -> sb.append('e')
                'í', 'ì', 'ï', 'î' -> sb.append('i')
                'ó', 'ò', 'ö', 'ô', 'õ' -> sb.append('o')
                'ú', 'ù', 'ü', 'û' -> sb.append('u')
                'ñ' -> sb.append('n')
                'ç' -> sb.append('c')
                'ý', 'ÿ' -> sb.append('y')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}
