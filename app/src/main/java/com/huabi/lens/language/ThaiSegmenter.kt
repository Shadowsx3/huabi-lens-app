package com.huabi.lens.language

/**
 * Splits Thai text (which has no inter-word spaces) into in-order word
 * surfaces.
 *
 * **Verbatim-substring contract:** every returned surface is a verbatim
 * substring of the input, so downstream tap-to-lookup can re-locate it via
 * `text.indexOf(surface)` (the offsetless [TokenSpan] contract — see
 * `DragLookupController`). Implementations must NOT normalize, reorder, or
 * otherwise rewrite tokens; all normalization belongs in the dictionary lookup
 * key. `segment(s).joinToString("") == s` always holds.
 *
 * The v1 implementation is [MaximalMatchThaiSegmenter] (a faithful port of
 * PyThaiNLP's `newmm` dictionary maximal-matcher over our own wordlist). This
 * interface exists so the algorithm can later be swapped (e.g. a
 * frequency/unigram model) without touching [ThaiEngine].
 */
interface ThaiSegmenter {
    fun segment(text: String): List<String>
}

/**
 * True when [token] contains at least one Thai **consonant**
 * (U+0E01..U+0E2E) — the Thai analogue of "is this a word worth looking up".
 * Every real Thai word (including Sanskrit/Pali loans with ฤ/ฦ, which lie in
 * the same range) carries a consonant; dependent/leading vowels and tone marks
 * alone cannot form a word.
 *
 * Deliberately NOT `token.any { it in THAI_RANGE }`: U+0E00..U+0E7F also
 * covers Thai digits ๐-๙ (U+0E50..U+0E59), the repetition mark ๆ (U+0E46),
 * paiyannoi ฯ (U+0E2F), the baht sign ฿ (U+0E3F), tone marks/diacritics
 * (U+0E47..U+0E4E), dependent vowels (U+0E30..U+0E3A, U+0E40..U+0E45), and
 * punctuation (U+0E4F, U+0E5A..U+0E5B). A bare `ๆ`, `ฯ`, `๑๒๓`, `฿`, stray
 * tone mark or orphan vowel is not a dictionary word and must not become a
 * tappable span. Combining marks attached to a consonant (น้ำ, ก็, เป๊ะ) pass
 * because the consonant is present.
 *
 * Single-syllable Thai words (ไป, มา, กิน, ก็) pass — there is deliberately no
 * `length < 2` floor like LatinEngine's.
 */
internal fun isThaiLookupWorthy(token: String): Boolean =
    token.any { it in 'ก'..'ฮ' }
