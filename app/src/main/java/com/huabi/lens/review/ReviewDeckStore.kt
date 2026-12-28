package com.huabi.lens.review

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.StudyIo
import com.huabi.lens.reader.study.WordKnowledge
import com.huabi.lens.reader.study.WordKnowledgeStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Local, fully offline review deck persisted under
 * `filesDir/reader_study/review_deck.json` through [StudyIo] atomic writes.
 *
 * The store now manages named decks and basic/cloze cards per language while
 * keeping every single-deck API source compatible:
 *
 *  - Each language always has a default deck ([DEFAULT_DECK_ID]) whose cards
 *    keep the historical id `lang|word`. Existing deck files (version 1) load
 *    unchanged: every old card lands in the default deck as a basic card.
 *    Custom decks get generated ids and cards there use `lang|deck|word`, so
 *    the same word can live in several decks without colliding.
 *  - Deck operations: [decks], [deck], [deckSummaries], [createDeck],
 *    [renameDeck], [deleteDeck] (removes the deck and its cards, returning
 *    them for undo), [duplicateDeck] (copies cards as fresh NEW cards) and
 *    [restoreDeck] (undo). Cards can be moved between decks with [moveCards].
 *  - Card operations: [addCard] (also accepts [ReviewCardKind.CLOZE] plus
 *    `{{c1::word}}` cloze text and tags), [updateCard] (by id; can rename the
 *    word, change deck/kind/cloze/tags without touching scheduling fields),
 *    [addTagsToCards], [removeById], [removeCards] and [restoreCards].
 *  - [syncFromWordKnowledge] imports entries graded LEARNING, REVIEWING or
 *    KNOWN as fresh, immediately due cards into the default deck. NEW and
 *    IGNORED entries are never imported. Existing cards keep their schedule,
 *    gloss, context and source; the sync only fills a blank reading. It never
 *    deletes cards whose knowledge status later weakens or becomes IGNORED.
 *  - [grade] and [gradeById] delegate to [ReviewScheduler]. Grading a missing
 *    card returns null; grading a suspended card returns it unchanged.
 *
 * Persistence follows the [WordKnowledgeStore] pattern: one in-memory
 * [ReviewDeckBook] per file (cached by absolute path), all reads and writes
 * synchronized on it, atomic rewrite on every mutation, and tolerant loads
 * (missing, blank, truncated or otherwise corrupt JSON degrades to an empty
 * deck, and individual malformed cards are skipped).
 *
 * Limits: at most [MAX_CARDS_PER_LANG] cards per language and
 * [MAX_DECKS_PER_LANG] decks per language. When the card cap is hit, the
 * lowest-value card is evicted first: NEW before LEARNING, RELEARNING, REVIEW
 * and SUSPENDED, then the oldest updatedAt, then alphabetical word order. The
 * card just added, imported or restored is never evicted.
 */
object ReviewDeckStore {

    const val FORMAT = "huabi-review-deck"
    const val VERSION = 2
    const val FILE_NAME = "review_deck.json"

    const val DEFAULT_DECK_ID = "default"
    const val DEFAULT_DECK_NAME = "Default"

    const val MAX_CARDS_PER_LANG = 20_000
    const val MAX_DECKS_PER_LANG = 50
    const val MAX_DECK_ID_LENGTH = 24
    const val MAX_DECK_NAME_LENGTH = 60
    const val MAX_WORD_LENGTH = WordKnowledgeStore.MAX_WORD_LENGTH
    const val MAX_READING_LENGTH = WordKnowledgeStore.MAX_READING_LENGTH
    const val MAX_GLOSS_LENGTH = 240
    const val MAX_CONTEXT_LENGTH = 400
    const val MAX_SOURCE_LENGTH = 24
    const val MAX_CLOZE_LENGTH = 600
    const val MAX_TAGS = 12
    const val MAX_TAG_LENGTH = 24

    const val SOURCE_WORD_KNOWLEDGE = "word-knowledge"
    const val SOURCE_EMULATOR = "emulator"
    const val SOURCE_READER = "reader"
    const val SOURCE_MANUAL = "manual"
    const val SOURCE_IMPORT = "import"

    private val books = ConcurrentHashMap<String, ReviewDeckBook>()

    fun fileFor(ctx: Context): File = StudyIo.file(ctx, FILE_NAME)

    /**
     * Stable card id: "lang|word" for the default deck (unchanged from the
     * single-deck format) and "lang|deck|word" for custom decks.
     */
    fun cardId(
        lang: String,
        word: String,
        deckId: String = DEFAULT_DECK_ID,
    ): String {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        val d = normalizeDeckId(deckId)
        return if (d == DEFAULT_DECK_ID) "$l|$w" else "$l|$d|$w"
    }

    /** Safe deck id: lowercase letters, digits, hyphen and underscore; blank falls back to the default deck. */
    fun normalizeDeckId(raw: String?): String {
        val lower = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val cleaned = buildString {
            for (ch in lower) {
                if (ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_') append(ch)
            }
        }
        if (cleaned.isEmpty()) return DEFAULT_DECK_ID
        val cut = cleaned.take(MAX_DECK_ID_LENGTH).trim('-', '_')
        return if (cut.isEmpty()) DEFAULT_DECK_ID else cut
    }

    fun normalizeDeckName(raw: String): String = StudyIo.normalizeToken(raw, MAX_DECK_NAME_LENGTH)

    fun normalizeGloss(raw: String): String = StudyIo.normalizeToken(raw, MAX_GLOSS_LENGTH)

    fun normalizeContext(raw: String): String = StudyIo.normalizeToken(raw, MAX_CONTEXT_LENGTH)

    /** Plain cloze sentence: whitespace collapsed, control characters dropped, length capped. Markup is kept. */
    fun normalizeCloze(raw: String): String = StudyIo.normalizeToken(raw, MAX_CLOZE_LENGTH)

    /** Sanitized tags: trimmed, single-line, deduplicated case-insensitively, capped to [MAX_TAGS]. */
    fun normalizeTags(raw: List<String>): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for (item in raw) {
            if (out.size >= MAX_TAGS) break
            val tag = StudyIo.normalizeToken(item, MAX_TAG_LENGTH)
            if (tag.isEmpty()) continue
            if (seen.add(tag.lowercase(Locale.ROOT))) out += tag
        }
        return out
    }

    /** Splits a comma/semicolon/ideographic-comma separated tag field into normalized tags. */
    fun splitTags(raw: String): List<String> =
        normalizeTags(raw.split(',', '，', ';', '；', '、'))

    internal fun normalizeSource(raw: String): String? =
        StudyIo.normalizeToken(raw, MAX_SOURCE_LENGTH).ifEmpty { null }

    private fun book(ctx: Context): ReviewDeckBook {
        val file = fileFor(ctx)
        val key = file.absolutePath
        books[key]?.let { return it }
        synchronized(books) {
            books[key]?.let { return it }
            val loaded = ReviewDeckBook()
            val text = StudyIo.readText(file)
            if (text != null) runCatching { loaded.importJson(text, replace = true) }
            books[key] = loaded
            return loaded
        }
    }

    private fun persist(ctx: Context, book: ReviewDeckBook) {
        StudyIo.writeTextAtomic(fileFor(ctx), book.toJson(exportedAt = System.currentTimeMillis()))
    }

    // ------------------------------------------------------------------ sync

    /**
     * Seeds cards for every word in [lang] whose knowledge status is LEARNING,
     * REVIEWING or KNOWN into the default deck. New cards start as NEW, due at
     * [nowMs], with source [SOURCE_WORD_KNOWLEDGE]. Existing cards keep
     * schedule, gloss, context and source; a blank reading is filled from the
     * knowledge entry. Returns how many cards were created or updated (0 on a
     * repeated call).
     */
    fun syncFromWordKnowledge(
        ctx: Context,
        lang: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        val entries = WordKnowledgeStore.list(ctx, lang)
        if (entries.none { it.status.isReviewable() }) return 0
        val b = book(ctx)
        synchronized(b) {
            val changed = b.sync(StudyIo.normalizeLang(lang), entries, nowMs)
            if (changed > 0) persist(ctx, b)
            return changed
        }
    }

    // ----------------------------------------------------------------- cards

    /**
     * Adds a card or merges lookup content into an existing one without
     * overwriting its schedule. Returns the stored card, or null for a blank
     * word (or for a cloze card without a valid `{{cN::...}}` deletion).
     * A new card is immediately due at [nowMs].
     *
     * [deckId] defaults to the default deck; an unknown custom deck id falls
     * back to the default deck. [clozeText] is only kept for
     * [ReviewCardKind.CLOZE]; for an existing basic card, passing a valid
     * cloze text and [ReviewCardKind.CLOZE] converts it in place.
     */
    fun addCard(
        ctx: Context,
        lang: String,
        word: String,
        reading: String? = null,
        gloss: String? = null,
        context: String? = null,
        source: String? = null,
        nowMs: Long = System.currentTimeMillis(),
        deckId: String? = null,
        cardKind: ReviewCardKind = ReviewCardKind.BASIC,
        clozeText: String? = null,
        tags: List<String>? = null,
    ): ReviewCard? {
        if (StudyIo.normalizeWord(word).isEmpty()) return null
        val b = book(ctx)
        synchronized(b) {
            val result = b.add(
                lang = lang,
                word = word,
                reading = reading,
                gloss = gloss,
                context = context,
                source = source,
                nowMs = nowMs,
                deckId = deckId,
                cardKind = cardKind,
                clozeText = clozeText,
                tags = tags,
            ) ?: return null
            if (result.changed) persist(ctx, b)
            return result.card
        }
    }

    /**
     * Updates the learner-editable content of a default-deck card without
     * touching any scheduling field. Unlike [addCard], an explicit blank
     * [reading], [gloss] or [context] clears that field, so the card editor
     * can remove a meaning. A null argument leaves that field unchanged.
     * Returns the stored card, or null when the card does not exist.
     */
    fun updateContent(
        ctx: Context,
        lang: String,
        word: String,
        reading: String? = null,
        gloss: String? = null,
        context: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewCard? {
        val b = book(ctx)
        synchronized(b) {
            val l = StudyIo.normalizeLang(lang)
            val id = cardId(l, word)
            val before = b.cardById(id) ?: return null
            val updated = b.updateCard(l, id, reading = reading, gloss = gloss, context = context, nowMs = nowMs)
                ?: return null
            if (updated != before) persist(ctx, b)
            return updated
        }
    }

    /**
     * Full edit of one card by id: word (rename), reading, gloss, context,
     * deck, kind, cloze text and tags. Null arguments leave that field
     * unchanged; blank strings clear reading/gloss/context/tags (a blank word
     * or invalid cloze is rejected with null). Scheduling fields are never
     * touched. Returns the stored card, or null when the card is missing or
     * the edit would collide with another card, use an unknown deck, or leave
     * a cloze card without a deletion.
     */
    fun updateCard(
        ctx: Context,
        id: String,
        word: String? = null,
        reading: String? = null,
        gloss: String? = null,
        context: String? = null,
        deckId: String? = null,
        cardKind: ReviewCardKind? = null,
        clozeText: String? = null,
        tags: List<String>? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewCard? {
        val b = book(ctx)
        synchronized(b) {
            val l = StudyIo.normalizeLang(id.substringBefore('|'))
            val before = b.cardById(id) ?: return null
            val updated = b.updateCard(
                lang = l,
                id = id,
                word = word,
                reading = reading,
                gloss = gloss,
                context = context,
                deckId = deckId,
                cardKind = cardKind,
                clozeText = clozeText,
                tags = tags,
                nowMs = nowMs,
            ) ?: return null
            if (updated != before) persist(ctx, b)
            return updated
        }
    }

    fun card(ctx: Context, lang: String, word: String): ReviewCard? {
        val b = book(ctx)
        synchronized(b) { return b.card(lang, word) }
    }

    fun cardInDeck(ctx: Context, lang: String, deckId: String, word: String): ReviewCard? {
        val b = book(ctx)
        synchronized(b) { return b.cardInDeck(lang, deckId, word) }
    }

    fun cardById(ctx: Context, id: String): ReviewCard? {
        val b = book(ctx)
        synchronized(b) { return b.cardById(id) }
    }

    fun grade(
        ctx: Context,
        lang: String,
        word: String,
        grade: ReviewGrade,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewCard? {
        val b = book(ctx)
        val settings = ReviewFsrs.loadSettings(ctx)
        synchronized(b) {
            val before = b.card(lang, word) ?: return null
            val updated = b.grade(lang, word, grade, nowMs, settings) ?: return null
            persist(ctx, b)
            recordFsrsLog(ctx, before, updated, grade, nowMs, settings)
            return updated
        }
    }

    fun gradeById(
        ctx: Context,
        id: String,
        grade: ReviewGrade,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewCard? {
        val b = book(ctx)
        val settings = ReviewFsrs.loadSettings(ctx)
        synchronized(b) {
            val before = b.cardById(id) ?: return null
            val updated = b.gradeById(id, grade, nowMs, settings) ?: return null
            persist(ctx, b)
            recordFsrsLog(ctx, before, updated, grade, nowMs, settings)
            return updated
        }
    }

    private fun recordFsrsLog(
        ctx: Context,
        before: ReviewCard,
        updated: ReviewCard,
        grade: ReviewGrade,
        nowMs: Long,
        settings: ReviewSchedulingSettings,
    ) {
        if (!settings.fsrsEnabled) return
        if (updated == before) return
        val elapsed = ReviewFsrs.elapsedDays(before, nowMs)
        ReviewLogStore.record(ctx, updated.id, ReviewFsrs.ratingOf(grade), nowMs, elapsed)
    }

    fun suspend(
        ctx: Context,
        lang: String,
        word: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewCard? = setSuspended(ctx, lang, word, true, nowMs)

    fun unsuspend(
        ctx: Context,
        lang: String,
        word: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewCard? = setSuspended(ctx, lang, word, false, nowMs)

    fun setSuspendedById(
        ctx: Context,
        id: String,
        suspend: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewCard? {
        val b = book(ctx)
        synchronized(b) {
            val before = b.cardById(id) ?: return null
            val updated = b.setSuspendedById(id, suspend, nowMs) ?: return null
            if (updated != before) persist(ctx, b)
            return updated
        }
    }

    private fun setSuspended(
        ctx: Context,
        lang: String,
        word: String,
        suspend: Boolean,
        nowMs: Long,
    ): ReviewCard? {
        val b = book(ctx)
        synchronized(b) {
            val l = StudyIo.normalizeLang(lang)
            val id = cardId(l, word)
            val before = b.cardById(id) ?: return null
            val updated = b.setSuspendedById(id, suspend, nowMs) ?: return null
            if (updated != before) persist(ctx, b)
            return updated
        }
    }

    fun remove(ctx: Context, lang: String, word: String): Boolean {
        val b = book(ctx)
        synchronized(b) {
            val removed = b.remove(lang, word)
            if (removed) persist(ctx, b)
            return removed
        }
    }

    /** Removes one card by id and returns it (null when missing), so the caller can offer undo. */
    fun removeById(ctx: Context, id: String): ReviewCard? {
        val b = book(ctx)
        synchronized(b) {
            val removed = b.removeById(id) ?: return null
            persist(ctx, b)
            return removed
        }
    }

    /** Removes several cards by id and returns those that existed, in input order. */
    fun removeCards(ctx: Context, ids: List<String>): List<ReviewCard> {
        val b = book(ctx)
        synchronized(b) {
            val removed = b.removeCards(ids)
            if (removed.isNotEmpty()) persist(ctx, b)
            return removed
        }
    }

    /** Re-inserts removed cards exactly as they were (undo). Cards whose id already exists are kept as-is. */
    fun restoreCards(ctx: Context, cards: List<ReviewCard>): Int {
        val b = book(ctx)
        synchronized(b) {
            val restored = b.restoreCards(cards)
            if (restored > 0) persist(ctx, b)
            return restored
        }
    }

    /** Every card for [lang], unsuspended and suspended, ordered by dueAt then word. */
    fun list(ctx: Context, lang: String): List<ReviewCard> {
        val b = book(ctx)
        synchronized(b) { return b.list(lang) }
    }

    /** Cards in one deck for [lang], ordered by dueAt then word. Unknown custom decks yield an empty list. */
    fun listInDeck(ctx: Context, lang: String, deckId: String): List<ReviewCard> {
        val b = book(ctx)
        synchronized(b) { return b.listDeck(lang, deckId) }
    }

    /**
     * Unsuspended cards whose dueAt is at or before [nowMs], earliest due
     * first (ties by word), capped at [limit]. Covers every deck of [lang].
     */
    fun dueCards(
        ctx: Context,
        lang: String,
        limit: Int = Int.MAX_VALUE,
        nowMs: Long = System.currentTimeMillis(),
    ): List<ReviewCard> {
        val b = book(ctx)
        synchronized(b) { return b.due(lang, nowMs, limit) }
    }

    /** Unsuspended due cards in one deck of [lang], earliest due first, capped at [limit]. */
    fun dueCardsInDeck(
        ctx: Context,
        lang: String,
        deckId: String,
        limit: Int = Int.MAX_VALUE,
        nowMs: Long = System.currentTimeMillis(),
    ): List<ReviewCard> {
        val b = book(ctx)
        synchronized(b) { return b.dueDeck(lang, deckId, nowMs, limit) }
    }

    fun dueCount(ctx: Context, lang: String, nowMs: Long = System.currentTimeMillis()): Int {
        val b = book(ctx)
        synchronized(b) { return b.counts(lang, nowMs).due }
    }

    fun totalCount(ctx: Context, lang: String): Int {
        val b = book(ctx)
        synchronized(b) { return b.counts(lang, 0L).total }
    }

    fun counts(ctx: Context, lang: String, nowMs: Long = System.currentTimeMillis()): ReviewCounts {
        val b = book(ctx)
        synchronized(b) { return b.counts(lang, nowMs) }
    }

    fun countsInDeck(
        ctx: Context,
        lang: String,
        deckId: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewCounts {
        val b = book(ctx)
        synchronized(b) { return b.countsForDeck(lang, deckId, nowMs) }
    }

    // ----------------------------------------------------------------- decks

    /** Decks for [lang], default deck first then custom decks in creation order. Always contains the default deck. */
    fun decks(ctx: Context, lang: String): List<ReviewDeck> {
        val b = book(ctx)
        synchronized(b) { return b.listDecks(lang) }
    }

    fun deck(ctx: Context, lang: String, deckId: String): ReviewDeck? {
        val b = book(ctx)
        synchronized(b) { return b.deck(lang, deckId) }
    }

    /** Decks with their card totals at [nowMs], default deck first. */
    fun deckSummaries(
        ctx: Context,
        lang: String,
        nowMs: Long = System.currentTimeMillis(),
    ): List<ReviewDeckSummary> {
        val b = book(ctx)
        synchronized(b) { return b.deckSummaries(lang, nowMs) }
    }

    /**
     * Creates a custom deck. Returns null for a blank name, a name already
     * used in [lang] (case-insensitive) or when [MAX_DECKS_PER_LANG] is reached.
     */
    fun createDeck(
        ctx: Context,
        lang: String,
        name: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewDeck? {
        val b = book(ctx)
        synchronized(b) {
            val created = b.createDeck(lang, name, nowMs) ?: return null
            persist(ctx, b)
            return created
        }
    }

    /** Renames any existing deck (including the default deck). Null for a blank/duplicate name or missing deck. */
    fun renameDeck(
        ctx: Context,
        lang: String,
        deckId: String,
        name: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewDeck? {
        val b = book(ctx)
        synchronized(b) {
            val before = b.deck(lang, deckId) ?: return null
            val updated = b.renameDeck(lang, deckId, name, nowMs) ?: return null
            if (updated != before) persist(ctx, b)
            return updated
        }
    }

    /**
     * Deletes a deck and every card in it, returning the removed deck and
     * cards for [restoreDeck]. Deleting the default deck removes its cards and
     * keeps the (empty) default deck available. Unknown decks return
     * [DeckDeleteResult.deleted] false.
     */
    fun deleteDeck(ctx: Context, lang: String, deckId: String): DeckDeleteResult {
        val b = book(ctx)
        synchronized(b) {
            val result = b.deleteDeck(lang, deckId)
            if (result.deleted) persist(ctx, b)
            return result
        }
    }

    /**
     * Copies a deck and its cards into a new deck. Copied cards are fresh NEW
     * cards due at [nowMs] (content, kind, cloze text and tags are kept;
     * scheduling resets). Pass [name] for a localized copy name; when null the
     * source name plus " (copy)" is used. The final name is made unique.
     */
    fun duplicateDeck(
        ctx: Context,
        lang: String,
        deckId: String,
        name: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): ReviewDeck? {
        val b = book(ctx)
        synchronized(b) {
            val created = b.duplicateDeck(lang, deckId, name, nowMs) ?: return null
            persist(ctx, b)
            return created
        }
    }

    /** Undoes [deleteDeck]: recreates the deck if needed and restores its cards. Returns how many cards came back. */
    fun restoreDeck(
        ctx: Context,
        lang: String,
        deck: ReviewDeck,
        cards: List<ReviewCard> = emptyList(),
    ): Int {
        val b = book(ctx)
        synchronized(b) {
            val restored = b.restoreDeck(lang, deck, cards)
            persist(ctx, b)
            return restored
        }
    }

    /**
     * Moves cards (by id, possibly across decks of the same language) to
     * [targetDeckId]. Cards already in the target deck, unknown cards or a
     * card whose word already exists in the target deck are skipped and
     * counted in [CardMoveResult.skipped]. Scheduling and content are kept.
     */
    fun moveCards(
        ctx: Context,
        ids: List<String>,
        targetDeckId: String,
        nowMs: Long = System.currentTimeMillis(),
    ): CardMoveResult {
        val b = book(ctx)
        synchronized(b) {
            val result = b.moveCards(ids, targetDeckId, nowMs)
            if (result.moved > 0) persist(ctx, b)
            return result
        }
    }

    /** Adds [tags] to each card id (union with existing tags, capped). Returns how many cards changed. */
    fun addTagsToCards(
        ctx: Context,
        ids: List<String>,
        tags: List<String>,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        val b = book(ctx)
        synchronized(b) {
            val changed = b.addTags(ids, tags, nowMs)
            if (changed > 0) persist(ctx, b)
            return changed
        }
    }

    // ------------------------------------------------------------------- io

    /** JSON export of one language, or every language when [lang] is null. */
    fun exportJson(
        ctx: Context,
        lang: String? = null,
        exportedAt: Long = System.currentTimeMillis(),
    ): String {
        val b = book(ctx)
        synchronized(b) { return b.toJson(langFilter = lang, exportedAt = exportedAt) }
    }

    /**
     * Merges [json] produced by [exportJson]. New cards and decks are added
     * (respecting caps); for an existing card the incoming copy wins only
     * when its updatedAt is strictly newer, and ties keep the local card.
     * Returns how many cards were added or replaced.
     */
    fun importJson(ctx: Context, json: String): Int {
        val b = book(ctx)
        synchronized(b) {
            val deckRevisionBefore = b.deckRevision
            val applied = b.importJson(json, replace = false)
            if (applied > 0 || b.deckRevision != deckRevisionBefore) persist(ctx, b)
            return applied
        }
    }

    /** Drops cached decks so the next call reloads from disk (simulated process restart). */
    @VisibleForTesting
    fun clearMemoryForTest() {
        books.clear()
    }

    /**
     * Drops cached decks so the next call reloads the JSON from disk. Called
     * by the local backup centre after a restore replaced the deck file.
     */
    fun invalidateCacheForRestore() {
        books.clear()
    }

    /** Drops the cached deck and deletes its JSON file. */
    @VisibleForTesting
    fun resetForTest(ctx: Context) {
        val file = fileFor(ctx)
        books.remove(file.absolutePath)
        StudyIo.delete(file)
    }

    private fun KnowledgeStatus.isReviewable(): Boolean =
        this == KnowledgeStatus.LEARNING || this == KnowledgeStatus.REVIEWING || this == KnowledgeStatus.KNOWN
}

/**
 * Pure in-memory review deck. Android-free apart from org.json for
 * serialization; the public [ReviewDeckStore] adds Context, file IO and the
 * in-memory cache on top. Tests can drive it directly with a fixed clock.
 */
internal class ReviewDeckBook(
    maxCardsPerLang: Int = ReviewDeckStore.MAX_CARDS_PER_LANG,
) {
    private val cap: Int = maxCardsPerLang.coerceAtLeast(1)
    private val decks: MutableMap<String, LinkedHashMap<String, ReviewDeck>> = LinkedHashMap()
    private val cards: MutableMap<String, LinkedHashMap<String, ReviewCard>> = LinkedHashMap()

    /** Bumped whenever the deck list itself changes, so callers know to persist deck-only edits. */
    var deckRevision: Int = 0
        private set

    internal data class PutResult(val card: ReviewCard, val created: Boolean, val changed: Boolean)

    private fun langDecks(lang: String): LinkedHashMap<String, ReviewDeck> =
        decks.getOrPut(lang) { LinkedHashMap() }

    private fun ensureDefaultDeck(lang: String): ReviewDeck {
        val map = langDecks(lang)
        return map.getOrPut(ReviewDeckStore.DEFAULT_DECK_ID) {
            ReviewDeck(ReviewDeckStore.DEFAULT_DECK_ID, lang, ReviewDeckStore.DEFAULT_DECK_NAME)
        }
    }

    private fun langFromId(id: String): String? {
        val sep = id.indexOf('|')
        if (sep <= 0) return null
        return StudyIo.normalizeLang(id.substring(0, sep))
    }

    // --------------------------------------------------------------- reads

    fun card(lang: String, word: String): ReviewCard? {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        if (w.isEmpty()) return null
        return cards[l]?.get(ReviewDeckStore.cardId(l, w))
    }

    fun cardInDeck(lang: String, deckId: String, word: String): ReviewCard? {
        val l = StudyIo.normalizeLang(lang)
        val d = ReviewDeckStore.normalizeDeckId(deckId)
        val w = StudyIo.normalizeWord(word)
        if (w.isEmpty()) return null
        val map = cards[l] ?: return null
        if (d != ReviewDeckStore.DEFAULT_DECK_ID && decks[l]?.containsKey(d) != true) return null
        return map[ReviewDeckStore.cardId(l, w, d)]
    }

    fun cardById(id: String): ReviewCard? {
        val l = langFromId(id) ?: return null
        return cards[l]?.get(id)
    }

    fun list(lang: String): List<ReviewCard> {
        val map = cards[StudyIo.normalizeLang(lang)] ?: return emptyList()
        return map.values.sortedWith(DUE_ORDER)
    }

    fun listDeck(lang: String, deckId: String): List<ReviewCard> {
        val l = StudyIo.normalizeLang(lang)
        val d = ReviewDeckStore.normalizeDeckId(deckId)
        val map = cards[l] ?: return emptyList()
        if (d != ReviewDeckStore.DEFAULT_DECK_ID && decks[l]?.containsKey(d) != true) return emptyList()
        return map.values.filter { it.deckId == d }.sortedWith(DUE_ORDER)
    }

    fun due(lang: String, nowMs: Long, limit: Int): List<ReviewCard> {
        if (limit <= 0) return emptyList()
        val map = cards[StudyIo.normalizeLang(lang)] ?: return emptyList()
        return map.values
            .filter { it.isDueAt(nowMs) }
            .sortedWith(DUE_ORDER)
            .take(limit)
    }

    fun dueDeck(lang: String, deckId: String, nowMs: Long, limit: Int): List<ReviewCard> {
        if (limit <= 0) return emptyList()
        val l = StudyIo.normalizeLang(lang)
        val d = ReviewDeckStore.normalizeDeckId(deckId)
        val map = cards[l] ?: return emptyList()
        if (d != ReviewDeckStore.DEFAULT_DECK_ID && decks[l]?.containsKey(d) != true) return emptyList()
        return map.values
            .filter { it.deckId == d && it.isDueAt(nowMs) }
            .sortedWith(DUE_ORDER)
            .take(limit)
    }

    fun counts(lang: String, nowMs: Long): ReviewCounts {
        val map = cards[StudyIo.normalizeLang(lang)] ?: return ReviewCounts()
        return countsOf(map.values, nowMs)
    }

    fun countsForDeck(lang: String, deckId: String, nowMs: Long): ReviewCounts {
        val l = StudyIo.normalizeLang(lang)
        val d = ReviewDeckStore.normalizeDeckId(deckId)
        val map = cards[l] ?: return ReviewCounts()
        if (d != ReviewDeckStore.DEFAULT_DECK_ID && decks[l]?.containsKey(d) != true) return ReviewCounts()
        return countsOf(map.values.filter { it.deckId == d }, nowMs)
    }

    private fun countsOf(values: Collection<ReviewCard>, nowMs: Long): ReviewCounts {
        var due = 0
        var suspended = 0
        var new = 0
        var learning = 0
        var review = 0
        for (c in values) {
            if (c.suspended || c.state == ReviewState.SUSPENDED) {
                suspended++
                continue
            }
            if (c.isDueAt(nowMs)) due++
            when (c.state) {
                ReviewState.NEW -> new++
                ReviewState.LEARNING, ReviewState.RELEARNING -> learning++
                ReviewState.REVIEW -> review++
                ReviewState.SUSPENDED -> {}
            }
        }
        return ReviewCounts(
            total = values.size,
            due = due,
            suspended = suspended,
            new = new,
            learning = learning,
            review = review,
        )
    }

    // --------------------------------------------------------------- write

    fun add(
        lang: String,
        word: String,
        reading: String? = null,
        gloss: String? = null,
        context: String? = null,
        source: String? = null,
        nowMs: Long = 0L,
        deckId: String? = null,
        cardKind: ReviewCardKind = ReviewCardKind.BASIC,
        clozeText: String? = null,
        tags: List<String>? = null,
    ): PutResult? {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        if (w.isEmpty()) return null
        val now = nowMs.coerceAtLeast(0L)
        val deckMap = langDecks(l)
        ensureDefaultDeck(l)
        val requestedDeck = ReviewDeckStore.normalizeDeckId(deckId ?: ReviewDeckStore.DEFAULT_DECK_ID)
        val targetDeckId = if (requestedDeck == ReviewDeckStore.DEFAULT_DECK_ID || deckMap.containsKey(requestedDeck)) {
            requestedDeck
        } else {
            ReviewDeckStore.DEFAULT_DECK_ID
        }
        val normReading = reading?.let { StudyIo.normalizeReading(it) }.orEmpty()
        val normGloss = gloss?.let { ReviewDeckStore.normalizeGloss(it) }.orEmpty()
        val normContext = context?.let { ReviewDeckStore.normalizeContext(it) }.orEmpty()
        val normSource = source?.let { ReviewDeckStore.normalizeSource(it) }
        val normCloze = clozeText?.let { ReviewDeckStore.normalizeCloze(it) }.orEmpty()
        val wantsCloze = cardKind == ReviewCardKind.CLOZE
        if (wantsCloze && normCloze.isNotEmpty() && !ClozeSupport.hasCloze(normCloze)) return null
        val normTags = tags?.let { ReviewDeckStore.normalizeTags(it) }
        val id = ReviewDeckStore.cardId(l, w, targetDeckId)
        val map = cards.getOrPut(l) { LinkedHashMap() }
        val existing = map[id]
        if (existing == null) {
            if (wantsCloze && !ClozeSupport.hasCloze(normCloze)) return null
            val created = ReviewCard(
                id = id,
                lang = l,
                word = w,
                reading = normReading,
                gloss = normGloss,
                context = normContext,
                source = normSource ?: ReviewDeckStore.SOURCE_MANUAL,
                createdAt = now,
                updatedAt = now,
                dueAt = now,
                intervalDays = 0f,
                ease = ReviewScheduler.INITIAL_EASE,
                repetitions = 0,
                lapses = 0,
                state = ReviewState.NEW,
                lastReviewedAt = 0L,
                lastGrade = null,
                suspended = false,
                suspendedFrom = null,
                deckId = targetDeckId,
                cardKind = if (wantsCloze) ReviewCardKind.CLOZE else ReviewCardKind.BASIC,
                clozeText = if (wantsCloze) normCloze else "",
                tags = normTags ?: emptyList(),
            )
            map[id] = created
            trim(l, protectedId = id)
            return PutResult(map[id] ?: created, created = true, changed = true)
        }
        var merged = existing.copy(
            reading = if (normReading.isNotEmpty()) normReading else existing.reading,
            gloss = if (normGloss.isNotEmpty()) normGloss else existing.gloss,
            context = if (normContext.isNotEmpty()) normContext else existing.context,
            source = normSource ?: existing.source,
        )
        if (wantsCloze && normCloze.isNotEmpty() && ClozeSupport.hasCloze(normCloze)) {
            merged = merged.copy(cardKind = ReviewCardKind.CLOZE, clozeText = normCloze)
        }
        if (normTags != null && normTags.isNotEmpty()) {
            merged = merged.copy(tags = ReviewDeckStore.normalizeTags(merged.tags + normTags))
        }
        if (merged == existing) return PutResult(existing, created = false, changed = false)
        val stamped = merged.copy(updatedAt = maxOf(existing.updatedAt, now))
        map[id] = stamped
        return PutResult(stamped, created = false, changed = true)
    }

    /**
     * Explicit edit of the learner-editable content of one card by id. Blank
     * strings clear reading/gloss/context/tags; null leaves them untouched.
     * Word/deck/kind/cloze are validated; scheduling fields are never modified.
     */
    fun updateCard(
        lang: String,
        id: String,
        word: String? = null,
        reading: String? = null,
        gloss: String? = null,
        context: String? = null,
        deckId: String? = null,
        cardKind: ReviewCardKind? = null,
        clozeText: String? = null,
        tags: List<String>? = null,
        nowMs: Long = 0L,
    ): ReviewCard? {
        val l = StudyIo.normalizeLang(lang)
        val map = cards[l] ?: return null
        val existing = map[id] ?: return null
        val now = nowMs.coerceAtLeast(0L)
        val resolvedWord = word?.let { StudyIo.normalizeWord(it) } ?: existing.word
        if (resolvedWord.isEmpty()) return null
        val resolvedKind = cardKind ?: existing.cardKind
        var resolvedCloze = clozeText?.let { ReviewDeckStore.normalizeCloze(it) } ?: existing.clozeText
        if (resolvedKind == ReviewCardKind.CLOZE) {
            if (!ClozeSupport.hasCloze(resolvedCloze)) return null
        } else {
            resolvedCloze = ""
        }
        val deckMap = langDecks(l)
        ensureDefaultDeck(l)
        val requestedDeck = deckId?.let { ReviewDeckStore.normalizeDeckId(it) } ?: existing.deckId
        val resolvedDeck = when {
            requestedDeck == ReviewDeckStore.DEFAULT_DECK_ID -> requestedDeck
            deckMap.containsKey(requestedDeck) -> requestedDeck
            else -> return null
        }
        val newId = ReviewDeckStore.cardId(l, resolvedWord, resolvedDeck)
        if (newId != existing.id && map.containsKey(newId)) return null
        val resolvedTags = tags?.let { ReviewDeckStore.normalizeTags(it) } ?: existing.tags
        val updated = existing.copy(
            id = newId,
            word = resolvedWord,
            reading = reading?.let { StudyIo.normalizeReading(it) } ?: existing.reading,
            gloss = gloss?.let { ReviewDeckStore.normalizeGloss(it) } ?: existing.gloss,
            context = context?.let { ReviewDeckStore.normalizeContext(it) } ?: existing.context,
            deckId = resolvedDeck,
            cardKind = resolvedKind,
            clozeText = resolvedCloze,
            tags = resolvedTags,
        )
        if (updated == existing) return existing
        val stamped = updated.copy(updatedAt = maxOf(existing.updatedAt, now))
        map.remove(existing.id)
        map[stamped.id] = stamped
        return stamped
    }

    /**
     * Explicit edit of the learner-editable content of a default-deck card.
     * Blank strings clear the field; null leaves it untouched. Scheduling
     * fields are never modified.
     */
    fun updateContent(
        lang: String,
        word: String,
        reading: String? = null,
        gloss: String? = null,
        context: String? = null,
        nowMs: Long = 0L,
    ): ReviewCard? {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        if (w.isEmpty()) return null
        val id = ReviewDeckStore.cardId(l, w)
        cards[l]?.get(id) ?: return null
        return updateCard(l, id, reading = reading, gloss = gloss, context = context, nowMs = nowMs)
    }

    /** Imports knowledge entries as cards in the default deck without touching existing schedules. Returns created + updated count. */
    fun sync(lang: String, entries: List<WordKnowledge>, nowMs: Long): Int {
        val l = StudyIo.normalizeLang(lang)
        val eligible = entries.filter {
            it.status == KnowledgeStatus.LEARNING ||
                it.status == KnowledgeStatus.REVIEWING ||
                it.status == KnowledgeStatus.KNOWN
        }
        if (eligible.isEmpty()) return 0
        val now = nowMs.coerceAtLeast(0L)
        ensureDefaultDeck(l)
        val map = cards.getOrPut(l) { LinkedHashMap() }
        var changed = 0
        for (e in eligible) {
            val w = StudyIo.normalizeWord(e.word)
            if (w.isEmpty()) continue
            val reading = StudyIo.normalizeReading(e.reading)
            val id = ReviewDeckStore.cardId(l, w)
            val existing = map[id]
            if (existing == null) {
                map[id] = ReviewCard(
                    id = id,
                    lang = l,
                    word = w,
                    reading = reading,
                    gloss = "",
                    context = "",
                    source = ReviewDeckStore.SOURCE_WORD_KNOWLEDGE,
                    createdAt = now,
                    updatedAt = now,
                    dueAt = now,
                    intervalDays = 0f,
                    ease = ReviewScheduler.INITIAL_EASE,
                    repetitions = 0,
                    lapses = 0,
                    state = ReviewState.NEW,
                    lastReviewedAt = 0L,
                    lastGrade = null,
                    suspended = false,
                    suspendedFrom = null,
                )
                trim(l, protectedId = id)
                changed++
            } else if (existing.reading.isEmpty() && reading.isNotEmpty()) {
                map[id] = existing.copy(reading = reading, updatedAt = maxOf(existing.updatedAt, now))
                changed++
            }
        }
        return changed
    }

    fun grade(
        lang: String,
        word: String,
        grade: ReviewGrade,
        nowMs: Long,
        settings: ReviewSchedulingSettings = ReviewSchedulingSettings(),
    ): ReviewCard? {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        if (w.isEmpty()) return null
        return gradeCard(l, ReviewDeckStore.cardId(l, w), grade, nowMs, settings)
    }

    fun gradeById(
        id: String,
        grade: ReviewGrade,
        nowMs: Long,
        settings: ReviewSchedulingSettings = ReviewSchedulingSettings(),
    ): ReviewCard? {
        val l = langFromId(id) ?: return null
        return gradeCard(l, id, grade, nowMs, settings)
    }

    private fun gradeCard(
        lang: String,
        id: String,
        grade: ReviewGrade,
        nowMs: Long,
        settings: ReviewSchedulingSettings,
    ): ReviewCard? {
        val map = cards[lang] ?: return null
        val existing = map[id] ?: return null
        val next = if (settings.fsrsEnabled) {
            ReviewFsrs.grade(existing, grade, nowMs, settings)
        } else {
            ReviewScheduler.grade(existing, grade, nowMs)
        }
        if (next != existing) map[id] = next
        return next
    }

    fun setSuspended(lang: String, word: String, suspend: Boolean, nowMs: Long): ReviewCard? {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        if (w.isEmpty()) return null
        return setSuspendedById(ReviewDeckStore.cardId(l, w), suspend, nowMs)
    }

    fun setSuspendedById(id: String, suspend: Boolean, nowMs: Long): ReviewCard? {
        val l = langFromId(id) ?: return null
        val map = cards[l] ?: return null
        val existing = map[id] ?: return null
        val next = if (suspend) {
            ReviewScheduler.suspend(existing, nowMs)
        } else {
            ReviewScheduler.unsuspend(existing, nowMs)
        }
        if (next != existing) map[id] = next
        return next
    }

    fun remove(lang: String, word: String): Boolean {
        val l = StudyIo.normalizeLang(lang)
        val w = StudyIo.normalizeWord(word)
        if (w.isEmpty()) return false
        val map = cards[l] ?: return false
        val removed = map.remove(ReviewDeckStore.cardId(l, w)) != null
        if (map.isEmpty()) cards.remove(l)
        return removed
    }

    fun removeById(id: String): ReviewCard? {
        val l = langFromId(id) ?: return null
        val map = cards[l] ?: return null
        val removed = map.remove(id) ?: return null
        if (map.isEmpty()) cards.remove(l)
        return removed
    }

    fun removeCards(ids: List<String>): List<ReviewCard> {
        val out = ArrayList<ReviewCard>()
        for (id in ids.distinct()) {
            val removed = removeById(id) ?: continue
            out += removed
        }
        return out
    }

    fun restoreCards(list: List<ReviewCard>): Int {
        var restored = 0
        for (raw in list) {
            val l = StudyIo.normalizeLang(raw.lang)
            val deckId = ReviewDeckStore.normalizeDeckId(raw.deckId)
            val deckMap = langDecks(l)
            ensureDefaultDeck(l)
            if (deckId != ReviewDeckStore.DEFAULT_DECK_ID && !deckMap.containsKey(deckId)) {
                if (deckMap.size >= ReviewDeckStore.MAX_DECKS_PER_LANG) continue
                deckMap[deckId] = ReviewDeck(
                    id = deckId,
                    lang = l,
                    name = uniqueDeckName(l, deckId),
                    createdAt = raw.createdAt,
                    updatedAt = raw.updatedAt,
                )
                deckRevision++
            }
            val expectedId = ReviewDeckStore.cardId(l, raw.word, deckId)
            val card = raw.copy(id = expectedId, lang = l, deckId = deckId)
            val map = cards.getOrPut(l) { LinkedHashMap() }
            if (map.containsKey(expectedId)) continue
            map[expectedId] = card
            trim(l, protectedId = expectedId)
            restored++
        }
        return restored
    }

    fun restoreDeck(lang: String, deck: ReviewDeck, list: List<ReviewCard>): Int {
        val l = StudyIo.normalizeLang(lang)
        val deckId = ReviewDeckStore.normalizeDeckId(deck.id)
        val deckMap = langDecks(l)
        ensureDefaultDeck(l)
        if (deckId != ReviewDeckStore.DEFAULT_DECK_ID && !deckMap.containsKey(deckId)) {
            if (deckMap.size < ReviewDeckStore.MAX_DECKS_PER_LANG) {
                val name = ReviewDeckStore.normalizeDeckName(deck.name)
                    .ifEmpty { ReviewDeckStore.DEFAULT_DECK_NAME }
                deckMap[deckId] = ReviewDeck(
                    id = deckId,
                    lang = l,
                    name = uniqueDeckName(l, name),
                    createdAt = deck.createdAt,
                    updatedAt = deck.updatedAt,
                )
                deckRevision++
            }
        }
        return restoreCards(list)
    }

    // --------------------------------------------------------------- decks

    fun listDecks(lang: String): List<ReviewDeck> {
        val l = StudyIo.normalizeLang(lang)
        ensureDefaultDeck(l)
        return decks[l]?.values?.toList().orEmpty()
    }

    fun deck(lang: String, deckId: String): ReviewDeck? {
        val l = StudyIo.normalizeLang(lang)
        val d = ReviewDeckStore.normalizeDeckId(deckId)
        ensureDefaultDeck(l)
        return decks[l]?.get(d)
    }

    fun deckSummaries(lang: String, nowMs: Long): List<ReviewDeckSummary> =
        listDecks(lang).map { ReviewDeckSummary(it, countsForDeck(lang, it.id, nowMs)) }

    fun createDeck(lang: String, name: String, nowMs: Long): ReviewDeck? {
        val l = StudyIo.normalizeLang(lang)
        val n = ReviewDeckStore.normalizeDeckName(name)
        if (n.isEmpty()) return null
        val map = langDecks(l)
        ensureDefaultDeck(l)
        if (map.size >= ReviewDeckStore.MAX_DECKS_PER_LANG) return null
        if (map.values.any { it.name.equals(n, ignoreCase = true) }) return null
        val now = nowMs.coerceAtLeast(0L)
        val id = newDeckId(l, now)
        val created = ReviewDeck(id = id, lang = l, name = n, createdAt = now, updatedAt = now)
        map[id] = created
        deckRevision++
        return created
    }

    fun renameDeck(lang: String, deckId: String, name: String, nowMs: Long): ReviewDeck? {
        val l = StudyIo.normalizeLang(lang)
        val d = ReviewDeckStore.normalizeDeckId(deckId)
        val n = ReviewDeckStore.normalizeDeckName(name)
        if (n.isEmpty()) return null
        val map = langDecks(l)
        ensureDefaultDeck(l)
        val existing = map[d] ?: return null
        if (map.values.any { it.id != d && it.name.equals(n, ignoreCase = true) }) return null
        if (existing.name == n) return existing
        val updated = existing.copy(name = n, updatedAt = maxOf(existing.updatedAt, nowMs.coerceAtLeast(0L)))
        map[d] = updated
        return updated
    }

    fun deleteDeck(lang: String, deckId: String): DeckDeleteResult {
        val l = StudyIo.normalizeLang(lang)
        val d = ReviewDeckStore.normalizeDeckId(deckId)
        val map = langDecks(l)
        ensureDefaultDeck(l)
        val existing = map[d] ?: return DeckDeleteResult()
        val langCards = cards[l]
        val removed = langCards?.values
            ?.filter { it.deckId == d }
            ?.sortedWith(DUE_ORDER)
            .orEmpty()
        if (langCards != null) {
            for (c in removed) langCards.remove(c.id)
            if (langCards.isEmpty()) cards.remove(l)
        }
        if (d != ReviewDeckStore.DEFAULT_DECK_ID) map.remove(d)
        deckRevision++
        return DeckDeleteResult(deck = existing, removedCards = removed)
    }

    fun duplicateDeck(lang: String, deckId: String, name: String?, nowMs: Long): ReviewDeck? {
        val l = StudyIo.normalizeLang(lang)
        val d = ReviewDeckStore.normalizeDeckId(deckId)
        val map = langDecks(l)
        ensureDefaultDeck(l)
        val source = map[d] ?: return null
        if (map.size >= ReviewDeckStore.MAX_DECKS_PER_LANG) return null
        val now = nowMs.coerceAtLeast(0L)
        val desired = ReviewDeckStore.normalizeDeckName(name ?: "${source.name} (copy)")
            .ifEmpty { source.name }
        val newName = uniqueDeckName(l, desired)
        val newId = newDeckId(l, now)
        val copy = ReviewDeck(id = newId, lang = l, name = newName, createdAt = now, updatedAt = now)
        map[newId] = copy
        deckRevision++
        val sourceCards = cards[l]?.values?.filter { it.deckId == d }.orEmpty()
        val langCards = cards.getOrPut(l) { LinkedHashMap() }
        for (c in sourceCards) {
            val id = ReviewDeckStore.cardId(l, c.word, newId)
            val copyCard = c.copy(
                id = id,
                deckId = newId,
                createdAt = now,
                updatedAt = now,
                dueAt = now,
                intervalDays = 0f,
                ease = ReviewScheduler.INITIAL_EASE,
                repetitions = 0,
                lapses = 0,
                state = ReviewState.NEW,
                lastReviewedAt = 0L,
                lastGrade = null,
                suspended = false,
                suspendedFrom = null,
            )
            langCards[id] = copyCard
            trim(l, protectedId = id)
        }
        return copy
    }

    fun moveCards(ids: List<String>, targetDeckId: String, nowMs: Long): CardMoveResult {
        val target = ReviewDeckStore.normalizeDeckId(targetDeckId)
        val now = nowMs.coerceAtLeast(0L)
        var moved = 0
        var skipped = 0
        for (id in ids.distinct()) {
            val l = langFromId(id)
            val map = if (l != null) cards[l] else null
            val card = map?.get(id)
            if (l == null || map == null || card == null) {
                skipped++
                continue
            }
            val deckMap = langDecks(l)
            ensureDefaultDeck(l)
            if (target != ReviewDeckStore.DEFAULT_DECK_ID && !deckMap.containsKey(target)) {
                skipped++
                continue
            }
            if (card.deckId == target) {
                skipped++
                continue
            }
            val newId = ReviewDeckStore.cardId(l, card.word, target)
            if (map.containsKey(newId)) {
                skipped++
                continue
            }
            map.remove(card.id)
            val stamped = card.copy(id = newId, deckId = target, updatedAt = maxOf(card.updatedAt, now))
            map[newId] = stamped
            moved++
        }
        return CardMoveResult(moved = moved, skipped = skipped)
    }

    fun addTags(ids: List<String>, tags: List<String>, nowMs: Long): Int {
        val add = ReviewDeckStore.normalizeTags(tags)
        if (add.isEmpty()) return 0
        val now = nowMs.coerceAtLeast(0L)
        var changed = 0
        for (id in ids.distinct()) {
            val l = langFromId(id) ?: continue
            val map = cards[l] ?: continue
            val card = map[id] ?: continue
            val merged = ReviewDeckStore.normalizeTags(card.tags + add)
            if (merged == card.tags) continue
            map[id] = card.copy(tags = merged, updatedAt = maxOf(card.updatedAt, now))
            changed++
        }
        return changed
    }

    private fun newDeckId(lang: String, nowMs: Long): String {
        val base = "d" + nowMs.coerceAtLeast(0L).toString(36)
        val map = decks[lang]
        var candidate = base.take(ReviewDeckStore.MAX_DECK_ID_LENGTH)
        var n = 1
        while (candidate == ReviewDeckStore.DEFAULT_DECK_ID || map?.containsKey(candidate) == true) {
            n++
            val suffix = n.toString(36)
            val keep = (ReviewDeckStore.MAX_DECK_ID_LENGTH - suffix.length).coerceAtLeast(1)
            candidate = base.take(keep) + suffix
        }
        return candidate
    }

    private fun uniqueDeckName(lang: String, desired: String): String {
        val existing = decks[lang]?.values?.map { it.name.lowercase(Locale.ROOT) }?.toSet().orEmpty()
        val clean = ReviewDeckStore.normalizeDeckName(desired).ifEmpty { ReviewDeckStore.DEFAULT_DECK_NAME }
        if (clean.lowercase(Locale.ROOT) !in existing) return clean
        var n = 2
        while (true) {
            val candidate = ReviewDeckStore.normalizeDeckName("$clean $n")
            if (candidate.lowercase(Locale.ROOT) !in existing) return candidate
            n++
        }
    }

    // ------------------------------------------------------------------ json

    fun toJson(langFilter: String? = null, exportedAt: Long = 0L): String {
        val root = JSONObject()
        root.put("format", ReviewDeckStore.FORMAT)
        root.put("version", ReviewDeckStore.VERSION)
        root.put("exportedAt", exportedAt)
        val langsObj = JSONObject()
        val keys: List<String> = if (langFilter == null) {
            (cards.keys + decks.keys).distinct()
        } else {
            listOf(StudyIo.normalizeLang(langFilter))
        }
        for (l in keys) {
            val langCards = cards[l]
            val langDeckMap = decks[l]
            if (langCards.isNullOrEmpty() && langDeckMap.isNullOrEmpty()) continue
            val cardsObj = JSONObject()
            val sortedCards = langCards?.values
                ?.sortedWith(compareBy<ReviewCard> { it.word }.thenBy { it.id })
                .orEmpty()
            for (c in sortedCards) {
                cardsObj.put(c.id, cardToJson(c))
            }
            val decksArr = JSONArray()
            val deckList = langDeckMap?.values?.toList()
                ?: listOf(ReviewDeck(ReviewDeckStore.DEFAULT_DECK_ID, l, ReviewDeckStore.DEFAULT_DECK_NAME))
            for (d in deckList) {
                val o = JSONObject()
                o.put("id", d.id)
                o.put("name", d.name)
                o.put("createdAt", d.createdAt)
                o.put("updatedAt", d.updatedAt)
                decksArr.put(o)
            }
            val langObj = JSONObject()
            langObj.put("cards", cardsObj)
            langObj.put("decks", decksArr)
            langsObj.put(l, langObj)
        }
        root.put("langs", langsObj)
        return root.toString()
    }

    private fun cardToJson(c: ReviewCard): JSONObject {
        val o = JSONObject()
        o.put("id", c.id)
        o.put("lang", c.lang)
        o.put("word", c.word)
        o.put("reading", c.reading)
        o.put("gloss", c.gloss)
        o.put("context", c.context)
        o.put("source", c.source)
        o.put("createdAt", c.createdAt)
        o.put("updatedAt", c.updatedAt)
        o.put("dueAt", c.dueAt)
        o.put("intervalDays", ReviewScheduler.clampInterval(c.intervalDays).toDouble())
        o.put("ease", ReviewScheduler.clampEase(c.ease).toDouble())
        o.put("repetitions", c.repetitions.coerceIn(0, ReviewScheduler.MAX_REPETITIONS))
        o.put("lapses", c.lapses.coerceIn(0, ReviewScheduler.MAX_LAPSES))
        o.put("state", c.state.name)
        o.put("lastReviewedAt", c.lastReviewedAt)
        c.lastGrade?.let { o.put("lastGrade", it.name) }
        o.put("suspended", c.suspended)
        c.suspendedFrom?.let { o.put("suspendedFrom", it.name) }
        if (c.deckId != ReviewDeckStore.DEFAULT_DECK_ID) o.put("deckId", c.deckId)
        if (c.cardKind == ReviewCardKind.CLOZE) {
            o.put("cardKind", c.cardKind.name)
            o.put("clozeText", c.clozeText)
        }
        if (c.tags.isNotEmpty()) {
            val arr = JSONArray()
            for (t in c.tags) arr.put(t)
            o.put("tags", arr)
        }
        if (c.hasFsrsMemory) {
            o.put("fsrsStability", c.fsrsStability)
            o.put("fsrsStabilityFast", c.fsrsStabilityFast)
            o.put("fsrsDifficulty", c.fsrsDifficulty)
            o.put("fsrsLearningStep", c.fsrsLearningStep)
            o.put("fsrsScheduledDays", c.fsrsScheduledDays)
            o.put("fsrsReps", c.fsrsReps)
            o.put("fsrsLastRating", c.fsrsLastRating)
        }
        return o
    }

    /**
     * Imports JSON written by [toJson]. With [replace] true current contents
     * are dropped first (disk load). Returns how many cards were added or
     * replaced. Malformed cards are skipped individually; decks listed before
     * the cards are restored, and unknown card deck ids fall back to the
     * default deck so no card is lost.
     */
    fun importJson(text: String, replace: Boolean = false): Int {
        val root = StudyIo.parseObject(text) ?: return 0
        val langsObj = root.optJSONObject("langs") ?: return 0
        if (replace) {
            cards.clear()
            decks.clear()
        }
        var applied = 0
        val langKeys = langsObj.keys()
        while (langKeys.hasNext()) {
            val rawLang = langKeys.next()
            val langObj = langsObj.optJSONObject(rawLang) ?: continue
            val l = StudyIo.normalizeLang(rawLang)
            importDecks(l, langObj.optJSONArray("decks"))
            val cardsObj = langObj.optJSONObject("cards") ?: continue
            val keys = cardsObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val obj = cardsObj.optJSONObject(key) ?: continue
                val card = parseCard(l, obj) ?: continue
                ensureDefaultDeck(l)
                val map = cards.getOrPut(l) { LinkedHashMap() }
                val local = map[card.id]
                if (local == null) {
                    map[card.id] = card
                    trim(l, protectedId = card.id)
                    applied++
                } else if (card.updatedAt > local.updatedAt && card != local) {
                    map[card.id] = card
                    applied++
                }
            }
        }
        return applied
    }

    private fun importDecks(lang: String, arr: JSONArray?) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = ReviewDeckStore.normalizeDeckId(obj.optString("id", ""))
            val rawName = ReviewDeckStore.normalizeDeckName(obj.optString("name", ""))
            val createdAt = obj.optLong("createdAt", 0L).coerceAtLeast(0L)
            val updatedAt = obj.optLong("updatedAt", createdAt).coerceAtLeast(0L)
            val map = langDecks(lang)
            if (id == ReviewDeckStore.DEFAULT_DECK_ID) {
                val current = ensureDefaultDeck(lang)
                val name = rawName.ifEmpty { current.name }
                val nextCreatedAt = if (current.createdAt == 0L) createdAt else current.createdAt
                val nextUpdatedAt = if (updatedAt > current.updatedAt) updatedAt else current.updatedAt
                val updated = current.copy(name = name, createdAt = nextCreatedAt, updatedAt = nextUpdatedAt)
                if (updated != current) {
                    map[ReviewDeckStore.DEFAULT_DECK_ID] = updated
                    deckRevision++
                }
                continue
            }
            if (rawName.isEmpty()) continue
            ensureDefaultDeck(lang)
            val existing = map[id]
            if (existing == null) {
                if (map.size >= ReviewDeckStore.MAX_DECKS_PER_LANG) continue
                map[id] = ReviewDeck(
                    id = id,
                    lang = lang,
                    name = uniqueDeckName(lang, rawName),
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                )
                deckRevision++
            } else if (updatedAt > existing.updatedAt &&
                map.values.none { it.id != id && it.name.equals(rawName, ignoreCase = true) }
            ) {
                map[id] = existing.copy(name = rawName, updatedAt = updatedAt)
                deckRevision++
            }
        }
    }

    private fun parseCard(lang: String, obj: JSONObject): ReviewCard? {
        val word = StudyIo.normalizeWord(obj.optString("word", ""))
        if (word.isEmpty()) return null
        val reading = StudyIo.normalizeReading(obj.optString("reading", ""))
        val gloss = StudyIo.normalizeToken(obj.optString("gloss", ""), ReviewDeckStore.MAX_GLOSS_LENGTH)
        val context = StudyIo.normalizeToken(obj.optString("context", ""), ReviewDeckStore.MAX_CONTEXT_LENGTH)
        val rawSource = obj.optString("source", "")
        val source = StudyIo.normalizeToken(rawSource, ReviewDeckStore.MAX_SOURCE_LENGTH)
            .ifEmpty { ReviewDeckStore.SOURCE_IMPORT }
        val createdAt = obj.optLong("createdAt", 0L).coerceAtLeast(0L)
        val updatedAt = obj.optLong("updatedAt", createdAt).coerceAtLeast(0L)
        val dueAt = obj.optLong("dueAt", updatedAt).coerceAtLeast(0L)
        val intervalDays = ReviewScheduler.clampInterval(obj.optDouble("intervalDays", 0.0).toFloat())
        val ease = ReviewScheduler.clampEase(
            obj.optDouble("ease", ReviewScheduler.INITIAL_EASE.toDouble()).toFloat(),
        )
        val repetitions = obj.optInt("repetitions", 0).coerceIn(0, ReviewScheduler.MAX_REPETITIONS)
        val lapses = obj.optInt("lapses", 0).coerceIn(0, ReviewScheduler.MAX_LAPSES)
        val lastReviewedAt = obj.optLong("lastReviewedAt", 0L).coerceAtLeast(0L)
        val parsedState = ReviewState.parseOrNull(obj.optString("state", "")) ?: ReviewState.NEW
        val suspendedFlag = obj.optBoolean("suspended", false)
        val suspended = suspendedFlag || parsedState == ReviewState.SUSPENDED
        val parsedFrom = ReviewState.parseOrNull(obj.optString("suspendedFrom", ""))
            ?.takeIf { it != ReviewState.SUSPENDED }
        val state = if (suspended) ReviewState.SUSPENDED else parsedState
        val suspendedFrom = when {
            !suspended -> null
            parsedFrom != null -> parsedFrom
            parsedState != ReviewState.SUSPENDED -> parsedState
            else -> null
        }
        val rawDeck = obj.optString("deckId", "")
        var deckId = ReviewDeckStore.normalizeDeckId(rawDeck.ifEmpty { ReviewDeckStore.DEFAULT_DECK_ID })
        if (deckId != ReviewDeckStore.DEFAULT_DECK_ID && decks[lang]?.containsKey(deckId) != true) {
            deckId = ReviewDeckStore.DEFAULT_DECK_ID
        }
        var kind = ReviewCardKind.parseOrNull(obj.optString("cardKind", "")) ?: ReviewCardKind.BASIC
        var cloze = ReviewDeckStore.normalizeCloze(obj.optString("clozeText", ""))
        if (kind == ReviewCardKind.CLOZE && !ClozeSupport.hasCloze(cloze)) {
            kind = ReviewCardKind.BASIC
            cloze = ""
        }
        if (kind == ReviewCardKind.BASIC) cloze = ""
        val tags = parseTagsArray(obj.optJSONArray("tags"))
        // FSRS-7 memory state: tolerant parse, invalid/absent -> zero memory
        // (the card is then initialized or migrated on its next FSRS grade).
        var fsrsStability = obj.optDouble("fsrsStability", 0.0)
        var fsrsStabilityFast = obj.optDouble("fsrsStabilityFast", 0.0)
        var fsrsDifficulty = obj.optDouble("fsrsDifficulty", 0.0)
        if (!fsrsStability.isFinite() || !fsrsStabilityFast.isFinite() || !fsrsDifficulty.isFinite() ||
            fsrsStability < 0.0 || fsrsStability > 36_500.0 ||
            fsrsStabilityFast < 0.0 || fsrsStabilityFast > 36_500.0 ||
            fsrsDifficulty < 0.0 || fsrsDifficulty > 10.0 ||
            (fsrsStability > 0.0 && (fsrsStabilityFast <= 0.0 || fsrsDifficulty <= 0.0))
        ) {
            fsrsStability = 0.0
            fsrsStabilityFast = 0.0
            fsrsDifficulty = 0.0
        }
        val fsrsLearningStep = obj.optInt("fsrsLearningStep", 0).coerceAtLeast(0)
        val fsrsScheduledDays = obj.optDouble("fsrsScheduledDays", 0.0)
            .takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val fsrsReps = obj.optInt("fsrsReps", 0).coerceIn(0, ReviewScheduler.MAX_REPETITIONS)
        val fsrsLastRating = obj.optInt("fsrsLastRating", 0).takeIf { it in 1..4 } ?: 0
        return ReviewCard(
            id = ReviewDeckStore.cardId(lang, word, deckId),
            lang = lang,
            word = word,
            reading = reading,
            gloss = gloss,
            context = context,
            source = source,
            createdAt = createdAt,
            updatedAt = updatedAt,
            dueAt = dueAt,
            intervalDays = intervalDays,
            ease = ease,
            repetitions = repetitions,
            lapses = lapses,
            state = state,
            lastReviewedAt = lastReviewedAt,
            lastGrade = ReviewGrade.parseOrNull(obj.optString("lastGrade", "")),
            suspended = suspended,
            suspendedFrom = suspendedFrom,
            deckId = deckId,
            cardKind = kind,
            clozeText = cloze,
            tags = tags,
            fsrsStability = fsrsStability,
            fsrsStabilityFast = fsrsStabilityFast,
            fsrsDifficulty = fsrsDifficulty,
            fsrsLearningStep = fsrsLearningStep,
            fsrsScheduledDays = fsrsScheduledDays,
            fsrsReps = fsrsReps,
            fsrsLastRating = fsrsLastRating,
        )
    }

    private fun parseTagsArray(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val raw = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val value = arr.optString(i, "")
            if (value.isNotEmpty()) raw += value
        }
        return ReviewDeckStore.normalizeTags(raw)
    }

    private fun trim(lang: String, protectedId: String? = null) {
        val map = cards[lang] ?: return
        while (map.size > cap) {
            val pool = map.values.filter { it.id != protectedId }
            val victim = pool.minWithOrNull(EVICT_ORDER) ?: map.values.minWithOrNull(EVICT_ORDER) ?: break
            map.remove(victim.id)
        }
        if (map.isEmpty()) cards.remove(lang)
    }

    private companion object {
        val DUE_ORDER: Comparator<ReviewCard> = compareBy<ReviewCard> { it.dueAt }
            .thenBy { it.word }
            .thenBy { it.id }

        val EVICT_ORDER: Comparator<ReviewCard> = compareBy<ReviewCard> { evictionRank(it) }
            .thenBy { it.updatedAt }
            .thenBy { it.word }
            .thenBy { it.id }

        fun evictionRank(c: ReviewCard): Int = when {
            c.suspended || c.state == ReviewState.SUSPENDED -> 4
            c.state == ReviewState.REVIEW -> 3
            c.state == ReviewState.RELEARNING -> 2
            c.state == ReviewState.LEARNING -> 1
            else -> 0
        }
    }
}
