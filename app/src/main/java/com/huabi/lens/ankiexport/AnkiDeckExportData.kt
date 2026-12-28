package com.huabi.lens.ankiexport

import android.content.Context
import com.huabi.lens.Prefs
import com.huabi.lens.companion.CompanionHub
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.ReaderLookupLog
import com.huabi.lens.reader.study.StudyIo
import com.huabi.lens.reader.study.WordKnowledgeStore
import com.huabi.lens.review.ReviewCard
import com.huabi.lens.review.ReviewDeckStore
import com.huabi.lens.ui.SourceWordLookup
import com.huabi.lens.vocab.states.LocalWordStates
import org.json.JSONArray
import org.json.JSONObject

/** Where a word came from in the app's study data. */
enum class AnkiExportWordOrigin { WORD_LOG, SAVED_WORD }

/** A review-deck card together with its normalized language key. */
data class AnkiExportReviewEntry(
    val lang: String,
    val card: ReviewCard,
)

/**
 * One word looked up in the app (the companion word log) or saved locally
 * through reader grading (a "saved word" that the companion snapshot does
 * not list yet).
 */
data class AnkiExportLookupWord(
    val lang: String,
    val word: String,
    val reading: String = "",
    val meanings: List<String> = emptyList(),
    val sentence: String = "",
    val origin: AnkiExportWordOrigin = AnkiExportWordOrigin.WORD_LOG,
)

/** Read-only snapshot of everything the export screen can offer. */
data class AnkiExportCollection(
    val review: List<AnkiExportReviewEntry> = emptyList(),
    val lookup: List<AnkiExportLookupWord> = emptyList(),
    /** Clock the snapshot was loaded with (drives "due now" previews). */
    val loadedAtMs: Long = 0L,
    /**
     * Raw review-deck names keyed by [AnkiDeckExportData.deckKey] (language +
     * deck id). Empty in fixtures that do not need deck grouping; a missing
     * deck name makes its cards fall back to the requested deck.
     */
    val deckNames: Map<String, String> = emptyMap(),
) {
    /** Languages that actually have review cards, in stable display order. */
    val reviewLanguages: List<String>
        get() = review.asSequence().map { it.lang }.distinct().toList()

    val reviewTotal: Int get() = review.size
    val lookupTotal: Int get() = lookup.size

    /** Raw deck name from the review store for a card's language + deck id, or null when unknown. */
    fun deckNameFor(lang: String, deckId: String): String? =
        deckNames[AnkiDeckExportData.deckKey(lang, deckId)]
}

/**
 * Gathers the export sources without mutating any store:
 *  - review-deck cards for every language that has a deck file language
 *    key, read through [ReviewDeckStore.list];
 *  - companion word-log words from [CompanionHub.snapshotJson] plus local
 *    saved words from [WordKnowledgeStore] that the snapshot does not list,
 *    mirroring the Word log screen's merge. `IGNORED` words are left out, and
 *    meanings for locally saved words that were never in the snapshot are
 *    resolved best-effort through [SourceWordLookup] (bounded), with
 *    surrounding sentences taken from [ReaderLookupLog].
 */
object AnkiDeckExportData {

    /** Upper bound on dictionary lookups for saved words missing a gloss. */
    const val MAX_LOCAL_GLOSS_LOOKUPS = 60

    /**
     * Reads the current snapshot. [glossResolver] overrides the dictionary
     * lookup used for saved words that never appeared in the word log; it
     * exists so unit tests can run without dictionary data, and production
     * callers pass null to use [SourceWordLookup].
     */
    suspend fun load(
        ctx: Context,
        nowMs: Long = System.currentTimeMillis(),
        glossResolver: (suspend (lang: String, word: String, reading: String) -> List<String>)? = null,
    ): AnkiExportCollection {
        val appCtx = ctx.applicationContext ?: ctx
        val prefs = Prefs(appCtx)
        val currentLang = LocalWordStates.langFor(prefs.sourceLangId.code)

        // Review deck: discover language keys from the store's own export
        // (which includes languages the enum does not list), then list each.
        val reviewLangs = LinkedHashSet<String>()
        runCatching { ReviewDeckStore.exportJson(appCtx, null, nowMs) }.getOrNull()?.let { json ->
            val langsObj = runCatching { JSONObject(json).optJSONObject("langs") }.getOrNull()
            langsObj?.keys()?.forEach { raw ->
                val cards = langsObj.optJSONObject(raw)?.optJSONObject("cards")
                if (cards != null && cards.length() > 0) reviewLangs += LocalWordStates.langFor(raw)
            }
        }
        val orderedReviewLangs = buildList {
            if (currentLang in reviewLangs) add(currentLang)
            addAll(reviewLangs.filter { it != currentLang }.sorted())
        }
        val review = ArrayList<AnkiExportReviewEntry>()
        val deckNames = LinkedHashMap<String, String>()
        for (lang in orderedReviewLangs) {
            val cards = runCatching { ReviewDeckStore.list(appCtx, lang) }.getOrDefault(emptyList())
            for (card in cards) review += AnkiExportReviewEntry(lang, card)
            val decks = runCatching { ReviewDeckStore.decks(appCtx, lang) }.getOrDefault(emptyList())
            for (deck in decks) deckNames[deckKey(lang, deck.id)] = deck.name
        }

        // Word log snapshot (companion overlay lookups).
        val snapshot = runCatching { CompanionHub.snapshotJson(appCtx) }.getOrNull()
        val lookup = ArrayList<AnkiExportLookupWord>()
        val seenKeys = HashSet<String>()
        val snapshotKeysWithoutLang = HashSet<String>()
        val snapshotArray = snapshot?.optJSONArray("words")
        if (snapshotArray != null) {
            for (i in 0 until snapshotArray.length()) {
                val obj = snapshotArray.optJSONObject(i) ?: continue
                val word = obj.optString("word").trim().ifEmpty { obj.optString("lookupForm").trim() }
                if (word.isEmpty()) continue
                val lookupForm = obj.optString("lookupForm").trim()
                val reading = obj.optString("reading").trim()
                val rawLang = obj.optString("sourceLang").trim().ifBlank { prefs.sourceLangId.code }
                val lang = LocalWordStates.langFor(rawLang)
                val meanings = readStringList(obj.optJSONArray("meanings"), limit = 8)
                val sentence = obj.optString("sentence").trim()
                val key = keyOf(lang, word)
                snapshotKeysWithoutLang += normalizeKey(word)
                if (lookupForm.isNotEmpty()) snapshotKeysWithoutLang += normalizeKey(lookupForm)
                if (!seenKeys.add(key)) continue
                lookup += AnkiExportLookupWord(
                    lang = lang,
                    word = word,
                    reading = reading,
                    meanings = meanings,
                    sentence = sentence,
                    origin = AnkiExportWordOrigin.WORD_LOG,
                )
            }
        }

        // Locally graded / saved words the snapshot does not list.
        val candidateLangs = linkedSetOf(currentLang).apply {
            SourceLangId.entries.forEach { add(LocalWordStates.langFor(it.code)) }
            addAll(reviewLangs)
        }
        val localEntries = ArrayList<Pair<String, com.huabi.lens.reader.study.WordKnowledge>>()
        for (lang in candidateLangs) {
            val entries = runCatching { WordKnowledgeStore.list(appCtx, lang) }.getOrDefault(emptyList())
            for (entry in entries) {
                if (entry.status == KnowledgeStatus.IGNORED) continue
                val word = entry.word.trim()
                if (word.isEmpty()) continue
                val key = keyOf(lang, word)
                if (key in seenKeys) continue
                if (normalizeKey(word) in snapshotKeysWithoutLang) continue
                if (!seenKeys.add(key)) continue
                localEntries += lang to entry
            }
        }

        if (localEntries.isNotEmpty()) {
            val contexts = lookupContexts(appCtx)
            var lookupsLeft = MAX_LOCAL_GLOSS_LOOKUPS
            for ((lang, entry) in localEntries) {
                val key = normalizeKey(entry.word)
                val meanings = if (lookupsLeft > 0) {
                    lookupsLeft--
                    if (glossResolver != null) {
                        glossResolver(lang, entry.word, entry.reading)
                    } else {
                        resolveMeanings(appCtx, lang, entry.word, entry.reading)
                    }
                } else {
                    emptyList()
                }
                lookup += AnkiExportLookupWord(
                    lang = lang,
                    word = entry.word.trim(),
                    reading = entry.reading.trim(),
                    meanings = meanings,
                    sentence = contexts[key].orEmpty(),
                    origin = AnkiExportWordOrigin.SAVED_WORD,
                )
            }
        }

        return AnkiExportCollection(
            review = review,
            lookup = lookup,
            loadedAtMs = nowMs,
            deckNames = deckNames,
        )
    }

    /** Stable map key for a review deck: normalized language + normalized deck id. */
    internal fun deckKey(lang: String, deckId: String): String =
        StudyIo.normalizeLang(lang) + "\u0000" + ReviewDeckStore.normalizeDeckId(deckId)

    private fun readStringList(array: JSONArray?, limit: Int): List<String> {
        if (array == null) return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until array.length()) {
            if (out.size >= limit) break
            val value = array.optString(i).replace('\n', ' ').replace('\r', ' ').trim()
            if (value.isNotEmpty() && value !in out) out += value
        }
        return out
    }

    private fun lookupContexts(ctx: Context): Map<String, String> {
        val out = HashMap<String, String>()
        val entries = runCatching {
            ReaderLookupLog.listRecent(ctx, ReaderLookupLog.MAX_ENTRIES)
        }.getOrDefault(emptyList())
        for (entry in entries) {
            val sentence = entry.context.trim()
            if (sentence.isEmpty()) continue
            val key = normalizeKey(entry.word)
            if (key.isNotEmpty() && key !in out) out[key] = sentence.take(240)
        }
        return out
    }

    private suspend fun resolveMeanings(ctx: Context, lang: String, word: String, reading: String): List<String> {
        val source = SourceLangId.fromCode(lang) ?: return emptyList()
        val resolved = runCatching {
            SourceWordLookup.resolve(
                appCtx = ctx,
                lookupForm = word,
                reading = reading,
                surface = word,
                sourceLangId = source,
            )
        }.getOrNull() ?: return emptyList()
        return resolved.data.senses
            .take(4)
            .map { it.definition.replace('\n', ' ').replace('\r', ' ').trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    internal fun keyOf(lang: String, word: String): String = "$lang\u0000${normalizeKey(word)}"

    internal fun normalizeKey(word: String): String =
        word.trim().replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT)
}
