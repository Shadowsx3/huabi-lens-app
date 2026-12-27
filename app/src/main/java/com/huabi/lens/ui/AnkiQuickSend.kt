package com.huabi.lens.ui

import android.content.Context
import com.huabi.lens.Prefs
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ui.reader.ReaderBookLanguage

/**
 * Add-to-Anki for a word card that came from a lookup surface outside the
 * full word-detail page (reader lookup card, News word card). Resolves the
 * word through the same local pipeline the card used, then sends one Anki
 * word card through the existing one-tap dispatcher and reports the outcome
 * with the shared toast.
 */
suspend fun sendLookupWordToAnki(
    ctx: Context,
    word: String,
    reading: String,
    sourceLangId: SourceLangId,
    sentence: String?,
    sentenceTranslation: String?,
    fallbackDefinition: String,
) {
    val app = ctx.applicationContext
    try {
        val appLang = Prefs(app).sourceLangId
        val lookupLang = ReaderBookLanguage.lookupLanguageFor(
            text = word,
            bookLanguage = sourceLangId,
            appFallback = appLang,
        )
        val resolved = runCatching {
            SourceWordLookup.resolve(
                appCtx = app,
                lookupForm = word,
                reading = reading,
                surface = word,
                sourceLangId = lookupLang,
            )
        }.getOrNull()
        val data = resolved?.data
        val pos = data?.senses.orEmpty()
            .flatMap { it.pos }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(", ")
        val definition = fallbackDefinition.ifBlank {
            data?.senses.orEmpty().joinToString("\n") { it.definition }.trim()
        }
        val result = app.oneTapSendWord(
            word = resolved?.word?.ifBlank { word } ?: word,
            reading = resolved?.reading ?: reading,
            pos = pos,
            entry = resolved?.entry,
            entries = resolved?.entries.orEmpty(),
            defResult = null,
            fallbackDefinition = definition,
            freqScore = data?.freqScore ?: 0,
            pitch = data?.pitch.orEmpty(),
            frequencies = data?.frequencies.orEmpty(),
            screenshotPath = null,
            sourceLangId = lookupLang,
            sentence = WordCardExamples.wordCardSentence(sentence, sentenceTranslation, word),
        )
        oneTapResultToast(app, result, CardMode.WORD)
    } catch (_: Exception) {
        oneTapSendFailedToast(app)
    }
}

/** True when an Anki app is installed so lookup surfaces can offer the button. */
fun isAnkiAvailable(ctx: Context): Boolean =
    runCatching { Prefs(ctx).ankiApp.isInstalled(ctx.packageManager) }.getOrDefault(false)
