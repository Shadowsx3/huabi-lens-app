package com.huabi.lens.ankiexport

import com.huabi.lens.review.ReviewCard
import com.huabi.lens.review.ReviewCardKind
import com.huabi.lens.review.ReviewDeckStore
import com.huabi.lens.review.ReviewState
import java.util.Locale

/** Which review-deck cards are offered: every card, or only those due now. */
enum class AnkiReviewFilter { ALL, DUE }

/**
 * User choices for one export. [reviewLang] is a normalized language key
 * from [AnkiExportCollection.reviewLanguages]; null means every language.
 */
data class AnkiExportSelection(
    val includeReview: Boolean = true,
    val includeWordLog: Boolean = true,
    val includeSuspended: Boolean = true,
    val preserveScheduling: Boolean = true,
    val reverseCards: Boolean = false,
    val reviewFilter: AnkiReviewFilter = AnkiReviewFilter.ALL,
    val reviewLang: String? = null,
    /**
     * Keep each review card in its own named app deck inside the package
     * (default deck cards still go to the requested deck name). When false,
     * every note is placed in the requested deck.
     */
    val keepDecks: Boolean = true,
)

/** Numbers and a sample note for the screen's live preview. */
data class AnkiExportPreview(
    val noteCount: Int = 0,
    val cardCount: Int = 0,
    /** Notes that carry a review-deck card. */
    val reviewNoteCount: Int = 0,
    /** Notes that came from the word log / saved words. */
    val wordLogNoteCount: Int = 0,
    /** Notes present in both sources and merged into one card. */
    val mergedCount: Int = 0,
    val mediaCount: Int = 0,
    val sample: AnkiExportNote? = null,
    /** Distinct decks that will receive at least one card. */
    val deckCount: Int = 0,
    /** Notes exported as real Anki cloze notes. */
    val clozeNoteCount: Int = 0,
) {
    val isEmpty: Boolean get() = noteCount == 0
}

/**
 * Pure mapping from gathered data plus user choices to export notes. The
 * same code path produces the preview and the request handed to
 * [AnkiExportWriter], so what the screen counts is what gets exported.
 *
 * Notes are keyed by (language, target deck, basic/cloze kind, normalized
 * word), so the same word can live in several exported decks, or as both a
 * basic and cloze note, without colliding. A word that is both in the default
 * review deck and in the word log still becomes one basic note (review deck
 * data wins where both have a value). Cloze cards export as real Anki cloze
 * notes; a cloze card without a valid `{{cN::...}}` deletion degrades to a
 * basic note using its six fields.
 */
object AnkiDeckExportPlanner {

    const val BASE_TAG = "huabi-lens"

    fun selectedReview(
        collection: AnkiExportCollection,
        selection: AnkiExportSelection,
    ): List<AnkiExportReviewEntry> {
        if (!selection.includeReview) return emptyList()
        val now = collection.loadedAtMs
        return collection.review.filter { entry ->
            val card = entry.card
            if (selection.reviewLang != null && entry.lang != selection.reviewLang) return@filter false
            val suspended = card.suspended || card.state == ReviewState.SUSPENDED
            if (!selection.includeSuspended && suspended) return@filter false
            if (selection.reviewFilter == AnkiReviewFilter.DUE && !card.isDueAt(now)) return@filter false
            true
        }
    }

    fun selectedLookup(
        collection: AnkiExportCollection,
        selection: AnkiExportSelection,
    ): List<AnkiExportLookupWord> = if (selection.includeWordLog) collection.lookup else emptyList()

    /** Review cards that would be exported (after language/filter/suspended rules). */
    fun reviewCount(collection: AnkiExportCollection, selection: AnkiExportSelection): Int =
        selectedReview(collection, selection).size

    /** Word log + saved words that would be offered. */
    fun wordLogCount(collection: AnkiExportCollection, selection: AnkiExportSelection): Int =
        selectedLookup(collection, selection).size

    fun buildNotes(
        collection: AnkiExportCollection,
        selection: AnkiExportSelection,
        languageLabel: (String) -> String = { it.uppercase(Locale.ROOT) },
        deckName: String = AnkiExportWriter.DEFAULT_DECK_NAME,
    ): List<AnkiExportNote> = buildDrafts(collection, selection, languageLabel, deckName).map { it.toNote() }

    fun preview(
        collection: AnkiExportCollection,
        selection: AnkiExportSelection,
        languageLabel: (String) -> String = { it.uppercase(Locale.ROOT) },
        deckName: String = AnkiExportWriter.DEFAULT_DECK_NAME,
    ): AnkiExportPreview {
        val drafts = buildDrafts(collection, selection, languageLabel, deckName)
        if (drafts.isEmpty()) return AnkiExportPreview()
        val notes = drafts.map { it.toNote() }
        return AnkiExportPreview(
            noteCount = notes.size,
            cardCount = AnkiExportWriter.plannedCardCount(notes, selection.reverseCards),
            reviewNoteCount = drafts.count { it.fromReview },
            wordLogNoteCount = drafts.count { it.fromLookup },
            mergedCount = drafts.count { it.fromReview && it.fromLookup },
            mediaCount = 0,
            sample = notes.first(),
            deckCount = AnkiExportWriter.plannedDeckCount(notes, deckName),
            clozeNoteCount = notes.count { AnkiExportWriter.isClozeNote(it) },
        )
    }

    /** Builds the request for [AnkiExportWriter]; [nowMs] stamps the package. */
    fun buildRequest(
        collection: AnkiExportCollection,
        selection: AnkiExportSelection,
        deckName: String,
        languageLabel: (String) -> String = { it.uppercase(Locale.ROOT) },
        nowMs: Long = System.currentTimeMillis(),
        media: List<AnkiExportMedia> = emptyList(),
    ): AnkiExportRequest = AnkiExportRequest(
        deckName = deckName,
        notes = buildNotes(collection, selection, languageLabel, deckName),
        media = media,
        reverseCards = selection.reverseCards,
        deckDescription = "",
        includeSuspended = selection.includeSuspended,
        preserveScheduling = selection.preserveScheduling,
        nowMs = nowMs,
    )

    /** Maps a review card's scheduler state to the exporter's schedule. */
    fun scheduleFrom(card: ReviewCard): AnkiExportSchedule {
        val suspended = card.suspended || card.state == ReviewState.SUSPENDED
        val baseState = if (card.state == ReviewState.SUSPENDED) card.suspendedFrom else card.state
        val state = when (baseState) {
            ReviewState.LEARNING -> AnkiExportCardState.LEARNING
            ReviewState.REVIEW -> AnkiExportCardState.REVIEW
            ReviewState.RELEARNING -> AnkiExportCardState.RELEARNING
            ReviewState.NEW, ReviewState.SUSPENDED, null -> AnkiExportCardState.NEW
        }
        return AnkiExportSchedule(
            state = state,
            dueAtMs = card.dueAt,
            intervalDays = card.intervalDays,
            ease = card.ease,
            repetitions = card.repetitions,
            lapses = card.lapses,
            suspended = suspended,
        )
    }

    // ── Internals ────────────────────────────────────────────────────────

    /**
     * Deterministic GUID seed for a note. Basic notes in the requested deck
     * keep the historical `lang + NUL + word` seed so existing Anki imports
     * update in place. Cloze notes and notes in named decks use a versioned
     * seed that includes kind + deck + language + word, so the same word in
     * another deck, another language, or as a cloze/basic note never collides.
     */
    internal fun guidSeedFor(lang: String, deckName: String?, word: String, kind: AnkiExportNoteKind): String {
        if (kind == AnkiExportNoteKind.BASIC && deckName == null) {
            return AnkiDeckExportData.keyOf(lang, word)
        }
        return buildString {
            append("\u0001v2\u0000")
            append(lang).append('\u0000')
            append(if (kind == AnkiExportNoteKind.CLOZE) "cloze" else "basic").append('\u0000')
            append(deckName ?: "").append('\u0000')
            append(AnkiDeckExportData.normalizeKey(word))
        }
    }

    private fun draftKey(lang: String, deckName: String?, word: String, cloze: Boolean): String =
        lang + "\u0000" + (deckName ?: "") + "\u0000" + (if (cloze) "cloze" else "basic") + "\u0000" +
            AnkiDeckExportData.normalizeKey(word)

    /**
     * Raw deck name for a review card. The built-in default deck (raw name
     * "Default", or no deck metadata) returns null so its cards follow the
     * requested deck name; a renamed default deck and custom decks keep their
     * real names. With "Keep decks" off every card returns null.
     */
    private fun reviewDeckName(
        collection: AnkiExportCollection,
        entry: AnkiExportReviewEntry,
        selection: AnkiExportSelection,
        requestedDeckName: String,
    ): String? {
        if (!selection.keepDecks) return null
        val card = entry.card
        val deckId = ReviewDeckStore.normalizeDeckId(card.deckId)
        val stored = collection.deckNameFor(entry.lang, deckId)?.trim()?.takeIf { it.isNotEmpty() }
        val resolved = if (deckId == ReviewDeckStore.DEFAULT_DECK_ID) {
            if (stored == null || stored.equals(ReviewDeckStore.DEFAULT_DECK_NAME, ignoreCase = true)) {
                null
            } else {
                stored
            }
        } else {
            stored
        } ?: return null
        // A deck whose sanitized name is the requested deck's name lands in
        // that same Anki deck, so use the request deck path (null) for it.
        val resolvedSanitized = AnkiExportFormat.sanitizeDeckName(resolved)
        val requestedSanitized = AnkiExportFormat.sanitizeDeckName(requestedDeckName)
        return if (resolvedSanitized.equals(requestedSanitized, ignoreCase = true)) null else resolved
    }

    private class NoteDraft(
        val key: String,
        val lang: String,
        var word: String,
        var reading: String,
        var meaning: String,
        var sentence: String,
        var sourceLabel: String,
        var schedule: AnkiExportSchedule?,
        var fromReview: Boolean,
        var fromLookup: Boolean,
        val kind: AnkiExportNoteKind,
        var clozeText: String,
        val deckName: String?,
    ) {
        var languageLabel: String = lang.uppercase(Locale.ROOT)
        val extraSources = LinkedHashSet<String>()
        val userTags = LinkedHashSet<String>()

        fun sourceDisplay(): String {
            val all = ArrayList<String>(1 + extraSources.size)
            if (sourceLabel.isNotBlank()) all += sourceLabel
            all += extraSources
            return all.distinct().joinToString(" + ")
        }

        fun toNote(): AnkiExportNote {
            val tags = LinkedHashSet<String>()
            tags += AnkiDeckExportPlanner.BASE_TAG
            tags += AnkiExportFormat.languageTag(lang)
            for (label in (listOf(sourceLabel) + extraSources)) {
                val token = AnkiDeckExportPlanner.sourceToken(label)
                if (token.isNotEmpty()) tags += AnkiExportFormat.sanitizeTag("source::$token")
            }
            if (kind == AnkiExportNoteKind.CLOZE) tags += "kind::cloze"
            for (raw in userTags) {
                val tag = AnkiExportFormat.sanitizeTag(raw)
                if (tag.isEmpty()) continue
                if (tags.none { it.equals(tag, ignoreCase = true) }) tags += tag
            }
            return AnkiExportNote(
                fields = listOf(word, reading, meaning, sentence, languageLabel, sourceDisplay()),
                tags = tags.toList(),
                guidSeed = AnkiDeckExportPlanner.guidSeedFor(lang, deckName, word, kind),
                schedule = schedule,
                kind = kind,
                clozeText = if (kind == AnkiExportNoteKind.CLOZE) clozeText else "",
                deckName = deckName,
            )
        }
    }

    internal fun sourceToken(label: String): String {
        val lowered = label.trim().lowercase(Locale.ROOT)
        val sb = StringBuilder(lowered.length)
        var lastDash = false
        for (ch in lowered) {
            if (ch.isLetterOrDigit()) {
                sb.append(ch)
                lastDash = false
            } else if (!lastDash && sb.isNotEmpty()) {
                sb.append('-')
                lastDash = true
            }
        }
        return sb.toString().trim('-').take(32)
    }

    /** Joins two meaning lists with "; " keeping first-seen senses (case-insensitive dedupe). */
    internal fun mergeMeanings(existing: String, incoming: String): String {
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        for (part in (existing.split(';') + incoming.split(';'))) {
            val clean = part.trim()
            if (clean.isEmpty()) continue
            if (seen.add(clean.lowercase(Locale.ROOT))) out += clean
        }
        return out.joinToString("; ")
    }

    private fun buildDrafts(
        collection: AnkiExportCollection,
        selection: AnkiExportSelection,
        languageLabel: (String) -> String,
        requestedDeckName: String,
    ): List<NoteDraft> {
        val drafts = LinkedHashMap<String, NoteDraft>()

        // Review deck first: it sets the order (due date, then word).
        for (entry in selectedReview(collection, selection)) {
            val card = entry.card
            val word = card.word.trim()
            if (word.isEmpty()) continue
            // A cloze card without any valid deletion degrades to a normal
            // basic note using its six fields.
            val cloze = card.cardKind == ReviewCardKind.CLOZE &&
                AnkiExportFormat.hasClozeDeletion(card.clozeText)
            val kind = if (cloze) AnkiExportNoteKind.CLOZE else AnkiExportNoteKind.BASIC
            val clozeText = if (cloze) card.clozeText.trim() else ""
            val deckName = reviewDeckName(collection, entry, selection, requestedDeckName)
            val key = draftKey(entry.lang, deckName, word, cloze)
            val source = card.source.trim().ifEmpty { "review" }
            val schedule = if (selection.preserveScheduling) scheduleFrom(card) else null
            val userTags = card.tags.map { AnkiExportFormat.sanitizeTag(it) }.filter { it.isNotEmpty() }
            val existing = drafts[key]
            if (existing == null) {
                val draft = NoteDraft(
                    key = key,
                    lang = entry.lang,
                    word = word,
                    reading = card.reading.trim(),
                    meaning = card.gloss.trim(),
                    sentence = card.context.trim(),
                    sourceLabel = source,
                    schedule = schedule,
                    fromReview = true,
                    fromLookup = false,
                    kind = kind,
                    clozeText = clozeText,
                    deckName = deckName,
                )
                draft.userTags += userTags
                drafts[key] = draft
            } else {
                if (existing.reading.isEmpty()) existing.reading = card.reading.trim()
                if (existing.meaning.isEmpty()) existing.meaning = card.gloss.trim()
                if (existing.sentence.isEmpty()) existing.sentence = card.context.trim()
                if (existing.clozeText.isEmpty() && clozeText.isNotEmpty()) existing.clozeText = clozeText
                existing.userTags += userTags
                existing.extraSources += source
                if (existing.schedule == null) existing.schedule = schedule
            }
        }

        // Word log + saved words: merge into a default-deck basic review note
        // or stand alone in the requested deck.
        for (item in selectedLookup(collection, selection)) {
            val word = item.word.trim()
            if (word.isEmpty()) continue
            val key = draftKey(item.lang, null, word, cloze = false)
            val meaning = item.meanings.joinToString("; ")
            val label = when (item.origin) {
                AnkiExportWordOrigin.WORD_LOG -> "word log"
                AnkiExportWordOrigin.SAVED_WORD -> "saved word"
            }
            val existing = drafts[key]
            if (existing != null) {
                if (existing.reading.isEmpty()) existing.reading = item.reading.trim()
                if (existing.meaning.isEmpty()) {
                    existing.meaning = meaning
                } else if (!existing.fromReview && meaning.isNotEmpty()) {
                    existing.meaning = mergeMeanings(existing.meaning, meaning)
                }
                if (existing.sentence.isEmpty()) existing.sentence = item.sentence.trim()
                existing.extraSources += label
                existing.fromLookup = true
            } else {
                drafts[key] = NoteDraft(
                    key = key,
                    lang = item.lang,
                    word = word,
                    reading = item.reading.trim(),
                    meaning = meaning,
                    sentence = item.sentence.trim(),
                    sourceLabel = label,
                    schedule = null,
                    fromReview = false,
                    fromLookup = true,
                    kind = AnkiExportNoteKind.BASIC,
                    clozeText = "",
                    deckName = null,
                )
            }
        }

        // Language display name is resolved last so merged notes use the
        // final language key once.
        for (draft in drafts.values) {
            draft.languageLabel = languageLabel(draft.lang)
        }
        return drafts.values.toList()
    }
}
