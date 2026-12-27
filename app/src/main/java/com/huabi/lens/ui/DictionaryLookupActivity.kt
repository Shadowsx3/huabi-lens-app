package com.huabi.lens.ui

import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.huabi.lens.AnkiManager
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.ChineseScriptVariant
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ui.retro.DictionaryLookupScreen
import com.huabi.lens.ui.retro.DictionaryLookupUiState
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Standalone dictionary-lookup screen: type or paste source-language text and
 * get live word results. The results are a [WordRowList], the row the
 * translation result's Words card draws, with its tap / speak / Anki actions,
 * driven by [DictionaryLookupViewModel] (which auto-selects prefix-completion
 * vs. sentence-segmentation per query).
 *
 * The page chrome is the retro Compose [DictionaryLookupScreen]; the existing
 * WebView definitions document is embedded in its results window, and all
 * lookup, history-free search, paste/clear, word detail, speech and Anki
 * behavior stays in this Activity unchanged.
 */
class DictionaryLookupActivity : SettingsSubPageActivity() {

    override val usesComposeContent: Boolean = true

    private val vm: DictionaryLookupViewModel by viewModels()
    private val prefs by lazy { Prefs(this) }
    private val resultsContainer: LinearLayout by lazy {
        LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    }

    private var query by mutableStateOf("")
    private var ui by mutableStateOf(DictionaryLookupUiState())

    /** The results: one definitions document, with the deck badges and each
     *  row's speak spinner. */
    private lateinit var list: WordRowList<RowState>

    /** Identity guard so a repeated row list isn't drawn again. */
    private var lastRenderedRows: List<RowState>? = null

    @Composable
    override fun ComposeContent() {
        DictionaryLookupScreen(
            state = ui,
            query = query,
            resultsContainer = resultsContainer,
            onQueryChange = { text ->
                query = text
                vm.setQuery(text)
            },
            onPaste = ::pasteFromClipboard,
            onClear = {
                query = ""
                vm.setQuery("")
            },
            onBack = { finish() },
        )
    }

    override fun onContentCreated(savedInstanceState: Bundle?) {
        list = wordRowList(
            this, resultsContainer, lifecycleScope,
            object : WordRowList.Host<RowState> {
                override val isAlive: Boolean get() = !isDestroyed
                override val deckBadges: Boolean get() = true

                // Dictionary results never stub or hide: the user searched
                // for this word on purpose. The second button adds it to Anki.
                override fun trailing(row: RowState): DefRow.Trailing = DefRow.Trailing.ANKI
                override fun onOpen(row: RowState) = openWordDetail(row)
                override fun onReference(row: RowState, term: String, reading: String?) {
                    WordDetailBottomSheet.newInstance(
                        word = term,
                        reading = reading,
                        surface = term,
                        screenshotPath = null,
                        sentenceOriginal = null,
                        lookupForm = term,
                        lookupReading = reading,
                        sourceLangId = sourceLanguage(),
                    ).show(supportFragmentManager, WordDetailBottomSheet.TAG)
                }
                override fun onTrailing(row: RowState, shown: DefRow.Trailing) = launchAnki(row)
                override suspend fun speak(row: RowState) = speakWord(
                    TtsAlertTarget.InActivity(this@DictionaryLookupActivity),
                    SpeakRequest(row.displayWord, sourceLanguage(), reading = row.reading.ifEmpty { null }),
                )
            },
            WordRowList.LARGE_SCALE,
            full = true,
        )

        vm.setSourceLanguage(sourceOverride)
        ui = ui.copy(langPair = languagePairLabel())

        val initialQuery = if (savedInstanceState == null) {
            intent.getStringExtra(EXTRA_QUERY).orEmpty()
        } else {
            savedInstanceState.getString(STATE_QUERY).orEmpty()
        }
        if (initialQuery.isNotBlank()) {
            query = initialQuery
            vm.setQuery(initialQuery)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.state.collect { render(it) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Deck membership can change while away (added here or in AnkiDroid);
        // re-evaluate so badges aren't stuck on a stale pre-add state.
        if (::list.isInitialized) list.refreshDeckBadges()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_QUERY, query)
    }

    override fun onDestroy() {
        if (::list.isInitialized) list.release()
        super.onDestroy()
    }

    private fun pasteFromClipboard() {
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        val pasted = cm?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty().trim()
        if (pasted.isEmpty()) {
            Toast.makeText(this, R.string.dictionary_clipboard_empty, Toast.LENGTH_SHORT).show()
        } else {
            query = pasted
            vm.setQuery(pasted)
        }
    }

    // ── Rendering ─────────────────────────────────────────────────────────

    private fun render(state: DictionaryLookupViewModel.UiState) {
        // The status line is the single status surface: it shows the entry
        // count, "No results", or an error, and is replaced in place by a
        // small spinner while loading. The idle (blank-query) state shows
        // nothing. The results window is shown only when there are rows.
        val status = when {
            state.isLoading -> ""
            state.rows.isNotEmpty() -> resources.getQuantityString(
                R.plurals.dictionary_entries_count,
                state.rows.size,
                state.rows.size,
            )
            state.hasError -> getString(R.string.dictionary_status_error)
            state.query.isBlank() -> getString(R.string.dictionary_status_idle)
            else -> getString(R.string.dictionary_status_no_results)
        }
        ui = ui.copy(
            statusText = status,
            isLoading = state.isLoading,
            hasRows = state.rows.isNotEmpty(),
        )
        renderRows(state.rows)
    }

    private fun renderRows(rows: List<RowState>) {
        // Same list instance (repeated empty emissions) → no rebuild.
        if (rows === lastRenderedRows) return
        lastRenderedRows = rows

        // An empty emission is a lookup in flight, an error or a cleared
        // query. `clear()` empties the rows while keeping the loaded WebView
        // shell alive, so typing does not tear the page down and rebuild it
        // on every keystroke; the results frame stays collapsed until rows
        // land.
        if (rows.isEmpty()) {
            list.clear()
            return
        }
        // Under the language the query was looked up in: the list fetches
        // each row's dictionary content with it.
        list.setRows(rows, sourceLanguage().yomitanConsumingLang())
    }

    private fun openWordDetail(rowState: RowState) {
        val state = vm.state.value
        // Sentence context only makes sense for the segmentation mode, where
        // the query IS a sentence; prefix completions have no enclosing text.
        val sentenceOriginal =
            if (state.mode == DictionaryLookupViewModel.Mode.SEGMENTATION) state.query else null
        WordDetailBottomSheet.newInstance(
            word = rowState.displayWord,
            reading = rowState.reading.ifEmpty { null },
            surface = rowState.surface,
            screenshotPath = null,
            sentenceOriginal = sentenceOriginal,
            sentenceTranslation = null,
            sentenceWordResults = state.rows.toLegacyMap(),
            lookupForm = rowState.lookupForm,
            lookupReading = rowState.lookupReading,
            sourceLangId = sourceLanguage(),
        ).show(supportFragmentManager, WordDetailBottomSheet.TAG)
    }

    private fun launchAnki(rowState: RowState) {
        // The chosen Anki app is not ready: the Anki page, pushed over
        // this screen. Back returns to the row.
        if (!AnkiManager(this).isReady) {
            showAnkiSetup(this)
            return
        }
        val state = vm.state.value
        val readingForExtra = rowState.reading
            .takeIf { it.isNotEmpty() && it != rowState.displayWord } ?: ""
        val intent = Intent(this, WordAnkiReviewActivity::class.java).apply {
            putExtra(WordAnkiReviewActivity.EXTRA_WORD, rowState.displayWord)
            putExtra(WordAnkiReviewActivity.EXTRA_READING, readingForExtra)
            putExtra(WordAnkiReviewActivity.EXTRA_POS, rowState.ankiPos)
            putExtra(WordAnkiReviewActivity.EXTRA_DEFINITION, rowState.meaning)
            putExtra(WordAnkiReviewActivity.EXTRA_FREQ_SCORE, rowState.freqScore)
            if (state.mode == DictionaryLookupViewModel.Mode.SEGMENTATION) {
                putExtra(WordAnkiReviewActivity.EXTRA_SENTENCE_ORIGINAL, state.query)
            }
            putExtra(WordAnkiReviewActivity.EXTRA_SOURCE_LANG, sourceLanguage().code)
        }
        startActivity(intent)
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    /** "Japanese → English"-style label, matching how Settings resolves the
     *  source/target display names (system locale). */
    /** Optional language supplied by a caller (for example the built-in GBA
     *  emulator, whose game may be Chinese while the app source is Japanese). */
    private val sourceOverride: SourceLangId?
        get() = intent.getStringExtra(EXTRA_SOURCE_LANG)?.let(SourceLangId::fromCode)

    private fun sourceLanguage(): SourceLangId = sourceOverride ?: prefs.sourceLangId

    private fun languagePairLabel(): String {
        val source = sourceLanguage().displayName()
        val target = ChineseScriptVariant.targetDisplayName(
            prefs.targetLang,
            prefs.targetChineseVariant,
            Locale.forLanguageTag(prefs.targetLang),
        )
        return getString(R.string.dictionary_lang_pair, source, target)
    }

    companion object {
        /** Optional word to seed the search field with (Word log → word). */
        const val EXTRA_QUERY = "extra_query"

        /** Optional source language override for the lookup session. */
        const val EXTRA_SOURCE_LANG = "extra_source_lang"
        private const val STATE_QUERY = "dictionary_query"
    }
}
