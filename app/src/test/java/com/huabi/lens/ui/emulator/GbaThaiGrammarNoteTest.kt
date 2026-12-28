package com.huabi.lens.ui.emulator

import com.huabi.lens.grammar.GrammarExample
import com.huabi.lens.grammar.GrammarPoint
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Thai grammar points share the pinyin/romaji slots with Chinese points:
 * [GrammarPoint.romaji] holds the Thai romanization and
 * [GrammarExample.pinyin] holds the example romanization, while
 * [GrammarExample.furigana] stays empty. The emulator grammar tab must not
 * run Japanese ruby-markup conversion over Thai text.
 */
class GbaThaiGrammarNoteTest {

    private fun thaiPoint(
        id: String = "th-khrap",
        pattern: String = "ครับ",
        reading: String = "",
        romaji: String = "khrap",
        examples: List<GrammarExample> = listOf(
            GrammarExample(
                ja = "สวัสดีครับ",
                furigana = "",
                en = "Hello (polite, male speaker).",
                pinyin = "sawatdi khrap",
            ),
        ),
        language: String = "th",
        langTag: String = "th",
    ) = GrammarPoint(
        id = id,
        pattern = pattern,
        reading = reading,
        romaji = romaji,
        level = "A1",
        meaning = "polite sentence-final particle (male speaker)",
        formation = "Statement + ครับ",
        notes = "Softens a statement or marks it as polite.",
        examples = examples,
        tags = listOf("particle", "polite"),
        language = language,
        anchor = pattern,
        langTag = langTag,
    )

    @Test
    fun `thai grammar point keeps romanization and example pinyin`() {
        val note = GbaTextAnalyzer.grammarNoteFrom(thaiPoint())

        assertEquals("th-khrap", note.id)
        assertEquals("ครับ", note.pattern)
        assertEquals("khrap", note.reading)
        assertEquals("polite sentence-final particle (male speaker)", note.meaning)
        assertEquals("Statement + ครับ", note.formation)
        assertEquals("Softens a statement or marks it as polite.", note.notes)
        assertEquals(1, note.examples.size)
        assertEquals("สวัสดีครับ", note.examples[0].text)
        assertEquals("sawatdi khrap", note.examples[0].reading)
        assertEquals("Hello (polite, male speaker).", note.examples[0].translation)
    }

    @Test
    fun `thai example reading comes from pinyin and never runs furigana conversion`() {
        val point = thaiPoint(
            examples = listOf(
                GrammarExample(
                    ja = "ฉันกินข้าว",
                    furigana = "{กิน|kin}",
                    en = "I eat rice.",
                    pinyin = "chan kin khao",
                ),
                GrammarExample(
                    ja = "ไปไหนมา",
                    furigana = "{ไป|pai}",
                    en = "Where have you been?",
                    pinyin = "",
                ),
            ),
        )

        val note = GbaTextAnalyzer.grammarNoteFrom(point)

        assertEquals("chan kin khao", note.examples[0].reading)
        // No pinyin means no reading for Thai; the furigana slot is ignored
        // because Thai examples are not Japanese ruby markup.
        assertEquals("", note.examples[1].reading)
        assertEquals("ฉันกินข้าว", note.examples[0].text)
        assertEquals("I eat rice.", note.examples[0].translation)
    }

    @Test
    fun `thai pattern reading falls back to reading only when romaji is empty`() {
        val withReading = thaiPoint(
            pattern = "จะ",
            reading = "จะ",
            romaji = "",
            examples = emptyList(),
        )
        assertEquals("จะ", GbaTextAnalyzer.grammarNoteFrom(withReading).reading)

        val blankBoth = thaiPoint(
            pattern = "จะ",
            reading = "",
            romaji = "",
            examples = emptyList(),
        )
        assertEquals("", GbaTextAnalyzer.grammarNoteFrom(blankBoth).reading)
    }

    @Test
    fun `thai is detected from language or langTag without changing chinese and japanese`() {
        val taggedOnly = thaiPoint(language = "ja", langTag = "th")
        assertEquals("khrap", GbaTextAnalyzer.grammarNoteFrom(taggedOnly).reading)

        val japanese = thaiPoint(
            pattern = "〜ている",
            reading = "ている",
            romaji = "te iru",
            examples = listOf(
                GrammarExample(
                    ja = "私は本を読んでいます。",
                    furigana = "{私|わたし}は{本|ほん}を{読|よ}んでいます。",
                    en = "I am reading a book.",
                ),
            ),
            language = "ja",
            langTag = "ja",
        )
        val jaNote = GbaTextAnalyzer.grammarNoteFrom(japanese)
        assertEquals("ている", jaNote.reading)
        assertEquals("私(わたし)は本(ほん)を読(よ)んでいます。", jaNote.examples[0].reading)

        val chinese = thaiPoint(
            pattern = "能 + 动词",
            reading = "",
            romaji = "néng + dòngcí",
            examples = listOf(
                GrammarExample(
                    ja = "我能说中文。",
                    furigana = "",
                    en = "I can speak Chinese.",
                    pinyin = "wǒ néng shuō zhōngwén",
                ),
            ),
            language = "zh",
            langTag = "zh-Hans",
        )
        val zhNote = GbaTextAnalyzer.grammarNoteFrom(chinese)
        assertEquals("néng + dòngcí", zhNote.reading)
        assertEquals("wǒ néng shuō zhōngwén", zhNote.examples[0].reading)
    }
}
