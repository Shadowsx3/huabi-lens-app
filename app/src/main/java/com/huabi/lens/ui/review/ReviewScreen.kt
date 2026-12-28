package com.huabi.lens.ui.review

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.fsrs.Parameters
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.review.CardFilter
import com.huabi.lens.review.CardMoveResult
import com.huabi.lens.review.CardStateFilter
import com.huabi.lens.review.ClozeSupport
import com.huabi.lens.review.DeckDeleteResult
import com.huabi.lens.review.OptimizeOutcome
import com.huabi.lens.review.QuizGenerator
import com.huabi.lens.review.QuizMode
import com.huabi.lens.review.QuizQuestion
import com.huabi.lens.review.ReviewCard
import com.huabi.lens.review.ReviewCardBrowser
import com.huabi.lens.review.ReviewCardKind
import com.huabi.lens.review.ReviewCounts
import com.huabi.lens.review.ReviewDeck
import com.huabi.lens.review.ReviewDeckStore
import com.huabi.lens.review.ReviewDeckSummary
import com.huabi.lens.review.ReviewFsrs
import com.huabi.lens.review.ReviewGrade
import com.huabi.lens.review.ReviewHistoryStore
import com.huabi.lens.review.ReviewLogStore
import com.huabi.lens.review.ReviewScheduler
import com.huabi.lens.review.ReviewSchedulingSettings
import com.huabi.lens.review.ReviewSessionSummary
import com.huabi.lens.review.ReviewState
import com.huabi.lens.review.ReviewStatsSummary
import com.huabi.lens.tts.TtsEngine
import com.huabi.lens.ui.SourceWordLookup
import com.huabi.lens.ui.isAnkiAvailable
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroAlertDialog
import com.huabi.lens.ui.retro.RetroDialogWindow
import com.huabi.lens.ui.retro.RetroInputField
import com.huabi.lens.ui.retro.RetroStyle
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroWallpaper
import com.huabi.lens.ui.retro.RetroWindow
import com.huabi.lens.ui.retro.WindowControls
import com.huabi.lens.ui.retro.onFillInk
import com.huabi.lens.ui.sendLookupWordToAnki
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private enum class ReviewMode { DECK, REVIEW, QUIZ }

private data class DeckDialogState(
    val renaming: ReviewDeck? = null,
    val error: String? = null,
)

private data class UndoAction(
    val id: Int,
    val message: String,
    val deck: ReviewDeck? = null,
    val cards: List<ReviewCard> = emptyList(),
)

private data class DeckLoad(
    val cards: List<ReviewCard>,
    val counts: ReviewCounts,
    val decks: List<ReviewDeckSummary>,
    val stats: ReviewStatsSummary,
)

private fun deckDisplayName(ctx: android.content.Context, deck: ReviewDeck): String =
    if (deck.isDefault && deck.name == ReviewDeckStore.DEFAULT_DECK_NAME) {
        ctx.getString(R.string.deck_studio_default_deck)
    } else {
        deck.name
    }

@Composable
fun ReviewRoute(onClose: () -> Unit) {
    val context = LocalContextCompat()
    val retro = LocalRetroStyle.current
    val scope = rememberCoroutineScope()
    val prefs = remember { Prefs(context) }

    var lang by remember { mutableStateOf("") }
    var languages by remember { mutableStateOf<List<String>>(emptyList()) }
    var cards by remember { mutableStateOf<List<ReviewCard>>(emptyList()) }
    var counts by remember { mutableStateOf(ReviewCounts()) }
    var deckSummaries by remember { mutableStateOf<List<ReviewDeckSummary>>(emptyList()) }
    var selectedDeckId by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var mode by remember { mutableStateOf(ReviewMode.DECK) }
    var notice by remember { mutableStateOf<String?>(null) }

    var searchQuery by remember { mutableStateOf("") }
    var stateFilter by remember { mutableStateOf(CardStateFilter.ALL) }
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var undo by remember { mutableStateOf<UndoAction?>(null) }
    var undoCounter by remember { mutableIntStateOf(0) }
    var editor by remember { mutableStateOf<CardEditorState?>(null) }
    var deckDialog by remember { mutableStateOf<DeckDialogState?>(null) }
    var deleteDeckTarget by remember { mutableStateOf<ReviewDeckSummary?>(null) }
    var moveTargets by remember { mutableStateOf<List<ReviewCard>?>(null) }
    var tagTargets by remember { mutableStateOf<List<ReviewCard>?>(null) }

    var reviewQueue by remember { mutableStateOf<List<ReviewCard>>(emptyList()) }
    var reviewIndex by remember { mutableIntStateOf(0) }
    var reviewRevealed by remember { mutableStateOf(false) }
    var reviewGloss by remember { mutableStateOf<String?>(null) }
    var reviewGlossLoading by remember { mutableStateOf(false) }
    var reviewDone by remember { mutableStateOf(false) }
    var reviewedCount by remember { mutableIntStateOf(0) }
    var sessionSummary by remember { mutableStateOf(ReviewSessionSummary()) }
    var grading by remember { mutableStateOf(false) }
    var reviewSessionId by remember { mutableIntStateOf(0) }
    var stats by remember { mutableStateOf(ReviewStatsSummary()) }
    var scheduling by remember { mutableStateOf(ReviewFsrs.loadSettings(context)) }
    var showScheduling by remember { mutableStateOf(false) }
    var optimizing by remember { mutableStateOf(false) }
    var schedulingMessage by remember { mutableStateOf<String?>(null) }
    var reviewLogReviews by remember { mutableIntStateOf(0) }
    var reviewLogCards by remember { mutableIntStateOf(0) }
    var customWeights by remember { mutableStateOf(prefs.reviewFsrsWeights != null) }
    var sessionError by remember { mutableStateOf<String?>(null) }

    var quizQuestions by remember { mutableStateOf<List<QuizQuestion>>(emptyList()) }
    var quizIndex by remember { mutableIntStateOf(0) }
    var quizSelected by remember { mutableStateOf<Int?>(null) }
    var quizScore by remember { mutableIntStateOf(0) }
    var quizDone by remember { mutableStateOf(false) }
    var quizBusy by remember { mutableStateOf(false) }

    LaunchedEffect(undo?.id) {
        val current = undo ?: return@LaunchedEffect
        delay(7000)
        if (undo?.id == current.id) undo = null
    }

    LaunchedEffect(showScheduling) {
        if (!showScheduling) return@LaunchedEffect
        val counts = withContext(Dispatchers.IO) {
            runCatching { ReviewLogStore.counts(context) }.getOrDefault(0 to 0)
        }
        reviewLogReviews = counts.first
        reviewLogCards = counts.second
        customWeights = prefs.reviewFsrsWeights != null
    }

    fun persistScheduling(next: ReviewSchedulingSettings) {
        prefs.reviewFsrsEnabled = next.fsrsEnabled
        prefs.reviewFsrsRetention = next.desiredRetention.toFloat()
        prefs.reviewFsrsFuzz = next.enableFuzz
        prefs.reviewShowIntervals = next.showIntervals
        scheduling = next
        customWeights = prefs.reviewFsrsWeights != null
    }

    fun optimizeWeights() {
        if (optimizing) return
        optimizing = true
        schedulingMessage = null
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { ReviewLogStore.optimize(context) }.getOrNull()
            }
            when (outcome) {
                is OptimizeOutcome.Optimized -> {
                    val official = Parameters.DEFAULT.toDoubleArray()
                    val unchanged = outcome.weights.size == official.size &&
                        outcome.weights.indices.all { kotlin.math.abs(outcome.weights[it] - official[it]) <= 1e-9 }
                    if (unchanged) {
                        schedulingMessage = context.getString(R.string.review_fsrs_optimize_kept)
                    } else {
                        val parsed = runCatching { Parameters.of(outcome.weights, clip = true) }.getOrNull()
                        if (parsed == null) {
                            schedulingMessage = context.getString(R.string.review_fsrs_optimize_failed)
                        } else {
                            prefs.reviewFsrsWeights = ReviewFsrs.encodeParameters(parsed)
                            scheduling = ReviewFsrs.loadSettings(context)
                            customWeights = true
                            schedulingMessage = context.getString(R.string.review_fsrs_optimize_done, outcome.reviews)
                        }
                    }
                }
                is OptimizeOutcome.NotEnoughHistory -> {
                    schedulingMessage = context.getString(
                        R.string.review_fsrs_optimize_insufficient,
                        outcome.reviews,
                        outcome.neededTrainable,
                    )
                }
                null -> schedulingMessage = context.getString(R.string.review_fsrs_optimize_failed)
            }
            optimizing = false
        }
    }

    suspend fun lookupGloss(langCode: String, card: ReviewCard): String {
        val existing = card.gloss.trim()
        if (existing.isNotEmpty()) return existing
        val source = SourceLangId.fromCode(langCode) ?: return ""
        val resolved = runCatching {
            SourceWordLookup.resolve(
                appCtx = context,
                lookupForm = card.word,
                reading = card.reading,
                surface = card.word,
                sourceLangId = source,
            )
        }.getOrNull() ?: return ""
        val gloss = resolved.data.senses
            .take(2)
            .map { it.definition.replace('\n', ' ').trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("; ")
            .take(ReviewDeckStore.MAX_GLOSS_LENGTH)
            .trim()
        if (gloss.isNotEmpty()) {
            runCatching {
                ReviewDeckStore.updateCard(
                    ctx = context,
                    id = card.id,
                    gloss = gloss,
                    nowMs = System.currentTimeMillis(),
                )
            }
        }
        return gloss
    }

    fun refreshDeck(langCode: String = lang) {
        if (langCode.isBlank()) return
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val list = ReviewDeckStore.list(context, langCode)
                val deckCounts = ReviewDeckStore.counts(context, langCode, now)
                val summaries = runCatching { ReviewDeckStore.deckSummaries(context, langCode, now) }
                    .getOrDefault(emptyList())
                val studyStats = runCatching { ReviewHistoryStore.summary(context, now) }
                    .getOrDefault(ReviewStatsSummary())
                DeckLoad(list, deckCounts, summaries, studyStats)
            }
            cards = loaded.cards
            counts = loaded.counts
            deckSummaries = loaded.decks
            stats = loaded.stats
            val existingIds = loaded.cards.mapTo(HashSet()) { it.id }
            selectedIds = selectedIds.filterTo(HashSet()) { it in existingIds }
            val currentDeckId = selectedDeckId
            if (currentDeckId != null && loaded.decks.none { it.deck.id == currentDeckId }) {
                selectedDeckId = null
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val preferred = prefs.sourceLangId.code
            val candidates = SourceLangId.entries.map { it.code }.distinct()
            val totals = LinkedHashMap<String, ReviewCounts>()
            for (code in candidates) {
                runCatching { ReviewDeckStore.syncFromWordKnowledge(context, code, now) }
                totals[code] = runCatching { ReviewDeckStore.counts(context, code, now) }
                    .getOrDefault(ReviewCounts())
            }
            val withCards = candidates.filter { (totals[it]?.total ?: 0) > 0 }
            val visible = if (withCards.isEmpty()) listOf(preferred) else withCards
            val defaultLang = if (preferred in withCards) preferred else withCards.firstOrNull() ?: preferred
            Pair(visible, defaultLang)
        }
        languages = loaded.first
        lang = loaded.second
        loading = false
        refreshDeck(loaded.second)
    }

    fun selectLanguage(code: String) {
        if (code == lang) return
        lang = code
        mode = ReviewMode.DECK
        notice = null
        loading = true
        selectedDeckId = null
        searchQuery = ""
        stateFilter = CardStateFilter.ALL
        selecting = false
        selectedIds = emptySet()
        undo = null
        editor = null
        deckDialog = null
        deleteDeckTarget = null
        moveTargets = null
        tagTargets = null
        refreshDeck(code)
    }

    fun beginReview(all: Boolean) {
        val now = System.currentTimeMillis()
        val deckId = selectedDeckId
        val scoped = if (deckId == null) cards else cards.filter { it.deckId == deckId }
        val pool = if (all) scoped.filter { !it.suspended } else scoped.filter { it.isDueAt(now) }
        if (pool.isEmpty()) {
            notice = context.getString(R.string.review_no_due)
            return
        }
        notice = null
        reviewSessionId++
        reviewQueue = pool
        reviewIndex = 0
        reviewRevealed = false
        reviewGloss = null
        reviewGlossLoading = false
        reviewDone = false
        reviewedCount = 0
        sessionSummary = ReviewSessionSummary()
        grading = false
        sessionError = null
        mode = ReviewMode.REVIEW
    }

    fun revealReview() {
        val card = reviewQueue.getOrNull(reviewIndex) ?: return
        val session = reviewSessionId
        reviewRevealed = true
        if (card.gloss.isNotBlank()) {
            reviewGloss = card.gloss
            return
        }
        reviewGlossLoading = true
        reviewGloss = null
        scope.launch {
            val found = withContext(Dispatchers.IO) { lookupGloss(lang, card) }
            if (session == reviewSessionId && reviewIndex < reviewQueue.size &&
                reviewQueue.getOrNull(reviewIndex)?.id == card.id
            ) {
                reviewGloss = found.ifBlank { null }
                reviewGlossLoading = false
            }
        }
    }

    fun gradeReview(grade: ReviewGrade) {
        // Ignore taps while a grade is being saved: a second tap would grade
        // the same card twice and skip the next one.
        if (grading) return
        val card = reviewQueue.getOrNull(reviewIndex) ?: return
        val now = System.currentTimeMillis()
        val session = reviewSessionId
        grading = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val r = runCatching { ReviewDeckStore.gradeById(context, card.id, grade, now) }
                if (r.isSuccess && r.getOrNull() != null) {
                    runCatching { ReviewHistoryStore.record(context, grade, now) }
                }
                r
            }
            if (session != reviewSessionId) {
                refreshDeck(lang)
                return@launch
            }
            val updated = result.getOrNull()
            if (updated == null) {
                sessionError = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.review_grade_failed)
                grading = false
                return@launch
            }
            sessionError = null
            reviewedCount++
            sessionSummary = sessionSummary.plus(grade)
            if (reviewIndex + 1 >= reviewQueue.size) {
                reviewDone = true
            } else {
                reviewIndex++
                reviewRevealed = false
                reviewGloss = null
                reviewGlossLoading = false
            }
            grading = false
            refreshDeck(lang)
        }
    }

    fun beginQuiz() {
        val deckId = selectedDeckId
        val active = cards.filter { !it.suspended && (deckId == null || it.deckId == deckId) }
        if (active.size < 2) {
            notice = context.getString(R.string.review_quiz_unavailable)
            return
        }
        notice = null
        quizBusy = true
        scope.launch {
            val questions = withContext(Dispatchers.IO) {
                val pool = active.sortedBy { it.dueAt }.take(20)
                val glosses = HashMap<String, String>()
                for (card in pool) {
                    val g = lookupGloss(lang, card)
                    if (g.isNotBlank()) glosses[card.word] = g
                }
                val prepared = pool.map { it.copy(gloss = glosses[it.word] ?: it.gloss) }
                QuizGenerator.generate(
                    cards = prepared,
                    distractorProvider = { card ->
                        val correct = glosses[card.word] ?: card.gloss
                        glosses.values.filter { it != correct }.distinct().take(12)
                    },
                    glossProvider = { word, _, _ -> glosses[word] },
                    maxQuestions = 10,
                    modes = listOf(QuizMode.FORWARD, QuizMode.REVERSE, QuizMode.CLOZE),
                )
            }
            quizBusy = false
            if (questions.isEmpty()) {
                notice = context.getString(R.string.review_quiz_unavailable)
            } else {
                quizQuestions = questions
                quizIndex = 0
                quizSelected = null
                quizScore = 0
                quizDone = false
                mode = ReviewMode.QUIZ
            }
            refreshDeck(lang)
        }
    }

    fun answerQuiz(option: Int) {
        if (quizSelected != null) return
        quizSelected = option
        val question = quizQuestions.getOrNull(quizIndex) ?: return
        if (option == question.correctIndex) quizScore++
    }

    fun nextQuiz() {
        if (quizIndex + 1 >= quizQuestions.size) {
            quizDone = true
        } else {
            quizIndex++
            quizSelected = null
        }
    }

    // ------------------------------------------------------- studio actions

    fun deleteCardsNow(targets: List<ReviewCard>) {
        if (targets.isEmpty()) return
        val ids = targets.map { it.id }
        scope.launch {
            val removed = withContext(Dispatchers.IO) {
                runCatching { ReviewDeckStore.removeCards(context, ids) }.getOrDefault(emptyList())
            }
            if (removed.isNotEmpty()) {
                undoCounter++
                undo = UndoAction(
                    id = undoCounter,
                    message = context.getString(R.string.deck_studio_undo_cards, removed.size),
                    cards = removed,
                )
            }
            selectedIds = emptySet()
            selecting = false
            refreshDeck(lang)
        }
    }

    fun toggleSuspendCards(targets: List<ReviewCard>, suspend: Boolean) {
        if (targets.isEmpty()) return
        val ids = targets.map { it.id }
        scope.launch {
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                for (id in ids) {
                    runCatching { ReviewDeckStore.setSuspendedById(context, id, suspend, now) }
                }
            }
            refreshDeck(lang)
        }
    }

    fun moveCardsToDeck(ids: List<String>, targetDeckId: String) {
        if (ids.isEmpty()) return
        moveTargets = null
        selectedIds = emptySet()
        selecting = false
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ReviewDeckStore.moveCards(context, ids, targetDeckId, System.currentTimeMillis())
                }.getOrDefault(CardMoveResult())
            }
            notice = if (result.skipped > 0) {
                context.getString(R.string.deck_studio_move_skipped, result.moved, result.skipped)
            } else {
                context.getString(R.string.deck_studio_move_done, result.moved)
            }
            refreshDeck(lang)
        }
    }

    fun addTagsToSelection(ids: List<String>, raw: String) {
        val tags = ReviewDeckStore.splitTags(raw)
        if (ids.isEmpty() || tags.isEmpty()) return
        tagTargets = null
        selectedIds = emptySet()
        selecting = false
        scope.launch {
            val changed = withContext(Dispatchers.IO) {
                runCatching {
                    ReviewDeckStore.addTagsToCards(context, ids, tags, System.currentTimeMillis())
                }.getOrDefault(0)
            }
            notice = context.getString(R.string.deck_studio_tag_done, changed)
            refreshDeck(lang)
        }
    }

    fun performUndo(action: UndoAction) {
        undo = null
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    if (action.deck != null) {
                        ReviewDeckStore.restoreDeck(context, lang, action.deck, action.cards)
                    } else {
                        ReviewDeckStore.restoreCards(context, action.cards)
                    }
                }
            }
            refreshDeck(lang)
        }
    }

    fun createOrRenameDeck(state: DeckDialogState, rawName: String) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                if (state.renaming == null) {
                    runCatching { ReviewDeckStore.createDeck(context, lang, rawName, now) }.getOrNull()
                } else {
                    runCatching {
                        ReviewDeckStore.renameDeck(context, lang, state.renaming.id, rawName, now)
                    }.getOrNull()
                }
            }
            if (result == null) {
                val wantedName = ReviewDeckStore.normalizeDeckName(rawName)
                val duplicateName = deckSummaries.any {
                    it.deck.id != state.renaming?.id && it.deck.name.equals(wantedName, ignoreCase = true)
                }
                val errorRes = when {
                    wantedName.isEmpty() -> R.string.deck_studio_error_deck_name
                    state.renaming == null && deckSummaries.size >= ReviewDeckStore.MAX_DECKS_PER_LANG ->
                        R.string.deck_studio_error_deck_limit
                    duplicateName || state.renaming == null -> R.string.deck_studio_error_deck_duplicate
                    else -> R.string.deck_studio_error_deck_save
                }
                deckDialog = state.copy(error = context.getString(errorRes))
            } else {
                deckDialog = null
                if (state.renaming == null) selectedDeckId = result.id
                refreshDeck(lang)
            }
        }
    }

    fun deleteDeck(summary: ReviewDeckSummary) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { ReviewDeckStore.deleteDeck(context, lang, summary.deck.id) }
                    .getOrDefault(DeckDeleteResult())
            }
            deleteDeckTarget = null
            val removedDeck = result.deck
            if (removedDeck != null) {
                undoCounter++
                undo = UndoAction(
                    id = undoCounter,
                    message = context.getString(R.string.deck_studio_undo_deck, result.removedCards.size),
                    deck = removedDeck,
                    cards = result.removedCards,
                )
                selectedIds = emptySet()
                selecting = false
                if (selectedDeckId == removedDeck.id) selectedDeckId = null
            }
            refreshDeck(lang)
        }
    }

    fun duplicateDeck(deck: ReviewDeck) {
        scope.launch {
            val copy = withContext(Dispatchers.IO) {
                runCatching {
                    ReviewDeckStore.duplicateDeck(
                        ctx = context,
                        lang = lang,
                        deckId = deck.id,
                        name = context.getString(R.string.deck_studio_copy_name, deckDisplayName(context, deck)),
                        nowMs = System.currentTimeMillis(),
                    )
                }.getOrNull()
            }
            if (copy != null) {
                selectedDeckId = copy.id
                notice = null
            } else {
                notice = context.getString(R.string.deck_studio_error_deck_limit)
            }
            refreshDeck(lang)
        }
    }

    fun openNewCard(kind: ReviewCardKind) {
        val defaultDeck = selectedDeckId?.takeIf { id -> deckSummaries.any { it.deck.id == id } }
            ?: ReviewDeckStore.DEFAULT_DECK_ID
        notice = null
        editor = CardEditorState(kind = kind, deckId = defaultDeck)
    }

    fun openEditCard(card: ReviewCard) {
        notice = null
        editor = CardEditorState(
            existing = card,
            word = card.word,
            reading = card.reading,
            gloss = card.gloss,
            context = card.context,
            clozeText = card.clozeText,
            kind = card.cardKind,
            deckId = card.deckId,
            tags = card.tags.joinToString(", "),
            ankiAvailable = runCatching { isAnkiAvailable(context) }.getOrDefault(false),
        )
    }

    fun saveEditor(state: CardEditorState) {
        val kind = state.kind
        val word = state.word.trim()
        val reading = state.reading.trim()
        val gloss = state.gloss.trim()
        val contextText = state.context.trim()
        val cloze = state.clozeText.trim()
        val tags = ReviewDeckStore.splitTags(state.tags)
        if (word.isEmpty()) {
            editor = state.copy(error = context.getString(R.string.study_polish_word_required))
            return
        }
        if (kind == ReviewCardKind.CLOZE && !ClozeSupport.hasCloze(cloze)) {
            editor = state.copy(error = context.getString(R.string.deck_studio_cloze_required))
            return
        }
        val targetDeckId = state.deckId.ifBlank { ReviewDeckStore.DEFAULT_DECK_ID }
        scope.launch {
            val errorRes = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val existing = state.existing
                val langCode = lang
                val conflict = runCatching {
                    val sameWord = ReviewDeckStore.cardInDeck(context, langCode, targetDeckId, word)
                    sameWord != null && sameWord.id != existing?.id
                }.getOrDefault(false)
                if (conflict) return@withContext R.string.deck_studio_error_duplicate_word
                val ok = if (existing == null) {
                    val added = runCatching {
                        ReviewDeckStore.addCard(
                            ctx = context,
                            lang = langCode,
                            word = word,
                            reading = reading.ifBlank { null },
                            gloss = gloss.ifBlank { null },
                            context = contextText.ifBlank { null },
                            source = ReviewDeckStore.SOURCE_MANUAL,
                            nowMs = now,
                            deckId = targetDeckId,
                            cardKind = kind,
                            clozeText = if (kind == ReviewCardKind.CLOZE) cloze else null,
                            tags = tags,
                        )
                    }.getOrNull()
                    added != null
                } else {
                    val updated = runCatching {
                        ReviewDeckStore.updateCard(
                            ctx = context,
                            id = existing.id,
                            word = word,
                            reading = reading,
                            gloss = gloss,
                            context = contextText,
                            deckId = targetDeckId,
                            cardKind = kind,
                            clozeText = if (kind == ReviewCardKind.CLOZE) cloze else "",
                            tags = tags,
                            nowMs = now,
                        )
                    }.getOrNull()
                    updated != null
                }
                if (ok) null else R.string.deck_studio_error_save
            }
            if (errorRes == null) {
                editor = null
                refreshDeck(lang)
            } else {
                editor = state.copy(error = context.getString(errorRes))
            }
        }
    }

    BackHandler(enabled = mode != ReviewMode.DECK) {
        mode = ReviewMode.DECK
        quizBusy = false
        grading = false
    }
    BackHandler(enabled = mode == ReviewMode.DECK) { onClose() }

    val selectedSummary = deckSummaries.firstOrNull { it.deck.id == selectedDeckId }
    val shownCounts = selectedSummary?.counts ?: counts

    Box(Modifier.fillMaxSize()) {
        RetroWallpaper(Modifier.matchParentSize())
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            when (mode) {
                ReviewMode.DECK -> DeckScreen(
                    retro = retro,
                    lang = lang,
                    languages = languages,
                    cards = cards,
                    counts = shownCounts,
                    decks = deckSummaries,
                    selectedDeckId = selectedDeckId,
                    stats = stats,
                    loading = loading,
                    notice = notice,
                    quizBusy = quizBusy,
                    scheduling = scheduling,
                    onOpenScheduling = {
                        showScheduling = true
                        schedulingMessage = null
                    },
                    searchQuery = searchQuery,
                    stateFilter = stateFilter,
                    selecting = selecting,
                    selectedIds = selectedIds,
                    undo = undo,
                    onClose = onClose,
                    onLanguage = ::selectLanguage,
                    onSelectDeck = { id ->
                        selectedDeckId = id
                        selectedIds = emptySet()
                        notice = null
                    },
                    onStartReview = { beginReview(all = false) },
                    onPracticeAll = { beginReview(all = true) },
                    onQuiz = ::beginQuiz,
                    onAddCard = { openNewCard(ReviewCardKind.BASIC) },
                    onAddCloze = { openNewCard(ReviewCardKind.CLOZE) },
                    onEditCard = ::openEditCard,
                    onSearchChange = { searchQuery = it },
                    onFilterChange = { stateFilter = it },
                    onToggleSelecting = {
                        selecting = !selecting
                        selectedIds = emptySet()
                    },
                    onToggleCardSelected = { id ->
                        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                    },
                    onSelectAllVisible = { ids -> selectedIds = ids.toSet() },
                    onClearSelection = { selectedIds = emptySet() },
                    onBulkDelete = { deleteCardsNow(cards.filter { it.id in selectedIds }) },
                    onBulkSuspend = { toggleSuspendCards(cards.filter { it.id in selectedIds }, suspend = true) },
                    onBulkUnsuspend = { toggleSuspendCards(cards.filter { it.id in selectedIds }, suspend = false) },
                    onBulkMove = { moveTargets = cards.filter { it.id in selectedIds } },
                    onBulkTag = { tagTargets = cards.filter { it.id in selectedIds } },
                    onNewDeck = { deckDialog = DeckDialogState() },
                    onRenameDeck = { deck -> deckDialog = DeckDialogState(renaming = deck) },
                    onDuplicateDeck = ::duplicateDeck,
                    onDeleteDeck = { deck ->
                        deleteDeckTarget = deckSummaries.firstOrNull { it.deck.id == deck.id }
                    },
                    onUndo = { action -> performUndo(action) },
                )
                ReviewMode.REVIEW -> ReviewSessionScreen(
                    retro = retro,
                    queue = reviewQueue,
                    index = reviewIndex,
                    revealed = reviewRevealed,
                    gloss = reviewGloss,
                    glossLoading = reviewGlossLoading,
                    done = reviewDone,
                    reviewed = reviewedCount,
                    summary = sessionSummary,
                    grading = grading,
                    fsrsEnabled = scheduling.fsrsEnabled,
                    scheduling = scheduling,
                    showIntervals = scheduling.showIntervals,
                    error = sessionError,
                    onReveal = ::revealReview,
                    onGrade = ::gradeReview,
                    onSpeak = { word ->
                        val id = SourceLangId.fromCode(lang) ?: prefs.sourceLangId
                        scope.launch { runCatching { TtsEngine.speak(context, word, id) } }
                    },
                    onBackToDeck = {
                        mode = ReviewMode.DECK
                        grading = false
                        sessionError = null
                        refreshDeck(lang)
                    },
                )
                ReviewMode.QUIZ -> QuizSessionScreen(
                    retro = retro,
                    questions = quizQuestions,
                    index = quizIndex,
                    selected = quizSelected,
                    score = quizScore,
                    done = quizDone,
                    onSelect = ::answerQuiz,
                    onNext = ::nextQuiz,
                    onTryAgain = ::beginQuiz,
                    onBackToDeck = {
                        mode = ReviewMode.DECK
                        refreshDeck(lang)
                    },
                )
            }
        }
    }

    val currentEditor = editor
    if (currentEditor != null) {
        val deckChoices = deckSummaries.map { it.deck }.ifEmpty {
            listOf(
                ReviewDeck(
                    ReviewDeckStore.DEFAULT_DECK_ID,
                    lang.ifBlank { "und" },
                    ReviewDeckStore.DEFAULT_DECK_NAME,
                ),
            )
        }
        CardEditDialog(
            state = currentEditor,
            decks = deckChoices,
            deckLabel = { deck -> deckDisplayName(context, deck) },
            onWordChange = { editor = editor?.copy(word = it, error = null) },
            onReadingChange = { editor = editor?.copy(reading = it) },
            onGlossChange = { editor = editor?.copy(gloss = it) },
            onContextChange = { editor = editor?.copy(context = it) },
            onKindChange = { kind -> editor = editor?.copy(kind = kind, error = null) },
            onClozeChange = { text -> editor = editor?.copy(clozeText = text, error = null) },
            onDeckChange = { deckId -> editor = editor?.copy(deckId = deckId, error = null) },
            onTagsChange = { editor = editor?.copy(tags = it) },
            onSave = { editor?.let { saveEditor(it) } },
            onToggleSuspend = {
                val card = currentEditor.existing
                if (card != null) {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                ReviewDeckStore.setSuspendedById(
                                    context,
                                    card.id,
                                    !card.suspended,
                                    System.currentTimeMillis(),
                                )
                            }
                        }
                        editor = null
                        refreshDeck(lang)
                    }
                }
            },
            onRemove = {
                val card = currentEditor.existing
                if (card != null) {
                    editor = null
                    deleteCardsNow(listOf(card))
                }
            },
            onSendAnki = {
                val card = currentEditor.existing
                if (card != null) {
                    val submitted = currentEditor
                    scope.launch {
                        sendLookupWordToAnki(
                            ctx = context,
                            word = card.word,
                            reading = submitted.reading.trim().ifBlank { card.reading },
                            sourceLangId = SourceLangId.fromCode(lang) ?: prefs.sourceLangId,
                            sentence = submitted.context.trim().ifBlank { card.context.ifBlank { null } },
                            sentenceTranslation = null,
                            fallbackDefinition = submitted.gloss.trim().ifBlank { card.gloss },
                        )
                        editor = null
                    }
                }
            },
            onDismiss = { editor = null },
        )
    }

    val dialog = deckDialog
    if (dialog != null) {
        val renaming = dialog.renaming
        DeckNameDialog(
            title = stringResource(
                if (renaming == null) R.string.deck_studio_new_deck_title else R.string.deck_studio_rename_deck_title,
            ),
            initialName = if (renaming == null) "" else deckDisplayName(context, renaming),
            error = dialog.error,
            confirmLabel = stringResource(
                if (renaming == null) R.string.deck_studio_new_deck_title else R.string.deck_studio_rename,
            ),
            onConfirm = { name -> createOrRenameDeck(dialog, name) },
            onDismiss = { deckDialog = null },
        )
    }

    val deleting = deleteDeckTarget
    if (deleting != null) {
        RetroAlertDialog(
            title = stringResource(R.string.deck_studio_delete_deck_title),
            message = stringResource(
                R.string.deck_studio_delete_deck_message,
                deckDisplayName(context, deleting.deck),
                deleting.counts.total,
            ),
            confirmLabel = stringResource(R.string.deck_studio_delete_deck_confirm),
            onConfirm = { deleteDeck(deleting) },
            onDismiss = { deleteDeckTarget = null },
            dismissLabel = stringResource(R.string.review_cancel),
            titleBarColor = retro.titleBerry,
            confirmPrimary = false,
            confirmFill = retro.titleBerry,
            confirmTextColor = retro.titleInk,
        )
    }

    val moving = moveTargets
    if (moving != null && moving.isNotEmpty()) {
        MoveCardsDialog(
            count = moving.size,
            decks = deckSummaries,
            deckLabel = { deck -> deckDisplayName(context, deck) },
            onPick = { targetId -> moveCardsToDeck(moving.map { it.id }, targetId) },
            onDismiss = { moveTargets = null },
        )
    }

    val tagging = tagTargets
    if (tagging != null && tagging.isNotEmpty()) {
        AddTagDialog(
            count = tagging.size,
            onConfirm = { raw -> addTagsToSelection(tagging.map { it.id }, raw) },
            onDismiss = { tagTargets = null },
        )
    }

    if (showScheduling) {
        ReviewSchedulingDialog(
            settings = scheduling,
            reviews = reviewLogReviews,
            cardCount = reviewLogCards,
            hasCustomWeights = customWeights,
            optimizing = optimizing,
            message = schedulingMessage,
            onToggleFsrs = { enabled -> persistScheduling(scheduling.copy(fsrsEnabled = enabled)) },
            onRetentionChange = { percent ->
                persistScheduling(scheduling.copy(desiredRetention = percent / 100.0))
            },
            onToggleFuzz = { enabled -> persistScheduling(scheduling.copy(enableFuzz = enabled)) },
            onToggleShowIntervals = { enabled -> persistScheduling(scheduling.copy(showIntervals = enabled)) },
            onOptimize = ::optimizeWeights,
            onResetWeights = {
                prefs.reviewFsrsWeights = null
                scheduling = ReviewFsrs.loadSettings(context)
                customWeights = false
                schedulingMessage = context.getString(R.string.review_fsrs_reset_done)
            },
            onDismiss = { showScheduling = false },
        )
    }
}

@Composable
private fun LocalContextCompat(): android.content.Context =
    androidx.compose.ui.platform.LocalContext.current.applicationContext

// ------------------------------------------------------------------- deck

@Composable
private fun DeckScreen(
    retro: RetroStyle,
    lang: String,
    languages: List<String>,
    cards: List<ReviewCard>,
    counts: ReviewCounts,
    decks: List<ReviewDeckSummary>,
    selectedDeckId: String?,
    stats: ReviewStatsSummary,
    loading: Boolean,
    notice: String?,
    quizBusy: Boolean,
    scheduling: ReviewSchedulingSettings,
    onOpenScheduling: () -> Unit,
    searchQuery: String,
    stateFilter: CardStateFilter,
    selecting: Boolean,
    selectedIds: Set<String>,
    undo: UndoAction?,
    onClose: () -> Unit,
    onLanguage: (String) -> Unit,
    onSelectDeck: (String?) -> Unit,
    onStartReview: () -> Unit,
    onPracticeAll: () -> Unit,
    onQuiz: () -> Unit,
    onAddCard: () -> Unit,
    onAddCloze: () -> Unit,
    onEditCard: (ReviewCard) -> Unit,
    onSearchChange: (String) -> Unit,
    onFilterChange: (CardStateFilter) -> Unit,
    onToggleSelecting: () -> Unit,
    onToggleCardSelected: (String) -> Unit,
    onSelectAllVisible: (List<String>) -> Unit,
    onClearSelection: () -> Unit,
    onBulkDelete: () -> Unit,
    onBulkSuspend: () -> Unit,
    onBulkUnsuspend: () -> Unit,
    onBulkMove: () -> Unit,
    onBulkTag: () -> Unit,
    onNewDeck: () -> Unit,
    onRenameDeck: (ReviewDeck) -> Unit,
    onDuplicateDeck: (ReviewDeck) -> Unit,
    onDeleteDeck: (ReviewDeck) -> Unit,
    onUndo: (UndoAction) -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val deckNames = decks.associate { it.deck.id to deckDisplayName(ctx, it.deck) }
    val visible = ReviewCardBrowser.filter(
        cards = cards,
        filter = CardFilter(deckId = selectedDeckId, state = stateFilter, query = searchQuery),
        nowMs = System.currentTimeMillis(),
        deckNames = deckNames,
    )
    val selectedDeck = decks.firstOrNull { it.deck.id == selectedDeckId }?.deck
    val listState = rememberLazyListState()
    val languageScroll = rememberScrollState()
    val languagePositions = remember { mutableStateMapOf<String, Int>() }
    LaunchedEffect(notice) {
        if (notice != null) runCatching { listState.animateScrollToItem(0) }
    }
    LaunchedEffect(languages, lang, languagePositions[lang], languageScroll.maxValue) {
        val x = languagePositions[lang] ?: return@LaunchedEffect
        if (languageScroll.maxValue > 0) {
            runCatching { languageScroll.animateScrollTo(x.coerceIn(0, languageScroll.maxValue)) }
        }
    }
    Column(Modifier.fillMaxSize()) {
        RetroWindow(
            titleBarColor = retro.titleTeal,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            shadow = 3.dp,
            corner = 16.dp,
            titleBar = {
                Text(
                    text = stringResource(R.string.review_kicker).uppercase(),
                    color = retro.titleInk,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.2.sp,
                    modifier = Modifier.weight(1f),
                )
                WindowControls(color = retro.titleInk.copy(alpha = 0.85f))
            },
            content = {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.review_title),
                            color = retro.text,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Black,
                            lineHeight = 26.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        RetroSupportButton(
                            text = stringResource(R.string.review_cancel),
                            onClick = onClose,
                            modifier = Modifier.heightIn(min = 40.dp),
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.review_subtitle),
                        color = retro.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
            },
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (languages.size > 1) {
                item(key = "langs") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(languageScroll),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        languages.forEach { code ->
                            val source = SourceLangId.fromCode(code)
                            val label = source?.displayName()?.takeIf { it.isNotBlank() } ?: code
                            StudioChip(
                                label = label,
                                selected = code == lang,
                                onClick = { onLanguage(code) },
                                modifier = Modifier.onGloballyPositioned { coords ->
                                    languagePositions[code] = coords.positionInParent().x.roundToInt()
                                },
                            )
                        }
                    }
                }
            }
            item(key = "stats") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ReviewStatPill(stringResource(R.string.review_stat_due), counts.due, retro.titleYellow, Modifier.weight(1f))
                    ReviewStatPill(stringResource(R.string.review_stat_total), counts.total, retro.titleTeal, Modifier.weight(1f))
                    ReviewStatPill(stringResource(R.string.review_stat_new), counts.new, retro.titlePink, Modifier.weight(1f))
                    ReviewStatPill(stringResource(R.string.review_stat_learning), counts.learning, retro.titleBerry, Modifier.weight(1f))
                }
            }
            if (stats.currentStreakDays > 0 || stats.todayReviewed > 0) {
                item(key = "streak") {
                    Text(
                        text = if (stats.currentStreakDays == 1) {
                            stringResource(R.string.study_polish_stats_line_one, stats.todayReviewed)
                        } else {
                            stringResource(
                                R.string.study_polish_stats_line,
                                stats.currentStreakDays,
                                stats.todayReviewed,
                            )
                        },
                        color = retro.textMuted,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }
            }
            item(key = "scheduling") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (scheduling.fsrsEnabled) {
                            stringResource(
                                R.string.review_fsrs_summary_fsrs,
                                (scheduling.desiredRetention * 100.0).roundToInt().coerceIn(70, 97),
                            )
                        } else {
                            stringResource(R.string.review_fsrs_summary_classic)
                        },
                        color = retro.textMuted,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 15.sp,
                        modifier = Modifier.weight(1f),
                    )
                    RetroSupportButton(
                        text = stringResource(R.string.review_fsrs_scheduling),
                        onClick = onOpenScheduling,
                        modifier = Modifier.heightIn(min = 40.dp),
                    )
                }
            }
            item(key = "decks_header") {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.deck_studio_decks_heading),
                        color = retro.text,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.weight(1f),
                    )
                    RetroSupportButton(
                        text = stringResource(R.string.deck_studio_new_deck),
                        onClick = onNewDeck,
                        modifier = Modifier.heightIn(min = 44.dp),
                    )
                }
            }
            item(key = "decks_row") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StudioChip(
                        label = stringResource(R.string.deck_studio_all_decks) + " (${cards.size})",
                        selected = selectedDeckId == null,
                        onClick = { onSelectDeck(null) },
                    )
                    decks.forEach { summary ->
                        StudioChip(
                            label = ctx.getString(
                                R.string.deck_studio_deck_chip,
                                deckDisplayName(ctx, summary.deck),
                                summary.counts.due,
                                summary.counts.total,
                            ),
                            selected = selectedDeckId == summary.deck.id,
                            onClick = { onSelectDeck(summary.deck.id) },
                        )
                    }
                }
            }
            item(key = "deck_ops") {
                if (selectedDeck != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        RetroSupportButton(
                            text = stringResource(R.string.deck_studio_rename),
                            onClick = { onRenameDeck(selectedDeck) },
                            modifier = Modifier.weight(1f),
                        )
                        RetroSupportButton(
                            text = stringResource(R.string.deck_studio_duplicate),
                            onClick = { onDuplicateDeck(selectedDeck) },
                            modifier = Modifier.weight(1f),
                        )
                        RetroSupportButton(
                            text = stringResource(R.string.deck_studio_delete),
                            onClick = { onDeleteDeck(selectedDeck) },
                            fill = retro.titleBerry,
                            textColor = retro.titleInk,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.deck_studio_deck_ops_hint),
                        color = retro.textMuted,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }
            }
            item(key = "actions") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (counts.due > 0) {
                        RetroSupportButton(
                            text = stringResource(R.string.review_start) + " (${counts.due})",
                            onClick = onStartReview,
                            primary = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RetroSupportButton(
                            text = stringResource(R.string.review_practice_all),
                            onClick = onPracticeAll,
                            enabled = counts.total > 0,
                            modifier = Modifier.weight(1f),
                        )
                        RetroSupportButton(
                            text = if (quizBusy) ctx.getString(R.string.review_reveal_loading) else stringResource(R.string.review_quiz),
                            onClick = onQuiz,
                            enabled = !quizBusy && counts.total >= 2,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RetroSupportButton(
                            text = stringResource(R.string.study_polish_add_card),
                            onClick = onAddCard,
                            modifier = Modifier.weight(1f),
                        )
                        RetroSupportButton(
                            text = stringResource(R.string.deck_studio_add_cloze),
                            onClick = onAddCloze,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (counts.due == 0 && counts.total > 0) {
                        Text(
                            text = stringResource(R.string.review_no_due),
                            color = retro.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                    notice?.let { message ->
                        Text(
                            text = message,
                            color = retro.text,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 17.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(retro.panelInset)
                                .border(1.5.dp, retro.ink, RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            if (loading) {
                item(key = "loading") {
                    Text(
                        text = stringResource(R.string.review_reveal_loading),
                        color = retro.textMuted,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            } else if (cards.isEmpty()) {
                item(key = "empty") {
                    RetroWindow(
                        titleBarColor = retro.titleBerry,
                        modifier = Modifier.fillMaxWidth(),
                        shadow = 2.dp,
                        corner = 14.dp,
                        titleBar = {
                            Text(
                                text = stringResource(R.string.review_empty_title),
                                color = retro.titleInk,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.weight(1f),
                            )
                        },
                        content = {
                            Text(
                                text = stringResource(R.string.review_empty_body),
                                color = retro.textMuted,
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            )
                        },
                    )
                }
            } else {
                item(key = "browser_header") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.review_cards_heading) + " (${visible.size})",
                            color = retro.text,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp,
                            modifier = Modifier.weight(1f),
                        )
                        StudioChip(
                            label = stringResource(
                                if (selecting) R.string.deck_studio_done else R.string.deck_studio_select,
                            ),
                            selected = selecting,
                            onClick = onToggleSelecting,
                        )
                    }
                }
                item(key = "search") {
                    RetroInputField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        placeholder = stringResource(R.string.deck_studio_search_placeholder),
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Search,
                        onImeAction = null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item(key = "filters") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CardStateFilter.entries.forEach { filter ->
                            StudioChip(
                                label = stringResource(cardStateFilterLabel(filter)),
                                selected = stateFilter == filter,
                                onClick = { onFilterChange(filter) },
                            )
                        }
                    }
                }
                if (selecting) {
                    item(key = "selection_bar") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = ctx.getString(R.string.deck_studio_selected_count, selectedIds.size),
                                    color = retro.text,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.weight(1f),
                                )
                                val allVisibleSelected = visible.isNotEmpty() && visible.all { it.id in selectedIds }
                                RetroSupportButton(
                                    text = stringResource(
                                        if (allVisibleSelected) R.string.deck_studio_clear_selection else R.string.deck_studio_select_all,
                                    ),
                                    onClick = {
                                        if (allVisibleSelected) {
                                            onClearSelection()
                                        } else {
                                            onSelectAllVisible(visible.map { it.id })
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 44.dp),
                                )
                            }
                            val hasSelection = selectedIds.isNotEmpty()
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                RetroSupportButton(
                                    text = stringResource(R.string.deck_studio_bulk_delete),
                                    onClick = onBulkDelete,
                                    enabled = hasSelection,
                                    fill = retro.titleBerry,
                                    textColor = retro.titleInk,
                                    modifier = Modifier.weight(1f),
                                )
                                RetroSupportButton(
                                    text = stringResource(R.string.deck_studio_bulk_suspend),
                                    onClick = onBulkSuspend,
                                    enabled = hasSelection,
                                    modifier = Modifier.weight(1f),
                                )
                                RetroSupportButton(
                                    text = stringResource(R.string.deck_studio_bulk_unsuspend),
                                    onClick = onBulkUnsuspend,
                                    enabled = hasSelection,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                RetroSupportButton(
                                    text = stringResource(R.string.deck_studio_bulk_move),
                                    onClick = onBulkMove,
                                    enabled = hasSelection,
                                    modifier = Modifier.weight(1f),
                                )
                                RetroSupportButton(
                                    text = stringResource(R.string.deck_studio_bulk_tag),
                                    onClick = onBulkTag,
                                    enabled = hasSelection,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
                if (visible.isEmpty()) {
                    item(key = "no_matches") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.deck_studio_no_matches),
                                color = retro.textMuted,
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp,
                            )
                            RetroSupportButton(
                                text = stringResource(R.string.deck_studio_clear_filters),
                                onClick = {
                                    onSearchChange("")
                                    onFilterChange(CardStateFilter.ALL)
                                    onSelectDeck(null)
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                } else {
                    items(visible, key = { it.id }) { card ->
                        ReviewCardRow(
                            card = card,
                            deckName = deckNames[card.deckId],
                            selecting = selecting,
                            selected = card.id in selectedIds,
                            onClick = {
                                if (selecting) onToggleCardSelected(card.id) else onEditCard(card)
                            },
                        )
                    }
                }
            }
        }
        val currentUndo = undo
        if (currentUndo != null) {
            UndoBanner(
                message = currentUndo.message,
                undoLabel = stringResource(R.string.deck_studio_undo),
                onUndo = { onUndo(currentUndo) },
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
            )
        }
    }
}

private fun cardStateFilterLabel(filter: CardStateFilter): Int = when (filter) {
    CardStateFilter.ALL -> R.string.deck_studio_filter_all
    CardStateFilter.DUE -> R.string.deck_studio_filter_due
    CardStateFilter.NEW -> R.string.deck_studio_filter_new
    CardStateFilter.LEARNING -> R.string.deck_studio_filter_learning
    CardStateFilter.REVIEW -> R.string.deck_studio_filter_review
    CardStateFilter.SUSPENDED -> R.string.deck_studio_filter_suspended
}

@Composable
private fun ReviewCardRow(
    card: ReviewCard,
    deckName: String?,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val dueLabel = remember(card.dueAt, card.suspended) {
        if (card.suspended) {
            ctx.getString(R.string.review_state_suspended)
        } else {
            val remaining = card.dueAt - System.currentTimeMillis()
            when {
                remaining <= 0L -> ctx.getString(R.string.review_due_now)
                remaining < 60L * 60L * 1000L -> ctx.getString(
                    R.string.review_due_later,
                    ctx.getString(R.string.review_minutes, (remaining / 60_000L).coerceAtLeast(1L).toInt()),
                )
                else -> {
                    val days = (remaining + 86_399_999L) / 86_400_000L
                    ctx.getString(
                        R.string.review_due_later,
                        ctx.getString(R.string.review_days, days.toInt().coerceAtLeast(1)),
                    )
                }
            }
        }
    }
    val actionLabel = ctx.getString(
        if (selecting) R.string.deck_studio_select else R.string.study_polish_edit_card,
    )
    val isCloze = card.cardKind == ReviewCardKind.CLOZE && ClozeSupport.hasCloze(card.clozeText)
    val shape = RoundedCornerShape(12.dp)
    val rowModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 56.dp)
        .clip(shape)
        .background(retro.panel)
        .border(2.dp, retro.ink, shape)
        .then(if (selecting) Modifier.semantics { this.selected = selected } else Modifier)
        .clickable(
            role = if (selecting) Role.Checkbox else Role.Button,
            onClickLabel = actionLabel,
            onClick = onClick,
        )
        .padding(horizontal = 11.dp, vertical = 9.dp)
    Row(modifier = rowModifier, verticalAlignment = Alignment.CenterVertically) {
        if (selecting) {
            val boxShape = RoundedCornerShape(6.dp)
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(boxShape)
                    .background(if (selected) retro.accent else retro.panelInset)
                    .border(2.dp, retro.ink, boxShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Text(
                        text = "✓",
                        color = onFillInk(retro.accent),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Black,
                    )
                }
            }
            Spacer(Modifier.width(9.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = card.word,
                    color = retro.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (card.reading.isNotBlank() && card.reading != card.word) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = card.reading,
                        color = retro.textMuted,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            val previewText = if (isCloze) {
                ClozeSupport.front(card.clozeText)
            } else {
                card.gloss.ifBlank { ctx.getString(R.string.review_reveal_missing) }
            }
            Text(
                text = previewText,
                color = when {
                    isCloze -> retro.text
                    card.gloss.isBlank() -> retro.textHint
                    else -> retro.textMuted
                },
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(5.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ReviewStateChip(state = card.state, suspended = card.suspended)
                if (isCloze) {
                    KindChip(label = stringResource(R.string.deck_studio_kind_cloze_chip))
                }
                if (!deckName.isNullOrBlank()) {
                    KindChip(
                        label = deckName,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Text(
                    text = dueLabel,
                    color = retro.textHint,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun KindChip(label: String, modifier: Modifier = Modifier) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(6.dp)
    Text(
        text = label,
        color = retro.text,
        fontSize = 9.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.4.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(shape)
            .background(retro.panelSoft)
            .border(1.dp, retro.ink, shape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

private fun reviewStateLabelRes(state: ReviewState, suspended: Boolean): Int = when {
    suspended || state == ReviewState.SUSPENDED -> R.string.review_state_suspended
    state == ReviewState.NEW -> R.string.review_state_new
    state == ReviewState.LEARNING -> R.string.review_state_learning
    state == ReviewState.RELEARNING -> R.string.review_state_relearning
    else -> R.string.review_state_review
}

@Composable
private fun ReviewStateChip(state: ReviewState, suspended: Boolean) {
    val retro = LocalRetroStyle.current
    val labelRes = reviewStateLabelRes(state, suspended)
    val color = when {
        suspended || state == ReviewState.SUSPENDED -> retro.textMuted
        state == ReviewState.NEW -> retro.titlePink
        state == ReviewState.LEARNING -> retro.titleBerry
        state == ReviewState.RELEARNING -> retro.titleOrange
        else -> retro.titleTeal
    }
    val shape = RoundedCornerShape(6.dp)
    Text(
        text = stringResource(labelRes).uppercase(),
        color = retro.titleInk,
        fontSize = 9.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.6.sp,
        modifier = Modifier
            .clip(shape)
            .background(color)
            .border(1.dp, retro.ink, shape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun ReviewStatPill(label: String, value: Int, tint: Color, modifier: Modifier = Modifier) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value.toString(),
            color = retro.text,
            fontSize = 19.sp,
            fontWeight = FontWeight.Black,
            lineHeight = 21.sp,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label.uppercase(),
            color = tint,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// --------------------------------------------------------------- review

@Composable
private fun ReviewSessionScreen(
    retro: RetroStyle,
    queue: List<ReviewCard>,
    index: Int,
    revealed: Boolean,
    gloss: String?,
    glossLoading: Boolean,
    done: Boolean,
    reviewed: Int,
    summary: ReviewSessionSummary,
    grading: Boolean,
    fsrsEnabled: Boolean,
    scheduling: ReviewSchedulingSettings,
    showIntervals: Boolean,
    error: String?,
    onReveal: () -> Unit,
    onGrade: (ReviewGrade) -> Unit,
    onSpeak: (String) -> Unit,
    onBackToDeck: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val card = queue.getOrNull(index)
    Column(Modifier.fillMaxSize()) {
        RetroWindow(
            titleBarColor = retro.titleTeal,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            shadow = 3.dp,
            corner = 16.dp,
            titleBar = {
                Text(
                    text = stringResource(R.string.review_session_title).uppercase(),
                    color = retro.titleInk,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.0.sp,
                    modifier = Modifier.weight(1f),
                )
                if (!done && queue.isNotEmpty()) {
                    Text(
                        text = "${index + 1} / ${queue.size}",
                        color = retro.titleInk,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            },
            content = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = ctx.getString(R.string.review_title),
                        color = retro.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.weight(1f),
                    )
                    RetroSupportButton(
                        text = stringResource(R.string.review_back_to_deck),
                        onClick = onBackToDeck,
                        modifier = Modifier.heightIn(min = 38.dp),
                    )
                }
            },
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = maxHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            ) {
                if (done) {
                    RetroWindow(
                        titleBarColor = retro.titleYellow,
                        modifier = Modifier.fillMaxWidth(),
                        shadow = 3.dp,
                        corner = 14.dp,
                        titleBar = {
                            Text(
                                text = stringResource(R.string.review_session_done_title),
                                color = retro.titleInk,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.weight(1f),
                            )
                        },
                        content = {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    text = ctx.getString(R.string.review_session_done_body, reviewed),
                                    color = retro.text,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                )
                                if (summary.total > 0) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = ctx.getString(
                                            R.string.study_polish_recalled_line,
                                            summary.recalledPercent,
                                        ),
                                        color = retro.textMuted,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        lineHeight = 17.sp,
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        SessionGradePill(
                                            label = stringResource(R.string.review_grade_again),
                                            value = summary.again,
                                            tint = retro.titleBerry,
                                            modifier = Modifier.weight(1f),
                                        )
                                        SessionGradePill(
                                            label = stringResource(R.string.review_grade_hard),
                                            value = summary.hard,
                                            tint = retro.titleOrange,
                                            modifier = Modifier.weight(1f),
                                        )
                                        SessionGradePill(
                                            label = stringResource(R.string.review_grade_good),
                                            value = summary.good,
                                            tint = retro.titleTeal,
                                            modifier = Modifier.weight(1f),
                                        )
                                        SessionGradePill(
                                            label = stringResource(R.string.review_grade_easy),
                                            value = summary.easy,
                                            tint = retro.titleYellow,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                RetroSupportButton(
                                    text = stringResource(R.string.review_back_to_deck),
                                    onClick = onBackToDeck,
                                    primary = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        },
                    )
                } else if (card != null) {
                    val isClozeCard = card.cardKind == ReviewCardKind.CLOZE && ClozeSupport.hasCloze(card.clozeText)
                    val answerText = when {
                        glossLoading -> stringResource(R.string.review_reveal_loading)
                        !gloss.isNullOrBlank() -> gloss
                        isClozeCard -> stringResource(R.string.deck_studio_no_meaning)
                        else -> stringResource(R.string.review_reveal_missing)
                    }
                    RetroWindow(
                        titleBarColor = retro.titlePink,
                        modifier = Modifier.fillMaxWidth(),
                        shadow = 3.dp,
                        corner = 14.dp,
                        titleBar = {
                            Text(
                                text = stringResource(reviewStateLabelRes(card.state, card.suspended)),
                                color = retro.titleInk,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.weight(1f),
                            )
                        },
                        content = {
                            Column(
                                Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                if (isClozeCard) {
                                    if (!revealed) {
                                        ClozeSentence(
                                            text = card.clozeText,
                                            revealed = false,
                                            fontSize = 25,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(retro.panelInset)
                                                .border(1.5.dp, retro.ink, RoundedCornerShape(10.dp))
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                        ) {
                                            ClozeSentence(
                                                text = card.clozeText,
                                                revealed = true,
                                                fontSize = 21,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                        Spacer(Modifier.height(10.dp))
                                        Text(
                                            text = card.word,
                                            color = retro.text,
                                            fontSize = 22.sp,
                                            fontWeight = FontWeight.Black,
                                            lineHeight = 27.sp,
                                            textAlign = TextAlign.Center,
                                        )
                                        if (card.reading.isNotBlank() && card.reading != card.word) {
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = card.reading,
                                                color = retro.textMuted,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                        Spacer(Modifier.height(10.dp))
                                        AnswerBox(
                                            text = answerText,
                                            hint = gloss.isNullOrBlank() && !glossLoading,
                                        )
                                        if (card.context.isNotBlank()) {
                                            Spacer(Modifier.height(8.dp))
                                            Text(
                                                text = card.context,
                                                color = retro.textMuted,
                                                fontSize = 12.5.sp,
                                                lineHeight = 17.sp,
                                            )
                                        }
                                        Spacer(Modifier.height(8.dp))
                                        RetroSupportButton(
                                            text = stringResource(R.string.review_listen),
                                            onClick = { onSpeak(card.word) },
                                            iconRes = R.drawable.ic_lens_speak,
                                            modifier = Modifier.heightIn(min = 40.dp),
                                        )
                                    }
                                } else {
                                    Text(
                                        text = card.word,
                                        color = retro.text,
                                        fontSize = 30.sp,
                                        fontWeight = FontWeight.Black,
                                        lineHeight = 35.sp,
                                    )
                                    if (card.reading.isNotBlank() && card.reading != card.word) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = card.reading,
                                            color = retro.textMuted,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    RetroSupportButton(
                                        text = stringResource(R.string.review_listen),
                                        onClick = { onSpeak(card.word) },
                                        iconRes = R.drawable.ic_lens_speak,
                                        modifier = Modifier.heightIn(min = 40.dp),
                                    )
                                    if (card.context.isNotBlank() && !revealed) {
                                        Spacer(Modifier.height(10.dp))
                                        Text(
                                            text = card.context,
                                            color = retro.textMuted,
                                            fontSize = 13.sp,
                                            lineHeight = 18.sp,
                                        )
                                    }
                                    if (revealed) {
                                        Spacer(Modifier.height(14.dp))
                                        AnswerBox(
                                            text = answerText,
                                            hint = gloss.isNullOrBlank() && !glossLoading,
                                        )
                                        if (card.context.isNotBlank()) {
                                            Spacer(Modifier.height(8.dp))
                                            Text(
                                                text = card.context,
                                                color = retro.textMuted,
                                                fontSize = 12.5.sp,
                                                lineHeight = 17.sp,
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(14.dp))
                                if (!revealed) {
                                    RetroSupportButton(
                                        text = stringResource(R.string.review_show_answer),
                                        onClick = onReveal,
                                        primary = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    if (!error.isNullOrBlank()) {
                                        Text(
                                            text = error,
                                            color = retro.titleBerry,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            lineHeight = 16.sp,
                                            modifier = Modifier.padding(bottom = 8.dp),
                                        )
                                    }
                                    ReviewGradeButtons(
                                        card = card,
                                        grading = grading,
                                        fsrsEnabled = fsrsEnabled,
                                        scheduling = scheduling,
                                        showIntervals = showIntervals,
                                        onGrade = onGrade,
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AnswerBox(text: String, hint: Boolean) {
    val retro = LocalRetroStyle.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(retro.panelInset)
            .border(1.5.dp, retro.ink, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = text,
            color = if (hint) retro.textHint else retro.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 19.sp,
        )
    }
}

@Composable
private fun ReviewGradeButtons(
    card: ReviewCard,
    grading: Boolean,
    fsrsEnabled: Boolean,
    scheduling: ReviewSchedulingSettings,
    showIntervals: Boolean,
    onGrade: (ReviewGrade) -> Unit,
) {
    val retro = LocalRetroStyle.current
    val ctx = LocalContextCompat()
    val hints: Map<ReviewGrade, String> = remember(
        card.id,
        card.updatedAt,
        card.fsrsStability,
        card.fsrsScheduledDays,
        card.lastReviewedAt,
        fsrsEnabled,
        scheduling,
        showIntervals,
    ) {
        if (!showIntervals) {
            emptyMap()
        } else {
            val now = System.currentTimeMillis()
            if (fsrsEnabled) {
                val next = runCatching { ReviewFsrs.preview(card, now, scheduling) }.getOrDefault(emptyMap())
                ReviewGrade.entries.associateWith { grade ->
                    val preview = next[grade] ?: return@associateWith ""
                    val (isDays, amount) = ReviewFsrs.intervalAmount(preview.intervalDays.toDouble())
                    when {
                        isDays -> ctx.getString(R.string.review_days, amount)
                        amount >= 120 -> ctx.getString(
                            R.string.review_hours,
                            kotlin.math.round(amount / 60.0).toInt().coerceAtLeast(1),
                        )
                        else -> ctx.getString(R.string.review_minutes, amount)
                    }
                }
            } else {
                ReviewGrade.entries.associateWith { grade ->
                    val preview = ReviewScheduler.grade(card, grade, now)
                    if (preview.intervalDays >= 1f) {
                        ctx.getString(R.string.review_days, preview.intervalDays.roundToInt().coerceAtLeast(1))
                    } else {
                        ctx.getString(R.string.review_minutes, 10)
                    }
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GradeButton(
                label = stringResource(R.string.review_grade_again),
                hint = hints.getValue(ReviewGrade.AGAIN),
                fill = retro.titleBerry,
                ink = retro.titleInk,
                enabled = !grading,
                onClick = { onGrade(ReviewGrade.AGAIN) },
                modifier = Modifier.weight(1f),
            )
            GradeButton(
                label = stringResource(R.string.review_grade_hard),
                hint = hints.getValue(ReviewGrade.HARD),
                fill = retro.titleOrange,
                ink = retro.titleInk,
                enabled = !grading,
                onClick = { onGrade(ReviewGrade.HARD) },
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GradeButton(
                label = stringResource(R.string.review_grade_good),
                hint = hints.getValue(ReviewGrade.GOOD),
                fill = retro.titleTeal,
                ink = retro.titleInk,
                enabled = !grading,
                onClick = { onGrade(ReviewGrade.GOOD) },
                modifier = Modifier.weight(1f),
            )
            GradeButton(
                label = stringResource(R.string.review_grade_easy),
                hint = hints.getValue(ReviewGrade.EASY),
                fill = retro.titleYellow,
                ink = onFillInk(retro.titleYellow),
                enabled = !grading,
                onClick = { onGrade(ReviewGrade.EASY) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun GradeButton(
    label: String,
    hint: String,
    fill: Color,
    ink: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(11.dp)
    val retro = LocalRetroStyle.current
    Column(
        modifier = modifier
            .clip(shape)
            .background(fill)
            .border(2.dp, retro.ink, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            color = ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
        )
        Text(
            text = hint,
            color = ink.copy(alpha = 0.8f),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun SessionGradePill(label: String, value: Int, tint: Color, modifier: Modifier = Modifier) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(9.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(retro.panel)
            .border(1.5.dp, retro.ink, shape)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value.toString(),
            color = retro.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Black,
            lineHeight = 18.sp,
        )
        Spacer(Modifier.height(1.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ------------------------------------------------------------------ quiz

@Composable
private fun QuizSessionScreen(
    retro: RetroStyle,
    questions: List<QuizQuestion>,
    index: Int,
    selected: Int?,
    score: Int,
    done: Boolean,
    onSelect: (Int) -> Unit,
    onNext: () -> Unit,
    onTryAgain: () -> Unit,
    onBackToDeck: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val question = questions.getOrNull(index)
    Column(Modifier.fillMaxSize()) {
        RetroWindow(
            titleBarColor = retro.titleOrange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            shadow = 3.dp,
            corner = 16.dp,
            titleBar = {
                Text(
                    text = stringResource(R.string.review_quiz_title).uppercase(),
                    color = retro.titleInk,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.0.sp,
                    modifier = Modifier.weight(1f),
                )
                if (!done && questions.isNotEmpty()) {
                    Text(
                        text = "${index + 1} / ${questions.size}",
                        color = retro.titleInk,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            },
            content = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (done) ctx.getString(R.string.review_quiz_score, score, questions.size) else "",
                        color = retro.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    RetroSupportButton(
                        text = stringResource(R.string.review_back_to_deck),
                        onClick = onBackToDeck,
                        modifier = Modifier.heightIn(min = 38.dp),
                    )
                }
            },
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = maxHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            ) {
                if (done) {
                    RetroWindow(
                        titleBarColor = retro.titleYellow,
                        modifier = Modifier.fillMaxWidth(),
                        shadow = 3.dp,
                        corner = 14.dp,
                        titleBar = {
                            Text(
                                text = stringResource(R.string.review_quiz_title),
                                color = retro.titleInk,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.weight(1f),
                            )
                        },
                        content = {
                            Column(Modifier.padding(14.dp)) {
                                Text(
                                    text = ctx.getString(R.string.review_quiz_score, score, questions.size),
                                    color = retro.text,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Black,
                                    lineHeight = 23.sp,
                                )
                                Spacer(Modifier.height(12.dp))
                                RetroSupportButton(
                                    text = stringResource(R.string.review_quiz_again),
                                    onClick = onTryAgain,
                                    primary = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(8.dp))
                                RetroSupportButton(
                                    text = stringResource(R.string.review_back_to_deck),
                                    onClick = onBackToDeck,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        },
                    )
                } else if (question != null) {
                    RetroWindow(
                        titleBarColor = retro.titlePink,
                        modifier = Modifier.fillMaxWidth(),
                        shadow = 3.dp,
                        corner = 14.dp,
                        titleBar = {
                            val promptTitle = when (question.mode) {
                                QuizMode.FORWARD -> R.string.review_quiz_prompt_meaning
                                QuizMode.REVERSE -> R.string.review_quiz_prompt_word
                                QuizMode.CLOZE -> R.string.review_quiz_prompt_cloze
                            }
                            Text(
                                text = stringResource(promptTitle),
                                color = retro.titleInk,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.weight(1f),
                            )
                        },
                        content = {
                            Column(Modifier.padding(14.dp)) {
                                Text(
                                    text = question.prompt,
                                    color = retro.text,
                                    fontSize = if (question.mode == QuizMode.CLOZE) 16.sp else 22.sp,
                                    fontWeight = FontWeight.Black,
                                    lineHeight = if (question.mode == QuizMode.CLOZE) 22.sp else 27.sp,
                                )
                                Spacer(Modifier.height(14.dp))
                                question.options.forEachIndexed { optionIndex, option ->
                                    val isCorrect = optionIndex == question.correctIndex
                                    val isSelected = selected == optionIndex
                                    val fill = when {
                                        selected == null -> retro.panelSoft
                                        isCorrect -> retro.titleTeal
                                        isSelected -> retro.titleBerry
                                        else -> retro.panelSoft
                                    }
                                    val ink = if (selected == null) retro.text else onFillInk(fill)
                                    val optionState = when {
                                        selected == null -> null
                                        isCorrect -> stringResource(R.string.study_polish_option_correct)
                                        isSelected -> stringResource(R.string.study_polish_option_wrong)
                                        else -> null
                                    }
                                    OptionButton(
                                        label = option,
                                        fill = fill,
                                        ink = ink,
                                        enabled = selected == null,
                                        optionState = optionState,
                                        onClick = { onSelect(optionIndex) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 8.dp),
                                    )
                                }
                                if (selected != null) {
                                    Spacer(Modifier.height(2.dp))
                                    val correct = selected == question.correctIndex
                                    Text(
                                        text = if (correct) {
                                            stringResource(R.string.review_quiz_correct)
                                        } else {
                                            ctx.getString(R.string.review_quiz_wrong, question.answer)
                                        },
                                        color = retro.text,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        lineHeight = 18.sp,
                                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    RetroSupportButton(
                                        text = if (index + 1 >= questions.size) {
                                            stringResource(R.string.review_quiz_finish)
                                        } else {
                                            stringResource(R.string.review_quiz_next)
                                        },
                                        onClick = onNext,
                                        primary = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun OptionButton(
    label: String,
    fill: Color,
    ink: Color,
    enabled: Boolean,
    optionState: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(11.dp)
    val stateText = optionState
    val stateModifier = if (stateText != null) {
        Modifier.semantics { stateDescription = stateText }
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(fill)
            .border(2.dp, retro.ink, shape)
            .then(stateModifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = label,
            color = ink,
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            lineHeight = 18.sp,
        )
    }
}
