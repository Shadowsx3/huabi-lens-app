package com.huabi.lens.corpus

import android.content.Context
import com.huabi.lens.grammar.GrammarDatabase
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Kotlin-side corpus shape stats (mirrors tools/corpus/build_corpus.py's stats.json). */
object CorpusStatsKt {
    fun compute(sentences: List<CorpusSentence>): Map<String, Any?> {
        val bySource = Counts<String>()
        val byLicense = Counts<String>()
        val histogram = linkedMapOf(
            "1-10" to 0L, "11-20" to 0L, "21-35" to 0L, "36-60" to 0L,
            "61-100" to 0L, "101-200" to 0L, "201-400" to 0L, "401-max" to 0L,
        )
        val lens = IntArray(sentences.size)
        for ((i, s) in sentences.withIndex()) {
            bySource.add(s.source)
            byLicense.add(s.license)
            val n = s.ja.length
            lens[i] = n
            val key = when {
                n <= 10 -> "1-10"
                n <= 20 -> "11-20"
                n <= 35 -> "21-35"
                n <= 60 -> "36-60"
                n <= 100 -> "61-100"
                n <= 200 -> "101-200"
                n <= 400 -> "201-400"
                else -> "401-max"
            }
            histogram[key] = histogram.getValue(key) + 1
        }
        lens.sort()
        fun pct(q: Double): Int = if (lens.isEmpty()) 0 else lens[((lens.size - 1) * q).toInt().coerceIn(0, lens.size - 1)]
        val ja = sentences.map { it.ja }
        val en = sentences.map { it.en }
        val uniqueJa = ja.toHashSet().size
        val uniqueEn = en.toHashSet().size
        return linkedMapOf(
            "sentences" to sentences.size,
            "unique_ja" to uniqueJa,
            "duplicate_ja_rows" to (sentences.size - uniqueJa),
            "unique_en" to uniqueEn,
            "by_source" to bySource.asMap(),
            "by_license" to byLicense.asMap(),
            "ja_chars" to linkedMapOf(
                "avg" to if (lens.isEmpty()) 0.0 else round3(lens.average()),
                "min" to (lens.firstOrNull() ?: 0), "p50" to pct(0.5), "p90" to pct(0.9), "p99" to pct(0.99),
                "max" to (lens.lastOrNull() ?: 0),
            ),
            "en_chars" to linkedMapOf(
                "avg" to if (en.isEmpty()) 0.0 else round3(en.map { it.length }.average()),
                "min" to (en.minOfOrNull { it.length } ?: 0),
                "max" to (en.maxOfOrNull { it.length } ?: 0),
            ),
            "ja_length_histogram" to histogram,
            "ja_sentences_with_kana" to ja.count { s -> s.any { Kana.isHiragana(it) || Kana.isKatakana(it) } },
            "ja_sentences_with_quotes" to ja.count { s -> s.any { it in "「」『』\"“”" } },
            "ja_sentences_with_ascii_letters" to ja.count { s -> s.any { it in 'A'..'Z' || it in 'a'..'z' } },
            "ja_sentences_with_surrogate_pairs" to ja.count { s -> s.any { Character.isSurrogate(it) } },
            "longest_sentences" to sentences.sortedByDescending { it.ja.length }.take(5).map {
                linkedMapOf("id" to it.id, "chars" to it.ja.length, "ja" to it.ja.take(220), "en" to it.en.take(160))
            },
        )
    }
}

data class RunOptions(
    val label: String = "sample",
    val maxSentences: Int = CorpusPaths.maxSentences(),
    val maxGrammar: Int = CorpusPaths.grammarMaxSentences(),
    val maxEngine: Int = CorpusPaths.engineMaxSentences(),
    val maxDeinflect: Int = envInt("CORPUS_DEINFLECT_MAX", 12_000),
    val runSplitters: Boolean = true,
    val runLinguistic: Boolean = true,
    val runGrammar: Boolean = true,
    val runEngine: Boolean = true,
    val writeFiles: Boolean = true,
) {
    companion object {
        fun envInt(name: String, default: Int): Int =
            System.getenv(name)?.toIntOrNull()?.takeIf { it > 0 } ?: default
    }
}

object CorpusReport {
    fun isoNow(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    fun run(ctx: Context, corpusFile: File, sentences: List<CorpusSentence>, opts: RunOptions): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        val t0 = System.nanoTime()
        out["meta"] = linkedMapOf(
            "generated_at_utc" to isoNow(),
            "label" to opts.label,
            "corpus_file" to corpusFile.absolutePath,
            "corpus_bytes" to corpusFile.length(),
            "sentences_loaded" to sentences.size,
            "limits" to linkedMapOf(
                "max_sentences" to opts.maxSentences,
                "max_grammar" to opts.maxGrammar,
                "max_engine" to opts.maxEngine,
                "max_deinflect" to opts.maxDeinflect,
                "run_splitters" to opts.runSplitters,
                "run_linguistic" to opts.runLinguistic,
                "run_grammar" to opts.runGrammar,
                "run_engine" to opts.runEngine,
            ),
            "java" to System.getProperty("java.version"),
            "os" to System.getProperty("os.name"),
        )
        out["corpus_stats"] = CorpusStatsKt.compute(sentences)

        if (opts.runSplitters) {
            val t = System.nanoTime()
            val sp = SplitterAnalysis.run(sentences)
            out["splitters"] = linkedMapOf(
                "wall_ms" to round3((System.nanoTime() - t) / 1e6),
                "japanese" to sp.japanese.toMap(),
                "news" to sp.news.toMap(),
                "reader" to sp.reader.toMap(),
                "slice_count_differences" to sp.sliceCountDifferences,
                "news_vs_japanese_examples" to sp.comparisonExamples,
            )
        }

        val packDir = CorpusPaths.packDir()
        out["pack"] = linkedMapOf(
            "available" to (packDir != null),
            "dir" to (packDir?.absolutePath ?: ""),
            "has_tokenizer_dict" to (packDir?.let { CorpusPaths.hasTokenizerDict(it) } ?: false),
            "has_jmdict_pack" to (packDir != null && File(packDir, "dict.sqlite").isFile && File(packDir, "manifest.json").isFile),
        )

        if (opts.runLinguistic) {
            if (packDir == null) {
                out["tokenizer"] = linkedMapOf("status" to "skipped", "reason" to "Sudachi dictionary not found (set CORPUS_JA_PACK_DIR or run tools/corpus/fetch_validation_pack.sh)")
                out["annotation"] = linkedMapOf("status" to "skipped", "reason" to "Sudachi dictionary not found")
                out["chunking"] = linkedMapOf("status" to "skipped", "reason" to "Sudachi dictionary not found")
                out["deinflection"] = linkedMapOf("status" to "skipped", "reason" to "Sudachi dictionary not found")
            } else {
                val raw = TokenizerAnalysis.createRawTokenizer(packDir)
                val runner = TokenizerAnalysis.Runner(packDir, raw)
                try {
                    val tm = TokenizerMetrics()
                    val tt = System.nanoTime()
                    for (s in sentences) runner.analyze(s, tm)
                    val tokenWall = (System.nanoTime() - tt) / 1e6
                    val tokenMap = LinkedHashMap<String, Any?>(tm.toMap())
                    tokenMap["status"] = "ok"
                    tokenMap["wall_ms"] = round3(tokenWall)
                    out["tokenizer"] = tokenMap

                    // Annotation pass uses the same production Provider (tokens fetched inside).
                    val am = AnnotationMetrics()
                    val at = System.nanoTime()
                    AnnotationAnalysis.runTokens(sentences, { text ->
                        if (text.isEmpty()) emptyList() else SudachiJapaneseTokenizerProviderAnalyze(text)
                    }, am)
                    val annWall = (System.nanoTime() - at) / 1e6
                    val annMap = LinkedHashMap<String, Any?>(am.toMap())
                    annMap["status"] = "ok"
                    annMap["wall_ms"] = round3(annWall)
                    out["annotation"] = annMap

                    val ct = System.nanoTime()
                    val chunkMap = LinkedHashMap<String, Any?>(ChunkingAnalysis.run(runner, raw, sentences))
                    chunkMap["status"] = "ok"
                    chunkMap["wall_ms"] = round3((System.nanoTime() - ct) / 1e6)
                    out["chunking"] = chunkMap

                    val dm = DeinflectionMetrics()
                    val dt = System.nanoTime()
                    DeinflectionAnalysis.run(ctx, sentences, { text ->
                        if (text.isEmpty()) emptyList() else SudachiJapaneseTokenizerProviderAnalyze(text)
                    }, dm, maxSentences = opts.maxDeinflect)
                    val deinfWall = (System.nanoTime() - dt) / 1e6
                    val deinfMap = LinkedHashMap<String, Any?>(dm.toMap())
                    deinfMap["status"] = "ok"
                    deinfMap["sentences_scanned_limit"] = opts.maxDeinflect
                    deinfMap["wall_ms"] = round3(deinfWall)
                    out["deinflection"] = deinfMap
                } finally {
                    runner.close()
                }
            }
        }

        if (opts.runEngine) {
            if (packDir == null) {
                out["full_engine"] = linkedMapOf("status" to "skipped", "error" to "no pack dir")
            } else {
                val em = EngineMetrics()
                val et = System.nanoTime()
                EngineAnalysis.run(ctx, sentences, packDir, opts.maxEngine, em)
                val map = LinkedHashMap<String, Any?>(em.toMap())
                map["wall_ms"] = round3((System.nanoTime() - et) / 1e6)
                out["full_engine"] = map
            }
        }

        if (opts.runGrammar) {
            val gt = System.nanoTime()
            val gm = GrammarAnalysis.probe(ctx)
            GrammarAnalysis.run(ctx, sentences, opts.maxGrammar, gm)
            val map = LinkedHashMap<String, Any?>(gm.toMap())
            map["wall_ms"] = round3((System.nanoTime() - gt) / 1e6)
            out["grammar"] = map
        }

        out["total_wall_ms"] = round3((System.nanoTime() - t0) / 1e6)
        if (opts.writeFiles) writeArtifacts(out, opts)
        return out
    }

    private fun SudachiJapaneseTokenizerProviderAnalyze(text: String): List<com.huabi.lens.dictionary.JaToken> =
        com.huabi.lens.dictionary.SudachiJapaneseTokenizer.Provider.analyze(text)

    @Suppress("UNCHECKED_CAST")
    private fun writeArtifacts(report: Map<String, Any?>, opts: RunOptions) {
        val dir = CorpusPaths.reportDir()
        dir.mkdirs()
        val base = "report_${opts.label}"
        File(dir, "$base.json").writeText(MiniJson.stringify(report) + "\n", Charsets.UTF_8)

        // Grammar false-positive audit sheet: unmatched-literal hits.
        val grammar = report["grammar"] as? Map<String, Any?>
        if (grammar != null && grammar["status"] == "ok") {
            val unsupported = grammar["unsupported_any_fragment_examples"] as? Map<String, List<String>> ?: emptyMap()
            val counts = grammar["unsupported_any_fragment_by_pattern"] as? Map<String, Long> ?: emptyMap()
            val sb = StringBuilder("pattern\thits_without_literal_overlap\tpattern_meaning\texample_sentence\n")
            val points = GrammarAnalysis.lastPoints
            for ((pat, n) in counts.entries.sortedByDescending { it.value }) {
                val meaning = points.values.firstOrNull { it.pattern == pat }?.let { "${it.level}: ${it.meaning.replace('\t', ' ').replace('\n', ' ')}" } ?: ""
                for (ex in (unsupported[pat] ?: listOf(""))) {
                    sb.append(pat.replace('\t', ' ')).append('\t').append(n).append('\t').append(meaning).append('\t').append(ex.replace('\t', ' ').replace('\n', ' ')).append('\n')
                }
            }
            File(dir, "grammar_unsupported_hits_${opts.label}.tsv").writeText(sb.toString(), Charsets.UTF_8)

            // Full per-pattern audit sheet (counts, heuristic FP flags, sample sentences).
            val patternsAll = grammar["pattern_hit_counts"] as? Map<String, Long> ?: emptyMap()
            val fps = grammar["false_positive_audit"] as? Map<String, Map<String, Any?>> ?: emptyMap()
            val rawExamples = GrammarAnalysis.lastPatternExamples
            val sb2 = StringBuilder("pattern\thits\theuristic_flagged\theuristic_rules\tids\tsample1\tsample2\tsample3\n")
            for ((pat, n) in patternsAll.entries.sortedByDescending { it.value }) {
                val meaning = points.values.firstOrNull { it.pattern == pat }?.let { "${it.id}(${it.level})" } ?: ""
                val fp = fps[pat]
                val flagged = fp?.get("flagged_hits") ?: 0L
                val rules = (fp?.get("rules") as? Map<String, Long>)?.entries?.joinToString(";") { "${it.key}=${it.value}" } ?: ""
                val ex = rawExamples[pat] ?: emptyList()
                sb2.append(pat.replace("\t", " ")).append('\t').append(n).append('\t').append(flagged).append('\t')
                    .append(rules.replace("\t", " ")).append('\t').append(meaning).append('\t')
                    .append(ex.getOrNull(0)?.replace("\t", " ")?.replace("\n", " ") ?: "").append('\t')
                    .append(ex.getOrNull(1)?.replace("\t", " ")?.replace("\n", " ") ?: "").append('\t')
                    .append(ex.getOrNull(2)?.replace("\t", " ")?.replace("\n", " ") ?: "").append('\n')
            }
            File(dir, "grammar_pattern_audit_${opts.label}.tsv").writeText(sb2.toString(), Charsets.UTF_8)
        }

        // Deinflection misses sheet.
        val deinf = report["deinflection"] as? Map<String, Any?>
        if (deinf != null && deinf["status"] == "ok") {
            val misses = deinf["miss_examples_neither"] as? List<String> ?: emptyList()
            File(dir, "deinflection_misses_${opts.label}.txt").writeText(misses.joinToString("\n") + "\n", Charsets.UTF_8)
        }

        File(dir, "$base-summary.md").writeText(renderMarkdown(report), Charsets.UTF_8)
    }

    @Suppress("UNCHECKED_CAST")
    fun renderMarkdown(report: Map<String, Any?>): String {
        val sb = StringBuilder()
        val meta = report["meta"] as? Map<String, Any?> ?: emptyMap()
        sb.append("# Corpus validation report (").append(meta["label"]).append(")\n\n")
        sb.append("- generated: ").append(meta["generated_at_utc"]).append("\n")
        sb.append("- corpus: ").append(meta["corpus_file"]).append("\n")
        sb.append("- total wall ms: ").append(report["total_wall_ms"]).append("\n\n")

        val stats = report["corpus_stats"] as? Map<String, Any?> ?: emptyMap()
        sb.append("## Corpus\n\n")
        sb.append("- sentences: ").append(stats["sentences"]).append(", unique JA: ").append(stats["unique_ja"]).append(", by source: ").append(stats["by_source"]).append("\n")
        sb.append("- JA length: ").append(stats["ja_chars"]).append("\n")
        sb.append("- JA length histogram: ").append(stats["ja_length_histogram"]).append("\n\n")

        (report["splitters"] as? Map<String, Any?>)?.let { sp ->
            sb.append("## Sentence splitters\n\n")
            for (key in listOf("japanese", "news", "reader")) {
                val m = sp[key] as? Map<String, Any?> ?: continue
                sb.append("- **").append(m["sentences"]).append("** sent → ").append(m["slices"]).append(" slices; violations=")
                    .append(m["invariant_violations"]).append(" ").append(m["violation_kinds"])
                    .append("; quote-split balanced-input sentences=").append(m["quote_split_sentences_balanced_input"]).append("\n")
            }
            sb.append("\n")
        }

        (report["tokenizer"] as? Map<String, Any?>)?.let { tm ->
            sb.append("## Tokenizer (").append(tm["status"]).append(")\n\n")
            if (tm["status"] == "ok") {
                sb.append("- raw tokens ").append(tm["raw_tokens"]).append(" → sanitized ").append(tm["sanitized_tokens"])
                    .append(" (avg ").append(tm["avg_tokens_per_sentence"]).append("/sentence), dropped ").append(tm["raw_tokens_dropped_by_sanitizer"])
                    .append(", repaired fields ").append(tm["raw_tokens_repaired_by_sanitizer"]).append("\n")
                sb.append("- OOV ").append(tm["oov_rate"]).append(", whitespace tokens ").append(tm["whitespace_tokens"]).append("\n")
                sb.append("- raw violation kinds: ").append(tm["raw_violation_kinds"]).append("\n")
                sb.append("- sanitized violation kinds: ").append(tm["sanitized_violation_kinds"]).append("\n")
                sb.append("- timing: ").append(tm["timing_provider_analyze"]).append("\n\n")
            } else sb.append("- ").append(tm["reason"] ?: tm["error"]).append("\n\n")
        }

        (report["annotation"] as? Map<String, Any?>)?.let { am ->
            sb.append("## Annotation + furigana\n\n")
            if (am["status"] == "ok") {
                sb.append("- spans ").append(am["spans"]).append(", ruby parts ").append(am["ruby_parts"])
                    .append(", raw inconsistent spans ").append(am["raw_inconsistent_spans"]).append(" in ").append(am["raw_inconsistent_sentences"]).append(" sentences")
                    .append(", repaired ").append(am["repaired_spans"]).append(" spans / ").append(am["repaired_sentences"]).append(" sentences\n")
                sb.append("- tiling violations: ").append(am["tiling_violations"]).append("\n")
                sb.append("- span issues before repair: ").append(am["span_issues_before_repair"]).append("\n")
                sb.append("- span issues after repair: ").append(am["span_issues_after_repair"]).append("\n")
                sb.append("- kanji-span non-kana readings: ").append(am["kanji_span_reading_non_kana"]).append(" ").append(am["kanji_span_reading_non_kana_kinds"]).append("\n")
                sb.append("- hint issues: ").append(am["hint_issues"]).append("\n")
                sb.append("- whole-span fallback ruby: ").append(am["whole_span_fallback_ruby_spans"]).append(" ").append(am["whole_span_fallback_ruby_kinds"]).append("\n")
                sb.append("- non-kanji readings that differ: ").append(am["non_kanji_reading_differs_kinds"]).append("\n")
                sb.append("- furigana pair audit: ").append(am["furigana_pair_audit"]).append("\n")
                sb.append("- timing: ").append(am["timing_tokenize_plus_annotate"]).append("\n\n")
            } else sb.append("- ").append(am["reason"] ?: am["error"]).append("\n\n")
        }

        (report["chunking"] as? Map<String, Any?>)?.let { cm ->
            sb.append("## Long-input chunking\n\n")
            if (cm["status"] == "ok") {
                for (c in (cm["cases"] as? List<Map<String, Any?>> ?: emptyList())) {
                    sb.append("- ").append(c["label"]).append(": chars=").append(c["chars"]).append(" chunks=").append(c["chunks"])
                        .append(" maxChunk=").append(c["max_chunk_chars"]).append(" violations=").append(c["invariant_violations"])
                        .append(" tokenDiffs=").append(c["token_diffs"]).append(" chunkedMs=").append(c["provider_chunked_ms"])
                        .append(" wholeMs=").append(c["single_call_ms"]).append("\n")
                }
                sb.append("\n")
            } else sb.append("- ").append(cm["reason"] ?: cm["error"]).append("\n\n")
        }

        (report["deinflection"] as? Map<String, Any?>)?.let { dm ->
            sb.append("## Deinflection\n\n")
            if (dm["status"] == "ok") {
                sb.append("- content stems ").append(dm["content_stems"]).append(", inflected ").append(dm["content_inflected_tokens"])
                    .append(" (distinct surfaces ").append(dm["distinct_surfaces_evaluated"]).append(")\n")
                sb.append("- token alone hit rate ").append(dm["token_alone_either_hit_rate"]).append("; stem+glue folded-run hit rate ").append(dm["folded_run_either_hit_rate"])
                    .append(" (Jiten ").append(dm["folded_run_jiten_hit_rate"]).append(", Yomitan ").append(dm["folded_run_yomi_hit_rate"]).append(")")
                    .append("; rescued by glue ").append(dm["folded_run_rescued_by_glue"]).append("\n")
                sb.append("- folded-run both ").append(dm["folded_run_both"]).append(", jiten-only ").append(dm["folded_run_jiten_only"])
                    .append(", yomi-only ").append(dm["folded_run_yomi_only"]).append(", neither ").append(dm["folded_run_neither"]).append("\n")
                sb.append("- by category: ").append(dm["folded_run_hit_rate_by_category"]).append("\n")
                sb.append("- misses by category: ").append(dm["misses_by_category"]).append("\n")
                sb.append("- top misses: ").append((dm["misses_by_surface_top40"] as? List<String>)?.take(20)).append("\n")
                sb.append("- invariant violations Jiten=").append(dm["jiten_invariant_violations"]).append(" Yomi=").append(dm["yomi_invariant_violations"])
                    .append(", empty Jiten text forms=").append(dm["jiten_empty_text_forms"]).append("\n")
                sb.append("- timing: jiten=").append(dm["timing_jiten"]).append(" yomi=").append(dm["timing_yomi"]).append("\n\n")
            } else sb.append("- ").append(dm["reason"] ?: dm["error"]).append("\n\n")
        }

        (report["full_engine"] as? Map<String, Any?>)?.let { em ->
            sb.append("## Full JapaneseEngine (FULL depth)\n\n")
            if (em["status"] == "ok" || em["status"] == "partial_failure") {
                sb.append("- status ").append(em["status"]).append(", sentences ").append(em["sentences"]).append(", spans ").append(em["spans"])
                    .append(", resolved ").append(em["resolved_rate"]).append("\n")
                sb.append("- tiling violations: ").append(em["tiling_violations"]).append("\n")
                sb.append("- span issues: ").append(em["span_issues"]).append("\n")
                sb.append("- tokenize issues: ").append(em["tokenize_issues"]).append(", boxes issues: ").append(em["box_issues"]).append(", spoken issues: ").append(em["spoken_issues"]).append("\n")
                sb.append("- spoken mismatch ").append(em["spoken_mismatch_vs_annotation"]).append(", tokenize-vs-full mismatch ").append(em["tokenize_vs_full_mismatch"]).append("\n")
                sb.append("- punctuation read aloud: ").append(em["punctuation_read_aloud_spans"]).append(" (kana-named: ").append(em["punctuation_kana_read_aloud_spans"]).append(")\n")
                sb.append("- fallback ruby: ").append(em["whole_span_fallback_ruby_spans"]).append(" ").append(em["whole_span_fallback_ruby_kinds"]).append("\n")
                sb.append("- timing FULL=").append(em["timing_annotate_full"]).append("\n\n")
            } else sb.append("- ").append(em["status"]).append(" ").append(em["error"]).append("\n\n")
        }

        (report["grammar"] as? Map<String, Any?>)?.let { gm ->
            sb.append("## Grammar matching\n\n")
            if (gm["status"] == "ok") {
                sb.append("- sentences ").append(gm["sentences"]).append(", hits ").append(gm["total_hits"]).append(" (avg ").append(gm["avg_hits_per_sentence"]).append("), with hits ").append(gm["sentence_hit_rate"]).append("\n")
                sb.append("- histogram: ").append(gm["hit_count_histogram"]).append("\n")
                sb.append("- hits by level: ").append(gm["hits_by_level"]).append("\n")
                sb.append("- unsupported literal hits: ").append(gm["unsupported_any_fragment_hits"]).append(" (").append(gm["unsupported_any_fragment_rate"]).append(")\n")
                sb.append("- violations: cap=").append(gm["cap_violations"]).append(" prefix=").append(gm["prefix_violations"])
                    .append(" duplicate=").append(gm["duplicate_hits"]).append(" bareParticle=").append(gm["bare_particle_hits"]).append("\n")
                sb.append("- top patterns: ").append((gm["top_patterns"] as? List<Map<String, Any?>>)?.take(25)?.joinToString { "${it["pattern"]}=${it["hits"]}" }).append("\n")
                sb.append("- timing: ").append(gm["timing_match_max6"]).append(" max20=").append(gm["timing_match_max20"]).append("\n\n")
            } else sb.append("- ").append(gm["status"]).append(" ").append(gm["error"]).append("\n\n")
        }
        return sb.toString()
    }
}
