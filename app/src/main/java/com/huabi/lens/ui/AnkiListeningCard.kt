package com.huabi.lens.ui

import android.content.Context
import com.huabi.lens.AnkiManager
import com.huabi.lens.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * The "Listening" card preset and the audio-front helpers.
 *
 * Front: only the card's audio (`[sound:...]`), generated for the word on
 * word sends and for the sentence on sentence sends. Back: everything that
 * reveals the answer - picture, the word / sentence, reading, translation,
 * definition (respecting the dictionary selection), grammar, words table,
 * examples and the typed note - plus the audio replay tag. The note type is
 * a Huabi Lens synthetic model created on first send through the same
 * [AnkiManager.getOrCreatePtModel] path as the Word / Sentence models; user
 * note types are never modified. Custom note types (and Basic-shaped ones
 * named "Listening") get starter defaults in [AnkiCardTypeMapper], and any
 * custom model can map [ContentSource.AUDIO_FRONT] / [ContentSource.LISTENING_BACK]
 * manually.
 */
object AnkiListeningCard {

    /** Synthetic preset id stored in `Prefs.ankiModelId`; like -1L (Default)
     *  it is a sentinel resolved at send time, never an AnkiDroid model id. */
    const val MODEL_ID = -2L

    /** Internal note type name. Hidden from the Card Type picker. */
    const val MODEL_NAME = "Huabi Lens Listening"

    val FIELDS: List<String> = listOf("AudioFront", "Audio", "Back")

    /** Field mapping used when sending to the Huabi Lens Listening model. */
    val MAPPING: Map<String, ContentSource> = mapOf(
        "AudioFront" to ContentSource.AUDIO_FRONT,
        "Audio" to ContentSource.CARD_AUDIO,
        "Back" to ContentSource.LISTENING_BACK,
    )

    const val QFMT: String =
        "<div class=\"pt-q pt-listening-front\">{{AudioFront}}</div>"

    const val AFMT: String =
        "<div class=\"pt-a pt-listening-back\">" +
        "{{#Audio}}<div class=\"pt-listening-replay\">{{Audio}}</div>{{/Audio}}" +
        "{{Back}}</div>"

    /**
     * Theme-adaptive styling for the listening model: audio-only front with a
     * large centred play control, left-aligned reveal back with the same
     * light/dark token names as the Word and Sentence note types.
     */
    val CSS: String = "" +
        ":root{--pt-hl:#00BCD4;--pt-fg:#1C1C1C;--pt-panel:#FFFFFF;--pt-hairline:rgba(0,0,0,0.10);}" +
        "@media(prefers-color-scheme:dark){:root{--pt-fg:#EFEFEF;--pt-panel:#242424;" +
        "--pt-hairline:rgba(255,255,255,0.09);}}" +
        ".night_mode,.nightMode{--pt-fg:#EFEFEF;--pt-panel:#242424;" +
        "--pt-hairline:rgba(255,255,255,0.09);}" +
        ".card{background-color:#F0F0F0;color:#1C1C1C;font-size:20px;}" +
        "@media(prefers-color-scheme:dark){.card{background-color:#1A1A1A;color:#EFEFEF;}}" +
        ".card.night_mode,.card.nightMode,.night_mode .card,.nightMode .card{" +
        "background-color:#1A1A1A;color:#EFEFEF;}" +
        ".pt-listening-front{text-align:center;padding:72px 16px;}" +
        ".pt-listening-front a.replay-button,.pt-listening-front a.replaybutton{" +
        "display:inline-flex;align-items:center;justify-content:center;width:72px;height:72px;" +
        "border-radius:999px;background:transparent;color:var(--pt-hl);text-decoration:none;}" +
        ".pt-listening-front svg{width:44px;height:44px;display:block;}" +
        ".pt-a{text-align:left;padding-top:8px;}" +
        ".pt-listening-replay{text-align:center;margin:0 0 14px;}" +
        ".pt-listening-back{text-align:left;line-height:1.6;}"

    fun spec(): PtModels.Spec = PtModels.Spec(
        name = MODEL_NAME,
        fields = FIELDS,
        css = CSS,
        qfmt = QFMT,
        afmt = AFMT,
    )

    /** True for the synthetic Huabi Lens Listening note type name. */
    fun isSyntheticName(name: String): Boolean = name == MODEL_NAME

    /** Name-based listening detection for custom note types and presets. */
    fun isListeningName(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return "listening" in lower || "audio front" in lower || "audio-front" in lower
    }

    /**
     * Whether the selected card type needs audio generated even when the
     * sheet's audio toggle is off: the Listening preset always does, any
     * saved mapping that puts [ContentSource.AUDIO_FRONT] on a field does,
     * and a Basic-shaped model named Listening does (it has no mapping).
     */
    suspend fun requiresAudio(ctx: Context): Boolean {
        val prefs = Prefs(ctx)
        val picked = prefs.ankiModelId
        if (picked == MODEL_ID) return true
        if (picked == -1L) return false
        if (prefs.getAnkiFieldMapping(picked).values.any { it == ContentSource.AUDIO_FRONT }) return true
        return withContext(Dispatchers.IO) {
            val models = AnkiManager(ctx.applicationContext).getModels()
            val model = models.firstOrNull { it.id == picked } ?: return@withContext false
            AnkiCardTypeMapper.isBasicListening(model)
        }
    }

    /**
     * The reveal side used by [ContentSource.LISTENING_BACK] and the Basic
     * listening shapes: every non-empty part of the card, in reading order,
     * with grammar included whenever present.
     */
    fun assembleBack(
        mode: CardMode,
        outputs: CardOutputs,
        includePicture: Boolean = true,
    ): String {
        val blocks = ArrayList<String>()
        if (includePicture && outputs.picture.isNotBlank()) {
            blocks += "<div class=\"pt-listening-pic\">${outputs.picture}</div>"
        }
        if (mode == CardMode.SENTENCE) {
            if (outputs.targetedSentenceCardFlag.isNotEmpty()) {
                headwordHtml(outputs.expression, outputs.reading)?.let { blocks += it }
            }
            val sentence = outputs.sentence.ifBlank { outputs.sentenceFurigana }
            if (sentence.isNotBlank()) {
                blocks += "<div class=\"pt-listening-sentence\" style=\"font-size:1.35em;" +
                    "line-height:1.8;text-align:center;font-weight:500;\">$sentence</div>"
            }
            if (outputs.sentenceTranslation.isNotBlank()) {
                blocks += "<div class=\"pt-listening-translation\" style=\"font-size:1.15em;" +
                    "line-height:1.5;text-align:center;font-weight:500;\">${outputs.sentenceTranslation}</div>"
            }
            if (outputs.definition.isNotBlank()) blocks += outputs.definition
            if (outputs.grammar.isNotBlank()) blocks += outputs.grammar
            if (outputs.wordsTable.isNotBlank()) blocks += outputs.wordsTable
            if (outputs.examples.isNotBlank()) blocks += outputs.examples
            if (outputs.notes.isNotBlank()) {
                blocks += "<div class=\"pt-listening-notes\" style=\"font-size:0.9em;" +
                    "line-height:1.5;opacity:0.8;\">${outputs.notes}</div>"
            }
        } else {
            headwordHtml(outputs.expression, outputs.reading)?.let { blocks += it }
            if (outputs.definition.isNotBlank()) blocks += outputs.definition
            if (outputs.examples.isNotBlank()) blocks += outputs.examples
            if (outputs.grammar.isNotBlank()) blocks += outputs.grammar
            if (outputs.notes.isNotBlank()) {
                blocks += "<div class=\"pt-listening-notes\" style=\"font-size:0.9em;" +
                    "line-height:1.5;opacity:0.8;\">${outputs.notes}</div>"
            }
        }
        return blocks.joinToString("<br><br>")
    }

    private fun headwordHtml(expression: String, reading: String): String? {
        if (expression.isBlank() && reading.isBlank()) return null
        val readingPart = if (reading.isNotBlank()) {
            " <span class=\"pt-listening-reading gl-secondary\" style=\"font-size:0.6em;" +
                "font-weight:400;opacity:0.75;\">${reading}</span>"
        } else ""
        return "<div class=\"pt-listening-word\" style=\"font-size:1.7em;font-weight:700;" +
            "line-height:1.2;text-align:center;\">${expression.ifBlank { reading }}$readingPart</div>"
    }
}
