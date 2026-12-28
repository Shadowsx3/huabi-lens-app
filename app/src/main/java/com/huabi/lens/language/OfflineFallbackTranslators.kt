package com.huabi.lens.language

import android.util.Log
import com.huabi.lens.translation.TranslationBackend
import com.huabi.lens.translation.TranslationBackendRegistry
import java.util.Locale

/**
 * Resolves "the offline fallback translator" for a (source, target) pair — the
 * single entry point every word-tap / definition path uses instead of reaching
 * for ML Kit directly. Opaque to consumers: they never learn whether Bergamot or
 * ML Kit answered.
 *
 * Used for BOTH directions a lookup needs:
 *  - headword + example translation (source→target): [DefinitionResolver] Tier 2
 *    and [DefinitionResolver.translateExamples];
 *  - definition glossing (en→target): [DefinitionResolver] Tier 3 and the
 *    word-detail example fallback — just [forTarget], i.e. `forPair("en", target)`.
 *
 * The fallback is a **waterfall over the backends that opt into**
 * [com.huabi.lens.translation.TranslationBackend.usableAsOfflineFallback] — the
 * fast on-device NMT tier (Bergamot / "Firefox Translations") and the ML Kit floor,
 * never the slow on-device LLM tiers (Gemma/HyMt/Qwen) or the online backends —
 * tried in registry priority order. Bergamot (priority 28) wins whenever its model
 * for the pair is installed (single hop or English pivot — see
 * [com.huabi.lens.translation.BergamotBackend.isUsable]); ML Kit (priority 30) is
 * the floor and is always usable (it lazily downloads on first translate). Each
 * [WordTranslator.translate] tries each usable candidate and falls through on
 * failure; if all fail (or the category is empty) it throws, and the caller's catch
 * surfaces the original text.
 *
 * No backend is special-cased — dropping ML Kit from a build, or adding another fast
 * offline tier, needs no change here. One consequence: routing through MlKitBackend
 * means a fallback translate can trigger an on-demand ML Kit model download, exactly
 * as the main translation waterfall already does.
 *
 * The candidate set is resolved once per returned translator (lazy, SYNCHRONIZED) so
 * Bergamot's on-disk install probe in `isUsable` runs at most once per lookup, not
 * per sense. Every [DefinitionResolver] call site dispatches its lookup to
 * Dispatchers.IO, so the probe never runs on the main thread, and it is skipped
 * entirely when a word resolves from the native target pack (Tier 1) and nothing is
 * translated.
 */
object OfflineFallbackTranslators {
    private const val TAG = "OfflineFallbackXlt"

    /** The offline fallback translator for [source]→[target], or null when the two
     *  are equal (nothing to translate). The returned [WordTranslator] waterfalls over
     *  the offline-fallback backends in priority order (Bergamot first, ML Kit floor;
     *  on-device LLMs and online backends excluded), so consumers never learn which
     *  engine answered. */
    fun forPair(source: String, target: String): WordTranslator? {
        if (isSameTranslationLanguage(source, target)) return null
        val sourceCode = canonicalTranslationCode(source)
        val targetCode = canonicalTranslationCode(target)
        val candidates = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            offlineFallbackCandidates(sourceCode, targetCode)
        }
        return WordTranslator { text -> waterfall(candidates.value, text, sourceCode, targetCode, sentence = false) }
    }

    /** Definition-gloss direction (English definitions → [target]). Equivalent to
     *  `forPair("en", target)`. */
    fun forTarget(target: String): WordTranslator? = forPair("en", target)

    /**
     * Offline translator for full sentences (News study reader, game dialogue
     * panel): the fast NMT tier first, then any enabled on-device LLM the user
     * installed. Still never online; word-tap glosses keep [forPair] so a popup
     * never stalls on a slow generation.
     */
    fun forSentencePair(source: String, target: String): WordTranslator? {
        if (isSameTranslationLanguage(source, target)) return null
        val sourceCode = canonicalTranslationCode(source)
        val targetCode = canonicalTranslationCode(target)
        val candidates = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            sentenceFallbackCandidates(sourceCode, targetCode)
        }
        return WordTranslator { text -> waterfall(candidates.value, text, sourceCode, targetCode, sentence = true) }
    }

    /**
     * Same-language guard for the pair entry points. Exact tag equality is
     * unchanged; Thai additionally collapses locale variants (`th`, `th-TH`,
     * `th_TH`) because Thai has one translation code and region tags must not
     * trigger a pointless `th`→`th-TH` NMT/model download (or a Thai→Thai
     * round trip through Tier 2 definitions).
     */
    internal fun isSameTranslationLanguage(source: String, target: String): Boolean {
        fun norm(tag: String) = tag.trim().replace('_', '-').lowercase(Locale.ROOT)
        val s = norm(source)
        val t = norm(target)
        if (s == t) return true
        return s.substringBefore('-') == "th" && t.substringBefore('-') == "th"
    }

    /**
     * Backend language codes are bare ISO tags (`th`, not `th-TH`/`th_TH`).
     * Collapse a region/underscore-qualified Thai tag to `th` so ML Kit and
     * other backends get a code they accept; every other tag is passed
     * through untouched (Chinese script tags keep their existing handling).
     */
    internal fun canonicalTranslationCode(tag: String): String {
        val trimmed = tag.trim()
        val primary = trimmed.replace('_', '-').substringBefore('-')
        return if (primary.equals("th", ignoreCase = true)) "th" else tag
    }

    /** Tries each offline-fallback candidate (priority order) for [source]→[target],
     *  falling through on failure. Throws if none succeed — the caller's catch then
     *  surfaces the original text. Cancellation always propagates. */
    private suspend fun waterfall(
        candidates: List<TranslationBackend>,
        text: String,
        source: String,
        target: String,
        sentence: Boolean,
    ): String {
        var lastError: Exception? = null
        for (backend in candidates) {
            try {
                val raw = backend.translate(text, source, target)
                // Sentence-tier output gets the shared conservative cleanup
                // (trim, spaced ellipsis, dangling punctuation, first-letter
                // capitalization). Word-tap glosses are left verbatim.
                val translated = if (sentence) {
                    ShortLineTranslation.cleanNmtOutput(raw)
                } else {
                    raw
                }
                if (isDegenerateTranslation(raw) ||
                    (sentence && isDegenerateTranslation(translated))
                ) {
                    lastError = IllegalStateException("degenerate output from ${backend.id}")
                    Log.d(TAG, "offline fallback ${backend.id} returned degenerate output for $source->$target; trying next")
                    continue
                }
                return translated
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                Log.d(TAG, "offline fallback ${backend.id} failed for $source->$target; trying next", e)
            }
        }
        throw lastError ?: IllegalStateException("no offline fallback backend for $source->$target")
    }

    /** Known tiny-NMT hallucinations that are too short for the repetition
     *  heuristic below (Bergamot turns "おんなのこ" into "nyako"). */
    private val KNOWN_HALLUCINATIONS = setOf("nyako")

    /**
     * Rejects hallucinated/garbled outputs such as "nyako!" or
     * "shhhhhhhhhhhhhhhh" from a weak offline NMT model on an unrecognized
     * word, so the waterfall can try the next backend or surface a retry
     * instead of showing nonsense. Valid short outputs ("Girl!", "女孩",
     * "여자", "12:30") pass untouched.
     */
    internal fun isDegenerateTranslation(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return true
        // Punctuation/symbol-only noise is not a translation.
        if (trimmed.none { it.isLetterOrDigit() }) return true
        val letters = trimmed.lowercase(Locale.ROOT).filter { it.isLetter() }
        // Digit-only lines ("12:30") are meaningful and not degenerate.
        if (letters.isEmpty()) return false
        if (letters in KNOWN_HALLUCINATIONS) return true
        if (letters.length < 8) return false
        val counts = letters.groupingBy { it }.eachCount()
        val maxCount = counts.values.maxOrNull() ?: 0
        if (counts.size <= 2 && maxCount >= 6) return true
        if (maxCount.toFloat() / letters.length >= 0.55f) return true
        // A normal English prefix followed by a looping NMT run of one kana
        // ("I said, ちさなひりととししりととしししし...") slips past the
        // whole-string ratio. Judge each CJK run on its own as well.
        if (hasRepeatedCjkRun(trimmed)) return true
        return hasRepeatedThaiRun(trimmed)
    }

    /** True for a CJK kana/Han run that loops on one character or bigram,
     *  the characteristic failure of tiny NMT models on fragmented input.
     *  Thresholds are conservative so real names and repeated words pass. */
    private fun hasRepeatedCjkRun(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (!isCjkLetter(c)) {
                i++
                continue
            }
            var j = i + 1
            while (j < text.length && isCjkLetter(text[j])) j++
            val run = text.substring(i, j)
            if (run.length >= 8) {
                val counts = run.groupingBy { it }.eachCount()
                val maxCount = counts.values.maxOrNull() ?: 0
                if (run.length >= 12 && maxCount.toFloat() / run.length >= 0.38f) return true
                if (counts.size <= 3 && maxCount >= 5) return true
                val bigrams = HashMap<String, Int>()
                for (k in 0 until run.length - 1) {
                    val bg = run.substring(k, k + 2)
                    val n = (bigrams[bg] ?: 0) + 1
                    bigrams[bg] = n
                    if (n >= 4) return true
                }
            }
            i = j
        }
        return false
    }

    private fun isCjkLetter(c: Char): Boolean =
        c in '\u3040'..'\u30ff' || c in '\u4e00'..'\u9fff' ||
            c in '\u3400'..'\u4dbf' || c in '\uac00'..'\ud7a3'

    /**
     * Thai counterpart of [hasRepeatedCjkRun]: Thai is normally written without
     * spaces, so a looping tiny-NMT output ("สวัสดีสวัสดีสวัสดีสวัสดี" or a run
     * of one repeated consonant) arrives as one long script run. Judge contiguous
     * Thai runs on their letters only (combining vowels/tone marks excluded so
     * they cannot mask a loop), with conservative thresholds that leave real
     * Thai prose, doubled words and polite particles (ครับ/ค่ะ) untouched.
     */
    private fun hasRepeatedThaiRun(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            if (!isThaiRunChar(text[i])) {
                i++
                continue
            }
            var j = i + 1
            while (j < text.length && isThaiRunChar(text[j])) j++
            val letters = text.substring(i, j).filter { it.isLetter() }
            if (letters.length >= 8) {
                val counts = letters.groupingBy { it }.eachCount()
                val maxCount = counts.values.maxOrNull() ?: 0
                if (maxCount >= 5 && maxCount.toFloat() / letters.length >= 0.45f) return true
                if (REPEATED_THAI_CHUNK.containsMatchIn(letters)) return true
            }
            i = j
        }
        return false
    }

    private fun isThaiRunChar(c: Char): Boolean =
        c in THAI_RANGE && !c.isDigit()

    private val REPEATED_THAI_CHUNK = Regex("""(.{1,4})\1{3,}""")
}

/**
 * The offline-fallback backend candidates for [source]→[target], in registry
 * priority order (Bergamot before the ML Kit floor). The ONE definition of the
 * candidate set, shared by [OfflineFallbackTranslators] (opaque word-tap
 * waterfall, download-on-demand allowed) and
 * [com.huabi.lens.translation.ShortTextOfflineRoute] (named backend,
 * downloads forbidden) so the two policies can't drift on membership.
 * Bergamot's `isUsable` is an on-disk probe — call once per operation, never
 * per text.
 */
internal fun offlineFallbackCandidates(source: String, target: String): List<TranslationBackend> =
    TranslationBackendRegistry.orderedBackends()
        .filter { it.usableAsOfflineFallback && it.isUsable(source, target) }

/** Sentence-tier offline candidates: fast NMT plus enabled on-device LLMs. */
internal fun sentenceFallbackCandidates(source: String, target: String): List<TranslationBackend> =
    TranslationBackendRegistry.orderedBackends()
        .filter {
            (it.usableAsOfflineFallback ||
                it is com.huabi.lens.translation.llm.OnDeviceLlmBackend) &&
                it.isUsable(source, target)
        }
