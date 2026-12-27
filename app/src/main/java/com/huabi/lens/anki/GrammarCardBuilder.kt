package com.huabi.lens.anki

/**
 * Renders the grammar notes that travel on an Anki card ([ContentSource.GRAMMAR]
 * and the listening/back-all blocks). Self-contained inline-styled HTML so it
 * reads the same on the app's own note types and on custom/Basic cards whose
 * CSS knows nothing about our classes. Returns "" when there are no items,
 * which keeps the field (and any template gate) empty on cards with no
 * grammar to show. Pure Kotlin, no Android imports.
 */
object GrammarCardBuilder {

    /** One grammar note: the pattern (〜ている), its JLPT level (N5) and the
     *  short meaning / explanation. Any field may be blank, never all. */
    data class Item(
        val pattern: String,
        val level: String = "",
        val meaning: String = "",
    )

    fun html(items: List<Item>, header: String = "Grammar"): String {
        val cleaned = items.filter { it.pattern.isNotBlank() || it.meaning.isNotBlank() }
        if (cleaned.isEmpty()) return ""
        val sb = StringBuilder("<div class=\"pt-grammar\" style=\"text-align:left;font-size:0.9em;line-height:1.55;\">")
        if (header.isNotBlank()) {
            sb.append("<div class=\"gl-section\" style=\"font-size:0.7em;letter-spacing:0.08em;")
                .append("text-transform:uppercase;opacity:0.7;margin:0 0 4px;\">")
                .append(escape(header)).append("</div>")
        }
        sb.append("<div class=\"pt-grammar-list\" style=\"display:flex;flex-direction:column;gap:4px;\">")
        for (item in cleaned) {
            sb.append("<div class=\"pt-grammar-item\" style=\"padding:3px 0;\">")
            if (item.pattern.isNotBlank()) {
                sb.append("<span class=\"pt-grammar-pattern\" style=\"font-weight:700;\">")
                    .append(escape(item.pattern)).append("</span>")
            }
            if (item.level.isNotBlank()) {
                if (item.pattern.isNotBlank()) sb.append(' ')
                sb.append("<span class=\"pt-grammar-level\" style=\"font-size:0.8em;opacity:0.65;\">(")
                    .append(escape(item.level)).append(")</span>")
            }
            if (item.meaning.isNotBlank()) {
                if (item.pattern.isNotBlank() || item.level.isNotBlank()) sb.append(' ')
                sb.append("<span class=\"pt-grammar-meaning\">· ")
                    .append(escape(item.meaning)).append("</span>")
            }
            sb.append("</div>")
        }
        sb.append("</div></div>")
        return sb.toString()
    }

    private fun escape(text: String): String = buildString(text.length + 8) {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }
}
