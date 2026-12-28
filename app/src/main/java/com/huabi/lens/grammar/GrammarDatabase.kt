package com.huabi.lens.grammar

import android.content.Context
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.nativebridge.HuabiNative
import org.json.JSONArray

/** One example sentence from the bundled grammar data. */
data class GrammarExample(
    val ja: String,
    val furigana: String,
    val en: String,
    /** Pinyin for Chinese grammar examples; empty for Japanese. */
    val pinyin: String = "",
)

/** One grammar point (meaning, formation, notes and examples). */
data class GrammarPoint(
    val id: String,
    val pattern: String,
    val reading: String,
    val romaji: String,
    val level: String,
    val meaning: String,
    val formation: String,
    val notes: String,
    val examples: List<GrammarExample>,
    val tags: List<String>,
    /** Language code of the grammar library: "ja" (default) or "zh". */
    val language: String = "ja",
    /** Exact source surface for highlighting a matched Chinese construction;
     *  empty for Japanese points, which locate [pattern] instead. */
    val anchor: String = "",
    /** HTML lang tag for examples and grammar text: "ja", "zh-Hans" or
     *  "zh-Hant". */
    val langTag: String = "ja",
)

/**
 * Bundled Japanese grammar reference: 588 grammar points (N5 to N1): 526 from
 * the OpenJLPT data set plus 62 project core points merged from the Huabi
 * Guide for JLPT grammar dataset (CC BY-SA 4.0, see assets/grammar/NOTICE.txt).
 *
 * Used two ways:
 *  - [matchSentence] finds concrete grammar patterns in a sentence being read
 *    so word cards and the companion page can explain them inline;
 *  - [search] / [all] power the Grammar guide browser.
 */
object GrammarDatabase {

    val LEVELS: List<String> = listOf("N5", "N4", "N3", "N2", "N1")

    private val ASSET_FILES = listOf(
        "grammar/grammar_n5.json",
        "grammar/grammar_n4.json",
        "grammar/grammar_n3.json",
        "grammar/grammar_n2.json",
        "grammar/grammar_n1.json",
    )

    private const val CORE_CONCEPTS_ASSET = "grammar/core_concepts.json"

    /** One concrete surface regex built from one written pattern alternative. */
    private class BuiltRegex(
        /** Java/Kotlin regex source; compiled and scanned by the Rust core. */
        val pattern: String,
        val literalCount: Int,
        val singleParticle: Boolean,
        /** The pattern alternative this regex came from (used by validators). */
        val source: String,
    )

    private class PatternMatcher(
        val point: GrammarPoint,
        val variants: List<BuiltRegex>,
        val literalCount: Int,
        val isParticle: Boolean,
    )

    /** Compiled Rust matcher set plus the grammar point behind each matcher index. */
    private class NativeMatchers(
        val handle: Long,
        val points: Array<GrammarPoint>,
    )

    @Volatile
    private var loadedPoints: List<GrammarPoint>? = null

    @Volatile
    private var loadedNative: NativeMatchers? = null

    @Volatile
    private var loadedCoreConcepts: List<CoreConcept>? = null

    private val loadLock = Any()

    fun all(context: Context): List<GrammarPoint> {
        loadedPoints?.let { return it }
        synchronized(loadLock) {
            loadedPoints?.let { return it }
            val points = load(context.applicationContext)
            val matchers = buildMatchers(points)
            // Compile the native matcher set before publishing the points so
            // any thread that sees loadedPoints non-null also sees loadedNative.
            val native = createNativeMatchers(matchers)
            loadedNative = native
            loadedPoints = points
            return points
        }
    }

    private fun load(context: Context): List<GrammarPoint> {
        val out = ArrayList<GrammarPoint>(588)
        for (asset in ASSET_FILES) {
            val text = runCatching {
                context.assets.open(asset).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrNull() ?: continue
            val arr = runCatching { JSONArray(text) }.getOrNull() ?: continue
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val examples = ArrayList<GrammarExample>()
                o.optJSONArray("examples")?.let { ex ->
                    for (j in 0 until ex.length()) {
                        val e = ex.optJSONObject(j) ?: continue
                        val ja = e.optString("ja")
                        if (ja.isBlank()) continue
                        examples.add(
                            GrammarExample(
                                ja = ja,
                                furigana = e.optString("furigana"),
                                en = e.optString("en"),
                            )
                        )
                    }
                }
                val tags = ArrayList<String>()
                o.optJSONArray("tags")?.let { t ->
                    for (j in 0 until t.length()) {
                        val tag = t.optString(j)
                        if (tag.isNotBlank()) tags.add(tag)
                    }
                }
                val pattern = o.optString("pattern").trim()
                if (pattern.isEmpty()) continue
                out.add(
                    GrammarPoint(
                        id = o.optString("id"),
                        pattern = pattern,
                        reading = o.optString("reading"),
                        romaji = o.optString("romaji"),
                        level = o.optString("level").ifBlank { "N5" },
                        meaning = o.optString("meaning"),
                        formation = o.optString("formation"),
                        notes = o.optString("notes"),
                        examples = examples,
                        tags = tags,
                    )
                )
            }
        }
        return out
    }

    // ── Core concepts layer (how Japanese fits together) ────────────────

    /**
     * Cure-Dolly-style perspective cards: the verb-and-particle frame, hidden
     * が, は as topic, the copula, て-form as connector, clauses before nouns,
     * aspect, voice, conditionals and the other ideas that make individual
     * grammar points easier to place. Loaded once from
     * assets/grammar/core_concepts.json.
     */
    fun coreConcepts(context: Context): List<CoreConcept> {
        loadedCoreConcepts?.let { return it }
        synchronized(loadLock) {
            loadedCoreConcepts?.let { return it }
            val loaded = loadCoreConcepts(context.applicationContext ?: context)
            loadedCoreConcepts = loaded
            return loaded
        }
    }

    fun coreConcept(context: Context, id: String): CoreConcept? {
        val key = id.trim()
        if (key.isEmpty()) return null
        return coreConcepts(context).firstOrNull { it.id == key }
    }

    /**
     * Core concepts that explain the bigger picture behind [point], by exact
     * grammar-point id or by an exact normalized pattern match. Empty when no
     * concept names the point.
     */
    fun coreConceptsFor(context: Context, point: GrammarPoint): List<CoreConcept> {
        val concepts = coreConcepts(context)
        if (concepts.isEmpty()) return emptyList()
        val pointPattern = normalizePattern(point.pattern)
        return concepts.filter { concept ->
            concept.relatedPointIds.contains(point.id) ||
                concept.relatedPatterns.any { related ->
                    related == point.pattern ||
                        normalizePattern(related) == pointPattern ||
                        related == point.id
                }
        }
    }

    /** Convenience overload for a grammar-point id such as "wa" or "te-iru". */
    fun coreConceptsFor(context: Context, pointId: String): List<CoreConcept> {
        val key = pointId.trim()
        if (key.isEmpty()) return emptyList()
        val point = all(context).firstOrNull { it.id == key }
        if (point != null) return coreConceptsFor(context, point)
        return coreConcepts(context).filter { it.relatedPointIds.contains(key) }
    }

    /** Core concepts for a written pattern (or grammar-point id) such as "〜は". */
    fun coreConceptsForPattern(context: Context, pattern: String): List<CoreConcept> {
        val key = pattern.trim()
        if (key.isEmpty()) return emptyList()
        val concepts = coreConcepts(context)
        if (concepts.isEmpty()) return emptyList()
        val point = all(context).firstOrNull { it.id == key || it.pattern == key || normalizePattern(it.pattern) == normalizePattern(key) }
        if (point != null) return coreConceptsFor(context, point)
        val normalized = normalizePattern(key)
        return concepts.filter { concept ->
            concept.relatedPatterns.any { normalizePattern(it) == normalized }
        }
    }

    private fun normalizePattern(raw: String): String =
        raw.replace(" ", "").replace("　", "").trimStart('〜', '～', '~')

    private fun loadCoreConcepts(context: Context): List<CoreConcept> {
        val text = runCatching {
            context.assets.open(CORE_CONCEPTS_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull() ?: return emptyList()
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<CoreConcept>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            val title = o.optString("title").trim()
            if (id.isEmpty() || title.isEmpty()) continue
            val examples = ArrayList<CoreConceptExample>()
            o.optJSONArray("examples")?.let { ex ->
                for (j in 0 until ex.length()) {
                    val e = ex.optJSONObject(j) ?: continue
                    val ja = e.optString("ja").trim()
                    if (ja.isEmpty()) continue
                    examples.add(
                        CoreConceptExample(
                            ja = ja,
                            reading = e.optString("reading").trim(),
                            en = e.optString("en").trim(),
                        )
                    )
                }
            }
            out.add(
                CoreConcept(
                    id = id,
                    title = title,
                    summary = o.optString("summary").trim(),
                    body = o.optString("body").trim(),
                    examples = examples,
                    relatedPointIds = stringList(o.optJSONArray("related_point_ids")),
                    relatedPatterns = stringList(o.optJSONArray("related_patterns")),
                    tags = stringList(o.optJSONArray("tags")),
                )
            )
        }
        return out
    }

    private fun stringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val value = arr.optString(i).trim()
            if (value.isNotEmpty()) out.add(value)
        }
        return out
    }

    // ── Search for the Grammar guide ────────────────────────────────────

    fun search(
        context: Context,
        query: String,
        level: String? = null,
        limit: Int = 120,
    ): List<GrammarPoint> {
        val all = all(context)
        val lvl = level?.takeIf { it in LEVELS }
        val q = query.trim().lowercase()
        val pool = if (lvl == null) all else all.filter { it.level == lvl }
        if (q.isEmpty()) return pool.take(limit)
        val scored = ArrayList<Pair<GrammarPoint, Int>>()
        for (p in pool) {
            var score = 0
            val pattern = p.pattern.lowercase()
            val bare = pattern.trimStart('〜', '～', '~')
            val reading = p.reading.lowercase()
            when {
                pattern == q || reading == q -> score += 200
                bare == q -> score += 160
                pattern.startsWith(q) || reading.startsWith(q) || bare.startsWith(q) -> score += 100
                bare.endsWith(q) -> score += 80
                pattern.contains(q) || reading.contains(q) -> score += 60
            }
            if (p.romaji.lowercase().contains(q)) score += 45
            if (p.meaning.lowercase().contains(q)) score += 35
            if (p.formation.lowercase().contains(q)) score += 20
            if (p.notes.lowercase().contains(q)) score += 15
            if (p.tags.any { it.lowercase().contains(q) }) score += 12
            if (p.examples.any { it.ja.lowercase().contains(q) || it.en.lowercase().contains(q) }) score += 8
            if (score > 0) scored.add(p to score)
        }
        scored.sortWith(
            compareByDescending<Pair<GrammarPoint, Int>> { it.second }
                .thenBy { it.first.pattern.length }
                .thenBy { levelRank(it.first.level) }
        )
        return scored.take(limit).map { it.first }
    }

    // ── Sentence matching for reading cards ─────────────────────────────

    private val whitespace = Regex("\\s+")

    /**
     * Grammar points whose pattern appears in [text], most specific first.
     * Abstract patterns that cannot be matched by surface text are skipped;
     * very short verb endings are skipped so they do not fire on every word.
     * Matches are validated against the local context so a pattern such as
     * 〜かな does not fire inside 行かなきゃ and passive れる does not fire
     * inside 晴れる.
     *
     * The per-sentence scan runs in the Rust `huabi_core` library: all pattern
     * matchers are compiled into one native handle when the grammar assets
     * load, and each sentence crosses JNI once. There is no Kotlin regex
     * fallback; a missing native library fails loudly.
     */
    fun matchSentence(context: Context, text: String, max: Int = 6): List<GrammarPoint> {
        if (text.isBlank()) return emptyList()
        if (loadedPoints == null) all(context)
        val native = loadedNative
            ?: throw IllegalStateException("huabi_core grammar matchers were not initialized")
        val sentence = whitespace.replace(text, " ").trim()
        if (sentence.isEmpty()) return emptyList()
        val indices = HuabiNative.matchSentence(native.handle, sentence, max)
        if (indices.isEmpty()) return emptyList()
        val points = native.points
        val out = ArrayList<GrammarPoint>(indices.size)
        for (index in indices) {
            if (index < 0 || index >= points.size) {
                throw IllegalStateException("huabi_core returned out-of-range matcher index $index (matchers=${points.size})")
            }
            out.add(points[index])
        }
        return out
    }

    /**
     * Hands the Kotlin-built regex alternatives and matcher metadata to the
     * Rust core, which compiles them once per process and owns the per-sentence
     * scan, context validators, ranking and overlap acceptance.
     */
    private fun createNativeMatchers(matchers: List<PatternMatcher>): NativeMatchers {
        val patterns = ArrayList<String>()
        val sources = ArrayList<String>()
        val variantMatcher = ArrayList<Int>()
        val variantLiteral = ArrayList<Int>()
        val matcherIds = ArrayList<String>(matchers.size)
        val patternLen = ArrayList<Int>(matchers.size)
        val levelRank = ArrayList<Int>(matchers.size)
        val skip = ArrayList<Boolean>(matchers.size)
        val points = ArrayList<GrammarPoint>(matchers.size)
        for ((index, matcher) in matchers.withIndex()) {
            val point = matcher.point
            points.add(point)
            matcherIds.add(point.id)
            patternLen.add(point.pattern.length)
            levelRank.add(levelRank(point.level))
            skip.add(matcher.isParticle)
            for (variant in matcher.variants) {
                patterns.add(variant.pattern)
                sources.add(variant.source)
                variantMatcher.add(index)
                variantLiteral.add(variant.literalCount)
            }
        }
        val handle = HuabiNative.createMatcher(
            patterns = patterns.toTypedArray(),
            sources = sources.toTypedArray(),
            variantMatcher = variantMatcher.toIntArray(),
            variantLiteral = variantLiteral.toIntArray(),
            matcherIds = matcherIds.toTypedArray(),
            matcherPatternLen = patternLen.toIntArray(),
            matcherLevelRank = levelRank.toIntArray(),
            matcherSkip = skip.toBooleanArray(),
        )
        return NativeMatchers(handle, points.toTypedArray())
    }

    /**
     * Short ready-to-render lines for the word-card grammar tab / companion
     * log: "PATTERN (LEVEL) · meaning".
     */
    fun annotationsFor(context: Context, text: String, max: Int = 4): List<String> =
        matchSentence(context, text, max).map { "${it.pattern} (${it.level}) · ${it.meaning}" }

    /**
     * Grammar points for [language]: Japanese uses the bundled JLPT matcher
     * ([matchSentence]); Simplified and Traditional Chinese use
     * [ChineseGrammarDatabase], with Traditional display for [SourceLangId.ZH_HANT];
     * Thai uses the pure-Kotlin [ThaiGrammarDatabase].
     * Other source languages have no grammar library yet and return empty.
     * A null language preserves the historical Japanese behavior.
     *
     * Thai matching never touches [context], so it is safe to pass null for
     * [SourceLangId.TH] (pure-JVM callers and tests). Japanese still requires
     * a real Context and fails loudly when it is missing.
     */
    fun matchForLanguage(
        context: Context?,
        text: String,
        max: Int = 6,
        language: SourceLangId?,
    ): List<GrammarPoint> = when (language) {
        null, SourceLangId.JA -> matchSentence(
            context ?: throw IllegalArgumentException("Japanese grammar matching requires a Context"),
            text,
            max,
        )
        SourceLangId.ZH -> ChineseGrammarDatabase.matchSentence(text, max, preferTraditional = false)
        SourceLangId.ZH_HANT -> ChineseGrammarDatabase.matchSentence(text, max, preferTraditional = true)
        SourceLangId.TH -> ThaiGrammarDatabase.matchSentence(text, max)
        else -> emptyList()
    }

    /** Language-aware [annotationsFor]. */
    fun annotationsForLanguage(
        context: Context?,
        text: String,
        max: Int = 4,
        language: SourceLangId?,
    ): List<String> =
        matchForLanguage(context, text, max, language)
            .map { "${it.pattern} (${it.level}) · ${it.meaning}" }

    // ── Pattern-to-regex matching ───────────────────────────────────────

    private fun buildMatchers(points: List<GrammarPoint>): List<PatternMatcher> {
        val out = ArrayList<PatternMatcher>(points.size)
        for (p in points) {
            // Match the written pattern only. Kana readings (e.g. 〜さい（に）)
            // would match inside unrelated words such as ください.
            val variants = ArrayList<String>()
            for (alt in splitAlternatives(p.pattern)) {
                variants.add(alt)
                variants.addAll(politeVariants(alt))
            }
            val builtAlternatives = ArrayList<BuiltRegex>()
            if (p.id != "o-kudasai-honorific") {
                for (variant in variants) {
                    buildRegex(variant)?.let { builtAlternatives.add(it) }
                }
            }
            builtAlternatives.addAll(contextualVariants(p.id))
            if (builtAlternatives.isEmpty()) continue
            val maxLiteral = builtAlternatives.maxOf { it.literalCount }
            // In a multi-form entry such as "〜くて / 〜で", a bare particle
            // alternative must not fire on every で in a sentence.
            val kept = builtAlternatives.filter { it.literalCount > 1 || (it.singleParticle && maxLiteral <= 1) }
            if (kept.isEmpty()) continue
            val distinct = ArrayList<BuiltRegex>()
            val seenSources = HashSet<String>()
            for (b in kept) {
                if (seenSources.add(b.pattern)) distinct.add(b)
            }
            val bestLiteral = distinct.maxOf { it.literalCount }
            val onlyParticle = distinct.all { it.singleParticle }
            out.add(PatternMatcher(p, distinct, bestLiteral, onlyParticle))
        }
        return out
    }

    /**
     * A few grammar points have patterns that are too short or too abstract to
     * compile literally (〜ば, 〜方, 〜的, 〜おう/〜よう). These contextual
     * regexes add the reliable surfaces only: verb e-stem + ば, verb stem + 方,
     * suffix 的 + ending, and godan volitional o-row + う.
     */
    private const val CONTEXT_BA = "context:ba"
    private const val CONTEXT_OU = "context:ou"

    private fun contextualVariants(id: String): List<BuiltRegex> = when (id) {
        "ba" -> listOf(
            // Full godan e-row + ば (買えば, 書けば, 泳げば, 話せば, 待てば,
            // 死ねば, 遊べば, 読めば, 帰れば); れば also covers ichidan and
            // i-adjective ければ. えば requires the preceding kana/kanji so
            // the adverb 例えば / たとえば is not reported as a conditional;
            // the regex dialect supports no lookbehind.
            BuiltRegex("(?:[けげせぜてでねへべぺめれ]ば|[^と例]えば)", 2, false, CONTEXT_BA),
        )
        "kata" -> listOf(
            BuiltRegex("[いきぎしじちぢにひびぴみりえけげせぜてでねべめれ]方", 2, false, "context:kata"),
        )
        "teki" -> listOf(
            BuiltRegex("的(?:な|に|の|だ|で|です|じゃ)", 2, false, "context:teki"),
        )
        "ou-you" -> listOf(
            BuiltRegex("[おこごそとどのぼもろ]う", 2, false, CONTEXT_OU),
        )
        "o-kudasai-honorific" -> listOf(
            BuiltRegex("[おご][^\\s、。をがにはでとも]{1,8}ください", 4, false, "context:o-kudasai"),
        )
        "o-negau" -> listOf(
            BuiltRegex("[おご][^\\s、。をがにはでとも]{1,8}願(?:います|う|った|って|え)", 4, false, "context:o-negau"),
        )
        else -> emptyList()
    }

    private fun splitAlternatives(pattern: String): List<String> =
        splitPatternAlternatives(pattern)

    /**
     * Common polite, past, negative and contracted forms for dictionary-form
     * pattern endings, so a pattern such as 〜ことができる also matches
     * ことができます and 〜てしまう matches ちゃった in real text.
     */
    private val politeEndings: List<Pair<String, List<String>>> = listOf(
        "ざるを得ない" to listOf(
            "ざるを得なかった", "ざるを得ません", "ざるを得ませんでした", "ざるを得なく", "ざるを得ず", "ざるを得ない",
        ),
        "ずにはいられない" to listOf(
            "ずにはいられなかった", "ずにはいられません", "ないではいられない", "ないではいられなかった", "ないではいられません",
        ),
        "ずにはすまない" to listOf("ずにはすまなかった", "ずにはすみません", "ないではすまなかった"),
        "ずにはおかない" to listOf("ずにはおかなかった", "ずにはおきません", "ないではおかなかった"),
        "ことができる" to listOf("ことができます", "ことができた", "ことができました", "ことができない", "ことができません", "ことができなかった"),
        "たことがある" to listOf(
            "たことがあります", "たことがあった", "たことがありません", "たことがありませんでした",
            "たことがない", "たことがなく", "たことがなくて", "たことがあって", "たことがあり",
            "たことがあれば", "たことがあろう",
        ),
        "かもしれない" to listOf("かもしれません", "かもしれなかった", "かもしれないです"),
        "なければならない" to listOf(
            "なければなりません", "なければならなかった", "なければいけない", "なければいけません", "なければいけなかった",
            "なきゃいけない", "なきゃいけません", "なきゃいけなかった", "なきゃならない", "なきゃだめ",
            "なけりゃいけない", "なけりゃならない", "なけりゃだめ", "なきゃ",
            "なくちゃいけない", "なくちゃいけません", "なくちゃいけなかった", "なくちゃならない", "なくちゃだめ",
            "ねばならない", "ねばなりません", "ねばならなかった", "ねばならぬ",
            "なければ", "なけりゃ",
        ),
        "なくてはいけない" to listOf(
            "なくてはいけません", "なくてはいけなかった", "なくてはならない", "なくてはなりません", "なくてはならなかった", "なくては",
        ),
        "ている" to listOf(
            "ています", "ていた", "ていました", "ていない", "ていません", "ていなかった",
            "ていて", "ていれば", "ていよう", "ていましたら", "ており", "ております", "ておって", "ておった",
            "てる", "てた", "てて", "てます", "てました", "てない", "てなかった", "てなくて", "てれば", "てりゃ",
            "でいて", "でいれば", "でいよう", "でいましたら", "でおり", "でおります", "でおって", "でおった",
            "でる", "でた", "でて", "でます", "でました", "でない", "でなかった", "でなくて", "でれば", "でりゃ",
        ),
        "ていない" to listOf(
            "てない", "てなかった", "ていなかった", "ていません", "ていませんでした", "てなくて",
            "でない", "でなかった", "でいなかった", "でいません", "でいませんでした", "でなくて",
        ),
        "てはいけない" to listOf(
            "てはいけません", "てはいけなかった", "ではいけない", "ではいけません",
            "ちゃいけない", "ちゃいけません", "じゃいけない", "じゃいけません", "ちゃだめ", "じゃだめ",
        ),
        "てしまう" to listOf(
            "てしまった", "てしまいます", "てしまいました", "てしまいません", "てしまわない", "てしまおう",
            "でしまった", "でしまいます", "でしまいました", "でしまわない", "でしまおう",
            "ちゃう", "ちゃった", "ちゃって", "ちゃいます", "ちゃいました", "ちゃおう", "ちゃえ", "ちゃわない",
            "じゃう", "じゃった", "じゃって", "じゃいます", "じゃいました", "じゃおう", "じゃえ",
            "ちまう", "ちまった", "ちまって", "ちまおう", "じまう", "じまった", "じまって", "じまおう",
        ),
        "ておく" to listOf(
            "ておきます", "ておいた", "ておきました", "ておいて", "ておかない", "ておこう",
            "でおきます", "でおいた", "でおいて", "でおかない",
            "とく", "といた", "といて", "ときます", "ときました", "とこう", "とけ",
            "どく", "どいた", "どいて", "どきます", "どきました", "どこう", "どけ",
        ),
        "てみる" to listOf(
            "てみます", "てみた", "てみました", "てみて", "てみない", "てみなかった", "てみよう", "てみれば",
            "てみたい", "てみたかった", "てみたく", "てみたくて", "てみたくない", "てみたくなかった",
            "てみろ", "てみなさい", "てみたいです", "てみましょう",
            "でみます", "でみた", "でみました", "でみて", "でみない", "でみなかった", "でみよう",
            "でみたい", "でみたかった", "でみたく", "でみたくない",
        ),
        "てくる" to listOf(
            "てきます", "てきた", "てきました", "てきて", "てこない", "てこなかった", "てこよう", "てくれば",
            "できました", "できた", "できて",
        ),
        "ていく" to listOf(
            "ていきます", "ていった", "ていきました", "ていって", "ていかない", "ていこう", "ていけば",
            "てく", "てった", "てって", "てかない", "てこう",
            "でく", "でった", "でって", "でかない", "でこう",
        ),
        "てある" to listOf("てあります", "てあった", "てあって"),
        "てあげる" to listOf("てあげます", "てあげた", "てあげました", "てあげて", "てあげない", "てあげよう"),
        "てくれる" to listOf(
            "てくれます", "てくれた", "てくれました", "てくれて", "てくれない", "てくれなかった",
            "てくれません", "てくれませんでした", "てくれれば", "てくれよう", "てくれ",
        ),
        "てもらう" to listOf(
            "てもらいます", "てもらった", "てもらいました", "てもらって", "てもらえない", "てもらえなかった",
            "てもらえません", "てもらえます", "てもらえますか", "てもらえませんか", "てもらえれば",
            "てもらおう", "てもらいたい", "てもらいたかった", "てもらって",
        ),
        "てくださる" to listOf(
            "てくださいます", "てくださった", "てくださいました", "てくださって", "てくださらない",
            "てくださらなかった", "てくだされば",
        ),
        "ていただく" to listOf(
            "ていただきます", "ていただいた", "ていただきました", "ていただいて", "ていただけない",
            "ていただけなかった", "ていただけません", "ていただけます", "ていただけますか",
            "ていただけませんか", "ていただければ", "ていただきたい", "ていただきたかった",
        ),
        "たい" to listOf(
            "たく", "たくて", "たくない", "たくなかった", "たかった", "たくねえ", "たくねぇ",
            "たくありません", "たかったです", "たくないです", "たくなさそう",
        ),
        "べきではない" to listOf(
            "べきではなかった", "べきじゃない", "べきじゃなかった", "べきではありません", "べきではありませんでした",
        ),
        "すぎる" to listOf(
            "すぎます", "すぎた", "すぎました", "すぎて", "すぎない", "すぎなかった", "すぎません",
            "すぎませんでした", "すぎれば", "すぎよう", "すぎろ",
        ),
        "そうだ" to listOf("そうです", "そうだった", "そうでした", "そうな", "そうに", "そうで"),
        "ようだ" to listOf("ようです", "ようだった", "ようでした", "ようで"),
        "みたい" to listOf("みたいだ", "みたいです", "みたいな", "みたいに", "みたいだった", "みたいでした"),
        "らしい" to listOf("らしいです", "らしかった", "らしく", "らしくて"),
        "はずだ" to listOf("はずです", "はずだった", "はずでした", "はずで"),
        "つもり" to listOf("つもりだ", "つもりです", "つもりだった", "つもりでした", "つもりで"),
        "ことにする" to listOf(
            "ことにします", "ことにした", "ことにしました", "ことにして", "ことにしよう",
            "ことにしない", "ことにしなかった", "ことにすれば", "ことにしておく",
        ),
        "ことになる" to listOf(
            "ことになります", "ことになりました", "ことになった", "ことになって", "ことになろう",
            "ことになれば", "ことにならない", "ことにならなかった",
        ),
        "ようになる" to listOf(
            "ようになります", "ようになりました", "ようになった", "ようになって", "ようになろう",
            "ようになれば", "ようにならない", "ようにならなかった",
        ),
        "ようにする" to listOf(
            "ようにします", "ようにしました", "ようにした", "ようにして", "ようにしよう",
            "ようにしない", "ようにしなかった", "ようにすれば",
        ),
        "に違いない" to listOf("に違いなかった", "に違いありません", "に違いありませんでした"),
        "わけにはいかない" to listOf("わけにはいきません", "わけにはいかなかった", "わけにはいきませんでした"),
        "なくてもいい" to listOf("なくてもいいです", "なくてもよかった", "なくてもいいんだ"),
        "てもいい" to listOf("てもいいです", "てもよかった", "てもいいですか", "てもいいんだ", "でもいい", "でもよかった", "でもいいですか"),
        "てはいられない" to listOf("てはいられなかった", "てはいられません", "てはいられなくて"),
        "てやまない" to listOf("てやまなかった", "てやまぬ", "てやみません"),
        "てからというもの" to listOf("てからというものは"),
        "てもかまわない" to listOf("てもかまいません", "てもかまわなかった", "でもかまわない", "でもかまいません"),
        "てもさしつかえない" to listOf("てもさしつかえありません", "でもさしつかえない", "でもさしつかえありません"),
        "ほうがいい" to listOf("ほうがいいです", "ほうがよかった", "ほうがいいでしょう", "ほうがいいかも"),
        "ばよかった" to listOf("ばよかったです", "ばよかったのに"),
        "たらどう" to listOf("たらどうですか", "たらどうでしょう", "たらどうか"),
        "さもないと" to listOf("さもなくば", "さもなければ"),
        "ともすれば" to listOf("ともすると"),
        "べからず" to listOf("べからぬ", "べからざる"),
        "でできる" to listOf("でできます", "でできている", "でできています", "でできた", "でできていた", "でできない", "でできません"),
        "から作る" to listOf("から作ります", "から作られる", "から作られた", "から作って", "から作った", "から作りました"),
        "必要がある" to listOf("必要があります", "必要がありました", "必要があった", "必要がない", "必要がありません", "必要もない"),
        "と聞いた" to listOf("と聞きます", "と聞きました", "と聞いて", "と聞いていた"),
        "に気がつく" to listOf("に気がついた", "に気がついて", "に気がつきます", "に気がつきました", "に気がつかない", "に気がつかなかった"),
        "羽目になる" to listOf("羽目になった", "羽目になって", "羽目になります", "羽目になりました", "羽目にならない"),
        "を控えて" to listOf("を控えた", "を控えている", "を控えていて"),
        "に忍びない" to listOf("に忍びなかった", "に忍びなくて", "に忍びません"),
        "込む" to listOf("込んだ", "込んで", "込みます", "込みました", "込んでいる", "込んでいた", "込まない"),
        "と言われている" to listOf("と言われていた", "と言われています", "と言われており"),
    )

    private val trailingQualifier = Regex("[（(][^）)]*[）)]\\s*$")

    private fun politeVariants(alt: String): List<String> {
        val out = ArrayList<String>()
        // Patterns such as 〜そうだ（appearance） carry a display qualifier;
        // strip it so polite forms (そうです / そうな / らしいです) are built
        // for the actual pattern too.
        val core = alt.replace(trailingQualifier, "")
        for ((ending, replacements) in politeEndings) {
            if (ending.isNotEmpty() && core.endsWith(ending)) {
                val prefix = core.removeSuffix(ending)
                for (replacement in replacements) out.add(prefix + replacement)
            }
        }
        return out
    }

    private val singleParticles = setOf("は", "が", "を", "に", "で", "と", "も", "の", "へ", "や", "か", "ね", "よ")

    private fun buildRegex(raw: String): BuiltRegex? {
        // Remove spaces between Japanese characters; keep none in the pattern.
        val alt = raw.replace(" ", "").replace("　", "")
        if (alt.isEmpty()) return null
        val sb = StringBuilder()
        val plain = StringBuilder()
        var literal = 0
        var i = 0
        var sawSlot = false
        var afterSlot = false
        var wroteAny = false
        while (i < alt.length) {
            val c = alt[i]
            when {
                c == '〜' || c == '～' || c == '~' -> {
                    // A leading slot names the variable part BEFORE the pattern
                    // (〜すぎる); the pattern itself is what follows. Anchoring
                    // the regex at the pattern keeps its match range tight, so
                    // several patterns in one long sentence do not all appear
                    // to overlap from index zero. Internal slots stay lazy.
                    if (i > 0) sb.append(".*?")
                    sawSlot = true
                    afterSlot = true
                    i++
                }
                c == '(' || c == '（' -> {
                    val close = if (c == '(') ')' else '）'
                    val end = alt.indexOf(close, i + 1)
                    if (end < 0) {
                        i++
                        continue
                    }
                    val content = alt.substring(i + 1, end)
                    if (content.any { isJapanese(it) }) {
                        val optional = Regex.escape(content)
                        sb.append("(?:").append(optional).append(")?")
                        literal += content.count { isJapaneseLiteral(it) }
                        wroteAny = true
                    }
                    // ASCII-only parentheses are English usage hints: drop them.
                    afterSlot = false
                    i = end + 1
                }
                c == ' ' || c == '　' -> i++
                else -> {
                    val rest = alt.substring(i)
                    val voiceableTa = c == 'た' && !rest.startsWith("たい") &&
                        !rest.startsWith("たく") && !rest.startsWith("たが") &&
                        !rest.startsWith("たび") && !rest.startsWith("ため")
                    if (afterSlot && (c == 'て' || voiceableTa)) {
                        val voiced = if (c == 'て') 'で' else 'だ'
                        sb.append("(?:").append(c).append('|').append(voiced).append(')')
                    } else {
                        sb.append(Regex.escape(c.toString()))
                    }
                    plain.append(c)
                    if (isJapaneseLiteral(c)) literal++
                    wroteAny = true
                    afterSlot = false
                    i++
                }
            }
        }
        if (!wroteAny) return null
        val pattern = sb.toString()
        // Kotlin's regex engine only validates the generated surface here;
        // the Rust core compiles the same source with a Java-compatible
        // dialect translation when the matcher set is created.
        runCatching { Regex(pattern) }.getOrNull() ?: return null
        // A bare particle such as 〜は or 〜が（subject） is allowed only when
        // the whole mandatory pattern is one of the true particles.
        val singleParticle = sawSlot && plain.length == 1 && plain.toString() in singleParticles
        if (literal <= 1 && !singleParticle) return null
        return BuiltRegex(pattern, literal, singleParticle, raw)
    }

    private fun isJapanese(c: Char): Boolean {
        val code = c.code
        return code in 0x3040..0x30FF || code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF ||
            c == '々' || c == '〜' || c == '～'
    }

    private fun isJapaneseLiteral(c: Char): Boolean {
        val code = c.code
        return code in 0x3040..0x30FF || code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF || c == '々'
    }

    private fun levelRank(level: String): Int = LEVELS.indexOf(level).let { if (it < 0) LEVELS.size else it }
}

/**
 * Splits a written grammar pattern on top-level `/` alternatives while
 * keeping a slash inside a usage qualifier such as
 * 〜らしい（hearsay/conjecture） intact. Splitting inside that qualifier used
 * to turn it into two broken patterns with the English letters compiled as
 * mandatory literals, so 〜らしい never matched anything in real text.
 */
internal fun splitPatternAlternatives(pattern: String): List<String> {
    val out = ArrayList<String>()
    val sb = StringBuilder()
    var depth = 0
    for (c in pattern) {
        when (c) {
            '(', '（' -> { depth++; sb.append(c) }
            ')', '）' -> { if (depth > 0) depth--; sb.append(c) }
            '/' -> if (depth == 0) {
                val part = sb.toString().trim()
                if (part.isNotEmpty()) out.add(part)
                sb.setLength(0)
            } else {
                sb.append(c)
            }
            else -> sb.append(c)
        }
    }
    val tail = sb.toString().trim()
    if (tail.isNotEmpty()) out.add(tail)
    return out
}
