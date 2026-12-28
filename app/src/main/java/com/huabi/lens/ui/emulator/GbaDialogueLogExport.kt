package com.huabi.lens.ui.emulator

/**
 * Pure text exporters for the emulator dialogue log. Keeps Japanese, Korean,
 * Chinese and Thai source text and translations verbatim; nothing here touches
 * Android so the formats are covered by plain JVM tests.
 */
object GbaDialogueLogExport {

    /** Human-readable share text for one game's log. Empty list -> empty string. */
    fun toPlainText(entries: List<GbaDialogLogEntry>, gameTitle: String = ""): String {
        if (entries.isEmpty()) return ""
        val out = StringBuilder()
        val title = oneLine(gameTitle)
        if (title.isNotEmpty()) out.append(title).append(" - ")
        out.append("Dialogue log\n\n")
        entries.forEachIndexed { index, entry ->
            val number = index + 1
            val language = oneLine(entry.languageLabel).ifEmpty {
                oneLine(entry.languageCode).uppercase()
            }
            out.append(number).append(". ")
            if (language.isNotEmpty()) out.append("[").append(language).append("] ")
            out.append("\n")
            out.append(entry.sourceText.trim().ifEmpty { entry.studyText.trim() }).append("\n")
            val translation = entry.translation?.trim().orEmpty()
            if (translation.isNotEmpty()) {
                out.append("Translation: ").append(translation).append("\n")
            }
            val words = wordsSummary(entry)
            if (words.isNotEmpty()) out.append("Words: ").append(words).append("\n")
            val grammar = grammarSummary(entry)
            if (grammar.isNotEmpty()) out.append("Grammar: ").append(grammar).append("\n")
            if (index < entries.lastIndex) out.append("\n")
        }
        return out.toString().trimEnd() + "\n"
    }

    /**
     * Tab-separated table with a header row: number, language, source,
     * translation, words and grammar. Tabs, newlines and backslashes inside
     * cells are escaped so every entry stays one table row.
     */
    fun toTsv(entries: List<GbaDialogLogEntry>): String {
        if (entries.isEmpty()) return ""
        val out = StringBuilder()
        out.append("#\tLanguage\tSource\tTranslation\tWords\tGrammar\n")
        entries.forEachIndexed { index, entry ->
            out.append(index + 1).append('\t')
                .append(cell(entry.languageLabel.ifBlank { entry.languageCode })).append('\t')
                .append(cell(entry.sourceText.trim().ifEmpty { entry.studyText.trim() })).append('\t')
                .append(cell(entry.translation.orEmpty())).append('\t')
                .append(cell(wordsSummary(entry))).append('\t')
                .append(cell(grammarSummary(entry))).append('\n')
        }
        return out.toString()
    }

    private fun wordsSummary(entry: GbaDialogLogEntry): String =
        entry.words.joinToString("; ") { word ->
            val surface = oneLine(word.surface).ifEmpty { oneLine(word.lookupForm) }
            val reading = oneLine(word.reading)
            val head = if (reading.isNotEmpty() && reading != surface) {
                "$surface ($reading)"
            } else {
                surface
            }
            val definition = oneLine(word.definition.orEmpty()).let { line ->
                if (line.length > 120) line.substring(0, 117).trimEnd() + "..." else line
            }
            if (definition.isEmpty()) head else "$head = $definition"
        }.trim()

    private fun grammarSummary(entry: GbaDialogLogEntry): String =
        entry.grammarNotes.joinToString("; ") { note ->
            val pattern = oneLine(note.pattern)
            val reading = oneLine(note.reading)
            val meaning = oneLine(note.meaning)
            val head = if (reading.isNotEmpty() && reading != pattern) {
                "$pattern ($reading)"
            } else {
                pattern
            }
            if (meaning.isEmpty()) head else "$head = $meaning"
        }.trim()

    private fun oneLine(raw: String): String =
        raw.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
            .replace(Regex("\\s+"), " ").trim()

    private fun cell(raw: String): String =
        raw.trim()
            .replace("\\", "\\\\")
            .replace("\r\n", "\\n")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
}
