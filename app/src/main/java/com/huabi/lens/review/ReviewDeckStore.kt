package com.huabi.lens.review

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.StudyIo
import com.huabi.lens.reader.study.WordKnowledge
import com.huabi.lens.reader.study.WordKnowledgeStore
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Local, fully offline review deck persisted under
 * `filesDir/reader_study/review_deck.json` through [StudyIo] atomic writes.
 *
 * It complements [WordKnowledgeStore] without modifying it:
 *  - [syncFromWordKnowledge] imports entries graded LEARNING, REVIEWING or
 *    KNOWN as fresh, immediately due cards. NEW and IGNORED entries are never
 *    imported. Existing cards keep their schedule, gloss, context and source;
 *    the sync only fills a blank reading. It never deletes cards whose
 *    knowledge status later weakens or becomes IGNORED.
 *  - [addCard] creates a card for lookups (source defaults to "manual") or
 *    updates reading/gloss/context/source on an existing card without touching
 *    any scheduling field. Null or blank content arguments keep what is stored;
 *    a blank [source] argument keeps the existing source.
 *  - [grade] and [gradeById] delegate to [ReviewScheduler]. Grading a missing
 *    card returns null; grading a suspended card returns it unchanged.
 *
 * Persistence follows the [WordKnowledgeStore] pattern: one in-memory
 * [ReviewDeckBook] per file (cached by absolute path), all reads and writes
 * synchronized on it, atomic rewrite on every mutation, and tolerant loads
 * (missing, blank, truncated or otherwise corrupt JSON degrades to an empty
 * deck, and individual malformed cards are skipped).
 *
 * Limits: at most [MAX_CARDS_PER_LANG] cards per language. When full, the
 * lowest-value card is evicted first: NEW before LEARNING, RELEARNING, REVIEW
 * and SUSPENDED, then the oldest updatedAt, then alphabetical word order. The
 * card just added or synced is never evicted.
 */
object ReviewDeckStore {

    const val FORMAT = "huabi-review-deck"
    const val VERSION = 1
    const val FILE_NAME = "review_deck.json"

    const val MAX_CARDS_PER_LANG = 20_000
    const val MAX_WORD_LENGTH = WordKnowledgeStore.MAX_WORD_LENGTH
    const val MAX_READING_LENGTH = WordKnowledgeStore.MAX_READING_LENGTH
    const val MAX_GLOSS_LENGTH = 240
    const val MAX_CONTEXT_LENGTH = 400
    const val MAX_SOURCE_LENGTH = 24

    const val SOURCE_WORD_KNOWLEDGE = "word-knowledge"
    const val SOURCE_EMULATOR = "emulator"
    const val SOURCE_READER = "reader"
    const val SOURCE_MANUAL = "manual"
    const val SOURCE_IMPORT = "import"

    private val books = ConcurrentHashMap<String, ReviewDeckBook>()

    fun fileFor(ctx: Context): File = StudyIo.file(ctx, FILE_NAME)

    /** Stable card id from sanitized language and word: "lang|word". */
    fun cardId(lang: String, word: String): String =
        "${StudyIo.normalizeLang(lang)}|${StudyIo.normalizeWord(word)}"

    fun normalizeGloss(raw: String): String = StudyIo.normalizeToken(raw, MAX_GLOSS_LENGTH)

    fun normalizeContext(raw: String): String = StudyIo.normalizeToken(raw, MAX_CONTEXT_LENGTH)

    internal fun normalizeSource(raw: String): String? =
        StudyIo.normalizeToken(raw, MAX_SOURCE_LENGTH).ifEmpty { null }

    private fun book(ctx: Context): ReviewDeckBook {
        val file = fileFor(ctx)
        val key = file.absolutePath
        books[key]?.let { return it }
        synchronized(books) {
            books[key]?.let { return it }
            val loaded = ReviewDeckBook()
            val text = StudyIo.readText(file)
            if (text != null) runCatching { loaded.importJson(text, replace = true) }
            books[key] = loaded
            return loaded
        }
    }

    private fun persist(ctx: Context, book: ReviewDeckBook) {
        StudyIo.writeTextAtomic(fileFor(ctx), book.toJson(exportedAt = System.currentTimeMillis()))
    }

    /**
     * Seeds cards for every word in [lang] whose knowledge status is LEARNING,
     * REVIEWING or KNOWN. New cards start as NEW, due at [nowMs], with source
     * [SOURCE_WORD_KNOWLEDGE]. Existing cards keep schedule, gloss, context and
     * source; a blank reading is filled from the knowledge entry. Returns how
     * many cards were created or updated (0 on a repeated call).
     */
    fun syncFromWordKnowledge(
        ctx: Context,
        lang: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        val entries = WordKnowledgeStore.list(ctx, lang)
        if (entries.none { it.status.isReviewable() }) return 0
        val b = book(ctx)
        synchronized(b) {
            val changed = b.sync(StudyIo.normalizeLang(lang), entries, nowMs)
            if (changed > 0) persist(ctx, b)
            return changed
        }
    }

    /**
     * Adds a card or merges lookup content into an existing one without
     * overwriting its schedule. Returns the stored card, or null for a blank
     * word. A new card is immediately due at [nowMs].
     */
    fun addCard(
        ctx: Context,
        lang: String,
        word: String,
        reading: String? = null,
        gloss: String? = null,
        context: String? = null,
        source: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewCard? {
        if (StudyIo.normalizeWord(word).isEmpty()) return null
        val b = book(ctx)
        synchronized(b) {
            val result = b.add(lang, word, reading, gloss, context, source, nowMs) ?: return null
            if (result.changed) persist(ctx, b)
            return result.card
        }
    }

    fun card(ctx: Context, lang: String, word: String): ReviewCard? {
        val b = book(ctx)
        synchronized(b) { return b.card(lang, word) }
    }

    fun cardById(ctx: Context, id: String): ReviewCard? {
        val b = book(ctx)
        synchronized(b) { return b.cardById(id) }
    }

    fun grade(
        ctx: Context,
        lang: String,
        word: String,
        grade: ReviewGrade,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewCard? {
        val b = book(ctx)
        synchronized(b) {
            val updated = b.grade(lang, word, grade, nowMs) ?: return null
            persist(ctx, b)
            return updated
        }
    }

    fun gradeById(
        ctx: Context,
        id: String,
        grade: ReviewGrade,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewCard? {
        val b = book(ctx)
        synchronized(b) {
            val updated = b.gradeById(id, grade, nowMs) ?: return null
            persist(ctx, b)
            return updated
        }
    }

    fun suspend(
        ctx: Context,
        lang: String,
        word: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewCard? = setSuspended(ctx, lang, word, true, nowMs)

    fun unsuspend(
        ctx: Context,
        lang: String,
        word: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewCard? = setSuspended(ctx, lang, word, false, nowMs)

    private fun setSuspended(
        ctx: Context,
        lang: String,
        word: String,
        suspend: Boolean,
        nowMs: Long,
    ): ReviewCard? {
        val b = book(ctx)
        synchronized(b) {
            val updated = b.setSuspended(lang, word, suspend, nowMs) ?: return null
            persist(ctx, b)
            return updated
        }
    }

    fun remove(ctx: Context, lang: String, word: String): Boolean {
        val b = book(ctx)
        synchronized(b) {
            val removed = b.remove(lang, word)
            if (removed) persist(ctx, b)
            return removed
        }
    }

    /** Every card for [lang], unsuspended and suspended, ordered by dueAt then word. */
    fun list(ctx: Context, lang: String): List<ReviewCard> {
        val b = book(ctx)
        synchronized(b) { return b.list(lang) }
    }

    /**
     * Unsuspended cards whose dueAt is at or before [nowMs], earliest due
     * first (ties by word), capped at [limit].
     */
    fun dueCards(
        ctx: Context,
        lang: String,
        limit: Int = Int.MAX_VALUE,
        nowMs: Long = System.currentTimeMillis(),
    ): List<ReviewCard> {
        val b = book(ctx)
        synchronized(b) { return b.due(lang, nowMs, limit) }
    }

    fun dueCount(ctx: Context, lang: String, nowMs: Long = System.currentTimeMillis()): Int {
        val b = book(ctx)
        synchronized(b) { return b.counts(lang, nowMs).due }
    }

    fun totalCount(ctx: Context, lang: String): Int {
        val b = book(ctx)
        synchronized(b) { return b.counts(lang, 0L).total }
    }

    fun counts(ctx: Context, lang: String, nowMs: Long = System.currentTimeMillis()): ReviewCounts {
        val b = book(ctx)
        synchronized(b) { return b.counts(lang, nowMs) }
    }

    /** JSON export of one language, or every language when [lang] is null. */
    fun exportJson(
        ctx: Context,
        lang: String? = null,
        exportedAt: Long = System.currentTimeMillis(),
    ): String {
        val b = book(ctx)
        synchronized(b) { return b.toJson(langFilter = lang, exportedAt = exportedAt) }
    }

    /**
     * Merges [json] produced by [exportJson]. New cards are added (respecting
     * the per-language cap); for an existing card the incoming copy wins only
     * when its updatedAt is strictly newer, and ties keep the local card.
     * Returns how many cards were added or replaced.
     */
    fun importJson(ctx: Context, json: String): Int {
        val b = book(ctx)
        synchronized(b) {
            val applied = b.importJson(json, replace = false)
            if (applied > 0) persist(ctx, b)
            return applied
        }
    }

    /** Drops cached decks so the next call reloads from disk (simulated process restart). */
    @VisibleForTesting
    fun clearMemoryForTest() {
        books.clear()
    }

    /** Drops the cached deck and deletes its JSON file. */
    @VisibleForTesting
    fun resetForTest(ctx: Context) {
        val file = fileFor(ctx)
        books.remove(file.absolutePath)
        StudyIo.delete(file)
    }

    private fun KnowledgeStatus.isReviewable(): Boolean =
        this == KnowledgeStatus.LEARNING || this == KnowledgeStatus.REVIEWING || this == KnowledgeStatus.KNOWN
}

/**
 * Pure in-memory review deck. Android-free apart from org.json for
 * serialization; the public [ReviewDeckStore] adds Context, file IO and the
 * in-memory cache on top. Tests can drive it directly with a fixed clock.
 */
internal class ReviewDeckBook(
    maxCardsPerLang: Int = ReviewDeckStore.MAX_CARDS_PER_LANG,
) {
    private val cap: Int = maxCardsPerLang.coerceAtLeast(1)
    private val langs: MutableMap<String, MutableMap<String, ReviewCard>> = LinkedHashMap()

    internal data class PutResult(val card: ReviewCard, val created: Boolean, val changed: Boolean)

    fun card(lang: String, word: String): ReviewCard? {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        return langs[l]?.get(w)
    }

    fun cardById(id: String): ReviewCard? {
        val sep = id.indexOf('|')
        if (sep <= 0) return null
        val l = StudyIo.normalizeLang(id.substring(0, sep))
        val w = StudyIo.normalizeWord(id.substring(sep + 1))
        if (w.isEmpty()) return null
        return langs[l]?.get(w)
    }

    fun list(lang: String): List<ReviewCard> {
        val map = langs[StudyIo.normalizeLang(lang)] ?: return emptyList()
        return map.values.sortedWith(DUE_ORDER)
    }

    fun due(lang: String, nowMs: Long, limit: Int): List<ReviewCard> {
        if (limit <= 0) return emptyList()
        val map = langs[StudyIo.normalizeLang(lang)] ?: return emptyList()
        return map.values
            .filter { it.isDueAt(nowMs) }
            .sortedWith(DUE_ORDER)
            .take(limit)
    }

    fun counts(lang: String, nowMs: Long): ReviewCounts {
        val map = langs[StudyIo.normalizeLang(lang)] ?: return ReviewCounts()
        var due = 0
        var suspended = 0
        var new = 0
        var learning = 0
        var review = 0
        for (c in map.values) {
            if (c.suspended || c.state == ReviewState.SUSPENDED) {
                suspended++
                continue
            }
            if (c.isDueAt(nowMs)) due++
            when (c.state) {
                ReviewState.NEW -> new++
                ReviewState.LEARNING, ReviewState.RELEARNING -> learning++
                ReviewState.REVIEW -> review++
                ReviewState.SUSPENDED -> {}
            }
        }
        return ReviewCounts(
            total = map.size,
            due = due,
            suspended = suspended,
            new = new,
            learning = learning,
            review = review,
        )
    }

    fun add(
        lang: String,
        word: String,
        reading: String? = null,
        gloss: String? = null,
        context: String? = null,
        source: String? = null,
        nowMs: Long = 0L,
    ): PutResult? {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        if (w.isEmpty()) return null
        val now = nowMs.coerceAtLeast(0L)
        val normReading = reading?.let { StudyIo.normalizeReading(it) }.orEmpty()
        val normGloss = gloss?.let { ReviewDeckStore.normalizeGloss(it) }.orEmpty()
        val normContext = context?.let { ReviewDeckStore.normalizeContext(it) }.orEmpty()
        val normSource = source?.let { ReviewDeckStore.normalizeSource(it) }
        val map = langs.getOrPut(l) { LinkedHashMap() }
        val existing = map[w]
        if (existing == null) {
            val created = ReviewCard(
                id = ReviewDeckStore.cardId(l, w),
                lang = l,
                word = w,
                reading = normReading,
                gloss = normGloss,
                context = normContext,
                source = normSource ?: ReviewDeckStore.SOURCE_MANUAL,
                createdAt = now,
                updatedAt = now,
                dueAt = now,
                intervalDays = 0f,
                ease = ReviewScheduler.INITIAL_EASE,
                repetitions = 0,
                lapses = 0,
                state = ReviewState.NEW,
                lastReviewedAt = 0L,
                lastGrade = null,
                suspended = false,
                suspendedFrom = null,
            )
            map[w] = created
            trim(l, protectedWord = w)
            return PutResult(map[w] ?: created, created = true, changed = true)
        }
        val merged = existing.copy(
            reading = if (normReading.isNotEmpty()) normReading else existing.reading,
            gloss = if (normGloss.isNotEmpty()) normGloss else existing.gloss,
            context = if (normContext.isNotEmpty()) normContext else existing.context,
            source = normSource ?: existing.source,
        )
        if (merged == existing) return PutResult(existing, created = false, changed = false)
        val stamped = merged.copy(updatedAt = maxOf(existing.updatedAt, now))
        map[w] = stamped
        return PutResult(stamped, created = false, changed = true)
    }

    /** Imports knowledge entries as cards without touching existing cards' schedules. Returns created + updated count. */
    fun sync(lang: String, entries: List<WordKnowledge>, nowMs: Long): Int {
        val l = StudyIo.normalizeLang(lang)
        val eligible = entries.filter {
            it.status == KnowledgeStatus.LEARNING ||
                it.status == KnowledgeStatus.REVIEWING ||
                it.status == KnowledgeStatus.KNOWN
        }
        if (eligible.isEmpty()) return 0
        val now = nowMs.coerceAtLeast(0L)
        val map = langs.getOrPut(l) { LinkedHashMap() }
        var changed = 0
        for (e in eligible) {
            val w = StudyIo.normalizeWord(e.word)
            if (w.isEmpty()) continue
            val reading = StudyIo.normalizeReading(e.reading)
            val existing = map[w]
            if (existing == null) {
                map[w] = ReviewCard(
                    id = ReviewDeckStore.cardId(l, w),
                    lang = l,
                    word = w,
                    reading = reading,
                    gloss = "",
                    context = "",
                    source = ReviewDeckStore.SOURCE_WORD_KNOWLEDGE,
                    createdAt = now,
                    updatedAt = now,
                    dueAt = now,
                    intervalDays = 0f,
                    ease = ReviewScheduler.INITIAL_EASE,
                    repetitions = 0,
                    lapses = 0,
                    state = ReviewState.NEW,
                    lastReviewedAt = 0L,
                    lastGrade = null,
                    suspended = false,
                    suspendedFrom = null,
                )
                trim(l, protectedWord = w)
                changed++
            } else if (existing.reading.isEmpty() && reading.isNotEmpty()) {
                map[w] = existing.copy(reading = reading, updatedAt = maxOf(existing.updatedAt, now))
                changed++
            }
        }
        return changed
    }

    fun grade(lang: String, word: String, grade: ReviewGrade, nowMs: Long): ReviewCard? {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        val map = langs[l] ?: return null
        val existing = map[w] ?: return null
        val next = ReviewScheduler.grade(existing, grade, nowMs)
        if (next != existing) map[w] = next
        return next
    }

    fun gradeById(id: String, grade: ReviewGrade, nowMs: Long): ReviewCard? {
        val sep = id.indexOf('|')
        if (sep <= 0) return null
        val l = StudyIo.normalizeLang(id.substring(0, sep))
        val w = StudyIo.normalizeWord(id.substring(sep + 1))
        if (w.isEmpty()) return null
        return grade(l, w, grade, nowMs)
    }

    fun setSuspended(lang: String, word: String, suspend: Boolean, nowMs: Long): ReviewCard? {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        val map = langs[l] ?: return null
        val existing = map[w] ?: return null
        val next = if (suspend) {
            ReviewScheduler.suspend(existing, nowMs)
        } else {
            ReviewScheduler.unsuspend(existing, nowMs)
        }
        if (next != existing) map[w] = next
        return next
    }

    fun remove(lang: String, word: String): Boolean {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        val map = langs[l] ?: return false
        val removed = map.remove(w) != null
        if (map.isEmpty()) langs.remove(l)
        return removed
    }

    fun toJson(langFilter: String? = null, exportedAt: Long = 0L): String {
        val root = JSONObject()
        root.put("format", ReviewDeckStore.FORMAT)
        root.put("version", ReviewDeckStore.VERSION)
        root.put("exportedAt", exportedAt)
        val langsObj = JSONObject()
        val keys: List<String> = if (langFilter == null) {
            langs.keys.toList()
        } else {
            listOf(StudyIo.normalizeLang(langFilter))
        }
        for (l in keys) {
            val map = langs[l] ?: continue
            val cardsObj = JSONObject()
            for (c in map.values.sortedBy { it.word }) {
                val o = JSONObject()
                o.put("id", c.id)
                o.put("lang", c.lang)
                o.put("word", c.word)
                o.put("reading", c.reading)
                o.put("gloss", c.gloss)
                o.put("context", c.context)
                o.put("source", c.source)
                o.put("createdAt", c.createdAt)
                o.put("updatedAt", c.updatedAt)
                o.put("dueAt", c.dueAt)
                o.put("intervalDays", ReviewScheduler.clampInterval(c.intervalDays).toDouble())
                o.put("ease", ReviewScheduler.clampEase(c.ease).toDouble())
                o.put("repetitions", c.repetitions.coerceIn(0, ReviewScheduler.MAX_REPETITIONS))
                o.put("lapses", c.lapses.coerceIn(0, ReviewScheduler.MAX_LAPSES))
                o.put("state", c.state.name)
                o.put("lastReviewedAt", c.lastReviewedAt)
                c.lastGrade?.let { o.put("lastGrade", it.name) }
                o.put("suspended", c.suspended)
                c.suspendedFrom?.let { o.put("suspendedFrom", it.name) }
                cardsObj.put(c.id, o)
            }
            val langObj = JSONObject()
            langObj.put("cards", cardsObj)
            langsObj.put(l, langObj)
        }
        root.put("langs", langsObj)
        return root.toString()
    }

    /**
     * Imports JSON written by [toJson]. With [replace] true current contents
     * are dropped first (disk load). Returns how many cards were added or
     * replaced. Malformed cards are skipped individually.
     */
    fun importJson(text: String, replace: Boolean = false): Int {
        val root = StudyIo.parseObject(text) ?: return 0
        val langsObj = root.optJSONObject("langs") ?: return 0
        if (replace) langs.clear()
        var applied = 0
        val langKeys = langsObj.keys()
        while (langKeys.hasNext()) {
            val rawLang = langKeys.next()
            val cardsObj = langsObj.optJSONObject(rawLang)?.optJSONObject("cards") ?: continue
            val l = StudyIo.normalizeLang(rawLang)
            val keys = cardsObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val obj = cardsObj.optJSONObject(key) ?: continue
                val card = parseCard(l, obj) ?: continue
                val map = langs.getOrPut(l) { LinkedHashMap() }
                val local = map[card.word]
                if (local == null) {
                    map[card.word] = card
                    trim(l, protectedWord = card.word)
                    applied++
                } else if (card.updatedAt > local.updatedAt && card != local) {
                    map[card.word] = card
                    applied++
                }
            }
        }
        return applied
    }

    private fun parseCard(lang: String, obj: JSONObject): ReviewCard? {
        val word = StudyIo.normalizeWord(obj.optString("word", ""))
        if (word.isEmpty()) return null
        val reading = StudyIo.normalizeReading(obj.optString("reading", ""))
        val gloss = StudyIo.normalizeToken(obj.optString("gloss", ""), ReviewDeckStore.MAX_GLOSS_LENGTH)
        val context = StudyIo.normalizeToken(obj.optString("context", ""), ReviewDeckStore.MAX_CONTEXT_LENGTH)
        val rawSource = obj.optString("source", "")
        val source = StudyIo.normalizeToken(rawSource, ReviewDeckStore.MAX_SOURCE_LENGTH)
            .ifEmpty { ReviewDeckStore.SOURCE_IMPORT }
        val createdAt = obj.optLong("createdAt", 0L).coerceAtLeast(0L)
        val updatedAt = obj.optLong("updatedAt", createdAt).coerceAtLeast(0L)
        val dueAt = obj.optLong("dueAt", updatedAt).coerceAtLeast(0L)
        val intervalDays = ReviewScheduler.clampInterval(obj.optDouble("intervalDays", 0.0).toFloat())
        val ease = ReviewScheduler.clampEase(
            obj.optDouble("ease", ReviewScheduler.INITIAL_EASE.toDouble()).toFloat(),
        )
        val repetitions = obj.optInt("repetitions", 0).coerceIn(0, ReviewScheduler.MAX_REPETITIONS)
        val lapses = obj.optInt("lapses", 0).coerceIn(0, ReviewScheduler.MAX_LAPSES)
        val lastReviewedAt = obj.optLong("lastReviewedAt", 0L).coerceAtLeast(0L)
        val parsedState = ReviewState.parseOrNull(obj.optString("state", "")) ?: ReviewState.NEW
        val suspendedFlag = obj.optBoolean("suspended", false)
        val suspended = suspendedFlag || parsedState == ReviewState.SUSPENDED
        val parsedFrom = ReviewState.parseOrNull(obj.optString("suspendedFrom", ""))
            ?.takeIf { it != ReviewState.SUSPENDED }
        val state = if (suspended) ReviewState.SUSPENDED else parsedState
        val suspendedFrom = when {
            !suspended -> null
            parsedFrom != null -> parsedFrom
            parsedState != ReviewState.SUSPENDED -> parsedState
            else -> null
        }
        return ReviewCard(
            id = ReviewDeckStore.cardId(lang, word),
            lang = lang,
            word = word,
            reading = reading,
            gloss = gloss,
            context = context,
            source = source,
            createdAt = createdAt,
            updatedAt = updatedAt,
            dueAt = dueAt,
            intervalDays = intervalDays,
            ease = ease,
            repetitions = repetitions,
            lapses = lapses,
            state = state,
            lastReviewedAt = lastReviewedAt,
            lastGrade = ReviewGrade.parseOrNull(obj.optString("lastGrade", "")),
            suspended = suspended,
            suspendedFrom = suspendedFrom,
        )
    }

    private fun trim(lang: String, protectedWord: String? = null) {
        val map = langs[lang] ?: return
        while (map.size > cap) {
            val pool = map.values.filter { it.word != protectedWord }
            val victim = pool.minWithOrNull(EVICT_ORDER) ?: map.values.minWithOrNull(EVICT_ORDER) ?: break
            map.remove(victim.word)
        }
    }

    private companion object {
        val DUE_ORDER: Comparator<ReviewCard> = compareBy<ReviewCard> { it.dueAt }.thenBy { it.word }

        val EVICT_ORDER: Comparator<ReviewCard> = compareBy<ReviewCard> { evictionRank(it) }
            .thenBy { it.updatedAt }
            .thenBy { it.word }

        fun evictionRank(c: ReviewCard): Int = when {
            c.suspended || c.state == ReviewState.SUSPENDED -> 4
            c.state == ReviewState.REVIEW -> 3
            c.state == ReviewState.RELEARNING -> 2
            c.state == ReviewState.LEARNING -> 1
            else -> 0
        }
    }
}
