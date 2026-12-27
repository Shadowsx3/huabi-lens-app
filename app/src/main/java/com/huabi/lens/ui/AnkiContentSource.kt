package com.huabi.lens.ui

import android.content.Context
import androidx.annotation.StringRes
import com.huabi.lens.R

/**
 * The fixed set of "what to put in this field" choices the user sees in
 * a dropdown when mapping their note type's fields. Modeled after
 * asbplayer's per-field content-source dropdown — explicit user intent,
 * no autodetection.
 *
 * [NONE] always produces an empty string at send time. Used as the
 * default for unmapped fields and for fields the user explicitly chose
 * to leave blank.
 *
 * Enum constant names are persisted as JSON values in prefs (see
 * [com.huabi.lens.Prefs.getAnkiFieldMapping]), so renaming a
 * constant is a breaking change for already-saved user mappings.
 */
enum class ContentSource(
    @StringRes val labelRes: Int,
    @StringRes val descriptionRes: Int,
    val kind: Kind = Kind.CONTENT,
    /** Label used when [labelRes] is 0 (resource not yet in strings.xml). */
    val literalLabel: String? = null,
    /** Description used when [descriptionRes] is 0. */
    val literalDescription: String? = null,
) {
    NONE                 (R.string.anki_content_none,
                          R.string.anki_content_none_desc),
    // EXPRESSION is the plain headword text (no brackets). It maps to
    // template fields rendered raw via `{{Expression}}` /
    // `{{TargetWord}}` etc — e.g. Lapis's vocab-card FRONT, which has
    // no `{{furigana:}}` filter and would otherwise display literal
    // `[reading]` markup. EXPRESSION_FURIGANA below carries the
    // bracketed variant for furigana-filtered fields.
    EXPRESSION           (R.string.anki_content_expression,
                          R.string.anki_content_expression_desc),
    EXPRESSION_FURIGANA  (R.string.anki_content_expression_furigana,
                          R.string.anki_content_expression_furigana_desc),
    READING              (R.string.anki_content_reading,
                          R.string.anki_content_reading_desc),
    // SENTENCE is the plain sentence text with `<b>` around each
    // highlighted-word surface. For template fields rendered raw via
    // `{{Sentence}}` — JPMN renders the Sentence field that way on
    // every card type — putting bracketed content there shows literal
    // `[reading]` markup. SENTENCE_FURIGANA below carries the
    // bracketed + `<wbr>` variant for furigana-filtered fields.
    SENTENCE             (R.string.anki_content_sentence,
                          R.string.anki_content_sentence_desc),
    SENTENCE_FURIGANA    (R.string.anki_content_sentence_furigana,
                          R.string.anki_content_sentence_furigana_desc),
    SENTENCE_TRANSLATION (R.string.anki_content_sentence_translation,
                          R.string.anki_content_sentence_translation_desc),
    DEFINITION           (R.string.anki_content_definition,
                          R.string.anki_content_definition_desc),
    EXAMPLE_SENTENCES    (R.string.anki_content_examples,
                          R.string.anki_content_examples_desc),
    PICTURE              (R.string.anki_content_picture,
                          R.string.anki_content_picture_desc),
    WORD_AUDIO           (R.string.anki_content_word_audio,
                          R.string.anki_content_word_audio_desc),
    SENTENCE_AUDIO       (R.string.anki_content_sentence_audio,
                          R.string.anki_content_sentence_audio_desc),
    FREQUENCY            (R.string.anki_content_frequency,
                          R.string.anki_content_frequency_desc),
    PART_OF_SPEECH       (R.string.anki_content_part_of_speech,
                          R.string.anki_content_part_of_speech_desc),
    WORDS_TABLE          (R.string.anki_content_words_table,
                          R.string.anki_content_words_table_desc),
    // The user's own free-text note for the card, typed on the review
    // sheet; "" on a one-tap send, which has no sheet.
    NOTES                (R.string.anki_content_notes,
                          R.string.anki_content_notes_desc),

    // Yomitan-derived (JA) sources for mining-note pitch/frequency slots,
    // populated post-lookup from Headword.pitch / .frequencies.
    //  - PITCH_POSITION fills Lapis `PitchPosition` AND JPMN `PAOverride`
    //    (identical comma-separated downstep string; both accept it raw).
    //  - The two frequency-LIST sources differ ONLY by target template's
    //    expected markup: FREQUENCY_VALUES is Lapis's <ul> (the card splits
    //    on commas, so we ship a pre-built list); FREQUENCY_STYLIZED is
    //    JPMN's private `frequencies__group` HTML (a plain list renders
    //    wrong there). Each is its own source because one string can't be
    //    both shapes.
    //  - FREQUENCY_HARMONIC is the numeric sort field (Lapis `FreqSort` /
    //    JPMN `FrequencySort`).
    // Distinct from FREQUENCY above (the ★ stars from the 0–5 pack score),
    // which stays for cross-language star ratings.
    PITCH_POSITION       (R.string.anki_content_pitch_position,
                          R.string.anki_content_pitch_position_desc),
    FREQUENCY_VALUES     (R.string.anki_content_frequency_values,
                          R.string.anki_content_frequency_values_desc),
    FREQUENCY_STYLIZED   (R.string.anki_content_frequency_stylized,
                          R.string.anki_content_frequency_stylized_desc),
    FREQUENCY_HARMONIC   (R.string.anki_content_frequency_harmonic,
                          R.string.anki_content_frequency_harmonic_desc),

    // The word's definitions in Yomitan's own card markup
    // ([CardGlossary.yomitanHtml]), for note types made for Yomitan, which
    // style that markup and script against it themselves. Two sources
    // because such a note type splits them the way Lapis does:
    // GLOSSARY_PRIMARY is the first dictionary alone (Lapis
    // `MainDefinition`), GLOSSARY every dictionary (Lapis `Glossary`).
    // Distinct from DEFINITION above, which is OUR panel, self-styled, for
    // a note type with no CSS for either shape.
    GLOSSARY             (R.string.anki_content_glossary,
                          R.string.anki_content_glossary_desc),
    GLOSSARY_PRIMARY     (R.string.anki_content_glossary_primary,
                          R.string.anki_content_glossary_primary_desc),

    // Cloze support: the field rendered through `{{cloze:...}}` gets the
    // sentence (or word) with the target wrapped in `{{c1::...}}`,
    // `{{c2::...}}` and so on; the back side can take a ready-made
    // translation + definition block in one field. Literal labels keep the
    // source picker readable until matching string resources are added
    // (see docs/ANKI_CARD_TOOLS_AUDIT.md).
    // Listening: an audio-only front (the [sound:...] tag for the card's
    // word or sentence, with no credit line and no text) and one field
    // holding everything that reveals the answer (word/sentence, reading,
    // translation, definition, grammar, words table, examples, note,
    // picture).
    AUDIO_FRONT          (0, 0,
                          literalLabel = "Audio only (listening front)",
                          literalDescription = "Only the card's audio for a listening front: sentence audio on sentence " +
                              "cards, word audio on word cards. Example: [sound:pt_sentence.mp3]. Audio is generated " +
                              "automatically when a card type uses this source."),
    LISTENING_BACK       (0, 0,
                          literalLabel = "Listening back (all reveal content)",
                          literalDescription = "Everything that reveals the answer on the back: picture, word or sentence, " +
                              "reading, translation, definition, grammar notes, words table, examples and your note."),
    GRAMMAR              (0, 0,
                          literalLabel = "Grammar notes",
                          literalDescription = "Grammar points recognised in the sentence (or in the word's example " +
                              "sentence), rendered as a short list. Empty when no grammar is found."),

    CLOZE                (0, 0,
                          literalLabel = "Cloze deletion",
                          literalDescription = "The sentence with the highlighted word wrapped as an Anki cloze deletion. " +
                              "Example: 友達に{{c1::聞いた}}. Several highlighted words become c1, c2, c3, one card each; " +
                              "a word card cloze-deletes the word itself."),
    CLOZE_BACK_EXTRA     (0, 0,
                          literalLabel = "Cloze back extra",
                          literalDescription = "Extra content for the back of a cloze card: the sentence translation, the " +
                              "highlighted word's definition and your typed note (a word card shows its reading, " +
                              "definition and note)."),
    // One audio slot for custom note types that carry a single Audio field:
    // the word audio on word cards, the sentence audio on sentence cards.
    CARD_AUDIO           (0, 0,
                          literalLabel = "Card audio (word or sentence)",
                          literalDescription = "The card's own audio: word audio on word cards, sentence audio on sentence cards."),

    // Card-type state flags. Each emits literal "x" when its mode
    // condition fires (computed inside AnkiCardOutputBuilder), empty
    // string otherwise. Lets users opt their template's "Is*Card"
    // fields into PT's mode signal without writing template logic.
    VOCABULARY_CARD_FLAG        (R.string.anki_content_flag_vocabulary,
                                 R.string.anki_content_flag_vocabulary_desc,
                                 Kind.FLAG),
    SENTENCE_CARD_FLAG          (R.string.anki_content_flag_sentence,
                                 R.string.anki_content_flag_sentence_desc,
                                 Kind.FLAG),
    TARGETED_SENTENCE_CARD_FLAG (R.string.anki_content_flag_targeted_sentence,
                                 R.string.anki_content_flag_targeted_sentence_desc,
                                 Kind.FLAG),
    ALWAYS_ON_MARKER            (R.string.anki_content_flag_always_on,
                                 R.string.anki_content_flag_always_on_desc,
                                 Kind.FLAG);

    /** Two visual groups for the source picker:
     *  - CONTENT: substantive content sources
     *  - FLAG: card-type state markers whose value is "x" / empty
     */
    enum class Kind { CONTENT, FLAG }

    /** Localized label, or the literal fallback for sources whose string
     *  resource has not been added yet. */
    fun label(ctx: Context): String =
        if (labelRes != 0) ctx.getString(labelRes) else literalLabel.orEmpty()

    /** Localized description, or the literal fallback. */
    fun description(ctx: Context): String =
        if (descriptionRes != 0) ctx.getString(descriptionRes) else literalDescription.orEmpty()
}

/**
 * Structured output values built by [AnkiCardOutputBuilder] from the
 * current sheet state. The send-time dispatcher pairs these against the
 * user's saved field mapping via [valueFor]. Each value is a
 * pre-rendered string (HTML where appropriate) ready to be written
 * verbatim into a note field.
 */
data class CardOutputs(
    val expression: String,
    val expressionFurigana: String,
    val reading: String,
    val sentence: String,
    val sentenceFurigana: String,
    val sentenceTranslation: String,
    val picture: String,
    val wordAudio: String,
    val sentenceAudio: String,
    val definition: String,
    val examples: String,
    val frequency: String,
    val partOfSpeech: String,
    val wordsTable: String,
    /** The user's typed note, as a field value ([notesFieldHtml]). */
    val notes: String,
    /** Every dictionary's definitions in Yomitan's markup. */
    val glossary: String,
    /** The first dictionary's definitions in Yomitan's markup. */
    val glossaryPrimary: String,
    val pitchPosition: String,
    val frequencyValues: String,
    val frequencyStylized: String,
    val frequencyHarmonic: String,
    val vocabularyCardFlag: String,
    val sentenceCardFlag: String,
    val targetedSentenceCardFlag: String,
    val alwaysOnMarker: String,
    /** Cloze-ready text for the `{{cloze:...}}` field ([ContentSource.CLOZE]). */
    val cloze: String = "",
    /** Translation + definition block for a cloze model's back field. */
    val clozeBackExtra: String = "",
    /** Mode-aware single audio slot ([ContentSource.CARD_AUDIO]). */
    val cardAudio: String = "",
    /** Raw `[sound:...]` tag only, for an audio-only listening front. */
    val audioFront: String = "",
    /** Grammar notes HTML ([ContentSource.GRAMMAR]); "" when none found. */
    val grammar: String = "",
    /** Everything-revealed back block ([ContentSource.LISTENING_BACK]). */
    val listeningBack: String = "",
)

fun CardOutputs.valueFor(source: ContentSource): String = when (source) {
    ContentSource.NONE                        -> ""
    ContentSource.EXPRESSION                  -> expression
    ContentSource.EXPRESSION_FURIGANA         -> expressionFurigana
    ContentSource.READING                     -> reading
    ContentSource.SENTENCE                    -> sentence
    ContentSource.SENTENCE_FURIGANA           -> sentenceFurigana
    ContentSource.SENTENCE_TRANSLATION        -> sentenceTranslation
    ContentSource.DEFINITION                  -> definition
    ContentSource.EXAMPLE_SENTENCES           -> examples
    ContentSource.PICTURE                     -> picture
    ContentSource.WORD_AUDIO                  -> wordAudio
    ContentSource.SENTENCE_AUDIO              -> sentenceAudio
    ContentSource.FREQUENCY                   -> frequency
    ContentSource.PART_OF_SPEECH              -> partOfSpeech
    ContentSource.WORDS_TABLE                 -> wordsTable
    ContentSource.NOTES                       -> notes
    ContentSource.GLOSSARY                    -> glossary
    ContentSource.GLOSSARY_PRIMARY            -> glossaryPrimary
    ContentSource.PITCH_POSITION              -> pitchPosition
    ContentSource.FREQUENCY_VALUES            -> frequencyValues
    ContentSource.FREQUENCY_STYLIZED          -> frequencyStylized
    ContentSource.FREQUENCY_HARMONIC          -> frequencyHarmonic
    ContentSource.VOCABULARY_CARD_FLAG        -> vocabularyCardFlag
    ContentSource.SENTENCE_CARD_FLAG          -> sentenceCardFlag
    ContentSource.TARGETED_SENTENCE_CARD_FLAG -> targetedSentenceCardFlag
    ContentSource.ALWAYS_ON_MARKER            -> alwaysOnMarker
    ContentSource.CLOZE                       -> cloze
    ContentSource.CLOZE_BACK_EXTRA            -> clozeBackExtra
    ContentSource.CARD_AUDIO                  -> cardAudio
    ContentSource.AUDIO_FRONT                 -> audioFront
    ContentSource.LISTENING_BACK              -> listeningBack
    ContentSource.GRAMMAR                     -> grammar
}

/**
 * Which review-sheet flow a card came from. Word cards leave
 * sentence/translation empty; sentence cards leave part-of-speech
 * empty. The mode also controls Basic-shape template defaults (Front =
 * EXPRESSION in word mode, SENTENCE in sentence mode).
 */
enum class CardMode { WORD, SENTENCE }
