package com.huabi.lens.ankiexport

import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

/**
 * Writes an Anki deck package (`.apkg`) from a plain [AnkiExportRequest].
 *
 * Package layout (legacy-compatible, imported by Anki 2.1.x and AnkiDroid):
 *  - `collection.anki2`: SQLite database, schema version 11, with `col`,
 *    `notes`, `cards`, `revlog` (empty) and `graves` (empty);
 *  - `media`: JSON object mapping `"0"`, `"1"`, ... to media file names;
 *  - `0`, `1`, ...: the raw media files referenced by the manifest.
 *
 * The call is self-contained: temporary files live under [write]'s `workDir`
 * and are always removed, and a failed export never leaves a partial output.
 * Writing is streaming (the database is zipped from disk), so package size is
 * not limited by heap size beyond the media bytes handed in.
 */
object AnkiExportWriter {

    const val DEFAULT_DECK_NAME: String = AnkiExportFormat.DEFAULT_DECK_NAME
    const val COLLECTION_ENTRY = "collection.anki2"
    const val MEDIA_MANIFEST_ENTRY = "media"
    const val APKG_EXTENSION = AnkiExportFormat.APKG_EXTENSION
    const val MIME_TYPE = "application/octet-stream"

    private const val NOTE_USN = -1
    private const val CARD_USN = -1
    private const val MAX_NOTES = 200_000
    private const val SECONDS_PER_DAY = 86_400L
    private const val MAX_DAY_OFFSET = 1_000_000_000
    private const val MAX_INTERVAL_DAYS = 36_500
    private const val MIN_FACTOR = 1300
    private const val MAX_FACTOR = 9999

    /** Note type name used when the request does not name one. */
    fun defaultModelName(reverseCards: Boolean): String =
        if (reverseCards) AnkiExportFormat.REVERSE_MODEL_NAME else AnkiExportFormat.DEFAULT_MODEL_NAME

    /** True when a note yields a reversed card (its Meaning field is not blank). */
    fun hasReverseContent(fields: List<String>): Boolean =
        AnkiExportFields.field(fields, AnkiExportFields.MEANING).isNotBlank()

    /** True when [note] exports as a real Anki cloze note (kind CLOZE with at least one valid c1..c500 deletion). */
    fun isClozeNote(note: AnkiExportNote): Boolean =
        note.kind == AnkiExportNoteKind.CLOZE &&
            AnkiExportFormat.hasClozeDeletion(note.clozeText)

    /**
     * Card total a request will produce. Basic notes yield one card, plus the
     * reversed card for every note with a meaning when
     * [AnkiExportRequest.reverseCards] is set. Cloze notes yield one card per
     * distinct cloze number (c1..c500); reversed cards never apply to them.
     * Notes with all fields blank produce nothing (unless they are a valid
     * cloze note, whose Text field comes from [AnkiExportNote.clozeText]).
     */
    fun plannedCardCount(notes: List<AnkiExportNote>, reverseCards: Boolean): Int {
        var count = 0
        for (note in notes) {
            if (isClozeNote(note)) {
                count += AnkiExportFormat.clozeNumbers(note.clozeText).size
                continue
            }
            if (note.fields.none { it.isNotBlank() }) continue
            count += 1
            if (reverseCards && hasReverseContent(note.fields)) count += 1
        }
        return count
    }

    /**
     * How many distinct decks will actually receive cards: the requested deck
     * plus every distinct (sanitized, de-duplicated) note deck name, counting
     * only decks used by at least one exportable note. Mirrors the writer's
     * deck planner so the screen's preview matches the package.
     */
    fun plannedDeckCount(notes: List<AnkiExportNote>, deckName: String): Int {
        if (notes.isEmpty()) return 0
        val plan = planDecks(deckName, "", notes.map { it.deckName }, 0L)
        val used = HashSet<Long>()
        for (note in notes) {
            val cloze = isClozeNote(note)
            if (!cloze && note.fields.none { it.isNotBlank() }) continue
            used += plan.idForNoteDeck(note.deckName)
        }
        return used.size
    }

    /**
     * Builds the package and writes it to [outputFile] (overwriting an
     * existing file only after the new package is complete).
     *
     * @throws AnkiExportException with [AnkiExportErrorKind.EMPTY] when there
     *   is nothing to export, or [AnkiExportErrorKind.WRITE_FAILED] for I/O
     *   problems.
     */
    fun write(
        request: AnkiExportRequest,
        outputFile: File,
        workDir: File = defaultWorkDir(outputFile),
    ): AnkiExportResult {
        val parent = outputFile.absoluteFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
            throw AnkiExportException(
                AnkiExportErrorKind.WRITE_FAILED,
                "Cannot create the output folder",
            )
        }
        val tempPackage = File(workDir, "package-${UUID.randomUUID()}.$APKG_EXTENSION")
        try {
            val summary = buildPackage(request, tempPackage, workDir)
            val finalSize = movePackage(tempPackage, outputFile)
            return AnkiExportResult.of(outputFile, summary.copy(sizeBytes = finalSize))
        } catch (e: AnkiExportException) {
            throw e
        } catch (e: Exception) {
            throw AnkiExportException(
                AnkiExportErrorKind.WRITE_FAILED,
                e.message ?: "Could not write the package",
                e,
            )
        } finally {
            tempPackage.delete()
        }
    }

    /**
     * Builds the package and streams it into [out]. The stream is flushed but
     * not closed. Returns the package summary (sizeBytes is the package size).
     */
    fun writeToStream(
        request: AnkiExportRequest,
        out: OutputStream,
        workDir: File,
    ): AnkiExportSummary {
        val tempPackage = File(workDir, "package-${UUID.randomUUID()}.$APKG_EXTENSION")
        try {
            val summary = buildPackage(request, tempPackage, workDir)
            FileInputStream(tempPackage).use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                }
            }
            out.flush()
            return summary.copy(sizeBytes = tempPackage.length())
        } catch (e: AnkiExportException) {
            throw e
        } catch (e: Exception) {
            throw AnkiExportException(
                AnkiExportErrorKind.WRITE_FAILED,
                e.message ?: "Could not write the package",
                e,
            )
        } finally {
            tempPackage.delete()
        }
    }

    // ── Package building ─────────────────────────────────────────────────

    private data class NormalizedNote(
        val fields: List<String>,
        val tags: List<String>,
        val guidSeed: String?,
        val schedule: AnkiExportSchedule?,
        val kind: AnkiExportNoteKind,
        val clozeText: String,
        val deckName: String?,
        val suspended: Boolean = false,
    )

    private data class NormalizedNotes(
        val notes: List<NormalizedNote>,
        val skipped: Int,
    )

    private data class CardValues(
        val type: Int,
        val queue: Int,
        val due: Int,
        val ivl: Int,
        val factor: Int,
        val reps: Int,
        val lapses: Int,
    )

    private fun buildPackage(
        request: AnkiExportRequest,
        packageFile: File,
        workDir: File,
    ): AnkiExportSummary {
        if (!workDir.exists() && !workDir.mkdirs() && !workDir.isDirectory) {
            throw AnkiExportException(AnkiExportErrorKind.WRITE_FAILED, "Cannot create the work folder")
        }

        val normalized = normalizeNotes(request)
        if (normalized.notes.isEmpty()) {
            throw AnkiExportException(
                AnkiExportErrorKind.EMPTY,
                if (normalized.skipped > 0) "No exportable notes remain" else "No notes to export",
            )
        }
        if (normalized.notes.size > MAX_NOTES) {
            throw AnkiExportException(
                AnkiExportErrorKind.INVALID_REQUEST,
                "Too many notes for one deck (${normalized.notes.size} > $MAX_NOTES)",
            )
        }

        val nowMs = request.nowMs.coerceAtLeast(0L)
        val nowSec = nowMs / 1000L
        val deckPlan = planDecks(request.deckName, request.deckDescription, normalized.notes.map { it.deckName }, nowSec)
        val deckName = deckPlan.requestedName
        val deckId = deckPlan.requestedId
        val modelName = AnkiExportFormat.sanitizeModelName(
            request.modelName ?: defaultModelName(request.reverseCards),
        )
        val clozeModelName = AnkiExportFormat.sanitizeModelName(AnkiExportFormat.CLOZE_MODEL_NAME)
        val modelId = AnkiExportFormat.stableId(
            "model",
            modelName + "\u0000" + if (request.reverseCards) "reverse" else "single",
        )
        val clozeModelId = AnkiExportFormat.stableId(
            "model",
            clozeModelName + "\u0000cloze",
        )

        val mediaPlan = planMedia(request.media)

        val zone = ZoneId.systemDefault()
        val crtSec = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            .atStartOfDay(zone).toEpochSecond()
        val idBase = maxOf(nowMs, 1_600_000_000_000L)
        val noteIdBase = idBase
        val cardIdBase = idBase + 5_000_000L

        val preparedNotes = ArrayList<PreparedNote>(normalized.notes.size)
        val preparedCards = ArrayList<PreparedCard>(normalized.notes.size * 2)
        val usedGuids = HashSet<String>(normalized.notes.size * 2)
        var nextNewPosition = 1
        var cardIndex = 0
        var basicNoteCount = 0
        var clozeNoteCount = 0

        for ((index, note) in normalized.notes.withIndex()) {
            val fields = padFields(note.fields)
            val isCloze = note.kind == AnkiExportNoteKind.CLOZE &&
                AnkiExportFormat.hasClozeDeletion(note.clozeText)
            val did = deckPlan.idForNoteDeck(note.deckName)
            val noteDeckName = deckPlan.nameForId(did)

            val fldsText: String
            val sortText: String
            val checksum: Long
            if (isCloze) {
                val clozeHtml = AnkiExportFormat.renderClozeField(note.clozeText)
                val backExtra = renderClozeBackExtra(fields, note.clozeText, mediaPlan.namesByOriginal)
                fldsText = listOf(clozeHtml, backExtra).joinToString("\u001f")
                sortText = AnkiExportFormat.plainText(AnkiExportFormat.clozeStrippedText(note.clozeText))
                checksum = AnkiExportFormat.fieldChecksum(sortText)
            } else {
                val htmlFields = fields.map { AnkiExportFormat.renderField(it, mediaPlan.namesByOriginal) }
                val sortRaw = fields.firstOrNull { it.isNotBlank() }.orEmpty()
                sortText = AnkiExportFormat.plainText(sortRaw)
                checksum = AnkiExportFormat.fieldChecksum(sortText)
                fldsText = htmlFields.joinToString("\u001f")
            }

            val noteId = noteIdBase + index
            val seed = note.guidSeed?.takeIf { it.isNotBlank() } ?: buildString {
                append(if (isCloze) "cloze" else "basic").append('\u0000')
                append(noteDeckName).append('\u0000')
                if (isCloze) append(note.clozeText) else append(fields.joinToString("\u0001"))
            }
            var attempt = 0
            var guid = AnkiExportFormat.guidFor(seed, attempt)
            while (!usedGuids.add(guid)) {
                attempt++
                guid = AnkiExportFormat.guidFor(seed, attempt)
            }

            preparedNotes += PreparedNote(
                id = noteId,
                guid = guid,
                mid = if (isCloze) clozeModelId else modelId,
                modSec = nowSec,
                usn = NOTE_USN,
                tags = AnkiExportFormat.tagsColumn(note.tags),
                flds = fldsText,
                sfld = sortText,
                csum = checksum,
            )

            val cardOrds = ArrayList<Int>(2)
            if (isCloze) {
                cardOrds += AnkiExportFormat.clozeCardOrds(note.clozeText)
                clozeNoteCount++
            } else {
                cardOrds += 0
                if (request.reverseCards && hasReverseContent(fields)) cardOrds += 1
                basicNoteCount++
            }

            for (ord in cardOrds) {
                val values = cardValues(note.schedule, note.suspended, crtSec) { nextNewPosition++ }
                preparedCards += PreparedCard(
                    id = cardIdBase + cardIndex,
                    nid = noteId,
                    did = did,
                    ord = ord,
                    modSec = nowSec,
                    usn = CARD_USN,
                    type = values.type,
                    queue = values.queue,
                    due = values.due,
                    ivl = values.ivl,
                    factor = values.factor,
                    reps = values.reps,
                    lapses = values.lapses,
                )
                cardIndex++
            }
        }

        // A basic-only export keeps its single model (and summary model name).
        // A cloze-only export ships just the cloze model; mixed exports ship
        // both, with the basic model selected in col.conf.
        val hasBasic = basicNoteCount > 0 || clozeNoteCount == 0
        val hasCloze = clozeNoteCount > 0
        val models = JSONObject()
        if (hasBasic) {
            models.put(
                modelId.toString(),
                AnkiExportModel.modelJson(modelId, modelName, request.reverseCards, nowSec),
            )
        }
        if (hasCloze) {
            models.put(clozeModelId.toString(), AnkiExportModel.clozeModelJson(clozeModelId, clozeModelName, nowSec))
        }
        val currentModelId = if (hasBasic) modelId else clozeModelId
        val summaryModelName = if (hasBasic) modelName else clozeModelName

        val decks = JSONObject()
        for (row in deckPlan.rows) {
            decks.put(
                row.id.toString(),
                AnkiExportModel.deckJson(row.id, row.name, row.modSec, row.description),
            )
        }

        val meta = CollectionMeta(
            crtSec = crtSec,
            modMs = nowMs,
            scmMs = nowMs,
            confJson = AnkiExportModel.confJson(deckId, currentModelId, nextNewPosition).toString(),
            modelsJson = models.toString(),
            decksJson = decks.toString(),
            dconfJson = AnkiExportModel.deckConfigsJson().toString(),
        )

        val dbFile = File(workDir, "collection-${UUID.randomUUID()}.anki2")
        try {
            AnkiCollectionDb.write(dbFile, meta, preparedNotes, preparedCards)
            writeZip(packageFile, dbFile, mediaPlan)
        } finally {
            dbFile.delete()
            for (suffix in listOf("-journal", "-wal", "-shm")) {
                File(dbFile.path + suffix).delete()
            }
        }

        return AnkiExportSummary(
            sizeBytes = packageFile.length(),
            deckName = deckName,
            modelName = summaryModelName,
            noteCount = preparedNotes.size,
            cardCount = preparedCards.size,
            mediaCount = mediaPlan.files.size,
            skippedNotes = normalized.skipped,
            deckCount = preparedCards.map { it.did }.distinct().size,
        )
    }

    private fun normalizeNotes(request: AnkiExportRequest): NormalizedNotes {
        val notes = ArrayList<NormalizedNote>(request.notes.size)
        var skipped = 0
        for (note in request.notes) {
            val fields = padFields(note.fields.map { it.trim() })
            val rawCloze = note.clozeText.replace("\r\n", "\n").replace('\r', '\n').trim()
            val cloze = note.kind == AnkiExportNoteKind.CLOZE &&
                AnkiExportFormat.hasClozeDeletion(rawCloze)
            // A cloze note whose text has no valid deletion degrades safely to
            // a normal basic note built from its six fields.
            if (!cloze && fields.all { it.isEmpty() }) {
                skipped++
                continue
            }
            val suspended = note.schedule?.suspended == true
            if (suspended && !request.includeSuspended) {
                skipped++
                continue
            }
            val schedule = if (request.preserveScheduling) note.schedule else null
            notes += NormalizedNote(
                fields = fields,
                tags = note.tags,
                guidSeed = note.guidSeed,
                schedule = schedule,
                kind = if (cloze) AnkiExportNoteKind.CLOZE else AnkiExportNoteKind.BASIC,
                clozeText = if (cloze) rawCloze else "",
                deckName = note.deckName?.trim()?.takeIf { it.isNotEmpty() },
                suspended = suspended,
            )
        }
        return NormalizedNotes(notes, skipped)
    }

    /**
     * Builds the cloze note's `Back Extra` HTML from the basic fields: reading,
     * meaning, a context/note sentence that is not already the cloze sentence
     * itself, and the source label. Everything is HTML-escaped by
     * [AnkiExportFormat.renderField].
     */
    private fun renderClozeBackExtra(
        fields: List<String>,
        clozeText: String,
        mediaNames: Map<String, String>,
    ): String {
        val reading = fields[AnkiExportFields.READING].trim()
        val meaning = fields[AnkiExportFields.MEANING].trim()
        val extra = fields[AnkiExportFields.SENTENCE].trim()
        val source = fields[AnkiExportFields.SOURCE].trim()
        val parts = ArrayList<String>(4)
        if (reading.isNotEmpty()) {
            parts += "<div class=\"hl-reading\">" +
                AnkiExportFormat.renderField(reading, mediaNames) + "</div>"
        }
        if (meaning.isNotEmpty()) {
            parts += "<div class=\"hl-meaning\">" +
                AnkiExportFormat.renderField(meaning, mediaNames) + "</div>"
        }
        if (extra.isNotEmpty()) {
            val extraPlain = AnkiExportFormat.plainText(extra)
            val clozePlain = AnkiExportFormat.plainText(AnkiExportFormat.clozeStrippedText(clozeText))
            if (extraPlain.isNotEmpty() && extraPlain != clozePlain) {
                parts += "<div class=\"hl-sentence\">" +
                    AnkiExportFormat.renderField(extra, mediaNames) + "</div>"
            }
        }
        if (source.isNotEmpty()) {
            parts += "<div class=\"hl-source\">" +
                AnkiExportFormat.renderField(source, mediaNames) + "</div>"
        }
        return parts.joinToString("\n")
    }

    private fun padFields(fields: List<String>): List<String> {
        val count = AnkiExportFields.COUNT
        if (fields.size == count) return fields
        return when {
            fields.size > count -> fields.subList(0, count)
            else -> List(count) { index -> if (index < fields.size) fields[index] else "" }
        }
    }

    private fun cardValues(
        schedule: AnkiExportSchedule?,
        suspendedCard: Boolean,
        crtSec: Long,
        nextPosition: () -> Int,
    ): CardValues {
        val state = schedule?.state ?: AnkiExportCardState.NEW
        val suspended = suspendedCard || schedule?.suspended == true
        val reps = (schedule?.repetitions ?: 0).coerceIn(0, 1_000_000)
        val lapses = (schedule?.lapses ?: 0).coerceIn(0, 1_000_000)
        val ease = schedule?.ease?.takeIf { it.isFinite() } ?: 2.5f
        val factor = (ease * 1000f).roundToInt().coerceIn(MIN_FACTOR, MAX_FACTOR)
        return when (state) {
            AnkiExportCardState.NEW -> CardValues(
                type = 0,
                queue = if (suspended) -1 else 0,
                due = nextPosition(),
                ivl = 0,
                factor = 0,
                reps = reps,
                lapses = lapses,
            )
            AnkiExportCardState.LEARNING, AnkiExportCardState.RELEARNING -> CardValues(
                type = if (state == AnkiExportCardState.LEARNING) 1 else 3,
                queue = if (suspended) -1 else 1,
                due = (schedule?.dueAtMs ?: 0L).coerceAtLeast(0L).div(1000L)
                    .coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                ivl = 0,
                factor = factor,
                reps = reps,
                lapses = lapses,
            )
            AnkiExportCardState.REVIEW -> {
                val dueSec = (schedule?.dueAtMs ?: 0L).coerceAtLeast(0L) / 1000L
                val dayOffset = Math.floorDiv(dueSec - crtSec, SECONDS_PER_DAY)
                    .coerceIn(-MAX_DAY_OFFSET.toLong(), MAX_DAY_OFFSET.toLong()).toInt()
                val rawInterval = schedule?.intervalDays?.takeIf { it.isFinite() } ?: 1f
                val interval = rawInterval.roundToInt().coerceIn(1, MAX_INTERVAL_DAYS)
                CardValues(
                    type = 2,
                    queue = if (suspended) -1 else 2,
                    due = dayOffset,
                    ivl = interval,
                    factor = factor,
                    reps = reps,
                    lapses = lapses,
                )
            }
        }
    }

    private fun writeZip(packageFile: File, dbFile: File, mediaPlan: MediaPlan) {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(packageFile))).use { zip ->
            zip.putNextEntry(ZipEntry(COLLECTION_ENTRY))
            FileInputStream(dbFile).use { input -> input.copyTo(zip, DEFAULT_BUFFER_SIZE) }
            zip.closeEntry()

            val manifest = JSONObject()
            for ((index, media) in mediaPlan.files.withIndex()) {
                manifest.put(index.toString(), media.name)
            }
            zip.putNextEntry(ZipEntry(MEDIA_MANIFEST_ENTRY))
            zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            for ((index, media) in mediaPlan.files.withIndex()) {
                zip.putNextEntry(ZipEntry(index.toString()))
                zip.write(media.bytes)
                zip.closeEntry()
            }
        }
    }

    private fun movePackage(temp: File, outputFile: File): Long {
        if (outputFile.exists() && !outputFile.delete() && outputFile.exists()) {
            throw AnkiExportException(AnkiExportErrorKind.WRITE_FAILED, "Cannot replace the existing file")
        }
        if (temp.renameTo(outputFile)) return outputFile.length()
        temp.copyTo(outputFile, overwrite = true)
        if (!temp.delete()) temp.deleteOnExit()
        return outputFile.length()
    }

    private fun defaultWorkDir(outputFile: File): File {
        val parent = outputFile.absoluteFile.parentFile
        return if (parent != null && parent.isDirectory) parent else File(System.getProperty("java.io.tmpdir") ?: ".")
    }
}
