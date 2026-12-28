package com.huabi.lens.review

import com.huabi.lens.Prefs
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

/** Tests for explicit card-content editing, cache invalidation and clearing fields. */
@RunWith(RobolectricTestRunner::class)
class ReviewDeckStoreContentTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val t0 = 1_700_000_000_000L
    private val day = ReviewScheduler.DAY_MS

    @Before
    fun setUp() {
        ReviewDeckStore.resetForTest(ctx)
        Prefs(ctx).reviewFsrsEnabled = false
    }

    @After
    fun tearDown() {
        ReviewDeckStore.resetForTest(ctx)
        Prefs(ctx).reviewFsrsEnabled = true
    }

    @Test
    fun updateContentClearsBlankFieldsAndKeepsSchedule() {
        val card = ReviewDeckStore.addCard(
            ctx,
            lang = "th",
            word = "กิน",
            reading = "kin",
            gloss = "to eat",
            context = "ฉันกินข้าว",
            source = "manual",
            nowMs = t0,
        )!!
        val graded = ReviewDeckStore.gradeById(ctx, card.id, ReviewGrade.GOOD, t0)!!
        assertEquals(ReviewState.REVIEW, graded.state)
        val dueAt = graded.dueAt
        assertEquals(t0 + day, dueAt)

        val edited = ReviewDeckStore.updateContent(
            ctx,
            lang = "th",
            word = "กิน",
            reading = "",
            gloss = "to consume",
            context = "",
            nowMs = t0 + 5_000L,
        )!!
        assertEquals("to consume", edited.gloss)
        assertEquals("", edited.reading)
        assertEquals("", edited.context)
        // Scheduling fields are untouched; only content and updatedAt change.
        assertEquals(graded.state, edited.state)
        assertEquals(graded.dueAt, dueAt)
        assertEquals(graded.intervalDays, edited.intervalDays)
        assertEquals(graded.ease, edited.ease)
        assertEquals(graded.repetitions, edited.repetitions)
        assertEquals(graded.lastReviewedAt, edited.lastReviewedAt)
        assertEquals(graded.lastGrade, edited.lastGrade)
        assertEquals(t0, edited.createdAt)
        assertEquals(t0 + 5_000L, edited.updatedAt)

        // Null arguments leave fields alone.
        val unchanged = ReviewDeckStore.updateContent(
            ctx,
            lang = "th",
            word = "กิน",
            gloss = "to eat",
            nowMs = t0 + 6_000L,
        )!!
        assertEquals("to eat", unchanged.gloss)
        assertEquals("", unchanged.reading)
        assertEquals("", unchanged.context)
        assertEquals(t0 + 6_000L, unchanged.updatedAt)

        // Re-saving identical content is a no-op and keeps updatedAt.
        val noop = ReviewDeckStore.updateContent(
            ctx,
            lang = "th",
            word = "กิน",
            reading = "",
            gloss = "to eat",
            context = "",
            nowMs = t0 + 9_000L,
        )!!
        assertEquals(t0 + 6_000L, noop.updatedAt)

        ReviewDeckStore.clearMemoryForTest()
        val reloaded = ReviewDeckStore.cardById(ctx, card.id)!!
        assertEquals("to eat", reloaded.gloss)
        assertEquals("", reloaded.reading)
        assertEquals("", reloaded.context)
        assertEquals(ReviewState.REVIEW, reloaded.state)
        assertEquals(dueAt, reloaded.dueAt)
    }

    @Test
    fun updateContentReturnsNullForMissingCardsAndSanitizesInput() {
        assertNull(
            ReviewDeckStore.updateContent(ctx, "ja", "ない", gloss = "none", nowMs = t0),
        )
        ReviewDeckStore.addCard(ctx, "ja", "猫", reading = "ねこ", gloss = "cat", nowMs = t0)
        val updated = ReviewDeckStore.updateContent(
            ctx,
            lang = "ja-JP",
            word = " 猫 ",
            reading = "  ねこ  ",
            gloss = "  a   cat  ",
            context = "  猫が  いる ",
            nowMs = t0 + 1L,
        )!!
        assertEquals("ねこ", updated.reading)
        assertEquals("a cat", updated.gloss)
        assertEquals("猫が いる", updated.context)
        assertNull(ReviewDeckStore.updateContent(ctx, "ja", "   ", gloss = "x"))
    }

    @Test
    fun invalidateCacheForRestoreReloadsDeckFromDisk() {
        ReviewDeckStore.addCard(ctx, "ar", "كتاب", gloss = "book", nowMs = t0)
        // Overwrite the file behind the store's back (as a backup restore does).
        val file = ReviewDeckStore.fileFor(ctx)
        val replacement = """{"format":"huabi-review-deck","version":1,"langs":{"ar":{"cards":{""" +
            """"ar|قلم":{"id":"ar|قلم","lang":"ar","word":"قلم","reading":"","gloss":"pen",""" +
            """"context":"","source":"manual","createdAt":1,"updatedAt":1,"dueAt":1,""" +
            """"intervalDays":0,"ease":2.5,"repetitions":0,"lapses":0,"state":"NEW",""" +
            """"suspended":false}}}}}"""
        file.writeText(replacement, Charsets.UTF_8)

        // Stale cache still shows the old card until invalidated.
        assertNotNull(ReviewDeckStore.card(ctx, "ar", "كتاب"))
        ReviewDeckStore.invalidateCacheForRestore()
        assertNull(ReviewDeckStore.card(ctx, "ar", "كتاب"))
        val restored = ReviewDeckStore.card(ctx, "ar", "قلم")
        assertNotNull(restored)
        assertEquals("pen", restored!!.gloss)
        assertTrue(ReviewDeckStore.fileFor(ctx).isFile)
        assertFalse(ReviewDeckStore.list(ctx, "ar").isEmpty())
    }
}
