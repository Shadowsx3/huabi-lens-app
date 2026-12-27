package com.huabi.lens.reader

import android.content.Context
import com.huabi.lens.reader.library.BookManagement
import com.huabi.lens.reader.library.FolderOpError
import com.huabi.lens.reader.library.LibraryFolder
import com.huabi.lens.reader.library.LibraryManagement
import com.huabi.lens.reader.library.LibraryMetaCodec
import com.huabi.lens.reader.library.LibraryMetaStore
import com.huabi.lens.reader.library.LibraryMetadataOps
import com.huabi.lens.reader.library.LibraryMetadataRules
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Management metadata tests: defensive JSON codec, title overrides, folder
 * lifecycle with unfiling, tag normalization, persistence across store
 * reloads and cleanup when books are removed from [ReaderLibrary].
 */
@RunWith(RobolectricTestRunner::class)
class ReaderLibraryManagementTest {

    private lateinit var ctx: Context
    private lateinit var workDir: File
    private lateinit var metaFile: File

    @Before
    fun setUp() {
        ctx = ReaderTestFixtures.ctx
        workDir = File(ctx.cacheDir, "reader-mgmt-test-" + System.nanoTime()).apply { mkdirs() }
        ReaderTestFixtures.reset(ctx)
        cleanMetaFiles()
    }

    @After
    fun tearDown() {
        ReaderTestFixtures.reset(ctx)
        cleanMetaFiles()
        workDir.deleteRecursively()
    }

    private fun cleanMetaFiles() {
        val storeFile = LibraryMetaStore.file(ctx)
        val tmp = File(storeFile.absolutePath + ".tmp")
        if (storeFile.isDirectory) storeFile.deleteRecursively() else storeFile.delete()
        if (tmp.isDirectory) tmp.deleteRecursively() else tmp.delete()
    }

    private fun textFile(name: String, body: String): File = File(workDir, name).apply { writeText(body) }

    private fun importText(name: String, body: String): BookMeta = runBlocking {
        ReaderLibrary.importFile(ctx, textFile(name, "$name $body")).getOrThrow()
    }

    // ------------------------------------------------------------ pure codec

    @Test
    fun codecRoundTripsSanitizesAndSurvivesCorruptJson() {
        assertTrue(LibraryMetaCodec.decode(null).folders.isEmpty())
        assertTrue(LibraryMetaCodec.decode("").books.isEmpty())
        assertTrue(LibraryMetaCodec.decode("{broken").books.isEmpty())
        assertTrue(LibraryMetaCodec.decode("[]").books.isEmpty())
        assertTrue(LibraryMetaCodec.decode("{\"folders\":\"no\",\"books\":[1,2]}").books.isEmpty())

        val input = LibraryManagement(
            folders = listOf(
                LibraryFolder("f_second", "Novelas", order = 2),
                LibraryFolder("f_first", "  Manga   Books ", order = 1),
            ),
            books = mapOf(
                "book1" to BookManagement(
                    customTitle = "  Line\nBreak   Title ",
                    folderId = "f_first",
                    tags = listOf(" #Manga ", "manga", "", "arte"),
                ),
            ),
        )
        val encoded = LibraryMetaCodec.encode(input)
        val decoded = LibraryMetaCodec.decode(encoded)
        assertEquals(listOf("f_first", "f_second"), decoded.folders.map { it.id })
        assertEquals("Manga Books", decoded.folders[0].name)
        assertEquals("Line Break Title", decoded.books.getValue("book1").customTitle)
        assertEquals("f_first", decoded.books.getValue("book1").folderId)
        assertEquals(listOf("Manga", "arte"), decoded.books.getValue("book1").tags)
        assertEquals(encoded, LibraryMetaCodec.encode(decoded))

        val raw = JSONObject()
            .put("version", 99)
            .put(
                "folders",
                JSONArray()
                    .put(JSONObject().put("id", "f_ok").put("name", "  Manga   Books ").put("order", 1))
                    .put(JSONObject().put("id", "../bad").put("name", "Bad").put("order", 0))
                    .put(JSONObject().put("id", "f_blank").put("name", "   ").put("order", 2))
                    .put(JSONObject().put("id", "f_ok").put("name", "Dup Id").put("order", 3))
                    .put(JSONObject().put("id", "f_dupname").put("name", "manga books").put("order", 4))
                    .put("not-an-object")
                    .put(JSONObject().put("id", "f_b").put("name", "Novels").put("order", 0)),
            )
            .put(
                "books",
                JSONObject()
                    .put("../bad", JSONObject().put("customTitle", "Bad"))
                    .put(
                        "book1",
                        JSONObject()
                            .put("customTitle", "  My   Title  ")
                            .put("folderId", "f_missing")
                            .put(
                                "tags",
                                JSONArray().put(" Manga ").put("#manga").put(42).put("").put("arte"),
                            )
                            .put("extra", "ignored"),
                    )
                    .put("book2", JSONObject().put("folderId", "f_ok").put("tags", "not-array"))
                    .put("book3", JSONObject().put("customTitle", "   ").put("unknown", true)),
            )
        val cleaned = LibraryMetaCodec.decode(raw.toString())
        assertEquals(listOf("f_b", "f_ok"), cleaned.folders.map { it.id })
        assertEquals("Manga Books", cleaned.folders.first { it.id == "f_ok" }.name)
        val b1 = cleaned.books.getValue("book1")
        assertEquals("My Title", b1.customTitle)
        assertNull(b1.folderId)
        assertEquals(listOf("Manga", "arte"), b1.tags)
        val b2 = cleaned.books.getValue("book2")
        assertEquals("f_ok", b2.folderId)
        assertTrue(b2.tags.isEmpty())
        assertFalse(cleaned.books.containsKey("book3"))
        assertFalse(cleaned.books.containsKey("../bad"))
    }

    // -------------------------------------------------------- pure operations

    @Test
    fun renameBookStoresOverrideAndResetsToOriginal() {
        val base = LibraryManagement(
            folders = listOf(LibraryFolder("f1", "Manga", 0)),
            books = mapOf("b1" to BookManagement("Old", "f1", listOf("t"))),
        )
        val renamed = LibraryMetadataOps.renameBook(base, "b1", "  New   Title ", "Original")
        assertEquals("New Title", renamed.books.getValue("b1").customTitle)
        assertEquals("f1", renamed.books.getValue("b1").folderId)
        assertEquals(listOf("t"), renamed.books.getValue("b1").tags)

        val truncated = LibraryMetadataOps.renameBook(base, "b1", "x".repeat(200), "Original")
        assertEquals(
            LibraryMetadataRules.MAX_TITLE_LENGTH,
            truncated.books.getValue("b1").customTitle!!.length,
        )

        val toOriginal = LibraryMetadataOps.renameBook(base, "b1", " Original ", "Original")
        assertNull(toOriginal.books.getValue("b1").customTitle)
        assertEquals("f1", toOriginal.books.getValue("b1").folderId)
        assertEquals(listOf("t"), toOriginal.books.getValue("b1").tags)

        val blank = LibraryMetadataOps.renameBook(base, "b1", "   ", "Original")
        assertNull(blank.books.getValue("b1").customTitle)

        val titleOnly = LibraryMetadataOps.renameBook(LibraryManagement(), "b9", "X", "Y")
        assertEquals("X", titleOnly.books.getValue("b9").customTitle)
        assertTrue(LibraryMetadataOps.renameBook(titleOnly, "b9", "Y", "Y").books.isEmpty())

        assertEquals(base, LibraryMetadataOps.renameBook(base, "../bad", "X", "Y"))

        val pruned = LibraryMetadataOps.pruneMissing(
            LibraryManagement(
                books = mapOf(
                    "a" to BookManagement("A"),
                    "b" to BookManagement("B"),
                ),
            ),
            setOf("b"),
        )
        assertEquals(setOf("b"), pruned.books.keys)
    }

    @Test
    fun foldersCreateRenameDeleteAndUnfileBooks() {
        val created = LibraryMetadataOps.createFolder(LibraryManagement(), "  Manga  ", id = "f_manga")
        assertTrue(created.ok)
        assertEquals("f_manga", created.folder?.id)
        assertEquals("Manga", created.folder?.name)
        assertEquals(0, created.folder?.order)
        val m1 = created.management

        val duplicate = LibraryMetadataOps.createFolder(m1, " manga ", id = "f_other")
        assertEquals(FolderOpError.DUPLICATE_NAME, duplicate.error)
        assertNull(duplicate.folder)
        assertEquals(m1, duplicate.management)
        assertEquals(FolderOpError.EMPTY_NAME, LibraryMetadataOps.createFolder(m1, "   ").error)
        assertEquals(
            FolderOpError.NAME_TOO_LONG,
            LibraryMetadataOps.createFolder(m1, "x".repeat(LibraryMetadataRules.MAX_FOLDER_NAME_LENGTH + 1)).error,
        )

        // A colliding caller-supplied id is replaced with a fresh unique id.
        val second = LibraryMetadataOps.createFolder(m1, "Novelas", id = "f_manga")
        assertTrue(second.ok)
        assertTrue(second.folder!!.id != "f_manga")
        assertEquals(2, second.management.folders.size)
        assertEquals(1, second.management.folders.first { it.name == "Novelas" }.order)
        val m2 = second.management

        val renamed = LibraryMetadataOps.renameFolder(m2, "f_manga", "Comics")
        assertTrue(renamed.ok)
        assertEquals("Comics", renamed.management.folders.first { it.id == "f_manga" }.name)
        assertEquals(
            FolderOpError.DUPLICATE_NAME,
            LibraryMetadataOps.renameFolder(renamed.management, "f_manga", " novelas ").error,
        )
        assertEquals(
            FolderOpError.EMPTY_NAME,
            LibraryMetadataOps.renameFolder(renamed.management, "f_manga", "  ").error,
        )
        assertEquals(
            FolderOpError.NOT_FOUND,
            LibraryMetadataOps.renameFolder(renamed.management, "missing", "X").error,
        )
        assertEquals(
            FolderOpError.NOT_FOUND,
            LibraryMetadataOps.deleteFolder(renamed.management, "missing").error,
        )

        var m3 = LibraryMetadataOps.setFolder(renamed.management, "b1", "f_manga")
        m3 = LibraryMetadataOps.addTag(m3, "b1", "manga")
        m3 = LibraryMetadataOps.setFolder(m3, "b2", "f_manga")
        val deleted = LibraryMetadataOps.deleteFolder(m3, "f_manga")
        assertTrue(deleted.ok)
        assertNull(deleted.management.books.getValue("b1").folderId)
        assertEquals(listOf("manga"), deleted.management.books.getValue("b1").tags)
        // b2 only had a folder assignment, so its now-empty record is dropped.
        assertFalse(deleted.management.books.containsKey("b2"))
        assertEquals(1, deleted.management.folders.size)
        assertFalse(deleted.management.folders.any { it.id == "f_manga" })

        val unknownFolder = LibraryMetadataOps.setFolder(m3, "b1", "does-not-exist")
        assertNull(unknownFolder.books.getValue("b1").folderId)
        assertEquals(listOf("manga"), unknownFolder.books.getValue("b1").tags)
        val explicitNull = LibraryMetadataOps.setFolder(m3, "b1", null)
        assertNull(explicitNull.books.getValue("b1").folderId)

        var many = LibraryManagement()
        for (i in 0 until LibraryMetadataRules.MAX_FOLDERS) {
            val result = LibraryMetadataOps.createFolder(many, "Folder $i")
            assertTrue(result.ok)
            many = result.management
        }
        assertEquals(LibraryMetadataRules.MAX_FOLDERS, many.folders.size)
        assertEquals(FolderOpError.LIMIT, LibraryMetadataOps.createFolder(many, "Too many").error)
    }

    @Test
    fun tagsAddRemoveToggleSetAndLimits() {
        var m = LibraryMetadataOps.addTag(LibraryManagement(), "b1", "  #Manga  ")
        assertEquals(listOf("Manga"), m.books.getValue("b1").tags)
        assertEquals(m, LibraryMetadataOps.addTag(m, "b1", "manga"))
        assertEquals(m, LibraryMetadataOps.addTag(m, "b1", "   "))
        assertEquals(m, LibraryMetadataOps.addTag(m, "b1", "#"))
        m = LibraryMetadataOps.addTag(m, "b1", "anime")
        m = LibraryMetadataOps.addTag(m, "b1", "#art")
        assertEquals(listOf("Manga", "anime", "art"), m.books.getValue("b1").tags)

        m = LibraryMetadataOps.removeTag(m, "b1", "ANIME")
        assertEquals(listOf("Manga", "art"), m.books.getValue("b1").tags)
        m = LibraryMetadataOps.toggleTag(m, "b1", "art")
        assertEquals(listOf("Manga"), m.books.getValue("b1").tags)
        m = LibraryMetadataOps.toggleTag(m, "b1", "art")
        assertEquals(listOf("Manga", "art"), m.books.getValue("b1").tags)
        m = LibraryMetadataOps.removeTag(m, "b1", "missing")
        assertEquals(listOf("Manga", "art"), m.books.getValue("b1").tags)
        m = LibraryMetadataOps.removeTag(m, "b1", "art")
        m = LibraryMetadataOps.removeTag(m, "b1", "Manga")
        assertTrue(m.books.isEmpty())

        val manyTags = (0 until 30).map { " t$it " } + listOf("T1", "")
        val set = LibraryMetadataOps.setTags(LibraryManagement(), "b2", manyTags)
        val stored = set.books.getValue("b2").tags
        assertEquals(LibraryMetadataRules.MAX_TAGS_PER_BOOK, stored.size)
        assertEquals(listOf("t0", "t1"), stored.take(2))
        assertEquals(set, LibraryMetadataOps.addTag(set, "b2", "extra"))

        assertEquals(LibraryManagement(), LibraryMetadataOps.addTag(LibraryManagement(), "../x", "a"))
        val longTag = LibraryMetadataOps.addTag(LibraryManagement(), "b3", "y".repeat(60))
        assertEquals(
            LibraryMetadataRules.MAX_TAG_LENGTH,
            longTag.books.getValue("b3").tags.single().length,
        )
    }

    // ---------------------------------------------------- persistence/store

    @Test
    fun storePersistsRenameFoldersTagsAndCleansOnRemove() = runBlocking {
        val a = importText("alpha.txt", "Alpha body text")
        val b = importText("beta.txt", "Beta body text")
        val c = importText("gamma.txt", "Gamma body text")

        val created = LibraryMetaStore.update(ctx) { current ->
            LibraryMetadataOps.createFolder(current, "Manga", id = "f_manga").management
        }.getOrThrow()
        assertEquals(1, created.folders.size)

        val snapshot = LibraryMetaStore.update(ctx) { current ->
            var next = LibraryMetadataOps.setFolder(current, a.id, "f_manga")
            next = LibraryMetadataOps.addTag(next, a.id, "manga")
            next = LibraryMetadataOps.addTag(next, a.id, "favorito")
            next = LibraryMetadataOps.renameBook(next, a.id, "Alpha Edición", a.title)
            next = LibraryMetadataOps.setFolder(next, b.id, "f_manga")
            next = LibraryMetadataOps.addTag(next, b.id, "manga")
            next = LibraryMetadataOps.renameBook(next, c.id, "Gamma Custom", c.title)
            next
        }.getOrThrow()

        assertEquals("Alpha Edición", snapshot.books.getValue(a.id).customTitle)
        assertEquals(listOf("manga", "favorito"), snapshot.books.getValue(a.id).tags)

        // Engine library JSON keeps the original metadata title.
        assertEquals("alpha", ReaderLibrary.list(ctx).first { it.id == a.id }.title)

        // Fresh load simulates a restart; everything comes back from disk.
        val reloaded = LibraryMetaStore.loadBlocking(ctx)
        assertEquals(snapshot, reloaded)
        assertEquals("Manga", reloaded.folders.single().name)

        val file = LibraryMetaStore.file(ctx)
        assertTrue(file.isFile)
        assertFalse(File(file.absolutePath + ".tmp").exists())
        val root = JSONObject(file.readText(Charsets.UTF_8))
        assertEquals("Manga", root.getJSONArray("folders").getJSONObject(0).getString("name"))
        assertTrue(root.getJSONObject("books").has(a.id))
        assertEquals("Alpha Edición", root.getJSONObject("books").getJSONObject(a.id).getString("customTitle"))

        // Removing a book cleans only its own metadata; folder and other records stay.
        assertTrue(ReaderLibrary.remove(ctx, a.id))
        val afterA = LibraryMetaStore.load(ctx)
        assertFalse(afterA.books.containsKey(a.id))
        assertEquals(1, afterA.folders.size)
        assertEquals("Gamma Custom", afterA.books.getValue(c.id).customTitle)
        assertEquals("f_manga", afterA.books.getValue(b.id).folderId)
        assertEquals(listOf("manga"), afterA.books.getValue(b.id).tags)

        assertTrue(ReaderLibrary.remove(ctx, b.id))
        assertTrue(ReaderLibrary.remove(ctx, c.id))
        val afterAll = LibraryMetaStore.load(ctx)
        assertTrue(afterAll.books.isEmpty())
        assertEquals(1, afterAll.folders.size)

        val beforeUnknown = file.readText(Charsets.UTF_8)
        assertFalse(ReaderLibrary.remove(ctx, "no-such-book"))
        assertFalse(ReaderLibrary.remove(ctx, "../" + a.id))
        assertEquals(beforeUnknown, file.readText(Charsets.UTF_8))
    }

    @Test
    fun cleanupBookOnlyRemovesTheTargetAndRejectsUnsafeIds() = runBlocking {
        val a = importText("alpha.txt", "Alpha body text")
        val b = importText("beta.txt", "Beta body text")
        LibraryMetaStore.replace(
            ctx,
            LibraryManagement(
                folders = listOf(LibraryFolder("f1", "Shelf", 0)),
                books = mapOf(
                    a.id to BookManagement("Renamed", "f1", listOf("t")),
                    b.id to BookManagement(tags = listOf("u")),
                ),
            ),
        ).getOrThrow()

        assertFalse(LibraryMetaStore.cleanupBook(ctx, "../bad"))
        assertFalse(LibraryMetaStore.cleanupBook(ctx, "unknown"))
        assertTrue(LibraryMetaStore.load(ctx).books.containsKey(a.id))

        assertTrue(LibraryMetaStore.cleanupBook(ctx, a.id))
        val after = LibraryMetaStore.load(ctx)
        assertFalse(after.books.containsKey(a.id))
        assertEquals(listOf("u"), after.books.getValue(b.id).tags)
        assertEquals(1, after.folders.size)
        assertFalse(LibraryMetaStore.cleanupBook(ctx, a.id))

        LibraryMetaStore.file(ctx).delete()
        assertFalse(LibraryMetaStore.cleanupBook(ctx, b.id))
        assertTrue(LibraryMetaStore.load(ctx).books.isEmpty())
    }

    @Test
    fun corruptOrUnwritableMetaFileIsHandledDefensively() = runBlocking {
        val a = importText("alpha.txt", "Alpha body text")
        val file = LibraryMetaStore.file(ctx)

        assertTrue(LibraryMetaStore.load(ctx).folders.isEmpty())

        file.writeText("{not valid json", Charsets.UTF_8)
        assertTrue(LibraryMetaStore.load(ctx).books.isEmpty())
        assertTrue(LibraryMetaStore.load(ctx).folders.isEmpty())
        assertEquals(listOf(a.id), ReaderLibrary.list(ctx).map { it.id })

        val recovered = LibraryMetaStore.update(ctx) { current ->
            LibraryMetadataOps.createFolder(current, "Recovered", id = "f_ok").management
        }
        assertTrue(recovered.isSuccess)
        assertEquals("Recovered", LibraryMetaStore.load(ctx).folders.single().name)
        assertEquals(1, JSONObject(file.readText(Charsets.UTF_8)).getJSONArray("folders").length())

        file.writeText(
            "{\"version\":1,\"folders\":\"oops\",\"books\":{\"${a.id}\":{\"tags\":\"manga\",\"folderId\":12}}}",
            Charsets.UTF_8,
        )
        val wrongTypes = LibraryMetaStore.load(ctx)
        assertTrue(wrongTypes.folders.isEmpty())
        assertTrue(wrongTypes.books.isEmpty())

        val beforeFailure = file.readText(Charsets.UTF_8)
        val failed = LibraryMetaStore.update(ctx) { throw IllegalStateException("boom") }
        assertTrue(failed.isFailure)
        assertEquals(beforeFailure, file.readText(Charsets.UTF_8))
        assertFalse(File(file.absolutePath + ".tmp").exists())

        // A directory at the metadata path makes writes fail without throwing or corrupting the library.
        file.delete()
        assertTrue(file.mkdirs())
        assertTrue(LibraryMetaStore.load(ctx).folders.isEmpty())
        val unwritable = LibraryMetaStore.replace(
            ctx,
            LibraryManagement(folders = listOf(LibraryFolder("f1", "Shelf", 0))),
        )
        assertTrue(unwritable.isFailure)
        file.deleteRecursively()
        assertEquals(listOf(a.id), ReaderLibrary.list(ctx).map { it.id })
    }
}
