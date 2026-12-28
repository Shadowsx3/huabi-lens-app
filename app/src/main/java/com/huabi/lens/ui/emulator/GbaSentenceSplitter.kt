package com.huabi.lens.ui.emulator

import com.huabi.lens.language.SentenceBoundaries
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.SourceLanguageProfiles

/**
 * Splits a scanned game screen into its individual sentences/rows so each one
 * can be shown and translated on its own.
 *
 * OCR already hands the emulator visual rows as separate items (and merges
 * wrapped prose lines of one bubble into one item). A row can still hold more
 * than one sentence ("元気ですか。ありがとう。"), so items are cut again at
 * terminal punctuation while closing quotes stay attached and ellipses keep
 * dialogue trailing off in one piece. Every unit carries the annotated source
 * pieces and token ids that belong to it, so tapping a word can focus its own
 * sentence and translate only that sentence.
 */
internal object GbaSentenceSplitter {

    private const val TERMINALS = "。！？!?．"
    private const val EXTRA_TERMINALS = "‼⁉"
    private const val CLOSERS = "」』）)】〕〉》”’\"'"
    private const val CLOSING_QUOTES = "」』）)】〕〉》”’\"'"
    private const val OPENING_QUOTES = "「『（(【[〈《〔｛{“‘\""

    /** Opening punctuation paired with its closer; ASCII double quote toggles
     *  on itself. Apostrophes are deliberately not openers (contractions). */
    private val QUOTE_PAIRS: Map<Char, Char> = mapOf(
        '「' to '」', '『' to '』', '（' to '）', '(' to ')', '【' to '】',
        '[' to ']', '〈' to '〉', '《' to '》', '〔' to '〕', '｛' to '｝',
        '{' to '}', '“' to '”', '‘' to '’', '"' to '"',
    )

    private data class Span(val start: Int, val end: Int)

    fun splitRanges(text: String): List<IntRange> =
        SentenceBoundaries.ranges(text, breakOnNewline = false)

    private fun addTrimmed(text: String, from: Int, to: Int, out: MutableList<IntRange>) {
        var s = from.coerceIn(0, text.length)
        var e = to.coerceIn(s, text.length)
        while (s < e && text[s].isWhitespace()) s++
        while (e > s && text[e - 1].isWhitespace()) e--
        if (e > s) out.add(s until e)
    }

    private fun isLatinPeriodBoundary(text: String, index: Int): Boolean {
        val prev = if (index > 0) text[index - 1] else ' '
        val next = if (index + 1 < text.length) text[index + 1] else ' '
        if (prev == '.' || next == '.') return false
        if (prev.isDigit() && next.isDigit()) return false
        return index + 1 >= text.length || next.isWhitespace() || next in CLOSERS || next in TERMINALS
    }

    /**
     * Builds sentence units for [items] (which must join by newline to
     * [fullText]). [pieces] are the full-text annotated source runs and
     * [tokens] the word tokens with item-relative ranges.
     */
    fun build(
        items: List<String>,
        fullText: String,
        tokens: List<GbaTextAnalyzer.Token> = emptyList(),
        pieces: List<GbaTextAnalyzer.SourcePiece> = emptyList(),
        furnitureItems: Set<Int> = emptySet(),
    ): List<GbaSentenceUnit> {
        val effectiveItems: List<String>
        val effectiveFurniture: Set<Int>
        if (items.isNotEmpty() && items.joinToString("\n") == fullText) {
            effectiveItems = items
            effectiveFurniture = furnitureItems
        } else {
            effectiveItems = fullText.split('\n')
            effectiveFurniture = if (fullText.isBlank()) {
                emptySet()
            } else {
                effectiveItems.indices.filterTo(HashSet()) { i ->
                    GbaTextAnalyzer.isLatinFurnitureLine(effectiveItems[i])
                }
            }
        }
        if (effectiveItems.isEmpty() || effectiveItems.all { it.isBlank() }) return emptyList()
        val itemStarts = IntArray(effectiveItems.size)
        var at = 0
        for (i in effectiveItems.indices) {
            itemStarts[i] = at
            at += effectiveItems[i].length + 1
        }
        val out = ArrayList<GbaSentenceUnit>()
        for ((itemIndex, item) in effectiveItems.withIndex()) {
            if (itemIndex in effectiveFurniture || item.isBlank()) continue
            for (range in splitRanges(item)) {
                val start = range.first
                val end = range.last + 1
                val text = item.substring(start, end)
                if (text.isBlank()) continue
                val flatStart = itemStarts[itemIndex] + start
                val flatEnd = itemStarts[itemIndex] + end
                val sentencePieces = slicePieces(pieces, fullText, flatStart, flatEnd)
                val ids = LinkedHashSet<Int>()
                for (tok in tokens) {
                    if (tok.itemIndex != itemIndex) continue
                    if (tok.startInItem < end && tok.endInItem > start) ids.add(tok.id)
                }
                for (piece in sentencePieces) piece.tokenId?.let { ids.add(it) }
                out.add(
                    GbaSentenceUnit(
                        id = out.size,
                        text = text,
                        pieces = sentencePieces,
                        tokenIds = ids,
                    ),
                )
            }
        }
        return out
    }

    private fun slicePieces(
        pieces: List<GbaTextAnalyzer.SourcePiece>,
        fullText: String,
        start: Int,
        end: Int,
    ): List<GbaTextAnalyzer.SourcePiece> {
        if (pieces.isEmpty() || start < 0 || end > fullText.length || end <= start) return emptyList()
        val expected = fullText.substring(start, end)
        val out = ArrayList<GbaTextAnalyzer.SourcePiece>()
        var pos = 0
        for (piece in pieces) {
            val pStart = pos
            val pEnd = pos + piece.text.length
            pos = pEnd
            if (pEnd <= start) continue
            if (pStart >= end) break
            val from = maxOf(start, pStart)
            val to = minOf(end, pEnd)
            if (to <= from) continue
            val localStart = from - pStart
            val localEnd = to - pStart
            val sub = piece.text.substring(localStart, localEnd)
            if (sub.isEmpty()) continue
            val whole = localStart == 0 && localEnd == piece.text.length
            out.add(
                GbaTextAnalyzer.SourcePiece(
                    text = sub,
                    reading = if (whole) piece.reading else null,
                    tokenId = piece.tokenId,
                ),
            )
        }
        return if (out.joinToString("") { it.text } == expected) out else emptyList()
    }

    /** Carries already-fetched translation state across a pieces/token refresh. */
    fun withStateFrom(
        sentences: List<GbaSentenceUnit>,
        previous: List<GbaSentenceUnit>,
    ): List<GbaSentenceUnit> {
        if (previous.isEmpty() || sentences.isEmpty()) return sentences
        val byText = previous.groupBy { it.text }
        return sentences.map { unit ->
            val candidates = byText[unit.text]
            val match = candidates?.firstOrNull { it.id == unit.id } ?: candidates?.firstOrNull()
            if (match == null) unit else unit.copy(
                translation = match.translation,
                translationLoading = match.translationLoading,
                translationFailed = match.translationFailed,
                grammarNotes = match.grammarNotes,
                grammarChecked = match.grammarChecked,
            )
        }
    }

    fun sentenceForToken(panel: GbaLookupPanelState, tokenId: Int): GbaSentenceUnit? =
        panel.sentences.firstOrNull { tokenId in it.tokenIds }

    fun activeSentence(panel: GbaLookupPanelState): GbaSentenceUnit? {
        val selected = panel.selectedWordId
        val byWord = selected?.let { sentenceForToken(panel, it) }
        val byFocus = panel.focusedSentenceId?.let { id ->
            panel.sentences.firstOrNull { it.id == id }
        }
        return byWord ?: byFocus ?: panel.sentences.firstOrNull()
    }

    fun aggregateTranslation(sentences: List<GbaSentenceUnit>): String? =
        sentences.mapNotNull { it.translation?.takeIf(String::isNotBlank) }
            .joinToString("\n")
            .ifBlank { null }

    /** Translators get one continuous sentence; wrapped prose keeps one space
     *  for spaced languages and none for CJK. */
    fun translationRequest(text: String, language: SourceLangId): String {
        val clean = text.trim()
        // Spaced languages (English, Korean, ...) keep one space across
        // wrapped lines; Japanese, Chinese and Thai are written without word
        // spaces. Driven by the language profile instead of a hardcoded list.
        return if (SourceLanguageProfiles[language].wordsSeparatedByWhitespace) {
            clean.replace('\n', ' ')
        } else {
            clean.replace("\n", "")
        }
    }

    /**
     * Rebuilds sentence units for a dialogue-log row saved before sentences
     * were persisted, splitting its translation across matching lines when
     * possible and otherwise keeping it on the first unit.
     */
    fun restoreLegacy(entry: GbaDialogLogEntry): List<GbaSentenceUnit> {
        val built = build(
            items = entry.sourceText.split('\n'),
            fullText = entry.sourceText,
            tokens = emptyList(),
            pieces = entry.sourcePieces,
        )
        if (built.isEmpty()) return emptyList()
        val translation = entry.translation?.takeIf { it.isNotBlank() }
        val translationByIndex: List<String?> = when {
            translation == null -> emptyList()
            built.size == 1 -> listOf(translation)
            else -> {
                val lines = translation.split('\n')
                if (lines.size == built.size) lines else listOf(translation) + List(built.size - 1) { null }
            }
        }
        return built.mapIndexed { index, unit ->
            unit.copy(
                translation = translationByIndex.getOrNull(index),
                translationFailed = translation == null && entry.translationFailed && index == 0,
            )
        }
    }
}
