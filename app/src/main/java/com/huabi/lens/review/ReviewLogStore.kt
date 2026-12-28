package com.huabi.lens.review

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.huabi.lens.fsrs.Rating
import com.huabi.lens.nativebridge.FsrsNative
import com.huabi.lens.reader.study.StudyIo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Result of fitting FSRS-7 weights from this device's review history. */
sealed interface OptimizeOutcome {
    /** Native optimizer returned a fitted 34-weight vector. */
    data class Optimized(
        val weights: DoubleArray,
        val reviews: Int,
        val cards: Int,
    ) : OptimizeOutcome

    /** History does not yet meet the optimizer's explicit minimums. */
    data class NotEnoughHistory(
        val reviews: Int,
        val cards: Int,
        val neededTrainable: Int = ReviewLogStore.MIN_TRAINABLE,
    ) : OptimizeOutcome
}

/** One recorded review event used to fit FSRS-7 weights. */
data class ReviewLogEvent(
    val cardId: String,
    val rating: Rating,
    val reviewedAtMs: Long,
    val elapsedDays: Double,
)

/**
 * Local, bounded FSRS-7 review-event log persisted at
 * `filesDir/reader_study/review_log.json`.
 *
 * Only what the weight optimizer needs is stored: card id, rating, timestamp
 * and elapsed fractional days. No words, sentences or context text. Writes are
 * best-effort and never break a review session. The native Rust optimizer
 * consumes per-card chronological sequences; when history is insufficient it
 * returns no weights (reported as [OptimizeOutcome.NotEnoughHistory], never a
 * silent substitute).
 */
object ReviewLogStore {

    const val FORMAT = "huabi-review-log"
    const val VERSION = 1
    const val FILE_NAME = "review_log.json"

    /** Matches the native optimizer guard (`min_events = 30` trainable events). */
    const val MIN_TRAINABLE: Int = 30

    /** Hard retention bounds mirrored from the native optimizer caps. */
    const val MAX_EVENTS: Int = 20_000
    const val MAX_CARDS: Int = 4_000

    private val books = ConcurrentHashMap<String, ReviewLogBook>()

    fun fileFor(ctx: Context): File = StudyIo.file(ctx, FILE_NAME)

    private fun book(ctx: Context): ReviewLogBook {
        val file = fileFor(ctx)
        val key = file.absolutePath
        books[key]?.let { return it }
        synchronized(books) {
            books[key]?.let { return it }
            val loaded = ReviewLogBook()
            val text = StudyIo.readText(file)
            if (text != null) runCatching { loaded.importJson(text) }
            books[key] = loaded
            return loaded
        }
    }

    /** Appends one graded review. Best-effort; storage failures are swallowed. */
    fun record(
        ctx: Context,
        cardId: String,
        rating: Rating,
        reviewedAtMs: Long,
        elapsedDays: Double,
    ) {
        if (cardId.isBlank() || !elapsedDays.isFinite() || elapsedDays < 0.0) return
        runCatching {
            val b = book(ctx)
            synchronized(b) {
                b.append(ReviewLogEvent(cardId, rating, reviewedAtMs.coerceAtLeast(0L), elapsedDays))
                StudyIo.writeTextAtomic(fileFor(ctx), b.toJson())
            }
        }
    }

    /**
     * Returns the stored events as per-card chronological sequences ready for
     * [FsrsNative.optimizeWeights]. Cards with no events are omitted; the
     * most recently active [MAX_CARDS] cards are kept.
     */
    fun sequences(ctx: Context): List<List<Pair<Double, Rating>>> {
        val b = book(ctx)
        val events = synchronized(b) { b.snapshot() }
        if (events.isEmpty()) return emptyList()
        val grouped = LinkedHashMap<String, MutableList<ReviewLogEvent>>()
        for (e in events) grouped.getOrPut(e.cardId) { ArrayList() }.add(e)
        val ordered = grouped.values
            .map { list -> list.sortedBy { it.reviewedAtMs } }
            .sortedByDescending { list -> list.last().reviewedAtMs }
            .take(MAX_CARDS)
        return ordered.map { list -> list.map { it.elapsedDays to it.rating } }
    }

    /** Reviews/cards counts available for the optimizer UI. */
    fun counts(ctx: Context): Pair<Int, Int> {
        val b = book(ctx)
        val events = synchronized(b) { b.snapshot() }
        return events.size to events.mapTo(HashSet()) { it.cardId }.size
    }

    /** Fits FSRS-7 weights with the native Rust optimizer, or reports insufficient history. */
    fun optimize(ctx: Context, maxEvaluations: Int = FsrsNative.DEFAULT_OPTIMIZER_EVALUATIONS): OptimizeOutcome {
        val sequences = sequences(ctx)
        val reviews = sequences.sumOf { it.size }
        val cards = sequences.size
        if (sequences.isEmpty()) {
            return OptimizeOutcome.NotEnoughHistory(reviews = reviews, cards = cards)
        }
        val fitted = FsrsNative.optimizeWeights(sequences, maxEvaluations) ?: return OptimizeOutcome.NotEnoughHistory(
            reviews = reviews,
            cards = cards,
        )
        return OptimizeOutcome.Optimized(weights = fitted, reviews = reviews, cards = cards)
    }

    /** Test hook: force a fresh load on next access. */
    @VisibleForTesting
    fun clearMemoryForTest() {
        books.clear()
    }

    /** Called by the local backup centre after a restore replaced the JSON. */
    fun invalidateCacheForRestore() {
        books.clear()
    }

    /** Test hook: drop cached log and delete its JSON file. */
    @VisibleForTesting
    fun resetForTest(ctx: Context) {
        val file = fileFor(ctx)
        books.remove(file.absolutePath)
        StudyIo.delete(file)
    }
}

/** Bounded in-memory event list with tolerant JSON import/export. */
internal class ReviewLogBook {
    private val events = ArrayList<ReviewLogEvent>()

    fun append(event: ReviewLogEvent) {
        events.add(event)
        if (events.size > ReviewLogStore.MAX_EVENTS) {
            val drop = events.size - ReviewLogStore.MAX_EVENTS
            events.subList(0, drop).clear()
        }
    }

    fun snapshot(): List<ReviewLogEvent> = ArrayList(events)

    fun toJson(): String {
        val out = JSONArray()
        for (e in events) {
            val o = JSONObject()
            o.put("cardId", e.cardId)
            o.put("rating", e.rating.value)
            o.put("reviewedAtMs", e.reviewedAtMs)
            o.put("elapsedDays", e.elapsedDays)
            out.put(o)
        }
        return JSONObject()
            .put("format", ReviewLogStore.FORMAT)
            .put("version", ReviewLogStore.VERSION)
            .put("events", out)
            .toString()
    }

    fun importJson(text: String) {
        val root = StudyIo.parseObject(text) ?: return
        if (root.optString("format", "") != ReviewLogStore.FORMAT) return
        val arr = root.optJSONArray("events") ?: return
        events.clear()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val cardId = o.optString("cardId", "").trim()
            if (cardId.isEmpty()) continue
            val rating = Rating.fromValue(o.optInt("rating", 0)) ?: continue
            val reviewedAt = o.optLong("reviewedAtMs", -1L)
            if (reviewedAt < 0L) continue
            val elapsed = o.optDouble("elapsedDays", Double.NaN)
            if (!elapsed.isFinite() || elapsed < 0.0) continue
            append(ReviewLogEvent(cardId, rating, reviewedAt, elapsed))
        }
    }
}
