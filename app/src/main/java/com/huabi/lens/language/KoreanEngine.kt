package com.huabi.lens.language

import android.content.Context
import com.huabi.lens.model.DictionaryResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kr.co.shineware.nlp.komoran.constant.DEFAULT_MODEL
import kr.co.shineware.nlp.komoran.core.Komoran
import kr.co.shineware.nlp.komoran.model.Token
import java.io.File
import java.text.Normalizer

/**
 * Korean source-language engine. Uses Shineware's KOMORAN (Apache 2.0) for
 * morphological segmentation: cracks eojeol like `먹었습니다` into morphemes
 * (먹/VV, 었/EP, 습니다/EF), then reconstructs the dictionary citation form
 * for verbs/adjectives by appending `다` to VV/VA stems.
 *
 * Why KOMORAN over Lucene Nori: Nori would require a larger mecab-ko-dic
 * (~24 MB) but, more critically, its `AttributeFactory` transitively loads
 * `java.lang.ClassValue` during class init. ClassValue is advertised by the
 * Android SDK stubs but is NOT implemented by ART at runtime — constructing
 * any Lucene tokenizer on Android throws `NoClassDefFoundError`. KOMORAN is
 * pure Java with no Lucene dependency, so it dodges this entirely. Quality
 * delta is small for game text; KOMORAN's slightly coarser compound handling
 * is arguably a UX win for tap regions.
 *
 * Structurally a twin of [ChineseEngine]: a morphological tokenizer on top
 * of [WiktionaryDictionaryManager]. Thread-safety: KOMORAN's [Komoran] is
 * not thread-safe, so [tokenize] is guarded by a per-instance lock (same
 * pattern as [LatinEngine.iteratorLock]).
 */
class KoreanEngine(private val appContext: Context) : SourceLanguageEngine {

    override val profile: SourceLanguageProfile = SourceLanguageProfiles[SourceLangId.KO]

    private val dict: WiktionaryDictionaryManager =
        WiktionaryDictionaryManager.get(appContext, SourceLangId.KO)

    private val yomitan = YomitanEnrichment(appContext, SourceLangId.KO.yomitanConsumingLang())

    /** Bundled Kengdic fallback for common words the downloaded pack misses. */
    private val supplement: KoreanSupplementDictionary by lazy {
        KoreanSupplementDictionary(appContext)
    }

    /**
     * KOMORAN instance with the LIGHT model (4 files, ~1.75 MB). FULL
     * exists for newspaper-grade text; game dialogue doesn't need it.
     *
     * Lazy + pack-aware: the LIGHT model ships inside the KO source
     * pack under `tokenizer/` (pos.table, transition.model,
     * observation.model, irregular.model). When the pack is present,
     * construct from that directory so the APK can strip the bundled
     * models via packagingOptions.resources.excludes. Pre-migration
     * packs (no tokenizer/) fall back to KOMORAN's classpath-loaded
     * DEFAULT_MODEL.LIGHT — which only works if the APK hasn't been
     * resource-stripped yet (harmless during the rollout transition).
     *
     * KOMORAN's Komoran(String) ctor deserializes the model
     * synchronously (~200-500 ms). [tokenize] is the only method that
     * touches this field and it body-wraps in [Dispatchers.Default],
     * so lazy construction is guaranteed to land off the UI thread
     * even when preload hasn't run yet.
     */
    private val komoran: Komoran by lazy { createKomoran() }
    private val komoranLock = Any()

    private fun createKomoran(): Komoran {
        val tokDir = LanguagePackStore.dirFor(appContext, SourceLangId.KO).resolve("tokenizer")
        return if (tokDir.isDirectory && File(tokDir, "observation.model").isFile) {
            Komoran(tokDir.absolutePath)
        } else {
            Komoran(DEFAULT_MODEL.LIGHT)
        }
    }

    override suspend fun preload(): PreloadResult {
        if (!LanguagePackStore.isInstalled(appContext, SourceLangId.KO)) {
            return PreloadResult.PackMissing
        }
        // First access to [komoran] triggers its lazy constructor, which
        // loads the LIGHT model synchronously. Do it on IO so the user's
        // first capture doesn't stall. Mirrors ChineseEngine.preload().
        val warmed = withContext(Dispatchers.IO) {
            runCatching { tokenize("예열") }
        }
        if (warmed.isFailure) {
            // Pre-KO-migration, KOMORAN model data is in the APK
            // classpath — a warm-up throw is almost never pack-related
            // (would be OOM / JVM init). Don't auto-delete the pack.
            return PreloadResult.TokenizerInitFailed(
                "KOMORAN warm-up failed: ${warmed.exceptionOrNull()?.message ?: "unknown"}"
            )
        }
        if (dict.preload() == null) {
            return PreloadResult.PackCorrupt("KO dict.sqlite failed to open")
        }
        return PreloadResult.Success
    }

    override suspend fun tokenize(text: String): List<TokenSpan> = withContext(Dispatchers.Default) {
        // KOMORAN and the Wiktionary pack both expect precomposed Hangul, so
        // we analyze an NFC-normalized copy. But the UI downstream locates
        // surface spans via `displayedText.indexOf(tok.surface)` on the
        // ORIGINAL (possibly decomposed) text — so emitted surfaces must be
        // substrings of the ORIGINAL, not the normalized form. The offset
        // map [nfcToOrig] translates KOMORAN's NFC indices back to the
        // caller's character positions.
        val (normalized, nfcToOrig) = normalizeWithOffsets(text)
        // Mask chat slurs (ㅋㅋ/ㅎㅎ/ㅠㅠ) after Hangul with neutral
        // punctuation in the analysis copy only: offsets stay identical, so
        // spans still map back to the original text, but KOMORAN sees
        // 좋아요!! (좋아요 + SF) instead of an NA blob 좋아요ㅋㅋ or bogus
        // ㅎ/XSA syllables.
        val analysisText = maskSlursForAnalysis(normalized)

        val result = mutableListOf<TokenSpan>()
        // Dedupe near-identical tokens (same span + same lookupForm). KOMORAN
        // usually doesn't emit overlaps, but the guard is cheap insurance.
        val seen = mutableSetOf<Triple<Int, Int, String>>()
        val seenSpans = mutableSetOf<Pair<Int, Int>>()

        synchronized(komoranLock) {
            // KOMORAN tags a whole eojeol as NA when trailing whitespace
            // follows punctuation; trimming the end leaves all earlier
            // token offsets unchanged.
            val analysisInput = analysisText.trimEnd()
            val tokens: List<Token> = if (analysisInput.isEmpty()) {
                emptyList()
            } else {
                komoran.analyze(analysisInput).tokenList
            }
            // Tokens absorbed into a preceding compound (NNG/XR + 하/되)
            // must not be emitted again as overlapping XSV/XSA spans.
            val absorbed = BooleanArray(tokens.size)
            for (i in tokens.indices) {
                if (absorbed[i]) continue
                val token = tokens[i]
                val pos = token.pos ?: continue
                val next = tokens.getOrNull(i + 1)
                // An XR root attached to 하/되 (중요+하, 죄송+하, 따뜻+하) is
                // the adjectival/verbal predicate the user tapped; treat it as
                // one compound predicate rather than dropping the XR tag.
                val xrCompound = pos == "XR" && next != null &&
                    next.beginIndex == token.endIndex &&
                    (next.pos == "XSA" || next.pos == "XSV") &&
                    (next.morph == "하" || next.morph == "되")
                if (xrCompound) absorbed[i + 1] = true
                if (!isLookupWorthyPos(pos) && !xrCompound) continue

                val beginNfc = token.beginIndex
                val tokenEndNfc = token.endIndex
                if (beginNfc < 0 || tokenEndNfc > analysisText.length || beginNfc >= tokenEndNfc) continue
                // A bare copula vowel tagged VCP on the trailing 요 of another
                // word (이거요, 잠시만요) is not a tappable 이다 token.
                if (pos == "VCP" && normalized.substring(beginNfc, tokenEndNfc) == "요") continue

                var stem = token.morph ?: continue
                var stemEndNfc = tokenEndNfc
                if (xrCompound) {
                    val suffix = next?.morph ?: continue
                    stem += suffix
                    stemEndNfc = next.endIndex
                }
                // Absorb attached nominal suffixes (선생+님 → 선생님, 학생+들 →
                // 학생들) so the tap looks up the full noun rather than the bare
                // stem while the surface already covers the suffix.
                if (!xrCompound && (pos == "NNG" || pos == "NNP" || pos == "NNB" || pos == "NP")) {
                    var k = i + 1
                    var end = stemEndNfc
                    while (k < tokens.size) {
                        val t = tokens[k]
                        // Plural 들 is an inflection, not part of the lemma: keep
                        // the bare noun as the lookup key (우리들 → 우리) while the
                        // tap surface still covers the whole eojeol.
                        if (t.pos != "XSN" || t.beginIndex != end || t.morph == "들") break
                        val m = t.morph ?: break
                        stem += m
                        end = t.endIndex
                        stemEndNfc = end
                        absorbed[k] = true
                        k++
                    }
                }

                // Determine the lookup/citation form. For NNG/NNP directly
                // attached to 하/되 tagged as XSV/XSA, the pair forms a compound
                // verb/adjective (공부하다, 사용되다, etc.) that must be queried
                // under the compound lemma — not bare 공부 or bare 하다.
                val compoundSuffix = if (xrCompound) null else detectCompoundSuffix(pos, next, tokenEndNfc, normalized)
                if (compoundSuffix != null) absorbed[i + 1] = true
                var lookupForm = when {
                    xrCompound -> stem + "다"
                    compoundSuffix != null -> citationForm(stem + compoundSuffix, "VV")
                    else -> citationForm(stem, pos)
                }
                // Noun + derivational XSA (자랑+스럽다, 자유+롭다, 남자+답다),
                // causative 시키다 and the 경험치 case where LIGHT tags the
                // real syllable 치 as 하: keep the actual lemma instead of a
                // bare noun or fake 하다 verb, and absorb the suffix token.
                if (!xrCompound && compoundSuffix == null &&
                    (pos == "NNG" || pos == "NNP") && next != null &&
                    next.beginIndex == stemEndNfc && (next.pos == "XSA" || next.pos == "XSV")
                ) {
                    val morph = next.morph.orEmpty()
                    val slice = normalized.substring(next.beginIndex, next.endIndex.coerceAtMost(normalized.length))
                    if (morph == "스럽" || morph == "롭" || morph == "답") {
                        lookupForm = stem + morph + "다"
                        absorbed[i + 1] = true
                    } else if (morph.startsWith("시키")) {
                        lookupForm = stem + "시키다"
                        absorbed[i + 1] = true
                    } else if (slice.isNotEmpty() &&
                        !isHaSyllable(slice[0]) && !isDoeSyllable(slice[0])
                    ) {
                        lookupForm = stem + slice
                        absorbed[i + 1] = true
                    }
                }

                // Extend the tap span to cover the rest of the eojeol so the
                // full inflected word is tappable. Morpheme-level offsets
                // alone leave only the stem syllables covered — e.g. 먹 out
                // of 먹었습니다, 사람 out of 사람은 — and for contracted
                // forms such as 공부했습니다 the 하/XSV and 였/EP morphemes
                // share a single input syllable, so a per-token walk would
                // miss the trailing EF 습니다. Jumping to the eojeol end and
                // capping at any subsequent content-POS token inside it is
                // robust to both overlapping contractions and KOMORAN
                // segmentation quirks.
                val eojeolEndNfc = findEojeolEndNfc(analysisText, tokenEndNfc)
                var endNfc = eojeolEndNfc
                for (k in i + 1 until tokens.size) {
                    val nxt = tokens[k]
                    if (nxt.beginIndex >= eojeolEndNfc) break
                    if (absorbed[k]) continue
                    val nxtPos = nxt.pos ?: continue
                    if (nxt.beginIndex < tokenEndNfc) continue  // overlapping contraction
                    // Cap at the next content word so compound nouns like
                    // 학생회 split into separately tappable 학생 + 회, and at
                    // S-family tokens (punctuation SF/SP, symbols SW, foreign
                    // SL/SH/SN) so adjacent punctuation stays tappable on its
                    // own (`먹었습니다.` → span is `먹었습니다`, not the period).
                    if (isLookupWorthyPos(nxtPos) || nxtPos.startsWith("S")) {
                        endNfc = nxt.beginIndex
                        break
                    }
                }

                // Map NFC offsets back to the caller's string before emitting
                // the span. Safe for both fast-path (identity map when input
                // is already NFC) and slow-path (Hangul jamo / Latin NFD).
                val beginOrig = nfcToOrig[beginNfc]
                val endOrig = nfcToOrig[endNfc]
                if (beginOrig < 0 || endOrig > text.length || beginOrig >= endOrig) continue
                val surface = text.substring(beginOrig, endOrig)
                if (surface.isBlank()) continue
                // Overlapping analyses of the same surface (춥다 + 지다 on
                // 추워졌어요) emit one chip: the first (primary) analysis wins.
                if (!seenSpans.add(beginOrig to endOrig)) continue

                // Repair KOMORAN LIGHT quirks on the lemma:
                //  - a whole inflected word tagged IC/NNP/NNG (좋아요, 아니야,
                //    그래, 가요, 갈래) recovers a citation candidate ending in
                //    다; greetings like 안녕하세요 keep their surface because
                //    lookupCandidates offers no fake -다 candidate;
                //  - 가세요 / 드세요 mis-tagged as noun+요 recover 가다 / 드시다.
                var finalLookup = lookupForm
                if (finalLookup == token.morph && (pos == "NNP" || pos == "NNG" || pos == "IC")) {
                    // Only recover a -다 citation when the surface has an
                    // unambiguous predicate ending (see recoverCitationCandidate).
                    // Running lookupCandidates on every noun/interjection turned
                    // 영어 -> 영다, 한국어 -> 한국다, 지난해 -> 지난하다 and
                    // 여보세요 -> 여보다, which made the real dictionary entry
                    // unreachable and showed a fake lemma to the learner.
                    val recovered = recoverCitationCandidate(surface)
                    if (recovered != null) finalLookup = recovered
                }
                if (pos == "VV" || pos == "VA") {
                    val tokenSlice = normalized.substring(beginNfc, tokenEndNfc)
                    if (isSpeakerLabelContext(normalized, beginNfc, tokenEndNfc)) {
                        // 미나: 여기서 ... - a colon-terminated dialogue label
                        // is a name, not a conjugated verb (밀다 + 나).
                        finalLookup = tokenSlice
                    } else if (prefersNounOverPredicate(tokenSlice, next?.pos, next?.morph) &&
                        next != null && next.beginIndex == tokenEndNfc
                    ) {
                        // 검을 / 알을: the ETM 을/를 is the object particle on a
                        // noun homograph (검 sword, 알 egg), not an adnominal
                        // verb ending.
                        finalLookup = tokenSlice
                    }
                }
                if (surface.endsWith("세요") && next != null && next.morph == "요" &&
                    next.beginIndex == tokenEndNfc
                ) {
                    val base = surface.dropLast(2)
                    finalLookup = if (base == "드") "드시다" else base + "다"
                }
                if (pos == "VV" && stem == "계" && next?.pos == "EP" && next.morph == "시") {
                    finalLookup = "계시다"
                }
                // Common irregular/honorific homographs KOMORAN LIGHT spells
                // with the wrong stem: 들다/듣다 (disambiguated from the
                // preceding object: 손을 들었어요 → 들다, 노래를 들었어요 →
                // 듣다), 드세요/드셨어요 → 드시다, 가셨어요 → 가다,
                // 지었어요 → 짓다, 나아요 → 낫다.
                finalLookup = applyKnownPredicateCorrection(
                    surface,
                    finalLookup,
                    normalized.substring(0, beginNfc),
                )

                val key = Triple(beginOrig, endOrig, finalLookup)
                if (!seen.add(key)) continue

                val reading = KoreanRomanizer.romanize(surface)
                result += TokenSpan(
                    surface = surface,
                    lookupForm = finalLookup,
                    reading = reading.ifBlank { null },
                )
            }
        }

        result
    }

    override suspend fun searchPrefix(query: String, limit: Int): List<TokenSpan> {
        // NFC-normalize so a query of decomposed jamo matches the pack's
        // composed-syllable lemmas — same normalization [lookup] applies.
        val normalized = Normalizer.normalize(query, Normalizer.Form.NFC)
        val fromPack = dict.searchPrefix(normalized, limit)
        // The bundled supplement is consulted even when the pack fills the
        // result limit: common words the pack misses (일본, 한국) must not be
        // pushed out by longer prefixed words, and an exact headword always
        // ranks first.
        val fromSupplement = supplement.searchPrefix(normalized, limit)
        val merged = ArrayList<String>(limit)
        if (fromPack.firstOrNull() == normalized || fromSupplement.firstOrNull() == normalized ||
            normalized in fromPack || normalized in fromSupplement
        ) {
            merged.add(normalized)
        }
        for (word in fromPack) {
            if (merged.size >= limit) break
            if (word !in merged) merged.add(word)
        }
        for (word in fromSupplement) {
            if (merged.size >= limit) break
            if (word !in merged) merged.add(word)
        }
        return merged
            .take(limit)
            .map {
                val reading = KoreanRomanizer.romanize(it)
                TokenSpan(surface = it, lookupForm = it, reading = reading.ifBlank { null })
            }
    }

    override suspend fun lookup(word: String, reading: String?): DictionaryResponse? {
        // KOMORAN already produced the citation form upstream. Normalize to
        // NFC so decomposed-jamo input still matches imported headwords, then
        // try the form directly. If the pack lacks it, walk the ordered
        // rule-based candidates (whole-eojeol interjections like 감사합니다,
        // formal/polite endings and noun+particle surfaces) and return the
        // first candidate that resolves to a real entry.
        val normalized = Normalizer.normalize(word, Normalizer.Form.NFC)
        val direct = yomitan.applyTo(
            dict.lookup(surface = normalized, stemmed = null),
            normalized, reading = null, fallbackForms = emptyList(),
        )
        if (direct?.entries?.isNotEmpty() == true) return direct
        val ordered = prioritizeLookupCandidates(
            normalized,
            KoreanMorphology.lookupCandidates(normalized),
        )
        for (candidate in ordered) {
            val response = dict.lookup(surface = candidate, stemmed = null) ?: continue
            val enriched = yomitan.applyTo(
                response, candidate, reading = null, fallbackForms = emptyList(),
            )
            if (enriched?.entries?.isNotEmpty() == true) return enriched
        }
        // Bundled Kengdic supplement: common words the Wiktionary pack misses
        // (일본, 한국, ...), tried for the surface and then morphology candidates.
        for (candidate in listOf(normalized) + ordered) {
            val extra = supplement.lookup(candidate) ?: continue
            if (extra.entries.isNotEmpty()) return extra
        }
        return direct
    }

    override fun close() {
        // KOMORAN does not expose a close() — the Komoran instance holds
        // model resources until GC'd. Only the dict needs explicit cleanup.
        dict.close()
        supplement.close()
    }

    /**
     * True when a Sejong-tagset POS is a content word worth dictionary-
     * looking-up. KOMORAN uses the same Sejong tags as Nori/MeCab-ko.
     * The whitelist covers the categories with standalone entries in the
     * Korean Wiktionary pack; attachments (J/E/X), copulas (VC*), symbols
     * (S*), and foreign-script tokens (SL/SH/SN) are excluded because they
     * either aren't dictionary words (particles, endings) or aren't covered
     * by the KO pack (Hanja, Latin glosses, bare numerals).
     */
    private fun isLookupWorthyPos(pos: String): Boolean = when (pos) {
        "NNG", "NNP",           // general + proper noun
        "NNB",                  // dependent / bound noun (것, 수, 바, 때문) — common in real text
        "NP",                   // pronoun (나, 너, 우리, 이것)
        "NR",                   // numeral word (하나, 둘, 백)
        "VV", "VA",             // verb + adjective
        "XSV", "XSA",           // standalone predicate suffixes (하/되 not absorbed into a noun/XR)
        "VX",                   // auxiliary verb/adj (e.g. 하다 in 공부하다)
        "VCP", "VCN",           // copulas 이다 (positive) / 아니다 (negative)
        "MM",                   // determiner (이, 그, 저, 이런)
        "MAG", "MAJ",           // general + conjunctive adverb (그리고, 하지만)
        "IC" -> true            // interjection (common in game dialogue)
        else -> false
    }

    /**
     * Return the compound suffix ("하" or "되") when [pos] is a content
     * noun (NNG/NNP) directly attached (no whitespace gap) to a matching
     * verb- or adjective-deriving suffix. Returns null otherwise.
     *
     * Covers both productive patterns:
     *  - `공부하다` (verb) — `공부/NNG + 하/XSV + 다/EF`
     *  - `필요하다` (adjective) — `필요/NNG + 하/XSA + 다/EF`
     *  - `사용되다` (passive verb) — `사용/NNG + 되/XSV + 다/EF`
     *
     * Without this check the engine would try to look up bare `공부` /
     * `필요` even though the user tapped the whole compound. Restricted
     * to NNG/NNP because the pattern is lexically bound to content nouns
     * — pronouns, numerals, and dependent nouns don't participate
     * (나하다, 것하다 are not words). Morph filter stays `하`/`되` because
     * those are the suffixes with near-total Wiktionary entry coverage;
     * other XSA morphs like 답/롭/스럽 (남자답다, 자유롭다, 자랑스럽다)
     * are deliberately left falling back to the noun lookup since
     * dictionary coverage for those is patchier and a bare-noun result
     * beats an empty result.
     *
     * [nounEndNfc] is the NFC offset where the noun morpheme ends; used
     * to verify the suffix is attached with no intervening whitespace.
     */
    private fun detectCompoundSuffix(
        pos: String,
        next: Token?,
        nounEndNfc: Int,
        normalized: String,
    ): String? {
        if (pos != "NNG" && pos != "NNP") return null
        if (next == null) return null
        if (next.beginIndex != nounEndNfc) return null
        val nextPos = next.pos ?: return null
        if (nextPos != "XSV" && nextPos != "XSA") return null
        val morph = next.morph ?: return null
        if (morph != "하" && morph != "되") return null
        // KOMORAN can tag a non-하 syllable as 하/XSV (경험치 → 경험 + 하[치] +
        // 지). Trust the tag only when the actual surface syllable is a 하/해/
        // 했 contraction (공부하다, 사랑해요, 시작했습니다) or 되/돼/됐 (사용되다).
        if (next.beginIndex < 0 || next.endIndex > normalized.length) return null
        val slice = normalized.substring(next.beginIndex, next.endIndex)
        if (slice.isEmpty()) return null
        val valid = if (morph == "하") isHaSyllable(slice[0]) else isDoeSyllable(slice[0])
        return if (valid) morph else null
    }

    /** 하-family syllable: ㅎ onset with ㅏ or ㅐ vowel (하/합/한/할/함/해/했).
     *  KOMORAN keeps the morph as 하 while the surface slice may be the
     *  contracted or inflected syllable (합니다 → 합, 해요 → 해). */
    private fun isHaSyllable(c: Char): Boolean {
        if (c !in '\uAC00'..'\uD7A3') return false
        val s = c.code - 0xAC00
        return s / 588 == 18 && ((s % 588) / 28 == 0 || (s % 588) / 28 == 1)
    }

    /** 되-family syllable: ㄷ onset with ㅚ or ㅙ vowel (되/된/될/됩/돼/됐). */
    private fun isDoeSyllable(c: Char): Boolean {
        if (c !in '\uAC00'..'\uD7A3') return false
        val s = c.code - 0xAC00
        return s / 588 == 3 && ((s % 588) / 28 == 9 || (s % 588) / 28 == 11)
    }

    /**
     * First whitespace position in [normalized] at or after [fromIndex], or
     * [normalized.length] when there is none. Defines the end of the
     * current eojeol — whitespace-delimited Korean word chunk — from the
     * tokenizer's perspective. [Char.isWhitespace] covers plain space,
     * tab, newline, and the Unicode whitespace category we encounter in
     * OCR output.
     */
    private fun findEojeolEndNfc(normalized: String, fromIndex: Int): Int {
        var k = fromIndex
        while (k < normalized.length && !normalized[k].isWhitespace()) k++
        return k
    }

    /**
     * Reconstruct the dictionary citation form from the morpheme stem.
     * Korean verbs, adjectives, and copulas are listed in Wiktionary with
     * a trailing `다` (`먹다`, `예쁘다`, `공부하다`, `이다`, `아니다`).
     * KOMORAN emits the bare stem (`먹`, `예쁘`, `이`, `아니`) as the
     * V*-family morpheme, always without the `다` suffix, so we re-append
     * it unconditionally for those POS — including synthesized VV for
     * 하다/되다 compounds and VCP/VCN for copulas.
     */
    private fun citationForm(stem: String, pos: String): String {
        val needsCitationSuffix = pos == "VV" || pos == "VA" || pos == "VX" ||
            pos == "VCP" || pos == "VCN" || pos == "XSV" || pos == "XSA"
        return if (needsCitationSuffix) stem + "다" else stem
    }

    companion object {
        private val SLUR_CHARS = setOf('ㅋ', 'ㅎ', 'ㅠ', 'ㅜ')

        /**
         * Replace chat slur jamo after Hangul with ! (same length) so that
         * KOMORAN splits 좋아요ㅋㅋ as 좋아요 + punctuation rather than
         * a single NA token or bogus ㅎ/XSA syllables.
         */
        internal fun maskSlursForAnalysis(normalized: String): String {
            if (normalized.none { it in SLUR_CHARS }) return normalized
            val sb = StringBuilder(normalized.length)
            var seenHangul = false
            for (ch in normalized) {
                if (ch.isWhitespace()) {
                    seenHangul = false
                    sb.append(ch)
                } else if (ch in SLUR_CHARS && seenHangul) {
                    sb.append('!')
                } else {
                    sb.append(ch)
                    if (ch in '\uAC00'..'\uD7A3') seenHangul = true
                }
            }
            return sb.toString()
        }

        /**
         * Dictionary lookup tries citation forms (ending in 다) before bare
         * stems/particle leftovers, so 그래요 tries 그러다 before 그래.
         * The normalized input itself is omitted (callers already tried it).
         */
        internal fun prioritizeLookupCandidates(
            normalized: String,
            candidates: List<String>,
        ): List<String> {
            val citations = ArrayList<String>(candidates.size)
            val others = ArrayList<String>(candidates.size)
            for (c in candidates) {
                if (c == normalized) continue
                if (c.length >= 2 && c.endsWith("다")) citations += c else others += c
            }
            return citations + others
        }

        private val SOUND_NOUNS = setOf(
            "노래", "음악", "소리", "말", "이야기", "소문", "라디오", "방송", "소식",
            "목소리", "음성", "강의", "수업", "연설", "앨범", "음반", "새소리", "발소리",
            "음향", "벨소리", "전화", "통화", "소음", "박수", "음악소리",
        )

        private val LIFT_NOUNS = setOf(
            "손", "가방", "짐", "우산", "컵", "접시", "책", "상자", "바구니", "물건",
            "아기", "아이", "고양이", "강아지", "꽃", "편지", "신문", "잡지", "병",
            "물통", "마음", "꿈", "쓰레기", "돌", "나무", "의자", "탁자", "박스",
            "봉투", "옷", "신발", "모자", "펜", "연필", "가위", "칼", "검", "그릇",
            // Body parts, abstract states and idioms that take 들다 (lift, raise,
            // occur, cost, fall asleep), not 듣다 (hear): 고개를 들다, 잠이 들다,
            // 생각이 들다, 예를 들다, 마음에 들다 (맘에 들다), 돈이 들다.
            "고개", "시선", "눈길", "머리", "얼굴", "눈", "손가락", "발", "다리", "팔",
            "어깨", "생각", "느낌", "잠", "정신", "맘", "예", "정", "돈", "시간", "힘",
            "숨", "버릇", "습관", "무게", "목", "허리", "잔", "술잔",
            // Adverbial/idiomatic prompts: 고개를 번쩍 들다, 장가 들다.
            "번쩍", "활짝", "힘껏", "높이", "쓱", "휙", "불쑥", "장가",
        )

        /**
         * Unambiguous predicate endings whose KoreanMorphology lookup
         * candidate is a real citation form. Deliberately excludes bare 아/어/해
         * endings, 래요 (reported speech after a noun: 대학교래요) and
         * 세요-lookalikes that are ordinary nouns or interjections
         * (영어, 한국어, 지난해, 올해, 이해, 여보세요, 천만에요, 글쎄요).
         */
        private val PREDICATE_RECOVERY_ENDINGS = listOf(
            "습니다", "습니까", "합니다", "됩니다", "입니다",
            "해요", "아요", "어요", "여요", "하죠",
            "세요", "으세요", "십시오", "십니까",
            "게요",
        )

        private val INTERJECTION_PREDICATES = setOf(
            "그래", "그래요", "저래", "저래요", "이래", "이래요", "어때", "어때요",
        )

        private val NON_PREDICATE_INTERJECTIONS = setOf(
            "여보세요", "여보십시오", "천만에요", "글쎄요", "아아", "저어", "허어",
        )

        private fun isNegativeCopulaSurface(surface: String): Boolean =
            surface == "아니" || surface == "아니요" || surface == "아니야" ||
                surface == "아니에요" || surface == "아니예요" ||
                surface == "아닙니다" || surface == "아닙니까" ||
                surface.startsWith("아니었") || surface.startsWith("아니라") ||
                surface.startsWith("아니고") || surface.startsWith("아니면") ||
                surface.startsWith("아니지")

        /**
         * KOMORAN LIGHT occasionally tags a whole inflected predicate as a
         * noun or interjection (사랑해요/NNP, 감사합니다/IC, 가세요/NNG).
         * Return its -다 citation only when [surface] ends in a safe predicate
         * ending; otherwise return null so real nouns and interjections keep
         * their dictionary form ([lookupCandidates] can invent fake verbs such
         * as 영다 from 영어 or 지난하다 from 지난해).
         */
        internal fun recoverCitationCandidate(
            surface: String,
            lookupCandidates: (String) -> List<String> = KoreanMorphology::lookupCandidates,
        ): String? {
            if (surface.length < 2) return null
            if (surface in NON_PREDICATE_INTERJECTIONS) return null
            if (surface.startsWith("주무세") || surface.startsWith("주무시") ||
                surface.startsWith("주무셨")
            ) {
                return "주무시다"
            }
            val predicateLike = PREDICATE_RECOVERY_ENDINGS.any { surface.endsWith(it) } ||
                surface in INTERJECTION_PREDICATES || isNegativeCopulaSurface(surface)
            if (!predicateLike) return null
            return lookupCandidates(surface).firstOrNull {
                it != surface && it.length >= 2 && it.endsWith("다")
            }
        }

        private fun splitKoreanParticle(word: String): Pair<String, String> {
            val particles = listOf(
                "에서는", "에서도", "에서만", "에게서", "한테서", "으로서", "으로써",
                "까지는", "부터는", "한테", "에게", "에서", "으로", "까지", "부터",
                "처럼", "같이", "밖에", "마다", "조차", "마저", "이나", "이라도",
                "이란", "이라는", "으로는", "으로도", "을", "를", "이", "가",
                "은", "는", "에", "도", "만", "와", "과", "의", "로",
            )
            for (p in particles) {
                if (word.length > p.length && word.endsWith(p)) {
                    return word.substring(0, word.length - p.length) to p
                }
            }
            return word to ""
        }

        /**
         * Contextual disambiguation for 듣다 (hear/listen) vs 들다
         * (lift/take), which share 들었어요/들어요/들으세요. Sound/content
         * objects (노래를, 음악을, 말을) select 듣다; hand/object nouns
         * (손을, 가방을, 마음에) select 들다; otherwise 듣다 is the safer
         * daily-speech default.
         */
        internal fun resolveDeuldaOrDeutda(surface: String, precedingText: String): String {
            if (!(surface.startsWith("들었") || surface.startsWith("들으") ||
                    surface.startsWith("들어"))
            ) {
                return "들다"
            }
            var end = precedingText.length
            while (end > 0 && precedingText[end - 1].isWhitespace()) end--
            var start = end
            while (start > 0 && !precedingText[start - 1].isWhitespace()) start--
            if (start >= end) return "듣다"
            var prev = precedingText.substring(start, end)
            while (prev.isNotEmpty() && prev.last() in ".,!?~\"'”’»") {
                prev = prev.dropLast(1)
            }
            if (prev.isEmpty()) return "듣다"
            // Check the whole preceding word first: several lift nouns end in
            // a syllable that looks like a particle (고양이, 아이, 장가, 높이).
            // Stripping 이/가 from them yields 고양/아/장/높 and loses the noun.
            if (prev in SOUND_NOUNS) return "듣다"
            if (prev in LIFT_NOUNS) return "들다"
            val (noun, _) = splitKoreanParticle(prev)
            return when {
                noun in SOUND_NOUNS -> "듣다"
                noun in LIFT_NOUNS -> "들다"
                else -> "듣다"
            }
        }

        /**
         * Repair KOMORAN LIGHT stem confusions for common irregular and
         * honorific homographs: 들다/듣다, 드세다/드시다, 주무시다, 가시다/가다,
         * 지다/짓다 and 나다/낫다. Pulled out of [tokenize] so the rules stay
         * unit-testable without KOMORAN or Android.
         */
        internal fun applyKnownPredicateCorrection(
            surface: String,
            currentLookup: String,
            precedingText: String,
        ): String = when {
            currentLookup == "들다" &&
                (surface.startsWith("들었") || surface.startsWith("들으") ||
                    surface.startsWith("들어")) ->
                resolveDeuldaOrDeutda(surface, precedingText)
            // 드세다 (strong) shares the 드세요/드셔 surface with the
            // honorific imperative 드시다, but 드세게 / 드세다 / 드세지 are
            // forms of 드세다 and must not be rewritten to 드시다.
            currentLookup == "주무다" && surface.startsWith("주무세") -> "주무시다"
            surface.startsWith("드셨") || surface.startsWith("드시") ||
                surface == "드세요" || surface.startsWith("드셔") -> "드시다"
            currentLookup == "가시다" &&
                (surface.startsWith("가셨") || surface.startsWith("가십")) -> "가다"
            currentLookup == "지다" && (surface.startsWith("지었") || surface.startsWith("지어")) -> "짓다"
            currentLookup == "나다" && surface.startsWith("나아") -> "낫다"
            else -> currentLookup
        }

        /** True when a token is a dialogue speaker label followed by a colon. */
        internal fun isSpeakerLabelContext(normalized: String, tokenStart: Int, tokenEnd: Int): Boolean {
            if (tokenEnd < 0 || tokenEnd >= normalized.length) return false
            val next = normalized[tokenEnd]
            if (next != ':' && next != '：') return false
            if (tokenStart == 0 || normalized[tokenStart - 1].isWhitespace()) return true
            // A dialogue label may sit directly after an opening quote or
            // bracket: “미나: 안녕!” / 「용사: 출발!」 / (해설: ...).
            return normalized[tokenStart - 1] in "\"'“‘「『(（[【"
        }

        private val NOUN_HOMOGRAPH_STEMS = setOf("검", "알")

        /**
         * VV/VA + ETM 을/를 where the surface stem is a common noun homograph
         * (검 sword, 알 egg) should be looked up as the noun.
         */
        internal fun prefersNounOverPredicate(
            stemSurface: String,
            nextPos: String?,
            nextMorph: String?,
        ): Boolean = nextPos == "ETM" &&
            (nextMorph == "을" || nextMorph == "를") &&
            stemSurface in NOUN_HOMOGRAPH_STEMS

        /**
         * Returns an NFC-normalized copy of [text] paired with an offset map:
         * `nfcToOrig[i]` is the offset in [text] where the NFC character at
         * position `i` starts. The last entry is `text.length` (sentinel),
         * so a token with NFC range `[b, e)` maps to original range
         * `[nfcToOrig[b], nfcToOrig[e])`, and the resulting substring is
         * guaranteed to exist verbatim in the caller's string.
         *
         * Why this exists: the UI locates tap spans via
         * `displayedText.indexOf(TokenSpan.surface)` on the original string.
         * If we NFC-normalized before segmentation and emitted surfaces
         * from the normalized form, decomposed Hangul jamo input (or any
         * NFD combining input) would silently break span lookup even
         * though tokenization succeeded. Mapping back to original offsets
         * keeps the invariant that surface ⊆ displayedText.
         *
         * Fast path: identity map when the input is already NFC. Slow path:
         * walk the original, recording each NFC character's source start
         * position by watching when incremental NFC length advances.
         * Correct for Hangul L+V(+T) composition, Latin NFD (e.g. "café"
         * as `e + U+0301`), and any mixed-script input. Complexity is
         * O(n²) on the slow path, acceptable for per-line OCR output.
         */
        internal fun normalizeWithOffsets(text: String): Pair<String, IntArray> {
            val normalized = Normalizer.normalize(text, Normalizer.Form.NFC)
            if (normalized == text) {
                return normalized to IntArray(text.length + 1) { it }
            }

            val map = IntArray(normalized.length + 1)
            var prevNfcLen = 0
            for (origIdx in 1..text.length) {
                val curNfcLen =
                    Normalizer.normalize(text.substring(0, origIdx), Normalizer.Form.NFC).length
                while (prevNfcLen < curNfcLen) {
                    // A new NFC character just appeared; its source sequence
                    // began at the char we just processed (origIdx - 1).
                    map[prevNfcLen] = origIdx - 1
                    prevNfcLen++
                }
            }
            map[normalized.length] = text.length
            return normalized to map
        }
    }
}
