package com.huabi.lens.dictionary

import java.text.Normalizer

/**
 * Japanese kana and furigana helpers: kana conversion ([katakanaToHiragana],
 * [hiraganaToKatakana]), character classes ([isKanji], [isKana], [hiraganaOf])
 * and compound furigana splitting ([splitFurigana]). The name
 * predates the move of deinflection out of this object: lookups deinflect
 * through [com.huabi.lens.dictionary.deinflect.JapaneseDeinflector], and
 * morphological analysis lives in [SudachiJapaneseTokenizer].
 */
object Deinflector {

    /** Convert katakana to hiragana (analyzers emit katakana; JMdict stores hiragana).
     *  Half-width katakana (with its separate dakuten/handakuten marks) is
     *  widened to full-width first, and the iteration marks ヽ/ヾ map
     *  to ゝ/ゞ; prolonged sound marks, kanji and Latin text stay as-is. */
    fun katakanaToHiragana(text: String): String {
        val normalized = normalizeJapaneseQuery(text)
        return buildString(normalized.length) {
            for (c in normalized) {
                when {
                    c in '\u30A1'..'\u30F6' -> append(c - 0x60)
                    c == 'ヽ' -> append('ゝ')
                    c == 'ヾ' -> append('ゞ')
                    else -> append(c)
                }
            }
        }
    }

    /** Convert hiragana to katakana - the inverse of [katakanaToHiragana].
     *  Prefix search folds a query both ways before scanning the reading
     *  table, because JMdict stores loanword readings in katakana (テレビ)
     *  while a user typically types hiragana (てれび). Half-width
     *  katakana is widened to full-width first; ゝ/ゞ map to ヽ/ヾ. */
    fun hiraganaToKatakana(text: String): String {
        val normalized = normalizeJapaneseQuery(text)
        return buildString(normalized.length) {
            for (c in normalized) {
                when {
                    c in '\u3041'..'\u3096' -> append(c + 0x60)
                    c == 'ゝ' -> append('ヽ')
                    c == 'ゞ' -> append('ヾ')
                    else -> append(c)
                }
            }
        }
    }

    /**
     * Normalizes a Japanese query without changing full-width katakana into
     * hiragana: NFC composes decomposed dakuten kana, and half-width katakana
     * runs are widened to full-width via NFKC so headword, reading and prefix
     * queries match the pack's stored forms. Half-width punctuation outside
     * the katakana block is left alone.
     */
    internal fun normalizeJapaneseQuery(text: String): String {
        if (text.isEmpty()) return text
        val composed = Normalizer.normalize(text, Normalizer.Form.NFC)
        val widened = normalizeHalfWidthKatakana(composed)
        return if (widened == composed) widened else Normalizer.normalize(widened, Normalizer.Form.NFC)
    }

    /** Widens half-width katakana letters, voiced/semi-voiced marks and the
     *  prolonged sound mark into their full-width forms. Combining marks stay
     *  attached to their base (half-width KA + dakuten becomes GA, not KA plus
     *  a separate mark). */
    private fun normalizeHalfWidthKatakana(text: String): String {
        var hasHalfWidth = false
        for (c in text) {
            if (c in '\uFF66'..'\uFF9F') {
                hasHalfWidth = true
                break
            }
        }
        if (!hasHalfWidth) return text
        return buildString(text.length) {
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c in '\uFF66'..'\uFF9F') {
                    val start = i
                    while (i < text.length && text[i] in '\uFF66'..'\uFF9F') i++
                    append(Normalizer.normalize(text.substring(start, i), Normalizer.Form.NFKC))
                } else {
                    append(c)
                    i++
                }
            }
        }
    }

    // ── Kana/kanji helpers ────────────────────────────────────────────────

    internal fun isKanji(c: Char) = c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF'
    internal fun isKana(c: Char) = c in '\u3040'..'\u309F' || c in '\u30A0'..'\u30FF'
    internal fun hiraganaOf(c: Char): Char = if (c in '\u30A1'..'\u30F6') c - 0x60 else c

    // ── Furigana tokenization ─────────────────────────────────────────────

    /** A segment from compound furigana splitting. */
    data class FuriganaPart(
        val text: String,
        val reading: String?   // reading if kanji segment, null if shared kana
    )

    /**
     * Split a surface/reading pair at all shared kana boundaries.
     *
     * Handles trailing okurigana (聞い/きい → [聞/き, い/—]), leading kana,
     * AND internal kana in compounds (取り出/とりだ → [取/と, り/—, 出/だ]).
     *
     * Uses a two-pointer scan: kana in the surface that matches the reading
     * at the corresponding position is a shared boundary. Kanji blocks consume
     * reading characters until the next shared kana is found (minimum 1 reading
     * char per kanji to prevent false matches like 相合い/あいあい).
     */
    fun splitFurigana(surface: String, reading: String): List<FuriganaPart> {
        val result = mutableListOf<FuriganaPart>()
        var si = 0
        var ri = 0

        while (si < surface.length && ri < reading.length) {
            if (isKana(surface[si]) && hiraganaOf(surface[si]) == hiraganaOf(reading[ri])) {
                // Shared kana — no furigana needed
                result += FuriganaPart(surface[si].toString(), reading = null)
                si++; ri++
            } else if (isKanji(surface[si])) {
                // Kanji block — find extent and corresponding reading
                val kanjiStart = si
                val readingStart = ri
                while (si < surface.length && isKanji(surface[si])) si++
                val kanjiCount = si - kanjiStart

                if (si < surface.length && isKana(surface[si])) {
                    // Search for next shared kana in reading (min offset = kanjiCount)
                    val target = hiraganaOf(surface[si])
                    var search = ri + kanjiCount
                    while (search < reading.length && hiraganaOf(reading[search]) != target) search++
                    if (search < reading.length) {
                        result += FuriganaPart(
                            surface.substring(kanjiStart, si),
                            reading.substring(readingStart, search)
                        )
                        ri = search
                        continue  // kana at si handled next iteration
                    }
                }
                // No split found or end of surface — emit remaining as one kanji block
                result += FuriganaPart(surface.substring(kanjiStart), reading.substring(readingStart))
                return result
            } else {
                // Kana not matching reading — emit as-is
                result += FuriganaPart(surface[si].toString(), reading = null)
                si++; ri++
            }
        }
        if (si < surface.length) {
            result += FuriganaPart(surface.substring(si), reading = null)
        }
        return result
    }
}
