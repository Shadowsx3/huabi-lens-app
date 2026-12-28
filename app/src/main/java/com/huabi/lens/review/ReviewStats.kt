package com.huabi.lens.review

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.huabi.lens.reader.study.StudyIo
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/** Grade tally for one local calendar day; [day] is an ISO date ("2026-12-28"). */
data class ReviewDayCount(
    val day: String,
    val again: Int = 0,
    val hard: Int = 0,
    val good: Int = 0,
    val easy: Int = 0,
) {
    val reviewed: Int get() = again + hard + good + easy

    fun plus(grade: ReviewGrade): ReviewDayCount = when (grade) {
        ReviewGrade.AGAIN -> copy(again = again + 1)
        ReviewGrade.HARD -> copy(hard = hard + 1)
        ReviewGrade.GOOD -> copy(good = good + 1)
        ReviewGrade.EASY -> copy(easy = easy + 1)
    }
}

/**
 * Deck-level study stats as of a clock. A day is active when at least one card
 * was graded on it. [currentStreakDays] counts consecutive active days ending
 * today, or ending yesterday when today has no review yet, so an unfinished
 * day does not look broken.
 */
data class ReviewStatsSummary(
    val todayReviewed: Int = 0,
    val currentStreakDays: Int = 0,
    val longestStreakDays: Int = 0,
    val totalReviewed: Int = 0,
    val activeDays: Int = 0,
)

/** Tally of the self-grades given during one flashcard session. */
data class ReviewSessionSummary(
    val again: Int = 0,
    val hard: Int = 0,
    val good: Int = 0,
    val easy: Int = 0,
) {
    val total: Int get() = again + hard + good + easy

    /** Cards graded Hard, Good or Easy (anything except Again). */
    val recalled: Int get() = hard + good + easy

    /** Share of reviewed cards not graded Again, 0..100 (0 for an empty session). */
    val recalledPercent: Int
        get() = if (total == 0) 0 else ((recalled * 100f) / total).roundToInt().coerceIn(0, 100)

    fun plus(grade: ReviewGrade): ReviewSessionSummary = when (grade) {
        ReviewGrade.AGAIN -> copy(again = again + 1)
        ReviewGrade.HARD -> copy(hard = hard + 1)
        ReviewGrade.GOOD -> copy(good = good + 1)
        ReviewGrade.EASY -> copy(easy = easy + 1)
    }

    companion object {
        fun fromGrades(grades: Iterable<ReviewGrade>): ReviewSessionSummary =
            grades.fold(ReviewSessionSummary()) { acc, grade -> acc.plus(grade) }
    }
}

/**
 * Pure review-history math shared by [ReviewHistoryStore] and tests. Days are
 * keyed by local calendar date so a review at 23:59 and one at 00:01 land on
 * different days, matching how learners think about a daily streak.
 */
object ReviewHistory {
    /** Bound on stored daily buckets; about two years of history. */
    const val MAX_DAYS = 730

    fun dayKey(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(epochMs.coerceAtLeast(0L)).atZone(zone).toLocalDate().toString()

    /** Returns a new day map with one more review of [grade] on [nowMs]'s local day. */
    fun record(
        days: Map<String, ReviewDayCount>,
        grade: ReviewGrade,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Map<String, ReviewDayCount> {
        val key = dayKey(nowMs, zone)
        val updated = LinkedHashMap<String, ReviewDayCount>(days)
        updated[key] = (updated[key] ?: ReviewDayCount(key)).plus(grade)
        if (updated.size <= MAX_DAYS) return updated
        val sorted = TreeMap<String, ReviewDayCount>()
        sorted.putAll(updated)
        while (sorted.size > MAX_DAYS) sorted.pollFirstEntry()
        val out = LinkedHashMap<String, ReviewDayCount>()
        for ((k, v) in sorted) out[k] = v
        return out
    }

    /** Today's count, current/longest streak and totals for [days] at [nowMs]. */
    fun summarize(
        days: Map<String, ReviewDayCount>,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ReviewStatsSummary {
        val active = LinkedHashMap<String, ReviewDayCount>()
        for ((key, count) in days) {
            if (count.reviewed <= 0) continue
            val parsed = runCatching { LocalDate.parse(key) }.getOrNull() ?: continue
            active[parsed.toString()] = count
        }
        val today = Instant.ofEpochMilli(nowMs.coerceAtLeast(0L)).atZone(zone).toLocalDate()
        val todayKey = today.toString()
        val activeDates = HashSet<LocalDate>()
        for (key in active.keys) {
            val parsed = runCatching { LocalDate.parse(key) }.getOrNull()
            if (parsed != null) activeDates.add(parsed)
        }
        var cursor = if (today in activeDates) today else today.minusDays(1)
        var current = 0
        while (cursor in activeDates) {
            current++
            cursor = cursor.minusDays(1)
        }
        var longest = 0
        var run = 0
        var previous: LocalDate? = null
        for (date in activeDates.sorted()) {
            run = if (previous != null && previous.plusDays(1) == date) run + 1 else 1
            if (run > longest) longest = run
            previous = date
        }
        return ReviewStatsSummary(
            todayReviewed = active[todayKey]?.reviewed ?: 0,
            currentStreakDays = current,
            longestStreakDays = maxOf(longest, current),
            totalReviewed = active.values.sumOf { it.reviewed },
            activeDays = activeDates.size,
        )
    }
}

/**
 * Local, offline review history persisted under
 * `filesDir/reader_study/review_history.json` through the same atomic writes
 * and tolerant loads as the other study stores. Only daily grade tallies are
 * kept (no words, contexts or timestamps beyond the day key). Failures to
 * write never break the review session; callers may treat [record] as
 * best-effort.
 */
object ReviewHistoryStore {

    const val FORMAT = "huabi-review-history"
    const val VERSION = 1
    const val FILE_NAME = "review_history.json"

    /** Injectable time zone used to cut reviews into local days. */
    @Volatile
    var zoneId: ZoneId = ZoneId.systemDefault()

    private val books = ConcurrentHashMap<String, ReviewHistoryBook>()

    fun fileFor(ctx: Context): File = StudyIo.file(ctx, FILE_NAME)

    private fun book(ctx: Context): ReviewHistoryBook {
        val file = fileFor(ctx)
        val key = file.absolutePath
        books[key]?.let { return it }
        synchronized(books) {
            books[key]?.let { return it }
            val loaded = ReviewHistoryBook()
            val text = StudyIo.readText(file)
            if (text != null) runCatching { loaded.importJson(text) }
            books[key] = loaded
            return loaded
        }
    }

    /** Records one graded card for today's local day and persists the tally. */
    fun record(
        ctx: Context,
        grade: ReviewGrade,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewDayCount {
        val b = book(ctx)
        val zone = zoneId
        synchronized(b) {
            val day = b.record(grade, nowMs, zone)
            StudyIo.writeTextAtomic(fileFor(ctx), b.toJson())
            return day
        }
    }

    /** Today's reviewed count plus current/longest streak as of [nowMs]. */
    fun summary(
        ctx: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewStatsSummary {
        val b = book(ctx)
        val zone = zoneId
        synchronized(b) { return b.summary(nowMs, zone) }
    }

    /** Drops cached history so the next call reloads from disk. */
    @VisibleForTesting
    fun clearMemoryForTest() {
        books.clear()
    }

    /** Called by the local backup centre after a restore replaced the JSON. */
    fun invalidateCacheForRestore() {
        books.clear()
    }

    /** Drops the cached history and deletes its JSON file. */
    @VisibleForTesting
    fun resetForTest(ctx: Context) {
        val file = fileFor(ctx)
        books.remove(file.absolutePath)
        StudyIo.delete(file)
    }
}

/** Pure in-memory day tallies with tolerant JSON import and bounded size. */
internal class ReviewHistoryBook {
    private val days = TreeMap<String, ReviewDayCount>()

    fun record(grade: ReviewGrade, nowMs: Long, zone: ZoneId): ReviewDayCount {
        val key = ReviewHistory.dayKey(nowMs, zone)
        val next = (days[key] ?: ReviewDayCount(key)).plus(grade)
        days[key] = next
        while (days.size > ReviewHistory.MAX_DAYS) days.pollFirstEntry()
        return next
    }

    fun summary(nowMs: Long, zone: ZoneId): ReviewStatsSummary =
        ReviewHistory.summarize(days, nowMs, zone)

    fun toJson(): String {
        val daysObj = JSONObject()
        for (d in days.values) {
            val o = JSONObject()
            o.put("again", d.again)
            o.put("hard", d.hard)
            o.put("good", d.good)
            o.put("easy", d.easy)
            daysObj.put(d.day, o)
        }
        return JSONObject()
            .put("format", ReviewHistoryStore.FORMAT)
            .put("version", ReviewHistoryStore.VERSION)
            .put("days", daysObj)
            .toString()
    }

    /** Tolerant load: bad JSON/format keeps the empty history, bad days are skipped. */
    fun importJson(text: String) {
        val root = StudyIo.parseObject(text) ?: return
        if (root.optString("format", "") != ReviewHistoryStore.FORMAT) return
        val daysObj = root.optJSONObject("days") ?: return
        val keys = daysObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val date = runCatching { LocalDate.parse(key) }.getOrNull() ?: continue
            val obj = daysObj.optJSONObject(key) ?: continue
            val day = ReviewDayCount(
                day = date.toString(),
                again = obj.optInt("again", 0).coerceAtLeast(0),
                hard = obj.optInt("hard", 0).coerceAtLeast(0),
                good = obj.optInt("good", 0).coerceAtLeast(0),
                easy = obj.optInt("easy", 0).coerceAtLeast(0),
            )
            if (day.reviewed > 0) days[day.day] = day
        }
        while (days.size > ReviewHistory.MAX_DAYS) days.pollFirstEntry()
    }
}
