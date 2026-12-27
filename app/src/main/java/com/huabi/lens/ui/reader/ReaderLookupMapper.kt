package com.huabi.lens.ui.reader

import android.content.Context
import com.huabi.lens.Prefs
import com.huabi.lens.R
import com.huabi.lens.language.InflectionTag
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.model.CharacterDetail
import com.huabi.lens.model.HanziDetail
import com.huabi.lens.model.KanjiDetail
import com.huabi.lens.ui.ConjugationSteps
import com.huabi.lens.ui.SourceWordLookup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Bridges the reader's tappable word spans to the existing on-device lookup
 * pipeline ([SourceWordLookup.resolve]) and flattens the result into the
 * plain [ReaderLookupCardModel] the bottom card renders.
 *
 * The card is for a learner reading a book, not a deinflection dump: raw
 * Jiten candidate lists (for a mis-segmented OCR token like 大きいせ those
 * claimed imperative, causative, godan verb, noun and ichidan verb all at
 * once) are filtered against the dictionary entry's word class and replaced
 * by one clear word-class line, a plain "not a standard form" warning when
 * appropriate, and the usual step-by-step conjugation only for credible
 * forms.
 */
object ReaderLookupMapper {

    /** Everything the mapper hands to the shared word lookup pipeline. */
    internal data class LookupRequest(
        val lookupForm: String,
        val reading: String,
        val surface: String,
        val tokenTags: List<InflectionTag>,
        val contextBefore: String,
        val contextAfter: String,
        val sourceLangId: SourceLangId?,
    )

    /** Resolve [span] using the reader's resolved book language; safe to call
     *  from the main dispatcher (switches to IO). */
    suspend fun resolve(
        appCtx: Context,
        span: ReaderWordSpan,
        sentence: String? = null,
        sourceLangId: SourceLangId? = null,
    ): ReaderLookupCardModel {
        val appLanguage = runCatching { Prefs(appCtx).sourceLangId }.getOrDefault(SourceLangId.JA)
        val effectiveLang = ReaderBookLanguage.lookupLanguageFor(
            text = span.surface,
            bookLanguage = sourceLangId,
            appFallback = appLanguage,
        )
        return resolveWithLookup(appCtx, span, sentence, effectiveLang) { request ->
            SourceWordLookup.resolve(
                appCtx = appCtx,
                lookupForm = request.lookupForm,
                reading = request.reading,
                surface = request.surface,
                tokenTags = request.tokenTags,
                contextBefore = request.contextBefore,
                contextAfter = request.contextAfter,
                sourceLangId = request.sourceLangId,
            )
        }
    }

    /** Seam for tests: builds the same request but lets the caller capture or
     *  stub the shared word lookup. */
    internal suspend fun resolveWithLookup(
        appCtx: Context,
        span: ReaderWordSpan,
        sentence: String? = null,
        sourceLangId: SourceLangId? = null,
        lookup: suspend (LookupRequest) -> SourceWordLookup.Resolved,
    ): ReaderLookupCardModel =
        withContext(Dispatchers.IO) {
            val context = sentence.orEmpty()
            val surface = span.surface.trim()
            val at = if (context.isNotEmpty() && surface.isNotEmpty()) context.indexOf(surface) else -1
            val before = if (at >= 0) context.substring(0, at) else ""
            val after = if (at >= 0) context.substring(at + surface.length) else ""
            val request = LookupRequest(
                lookupForm = span.lookupForm,
                reading = span.reading,
                surface = span.surface,
                tokenTags = span.token.inflections,
                contextBefore = before,
                contextAfter = after,
                sourceLangId = sourceLangId,
            )
            val resolved = lookup(request)
            fromResolved(appCtx, resolved, sentence, sourceLangId)
        }

    /** Flatten a lookup resolution into the card model. Pure apart from the
     *  optional conjugation breakdown and localized labels which read app
     *  resources. [sourceLangId] gates Japanese-only grammar matching; null
     *  keeps the historical behavior for callers that do not know it. */
    fun fromResolved(
        appCtx: Context,
        resolved: SourceWordLookup.Resolved,
        sentence: String? = null,
        sourceLangId: SourceLangId? = null,
    ): ReaderLookupCardModel {
        val data = resolved.data
        val word = resolved.word.ifBlank { data.word }.ifBlank { resolved.lookupForm }
        val reading = data.reading ?: resolved.lookupReading ?: resolved.reading
        val senses = data.senses.map { sense ->
            ReaderSenseLine(
                pos = sense.pos.joinToString(", "),
                definition = sense.definition,
            )
        }
        val base = data.lookupForm.ifBlank { resolved.lookupForm }.trim()
        val surface = resolved.surface?.trim().orEmpty()
        val posLabels = data.senses.flatMap { it.pos }.map { it.trim() }
            .filter { it.isNotEmpty() }.distinct()
        val kinds = posLabels.mapNotNull { classifyPos(it) }.toSet()
        // Inflection plausibility, conjugation steps and Japanese sentence
        // grammar are Japanese-only. Other book languages keep the generic
        // word-class line and their own engine's form data instead.
        val japaneseGrammar = sourceLangId == null || sourceLangId == SourceLangId.JA
        val inflected = japaneseGrammar && surface.isNotEmpty() && base.isNotEmpty() && surface != base

        val grammar = ArrayList<String>()
        if (posLabels.isNotEmpty()) {
            grammar.add(appCtx.getString(R.string.reader_lookup_word_class, posLabels.joinToString(", ")))
        }
        var plausible = true
        if (inflected) {
            plausible = isPlausibleForm(surface, base, kinds, data.inflectedForms.isNotEmpty())
            if (plausible) {
                val formLines = formLines(data.inflectedForms, appCtx)
                if (formLines.isNotEmpty()) {
                    grammar.addAll(formLines)
                } else {
                    val filtered = filterJitenCandidates(data.jitenGrammar, base, kinds)
                    if (filtered.isNotEmpty()) {
                        grammar.addAll(filtered)
                    } else if (grammar.none { it.contains("→") }) {
                        grammar.add(appCtx.getString(R.string.reader_lookup_possible_forms, base))
                    }
                }
            } else {
                grammar.add(
                    appCtx.getString(R.string.reader_lookup_not_standard_form, surface, base),
                )
            }
        } else if (surface.isNotEmpty()) {
            // Surface matches the dictionary form: the word-class line is all
            // the grammatical explanation a reader needs here.
        }
        val conjugation = if (inflected && plausible) conjugationLines(appCtx, resolved, base, surface) else emptyList()
        val cleanSentence = sentence?.trim()?.takeIf { it.isNotEmpty() && it != surface }
        val grammarPoints = data.sentenceGrammar.ifEmpty {
            if (cleanSentence != null) {
                runCatching {
                    com.huabi.lens.grammar.GrammarDatabase.matchForLanguage(
                        appCtx, cleanSentence, 4, sourceLangId,
                    )
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
        }
        val sentenceGrammar = grammarPoints.map { point ->
            "${point.pattern} (${point.level}) · ${point.meaning}"
        }
        val progression = when {
            inflected && plausible && base.isNotEmpty() && surface.isNotEmpty() -> "$base → $surface"
            sourceLangId == SourceLangId.KO && base.isNotEmpty() && surface.isNotEmpty() && base != surface ->
                "$base → $surface"
            else -> null
        }
        val derivations = if (inflected && plausible) derivationChain(appCtx, data.inflectedForms, base, surface) else null
        return ReaderLookupModels.buildModel(
            word = word,
            reading = reading,
            senses = senses,
            grammarLines = grammar,
            conjugationLines = conjugation,
            characters = characterLines(appCtx, data.characters),
            sentenceGrammarLines = sentenceGrammar,
            sentence = cleanSentence,
            sentenceTranslationLoading = cleanSentence != null,
            formProgression = progression,
            derivations = derivations,
        )
    }

    private fun derivationChain(
        appCtx: Context,
        forms: List<com.huabi.lens.language.InflectedForm>,
        base: String,
        surface: String,
    ): String? {
        val dictionary = appCtx.getString(R.string.word_popup_dictionary_form)
        val tags = forms.firstOrNull()?.tags.orEmpty()
        if (tags.isNotEmpty()) {
            // Every tag carries its own localized form label or language-
            // neutral suffix (-て, -ます, -ば...); never hardcode English.
            val labels = tags.map { it.label(appCtx) }.filter { it.isNotBlank() }.distinct()
            if (labels.isNotEmpty()) return "$dictionary → " + labels.joinToString(" → ")
        }
        if (base.isNotEmpty() && surface.isNotEmpty() && base != surface) {
            return "$dictionary → $surface"
        }
        return null
    }

    // ── Word class and inflection plausibility ──────────────────────────────

    internal enum class WordKind { I_ADJECTIVE, NA_ADJECTIVE, NOUN, VERB, OTHER }

    internal fun classifyPos(label: String): WordKind? {
        val p = label.lowercase()
        return when {
            p.contains("adverb") || p.contains("副詞") -> WordKind.OTHER
            p == "adj-i" || p == "adj-ix" || p.contains("i-adjective") || p.contains("adjective (keiyoushi)") ||
                p.contains("形容詞") || p.contains("形-い") || p.contains("形.i") ||
                (p.contains("adjective") && !p.contains("na-adjective") && !p.contains("adjectival noun") &&
                    !p.contains("形状詞") && !p.contains("形-な")) -> WordKind.I_ADJECTIVE
            p == "adj-na" || p.contains("na-adjective") || p.contains("adjectival noun") || p.contains("形状詞") ||
                p.contains("形-な") || p.contains("形.na") -> WordKind.NA_ADJECTIVE
            // Suru-nouns ("noun or participle which takes the aux. verb suru")
            // are nouns first; checking verb before noun misclassified them.
            p == "n" || p.startsWith("n-") || p == "pn" || p == "ctr" ||
                p.contains("noun") || p.contains("名詞") || p.contains("pronoun") || p.contains("代名詞") ||
                p.contains("counter") || p.contains("助数詞") -> WordKind.NOUN
            p.contains("verb") || p.contains("動詞") || p.contains("godan") || p.contains("ichidan") ||
                p.contains("v5") || p.contains("v1") || p.contains("vs-") || p.contains("vk") ||
                p == "vs" || p == "vk" || p == "vz" || p == "vi" || p == "vt" ||
                p.startsWith("v-") || p == "aux-v" || p.contains("する") || p.contains("来る") -> WordKind.VERB
            p == "adv" || p == "prt" || p == "exp" || p == "conj" || p == "int" || p == "pref" ||
                p == "suf" || p == "cop" || p == "aux" ||
                p.contains("adverb") || p.contains("副詞") || p.contains("particle") || p.contains("助詞") ||
                p.contains("expression") || p.contains("conjunction") || p.contains("接続詞") ||
                p.contains("interjection") || p.contains("感動詞") || p.contains("prefix") ||
                p.contains("suffix") || p.contains("接頭") || p.contains("接尾") -> WordKind.OTHER
            else -> null
        }
    }

    private val I_ADJ_ENDINGS = listOf(
        "", "く", "くて", "くない", "くなかった", "くありません", "くありませんでした", "かった",
        "かったです", "かったり", "ければ", "かろう", "さ", "さすぎる", "すぎる", "そう", "そうだ",
        "そうな", "そうに", "そうで", "くて", "くなり", "くなる", "くする", "くなって", "くて",
    )

    private fun plausibleIAdjective(surface: String, base: String): Boolean {
        if (surface == base) return true
        if (base == "いい" || base == "よい") {
            val forms = listOf("いい", "よい", "よく", "よかっ", "よけれ", "よさ", "よそう", "い")
            return forms.any { surface.startsWith(it) } || surface.startsWith("よ")
        }
        // Compound いい-adjectives (かっこいい, 気持ちいい) inflect like よい:
        // stem かっこよ + かった / く / くて / ければ.
        if (base.endsWith("いい")) {
            val stem = base.dropLast(2) + "よ"
            if (surface.startsWith(stem)) {
                val suffix = surface.removePrefix(stem)
                return suffix in setOf("い", "く", "くて", "かった", "ければ", "さ", "そう") ||
                    suffix.startsWith("く") || suffix.startsWith("かっ") || suffix.startsWith("けれ")
            }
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
        if (!surface.startsWith(stem)) {
            // Kana-only stem for verbs whose base has kanji already covered by
            // dropLast(1); also permit common -する verbs' stems.
            return false
        }
        val suffix = surface.removePrefix(stem)
        // A verb form after its stem never starts with an unrelated syllable
        // pattern longer than one mora without containing a known auxiliary.
        return suffix.isNotEmpty() || surface == base
    }

    internal fun isPlausibleForm(
        surface: String,
        base: String,
        kinds: Set<WordKind>,
        inflectedFormsPresent: Boolean,
    ): Boolean {
        if (surface.isEmpty() || base.isEmpty()) return true
        if (surface == base) return true
        if (kinds.isEmpty()) return false
        var checked = false
        if (WordKind.I_ADJECTIVE in kinds) {
            checked = true
            if (plausibleIAdjective(surface, base)) return true
        }
        if (WordKind.VERB in kinds) {
            checked = true
            if (plausibleVerb(surface, base, inflectedFormsPresent)) return true
        }
        if (WordKind.NA_ADJECTIVE in kinds || WordKind.NOUN in kinds) {
            checked = true
            if (plausibleNounOrNaAdjective(surface, base)) return true
        }
        if (WordKind.OTHER in kinds && kinds.size == 1) {
            // Adverbs/particles/expressions are not conjugated; a different
            // surface is a different word, not a form of this one.
            return false
        }
        return !checked
    }

    private val NOUN_SUFFIXES = setOf(
        "", "だ", "です", "だった", "でした", "だったら", "なら", "ならば", "な", "に", "で",
        "でも", "しか", "ばかり", "くらい", "ぐらい", "など", "まで", "から", "より", "と", "って",
        "っぽい", "らしい", "そう", "そうだ", "そうな", "すぎる", "じゃ", "じゃない", "ではない",
    )

    private fun plausibleNounOrNaAdjective(surface: String, base: String): Boolean {
        if (surface == base) return true
        if (!surface.startsWith(base)) return false
        val suffix = surface.removePrefix(base)
        if (suffix.isEmpty() || suffix in NOUN_SUFFIXES) return true
        return suffix.startsWith("で") || suffix.startsWith("じゃ") || suffix.startsWith("だっ") ||
            suffix.startsWith("でし") || suffix.startsWith("な") || suffix.startsWith("に")
    }

    private fun formLines(
        forms: List<com.huabi.lens.language.InflectedForm>,
        appCtx: Context,
    ): List<String> = forms.take(3).map { form ->
        val tags = form.tags.map { it.label(appCtx) }
            .filter { it.isNotBlank() }
        if (tags.isEmpty()) {
            form.surface
        } else {
            appCtx.getString(
                R.string.reader_lookup_form_line,
                form.surface,
                tags.joinToString(" + "),
            )
        }
    }

    /**
     * Keep only Jiten candidate notes that do not contradict the dictionary
     * entry's word class. Returns clean `surface → base · note` lines.
     */
    internal fun filterJitenCandidates(
        raw: List<String>,
        base: String,
        kinds: Set<WordKind>,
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
            val looksNoun = lower == "noun" || lower.contains("noun") && !lower.contains("adjectival noun")
            val looksIAdj = lower.contains("i-adjective") || lower.contains("adjective (keiyoushi)") ||
                lower.contains("形容詞")
            val looksNaAdj = lower.contains("na-adjective") || lower.contains("adjectival noun")
            val contradictory =
                (looksVerb && WordKind.VERB !in kinds) ||
                    (looksNoun && WordKind.NOUN !in kinds && WordKind.NA_ADJECTIVE !in kinds) ||
                    (looksIAdj && WordKind.I_ADJECTIVE !in kinds) ||
                    (looksNaAdj && WordKind.NA_ADJECTIVE !in kinds)
            if (contradictory) continue
            if (note.isNotEmpty() && note != "godan verb" && note != "ichidan verb" && note != "noun") {
                val clean = line.trim()
                if (clean.isNotEmpty() && clean !in out) out.add(clean)
            }
            if (out.size >= 4) break
        }
        return out
    }

    private fun conjugationLines(
        appCtx: Context,
        resolved: SourceWordLookup.Resolved,
        base: String,
        surface: String,
    ): List<String> {
        val data = resolved.data
        val breakdown = runCatching {
            ConjugationSteps.build(appCtx, data, surface, base)
        }.getOrNull() ?: return emptyList()
        return breakdown.steps.mapNotNull { step ->
            val title = step.title.trim()
            val form = step.form.trim()
            val note = step.note.trim()
            val line = buildString {
                if (title.isNotEmpty()) append(title)
                if (form.isNotEmpty()) {
                    if (isNotEmpty()) append(' ')
                    append('(').append(form).append(')')
                }
                if (note.isNotEmpty()) {
                    if (isNotEmpty()) append(": ")
                    append(note)
                }
            }
            line.takeIf { it.isNotBlank() }
        }.take(6)
    }

    // ── Character breakdown ─────────────────────────────────────────────────

    private fun characterLines(appCtx: Context, details: List<CharacterDetail>): List<ReaderCharacterLine> =
        details.mapNotNull { detail ->
            when (detail) {
                is KanjiDetail -> {
                    val readingParts = ArrayList<String>()
                    if (detail.combinedReadings.isNotEmpty()) {
                        readingParts.add(detail.combinedReadings.joinToString("、"))
                    } else {
                        if (detail.onReadings.isNotEmpty()) {
                            readingParts.add(appCtx.getString(R.string.reader_lookup_on, detail.onReadings.joinToString("、")))
                        }
                        if (detail.kunReadings.isNotEmpty()) {
                            readingParts.add(appCtx.getString(R.string.reader_lookup_kun, detail.kunReadings.joinToString("、")))
                        }
                    }
                    val meta = ArrayList<String>()
                    if (detail.strokeCount > 0) {
                        meta.add(appCtx.getString(R.string.reader_lookup_strokes, detail.strokeCount))
                    }
                    if (detail.jlpt in 1..5) {
                        meta.add(appCtx.getString(R.string.reader_lookup_jlpt, detail.jlpt))
                    }
                    ReaderCharacterLine(
                        literal = detail.literal.toString(),
                        meanings = detail.meanings.joinToString(", "),
                        readings = readingParts.joinToString(" · "),
                        meta = meta.joinToString(" · "),
                    )
                }
                is HanziDetail -> {
                    val readings = detail.entries.flatMap { it.readings }.filter { it.isNotBlank() }.distinct()
                    val meanings = detail.entries.flatMap { it.meanings }.filter { it.isNotBlank() }.distinct()
                    ReaderCharacterLine(
                        literal = detail.literal.toString(),
                        meanings = meanings.joinToString("; "),
                        readings = readings.joinToString("、"),
                        meta = if (detail.isCommon) appCtx.getString(R.string.reader_lookup_common) else "",
                    )
                }
                else -> null
            }
        }
}
