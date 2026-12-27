package com.huabi.lens.language.tatoeba

import java.text.Normalizer
import java.util.Locale

/**
 * Text helpers shared by [TatoebaExampleFilter] and its policy tables.
 *
 * Everything here is pure JVM (no Android imports) so the filter can be
 * unit-tested as a plain JUnit test. Normalization is deliberately
 * conservative: display text only gets whitespace/control cleanup, while
 * matching and duplicate detection use NFKC + lowercase + kana folding.
 */
internal object TatoebaText {

    private val WHITESPACE = Regex("[\\s\\u3000]+")
    private val CONTROL = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")
    private val ZERO_WIDTH = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060\\uFEFF]")
    private val PUNCT_SYMBOL_SPACE = Regex("[\\p{P}\\p{S}\\s]+")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}']+")
    private val JAPANESE = Regex("[\\u3040-\\u30FF\\u3400-\\u9FFF\\uF900-\\uFAFF]")
    private val HIRAGANA = Regex("[\\u3040-\\u309F]")
    private val KATAKANA = Regex("[\\u30A0-\\u30FF]")
    private val KANJI = Regex("[\\u3400-\\u9FFF\\uF900-\\uFAFF]")
    private val LATIN = Regex("[A-Za-z]")
    private val DIGIT = Regex("[0-9]")

    fun normalizeDisplay(text: String): String =
        text.replace(CONTROL, " ")
            .replace(ZERO_WIDTH, "")
            .replace(WHITESPACE, " ")
            .trim()

    /** NFKC + lowercase + katakana-to-hiragana fold, for matching only. */
    fun fold(text: String): String {
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC)
        return foldKana(nfkc.lowercase(Locale.ROOT))
    }

    fun foldKana(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            sb.append(if (ch in '\u30A1'..'\u30F6') (ch.code - 0x60).toChar() else ch)
        }
        return sb.toString()
    }

    /** Hiragana-to-katakana fold, used only to mask target-word variants. */
    fun toKatakana(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            sb.append(if (ch in '\u3041'..'\u3096') (ch.code + 0x60).toChar() else ch)
        }
        return sb.toString()
    }

    fun duplicateKey(text: String): String =
        fold(text).replace(PUNCT_SYMBOL_SPACE, "")

    fun words(text: String): List<String> =
        fold(text).replace(NON_WORD, " ").trim().split(' ').filter { it.isNotEmpty() }

    /**
     * A light English stemmer for near-duplicate translation detection.
     * It only needs to make "plays / playing / played" collide, not to be
     * linguistically complete.
     */
    fun englishStem(token: String): String {
        var t = token
        if (t.length > 4) {
            t = when {
                t.endsWith("ing") && t.length > 5 -> t.dropLast(3)
                t.endsWith("ied") && t.length > 4 -> t.dropLast(3) + "y"
                t.endsWith("ed") && t.length > 4 -> t.dropLast(2)
                t.endsWith("ies") && t.length > 4 -> t.dropLast(3) + "y"
                t.endsWith("es") && t.length > 4 -> t.dropLast(2)
                t.endsWith("s") && !t.endsWith("ss") && t.length > 4 -> t.dropLast(1)
                t.endsWith("ly") && t.length > 5 -> t.dropLast(2)
                else -> t
            }
        }
        if (t.length >= 4 && t.endsWith("e")) t = t.dropLast(1)
        return t
    }

    fun englishStemWords(text: String): List<String> = words(text).map { englishStem(it) }

    fun hasJapanese(text: String): Boolean = JAPANESE.containsMatchIn(text)
    fun hiraganaCount(text: String): Int = HIRAGANA.findAll(text).count()
    fun katakanaCount(text: String): Int = KATAKANA.findAll(text).count()
    fun kanjiCount(text: String): Int = KANJI.findAll(text).count()
    fun latinCount(text: String): Int = LATIN.findAll(text).count()
    fun digitCount(text: String): Int = DIGIT.findAll(text).count()
    fun hasLatinLetter(text: String): Boolean = LATIN.containsMatchIn(text)
    fun hasDigit(text: String): Boolean = DIGIT.containsMatchIn(text)

    /** Letters/numbers/CJK only: punctuation, symbols and spaces are ignored. */
    fun contentLength(text: String): Int =
        text.replace(Regex("[\\s\\u3000]"), "")
            .replace(Regex("[\\p{P}\\p{S}]"), "")
            .length

    fun bigrams(text: String): Set<String> {
        val key = duplicateKey(text)
        if (key.length < 2) return if (key.isEmpty()) emptySet() else setOf(key)
        val out = HashSet<String>(key.length)
        for (i in 0 until key.length - 1) out += key.substring(i, i + 2)
        return out
    }

    fun jaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var intersection = 0
        for (x in a) if (x in b) intersection++
        val union = a.size + b.size - intersection
        return if (union == 0) 0.0 else intersection.toDouble() / union
    }

    fun isAllKatakana(text: String): Boolean {
        var sawKana = false
        for (ch in text) {
            when {
                ch in '\u30A0'..'\u30FF' || ch == 'ー' || ch == '・' -> sawKana = true
                ch.isWhitespace() -> Unit
                else -> return false
            }
        }
        return sawKana
    }
}
