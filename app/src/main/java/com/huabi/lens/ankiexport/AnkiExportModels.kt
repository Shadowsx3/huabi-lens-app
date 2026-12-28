package com.huabi.lens.ankiexport

import java.io.File

/**
 * Public input/output model for the `.apkg` deck exporter.
 *
 * The exporter writes a legacy-compatible Anki package: a zip holding a
 * schema-11 `collection.anki2` SQLite database, a JSON `media` manifest and
 * one numbered zip entry per media file. That layout is imported by Anki
 * 2.1.x (which upgrades the schema on import) and by AnkiDroid, with no
 * add-ons and no network access.
 */

/** One media file to bundle in the package (audio, image, ...). */
class AnkiExportMedia(
    /** Original file name as referenced by the note fields, e.g. `cat.jpg`. */
    val fileName: String,
    /** Raw file bytes. Kept in memory only for the duration of the export. */
    val bytes: ByteArray,
) {
    val sizeBytes: Long get() = bytes.size.toLong()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AnkiExportMedia) return false
        return fileName == other.fileName && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int = 31 * fileName.hashCode() + bytes.contentHashCode()

    override fun toString(): String = "AnkiExportMedia(fileName=$fileName, size=${bytes.size})"
}

/** State of a card whose schedule came from the app's review deck. */
enum class AnkiExportCardState { NEW, LEARNING, REVIEW, RELEARNING }

/**
 * Which Anki note type a note uses.
 *
 * - [BASIC]: the app's normal six-field model (`Word`, `Reading`, `Meaning`,
 *   `Sentence`, `Language`, `Source`), with an optional reversed card.
 * - [CLOZE]: a real Anki cloze note type (model `type = 1`, fields `Text` and
 *   `Back Extra`, template `{{cloze:Text}}`). One card is emitted per distinct
 *   cloze number in [AnkiExportNote.clozeText]. A cloze note whose text has no
 *   valid deletion degrades back to [BASIC].
 */
enum class AnkiExportNoteKind { BASIC, CLOZE }

/**
 * Optional schedule carried by a note (from a review-deck card).
 *
 * The writer maps this onto Anki's schema-11 card columns:
 *  - NEW: type 0, queue 0 (or -1 when suspended), due = new-card position;
 *  - LEARNING / RELEARNING: type 1 / 3, queue 1 (or -1), due = due time in
 *    epoch seconds, factor = ease in permille;
 *  - REVIEW: type 2, queue 2 (or -1), due = day offset from collection
 *    creation, ivl = rounded interval in days, factor = ease in permille.
 * Suspended cards keep their computed type and fields with queue -1.
 */
data class AnkiExportSchedule(
    val state: AnkiExportCardState = AnkiExportCardState.NEW,
    /** Epoch milliseconds at which the card is next due. */
    val dueAtMs: Long = 0L,
    /** Review interval in days (used for REVIEW cards). */
    val intervalDays: Float = 0f,
    /** Ease factor, 2.5 = 2500 permille (clamped to Anki's 1300..9999). */
    val ease: Float = 2.5f,
    val repetitions: Int = 0,
    val lapses: Int = 0,
    val suspended: Boolean = false,
)

/**
 * One note to export.
 *
 * [fields] are plain text in model field order:
 * `Word`, `Reading`, `Meaning`, `Sentence`, `Language`, `Source`.
 * Missing trailing fields are exported blank; extra fields are ignored.
 * The writer HTML-escapes every field, turns line breaks into `<br>`, and
 * expands two small media markers before escaping:
 *  - `{{img:name.png}}` becomes `<img src="name.png">`;
 *  - `{{sound:name.mp3}}` becomes `[sound:name.mp3]`;
 *  - a literal `[sound:name.mp3]` stays as it is and resolves against the
 *    request's media list.
 * Media names inside markers are matched against [AnkiExportMedia.fileName]
 * and replaced by the sanitized, de-duplicated final name.
 */
data class AnkiExportNote(
    val fields: List<String>,
    val tags: List<String> = emptyList(),
    /** Stable identity used to derive the note GUID (re-exporting the same
     *  word in the same language updates the existing note in Anki). When
     *  null the GUID is derived from the deck name and the fields. */
    val guidSeed: String? = null,
    /** Optional schedule; ignored when the request disables scheduling. */
    val schedule: AnkiExportSchedule? = null,
    /** Basic six-field note or real Anki cloze note. */
    val kind: AnkiExportNoteKind = AnkiExportNoteKind.BASIC,
    /**
     * Plain-text cloze sentence using Anki syntax (`{{cN::answer}}` or
     * `{{cN::answer::hint}}`) for [AnkiExportNoteKind.CLOZE] notes. Surrounding
     * text is HTML-escaped by the writer while the cloze markup is preserved.
     */
    val clozeText: String = "",
    /**
     * Target deck name for this note, or null to use
     * [AnkiExportRequest.deckName]. Blank values also fall back to the request
     * deck. Names are sanitized and de-duplicated by the writer.
     */
    val deckName: String? = null,
)

/** Everything one export needs. */
data class AnkiExportRequest(
    /** Requested deck name. Sanitized; blank falls back to `Huabi Lens`. */
    val deckName: String = AnkiExportWriter.DEFAULT_DECK_NAME,
    val notes: List<AnkiExportNote>,
    val media: List<AnkiExportMedia> = emptyList(),
    /** Also create a reversed card (Meaning -> Word) for notes with a meaning. */
    val reverseCards: Boolean = false,
    /** Note type name; null derives it from [reverseCards]. */
    val modelName: String? = null,
    val deckDescription: String = "",
    /** Skip notes whose schedule is suspended. */
    val includeSuspended: Boolean = true,
    /** Keep review schedules on cards. False imports every card as new. */
    val preserveScheduling: Boolean = true,
    /** Clock used for database ids, collection creation day and timestamps. */
    val nowMs: Long = System.currentTimeMillis(),
)

/** What a package contains, without referring to a file location. */
data class AnkiExportSummary(
    val sizeBytes: Long,
    val deckName: String,
    val modelName: String,
    val noteCount: Int,
    val cardCount: Int,
    val mediaCount: Int,
    /** Notes dropped before export: blank notes, or suspended notes filtered out. */
    val skippedNotes: Int,
    /** Distinct decks that actually receive at least one card. */
    val deckCount: Int = 0,
)

/** Outcome of a successful export to a file. */
data class AnkiExportResult(
    val file: File,
    val sizeBytes: Long,
    val deckName: String,
    val modelName: String,
    val noteCount: Int,
    val cardCount: Int,
    val mediaCount: Int,
    /** Notes dropped before export: blank notes, or suspended notes filtered out. */
    val skippedNotes: Int,
    /** Distinct decks that actually receive at least one card. */
    val deckCount: Int = 0,
) {
    companion object {
        fun of(file: File, summary: AnkiExportSummary): AnkiExportResult = AnkiExportResult(
            file = file,
            sizeBytes = summary.sizeBytes,
            deckName = summary.deckName,
            modelName = summary.modelName,
            noteCount = summary.noteCount,
            cardCount = summary.cardCount,
            mediaCount = summary.mediaCount,
            skippedNotes = summary.skippedNotes,
            deckCount = summary.deckCount,
        )
    }
}

/** Failure kinds so the UI can show an actionable message. */
enum class AnkiExportErrorKind { EMPTY, INVALID_REQUEST, WRITE_FAILED }

/** Thrown for any export failure; the message is safe to show after a prefix. */
class AnkiExportException(
    val kind: AnkiExportErrorKind,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Card fields of the exported note type, in order. */
object AnkiExportFields {
    const val WORD = 0
    const val READING = 1
    const val MEANING = 2
    const val SENTENCE = 3
    const val LANGUAGE = 4
    const val SOURCE = 5

    val NAMES: List<String> = listOf("Word", "Reading", "Meaning", "Sentence", "Language", "Source")

    const val COUNT: Int = 6

    /** Plain text of a note when it has fewer fields than the model. */
    fun field(fields: List<String>, index: Int): String =
        if (index in fields.indices) fields[index] else ""
}

/**
 * Card fields of the Anki cloze note type, in order. The legacy model
 * (`type = 1`) carries `Text` (cloze markup) and `Back Extra`.
 */
object AnkiExportClozeFields {
    const val TEXT = 0
    const val BACK_EXTRA = 1

    val NAMES: List<String> = listOf("Text", "Back Extra")

    const val COUNT: Int = 2

    fun field(fields: List<String>, index: Int): String =
        if (index in fields.indices) fields[index] else ""
}
