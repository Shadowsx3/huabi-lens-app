package com.huabi.lens.language

import com.huabi.lens.nativebridge.HuabiNative

/**
 * Typed bridge to the native sentence-boundary engine in the Rust
 * `huabi-core` crate (`rust/huabi-core/src/sentence.rs`). It is the ONLY
 * implementation behind [SentenceBoundaries] and [JapaneseSentenceSplitter]:
 * there is no Kotlin fallback. When the native library is unavailable every
 * call fails loudly with [IllegalStateException] naming the missing library
 * (through [HuabiNative], the same posture as the grammar matcher).
 *
 * Offsets are Kotlin `String` indices (UTF-16 code units). The flat native
 * `IntArray` results encode end-exclusive ranges/slices as `[start, end, ...]`;
 * the public Kotlin APIs keep their `List<Int>`, `List<IntRange>` and
 * `List<SentenceSlice>` shapes. Text crosses JNI as a `String` (no `char[]`
 * copies); the Rust side converts once to UTF-16 for exact offset parity,
 * including surrogate pairs such as emoji.
 */
object NativeSentenceSplitter {

    fun ends(
        text: String,
        start: Int = 0,
        end: Int = text.length,
        breakOnNewline: Boolean = false,
        ellipsisAsBoundary: Boolean = false,
    ): List<Int> {
        val raw = HuabiNative.sentenceEnds(text, start, end, breakOnNewline, ellipsisAsBoundary)
        return raw.asList()
    }

    fun ranges(
        text: String,
        start: Int = 0,
        end: Int = text.length,
        breakOnNewline: Boolean = false,
        ellipsisAsBoundary: Boolean = false,
    ): List<IntRange> {
        val flat = HuabiNative.sentenceRanges(text, start, end, breakOnNewline, ellipsisAsBoundary)
        if (flat.isEmpty()) return emptyList()
        val out = ArrayList<IntRange>(flat.size / 2)
        var i = 0
        while (i + 1 < flat.size) {
            val s = flat[i]
            val e = flat[i + 1]
            if (e > s) out.add(s until e)
            i += 2
        }
        return out
    }

    fun slices(text: String): List<SentenceSlice> {
        val flat = HuabiNative.sentenceSlices(text)
        if (flat.isEmpty()) return emptyList()
        val out = ArrayList<SentenceSlice>(flat.size / 2)
        var i = 0
        while (i + 1 < flat.size) {
            val s = flat[i]
            val e = flat[i + 1]
            if (e > s) out.add(SentenceSlice(text.substring(s, e), s, e))
            i += 2
        }
        return out
    }
}
