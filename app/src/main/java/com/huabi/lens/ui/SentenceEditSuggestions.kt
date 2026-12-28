package com.huabi.lens.ui

import com.huabi.lens.language.SentenceBoundaries

/** Shared suggestion model for every sentence editor in the app. */
enum class SentenceSuggestionPlacement { BEFORE, AFTER }

data class SentenceEditSuggestion(
    val text: String,
    val placement: SentenceSuggestionPlacement,
    val likelyContinuation: Boolean = false,
)

/**
 * Suggests nearby detected sentences/lines that likely belong with the
 * sentence being edited. Used by Reader lookup cards and the capture/result
 * source editor, while the emulator feeds its own sentence units through the
 * same UI model.
 */
object SentenceEditSuggestions {

    private const val MAX_SUGGESTIONS = 4
    private const val MAX_CANDIDATE_CHARS = 180
    private const val MID_SENTENCE_ENDINGS = "、，,：:;；「『（(【[〈《“のをにはがでとおへやてばしも"
    private const val CONTINUATION_STARTS = "。、，,．.！？!?）」』】〕〉》”’…‥"
    private const val SENTENCE_TERMINALS = "。！？!?．."
    private const val CLOSERS = "」』）)】〕〉》”’\"'］｝"
    private const val NO_SPACE_BEFORE = ".,;:!?)]}%、，。．！？：；）」』】〕〉》”’"
    private const val NO_SPACE_AFTER = "([{「『（【[〈《“‘"
    private val WHITESPACE = Regex("\\s+")

    private data class RankedSuggestion(
        val order: Int,
        val suggestion: SentenceEditSuggestion,
    )

    fun fromContext(
        current: String,
        context: String?,
        languageCode: String,
        draft: String = current,
        max: Int = MAX_SUGGESTIONS,
    ): List<SentenceEditSuggestion> {
        val raw = context?.trim().orEmpty()
        if (raw.isEmpty() || max <= 0) return emptyList()
        val candidates = splitCandidates(raw)
        if (candidates.isEmpty()) return emptyList()
        val currentClean = normalize(current)
        val draftClean = normalize(draft)
        val anchor = when {
            currentClean.isEmpty() -> -1
            else -> {
                val exact = candidates.indexOfFirst { normalize(it) == currentClean }
                if (exact >= 0) {
                    exact
                } else {
                    candidates.indexOfFirst { normalize(it).contains(currentClean) }
                }
            }
        }

        val ranked = ArrayList<RankedSuggestion>()
        val seen = HashSet<String>()
        var nextOrder = 0
        fun consider(index: Int) {
            val order = nextOrder++
            if (index == anchor) return
            val text = candidates.getOrNull(index)?.trim().orEmpty()
            if (text.isEmpty() || text.length > MAX_CANDIDATE_CHARS) return
            val n = normalize(text)
            if (n.isEmpty() || n == currentClean) return
            if (!seen.add(n)) return
            if (alreadyInDraft(draft, draftClean, text, n)) return
            val before = anchor >= 0 && index < anchor
            val likely = if (before) {
                likelyContinues(text, draft, languageCode)
            } else {
                likelyContinues(draft, text, languageCode)
            }
            ranked.add(
                RankedSuggestion(
                    order = order,
                    suggestion = SentenceEditSuggestion(
                        text = text,
                        placement = if (before) SentenceSuggestionPlacement.BEFORE
                        else SentenceSuggestionPlacement.AFTER,
                        likelyContinuation = likely,
                    ),
                ),
            )
        }

        if (anchor >= 0) {
            var distance = 1
            while (anchor + distance < candidates.size || anchor - distance >= 0) {
                if (anchor + distance < candidates.size) consider(anchor + distance)
                if (anchor - distance >= 0) consider(anchor - distance)
                distance++
            }
        } else {
            // The edited sentence is not part of the wider context: offer the
            // context from its first line instead of silently dropping line 0.
            for (index in candidates.indices) consider(index)
        }

        return ranked
            .sortedWith(
                compareByDescending<RankedSuggestion> { it.suggestion.likelyContinuation }
                    .thenBy { it.order },
            )
            .take(max)
            .map { it.suggestion }
    }

    fun applyDraft(draft: String, suggestion: SentenceEditSuggestion, languageCode: String): String {
        val current = draft.trim()
        if (current.isEmpty()) return suggestion.text.trim()
        return when (suggestion.placement) {
            SentenceSuggestionPlacement.BEFORE -> join(suggestion.text, current, languageCode)
            SentenceSuggestionPlacement.AFTER -> join(current, suggestion.text, languageCode)
        }
    }

    fun join(a: String, b: String, languageCode: String): String {
        val left = a.trim()
        val right = b.trim()
        if (left.isEmpty()) return right
        if (right.isEmpty()) return left
        val sep = separator(languageCode, left + right)
        if (sep.isEmpty()) return left + right
        if (right.first() in NO_SPACE_BEFORE || left.last() in NO_SPACE_AFTER) return left + right
        return "$left$sep$right"
    }

    private fun separator(languageCode: String, sample: String): String {
        val code = languageCode.trim().lowercase()
        // Thai is written without spaces between words, like CJK, so adjacent
        // sentences join directly. Recognise both the "th" language code and
        // Thai script in the sample (callers that pass an empty code rely on
        // script detection).
        val unspaced = code.startsWith("ja") || code.startsWith("zh") ||
            code == "cmn" || code == "yue" || code.startsWith("cmn-") || code.startsWith("cmn_") ||
            code.startsWith("yue-") || code.startsWith("yue_") ||
            SentenceBoundaries.isThaiLangCode(code) ||
            (code.isEmpty() && sample.any(::isCjkLike)) ||
            sample.any { SentenceBoundaries.isThaiChar(it) }
        return if (unspaced) "" else " "
    }

    private fun splitCandidates(context: String): List<String> {
        val out = ArrayList<String>()
        val lines = context.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (line in lines) {
            val ends = GbaSentenceEnds.ends(line)
            if (ends.isEmpty()) {
                out.add(line)
            } else {
                var start = 0
                for (end in ends) {
                    val piece = line.substring(start, end).trim()
                    if (piece.isNotEmpty()) out.add(piece)
                    start = end
                }
                val tail = line.substring(start).trim()
                if (tail.isNotEmpty()) out.add(tail)
            }
        }
        return out
    }

    private fun likelyContinues(before: String, after: String, languageCode: String): Boolean {
        val left = before.trimEnd()
        val right = after.trimStart()
        if (left.isEmpty() || right.isEmpty()) return false
        if (right.first() in CONTINUATION_STARTS) return true
        val core = left.trimEnd { it in CLOSERS }
        if (core.isEmpty()) return false
        val last = core.last()
        if (last in MID_SENTENCE_ENDINGS) return true
        if (last == '…' || last == '‥' || core.endsWith("...")) return true
        if (separator(languageCode, left + right).isEmpty() && last !in SENTENCE_TERMINALS) {
            val first = right.first()
            if (isCjkLike(first) || SentenceBoundaries.isThaiChar(first)) return true
        }
        return false
    }

    private fun alreadyInDraft(
        draft: String,
        draftClean: String,
        candidateText: String,
        candidateClean: String,
    ): Boolean {
        if (draftClean.isEmpty()) return false
        if (draftClean == candidateClean) return true
        if (!draftClean.contains(candidateClean)) return false
        if (candidateClean.length < 2) return true
        if (candidateText.any(::isCjkLike) || candidateText.any { SentenceBoundaries.isThaiChar(it) }) {
            return true
        }
        // Spaced languages: "Yes" must not count as already added just because
        // the draft happens to contain "Yesterday".
        val haystack = collapseWhitespace(draft)
        val needle = collapseWhitespace(candidateText)
        if (needle.isEmpty()) return false
        var from = 0
        while (true) {
            val at = haystack.indexOf(needle, from)
            if (at < 0) return false
            val prev = haystack.getOrNull(at - 1)
            val next = haystack.getOrNull(at + needle.length)
            val prevWord = prev != null && prev.isLetterOrDigit()
            val nextWord = next != null && next.isLetterOrDigit()
            if (!prevWord && !nextWord) return true
            from = at + 1
        }
    }

    private fun collapseWhitespace(text: String): String = text.trim().replace(WHITESPACE, " ")

    private fun isCjkLike(c: Char): Boolean =
        c in '\u3040'..'\u30ff' ||
            c in '\u3400'..'\u4dbf' ||
            c in '\u4e00'..'\u9fff' ||
            c in '\uf900'..'\ufaff' ||
            c in '\uff66'..'\uff9f'

    private fun normalize(text: String): String = text.filterNot { it.isWhitespace() }
}

/** Small local sentence-end scanner shared by suggestion splitting. */
internal object GbaSentenceEnds {
    private const val TERMINALS = "。！？!?．"
    private const val CLOSERS = "」』）)】〕〉》”’\"'］｝"
    private val TITLE_ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "sr", "sra", "jr", "st", "rev", "gen", "capt", "lt", "col",
    )

    fun ends(text: String): List<Int> = SentenceBoundaries.ends(text, breakOnNewline = false)

    private fun isLatinBoundary(text: String, index: Int): Boolean {
        val next = if (index + 1 < text.length) text[index + 1] else ' '
        // Only the final dot of an ellipsis or dot run can end a sentence.
        if (next == '.') return false
        if (index > 0 && text[index - 1] == '.') {
            return index + 1 >= text.length || next.isWhitespace() ||
                next in CLOSERS || next in TERMINALS
        }
        val prev = if (index > 0) text[index - 1] else ' '
        if (prev.isDigit() && next.isDigit()) return false
        if (prev.isLetter()) {
            var start = index - 1
            while (start > 0 && text[start - 1].isLetter()) start--
            val word = text.substring(start, index)
            if (word.lowercase() in TITLE_ABBREVIATIONS) return false
            // Initials such as "J. K. Rowling" are not sentence ends.
            val beforeWord = text.getOrNull(start - 1)
            if (word.length == 1 && word[0].isUpperCase() &&
                (beforeWord == null || beforeWord.isWhitespace())
            ) {
                return false
            }
        }
        return index + 1 >= text.length || next.isWhitespace() || next in CLOSERS ||
            next in TERMINALS
    }
}
