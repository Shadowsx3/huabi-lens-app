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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.review.QuizGenerator
import com.huabi.lens.review.QuizMode
import com.huabi.lens.review.QuizQuestion
import com.huabi.lens.review.ReviewCard
import com.huabi.lens.review.ReviewCounts
import com.huabi.lens.review.ReviewDeckStore
import com.huabi.lens.review.ReviewGrade
import com.huabi.lens.review.ReviewScheduler
import com.huabi.lens.review.ReviewState
import com.huabi.lens.tts.TtsEngine
import com.huabi.lens.ui.SourceWordLookup
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroDialogWindow
import com.huabi.lens.ui.retro.RetroInputField
import com.huabi.lens.ui.retro.RetroStyle
import com.huabi.lens.ui.isAnkiAvailable
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.sendLookupWordToAnki
import com.huabi.lens.ui.retro.RetroWallpaper
import com.huabi.lens.ui.retro.RetroWindow
import com.huabi.lens.ui.retro.WindowControls
import com.huabi.lens.ui.retro.onFillInk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private enum class ReviewMode { DECK, REVIEW, QUIZ }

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
    var loading by remember { mutableStateOf(true) }
    var mode by remember { mutableStateOf(ReviewMode.DECK) }
    var notice by remember { mutableStateOf<String?>(null) }

    var reviewQueue by remember { mutableStateOf<List<ReviewCard>>(emptyList()) }
    var reviewIndex by remember { mutableIntStateOf(0) }
    var reviewRevealed by remember { mutableStateOf(false) }
    var reviewGloss by remember { mutableStateOf<String?>(null) }
    var reviewGlossLoading by remember { mutableStateOf(false) }
    var reviewDone by remember { mutableStateOf(false) }
    var reviewedCount by remember { mutableIntStateOf(0) }

    var quizQuestions by remember { mutableStateOf<List<QuizQuestion>>(emptyList()) }
    var quizIndex by remember { mutableIntStateOf(0) }
    var quizSelected by remember { mutableStateOf<Int?>(null) }
    var quizScore by remember { mutableIntStateOf(0) }
    var quizDone by remember { mutableStateOf(false) }
    var quizBusy by remember { mutableStateOf(false) }

    var editing by remember { mutableStateOf<ReviewCard?>(null) }
    var editGloss by remember { mutableStateOf("") }
    var editAnkiAvailable by remember { mutableStateOf(false) }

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
                ReviewDeckStore.addCard(
                    ctx = context,
                    lang = langCode,
                    word = card.word,
                    reading = card.reading.ifBlank { null },
                    gloss = gloss,
                    context = card.context.ifBlank { null },
                    source = card.source,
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
                list to ReviewDeckStore.counts(context, langCode, now)
            }
            cards = loaded.first
            counts = loaded.second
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
            Triple(visible, defaultLang, totals)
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
        refreshDeck(code)
    }

    fun beginReview(all: Boolean) {
        val now = System.currentTimeMillis()
        val pool = if (all) cards.filter { !it.suspended } else cards.filter { it.isDueAt(now) }
        if (pool.isEmpty()) {
            notice = context.getString(R.string.review_no_due)
            return
        }
        notice = null
        reviewQueue = pool
        reviewIndex = 0
        reviewRevealed = false
        reviewGloss = null
        reviewGlossLoading = false
        reviewDone = false
        reviewedCount = 0
        mode = ReviewMode.REVIEW
    }

    fun revealReview() {
        val card = reviewQueue.getOrNull(reviewIndex) ?: return
        reviewRevealed = true
        if (card.gloss.isNotBlank()) {
            reviewGloss = card.gloss
            return
        }
        reviewGlossLoading = true
        reviewGloss = null
        scope.launch {
            val found = withContext(Dispatchers.IO) { lookupGloss(lang, card) }
            if (reviewQueue.getOrNull(reviewIndex)?.id == card.id) {
                reviewGloss = found.ifBlank { null }
                reviewGlossLoading = false
            }
        }
    }

    fun gradeReview(grade: ReviewGrade) {
        val card = reviewQueue.getOrNull(reviewIndex) ?: return
        val now = System.currentTimeMillis()
        scope.launch {
            withContext(Dispatchers.IO) { ReviewDeckStore.gradeById(context, card.id, grade, now) }
            reviewedCount++
            if (reviewIndex + 1 >= reviewQueue.size) {
                reviewDone = true
            } else {
                reviewIndex++
                reviewRevealed = false
                reviewGloss = null
                reviewGlossLoading = false
            }
            refreshDeck(lang)
        }
    }

    fun beginQuiz() {
        val active = cards.filter { !it.suspended }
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

    BackHandler(enabled = mode != ReviewMode.DECK) {
        mode = ReviewMode.DECK
        quizBusy = false
    }
    BackHandler(enabled = mode == ReviewMode.DECK) { onClose() }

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
                    counts = counts,
                    loading = loading,
                    notice = notice,
                    quizBusy = quizBusy,
                    onClose = onClose,
                    onLanguage = ::selectLanguage,
                    onStartReview = { beginReview(all = false) },
                    onPracticeAll = { beginReview(all = true) },
                    onQuiz = ::beginQuiz,
                    onEditCard = { card ->
                        editing = card
                        editGloss = card.gloss
                        editAnkiAvailable = isAnkiAvailable(context)
                    },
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
                    onReveal = ::revealReview,
                    onGrade = ::gradeReview,
                    onSpeak = { word ->
                        val id = SourceLangId.fromCode(lang) ?: SourceLangId.JA
                        scope.launch { runCatching { TtsEngine.speak(context, word, id) } }
                    },
                    onBackToDeck = { mode = ReviewMode.DECK; refreshDeck(lang) },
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
                    onBackToDeck = { mode = ReviewMode.DECK; refreshDeck(lang) },
                )
            }
        }
    }

    val cardToEdit = editing
    if (cardToEdit != null) {
        CardEditDialog(
            card = cardToEdit,
            gloss = editGloss,
            onGlossChange = { editGloss = it },
            onSave = {
                val card = cardToEdit
                scope.launch {
                    withContext(Dispatchers.IO) {
                        ReviewDeckStore.addCard(
                            ctx = context,
                            lang = lang,
                            word = card.word,
                            reading = card.reading.ifBlank { null },
                            gloss = editGloss.trim().ifBlank { null },
                            context = card.context.ifBlank { null },
                            source = card.source,
                            nowMs = System.currentTimeMillis(),
                        )
                    }
                    editing = null
                    refreshDeck(lang)
                }
            },
            onToggleSuspend = {
                val card = cardToEdit
                scope.launch {
                    withContext(Dispatchers.IO) {
                        if (card.suspended) {
                            ReviewDeckStore.unsuspend(context, lang, card.word)
                        } else {
                            ReviewDeckStore.suspend(context, lang, card.word)
                        }
                    }
                    editing = null
                    refreshDeck(lang)
                }
            },
            onRemove = {
                val card = cardToEdit
                scope.launch {
                    withContext(Dispatchers.IO) { ReviewDeckStore.remove(context, lang, card.word) }
                    editing = null
                    refreshDeck(lang)
                }
            },
            ankiAvailable = editAnkiAvailable,
            onSendAnki = {
                val card = cardToEdit
                scope.launch {
                    sendLookupWordToAnki(
                        ctx = context,
                        word = card.word,
                        reading = card.reading,
                        sourceLangId = SourceLangId.fromCode(lang) ?: prefs.sourceLangId,
                        sentence = card.context.ifBlank { null },
                        sentenceTranslation = null,
                        fallbackDefinition = editGloss.trim().ifBlank { card.gloss },
                    )
                    editing = null
                }
            },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun LocalContextCompat(): android.content.Context = androidx.compose.ui.platform.LocalContext.current.applicationContext

// ------------------------------------------------------------------- deck

@Composable
private fun DeckScreen(
    retro: RetroStyle,
    lang: String,
    languages: List<String>,
    cards: List<ReviewCard>,
    counts: ReviewCounts,
    loading: Boolean,
    notice: String?,
    quizBusy: Boolean,
    onClose: () -> Unit,
    onLanguage: (String) -> Unit,
    onStartReview: () -> Unit,
    onPracticeAll: () -> Unit,
    onQuiz: () -> Unit,
    onEditCard: (ReviewCard) -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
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
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    languages.forEach { code ->
                        val source = SourceLangId.fromCode(code)
                        val label = source?.displayName()?.takeIf { it.isNotBlank() } ?: code
                        ReviewChip(
                            label = label,
                            selected = code == lang,
                            onClick = { onLanguage(code) },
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
            item(key = "heading") {
                Text(
                    text = stringResource(R.string.review_cards_heading) + " (${cards.size})",
                    color = retro.text,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            items(cards, key = { it.id }) { card ->
                ReviewCardRow(card = card, onClick = { onEditCard(card) })
            }
        }
    }
    }
}

@Composable
private fun ReviewCardRow(card: ReviewCard, onClick: () -> Unit) {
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
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(retro.panel)
            .border(2.dp, retro.ink, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 9.dp),
    ) {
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
        Text(
            text = card.gloss.ifBlank { ctx.getString(R.string.review_reveal_missing) },
            color = if (card.gloss.isBlank()) retro.textHint else retro.textMuted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(5.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ReviewStateChip(state = card.state, suspended = card.suspended)
            Text(
                text = dueLabel,
                color = retro.textHint,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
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

@Composable
private fun ReviewChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(9.dp)
    val fill = if (selected) retro.titleYellow else retro.panelSoft
    val ink = onFillInk(fill)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(fill)
            .border(2.dp, retro.ink, shape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = ink,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
            maxLines = 1,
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
                            Spacer(Modifier.height(14.dp))
                            if (!revealed) {
                                RetroSupportButton(
                                    text = stringResource(R.string.review_show_answer),
                                    onClick = onReveal,
                                    primary = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                val answerText = when {
                                    glossLoading -> stringResource(R.string.review_reveal_loading)
                                    !gloss.isNullOrBlank() -> gloss
                                    else -> stringResource(R.string.review_reveal_missing)
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(retro.panelInset)
                                        .border(1.5.dp, retro.ink, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                ) {
                                    Text(
                                        text = answerText,
                                        color = if (gloss.isNullOrBlank() && !glossLoading) retro.textHint else retro.text,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        lineHeight = 19.sp,
                                    )
                                }
                                if (card.context.isNotBlank()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = card.context,
                                        color = retro.textMuted,
                                        fontSize = 12.5.sp,
                                        lineHeight = 17.sp,
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                val now = System.currentTimeMillis()
                                val hints = ReviewGrade.entries.associateWith { grade ->
                                    val preview = ReviewScheduler.grade(card, grade, now)
                                    if (preview.intervalDays >= 1f) {
                                        ctx.getString(R.string.review_days, preview.intervalDays.roundToInt().coerceAtLeast(1))
                                    } else {
                                        ctx.getString(R.string.review_minutes, 10)
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    GradeButton(
                                        label = stringResource(R.string.review_grade_again),
                                        hint = hints.getValue(ReviewGrade.AGAIN),
                                        fill = retro.titleBerry,
                                        ink = retro.titleInk,
                                        onClick = { onGrade(ReviewGrade.AGAIN) },
                                        modifier = Modifier.weight(1f),
                                    )
                                    GradeButton(
                                        label = stringResource(R.string.review_grade_hard),
                                        hint = hints.getValue(ReviewGrade.HARD),
                                        fill = retro.titleOrange,
                                        ink = retro.titleInk,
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
                                        onClick = { onGrade(ReviewGrade.GOOD) },
                                        modifier = Modifier.weight(1f),
                                    )
                                    GradeButton(
                                        label = stringResource(R.string.review_grade_easy),
                                        hint = hints.getValue(ReviewGrade.EASY),
                                        fill = retro.titleYellow,
                                        ink = onFillInk(retro.titleYellow),
                                        onClick = { onGrade(ReviewGrade.EASY) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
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
private fun GradeButton(
    label: String,
    hint: String,
    fill: Color,
    ink: Color,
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
            .clickable(role = Role.Button, onClick = onClick)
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
                                OptionButton(
                                    label = option,
                                    fill = fill,
                                    ink = ink,
                                    enabled = selected == null,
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
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(fill)
            .border(2.dp, retro.ink, shape)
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

// ------------------------------------------------------------- edit card

@Composable
private fun CardEditDialog(
    card: ReviewCard,
    gloss: String,
    onGlossChange: (String) -> Unit,
    onSave: () -> Unit,
    onToggleSuspend: () -> Unit,
    onRemove: () -> Unit,
    ankiAvailable: Boolean,
    onSendAnki: () -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroDialogWindow(
        title = stringResource(R.string.review_card_edit_title),
        onDismiss = onDismiss,
        titleBarColor = retro.titleYellow,
        footer = {
            RetroSupportButton(
                text = stringResource(R.string.review_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            RetroSupportButton(
                text = stringResource(R.string.review_save),
                onClick = onSave,
                primary = true,
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        Text(
            text = card.word,
            color = retro.text,
            fontSize = 20.sp,
            fontWeight = FontWeight.Black,
        )
        if (card.reading.isNotBlank() && card.reading != card.word) {
            Text(
                text = card.reading,
                color = retro.textMuted,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.review_edit_hint),
            color = retro.textMuted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
        Spacer(Modifier.height(8.dp))
        RetroInputField(
            value = gloss,
            onValueChange = onGlossChange,
            placeholder = stringResource(R.string.review_card_gloss_placeholder),
            keyboardType = KeyboardType.Text,
            onImeAction = onSave,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RetroSupportButton(
                text = stringResource(if (card.suspended) R.string.review_resume else R.string.review_suspend),
                onClick = onToggleSuspend,
                modifier = Modifier.weight(1f),
            )
            RetroSupportButton(
                text = stringResource(R.string.review_remove),
                onClick = onRemove,
                fill = retro.titleBerry,
                textColor = retro.titleInk,
                modifier = Modifier.weight(1f),
            )
        }
        if (ankiAvailable) {
            Spacer(Modifier.height(8.dp))
            RetroSupportButton(
                text = stringResource(R.string.review_send_anki),
                onClick = onSendAnki,
                fill = retro.titleTeal,
                textColor = retro.titleInk,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
