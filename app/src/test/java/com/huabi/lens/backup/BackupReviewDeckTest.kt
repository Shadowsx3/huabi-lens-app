package com.huabi.lens.backup

import com.huabi.lens.Prefs

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.review.ReviewDeckStore
import com.huabi.lens.review.ReviewGrade
import com.huabi.lens.review.ReviewHistoryStore
import com.huabi.lens.review.ReviewScheduler
import com.huabi.lens.review.ReviewState
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import java.util.function.Supplier
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Robolectric tests for review-deck / review-history coverage in the local
 * backup centre: export allowlist, REPLACE round-trip of schedules, MERGE by
 * updatedAt, and rejection of a damaged review deck.
 */
@RunWith(RobolectricTestRunner::class)
class BackupReviewDeckTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val root: File get() = ctx.filesDir
    private val resolver get() = ctx.contentResolver
    private val utc: ZoneId = ZoneId.of("UTC")
    private val t0 = 1_700_000_000_000L
    private val dayMs = ReviewScheduler.DAY_MS

    @Before
    fun setUp() {
        wipe()
        ReviewHistoryStore.zoneId = utc
        Prefs(ctx).reviewFsrsEnabled = false
    }

    @After
    fun tearDown() {
        wipe()
        ReviewHistoryStore.zoneId = ZoneId.systemDefault()
        Prefs(ctx).reviewFsrsEnabled = true
    }

    private fun wipe() {
        ReviewDeckStore.resetForTest(ctx)
        ReviewHistoryStore.resetForTest(ctx)
        File(root, "reader_study").deleteRecursively()
        ReviewDeckStore.clearMemoryForTest()
        ReviewHistoryStore.clearMemoryForTest()
        File(ctx.cacheDir, "backup_test_out").deleteRecursively()
        File(ctx.cacheDir, "backup_io").deleteRecursively()
    }

    private fun newUri(): Uri = Uri.parse("content://com.huabi.lens.backup.review.test/doc/${UUID.randomUUID()}")

    private fun tempOut(name: String): File {
        val dir = File(ctx.cacheDir, "backup_test_out").apply { mkdirs() }
        val file = File(dir, name)
        if (file.exists()) file.delete()
        return file
    }

    private fun serveFile(uri: Uri, file: File) {
        shadowOf(resolver).registerInputStreamSupplier(uri, Supplier<InputStream> { FileInputStream(file) })
    }

    private fun captureTo(uri: Uri, file: File) {
        shadowOf(resolver).registerOutputStreamSupplier(uri, Supplier<OutputStream> { FileOutputStream(file) })
    }

    private fun exportTo(uri: Uri, outFile: File): BackupManager.BackupResult {
        captureTo(uri, outFile)
        return runBlocking { BackupEngine(ctx).export(uri) }
    }

    private fun restoreFrom(file: File, mode: BackupManager.RestoreMode): BackupManager.RestoreResult {
        val uri = newUri()
        serveFile(uri, file)
        return runBlocking { BackupEngine(ctx).restore(uri, mode) }
    }

    private fun inspect(file: File): BackupManager.BackupPreview {
        val uri = newUri()
        serveFile(uri, file)
        return runBlocking { BackupEngine(ctx).inspect(uri) }
    }

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        ZonedDateTime.of(year, month, day, hour, 0, 0, 0, utc).toInstant().toEpochMilli()

    @Test
    fun exportIncludesReviewDeckAndHistoryAndInspectReportsThem() {
        ReviewDeckStore.addCard(
            ctx,
            lang = "th",
            word = "กิน",
            reading = "kin",
            gloss = "to eat",
            context = "ฉันกินข้าว",
            source = "manual",
            nowMs = t0,
        )
        ReviewDeckStore.grade(ctx, "th", "กิน", ReviewGrade.GOOD, t0)
        ReviewHistoryStore.record(ctx, ReviewGrade.GOOD, at(2026, 12, 28, 9))

        val out = tempOut("review-export.zip")
        val result = exportTo(newUri(), out)
        assertTrue(result.toString(), result is BackupManager.BackupResult.Success)
        val summary = (result as BackupManager.BackupResult.Success).summary
        assertTrue(summary.entries.contains("files/reader_study/review_deck.json"))
        assertTrue(summary.entries.contains("files/reader_study/review_history.json"))
        assertEquals(summary.entries.sorted(), summary.entries)

        ZipFile(out).use { zip ->
            val deckText = zip.getInputStream(zip.getEntry("files/reader_study/review_deck.json"))
                .use { it.readBytes().toString(Charsets.UTF_8) }
            val deck = JSONObject(deckText)
            assertEquals(ReviewDeckStore.FORMAT, deck.getString("format"))
            val card = deck.getJSONObject("langs").getJSONObject("th")
                .getJSONObject("cards").getJSONObject("th|กิน")
            assertEquals("to eat", card.getString("gloss"))
            assertEquals("kin", card.getString("reading"))
            assertEquals("REVIEW", card.getString("state"))
            assertEquals(t0 + dayMs, card.getLong("dueAt"))

            val historyText = zip.getInputStream(zip.getEntry("files/reader_study/review_history.json"))
                .use { it.readBytes().toString(Charsets.UTF_8) }
            val history = JSONObject(historyText)
            assertEquals(ReviewHistoryStore.FORMAT, history.getString("format"))
            assertEquals(1, history.getJSONObject("days").getJSONObject("2026-12-28").getInt("good"))
        }

        val preview = inspect(out)
        assertTrue(preview.error ?: "preview should be valid", preview.valid)
        assertEquals(BackupManager.FORMAT, preview.format)
        assertEquals(2, preview.counts["reader_study"])
    }

    @Test
    fun replaceRestoreBringsBackDeckScheduleAndHistoryAfterDataLoss() {
        ReviewDeckStore.addCard(
            ctx,
            lang = "th",
            word = "กิน",
            reading = "kin",
            gloss = "to eat",
            context = "ฉันกินข้าว",
            nowMs = t0,
        )
        val graded = ReviewDeckStore.grade(ctx, "th", "กิน", ReviewGrade.GOOD, t0)!!
        assertEquals(ReviewState.REVIEW, graded.state)
        assertEquals(1f, graded.intervalDays, 0f)
        val archivedCard = ReviewDeckStore.card(ctx, "th", "กิน")!!
        ReviewHistoryStore.record(ctx, ReviewGrade.GOOD, at(2026, 12, 27, 9))
        ReviewHistoryStore.record(ctx, ReviewGrade.EASY, at(2026, 12, 28, 9))

        val out = tempOut("review-roundtrip.zip")
        val exported = exportTo(newUri(), out)
        assertTrue(exported.toString(), exported is BackupManager.BackupResult.Success)
        val summary = (exported as BackupManager.BackupResult.Success).summary

        // Simulate a fresh install / data loss: everything local is gone.
        ReviewDeckStore.resetForTest(ctx)
        ReviewHistoryStore.resetForTest(ctx)
        File(root, "reader_study").deleteRecursively()
        assertNull(ReviewDeckStore.card(ctx, "th", "กิน"))

        val result = restoreFrom(out, BackupManager.RestoreMode.REPLACE)
        assertTrue(result.toString(), result is BackupManager.RestoreResult.Success)
        result as BackupManager.RestoreResult.Success
        assertEquals(summary.fileCount, result.restored)
        assertEquals(0, result.skipped)

        // The deck and its schedule are back, byte-for-byte equivalent fields.
        val restored = ReviewDeckStore.card(ctx, "th", "กิน")
        assertNotNull(restored)
        assertEquals(archivedCard, restored)
        assertEquals(t0 + dayMs, restored!!.dueAt)
        assertEquals(ReviewState.REVIEW, restored.state)
        assertEquals(ReviewGrade.GOOD, restored.lastGrade)
        assertEquals(1, ReviewDeckStore.totalCount(ctx, "th"))
        assertEquals(0, ReviewDeckStore.dueCount(ctx, "th", t0 + dayMs - 1))
        assertEquals(1, ReviewDeckStore.dueCount(ctx, "th", t0 + dayMs))

        // History came back too, including the two-day streak.
        val stats = ReviewHistoryStore.summary(ctx, at(2026, 12, 28, 23))
        assertEquals(2, stats.currentStreakDays)
        assertEquals(1, stats.todayReviewed)
        assertEquals(2, stats.totalReviewed)
    }

    @Test
    fun mergeAddsMissingCardsUsesNewerUpdatedAtAndRestoresMissingHistory() {
        // Archive contents: A graded at t0, B added at t0, D added at t0 + 5000.
        ReviewDeckStore.addCard(ctx, "th", "กิน", gloss = "to eat", nowMs = t0)
        ReviewDeckStore.grade(ctx, "th", "กิน", ReviewGrade.GOOD, t0)
        ReviewDeckStore.addCard(ctx, "th", "ดื่ม", gloss = "to drink", nowMs = t0)
        ReviewDeckStore.addCard(ctx, "th", "นอน", gloss = "to sleep (archived)", nowMs = t0 + 5_000L)
        ReviewHistoryStore.record(ctx, ReviewGrade.GOOD, at(2026, 12, 28, 9))

        val out = tempOut("review-merge.zip")
        val exported = exportTo(newUri(), out)
        assertTrue(exported.toString(), exported is BackupManager.BackupResult.Success)
        val summary = (exported as BackupManager.BackupResult.Success).summary

        // Local state: A edited later (newer -> wins), D added earlier (older -> archived wins),
        // C only local. History file is missing locally.
        ReviewDeckStore.resetForTest(ctx)
        ReviewHistoryStore.resetForTest(ctx)
        ReviewDeckStore.addCard(ctx, "th", "กิน", gloss = "to eat (local)", nowMs = t0 + 1_000L)
        ReviewDeckStore.addCard(ctx, "th", "นอน", gloss = "to sleep (local)", nowMs = t0)
        ReviewDeckStore.addCard(ctx, "th", "เดิน", gloss = "to walk", nowMs = t0)
        assertFalse(ReviewHistoryStore.fileFor(ctx).isFile)

        val result = restoreFrom(out, BackupManager.RestoreMode.MERGE)
        assertTrue(result.toString(), result is BackupManager.RestoreResult.Success)
        result as BackupManager.RestoreResult.Success
        assertEquals(summary.fileCount, result.restored + result.skipped)
        assertTrue("restored=${result.restored}", result.restored >= 2)

        // A: local newer edit was kept.
        assertEquals("to eat (local)", ReviewDeckStore.card(ctx, "th", "กิน")!!.gloss)
        assertEquals(t0 + 1_000L, ReviewDeckStore.card(ctx, "th", "กิน")!!.updatedAt)
        // B: missing card was added from the archive.
        assertEquals("to drink", ReviewDeckStore.card(ctx, "th", "ดื่ม")!!.gloss)
        // D: archived copy was strictly newer, so it replaced local content.
        assertEquals("to sleep (archived)", ReviewDeckStore.card(ctx, "th", "นอน")!!.gloss)
        // C: local-only card untouched.
        assertEquals("to walk", ReviewDeckStore.card(ctx, "th", "เดิน")!!.gloss)
        assertEquals(4, ReviewDeckStore.totalCount(ctx, "th"))

        // History had no local file, so it was restored by the missing-file rule.
        val stats = ReviewHistoryStore.summary(ctx, at(2026, 12, 28, 23))
        assertEquals(1, stats.todayReviewed)
        assertEquals(1, stats.currentStreakDays)
    }

    @Test
    fun mergeKeepsLocalHistoryWhenPresentAndTouched() {
        ReviewDeckStore.addCard(ctx, "ja", "猫", gloss = "cat", nowMs = t0)
        ReviewHistoryStore.record(ctx, ReviewGrade.GOOD, at(2026, 12, 28, 9))
        val out = tempOut("review-history-merge.zip")
        assertTrue(exportTo(newUri(), out) is BackupManager.BackupResult.Success)

        // Local history now has different totals for the same day.
        ReviewHistoryStore.resetForTest(ctx)
        ReviewHistoryStore.record(ctx, ReviewGrade.AGAIN, at(2026, 12, 28, 10))
        ReviewHistoryStore.record(ctx, ReviewGrade.AGAIN, at(2026, 12, 28, 11))
        val result = restoreFrom(out, BackupManager.RestoreMode.MERGE)
        assertTrue(result.toString(), result is BackupManager.RestoreResult.Success)
        val stats = ReviewHistoryStore.summary(ctx, at(2026, 12, 28, 23))
        // No merge semantic for history: existing file wins, 2 local reviews stay.
        assertEquals(2, stats.todayReviewed)
    }

    @Test
    fun damagedReviewDeckInArchiveIsRejectedWithoutTouchingCurrentDeck() {
        ReviewDeckStore.addCard(ctx, "ja", "猫", gloss = "local cat", nowMs = t0)
        val before = ReviewDeckStore.fileFor(ctx).readBytes()

        val manifest = JSONObject()
            .put("kind", "huabi-lens-backup")
            .put("format", BackupManager.FORMAT)
            .put("createdAt", 1_700_000_000_000L)
            .put("appVersion", "test")
            .put("counts", JSONObject())
            .put("entries", JSONArray().put("files/reader_study/review_deck.json"))
            .toString()
            .toByteArray(Charsets.UTF_8)
        val badDeck = """{"format":"wrong-format","version":1,"langs":{}}""".toByteArray(Charsets.UTF_8)
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(manifest)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("files/reader_study/review_deck.json"))
            zos.write(badDeck)
            zos.closeEntry()
        }
        val file = tempOut("bad-review-deck.zip").apply { writeBytes(bytes.toByteArray()) }
        val preview = inspect(file)
        assertTrue(preview.valid)

        val result = restoreFrom(file, BackupManager.RestoreMode.REPLACE)
        assertTrue(result is BackupManager.RestoreResult.Failure)
        assertTrue((result as BackupManager.RestoreResult.Failure).message.contains("damaged"))
        // Existing deck file is unchanged and still loads.
        assertTrue(before.contentEquals(ReviewDeckStore.fileFor(ctx).readBytes()))
        assertEquals("local cat", ReviewDeckStore.card(ctx, "ja", "猫")!!.gloss)
    }
}
