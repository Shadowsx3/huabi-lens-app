package com.huabi.lens.grammar

import com.huabi.lens.nativebridge.ThaiGrammarNative

/**
 * Token view of the Rust Thai tokenizer for [ThaiGrammarDatabase] diagnostics
 * and tests.
 *
 * Tokenization itself lives in the Rust `huabi_core` library
 * (`rust/huabi-core/src/thai_grammar.rs`): every token is a verbatim substring
 * of the input (UTF-16 offsets preserved), Thai runs are segmented by
 * longest match against the built-in function-word lexicon at Thai Character
 * Cluster boundaries with one-TCC-cluster fallback, whitespace is skipped, and
 * digits (ASCII/Thai, grouped/decimal), Latin runs, punctuation and other code
 * units become separate tokens. There is no Kotlin tokenizer fallback: if the
 * native library is unavailable, [tokenize] throws [IllegalStateException].
 */
internal enum class ThaiTokenKind { WORD, CLUSTER, NUMBER, PUNCT, OTHER }

internal data class ThaiToken(
    val surface: String,
    val start: Int,
    val end: Int,
    val kind: ThaiTokenKind,
)

internal object ThaiGrammarLexicon {

    private val KINDS: Array<ThaiTokenKind> = arrayOf(
        ThaiTokenKind.WORD,
        ThaiTokenKind.CLUSTER,
        ThaiTokenKind.NUMBER,
        ThaiTokenKind.PUNCT,
        ThaiTokenKind.OTHER,
    )

    /** Tokenizes [text] through the Rust `huabi_core` tokenizer. */
    fun tokenize(text: String): List<ThaiToken> {
        if (text.isEmpty()) return emptyList()
        val rows = ThaiGrammarNative.tokenize(text)
        val out = ArrayList<ThaiToken>(rows.size)
        for (row in rows) {
            val kind = KINDS.getOrNull(row.kindCode)
                ?: throw IllegalStateException(
                    "huabi_core thaiGrammarTokenize returned unknown token kind ${row.kindCode}",
                )
            out.add(ThaiToken(row.surface, row.start, row.end, kind))
        }
        return out
    }
}
