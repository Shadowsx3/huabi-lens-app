package com.huabi.lens.dictionary

/**
 * Tokenizer-agnostic Japanese morphological-analysis contract. The
 * dictionary / lookup / furigana code depends on this interface rather than on
 * a specific analyzer, so the analyzer (kuromoji, Sudachi, …) is swappable.
 * [SudachiJapaneseTokenizer] is the production implementation.
 */
interface JapaneseTokenizer {
    /** Split [text] into morphemes, with [JaToken.begin]/[JaToken.end] indexing
     *  into the ORIGINAL [text]. */
    fun analyze(text: String): List<JaToken>
}

/** Half-open range `[start, end)` of a chunk split out of the input text. */
internal data class TextChunk(val start: Int, val end: Int)

/**
 * Drops tokens an analyzer should never emit and repairs the rest so the
 * downstream zip invariants hold: offsets inside [text], non-empty, ordered,
 * non-overlapping, and [JaToken.surface] exactly `text.substring(begin, end)`.
 * Analyzer-normalization drift (a surface that is not the original slice),
 * empty-string readings `"*"`, and `"*"` dictionary/normalized forms are
 * repaired here instead of surfacing as wrong ruby, TTS or phantom boxes.
 * A token that starts before the previous token ended is dropped (the
 * annotator fills any resulting hole with a plain span).
 */
internal fun sanitizeTokens(text: String, tokens: List<JaToken>): List<JaToken> {
    if (text.isEmpty() || tokens.isEmpty()) return emptyList()
    val n = text.length
    val out = ArrayList<JaToken>(tokens.size)
    var cursor = 0
    for (t in tokens) {
        if (t.begin < cursor || t.begin < 0 || t.begin >= n) continue
        if (t.end <= t.begin || t.end > n) continue
        val surface = text.substring(t.begin, t.end)
        if (surface.isEmpty()) continue
        val dictionaryForm = t.dictionaryForm.takeIf { it.isNotEmpty() && it != "*" } ?: surface
        val normalizedForm = t.normalizedForm.takeIf { it.isNotEmpty() && it != "*" } ?: surface
        val reading = t.reading?.takeIf { it.isNotEmpty() && it != "*" }
        out += if (t.surface == surface && t.dictionaryForm == dictionaryForm &&
            t.normalizedForm == normalizedForm && t.reading == reading
        ) {
            t
        } else {
            t.copy(
                surface = surface,
                dictionaryForm = dictionaryForm,
                normalizedForm = normalizedForm,
                reading = reading,
            )
        }
        cursor = t.end
    }
    return out
}

/**
 * Splits a very long input into tokenizer-sized chunks at safe boundaries:
 * after a line break or sentence terminator where possible, otherwise at a
 * hard limit that never cuts a UTF-16 surrogate pair. Text of at most
 * [maxChars] is one chunk `[0, text.length)`, so ordinary lines keep the
 * single-call behavior exactly. Offsets stay original-text offsets because
 * callers offset each chunk's tokens by [TextChunk.start].
 */
internal fun chunkTextForAnalysis(text: String, maxChars: Int = 6000): List<TextChunk> {
    if (text.isEmpty()) return emptyList()
    val limit = maxChars.coerceAtLeast(2)
    val n = text.length
    if (n <= limit) return listOf(TextChunk(0, n))
    val out = ArrayList<TextChunk>()
    var start = 0
    while (start < n) {
        var end = minOf(start + limit, n)
        if (end < n) {
            var split = -1
            var i = end - 1
            while (i > start) {
                val c = text[i]
                if (c == '\n' || c == '\r' || c == '。' || c == '．' || c == '！' ||
                    c == '？' || c == '!' || c == '?'
                ) {
                    split = i + 1
                    break
                }
                i--
            }
            if (split > start) {
                end = split
            } else if (text[end - 1].isHighSurrogate() && end < n && text[end].isLowSurrogate()) {
                end++
            }
        }
        out.add(TextChunk(start, end))
        start = end
    }
    return out
}

/**
 * One analyzed morpheme.
 *
 * [begin]/[end] are offsets into the original input text — verified on-device
 * that Sudachi's begin/end are original-text offsets that tile the input, so
 * furigana placement can rely on them. [reading] is katakana (as the analyzer
 * emits it), or null when absent; callers convert to hiragana where needed.
 * [dictionaryForm] and [normalizedForm] fall back to [surface] when the
 * analyzer has none (e.g. OOV).
 */
data class JaToken(
    val surface: String,
    val begin: Int,
    val end: Int,
    val category: JaCategory,
    val dictionaryForm: String,
    val normalizedForm: String,
    val reading: String?,
    val isOov: Boolean,
    /** UniDic inflection form (活用形, e.g. 連用形-一般, 語幹-一般), or null
     *  for non-conjugating morphemes / analyzers that don't report it.
     *  語幹 marks an incomplete stem awaiting a derivational continuation
     *  (良さ before そう) — see the re-glob's lemma-variant guard. */
    val inflectionForm: String? = null,
    /** UniDic 接続助詞 (て/で/が/し/から/けど…) — the particles that continue
     *  a conjugation or clause mid-stream. Drives the re-glob's
     *  conjugation-cut veto: a phrase join may not start at one (がどう) or
     *  right after one (言って|たな). False for analyzers that don't report
     *  level-2 POS — the veto then fails open to plain category checks. */
    val isConjunctiveParticle: Boolean = false,
    /** Non-linguistic material: UniDic 補助記号 (、。！？「」…) and 空白.
     *  Postpositions cannot attach across these, so a 接続助詞 right after
     *  one is expression-initial (、ていうか) — the conjugation-cut veto
     *  needs the distinction because [JaCategory.OTHER] alone conflates
     *  punctuation with prefixes and denylisted suffixes. */
    val isPunctuation: Boolean = false,
    /** UniDic 名詞,固有名詞 (person/place/org names). Names are the class small
     *  offline NMT mangles worst (kanji names translated semantically), so the
     *  short-text route vetoes any text containing one — it goes online
     *  instead. False for analyzers that don't report level-2 POS. */
    val isProperNoun: Boolean = false,
    /** UniDic conjugation type (活用型, e.g. 五段-カ行, 下一段-サ行, 助動詞-タ),
     *  or null for non-conjugating morphemes / analyzers that don't report
     *  it. Auxiliaries carry one too (させ is 下一段-サ行), which is how the
     *  inflection analyzer tells 書かれる's passive from 食べられる's potential
     *  or passive. */
    val conjugationType: String? = null,
    /** UniDic 非自立可能: a verb or adjective that can attach as an auxiliary
     *  (いる after て, ない after 高く). False for analyzers that don't report
     *  level-2 POS. */
    val isAuxiliaryCapable: Boolean = false,
    /** UniDic 助動詞語幹: an auxiliary stem filed under 形状詞 (そう in
     *  食べそうだ, よう in 食べるようだ). False for analyzers that don't report
     *  level-2 POS. */
    val isAuxiliaryStem: Boolean = false,
)

/**
 * Content / function-word category, mapped from an analyzer's part-of-speech.
 * Centralizes classification that was previously duplicated and IPADIC-specific
 * across [DictionaryManager] and [Deinflector].
 *
 * UniDic differences the migration must honor: na-adjectives are `形状詞` (not
 * IPADIC's `形容動詞`), pronouns are split out as `代名詞` (IPADIC lumps them
 * under `名詞`), and suffixes are promoted to their own level-1 `接尾辞`
 * (IPADIC kept them under the derived class: `名詞,接尾` / `形容詞,接尾`).
 * [fromUniDic] maps Sudachi's `partOfSpeech()[0]`; the three-argument
 * overload additionally resolves `接尾辞` by its level-2 subtype and surface.
 */
enum class JaCategory {
    NOUN, PRONOUN, VERB, ADJ_I, ADJ_NA, ADVERB, INTERJECTION, CONJUNCTION,
    PRENOMINAL, PARTICLE, AUX, OTHER;

    /** Worth a dictionary lookup / tappable. Equivalent to the old
     *  DictionaryManager.isContentWord set (名詞・動詞・形容詞・形容動詞・副詞・
     *  感動詞・接続詞・連体詞) plus pronouns (代名詞), which UniDic separates. */
    val isContent: Boolean
        get() = this == NOUN || this == PRONOUN || this == VERB || this == ADJ_I ||
            this == ADJ_NA || this == ADVERB || this == INTERJECTION ||
            this == CONJUNCTION || this == PRENOMINAL

    /** Verb, i-adjective or 形状詞 (na-adjective): the word heads a span that
     *  takes in the morphemes continuing it
     *  ([DictionaryManager.Companion.continuesConjugation]). A 形状詞 reports no
     *  活用形 of its own; its conjugation is the だ family after it (静か|だっ|た,
     *  静か|じゃ|ない, 静か|なら). A noun never starts one, even one UniDic marks
     *  形状詞可能 (学生|だっ|た, 元気|を). */
    val startsConjugation: Boolean
        get() = this == VERB || this == ADJ_I || this == ADJ_NA

    /** Particle / auxiliary (助動詞): the morphemes that always continue a
     *  conjugating word's span. With folding on, the span also takes certain
     *  content tokens after them (an auxiliary verb after て/で, 無い, そう);
     *  see [DictionaryManager.Companion.continuesConjugation]. */
    val isConjugationGlue: Boolean
        get() = this == PARTICLE || this == AUX

    companion object {
        /**
         * Map a Sudachi / UniDic POS. Suffixes (`接尾辞`) take the category of
         * the class they derive, resolved from the level-2 subtype — EXCEPT
         * the closed honorific/pluralizer lemma family, which stays [OTHER].
         *
         * The rule was designed against a full census of the core lexicon's
         * 1,987 接尾辞 rows (Sudachi DictionaryPrinter dump, 2026-08-23):
         *  - `形容詞的` (38 kana lemmas: づらい/にくい/やすい/がたい/っぽい/くさい +
         *    colloquial variants) and `動詞的` (めく/ぶる/じみる/がる/ばむ…) and
         *    `形状詞的` (だらけ/がち/げ/風/過ぎ/放し…) contain NO noise members —
         *    every lemma is a dictionary word a learner may need. Unconditional.
         *  - `名詞的` (1,134 lemmas) is content EXCEPT honorifics and
         *    pluralizers ([NOISE_SUFFIX_LEMMAS]) — grammar-transparent, and as
         *    content they would put a words-panel row on nearly every line of
         *    name-bearing dialogue. Everything else (ぶり/かた/つき/毎/counters/
         *    まみれ/ずくめ/ぐるみ/がてら…) is admitted.
         *
         * The denylist keys on NORMALIZED form, not surface: the lexicon
         * carries ~40 stretched surface variants (さ〜ん、ちゃぁん、くーん…) that
         * all normalize to さん/ちゃん/様/君 — one lemma entry covers the cloud,
         * and kanji spellings (田中様/山田君/私達) are denied consistently.
         * A kanji gate was REJECTED twice over: gating on surface kanji killed
         * meaning-bearing kana suffixes (ぶり in 五年ぶり — Codex review find),
         * and gating on normalized-form kanji still kills the self-normalizing
         * kana lemmas (つき/がてら/ぐるみ/ぽっち). Single-kana members (さ/め/げ/つ)
         * need no handling here: DictionaryManager.isLookupWorthy already
         * blocks single-hiragana forms at span emission (ら alone would leak
         * via its kanji normalized form 等 — it is denylisted).
         *
         * Anything else (unknown subtype) → [OTHER].
         */
        fun fromUniDic(majorPos: String, subPos: String, normalizedForm: String): JaCategory {
            if (majorPos != "接尾辞") return fromUniDic(majorPos)
            if (normalizedForm in NOISE_SUFFIX_LEMMAS) return OTHER
            return when (subPos) {
                "形容詞的" -> ADJ_I
                "名詞的" -> NOUN
                "形状詞的" -> ADJ_NA
                "動詞的" -> VERB
                else -> OTHER
            }
        }

        /** Grammar-transparent suffix lemmas (UniDic NORMALIZED forms): the
         *  honorifics and pluralizers, the census's only noise family. Kept
         *  non-content so they take no tap target and no words-panel row.
         *  Common whole compounds (王様/神様/私たち) are JMdict entries and
         *  still fuse via the phrase re-glob. */
        private val NOISE_SUFFIX_LEMMAS = setOf(
            "さん", "ちゃん", "たん", "やん", "ちん", "様", "君", // honorifics
            "達", "等", "共",                                   // pluralizers
        )

        /** Map a Sudachi / UniDic major POS class (`partOfSpeech()[0]`) alone.
         *  `接尾辞` maps to [OTHER] here; use the three-argument overload to
         *  resolve suffixes by subtype. */
        fun fromUniDic(majorPos: String): JaCategory = when (majorPos) {
            "名詞" -> NOUN
            "代名詞" -> PRONOUN
            "動詞" -> VERB
            "形容詞" -> ADJ_I
            "形状詞" -> ADJ_NA
            "副詞" -> ADVERB
            "感動詞" -> INTERJECTION
            "接続詞" -> CONJUNCTION
            "連体詞" -> PRENOMINAL
            "助詞" -> PARTICLE
            "助動詞" -> AUX
            else -> OTHER
        }
    }
}
