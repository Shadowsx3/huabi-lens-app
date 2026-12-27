package com.huabi.lens.corpus

import android.content.Context
import com.huabi.lens.dictionary.Deinflector
import com.huabi.lens.dictionary.JaCategory
import com.huabi.lens.dictionary.JaToken
import com.huabi.lens.dictionary.SentenceAnnotator
import com.huabi.lens.dictionary.SudachiJapaneseTokenizer
import com.huabi.lens.dictionary.chunkTextForAnalysis
import com.huabi.lens.dictionary.deinflect.JapaneseDeinflector
import com.huabi.lens.dictionary.jiten.JitenDeconjugator
import com.huabi.lens.dictionary.jiten.JitenForm
import com.huabi.lens.dictionary.sanitizeTokens
import com.huabi.lens.language.AnnotationDepth
import com.huabi.lens.language.JapaneseEngine
import com.huabi.lens.language.JapaneseSentenceSplitter
import com.huabi.lens.language.ReadingPart
import com.huabi.lens.language.SentenceAnnotation
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.language.furiganaPartsFor
import com.huabi.lens.language.hintAnnotations
import com.huabi.lens.language.repairFurigana
import com.huabi.lens.language.withFrontierHeld
import kotlinx.coroutines.runBlocking
import java.io.File

// ── Shared furigana invariant checks ───────────────────────────────────────

object FuriganaCheck {
    /**
     * The documented coarse fallback of furiganaPartsFor: one ruby part
     * covering the WHOLE span when the surface/reading cannot be aligned
     * (parenthetical glosses, ヶ/ヵ counters, digits, iteration marks...).
     */
    fun isWholeSpanFallback(surface: String, reading: String?, parts: List<ReadingPart>): Boolean =
        reading != null && parts.size == 1 && parts[0].text == surface && parts[0].reading == reading &&
            !surface.all(Kana::isKanji)

    /** Sub-kind of a whole-span fallback base, for reporting. */
    fun fallbackKind(surface: String): String = when {
        surface.any { it == '（' || it == '）' || it == '(' || it == ')' } -> "parenthesis_gloss_in_base"
        surface.any { it.code in 0x30A0..0x30FF } -> "katakana_in_base"
        surface.any { it.isDigit() || it in 'A'..'Z' || it in 'a'..'z' || it.isFullWidthDigit() } -> "digit_or_latin_in_base"
        else -> "other_non_kanji_in_base"
    }

    private fun Char.isFullWidthDigit(): Boolean = this in '０'..'９'

    /**
     * Hard display-contract violations for one span's ruby parts: parts must
     * tile [surface], ruby may only sit on all-kanji parts (the documented
     * whole-span fallback is reported separately by [isWholeSpanFallback]),
     * pure-kana/katakana surfaces never carry ruby, and a kanji span's
     * reading must be reconstructed kana-losslessly. Audio-only readings on
     * non-kanji spans (digits, ～, punctuation) are not display violations.
     */
    fun issues(surface: String, reading: String?, parts: List<ReadingPart>): List<String> {
        val out = ArrayList<String>(2)
        if (parts.isEmpty()) {
            if (surface.isNotEmpty()) out.add("no_parts")
            return out
        }
        if (parts.joinToString("") { it.text } != surface) out.add("parts_text_mismatch")
        val wholeFallback = isWholeSpanFallback(surface, reading, parts)
        var rubyCount = 0
        for (p in parts) {
            if (p.text.isEmpty()) out.add("empty_part")
            if (p.reading != null) {
                rubyCount++
                if (p.text.isEmpty()) out.add("empty_ruby_base")
                if (p.reading.isEmpty()) out.add("empty_ruby_reading")
                if (p.text.any { !Kana.isKanji(it) } && !wholeFallback) out.add("ruby_on_non_kanji")
                if (p.reading.isNotEmpty() && p.reading.any { !Kana.isKanaReadingChar(it) }) out.add("ruby_reading_non_kana")
            }
        }
        if (!Kana.hasKanji(surface) && rubyCount > 0) out.add("ruby_on_kana_surface")
        if (Kana.isAllKatakanaLike(surface) && rubyCount > 0) out.add("ruby_on_katakana_surface")
        if (reading == null) {
            if (rubyCount > 0) out.add("ruby_without_span_reading")
        } else if (Kana.hasKanji(surface)) {
            val rebuilt = parts.joinToString("") { it.reading ?: it.text }
            if (Kana.toHiragana(rebuilt) != Kana.toHiragana(reading)) out.add("reading_not_reconstructed")
            if (rubyCount == 0) out.add("kanji_without_ruby")
        }
        return out
    }

    /**
     * Informational: a non-kanji span carries a reading that differs from its
     * surface beyond katakana folding (e.g. "（" read きごう, "1404" read
     * いちよんれいよん). Display keeps plain text, but TTS (spokenForm) uses
     * the reading, so punctuation symbols read aloud are a real TTS bug.
     */
    fun audioReadingKind(surface: String, reading: String?): String? {
        if (reading == null || reading.isEmpty() || Kana.hasKanji(surface)) return null
        if (Kana.toHiragana(reading) == Kana.toHiragana(surface)) return null
        if (surface.isEmpty()) return null
        return if (surface.all { it.isLetterOrDigit() || it in '０'..'９' }) "letter_digit_reading"
        else if (surface.any { it.isLetterOrDigit() || it in '０'..'９' }) "mixed_symbol_reading"
        else "symbol_punctuation_reading"
    }
}

// ── Tokenization ───────────────────────────────────────────────────────────

class TokenizerMetrics {
    var sentences = 0L
    var skippedEmpty = 0L
    var tokensRaw = 0L
    var tokensSanitized = 0L
    var whitespaceTokens = 0L
    var rawTokensDroppedBySanitizer = 0L
    var rawTokensRepairedBySanitizer = 0L

    val rawViolationKinds = Counts<String>()
    val rawViolationExamples = HashMap<String, Examples>()
    val sanitizedViolationKinds = Counts<String>()
    val sanitizedViolationExamples = HashMap<String, Examples>()
    val categoryCounts = Counts<String>()
    val topTokens = Counts<String>()
    val topReadings = Counts<String>()
    val topOov = Counts<String>()
    val tokensPerSentence = ArrayList<Int>()

    var sentencesWithWhitespaceToken = 0L
    var oovTokens = 0L
    var replacementOrControlTokens = 0L
    val replacementExamples = Examples()

    val analyzeTiming = Timing()

    fun rawViolation(category: String, example: String) {
        rawViolationKinds.add(category)
        rawViolationExamples.getOrPut(category) { Examples() }.add(example)
    }

    fun sanitizedViolation(category: String, example: String) {
        sanitizedViolationKinds.add(category)
        sanitizedViolationExamples.getOrPut(category) { Examples() }.add(example)
    }

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "sentences" to sentences,
        "empty_text_skipped" to skippedEmpty,
        "raw_tokens" to tokensRaw,
        "sanitized_tokens" to tokensSanitized,
        "avg_tokens_per_sentence" to if (sentences > 0) round3(tokensSanitized.toDouble() / sentences) else 0.0,
        "whitespace_tokens" to whitespaceTokens,
        "sentences_with_whitespace_token" to sentencesWithWhitespaceToken,
        "oov_tokens" to oovTokens,
        "oov_rate" to if (tokensSanitized > 0) round3(oovTokens.toDouble() / tokensSanitized) else 0.0,
        "raw_tokens_dropped_by_sanitizer" to rawTokensDroppedBySanitizer,
        "raw_tokens_repaired_by_sanitizer" to rawTokensRepairedBySanitizer,
        "raw_violation_kinds" to rawViolationKinds.asMap(),
        "raw_violation_examples" to rawViolationExamples.mapValues { it.value.items },
        "sanitized_violation_kinds" to sanitizedViolationKinds.asMap(),
        "sanitized_violation_examples" to sanitizedViolationExamples.mapValues { it.value.items },
        "replacement_or_control_tokens" to replacementOrControlTokens,
        "replacement_or_control_examples" to replacementExamples.items,
        "categories" to categoryCounts.asMap(),
        "top_tokens" to topTokens.top(30).map { "${it.first}=${it.second}" },
        "top_readings" to topReadings.top(20).map { "${it.first}=${it.second}" },
        "top_oov_tokens" to topOov.top(20).map { "${it.first}=${it.second}" },
        "timing_provider_analyze" to analyzeTiming.summary(),
    )
}

object TokenizerAnalysis {
    private fun isControlOrReplacement(c: Char): Boolean =
        c == '\uFFFD' || (c.code < 0x20 && !c.isWhitespace()) || c.code == 0x7F

    private fun hasSurrogatePair(s: String): Boolean = s.any { Character.isSurrogate(it) }

    /** Invariant check for a sanitized token stream. Returns the list of violation categories. */
    fun tokenIssues(text: String, tokens: List<JaToken>): List<String> {
        val out = ArrayList<String>(2)
        var prevEnd = 0
        for (t in tokens) {
            if (t.begin < prevEnd) out.add("unordered_or_overlap")
            if (t.begin < 0 || t.end > text.length) out.add("out_of_bounds")
            if (t.begin >= t.end) out.add("empty_range")
            if (t.begin < 0 || t.end > text.length || t.begin >= t.end) { prevEnd = maxOf(prevEnd, t.end); continue }
            val slice = text.substring(t.begin, t.end)
            if (t.surface != slice) out.add("surface_not_slice")
            if (t.surface.isEmpty()) out.add("empty_surface")
            if (t.reading != null && (t.reading.isEmpty() || t.reading.isBlank() || t.reading == "*")) out.add("bad_reading")
            // Whitespace morphemes legitimately carry blank/space forms; a literal "*"
            // token's repaired form equals its surface, so "*" is valid there.
            if (!t.surface.isBlank()) {
                val placeholderOk = t.surface == "*"
                if (t.dictionaryForm.isEmpty() || t.dictionaryForm.isBlank() || (t.dictionaryForm == "*" && !placeholderOk)) out.add("bad_dictionary_form")
                if (t.normalizedForm.isEmpty() || t.normalizedForm.isBlank() || (t.normalizedForm == "*" && !placeholderOk)) out.add("bad_normalized_form")
            }
            prevEnd = maxOf(prevEnd, t.end)
        }
        return out
    }

    /** Checks raw (unsanitized) analyzer output to quantify what sanitizeTokens fixes. */
    fun rawIssues(text: String, tokens: List<JaToken>): List<String> {
        val out = ArrayList<String>(2)
        var prevEnd = 0
        for (t in tokens) {
            if (t.begin < 0) out.add("begin_negative")
            if (t.end > text.length) out.add("end_past_text")
            if (t.begin >= t.end) out.add("empty_range")
            if (t.begin < prevEnd) out.add("unordered_or_overlap")
            if (t.begin in 0..t.end && t.end <= text.length && t.begin < t.end) {
                val slice = text.substring(t.begin, t.end)
                if (t.surface != slice) out.add("surface_not_slice")
            }
            if (t.surface.isEmpty()) out.add("empty_surface")
            if (t.reading != null && (t.reading.isEmpty() || t.reading.isBlank() || t.reading == "*")) out.add("bad_reading")
            // Whitespace morphemes legitimately carry blank/space forms; only real tokens are checked.
            if (!t.surface.isBlank()) {
                if (t.dictionaryForm.isEmpty() || t.dictionaryForm.isBlank() || t.dictionaryForm == "*") out.add("bad_dictionary_form")
                if (t.normalizedForm.isEmpty() || t.normalizedForm.isBlank() || t.normalizedForm == "*") out.add("bad_normalized_form")
            }
            prevEnd = maxOf(prevEnd, t.end)
        }
        return out
    }

    private fun sameToken(a: JaToken, b: JaToken): Boolean =
        a.surface == b.surface && a.begin == b.begin && a.end == b.end &&
            a.category == b.category && a.dictionaryForm == b.dictionaryForm &&
            a.normalizedForm == b.normalizedForm && a.reading == b.reading

    /**
     * Sets up the real production tokenizer Provider against [packDir]/tokenizer
     * and runs over [sentences]. Caller must call [close].
     */
    class Runner(packDir: File, private val raw: SudachiJapaneseTokenizer) {
        init {
            SudachiJapaneseTokenizer.Provider.initPackDir(File(packDir, "tokenizer"))
            SudachiJapaneseTokenizer.Provider.preload()
        }

        fun close() {
            SudachiJapaneseTokenizer.Provider.close()
            raw.close()
        }

        fun analyze(sentence: CorpusSentence, m: TokenizerMetrics, text: String = sentence.ja) {
            m.sentences++
            val expected = m.analyzeTiming.time { SudachiJapaneseTokenizer.Provider.analyze(text) }
            if (text.isEmpty()) { m.skippedEmpty++; return }
            val rawTokens = raw.analyze(text)
            m.tokensRaw += rawTokens.size
            m.tokensSanitized += expected.size
            m.tokensPerSentence.add(expected.size)
            for (issue in rawIssues(text, rawTokens)) {
                if (issue == "bad_reading" || issue == "bad_dictionary_form" || issue == "bad_normalized_form") {
                    m.rawTokensRepairedBySanitizer++
                }
                m.rawViolation(issue, text.take(160))
            }
            if (rawTokens.size > expected.size) m.rawTokensDroppedBySanitizer += rawTokens.size - expected.size
            for (issue in tokenIssues(text, expected)) m.sanitizedViolation(issue, text.take(160))

            var sawWhitespace = false
            for (t in expected) {
                m.categoryCounts.add(t.category.name)
                if (t.surface.isBlank()) {
                    m.whitespaceTokens++
                    sawWhitespace = true
                } else {
                    m.topTokens.add(t.surface)
                    t.reading?.let { m.topReadings.add(it) }
                    if (t.surface.any(::isControlOrReplacement)) {
                        m.replacementOrControlTokens++
                        m.replacementExamples.add("「${t.surface}」 in $text")
                    }
                }
                if (t.isOov) {
                    m.oovTokens++
                    m.topOov.add(t.surface)
                }
            }
            if (sawWhitespace) m.sentencesWithWhitespaceToken++
        }
    }

    fun createRawTokenizer(packDir: File): SudachiJapaneseTokenizer {
        val dic = File(packDir, "tokenizer").listFiles()!!
            .filter { it.isFile && it.name.startsWith("system") && it.name.endsWith(".dic") }
            .minByOrNull { it.name }!!
        return SudachiJapaneseTokenizer.create(dic)
    }
}

// ── Long-input chunking ────────────────────────────────────────────────────

object ChunkingAnalysis {
    private fun buildLongText(sentences: List<CorpusSentence>, targetLen: Int, joinWithTerminators: Boolean): String {
        val sb = StringBuilder(targetLen + 200)
        for (s in sentences) {
            var piece = s.ja
            if (!joinWithTerminators) {
                piece = piece.trimEnd('。', '！', '？', '!', '?', '．', '.', '」', '』')
                if (piece.isEmpty()) continue
            }
            sb.append(piece)
            if (joinWithTerminators) {
                val last = piece.last()
                if (last != '。' && last != '！' && last != '？' && last != '!' && last != '?' && last != '」' && last != '』') sb.append('。')
            } else {
                sb.append('、')
            }
            if (sb.length >= targetLen) break
        }
        if (!joinWithTerminators) sb.append('。')
        return sb.toString()
    }

    private fun chunkInvariantViolations(text: String, maxChars: Int, chunks: List<com.huabi.lens.dictionary.TextChunk>): List<String> {
        val out = ArrayList<String>()
        if (chunks.isEmpty()) { out.add("no_chunks"); return out }
        if (chunks.first().start != 0) out.add("first_start_not_zero")
        if (chunks.last().end != text.length) out.add("last_end_not_text_length")
        var prevEnd = 0
        for (c in chunks) {
            if (c.start != prevEnd) out.add("not_contiguous")
            if (c.start < 0 || c.end > text.length || c.start >= c.end) out.add("bad_range")
            if (c.end - c.start > maxChars) out.add("chunk_exceeds_max_chars")
            if (c.end in 1 until text.length && Character.isHighSurrogate(text[c.end - 1]) && Character.isLowSurrogate(text[c.end])) {
                out.add("split_surrogate_pair")
            }
            prevEnd = c.end
        }
        return out
    }

    private fun shift(tokens: List<JaToken>, by: Int): List<JaToken> = tokens.map { it.copy(begin = it.begin + by, end = it.end + by) }

    private fun diffTokens(a: List<JaToken>, b: List<JaToken>, limit: Int = 8): Pair<Int, List<String>> {
        var diffs = 0
        val examples = ArrayList<String>()
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val x = a.getOrNull(i)
            val y = b.getOrNull(i)
            val same = x != null && y != null && x.surface == y.surface && x.begin == y.begin && x.end == y.end &&
                x.category == y.category && x.dictionaryForm == y.dictionaryForm &&
                x.normalizedForm == y.normalizedForm && x.reading == y.reading
            if (!same) {
                diffs++
                if (examples.size < limit) examples.add("[$i] chunked=${x?.let { "${it.surface}@${it.begin}-${it.end}/${it.category}/${it.dictionaryForm}/${it.reading}" }} vs whole=${y?.let { "${it.surface}@${it.begin}-${it.end}/${it.category}/${it.dictionaryForm}/${it.reading}" }}")
            }
        }
        return diffs to examples
    }

    data class CaseResult(
        val label: String, val chars: Int, val chunks: Int, val maxChunkChars: Int,
        val invariantViolations: List<String>, val tokenDiffs: Int, val diffExamples: List<String>,
        val providerTimingMs: Double, val wholeTimingMs: Double, val tokens: Int,
    )

    /**
     * Exercises the production long-input chunking path (Provider.analyze with
     * a real dictionary, no test override) against single-call tokenization.
     * Caller must have [runner] active and must NOT have a test override set.
     */
    fun run(runner: TokenizerAnalysis.Runner, raw: SudachiJapaneseTokenizer, sentences: List<CorpusSentence>): Map<String, Any?> {
        val cases = ArrayList<CaseResult>()
        val inputs = listOf(
            "terminators_13k" to buildLongText(sentences, 13_000, joinWithTerminators = true),
            "terminators_25k" to buildLongText(sentences, 25_000, joinWithTerminators = true),
            "no_terminators_13k" to buildLongText(sentences, 13_000, joinWithTerminators = false),
        )
        val maxChars = 6000
        // Sanity: a real surrogate pair placed right at a hard boundary must not be split.
        for ((label, text) in inputs) {
            val chunks = chunkTextForAnalysis(text, maxChars)
            val violations = chunkInvariantViolations(text, maxChars, chunks)
            val t0 = System.nanoTime()
            val providerTokens = SudachiJapaneseTokenizer.Provider.analyze(text)
            val providerMs = (System.nanoTime() - t0) / 1e6
            val t1 = System.nanoTime()
            val manualWhole = sanitizeTokens(text, raw.analyze(text))
            val wholeMs = (System.nanoTime() - t1) / 1e6
            val manualChunked = sanitizeTokens(text, buildList {
                for (c in chunks) addAll(shift(raw.analyze(text.substring(c.start, c.end)), c.start))
            })
            val (d1, e1) = diffTokens(providerTokens, manualChunked)
            val (d2, e2) = diffTokens(providerTokens, manualWhole)
            cases.add(
                CaseResult(
                    label = label, chars = text.length, chunks = chunks.size,
                    maxChunkChars = chunks.maxOfOrNull { it.end - it.start } ?: 0,
                    invariantViolations = violations, tokenDiffs = d1 + d2,
                    diffExamples = (e1 + e2).take(8),
                    providerTimingMs = providerMs, wholeTimingMs = wholeMs, tokens = providerTokens.size,
                )
            )
        }
        return linkedMapOf(
            "max_chars" to maxChars,
            "cases" to cases.map {
                linkedMapOf(
                    "label" to it.label,
                    "chars" to it.chars,
                    "chunks" to it.chunks,
                    "max_chunk_chars" to it.maxChunkChars,
                    "invariant_violations" to it.invariantViolations,
                    "token_diffs" to it.tokenDiffs,
                    "diff_examples" to it.diffExamples,
                    "provider_chunked_ms" to round3(it.providerTimingMs),
                    "single_call_ms" to round3(it.wholeTimingMs),
                    "tokens" to it.tokens,
                )
            },
        )
    }
}

// ── Annotation + furigana ───────────────────────────────────────────────────

class AnnotationMetrics {
    var sentences = 0L
    var sentencesWithTokens = 0L
    var spans = 0L
    var spansWithKanji = 0L
    var spansWithReading = 0L
    var rubyParts = 0L
    var repairedSentences = 0L
    var repairedSpans = 0L
    var rawInconsistentSpans = 0L
    var rawInconsistentSentences = 0L
    var readingChangedByRepair = 0L
    var idempotenceFailures = 0L
    var hints = 0L
    val hintIssues = Counts<String>()
    val hintExamples = HashMap<String, Examples>()
    val spanIssuesRaw = Counts<String>()
    val spanIssuesRawExamples = HashMap<String, Examples>()
    val spanIssuesRepaired = Counts<String>()
    val spanIssuesRepairedExamples = HashMap<String, Examples>()
    val readingNonKanaOnKanjiSpans = Counts<String>()
    val readingNonKanaExamples = HashMap<String, Examples>()
    val nonKanaExamplesMap = HashMap<String, Examples>()
    var nonKanaReadingSpans = 0L
    val tilingViolations = Counts<String>()
    val tilingExamples = HashMap<String, Examples>()
    var tokenReadingMismatch = 0L
    val tokenReadingMismatchExamples = Examples()
    var textMismatchAfterFrontier = 0L
    var mixedScriptSpans = 0L
    var pureKanaSpans = 0L
    var pureKatakanaSpans = 0L
    var allKanjiSpans = 0L
    val timings = Timing()

    // furiganaPartsFor + legacy splitFurigana pair audit
    var tokenReadingPairs = 0L
    var tokenReadingPairsKanji = 0L
    var dpIssues = 0L
    val dpIssueExamples = Examples()
    var dpWholeSpanFallbacks = 0L
    val dpFallbackExamples = Examples()
    var legacyLossyPairs = 0L
    val legacyLossyExamples = Examples()
    val dpTimings = Timing()

    // Whole-span fallback ruby (documented coarse fallback) + audio-only readings on non-kanji spans.
    var fallbackRubySpans = 0L
    val fallbackRubyKinds = Counts<String>()
    val fallbackRubyExamples = HashMap<String, Examples>()
    val audioReadingKinds = Counts<String>()
    val audioReadingExamples = HashMap<String, Examples>()
    var wallMs = 0.0

    fun tilingViolation(kind: String, example: String) {
        tilingViolations.add(kind)
        tilingExamples.getOrPut(kind) { Examples() }.add(example)
    }

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "sentences" to sentences,
        "sentences_with_tokens" to sentencesWithTokens,
        "spans" to spans,
        "spans_with_kanji" to spansWithKanji,
        "spans_with_reading" to spansWithReading,
        "all_kanji_spans" to allKanjiSpans,
        "pure_kana_spans" to pureKanaSpans,
        "pure_katakana_spans" to pureKatakanaSpans,
        "mixed_script_spans" to mixedScriptSpans,
        "ruby_parts" to rubyParts,
        "tiling_violations" to tilingViolations.asMap(),
        "tiling_examples" to tilingExamples.mapValues { it.value.items },
        "raw_inconsistent_spans" to rawInconsistentSpans,
        "raw_inconsistent_sentences" to rawInconsistentSentences,
        "repaired_sentences" to repairedSentences,
        "repaired_spans" to repairedSpans,
        "reading_changed_by_repair" to readingChangedByRepair,
        "idempotence_failures" to idempotenceFailures,
        "span_issues_before_repair" to spanIssuesRaw.asMap(),
        "span_issues_before_repair_examples" to spanIssuesRawExamples.mapValues { it.value.items },
        "span_issues_after_repair" to spanIssuesRepaired.asMap(),
        "span_issues_after_repair_examples" to spanIssuesRepairedExamples.mapValues { it.value.items },
        "whole_span_fallback_ruby_spans" to fallbackRubySpans,
        "whole_span_fallback_ruby_kinds" to fallbackRubyKinds.asMap(),
        "whole_span_fallback_ruby_examples" to fallbackRubyExamples.mapValues { it.value.items },
        "non_kanji_reading_differs_kinds" to audioReadingKinds.asMap(),
        "non_kanji_reading_differs_examples" to audioReadingExamples.mapValues { it.value.items },
        "kanji_span_reading_non_kana" to nonKanaReadingSpans,
        "kanji_span_reading_non_kana_kinds" to readingNonKanaOnKanjiSpans.asMap(),
        "kanji_span_reading_non_kana_examples" to readingNonKanaExamples.mapValues { it.value.items },
        "hints" to hints,
        "hint_issues" to hintIssues.asMap(),
        "hint_issue_examples" to hintExamples.mapValues { it.value.items },
        "token_reading_mismatch" to tokenReadingMismatch,
        "token_reading_mismatch_examples" to tokenReadingMismatchExamples.items,
        "frontier_text_mismatch" to textMismatchAfterFrontier,
        "furigana_pair_audit" to linkedMapOf(
            "token_reading_pairs" to tokenReadingPairs,
            "token_reading_pairs_with_kanji" to tokenReadingPairsKanji,
            "dp_issue_pairs" to dpIssues,
            "dp_issue_examples" to dpIssueExamples.items,
            "dp_whole_span_fallback_pairs" to dpWholeSpanFallbacks,
            "dp_whole_span_fallback_examples" to dpFallbackExamples.items,
            "legacy_split_furigana_lossy_pairs" to legacyLossyPairs,
            "legacy_split_furigana_lossy_examples" to legacyLossyExamples.items,
        ),
        "timing_tokenize_plus_annotate" to timings.summary(),
        "timing_furigana_parts" to dpTimings.summary(),
    )
}

object AnnotationAnalysis {
    private const val SURROGATE_KANJI_SAMPLE = "𠮷"

    /**
     * Annotates every sentence at token depth through the pure production core
     * [SentenceAnnotator.annotate] (reglob = null, no dictionary resolution),
     * then checks tiling, ruby alignment and hint projection before/after
     * [SentenceAnnotation.repairFurigana].
     */
    fun runTokens(
        sentences: List<CorpusSentence>,
        tokensFor: (String) -> List<JaToken>,
        m: AnnotationMetrics = AnnotationMetrics(),
    ): AnnotationMetrics {
        for (s in sentences) {
            val text = s.ja
            val tokens = tokensFor(text)
            if (text.isEmpty() || tokens.isEmpty()) {
                // Plain-tier contract still holds for empty/token-less text.
                val plain = SentenceAnnotation.plain(text, SourceLangId.JA)
                checkTiling(text, plain, m)
                continue
            }
            m.sentences++
            m.sentencesWithTokens++
            val rawAnn = m.timings.time { SentenceAnnotator.annotate(text, SourceLangId.JA, tokens, null, emptyMap(), 0) }
            checkTiling(text, rawAnn, m)
            var rawSpanIssues = 0
            for (span in rawAnn.spans) {
                val issues = FuriganaCheck.issues(span.surface, span.reading, span.furigana)
                for (i in issues) {
                    m.spanIssuesRaw.add(i)
                    m.spanIssuesRawExamples.getOrPut(i) { Examples() }.add("「${span.surface}」 reading=${span.reading} parts=${span.furigana} :: $text")
                }
                if (issues.isNotEmpty()) rawSpanIssues++
                auditSpan(span, m, raw = true, fullText = text)
            }
            if (rawSpanIssues > 0) {
                m.rawInconsistentSpans += rawSpanIssues
                m.rawInconsistentSentences++
            }
            val repaired = m.timings.time { rawAnn.repairFurigana() }
            if (repaired !== rawAnn) {
                m.repairedSentences++
                m.repairedSpans += rawAnn.spans.zip(repaired.spans).count { it.first !== it.second }
            }
            // repairFurigana must not touch span readings/surfaces/offsets.
            for (i in rawAnn.spans.indices) {
                val a = rawAnn.spans[i]
                val b = repaired.spans[i]
                if (a.reading != b.reading || a.start != b.start || a.end != b.end || a.surface != b.surface) {
                    m.readingChangedByRepair++
                }
            }
            checkTiling(text, repaired, m)
            for (span in repaired.spans) {
                for (i in FuriganaCheck.issues(span.surface, span.reading, span.furigana)) {
                    m.spanIssuesRepaired.add(i)
                    m.spanIssuesRepairedExamples.getOrPut(i) { Examples() }.add("「${span.surface}」 reading=${span.reading} parts=${span.furigana} :: $text")
                }
                auditSpan(span, m, raw = false, fullText = text)
            }
            val again = repaired.repairFurigana()
            if (again !== repaired) m.idempotenceFailures++
            if (again.spans.indices.any { again.spans[it].furigana != repaired.spans[it].furigana }) m.idempotenceFailures++

            // Hint projection.
            val hints = repaired.hintAnnotations()
            m.hints += hints.size
            for (h in hints) {
                val bad = when {
                    h.baseStart < 0 || h.baseEnd > text.length || h.baseStart >= h.baseEnd -> "offset_out_of_bounds"
                    h.hintText.isEmpty() || h.hintText.isBlank() || h.hintText == "*" -> "bad_hint_text"
                    h.hintText.any { !Kana.isKanaReadingChar(it) } -> "hint_non_kana"
                    !Kana.hasKanji(text.substring(h.baseStart, h.baseEnd)) -> "hint_on_non_kanji_base"
                    else -> null
                }
                if (bad != null) {
                    m.hintIssues.add(bad)
                    m.hintExamples.getOrPut(bad) { Examples() }.add("base=${h.baseStart}..${h.baseEnd} '${text.substring(h.baseStart.coerceAtLeast(0), h.baseEnd.coerceIn(0, text.length))}' hint='${h.hintText}' :: $text")
                }
            }
            // withFrontierHeld is render-time only; it must never alter text or span geometry.
            val held = repaired.withFrontierHeld()
            if (held.text != repaired.text || held.spans.size != repaired.spans.size ||
                held.spans.indices.any { held.spans[it].start != repaired.spans[it].start || held.spans[it].end != repaired.spans[it].end }
            ) {
                m.textMismatchAfterFrontier++
            }

            // Per-token reading pairs: furiganaPartsFor vs legacy splitFurigana.
            for (t in tokens) {
                val r = t.reading?.let(Deinflector::katakanaToHiragana) ?: continue
                if (r.isEmpty() || r == "*") continue
                m.tokenReadingPairs++
                val dp = m.dpTimings.time { furiganaPartsFor(t.surface, r) }
                val dpIss = FuriganaCheck.issues(t.surface, r, dp)
                if (dpIss.isNotEmpty()) {
                    m.dpIssues++
                    m.dpIssueExamples.add("「${t.surface}」/「$r」 -> $dp $dpIss")
                }
                if (Kana.hasKanji(t.surface)) {
                    m.tokenReadingPairsKanji++
                    // Whole-span fallback: one ruby part that is not an all-kanji surface.
                    if (dp.size == 1 && dp[0].reading == r && !t.surface.all(Kana::isKanji)) {
                        m.dpWholeSpanFallbacks++
                        m.dpFallbackExamples.add("「${t.surface}」/「$r」 (category=${t.category})")
                    }
                    val legacy = Deinflector.splitFurigana(t.surface, r)
                    val legacyText = legacy.joinToString("") { it.text }
                    val legacyRebuilt = legacy.joinToString("") { it.reading ?: it.text }
                    if (legacyText != t.surface || Kana.toHiragana(legacyRebuilt) != Kana.toHiragana(r)) {
                        m.legacyLossyPairs++
                        m.legacyLossyExamples.add("「${t.surface}」/「$r」 legacy=${legacy.map { "${it.text}[${it.reading ?: "-"}]" }} dp=${dp.map { "${it.text}[${it.reading ?: "-"}]" }}")
                    }
                }
            }
        }
        return m
    }

    private fun auditSpan(span: com.huabi.lens.language.AnnotatedSpan, m: AnnotationMetrics, raw: Boolean, fullText: String) {
        if (raw) {
            m.spans++
            m.rubyParts += span.furigana.size
            if (span.reading != null) m.spansWithReading++
            if (Kana.hasKanji(span.surface)) m.spansWithKanji++
            when {
                Kana.isAllKatakanaLike(span.surface) -> m.pureKatakanaSpans++
                Kana.isAllHiraganaLike(span.surface) -> m.pureKanaSpans++
                span.surface.isNotEmpty() && span.surface.all(Kana::isKanji) -> m.allKanjiSpans++
                Kana.hasKanji(span.surface) -> m.mixedScriptSpans++
            }
            val r = span.reading
            if (r != null && Kana.hasKanji(span.surface)) {
                val nonKana = r.filterNot(Kana::isKanaReadingChar)
                if (nonKana.isNotEmpty()) {
                    m.nonKanaReadingSpans++
                    for (c in nonKana.toSet()) {
                        m.readingNonKanaOnKanjiSpans.add(c.toString())
                        m.readingNonKanaExamples.getOrPut(c.toString()) { Examples() }
                            .add("「${span.surface}」 reading=「$r」 :: ${fullText.take(120)}")
                    }
                }
            }
            if (span.tokenReading != null && span.reading != null && span.tokenReading != span.reading) {
                m.tokenReadingMismatch++
                m.tokenReadingMismatchExamples.add("「${span.surface}」 reading=${span.reading} tokenReading=${span.tokenReading}")
            }
        } else {
            // Fallback / audio-only reading stats describe the FINAL (repaired) annotation only.
            if (FuriganaCheck.isWholeSpanFallback(span.surface, span.reading, span.furigana)) {
                m.fallbackRubySpans++
                val kind = FuriganaCheck.fallbackKind(span.surface)
                m.fallbackRubyKinds.add(kind)
                m.fallbackRubyExamples.getOrPut(kind) { Examples() }
                    .add("「${span.surface}」/「${span.reading}」 :: ${fullText.take(110)}")
            }
            val audioKind = FuriganaCheck.audioReadingKind(span.surface, span.reading)
            if (audioKind != null) {
                m.audioReadingKinds.add(audioKind)
                m.audioReadingExamples.getOrPut(audioKind) { Examples() }
                    .add("「${span.surface}」 reading=「${span.reading}」 :: ${fullText.take(110)}")
            }
        }
    }

    /** Verifies FULL-tier tiling: spans start at 0, abut, end at text.length and surface is the exact slice. */
    fun checkTiling(text: String, ann: SentenceAnnotation, m: AnnotationMetrics) {
        if (text.isEmpty()) {
            if (ann.spans.isNotEmpty()) m.tilingViolation("spans_on_empty_text", text)
            return
        }
        if (ann.spans.isEmpty()) { m.tilingViolation("no_spans", text.take(160)); return }
        var cursor = 0
        for (s in ann.spans) {
            if (s.start != cursor) m.tilingViolation("not_contiguous", "expected $cursor got ${s.start} :: ${text.take(120)}")
            if (s.end <= s.start) m.tilingViolation("empty_span", text.take(120))
            if (s.end > text.length) { m.tilingViolation("span_past_end", text.take(120)); break }
            if (s.start < 0 || s.start >= s.end || s.end > text.length) continue
            if (s.surface != text.substring(s.start, s.end)) m.tilingViolation("surface_not_slice", "「${s.surface}」 vs 「${text.substring(s.start, s.end)}」 :: ${text.take(120)}")
            cursor = s.end
        }
        if (cursor != text.length) m.tilingViolation("spans_do_not_reach_end", "cursor=$cursor len=${text.length} :: ${text.take(120)}")
    }

    /** Additional checks after repair: no ruby on pure kana / katakana and lossless reconstruction on every span. */
    fun finalSpanViolations(text: String, ann: SentenceAnnotation): List<String> {
        val out = ArrayList<String>()
        for (s in ann.spans) {
            for (i in FuriganaCheck.issues(s.surface, s.reading, s.furigana)) out.add("${i}@${s.surface}")
        }
        return out
    }
}

// ── Deinflection ────────────────────────────────────────────────────────────

class DeinflectionMetrics {
    var tokensTotal = 0L
    var contentStems = 0L
    var contentBaseForm = 0L
    var contentInflected = 0L
    var auxTokens = 0L
    var auxInflected = 0L

    // Content stems (VERB / ADJ_I / ADJ_NA) whose surface differs from the lemma.
    var tokenAloneJiten = 0L
    var tokenAloneYomi = 0L
    var tokenAloneEither = 0L
    var foldedRunJiten = 0L
    var foldedRunYomi = 0L
    var foldedRunEither = 0L
    var foldedRunBoth = 0L
    var foldedRunRescuedByGlue = 0L
    var foldJitenOnly = 0L
    var foldYomiOnly = 0L
    var foldNeither = 0L
    var foldYomiMissJitenHit = 0L
    var foldJitenMissYomiHit = 0L
    val yomiMissJitenHitGlued = HashMap<String, Long>()
    val jitenMissYomiHitGlued = HashMap<String, Long>()
    val foldTotalByCategory = Counts<String>()
    val foldHitByCategory = Counts<String>()
    val foldJitenByCategory = Counts<String>()
    val foldYomiByCategory = Counts<String>()
    val rescuedByGlueByConjType = Counts<String>()
    val missesByCategory = Counts<String>()
    val missesByConjType = Counts<String>()
    val missesBySurface = Counts<String>()
    val jitenMissBySurface = Counts<String>()
    val yomiMissBySurface = Counts<String>()
    val missesNeither = ArrayList<MissExample>()
    // Auxiliary morphemes are glue, not lookup words; reported separately.
    var auxJiten = 0L
    var auxYomi = 0L
    var auxEither = 0L

    class SurfaceEval(
        val jitenTexts: Set<String>, val yomiTexts: Set<String>,
        val jitenForms: Int, val yomiCount: Int, val emptyJitenForms: Int,
    )

    val surfaces = HashMap<String, SurfaceEval>()
    var distinctSurfaceCount = 0
    var distinctGlueRunSurfaces = 0

    var jitenInvariantViolations = 0L
    var yomiInvariantViolations = 0L
    val jitenViolationKinds = Counts<String>()
    val yomiViolationKinds = Counts<String>()
    val jitenViolationExamples = HashMap<String, Examples>()
    val yomiViolationExamples = HashMap<String, Examples>()
    var jitenFormsTotal = 0L
    var jitenEmptyTextForms = 0L
    val jitenEmptyTextExamples = Examples()
    var yomiCandidatesTotal = 0L

    var analyzerInvocations = 0L
    var analyzerNonConjNonEmpty = 0L
    var analyzerDeterminismFailures = 0L
    val analyzerTagSequences = Counts<String>()
    val analyzerIssueExamples = Examples()

    val jitenTiming = Timing()
    val yomiTiming = Timing()
    val analyzerTiming = Timing()

    data class MissExample(
        val surface: String, val dictionaryForm: String, val normalizedForm: String,
        val category: String, val conjType: String?, val inflectionForm: String?, val context: String,
    )

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "tokens_total" to tokensTotal,
        "content_stems" to contentStems,
        "content_base_form_not_inflected" to contentBaseForm,
        "content_inflected_tokens" to contentInflected,
        "aux_tokens" to auxTokens,
        "aux_inflected_tokens" to auxInflected,
        "token_alone_jiten_hits" to tokenAloneJiten,
        "token_alone_yomi_hits" to tokenAloneYomi,
        "token_alone_either_hits" to tokenAloneEither,
        "token_alone_either_hit_rate" to rate(tokenAloneEither, contentInflected),
        "folded_run_jiten_hits" to foldedRunJiten,
        "folded_run_yomi_hits" to foldedRunYomi,
        "folded_run_either_hits" to foldedRunEither,
        "folded_run_either_hit_rate" to rate(foldedRunEither, contentInflected),
        "folded_run_jiten_hit_rate" to rate(foldedRunJiten, contentInflected),
        "folded_run_yomi_hit_rate" to rate(foldedRunYomi, contentInflected),
        "folded_run_both" to foldedRunBoth,
        "folded_run_jiten_only" to foldJitenOnly,
        "folded_run_yomi_only" to foldYomiOnly,
        "folded_run_neither" to foldNeither,
        "folded_run_neither_rate" to rate(foldNeither, contentInflected),
        "folded_run_rescued_by_glue" to foldedRunRescuedByGlue,
        "folded_run_yomi_miss_jiten_hit" to foldYomiMissJitenHit,
        "folded_run_jiten_miss_yomi_hit" to foldJitenMissYomiHit,
        "yomi_miss_jiten_hit_glued_top40" to yomiMissJitenHitGlued.entries.sortedByDescending { it.value }.take(40).map { "${it.key} x${it.value}" },
        "jiten_miss_yomi_hit_glued_top40" to jitenMissYomiHitGlued.entries.sortedByDescending { it.value }.take(40).map { "${it.key} x${it.value}" },
        "rescued_by_glue_by_conjugation_type" to rescuedByGlueByConjType.top(20).map { "${it.first}=${it.second}" },
        "folded_run_hit_rate_by_category" to foldTotalByCategory.allSorted().associate { (cat, total) ->
            cat to linkedMapOf(
                "total" to total, "either_hits" to foldHitByCategory.get(cat),
                "either_rate" to rate(foldHitByCategory.get(cat), total),
                "jiten_hits" to foldJitenByCategory.get(cat), "yomi_hits" to foldYomiByCategory.get(cat),
            )
        },
        "distinct_surfaces_evaluated" to distinctSurfaceCount,
        "distinct_glue_run_surfaces" to distinctGlueRunSurfaces,
        "misses_by_category" to missesByCategory.asMap(),
        "misses_by_conjugation_type_top30" to missesByConjType.top(30).map { "${it.first}=${it.second}" },
        "misses_by_surface_top40" to missesBySurface.top(40).map { "${it.first}=${it.second}" },
        "jiten_misses_by_surface_top30" to jitenMissBySurface.top(30).map { "${it.first}=${it.second}" },
        "yomi_misses_by_surface_top30" to yomiMissBySurface.top(30).map { "${it.first}=${it.second}" },
        "aux_inflected_jiten_hits" to auxJiten,
        "aux_inflected_yomi_hits" to auxYomi,
        "aux_inflected_either_hits" to auxEither,
        "aux_inflected_either_hit_rate" to rate(auxEither, auxInflected),
        "jiten_forms_total" to jitenFormsTotal,
        "jiten_empty_text_forms" to jitenEmptyTextForms,
        "jiten_empty_text_examples" to jitenEmptyTextExamples.items,
        "yomi_candidates_total" to yomiCandidatesTotal,
        "jiten_invariant_violations" to jitenInvariantViolations,
        "jiten_violation_kinds" to jitenViolationKinds.asMap(),
        "jiten_violation_examples" to jitenViolationExamples.mapValues { it.value.items },
        "yomi_invariant_violations" to yomiInvariantViolations,
        "yomi_violation_kinds" to yomiViolationKinds.asMap(),
        "yomi_violation_examples" to yomiViolationExamples.mapValues { it.value.items },
        "analyzer_non_conjugating_non_empty" to analyzerNonConjNonEmpty,
        "analyzer_determinism_failures" to analyzerDeterminismFailures,
        "analyzer_tag_sequences_top25" to analyzerTagSequences.top(25).map { "${it.first}=${it.second}" },
        "analyzer_issue_examples" to analyzerIssueExamples.items,
        "miss_examples_neither" to missesNeither.take(80).map {
            "${it.surface} (df=${it.dictionaryForm}, nf=${it.normalizedForm}, ${it.category} ${it.conjType ?: "-"} ${it.inflectionForm ?: "-"}) in ${it.context.take(100)}"
        },
        "timing_jiten" to jitenTiming.summary(),
        "timing_yomi" to yomiTiming.summary(),
        "timing_analyzer" to analyzerTiming.summary(),
    )

    private fun rate(a: Long, b: Long): Double = if (b == 0L) 0.0 else round3(a.toDouble() / b)
}

object DeinflectionAnalysis {
    private fun isGlueChain(tokens: List<JaToken>, start: Int): List<JaToken> {
        // Glue morphemes folded after a conjugating stem: particles/auxiliaries,
        // plus aux-capable verbs right after て/で (いる, しまう, おく, みる, ...).
        val out = ArrayList<JaToken>()
        var sawTe = false
        var j = start
        while (j < tokens.size && out.size < 6) {
            val g = tokens[j]
            if (g.category.isConjugationGlue) {
                out.add(g)
                if (g.dictionaryForm == "て" || g.dictionaryForm == "で" || g.surface == "て" || g.surface == "で") sawTe = true
                j++
                continue
            }
            if (sawTe && g.category == JaCategory.VERB && g.isAuxiliaryCapable) {
                out.add(g)
                sawTe = false
                j++
                continue
            }
            break
        }
        return out
    }

    fun run(
        ctx: Context,
        sentences: List<CorpusSentence>,
        tokensFor: (String) -> List<JaToken>,
        m: DeinflectionMetrics = DeinflectionMetrics(),
        maxSentences: Int = Int.MAX_VALUE,
    ): DeinflectionMetrics {
        val jiten = JitenDeconjugator.instance(ctx)
        var n = 0
        for (s in sentences) {
            if (n++ >= maxSentences) break
            val tokens = tokensFor(s.ja)
            for ((i, t) in tokens.withIndex()) {
                m.tokensTotal++
                if (!t.category.startsConjugation && t.category != JaCategory.AUX) {
                    val tags = m.analyzerTiming.time { com.huabi.lens.dictionary.JapaneseInflectionAnalyzer.analyze(t, emptyList(), null) }
                    if (tags.isNotEmpty()) {
                        m.analyzerNonConjNonEmpty++
                        if (m.analyzerIssueExamples.items.size < 8) m.analyzerIssueExamples.add("non-conjugating ${t.surface}/${t.category} -> ${tags.map { it.key }}")
                    }
                    continue
                }

                // JapaneseInflectionAnalyzer is pure: check determinism on empty glue,
                // record the tag sequences for bare stems and for stem + glue run.
                if (t.category.startsConjugation) {
                    val tags0 = m.analyzerTiming.time {
                        com.huabi.lens.dictionary.JapaneseInflectionAnalyzer.analyze(t, emptyList(), t.dictionaryForm)
                    }
                    val tags0b = com.huabi.lens.dictionary.JapaneseInflectionAnalyzer.analyze(t, emptyList(), t.dictionaryForm)
                    if (tags0 != tags0b) m.analyzerDeterminismFailures++
                    m.analyzerTagSequences.add(tags0.joinToString("+") { it.key }.ifEmpty { "(base)" })
                    val glue = isGlueChain(tokens, i + 1)
                    if (glue.isNotEmpty()) {
                        val tagsG = m.analyzerTiming.time {
                            com.huabi.lens.dictionary.JapaneseInflectionAnalyzer.analyze(t, glue, null)
                        }
                        m.analyzerTagSequences.add(tagsG.joinToString("+") { it.key }.ifEmpty { "(base)" })
                    }
                }

                if (t.category == JaCategory.AUX) {
                    m.auxTokens++
                    if (t.surface == t.dictionaryForm) continue
                    m.auxInflected++
                    val expected = linkedSetOf(t.dictionaryForm, t.normalizedForm).filter { it.isNotEmpty() && it != t.surface }
                    if (expected.isEmpty()) continue
                    val ev = evaluate(jiten, t.surface, m)
                    val jh = expected.any { it in ev.jitenTexts }
                    val yh = expected.any { it in ev.yomiTexts }
                    if (jh) m.auxJiten++
                    if (yh) m.auxYomi++
                    if (jh || yh) m.auxEither++
                    continue
                }

                // Content stems: VERB, ADJ_I, ADJ_NA.
                m.contentStems++
                val expected = linkedSetOf(t.dictionaryForm, t.normalizedForm).filter { it.isNotEmpty() }
                if (t.surface == t.dictionaryForm || t.surface == t.normalizedForm) {
                    m.contentBaseForm++
                    continue
                }
                m.contentInflected++
                val alone = evaluate(jiten, t.surface, m)
                val aloneJ = expected.any { it in alone.jitenTexts }
                val aloneY = expected.any { it in alone.yomiTexts }
                if (aloneJ) m.tokenAloneJiten++
                if (aloneY) m.tokenAloneYomi++
                if (aloneJ || aloneY) m.tokenAloneEither++

                // Stem + following glue-run prefixes (what a folded lookup span can be).
                val glue = isGlueChain(tokens, i + 1)
                var jH = aloneJ
                var yH = aloneY
                var jitenHitSurface: String? = if (aloneJ) t.surface else null
                var yomiHitSurface: String? = if (aloneY) t.surface else null
                val sb = StringBuilder(t.surface)
                if (glue.isNotEmpty()) {
                    for (g in glue) {
                        sb.append(g.surface)
                        if (sb.length > 24) break
                        val ev = evaluate(jiten, sb.toString(), m)
                        if (expected.any { it in ev.jitenTexts }) { jH = true; if (jitenHitSurface == null) jitenHitSurface = sb.toString() }
                        if (expected.any { it in ev.yomiTexts }) { yH = true; if (yomiHitSurface == null) yomiHitSurface = sb.toString() }
                    }
                }
                val baseHit = expected.firstOrNull { it in evaluate(jiten, jitenHitSurface ?: t.surface, m).jitenTexts || it in evaluate(jiten, yomiHitSurface ?: t.surface, m).yomiTexts } ?: expected.first()
                if (jH && !yH) {
                    m.foldYomiMissJitenHit++
                    if (jitenHitSurface != null && jitenHitSurface.length > t.surface.length) {
                        val key = "'$jitenHitSurface' -> '$baseHit' [${t.category}/${t.conjugationType ?: "-"}/${t.inflectionForm ?: "-"}]"
                        m.yomiMissJitenHitGlued[key] = (m.yomiMissJitenHitGlued[key] ?: 0L) + 1
                    }
                }
                if (!jH && yH) {
                    m.foldJitenMissYomiHit++
                    if (yomiHitSurface != null && yomiHitSurface.length > t.surface.length) {
                        val key = "'$yomiHitSurface' -> '$baseHit' [${t.category}/${t.conjugationType ?: "-"}/${t.inflectionForm ?: "-"}]"
                        m.jitenMissYomiHitGlued[key] = (m.jitenMissYomiHitGlued[key] ?: 0L) + 1
                    }
                }
                m.foldTotalByCategory.add(t.category.name)
                if (jH) { m.foldedRunJiten++; m.foldJitenByCategory.add(t.category.name) }
                if (yH) { m.foldedRunYomi++; m.foldYomiByCategory.add(t.category.name) }
                if (jH || yH) { m.foldedRunEither++; m.foldHitByCategory.add(t.category.name) }
                if (jH && yH) m.foldedRunBoth++ else if (jH) m.foldJitenOnly++ else if (yH) m.foldYomiOnly++
                if ((jH || yH) && !(aloneJ || aloneY)) {
                    m.foldedRunRescuedByGlue++
                    m.rescuedByGlueByConjType.add("${t.category}/${t.conjugationType ?: "-"}/${t.inflectionForm ?: "-"}")
                }
                if (!jH) m.jitenMissBySurface.add(t.surface)
                if (!yH) m.yomiMissBySurface.add(t.surface)
                if (!jH && !yH) {
                    m.foldNeither++
                    m.missesByCategory.add(t.category.name)
                    m.missesByConjType.add("${t.category}/${t.conjugationType ?: "-"}/${t.inflectionForm ?: "-"}")
                    m.missesBySurface.add(t.surface)
                    if (m.missesNeither.size < 400) {
                        m.missesNeither.add(DeinflectionMetrics.MissExample(
                            t.surface, t.dictionaryForm, t.normalizedForm, t.category.name,
                            t.conjugationType, t.inflectionForm, s.ja,
                        ))
                    }
                }
            }
        }
        m.distinctSurfaceCount = m.surfaces.size
        return m
    }

    /** Cached evaluation of one candidate surface by both deinflectors, with invariant checks. */
    private fun evaluate(jiten: JitenDeconjugator, surface: String, m: DeinflectionMetrics): DeinflectionMetrics.SurfaceEval {
        m.surfaces[surface]?.let { return it }
        val jf = m.jitenTiming.time { jiten.deconjugate(surface) }
        m.jitenFormsTotal += jf.size
        val emptyForms = jf.count { it.text.isEmpty() }
        if (emptyForms > 0) {
            m.jitenEmptyTextForms += emptyForms
            m.jitenEmptyTextExamples.add("'$surface' -> ${jf.filter { it.text.isEmpty() }.take(2).map { it.process }}")
        }
        if (jf.isEmpty()) {
            m.jitenInvariantViolations++
            m.jitenViolationKinds.add("empty_result_for_nonempty_input")
            m.jitenViolationExamples.getOrPut("empty_result_for_nonempty_input") { Examples() }.add("'$surface'")
        } else {
            if (jf.first().text != surface) {
                m.jitenInvariantViolations++
                m.jitenViolationKinds.add("identity_not_first")
                m.jitenViolationExamples.getOrPut("identity_not_first") { Examples() }.add("'$surface' first='${jf.first().text}'")
            }
            for (f in jf) {
                if (f.process.any { it.isEmpty() }) {
                    m.jitenInvariantViolations++
                    m.jitenViolationKinds.add("empty_process_entry")
                    m.jitenViolationExamples.getOrPut("empty_process_entry") { Examples() }.add("'$surface' -> text='${f.text}' process=${f.process}")
                }
            }
        }

        val yc = m.yomiTiming.time { JapaneseDeinflector.candidates(surface) }
        m.yomiCandidatesTotal += yc.size
        val invalid = ArrayList<String>()
        val seen = HashSet<Pair<String, Int>>()
        for (c in yc) {
            if (c.text.isEmpty()) invalid.add("empty_text")
            if (c.text == surface) invalid.add("identity_candidate")
            if (c.transformKeys.isEmpty()) invalid.add("empty_transform_keys")
            if (!seen.add(c.text to c.conditions)) invalid.add("duplicate_text_and_conditions")
        }
        if (invalid.isNotEmpty()) {
            m.yomiInvariantViolations++
            for (k in invalid.distinct()) {
                m.yomiViolationKinds.add(k)
                m.yomiViolationExamples.getOrPut(k) { Examples() }.add("'$surface' ${yc.take(5).map { "${it.text}:${it.transformKeys}" }}")
            }
        }
        val ev = DeinflectionMetrics.SurfaceEval(
            jitenTexts = jf.mapTo(HashSet()) { it.text },
            yomiTexts = yc.mapTo(HashSet()) { it.text },
            jitenForms = jf.size,
            yomiCount = yc.size,
            emptyJitenForms = emptyForms,
        )
        m.surfaces[surface] = ev
        return ev
    }
}

// ── Full JapaneseEngine (FULL depth, dictionary-resolved) ───────────────────

class EngineMetrics {
    var status = "not_run"
    var error: String? = null
    var sentences = 0L
    var spans = 0L
    var resolvedSpans = 0L
    var unresolvedLookupSpans = 0L
    var spansWithInflections = 0L
    var spansWithRuby = 0L
    var rubyParts = 0L
    val inflections = Counts<String>()
    val tokenCategories = Counts<String>()
    val topLookupForms = Counts<String>()
    val tilingViolations = Counts<String>()
    val tilingExamples = HashMap<String, Examples>()
    val spanIssues = Counts<String>()
    val spanIssuesExamples = HashMap<String, Examples>()
    val tokenizeIssues = Counts<String>()
    val tokenizeExamples = HashMap<String, Examples>()
    val boxIssues = Counts<String>()
    val boxExamples = HashMap<String, Examples>()
    val spokenIssues = Counts<String>()
    val spokenExamples = HashMap<String, Examples>()
    var spokenMismatch = 0L
    var tokenizeVsFullMismatch = 0L
    val tokenizeVsFullExamples = Examples()
    val timingsFull = Timing()
    val timingsTokenize = Timing()
    val timingsBoxes = Timing()
    val timingsSpoken = Timing()
    val boxCounts = ArrayList<Int>()
    val tokenCounts = ArrayList<Int>()
    var fallbackRubySpans = 0L
    val fallbackRubyKinds = Counts<String>()
    val fallbackRubyExamples = HashMap<String, Examples>()
    val audioReadingKinds = Counts<String>()
    val audioReadingExamples = HashMap<String, Examples>()
    var punctuationSpokenAloud = 0L
    var punctuationKanaSpokenAloud = 0L
    val punctuationSpokenExamples = Examples()

    fun issue(map: MutableMap<String, Examples>, counts: Counts<String>, kind: String, example: String) {
        counts.add(kind)
        map.getOrPut(kind) { Examples() }.add(example)
    }

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "status" to status,
        "error" to error,
        "sentences" to sentences,
        "spans" to spans,
        "resolved_spans" to resolvedSpans,
        "unresolved_lookup_spans" to unresolvedLookupSpans,
        "resolved_rate" to if (spans > 0) round3(resolvedSpans.toDouble() / spans) else 0.0,
        "spans_with_inflections" to spansWithInflections,
        "spans_with_ruby" to spansWithRuby,
        "ruby_parts" to rubyParts,
        "whole_span_fallback_ruby_spans" to fallbackRubySpans,
        "whole_span_fallback_ruby_kinds" to fallbackRubyKinds.asMap(),
        "whole_span_fallback_ruby_examples" to fallbackRubyExamples.mapValues { it.value.items },
        "non_kanji_reading_differs_kinds" to audioReadingKinds.asMap(),
        "non_kanji_reading_differs_examples" to audioReadingExamples.mapValues { it.value.items },
        "punctuation_read_aloud_spans" to punctuationSpokenAloud,
        "punctuation_kana_read_aloud_spans" to punctuationKanaSpokenAloud,
        "punctuation_read_aloud_examples" to punctuationSpokenExamples.items,
        "inflection_tags_top30" to inflections.top(30).map { "${it.first}=${it.second}" },
        "top_lookup_forms" to topLookupForms.top(30).map { "${it.first}=${it.second}" },
        "tiling_violations" to tilingViolations.asMap(),
        "tiling_examples" to tilingExamples.mapValues { it.value.items },
        "span_issues" to spanIssues.asMap(),
        "span_issue_examples" to spanIssuesExamples.mapValues { it.value.items },
        "tokenize_issues" to tokenizeIssues.asMap(),
        "tokenize_examples" to tokenizeExamples.mapValues { it.value.items },
        "box_issues" to boxIssues.asMap(),
        "box_examples" to boxExamples.mapValues { it.value.items },
        "spoken_issues" to spokenIssues.asMap(),
        "spoken_examples" to spokenExamples.mapValues { it.value.items },
        "spoken_mismatch_vs_annotation" to spokenMismatch,
        "tokenize_vs_full_mismatch" to tokenizeVsFullMismatch,
        "tokenize_vs_full_examples" to tokenizeVsFullExamples.items,
        "avg_boxes_per_sentence" to if (boxCounts.isEmpty()) 0.0 else round3(boxCounts.average()),
        "avg_tokens_per_sentence" to if (tokenCounts.isEmpty()) 0.0 else round3(tokenCounts.average()),
        "timing_annotate_full" to timingsFull.summary(),
        "timing_tokenize" to timingsTokenize.summary(),
        "timing_tokenize_for_boxes" to timingsBoxes.summary(),
        "timing_spoken_form" to timingsSpoken.summary(),
    )
}

object EngineAnalysis {
    /**
     * Installs [packDir] (the official ja-v5 pack contents: dict.sqlite,
     * manifest.json, tokenizer/system_core.dic) into Robolectric's app
     * noBackupFilesDir via symlink and runs the real [JapaneseEngine] API.
     */
    fun run(ctx: Context, sentences: List<CorpusSentence>, packDir: File, maxSentences: Int, m: EngineMetrics = EngineMetrics()): EngineMetrics {
        try {
            if (!File(packDir, "dict.sqlite").isFile || !File(packDir, "manifest.json").isFile) {
                m.status = "skipped"
                m.error = "pack dir lacks dict.sqlite/manifest.json: $packDir"
                return m
            }
            val root = File(ctx.noBackupFilesDir, "langpacks")
            root.mkdirs()
            val target = File(root, "ja")
            if (target.exists() || java.nio.file.Files.isSymbolicLink(target.toPath())) {
                java.nio.file.Files.deleteIfExists(target.toPath())
            }
            java.nio.file.Files.createSymbolicLink(target.toPath(), packDir.toPath())
            val engine = JapaneseEngine(ctx)
            try {
                val preload = runBlocking { engine.preload() }
                if (preload !is com.huabi.lens.language.PreloadResult.Success) {
                    m.status = "skipped"
                    m.error = "preload=$preload"
                    return m
                }
                m.status = "ok"
                val picked = pickDiverse(sentences, maxSentences)
                for (s in picked) {
                    val text = s.ja
                    val full = m.timingsFull.time { runBlocking { engine.annotate(text, AnnotationDepth.FULL) } }
                    m.sentences++
                    checkTilingEngine(text, full, m)
                    val symbolReadings = ArrayList<Pair<String, String>>()
                    for (span in full.spans) {
                        m.spans++
                        if (span.entryRef != null) m.resolvedSpans++
                        if (span.lookupForm != null && span.entryRef == null) m.unresolvedLookupSpans++
                        if (span.entryRef != null && span.lookupForm == null) {
                            m.issue(m.spanIssuesExamples, m.spanIssues, "entry_without_lookup_form", "「${span.surface}」 :: ${text.take(100)}")
                        }
                        if (span.lookupForm != null) m.topLookupForms.add(span.lookupForm)
                        if (span.inflections.isNotEmpty()) {
                            m.spansWithInflections++
                            for (tag in span.inflections) m.inflections.add(tag.key)
                        }
                        if (span.furigana.any { it.reading != null }) m.spansWithRuby++
                        m.rubyParts += span.furigana.size
                        for (issue in FuriganaCheck.issues(span.surface, span.reading, span.furigana)) {
                            m.issue(m.spanIssuesExamples, m.spanIssues, issue, "「${span.surface}」 reading=${span.reading} parts=${span.furigana} :: ${text.take(100)}")
                        }
                        if (span.reading != null && Kana.hasKanji(span.surface) && span.reading.any { !Kana.isKanaReadingChar(it) }) {
                            m.issue(m.spanIssuesExamples, m.spanIssues, "kanji_span_reading_non_kana", "「${span.surface}」 reading=「${span.reading}」 :: ${text.take(100)}")
                        }
                        if (FuriganaCheck.isWholeSpanFallback(span.surface, span.reading, span.furigana)) {
                            m.fallbackRubySpans++
                            val kind = FuriganaCheck.fallbackKind(span.surface)
                            m.fallbackRubyKinds.add(kind)
                            m.fallbackRubyExamples.getOrPut(kind) { Examples() }.add("「${span.surface}」/「${span.reading}」 :: ${text.take(100)}")
                        }
                        FuriganaCheck.audioReadingKind(span.surface, span.reading)?.let { kind ->
                            m.audioReadingKinds.add(kind)
                            m.audioReadingExamples.getOrPut(kind) { Examples() }.add("「${span.surface}」 reading=「${span.reading}」 :: ${text.take(100)}")
                            if (kind == "symbol_punctuation_reading") symbolReadings.add(span.surface to (span.reading ?: ""))
                        }
                    }
                    // Hint projection on FULL annotation.
                    val hints = full.hintAnnotations()
                    for (h in hints) {
                        if (h.baseStart < 0 || h.baseEnd > text.length || h.baseStart >= h.baseEnd || h.hintText.isEmpty() || h.hintText.any { !Kana.isKanaReadingChar(it) }) {
                            m.issue(m.spanIssuesExamples, m.spanIssues, "hint_invalid", "hint=${h.baseStart}..${h.baseEnd} '${h.hintText}' :: ${text.take(100)}")
                        }
                    }

                    val tokens = m.timingsTokenize.time { runBlocking { engine.tokenize(text) } }
                    m.tokenCounts.add(tokens.size)
                    for (t in tokens) {
                        if (t.surface.isEmpty() || t.lookupForm.isEmpty()) {
                            m.issue(m.tokenizeExamples, m.tokenizeIssues, "empty_field", "surface='${t.surface}' lookup='${t.lookupForm}' :: ${text.take(100)}")
                        }
                        if (t.reading != null && (t.reading.isEmpty() || t.reading.any { !Kana.isKanaReadingChar(it) })) {
                            m.issue(m.tokenizeExamples, m.tokenizeIssues, "bad_reading", "「${t.surface}」 reading='${t.reading}' :: ${text.take(100)}")
                        }
                    }
                    // tokenize() is documented as a projection of annotate(WORDS); compare to FULL's content spans.
                    val expectedTokens = full.spans.filter { it.lookupForm != null }.map {
                        listOf(it.surface, it.lookupForm, it.lookupHint ?: "", it.inflections.joinToString(",") { tag -> tag.key })
                    }
                    val gotTokens = tokens.map {
                        listOf(it.surface, it.lookupForm, it.reading ?: "", it.inflections.joinToString(",") { tag -> tag.key })
                    }
                    if (expectedTokens != gotTokens) {
                        m.tokenizeVsFullMismatch++
                        if (m.tokenizeVsFullExamples.items.size < 12) {
                            m.tokenizeVsFullExamples.add("$text\n    full=${expectedTokens.take(8)}\n    tok =${gotTokens.take(8)}")
                        }
                    }

                    val boxes = m.timingsBoxes.time { runBlocking { engine.tokenizeForBoxes(text) } }
                    m.boxCounts.add(boxes.size)
                    var cursor = 0
                    for (b in boxes) {
                        if (b.surface.isEmpty() || b.lookupForm.isEmpty()) {
                            m.issue(m.boxExamples, m.boxIssues, "empty_field", "surface='${b.surface}' lookup='${b.lookupForm}' :: ${text.take(100)}")
                        }
                        val at = text.indexOf(b.surface, cursor)
                        if (at < 0) {
                            val anywhere = text.indexOf(b.surface)
                            m.issue(m.boxExamples, m.boxIssues, if (anywhere >= 0) "box_out_of_order" else "box_surface_not_in_text", "「${b.surface}」 cursor=$cursor :: ${text.take(100)}")
                        } else {
                            cursor = at + b.surface.length
                        }
                    }

                    val spoken = m.timingsSpoken.time { runBlocking { engine.spokenForm(text, null) } }
                    if (text.isNotBlank() && (spoken.isBlank() || spoken == "*" || spoken.contains("*"))) {
                        m.issue(m.spokenExamples, m.spokenIssues, "blank_or_placeholder", "'$spoken' :: ${text.take(100)}")
                    }
                    // Mirror spokenForm's symbol-safe projection: symbols are
                    // spoken as written (never as their kana tokenizer name
                    // きごう), and spans whose reading carries that noise fall
                    // back to the surface.
                    val joined = full.spans.joinToString("") { s ->
                        val surf = s.surface
                        val reading = s.reading
                        when {
                            surf.isBlank() -> " "
                            surf.none { it.isLetterOrDigit() } -> surf
                            reading.isNullOrBlank() -> surf
                            reading.contains("きごう") || reading.contains("記号") -> surf
                            else -> reading
                        }
                    }
                    if (spoken != joined) {
                        m.spokenMismatch++
                        m.issue(m.spokenExamples, m.spokenIssues, "spoken_differs_from_annotation", "spoken='${spoken.take(80)}' joined='${joined.take(80)}' :: ${text.take(100)}")
                    }
                    for ((surface, reading) in symbolReadings) {
                        if (reading.isNotEmpty() && spoken.contains(reading)) {
                            m.punctuationSpokenAloud++
                            // Kana-named symbols (（ → きごう, ： → きごう, space/* → きごう) are the real TTS bug;
                            // ！→'!' / ？→'?' simply keep the punctuation character in the spoken string.
                            if (reading.any { Kana.isHiragana(it) || Kana.isKatakana(it) }) {
                                m.punctuationKanaSpokenAloud++
                                if (m.punctuationSpokenExamples.items.size < 12) {
                                    m.punctuationSpokenExamples.add("'$surface'→'$reading' spoken=「${spoken.take(90)}」 :: ${text.take(90)}")
                                }
                            }
                        }
                    }
                }
            } finally {
                engine.close()
            }
        } catch (t: Throwable) {
            m.status = if (m.sentences == 0L) "failed" else "partial_failure"
            m.error = "${t::class.java.simpleName}: ${t.message}"
        }
        return m
    }

    fun pickDiverse(sentences: List<CorpusSentence>, max: Int): List<CorpusSentence> {
        if (sentences.size <= max) return sentences
        val sorted = sentences.sortedWith(compareBy<CorpusSentence> { it.ja.length }.thenBy { it.id })
        val out = LinkedHashSet<CorpusSentence>()
        for (i in 0 until max) {
            val idx = ((i + 0.5) * sorted.size / max).toInt().coerceIn(0, sorted.size - 1)
            out.add(sorted[idx])
        }
        // Always include a few of the longest stress lines.
        for (s in sorted.takeLast(5)) out.add(s)
        return out.toList()
    }

    private fun checkTilingEngine(text: String, ann: SentenceAnnotation, m: EngineMetrics) {
        if (text.isEmpty()) return
        if (ann.spans.isEmpty()) { m.issue(m.tilingExamples, m.tilingViolations, "no_spans", text.take(120)); return }
        var cursor = 0
        for (s in ann.spans) {
            if (s.start != cursor) m.issue(m.tilingExamples, m.tilingViolations, "not_contiguous", "expected $cursor got ${s.start} :: ${text.take(120)}")
            if (s.end <= s.start) m.issue(m.tilingExamples, m.tilingViolations, "empty_span", text.take(120))
            if (s.end > text.length) { m.issue(m.tilingExamples, m.tilingViolations, "span_past_end", text.take(120)); break }
            if (s.start in 0 until s.end && s.end <= text.length && s.surface != text.substring(s.start, s.end)) {
                m.issue(m.tilingExamples, m.tilingViolations, "surface_not_slice", "「${s.surface}」 vs 「${text.substring(s.start, s.end)}」 :: ${text.take(120)}")
            }
            cursor = s.end
        }
        if (cursor != text.length) m.issue(m.tilingExamples, m.tilingViolations, "spans_do_not_reach_end", "cursor=$cursor len=${text.length} :: ${text.take(120)}")
    }
}
