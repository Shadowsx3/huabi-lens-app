package com.huabi.lens.ocr.core

/**
 * Conservative, shared OCR text repairs that used to live only in the game
 * emulator helper. Running them in [RecognizedTextNormalizer] gives every
 * engine and every surface (capture overlay, live translation, reader/manga
 * OCR, camera/import, accessibility and the emulator) the same cleanup for
 * high-frequency pixel/outline OCR slips:
 *  - a selection cursor misread as a leading arrow, latin `D`, or kana
 *    (レ/ト/じ/し/ひ/び/ぴ) before a known word;
 *  - dakuten moved/added on こ in common words (`おとごのこ` -> `おとこのこ`);
 *  - a few frequent menu/dialogue word slips.
 *
 * All replacements are same-length; leading drops are reported as a prefix
 * length so RecognizedTextNormalizer can re-base its character boxes.
 */
object OcrTextRepair {

    /** Solid/geometric menu bullets and arrows worth trimming at line edges. */
    const val EDGE_BULLETS = "□■▪▫●○◎◇◆▶►▸▹▻◀◁◂◃✓✔》〉›»→⇒➤➢"

    private const val LEADING_ARROWS = "▶►▸▹▻◀◁◂◃》〉›»→⇒➤➢>≫"

    private val KNOWN_WORDS = listOf(
        "おとこのこ", "おんなのこ", "おとごのこ", "おとこのご", "おんなのご",
        "はじめから", "つづきから", "おわる", "つづける",
    )

    private val CURSOR_PREFIXES = listOf("じ", "し", "レ", "ト", "ひ", "び", "ぴ")

    private fun isHiraganaOrHan(c: Char): Boolean =
        c in '\u3040'..'\u309f' || c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf'

    private fun isCjkChar(c: Char): Boolean =
        c in '\u3040'..'\u30ff' || c in '\u4e00'..'\u9fff' ||
            c in '\u3400'..'\u4dbf' || c in '\uac00'..'\ud7a3'

    /**
     * Number of leading characters to drop for a misread selection cursor,
     * including any whitespace that followed it: arrows, `D`/`d` before CJK
     * text (never before English words or katakana labels), `レ`/`ト` before
     * kana/kanji, and a leading kana cursor before a known word.
     */
    fun leadingCursorDropCount(text: String): Int {
        if (text.isEmpty()) return 0
        var drop = 0
        var changed = true
        while (changed && drop < text.length) {
            changed = false
            val rest = text.substring(drop)
            val first = rest[0]
            if (first in LEADING_ARROWS) {
                drop += 1 + countLeadingWhitespace(rest, 1)
                changed = true
                continue
            }
            if ((first == 'レ' || first == 'ト') && rest.length > 1 && isHiraganaOrHan(rest[1])) {
                drop += 1 + countLeadingWhitespace(rest, 1)
                changed = true
                continue
            }
            if (first == 'D' || first == 'd') {
                val afterD = rest.substring(1)
                val afterWs = afterD.trimStart()
                val next = afterWs.firstOrNull()
                val separated = afterD.isEmpty() || afterD.first().isWhitespace() ||
                    afterD.first() in ".:)-|]"
                val cursor = next != null && if (separated) {
                    isCjkChar(next)
                } else {
                    isHiraganaOrHan(next)
                }
                if (cursor) {
                    drop += rest.length - afterWs.length
                    changed = true
                    continue
                }
            }
            // A leading kana cursor before a known menu/dialogue word:
            // "じおとごのこ!" / "ひおとこのこ!" / "レおとこのこ!".
            var wordDrop = 0
            for (word in KNOWN_WORDS) {
                for (prefix in CURSOR_PREFIXES) {
                    if (!rest.startsWith(prefix)) continue
                    val afterPrefixRaw = rest.substring(prefix.length)
                    val afterPrefix = afterPrefixRaw.trimStart()
                    if (!afterPrefix.startsWith(word)) continue
                    val afterWord = afterPrefix.substring(word.length)
                    if (afterWord.isEmpty() || afterWord.first() in "！!…。？?") {
                        wordDrop = prefix.length + (afterPrefixRaw.length - afterPrefix.length)
                        break
                    }
                }
                if (wordDrop > 0) break
            }
            if (wordDrop > 0) {
                drop += wordDrop
                changed = true
            }
        }
        return drop.coerceAtMost(text.length)
    }

    private fun countLeadingWhitespace(text: String, from: Int): Int {
        var i = from
        while (i < text.length && text[i].isWhitespace()) i++
        return i - from
    }

    /** Same-length high-frequency OCR corrections; safe on any Japanese line. */
    fun repairKnownJapanese(text: String): String {
        if (text.isEmpty()) return text
        return text
            .replace("おとごのこ", "おとこのこ")
            .replace("おとこのご", "おとこのこ")
            .replace("おんなのご", "おんなのこ")
            .replace("おなまえをどうそ", "おなまえをどうぞ")
            .replace("ホームページだっこ", "ホームページごっこ")
            .replace("ほーむぺーじだっこ", "ほーむぺーじごっこ")
    }
}
