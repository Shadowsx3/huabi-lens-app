package com.huabi.lens.language

import com.huabi.lens.nativebridge.HuabiNative
import java.util.Locale

/**
 * One quote-aware sentence-boundary scanner shared by every surface that
 * cuts sentences out of OCR, book, capture or dictionary text.
 *
 * Rules (implemented in the native Rust `huabi-core` engine,
 * `rust/huabi-core/src/sentence.rs`, reached through [NativeSentenceSplitter]):
 *  - Terminal punctuation inside 「」『』（）() 【】 “” "" and similar pairs
 *    never splits the pair; it is held until the closing quote/bracket.
 *  - When a quoted sentence closes, it stays attached to what follows when
 *    that is a binder/attribution: Japanese particles and と/って (「…！」と
 *    いって…), Chinese speech attribution (「…！」他说), or a lowercase
 *    English reporting clause ("Wait!" she said). Adjacent quoted utterances
 *    ("Hi!" "Bye!") and ordinary next sentences still split.
 *  - Ellipses (…, ‥) never end a sentence on their own; dot runs ("...")
 *    end only when followed by whitespace/a closer/end.
 *  - Decimals (3.14), domains (example.com), URLs/emails, abbreviations
 *    (Mr., e.g., Ver.) and single-letter initials (J. K.) survive a Latin
 *    period.
 *  - Thai is written without inter-word spaces: unspaced `.`, `!` and `?`
 *    end Thai sentences before the next Thai/Latin/Digit character while
 *    Thai abbreviations (ดร., พ.ศ., น.ส., เม.ย.), ฯ/ๆ, combining marks,
 *    ellipses and URLs stay intact.
 *  - [breakOnNewline] additionally treats hard line breaks as boundaries
 *    (plain-text reader/news paragraphs); wrapped OCR lines pass false.
 *
 * The native Rust engine is the ONLY implementation: there is no Kotlin
 * fallback. If the native library is unavailable, calls throw
 * [IllegalStateException] naming the missing library (via [HuabiNative]).
 */
object SentenceBoundaries {

    /** True for `th`, `th-TH`, `th_TH`, etc. (case-insensitive). */
    fun isThaiLangCode(sourceLangCode: String): Boolean {
        val code = sourceLangCode.trim().lowercase(Locale.ROOT)
        val base = code.substringBefore('-').substringBefore('_')
        return base == "th"
    }

    /** True for any character in the Thai block U+0E00..U+0E7F. */
    fun isThaiChar(ch: Char): Boolean = ch in THAI_RANGE

    /** True when [text] contains Thai script (letters, marks or digits). */
    fun containsThai(text: String): Boolean = text.any { it in THAI_RANGE }

    /**
     * End offsets (exclusive, trailing closers included) of sentences that
     * ended at terminal punctuation. A trailing unterminated piece is not
     * returned here; [ranges] adds it.
     *
     * Delegates to the native Rust engine through [NativeSentenceSplitter];
     * offsets are UTF-16 `String` indices and match the previous Kotlin
     * scanner exactly, including surrogate pairs.
     */
    fun ends(
        text: String,
        start: Int = 0,
        end: Int = text.length,
        breakOnNewline: Boolean = false,
        ellipsisAsBoundary: Boolean = false,
    ): List<Int> = NativeSentenceSplitter.ends(text, start, end, breakOnNewline, ellipsisAsBoundary)

    /**
     * Trimmed sentence ranges over [text], including a trailing unterminated
     * piece when it has non-whitespace content. Delegates to the native Rust
     * engine through [NativeSentenceSplitter].
     */
    fun ranges(
        text: String,
        start: Int = 0,
        end: Int = text.length,
        breakOnNewline: Boolean = false,
        ellipsisAsBoundary: Boolean = false,
    ): List<IntRange> =
        NativeSentenceSplitter.ranges(text, start, end, breakOnNewline, ellipsisAsBoundary)
}
