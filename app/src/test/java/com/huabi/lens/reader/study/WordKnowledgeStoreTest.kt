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
class WordKnowledgeStoreTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        WordKnowledgeStore.resetForTest(ctx)
    }

    @After
    fun tearDown() {
        WordKnowledgeStore.resetForTest(ctx)
    }

    @Test
    fun unknownWordIsNewAndExplicitGradeIsStoredWithMetadata() {
        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.status(ctx, "ja", "食べる"))
        assertNull(WordKnowledgeStore.entry(ctx, "ja", "食べる"))
        assertTrue(WordKnowledgeStore.list(ctx, "ja").isEmpty())
        assertEquals(0, WordKnowledgeStore.summary(ctx, "ja").total)

        val returned = WordKnowledgeStore.setStatus(
            ctx, "ja", "食べる", KnowledgeStatus.LEARNING, reading = "たべる", atMs = 1_000L,
        )
        assertEquals(KnowledgeStatus.LEARNING, returned)
        val entry = WordKnowledgeStore.entry(ctx, "ja", "食べる")
        assertNotNull(entry)
        entry!!
        assertEquals("ja", entry.lang)
        assertEquals("食べる", entry.word)
        assertEquals("たべる", entry.reading)
        assertEquals(KnowledgeStatus.LEARNING, entry.status)
        assertEquals(1_000L, entry.updatedAt)
        assertEquals(0, entry.encounters)
        assertEquals(WordKnowledgeStore.SOURCE_LOCAL, entry.source)

        val summary = WordKnowledgeStore.summary(ctx, "ja")
        assertEquals(0, summary.new)
        assertEquals(1, summary.learning)
        assertEquals(0, summary.reviewing)
        assertEquals(0, summary.known)
        assertEquals(0, summary.ignored)
        assertEquals(1, summary.total)
        assertEquals(1, summary.count(KnowledgeStatus.LEARNING))
        assertTrue(WordKnowledgeStore.fileFor(ctx).isFile)
    }

    @Test
    fun statePersistsAcrossCacheDrop() {
        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.KNOWN, reading = "たべる", atMs = 500L)
        WordKnowledgeStore.setStatus(ctx, "ja", "走る", KnowledgeStatus.IGNORED, atMs = 600L)
        WordKnowledgeStore.clearMemoryForTest()

        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "食べる"))
        assertEquals(KnowledgeStatus.IGNORED, WordKnowledgeStore.status(ctx, "ja", "走る"))
        val entry = WordKnowledgeStore.entry(ctx, "ja", "食べる")
        assertNotNull(entry)
        assertEquals("たべる", entry!!.reading)
        assertEquals(500L, entry.updatedAt)

        val summary = WordKnowledgeStore.summary(ctx, "ja")
        assertEquals(1, summary.known)
        assertEquals(1, summary.ignored)
        assertEquals(2, summary.total)
    }

    @Test
    fun encountersPromoteNewToLearningAtThreeAndLearningToReviewingAtEight() {
        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = 1L))
        assertEquals(1, WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.encounters)
        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = 2L))
        assertEquals(2, WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.encounters)

        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = 3L))
        assertEquals(3, WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.encounters)
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = 4L))
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = 5L))
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = 6L))
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = 7L))
        assertEquals(7, WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.encounters)

        assertEquals(KnowledgeStatus.REVIEWING, WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = 8L))
        assertEquals(8, WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.encounters)
        assertEquals(KnowledgeStatus.REVIEWING, WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = 9L))

        val entry = WordKnowledgeStore.recordEncounter(ctx, "ja", "食べる", atMs = 10L)
        assertNotNull(entry)
        assertEquals(KnowledgeStatus.REVIEWING, entry!!.status)
        assertEquals(10, entry.encounters)
        assertEquals(10L, entry.lastSeenAt)

        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.promotedStatus(KnowledgeStatus.NEW, 2))
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.promotedStatus(KnowledgeStatus.NEW, 3))
        assertEquals(KnowledgeStatus.REVIEWING, WordKnowledgeStore.promotedStatus(KnowledgeStatus.NEW, 8))
        assertEquals(KnowledgeStatus.REVIEWING, WordKnowledgeStore.promotedStatus(KnowledgeStatus.LEARNING, 8))
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.promotedStatus(KnowledgeStatus.KNOWN, 99))
        assertEquals(KnowledgeStatus.IGNORED, WordKnowledgeStore.promotedStatus(KnowledgeStatus.IGNORED, 99))
        assertEquals(1, WordKnowledgeStore.summary(ctx, "ja").reviewing)
    }

    @Test
    fun explicitGradesAreNotAutoChangedAndNewResetsEncounters() {
        repeat(3) { i -> WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = (i + 1).toLong()) }
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "食べる"))

        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.KNOWN, reading = "たべる", atMs = 100L)
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = 101L))
        assertEquals(4, WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.encounters)

        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.IGNORED, atMs = 102L)
        assertEquals(KnowledgeStatus.IGNORED, WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = 103L))
        assertEquals(5, WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.encounters)

        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.REVIEWING, atMs = 104L)
        assertEquals(KnowledgeStatus.REVIEWING, WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = 105L))

        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.NEW, atMs = 106L)
        val reset = WordKnowledgeStore.entry(ctx, "ja", "食べる")!!
        assertEquals(KnowledgeStatus.NEW, reset.status)
        assertEquals(0, reset.encounters)
        assertEquals("たべる", reset.reading)

        val afterReset = WordKnowledgeStore.markSeen(ctx, "ja", "食べる", atMs = 107L)
        assertEquals(KnowledgeStatus.NEW, afterReset)
        assertEquals(1, WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.encounters)
    }

    @Test
    fun readingIsKeptUnlessClearedOrReplacedAndBlankWordsAreIgnored() {
        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.LEARNING, reading = "たべる", atMs = 1L)
        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.KNOWN, reading = null, atMs = 2L)
        assertEquals("たべる", WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.reading)

        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.KNOWN, reading = "  たべる  ", atMs = 3L)
        assertEquals("たべる", WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.reading)

        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.KNOWN, reading = "", atMs = 4L)
        assertEquals("", WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.reading)

        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.setStatus(ctx, "ja", "   ", KnowledgeStatus.KNOWN, atMs = 5L))
        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.markSeen(ctx, "ja", "   ", atMs = 5L))
        assertNull(WordKnowledgeStore.recordEncounter(ctx, "ja", "   ", atMs = 5L))
        assertEquals(1, WordKnowledgeStore.summary(ctx, "ja").total)
    }

    @Test
    fun mergeUsesStrongerRankFirstAndTimestampOnlyForEqualRank() {
        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.LEARNING, reading = "たべる", atMs = 1_000L)

        // Same rank, newer external timestamp: applied.
        assertEquals(1, WordKnowledgeStore.mergeSlukaWords(ctx, "ja", mapOf("食べる" to 2), mapOf("食べる" to 2_000L)))
        val newer = WordKnowledgeStore.entry(ctx, "ja", "食べる")!!
        assertEquals(KnowledgeStatus.LEARNING, newer.status)
        assertEquals(2_000L, newer.updatedAt)
        assertEquals("たべる", newer.reading)

        // Same rank, older external timestamp: ignored.
        assertEquals(0, WordKnowledgeStore.mergeSlukaWords(ctx, "ja", mapOf("食べる" to 1), mapOf("食べる" to 1_500L)))
        assertEquals(2_000L, WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.updatedAt)

        // Same rank, identical timestamp: tie keeps local.
        assertEquals(0, WordKnowledgeStore.mergeSlukaWords(ctx, "ja", mapOf("食べる" to 1), mapOf("食べる" to 2_000L)))

        // Stronger external state wins even with an older timestamp.
        assertEquals(1, WordKnowledgeStore.mergeSlukaWords(ctx, "ja", mapOf("食べる" to 3), mapOf("食べる" to 100L)))
        val stronger = WordKnowledgeStore.entry(ctx, "ja", "食べる")!!
        assertEquals(KnowledgeStatus.REVIEWING, stronger.status)
        assertEquals(2_000L, stronger.updatedAt)
        assertEquals(WordKnowledgeStore.SOURCE_SLUKA, stronger.source)

        // Weaker external state never wins, even when newer.
        assertEquals(0, WordKnowledgeStore.mergeSlukaWords(ctx, "ja", mapOf("食べる" to 1), mapOf("食べる" to 99_999L)))
        assertEquals(KnowledgeStatus.REVIEWING, WordKnowledgeStore.status(ctx, "ja", "食べる"))

        // Stronger without a timestamp still wins.
        assertEquals(1, WordKnowledgeStore.mergeSlukaWords(ctx, "ja", mapOf("食べる" to 5)))
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "食べる"))
        assertEquals(2_000L, WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.updatedAt)

        // Ignored is the strongest rank, matching Sluka's 6 > 5 ordering.
        assertEquals(1, WordKnowledgeStore.mergeSlukaWords(ctx, "ja", mapOf("食べる" to 6)))
        assertEquals(KnowledgeStatus.IGNORED, WordKnowledgeStore.status(ctx, "ja", "食べる"))
        assertEquals(0, WordKnowledgeStore.mergeSlukaWords(ctx, "ja", mapOf("食べる" to 5), mapOf("食べる" to 500_000L)))
        assertEquals(KnowledgeStatus.IGNORED, WordKnowledgeStore.status(ctx, "ja", "食べる"))
    }

    @Test
    fun slukaMappingCoversEveryStatusCodeAndExportsOnlyGradedWords() {
        assertEquals(KnowledgeStatus.NEW, KnowledgeStatus.fromSluka(0))
        assertEquals(KnowledgeStatus.LEARNING, KnowledgeStatus.fromSluka(1))
        assertEquals(KnowledgeStatus.LEARNING, KnowledgeStatus.fromSluka(2))
        assertEquals(KnowledgeStatus.REVIEWING, KnowledgeStatus.fromSluka(3))
        assertEquals(KnowledgeStatus.REVIEWING, KnowledgeStatus.fromSluka(4))
        assertEquals(KnowledgeStatus.KNOWN, KnowledgeStatus.fromSluka(5))
        assertEquals(KnowledgeStatus.IGNORED, KnowledgeStatus.fromSluka(6))
        assertEquals(KnowledgeStatus.KNOWN, KnowledgeStatus.fromSluka(7))
        assertEquals(KnowledgeStatus.NEW, KnowledgeStatus.fromSluka(-1))
        assertEquals(KnowledgeStatus.NEW, KnowledgeStatus.fromSluka(99))

        assertEquals(0, KnowledgeStatus.NEW.slukaStatus)
        assertEquals(1, KnowledgeStatus.LEARNING.slukaStatus)
        assertEquals(3, KnowledgeStatus.REVIEWING.slukaStatus)
        assertEquals(5, KnowledgeStatus.KNOWN.slukaStatus)
        assertEquals(6, KnowledgeStatus.IGNORED.slukaStatus)
        assertTrue(KnowledgeStatus.NEW.rank < KnowledgeStatus.LEARNING.rank)
        assertTrue(KnowledgeStatus.LEARNING.rank < KnowledgeStatus.REVIEWING.rank)
        assertTrue(KnowledgeStatus.REVIEWING.rank < KnowledgeStatus.KNOWN.rank)
        assertTrue(KnowledgeStatus.KNOWN.rank < KnowledgeStatus.IGNORED.rank)

        WordKnowledgeStore.setStatus(ctx, "ja", "新", KnowledgeStatus.NEW, atMs = 1L)
        WordKnowledgeStore.setStatus(ctx, "ja", "学", KnowledgeStatus.LEARNING, atMs = 2L)
        WordKnowledgeStore.setStatus(ctx, "ja", "復", KnowledgeStatus.REVIEWING, atMs = 3L)
        WordKnowledgeStore.setStatus(ctx, "ja", "知", KnowledgeStatus.KNOWN, atMs = 4L)
        WordKnowledgeStore.setStatus(ctx, "ja", "無", KnowledgeStatus.IGNORED, atMs = 5L)

        assertEquals(
            mapOf("学" to 1, "復" to 3, "知" to 5, "無" to 6),
            WordKnowledgeStore.toSlukaWordMap(ctx, "ja"),
        )
    }

    @Test
    fun mergeSlukaWordsAddsNewEntriesAndSkipsStatusZero() {
        val changed = WordKnowledgeStore.mergeSlukaWords(
            ctx,
            "ja",
            mapOf("新" to 0, "学" to 1, "復" to 3, "知" to 5, "無" to 6, "連" to 7),
            mapOf("学" to 111L, "知" to 444L),
        )
        assertEquals(5, changed)
        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.status(ctx, "ja", "新"))
        assertNull(WordKnowledgeStore.entry(ctx, "ja", "新"))
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "学"))
        assertEquals(KnowledgeStatus.REVIEWING, WordKnowledgeStore.status(ctx, "ja", "復"))
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "知"))
        assertEquals(KnowledgeStatus.IGNORED, WordKnowledgeStore.status(ctx, "ja", "無"))
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "連"))
        assertEquals(111L, WordKnowledgeStore.entry(ctx, "ja", "学")!!.updatedAt)
        assertEquals(WordKnowledgeStore.SOURCE_SLUKA, WordKnowledgeStore.entry(ctx, "ja", "学")!!.source)
        assertEquals(5, WordKnowledgeStore.summary(ctx, "ja").total)

        // A weaker Sluka grade for a locally known word is not applied.
        WordKnowledgeStore.resetForTest(ctx)
        WordKnowledgeStore.setStatus(ctx, "ja", "知", KnowledgeStatus.KNOWN, atMs = 1_000L)
        assertEquals(0, WordKnowledgeStore.mergeSlukaWords(ctx, "ja", mapOf("知" to 1), mapOf("知" to 9_999L)))
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "知"))
        assertEquals(1_000L, WordKnowledgeStore.entry(ctx, "ja", "知")!!.updatedAt)
    }

    @Test
    fun exportImportRoundtripRestoresEveryStateAndLanguage() {
        WordKnowledgeStore.markSeen(ctx, "ja", "新語", atMs = 100L)
        WordKnowledgeStore.setStatus(ctx, "ja", "学ぶ", KnowledgeStatus.LEARNING, reading = "まなぶ", atMs = 200L)
        WordKnowledgeStore.setStatus(ctx, "ja", "復習", KnowledgeStatus.REVIEWING, atMs = 300L)
        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.KNOWN, reading = "たべる", atMs = 400L)
        WordKnowledgeStore.setStatus(ctx, "ja", "走る", KnowledgeStatus.IGNORED, atMs = 500L)
        WordKnowledgeStore.setStatus(ctx, "zh", "学习", KnowledgeStatus.KNOWN, reading = "xuéxí", atMs = 600L)

        val jaJson = WordKnowledgeStore.exportJson(ctx, "ja", exportedAt = 123L)
        assertTrue(jaJson.contains(WordKnowledgeStore.FORMAT))
        assertTrue(jaJson.contains("\"ja\""))
        assertFalse(jaJson.contains("\"zh\""))
        assertTrue(jaJson.contains("\"KNOWN\""))
        assertTrue(jaJson.contains("\"IGNORED\""))

        // Capture the full export before resetting: resetForTest deletes the stored file.
        val allJson = WordKnowledgeStore.exportJson(ctx)
        WordKnowledgeStore.resetForTest(ctx)
        assertEquals(5, WordKnowledgeStore.importJson(ctx, jaJson))
        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.status(ctx, "ja", "新語"))
        assertEquals(1, WordKnowledgeStore.entry(ctx, "ja", "新語")!!.encounters)
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "学ぶ"))
        assertEquals("まなぶ", WordKnowledgeStore.entry(ctx, "ja", "学ぶ")!!.reading)
        assertEquals(200L, WordKnowledgeStore.entry(ctx, "ja", "学ぶ")!!.updatedAt)
        assertEquals(KnowledgeStatus.REVIEWING, WordKnowledgeStore.status(ctx, "ja", "復習"))
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "食べる"))
        assertEquals("たべる", WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.reading)
        assertEquals(KnowledgeStatus.IGNORED, WordKnowledgeStore.status(ctx, "ja", "走る"))
        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.status(ctx, "zh", "学习"))

        val summary = WordKnowledgeStore.summary(ctx, "ja")
        assertEquals(1, summary.new)
        assertEquals(1, summary.learning)
        assertEquals(1, summary.reviewing)
        assertEquals(1, summary.known)
        assertEquals(1, summary.ignored)
        assertEquals(5, summary.total)

        WordKnowledgeStore.resetForTest(ctx)
        assertEquals(6, WordKnowledgeStore.importJson(ctx, allJson))
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "zh", "学习"))
        assertEquals("xuéxí", WordKnowledgeStore.entry(ctx, "zh", "学习")!!.reading)
        assertEquals(600L, WordKnowledgeStore.entry(ctx, "zh", "学习")!!.updatedAt)
        assertEquals(0, WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.encounters)
    }

    @Test
    fun importMergesWithRankAndTimestampRulesInsteadOfOverwriting() {
        WordKnowledgeStore.setStatus(ctx, "ja", "学ぶ", KnowledgeStatus.LEARNING, reading = "まなぶ", atMs = 200L)
        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.KNOWN, reading = "たべる", atMs = 200L)
        val exported = WordKnowledgeStore.exportJson(ctx, "ja")

        // Local moves ahead: 学ぶ gets stronger, 食べる gets newer.
        WordKnowledgeStore.setStatus(ctx, "ja", "学ぶ", KnowledgeStatus.KNOWN, reading = "まなぶ", atMs = 300L)
        WordKnowledgeStore.setStatus(ctx, "ja", "食べる", KnowledgeStatus.KNOWN, reading = "たべる", atMs = 5_000L)

        assertEquals(0, WordKnowledgeStore.importJson(ctx, exported))
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "学ぶ"))
        assertEquals(300L, WordKnowledgeStore.entry(ctx, "ja", "学ぶ")!!.updatedAt)
        assertEquals(5_000L, WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.updatedAt)

        // A newer imported copy of an equal-rank word is applied.
        val newerExport = """{"langs":{"ja":{"words":{"食べる":{"status":"KNOWN","reading":"たべる","updatedAt":9000,"encounters":3,"source":"import"}}}}}"""
        assertEquals(1, WordKnowledgeStore.importJson(ctx, newerExport))
        assertEquals(9_000L, WordKnowledgeStore.entry(ctx, "ja", "食べる")!!.updatedAt)
    }

    @Test
    fun malformedImportIsToleratedAndUnknownStatusesAreSkipped() {
        assertEquals(0, WordKnowledgeStore.importJson(ctx, "not json at all"))
        assertEquals(0, WordKnowledgeStore.importJson(ctx, "{}"))
        assertEquals(0, WordKnowledgeStore.importJson(ctx, """{"langs":{"ja":{"words":{}}}}"""))
        val badStatus = """{"langs":{"ja":{"words":{"x":{"status":"BOGUS","updatedAt":1}}}}}"""
        assertEquals(0, WordKnowledgeStore.importJson(ctx, badStatus))
        val nonObject = """{"langs":{"ja":{"words":{"x":"KNOWN","y":3}}}}"""
        assertEquals(0, WordKnowledgeStore.importJson(ctx, nonObject))
        assertNull(WordKnowledgeStore.entry(ctx, "ja", "x"))
        assertNull(WordKnowledgeStore.entry(ctx, "ja", "y"))
        assertEquals(0, WordKnowledgeStore.summary(ctx, "ja").total)

        // Numeric local codes are accepted on import too.
        val numeric = """{"langs":{"ja":{"words":{"食べる":{"status":2,"updatedAt":7}}}}}"""
        assertEquals(1, WordKnowledgeStore.importJson(ctx, numeric))
        assertEquals(KnowledgeStatus.REVIEWING, WordKnowledgeStore.status(ctx, "ja", "食べる"))
    }

    @Test
    fun keysAndValuesAreSanitized() {
        WordKnowledgeStore.setStatus(ctx, "JA-jp", "  食べる  ", KnowledgeStatus.KNOWN, reading = "  たべる  ", atMs = 1L)
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja", "食べる"))
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "ja-JP", "食べる"))
        val entry = WordKnowledgeStore.entry(ctx, "ja", "食べる")!!
        assertEquals("ja", entry.lang)
        assertEquals("食べる", entry.word)
        assertEquals("たべる", entry.reading)

        WordKnowledgeStore.setStatus(ctx, "ja", "a   b\tc", KnowledgeStatus.LEARNING, atMs = 2L)
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", "a b c"))
        assertNotNull(WordKnowledgeStore.entry(ctx, "ja", "a b c"))

        val longWord = "あ".repeat(100)
        val longReading = "い".repeat(100)
        WordKnowledgeStore.setStatus(ctx, "ja", longWord, KnowledgeStatus.LEARNING, reading = longReading, atMs = 3L)
        val capped = WordKnowledgeStore.entry(ctx, "ja", longWord)!!
        assertEquals(WordKnowledgeStore.MAX_WORD_LENGTH, capped.word.length)
        assertEquals(WordKnowledgeStore.MAX_READING_LENGTH, capped.reading.length)
        assertEquals(KnowledgeStatus.LEARNING, WordKnowledgeStore.status(ctx, "ja", longWord))

        // Unknown or punctuation-only language codes collapse to "und".
        WordKnowledgeStore.setStatus(ctx, "!!", "word", KnowledgeStatus.KNOWN, atMs = 4L)
        assertEquals(KnowledgeStatus.KNOWN, WordKnowledgeStore.status(ctx, "", "word"))
        assertEquals("und", WordKnowledgeStore.list(ctx, "???").single().lang)
    }

    @Test
    fun listOrdersByRecencyAndFiltersByStatus() {
        WordKnowledgeStore.setStatus(ctx, "ja", "古い", KnowledgeStatus.KNOWN, atMs = 100L)
        WordKnowledgeStore.setStatus(ctx, "ja", "新しい", KnowledgeStatus.KNOWN, atMs = 300L)
        WordKnowledgeStore.setStatus(ctx, "ja", "中間", KnowledgeStatus.LEARNING, atMs = 200L)
        WordKnowledgeStore.setStatus(ctx, "ja", "未見", KnowledgeStatus.NEW, atMs = 50L)

        val all = WordKnowledgeStore.list(ctx, "ja")
        assertEquals(listOf("新しい", "中間", "古い", "未見"), all.map { it.word })
        val known = WordKnowledgeStore.list(ctx, "ja", KnowledgeStatus.KNOWN)
        assertEquals(listOf("新しい", "古い"), known.map { it.word })
        assertEquals(listOf("中間"), WordKnowledgeStore.list(ctx, "ja", KnowledgeStatus.LEARNING).map { it.word })

        val map = WordKnowledgeStore.statusMap(ctx, "ja")
        assertEquals(4, map.size)
        assertEquals(KnowledgeStatus.NEW, map["未見"])
        assertEquals(KnowledgeStatus.LEARNING, map["中間"])

        val summary = WordKnowledgeStore.summary(ctx, "ja")
        assertEquals(1, summary.new)
        assertEquals(1, summary.learning)
        assertEquals(0, summary.reviewing)
        assertEquals(2, summary.known)
        assertEquals(0, summary.ignored)
        assertEquals(4, summary.total)
        assertEquals(1, summary.count(KnowledgeStatus.NEW))
        assertEquals(2, summary.count(KnowledgeStatus.KNOWN))
    }

    @Test
    fun removeDeletesEntryAndSummaryReflectsIt() {
        WordKnowledgeStore.setStatus(ctx, "ja", "消す", KnowledgeStatus.KNOWN, atMs = 1L)
        assertTrue(WordKnowledgeStore.remove(ctx, "ja", "消す"))
        assertFalse(WordKnowledgeStore.remove(ctx, "ja", "消す"))
        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.status(ctx, "ja", "消す"))
        assertNull(WordKnowledgeStore.entry(ctx, "ja", "消す"))
        assertEquals(0, WordKnowledgeStore.summary(ctx, "ja").total)
        WordKnowledgeStore.clearMemoryForTest()
        assertEquals(KnowledgeStatus.NEW, WordKnowledgeStore.status(ctx, "ja", "消す"))
    }

    @Test
    fun boundedBookEvictsLowestStrengthOldestEntryFirst() {
        val book = WordKnowledgeBook(maxEntriesPerLang = 3)
        book.setStatus("ja", "A", KnowledgeStatus.LEARNING, atMs = 10L)
        book.setStatus("ja", "B", KnowledgeStatus.KNOWN, atMs = 20L)
        book.setStatus("ja", "C", KnowledgeStatus.IGNORED, atMs = 30L)
        assertEquals(3, book.summary("ja").total)

        // D is added at the cap: the only LEARNING entry (A, also the oldest) is evicted, even though B is older than C.
        book.setStatus("ja", "D", KnowledgeStatus.REVIEWING, atMs = 40L)
        assertEquals(3, book.summary("ja").total)
        assertEquals(KnowledgeStatus.NEW, book.status("ja", "A"))
        assertNull(book.entry("ja", "A"))
        assertEquals(KnowledgeStatus.KNOWN, book.status("ja", "B"))
        assertEquals(KnowledgeStatus.IGNORED, book.status("ja", "C"))
        assertEquals(KnowledgeStatus.REVIEWING, book.status("ja", "D"))

        // Strength beats recency: a brand-new LEARNING word is evicted before an old KNOWN one.
        val rankBook = WordKnowledgeBook(maxEntriesPerLang = 3)
        rankBook.setStatus("ja", "known-old", KnowledgeStatus.KNOWN, atMs = 1L)
        rankBook.setStatus("ja", "learn-new", KnowledgeStatus.LEARNING, atMs = 100L)
        rankBook.setStatus("ja", "ignored", KnowledgeStatus.IGNORED, atMs = 50L)
        rankBook.setStatus("ja", "extra", KnowledgeStatus.REVIEWING, atMs = 200L)
        assertNull(rankBook.entry("ja", "learn-new"))
        assertEquals(KnowledgeStatus.KNOWN, rankBook.status("ja", "known-old"))
        assertEquals(KnowledgeStatus.REVIEWING, rankBook.status("ja", "extra"))

        // Among equal ranks the oldest update goes first, and the just-added word is protected.
        val tieBook = WordKnowledgeBook(maxEntriesPerLang = 2)
        tieBook.setStatus("ja", "old", KnowledgeStatus.NEW, atMs = 10L)
        tieBook.setStatus("ja", "new", KnowledgeStatus.NEW, atMs = 20L)
        tieBook.setStatus("ja", "newest", KnowledgeStatus.NEW, atMs = 30L)
        assertNull(tieBook.entry("ja", "old"))
        assertNotNull(tieBook.entry("ja", "new"))
        assertNotNull(tieBook.entry("ja", "newest"))
        assertEquals(2, tieBook.summary("ja").total)

        // Languages are bounded independently.
        tieBook.setStatus("zh", "旧", KnowledgeStatus.NEW, atMs = 10L)
        tieBook.setStatus("zh", "新", KnowledgeStatus.NEW, atMs = 20L)
        assertEquals(2, tieBook.summary("ja").total)
        assertEquals(2, tieBook.summary("zh").total)
    }
}
