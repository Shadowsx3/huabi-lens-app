package com.huabi.lens.ui

import android.content.Context
import com.huabi.lens.R
import com.huabi.lens.dictionary.jiten.JitenGrammar
import com.huabi.lens.language.InflectedForm
import com.huabi.lens.language.InflectionTag

/** One line of grammar help under a Japanese word: what the ending is called,
 *  the ending as a pattern, and one short note on what it does. */
internal data class GrammarNote(val title: String, val pattern: String, val note: String)

/**
 * One row of a word's Grammar block. [label] is the emphasized lead (a tag
 * note's "Title 〜pattern" or a parser candidate's base form) and [note] is
 * the explanation that follows it after the row separator. Either side may
 * be empty, never both.
 */
internal data class GrammarRow(val label: String, val note: String)

/**
 * Semantic keys shared by Yomitan tag notes and Jiten parser lines. A tag
 * note *offers* the meanings it explains; a parser line is dropped when all
 * of its *required* meanings are already offered. The split matters for
 * ambiguous forms: a "passive" note covers a passive/potential parser line,
 * while a "passive or potential" line also covers separate later notes.
 */
private object GrammarConcept {
    const val NEGATIVE = "negative"
    const val CAUSATIVE = "causative"
    const val PASSIVE = "passive"
    const val POTENTIAL = "potential"
    const val PASSIVE_OR_POTENTIAL = "passive-or-potential"
    const val POLITE = "polite"
    const val PAST = "past"
    const val TE = "te"
    const val ZU = "zu"
    const val NU = "nu"
    const val N = "n"
    const val CONDITIONAL = "conditional"
    const val PROVISIONAL = "provisional"
    const val VOLITIONAL = "volitional"
    const val MAI = "mai"
    const val IMPERATIVE = "imperative"
    const val TEIRU = "teiru"
    const val TEORU = "teoru"
    const val TEARU = "tearu"
    const val TEIKU = "teiku"
    const val TEKURU = "tekuru"
    const val OKU = "oku"
    const val MIRU = "miru"
    const val SHIMAU = "shimau"
    const val REQUEST_KUDASAI = "request-kudasai"
    const val HELPING = "helping"
    const val TAI = "tai"
    const val SUGIRU = "sugiru"
    const val SOU = "sou"
    const val GARU = "garu"
    const val SA = "sa"
    const val WHILE = "while"
    const val TARI = "tari"
    const val NASAI = "nasai"
    const val REQUEST_NA = "request-na"
    const val TEWA = "tewa"
    const val SLURRED = "slurred"
    const val CONTRACTED = "contracted"
    const val DESU = "desu"
    const val CONTINUATIVE = "continuative"
    const val OBLIGATION = "obligation"
    const val HEARSAY = "hearsay"
    const val CLASSICAL = "classical"
    const val ADJECTIVE = "adjective"
    const val WORD_CLASS = "word-class"
}

private class LineMeaning(val required: Set<String>, val offered: Set<String> = required)

private fun meaning(vararg keys: String): LineMeaning = LineMeaning(keys.toSet())

/**
 * Parser lines, mapped to the concepts they need before they add anything
 * over the tag notes. Lines absent from this map are still shown once (the
 * stem notes, for example); they simply never suppress a tag note.
 */
private val JITEN_LINE_MEANINGS: Map<String, LineMeaning> = mapOf(
    "past tense" to meaning(GrammarConcept.PAST),
    "polite (ます)" to meaning(GrammarConcept.POLITE),
    "negative (ない)" to meaning(GrammarConcept.NEGATIVE),
    "polite negative (ません)" to meaning(GrammarConcept.POLITE, GrammarConcept.NEGATIVE),
    "polite past (ました)" to meaning(GrammarConcept.POLITE, GrammarConcept.PAST),
    "polite te-form (まして)" to meaning(GrammarConcept.POLITE, GrammarConcept.TE),
    "polite past negative (ませんでした)" to
        meaning(GrammarConcept.POLITE, GrammarConcept.NEGATIVE, GrammarConcept.PAST),
    "formal negative (ありません)" to meaning(GrammarConcept.POLITE, GrammarConcept.NEGATIVE),
    "formal negative past (ありませんでした)" to
        meaning(GrammarConcept.POLITE, GrammarConcept.NEGATIVE, GrammarConcept.PAST),
    "polite volitional (ましょう)" to meaning(GrammarConcept.POLITE, GrammarConcept.VOLITIONAL),
    "childish polite form (ましゅ)" to meaning(GrammarConcept.POLITE),
    "slurred negative (ん)" to meaning(GrammarConcept.NEGATIVE, GrammarConcept.N),
    "formal negative ず-form (without doing)" to meaning(GrammarConcept.NEGATIVE, GrammarConcept.ZU),
    "without doing (ずに)" to meaning(GrammarConcept.ZU),
    "archaic negative (ぬ)" to meaning(GrammarConcept.NEGATIVE, GrammarConcept.NU),
    "potential (can do)" to LineMeaning(
        setOf(GrammarConcept.POTENTIAL),
        setOf(GrammarConcept.POTENTIAL, GrammarConcept.PASSIVE_OR_POTENTIAL),
    ),
    "passive" to LineMeaning(
        setOf(GrammarConcept.PASSIVE),
        setOf(GrammarConcept.PASSIVE, GrammarConcept.PASSIVE_OR_POTENTIAL),
    ),
    "passive or potential (られる)" to LineMeaning(
        setOf(GrammarConcept.PASSIVE_OR_POTENTIAL),
        setOf(GrammarConcept.PASSIVE, GrammarConcept.POTENTIAL, GrammarConcept.PASSIVE_OR_POTENTIAL),
    ),
    "causative (make/let someone do)" to meaning(GrammarConcept.CAUSATIVE),
    "short causative (さす)" to meaning(GrammarConcept.CAUSATIVE),
    "conditional (たら/だら: if/when)" to meaning(GrammarConcept.CONDITIONAL),
    "formal conditional (たらば)" to meaning(GrammarConcept.CONDITIONAL),
    "provisional conditional (ば: if)" to meaning(GrammarConcept.PROVISIONAL),
    "volitional (let's / I will)" to meaning(GrammarConcept.VOLITIONAL),
    "negative volition / conjecture (まい)" to meaning(GrammarConcept.MAI),
    "imperative (command)" to meaning(GrammarConcept.IMPERATIVE),
    "teiru (ている: ongoing action or state)" to meaning(GrammarConcept.TEIRU),
    "contracted teiru (てる)" to meaning(GrammarConcept.TEIRU),
    "teoru (ておる: ongoing / humble)" to meaning(GrammarConcept.TEORU),
    "contracted teoru (とる)" to meaning(GrammarConcept.TEORU),
    "tearu (てある: resulting state)" to meaning(GrammarConcept.TEARU),
    "teiku (ていく: go on / move away)" to meaning(GrammarConcept.TEIKU),
    "contracted teiku (てく)" to meaning(GrammarConcept.TEIKU),
    "tekuru (てくる: come / continue)" to meaning(GrammarConcept.TEKURU),
    "do in advance / for now (ておく)" to meaning(GrammarConcept.OKU),
    "contracted ておく (とく)" to meaning(GrammarConcept.OKU),
    "finish / end up (てしまう)" to meaning(GrammarConcept.SHIMAU),
    "polite request (てください)" to meaning(GrammarConcept.REQUEST_KUDASAI),
    "do for someone (て + あげる)" to meaning(GrammarConcept.HELPING),
    "want to (たい)" to meaning(GrammarConcept.TAI),
    "too much (すぎる)" to meaning(GrammarConcept.SUGIRU),
    "seems / looks like (そう)" to meaning(GrammarConcept.SOU),
    "shows signs of (がる)" to meaning(GrammarConcept.GARU),
    "nominalized form (さ)" to meaning(GrammarConcept.SA),
    "while (ながら)" to meaning(GrammarConcept.WHILE),
    "listing actions (たり)" to meaning(GrammarConcept.TARI),
    "polite command (stem + なさい)" to meaning(GrammarConcept.NASAI),
    "casual request (stem + な)" to meaning(GrammarConcept.REQUEST_NA),
    "topic / condition (ては・では)" to meaning(GrammarConcept.TEWA),
    "casual negative (ない → んない/らんない)" to meaning(GrammarConcept.NEGATIVE),
    "casual negative conditional (なきゃ → んなきゃ: must / if not)" to LineMeaning(
        setOf(GrammarConcept.NEGATIVE, GrammarConcept.PROVISIONAL),
        setOf(GrammarConcept.NEGATIVE, GrammarConcept.PROVISIONAL, GrammarConcept.CONDITIONAL),
    ),
    "slurred negative conditional (なければ → んなければ)" to LineMeaning(
        setOf(GrammarConcept.NEGATIVE, GrammarConcept.PROVISIONAL),
        setOf(GrammarConcept.NEGATIVE, GrammarConcept.PROVISIONAL, GrammarConcept.CONDITIONAL),
    ),
    "slurred ん (る → ん)" to meaning(GrammarConcept.SLURRED),
    "contracted form (casual shortening)" to meaning(GrammarConcept.CONTRACTED),
    "contracted conditional (てりゃ = ていれば)" to LineMeaning(
        setOf(GrammarConcept.CONDITIONAL, GrammarConcept.CONTRACTED),
        setOf(GrammarConcept.CONDITIONAL, GrammarConcept.CONTRACTED),
    ),
    "te-form (connecting form)" to meaning(GrammarConcept.TE),
    "masu-stem / infinitive" to meaning(GrammarConcept.CONTINUATIVE),
    "try doing (てみる)" to meaning(GrammarConcept.MIRU),
    "do for me (てくれる)" to meaning(GrammarConcept.HELPING),
    "kindly do for me (てくださる, honorific)" to meaning(GrammarConcept.HELPING),
    "have someone do for me (ていただく, humble)" to meaning(GrammarConcept.HELPING),
    "receive favor (てもらう)" to meaning(GrammarConcept.HELPING),
    "do for someone (て + やる)" to meaning(GrammarConcept.HELPING),
    "do for someone (て + さしあげる, humble)" to meaning(GrammarConcept.HELPING),
    "must / have to (obligation: なければならない / なくてはいけない)" to meaning(GrammarConcept.OBLIGATION),
    "must / have to (short for なければならない / なくてはいけない)" to meaning(GrammarConcept.OBLIGATION),
    "must / have to (ないと = ないといけない; can also mean if not)" to meaning(GrammarConcept.OBLIGATION),
    "hearsay (そうだ: I heard that)" to meaning(GrammarConcept.HEARSAY),
    "seems / looks like (そう)" to meaning(GrammarConcept.SOU),
    "irregular i-adjective いい (よ- stem before endings)" to meaning(GrammarConcept.ADJECTIVE),
)

/**
 * Parser-line concepts, with prefix rules for the generated classical,
 * obligation and auxiliary lines whose wording varies slightly by form.
 */
private fun lineMeaning(text: String): LineMeaning? {
    JITEN_LINE_MEANINGS[text]?.let { return it }
    return when {
        text.startsWith("must / have to") -> LineMeaning(setOf(GrammarConcept.OBLIGATION))
        text.startsWith("classical ") -> LineMeaning(setOf(GrammarConcept.CLASSICAL))
        else -> null
    }
}

/** Keeps the Grammar block to a compact handful of rows on a phone. */
private const val MAX_GRAMMAR_ROWS = 14

private val GRAMMAR_SPACES = Regex("\\s+")
private val GRAMMAR_EDGE_FORM = Regex("^[-〜~]")

private data class ParsedJiten(
    val surface: String,
    val base: String,
    val line: String,
    val order: Int,
)

/**
 * Short grammar explanations for the conjugation tags on a Japanese word.
 * They mirror the intent of Sluka's grammar-ja.js: a name, the ending as a
 * pattern, and a single plain line. The tag names use the app's own localized
 * [InflectionTag.label] strings.
 */
internal object JapaneseGrammar {

    fun notesFor(ctx: Context, form: InflectedForm): List<GrammarNote> =
        form.tags.distinct().mapNotNull { noteFor(ctx, it) }

    /**
     * The rows of a word's Grammar block, drawing on both sources without
     * repeating either. Localized tag notes come first, with the looked-up
     * surface's form ahead of any other form. Parser lines follow only where
     * their meaning was not already covered, deduplicated across candidates
     * and grouped under their base form so a repeated candidate chain costs
     * no extra rows. The result is capped at [MAX_GRAMMAR_ROWS].
     *
     * [jitenGrammar] strings are the `"surface → base · line"` records the
     * lookup stores; a plain line without that shape is shown once as-is.
     */
    fun grammarRows(
        ctx: Context,
        forms: List<InflectedForm>,
        jitenGrammar: List<String>,
        preferredSurface: String? = null,
        baseForm: String? = null,
    ): List<GrammarRow> {
        val parsed = jitenGrammar.mapIndexedNotNull { index, raw -> parseJiten(raw, index) }
        val surface = preferredSurface?.trim()?.takeIf { it.isNotEmpty() }
            ?: forms.firstOrNull { it.surface.isNotBlank() }?.surface?.trim()
            ?: parsed.firstOrNull()?.surface?.takeIf { it.isNotBlank() }

        val orderedForms = if (surface == null) {
            forms
        } else {
            forms.filter { it.surface.trim() == surface } + forms.filter { it.surface.trim() != surface }
        }

        val rows = ArrayList<GrammarRow>()
        val seenRows = HashSet<String>()

        // The parser's verified chain comes first: base form + every rule
        // applied in surface-to-base order (面白くなさすぎた → past → too
        // much → negative → i-adjective). Lines from other speculative bases
        // are kept separate below.
        val orderedJiten = parsed.sortedWith(
            compareBy<ParsedJiten>({ if (it.surface == surface) 0 else 1 }, { it.order }),
        )
        val groups = LinkedHashMap<String, MutableList<String>>()
        val groupOffered = HashSet<String>()
        val seenLines = HashSet<String>()
        for (entry in orderedJiten) {
            val text = entry.line
            if (text.isEmpty()) continue
            val rule = if (JitenGrammar.isWordClassLine(text)) null else lineMeaning(text)
            if (text in seenLines) continue
            val current = groups[entry.base]
            if (current == null && groups.size >= MAX_GRAMMAR_ROWS) continue
            val target = current ?: ArrayList<String>().also { groups[entry.base] = it }
            target.add(text)
            seenLines.add(text)
            if (rule != null) groupOffered.addAll(rule.offered)
        }

        // The primary base: the baseForm if it names one of the parser bases,
        // else the first parser group (the best-scored candidate).
        val primaryBase = baseForm?.trim()?.takeIf { it.isNotEmpty() && groups.containsKey(it) }
            ?: groups.keys.firstOrNull()
        val primaryLines = primaryBase?.let { groups.remove(it) }.orEmpty()
        val chainOffered = HashSet<String>()
        for (line in primaryLines) {
            lineMeaning(line)?.let { chainOffered.addAll(it.offered) }
        }
        if (primaryBase != null) {
            val detail = primaryLines.joinToString(" → ")
            if (seenRows.add(primaryBase + "\u0000" + detail)) {
                rows.add(GrammarRow(primaryBase, detail))
            }
        } else if (baseForm?.trim()?.takeIf { it.isNotEmpty() && it != (surface ?: "") } != null) {
            val b = baseForm.trim()
            if (seenRows.add(b + "\u0000")) rows.add(GrammarRow(b, ""))
        }

        // Localized tag notes, unless their grammar is already named by the
        // verified chain above (keeps complex forms concise, not repetitive).
        for (form in orderedForms) {
            if (rows.size >= MAX_GRAMMAR_ROWS) break
            for (tag in form.tags.distinct()) {
                val note = noteFor(ctx, tag) ?: continue
                val concepts = tagConcepts(tag)
                if (concepts.isNotEmpty() && chainOffered.containsAll(concepts)) continue
                val label = cleanLabel(noteLabel(note))
                val detail = note.note.trim()
                if (label.isEmpty() && detail.isEmpty()) continue
                if (!seenRows.add(label + "\u0000" + detail)) continue
                rows.add(GrammarRow(label, detail))
                if (rows.size >= MAX_GRAMMAR_ROWS) break
            }
        }

        // Remaining parser candidates (usually alternative readings); capped.
        for ((base, lines) in groups) {
            if (rows.size >= MAX_GRAMMAR_ROWS) break
            val label = base.trim()
            val detail = lines.joinToString(" → ")
            if (label.isEmpty() && detail.isEmpty()) continue
            if (!seenRows.add(label + "\u0000" + detail)) continue
            rows.add(GrammarRow(label, detail))
        }
        return rows
    }

    fun noteFor(ctx: Context, tag: InflectionTag): GrammarNote? {
        val note = when (tag) {
            InflectionTag.NEGATIVE -> ctx.getString(R.string.grammar_note_negative)
            InflectionTag.CAUSATIVE, InflectionTag.SHORT_CAUSATIVE -> ctx.getString(R.string.grammar_note_causative)
            InflectionTag.PASSIVE -> ctx.getString(R.string.grammar_note_passive)
            InflectionTag.POTENTIAL -> ctx.getString(R.string.grammar_note_potential)
            InflectionTag.POTENTIAL_OR_PASSIVE -> ctx.getString(R.string.grammar_note_potential_or_passive)
            InflectionTag.VOLITIONAL, InflectionTag.VOLITIONAL_SLANG -> ctx.getString(R.string.grammar_note_volitional)
            InflectionTag.IMPERATIVE -> ctx.getString(R.string.grammar_note_imperative)
            InflectionTag.CONTINUATIVE -> ctx.getString(R.string.grammar_note_continuative)
            InflectionTag.TE -> ctx.getString(R.string.grammar_note_te)
            InflectionTag.TA -> ctx.getString(R.string.grammar_note_ta)
            InflectionTag.MASU -> ctx.getString(R.string.grammar_note_masu)
            InflectionTag.TAI -> ctx.getString(R.string.grammar_note_tai)
            InflectionTag.TARA -> ctx.getString(R.string.grammar_note_tara)
            InflectionTag.BA -> ctx.getString(R.string.grammar_note_ba)
            InflectionTag.TARI -> ctx.getString(R.string.grammar_note_tari)
            InflectionTag.ZU -> ctx.getString(R.string.grammar_note_zu)
            InflectionTag.NU -> ctx.getString(R.string.grammar_note_nu)
            InflectionTag.N -> ctx.getString(R.string.grammar_note_n)
            InflectionTag.SOU -> ctx.getString(R.string.grammar_note_sou)
            InflectionTag.SUGIRU, InflectionTag.SUGIRU_KANJI -> ctx.getString(R.string.grammar_note_sugiru)
            InflectionTag.NARA -> ctx.getString(R.string.grammar_note_nara)
            InflectionTag.DESU -> ctx.getString(R.string.grammar_note_desu)
            InflectionTag.IRU -> ctx.getString(R.string.grammar_note_iru)
            InflectionTag.SHIMAU, InflectionTag.CHAU, InflectionTag.CHIMAU -> ctx.getString(R.string.grammar_note_shimau)
            InflectionTag.OKU -> ctx.getString(R.string.grammar_note_oku)
            InflectionTag.MIRU -> ctx.getString(R.string.grammar_note_miru)
            InflectionTag.IKU, InflectionTag.KURU -> ctx.getString(R.string.grammar_note_iku_kuru)
            InflectionTag.AGERU, InflectionTag.KURERU, InflectionTag.MORAU, InflectionTag.YARU,
            InflectionTag.KUDASARU, InflectionTag.ITADAKU -> ctx.getString(R.string.grammar_note_helping_verb)
            InflectionTag.NASAI -> ctx.getString(R.string.grammar_note_nasai)
            else -> null
        } ?: return null
        return GrammarNote(tag.label(ctx), patternOf(tag), note)
    }

    private fun patternOf(tag: InflectionTag): String {
        val literal = tag.literal
        if (!literal.isNullOrBlank() && literal.startsWith("-")) return "〜" + literal.removePrefix("-")
        return when (tag) {
            InflectionTag.NEGATIVE -> "〜ない"
            InflectionTag.CAUSATIVE, InflectionTag.SHORT_CAUSATIVE -> "〜させる"
            InflectionTag.PASSIVE -> "〜れる"
            InflectionTag.POTENTIAL -> "〜える"
            InflectionTag.POTENTIAL_OR_PASSIVE -> "〜られる"
            InflectionTag.VOLITIONAL, InflectionTag.VOLITIONAL_SLANG -> "〜よう"
            InflectionTag.IMPERATIVE -> "〜ろ"
            InflectionTag.CONTINUATIVE -> "〜連用形"
            InflectionTag.DESU -> "〜です"
            InflectionTag.NARA -> "〜なら"
            InflectionTag.IRU -> "〜いる"
            InflectionTag.SHIMAU -> "〜しまう"
            InflectionTag.CHAU -> "〜ちゃう"
            InflectionTag.CHIMAU -> "〜ちまう"
            InflectionTag.OKU -> "〜おく"
            InflectionTag.MIRU -> "〜みる"
            InflectionTag.IKU -> "〜いく"
            InflectionTag.KURU -> "〜くる"
            InflectionTag.AGERU -> "〜あげる"
            InflectionTag.KURERU -> "〜くれる"
            InflectionTag.MORAU -> "〜もらう"
            InflectionTag.YARU -> "〜やる"
            InflectionTag.KUDASARU -> "〜くださる"
            InflectionTag.ITADAKU -> "〜いただく"
            else -> tag.key
        }
    }

    private fun tagConcepts(tag: InflectionTag): Set<String> = when (tag) {
        InflectionTag.NEGATIVE -> setOf(GrammarConcept.NEGATIVE)
        InflectionTag.CAUSATIVE, InflectionTag.SHORT_CAUSATIVE -> setOf(GrammarConcept.CAUSATIVE)
        InflectionTag.PASSIVE -> setOf(GrammarConcept.PASSIVE, GrammarConcept.PASSIVE_OR_POTENTIAL)
        InflectionTag.POTENTIAL -> setOf(GrammarConcept.POTENTIAL, GrammarConcept.PASSIVE_OR_POTENTIAL)
        InflectionTag.POTENTIAL_OR_PASSIVE ->
            setOf(GrammarConcept.PASSIVE, GrammarConcept.POTENTIAL, GrammarConcept.PASSIVE_OR_POTENTIAL)
        InflectionTag.VOLITIONAL, InflectionTag.VOLITIONAL_SLANG -> setOf(GrammarConcept.VOLITIONAL)
        InflectionTag.IMPERATIVE -> setOf(GrammarConcept.IMPERATIVE)
        InflectionTag.CONTINUATIVE -> setOf(GrammarConcept.CONTINUATIVE)
        InflectionTag.TE -> setOf(GrammarConcept.TE)
        InflectionTag.TA -> setOf(GrammarConcept.PAST)
        InflectionTag.MASU -> setOf(GrammarConcept.POLITE)
        InflectionTag.TAI -> setOf(GrammarConcept.TAI)
        InflectionTag.TARA -> setOf(GrammarConcept.CONDITIONAL)
        InflectionTag.BA -> setOf(GrammarConcept.PROVISIONAL)
        InflectionTag.TARI -> setOf(GrammarConcept.TARI)
        InflectionTag.ZU -> setOf(GrammarConcept.ZU, GrammarConcept.NEGATIVE)
        InflectionTag.NU -> setOf(GrammarConcept.NU, GrammarConcept.NEGATIVE)
        InflectionTag.N -> setOf(GrammarConcept.N, GrammarConcept.NEGATIVE)
        InflectionTag.SOU -> setOf(GrammarConcept.SOU)
        InflectionTag.SUGIRU, InflectionTag.SUGIRU_KANJI -> setOf(GrammarConcept.SUGIRU)
        InflectionTag.DESU -> setOf(GrammarConcept.DESU)
        InflectionTag.IRU -> setOf(GrammarConcept.TEIRU)
        InflectionTag.SHIMAU -> setOf(GrammarConcept.SHIMAU)
        InflectionTag.CHAU, InflectionTag.CHIMAU -> setOf(GrammarConcept.SHIMAU, GrammarConcept.CONTRACTED)
        InflectionTag.OKU -> setOf(GrammarConcept.OKU)
        InflectionTag.MIRU -> setOf(GrammarConcept.MIRU)
        InflectionTag.IKU -> setOf(GrammarConcept.TEIKU)
        InflectionTag.KURU -> setOf(GrammarConcept.TEKURU)
        InflectionTag.AGERU, InflectionTag.KURERU, InflectionTag.MORAU, InflectionTag.YARU,
        InflectionTag.KUDASARU, InflectionTag.ITADAKU -> setOf(GrammarConcept.HELPING)
        InflectionTag.NASAI -> setOf(GrammarConcept.NASAI)
        else -> emptySet()
    }

    /**
     * A tag note's lead in the card. Form tags carry the same ending as both
     * their label ("-た") and their pattern ("〜た"), so the pattern alone is
     * shown instead of repeating it; named grammar tags keep "Causative
     * 〜させる".
     */
    private fun noteLabel(note: GrammarNote): String {
        val title = cleanLabel(note.title)
        val pattern = cleanLabel(note.pattern)
        return when {
            title.isEmpty() -> pattern
            pattern.isEmpty() -> title
            sameFormLabel(title, pattern) -> pattern
            else -> "$title $pattern"
        }
    }

    private fun sameFormLabel(title: String, pattern: String): Boolean {
        val a = GRAMMAR_EDGE_FORM.replace(title, "").replace(GRAMMAR_SPACES, "")
        val b = GRAMMAR_EDGE_FORM.replace(pattern, "").replace(GRAMMAR_SPACES, "")
        return a.isNotEmpty() && a == b
    }

    private fun cleanLabel(raw: String): String = GRAMMAR_SPACES.replace(raw.trim(), " ")

    private fun parseJiten(raw: String, order: Int): ParsedJiten? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val arrow = trimmed.indexOf(" → ")
        if (arrow > 0) {
            val surface = trimmed.substring(0, arrow).trim()
            val rest = trimmed.substring(arrow + 3)
            val dot = rest.indexOf(" · ")
            if (dot >= 0) {
                val base = rest.substring(0, dot).trim()
                val line = JitenGrammar.tidyLine(rest.substring(dot + 3))
                if (line.isNotEmpty()) return ParsedJiten(surface, base, line, order)
            }
        }
        val line = JitenGrammar.tidyLine(trimmed)
        return if (line.isEmpty()) null else ParsedJiten("", "", line, order)
    }
}
