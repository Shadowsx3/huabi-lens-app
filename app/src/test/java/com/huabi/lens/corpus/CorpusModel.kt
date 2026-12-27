package com.huabi.lens.corpus

import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * One row of the open-source validation corpus (data/corpus/sentences.tsv.gz
 * or app/src/test/resources/corpus/sample.tsv.gz).
 *
 * Schema: id, ja_id, en_id, ja, en, source, license. IDs are preserved from
 * the upstream exports: Tatoeba sentence ids (`tatoeba:<id>`) or KFTT split
 * indexes (`kftt:<split>:<line>`). Licences: CC-BY-2.0-FR (Tatoeba) and
 * CC-BY-SA-3.0 (KFTT). See data/corpus/README.md.
 */
data class CorpusSentence(
    val id: String,
    val jaId: String,
    val enId: String,
    val ja: String,
    val en: String,
    val source: String,
    val license: String,
)

object CorpusPaths {
    /** Repo root found by walking up from the working directory (Gradle tests run in `app/`). */
    fun repoRoot(): File {
        System.getenv("CORPUS_REPO_ROOT")?.takeIf { it.isNotBlank() }?.let { return File(it).absoluteFile }
        var d: File? = File("").absoluteFile
        while (d != null) {
            if (File(d, "app/src/main/java/com/huabi/lens").isDirectory) return d
            d = d.parentFile
        }
        return File("").absoluteFile
    }

    /** Bundled sample committed under app/src/test/resources/corpus/. */
    fun sampleFile(): File? {
        val candidates = listOf(
            File(repoRoot(), "app/src/test/resources/corpus/sample.tsv.gz"),
            File("src/test/resources/corpus/sample.tsv.gz").absoluteFile,
            File("app/src/test/resources/corpus/sample.tsv.gz").absoluteFile,
        )
        return candidates.firstOrNull { it.isFile }
    }

    /** Full corpus from CORPUS_FULL_TSV or data/corpus/sentences.tsv.gz (not shipped in the APK). */
    fun fullFile(): File? {
        System.getenv("CORPUS_FULL_TSV")?.takeIf { it.isNotBlank() }?.let {
            val f = File(it).absoluteFile
            return if (f.isFile) f else null
        }
        val f = File(repoRoot(), "data/corpus/sentences.tsv.gz")
        return f.takeIf { it.isFile }
    }

    /**
     * Optional extracted Japanese language pack used only by the validation
     * harness: a directory containing tokenizer/system_*.dic (and, for the
     * full-engine section, dict.sqlite + manifest.json). Defaults to
     * data/corpus/raw/ja-pack (git-ignored; see data/corpus/README.md).
     */
    fun packDir(): File? {
        System.getenv("CORPUS_JA_PACK_DIR")?.takeIf { it.isNotBlank() }?.let {
            val f = File(it).absoluteFile
            return f.takeIf { hasTokenizerDict(f) }
        }
        val f = File(repoRoot(), "data/corpus/raw/ja-pack")
        return f.takeIf { hasTokenizerDict(it) }
    }

    fun hasTokenizerDict(dir: File): Boolean =
        File(dir, "tokenizer").listFiles()?.any { it.isFile && it.name.startsWith("system") && it.name.endsWith(".dic") } == true

    /** Where the full validation report (JSON + TSV dumps) is written. */
    fun reportDir(): File {
        System.getenv("CORPUS_REPORT_DIR")?.takeIf { it.isNotBlank() }?.let { return File(it).absoluteFile }
        return File(repoRoot(), "data/corpus/validation")
    }

    fun maxSentences(): Int =
        System.getenv("CORPUS_MAX_SENTENCES")?.toIntOrNull()?.takeIf { it > 0 } ?: Int.MAX_VALUE

    fun grammarMaxSentences(): Int =
        System.getenv("CORPUS_GRAMMAR_MAX")?.toIntOrNull()?.takeIf { it > 0 } ?: Int.MAX_VALUE

    fun engineMaxSentences(): Int =
        System.getenv("CORPUS_ENGINE_MAX")?.toIntOrNull()?.takeIf { it > 0 } ?: 400

    fun fullEngineEnabled(): Boolean =
        System.getenv("CORPUS_FULL_ENGINE")?.let { it == "1" || it.equals("true", true) } ?: true
}

object CorpusLoader {
    fun loadSample(): List<CorpusSentence> {
        CorpusPaths.sampleFile()?.let { return loadFile(it) }
        val stream = Thread.currentThread().contextClassLoader?.getResourceAsStream("corpus/sample.tsv.gz")
            ?: CorpusLoader::class.java.classLoader?.getResourceAsStream("corpus/sample.tsv.gz")
            ?: error("corpus/sample.tsv.gz not found on disk or classpath; run tools/corpus/build_corpus.py")
        return loadStream(stream)
    }

    fun loadFile(file: File): List<CorpusSentence> {
        val raw = file.inputStream().buffered()
        val stream = if (file.name.endsWith(".gz")) GZIPInputStream(raw) else raw
        return loadStream(stream)
    }

    fun loadStream(stream: InputStream): List<CorpusSentence> {
        val out = ArrayList<CorpusSentence>(4096)
        stream.use { ins ->
            ins.bufferedReader(Charsets.UTF_8).useLines { lines ->
                var header: List<String>? = null
                for (line in lines) {
                    if (line.isEmpty()) continue
                    if (header == null) {
                        header = line.split('\t')
                        require(header == listOf("id", "ja_id", "en_id", "ja", "en", "source", "license")) {
                            "unexpected corpus header: $header"
                        }
                        continue
                    }
                    val p = line.split('\t')
                    require(p.size == 7) { "bad corpus row (${p.size} columns): ${line.take(160)}" }
                    out.add(CorpusSentence(p[0], p[1], p[2], p[3], p[4], p[5], p[6]))
                }
            }
        }
        require(out.isNotEmpty()) { "corpus is empty" }
        return out
    }
}

/** Deterministic sampling helpers for capped test/report runs. */
object CorpusSampling {
    /** Proportional-by-source deterministic random subset of [n] sentences. */
    fun spread(sentences: List<CorpusSentence>, n: Int, seed: Long = 20261226L): List<CorpusSentence> {
        if (n >= sentences.size) return sentences
        val rng = java.util.Random(seed)
        val bySource = sentences.groupBy { it.source }.toSortedMap()
        val out = ArrayList<CorpusSentence>(n)
        var remaining = n
        val sources = bySource.keys.toList()
        for ((idx, src) in sources.withIndex()) {
            val pool = bySource.getValue(src).toMutableList()
            val take = if (idx == sources.lastIndex) remaining
            else Math.round(n.toDouble() * pool.size / sentences.size).toInt().coerceIn(0, remaining)
            java.util.Collections.shuffle(pool, rng)
            out.addAll(pool.take(take))
            remaining -= take
        }
        out.sortBy { it.id }
        return out
    }
}

// ── Small shared utilities ─────────────────────────────────────────────────

object Kana {
    fun isKanji(c: Char): Boolean =
        c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF || c.code in 0xF900..0xFAFF

    fun hasKanji(s: String): Boolean = s.any(::isKanji)

    fun isHiragana(c: Char): Boolean = c.code in 0x3041..0x3096 || c == 'ゝ' || c == 'ゞ' || c == 'ゟ'

    fun isKatakana(c: Char): Boolean =
        c.code in 0x30A1..0x30FA || c == 'ー' || c.code in 0x30FD..0x30FE || c == 'ヽ' || c == 'ヾ' || c == 'ヿ'

    /** Characters allowed in a kana reading (hiragana, katakana, prolonged sound mark, iteration marks). */
    fun isKanaReadingChar(c: Char): Boolean = isHiragana(c) || isKatakana(c)

    fun readingNonKanaChars(reading: String): String =
        reading.filterNot(::isKanaReadingChar).toSet().joinToString("")

    /** Katakana -> hiragana for U+30A1..U+30F6, mirrors Deinflector.katakanaToHiragana. */
    fun toHiragana(s: String): String = buildString(s.length) {
        for (c in s) append(if (c.code in 0x30A1..0x30F6) (c.code - 0x60).toChar() else c)
    }

    fun isAllKatakanaLike(s: String): Boolean = s.isNotEmpty() && s.all { it.code in 0x30A0..0x30FF || it == 'ー' }

    fun isAllHiraganaLike(s: String): Boolean = s.isNotEmpty() && s.all { isHiragana(it) || it == 'ー' }
}

/** Percentile/timing accumulator (milliseconds -> microseconds reported). */
class Timing {
    private var count = 0L
    private var totalNs = 0L
    private var maxNs = 0L
    private val samples = ArrayList<Long>()

    fun record(ns: Long) {
        count++
        totalNs += ns
        if (ns > maxNs) maxNs = ns
        if (samples.size < 200_000) samples.add(ns)
    }

    fun <T> time(block: () -> T): T {
        val t0 = System.nanoTime()
        val r = block()
        record(System.nanoTime() - t0)
        return r
    }

    fun merge(other: Timing) {
        count += other.count
        totalNs += other.totalNs
        if (other.maxNs > maxNs) maxNs = other.maxNs
        samples.addAll(other.samples.take((200_000 - samples.size).coerceAtLeast(0)))
    }

    fun summary(): Map<String, Any?> {
        if (count == 0L) return mapOf("count" to 0, "total_ms" to 0.0, "avg_us" to 0.0, "p50_us" to 0.0, "p95_us" to 0.0, "p99_us" to 0.0, "max_us" to 0.0)
        val sorted = samples.sorted()
        fun pct(q: Double): Double {
            if (sorted.isEmpty()) return 0.0
            val idx = ((sorted.size - 1) * q).toInt().coerceIn(0, sorted.size - 1)
            return sorted[idx] / 1000.0
        }
        return linkedMapOf(
            "count" to count,
            "total_ms" to round3(totalNs / 1e6),
            "avg_us" to round3(totalNs / 1000.0 / count),
            "p50_us" to round3(pct(0.50)),
            "p95_us" to round3(pct(0.95)),
            "p99_us" to round3(pct(0.99)),
            "max_us" to round3(maxNs / 1000.0),
        )
    }
}

fun round3(v: Double): Double = Math.round(v * 1000.0) / 1000.0

/** Minimal dependency-free JSON serializer (maps, lists, strings, numbers, booleans, null). */
object MiniJson {
    fun stringify(value: Any?): String = StringBuilder().also { write(it, value, 0) }.toString()

    private fun write(sb: StringBuilder, v: Any?, indent: Int) {
        when (v) {
            null -> sb.append("null")
            is String -> writeString(sb, v)
            is Boolean -> sb.append(v)
            is Int, is Long -> sb.append(v)
            is Float, is Double -> {
                val d = (v as Number).toDouble()
                if (d.isNaN() || d.isInfinite()) sb.append("null") else sb.append(d)
            }
            is Map<*, *> -> {
                if (v.isEmpty()) { sb.append("{}"); return }
                sb.append("{\n")
                var first = true
                for ((k, value) in v) {
                    if (!first) sb.append(",\n")
                    first = false
                    sb.append("  ".repeat(indent + 1))
                    writeString(sb, k.toString())
                    sb.append(": ")
                    write(sb, value, indent + 1)
                }
                sb.append("\n").append("  ".repeat(indent)).append("}")
            }
            is Iterable<*> -> {
                val list = v.toList()
                if (list.isEmpty()) { sb.append("[]"); return }
                sb.append("[\n")
                for ((i, item) in list.withIndex()) {
                    if (i > 0) sb.append(",\n")
                    sb.append("  ".repeat(indent + 1))
                    write(sb, item, indent + 1)
                }
                sb.append("\n").append("  ".repeat(indent)).append("]")
            }
            else -> writeString(sb, v.toString())
        }
    }

    fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) sb.append("\\u").append(String.format("%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }
}

/** Frequency counter that keeps deterministic insertion order and gives top-N lists. */
class Counts<K> {
    private val map = LinkedHashMap<K, Long>()
    fun add(k: K, n: Long = 1) { map[k] = (map[k] ?: 0L) + n }
    fun get(k: K): Long = map[k] ?: 0L
    fun size(): Int = map.size
    fun total(): Long = map.values.sum()
    fun top(n: Int): List<Pair<K, Long>> = map.entries.sortedWith(compareByDescending<Map.Entry<K, Long>> { it.value }.thenBy { it.key.toString() }).take(n).map { it.key to it.value }
    fun allSorted(): List<Pair<K, Long>> = map.entries.sortedWith(compareByDescending<Map.Entry<K, Long>> { it.value }.thenBy { it.key.toString() }).map { it.key to it.value }
    fun asMap(): Map<String, Long> = allSorted().associate { it.first.toString() to it.second }
}

/** Bounded list of examples for a failure category. */
class Examples(val limit: Int = 8) {
    val items = ArrayList<String>()
    var count = 0L
    fun add(s: String) {
        count++
        if (items.size < limit) items.add(s)
    }
    fun addAll(other: Examples) {
        count += other.count
        for (s in other.items) if (items.size < limit) items.add(s)
    }
}
