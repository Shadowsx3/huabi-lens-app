package com.huabi.lens.session

import android.content.Context
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** What changed in a [GameSessionStore] write, for listeners and the recap. */
enum class SessionChangeKind {
    LOOKUP,
    CAPTURE,
    GRADE,
    ENDED,
    /** An implicit session was closed because the idle gap passed (fired once). */
    IDLE_CLOSED,
    RECAP_SEEN,
}

/** One change notification: global [revision], [kind] and the affected [session]. */
data class SessionChange(
    val revision: Long,
    val kind: SessionChangeKind,
    val session: GameSession?,
)

/**
 * Persistent game sessions under `filesDir/game_sessions/sessions.json`.
 *
 * Follows the reader study stores: one in-memory [GameSessionBook] per file,
 * every mutation written atomically (temp file + rename) so process death
 * resumes the active session instead of opening a second one, tolerant JSON
 * loading that never crashes on corrupt files, a bounded session history
 * ([SessionPolicy.MAX_SESSIONS]) and an injectable [clock] / [idleGapMs] for
 * tests.
 *
 * Observers can collect [revision] (bumped on every change) or [changes]
 * (kind + session, including the single [SessionChangeKind.IDLE_CLOSED]
 * event when an idle close happens). Both are process-wide and hot; an
 * Activity reloads the snapshot when it resumes or when [revision] changes.
 */
object GameSessionStore {

    const val FORMAT = "huabi-game-sessions"
    const val VERSION = 1
    const val DIR_NAME = "game_sessions"
    const val FILE_NAME = "sessions.json"

    /** Injectable wall clock in epoch milliseconds. */
    @Volatile
    var clock: () -> Long = { System.currentTimeMillis() }

    /** Injectable idle gap; defaults to 20 minutes. */
    @Volatile
    var idleGapMs: Long = SessionPolicy.DEFAULT_IDLE_MS

    /** Maximum finished sessions kept in history. */
    @Volatile
    var maxSessions: Int = SessionPolicy.MAX_SESSIONS

    private val books = ConcurrentHashMap<String, GameSessionBook>()

    private val _revision = MutableStateFlow(0L)

    /** Bumped on every persisted change so UI can reload cheaply. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _changes = MutableSharedFlow<SessionChange>(extraBufferCapacity = 32)

    /** Change stream with event kinds; emissions are best-effort (`tryEmit`). */
    val changes: SharedFlow<SessionChange> = _changes.asSharedFlow()

    fun dirFor(ctx: Context): File {
        val base = ctx.applicationContext?.filesDir ?: ctx.filesDir
        return File(base, DIR_NAME)
    }

    fun fileFor(ctx: Context): File = File(dirFor(ctx), FILE_NAME)

    // ── Event methods ─────────────────────────────────────────────────────

    /**
     * Records one word lookup in the active game session (opening one when
     * none is active, closing an idle or language-switched one first).
     * [reading] and [status] are optional; [status] accepts the local
     * knowledge status name ("NEW", "LEARNING", ...). Blank words are ignored.
     */
    fun recordLookup(
        context: Context,
        word: String,
        reading: String? = null,
        status: String? = null,
        sourceLang: String? = null,
        targetLang: String? = null,
        nowMs: Long = clock(),
    ): GameSession? {
        val app = appContext(context)
        val b = book(app)
        var idleClosed: GameSession? = null
        var result: GameSession? = null
        synchronized(b) {
            syncPolicy(b)
            idleClosed = b.closeIfIdle(nowMs)
            result = b.recordLookup(word, reading, status, sourceLang, targetLang, nowMs)
            if (idleClosed != null || result != null) persistLocked(app, b)
        }
        idleClosed?.let { emit(SessionChangeKind.IDLE_CLOSED, it) }
        result?.let { emit(SessionChangeKind.LOOKUP, it) }
        return result
    }

    /** Records one finished capture (opens a session when none is active). */
    fun recordCapture(
        context: Context,
        sourceLang: String? = null,
        targetLang: String? = null,
        nowMs: Long = clock(),
    ): GameSession? {
        val app = appContext(context)
        val b = book(app)
        var idleClosed: GameSession? = null
        var result: GameSession? = null
        synchronized(b) {
            syncPolicy(b)
            idleClosed = b.closeIfIdle(nowMs)
            result = b.recordCapture(nowMs, sourceLang, targetLang)
            if (idleClosed != null || result != null) persistLocked(app, b)
        }
        idleClosed?.let { emit(SessionChangeKind.IDLE_CLOSED, it) }
        result?.let { emit(SessionChangeKind.CAPTURE, it) }
        return result
    }

    /**
     * Records one grade action (for example from the session recap). Applies
     * to [sessionId] when given, else the active session, else the most
     * recent finished session; never opens a new session.
     */
    fun recordGrade(
        context: Context,
        status: String,
        word: String? = null,
        sessionId: String? = null,
        nowMs: Long = clock(),
    ): GameSession? {
        val app = appContext(context)
        val b = book(app)
        var idleClosed: GameSession? = null
        var result: GameSession? = null
        synchronized(b) {
            syncPolicy(b)
            idleClosed = b.closeIfIdle(nowMs)
            result = b.recordGrade(status, word, sessionId, nowMs)
            if (idleClosed != null || result != null) persistLocked(app, b)
        }
        idleClosed?.let { emit(SessionChangeKind.IDLE_CLOSED, it) }
        result?.let { emit(SessionChangeKind.GRADE, it) }
        return result
    }

    /** Ends the active session explicitly. Null when none is active. */
    fun endSession(context: Context, nowMs: Long = clock()): GameSession? {
        val app = appContext(context)
        val b = book(app)
        var closed: GameSession? = null
        var kind = SessionChangeKind.ENDED
        synchronized(b) {
            syncPolicy(b)
            val idle = b.closeIfIdle(nowMs)
            if (idle != null) {
                closed = idle
                kind = SessionChangeKind.IDLE_CLOSED
                persistLocked(app, b)
            } else {
                val ended = b.endSession(nowMs)
                if (ended != null) {
                    closed = ended
                    persistLocked(app, b)
                }
            }
        }
        closed?.let { emit(kind, it) }
        return closed
    }

    /**
     * Marks the recap as seen for [sessionId], or for the active/last session
     * when null. Used by the recap's Done action.
     */
    fun markRecapSeen(
        context: Context,
        sessionId: String? = null,
        nowMs: Long = clock(),
    ): GameSession? {
        val app = appContext(context)
        val b = book(app)
        var idleClosed: GameSession? = null
        var result: GameSession? = null
        synchronized(b) {
            syncPolicy(b)
            idleClosed = b.closeIfIdle(nowMs)
            result = b.markRecapSeen(nowMs, sessionId)
            if (idleClosed != null || result != null) persistLocked(app, b)
        }
        idleClosed?.let { emit(SessionChangeKind.IDLE_CLOSED, it) }
        result?.let { emit(SessionChangeKind.RECAP_SEEN, it) }
        return result
    }

    // ── Queries ───────────────────────────────────────────────────────────

    /** Active session after the idle rule is applied, or null. */
    fun activeSession(context: Context, nowMs: Long = clock()): GameSession? {
        val app = appContext(context)
        val b = book(app)
        var idleClosed: GameSession? = null
        var result: GameSession? = null
        synchronized(b) {
            syncPolicy(b)
            idleClosed = b.closeIfIdle(nowMs)
            result = b.activeSession(nowMs)
            if (idleClosed != null) persistLocked(app, b)
        }
        idleClosed?.let { emit(SessionChangeKind.IDLE_CLOSED, it) }
        return result
    }

    /** Active session if any, else the most recently finished one (or null). */
    fun activeOrLastSession(context: Context, nowMs: Long = clock()): GameSession? {
        val app = appContext(context)
        val b = book(app)
        var idleClosed: GameSession? = null
        var result: GameSession? = null
        synchronized(b) {
            syncPolicy(b)
            idleClosed = b.closeIfIdle(nowMs)
            result = b.activeOrLastSession(nowMs)
            if (idleClosed != null) persistLocked(app, b)
        }
        idleClosed?.let { emit(SessionChangeKind.IDLE_CLOSED, it) }
        return result
    }

    /** Finished sessions, newest first, capped at [limit]. */
    fun recentSessions(context: Context, limit: Int = 50, nowMs: Long = clock()): List<GameSession> {
        val app = appContext(context)
        val b = book(app)
        var idleClosed: GameSession? = null
        var result: List<GameSession> = emptyList()
        synchronized(b) {
            syncPolicy(b)
            idleClosed = b.closeIfIdle(nowMs)
            result = b.recentSessions(limit)
            if (idleClosed != null) persistLocked(app, b)
        }
        idleClosed?.let { emit(SessionChangeKind.IDLE_CLOSED, it) }
        return result
    }

    /** One session by id (active or finished), after the idle rule. */
    fun session(context: Context, sessionId: String, nowMs: Long = clock()): GameSession? {
        val app = appContext(context)
        val b = book(app)
        var idleClosed: GameSession? = null
        var result: GameSession? = null
        synchronized(b) {
            syncPolicy(b)
            idleClosed = b.closeIfIdle(nowMs)
            result = b.sessionById(sessionId, nowMs)
            if (idleClosed != null) persistLocked(app, b)
        }
        idleClosed?.let { emit(SessionChangeKind.IDLE_CLOSED, it) }
        return result
    }

    // ── Test helpers ──────────────────────────────────────────────────────

    /** Restores the default wall clock, idle gap and history cap. */
    @VisibleForTesting
    fun resetClockForTest() {
        clock = { System.currentTimeMillis() }
        idleGapMs = SessionPolicy.DEFAULT_IDLE_MS
        maxSessions = SessionPolicy.MAX_SESSIONS
    }

    /** Drops in-memory books so the next call reloads from disk (simulated process restart). */
    @VisibleForTesting
    fun clearMemoryForTest() {
        books.clear()
    }

    /** Drops in-memory books so the next call reloads the JSON after a restore. */
    fun invalidateCacheForRestore() {
        books.clear()
    }

    /** Drops the in-memory book and deletes its JSON file. */
    @VisibleForTesting
    fun resetForTest(ctx: Context) {
        val file = fileFor(ctx)
        books.remove(file.absolutePath)
        runCatching { file.delete() }
        runCatching { File(file.parentFile, file.name + ".tmp").delete() }
    }

    // ── Internals ─────────────────────────────────────────────────────────

    private fun appContext(ctx: Context): Context = ctx.applicationContext ?: ctx

    private fun syncPolicy(book: GameSessionBook) {
        book.idleGapMs = idleGapMs.coerceAtLeast(0L)
        book.maxSessions = maxSessions.coerceAtLeast(0)
    }

    private fun book(ctx: Context): GameSessionBook {
        val file = fileFor(ctx)
        val key = file.absolutePath
        books[key]?.let { return it }
        synchronized(books) {
            books[key]?.let { return it }
            val loaded = GameSessionBook(
                maxSessions = maxSessions.coerceAtLeast(0),
                idleGapMs = idleGapMs.coerceAtLeast(0L),
            )
            val text = readText(file)
            if (text != null) {
                runCatching {
                    GameSessionJson.decodeRoot(text)?.let { root ->
                        loaded.restore(root.active, root.sessions, root.nextSeq)
                    }
                }
            }
            books[key] = loaded
            return loaded
        }
    }

    private fun persistLocked(ctx: Context, book: GameSessionBook) {
        val json = runCatching {
            GameSessionJson.encodeRoot(
                nextSeq = book.nextSeqSnapshot(),
                active = book.activeSnapshot(),
                sessions = book.completedSnapshot(),
            )
        }.getOrNull() ?: return
        writeTextAtomic(fileFor(ctx), json)
    }

    private fun emit(kind: SessionChangeKind, session: GameSession?) {
        val rev = _revision.updateAndGet { it + 1L }
        _changes.tryEmit(SessionChange(rev, kind, session))
    }

    private fun readText(file: File): String? =
        runCatching { if (file.isFile) file.readText(Charsets.UTF_8) else null }.getOrNull()

    /** Atomic temp-file + rename write; falls back to a direct write if rename fails. */
    private fun writeTextAtomic(file: File, text: String): Boolean = runCatching {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent, file.name + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
        true
    }.getOrDefault(false)
}

/** Decoded root of `sessions.json`. */
internal data class SessionRoot(
    val nextSeq: Long,
    val active: GameSession?,
    val sessions: List<GameSession>,
)

/**
 * JSON codec for the session store. Encoding is compact; decoding is
 * tolerant: unknown/missing fields fall back to defaults, malformed session
 * or lookup rows are skipped, duplicate ids/words are dropped and counters
 * are clamped to non-negative values.
 */
internal object GameSessionJson {

    fun encodeRoot(nextSeq: Long, active: GameSession?, sessions: List<GameSession>): String {
        val root = JSONObject()
        root.put("format", GameSessionStore.FORMAT)
        root.put("version", GameSessionStore.VERSION)
        root.put("nextSeq", nextSeq.coerceAtLeast(1L))
        if (active != null) root.put("active", encodeSession(active)) else root.put("active", JSONObject.NULL)
        val arr = JSONArray()
        for (s in sessions) arr.put(encodeSession(s))
        root.put("sessions", arr)
        return root.toString()
    }

    fun encodeSession(s: GameSession): JSONObject {
        val o = JSONObject()
        o.put("id", s.id)
        o.put("startedAtMs", s.startedAtMs)
        s.endedAtMs?.let { o.put("endedAtMs", it) }
        o.put("lastActivityAtMs", s.lastActivityAtMs)
        o.put("sourceLang", s.sourceLang)
        o.put("targetLang", s.targetLang)
        o.put("captureCount", s.captureCount.coerceAtLeast(0))
        o.put("lookupTotal", s.lookupTotal.coerceAtLeast(0))
        val lookups = JSONArray()
        for (l in s.lookups) {
            lookups.put(
                JSONObject()
                    .put("word", l.word)
                    .put("reading", l.reading)
                    .put("status", l.status)
                    .put("firstAtMs", l.firstAtMs)
                    .put("lastAtMs", l.lastAtMs)
                    .put("count", l.count.coerceAtLeast(1))
            )
        }
        o.put("lookups", lookups)
        val grades = JSONObject()
        for ((key, value) in s.grades) if (value > 0) grades.put(key, value)
        o.put("grades", grades)
        s.recapSeenAtMs?.let { o.put("recapSeenAtMs", it) }
        return o
    }

    fun decodeRoot(text: String?): SessionRoot? {
        if (text.isNullOrBlank()) return null
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val sessions = ArrayList<GameSession>()
        root.optJSONArray("sessions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                decodeSession(o)?.let { sessions.add(it) }
            }
        }
        val active = root.optJSONObject("active")?.let { decodeSession(it) }
        val nextSeq = root.optLong("nextSeq", 1L).coerceAtLeast(1L)
        return SessionRoot(nextSeq, active, sessions)
    }

    fun decodeSession(o: JSONObject?): GameSession? {
        if (o == null) return null
        val id = str(o, "id").trim().take(48)
        if (id.isEmpty()) return null
        val startedAt = o.optLong("startedAtMs", 0L).coerceAtLeast(0L)
        val endedRaw = if (o.has("endedAtMs") && !o.isNull("endedAtMs")) {
            o.optLong("endedAtMs", startedAt).coerceAtLeast(0L)
        } else {
            null
        }
        val endedAt = endedRaw?.let { maxOf(it, startedAt) }
        val storedActivity = o.optLong("lastActivityAtMs", startedAt).coerceAtLeast(0L)
        val lastActivity = if (endedAt != null) {
            maxOf(storedActivity, startedAt).coerceAtMost(endedAt)
        } else {
            maxOf(storedActivity, startedAt)
        }

        val lookups = ArrayList<SessionLookup>()
        val seenWords = HashSet<String>()
        var countedLookups = 0
        o.optJSONArray("lookups")?.let { arr ->
            for (i in 0 until arr.length()) {
                val lo = arr.optJSONObject(i) ?: continue
                val word = SessionText.normalizeWord(str(lo, "word"))
                if (word.isEmpty() || !seenWords.add(word)) continue
                if (lookups.size >= SessionPolicy.MAX_LOOKUPS_PER_SESSION) continue
                val reading = SessionText.normalizeReading(str(lo, "reading"))
                val status = SessionPolicy.canonicalStatus(str(lo, "status")) ?: SessionPolicy.STATUS_NEW
                val first = lo.optLong("firstAtMs", startedAt).coerceAtLeast(0L)
                val last = maxOf(lo.optLong("lastAtMs", first).coerceAtLeast(0L), first)
                val count = lo.optInt("count", 1).coerceAtLeast(1)
                lookups.add(SessionLookup(word, reading, status, first, last, count))
                countedLookups = if (countedLookups > Int.MAX_VALUE - count) Int.MAX_VALUE else countedLookups + count
            }
        }
        val lookupTotal = maxOf(o.optInt("lookupTotal", countedLookups).coerceAtLeast(0), countedLookups)

        val grades = LinkedHashMap<String, Int>()
        o.optJSONObject("grades")?.let { g ->
            val keys = g.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                val canonical = SessionPolicy.canonicalStatus(rawKey) ?: continue
                val value = g.optInt(rawKey, 0)
                if (value <= 0) continue
                val previous = grades[canonical] ?: 0
                grades[canonical] = if (previous > Int.MAX_VALUE - value) Int.MAX_VALUE else previous + value
            }
        }
        val recapSeen = if (o.has("recapSeenAtMs") && !o.isNull("recapSeenAtMs")) {
            o.optLong("recapSeenAtMs", 0L).coerceAtLeast(0L)
        } else {
            null
        }
        return GameSession(
            id = id,
            startedAtMs = startedAt,
            endedAtMs = endedAt,
            lastActivityAtMs = lastActivity,
            sourceLang = SessionText.normalizeLang(str(o, "sourceLang"), SessionPolicy.DEFAULT_SOURCE_LANG),
            targetLang = SessionText.normalizeLang(str(o, "targetLang"), SessionPolicy.DEFAULT_TARGET_LANG),
            captureCount = o.optInt("captureCount", 0).coerceAtLeast(0),
            lookupTotal = lookupTotal,
            lookups = lookups,
            grades = grades,
            recapSeenAtMs = recapSeen,
        )
    }

    private fun str(o: JSONObject, key: String): String =
        if (o.has(key) && !o.isNull(key)) o.optString(key, "") else ""
}
