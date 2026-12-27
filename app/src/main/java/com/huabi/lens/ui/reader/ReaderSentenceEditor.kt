package com.huabi.lens.ui.reader

import android.content.Context
import com.huabi.lens.Prefs
import com.huabi.lens.grammar.GrammarDatabase
import com.huabi.lens.language.SourceLangId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Sentence-boundary editing for a reader lookup card. The learner can extend
 * or trim the sentence (for example to include the next wrapped line, or to
 * stop at a clause boundary) and get a fresh translation for exactly that
 * text.
 */
internal fun beginSentenceEdit(model: ReaderLookupCardModel, newSentence: String): ReaderLookupCardModel {
    val clean = newSentence.trim()
    return model.copy(
        sentence = clean,
        sentenceTranslation = null,
        sentenceTranslationLoading = clean.isNotEmpty(),
        sentenceTranslationUnavailable = false,
        sentenceGrammarLines = emptyList(),
    )
}

internal suspend fun finishSentenceEdit(
    appCtx: Context,
    model: ReaderLookupCardModel,
    newSentence: String,
    sentenceHook: ReaderSentenceTranslationHook,
    targetLang: String,
    effectiveLangId: SourceLangId,
): ReaderLookupCardModel {
    val clean = newSentence.trim()
    if (clean.isEmpty()) {
        return model.copy(
            sentenceTranslationLoading = false,
            sentenceTranslationUnavailable = true,
        )
    }
    val grammar = if (
        effectiveLangId == SourceLangId.JA ||
        effectiveLangId == SourceLangId.ZH ||
        effectiveLangId == SourceLangId.ZH_HANT
    ) {
        runCatching {
            GrammarDatabase.matchForLanguage(appCtx, clean, 4, effectiveLangId)
        }.getOrDefault(emptyList())
    } else {
        emptyList()
    }
    val grammarLines = grammar.map { point -> "${point.pattern} (${point.level}) · ${point.meaning}" }
    val sentenceLang = ReaderBookLanguage.lookupLanguageFor(
        text = clean,
        bookLanguage = effectiveLangId,
        appFallback = Prefs(appCtx).sourceLangId,
    )
    val outcome = try {
        withContext(Dispatchers.IO) {
            sentenceHook.translate(appCtx, clean, targetLang, sentenceLang)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        ReaderSentenceTranslationResult.Unavailable
    }
    return when (outcome) {
        is ReaderSentenceTranslationResult.Text -> model.copy(
            sentence = clean,
            sentenceTranslation = outcome.translation,
            sentenceTranslationLoading = false,
            sentenceTranslationUnavailable = false,
            sentenceGrammarLines = grammarLines,
        )
        ReaderSentenceTranslationResult.Unavailable -> model.copy(
            sentence = clean,
            sentenceTranslation = null,
            sentenceTranslationLoading = false,
            sentenceTranslationUnavailable = true,
            sentenceGrammarLines = grammarLines,
        )
    }
}
