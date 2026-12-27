package com.huabi.lens.language

/**
 * The single authoritative analysis of one piece of source text — the model
 * at the heart of the sentence-annotation refactor
 * (docs/sentence-annotation-refactor.md). Every reading-bearing surface
 * (in-app furigana, live overlay annotations, Anki sentence fields, words
 * panels, sentence TTS) is a projection of ONE annotation; no consumer
 * re-derives readings or re-joins analysis to text by string matching.
 *
 * Annotators come in three tiers:
 *  - FULL (JA, ZH): tiled spans with dictionary-resolved display readings
 *    and per-span ruby parts.
 *  - LEXICAL (KO, TH, Latin pipeline): spans carry [AnnotatedSpan.word] /
 *    [AnnotatedSpan.lookupForm] for the words feature; readings/parts stay
 *    empty. Offsets are real — located by the default annotate's
 *    forward-cursor walk (the drag lens hit-tests lexical spans by offset)
 *    — but spans don't tile: gaps at whitespace/punctuation, and a surface
 *    the walk can't locate stays offsetless. The tiling invariant applies
 *    only to the full tier.
 *  - PLAIN (no tokenizer support): one bare span.
 */

/**
 * Reference to a resolved dictionary object across BOTH stores. The pack and
 * imported Yomitan term dictionaries are peers: Yomitan can synthesize
 * entries on pack misses (YomitanEnrichment), so a pack row id alone cannot
 * key resolution or hydration.
 */
sealed interface EntryRef {
    data class Pack(val entryId: Long) : EntryRef
    data class Imported(val term: String, val reading: String?) : EntryRef
}

/** How much work [SourceLanguageEngine.annotate] performs. */
enum class AnnotationDepth {
    /**
     * Tokenizer readings only — no dictionary resolution, no re-glob. Spans
     * are per token; display output is byte-equivalent to the legacy
     * per-token furigana path. No surface requests this depth now: the live
     * overlay annotates at [FULL], as the result sheet does. It remains
     * behind the legacy hint API ([SourceLanguageEngine.annotateForHintText])
     * and as the baseline of the on-device latency benchmark.
     */
    TOKENS,

    /**
     * Re-glob without per-word resolution: spans carry lookup forms and
     * hints but no entry refs or display-reading overrides. Cost parity
     * with the legacy tokenize() — which is now a projection of this depth.
     */
    WORDS,

    /**
     * Dictionary-resolved: re-glob, two-store entry resolution with the
     * tokenizer reading as the narrowing hint, occurrence-validated display
     * readings, and the word-span override policy.
     */
    FULL,
}

/**
 * One ruby segment of a span: [text] with its [reading] floated above, or a
 * write-through segment when [reading] is null (okurigana, kana, punctuation
 * — anything ruby-less). JA parts come from kana-anchored splitFurigana; ZH
 * parts are per-character pinyin.
 */
data class ReadingPart(val text: String, val reading: String?)

/**
 * One span of analyzed text. In a FULL-tier annotation the spans tile the
 * text exactly: `spans[i].end == spans[i+1].start`, first start 0, last end
 * `text.length`. Lexical-tier spans may be offsetless (`start == end == -1`).
 */
data class AnnotatedSpan(
    val start: Int,
    val end: Int,
    /** Text as it appears in the input, including any folded conjugation
     *  glue (使わない for lookup form 使う). */
    val surface: String,
    /** Lemma / lookup form — populated for every CONTENT span regardless of
     *  dictionary resolution. Distinct from [word]: interactive paths
     *  (drag, tap-to-lookup) retry no-hit content words at lookup time with
     *  deinflection and fallback forms, so the lemma must survive a miss. */
    val lookupForm: String? = null,
    /** Dictionary form when a lookup RESOLVED (the words-projection key),
     *  else null. */
    val word: String? = null,
    val entryRef: EntryRef? = null,
    /** The narrowing hint this span's resolution used (and hydration must
     *  reuse, or the words row could land on a DIFFERENT entry than the
     *  annotation — the exact seam this model exists to kill). JA: the
     *  re-glob lookup hint; ZH: the heteronym correction, when any. */
    val lookupHint: String? = null,
    /**
     * The display reading for this span — what furigana shows and what JA
     * sentence TTS speaks. Kana for JA (occurrence-validated dictionary
     * reading where the override policy applied, tokenizer reading
     * otherwise); the word-level romanization for ZH. Null when the span
     * has no reading (punctuation, Latin, OOV).
     */
    val reading: String? = null,
    /** Ruby segmentation renderers draw verbatim. Empty on spans with
     *  nothing to annotate and on lexical-tier spans. */
    val furigana: List<ReadingPart> = emptyList(),
    /** Concatenated member-token readings (kana), kept for diagnostics and
     *  as the policy/TTS fallback. Null when any member lacks a reading. */
    val tokenReading: String? = null,
    val inflections: List<InflectionTag> = emptyList(),
    /** Pitch-accent downsteps, only on whole-word uninflected spans (the
     *  same eligibility rule the legacy hint path used). */
    val pitch: List<Int> = emptyList(),
)

data class SentenceAnnotation(
    /** The EXACT string analyzed — with [lang] and [importGeneration], the
     *  cache key. */
    val text: String,
    val lang: SourceLangId,
    /** Yomitan import generation at annotation time. Imported dictionaries
     *  change mid-session without engine eviction, so a cached annotation is
     *  valid only while the generation matches. 0 until the phase-4 cache
     *  wires the counter. */
    val importGeneration: Int,
    val spans: List<AnnotatedSpan>,
) {
    companion object {
        /** PLAIN-tier annotation: one bare span covering [text]. */
        fun plain(text: String, lang: SourceLangId): SentenceAnnotation =
            SentenceAnnotation(
                text = text, lang = lang, importGeneration = 0,
                spans = if (text.isEmpty()) emptyList() else listOf(
                    AnnotatedSpan(start = 0, end = text.length, surface = text)
                ),
            )
    }
}

/**
 * The annotation with the FRONTIER span's ruby withheld — the span touching
 * the text's end: the one word still being typed during a typewriter reveal.
 * Its reading may legitimately revise as glyphs arrive (大人 alone reads
 * おとな; 気 lands and the span becomes 大人気/だいにんき), so eager live
 * furigana renders every COMPLETED word's reading immediately and holds only
 * this one — early readings with zero visible revisions. No-op when the
 * final span carries no ruby (punctuation/kana end: the words before it are
 * boundary-confirmed and correctly show). Render-time only — cached
 * annotations stay whole.
 */
fun SentenceAnnotation.withFrontierHeld(): SentenceAnnotation {
    val last = spans.lastOrNull { it.start >= 0 } ?: return this
    if (last.end != text.length) return this
    if (last.furigana.none { it.reading != null }) return this
    return copy(spans = spans.map { s ->
        if (s === last) s.copy(furigana = listOf(ReadingPart(s.surface, null)))
        else s
    })
}

/**
 * Hint-text projection: one [HintTextAnnotation] per ruby part, offsets
 * computed by walking each span's parts from its start. Pitch rides only on
 * whole-span single parts (the annotator sets [AnnotatedSpan.pitch] under
 * the same eligibility rule the legacy hint path used). Offsetless
 * (lexical-tier) spans project nothing — there is no position to annotate.
 */
fun SentenceAnnotation.hintAnnotations(): List<HintTextAnnotation> {
    val out = mutableListOf<HintTextAnnotation>()
    for (s in spans) {
        if (s.start < 0) continue
        var at = s.start
        val wholeSpan = s.furigana.size == 1 && s.furigana[0].text == s.surface
        for (p in s.furigana) {
            if (p.reading != null && p.text.isNotEmpty()) {
                out.add(HintTextAnnotation(
                    baseStart = at, baseEnd = at + p.text.length, hintText = p.reading,
                    pitchDownstep = if (wholeSpan) s.pitch.firstOrNull() else null,
                ))
            }
            at += p.text.length
        }
    }
    return out
}

// ── Furigana alignment ────────────────────────────────────────────────────

private fun isFuriganaKanji(c: Char): Boolean =
    c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF || c.code in 0xF900..0xFAFF

private fun kanaFolded(c: Char): Char =
    if (c in '\u30A1'..'\u30F6') (c.code - 0x60).toChar() else c

/**
 * Kana-anchored ruby segmentation of [surface] read [reading], with the same
 * shape [com.huabi.lens.dictionary.Deinflector.splitFurigana] produces (kanji
 * runs carry ruby, kana/symbols write through) but WITHOUT that splitter's
 * lossy match: the whole reading must be accounted for. 可愛い/かわいい is
 * 可愛[かわい] + い, not 可愛[かわ] + い (which dropped a mora); お父さん is
 * お + 父[とう] + さ + ん. When no complete alignment exists (digits or
 * iteration marks inside the reading, a reading of the wrong length), the
 * whole span becomes one ruby part: coarser, but the reading stays exact.
 * Kana-only surfaces never carry ruby; an empty reading yields a plain part.
 *
 * Pure and dependency-free so both the annotation repair pass and tests can
 * use it without a dictionary or tokenizer.
 */
fun furiganaPartsFor(surface: String, reading: String): List<ReadingPart> {
    if (surface.isEmpty()) return emptyList()
    if (reading.isEmpty() || surface.none(::isFuriganaKanji)) {
        return listOf(ReadingPart(surface, null))
    }
    if (surface.all(::isFuriganaKanji)) {
        return listOf(ReadingPart(surface, reading))
    }
    val n = surface.length
    val m = reading.length
    // Pathological spans fall back to one part instead of a large DP table.
    if (n.toLong() * m.toLong() > 262_144L) return listOf(ReadingPart(surface, reading))
    val memo = ByteArray((n + 1) * (m + 1)) // 0 unknown, 1 true, 2 false

    fun can(si: Int, ri: Int): Boolean {
        val key = si * (m + 1) + ri
        val cached = memo[key].toInt()
        if (cached != 0) return cached == 1
        val ok = when {
            si == n -> ri == m
            ri >= m -> false
            isFuriganaKanji(surface[si]) -> {
                var runEnd = si
                while (runEnd < n && isFuriganaKanji(surface[runEnd])) runEnd++
                var found = false
                var k = 1
                while (k <= m - ri) {
                    if (can(runEnd, ri + k)) { found = true; break }
                    k++
                }
                found
            }
            else -> kanaFolded(surface[si]) == kanaFolded(reading[ri]) && can(si + 1, ri + 1)
        }
        memo[key] = if (ok) 1.toByte() else 2.toByte()
        return ok
    }

    if (!can(0, 0)) return listOf(ReadingPart(surface, reading))
    val parts = ArrayList<ReadingPart>()
    var si = 0
    var ri = 0
    while (si < n) {
        if (isFuriganaKanji(surface[si])) {
            var runEnd = si
            while (runEnd < n && isFuriganaKanji(surface[runEnd])) runEnd++
            var chosen = -1
            var k = 1
            while (k <= m - ri) {
                if (can(runEnd, ri + k)) { chosen = k; break }
                k++
            }
            if (chosen < 0) return listOf(ReadingPart(surface, reading))
            parts += ReadingPart(surface.substring(si, runEnd), reading.substring(ri, ri + chosen))
            si = runEnd
            ri += chosen
        } else {
            parts += ReadingPart(surface[si].toString(), null)
            si++
            ri++
        }
    }
    return if (ri == m) parts else listOf(ReadingPart(surface, reading))
}

/**
 * Repairs lossy or misaligned ruby on a finished annotation: for every span
 * whose [AnnotatedSpan.furigana] does not tile its surface or whose readings
 * do not reconstruct [AnnotatedSpan.reading], the parts are re-split with
 * [furiganaPartsFor]. Consistent spans are returned as the same instances;
 * the annotation itself is returned unchanged (same reference) when nothing
 * needed repair, so caches and structural-equality checks are unaffected.
 * The span's reading, lookup form, word and inflection tags are untouched.
 */
fun SentenceAnnotation.repairFurigana(): SentenceAnnotation {
    var changed = false
    val fixed = ArrayList<AnnotatedSpan>(spans.size)
    for (span in spans) {
        val reading = span.reading
        if (span.start < 0 || span.surface.isEmpty() || reading.isNullOrEmpty() ||
            span.surface.none(::isFuriganaKanji) ||
            isFuriganaConsistent(span.surface, reading, span.furigana)
        ) {
            fixed += span
            continue
        }
        val parts = furiganaPartsFor(span.surface, reading)
        if (parts == span.furigana) {
            fixed += span
        } else {
            fixed += span.copy(furigana = parts)
            changed = true
        }
    }
    return if (changed) copy(spans = fixed) else this
}

private fun isFuriganaConsistent(surface: String, reading: String, parts: List<ReadingPart>): Boolean {
    if (parts.joinToString("") { it.text } != surface) return false
    for (p in parts) {
        if (p.reading == null) continue
        // Ruby parts are kanji runs only; a part that mixes kana or symbols
        // (り出, お) is a mis-split even when the concatenation happens to
        // rebuild the reading.
        if (p.text.isEmpty() || !p.text.all(::isFuriganaKanji)) return false
    }
    val rebuilt = parts.joinToString("") { it.reading ?: it.text }
    if (rebuilt.length != reading.length) return false
    for (i in rebuilt.indices) {
        if (kanaFolded(rebuilt[i]) != kanaFolded(reading[i])) return false
    }
    return true
}

// ── Sentence splitting ────────────────────────────────────────────────────

/** One sentence of a longer text: [text] is `source.substring(start, end)`. */
data class SentenceSlice(val text: String, val start: Int, val end: Int)

/**
 * Japanese sentence boundary finder that keeps quotes and brackets balanced.
 *
 * Breaks after sentence terminators (。．！？!?｡), runs of them (！？), and
 * hard line breaks. ASCII `.` is never a terminator, so decimals (3.14),
 * version numbers (1.2) and abbreviations survive. A terminator inside an
 * open 「」『』（）【】 bracket pair does not end the sentence unless the
 * bracket closes right after it: 「本当？そうなの？」 stays one slice (no
 * unbalanced-quote fragments for TTS or translation), as does a quoted
 * title or clause at the start of a sentence followed by the rest of the
 * predicate (『吾輩は猫である。』を読んだ。). A quoted utterance that is the
 * whole sentence (「行く。」) still ends after its closing quote, and a
 * following 「 starts a new slice. Ellipses (……, …) are never boundaries by
 * themselves. Returned slices are trimmed of surrounding whitespace, are
 * non-empty, are in source order and carry offsets into [text]; text between
 * slices is whitespace only.
 */
object JapaneseSentenceSplitter {

    private val TERMINATORS = "。．！？!?｡"

    /** Verbs that turn a following clause into a speech attribution, so a
     *  closing quote belongs with it (「真的吗？」他问。 / 「行く。」と言った。). */
    private val ATTRIBUTION_MARKERS = listOf(
        "说", "說", "问", "問", "道", "答", "告诉", "告訴", "回答", "喊", "叫",
        "表示", "强调", "強調", "解释", "解釋", "写", "寫", "言", "聞", "聞い",
    )

    private val BRACKETS: Map<Char, Char> = mapOf(
        '「' to '」', '『' to '』', '（' to '）', '(' to ')', '【' to '】', '〔' to '〕',
        '〈' to '〉', '《' to '》', '［' to '］', '[' to ']', '｛' to '｝', '{' to '}',
        '\u201C' to '\u201D', '\u2018' to '\u2019',
    )

    private class Frame(val opener: Char, val closer: Char, val openedAtStart: Boolean)

    fun split(text: String): List<SentenceSlice> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<SentenceSlice>()
        val n = text.length
        val stack = ArrayList<Frame>()

        fun emit(segmentStart: Int, segmentEnd: Int) {
            var s = segmentStart
            var e = minOf(segmentEnd, n)
            while (s < e && text[s].isWhitespace()) s++
            while (e > s && text[e - 1].isWhitespace()) e--
            if (e > s) out.add(SentenceSlice(text.substring(s, e), s, e))
        }

        var i = 0
        var segmentStart = 0
        var sawNonWhitespace = false

        while (i < n) {
            val c = text[i]
            if (c == '\n' || c == '\r') {
                emit(segmentStart, i)
                if (c == '\r' && i + 1 < n && text[i + 1] == '\n') i++
                i++
                segmentStart = i
                stack.clear()
                sawNonWhitespace = false
                continue
            }
            val openerCloser = BRACKETS[c]
            if (openerCloser != null) {
                stack.add(Frame(c, openerCloser, !sawNonWhitespace))
                sawNonWhitespace = true
                i++
                continue
            }
            if (stack.isNotEmpty() && c == stack.last().closer) {
                stack.removeAt(stack.size - 1)
                sawNonWhitespace = true
                i++
                continue
            }
            if (TERMINATORS.indexOf(c) < 0) {
                if (!c.isWhitespace()) sawNonWhitespace = true
                i++
                continue
            }

            // Terminator: scan the run of terminators/closers that follows.
            val closers = ArrayList<Char>(stack.size)
            for (f in stack) closers.add(f.closer)
            var j = i + 1
            var outerTerminator = stack.isEmpty()
            var hitNewline = false
            while (j < n) {
                val d = text[j]
                if (d == '\n' || d == '\r') { hitNewline = true; break }
                if (TERMINATORS.indexOf(d) >= 0) {
                    if (closers.isEmpty()) outerTerminator = true
                    j++
                    continue
                }
                if (closers.isNotEmpty() && d == closers.last()) {
                    closers.removeAt(closers.size - 1)
                    j++
                    continue
                }
                break
            }

            var end = -1
            if (stack.isEmpty()) {
                end = j
            } else if (closers.isEmpty()) {
                // The last open quote/bracket just closed. Decide whether the
                // sentence ends here or the quote is part of a longer sentence:
                //  - a following binder (『…』を読んだ / 「…」と言った) keeps it;
                //  - a following speech attribution (「真的吗？」他问。 /
                //    「你好！」他说。) keeps it;
                //  - Chinese curly quotes inside a sentence keep the clause
                //    together (他说：“你好！”然后走了。);
                //  - otherwise the sentence ends at the closing quote
                //    (「行く。」次。 / 他說：「你好。」然後走了。).
                val firstFrame = stack.first()
                val curly = firstFrame.opener == '\u201C' || firstFrame.opener == '\u2018'
                if (outerTerminator || hitNewline) {
                    end = j
                } else {
                    var k = j
                    while (k < n && text[k].isWhitespace() && text[k] != '\n' && text[k] != '\r') k++
                    val next = if (k < n) text[k] else null
                    val binder = next != null && next in "をはがにでもへのやとよりからまでって"
                    val nextIsBoundary = next == null || next == '\n' || next == '\r' ||
                        TERMINATORS.indexOf(next) >= 0 || BRACKETS.containsKey(next)
                    var clauseEnd = k
                    while (clauseEnd < n && text[clauseEnd] != '\n' && text[clauseEnd] != '\r' &&
                        TERMINATORS.indexOf(text[clauseEnd]) < 0
                    ) clauseEnd++
                    val after = text.substring(k, clauseEnd)
                    val attribution = ATTRIBUTION_MARKERS.any { after.contains(it) }
                    val keepCurlyMid = curly && !firstFrame.openedAtStart
                    if (!keepCurlyMid && (nextIsBoundary || (!binder && !attribution))) {
                        end = j
                    }
                }
            }

            if (end >= 0) {
                emit(segmentStart, end)
                i = end
                segmentStart = i
                stack.clear()
                sawNonWhitespace = false
            } else {
                // Terminators stay inside the sentence; apply any closers the
                // scan consumed to the real stack and continue after them.
                val popped = stack.size - closers.size
                if (popped > 0) repeat(popped) { stack.removeAt(stack.size - 1) }
                i = j
                sawNonWhitespace = true
            }
        }
        emit(segmentStart, n)
        return out
    }
}
