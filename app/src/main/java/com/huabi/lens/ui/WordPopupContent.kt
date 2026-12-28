package com.huabi.lens.ui

import android.content.Context
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.grammar.GrammarDatabase
import com.huabi.lens.grammar.GrammarPoint
import com.huabi.lens.language.OfflineFallbackTranslators
import com.huabi.lens.language.SentenceBoundaries
import com.huabi.lens.language.SourceLangId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Clean grammar / form explanation for the overlay word popup and the full
 * word entry. The parser can return a pile of speculative bases for a
 * mis-segmented or misread token (a split like 大きいせ claiming imperative,
 * causative, godan, noun and ichidan at once). This turns that into either
 * the word's word class plus credible inflected forms, or one plain warning
 * that the text is not a standard form of the dictionary word.
 *
 * The plausibility rules mirror the reader lookup mapper so both word cards
 * give the same answer without one surface depending on the other's file.
 */
internal enum class PopupWordKind { I_ADJECTIVE, NA_ADJECTIVE, NOUN, VERB, OTHER }

internal object WordPopupLogic {

    private val I_ADJ_ENDINGS = listOf(
        "", "く", "くて", "くない", "くなかった", "くありません", "くありませんでした", "かった",
        "かったです", "かったり", "ければ", "かろう", "さ", "さすぎる", "すぎる", "そう", "そうだ",
        "そうな", "そうに", "そうで", "くなり", "くなる", "くする", "くなって",
    )

    private val NOUN_SUFFIXES = setOf(
        "", "だ", "です", "だった", "でした", "だったら", "なら", "ならば", "な", "に", "で",
        "でも", "しか", "ばかり", "くらい", "ぐらい", "など", "まで", "から", "より", "と", "って",
        "っぽい", "らしい", "そう", "そうだ", "そうな", "すぎる", "じゃ", "じゃない", "ではない",
    )

    fun classifyPos(label: String): PopupWordKind? {
        val p = label.lowercase()
        return when {
            p == "adj-i" || p == "adj-ix" || p.contains("i-adjective") || p.contains("adjective (keiyoushi)") ||
                p.contains("形容詞") || p.contains("形-い") || p.contains("形.i") ||
                (p.contains("adjective") && !p.contains("na-adjective") &&
                    !p.contains("adjectival noun") && !p.contains("形状詞") && !p.contains("形-な")) ->
                PopupWordKind.I_ADJECTIVE
            p == "adj-na" || p.contains("na-adjective") || p.contains("adjectival noun") || p.contains("形状詞") ||
                p.contains("形-な") || p.contains("形.na") -> PopupWordKind.NA_ADJECTIVE
            p.contains("verb") || p.contains("動詞") || p.contains("godan") || p.contains("ichidan") ||
                p.contains("v5") || p.contains("v1") || p.contains("vs-") || p.contains("vk") ||
                p == "vs" || p == "vk" || p == "vz" || p == "vi" || p == "vt" ||
                p.startsWith("v-") || p == "aux-v" || p.contains("する") || p.contains("来る") -> PopupWordKind.VERB
            p == "n" || p.startsWith("n-") || p == "pn" || p == "ctr" ||
                p.contains("noun") || p.contains("名詞") || p.contains("pronoun") || p.contains("代名詞") ||
                p.contains("counter") || p.contains("助数詞") -> PopupWordKind.NOUN
            p == "adv" || p == "prt" || p == "exp" || p == "conj" || p == "int" || p == "pref" ||
                p == "suf" || p == "cop" || p == "aux" ||
                p.contains("adverb") || p.contains("副詞") || p.contains("particle") || p.contains("助詞") ||
                p.contains("expression") || p.contains("conjunction") || p.contains("接続詞") ||
                p.contains("interjection") || p.contains("感動詞") || p.contains("prefix") ||
                p.contains("suffix") || p.contains("接頭") || p.contains("接尾") -> PopupWordKind.OTHER
            else -> null
        }
    }

    private fun plausibleIAdjective(surface: String, base: String): Boolean {
        if (surface == base) return true
        if (base == "いい" || base == "よい") {
            val forms = listOf("いい", "よい", "よく", "よかっ", "よけれ", "よさ", "よそう", "い")
            return forms.any { surface.startsWith(it) } || surface.startsWith("よ")
        }
        if (base.length < 2 || !base.endsWith("い")) return false
        val stem = base.dropLast(1)
        if (!surface.startsWith(stem)) return false
        val suffix = surface.removePrefix(stem)
        return I_ADJ_ENDINGS.any { suffix == it } ||
            suffix.startsWith("く") || suffix.startsWith("かっ") || suffix.startsWith("けれ")
    }

    private fun plausibleVerb(surface: String, base: String, inflectedFormsPresent: Boolean): Boolean {
        if (surface == base) return true
        if (inflectedFormsPresent) return true
        if (base == "する") {
            return surface.any { it in "しさすせそ" } || surface.startsWith("でき")
        }
        if (base == "来る" || base == "くる") {
            return surface.startsWith("来") || surface.startsWith("き") || surface.startsWith("こ") ||
                surface.startsWith("く") || surface.startsWith("け")
        }
        if (base == "行く") return surface.startsWith("行") || surface.startsWith("い")
        if (base.isEmpty()) return false
        val stem = base.dropLast(1)
        if (!surface.startsWith(stem)) return false
        return surface.removePrefix(stem).isNotEmpty()
    }

    private fun plausibleNounOrNaAdjective(surface: String, base: String): Boolean {
        if (surface == base) return true
        if (!surface.startsWith(base)) return false
        val suffix = surface.removePrefix(base)
        if (suffix.isEmpty() || suffix in NOUN_SUFFIXES) return true
        return suffix.startsWith("で") || suffix.startsWith("じゃ") || suffix.startsWith("だっ") ||
            suffix.startsWith("でし") || suffix.startsWith("な") || suffix.startsWith("に")
    }

    /** Whether [surface] can credibly be a form of [base] for the entry's
     *  word classes. Pure so the popup logic is unit-testable. */
    fun isPlausibleForm(
        surface: String,
        base: String,
        kinds: Set<PopupWordKind>,
        inflectedFormsPresent: Boolean,
    ): Boolean {
        if (surface.isEmpty() || base.isEmpty()) return true
        if (surface == base) return true
        if (kinds.isEmpty()) return false
        var checked = false
        if (PopupWordKind.I_ADJECTIVE in kinds) {
            checked = true
            if (plausibleIAdjective(surface, base)) return true
        }
        if (PopupWordKind.VERB in kinds) {
            checked = true
            if (plausibleVerb(surface, base, inflectedFormsPresent)) return true
        }
        if (PopupWordKind.NA_ADJECTIVE in kinds || PopupWordKind.NOUN in kinds) {
            checked = true
            if (plausibleNounOrNaAdjective(surface, base)) return true
        }
        if (PopupWordKind.OTHER in kinds && kinds.size == 1) return false
        return !checked
    }

    /** Keeps only parser candidates that do not contradict the dictionary
     *  entry's word class and match its base form. */
    fun filterJitenCandidates(
        raw: List<String>,
        base: String,
        kinds: Set<PopupWordKind>,
    ): List<String> {
        val out = ArrayList<String>()
        for (line in raw) {
            val note = line.substringAfter("·", line).trim()
            val candidateBase = line.substringAfter("→", "").substringBefore("·").trim()
            if (candidateBase.isNotEmpty() && base.isNotEmpty() && candidateBase != base) continue
            val lower = note.lowercase()
            val looksVerb = listOf(
                "imperative", "causative", "godan", "ichidan", "potential", "passive",
                "volitional", "masu", "polite", "te-form", "verb", "slang", "negative verb",
            ).any { lower.contains(it) }
            val looksNoun = lower == "noun" || (lower.contains("noun") && !lower.contains("adjectival noun"))
            val looksIAdj = lower.contains("i-adjective") || lower.contains("adjective (keiyoushi)") ||
                lower.contains("形容詞")
            val looksNaAdj = lower.contains("na-adjective") || lower.contains("adjectival noun")
            val contradictory =
                (looksVerb && PopupWordKind.VERB !in kinds) ||
                    (looksNoun && PopupWordKind.NOUN !in kinds && PopupWordKind.NA_ADJECTIVE !in kinds) ||
                    (looksIAdj && PopupWordKind.I_ADJECTIVE !in kinds) ||
                    (looksNaAdj && PopupWordKind.NA_ADJECTIVE !in kinds)
            if (contradictory) continue
            if (note.isNotEmpty() && note != "godan verb" && note != "ichidan verb" && note != "noun") {
                val clean = line.trim()
                if (clean.isNotEmpty() && clean !in out) out.add(clean)
            }
            if (out.size >= 4) break
        }
        return out
    }

    /** True when [text] holds more than one sentence (a sentence boundary
     *  with content after it, or a line break between clauses). Uses the
     *  shared [SentenceBoundaries] scanner so unspaced Thai periods and
     *  marks, CJK full stops and Latin periods all count alike. */
    fun isMultiSentence(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val endings = SentenceBoundaries.ends(trimmed, breakOnNewline = false)
        if (endings.size > 1) return true
        if (endings.size == 1) {
            val idx = endings[0]
            if (idx < trimmed.length && trimmed.substring(idx).any { it.isLetterOrDigit() }) return true
        }
        return trimmed.contains('\n') && trimmed.lines().count { it.isNotBlank() } > 1
    }

    /** The label for grammar points found over [text]: selection when it
     *  spans more than one sentence, sentence otherwise. */
    fun grammarLabelRes(text: String?): Int =
        if (text != null && isMultiSentence(text)) R.string.word_popup_grammar_selection
        else R.string.word_popup_grammar_sentence

    /** Splits [text] into clauses/sentences for a fallback grammar match.
     *  Shares [SentenceBoundaries] with the reader so CJK punctuation, Latin
     *  periods and Thai sentences written without spaces split the same way;
     *  line breaks always start a new clause. */
    fun splitSentences(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        return SentenceBoundaries.ranges(text, breakOnNewline = true)
            .map { text.substring(it.first, it.last + 1).trim() }
            .filter { it.isNotEmpty() }
    }

    /**
     * A compact composition model of [text]: clauses and phrases separated at
     * sentence punctuation, then commas/頓点 when a single clause still has
     * several parts. For Latin-script text, words when there is no punctuation.
     * Each piece is a chip the sentence tab draws as piece -> piece -> piece.
     */
    fun compositionSegments(text: String): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        val clauses = splitSentences(clean)
            .map { it.trimEnd('。', '！', '？', '!', '?', '.') }
            .filter { it.isNotEmpty() }
        val parts = if (clauses.size > 1) clauses else {
            val single = clauses.singleOrNull() ?: clean.trimEnd('。', '！', '？', '!', '?', '.')
            val commas = single.split(Regex("[、,，;；:：]+")).map { it.trim() }.filter { it.isNotEmpty() }
            if (commas.size > 1) commas else single.split(Regex("\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
        }
        return parts.map { it.trim() }.filter { it.isNotEmpty() }.take(10)
    }

    /** One composition piece with its exact range in the displayed text. */
    data class TextPiece(val text: String, val start: Int, val end: Int)

    /** [compositionSegments] with the exact source range of every piece,
     *  found in order in [text] (used to highlight the precise span). */
    fun compositionPieces(text: String): List<TextPiece> {
        val segments = compositionSegments(text)
        val out = ArrayList<TextPiece>(segments.size)
        var cursor = 0
        for (seg in segments) {
            if (seg.isEmpty()) continue
            var at = text.indexOf(seg, cursor)
            if (at < 0) at = text.indexOf(seg)
            if (at < 0) continue
            out += TextPiece(seg, at, at + seg.length)
            cursor = at + seg.length
        }
        return out
    }

    /** The single exact match range of [needle] in [text], or null when it
     *  is absent or ambiguous (more than one identical substring): never
     *  highlights every repeated occurrence by guesswork. */
    fun singleRange(text: String, needle: String?): IntRange? {
        if (needle.isNullOrEmpty()) return null
        val first = text.indexOf(needle)
        if (first < 0) return null
        val second = text.indexOf(needle, first + needle.length)
        if (second >= 0) return null
        return first until (first + needle.length)
    }

    /** The text before/after [token] inside [text] (clamped to [maxChars]),
     *  for an OCR-numeric merge with a neighbouring counter or 第 prefix. */
    fun contextAround(text: String?, token: String, maxChars: Int = 64): Pair<String, String> {
        val src = text.orEmpty()
        val tok = token.trim()
        if (src.isEmpty() || tok.isEmpty()) return "" to ""
        var at = src.indexOf(tok)
        if (at < 0) return "" to ""
        val before = src.substring(0, at).takeLast(maxChars)
        val after = src.substring(at + tok.length).take(maxChars)
        return before to after
    }

    /** The matchable literal part of a grammar point's pattern, e.g.
     *  "〜ている" -> "ている", "〜なければならない" -> "なければならない". */
    fun grammarPatternKey(pattern: String): String {
        var p = pattern.replace("〜", "").replace("～", "").trim()
        p = p.replace(Regex("[（(][^）)]*[）)]"), "").trim()
        for (sep in listOf("／", "/", "・", " or ")) {
            if (sep in p) p = p.substringBefore(sep).trim()
        }
        return p
    }

    /** The exact text a grammar point highlights in its sentence: the
     *  matcher's anchor for Chinese points, else the literal pattern key. */
    fun grammarAnchor(point: GrammarPoint): String =
        point.anchor.ifBlank { grammarPatternKey(point.pattern) }

    /** Sentence grammar points ordered left-to-right by where their anchor
     *  appears in [text]; points whose anchor cannot be located keep their
     *  ranking after them. */
    fun orderGrammarPoints(text: String, points: List<GrammarPoint>): List<GrammarPoint> =
        points.sortedBy { point ->
            val key = grammarAnchor(point)
            val at = if (key.isNotEmpty()) text.indexOf(key) else -1
            if (at >= 0) at else Int.MAX_VALUE
        }
}

/** Sentence translation state carried by a popup row's data. */
internal enum class SentenceTranslationStatus { NONE, LOADING, DONE, UNAVAILABLE }

internal object WordPopupContent {

    private const val MAX_GRAMMAR = 8

    /** The sentence translation status of [data], from its fields. */
    fun sentenceStatus(data: WordDefinitionData): SentenceTranslationStatus = when {
        !data.sentenceTranslation.isNullOrBlank() -> SentenceTranslationStatus.DONE
        data.sentenceTranslationLoading -> SentenceTranslationStatus.LOADING
        data.sentenceTranslationUnavailable -> SentenceTranslationStatus.UNAVAILABLE
        else -> SentenceTranslationStatus.NONE
    }

    /** Clean grammar / form explanation lines for a word row: word class,
     *  credible inflected forms or one plain "not a standard form" warning.
     *  Never the raw parser candidate dump. */
    fun grammarLines(ctx: Context, data: WordDefinitionData): List<String> {
        val out = ArrayList<String>()
        val base = data.lookupForm.ifBlank { data.word }.trim()
        val surface = data.inflectedForms.firstOrNull { it.surface.trim() != base }?.surface?.trim()
            ?: data.inflectedForms.firstOrNull()?.surface?.trim().orEmpty()
        val posLabels = data.senses.filterNot { it.imported }.flatMap { it.pos }
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val kinds = posLabels.mapNotNull(WordPopupLogic::classifyPos).toSet()
        if (posLabels.isNotEmpty()) {
            out += ctx.getString(R.string.word_popup_word_class, ctx.localizePos(posLabels))
        }
        val inflected = surface.isNotEmpty() && base.isNotEmpty() && surface != base
        if (inflected) {
            val plausible = WordPopupLogic.isPlausibleForm(
                surface, base, kinds, data.inflectedForms.isNotEmpty(),
            )
            if (plausible) {
                val forms = data.inflectedForms.take(3).map { InflectionChain.format(ctx, it) }
                    .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                if (forms.isNotEmpty()) {
                    out += forms
                } else {
                    out += ctx.getString(R.string.word_popup_possible_forms, base)
                }
            } else {
                out += ctx.getString(R.string.word_popup_not_standard_form, surface, base)
            }
        }
        return out.distinct().take(6)
    }

    /** Grammar points found across [text] (selection or sentence). Tries
     *  the whole text first, then sentence-clause fallback, deduplicated.
     *  [sourceLangId] picks the grammar library (Japanese or Chinese); by
     *  default the current source language is used. */
    fun grammarPointsFor(
        ctx: Context,
        text: String?,
        max: Int = MAX_GRAMMAR,
        sourceLangId: SourceLangId? = null,
    ): List<GrammarPoint> {
        val clean = text?.trim().orEmpty()
        if (clean.isEmpty()) return emptyList()
        val app = ctx.applicationContext
        val language = sourceLangId ?: Prefs(ctx).sourceLangId
        val found = LinkedHashMap<String, GrammarPoint>()
        fun take(points: List<GrammarPoint>) {
            for (p in points) {
                if (found.size >= max) return
                val key = p.id.ifEmpty { p.pattern + "\u0000" + p.meaning }
                if (key !in found) found[key] = p
            }
        }
        take(runCatchingMatch(app, clean, max, language))
        if (found.size < max && WordPopupLogic.isMultiSentence(clean)) {
            for (sentence in WordPopupLogic.splitSentences(clean)) {
                if (sentence == clean) continue
                take(runCatchingMatch(app, sentence, max, language))
                if (found.size >= max) break
            }
        }
        return WordPopupLogic.orderGrammarPoints(clean, found.values.toList())
    }

    private fun runCatchingMatch(
        app: Context,
        text: String,
        max: Int,
        language: SourceLangId,
    ): List<GrammarPoint> = try {
        GrammarDatabase.matchForLanguage(app, text, max, language)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        emptyList()
    }

    fun grammarLine(point: GrammarPoint): String = "${point.pattern} (${point.level}) \u00b7 ${point.meaning}"

    // ── Sentence translation (on-device fallback chain) ─────────────────

    private val translationCache = object : LinkedHashMap<String, String>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > 24
    }

    @Synchronized
    private fun cached(key: String): String? = translationCache[key]

    @Synchronized
    private fun cache(key: String, value: String) {
        translationCache[key] = value
    }

    @Synchronized
    internal fun clearTranslationCacheForTest() {
        translationCache.clear()
    }

    /**
     * Translates [sentence] with the app's on-device fallback chain (the
     * same offline tier the reader sentence hook uses). Returns null when
     * no translator serves the pair or the result is empty: the card then
     * shows the unavailable state with a retry.
     */
    suspend fun translateSentence(
        ctx: Context,
        sentence: String,
        screenText: String? = null,
        sourceLangId: SourceLangId? = null,
    ): String? {
        val text = sentence.trim()
        if (text.isEmpty()) return null
        val prefs = Prefs(ctx.applicationContext)
        val target = prefs.targetLang.ifBlank { "en" }
        val source = sourceLangId ?: prefs.sourceLangId
        val sourceCode = com.huabi.lens.language.SourceLanguageProfiles[source].translationCode
        if (sourceCode.equals(target, ignoreCase = true)) {
            // Same-language Chinese pairs honor the target script choice; all
            // other same-language pairs have nothing to translate.
            if (sourceCode == "zh") {
                return com.huabi.lens.news.localizeNewsTranslation(
                    text, target, prefs.targetChineseVariant,
                    inputIsTraditional = source == SourceLangId.ZH_HANT,
                )
            }
            return null
        }
        val variant = if (target == "zh") prefs.targetChineseVariant.code else ""
        val key = "${source.code}|$target|$variant|$text"
        cached(key)?.let { return it }
        // Route through the app's shared sentence translation chain first
        // (the same offline tiers + configured online service the capture,
        // selection and Sentence pages use), falling back to the offline
        // pair chain only when no service instance is available.
        val shared = try {
            com.huabi.lens.CaptureService.instance
        } catch (_: Throwable) {
            null
        }
        if (shared != null) {
            val outcome = try {
                withContext(Dispatchers.IO) {
                    shared.sentenceTranslationBackend().translate(text, source, target, screenText)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            val outText = outcome?.text?.trim().orEmpty()
            if (outText.isNotEmpty() && outText != "\u2014") {
                cache(key, outText)
                return outText
            }
        }
        return try {
            withContext(Dispatchers.IO) {
                val translator = OfflineFallbackTranslators.forPair(sourceCode, target) ?: return@withContext null
                val translated = translator.translate(text).trim()
                if (translated.isEmpty()) {
                    null
                } else {
                    val localized = if (target == "zh") {
                        com.huabi.lens.news.localizeNewsTranslation(
                            translated, target, prefs.targetChineseVariant,
                        )
                    } else {
                        translated
                    }
                    localized.also { cache(key, it) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    /** Whether [sentence] is translatable in principle (target differs from
     *  the source language). [sourceLangId] overrides the app source language
     *  for a lookup opened from content in another language. */
    fun canTranslate(ctx: Context, sourceLangId: SourceLangId? = null): Boolean {
        val prefs = Prefs(ctx.applicationContext)
        val source = sourceLangId ?: prefs.sourceLangId
        return !source.code.equals(prefs.targetLang, ignoreCase = true)
    }

    /** Source language tag for markup that marks Japanese / Chinese text. */
    fun sourceCode(ctx: Context, sourceLangId: SourceLangId? = null): SourceLangId =
        sourceLangId ?: Prefs(ctx.applicationContext).sourceLangId
}
