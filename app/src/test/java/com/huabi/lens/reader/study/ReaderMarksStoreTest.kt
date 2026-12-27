package com.huabi.lens.reader.study

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReaderMarksStoreTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        ReaderMarksStore.resetForTest(ctx)
    }

    @After
    fun tearDown() {
        ReaderMarksStore.resetForTest(ctx)
    }

    @Test
    fun bookmarksAreAddedListedPerBookAndOrderedByPageAndOffset() {
        val late = ReaderMarksStore.addBookmark(ctx, "book-a", 5, "Page five", createdAt = 100L)
        assertNotNull(late)
        assertTrue(late!!.id.startsWith("bm-"))
        assertEquals("book-a", late.bookId)
        assertEquals(5, late.page)
        assertEquals("Page five", late.label)
        assertNull(late.offset)
        assertEquals(100L, late.createdAt)

        ReaderMarksStore.addBookmark(ctx, "book-a", 2, "Page two end", createdAt = 110L)
        ReaderMarksStore.addBookmark(ctx, "book-a", 2, "Page two late", offset = 100, createdAt = 120L)
        ReaderMarksStore.addBookmark(ctx, "book-a", 2, "Page two early", offset = 10, createdAt = 130L)
        ReaderMarksStore.addBookmark(ctx, "book-b", 1, "Other book", createdAt = 140L)

        val marks = ReaderMarksStore.listBookmarks(ctx, "book-a")
        assertEquals(4, marks.size)
        assertEquals(listOf("Page two early", "Page two late", "Page two end", "Page five"), marks.map { it.label })
        assertEquals(listOf(10, 100, null, null), marks.map { it.offset })
        assertEquals(1, ReaderMarksStore.listBookmarks(ctx, "book-b").size)
        assertEquals("Other book", ReaderMarksStore.listBookmarks(ctx, "book-b").single().label)
        assertEquals(4, ReaderMarksStore.bookmarkCount(ctx, "book-a"))
        assertEquals(1, ReaderMarksStore.bookmarkCount(ctx, "book-b"))
        assertTrue(ReaderMarksStore.listBookmarks(ctx, "missing").isEmpty())
        assertTrue(ReaderMarksStore.fileFor(ctx).isFile)
    }

    @Test
    fun bookmarksRemoveOnlyTheRequestedId() {
        val first = ReaderMarksStore.addBookmark(ctx, "book-a", 1, "One", createdAt = 1L)!!
        val second = ReaderMarksStore.addBookmark(ctx, "book-a", 2, "Two", createdAt = 2L)!!

        assertFalse(ReaderMarksStore.removeBookmark(ctx, "book-a", "bm-unknown"))
        assertFalse(ReaderMarksStore.removeBookmark(ctx, "book-b", first.id))
        assertTrue(ReaderMarksStore.removeBookmark(ctx, "book-a", first.id))
        assertFalse(ReaderMarksStore.removeBookmark(ctx, "book-a", first.id))
        assertEquals(listOf(second.id), ReaderMarksStore.listBookmarks(ctx, "book-a").map { it.id })
        assertTrue(ReaderMarksStore.removeBookmark(ctx, "book-a", second.id))
        assertTrue(ReaderMarksStore.listBookmarks(ctx, "book-a").isEmpty())
        assertEquals(0, ReaderMarksStore.bookmarkCount(ctx, "book-a"))

        ReaderMarksStore.clearMemoryForTest()
        assertTrue(ReaderMarksStore.listBookmarks(ctx, "book-a").isEmpty())
    }

    @Test
    fun addBookmarkRejectsBlankBookAndSanitizesFields() {
        assertNull(ReaderMarksStore.addBookmark(ctx, "   ", 1, "Label", createdAt = 1L))
        val bm = ReaderMarksStore.addBookmark(
            ctx,
            "  my   book  ",
            page = -4,
            label = "  Chapter\tone  ",
            offset = -9,
            createdAt = -5L,
        )
        assertNotNull(bm)
        bm!!
        assertEquals("my book", bm.bookId)
        assertEquals(0, bm.page)
        assertEquals("Chapter one", bm.label)
        assertNull(bm.offset)
        assertEquals(0L, bm.createdAt)
        assertEquals(listOf(bm.id), ReaderMarksStore.listBookmarks(ctx, "my book").map { it.id })
        assertTrue(ReaderMarksStore.listBookmarks(ctx, "my   book").isNotEmpty())

        val longLabel = ReaderMarksStore.addBookmark(ctx, "book-a", 0, "x".repeat(500), createdAt = 2L)!!
        assertEquals(ReaderMarksStore.MAX_LABEL_LENGTH, longLabel.label.length)
    }

    @Test
    fun highlightsValidateRangesTextAndBookId() {
        assertNull(ReaderMarksStore.addHighlight(ctx, "  ", 0, 0, 2, "text", createdAt = 1L))
        assertNull(ReaderMarksStore.addHighlight(ctx, "book-a", 0, 5, 5, "text", createdAt = 1L))
        assertNull(ReaderMarksStore.addHighlight(ctx, "book-a", 0, 6, 2, "text", createdAt = 1L))
        assertNull(ReaderMarksStore.addHighlight(ctx, "book-a", 0, -1, 2, "text", createdAt = 1L))
        assertNull(ReaderMarksStore.addHighlight(ctx, "book-a", 0, 0, 2, "   ", createdAt = 1L))
        assertTrue(ReaderMarksStore.listHighlights(ctx, "book-a").isEmpty())

        val hl = ReaderMarksStore.addHighlight(
            ctx,
            "book-a",
            page = 3,
            start = 10,
            end = 14,
            text = " 食べ る ",
            note = "  note\twith   spaces ",
            color = "  YELLOW  ",
            createdAt = 50L,
        )
        assertNotNull(hl)
        hl!!
        assertTrue(hl.id.startsWith("hl-"))
        assertEquals("book-a", hl.bookId)
        assertEquals(3, hl.page)
        assertEquals(10, hl.start)
        assertEquals(14, hl.end)
        assertEquals("食べ る", hl.text)
        assertEquals("note with spaces", hl.note)
        assertEquals("yellow", hl.color)
        assertEquals(50L, hl.createdAt)
        assertEquals(1, ReaderMarksStore.highlightCount(ctx, "book-a"))
        assertEquals(0, ReaderMarksStore.highlightCount(ctx, "book-b"))

        val defaulted = ReaderMarksStore.addHighlight(ctx, "book-a", 1, 0, 2, "ab", color = "!!!", createdAt = 60L)!!
        assertEquals(ReaderMarksStore.DEFAULT_HIGHLIGHT_COLOR, defaulted.color)
        val longText = ReaderMarksStore.addHighlight(ctx, "book-a", 1, 0, 2, "あ".repeat(9_000), createdAt = 70L)!!
        assertEquals(ReaderMarksStore.MAX_TEXT_LENGTH, longText.text.length)
    }

    @Test
    fun highlightsListPerBookAndPageAndCanBeRemoved() {
        val h1 = ReaderMarksStore.addHighlight(ctx, "book-a", 2, 20, 25, "late", createdAt = 1L)!!
        val h2 = ReaderMarksStore.addHighlight(ctx, "book-a", 1, 5, 8, "first-page", createdAt = 2L)!!
        val h3 = ReaderMarksStore.addHighlight(ctx, "book-a", 2, 4, 9, "early", createdAt = 3L)!!
        val hOther = ReaderMarksStore.addHighlight(ctx, "book-b", 2, 0, 3, "other", createdAt = 4L)!!

        val all = ReaderMarksStore.listHighlights(ctx, "book-a")
        assertEquals(listOf(h2.id, h3.id, h1.id), all.map { it.id })
        val page2 = ReaderMarksStore.highlightsOnPage(ctx, "book-a", 2)
        assertEquals(listOf(h3.id, h1.id), page2.map { it.id })
        assertTrue(ReaderMarksStore.highlightsOnPage(ctx, "book-a", 9).isEmpty())
        assertEquals(listOf(hOther.id), ReaderMarksStore.listHighlights(ctx, "book-b").map { it.id })

        assertFalse(ReaderMarksStore.removeHighlight(ctx, "book-a", "hl-missing"))
        assertFalse(ReaderMarksStore.removeHighlight(ctx, "book-b", h1.id))
        assertTrue(ReaderMarksStore.removeHighlight(ctx, "book-a", h3.id))
        assertFalse(ReaderMarksStore.removeHighlight(ctx, "book-a", h3.id))
        assertEquals(listOf(h2.id, h1.id), ReaderMarksStore.listHighlights(ctx, "book-a").map { it.id })
        assertEquals(2, ReaderMarksStore.highlightCount(ctx, "book-a"))
    }

    @Test
    fun highlightNotesCanBeUpdatedAndPersist() {
        val hl = ReaderMarksStore.addHighlight(ctx, "book-a", 1, 0, 3, "abc", note = "old", createdAt = 5L)!!

        assertFalse(ReaderMarksStore.updateHighlightNote(ctx, "book-a", "hl-nope", "x"))
        assertFalse(ReaderMarksStore.updateHighlightNote(ctx, "book-b", hl.id, "x"))
        assertTrue(ReaderMarksStore.updateHighlightNote(ctx, "book-a", hl.id, "  new\tnote  "))
        assertEquals("new note", ReaderMarksStore.listHighlights(ctx, "book-a").single().note)
        assertEquals("old", hl.note)

        ReaderMarksStore.clearMemoryForTest()
        assertEquals("new note", ReaderMarksStore.listHighlights(ctx, "book-a").single().note)
        assertTrue(ReaderMarksStore.updateHighlightNote(ctx, "book-a", hl.id, ""))
        ReaderMarksStore.clearMemoryForTest()
        assertEquals("", ReaderMarksStore.listHighlights(ctx, "book-a").single().note)
    }

    @Test
    fun exportImportRoundtripKeepsEveryFieldPerBook() {
        val bmA = ReaderMarksStore.addBookmark(ctx, "book-a", 1, "Start", offset = 5, createdAt = 10L)!!
        val bmB = ReaderMarksStore.addBookmark(ctx, "book-b", 7, "Other", offset = null, createdAt = 20L)!!
        val hlA = ReaderMarksStore.addHighlight(
            ctx, "book-a", 1, 0, 3, "第一", note = "メモ", color = "blue", createdAt = 30L,
        )!!
        val hlB = ReaderMarksStore.addHighlight(ctx, "book-b", 2, 1, 4, "abc", createdAt = 40L)!!

        val bookAJson = ReaderMarksStore.exportJson(ctx, "book-a", exportedAt = 99L)
        assertTrue(bookAJson.contains(ReaderMarksStore.FORMAT))
        assertTrue(bookAJson.contains("book-a"))
        assertFalse(bookAJson.contains("book-b"))
        assertFalse(bookAJson.contains(hlB.id))
        // Capture the full export before resetting: resetForTest deletes the stored file.
        val allJson = ReaderMarksStore.exportJson(ctx)

        ReaderMarksStore.resetForTest(ctx)
        assertTrue(ReaderMarksStore.listBookmarks(ctx, "book-a").isEmpty())
        assertEquals(2, ReaderMarksStore.importJson(ctx, bookAJson))
        assertTrue(ReaderMarksStore.listBookmarks(ctx, "book-b").isEmpty())
        val restoredBm = ReaderMarksStore.listBookmarks(ctx, "book-a").single()
        assertEquals(bmA.id, restoredBm.id)
        assertEquals(5, restoredBm.offset)
        assertEquals("Start", restoredBm.label)
        val restoredHl = ReaderMarksStore.listHighlights(ctx, "book-a").single()
        assertEquals(hlA.id, restoredHl.id)
        assertEquals("第一", restoredHl.text)
        assertEquals("メモ", restoredHl.note)
        assertEquals("blue", restoredHl.color)
        assertEquals(0, restoredHl.start)
        assertEquals(3, restoredHl.end)

        ReaderMarksStore.resetForTest(ctx)
        assertEquals(4, ReaderMarksStore.importJson(ctx, allJson))
        val bmBRestored = ReaderMarksStore.listBookmarks(ctx, "book-b").single()
        assertEquals(bmB.id, bmBRestored.id)
        assertNull(bmBRestored.offset)
        assertEquals(hlB.id, ReaderMarksStore.listHighlights(ctx, "book-b").single().id)
        assertEquals(1, ReaderMarksStore.listHighlights(ctx, "book-a").size)
    }

    @Test
    fun importMergesByIdAndKeepsNewerCreatedAt() {
        val hl = ReaderMarksStore.addHighlight(ctx, "book-a", 1, 0, 3, "abc", note = "old", createdAt = 500L)!!
        val bm = ReaderMarksStore.addBookmark(ctx, "book-a", 2, "current", createdAt = 500L)!!

        fun payload(createdAt: Long, note: String, label: String) =
            """{"books":{"book-a":{"bookmarks":[{"id":"${bm.id}","page":2,"label":"$label","createdAt":$createdAt}],""" +
                """"highlights":[{"id":"${hl.id}","page":1,"start":0,"end":3,"text":"abc","note":"$note","color":"yellow","createdAt":$createdAt}]}}}"""

        assertEquals(0, ReaderMarksStore.importJson(ctx, payload(400L, "older", "older")))
        assertEquals("old", ReaderMarksStore.listHighlights(ctx, "book-a").single().note)
        assertEquals("current", ReaderMarksStore.listBookmarks(ctx, "book-a").single().label)

        assertEquals(0, ReaderMarksStore.importJson(ctx, payload(500L, "same-time", "same-time")))
        assertEquals("old", ReaderMarksStore.listHighlights(ctx, "book-a").single().note)

        assertEquals(2, ReaderMarksStore.importJson(ctx, payload(600L, "newer", "newer")))
        assertEquals("newer", ReaderMarksStore.listHighlights(ctx, "book-a").single().note)
        assertEquals("newer", ReaderMarksStore.listBookmarks(ctx, "book-a").single().label)

        ReaderMarksStore.clearMemoryForTest()
        assertEquals("newer", ReaderMarksStore.listHighlights(ctx, "book-a").single().note)
        assertEquals("newer", ReaderMarksStore.listBookmarks(ctx, "book-a").single().label)
    }

    @Test
    fun malformedMarksImportIsTolerated() {
        assertEquals(0, ReaderMarksStore.importJson(ctx, "not json"))
        assertEquals(0, ReaderMarksStore.importJson(ctx, "{}"))
        val bad = """{"books":{"book-a":{"bookmarks":[{"id":"bm-1","page":1,"label":"ok","createdAt":5},""" +
            """{"id":"bm-2","page":2,"label":"kept"}],"highlights":[""" +
            """{"id":"hl-bad","page":1,"start":5,"end":5,"text":"x"},{"id":"hl-bad2","page":1,"start":0,"end":2,"text":"  "},""" +
            """{"id":"hl-ok","page":1,"start":0,"end":2,"text":"ok","createdAt":7}]}}}"""
        assertEquals(3, ReaderMarksStore.importJson(ctx, bad))
        assertEquals(setOf("bm-1", "bm-2"), ReaderMarksStore.listBookmarks(ctx, "book-a").map { it.id }.toSet())
        assertEquals(listOf("hl-ok"), ReaderMarksStore.listHighlights(ctx, "book-a").map { it.id })

        // Imported entries without createdAt still load, and missing ids get fresh ones.
        val noIds = """{"books":{"book-z":{"bookmarks":[{"page":0,"label":"no id"}],"highlights":[{"page":0,"start":0,"end":1,"text":"x"}]}}}"""
        assertEquals(2, ReaderMarksStore.importJson(ctx, noIds))
        assertTrue(ReaderMarksStore.listBookmarks(ctx, "book-z").single().id.startsWith("bm-"))
        assertTrue(ReaderMarksStore.listHighlights(ctx, "book-z").single().id.startsWith("hl-"))
    }

    @Test
    fun boundedBookEvictsOldestBookmarksAndHighlights() {
        val book = MarksBook(maxBookmarksPerBook = 2, maxHighlightsPerBook = 2)
        val bm30 = book.addBookmark("b", 3, "bm30", null, 30L)!!
        val bm10 = book.addBookmark("b", 1, "bm10", null, 10L)!!
        val bm20 = book.addBookmark("b", 2, "bm20", null, 20L)!!
        assertEquals(2, book.bookmarkCount("b"))
        assertEquals(listOf(bm20.id, bm30.id), book.listBookmarks("b").map { it.id })
        assertFalse(book.removeBookmark("b", bm10.id))
        assertTrue(book.removeBookmark("b", bm20.id))
        assertTrue(book.removeBookmark("b", bm30.id))

        val hl30 = book.addHighlight("b", 1, 0, 2, "hl30", "", "yellow", 30L)!!
        val hl10 = book.addHighlight("b", 1, 0, 2, "hl10", "", "yellow", 10L)!!
        val hl20 = book.addHighlight("b", 1, 0, 2, "hl20", "", "yellow", 20L)!!
        assertEquals(2, book.highlightCount("b"))
        assertEquals(listOf("hl20", "hl30"), book.listHighlights("b").map { it.text })
        assertFalse(book.removeHighlight("b", hl10.id))
        assertTrue(book.removeHighlight("b", hl20.id))
        assertTrue(book.removeHighlight("b", hl30.id))

        // Caps are per book.
        val other = MarksBook(maxBookmarksPerBook = 1, maxHighlightsPerBook = 1)
        other.addBookmark("a", 1, "a1", null, 1L)
        other.addBookmark("a", 2, "a2", null, 2L)
        other.addBookmark("b", 1, "b1", null, 3L)
        other.addBookmark("b", 2, "b2", null, 4L)
        assertEquals(1, other.bookmarkCount("a"))
        assertEquals(1, other.bookmarkCount("b"))
        assertEquals(listOf("a2"), other.listBookmarks("a").map { it.label })
        assertEquals(listOf("b2"), other.listBookmarks("b").map { it.label })
    }
}
