package com.huabi.lens.ui.reader

import android.graphics.Rect
import com.huabi.lens.OcrManager
import com.huabi.lens.language.THAI_RANGE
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

    /** Thai combining marks and attaching marks that cannot start a line. */
    private val THAI_NO_LINE_START =
        "\u0E31\u0E34\u0E35\u0E36\u0E37\u0E38\u0E39\u0E3A\u0E47\u0E48\u0E49\u0E4A\u0E4B\u0E4C\u0E4D\u0E4E\u0E46\u0E2F".toSet()

    private val THAI_CONTINUATION_WORDS = listOf(
        "และ", "แต่", "หรือ", "เพราะ", "ซึ่ง", "ที่", "ของ", "ใน", "กับ",
        "ให้", "ว่า", "เพื่อ", "เมื่อ", "ถ้า", "จาก", "โดย", "เป็น", "คือ", "จะ",
    )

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

        // Group lines into sentence blocks: every line of the same OCR group
        // belongs together (even when another group is interleaved in the
        // list), and page-neighbouring lines whose geometry and text flow
        // continue the same sentence join as well.
        val parent = IntArray(lines.size) { it }
        fun find(index: Int): Int {
            var root = index
            while (parent[root] != root) {
                parent[root] = parent[parent[root]]
                root = parent[root]
            }
            return root
        }
        fun union(a: Int, b: Int) {
            val rootA = find(a)
            val rootB = find(b)
            if (rootA != rootB) parent[rootB] = rootA
        }
        val groupAnchor = HashMap<Int, Int>()
        for (index in lines.indices) {
            val group = lines[index].groupIndex
            if (group < 0) continue
            val anchor = groupAnchor[group]
            if (anchor == null) {
                groupAnchor[group] = index
            } else {
                union(anchor, index)
            }
        }
        for (i in 1 until lines.size) {
            if (continuesBlock(lines[i - 1], lines[i])) union(i - 1, i)
        }
        val hitRoot = find(hitIndex)
        val blockLines = readingOrder(
            lines.filterIndexed { index, _ -> find(index) == hitRoot }
                .ifEmpty { listOf(lines[hitIndex]) },
        )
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

    /**
     * Put one block's lines in reading order regardless of the order the OCR
     * engine or a caller listed them: vertical columns read right-to-left
     * (then top-to-bottom), horizontal lines top-to-bottom (then left-to-
     * right). A block that genuinely mixes orientations keeps engine order
     * because there is no single geometric axis that orders both.
     */
    private fun readingOrder(block: List<ReaderOcrLineBox>): List<ReaderOcrLineBox> {
        if (block.size < 2) return block
        val verticalCount = block.count { it.vertical }
        return when (verticalCount) {
            block.size -> block.sortedWith(
                compareByDescending<ReaderOcrLineBox> { it.rect.centerX }
                    .thenBy { it.rect.top }
                    .thenBy { it.rect.left },
            )
            0 -> block.sortedWith(
                compareBy<ReaderOcrLineBox> { it.rect.top }
                    .thenBy { it.rect.left },
            )
            else -> block
        }
    }

    private fun continuesBlock(prev: ReaderOcrLineBox, next: ReaderOcrLineBox): Boolean {
        // Lines already grouped by OCR belong to one block; OcrSentenceCutter
        // later decides wrapped paragraph vs menu rows inside the group.
        if (prev.groupIndex >= 0 && prev.groupIndex == next.groupIndex) return true
        if (prev.vertical != next.vertical) return false
        // Across two different OCR groups, trust only an explicit mid-sentence
        // marker. A leading hiragana alone is too weak: two independent
        // stacked bubbles can end without punctuation and start with hiragana.
        val allowWeakStart = prev.groupIndex < 0 || next.groupIndex < 0
        if (prev.vertical) {
            val prevIsRight = prev.rect.centerX >= next.rect.centerX
            val right = if (prevIsRight) prev else next
            val left = if (prevIsRight) next else prev
            if (endsSentence(right.text)) return false
            return verticalAdjacent(right.rect, left.rect) &&
                continuesText(right.text, left.text, allowWeakStart)
        }
        val prevIsUpper = prev.rect.centerY <= next.rect.centerY
        val upper = if (prevIsUpper) prev else next
        val lower = if (prevIsUpper) next else prev
        if (endsSentence(upper.text)) return false
        return horizontalAdjacent(upper.rect, lower.rect) &&
            continuesText(upper.text, lower.text, allowWeakStart)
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
        while (t.isNotEmpty() && t.last() in "」』）)】]〕〉》］｝”’\"'") t = t.dropLast(1)
        if (t.isEmpty()) return false
        // ๚ / ๛ are Thai section/chapter terminators.
        return t.last() in "。！？!?…．.๚๛"
    }

    private fun continuesText(prev: String, next: String, allowWeakStart: Boolean): Boolean {
        val p = prev.trimEnd()
        val q = next.trimStart()
        if (p.isEmpty() || q.isEmpty()) return false
        val last = p.last()
        if (last in "、，,：:;；") return true
        if (last in "「『（(【[〈《“") return true
        if (last in "のをにはがでとおへやてばしも") return true
        val first = q.first()
        if (first in "。、，,.:;；」』）)】]〕〉》］｝”’") return true
        if (first in "っゃゅょぁぃぅぇぉッャュョァィゥェォー") return true
        // Thai: a combining vowel/tone mark or ๆ/ฯ cannot begin a line/sentence,
        // so a continuation starting with one belongs to the upper line. An
        // upper row ending in ๆ likewise continues the same clause.
        if (first in THAI_NO_LINE_START) return true
        if (last == 'ๆ') return true
        if (THAI_CONTINUATION_WORDS.any { p.endsWith(it) }) return true
        if (!allowWeakStart) return false
        // A line starting with hiragana is usually the continuation of a
        // Japanese sentence (auxiliary, particle or okurigana). An English
        // wrapped continuation line usually starts lowercase.
        if (first in '\u3040'..'\u309f') return true
        if (first in 'a'..'z') return true
        return false
    }

    /** Combined text of one OCR group/block in reading order. */
    internal fun groupText(groupLines: List<ReaderOcrLineBox>): String {
        if (groupLines.isEmpty()) return ""
        val out = StringBuilder()
        for (line in groupLines) {
            val part = line.text.trim()
            if (part.isEmpty()) continue
            if (out.isNotEmpty()) {
                val last = out[out.length - 1]
                val first = part[0]
                // Japanese/Chinese/Thai join lines directly (Thai has no
                // inter-word spaces); space-delimited languages (English,
                // Korean) need one space at the break.
                if (!isUnspacedScript(last) && !isUnspacedScript(first)) out.append(' ')
            }
            out.append(part)
        }
        return out.toString()
    }

    private fun isUnspacedScript(ch: Char): Boolean =
        ch in '\u3040'..'\u30ff' || ch in '\u4e00'..'\u9fff' ||
            ch in '\u3000'..'\u303f' || ch in '\uff00'..'\uffef' ||
            ch in THAI_RANGE

    private fun lineBoxToOcrLine(line: ReaderOcrLineBox, groupText: String): OcrManager.OcrLine =
        OcrManager.OcrLine(
            text = line.text.trim(),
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
        val text = line.text.trim()
        val needle = box.text
        if (needle.isEmpty()) return 0
        val first = text.indexOf(needle)
        if (first < 0) return 0
        val second = text.indexOf(needle, first + 1)
        if (second < 0) return first
        val span = if (line.vertical) line.rect.height else line.rect.width
        if (span <= 0f) return first
        val fraction = if (line.vertical) {
            ((box.rect.centerY - line.rect.top) / span).coerceIn(0f, 1f)
        } else {
            ((box.rect.centerX - line.rect.left) / span).coerceIn(0f, 1f)
        }
        val expected = (fraction * text.length).toInt()
        return generateSequence(first) { prev ->
            text.indexOf(needle, prev + 1).takeIf { it >= 0 }
        }.minByOrNull { kotlin.math.abs(it - expected) } ?: first
    }
}
