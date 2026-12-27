package com.huabi.lens.ui.reader

import android.graphics.Rect
import com.huabi.lens.OcrManager
import com.huabi.lens.language.TextOrientation
import com.huabi.lens.ui.OcrSentenceCutter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the sentence around a tapped word on an OCR'd manga/image page.
 *
 * The text-layer OCR keeps each LayoutAnalyzer group (a speech bubble,
 * caption or wrapped paragraph) on its lines. Lines from one group and
 * tightly adjacent continuation lines from separate groups are combined in
 * reading order, then [OcrSentenceCutter] cuts the sentence containing the
 * tapped word: wrapped lines stay one sentence, menu rows split per row,
 * punctuation splits sentences and closing quotes stay with the sentence
 * they close.
 */
object ReaderOcrSentence {

    data class Result(
        val sentence: String,
        /** The larger OCR block/paragraph the sentence was cut from, for the
         *  sentence editor's "use full context" extension. Null when equal. */
        val context: String? = null,
    )

    fun sentenceFor(page: ReaderOcrPage, box: ReaderOcrWordBox): String? =
        forBox(page, box)?.sentence

    fun forBox(page: ReaderOcrPage, box: ReaderOcrWordBox): Result? {
        if (page.lines.isEmpty()) return null
        val lines = page.lines
        val hitIndex = lines.indexOfFirst { candidate ->
            candidate.words.any { it.rect == box.rect && it.text == box.text }
        }.let { idx ->
            if (idx >= 0) idx else lines.indexOfFirst { candidate ->
                candidate.words.any { it.text == box.text }
            }
        }
        if (hitIndex < 0) return box.text.trim().takeIf { it.isNotEmpty() }?.let { Result(it) }

        // Group lines into sentence blocks: same OCR group, or adjacent lines
        // whose geometry and text flow continue the same sentence.
        val blockOf = IntArray(lines.size)
        var blockId = 0
        for (i in 1 until lines.size) {
            if (continuesBlock(lines[i - 1], lines[i])) {
                blockOf[i] = blockId
            } else {
                blockId++
                blockOf[i] = blockId
            }
        }
        val blockLines = lines.filterIndexed { index, _ -> blockOf[index] == blockOf[hitIndex] }
            .ifEmpty { listOf(lines[hitIndex]) }
        val combined = groupText(blockLines)
        if (combined.isEmpty()) return null
        val ocrLines = blockLines.map { lineBoxToOcrLine(it, combined) }
        val hitLineIndex = blockLines.indexOfFirst { it === lines[hitIndex] }
            .let { if (it >= 0) it else blockLines.indexOfFirst { it == lines[hitIndex] } }
        val hit = ocrLines.getOrNull(hitLineIndex) ?: return null
        val wordIdx = wordOffsetInLine(lines[hitIndex], box)
        val sentence = OcrSentenceCutter.cut(
            groupText = combined,
            hitLine = hit,
            wordIdxInLine = wordIdx,
            groupLines = ocrLines,
        ).trim().ifEmpty { lines[hitIndex].text.trim() }
        val context = combined.trim().takeIf { it.isNotEmpty() && it != sentence }
        return Result(sentence = sentence, context = context)
    }

    private fun continuesBlock(prev: ReaderOcrLineBox, next: ReaderOcrLineBox): Boolean {
        // Lines already grouped by OCR belong to one block; OcrSentenceCutter
        // later decides wrapped paragraph vs menu rows inside the group.
        if (prev.groupIndex >= 0 && prev.groupIndex == next.groupIndex) return true
        if (prev.vertical != next.vertical) return false
        if (endsSentence(prev.text)) return false
        return if (prev.vertical) {
            verticalAdjacent(prev.rect, next.rect) && continuesText(prev.text, next.text)
        } else {
            horizontalAdjacent(prev.rect, next.rect) && continuesText(prev.text, next.text)
        }
    }

    private fun horizontalAdjacent(prev: ReaderOcrRect, next: ReaderOcrRect): Boolean {
        val refH = max(prev.height, next.height).coerceAtLeast(1f)
        // Must be a following line below, not a side-by-side column.
        if (next.top < prev.bottom - prev.height * 0.45f) return false
        if (next.top <= prev.top + refH * 0.25f) return false
        val gap = next.top - prev.bottom
        if (gap > refH * 1.6f) return false
        val minW = min(prev.width, next.width).coerceAtLeast(1f)
        val overlap = min(prev.right, next.right) - max(prev.left, next.left)
        if (overlap >= minW * 0.35f) return true
        return abs(prev.left - next.left) <= refH * 0.7f ||
            abs(prev.right - next.right) <= refH * 0.7f ||
            abs(prev.centerX - next.centerX) <= refH * 0.7f
    }

    private fun verticalAdjacent(prev: ReaderOcrRect, next: ReaderOcrRect): Boolean {
        val refW = max(prev.width, next.width).coerceAtLeast(1f)
        // Vertical bubbles read right to left: the next column is left of prev.
        val gap = prev.left - next.right
        if (gap < -refW * 0.5f || gap > refW * 1.4f) return false
        val minH = min(prev.height, next.height).coerceAtLeast(1f)
        val overlap = min(prev.bottom, next.bottom) - max(prev.top, next.top)
        if (overlap >= minH * 0.35f) return true
        return abs(prev.top - next.top) <= refW * 0.8f ||
            abs(prev.bottom - next.bottom) <= refW * 0.8f ||
            abs(prev.centerY - next.centerY) <= refW * 0.8f
    }

    private fun endsSentence(text: String): Boolean {
        var t = text.trimEnd()
        while (t.isNotEmpty() && t.last() in "」』）)】]〕〉》”’\"'") t = t.dropLast(1)
        if (t.isEmpty()) return false
        return t.last() in "。！？!?…．."
    }

    private fun continuesText(prev: String, next: String): Boolean {
        val p = prev.trimEnd()
        val q = next.trimStart()
        if (p.isEmpty() || q.isEmpty()) return false
        val last = p.last()
        if (last in "、，,：:;；") return true
        if (last in "「『（(【[〈《“") return true
        if (last in "のをにはがでとおへやてばしも") return true
        val first = q.first()
        if (first in "。、，,.:;；」』）)】]〕〉》”’") return true
        if (first in "っゃゅょぁぃぅぇぉッャュョァィゥェォー") return true
        // A line starting with hiragana is usually the continuation of a
        // Japanese sentence (auxiliary, particle or okurigana).
        if (first in '\u3040'..'\u309f') return true
        return false
    }

    /** Combined text of one OCR group/block in reading order. */
    internal fun groupText(groupLines: List<ReaderOcrLineBox>): String {
        if (groupLines.isEmpty()) return ""
        val unspaced = groupLines.any { line ->
            line.text.any { ch ->
                ch in '\u3040'..'\u30ff' || ch in '\u4e00'..'\u9fff' ||
                    ch in '\u3000'..'\u303f' || ch in '\uff00'..'\uffef'
            }
        }
        val separator = if (unspaced) "" else " "
        return groupLines.joinToString(separator) { it.text.trim() }
    }

    private fun lineBoxToOcrLine(line: ReaderOcrLineBox, groupText: String): OcrManager.OcrLine =
        OcrManager.OcrLine(
            text = line.text,
            bounds = Rect(
                line.rect.left.toInt(),
                line.rect.top.toInt(),
                line.rect.right.toInt(),
                line.rect.bottom.toInt(),
            ),
            groupIndex = 0,
            groupText = groupText,
            orientation = if (line.vertical) TextOrientation.VERTICAL else TextOrientation.HORIZONTAL,
        )

    /** Character offset of [box] inside its line, using the box's geometry
     *  to pick the right occurrence when a word repeats on the line. */
    private fun wordOffsetInLine(line: ReaderOcrLineBox, box: ReaderOcrWordBox): Int {
        val text = line.text
        val needle = box.text
        if (needle.isEmpty()) return 0
        val first = text.indexOf(needle)
        if (first < 0) return 0
        val second = text.indexOf(needle, first + 1)
        if (second < 0) return first
        val span = if (line.vertical) line.rect.height else line.rect.width
        if (span <= 0f) return first
        val fraction = if (line.vertical) {
            ((box.rect.top - line.rect.top) / span).coerceIn(0f, 1f)
        } else {
            ((box.rect.left - line.rect.left) / span).coerceIn(0f, 1f)
        }
        val expected = (fraction * text.length).toInt()
        return generateSequence(first) { prev ->
            text.indexOf(needle, prev + 1).takeIf { it >= 0 }
        }.minByOrNull { kotlin.math.abs(it - expected) } ?: first
    }
}
