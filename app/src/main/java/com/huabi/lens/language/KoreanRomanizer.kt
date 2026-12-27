package com.huabi.lens.language

import com.huabi.lens.nativebridge.HuabiNative

/**
 * Hangul to Revised Romanization ("as it is said") pronunciation hints for
 * Korean tokens.
 *
 * The transcriber lives in the Rust `huabi-core` crate
 * (`rust/huabi-core/src/korean.rs::romanize`) and is reached through JNI, so
 * per-token readings on a scanned screen or a reader page stay native-speed
 * with no per-syllable Kotlin allocations. It applies coda neutralization,
 * liaison, nasalization, liquid assimilation, ㅎ aspiration/deletion, common
 * clusters and palatalization (같이 → gachi, 굳이 → guji); spaces, punctuation
 * and non-Hangul text pass through unchanged.
 */
object KoreanRomanizer {

    /** Romanize [text]; Hangul runs are converted, everything else is kept. */
    fun romanize(text: String): String {
        if (text.isEmpty()) return text
        return HuabiNative.romanizeKorean(text)
    }

    /** True when [text] contains at least one precomposed Hangul syllable. */
    fun containsHangul(text: String): Boolean = text.any(::isHangulSyllable)

    private fun isHangulSyllable(c: Char): Boolean = c in '\uAC00'..'\uD7A3'
}
