package com.huabi.lens.ui

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.grammar.ChineseGrammarDatabase
import com.huabi.lens.grammar.GrammarDatabase
import com.huabi.lens.grammar.GrammarPoint
import com.huabi.lens.grammar.KoreanGrammarDatabase
import com.huabi.lens.ui.retro.GRAMMAR_FILTER_ALL
import com.huabi.lens.ui.retro.GRAMMAR_LEVEL_FILTERS
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ui.retro.GrammarGuideScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Offline grammar reference: all 588 bundled Japanese grammar points (N5 to
 * N1) with meanings, formation, notes and examples. Search by pattern, reading,
 * meaning or tag, filter by JLPT level, and tap a point to expand the details.
 *
 * The screen is the retro Compose [GrammarGuideScreen]; loading, level/search
 * filtering (through [GrammarDatabase.all] / [GrammarDatabase.search]) and the
 * expanded card state stay here, so the search ranking and counts are
 * unchanged from the legacy XML list. Search runs off the main thread on a
 * short debounce so typing stays smooth; filter, expanded card and scroll
 * position survive recreation.
 */
class GrammarGuideActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    private var allPoints by mutableStateOf<List<GrammarPoint>>(emptyList())
    private var loaded by mutableStateOf(false)
    private var levelFilter by mutableStateOf(GRAMMAR_FILTER_ALL)
    private var query by mutableStateOf("")
    private var shown by mutableStateOf<List<GrammarPoint>>(emptyList())
    private var expandedId by mutableStateOf<String?>(null)

    private var scrollIndex = 0
    private var scrollOffset = 0
    private var searchJob: Job? = null

    /** True while the app reads Korean: the guide then shows the Korean
     *  grammar library (A1-B2) instead of the Japanese JLPT library. */
    private var koreanMode = false
    /** True while the app reads Chinese: the guide then shows the Chinese
     *  grammar library (HSK 1-6) instead of the Japanese JLPT library. */
    private var chineseMode = false
    private var preferTraditional = false
    private var levelFilters: List<String> = GRAMMAR_LEVEL_FILTERS

    override fun onContentCreated(savedInstanceState: Bundle?) {
        val source = Prefs(this).sourceLangId
        koreanMode = source == SourceLangId.KO
        chineseMode = source == SourceLangId.ZH || source == SourceLangId.ZH_HANT
        preferTraditional = source == SourceLangId.ZH_HANT
        levelFilters = when {
            koreanMode -> listOf(GRAMMAR_FILTER_ALL) + KoreanGrammarDatabase.LEVELS
            chineseMode -> listOf(GRAMMAR_FILTER_ALL) + ChineseGrammarDatabase.LEVELS
            else -> GRAMMAR_LEVEL_FILTERS
        }
        if (savedInstanceState != null) {
            query = savedInstanceState.getString(STATE_QUERY).orEmpty()
            levelFilter = savedInstanceState.getString(STATE_LEVEL)
                ?.takeIf { it in levelFilters }
                ?: GRAMMAR_FILTER_ALL
            expandedId = savedInstanceState.getString(STATE_EXPANDED)
            scrollIndex = savedInstanceState.getInt(STATE_SCROLL_INDEX, 0)
            scrollOffset = savedInstanceState.getInt(STATE_SCROLL_OFFSET, 0)
        }
        lifecycleScope.launch {
            val points = withContext(Dispatchers.IO) {
                when {
                    koreanMode -> KoreanGrammarDatabase.all()
                    chineseMode -> ChineseGrammarDatabase.all(preferTraditional)
                    else -> GrammarDatabase.all(applicationContext)
                }
            }
            allPoints = points
            loaded = true
            applyFilter(immediate = true)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_QUERY, query)
        outState.putString(STATE_LEVEL, levelFilter)
        outState.putString(STATE_EXPANDED, expandedId)
        outState.putInt(STATE_SCROLL_INDEX, scrollIndex)
        outState.putInt(STATE_SCROLL_OFFSET, scrollOffset)
    }

    @Composable
    override fun ComposeContent() {
        GrammarGuideScreen(
            points = shown,
            totalCount = allPoints.size,
            loaded = loaded,
            query = query,
            levelFilter = levelFilter,
            expandedId = expandedId,
            initialScrollIndex = scrollIndex,
            initialScrollOffset = scrollOffset,
            onQueryChange = { value ->
                query = value
                applyFilter(immediate = false)
            },
            onLevelFilter = { level ->
                if (levelFilter != level) {
                    levelFilter = level
                    applyFilter(immediate = true)
                }
            },
            onTogglePoint = { id ->
                expandedId = if (expandedId == id) null else id
            },
            onScrollPositionChange = { index, offset ->
                scrollIndex = index
                scrollOffset = offset
            },
            onBack = { finish() },
            levels = levelFilters,
            titleRes = when {
                koreanMode -> R.string.grammar_guide_title_korean
                chineseMode -> R.string.grammar_guide_title_chinese
                else -> R.string.grammar_guide_title
            },
            attributionRes = when {
                koreanMode -> R.string.grammar_guide_attribution_korean
                chineseMode -> R.string.grammar_guide_attribution_chinese
                else -> R.string.grammar_guide_attribution
            },
            emptyMessage = if (koreanMode) getString(R.string.grammar_guide_empty_korean) else null,
        )
    }

    private fun currentLevel(): String? =
        if (levelFilter == GRAMMAR_FILTER_ALL) null else levelFilter

    /**
     * Applies the current query and level filter. A blank query is just the
     * level slice of the already-loaded points, so it is cheap and immediate;
     * a typed query searches on a worker thread after a short debounce (or
     * immediately when [immediate] is true, e.g. on a level tap or first
     * load). Stale searches are cancelled and their late answers dropped.
     */
    private fun applyFilter(immediate: Boolean) {
        if (!loaded) return
        searchJob?.cancel()
        val level = currentLevel()
        val q = query
        if (q.isBlank()) {
            val list = if (level == null) {
                allPoints.take(SEARCH_LIMIT)
            } else {
                allPoints.filter { it.level == level }.take(SEARCH_LIMIT)
            }
            applyResults(list)
            return
        }
        searchJob = lifecycleScope.launch {
            if (!immediate) delay(SEARCH_DEBOUNCE_MS)
            val list = withContext(Dispatchers.Default) {
                when {
                    koreanMode -> KoreanGrammarDatabase.search(q, level = level, limit = SEARCH_LIMIT)
                    chineseMode -> ChineseGrammarDatabase.search(
                        q,
                        level = level,
                        limit = SEARCH_LIMIT,
                        preferTraditional = preferTraditional,
                    )
                    else -> GrammarDatabase.search(applicationContext, q, level = level, limit = SEARCH_LIMIT)
                }
            }
            if (q != query || level != currentLevel()) return@launch
            applyResults(list)
        }
    }

    private fun applyResults(list: List<GrammarPoint>) {
        if (expandedId != null && list.none { it.id == expandedId }) expandedId = null
        shown = list
    }

    companion object {
        private const val STATE_QUERY = "grammar_guide_query"
        private const val STATE_LEVEL = "grammar_guide_level"
        private const val STATE_EXPANDED = "grammar_guide_expanded"
        private const val STATE_SCROLL_INDEX = "grammar_guide_scroll_index"
        private const val STATE_SCROLL_OFFSET = "grammar_guide_scroll_offset"
        private const val SEARCH_DEBOUNCE_MS = 160L
        private const val SEARCH_LIMIT = 2000
    }
}
