package com.huabi.lens.ui.reader

import android.content.Context

/**
 * Tiny local store for words the reader saved from the lookup card. Kept in
 * plain shared preferences under the reader's own file so it never collides
 * with the app's main preferences or review pipelines.
 */
object ReaderWordSaver {
    private const val PREFS_NAME = "huabi_reader_saved_words"
    private const val KEY_ENTRIES = "entries"
    private const val SEP = "\u0001"

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun savedWordKey(word: String, reading: String?): String =
        word.trim() + SEP + reading?.trim().orEmpty()

    private fun entries(ctx: Context): Set<String> =
        prefs(ctx).getStringSet(KEY_ENTRIES, emptySet()).orEmpty()

    fun isSaved(ctx: Context, model: ReaderLookupCardModel): Boolean {
        val prefix = savedWordKey(model.word, model.reading) + SEP
        return entries(ctx).any { it.startsWith(prefix) }
    }

    /** Save [model] into the local reader store. [sourceLangId] is the book's
     *  resolved language; null keeps the app-wide source fallback. */
    fun save(
        ctx: Context,
        model: ReaderLookupCardModel,
        sourceLangId: com.huabi.lens.language.SourceLangId? = null,
    ) {
        val prefix = savedWordKey(model.word, model.reading) + SEP
        val current = entries(ctx)
        if (current.any { it.startsWith(prefix) }) return
        val firstSense = model.senses.firstOrNull()?.definition.orEmpty().replace('\n', ' ')
        val updated = current.toMutableSet()
        updated.add(prefix + firstSense)
        prefs(ctx).edit().putStringSet(KEY_ENTRIES, updated).apply()
        // Feed the reading study layer: saving a word makes it a local
        // LEARNING word and logs the lookup for review/history under the
        // book's language, never the app-wide source language.
        runCatching {
            val app = ctx.applicationContext
            val appLang = com.huabi.lens.Prefs(app).sourceLangId
            val effective = ReaderBookLanguage.lookupLanguageFor(
                text = model.word,
                bookLanguage = sourceLangId ?: appLang,
                appFallback = appLang,
            )
            val lang = com.huabi.lens.sluka.SlukaStore.langFor(effective)
            val store = com.huabi.lens.reader.study.WordKnowledgeStore
            if (store.status(app, lang, model.word) == com.huabi.lens.reader.study.KnowledgeStatus.NEW) {
                store.setStatus(app, lang, model.word, com.huabi.lens.reader.study.KnowledgeStatus.LEARNING, model.reading)
            }
            store.recordEncounter(app, lang, model.word, reading = model.reading)
            com.huabi.lens.reader.study.ReaderLookupLog.record(
                app, model.word, model.reading.orEmpty(),
                context = model.sentence.orEmpty(), lang = lang,
            )
        }
    }
}
