package com.huabi.lens.ui

import com.huabi.lens.model.CharacterDetail
import com.huabi.lens.Prefs
import java.util.Locale
import android.content.Context
import com.huabi.lens.R
import com.huabi.lens.dictionary.Deinflector
import com.huabi.lens.model.ReadingRow
import com.huabi.lens.reader.study.KnowledgeStatus
import com.huabi.lens.reader.study.WordKnowledgeStore
import com.huabi.lens.sluka.SlukaStore
import com.huabi.lens.vocab.states.LocalWordStates

/**
 * A [DefRow] as the markup of one element of a definitions document. The
 * row's chrome (headword, readings, buttons, stub) is built here; its
 * definitions come from [DefinitionsDocument.contentHtml], the one sense
 * loop, so a row and every other document share it.
 *
 * Needs a themed [Context] for the strings and the chip colours, which is
 * why it lives beside the Context-free [DefinitionsDocument] and not in it.
 * Reads resources only, so it may run off the main thread.
 *
 * Every tappable element carries `data-act` with a [DefAction]; the row
 * element carries `data-row` and its DOM id, which is how the page names
 * the row a tap or a rect belongs to. `data-inert` makes a link inside the
 * row a tap on the row: a list's row is a tap target that opens its word,
 * and a link in its definitions would otherwise take that tap away.
 * `data-hold` makes a press held on the element its own action
 * ([DefAction.hold]). With a value, the value is that action: an element
 * with a hold and no tap of its own, which a row's word and each reading it
 * draws are ([DefAction.COPY_WORD], [DefAction.copyReading]; what each
 * copies is [heldText]'s to say).
 */
internal object DefRowHtml {

    /**
     * The text a press held on [row]'s word or on one of its readings copies
     * ([action]: [DefAction.COPY_WORD], [DefAction.copyReading]): the word,
     * or the reading the row draws at that place. From the row, never from
     * the page, where a reading with an accent has the accent's numbers
     * after it. Null for a reading the row does not draw, for any other
     * action, and for a row that is no word's.
     */
    fun heldText(row: DefRow, action: String): String? {
        val reading = DefAction.copiedReading(action)
        return when (row) {
            is DefRow.Word -> when {
                action == DefAction.COPY_WORD -> row.data.word
                reading != null -> readings(row).drawn.getOrNull(reading)?.reading
                else -> null
            }
            is DefRow.SheetWord -> when {
                action == DefAction.COPY_WORD -> row.word
                reading == 0 -> sheetReading(row)
                else -> null
            }
            else -> null
        }
    }

    /**
     * A word row's readings as its head shows them. [drawn] is each reading
     * the row draws as text of its own, in the order drawn (one beside the
     * word, several on a line under the head): none for a stub, and none for
     * a kana-only word, whose one reading would repeat the title, so the
     * title itself carries the accent ([titlePitch], empty for every other
     * word and for a stub).
     */
    private class Readings(val drawn: List<ReadingRow>, val titlePitch: List<Int>)

    private fun readings(row: DefRow.Word): Readings {
        val d = row.data
        // Every reading in common-use order, or the lone one: the same rule,
        // and the same kana-only case, as the native cell this replaced.
        val all = d.readingRows.ifEmpty {
            val inline = d.reading?.takeIf { it.isNotEmpty() }
                ?: d.word.takeIf { d.pitch.isNotEmpty() && d.word.all(Deinflector::isKana) }
            if (inline != null) listOf(ReadingRow(d.word, inline, d.pitch, false)) else emptyList()
        }
        val kanaOnly = all.size == 1 && all[0].reading == d.word
        return when {
            row.trailing == DefRow.Trailing.SHOW -> Readings(emptyList(), emptyList())
            kanaOnly -> Readings(emptyList(), all[0].pitch)
            else -> Readings(all, emptyList())
        }
    }

    /**
     * The kana a sheet word's row draws beside its word: the reading, or,
     * for a kana word with an accent, the word again as the contour's
     * surface (it has no separate reading). Null for a row that draws none,
     * which a hidden word's is.
     */
    private fun sheetReading(row: DefRow.SheetWord): String? =
        if (row.hidden) {
            null
        } else {
            row.reading.takeIf { it.isNotBlank() }
                ?: row.word.takeIf { row.pitch.isNotEmpty() && row.word.all(Deinflector::isKana) }
        }

    /**
     * [row] as one element with the DOM id [domId]. [structured] maps a
     * sense's `scRowid` to its glossary JSON; a sense missing from it draws
     * its flat text. [sourceLang] is the language of the headword and its
     * readings, so the engine picks that language's glyphs for them.
     */
    fun html(
        ctx: Context,
        row: DefRow,
        domId: String,
        structured: Map<Long, String>,
        sourceLang: String,
    ): String = when (row) {
        is DefRow.Word -> word(ctx, row, domId, structured, sourceLang)
        is DefRow.More -> more(row, domId)
        is DefRow.Imported -> imported(ctx, row, domId, structured)
        is DefRow.Sense -> sense(ctx, row, domId, sourceLang)
        is DefRow.SheetWord -> sheetWord(ctx, row, domId, structured, sourceLang)
    }

    /**
     * A word of the Anki sentence sheet. Top to bottom in one element, so
     * the target's wash covers all of it: the title line (the word, its
     * reading under its accent contour, the stars, and the eye at the line's
     * end), the audio row while the word is a target, then the definition
     * ([DefRow.SheetWord] says which), kept clear of the eye's column. The row is the target toggle; the
     * audio row and its two controls, and the eye, each take their own tap.
     * Links are inert: a tap on the definition is a tap on the row.
     */
    private fun sheetWord(
        ctx: Context,
        row: DefRow.SheetWord,
        domId: String,
        structured: Map<Long, String>,
        sourceLang: String,
    ): String {
        val lang = htmlEscape(sourceLang)
        val sb = StringBuilder(1024)
        sb.append("<div class=\"row sw")
            .append(if (row.hidden) " stub" else if (row.target) " tgt" else "")
            .append("\" id=\"").append(domId).append("\" data-row")
        if (!row.hidden) sb.append(" data-inert data-act=\"").append(DefAction.TARGET).append('"')
        sb.append("><div class=\"swt\"><div class=\"swl\" lang=\"").append(lang).append("\">")
            .append("<span class=\"sww\" data-hold=\"").append(DefAction.COPY_WORD).append("\">")
            .append(htmlEscape(row.word)).append("</span>")
        if (!row.hidden) {
            sheetReading(row)?.let { kana ->
                sb.append("<span class=\"swr\" data-hold=\"").append(DefAction.copyReading(0)).append("\">")
                    .append(PitchAccentHtml.pitchAccentHtml(kana, row.pitch).ifEmpty { htmlEscape(kana) })
                    .append("</span>")
            }
            if (row.stars.isNotEmpty()) {
                sb.append("<span class=\"sws\">").append(htmlEscape(row.stars)).append("</span>")
            }
        }
        sb.append("</div>")
        val (eye, eyeLabel) = if (row.hidden) {
            R.drawable.ic_visibility_off to R.string.hidden_word_show_content_description
        } else {
            R.drawable.ic_visibility to R.string.hidden_word_hide_content_description
        }
        sb.append("<button type=\"button\" class=\"swe\" data-act=\"").append(DefAction.TRAILING)
            .append("\" aria-label=\"").append(htmlEscape(ctx.getString(eyeLabel))).append("\">")
            .append(icon(ctx, eye)).append("</button></div>")
        if (row.hidden) return sb.append("</div>").toString()

        row.audio?.let { appendAudioRow(ctx, sb, it) }

        // The body previews the dictionary that leads the word's definitions
        // on the card. The built-in one leads when the user's order puts it
        // above every imported dictionary that has the word: the body is
        // then the meaning's first line, which is its first sense, and not
        // the imported dictionaries' markup under a word whose card opens
        // with another dictionary's definition.
        val builtInLeads = row.importedGroups.firstOrNull()?.belowBuiltIn == true && row.meaning.isNotBlank()
        val styled = !builtInLeads &&
            row.importedGroups.any { g -> g.senses.any { it.scRowid?.let(structured::containsKey) == true } }
        if (styled) {
            sb.append("<div class=\"swd\">")
                .append(
                    DefinitionsDocument.contentHtml(
                        WordDefinitionData(
                            word = row.word, reading = null, senses = emptyList(), freqScore = 0, isCommon = false,
                            importedGroups = row.importedGroups,
                        ),
                        structured,
                        localizePos = { it.joinToString(" \u00b7 ") },
                    ),
                )
                .append("</div>")
        } else if (row.meaning.isNotBlank()) {
            sb.append("<div class=\"swd swm\">")
                .append(htmlEscape(row.meaning.lines().firstOrNull { it.isNotBlank() } ?: row.meaning))
                .append("</div>")
        }
        return sb.append("</div>").toString()
    }

    /**
     * A target's audio row: the preview control (a ringed speaker, a spinner
     * while its audio loads, a pause while it plays), the pill naming the
     * audio source, the row's title and its switch. The whole row is the
     * switch; the preview and the pill are their own targets inside it. The
     * preview is lit while it is busy or the switch is on, the pill and the
     * title while the switch is on.
     */
    private fun appendAudioRow(ctx: Context, sb: StringBuilder, audio: DefRow.Audio) {
        val busy = audio.play != DefRow.Play.IDLE
        sb.append("<div class=\"au").append(if (audio.on) " on" else "")
            .append("\" data-act=\"").append(DefAction.AUDIO)
            .append("\" role=\"switch\" aria-checked=\"").append(audio.on).append("\">")
        sb.append("<button type=\"button\" class=\"auc").append(if (audio.on || busy) " lit" else "")
            .append("\" data-act=\"").append(DefAction.SPEAK).append("\" aria-label=\"")
            .append(htmlEscape(ctx.getString(R.string.anki_audio_preview_content_description)))
            .append("\"><span class=\"aur\">")
        sb.append(
            when (audio.play) {
                DefRow.Play.IDLE -> icon(ctx, R.drawable.ic_lens_speak)
                DefRow.Play.LOADING -> "<span class=\"spin\"></span>"
                DefRow.Play.PLAYING -> icon(ctx, R.drawable.ic_pause)
            },
        )
        sb.append("</span></button>")
        sb.append("<button type=\"button\" class=\"aup\" data-act=\"").append(DefAction.SOURCE)
            .append("\"><span>").append(htmlEscape(audio.source)).append("</span></button>")
        sb.append("<span class=\"aut\">")
            .append(htmlEscape(ctx.getString(R.string.anki_word_audio_row_title)))
            .append("</span><span class=\"tog\"></span></div>")
    }

    /**
     * The imported block of a word's page. With structured content it is the
     * dictionaries' own markup through the one sense loop, headers as the
     * dictionaries wrote them. With none (plain-text dictionaries, or their
     * styling switched off) each definition reads as a sense of the page:
     * the dictionary's name and the part of speech as its eyebrow, with a
     * hairline between them. Under a curation the removed definitions are
     * left out, a dictionary's name rides its first KEPT definition (so
     * removing the one that carried it hands it on), and each kept one
     * carries its ✕.
     */
    private fun imported(ctx: Context, row: DefRow.Imported, domId: String, structured: Map<Long, String>): String {
        val sheet = if (row.look == DefRow.SenseLook.SHEET) " sheet" else ""
        val removeLabel = ctx.getString(R.string.anki_word_remove_content_description)
        val styled = row.groups.any { g -> g.senses.any { s -> s.scRowid?.let { it in structured } == true } }
        // A tap on the text is reported only where the host asked for it,
        // and never under a curation.
        val wordTaps = row.words && row.curation == null
        val words = if (wordTaps) " data-words" else ""
        if (styled) {
            return "<div class=\"row impf$sheet\" id=\"$domId\" data-row$words>" +
                DefinitionsDocument.contentHtml(
                    WordDefinitionData(
                        word = "", reading = null, senses = emptyList(), freqScore = 0, isCommon = false,
                        importedGroups = row.groups,
                    ),
                    structured,
                    localizePos = { it.joinToString(" \u00b7 ") },
                    importedCuration = row.curation?.let {
                        DefinitionsDocument.ImportedCuration(it.removed, it.removable, removeLabel, it.base)
                    },
                    references = row.links && row.curation == null,
                    wordTaps = wordTaps,
                ) + "</div>"
        }
        val sb = StringBuilder(512)
        sb.append("<div class=\"row impl\" id=\"").append(domId).append("\" data-row").append(words).append('>')
        var flat = row.curation?.base ?: 0
        for (group in row.groups) {
            var labelled = false
            for (sense in group.senses) {
                val index = flat++
                if (row.curation?.removed?.contains(index) == true) continue
                val eyebrow = buildList {
                    if (!labelled) add(group.source)
                    if (sense.pos.isNotBlank()) add(sense.pos)
                }.joinToString(" \u00b7 ").uppercase(Locale.ROOT)
                labelled = true
                sb.append("<div class=\"sense").append(sheet).append('"')
                // Whose text this is, for a tap on it (the styled block
                // names its dictionary on its scope).
                if (wordTaps && group.dictId.isNotEmpty()) {
                    sb.append(" data-dict=\"").append(htmlEscape(group.dictId)).append('"')
                }
                sb.append('>')
                appendSense(
                    sb, null, eyebrow,
                    group.accentColor.takeIf { row.look == DefRow.SenseLook.PAGE },
                    sense.definition, null, emptyList(), removeLabel,
                    removeAct = if (row.curation?.removable == true) DefAction.removeItem(index) else null,
                )
                sb.append("</div>")
            }
        }
        return sb.append("</div>").toString()
    }

    private fun sense(ctx: Context, row: DefRow.Sense, domId: String, sourceLang: String): String {
        val sb = StringBuilder(512)
        sb.append("<div class=\"row sense")
            .append(if (row.look == DefRow.SenseLook.SHEET) " sheet" else "")
            .append(if (row.number != null) " num" else "")
            .append("\" id=\"").append(domId).append("\" data-row")
            .append(if (row.words) " data-words" else "").append('>')
        appendSense(
            sb, row.number, row.pos, row.posColor, row.gloss, row.misc, row.examples,
            ctx.getString(R.string.anki_word_remove_content_description),
            removeAct = if (row.removable) DefAction.REMOVE else null,
            exampleLang = sourceLang.takeIf { row.words && it.isNotEmpty() },
        )
        return sb.append("</div>").toString()
    }

    /** What a sense holds: the number column, then the eyebrow, the gloss,
     *  the register note and each example behind its rail, then the ✕ that
     *  removes it ([removeAct], null for none). An example's own ✕ sits
     *  beside it. [exampleLang] marks each example's sentence as written in
     *  that language (`data-lang`, which changes nothing of how it draws):
     *  what tells a tap on it from a tap on the gloss. */
    private fun appendSense(
        sb: StringBuilder,
        number: Int?,
        pos: String,
        posColor: Int?,
        gloss: String,
        misc: String?,
        examples: List<DefRow.Example>,
        removeLabel: String,
        removeAct: String?,
        exampleLang: String? = null,
    ) {
        val exampleOpen = if (exampleLang == null) {
            "<div class=\"ex\"><div class=\"exi\"><div class=\"exs\">"
        } else {
            "<div class=\"ex\"><div class=\"exi\"><div class=\"exs\" data-lang=\"" + htmlEscape(exampleLang) + "\">"
        }
        number?.let {
            sb.append("<div class=\"sn\">").append(String.format(Locale.getDefault(), "%d", it)).append("</div>")
        }
        sb.append("<div class=\"sb\">")
        if (pos.isNotEmpty()) {
            sb.append("<div class=\"sp\"")
            posColor?.let { sb.append(" style=\"color:").append(DefinitionsDocument.cssHex(it)).append('"') }
            sb.append('>').append(htmlEscape(pos)).append("</div>")
        }
        sb.append("<div class=\"sg\">").append(htmlEscape(gloss)).append("</div>")
        misc?.let { sb.append("<div class=\"sm\">").append(htmlEscape(it)).append("</div>") }
        for (ex in examples) {
            sb.append(exampleOpen).append(htmlEscape(ex.text)).append("</div>")
            if (ex.translation.isNotBlank()) {
                sb.append("<div class=\"ext").append(if (ex.italic) " it" else "").append("\">")
                    .append(htmlEscape(ex.translation)).append("</div>")
            }
            sb.append("</div>")
            ex.removeIndex?.let { appendRemove(sb, DefAction.removeItem(it), removeLabel) }
            sb.append("</div>")
        }
        sb.append("</div>")
        removeAct?.let { appendRemove(sb, it, removeLabel) }
    }

    private fun appendRemove(sb: StringBuilder, act: String, label: String) {
        sb.append("<button type=\"button\" class=\"sx\" data-act=\"").append(act)
            .append("\" aria-label=\"").append(htmlEscape(label)).append("\">\u2715</button>")
    }

    private fun more(row: DefRow.More, domId: String): String {
        val sb = StringBuilder()
        sb.append("<div class=\"row more\" id=\"").append(domId).append("\" data-row data-act=\"")
            .append(DefAction.MORE).append("\" role=\"button\">")
        return sb.append(htmlEscape(row.text)).append("</div>").toString()
    }

    private fun word(
        ctx: Context,
        row: DefRow.Word,
        domId: String,
        structured: Map<Long, String>,
        sourceLang: String,
    ): String {
        val d = row.data
        val stub = row.trailing == DefRow.Trailing.SHOW
        val readings = readings(row)
        val opensRow = row.opens && !row.tabs

        val sb = StringBuilder(1024)
        val tabsOwner = row.tabs && row.ownsTabs
        sb.append("<div class=\"row cell").append(if (stub) " stub" else "")
            .append("\" id=\"").append(domId).append("\" data-row")
        if (tabsOwner) {
            val avail = ArrayList<String>(4)
            avail += "defs"
            if (row.showCharsTab) avail += "chars"
            if (row.showConjTab) avail += "gram"
            if (row.showSentenceTab) avail += "sent"
            sb.append(" data-tabs-owner data-tabs=\"").append(avail.joinToString(" ")).append("\"")
        }
        if (!row.full) sb.append(" data-inert")
        if (row.words) sb.append(" data-words")
        if (opensRow) sb.append(" data-act=\"").append(DefAction.OPEN).append('"')
        sb.append("><div class=\"head").append(if (opensRow) " op" else "")
            .append("\"><div class=\"title\" lang=\"").append(htmlEscape(sourceLang)).append("\">")
        sb.append("<span class=\"w\" data-hold=\"").append(DefAction.COPY_WORD).append("\">")
        // Chinese: when the optional pinyin-in-definitions toggle is on, the
        // headword itself carries per-hanzi ruby (the reading drawn with the
        // word wins over any single-character default). Japanese keeps its
        // pitch-accent contour.
        val zhPinyin = sourceLang.lowercase().startsWith("zh") &&
            runCatching { Prefs(ctx).showPinyinInDefinitions }.getOrDefault(false)
        val zhRow = readings.drawn.firstOrNull { it.written == null || it.written == d.word }
            ?: readings.drawn.firstOrNull()
        val zhReading = zhRow?.reading?.takeIf { it.isNotBlank() }
            ?: d.reading?.takeIf { it.isNotBlank() }
            ?: readings.drawn.firstOrNull()?.reading
        val headHtml = if (zhPinyin && !zhReading.isNullOrBlank() && d.word.any { it in '\u4e00'..'\u9fff' || it in '\u3400'..'\u4dbf' }) {
            com.huabi.lens.language.PinyinRuby.rubyHtml(d.word, zhReading, rubyClass = "zh-py", rtClass = "zh-rt")
        } else {
            PitchAccentHtml.pitchAccentHtml(d.word, readings.titlePitch).ifEmpty { htmlEscape(d.word) }
        }
        sb.append(headHtml).append("</span>")
        if (readings.drawn.size == 1) appendReading(sb, readings.drawn[0], 0, bold = false)
        sb.append("</div>")

        val acts = StringBuilder()
        row.explain?.let { explain ->
            if (stub) {
                acts.append("<span class=\"act explain ghost\"></span>")
            } else {
                val label = ctx.getString(R.string.cd_word_explain)
                acts.append("<button class=\"act explain").append(if (explain.answer != null) " on" else "")
                    .append("\" data-act=\"").append(DefAction.EXPLAIN)
                    .append("\" aria-label=\"").append(htmlEscape(label))
                    .append("\">")
                if (explain.busy) acts.append("<span class=\"spin\"></span>")
                else acts.append(icon(ctx, R.drawable.ic_ai_info))
                acts.append("</button>")
            }
        }
        if (!stub && row.tabs && !row.sentence.isNullOrBlank()) {
            val label = ctx.getString(R.string.word_grammar_sentence_title)
            acts.append("<button class=\"act sentence\" data-act=\"").append(DefAction.SENTENCE)
                .append("\" title=\"").append(htmlEscape(label))
                .append("\" aria-label=\"").append(htmlEscape(label))
                .append("\" aria-expanded=\"false\">")
                .append(icon(ctx, R.drawable.ic_subtitles)).append("</button>")
        }
        row.speak?.let { speak ->
            if (stub) {
                acts.append("<span class=\"act speak ghost\"></span>")
            } else {
                val label = ctx.getString(R.string.word_speak_cd)
                acts.append("<button class=\"act speak\" aria-label=\"").append(htmlEscape(label))
                    .append("\" data-act=\"").append(DefAction.SPEAK).append("\">")
                if (speak == DefRow.Speak.LOADING) acts.append("<span class=\"spin\"></span>")
                else acts.append(icon(ctx, R.drawable.ic_lens_speak))
                acts.append("</button>")
            }
        }
        row.trailing?.let { trailing ->
            val (drawable, label) = when (trailing) {
                DefRow.Trailing.ANKI -> R.drawable.ic_card_stack_add to R.string.cd_add_to_anki
                DefRow.Trailing.HIDE -> R.drawable.ic_visibility to R.string.hidden_word_hide_content_description
                DefRow.Trailing.SHOW -> R.drawable.ic_visibility_off to R.string.hidden_word_show_content_description
            }
            acts.append("<button class=\"act\" data-act=\"").append(DefAction.TRAILING).append('"')
            if (row.trailingHolds) acts.append(" data-hold")
            acts.append(" aria-label=\"").append(htmlEscape(ctx.getString(label))).append("\">")
                .append(icon(ctx, drawable)).append("</button>")
        }
        if (acts.isNotEmpty()) sb.append("<div class=\"acts\">").append(acts).append("</div>")
        if (opensRow) {
            sb.append("<span class=\"act chev\">").append(icon(ctx, R.drawable.ic_chevron_right)).append("</span>")
        }
        sb.append("</div>")
        if (stub) return sb.append("</div>").toString()

        // An explain answer belongs to the word, not to one tab: with tabs
        // it sits above both panes so switching tabs never hides it.
        if (row.tabs) {
            val shared = StringBuilder()
            row.explain?.answer?.let { appendExplainAnswer(ctx, shared, it) }
            if (shared.isNotEmpty()) {
                sb.append("<div class=\"shared-part\">").append(shared).append("</div>")
            }
        }

        // Definitions tab content.
        sb.append("<div class=\"defs-part\">")
        if (readings.drawn.size > 1) {
            sb.append("<div class=\"rds\" lang=\"").append(htmlEscape(sourceLang)).append("\">")
            readings.drawn.forEachIndexed { n, reading -> appendReading(sb, reading, n, bold = reading.bolded) }
            sb.append("</div>")
        }
        if (d.inflectedForms.isNotEmpty()) {
            val (shown, overflow) = capInflectionForms(d.inflectedForms)
            val lines = shown.map { InflectionChain.format(ctx, it) } +
                listOfNotNull(ctx.getString(R.string.inflection_more, overflow).takeIf { overflow > 0 })
            sb.append("<div class=\"infl\">")
                .append(lines.joinToString("<br>") { htmlEscape(it) }).append("</div>")
        }
        if (!row.tabs) row.explain?.answer?.let { appendExplainAnswer(ctx, sb, it) }

        val body = body(ctx, row, structured, sourceLang)
        if (body.isNotEmpty()) sb.append("<div class=\"body\">").append(body).append("</div>")

        // With tabs the row itself never navigates away; this explicit button
        // is the one deliberate exit to the full entry page.
        sb.append(openFullButton(ctx, row))
        sb.append("</div>")

        // Kanji / Hanzi tab (only when the word really has characters) or the
        // composition strip under the definitions on non-tabbed lists.
        val showChars = if (row.tabs) tabsOwner && row.showCharsTab && d.characters.isNotEmpty()
            else d.characters.isNotEmpty() && !row.compact
        if (row.trailing != DefRow.Trailing.SHOW && showChars) {
            sb.append("<div class=\"chars-part\">")
            if (tabsOwner) sb.append(tabTopRow(ctx, row))
            appendCharacters(ctx, sb, row, sourceLang)
            sb.append(openFullButton(ctx, row))
            sb.append("</div>")
        }

        if (tabsOwner) {
            // The primary row of the lens card honours the per-word tab
            // capabilities; dead tabs are never left blank.
            if (row.showConjTab && sourceLang.equals("ja", ignoreCase = true)) {
                sb.append(grammarTabHtml(ctx, row, d))
            }
            if (row.showSentenceTab) {
                sb.append(sentenceTabHtml(ctx, row, d, sourceLang))
            }
        } else if (!row.tabs && !row.compact) {
            // Non-tabbed word lists keep their existing inline grammar block
            // for Japanese; other languages have none, so draw no empty pane.
            // Compact word-page cells (Words / Other matches) stay short: the
            // full grammar card belongs to the word's own page.
            if (sourceLang.equals("ja", ignoreCase = true)) {
                sb.append(grammarTabHtml(ctx, row, d))
            }
        }
        // Secondary rows of a split definitions body render definitions only:
        // no duplicate sentence/grammar/character panes.
        return sb.append("</div>").toString()
    }

    /** The one deliberate exit to the full entry page in tabs mode. */
    private fun openFullButton(ctx: Context, row: DefRow.Word): String {
        if (!row.tabs || !row.opens) return ""
        return "<button type=\"button\" class=\"open-full\" data-act=\"" + DefAction.OPEN + "\">" +
            htmlEscape(ctx.getString(R.string.word_open_full_entry)) + " ›</button>"
    }

    /**
     * Conjugation tab: ONLY the grammar / form of the selected word or
     * phrase (never unrelated sentence grammar). A compact word strip, the
     * coloured form chip, form progression, derivations and a short plain
     * note. A split or misread surface gets the single clear "not a standard
     * form" warning instead of speculative analyses.
     */
    private fun grammarTabHtml(ctx: Context, row: DefRow.Word, d: WordDefinitionData): String {
        val sb = StringBuilder(1536)
        val cleanLines = WordPopupContent.grammarLines(ctx, d)
        val base = d.lookupForm.ifBlank { d.word }.trim()
        val surface = d.inflectedForms.firstOrNull {
            val sf = it.surface.trim()
            sf.isNotEmpty() && sf != base && sf != d.word.trim()
        }?.surface?.trim().orEmpty()
        val topWord = d.word.ifBlank { base }
        val topReading = d.reading?.trim()?.takeIf { it.isNotEmpty() && it != topWord }
        // Imported rows carry a dictionary display header in their pos slot,
        // never POS tags: keep that chrome out of the word-class line and
        // the plausibility check.
        val posLabels = d.senses.filterNot { it.imported }.flatMap { it.pos }
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val kinds = posLabels.mapNotNull(WordPopupLogic::classifyPos).toSet()
        val inflected = surface.isNotEmpty() && base.isNotEmpty() && surface != base
        val plausible = !inflected ||
            WordPopupLogic.isPlausibleForm(surface, base, kinds, d.inflectedForms.isNotEmpty())
        val breakdown = if (inflected && plausible) {
            runCatching {
                val safe = d.copy(
                    jitenGrammar = WordPopupLogic.filterJitenCandidates(d.jitenGrammar, base, kinds),
                )
                ConjugationSteps.build(ctx, safe, surface, base)
            }.getOrNull()
        } else null
        val steps = breakdown?.steps.orEmpty().take(6)
        if (cleanLines.isEmpty() && steps.isEmpty() && !inflected) {
            if (!row.tabs) return ""
            return "<div class=\"gram-part\">" + tabTopRow(ctx, row) +
                "<div class=\"conj-note\">" +
                htmlEscape(ctx.getString(R.string.word_popup_grammar_none)) + "</div>" +
                openFullButton(ctx, row) + "</div>"
        }
        sb.append("<div class=\"gram-part\">")
        sb.append(tabTopRow(ctx, row, R.string.word_popup_tab_conjugation))

        // Word / token strip: the current word selected, plus the surface
        // form when the text has an inflected one.
        sb.append("<div class=\"gram-token-strip\">")
        sb.append("<span class=\"gram-token on\" lang=\"ja\">").append(htmlEscape(topWord))
        if (topReading != null) {
            sb.append("<span class=\"gram-token-read\">").append(htmlEscape(topReading)).append("</span>")
        }
        sb.append("</span>")
        if (inflected) {
            sb.append("<span class=\"gram-token\" lang=\"ja\">")
                .append(htmlEscape(surface)).append("</span>")
        }
        sb.append("</div>")

        sb.append("<div class=\"form-section-l\">")
            .append(htmlEscape(ctx.getString(R.string.word_popup_section_what)))
            .append("</div>")

        if (inflected && !plausible) {
            val warn = cleanLines.firstOrNull { it.contains(base) && it.contains(surface) }
                ?: ctx.getString(R.string.word_popup_not_standard_form, surface, base)
            sb.append("<div class=\"form-chip warn\" lang=\"ja\">").append(htmlEscape(surface)).append("</div>")
            sb.append("<div class=\"form-warn\"><b>")
                .append(htmlEscape(ctx.getString(R.string.word_popup_not_standard_title)))
                .append("</b><span>").append(htmlEscape(warn)).append("</span></div>")
        } else {
            val formText = if (inflected) surface else base.ifEmpty { topWord }
            sb.append("<div class=\"form-head\"><span class=\"form-chip\" lang=\"ja\">")
                .append(htmlEscape(formText)).append("</span>")
            if (inflected && base.isNotEmpty()) {
                sb.append("<span class=\"form-base\"><span class=\"form-base-l\">")
                    .append(htmlEscape(ctx.getString(R.string.word_popup_dictionary_form))).append("</span> ")
                    .append(htmlEscape(base)).append("</span>")
            }
            sb.append("</div>")
            if (posLabels.isNotEmpty()) {
                sb.append("<div class=\"word-state-pill\">")
                    .append(htmlEscape(ctx.getString(R.string.word_popup_word_class, ctx.localizePos(posLabels))))
                    .append("</div>")
            }
            if (inflected) {
                val progression = ArrayList<String>()
                if (base.isNotEmpty()) progression += base
                for (step in steps) {
                    val f = step.form.trim()
                    if (f.isNotEmpty() && progression.lastOrNull() != f) progression += f
                }
                if (progression.lastOrNull() != surface) progression += surface
                val shown = progression.take(6)
                sb.append("<div class=\"form-section-l\">")
                    .append(htmlEscape(ctx.getString(R.string.word_popup_form_progression)))
                    .append("</div><div class=\"form-prog\">")
                shown.forEachIndexed { i, form ->
                    if (i > 0) sb.append("<span class=\"form-arrow\">\u2192</span>")
                    val on = i == shown.lastIndex
                    sb.append("<span class=\"form-step").append(if (on) " on" else "")
                        .append("\" lang=\"ja\">").append(htmlEscape(form)).append("</span>")
                }
                sb.append("</div>")
                if (steps.isNotEmpty()) {
                    sb.append("<div class=\"form-section-l\">")
                        .append(htmlEscape(ctx.getString(R.string.word_popup_derivations)))
                        .append("</div><div class=\"form-hint\">")
                        .append(htmlEscape(ctx.getString(R.string.word_popup_tap_details)))
                        .append("</div><div class=\"deriv-list\">")
                    val dictLabel = ctx.getString(R.string.word_popup_dictionary_form)
                    val seenDeriv = HashSet<String>()
                    for (step in steps) {
                        val title = step.title.trim()
                        if (title.isEmpty() || !seenDeriv.add(title)) continue
                        // Tappable row: opens the rule note / formation for
                        // this build step.
                        sb.append("<details class=\"deriv-row\"><summary><span class=\"deriv-from\">")
                            .append(htmlEscape(dictLabel)).append("</span><span class=\"deriv-arrow\">\u2192</span>")
                            .append("<span class=\"deriv-to\">").append(htmlEscape(title))
                        val f = step.form.trim()
                        if (f.isNotEmpty()) sb.append(" (").append(htmlEscape(f)).append(")")
                        sb.append("</span></summary><div class=\"deriv-note\">")
                        if (step.note.isNotBlank()) {
                            sb.append(htmlEscape(step.note.trim()))
                        } else {
                            sb.append(htmlEscape(ctx.getString(R.string.word_popup_piece_note)))
                        }
                        sb.append("</div></details>")
                    }
                    sb.append("</div>")
                    val notes = steps.mapNotNull { it.note.trim().takeIf { n -> n.isNotEmpty() } }
                        .distinct().take(2)
                    val why = if (notes.isNotEmpty()) notes else cleanLines
                    if (why.isNotEmpty()) {
                        sb.append("<div class=\"form-section-l\">")
                            .append(htmlEscape(ctx.getString(R.string.word_popup_section_why)))
                            .append("</div>")
                        why.forEach { line ->
                            sb.append("<div class=\"form-note\">").append(htmlEscape(line)).append("</div>")
                        }
                    }
                } else if (cleanLines.isNotEmpty()) {
                    sb.append("<div class=\"form-section-l\">")
                        .append(htmlEscape(ctx.getString(R.string.word_popup_section_why)))
                        .append("</div>")
                    cleanLines.forEach { line ->
                        sb.append("<div class=\"form-note\">").append(htmlEscape(line)).append("</div>")
                    }
                }
            } else if (cleanLines.isNotEmpty()) {
                sb.append("<div class=\"form-section-l\">")
                    .append(htmlEscape(ctx.getString(R.string.word_popup_section_why)))
                    .append("</div>")
                cleanLines.forEach { line ->
                    sb.append("<div class=\"form-note\">").append(htmlEscape(line)).append("</div>")
                }
            }
        }
        sb.append(openFullButton(ctx, row))
        sb.append("</div>")
        return sb.toString()
    }

    /**
     * Sentence tab: the sentence the word came from, its translation, a
     * clear piece-by-piece composition model, and sentence/selection-level
     * grammar points. Back returns to Vocabulary/Definitions.
     */
    private fun sentenceTabHtml(
        ctx: Context,
        row: DefRow.Word,
        d: WordDefinitionData,
        sourceLang: String,
    ): String {
        val sentence = row.sentence?.trim().orEmpty()
        val hasSentence = sentence.isNotEmpty()
        val points = d.sentenceGrammar
        if (!hasSentence && points.isEmpty()) return ""
        val langAttr = htmlEscape(sourceLang)
        val targetLang = runCatching { Prefs(ctx).targetLang }.getOrDefault("").ifBlank { "en" }
        val sb = StringBuilder(1536)
        sb.append("<div class=\"sent-part\">")
        sb.append(tabTopRow(ctx, row, R.string.word_popup_tab_sentence))
        // The page's word as it appears in this sentence: word form and form
        // class, so the sentence explanation connects to the selected word.
        if (hasSentence) {
            val baseW = d.lookupForm.ifBlank { d.word }.trim()
            val surfaceW = d.inflectedForms.firstOrNull {
                val sf = it.surface.trim()
                sf.isNotEmpty() && sf != baseW && sf != d.word.trim()
            }?.surface?.trim().orEmpty()
            val formW = surfaceW.ifEmpty { d.word.ifBlank { baseW } }
            sb.append("<div class=\"inline-field\"><div class=\"form-section-l\">")
                .append(htmlEscape(ctx.getString(R.string.word_popup_sentence_word_form)))
                .append("</div><div class=\"gram-token-strip\">")
                .append("<span class=\"gram-token on\" lang=\"").append(langAttr).append("\">")
                .append(htmlEscape(formW))
            d.reading?.trim()?.takeIf { it.isNotEmpty() && it != formW }?.let {
                sb.append("<span class=\"gram-token-read\">").append(htmlEscape(it)).append("</span>")
            }
            sb.append("</span>")
            if (surfaceW.isNotEmpty() && baseW.isNotEmpty() && surfaceW != baseW) {
                sb.append("<span class=\"gram-token\" lang=\"").append(langAttr).append("\">")
                    .append(htmlEscape(baseW)).append("</span>")
            }
            sb.append("</div></div>")
        }
        if (hasSentence) {
            val label = ctx.getString(R.string.word_popup_sentence_title)
            sb.append("<div class=\"grule sentence-card open\">")
                .append("<div class=\"sent-label\">").append(htmlEscape(label)).append("</div>")
                .append("<div class=\"sent-text\" lang=\"").append(langAttr).append("\">")
                .append(htmlEscape(sentence)).append("</div>")
            val tr = d.sentenceTranslation?.trim()?.takeIf { it.isNotEmpty() && it != sentence }
            when {
                tr != null -> {
                    sb.append("<div class=\"sent-tr-wrap\"><div class=\"sent-label\">")
                        .append(htmlEscape(ctx.getString(R.string.word_popup_sentence_translation_label)))
                        .append("</div><div class=\"sent-tr\" lang=\"").append(htmlEscape(targetLang)).append("\">")
                        .append(htmlEscape(tr)).append("</div></div>")
                }
                d.sentenceTranslationLoading -> {
                    sb.append("<div class=\"sent-tr-wrap\"><div class=\"sent-state\">")
                        .append(htmlEscape(ctx.getString(R.string.word_popup_sentence_translating)))
                        .append("</div></div>")
                }
                d.sentenceTranslationUnavailable -> {
                    sb.append("<div class=\"sent-tr-wrap\"><div class=\"sent-state\">")
                        .append(htmlEscape(ctx.getString(R.string.word_popup_sentence_unavailable)))
                        .append("</div>")
                    if (row.tabs) {
                        sb.append("<button type=\"button\" class=\"tr-btn\" data-act=\"")
                            .append(DefAction.TRANSLATE_SENTENCE).append("\">")
                            .append(htmlEscape(ctx.getString(R.string.word_popup_sentence_retry)))
                            .append("</button>")
                    }
                    sb.append("</div>")
                }
                row.tabs -> {
                    sb.append("<div class=\"sent-tr-wrap\"><button type=\"button\" class=\"tr-btn\" data-act=\"")
                        .append(DefAction.TRANSLATE_SENTENCE).append("\">")
                        .append(htmlEscape(ctx.getString(R.string.word_popup_sentence_translate)))
                        .append("</button></div>")
                }
            }
            if (row.tabs) {
                // Only offer copy-translation actions once a translation is
                // actually on the card; before that the only useful copy is
                // the original (the Translate button sits right above).
                val hasTr = tr != null
                sb.append("<div class=\"cp-row\">")
                    .append("<button type=\"button\" class=\"cp-btn\" data-act=\"")
                    .append(DefAction.COPY_SENTENCE_ORIGINAL).append("\">")
                    .append(htmlEscape(ctx.getString(R.string.word_popup_copy_original))).append("</button>")
                if (hasTr) {
                    sb.append("<button type=\"button\" class=\"cp-btn\" data-act=\"")
                        .append(DefAction.COPY_SENTENCE_TRANSLATION).append("\">")
                        .append(htmlEscape(ctx.getString(R.string.word_popup_copy_translation))).append("</button>")
                        .append("<button type=\"button\" class=\"cp-btn\" data-act=\"")
                        .append(DefAction.COPY_SENTENCE_BOTH).append("\">")
                        .append(htmlEscape(ctx.getString(R.string.word_popup_copy_both))).append("</button>")
                }
                sb.append("</div>")
            }
            // Clear composition model across the whole sentence: each
            // clause/phrase is a tappable piece; tapping opens the grammar
            // patterns found in that piece (or a short meaning note).
            val pieces = WordPopupLogic.compositionPieces(sentence)
            if (pieces.isNotEmpty()) {
                sb.append("<div class=\"form-section-row\"><div class=\"form-section-l\">")
                    .append(htmlEscape(ctx.getString(R.string.word_popup_sentence_build)))
                    .append("</div><div class=\"form-hint\">")
                    .append(htmlEscape(ctx.getString(R.string.word_popup_tap_details)))
                    .append("</div></div><div class=\"comp-model\">")
                val ordered = WordPopupLogic.orderGrammarPoints(sentence, points)
                pieces.forEachIndexed { i, pieceInfo ->
                    val piece = pieceInfo.text
                    if (i > 0) sb.append("<span class=\"comp-arrow\">\u2192</span>")
                    val last = i == pieces.lastIndex
                    val inside = ordered.filter { p ->
                        val key = WordPopupLogic.grammarAnchor(p)
                        key.isNotEmpty() && piece.contains(key)
                    }
                    sb.append("<details class=\"comp-piece\" data-hl=\"")
                        .append(htmlEscape(piece))
                        .append("\" data-hl-kind=\"piece\" data-hl-start=\"")
                        .append(pieceInfo.start).append("\" data-hl-len=\"")
                        .append(pieceInfo.end - pieceInfo.start).append("\"><summary class=\"comp-chip")
                        .append(if (last) " verb" else "").append("\" lang=\"").append(langAttr).append("\">")
                        .append(htmlEscape(piece)).append("</summary><div class=\"comp-detail\">")
                    if (inside.isNotEmpty()) {
                        inside.forEach { p ->
                            sb.append("<div class=\"comp-rule\"><b>").append(htmlEscape(p.pattern))
                            if (p.level.isNotBlank()) sb.append(" (").append(htmlEscape(p.level)).append(")")
                            sb.append("</b> ")
                            if (p.meaning.isNotBlank()) sb.append(htmlEscape(p.meaning))
                            sb.append("</div>")
                        }
                    } else {
                        sb.append("<div class=\"comp-note\">")
                            .append(htmlEscape(ctx.getString(R.string.word_popup_piece_note)))
                            .append("</div>")
                    }
                    sb.append("</div></details>")
                }
                sb.append("</div>")
            }
            sb.append("</div>")
        }
        if (points.isNotEmpty()) {
            val labelRes = WordPopupLogic.grammarLabelRes(sentence.takeIf { it.isNotEmpty() })
            sb.append("<div class=\"conj-title\" style=\"margin:12px 2px 2px;\">")
                .append(htmlEscape(ctx.getString(labelRes))).append("</div>")
            sb.append("<div class=\"form-hint\">")
                .append(htmlEscape(ctx.getString(R.string.word_popup_tap_details)))
                .append("</div>")
            val seenPoints = HashSet<String>()
            for (point in WordPopupLogic.orderGrammarPoints(sentence, points)) {
                if (!seenPoints.add(point.id)) continue
                val key = WordPopupLogic.grammarAnchor(point)
                val range = WordPopupLogic.singleRange(sentence, key)
                appendGrammarPointDetails(
                    ctx, sb, point, card = true,
                    hlKey = key,
                    hlStart = range?.first,
                    hlLen = range?.let { it.last - it.first + 1 },
                )
            }
        }
        sb.append(openFullButton(ctx, row))
        sb.append("</div>")
        return sb.toString()
    }

    /** Compact Back chip in the Grammar / Conjugation / Sentence tabs. The
     *  full tab bar already names Vocabulary, so the chip stays small and
     *  sits in one header row instead of spending a 44dp button row. */
    private fun backToDefinitionsButton(ctx: Context): String {
        val label = ctx.getString(R.string.word_popup_tab_vocabulary)
        return "<button type=\"button\" class=\"g-back\" data-act=\"" + DefAction.DEFS_TAB +
            "\" aria-label=\"" + htmlEscape(label) + "\">" +
            "<span aria-hidden=\"true\">\u2039</span> " + htmlEscape(label) + "</button>"
    }

    /** One compact header row for a tab pane: Back chip in tabs mode, pill
     *  in the single-pane card where there is no tab bar to name the pane. */
    private fun tabTopRow(ctx: Context, row: DefRow.Word, pillRes: Int? = null): String {
        if (!row.tabs && pillRes == null) return ""
        val sb = StringBuilder(160)
        sb.append("<div class=\"tab-top\">")
        if (row.tabs) {
            sb.append(backToDefinitionsButton(ctx))
        } else if (pillRes != null) {
            sb.append("<div class=\"gram-pills\"><span class=\"gram-pill on\">")
                .append(htmlEscape(ctx.getString(pillRes)))
                .append("</span></div>")
        }
        sb.append("</div>")
        return sb.toString()
    }

    /** A tappable grammar-rule disclosure with formation, notes, examples. */
    private fun appendGrammarPointDetails(
        ctx: Context,
        sb: StringBuilder,
        point: com.huabi.lens.grammar.GrammarPoint,
        card: Boolean,
        hlKey: String? = null,
        hlStart: Int? = null,
        hlLen: Int? = null,
    ) {
        sb.append("<details class=\"grule").append(if (card) " gp-card" else "").append("\"")
        if (!hlKey.isNullOrBlank()) {
            sb.append(" data-hl=\"").append(htmlEscape(hlKey))
                .append("\" data-hl-kind=\"rule\"")
            if (hlStart != null && hlLen != null && hlLen > 0) {
                sb.append(" data-hl-start=\"").append(hlStart)
                    .append("\" data-hl-len=\"").append(hlLen).append("\"")
            }
        }
        sb.append(">")
            .append("<summary>").append(htmlEscape(point.pattern))
        if (point.level.isNotBlank()) sb.append(" (").append(htmlEscape(point.level)).append(")")
        if (point.meaning.isNotBlank()) {
            sb.append(" · ").append(htmlEscape(point.meaning))
        }
        sb.append("</summary><div class=\"grule-b\">")
        if (point.formation.isNotBlank()) {
            sb.append("<div>")
                .append(htmlEscape(ctx.getString(R.string.grammar_guide_formation, point.formation)))
                .append("</div>")
        }
        if (point.notes.isNotBlank()) {
            sb.append("<div>")
                .append(htmlEscape(ctx.getString(R.string.grammar_guide_notes, point.notes)))
                .append("</div>")
        }
        point.examples.take(2).forEach { ex ->
            val exampleHtml = furiganaToRubyHtml(ex.ja, ex.furigana)
            sb.append("<div class=\"ex")
                .append(if (exampleHtml.contains("<ruby")) " has-ruby" else "")
                .append("\"><span lang=\"").append(htmlEscape(point.langTag)).append("\">")
                .append(exampleHtml)
                .append("</span>")
            if (ex.en.isNotBlank()) {
                sb.append("<br><span class=\"ex-en\">").append(htmlEscape(ex.en)).append("</span>")
            }
            sb.append("</div>")
        }
        sb.append("</div></details>")
    }

    /** Render an example's `{base|reading}` furigana markup as inline ruby. */
    private fun furiganaToRubyHtml(ja: String, furigana: String): String {
        val source = furigana.takeIf { it.isNotBlank() } ?: ja
        return FuriganaHtml.rubyHtml(source)
    }

    private const val CHARACTER_REF_BASE = 900

    /**
     * The kanji / hanzi composition strip: each ideograph as a small tile
     * with its core meanings and readings. Where the host follows definition
     * references ([DefRow.Word.full], the compact lens), tapping a tile
     * reports a reference to that character, which looks up its own
     * definitions. Other lists draw the same strip as passive information.
     */
    private fun appendCharacters(
        ctx: Context,
        sb: StringBuilder,
        row: DefRow.Word,
        sourceLang: String,
    ) {
        val d = row.data
        if (d.characters.isEmpty() || row.trailing == DefRow.Trailing.SHOW) return
        val isKanji = d.characters.firstOrNull() is com.huabi.lens.model.KanjiDetail
        val title = ctx.getString(
            if (isKanji) R.string.word_detail_group_kanji else R.string.word_detail_group_hanzi
        )
        sb.append("<div class=\"chars\"><div class=\"chars-h\">").append(htmlEscape(title)).append("</div>")
        sb.append("<div class=\"chars-wrap\">")
        d.characters.forEachIndexed { i, detail ->
            val blocks = characterBlocks(detail)
            val allMeanings = blocks.flatMap { it.meanings }.joinToString(", ")
            val tap = row.full && allMeanings.isNotEmpty()
            val literal = detail.literal.toString()
            if (tap) {
                sb.append("<button type=\"button\" class=\"ch tap\" data-act=\"")
                    .append(DefAction.reference(CHARACTER_REF_BASE + i, literal, null))
                    .append("\" aria-label=\"").append(htmlEscape(literal)).append("\">")
            } else {
                sb.append("<div class=\"ch\">")
            }
            sb.append("<span class=\"ch-lit\" lang=\"").append(htmlEscape(sourceLang)).append("\">")
                .append(htmlEscape(literal)).append("</span>")
            sb.append("<span class=\"ch-info\">")
            blocks.forEachIndexed { bi, block ->
                val meanings = block.meanings.joinToString(", ")
                if (meanings.isNotEmpty()) {
                    sb.append(if (bi == 0) "<span class=\"ch-m\">" else "<span class=\"ch-m ch-m-2\">")
                        .append(htmlEscape(meanings)).append("</span>")
                }
                for ((kind, value) in block.readingLines) {
                    if (value.isBlank()) continue
                    sb.append("<span class=\"ch-r\"><b>")
                        .append(htmlEscape(kind.uppercase(Locale.ROOT))).append(":</b> ")
                        .append(htmlEscape(value)).append("</span>")
                }
            }
            val meta = characterMeta(ctx, detail)
            if (meta.isNotEmpty()) {
                sb.append("<span class=\"ch-meta\">").append(htmlEscape(meta)).append("</span>")
            }
            sb.append("</span>")
            sb.append(if (tap) "</button>" else "</div>")
        }
        sb.append("</div></div>")
    }

    /** Compact character facts under its readings: JLPT, grade, strokes,
     *  commonness. Localized with the popup strings. */
    private fun characterMeta(ctx: Context, detail: CharacterDetail): String {
        val parts = ArrayList<String>()
        when (detail) {
            is com.huabi.lens.model.KanjiDetail -> {
                if (detail.jlpt in 1..5) parts += ctx.getString(R.string.word_popup_char_jlpt, detail.jlpt)
                if (detail.grade in 1..6) {
                    parts += ctx.getString(R.string.word_popup_char_joyo)
                    parts += ctx.getString(R.string.word_popup_char_grade, detail.grade)
                }
                if (detail.strokeCount > 0) parts += ctx.getString(R.string.word_popup_char_strokes, detail.strokeCount)
            }
            is com.huabi.lens.model.HanziDetail -> {
                if (detail.isCommon) parts += ctx.getString(R.string.word_popup_char_common)
                if (detail.freqScore > 0) parts += "\u2605".repeat(detail.freqScore.coerceAtMost(5))
            }
        }
        return parts.joinToString(" \u00b7 ")
    }

    /**
     * The definitions under a word's header: the warning label and the meta
     * chips, then the word's dictionaries in the user's order, the imported
     * ones and the pack's own senses where that order puts the built-in
     * dictionary ([DefinitionsDocument.contentHtml]), or the row's
     * placeholder when the word has none of either. Every
     * dictionary's definitions are drawn in full, in a list's row as in the
     * lens's, each dictionary under its title, and a dictionary the user has
     * shut in this row ([DefRow.Word.shutDictionaries]) is its title alone:
     * that, and no cap, is what keeps one long entry from out-sizing a list.
     * Where the row draws an imported dictionary, the pack's own senses are
     * one more dictionary under a title of their own; alone they have none,
     * and are drawn whatever the row was told is shut.
     */
    private fun body(
        ctx: Context,
        row: DefRow.Word,
        structured: Map<Long, String>,
        sourceLang: String,
    ): String {
        val d = row.data
        val localize: (List<String>) -> String = { ctx.localizePos(it) }
        val none = WordDefinitionData(word = "", reading = null, senses = emptyList(), freqScore = 0, isCommon = false)
        val sb = StringBuilder()
        val chips = styledMetaChips(ctx, d).toMutableList()
        if (d.word.isNotBlank()) {
            val appCtx = ctx.applicationContext
            val surfaceKeys = d.inflectedForms.map { it.surface }.toTypedArray()
            val candidates = arrayOf(d.lookupForm, d.word, d.reading.orEmpty()) + surfaceKeys
            val local = runCatching {
                val states = WordKnowledgeStore.statusMap(appCtx, LocalWordStates.langFor(sourceLang))
                LocalWordStates.statusFor(states, *candidates)
            }.getOrDefault(KnowledgeStatus.NEW)
            if (local != KnowledgeStatus.NEW) {
                val label = ctx.getString(
                    R.string.word_state_chip_local,
                    ctx.getString(LocalWordStates.labelRes(local)),
                )
                chips.add(DefinitionsDocument.MetaChip(label, DefinitionsDocument.MetaChip.Kind.NEUTRAL))
            } else {
                val slukaLang = SlukaStore.langFor(sourceLang)
                val status = runCatching {
                    SlukaStore.statusFor(appCtx, slukaLang, *candidates)
                }.getOrDefault(0)
                SlukaStore.statusLabel(ctx, status)?.let { label ->
                    chips.add(DefinitionsDocument.MetaChip(label, DefinitionsDocument.MetaChip.Kind.NEUTRAL))
                }
            }
        }
        if (chips.isNotEmpty() || !row.label.isNullOrBlank()) {
            sb.append(DefinitionsDocument.contentHtml(none, emptyMap(), localize, metaChips = chips, label = row.label))
        }
        // Every dictionary in ONE call: the order is its to draw, and a
        // dictionary's links are numbered over the call.
        val compactData = if (row.compact) {
            // A compact cell previews at most two built-in senses and one
            // sense from the top imported dictionary group; the full page
            // carries the rest.
            d.copy(
                senses = if (d.importedGroups.isEmpty()) d.senses.take(2)
                    else d.senses.filterNot { it.imported }.take(2),
                importedGroups = d.importedGroups
                    .map { group -> group.copy(senses = group.senses.take(1)) }
                    .take(1),
            )
        } else d
        sb.append(
            DefinitionsDocument.contentHtml(
                none.copy(senses = compactData.senses, importedGroups = compactData.importedGroups),
                structured, localize,
                showMisc = true, renderMisc = { ctx.renderMiscText(it) },
                collapse = if (row.compact) null else DefinitionsDocument.ImportedCollapse(
                    row.shutDictionaries,
                    arrow = VectorDrawableSvg.svg(ctx.resources, R.drawable.ic_chevron_right, "dict-a"),
                    ownTitle = ctx.getString(R.string.dictionary_title_builtin),
                ),
                // A link opens its word as the row opens its own:
                // live where the row's links are and the row opens.
                references = row.full && row.opens,
                // A flat imported definition names its dictionary so a tap
                // on its text is gated by that dictionary's declared target
                // language, as a structured glossary's scope already is.
                wordTaps = row.words,
            ),
        )
        if (d.senses.none { !it.imported } && d.importedGroups.none { it.senses.isNotEmpty() } && row.emptyText != null) {
            sb.append("<div class=\"empty\">").append(htmlEscape(row.emptyText)).append("</div>")
        }
        return sb.toString()
    }

    /**
     * What came of a row's explain question ([DefRow.Answer]), between the
     * row's head and its definitions: there only once the user asked, and
     * put away by its own ✕. The title line with the ✕ at its end, the
     * text, the footer under an answer, Try again after a failure, and a
     * hairline (the block's own) where the definitions begin.
     */
    private fun appendExplainAnswer(ctx: Context, sb: StringBuilder, answer: DefRow.Answer) {
        sb.append("<div class=\"xp\"><div class=\"xp-h\"><span class=\"xp-t\">")
            .append(htmlEscape(answer.title)).append("</span>")
            .append("<button type=\"button\" class=\"xp-x\" data-act=\"").append(DefAction.EXPLAIN_CLOSE)
            .append("\" aria-label=\"").append(htmlEscape(ctx.getString(R.string.cd_ask_close))).append("\">")
            .append(icon(ctx, R.drawable.ic_close)).append("</button></div>")
        sb.append("<div class=\"xp-a").append(if (answer.muted) " mu" else "").append("\">")
            .append(htmlEscape(answer.text)).append("</div>")
        answer.footer?.let { sb.append("<div class=\"xp-f\">").append(htmlEscape(it)).append("</div>") }
        if (answer.retry) {
            sb.append("<button type=\"button\" class=\"xp-r\" data-act=\"").append(DefAction.EXPLAIN_RETRY)
                .append("\">").append(htmlEscape(ctx.getString(R.string.ask_retry))).append("</button>")
        }
        sb.append("</div>")
    }

    /** Reading number [n] of the readings its row draws ([Readings.drawn]). */
    private fun appendReading(sb: StringBuilder, row: ReadingRow, n: Int, bold: Boolean) {
        sb.append("<span class=\"rd").append(if (bold) " b" else "")
            .append("\" data-hold=\"").append(DefAction.copyReading(n)).append("\">")
            .append(PitchAccentHtml.pitchAccentHtml(row.reading, row.pitch).ifEmpty { htmlEscape(row.reading) })
            .append("</span>")
    }

    private fun icon(ctx: Context, drawable: Int): String =
        VectorDrawableSvg.svg(ctx.resources, drawable, "ic")
}
