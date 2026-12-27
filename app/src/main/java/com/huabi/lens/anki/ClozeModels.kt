package com.huabi.lens.anki

import java.util.Locale

/**
 * Cloze note-type facts and a ready-made Huabi Lens cloze model.
 *
 * Anki identifies cloze note types by model type 1 (`ModelInfo.type`, the
 * AnkiDroid `models.type` column) and by the `{{cloze:...}}` filter in their
 * templates. Every Anki install ships a built-in "Cloze" note type with the
 * fields `Text` and `Back Extra`; Huabi Lens now lists it in the Card Type
 * picker and pre-maps those fields. [SPEC] is a Huabi Lens-styled cloze
 * model for future creation paths and for tests that pin the templates.
 *
 * Pure Kotlin, no Android imports.
 */
object ClozeModels {

    /** AnkiDroid `models.type` value for a standard note type. */
    const val MODEL_TYPE_STANDARD = 0

    /** AnkiDroid `models.type` value for a cloze note type. */
    const val MODEL_TYPE_CLOZE = 1

    const val FIELD_TEXT = "Text"
    const val FIELD_BACK_EXTRA = "Back Extra"
    const val DEFAULT_NAME = "Cloze"

    val BUILTIN_FIELDS: List<String> = listOf(FIELD_TEXT, FIELD_BACK_EXTRA)

    /**
     * A note type that renders its first field through Anki's cloze filter.
     * `{{cloze:Text}}` on the front hides c1, c2 ... in turn (one card per
     * number); the same expression on the back shows the filled answer.
     * The optional `{{#Back Extra}}` block adds translation, definition and
     * notes under a hairline without leaving an empty divider.
     */
    data class Spec(
        val name: String,
        val fields: List<String>,
        val css: String,
        val qfmt: String,
        val afmt: String,
    )

    const val QFMT: String =
        "<div class=\"pt-q pt-cloze-front\">{{cloze:Text}}</div>"

    const val AFMT: String =
        "<div class=\"pt-a pt-cloze-back\">" +
        "<div class=\"pt-cloze-answer\">{{cloze:Text}}</div>" +
        "{{#Back Extra}}<div class=\"pt-cloze-extra\">{{Back Extra}}</div>{{/Back Extra}}" +
        "</div>"

    /**
     * Theme-adaptive styling for the cloze model. Uses the same light/dark
     * token names as Huabi Lens's word and sentence note types, with the
     * cloze answer accent-coloured and underlined so the revealed word reads
     * instantly on the back.
     */
    val CSS: String = "" +
        ":root{--pt-hl:#00BCD4;--pt-fg:#1C1C1C;--pt-panel:#FFFFFF;--pt-hairline:rgba(0,0,0,0.10);}" +
        "@media(prefers-color-scheme:dark){:root{--pt-fg:#EFEFEF;--pt-panel:#242424;" +
        "--pt-hairline:rgba(255,255,255,0.09);}}" +
        ".night_mode,.nightMode{--pt-fg:#EFEFEF;--pt-panel:#242424;" +
        "--pt-hairline:rgba(255,255,255,0.09);}" +
        ".card{background-color:#F0F0F0;color:#1C1C1C;font-size:20px;text-align:center;}" +
        "@media(prefers-color-scheme:dark){.card{background-color:#1A1A1A;color:#EFEFEF;}}" +
        ".card.night_mode,.card.nightMode,.night_mode .card,.nightMode .card{" +
        "background-color:#1A1A1A;color:#EFEFEF;}" +
        ".pt-cloze-front{font-size:1.5em;line-height:1.9;padding:32px 12px;}" +
        ".pt-cloze-back{text-align:left;padding:16px 12px;}" +
        ".pt-cloze-answer{font-size:1.4em;line-height:1.9;text-align:center;}" +
        ".cloze{font-weight:700;color:var(--pt-hl);}" +
        ".pt-cloze-back .cloze{text-decoration:underline;text-underline-offset:4px;}" +
        ".pt-cloze-extra{background:var(--pt-panel);border:1px solid var(--pt-hairline);" +
        "border-radius:14px;padding:8px 16px;margin-top:18px;line-height:1.6;}"

    val SPEC: Spec = Spec(
        name = "Huabi Lens Cloze",
        fields = BUILTIN_FIELDS,
        css = CSS,
        qfmt = QFMT,
        afmt = AFMT,
    )

    private val BASIC_SHAPES = listOf(
        listOf("front", "back"),
        listOf("front", "back", "picture"),
    )

    private val FIRST_TEXT_NAMES = setOf(
        "text", "cloze", "cloze text", "sentence", "sentencetext", "front",
    )

    private val BACK_EXTRA_NAMES = setOf("back extra", "backextra")

    /**
     * Whether a note type is a cloze note type, judged from provider state
     * plus its name and field schema:
     *  1. model type 1 is authoritative (AnkiDroid's own column) — this is the
     *     only signal that survives renamed fields on a localised install;
     *  2. a name containing "cloze" (case-insensitive) unless the model is a
     *     plain Basic shape, so a user's standard "Cloze Words" Front/Back
     *     deck is not hijacked;
     *  3. the built-in schema fingerprint: `Text`/`Cloze` first field, or a
     *     first text field beside a `Back Extra` field (catches a renamed
     *     model when only field names are available).
     */
    fun isClozeModel(name: String, fieldNames: List<String>, type: Int): Boolean {
        if (type == MODEL_TYPE_CLOZE) return true
        val fields = fieldNames.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
        if (fields.isEmpty()) return false
        val lowerName = name.lowercase(Locale.ROOT)
        if ("cloze" in lowerName && fields !in BASIC_SHAPES) return true
        val first = fields.first()
        if (first == "cloze" || first == "cloze text") return true
        if (fields.any { it in BACK_EXTRA_NAMES } && first in FIRST_TEXT_NAMES) return true
        return false
    }
}
