package com.huabi.lens.ankiexport

import org.json.JSONArray
import org.json.JSONObject

/**
 * Builders for the JSON blobs stored in the schema-11 `col` row (`models`,
 * `decks`, `dconf`, `conf`). Values follow what Anki 2.1.x writes for a
 * freshly created collection so the importer accepts them without repair.
 */
internal object AnkiExportModel {

    /** Schema version of the legacy `.apkg` collection (`collection.anki2`). */
    const val SCHEMA_VERSION = 11

    /** Default deck id, which every Anki collection keeps. */
    const val DEFAULT_DECK_ID = 1L

    /** Default deck options group id. */
    const val DEFAULT_DECK_CONFIG_ID = 1L

    private const val LATEX_PRE =
        "\\documentclass[12pt]{article}\n" +
            "\\special{preamble}{\\usepackage{amssymb,latexsym}\n" +
            "\\usepackage[utf8]{inputenc}\n" +
            "}\n" +
            "\\begin{document}"

    private const val LATEX_POST = "\\end{document}"

    // ── Card templates ───────────────────────────────────────────────────

    val FRONT_TEMPLATE: String = """
        <div class="hl-card">
          <div class="hl-kicker">{{Language}}</div>
          <div class="hl-word">{{Word}}</div>
          {{#Reading}}<div class="hl-reading">{{Reading}}</div>{{/Reading}}
        </div>
    """.trimIndent()

    val BACK_TEMPLATE: String = """
        <div class="hl-card">
          <div class="hl-kicker">{{Language}}</div>
          <div class="hl-word">{{Word}}</div>
          {{#Reading}}<div class="hl-reading">{{Reading}}</div>{{/Reading}}
          <hr class="hl-divider" id="answer">
          {{#Meaning}}<div class="hl-meaning">{{Meaning}}</div>{{/Meaning}}
          {{#Sentence}}<div class="hl-sentence">{{Sentence}}</div>{{/Sentence}}
          {{#Source}}<div class="hl-source">{{Source}}</div>{{/Source}}
        </div>
    """.trimIndent()

    val REVERSE_FRONT_TEMPLATE: String = """
        <div class="hl-card">
          <div class="hl-kicker">{{Language}}</div>
          <div class="hl-prompt">{{Meaning}}</div>
        </div>
    """.trimIndent()

    val REVERSE_BACK_TEMPLATE: String = """
        <div class="hl-card">
          <div class="hl-kicker">{{Language}}</div>
          <div class="hl-prompt">{{Meaning}}</div>
          <hr class="hl-divider" id="answer">
          <div class="hl-word">{{Word}}</div>
          {{#Reading}}<div class="hl-reading">{{Reading}}</div>{{/Reading}}
          {{#Sentence}}<div class="hl-sentence">{{Sentence}}</div>{{/Sentence}}
          {{#Source}}<div class="hl-source">{{Source}}</div>{{/Source}}
        </div>
    """.trimIndent()

    // ── Cloze templates (model type = 1) ─────────────────────────────────

    /** Anki's cloze filter replaces the active deletion with [...] / hint and reveals it on the back. */
    val CLOZE_FRONT_TEMPLATE: String = """
        <div class="hl-card hl-cloze">
          <div class="hl-cloze-text">{{cloze:Text}}</div>
        </div>
    """.trimIndent()

    val CLOZE_BACK_TEMPLATE: String = """
        <div class="hl-card hl-cloze">
          <div class="hl-cloze-text">{{cloze:Text}}</div>
          {{#Back Extra}}<hr class="hl-divider" id="answer"><div class="hl-cloze-extra">{{Back Extra}}</div>{{/Back Extra}}
        </div>
    """.trimIndent()

    /**
     * Warm, readable card styling. A soft paper background with ink-brown
     * text in day mode and a deep warm charcoal in night mode. Colours are
     * set with plain fallbacks first so very old WebViews still render, then
     * overridden through custom properties where supported.
     */
    val CSS: String = """
        .card {
          font-family: "Noto Sans JP", "Hiragino Kaku Gothic ProN", "Yu Gothic", "Meiryo", "Noto Sans SC", "Noto Sans TC", "Noto Sans Thai", sans-serif;
          font-size: 22px;
          line-height: 1.6;
          text-align: center;
          color: #2b211c;
          background-color: #fbf3e6;
          padding: 22px 16px;
          color: var(--hl-ink, #2b211c);
          background-color: var(--hl-bg, #fbf3e6);
        }
        .hl-card { max-width: 620px; margin: 0 auto; }
        .hl-kicker {
          font-size: 12px;
          letter-spacing: 0.08em;
          text-transform: uppercase;
          color: #a06a45;
          color: var(--hl-accent, #a06a45);
          margin-bottom: 8px;
        }
        .hl-word {
          font-size: 40px;
          font-weight: 700;
          line-height: 1.25;
          color: #3b2416;
          color: var(--hl-strong, #3b2416);
          overflow-wrap: anywhere;
        }
        .hl-reading {
          font-size: 20px;
          color: #8c5a38;
          color: var(--hl-accent, #8c5a38);
          margin-top: 4px;
        }
        .hl-prompt {
          font-size: 28px;
          font-weight: 600;
          color: #2b211c;
          color: var(--hl-ink, #2b211c);
          white-space: pre-wrap;
        }
        .hl-divider {
          border: 0;
          border-top: 2px dashed #dcc4a8;
          border-top-color: var(--hl-line, #dcc4a8);
          margin: 16px auto;
          max-width: 520px;
        }
        .hl-meaning {
          font-size: 24px;
          font-weight: 600;
          margin-top: 4px;
          white-space: pre-wrap;
          color: #2b211c;
          color: var(--hl-ink, #2b211c);
        }
        .hl-sentence {
          font-size: 19px;
          text-align: left;
          background-color: #fffaf1;
          background-color: var(--hl-box, #fffaf1);
          border: 1px solid #ead7bf;
          border-color: var(--hl-box-line, #ead7bf);
          border-radius: 12px;
          padding: 10px 14px;
          margin-top: 12px;
          white-space: pre-wrap;
          color: #3c2f27;
          color: var(--hl-ink, #3c2f27);
        }
        .hl-source {
          font-size: 12px;
          color: #8b7565;
          color: var(--hl-muted, #8b7565);
          margin-top: 14px;
        }
        .hl-source img, .hl-sentence img, .hl-meaning img { max-width: 100%; height: auto; }
        .card.nightMode, .nightMode .card, .night_mode .card, .card.night_mode {
          --hl-bg: #211a16;
          --hl-ink: #f2e8da;
          --hl-strong: #ffe7c7;
          --hl-accent: #e0a879;
          --hl-muted: #b39c8a;
          --hl-line: #5a4637;
          --hl-box: #2b211c;
          --hl-box-line: #4d3a2c;
          color: #f2e8da;
          background-color: #211a16;
        }
    """.trimIndent()

    /** Cloze additions on top of [CSS]: the highlighted answer and larger sentence text. */
    val CLOZE_CSS: String = CSS + "\n" + """
        .hl-cloze-text {
          font-size: 26px;
          line-height: 1.85;
          overflow-wrap: anywhere;
        }
        .cloze {
          font-weight: 700;
          color: #b3541e;
          color: var(--hl-accent-strong, #b3541e);
        }
        .hl-cloze-extra {
          text-align: left;
          font-size: 19px;
          font-weight: 500;
        }
        .hl-cloze-extra .hl-reading { font-size: 17px; text-align: left; }
        .hl-cloze-extra .hl-meaning { font-size: 21px; text-align: left; }
        .nightMode .cloze, .night_mode .cloze, .card.nightMode .cloze, .card.night_mode .cloze {
          color: #ffd7a8;
        }
    """.trimIndent()

    // ── JSON builders ────────────────────────────────────────────────────

    /**
     * Legacy schema-11 model JSON for a real Anki cloze note type:
     * `type = 1`, fields `Text` + `Back Extra`, a single template whose
     * question/answer both use `{{cloze:Text}}`, and `req` requiring field 0.
     * Anki creates one card per distinct `cN` with `ord = N - 1`.
     */
    fun clozeModelJson(id: Long, name: String, nowSec: Long): JSONObject {
        val model = JSONObject()
        model.put("id", id)
        model.put("name", name)
        model.put("type", 1)
        model.put("mod", nowSec)
        model.put("usn", 0)
        model.put("sortf", AnkiExportClozeFields.TEXT)
        model.put("did", JSONObject.NULL)

        val templates = JSONArray()
        templates.put(templateJson("Cloze", 0, CLOZE_FRONT_TEMPLATE, CLOZE_BACK_TEMPLATE))
        model.put("tmpls", templates)

        val fields = JSONArray()
        for ((index, fieldName) in AnkiExportClozeFields.NAMES.withIndex()) {
            fields.put(
                JSONObject()
                    .put("name", fieldName)
                    .put("ord", index)
                    .put("sticky", false)
                    .put("rtl", false)
                    .put("font", "Arial")
                    .put("size", 20)
                    .put("media", JSONArray()),
            )
        }
        model.put("flds", fields)
        model.put("css", CLOZE_CSS)
        model.put("latexPre", LATEX_PRE)
        model.put("latexPost", LATEX_POST)
        model.put("latexsvg", false)

        val req = JSONArray()
        req.put(JSONArray().put(0).put("any").put(JSONArray().put(AnkiExportClozeFields.TEXT)))
        model.put("req", req)
        model.put("tags", JSONArray())
        model.put("vers", JSONArray())
        return model
    }

    fun modelJson(id: Long, name: String, reverse: Boolean, nowSec: Long): JSONObject {
        val model = JSONObject()
        model.put("id", id)
        model.put("name", name)
        model.put("type", 0)
        model.put("mod", nowSec)
        model.put("usn", 0)
        model.put("sortf", AnkiExportFields.WORD)
        model.put("did", JSONObject.NULL)

        val templates = JSONArray()
        templates.put(templateJson("Card 1", 0, FRONT_TEMPLATE, BACK_TEMPLATE))
        if (reverse) {
            templates.put(templateJson("Card 2", 1, REVERSE_FRONT_TEMPLATE, REVERSE_BACK_TEMPLATE))
        }
        model.put("tmpls", templates)

        val fields = JSONArray()
        for ((index, fieldName) in AnkiExportFields.NAMES.withIndex()) {
            fields.put(
                JSONObject()
                    .put("name", fieldName)
                    .put("ord", index)
                    .put("sticky", false)
                    .put("rtl", false)
                    .put("font", "Arial")
                    .put("size", 20)
                    .put("media", JSONArray()),
            )
        }
        model.put("flds", fields)
        model.put("css", CSS)
        model.put("latexPre", LATEX_PRE)
        model.put("latexPost", LATEX_POST)
        model.put("latexsvg", false)

        // Both templates require the Word field, so every note yields a card
        // even when its meaning is empty. The reverse card is only written
        // for notes that have a meaning (see AnkiExportWriter).
        val req = JSONArray()
        req.put(JSONArray().put(0).put("any").put(JSONArray().put(AnkiExportFields.WORD)))
        if (reverse) {
            req.put(JSONArray().put(1).put("any").put(JSONArray().put(AnkiExportFields.WORD)))
        }
        model.put("req", req)
        model.put("tags", JSONArray())
        model.put("vers", JSONArray())
        return model
    }

    private fun templateJson(name: String, ord: Int, qfmt: String, afmt: String): JSONObject =
        JSONObject()
            .put("name", name)
            .put("ord", ord)
            .put("qfmt", qfmt)
            .put("afmt", afmt)
            .put("did", JSONObject.NULL)
            .put("bqfmt", "")
            .put("bafmt", "")

    fun deckJson(id: Long, name: String, modSec: Long, description: String): JSONObject =
        JSONObject()
            .put("id", id)
            .put("name", name)
            .put("mod", modSec)
            .put("usn", 0)
            .put("lrnToday", JSONArray().put(0).put(0))
            .put("revToday", JSONArray().put(0).put(0))
            .put("newToday", JSONArray().put(0).put(0))
            .put("timeToday", JSONArray().put(0).put(0))
            .put("collapsed", false)
            .put("browserCollapsed", false)
            .put("desc", description)
            .put("dyn", 0)
            .put("conf", DEFAULT_DECK_CONFIG_ID)
            .put("extendNew", 0)
            .put("extendRev", 0)

    /** The single default deck options group, keyed by its id as a string. */
    fun deckConfigsJson(): JSONObject =
        JSONObject().put(
            DEFAULT_DECK_CONFIG_ID.toString(),
            JSONObject()
                .put("id", DEFAULT_DECK_CONFIG_ID)
                .put("name", "Default")
                .put("replayq", true)
                .put("lapse", JSONObject()
                    .put("leechFails", 8)
                    .put("minInt", 1)
                    .put("delays", JSONArray().put(10))
                    .put("leechAction", 0)
                    .put("mult", 0))
                .put("rev", JSONObject()
                    .put("perDay", 200)
                    .put("fuzz", 0.05)
                    .put("ivlFct", 1)
                    .put("maxIvl", 36500)
                    .put("ease4", 1.3)
                    .put("bury", false)
                    .put("minSpace", 1))
                .put("timer", 0)
                .put("maxTaken", 60)
                .put("usn", 0)
                .put("new", JSONObject()
                    .put("perDay", 20)
                    .put("delays", JSONArray().put(1).put(10))
                    .put("initialFactor", 2500)
                    .put("separate", true)
                    .put("order", 1)
                    .put("bury", false))
                .put("mod", 0)
                .put("autoplay", true)
                .put("dyn", false),
        )

    fun confJson(deckId: Long, modelId: Long, nextPosition: Int): JSONObject =
        JSONObject()
            .put("activeDecks", JSONArray().put(DEFAULT_DECK_ID))
            .put("curDeck", deckId)
            .put("curModel", modelId)
            .put("newSpread", 0)
            .put("collapseTime", 1200)
            .put("timeLim", 0)
            .put("estTimes", true)
            .put("dueCounts", true)
            .put("nextPos", nextPosition)
            .put("sortType", "noteFld")
            .put("sortBackwards", false)
            .put("addToCur", true)
            .put("dayLearnFirst", false)
            .put("schedVer", 2)
}
