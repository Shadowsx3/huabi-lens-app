package com.huabi.lens.language

import com.huabi.lens.nativebridge.HuabiNative
import java.text.Normalizer

/**
 * Rule-based Korean lookup fallback and contracted-form recovery used when
 * KOMORAN's direct citation form or the dictionary misses an entry.
 *
 * KOMORAN handles the backbone of Korean morphology (particles, verb endings,
 * compound 하다/되다 verbs). This helpers' candidate generator runs in the
 * Rust `huabi-core` crate (`rust/huabi-core/src/korean.rs::lookup_candidates`)
 * and is called through JNI: formal/polite endings (감사합니다 → 감사하다,
 * 먹었어요 → 먹다), contractions (가요 → 가다, 봤어요 → 보다) and noun +
 * particle surfaces (사과를 → 사과). Candidates are ordered most-specific
 * first and callers try them only after the direct dictionary lookup misses.
 */
object KoreanMorphology {

    /**
     * Ordered dictionary-form candidates for [word]. Always includes the
     * NFC-normalized original first; returns at most ~24 unique non-empty
     * strings and never throws on non-Korean input.
     */
    fun lookupCandidates(word: String): List<String> {
        val w = Normalizer.normalize(word.trim(), Normalizer.Form.NFC)
        if (w.isEmpty()) return emptyList()
        return HuabiNative.koreanLookupCandidates(w)
    }
}
