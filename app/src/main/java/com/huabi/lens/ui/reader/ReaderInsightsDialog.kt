package com.huabi.lens.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.reader.BookDocument
import com.huabi.lens.language.SourceLanguageEngines
import com.huabi.lens.reader.analysis.AnalysisTokenizer
import com.huabi.lens.reader.analysis.BookPrepPlan
import com.huabi.lens.reader.analysis.BookVocabularyReport
import com.huabi.lens.reader.analysis.IPlusOneCandidate
import com.huabi.lens.reader.analysis.IPlusOneConfig
import com.huabi.lens.reader.analysis.IPlusOneFinder
import com.huabi.lens.reader.analysis.ReaderVocabularyAnalyzer
import com.huabi.lens.reader.analysis.ReaderVocabularyConfig
import com.huabi.lens.reader.analysis.ReadingInsightsFormatter
import com.huabi.lens.reader.analysis.ReadingReadiness
import com.huabi.lens.reader.study.KnowledgeStatus
import kotlin.math.roundToInt
import com.huabi.lens.reader.study.WordKnowledgeStore
import com.huabi.lens.ui.retro.LocalRetroStyle
import com.huabi.lens.ui.retro.panelAccent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Localized insights wording. The analyzer's English labels stay available
 * for Markdown/export consumers, while the on-screen sheet reads these string
 * resources so Spanish, Chinese and Thai UIs never show English prose.
 */
private fun localizedReadiness(ctx: android.content.Context, readiness: ReadingReadiness): String =
    ctx.getString(
        when (readiness) {
            ReadingReadiness.READY -> R.string.reader_polish_readiness_ready
            ReadingReadiness.SUPPORTED -> R.string.reader_polish_readiness_supported
            ReadingReadiness.CHALLENGING -> R.string.reader_polish_readiness_challenging
            ReadingReadiness.EMPTY -> R.string.reader_polish_readiness_empty
        },
    )

private fun localizedReadingTime(ctx: android.content.Context, minutes: Int): String =
    if (minutes <= 0) {
        ctx.getString(R.string.reader_polish_time_zero)
    } else {
        ctx.getString(R.string.reader_polish_time_minutes, minutes)
    }

private fun localizedLevelEstimate(ctx: android.content.Context, report: BookVocabularyReport): String {
    if (report.contentTokens <= 0) return ctx.getString(R.string.reader_polish_level_empty)
    val lang = report.lang.trim().lowercase(java.util.Locale.ROOT)
    if (!lang.startsWith("ja")) return ctx.getString(R.string.reader_polish_level_not_japanese)
    val level = report.estimatedJlptLevel?.takeIf { it.isNotBlank() }
        ?: ctx.getString(R.string.reader_polish_level_unknown)
    return ctx.getString(R.string.reader_polish_level_estimate, level)
}

/**
 * Pre-reading / reading insights for the current book: coverage and known
 * word counts, frequent unknown words to pre-teach, and i+1 sentence picks.
 * Analysis runs off the main thread over the lazily-read document pages.
 */
@Composable
internal fun ReaderBookInsightsDialog(
    appCtx: android.content.Context,
    document: BookDocument,
    langId: com.huabi.lens.language.SourceLangId,
    onJump: (page: Int, sentence: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val retro = LocalRetroStyle.current
    val scope = rememberCoroutineScope()
    // System Back closes this full-screen insight sheet instead of leaving
    // the whole book (it lives in the reader's root Box, not a Dialog).
    BackHandler(enabled = true) { onDismiss() }
    val lang = remember(langId) { langId.code }
    var loading by remember { mutableStateOf(true) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var report by remember { mutableStateOf<com.huabi.lens.reader.analysis.BookVocabularyReport?>(null) }
    var plan by remember { mutableStateOf<BookPrepPlan?>(null) }
    var candidates by remember { mutableStateOf<List<IPlusOneCandidate>>(emptyList()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableStateOf(0) }
    var markedWords by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(document, reloadTick) {
        loading = true
        notice = null
        val outcome = withContext(Dispatchers.IO) {
            runCatching {
                val analyzerReport = ReaderVocabularyAnalyzer.analyzeWithStore(
                    ctx = appCtx,
                    doc = document,
                    langId = langId,
                    config = ReaderVocabularyConfig(lang = lang, topWords = 12, unknownLimit = 12),
                    onProgress = { p -> progress = (p.percent / 100.0).toFloat() },
                )
                val tokenizer = AnalysisTokenizer.fromEngine(SourceLanguageEngines.get(appCtx, langId))
                val statuses = WordKnowledgeStore.statusMap(appCtx, lang)
                val finds = IPlusOneFinder.forBook(
                    doc = document,
                    tokenizer = tokenizer,
                    statuses = statuses,
                    config = IPlusOneConfig(
                        limit = 8,
                        unknownImportance = analyzerReport.frequentWords
                            .filter { it.isUnknown }
                            .associate { it.word to it.count },
                    ),
                )
                val prep = BookPrepPlan.build(analyzerReport, finds, topN = 8)
                val marked = prep.preTeach.filter { item ->
                    statuses[com.huabi.lens.vocab.states.LocalWordStates.normalizeWord(item.word)] != null &&
                        statuses[com.huabi.lens.vocab.states.LocalWordStates.normalizeWord(item.word)] != KnowledgeStatus.NEW
                }.map { it.word }.toSet()
                Triple(analyzerReport, prep, finds) to marked
            }
        }
        loading = false
        progress = null
        outcome.onSuccess { result ->
            val (triple, marked) = result
            report = triple.first
            plan = triple.second
            candidates = triple.third
            markedWords = marked
        }.onFailure {
            notice = appCtx.getString(R.string.reader_insights_failed)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(retro.ink.copy(alpha = 0.55f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { },
                )
                .clip(RoundedCornerShape(16.dp))
                .background(retro.panel)
                .border(2.dp, retro.ink, RoundedCornerShape(16.dp)),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(retro.titleBerry)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    appCtx.getString(R.string.reader_insights_title),
                    color = retro.titleInk,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ReaderChipButton(
                    text = appCtx.getString(R.string.reader_lookup_close),
                    onClick = onDismiss,
                    fill = retro.panel,
                    textColor = retro.text,
                )
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            color = retro.accent, strokeWidth = 2.dp,
                            modifier = Modifier.height(18.dp).width(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            progress?.let { appCtx.getString(R.string.reader_insights_progress, (it * 100).toInt()) }
                                ?: appCtx.getString(R.string.reader_insights_analyzing),
                            color = retro.textMuted, fontSize = 12.sp,
                        )
                    }
                }
                val note = notice
                if (note != null) {
                    Text(note, color = retro.textMuted, fontSize = 12.sp, lineHeight = 17.sp)
                }
                val r = report
                val p = plan
                if (r != null && p != null) {
                    if (r.empty) {
                        Text(
                            appCtx.getString(R.string.reader_insights_empty),
                            color = retro.textMuted, fontSize = 13.sp,
                        )
                    } else {
                        Text(
                            appCtx.getString(R.string.reader_insights_coverage, r.coveragePercent.roundToInt()),
                            color = retro.text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            appCtx.getString(
                                R.string.reader_insights_known_line,
                                r.familiarCount, r.uniqueWords, r.unknownWords.size,
                            ),
                            color = retro.textMuted, fontSize = 12.sp, lineHeight = 17.sp,
                        )
                        Text(
                            localizedReadiness(appCtx, p.readiness),
                            color = retro.panelAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        )
                        Text(
                            appCtx.getString(
                                R.string.reader_insights_estimate,
                                localizedLevelEstimate(appCtx, r),
                                localizedReadingTime(appCtx, p.readingTime.minutes),
                            ),
                            color = retro.textHint, fontSize = 11.sp, lineHeight = 15.sp,
                        )

                        if (p.preTeach.isNotEmpty()) {
                            Text(
                                appCtx.getString(R.string.reader_insights_preteach),
                                color = retro.text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            )
                            p.preTeach.forEach { item ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            item.word + if (item.reading.isNotBlank() && item.reading != item.word) " · " + item.reading else "",
                                            color = retro.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            item.sampleSentence,
                                            color = retro.textMuted, fontSize = 11.sp, lineHeight = 15.sp,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    val isMarked = item.word in markedWords
                                    ReaderChipButton(
                                        text = appCtx.getString(
                                            if (isMarked) R.string.reader_insights_marked else R.string.reader_insights_mark_learning,
                                        ),
                                        onClick = {
                                            markedWords = markedWords + item.word
                                            scope.launch {
                                                withContext(Dispatchers.IO) {
                                                    runCatching {
                                                        WordKnowledgeStore.setStatus(
                                                            appCtx, lang, item.word, KnowledgeStatus.LEARNING,
                                                            item.reading.ifBlank { null },
                                                        )
                                                    }
                                                }
                                                reloadTick++
                                            }
                                        },
                                        fill = if (isMarked) retro.accent else retro.panelSoft,
                                        textColor = if (isMarked) retro.titleInk else retro.text,
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ReaderChipButton(
                                    text = appCtx.getString(R.string.reader_insights_mark_all),
                                    onClick = {
                                        markedWords = markedWords + p.preTeach.map { it.word }
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                runCatching { p.markLearning(appCtx, lang) }
                                            }
                                            reloadTick++
                                        }
                                    },
                                    fill = retro.accent,
                                    textColor = com.huabi.lens.ui.retro.onFillInk(retro.accent),
                                )
                            }
                        }

                        if (candidates.isNotEmpty()) {
                            Text(
                                appCtx.getString(R.string.reader_insights_iplusone),
                                color = retro.text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            )
                            candidates.forEach { candidate ->
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(retro.panelSoft)
                                        .border(1.dp, retro.divider, RoundedCornerShape(10.dp))
                                        .padding(8.dp),
                                ) {
                                    Text(
                                        appCtx.getString(
                                            R.string.reader_insights_iplusone_meta,
                                            candidate.unknownWords.joinToString(", "),
                                            candidate.page + 1,
                                        ),
                                        color = retro.panelAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        candidate.sentence,
                                        color = retro.text, fontSize = 13.sp, lineHeight = 19.sp,
                                    )
                                    if (candidate.page >= 0) {
                                        Spacer(Modifier.height(4.dp))
                                        ReaderChipButton(
                                            text = appCtx.getString(R.string.reader_insights_go_page, candidate.page + 1),
                                            onClick = { onJump(candidate.page, candidate.sentence) },
                                            fill = retro.panel, textColor = retro.text,
                                        )
                                    }
                                }
                            }
                        } else {
                            Text(
                                appCtx.getString(R.string.reader_insights_iplusone_hint),
                                color = retro.textMuted, fontSize = 11.sp, lineHeight = 15.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}
