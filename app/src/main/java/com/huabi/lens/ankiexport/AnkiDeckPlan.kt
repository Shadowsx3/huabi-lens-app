package com.huabi.lens.ankiexport

import java.util.Locale

/** One deck row that will be written to the schema-11 `col.decks` JSON. */
internal data class PlannedDeckRow(
    val id: Long,
    val name: String,
    val modSec: Long,
    val description: String,
)

/**
 * Decks of one export. Always contains Anki's built-in `Default` deck (id 1),
 * the requested deck, and one row per distinct note deck name (first-seen
 * order). Names are sanitized; distinct app decks whose sanitized names
 * collide get a stable ` (2)`, ` (3)`, ... suffix on their last hierarchy
 * component so `::` sub-deck paths stay intact.
 */
internal class AnkiDeckPlan(
    val requestedName: String,
    val requestedId: Long,
    val rows: List<PlannedDeckRow>,
    private val idsByRawDeckName: Map<String, Long>,
) {
    /** Deck id for a note's raw deck name; null/blank/unknown falls back to the requested deck. */
    fun idForNoteDeck(rawDeckName: String?): Long {
        val key = rawDeckName?.trim().orEmpty()
        if (key.isEmpty()) return requestedId
        return idsByRawDeckName[key] ?: requestedId
    }

    fun nameForId(id: Long): String =
        rows.firstOrNull { it.id == id }?.name ?: requestedName
}

internal fun planDecks(
    requestDeckName: String,
    requestDescription: String,
    noteDeckNames: List<String?>,
    nowSec: Long,
): AnkiDeckPlan {
    val requestedName = AnkiExportFormat.sanitizeDeckName(requestDeckName)
    val description = requestDescription.trim()
    val rows = LinkedHashMap<Long, PlannedDeckRow>()
    val usedIds = HashSet<Long>()
    val usedNames = HashSet<String>()

    val requestedIsDefault = requestedName == "Default"
    val defaultRow = PlannedDeckRow(
        id = AnkiExportModel.DEFAULT_DECK_ID,
        name = "Default",
        modSec = if (requestedIsDefault) nowSec else 0L,
        description = if (requestedIsDefault) description else "",
    )
    rows[defaultRow.id] = defaultRow
    usedIds += defaultRow.id
    usedNames += "default"

    val requestedId: Long
    if (requestedIsDefault) {
        requestedId = AnkiExportModel.DEFAULT_DECK_ID
    } else {
        requestedId = allocateDeckId(requestedName, usedIds)
        rows[requestedId] = PlannedDeckRow(requestedId, requestedName, nowSec, description)
        usedNames += requestedName.lowercase(Locale.ROOT)
    }

    val requestedLower = requestedName.lowercase(Locale.ROOT)
    val idsByRaw = LinkedHashMap<String, Long>()
    for (raw in noteDeckNames) {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || idsByRaw.containsKey(trimmed)) continue
        val base = AnkiExportFormat.sanitizeDeckName(trimmed)
        val lower = base.lowercase(Locale.ROOT)
        val resolved: Long = when {
            base == "Default" -> AnkiExportModel.DEFAULT_DECK_ID
            lower == requestedLower -> requestedId
            lower !in usedNames -> {
                val id = allocateDeckId(base, usedIds)
                rows[id] = PlannedDeckRow(id, base, nowSec, "")
                usedNames += lower
                id
            }
            else -> {
                var candidate = base
                var suffix = 2
                while (candidate.lowercase(Locale.ROOT) in usedNames) {
                    candidate = AnkiExportFormat.numberedDeckName(base, suffix)
                    suffix++
                }
                val id = allocateDeckId(candidate, usedIds)
                rows[id] = PlannedDeckRow(id, candidate, nowSec, "")
                usedNames += candidate.lowercase(Locale.ROOT)
                id
            }
        }
        idsByRaw[trimmed] = resolved
    }
    return AnkiDeckPlan(requestedName, requestedId, rows.values.toList(), idsByRaw)
}

private fun allocateDeckId(name: String, usedIds: MutableSet<Long>): Long {
    var attempt = 0
    while (true) {
        val key = if (attempt == 0) name else "$name\u0000$attempt"
        val id = AnkiExportFormat.stableId("deck", key)
        if (id != AnkiExportModel.DEFAULT_DECK_ID && usedIds.add(id)) return id
        attempt++
    }
}
