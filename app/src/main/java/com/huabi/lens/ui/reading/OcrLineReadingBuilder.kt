package com.huabi.lens.ui.reading

import android.graphics.Rect
import com.huabi.lens.OcrManager
import com.huabi.lens.OneShotOverlayData
import com.huabi.lens.language.TextOrientation

/**
 * Builds the line-by-line reading document from a capture ([OneShotOverlayData])
 * or from raw OCR groups. Pure except for the supplied [OcrLineAnalyzer].
 *
 * Ordering and grouping rules:
 *  - OCR groups stay in the order the OCR returned them; blank groups and
 *    exact duplicate groups (same text and same bounds) are dropped.
 *  - A group with line boxes becomes one reading line per box (boxes holding
 *    embedded line breaks split first). A group with no usable line boxes
 *    falls back to splitting its combined text on line breaks.
 *  - Horizontal groups are ordered top-to-bottom, and fragments sharing one
 *    OCR row are joined left-to-right into a single line. Vertical groups are
 *    ordered right-to-left, and fragments sharing one OCR column are joined
 *    top-to-bottom. Geometry is never used to reorder fallback text lines.
 *  - A line's words come from [analyzer]; invalid or overlapping ranges are
 *    dropped so the UI can always split the line safely.
 *  - Group translations align to OCR groups by source text and bounds, which
 *    survives blank-translation boxes being filtered out of the capture.
 */
object OcrLineReadingBuilder {

    private data class SourceLine(
        val text: String,
        val bounds: Rect?,
        val orientation: TextOrientation,
    )

    private data class GroupIdentity(val text: String, val bounds: Rect?)
    private data class BoxIdentity(val text: String, val bounds: Rect?)

    suspend fun buildFromCapture(
        data: OneShotOverlayData?,
        analyzer: OcrLineAnalyzer = OcrLineReadingAnalyzer.NONE,
        includeTranslations: Boolean = true,
    ): OcrReadingDocument {
        if (data == null) return OcrReadingDocument(emptyList())
        if (data.groups.isNotEmpty()) {
            val translations = OcrLineReadingTranslations.forGroups(data, data.groups, includeTranslations)
            return buildFromGroups(data.groups, translations, analyzer)
        }
        // Captures built without groups (or older saved data) still carry the
        // OCR text on their boxes (`sourceText`) and the translation beside it.
        val readable = data.boxes.filter { it.sourceText.isNotBlank() }
        if (readable.isEmpty()) return OcrReadingDocument(emptyList())
        val pseudoGroups = readable.map { box ->
            OcrManager.OcrGroup(
                text = box.sourceText,
                bounds = box.bounds,
                orientation = box.orientation,
                alignment = box.alignment,
                lines = emptyList(),
            )
        }
        val translations = readable.map { box ->
            if (!includeTranslations) {
                null
            } else {
                box.translatedText.trim().takeIf { it.isNotEmpty() }
            }
        }
        return buildFromGroups(pseudoGroups, translations, analyzer)
    }

    suspend fun buildFromGroups(
        groups: List<OcrManager.OcrGroup>,
        translations: List<String?> = emptyList(),
        analyzer: OcrLineAnalyzer = OcrLineReadingAnalyzer.NONE,
    ): OcrReadingDocument {
        if (groups.isEmpty()) return OcrReadingDocument(emptyList())
        val seenGroups = HashSet<GroupIdentity>()
        val analyzed = HashMap<String, List<OcrReadingWord>>()
        val out = ArrayList<OcrReadingGroup>(groups.size)
        groups.forEachIndexed { groupIndex, group ->
            val keptLines = arrangeLines(sourceLines(group), group.orientation)
                .map { it.copy(text = it.text.trim()) }
                .filter { it.text.isNotEmpty() }
            if (keptLines.isEmpty()) return@forEachIndexed
            val groupText = keptLines.joinToString("\n") { it.text }
            if (!seenGroups.add(GroupIdentity(groupText, group.bounds))) return@forEachIndexed
            val translation = translations.getOrNull(groupIndex)?.trim()?.takeIf { it.isNotEmpty() }
            val lines = keptLines.mapIndexed { lineIndex, source ->
                val words = analyzed.getOrPut(source.text) {
                    sanitizeWords(source.text, analyzer.analyze(source.text))
                }
                OcrReadingLine(
                    id = "g$groupIndex-l$lineIndex",
                    text = source.text,
                    words = words,
                    orientation = source.orientation,
                    groupIndex = groupIndex,
                    lineIndex = lineIndex,
                    bounds = source.bounds,
                )
            }
            out.add(
                OcrReadingGroup(
                    id = "g$groupIndex",
                    groupIndex = groupIndex,
                    lines = lines,
                    translation = translation,
                    orientation = group.orientation,
                    bounds = group.bounds,
                    sourceText = group.text,
                ),
            )
        }
        return OcrReadingDocument(out)
    }

    /** Splits one OCR group into its source lines, filtering blanks/dupes. */
    private fun sourceLines(group: OcrManager.OcrGroup): List<SourceLine> {
        val boxes = group.lines
        if (boxes.isNotEmpty()) {
            val seen = HashSet<BoxIdentity>()
            val out = ArrayList<SourceLine>(boxes.size)
            for (line in boxes) {
                val raw = OcrLineReadingText.splitLines(line.text)
                if (raw.isEmpty()) continue
                val trimmed = line.text.trim()
                if (!seen.add(BoxIdentity(trimmed, line.bounds))) continue
                if (raw.size == 1) {
                    out.add(SourceLine(raw[0], line.bounds, line.orientation))
                } else {
                    // Embedded breaks in one box: these pieces are already
                    // separate visual lines, so no row/column merging for them.
                    for (piece in raw) out.add(SourceLine(piece, null, line.orientation))
                }
            }
            if (out.isNotEmpty()) return out
        }
        // No usable line boxes: split the combined group text on line breaks.
        return OcrLineReadingText.splitLines(group.text)
            .map { SourceLine(it, null, group.orientation) }
    }

    /**
     * Orders lines and joins fragments sharing a visual row (horizontal) or
     * column (vertical). Lines without bounds keep their given order.
     */
    private fun arrangeLines(lines: List<SourceLine>, orientation: TextOrientation): List<SourceLine> {
        if (lines.size <= 1) return lines
        if (lines.any { it.bounds == null }) return lines
        return if (orientation == TextOrientation.VERTICAL) {
            arrangeVertical(lines).map { it.copy(orientation = TextOrientation.VERTICAL) }
        } else {
            arrangeHorizontal(lines).map { it.copy(orientation = TextOrientation.HORIZONTAL) }
        }
    }

    private fun arrangeHorizontal(lines: List<SourceLine>): List<SourceLine> {
        val remaining = lines.toMutableList()
        val rows = ArrayList<List<SourceLine>>()
        while (remaining.isNotEmpty()) {
            val seed = remaining.minWithOrNull(
                compareBy<SourceLine>({ it.bounds!!.top }, { it.bounds!!.left }),
            ) ?: break
            val seedBounds = seed.bounds!!
            val row = remaining.filter { overlapsVertically(it.bounds!!, seedBounds) }
            remaining.removeAll(row.toSet())
            rows.add(row.sortedWith(compareBy({ it.bounds!!.left }, { it.bounds!!.top })))
        }
        rows.sortWith(
            compareBy(
                { row -> row.minOf { it.bounds!!.top } },
                { row -> row.minOf { it.bounds!!.left } },
            ),
        )
        return rows.map { mergeFragments(it) }
    }

    private fun arrangeVertical(lines: List<SourceLine>): List<SourceLine> {
        val remaining = lines.toMutableList()
        val columns = ArrayList<List<SourceLine>>()
        while (remaining.isNotEmpty()) {
            val seed = remaining.maxWithOrNull(
                compareBy<SourceLine>({ it.bounds!!.right }, { -it.bounds!!.top }),
            ) ?: break
            val seedBounds = seed.bounds!!
            val column = remaining.filter { overlapsHorizontally(it.bounds!!, seedBounds) }
            remaining.removeAll(column.toSet())
            columns.add(column.sortedWith(compareBy({ it.bounds!!.top }, { it.bounds!!.left })))
        }
        columns.sortWith(
            compareByDescending<List<SourceLine>> { col -> col.maxOf { it.bounds!!.right } }
                .thenBy { col -> col.minOf { it.bounds!!.top } },
        )
        return columns.map { mergeFragments(it) }
    }

    private fun mergeFragments(fragments: List<SourceLine>): SourceLine {
        if (fragments.size == 1) return fragments[0]
        val first = fragments.first()
        val union = Rect(first.bounds)
        for (i in 1 until fragments.size) union.union(fragments[i].bounds!!)
        return SourceLine(
            text = OcrLineReadingText.joinFragments(fragments.map { it.text }),
            bounds = union,
            orientation = first.orientation,
        )
    }

    private fun overlapsVertically(a: Rect, b: Rect): Boolean {
        val overlap = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        val shorter = minOf(a.height(), b.height())
        return if (shorter <= 0) a.top == b.top else overlap * 2 >= shorter
    }

    private fun overlapsHorizontally(a: Rect, b: Rect): Boolean {
        val overlap = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val narrower = minOf(a.width(), b.width())
        return if (narrower <= 0) a.left == b.left else overlap * 2 >= narrower
    }

    private fun sanitizeWords(text: String, words: List<OcrReadingWord>): List<OcrReadingWord> {
        val valid = words
            .filter { word ->
                word.start >= 0 && word.endExclusive <= text.length &&
                    word.endExclusive > word.start &&
                    text.substring(word.start, word.endExclusive) == word.surface
            }
            .sortedBy { it.start }
        val out = ArrayList<OcrReadingWord>(valid.size)
        var cursor = 0
        for (word in valid) {
            if (word.start < cursor) continue
            out.add(
                if (word.lookupForm.isBlank()) word.copy(lookupForm = word.surface) else word,
            )
            cursor = word.endExclusive
        }
        return out
    }
}

/**
 * Aligns a capture's finished translation boxes back to its OCR groups.
 * [OneShotOverlayData.boxes] drops blank translations after a fill, so plain
 * positional zipping breaks; matching by source text and bounds survives it.
 */
object OcrLineReadingTranslations {
    fun forGroups(
        data: OneShotOverlayData,
        groups: List<OcrManager.OcrGroup>,
        includeTranslations: Boolean = true,
    ): List<String?> {
        if (groups.isEmpty()) return emptyList()
        if (!includeTranslations) return List(groups.size) { null }
        val boxes = data.boxes.filter { it.translatedText.isNotBlank() }
        if (boxes.isEmpty()) {
            return List(groups.size) { null }
        }
        val used = BooleanArray(boxes.size)
        val bySource = HashMap<String, ArrayDeque<Int>>()
        boxes.forEachIndexed { index, box ->
            if (box.sourceText.isNotEmpty()) {
                bySource.getOrPut(box.sourceText) { ArrayDeque() }.addLast(index)
            }
        }
        return groups.mapIndexed { groupIndex, group ->
            var chosen = -1
            // 1. Exact source + bounds match: finds the group's own finished box.
            for (i in boxes.indices) {
                if (!used[i] && boxes[i].sourceText == group.text && boxes[i].bounds == group.bounds) {
                    chosen = i
                    break
                }
            }
            // 2. Same source text (duplicate paragraphs in order).
            if (chosen < 0) {
                val queue = bySource[group.text]
                while (queue != null && queue.isNotEmpty() && used[queue.first()]) queue.removeFirst()
                if (queue != null && queue.isNotEmpty()) chosen = queue.removeFirst()
            }
            // 3. Unfiltered positional layout (boxes and groups still 1:1).
            if (chosen < 0 && boxes.size == groups.size && !used[groupIndex] &&
                (boxes[groupIndex].sourceText.isEmpty() || boxes[groupIndex].sourceText == group.text)
            ) {
                chosen = groupIndex
            }
            if (chosen >= 0) {
                used[chosen] = true
                boxes[chosen].translatedText.trim().takeIf { it.isNotEmpty() }
            } else {
                null
            }
        }
    }
}
