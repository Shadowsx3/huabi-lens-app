package com.huabi.lens.companion

import android.content.Context
import android.util.Log
import com.huabi.lens.Prefs
import com.huabi.lens.model.TranslationResult
import com.huabi.lens.session.GameSessionStore
import com.huabi.lens.sluka.SlukaStore
import com.huabi.lens.vocab.states.WordStateActions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.Calendar
import java.util.concurrent.Executors

/**
 * The data behind the local-network companion web page: the latest captured
 * screen, the sentences that were translated, and the words that were looked
 * up (definitions, readings, grammar notes, Sluka status).
 *
 * Everything is kept in memory and persisted to `companion_log.json` so a
 * second device can open the page later and still see the last session. The
 * hub only collects data; [CompanionServer] is the read-only HTTP face.
 */
object CompanionHub {

    private const val TAG = "CompanionHub"
    private const val MAX_SENTENCES = CompanionScreenDigest.MAX_HISTORY
    private const val MAX_WORDS = 800
    private const val RECENT_FRAMES = 8
    /** Auto mode expires when the page stops asking for frames. */
    private const val AUTO_IDLE_MS = 60_000L
    private const val STATS_DAYS = 14
    private const val LOG_FILE = "companion_log.json"
    private const val PORT_FIRST = 8765
    private const val PORT_LAST = 8775

    private data class SentenceEntry(
        val id: String,
        val at: Long,
        val text: String,
        val translation: String,
        val sourceLang: String,
        val targetLang: String,
    )

    private class WordEntry(
        val key: String,
        var word: String,
        var lookupForm: String,
        var reading: String?,
        var meanings: List<String>,
        var grammar: List<String>,
        var status: Int,
        var statusLabel: String?,
        var sentence: String?,
        var sourceLang: String,
        var targetLang: String,
        var at: Long,
    )

    /** A recent screen preview frame. Kept in memory (never persisted) so a
     *  tap can be resolved against the exact image the page showed, even while
     *  Auto mode or a remote sender is pushing newer frames. */
    private class Frame(val at: Long, val bytes: ByteArray, val source: String)

    private val lock = Any()
    private val sentences = ArrayList<SentenceEntry>()
    private val words = HashMap<String, WordEntry>()
    /** Local day key -> [sentences added, unique words looked up] for the
     *  activity calendar. Persisted so streaks survive the capped log. */
    private val dayTotals = HashMap<String, IntArray>()
    private val recentFrames = ArrayDeque<Frame>()
    private var screenBytes: ByteArray? = null
    private var screenAt: Long = 0L
    private var screenSource: String = ""
    private var currentText = ""
    private var currentTranslation = ""
    private var currentAt = 0L
    private var currentId = ""
    private var currentSourceLang = ""
    private var currentTargetLang = ""
    private var sourceLang = "ja"
    private var targetLang = "en"
    /** Explicit Auto mode from the companion page. Off by default: opening
     *  the page never starts captures on its own. Expires when the page stops
     *  asking for frames, so a closed tab cannot leave the phone scanning. */
    private var autoOn = false
    private var autoAt = 0L
    @Volatile private var updatedAt: Long = 0L
    private var revision: Long = 0L
    private var snapshotCache: JSONObject? = null
    private var snapshotCacheKey: String? = null
    private var loaded = false
    private var savedOnce = false
    @Volatile private var token: String = ""
    @Volatile private var port: Int = 0
    private var server: CompanionServer? = null
    private val saver = Executors.newSingleThreadExecutor { r ->
        Thread(r, "CompanionSave").apply { isDaemon = true }
    }
    private val random = SecureRandom()

    // ── Recording ─────────────────────────────────────────────────────────

    /** Record one finished capture: refresh the companion screen preview and
     *  fold the OCR result into the stable "on screen now" line and sentence
     *  history. Compact tap-to-lookup captures carry a screenshot and no
     *  translation, so they refresh the screen and current line without
     *  adding an untranslated row. Reading the JPEG happens off the main
     *  thread; terminalStateFor calls this on the service's Main scope. */
    fun onCapture(context: Context, result: TranslationResult) {
        recordCapture(context, result, readScreenSync = false)
    }

    /** Same as [onCapture] but reads the screenshot before returning. Used by
     *  the companion's explicit Scan now endpoint so the response and the next
     *  state poll already carry the fresh screen and current line. */
    fun onCaptureNow(context: Context, result: TranslationResult) {
        recordCapture(context, result, readScreenSync = true)
    }

    private fun recordCapture(context: Context, result: TranslationResult, readScreenSync: Boolean) {
        val app = context.applicationContext
        ensureLoaded(app)
        val src = result.langContext.sourceLangId.code
        val tgt = result.langContext.targetLang
        val now = System.currentTimeMillis()
        val logChanged = synchronized(lock) {
            applyCaptureTextLocked(result.originalText, result.translatedText, src, tgt, now)
        }
        if (logChanged) {
            updatedAt = System.currentTimeMillis()
            scheduleSave(app)
        }
        // Game session bookkeeping (roadmap F3): a capture with readable text
        // counts toward the current game session. Separate from the companion
        // log and best-effort, so a session write never disrupts a capture.
        if (result.originalText.isNotBlank()) {
            runCatching {
                GameSessionStore.recordCapture(app, sourceLang = src, targetLang = tgt, nowMs = now)
            }.onFailure { Log.w(TAG, "could not record game session capture: ${it.message}") }
        }
        val path = result.screenshotPath
        if (!path.isNullOrBlank()) {
            if (readScreenSync) {
                val bytes = runCatching { File(path).readBytes() }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    recordFrameLocked(bytes, System.currentTimeMillis(), "capture")
                }
            } else {
                saver.execute {
                    val bytes = runCatching { File(path).readBytes() }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) {
                        recordFrameLocked(bytes, System.currentTimeMillis(), "capture")
                    }
                }
            }
        }
    }

    /** Caller holds [lock]. Folds OCR text into the history and current line;
     *  returns true when anything shown by the page changed. */
    private fun applyCaptureTextLocked(
        rawText: String,
        rawTranslation: String,
        src: String,
        tgt: String,
        now: Long,
    ): Boolean {
        val original = rawText.trim()
        if (original.isEmpty()) return false
        val entries = sentences.map {
            CompanionScreenDigest.Entry(it.id, it.at, it.text, it.translation)
        }
        val newId = "$now-${random.nextInt(1_000_000)}"
        val update = CompanionScreenDigest.merge(entries, original, rawTranslation, now, newId)
        var changed = false
        if (update.currentMatchedExisting || update.currentText.isNotEmpty()) {
            val prevText = currentText
            val prevTr = currentTranslation
            val prevAt = currentAt
            currentText = update.currentText
            currentTranslation = update.currentTranslation
            currentAt = now
            currentId = update.currentId
            currentSourceLang = src
            currentTargetLang = tgt
            if (prevText != currentText || prevTr != currentTranslation || prevAt != currentAt) changed = true
            sourceLang = src
            targetLang = tgt
        }
        if (update.historyChanged) {
            val oldById = HashMap<String, SentenceEntry>()
            for (s in sentences) oldById[s.id] = s
            sentences.clear()
            for (e in update.entries) {
                val old = oldById[e.id]
                if (old != null) {
                    sentences.add(old.copy(text = e.text, translation = e.translation))
                } else {
                    sentences.add(
                        SentenceEntry(
                            id = e.id,
                            at = e.at,
                            text = e.text,
                            translation = e.translation,
                            sourceLang = src,
                            targetLang = tgt,
                        ),
                    )
                }
            }
            while (sentences.size > MAX_SENTENCES) sentences.removeAt(sentences.size - 1)
            if (update.newEntryAdded) bumpDayLocked(dayKeyFor(now), sentenceDelta = 1)
            changed = true
        }
        return changed
    }

    /** Store a fresh preview frame (capture, explicit scan preview, Auto mode
     *  frame or frame pushed by a remote sender). Memory only; the companion
     *  log itself is unchanged. Returns the frame's timestamp. */
    fun recordFrame(context: Context, bytes: ByteArray, source: String): Long {
        if (bytes.isEmpty()) return 0L
        ensureLoaded(context.applicationContext)
        return recordFrameLocked(bytes, System.currentTimeMillis(), source)
    }

    /** Caller holds no lock. Caller holds [lock] for [recordFrameLocked]. */
    private fun recordFrameLocked(bytes: ByteArray, now: Long, source: String): Long = synchronized(lock) {
        val at = if (now > screenAt) now else screenAt + 1
        screenBytes = bytes
        screenAt = at
        screenSource = source
        recentFrames.addLast(Frame(at, bytes, source))
        while (recentFrames.size > RECENT_FRAMES) recentFrames.removeFirst()
        at
    }

    /** A scan finished with no readable text: show its screenshot and clear
     *  the "on screen now" line so the page does not keep showing the previous
     *  line as if it were still on screen. */
    fun onNoText(context: Context, screenshotPath: String?) {
        val app = context.applicationContext
        ensureLoaded(app)
        val now = System.currentTimeMillis()
        if (!screenshotPath.isNullOrBlank()) {
            val bytes = runCatching { File(screenshotPath).readBytes() }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) recordFrameLocked(bytes, now, "scan")
        }
        markNoTextLocked(app, now)
    }

    /** A scan updated only the preview image (OCR pipeline unavailable):
     *  clear the stale current line so text and picture stay in sync. */
    fun onPreviewOnly(context: Context, frameAt: Long) {
        val app = context.applicationContext
        ensureLoaded(app)
        markNoTextLocked(app, if (frameAt > 0L) frameAt else System.currentTimeMillis())
    }

    private fun markNoTextLocked(app: Context, now: Long) {
        val prefs = Prefs(app)
        synchronized(lock) {
            currentText = ""
            currentTranslation = ""
            currentAt = now
            currentId = ""
            currentSourceLang = prefs.sourceLangId.code
            currentTargetLang = prefs.targetLang
        }
        updatedAt = System.currentTimeMillis()
        scheduleSave(app)
    }

    /** Bytes of the exact frame shown at [frameAt], so a tap resolves against
     *  the picture on screen even while newer frames arrive. Falls back to the
     *  latest frame when that timestamp is no longer cached. */
    fun frameBytes(frameAt: Long): ByteArray? = synchronized(lock) {
        if (frameAt > 0L) {
            for (i in recentFrames.size - 1 downTo 0) {
                val f = recentFrames[i]
                if (f.at == frameAt) return f.bytes
            }
        }
        screenBytes
    }

    fun screenCapturedAt(): Long = synchronized(lock) { screenAt }

    fun screenSource(): String = synchronized(lock) { screenSource }

    // ── Explicit Auto mode ────────────────────────────────────────────────

    /** Turn Auto mode on or off from the companion page. Auto starts off so
     *  opening the page never captures the phone screen on its own. */
    fun setAutoMode(on: Boolean) {
        synchronized(lock) {
            autoOn = on
            autoAt = if (on) System.currentTimeMillis() else 0L
        }
    }

    /** Keep Auto mode alive while the page is actively asking for frames.
     *  The companion page also sends a lightweight /api/live heartbeat while
     *  Auto is paused (Options open, another tab, hidden page) so a 60 s
     *  grace window covers both pauses and brief network hiccups. */
    fun noteAutoActivity() {
        synchronized(lock) {
            if (autoOn) autoAt = System.currentTimeMillis()
        }
    }

    /** True only while Auto was explicitly turned on and the page is still
     *  requesting frames (or a scan) within [AUTO_IDLE_MS]. */
    fun isAutoActive(now: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        autoActiveLocked(now)
    }

    private fun autoActiveLocked(now: Long): Boolean = autoOn && now - autoAt <= AUTO_IDLE_MS

    fun currentJson(): JSONObject = synchronized(lock) {
        JSONObject()
            .put("text", currentText)
            .put("translation", currentTranslation)
            .put("at", currentAt)
            .put("id", currentId)
    }

    /** Add a sentence from the companion page (pasted text / text hooker).
     *  Newest first; a fast ML Kit translation may be supplied by the caller. */
    fun addSentence(context: Context, text: String, translation: String = "") {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val app = context.applicationContext
        ensureLoaded(app)
        val prefs = Prefs(app)
        val cleanTr = translation.trim()
        var changed = false
        synchronized(lock) {
            val first = sentences.firstOrNull()
            val duplicateText = first != null && first.text == clean
            if (duplicateText && (first!!.translation == cleanTr || (first.translation.isEmpty() && cleanTr.isEmpty()))) {
                // exact duplicate: leave the log alone
            } else if (duplicateText && (first!!.translation.isEmpty() || cleanTr.isEmpty())) {
                // Same line came back with its translation filled in (or empty
                // retry): replace instead of stacking a second copy.
                sentences[0] = first.copy(translation = cleanTr.ifEmpty { first.translation })
                changed = true
            } else {
                val now = System.currentTimeMillis()
                sentences.add(
                    0,
                    SentenceEntry(
                        id = "$now-${random.nextInt(1_000_000)}",
                        at = now,
                        text = clean,
                        translation = cleanTr,
                        sourceLang = prefs.sourceLangId.code,
                        targetLang = prefs.targetLang,
                    ),
                )
                while (sentences.size > MAX_SENTENCES) sentences.removeAt(sentences.size - 1)
                bumpDayLocked(dayKeyFor(now), sentenceDelta = 1)
                changed = true
            }
        }
        if (changed) {
            updatedAt = System.currentTimeMillis()
            scheduleSave(app)
        }
    }

    /** Record a word lookup from any word surface (compact card, drag lens,
     *  results page, camera review). The key is language + dictionary form,
     *  so looking up the same word again refreshes its entry instead of
     *  duplicating it. */
    fun onWordLookup(
        context: Context,
        word: String,
        lookupForm: String,
        reading: String?,
        meanings: List<String>,
        grammar: List<String>,
        sentence: String?,
        sourceLang: String,
        targetLang: String,
    ) {
        if (word.isBlank()) return
        if (meanings.isEmpty() && grammar.isEmpty()) return
        val app = context.applicationContext
        ensureLoaded(app)
        val slukaLang = SlukaStore.langFor(sourceLang)
        val status = SlukaStore.statusFor(app, slukaLang, lookupForm, word, reading.orEmpty())
        val label = SlukaStore.statusLabel(app, status)
        val cleanMeanings = meanings.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(8)
        val cleanGrammar = grammar.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(12)
        val now = System.currentTimeMillis()
        val key = sourceLang + "\u0000" + lookupForm.ifBlank { word }
        synchronized(lock) {
            val todayKey = dayKeyFor(now)
            val existing = words[key]
            if (existing != null) {
                // Re-looking up an already logged word refreshes its content
                // without moving its activity day, order or original context.
                existing.word = word
                if (lookupForm.isNotBlank()) existing.lookupForm = lookupForm
                if (!reading.isNullOrBlank()) existing.reading = reading
                if (cleanMeanings.isNotEmpty()) existing.meanings = cleanMeanings
                if (cleanGrammar.isNotEmpty()) existing.grammar = cleanGrammar
                if (status > 0) {
                    existing.status = status
                    existing.statusLabel = label
                }
                if (existing.sentence.isNullOrBlank() && !sentence.isNullOrBlank()) {
                    existing.sentence = sentence.trim()
                }
                existing.targetLang = targetLang
            } else {
                words[key] = WordEntry(
                    key = key,
                    word = word,
                    lookupForm = lookupForm,
                    reading = reading?.takeIf { it.isNotBlank() },
                    meanings = cleanMeanings,
                    grammar = cleanGrammar,
                    status = status,
                    statusLabel = label,
                    sentence = sentence?.trim()?.takeIf { it.isNotBlank() },
                    sourceLang = sourceLang,
                    targetLang = targetLang,
                    at = now,
                )
                bumpDayLocked(todayKey, wordDelta = 1)
                while (words.size > MAX_WORDS) {
                    val oldest = words.values.minByOrNull { it.at } ?: break
                    words.remove(oldest.key)
                }
            }
        }
        updatedAt = now
        scheduleSave(app)
        // Game session bookkeeping (roadmap F3): every logged word lookup
        // counts once toward the current game session, separate from the
        // companion log and best-effort so a session write never breaks it.
        runCatching {
            val sessionWord = lookupForm.ifBlank { word }
            val localStatus = WordStateActions.entryOf(app, sourceLang, sessionWord)?.status?.name
                ?: com.huabi.lens.reader.study.KnowledgeStatus.NEW.name
            GameSessionStore.recordLookup(
                context = app,
                word = sessionWord,
                reading = reading,
                status = localStatus,
                sourceLang = sourceLang,
                targetLang = targetLang,
            )
        }.onFailure { Log.w(TAG, "could not record game session lookup: ${it.message}") }
    }

    /** Reflect a status grade made on the companion page in the word log
     *  at once (the Sluka cache itself is updated by the caller). */
    fun markWordStatus(context: Context, lang: String, word: String, lookupForm: String, status: Int) {
        val app = context.applicationContext
        ensureLoaded(app)
        val key = lang + "\u0000" + lookupForm.ifBlank { word }
        synchronized(lock) {
            val entry = words[key] ?: words.values.firstOrNull {
                it.word == word && SlukaStore.langFor(it.sourceLang) == lang
            } ?: return
            entry.status = status
            entry.statusLabel = null
            // Status-only update: leave `at` and dayTotals alone so the word's
            // reading-activity bucket is not silently moved.
        }
        updatedAt = System.currentTimeMillis()
        scheduleSave(app)
    }

    fun markWordKnown(context: Context, lang: String, word: String, lookupForm: String) {
        markWordStatus(context, lang, word, lookupForm, SlukaStore.STATUS_KNOWN)
    }

    // ── Server lifecycle ──────────────────────────────────────────────────

    fun isServerRunning(): Boolean = synchronized(lock) { server != null }

    /** Start the LAN web server. Returns the addresses to open on the second
     *  device (token included), or a failure when no port can be bound. */
    fun startServer(context: Context): Result<List<String>> {
        val app = context.applicationContext
        synchronized(lock) {
            server?.let { return Result.success(urlsLocked()) }
            ensureLoadedLocked(app)
            val chosenToken = (1..10).map { TOKEN_CHARS[random.nextInt(TOKEN_CHARS.length)] }.joinToString("")
            var bound: CompanionServer? = null
            var chosenPort = 0
            for (p in PORT_FIRST..PORT_LAST) {
                val s = CompanionServer(app, chosenToken, p)
                if (s.start()) {
                    bound = s
                    chosenPort = p
                    break
                }
            }
            if (bound == null) {
                return Result.failure(IllegalStateException("No free port between $PORT_FIRST and $PORT_LAST."))
            }
            server = bound
            token = chosenToken
            port = chosenPort
            CompanionNsd.startAdvertising(app, chosenPort, chosenToken)
            return Result.success(urlsLocked())
        }
    }

    fun stopServer() {
        val s = synchronized(lock) {
            val old = server
            server = null
            token = ""
            port = 0
            old
        }
        CompanionNsd.stopAdvertising()
        s?.stop()
    }

    fun serverSummary(context: Context): String {
        if (!isServerRunning()) return context.getString(com.huabi.lens.R.string.companion_summary_off)
        val urls = serverUrls()
        val host = urls.firstOrNull()?.substringAfter("://")?.substringBefore("/") ?: ""
        return if (host.isNotEmpty()) {
            context.getString(com.huabi.lens.R.string.companion_summary_on, host)
        } else {
            context.getString(com.huabi.lens.R.string.companion_summary_no_wifi)
        }
    }

    fun serverUrls(): List<String> = synchronized(lock) { urlsLocked() }

    /** The per-start token, for the mDNS advertisement. */
    fun serviceToken(): String = synchronized(lock) { token }

    /** The bound port, for the mDNS advertisement. */
    fun servicePort(): Int = synchronized(lock) { port }

    private fun urlsLocked(): List<String> {
        if (server == null || token.isEmpty() || port == 0) return emptyList()
        return localAddresses().map { "http://$it:$port/?token=$token" }
    }

    private fun localAddresses(): List<String> {
        val out = ArrayList<String>()
        try {
            val ifs = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            while (ifs.hasMoreElements()) {
                val nif = ifs.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        addr.hostAddress?.let { if (it !in out) out.add(it) }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not list network addresses: ${e.message}")
        }
        return out
    }

    // ── Read-only view for the server ─────────────────────────────────────

    fun token(): String = token

    fun screenBytes(): ByteArray? = synchronized(lock) { screenBytes }

    fun snapshotJson(context: Context): JSONObject {
        ensureLoaded(context.applicationContext)
        val prefs = Prefs(context.applicationContext)
        synchronized(lock) {
            val dayKey = dayKeyOf(Calendar.getInstance())
            val now = System.currentTimeMillis()
            val autoActive = autoActiveLocked(now)
            val key = "$revision|$updatedAt|$screenAt|$screenSource|$currentAt|$currentText|$currentTranslation|$autoActive|${prefs.sourceLangId.code}|${prefs.targetLang}|${prefs.accentName}|$dayKey|${sentences.size}|${words.size}"
            snapshotCache?.takeIf { snapshotCacheKey == key }?.let { return it }
            val root = JSONObject()
            root.put("server", "Huabi Lens companion")
            root.put("protocol", 1)
            root.put("updatedAt", updatedAt)
            root.put("sourceLang", prefs.sourceLangId.code)
            root.put("targetLang", prefs.targetLang)
            // The companion's accent picker follows the app accent until the
            // user overrides it locally in Options.
            root.put("accent", prefs.accent.name.lowercase(java.util.Locale.ROOT))
            val screen = JSONObject()
                .put("hasScreenshot", screenBytes != null)
                .put("capturedAt", screenAt)
                .put("source", screenSource)
            root.put("screen", screen)
            // "On screen now": the latest stable line and translation. Its
            // own timestamp is separate from the history so a repeated scan
            // refreshes the current line without duplicating the log.
            root.put(
                "current",
                JSONObject()
                    .put("text", currentText)
                    .put("translation", currentTranslation)
                    .put("at", currentAt)
                    .put("id", currentId)
                    .put("sourceLang", currentSourceLang.ifEmpty { prefs.sourceLangId.code })
                    .put("targetLang", currentTargetLang.ifEmpty { prefs.targetLang }),
            )
            root.put("auto", JSONObject().put("on", autoActive))
            val sArr = JSONArray()
            for (s in sentences) {
                sArr.put(
                    JSONObject()
                        .put("id", s.id)
                        .put("at", s.at)
                        .put("text", s.text)
                        .put("translation", s.translation)
                        .put("sourceLang", s.sourceLang)
                        .put("targetLang", s.targetLang),
                )
            }
            root.put("sentences", sArr)
            val wArr = JSONArray()
            for (w in words.values.sortedByDescending { it.at }) {
                val o = JSONObject()
                    .put("word", w.word)
                    .put("lookupForm", w.lookupForm)
                    .put("reading", w.reading ?: "")
                    .put("meanings", JSONArray(w.meanings))
                    .put("grammar", JSONArray(w.grammar))
                    .put("status", w.status)
                    .put("statusLabel", w.statusLabel ?: "")
                    .put("sentence", w.sentence ?: "")
                    .put("sourceLang", w.sourceLang)
                    .put("targetLang", w.targetLang)
                    .put("at", w.at)
                wArr.put(o)
            }
            root.put("words", wArr)
            root.put("counts", JSONObject().put("sentences", sentences.size).put("words", words.size))
            root.put("stats", statsLocked())
            snapshotCache = root
            snapshotCacheKey = key
            return root
        }
    }

    private fun dayKeyFor(ts: Long): String {
        val c = Calendar.getInstance()
        c.timeInMillis = ts
        return dayKeyOf(c)
    }

    /** Bumps one persisted day bucket. Caller holds [lock]. */
    private fun bumpDayLocked(dayKey: String, sentenceDelta: Int = 0, wordDelta: Int = 0) {
        if (dayKey.isEmpty()) return
        val bucket = dayTotals.getOrPut(dayKey) { IntArray(2) }
        bucket[0] = (bucket[0] + sentenceDelta).coerceAtLeast(0)
        bucket[1] = (bucket[1] + wordDelta).coerceAtLeast(0)
        if (bucket[0] == 0 && bucket[1] == 0) dayTotals.remove(dayKey)
    }

    /** Reading statistics derived from persisted day buckets (so the capped
     *  logs never reset a streak) and live word statuses. Caller holds [lock]. */
    private fun statsLocked(): JSONObject {
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        val todayKey = dayKeyOf(cal)
        val perDay = dayTotals
        var known = 0
        var learning = 0
        for (w in words.values) {
            if (w.status == 5 || w.status == 7) known++ else if (w.status in 1..4) learning++
        }

        // Noon keeps day stepping away from daylight-saving gaps at midnight.
        cal.timeInMillis = now
        cal.set(Calendar.HOUR_OF_DAY, 12)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        // A streak may end today or yesterday (today not yet active).
        if (!perDay.containsKey(todayKey)) cal.add(Calendar.DAY_OF_MONTH, -1)
        var streak = 0
        while (perDay.containsKey(dayKeyOf(cal))) {
            streak++
            cal.add(Calendar.DAY_OF_MONTH, -1)
        }

        val days = JSONArray()
        cal.timeInMillis = now
        cal.set(Calendar.HOUR_OF_DAY, 12)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.add(Calendar.DAY_OF_MONTH, -(STATS_DAYS - 1))
        for (i in 0 until STATS_DAYS) {
            val key = dayKeyOf(cal)
            val bucket = perDay[key]
            days.put(
                JSONObject()
                    .put("date", key)
                    .put("sentences", bucket?.get(0) ?: 0)
                    .put("words", bucket?.get(1) ?: 0),
            )
            cal.add(Calendar.DAY_OF_MONTH, 1)
        }

        val today = perDay[todayKey]
        return JSONObject()
            .put("dayKey", todayKey)
            .put("todaySentences", today?.get(0) ?: 0)
            .put("todayWords", today?.get(1) ?: 0)
            .put("known", known)
            .put("learning", learning)
            .put("activeDays", perDay.values.count { it[0] + it[1] > 0 })
            .put("streakDays", streak)
            .put("days", days)
    }

    private fun dayKeyOf(cal: Calendar): String =
        "${cal.get(Calendar.YEAR)}-${twoDigits(cal.get(Calendar.MONTH) + 1)}-${twoDigits(cal.get(Calendar.DAY_OF_MONTH))}"

    private fun twoDigits(n: Int): String = if (n < 10) "0$n" else n.toString()

    // ── Persistence ───────────────────────────────────────────────────────

    private fun ensureLoaded(context: Context) {
        synchronized(lock) { ensureLoadedLocked(context.applicationContext) }
    }

    private fun ensureLoadedLocked(app: Context) {
        if (loaded) return
        loaded = true
        val f = File(app.filesDir, LOG_FILE)
        if (!f.exists()) return
        runCatching {
            val root = JSONObject(f.readText(Charsets.UTF_8))
            val sArr = root.optJSONArray("sentences") ?: JSONArray()
            for (i in 0 until sArr.length()) {
                val o = sArr.optJSONObject(i) ?: continue
                sentences.add(
                    SentenceEntry(
                        o.optString("id"),
                        o.optLong("at"),
                        o.optString("text"),
                        o.optString("translation"),
                        o.optString("sourceLang", "ja"),
                        o.optString("targetLang", "en"),
                    ),
                )
            }
            val dObj = root.optJSONObject("dayTotals")
            if (dObj != null) {
                val keys = dObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val arr = dObj.optJSONArray(k) ?: continue
                    dayTotals[k] = IntArray(2) { arr.optInt(it, 0) }
                }
            }
            val wArr = root.optJSONArray("words") ?: JSONArray()
            for (i in 0 until wArr.length()) {
                val o = wArr.optJSONObject(i) ?: continue
                val word = o.optString("word")
                if (word.isEmpty()) continue
                val src = o.optString("sourceLang", "ja")
                val lookup = o.optString("lookupForm", word)
                val key = src + "\u0000" + lookup
                words[key] = WordEntry(
                    key = key,
                    word = word,
                    lookupForm = lookup,
                    reading = o.optString("reading").takeIf { it.isNotBlank() },
                    meanings = stringsOf(o.optJSONArray("meanings")),
                    grammar = stringsOf(o.optJSONArray("grammar")),
                    status = o.optInt("status", 0),
                    statusLabel = o.optString("statusLabel").takeIf { it.isNotBlank() },
                    sentence = o.optString("sentence").takeIf { it.isNotBlank() },
                    sourceLang = src,
                    targetLang = o.optString("targetLang", "en"),
                    at = o.optLong("at"),
                )
            }
            val cur = root.optJSONObject("current")
            if (cur != null) {
                currentText = cur.optString("text")
                currentTranslation = cur.optString("translation")
                currentAt = cur.optLong("at", 0L)
                currentId = cur.optString("id")
                currentSourceLang = cur.optString("sourceLang")
                currentTargetLang = cur.optString("targetLang")
            }
            updatedAt = root.optLong("updatedAt", 0L)
            if (dayTotals.isEmpty()) {
                // Older logs have no persisted buckets: rebuild them once
                // from the rows they still carry.
                for (s in sentences) if (s.at > 0L) bumpDayLocked(dayKeyFor(s.at), sentenceDelta = 1)
                val seenWordDays = HashSet<String>()
                for (w in words.values) if (w.at > 0L) {
                    val dk = dayKeyFor(w.at)
                    if (seenWordDays.add(dk + "\u0000" + w.key)) bumpDayLocked(dk, wordDelta = 1)
                }
            }
        }.onFailure { Log.w(TAG, "could not read companion log: ${it.message}") }
    }

    private fun stringsOf(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotEmpty() }?.let { out.add(it) }
        return out
    }

    /** Writes the log off the main thread, one write at a time. */
    private fun scheduleSave(app: Context) {
        val snapshot = synchronized(lock) {
            revision++
            val root = JSONObject()
            root.put("updatedAt", updatedAt)
            val sArr = JSONArray()
            for (s in sentences) {
                sArr.put(
                    JSONObject()
                        .put("id", s.id).put("at", s.at).put("text", s.text)
                        .put("translation", s.translation).put("sourceLang", s.sourceLang)
                        .put("targetLang", s.targetLang),
                )
            }
            root.put("sentences", sArr)
            val wArr = JSONArray()
            for (w in words.values) {
                wArr.put(
                    JSONObject()
                        .put("word", w.word).put("lookupForm", w.lookupForm)
                        .put("reading", w.reading ?: "")
                        .put("meanings", JSONArray(w.meanings))
                        .put("grammar", JSONArray(w.grammar))
                        .put("status", w.status).put("statusLabel", w.statusLabel ?: "")
                        .put("sentence", w.sentence ?: "")
                        .put("sourceLang", w.sourceLang).put("targetLang", w.targetLang)
                        .put("at", w.at),
                )
            }
            root.put("words", wArr)
            val dObj = JSONObject()
            for ((k, v) in dayTotals) dObj.put(k, JSONArray().put(v[0]).put(v[1]))
            root.put("dayTotals", dObj)
            root.put(
                "current",
                JSONObject()
                    .put("text", currentText)
                    .put("translation", currentTranslation)
                    .put("at", currentAt)
                    .put("id", currentId)
                    .put("sourceLang", currentSourceLang)
                    .put("targetLang", currentTargetLang),
            )
            root.toString()
        }
        saver.execute {
            runCatching {
                if (!savedOnce) { savedOnce = true }
                val f = File(app.filesDir, LOG_FILE)
                val tmp = File(app.filesDir, "$LOG_FILE.tmp")
                tmp.writeText(snapshot, Charsets.UTF_8)
                if (!tmp.renameTo(f)) {
                    f.writeText(snapshot, Charsets.UTF_8)
                    tmp.delete()
                }
            }.onFailure { Log.w(TAG, "could not save companion log: ${it.message}") }
        }
    }

    private const val TOKEN_CHARS = "abcdefghjkmnpqrstuvwxyz23456789"
}
