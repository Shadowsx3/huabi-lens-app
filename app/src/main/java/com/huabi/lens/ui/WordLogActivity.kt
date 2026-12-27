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
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.KnowledgeSummary
import com.huabi.lens.reader.study.WordKnowledgeStore
import com.huabi.lens.ui.retro.WordLogLogic
import com.huabi.lens.ui.retro.WordLogScreen
import com.huabi.lens.ui.retro.WordLogUiState
import com.huabi.lens.ui.retro.parseWordLogRows
import com.huabi.lens.vocab.states.LocalWordStates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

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
    private var localSummary: KnowledgeSummary = KnowledgeSummary()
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
            onBack = { finish() },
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
            val loaded = withContext(Dispatchers.IO) {
                val data = runCatching { CompanionHub.snapshotJson(appCtx) }.getOrNull()
                val entries = runCatching { WordKnowledgeStore.list(appCtx, lang) }.getOrDefault(emptyList())
                val summary = runCatching { WordKnowledgeStore.summary(appCtx, lang) }.getOrDefault(KnowledgeSummary())
                Triple(data, entries, summary)
            }
            snapshot = loaded.first
            localStates = loaded.second.associate { it.word to it.status }
            localKeys = loaded.second.mapTo(HashSet()) { it.word }
            localSummary = loaded.third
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
        val streak = stats?.optInt("streakDays", 0) ?: 0
        val wordsArr = data?.optJSONArray("words")
        val totalWords = wordsArr?.length() ?: 0
        val totalSentences = data?.optJSONObject("counts")?.optInt("sentences", 0) ?: 0
        val todayText = getString(R.string.word_log_stats_today, todayS, todayW)
        val baseCounts = getString(R.string.word_log_stats_counts, known, learning, totalWords, totalSentences)
        val countsText = if (localTotal > 0) {
            baseCounts + "\n" + getString(
                R.string.word_log_stats_local,
                localSummary.known,
                localSummary.learning,
                localSummary.reviewing,
                localSummary.ignored,
            )
        } else {
            baseCounts
        }
        val streakText = resources.getQuantityString(R.plurals.word_log_stats_streak, streak, streak)
        val rows = parseWordLogRows(
            data = data,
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

    override fun onDestroy() {
        searchHandler.removeCallbacks(applySearch)
        super.onDestroy()
    }

    private fun openWord(word: String) {
        startActivity(
            Intent(this, DictionaryLookupActivity::class.java)
                .putExtra(DictionaryLookupActivity.EXTRA_QUERY, word)
        )
    }

    companion object {
        private const val STATE_SEARCH = "word_log_search"
        private const val STATE_FILTER = "word_log_filter"
        private const val STATE_RENDER_LIMIT = "word_log_render_limit"
        private const val STATE_SCROLL = "word_log_scroll"
    }
}
