package com.huabi.lens.reader.library

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * User-managed library metadata, stored separately from the engine's
 * `reader_library.json` so renaming, folders and tags never touch or migrate
 * the book metadata schema.
 *
 * - [folders]: user-created folders in display order.
 * - [books]: per-book overrides keyed by [com.huabi.lens.reader.BookMeta.id].
 */
data class LibraryFolder(
    val id: String,
    val name: String,
    val order: Int = 0,
)

data class BookManagement(
    val customTitle: String? = null,
    val folderId: String? = null,
    val tags: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = customTitle == null && folderId == null && tags.isEmpty()
}

data class LibraryManagement(
    val folders: List<LibraryFolder> = emptyList(),
    val books: Map<String, BookManagement> = emptyMap(),
)

/** Validation, limits and normalization shared by the codec and operations. */
object LibraryMetadataRules {
    const val MAX_TITLE_LENGTH = 120
    const val MAX_FOLDER_NAME_LENGTH = 40
    const val MAX_TAG_LENGTH = 24
    const val MAX_TAGS_PER_BOOK = 24
    const val MAX_FOLDERS = 100

    private val ID_PATTERN = Regex("[A-Za-z0-9_-]{1,64}")
    private val WHITESPACE = Regex("\\s+")

    fun isValidId(id: String): Boolean = ID_PATTERN.matches(id)

    /** Collapses whitespace runs and trims, without truncating. */
    fun cleanText(raw: String): String = WHITESPACE.replace(raw, " ").trim()

    fun normalizeTitle(raw: String): String = cleanText(raw).take(MAX_TITLE_LENGTH)

    fun folderNameForStorage(raw: String): String =
        cleanText(raw).take(MAX_FOLDER_NAME_LENGTH)

    /** Returns null for blank tags; strips a leading '#', collapses spaces and caps length. */
    fun normalizeTag(raw: String): String? {
        var cleaned = cleanText(raw)
        while (cleaned.startsWith("#")) cleaned = cleaned.substring(1).trim()
        if (cleaned.isEmpty()) return null
        cleaned = cleanText(cleaned)
        if (cleaned.isEmpty()) return null
        return cleaned.take(MAX_TAG_LENGTH)
    }

    /** Normalized, case-insensitively de-duplicated, capped tag list preserving first spelling. */
    fun normalizeTags(raw: Iterable<String>): List<String> {
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        for (item in raw) {
            val tag = normalizeTag(item) ?: continue
            val key = tag.lowercase()
            if (!seen.add(key)) continue
            out.add(tag)
            if (out.size >= MAX_TAGS_PER_BOOK) break
        }
        return out
    }

    fun newFolderId(): String =
        "f" + UUID.randomUUID().toString().replace("-", "").take(16)
}

/** Defensive JSON codec for [LibraryManagement]. Never throws on input. */
object LibraryMetaCodec {
    const val VERSION = 1

    fun encode(management: LibraryManagement): String {
        val folders = sanitizedFolders(management.folders)
        val folderIds = folders.mapTo(HashSet()) { it.id }

        val root = JSONObject()
        root.put("version", VERSION)

        val folderArray = JSONArray()
        for (folder in folders) {
            folderArray.put(
                JSONObject()
                    .put("id", folder.id)
                    .put("name", folder.name)
                    .put("order", folder.order),
            )
        }
        root.put("folders", folderArray)

        val booksObject = JSONObject()
        for (bookId in management.books.keys.filter { LibraryMetadataRules.isValidId(it) }.sorted()) {
            val record = management.books[bookId] ?: continue
            val title = record.customTitle?.let { LibraryMetadataRules.normalizeTitle(it) }?.takeIf { it.isNotEmpty() }
            val folderId = record.folderId?.takeIf { it in folderIds }
            val tags = LibraryMetadataRules.normalizeTags(record.tags)
            if (title == null && folderId == null && tags.isEmpty()) continue
            val o = JSONObject()
            if (title != null) o.put("customTitle", title)
            if (folderId != null) o.put("folderId", folderId)
            if (tags.isNotEmpty()) {
                val tagArray = JSONArray()
                for (tag in tags) tagArray.put(tag)
                o.put("tags", tagArray)
            }
            booksObject.put(bookId, o)
        }
        root.put("books", booksObject)
        return root.toString(2)
    }

    fun decode(json: String?): LibraryManagement {
        if (json.isNullOrBlank()) return LibraryManagement()
        return try {
            val root = JSONObject(json)
            val folders = decodeFolders(root.optJSONArray("folders"))
            val folderIds = folders.mapTo(HashSet()) { it.id }
            val books = decodeBooks(root.optJSONObject("books"), folderIds)
            LibraryManagement(folders = folders, books = books)
        } catch (e: Exception) {
            LibraryManagement()
        }
    }

    private fun sanitizedFolders(raw: List<LibraryFolder>): List<LibraryFolder> {
        val out = ArrayList<LibraryFolder>()
        val seenIds = HashSet<String>()
        val seenNames = HashSet<String>()
        for (folder in raw) {
            if (out.size >= LibraryMetadataRules.MAX_FOLDERS) break
            if (!LibraryMetadataRules.isValidId(folder.id)) continue
            val name = LibraryMetadataRules.folderNameForStorage(folder.name)
            if (name.isEmpty()) continue
            val nameKey = name.lowercase()
            if (!seenIds.add(folder.id)) continue
            if (!seenNames.add(nameKey)) continue
            out.add(LibraryFolder(id = folder.id, name = name, order = folder.order))
        }
        return out.sortedWith(compareBy<LibraryFolder> { it.order }.thenBy { it.name.lowercase() }.thenBy { it.id })
    }

    private fun decodeFolders(array: JSONArray?): List<LibraryFolder> {
        if (array == null) return emptyList()
        val out = ArrayList<LibraryFolder>()
        val seenIds = HashSet<String>()
        val seenNames = HashSet<String>()
        for (i in 0 until array.length()) {
            if (out.size >= LibraryMetadataRules.MAX_FOLDERS) break
            val o = array.optJSONObject(i) ?: continue
            val id = o.stringOrNull("id") ?: continue
            if (!LibraryMetadataRules.isValidId(id) || !seenIds.add(id)) continue
            val rawName = o.stringOrNull("name") ?: continue
            val name = LibraryMetadataRules.folderNameForStorage(rawName)
            if (name.isEmpty() || !seenNames.add(name.lowercase())) continue
            val order = o.optInt("order", out.size)
            out.add(LibraryFolder(id = id, name = name, order = order))
        }
        return out.sortedWith(compareBy<LibraryFolder> { it.order }.thenBy { it.name.lowercase() }.thenBy { it.id })
    }

    private fun decodeBooks(obj: JSONObject?, folderIds: Set<String>): Map<String, BookManagement> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, BookManagement>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val bookId = keys.next()
            if (!LibraryMetadataRules.isValidId(bookId)) continue
            val o = obj.optJSONObject(bookId) ?: continue
            val title = o.stringOrNull("customTitle")
                ?.let { LibraryMetadataRules.normalizeTitle(it) }
                ?.takeIf { it.isNotEmpty() }
            val folderId = o.stringOrNull("folderId")
                ?.takeIf { LibraryMetadataRules.isValidId(it) && it in folderIds }
            val tags = o.optJSONArray("tags")?.let { array ->
                val raw = ArrayList<String>(array.length())
                for (i in 0 until array.length()) {
                    val value = array.opt(i) as? String ?: continue
                    raw.add(value)
                }
                LibraryMetadataRules.normalizeTags(raw)
            }.orEmpty()
            if (title == null && folderId == null && tags.isEmpty()) continue
            out[bookId] = BookManagement(customTitle = title, folderId = folderId, tags = tags)
        }
        return out
    }

    private fun JSONObject.stringOrNull(key: String): String? {
        val value = opt(key) ?: return null
        if (value === JSONObject.NULL) return null
        return value as? String
    }
}

enum class FolderOpError {
    EMPTY_NAME,
    NAME_TOO_LONG,
    DUPLICATE_NAME,
    NOT_FOUND,
    LIMIT,
}

data class FolderOpResult(
    val management: LibraryManagement,
    val folder: LibraryFolder? = null,
    val error: FolderOpError? = null,
) {
    val ok: Boolean get() = error == null
}

/**
 * Pure, testable mutations over [LibraryManagement]. Every operation returns a
 * new immutable value and leaves the input untouched. Book ids are validated;
 * records that become empty are dropped.
 */
object LibraryMetadataOps {

    fun renameBook(
        management: LibraryManagement,
        bookId: String,
        newTitle: String,
        originalTitle: String,
    ): LibraryManagement {
        if (!LibraryMetadataRules.isValidId(bookId)) return management
        val cleaned = LibraryMetadataRules.normalizeTitle(newTitle)
        val original = LibraryMetadataRules.normalizeTitle(originalTitle)
        val custom = if (cleaned.isEmpty() || cleaned == original) null else cleaned
        return withRecord(management, bookId) { it.copy(customTitle = custom) }
    }

    /** Folder id null or unknown files the book under Unfiled. */
    fun setFolder(management: LibraryManagement, bookId: String, folderId: String?): LibraryManagement {
        if (!LibraryMetadataRules.isValidId(bookId)) return management
        val target = folderId?.takeIf { id -> management.folders.any { it.id == id } }
        return withRecord(management, bookId) { it.copy(folderId = target) }
    }

    fun addTag(management: LibraryManagement, bookId: String, rawTag: String): LibraryManagement {
        if (!LibraryMetadataRules.isValidId(bookId)) return management
        val tag = LibraryMetadataRules.normalizeTag(rawTag) ?: return management
        val current = management.books[bookId]?.tags.orEmpty()
        if (current.any { it.equals(tag, ignoreCase = true) }) return management
        if (current.size >= LibraryMetadataRules.MAX_TAGS_PER_BOOK) return management
        return withRecord(management, bookId) { it.copy(tags = current + tag) }
    }

    fun removeTag(management: LibraryManagement, bookId: String, rawTag: String): LibraryManagement {
        if (!LibraryMetadataRules.isValidId(bookId)) return management
        val current = management.books[bookId]?.tags.orEmpty()
        if (current.isEmpty()) return management
        val normalized = LibraryMetadataRules.normalizeTag(rawTag) ?: rawTag.trim()
        val updated = current.filterNot { it.equals(normalized, ignoreCase = true) }
        if (updated.size == current.size) return management
        return withRecord(management, bookId) { it.copy(tags = updated) }
    }

    fun setTags(management: LibraryManagement, bookId: String, rawTags: Iterable<String>): LibraryManagement {
        if (!LibraryMetadataRules.isValidId(bookId)) return management
        val tags = LibraryMetadataRules.normalizeTags(rawTags)
        return withRecord(management, bookId) { it.copy(tags = tags) }
    }

    fun toggleTag(management: LibraryManagement, bookId: String, rawTag: String): LibraryManagement {
        val tag = LibraryMetadataRules.normalizeTag(rawTag) ?: return management
        val current = management.books[bookId]?.tags.orEmpty()
        return if (current.any { it.equals(tag, ignoreCase = true) }) {
            removeTag(management, bookId, tag)
        } else {
            addTag(management, bookId, tag)
        }
    }

    fun createFolder(
        management: LibraryManagement,
        rawName: String,
        id: String = LibraryMetadataRules.newFolderId(),
    ): FolderOpResult {
        val cleaned = LibraryMetadataRules.cleanText(rawName)
        if (cleaned.isEmpty()) return FolderOpResult(management, error = FolderOpError.EMPTY_NAME)
        if (cleaned.length > LibraryMetadataRules.MAX_FOLDER_NAME_LENGTH) {
            return FolderOpResult(management, error = FolderOpError.NAME_TOO_LONG)
        }
        if (management.folders.size >= LibraryMetadataRules.MAX_FOLDERS) {
            return FolderOpResult(management, error = FolderOpError.LIMIT)
        }
        if (management.folders.any { it.name.equals(cleaned, ignoreCase = true) }) {
            return FolderOpResult(management, error = FolderOpError.DUPLICATE_NAME)
        }
        var candidate = id.takeIf { LibraryMetadataRules.isValidId(it) } ?: LibraryMetadataRules.newFolderId()
        while (management.folders.any { it.id == candidate }) candidate = LibraryMetadataRules.newFolderId()
        val order = (management.folders.maxOfOrNull { it.order } ?: -1) + 1
        val folder = LibraryFolder(id = candidate, name = cleaned, order = order)
        val folders = (management.folders + folder).sortedWith(
            compareBy<LibraryFolder> { it.order }.thenBy { it.name.lowercase() }.thenBy { it.id },
        )
        return FolderOpResult(management.copy(folders = folders), folder = folder)
    }

    fun renameFolder(management: LibraryManagement, folderId: String, rawName: String): FolderOpResult {
        val index = management.folders.indexOfFirst { it.id == folderId }
        if (index < 0) return FolderOpResult(management, error = FolderOpError.NOT_FOUND)
        val cleaned = LibraryMetadataRules.cleanText(rawName)
        if (cleaned.isEmpty()) return FolderOpResult(management, error = FolderOpError.EMPTY_NAME)
        if (cleaned.length > LibraryMetadataRules.MAX_FOLDER_NAME_LENGTH) {
            return FolderOpResult(management, error = FolderOpError.NAME_TOO_LONG)
        }
        if (management.folders.any { it.id != folderId && it.name.equals(cleaned, ignoreCase = true) }) {
            return FolderOpResult(management, error = FolderOpError.DUPLICATE_NAME)
        }
        val current = management.folders[index]
        if (current.name == cleaned) return FolderOpResult(management, folder = current)
        val updated = current.copy(name = cleaned)
        val folders = management.folders.toMutableList().also { it[index] = updated }
        return FolderOpResult(management.copy(folders = folders), folder = updated)
    }

    /** Deletes the folder definition only; books in it stay in the library and become unfiled. */
    fun deleteFolder(management: LibraryManagement, folderId: String): FolderOpResult {
        val folder = management.folders.firstOrNull { it.id == folderId }
            ?: return FolderOpResult(management, error = FolderOpError.NOT_FOUND)
        val folders = management.folders.filterNot { it.id == folderId }
        val updatedBooks = LinkedHashMap<String, BookManagement>()
        for ((bookId, record) in management.books) {
            val next = if (record.folderId == folderId) record.copy(folderId = null) else record
            if (!next.isEmpty) updatedBooks[bookId] = next
        }
        return FolderOpResult(
            management.copy(folders = folders, books = updatedBooks),
            folder = folder,
        )
    }

    fun removeBook(management: LibraryManagement, bookId: String): LibraryManagement {
        if (!management.books.containsKey(bookId)) return management
        return management.copy(books = management.books - bookId)
    }

    /** Drops metadata for books that no longer exist in the engine library. */
    fun pruneMissing(management: LibraryManagement, existingBookIds: Set<String>): LibraryManagement {
        val kept = LinkedHashMap<String, BookManagement>()
        for ((bookId, record) in management.books) {
            if (bookId in existingBookIds) kept[bookId] = record
        }
        if (kept.size == management.books.size) return management
        return management.copy(books = kept)
    }

    private fun withRecord(
        management: LibraryManagement,
        bookId: String,
        transform: (BookManagement) -> BookManagement,
    ): LibraryManagement {
        val current = management.books[bookId] ?: BookManagement()
        val next = transform(current)
        if (next == current) return management
        val books = LinkedHashMap(management.books)
        if (next.isEmpty) books.remove(bookId) else books[bookId] = next
        return management.copy(books = books)
    }
}
