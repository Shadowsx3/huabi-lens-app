package com.huabi.lens.corpus

import com.huabi.lens.language.JapaneseSentenceSplitter
import com.huabi.lens.news.NewsTextAnalyzer
import com.huabi.lens.reader.study.ReaderStudyText

/** Bracket / quote balance helper for sentence-splitter audits. */
object BracketBalance {
    private val PAIRS: Map<Char, Char> = mapOf(
        '「' to '」', '『' to '』', '（' to '）', '(' to ')', '【' to '】', '〔' to '〕',
        '〈' to '〉', '《' to '》', '［' to '］', '[' to ']', '｛' to '｝', '{' to '}',
        '\u201C' to '\u201D', '\u2018' to '\u2019',
    )
    private val CLOSERS: Set<Char> = PAIRS.values.toSet()

    /** True when every opening bracket has its matching closer in order. */
    fun isBalanced(s: String): Boolean {
        val stack = ArrayList<Char>()
        for (c in s) {
            val closer = PAIRS[c]
            if (closer != null) {
                stack.add(closer)
            } else if (c in CLOSERS) {
                if (stack.isEmpty() || stack.last() != c) return false
                stack.removeAt(stack.size - 1)
            }
        }
        return stack.isEmpty()
    }

    fun problem(s: String): String? {
        val stack = ArrayList<Char>()
        for ((i, c) in s.withIndex()) {
            val closer = PAIRS[c]
            if (closer != null) {
                stack.add(closer)
            } else if (c in CLOSERS) {
                if (stack.isEmpty() || stack.last() != c) return "unexpected '$c' at $i"
                stack.removeAt(stack.size - 1)
            }
        }
        return if (stack.isEmpty()) null else "unclosed '${stack.joinToString("")}'"
    }
}

class SplitterMetrics(val name: String) {
    var sentences = 0L
    var slices = 0L
    var multiSliceSentences = 0L
    var maxSlices = 0
    var emptySlices = 0L
    var invariantViolations = 0L
    val violationKinds = Counts<String>()
    val violationExamples = HashMap<String, Examples>()

    // Whole sentence balanced but the splitter produced an unbalanced slice.
    var quoteSplitSentences = 0L
    var unbalancedSlicesFromBalancedInput = 0L
    var unbalancedSlicesFromUnbalancedInput = 0L
    val quoteSplitExamples = Examples(10)

    fun violation(category: String, example: String) {
        invariantViolations++
        violationKinds.add(category)
        violationExamples.getOrPut(category) { Examples() }.add(example)
    }

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "sentences" to sentences,
        "slices" to slices,
        "multi_slice_sentences" to multiSliceSentences,
        "max_slices_per_sentence" to maxSlices,
        "empty_slices" to emptySlices,
        "invariant_violations" to invariantViolations,
        "violation_kinds" to violationKinds.asMap(),
        "violation_examples" to violationExamples.mapValues { it.value.items },
        "quote_split_sentences_balanced_input" to quoteSplitSentences,
        "unbalanced_slices_from_balanced_input" to unbalancedSlicesFromBalancedInput,
        "unbalanced_slices_from_unbalanced_input" to unbalancedSlicesFromUnbalancedInput,
        "quote_split_examples" to quoteSplitExamples.items,
    )
}

data class SplitterAnalysisResult(
    val japanese: SplitterMetrics,
    val news: SplitterMetrics,
    val reader: SplitterMetrics,
    val sliceCountDifferences: Map<String, Map<String, Long>>,
    val comparisonExamples: List<String>,
)

object SplitterAnalysis {
    private fun nonWs(s: String): String = s.filterNot { it.isWhitespace() }

    /**
     * Runs the production splitter and the two legacy splitters over [sentences]
     * and records hard invariants (offsets, coverage, no empty slices) plus
     * quote-balance findings (soft signal, since source text itself may be
     * unbalanced).
     */
    fun run(sentences: List<CorpusSentence>): SplitterAnalysisResult {
        val ja = SplitterMetrics("JapaneseSentenceSplitter")
        val news = SplitterMetrics("NewsTextAnalyzer.splitSentences")
        val reader = SplitterMetrics("ReaderStudyText.splitSentences")
        val newsVsJaSlices = Counts<String>()
        val readerVsJaSlices = Counts<String>()
        val comparisonExamples = ArrayList<String>()

        for (s in sentences) {
            val text = s.ja
            val nonWsLen = nonWs(text).length

            // ── JapaneseSentenceSplitter ────────────────────────────────
            val slices = runCatching { JapaneseSentenceSplitter.split(text) }.getOrElse { t ->
                ja.violation("exception", "${t::class.java.simpleName}: ${t.message} :: $text")
                emptyList()
            }
            ja.sentences++
            ja.slices += slices.size
            if (slices.size > 1) ja.multiSliceSentences++
            if (slices.size > ja.maxSlices) ja.maxSlices = slices.size
            var prevEnd = 0
            var covered = 0
            var anyUnbalanced = false
            for (sl in slices) {
                if (sl.text.isEmpty()) { ja.emptySlices++; ja.violation("empty_slice", text) }
                if (sl.start < 0 || sl.end > text.length || sl.start >= sl.end) {
                    ja.violation("offset_out_of_bounds", "${sl.start}..${sl.end} :: $text")
                    continue
                }
                if (sl.text != text.substring(sl.start, sl.end)) ja.violation("text_not_slice", text)
                if (sl.text != sl.text.trim()) ja.violation("not_trimmed", "「${sl.text}」 :: $text")
                if (sl.start < prevEnd) ja.violation("overlap_or_unordered", text)
                if (prevEnd <= sl.start && text.substring(prevEnd, sl.start).any { !it.isWhitespace() }) {
                    ja.violation("non_whitespace_gap", text)
                }
                prevEnd = sl.end
                covered += nonWs(sl.text).length
                if (!BracketBalance.isBalanced(sl.text)) anyUnbalanced = true
            }
            if (prevEnd <= text.length && text.substring(prevEnd).any { !it.isWhitespace() }) {
                ja.violation("trailing_non_whitespace", text)
            }
            if (covered != nonWsLen) ja.violation("coverage_mismatch", "covered=$covered of $nonWsLen :: $text")
            if (anyUnbalanced) {
                val whole = BracketBalance.isBalanced(text)
                if (whole) {
                    ja.quoteSplitSentences++
                    ja.unbalancedSlicesFromBalancedInput += slices.count { !BracketBalance.isBalanced(it.text) }
                    ja.quoteSplitExamples.add("${slices.joinToString(" ‖ ") { it.text }} :: $text")
                } else {
                    ja.unbalancedSlicesFromUnbalancedInput++
                }
            }

            // ── NewsTextAnalyzer.splitSentences ─────────────────────────
            val newsSlices = runCatching { NewsTextAnalyzer.splitSentences(text) }.getOrElse { t ->
                news.violation("exception", "${t::class.java.simpleName}: ${t.message} :: $text")
                emptyList()
            }
            news.sentences++
            news.slices += newsSlices.size
            if (newsSlices.size > 1) news.multiSliceSentences++
            if (newsSlices.size > news.maxSlices) news.maxSlices = newsSlices.size
            var newsCovered = 0
            var newsUnbalanced = false
            for (piece in newsSlices) {
                if (piece.isEmpty()) { news.emptySlices++; news.violation("empty_slice", text) }
                if (piece.isBlank()) news.violation("blank_slice", text)
                if (piece != piece.trim()) news.violation("not_trimmed", "「$piece」 :: $text")
                newsCovered += nonWs(piece).length
                if (!BracketBalance.isBalanced(piece)) newsUnbalanced = true
            }
            if (newsCovered != nonWsLen) {
                news.violation("coverage_mismatch", "covered=$newsCovered of $nonWsLen :: $text")
            }
            if (newsUnbalanced) {
                if (BracketBalance.isBalanced(text)) {
                    news.quoteSplitSentences++
                    news.unbalancedSlicesFromBalancedInput += newsSlices.count { !BracketBalance.isBalanced(it) }
                    news.quoteSplitExamples.add("${newsSlices.joinToString(" ‖ ")} :: $text")
                } else {
                    news.unbalancedSlicesFromUnbalancedInput++
                }
            }
            newsVsJaSlices.add("news=${newsSlices.size} ja=${slices.size}")

            // ── ReaderStudyText.splitSentences ──────────────────────────
            val readerSlices = runCatching { ReaderStudyText.splitSentences(text) }.getOrElse { t ->
                reader.violation("exception", "${t::class.java.simpleName}: ${t.message} :: $text")
                emptyList()
            }
            reader.sentences++
            reader.slices += readerSlices.size
            if (readerSlices.size > 1) reader.multiSliceSentences++
            if (readerSlices.size > reader.maxSlices) reader.maxSlices = readerSlices.size
            var rPrevEnd = 0
            var rCovered = 0
            var rUnbalanced = false
            for (span in readerSlices) {
                if (span.text.isEmpty()) { reader.emptySlices++; reader.violation("empty_slice", text) }
                if (span.start < 0 || span.end > text.length || span.start >= span.end) {
                    reader.violation("offset_out_of_bounds", "${span.start}..${span.end} :: $text")
                    continue
                }
                if (span.text != text.substring(span.start, span.end)) reader.violation("text_not_slice", text)
                if (span.text != span.text.trim()) reader.violation("not_trimmed", "「${span.text}」 :: $text")
                if (span.start < rPrevEnd) reader.violation("overlap_or_unordered", text)
                if (rPrevEnd <= span.start && text.substring(rPrevEnd, span.start).any { !it.isWhitespace() }) {
                    reader.violation("non_whitespace_gap", text)
                }
                rPrevEnd = span.end
                rCovered += nonWs(span.text).length
                if (!BracketBalance.isBalanced(span.text)) rUnbalanced = true
            }
            if (rPrevEnd <= text.length && text.substring(rPrevEnd).any { !it.isWhitespace() }) {
                reader.violation("trailing_non_whitespace", text)
            }
            if (rCovered != nonWsLen) reader.violation("coverage_mismatch", "covered=$rCovered of $nonWsLen :: $text")
            if (rUnbalanced) {
                if (BracketBalance.isBalanced(text)) {
                    reader.quoteSplitSentences++
                    reader.unbalancedSlicesFromBalancedInput += readerSlices.count { !BracketBalance.isBalanced(it.text) }
                    reader.quoteSplitExamples.add("${readerSlices.joinToString(" ‖ ") { it.text }} :: $text")
                } else {
                    reader.unbalancedSlicesFromUnbalancedInput++
                }
            }
            readerVsJaSlices.add("reader=${readerSlices.size} ja=${slices.size}")

            if (comparisonExamples.size < 30 && slices.size != newsSlices.size) {
                comparisonExamples.add("JA(${slices.size})=${slices.joinToString(" ‖ ") { it.text }} | NEWS(${newsSlices.size})=${newsSlices.joinToString(" ‖ ")} :: $text")
            }
        }

        return SplitterAnalysisResult(
            japanese = ja,
            news = news,
            reader = reader,
            sliceCountDifferences = linkedMapOf(
                "news_vs_japanese" to newsVsJaSlices.asMap(),
                "reader_vs_japanese" to readerVsJaSlices.asMap(),
            ),
            comparisonExamples = comparisonExamples,
        )
    }
}
