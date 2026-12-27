package com.huabi.lens.reader

import com.huabi.lens.reader.library.BookManagement
import com.huabi.lens.reader.library.FolderFilter
import com.huabi.lens.reader.library.LibraryCatalog
import com.huabi.lens.reader.library.LibraryFilter
import com.huabi.lens.reader.library.LibraryFolder
import com.huabi.lens.reader.library.LibraryManagement
import com.huabi.lens.reader.library.LibrarySort
import com.huabi.lens.reader.library.LibraryMetadataOps
import com.huabi.lens.reader.library.ReadingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for the catalog projection: effective titles, search across
 * title/author/tags/source, format/status/folder/tag filters, sorting and
 * Continue reading behavior.
 */
class ReaderLibraryCatalogTest {

    private val folderManga = LibraryFolder(id = "f_manga", name = "Manga", order = 0)
    private val folderNovels = LibraryFolder(id = "f_novels", name = "Novelas", order = 1)

    private val management = LibraryManagement(
        folders = listOf(folderManga, folderNovels),
        books = mapOf(
            "b1" to BookManagement(
                customTitle = "Estación del Puerto",
                folderId = "f_manga",
                tags = listOf("manga", "favorito"),
            ),
            "b2" to BookManagement(folderId = "f_novels", tags = listOf("novela")),
            "b3" to BookManagement(tags = listOf("manga")),
            "b4" to BookManagement(folderId = "f_manga"),
            "b5" to BookManagement(folderId = "f_novels", tags = listOf("arte")),
        ),
    )

    private val books = listOf(
        BookMeta(
            id = "b1",
            title = "Harbor Lights",
            author = "Sato",
            format = BookFormat.EPUB,
            sourcePath = "/data/b1/source.epub",
            pageCount = 10,
            addedAt = 100,
            lastReadAt = 400,
            lastPage = 2,
            source = "harbor_lights.epub",
        ),
        BookMeta(
            id = "b2",
            title = "Mountain Diary",
            author = "Gomez",
            format = BookFormat.PDF,
            sourcePath = "/data/b2/source.pdf",
            pageCount = 10,
            addedAt = 200,
            lastReadAt = 300,
            lastPage = 9,
            source = "mountain.pdf",
        ),
        BookMeta(
            id = "b3",
            title = "Café Stories",
            author = "Tanaka",
            format = BookFormat.TEXT,
            sourcePath = "/data/b3/source.txt",
            pageCount = 5,
            addedAt = 300,
            source = "cafe stories.txt",
        ),
        BookMeta(
            id = "b4",
            title = "Quiet Garden",
            author = null,
            format = BookFormat.ARCHIVE,
            sourcePath = "/data/b4/source.cbz",
            pageCount = 20,
            addedAt = 400,
            source = "garden.cbz",
        ),
        BookMeta(
            id = "b5",
            title = "Zeta Sketchbook",
            author = "Abel",
            format = BookFormat.IMAGES,
            sourcePath = "/data/b5/folder",
            pageCount = 20,
            addedAt = 500,
            lastReadAt = 450,
            lastPage = 1,
            source = "sketch folder",
        ),
    )

    private fun entries() = LibraryCatalog.entries(books, management)

    private fun ids(filter: LibraryFilter): List<String> =
        LibraryCatalog.apply(entries(), filter).map { it.id }

    @Test
    fun entriesJoinEffectiveTitleFolderAndTags() {
        val byId = entries().associateBy { it.id }
        val first = byId.getValue("b1")
        assertEquals("Estación del Puerto", first.title)
        assertEquals("Harbor Lights", first.originalTitle)
        assertTrue(first.isRenamed)
        assertEquals("f_manga", first.folderId)
        assertEquals("Manga", first.folderName)
        assertEquals(listOf("manga", "favorito"), first.tags)
        assertEquals(ReadingStatus.READING, first.status)
        assertEquals(30, first.progressPercent)
        assertEquals(0.3f, first.progressFraction, 0.0001f)

        val second = byId.getValue("b2")
        assertFalse(second.isRenamed)
        assertEquals("Novelas", second.folderName)
        assertEquals(ReadingStatus.FINISHED, second.status)
        assertEquals(100, second.progressPercent)

        val third = byId.getValue("b3")
        assertEquals(ReadingStatus.NOT_STARTED, third.status)
        assertEquals(0, third.progressPercent)
        assertNull(third.folderId)
        assertNull(third.folderName)

        assertEquals(ReadingStatus.NOT_STARTED, byId.getValue("b4").status)
        assertEquals(0, byId.getValue("b4").progressPercent)
        assertEquals(10, byId.getValue("b5").progressPercent)
    }

    @Test
    fun danglingFolderAssignmentsAreIgnored() {
        val broken = LibraryManagement(
            folders = emptyList(),
            books = mapOf("b1" to BookManagement(folderId = "missing", tags = listOf("x"))),
        )
        val entry = LibraryCatalog.entries(books, broken).first { it.id == "b1" }
        assertNull(entry.folderId)
        assertNull(entry.folderName)
        assertEquals(listOf("x"), entry.tags)
    }

    @Test
    fun searchMatchesEditedTitleOriginalAuthorTagsAndSource() {
        assertEquals(listOf("b1"), ids(LibraryFilter(query = "estacion")))
        assertEquals(listOf("b1"), ids(LibraryFilter(query = "PUERTO")))
        // Original metadata title stays searchable after a rename.
        assertEquals(listOf("b1"), ids(LibraryFilter(query = "harbor")))
        assertEquals(listOf("b1"), ids(LibraryFilter(query = "sato")))
        assertEquals(listOf("b3"), ids(LibraryFilter(query = "café")))
        assertEquals(listOf("b3"), ids(LibraryFilter(query = "cafe")))
        assertEquals(listOf("b2"), ids(LibraryFilter(query = "mountain.pdf")))
        assertEquals(listOf("b3"), ids(LibraryFilter(query = "cafe stories.txt")))
        assertEquals(listOf("b5"), ids(LibraryFilter(query = "sketch folder")))
        assertEquals(listOf("b2"), ids(LibraryFilter(query = "novela")))
        // Multi-word queries require every token somewhere across the fields.
        assertEquals(listOf("b1"), ids(LibraryFilter(query = "puerto sato")))
        assertEquals(emptyList<String>(), ids(LibraryFilter(query = "puerto gomez")))
        assertEquals(emptyList<String>(), ids(LibraryFilter(query = "no-such-book")))
        assertEquals(5, ids(LibraryFilter(query = "   ")).size)
    }

    @Test
    fun formatStatusFolderAndTagFiltersWork() {
        assertEquals(listOf("b1"), ids(LibraryFilter(format = BookFormat.EPUB)))
        assertEquals(listOf("b2"), ids(LibraryFilter(format = BookFormat.PDF)))
        assertEquals(listOf("b3"), ids(LibraryFilter(format = BookFormat.TEXT)))
        assertEquals(listOf("b4"), ids(LibraryFilter(format = BookFormat.ARCHIVE)))
        assertEquals(listOf("b5"), ids(LibraryFilter(format = BookFormat.IMAGES)))

        assertEquals(listOf("b5", "b1"), ids(LibraryFilter(status = ReadingStatus.READING)))
        assertEquals(listOf("b2"), ids(LibraryFilter(status = ReadingStatus.FINISHED)))
        assertEquals(listOf("b4", "b3"), ids(LibraryFilter(status = ReadingStatus.NOT_STARTED)))
        assertEquals(5, ids(LibraryFilter(status = ReadingStatus.ANY)).size)

        assertEquals(5, ids(LibraryFilter(folder = FolderFilter.All)).size)
        assertEquals(listOf("b3"), ids(LibraryFilter(folder = FolderFilter.Unfiled)))
        assertEquals(listOf("b1", "b4"), ids(LibraryFilter(folder = FolderFilter.Folder("f_manga"))))
        assertEquals(listOf("b5", "b2"), ids(LibraryFilter(folder = FolderFilter.Folder("f_novels"))))
        assertEquals(emptyList<String>(), ids(LibraryFilter(folder = FolderFilter.Folder("f_missing"))))

        assertEquals(listOf("b1", "b3"), ids(LibraryFilter(tag = "manga")))
        assertEquals(listOf("b1", "b3"), ids(LibraryFilter(tag = "MANGA")))
        assertEquals(listOf("b1", "b3"), ids(LibraryFilter(tag = "#manga")))
        assertEquals(listOf("b2"), ids(LibraryFilter(tag = "novela")))
        assertEquals(emptyList<String>(), ids(LibraryFilter(tag = "unknown")))
    }

    @Test
    fun combinedFiltersAndQueryIntersect() {
        val combined = LibraryFilter(
            query = "estacion",
            format = BookFormat.EPUB,
            status = ReadingStatus.READING,
            folder = FolderFilter.Folder("f_manga"),
            tag = "manga",
        )
        assertEquals(listOf("b1"), ids(combined))
        assertTrue(combined.hasActiveFilters)
        assertEquals(4, combined.activeFilterCount)

        assertEquals(emptyList<String>(), ids(combined.copy(query = "mountain")))
        assertEquals(emptyList<String>(), ids(combined.copy(tag = "novela")))
        assertEquals(emptyList<String>(), ids(combined.copy(folder = FolderFilter.Folder("f_novels"))))
        assertEquals(emptyList<String>(), ids(LibraryFilter(status = ReadingStatus.FINISHED, format = BookFormat.TEXT)))
        // Unfiled + manga tag is b3 only.
        assertEquals(listOf("b3"), ids(LibraryFilter(folder = FolderFilter.Unfiled, tag = "manga")))
    }

    @Test
    fun sortOrdersCoverRecentTitleAuthorAndProgress() {
        assertEquals(
            listOf("b5", "b1", "b2", "b4", "b3"),
            ids(LibraryFilter(sort = LibrarySort.RECENT)),
        )
        // Title uses the edited title and folds accents: Cafe, Estacion, Mountain, Quiet, Zeta.
        assertEquals(
            listOf("b3", "b1", "b2", "b4", "b5"),
            ids(LibraryFilter(sort = LibrarySort.TITLE)),
        )
        // Authors ascending, missing author last.
        assertEquals(
            listOf("b5", "b2", "b1", "b3", "b4"),
            ids(LibraryFilter(sort = LibrarySort.AUTHOR)),
        )
        // Progress descending, then recent, then newest added.
        assertEquals(
            listOf("b2", "b1", "b5", "b4", "b3"),
            ids(LibraryFilter(sort = LibrarySort.PROGRESS)),
        )
        // Sorting composes with filters.
        assertEquals(
            listOf("b1", "b5"),
            ids(LibraryFilter(status = ReadingStatus.READING, sort = LibrarySort.PROGRESS)),
        )
        assertEquals(
            listOf("b5", "b1"),
            ids(LibraryFilter(status = ReadingStatus.READING, sort = LibrarySort.AUTHOR)),
        )
        assertEquals(
            listOf("b1", "b4"),
            ids(LibraryFilter(folder = FolderFilter.Folder("f_manga"), sort = LibrarySort.TITLE)),
        )
        assertEquals(
            listOf("b2", "b5"),
            ids(LibraryFilter(folder = FolderFilter.Folder("f_novels"), sort = LibrarySort.TITLE)),
        )
    }

    @Test
    fun continueReadingUsesFiltersEditedTitleAndSorting() {
        assertEquals(
            listOf("b5", "b1", "b2"),
            LibraryCatalog.continueReading(entries(), LibraryFilter()).map { it.id },
        )
        assertEquals(
            listOf("b1"),
            LibraryCatalog.continueReading(entries(), LibraryFilter(query = "estacion")).map { it.id },
        )
        assertEquals(
            listOf("b2"),
            LibraryCatalog.continueReading(entries(), LibraryFilter(format = BookFormat.PDF)).map { it.id },
        )
        assertEquals(
            emptyList<String>(),
            LibraryCatalog.continueReading(entries(), LibraryFilter(status = ReadingStatus.NOT_STARTED)).map { it.id },
        )
        assertEquals(
            listOf("b2"),
            LibraryCatalog.continueReading(entries(), LibraryFilter(status = ReadingStatus.FINISHED)).map { it.id },
        )
        assertEquals(
            listOf("b5", "b2"),
            LibraryCatalog.continueReading(entries(), LibraryFilter(folder = FolderFilter.Folder("f_novels"))).map { it.id },
        )
        assertEquals(
            listOf("b1", "b2", "b5"),
            LibraryCatalog.continueReading(entries(), LibraryFilter(sort = LibrarySort.TITLE)).map { it.id },
        )
        assertEquals(
            listOf("b5", "b2", "b1"),
            LibraryCatalog.continueReading(entries(), LibraryFilter(sort = LibrarySort.AUTHOR)).map { it.id },
        )
        assertEquals(
            listOf("b5"),
            LibraryCatalog.continueReading(entries(), LibraryFilter(), limit = 1).map { it.id },
        )
        assertEquals(
            emptyList<String>(),
            LibraryCatalog.continueReading(entries(), LibraryFilter(), limit = 0).map { it.id },
        )
        assertEquals(
            listOf("b1"),
            LibraryCatalog.continueReading(entries(), LibraryFilter(tag = "favorito")).map { it.id },
        )
    }

    @Test
    fun folderAndTagCountsAndSuggestions() {
        val counts = LibraryCatalog.folderCounts(entries())
        assertEquals(5, counts.total)
        assertEquals(1, counts.unfiled)
        assertEquals(mapOf("f_manga" to 2, "f_novels" to 2), counts.byFolder)

        val tags = LibraryCatalog.tagCounts(entries())
        assertEquals(listOf("manga", "arte", "favorito", "novela"), tags.map { it.tag })
        assertEquals(listOf(2, 1, 1, 1), tags.map { it.count })
        assertEquals(listOf("manga", "arte", "favorito", "novela"), LibraryCatalog.allTags(entries()))

        assertEquals(
            listOf("arte", "favorito", "novela"),
            LibraryCatalog.tagSuggestions(entries(), query = "", exclude = listOf("manga")),
        )
        assertEquals(
            listOf("novela"),
            LibraryCatalog.tagSuggestions(entries(), query = "no", exclude = emptyList()),
        )
        assertEquals(
            emptyList<String>(),
            LibraryCatalog.tagSuggestions(entries(), query = "no", exclude = listOf("novela")),
        )
        assertEquals(
            listOf("arte"),
            LibraryCatalog.tagSuggestions(entries(), query = "", exclude = listOf("manga", "favorito", "novela"), limit = 1),
        )
    }

    @Test
    fun sanitizeFilterDropsMissingFolderTagAndCanonicalizesTagSpelling() {
        val all = entries()
        val missingFolder = LibraryFilter(folder = FolderFilter.Folder("gone"), tag = "MANGA")
        val sanitized = LibraryCatalog.sanitizeFilter(missingFolder, all, management)
        assertEquals(FolderFilter.All, sanitized.folder)
        assertEquals("manga", sanitized.tag)

        val missingTag = LibraryFilter(tag = "deleted-tag")
        assertNull(LibraryCatalog.sanitizeFilter(missingTag, all, management).tag)

        val valid = LibraryFilter(
            folder = FolderFilter.Folder("f_novels"),
            tag = "novela",
            sort = LibrarySort.TITLE,
        )
        assertEquals(valid, LibraryCatalog.sanitizeFilter(valid, all, management))
    }

    @Test
    fun filterHelpersTrackActiveControlsWithoutCountQueryOrSort() {
        val base = LibraryFilter()
        assertTrue(base.isDefault)
        assertFalse(base.hasAnyControlChanged)
        assertEquals(0, base.activeFilterCount)

        val queryOnly = LibraryFilter(query = "abc")
        assertTrue(queryOnly.hasQuery)
        assertTrue(queryOnly.hasActiveFilters)
        assertEquals(0, queryOnly.activeFilterCount)
        assertTrue(queryOnly.hasAnyControlChanged)

        val sortOnly = LibraryFilter(sort = LibrarySort.TITLE)
        assertFalse(sortOnly.hasActiveFilters)
        assertTrue(sortOnly.hasAnyControlChanged)

        assertEquals(base, queryOnly.copy(query = "").copy(sort = LibrarySort.TITLE).cleared())
    }

    @Test
    fun deletingFolderUnfilesBooksButKeepsThemInCatalog() {
        val withFolder = LibraryMetadataOps.setFolder(management, "b3", "f_manga")
        val result = LibraryMetadataOps.deleteFolder(withFolder, "f_manga")
        assertTrue(result.ok)
        val updated = result.management
        val byId = LibraryCatalog.entries(books, updated).associateBy { it.id }
        assertEquals(5, byId.size)
        for (id in listOf("b1", "b3", "b4")) {
            assertNull(byId.getValue(id).folderId)
            assertNull(byId.getValue(id).folderName)
        }
        assertEquals(listOf("manga"), byId.getValue("b3").tags)
        assertEquals("Estación del Puerto", byId.getValue("b1").title)
        assertEquals(
            listOf("b1", "b4", "b3"),
            LibraryCatalog.apply(
                LibraryCatalog.entries(books, updated),
                LibraryFilter(folder = FolderFilter.Unfiled),
            ).map { it.id },
        )
    }
}
