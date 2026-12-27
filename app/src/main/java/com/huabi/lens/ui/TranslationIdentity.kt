package com.huabi.lens.ui

/**
 * Pure "does this translation need painting?" rules shared by every
 * auto-translate tier (live reconciler, pinhole, one-shot overlay).
 *
 * No Android framework types are touched here, so the whole decision table is
 * plain JVM unit-testable ([AutoTranslatePresentationTest]).
 */
internal object TranslationIdentity {

    /**
     * Text folded for "is this translation actually saying something new?"
     * comparison: NFKC (full-width digits/letters and half-width katakana
     * fold to their canonical forms), lower-cased, and only Unicode letters
     * and digits kept. Whitespace, punctuation and symbols are dropped, so
     * `？ ？ ？`, `? ? ?` and `？？？` all fold to the empty string.
     */
    fun normalizedText(text: String): String {
        if (text.isEmpty()) return ""
        val nfkc = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC)
        val out = StringBuilder(nfkc.length)
        for (ch in nfkc) {
            if (ch.isLetterOrDigit()) out.append(ch.lowercaseChar())
        }
        return out.toString()
    }

    /**
     * True when [sourceText] contains at least one letter - something a
     * translator can actually change. Rows of punctuation, symbols or bare
     * numbers (`? ? ?`, `...`, `100`) are left as the game drew them: covering
     * them with a same-looking patch only produces an "external sticker"
     * seam, and machine translation passes them through unchanged anyway.
     */
    fun isTranslatableSource(sourceText: String): Boolean =
        sourceText.any { it.isLetter() }

    /**
     * True when [translatedText] adds nothing over [sourceText]: blank (a
     * failed or skipped translation) or effectively identical after
     * [normalizedText] folding (a symbol row, a number, a name or phrase the
     * backend returned verbatim, or the same-language bypass). A blank
     * [sourceText] is never called redundant here - callers that never
     * stamped a source (hand-built test boxes) keep their box.
     */
    fun isRedundantTranslation(sourceText: String, translatedText: String): Boolean {
        if (translatedText.isBlank()) return true
        val tr = normalizedText(translatedText)
        if (tr.isEmpty()) return true
        if (sourceText.isBlank()) return false
        val src = normalizedText(sourceText)
        if (src.isEmpty()) return true
        return src == tr
    }

    /**
     * True when a finished translation box should stay unpainted so the
     * original game art shows through: not furigana, a non-blank source and
     * translation, and the translation is [isRedundantTranslation] to the
     * source. Pending skeleton boxes (blank translated text) are NOT
     * redundant - they still count as awaiting a translation.
     */
    fun isRedundantBox(box: TextBox): Boolean {
        if (box.isFurigana) return false
        if (box.sourceText.isBlank() || box.translatedText.isBlank()) return false
        return isRedundantTranslation(box.sourceText, box.translatedText)
    }
}
