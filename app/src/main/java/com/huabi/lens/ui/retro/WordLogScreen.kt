package com.huabi.lens.ui.retro

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.R
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.vocab.states.LocalWordStates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

/** One word-log row with its resolved local/legacy status label. */
data class WordLogRow(
    val word: String,
    val reading: String,
    val statusLabel: String,
    val filterKey: String,
    val meanings: List<String>,
    val sentence: String,
)

/** View state for the retro Word log screen, pushed from the Activity. */
data class WordLogUiState(
    val todayText: String = "",
    val countsText: String = "",
    val streakText: String = "",
    val rows: List<WordLogRow> = emptyList(),
    val loaded: Boolean = false,
)

/**
 * Pure word-log filtering/labels, shared by the screen and unit tests. Mirrors
 * the legacy WordLogActivity predicates exactly:
 *  - a tracked word uses its local on-device status, untracked words fall back
 *    to the legacy Sluka status groups;
 *  - search matches word, reading, meanings, sentence and status label,
 *    case-insensitively, after trimming.
 */
object WordLogLogic {

    const val RENDER_LIMIT_DEFAULT = 80

    /** Filter row order: key to label resource. */
    val FILTERS: List<Pair<String, Int>> = listOf(
        "all" to R.string.word_log_filter_all,
        "new" to R.string.word_log_filter_new,
        "learning" to R.string.word_log_filter_learning,
        "reviewing" to R.string.word_log_filter_reviewing,
        "known" to R.string.word_log_filter_known,
        "ignored" to R.string.word_log_filter_ignored,
    )

    /** Legacy Sluka-status grouping used when a word has no local state. */
    fun statusGroup(status: Int): String = when (status) {
        5, 7 -> "known"
        6 -> "ignored"
        1, 2 -> "learning"
        3, 4 -> "reviewing"
        else -> "new"
    }

    fun filterKeyFor(localTracked: Boolean, localStatus: KnowledgeStatus, slukaStatus: Int): String =
        if (localTracked) LocalWordStates.filterKey(localStatus) else statusGroup(slukaStatus)

    fun matchesFilter(row: WordLogRow, filter: String): Boolean =
        filter == "all" || row.filterKey == filter

    fun matchesQuery(row: WordLogRow, query: String): Boolean {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return true
        val hay = (
            row.word + " " + row.reading + " " + row.meanings.joinToString(" ") + " " +
                row.sentence + " " + row.statusLabel
            ).lowercase(Locale.ROOT)
        return hay.contains(q)
    }

    /** Rows shown for a filter/search; blank-word rows are never shown. */
    fun filtered(rows: List<WordLogRow>, filter: String, query: String): List<WordLogRow> =
        rows.filter { row ->
            if (row.word.isBlank()) return@filter false
            matchesFilter(row, filter) && matchesQuery(row, query)
        }

    /** Tab-separated export of [rows] for spreadsheets and Anki import tools.
     *  Headers are plain English column names (the usual interchange format);
     *  tabs and line breaks inside cells collapse to single spaces so every
     *  record stays on one row. */
    fun toTsv(rows: List<WordLogRow>): String {
        fun cell(value: String): String =
            value.replace("\t", " ")
                .replace("\r\n", " ")
                .replace('\n', ' ')
                .replace('\r', ' ')
                .trim()
        val header = listOf("Word", "Reading", "Status", "Meaning", "Sentence").joinToString("\t")
        val body = rows
            .filter { it.word.isNotBlank() }
            .joinToString("\n") { row ->
                listOf(
                    cell(row.word),
                    cell(row.reading),
                    cell(row.statusLabel),
                    cell(row.meanings.joinToString("; ")),
                    cell(row.sentence),
                ).joinToString("\t")
            }
        return if (body.isEmpty()) "$header\n" else "$header\n$body"
    }
}

/**
 * Parses the companion snapshot's `words` array into display rows, resolving
 * each word's local knowledge state with [LocalWordStates.statusFor] and
 * tracking membership with normalized keys, exactly as the legacy Activity
 * built its list. [localLabel] resolves a tracked local status label;
 * [legacyLabel] resolves an untracked Sluka status label.
 */
fun parseWordLogRows(
    data: JSONObject?,
    localStates: Map<String, KnowledgeStatus>,
    localKeys: Set<String>,
    localLabel: (KnowledgeStatus) -> String,
    legacyLabel: (Int) -> String,
): List<WordLogRow> {
    val wordsArr = data?.optJSONArray("words") ?: return emptyList()
    val rows = ArrayList<WordLogRow>()
    for (i in 0 until wordsArr.length()) {
        val o = wordsArr.optJSONObject(i) ?: continue
        val meaningArr = o.optJSONArray("meanings")
        val meanings = ArrayList<String>()
        if (meaningArr != null) {
            for (j in 0 until meaningArr.length()) {
                val m = meaningArr.optString(j).trim()
                if (m.isNotEmpty()) meanings.add(m)
            }
        }
        val word = o.optString("word")
        val lookupForm = o.optString("lookupForm")
        val reading = o.optString("reading")
        val localStatus = LocalWordStates.statusFor(localStates, lookupForm, word, reading)
        val localTracked = listOf(lookupForm, word, reading)
            .map { LocalWordStates.normalizeWord(it) }
            .any { it.isNotEmpty() && it in localKeys }
        val status = o.optInt("status", 0)
        val label = if (localTracked) localLabel(localStatus) else legacyLabel(status)
        rows.add(
            WordLogRow(
                word = word,
                reading = reading,
                statusLabel = label,
                filterKey = WordLogLogic.filterKeyFor(localTracked, localStatus, status),
                meanings = meanings,
                sentence = o.optString("sentence"),
            )
        )
    }
    return rows
}

/**
 * Retro Word log & stats screen: the same today/counts/streak card, search
 * field, status filter chips, word cards and "Show more" paging as the legacy
 * XML page. Tapping a card opens the word in the dictionary through the
 * Activity's existing navigation.
 */
@Composable
fun WordLogScreen(
    state: WordLogUiState,
    searchText: String,
    appliedQuery: String,
    filter: String,
    renderLimit: Int,
    onQueryChange: (String) -> Unit,
    onFilterChange: (String) -> Unit,
    onShowMore: () -> Unit,
    onOpenWord: (String) -> Unit,
    onShare: () -> Unit,
    onBack: () -> Unit,
    scrollState: ScrollState = rememberScrollState(),
    /** Optional card rendered right under the stats window (for example the
     *  "Last session" game-session card supplied by the Activity). */
    sessionCard: (@Composable () -> Unit)? = null,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    // The filter/search pass runs on a worker thread so a large log never
    // stalls typing. Null until the current query's result is ready.
    var filtered by remember(state.rows, filter, appliedQuery) {
        mutableStateOf<List<WordLogRow>?>(null)
    }
    LaunchedEffect(state.rows, filter, appliedQuery) {
        filtered = withContext(Dispatchers.Default) {
            WordLogLogic.filtered(state.rows, filter, appliedQuery)
        }
    }
    val current = filtered
    val page = remember(current, renderLimit) {
        current?.take(renderLimit).orEmpty()
    }
    RetroSupportScaffold(
        title = stringResource(R.string.word_log_title),
        titleBarColor = retro.titleTeal,
        iconRes = R.drawable.ic_history,
        onBack = onBack,
        scrollState = scrollState,
    ) {
        RetroSupportWindow(
            title = stringResource(R.string.retro_word_log_stats_title),
            titleBarColor = retro.titleTeal,
            iconRes = R.drawable.ic_history,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
            ) {
                if (state.todayText.isNotBlank()) {
                    Text(
                        state.todayText,
                        color = retro.text,
                        fontSize = 15.sp,
                        fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
                        lineHeight = RetroTypography.lineHeightSp(15f, 21f, thai).sp,
                    )
                }
                if (state.countsText.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        state.countsText,
                        color = retro.textMuted,
                        fontSize = 13.sp,
                        lineHeight = RetroTypography.lineHeightSp(13f, 19f, thai).sp,
                    )
                }
                if (state.streakText.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        state.streakText,
                        color = retro.textMuted,
                        fontSize = 13.sp,
                        lineHeight = RetroTypography.lineHeightSp(13f, 19f, thai).sp,
                    )
                }
            }
        }

        sessionCard?.invoke()

        if (state.loaded && state.rows.isNotEmpty()) {
            RetroSupportButton(
                text = stringResource(R.string.word_log_share),
                onClick = onShare,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        RetroInputField(
            value = searchText,
            onValueChange = onQueryChange,
            placeholder = stringResource(R.string.word_log_search_hint),
            imeAction = ImeAction.Search,
            leadingIconRes = R.drawable.ic_lens_search,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WordLogLogic.FILTERS.forEach { (key, labelRes) ->
                RetroFilterChip(
                    label = stringResource(labelRes),
                    selected = key == filter,
                    onClick = { onFilterChange(key) },
                )
            }
        }

        if (!state.loaded || current == null) {
            WordLogLoadingCard()
        } else {
            when {
                state.rows.isEmpty() -> RetroSupportNote(
                    text = stringResource(R.string.word_log_empty),
                    textAlign = TextAlign.Center,
                )
                current.isEmpty() -> RetroSupportNote(
                    text = stringResource(R.string.word_log_no_match),
                    textAlign = TextAlign.Center,
                )
                else -> {
                    page.forEach { row ->
                        WordLogCard(row = row, onOpen = { onOpenWord(row.word) })
                    }
                    if (current.size > renderLimit) {
                        RetroSupportButton(
                            text = stringResource(R.string.word_log_show_more, current.size - renderLimit),
                            onClick = onShowMore,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WordLogLoadingCard() {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    RetroSupportCard {
        Row(
            Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(horizontal = 14.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = retro.accent,
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(R.string.word_log_loading),
                color = retro.textMuted,
                fontSize = 13.sp,
                lineHeight = RetroTypography.lineHeightSp(13f, 19f, thai).sp,
            )
        }
    }
}

@Composable
private fun WordLogCard(
    row: WordLogRow,
    onOpen: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val thai = isRetroThaiLocale()
    val shape = RoundedCornerShape(14.dp)
    // The action label is spoken after the card's own text (word, reading,
    // status, meanings, sentence) instead of replacing it in TalkBack.
    val openLabel = stringResource(R.string.word_log_open_word, row.word)
    Column(
        Modifier
            .fillMaxWidth()
            .retroHardCase(retro.hardShadow, 14.dp, 2.dp)
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape)
            .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            buildString {
                append(row.word)
                if (row.reading.isNotBlank() && row.reading != row.word) {
                    append("  ").append(row.reading)
                }
            },
            color = retro.text,
            fontSize = 18.sp,
            fontWeight = RetroTypography.weight(FontWeight.ExtraBold, thai),
            lineHeight = RetroTypography.lineHeightSp(18f, 24f, thai).sp,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            row.statusLabel,
            color = when (row.filterKey) {
                "known" -> retro.panelAccent
                "learning", "reviewing" -> retro.warningInk
                else -> retro.textMuted
            },
            fontSize = 11.5.sp,
            fontWeight = RetroTypography.weight(FontWeight.Bold, thai),
            lineHeight = RetroTypography.lineHeightSp(11.5f, 15f, thai).sp,
        )
        if (row.meanings.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                row.meanings.take(4).joinToString("; "),
                color = retro.textMuted,
                fontSize = 13.5.sp,
                lineHeight = RetroTypography.lineHeightSp(13.5f, 19f, thai).sp,
            )
        }
        if (row.sentence.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                row.sentence,
                color = retro.text,
                fontSize = 13.sp,
                lineHeight = RetroTypography.lineHeightSp(13f, 19f, thai).sp,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}
