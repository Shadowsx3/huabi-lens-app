package com.huabi.lens.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.companion.CompanionHub
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.KnowledgeSummary
import com.huabi.lens.reader.study.WordKnowledgeStore
import com.huabi.lens.session.GameSession
import com.huabi.lens.session.GameSessionStore
import com.huabi.lens.ui.recap.LastSessionCard
import com.huabi.lens.ui.recap.SessionRecapActivity
import com.huabi.lens.ui.retro.WordLogLogic
import com.huabi.lens.ui.retro.WordLogScreen
import com.huabi.lens.ui.retro.WordLogUiState
import com.huabi.lens.ui.retro.parseWordLogRows
import com.huabi.lens.vocab.states.LocalWordStates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import com.huabi.lens.reader.study.WordKnowledge

/**
 * In-app word log and reading stats: the same sentence/word history the
 * companion web page shows, available on the phone without starting the
 * server. Search words, meanings or sentences; filter by local state or Sluka
 * status; tap a word to open it in the dictionary screen.
 *
 * Drawn by the retro Compose [WordLogScreen]. Snapshot loading, the 160 ms
 * search debounce, local `word_knowledge` state resolution, stats strings and
 * dictionary navigation stay here and follow the legacy behavior.
 */
class WordLogActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    private var snapshot: JSONObject? = null
    private var filter by mutableStateOf("all")
    private var renderLimit by mutableStateOf(WordLogLogic.RENDER_LIMIT_DEFAULT)
    private var searchText by mutableStateOf("")
    private var appliedQuery by mutableStateOf("")
    private var ui by mutableStateOf(WordLogUiState())
    private var ready = false
    private val searchHandler = Handler(Looper.getMainLooper())
    private val applySearch = Runnable { appliedQuery = searchText }
    private var localStates: Map<String, KnowledgeStatus> = emptyMap()
    private var localKeys: Set<String> = emptySet()
    private var localEntries: List<WordKnowledge> = emptyList()
    private var localMeaningMeta: LocalMeta = LocalMeta()
    private var localSummary: KnowledgeSummary = KnowledgeSummary()
    private var localReading: com.huabi.lens.reader.study.ReadingStatsSummary? = null
    private var localLookedUpToday: Int = 0
    private var lastSession by mutableStateOf<GameSession?>(null)
    private var sessionLoaded by mutableStateOf(false)
    private var restoredScroll = 0
    private var scrollState: ScrollState? = null

    @Composable
    override fun ComposeContent() {
        val scroll = rememberScrollState(initial = restoredScroll)
        DisposableEffect(scroll) {
            scrollState = scroll
            onDispose { if (scrollState === scroll) scrollState = null }
        }
        WordLogScreen(
            state = ui,
            searchText = searchText,
            appliedQuery = appliedQuery,
            filter = filter,
            renderLimit = renderLimit,
            scrollState = scroll,
            onQueryChange = ::onSearchChanged,
            onFilterChange = ::onFilterSelected,
            onShowMore = { renderLimit += WordLogLogic.RENDER_LIMIT_DEFAULT },
            onOpenWord = ::openWord,
            onShare = ::shareWordList,
            onBack = { finish() },
            sessionCard = if (sessionLoaded) {
                {
                    LastSessionCard(
                        session = lastSession,
                        nowMs = System.currentTimeMillis(),
                        onOpenRecap = ::openRecap,
                    )
                }
            } else {
                null
            },
        )
    }

    override fun onContentCreated(savedInstanceState: Bundle?) {
        if (savedInstanceState != null) {
            val restored = savedInstanceState.getString(STATE_SEARCH).orEmpty()
            searchText = restored
            appliedQuery = restored
            filter = savedInstanceState.getString(STATE_FILTER)
                ?.takeIf { key -> WordLogLogic.FILTERS.any { it.first == key } }
                ?: "all"
            renderLimit = savedInstanceState.getInt(STATE_RENDER_LIMIT, WordLogLogic.RENDER_LIMIT_DEFAULT)
                .coerceAtLeast(WordLogLogic.RENDER_LIMIT_DEFAULT)
            restoredScroll = savedInstanceState.getInt(STATE_SCROLL, 0).coerceAtLeast(0)
        }
        ready = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_SEARCH, searchText)
        outState.putString(STATE_FILTER, filter)
        outState.putInt(STATE_RENDER_LIMIT, renderLimit)
        outState.putInt(STATE_SCROLL, scrollState?.value ?: restoredScroll)
    }

    override fun onResume() {
        super.onResume()
        if (!ready) return
        lifecycleScope.launch {
            val appCtx = applicationContext
            val lang = LocalWordStates.langFor(Prefs(appCtx).sourceLangId.code)
            val sourceLang = Prefs(appCtx).sourceLangId
            val loaded = withContext(Dispatchers.IO) {
                val data = runCatching { CompanionHub.snapshotJson(appCtx) }.getOrNull()
                val entries = runCatching { WordKnowledgeStore.list(appCtx, lang) }.getOrDefault(emptyList())
                val summary = runCatching { WordKnowledgeStore.summary(appCtx, lang) }.getOrDefault(KnowledgeSummary())
                val meta = resolveLocalMeta(appCtx, data, entries, sourceLang)
                val reading = runCatching {
                    com.huabi.lens.reader.study.ReadingStatsStore.summary(appCtx)
                }.getOrNull()
                val startOfDay = java.time.LocalDate.now()
                    .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                val lookedToday = runCatching {
                    com.huabi.lens.reader.study.ReaderLookupLog.listRecent(
                        appCtx, com.huabi.lens.reader.study.ReaderLookupLog.MAX_ENTRIES,
                    ).count { it.timestamp >= startOfDay }
                }.getOrDefault(0)
                val session = runCatching { GameSessionStore.activeOrLastSession(appCtx) }.getOrNull()
                LoadedLocal(data, entries, summary, meta, reading, lookedToday, session)
            }
            snapshot = loaded.snapshot
            localEntries = loaded.entries
            localMeaningMeta = loaded.meta
            localStates = loaded.entries.associate { it.word to it.status }
            localKeys = loaded.entries.mapTo(HashSet()) { it.word }
            localSummary = loaded.summary
            localReading = loaded.reading
            localLookedUpToday = loaded.lookedUpToday
            lastSession = loaded.session
            sessionLoaded = true
            render()
        }
    }

    private fun onSearchChanged(value: String) {
        searchText = value
        renderLimit = WordLogLogic.RENDER_LIMIT_DEFAULT
        searchHandler.removeCallbacks(applySearch)
        searchHandler.postDelayed(applySearch, 160L)
    }

    private fun onFilterSelected(key: String) {
        filter = key
        renderLimit = WordLogLogic.RENDER_LIMIT_DEFAULT
        searchHandler.removeCallbacks(applySearch)
        appliedQuery = searchText
    }

    private fun statusLabel(status: Int): String = when (status) {
        5, 7 -> getString(R.string.word_log_status_known)
        6 -> getString(R.string.word_log_status_ignored)
        1 -> getString(R.string.sluka_status_l1)
        2 -> getString(R.string.sluka_status_l2)
        3 -> getString(R.string.sluka_status_l3)
        4 -> getString(R.string.sluka_status_l4)
        else -> getString(R.string.word_log_status_new)
    }

    private fun render() {
        val data = snapshot
        val stats = data?.optJSONObject("stats")
        val todayS = stats?.optInt("todaySentences", 0) ?: 0
        val todayW = stats?.optInt("todayWords", 0) ?: 0
        val localTotal = localSummary.total
        val known = if (localTotal > 0) localSummary.known else stats?.optInt("known", 0) ?: 0
        val learning = if (localTotal > 0) {
            localSummary.learning + localSummary.reviewing
        } else {
            stats?.optInt("learning", 0) ?: 0
        }
        val readingStats = localReading
        val streak = maxOf(stats?.optInt("streakDays", 0) ?: 0, readingStats?.currentStreakDays ?: 0)
        // Include locally graded words (reader, News, emulator) in the log,
        // not only words recorded by the companion overlay. Without this the
        // stats card could report learning words while the list said
        // "No words yet".
        val mergedData = mergeLocalWords(data, localEntries, localMeaningMeta)
        val wordsArr = mergedData?.optJSONArray("words")
        val totalWords = wordsArr?.length() ?: 0
        val totalSentences = data?.optJSONObject("counts")?.optInt("sentences", 0) ?: 0
        // The companion counts are kept separate from the on-device reader
        // stats below; suppress an all-zero companion line so the card does
        // not read "Today: 0 lines · 0 words" beside real local activity.
        val todayText = if (todayS > 0 || todayW > 0) {
            getString(R.string.word_log_stats_today, todayS, todayW)
        } else {
            ""
        }
        val baseCounts = getString(R.string.word_log_stats_counts, known, learning, totalWords, totalSentences)
        val countsText = buildString {
            append(baseCounts)
            if (localTotal > 0) {
                append("\n")
                append(
                    getString(
                        R.string.word_log_stats_local,
                        localSummary.known,
                        localSummary.learning,
                        localSummary.reviewing,
                        localSummary.ignored,
                    ),
                )
            }
            // Reader sessions live on this device (not in the companion
            // snapshot): show today's pages and looked-up words, so the card
            // does not say 0 lines / 0 words after a real reading session.
            val pages = readingStats?.todayPages ?: 0
            val words = localLookedUpToday
            if (pages > 0 || words > 0) {
                append("\n")
                append(getString(R.string.word_log_stats_reading, pages, words))
            }
        }
        val streakText = resources.getQuantityString(R.plurals.word_log_stats_streak, streak, streak)
        val rows = parseWordLogRows(
            data = mergedData,
            localStates = localStates,
            localKeys = localKeys,
            localLabel = { getString(LocalWordStates.labelRes(it)) },
            legacyLabel = ::statusLabel,
        )
        ui = WordLogUiState(
            todayText = todayText,
            countsText = countsText,
            streakText = streakText,
            rows = rows,
            loaded = true,
        )
    }

    private data class LoadedLocal(
        val snapshot: JSONObject?,
        val entries: List<WordKnowledge>,
        val summary: KnowledgeSummary,
        val meta: LocalMeta,
        val reading: com.huabi.lens.reader.study.ReadingStatsSummary? = null,
        val lookedUpToday: Int = 0,
        val session: GameSession? = null,
    )

    private data class LocalMeta(
        val meanings: Map<String, List<String>> = emptyMap(),
        val contexts: Map<String, String> = emptyMap(),
    )

    /**
     * Looks up short definitions and the last lookup sentence for the locally
     * graded words that the companion snapshot does not list yet, so merged
     * Word log rows carry a meaning and context instead of only a status.
     * Bounded and best-effort: each word is resolved through the same local
     * dictionary pipeline the lookup card uses, and a miss simply leaves the
     * meaning blank.
     */
    private suspend fun resolveLocalMeta(
        appCtx: android.content.Context,
        snapshot: JSONObject?,
        entries: List<WordKnowledge>,
        fallbackLang: SourceLangId,
    ): LocalMeta {
        if (entries.isEmpty()) return LocalMeta()
        val existing = HashSet<String>()
        snapshot?.optJSONArray("words")?.let { array ->
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                for (raw in listOf(obj.optString("word"), obj.optString("lookupForm"))) {
                    LocalWordStates.normalizeWord(raw).takeIf { it.isNotEmpty() }?.let { existing.add(it) }
                }
            }
        }
        val pending = entries.asSequence()
            .map { it to LocalWordStates.normalizeWord(it.word) }
            .filter { (_, key) -> key.isNotEmpty() && key !in existing }
            .distinctBy { it.second }
            .take(MAX_LOCAL_MEANING_LOOKUPS)
            .toList()
        if (pending.isEmpty()) return LocalMeta()
        val contexts = HashMap<String, String>()
        runCatching {
            com.huabi.lens.reader.study.ReaderLookupLog.listRecent(
                appCtx, com.huabi.lens.reader.study.ReaderLookupLog.MAX_ENTRIES,
            )
        }.getOrDefault(emptyList()).forEach { looked ->
            val sentence = looked.context.trim()
            if (sentence.isEmpty()) return@forEach
            val key = LocalWordStates.normalizeWord(looked.word)
            if (key.isNotEmpty() && key !in contexts) contexts[key] = sentence.take(200)
        }
        val out = HashMap<String, List<String>>()
        for ((entry, key) in pending) {
            val lang = SourceLangId.fromCode(entry.lang) ?: fallbackLang
            val resolved = runCatching {
                SourceWordLookup.resolve(
                    appCtx = appCtx,
                    lookupForm = entry.word,
                    reading = entry.reading,
                    surface = entry.word,
                    sourceLangId = lang,
                )
            }.getOrNull() ?: continue
            val meanings = resolved.data.senses
                .map { it.definition.replace('\n', ' ').trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(4)
            if (meanings.isNotEmpty()) out[key] = meanings
        }
        return LocalMeta(out, contexts)
    }

    /** Copies [data] and appends graded local words that the companion
     *  snapshot does not already list, so every saved word is visible here. */
    private fun mergeLocalWords(
        data: JSONObject?,
        entries: List<WordKnowledge>,
        meta: LocalMeta,
    ): JSONObject? {
        if (entries.isEmpty()) return data
        val existingWords = HashSet<String>()
        val words = JSONArray()
        data?.optJSONArray("words")?.let { array ->
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val word = obj.optString("word")
                val lookup = obj.optString("lookupForm")
                LocalWordStates.normalizeWord(word).takeIf { it.isNotEmpty() }?.let { existingWords.add(it) }
                LocalWordStates.normalizeWord(lookup).takeIf { it.isNotEmpty() }?.let { existingWords.add(it) }
                words.put(obj)
            }
        }
        var added = false
        for (entry in entries) {
            val key = LocalWordStates.normalizeWord(entry.word)
            if (key.isEmpty() || key in existingWords) continue
            existingWords.add(key)
            val meanings = JSONArray()
            meta.meanings[key].orEmpty().forEach { meanings.put(it) }
            words.put(
                JSONObject()
                    .put("word", entry.word)
                    .put("lookupForm", entry.word)
                    .put("reading", entry.reading)
                    .put("status", 0)
                    .put("meanings", meanings)
                    .put("sentence", meta.contexts[key].orEmpty()),
            )
            added = true
        }
        if (!added) return data
        return (data?.let { JSONObject(it.toString()) } ?: JSONObject()).put("words", words)
    }

    override fun onDestroy() {
        searchHandler.removeCallbacks(applySearch)
        super.onDestroy()
    }

    /** Shares the currently filtered words as a tab-separated table through
     *  the system share sheet (notes, files, email, Anki import tools, etc.).
     *  Nothing leaves the device unless the learner picks a destination. */
    private fun shareWordList() {
        val rows = WordLogLogic.filtered(ui.rows, filter, appliedQuery)
        if (rows.isEmpty()) {
            android.widget.Toast.makeText(this, R.string.word_log_share_empty, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val tsv = WordLogLogic.toTsv(rows)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.word_log_share_subject))
            putExtra(Intent.EXTRA_TEXT, tsv)
        }
        runCatching {
            startActivity(Intent.createChooser(send, getString(R.string.word_log_share_chooser)))
        }
    }

    private fun openWord(word: String) {
        startActivity(
            Intent(this, DictionaryLookupActivity::class.java)
                .putExtra(DictionaryLookupActivity.EXTRA_QUERY, word)
        )
    }

    /** Opens the session recap for the active or most recent game session. */
    private fun openRecap() {
        runCatching { startActivity(SessionRecapActivity.intent(this)) }
    }

    companion object {
        private const val STATE_SEARCH = "word_log_search"
        private const val STATE_FILTER = "word_log_filter"
        private const val STATE_RENDER_LIMIT = "word_log_render_limit"
        private const val STATE_SCROLL = "word_log_scroll"
        private const val MAX_LOCAL_MEANING_LOOKUPS = 60
    }
}
