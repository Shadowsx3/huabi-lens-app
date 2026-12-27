package com.huabi.lens.ui

import android.content.Context
import com.huabi.lens.Prefs
import com.huabi.lens.anki.GrammarCardBuilder
import com.huabi.lens.grammar.GrammarDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bridge from the bundled grammar reference ([GrammarDatabase]) to the card
 * grammar field. Sentence cards carry the grammar points matched in the
 * sentence; word cards carry the points matched in the word's first example
 * sentence when it has one, else in the word text itself. Empty when nothing
 * matches (any language without Japanese patterns, or a plain sentence with
 * no recognised pattern), so the field stays empty and templates that gate
 * on it omit the section. Loading of the grammar asset happens on
 * [Dispatchers.Default] and never fails the send.
 */
object AnkiGrammarCard {

    private const val MAX_ITEMS = 4

    suspend fun forSentence(ctx: Context, sentence: String, header: String): String {
        if (sentence.isBlank()) return ""
        return match(ctx, sentence, header)
    }

    suspend fun forWord(
        ctx: Context,
        word: String,
        exampleSentence: String?,
        header: String,
    ): String {
        val text = exampleSentence?.takeIf { it.isNotBlank() } ?: word
        if (text.isBlank()) return ""
        return match(ctx, text, header)
    }

    private suspend fun match(ctx: Context, text: String, header: String): String =
        withContext(Dispatchers.Default) {
            val points = try {
                GrammarDatabase.matchForLanguage(
                    ctx.applicationContext,
                    text,
                    MAX_ITEMS,
                    Prefs(ctx.applicationContext).sourceLangId,
                )
            } catch (_: Exception) {
                emptyList()
            }
            GrammarCardBuilder.html(
                points.map { GrammarCardBuilder.Item(it.pattern, it.level, it.meaning) },
                header,
            )
        }
}
