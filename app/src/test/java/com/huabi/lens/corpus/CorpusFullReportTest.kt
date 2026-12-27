package com.huabi.lens.corpus

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Full validation report runner (heavy; meant to be invoked explicitly, not
 * as part of the everyday unit-test sweep).
 *
 * Inputs (environment):
 *  - CORPUS_DATASET=sample|full  (default: full when data/corpus/sentences.tsv.gz exists, else sample)
 *  - CORPUS_FULL_TSV=<path>      override full corpus path
 *  - CORPUS_MAX_SENTENCES=N      cap loaded rows
 *  - CORPUS_GRAMMAR_MAX=N        cap sentences scanned by GrammarDatabase
 *  - CORPUS_DEINFLECT_MAX=N      cap sentences scanned by the deinflection audit
 *  - CORPUS_ENGINE_MAX=N         sentences for the FULL JapaneseEngine pass
 *  - CORPUS_FULL_ENGINE=0        skip the FULL engine pass
 *  - CORPUS_REPORT_DIR=<dir>     where report_<label>.json/.md + audit TSVs go
 *
 * Run via Gradle (opt-in; skipped unless CORPUS_RUN_REPORT=1):
 *   CORPUS_RUN_REPORT=1 CORPUS_DATASET=full ./gradlew :app:testDebugUnitTest --tests 'com.huabi.lens.corpus.CorpusFullReportTest'
 * or the standalone runner (see tools/corpus/README.md):
 *   tools/corpus/run_corpus_validation.sh full
 */
@RunWith(RobolectricTestRunner::class)
class CorpusFullReportTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun runFullValidationAndWriteReport() {
        // Opt-in only: skipped during the everyday unit-test sweep.
        val enabled = System.getenv("CORPUS_RUN_REPORT")?.let { it == "1" || it.equals("true", true) } ?: false
        assumeTrue("Set CORPUS_RUN_REPORT=1 to run the heavy corpus report (see docs/CORPUS_VALIDATION.md)", enabled)
        val dataset = System.getenv("CORPUS_DATASET")?.lowercase()
        val fullFile = CorpusPaths.fullFile()
        val useFull = when (dataset) {
            "sample" -> false
            "full" -> true
            else -> fullFile != null
        }
        val file = (if (useFull) fullFile else null) ?: CorpusPaths.sampleFile()
            ?: error("No corpus found. Run tools/corpus/build_corpus.py first.")
        val label = System.getenv("CORPUS_LABEL")?.takeIf { it.isNotBlank() }
            ?: if (useFull && file == fullFile) "full" else "sample"
        val all = CorpusLoader.loadFile(file)
        val max = CorpusPaths.maxSentences()
        val sentences = if (all.size > max) CorpusSampling.spread(all, max) else all
        val opts = RunOptions(
            label = label,
            maxSentences = max,
            maxGrammar = CorpusPaths.grammarMaxSentences(),
            maxEngine = CorpusPaths.engineMaxSentences(),
            runEngine = CorpusPaths.fullEngineEnabled(),
            writeFiles = true,
        )
        val report = CorpusReport.run(ctx, file, sentences, opts)
        println("CORPUS_REPORT label=$label sentences=${sentences.size} dir=${CorpusPaths.reportDir()}")
        println(CorpusReport.renderMarkdown(report))
        assertTrue("report should contain corpus_stats", report.containsKey("corpus_stats"))
        val out = java.io.File(CorpusPaths.reportDir(), "report_$label.json")
        assertTrue("report JSON written: ${out.absolutePath}", out.isFile && out.length() > 100)
    }
}
