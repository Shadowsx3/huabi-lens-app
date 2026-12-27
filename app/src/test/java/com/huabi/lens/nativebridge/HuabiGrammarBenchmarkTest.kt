package com.huabi.lens.nativebridge

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.grammar.GrammarDatabase
import com.huabi.lens.grammar.GrammarReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Micro-benchmark comparing the production Rust matcher (through
 * [GrammarDatabase.matchSentence]) with the former Kotlin/JVM regex
 * implementation ([GrammarReference], test-only oracle) on 100 long N1+
 * sentences. Numbers are printed to the test log and recorded in
 * docs/RUST_CORE.md; the assertions only guard correctness and a very
 * generous wall-clock ceiling so the test is not flaky on loaded machines.
 */
@RunWith(RobolectricTestRunner::class)
class HuabiGrammarBenchmarkTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private val longLine =
        "彼女は王国の運命を背負い、どれほど困難な道であろうとしても二度と諦めないと誓ったにもかかわらず、" +
            "現実は想像を絶するほど残酷で、仲間たちの無事を案じてやまない夜が続き、" +
            "もはや遠くで待つことなどできず、自らの足で危険な森へ踏み込まざるを得なかった。" +
            "だが、そんな彼女の決意は仲間たちに限らず、国中の人々にも希望を与えてやまない。" +
            "扉が開くが早いか、奥から聞こえた声は味方のものに違いないと直感した。"

    private fun bestOf(rounds: Int, block: () -> Int): Pair<Double, Int> {
        var bestNs = Long.MAX_VALUE
        var sink = 0
        repeat(rounds) {
            val start = System.nanoTime()
            sink = block()
            val elapsed = System.nanoTime() - start
            if (elapsed < bestNs) bestNs = elapsed
        }
        return bestNs / 1_000_000.0 to sink
    }

    @Test
    fun nativeMatcherVsJvmRegexReferenceOn100LongSentences() {
        val points = GrammarDatabase.all(ctx)
        val reference = GrammarReference(points)

        // 100 distinct long N1/N2 sentences (~200 chars each): the stress line
        // plus a different N1/N2 example sentence appended.
        val n1Examples = points
            .filter { it.level == "N1" || it.level == "N2" }
            .flatMap { p -> p.examples.map { it.ja } }
            .filter { it.length >= 12 }
            .distinct()
        assertTrue(n1Examples.size >= 100)
        val sentences = (0 until 100).map { i -> longLine + n1Examples[i] }
        val totalChars = sentences.sumOf { it.length }

        // Warm up class loading, JIT and the native handle.
        repeat(5) {
            reference.matchSentence(sentences[it], 6)
            GrammarDatabase.matchSentence(ctx, sentences[it], 6)
        }

        // Parity first: both engines must agree on every benchmark sentence.
        for (s in sentences) {
            assertEquals(
                "benchmark sentence parity for <$s>",
                reference.matchSentence(s, 6).map { it.pattern },
                GrammarDatabase.matchSentence(ctx, s, 6).map { it.pattern },
            )
        }

        val rounds = 3
        val (referenceMs, refSink) = bestOf(rounds) {
            var n = 0
            for (s in sentences) n += reference.matchSentence(s, 6).size
            n
        }
        // Reset the native handle cache-free path: matchSentence already runs
        // the production JNI path including whitespace normalization.
        val (nativeMs, nativeSink) = bestOf(rounds) {
            var n = 0
            for (s in sentences) n += GrammarDatabase.matchSentence(ctx, s, 6).size
            n
        }
        assertTrue("sanity: hits counted", refSink > 0 && nativeSink == refSink)

        val refPer = referenceMs / sentences.size
        val nativePer = nativeMs / sentences.size
        val speedup = referenceMs / nativeMs
        println(
            "huabi-core benchmark: ${sentences.size} long sentences (avg ${totalChars / sentences.size} chars), " +
                "JVM regex reference ${"%.1f".format(referenceMs)}ms total (${"%.3f".format(refPer)}ms/sentence), " +
                "Rust native ${"%.1f".format(nativeMs)}ms total (${"%.3f".format(nativePer)}ms/sentence), " +
                "speedup ${"%.1f".format(speedup)}x (best of $rounds rounds; hits=${nativeSink})"
        )
        // Generous ceiling: even a slow CI host should keep average well below this.
        assertTrue("native matcher too slow: ${nativePer}ms/sentence", nativePer < 5.0)
        assertTrue("native matcher should not be slower than the JVM reference", nativeMs <= referenceMs)
    }

    @Test
    fun nativeMatcherThroughputOnShortSentences() {
        val points = GrammarDatabase.all(ctx)
        val reference = GrammarReference(points)
        val examples = points.flatMap { p -> p.examples.map { it.ja } }.distinct()
        val sentences = examples.take(500)
        repeat(3) {
            reference.matchSentence(sentences[it], 6)
            GrammarDatabase.matchSentence(ctx, sentences[it], 6)
        }
        val rounds = 3
        val (refMs, _) = bestOf(rounds) {
            var n = 0
            for (s in sentences) n += reference.matchSentence(s, 6).size
            n
        }
        val (nativeMs, _) = bestOf(rounds) {
            var n = 0
            for (s in sentences) n += GrammarDatabase.matchSentence(ctx, s, 6).size
            n
        }
        println(
            "huabi-core benchmark: ${sentences.size} bundled example sentences (avg ${sentences.sumOf { it.length } / sentences.size} chars), " +
                "JVM regex reference ${"%.1f".format(refMs)}ms, Rust native ${"%.1f".format(nativeMs)}ms, " +
                "speedup ${"%.1f".format(refMs / nativeMs)}x (best of $rounds rounds)"
        )
        assertTrue(nativeMs > 0.0)
    }
}
