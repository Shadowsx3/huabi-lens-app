package com.huabi.lens.reader.study

import android.content.Context
import androidx.annotation.VisibleForTesting
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * One completed reading session. [format] is a short free-form label such as
 * "epub", "pdf", "manga" or "text". [durationMs] is [endedAt] - [startedAt],
 * never negative.
 */
data class ReadingSession(
    val id: String,
    val bookId: String,
    val format: String,
    val startedAt: Long,
    val endedAt: Long,
    val pagesRead: Int,
    val wordsLookedUp: Int,
) {
    val durationMs: Long get() = (endedAt - startedAt).coerceAtLeast(0L)
}

/** Aggregated numbers for one local calendar day; [minutes] is whole minutes. */
data class DailyReadingStat(
    val date: String,
    val millis: Long = 0L,
    val pages: Int = 0,
    val wordsLookedUp: Int = 0,
    val sessions: Int = 0,
) {
    val minutes: Int get() = (millis / 60_000L).toInt()
    val isActive: Boolean get() = sessions > 0
}

/**
 * Snapshot returned by [ReadingStatsStore.summary]. [last30Days] always has
 * 30 buckets, oldest first, ending with [generatedAtMs]'s local day.
 *
 * Streak rule: a day is active when it has at least one recorded session.
 * [currentStreakDays] counts consecutive active days ending today, or ending
 * yesterday when today has no session yet (so a streak does not look broken
 * before the learner reads today). [longestStreakDays] is the longest run of
 * consecutive active days ever recorded.
 */
data class ReadingStatsSummary(
    val totalMillis: Long = 0L,
    val totalMinutes: Int = 0,
    val totalPages: Int = 0,
    val totalWordsLookedUp: Int = 0,
    val totalSessions: Int = 0,
    val books: Int = 0,
    val activeDays: Int = 0,
    val currentStreakDays: Int = 0,
    val longestStreakDays: Int = 0,
    val todayMillis: Long = 0L,
    val todayMinutes: Int = 0,
    val todayPages: Int = 0,
    val last30Days: List<DailyReadingStat> = emptyList(),
    val generatedAtMs: Long = 0L,
)

/**
 * Reading session statistics persisted under
 * `filesDir/reader_study/reading_stats.json`.
 *
 * Sessions are bucketed into local calendar days using [zoneId] at record
 * time; the day of [ReadingSession.startedAt] owns the session. Only the most
 * recent [MAX_RECENT_SESSIONS] raw sessions are kept, but daily aggregates and
 * the per-book summary are kept for every day, so totals and streaks stay
 * correct for any range while storage stays bounded.
 *
 * Clock and zone are injectable for tests: assign [clock] and [zoneId], or
 * use [resetClockForTest] afterwards. [recordSession] and [summary] read them
 * at call time.
 */
object ReadingStatsStore {

    const val FORMAT = "huabi-reader-stats"
    const val VERSION = 1
    const val FILE_NAME = "reading_stats.json"

    const val MAX_RECENT_SESSIONS = 1_000
    const val MAX_SESSION_MILLIS = 12L * 60L * 60L * 1_000L
    const val STREAK_WINDOW_DAYS = 30

    /** Injectable wall clock in epoch milliseconds. */
    @Volatile
    var clock: () -> Long = { System.currentTimeMillis() }

    /** Injectable time zone used to cut days into buckets and to find "today". */
    @Volatile
    var zoneId: ZoneId = ZoneId.systemDefault()

    private val books = ConcurrentHashMap<String, StatsBook>()

    fun fileFor(ctx: Context): File = StudyIo.file(ctx, FILE_NAME)

    private fun book(ctx: Context): StatsBook {
        val file = fileFor(ctx)
        val key = file.absolutePath
        books[key]?.let { return it }
        synchronized(books) {
            books[key]?.let { return it }
            val loaded = StatsBook()
            val text = StudyIo.readText(file)
            if (text != null) runCatching { loaded.loadJson(text) }
            books[key] = loaded
            return loaded
        }
    }

    private fun persist(ctx: Context, book: StatsBook) {
        StudyIo.writeTextAtomic(fileFor(ctx), book.toJson())
    }

    /**
     * Records one reading session and returns it with its assigned id.
     * [endedAt] defaults to [clock] at call time. [startedAt] and [endedAt]
     * are clamped to 0 and to `endedAt >= startedAt`; a single session counts
     * for at most [MAX_SESSION_MILLIS] (12 hours). Negative page or lookup
     * counts are clamped to 0. A blank [bookId] is stored as "unknown".
     */
    fun recordSession(
        ctx: Context,
        bookId: String,
        format: String,
        startedAt: Long,
        endedAt: Long = clock(),
        pagesRead: Int = 0,
        wordsLookedUp: Int = 0,
    ): ReadingSession {
        val b = book(ctx)
        val zone = zoneId
        synchronized(b) {
            val session = b.recordSession(
                rawBookId = bookId,
                rawFormat = format,
                startedAt = startedAt,
                endedAt = endedAt,
                pagesRead = pagesRead,
                wordsLookedUp = wordsLookedUp,
                zone = zone,
                maxSessionMillis = MAX_SESSION_MILLIS,
            )
            persist(ctx, b)
            return session
        }
    }

    /** Totals, streak, today and last-30-day buckets as of [nowMs] in [zone]. */
    fun summary(
        ctx: Context,
        nowMs: Long = clock(),
        zone: ZoneId = zoneId,
    ): ReadingStatsSummary {
        val b = book(ctx)
        synchronized(b) { return b.summary(nowMs, zone) }
    }

    /** Alias of [summary] for callers that prefer the getter name. */
    fun getSummary(
        ctx: Context,
        nowMs: Long = clock(),
        zone: ZoneId = zoneId,
    ): ReadingStatsSummary = summary(ctx, nowMs, zone)

    /** Most recently recorded sessions first, capped at [limit]. */
    fun recentSessions(ctx: Context, limit: Int = 50): List<ReadingSession> {
        val b = book(ctx)
        synchronized(b) { return b.recentSessions(limit) }
    }

    /** JSON dump of the stored aggregates and recent sessions (backup/debug and persistence tests). */
    fun exportJson(ctx: Context): String {
        val b = book(ctx)
        synchronized(b) { return b.toJson() }
    }

    /** Restores the default wall clock and time zone. */
    @VisibleForTesting
    fun resetClockForTest() {
        clock = { System.currentTimeMillis() }
        zoneId = ZoneId.systemDefault()
    }

    /** Drops in-memory books so the next call reloads from disk (simulated process restart). */
    @VisibleForTesting
    fun clearMemoryForTest() {
        books.clear()
    }

    /**
     * Drops in-memory books so the next call reloads the file from disk.
     * Called by the local backup centre after a restore replaced the JSON.
     */
    fun invalidateCacheForRestore() {
        books.clear()
    }

    /** Drops the in-memory book and deletes its JSON file. */
    @VisibleForTesting
    fun resetForTest(ctx: Context) {
        val file = fileFor(ctx)
        books.remove(file.absolutePath)
        StudyIo.delete(file)
    }
}

/**
 * Pure in-memory statistics book. Android-free so session aggregation,
 * buckets and streaks can be tested directly.
 */
internal class StatsBook(
    maxRecentSessions: Int = ReadingStatsStore.MAX_RECENT_SESSIONS,
) {
    internal data class DayBucket(
        var millis: Long = 0L,
        var pages: Int = 0,
        var wordsLookedUp: Int = 0,
        var sessions: Int = 0,
    )

    internal data class BookStat(
        var lastReadAt: Long = 0L,
        var millis: Long = 0L,
        var pages: Int = 0,
        var sessions: Int = 0,
    )

    private val sessionCap: Int = maxRecentSessions.coerceAtLeast(0)
    private var nextSeq: Long = 1L
    private val days: MutableMap<String, DayBucket> = LinkedHashMap()
    private val books: MutableMap<String, BookStat> = LinkedHashMap()
    private val recent: MutableList<ReadingSession> = ArrayList()

    fun recordSession(
        rawBookId: String,
        rawFormat: String,
        startedAt: Long,
        endedAt: Long,
        pagesRead: Int,
        wordsLookedUp: Int,
        zone: ZoneId,
        maxSessionMillis: Long = ReadingStatsStore.MAX_SESSION_MILLIS,
    ): ReadingSession {
        val bookId = StudyIo.normalizeToken(rawBookId, 128).ifEmpty { "unknown" }
        val format = StudyIo.normalizeToken(rawFormat, 24).lowercase(Locale.ROOT).ifEmpty { "unknown" }
        val start = startedAt.coerceAtLeast(0L)
        val end = endedAt.coerceAtLeast(start)
        val duration = (end - start).coerceAtMost(maxSessionMillis.coerceAtLeast(0L))
        val pages = pagesRead.coerceAtLeast(0)
        val lookups = wordsLookedUp.coerceAtLeast(0)
        val seq = nextSeq++
        val session = ReadingSession(
            id = "s$seq",
            bookId = bookId,
            format = format,
            startedAt = start,
            endedAt = end,
            pagesRead = pages,
            wordsLookedUp = lookups,
        )
        val date = dayKey(start, zone)
        val bucket = days.getOrPut(date) { DayBucket() }
        bucket.millis += duration
        bucket.pages += pages
        bucket.wordsLookedUp += lookups
        bucket.sessions += 1
        val bookStat = books.getOrPut(bookId) { BookStat() }
        bookStat.lastReadAt = maxOf(bookStat.lastReadAt, end)
        bookStat.millis += duration
        bookStat.pages += pages
        bookStat.sessions += 1
        recent.add(session)
        while (recent.size > sessionCap) recent.removeAt(0)
        return session
    }

    fun recentSessions(limit: Int): List<ReadingSession> {
        val count = limit.coerceAtLeast(0)
        if (count == 0) return emptyList()
        val out = ArrayList<ReadingSession>(minOf(count, recent.size))
        var i = recent.size - 1
        while (i >= 0 && out.size < count) {
            out.add(recent[i])
            i--
        }
        return out
    }

    fun summary(nowMs: Long, zone: ZoneId): ReadingStatsSummary {
        val today = Instant.ofEpochMilli(nowMs.coerceAtLeast(0L)).atZone(zone).toLocalDate()
        var totalMillis = 0L
        var totalPages = 0
        var totalLookups = 0
        var totalSessions = 0
        val active = HashSet<LocalDate>()
        for ((dateKey, bucket) in days) {
            totalMillis += bucket.millis
            totalPages += bucket.pages
            totalLookups += bucket.wordsLookedUp
            totalSessions += bucket.sessions
            if (bucket.sessions > 0) {
                val parsed = runCatching { LocalDate.parse(dateKey) }.getOrNull()
                if (parsed != null) active.add(parsed)
            }
        }
        var current = 0
        var cursor = if (active.contains(today)) today else today.minusDays(1)
        while (active.contains(cursor)) {
            current++
            cursor = cursor.minusDays(1)
        }
        var longest = 0
        var run = 0
        var previous: LocalDate? = null
        for (date in active.sorted()) {
            run = if (previous != null && previous.plusDays(1) == date) run + 1 else 1
            if (run > longest) longest = run
            previous = date
        }
        val buckets = ArrayList<DailyReadingStat>(ReadingStatsStore.STREAK_WINDOW_DAYS)
        for (offset in ReadingStatsStore.STREAK_WINDOW_DAYS - 1 downTo 0) {
            val date = today.minusDays(offset.toLong())
            val key = date.toString()
            val bucket = days[key]
            buckets.add(
                DailyReadingStat(
                    date = key,
                    millis = bucket?.millis ?: 0L,
                    pages = bucket?.pages ?: 0,
                    wordsLookedUp = bucket?.wordsLookedUp ?: 0,
                    sessions = bucket?.sessions ?: 0,
                )
            )
        }
        val todayBucket = days[today.toString()]
        return ReadingStatsSummary(
            totalMillis = totalMillis,
            totalMinutes = (totalMillis / 60_000L).toInt(),
            totalPages = totalPages,
            totalWordsLookedUp = totalLookups,
            totalSessions = totalSessions,
            books = books.size,
            activeDays = active.size,
            currentStreakDays = current,
            longestStreakDays = longest,
            todayMillis = todayBucket?.millis ?: 0L,
            todayMinutes = ((todayBucket?.millis ?: 0L) / 60_000L).toInt(),
            todayPages = todayBucket?.pages ?: 0,
            last30Days = buckets,
            generatedAtMs = nowMs,
        )
    }

    fun toJson(): String {
        val root = JSONObject()
        root.put("format", ReadingStatsStore.FORMAT)
        root.put("version", ReadingStatsStore.VERSION)
        root.put("nextSeq", nextSeq)
        val daysObj = JSONObject()
        for ((key, bucket) in days) {
            daysObj.put(
                key,
                JSONObject()
                    .put("millis", bucket.millis)
                    .put("pages", bucket.pages)
                    .put("wordsLookedUp", bucket.wordsLookedUp)
                    .put("sessions", bucket.sessions)
            )
        }
        root.put("days", daysObj)
        val booksObj = JSONObject()
        for ((key, stat) in books) {
            booksObj.put(
                key,
                JSONObject()
                    .put("lastReadAt", stat.lastReadAt)
                    .put("millis", stat.millis)
                    .put("pages", stat.pages)
                    .put("sessions", stat.sessions)
            )
        }
        root.put("books", booksObj)
        val sessionsArr = JSONArray()
        for (s in recent) {
            sessionsArr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("bookId", s.bookId)
                    .put("format", s.format)
                    .put("startedAt", s.startedAt)
                    .put("endedAt", s.endedAt)
                    .put("pagesRead", s.pagesRead)
                    .put("wordsLookedUp", s.wordsLookedUp)
            )
        }
        root.put("sessions", sessionsArr)
        return root.toString()
    }

    fun loadJson(text: String) {
        val root = StudyIo.parseObject(text) ?: return
        days.clear()
        books.clear()
        recent.clear()
        var maxSeq = 0L
        var storedSeq = root.optLong("nextSeq", 1L).coerceAtLeast(1L)
        root.optJSONObject("days")?.let { daysObj ->
            val keys = daysObj.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                val parsed = runCatching { LocalDate.parse(rawKey) }.getOrNull() ?: continue
                val o = daysObj.optJSONObject(rawKey) ?: continue
                val bucket = DayBucket(
                    millis = o.optLong("millis", 0L).coerceAtLeast(0L),
                    pages = o.optInt("pages", 0).coerceAtLeast(0),
                    wordsLookedUp = o.optInt("wordsLookedUp", 0).coerceAtLeast(0),
                    sessions = o.optInt("sessions", 0).coerceAtLeast(0),
                )
                if (bucket.sessions > 0 || bucket.millis > 0L || bucket.pages > 0) {
                    days[parsed.toString()] = bucket
                }
            }
        }
        root.optJSONObject("books")?.let { booksObj ->
            val keys = booksObj.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                val id = StudyIo.normalizeToken(rawKey, 128)
                if (id.isEmpty()) continue
                val o = booksObj.optJSONObject(rawKey) ?: continue
                books[id] = BookStat(
                    lastReadAt = o.optLong("lastReadAt", 0L).coerceAtLeast(0L),
                    millis = o.optLong("millis", 0L).coerceAtLeast(0L),
                    pages = o.optInt("pages", 0).coerceAtLeast(0),
                    sessions = o.optInt("sessions", 0).coerceAtLeast(0),
                )
            }
        }
        root.optJSONArray("sessions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = StudyIo.normalizeToken(o.optString("id", ""), 32)
                if (id.isEmpty()) continue
                val startedAt = o.optLong("startedAt", 0L).coerceAtLeast(0L)
                val endedAt = o.optLong("endedAt", startedAt).coerceAtLeast(startedAt)
                val pageCount = o.optInt("pagesRead", 0).coerceAtLeast(0)
                val lookups = o.optInt("wordsLookedUp", 0).coerceAtLeast(0)
                val parsedSeq = if (id.startsWith("s")) id.substring(1).toLongOrNull() ?: 0L else 0L
                if (parsedSeq > maxSeq) maxSeq = parsedSeq
                recent.add(
                    ReadingSession(
                        id = id,
                        bookId = StudyIo.normalizeToken(o.optString("bookId", ""), 128).ifEmpty { "unknown" },
                        format = StudyIo.normalizeToken(o.optString("format", ""), 24).lowercase(Locale.ROOT)
                            .ifEmpty { "unknown" },
                        startedAt = startedAt,
                        endedAt = endedAt,
                        pagesRead = pageCount,
                        wordsLookedUp = lookups,
                    )
                )
            }
        }
        nextSeq = maxOf(storedSeq, maxSeq + 1, 1L)
        if (sessionCap == 0) {
            recent.clear()
        } else {
            while (recent.size > sessionCap) recent.removeAt(0)
        }
    }

    private fun dayKey(epochMs: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(epochMs.coerceAtLeast(0L)).atZone(zone).toLocalDate().toString()
}
