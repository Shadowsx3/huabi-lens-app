package com.huabi.lens.corpus

import android.content.Context
import com.huabi.lens.grammar.GrammarDatabase
import com.huabi.lens.grammar.GrammarPoint
import java.io.File

/** Pattern-to-surface heuristic for auditing GrammarDatabase.matchSentence hits. */
object PatternSupport {
    private val PARENS = Regex("[（(][^）)]*[）)]")
    private val SPACES = Regex("\\s+")

    /** Strip annotations/placeholders and return the literal Japanese fragments a pattern names. */
    fun fragments(pattern: String): List<String> {
        val stripped = PARENS.replace(pattern, "")
        val out = LinkedHashSet<String>()
        for (alt in stripped.split('/')) {
            for (part in alt.replace('～', '〜').split('〜')) {
                val t = SPACES.replace(part, "").trim()
                if (t.isNotEmpty()) out.add(t)
            }
        }
        return out.toList()
    }

    fun anyFragmentIn(pattern: String, text: String): Boolean = fragments(pattern).any { text.contains(it) }
    fun allFragmentsIn(pattern: String, text: String): Boolean = fragments(pattern).let { fr -> fr.isNotEmpty() && fr.all { text.contains(it) } }
}

class FpAudit(val pattern: String) {
    var hits = 0L
    val rules = Counts<String>()
    val examples = ArrayList<String>()
    fun flag(rule: String, text: String, limit: Int = 6) {
        if (rules.get(rule) == 0L && examples.size < limit) examples.add("[$rule] ${text.take(150)}")
        rules.add(rule)
    }
}

class GrammarMetrics {
    var status = "not_run"
    var error: String? = null
    var totalPoints = 0
    var sentences = 0L
    var totalHits = 0L
    var sentencesWithHits = 0L
    val hitCountHistogram = Counts<String>()
    val hitsByLevel = Counts<String>()
    val hitsByPattern = Counts<String>()
    val pointById = HashMap<String, GrammarPoint>()
    var prefixViolations = 0L
    val prefixViolationExamples = Examples()
    var capViolations = 0L
    val capViolationExamples = Examples()
    var duplicateHits = 0L
    val duplicateExamples = Examples()
    var invalidPointFields = 0L
    val invalidPointExamples = Examples()
    var bareParticleHits = 0L
    val bareParticleExamples = Examples()
    var unsupportedAny = 0L
    var unsupportedAll = 0L
    val unsupportedByPattern = Counts<String>()
    val unsupportedExamples = HashMap<String, Examples>()
    val fpAudits = HashMap<String, FpAudit>()
    val patternExamples = HashMap<String, MutableList<String>>()
    val examplesByPatternTruncated = HashMap<String, MutableList<String>>()
    var anyFragmentHits = 0L
    val timings = Timing()
    val timingsMax20 = Timing()
    val timingsSingle = Timing()

    // Case particles only: 〜より / 〜から / 〜まで are real grammar points in the bundled set.
    private val BARE_PARTICLES = setOf("は", "が", "を", "に", "で", "と", "も", "の", "へ", "や", "か", "ね", "よ")

    fun isBareParticle(p: GrammarPoint): Boolean =
        p.pattern.replace("〜", "").replace("～", "").trim() in BARE_PARTICLES

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "status" to status,
        "error" to error,
        "grammar_points_loaded" to totalPoints,
        "sentences" to sentences,
        "total_hits" to totalHits,
        "sentences_with_hits" to sentencesWithHits,
        "sentence_hit_rate" to if (sentences > 0) round3(sentencesWithHits.toDouble() / sentences) else 0.0,
        "avg_hits_per_sentence" to if (sentences > 0) round3(totalHits.toDouble() / sentences) else 0.0,
        "hit_count_histogram" to hitCountHistogram.asMap(),
        "hits_by_level" to hitsByLevel.asMap(),
        "distinct_patterns_hit" to hitsByPattern.size(),
        "top_patterns" to hitsByPattern.top(60).map { (pat, n) ->
            val ids = pointById.values.filter { it.pattern == pat }.map { "${it.id}(${it.level})" }
            linkedMapOf(
                "pattern" to pat, "hits" to n, "ids" to ids,
                "share_of_hits" to if (totalHits > 0) round3(n.toDouble() / totalHits) else 0.0,
                "examples" to (patternExamples[pat] ?: emptyList()),
            )
        },
        "pattern_hit_counts" to hitsByPattern.allSorted().associate { it.first to it.second },
        "prefix_violations" to prefixViolations,
        "prefix_violation_examples" to prefixViolationExamples.items,
        "cap_violations" to capViolations,
        "cap_violation_examples" to capViolationExamples.items,
        "duplicate_hits" to duplicateHits,
        "duplicate_examples" to duplicateExamples.items,
        "invalid_point_fields" to invalidPointFields,
        "invalid_point_examples" to invalidPointExamples.items,
        "bare_particle_hits" to bareParticleHits,
        "bare_particle_examples" to bareParticleExamples.items,
        "hits_with_any_literal_fragment" to anyFragmentHits,
        "unsupported_any_fragment_hits" to unsupportedAny,
        "unsupported_any_fragment_rate" to if (totalHits > 0) round3(unsupportedAny.toDouble() / totalHits) else 0.0,
        "unsupported_any_fragment_by_pattern" to unsupportedByPattern.allSorted().associate { it.first to it.second },
        "unsupported_any_fragment_examples" to unsupportedExamples.mapValues { it.value.items },
        "false_positive_audit" to fpAudits.values.sortedByDescending { it.rules.total() }.associate { a ->
            a.pattern to linkedMapOf(
                "hits" to a.hits, "flagged_hits" to a.rules.total(),
                "flagged_rate" to if (a.hits > 0) round3(a.rules.total().toDouble() / a.hits) else 0.0,
                "rules" to a.rules.asMap(), "examples" to a.examples,
            )
        },
        "timing_match_max6" to timings.summary(),
        "timing_match_max20" to timingsMax20.summary(),
        "timing_match_max1" to timingsSingle.summary(),
    )
}

object GrammarAnalysis {
    /** Last loaded grammar points by id (for report annotation; populated by [probe]). */
    @Volatile
    var lastPoints: Map<String, GrammarPoint> = emptyMap()

    /** Examples captured by the last completed [run] (pattern -> up to 5 sentences). */
    @Volatile
    var lastPatternExamples: Map<String, List<String>> = emptyMap()

    private fun ensureNativeLibProperty() {
        if (!System.getProperty("huabi.core.lib").isNullOrBlank()) return
        val os = System.getProperty("os.name").lowercase()
        val name = when {
            os.contains("mac") || os.contains("darwin") -> "libhuabi_core.dylib"
            os.contains("win") -> "huabi_core.dll"
            else -> "libhuabi_core.so"
        }
        val lib = File(CorpusPaths.repoRoot(), "rust/huabi-core/target/release/$name")
        if (lib.isFile) System.setProperty("huabi.core.lib", lib.absolutePath)
    }

    /** Returns null (and records a reason in [m]) when the native matcher cannot load. */
    fun probe(ctx: Context, m: GrammarMetrics = GrammarMetrics()): GrammarMetrics {
        ensureNativeLibProperty()
        try {
            val all = GrammarDatabase.all(ctx)
            m.totalPoints = all.size
            for (p in all) m.pointById[p.id] = p
            lastPoints = m.pointById
            // Probe one call so a missing native library is detected before the loop.
            GrammarDatabase.matchSentence(ctx, "私は学生です。", 6)
            m.status = "ok"
        } catch (t: Throwable) {
            m.status = "skipped"
            m.error = "${t::class.java.simpleName}: ${t.message?.take(300)}"
        }
        return m
    }

    /**
     * Runs [GrammarDatabase.matchSentence] over [sentences] (capped at
     * [maxSentences]) and audits returned hits. Returns metrics with
     * status="skipped" when the native library is unavailable.
     */
    fun run(ctx: Context, sentences: List<CorpusSentence>, maxSentences: Int = Int.MAX_VALUE, m: GrammarMetrics = probe(ctx)): GrammarMetrics {
        if (m.status != "ok") return m
        val levels = GrammarDatabase.LEVELS.toSet()
        var n = 0
        for (s in sentences) {
            if (n++ >= maxSentences) break
            val text = s.ja
            m.sentences++
            val hits6 = try {
                m.timings.time { GrammarDatabase.matchSentence(ctx, text, 6) }
            } catch (t: Throwable) {
                m.status = "failed"
                m.error = "${t::class.java.simpleName}: ${t.message}"
                return m
            }
            val hits20 = try {
                m.timingsMax20.time { GrammarDatabase.matchSentence(ctx, text, 20) }
            } catch (t: Throwable) {
                m.status = "failed"
                m.error = "${t::class.java.simpleName}: ${t.message}"
                return m
            }
            if (hits6.size > 6) {
                m.capViolations++
                m.capViolationExamples.add("hits=${hits6.size} :: ${text.take(100)}")
            }
            if (hits20.size > 20) {
                m.capViolations++
                m.capViolationExamples.add("max20 hits=${hits20.size} :: ${text.take(100)}")
            }
            if (hits6.map { it.id } != hits20.take(6).map { it.id }) {
                m.prefixViolations++
                m.prefixViolationExamples.add("max6=${hits6.map { it.pattern }} max20[0..5]=${hits20.take(6).map { it.pattern }} :: ${text.take(100)}")
            }
            if (m.sentences <= 400L) {
                val hits1 = m.timingsSingle.time { GrammarDatabase.matchSentence(ctx, text, 1) }
                if (hits1.map { it.id } != hits6.take(1).map { it.id } || hits1.size > 1) {
                    m.prefixViolations++
                    m.prefixViolationExamples.add("max1=${hits1.map { it.pattern }} max6[0]=${hits6.take(1).map { it.pattern }} :: ${text.take(100)}")
                }
            }
            m.totalHits += hits6.size
            if (hits6.isNotEmpty()) m.sentencesWithHits++
            m.hitCountHistogram.add(hits6.size.toString())
            val seenIds = HashSet<String>()
            for (p in hits6) {
                if (!seenIds.add(p.id)) {
                    m.duplicateHits++
                    m.duplicateExamples.add("${p.pattern} :: ${text.take(100)}")
                }
                if (p.id.isEmpty() || p.pattern.isBlank() || p.meaning.isBlank() || p.level !in levels) {
                    m.invalidPointFields++
                    m.invalidPointExamples.add("id=${p.id} pattern=${p.pattern} level=${p.level}")
                }
                if (m.isBareParticle(p)) {
                    m.bareParticleHits++
                    m.bareParticleExamples.add("${p.pattern} :: ${text.take(100)}")
                }
                m.hitsByLevel.add(p.level)
                m.hitsByPattern.add(p.pattern)
                val examples = m.patternExamples.getOrPut(p.pattern) { ArrayList() }
                if (examples.size < 5) examples.add(text.take(160))
                if (PatternSupport.anyFragmentIn(p.pattern, text)) {
                    m.anyFragmentHits++
                } else {
                    m.unsupportedAny++
                    m.unsupportedByPattern.add(p.pattern)
                    m.unsupportedExamples.getOrPut(p.pattern) { Examples(6) }.add(text.take(140))
                }
                // Automated false-positive audit rules (heuristics; examples are for manual review).
                val audit = m.fpAudits.getOrPut(p.pattern) { FpAudit(p.pattern) }
                audit.hits++
                for (rule in GrammarFpRules.flag(p.pattern, text)) audit.flag(rule, text)
            }
        }
        lastPatternExamples = m.patternExamples.mapValues { it.value.toList() }
        return m
    }
}

/** Heuristic false-positive detectors for GrammarDatabase.matchSentence hits. */
object GrammarFpRules {
    private val PARENS = Regex("[（(][^）)]*[）)]")

    private fun occurrences(text: String, needle: String): List<Int> {
        val out = ArrayList<Int>()
        var i = text.indexOf(needle)
        while (i >= 0) { out.add(i); i = text.indexOf(needle, i + 1) }
        return out
    }

    /** True when position [at] sits inside a （…） or (…) parenthetical gloss. */
    private fun insideParens(text: String, at: Int): Boolean {
        var depth = 0
        for (i in 0 until at) {
            when (text[i]) { '（', '(' -> depth++; '）', ')' -> if (depth > 0) depth-- }
        }
        return depth > 0
    }

    private fun kanaFragments(pattern: String): List<String> =
        PatternSupport.fragments(pattern).filter { f -> f.isNotEmpty() && f.all { it in '\u3040'..'\u30ff' || it == 'ー' } }

    /**
     * Hits where every occurrence of every kana-only literal fragment of the
     * pattern lies inside a parenthetical reading gloss, e.g.
     * 白河天皇（しらかわてんのう） matching 〜おう / 〜よう on てんのう.
     */
    fun onlyInsideParentheses(pattern: String, text: String): Boolean {
        val frags = kanaFragments(pattern)
        if (frags.isEmpty()) return false
        var sawAny = false
        for (f in frags) {
            val occ = occurrences(text, f)
            if (occ.isEmpty()) continue
            sawAny = true
            if (occ.any { !insideParens(text, it) }) return false
        }
        return sawAny
    }

    private val CONTRAST_NONI = listOf(
        "のに対し", "のに比", "のに伴", "のに合わ", "のに応じ", "のに加え", "のに基づ", "のに代わ",
        "のに向け", "のに向か", "のに続い", "のに反し", "のに先立", "のに際", "のに先駆", "のに照ら",
        "のに準じ", "のに即し", "のに沿っ", "のに従っ", "のにあたっ", "のに先ん", "のによって",
    )
    private val SUGGESTION_AFTER_DEMO = listOf("どう", "いかが", "ません", "いい", "いかん", "お願い", "いかがですか")

    fun flag(pattern: String, text: String): List<String> {
        val out = ArrayList<String>(2)
        if (onlyInsideParentheses(pattern, text)) out.add("all_kana_fragments_only_inside_parenthetical_gloss")
        when (pattern) {
            "〜上（に）" -> {
                val valid = listOf("上に", "上で", "上の", "上にも", "上には", "上での", "上では")
                if (valid.none { text.contains(it) }) out.add("ue_without_ue_ni_or_ue_de_or_ue_no")
            }
            "〜より" -> {
                val occ = occurrences(text, "より")
                if (occ.isNotEmpty() && occ.all { it > 0 && text[it - 1] == 'に' }) out.add("yori_only_inside_niyori")
            }
            "〜のに（although）" -> {
                val occ = occurrences(text, "のに")
                if (occ.isNotEmpty() && occ.all { at ->
                        CONTRAST_NONI.any { text.startsWith(it, at) } || (at > 0 && text[at - 1] == 'も')
                    }
                ) out.add("noni_is_mono_ni_or_no_ni_contrast")
            }
            "〜しか〜ない" -> {
                val occ = occurrences(text, "しか")
                if (occ.isNotEmpty() && occ.all { at ->
                        val next = text.getOrNull(at + 2)
                        next == 'し' || next == 'も'
                    }
                ) out.add("shika_inside_shikashi_or_shikamo")
            }
            "〜さえ" -> {
                val occ = occurrences(text, "さえ")
                if (occ.isNotEmpty() && occ.all { at -> at > 0 && listOf("押さえ", "抑さえ", "こさえ").any { text.startsWith(it, at - 1) } }) {
                    out.add("sae_inside_verb_osasae_kosae")
                }
            }
            "〜すら" -> {
                val occ = occurrences(text, "すら")
                if (occ.isNotEmpty() && occ.all { at ->
                        (at >= 2 && text.startsWith("ひたすら", at - 2)) || (at >= 3 && text.startsWith("うっすら", at - 3))
                    }
                ) out.add("sura_inside_hitasura_or_ussura")
            }
            "〜以上（は）" -> {
                val occ = occurrences(text, "以上")
                if (occ.isNotEmpty() && occ.all { at ->
                        val after = text.substring(at + 2, minOf(text.length, at + 5))
                        listOf("の", "に", "を", "まで", "で", "も").any { after.startsWith(it) }
                    }
                ) out.add("ijou_quantity_or_scope_usage")
            }
            "〜なり" -> {
                val occ = occurrences(text, "なり")
                if (occ.isNotEmpty() && occ.all { at -> at > 0 && text[at - 1] in "とにく" }) out.add("nari_is_copula_become_to_nari_ni_nari")
            }
            "〜ものを" -> {
                val occ = occurrences(text, "ものを")
                if (occ.isNotEmpty() && occ.all { at ->
                        val after = text.getOrNull(at + 3)
                        after != null && after !in "。、！？!?…」』）) \n"
                    }
                ) out.add("mono_o_object_or_nominalizer")
            }
            "〜っけ" -> {
                val occ = occurrences(text, "っけ")
                if (occ.isNotEmpty() && occ.all { at -> at > 0 && text[at - 1] in "あこし" }) out.add("kke_inside_lexical_word")
            }
            "〜とか（hearsay）" -> {
                val occ = occurrences(text, "とか")
                if (occ.isNotEmpty() && occ.all { at -> at >= 2 && text.startsWith("なんとか", at - 2) }) out.add("toka_inside_nantoka")
            }
            "〜てある" -> {
                if (!text.contains("てある") && text.contains("である")) out.add("te_aru_matched_copula_de_aru")
            }
            "お〜する" -> {
                if (!Regex("[おご][^、。！？\\sをがにではもとへや]{1,8}する").containsMatchIn(text)) {
                    out.add("o_suru_no_adjacent_honorific_stem")
                }
            }
            "〜でも（suggestion）" -> {
                val occ = occurrences(text, "でも")
                if (occ.isNotEmpty() && occ.none { at ->
                        val after = text.substring(at + 2, minOf(text.length, at + 2 + 10))
                        SUGGESTION_AFTER_DEMO.any { after.startsWith(it) || after.contains(it) }
                    }
                ) out.add("demo_without_suggestion_marker")
            }
            "〜ます" -> {
                val occ = occurrences(text, "ます")
                if (occ.isNotEmpty() && occ.all { at -> text.startsWith("ますます", at) || (at >= 2 && text.startsWith("ますます", at - 2)) }) {
                    out.add("masu_only_in_masumasu")
                }
            }
            "〜ものだから / 〜もので" -> {
                val hasCausal = Regex("もので[、。]|ものですから|ものだから|ものでした").containsMatchIn(text)
                val hasCopulaMono = listOf("ものである", "ものであった", "ものであり", "ものでも", "ものでは", "もので、").any { text.contains(it) }
                if (hasCopulaMono && !hasCausal) out.add("monode_is_copula_mono_de_aru")
            }
        }
        return out
    }
}
