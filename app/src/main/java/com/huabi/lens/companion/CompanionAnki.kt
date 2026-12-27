package com.huabi.lens.companion

import android.content.Context
import android.text.Html
import com.huabi.lens.AnkiManager
import com.huabi.lens.Prefs
import com.huabi.lens.ui.PtModels
import com.huabi.lens.ui.PtNote
import org.json.JSONObject

/**
 * One-tap "Add to Anki" from the companion page. Saves a word card with the
 * looked-up meanings and the sentence it came from into the deck chosen in
 * Settings -> Anki, using the app's bundled Huabi Lens word note type. Runs
 * on a server worker thread (no main-thread UI here); failures come back as
 * plain messages the companion can show.
 */
object CompanionAnki {
    /** Serializes first-use note-type creation across concurrent requests. */
    private val modelLock = Any()

    fun addWord(
        context: Context,
        word: String,
        reading: String,
        meanings: List<String>,
        sentence: String,
        translation: String,
    ): JSONObject {
        val app = context.applicationContext
        val cleanWord = word.trim()
        if (cleanWord.isEmpty()) return fail("Missing word")
        val prefs = Prefs(app)
        val anki = AnkiManager(app, prefs.ankiApp)
        if (!anki.isReady) {
            return fail("Anki is not ready. Open Settings > Anki in Huabi Lens and allow access.")
        }
        val deckId = prefs.ankiDeckId
        if (deckId < 0L) return fail("Pick a deck in Settings > Anki first.")
        // One-tap sends elsewhere already show whether a card exists; skip a
        // duplicate note when the word is already in the collection.
        val existing = runCatching { anki.decksByWord(listOf(cleanWord)) }.getOrDefault(emptyMap())
        if (existing.containsKey(cleanWord)) {
            return JSONObject().put("ok", true).put("word", cleanWord).put("already", true)
        }
        val model = synchronized(modelLock) { anki.getOrCreatePtModel(PtModels.WORD) }
            ?: return fail("Could not open the Anki note type.")
        val cleanMeanings = meanings.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val definition = if (cleanMeanings.isEmpty()) "" else
            "<ul>" + cleanMeanings.joinToString("") { "<li>${Html.escapeHtml(it)}</li>" } + "</ul>"
        val examples = buildString {
            if (sentence.isNotBlank()) {
                append("<div>").append(Html.escapeHtml(sentence.trim())).append("</div>")
            }
            if (translation.isNotBlank()) {
                append("<div><i>").append(Html.escapeHtml(translation.trim())).append("</i></div>")
            }
        }
        val note = PtNote.Word(
            expression = Html.escapeHtml(cleanWord),
            reading = Html.escapeHtml(reading.trim()),
            pitchPosition = "",
            partOfSpeech = "",
            definition = definition,
            examples = examples,
            frequency = "",
            picture = "",
            wordAudio = "",
            audioCredit = "",
            notes = "",
        )
        val fields = PtModels.assemble(model.fieldNames, note)
        val ok = anki.addNote(model.id, deckId, fields, tags = "huabi-lens")
        return if (ok) {
            JSONObject().put("ok", true).put("word", cleanWord)
        } else {
            fail("Anki did not accept the card. Check the deck and try again.")
        }
    }

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)
}
