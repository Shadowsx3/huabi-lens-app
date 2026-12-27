package com.huabi.lens.language.tatoeba

import java.util.Locale

/**
 * Pure, deterministic filter and ranker for Tatoeba example sentence pairs.
 *
 * The filter is intentionally conservative: it keeps only complete,
 * medium-length, neutral examples that actually contain the looked-up word
 * (or a conservative inflection / reading), removes duplicates and
 * near-duplicates, and ranks the clearest everyday sentences first. When
 * everything is filtered out it returns an empty list; callers already
 * treat an empty result as "no Tatoeba examples" (hide the group or fall
 * back to the entry's own examples).
 *
 * No Android APIs are used here, so the whole pipeline is plain JUnit
 * testable. Japanese-specific rules run only when the source language is
 * Japanese; English-specific rules run only when the target is English.
 * Other language pairs still get generic length, script-noise, duplicate
 * and target-containment filtering.
 */
object TatoebaExampleFilter {

    data class Example(val source: String, val target: String)

    const val DEFAULT_MAX_RESULTS = 5
    const val MAX_SOURCE_CHARS = 120
    const val MAX_TARGET_CHARS = 200
    const val MAX_TARGET_WORDS = 22
    const val MIN_SOURCE_CONTENT_CHARS = 4
    const val MIN_TARGET_WORDS = 2
    const val MIN_SCORE = 60

    private const val MAX_SOURCE_LATIN = 12
    private const val MAX_SOURCE_DIGITS = 4

    private val URL_OR_EMAIL = Regex("https?://|www\\.|[\\w.+-]+@[\\w-]+\\.[\\w.]+", RegexOption.IGNORE_CASE)
    private val HANDLE = Regex("(?<![A-Za-z0-9_])@[A-Za-z0-9_]{2,}")
    private val PHONE = Regex("(?<!\\d)(?:\\+?\\d[\\d\\-() ]{9,}\\d)(?!\\d)")
    private val HTML_TAG = Regex("<[^>]{1,40}>")
    private val REPEAT_PUNCT_HARD = Regex("[!?！？]{3,}|[。、]{4,}|…{3,}")
    private val REPEAT_PUNCT_MILD = Regex("[!?！？]{2,}|[。、]{3,}")
    private val WEIRD = Regex("[\\uFFFD\\u0000]")
    private val EMOJI = Regex("[\\u2600-\\u27BF\\uD83C-\\uDBFF\\uDC00-\\uDFFF]")
    private val LONG_LATIN_WORD = Regex("[A-Za-z]{12,}")
    private val SENTENCE_END_GROUP = Regex("[。！？!?]+")

    private data class Scored(
        val example: Example,
        val score: Int,
        val index: Int,
        val matchKind: TatoebaJapaneseMatch.Kind,
    )
    private data class Assessment(
        val score: Int,
        val rejected: Boolean,
        val matchKind: TatoebaJapaneseMatch.Kind = TatoebaJapaneseMatch.Kind.NONE,
    )

    fun filterAndRank(
        examples: List<Example>,
        word: String? = null,
        reading: String? = null,
        sourceLang: String = "ja",
        targetLang: String = "en",
        maxResults: Int = DEFAULT_MAX_RESULTS,
    ): List<Example> {
        if (examples.isEmpty() || maxResults <= 0) return emptyList()
        val src = sourceLang.trim().lowercase(Locale.ROOT)
        val tgt = targetLang.trim().lowercase(Locale.ROOT)
        val jaSource = src == "ja" || src == "jpn"
        val enSource = src == "en" || src == "eng"
        val enTarget = tgt == "en" || tgt == "eng"
        val jaTarget = tgt == "ja" || tgt == "jpn"
        val targetWord = word?.trim()?.takeIf { it.isNotEmpty() }
        val targetReading = reading?.trim()?.takeIf { it.isNotEmpty() }

        val scored = ArrayList<Scored>(examples.size)
        examples.forEachIndexed { index, raw ->
            val example = Example(
                source = TatoebaText.normalizeDisplay(raw.source),
                target = TatoebaText.normalizeDisplay(raw.target),
            )
            val assessment = assess(
                example = example,
                word = targetWord,
                reading = targetReading,
                jaSource = jaSource,
                enSource = enSource,
                enTarget = enTarget,
                jaTarget = jaTarget,
            )
            if (!assessment.rejected) {
                scored += Scored(example, assessment.score, index, assessment.matchKind)
            }
        }
        scored.sortWith(compareByDescending<Scored> { it.score }.thenBy { it.index })

        val accepted = ArrayList<Scored>(minOf(maxResults, scored.size))
        for (candidate in scored) {
            if (accepted.any { isDuplicate(candidate, it, enSource, enTarget) }) continue
            accepted += candidate
            if (accepted.size >= maxResults) break
        }
        return accepted.map { it.example }
    }

    private fun assess(
        example: Example,
        word: String?,
        reading: String?,
        jaSource: Boolean,
        enSource: Boolean,
        enTarget: Boolean,
        jaTarget: Boolean,
    ): Assessment {
        val source = example.source
        val target = example.target
        if (source.isEmpty() || target.isEmpty()) return REJECT
        if (source.length > MAX_SOURCE_CHARS) return REJECT
        if (target.length > MAX_TARGET_CHARS) return REJECT

        val srcContent = TatoebaText.contentLength(source)
        val minSourceContent = if (jaSource) MIN_SOURCE_CONTENT_CHARS else 2
        if (srcContent < minSourceContent) return REJECT
        if (TatoebaText.contentLength(target) < 2) return REJECT

        val targetWords = TatoebaText.words(target).size
        if (enTarget) {
            if (targetWords < MIN_TARGET_WORDS || targetWords > MAX_TARGET_WORDS) return REJECT
            if (!TatoebaText.hasLatinLetter(target)) return REJECT
            if (TatoebaText.hasJapanese(target)) return REJECT
            if (isAllCaps(target)) return REJECT
        } else {
            if (targetWords > 40) return REJECT
        }

        if (jaSource) {
            if (!TatoebaText.hasJapanese(source)) return REJECT
            if (!endsCompleteJapanese(source)) return REJECT
            if (endsWithDanglingParticle(source)) return REJECT
            if (TatoebaText.hiraganaCount(source) == 0) return REJECT
            if (hasMultipleJapaneseSentences(source)) return REJECT
            val latin = TatoebaText.latinCount(source)
            if (latin > MAX_SOURCE_LATIN) return REJECT
            if (latin >= 5 && latin * 2 > srcContent) return REJECT
            if (LONG_LATIN_WORD.containsMatchIn(source)) return REJECT
            if (TatoebaText.digitCount(source) > MAX_SOURCE_DIGITS) return REJECT
        }

        if (hasNoise(source) || hasNoise(target)) return REJECT

        var matchKind = TatoebaJapaneseMatch.Kind.NONE
        if (word != null || reading != null) {
            if (jaSource) {
                val match = TatoebaJapaneseMatch.match(source, word, reading)
                if (match.kind == TatoebaJapaneseMatch.Kind.NONE) return REJECT
                matchKind = match.kind
            } else {
                val needle = word ?: reading ?: return REJECT
                if (!containsGenericTarget(source, needle)) return REJECT
                matchKind = TatoebaJapaneseMatch.Kind.EXACT
            }
        }

        val policy = TatoebaContentPolicy.evaluate(
            source = source,
            target = target,
            jaSource = jaSource,
            enTarget = enTarget,
            enSource = enSource,
            jaTarget = jaTarget,
            word = word,
            reading = reading,
        )
        if (policy.rejected) return REJECT

        val names = TatoebaContentPolicy.assessNames(
            source = source,
            target = target,
            jaSource = jaSource,
            enTarget = enTarget,
            word = word,
            reading = reading,
        )
        if (names.rejected) return REJECT

        var score = 100
        score += when (matchKind) {
            TatoebaJapaneseMatch.Kind.EXACT -> 30
            TatoebaJapaneseMatch.Kind.INFLECTED -> 18
            TatoebaJapaneseMatch.Kind.READING -> 10
            TatoebaJapaneseMatch.Kind.NONE -> 0
        }
        score += when {
            srcContent in 8..40 -> 12
            srcContent in 5..7 || srcContent in 41..60 -> 6
            srcContent in 61..90 -> 0
            else -> -8
        }
        if (enTarget) {
            score += when {
                targetWords in 4..14 -> 8
                targetWords in 2..3 || targetWords in 15..18 -> 2
                else -> -6
            }
        }
        if (jaSource) {
            if (source.endsWith("。")) score += 3
            val hiragana = TatoebaText.hiraganaCount(source)
            if (hiragana >= 2) score += 4 else if (hiragana == 1) score += 1
            if (TatoebaText.kanjiCount(source) > 12) score -= 5
            val commas = source.count { it == '、' || it == ',' }
            if (commas > 2) score -= 5
        }
        val sentenceCount = SENTENCE_END_GROUP.findAll(source).count()
        if (sentenceCount <= 1) score += 4
        if (TatoebaText.digitCount(source) >= 3) score -= 5
        if (REPEAT_PUNCT_MILD.containsMatchIn(source) || REPEAT_PUNCT_MILD.containsMatchIn(target)) {
            score -= 8
        }

        val totalSoft = policy.softPenalty + names.penalty
        if (totalSoft >= TatoebaContentPolicy.MAX_SOFT_PENALTY) return REJECT
        score -= totalSoft
        if (score < MIN_SCORE) return REJECT
        return Assessment(score, false, matchKind)
    }

    private fun hasNoise(text: String): Boolean =
        URL_OR_EMAIL.containsMatchIn(text) ||
            HANDLE.containsMatchIn(text) ||
            PHONE.containsMatchIn(text) ||
            HTML_TAG.containsMatchIn(text) ||
            REPEAT_PUNCT_HARD.containsMatchIn(text) ||
            WEIRD.containsMatchIn(text) ||
            EMOJI.containsMatchIn(text)

    private fun endsCompleteJapanese(text: String): Boolean {
        if (text.isEmpty()) return false
        val last = text.last()
        if (last in "。！？!?…") return true
        if (last in "」』）)]\"”’") {
            val prev = text.dropLast(1).lastOrNull() ?: return false
            return prev in "。！？!?…"
        }
        return false
    }

    private fun endsWithDanglingParticle(text: String): Boolean {
        var end = text.length
        while (end > 0 && text[end - 1] in "。！？!?…」』）)]\"”’") end--
        if (end == 0) return true
        return text[end - 1] in "はがをにでとへもや"
    }

    private fun hasMultipleJapaneseSentences(text: String): Boolean {
        val count = SENTENCE_END_GROUP.findAll(text).count()
        if (count <= 1) return false
        if (count > 2) return true
        val hasQuote = text.any { it in "「」『』\"”’" }
        return !hasQuote
    }

    private fun isAllCaps(text: String): Boolean {
        var letters = 0
        var upper = 0
        for (ch in text) {
            if (ch in 'A'..'Z') {
                letters++
                upper++
            } else if (ch in 'a'..'z') {
                letters++
            }
        }
        return letters >= 8 && upper * 10 >= letters * 7
    }

    private fun containsGenericTarget(source: String, word: String): Boolean {
        val foldedSource = TatoebaText.fold(source)
        val foldedWord = TatoebaText.fold(word)
        if (foldedWord.isEmpty()) return true
        val hasLatin = foldedWord.any { it in 'a'..'z' }
        if (hasLatin) {
            val regex = Regex("(?<![a-z])" + Regex.escape(foldedWord) + "(?![a-z])")
            return regex.containsMatchIn(foldedSource)
        }
        return foldedSource.contains(foldedWord)
    }

    private fun isDuplicate(
        a: Scored,
        b: Scored,
        enSource: Boolean,
        enTarget: Boolean,
    ): Boolean {
        if (sameText(a.example.source, b.example.source, useEnglishStems = enSource, useBigrams = !enSource)) {
            return true
        }
        if (!sameText(a.example.target, b.example.target, useEnglishStems = enTarget, useBigrams = !enTarget)) {
            return false
        }
        // Identical translation text is always redundant.
        if (TatoebaText.duplicateKey(a.example.target) == TatoebaText.duplicateKey(b.example.target)) {
            return true
        }
        // Dictionary form and an inflected form of the target are distinct
        // examples even when their English translations are close
        // (弾く "She plays the piano." vs 弾いた "She played the piano.").
        val exactVsInflected =
            (a.matchKind == TatoebaJapaneseMatch.Kind.EXACT && b.matchKind == TatoebaJapaneseMatch.Kind.INFLECTED) ||
                (a.matchKind == TatoebaJapaneseMatch.Kind.INFLECTED && b.matchKind == TatoebaJapaneseMatch.Kind.EXACT)
        if (exactVsInflected) return false
        return true
    }

    private fun sameText(
        a: String,
        b: String,
        useEnglishStems: Boolean,
        useBigrams: Boolean,
    ): Boolean {
        val keyA = TatoebaText.duplicateKey(a)
        val keyB = TatoebaText.duplicateKey(b)
        if (keyA == keyB) return true
        if (keyA.isEmpty() || keyB.isEmpty()) return false
        if (useEnglishStems) {
            val wordsA = TatoebaText.englishStemWords(a)
            val wordsB = TatoebaText.englishStemWords(b)
            if (wordsA == wordsB) return true
            if (wordsA.isNotEmpty() && wordsB.isNotEmpty()) {
                if (TatoebaText.jaccard(wordsA.toSet(), wordsB.toSet()) >= 0.75) return true
                val joinedA = wordsA.joinToString(" ")
                val joinedB = wordsB.joinToString(" ")
                if (isContainedEnough(joinedA, joinedB)) return true
            }
        }
        if (useBigrams) {
            // 0.80, not 0.70: 彼女はピアノを弾く。 and 彼女はピアノを弾いた。
            // differ only in the target's inflection (0.70 Jaccard) and both
            // are useful examples; exact/near-exact repeats still collapse.
            if (TatoebaText.jaccard(TatoebaText.bigrams(a), TatoebaText.bigrams(b)) >= 0.80) return true
            if (keyA.length >= 4 && keyB.length >= 4 && isContainedEnough(keyA, keyB)) return true
        }
        return false
    }

    private fun isContainedEnough(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        if (!a.contains(b) && !b.contains(a)) return false
        val shorter = minOf(a.length, b.length)
        val longer = maxOf(a.length, b.length)
        return shorter * 10 >= longer * 7
    }

    private val REJECT = Assessment(0, true)
}
