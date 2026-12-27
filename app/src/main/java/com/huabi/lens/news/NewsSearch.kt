package com.huabi.lens.news

import com.huabi.lens.language.ChineseScriptVariant
import com.huabi.lens.translation.ChineseScriptConverter
import java.text.Normalizer
import java.util.Locale

/**
 * Text search for the news home (articles and saved words).
 *
 * Chinese readers meet both scripts: a learner who reads Simplified feeds may
 * search for 天气 while reading a Traditional headline 天氣 (or the reverse),
 * and saved words are often looked up by tone-less pinyin ("yinhang" for
 * 银行 / yín háng). [fold] folds case, full-width forms and Traditional
 * characters to Simplified through the app's OpenCC converter; [foldPinyin]
 * additionally strips tone marks and syllable separators. Non-Chinese text is
 * unaffected apart from case/width folding.
 */
object NewsSearch {
    private val simplified: ChineseScriptConverter? by lazy {
        runCatching {
            ChineseScriptConverter.forVariant(ChineseScriptVariant.SIMPLIFIED, inputIsTraditional = true)
        }.getOrNull()
    }

    /** Case-, width- and Simplified/Traditional-folded form of [text]. */
    fun fold(text: String): String {
        if (text.isEmpty()) return ""
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val converted = simplified?.let { runCatching { it.convert(nfkc) }.getOrNull() } ?: nfkc
        return converted.lowercase(Locale.ROOT)
    }

    /** Tone-less pinyin key: diacritics removed, "ü"/"v" folded to "u",
     *  only letters and digits kept and lower-cased. */
    fun foldPinyin(text: String): String {
        if (text.isEmpty()) return ""
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        for (raw in decomposed) {
            var c = raw
            // Drop combining marks left by NFD (tone marks, diaeresis).
            if (c.code in 0x0300..0x036F) continue
            if (c == 'ü' || c == 'Ü') c = 'u'
            if (c == 'v' || c == 'V') c = 'u'
            if (c.isLetterOrDigit()) sb.append(c.lowercaseChar())
        }
        return sb.toString()
    }

    /** True when [query] matches any of [fields], folding case/width and
     *  Simplified/Traditional variants. A blank query matches everything. */
    fun matchesFields(query: String, vararg fields: String): Boolean {
        val q = fold(query.trim())
        if (q.isEmpty()) return true
        return fields.any { fold(it).contains(q) }
    }

    fun matchesArticle(article: NewsArticle, query: String): Boolean =
        matchesFields(
            query,
            article.title,
            article.summary,
            article.sourceName,
            article.bodyText,
            article.bodyHtml,
        )

    /**
     * Saved-word search: ordinary folded matching across word, reading,
     * meaning, article title and sentence, plus tone-less pinyin matching on
     * the reading when the query contains Latin letters ("yinhang" or
     * "yin hang" matches yín háng).
     */
    fun matchesWord(word: SavedWord, query: String): Boolean {
        val trimmed = query.trim()
        val q = fold(trimmed)
        if (q.isEmpty()) return true
        if (matchesFields(trimmed, word.word, word.reading, word.meaning, word.articleTitle, word.sentence)) {
            return true
        }
        val pinQuery = foldPinyin(trimmed)
        if (pinQuery.isEmpty() || trimmed.none { it.isLetter() && it.code < 128 }) return false
        if (word.reading.isBlank()) return false
        return foldPinyin(word.reading).contains(pinQuery)
    }
}
