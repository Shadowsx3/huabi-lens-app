package com.huabi.lens.ui.emulator

/**
 * Suggests nearby detected sentences that likely belong with the sentence
 * being edited in the emulator.
 *
 * The editor is meant to fix OCR splits/merges: after the user adds the next
 * detected line the suggestion list advances to the following one, and lines
 * already present in the draft are never suggested again.
 */
object GbaSentenceSuggestions {

    enum class Placement { BEFORE, AFTER }

    data class Suggestion(
        val sentenceId: Int,
        val text: String,
        val placement: Placement,
        /** True when the joining boundary reads like mid-sentence prose. */
        val likelyContinuation: Boolean,
    )

    private const val MAX_SUGGESTIONS = 4
    private const val MAX_CANDIDATE_CHARS = 160
    private const val MID_SENTENCE_ENDINGS = "、，,：:;；「『（(【[〈《“のをにはがでとおへやてばしも"
    private const val CONTINUATION_STARTS = "。、，,．.！？!?）」』】〕〉》”’…‥"

    fun suggest(
        sentences: List<GbaSentenceUnit>,
        activeId: Int,
        draft: String,
        languageCode: String,
        max: Int = MAX_SUGGESTIONS,
    ): List<Suggestion> {
        if (sentences.size < 2 || max <= 0) return emptyList()
        val activeIndex = sentences.indexOfFirst { it.id == activeId }
        if (activeIndex < 0) return emptyList()
        val draftClean = normalize(draft)
        val activeText = normalize(sentences[activeIndex].text)
        val contained = { text: String ->
            val n = normalize(text)
            n.isNotEmpty() && (draftClean.contains(n) || n == activeText && draftClean == activeText && activeText.isEmpty())
        }
        val out = ArrayList<Suggestion>()
        val seenTexts = HashSet<String>()

        fun add(index: Int) {
            if (out.size >= max) return
            val unit = sentences.getOrNull(index) ?: return
            val normalized = normalize(unit.text)
            if (normalized.isEmpty() || normalized.length > MAX_CANDIDATE_CHARS) return
            if (draftClean.contains(normalized) || !seenTexts.add(normalized)) return
            val placement = if (index < activeIndex) Placement.BEFORE else Placement.AFTER
            val likely = if (placement == Placement.AFTER) {
                likelyContinues(draft.trim(), unit.text, languageCode)
            } else {
                likelyContinues(unit.text, draft.trim(), languageCode)
            }
            out.add(Suggestion(unit.id, unit.text.trim(), placement, likely))
        }

        // Nearest next and previous first; then nearest remaining lines in
        // either direction. Adding one automatically advances this walk.
        var next = activeIndex + 1
        while (next < sentences.size && contained(sentences[next].text)) next++
        add(next)
        var prev = activeIndex - 1
        while (prev >= 0 && contained(sentences[prev].text)) prev--
        add(prev)
        var distance = 2
        while (out.size < max && (activeIndex + distance < sentences.size || activeIndex - distance >= 0)) {
            if (activeIndex + distance < sentences.size) add(activeIndex + distance)
            if (out.size < max && activeIndex - distance >= 0) add(activeIndex - distance)
            distance++
        }
        // Likely continuations first while preserving next-before-prev order.
        return out.sortedByDescending { it.likelyContinuation }
    }

    fun applyDraft(
        draft: String,
        suggestion: Suggestion,
        languageCode: String,
    ): String {
        val current = draft.trim()
        if (current.isEmpty()) return suggestion.text.trim()
        return when (suggestion.placement) {
            Placement.BEFORE -> join(suggestion.text, current, languageCode)
            Placement.AFTER -> join(current, suggestion.text, languageCode)
        }
    }

    fun join(a: String, b: String, languageCode: String): String {
        val left = a.trim()
        val right = b.trim()
        if (left.isEmpty()) return right
        if (right.isEmpty()) return left
        val sep = separator(languageCode)
        if (sep.isEmpty()) return left + right
        if (left.endsWith(" ") || right.startsWith(" ")) return left + right
        return "$left$sep$right"
    }

    private fun separator(languageCode: String): String {
        val code = languageCode.trim().lowercase()
        // Japanese, Chinese and Thai are written without inter-word spaces.
        return if (code.startsWith("ja") || code.startsWith("zh") || code.startsWith("th")) "" else " "
    }

    private fun likelyContinues(before: String, after: String, languageCode: String): Boolean {
        val left = before.trimEnd()
        val right = after.trimStart()
        if (left.isEmpty() || right.isEmpty()) return false
        if (right.first() in CONTINUATION_STARTS) return true
        val last = left.last()
        if (last in MID_SENTENCE_ENDINGS) return true
        if (last == '…' || left.endsWith("...") || left.endsWith("‥")) return true
        if (separator(languageCode).isEmpty() && last !in "。！？!?") {
            // CJK and Thai lines often wrap without punctuation; a following
            // line that starts with kana, kanji or Thai script is likely part
            // of the same sentence.
            val first = right.first()
            if (first in '\u3040'..'\u309f' || first in '\u4e00'..'\u9fff') return true
            if (first in '\u0e00'..'\u0e7f') return true
        }
        return false
    }

    private fun normalize(text: String): String =
        text.filterNot { it.isWhitespace() }
}
