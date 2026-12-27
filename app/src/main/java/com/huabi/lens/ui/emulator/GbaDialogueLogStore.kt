package com.huabi.lens.ui.emulator

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Per-game dialogue log persistence for the emulator.
 *
 * The dialog log used to live only in memory, so every line translated in a
 * game vanished when the session ended. Each ROM now keeps its most recent
 * entries under `filesDir/emulator/dialog_logs/<romId>.json`, written
 * atomically and capped so the file stays small. Stored entries include the
 * focused words and grammar notes that were already computed, so reopening a
 * line from the log works offline and instantly, even after a restart.
 */
object GbaDialogueLogStore {
    private const val DIR = "dialog_logs"
    private const val VERSION = 1
    private const val MAX_ENTRIES = 80
    private const val MAX_TEXT_CHARS = 4000
    private const val MAX_DEFINITION_CHARS = 4000

    private val SAFE_ID = Regex("^[A-Za-z0-9_-]{1,128}$")

    private fun dir(ctx: Context): File = File(File(ctx.applicationContext.filesDir, "emulator"), DIR)

    private fun fileFor(ctx: Context, romId: String): File? {
        if (!SAFE_ID.matches(romId)) return null
        return File(dir(ctx), "$romId.json")
    }

    fun load(ctx: Context, romId: String): List<GbaDialogLogEntry> {
        val file = fileFor(ctx, romId) ?: return emptyList()
        if (!file.isFile) return emptyList()
        return try {
            parse(JSONObject(file.readText()))
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(ctx: Context, romId: String, entries: List<GbaDialogLogEntry>) {
        val file = fileFor(ctx, romId) ?: return
        try {
            val root = buildJson(entries)
            val directory = file.parentFile ?: return
            directory.mkdirs()
            val tmp = File(directory, "${file.name}.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // A failed log write must never interrupt play.
        }
    }

    fun delete(ctx: Context, romId: String) {
        runCatching { fileFor(ctx, romId)?.delete() }
    }

    // ------------------------------------------------------------- encoding

    internal fun buildJson(entries: List<GbaDialogLogEntry>): JSONObject {
        val array = JSONArray()
        for (entry in entries.take(MAX_ENTRIES)) array.put(entryJson(entry))
        return JSONObject()
            .put("version", VERSION)
            .put("entries", array)
    }

    internal fun parse(root: JSONObject): List<GbaDialogLogEntry> {
        val array = root.optJSONArray("entries") ?: return emptyList()
        val out = ArrayList<GbaDialogLogEntry>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            out.add(entryFromJson(obj))
        }
        return out
    }

    private fun entryJson(entry: GbaDialogLogEntry): JSONObject {
        val obj = JSONObject()
            .put("id", entry.id)
            .put("sourceText", clamp(entry.sourceText))
            .put("studyText", clamp(entry.studyText))
            .put("translationFailed", entry.translationFailed)
            .put("languageLabel", entry.languageLabel)
            .put("languageCode", entry.languageCode)
            .put("sameLanguage", entry.sameLanguage)
        if (entry.translation != null) obj.put("translation", clamp(entry.translation))
        obj.put("words", JSONArray().apply { entry.words.forEach { put(wordJson(it)) } })
        obj.put("grammarNotes", JSONArray().apply { entry.grammarNotes.forEach { put(grammarJson(it)) } })
        obj.put("sourcePieces", JSONArray().apply { entry.sourcePieces.forEach { put(pieceJson(it)) } })
        if (entry.sentences.isNotEmpty()) {
            obj.put("sentences", JSONArray().apply { entry.sentences.forEach { put(sentenceJson(it)) } })
        }
        return obj
    }

    private fun sentenceJson(sentence: GbaSentenceUnit): JSONObject = JSONObject()
        .put("id", sentence.id)
        .put("text", clamp(sentence.text))
        .put("tokenIds", JSONArray().apply { sentence.tokenIds.sorted().forEach { put(it) } })
        .put("translationFailed", sentence.translationFailed)
        .put("pieces", JSONArray().apply { sentence.pieces.forEach { put(pieceJson(it)) } })
        .apply { sentence.translation?.let { put("translation", clamp(it)) } }

    private fun entryFromJson(obj: JSONObject): GbaDialogLogEntry {
        val words = ArrayList<GbaWordChip>()
        obj.optJSONArray("words")?.let { array ->
            for (i in 0 until array.length()) array.optJSONObject(i)?.let { words.add(wordFromJson(it)) }
        }
        val grammar = ArrayList<GbaGrammarNote>()
        obj.optJSONArray("grammarNotes")?.let { array ->
            for (i in 0 until array.length()) array.optJSONObject(i)?.let { grammar.add(grammarFromJson(it)) }
        }
        val pieces = ArrayList<GbaTextAnalyzer.SourcePiece>()
        obj.optJSONArray("sourcePieces")?.let { array ->
            for (i in 0 until array.length()) {
                val piece = array.optJSONObject(i) ?: continue
                pieces.add(
                    GbaTextAnalyzer.SourcePiece(
                        text = piece.optString("text"),
                        reading = piece.optString("reading").ifEmpty { null },
                        tokenId = if (piece.has("tokenId") && !piece.isNull("tokenId")) piece.optInt("tokenId") else null,
                    ),
                )
            }
        }
        val sentences = ArrayList<GbaSentenceUnit>()
        obj.optJSONArray("sentences")?.let { array ->
            for (i in 0 until array.length()) {
                val s = array.optJSONObject(i) ?: continue
                val ids = LinkedHashSet<Int>()
                s.optJSONArray("tokenIds")?.let { idArray ->
                    for (j in 0 until idArray.length()) ids.add(idArray.optInt(j))
                }
                val sentencePieces = ArrayList<GbaTextAnalyzer.SourcePiece>()
                s.optJSONArray("pieces")?.let { pieceArray ->
                    for (j in 0 until pieceArray.length()) {
                        val piece = pieceArray.optJSONObject(j) ?: continue
                        sentencePieces.add(
                            GbaTextAnalyzer.SourcePiece(
                                text = piece.optString("text"),
                                reading = piece.optString("reading").ifEmpty { null },
                                tokenId = if (piece.has("tokenId") && !piece.isNull("tokenId")) piece.optInt("tokenId") else null,
                            ),
                        )
                    }
                }
                sentences.add(
                    GbaSentenceUnit(
                        id = s.optInt("id", i),
                        text = s.optString("text"),
                        pieces = sentencePieces,
                        tokenIds = ids,
                        translation = if (s.has("translation") && !s.isNull("translation")) s.optString("translation") else null,
                        translationFailed = s.optBoolean("translationFailed"),
                    ),
                )
            }
        }
        return GbaDialogLogEntry(
            id = obj.optInt("id"),
            sourceText = obj.optString("sourceText"),
            studyText = obj.optString("studyText"),
            translation = if (obj.has("translation") && !obj.isNull("translation")) obj.optString("translation") else null,
            translationFailed = obj.optBoolean("translationFailed"),
            languageLabel = obj.optString("languageLabel"),
            languageCode = obj.optString("languageCode"),
            sameLanguage = obj.optBoolean("sameLanguage"),
            words = words,
            grammarNotes = grammar,
            sourcePieces = pieces,
            sentences = sentences,
        )
    }

    private fun wordJson(word: GbaWordChip): JSONObject = JSONObject()
        .put("id", word.id)
        .put("surface", clamp(word.surface))
        .put("lookupForm", clamp(word.lookupForm))
        .put("reading", clamp(word.reading))
        .put("loading", word.loading)
        .put("forms", JSONArray().apply { word.forms.forEach { put(clamp(it)) } })
        .put("kanji", JSONArray().apply {
            word.kanji.forEach { k ->
                put(
                    JSONObject()
                        .put("literal", k.literal)
                        .put("meanings", k.meanings)
                        .put("on", k.on)
                        .put("kun", k.kun),
                )
            }
        })
        .apply {
            if (word.definition != null) put("definition", clamp(word.definition, MAX_DEFINITION_CHARS))
            word.box?.let { put("box", boxJson(it)) }
            word.lineBox?.let { put("lineBox", boxJson(it)) }
        }

    private fun wordFromJson(obj: JSONObject): GbaWordChip {
        val forms = ArrayList<String>()
        obj.optJSONArray("forms")?.let { array ->
            for (i in 0 until array.length()) array.optString(i).takeIf { it.isNotEmpty() }?.let { forms.add(it) }
        }
        val kanji = ArrayList<GbaTextAnalyzer.KanjiBrief>()
        obj.optJSONArray("kanji")?.let { array ->
            for (i in 0 until array.length()) {
                val k = array.optJSONObject(i) ?: continue
                kanji.add(
                    GbaTextAnalyzer.KanjiBrief(
                        literal = k.optString("literal"),
                        meanings = k.optString("meanings"),
                        on = k.optString("on"),
                        kun = k.optString("kun"),
                    ),
                )
            }
        }
        return GbaWordChip(
            id = obj.optInt("id"),
            surface = obj.optString("surface"),
            lookupForm = obj.optString("lookupForm"),
            reading = obj.optString("reading"),
            definition = if (obj.has("definition") && !obj.isNull("definition")) obj.optString("definition") else null,
            loading = obj.optBoolean("loading"),
            box = obj.optJSONObject("box")?.let { boxFromJson(it) },
            lineBox = obj.optJSONObject("lineBox")?.let { boxFromJson(it) },
            forms = forms,
            kanji = kanji,
        )
    }

    private fun boxJson(box: GbaTextAnalyzer.NormBox): JSONObject = JSONObject()
        .put("l", box.left.toDouble())
        .put("t", box.top.toDouble())
        .put("r", box.right.toDouble())
        .put("b", box.bottom.toDouble())

    private fun boxFromJson(obj: JSONObject): GbaTextAnalyzer.NormBox = GbaTextAnalyzer.NormBox(
        left = obj.optDouble("l", 0.0).toFloat(),
        top = obj.optDouble("t", 0.0).toFloat(),
        right = obj.optDouble("r", 0.0).toFloat(),
        bottom = obj.optDouble("b", 0.0).toFloat(),
    )

    private fun grammarJson(note: GbaGrammarNote): JSONObject = JSONObject()
        .put("id", note.id)
        .put("pattern", clamp(note.pattern))
        .put("reading", clamp(note.reading))
        .put("meaning", clamp(note.meaning))
        .put("formation", clamp(note.formation))
        .put("notes", clamp(note.notes))
        .put("examples", JSONArray().apply {
            note.examples.forEach { example ->
                put(
                    JSONObject()
                        .put("text", clamp(example.text))
                        .put("reading", clamp(example.reading))
                        .put("translation", clamp(example.translation)),
                )
            }
        })

    private fun grammarFromJson(obj: JSONObject): GbaGrammarNote {
        val examples = ArrayList<GbaGrammarExample>()
        obj.optJSONArray("examples")?.let { array ->
            for (i in 0 until array.length()) {
                val ex = array.optJSONObject(i) ?: continue
                examples.add(
                    GbaGrammarExample(
                        text = ex.optString("text"),
                        reading = ex.optString("reading"),
                        translation = ex.optString("translation"),
                    ),
                )
            }
        }
        return GbaGrammarNote(
            id = obj.optString("id"),
            pattern = obj.optString("pattern"),
            reading = obj.optString("reading"),
            meaning = obj.optString("meaning"),
            formation = obj.optString("formation"),
            notes = obj.optString("notes"),
            examples = examples,
        )
    }

    private fun pieceJson(piece: GbaTextAnalyzer.SourcePiece): JSONObject = JSONObject()
        .put("text", clamp(piece.text))
        .put("reading", piece.reading.orEmpty())
        .apply { piece.tokenId?.let { put("tokenId", it) } }

    private fun clamp(text: String, max: Int = MAX_TEXT_CHARS): String =
        if (text.length <= max) text else text.substring(0, max)
}
