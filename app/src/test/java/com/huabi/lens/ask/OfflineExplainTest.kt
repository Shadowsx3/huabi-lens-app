package com.huabi.lens.ask

import com.huabi.lens.dictionary.jiten.JitenGrammarNote
import com.huabi.lens.grammar.GrammarPoint
import com.huabi.lens.language.InflectedForm
import com.huabi.lens.language.InflectionTag
import com.huabi.lens.model.HanziDetail
import com.huabi.lens.model.HanziEntry
import com.huabi.lens.model.KanjiDetail
import com.huabi.lens.ui.SenseDisplay
import com.huabi.lens.ui.WordDefinitionData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [OfflineExplain]: the deterministic, offline "how is this word used"
 * explanation built only from local dictionary, inflection, grammar,
 * character and numeric data. Pure JVM; no Android resources or network.
 */
class OfflineExplainTest {

    private fun grammarPoint(
        pattern: String,
        meaning: String,
        formation: String = "",
        level: String = "N5",
        language: String = "ja",
        anchor: String = "",
        id: String = pattern,
    ) = GrammarPoint(
        id = id,
        pattern = pattern,
        reading = "",
        romaji = "",
        level = level,
        meaning = meaning,
        formation = formation,
        notes = "",
        examples = emptyList(),
        tags = emptyList(),
        language = language,
        anchor = anchor,
    )

    private fun section(out: OfflineExplanation, kind: OfflineSectionKind): OfflineSection? =
        out.sections.firstOrNull { it.kind == kind }

    private fun sectionText(out: OfflineExplanation, kind: OfflineSectionKind): String =
        section(out, kind)?.lines?.joinToString("\n").orEmpty()

    private val competitorNames = listOf(
        "Bunpro", "Wanikani", "WaniKani", "Yomitan", "Sluka", "Jiten", "Satori", "Migaku", "Kanshudo", "Jisho",
    )

    private fun assertClean(out: OfflineExplanation) {
        val all = buildString {
            append(out.title).append('\n')
            out.lines.forEach { append(it).append('\n') }
            append(out.detail.orEmpty())
        }
        assertTrue("lines must not be empty: $all", out.lines.isNotEmpty())
        assertFalse("em dash leaked: $all", all.contains('\u2014'))
        assertFalse("en dash leaked: $all", all.contains('\u2013'))
        for (name in competitorNames) {
            assertFalse("competitor name $name leaked: $all", all.contains(name, ignoreCase = true))
        }
        if (out.detail != null) assertEquals(out.lines.joinToString("\n"), out.detail)
    }

    @Test
    fun `inflected japanese verb in sentence shows class senses form grammar and role`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "猫が魚を食べた。",
                word = "食べる",
                reading = "たべる",
                surfaces = listOf("食べた"),
                languageCode = "ja",
                senses = listOf(
                    OfflineSense(
                        pos = listOf("Ichidan verb", "transitive verb"),
                        definition = "to eat; to have (a meal)",
                    ),
                ),
                inflectedForms = listOf(InflectedForm("食べた", listOf(InflectionTag.TA))),
                jitenGrammar = listOf(
                    "食べた → 食べる · past tense",
                    "食べた → 食べる · ichidan verb (-る)",
                ),
                grammarPoints = listOf(grammarPoint("〜た", "past tense", "Verb stem + た")),
            ),
        )

        assertEquals("食べる (たべる)", out.title)
        assertEquals(0, out.fittedSenseIndex)
        assertFalse(out.uncertain)
        assertEquals("Ichidan verb · Transitive", sectionText(out, OfflineSectionKind.WORD_CLASS))
        val senses = sectionText(out, OfflineSectionKind.DICTIONARY_SENSES)
        assertTrue(senses, senses.contains("1. (Ichidan verb · Transitive) to eat; to have (a meal)"))
        assertTrue(senses, senses.contains("Fits here: 1. (Ichidan verb · Transitive) to eat"))
        val role = sectionText(out, OfflineSectionKind.SENTENCE_ROLE)
        assertTrue(role, role.contains("食べた: predicate of the sentence"))
        val inflection = sectionText(out, OfflineSectionKind.INFLECTION)
        assertTrue(inflection, inflection.contains("食べた · -た"))
        assertTrue(inflection, inflection.contains("-た: happened before now, or is done"))
        assertTrue(inflection, inflection.contains("食べた → 食べる: past tense → ichidan verb (-る)"))
        val grammar = sectionText(out, OfflineSectionKind.SENTENCE_GRAMMAR)
        assertTrue(grammar, grammar.contains("〜た (N5) · past tense"))
        assertTrue(grammar, grammar.contains("Formation: Verb stem + た"))
        assertTrue(out.lines.contains("Form breakdown"))
        assertTrue(out.lines.contains("Grammar in this sentence"))
        assertClean(out)
    }

    @Test
    fun `i-adjective sentence shows class tense and polite predicate role`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "この本は高かったです。",
                word = "高い",
                reading = "たかい",
                surfaces = listOf("高かった"),
                senses = listOf(OfflineSense(pos = listOf("I-adjective"), definition = "expensive; tall; high")),
                inflectedForms = listOf(InflectedForm("高かった", listOf(InflectionTag.TA))),
                jitenGrammar = listOf(
                    "高かった → 高い · past tense",
                    "高かった → 高い · i-adjective (ends in い)",
                ),
                grammarPoints = listOf(grammarPoint("〜は", "topic marker", "Noun + は")),
            ),
        )

        assertEquals("高い (たかい)", out.title)
        assertEquals("I-adjective", sectionText(out, OfflineSectionKind.WORD_CLASS))
        assertEquals(0, out.fittedSenseIndex)
        val role = sectionText(out, OfflineSectionKind.SENTENCE_ROLE)
        assertTrue(role, role.contains("高かった + です: predicate of the sentence"))
        val inflection = sectionText(out, OfflineSectionKind.INFLECTION)
        assertTrue(inflection, inflection.contains("高かった · -た"))
        assertTrue(inflection, inflection.contains("i-adjective (ends in い)"))
        val grammar = sectionText(out, OfflineSectionKind.SENTENCE_GRAMMAR)
        assertTrue(grammar, grammar.contains("〜は (N5) · topic marker"))
        assertTrue(grammar, grammar.contains("Formation: Noun + は"))
        assertFalse(out.uncertain)
        assertClean(out)
    }

    @Test
    fun `noun with particle and sentence grammar shows role and formation for each point`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "学生は図書館で勉強します。",
                word = "学生",
                reading = "がくせい",
                surfaces = listOf("学生"),
                senses = listOf(OfflineSense(pos = listOf("Noun"), definition = "student")),
                grammarPoints = listOf(
                    grammarPoint("〜は", "topic marker", "Noun + は"),
                    grammarPoint("〜で", "place of an action", "Noun + で"),
                ),
            ),
        )

        assertEquals("学生 (がくせい)", out.title)
        assertEquals("Noun", sectionText(out, OfflineSectionKind.WORD_CLASS))
        assertEquals(0, out.fittedSenseIndex)
        val role = sectionText(out, OfflineSectionKind.SENTENCE_ROLE)
        assertTrue(role, role.contains("学生 + は: marks the topic"))
        assertFalse(out.uncertain)
        val grammar = sectionText(out, OfflineSectionKind.SENTENCE_GRAMMAR)
        assertTrue(grammar, grammar.contains("〜は (N5) · topic marker"))
        assertTrue(grammar, grammar.contains("Formation: Noun + は"))
        assertTrue(grammar, grammar.contains("〜で (N5) · place of an action"))
        assertTrue(grammar, grammar.contains("Formation: Noun + で"))
        assertClean(out)
    }

    @Test
    fun `noun before copula is a predicate and desu is not read as particle de`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "私は学生です。",
                word = "学生",
                reading = "がくせい",
                surfaces = listOf("学生"),
                senses = listOf(OfflineSense(pos = listOf("Noun"), definition = "student")),
            ),
        )

        val role = sectionText(out, OfflineSectionKind.SENTENCE_ROLE)
        assertTrue(role, role.contains("学生 + です: predicate of the sentence with the copula"))
        assertFalse("です must not be read as particle で", role.contains("学生 + で:"))
        assertFalse(out.uncertain)
        assertClean(out)
    }

    @Test
    fun `te iru form reports aspect and the kana chain`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "彼は今食べている。",
                word = "食べる",
                reading = "たべる",
                surfaces = listOf("食べている"),
                senses = listOf(OfflineSense(pos = listOf("Ichidan verb"), definition = "to eat")),
                inflectedForms = listOf(InflectedForm("食べている", listOf(InflectionTag.TE, InflectionTag.IRU))),
                jitenGrammar = listOf("食べている → 食べる · teiru (ている: ongoing action or state)"),
            ),
        )

        val inflection = sectionText(out, OfflineSectionKind.INFLECTION)
        assertTrue(inflection, inflection.contains("食べている · -て « -いる"))
        assertTrue(inflection, inflection.contains("-いる: is doing / has done, after て"))
        assertTrue(inflection, inflection.contains("teiru (ている: ongoing action or state)"))
        val role = sectionText(out, OfflineSectionKind.SENTENCE_ROLE)
        assertTrue(role, role.contains("食べている: predicate of the sentence"))
        assertTrue(role, role.contains("ている: ongoing action or resulting state."))
        assertClean(out)
    }

    @Test
    fun `fitted sense follows the word class shown by form analysis`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "彼はパンを食べた。",
                word = "食べる",
                reading = "たべる",
                surfaces = listOf("食べた"),
                senses = listOf(
                    OfflineSense(pos = listOf("Noun"), definition = "food"),
                    OfflineSense(pos = listOf("Ichidan verb"), definition = "to eat"),
                ),
                inflectedForms = listOf(InflectedForm("食べた", listOf(InflectionTag.TA))),
                jitenGrammar = listOf(
                    "食べた → 食べる · past tense",
                    "食べた → 食べる · ichidan verb (-る)",
                ),
            ),
        )

        assertEquals(1, out.fittedSenseIndex)
        val senses = sectionText(out, OfflineSectionKind.DICTIONARY_SENSES)
        assertTrue(senses, senses.contains("1. (Noun) food"))
        assertTrue(senses, senses.contains("2. (Ichidan verb) to eat"))
        assertTrue(senses, senses.contains("Fits here: 2. (Ichidan verb) to eat"))
        assertFalse(out.uncertain)
        assertClean(out)
    }

    @Test
    fun `sense list is capped and says how many are hidden`() {
        val senses = listOf(
            OfflineSense(pos = listOf("Noun"), definition = "sense one"),
            OfflineSense(pos = listOf("Noun"), definition = "sense two"),
            OfflineSense(pos = listOf("Noun"), definition = "sense three"),
            OfflineSense(pos = listOf("Noun"), definition = "sense four"),
            OfflineSense(pos = listOf("Noun"), definition = "sense five"),
        )
        val out = OfflineExplain.build(OfflineExplainInput(word = "語", senses = senses))

        val text = sectionText(out, OfflineSectionKind.DICTIONARY_SENSES)
        assertTrue(text, text.contains("1. (Noun) sense one"))
        assertTrue(text, text.contains("3. (Noun) sense three"))
        assertFalse(text, text.contains("sense four"))
        assertTrue(text, text.contains("...and 2 more senses."))
        assertEquals(0, out.fittedSenseIndex)
        assertClean(out)
    }

    @Test
    fun `missing dictionary entry still explains characters and the particle role`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "星と深淵を目指せ。",
                word = "深淵",
                reading = "しんえん",
                surfaces = listOf("深淵"),
                characters = listOf(
                    KanjiDetail(
                        literal = '深',
                        meanings = listOf("deep", "profound"),
                        meaningsLang = "en",
                        onReadings = listOf("シン"),
                        kunReadings = listOf("ふか.い"),
                        jlpt = 3,
                        grade = 3,
                        strokeCount = 11,
                    ),
                    KanjiDetail(
                        literal = '淵',
                        meanings = listOf("abyss", "edge"),
                        meaningsLang = "en",
                        onReadings = listOf("エン"),
                        kunReadings = listOf("ふち", "ぶち"),
                        jlpt = 2,
                        grade = 0,
                        strokeCount = 12,
                    ),
                ),
            ),
        )

        assertEquals("深淵 (しんえん)", out.title)
        assertNull(out.fittedSenseIndex)
        val senses = sectionText(out, OfflineSectionKind.DICTIONARY_SENSES)
        assertTrue(senses, senses.contains("No dictionary entry was found for this word."))
        val role = sectionText(out, OfflineSectionKind.SENTENCE_ROLE)
        assertTrue(role, role.contains("深淵 + を: marks the direct object of the verb."))
        val chars = sectionText(out, OfflineSectionKind.CHARACTERS)
        assertTrue(chars, chars.contains("深: deep, profound · On: シン · Kun: ふか.い · Strokes: 11 · JLPT N3 · Grade: 3"))
        assertTrue(chars, chars.contains("淵: abyss, edge · On: エン · Kun: ふち, ぶち · Strokes: 12 · JLPT N2"))
        assertNull(section(out, OfflineSectionKind.INFLECTION))
        assertFalse(out.uncertain)
        assertClean(out)
    }

    @Test
    fun `numeric counter word without a dictionary entry shows reading kind counter and value`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "旅に3日かかった。",
                word = "3日",
                surfaces = listOf("3日"),
            ),
        )

        val number = sectionText(out, OfflineSectionKind.NUMBER)
        assertTrue(number, number.contains("3日 · みっか"))
        assertTrue(number, number.contains("Kind: counter"))
        assertTrue(number, number.contains("Counter: 日"))
        assertTrue(number, number.contains("Value: 3"))
        assertEquals("Numeral · Counter", sectionText(out, OfflineSectionKind.WORD_CLASS))
        assertNull(section(out, OfflineSectionKind.DICTIONARY_SENSES))
        assertFalse(out.uncertain)
        assertClean(out)
    }

    @Test
    fun `korean word uses dictionary facts and cautions when the inflected form is unanalysed`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "저는 한국어를 공부했습니다.",
                word = "공부하다",
                surfaces = listOf("공부했습니다"),
                languageCode = "ko",
                senses = listOf(OfflineSense(pos = listOf("verb"), definition = "to study")),
            ),
        )

        assertEquals("공부하다", out.title)
        assertEquals("Verb", sectionText(out, OfflineSectionKind.WORD_CLASS))
        val senses = sectionText(out, OfflineSectionKind.DICTIONARY_SENSES)
        assertTrue(senses, senses.contains("1. (Verb) to study"))
        assertEquals(0, out.fittedSenseIndex)
        assertNull(section(out, OfflineSectionKind.SENTENCE_ROLE))
        assertNull(section(out, OfflineSectionKind.SENTENCE_GRAMMAR))
        assertNull(section(out, OfflineSectionKind.INFLECTION))
        assertTrue(out.uncertain)
        val caution = sectionText(out, OfflineSectionKind.CAUTION)
        assertTrue(caution, caution.contains("No form analysis is available for 공부했습니다"))
        assertTrue(caution, caution.contains("non-standard form of 공부하다"))
        assertClean(out)
    }

    @Test
    fun `korean word matching its surface has no form caution`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "학생이 교실에 있다.",
                word = "학생",
                surfaces = listOf("학생"),
                languageCode = "ko",
                senses = listOf(OfflineSense(pos = listOf("noun"), definition = "student")),
            ),
        )

        assertEquals("Noun", sectionText(out, OfflineSectionKind.WORD_CLASS))
        assertTrue(sectionText(out, OfflineSectionKind.DICTIONARY_SENSES).contains("student"))
        assertNull(section(out, OfflineSectionKind.CAUTION))
        assertNull(section(out, OfflineSectionKind.SENTENCE_ROLE))
        assertFalse(out.uncertain)
        assertClean(out)
    }

    @Test
    fun `chinese word shows hanzi breakdown and grammar matched from the bundled database`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "我把书放在桌子上了。",
                word = "书",
                reading = "shū",
                surfaces = listOf("书"),
                languageCode = "zh",
                senses = listOf(OfflineSense(pos = listOf("noun"), definition = "book; letter; document")),
                characters = listOf(
                    HanziDetail(
                        literal = '书',
                        entries = listOf(HanziEntry(readings = listOf("shū"), meanings = listOf("book", "letter", "document"))),
                        isCommon = true,
                        freqScore = 5,
                    ),
                ),
            ),
        )

        assertEquals("书 (shū)", out.title)
        assertEquals("Noun", sectionText(out, OfflineSectionKind.WORD_CLASS))
        val chars = sectionText(out, OfflineSectionKind.CHARACTERS)
        assertTrue(chars, chars.contains("书 (shū): book; letter; document"))
        val grammar = sectionText(out, OfflineSectionKind.SENTENCE_GRAMMAR)
        assertTrue(grammar, grammar.contains("把 + 宾语 + 动词"))
        assertTrue(grammar, grammar.contains("disposal construction"))
        assertTrue(grammar, grammar.contains("Formation: Subject + 把 + Object + Verb + result/direction/了"))
        assertNull("Japanese particle heuristics must not run for Chinese", section(out, OfflineSectionKind.SENTENCE_ROLE))
        assertEquals(0, out.fittedSenseIndex)
        assertFalse(out.uncertain)
        assertClean(out)
    }

    @Test
    fun `traditional chinese sentence keeps traditional display and hanzi`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "我把書放在桌子上了。",
                word = "書",
                reading = "shū",
                surfaces = listOf("書"),
                languageCode = "zh-Hant",
                senses = listOf(OfflineSense(pos = listOf("noun"), definition = "book")),
                characters = listOf(
                    HanziDetail(
                        literal = '書',
                        entries = listOf(HanziEntry(readings = listOf("shū"), meanings = listOf("book"))),
                        isCommon = true,
                        freqScore = 5,
                    ),
                ),
            ),
        )

        val grammar = sectionText(out, OfflineSectionKind.SENTENCE_GRAMMAR)
        assertTrue(grammar, grammar.contains("把"))
        assertTrue(grammar, grammar.contains("HSK"))
        assertTrue(sectionText(out, OfflineSectionKind.CHARACTERS).contains("書 (shū): book"))
        assertNull(section(out, OfflineSectionKind.SENTENCE_ROLE))
        assertClean(out)
    }

    @Test
    fun `other languages keep to dictionary facts without japanese heuristics`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "She reads books.",
                word = "read",
                surfaces = listOf("reads"),
                languageCode = "en",
                senses = listOf(OfflineSense(pos = listOf("verb"), definition = "to look at and understand words")),
            ),
        )

        assertEquals("read", out.title)
        assertEquals("Verb", sectionText(out, OfflineSectionKind.WORD_CLASS))
        assertTrue(sectionText(out, OfflineSectionKind.DICTIONARY_SENSES).contains("to look at and understand words"))
        assertNull(section(out, OfflineSectionKind.SENTENCE_ROLE))
        assertNull(section(out, OfflineSectionKind.INFLECTION))
        assertNull(section(out, OfflineSectionKind.SENTENCE_GRAMMAR))
        assertNull(section(out, OfflineSectionKind.CAUTION))
        assertFalse(out.uncertain)
        assertClean(out)
    }

    @Test
    fun `ambiguous passive or potential and casual forms carry cautions`() {
        val ambiguous = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "扉が開けられた。",
                word = "開ける",
                reading = "あける",
                surfaces = listOf("開けられた"),
                senses = listOf(OfflineSense(pos = listOf("Ichidan verb", "transitive verb"), definition = "to open")),
                inflectedForms = listOf(
                    InflectedForm("開けられた", listOf(InflectionTag.POTENTIAL_OR_PASSIVE, InflectionTag.TA)),
                ),
            ),
        )
        assertTrue(ambiguous.uncertain)
        val ambiguousCaution = sectionText(ambiguous, OfflineSectionKind.CAUTION)
        assertTrue(ambiguousCaution, ambiguousCaution.contains("can be passive or potential"))
        assertTrue(
            sectionText(ambiguous, OfflineSectionKind.INFLECTION)
                .contains("開けられた · Potential or passive « -た"),
        )
        assertClean(ambiguous)

        val casual = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "食べられへん。",
                word = "食べる",
                surfaces = listOf("食べられへん"),
                senses = listOf(OfflineSense(pos = listOf("Ichidan verb"), definition = "to eat")),
                inflectedForms = listOf(InflectedForm("食べられへん", listOf(InflectionTag.KANSAI_BEN_NEGATIVE))),
            ),
        )
        assertTrue(casual.uncertain)
        assertTrue(sectionText(casual, OfflineSectionKind.CAUTION).contains("casual, slang or dialectal"))
        assertTrue(sectionText(casual, OfflineSectionKind.INFLECTION).contains("kansai-ben"))
        assertClean(casual)
    }

    @Test
    fun `unanalysed inflected form is flagged uncertain`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "猫が魚を食べた。",
                word = "食べる",
                reading = "たべる",
                surfaces = listOf("食べた"),
                senses = listOf(OfflineSense(pos = listOf("Ichidan verb"), definition = "to eat")),
            ),
        )

        assertTrue(out.uncertain)
        val caution = sectionText(out, OfflineSectionKind.CAUTION)
        assertTrue(caution, caution.contains("No form analysis is available for 食べた"))
        assertTrue(caution, caution.contains("non-standard form of 食べる"))
        assertNull(section(out, OfflineSectionKind.INFLECTION))
        assertClean(out)
    }

    @Test
    fun `form absent from the sentence is flagged uncertain`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "猫が寝ている。",
                word = "食べる",
                surfaces = listOf("食べた"),
                senses = listOf(OfflineSense(pos = listOf("Ichidan verb"), definition = "to eat")),
                inflectedForms = listOf(InflectedForm("食べた", listOf(InflectionTag.TA))),
            ),
        )

        assertTrue(out.uncertain)
        val caution = sectionText(out, OfflineSectionKind.CAUTION)
        assertTrue(caution, caution.contains("The form 食べた does not appear in the sentence text."))
        assertFalse(caution, caution.contains("No form analysis"))
        assertNull(section(out, OfflineSectionKind.SENTENCE_ROLE))
        assertClean(out)
    }

    @Test
    fun `dynamic text is sanitized of em dashes`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "これは—テストです。",
                word = "テスト",
                surfaces = listOf("テスト"),
                senses = listOf(OfflineSense(pos = listOf("Noun"), definition = "test — an examination")),
                grammarPoints = listOf(grammarPoint("〜は", "topic — marker", "Noun — は")),
            ),
        )

        assertFalse(out.title.contains('\u2014'))
        assertFalse(out.lines.any { it.contains('\u2014') })
        assertFalse(out.detail!!.contains('\u2014'))
        assertTrue(sectionText(out, OfflineSectionKind.DICTIONARY_SENSES).contains("test - an examination"))
        assertTrue(sectionText(out, OfflineSectionKind.SENTENCE_GRAMMAR).contains("Formation: Noun - は"))
        assertTrue(sectionText(out, OfflineSectionKind.SENTENCE_ROLE).contains("テスト + です: predicate of the sentence with the copula"))
        assertClean(out)
    }

    @Test
    fun `caller supplied labels localize headings and resolvers`() {
        val labels = OfflineExplainLabels(
            wordClass = "Clase de palabra",
            dictionarySenses = "Acepciones",
            inThisSentence = "En esta oración",
            formBreakdown = "Desglose de la forma",
            grammarInSentence = "Gramática en la oración",
            characters = "Kanji y hanzi",
            numberAndCounter = "Número y contador",
            caution = "Nota",
            noDictionaryEntry = "No se encontró una entrada para esta palabra.",
            fitsHere = "Encaja aquí",
            formation = "Formación",
            predicateRole = "predicado de la oración",
            posLabel = { tokens -> tokens.joinToString(" + ") { "POS:$it" } },
            particleRole = { particle -> if (particle == "は") "marca el tema" else null },
            tagLabel = { tag -> if (tag == InflectionTag.TA) "pasado" else tag.key },
            tagNote = { tag -> if (tag == InflectionTag.TA) "ocurrió antes de ahora" else null },
            aspectNote = { null },
            moreSenses = { count -> "...y $count acepciones más." },
        )

        val marked = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "学生はここにいる。",
                word = "学生",
                reading = "がくせい",
                surfaces = listOf("学生"),
                senses = listOf(OfflineSense(pos = listOf("Noun"), definition = "estudiante")),
                grammarPoints = listOf(grammarPoint("〜は", "marca de tema", "Sustantivo + は")),
                labels = labels,
            ),
        )
        assertEquals("Clase de palabra", section(marked, OfflineSectionKind.WORD_CLASS)?.heading)
        assertEquals("POS:Noun", sectionText(marked, OfflineSectionKind.WORD_CLASS))
        val senses = sectionText(marked, OfflineSectionKind.DICTIONARY_SENSES)
        assertTrue(senses, senses.contains("1. (POS:Noun) estudiante"))
        assertTrue(senses, senses.contains("Encaja aquí: 1. (POS:Noun) estudiante"))
        val role = sectionText(marked, OfflineSectionKind.SENTENCE_ROLE)
        assertTrue(role, role.contains("学生 + は: marca el tema"))
        val grammar = sectionText(marked, OfflineSectionKind.SENTENCE_GRAMMAR)
        assertTrue(grammar, grammar.contains("Formación: Sustantivo + は"))
        assertTrue(marked.lines.contains("Acepciones"))
        assertTrue(marked.lines.contains("En esta oración"))
        assertTrue(marked.lines.contains("Gramática en la oración"))
        assertFalse(marked.lines.any { it == "Word class" || it == "Dictionary senses" || it == "Formation" })
        assertClean(marked)

        val inflected = OfflineExplain.build(
            OfflineExplainInput(
                word = "高い",
                surfaces = listOf("高かった"),
                senses = listOf(OfflineSense(pos = listOf("I-adjective"), definition = "caro")),
                inflectedForms = listOf(InflectedForm("高かった", listOf(InflectionTag.TA))),
                labels = labels,
            ),
        )
        assertTrue(sectionText(inflected, OfflineSectionKind.WORD_CLASS).contains("POS:I-adjective"))
        val breakdown = sectionText(inflected, OfflineSectionKind.INFLECTION)
        assertTrue(breakdown, breakdown.contains("高かった · pasado"))
        assertTrue(breakdown, breakdown.contains("pasado: ocurrió antes de ahora"))
        assertTrue(inflected.lines.contains("Desglose de la forma"))

        val missing = OfflineExplain.build(OfflineExplainInput(word = "zzz", languageCode = "en", labels = labels))
        assertTrue(sectionText(missing, OfflineSectionKind.DICTIONARY_SENSES).contains("No se encontró una entrada"))
        assertTrue(missing.lines.contains("Acepciones"))
        assertClean(missing)
    }

    @Test
    fun `blank input returns a minimal explanation and never throws`() {
        val empty = OfflineExplain.build(OfflineExplainInput())
        assertEquals("Word", empty.title)
        assertEquals(listOf("No word was given to explain."), empty.lines)
        assertEquals("No word was given to explain.", empty.detail)
        assertTrue(empty.sections.isEmpty())
        assertNull(empty.fittedSenseIndex)
        assertFalse(empty.uncertain)
        assertClean(empty)

        val whitespace = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "   \n\t ",
                word = "  ",
                reading = " ",
                surfaces = listOf("", "  "),
                senses = listOf(OfflineSense(pos = listOf(" "), definition = "   ")),
                jitenGrammar = listOf("  ", " → ", " · "),
            ),
        )
        assertTrue(whitespace.lines.isNotEmpty())
        assertTrue((whitespace.detail ?: "").isNotBlank())
        assertNull(whitespace.fittedSenseIndex)
        assertTrue(whitespace.lines.none { it == "→" || it == "·" })
        assertClean(whitespace)

        val wordOnly = OfflineExplain.build(OfflineExplainInput(word = "ねこ"))
        assertEquals("ねこ", wordOnly.title)
        assertEquals(listOf(OfflineSectionKind.DICTIONARY_SENSES), wordOnly.sections.map { it.kind })
        assertTrue(sectionText(wordOnly, OfflineSectionKind.DICTIONARY_SENSES).contains("No dictionary entry"))
        assertNull(wordOnly.fittedSenseIndex)
        assertClean(wordOnly)
    }

    @Test
    fun `structured jiten notes are grouped under their base form`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "行かなくちゃ。",
                word = "行く",
                reading = "いく",
                surfaces = listOf("行かなくちゃ"),
                senses = listOf(OfflineSense(pos = listOf("Godan verb"), definition = "to go")),
                jitenNotes = listOf(
                    JitenGrammarNote(
                        surface = "行かなくちゃ",
                        base = "行く",
                        lines = listOf(
                            "must / have to (short for なければならない / なくてはいけない)",
                            "negative (ない)",
                        ),
                    ),
                ),
            ),
        )

        val breakdown = sectionText(out, OfflineSectionKind.INFLECTION)
        assertTrue(breakdown, breakdown.contains("行かなくちゃ → 行く: must / have to"))
        assertTrue(breakdown, breakdown.contains("negative (ない)"))
        assertTrue(sectionText(out, OfflineSectionKind.WORD_CLASS).contains("Godan verb"))
        assertFalse(out.uncertain)
        assertClean(out)
    }

    @Test
    fun `deinflection and token tags compose one form when inflectedForms is empty`() {
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "飲んでいなかった。",
                word = "飲む",
                reading = "のむ",
                surfaces = listOf("飲んでいなかった"),
                senses = listOf(OfflineSense(pos = listOf("Godan verb"), definition = "to drink")),
                deinflection = listOf(InflectionTag.TE, InflectionTag.IRU),
                tokenTags = listOf(InflectionTag.NEGATIVE, InflectionTag.TA),
            ),
        )

        val breakdown = sectionText(out, OfflineSectionKind.INFLECTION)
        assertTrue(breakdown, breakdown.contains("飲んでいなかった · -て « -いる « Negative « -た"))
        assertFalse(out.uncertain)
        assertClean(out)
    }

    @Test
    fun `grammar points are ranked toward the word and capped`() {
        val points = listOf(
            grammarPoint("〜から", "because", "Clause + から"),
            grammarPoint("〜ので", "because", "Clause + ので"),
            grammarPoint("〜が", "subject marker", "Noun + が"),
            grammarPoint("〜た", "past tense", "Verb stem + た"),
        )
        val out = OfflineExplain.build(
            OfflineExplainInput(
                sentence = "猫が魚を食べた。",
                word = "食べる",
                surfaces = listOf("食べた"),
                senses = listOf(OfflineSense(pos = listOf("Ichidan verb"), definition = "to eat")),
                inflectedForms = listOf(InflectedForm("食べた", listOf(InflectionTag.TA))),
                grammarPoints = points,
            ),
        )

        val grammar = sectionText(out, OfflineSectionKind.SENTENCE_GRAMMAR)
        val lines = grammar.lines()
        assertTrue(grammar, grammar.contains("〜た (N5) · past tense"))
        assertEquals("the word's own point ranks first", "〜た (N5) · past tense", lines.first())
        assertTrue(grammar, grammar.contains("...and 1 more grammar points."))
        assertClean(out)
    }

    @Test
    fun `fromWordData maps existing word page data and sentence context`() {
        val data = WordDefinitionData(
            word = "学生",
            reading = "がくせい",
            senses = listOf(SenseDisplay(pos = listOf("Noun"), definition = "student", misc = emptyList())),
            freqScore = 4,
            isCommon = true,
            jitenGrammar = listOf("学生だ → 学生 · copula だ (is)"),
            sentenceGrammar = listOf(grammarPoint("〜は", "topic marker", "Noun + は")),
            characters = listOf(
                KanjiDetail(
                    literal = '学',
                    meanings = listOf("study"),
                    meaningsLang = "en",
                    onReadings = listOf("ガク"),
                    kunReadings = listOf("まな.ぶ"),
                    jlpt = 5,
                    grade = 1,
                    strokeCount = 8,
                ),
            ),
        )
        val subject = WordInSentence(
            sentence = AskSentence("私は学生です。", sourceLang = "ja", targetLang = "en"),
            word = "学生",
            reading = "がくせい",
            surfaces = listOf("学生"),
        )

        val input = OfflineExplainInput.fromWordData(data, subject)
        assertEquals("私は学生です。", input.sentence)
        assertEquals("ja", input.languageCode)
        assertEquals(listOf("学生"), input.surfaces)
        assertEquals(listOf(OfflineSense(pos = listOf("Noun"), definition = "student")), input.senses)

        val out = OfflineExplain.build(input)
        assertEquals("学生 (がくせい)", out.title)
        assertEquals("Noun", sectionText(out, OfflineSectionKind.WORD_CLASS))
        assertTrue(sectionText(out, OfflineSectionKind.DICTIONARY_SENSES).contains("student"))
        assertTrue(sectionText(out, OfflineSectionKind.SENTENCE_ROLE).contains("学生 + です"))
        assertTrue(sectionText(out, OfflineSectionKind.SENTENCE_GRAMMAR).contains("〜は (N5) · topic marker"))
        assertTrue(sectionText(out, OfflineSectionKind.CHARACTERS).contains("学: study"))
        assertTrue(sectionText(out, OfflineSectionKind.INFLECTION).contains("学生だ → 学生: copula だ (is)"))
        assertNotNull(out.detail)
        assertClean(out)
    }
}
