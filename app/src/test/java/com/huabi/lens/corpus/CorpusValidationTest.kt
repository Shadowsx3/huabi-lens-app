package com.huabi.lens.corpus

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.dictionary.JaToken
import com.huabi.lens.language.JapaneseSentenceSplitter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Corpus-backed validation of the on-device Japanese analysis stack.
 *
 * The bundled sample ([CorpusPaths.sampleFile], ~14.5k Tatoeba + KFTT pairs,
 * CC BY 2.0 FR / CC BY-SA 3.0) always runs. Sections that need the real
 * Sudachi dictionary (tokenizer, annotation, deinflection, chunking, FULL
 * JapaneseEngine) run when the extracted ja-v5 validation pack is present
 * (`data/corpus/raw/ja-pack` or CORPUS_JA_PACK_DIR; see data/corpus/README.md)
 * and are skipped otherwise. Grammar matching runs when the huabi_core host
 * library is available (Gradle builds it for unit tests) and is skipped
 * otherwise.
 *
 * Known production gaps found by this harness are recorded (printed and
 * asserted only under CORPUS_STRICT=1); see docs/CORPUS_VALIDATION.md.
 */
@RunWith(RobolectricTestRunner::class)
class CorpusValidationTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private val sample: List<CorpusSentence> by lazy { CorpusLoader.loadSample() }
    private val packDir: File? get() = CorpusPaths.packDir()

    private fun strict(): Boolean =
        System.getenv("CORPUS_STRICT") == "1" || System.getProperty("corpus.strict") == "1"

    /** Deterministic subset that stays proportional to the full sample. */
    private fun subsetSentences(n: Int): List<CorpusSentence> = CorpusSampling.spread(sample, n)

    // ── Corpus shape ───────────────────────────────────────────────────────

    @Test
    fun sampleCorpusIsWellFormedAndCarriesLicences() {
        assertTrue("sample must hold at least 5,000 pairs, got ${sample.size}", sample.size >= 5000)
        assertTrue("sample must stay a compact test resource", sample.size <= 20_000)
        val bySource = sample.groupingBy { it.source }.eachCount()
        assertTrue("expected Tatoeba pairs, got $bySource", (bySource["tatoeba"] ?: 0) > 5000)
        assertTrue("expected KFTT pairs, got $bySource", (bySource["kftt"] ?: 0) > 1000)
        assertEquals("ids must be unique", sample.size, sample.map { it.id }.toSet().size)
        val jaRe = Regex("[\\u3040-\\u30ff\\u3400-\\u4dbf\\u4e00-\\u9fff]")
        val licences = mapOf("tatoeba" to "CC-BY-2.0-FR", "kftt" to "CC-BY-SA-3.0")
        for (s in sample) {
            assertTrue("id empty", s.id.isNotBlank())
            assertTrue("ja empty in ${s.id}", s.ja.isNotBlank())
            assertTrue("en empty in ${s.id}", s.en.isNotBlank())
            assertTrue("ja without Japanese in ${s.id}: ${s.ja}", jaRe.containsMatchIn(s.ja))
            assertEquals("licence for source ${s.source}", licences[s.source], s.license)
            assertFalse("tab in ${s.id}", s.ja.contains('\t') || s.en.contains('\t'))
            assertFalse("newline in ${s.id}", s.ja.contains('\n') || s.en.contains('\n'))
        }
        // Regression seeds discovered by the corpus run must stay in the sample.
        val ids = sample.mapTo(HashSet()) { it.id }
        for (seed in listOf(
            "tatoeba-5650422-9235208", "kftt-train-093038", "kftt-train-135850",
            "tatoeba-75392-328327", "kftt-train-274406", "tatoeba-10175931-8805057",
            "kftt-dev-000128", "tatoeba-4773-1349", "tatoeba-74089-329631", "kftt-dev-000000",
        )) {
            assertTrue("missing regression seed $seed", seed in ids)
        }
    }

    // ── Sentence splitting ────────────────────────────────────────────────

    @Test
    fun japaneseSentenceSplitterTilesAndBalancesQuotesOnSample() {
        val sp = SplitterAnalysis.run(sample)
        val ja = sp.japanese
        assertEquals("JapaneseSentenceSplitter invariant violations: ${ja.violationKinds.asMap()} ${ja.violationExamples}", 0L, ja.invariantViolations)
        assertEquals("splitter must not emit empty slices", 0L, ja.emptySlices)
        assertEquals("splitter must not split balanced quotes/brackets", 0L, ja.quoteSplitSentences)
        assertTrue("expected multi-slice sentences in the sample", ja.multiSliceSentences > 0)
        assertTrue("expected slices >= sentences", ja.slices >= ja.sentences)
    }

    @Test
    fun legacySplitterGapsOnSampleAreRecorded() {
        val sp = SplitterAnalysis.run(sample)
        println(
            "CORPUS splitter legacy gaps: news coverage=${sp.news.violationKinds.asMap()} " +
                "news quoteSplits=${sp.news.quoteSplitSentences} " +
                "reader quoteSplits=${sp.reader.quoteSplitSentences} " +
                "reader violations=${sp.reader.violationKinds.asMap()}"
        )
        // Both legacy splitters only trim/collapse whitespace, so with the recorded
        // exceptions they never drop non-whitespace characters or emit empty slices.
        assertEquals(0L, sp.reader.invariantViolations)
        assertEquals(0L, sp.reader.emptySlices)
        assertEquals(0L, sp.news.emptySlices)
        if (strict()) {
            assertEquals("NewsTextAnalyzer.splitSentences drops characters: ${sp.news.violationExamples.mapValues { it.value.items }}", 0L, sp.news.invariantViolations)
            assertEquals("NewsTextAnalyzer splits inside balanced brackets/quotes", 0L, sp.news.quoteSplitSentences)
            assertEquals("ReaderStudyText splits inside balanced brackets/quotes", 0L, sp.reader.quoteSplitSentences)
        }
    }

    // ── Tokenizer + annotation + furigana ─────────────────────────────────

    @Test
    fun tokenizerAnnotationAndFuriganaInvariantsOnSample() {
        val pack = packDir
        assumeTrue("Sudachi validation pack not present; skipping tokenizer corpus checks (set CORPUS_JA_PACK_DIR)", pack != null)
        val sentences = subsetSentences(4000)
        val raw = TokenizerAnalysis.createRawTokenizer(pack!!)
        val runner = TokenizerAnalysis.Runner(pack, raw)
        try {
            val tm = TokenizerMetrics()
            for (s in sentences) runner.analyze(s, tm)
            assertEquals("sanitized token invariant violations: ${tm.sanitizedViolationKinds.asMap()} ${tm.sanitizedViolationExamples.mapValues { it.value.items.take(2) }}", 0L, tm.sanitizedViolationKinds.total())
            assertEquals(0L, tm.sanitizedViolationKinds.total())
            assertTrue("tokens were produced", tm.tokensSanitized > 10_000)
            assertEquals("expected zero raw token drops on real prose", 0L, tm.rawTokensDroppedBySanitizer)

            val am = AnnotationMetrics()
            AnnotationAnalysis.runTokens(sentences, { text ->
                if (text.isEmpty()) emptyList() else com.huabi.lens.dictionary.SudachiJapaneseTokenizer.Provider.analyze(text)
            }, am)
            assertEquals("tiling violations: ${am.tilingViolations.asMap()} ${am.tilingExamples}", 0L, am.tilingViolations.total())
            assertTrue("spans were produced", am.spans > 10_000)
            // Hard ruby contract after repairFurigana: every issue except the known
            // non-kana comma inside grouped-number readings (e.g. 3,000万) must be zero.
            val hardAfter = am.spanIssuesRepaired.asMap().filterKeys { it != "ruby_reading_non_kana" }
            assertTrue("span issues after repair: $hardAfter examples=${am.spanIssuesRepairedExamples.filterKeys { it != "ruby_reading_non_kana" }}", hardAfter.values.all { it == 0L })
            assertEquals("repair must never change span readings", 0L, am.readingChangedByRepair)
            assertEquals("repairFurigana must be idempotent", 0L, am.idempotenceFailures)
            assertEquals("furiganaPartsFor hard issues", 0L, am.dpIssues)
            assertEquals("hint offsets/text must be valid except non-kana reading pass-through", 0L, am.hintIssues.asMap().filterKeys { it != "hint_non_kana" }.values.sum())
            assertTrue("legacy splitFurigana should be measurably lossy on the sample (the repair pass exists for it)", am.legacyLossyPairs > 0)
            println(
                "CORPUS tokenizer/annotation sample=${sentences.size}: spans=${am.spans} rawInconsistent=${am.rawInconsistentSpans} " +
                    "repaired=${am.repairedSpans} fallbackRuby=${am.fallbackRubySpans} ${am.fallbackRubyKinds.asMap()} " +
                    "audio=${am.audioReadingKinds.asMap()} afterRepair=${am.spanIssuesRepaired.asMap()}"
            )
            if (strict()) {
                assertEquals("non-kana readings in ruby (comma-grouped numbers)", 0L, am.spanIssuesRepaired.get("ruby_reading_non_kana"))
                assertEquals("hint texts must be kana", 0L, am.hintIssues.get("hint_non_kana"))
                assertEquals("whole-span fallback ruby over katakana (ヶ/ヵ)", 0L, am.fallbackRubyKinds.get("katakana_in_base"))
            }
        } finally {
            runner.close()
        }
    }

    @Test
    fun longInputChunkingInvariantsOnSample() {
        val pack = packDir
        assumeTrue("Sudachi validation pack not present; skipping chunking checks", pack != null)
        val raw = TokenizerAnalysis.createRawTokenizer(pack!!)
        val runner = TokenizerAnalysis.Runner(pack, raw)
        try {
            val result = ChunkingAnalysis.run(runner, raw, subsetSentences(3000))
            @Suppress("UNCHECKED_CAST")
            val cases = result["cases"] as List<Map<String, Any?>>
            assertEquals(3, cases.size)
            for (c in cases) {
                assertTrue("chunking $c", (c["chunks"] as Int) >= 2)
                assertTrue("chunk boundary invariants: ${c["label"]} ${c["invariant_violations"]}", (c["invariant_violations"] as List<*>).isEmpty())
                val label = c["label"] as String
                // Terminator-aligned chunks cut on sentence ends and are token-identical to a
                // single call. A hard split inside an unbroken 13k-char run can change Sudachi's
                // context and shift some tokens (reported, not asserted equal; see docs).
                if (label.startsWith("terminators")) {
                    assertEquals("chunked tokenization must match single-call tokenization for $label: ${c["diff_examples"]}", 0, c["token_diffs"])
                } else {
                    println("CORPUS chunking hard-split differences: $label tokenDiffs=${c["token_diffs"]} examples=${(c["diff_examples"] as List<*>).take(2)}")
                }
                assertTrue("hard split must not change a large fraction of tokens", (c["token_diffs"] as Int) < (c["tokens"] as Int))
            }
        } finally {
            runner.close()
        }
    }

    // ── Deinflection ──────────────────────────────────────────────────────

    @Test
    fun deinflectionAndInflectionAnalyzerInvariantsOnSample() {
        val pack = packDir
        assumeTrue("Sudachi validation pack not present; skipping deinflection checks", pack != null)
        val raw = TokenizerAnalysis.createRawTokenizer(pack!!)
        val runner = TokenizerAnalysis.Runner(pack, raw)
        try {
            val m = DeinflectionAnalysis.run(
                ctx, subsetSentences(2500),
                { text -> if (text.isEmpty()) emptyList() else com.huabi.lens.dictionary.SudachiJapaneseTokenizer.Provider.analyze(text) },
                DeinflectionMetrics(), 2500,
            )
            assertEquals("Jiten deconjugator invariant violations", 0L, m.jitenInvariantViolations)
            assertEquals("Yomitan deinflector invariant violations", 0L, m.yomiInvariantViolations)
            assertEquals("JapaneseInflectionAnalyzer must return no tags for non-conjugating tokens", 0L, m.analyzerNonConjNonEmpty)
            assertEquals("JapaneseInflectionAnalyzer must be deterministic", 0L, m.analyzerDeterminismFailures)
            assertTrue("expected inflected content stems, got ${m.contentInflected}", m.contentInflected > 2_000)
            val eitherRate = m.foldedRunEither.toDouble() / m.contentInflected
            assertTrue("stem+glue folded-run deinflection recall dropped to $eitherRate", eitherRate >= 0.97)
            val tokenAlone = m.tokenAloneEither.toDouble() / m.contentInflected
            assertTrue("token-alone recall sanity: $tokenAlone", tokenAlone >= 0.5)
            println(
                "CORPUS deinflection sample: inflected=${m.contentInflected} tokenAlone=$tokenAlone " +
                    "foldedRun=$eitherRate jitenOnly=${m.foldJitenOnly} yomiOnly=${m.foldYomiOnly} neither=${m.foldNeither} " +
                    "jitenMissYomiHit=${m.foldJitenMissYomiHit} yomiMissJitenHit=${m.foldYomiMissJitenHit}"
            )
        } finally {
            runner.close()
        }
    }

    // ── Full JapaneseEngine (FULL depth, dictionary-resolved) ──────────────

    @Test
    fun fullEngineEndToEndOnSample() {
        val pack = packDir
        assumeTrue("Sudachi/JMdict validation pack not present; skipping FULL JapaneseEngine checks", pack != null)
        assumeTrue("pack dir has no dict.sqlite/manifest.json", File(pack!!, "dict.sqlite").isFile && File(pack, "manifest.json").isFile)
        val m = EngineAnalysis.run(ctx, subsetSentences(600), pack, 150)
        assumeTrue("JapaneseEngine could not initialise: ${m.error}", m.status != "skipped" || m.sentences > 0)
        assertEquals("JapaneseEngine FULL run failed: ${m.error}", "ok", m.status)
        assertTrue("sentences annotated", m.sentences > 50)
        assertEquals("FULL annotation tiling violations: ${m.tilingExamples.mapValues { it.value.items.take(2) }}", 0L, m.tilingViolations.total())
        assertEquals("FULL span issues: ${m.spanIssuesExamples.mapValues { it.value.items.take(2) }}", 0L, m.spanIssues.total())
        assertEquals("spokenForm must equal the annotation's reading projection", 0L, m.spokenMismatch)
        assertEquals("tokenize() must equal FULL's content-span projection", 0L, m.tokenizeVsFullMismatch)
        assertEquals("tokenize() invariant issues", 0L, m.tokenizeIssues.total())
        assertEquals("tokenizeForBoxes() invariant issues", 0L, m.boxIssues.total())
        assertEquals("spokenForm() invariant issues", 0L, m.spokenIssues.total())
        assertTrue("resolved spans expected", m.resolvedSpans > 0)
        println(
            "CORPUS engine sample: sentences=${m.sentences} spans=${m.spans} resolved=${round3(m.resolvedRate())} " +
                "fallbackRuby=${m.fallbackRubySpans} ${m.fallbackRubyKinds.asMap()} " +
                "audio=${m.audioReadingKinds.asMap()} punctuationReadAloud=${m.punctuationSpokenAloud} (kanaNamed=${m.punctuationKanaSpokenAloud})"
        )
        if (strict()) {
            assertEquals("punctuation/space symbols must not be spoken as kana words", 0L, m.punctuationKanaSpokenAloud)
        }
    }

    // ── Grammar matching ──────────────────────────────────────────────────

    @Test
    fun grammarMatcherInvariantsOnSample() {
        val gm = GrammarAnalysis.probe(ctx)
        assumeTrue("huabi_core native matcher unavailable; skipping grammar corpus checks (${gm.error})", gm.status == "ok")
        val sentences = subsetSentences(2500)
        GrammarAnalysis.run(ctx, sentences, sentences.size, gm)
        assertEquals("grammar matcher failed mid-run: ${gm.error}", "ok", gm.status)
        assertTrue("expected hits", gm.totalHits > 0)
        assertEquals("cap violations: ${gm.capViolationExamples.items}", 0L, gm.capViolations)
        assertEquals("max-1/max-6/max-20 result must be a prefix-consistent ranking: ${gm.prefixViolationExamples.items}", 0L, gm.prefixViolations)
        assertEquals("duplicate grammar points in one sentence: ${gm.duplicateExamples.items}", 0L, gm.duplicateHits)
        assertEquals("bare case particles must never fire: ${gm.bareParticleExamples.items}", 0L, gm.bareParticleHits)
        assertEquals("malformed GrammarPoint fields: ${gm.invalidPointExamples.items}", 0L, gm.invalidPointFields)
        val flaggedTotal = gm.fpAudits.values.sumOf { it.rules.total() }
        val flaggedPatterns = gm.fpAudits.values.filter { it.rules.total() > 0 }.sortedByDescending { it.rules.total() }
        println(
            "CORPUS grammar sample=${gm.sentences}: hits=${gm.totalHits} flaggedHeuristicFPs=$flaggedTotal across ${flaggedPatterns.size} patterns; " +
                flaggedPatterns.take(10).joinToString("; ") { "${it.pattern} ${it.rules.total()}/${it.hits}" }
        )
        if (strict()) {
            assertEquals("heuristic false-positive audit must be clean: ${flaggedPatterns.take(12).joinToString { "${it.pattern}=${it.rules.asMap()}" }}", 0L, flaggedTotal)
        }
    }

    /**
     * Single entry point that records the known production gaps found by the
     * sample run; under CORPUS_STRICT=1 it enforces the ones listed in
     * docs/CORPUS_VALIDATION.md.
     */
    @Test
    fun knownProductionGapsOnSample() {
        val sp = SplitterAnalysis.run(sample)
        val findings = linkedMapOf(
            "news_split_coverage_mismatch" to sp.news.invariantViolations,
            "news_split_inside_balanced_brackets" to sp.news.quoteSplitSentences,
            "reader_split_inside_balanced_brackets" to sp.reader.quoteSplitSentences,
            "japanese_splitter_violations" to sp.japanese.invariantViolations,
            "japanese_splitter_quote_splits" to sp.japanese.quoteSplitSentences,
        )
        println("CORPUS known gaps (sample): $findings")
        assertEquals("JapaneseSentenceSplitter must stay clean", 0L, sp.japanese.invariantViolations)
        assertEquals(0L, sp.japanese.quoteSplitSentences)
        if (strict()) {
            assertEquals("NewsTextAnalyzer drops non-whitespace characters", 0L, sp.news.invariantViolations)
            assertEquals(0L, sp.news.quoteSplitSentences)
            assertEquals(0L, sp.reader.quoteSplitSentences)
        }
    }
}

private fun EngineMetrics.resolvedRate(): Double = if (spans == 0L) 0.0 else resolvedSpans.toDouble() / spans
