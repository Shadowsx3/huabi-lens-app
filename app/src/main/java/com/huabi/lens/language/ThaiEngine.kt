package com.huabi.lens.language

import android.content.Context
import android.util.Log
import com.huabi.lens.model.DictionaryResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.Normalizer

/**
 * Thai source-language engine. Thai is written without inter-word spaces and is
 * isolating (no inflection), so this is a thin façade over a dictionary
 * maximal-matcher ([MaximalMatchThaiSegmenter], a `newmm` port) for
 * tokenization, with lookups served by [WiktionaryDictionaryManager] exactly
 * like [KoreanEngine] (surface == lemma, no stemming, `stemmed = null`).
 *
 * The segmenter's wordlist (`words.txt` in the TH pack: union of the Wiktionary
 * headwords and the PyThaiNLP CC0 list) is built **lazily on first use**, so a
 * [tokenize] that races ahead of (or skips) [preload] can't NPE — it just sees
 * the trie built from whatever is on disk. [segmenterOverride] lets tests inject
 * a fixture segmenter without a pack.
 *
 * Robustness:
 *  - `tokenize` short-circuits text with no Thai letter (blank / Latin-only /
 *    digit-only OCR noise) without forcing the trie build, and drops
 *    non-word segments (digits, `ๆ`, `ฯ`, punctuation, Latin) via
 *    [isThaiLookupWorthy]; every emitted surface stays a verbatim substring.
 *  - A missing `words.txt` degrades to an empty trie (whole non-dictionary runs)
 *    instead of crashing; an unreadable/corrupt one is reported by [preload] as
 *    [PreloadResult.PackCorrupt] while [tokenize] still degrades safely.
 *  - Lookups retry a small set of lossless Thai spelling variants
 *    (zero-width characters removed, decomposed SARA AM recomposed, tone mark
 *    restored after its vowel) and pass those as Yomitan fallback forms.
 */
class ThaiEngine(
    private val appContext: Context,
    private val segmenterOverride: ThaiSegmenter? = null,
) : SourceLanguageEngine {

    override val profile: SourceLanguageProfile = SourceLanguageProfiles[SourceLangId.TH]

    private val dict: WiktionaryDictionaryManager =
        WiktionaryDictionaryManager.get(appContext, SourceLangId.TH)

    private val yomitan = YomitanEnrichment(appContext, SourceLangId.TH.yomitanConsumingLang())

    /** Result of the one-shot lazy trie load: the trie (possibly empty/degraded)
     *  plus an error description when `words.txt` existed but could not be read. */
    private class TrieLoad(val trie: ThaiWordTrie, val error: String?)

    private val trieLoadLazy = lazy { loadTrie() }
    private val segmenterLazy = lazy { MaximalMatchThaiSegmenter(trieLoadLazy.value.trie) }
    private val segmenter: ThaiSegmenter get() = segmenterOverride ?: segmenterLazy.value

    /** The lazily-built trie segmenter, for the short-text classifier (which
     *  counts segments without the TokenSpan/suspend wrapper of [tokenize]).
     *  Honors [segmenterOverride], so fixture tests exercise the same path. */
    internal val shortTextSegmenter: ThaiSegmenter get() = segmenter

    /** True when a fixture/test segmenter was injected. The short-text counter
     *  uses this to run even without an installed pack (fixture path). */
    internal val hasSegmenterOverride: Boolean get() = segmenterOverride != null

    override suspend fun preload(): PreloadResult {
        if (!LanguagePackStore.isInstalled(appContext, SourceLangId.TH)) {
            return PreloadResult.PackMissing
        }
        if (dict.preload() == null) {
            return PreloadResult.PackCorrupt("TH dict.sqlite failed to open")
        }
        // Build the segmenter trie now, off the UI thread — it's lazy, so the
        // first tap would otherwise pay the file-read + trie-build cost.
        if (segmenterOverride == null) {
            val load = withContext(Dispatchers.Default) { trieLoadLazy.value }
            if (load.error != null) {
                return PreloadResult.PackCorrupt(load.error)
            }
        }
        return PreloadResult.Success
    }

    override suspend fun tokenize(text: String): List<TokenSpan> = withContext(Dispatchers.Default) {
        // Fast path: no Thai letter means no lookup-worthy token can result.
        // Also covers empty/blank input without forcing a lazy trie build.
        if (!isThaiLookupWorthy(text)) return@withContext emptyList<TokenSpan>()
        segmenter.segment(text)
            .filter(::isThaiLookupWorthy)
            // surface == lookupForm: isolating, no lemmatization. The segmenter
            // emits verbatim substrings, so indexOf relocation downstream is
            // exact (mirrors KoreanEngine / ChineseEngine).
            .map { TokenSpan(surface = it, lookupForm = it, reading = null) }
    }

    override suspend fun searchPrefix(query: String, limit: Int): List<TokenSpan> {
        val cleaned = ThaiTextNormalization.canonicalize(query).trim()
        if (cleaned.isEmpty()) return emptyList()
        return dict.searchPrefix(cleaned, limit)
            .map { TokenSpan(surface = it, lookupForm = it, reading = null) }
    }

    override suspend fun lookup(word: String, reading: String?): DictionaryResponse? {
        val candidates = ThaiTextNormalization.lookupCandidates(word)
        var pack: DictionaryResponse? = null
        for (candidate in candidates) {
            pack = dict.lookup(surface = candidate, stemmed = null)
            if (pack != null) break
        }
        return yomitan.applyTo(
            // stemmed = null: isolating language, no stem fallback (KO pattern).
            pack,
            word,
            reading = null,
            fallbackForms = if (candidates.size > 1) candidates.drop(1) else emptyList(),
        )
    }

    override fun close() {
        dict.close()
    }

    /**
     * Build the segmenter trie from the pack's `words.txt`; empty if absent
     * (segmenter then emits whole non-dictionary runs — degraded, not crashing).
     * BOM/comment/blank lines are ignored; a read failure also degrades to an
     * empty trie and is surfaced through [preload] as [PreloadResult.PackCorrupt].
     */
    private fun loadTrie(): TrieLoad {
        val wordsFile = File(LanguagePackStore.dirFor(appContext, SourceLangId.TH), "words.txt")
        if (!wordsFile.isFile) return TrieLoad(ThaiWordTrie.of(emptyList()), null)
        return try {
            val trie = wordsFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                ThaiWordTrie.of(
                    lines.map { it.trim().trimStart('\uFEFF') }
                        .filter { it.isNotEmpty() && !it.startsWith("#") }
                        .asIterable(),
                )
            }
            TrieLoad(trie, null)
        } catch (e: IOException) {
            Log.w(TAG, "TH words.txt could not be read; segmenter degraded to empty dictionary", e)
            TrieLoad(ThaiWordTrie.of(emptyList()), "TH words.txt failed to load: ${e.message ?: e.javaClass.simpleName}")
        } catch (e: RuntimeException) {
            Log.w(TAG, "TH words.txt could not be loaded; segmenter degraded to empty dictionary", e)
            TrieLoad(ThaiWordTrie.of(emptyList()), "TH words.txt failed to load: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "ThaiEngine"
    }
}

/**
 * Pure-JVM Thai text canonicalization shared by the Thai engine's lookup path
 * and the Thai short-text counter. No Android dependencies — unit tests cover
 * it directly.
 *
 * Why this exists:
 *  - **SARA AM (ำ, U+0E33)** has a compatibility decomposition to NIKHAHIT +
 *    SARA AA (U+0E4D U+0E32). Android's `Normalizer.Form.NFKC` (used by the
 *    short-text classifier) expands it, so OCR/classifier text may reach the
 *    segmenter in the decomposed spelling while `words.txt` stores the
 *    composed one (the trie indexes both spellings; see `ThaiWordTrie.of`).
 *  - **Zero-width/invisible characters** (ZWSP etc.) occur inside Thai words in
 *    web/OCR text and split dictionary matches; lookups retry without them.
 *  - **Tone mark before vowel** (`ก่ิ` for `กิ่`) is a common OCR/typing
 *    transposition; lookups retry with the vowel first.
 *
 * These rewrites are only *lookup keys* / analysis copies. Token surfaces
 * returned by the segmenter are never rewritten (verbatim-substring contract).
 */
internal object ThaiTextNormalization {

    private const val SARA_AM = '\u0E33'
    private const val NIKHAHIT = '\u0E4D'
    private const val SARA_AA = '\u0E32'

    /** Invisible formatting characters that carry no spoken content. */
    private val INVISIBLE: Set<Char> = setOf(
        '\u00AD', // soft hyphen
        '\u200B', // zero width space
        '\u200C', // zero width non-joiner
        '\u200D', // zero width joiner
        '\u200E', // left-to-right mark
        '\u200F', // right-to-left mark
        '\u2060', // word joiner
        '\uFEFF', // zero width no-break space / BOM
    )

    private fun isTone(c: Char): Boolean = c in '\u0E48'..'\u0E4B'

    /** Marks that canonically follow the tone mark after a consonant. */
    private fun followsTone(c: Char): Boolean =
        c == '\u0E31' || c in '\u0E34'..'\u0E3A' || c == '\u0E47' || c == '\u0E4C'

    /** Removes invisible formatting characters (never trims whitespace). */
    fun stripInvisible(text: String): String {
        if (text.none { it in INVISIBLE }) return text
        val sb = StringBuilder(text.length)
        for (c in text) if (c !in INVISIBLE) sb.append(c)
        return sb.toString()
    }

    /**
     * Canonical analysis/lookup spelling: invisible characters removed,
     * decomposed SARA AM recomposed (`ํ` + optional tone + `า` → tone + `ำ`),
     * tone mark swapped after a following vowel/mark, then NFC.
     */
    fun canonicalize(text: String): String {
        val s = stripInvisible(text)
        if (s.isEmpty()) return s
        val n = s.length
        val sb = StringBuilder(n)
        var i = 0
        while (i < n) {
            val c = s[i]
            // Tone before vowel: ก่ิ -> กิ่. Do not touch tone before ำ (standard น้ำ).
            if (isTone(c) && i + 1 < n && followsTone(s[i + 1])) {
                sb.append(s[i + 1]).append(c)
                i += 2
                continue
            }
            if (c == NIKHAHIT) {
                // ํ + า -> ำ
                if (i + 1 < n && s[i + 1] == SARA_AA) {
                    sb.append(SARA_AM)
                    i += 2
                    continue
                }
                // ํ + tone + า -> tone + ำ (e.g. นํ้า -> น้ำ)
                if (i + 2 < n && isTone(s[i + 1]) && s[i + 2] == SARA_AA) {
                    sb.append(s[i + 1]).append(SARA_AM)
                    i += 3
                    continue
                }
            }
            sb.append(c)
            i++
        }
        return Normalizer.normalize(sb.toString(), Normalizer.Form.NFC)
    }

    /**
     * Lookup keys to try in order for [word]: the original string first (so
     * pack behavior is unchanged for canonical text), then the invisible-stripped
     * spelling if different, then the canonicalized spelling if different.
     * Empty strings are dropped; order is preserved and duplicates removed.
     */
    fun lookupCandidates(word: String): List<String> {
        val stripped = stripInvisible(word)
        val canonical = canonicalize(word)
        val out = ArrayList<String>(3)
        out.add(word)
        if (stripped != word) out.add(stripped)
        if (canonical != word && canonical != stripped) out.add(canonical)
        out.removeAll { it.isEmpty() }
        return out
    }
}
