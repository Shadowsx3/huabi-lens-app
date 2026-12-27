package com.huabi.lens.chinese

import com.huabi.lens.anki.AnkiDeckProfiles
import com.huabi.lens.anki.ClozeText
import com.huabi.lens.anki.DeckMatch
import com.huabi.lens.anki.DeckProfile
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ui.AnkiCardOutputBuilder
import com.huabi.lens.ui.SentenceAnkiContentView
import com.huabi.lens.ui.SentenceAnkiHtmlBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Chinese study/Anki output fields: tone-marked pinyin in word and sentence
 * cards, Traditional Chinese variants, cloze/back-extra, and deck-profile
 * language-pair routing that keeps zh-Hant intact.
 */
class ChineseStudyCoverageTest {

    private fun word(
        word: String,
        reading: String = "",
        meaning: String = "",
    ) = SentenceAnkiHtmlBuilder.WordEntry(word = word, reading = reading, meaning = meaning)

    private fun sentence(
        source: String,
        words: List<SentenceAnkiHtmlBuilder.WordEntry>,
        selected: Set<String>,
        language: SourceLangId,
        target: String = "translation",
    ) = SentenceAnkiContentView.CardData(
        source = source,
        target = target,
        words = words,
        selectedWords = selected,
        screenshot = null,
        sourceLangId = language,
    )

    // ── word cards ──────────────────────────────────────────────────────

    @Test
    fun `chinese word card normalizes numbered reading to tone marks in every field`() {
        val zh = AnkiCardOutputBuilder.forWord(
            word = "银行",
            reading = "yin2 hang2",
            pos = "noun",
            definitionHtml = "<div>bank</div>",
            freqScore = 0,
            pitch = emptyList(),
            frequencies = emptyList(),
            imageFilename = null,
            sourceLangId = SourceLangId.ZH,
        )
        assertEquals("yín háng", zh.reading)
        assertEquals("银[yín]<wbr>行[háng]", zh.expressionFurigana)
        assertEquals("{{c1::银行}}", zh.cloze)
        assertTrue(zh.clozeBackExtra.startsWith("<div style=\"font-size:0.9em;opacity:0.75;\">yín háng</div>"))
        assertFalse(zh.clozeBackExtra.contains("yin2"))
        assertEquals("银行", zh.expression)

        // Traditional Chinese uses the same tone-mark normalization.
        val hant = AnkiCardOutputBuilder.forWord(
            word = "漢語",
            reading = "han4 yu3",
            pos = "noun",
            definitionHtml = "",
            freqScore = 0,
            pitch = emptyList(),
            frequencies = emptyList(),
            imageFilename = null,
            sourceLangId = SourceLangId.ZH_HANT,
        )
        assertEquals("hàn yǔ", hant.reading)
        assertEquals("漢[hàn]<wbr>語[yǔ]", hant.expressionFurigana)
        assertEquals("{{c1::漢語}}", hant.cloze)
        assertTrue(hant.clozeBackExtra.contains(">hàn yǔ</div>"))
    }

    @Test
    fun `japanese and other readings stay untouched in word cards`() {
        val ja = AnkiCardOutputBuilder.forWord(
            word = "猫", reading = "ねこ", pos = "noun", definitionHtml = "",
            freqScore = 0, pitch = emptyList(), frequencies = emptyList(),
            imageFilename = null, sourceLangId = SourceLangId.JA,
        )
        assertEquals("ねこ", ja.reading)
        val en = AnkiCardOutputBuilder.forWord(
            word = "cat", reading = "kat", pos = "noun", definitionHtml = "",
            freqScore = 0, pitch = emptyList(), frequencies = emptyList(),
            imageFilename = null, sourceLangId = SourceLangId.EN,
        )
        assertEquals("kat", en.reading)
        assertEquals("cat", en.expressionFurigana)
    }

    // ── sentence cards ──────────────────────────────────────────────────

    @Test
    fun `chinese sentence card normalizes readings in words table, reading and cloze`() {
        val outputs = AnkiCardOutputBuilder.forSentence(
            sentence(
                source = "今天天氣很好",
                words = listOf(
                    word("今天", "jin1 tian1", "today"),
                    word("天氣", "tian1 qi4", "weather"),
                    word("很好", "hen3 hao3", "very good"),
                ),
                selected = setOf("天氣"),
                language = SourceLangId.ZH_HANT,
            ),
            imageFilename = null,
        )
        assertEquals("tiān qì", outputs.reading)
        assertEquals("天[tiān]<wbr>氣[qì]", outputs.expressionFurigana)
        assertEquals("今天{{c1::天氣}}很好", outputs.cloze)
        assertTrue("words table shows tone-marked pinyin", outputs.wordsTable.contains("tiān qì"))
        assertTrue(outputs.wordsTable.contains("jīn tiān"))
        assertFalse(outputs.wordsTable.contains("tian1 qi4"))
        assertFalse(outputs.wordsTable.contains("jin1 tian1"))
        assertTrue("bold highlight keeps Traditional surface", outputs.sentence.contains("<b>天氣</b>"))
        assertEquals("今天<b>天氣</b>很好", outputs.sentenceFurigana)
    }

    @Test
    fun `chinese sentence without selected words still builds safe cloze and fields`() {
        val outputs = AnkiCardOutputBuilder.forSentence(
            sentence(
                source = "今天天气很好",
                words = listOf(
                    word("今天", "jīn tiān", "today"),
                    word("天气", "tiān qì", "weather"),
                ),
                selected = emptySet(),
                language = SourceLangId.ZH,
            ),
            imageFilename = null,
        )
        assertEquals("{{c1::今天}}天气很好", outputs.cloze)
        assertTrue(outputs.wordsTable.contains("tiān qì"))
        assertEquals(1, ClozeText.cardCount(outputs.cloze))
        assertTrue(ClozeText.stripCloze(outputs.cloze) == "今天天气很好")
    }

    // ── cloze details ──────────────────────────────────────────────────

    @Test
    fun `chinese cloze handles repeats, longest targets, escaping and punctuation`() {
        val repeated = ClozeText.build(
            "今天天气很好，天气不错。",
            listOf(ClozeText.Target("天气")),
        )
        assertEquals("今天{{c1::天气}}很好，{{c1::天气}}不错。", repeated.text)
        assertEquals(1, repeated.cardCount)
        assertEquals(2, repeated.deletions)
        assertEquals("今天天气很好，天气不错。", ClozeText.stripCloze(repeated.text))

        val longest = ClozeText.build("我们去银行", listOf(ClozeText.Target("行"), ClozeText.Target("银行")))
        assertEquals("我们去{{c1::银行}}", longest.text)
        assertEquals(listOf("银行"), longest.matched)

        val html = ClozeText.build("今天<天气>&很好", listOf(ClozeText.Target("天气")))
        assertEquals("今天&lt;{{c1::天气}}&gt;&amp;很好", html.text)
        assertEquals("{{c1::天气。}}", ClozeText.wrapWord("天气。"))
        assertEquals("{{c1::银行::yín háng}}", ClozeText.wrapWord("银行", hint = "yín háng"))
        assertTrue(ClozeText.hasCloze(repeated.text))
        assertEquals(listOf(1), ClozeText.parseNumbers(repeated.text))
    }

    // ── deck profile language pair ─────────────────────────────────────

    @Test
    fun `deck profiles preserve zh-hant language pairs and route by variant`() {
        assertEquals("zh-hant>en", AnkiDeckProfiles.normalizeLanguagePair("zh-Hant > EN"))
        assertEquals("zh-hant>en", AnkiDeckProfiles.languagePairKey("zh-Hant", "EN"))
        assertEquals("zh>en", AnkiDeckProfiles.languagePairKey("zh", "en"))

        val hant = DeckProfile(
            id = "p1", name = "Traditional news", deckId = 42L, deckName = "Chinese::News",
            languagePair = "zh-Hant > EN", tags = listOf("news"),
        )
        val simp = DeckProfile(
            id = "p2", name = "Simplified news", deckId = 43L, deckName = "Chinese::Simp",
            languagePair = "ZH / en",
        )
        val encoded = AnkiDeckProfiles.encode(listOf(hant, simp))
        val decoded = AnkiDeckProfiles.decode(encoded)
        assertEquals("zh-hant>en", decoded[0].languagePair)
        assertEquals("zh>en", decoded[1].languagePair)

        val routeHant = AnkiDeckProfiles.resolve(
            decoded, defaultDeckId = 1L, defaultDeckName = "Default",
            languagePair = AnkiDeckProfiles.languagePairKey(SourceLangId.ZH_HANT.code, "en"),
        )
        assertEquals(DeckMatch.LANGUAGE_PAIR, routeHant.matchedBy)
        assertEquals("Traditional news", routeHant.profileName)
        assertEquals(42L, routeHant.deckId)

        val routeSimp = AnkiDeckProfiles.resolve(
            decoded, defaultDeckId = 1L, defaultDeckName = "Default",
            languagePair = AnkiDeckProfiles.languagePairKey(SourceLangId.ZH.code, "en"),
        )
        assertEquals("Simplified news", routeSimp.profileName)
        assertEquals(43L, routeSimp.deckId)
    }
}
