package com.huabi.lens.session

import java.util.Locale

/**
 * One unique word looked up during a game session.
 *
 * [word] is the normalised dictionary form (the session key), [reading] the
 * latest non-blank reading seen for it, [status] the local knowledge state at
 * lookup time (one of the `SessionPolicy.STATUS_*` names), [firstAtMs] /
 * [lastAtMs] the first and latest lookups and [count] how many times the word
 * was looked up in the session.
 */
data class SessionLookup(
    val word: String,
    val reading: String = "",
    val status: String = SessionPolicy.STATUS_NEW,
    val firstAtMs: Long = 0L,
    val lastAtMs: Long = 0L,
    val count: Int = 1,
)

/**
 * One game sitting: an implicit session that opens on the first lookup or
 * capture, collects unique lookups, captures and grade counts, and closes on
 * an explicit end, an idle gap or a language switch.
 *
 * [endedAtMs] is null while the session is active. [lastActivityAtMs] is the
 * latest event time (never earlier than [startedAtMs]); [recapSeenAtMs] is set
 * when the learner finishes the recap for this session.
 */
data class GameSession(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val lastActivityAtMs: Long = startedAtMs,
    val sourceLang: String = SessionPolicy.DEFAULT_SOURCE_LANG,
    val targetLang: String = SessionPolicy.DEFAULT_TARGET_LANG,
    val captureCount: Int = 0,
    val lookupTotal: Int = 0,
    val lookups: List<SessionLookup> = emptyList(),
    val grades: Map<String, Int> = emptyMap(),
    val recapSeenAtMs: Long? = null,
) {
    val isActive: Boolean get() = endedAtMs == null

    /** Number of unique words looked up in this session. */
    val uniqueLookups: Int get() = lookups.size

    /** Total one-tap grades recorded while this session was (or is) open. */
    val gradeTotal: Int get() = grades.values.sum()

    /**
     * Elapsed time in milliseconds: the finished duration for a closed
     * session, or the time up to [nowMs] for an active one. Never negative,
     * even when the wall clock moved backwards.
     */
    fun durationAt(nowMs: Long): Long = ((endedAtMs ?: nowMs) - startedAtMs).coerceAtLeast(0L)

    /**
     * Stored duration. Active sessions report activity up to their last
     * event; closed sessions report the full span to [endedAtMs].
     */
    val durationMs: Long get() = durationAt(lastActivityAtMs)

    /** The unique lookup entry for [word], matched on the normalised key. */
    fun lookupFor(word: String): SessionLookup? {
        val key = SessionText.normalizeWord(word)
        if (key.isEmpty()) return null
        return lookups.firstOrNull { SessionText.normalizeWord(it.word) == key }
    }
}

/**
 * Pure session boundary rules. Kept separate from persistence so the idle
 * gap, clock rollback and status mapping can be tested without Android.
 */
object SessionPolicy {

    /** Default idle gap before an implicit session closes: 20 minutes. */
    const val DEFAULT_IDLE_MS: Long = 20L * 60L * 1_000L

    /** How many finished sessions are kept in history. */
    const val MAX_SESSIONS: Int = 200

    /** Storage bound for unique lookups kept per session. */
    const val MAX_LOOKUPS_PER_SESSION: Int = 500

    const val MAX_WORD_LENGTH: Int = 64
    const val MAX_READING_LENGTH: Int = 64

    const val DEFAULT_SOURCE_LANG: String = "ja"
    const val DEFAULT_TARGET_LANG: String = "en"

    const val STATUS_NEW: String = "NEW"
    const val STATUS_LEARNING: String = "LEARNING"
    const val STATUS_REVIEWING: String = "REVIEWING"
    const val STATUS_KNOWN: String = "KNOWN"
    const val STATUS_IGNORED: String = "IGNORED"

    val STATUSES: List<String> = listOf(
        STATUS_NEW,
        STATUS_LEARNING,
        STATUS_REVIEWING,
        STATUS_KNOWN,
        STATUS_IGNORED,
    )

    /**
     * True when [nowMs] is at least [idleGapMs] after [lastActivityAtMs].
     * A clock that moved backwards ([nowMs] before the last activity) is
     * never treated as idle, so a rollback cannot split a session.
     */
    fun isIdle(nowMs: Long, lastActivityAtMs: Long, idleGapMs: Long = DEFAULT_IDLE_MS): Boolean {
        if (nowMs <= lastActivityAtMs) return false
        return nowMs - lastActivityAtMs >= idleGapMs.coerceAtLeast(0L)
    }

    /**
     * Maps a status name ("KNOWN", "learning") or a local knowledge code
     * ("0".."4") to its canonical name, or null when unrecognised.
     */
    fun canonicalStatus(raw: String?): String? {
        val text = raw?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (text.isEmpty()) return null
        return when (text) {
            STATUS_NEW, "0" -> STATUS_NEW
            STATUS_LEARNING, "1" -> STATUS_LEARNING
            STATUS_REVIEWING, "2" -> STATUS_REVIEWING
            STATUS_KNOWN, "3" -> STATUS_KNOWN
            STATUS_IGNORED, "4" -> STATUS_IGNORED
            else -> null
        }
    }
}

/** Text normalisation shared by the pure book and the JSON codec. */
internal object SessionText {

    private val WHITESPACE = Regex("\\s+")
    private val LANG_CLEAN = Regex("[^a-z0-9-]")

    fun normalizeWord(raw: String): String = normalizeToken(raw, SessionPolicy.MAX_WORD_LENGTH)

    fun normalizeReading(raw: String?): String =
        normalizeToken(raw ?: "", SessionPolicy.MAX_READING_LENGTH)

    /** Base code kept readable ("zh-hant", "ja"); blank input becomes [fallback]. */
    fun normalizeLang(raw: String?, fallback: String): String {
        val cleaned = LANG_CLEAN.replace(
            (raw ?: "").trim().lowercase(Locale.ROOT).replace('_', '-'),
            "",
        ).trim('-').take(24)
        return cleaned.ifEmpty { fallback }
    }

    fun normalizeToken(raw: String, maxLen: Int): String {
        if (raw.isEmpty() || maxLen <= 0) return ""
        val collapsed = WHITESPACE.replace(raw.trim(), " ")
        val out = StringBuilder(collapsed.length.coerceAtMost(maxLen))
        var i = 0
        while (i < collapsed.length) {
            val cp = collapsed.codePointAt(i)
            val count = Character.charCount(cp)
            if (cp != 0xFFFD && !Character.isISOControl(cp)) {
                if (out.length + count > maxLen) break
                out.appendCodePoint(cp)
            }
            i += count
        }
        return out.toString().trim()
    }
}

/**
 * Pure in-memory game session book: implicit open, idle close on the next
 * event or tick, language-switch split, explicit end, recap seen, grade
 * counting and bounded history. Android-free so the policy is testable with
 * plain JUnit; [GameSessionStore] adds JSON persistence and change signals.
 *
 * Time rules:
 *  - The first event when no session is active opens one at `now`.
 *  - An event at least [idleGapMs] after the last activity first closes the
 *    active session at its last activity (the idle tail is not counted),
 *    then opens a new session for the event.
 *  - A language pair change closes the active session at `now` and opens a
 *    new session with the new pair; events without a language inherit it.
 *  - Timestamps never move backwards: an event after a clock rollback keeps
 *    the previous activity time, and end times are clamped to at least the
 *    start and last activity.
 */
class GameSessionBook(
    maxSessions: Int = SessionPolicy.MAX_SESSIONS,
    private val maxLookupsPerSession: Int = SessionPolicy.MAX_LOOKUPS_PER_SESSION,
    idleGapMs: Long = SessionPolicy.DEFAULT_IDLE_MS,
) {
    /** Mutable so the store can apply the current (injectable) settings. */
    var maxSessions: Int = maxSessions.coerceAtLeast(0)
    var idleGapMs: Long = idleGapMs.coerceAtLeast(0L)

    private val lookupCap: Int = maxLookupsPerSession.coerceAtLeast(0)
    private var nextSeq: Long = 1L
    private var active: GameSession? = null
    private val completed: MutableList<GameSession> = ArrayList()

    // ── Events ────────────────────────────────────────────────────────────

    /**
     * Records one word lookup. Opens a session when none is active, closes an
     * idle or language-switched one first, and counts unique words separately
     * from total lookups. Blank words are ignored (null).
     */
    fun recordLookup(
        word: String,
        reading: String? = null,
        status: String? = null,
        sourceLang: String? = null,
        targetLang: String? = null,
        nowMs: Long = 0L,
    ): GameSession? {
        val key = SessionText.normalizeWord(word)
        if (key.isEmpty()) return null
        var session = prepareLocked(nowMs, sourceLang, targetLang, openIfNone = true) ?: return null
        val at = session.lastActivityAtMs
        val cleanReading = SessionText.normalizeReading(reading)
        val requestedStatus = SessionPolicy.canonicalStatus(status)
        val existing = session.lookups.firstOrNull { SessionText.normalizeWord(it.word) == key }
        val nextLookups: List<SessionLookup> = if (existing != null) {
            session.lookups.map { item ->
                if (item !== existing) {
                    item
                } else {
                    item.copy(
                        reading = if (cleanReading.isNotEmpty()) cleanReading else item.reading,
                        status = requestedStatus ?: item.status,
                        firstAtMs = minOf(item.firstAtMs, at),
                        lastAtMs = maxOf(item.lastAtMs, at),
                        count = if (item.count == Int.MAX_VALUE) Int.MAX_VALUE else item.count + 1,
                    )
                }
            }
        } else if (session.lookups.size >= lookupCap) {
            session.lookups
        } else {
            session.lookups + SessionLookup(
                word = key,
                reading = cleanReading,
                status = requestedStatus ?: SessionPolicy.STATUS_NEW,
                firstAtMs = at,
                lastAtMs = at,
                count = 1,
            )
        }
        session = session.copy(
            lookupTotal = if (session.lookupTotal == Int.MAX_VALUE) Int.MAX_VALUE else session.lookupTotal + 1,
            lookups = nextLookups,
        )
        active = session
        return session
    }

    /** Records one finished capture. Opens a session when none is active. */
    fun recordCapture(
        nowMs: Long = 0L,
        sourceLang: String? = null,
        targetLang: String? = null,
    ): GameSession? {
        var session = prepareLocked(nowMs, sourceLang, targetLang, openIfNone = true) ?: return null
        session = session.copy(
            captureCount = if (session.captureCount == Int.MAX_VALUE) Int.MAX_VALUE else session.captureCount + 1,
        )
        active = session
        return session
    }

    /**
     * Records one grade action. Unlike lookups and captures this never opens
     * a session: it applies to [sessionId] when given, else to the active
     * session, else to the most recent finished session. When [word] matches
     * a lookup of that session its stored status is updated too.
     */
    fun recordGrade(
        status: String,
        word: String? = null,
        sessionId: String? = null,
        nowMs: Long = 0L,
    ): GameSession? {
        val canonical = SessionPolicy.canonicalStatus(status) ?: return null
        closeIdleLocked(nowMs)
        val targetId = sessionId?.trim()?.takeIf { it.isNotEmpty() }
        val current = active
        if (current != null && (targetId == null || targetId == current.id)) {
            val at = maxOf(nowMs.coerceAtLeast(0L), current.lastActivityAtMs)
            val next = applyGrade(current, canonical, word).copy(lastActivityAtMs = at)
            active = next
            return next
        }
        val index = if (targetId == null) {
            completed.lastIndex
        } else {
            completed.indexOfFirst { it.id == targetId }
        }
        if (index < 0) return null
        val previous = completed[index]
        val next = applyGrade(previous, canonical, word)
        completed[index] = next
        return next
    }

    /** Closes the active session on an explicit end. Null when none is active. */
    fun endSession(nowMs: Long = 0L): GameSession? {
        val current = active ?: return null
        val closed = finishLocked(current, nowMs)
        active = null
        appendCompleted(closed)
        return closed
    }

    /** Closes the active session when the idle gap has passed. Fires once. */
    fun closeIfIdle(nowMs: Long = 0L): GameSession? = closeIdleLocked(nowMs)

    /** Marks the recap as seen for [sessionId], or for the active/last session when null. */
    fun markRecapSeen(nowMs: Long = 0L, sessionId: String? = null): GameSession? {
        closeIdleLocked(nowMs)
        val at = nowMs.coerceAtLeast(0L)
        val targetId = sessionId?.trim()?.takeIf { it.isNotEmpty() }
        val current = active
        if (current != null && (targetId == null || targetId == current.id)) {
            val next = current.copy(recapSeenAtMs = at)
            active = next
            return next
        }
        val index = if (targetId == null) completed.lastIndex else completed.indexOfFirst { it.id == targetId }
        if (index < 0) return null
        val next = completed[index].copy(recapSeenAtMs = at)
        completed[index] = next
        return next
    }

    // ── Queries ───────────────────────────────────────────────────────────

    /** Active session after applying the idle rule, or null. */
    fun activeSession(nowMs: Long = 0L): GameSession? {
        closeIdleLocked(nowMs)
        return active
    }

    /** Active session if any, else the most recently finished one. */
    fun activeOrLastSession(nowMs: Long = 0L): GameSession? {
        closeIdleLocked(nowMs)
        return active ?: completed.lastOrNull()
    }

    /** Finished sessions, newest first, capped at [limit]. */
    fun recentSessions(limit: Int = 50): List<GameSession> {
        val count = limit.coerceAtLeast(0)
        if (count == 0) return emptyList()
        val out = ArrayList<GameSession>(minOf(count, completed.size))
        var i = completed.size - 1
        while (i >= 0 && out.size < count) {
            out.add(completed[i])
            i--
        }
        return out
    }

    /** Looks up a session by id (active or finished) after applying the idle rule. */
    fun sessionById(sessionId: String, nowMs: Long = 0L): GameSession? {
        closeIdleLocked(nowMs)
        val id = sessionId.trim()
        if (id.isEmpty()) return null
        active?.takeIf { it.id == id }?.let { return it }
        return completed.firstOrNull { it.id == id }
    }

    // ── Snapshots for the store's JSON codec ──────────────────────────────

    internal fun activeSnapshot(): GameSession? = active

    internal fun completedSnapshot(): List<GameSession> = completed.toList()

    internal fun nextSeqSnapshot(): Long = nextSeq

    /**
     * Replaces the in-memory state from a decoded file. Sessions with a blank
     * or duplicate id are dropped, a finished record in the active slot is
     * moved to history, and the id counter resumes above every stored id.
     */
    internal fun restore(activeSession: GameSession?, sessions: List<GameSession>, storedNextSeq: Long) {
        val seen = HashSet<String>()
        var restoredActive: GameSession? = null
        val finished = ArrayList<GameSession>()
        if (activeSession != null && activeSession.id.isNotBlank() && seen.add(activeSession.id)) {
            if (activeSession.isActive) restoredActive = activeSession else finished.add(activeSession)
        }
        for (s in sessions) {
            if (s.id.isBlank() || !seen.add(s.id)) continue
            finished.add(if (s.isActive) finishLocked(s, s.lastActivityAtMs) else s)
        }
        finished.sortWith(compareBy<GameSession> { it.endedAtMs ?: it.lastActivityAtMs }.thenBy { it.id })
        active = restoredActive
        completed.clear()
        completed.addAll(finished)
        trimHistoryLocked()
        var maxSeq = 0L
        fun consider(id: String) {
            if (id.startsWith("gs")) id.substring(2).toLongOrNull()?.let { if (it > maxSeq) maxSeq = it }
        }
        restoredActive?.let { consider(it.id) }
        for (s in completed) consider(s.id)
        nextSeq = maxOf(storedNextSeq.coerceAtLeast(1L), maxSeq + 1L, 1L)
    }

    // ── Internals ─────────────────────────────────────────────────────────

    /**
     * Applies the idle and language-switch rules and returns the session the
     * event belongs to. Caller must be synchronized on this book.
     */
    private fun prepareLocked(
        nowMs: Long,
        sourceLang: String?,
        targetLang: String?,
        openIfNone: Boolean,
    ): GameSession? {
        closeIdleLocked(nowMs)
        val requestedSource = sourceLang?.let { SessionText.normalizeLang(it, "") }?.takeIf { it.isNotEmpty() }
        val requestedTarget = targetLang?.let { SessionText.normalizeLang(it, "") }?.takeIf { it.isNotEmpty() }
        val current = active
        if (current == null) {
            if (!openIfNone) return null
            return openSession(nowMs, requestedSource, requestedTarget)
        }
        val switched = (requestedSource != null && requestedSource != current.sourceLang) ||
            (requestedTarget != null && requestedTarget != current.targetLang)
        if (switched) {
            val closed = finishLocked(current, nowMs)
            active = null
            appendCompleted(closed)
            return openSession(
                nowMs,
                requestedSource ?: current.sourceLang,
                requestedTarget ?: current.targetLang,
            )
        }
        val at = maxOf(nowMs.coerceAtLeast(0L), current.lastActivityAtMs)
        val touched = current.copy(lastActivityAtMs = at)
        active = touched
        return touched
    }

    private fun openSession(nowMs: Long, sourceLang: String?, targetLang: String?): GameSession {
        val start = nowMs.coerceAtLeast(0L)
        val session = GameSession(
            id = "gs${nextSeq++}",
            startedAtMs = start,
            lastActivityAtMs = start,
            sourceLang = sourceLang ?: SessionPolicy.DEFAULT_SOURCE_LANG,
            targetLang = targetLang ?: SessionPolicy.DEFAULT_TARGET_LANG,
        )
        active = session
        return session
    }

    /** Closed session with [endMs] clamped to at least the start and last activity. */
    private fun finishLocked(session: GameSession, endMs: Long): GameSession {
        val ended = maxOf(endMs.coerceAtLeast(0L), session.lastActivityAtMs, session.startedAtMs)
        return session.copy(endedAtMs = ended)
    }

    private fun closeIdleLocked(nowMs: Long): GameSession? {
        val current = active ?: return null
        if (!SessionPolicy.isIdle(nowMs, current.lastActivityAtMs, idleGapMs)) return null
        // The idle tail after the last event is not part of the sitting.
        val closed = finishLocked(current, current.lastActivityAtMs)
        active = null
        appendCompleted(closed)
        return closed
    }

    private fun appendCompleted(session: GameSession) {
        completed.add(session)
        trimHistoryLocked()
    }

    private fun trimHistoryLocked() {
        while (completed.size > maxSessions) completed.removeAt(0)
    }

    private fun applyGrade(session: GameSession, canonical: String, word: String?): GameSession {
        val grades = LinkedHashMap(session.grades)
        val previous = grades[canonical] ?: 0
        grades[canonical] = if (previous == Int.MAX_VALUE) Int.MAX_VALUE else previous + 1
        val key = word?.let { SessionText.normalizeWord(it) }.orEmpty()
        val lookups = if (key.isEmpty()) {
            session.lookups
        } else {
            session.lookups.map { item ->
                if (SessionText.normalizeWord(item.word) == key) item.copy(status = canonical) else item
            }
        }
        return session.copy(grades = grades, lookups = lookups)
    }
}
