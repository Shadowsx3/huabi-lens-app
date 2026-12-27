package com.huabi.lens.reader.study

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.sluka.SlukaStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReaderLookupLogTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        ReaderLookupLog.resetForTest(ctx)
    }

    @After
    fun tearDown() {
        ReaderLookupLog.resetForTest(ctx)
    }

    @Test
    fun recordSanitizesFieldsAndDedupesPerLanguageAndWord() {
        val first = ReaderLookupLog.record(
            ctx,
            word = "  食べる ",
            reading = "  たべる ",
            bookId = "  book   one ",
            page = -2,
            timestamp = 100L,
            context = "  これは\t文脈  ",
            lang = "JA-jp",
        )
        assertNotNull(first)
        first!!
        assertEquals("食べる", first.word)
        assertEquals("たべる", first.reading)
        assertEquals("book one", first.bookId)
        assertEquals(0, first.page)
        assertEquals(100L, first.timestamp)
        assertEquals("これは 文脈", first.context)
        assertEquals("ja", first.lang)
        assertEquals(1, first.count)
        assertTrue(ReaderLookupLog.fileFor(ctx).isFile)

        val second = ReaderLookupLog.record(
            ctx,
            word = "食べる",
            reading = "",
            bookId = "book-two",
            page = 7,
            timestamp = 200L,
            context = "",
            lang = "ja",
        )!!
        assertEquals(2, second.count)
        assertEquals(200L, second.timestamp)
        assertEquals("たべる", second.reading)
        assertEquals("book-two", second.bookId)
        assertEquals(7, second.page)
        assertEquals("これは 文脈", second.context)

        // Older timestamp never moves recency backwards, but the lookup still counts.
        val third = ReaderLookupLog.record(ctx, word = " 食べる ", timestamp = 150L, lang = "ja")!!
        assertEquals(3, third.count)
        assertEquals(200L, third.timestamp)
        assertEquals("book-two", third.bookId)
        assertEquals(7, third.page)

        // A different language is a separate entry.
        val zh = ReaderLookupLog.record(ctx, word = "食べる", reading = "chī", timestamp = 300L, lang = "zh-CN")!!
        assertEquals(1, zh.count)
        assertEquals("zh", zh.lang)
        assertEquals("chī", zh.reading)

        assertEquals(2, ReaderLookupLog.count(ctx))
        assertEquals(3, ReaderLookupLog.find(ctx, "ja", "食べる")!!.count)
        assertEquals(3, ReaderLookupLog.find(ctx, "ja", "  食べる  ")!!.count)
        assertEquals(1, ReaderLookupLog.find(ctx, "zh", "食べる")!!.count)
        assertNull(ReaderLookupLog.find(ctx, "en", "食べる"))

        assertNull(ReaderLookupLog.record(ctx, word = "   ", timestamp = 1L))
        assertNull(ReaderLookupLog.record(ctx, word = "", timestamp = 1L))
        assertEquals(2, ReaderLookupLog.count(ctx))

        val longContext = ReaderLookupLog.record(ctx, word = "長い", timestamp = 400L, context = "あ".repeat(600), lang = "ja")!!
        assertEquals(ReaderLookupLog.MAX_CONTEXT_LENGTH, longContext.context.length)
        assertEquals(3, ReaderLookupLog.count(ctx))
    }

    @Test
    fun listRecentIsOrderedByTimestampAndSupportsLimitAndLanguageFilter() {
        ReaderLookupLog.record(ctx, "a", timestamp = 100L, lang = "ja")
        ReaderLookupLog.record(ctx, "b", timestamp = 300L, lang = "ja")
        ReaderLookupLog.record(ctx, "c", timestamp = 200L, lang = "ja")
        ReaderLookupLog.record(ctx, "d", timestamp = 300L, lang = "ja")
        ReaderLookupLog.record(ctx, "e", timestamp = 400L, lang = "zh")

        assertEquals(listOf("e", "b", "d", "c", "a"), ReaderLookupLog.listRecent(ctx).map { it.word })
        assertEquals(listOf("e", "b"), ReaderLookupLog.listRecent(ctx, limit = 2).map { it.word })
        assertEquals(listOf("b", "d", "c", "a"), ReaderLookupLog.listRecent(ctx, lang = "ja").map { it.word })
        assertEquals(listOf("e"), ReaderLookupLog.listRecent(ctx, lang = "zh").map { it.word })
        assertTrue(ReaderLookupLog.listRecent(ctx, limit = 0).isEmpty())
        assertTrue(ReaderLookupLog.listRecent(ctx, limit = -1).isEmpty())
        assertTrue(ReaderLookupLog.listRecent(ctx, lang = "en").isEmpty())
    }

    @Test
    fun listForBookReturnsOnlyLookupsWhoseLatestLocationIsThatBook() {
        ReaderLookupLog.record(ctx, "a", bookId = "book-one", page = 1, timestamp = 100L)
        ReaderLookupLog.record(ctx, "b", bookId = "book-two", page = 2, timestamp = 300L)
        ReaderLookupLog.record(ctx, "c", bookId = "book-one", page = 3, timestamp = 200L)
        ReaderLookupLog.record(ctx, "d", bookId = "book-one", page = 4, timestamp = 300L)

        val one = ReaderLookupLog.listForBook(ctx, "book-one")
        assertEquals(listOf("d", "c", "a"), one.map { it.word })
        assertEquals(listOf(4, 3, 1), one.map { it.page })
        assertEquals(listOf("d", "c"), ReaderLookupLog.listForBook(ctx, "book-one", limit = 2).map { it.word })
        assertEquals(listOf("b"), ReaderLookupLog.listForBook(ctx, "book-two").map { it.word })
        assertTrue(ReaderLookupLog.listForBook(ctx, "book-three").isEmpty())
        assertTrue(ReaderLookupLog.listForBook(ctx, "   ").isEmpty())
        assertTrue(ReaderLookupLog.listForBook(ctx, "book-one", limit = 0).isEmpty())
        assertTrue(ReaderLookupLog.listForBook(ctx, "book-one", limit = 1).single().word == "d")

        // Looking the same word up in another book moves it to that book's list.
        ReaderLookupLog.record(ctx, "a", bookId = "book-two", page = 9, timestamp = 400L)
        assertEquals(listOf("a", "b"), ReaderLookupLog.listForBook(ctx, "book-two").map { it.word })
        assertEquals(listOf("d", "c"), ReaderLookupLog.listForBook(ctx, "book-one").map { it.word })
        val moved = ReaderLookupLog.find(ctx, "ja", "a")!!
        assertEquals("book-two", moved.bookId)
        assertEquals(9, moved.page)
        assertEquals(2, moved.count)
    }

    @Test
    fun frequentWordsOrdersByCountThenRecencyAndHonoursFilters() {
        ReaderLookupLog.record(ctx, "a", timestamp = 500L, lang = "ja")
        ReaderLookupLog.record(ctx, "b", timestamp = 10L, lang = "ja")
        ReaderLookupLog.record(ctx, "b", timestamp = 20L, lang = "ja")
        ReaderLookupLog.record(ctx, "b", timestamp = 30L, lang = "ja")
        ReaderLookupLog.record(ctx, "c", timestamp = 10L, lang = "ja")
        ReaderLookupLog.record(ctx, "c", timestamp = 40L, lang = "ja")
        ReaderLookupLog.record(ctx, "c", timestamp = 50L, lang = "ja")
        ReaderLookupLog.record(ctx, "d", timestamp = 100L, lang = "ja")
        ReaderLookupLog.record(ctx, "d", timestamp = 60L, lang = "ja")
        ReaderLookupLog.record(ctx, "e", timestamp = 999L, lang = "zh")
        ReaderLookupLog.record(ctx, "e", timestamp = 998L, lang = "zh")
        ReaderLookupLog.record(ctx, "e", timestamp = 997L, lang = "zh")

        val all = ReaderLookupLog.frequentWords(ctx)
        assertEquals(listOf("e", "c", "b", "d", "a"), all.map { it.word })
        assertEquals(listOf(3, 3, 3, 2, 1), all.map { it.count })
        assertEquals(listOf("c", "b", "d", "a"), ReaderLookupLog.frequentWords(ctx, lang = "ja").map { it.word })
        assertEquals(listOf("e", "c"), ReaderLookupLog.frequentWords(ctx, limit = 2).map { it.word })
        assertEquals(listOf("e", "c", "b"), ReaderLookupLog.frequentWords(ctx, minCount = 3).map { it.word })
        assertTrue(ReaderLookupLog.frequentWords(ctx, minCount = 4).isEmpty())
        assertTrue(ReaderLookupLog.frequentWords(ctx, limit = 0).isEmpty())
        assertTrue(ReaderLookupLog.frequentWords(ctx, lang = "en").isEmpty())
    }

    @Test
    fun logEvictsLeastRecentlyLookedUpWordWhenFull() {
        val book = LookupLogBook(maxEntries = 3)
        book.record("a", "", "", 0, 100L, "", "ja")
        book.record("b", "", "", 0, 300L, "", "ja")
        book.record("c", "", "", 0, 200L, "", "ja")
        assertEquals(3, book.count())

        book.record("d", "", "", 0, 400L, "", "ja")
        assertEquals(3, book.count())
        assertNull(book.find("ja", "a"))
        assertNotNull(book.find("ja", "b"))
        assertNotNull(book.find("ja", "c"))
        assertNotNull(book.find("ja", "d"))

        // Re-looking up an existing word does not evict anything.
        val again = book.record("c", "", "", 0, 50L, "", "ja")!!
        assertEquals(2, again.count)
        assertEquals(200L, again.timestamp)
        assertEquals(3, book.count())
        assertNotNull(book.find("ja", "b"))

        // c is now the least recent (timestamp 200), so e at 250 evicts c.
        book.record("e", "", "", 0, 250L, "", "ja")
        assertNull(book.find("ja", "c"))
        assertNotNull(book.find("ja", "b"))
        assertNotNull(book.find("ja", "d"))
        assertNotNull(book.find("ja", "e"))

        // Equal timestamps evict alphabetically first among the unprotected pool.
        val tie = LookupLogBook(maxEntries = 2)
        tie.record("x", "", "", 0, 100L, "", "ja")
        tie.record("y", "", "", 0, 100L, "", "ja")
        tie.record("z", "", "", 0, 100L, "", "ja")
        assertEquals(2, tie.count())
        assertNull(tie.find("ja", "x"))
        assertNotNull(tie.find("ja", "y"))
        assertNotNull(tie.find("ja", "z"))
    }

    @Test
    fun slukaWordMapAndTsvBridgeExports() {
        assertEquals(SlukaStore.STATUS_L1, ReaderLookupLog.SLUKA_STATUS_LEARNING)
        assertEquals(SlukaStore.STATUS_L3, ReaderLookupLog.SLUKA_STATUS_REVIEWING)
        assertEquals(SlukaStore.STATUS_KNOWN, ReaderLookupLog.SLUKA_STATUS_KNOWN)
        assertEquals(SlukaStore.STATUS_IGNORED, ReaderLookupLog.SLUKA_STATUS_IGNORED)

        ReaderLookupLog.record(
            ctx, word = "食べる", reading = "たべる", bookId = "b1", page = 3, timestamp = 100L,
            context = "食べる の が 好き", lang = "ja",
        )
        ReaderLookupLog.record(
            ctx, word = "走る", reading = "はしる", bookId = "b2", page = 9, timestamp = 300L,
            context = "走る の が 速い", lang = "ja",
        )
        ReaderLookupLog.record(
            ctx, word = "食べる", reading = "たべる", bookId = "b1", page = 4, timestamp = 400L,
            context = "毎日 食べる", lang = "ja",
        )
        ReaderLookupLog.record(ctx, word = "学习", timestamp = 500L, lang = "zh")

        assertEquals(
            mapOf("食べる" to 1, "走る" to 1),
            ReaderLookupLog.toSlukaWordMap(ctx, "ja"),
        )
        assertEquals(
            mapOf("食べる" to 1, "走る" to 5),
            ReaderLookupLog.toSlukaWordMap(ctx, "ja", knownWords = setOf("  走る ")),
        )
        assertEquals(
            mapOf("食べる" to 3, "走る" to 6),
            ReaderLookupLog.toSlukaWordMap(ctx, "ja", status = 3, knownWords = setOf("走る"), knownStatus = 6),
        )
        assertEquals(mapOf("学习" to 1), ReaderLookupLog.toSlukaWordMap(ctx, "zh"))
        assertTrue(ReaderLookupLog.toSlukaWordMap(ctx, "en").isEmpty())
        assertEquals(2, ReaderLookupLog.toSlukaWordMap(ctx, "ja").size)

        val jaTsv = ReaderLookupLog.toTsv(ctx, "ja")
        val jaLines = jaTsv.split("\n")
        assertEquals(2, jaLines.size)
        assertEquals("食べる\tたべる\t毎日 食べる\tb1\t4", jaLines[0])
        assertEquals("走る\tはしる\t走る の が 速い\tb2\t9", jaLines[1])
        assertTrue(!jaTsv.contains("学习"))
        assertTrue(!jaTsv.contains("\t\t\t\t"))

        val limited = ReaderLookupLog.toTsv(ctx, null, limit = 1)
        assertEquals("学习\t\t\t\t0", limited)
        assertEquals("", ReaderLookupLog.toTsv(ctx, null, limit = 0))
        val allLines = ReaderLookupLog.toTsv(ctx).split("\n")
        assertEquals(3, allLines.size)
        assertEquals("学习\t\t\t\t0", allLines[0])
        assertEquals("食べる\tたべる\t毎日 食べる\tb1\t4", allLines[1])
    }

    @Test
    fun logPersistsAcrossCacheDrop() {
        ReaderLookupLog.record(
            ctx, word = "食べる", reading = "たべる", bookId = "b1", page = 1, timestamp = 100L,
            context = "最初 の 文脈", lang = "ja",
        )
        ReaderLookupLog.record(ctx, word = "食べる", timestamp = 200L, lang = "ja")
        ReaderLookupLog.record(ctx, word = "走る", reading = "はしる", bookId = "b1", page = 2, timestamp = 300L, lang = "ja")

        ReaderLookupLog.clearMemoryForTest()
        assertEquals(2, ReaderLookupLog.count(ctx))
        val food = ReaderLookupLog.find(ctx, "ja", "食べる")!!
        assertEquals("たべる", food.reading)
        assertEquals("b1", food.bookId)
        assertEquals(1, food.page)
        assertEquals("最初 の 文脈", food.context)
        assertEquals(200L, food.timestamp)
        assertEquals(2, food.count)
        assertEquals(listOf("走る", "食べる"), ReaderLookupLog.listRecent(ctx).map { it.word })
        assertEquals(listOf("食べる", "走る"), ReaderLookupLog.frequentWords(ctx).map { it.word })
        assertEquals(mapOf("食べる" to 1, "走る" to 1), ReaderLookupLog.toSlukaWordMap(ctx, "ja"))

        val third = ReaderLookupLog.record(ctx, word = "食べる", timestamp = 400L, lang = "ja")!!
        assertEquals(3, third.count)
        assertEquals(400L, third.timestamp)
        assertTrue(ReaderLookupLog.exportJson(ctx).contains(ReaderLookupLog.FORMAT))

        ReaderLookupLog.clearMemoryForTest()
        assertEquals(3, ReaderLookupLog.find(ctx, "ja", "食べる")!!.count)
        assertEquals(listOf("食べる", "走る"), ReaderLookupLog.listRecent(ctx).map { it.word })
        assertEquals(listOf(3, 1), ReaderLookupLog.frequentWords(ctx).map { it.count })
    }

    @Test
    fun malformedLoadedDataIsToleratedAndCapped() {
        val book = LookupLogBook(maxEntries = 2)
        book.loadJson("not json")
        assertEquals(0, book.count())
        book.loadJson("{}")
        assertEquals(0, book.count())
        book.loadJson("""{"entries":[{"word":"  x  ","lang":"JA-jp","page":-5,"timestamp":-9,"count":0},{"word":"   "},{}]}""")
        assertEquals(1, book.count())
        val x = book.find("ja", "x")!!
        assertEquals("x", x.word)
        assertEquals("ja", x.lang)
        assertEquals(0, x.page)
        assertEquals(0L, x.timestamp)
        assertEquals(1, x.count)

        book.loadJson(
            """{"entries":[
                {"word":"a","timestamp":100,"count":1,"lang":"ja"},
                {"word":"b","timestamp":200,"count":1,"lang":"ja"},
                {"word":"c","timestamp":300,"count":1,"lang":"ja"}
            ]}"""
        )
        assertEquals(2, book.count())
        assertNull(book.find("ja", "a"))
        assertEquals(listOf("c", "b"), book.listRecent(10).map { it.word })
    }
}
