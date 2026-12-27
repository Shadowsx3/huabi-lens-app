package com.huabi.lens.ui.recap

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.WordKnowledgeStore
import com.huabi.lens.session.GameSession
import com.huabi.lens.session.GameSessionStore
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.RetroStyle
import com.huabi.lens.ui.retro.RetroSupportButton
import com.huabi.lens.ui.retro.RetroSupportCard
import com.huabi.lens.ui.retro.RetroSupportLabel
import com.huabi.lens.ui.retro.RetroSupportNote
import com.huabi.lens.ui.retro.RetroSupportScaffold
import com.huabi.lens.ui.retro.RetroSupportWindow
import com.huabi.lens.ui.retro.onFillInk
import com.huabi.lens.ui.retro.retroHardCase
import com.huabi.lens.vocab.states.LocalWordStates
import com.huabi.lens.vocab.states.WordStateActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** String resource for a local word state (recap chip and action labels). */
@StringRes
internal fun recapStateLabelRes(status: KnowledgeStatus): Int = when (status) {
    KnowledgeStatus.NEW -> R.string.recap_state_new
    KnowledgeStatus.LEARNING -> R.string.recap_state_learning
    KnowledgeStatus.REVIEWING -> R.string.recap_state_reviewing
    KnowledgeStatus.KNOWN -> R.string.recap_state_known
    KnowledgeStatus.IGNORED -> R.string.recap_state_ignored
}

/**
 * Compact duration label for a session: "1 h 5 min", "12 min" or "<1 min".
 * Never negative; input is clamped at zero.
 */
@Composable
fun recapDurationLabel(ms: Long): String {
    val totalMinutes = ms.coerceAtLeast(0L) / 60_000L
    if (totalMinutes >= 60L) {
        return stringResource(
            R.string.recap_duration_hm,
            (totalMinutes / 60L).toInt(),
            (totalMinutes % 60L).toInt(),
        )
    }
    if (totalMinutes >= 1L) return stringResource(R.string.recap_duration_m, totalMinutes.toInt())
    return stringResource(R.string.recap_duration_under_minute)
}

/**
 * Compact "Last session" card for the word log. Shows the active or most
 * recent session (duration, captures, unique words, total lookups) with an
 * "Open recap" action; when no session exists it says so honestly.
 */
@Composable
fun LastSessionCard(
    session: GameSession?,
    nowMs: Long,
    onOpenRecap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    RetroSupportWindow(
        title = stringResource(R.string.recap_card_title),
        titleBarColor = retro.titleOrange,
        iconRes = R.drawable.ic_history,
        modifier = modifier,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
        ) {
            if (session == null) {
                Text(
                    text = stringResource(R.string.recap_card_empty),
                    color = retro.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            } else {
                val stats = RecapModel.stats(session, nowMs)
                if (session.isActive) {
                    Text(
                        text = stringResource(R.string.recap_session_active),
                        color = retro.warning,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 15.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    text = stringResource(
                        R.string.recap_card_summary,
                        recapDurationLabel(stats.durationMs),
                        stats.captureCount,
                        stats.uniqueWords,
                        stats.lookupTotal,
                    ),
                    color = retro.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 19.sp,
                )
                Spacer(Modifier.height(10.dp))
                RetroSupportButton(
                    text = stringResource(R.string.recap_card_open),
                    onClick = onOpenRecap,
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * Stateful recap route: loads the session (by id, or the active/last one)
 * and the local word states off the main thread, grades words through
 * [WordStateActions.grade] (and records the grade in the session), and marks
 * the recap seen on Done.
 */
@Composable
fun SessionRecapRoute(
    sessionId: String?,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<GameSession?>(null) }
    var statuses by remember { mutableStateOf<Map<String, KnowledgeStatus>>(emptyMap()) }
    var loaded by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var closing by remember { mutableStateOf(false) }
    val nowMs = remember { System.currentTimeMillis() }

    LaunchedEffect(sessionId) {
        val (loadedSession, states) = withContext(Dispatchers.IO) { loadRecap(context, sessionId) }
        session = loadedSession
        statuses = states
        loaded = true
    }

    BackHandler(enabled = !closing) { onBack() }

    val gradeWord: (RecapWord, KnowledgeStatus) -> Unit = { word, target ->
        val currentSession = session
        scope.launch {
            val (updatedSession, updatedStates) = withContext(Dispatchers.IO) {
                runCatching {
                    WordStateActions.grade(
                        ctx = context,
                        sourceLang = currentSession?.sourceLang ?: Prefs(context).sourceLangId.code,
                        word = word.word,
                        status = target,
                        reading = word.reading.ifBlank { null },
                    )
                }
                if (currentSession != null) {
                    runCatching {
                        GameSessionStore.recordGrade(
                            context = context,
                            status = target.name,
                            word = word.word,
                            sessionId = currentSession.id,
                        )
                    }
                }
                loadRecap(context, currentSession?.id ?: sessionId)
            }
            if (currentSession == null || updatedSession == null) {
                // The session vanished (store reset or evicted): keep the
                // words visible and still grade locally, just skip bookkeeping.
                val states = withContext(Dispatchers.IO) {
                    runCatching {
                        WordKnowledgeStore.statusMap(
                            context,
                            LocalWordStates.langFor(Prefs(context).sourceLangId.code),
                        )
                    }.getOrDefault(emptyMap())
                }
                statuses = states
            } else {
                session = updatedSession
                statuses = updatedStates
            }
            notice = context.getString(
                R.string.recap_saved_notice,
                context.getString(recapStateLabelRes(target)),
                word.word,
            )
        }
    }

    val finish: () -> Unit = {
        if (!closing) {
            closing = true
            val current = session
            scope.launch {
                if (current != null) {
                    withContext(Dispatchers.IO) {
                        runCatching { GameSessionStore.markRecapSeen(context, current.id) }
                    }
                }
                onDone()
            }
        }
    }

    SessionRecapScreen(
        session = session,
        words = remember(session, statuses) {
            val current = session
            if (current == null) emptyList<RecapWord>() else RecapModel.wordsToKeep(current, statuses)
        },
        expanded = expanded,
        notice = notice,
        nowMs = nowMs,
        loaded = loaded,
        onGrade = gradeWord,
        onShowAll = { expanded = true },
        onDone = finish,
        onBack = { if (!closing) onBack() },
    )
}

/**
 * Stateless session recap screen: header stats, "Words to keep" with a
 * current-state badge and one-tap Learning / Known / Ignore actions, and a
 * Done button that marks the recap seen.
 */
@Composable
fun SessionRecapScreen(
    session: GameSession?,
    words: List<RecapWord>,
    expanded: Boolean,
    notice: String?,
    nowMs: Long,
    loaded: Boolean,
    onGrade: (RecapWord, KnowledgeStatus) -> Unit,
    onShowAll: () -> Unit,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroSupportScaffold(
        title = stringResource(R.string.recap_title),
        titleBarColor = retro.titleOrange,
        iconRes = R.drawable.ic_history,
        onBack = onBack,
        bottomBar = {
            RetroSupportButton(
                text = stringResource(R.string.recap_action_done),
                onClick = onDone,
                primary = true,
                iconRes = R.drawable.ic_check,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        val current = session
        if (!loaded) {
            // The session loads off the main thread; the scaffold is empty briefly.
        } else if (current == null) {
            RetroSupportNote(
                text = stringResource(R.string.recap_empty_no_session),
                textAlign = TextAlign.Center,
            )
        } else {
            run {
                val stats = RecapModel.stats(current, nowMs)
                RetroSupportWindow(
                    title = stringResource(R.string.recap_header_title),
                    titleBarColor = retro.titleTeal,
                    iconRes = R.drawable.ic_history,
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            text = if (current.isActive) {
                                stringResource(R.string.recap_session_active)
                            } else {
                                stringResource(R.string.recap_session_finished)
                            },
                            color = if (current.isActive) retro.warning else retro.textMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            lineHeight = 16.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RecapStatTile(
                                label = stringResource(R.string.recap_stat_duration),
                                value = recapDurationLabel(stats.durationMs),
                                fill = retro.titleTeal,
                                modifier = Modifier.weight(1f),
                            )
                            RecapStatTile(
                                label = stringResource(R.string.recap_stat_captures),
                                value = stats.captureCount.toString(),
                                fill = retro.titleOrange,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RecapStatTile(
                                label = stringResource(R.string.recap_stat_words),
                                value = stats.uniqueWords.toString(),
                                fill = retro.titlePink,
                                modifier = Modifier.weight(1f),
                            )
                            RecapStatTile(
                                label = stringResource(R.string.recap_stat_lookups),
                                value = stats.lookupTotal.toString(),
                                fill = retro.titleYellow,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                notice?.let { text ->
                    Text(
                        text = text,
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

                if (words.isEmpty()) {
                    RetroSupportNote(
                        text = stringResource(R.string.recap_empty_no_lookups),
                        textAlign = TextAlign.Center,
                    )
                } else {
                    RetroSupportLabel(text = stringResource(R.string.recap_words_title))
                    RecapModel.visibleWords(words, expanded).forEach { word ->
                        RecapWordCard(word = word, onGrade = { status -> onGrade(word, status) })
                    }
                    if (RecapModel.canExpand(words)) {
                        RetroSupportButton(
                            text = stringResource(R.string.recap_action_show_all, words.size),
                            onClick = onShowAll,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecapStatTile(
    label: String,
    value: String,
    fill: Color,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .retroHardCase(retro.hardShadow, 12.dp, 2.dp)
            .clip(shape)
            .background(retro.soft(fill, 0.32f, 0.28f))
            .border(2.dp, retro.ink, shape)
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Text(
            text = label.uppercase(),
            color = retro.onSoft(fill),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.8.sp,
            lineHeight = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            color = retro.text,
            fontSize = 19.sp,
            fontWeight = FontWeight.Black,
            lineHeight = 23.sp,
        )
    }
}

@Composable
private fun RecapWordCard(
    word: RecapWord,
    onGrade: (KnowledgeStatus) -> Unit,
) {
    val retro = LocalRetroStyle.current
    RetroSupportCard {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = buildString {
                            append(word.word)
                            if (word.reading.isNotBlank() && word.reading != word.word) {
                                append("  ").append(word.reading)
                            }
                        },
                        color = retro.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 24.sp,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.recap_word_lookups, word.lookupCount),
                        color = retro.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 16.sp,
                    )
                }
                Spacer(Modifier.width(8.dp))
                RecapStateBadge(status = word.currentStatus)
            }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RecapGradeChip(
                    label = stringResource(R.string.recap_action_learning),
                    selected = word.currentStatus == KnowledgeStatus.LEARNING,
                    onClick = { onGrade(KnowledgeStatus.LEARNING) },
                    modifier = Modifier.weight(1f),
                )
                RecapGradeChip(
                    label = stringResource(R.string.recap_action_known),
                    selected = word.currentStatus == KnowledgeStatus.KNOWN,
                    onClick = { onGrade(KnowledgeStatus.KNOWN) },
                    modifier = Modifier.weight(1f),
                )
                RecapGradeChip(
                    label = stringResource(R.string.recap_action_ignore),
                    selected = word.currentStatus == KnowledgeStatus.IGNORED,
                    onClick = { onGrade(KnowledgeStatus.IGNORED) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun RecapStateBadge(status: KnowledgeStatus) {
    val retro = LocalRetroStyle.current
    val tone = stateTone(retro, status)
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(retro.soft(tone, 0.32f, 0.26f))
            .border(1.5.dp, retro.ink, shape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(recapStateLabelRes(status)),
            color = retro.onSoft(tone),
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            lineHeight = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RecapGradeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retro = LocalRetroStyle.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) retro.accent else retro.panelSoft)
            .border(2.dp, retro.ink, shape)
            .heightIn(min = 48.dp)
            .semantics { this.selected = selected }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) onFillInk(retro.accent) else retro.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            lineHeight = 15.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun stateTone(retro: RetroStyle, status: KnowledgeStatus): Color = when (status) {
    KnowledgeStatus.NEW -> retro.textMuted
    KnowledgeStatus.LEARNING -> retro.warning
    KnowledgeStatus.REVIEWING -> retro.titleTeal
    KnowledgeStatus.KNOWN -> retro.accent
    KnowledgeStatus.IGNORED -> retro.danger
}

/**
 * Loads the session (or null) plus the local state map for its source
 * language; safe to call off the main thread, never throws.
 */
private fun loadRecap(
    context: Context,
    sessionId: String?,
): Pair<GameSession?, Map<String, KnowledgeStatus>> {
    val session = runCatching {
        if (sessionId != null) {
            GameSessionStore.session(context, sessionId)
        } else {
            GameSessionStore.activeOrLastSession(context)
        }
    }.getOrNull()
    if (session == null) return null to emptyMap()
    val lang = LocalWordStates.langFor(session.sourceLang.ifBlank { Prefs(context).sourceLangId.code })
    val states = runCatching { WordKnowledgeStore.statusMap(context, lang) }.getOrDefault(emptyMap())
    return session to states
}
